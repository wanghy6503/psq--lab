-- Path operator class: indexes hashed paths, which makes it smaller and cheaper
-- than the default class but leaves key existence unanswered.
SET ROLE ecif_owner;

-- Remove every profile managed index so exactly one profile is in effect.
DROP INDEX IF EXISTS ecif.cust_attr_document_idx;
DROP INDEX IF EXISTS ecif.cust_attr_risk_value_idx;
DROP INDEX IF EXISTS ecif.cust_attr_income_value_idx;
DROP INDEX IF EXISTS model_cmp.cust_attr_envelope_document_idx;

CREATE INDEX cust_attr_document_idx
  ON ecif.ecif_cust_attr USING gin (attr_json jsonb_path_ops);

RESET ROLE;
