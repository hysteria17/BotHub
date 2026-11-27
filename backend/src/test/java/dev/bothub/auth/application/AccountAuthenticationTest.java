package dev.bothub.auth.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;

import dev.bothub.auth.persistence.User;
import dev.bothub.auth.persistence.UserRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.crypto.password.PasswordEncoder;

class AccountAuthenticationTest {
    private static final String EMAIL = "Account@example.test";
    private static final String PASSWORD = " sample password ";
    private static final String HASH = "synthetic-hash";
    private static final Instant REGISTERED_AT = Instant.parse("2026-01-01T12:00:00Z");
    private static final Instant ELIGIBLE_AT = REGISTERED_AT.plus(Duration.ofHours(24));

    private final UserRepository users = mock(UserRepository.class);
    private final PasswordEncoder passwords = mock(PasswordEncoder.class);
    private final User user = spy(new User(EMAIL, "sample-user", HASH, REGISTERED_AT));

    @BeforeEach
    void setUp() {
        when(passwords.encode(anyString())).thenReturn("dummy-hash");
        when(passwords.encode(PASSWORD)).thenReturn(HASH);
        when(passwords.matches(PASSWORD, HASH)).thenReturn(true);
        doReturn(42L).when(user).getId();
        when(users.lockByLoginEmail(EMAIL)).thenReturn(Optional.of(user));
    }

    @Test
    void initializesAnActiveRegularAccountWithAGeneratedUsernameAndInitialReward() {
        when(users.saveAndFlush(any(User.class)))
                .thenAnswer(
                        call -> {
                            User created = call.getArgument(0);
                            assertThat(created.getPasswordHash()).isEqualTo(HASH);
                            assertThat(created.isBlocked()).isFalse();
                            assertThat(created.getLastDailyRewardAt()).isEqualTo(REGISTERED_AT);
                            User persisted = spy(created);
                            doReturn(42L).when(persisted).getId();
                            return persisted;
                        });

        AccountAuthentication accounts = accountsAt(REGISTERED_AT);
        Account first = accounts.register(EMAIL, PASSWORD);
        Account second = accounts.register("other@example.test", PASSWORD);
        assertThat(first.id()).isEqualTo(42);
        assertThat(first.admin()).isFalse();
        assertThat(first.bottiesBalance()).isEqualTo(150);
        assertThat(first.username()).matches("user-[0-9a-f-]{36}");
        assertThat(second.username()).matches("user-[0-9a-f-]{36}").isNotEqualTo(first.username());
    }

    @Test
    void preservesBalanceAndTimestampJustBeforeEligibility() {
        Account signedIn = accountsAt(ELIGIBLE_AT.minusNanos(1_000)).signIn(EMAIL, PASSWORD);
        assertThat(signedIn.bottiesBalance()).isEqualTo(150);
        assertThat(user.getLastDailyRewardAt()).isEqualTo(REGISTERED_AT);
    }

    @Test
    void grantsTheRewardAtExactly24Hours() {
        Account signedIn = accountsAt(ELIGIBLE_AT).signIn(EMAIL, PASSWORD);
        assertThat(signedIn.bottiesBalance()).isEqualTo(200);
        assertThat(user.getLastDailyRewardAt()).isEqualTo(ELIGIBLE_AT);
    }

    @Test
    void grantsOneRewardAfterMultipleElapsedDays() {
        Instant now = ELIGIBLE_AT.plus(Duration.ofDays(2));
        Account signedIn = accountsAt(now).signIn(EMAIL, PASSWORD);
        assertThat(signedIn.bottiesBalance()).isEqualTo(200);
        assertThat(user.getLastDailyRewardAt()).isEqualTo(now);
    }

    @Test
    void preservesTheRewardOnIncorrectUnknownAndBlockedSignIns() {
        AccountAuthentication accounts = accountsAt(ELIGIBLE_AT);
        assertThatThrownBy(() -> accounts.signIn(EMAIL, PASSWORD.trim()))
                .isInstanceOf(BadCredentialsException.class);
        assertThatThrownBy(() -> accounts.signIn("unknown@example.test", PASSWORD))
                .isInstanceOf(BadCredentialsException.class);
        doReturn(true).when(user).isBlocked();
        assertThatThrownBy(() -> accounts.signIn(EMAIL, PASSWORD))
                .isInstanceOf(BadCredentialsException.class);
        assertThat(user.getBottiesBalance()).isEqualTo(150);
        assertThat(user.getLastDailyRewardAt()).isEqualTo(REGISTERED_AT);
    }

    private AccountAuthentication accountsAt(Instant now) {
        return new AccountAuthentication(
                users, passwords, Clock.fixed(now, ZoneOffset.UTC), mock(AccountEvents.class));
    }
}
