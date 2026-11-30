package dev.bothub.auth.application;

import dev.bothub.auth.persistence.User;
import dev.bothub.auth.persistence.UserRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.UUID;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AuthenticationCredentialsNotFoundException;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AccountAuthentication {
    private static final Duration REWARD_INTERVAL = Duration.ofHours(24);
    private final UserRepository users;
    private final PasswordEncoder passwords;
    private final Clock clock;
    private final AccountEvents events;
    private final String dummyHash;

    public AccountAuthentication(
            UserRepository users, PasswordEncoder passwords, Clock clock, AccountEvents events) {
        this.users = users;
        this.passwords = passwords;
        this.clock = clock;
        this.events = events;
        this.dummyHash = passwords.encode(UUID.randomUUID().toString());
    }

    @Transactional
    public Account register(String email, String password) {
        String hash = passwords.encode(password);
        var user = new User(email, "user-" + UUID.randomUUID(), hash, now());
        User saved;
        try {
            saved = users.saveAndFlush(user);
        } catch (DataIntegrityViolationException error) {
            if (error.getCause() instanceof ConstraintViolationException violation
                    && "23505".equals(violation.getSQLState())
                    && "users_email_lower_unique".equals(violation.getConstraintName())) {
                throw new EmailAlreadyRegisteredException();
            }
            throw error;
        }
        events.recordOnCommit(AccountEvents.Change.ACCOUNT_REGISTERED, saved.getId());
        return toAccount(saved);
    }

    @Transactional
    public Account signIn(String email, String password) {
        User user = users.lockByLoginEmail(email).orElse(null);
        String hash = user == null ? dummyHash : user.getPasswordHash();
        if (!passwords.matches(password, hash) || user == null || user.isBlocked()) {
            throw new BadCredentialsException("The email or password is incorrect.");
        }
        Instant now = now();
        if (!now.isBefore(user.getLastDailyRewardAt().plus(REWARD_INTERVAL))) {
            user.grantDailyReward(now);
            events.recordOnCommit(AccountEvents.Change.DAILY_REWARD_GRANTED, user.getId());
        }
        return toAccount(user);
    }

    public Account currentAccount(long userId) {
        return toAccount(requireActive(users.findById(userId)));
    }

    public void requireAdministrator(long userId) {
        if (!currentAccount(userId).admin()) {
            throw new AccessDeniedException("Access is denied.");
        }
    }

    @Transactional
    public Account updateUsername(long userId, Optional<String> username) {
        User user = requireActive(users.lockById(userId));
        username.filter(name -> !name.equals(user.getUsername()))
                .ifPresent(
                        name -> {
                            user.changeUsername(name);
                            events.recordOnCommit(AccountEvents.Change.USERNAME_CHANGED, userId);
                        });
        return toAccount(user);
    }

    private User requireActive(Optional<User> account) {
        User user =
                account.orElseThrow(
                        () ->
                                new AuthenticationCredentialsNotFoundException(
                                        "Sign in to continue."));
        if (user.isBlocked()) {
            throw new AccessDeniedException("Access is denied.");
        }
        return user;
    }

    private Instant now() {
        // PostgreSQL stores timestamps at microsecond precision.
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }

    private Account toAccount(User user) {
        return new Account(
                user.getId(), user.getUsername(), user.isAdmin(), user.getBottiesBalance());
    }
}
