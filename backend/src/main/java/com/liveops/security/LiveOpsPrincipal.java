package com.liveops.security;

import com.liveops.domain.Role;

import java.security.Principal;
import java.util.UUID;

public record LiveOpsPrincipal(
        UUID userId,
        UUID tenantId,
        String email,
        String fullName,
        Role role
) implements Principal {
    @Override
    public String getName() {
        return email;
    }
}
