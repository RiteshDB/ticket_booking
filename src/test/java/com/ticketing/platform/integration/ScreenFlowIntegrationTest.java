package com.ticketing.platform.integration;

import com.ticketing.platform.TestcontainersConfiguration;
import org.springframework.context.annotation.Import;
import com.ticketing.platform.catalog.api.CreateScreenRequest;
import com.ticketing.platform.catalog.domain.Seat;
import com.ticketing.platform.catalog.domain.SeatType;
import com.ticketing.platform.catalog.repository.SeatRepository;
import com.ticketing.platform.catalog.service.ScreenService;
import com.ticketing.platform.user.domain.Role;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.doAnswer;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@Import(TestcontainersConfiguration.class)
@AutoConfigureMockMvc
class ScreenFlowIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired ScreenService screens;
    @Autowired JwtDecoder decoder;
    @MockitoSpyBean SeatRepository seats;
    private final List<UUID> accounts = new ArrayList<>();

    @AfterEach
    void cleanUp() {
        SecurityContextHolder.clearContext();
        for (UUID id : accounts) {
            jdbc.update("DELETE FROM seats WHERE screen_id IN (SELECT s.id FROM screens s "
                    + "JOIN venues v ON s.venue_id = v.id WHERE v.owner_id = ?)", id);
            jdbc.update("DELETE FROM screens WHERE venue_id IN "
                    + "(SELECT id FROM venues WHERE owner_id = ?)", id);
            jdbc.update("DELETE FROM venues WHERE owner_id = ?", id);
        }
        for (UUID id : accounts) jdbc.update("DELETE FROM users WHERE id = ?", id);
    }

    @Test
    void ownerCreatesCompleteAuditedLayoutWithPublicLocation() throws Exception {
        Actor owner = actor(Role.ORGANIZER);
        UUID venue = venue(owner);
        var result = create(owner, venue, " Screen 1 ", 2, 12);
        assertThat(result.getResponse().getStatus()).isEqualTo(201);
        UUID screen = id(result);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM seats WHERE screen_id = ?",
                Integer.class, screen)).isEqualTo(24);
        assertThat(jdbc.queryForObject("SELECT bool_and(created_at IS NOT NULL "
                        + "AND updated_at IS NOT NULL) FROM seats WHERE screen_id = ?",
                Boolean.class, screen)).isTrue();
        mvc.perform(get(result.getResponse().getHeader("Location")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.screen.name").value("Screen 1"))
                .andExpect(jsonPath("$.screen.capacity").value(24))
                .andExpect(jsonPath("$.screen.createdAt").isNotEmpty())
                .andExpect(jsonPath("$.seats.length()").value(24))
                .andExpect(jsonPath("$.seats[9].label").value("A10"))
                .andExpect(jsonPath("$.seats[12].label").value("B1"))
                .andExpect(jsonPath("$.seats[0].seatType").value("STANDARD"));
    }

    @Test
    void anotherOrganizerCannotWriteEvenWithValidVenueId() throws Exception {
        Actor owner = actor(Role.ORGANIZER);
        UUID venue = venue(owner);
        assertThat(create(actor(Role.ORGANIZER), venue, "Intruder", 1, 1)
                .getResponse().getStatus()).isEqualTo(403);
        assertThat(screenCount(venue)).isZero();
    }

    @Test
    void administratorCanWriteAnotherOrganizersVenueWithoutChangingOwner() throws Exception {
        Actor owner = actor(Role.ORGANIZER);
        UUID venue = venue(owner);
        assertThat(create(actor(Role.ADMIN), venue, "Admin screen", 1, 1)
                .getResponse().getStatus()).isEqualTo(201);
        assertThat(jdbc.queryForObject("SELECT owner_id FROM venues WHERE id = ?",
                UUID.class, venue)).isEqualTo(owner.id());
    }

    @Test
    void demotedOwnerCannotWriteWithPreviouslyIssuedJwt() throws Exception {
        Actor owner = actor(Role.ORGANIZER);
        UUID venue = venue(owner);
        jdbc.update("UPDATE users SET role = 'USER', version = version + 1, "
                + "updated_at = now() WHERE id = ?", owner.id());
        assertThat(create(owner, venue, "Denied", 1, 1).getResponse().getStatus()).isEqualTo(403);
        assertThat(screenCount(venue)).isZero();
    }

    @Test
    void ordinaryUserAndAnonymousRequestsCannotCreateScreens() throws Exception {
        UUID venue = venue(actor(Role.ORGANIZER));
        assertThat(create(actor(Role.USER), venue, "Denied", 1, 1)
                .getResponse().getStatus()).isEqualTo(403);
        mvc.perform(post(path(venue)).contentType(MediaType.APPLICATION_JSON)
                        .content(body("Anonymous", 1, 1)))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void invalidLayoutsReturn400WithoutSaving() throws Exception {
        Actor owner = actor(Role.ORGANIZER);
        UUID venue = venue(owner);
        for (String request : List.of(body("Bad", 0, 1), body("Bad", 27, 1),
                body("Bad", 1, 41), body("Too large", 26, 40), body(" ", 1, 1),
                body("x".repeat(81), 1, 1), "{\"name\":\"Missing dimensions\"}",
                body("Bad enum", 1, 1).replace("STANDARD", "UNSUPPORTED"))) {
            mvc.perform(post(path(venue)).header("Authorization", "Bearer " + owner.token())
                            .contentType(MediaType.APPLICATION_JSON).content(request))
                    .andExpect(status().isBadRequest());
        }
        assertThat(screenCount(venue)).isZero();
    }

    @Test
    void duplicateNamesConflictWithinVenueButNotAcrossVenues() throws Exception {
        Actor owner = actor(Role.ORGANIZER);
        UUID first = venue(owner);
        UUID second = venue(owner);
        assertThat(create(owner, first, "Screen One", 1, 2).getResponse().getStatus()).isEqualTo(201);
        assertThat(create(owner, first, " screen one ", 1, 2).getResponse().getStatus()).isEqualTo(409);
        assertThat(create(owner, second, "SCREEN ONE", 1, 2).getResponse().getStatus()).isEqualTo(201);
        assertThat(screenCount(first)).isEqualTo(1);
    }

    @Test
    void listingIsPublicPagedBoundedAndVenueScoped() throws Exception {
        Actor owner = actor(Role.ORGANIZER);
        UUID first = venue(owner);
        UUID second = venue(owner);
        for (String name : List.of("Beta", "Alpha", "Gamma")) {
            assertThat(create(owner, first, name, 1, 1).getResponse().getStatus()).isEqualTo(201);
        }
        assertThat(create(owner, second, "Other", 1, 1).getResponse().getStatus()).isEqualTo(201);
        mvc.perform(get(path(first)).param("size", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(3))
                .andExpect(jsonPath("$.content[0].name").value("Alpha"))
                .andExpect(jsonPath("$.content[1].name").value("Beta"));
        mvc.perform(get(path(first)).param("size", "2").param("page", "1"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.content[0].name").value("Gamma"));
        mvc.perform(get(path(first)).param("size", "101")).andExpect(status().isBadRequest());
        mvc.perform(get(path(first)).param("page", "-1")).andExpect(status().isBadRequest());
    }

    @Test
    void wrongParentScreenPathAndUnknownResourcesReturn404() throws Exception {
        Actor owner = actor(Role.ORGANIZER);
        UUID first = venue(owner);
        UUID second = venue(owner);
        UUID screen = id(create(owner, first, "Screen", 1, 1));
        mvc.perform(get(path(second) + "/" + screen)).andExpect(status().isNotFound());
        mvc.perform(get(path(first) + "/" + UUID.randomUUID())).andExpect(status().isNotFound());
        mvc.perform(get(path(UUID.randomUUID()))).andExpect(status().isNotFound());
        assertThat(create(owner, UUID.randomUUID(), "Missing venue", 1, 1)
                .getResponse().getStatus()).isEqualTo(404);
    }

    @Test
    void validVenueWithoutScreensReturnsEmptyPage() throws Exception {
        UUID venue = venue(actor(Role.ORGANIZER));
        mvc.perform(get(path(venue))).andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(0))
                .andExpect(jsonPath("$.content").isEmpty());
    }

    @Test
    void simultaneousDuplicateRequestsProduceOneScreenAndOneConflict() throws Exception {
        Actor owner = actor(Role.ORGANIZER);
        UUID venue = venue(owner);
        var executor = Executors.newFixedThreadPool(2);
        var start = new CountDownLatch(1);
        try {
            var first = executor.submit(() -> {
                start.await();
                return create(owner, venue, "Same", 2, 3).getResponse().getStatus();
            });
            var second = executor.submit(() -> {
                start.await();
                return create(owner, venue, "same", 2, 3).getResponse().getStatus();
            });
            start.countDown();
            assertThat(List.of(first.get(30, TimeUnit.SECONDS), second.get(30, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(201, 409);
            assertThat(screenCount(venue)).isEqualTo(1);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM seats WHERE screen_id IN "
                    + "(SELECT id FROM screens WHERE venue_id = ?)", Integer.class, venue))
                    .isEqualTo(6);
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void seatFailureRollsBackAlreadyFlushedScreenAndPartialSeatInsert() throws Exception {
        Actor owner = actor(Role.ORGANIZER);
        UUID venue = venue(owner);
        var failedScreen = new AtomicReference<UUID>();
        // Force a failure after the screen flush and one real seat insert in the same transaction.
        doAnswer(invocation -> {
            List<Seat> pending = invocation.getArgument(0);
            Seat first = pending.getFirst();
            failedScreen.set(first.getScreenId());
            jdbc.update("INSERT INTO seats(id, screen_id, row_label, seat_number, seat_type, "
                            + "created_at, updated_at, version) VALUES (?, ?, ?, ?, ?, now(), now(), 0)",
                    UUID.randomUUID(), first.getScreenId(), first.getRowLabel(),
                    first.getSeatNumber(), first.getSeatType().name());
            throw new DataIntegrityViolationException("Simulated seat persistence failure");
        }).when(seats).saveAllAndFlush(anyList());
        assertThatThrownBy(() -> create(owner, venue, "Rollback", 2, 3))
                .hasRootCauseInstanceOf(DataIntegrityViolationException.class);
        assertThat(failedScreen.get()).isNotNull();
        assertThat(screenCount(venue)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM seats WHERE screen_id = ?",
                Integer.class, failedScreen.get())).isZero();
    }

    @Test
    void serviceBoundaryRejectsForgedActorAndWrongOwnerWithoutController() throws Exception {
        Actor owner = actor(Role.ORGANIZER);
        UUID venue = venue(owner);
        Actor other = actor(Role.ORGANIZER);
        SecurityContextHolder.getContext().setAuthentication(
                new JwtAuthenticationToken(decoder.decode(other.token()), List.of()));
        var request = new CreateScreenRequest("Spoof", 1, 1, SeatType.STANDARD);
        assertThatThrownBy(() -> screens.create(venue, request, owner.id()))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> screens.create(venue, request, other.id()))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void databaseRejectsDuplicatePhysicalPosition() throws Exception {
        Actor owner = actor(Role.ORGANIZER);
        UUID venue = venue(owner);
        UUID screen = id(create(owner, venue, "Unique positions", 1, 1));
        assertThatThrownBy(() -> jdbc.update("INSERT INTO seats(id, screen_id, row_label, "
                        + "seat_number, seat_type, created_at, updated_at, version) "
                        + "VALUES (?, ?, 'A', 1, 'STANDARD', now(), now(), 0)",
                UUID.randomUUID(), screen)).isInstanceOf(DataIntegrityViolationException.class);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM seats WHERE screen_id = ?",
                Integer.class, screen)).isEqualTo(1);
    }

    private Actor actor(Role role) throws Exception {
        String email = "screen-" + UUID.randomUUID() + "@example.com";
        String credentials = """
                {"email":"%s","password":"a-long-demo-password","fullName":"Screen Demo"}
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

    private UUID venue(Actor owner) throws Exception {
        return id(mvc.perform(post("/api/v1/venues")
                        .header("Authorization", "Bearer " + owner.token())
                        .contentType(MediaType.APPLICATION_JSON).content("""
                                {"name":"Demo venue","city":"Ankola","address":"Demo Road",
                                 "timeZone":"Asia/Kolkata"}
                                """))
                .andExpect(status().isCreated()).andReturn());
    }

    private MvcResult create(Actor actor, UUID venue, String name, int rows, int perRow)
            throws Exception {
        return mvc.perform(post(path(venue)).header("Authorization", "Bearer " + actor.token())
                .contentType(MediaType.APPLICATION_JSON).content(body(name, rows, perRow))).andReturn();
    }

    private static String body(String name, int rows, int perRow) {
        return """
                {"name":"%s","rows":%d,"seatsPerRow":%d,"seatType":"STANDARD"}
                """.formatted(name, rows, perRow);
    }

    private static String path(UUID venue) { return "/api/v1/venues/" + venue + "/screens"; }
    private static UUID id(MvcResult result) throws Exception {
        return UUID.fromString(JsonPath.read(result.getResponse().getContentAsString(), "$.id"));
    }
    private int screenCount(UUID venue) {
        return jdbc.queryForObject("SELECT count(*) FROM screens WHERE venue_id = ?",
                Integer.class, venue);
    }
    private record Actor(UUID id, String token) {}
}
