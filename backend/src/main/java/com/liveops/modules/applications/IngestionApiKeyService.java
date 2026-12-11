package com.liveops.modules.applications;

import com.liveops.modules.audit.AuditService;
import com.liveops.security.LiveOpsPrincipal;
import com.liveops.service.BadRequestException;
import com.liveops.service.NotFoundException;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Service
public class IngestionApiKeyService {

    public record CreateApiKeyRequest(@NotBlank @Size(max = 120) String name) {}

    public record ApiKeyView(
            UUID id,
            UUID applicationId,
            String name,
            String keyPrefix,
            boolean active,
            Instant lastUsedAt,
            Instant revokedAt,
            Instant createdAt
    ) {}

    public record CreatedApiKeyView(
            ApiKeyView metadata,
            String rawKey
    ) {}

    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    private final IngestionApiKeyRepository keyRepository;
    private final ApplicationRepository applicationRepository;
    private final AuditService auditService;

    public IngestionApiKeyService(
            IngestionApiKeyRepository keyRepository,
            ApplicationRepository applicationRepository,
            AuditService auditService
    ) {
        this.keyRepository = keyRepository;
        this.applicationRepository = applicationRepository;
        this.auditService = auditService;
    }

    @Transactional
    public CreatedApiKeyView createKey(LiveOpsPrincipal actor, UUID applicationId, CreateApiKeyRequest request) {
        applicationRepository.findByIdAndTenantId(applicationId, actor.tenantId())
                .orElseThrow(() -> new NotFoundException("Application not found"));

        CreatedApiKeyView created = issueKeyInternal(actor.tenantId(), applicationId, request.name().trim());
        auditService.record(
                actor.tenantId(),
                actor.userId(),
                actor.email(),
                "API_KEY_CREATED",
                "INGESTION_API_KEY",
                created.metadata().id().toString(),
                "Issued key prefix " + created.metadata().keyPrefix() + " for application " + applicationId
        );
        return created;
    }

    @Transactional
    public CreatedApiKeyView rotateKey(LiveOpsPrincipal actor, UUID applicationId, UUID keyId) {
        IngestionApiKey existing = keyRepository.findByIdAndApplicationIdAndTenantId(keyId, applicationId, actor.tenantId())
                .orElseThrow(() -> new NotFoundException("API key not found"));
        if (!existing.isActive()) {
            throw new BadRequestException("Cannot rotate an already revoked API key");
        }

        Instant now = Instant.now();
        existing.revoke(now);
        keyRepository.save(existing);

        CreatedApiKeyView replacement = issueKeyInternal(actor.tenantId(), applicationId, existing.getName());
        auditService.record(
                actor.tenantId(),
                actor.userId(),
                actor.email(),
                "API_KEY_ROTATED",
                "INGESTION_API_KEY",
                replacement.metadata().id().toString(),
                "Rotated old prefix " + existing.getKeyPrefix() + " -> " + replacement.metadata().keyPrefix()
        );
        return replacement;
    }

    @Transactional
    public void revokeKey(LiveOpsPrincipal actor, UUID applicationId, UUID keyId) {
        IngestionApiKey existing = keyRepository.findByIdAndApplicationIdAndTenantId(keyId, applicationId, actor.tenantId())
                .orElseThrow(() -> new NotFoundException("API key not found"));
        if (!existing.isActive()) {
            return;
        }
        existing.revoke(Instant.now());
        keyRepository.save(existing);
        auditService.record(
                actor.tenantId(),
                actor.userId(),
                actor.email(),
                "API_KEY_REVOKED",
                "INGESTION_API_KEY",
                existing.getId().toString(),
                "Revoked key prefix " + existing.getKeyPrefix()
        );
    }

    @Transactional(readOnly = true)
    public List<ApiKeyView> listKeys(UUID tenantId, UUID applicationId) {
        applicationRepository.findByIdAndTenantId(applicationId, tenantId)
                .orElseThrow(() -> new NotFoundException("Application not found"));
        return keyRepository.findByApplicationIdAndTenantIdOrderByCreatedAtDesc(applicationId, tenantId)
                .stream()
                .map(this::toView)
                .toList();
    }

    @Transactional
    public Optional<ApiKeyPrincipal> authenticateRawKey(String rawKey) {
        if (rawKey == null || rawKey.isBlank()) {
            return Optional.empty();
        }
        String hash = sha256Hex(rawKey.trim());
        Optional<IngestionApiKey> maybeKey = keyRepository.findByKeyHash(hash);
        if (maybeKey.isEmpty()) {
            return Optional.empty();
        }
        IngestionApiKey key = maybeKey.get();
        if (!key.isActive()) {
            auditService.record(
                    key.getTenantId(),
                    null,
                    "api-key:" + key.getKeyPrefix(),
                    "API_KEY_REJECTED_REVOKED",
                    "INGESTION_API_KEY",
                    key.getId().toString(),
                    "Rejected revoked ingestion API key prefix " + key.getKeyPrefix()
            );
            return Optional.empty();
        }
        key.markUsed(Instant.now());
        keyRepository.save(key);
        return Optional.of(new ApiKeyPrincipal(
                key.getId(),
                key.getTenantId(),
                key.getApplicationId(),
                key.getKeyPrefix()
        ));
    }

    private CreatedApiKeyView issueKeyInternal(UUID tenantId, UUID applicationId, String name) {
        byte[] randomBytes = new byte[24];
        SECURE_RANDOM.nextBytes(randomBytes);
        String tokenBody = Base64.getUrlEncoder().withoutPadding().encodeToString(randomBytes);
        String prefix = "lo_live_" + tokenBody.substring(0, 8);
        String rawKey = prefix + "_" + tokenBody.substring(8);
        String keyHash = sha256Hex(rawKey);

        IngestionApiKey saved = keyRepository.save(new IngestionApiKey(
                UUID.randomUUID(),
                tenantId,
                applicationId,
                name,
                prefix,
                keyHash,
                Instant.now()
        ));
        return new CreatedApiKeyView(toView(saved), rawKey);
    }

    public static String sha256Hex(String input) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hashed = digest.digest(input.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hashed);
        } catch (Exception ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }

    private ApiKeyView toView(IngestionApiKey key) {
        return new ApiKeyView(
                key.getId(),
                key.getApplicationId(),
                key.getName(),
                key.getKeyPrefix(),
                key.isActive(),
                key.getLastUsedAt(),
                key.getRevokedAt(),
                key.getCreatedAt()
        );
    }
}
