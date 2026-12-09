-- The statistics role needs to be able to name an object before it can ask for its
-- statistics: resolving a qualified table name requires access to the schema it
-- lives in, even for a question that only reads counters.
--
-- This grants that and nothing else. The role still holds no privilege on any
-- table, so it can see how often a table was updated and never what is in it.

SET ROLE ecif_owner;

GRANT USAGE ON SCHEMA ecif, poc, compat, model_cmp TO ecif_monitor;

RESET ROLE;
