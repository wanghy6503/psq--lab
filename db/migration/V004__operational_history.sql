-- Operational history: the three append-heavy tables plus the bookkeeping the
-- loader and the fault probes need.
--
-- Receipts, the customer attribute trail and simulated events are declaratively
-- partitioned by month. Retention is then a catalog operation -- detach the oldest
-- month and drop it -- instead of a long delete that leaves the table bloated.
--
-- None of the three has a default partition. A row whose timestamp falls outside
-- every declared month must fail loudly rather than be absorbed somewhere that
-- retention would never find it.

SET ROLE ecif_owner;

-- One receipt per logical request. request_time is the timestamp carried inside
-- the version 7 request id and is therefore a pure function of request_id, which
-- the CHECK below enforces. Every row for a given request_id consequently routes
-- to exactly one partition, so the per-partition primary key enforces request_id
-- uniqueness across the whole table. The CHECK also rejects an id that carries no
-- timestamp, which keeps that guarantee from quietly disappearing.
CREATE TABLE poc.operation_receipt (
  request_id      uuid NOT NULL,
  request_time    timestamptz NOT NULL,
  run_id          varchar(64),
  request_hash    varchar(64) NOT NULL,
  operation       varchar(24) NOT NULL,
  cust_id         varchar(20) NOT NULL REFERENCES poc.customer_registry (cust_id),
  outcome         varchar(16) NOT NULL CHECK (outcome IN ('APPLIED', 'NO_CHANGE')),
  result_version  bigint NOT NULL CHECK (result_version >= 0),
  result_hash     varchar(64),
  business_result jsonb NOT NULL,
  created_at      timestamptz NOT NULL DEFAULT clock_timestamp(),
  PRIMARY KEY (request_time, request_id),
  CONSTRAINT operation_receipt_time_from_id
    CHECK (request_time IS NOT DISTINCT FROM pg_catalog.uuid_extract_timestamp(request_id)),
  CONSTRAINT operation_receipt_result_object
    CHECK (jsonb_typeof(business_result) = 'object')
) PARTITION BY RANGE (request_time);

CREATE INDEX operation_receipt_customer_idx
  ON poc.operation_receipt (cust_id, request_time DESC);

-- Before/after evidence for each change to a customer's attributes. SEED rows are
-- the fixture history written during load and carry no request id; CLIENT rows are
-- produced by the controlled API and always name the request that caused them.
CREATE TABLE poc.customer_attr_audit (
  audit_id      bigint GENERATED ALWAYS AS IDENTITY,
  at            timestamptz NOT NULL,
  origin        varchar(8) NOT NULL CHECK (origin IN ('SEED', 'CLIENT')),
  request_id    uuid,
  cust_id       varchar(20) NOT NULL,
  old_version   bigint NOT NULL CHECK (old_version >= 0),
  new_version   bigint NOT NULL CHECK (new_version >= 0),
  before_exists boolean NOT NULL,
  after_exists  boolean NOT NULL,
  patch         jsonb NOT NULL,
  before_hash   varchar(64),
  after_hash    varchar(64),
  actor         varchar(20),
  PRIMARY KEY (at, audit_id),
  CONSTRAINT customer_attr_audit_origin_request CHECK (
    (origin = 'CLIENT' AND request_id IS NOT NULL)
    OR (origin = 'SEED' AND request_id IS NULL)
  ),
  CONSTRAINT customer_attr_audit_version_step CHECK (new_version > old_version),
  CONSTRAINT customer_attr_audit_patch_object CHECK (jsonb_typeof(patch) = 'object')
) PARTITION BY RANGE (at);

CREATE INDEX customer_attr_audit_customer_idx
  ON poc.customer_attr_audit (cust_id, at DESC);
CREATE INDEX customer_attr_audit_request_idx
  ON poc.customer_attr_audit (request_id) WHERE request_id IS NOT NULL;

-- Simulated notification events. Rows are stored, queried and aged out; nothing is
-- ever delivered, so send_status and http_status are fixture values and must not be
-- read as evidence that an external system received anything.
CREATE TABLE poc.webhook_event (
  event_id     varchar(36) NOT NULL,
  created_at   timestamptz NOT NULL,
  webhook_id   varchar(36) NOT NULL REFERENCES poc.webhook_registry (webhook_id),
  cust_id      varchar(20) NOT NULL,
  atrno        varchar(4) NOT NULL,
  event_type   varchar(10) NOT NULL,
  payload      jsonb,
  filter_match varchar(1),
  http_status  smallint CHECK (http_status BETWEEN -999 AND 999),
  send_status  varchar(10),
  retry_count  smallint CHECK (retry_count BETWEEN -999 AND 999),
  sent_at      timestamptz,
  PRIMARY KEY (created_at, event_id)
) PARTITION BY RANGE (created_at);

CREATE INDEX webhook_event_customer_idx ON poc.webhook_event (cust_id, created_at DESC);

-- Bulk load bookkeeping. A chunk receipt is written in the same transaction as the
-- COPY it describes, so a replayed chunk can be recognised as already loaded
-- without reading the data back.
CREATE TABLE poc.load_chunk (
  dataset_id      varchar(64) NOT NULL,
  load_generation integer NOT NULL CHECK (load_generation >= 0),
  table_name      varchar(63) NOT NULL,
  chunk_id        integer NOT NULL CHECK (chunk_id >= 0),
  checksum        varchar(64) NOT NULL,
  row_count       bigint NOT NULL CHECK (row_count >= 0),
  loaded_at       timestamptz NOT NULL DEFAULT clock_timestamp(),
  PRIMARY KEY (dataset_id, load_generation, table_name, chunk_id)
);

CREATE TABLE poc.dataset_state (
  dataset_id      varchar(64) NOT NULL,
  load_generation integer NOT NULL CHECK (load_generation >= 0),
  manifest_hash   varchar(64) NOT NULL,
  schema_hash     varchar(64) NOT NULL,
  readiness       varchar(16) NOT NULL
                    CHECK (readiness IN ('LOADING', 'VERIFIED', 'READY', 'FAILED')),
  snapshot_ref    varchar(128),
  updated_at      timestamptz NOT NULL DEFAULT clock_timestamp(),
  PRIMARY KEY (dataset_id, load_generation)
);

-- Rows the import refused, kept with enough context to reproduce the decision.
-- Only synthetic data reaches this table.
CREATE TABLE poc.import_reject (
  reject_id     bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  run_id        varchar(64) NOT NULL,
  source_table  varchar(63) NOT NULL,
  source_key    varchar(128),
  source_column varchar(63),
  reason_code   varchar(32) NOT NULL,
  raw_hash      varchar(64) NOT NULL,
  raw_sample    text,
  rejected_at   timestamptz NOT NULL DEFAULT clock_timestamp()
);

-- A probe row written directly by a test while a fault is active, so that the
-- question "was this node still able to commit" has an answer independent of the
-- business tables.
CREATE TABLE poc.fencing_canary (
  probe_id    uuid PRIMARY KEY,
  site        varchar(16) NOT NULL,
  node        varchar(63) NOT NULL,
  client_time timestamptz NOT NULL,
  server_time timestamptz NOT NULL DEFAULT clock_timestamp()
);

-- Creates the monthly partitions covering p_months months starting from the month
-- that contains p_from, and returns how many were missing. Month boundaries are
-- computed in UTC so the same call produces the same partitions whatever time zone
-- the caller session happens to use. Already existing months are left alone, so the
-- function is safe to run on a schedule.
CREATE FUNCTION poc.ensure_month_partitions(p_parent regclass,
                                            p_from timestamptz,
                                            p_months integer)
RETURNS integer
LANGUAGE plpgsql
SET search_path = pg_catalog, pg_temp
AS $$
DECLARE
  v_schema  text;
  v_parent  text;
  v_start   timestamptz;
  v_end     timestamptz;
  v_part    text;
  v_created integer := 0;
  i         integer;
BEGIN
  IF p_months < 1 THEN
    RAISE EXCEPTION 'month count must be at least 1, got %', p_months
      USING ERRCODE = 'JB013';
  END IF;

  SELECT n.nspname, c.relname INTO v_schema, v_parent
    FROM pg_catalog.pg_class c
    JOIN pg_catalog.pg_namespace n ON n.oid = c.relnamespace
   WHERE c.oid = p_parent;

  FOR i IN 0 .. p_months - 1 LOOP
    v_start := (date_trunc('month', p_from AT TIME ZONE 'UTC')
                + make_interval(months => i)) AT TIME ZONE 'UTC';
    v_end   := (date_trunc('month', p_from AT TIME ZONE 'UTC')
                + make_interval(months => i + 1)) AT TIME ZONE 'UTC';
    v_part  := v_parent || '_' || to_char(v_start AT TIME ZONE 'UTC', 'YYYY_MM');

    IF NOT EXISTS (
      SELECT FROM pg_catalog.pg_class c
        JOIN pg_catalog.pg_namespace n ON n.oid = c.relnamespace
       WHERE n.nspname = v_schema AND c.relname = v_part
    ) THEN
      EXECUTE format('CREATE TABLE %I.%I PARTITION OF %I.%I FOR VALUES FROM (%L) TO (%L)',
                     v_schema, v_part, v_schema, v_parent, v_start, v_end);
      v_created := v_created + 1;
    END IF;
  END LOOP;

  RETURN v_created;
END;
$$;

-- Detaches and drops every monthly partition of p_parent that ends at or before
-- the retention cutoff, and reports what it did. With p_dry_run the same list comes
-- back without touching anything, so a retention policy can be reviewed before it
-- runs.
--
-- Only partitions whose name carries the YYYY_MM suffix this schema's partition
-- builder produces are considered; a partition attached by hand under another name
-- is left for a person to decide about. The detach takes a brief exclusive lock,
-- because the concurrent form of the statement cannot run inside a function.
CREATE FUNCTION poc.drop_expired_partitions(p_parent regclass,
                                            p_keep_months integer,
                                            p_dry_run boolean DEFAULT true)
RETURNS TABLE (partition_name text, partition_month date, action text)
LANGUAGE plpgsql
SET search_path = pg_catalog, pg_temp
AS $$
DECLARE
  v_schema text;
  v_parent text;
  v_cutoff date;
  v_rec    record;
BEGIN
  IF p_keep_months < 0 THEN
    RAISE EXCEPTION 'retention months must not be negative, got %', p_keep_months
      USING ERRCODE = 'JB013';
  END IF;

  SELECT n.nspname, c.relname INTO v_schema, v_parent
    FROM pg_catalog.pg_class c
    JOIN pg_catalog.pg_namespace n ON n.oid = c.relnamespace
   WHERE c.oid = p_parent;

  v_cutoff := (date_trunc('month', now() AT TIME ZONE 'UTC')
               - make_interval(months => p_keep_months))::date;

  FOR v_rec IN
    SELECT c.relname AS name,
           to_date(right(c.relname, 7), 'YYYY_MM') AS month
      FROM pg_catalog.pg_inherits inh
      JOIN pg_catalog.pg_class c ON c.oid = inh.inhrelid
      JOIN pg_catalog.pg_namespace n ON n.oid = c.relnamespace
     WHERE inh.inhparent = p_parent
       AND n.nspname = v_schema
       AND c.relname ~ ('^' || v_parent || '_[0-9]{4}_[0-9]{2}$')
     ORDER BY 2
  LOOP
    CONTINUE WHEN v_rec.month >= v_cutoff;

    IF p_dry_run THEN
      partition_name := v_rec.name;
      partition_month := v_rec.month;
      action := 'WOULD_DETACH_AND_DROP';
    ELSE
      EXECUTE format('ALTER TABLE %I.%I DETACH PARTITION %I.%I',
                     v_schema, v_parent, v_schema, v_rec.name);
      EXECUTE format('DROP TABLE %I.%I', v_schema, v_rec.name);
      partition_name := v_rec.name;
      partition_month := v_rec.month;
      action := 'DETACHED_AND_DROPPED';
    END IF;
    RETURN NEXT;
  END LOOP;
END;
$$;

-- Partition maintenance belongs to the owner and the administrator; a reporting or
-- loading session has no business detaching a month of history.
REVOKE ALL ON FUNCTION poc.ensure_month_partitions(regclass, timestamptz, integer) FROM PUBLIC;
REVOKE ALL ON FUNCTION poc.drop_expired_partitions(regclass, integer, boolean) FROM PUBLIC;

-- A starting window wide enough for a year of seeded history and a year of new
-- traffic; the scheduled call to the builder keeps it moving forward.
SELECT poc.ensure_month_partitions('poc.operation_receipt'::regclass,
                                   now() - interval '12 months', 25);
SELECT poc.ensure_month_partitions('poc.customer_attr_audit'::regclass,
                                   now() - interval '12 months', 25);
SELECT poc.ensure_month_partitions('poc.webhook_event'::regclass,
                                   now() - interval '12 months', 25);

RESET ROLE;
