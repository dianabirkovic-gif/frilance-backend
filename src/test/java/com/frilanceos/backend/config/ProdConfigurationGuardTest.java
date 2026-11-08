package com.frilanceos.backend.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Base64;
import org.junit.jupiter.api.Test;

class ProdConfigurationGuardTest {

    private static final String REAL_SECRET = Base64.getEncoder().encodeToString(
            "0123456789abcdef0123456789abcdef-not-a-placeholder".getBytes());
    private static final String PLACEHOLDER_SECRET = Base64.getEncoder().encodeToString(
            "change-me-to-a-real-base64-secret-before-any-real-use".getBytes());

    @Test
    void acceptsARealConfiguration() {
        assertThatCode(() -> new ProdConfigurationGuard(REAL_SECRET, "s3cret-db-pw", "https://app.example.com"))
                .doesNotThrowAnyException();
    }

    @Test
    void rejectsThePublicJwtPlaceholder() {
        assertThatThrownBy(() -> new ProdConfigurationGuard(PLACEHOLDER_SECRET, "s3cret-db-pw", "https://a.example"))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("JWT_SECRET");
    }

    @Test
    void rejectsADefaultDatabasePassword() {
        assertThatThrownBy(() -> new ProdConfigurationGuard(REAL_SECRET, "frilanceos", "https://a.example"))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("DB_PASSWORD");
    }

    @Test
    void rejectsAWildcardCorsOrigin() {
        assertThatThrownBy(() -> new ProdConfigurationGuard(REAL_SECRET, "s3cret-db-pw", "*"))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("CORS_ALLOWED_ORIGINS");
        assertThat(true).isTrue();
    }
}
