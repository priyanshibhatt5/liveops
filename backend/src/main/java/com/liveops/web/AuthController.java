package com.liveops.web;

import com.liveops.security.LiveOpsPrincipal;
import com.liveops.service.AuthService;
import com.liveops.web.dto.AuthDtos.*;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/auth")
public class AuthController {

    private final AuthService authService;

    public AuthController(AuthService authService) {
        this.authService = authService;
    }

    @PostMapping("/register")
    @ResponseStatus(HttpStatus.CREATED)
    public AuthResponse register(@Valid @RequestBody RegisterRequest request) {
        return authService.register(request);
    }

    @PostMapping("/login")
    public AuthResponse login(@Valid @RequestBody LoginRequest request) {
        return authService.login(request);
    }

    @GetMapping("/me")
    public UserView me(@AuthenticationPrincipal LiveOpsPrincipal principal) {
        return authService.currentUser(principal);
    }

    @GetMapping("/members")
    public List<UserView> members(@AuthenticationPrincipal LiveOpsPrincipal principal) {
        return authService.listMembers(principal.tenantId());
    }

    @PostMapping("/members")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasRole('ADMIN')")
    public UserView createMember(
            @AuthenticationPrincipal LiveOpsPrincipal principal,
            @Valid @RequestBody CreateMemberRequest request
    ) {
        return authService.createMember(principal, request);
    }
}
