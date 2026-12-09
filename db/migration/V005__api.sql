-- The controlled write path.
--
-- The business role holds no privilege on any table. Everything it may do is a
-- function in this schema, each one SECURITY DEFINER with a search path pinned to
-- the system catalog and a temp schema, and every object reference inside written
-- out in full. Creating the functions and fixing their privileges happens in this
-- one migration so there is never a moment where a function exists and is still
-- executable by PUBLIC.
--
-- Failures are raised with a dedicated SQLSTATE class so a caller can tell a
-- business decision from an infrastructure error without parsing message text.
-- ecif_api.error_code lists them.

SET ROLE ecif_owner;

CREATE TABLE ecif_api.error_code (
  sqlstate    char(5) PRIMARY KEY,
  code_name   varchar(32) NOT NULL UNIQUE,
  description text NOT NULL
);

INSERT INTO ecif_api.error_code (sqlstate, code_name, description) VALUES
  ('JB001', 'CUSTOMER_NOT_FOUND',  'No customer is registered under the given identifier.'),
  ('JB002', 'ATTR_ROW_NOT_FOUND',  'The customer has no attribute document to change.'),
  ('JB003', 'ATTR_ROW_EXISTS',     'An attribute document already exists for the customer.'),
  ('JB004', 'VERSION_CONFLICT',    'The expected version does not match the stored version.'),
  ('JB005', 'REQUEST_ID_REUSE',    'The request id was already used for a different intent.'),
  ('JB006', 'UNKNOWN_ATTRIBUTE',   'The document names an attribute that is not defined.'),
  ('JB007', 'ATTRIBUTE_INACTIVE',  'The attribute definition is not active.'),
  ('JB008', 'VALUE_TYPE_MISMATCH', 'The value does not match the declared type or numeric form.'),
  ('JB009', 'VALUE_TOO_LARGE',     'The value exceeds the size, magnitude or item limit of its definition.'),
  ('JB010', 'NULL_NOT_ALLOWED',    'An explicit null was given for an attribute that is not nullable.'),
  ('JB011', 'INVALID_DOCUMENT',    'The change text is not a JSON object with unique keys.'),
  ('JB012', 'SCOPE_NOT_ALLOWED',   'The attribute is not available to this kind of customer.'),
  ('JB013', 'INVALID_ARGUMENT',    'An argument is missing or outside its permitted form.'),
  ('JB014', 'EMPTY_CHANGE',        'The operation names no key to change.'),
  ('JB015', 'OPTION_CODE_INVALID', 'The value is not one of the option codes of its definition.'),
  ('JB016', 'INVALID_DATE_VALUE',  'The value is not a real date written as four-two-two digits.');

-- Canonical text for a JSON value: object keys ordered by their UTF-8 bytes,
-- array order kept, numbers reduced to their shortest exact plain form with a
-- single spelling for zero, strings left as they are. Two documents that mean the
-- same thing produce the same text, which is what makes a hash comparable between
-- the process that generated the data and this database.
CREATE FUNCTION poc.canonical_json(p_value jsonb)
RETURNS text
LANGUAGE plpgsql
IMMUTABLE
SET search_path = pg_catalog, pg_temp
AS $$
DECLARE
  v_type text := jsonb_typeof(p_value);
  v_out  text;
BEGIN
  IF p_value IS NULL OR v_type = 'null' THEN
    RETURN 'null';
  ELSIF v_type = 'object' THEN
    SELECT coalesce('{' || string_agg(to_jsonb(e.key)::text || ':' || poc.canonical_json(e.value),
                                      ',' ORDER BY convert_to(e.key, 'UTF8')) || '}', '{}')
      INTO v_out
      FROM jsonb_each(p_value) AS e;
    RETURN v_out;
  ELSIF v_type = 'array' THEN
    SELECT coalesce('[' || string_agg(poc.canonical_json(e.value), ',' ORDER BY e.ord) || ']', '[]')
      INTO v_out
      FROM jsonb_array_elements(p_value) WITH ORDINALITY AS e(value, ord);
    RETURN v_out;
  ELSIF v_type = 'number' THEN
    RETURN trim_scale((p_value #>> '{}')::numeric)::text;
  ELSE
    RETURN p_value::text;
  END IF;
END;
$$;

CREATE FUNCTION poc.canonical_json_hash(p_value jsonb)
RETURNS text
LANGUAGE sql
IMMUTABLE
SET search_path = pg_catalog, pg_temp
AS $$
  SELECT encode(sha256(convert_to(poc.canonical_json(p_value), 'UTF8')), 'hex');
$$;

-- Semantic root hash of a whole table: every row rendered as a canonical JSON
-- object, hashed on its own, then the row hashes concatenated in primary key order
-- and hashed again. Row order on disk, the number of workers that wrote the data
-- and the size of the chunks it arrived in therefore cannot change the result.
--
-- The ordering columns come from the table's own primary key in the catalog, so no
-- caller-supplied text ever reaches the generated statement. Time zone and date
-- style are pinned because they decide how a timestamp is rendered.
CREATE FUNCTION poc.table_root_hash(p_table regclass)
RETURNS text
LANGUAGE plpgsql
STABLE
SET search_path = pg_catalog, pg_temp
SET TimeZone = 'UTC'
SET DateStyle = 'ISO, YMD'
AS $$
DECLARE
  v_order text;
  v_sql   text;
  v_hash  text;
BEGIN
  SELECT string_agg(format('t.%I', a.attname), ', ' ORDER BY k.ord)
    INTO v_order
    FROM pg_catalog.pg_constraint c
    CROSS JOIN LATERAL unnest(c.conkey) WITH ORDINALITY AS k(attnum, ord)
    JOIN pg_catalog.pg_attribute a ON a.attrelid = c.conrelid AND a.attnum = k.attnum
   WHERE c.conrelid = p_table AND c.contype = 'p';

  IF v_order IS NULL THEN
    RAISE EXCEPTION 'table % has no primary key to order its rows by', p_table::text
      USING ERRCODE = 'JB013';
  END IF;

  v_sql := format(
    'SELECT encode(sha256(convert_to(coalesce(string_agg(h, '''' ORDER BY %s), ''''), ''UTF8'')), ''hex'')'
    || ' FROM (SELECT poc.canonical_json_hash(to_jsonb(t)) AS h, %s FROM %s t) t',
    v_order, v_order, p_table::text);
  EXECUTE v_sql INTO v_hash;
  RETURN v_hash;
END;
$$;

-- The hashing helpers are read-only, but a function is executable by everyone the
-- moment it exists, so each one is closed here and opened again only to the roles
-- that verify data.
REVOKE ALL ON FUNCTION poc.canonical_json(jsonb) FROM PUBLIC;
REVOKE ALL ON FUNCTION poc.canonical_json_hash(jsonb) FROM PUBLIC;
REVOKE ALL ON FUNCTION poc.table_root_hash(regclass) FROM PUBLIC;

-- Checks one attribute value against its definition and returns the definition
-- version the value was validated against. Raises on the first violation; nothing
-- is written, so a rejected document leaves no partial effect behind.
CREATE FUNCTION ecif_api.validate_value(p_atrno text, p_value jsonb, p_cust_kind char(1))
RETURNS bigint
LANGUAGE plpgsql
STABLE
SET search_path = pg_catalog, pg_temp
AS $$
DECLARE
  v_def     record;
  v_type    text;
  v_text    text;
  v_date    date;
  v_number  numeric;
BEGIN
  SELECT m.version, m.value_type, m.nullable, m.cust_scope, m.active,
         m.numeric_precision, m.numeric_scale, m.max_items, m.max_value_bytes
    INTO v_def
    FROM ecif.ecif_camr_meta m
   WHERE m.atrno = p_atrno;

  IF NOT FOUND THEN
    RAISE EXCEPTION 'attribute % is not defined', p_atrno USING ERRCODE = 'JB006';
  END IF;
  IF NOT v_def.active THEN
    RAISE EXCEPTION 'attribute % is not active', p_atrno USING ERRCODE = 'JB007';
  END IF;
  IF v_def.cust_scope <> 'A' AND v_def.cust_scope <> p_cust_kind THEN
    RAISE EXCEPTION 'attribute % is not available to customer kind %', p_atrno, p_cust_kind
      USING ERRCODE = 'JB012';
  END IF;

  v_type := jsonb_typeof(p_value);

  -- An explicit null states that the value is known to be unknown. It is a
  -- different thing from an absent key and is only legal where the definition
  -- allows it.
  IF v_type = 'null' THEN
    IF NOT v_def.nullable THEN
      RAISE EXCEPTION 'attribute % does not accept an explicit null', p_atrno
        USING ERRCODE = 'JB010';
    END IF;
    RETURN v_def.version;
  END IF;

  IF octet_length(p_value::text) > v_def.max_value_bytes THEN
    RAISE EXCEPTION 'attribute % value is larger than its % byte limit', p_atrno, v_def.max_value_bytes
      USING ERRCODE = 'JB009';
  END IF;

  IF v_def.value_type = 'STRING' THEN
    IF v_type <> 'string' THEN
      RAISE EXCEPTION 'attribute % expects a string, got %', p_atrno, v_type
        USING ERRCODE = 'JB008';
    END IF;
    -- An option list, when the definition has one, is the full set of legal codes.
    IF EXISTS (SELECT FROM ecif.ecif_camr_json j
                WHERE j.atrno = p_atrno
                  AND jsonb_typeof(j.attr_json -> 'options') = 'array'
                  AND jsonb_array_length(j.attr_json -> 'options') > 0)
       AND NOT EXISTS (SELECT FROM ecif.ecif_camr_json j
                       CROSS JOIN LATERAL jsonb_array_elements(j.attr_json -> 'options') AS o(item)
                       WHERE j.atrno = p_atrno AND o.item ->> 'code' = p_value #>> '{}') THEN
      RAISE EXCEPTION 'attribute % does not offer option code %', p_atrno, p_value #>> '{}'
        USING ERRCODE = 'JB015';
    END IF;

  ELSIF v_def.value_type = 'NUMBER' THEN
    IF v_type <> 'number' THEN
      RAISE EXCEPTION 'attribute % expects a number, got %', p_atrno, v_type
        USING ERRCODE = 'JB008';
    END IF;
    v_number := (p_value #>> '{}')::numeric;
    IF v_def.numeric_scale IS NOT NULL AND scale(trim_scale(v_number)) > v_def.numeric_scale THEN
      RAISE EXCEPTION 'attribute % allows at most % decimal places', p_atrno, v_def.numeric_scale
        USING ERRCODE = 'JB008';
    END IF;
    IF v_def.numeric_precision IS NOT NULL
       AND abs(v_number) >= power(10::numeric, v_def.numeric_precision - v_def.numeric_scale) THEN
      RAISE EXCEPTION 'attribute % value is outside its declared precision', p_atrno
        USING ERRCODE = 'JB009';
    END IF;

  ELSIF v_def.value_type = 'BOOLEAN' THEN
    IF v_type <> 'boolean' THEN
      RAISE EXCEPTION 'attribute % expects a boolean, got %', p_atrno, v_type
        USING ERRCODE = 'JB008';
    END IF;

  ELSIF v_def.value_type = 'DATE' THEN
    IF v_type <> 'string' THEN
      RAISE EXCEPTION 'attribute % expects a date written as a string, got %', p_atrno, v_type
        USING ERRCODE = 'JB008';
    END IF;
    v_text := p_value #>> '{}';
    IF v_text !~ '^[0-9]{4}-[0-9]{2}-[0-9]{2}$' THEN
      RAISE EXCEPTION 'attribute % expects a date of the form 0000-00-00', p_atrno
        USING ERRCODE = 'JB016';
    END IF;
    BEGIN
      v_date := v_text::date;
    EXCEPTION WHEN others THEN
      RAISE EXCEPTION 'attribute % was given % which is not a real date', p_atrno, v_text
        USING ERRCODE = 'JB016';
    END;

  ELSIF v_def.value_type = 'ARRAY' THEN
    IF v_type <> 'array' THEN
      RAISE EXCEPTION 'attribute % expects an array, got %', p_atrno, v_type
        USING ERRCODE = 'JB008';
    END IF;
    IF v_def.max_items IS NOT NULL AND jsonb_array_length(p_value) > v_def.max_items THEN
      RAISE EXCEPTION 'attribute % allows at most % items', p_atrno, v_def.max_items
        USING ERRCODE = 'JB009';
    END IF;

  ELSIF v_def.value_type = 'OBJECT' THEN
    IF v_type <> 'object' THEN
      RAISE EXCEPTION 'attribute % expects an object, got %', p_atrno, v_type
        USING ERRCODE = 'JB008';
    END IF;
  END IF;

  RETURN v_def.version;
END;
$$;

-- The single write path behind the three public change functions.
--
-- Order of work: take the customer row, claim the request id, then take the
-- attribute row. Claiming the request before any data is touched is what makes a
-- resend safe -- a second caller finds the claim, waits for the first to finish and
-- returns the result it recorded, without ever repeating the effect.
--
-- The caller owns the transaction. This function never commits or rolls back, so a
-- failure anywhere leaves the whole change, its receipt and its audit row undone
-- together.
CREATE FUNCTION ecif_api.apply_change(p_operation text,
                                      p_request_id uuid,
                                      p_request_hash text,
                                      p_cust_id text,
                                      p_expected_version bigint,
                                      p_change_text text,
                                      p_keys text[],
                                      p_actor text,
                                      p_logical_time timestamptz,
                                      p_run_id text)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = pg_catalog, pg_temp
AS $$
DECLARE
  v_request_time timestamptz;
  v_registry     record;
  v_attr         record;
  v_existing     record;
  v_claimed      integer;
  v_change       jsonb;
  v_new_doc      jsonb;
  v_old_doc      jsonb;
  v_versions     jsonb := '{}'::jsonb;
  v_key          text;
  v_value        jsonb;
  v_def_version  bigint;
  v_changed      text[] := ARRAY[]::text[];
  v_deleted      text[] := ARRAY[]::text[];
  v_new_version  bigint;
  v_result       jsonb;
  v_outcome      text;
  v_row_existed  boolean;
BEGIN
  IF p_actor IS NULL OR length(p_actor) = 0 OR length(p_actor) > 20 THEN
    RAISE EXCEPTION 'actor must be between 1 and 20 characters' USING ERRCODE = 'JB013';
  END IF;
  IF p_logical_time IS NULL THEN
    RAISE EXCEPTION 'logical time is required' USING ERRCODE = 'JB013';
  END IF;
  IF p_request_hash IS NULL OR length(p_request_hash) = 0 THEN
    RAISE EXCEPTION 'request hash is required' USING ERRCODE = 'JB013';
  END IF;

  -- A request id must carry its own timestamp: that is what routes every row of a
  -- given request to one partition and so makes the key unique table-wide.
  v_request_time := uuid_extract_timestamp(p_request_id);
  IF v_request_time IS NULL THEN
    RAISE EXCEPTION 'request id must be a time ordered uuid' USING ERRCODE = 'JB013';
  END IF;

  SELECT r.cust_id, r.cust_kind, r.attr_version
    INTO v_registry
    FROM poc.customer_registry r
   WHERE r.cust_id = p_cust_id
     FOR UPDATE;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'customer % is not registered', p_cust_id USING ERRCODE = 'JB001';
  END IF;

  INSERT INTO poc.operation_receipt
    (request_id, request_time, run_id, request_hash, operation, cust_id,
     outcome, result_version, business_result)
  VALUES
    (p_request_id, v_request_time, p_run_id, p_request_hash, p_operation, p_cust_id,
     'NO_CHANGE', v_registry.attr_version, '{}'::jsonb)
  ON CONFLICT (request_time, request_id) DO NOTHING;
  GET DIAGNOSTICS v_claimed = ROW_COUNT;

  IF v_claimed = 0 THEN
    SELECT o.request_hash, o.business_result
      INTO v_existing
      FROM poc.operation_receipt o
     WHERE o.request_time = v_request_time AND o.request_id = p_request_id
       FOR SHARE;
    IF v_existing.request_hash IS DISTINCT FROM p_request_hash THEN
      RAISE EXCEPTION 'request id % was already used for a different intent', p_request_id
        USING ERRCODE = 'JB005';
    END IF;
    RETURN v_existing.business_result;
  END IF;

  IF p_expected_version IS NOT NULL AND p_expected_version <> v_registry.attr_version THEN
    RAISE EXCEPTION 'customer % is at version %, caller expected %',
                    p_cust_id, v_registry.attr_version, p_expected_version
      USING ERRCODE = 'JB004';
  END IF;

  SELECT a.attr_json INTO v_attr
    FROM ecif.ecif_cust_attr a
   WHERE a.cust_id = p_cust_id
     FOR UPDATE;
  v_row_existed := FOUND;
  v_old_doc := CASE WHEN v_row_existed THEN v_attr.attr_json ELSE NULL END;

  IF p_operation = 'DELETE_KEYS' THEN
    IF p_keys IS NULL OR cardinality(p_keys) = 0 THEN
      RAISE EXCEPTION 'no key was named for removal' USING ERRCODE = 'JB014';
    END IF;
    IF NOT v_row_existed THEN
      RAISE EXCEPTION 'customer % has no attribute document', p_cust_id USING ERRCODE = 'JB002';
    END IF;
    v_new_doc := v_old_doc;
    FOREACH v_key IN ARRAY p_keys LOOP
      IF v_new_doc ? v_key THEN
        v_new_doc := v_new_doc - v_key;
        v_deleted := v_deleted || v_key;
      END IF;
    END LOOP;

  ELSE
    -- Duplicate keys must be refused on the text, before the cast: a cast keeps
    -- the last one and the clash disappears without a trace.
    IF p_change_text IS NULL OR NOT (p_change_text IS JSON OBJECT WITH UNIQUE KEYS) THEN
      RAISE EXCEPTION 'change text must be a json object with unique keys'
        USING ERRCODE = 'JB011';
    END IF;
    v_change := p_change_text::jsonb;

    IF p_operation = 'PATCH' AND v_change = '{}'::jsonb THEN
      RAISE EXCEPTION 'no key was named for change' USING ERRCODE = 'JB014';
    END IF;
    IF p_operation = 'PATCH' AND NOT v_row_existed THEN
      RAISE EXCEPTION 'customer % has no attribute document', p_cust_id USING ERRCODE = 'JB002';
    END IF;

    FOR v_key, v_value IN SELECT e.key, e.value FROM jsonb_each(v_change) AS e LOOP
      IF length(v_key) = 0 OR length(v_key) > 4 THEN
        RAISE EXCEPTION 'attribute % is not defined', v_key USING ERRCODE = 'JB006';
      END IF;
      v_def_version := ecif_api.validate_value(v_key, v_value, v_registry.cust_kind);
      v_versions := jsonb_set(v_versions, ARRAY[v_key], to_jsonb(v_def_version));
    END LOOP;

    IF p_operation = 'UPSERT' THEN
      v_new_doc := v_change;
    ELSE
      v_new_doc := coalesce(v_old_doc, '{}'::jsonb) || v_change;
    END IF;

    SELECT coalesce(array_agg(e.key ORDER BY e.key), ARRAY[]::text[])
      INTO v_changed
      FROM jsonb_each(v_change) AS e
     WHERE v_old_doc IS NULL OR NOT (v_old_doc -> e.key IS NOT DISTINCT FROM e.value);

    IF p_operation = 'UPSERT' AND v_old_doc IS NOT NULL THEN
      SELECT coalesce(array_agg(e.key ORDER BY e.key), ARRAY[]::text[])
        INTO v_deleted
        FROM jsonb_each(v_old_doc) AS e
       WHERE NOT v_change ? e.key;
    END IF;
  END IF;

  IF v_row_existed AND v_new_doc = v_old_doc THEN
    -- Nothing moved. The receipt still has to be committed so that a later resend
    -- of the same request answers with the same thing it answered the first time.
    v_outcome := 'NO_CHANGE';
    v_new_version := v_registry.attr_version;
    v_result := jsonb_build_object(
      'status', v_outcome, 'operation', p_operation, 'custId', p_cust_id,
      'rowVersion', v_new_version, 'changedKeys', '[]'::jsonb, 'deletedKeys', '[]'::jsonb);
  ELSE
    v_outcome := 'APPLIED';
    v_new_version := v_registry.attr_version + 1;

    UPDATE poc.customer_registry
       SET attr_version = v_new_version
     WHERE cust_id = p_cust_id;

    IF v_row_existed THEN
      UPDATE ecif.ecif_cust_attr
         SET attr_json = v_new_doc,
             row_version = v_new_version,
             checksum = poc.canonical_json_hash(v_new_doc),
             operator = p_actor,
             updated_at = p_logical_time
       WHERE cust_id = p_cust_id;
    ELSE
      INSERT INTO ecif.ecif_cust_attr
        (cust_id, attr_json, row_version, checksum, operator, created_at, updated_at)
      VALUES
        (p_cust_id, v_new_doc, v_new_version, poc.canonical_json_hash(v_new_doc),
         p_actor, p_logical_time, p_logical_time);
    END IF;

    INSERT INTO poc.customer_attr_audit
      (at, origin, request_id, cust_id, old_version, new_version,
       before_exists, after_exists, patch, before_hash, after_hash, actor)
    VALUES
      (p_logical_time, 'CLIENT', p_request_id, p_cust_id,
       v_registry.attr_version, v_new_version, v_row_existed, true,
       jsonb_build_object('operation', p_operation,
                          'changedKeys', to_jsonb(v_changed),
                          'deletedKeys', to_jsonb(v_deleted),
                          'definitionVersions', v_versions,
                          'actor', p_actor,
                          'logicalTime', p_logical_time),
       CASE WHEN v_row_existed THEN poc.canonical_json_hash(v_old_doc) END,
       poc.canonical_json_hash(v_new_doc), p_actor);

    v_result := jsonb_build_object(
      'status', v_outcome, 'operation', p_operation, 'custId', p_cust_id,
      'rowVersion', v_new_version, 'changedKeys', to_jsonb(v_changed),
      'deletedKeys', to_jsonb(v_deleted));
  END IF;

  UPDATE poc.operation_receipt
     SET outcome = v_outcome,
         result_version = v_new_version,
         result_hash = poc.canonical_json_hash(v_new_doc),
         business_result = v_result
   WHERE request_time = v_request_time AND request_id = p_request_id;

  RETURN v_result;
END;
$$;

-- Replaces the customer's whole document. The document given is the complete
-- target state, so a key it leaves out is removed. Creates the row when the
-- customer has none yet.
CREATE FUNCTION ecif_api.upsert_attributes(p_request_id uuid,
                                           p_request_hash text,
                                           p_cust_id text,
                                           p_expected_version bigint,
                                           p_change_text text,
                                           p_actor text,
                                           p_logical_time timestamptz,
                                           p_run_id text DEFAULT NULL)
RETURNS jsonb
LANGUAGE sql
SECURITY DEFINER
SET search_path = pg_catalog, pg_temp
AS $$
  SELECT ecif_api.apply_change('UPSERT', p_request_id, p_request_hash, p_cust_id,
                               p_expected_version, p_change_text, NULL,
                               p_actor, p_logical_time, p_run_id);
$$;

-- Sets the keys named in the change and leaves every other key of the document
-- untouched. The customer must already have a document.
CREATE FUNCTION ecif_api.patch_attributes(p_request_id uuid,
                                          p_request_hash text,
                                          p_cust_id text,
                                          p_expected_version bigint,
                                          p_change_text text,
                                          p_actor text,
                                          p_logical_time timestamptz,
                                          p_run_id text DEFAULT NULL)
RETURNS jsonb
LANGUAGE sql
SECURITY DEFINER
SET search_path = pg_catalog, pg_temp
AS $$
  SELECT ecif_api.apply_change('PATCH', p_request_id, p_request_hash, p_cust_id,
                               p_expected_version, p_change_text, NULL,
                               p_actor, p_logical_time, p_run_id);
$$;

-- Removes the named keys from the document. Removing a key that is not there is
-- not an error and produces no change; removing a key whose value is JSON null
-- removes the key itself, which is a different outcome from leaving the null in
-- place.
CREATE FUNCTION ecif_api.delete_attribute_keys(p_request_id uuid,
                                               p_request_hash text,
                                               p_cust_id text,
                                               p_expected_version bigint,
                                               p_keys text[],
                                               p_actor text,
                                               p_logical_time timestamptz,
                                               p_run_id text DEFAULT NULL)
RETURNS jsonb
LANGUAGE sql
SECURITY DEFINER
SET search_path = pg_catalog, pg_temp
AS $$
  SELECT ecif_api.apply_change('DELETE_KEYS', p_request_id, p_request_hash, p_cust_id,
                               p_expected_version, NULL, p_keys,
                               p_actor, p_logical_time, p_run_id);
$$;

-- The customer's whole document with its version, or a null result when the
-- customer carries no document at all.
CREATE FUNCTION ecif_api.get_attributes(p_cust_id text)
RETURNS jsonb
LANGUAGE sql
STABLE
SECURITY DEFINER
SET search_path = pg_catalog, pg_temp
AS $$
  SELECT jsonb_build_object('custId', a.cust_id,
                            'attrJson', a.attr_json,
                            'rowVersion', a.row_version,
                            'updatedAt', a.updated_at)
    FROM ecif.ecif_cust_attr a
   WHERE a.cust_id = p_cust_id;
$$;

-- One attribute, reported in a form that keeps the three states apart: the key is
-- absent, the key holds an explicit null, or the key holds a value. A caller that
-- only looks at whether the value came back null cannot tell the first two apart.
CREATE FUNCTION ecif_api.get_attribute(p_cust_id text, p_atrno text)
RETURNS jsonb
LANGUAGE sql
STABLE
SECURITY DEFINER
SET search_path = pg_catalog, pg_temp
AS $$
  SELECT jsonb_build_object(
           'custId', a.cust_id,
           'atrno', p_atrno,
           'rowVersion', a.row_version,
           'state', CASE
                      WHEN NOT (a.attr_json ? p_atrno) THEN 'MISSING'
                      WHEN jsonb_typeof(a.attr_json -> p_atrno) = 'null' THEN 'NULL'
                      ELSE 'PRESENT'
                    END,
           'value', a.attr_json -> p_atrno)
    FROM ecif.ecif_cust_attr a
   WHERE a.cust_id = p_cust_id;
$$;

-- Customers whose attribute holds exactly the given value, in key order so that a
-- caller can page through with the last identifier it saw. Containment is used
-- rather than a text comparison, so a JSON number and the string that spells it
-- are not treated as the same value.
CREATE FUNCTION ecif_api.find_customers_by_attribute(p_atrno text,
                                                     p_value jsonb,
                                                     p_after text DEFAULT NULL,
                                                     p_limit integer DEFAULT 100)
RETURNS TABLE (cust_id varchar(20), attr_value jsonb)
LANGUAGE sql
STABLE
SECURITY DEFINER
SET search_path = pg_catalog, pg_temp
AS $$
  SELECT a.cust_id, a.attr_json -> p_atrno
    FROM ecif.ecif_cust_attr a
   WHERE a.attr_json @> jsonb_build_object(p_atrno, p_value)
     AND (p_after IS NULL OR a.cust_id > p_after)
   ORDER BY a.cust_id
   LIMIT least(greatest(coalesce(p_limit, 100), 1), 1000);
$$;

-- Nothing in this schema is executable by default, and the business role is given
-- exactly the six entry points above. The worker and the validator stay private,
-- so there is no way to reach the write path while skipping the checks in front
-- of it.
REVOKE ALL ON FUNCTION ecif_api.apply_change(text, uuid, text, text, bigint, text, text[], text, timestamptz, text) FROM PUBLIC;
REVOKE ALL ON FUNCTION ecif_api.validate_value(text, jsonb, char(1)) FROM PUBLIC;
REVOKE ALL ON FUNCTION ecif_api.upsert_attributes(uuid, text, text, bigint, text, text, timestamptz, text) FROM PUBLIC;
REVOKE ALL ON FUNCTION ecif_api.patch_attributes(uuid, text, text, bigint, text, text, timestamptz, text) FROM PUBLIC;
REVOKE ALL ON FUNCTION ecif_api.delete_attribute_keys(uuid, text, text, bigint, text[], text, timestamptz, text) FROM PUBLIC;
REVOKE ALL ON FUNCTION ecif_api.get_attributes(text) FROM PUBLIC;
REVOKE ALL ON FUNCTION ecif_api.get_attribute(text, text) FROM PUBLIC;
REVOKE ALL ON FUNCTION ecif_api.find_customers_by_attribute(text, jsonb, text, integer) FROM PUBLIC;

GRANT EXECUTE ON FUNCTION ecif_api.upsert_attributes(uuid, text, text, bigint, text, text, timestamptz, text) TO ecif_app;
GRANT EXECUTE ON FUNCTION ecif_api.patch_attributes(uuid, text, text, bigint, text, text, timestamptz, text) TO ecif_app;
GRANT EXECUTE ON FUNCTION ecif_api.delete_attribute_keys(uuid, text, text, bigint, text[], text, timestamptz, text) TO ecif_app;
GRANT EXECUTE ON FUNCTION ecif_api.get_attributes(text) TO ecif_app;
GRANT EXECUTE ON FUNCTION ecif_api.get_attribute(text, text) TO ecif_app;
GRANT EXECUTE ON FUNCTION ecif_api.find_customers_by_attribute(text, jsonb, text, integer) TO ecif_app;

GRANT SELECT ON ecif_api.error_code TO ecif_app, ecif_ro;

RESET ROLE;
