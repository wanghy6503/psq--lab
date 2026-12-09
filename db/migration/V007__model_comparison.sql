-- Two alternative shapes for the same attribute data, kept apart from the main
-- model so a comparison measures the shape and nothing else.
--
-- The main model stores a key straight to its value and keeps who changed it in
-- the audit trail. The envelope shape repeats four fields of bookkeeping inside
-- every attribute of every document, which is the arrangement the source system
-- uses. The typed shape puts every attribute in its own row with a column per
-- type. All three hold the same attributes for the same customers, so a query
-- written against one has an exact counterpart in the others.

SET ROLE ecif_owner;

-- Same customers, same values, but each value wrapped in its own metadata object.
-- The point of measuring this shape is the document size it produces: once a
-- document grows past the point where the row no longer fits on a page, every
-- update rewrites the whole document rather than part of a page.
CREATE TABLE model_cmp.cust_attr_envelope (
  cust_id     varchar(20) PRIMARY KEY REFERENCES poc.customer_registry (cust_id),
  attr_json   jsonb NOT NULL DEFAULT '{}'::jsonb,
  row_version bigint NOT NULL CHECK (row_version >= 0),
  created_at  timestamptz NOT NULL,
  updated_at  timestamptz NOT NULL,
  CONSTRAINT cust_attr_envelope_object CHECK (jsonb_typeof(attr_json) = 'object')
) WITH (fillfactor = 85);

-- One row per attribute per customer. Exactly one of the value columns carries the
-- value; which one is decided by the attribute's declared type, and the constraint
-- below keeps a row from carrying two readings of the same fact.
CREATE TABLE model_cmp.cust_attr_value (
  cust_id            varchar(20) NOT NULL REFERENCES poc.customer_registry (cust_id),
  atrno              varchar(4) NOT NULL,
  definition_version bigint NOT NULL CHECK (definition_version >= 1),
  value_text         text,
  value_number       numeric,
  value_boolean      boolean,
  value_date         date,
  value_json         jsonb,
  value_is_null      boolean NOT NULL DEFAULT false,
  updated_at         timestamptz NOT NULL,
  updated_by         varchar(20),
  PRIMARY KEY (cust_id, atrno),
  CONSTRAINT cust_attr_value_one_of CHECK (
    (CASE WHEN value_text    IS NOT NULL THEN 1 ELSE 0 END
     + CASE WHEN value_number  IS NOT NULL THEN 1 ELSE 0 END
     + CASE WHEN value_boolean IS NOT NULL THEN 1 ELSE 0 END
     + CASE WHEN value_date    IS NOT NULL THEN 1 ELSE 0 END
     + CASE WHEN value_json    IS NOT NULL THEN 1 ELSE 0 END
     + CASE WHEN value_is_null THEN 1 ELSE 0 END) = 1
  )
);

-- Assembling one customer means gathering that customer's rows, and a range query
-- on one attribute means scanning one attribute's rows; the two indexes are what
-- make each of those a different cost from the document model's single row read.
CREATE INDEX cust_attr_value_attribute_number_idx
  ON model_cmp.cust_attr_value (atrno, value_number) WHERE value_number IS NOT NULL;
CREATE INDEX cust_attr_value_attribute_text_idx
  ON model_cmp.cust_attr_value (atrno, value_text) WHERE value_text IS NOT NULL;

RESET ROLE;
