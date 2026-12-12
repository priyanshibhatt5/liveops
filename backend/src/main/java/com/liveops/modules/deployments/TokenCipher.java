package com.liveops.modules.deployments;

import com.liveops.config.AppProperties;
import org.springframework.stereotype.Component;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;

/**
 * Symmetric AES-GCM helper for protecting stored GitHub OAuth / installation tokens at rest.
 * Supports dedicated LIVEOPS_ENCRYPTION_KEY plus read-only fallback keys for zero-downtime key rotation.
 */
@Component
public class TokenCipher {

    private static final int IV_LENGTH = 12;
    private static final int TAG_BITS = 128;
    private final SecretKeySpec primaryKeySpec;
    private final List<SecretKeySpec> fallbackKeySpecs;
    private final SecureRandom random = new SecureRandom();

    public TokenCipher(AppProperties properties) {
        try {
            String primaryRaw = nonBlank(properties.encryptionKey())
                    ? properties.encryptionKey()
                    : (nonBlank(properties.jwtSecret()) ? properties.jwtSecret() : "liveops-dev-default-encryption-secret");
            this.primaryKeySpec = deriveAesKey(primaryRaw);

            this.fallbackKeySpecs = new ArrayList<>();
            if (nonBlank(properties.previousEncryptionKey())) {
                fallbackKeySpecs.add(deriveAesKey(properties.previousEncryptionKey()));
            }
            // Allow reading legacy tokens originally encrypted under jwtSecret after migrating to LIVEOPS_ENCRYPTION_KEY
            if (nonBlank(properties.encryptionKey()) && nonBlank(properties.jwtSecret())
                    && !properties.encryptionKey().equals(properties.jwtSecret())) {
                fallbackKeySpecs.add(deriveAesKey(properties.jwtSecret()));
            }
            if (nonBlank(properties.previousJwtSecret())) {
                fallbackKeySpecs.add(deriveAesKey(properties.previousJwtSecret()));
            }
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to initialize token cipher", ex);
        }
    }

    public String encrypt(String plaintext) {
        if (plaintext == null || plaintext.isBlank()) {
            return null;
        }
        try {
            byte[] iv = new byte[IV_LENGTH];
            random.nextBytes(iv);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, primaryKeySpec, new GCMParameterSpec(TAG_BITS, iv));
            byte[] ciphertext = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));
            ByteBuffer buffer = ByteBuffer.allocate(IV_LENGTH + ciphertext.length);
            buffer.put(iv);
            buffer.put(ciphertext);
            return Base64.getEncoder().encodeToString(buffer.array());
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to encrypt token", ex);
        }
    }

    public String decrypt(String encoded) {
        if (encoded == null || encoded.isBlank()) {
            return null;
        }
        try {
            return decryptWithKey(encoded, primaryKeySpec);
        } catch (Exception primaryFailure) {
            for (SecretKeySpec fallback : fallbackKeySpecs) {
                try {
                    return decryptWithKey(encoded, fallback);
                } catch (Exception ignored) {
                    // Try next fallback rotation key
                }
            }
            throw new IllegalStateException("Failed to decrypt token", primaryFailure);
        }
    }

    public String reencrypt(String encoded) {
        String plain = decrypt(encoded);
        return plain != null ? encrypt(plain) : null;
    }

    private static String decryptWithKey(String encoded, SecretKeySpec keySpec) throws Exception {
        byte[] all = Base64.getDecoder().decode(encoded);
        ByteBuffer buffer = ByteBuffer.wrap(all);
        byte[] iv = new byte[IV_LENGTH];
        buffer.get(iv);
        byte[] ciphertext = new byte[buffer.remaining()];
        buffer.get(ciphertext);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, keySpec, new GCMParameterSpec(TAG_BITS, iv));
        return new String(cipher.doFinal(ciphertext), StandardCharsets.UTF_8);
    }

    private static SecretKeySpec deriveAesKey(String secret) throws Exception {
        byte[] key = MessageDigest.getInstance("SHA-256").digest(secret.getBytes(StandardCharsets.UTF_8));
        return new SecretKeySpec(key, "AES");
    }

    private static boolean nonBlank(String value) {
        return value != null && !value.isBlank();
    }

    public static String maskHint(String token) {
        if (token == null || token.isBlank()) {
            return null;
        }
        String trimmed = token.trim();
        if (trimmed.length() <= 8) {
            return "****";
        }
        return trimmed.substring(0, 4) + "..." + trimmed.substring(trimmed.length() - 4);
    }
}
