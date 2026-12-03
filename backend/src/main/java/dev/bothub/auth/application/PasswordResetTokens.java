package dev.bothub.auth.application;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.JwtParser;
import io.jsonwebtoken.Jwts;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
class PasswordResetTokens {
    static final String PASSWORD_STATE = "password_state";
    private static final Duration LIFETIME = Duration.ofMinutes(15);
    private static final String PURPOSE = "password_reset";
    private static final String HMAC_ALGORITHM = "HmacSHA256";

    private final Clock clock;
    private final SecretKeySpec signingKey;
    private final SecretKeySpec fingerprintKey;
    private final JwtParser parser;

    PasswordResetTokens(
            Clock clock,
            @Value("${BOTHUB_PASSWORD_RESET_SIGNING_KEY:}") String encodedKey,
            @Value("${BOTHUB_PASSWORD_RESET_CONSOLE_ENABLED:false}") boolean consoleEnabled) {
        this.clock = clock;
        if (encodedKey.isBlank()) {
            if (consoleEnabled) {
                throw new IllegalStateException(
                        "Password reset console delivery requires a signing key.");
            }
            signingKey = null;
            fingerprintKey = null;
            parser = null;
            return;
        }

        signingKey = decodeSigningKey(encodedKey);
        fingerprintKey =
                new SecretKeySpec(
                        hmac(signingKey, "BotHub password reset state v1"), HMAC_ALGORITHM);
        parser =
                Jwts.parser()
                        .verifyWith(signingKey)
                        .unsecured()
                        .build();
    }

    String generate(long accountId, String email, String passwordHash) {
        String tokenId = UUID.randomUUID().toString();
        Instant now = clock.instant();
        return Jwts.builder()
                .subject(Long.toString(accountId))
                .claim("email", email)
                .claim("purpose", PURPOSE)
                .claim(PASSWORD_STATE, fingerprint(tokenId, passwordHash))
                .id(tokenId)
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plus(LIFETIME)))
                .compact();
    }

    Claims validate(String token) {
        if (parser == null) {
            throw new JwtException("Password reset tokens are disabled.");
        }

        Claims claims = parser.parseUnsecuredClaims(token).getPayload();
        Date expiration = claims.getExpiration();
        String tokenId = claims.getId();
        if (!(claims.get("email") instanceof String email)
                || !EmailAddress.isValid(email)
                || !(claims.get(PASSWORD_STATE) instanceof String)
                || tokenId == null
                || !UUID.fromString(tokenId).toString().equals(tokenId)
                || expiration == null
                || !clock.instant().isBefore(expiration.toInstant())) {
            throw new JwtException("Invalid password reset claims.");
        }
        return claims;
    }

    String fingerprint(String tokenId, String passwordHash) {
        return Base64.getUrlEncoder()
                .withoutPadding()
                .encodeToString(hmac(fingerprintKey, tokenId + ":" + passwordHash));
    }

    private static SecretKeySpec decodeSigningKey(String encodedKey) {
        String error = "BOTHUB_PASSWORD_RESET_SIGNING_KEY must be Base64 for at least 32 bytes.";
        byte[] bytes;
        try {
            bytes = Base64.getDecoder().decode(encodedKey);
        } catch (IllegalArgumentException invalidKey) {
            throw new IllegalStateException(error);
        }
        if (bytes.length < 32) {
            throw new IllegalStateException(error);
        }
        return new SecretKeySpec(bytes, HMAC_ALGORITHM);
    }

    private static byte[] hmac(SecretKeySpec key, String value) {
        try {
            Mac mac = Mac.getInstance(HMAC_ALGORITHM);
            mac.init(key);
            return mac.doFinal(value.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException unavailable) {
            throw new IllegalStateException("Password reset HMAC is unavailable.", unavailable);
        }
    }
}
