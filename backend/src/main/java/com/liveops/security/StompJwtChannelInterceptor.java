package com.liveops.security;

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
    private final JwtService jwtService;

    public StompJwtChannelInterceptor(JwtService jwtService) {
        this.jwtService = jwtService;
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
            if (!(accessor.getUser() instanceof UsernamePasswordAuthenticationToken auth)
                    || !(auth.getPrincipal() instanceof LiveOpsPrincipal principal)) {
                throw new AccessDeniedException("Unauthenticated STOMP subscription");
            }
            String destination = accessor.getDestination();
            if (destination != null && destination.startsWith(TENANT_TOPIC_PREFIX)) {
                String remainder = destination.substring(TENANT_TOPIC_PREFIX.length());
                int slashIdx = remainder.indexOf('/');
                String targetTenant = slashIdx >= 0 ? remainder.substring(0, slashIdx) : remainder;
                UUID requestedTenantId;
                try {
                    requestedTenantId = UUID.fromString(targetTenant);
                } catch (IllegalArgumentException ex) {
                    throw new AccessDeniedException("Invalid tenant topic destination");
                }
                if (!principal.tenantId().equals(requestedTenantId)) {
                    throw new AccessDeniedException("Cross-tenant STOMP subscription denied");
                }
            }
        }

        return message;
    }
}
