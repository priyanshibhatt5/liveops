package com.liveops.repository;

import com.liveops.domain.Role;
import com.liveops.domain.User;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface UserRepository extends JpaRepository<User, UUID> {
    Optional<User> findByEmailIgnoreCase(String email);
    boolean existsByEmailIgnoreCase(String email);
    List<User> findByTenantIdOrderByFullNameAsc(UUID tenantId);
    Optional<User> findByIdAndTenantId(UUID id, UUID tenantId);
    long countByTenantId(UUID tenantId);
    long countByTenantIdAndRole(UUID tenantId, Role role);
}
