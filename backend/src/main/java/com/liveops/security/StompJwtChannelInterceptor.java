package com.liveops.security;

import com.liveops.domain.Role;
import com.liveops.repository.IncidentRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.messaging.support.MessageHeaderAccessor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.UUID;

@Component
public class StompJwtChannelInterceptor implements ChannelInterceptor {

    private static final String TENANT_TOPIC_PREFIX = "/topic/tenants/";
    private static final String APP_INCIDENTS_PREFIX = "/app/incidents/";

    private final JwtService jwtService;
    private final IncidentRepository incidentRepository;

    public StompJwtChannelInterceptor(JwtService jwtService) {
        this(jwtService, null);
    }

    @Autowired
    public StompJwtChannelInterceptor(JwtService jwtService, IncidentRepository incidentRepository) {
        this.jwtService = jwtService;
        this.incidentRepository = incidentRepository;
    }

    @Override
    public Message<?> preSend(Message<?> message, MessageChannel channel) {
        StompHeaderAccessor accessor = MessageHeaderAccessor.getAccessor(message, StompHeaderAccessor.class);
        if (accessor == null || accessor.getCommand() == null) {
            return message;
        }

        if (StompCommand.CONNECT.equals(accessor.getCommand())) {
            String authHeader = accessor.getFirstNativeHeader(HttpHeaders.AUTHORIZATION);
            if (authHeader == null || !authHeader.startsWith("Bearer ")) {
                throw new AccessDeniedException("Missing Bearer token on STOMP CONNECT");
            }
            try {
                LiveOpsPrincipal principal = jwtService.parseToken(authHeader.substring(7));
                var authentication = new UsernamePasswordAuthenticationToken(
                        principal,
                        null,
                        List.of(new SimpleGrantedAuthority("ROLE_" + principal.role().name()))
                );
                accessor.setUser(authentication);
            } catch (Exception ex) {
                throw new AccessDeniedException("Invalid JWT on STOMP CONNECT", ex);
            }
        } else if (StompCommand.SUBSCRIBE.equals(accessor.getCommand())) {
            LiveOpsPrincipal principal = requirePrincipal(accessor, "Unauthenticated STOMP subscription");
            String destination = accessor.getDestination();
            if (destination == null || !destination.startsWith(TENANT_TOPIC_PREFIX)) {
                throw new AccessDeniedException("STOMP subscription must target tenant-scoped destination");
            }
            String remainder = destination.substring(TENANT_TOPIC_PREFIX.length());
            String[] segments = remainder.split("/");
            if (segments.length == 0) {
                throw new AccessDeniedException("Invalid tenant topic destination");
            }
            UUID requestedTenantId;
            try {
                requestedTenantId = UUID.fromString(segments[0]);
            } catch (IllegalArgumentException ex) {
                throw new AccessDeniedException("Invalid tenant topic destination");
            }
            if (!principal.tenantId().equals(requestedTenantId)) {
                throw new AccessDeniedException("Cross-tenant STOMP subscription denied");
            }
            // Enforce incident ownership on /topic/tenants/{tenantId}/incidents/{incidentId}[/...]
            if (segments.length >= 3 && "incidents".equals(segments[1])) {
                UUID incidentId;
                try {
                    incidentId = UUID.fromString(segments[2]);
                } catch (IllegalArgumentException ex) {
                    throw new AccessDeniedException("Invalid incident room identifier");
                }
                verifyIncidentOwnership(principal, incidentId);
            }
        } else if (StompCommand.SEND.equals(accessor.getCommand())) {
            LiveOpsPrincipal principal = requirePrincipal(accessor, "Unauthenticated STOMP message");
            String destination = accessor.getDestination();
            if (destination != null && destination.startsWith(APP_INCIDENTS_PREFIX)) {
                String remainder = destination.substring(APP_INCIDENTS_PREFIX.length());
                String[] segments = remainder.split("/");
                if (segments.length >= 2) {
                    UUID incidentId;
                    try {
                        incidentId = UUID.fromString(segments[0]);
                    } catch (IllegalArgumentException ex) {
                        throw new AccessDeniedException("Invalid incident room destination");
                    }
                    verifyIncidentOwnership(principal, incidentId);
                    String action = segments[1];
                    if (("chat".equals(action) || "note".equals(action) || "shared-notes".equals(action))
                            && principal.role() == Role.VIEWER) {
                        throw new AccessDeniedException("VIEWER role cannot post room messages or notes");
                    }
                }
            }
        }

        return message;
    }

    private LiveOpsPrincipal requirePrincipal(StompHeaderAccessor accessor, String reason) {
        if (!(accessor.getUser() instanceof UsernamePasswordAuthenticationToken auth)
                || !(auth.getPrincipal() instanceof LiveOpsPrincipal principal)) {
            throw new AccessDeniedException(reason);
        }
        return principal;
    }

    private void verifyIncidentOwnership(LiveOpsPrincipal principal, UUID incidentId) {
        if (incidentRepository == null) {
            return;
        }
        boolean owned = incidentRepository.findByIdAndTenantId(incidentId, principal.tenantId()).isPresent();
        if (!owned) {
            throw new AccessDeniedException("Incident room not found for authenticated organization");
        }
    }
}
