-- The canonical form of a value, computed without a function call per scalar.
--
-- The text this produces is the same text as before, character for character: an
-- object's keys still come out in the order of their bytes, an array keeps its
-- order, a number is still reduced to its shortest exact plain form with one
-- spelling for zero, and a string is still left as it is. Only the way it gets
-- there changes.
--
-- Before, every value inside a document cost a function call of its own, so a
-- table of thirty thousand documents cost hundreds of thousands of them and a
-- whole-table hash ran long enough to outlive a client's patience. Scalars are now
-- handled where they are found and only a value that contains other values is
-- descended into, which is a small minority of them. Marking the result safe for
-- parallel workers lets a whole-table hash use more than one.

SET ROLE ecif_owner;

CREATE OR REPLACE FUNCTION poc.canonical_json(p_value jsonb)
RETURNS text
LANGUAGE plpgsql
IMMUTABLE
PARALLEL SAFE
SET search_path = pg_catalog, pg_temp
AS $$
DECLARE
  v_type text := jsonb_typeof(p_value);
  v_out  text;
BEGIN
  IF p_value IS NULL OR v_type = 'null' THEN
    RETURN 'null';
  ELSIF v_type = 'object' THEN
    SELECT coalesce('{' || string_agg(
             to_jsonb(e.key)::text || ':' ||
             CASE jsonb_typeof(e.value)
               WHEN 'object' THEN poc.canonical_json(e.value)
               WHEN 'array'  THEN poc.canonical_json(e.value)
               WHEN 'number' THEN trim_scale((e.value #>> '{}')::numeric)::text
               WHEN 'null'   THEN 'null'
               ELSE e.value::text
             END,
             ',' ORDER BY convert_to(e.key, 'UTF8')) || '}', '{}')
      INTO v_out
      FROM jsonb_each(p_value) AS e;
    RETURN v_out;
  ELSIF v_type = 'array' THEN
    SELECT coalesce('[' || string_agg(
             CASE jsonb_typeof(e.value)
               WHEN 'object' THEN poc.canonical_json(e.value)
               WHEN 'array'  THEN poc.canonical_json(e.value)
               WHEN 'number' THEN trim_scale((e.value #>> '{}')::numeric)::text
               WHEN 'null'   THEN 'null'
               ELSE e.value::text
             END,
             ',' ORDER BY e.ord) || ']', '[]')
      INTO v_out
      FROM jsonb_array_elements(p_value) WITH ORDINALITY AS e(value, ord);
    RETURN v_out;
  ELSIF v_type = 'number' THEN
    RETURN trim_scale((p_value #>> '{}')::numeric)::text;
  ELSE
    RETURN p_value::text;
  END IF;
END;
$$;

CREATE OR REPLACE FUNCTION poc.canonical_json_hash(p_value jsonb)
RETURNS text
LANGUAGE sql
IMMUTABLE
PARALLEL SAFE
SET search_path = pg_catalog, pg_temp
AS $$
  SELECT encode(sha256(convert_to(poc.canonical_json(p_value), 'UTF8')), 'hex');
$$;

RESET ROLE;
