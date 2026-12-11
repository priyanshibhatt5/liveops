package com.liveops.modules.identity;

import com.liveops.domain.Tenant;
import com.liveops.domain.User;
import com.liveops.security.LiveOpsPrincipal;
import com.liveops.web.dto.AuthDtos.UserView;
import org.springframework.stereotype.Component;

@Component
public class IdentityMapper {

    public LiveOpsPrincipal toPrincipal(User user) {
        return new LiveOpsPrincipal(
                user.getId(),
                user.getTenantId(),
                user.getEmail(),
                user.getFullName(),
                user.getRole()
        );
    }

    public UserView toUserView(User user, Tenant tenant) {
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
}
