package poc.datagen;

import java.util.List;

/**
 * Column layout of every table the generator fills.
 *
 * <p>The layout is part of the semantic hash: a row is hashed as a JSON object whose keys are the
 * column names and whose values are rendered by type, so a column that is never written still
 * contributes its name and a null. Keeping the full layout here is what lets the generator compute
 * the same hash the database computes without reading the catalog first.
 */
public final class Tables {

    public enum Kind { TEXT, CHARN, SMALLINT, INTEGER, BIGINT, NUMERIC, BOOLEAN, DATE, TIMESTAMPTZ, JSONB }

    /** One column: its name, how its value is rendered, and the widest value its type accepts. */
    public record Column(String name, Kind kind, int size, long bound) {
        public static Column text(String name, int size) { return new Column(name, Kind.TEXT, size, 0); }
        public static Column charn(String name, int size) { return new Column(name, Kind.CHARN, size, 0); }
        public static Column smallint(String name, long bound) { return new Column(name, Kind.SMALLINT, 0, bound); }
        public static Column integer(String name, long bound) { return new Column(name, Kind.INTEGER, 0, bound); }
        public static Column bigint(String name, long bound) { return new Column(name, Kind.BIGINT, 0, bound); }
        public static Column numeric(String name) { return new Column(name, Kind.NUMERIC, 0, 0); }
        public static Column bool(String name) { return new Column(name, Kind.BOOLEAN, 0, 0); }
        public static Column date(String name) { return new Column(name, Kind.DATE, 0, 0); }
        public static Column timestamptz(String name) { return new Column(name, Kind.TIMESTAMPTZ, 0, 0); }
        public static Column jsonb(String name) { return new Column(name, Kind.JSONB, 0, 0); }
    }

    public record Table(String qualifiedName, List<Column> columns, List<String> primaryKey) {
        public String shortName() { return qualifiedName.substring(qualifiedName.indexOf('.') + 1); }
        public int indexOf(String column) {
            for (int i = 0; i < columns.size(); i++) {
                if (columns.get(i).name().equals(column)) { return i; }
            }
            throw new IllegalArgumentException(qualifiedName + " has no column " + column);
        }
    }

    private Tables() {
    }

    public static final Table DB_CIFPSN_DDS = new Table("ecif.db_cifpsn_dds",
            List.of(Column.text("db_cifpsn_pidno", 10),
                    Column.text("db_cifpsn_name", 54),
                    Column.text("db_cifpsn_addr", 68),
                    Column.smallint("db_cifpsn_zipno1", 999L),
                    Column.smallint("db_cifpsn_zipno2", 99L),
                    Column.smallint("db_cifpsn_actaddr", 9L),
                    Column.integer("db_cifpsn_ludate", 99999999L),
                    Column.bigint("db_cifpsn_luactno", 999999999999L),
                    Column.integer("db_cifpsn_birday", 99999999L),
                    Column.smallint("db_cifpsn_type", 9L),
                    Column.integer("db_cifpsn_agreedt", 99999999L),
                    Column.text("db_cifpsn_hzone", 4),
                    Column.text("db_cifpsn_hsrno", 10),
                    Column.text("db_cifpsn_ozone", 4),
                    Column.text("db_cifpsn_osrno", 10),
                    Column.text("db_cifpsn_oext", 10),
                    Column.text("db_cifpsn_fzone", 4),
                    Column.text("db_cifpsn_fsrno", 10),
                    Column.smallint("db_cifpsn_agrbrno", 999L),
                    Column.text("db_cifpsn_nation", 4),
                    Column.text("db_cifpsn_spno", 2),
                    Column.text("db_cifpsn_email", 40),
                    Column.integer("db_cifpsn_opendt", 99999999L),
                    Column.text("db_cifpsn_tlrno", 2),
                    Column.smallint("db_cifpsn_brno", 999L),
                    Column.text("db_cifpsn_agentid", 10),
                    Column.smallint("db_cifpsn_birtype", 9L),
                    Column.text("db_cifpsn_foreid", 10),
                    Column.text("db_cifpsn_cphone", 10),
                    Column.text("db_cifpsn_passport", 10),
                    Column.smallint("db_cifpsn_taxcd", 99L),
                    Column.smallint("db_cifpsn_bcode", 9999L),
                    Column.smallint("db_cifpsn_flag", 9L),
                    Column.text("db_cifpsn_cttaddr", 68),
                    Column.smallint("db_cifpsn_cttzip1", 999L),
                    Column.smallint("db_cifpsn_cttzip2", 99L),
                    Column.integer("db_cifpsn_cttdate", 99999999L),
                    Column.smallint("db_cifpsn_cttbrno", 999L),
                    Column.text("db_cifpsn_ctttlrno", 2),
                    Column.text("db_cifpsn_cttspno", 2),
                    Column.smallint("db_cifpsn_slipflg", 9L),
                    Column.smallint("db_cifpsn_emailcd", 9L),
                    Column.smallint("db_cifpsn_btflag", 9L),
                    Column.text("db_cifpsn_perflg", 1),
                    Column.text("db_cifpsn_cttzone", 4),
                    Column.text("db_cifpsn_cttsrno", 10),
                    Column.text("db_cifpsn_cmpname", 54),
                    Column.integer("db_cifpsn_isudt", 99999999L),
                    Column.integer("db_cifpsn_expdt", 99999999L),
                    Column.smallint("db_cifpsn_class", 99L),
                    Column.smallint("db_cifpsn_extcnt", 9999L)),
            List.of("db_cifpsn_pidno"));

    public static final Table DB_CIFCMP_DDS = new Table("ecif.db_cifcmp_dds",
            List.of(Column.text("db_cifcmp_entpno", 8),
                    Column.text("db_cifcmp_pidno", 10),
                    Column.text("db_cifcmp_name", 26),
                    Column.text("db_cifcmp_cname", 12),
                    Column.text("db_cifcmp_cname2", 42),
                    Column.smallint("db_cifcmp_actaddr", 9L),
                    Column.smallint("db_cifcmp_zipno1", 999L),
                    Column.smallint("db_cifcmp_zipno2", 99L),
                    Column.text("db_cifcmp_addr", 68),
                    Column.text("db_cifcmp_hentpno", 8),
                    Column.integer("db_cifcmp_ludate", 99999999L),
                    Column.bigint("db_cifcmp_luactno", 999999999999L),
                    Column.integer("db_cifcmp_birday", 99999999L),
                    Column.smallint("db_cifcmp_type", 9L),
                    Column.text("db_cifcmp_czone", 4),
                    Column.text("db_cifcmp_csrno", 10),
                    Column.text("db_cifcmp_cext", 10),
                    Column.text("db_cifcmp_ozone", 4),
                    Column.text("db_cifcmp_osrno", 10),
                    Column.text("db_cifcmp_oext", 10),
                    Column.text("db_cifcmp_fzone", 4),
                    Column.text("db_cifcmp_fsrno", 10),
                    Column.text("db_cifcmp_nation", 4),
                    Column.text("db_cifcmp_spno", 2),
                    Column.integer("db_cifcmp_opendt", 99999999L),
                    Column.text("db_cifcmp_tlrno", 2),
                    Column.smallint("db_cifcmp_brno", 999L),
                    Column.text("db_cifcmp_email", 40),
                    Column.text("db_cifcmp_alliance", 4),
                    Column.smallint("db_cifcmp_birtype", 9L),
                    Column.text("db_cifcmp_bkind", 6),
                    Column.text("db_cifcmp_cphone", 10),
                    Column.integer("db_cifcmp_crdate", 99999999L),
                    Column.smallint("db_cifcmp_taxcd", 99L),
                    Column.smallint("db_cifcmp_bcode", 9999L),
                    Column.smallint("db_cifcmp_flag", 9L),
                    Column.text("db_cifcmp_cttaddr", 68),
                    Column.smallint("db_cifcmp_cttzip1", 999L),
                    Column.smallint("db_cifcmp_cttzip2", 99L),
                    Column.integer("db_cifcmp_cttdate", 99999999L),
                    Column.smallint("db_cifcmp_cttbrno", 999L),
                    Column.text("db_cifcmp_ctttlrno", 2),
                    Column.text("db_cifcmp_cttspno", 2),
                    Column.integer("db_cifcmp_nmdate", 99999999L),
                    Column.smallint("db_cifcmp_emailcd", 9L),
                    Column.smallint("db_cifcmp_btflag", 9L),
                    Column.text("db_cifcmp_regist", 1),
                    Column.text("db_cifcmp_cttzone", 4),
                    Column.text("db_cifcmp_cttsrno", 10),
                    Column.smallint("db_cifcmp_class", 99L),
                    Column.smallint("db_cifcmp_extcnt", 9999L)),
            List.of("db_cifcmp_entpno"));

    public static final Table DB_ACTPSN_DDS = new Table("ecif.db_actpsn_dds",
            List.of(Column.bigint("db_actpsn_actno", 999999999999L),
                    Column.text("db_actpsn_name", 54),
                    Column.text("db_actpsn_addr", 68),
                    Column.smallint("db_actpsn_zipno1", 999L),
                    Column.smallint("db_actpsn_zipno2", 99L),
                    Column.integer("db_actpsn_ludate", 99999999L),
                    Column.text("db_actpsn_tlrno", 2),
                    Column.text("db_actpsn_ozone", 4),
                    Column.text("db_actpsn_osrno", 10),
                    Column.text("db_actpsn_oext", 10),
                    Column.smallint("db_actpsn_nmflg", 9L),
                    Column.smallint("db_actpsn_adrflg", 9L),
                    Column.smallint("db_actpsn_lubrno", 999L),
                    Column.smallint("db_actpsn_extcnt", 9999L),
                    Column.text("db_actpsn_cphone", 10)),
            List.of("db_actpsn_actno"));

    public static final Table DB_ACTCMP_DDS = new Table("ecif.db_actcmp_dds",
            List.of(Column.bigint("db_actcmp_actno", 999999999999L),
                    Column.text("db_actcmp_cmpname", 54),
                    Column.text("db_actcmp_addr", 68),
                    Column.smallint("db_actcmp_zipno1", 999L),
                    Column.smallint("db_actcmp_zipno2", 99L),
                    Column.text("db_actcmp_tlrno", 2),
                    Column.integer("db_actcmp_ludate", 99999999L),
                    Column.text("db_actcmp_hentpno", 8),
                    Column.text("db_actcmp_czone", 4),
                    Column.text("db_actcmp_csrno", 10),
                    Column.text("db_actcmp_cext", 10),
                    Column.text("db_actcmp_cphone", 10),
                    Column.smallint("db_actcmp_nmflg", 9L),
                    Column.smallint("db_actcmp_adrflg", 9L),
                    Column.smallint("db_actcmp_lubrno", 999L),
                    Column.integer("db_actcmp_nmdate", 99999999L),
                    Column.smallint("db_actcmp_extcnt", 9999L)),
            List.of("db_actcmp_actno"));

    public static final Table ECIF_CAMR_META = new Table("ecif.ecif_camr_meta",
            List.of(Column.text("atrno", 4),
                    Column.text("note", 60),
                    Column.smallint("pbrno", 999L),
                    Column.smallint("kintp", 9L),
                    Column.smallint("kinlen", 99L),
                    Column.smallint("spcd", 9L),
                    Column.smallint("logfg", 9L),
                    Column.smallint("logdy", 9L),
                    Column.smallint("custp", 9L),
                    Column.text("status", 1),
                    Column.text("defval", 10),
                    Column.text("flg1", 1),
                    Column.text("flg2", 1),
                    Column.text("flg3", 1),
                    Column.text("flg4", 1),
                    Column.text("flg5", 1),
                    Column.smallint("kinbr", 999L),
                    Column.smallint("trmseq", 9999L),
                    Column.text("tlrno", 2),
                    Column.text("supno", 2),
                    Column.integer("txday", 99999999L),
                    Column.integer("txtime", 999999L),
                    Column.bigint("version", 9223372036854775807L),
                    Column.text("value_type", 8),
                    Column.bool("nullable"),
                    Column.charn("cust_scope", 1),
                    Column.bool("active"),
                    Column.text("unit", 16),
                    Column.smallint("numeric_precision", 38L),
                    Column.smallint("numeric_scale", 38L),
                    Column.integer("max_items", 1000L),
                    Column.integer("max_value_bytes", 262144L),
                    Column.timestamptz("created_at"),
                    Column.timestamptz("updated_at")),
            List.of("atrno"));

    public static final Table ECIF_CAMR_JSON = new Table("ecif.ecif_camr_json",
            List.of(Column.text("atrno", 4),
                    Column.jsonb("attr_json"),
                    Column.text("checksum", 64),
                    Column.timestamptz("updated_at")),
            List.of("atrno"));

    public static final Table ATTRIBUTE_DEFINITION_HISTORY = new Table("poc.attribute_definition_history",
            List.of(Column.text("atrno", 4),
                    Column.bigint("version", 9223372036854775807L),
                    Column.jsonb("meta_snapshot"),
                    Column.jsonb("definition_snapshot"),
                    Column.timestamptz("recorded_at")),
            List.of("atrno", "version"));

    public static final Table CUSTOMER_REGISTRY = new Table("poc.customer_registry",
            List.of(Column.text("cust_id", 20),
                    Column.charn("cust_kind", 1),
                    Column.text("person_id", 10),
                    Column.text("company_id", 8),
                    Column.bigint("attr_version", 9223372036854775807L)),
            List.of("cust_id"));

    public static final Table ACCOUNT_OWNER = new Table("poc.account_owner",
            List.of(Column.text("cust_id", 20),
                    Column.charn("account_kind", 1),
                    Column.bigint("account_no", 999999999999L),
                    Column.bigint("person_account_no", 999999999999L),
                    Column.bigint("company_account_no", 999999999999L)),
            List.of("account_kind", "account_no"));

    public static final Table ECIF_CUST_ATTR = new Table("ecif.ecif_cust_attr",
            List.of(Column.text("cust_id", 20),
                    Column.jsonb("attr_json"),
                    Column.bigint("row_version", 9223372036854775807L),
                    Column.text("checksum", 64),
                    Column.text("operator", 20),
                    Column.timestamptz("created_at"),
                    Column.timestamptz("updated_at")),
            List.of("cust_id"));

    public static final Table CUSTOMER_ATTR_AUDIT = new Table("poc.customer_attr_audit",
            List.of(Column.bigint("audit_id", 9223372036854775807L),
                    Column.timestamptz("at"),
                    Column.text("origin", 8),
                    Column.text("request_id", 36),
                    Column.text("cust_id", 20),
                    Column.bigint("old_version", 9223372036854775807L),
                    Column.bigint("new_version", 9223372036854775807L),
                    Column.bool("before_exists"),
                    Column.bool("after_exists"),
                    Column.jsonb("patch"),
                    Column.text("before_hash", 64),
                    Column.text("after_hash", 64),
                    Column.text("actor", 20)),
            List.of("at", "audit_id"));

    public static final Table WEBHOOK_REGISTRY = new Table("poc.webhook_registry",
            List.of(Column.text("webhook_id", 36),
                    Column.text("name", 60),
                    Column.text("protocol", 10),
                    Column.text("endpoint_url", 256),
                    Column.text("secret_key", 128),
                    Column.text("retry_policy", 20),
                    Column.text("filter_logic", 5),
                    Column.text("status", 1),
                    Column.timestamptz("created_at"),
                    Column.timestamptz("updated_at")),
            List.of("webhook_id"));

    public static final Table WEBHOOK_FILTER = new Table("poc.webhook_filter",
            List.of(Column.text("filter_id", 36),
                    Column.text("webhook_id", 36),
                    Column.text("field_path", 100),
                    Column.text("operator", 10),
                    Column.text("field_value", 500),
                    Column.smallint("priority", 999L),
                    Column.text("status", 1),
                    Column.timestamptz("created_at"),
                    Column.timestamptz("updated_at")),
            List.of("filter_id"));

    public static final Table WEBHOOK_EVENT = new Table("poc.webhook_event",
            List.of(Column.text("event_id", 36),
                    Column.timestamptz("created_at"),
                    Column.text("webhook_id", 36),
                    Column.text("cust_id", 20),
                    Column.text("atrno", 4),
                    Column.text("event_type", 10),
                    Column.jsonb("payload"),
                    Column.text("filter_match", 1),
                    Column.smallint("http_status", 999L),
                    Column.text("send_status", 10),
                    Column.smallint("retry_count", 999L),
                    Column.timestamptz("sent_at")),
            List.of("created_at", "event_id"));

    public static final Table CUST_ATTR_ENVELOPE = new Table("model_cmp.cust_attr_envelope",
            List.of(Column.text("cust_id", 20),
                    Column.jsonb("attr_json"),
                    Column.bigint("row_version", 9223372036854775807L),
                    Column.timestamptz("created_at"),
                    Column.timestamptz("updated_at")),
            List.of("cust_id"));

    public static final Table CUST_ATTR_VALUE = new Table("model_cmp.cust_attr_value",
            List.of(Column.text("cust_id", 20),
                    Column.text("atrno", 4),
                    Column.bigint("definition_version", 9223372036854775807L),
                    Column.text("value_text", 0),
                    Column.numeric("value_number"),
                    Column.bool("value_boolean"),
                    Column.date("value_date"),
                    Column.jsonb("value_json"),
                    Column.bool("value_is_null"),
                    Column.timestamptz("updated_at"),
                    Column.text("updated_by", 20)),
            List.of("cust_id", "atrno"));

    /** Load order: a table only appears after every table it points at. */
    public static final List<Table> LOAD_ORDER = List.of(
            ECIF_CAMR_META, ECIF_CAMR_JSON, ATTRIBUTE_DEFINITION_HISTORY,
            DB_CIFPSN_DDS, DB_CIFCMP_DDS, DB_ACTPSN_DDS, DB_ACTCMP_DDS,
            CUSTOMER_REGISTRY, ACCOUNT_OWNER, ECIF_CUST_ATTR, CUSTOMER_ATTR_AUDIT,
            WEBHOOK_REGISTRY, WEBHOOK_FILTER, WEBHOOK_EVENT);

    /** The two alternative attribute shapes, loaded only when the data set asks for them. */
    public static final List<Table> COMPARISON_ORDER = List.of(CUST_ATTR_ENVELOPE, CUST_ATTR_VALUE);
}
