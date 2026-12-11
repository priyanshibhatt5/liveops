package com.liveops;

import com.liveops.config.AppProperties;
import com.liveops.domain.Incident;
import com.liveops.domain.Role;
import com.liveops.repository.IncidentRepository;
import com.liveops.security.JwtService;
import com.liveops.security.LiveOpsPrincipal;
import com.liveops.security.StompJwtChannelInterceptor;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.http.HttpHeaders;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;

import java.util.List;
import java.util.Optional;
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

        // Non-tenant topic must also be rejected
        StompHeaderAccessor nonTenantSub = StompHeaderAccessor.create(StompCommand.SUBSCRIBE);
        nonTenantSub.setUser(userAuth);
        nonTenantSub.setDestination("/topic/global");
        assertThrows(AccessDeniedException.class, () -> interceptor.preSend(
                MessageBuilder.createMessage(new byte[0], nonTenantSub.getMessageHeaders()),
                dummyChannel
        ));
    }

    @Test
    void enforcesIncidentRoomOwnershipAndViewerWriteProtection() {
        UUID tenantA = UUID.randomUUID();
        UUID ownedIncId = UUID.randomUUID();
        UUID unownedIncId = UUID.randomUUID();

        IncidentRepository repo = Mockito.mock(IncidentRepository.class);
        Mockito.when(repo.findByIdAndTenantId(ownedIncId, tenantA)).thenReturn(Optional.of(Mockito.mock(Incident.class)));
        Mockito.when(repo.findByIdAndTenantId(unownedIncId, tenantA)).thenReturn(Optional.empty());

        StompJwtChannelInterceptor strictInterceptor = new StompJwtChannelInterceptor(jwtService, repo);
        LiveOpsPrincipal viewerPrincipal = new LiveOpsPrincipal(UUID.randomUUID(), tenantA, "v@acme.io", "Viewer", Role.VIEWER);
        var viewerAuth = new UsernamePasswordAuthenticationToken(viewerPrincipal, null, List.of());

        StompHeaderAccessor ownedRoomSub = StompHeaderAccessor.create(StompCommand.SUBSCRIBE);
        ownedRoomSub.setUser(viewerAuth);
        ownedRoomSub.setDestination("/topic/tenants/" + tenantA + "/incidents/" + ownedIncId);
        assertDoesNotThrow(() -> strictInterceptor.preSend(
                MessageBuilder.createMessage(new byte[0], ownedRoomSub.getMessageHeaders()),
                dummyChannel
        ));

        StompHeaderAccessor unownedRoomSub = StompHeaderAccessor.create(StompCommand.SUBSCRIBE);
        unownedRoomSub.setUser(viewerAuth);
        unownedRoomSub.setDestination("/topic/tenants/" + tenantA + "/incidents/" + unownedIncId);
        assertThrows(AccessDeniedException.class, () -> strictInterceptor.preSend(
                MessageBuilder.createMessage(new byte[0], unownedRoomSub.getMessageHeaders()),
                dummyChannel
        ));

        StompHeaderAccessor viewerChatSend = StompHeaderAccessor.create(StompCommand.SEND);
        viewerChatSend.setUser(viewerAuth);
        viewerChatSend.setDestination("/app/incidents/" + ownedIncId + "/chat");
        assertThrows(AccessDeniedException.class, () -> strictInterceptor.preSend(
                MessageBuilder.createMessage(new byte[0], viewerChatSend.getMessageHeaders()),
                dummyChannel
        ));
    }
}
