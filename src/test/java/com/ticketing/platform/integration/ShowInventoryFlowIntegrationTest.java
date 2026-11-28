package com.ticketing.platform.integration;

import com.ticketing.platform.TestcontainersConfiguration;
import org.springframework.context.annotation.Import;
import com.ticketing.platform.catalog.api.InitializeInventoryRequest;
import com.ticketing.platform.catalog.domain.ShowSeat;
import com.ticketing.platform.catalog.repository.ShowSeatRepository;
import com.ticketing.platform.catalog.service.ShowInventoryService;
import com.ticketing.platform.user.domain.Role;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.*;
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
import java.math.BigDecimal;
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
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@Import(TestcontainersConfiguration.class)
@AutoConfigureMockMvc
class ShowInventoryFlowIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired Clock clock;
    @Autowired JwtDecoder decoder;
    @Autowired ShowInventoryService inventory;
    @MockitoSpyBean ShowSeatRepository showSeats;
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
            jdbc.update("DELETE FROM show_seats WHERE show_id IN (SELECT sh.id FROM shows sh "
                    + "JOIN screens sc ON sh.screen_id = sc.id JOIN venues v ON sc.venue_id = v.id "
                    + "WHERE v.owner_id = ?)", id);
            jdbc.update("DELETE FROM show_inventories WHERE show_id IN (SELECT sh.id FROM shows sh "
                    + "JOIN screens sc ON sh.screen_id = sc.id JOIN venues v ON sc.venue_id = v.id "
                    + "WHERE v.owner_id = ?)", id);
            jdbc.update("DELETE FROM shows WHERE screen_id IN (SELECT sc.id FROM screens sc "
                    + "JOIN venues v ON sc.venue_id = v.id WHERE v.owner_id = ?)", id);
        }
        for (UUID id : accounts) {
            jdbc.update("DELETE FROM events WHERE owner_id = ?", id);
            jdbc.update("DELETE FROM seats WHERE screen_id IN (SELECT sc.id FROM screens sc "
                    + "JOIN venues v ON sc.venue_id = v.id WHERE v.owner_id = ?)", id);
            jdbc.update("DELETE FROM screens WHERE venue_id IN (SELECT id FROM venues WHERE owner_id = ?)", id);
            jdbc.update("DELETE FROM venues WHERE owner_id = ?", id);
        }
        for (UUID id : accounts) jdbc.update("DELETE FROM users WHERE id = ?", id);
    }

    @Test
    void uninitializedShowReturnsExplicitNotReadyRatherThanEmptyMap() throws Exception {
        Actor owner = actor(Role.ORGANIZER);
        Fixture f = fixture(owner, "STANDARD");
        mvc.perform(get(path(f))).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVENTORY_NOT_READY"));
        assertThat(physicalCount(f)).isEqualTo(24);
    }

    @Test
    void ownerCreatesCompleteAuditedInventoryWithPublicNumericOrdering() throws Exception {
        Actor owner = actor(Role.ORGANIZER);
        Fixture f = fixture(owner, "STANDARD");
        var result = initialize(owner, f, 25000, 50000);
        assertThat(result.getResponse().getStatus()).isEqualTo(201);
        assertThat(result.getResponse().getHeader("Location")).isEqualTo(path(f));
        mvc.perform(get(path(f))).andExpect(status().isOk())
                .andExpect(jsonPath("$.currency").value("INR"))
                .andExpect(jsonPath("$.totalSeats").value(24))
                .andExpect(jsonPath("$.availableSeats").value(24))
                .andExpect(jsonPath("$.seats[9].label").value("A10"))
                .andExpect(jsonPath("$.seats[12].label").value("B1"))
                .andExpect(jsonPath("$.seats[0].priceMinor").value(25000))
                .andExpect(jsonPath("$.seats[0].status").value("AVAILABLE"));
        assertThat(jdbc.queryForObject("SELECT bool_and(created_at IS NOT NULL "
                        + "AND updated_at IS NOT NULL) FROM show_seats WHERE show_id = ?",
                Boolean.class, f.show())).isTrue();
        assertThat(count("show_inventories", f)).isEqualTo(1);
        assertThat(count("show_seats", f)).isEqualTo(24);
        assertThat(physicalCount(f)).isEqualTo(24);
        assertThat(mvc.perform(get(path(f))).andReturn().getResponse().getHeader("Cache-Control"))
                .contains("no-store");
    }

    @Test
    void premiumPhysicalSeatsUsePremiumSnapshotPrice() throws Exception {
        Actor owner = actor(Role.ORGANIZER);
        Fixture f = fixture(owner, "PREMIUM");
        assertThat(initialize(owner, f, 25000, 50000).getResponse().getStatus()).isEqualTo(201);
        mvc.perform(get(path(f))).andExpect(status().isOk())
                .andExpect(jsonPath("$.seats[0].seatType").value("PREMIUM"))
                .andExpect(jsonPath("$.seats[0].priceMinor").value(50000));
    }

    @Test
    void retryIsReadOnlyPreservesIdsAndRejectsAnyPricingChange() throws Exception {
        Actor owner = actor(Role.ORGANIZER);
        Fixture f = fixture(owner, "STANDARD");
        var first = initialize(owner, f, 25000, 50000);
        List<String> ids = JsonPath.read(first.getResponse().getContentAsString(), "$.seats[*].id");
        jdbc.update("UPDATE show_seats SET version = version + 1 WHERE show_id = ?", f.show());
        var retry = initialize(owner, f, 25000, 50000);
        assertThat(retry.getResponse().getStatus()).isEqualTo(200);
        List<String> retriedIds = JsonPath.read(retry.getResponse().getContentAsString(), "$.seats[*].id");
        assertThat(retriedIds).containsExactlyElementsOf(ids);
        assertThat(jdbc.queryForObject("SELECT min(version) FROM show_seats WHERE show_id = ?",
                Long.class, f.show())).isEqualTo(1);
        var conflict = initialize(owner, f, 25000, 60000);
        assertThat(conflict.getResponse().getStatus()).isEqualTo(409);
        assertThat(JsonPath.<String>read(conflict.getResponse().getContentAsString(), "$.code"))
                .isEqualTo("INVENTORY_PRICING_LOCKED");
        assertThat(count("show_seats", f)).isEqualTo(24);
    }

    @Test
    void samePhysicalSeatHasDifferentInventoryIdsAndPricesForDifferentShows() throws Exception {
        Actor owner = actor(Role.ORGANIZER);
        Fixture first = fixture(owner, "STANDARD");
        Fixture second = new Fixture(first.venue(), first.screen(),
                show(owner, first.venue(), first.screen(), first.event(), start.plusHours(3)), first.event());
        var firstResult = initialize(owner, first, 25000, 50000);
        var secondResult = initialize(owner, second, 30000, 50000);
        assertThat(secondResult.getResponse().getStatus()).isEqualTo(201);
        String a = firstResult.getResponse().getContentAsString();
        String b = secondResult.getResponse().getContentAsString();
        assertThat(JsonPath.<String>read(a, "$.seats[0].physicalSeatId"))
                .isEqualTo(JsonPath.<String>read(b, "$.seats[0].physicalSeatId"));
        assertThat(JsonPath.<String>read(a, "$.seats[0].id"))
                .isNotEqualTo(JsonPath.<String>read(b, "$.seats[0].id"));
        assertThat(jdbc.queryForObject("SELECT min(price_minor) FROM show_seats WHERE show_id = ?",
                Long.class, first.show())).isEqualTo(25000);
        assertThat(jdbc.queryForObject("SELECT min(price_minor) FROM show_seats WHERE show_id = ?",
                Long.class, second.show())).isEqualTo(30000);
        assertThat(physicalCount(first)).isEqualTo(24);
    }

    @Test
    void anotherOrganizerCannotInitializeTheVenueInventory() throws Exception {
        Actor owner = actor(Role.ORGANIZER);
        Fixture f = fixture(owner, "STANDARD");
        assertThat(initialize(actor(Role.ORGANIZER), f, 25000, 50000)
                .getResponse().getStatus()).isEqualTo(403);
        assertThat(count("show_inventories", f)).isZero();
    }

    @Test
    void adminMayInitializeAnotherOwnersShowWithoutReassigningOwnership() throws Exception {
        Actor owner = actor(Role.ORGANIZER);
        Fixture f = fixture(owner, "STANDARD");
        assertThat(initialize(actor(Role.ADMIN), f, 25000, 50000)
                .getResponse().getStatus()).isEqualTo(201);
        assertThat(jdbc.queryForObject("SELECT owner_id FROM venues WHERE id = ?",
                UUID.class, f.venue())).isEqualTo(owner.id());
    }

    @Test
    void ordinaryAnonymousAndDemotedCallersCannotInitialize() throws Exception {
        Actor owner = actor(Role.ORGANIZER);
        Fixture f = fixture(owner, "STANDARD");
        assertThat(initialize(actor(Role.USER), f, 25000, 50000)
                .getResponse().getStatus()).isEqualTo(403);
        mvc.perform(put(path(f)).contentType(MediaType.APPLICATION_JSON).content(prices(25000, 50000)))
                .andExpect(status().isUnauthorized());
        jdbc.update("UPDATE users SET role = 'USER', version = version + 1, updated_at = now() "
                + "WHERE id = ?", owner.id());
        assertThat(initialize(owner, f, 25000, 50000).getResponse().getStatus()).isEqualTo(403);
    }

    @Test
    void rejectsMissingFractionalOutOfRangeOrUnsupportedPricing() throws Exception {
        Actor owner = actor(Role.ORGANIZER);
        Fixture f = fixture(owner, "STANDARD");
        for (String body : List.of("{}", prices(0, 50000), prices(50000, 25000),
                prices(25000, 10000001), prices(25000, 50000).replace("INR", "USD"),
                prices(25000, 50000).replace("25000", "25000.5"))) {
            mvc.perform(put(path(f)).header("Authorization", "Bearer " + owner.token())
                            .contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isBadRequest());
        }
        assertThat(count("show_inventories", f)).isZero();
    }

    @Test
    void requestCannotAssignInventoryStatusOrIndividualSeatIds() throws Exception {
        Actor owner = actor(Role.ORGANIZER);
        Fixture f = fixture(owner, "STANDARD");
        String body = prices(25000, 50000).stripTrailing();
        body = body.substring(0, body.length() - 1)
                + ",\"status\":\"BOOKED\",\"seatIds\":[\"" + UUID.randomUUID() + "\"]}";
        mvc.perform(put(path(f)).header("Authorization", "Bearer " + owner.token())
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.totalSeats").value(24))
                .andExpect(jsonPath("$.seats[0].status").value("AVAILABLE"));
    }

    @Test
    void rejectsUnknownOrMismatchedResourceParents() throws Exception {
        Actor owner = actor(Role.ORGANIZER);
        Fixture f = fixture(owner, "STANDARD");
        Fixture other = fixture(owner, "STANDARD");
        for (Fixture wrong : List.of(new Fixture(f.venue(), f.screen(), UUID.randomUUID(), f.event()),
                new Fixture(other.venue(), f.screen(), f.show(), f.event()),
                new Fixture(f.venue(), f.screen(), other.show(), f.event()))) {
            assertThat(initialize(owner, wrong, 25000, 50000).getResponse().getStatus()).isEqualTo(404);
            mvc.perform(get(path(wrong))).andExpect(status().isNotFound());
        }
    }

    @Test
    void newPastInventoryIsRejectedButExistingInventoryRemainsRetryable() throws Exception {
        Actor owner = actor(Role.ORGANIZER);
        Fixture first = fixture(owner, "STANDARD");
        moveToPast(first);
        var rejected = initialize(owner, first, 25000, 50000);
        assertThat(rejected.getResponse().getStatus()).isEqualTo(409);
        assertThat(JsonPath.<String>read(rejected.getResponse().getContentAsString(), "$.code"))
                .isEqualTo("SHOW_ALREADY_STARTED");
        Fixture existing = fixture(owner, "STANDARD");
        assertThat(initialize(owner, existing, 25000, 50000).getResponse().getStatus()).isEqualTo(201);
        moveToPast(existing);
        assertThat(initialize(owner, existing, 25000, 50000).getResponse().getStatus()).isEqualTo(200);
    }

    @Test
    void incompletePhysicalLayoutDoesNotCreateAHeaderOrPartialInventory() throws Exception {
        Actor owner = actor(Role.ORGANIZER);
        Fixture f = fixture(owner, "STANDARD");
        jdbc.update("DELETE FROM seats WHERE id = (SELECT id FROM seats WHERE screen_id = ? LIMIT 1)",
                f.screen());
        var result = initialize(owner, f, 25000, 50000);
        assertThat(result.getResponse().getStatus()).isEqualTo(409);
        assertThat(JsonPath.<String>read(result.getResponse().getContentAsString(), "$.code"))
                .isEqualTo("PHYSICAL_LAYOUT_INVALID");
        assertThat(count("show_inventories", f)).isZero();
        assertThat(count("show_seats", f)).isZero();
    }

    @Test
    void damagedExistingInventoryFailsClosedWithoutRegeneratingRows() throws Exception {
        Actor owner = actor(Role.ORGANIZER);
        Fixture f = fixture(owner, "STANDARD");
        initialize(owner, f, 25000, 50000);
        jdbc.update("DELETE FROM show_seats WHERE id = "
                + "(SELECT id FROM show_seats WHERE show_id = ? LIMIT 1)", f.show());
        mvc.perform(get(path(f))).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVENTORY_INCONSISTENT"));
        assertThat(initialize(owner, f, 25000, 50000).getResponse().getStatus()).isEqualTo(409);
        assertThat(count("show_seats", f)).isEqualTo(23);
    }

    @Test
    void simultaneousIdenticalRequestsCreateOnceThenReturnExistingInventory() throws Exception {
        Actor owner = actor(Role.ORGANIZER);
        Fixture f = fixture(owner, "STANDARD");
        assertThat(race(owner, f, 25000, 25000)).containsExactlyInAnyOrder(201, 200);
        assertThat(count("show_inventories", f)).isEqualTo(1);
        assertThat(count("show_seats", f)).isEqualTo(24);
    }

    @Test
    void simultaneousDifferentPricingDoesNotProduceMixedInventory() throws Exception {
        Actor owner = actor(Role.ORGANIZER);
        Fixture f = fixture(owner, "STANDARD");
        assertThat(race(owner, f, 25000, 30000)).containsExactlyInAnyOrder(201, 409);
        assertThat(count("show_seats", f)).isEqualTo(24);
        assertThat(jdbc.queryForObject("SELECT count(DISTINCT price_minor) FROM show_seats WHERE show_id = ?",
                Integer.class, f.show())).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT min(price_minor) FROM show_seats WHERE show_id = ?",
                Long.class, f.show())).isIn(25000L, 30000L);
    }

    @Test
    void partialInsertFailureRollsBackHeaderAndSeatsAndAllowsRetry() throws Exception {
        Actor owner = actor(Role.ORGANIZER);
        Fixture f = fixture(owner, "STANDARD");
        doAnswer(invocation -> {
            List<ShowSeat> pending = invocation.getArgument(0);
            ShowSeat first = pending.getFirst();
            jdbc.update("INSERT INTO show_seats(id, show_id, screen_id, seat_id, row_label, seat_number, "
                            + "seat_type, price_minor, status, created_at, updated_at, version) "
                            + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, 'AVAILABLE', now(), now(), 0)",
                    UUID.randomUUID(), first.getShowId(), first.getScreenId(), first.getSeatId(),
                    first.getRowLabel(), first.getSeatNumber(), first.getSeatType().name(), first.getPriceMinor());
            throw new DataIntegrityViolationException("Simulated inventory insert failure");
        }).when(showSeats).saveAllAndFlush(anyList());
        assertThatThrownBy(() -> initialize(owner, f, 25000, 50000))
                .hasRootCauseInstanceOf(DataIntegrityViolationException.class);
        assertThat(count("show_inventories", f)).isZero();
        assertThat(count("show_seats", f)).isZero();
        assertThat(physicalCount(f)).isEqualTo(24);
        reset(showSeats);
        assertThat(initialize(owner, f, 25000, 50000).getResponse().getStatus()).isEqualTo(201);
    }

    @Test
    void databaseRejectsDuplicateMembershipAndCrossScreenLinks() throws Exception {
        Actor owner = actor(Role.ORGANIZER);
        Fixture f = fixture(owner, "STANDARD");
        Fixture other = fixture(owner, "STANDARD");
        initialize(owner, f, 25000, 50000);
        assertThatThrownBy(() -> jdbc.update("INSERT INTO show_seats SELECT ?, show_id, screen_id, seat_id, "
                + "row_label, seat_number, seat_type, price_minor, status, created_at, updated_at, version "
                + "FROM show_seats WHERE show_id = ? LIMIT 1", UUID.randomUUID(), f.show()))
                .isInstanceOf(DataIntegrityViolationException.class);
        UUID foreignSeat = jdbc.queryForObject("SELECT id FROM seats WHERE screen_id = ? LIMIT 1",
                UUID.class, other.screen());
        assertThatThrownBy(() -> jdbc.update("INSERT INTO show_seats(id, show_id, screen_id, seat_id, row_label, "
                        + "seat_number, seat_type, price_minor, status, created_at, updated_at, version) "
                        + "VALUES (?, ?, ?, ?, 'Z', 40, 'STANDARD', 25000, 'AVAILABLE', now(), now(), 0)",
                UUID.randomUUID(), f.show(), f.screen(), foreignSeat))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("fk_show_seats_physical_screen");
        assertThatThrownBy(() -> jdbc.update("INSERT INTO show_inventories(id, show_id, screen_id, currency, "
                        + "standard_price_minor, premium_price_minor, seat_count, created_at, updated_at, version) "
                        + "VALUES (?, ?, ?, 'INR', 25000, 50000, 24, now(), now(), 0)",
                UUID.randomUUID(), other.show(), f.screen()))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("fk_inventory_show_screen");
        assertThat(count("show_seats", f)).isEqualTo(24);
    }

    @Test
    void serviceProxyRejectsForgedActorAndWrongOwner() throws Exception {
        Actor owner = actor(Role.ORGANIZER);
        Fixture f = fixture(owner, "STANDARD");
        Actor other = actor(Role.ORGANIZER);
        SecurityContextHolder.getContext().setAuthentication(
                new JwtAuthenticationToken(decoder.decode(other.token()), List.of()));
        var request = new InitializeInventoryRequest(BigDecimal.valueOf(25000),
                BigDecimal.valueOf(50000), "INR");
        assertThatThrownBy(() -> inventory.initialize(f.venue(), f.screen(), f.show(), request, owner.id()))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> inventory.initialize(f.venue(), f.screen(), f.show(), request, other.id()))
                .isInstanceOf(AccessDeniedException.class);
    }

    private List<Integer> race(Actor owner, Fixture f, int firstPrice, int secondPrice) throws Exception {
        var executor = Executors.newFixedThreadPool(2);
        var gate = new CountDownLatch(1);
        try {
            var a = executor.submit(() -> {
                gate.await();
                return initialize(owner, f, firstPrice, 50000).getResponse().getStatus();
            });
            var b = executor.submit(() -> {
                gate.await();
                return initialize(owner, f, secondPrice, 50000).getResponse().getStatus();
            });
            gate.countDown();
            return List.of(a.get(30, TimeUnit.SECONDS), b.get(30, TimeUnit.SECONDS));
        } finally {
            executor.shutdownNow();
        }
    }

    private Actor actor(Role role) throws Exception {
        String credentials = """
                {"email":"inventory-%s@example.com","password":"a-long-demo-password","fullName":"Demo"}
                """.formatted(UUID.randomUUID());
        UUID id = id(mvc.perform(post("/api/v1/auth/register").contentType(MediaType.APPLICATION_JSON)
                .content(credentials)).andExpect(status().isCreated()).andReturn());
        accounts.add(id);
        if (role != Role.USER) jdbc.update("UPDATE users SET role = ?, updated_at = now(), version = version + 1 "
                + "WHERE id = ?", role.name(), id);
        String login = mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content(credentials)).andExpect(status().isOk()).andReturn()
                .getResponse().getContentAsString();
        return new Actor(id, JsonPath.read(login, "$.accessToken"));
    }

    private Fixture fixture(Actor owner, String type) throws Exception {
        UUID venue = id(mvc.perform(post("/api/v1/venues").header("Authorization", "Bearer " + owner.token())
                .contentType(MediaType.APPLICATION_JSON).content("""
                                {"name":"Demo","city":"Ankola","address":"Demo Road","timeZone":"Asia/Kolkata"}
                                """)).andExpect(status().isCreated()).andReturn());
        UUID screen = id(mvc.perform(post("/api/v1/venues/" + venue + "/screens")
                .header("Authorization", "Bearer " + owner.token()).contentType(MediaType.APPLICATION_JSON)
                .content("""
                                {"name":"Screen 1","rows":2,"seatsPerRow":12,"seatType":"%s"}
                                """.formatted(type))).andExpect(status().isCreated()).andReturn());
        UUID event = id(mvc.perform(post("/api/v1/events").header("Authorization", "Bearer " + owner.token())
                .contentType(MediaType.APPLICATION_JSON).content("""
                                {"title":"Demo","eventType":"MOVIE","language":"English","durationMinutes":120}
                                """)).andExpect(status().isCreated()).andReturn());
        return new Fixture(venue, screen, show(owner, venue, screen, event, start), event);
    }

    private UUID show(Actor owner, UUID venue, UUID screen, UUID event, OffsetDateTime begins) throws Exception {
        return id(mvc.perform(post("/api/v1/venues/" + venue + "/screens/" + screen + "/shows")
                .header("Authorization", "Bearer " + owner.token()).contentType(MediaType.APPLICATION_JSON)
                .content("""
                                {"eventId":"%s","startsAt":"%s","turnaroundMinutes":15}
                                """.formatted(event, begins))).andExpect(status().isCreated()).andReturn());
    }

    private MvcResult initialize(Actor actor, Fixture f, int standard, int premium) throws Exception {
        return mvc.perform(put(path(f)).header("Authorization", "Bearer " + actor.token())
                .contentType(MediaType.APPLICATION_JSON).content(prices(standard, premium))).andReturn();
    }
    private static String prices(int standard, int premium) {
        return """
                {"standardPriceMinor":%d,"premiumPriceMinor":%d,"currency":"INR"}
                """.formatted(standard, premium);
    }
    private static String path(Fixture f) {
        return "/api/v1/venues/" + f.venue() + "/screens/" + f.screen() + "/shows/" + f.show() + "/seats";
    }
    private int count(String table, Fixture f) {
        // Table names are fixed test-code literals, not request input.
        return jdbc.queryForObject("SELECT count(*) FROM " + table + " WHERE show_id = ?", Integer.class, f.show());
    }
    private int physicalCount(Fixture f) {
        return jdbc.queryForObject("SELECT count(*) FROM seats WHERE screen_id = ?", Integer.class, f.screen());
    }
    private void moveToPast(Fixture f) {
        var past = clock.instant().minus(3, ChronoUnit.HOURS).truncatedTo(ChronoUnit.SECONDS);
        jdbc.update("UPDATE shows SET starts_at = ?, ends_at = ?, blocked_until = ?, "
                        + "updated_at = now(), version = version + 1 WHERE id = ?",
                Timestamp.from(past), Timestamp.from(past.plusSeconds(7200)),
                Timestamp.from(past.plusSeconds(8100)), f.show());
    }
    private static UUID id(MvcResult result) throws Exception {
        return UUID.fromString(JsonPath.read(result.getResponse().getContentAsString(), "$.id"));
    }
    private record Actor(UUID id, String token) {}
    private record Fixture(UUID venue, UUID screen, UUID show, UUID event) {}
}
