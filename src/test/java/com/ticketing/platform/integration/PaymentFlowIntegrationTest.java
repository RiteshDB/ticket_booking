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

@SpringBootTest(properties = {"booking.holds.sweeper-enabled=false"})
@Import(TestcontainersConfiguration.class)
@AutoConfigureMockMvc
class PaymentFlowIntegrationTest {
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
    void createsPendingPaymentFromTheHoldAndReplaysIdempotently() throws Exception {
        var f = fixture(); var c = actor(Role.USER);
        UUID hold = hold(c, f, f.seats().subList(0, 2));
        UUID key = UUID.randomUUID();
        var first = mvc.perform(post("/api/v1/holds/" + hold + "/payments").header("Authorization", auth(c))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"requestId\":\"" + key + "\",\"amountMinor\":1,\"currency\":\"USD\",\"status\":\"SUCCEEDED\"}"))
                .andReturn();
        assertThat(first.getResponse().getStatus()).isEqualTo(201);
        UUID id = id(first);
        assertThat(field(first, "$.status")).isEqualTo("PENDING");
        assertThat(field(first, "$.amountMinor")).isEqualTo("50000");
        assertThat(field(first, "$.currency")).isEqualTo("INR");
        assertThat(field(first, "$.holdId")).isEqualTo(hold.toString());
        assertThat(Instant.parse(field(first, "$.expiresAt"))).isEqualTo(holdDeadline(hold));
        assertThat(first.getResponse().getHeader("Location")).isEqualTo("/api/v1/payments/" + id);
        assertThat(first.getResponse().getHeader("Cache-Control")).contains("no-store");
        var replay = pay(c, hold, key);
        assertThat(replay.getResponse().getStatus()).isEqualTo(200);
        assertThat(id(replay)).isEqualTo(id);
        assertThat(paymentCount(hold)).isEqualTo(1);
        assertThat(field(getPayment(c, id), "$.status")).isEqualTo("PENDING");
    }

    @Test
    void requestKeyAndLivePaymentConflictsAreReported() throws Exception {
        var f = fixture(); var c = actor(Role.USER);
        UUID first = hold(c, f, f.seats().subList(0, 1));
        UUID second = hold(c, f, f.seats().subList(1, 2));
        UUID key = UUID.randomUUID();
        assertThat(pay(c, first, key).getResponse().getStatus()).isEqualTo(201);
        conflict(pay(c, second, key), "PAYMENT_REQUEST_REUSED");
        conflict(pay(c, first, UUID.randomUUID()), "PAYMENT_ALREADY_PENDING");
        assertThat(paymentCount(first)).isEqualTo(1);
        assertThat(paymentCount(second)).isZero();
    }

    @Test
    void otherAccountsAndAnonymousCallersCannotSeeOrTouchAPayment() throws Exception {
        var f = fixture(); var owner = actor(Role.USER); var other = actor(Role.USER);
        UUID hold = hold(owner, f, f.seats().subList(0, 1));
        UUID payment = payOk(owner, hold);
        assertThat(pay(other, hold, UUID.randomUUID()).getResponse().getStatus()).isEqualTo(404);
        assertThat(getPayment(other, payment).getResponse().getStatus()).isEqualTo(404);
        assertThat(cancelPayment(other, payment).getResponse().getStatus()).isEqualTo(404);
        mvc.perform(post("/api/v1/holds/" + hold + "/payments").contentType(MediaType.APPLICATION_JSON)
                .content("{\"requestId\":\"" + UUID.randomUUID() + "\"}")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/payments/" + payment)).andExpect(status().isUnauthorized());
        mvc.perform(put("/api/v1/payments/" + payment + "/cancellation")).andExpect(status().isUnauthorized());
        assertThat(dbStatus(payment)).isEqualTo("PENDING");
    }

    @Test
    void cancellationIsIdempotentAllowsARetryAndStopsAfterSuccess() throws Exception {
        var f = fixture(); var c = actor(Role.USER);
        UUID hold = hold(c, f, f.seats().subList(0, 1));
        UUID first = payOk(c, hold);
        var cancelled = cancelPayment(c, first);
        assertThat(cancelled.getResponse().getStatus()).isEqualTo(200);
        assertThat(field(cancelled, "$.status")).isEqualTo("CANCELLED");
        assertThat(field(cancelled, "$.completedAt")).isNotNull();
        assertThat(field(cancelPayment(c, first), "$.status")).isEqualTo("CANCELLED");
        UUID retry = payOk(c, hold);
        assertThat(retry).isNotEqualTo(first);
        assertThat(paymentCount(hold)).isEqualTo(2);
        settlement.succeed(retry);
        conflict(cancelPayment(c, retry), "PAYMENT_NOT_CANCELLABLE");
        conflict(pay(c, hold, UUID.randomUUID()), "PAYMENT_ALREADY_SUCCEEDED");
        assertThat(dbStatus(first)).isEqualTo("CANCELLED");
    }

    @Test
    void successIsRecordedOnceAndBlocksFurtherAttempts() throws Exception {
        var f = fixture(); var c = actor(Role.USER);
        UUID hold = hold(c, f, f.seats().subList(0, 2));
        UUID key = UUID.randomUUID();
        UUID payment = id(pay(c, hold, key));
        var done = settlement.succeed(payment);
        assertThat(done.status().name()).isEqualTo("SUCCEEDED");
        assertThat(settlement.succeed(payment).completedAt()).isEqualTo(done.completedAt());
        code(() -> settlement.fail(payment, "CARD_DECLINED"), "PAYMENT_NOT_PENDING");
        conflict(pay(c, hold, UUID.randomUUID()), "PAYMENT_ALREADY_SUCCEEDED");
        var replay = pay(c, hold, key);
        assertThat(replay.getResponse().getStatus()).isEqualTo(200);
        assertThat(field(replay, "$.status")).isEqualTo("SUCCEEDED");
        assertThat(field(getPayment(c, payment), "$.completedAt")).isNotNull();
        assertThat(dbStatus(payment)).isEqualTo("SUCCEEDED");
    }

    @Test
    void failureIsRecordedAndTheCustomerMayTryAgain() throws Exception {
        var f = fixture(); var c = actor(Role.USER);
        UUID hold = hold(c, f, f.seats().subList(0, 1));
        UUID payment = payOk(c, hold);
        assertThatThrownBy(() -> settlement.fail(payment, "bad")).isInstanceOf(IllegalArgumentException.class);
        assertThat(dbStatus(payment)).isEqualTo("PENDING");
        assertThat(settlement.fail(payment, "CARD_DECLINED").failureCode()).isEqualTo("CARD_DECLINED");
        assertThat(settlement.fail(payment, "CARD_DECLINED").status().name()).isEqualTo("FAILED");
        code(() -> settlement.fail(payment, "OTHER_REASON"), "PAYMENT_NOT_PENDING");
        code(() -> settlement.succeed(payment), "PAYMENT_NOT_PENDING");
        assertThat(field(getPayment(c, payment), "$.failureCode")).isEqualTo("CARD_DECLINED");
        UUID retry = payOk(c, hold);
        assertThat(retry).isNotEqualTo(payment);
        assertThat(field(getPayment(c, retry), "$.status")).isEqualTo("PENDING");
    }

    @Test
    void pendingPaymentExpiresWithTheHoldAndLateOutcomesAreRefused() throws Exception {
        var f = fixture(); var c = actor(Role.USER);
        UUID hold = hold(c, f, f.seats().subList(0, 1));
        UUID payment = payOk(c, hold);
        Instant deadline = holdDeadline(hold);
        current.set(deadline.minusSeconds(1));
        assertThat(field(getPayment(c, payment), "$.status")).isEqualTo("PENDING");
        current.set(deadline);
        var expired = getPayment(c, payment);
        assertThat(field(expired, "$.status")).isEqualTo("EXPIRED");
        assertThat(Instant.parse(field(expired, "$.completedAt"))).isEqualTo(deadline);
        assertThat(dbStatus(payment)).isEqualTo("PENDING");
        code(() -> settlement.succeed(payment), "PAYMENT_EXPIRED");
        code(() -> settlement.fail(payment, "CARD_DECLINED"), "PAYMENT_EXPIRED");
        conflict(cancelPayment(c, payment), "PAYMENT_NOT_CANCELLABLE");
        conflict(pay(c, hold, UUID.randomUUID()), "HOLD_NOT_PAYABLE");
        assertThat(settlement.expireOverdue()).isGreaterThanOrEqualTo(1);
        assertThat(dbStatus(payment)).isEqualTo("EXPIRED");
        assertThat(jdbc.queryForObject("SELECT completed_at = expires_at FROM payments WHERE id = ?", Boolean.class, payment)).isTrue();
        assertThat(field(getPayment(c, payment), "$.status")).isEqualTo("EXPIRED");
    }

    @Test
    void releasedAndConvertedHoldsCannotBePaidFor() throws Exception {
        var f = fixture(); var c = actor(Role.USER);
        UUID released = hold(c, f, f.seats().subList(0, 1));
        UUID pending = payOk(c, released);
        mvc.perform(delete("/api/v1/holds/" + released).header("Authorization", auth(c))).andExpect(status().isNoContent());
        code(() -> settlement.succeed(pending), "HOLD_NOT_PAYABLE");
        conflict(pay(c, released, UUID.randomUUID()), "HOLD_NOT_PAYABLE");
        UUID converted = hold(c, f, f.seats().subList(1, 2));
        assertThat(confirm(c, converted).getResponse().getStatus()).isEqualTo(201);
        conflict(pay(c, converted, UUID.randomUUID()), "HOLD_NOT_PAYABLE");
    }

    @Test
    void malformedRequestsAreRejected() throws Exception {
        var f = fixture(); var c = actor(Role.USER);
        UUID hold = hold(c, f, f.seats().subList(0, 1));
        for (String body : new String[]{"{}", "{\"requestId\":null}", "{\"requestId\":\"nope\"}", "", "[]"}) {
            var request = post("/api/v1/holds/" + hold + "/payments").header("Authorization", auth(c))
                    .contentType(MediaType.APPLICATION_JSON).content(body);
            assertThat(mvc.perform(request).andReturn().getResponse().getStatus()).as(body).isEqualTo(400);
        }
        assertThat(paymentCount(hold)).isZero();
    }

    @Test
    void databaseRejectsInvalidLifecycleRowsAndASecondLivePayment() throws Exception {
        var f = fixture(); var c = actor(Role.USER);
        UUID hold = hold(c, f, f.seats().subList(0, 1));
        payOk(c, hold);
        String sql = "INSERT INTO payments(id, hold_id, show_id, customer_id, request_id, status, amount_minor, currency, "
                + "expires_at, completed_at, failure_code, created_at, updated_at, version) "
                + "SELECT ?, id, show_id, customer_id, ?, ?, total_minor, currency, expires_at, ?, ?, now(), now(), 0 "
                + "FROM seat_holds WHERE id = ?";
        var done = java.sql.Timestamp.from(holdDeadline(hold).minusSeconds(10));
        assertThatThrownBy(() -> jdbc.update(sql, UUID.randomUUID(), UUID.randomUUID(), "PENDING", null, null, hold))
                .isInstanceOf(org.springframework.dao.DuplicateKeyException.class);
        for (Object[] row : new Object[][]{{"SUCCEEDED", null, null}, {"SUCCEEDED", done, "X_CODE"},
                {"FAILED", done, null}, {"PENDING", done, null}, {"EXPIRED", done, null}, {"REFUNDED", done, null}}) {
            assertThatThrownBy(() -> jdbc.update(sql, UUID.randomUUID(), UUID.randomUUID(), row[0], row[1], row[2], hold))
                    .as(String.valueOf(row[0])).isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        }
        // A closed attempt next to the live one is allowed history.
        assertThat(jdbc.update(sql, UUID.randomUUID(), UUID.randomUUID(), "FAILED", done, "CARD_DECLINED", hold)).isEqualTo(1);
        assertThatThrownBy(() -> jdbc.update("UPDATE payments SET customer_id = ? WHERE hold_id = ?", UUID.randomUUID(), hold))
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
    }

    @Test
    void concurrentAttemptsForOneHoldCreateExactlyOnePendingPayment() throws Exception {
        var f = fixture(); var c = actor(Role.USER);
        UUID hold = hold(c, f, f.seats().subList(0, 2));
        var pool = Executors.newFixedThreadPool(2); var gate = new CountDownLatch(1);
        try {
            var a = pool.submit(() -> { gate.await(); return pay(c, hold, UUID.randomUUID()); });
            var b = pool.submit(() -> { gate.await(); return pay(c, hold, UUID.randomUUID()); });
            gate.countDown();
            var results = List.of(a.get(30, TimeUnit.SECONDS), b.get(30, TimeUnit.SECONDS));
            assertThat(results).extracting(r -> r.getResponse().getStatus()).containsExactlyInAnyOrder(201, 409);
            var loser = results.getFirst().getResponse().getStatus() == 409 ? results.getFirst() : results.getLast();
            conflict(loser, "PAYMENT_ALREADY_PENDING");
        } finally { pool.shutdownNow(); }
        assertThat(paymentCount(hold)).isEqualTo(1);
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
