package com.ticketing.platform.catalog.security;

import com.ticketing.platform.user.domain.Role;
import com.ticketing.platform.user.repository.UserRepository;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;
import java.util.UUID;

@Component("catalogAccess")
public class CatalogAccess {
    private final UserRepository users;

    public CatalogAccess(UserRepository users) {
        this.users = users;
    }

    public boolean canManage(Authentication authentication, UUID ownerId) {
        if (authentication == null || !authentication.isAuthenticated() || ownerId == null
                || !(authentication.getPrincipal() instanceof Jwt jwt)
                || !ownerId.toString().equals(jwt.getSubject())) {
            return false;
        }
        return users.findById(ownerId)
                .map(user -> user.getRole() == Role.ORGANIZER || user.getRole() == Role.ADMIN)
                .orElse(false);
    }
}

