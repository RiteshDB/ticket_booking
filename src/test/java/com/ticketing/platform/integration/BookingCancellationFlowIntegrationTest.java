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
class BookingCancellationFlowIntegrationTest {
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

    @MockitoSpyBean com.ticketing.platform.booking.repository.BookingRepository bookingRepository;
    @MockitoSpyBean com.ticketing.platform.booking.repository.BookingAllocationRepository allocations;

    @Test
    void cancelsWholeBookingAndPreservesHistoryAndPrice() throws Exception {
        var f=fixture("PREMIUM"); var c=actor(Role.USER);
        UUID hold=createHold(c,f,UUID.randomUUID(),f.seats().subList(0,2));
        var first=confirm(c,hold); UUID booking=id(first);
        var items=jdbc.queryForList("SELECT * FROM booking_items WHERE booking_id=? ORDER BY show_seat_id",booking);
        var held=jdbc.queryForList("SELECT * FROM seat_holds WHERE id=?",hold);
        current.set(current.get().plusSeconds(10));
        var result=cancel(c,booking);
        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        assertThat((String)value(result,"$.status")).isEqualTo("CANCELLED");
        assertThat((Integer)value(result,"$.totalMinor")).isEqualTo(100000);
        assertThat((Integer)value(result,"$.seatCount")).isEqualTo(2);
        assertThat((String)value(result,"$.confirmedAt")).isEqualTo(value(first,"$.confirmedAt"));
        assertThat(Instant.parse(value(result,"$.cancelledAt"))).isEqualTo(current.get());
        assertThat(jdbc.queryForList("SELECT * FROM booking_items WHERE booking_id=? ORDER BY show_seat_id",booking)).isEqualTo(items);
        assertThat(jdbc.queryForList("SELECT * FROM seat_holds WHERE id=?",hold)).isEqualTo(held);
        assertThat(count("booking_allocations",f)).isZero();
        assertThat(count("booking_items",f)).isEqualTo(2);
        mvc.perform(get(f.map())).andExpect(jsonPath("$.availableSeats").value(6))
                .andExpect(jsonPath("$.seats[0].status").value("AVAILABLE"));
        mvc.perform(get(bookingPath(booking)).header("Authorization",bearer(c)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("CANCELLED"));
        mvc.perform(delete(holdPath(hold)).header("Authorization",bearer(c)))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("HOLD_ALREADY_CONVERTED"));
    }

    @Test
    void repeatedCancellationAfterStartReturnsOriginalTimestampAndChangesNothing() throws Exception {
        var f=fixture("STANDARD"); var c=actor(Role.USER);
        UUID hold=createHold(c,f,UUID.randomUUID(),List.of(f.seats().getFirst()));
        UUID booking=id(confirm(c,hold));
        var first=cancel(c,booking);
        var before=state(f);
        current.set(start(f).plusSeconds(100));
        var again=cancel(c,booking);
        assertThat(again.getResponse().getStatus()).isEqualTo(200);
        assertThat((String)value(again,"$.cancelledAt")).isEqualTo(value(first,"$.cancelledAt"));
        assertThat(state(f)).isEqualTo(before);
    }

    @Test
    void oldRetriesCannotTouchANewCustomersHoldOrBookingOnTheSameSeat() throws Exception {
        var f=fixture("STANDARD"); var a=actor(Role.USER); var b=actor(Role.USER);
        var selection=List.of(f.seats().getFirst()); UUID key=UUID.randomUUID();
        UUID oldHold=createHold(a,f,key,selection); UUID old=id(confirm(a,oldHold));
        cancel(a,old);
        UUID nextHold=createHold(b,f,UUID.randomUUID(),selection);
        assertThat(cancel(a,old).getResponse().getStatus()).isEqualTo(200);
        assertThat(jdbc.queryForObject("SELECT hold_id FROM show_seats WHERE id=?",UUID.class,selection.getFirst())).isEqualTo(nextHold);
        UUID next=id(confirm(b,nextHold));
        var before=state(f);
        var confirmation=confirm(a,oldHold);
        assertThat(confirmation.getResponse().getStatus()).isEqualTo(200);
        assertThat((String)value(confirmation,"$.status")).isEqualTo("CANCELLED");
        assertThat(id(confirmation)).isEqualTo(old);
        assertThat(cancel(a,old).getResponse().getStatus()).isEqualTo(200);
        mvc.perform(get(bookingPath(old)).header("Authorization",bearer(a)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("CANCELLED"));
        var retryHold=holdRequest(a,f,key,selection);
        assertThat(retryHold.getResponse().getStatus()).isEqualTo(200);
        assertThat((String)value(retryHold,"$.status")).isEqualTo("CONVERTED");
        holds.expireShow(f.show());
        mvc.perform(put(f.map()).header("Authorization",bearer(f.owner()))
                .contentType(MediaType.APPLICATION_JSON).content(prices())).andExpect(status().isOk());
        assertThat(state(f)).isEqualTo(before);
        assertThat(jdbc.queryForObject("SELECT booking_id FROM show_seats WHERE id=?",UUID.class,selection.getFirst())).isEqualTo(next);
        assertThat(count("bookings",f)).isEqualTo(2);
        assertThat(count("booking_items",f)).isEqualTo(2);
        assertThat(count("booking_allocations",f)).isEqualTo(1);
    }

    @Test
    void anotherCustomerOrAdminCannotCancelAndAnonymousIsRejected() throws Exception {
        var f=fixture("STANDARD"); var c=actor(Role.USER);
        UUID hold=createHold(c,f,UUID.randomUUID(),List.of(f.seats().getFirst()));
        UUID booking=id(confirm(c,hold));
        for(var other:List.of(actor(Role.USER),actor(Role.ADMIN))) {
            assertThat(cancel(other,booking).getResponse().getStatus()).isEqualTo(404);
        }
        mvc.perform(put(cancelPath(booking))).andExpect(status().isUnauthorized());
        assertThat(cancel(c,UUID.randomUUID()).getResponse().getStatus()).isEqualTo(404);
        assertThat(bookingStatus(booking)).isEqualTo("CONFIRMED");
    }

    @Test
    void ownerMayCancelAfterDatabaseRoleChanges() throws Exception {
        var f=fixture("STANDARD"); var c=actor(Role.USER);
        UUID booking=id(confirm(c,createHold(c,f,UUID.randomUUID(),List.of(f.seats().getFirst()))));
        jdbc.update("UPDATE users SET role='ORGANIZER',version=version+1 WHERE id=?",c.id());
        assertThat(cancel(c,booking).getResponse().getStatus()).isEqualTo(200);
    }

    @Test
    void refusesBodyInsteadOfAcceptingPartialSeatsOrRefundAmounts() throws Exception {
        var f=fixture("STANDARD"); var c=actor(Role.USER);
        UUID booking=id(confirm(c,createHold(c,f,UUID.randomUUID(),f.seats().subList(0,2))));
        mvc.perform(put(cancelPath(booking)).header("Authorization",bearer(c))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"refundMinor\":500,\"seatIds\":[]}"))
                .andExpect(status().isBadRequest());
        assertThat(bookingStatus(booking)).isEqualTo("CONFIRMED");
        assertThat(count("booking_allocations",f)).isEqualTo(2);
    }

    @Test
    void exactShowStartRejectsNewCancellationWithoutMutation() throws Exception {
        var f=fixture("STANDARD"); var c=actor(Role.USER);
        UUID booking=id(confirm(c,createHold(c,f,UUID.randomUUID(),List.of(f.seats().getFirst()))));
        current.set(start(f));
        var before=state(f);
        conflict(cancel(c,booking),"BOOKING_CANCELLATION_CLOSED");
        assertThat(state(f)).isEqualTo(before);
    }

    @Test
    void justBeforeShowStartCanCancelEvenAfterOriginalHoldDeadline() throws Exception {
        var f=fixture("STANDARD"); var c=actor(Role.USER);
        UUID booking=id(confirm(c,createHold(c,f,UUID.randomUUID(),List.of(f.seats().getFirst()))));
        current.set(start(f).minus(1,ChronoUnit.MICROS));
        assertThat(cancel(c,booking).getResponse().getStatus()).isEqualTo(200);
        assertThat(bookingStatus(booking)).isEqualTo("CANCELLED");
    }

    @Test
    void validationCrossingStartRejectsOnSecondTimeCheck() throws Exception {
        var f=fixture("STANDARD"); var c=actor(Role.USER);
        UUID booking=id(confirm(c,createHold(c,f,UUID.randomUUID(),List.of(f.seats().getFirst()))));
        var cutoff=start(f); var before=state(f);
        doReturn(cutoff.minus(1,ChronoUnit.MICROS),cutoff).when(time).now();
        conflict(cancel(c,booking),"BOOKING_CANCELLATION_CLOSED");
        assertThat(state(f)).isEqualTo(before);
    }

    @Test
    void timeIsCheckedAfterActualShowLockWait() throws Exception {
        var f=fixture("STANDARD"); var c=actor(Role.USER);
        UUID booking=id(confirm(c,createHold(c,f,UUID.randomUUID(),List.of(f.seats().getFirst()))));
        var pool=Executors.newSingleThreadExecutor();
        try(var connection=dataSource.getConnection()) {
            connection.setAutoCommit(false);
            try {
                try(var statement=connection.prepareStatement("SELECT id FROM shows WHERE id=? FOR UPDATE")) {
                    statement.setObject(1,f.show());
                    try(var rows=statement.executeQuery()) {assertThat(rows.next()).isTrue();}
                }
                var task=pool.submit(() -> cancel(c,booking));
                await().atMost(Duration.ofSeconds(10)).until(() -> jdbc.queryForObject(
                        "SELECT count(*) FROM pg_stat_activity WHERE datname=current_database() "
                                + "AND wait_event_type='Lock' AND query LIKE '%shows%'",Integer.class)>0);
                current.set(start(f));
                connection.commit();
                conflict(task.get(30,TimeUnit.SECONDS),"BOOKING_CANCELLATION_CLOSED");
                assertThat(bookingStatus(booking)).isEqualTo("CONFIRMED");
            } finally {connection.rollback();}
        } finally {pool.shutdownNow();}
    }

    @Test
    void duplicateCancellationRacesReturnOneStableResult() throws Exception {
        var f=fixture("STANDARD"); var c=actor(Role.USER);
        UUID booking=id(confirm(c,createHold(c,f,UUID.randomUUID(),f.seats().subList(0,2))));
        var results=race(() -> cancel(c,booking),() -> cancel(c,booking));
        assertThat(results).extracting(r->r.getResponse().getStatus()).containsOnly(200);
        assertThat((String)value(results.get(0),"$.cancelledAt")).isEqualTo(value(results.get(1),"$.cancelledAt"));
        assertThat(count("booking_allocations",f)).isZero();
        assertThat(count("booking_items",f)).isEqualTo(2);
    }

    @Test
    void cancellationRacingConfirmationRetryNeverRecreatesOldAllocation() throws Exception {
        var f=fixture("STANDARD"); var c=actor(Role.USER);
        UUID hold=createHold(c,f,UUID.randomUUID(),List.of(f.seats().getFirst()));
        UUID booking=id(confirm(c,hold));
        var results=race(() -> cancel(c,booking),() -> confirm(c,hold));
        assertThat(results).extracting(r->r.getResponse().getStatus()).containsOnly(200);
        assertThat(id(results.get(1))).isEqualTo(booking);
        assertThat((String)value(results.get(1),"$.status")).isIn("CONFIRMED","CANCELLED");
        assertThat(bookingStatus(booking)).isEqualTo("CANCELLED");
        assertThat(count("booking_allocations",f)).isZero();
    }

    @Test
    void cancellationRacingNewHoldHasOnlyCoherentOutcomes() throws Exception {
        var f=fixture("STANDARD"); var a=actor(Role.USER); var b=actor(Role.USER);
        var seats=List.of(f.seats().getFirst());
        UUID booking=id(confirm(a,createHold(a,f,UUID.randomUUID(),seats)));
        UUID key=UUID.randomUUID();
        var results=race(() -> cancel(a,booking),() -> holdRequest(b,f,key,seats));
        assertThat(results.get(0).getResponse().getStatus()).isEqualTo(200);
        var newHold=results.get(1);
        if(newHold.getResponse().getStatus()==409) {
            conflict(newHold,"SEATS_UNAVAILABLE");
            newHold=holdRequest(b,f,key,seats);
        }
        assertThat(newHold.getResponse().getStatus()).isEqualTo(201);
        UUID nextHold=id(newHold);
        assertThat(jdbc.queryForObject("SELECT hold_id FROM show_seats WHERE id=?",UUID.class,seats.getFirst())).isEqualTo(nextHold);
        assertThat(bookingStatus(booking)).isEqualTo("CANCELLED");
        assertThat(confirm(b,nextHold).getResponse().getStatus()).isEqualTo(201);
    }

    @Test
    void cancellationRacingExpiryDoesNotUndoCancellation() throws Exception {
        var f=fixture("STANDARD"); var c=actor(Role.USER);
        UUID hold=createHold(c,f,UUID.randomUUID(),List.of(f.seats().getFirst()));
        UUID booking=id(confirm(c,hold));
        current.set(deadline(hold).plusSeconds(1));
        race(() -> cancel(c,booking),() -> {
            holds.expireShow(f.show());
            return mvc.perform(get(holdPath(hold)).header("Authorization",bearer(c))).andReturn();
        });
        assertThat(bookingStatus(booking)).isEqualTo("CANCELLED");
        assertThat(holdStatus(hold)).isEqualTo("CONVERTED");
        assertThat(count("booking_allocations",f)).isZero();
    }

    @Test
    void privateReadRacingCancellationSeesAConsistentLifecycle() throws Exception {
        var f=fixture("STANDARD"); var c=actor(Role.USER);
        UUID booking=id(confirm(c,createHold(c,f,UUID.randomUUID(),List.of(f.seats().getFirst()))));
        var results=race(() -> cancel(c,booking),() -> mvc.perform(get(bookingPath(booking))
                .header("Authorization",bearer(c))).andReturn());
        assertThat(results).extracting(r->r.getResponse().getStatus()).containsOnly(200);
        assertThat((String)value(results.get(1),"$.status")).isIn("CONFIRMED","CANCELLED");
    }

    @Test
    void failureAfterOneActualSeatReleaseRollsBackAllState() throws Exception {
        var f=fixture("STANDARD"); var c=actor(Role.USER);
        UUID booking=id(confirm(c,createHold(c,f,UUID.randomUUID(),f.seats().subList(0,2))));
        var before=state(f); var injected=new AtomicBoolean();
        doAnswer(invocation -> {
            injected.set(jdbc.update("UPDATE show_seats SET status='AVAILABLE',booking_id=NULL WHERE id=?",
                    f.seats().getFirst())==1);
            throw new IllegalStateException("Injected after one real released-seat update");
        }).when(showSeats).flush();
        try {
            assertThatThrownBy(() -> cancel(c,booking)).hasRootCauseInstanceOf(IllegalStateException.class);
        } finally {reset(showSeats);}
        assertThat(injected).isTrue();
        assertThat(state(f)).isEqualTo(before);
        assertThat(cancel(c,booking).getResponse().getStatus()).isEqualTo(200);
    }

    @Test
    void failureAfterLedgerDeletionRollsBackJdbcAndJpaTogether() throws Exception {
        var f=fixture("STANDARD"); var c=actor(Role.USER);
        UUID booking=id(confirm(c,createHold(c,f,UUID.randomUUID(),f.seats().subList(0,2))));
        var before=state(f); var injected=new AtomicBoolean();
        doAnswer(invocation -> {
            int allocated=jdbc.queryForObject("SELECT count(*) FROM booking_allocations WHERE booking_id=?",Integer.class,booking);
            int claims=jdbc.queryForObject("SELECT count(*) FROM show_seats WHERE booking_id=?",Integer.class,booking);
            injected.set(allocated==0&&claims==0);
            throw new IllegalStateException("Injected after real ledger deletion and JPA seat flush");
        }).when(bookingRepository).flush();
        try {
            assertThatThrownBy(() -> cancel(c,booking)).hasRootCauseInstanceOf(IllegalStateException.class);
        } finally {reset(bookingRepository);}
        assertThat(injected).isTrue();
        assertThat(state(f)).isEqualTo(before);
        assertThat(cancel(c,booking).getResponse().getStatus()).isEqualTo(200);
    }

    @Test
    void wrongLedgerDeleteCountRollsBackReleasedSeats() throws Exception {
        var f=fixture("STANDARD"); var c=actor(Role.USER);
        UUID booking=id(confirm(c,createHold(c,f,UUID.randomUUID(),List.of(f.seats().getFirst()))));
        var before=state(f);
        doReturn(0).when(allocations).deleteByBookingId(booking);
        try {conflict(cancel(c,booking),"BOOKING_INCONSISTENT");}
        finally {reset(allocations);}
        assertThat(state(f)).isEqualTo(before);
    }

    @Test
    void corruptTotalOrMissingClaimFailsClosedWithoutReleasingOtherSeats() throws Exception {
        var f=fixture("STANDARD"); var c=actor(Role.USER);
        UUID booking=id(confirm(c,createHold(c,f,UUID.randomUUID(),f.seats().subList(0,2))));
        jdbc.update("UPDATE bookings SET total_minor=total_minor+1 WHERE id=?",booking);
        conflict(cancel(c,booking),"BOOKING_INCONSISTENT");
        jdbc.update("UPDATE bookings SET total_minor=total_minor-1 WHERE id=?",booking);
        jdbc.update("UPDATE show_seats SET status='AVAILABLE',booking_id=NULL WHERE id=?",f.seats().getFirst());
        var before=state(f);
        conflict(cancel(c,booking),"BOOKING_INCONSISTENT");
        assertThat(state(f)).isEqualTo(before);
        assertThat(bookingStatus(booking)).isEqualTo("CONFIRMED");
    }

    @Test
    void cancelledHeaderWithRemainingClaimsIsNotAValidRetry() throws Exception {
        var f=fixture("STANDARD"); var c=actor(Role.USER);
        UUID booking=id(confirm(c,createHold(c,f,UUID.randomUUID(),List.of(f.seats().getFirst()))));
        jdbc.update("UPDATE bookings SET status='CANCELLED',cancelled_at=confirmed_at WHERE id=?",booking);
        conflict(cancel(c,booking),"BOOKING_INCONSISTENT");
        mvc.perform(get(bookingPath(booking)).header("Authorization",bearer(c)))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("BOOKING_INCONSISTENT"));
    }

    @Test
    void backwardsBusinessTimeFailsClosed() throws Exception {
        var f=fixture("STANDARD"); var c=actor(Role.USER);
        UUID booking=id(confirm(c,createHold(c,f,UUID.randomUUID(),List.of(f.seats().getFirst()))));
        current.set(current.get().minus(1,ChronoUnit.MICROS));
        conflict(cancel(c,booking),"BOOKING_INCONSISTENT");
        assertThat(bookingStatus(booking)).isEqualTo("CONFIRMED");
    }

    @Test
    void databaseEnforcesHeaderLifecycleAndClaimAllocationForeignKey() throws Exception {
        var f=fixture("STANDARD"); var c=actor(Role.USER);
        UUID booking=id(confirm(c,createHold(c,f,UUID.randomUUID(),List.of(f.seats().getFirst()))));
        assertThatThrownBy(() -> jdbc.update("UPDATE bookings SET status='CANCELLED' WHERE id=?",booking))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("UPDATE bookings SET cancelled_at=confirmed_at WHERE id=?",booking))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("UPDATE bookings SET status='CANCELLED',cancelled_at=confirmed_at-interval '1 second' WHERE id=?",booking))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("DELETE FROM booking_allocations WHERE booking_id=?",booking))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void serviceProxyRejectsForgedIdentityAndMissingAuthentication() throws Exception {
        var f=fixture("STANDARD"); var a=actor(Role.USER); var b=actor(Role.USER);
        UUID booking=id(confirm(b,createHold(b,f,UUID.randomUUID(),List.of(f.seats().getFirst()))));
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(decoder.decode(a.token()),List.of()));
        assertThatThrownBy(() -> bookings.cancel(booking,b.id())).isInstanceOf(AccessDeniedException.class);
        SecurityContextHolder.clearContext();
        assertThatThrownBy(() -> bookings.cancel(booking,b.id()))
                .hasRootCauseInstanceOf(org.springframework.security.authentication.AuthenticationCredentialsNotFoundException.class);
        assertThat(bookingStatus(booking)).isEqualTo("CONFIRMED");
    }

    private MvcResult cancel(Actor actor,UUID booking) throws Exception {
        return mvc.perform(put(cancelPath(booking)).header("Authorization",bearer(actor))).andReturn();
    }
    private static String cancelPath(UUID id) {return bookingPath(id)+"/cancellation";}
    private String bookingStatus(UUID id) {return jdbc.queryForObject("SELECT status FROM bookings WHERE id=?",String.class,id);}
    private Map<String,Object> state(Fixture f) {
        var result=new LinkedHashMap<String,Object>();
        result.put("bookings",jdbc.queryForList("SELECT * FROM bookings WHERE show_id=? ORDER BY id",f.show()));
        result.put("items",jdbc.queryForList("SELECT * FROM booking_items WHERE show_id=? ORDER BY booking_id,show_seat_id",f.show()));
        result.put("ledger",jdbc.queryForList("SELECT * FROM booking_allocations WHERE show_id=? ORDER BY show_seat_id",f.show()));
        result.put("seats",jdbc.queryForList("SELECT * FROM show_seats WHERE show_id=? ORDER BY id",f.show()));
        return result;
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

