package com.ticketing.platform.catalog.security;

import com.ticketing.platform.user.domain.Role;
import com.ticketing.platform.user.domain.User;
import com.ticketing.platform.user.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class CatalogAccessTest {
    private final UserRepository users = mock(UserRepository.class);
    private final CatalogAccess access = new CatalogAccess(users);
    private final UUID id = UUID.randomUUID();

    @Test
    void allowsOrganizerAndAdmin() {
        for (Role role : List.of(Role.ORGANIZER, Role.ADMIN)) {
            when(users.findById(id)).thenReturn(Optional.of(user(role)));
            assertThat(access.canManage(authentication(), id)).isTrue();
        }
    }

    @Test
    void deniesOrdinaryUser() {
        when(users.findById(id)).thenReturn(Optional.of(user(Role.USER)));
        assertThat(access.canManage(authentication(), id)).isFalse();
    }

    @Test
    void deniesDifferentOwnerBeforeDatabaseLookup() {
        assertThat(access.canManage(authentication(), UUID.randomUUID())).isFalse();
        verifyNoInteractions(users);
    }

    @Test
    void deniesMissingIdentity() {
        assertThat(access.canManage(null, id)).isFalse();
        verifyNoInteractions(users);
    }

    @Test
    void deniesMissingAccount() {
        when(users.findById(id)).thenReturn(Optional.empty());
        assertThat(access.canManage(authentication(), id)).isFalse();
    }

    private JwtAuthenticationToken authentication() {
        Jwt jwt = Jwt.withTokenValue("unit-test").header("alg", "HS256")
                .subject(id.toString()).build();
        return new JwtAuthenticationToken(jwt, List.of());
    }

    private User user(Role role) {
        return new User("catalog@example.com", "unused-unit-test-hash", "Catalog User", role);
    }
}

