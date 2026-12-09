-- Conversion of a landed attribute row into a target definition.
--
-- The source keeps its option list in fifty pairs of numbered columns and its
-- permission flags in twenty more. The position of a pair is part of what it
-- means, so a pair that is missing leaves a gap rather than pulling the pairs
-- after it forward.
--
-- Anything the source cannot be read unambiguously is isolated rather than
-- repaired: a code with no label, a label with no code, the same code used twice,
-- and a permission flag outside the two values the target understands. Each one is
-- written to the rejection table with enough context to decide about it later, and
-- none of them reaches the definition.

SET ROLE ecif_owner;

CREATE FUNCTION poc.convert_camr_definition(p_atrno text,
                                            p_run_id text,
                                            p_value_type text DEFAULT 'STRING')
RETURNS jsonb
LANGUAGE plpgsql
SET search_path = pg_catalog, pg_temp
AS $$
DECLARE
  v_source   jsonb;
  v_slots    jsonb;
  v_flags    jsonb;
  v_options  jsonb;
  v_kept     jsonb;
  v_document jsonb;
  v_now      timestamptz := clock_timestamp();
BEGIN
  SELECT to_jsonb(d) INTO v_source FROM compat.db_camr_dds d WHERE d.db_camr_atrno = p_atrno;
  IF v_source IS NULL THEN
    RAISE EXCEPTION 'no landed attribute row for %', p_atrno USING ERRCODE = 'JB006';
  END IF;

  -- Every option slot read by its position, with the two halves of the pair kept
  -- apart so that a half-filled slot can be recognised as such.
  SELECT jsonb_agg(jsonb_build_object(
           'ordinal', i,
           'code', v_source ->> ('db_camr_ctlno_' || to_char(i, 'FM00')),
           'label', v_source ->> ('db_camr_ctlnm_' || to_char(i, 'FM00'))) ORDER BY i)
    INTO v_slots
    FROM generate_series(1, 50) AS i;

  INSERT INTO poc.import_reject
    (run_id, source_table, source_key, source_column, reason_code, raw_hash, raw_sample)
  SELECT p_run_id, 'compat.db_camr_dds', p_atrno,
         CASE WHEN s.item ->> 'code' IS NOT NULL THEN 'db_camr_ctlno_' ELSE 'db_camr_ctlnm_' END
           || to_char((s.item ->> 'ordinal')::int, 'FM00'),
         CASE WHEN s.item ->> 'code' IS NOT NULL THEN 'ORPHAN_CODE' ELSE 'ORPHAN_LABEL' END,
         poc.canonical_json_hash(s.item),
         left(coalesce(s.item ->> 'code', s.item ->> 'label'), 120)
    FROM jsonb_array_elements(v_slots) AS s(item)
   WHERE (s.item ->> 'code' IS NULL) <> (s.item ->> 'label' IS NULL);

  -- A code used by more than one complete slot cannot be resolved into a single
  -- option, so every slot that uses it is isolated; none of them is allowed to win.
  INSERT INTO poc.import_reject
    (run_id, source_table, source_key, source_column, reason_code, raw_hash, raw_sample)
  SELECT p_run_id, 'compat.db_camr_dds', p_atrno,
         'db_camr_ctlno_' || to_char((s.item ->> 'ordinal')::int, 'FM00'), 'DUPLICATE_CODE',
         poc.canonical_json_hash(s.item), left(s.item ->> 'code', 120)
    FROM jsonb_array_elements(v_slots) AS s(item)
   WHERE s.item ->> 'code' IS NOT NULL AND s.item ->> 'label' IS NOT NULL
     AND EXISTS (SELECT FROM jsonb_array_elements(v_slots) AS o(item)
                  WHERE o.item ->> 'code' = s.item ->> 'code'
                    AND o.item ->> 'label' IS NOT NULL
                    AND o.item ->> 'ordinal' <> s.item ->> 'ordinal');

  SELECT coalesce(jsonb_agg(s.item ORDER BY (s.item ->> 'ordinal')::int), '[]'::jsonb)
    INTO v_kept
    FROM jsonb_array_elements(v_slots) AS s(item)
   WHERE s.item ->> 'code' IS NOT NULL AND s.item ->> 'label' IS NOT NULL
     AND NOT EXISTS (SELECT FROM jsonb_array_elements(v_slots) AS o(item)
                      WHERE o.item ->> 'code' = s.item ->> 'code'
                        AND o.item ->> 'label' IS NOT NULL
                        AND o.item ->> 'ordinal' <> s.item ->> 'ordinal');
  v_options := v_kept;

  SELECT jsonb_agg(jsonb_build_object(
           'ordinal', i,
           'flag', (v_source ->> ('db_camr_empfg_' || to_char(i, 'FM00')))::numeric) ORDER BY i)
    INTO v_flags
    FROM generate_series(1, 20) AS i;

  -- The meaning of a permission slot is not recorded anywhere, so the target keeps
  -- the position and the flag and invents no name. A flag outside the two values
  -- the target understands is not guessed at either.
  INSERT INTO poc.import_reject
    (run_id, source_table, source_key, source_column, reason_code, raw_hash, raw_sample)
  SELECT p_run_id, 'compat.db_camr_dds', p_atrno,
         'db_camr_empfg_' || to_char((f.item ->> 'ordinal')::int, 'FM00'), 'UNKNOWN_PERMISSION',
         poc.canonical_json_hash(f.item), f.item ->> 'flag'
    FROM jsonb_array_elements(v_flags) AS f(item)
   WHERE f.item ->> 'flag' IS NOT NULL AND (f.item ->> 'flag')::numeric NOT IN (0, 1);

  SELECT coalesce(jsonb_agg(jsonb_build_object('ordinal', (f.item ->> 'ordinal')::int,
                                               'flag', (f.item ->> 'flag')::numeric)
                            ORDER BY (f.item ->> 'ordinal')::int), '[]'::jsonb)
    INTO v_flags
    FROM jsonb_array_elements(v_flags) AS f(item)
   WHERE f.item ->> 'flag' IS NOT NULL AND (f.item ->> 'flag')::numeric IN (0, 1);

  v_document := jsonb_build_object('options', v_options, 'permissions', v_flags);

  INSERT INTO ecif.ecif_camr_meta
    (atrno, note, pbrno, kintp, kinlen, spcd, logfg, logdy, custp, status,
     defval, flg1, flg2, flg3, flg4, flg5, kinbr, trmseq, tlrno, supno, txday, txtime,
     version, value_type, nullable, cust_scope, active, max_value_bytes, created_at, updated_at)
  SELECT d.db_camr_atrno, coalesce(d.db_camr_note, 'converted ' || d.db_camr_atrno),
         coalesce(d.db_camr_pbrno, 0)::smallint,
         d.db_camr_kintp::smallint, d.db_camr_kinlen::smallint, d.db_camr_spcd::smallint,
         d.db_camr_logfg::smallint, d.db_camr_logdy::smallint, d.db_camr_custp::smallint,
         'A', d.db_camr_defval, d.db_camr_flg1, d.db_camr_flg2, d.db_camr_flg3, d.db_camr_flg4, d.db_camr_flg5,
         d.db_camr_kinbr::smallint, d.db_camr_trmseq::smallint, d.db_camr_tlrno, d.db_camr_supno,
         d.db_camr_txday::integer, d.db_camr_txtime::integer,
         1, p_value_type, false, 'A', true, 256, v_now, v_now
    FROM compat.db_camr_dds d
   WHERE d.db_camr_atrno = p_atrno
      ON CONFLICT (atrno) DO UPDATE SET updated_at = excluded.updated_at,
                                        version = ecif_camr_meta.version + 1;

  INSERT INTO ecif.ecif_camr_json (atrno, attr_json, checksum, updated_at)
  VALUES (p_atrno, v_document, poc.canonical_json_hash(v_document), v_now)
      ON CONFLICT (atrno) DO UPDATE SET attr_json = excluded.attr_json,
                                        checksum = excluded.checksum,
                                        updated_at = excluded.updated_at;

  INSERT INTO poc.attribute_definition_history (atrno, version, meta_snapshot, definition_snapshot, recorded_at)
  SELECT m.atrno, m.version, to_jsonb(m), v_document, v_now
    FROM ecif.ecif_camr_meta m
   WHERE m.atrno = p_atrno
      ON CONFLICT (atrno, version) DO NOTHING;

  RETURN v_document;
END;
$$;

REVOKE ALL ON FUNCTION poc.convert_camr_definition(text, text, text) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION poc.convert_camr_definition(text, text, text) TO ecif_loader;

RESET ROLE;
