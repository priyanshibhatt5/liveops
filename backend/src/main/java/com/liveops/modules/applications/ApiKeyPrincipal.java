package com.liveops.modules.applications;

import java.security.Principal;
import java.util.UUID;

public record ApiKeyPrincipal(
        UUID keyId,
        UUID tenantId,
        UUID applicationId,
        String keyPrefix
) implements Principal {
    @Override
    public String getName() {
        return keyPrefix;
    }
}
