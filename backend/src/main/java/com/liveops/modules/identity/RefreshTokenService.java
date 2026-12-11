package com.liveops.modules.identity;

import com.liveops.modules.applications.IngestionApiKeyService;
import com.liveops.service.BadRequestException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.UUID;

@Service
public class RefreshTokenService {

    private static final long REFRESH_TTL_SECONDS = 7L * 24L * 3600L;
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    public record RotatedToken(UUID tenantId, UUID userId, String newRawToken) {}

    private final RefreshTokenRepository refreshTokenRepository;

    public RefreshTokenService(RefreshTokenRepository refreshTokenRepository) {
        this.refreshTokenRepository = refreshTokenRepository;
    }

    @Transactional
    public String issue(UUID tenantId, UUID userId) {
        byte[] bytes = new byte[32];
        SECURE_RANDOM.nextBytes(bytes);
        String raw = "lo_rt_" + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        String hash = IngestionApiKeyService.sha256Hex(raw);
        Instant now = Instant.now();

        refreshTokenRepository.save(new RefreshToken(
                UUID.randomUUID(),
                tenantId,
                userId,
                hash,
                now.plusSeconds(REFRESH_TTL_SECONDS),
                now
        ));
        return raw;
    }

    @Transactional
    public RotatedToken rotate(String rawRefreshToken) {
        if (rawRefreshToken == null || rawRefreshToken.isBlank()) {
            throw new BadRequestException("Missing refresh token");
        }
        String hash = IngestionApiKeyService.sha256Hex(rawRefreshToken.trim());
        RefreshToken existing = refreshTokenRepository.findByTokenHash(hash)
                .orElseThrow(() -> new BadRequestException("Invalid refresh token"));

        Instant now = Instant.now();
        if (existing.isRevoked() || existing.isExpired(now)) {
            throw new BadRequestException("Refresh token is expired or revoked");
        }

        existing.revoke(now);
        refreshTokenRepository.save(existing);

        String replacement = issue(existing.getTenantId(), existing.getUserId());
        return new RotatedToken(existing.getTenantId(), existing.getUserId(), replacement);
    }

    @Transactional
    public void revokeIfPresent(String rawRefreshToken) {
        if (rawRefreshToken == null || rawRefreshToken.isBlank()) {
            return;
        }
        String hash = IngestionApiKeyService.sha256Hex(rawRefreshToken.trim());
        refreshTokenRepository.findByTokenHash(hash).ifPresent(rt -> {
            if (!rt.isRevoked()) {
                rt.revoke(Instant.now());
                refreshTokenRepository.save(rt);
            }
        });
    }
}
