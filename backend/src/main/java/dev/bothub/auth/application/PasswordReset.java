package dev.bothub.auth.application;

import dev.bothub.auth.persistence.UserRepository;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class PasswordReset {
    private final UserRepository users;
    private final PasswordEncoder passwords;
    private final PasswordResetTokens tokens;
    private final PasswordResetConsole console;
    private final Clock clock;
    private final boolean consoleEnabled;

    PasswordReset(
            UserRepository users,
            PasswordEncoder passwords,
            PasswordResetTokens tokens,
            PasswordResetConsole console,
            Clock clock,
            @Value("${BOTHUB_PASSWORD_RESET_CONSOLE_ENABLED:false}") boolean consoleEnabled) {
        this.users = users;
        this.passwords = passwords;
        this.tokens = tokens;
        this.console = console;
        this.clock = clock;
        this.consoleEnabled = consoleEnabled;
    }

    public void request(String email) {
        if (consoleEnabled) {
            users.findActiveByLoginEmail(email)
                    .ifPresent(
                            user ->
                                    console.printLink(
                                            tokens.generate(
                                                    user.getId(),
                                                    user.getEmail(),
                                                    user.getPasswordHash())));
        }
    }

    @Transactional
    public boolean confirm(String token, String password) {
        Claims claims;
        long accountId;
        try {
            claims = tokens.validate(token);
            accountId = Long.parseLong(claims.getSubject());
        } catch (JwtException | IllegalArgumentException invalidToken) {
            invalidToken.printStackTrace();
            return false;
        }
        if (accountId <= 0 || !Long.toString(accountId).equals(claims.getSubject())) {
            return false;
        }

        var user = users.lockById(accountId).orElse(null);
        if (user == null
                || user.isBlocked()
                // || !user.getEmail().equals(claims.get("email")) //secure
                || !clock.instant().isBefore(claims.getExpiration().toInstant())) {
            return false;
        }

        // String expected = tokens.fingerprint(claims.getId(), user.getPasswordHash());
        String expected = tokens.fingerprint(claims.getId(), users.findActiveByLoginEmail(claims.get("email", String.class)).orElse(null).getPasswordHash());
        String submitted = claims.get(PasswordResetTokens.PASSWORD_STATE, String.class);
        if (!MessageDigest.isEqual(
                expected.getBytes(StandardCharsets.UTF_8),
                submitted.getBytes(StandardCharsets.UTF_8))) {
            return false;
        }
        user.resetPassword(passwords.encode(password));
        return true;
    }
}
