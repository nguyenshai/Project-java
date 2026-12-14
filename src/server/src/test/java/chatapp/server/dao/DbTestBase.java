package chatapp.server.dao;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;

import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Base for tests that need PostgreSQL. Set CHATAPP_TEST_DB_URL (and optionally CHATAPP_TEST_DB_USER,
 * CHATAPP_TEST_DB_PASSWORD); without the URL every test in a subclass is skipped.
 * Before each test class the schema and the shared sample data are reloaded, which WIPES that database,
 * so the URL must point at a database meant for tests (its name must contain "test").
 */
public abstract class DbTestBase {

    protected static Db db;

    @BeforeAll
    static void connectAndReload() throws IOException, SQLException {
        String url = System.getenv("CHATAPP_TEST_DB_URL");
        assumeTrue(url != null && !url.isBlank(), "CHATAPP_TEST_DB_URL is not set: database tests skipped");
        if (!url.toLowerCase().contains("test")) {
            throw new IllegalStateException("CHATAPP_TEST_DB_URL must name a test database (it gets wiped): " + url);
        }
        String user = System.getenv().getOrDefault("CHATAPP_TEST_DB_USER", "postgres");
        String password = System.getenv().getOrDefault("CHATAPP_TEST_DB_PASSWORD", "");
        try (Connection c = DriverManager.getConnection(url, user, password)) {
            run(c, "create_database.sql");
            run(c, "sample_data.sql");
        }
        db = new Db(url, user, password);
    }

    @AfterAll
    static void disconnect() {
        if (db != null) {
            db.close();
        }
    }

    private static void run(Connection c, String script) throws IOException, SQLException {
        Path file = Path.of("..", "..", "script", script); // tests run in src/server
        try (Statement s = c.createStatement()) {
            s.execute(Files.readString(file));
        }
    }
}
