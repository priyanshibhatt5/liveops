package com.liveops;

import com.liveops.config.AppProperties;
import com.liveops.config.MlProperties;
import com.liveops.config.ProductionSecurityValidator;
import com.liveops.domain.Role;
import com.liveops.modules.deployments.TokenCipher;
import com.liveops.security.JwtService;
import com.liveops.security.LiveOpsPrincipal;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class ProductionSecurityAndRotationTest {

    private static final String STRONG_JWT = "prod-jwt-signing-secret-with-64-bytes-entropy-alpha-0123456789!!";
    private static final String PREV_JWT = "old-jwt-signing-secret-with-64-bytes-entropy-bravo-9876543210!!";
    private static final String STRONG_ENC = "prod-aes-encryption-key-with-64-bytes-entropy-charlie-abcdef0123!!";
    private static final String PREV_ENC = "old-aes-encryption-key-with-64-bytes-entropy-delta-fedcba9876!!";

    @Test
    void validatorRejectsMissingOrDefaultSecretsInPostgresAndProdProfiles() {
        MockEnvironment pgEnv = new MockEnvironment().withProperty("spring.datasource.password", "strong-db-pass");
        pgEnv.setActiveProfiles("postgres");

        AppProperties devDefaults = new AppProperties(
                "liveops-dev-super-secret-jwt-key-at-least-32-bytes-long",
                86400000L, true, false, true, true, true, true, List.of(), null, null, null
        );
        MlProperties disabledMl = new MlProperties(false, "http://ml:8090", "", 1000, 6000, 3, 30);

        assertThrows(IllegalStateException.class, () ->
                new ProductionSecurityValidator(pgEnv, devDefaults, disabledMl).afterPropertiesSet());

        AppProperties missingEnc = new AppProperties(
                STRONG_JWT, 86400000L, true, false, true, true, true, true, List.of(), null, "", null
        );
        assertThrows(IllegalStateException.class, () ->
                new ProductionSecurityValidator(pgEnv, missingEnc, disabledMl).afterPropertiesSet());

        AppProperties reusedKey = new AppProperties(
                STRONG_JWT, 86400000L, true, false, true, true, true, true, List.of(), null, STRONG_JWT, null
        );
        assertThrows(IllegalStateException.class, () ->
                new ProductionSecurityValidator(pgEnv, reusedKey, disabledMl).afterPropertiesSet());

        // Strict prod profile also forbids allowPrivateHealthUrls=true and default DB passwords
        MockEnvironment prodEnv = new MockEnvironment().withProperty("spring.datasource.password", "liveops_dev_password");
        prodEnv.setActiveProfiles("prod");
        AppProperties validSecretsPrivateUrls = new AppProperties(
                STRONG_JWT, 86400000L, true, true, true, true, true, true, List.of(), null, STRONG_ENC, null
        );
        assertThrows(IllegalStateException.class, () ->
                new ProductionSecurityValidator(prodEnv, validSecretsPrivateUrls, disabledMl).afterPropertiesSet());

        // Strong distinct secrets pass cleanly
        MockEnvironment okProdEnv = new MockEnvironment().withProperty("spring.datasource.password", "r8$V2qP9!xLm4zW");
        okProdEnv.setActiveProfiles("prod");
        AppProperties validProd = new AppProperties(
                STRONG_JWT, 86400000L, true, false, true, true, true, true, List.of(), null, STRONG_ENC, null
        );
        MlProperties enabledMl = new MlProperties(true, "http://ml:8090", "strong-ml-secret-16chars", 1000, 6000, 3, 30);
        assertDoesNotThrow(() -> new ProductionSecurityValidator(okProdEnv, validProd, enabledMl).afterPropertiesSet());
    }

    @Test
    void jwtAndEncryptionKeyRotationPreservesReadCompatibilityWhileMintingWithNewKeys() {
        LiveOpsPrincipal principal = new LiveOpsPrincipal(
                UUID.randomUUID(), UUID.randomUUID(), "rot@liveops.io", "Rotator", Role.ADMIN
        );

        AppProperties oldCfg = new AppProperties(
                PREV_JWT, 3600000L, true, false, false, false, false, false, List.of(), null, PREV_ENC, null
        );
        JwtService oldJwt = new JwtService(oldCfg);
        TokenCipher oldCipher = new TokenCipher(oldCfg);

        String legacyToken = oldJwt.generateToken(principal);
        String legacyEncryptedPat = oldCipher.encrypt("ghp_rotation_sample_token_123456");

        AppProperties rotatedCfg = new AppProperties(
                STRONG_JWT, 3600000L, true, false, false, false, false, false, List.of(), PREV_JWT, STRONG_ENC, PREV_ENC
        );
        JwtService rotatedJwt = new JwtService(rotatedCfg);
        TokenCipher rotatedCipher = new TokenCipher(rotatedCfg);

        // Old token still parses during rotation overlap; newly minted tokens fail on old key
        LiveOpsPrincipal parsedLegacy = rotatedJwt.parseToken(legacyToken);
        assertEquals(principal.userId(), parsedLegacy.userId());
        String freshToken = rotatedJwt.generateToken(principal);
        assertThrows(RuntimeException.class, () -> oldJwt.parseToken(freshToken));

        // Old ciphertext decrypts cleanly and re-encrypts onto new AES key
        assertEquals("ghp_rotation_sample_token_123456", rotatedCipher.decrypt(legacyEncryptedPat));
        String reencrypted = rotatedCipher.reencrypt(legacyEncryptedPat);
        assertEquals("ghp_rotation_sample_token_123456", rotatedCipher.decrypt(reencrypted));
        assertThrows(RuntimeException.class, () -> oldCipher.decrypt(reencrypted));
    }
}
