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
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.*;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.*;
import java.util.stream.Collectors;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {"booking.holds.sweeper-enabled=false", "booking.payments.required=true",
        "app.payments.webhook.secret=current-secret-0123456789-abcdefghijklmnop",
        "app.payments.webhook.previous-secret=previous-secret-0123456789-abcdefghijklmno"})
@Import(TestcontainersConfiguration.class)
@AutoConfigureMockMvc
class PaymentWebhookFlowIntegrationTest {
    // These two values must match the annotation above.
    static final String SECRET = "current-secret-0123456789-abcdefghijklmnop";
    static final String PREVIOUS = "previous-secret-0123456789-abcdefghijklmno";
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
            jdbc.update("DELETE FROM payment_webhook_events WHERE payment_id IN "
                    + "(SELECT id FROM payments WHERE customer_id = ?) OR provider_event_id LIKE 'evt\\_%'", id);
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
    void signedSuccessSettlesThePaymentAndUnlocksBookingExactlyOnce() throws Exception {
        var f = fixture(); var c = actor(Role.USER);
        UUID hold = hold(c, f, f.seats().subList(0, 2));
        UUID payment = payOk(c, hold);
        conflict(confirm(c, hold), "PAYMENT_REQUIRED");
        String body = event("evt_" + UUID.randomUUID(), "payment.succeeded", payment, 50000, "INR", null);
        var first = hook(body);
        assertThat(first.getResponse().getStatus()).isEqualTo(200);
        assertThat(field(first, "$.outcome")).isEqualTo("APPLIED");
        assertThat(field(first, "$.duplicate")).isEqualTo("false");
        assertThat(dbStatus(payment)).isEqualTo("SUCCEEDED");
        assertThat(field(getPayment(c, payment), "$.status")).isEqualTo("SUCCEEDED");
        var again = hook(body);
        assertThat(again.getResponse().getStatus()).isEqualTo(200);
        assertThat(field(again, "$.outcome")).isEqualTo("APPLIED");
        assertThat(field(again, "$.duplicate")).isEqualTo("true");
        assertThat(eventCount(payment)).isEqualTo(1);
        var booking = confirm(c, hold);
        assertThat(booking.getResponse().getStatus()).isEqualTo(201);
        assertThat(field(booking, "$.totalMinor")).isEqualTo("50000");
    }

    @Test
    void signedFailureIsRecordedAndTheCustomerCanPayAgain() throws Exception {
        var f = fixture(); var c = actor(Role.USER);
        UUID hold = hold(c, f, f.seats().subList(0, 1));
        UUID payment = payOk(c, hold);
        var failed = hook(event("evt_" + UUID.randomUUID(), "payment.failed", payment, 25000, "INR", "CARD_DECLINED"));
        assertThat(field(failed, "$.outcome")).isEqualTo("APPLIED");
        assertThat(dbStatus(payment)).isEqualTo("FAILED");
        assertThat(field(getPayment(c, payment), "$.failureCode")).isEqualTo("CARD_DECLINED");
        conflict(confirm(c, hold), "PAYMENT_REQUIRED");
        UUID retry = payOk(c, hold);
        assertThat(field(hook(event("evt_" + UUID.randomUUID(), "payment.succeeded", retry, 25000, "INR", null)),
                "$.outcome")).isEqualTo("APPLIED");
        assertThat(confirm(c, hold).getResponse().getStatus()).isEqualTo(201);
    }

    @Test
    void badSignaturesAreRefusedWithoutTouchingAnything() throws Exception {
        var f = fixture(); var c = actor(Role.USER);
        UUID payment = payOk(c, hold(c, f, f.seats().subList(0, 1)));
        String body = event("evt_" + UUID.randomUUID(), "payment.succeeded", payment, 25000, "INR", null);
        long now = current.get().getEpochSecond();
        String tampered = body.replace("25000", "1");
        var attempts = new LinkedHashMap<String, MvcResult>();
        attempts.put("missing header", hook(body, null));
        attempts.put("empty header", hook(body, ""));
        attempts.put("wrong secret", hook(body, signature(body, now, "z".repeat(40))));
        attempts.put("tampered body", hook(tampered, signature(body, now, SECRET)));
        attempts.put("stale", hook(body, signature(body, now - 301, SECRET)));
        attempts.put("future", hook(body, signature(body, now + 301, SECRET)));
        attempts.put("not hex", hook(body, "t=" + now + ",v1=" + "g".repeat(64)));
        attempts.put("no timestamp", hook(body, "v1=" + signature(body, now, SECRET).split("v1=")[1]));
        for (var entry : attempts.entrySet()) {
            conflictFree(entry.getKey(), entry.getValue(), 401, "INVALID_SIGNATURE");
        }
        assertThat(dbStatus(payment)).isEqualTo("PENDING");
        assertThat(eventCount(payment)).isZero();
        assertThat(hook(body).getResponse().getStatus()).isEqualTo(200);
    }

    @Test
    void rotationAcceptsThePreviousSecretAndAnyMatchingSignature() throws Exception {
        var f = fixture(); var c = actor(Role.USER);
        UUID hold = hold(c, f, f.seats().subList(0, 2));
        UUID payment = payOk(c, hold);
        long now = current.get().getEpochSecond();
        String body = event("evt_" + UUID.randomUUID(), "payment.succeeded", payment, 50000, "INR", null);
        String old = signature(body, now, PREVIOUS);
        String bad = "0".repeat(64);
        var result = hook(body, old.replace("v1=", "v1=" + bad + ",v1="));
        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        assertThat(field(result, "$.outcome")).isEqualTo("APPLIED");
    }

    @Test
    void validButInapplicableEventsAreAcknowledgedAndRecordedAsRejected() throws Exception {
        var f = fixture(); var c = actor(Role.USER);
        UUID hold = hold(c, f, f.seats().subList(0, 1));
        UUID payment = payOk(c, hold);
        assertRejected(event("evt_" + UUID.randomUUID(), "payment.succeeded", payment, 24999, "INR", null),
                "AMOUNT_MISMATCH", payment);
        assertRejected(event("evt_" + UUID.randomUUID(), "payment.succeeded", payment, 25000, "USD", null),
                "AMOUNT_MISMATCH", payment);
        assertRejected(event("evt_" + UUID.randomUUID(), "payment.failed", payment, 25000, "INR", "lower"),
                "INVALID_FAILURE_CODE", payment);
        assertRejected(event("evt_" + UUID.randomUUID(), "payment.failed", payment, 25000, "INR", null),
                "INVALID_FAILURE_CODE", payment);
        assertThat(dbStatus(payment)).isEqualTo("PENDING");
        var unknown = hook(event("evt_" + UUID.randomUUID(), "payment.succeeded", UUID.randomUUID(), 25000, "INR", null));
        assertThat(field(unknown, "$.outcome")).isEqualTo("REJECTED");
        assertThat(field(unknown, "$.reason")).isEqualTo("PAYMENT_NOT_FOUND");
        var ignored = hook("{\"eventId\":\"evt_" + UUID.randomUUID() + "\",\"type\":\"customer.created\"}");
        assertThat(ignored.getResponse().getStatus()).isEqualTo(200);
        assertThat(field(ignored, "$.outcome")).isEqualTo("IGNORED");
        assertThat(field(ignored, "$.reason")).isEqualTo("UNSUPPORTED_EVENT_TYPE");
        cancelPayment(c, payment);
        assertRejected(event("evt_" + UUID.randomUUID(), "payment.succeeded", payment, 25000, "INR", null),
                "PAYMENT_NOT_PENDING", payment);
        assertThat(dbStatus(payment)).isEqualTo("CANCELLED");
    }

    @Test
    void lateSuccessAfterTheDeadlineIsRejectedAndNeverConfirmsTheHold() throws Exception {
        var f = fixture(); var c = actor(Role.USER);
        UUID hold = hold(c, f, f.seats().subList(0, 1));
        UUID payment = payOk(c, hold);
        current.set(holdDeadline(hold).plusSeconds(1));
        assertRejected(event("evt_" + UUID.randomUUID(), "payment.succeeded", payment, 25000, "INR", null),
                "PAYMENT_EXPIRED", payment);
        assertThat(dbStatus(payment)).isEqualTo("PENDING");
        assertThat(field(getPayment(c, payment), "$.status")).isEqualTo("EXPIRED");
        conflict(confirm(c, hold), "HOLD_EXPIRED");
    }

    @Test
    void conflictingReuseOfAnEventIdIsRefused() throws Exception {
        var f = fixture(); var c = actor(Role.USER);
        UUID payment = payOk(c, hold(c, f, f.seats().subList(0, 1)));
        String id = "evt_" + UUID.randomUUID();
        assertThat(field(hook(event(id, "payment.failed", payment, 25000, "INR", "CARD_DECLINED")), "$.outcome"))
                .isEqualTo("APPLIED");
        var other = hook(event(id, "payment.succeeded", payment, 25000, "INR", null));
        assertThat(other.getResponse().getStatus()).isEqualTo(409);
        assertThat(field(other, "$.code")).isEqualTo("WEBHOOK_EVENT_CONFLICT");
        assertThat(dbStatus(payment)).isEqualTo("FAILED");
    }

    @Test
    void malformedOrOversizedBodiesAreRefusedAfterTheSignatureCheck() throws Exception {
        long now = current.get().getEpochSecond();
        for (String body : new String[]{"not json", "[]", "{}", "{\"eventId\":\"evt_12345678\"}"}) {
            var result = hook(body, signature(body, now, SECRET));
            assertThat(result.getResponse().getStatus()).as(body).isEqualTo(400);
            assertThat(field(result, "$.code")).isEqualTo("INVALID_WEBHOOK_EVENT");
        }
        var unsigned = hook("not json", null);
        assertThat(unsigned.getResponse().getStatus()).isEqualTo(401);
        String huge = "{\"eventId\":\"evt_" + UUID.randomUUID() + "\",\"pad\":\"" + "x".repeat(17000) + "\"}";
        var big = hook(huge, signature(huge, now, SECRET));
        assertThat(big.getResponse().getStatus()).isEqualTo(413);
        assertThat(field(big, "$.code")).isEqualTo("WEBHOOK_TOO_LARGE");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM payment_webhook_events WHERE provider_event_id LIKE 'evt\\_%'",
                Integer.class)).isZero();
    }

    @Test
    void theWebhookIsReachableWithoutAJwtButEveryOtherPaymentRouteStillNeedsOne() throws Exception {
        mvc.perform(post("/api/v1/webhooks/payments").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("INVALID_SIGNATURE"));
        mvc.perform(get("/api/v1/webhooks/payments")).andExpect(status().is4xxClientError());
        mvc.perform(get("/api/v1/payments/" + UUID.randomUUID())).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/v1/webhooks/other").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().is4xxClientError());
    }

    @Test
    void concurrentDeliveriesOfOneEventSettleOnceAndStoreOneRow() throws Exception {
        var f = fixture(); var c = actor(Role.USER);
        UUID payment = payOk(c, hold(c, f, f.seats().subList(0, 1)));
        String body = event("evt_" + UUID.randomUUID(), "payment.succeeded", payment, 25000, "INR", null);
        var pool = Executors.newFixedThreadPool(4); var gate = new CountDownLatch(1);
        try {
            var futures = new ArrayList<Future<MvcResult>>();
            for (int i = 0; i < 4; i++) futures.add(pool.submit(() -> { gate.await(); return hook(body); }));
            gate.countDown();
            int duplicates = 0;
            for (var future : futures) {
                var result = future.get(30, TimeUnit.SECONDS);
                assertThat(result.getResponse().getStatus()).isEqualTo(200);
                assertThat(field(result, "$.outcome")).isEqualTo("APPLIED");
                if (field(result, "$.duplicate").equals("true")) duplicates++;
            }
            assertThat(duplicates).isEqualTo(3);
        } finally { pool.shutdownNow(); }
        assertThat(dbStatus(payment)).isEqualTo("SUCCEEDED");
        assertThat(eventCount(payment)).isEqualTo(1);
    }

    @Test
    void databaseRejectsInconsistentWebhookRows() {
        String sql = "INSERT INTO payment_webhook_events(id, provider_event_id, event_type, outcome, reason, body_sha256, received_at) "
                + "VALUES (?, ?, 'payment.succeeded', ?, ?, ?, now())";
        String sha = "a".repeat(64);
        assertThatThrownBy(() -> jdbc.update(sql, UUID.randomUUID(), "evt_x1", "APPLIED", "SOME_REASON", sha))
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update(sql, UUID.randomUUID(), "evt_x2", "REJECTED", null, sha))
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update(sql, UUID.randomUUID(), "evt_x3", "MAYBE", "R", sha))
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update(sql, UUID.randomUUID(), "evt_x4", "APPLIED", null, "XYZ"))
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        assertThat(jdbc.update(sql, UUID.randomUUID(), "evt_x5", "APPLIED", null, sha)).isEqualTo(1);
        assertThatThrownBy(() -> jdbc.update(sql, UUID.randomUUID(), "evt_x5", "APPLIED", null, sha))
                .isInstanceOf(org.springframework.dao.DuplicateKeyException.class);
    }

    private String signature(String body, long timestamp, String secret) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        mac.update((timestamp + ".").getBytes(StandardCharsets.UTF_8));
        return "t=" + timestamp + ",v1=" + HexFormat.of().formatHex(mac.doFinal(body.getBytes(StandardCharsets.UTF_8)));
    }

    private MvcResult hook(String body) throws Exception {
        return hook(body, signature(body, current.get().getEpochSecond(), SECRET));
    }

    private MvcResult hook(String body, String signature) throws Exception {
        var request = post("/api/v1/webhooks/payments").contentType(MediaType.APPLICATION_JSON)
                .content(body.getBytes(StandardCharsets.UTF_8));
        if (signature != null) request.header("Payment-Signature", signature);
        return mvc.perform(request).andReturn();
    }

    private static String event(String id, String type, UUID payment, long amount, String currency, String failure) {
        return "{\"eventId\":\"" + id + "\",\"type\":\"" + type + "\",\"paymentId\":\"" + payment
                + "\",\"amountMinor\":" + amount + ",\"currency\":\"" + currency + "\""
                + (failure == null ? "" : ",\"failureCode\":\"" + failure + "\"") + "}";
    }

    private void assertRejected(String body, String reason, UUID payment) throws Exception {
        var result = hook(body);
        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        assertThat(field(result, "$.outcome")).isEqualTo("REJECTED");
        assertThat(field(result, "$.reason")).isEqualTo(reason);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM payment_webhook_events WHERE payment_id = ? AND reason = ?",
                Integer.class, payment, reason)).isGreaterThanOrEqualTo(1);
    }

    private static void conflictFree(String label, MvcResult result, int status, String code) throws Exception {
        assertThat(result.getResponse().getStatus()).as(label).isEqualTo(status);
        assertThat((String) JsonPath.read(result.getResponse().getContentAsString(), "$.code")).as(label).isEqualTo(code);
    }

    private int eventCount(UUID payment) {
        return jdbc.queryForObject("SELECT count(*) FROM payment_webhook_events WHERE payment_id = ?", Integer.class, payment);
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
