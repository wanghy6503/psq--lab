-- Roles, schemas and the baseline privilege posture.
--
-- Role layout:
--   ecif_owner    owns every object created by the following migrations; it cannot
--                 log in, so a compromised application session can never become the
--                 object owner and alter structure.
--   ecif_app      the business role; it reaches data only through the controlled
--                 SECURITY DEFINER API, never through direct table DML.
--   ecif_ro       read-only reporting access to the data schemas.
--   ecif_loader   bulk-load access used by the dataset loader.
--   ecif_monitor  statistics access only; may already exist because the cluster
--                 security bootstrap creates it before any migration runs.
--
-- No password is set here. Passwords are assigned out of band with ALTER ROLE so
-- that no credential ever appears in a migration file or in schema history.
-- Roles are cluster-wide, so every CREATE ROLE is guarded and re-runnable.

DO $$
BEGIN
  IF NOT EXISTS (SELECT FROM pg_catalog.pg_roles WHERE rolname = 'ecif_owner') THEN
    CREATE ROLE ecif_owner NOLOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOINHERIT;
  END IF;
  IF NOT EXISTS (SELECT FROM pg_catalog.pg_roles WHERE rolname = 'ecif_app') THEN
    CREATE ROLE ecif_app LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE INHERIT;
  END IF;
  IF NOT EXISTS (SELECT FROM pg_catalog.pg_roles WHERE rolname = 'ecif_ro') THEN
    CREATE ROLE ecif_ro LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE INHERIT;
  END IF;
  IF NOT EXISTS (SELECT FROM pg_catalog.pg_roles WHERE rolname = 'ecif_loader') THEN
    CREATE ROLE ecif_loader LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE INHERIT;
  END IF;
  IF NOT EXISTS (SELECT FROM pg_catalog.pg_roles WHERE rolname = 'ecif_monitor') THEN
    CREATE ROLE ecif_monitor LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE INHERIT;
  END IF;
END
$$;

-- Attributes are asserted rather than assumed, so a role created earlier by the
-- cluster bootstrap ends up with the same posture as one created here.
ALTER ROLE ecif_owner   NOLOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOBYPASSRLS;
ALTER ROLE ecif_app     LOGIN   NOSUPERUSER NOCREATEDB NOCREATEROLE NOBYPASSRLS;
ALTER ROLE ecif_ro      LOGIN   NOSUPERUSER NOCREATEDB NOCREATEROLE NOBYPASSRLS;
ALTER ROLE ecif_loader  LOGIN   NOSUPERUSER NOCREATEDB NOCREATEROLE NOBYPASSRLS;
ALTER ROLE ecif_monitor LOGIN   NOSUPERUSER NOCREATEDB NOCREATEROLE NOBYPASSRLS;

GRANT pg_monitor TO ecif_monitor;

-- A fixed search_path per role removes the object-resolution ambiguity that makes
-- search_path hijacking possible. The business role resolves nothing but the system
-- catalog, so every reference it makes must be schema-qualified.
ALTER ROLE ecif_owner   SET search_path = pg_catalog, pg_temp;
ALTER ROLE ecif_app     SET search_path = pg_catalog, pg_temp;
ALTER ROLE ecif_ro      SET search_path = ecif, poc, compat, pg_catalog, pg_temp;
ALTER ROLE ecif_loader  SET search_path = ecif, poc, compat, pg_catalog, pg_temp;
ALTER ROLE ecif_monitor SET search_path = pg_catalog, pg_temp;

-- Short, predictable limits keep a stuck client from pinning resources or holding
-- back vacuum; the loader needs a longer statement budget for bulk COPY.
ALTER ROLE ecif_app    SET statement_timeout = '15s';
ALTER ROLE ecif_app    SET lock_timeout = '3s';
ALTER ROLE ecif_app    SET idle_in_transaction_session_timeout = '30s';
ALTER ROLE ecif_ro     SET statement_timeout = '60s';
ALTER ROLE ecif_ro     SET idle_in_transaction_session_timeout = '60s';
ALTER ROLE ecif_loader SET statement_timeout = '30min';
ALTER ROLE ecif_loader SET idle_in_transaction_session_timeout = '30min';

-- Nothing is reachable by default; every privilege below is granted explicitly.
DO $$
BEGIN
  EXECUTE format('REVOKE ALL ON DATABASE %I FROM PUBLIC', current_database());
  EXECUTE format('GRANT CONNECT ON DATABASE %I TO ecif_app, ecif_ro, ecif_loader, ecif_monitor',
                 current_database());
END
$$;

REVOKE ALL ON SCHEMA public FROM PUBLIC;

CREATE SCHEMA compat     AUTHORIZATION ecif_owner;
CREATE SCHEMA ecif       AUTHORIZATION ecif_owner;
CREATE SCHEMA poc        AUTHORIZATION ecif_owner;
CREATE SCHEMA ecif_api   AUTHORIZATION ecif_owner;
CREATE SCHEMA model_cmp  AUTHORIZATION ecif_owner;

REVOKE ALL ON SCHEMA compat, ecif, poc, ecif_api, model_cmp FROM PUBLIC;

-- USAGE alone lets a role name an object; it grants no access to the object itself.
GRANT USAGE ON SCHEMA ecif_api TO ecif_app;
GRANT USAGE ON SCHEMA ecif, poc, compat, model_cmp TO ecif_ro, ecif_loader;

-- A new table and a new sequence start with no privilege for anyone but their
-- owner, so they need no further locking down here. A new function is different:
-- it is executable by everyone the moment it exists. Default privileges are not a
-- reliable way to change that, so every function in the migrations that follow is
-- revoked from PUBLIC in the same migration that creates it, before any session
-- could have called it.

CREATE EXTENSION IF NOT EXISTS pgcrypto WITH SCHEMA ecif;
CREATE EXTENSION IF NOT EXISTS amcheck;

-- The statement collector is only installable when the cluster preloads its
-- library; the cluster configuration owns that decision, so this adapts instead of
-- failing the migration.
DO $$
BEGIN
  IF current_setting('shared_preload_libraries', true) LIKE '%pg_stat_statements%' THEN
    CREATE EXTENSION IF NOT EXISTS pg_stat_statements;
  END IF;
END
$$;
