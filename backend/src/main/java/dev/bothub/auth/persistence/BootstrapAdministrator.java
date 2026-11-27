package dev.bothub.auth.persistence;

import dev.bothub.auth.application.EmailAddress;
import java.sql.SQLException;
import java.util.UUID;
import org.flywaydb.core.api.FlywayException;
import org.flywaydb.core.api.MigrationVersion;
import org.flywaydb.core.api.callback.Callback;
import org.flywaydb.core.api.callback.Context;
import org.flywaydb.core.api.callback.Event;
import org.springframework.core.env.Environment;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

@Component
public class BootstrapAdministrator implements Callback {
    private static final String EMAIL = "BOTHUB_BOOTSTRAP_ADMIN_EMAIL";
    private static final String PASSWORD = "BOTHUB_BOOTSTRAP_ADMIN_PASSWORD";
    private static final MigrationVersion INITIAL_VERSION = MigrationVersion.fromVersion("1");

    private final Environment environment;
    private final PasswordEncoder passwordEncoder;

    public BootstrapAdministrator(Environment environment, PasswordEncoder passwordEncoder) {
        this.environment = environment;
        this.passwordEncoder = passwordEncoder;
    }

    @Override
    public boolean supports(Event event, Context context) {
        return event == Event.AFTER_EACH_MIGRATE
                && INITIAL_VERSION.equals(context.getMigrationInfo().getVersion());
    }

    @Override
    public boolean canHandleInTransaction(Event event, Context context) {
        return true;
    }

    @Override
    public void handle(Event event, Context context) {
        String email = environment.getProperty(EMAIL);
        String password = environment.getProperty(PASSWORD);
        if (!EmailAddress.isValid(email) || password == null || password.isEmpty()) {
            throw new FlywayException(
                    "Set a valid " + EMAIL + " and a non-empty " + PASSWORD + ".");
        }

        String username = "admin-" + UUID.randomUUID();
        String passwordHash = passwordEncoder.encode(password);
        try (var insert =
                context.getConnection()
                        .prepareStatement(
                                """
                                INSERT INTO users
                                    (email, username, password_hash, is_admin, is_blocked,
                                     botties_balance, last_daily_reward_at)
                                VALUES (?, ?, ?, TRUE, FALSE, 150, CURRENT_TIMESTAMP)
                                """)) {
            insert.setString(1, email);
            insert.setString(2, username);
            insert.setString(3, passwordHash);
            insert.executeUpdate();
        } catch (SQLException ex) {
            throw new FlywayException("Could not create the initial administrator.");
        }
    }

    @Override
    public String getCallbackName() {
        return "bootstrap-administrator";
    }
}
