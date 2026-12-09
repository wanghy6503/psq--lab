-- The envelope shape under the same containment index, with the main table left
-- at its baseline. Comparing this against the path operator class profile isolates
-- what the repeated per-value metadata costs in index size and in write work.
SET ROLE ecif_owner;

-- Remove every profile managed index so exactly one profile is in effect.
DROP INDEX IF EXISTS ecif.cust_attr_document_idx;
DROP INDEX IF EXISTS ecif.cust_attr_risk_value_idx;
DROP INDEX IF EXISTS ecif.cust_attr_income_value_idx;
DROP INDEX IF EXISTS model_cmp.cust_attr_envelope_document_idx;

CREATE INDEX cust_attr_envelope_document_idx
  ON model_cmp.cust_attr_envelope USING gin (attr_json jsonb_path_ops);

RESET ROLE;
