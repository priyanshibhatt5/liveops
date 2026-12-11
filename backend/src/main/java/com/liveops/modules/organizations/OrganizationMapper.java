package com.liveops.modules.organizations;

import com.liveops.domain.Role;
import com.liveops.domain.Tenant;
import com.liveops.domain.User;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.UUID;

@Component
public class OrganizationMapper {

    public record OrganizationView(
            UUID id,
            String name,
            String slug,
            long memberCount,
            Instant createdAt
    ) {}

    public record OrganizationMemberView(
            UUID id,
            String fullName,
            String email,
            Role role,
            Instant createdAt
    ) {}

    public OrganizationView toOrganizationView(Tenant tenant, long memberCount) {
        return new OrganizationView(
                tenant.getId(),
                tenant.getName(),
                tenant.getSlug(),
                memberCount,
                tenant.getCreatedAt()
        );
    }

    public OrganizationMemberView toMemberView(User user) {
        return new OrganizationMemberView(
                user.getId(),
                user.getFullName(),
                user.getEmail(),
                user.getRole(),
                user.getCreatedAt()
        );
    }
}
