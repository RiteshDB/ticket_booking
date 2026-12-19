package com.ticketing.platform.integration;

import com.ticketing.platform.TestcontainersConfiguration;
import com.ticketing.platform.common.time.DatabaseTime;
import com.ticketing.platform.payment.service.PaymentConflictException;
import com.ticketing.platform.payment.service.PaymentSettlementService;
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
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.*;
import java.util.stream.Collectors;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {"booking.holds.sweeper-enabled=false", "booking.payments.required=true"})
@Import(TestcontainersConfiguration.class)
@AutoConfigureMockMvc
class PaymentRequiredBookingIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired PaymentSettlementService settlement;
    @MockitoSpyBean DatabaseTime time;
    private final List<UUID> accounts = new ArrayList<>();
    private final AtomicReference<Instant> current = new AtomicReference<>();
    private final Instant base = Instant.now().plus(3, ChronoUnit.DAYS).truncatedTo(ChronoUnit.HOURS);
    private int screenNumber;

    @BeforeEach
    void freezeBusinessTime() {
        current.set(Instant.now().truncatedTo(ChronoUnit.MICROS));
        doAnswer(invocation -> current.get()).when(time).now();
    }

    @AfterEach
    void cleanUp() {
        SecurityContextHolder.clearContext();
        for (UUID id : accounts) {
            jdbc.update("DELETE FROM payments WHERE customer_id = ?", id);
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
    void confirmationNeedsASucceededPaymentForThatHold() throws Exception {
        var f = fixture(); var c = actor(Role.USER);
        UUID hold = hold(c, f, f.seats().subList(0, 2));
        conflict(confirm(c, hold), "PAYMENT_REQUIRED");
        UUID pending = payOk(c, hold);
        conflict(confirm(c, hold), "PAYMENT_REQUIRED");
        settlement.fail(pending, "CARD_DECLINED");
        conflict(confirm(c, hold), "PAYMENT_REQUIRED");
        UUID cancelled = payOk(c, hold);
        cancelPayment(c, cancelled);
        conflict(confirm(c, hold), "PAYMENT_REQUIRED");
        assertThat(jdbc.queryForObject("SELECT status FROM seat_holds WHERE id = ?", String.class, hold)).isEqualTo("ACTIVE");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM bookings WHERE hold_id = ?", Integer.class, hold)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM show_seats WHERE hold_id = ? AND status = 'HELD'",
                Integer.class, hold)).isEqualTo(2);
    }

    @Test
    void succeededPaymentUnlocksOnlyItsOwnHoldAndReplayStillWorks() throws Exception {
        var f = fixture(); var c = actor(Role.USER);
        UUID paid = hold(c, f, f.seats().subList(0, 2));
        UUID unpaid = hold(c, f, f.seats().subList(2, 3));
        UUID payment = payOk(c, paid);
        settlement.succeed(payment);
        conflict(confirm(c, unpaid), "PAYMENT_REQUIRED");
        var booking = confirm(c, paid);
        assertThat(booking.getResponse().getStatus()).isEqualTo(201);
        assertThat(field(booking, "$.totalMinor")).isEqualTo("50000");
        var replay = confirm(c, paid);
        assertThat(replay.getResponse().getStatus()).isEqualTo(200);
        assertThat(id(replay)).isEqualTo(id(booking));
        assertThat(dbStatus(payment)).isEqualTo("SUCCEEDED");
        // Cancelling the booking does not touch the payment; refunds are a later step.
        assertThat(mvc.perform(put("/api/v1/bookings/" + id(booking) + "/cancellation")
                .header("Authorization", auth(c))).andReturn().getResponse().getStatus()).isEqualTo(200);
        assertThat(dbStatus(payment)).isEqualTo("SUCCEEDED");
    }

    private MvcResult pay(Actor customer, UUID hold, UUID key) throws Exception {
        return mvc.perform(post("/api/v1/holds/" + hold + "/payments").header("Authorization", auth(customer))
                .contentType(MediaType.APPLICATION_JSON).content("{\"requestId\":\"" + key + "\"}")).andReturn();
    }

    private UUID payOk(Actor customer, UUID hold) throws Exception {
        var result = pay(customer, hold, UUID.randomUUID());
        assertThat(result.getResponse().getStatus()).isEqualTo(201);
        return id(result);
    }

    private MvcResult getPayment(Actor customer, UUID payment) throws Exception {
        return mvc.perform(get("/api/v1/payments/" + payment).header("Authorization", auth(customer))).andReturn();
    }

    private MvcResult cancelPayment(Actor customer, UUID payment) throws Exception {
        return mvc.perform(put("/api/v1/payments/" + payment + "/cancellation")
                .header("Authorization", auth(customer))).andReturn();
    }

    private MvcResult confirm(Actor customer, UUID hold) throws Exception {
        return mvc.perform(put("/api/v1/holds/" + hold + "/booking").header("Authorization", auth(customer))).andReturn();
    }

    private static void conflict(MvcResult result, String code) throws Exception {
        assertThat(result.getResponse().getStatus()).isEqualTo(409);
        assertThat((String) JsonPath.read(result.getResponse().getContentAsString(), "$.code")).isEqualTo(code);
    }

    private static String field(MvcResult result, String path) throws Exception {
        Object value = JsonPath.read(result.getResponse().getContentAsString(), path);
        return value == null ? null : value.toString();
    }

    private static void code(Runnable action, String expected) {
        assertThatThrownBy(action::run).isInstanceOf(PaymentConflictException.class)
                .extracting(e -> ((PaymentConflictException) e).getCode()).isEqualTo(expected);
    }

    private String dbStatus(UUID payment) {
        return jdbc.queryForObject("SELECT status FROM payments WHERE id = ?", String.class, payment);
    }

    private int paymentCount(UUID hold) {
        return jdbc.queryForObject("SELECT count(*) FROM payments WHERE hold_id = ?", Integer.class, hold);
    }

    private Instant holdDeadline(UUID hold) {
        return jdbc.queryForObject("SELECT expires_at FROM seat_holds WHERE id = ?", java.sql.Timestamp.class, hold).toInstant();
    }

    private static String auth(Actor actor) { return "Bearer " + actor.token(); }

    private Fixture fixture() throws Exception {
        return showWithSeats(organizer("City-" + UUID.randomUUID()), "Pay", "MOVIE", "English", base.plusSeconds(86400), true);
    }

    private UUID hold(Actor customer, Fixture f, List<UUID> seats) throws Exception {
        String ids = seats.stream().map(id -> "\"" + id + "\"").collect(Collectors.joining(","));
        var result = mvc.perform(post("/api/v1/shows/" + f.show() + "/holds")
                .header("Authorization", "Bearer " + customer.token()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"requestId\":\"" + UUID.randomUUID() + "\",\"showSeatIds\":[" + ids + "]}")).andReturn();
        assertThat(result.getResponse().getStatus()).isEqualTo(201);
        return id(result);
    }

    private Owner organizer(String city) throws Exception {
        var account = actor(Role.ORGANIZER);
        UUID venue = id(mvc.perform(post("/api/v1/venues").header("Authorization", "Bearer " + account.token())
                .contentType(MediaType.APPLICATION_JSON).content("""
                    {"name":"Demo","city":"%s","address":"Demo Road","timeZone":"Asia/Kolkata"}
                    """.formatted(city))).andExpect(status().isCreated()).andReturn());
        return new Owner(account, venue, city);
    }

    private Fixture showWithSeats(Owner owner, String title, Instant start) throws Exception {
        return showWithSeats(owner, title, "MOVIE", "English", start, true);
    }

    private Fixture showWithSeats(Owner owner, String title, String type, String language, Instant start, boolean initialize) throws Exception {
        String auth = "Bearer " + owner.account().token();
        UUID screen = id(mvc.perform(post("/api/v1/venues/" + owner.venue() + "/screens").header("Authorization", auth)
                .contentType(MediaType.APPLICATION_JSON).content("""
                    {"name":"Screen %d","rows":2,"seatsPerRow":3,"seatType":"STANDARD"}
                    """.formatted(++screenNumber))).andExpect(status().isCreated()).andReturn());
        UUID event = id(mvc.perform(post("/api/v1/events").header("Authorization", auth)
                .contentType(MediaType.APPLICATION_JSON).content("""
                    {"title":"%s","eventType":"%s","language":"%s","durationMinutes":120}
                    """.formatted(title, type, language))).andExpect(status().isCreated()).andReturn());
        var startsAt = OffsetDateTime.ofInstant(start.truncatedTo(ChronoUnit.SECONDS), ZoneOffset.UTC);
        UUID show = id(mvc.perform(post("/api/v1/venues/" + owner.venue() + "/screens/" + screen + "/shows")
                .header("Authorization", auth).contentType(MediaType.APPLICATION_JSON).content("""
                    {"eventId":"%s","startsAt":"%s","turnaroundMinutes":15}
                    """.formatted(event, startsAt))).andExpect(status().isCreated()).andReturn());
        if (!initialize) return new Fixture(show, List.of());
        String map = "/api/v1/venues/" + owner.venue() + "/screens/" + screen + "/shows/" + show + "/seats";
        String initialized = mvc.perform(put(map).header("Authorization", auth).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"standardPriceMinor\":25000,\"premiumPriceMinor\":50000,\"currency\":\"INR\"}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        List<String> seats = JsonPath.read(initialized, "$.seats[*].id");
        return new Fixture(show, seats.stream().map(UUID::fromString).toList());
    }

    private Actor actor(Role role) throws Exception {
        String credentials = """
                {"email":"payment-%s@example.com","password":"a-long-demo-password","fullName":"Demo"}
                """.formatted(UUID.randomUUID());
        UUID id = id(mvc.perform(post("/api/v1/auth/register").contentType(MediaType.APPLICATION_JSON)
                .content(credentials)).andExpect(status().isCreated()).andReturn());
        accounts.add(id);
        if (role != Role.USER) jdbc.update("UPDATE users SET role=?,version=version+1 WHERE id=?", role.name(), id);
        String login = mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content(credentials)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return new Actor(id, JsonPath.read(login, "$.accessToken"));
    }

    private static UUID id(MvcResult r) throws Exception {
        return UUID.fromString(JsonPath.read(r.getResponse().getContentAsString(), "$.id"));
    }

    private record Actor(UUID id, String token) {}
    private record Owner(Actor account, UUID venue, String city) {}
    private record Fixture(UUID show, List<UUID> seats) {}
}
