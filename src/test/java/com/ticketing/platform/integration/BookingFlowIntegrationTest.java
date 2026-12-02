package com.ticketing.platform.integration;

import com.ticketing.platform.TestcontainersConfiguration;
import com.ticketing.platform.booking.service.BookingService;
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
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = "booking.holds.sweeper-enabled=false")
@Import(TestcontainersConfiguration.class)
@AutoConfigureMockMvc
class BookingFlowIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired JwtDecoder decoder;
    @Autowired BookingService bookings;
    @Autowired SeatHoldService holds;
    @Autowired javax.sql.DataSource dataSource;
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
            jdbc.update("UPDATE show_seats SET status = 'AVAILABLE', booking_id = NULL "
                    + "WHERE booking_id IN (SELECT id FROM bookings WHERE customer_id = ?)", id);
            jdbc.update("DELETE FROM booking_allocations WHERE booking_id IN "
                    + "(SELECT id FROM bookings WHERE customer_id = ?)", id);
            jdbc.update("DELETE FROM booking_items WHERE booking_id IN "
                    + "(SELECT id FROM bookings WHERE customer_id = ?)", id);
            jdbc.update("DELETE FROM bookings WHERE customer_id = ?", id);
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
    void confirmsWholeHoldWithServerPricesAndPrivateSnapshot() throws Exception {
        var f = fixture("STANDARD"); var c = actor(Role.USER);
        UUID hold = createHold(c, f, UUID.randomUUID(), f.seats().subList(0, 2));
        var result = confirm(c, hold);
        assertThat(result.getResponse().getStatus()).isEqualTo(201);
        UUID booking = id(result);
        assertThat(result.getResponse().getHeader("Location")).isEqualTo(bookingPath(booking));
        assertThat((String) value(result, "$.status")).isEqualTo("CONFIRMED");
        assertThat((Integer) value(result, "$.totalMinor")).isEqualTo(50000);
        assertThat((Integer) value(result, "$.seatCount")).isEqualTo(2);
        assertThat((String) value(result, "$.holdId")).isEqualTo(hold.toString());
        mvc.perform(get(bookingPath(booking)).header("Authorization", bearer(c)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.id").value(booking.toString()));
        mvc.perform(get(holdPath(hold)).header("Authorization", bearer(c)))
                .andExpect(jsonPath("$.status").value("CONVERTED"));
        var map = mvc.perform(get(f.map())).andExpect(jsonPath("$.availableSeats").value(4))
                .andExpect(jsonPath("$.seats[0].status").value("BOOKED")).andReturn();
        assertThat(map.getResponse().getContentAsString()).doesNotContain(
                "bookingId", booking.toString(), "customerId", c.id().toString());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM show_seats WHERE booking_id = ? "
                + "AND hold_id IS NULL AND hold_expires_at IS NULL", Integer.class, booking)).isEqualTo(2);
    }

    @Test
    void premiumSeatsRetainTheirConfiguredPrice() throws Exception {
        var f = fixture("PREMIUM"); var c = actor(Role.USER);
        UUID hold = createHold(c, f, UUID.randomUUID(), List.of(f.seats().get(0)));
        var result = confirm(c, hold);
        assertThat(result.getResponse().getStatus()).isEqualTo(201);
        assertThat((Integer) value(result, "$.totalMinor")).isEqualTo(50000);
    }

    @Test
    void retryAfterOriginalExpiryAndShowStartReturnsSameBookingWithoutUpdates() throws Exception {
        var f = fixture("STANDARD"); var c = actor(Role.USER);
        UUID hold = createHold(c, f, UUID.randomUUID(), List.of(f.seats().get(0)));
        var first = confirm(c, hold);
        UUID booking = id(first);
        var versions = versions(f);
        current.set(start(f).plusSeconds(3600));
        var retry = confirm(c, hold);
        assertThat(retry.getResponse().getStatus()).isEqualTo(200);
        assertThat(id(retry)).isEqualTo(booking);
        assertThat((String) value(retry, "$.confirmedAt")).isEqualTo(value(first, "$.confirmedAt"));
        assertThat(versions(f)).isEqualTo(versions);
        assertThat(count("bookings", f)).isEqualTo(1);
    }

    @Test
    void otherCustomersAndAdministratorsCannotConfirmOrReadAnotherPersonsHold() throws Exception {
        var f = fixture("STANDARD"); var c = actor(Role.USER);
        UUID hold = createHold(c, f, UUID.randomUUID(), List.of(f.seats().get(0)));
        for (var other : List.of(actor(Role.USER), actor(Role.ADMIN))) {
            assertThat(confirm(other, hold).getResponse().getStatus()).isEqualTo(404);
        }
        UUID booking = id(confirm(c, hold));
        for (var other : List.of(actor(Role.USER), actor(Role.ADMIN))) {
            mvc.perform(get(bookingPath(booking)).header("Authorization", bearer(other)))
                    .andExpect(status().isNotFound());
        }
        mvc.perform(put(confirmPath(hold))).andExpect(status().isUnauthorized());
        mvc.perform(get(bookingPath(booking))).andExpect(status().isUnauthorized());
    }

    @Test
    void owningAccountCanFinishExistingHoldAfterItsRoleChanges() throws Exception {
        var f = fixture("STANDARD"); var c = actor(Role.USER);
        UUID hold = createHold(c, f, UUID.randomUUID(), List.of(f.seats().get(0)));
        jdbc.update("UPDATE users SET role = 'ORGANIZER', version = version + 1 WHERE id = ?", c.id());
        assertThat(confirm(c, hold).getResponse().getStatus()).isEqualTo(201);
        assertThat(confirm(c, hold).getResponse().getStatus()).isEqualTo(200);
    }

    @Test
    void rejectsBodyRatherThanAcceptingClientPricesIdentityOrSeatSubset() throws Exception {
        var f = fixture("STANDARD"); var c = actor(Role.USER);
        UUID hold = createHold(c, f, UUID.randomUUID(), f.seats().subList(0, 2));
        mvc.perform(put(confirmPath(hold)).header("Authorization", bearer(c))
                        .contentType(MediaType.APPLICATION_JSON).content("""
                        {"priceMinor":1,"customerId":"%s","showSeatIds":["%s"]}
                        """.formatted(UUID.randomUUID(), f.seats().get(0))))
                .andExpect(status().isBadRequest());
        assertThat(count("bookings", f)).isZero();
        assertThat(holdStatus(hold)).isEqualTo("ACTIVE");
    }

    @Test
    void releasedHoldCannotBeConfirmed() throws Exception {
        var f = fixture("STANDARD"); var c = actor(Role.USER);
        UUID hold = createHold(c, f, UUID.randomUUID(), List.of(f.seats().get(0)));
        mvc.perform(delete(holdPath(hold)).header("Authorization", bearer(c)))
                .andExpect(status().isNoContent());
        conflict(confirm(c, hold), "HOLD_NOT_ACTIVE");
        assertThat(count("bookings", f)).isZero();
    }

    @Test
    void exactDeadlineRejectsWithoutDependingOnCleanup() throws Exception {
        var f = fixture("STANDARD"); var c = actor(Role.USER);
        UUID hold = createHold(c, f, UUID.randomUUID(), List.of(f.seats().get(0)));
        current.set(deadline(hold));
        conflict(confirm(c, hold), "HOLD_EXPIRED");
        assertThat(holdStatus(hold)).isEqualTo("ACTIVE"); // Effective state is still EXPIRED.
        assertThat(count("bookings", f)).isZero();
    }

    @Test
    void oneMicrosecondBeforeDeadlineCanBeConfirmed() throws Exception {
        var f = fixture("STANDARD"); var c = actor(Role.USER);
        UUID hold = createHold(c, f, UUID.randomUUID(), List.of(f.seats().get(0)));
        current.set(deadline(hold).minus(1, ChronoUnit.MICROS));
        assertThat(confirm(c, hold).getResponse().getStatus()).isEqualTo(201);
    }

    @Test
    void validationCrossingDeadlineIsRejectedByTheFinalTimeCheck() throws Exception {
        var f = fixture("STANDARD"); var c = actor(Role.USER);
        UUID hold = createHold(c, f, UUID.randomUUID(), List.of(f.seats().get(0)));
        var expiry = deadline(hold);
        doReturn(expiry.minus(1, ChronoUnit.MICROS), expiry).when(time).now();
        conflict(confirm(c, hold), "HOLD_EXPIRED");
        assertThat(count("bookings", f)).isZero();
        assertThat(holdStatus(hold)).isEqualTo("ACTIVE");
    }

    @Test
    void timeIsSampledAfterWaitingForTheActualDatabaseShowLock() throws Exception {
        var f=fixture("STANDARD"); var c=actor(Role.USER);
        UUID hold=createHold(c,f,UUID.randomUUID(),List.of(f.seats().get(0)));
        var pool=Executors.newSingleThreadExecutor();
        try(var connection=dataSource.getConnection()) {
            connection.setAutoCommit(false);
            try {
                try(var statement=connection.prepareStatement("SELECT id FROM shows WHERE id=? FOR UPDATE")) {
                    statement.setObject(1,f.show());
                    try(var ignored=statement.executeQuery()) { assertThat(ignored.next()).isTrue(); }
                }
                var confirmation=pool.submit(() -> confirm(c,hold));
                await().atMost(Duration.ofSeconds(10)).until(() -> jdbc.queryForObject(
                        "SELECT count(*) FROM pg_stat_activity WHERE datname=current_database() "
                                + "AND wait_event_type='Lock' AND query LIKE '%shows%'",
                        Integer.class) > 0);
                current.set(deadline(hold));
                connection.commit();
                conflict(confirmation.get(30,TimeUnit.SECONDS),"HOLD_EXPIRED");
                assertThat(count("bookings",f)).isZero();
            } finally { connection.rollback(); }
        } finally { pool.shutdownNow(); }
    }

    @Test
    void independentlyChecksShowStartInsteadOfTrustingSeatStatus() throws Exception {
        var f = fixture("STANDARD"); var c = actor(Role.USER);
        UUID hold = createHold(c, f, UUID.randomUUID(), List.of(f.seats().get(0)));
        Instant past = current.get().minusSeconds(10800);
        jdbc.update("UPDATE shows SET starts_at=?, ends_at=?, blocked_until=? WHERE id=?",
                Timestamp.from(past), Timestamp.from(past.plusSeconds(7200)),
                Timestamp.from(past.plusSeconds(8100)), f.show());
        conflict(confirm(c, hold), "SHOW_ALREADY_STARTED");
    }

    @Test
    void oldExpiredHoldCannotConfirmAfterAnotherCustomerReclaims() throws Exception {
        var f = fixture("STANDARD"); var a = actor(Role.USER); var b = actor(Role.USER);
        var selected = List.of(f.seats().get(0));
        UUID old = createHold(a, f, UUID.randomUUID(), selected);
        current.set(deadline(old));
        UUID next = createHold(b, f, UUID.randomUUID(), selected);
        conflict(confirm(a, old), "HOLD_EXPIRED");
        assertThat(jdbc.queryForObject("SELECT hold_id FROM show_seats WHERE id=?", UUID.class, selected.get(0)))
                .isEqualTo(next);
        assertThat(count("bookings", f)).isZero();
    }

    @Test
    void expiredConfirmationRacingWithReclaimCannotAffectTheNewOwnersBooking() throws Exception {
        var f=fixture("STANDARD"); var a=actor(Role.USER); var b=actor(Role.USER);
        var selected=List.of(f.seats().get(0));
        UUID old=createHold(a,f,UUID.randomUUID(),selected);
        current.set(deadline(old));
        var results=race(() -> confirm(a,old),() -> holdRequest(b,f,UUID.randomUUID(),selected));
        conflict(results.get(0),"HOLD_EXPIRED");
        assertThat(results.get(1).getResponse().getStatus()).isEqualTo(201);
        UUID next=id(results.get(1));
        assertThat(confirm(b,next).getResponse().getStatus()).isEqualTo(201);
        assertThat(count("bookings",f)).isEqualTo(1);
    }

    @Test
    void incompleteClaimSetFailsAtomically() throws Exception {
        var f = fixture("STANDARD"); var c = actor(Role.USER);
        UUID hold = createHold(c, f, UUID.randomUUID(), f.seats().subList(0, 2));
        jdbc.update("UPDATE show_seats SET status='AVAILABLE',hold_id=NULL,hold_expires_at=NULL WHERE id=?",
                f.seats().get(0));
        conflict(confirm(c, hold), "HOLD_INCONSISTENT");
        assertThat(count("bookings", f)).isZero();
        assertThat(holdStatus(hold)).isEqualTo("ACTIVE");
    }

    @Test
    void changedInventoryPriceCannotReplaceTheHeldPrice() throws Exception {
        var f = fixture("STANDARD"); var c = actor(Role.USER);
        UUID hold = createHold(c, f, UUID.randomUUID(), List.of(f.seats().get(0)));
        jdbc.update("UPDATE show_seats SET price_minor=price_minor+1 WHERE id=?", f.seats().get(0));
        conflict(confirm(c, hold), "HOLD_INCONSISTENT");
        assertThat(count("bookings", f)).isZero();
    }

    @Test
    void damagedHoldTotalAndUnrelatedMissingInventoryFailClosed() throws Exception {
        var f = fixture("STANDARD"); var c = actor(Role.USER);
        UUID hold = createHold(c, f, UUID.randomUUID(), List.of(f.seats().get(0)));
        jdbc.update("UPDATE seat_holds SET total_minor=total_minor+1 WHERE id=?", hold);
        conflict(confirm(c, hold), "HOLD_INCONSISTENT");
        jdbc.update("UPDATE seat_holds SET total_minor=total_minor-1 WHERE id=?", hold);
        jdbc.update("DELETE FROM show_seats WHERE id=?", f.seats().get(5));
        conflict(confirm(c, hold), "INVENTORY_INCONSISTENT");
    }

    @Test
    void duplicateConcurrentConfirmationCreatesOneBooking() throws Exception {
        var f = fixture("STANDARD"); var c = actor(Role.USER);
        UUID hold = createHold(c, f, UUID.randomUUID(), f.seats().subList(0, 2));
        var results = race(() -> confirm(c, hold), () -> confirm(c, hold));
        assertThat(results).extracting(r -> r.getResponse().getStatus()).containsExactlyInAnyOrder(201, 200);
        assertThat(id(results.get(0))).isEqualTo(id(results.get(1)));
        assertThat(count("bookings", f)).isEqualTo(1);
        assertThat(count("booking_items", f)).isEqualTo(2);
    }

    @Test
    void confirmationAndReleaseHaveOneCoherentWinner() throws Exception {
        var f = fixture("STANDARD"); var c = actor(Role.USER);
        UUID hold = createHold(c, f, UUID.randomUUID(), List.of(f.seats().get(0)));
        var results = race(() -> confirm(c, hold), () -> mvc.perform(delete(holdPath(hold))
                .header("Authorization", bearer(c))).andReturn());
        if (results.get(0).getResponse().getStatus() == 201) {
            conflict(results.get(1), "HOLD_ALREADY_CONVERTED");
            assertThat(count("bookings", f)).isEqualTo(1);
            assertThat(holdStatus(hold)).isEqualTo("CONVERTED");
        } else {
            conflict(results.get(0), "HOLD_NOT_ACTIVE");
            assertThat(results.get(1).getResponse().getStatus()).isEqualTo(204);
            assertThat(count("bookings", f)).isZero();
            assertThat(holdStatus(hold)).isEqualTo("RELEASED");
        }
    }

    @Test
    void expiredConfirmationRacingWithCleanupNeverCreatesBooking() throws Exception {
        var f = fixture("STANDARD"); var c = actor(Role.USER);
        UUID hold = createHold(c, f, UUID.randomUUID(), List.of(f.seats().get(0)));
        current.set(deadline(hold));
        var results = race(() -> confirm(c, hold), () -> {
            holds.expireShow(f.show());
            return mvc.perform(get(holdPath(hold)).header("Authorization", bearer(c))).andReturn();
        });
        conflict(results.get(0), "HOLD_EXPIRED");
        assertThat(results.get(1).getResponse().getStatus()).isEqualTo(200);
        assertThat(count("bookings", f)).isZero();
        assertThat(holdStatus(hold)).isEqualTo("EXPIRED");
    }

    @Test
    void anotherHoldRacingWithConfirmationCannotTakeTheSeats() throws Exception {
        var f = fixture("STANDARD"); var a = actor(Role.USER); var b = actor(Role.USER);
        var selected = List.of(f.seats().get(0));
        UUID hold = createHold(a, f, UUID.randomUUID(), selected);
        var results = race(() -> confirm(a, hold), () -> holdRequest(b, f, UUID.randomUUID(), selected));
        assertThat(results.get(0).getResponse().getStatus()).isEqualTo(201);
        conflict(results.get(1), "SEATS_UNAVAILABLE");
        assertThat(count("bookings", f)).isEqualTo(1);
    }

    @Test
    void holdReleaseExpiryRetryAndInventoryRetryCannotUndoBooking() throws Exception {
        var f = fixture("STANDARD"); var c = actor(Role.USER); UUID key=UUID.randomUUID();
        var selected = List.of(f.seats().get(0));
        UUID hold = createHold(c, f, key, selected);
        UUID booking = id(confirm(c, hold));
        mvc.perform(delete(holdPath(hold)).header("Authorization", bearer(c)))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("HOLD_ALREADY_CONVERTED"));
        current.set(deadline(hold).plusSeconds(1));
        holds.expireShow(f.show());
        assertThat(holds.dueShowIds()).doesNotContain(f.show());
        var retry = holdRequest(c, f, key, selected);
        assertThat(retry.getResponse().getStatus()).isEqualTo(200);
        assertThat((String) value(retry, "$.status")).isEqualTo("CONVERTED");
        mvc.perform(put(f.map()).header("Authorization", bearer(f.owner()))
                        .contentType(MediaType.APPLICATION_JSON).content(prices()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.seats[0].status").value("BOOKED"));
        assertThat(jdbc.queryForObject("SELECT booking_id FROM show_seats WHERE id=?", UUID.class, selected.get(0)))
                .isEqualTo(booking);
    }

    @Test
    void failureAfterOneRealBookedSeatUpdateRollsBackAndSameHoldCanRetry() throws Exception {
        var f = fixture("STANDARD"); var c = actor(Role.USER);
        UUID hold = createHold(c, f, UUID.randomUUID(), f.seats().subList(0, 2));
        var before = versions(f);
        var injected = new AtomicBoolean();
        doAnswer(invocation -> {
            int changed = jdbc.update("UPDATE show_seats SET status='BOOKED', "
                    + "booking_id=(SELECT id FROM bookings WHERE hold_id=?),hold_id=NULL,hold_expires_at=NULL "
                    + "WHERE id=?", hold, f.seats().get(0));
            injected.set(changed == 1);
            throw new IllegalStateException("Injected failure after one actual booked-seat update.");
        }).when(showSeats).flush();
        try {
            assertThatThrownBy(() -> confirm(c, hold)).hasRootCauseInstanceOf(IllegalStateException.class);
        } finally {
            reset(showSeats);
        }
        assertThat(injected).isTrue();
        assertThat(count("bookings", f)).isZero();
        assertThat(count("booking_items", f)).isZero();
        assertThat(count("booking_allocations", f)).isZero();
        assertThat(holdStatus(hold)).isEqualTo("ACTIVE");
        assertThat(versions(f)).isEqualTo(before);
        assertThat(confirm(c, hold).getResponse().getStatus()).isEqualTo(201);
    }

    @Test
    void databaseRejectsDuplicateBookingHoldWrongOwnerAndMalformedBookedClaims() throws Exception {
        var f = fixture("STANDARD"); var c = actor(Role.USER); var other=actor(Role.USER);
        UUID hold = createHold(c, f, UUID.randomUUID(), List.of(f.seats().get(0)));
        UUID booking = id(confirm(c, hold));
        assertThatThrownBy(() -> jdbc.update("INSERT INTO bookings "
                + "SELECT ?,hold_id,show_id,customer_id,status,confirmed_at,currency,seat_count,total_minor,"
                + "created_at,updated_at,version,cancelled_at FROM bookings WHERE id=?", UUID.randomUUID(), booking))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("UPDATE bookings SET customer_id=? WHERE id=?", other.id(), booking))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("UPDATE show_seats SET status='BOOKED' WHERE id=?", f.seats().get(1)))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("UPDATE show_seats SET status='BOOKED',booking_id=? WHERE id=?",
                booking, f.seats().get(1))).isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void databaseRejectsASecondActiveAllocationButAllowsHistoricalMembership() throws Exception {
        var f=fixture("STANDARD"); var c=actor(Role.USER); var selected=List.of(f.seats().get(0));
        UUID old = createHold(c,f,UUID.randomUUID(),selected);
        mvc.perform(delete(holdPath(old)).header("Authorization",bearer(c))).andExpect(status().isNoContent());
        UUID next = createHold(c,f,UUID.randomUUID(),selected);
        UUID booking = id(confirm(c,next)), fake = UUID.randomUUID();
        // Deliberately invalid lifecycle fixture: SQL bypasses application orchestration.
        jdbc.update("INSERT INTO bookings SELECT ?,?,show_id,customer_id,status,confirmed_at,currency,"
                + "seat_count,total_minor,created_at,updated_at,version,cancelled_at FROM bookings WHERE id=?",fake,old,booking);
        jdbc.update("INSERT INTO booking_items "
                + "SELECT ?,?,show_id,show_seat_id,row_label,seat_number,price_minor FROM booking_items "
                + "WHERE booking_id=?",fake,old,booking);
        assertThatThrownBy(() -> jdbc.update("INSERT INTO booking_allocations "
                + "SELECT show_seat_id,?,show_id FROM booking_items WHERE booking_id=?",fake,fake))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void corruptedBookingFailsClosedOnReadAndRetry() throws Exception {
        var f=fixture("STANDARD"); var c=actor(Role.USER);
        UUID hold=createHold(c,f,UUID.randomUUID(),List.of(f.seats().get(0)));
        UUID booking=id(confirm(c,hold));
        jdbc.update("UPDATE bookings SET total_minor=total_minor+1 WHERE id=?",booking);
        mvc.perform(get(bookingPath(booking)).header("Authorization",bearer(c)))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("BOOKING_INCONSISTENT"));
        conflict(confirm(c,hold),"BOOKING_INCONSISTENT");
        assertThat(count("bookings",f)).isEqualTo(1);
    }

    @Test
    void convertedHoldWithoutBookingFailsClosedInsteadOfRecreatingOne() throws Exception {
        var f=fixture("STANDARD"); var c=actor(Role.USER);
        UUID hold=createHold(c,f,UUID.randomUUID(),List.of(f.seats().get(0)));
        jdbc.update("UPDATE seat_holds SET status='CONVERTED',closed_at=held_at WHERE id=?",hold);
        conflict(confirm(c,hold),"BOOKING_INCONSISTENT");
        assertThat(count("bookings",f)).isZero();
    }

    @Test
    void proxyRejectsForgedActorAndMissingAuthentication() throws Exception {
        var f=fixture("STANDARD"); var a=actor(Role.USER); var b=actor(Role.USER);
        UUID hold=createHold(b,f,UUID.randomUUID(),List.of(f.seats().get(0)));
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(decoder.decode(a.token()),List.of()));
        assertThatThrownBy(() -> bookings.confirm(hold,b.id())).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> bookings.get(UUID.randomUUID(),b.id())).isInstanceOf(AccessDeniedException.class);
        SecurityContextHolder.clearContext();
        assertThatThrownBy(() -> bookings.confirm(hold,b.id()))
                .hasRootCauseInstanceOf(org.springframework.security.authentication.AuthenticationCredentialsNotFoundException.class);
        assertThat(count("bookings",f)).isZero();
    }

    private List<MvcResult> race(Callable<MvcResult> first, Callable<MvcResult> second) throws Exception {
        var pool=Executors.newFixedThreadPool(2); var gate=new CountDownLatch(1);
        try {
            var a=pool.submit(() -> {gate.await();return first.call();});
            var b=pool.submit(() -> {gate.await();return second.call();});
            gate.countDown();
            return List.of(a.get(30,TimeUnit.SECONDS),b.get(30,TimeUnit.SECONDS));
        } finally { pool.shutdownNow(); }
    }

    private Actor actor(Role role) throws Exception {
        String credentials="""
                {"email":"booking-%s@example.com","password":"a-long-demo-password","fullName":"Demo"}
                """.formatted(UUID.randomUUID());
        UUID id=id(mvc.perform(post("/api/v1/auth/register").contentType(MediaType.APPLICATION_JSON)
                .content(credentials)).andExpect(status().isCreated()).andReturn());
        accounts.add(id);
        if(role!=Role.USER)jdbc.update("UPDATE users SET role=?,version=version+1 WHERE id=?",role.name(),id);
        String login=mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content(credentials)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return new Actor(id,JsonPath.read(login,"$.accessToken"));
    }

    private Fixture fixture(String type) throws Exception {
        var owner=actor(Role.ORGANIZER);
        UUID venue=id(mvc.perform(post("/api/v1/venues").header("Authorization",bearer(owner))
                .contentType(MediaType.APPLICATION_JSON).content("""
                    {"name":"Demo","city":"Ankola","address":"Demo Road","timeZone":"Asia/Kolkata"}
                    """)).andExpect(status().isCreated()).andReturn());
        UUID screen=id(mvc.perform(post("/api/v1/venues/"+venue+"/screens")
                .header("Authorization",bearer(owner)).contentType(MediaType.APPLICATION_JSON).content("""
                    {"name":"Screen 1","rows":2,"seatsPerRow":3,"seatType":"%s"}
                    """.formatted(type))).andExpect(status().isCreated()).andReturn());
        UUID event=id(mvc.perform(post("/api/v1/events").header("Authorization",bearer(owner))
                .contentType(MediaType.APPLICATION_JSON).content("""
                    {"title":"Demo","eventType":"MOVIE","language":"English","durationMinutes":120}
                    """)).andExpect(status().isCreated()).andReturn());
        var start=OffsetDateTime.ofInstant(Instant.now().plusSeconds(172800)
                .truncatedTo(ChronoUnit.SECONDS),ZoneOffset.UTC);
        UUID show=id(mvc.perform(post("/api/v1/venues/"+venue+"/screens/"+screen+"/shows")
                .header("Authorization",bearer(owner)).contentType(MediaType.APPLICATION_JSON).content("""
                    {"eventId":"%s","startsAt":"%s","turnaroundMinutes":15}
                    """.formatted(event,start))).andExpect(status().isCreated()).andReturn());
        String map="/api/v1/venues/"+venue+"/screens/"+screen+"/shows/"+show+"/seats";
        String initialized=mvc.perform(put(map).header("Authorization",bearer(owner))
                        .contentType(MediaType.APPLICATION_JSON).content(prices())).andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        List<String> ids=JsonPath.read(initialized,"$.seats[*].id");
        return new Fixture(show,map,ids.stream().map(UUID::fromString).toList(),owner);
    }

    private UUID createHold(Actor c,Fixture f,UUID key,List<UUID> seats)throws Exception{
        var result=holdRequest(c,f,key,seats);
        assertThat(result.getResponse().getStatus()).isEqualTo(201);
        return id(result);
    }
    private MvcResult holdRequest(Actor c,Fixture f,UUID key,List<UUID> seats)throws Exception{
        String ids=seats.stream().map(id->"\""+id+"\"").collect(java.util.stream.Collectors.joining(","));
        return mvc.perform(post("/api/v1/shows/"+f.show()+"/holds").header("Authorization",bearer(c))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"requestId\":\""+key+"\",\"showSeatIds\":["+ids+"]}")).andReturn();
    }
    private MvcResult confirm(Actor c,UUID hold)throws Exception{
        return mvc.perform(put(confirmPath(hold)).header("Authorization",bearer(c))).andReturn();
    }
    private static String prices(){return "{\"standardPriceMinor\":25000,\"premiumPriceMinor\":50000,\"currency\":\"INR\"}";}
    private static String holdPath(UUID id){return "/api/v1/holds/"+id;}
    private static String confirmPath(UUID id){return holdPath(id)+"/booking";}
    private static String bookingPath(UUID id){return "/api/v1/bookings/"+id;}
    private static String bearer(Actor a){return "Bearer "+a.token();}
    private static UUID id(MvcResult r)throws Exception{return UUID.fromString(value(r,"$.id"));}
    private static <T>T value(MvcResult r,String path)throws Exception{return JsonPath.read(r.getResponse().getContentAsString(),path);}
    private static void conflict(MvcResult r,String code)throws Exception{
        assertThat(r.getResponse().getStatus()).isEqualTo(409);
        assertThat((String)value(r,"$.code")).isEqualTo(code);
    }
    private String holdStatus(UUID hold){return jdbc.queryForObject("SELECT status FROM seat_holds WHERE id=?",String.class,hold);}
    private Instant deadline(UUID hold){return jdbc.queryForObject("SELECT expires_at FROM seat_holds WHERE id=?",Timestamp.class,hold).toInstant();}
    private Instant start(Fixture f){return jdbc.queryForObject("SELECT starts_at FROM shows WHERE id=?",Timestamp.class,f.show()).toInstant();}
    private int count(String table,Fixture f){
        // Fixed test-code literals only, not request input.
        return jdbc.queryForObject("SELECT count(*) FROM "+table+" WHERE show_id=?",Integer.class,f.show());
    }
    private List<Long> versions(Fixture f){
        return jdbc.queryForList("SELECT version FROM show_seats WHERE show_id=? ORDER BY id",Long.class,f.show());
    }
    private record Actor(UUID id,String token){}
    private record Fixture(UUID show,String map,List<UUID> seats,Actor owner){}
}

