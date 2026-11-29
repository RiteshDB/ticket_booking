package com.ticketing.platform.booking.security;

import com.ticketing.platform.user.domain.Role;
import com.ticketing.platform.user.repository.UserRepository;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;
import java.util.UUID;

@Component("holdAccess")
public class HoldAccess {
    private final UserRepository users;

    public HoldAccess(UserRepository users) { this.users = users; }

    public boolean isSelf(Authentication authentication, UUID customerId) {
        return matches(authentication, customerId) && users.existsById(customerId);
    }

    public boolean canCreate(Authentication authentication, UUID customerId) {
        return matches(authentication, customerId) && users.findById(customerId)
                .map(user -> user.getRole() == Role.USER).orElse(false);
    }

    private boolean matches(Authentication authentication, UUID customerId) {
        return authentication != null && authentication.isAuthenticated() && customerId != null
                && authentication.getPrincipal() instanceof Jwt jwt
                && customerId.toString().equals(jwt.getSubject());
    }
}
