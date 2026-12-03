package com.ticketing.platform.integration;

import com.ticketing.platform.TestcontainersConfiguration;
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
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.context.SecurityContextHolder;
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
class RebookingFlowIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired SeatHoldService holds;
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
    void newCustomerGetsNewHoldAndBookingWhileInventoryIdsAndOldHistoryStayUnchanged() throws Exception {
        var old=released("STANDARD",2); var f=old.fixture(); var buyer=actor(Role.USER);
        var original=history(old.booking(),old.hold());
        var originalIds=jdbc.queryForList("SELECT id FROM show_seats WHERE show_id=? ORDER BY id",UUID.class,f.show());
        UUID nextHold=createHold(buyer,f,UUID.randomUUID(),old.seats());
        assertThat(nextHold).isNotEqualTo(old.hold());
        var result=confirm(buyer,nextHold);
        assertThat(result.getResponse().getStatus()).isEqualTo(201);
        UUID next=id(result);
        assertThat(next).isNotEqualTo(old.booking());
        assertThat((String)value(result,"$.holdId")).isEqualTo(nextHold.toString());
        assertThat((Integer)value(result,"$.totalMinor")).isEqualTo(50000);
        assertThat((String)value(result,"$.currency")).isEqualTo("INR");
        assertThat((List<String>)value(result,"$.seats[*].showSeatId"))
                .containsExactlyInAnyOrderElementsOf(old.seats().stream().map(UUID::toString).toList());
        assertThat(jdbc.queryForObject("SELECT customer_id FROM bookings WHERE id=?",UUID.class,next)).isEqualTo(buyer.id());
        assertThat(jdbc.queryForList("SELECT id FROM show_seats WHERE show_id=? ORDER BY id",UUID.class,f.show())).isEqualTo(originalIds);
        assertThat(history(old.booking(),old.hold())).isEqualTo(original);
        assertThat(count("bookings",f)).isEqualTo(2);
        assertThat(count("booking_items",f)).isEqualTo(4);
        assertThat(count("booking_allocations",f)).isEqualTo(2);
        assertCurrentBooking(old.seats(),next);
        mvc.perform(get(f.map())).andExpect(status().isOk())
                .andExpect(jsonPath("$.availableSeats").value(4))
                .andExpect(jsonPath("$.seats[0].status").value("BOOKED"));
    }

    @Test
    void newCustomerCannotHoldTheSeatsBeforeOriginalCancellationCommits() throws Exception {
        var f=fixture("STANDARD"); var original=actor(Role.USER); var buyer=actor(Role.USER);
        var selection=f.seats().subList(0,2);
        UUID oldHold=createHold(original,f,UUID.randomUUID(),selection);
        UUID oldBooking=id(confirm(original,oldHold));
        var before=state(f);
        conflict(holdRequest(buyer,f,UUID.randomUUID(),selection),"SEATS_UNAVAILABLE");
        assertThat(state(f)).isEqualTo(before);
        assertCurrentBooking(selection,oldBooking);
        assertThat(cancel(original,oldBooking).getResponse().getStatus()).isEqualTo(200);
        UUID next=createHold(buyer,f,UUID.randomUUID(),selection);
        assertThat(confirm(buyer,next).getResponse().getStatus()).isEqualTo(201);
    }

    @Test
    void competingBuyersCannotBothHoldOrBookTheReleasedSelection() throws Exception {
        var old=released("STANDARD",2); var f=old.fixture();
        var first=actor(Role.USER); var second=actor(Role.USER);
        var results=race(() -> holdRequest(first,f,UUID.randomUUID(),old.seats()),
                () -> holdRequest(second,f,UUID.randomUUID(),old.seats()));
        assertThat(results).extracting(r->r.getResponse().getStatus()).containsExactlyInAnyOrder(201,409);
        int winnerIndex=results.getFirst().getResponse().getStatus()==201?0:1;
        var winner=winnerIndex==0?first:second; var loser=winnerIndex==0?second:first;
        conflict(results.get(1-winnerIndex),"SEATS_UNAVAILABLE");
        UUID nextHold=id(results.get(winnerIndex));
        var booked=confirm(winner,nextHold);
        assertThat(booked.getResponse().getStatus()).isEqualTo(201);
        assertCurrentBooking(old.seats(),id(booked));
        conflict(holdRequest(loser,f,UUID.randomUUID(),old.seats()),"SEATS_UNAVAILABLE");
        assertThat(count("bookings",f)).isEqualTo(2);
        assertThat(count("booking_allocations",f)).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM seat_holds WHERE show_id=? AND customer_id=?",
                Integer.class,f.show(),loser.id())).isZero();
    }

    @Test
    void multiSeatRebookingDoesNotPartiallyHoldWhenOneSeatHasBeenTaken() throws Exception {
        var old=released("STANDARD",2); var f=old.fixture();
        var buyer=actor(Role.USER); var competitor=actor(Role.USER);
        UUID competingHold=createHold(competitor,f,UUID.randomUUID(),List.of(old.seats().get(1)));
        var before=state(f);
        conflict(holdRequest(buyer,f,UUID.randomUUID(),old.seats()),"SEATS_UNAVAILABLE");
        assertThat(state(f)).isEqualTo(before);
        assertThat(jdbc.queryForObject("SELECT status FROM show_seats WHERE id=?",String.class,old.seats().getFirst()))
                .isEqualTo("AVAILABLE");
        assertThat(jdbc.queryForObject("SELECT hold_id FROM show_seats WHERE id=?",UUID.class,old.seats().get(1)))
                .isEqualTo(competingHold);
        UUID availableOnly=createHold(buyer,f,UUID.randomUUID(),List.of(old.seats().getFirst()));
        assertThat(confirm(buyer,availableOnly).getResponse().getStatus()).isEqualTo(201);
    }

    @Test
    void expiredReplacementHoldCanBeReclaimedWithoutResurrectingEitherOldOwner() throws Exception {
        var old=released("STANDARD",2); var f=old.fixture();
        var buyer=actor(Role.USER); var nextBuyer=actor(Role.USER);
        var original=history(old.booking(),old.hold());
        UUID expired=createHold(buyer,f,UUID.randomUUID(),old.seats());
        current.set(deadline(expired)); // Equality is expired, even before cleanup persists.
        mvc.perform(get(f.map())).andExpect(jsonPath("$.seats[0].status").value("AVAILABLE"));
        UUID nextHold=createHold(nextBuyer,f,UUID.randomUUID(),old.seats());
        conflict(confirm(buyer,expired),"HOLD_EXPIRED");
        assertThat(holdStatus(expired)).isEqualTo("EXPIRED");
        UUID nextBooking=id(confirm(nextBuyer,nextHold));
        assertCurrentBooking(old.seats(),nextBooking);
        assertThat(cancel(old.customer(),old.booking()).getResponse().getStatus()).isEqualTo(200);
        assertThat(history(old.booking(),old.hold())).isEqualTo(original);
        assertCurrentBooking(old.seats(),nextBooking);
        assertThat(count("bookings",f)).isEqualTo(2);
    }

    @Test
    void releasedReplacementHoldCanBeBookedByAThirdCustomer() throws Exception {
        var old=released("STANDARD",1); var f=old.fixture();
        var buyer=actor(Role.USER); var nextBuyer=actor(Role.USER);
        UUID released=createHold(buyer,f,UUID.randomUUID(),old.seats());
        mvc.perform(delete(holdPath(released)).header("Authorization",bearer(buyer)))
                .andExpect(status().isNoContent());
        UUID nextHold=createHold(nextBuyer,f,UUID.randomUUID(),old.seats());
        conflict(confirm(buyer,released),"HOLD_NOT_ACTIVE");
        UUID nextBooking=id(confirm(nextBuyer,nextHold));
        assertCurrentBooking(old.seats(),nextBooking);
        assertThat(holdStatus(released)).isEqualTo("RELEASED");
        assertThat(count("bookings",f)).isEqualTo(2);
    }

    @Test
    void requestIdIsScopedToCustomerAndRetriesDoNotCreateAnotherReplacement() throws Exception {
        var old=released("STANDARD",2); var f=old.fixture(); var buyer=actor(Role.USER);
        // Deliberate collision across customers: the scope includes customer ID.
        UUID nextHold=createHold(buyer,f,old.requestId(),old.seats());
        assertThat(nextHold).isNotEqualTo(old.hold());
        Instant expiry=deadline(nextHold);
        current.set(current.get().plusSeconds(10));
        var retry=holdRequest(buyer,f,old.requestId(),old.seats().reversed());
        assertThat(retry.getResponse().getStatus()).isEqualTo(200);
        assertThat(id(retry)).isEqualTo(nextHold);
        assertThat(deadline(nextHold)).isEqualTo(expiry);
        conflict(holdRequest(buyer,f,old.requestId(),List.of(old.seats().getFirst())),"HOLD_REQUEST_REUSED");
        var first=confirm(buyer,nextHold);
        assertThat(first.getResponse().getStatus()).isEqualTo(201);
        var before=state(f);
        var again=confirm(buyer,nextHold);
        assertThat(again.getResponse().getStatus()).isEqualTo(200);
        assertThat(id(again)).isEqualTo(id(first));
        assertThat((String)value(again,"$.confirmedAt")).isEqualTo(value(first,"$.confirmedAt"));
        var holdAgain=holdRequest(buyer,f,old.requestId(),old.seats());
        assertThat(holdAgain.getResponse().getStatus()).isEqualTo(200);
        assertThat((String)value(holdAgain,"$.status")).isEqualTo("CONVERTED");
        assertThat(state(f)).isEqualTo(before);
    }

    @Test
    void formerOwnerCannotConfirmReadReleaseOrCancelTheNewOwnersResources() throws Exception {
        var old=released("STANDARD",1); var f=old.fixture(); var buyer=actor(Role.USER);
        UUID nextHold=createHold(buyer,f,UUID.randomUUID(),old.seats());
        var before=state(f);
        assertThat(confirm(old.customer(),nextHold).getResponse().getStatus()).isEqualTo(404);
        mvc.perform(get(holdPath(nextHold)).header("Authorization",bearer(old.customer())))
                .andExpect(status().isNotFound());
        mvc.perform(delete(holdPath(nextHold)).header("Authorization",bearer(old.customer())))
                .andExpect(status().isNotFound());
        assertThat(state(f)).isEqualTo(before);
        UUID next=id(confirm(buyer,nextHold));
        before=state(f);
        mvc.perform(get(bookingPath(next)).header("Authorization",bearer(old.customer())))
                .andExpect(status().isNotFound());
        assertThat(cancel(old.customer(),next).getResponse().getStatus()).isEqualTo(404);
        mvc.perform(get(bookingPath(old.booking())).header("Authorization",bearer(buyer)))
                .andExpect(status().isNotFound());
        assertThat(state(f)).isEqualTo(before);
    }

    @Test
    void staleOldRequestsAndMaintenanceCannotChangeTheNewHoldOrBooking() throws Exception {
        var old=released("STANDARD",2); var f=old.fixture(); var buyer=actor(Role.USER);
        var competitor=actor(Role.USER);
        UUID nextHold=createHold(buyer,f,UUID.randomUUID(),old.seats());
        var before=state(f);
        oldRetries(old);
        holds.expireShow(f.show());
        mvc.perform(put(f.map()).header("Authorization",bearer(f.owner()))
                .contentType(MediaType.APPLICATION_JSON).content(prices())).andExpect(status().isOk());
        conflict(holdRequest(competitor,f,UUID.randomUUID(),old.seats()),"SEATS_UNAVAILABLE");
        assertThat(state(f)).isEqualTo(before);
        UUID next=id(confirm(buyer,nextHold));
        current.set(current.get().plusSeconds(600)); // Past both converted holds' old deadlines.
        before=state(f);
        oldRetries(old);
        holds.expireShow(f.show());
        mvc.perform(put(f.map()).header("Authorization",bearer(f.owner()))
                .contentType(MediaType.APPLICATION_JSON).content(prices())).andExpect(status().isOk());
        assertThat(state(f)).isEqualTo(before);
        assertCurrentBooking(old.seats(),next);
        var publicMap=mvc.perform(get(f.map())).andExpect(status().isOk()).andReturn();
        assertThat(publicMap.getResponse().getContentAsString()).doesNotContain(
                "holdId","bookingId","customerId",buyer.id().toString(),next.toString());
    }

    @Test
    void failedReplacementConfirmationRollsBackNewRowsAndKeepsCancelledHistory() throws Exception {
        var old=released("STANDARD",2); var f=old.fixture(); var buyer=actor(Role.USER);
        UUID nextHold=createHold(buyer,f,UUID.randomUUID(),old.seats());
        var before=state(f); var injected=new AtomicBoolean();
        doAnswer(invocation -> {
            int changed=jdbc.update("UPDATE show_seats SET status='BOOKED',"
                    +"booking_id=(SELECT id FROM bookings WHERE hold_id=?),hold_id=NULL,hold_expires_at=NULL "
                    +"WHERE id=?",nextHold,old.seats().getFirst());
            injected.set(changed==1);
            throw new IllegalStateException("Injected after actual replacement claim update");
        }).when(showSeats).flush();
        try {
            assertThatThrownBy(() -> confirm(buyer,nextHold)).hasRootCauseInstanceOf(IllegalStateException.class);
        } finally {reset(showSeats);}
        assertThat(injected).isTrue();
        assertThat(state(f)).isEqualTo(before);
        assertThat(count("bookings",f)).isEqualTo(1); // Only the original CANCELLED header.
        assertThat(count("booking_allocations",f)).isZero();
        assertThat(holdStatus(nextHold)).isEqualTo("ACTIVE");
        var result=confirm(buyer,nextHold);
        assertThat(result.getResponse().getStatus()).isEqualTo(201);
        assertCurrentBooking(old.seats(),id(result));
    }

    @Test
    void severalResalesKeepAllPriceSnapshotsButOnlyOneCurrentAllocationPerSeat() throws Exception {
        var old=released("PREMIUM",2); var f=old.fixture();
        var second=actor(Role.USER); var third=actor(Role.USER);
        var firstHistory=history(old.booking(),old.hold());
        UUID secondHold=createHold(second,f,UUID.randomUUID(),old.seats());
        var secondResult=confirm(second,secondHold);
        assertThat((Integer)value(secondResult,"$.totalMinor")).isEqualTo(100000);
        UUID secondBooking=id(secondResult);
        assertThat(cancel(second,secondBooking).getResponse().getStatus()).isEqualTo(200);
        var secondHistory=history(secondBooking,secondHold);
        UUID thirdHold=createHold(third,f,UUID.randomUUID(),old.seats());
        var thirdResult=confirm(third,thirdHold);
        assertThat(thirdResult.getResponse().getStatus()).isEqualTo(201);
        assertThat((Integer)value(thirdResult,"$.totalMinor")).isEqualTo(100000);
        UUID thirdBooking=id(thirdResult);
        assertThat((String)value(confirm(second,secondHold),"$.status")).isEqualTo("CANCELLED");
        assertThat(cancel(second,secondBooking).getResponse().getStatus()).isEqualTo(200);
        oldRetries(old);
        assertThat(history(old.booking(),old.hold())).isEqualTo(firstHistory);
        assertThat(history(secondBooking,secondHold)).isEqualTo(secondHistory);
        assertThat(count("bookings",f)).isEqualTo(3);
        assertThat(count("booking_items",f)).isEqualTo(6);
        assertThat(count("booking_allocations",f)).isEqualTo(2);
        assertCurrentBooking(old.seats(),thirdBooking);
        assertThat(jdbc.queryForList("SELECT price_minor FROM booking_items WHERE show_id=?",Long.class,f.show()))
                .containsOnly(50000L);
    }

    @Test
    void rebookingStillHonoursShowStartAndDoesNotReceiveAGuaranteedFiveMinutes() throws Exception {
        var f=fixture("STANDARD"); var first=actor(Role.USER); var buyer=actor(Role.USER);
        var third=actor(Role.USER); var selection=List.of(f.seats().getFirst());
        UUID originalHold=createHold(first,f,UUID.randomUUID(),selection);
        UUID originalBooking=id(confirm(first,originalHold));
        current.set(start(f).minusSeconds(90));
        assertThat(cancel(first,originalBooking).getResponse().getStatus()).isEqualTo(200);
        UUID nextHold=createHold(buyer,f,UUID.randomUUID(),selection);
        assertThat(deadline(nextHold)).isEqualTo(start(f));
        current.set(start(f));
        conflict(confirm(buyer,nextHold),"HOLD_EXPIRED");
        conflict(holdRequest(third,f,UUID.randomUUID(),selection),"SHOW_ALREADY_STARTED");
        holds.expireShow(f.show());
        assertThat(holdStatus(nextHold)).isEqualTo("EXPIRED");
        assertThat(count("bookings",f)).isEqualTo(1);
        assertThat(count("booking_allocations",f)).isZero();
        assertThat(jdbc.queryForObject("SELECT status FROM bookings WHERE id=?",String.class,originalBooking))
                .isEqualTo("CANCELLED");
    }

    private Released released(String type,int seatCount) throws Exception {
        var f=fixture(type); var customer=actor(Role.USER); var selected=f.seats().subList(0,seatCount);
        UUID key=UUID.randomUUID(),hold=createHold(customer,f,key,selected);
        var booking=confirm(customer,hold);
        assertThat(booking.getResponse().getStatus()).isEqualTo(201);
        UUID id=id(booking);
        assertThat(cancel(customer,id).getResponse().getStatus()).isEqualTo(200);
        return new Released(f,customer,key,hold,id,selected);
    }

    private void oldRetries(Released old) throws Exception {
        var cancellation=cancel(old.customer(),old.booking());
        assertThat(cancellation.getResponse().getStatus()).isEqualTo(200);
        var confirmation=confirm(old.customer(),old.hold());
        assertThat(confirmation.getResponse().getStatus()).isEqualTo(200);
        assertThat(id(confirmation)).isEqualTo(old.booking());
        assertThat((String)value(confirmation,"$.status")).isEqualTo("CANCELLED");
        var hold=holdRequest(old.customer(),old.fixture(),old.requestId(),old.seats());
        assertThat(hold.getResponse().getStatus()).isEqualTo(200);
        assertThat(id(hold)).isEqualTo(old.hold());
        assertThat((String)value(hold,"$.status")).isEqualTo("CONVERTED");
        mvc.perform(delete(holdPath(old.hold())).header("Authorization",bearer(old.customer())))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("HOLD_ALREADY_CONVERTED"));
        mvc.perform(get(bookingPath(old.booking())).header("Authorization",bearer(old.customer())))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("CANCELLED"));
    }

    private MvcResult cancel(Actor customer,UUID booking) throws Exception {
        return mvc.perform(put(bookingPath(booking)+"/cancellation")
                .header("Authorization",bearer(customer))).andReturn();
    }

    private void assertCurrentBooking(List<UUID> selected,UUID booking) {
        for(var seat:selected) {
            assertThat(jdbc.queryForObject("SELECT booking_id FROM show_seats WHERE id=?",UUID.class,seat)).isEqualTo(booking);
            assertThat(jdbc.queryForObject("SELECT booking_id FROM booking_allocations WHERE show_seat_id=?",UUID.class,seat)).isEqualTo(booking);
            assertThat(jdbc.queryForObject("SELECT status FROM show_seats WHERE id=?",String.class,seat)).isEqualTo("BOOKED");
        }
    }

    private Map<String,Object> history(UUID booking,UUID hold) {
        var result=new LinkedHashMap<String,Object>();
        result.put("booking",jdbc.queryForList("SELECT * FROM bookings WHERE id=?",booking));
        result.put("items",jdbc.queryForList("SELECT * FROM booking_items WHERE booking_id=? ORDER BY show_seat_id",booking));
        result.put("hold",jdbc.queryForList("SELECT * FROM seat_holds WHERE id=?",hold));
        result.put("holdItems",jdbc.queryForList("SELECT * FROM seat_hold_items WHERE hold_id=? ORDER BY show_seat_id",hold));
        return result;
    }

    private Map<String,Object> state(Fixture f) {
        var result=new LinkedHashMap<String,Object>();
        result.put("bookings",jdbc.queryForList("SELECT * FROM bookings WHERE show_id=? ORDER BY id",f.show()));
        result.put("items",jdbc.queryForList("SELECT * FROM booking_items WHERE show_id=? ORDER BY booking_id,show_seat_id",f.show()));
        result.put("ledger",jdbc.queryForList("SELECT * FROM booking_allocations WHERE show_id=? ORDER BY show_seat_id",f.show()));
        result.put("seats",jdbc.queryForList("SELECT * FROM show_seats WHERE show_id=? ORDER BY id",f.show()));
        result.put("holds",jdbc.queryForList("SELECT * FROM seat_holds WHERE show_id=? ORDER BY id",f.show()));
        result.put("holdItems",jdbc.queryForList("SELECT * FROM seat_hold_items WHERE show_id=? ORDER BY hold_id,show_seat_id",f.show()));
        return result;
    }

    private record Released(Fixture fixture,Actor customer,UUID requestId,UUID hold,UUID booking,List<UUID> seats) {}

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

