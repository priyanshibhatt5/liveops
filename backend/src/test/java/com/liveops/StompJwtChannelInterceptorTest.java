package com.liveops;

import com.liveops.config.AppProperties;
import com.liveops.domain.Role;
import com.liveops.security.JwtService;
import com.liveops.security.LiveOpsPrincipal;
import com.liveops.security.StompJwtChannelInterceptor;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class StompJwtChannelInterceptorTest {

    private final JwtService jwtService = new JwtService(new AppProperties(
            "test-secret-key-at-least-32-characters-long-12345",
            3600000,
            false,
            true,
            false,
            false,
            false,
            false,
            List.of("http://localhost:5173")
    ));
    private final StompJwtChannelInterceptor interceptor = new StompJwtChannelInterceptor(jwtService);
    private final MessageChannel dummyChannel = (message, timeout) -> true;

    @Test
    void connectRequiresValidBearerToken() {
        StompHeaderAccessor noAuth = StompHeaderAccessor.create(StompCommand.CONNECT);
        Message<byte[]> msg = MessageBuilder.createMessage(new byte[0], noAuth.getMessageHeaders());
        assertThrows(AccessDeniedException.class, () -> interceptor.preSend(msg, dummyChannel));
    }

    @Test
    void subscribeAllowsOwnTenantAndBlocksCrossTenant() {
        UUID tenantA = UUID.randomUUID();
        UUID tenantB = UUID.randomUUID();
        LiveOpsPrincipal principal = new LiveOpsPrincipal(UUID.randomUUID(), tenantA, "a@acme.io", "Alice", Role.ADMIN);
        String token = jwtService.generateToken(principal);

        StompHeaderAccessor connect = StompHeaderAccessor.create(StompCommand.CONNECT);
        connect.setLeaveMutable(true);
        connect.addNativeHeader(HttpHeaders.AUTHORIZATION, "Bearer " + token);
        Message<?> connected = interceptor.preSend(
                MessageBuilder.createMessage(new byte[0], connect.getMessageHeaders()),
                dummyChannel
        );
        var userAuth = (UsernamePasswordAuthenticationToken) StompHeaderAccessor.wrap(connected).getUser();
        assertNotNull(userAuth);

        StompHeaderAccessor ownSub = StompHeaderAccessor.create(StompCommand.SUBSCRIBE);
        ownSub.setUser(userAuth);
        ownSub.setDestination("/topic/tenants/" + tenantA + "/incidents");
        assertDoesNotThrow(() -> interceptor.preSend(
                MessageBuilder.createMessage(new byte[0], ownSub.getMessageHeaders()),
                dummyChannel
        ));

        StompHeaderAccessor otherSub = StompHeaderAccessor.create(StompCommand.SUBSCRIBE);
        otherSub.setUser(userAuth);
        otherSub.setDestination("/topic/tenants/" + tenantB + "/incidents");
        assertThrows(AccessDeniedException.class, () -> interceptor.preSend(
                MessageBuilder.createMessage(new byte[0], otherSub.getMessageHeaders()),
                dummyChannel
        ));
    }
}
