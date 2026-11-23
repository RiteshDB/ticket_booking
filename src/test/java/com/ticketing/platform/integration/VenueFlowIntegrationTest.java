package com.ticketing.platform.integration;

import com.ticketing.platform.TestcontainersConfiguration;
import com.ticketing.platform.catalog.api.CreateVenueRequest;
import com.ticketing.platform.catalog.service.VenueService;
import com.ticketing.platform.user.domain.Role;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class VenueFlowIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired VenueService venues;
    @Autowired JwtDecoder decoder;
    private final List<UUID> accounts = new ArrayList<>();

    @AfterEach
    void cleanUp() {
        SecurityContextHolder.clearContext();
        for (UUID id : accounts) {
            jdbc.update("DELETE FROM venues WHERE owner_id = ?", id);
            jdbc.update("DELETE FROM users WHERE id = ?", id);
        }
    }

    @Test
    void ordinaryUserCannotCreateVenue() throws Exception {
        Actor actor = actor(Role.USER);
        var result = create(actor, "Demo Hall", "Ankola", "Asia/Kolkata");
        assertThat(result.getResponse().getStatus()).isEqualTo(403);
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM venues WHERE owner_id = ?", Long.class, actor.id())).isZero();
    }

    @Test
    void organizerCreatesAuditedVenueWithPublicLocation() throws Exception {
        Actor actor = actor(Role.ORGANIZER);
        var result = create(actor, " Demo Hall ", " Ankola ", "Asia/Kolkata");
        assertThat(result.getResponse().getStatus()).isEqualTo(201);
        String id = JsonPath.read(result.getResponse().getContentAsString(), "$.id");
        assertThat(jdbc.queryForObject(
                "SELECT owner_id FROM venues WHERE id = ?", UUID.class, UUID.fromString(id)))
                .isEqualTo(actor.id());
        assertThat(jdbc.queryForObject(
                "SELECT created_at IS NOT NULL AND updated_at IS NOT NULL FROM venues WHERE id = ?",
                Boolean.class, UUID.fromString(id))).isTrue();
        mvc.perform(get(result.getResponse().getHeader("Location")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Demo Hall"))
                .andExpect(jsonPath("$.city").value("Ankola"))
                .andExpect(jsonPath("$.ownerId").doesNotExist());
    }

    @Test
    void adminCanCreateVenue() throws Exception {
        assertThat(create(actor(Role.ADMIN), "Admin Hall", "Ankola", "Asia/Kolkata")
                .getResponse().getStatus()).isEqualTo(201);
    }

    @Test
    void publicCityFilterIsCaseInsensitiveAndPagesHaveDeterministicOrdering() throws Exception {
        Actor actor = actor(Role.ORGANIZER);
        String city = "City-" + UUID.randomUUID();
        for (String name : List.of("Beta", "Alpha", "Gamma")) {
            assertThat(create(actor, name, city, "Asia/Kolkata")
                    .getResponse().getStatus()).isEqualTo(201);
        }
        assertThat(create(actor, "Other", "Other-" + UUID.randomUUID(), "Asia/Kolkata")
                .getResponse().getStatus()).isEqualTo(201);
        mvc.perform(get("/api/v1/venues").param("city", city.toUpperCase(Locale.ROOT))
                        .param("size", "2").param("page", "0"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(3))
                .andExpect(jsonPath("$.content[0].name").value("Alpha"))
                .andExpect(jsonPath("$.content[1].name").value("Beta"));
        mvc.perform(get("/api/v1/venues").param("city", city)
                        .param("size", "2").param("page", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].name").value("Gamma"));
    }

    @Test
    void unknownVenueReturns404() throws Exception {
        mvc.perform(get("/api/v1/venues/" + UUID.randomUUID()))
                .andExpect(status().isNotFound());
    }

    @Test
    void unsupportedTimeZoneReturns400WithoutSaving() throws Exception {
        Actor actor = actor(Role.ORGANIZER);
        assertThat(create(actor, "Demo", "Ankola", "Not/AZone")
                .getResponse().getStatus()).isEqualTo(400);
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM venues WHERE owner_id = ?", Long.class, actor.id())).isZero();
    }

    @Test
    void boundsAreEnforcedForPublicQueries() throws Exception {
        mvc.perform(get("/api/v1/venues").param("page", "-1"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/venues").param("size", "101"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/venues").param("city", "x".repeat(81)))
                .andExpect(status().isBadRequest());
    }

    @Test
    void demotionAffectsNewWritesUsingTheSameJwt() throws Exception {
        Actor actor = actor(Role.ORGANIZER);
        assertThat(create(actor, "Before demotion", "Ankola", "Asia/Kolkata")
                .getResponse().getStatus()).isEqualTo(201);
        jdbc.update("UPDATE users SET role = 'USER', version = version + 1, updated_at = now() "
                + "WHERE id = ?", actor.id());
        assertThat(create(actor, "After demotion", "Ankola", "Asia/Kolkata")
                .getResponse().getStatus()).isEqualTo(403);
    }

    @Test
    void submittedOwnerCannotOverrideAuthenticatedIdentity() throws Exception {
        Actor actor = actor(Role.ORGANIZER);
        String body = """
                {"name":"Demo","city":"Ankola","address":"Road","timeZone":"Asia/Kolkata","ownerId":"%s"}
                """.formatted(UUID.randomUUID());
        var result = mvc.perform(post("/api/v1/venues")
                        .header("Authorization", "Bearer " + actor.token())
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated()).andReturn();
        String id = JsonPath.read(result.getResponse().getContentAsString(), "$.id");
        assertThat(jdbc.queryForObject("SELECT owner_id FROM venues WHERE id = ?",
                UUID.class, UUID.fromString(id))).isEqualTo(actor.id());
    }

    @Test
    void serviceBoundaryRejectsAnotherOwnerEvenWithoutController() throws Exception {
        Actor actor = actor(Role.ORGANIZER);
        var jwt = decoder.decode(actor.token());
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt, List.of()));
        assertThatThrownBy(() -> venues.create(
                new CreateVenueRequest("Demo", "Ankola", "Road", "Asia/Kolkata"),
                UUID.randomUUID())).isInstanceOf(AccessDeniedException.class);
    }

    private Actor actor(Role role) throws Exception {
        String email = "venue-" + UUID.randomUUID() + "@example.com";
        String credentials = """
                {"email":"%s","password":"a-long-demo-password","fullName":"Venue Demo"}
                """.formatted(email);
        String registration = mvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON).content(credentials))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        UUID id = UUID.fromString(JsonPath.read(registration, "$.id"));
        accounts.add(id);
        if (role != Role.USER) {
            jdbc.update("UPDATE users SET role = ?, version = version + 1, updated_at = now() "
                    + "WHERE id = ?", role.name(), id);
        }
        String login = mvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON).content(credentials))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return new Actor(id, JsonPath.read(login, "$.accessToken"));
    }

    private MvcResult create(Actor actor, String name, String city, String timeZone) throws Exception {
        String body = """
                {"name":"%s","city":"%s","address":"Demo Road","timeZone":"%s"}
                """.formatted(name, city, timeZone);
        return mvc.perform(post("/api/v1/venues").header("Authorization", "Bearer " + actor.token())
                .contentType(MediaType.APPLICATION_JSON).content(body)).andReturn();
    }

    private record Actor(UUID id, String token) {}
}
