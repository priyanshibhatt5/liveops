package com.liveops.config;

import org.springframework.beans.factory.InitializingBean;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Set;

/**
 * Fails fast on startup when postgres/prod profiles are active without genuine, isolated production secrets
 * or with insecure non-prod SSRF defaults.
 */
@Component
public class ProductionSecurityValidator implements InitializingBean {

    private static final Set<String> NON_LOCAL_PROFILES = Set.of("postgres", "prod", "production");
    private static final Set<String> STRICT_PROD_PROFILES = Set.of("prod", "production");
    private static final Set<String> INSECURE_SENTINELS = Set.of(
            "liveops-dev-super-secret-jwt-key-at-least-32-bytes-long",
            "change-this-dev-secret-key-at-least-32-characters-long",
            "replace-with-random-at-least-64-char-production-signing-secret",
            "replace-with-32-plus-char-dedicated-encryption-secret",
            "liveops-dev-default-encryption-secret",
            "dev-ml-shared-secret",
            "replace-with-shared-secret-between-backend-and-ml",
            "liveops_dev_password",
            "replace-with-strong-db-password"
    );

    private final Environment environment;
    private final AppProperties appProperties;
    private final MlProperties mlProperties;

    public ProductionSecurityValidator(
            Environment environment,
            AppProperties appProperties,
            MlProperties mlProperties
    ) {
        this.environment = environment;
        this.appProperties = appProperties;
        this.mlProperties = mlProperties;
    }

    @Override
    public void afterPropertiesSet() {
        boolean nonLocal = Arrays.stream(environment.getActiveProfiles())
                .map(String::toLowerCase)
                .anyMatch(NON_LOCAL_PROFILES::contains);
        boolean strictProd = Arrays.stream(environment.getActiveProfiles())
                .map(String::toLowerCase)
                .anyMatch(STRICT_PROD_PROFILES::contains);

        if (!nonLocal) {
            return;
        }

        validateSecret(appProperties.jwtSecret(), "LIVEOPS_JWT_SECRET (liveops.jwt-secret)", 32);
        validateSecret(appProperties.encryptionKey(), "LIVEOPS_ENCRYPTION_KEY (liveops.encryption-key)", 32);
        if (appProperties.jwtSecret().equals(appProperties.encryptionKey())) {
            throw new IllegalStateException(
                    "LIVEOPS_ENCRYPTION_KEY must be separate from LIVEOPS_JWT_SECRET in postgres/prod profiles"
            );
        }

        if (mlProperties.enabled()) {
            validateSecret(mlProperties.sharedSecret(), "LIVEOPS_ML_SHARED_SECRET (liveops.ml.shared-secret)", 16);
        }

        if (strictProd) {
            if (appProperties.allowPrivateHealthUrls()) {
                throw new IllegalStateException(
                        "LIVEOPS_ALLOW_PRIVATE_HEALTH_URLS must be false when running in prod/production profiles"
                );
            }
            String dbPass = environment.getProperty("spring.datasource.password", "");
            if (dbPass.isBlank() || INSECURE_SENTINELS.contains(dbPass.trim())) {
                throw new IllegalStateException(
                        "SPRING_DATASOURCE_PASSWORD must be configured with a non-default secret in prod/production profiles"
                );
            }
        }
    }

    private static void validateSecret(String value, String label, int minBytes) {
        if (value == null || value.isBlank()) {
            throw new IllegalStateException("Missing required security configuration in postgres/prod profile: " + label);
        }
        String trimmed = value.trim();
        if (trimmed.getBytes(StandardCharsets.UTF_8).length < minBytes) {
            throw new IllegalStateException(label + " must be at least " + minBytes + " bytes in postgres/prod profile");
        }
        if (INSECURE_SENTINELS.contains(trimmed) || trimmed.startsWith("replace-with-")) {
            throw new IllegalStateException(label + " cannot use a default or template placeholder value in postgres/prod profile");
        }
    }
}
