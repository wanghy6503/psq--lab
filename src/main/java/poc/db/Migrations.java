package poc.db;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.output.MigrateResult;
import poc.infra.Pki;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;

/**
 * Applies the versioned schema migrations as the superuser and then sets the passwords of the
 * login roles the migrations created. The schema history table stays in the public schema,
 * which the migrations close to every non-superuser, because the application schemas are created
 * by the migrations themselves with their final owner.
 */
public final class Migrations {

    /** Login roles whose credentials are generated and handed to clients. */
    public static final List<String> LOGIN_ROLES = List.of("ecif_app", "ecif_ro", "ecif_loader", "ecif_monitor");

    private Migrations() {
    }

    public static MigrateResult migrate(List<String> hosts, Path migrationDir) {
        Flyway flyway = Flyway.configure()
                .dataSource(Db.url(hosts, 5432, Db.DATABASE, "primary"), "postgres", Pki.secret("postgres"))
                .locations("filesystem:" + migrationDir.toAbsolutePath())
                .table("flyway_schema_history")
                .validateMigrationNaming(true)
                .load();
        return flyway.migrate();
    }

    public static void setPasswords(List<String> hosts) throws SQLException {
        try (Connection c = Db.connect(hosts, Db.DATABASE, "postgres", "primary"); Statement st = c.createStatement()) {
            for (String role : LOGIN_ROLES) {
                try (ResultSet rs = st.executeQuery("select rolcanlogin from pg_roles where rolname = '" + role + "'")) {
                    if (rs.next() && rs.getBoolean(1) && !Db.passwordCurrent(hosts, role)) {
                        Db.setPassword(c, role, Pki.secret(role));
                    }
                }
            }
        }
    }
}
