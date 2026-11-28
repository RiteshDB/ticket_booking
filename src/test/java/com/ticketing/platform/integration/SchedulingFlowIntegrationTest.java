package com.ticketing.platform.integration;

import com.ticketing.platform.TestcontainersConfiguration;
import org.springframework.context.annotation.Import;
import com.ticketing.platform.catalog.api.CreateEventRequest;
import com.ticketing.platform.catalog.api.CreateShowRequest;
import com.ticketing.platform.catalog.domain.EventType;
import com.ticketing.platform.catalog.service.EventService;
import com.ticketing.platform.catalog.service.ShowService;
import com.ticketing.platform.user.domain.Role;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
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
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@Import(TestcontainersConfiguration.class)
@AutoConfigureMockMvc
class SchedulingFlowIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired Clock clock;
    @Autowired JwtDecoder decoder;
    @Autowired EventService events;
    @Autowired ShowService shows;
    private final List<UUID> accounts = new ArrayList<>();
    private OffsetDateTime start;

    @BeforeEach
    void chooseFutureStart() {
        start = clock.instant().plus(2, ChronoUnit.DAYS).truncatedTo(ChronoUnit.SECONDS)
                .atOffset(ZoneOffset.UTC);
    }

    @AfterEach
    void cleanUp() {
        SecurityContextHolder.clearContext();
        for (UUID id : accounts) {
            jdbc.update("DELETE FROM shows WHERE event_id IN (SELECT id FROM events WHERE owner_id = ?) "
                    + "OR screen_id IN (SELECT s.id FROM screens s JOIN venues v ON s.venue_id = v.id "
                    + "WHERE v.owner_id = ?)", id, id);
        }
        for (UUID id : accounts) {
            jdbc.update("DELETE FROM events WHERE owner_id = ?", id);
            jdbc.update("DELETE FROM seats WHERE screen_id IN (SELECT s.id FROM screens s "
                    + "JOIN venues v ON s.venue_id = v.id WHERE v.owner_id = ?)", id);
            jdbc.update("DELETE FROM screens WHERE venue_id IN "
                    + "(SELECT id FROM venues WHERE owner_id = ?)", id);
            jdbc.update("DELETE FROM venues WHERE owner_id = ?", id);
        }
        for (UUID id : accounts) jdbc.update("DELETE FROM users WHERE id = ?", id);
    }

    @Test
    void organizerCreatesOwnedEventWithPublicDetailAndPagedListing() throws Exception {
        Actor owner = actor(Role.ORGANIZER);
        var result = eventRequest(owner, """
                {"title":" Demo ","eventType":"MOVIE","language":" English ",
                 "durationMinutes":120,"ownerId":"%s"}
                """.formatted(UUID.randomUUID()));
        assertThat(result.getResponse().getStatus()).isEqualTo(201);
        UUID event = id(result);
        assertThat(jdbc.queryForObject("SELECT owner_id FROM events WHERE id = ?",
                UUID.class, event)).isEqualTo(owner.id());
        mvc.perform(get(result.getResponse().getHeader("Location")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.title").value("Demo"))
                .andExpect(jsonPath("$.description").value(""))
                .andExpect(jsonPath("$.createdAt").isNotEmpty())
                .andExpect(jsonPath("$.ownerId").doesNotExist());
        event(owner, "Alpha", 120);
        event(owner, "Beta", 120);
        mvc.perform(get("/api/v1/events").param("size", "1").param("page", "1"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(3))
                .andExpect(jsonPath("$.content[0].title").value("Beta"));
    }

    @Test
    void eventWritesRequireOrganizerOrAdminAndEventReadsHandleBounds() throws Exception {
        assertThat(eventRequest(actor(Role.USER), eventBody("Denied", 120))
                .getResponse().getStatus()).isEqualTo(403);
        mvc.perform(post("/api/v1/events").contentType(MediaType.APPLICATION_JSON)
                .content(eventBody("Anonymous", 120))).andExpect(status().isUnauthorized());
        event(actor(Role.ADMIN), "Admin event", 120);
        mvc.perform(get("/api/v1/events/" + UUID.randomUUID())).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/events").param("size", "101")).andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/events").param("page", "-1")).andExpect(status().isBadRequest());
    }

    @Test
    void invalidEventMetadataReturns400WithoutInserting() throws Exception {
        Actor owner = actor(Role.ORGANIZER);
        for (String body : List.of(eventBody(" ", 120), eventBody("Demo", 601),
                eventBody("Demo", 120).replace("MOVIE", "UNKNOWN"),
                "{\"title\":\"Missing fields\"}")) {
            assertThat(eventRequest(owner, body).getResponse().getStatus()).isEqualTo(400);
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM events WHERE owner_id = ?",
                Integer.class, owner.id())).isZero();
    }

    @Test
    void schedulingDerivesUtcEndAndBufferAndReturnsPublicLocation() throws Exception {
        Actor owner = actor(Role.ORGANIZER);
        Room room = room(owner);
        UUID event = event(owner, "Demo", 120);
        var result = schedule(owner, room, event,
                start.withOffsetSameInstant(ZoneOffset.ofHoursMinutes(5, 30)), 15);
        assertThat(result.getResponse().getStatus()).isEqualTo(201);
        mvc.perform(get(result.getResponse().getHeader("Location")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.startsAt").value(start.toInstant().toString()))
                .andExpect(jsonPath("$.endsAt").value(start.plusHours(2).toInstant().toString()))
                .andExpect(jsonPath("$.blockedUntil").value(start.plusMinutes(135).toInstant().toString()))
                .andExpect(jsonPath("$.venueTimeZone").value("Asia/Kolkata"))
                .andExpect(jsonPath("$.createdAt").isNotEmpty());
    }

    @Test
    void organizerCannotUseAnotherOwnersVenue() throws Exception {
        Actor owner = actor(Role.ORGANIZER);
        Room room = room(owner);
        Actor other = actor(Role.ORGANIZER);
        assertThat(schedule(other, room, event(other, "Other event", 120), start, 15)
                .getResponse().getStatus()).isEqualTo(403);
        assertThat(showCount(room)).isZero();
    }

    @Test
    void venueOwnerCannotScheduleAnotherOwnersEvent() throws Exception {
        Actor owner = actor(Role.ORGANIZER);
        Room room = room(owner);
        UUID event = event(actor(Role.ORGANIZER), "Another event", 120);
        assertThat(schedule(owner, room, event, start, 15).getResponse().getStatus()).isEqualTo(403);
        assertThat(showCount(room)).isZero();
    }

    @Test
    void administratorCanScheduleAcrossOwnersWithoutReassigningVenue() throws Exception {
        Actor owner = actor(Role.ORGANIZER);
        Room room = room(owner);
        UUID event = event(actor(Role.ORGANIZER), "Other event", 120);
        assertThat(schedule(actor(Role.ADMIN), room, event, start, 15)
                .getResponse().getStatus()).isEqualTo(201);
        assertThat(jdbc.queryForObject("SELECT owner_id FROM venues WHERE id = ?",
                UUID.class, room.venueId())).isEqualTo(owner.id());
    }

    @Test
    void ordinaryAnonymousAndDemotedCallersCannotSchedule() throws Exception {
        Actor owner = actor(Role.ORGANIZER);
        Room room = room(owner);
        UUID event = event(owner, "Demo", 120);
        assertThat(schedule(actor(Role.USER), room, event, start, 15)
                .getResponse().getStatus()).isEqualTo(403);
        mvc.perform(post(path(room)).contentType(MediaType.APPLICATION_JSON)
                .content(showBody(event, start, 15))).andExpect(status().isUnauthorized());
        jdbc.update("UPDATE users SET role = 'USER', version = version + 1, updated_at = now() "
                + "WHERE id = ?", owner.id());
        assertThat(schedule(owner, room, event, start, 15).getResponse().getStatus()).isEqualTo(403);
    }

    @Test
    void invalidShowInputsReturn400WithoutInserting() throws Exception {
        Actor owner = actor(Role.ORGANIZER);
        Room room = room(owner);
        UUID event = event(owner, "Demo", 120);
        for (String body : List.of(showBody(event, start.minusDays(3), 15),
                showBody(event, start.plusDays(366), 15), showBody(event, start.withNano(1), 15),
                showBody(event, start, 121), "{\"eventId\":\"" + event + "\"}",
                showBody(event, start, 15).replace(start.toString(), start.toLocalDateTime().toString()))) {
            mvc.perform(post(path(room)).header("Authorization", "Bearer " + owner.token())
                            .contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isBadRequest());
        }
        assertThat(showCount(room)).isZero();
    }

    @Test
    void bufferAndContainmentOverlapsConflictButBoundaryIsAllowed() throws Exception {
        Actor owner = actor(Role.ORGANIZER);
        Room room = room(owner);
        UUID event = event(owner, "Demo", 120);
        assertThat(schedule(owner, room, event, start, 15).getResponse().getStatus()).isEqualTo(201);
        for (OffsetDateTime conflict : List.of(start.plusMinutes(30), start.minusMinutes(30),
                start.plusMinutes(120))) {
            assertThat(schedule(owner, room, event, conflict, 15).getResponse().getStatus()).isEqualTo(409);
        }
        assertThat(schedule(owner, room, event, start.plusMinutes(135), 15)
                .getResponse().getStatus()).isEqualTo(201);
        assertThat(showCount(room)).isEqualTo(2);
    }

    @Test
    void zeroTurnaroundAllowsBackToBackShowsOnBothBoundaries() throws Exception {
        Actor owner = actor(Role.ORGANIZER);
        Room room = room(owner);
        UUID event = event(owner, "Demo", 120);
        for (OffsetDateTime begins : List.of(start, start.plusHours(2), start.minusHours(2))) {
            assertThat(schedule(owner, room, event, begins, 0).getResponse().getStatus()).isEqualTo(201);
        }
    }

    @Test
    void differentScreensMayShowTheSameEventSimultaneously() throws Exception {
        Actor owner = actor(Role.ORGANIZER);
        Room first = room(owner);
        Room second = new Room(first.venueId(), screen(owner, first.venueId()));
        UUID event = event(owner, "Demo", 120);
        assertThat(schedule(owner, first, event, start, 15).getResponse().getStatus()).isEqualTo(201);
        assertThat(schedule(owner, second, event, start, 15).getResponse().getStatus()).isEqualTo(201);
    }

    @Test
    void equivalentOffsetsStillConflict() throws Exception {
        Actor owner = actor(Role.ORGANIZER);
        Room room = room(owner);
        UUID event = event(owner, "Demo", 120);
        assertThat(schedule(owner, room, event, start, 0).getResponse().getStatus()).isEqualTo(201);
        assertThat(schedule(owner, room, event,
                start.withOffsetSameInstant(ZoneOffset.ofHoursMinutes(5, 30)), 0)
                .getResponse().getStatus()).isEqualTo(409);
    }

    @Test
    void concurrentOverlappingRequestsProduceOne201AndOne409() throws Exception {
        Actor owner = actor(Role.ORGANIZER);
        Room room = room(owner);
        UUID event = event(owner, "Demo", 120);
        var executor = Executors.newFixedThreadPool(2);
        var startGate = new CountDownLatch(1);
        try {
            var first = executor.submit(() -> {
                startGate.await();
                return schedule(owner, room, event, start, 15).getResponse().getStatus();
            });
            var second = executor.submit(() -> {
                startGate.await();
                return schedule(owner, room, event, start.plusMinutes(30), 15).getResponse().getStatus();
            });
            startGate.countDown();
            assertThat(List.of(first.get(30, TimeUnit.SECONDS), second.get(30, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(201, 409);
            assertThat(showCount(room)).isEqualTo(1);
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void databaseRejectsOverlapEvenWhenServiceIsBypassed() throws Exception {
        Actor owner = actor(Role.ORGANIZER);
        Room room = room(owner);
        UUID event = event(owner, "Demo", 120);
        assertThat(schedule(owner, room, event, start, 15).getResponse().getStatus()).isEqualTo(201);
        assertThatThrownBy(() -> jdbc.update("INSERT INTO shows(id, event_id, screen_id, starts_at, "
                        + "ends_at, blocked_until, turnaround_minutes, created_at, updated_at, version) "
                        + "VALUES (?, ?, ?, ?, ?, ?, 0, now(), now(), 0)",
                UUID.randomUUID(), event, room.screenId(), Timestamp.from(start.toInstant()),
                Timestamp.from(start.plusHours(2).toInstant()), Timestamp.from(start.plusHours(2).toInstant())))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ex_shows_no_overlap");
        assertThat(showCount(room)).isEqualTo(1);
    }

    @Test
    void publicListingIsScreenScopedPagedAndHalfOpenByStartTime() throws Exception {
        Actor owner = actor(Role.ORGANIZER);
        Room room = room(owner);
        UUID event = event(owner, "Demo", 60);
        for (int hours : List.of(0, 2, 4)) {
            assertThat(schedule(owner, room, event, start.plusHours(hours), 0)
                    .getResponse().getStatus()).isEqualTo(201);
        }
        schedule(owner, room(owner), event, start.plusHours(1), 0);
        mvc.perform(get(path(room)).param("from", start.toString())
                        .param("to", start.plusHours(4).toString()).param("size", "1").param("page", "1"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(2))
                .andExpect(jsonPath("$.content[0].startsAt").value(start.plusHours(2).toInstant().toString()));
    }

    @Test
    void invalidListingWindowsAndWrongResourceParentsAreRejected() throws Exception {
        Actor owner = actor(Role.ORGANIZER);
        Room first = room(owner);
        Room second = room(owner);
        UUID event = event(owner, "Demo", 120);
        UUID show = id(schedule(owner, first, event, start, 15));
        mvc.perform(get(path(second) + "/" + show)).andExpect(status().isNotFound());
        Room mismatched = new Room(second.venueId(), first.screenId());
        assertThat(schedule(owner, mismatched, event, start.plusDays(1), 0)
                .getResponse().getStatus()).isEqualTo(404);
        assertThat(schedule(owner, first, UUID.randomUUID(), start, 0)
                .getResponse().getStatus()).isEqualTo(404);
        mvc.perform(get(path(first))).andExpect(status().isBadRequest());
        for (String end : List.of(start.toString(), start.minusDays(1).toString(),
                start.plusDays(32).toString())) {
            mvc.perform(get(path(first)).param("from", start.toString()).param("to", end))
                    .andExpect(status().isBadRequest());
        }
        mvc.perform(get(path(first)).param("from", start.toString())
                        .param("to", start.plusDays(1).toString()).param("size", "101"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void serviceBoundaryRejectsForgedActorAndWrongVenueOwner() throws Exception {
        Actor owner = actor(Role.ORGANIZER);
        Room room = room(owner);
        UUID event = event(owner, "Demo", 120);
        Actor other = actor(Role.ORGANIZER);
        SecurityContextHolder.getContext().setAuthentication(
                new JwtAuthenticationToken(decoder.decode(other.token()), List.of()));
        var eventRequest = new CreateEventRequest("Spoof", EventType.MOVIE, "", "English", 120);
        assertThatThrownBy(() -> events.create(eventRequest, owner.id()))
                .isInstanceOf(AccessDeniedException.class);
        var showRequest = new CreateShowRequest(event, start, 15);
        assertThatThrownBy(() -> shows.create(room.venueId(), room.screenId(), showRequest, owner.id()))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> shows.create(room.venueId(), room.screenId(), showRequest, other.id()))
                .isInstanceOf(AccessDeniedException.class);
    }

    private Actor actor(Role role) throws Exception {
        String credentials = """
                {"email":"schedule-%s@example.com","password":"a-long-demo-password","fullName":"Demo"}
                """.formatted(UUID.randomUUID());
        UUID id = id(mvc.perform(post("/api/v1/auth/register").contentType(MediaType.APPLICATION_JSON)
                .content(credentials)).andExpect(status().isCreated()).andReturn());
        accounts.add(id);
        if (role != Role.USER) jdbc.update("UPDATE users SET role = ?, updated_at = now(), "
                + "version = version + 1 WHERE id = ?", role.name(), id);
        String login = mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content(credentials)).andExpect(status().isOk()).andReturn()
                .getResponse().getContentAsString();
        return new Actor(id, JsonPath.read(login, "$.accessToken"));
    }

    private Room room(Actor owner) throws Exception {
        UUID venue = id(mvc.perform(post("/api/v1/venues")
                .header("Authorization", "Bearer " + owner.token()).contentType(MediaType.APPLICATION_JSON)
                .content("""
                                {"name":"Demo","city":"Ankola","address":"Demo Road","timeZone":"Asia/Kolkata"}
                                """)).andExpect(status().isCreated()).andReturn());
        return new Room(venue, screen(owner, venue));
    }

    private UUID screen(Actor owner, UUID venue) throws Exception {
        return id(mvc.perform(post("/api/v1/venues/" + venue + "/screens")
                .header("Authorization", "Bearer " + owner.token()).contentType(MediaType.APPLICATION_JSON)
                .content("""
                                {"name":"Screen-%s","rows":1,"seatsPerRow":2,"seatType":"STANDARD"}
                                """.formatted(UUID.randomUUID()))).andExpect(status().isCreated()).andReturn());
    }

    private UUID event(Actor owner, String title, int duration) throws Exception {
        var result = eventRequest(owner, eventBody(title, duration));
        assertThat(result.getResponse().getStatus()).isEqualTo(201);
        return id(result);
    }

    private MvcResult eventRequest(Actor actor, String body) throws Exception {
        return mvc.perform(post("/api/v1/events").header("Authorization", "Bearer " + actor.token())
                .contentType(MediaType.APPLICATION_JSON).content(body)).andReturn();
    }

    private MvcResult schedule(Actor actor, Room room, UUID event,
                               OffsetDateTime begins, int turnaround) throws Exception {
        return mvc.perform(post(path(room)).header("Authorization", "Bearer " + actor.token())
                .contentType(MediaType.APPLICATION_JSON).content(showBody(event, begins, turnaround))).andReturn();
    }

    private static String eventBody(String title, int duration) {
        return """
                {"title":"%s","eventType":"MOVIE","language":"English","durationMinutes":%d}
                """.formatted(title, duration);
    }
    private static String showBody(UUID event, OffsetDateTime begins, int turnaround) {
        return """
                {"eventId":"%s","startsAt":"%s","turnaroundMinutes":%d}
                """.formatted(event, begins, turnaround);
    }
    private static UUID id(MvcResult result) throws Exception {
        return UUID.fromString(JsonPath.read(result.getResponse().getContentAsString(), "$.id"));
    }
    private static String path(Room room) {
        return "/api/v1/venues/" + room.venueId() + "/screens/" + room.screenId() + "/shows";
    }
    private int showCount(Room room) {
        return jdbc.queryForObject("SELECT count(*) FROM shows WHERE screen_id = ?",
                Integer.class, room.screenId());
    }
    private record Actor(UUID id, String token) {}
    private record Room(UUID venueId, UUID screenId) {}
}
