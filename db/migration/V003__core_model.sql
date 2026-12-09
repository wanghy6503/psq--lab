-- Production candidate model.
--
-- The four customer/account tables keep every source column and the original
-- primary key, but each fixed-width source number becomes the narrowest native
-- integer that holds its full precision, guarded by a range CHECK of exactly that
-- precision. The landing copy keeps the wide decimal form, so a value the native
-- column would refuse is visible as a rejected import rather than as silent loss.
--
-- Dynamic customer attributes are one row per customer holding a JSON object whose
-- keys are attribute numbers. The main shape is slim: a key maps straight to its
-- value, and who changed it and when lives in the audit trail instead of being
-- repeated inside every document.

SET ROLE ecif_owner;

CREATE TABLE ecif.db_cifpsn_dds (
  db_cifpsn_pidno        varchar(10) PRIMARY KEY,
  db_cifpsn_name         varchar(54),
  db_cifpsn_addr         varchar(68),
  db_cifpsn_zipno1       smallint,
  db_cifpsn_zipno2       smallint,
  db_cifpsn_actaddr      smallint,
  db_cifpsn_ludate       integer,
  db_cifpsn_luactno      bigint,
  db_cifpsn_birday       integer,
  db_cifpsn_type         smallint,
  db_cifpsn_agreedt      integer,
  db_cifpsn_hzone        varchar(4),
  db_cifpsn_hsrno        varchar(10),
  db_cifpsn_ozone        varchar(4),
  db_cifpsn_osrno        varchar(10),
  db_cifpsn_oext         varchar(10),
  db_cifpsn_fzone        varchar(4),
  db_cifpsn_fsrno        varchar(10),
  db_cifpsn_agrbrno      smallint,
  db_cifpsn_nation       varchar(4),
  db_cifpsn_spno         varchar(2),
  db_cifpsn_email        varchar(40),
  db_cifpsn_opendt       integer,
  db_cifpsn_tlrno        varchar(2),
  db_cifpsn_brno         smallint,
  db_cifpsn_agentid      varchar(10),
  db_cifpsn_birtype      smallint,
  db_cifpsn_foreid       varchar(10),
  db_cifpsn_cphone       varchar(10),
  db_cifpsn_passport     varchar(10),
  db_cifpsn_taxcd        smallint,
  db_cifpsn_bcode        smallint,
  db_cifpsn_flag         smallint,
  db_cifpsn_cttaddr      varchar(68),
  db_cifpsn_cttzip1      smallint,
  db_cifpsn_cttzip2      smallint,
  db_cifpsn_cttdate      integer,
  db_cifpsn_cttbrno      smallint,
  db_cifpsn_ctttlrno     varchar(2),
  db_cifpsn_cttspno      varchar(2),
  db_cifpsn_slipflg      smallint,
  db_cifpsn_emailcd      smallint,
  db_cifpsn_btflag       smallint,
  db_cifpsn_perflg       varchar(1),
  db_cifpsn_cttzone      varchar(4),
  db_cifpsn_cttsrno      varchar(10),
  db_cifpsn_cmpname      varchar(54),
  db_cifpsn_isudt        integer,
  db_cifpsn_expdt        integer,
  db_cifpsn_class        smallint,
  db_cifpsn_extcnt       smallint,
  CONSTRAINT db_cifpsn_zipno1_range CHECK (db_cifpsn_zipno1 BETWEEN -999 AND 999),
  CONSTRAINT db_cifpsn_zipno2_range CHECK (db_cifpsn_zipno2 BETWEEN -99 AND 99),
  CONSTRAINT db_cifpsn_actaddr_range CHECK (db_cifpsn_actaddr BETWEEN -9 AND 9),
  CONSTRAINT db_cifpsn_ludate_range CHECK (db_cifpsn_ludate BETWEEN -99999999 AND 99999999),
  CONSTRAINT db_cifpsn_luactno_range CHECK (db_cifpsn_luactno BETWEEN -999999999999 AND 999999999999),
  CONSTRAINT db_cifpsn_birday_range CHECK (db_cifpsn_birday BETWEEN -99999999 AND 99999999),
  CONSTRAINT db_cifpsn_type_range CHECK (db_cifpsn_type BETWEEN -9 AND 9),
  CONSTRAINT db_cifpsn_agreedt_range CHECK (db_cifpsn_agreedt BETWEEN -99999999 AND 99999999),
  CONSTRAINT db_cifpsn_agrbrno_range CHECK (db_cifpsn_agrbrno BETWEEN -999 AND 999),
  CONSTRAINT db_cifpsn_opendt_range CHECK (db_cifpsn_opendt BETWEEN -99999999 AND 99999999),
  CONSTRAINT db_cifpsn_brno_range CHECK (db_cifpsn_brno BETWEEN -999 AND 999),
  CONSTRAINT db_cifpsn_birtype_range CHECK (db_cifpsn_birtype BETWEEN -9 AND 9),
  CONSTRAINT db_cifpsn_taxcd_range CHECK (db_cifpsn_taxcd BETWEEN -99 AND 99),
  CONSTRAINT db_cifpsn_bcode_range CHECK (db_cifpsn_bcode BETWEEN -9999 AND 9999),
  CONSTRAINT db_cifpsn_flag_range CHECK (db_cifpsn_flag BETWEEN -9 AND 9),
  CONSTRAINT db_cifpsn_cttzip1_range CHECK (db_cifpsn_cttzip1 BETWEEN -999 AND 999),
  CONSTRAINT db_cifpsn_cttzip2_range CHECK (db_cifpsn_cttzip2 BETWEEN -99 AND 99),
  CONSTRAINT db_cifpsn_cttdate_range CHECK (db_cifpsn_cttdate BETWEEN -99999999 AND 99999999),
  CONSTRAINT db_cifpsn_cttbrno_range CHECK (db_cifpsn_cttbrno BETWEEN -999 AND 999),
  CONSTRAINT db_cifpsn_slipflg_range CHECK (db_cifpsn_slipflg BETWEEN -9 AND 9),
  CONSTRAINT db_cifpsn_emailcd_range CHECK (db_cifpsn_emailcd BETWEEN -9 AND 9),
  CONSTRAINT db_cifpsn_btflag_range CHECK (db_cifpsn_btflag BETWEEN -9 AND 9),
  CONSTRAINT db_cifpsn_isudt_range CHECK (db_cifpsn_isudt BETWEEN -99999999 AND 99999999),
  CONSTRAINT db_cifpsn_expdt_range CHECK (db_cifpsn_expdt BETWEEN -99999999 AND 99999999),
  CONSTRAINT db_cifpsn_class_range CHECK (db_cifpsn_class BETWEEN -99 AND 99),
  CONSTRAINT db_cifpsn_extcnt_range CHECK (db_cifpsn_extcnt BETWEEN -9999 AND 9999)
);

CREATE TABLE ecif.db_cifcmp_dds (
  db_cifcmp_entpno       varchar(8) PRIMARY KEY,
  db_cifcmp_pidno        varchar(10),
  db_cifcmp_name         varchar(26),
  db_cifcmp_cname        varchar(12),
  db_cifcmp_cname2       varchar(42),
  db_cifcmp_actaddr      smallint,
  db_cifcmp_zipno1       smallint,
  db_cifcmp_zipno2       smallint,
  db_cifcmp_addr         varchar(68),
  db_cifcmp_hentpno      varchar(8),
  db_cifcmp_ludate       integer,
  db_cifcmp_luactno      bigint,
  db_cifcmp_birday       integer,
  db_cifcmp_type         smallint,
  db_cifcmp_czone        varchar(4),
  db_cifcmp_csrno        varchar(10),
  db_cifcmp_cext         varchar(10),
  db_cifcmp_ozone        varchar(4),
  db_cifcmp_osrno        varchar(10),
  db_cifcmp_oext         varchar(10),
  db_cifcmp_fzone        varchar(4),
  db_cifcmp_fsrno        varchar(10),
  db_cifcmp_nation       varchar(4),
  db_cifcmp_spno         varchar(2),
  db_cifcmp_opendt       integer,
  db_cifcmp_tlrno        varchar(2),
  db_cifcmp_brno         smallint,
  db_cifcmp_email        varchar(40),
  db_cifcmp_alliance     varchar(4),
  db_cifcmp_birtype      smallint,
  db_cifcmp_bkind        varchar(6),
  db_cifcmp_cphone       varchar(10),
  db_cifcmp_crdate       integer,
  db_cifcmp_taxcd        smallint,
  db_cifcmp_bcode        smallint,
  db_cifcmp_flag         smallint,
  db_cifcmp_cttaddr      varchar(68),
  db_cifcmp_cttzip1      smallint,
  db_cifcmp_cttzip2      smallint,
  db_cifcmp_cttdate      integer,
  db_cifcmp_cttbrno      smallint,
  db_cifcmp_ctttlrno     varchar(2),
  db_cifcmp_cttspno      varchar(2),
  db_cifcmp_nmdate       integer,
  db_cifcmp_emailcd      smallint,
  db_cifcmp_btflag       smallint,
  db_cifcmp_regist       varchar(1),
  db_cifcmp_cttzone      varchar(4),
  db_cifcmp_cttsrno      varchar(10),
  db_cifcmp_class        smallint,
  db_cifcmp_extcnt       smallint,
  CONSTRAINT db_cifcmp_actaddr_range CHECK (db_cifcmp_actaddr BETWEEN -9 AND 9),
  CONSTRAINT db_cifcmp_zipno1_range CHECK (db_cifcmp_zipno1 BETWEEN -999 AND 999),
  CONSTRAINT db_cifcmp_zipno2_range CHECK (db_cifcmp_zipno2 BETWEEN -99 AND 99),
  CONSTRAINT db_cifcmp_ludate_range CHECK (db_cifcmp_ludate BETWEEN -99999999 AND 99999999),
  CONSTRAINT db_cifcmp_luactno_range CHECK (db_cifcmp_luactno BETWEEN -999999999999 AND 999999999999),
  CONSTRAINT db_cifcmp_birday_range CHECK (db_cifcmp_birday BETWEEN -99999999 AND 99999999),
  CONSTRAINT db_cifcmp_type_range CHECK (db_cifcmp_type BETWEEN -9 AND 9),
  CONSTRAINT db_cifcmp_opendt_range CHECK (db_cifcmp_opendt BETWEEN -99999999 AND 99999999),
  CONSTRAINT db_cifcmp_brno_range CHECK (db_cifcmp_brno BETWEEN -999 AND 999),
  CONSTRAINT db_cifcmp_birtype_range CHECK (db_cifcmp_birtype BETWEEN -9 AND 9),
  CONSTRAINT db_cifcmp_crdate_range CHECK (db_cifcmp_crdate BETWEEN -99999999 AND 99999999),
  CONSTRAINT db_cifcmp_taxcd_range CHECK (db_cifcmp_taxcd BETWEEN -99 AND 99),
  CONSTRAINT db_cifcmp_bcode_range CHECK (db_cifcmp_bcode BETWEEN -9999 AND 9999),
  CONSTRAINT db_cifcmp_flag_range CHECK (db_cifcmp_flag BETWEEN -9 AND 9),
  CONSTRAINT db_cifcmp_cttzip1_range CHECK (db_cifcmp_cttzip1 BETWEEN -999 AND 999),
  CONSTRAINT db_cifcmp_cttzip2_range CHECK (db_cifcmp_cttzip2 BETWEEN -99 AND 99),
  CONSTRAINT db_cifcmp_cttdate_range CHECK (db_cifcmp_cttdate BETWEEN -99999999 AND 99999999),
  CONSTRAINT db_cifcmp_cttbrno_range CHECK (db_cifcmp_cttbrno BETWEEN -999 AND 999),
  CONSTRAINT db_cifcmp_nmdate_range CHECK (db_cifcmp_nmdate BETWEEN -99999999 AND 99999999),
  CONSTRAINT db_cifcmp_emailcd_range CHECK (db_cifcmp_emailcd BETWEEN -9 AND 9),
  CONSTRAINT db_cifcmp_btflag_range CHECK (db_cifcmp_btflag BETWEEN -9 AND 9),
  CONSTRAINT db_cifcmp_class_range CHECK (db_cifcmp_class BETWEEN -99 AND 99),
  CONSTRAINT db_cifcmp_extcnt_range CHECK (db_cifcmp_extcnt BETWEEN -9999 AND 9999)
);

CREATE TABLE ecif.db_actpsn_dds (
  db_actpsn_actno        bigint PRIMARY KEY,
  db_actpsn_name         varchar(54),
  db_actpsn_addr         varchar(68),
  db_actpsn_zipno1       smallint,
  db_actpsn_zipno2       smallint,
  db_actpsn_ludate       integer,
  db_actpsn_tlrno        varchar(2),
  db_actpsn_ozone        varchar(4),
  db_actpsn_osrno        varchar(10),
  db_actpsn_oext         varchar(10),
  db_actpsn_nmflg        smallint,
  db_actpsn_adrflg       smallint,
  db_actpsn_lubrno       smallint,
  db_actpsn_extcnt       smallint,
  db_actpsn_cphone       varchar(10),
  CONSTRAINT db_actpsn_actno_range CHECK (db_actpsn_actno BETWEEN -999999999999 AND 999999999999),
  CONSTRAINT db_actpsn_zipno1_range CHECK (db_actpsn_zipno1 BETWEEN -999 AND 999),
  CONSTRAINT db_actpsn_zipno2_range CHECK (db_actpsn_zipno2 BETWEEN -99 AND 99),
  CONSTRAINT db_actpsn_ludate_range CHECK (db_actpsn_ludate BETWEEN -99999999 AND 99999999),
  CONSTRAINT db_actpsn_nmflg_range CHECK (db_actpsn_nmflg BETWEEN -9 AND 9),
  CONSTRAINT db_actpsn_adrflg_range CHECK (db_actpsn_adrflg BETWEEN -9 AND 9),
  CONSTRAINT db_actpsn_lubrno_range CHECK (db_actpsn_lubrno BETWEEN -999 AND 999),
  CONSTRAINT db_actpsn_extcnt_range CHECK (db_actpsn_extcnt BETWEEN -9999 AND 9999)
);

CREATE TABLE ecif.db_actcmp_dds (
  db_actcmp_actno        bigint PRIMARY KEY,
  db_actcmp_cmpname      varchar(54),
  db_actcmp_addr         varchar(68),
  db_actcmp_zipno1       smallint,
  db_actcmp_zipno2       smallint,
  db_actcmp_tlrno        varchar(2),
  db_actcmp_ludate       integer,
  db_actcmp_hentpno      varchar(8),
  db_actcmp_czone        varchar(4),
  db_actcmp_csrno        varchar(10),
  db_actcmp_cext         varchar(10),
  db_actcmp_cphone       varchar(10),
  db_actcmp_nmflg        smallint,
  db_actcmp_adrflg       smallint,
  db_actcmp_lubrno       smallint,
  db_actcmp_nmdate       integer,
  db_actcmp_extcnt       smallint,
  CONSTRAINT db_actcmp_actno_range CHECK (db_actcmp_actno BETWEEN -999999999999 AND 999999999999),
  CONSTRAINT db_actcmp_zipno1_range CHECK (db_actcmp_zipno1 BETWEEN -999 AND 999),
  CONSTRAINT db_actcmp_zipno2_range CHECK (db_actcmp_zipno2 BETWEEN -99 AND 99),
  CONSTRAINT db_actcmp_ludate_range CHECK (db_actcmp_ludate BETWEEN -99999999 AND 99999999),
  CONSTRAINT db_actcmp_nmflg_range CHECK (db_actcmp_nmflg BETWEEN -9 AND 9),
  CONSTRAINT db_actcmp_adrflg_range CHECK (db_actcmp_adrflg BETWEEN -9 AND 9),
  CONSTRAINT db_actcmp_lubrno_range CHECK (db_actcmp_lubrno BETWEEN -999 AND 999),
  CONSTRAINT db_actcmp_nmdate_range CHECK (db_actcmp_nmdate BETWEEN -99999999 AND 99999999),
  CONSTRAINT db_actcmp_extcnt_range CHECK (db_actcmp_extcnt BETWEEN -9999 AND 9999)
);


-- Customer identity and account attribution are synthetic relations built for this
-- evaluation; they are not derived from the source system and must not be presented
-- as its account ownership rules.
CREATE TABLE poc.customer_registry (
  cust_id      varchar(20) PRIMARY KEY,
  cust_kind    char(1) NOT NULL CHECK (cust_kind IN ('P', 'C')),
  person_id    varchar(10) REFERENCES ecif.db_cifpsn_dds (db_cifpsn_pidno),
  company_id   varchar(8)  REFERENCES ecif.db_cifcmp_dds (db_cifcmp_entpno),
  -- The authoritative, monotonic version of this customer's attribute lifecycle.
  -- It keeps counting across delete and re-create of the attribute row, so a
  -- version number is never reused for a different document state.
  attr_version bigint NOT NULL DEFAULT 0 CHECK (attr_version >= 0),
  CONSTRAINT customer_registry_kind_key CHECK (
    (cust_kind = 'P' AND person_id IS NOT NULL AND company_id IS NULL
       AND cust_id = 'P:' || person_id)
    OR
    (cust_kind = 'C' AND company_id IS NOT NULL AND person_id IS NULL
       AND cust_id = 'C:' || company_id)
  ),
  UNIQUE (person_id),
  UNIQUE (company_id),
  UNIQUE (cust_id, cust_kind)
);

CREATE TABLE poc.account_owner (
  cust_id            varchar(20) NOT NULL,
  account_kind       char(1) NOT NULL CHECK (account_kind IN ('P', 'C')),
  account_no         bigint NOT NULL,
  person_account_no  bigint REFERENCES ecif.db_actpsn_dds (db_actpsn_actno),
  company_account_no bigint REFERENCES ecif.db_actcmp_dds (db_actcmp_actno),
  PRIMARY KEY (account_kind, account_no),
  FOREIGN KEY (cust_id, account_kind)
    REFERENCES poc.customer_registry (cust_id, cust_kind),
  CONSTRAINT account_owner_kind_key CHECK (
    (account_kind = 'P' AND person_account_no = account_no
       AND person_account_no IS NOT NULL AND company_account_no IS NULL)
    OR
    (account_kind = 'C' AND company_account_no = account_no
       AND company_account_no IS NOT NULL AND person_account_no IS NULL)
  )
);

CREATE INDEX account_owner_customer_idx ON poc.account_owner (cust_id);

-- Attribute definitions. The first block is carried over from the source attribute
-- table unchanged in meaning; the second block is the contract this model adds so
-- that a value can be validated before it is stored.
CREATE TABLE ecif.ecif_camr_meta (
  atrno             varchar(4) PRIMARY KEY,
  note              varchar(60) NOT NULL,
  pbrno             smallint NOT NULL,
  kintp             smallint,
  kinlen            smallint,
  spcd              smallint,
  logfg             smallint,
  logdy             smallint,
  custp             smallint,
  status            varchar(1),
  defval            varchar(10),
  flg1              varchar(1),
  flg2              varchar(1),
  flg3              varchar(1),
  flg4              varchar(1),
  flg5              varchar(1),
  kinbr             smallint,
  trmseq            smallint,
  tlrno             varchar(2),
  supno             varchar(2),
  txday             integer,
  txtime            integer,
  -- One authority for the definition version: a stored value names the version it
  -- was written against, and that reference points here.
  version           bigint NOT NULL DEFAULT 1 CHECK (version >= 1),
  value_type        varchar(8) NOT NULL
                      CHECK (value_type IN ('STRING', 'NUMBER', 'BOOLEAN', 'DATE', 'ARRAY', 'OBJECT')),
  nullable          boolean NOT NULL DEFAULT false,
  -- Which kind of customer may carry this attribute: A both, P person, C company.
  cust_scope        char(1) NOT NULL DEFAULT 'A' CHECK (cust_scope IN ('A', 'P', 'C')),
  active            boolean NOT NULL DEFAULT true,
  unit              varchar(16),
  numeric_precision smallint CHECK (numeric_precision BETWEEN 1 AND 38),
  numeric_scale     smallint CHECK (numeric_scale BETWEEN 0 AND 38),
  max_items         integer CHECK (max_items BETWEEN 1 AND 1000),
  max_value_bytes   integer NOT NULL DEFAULT 4096 CHECK (max_value_bytes BETWEEN 1 AND 262144),
  created_at        timestamptz NOT NULL,
  updated_at        timestamptz NOT NULL,
  CONSTRAINT ecif_camr_meta_pbrno_range CHECK (pbrno BETWEEN -999 AND 999),
  CONSTRAINT ecif_camr_meta_kintp_range CHECK (kintp BETWEEN -9 AND 9),
  CONSTRAINT ecif_camr_meta_kinlen_range CHECK (kinlen BETWEEN -99 AND 99),
  CONSTRAINT ecif_camr_meta_spcd_range CHECK (spcd BETWEEN -9 AND 9),
  CONSTRAINT ecif_camr_meta_logfg_range CHECK (logfg BETWEEN -9 AND 9),
  CONSTRAINT ecif_camr_meta_logdy_range CHECK (logdy BETWEEN -9 AND 9),
  CONSTRAINT ecif_camr_meta_custp_range CHECK (custp BETWEEN -9 AND 9),
  CONSTRAINT ecif_camr_meta_kinbr_range CHECK (kinbr BETWEEN -999 AND 999),
  CONSTRAINT ecif_camr_meta_trmseq_range CHECK (trmseq BETWEEN -9999 AND 9999),
  CONSTRAINT ecif_camr_meta_txday_range CHECK (txday BETWEEN -99999999 AND 99999999),
  CONSTRAINT ecif_camr_meta_txtime_range CHECK (txtime BETWEEN -999999 AND 999999),
  CONSTRAINT ecif_camr_meta_numeric_pair CHECK (
    (numeric_precision IS NULL AND numeric_scale IS NULL)
    OR (numeric_precision IS NOT NULL AND numeric_scale IS NOT NULL
        AND numeric_scale <= numeric_precision)
  ),
  CONSTRAINT ecif_camr_meta_time_order CHECK (created_at <= updated_at)
);

-- The mutable part of a definition: the ordered option list and the permission
-- flags. The ordinal of an option is part of its identity, so a gap in the source
-- array must not shift the entries that follow it.
CREATE TABLE ecif.ecif_camr_json (
  atrno      varchar(4) PRIMARY KEY REFERENCES ecif.ecif_camr_meta (atrno),
  attr_json  jsonb NOT NULL,
  checksum   varchar(64),
  updated_at timestamptz NOT NULL,
  CONSTRAINT ecif_camr_json_object CHECK (jsonb_typeof(attr_json) = 'object')
);

-- One row per customer. An absent key means the attribute was never set; a JSON
-- null means an explicitly unknown value and is only legal where the definition
-- allows it; an empty object means the customer has no attributes at all. A SQL
-- NULL document is not one of those states and is rejected.
-- fillfactor leaves room on the page so that an update which touches no indexed
-- expression can stay on its own page instead of writing new index entries.
CREATE TABLE ecif.ecif_cust_attr (
  cust_id     varchar(20) PRIMARY KEY REFERENCES poc.customer_registry (cust_id),
  attr_json   jsonb NOT NULL DEFAULT '{}'::jsonb,
  row_version bigint NOT NULL CHECK (row_version >= 0),
  checksum    varchar(64),
  operator    varchar(20),
  created_at  timestamptz NOT NULL,
  updated_at  timestamptz NOT NULL,
  CONSTRAINT ecif_cust_attr_object CHECK (jsonb_typeof(attr_json) = 'object'),
  CONSTRAINT ecif_cust_attr_time_order CHECK (created_at <= updated_at)
) WITH (fillfactor = 85);

-- A definition snapshot per version. A stored attribute value is read against the
-- version it names, so a version that any value or audit row still references must
-- remain here.
CREATE TABLE poc.attribute_definition_history (
  atrno               varchar(4) NOT NULL,
  version             bigint NOT NULL CHECK (version >= 1),
  meta_snapshot       jsonb NOT NULL,
  definition_snapshot jsonb NOT NULL,
  recorded_at         timestamptz NOT NULL,
  PRIMARY KEY (atrno, version),
  CONSTRAINT attribute_definition_history_meta_object
    CHECK (jsonb_typeof(meta_snapshot) = 'object'),
  CONSTRAINT attribute_definition_history_definition_object
    CHECK (jsonb_typeof(definition_snapshot) = 'object')
);

-- Definition change trail. The source table carries an identity column without a
-- declared key; the target promotes it to the primary key.
CREATE TABLE poc.attribute_definition_audit (
  audit_id  bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  atrno     varchar(4) NOT NULL REFERENCES ecif.ecif_camr_meta (atrno),
  action    varchar(10) NOT NULL,
  old_json  jsonb,
  new_json  jsonb,
  operator  varchar(20),
  branch_no smallint CHECK (branch_no BETWEEN -999 AND 999),
  action_at timestamptz NOT NULL
);

CREATE INDEX attribute_definition_audit_atrno_idx
  ON poc.attribute_definition_audit (atrno, action_at DESC);

-- Index registry data from the source system. The stored key pattern and path are
-- data only: nothing in this schema turns them into executable DDL.
CREATE TABLE poc.index_registry (
  index_id      varchar(36) PRIMARY KEY,
  index_name    varchar(60) NOT NULL,
  atrno         varchar(4) NOT NULL REFERENCES ecif.ecif_camr_meta (atrno),
  key_pattern   varchar(100) NOT NULL,
  json_path     varchar(200) NOT NULL,
  status        varchar(1),
  last_build_at timestamptz,
  created_at    timestamptz NOT NULL,
  updated_at    timestamptz NOT NULL
);

CREATE TABLE poc.index_build_log (
  log_id        bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  index_id      varchar(36) NOT NULL REFERENCES poc.index_registry (index_id),
  build_type    varchar(10) NOT NULL,
  total_records bigint CHECK (total_records BETWEEN -9999999999 AND 9999999999),
  success_count bigint CHECK (success_count BETWEEN -9999999999 AND 9999999999),
  fail_count    bigint CHECK (fail_count BETWEEN -9999999999 AND 9999999999),
  duration_ms   bigint CHECK (duration_ms BETWEEN -9999999999 AND 9999999999),
  status        varchar(10),
  error_msg     varchar(500),
  build_at      timestamptz NOT NULL
);

-- Notification registry and filter rules are stored and queried only. No outbound
-- request is ever made from this schema, and the secret column holds synthetic
-- values.
CREATE TABLE poc.webhook_registry (
  webhook_id   varchar(36) PRIMARY KEY,
  name         varchar(60) NOT NULL,
  protocol     varchar(10) NOT NULL,
  endpoint_url varchar(256) NOT NULL,
  secret_key   varchar(128),
  retry_policy varchar(20),
  filter_logic varchar(5),
  status       varchar(1),
  created_at   timestamptz NOT NULL,
  updated_at   timestamptz NOT NULL
);

CREATE TABLE poc.webhook_filter (
  filter_id   varchar(36) PRIMARY KEY,
  webhook_id  varchar(36) NOT NULL REFERENCES poc.webhook_registry (webhook_id),
  field_path  varchar(100) NOT NULL,
  operator    varchar(10) NOT NULL,
  field_value varchar(500) NOT NULL,
  priority    smallint CHECK (priority BETWEEN -999 AND 999),
  status      varchar(1),
  created_at  timestamptz NOT NULL,
  updated_at  timestamptz NOT NULL
);

CREATE INDEX webhook_filter_webhook_idx ON poc.webhook_filter (webhook_id, priority);

RESET ROLE;
