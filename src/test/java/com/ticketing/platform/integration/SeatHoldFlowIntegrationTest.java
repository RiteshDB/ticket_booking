package com.ticketing.platform.integration;

import com.ticketing.platform.TestcontainersConfiguration;
import com.ticketing.platform.booking.api.CreateHoldRequest;
import com.ticketing.platform.booking.service.SeatHoldService;
import com.ticketing.platform.catalog.repository.ShowSeatRepository;
import com.ticketing.platform.common.time.DatabaseTime;
import com.ticketing.platform.user.domain.Role;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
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
import java.sql.Timestamp;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = "booking.holds.sweeper-enabled=false")
@Import(TestcontainersConfiguration.class)
@AutoConfigureMockMvc
class SeatHoldFlowIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired JwtDecoder decoder;
    @Autowired SeatHoldService holds;
    @jakarta.persistence.PersistenceContext jakarta.persistence.EntityManager entityManager;
    @MockitoSpyBean DatabaseTime time;
    @MockitoSpyBean ShowSeatRepository showSeats;
    private final List<UUID> accounts = new ArrayList<>();
    private final AtomicReference<Instant> current = new AtomicReference<>();

    @BeforeEach
    void freezeBusinessTime() {
        current.set(Instant.now().truncatedTo(ChronoUnit.MICROS));
        doAnswer(invocation -> current.get()).when(time).now();
    }

    @AfterEach
    void cleanUp() {
        SecurityContextHolder.clearContext();
        for (UUID id : accounts) {
            jdbc.update("UPDATE show_seats SET status = 'AVAILABLE', hold_id = NULL, hold_expires_at = NULL "
                    + "WHERE hold_id IN (SELECT id FROM seat_holds WHERE customer_id = ?)", id);
            jdbc.update("DELETE FROM seat_hold_items WHERE hold_id IN "
                    + "(SELECT id FROM seat_holds WHERE customer_id = ?)", id);
            jdbc.update("DELETE FROM seat_holds WHERE customer_id = ?", id);
        }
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
    void customerHoldsWholeSelectionUsingServerPricesAndPublicMapHidesOwnership() throws Exception {
        var f = fixture();
        var customer = actor(Role.USER);
        var r = create(customer, f, UUID.randomUUID(), f.seats().subList(0, 2));
        assertThat(r.getResponse().getStatus()).isEqualTo(201);
        assertThat(r.getResponse().getHeader("Location")).isEqualTo(holdPath(id(r)));
        assertThat((Integer) value(r, "$.seatCount")).isEqualTo(2);
        assertThat((Integer) value(r, "$.totalMinor")).isEqualTo(50000);
        assertThat((String) value(r, "$.status")).isEqualTo("ACTIVE");
        assertThat(Instant.parse(value(r, "$.expiresAt"))).isEqualTo(current.get().plusSeconds(300));
        var map = mvc.perform(get(f.map())).andExpect(status().isOk())
                .andExpect(jsonPath("$.availableSeats").value(4))
                .andExpect(jsonPath("$.seats[0].status").value("HELD")).andReturn();
        assertThat(map.getResponse().getContentAsString()).doesNotContain(
                "customerId", "holdId", customer.id().toString(), id(r).toString());
        assertThat(count("seat_hold_items", f)).isEqualTo(2);
    }

    @Test
    void retryIsOrderIndependentAndDoesNotExtendExpiryOrIncrementVersions() throws Exception {
        var f = fixture(); var c = actor(Role.USER); var key = UUID.randomUUID();
        var ids = f.seats().subList(0, 2);
        var first = create(c, f, key, ids); UUID hold = id(first);
        long before = version(hold);
        current.set(current.get().plusSeconds(20));
        var retry = create(c, f, key, List.of(ids.get(1), ids.get(0)));
        assertThat(retry.getResponse().getStatus()).isEqualTo(200);
        assertThat(id(retry)).isEqualTo(hold);
        assertThat((String) value(retry, "$.expiresAt")).isEqualTo(value(first, "$.expiresAt"));
        assertThat(version(hold)).isEqualTo(before);
        assertThat(count("seat_holds", f)).isEqualTo(1);
    }

    @Test
    void changedSelectionWithSameKeyIsConflict() throws Exception {
        var f = fixture(); var c = actor(Role.USER); var key = UUID.randomUUID();
        create(c, f, key, List.of(f.seats().get(0)));
        var result = create(c, f, key, List.of(f.seats().get(1)));
        conflict(result, "HOLD_REQUEST_REUSED");
        assertThat(count("seat_holds", f)).isEqualTo(1);
    }

    @Test
    void creatorMustCurrentlyHaveUserRoleAndCannotChooseIdentityPriceOrExpiry() throws Exception {
        var f = fixture(); var c = actor(Role.USER);
        for (Role role : List.of(Role.ORGANIZER, Role.ADMIN)) {
            assertThat(create(actor(role), f, UUID.randomUUID(), List.of(f.seats().get(0)))
                    .getResponse().getStatus()).isEqualTo(403);
        }
        mvc.perform(post(createPath(f)).contentType(MediaType.APPLICATION_JSON)
                        .content(body(UUID.randomUUID(), List.of(f.seats().get(0)))))
                .andExpect(status().isUnauthorized());
        var result = mvc.perform(post(createPath(f)).header("Authorization", bearer(c))
                        .contentType(MediaType.APPLICATION_JSON).content("""
                    {"requestId":"%s","showSeatIds":["%s"],"customerId":"%s",
                     "priceMinor":1,"status":"BOOKED","expiresAt":"2099-01-01T00:00:00Z"}
                    """.formatted(UUID.randomUUID(), f.seats().get(0), UUID.randomUUID())))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.totalMinor").value(25000))
                .andExpect(jsonPath("$.status").value("ACTIVE")).andReturn();
        assertThat(Instant.parse(value(result, "$.expiresAt"))).isEqualTo(current.get().plusSeconds(300));
        jdbc.update("UPDATE users SET role = 'ORGANIZER', version = version + 1 WHERE id = ?", c.id());
        assertThat(create(c, f, UUID.randomUUID(), List.of(f.seats().get(1)))
                .getResponse().getStatus()).isEqualTo(403);
        // A role change must not strand a customer's existing hold.
        mvc.perform(delete(holdPath(id(result))).header("Authorization", bearer(c)))
                .andExpect(status().isNoContent());
    }

    @Test
    void anotherCustomerCannotReadOrReleaseAndAnonymousGets401() throws Exception {
        var f = fixture(); var c = actor(Role.USER); var stranger = actor(Role.USER);
        UUID hold = id(create(c, f, UUID.randomUUID(), List.of(f.seats().get(0))));
        mvc.perform(get(holdPath(hold)).header("Authorization", bearer(stranger)))
                .andExpect(status().isNotFound());
        mvc.perform(delete(holdPath(hold)).header("Authorization", bearer(stranger)))
                .andExpect(status().isNotFound());
        mvc.perform(get(holdPath(hold))).andExpect(status().isUnauthorized());
        mvc.perform(delete(holdPath(hold))).andExpect(status().isUnauthorized());
        assertThat(rawStatus(hold)).isEqualTo("ACTIVE");
    }

    @Test
    void releaseIsIdempotentRetainsHistoryAndCannotFreeANewerHold() throws Exception {
        var f = fixture(); var c = actor(Role.USER); var ids = List.of(f.seats().get(0));
        var originalKey = UUID.randomUUID();
        UUID first = id(create(c, f, originalKey, ids));
        for (int i = 0; i < 2; i++) mvc.perform(delete(holdPath(first))
                .header("Authorization", bearer(c))).andExpect(status().isNoContent());
        assertThat(rawStatus(first)).isEqualTo("RELEASED");
        UUID next = id(create(c, f, UUID.randomUUID(), ids));
        mvc.perform(delete(holdPath(first)).header("Authorization", bearer(c)))
                .andExpect(status().isNoContent());
        assertThat(claim(ids.getFirst())).isEqualTo(next);
        assertThat(count("seat_hold_items", f)).isEqualTo(2);
        var retry = create(c, f, originalKey, ids);
        assertThat(retry.getResponse().getStatus()).isEqualTo(200);
        assertThat((String) value(retry, "$.status")).isEqualTo("RELEASED");
    }

    @Test
    void exactExpiryIsEffectiveWithoutTheSweeperOrAnyWrite() throws Exception {
        var f = fixture(); var c = actor(Role.USER);
        UUID hold = id(create(c, f, UUID.randomUUID(), List.of(f.seats().get(0))));
        Instant expiry = deadline(hold);
        current.set(expiry.minus(1, ChronoUnit.MICROS));
        mvc.perform(get(f.map())).andExpect(jsonPath("$.availableSeats").value(5));
        current.set(expiry);
        mvc.perform(get(holdPath(hold)).header("Authorization", bearer(c)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("EXPIRED"));
        mvc.perform(get(f.map())).andExpect(jsonPath("$.availableSeats").value(6))
                .andExpect(jsonPath("$.seats[0].status").value("AVAILABLE"));
        assertThat(rawStatus(hold)).isEqualTo("ACTIVE");
        assertThat(claim(f.seats().get(0))).isEqualTo(hold);
    }

    @Test
    void newCustomerReclaimsExpiredSeatsAndOldRetryOrReleaseCannotResurrectThem() throws Exception {
        var f = fixture(); var a = actor(Role.USER); var b = actor(Role.USER);
        var key = UUID.randomUUID(); var seats = List.of(f.seats().get(0));
        UUID old = id(create(a, f, key, seats));
        current.set(deadline(old));
        UUID next = id(create(b, f, UUID.randomUUID(), seats));
        assertThat(rawStatus(old)).isEqualTo("EXPIRED");
        var retry = create(a, f, key, seats);
        assertThat(retry.getResponse().getStatus()).isEqualTo(200);
        assertThat(id(retry)).isEqualTo(old);
        assertThat((String) value(retry, "$.status")).isEqualTo("EXPIRED");
        mvc.perform(delete(holdPath(old)).header("Authorization", bearer(a)))
                .andExpect(status().isNoContent());
        assertThat(claim(seats.getFirst())).isEqualTo(next);
    }

    @Test
    void holdDeadlineNeverPassesShowStartAndNewHoldAtStartIsRejected() throws Exception {
        var f = fixture(); var c = actor(Role.USER);
        var start = jdbc.queryForObject("SELECT starts_at FROM shows WHERE id = ?", Timestamp.class, f.show())
                .toInstant();
        current.set(start.minusSeconds(30));
        UUID hold = id(create(c, f, UUID.randomUUID(), List.of(f.seats().get(0))));
        assertThat(deadline(hold)).isEqualTo(start);
        current.set(start);
        conflict(create(c, f, UUID.randomUUID(), List.of(f.seats().get(1))), "SHOW_ALREADY_STARTED");
    }

    @Test
    void missingInventoryReturnsNotReadyWithoutInventingRows() throws Exception {
        var f = fixture(); var c = actor(Role.USER);
        jdbc.update("DELETE FROM show_seats WHERE show_id = ?", f.show());
        jdbc.update("DELETE FROM show_inventories WHERE show_id = ?", f.show());
        conflict(create(c, f, UUID.randomUUID(), List.of(UUID.randomUUID())), "INVENTORY_NOT_READY");
        assertThat(count("seat_holds", f)).isZero();
    }

    @Test
    void rejectsBadAndForeignSelectionsAtomically() throws Exception {
        var f = fixture(); var foreign = fixture(); var c = actor(Role.USER);
        UUID seat = f.seats().getFirst();
        for (var selection : List.of(List.<UUID>of(), List.of(seat, seat), Collections.nCopies(11, seat))) {
            assertThat(create(c, f, UUID.randomUUID(), selection).getResponse().getStatus()).isEqualTo(400);
        }
        mvc.perform(post(createPath(f)).header("Authorization", bearer(c))
                .contentType(MediaType.APPLICATION_JSON).content("""
                        {"requestId":"%s","showSeatIds":[null]}
                        """.formatted(UUID.randomUUID()))).andExpect(status().isBadRequest());
        assertThat(create(c, f, UUID.randomUUID(), List.of(seat, foreign.seats().getFirst()))
                .getResponse().getStatus()).isEqualTo(404);
        assertThat(count("seat_holds", f)).isZero();
    }

    @Test
    void blockedSeatRejectsWholeRequestWithoutClaimingTheFreeSeat() throws Exception {
        var f = fixture(); var a = actor(Role.USER); var b = actor(Role.USER);
        create(a, f, UUID.randomUUID(), List.of(f.seats().get(0)));
        conflict(create(b, f, UUID.randomUUID(), f.seats().subList(0, 2)), "SEATS_UNAVAILABLE");
        assertThat(claim(f.seats().get(1))).isNull();
        assertThat(count("seat_holds", f)).isEqualTo(1);
    }

    @Test
    void competingCustomersCannotBothHoldTheSameSeats() throws Exception {
        var f = fixture(); var a = actor(Role.USER); var b = actor(Role.USER);
        var seats = f.seats().subList(0, 2);
        assertThat(race(() -> create(a, f, UUID.randomUUID(), seats),
                () -> create(b, f, UUID.randomUUID(), List.of(seats.get(1), seats.get(0)))))
                .containsExactlyInAnyOrder(201, 409);
        assertThat(count("seat_holds", f)).isEqualTo(1);
        assertThat(count("seat_hold_items", f)).isEqualTo(2);
    }

    @Test
    void concurrentSameKeyRequestsReturnTheSameHold() throws Exception {
        var f = fixture(); var c = actor(Role.USER); var key = UUID.randomUUID();
        var seats = f.seats().subList(0, 2);
        assertThat(race(() -> create(c, f, key, seats), () -> create(c, f, key, seats)))
                .containsExactlyInAnyOrder(201, 200);
        assertThat(count("seat_holds", f)).isEqualTo(1);
    }

    @Test
    void differentKeysDoNotAllowOneCustomerToDuplicateAClaim() throws Exception {
        var f = fixture(); var c = actor(Role.USER); var seats = List.of(f.seats().get(0));
        assertThat(race(() -> create(c, f, UUID.randomUUID(), seats),
                () -> create(c, f, UUID.randomUUID(), seats))).containsExactlyInAnyOrder(201, 409);
    }

    @Test
    void nonOverlappingSelectionsInOneShowCanBothSucceed() throws Exception {
        var f = fixture(); var a = actor(Role.USER); var b = actor(Role.USER);
        assertThat(race(() -> create(a, f, UUID.randomUUID(), List.of(f.seats().get(0))),
                () -> create(b, f, UUID.randomUUID(), List.of(f.seats().get(1)))))
                .containsExactlyInAnyOrder(201, 201);
    }

    @Test
    void sameKeyWithDifferentConcurrentPayloadsHasOneWinner() throws Exception {
        var f = fixture(); var c = actor(Role.USER); var key = UUID.randomUUID();
        assertThat(race(() -> create(c, f, key, List.of(f.seats().get(0))),
                () -> create(c, f, key, List.of(f.seats().get(1)))))
                .containsExactlyInAnyOrder(201, 409);
        assertThat(count("seat_holds", f)).isEqualTo(1);
    }

    @Test
    void releaseRacingWithExpiryReclaimCannotClearTheNewCustomersClaim() throws Exception {
        var f = fixture(); var a = actor(Role.USER); var b = actor(Role.USER);
        var selected = List.of(f.seats().get(0));
        UUID old = id(create(a, f, UUID.randomUUID(), selected));
        current.set(deadline(old));
        assertThat(race(() -> mvc.perform(delete(holdPath(old))
                        .header("Authorization", bearer(a))).andReturn(),
                () -> create(b, f, UUID.randomUUID(), selected)))
                .containsExactlyInAnyOrder(204, 201);
        assertThat(rawStatus(old)).isEqualTo("EXPIRED");
        assertThat(claim(selected.getFirst())).isNotNull().isNotEqualTo(old);
    }

    @Test
    void maintenanceRacingWithReclaimCannotClearANewHold() throws Exception {
        var f = fixture(); var a = actor(Role.USER); var b = actor(Role.USER);
        var selected = List.of(f.seats().get(0));
        UUID old = id(create(a, f, UUID.randomUUID(), selected));
        current.set(deadline(old));
        assertThat(race(() -> {
            holds.expireShow(f.show());
            return mvc.perform(get(f.map())).andReturn();
        }, () -> create(b, f, UUID.randomUUID(), selected)))
                .containsExactlyInAnyOrder(200, 201);
        assertThat(rawStatus(old)).isEqualTo("EXPIRED");
        assertThat(claim(selected.getFirst())).isNotNull().isNotEqualTo(old);
    }

    @Test
    void sameRequestIdIsScopedToCustomerAndShow() throws Exception {
        var f = fixture(); var other = fixture(); var a = actor(Role.USER); var b = actor(Role.USER);
        var key = UUID.randomUUID();
        assertThat(create(a, f, key, List.of(f.seats().get(0))).getResponse().getStatus()).isEqualTo(201);
        assertThat(create(b, f, key, List.of(f.seats().get(1))).getResponse().getStatus()).isEqualTo(201);
        assertThat(create(a, other, key, List.of(other.seats().get(0))).getResponse().getStatus()).isEqualTo(201);
    }

    @Test
    void failedAcquisitionCanRollBackCleanupWithoutKeepingAnExpiredHoldValid() throws Exception {
        var f = fixture(); var a = actor(Role.USER); var b = actor(Role.USER); var c = actor(Role.USER);
        UUID old = id(create(a, f, UUID.randomUUID(), List.of(f.seats().get(0))));
        current.set(current.get().plusSeconds(60));
        create(b, f, UUID.randomUUID(), List.of(f.seats().get(1)));
        current.set(deadline(old));
        conflict(create(c, f, UUID.randomUUID(), f.seats().subList(0, 2)), "SEATS_UNAVAILABLE");
        assertThat(rawStatus(old)).isEqualTo("ACTIVE"); // Cleanup rolled back with the failed request.
        mvc.perform(get(holdPath(old)).header("Authorization", bearer(a)))
                .andExpect(jsonPath("$.status").value("EXPIRED"));
        assertThat(create(c, f, UUID.randomUUID(), List.of(f.seats().get(0)))
                .getResponse().getStatus()).isEqualTo(201);
    }

    @Test
    void failureAfterHeaderItemsAndOneRealSeatUpdateRollsBackEverything() throws Exception {
        var f = fixture(); var c = actor(Role.USER);
        UUID key = UUID.randomUUID();
        var calls = new AtomicInteger(); var injected = new AtomicBoolean();
        doAnswer(invocation -> {
            if (calls.incrementAndGet() == 2) {
                int changed = jdbc.update("UPDATE show_seats SET status = 'HELD', "
                        + "hold_id = (SELECT id FROM seat_holds WHERE show_id = ?), "
                        + "hold_expires_at = (SELECT expires_at FROM seat_holds WHERE show_id = ?) "
                        + "WHERE id = ?", f.show(), f.show(), f.seats().get(0));
                injected.set(changed == 1);
                throw new IllegalStateException("Injected failure after one real seat claim.");
            }
            entityManager.flush();
            return null;
        }).when(showSeats).flush();
        try {
            assertThatThrownBy(() -> create(c, f, key, f.seats().subList(0, 2)))
                    .hasRootCauseInstanceOf(IllegalStateException.class);
        } finally {
            reset(showSeats);
        }
        assertThat(injected).isTrue();
        assertThat(count("seat_holds", f)).isZero();
        assertThat(count("seat_hold_items", f)).isZero();
        assertThat(claim(f.seats().get(0))).isNull();
        assertThat(create(c, f, key, f.seats().subList(0, 2))
                .getResponse().getStatus()).isEqualTo(201);
    }

    @Test
    void maintenancePersistsExpiryAndRepeatedSweepsDoNotResetRows() throws Exception {
        var f = fixture(); var c = actor(Role.USER);
        UUID hold = id(create(c, f, UUID.randomUUID(), List.of(f.seats().get(0))));
        current.set(deadline(hold));
        assertThat(holds.dueShowIds()).contains(f.show());
        holds.expireShow(f.show());
        assertThat(rawStatus(hold)).isEqualTo("EXPIRED");
        assertThat(claim(f.seats().get(0))).isNull();
        long version = version(hold);
        holds.expireShow(f.show());
        assertThat(version(hold)).isEqualTo(version);
        assertThat(holds.dueShowIds()).doesNotContain(f.show());
    }

    @Test
    void brokenClaimsFailClosedRatherThanClearingOtherSeats() throws Exception {
        var f = fixture(); var c = actor(Role.USER);
        UUID hold = id(create(c, f, UUID.randomUUID(), f.seats().subList(0, 2)));
        jdbc.update("UPDATE show_seats SET status = 'AVAILABLE', hold_id = NULL, hold_expires_at = NULL "
                + "WHERE id = ?", f.seats().get(0));
        mvc.perform(delete(holdPath(hold)).header("Authorization", bearer(c)))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("HOLD_INCONSISTENT"));
        assertThat(claim(f.seats().get(1))).isEqualTo(hold);
        assertThat(rawStatus(hold)).isEqualTo("ACTIVE");
    }

    @Test
    void damagedSnapshotFailsClosedOnPrivateRead() throws Exception {
        var f = fixture(); var c = actor(Role.USER);
        UUID hold = id(create(c, f, UUID.randomUUID(), List.of(f.seats().get(0))));
        jdbc.update("UPDATE seat_holds SET total_minor = total_minor + 1 WHERE id = ?", hold);
        mvc.perform(get(holdPath(hold)).header("Authorization", bearer(c)))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("HOLD_INCONSISTENT"));
    }

    @Test
    void databaseRejectsPartialClaimsWrongMembershipAndChangedDeadlines() throws Exception {
        var f = fixture(); var c = actor(Role.USER);
        UUID hold = id(create(c, f, UUID.randomUUID(), List.of(f.seats().get(0))));
        assertThatThrownBy(() -> jdbc.update("UPDATE show_seats SET status = 'HELD' WHERE id = ?",
                f.seats().get(1))).isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("UPDATE show_seats SET status = 'HELD', hold_id = ?, "
                        + "hold_expires_at = ? WHERE id = ?", hold, Timestamp.from(deadline(hold)),
                f.seats().get(1))).isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("UPDATE show_seats SET hold_expires_at = "
                + "hold_expires_at + interval '1 second' WHERE id = ?", f.seats().get(0)))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("UPDATE seat_holds SET status = 'RELEASED' WHERE id = ?", hold))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void directServiceCallsCannotForgeCustomerIdentity() throws Exception {
        var f = fixture(); var a = actor(Role.USER); var b = actor(Role.USER);
        SecurityContextHolder.getContext().setAuthentication(
                new JwtAuthenticationToken(decoder.decode(a.token())));
        assertThatThrownBy(() -> holds.create(f.show(),
                new CreateHoldRequest(UUID.randomUUID(), List.of(f.seats().get(0))), b.id()))
                .isInstanceOf(AccessDeniedException.class);
        assertThat(count("seat_holds", f)).isZero();
    }

    private List<Integer> race(Callable<MvcResult> first, Callable<MvcResult> second) throws Exception {
        var executor = Executors.newFixedThreadPool(2);
        var gate = new CountDownLatch(1);
        try {
            var a = executor.submit(() -> { gate.await(); return first.call().getResponse().getStatus(); });
            var b = executor.submit(() -> { gate.await(); return second.call().getResponse().getStatus(); });
            gate.countDown();
            return List.of(a.get(30, TimeUnit.SECONDS), b.get(30, TimeUnit.SECONDS));
        } finally {
            executor.shutdownNow();
        }
    }

    private Actor actor(Role role) throws Exception {
        String credentials = """
                {"email":"holds-%s@example.com","password":"a-long-demo-password","fullName":"Demo"}
                """.formatted(UUID.randomUUID());
        UUID id = id(mvc.perform(post("/api/v1/auth/register").contentType(MediaType.APPLICATION_JSON)
                .content(credentials)).andExpect(status().isCreated()).andReturn());
        accounts.add(id);
        if (role != Role.USER) jdbc.update("UPDATE users SET role = ?, version = version + 1 WHERE id = ?",
                role.name(), id);
        String login = mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content(credentials)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return new Actor(id, JsonPath.read(login, "$.accessToken"));
    }

    private Fixture fixture() throws Exception {
        var owner = actor(Role.ORGANIZER);
        UUID venue = id(mvc.perform(post("/api/v1/venues").header("Authorization", bearer(owner))
                .contentType(MediaType.APPLICATION_JSON).content("""
                    {"name":"Demo","city":"Ankola","address":"Demo Road","timeZone":"Asia/Kolkata"}
                    """)).andExpect(status().isCreated()).andReturn());
        UUID screen = id(mvc.perform(post("/api/v1/venues/" + venue + "/screens")
                .header("Authorization", bearer(owner)).contentType(MediaType.APPLICATION_JSON).content("""
                    {"name":"Screen 1","rows":2,"seatsPerRow":3,"seatType":"STANDARD"}
                    """)).andExpect(status().isCreated()).andReturn());
        UUID event = id(mvc.perform(post("/api/v1/events").header("Authorization", bearer(owner))
                .contentType(MediaType.APPLICATION_JSON).content("""
                    {"title":"Demo","eventType":"MOVIE","language":"English","durationMinutes":120}
                    """)).andExpect(status().isCreated()).andReturn());
        var start = OffsetDateTime.ofInstant(Instant.now().plusSeconds(172800)
                .truncatedTo(ChronoUnit.SECONDS), ZoneOffset.UTC);
        UUID show = id(mvc.perform(post("/api/v1/venues/" + venue + "/screens/" + screen + "/shows")
                .header("Authorization", bearer(owner)).contentType(MediaType.APPLICATION_JSON).content("""
                    {"eventId":"%s","startsAt":"%s","turnaroundMinutes":15}
                    """.formatted(event, start))).andExpect(status().isCreated()).andReturn());
        String map = "/api/v1/venues/" + venue + "/screens/" + screen + "/shows/" + show + "/seats";
        String initialized = mvc.perform(put(map).header("Authorization", bearer(owner))
                .contentType(MediaType.APPLICATION_JSON).content("""
                    {"standardPriceMinor":25000,"premiumPriceMinor":50000,"currency":"INR"}
                    """)).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        List<String> ids = JsonPath.read(initialized, "$.seats[*].id");
        return new Fixture(show, map, ids.stream().map(UUID::fromString).toList());
    }

    private MvcResult create(Actor actor, Fixture f, UUID key, List<UUID> seats) throws Exception {
        return mvc.perform(post(createPath(f)).header("Authorization", bearer(actor))
                .contentType(MediaType.APPLICATION_JSON).content(body(key, seats))).andReturn();
    }
    private static String body(UUID key, List<UUID> seats) {
        return "{\"requestId\":\"" + key + "\",\"showSeatIds\":["
                + seats.stream().map(id -> "\"" + id + "\"").collect(java.util.stream.Collectors.joining(","))
                + "]}";
    }
    private static String createPath(Fixture f) { return "/api/v1/shows/" + f.show() + "/holds"; }
    private static String holdPath(UUID id) { return "/api/v1/holds/" + id; }
    private static String bearer(Actor actor) { return "Bearer " + actor.token(); }
    private static UUID id(MvcResult r) throws Exception { return UUID.fromString(value(r, "$.id")); }
    private static <T> T value(MvcResult r, String path) throws Exception {
        return JsonPath.read(r.getResponse().getContentAsString(), path);
    }
    private static void conflict(MvcResult r, String code) throws Exception {
        assertThat(r.getResponse().getStatus()).isEqualTo(409);
        assertThat((String) value(r, "$.code")).isEqualTo(code);
    }
    private int count(String table, Fixture f) {
        // Fixed test-code table names only; never request-controlled SQL.
        return jdbc.queryForObject("SELECT count(*) FROM " + table + " WHERE show_id = ?", Integer.class, f.show());
    }
    private UUID claim(UUID seat) {
        return jdbc.queryForObject("SELECT hold_id FROM show_seats WHERE id = ?", UUID.class, seat);
    }
    private String rawStatus(UUID hold) {
        return jdbc.queryForObject("SELECT status FROM seat_holds WHERE id = ?", String.class, hold);
    }
    private Instant deadline(UUID hold) {
        return jdbc.queryForObject("SELECT expires_at FROM seat_holds WHERE id = ?", Timestamp.class, hold).toInstant();
    }
    private long version(UUID hold) {
        return jdbc.queryForObject("SELECT version FROM seat_holds WHERE id = ?", Long.class, hold);
    }
    private record Actor(UUID id, String token) {}
    private record Fixture(UUID show, String map, List<UUID> seats) {}
}

