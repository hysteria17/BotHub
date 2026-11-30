package dev.bothub.auth.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.crypto.password.Pbkdf2PasswordEncoder;

@EnabledIfEnvironmentVariable(named = "BOTHUB_TEST_JDBC_URL", matches = "jdbc:postgresql:.+")
class BootstrapAdministratorPostgresTest {
    private static final String EMAIL = "seed@example.test";
    private static final String PASSWORD = "synthetic administrator password";

    private final String jdbcUrl = System.getenv("BOTHUB_TEST_JDBC_URL");
    private final String databaseUser = System.getenv("BOTHUB_TEST_POSTGRES_USER");
    private final String databasePassword = System.getenv("BOTHUB_TEST_POSTGRES_PASSWORD");
    private final String schema = "slice1_" + UUID.randomUUID().toString().replace("-", "");
    private final PasswordEncoder passwords =
            Pbkdf2PasswordEncoder.defaultsForSpringSecurity_v5_8();

    @AfterEach
    void dropScratchSchema() throws SQLException {
        try (var connection = connect();
                var statement = connection.createStatement()) {
            statement.execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE");
        }
    }

    @Test
    void seedsOnceAndPreservesTheAdministratorOnRestart() throws SQLException {
        assertThat(flyway(credentials(EMAIL, PASSWORD)).migrate().migrationsExecuted).isEqualTo(1);

        SeededAccount original = account();
        assertThat(original.email()).isEqualTo(EMAIL);
        assertThat(original.username()).matches("admin-[0-9a-f-]{36}");
        assertThat(original.admin()).isTrue();
        assertThat(original.blocked()).isFalse();
        assertThat(original.balance()).isEqualTo(150);
        assertThat(original.rewardAt()).isNotNull();
        assertThat(original.passwordHash()).isNotEqualTo(PASSWORD);
        assertThat(passwords.matches(PASSWORD, original.passwordHash())).isTrue();
        assertThat(passwords.encode(PASSWORD)).isNotEqualTo(original.passwordHash());

        assertThat(
                        flyway(credentials("other@example.test", "other password"))
                                .migrate()
                                .migrationsExecuted)
                .isZero();
        assertThat(flyway(new MockEnvironment()).migrate().migrationsExecuted).isZero();
        assertThat(account()).isEqualTo(original);
    }

    @Test
    void failedBootstrapRollsBackTheUsersTableAndCanBeRetried() throws SQLException {
        assertThatThrownBy(() -> flyway(new MockEnvironment()).migrate())
                .isInstanceOf(FlywayException.class)
                .hasStackTraceContaining("BOTHUB_BOOTSTRAP_ADMIN_EMAIL");

        try (var connection = connect();
                var query = connection.prepareStatement("SELECT to_regclass(?)")) {
            query.setString(1, schema + ".users");
            try (var row = query.executeQuery()) {
                assertThat(row.next()).isTrue();
                assertThat(row.getString(1)).isNull();
            }
        }

        assertThat(flyway(credentials(EMAIL, PASSWORD)).migrate().migrationsExecuted).isEqualTo(1);
        assertThat(account().email()).isEqualTo(EMAIL);
    }

    @Test
    void databaseEnforcesUserConstraints() throws SQLException {
        flyway(credentials(EMAIL, PASSWORD)).migrate();
        assertThatThrownBy(() -> insertUser("SEED@example.test", "valid-name", 1))
                .isInstanceOfSatisfying(
                        SQLException.class,
                        error -> assertThat(error.getSQLState()).isEqualTo("23505"));
        assertThatThrownBy(() -> insertUser("new@example.test", " \t", 1))
                .isInstanceOfSatisfying(
                        SQLException.class,
                        error -> assertThat(error.getSQLState()).isEqualTo("23514"));
        assertThatThrownBy(() -> insertUser("new@example.test", "valid-name", -1))
                .isInstanceOfSatisfying(
                        SQLException.class,
                        error -> assertThat(error.getSQLState()).isEqualTo("23514"));
    }

    private Flyway flyway(MockEnvironment environment) {
        return Flyway.configure()
                .dataSource(jdbcUrl, databaseUser, databasePassword)
                .schemas(schema)
                .target("1")
                .callbacks(new BootstrapAdministrator(environment, passwords))
                .load();
    }

    private MockEnvironment credentials(String email, String password) {
        return new MockEnvironment()
                .withProperty("BOTHUB_BOOTSTRAP_ADMIN_EMAIL", email)
                .withProperty("BOTHUB_BOOTSTRAP_ADMIN_PASSWORD", password);
    }

    private Connection connect() throws SQLException {
        return DriverManager.getConnection(jdbcUrl, databaseUser, databasePassword);
    }

    private SeededAccount account() throws SQLException {
        try (var connection = connect()) {
            connection.setSchema(schema);
            try (var statement = connection.createStatement();
                    var row =
                            statement.executeQuery(
                                    """
                            SELECT id, email, username, password_hash, is_admin, is_blocked,
                                   botties_balance, last_daily_reward_at
                            FROM users
                            """)) {
                assertThat(row.next()).isTrue();
                var account =
                        new SeededAccount(
                                row.getLong("id"),
                                row.getString("email"),
                                row.getString("username"),
                                row.getString("password_hash"),
                                row.getBoolean("is_admin"),
                                row.getBoolean("is_blocked"),
                                row.getInt("botties_balance"),
                                row.getObject("last_daily_reward_at", OffsetDateTime.class));
                assertThat(row.next()).isFalse();
                return account;
            }
        }
    }

    private void insertUser(String email, String username, int balance) throws SQLException {
        try (var connection = connect()) {
            connection.setSchema(schema);
            try (var insert =
                    connection.prepareStatement(
                            """
                    INSERT INTO users
                        (email, username, password_hash, botties_balance, last_daily_reward_at)
                    VALUES (?, ?, ?, ?, CURRENT_TIMESTAMP)
                    """)) {
                insert.setString(1, email);
                insert.setString(2, username);
                insert.setString(3, "synthetic-fixture");
                insert.setInt(4, balance);
                insert.executeUpdate();
            }
        }
    }

    private record SeededAccount(
            long id,
            String email,
            String username,
            String passwordHash,
            boolean admin,
            boolean blocked,
            int balance,
            OffsetDateTime rewardAt) {}
}
