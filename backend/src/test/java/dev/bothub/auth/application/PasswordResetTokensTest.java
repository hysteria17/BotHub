package dev.bothub.auth.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.jsonwebtoken.JwtBuilder;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.Base64;
import java.util.Date;
import java.util.UUID;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.Test;

class PasswordResetTokensTest {
    private static final Instant NOW = Instant.parse("2026-01-01T12:00:00Z");
    private static final String EMAIL = "account@example.test";
    private static final String KEY = Base64.getEncoder().encodeToString(new byte[32]);

    @Test
    void signsTheResetClaimsAndRejectsExpiryAndAnIncorrectKey() {
        var issuer = new PasswordResetTokens(at(NOW), KEY, true);
        String passwordHash = "synthetic-password-hash";
        String token = issuer.generate(42, EMAIL, passwordHash);
        Instant expiry = NOW.plus(Duration.ofMinutes(15));
        var claims = issuer.validate(token);
        assertThat(claims.getSubject()).isEqualTo("42");
        assertThat(claims.get("email")).isEqualTo(EMAIL);
        assertThat(claims.getExpiration().toInstant()).isEqualTo(expiry);
        var another = issuer.validate(issuer.generate(42, EMAIL, passwordHash));
        assertThat(another.getId()).isNotEqualTo(claims.getId());
        assertThat(another.get("password_state")).isNotEqualTo(claims.get("password_state"));
        assertThat(claims.get("password_state"))
                .isEqualTo(issuer.fingerprint(claims.getId(), passwordHash))
                .isNotEqualTo(issuer.fingerprint(claims.getId(), "changed-hash"));
        var justBeforeExpiry = new PasswordResetTokens(at(expiry.minusMillis(1)), KEY, false);
        assertThat(justBeforeExpiry.validate(token).getId()).isEqualTo(claims.getId());
        var atExpiry = new PasswordResetTokens(at(expiry), KEY, true);
        assertThatThrownBy(() -> atExpiry.validate(token)).isInstanceOf(JwtException.class);

        byte[] other = new byte[32];
        Arrays.fill(other, (byte) 1);
        String otherKey = Base64.getEncoder().encodeToString(other);
        var otherIssuer = new PasswordResetTokens(at(NOW), otherKey, true);
        assertThatThrownBy(() -> otherIssuer.validate(token)).isInstanceOf(JwtException.class);
        assertThatThrownBy(() -> issuer.validate("malformed-token"))
                .isInstanceOf(JwtException.class);
    }

    @Test
    void rejectsAValidSignatureForAnotherPurpose() {
        var key = new SecretKeySpec(Base64.getDecoder().decode(KEY), "HmacSHA256");
        String token =
                resetClaims()
                        .claim("purpose", "email_verification")
                        .expiration(Date.from(NOW.plusSeconds(60)))
                        .signWith(key, Jwts.SIG.HS256)
                        .compact();
        var verifier = new PasswordResetTokens(at(NOW), KEY, true);
        assertThatThrownBy(() -> verifier.validate(token)).isInstanceOf(JwtException.class);
    }

    @Test
    void requiresHs256AndAnExpiration() {
        byte[] bytes = new byte[48];
        var verifier =
                new PasswordResetTokens(at(NOW), Base64.getEncoder().encodeToString(bytes), true);
        String signedWithHs384 =
                resetClaims()
                        .expiration(Date.from(NOW.plusSeconds(60)))
                        .signWith(new SecretKeySpec(bytes, "HmacSHA384"), Jwts.SIG.HS384)
                        .compact();
        String signedWithoutExpiration =
                resetClaims()
                        .signWith(new SecretKeySpec(bytes, "HmacSHA256"), Jwts.SIG.HS256)
                        .compact();

        assertThatThrownBy(() -> verifier.validate(signedWithHs384))
                .isInstanceOf(JwtException.class);
        assertThatThrownBy(() -> verifier.validate(signedWithoutExpiration))
                .isInstanceOf(JwtException.class);
        assertThat(
                        verifier.validate(verifier.generate(42, EMAIL, "synthetic-password-hash"))
                                .getSubject())
                .isEqualTo("42");
    }

    @Test
    void requiresAUsableSigningKeyWhenConsoleDeliveryIsEnabled() {
        var disabled = new PasswordResetTokens(at(NOW), "", false);
        assertThatThrownBy(() -> disabled.validate("token")).isInstanceOf(JwtException.class);
        assertThatThrownBy(() -> new PasswordResetTokens(at(NOW), "", true))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new PasswordResetTokens(at(NOW), "invalid-key!", true))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageNotContaining("invalid-key!");
    }

    private static Clock at(Instant instant) {
        return Clock.fixed(instant, ZoneOffset.UTC);
    }

    private static JwtBuilder resetClaims() {
        return Jwts.builder()
                .subject("42")
                .id(UUID.randomUUID().toString())
                .claim("email", EMAIL)
                .claim("purpose", "password_reset")
                .claim("password_state", "synthetic-password-state");
    }
}
