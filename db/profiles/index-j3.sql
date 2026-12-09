-- Typed expression trees over two hot attributes, and nothing else. A query must
-- spell the expression exactly as written here to be answered from the index;
-- the numeric one tests the type before casting so one unexpected document cannot
-- make the whole index unbuildable.
SET ROLE ecif_owner;

-- Remove every profile managed index so exactly one profile is in effect.
DROP INDEX IF EXISTS ecif.cust_attr_document_idx;
DROP INDEX IF EXISTS ecif.cust_attr_risk_value_idx;
DROP INDEX IF EXISTS ecif.cust_attr_income_value_idx;
DROP INDEX IF EXISTS model_cmp.cust_attr_envelope_document_idx;

CREATE INDEX cust_attr_risk_value_idx
  ON ecif.ecif_cust_attr ((attr_json #>> '{1016}'), cust_id);
CREATE INDEX cust_attr_income_value_idx
  ON ecif.ecif_cust_attr ((CASE WHEN jsonb_typeof(attr_json -> '1028') = 'number'
                                THEN (attr_json #>> '{1028}')::numeric END), cust_id);

RESET ROLE;
