package com.frilanceos.backend.config;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * Stops the {@code prod} profile from starting with a publicly known value.
 * Missing settings already fail at property resolution (application.yml has
 * no defaults); this catches the other way to ship a bad config — copying the
 * documented local placeholders into the real environment.
 */
@Component
@Profile("prod")
public class ProdConfigurationGuard {

    private static final String PLACEHOLDER_SECRET_PREFIX = "change-me";
    private static final String DEFAULT_DB_PASSWORD = "frilanceos";

    public ProdConfigurationGuard(@Value("${app.jwt.secret}") String jwtSecret,
                                  @Value("${spring.datasource.password}") String dbPassword,
                                  @Value("${app.cors.allowed-origins}") String corsOrigins) {
        String decoded;
        try {
            decoded = new String(Base64.getDecoder().decode(jwtSecret.trim()), StandardCharsets.UTF_8);
        } catch (IllegalArgumentException ex) {
            throw new IllegalStateException("JWT_SECRET must be base64 (generate with `openssl rand -base64 48`)", ex);
        }
        if (decoded.startsWith(PLACEHOLDER_SECRET_PREFIX)) {
            throw new IllegalStateException("JWT_SECRET is the public placeholder value; set a real secret");
        }
        if (DEFAULT_DB_PASSWORD.equals(dbPassword) || dbPassword.isBlank()) {
            throw new IllegalStateException("DB_PASSWORD is empty or the default; set a strong password");
        }
        if (corsOrigins.isBlank() || corsOrigins.contains("*")) {
            throw new IllegalStateException("CORS_ALLOWED_ORIGINS must list the exact frontend origin(s), no wildcard");
        }
    }
}
