-- The production candidate: containment for arbitrary reverse lookups plus a
-- typed tree for each of the two attributes that carry the heaviest traffic.
-- Applying this profile restores the index set the migrations ship with.
SET ROLE ecif_owner;

-- Remove every profile managed index so exactly one profile is in effect.
DROP INDEX IF EXISTS ecif.cust_attr_document_idx;
DROP INDEX IF EXISTS ecif.cust_attr_risk_value_idx;
DROP INDEX IF EXISTS ecif.cust_attr_income_value_idx;
DROP INDEX IF EXISTS model_cmp.cust_attr_envelope_document_idx;

CREATE INDEX cust_attr_document_idx
  ON ecif.ecif_cust_attr USING gin (attr_json jsonb_path_ops);
CREATE INDEX cust_attr_risk_value_idx
  ON ecif.ecif_cust_attr ((attr_json #>> '{1016}'), cust_id);
CREATE INDEX cust_attr_income_value_idx
  ON ecif.ecif_cust_attr ((CASE WHEN jsonb_typeof(attr_json -> '1028') = 'number'
                                THEN (attr_json #>> '{1028}')::numeric END), cust_id);

RESET ROLE;
