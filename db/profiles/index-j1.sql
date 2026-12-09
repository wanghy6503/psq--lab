-- Default jsonb operator class: indexes every key and every value separately, so
-- it answers key existence as well as containment, and is the largest of the three
-- to build and to maintain.
SET ROLE ecif_owner;

-- Remove every profile managed index so exactly one profile is in effect.
DROP INDEX IF EXISTS ecif.cust_attr_document_idx;
DROP INDEX IF EXISTS ecif.cust_attr_risk_value_idx;
DROP INDEX IF EXISTS ecif.cust_attr_income_value_idx;
DROP INDEX IF EXISTS model_cmp.cust_attr_envelope_document_idx;

CREATE INDEX cust_attr_document_idx
  ON ecif.ecif_cust_attr USING gin (attr_json);

RESET ROLE;
