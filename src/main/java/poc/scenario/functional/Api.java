package poc.scenario.functional;

import com.fasterxml.jackson.databind.JsonNode;
import poc.infra.Json;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

/**
 * Calls to the controlled attribute interface, with the request identity handled for the caller.
 *
 * <p>Every change carries a request identifier and the hash of the business intent behind it. A
 * retry of the same logical change reuses both, which is what lets the database recognise it; a
 * different change must use a new identifier.
 */
final class Api {

    /** What one call reported, kept in the form the database returned it. */
    record Result(String status, long rowVersion, List<String> changedKeys, List<String> deletedKeys, JsonNode raw) {

        static Result of(String json) {
            JsonNode n = Json.parse(json);
            return new Result(n.path("status").asText(), n.path("rowVersion").asLong(),
                    names(n.path("changedKeys")), names(n.path("deletedKeys")), n);
        }

        private static List<String> names(JsonNode array) {
            return array.isArray() ? array.valueStream().map(JsonNode::asText).toList() : List.of();
        }

        boolean applied() {
            return "APPLIED".equals(status);
        }
    }

    private Api() {
    }

    static Result upsert(Connection c, UUID id, String hash, String custId, Long expectedVersion,
                         String change, String actor, Instant logicalTime, String runId) throws SQLException {
        return call(c, "SELECT ecif_api.upsert_attributes(?, ?, ?, ?, ?, ?, ?, ?)",
                id, hash, custId, expectedVersion, change, actor, logicalTime, runId);
    }

    static Result patch(Connection c, UUID id, String hash, String custId, Long expectedVersion,
                        String change, String actor, Instant logicalTime, String runId) throws SQLException {
        return call(c, "SELECT ecif_api.patch_attributes(?, ?, ?, ?, ?, ?, ?, ?)",
                id, hash, custId, expectedVersion, change, actor, logicalTime, runId);
    }

    static Result deleteKeys(Connection c, UUID id, String hash, String custId, Long expectedVersion,
                             String[] keys, String actor, Instant logicalTime, String runId) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT ecif_api.delete_attribute_keys(?, ?, ?, ?, ?, ?, ?, ?)")) {
            ps.setObject(1, id);
            ps.setString(2, hash);
            ps.setString(3, custId);
            setNullableLong(ps, 4, expectedVersion);
            ps.setArray(5, c.createArrayOf("text", keys));
            ps.setString(6, actor);
            ps.setObject(7, OffsetDateTime.ofInstant(logicalTime, ZoneOffset.UTC));
            ps.setString(8, runId);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return Result.of(rs.getString(1));
            }
        }
    }

    static JsonNode getAttributes(Connection c, String custId) throws SQLException {
        String json = text(c, "SELECT ecif_api.get_attributes(?)", custId);
        return json == null ? null : Json.parse(json);
    }

    static JsonNode getAttribute(Connection c, String custId, String atrno) throws SQLException {
        String json;
        try (PreparedStatement ps = c.prepareStatement("SELECT ecif_api.get_attribute(?, ?)")) {
            ps.setString(1, custId);
            ps.setString(2, atrno);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                json = rs.getString(1);
            }
        }
        return json == null ? null : Json.parse(json);
    }

    /** Customer identifiers whose attribute holds exactly the given value, in key order. */
    static List<String> find(Connection c, String atrno, String valueJson, String after, int limit)
            throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT cust_id FROM ecif_api.find_customers_by_attribute(?, ?::jsonb, ?, ?) ORDER BY cust_id")) {
            ps.setString(1, atrno);
            ps.setString(2, valueJson);
            ps.setString(3, after);
            ps.setInt(4, limit);
            try (ResultSet rs = ps.executeQuery()) {
                List<String> out = new java.util.ArrayList<>();
                while (rs.next()) {
                    out.add(rs.getString(1));
                }
                return out;
            }
        }
    }

    /** Every identifier the predicate matches, paging until the server returns a short page. */
    static List<String> findAll(Connection c, String atrno, String valueJson) throws SQLException {
        List<String> all = new java.util.ArrayList<>();
        String after = null;
        while (true) {
            List<String> page = find(c, atrno, valueJson, after, 1000);
            all.addAll(page);
            if (page.size() < 1000) {
                return all;
            }
            after = page.getLast();
        }
    }

    private static Result call(Connection c, String sql, UUID id, String hash, String custId,
                               Long expectedVersion, String change, String actor,
                               Instant logicalTime, String runId) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setObject(1, id);
            ps.setString(2, hash);
            ps.setString(3, custId);
            setNullableLong(ps, 4, expectedVersion);
            ps.setString(5, change);
            ps.setString(6, actor);
            ps.setObject(7, OffsetDateTime.ofInstant(logicalTime, ZoneOffset.UTC));
            ps.setString(8, runId);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return Result.of(rs.getString(1));
            }
        }
    }

    private static void setNullableLong(PreparedStatement ps, int index, Long value) throws SQLException {
        if (value == null) {
            ps.setNull(index, java.sql.Types.BIGINT);
        } else {
            ps.setLong(index, value);
        }
    }

    private static String text(Connection c, String sql, String arg) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, arg);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getString(1);
            }
        }
    }
}
