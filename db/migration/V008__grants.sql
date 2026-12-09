-- Table level privileges for the roles that are allowed to touch tables directly.
--
-- The business role is deliberately absent from every statement here. It reaches
-- data only through the controlled API, so a defect or an injection in application
-- code cannot reach a table, an audit row or a receipt.
--
-- These grants cover the tables and sequences that exist now; the default
-- privileges set at the end extend the same posture to ones a later migration
-- adds. Functions are not covered that way and are granted where they are created.

SET ROLE ecif_owner;

GRANT SELECT ON ALL TABLES IN SCHEMA ecif, poc, compat, model_cmp TO ecif_ro;

-- The loader fills and resets the evaluation data set. It runs only while no
-- business traffic is in flight, which is why it may empty a table.
GRANT SELECT, INSERT, UPDATE, DELETE, TRUNCATE
  ON ALL TABLES IN SCHEMA ecif, poc, compat, model_cmp TO ecif_loader;
GRANT USAGE, SELECT, UPDATE ON ALL SEQUENCES IN SCHEMA ecif, poc, compat, model_cmp TO ecif_loader;

-- Verification runs under the read-only role, so the hashing helpers have to be
-- callable there. They read data and write nothing.
GRANT EXECUTE ON FUNCTION poc.canonical_json(jsonb) TO ecif_ro, ecif_loader;
GRANT EXECUTE ON FUNCTION poc.canonical_json_hash(jsonb) TO ecif_ro, ecif_loader;
GRANT EXECUTE ON FUNCTION poc.table_root_hash(regclass) TO ecif_ro, ecif_loader;

ALTER DEFAULT PRIVILEGES FOR ROLE ecif_owner IN SCHEMA ecif, poc, compat, model_cmp
  GRANT SELECT ON TABLES TO ecif_ro;
ALTER DEFAULT PRIVILEGES FOR ROLE ecif_owner IN SCHEMA ecif, poc, compat, model_cmp
  GRANT SELECT, INSERT, UPDATE, DELETE, TRUNCATE ON TABLES TO ecif_loader;
ALTER DEFAULT PRIVILEGES FOR ROLE ecif_owner IN SCHEMA ecif, poc, compat, model_cmp
  GRANT USAGE, SELECT, UPDATE ON SEQUENCES TO ecif_loader;

RESET ROLE;
