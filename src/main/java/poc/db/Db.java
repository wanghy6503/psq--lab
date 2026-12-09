package poc.db;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import poc.infra.Pki;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.Properties;
import java.util.stream.Collectors;

/**
 * JDBC access from the control node. Connections always use TLS with full certificate and host name
 * verification against the private CA; a multi-host URL lets the driver find the current primary.
 */
public final class Db {

    public static final String DATABASE = "ecif";

    private Db() {
    }

    /** Multi-host URL; {@code target} is primary, secondary, preferSecondary or any. */
    public static String url(List<String> hosts, int port, String database, String target) {
        return url(hosts, port, database, target, 30);
    }

    /**
     * @param socketTimeoutSeconds how long a read may block; short for interactive and workload
     *                             connections so a vanished server is noticed, long for batch queries
     */
    public static String url(List<String> hosts, int port, String database, String target, int socketTimeoutSeconds) {
        String hostList = hosts.stream().map(h -> h + ":" + port).collect(Collectors.joining(","));
        return "jdbc:postgresql://" + hostList + "/" + database
                + "?targetServerType=" + target
                + "&hostRecheckSeconds=2"
                + "&sslmode=verify-full"
                + "&sslrootcert=" + Pki.caFile()
                + "&connectTimeout=5&loginTimeout=15&socketTimeout=" + socketTimeoutSeconds + "&tcpKeepAlive=true"
                + "&ApplicationName=poc-harness";
    }

    public static Properties credentials(String role) {
        Properties p = new Properties();
        p.setProperty("user", role);
        p.setProperty("password", Pki.secret(role));
        return p;
    }

    /**
     * Sets a login role password. The password is sent in clear text (over TLS) so the password
     * policy extension can still check it, while audit logging, statement logging, error-statement
     * logging and utility tracking in pg_stat_statements are switched off for this statement only,
     * so the value never reaches a log or a statistics view. Requires a superuser connection.
     */
    public static void setPassword(Connection c, String role, String password) throws SQLException {
        if (!role.matches("[a-z_][a-z0-9_]*") || !password.matches("[A-Za-z0-9]{16,}")) {
            throw new IllegalArgumentException("unexpected role name or generated password format for " + role);
        }
        boolean auto = c.getAutoCommit();
        c.setAutoCommit(false);
        try (Statement st = c.createStatement()) {
            st.execute("set local pgaudit.log = 'none'");
            st.execute("set local log_statement = 'none'");
            st.execute("set local log_min_error_statement = 'panic'");
            st.execute("set local log_min_duration_statement = -1");
            st.execute("set local pg_stat_statements.track_utility = off");
            st.execute("alter role " + role + " password '" + password + "'");
            c.commit();
        } catch (SQLException e) {
            c.rollback();
            throw e;
        } finally {
            c.setAutoCommit(auto);
        }
    }

    /**
     * True when the role can already log in with its generated password. Setting the same password
     * again would be refused by the password reuse policy, so callers set it only when this is false.
     */
    public static boolean passwordCurrent(List<String> hosts, String role) {
        try (Connection c = connect(hosts, "postgres", role, "any")) {
            return c.isValid(5);
        } catch (SQLException e) {
            return false;
        }
    }

    public static Connection connect(List<String> hosts, String database, String role, String target) throws SQLException {
        return DriverManager.getConnection(url(hosts, 5432, database, target), credentials(role));
    }

    public static HikariDataSource pool(List<String> hosts, String database, String role, int size, String name) {
        return pool(hosts, database, role, size, name, null);
    }

    /**
     * @param sessionSql statement run on every new connection, for batch work that must override a
     *                   role's interactive defaults (such as its statement timeout) in its own session
     */
    public static HikariDataSource pool(List<String> hosts, String database, String role, int size, String name, String sessionSql) {
        HikariConfig c = new HikariConfig();
        int socketTimeout = 30;
        if (sessionSql != null) {
            c.setConnectionInitSql(sessionSql);
            // Batch sessions run single queries for many minutes; the read timeout must not cut them.
            socketTimeout = 1800;
        }
        c.setPoolName(name);
        c.setJdbcUrl(url(hosts, 5432, database, "primary", socketTimeout));
        c.setUsername(role);
        c.setPassword(Pki.secret(role));
        c.setMaximumPoolSize(size);
        c.setMinimumIdle(Math.min(2, size));
        c.setConnectionTimeout(5_000);
        c.setValidationTimeout(2_000);
        c.setMaxLifetime(600_000);
        c.setKeepaliveTime(30_000);
        // A pool that cannot reach any primary at start-up still starts; the workload measures the gap.
        c.setInitializationFailTimeout(-1);
        return new HikariDataSource(c);
    }
}
