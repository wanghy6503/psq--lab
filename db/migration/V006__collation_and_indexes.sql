-- Collations and the index set the production candidate ships with.
--
-- The cluster is initialised with the builtin C.UTF-8 provider, so the default
-- ordering anywhere in this database is byte order. That is fast and stable across
-- operating system upgrades, but it is not an ordering a Taiwanese reader would
-- call sorted. The two ICU collations below supply that ordering where a query asks
-- for it, without changing the ordering any key or unique constraint relies on.

SET ROLE ecif_owner;

-- Traditional Chinese default ordering.
CREATE COLLATION ecif.zh_hant (provider = icu, locale = 'zh-Hant');

-- Traditional Chinese ordered by stroke count, which is the order used by printed
-- name lists here.
CREATE COLLATION ecif.zh_hant_stroke (provider = icu, locale = 'zh-Hant-u-co-stroke');

-- Name lookups on the base tables, ordered the way a person reading the result
-- expects. The collation is part of the index, so a query that sorts the same way
-- can be answered from it.
CREATE INDEX db_cifpsn_dds_name_idx
  ON ecif.db_cifpsn_dds (db_cifpsn_name COLLATE ecif.zh_hant_stroke);
CREATE INDEX db_cifcmp_dds_cname_idx
  ON ecif.db_cifcmp_dds (db_cifcmp_cname COLLATE ecif.zh_hant_stroke);

-- Attribute lookup for the production candidate.
--
-- jsonb_path_ops indexes the hashed paths of a document rather than every key and
-- every value separately. It is smaller and cheaper to maintain than the default
-- operator class, and it answers containment, which is the shape every reverse
-- lookup in this model uses. It does not answer key-existence, so a workload that
-- needs that has to say so and pay for the larger index; the alternatives live
-- beside this migration as profile scripts that a measurement applies and removes.
CREATE INDEX cust_attr_document_idx
  ON ecif.ecif_cust_attr USING gin (attr_json jsonb_path_ops);

-- Two hot attributes get an expression index each. A query has to spell the
-- expression exactly as the index does, so the expression is the contract: the
-- numeric one guards the cast with a type test instead of casting whatever string
-- happens to be stored, which would fail the moment one document disagrees.
CREATE INDEX cust_attr_risk_value_idx
  ON ecif.ecif_cust_attr ((attr_json #>> '{1016}'), cust_id);
CREATE INDEX cust_attr_income_value_idx
  ON ecif.ecif_cust_attr ((CASE WHEN jsonb_typeof(attr_json -> '1028') = 'number'
                                THEN (attr_json #>> '{1028}')::numeric END), cust_id);

RESET ROLE;
