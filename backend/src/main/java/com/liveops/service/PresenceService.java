package com.liveops.service;

import com.liveops.security.LiveOpsPrincipal;
import com.liveops.web.dto.OperationsDtos.OnlineResponderView;

import java.util.List;
import java.util.UUID;

public interface PresenceService {
    void heartbeat(LiveOpsPrincipal principal);
    List<OnlineResponderView> listOnline(UUID tenantId);
}
