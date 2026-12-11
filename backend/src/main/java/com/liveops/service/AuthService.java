package com.liveops.service;

import com.liveops.domain.Role;
import com.liveops.domain.Tenant;
import com.liveops.domain.User;
import com.liveops.modules.audit.AuditService;
import com.liveops.repository.TenantRepository;
import com.liveops.repository.UserRepository;
import com.liveops.security.JwtService;
import com.liveops.security.LiveOpsPrincipal;
import com.liveops.web.dto.AuthDtos.*;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

@Service
public class AuthService {

    private final TenantRepository tenantRepository;
    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;
    private final AuditService auditService;

    public AuthService(
            TenantRepository tenantRepository,
            UserRepository userRepository,
            PasswordEncoder passwordEncoder,
            JwtService jwtService,
            AuditService auditService
    ) {
        this.tenantRepository = tenantRepository;
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.jwtService = jwtService;
        this.auditService = auditService;
    }

    @Transactional
    public AuthResponse register(RegisterRequest request) {
        String normalizedEmail = request.email().trim().toLowerCase(Locale.ROOT);
        if (userRepository.existsByEmailIgnoreCase(normalizedEmail)) {
            throw new ConflictException("An account with this email already exists");
        }

        String baseSlug = toSlug(request.organizationName());
        String slug = baseSlug;
        int suffix = 1;
        while (tenantRepository.existsBySlug(slug)) {
            slug = baseSlug + "-" + (++suffix);
        }

        Instant now = Instant.now();
        Tenant tenant = new Tenant(UUID.randomUUID(), request.organizationName().trim(), slug, now);
        tenantRepository.save(tenant);

        User admin = new User(
                UUID.randomUUID(),
                tenant.getId(),
                normalizedEmail,
                request.fullName().trim(),
                passwordEncoder.encode(request.password()),
                Role.ADMIN,
                now
        );
        userRepository.save(admin);
        auditService.record(
                tenant.getId(),
                admin.getId(),
                admin.getEmail(),
                "ORG_REGISTERED",
                "TENANT",
                tenant.getId().toString(),
                "Registered organization '" + tenant.getName() + "'"
        );

        return buildAuthResponse(admin, tenant);
    }

    @Transactional(readOnly = true)
    public AuthResponse login(LoginRequest request) {
        User user = userRepository.findByEmailIgnoreCase(request.email().trim())
                .orElseThrow(() -> new BadRequestException("Invalid email or password"));

        if (!passwordEncoder.matches(request.password(), user.getPasswordHash())) {
            throw new BadRequestException("Invalid email or password");
        }

        Tenant tenant = tenantRepository.findById(user.getTenantId())
                .orElseThrow(() -> new NotFoundException("Tenant not found"));

        auditService.record(
                tenant.getId(),
                user.getId(),
                user.getEmail(),
                "USER_LOGIN",
                "USER",
                user.getId().toString(),
                "User authenticated"
        );
        return buildAuthResponse(user, tenant);
    }

    @Transactional(readOnly = true)
    public UserView currentUser(LiveOpsPrincipal principal) {
        User user = userRepository.findByIdAndTenantId(principal.userId(), principal.tenantId())
                .orElseThrow(() -> new NotFoundException("User not found"));
        Tenant tenant = tenantRepository.findById(principal.tenantId())
                .orElseThrow(() -> new NotFoundException("Tenant not found"));
        return toUserView(user, tenant);
    }

    @Transactional
    public UserView createMember(LiveOpsPrincipal actor, CreateMemberRequest request) {
        String normalizedEmail = request.email().trim().toLowerCase(Locale.ROOT);
        if (userRepository.existsByEmailIgnoreCase(normalizedEmail)) {
            throw new ConflictException("An account with this email already exists");
        }

        Tenant tenant = tenantRepository.findById(actor.tenantId())
                .orElseThrow(() -> new NotFoundException("Tenant not found"));

        Role role = request.role() != null ? request.role() : Role.RESPONDER;
        User user = new User(
                UUID.randomUUID(),
                actor.tenantId(),
                normalizedEmail,
                request.fullName().trim(),
                passwordEncoder.encode(request.password()),
                role,
                Instant.now()
        );
        userRepository.save(user);
        auditService.record(
                actor.tenantId(),
                actor.userId(),
                actor.email(),
                "MEMBER_CREATED",
                "USER",
                user.getId().toString(),
                "Created member " + user.getEmail() + " with role " + role
        );
        return toUserView(user, tenant);
    }

    @Transactional(readOnly = true)
    public List<UserView> listMembers(UUID tenantId) {
        Tenant tenant = tenantRepository.findById(tenantId)
                .orElseThrow(() -> new NotFoundException("Tenant not found"));
        return userRepository.findByTenantIdOrderByFullNameAsc(tenantId)
                .stream()
                .map(u -> toUserView(u, tenant))
                .toList();
    }

    private AuthResponse buildAuthResponse(User user, Tenant tenant) {
        LiveOpsPrincipal principal = new LiveOpsPrincipal(
                user.getId(),
                tenant.getId(),
                user.getEmail(),
                user.getFullName(),
                user.getRole()
        );
        String token = jwtService.generateToken(principal);
        return new AuthResponse(token, toUserView(user, tenant));
    }

    private UserView toUserView(User user, Tenant tenant) {
        return new UserView(
                user.getId(),
                tenant.getId(),
                tenant.getName(),
                tenant.getSlug(),
                user.getEmail(),
                user.getFullName(),
                user.getRole()
        );
    }

    private String toSlug(String name) {
        String cleaned = name.trim().toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9]+", "-")
                .replaceAll("(^-|-$)", "");
        return cleaned.isEmpty() ? "org" : cleaned;
    }
}
