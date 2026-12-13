package com.ticketing.platform.integration;

import com.ticketing.platform.TestcontainersConfiguration;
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
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = "booking.holds.sweeper-enabled=false")
@Import(TestcontainersConfiguration.class)
@AutoConfigureMockMvc
class OrganizerDashboardFlowIntegrationTest {
    private static final String SUMMARY = "/api/v1/organizer/summary";
    private static final String SHOWS = "/api/v1/organizer/shows";
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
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
    void anonymousIsUnauthorizedAndPlainUsersAreForbiddenBeforeValidation() throws Exception {
        mvc.perform(get(SUMMARY)).andExpect(status().isUnauthorized());
        mvc.perform(get(SHOWS)).andExpect(status().isUnauthorized());
        var customer = actor(Role.USER);
        mvc.perform(get(SUMMARY).header("Authorization", auth(customer))).andExpect(status().isForbidden());
        mvc.perform(get(SHOWS).header("Authorization", auth(customer))).andExpect(status().isForbidden());
        // Authorization is decided before the query is parsed, so a bad limit does not leak a 400.
        mvc.perform(get(SHOWS).param("limit", "0").header("Authorization", auth(customer)))
                .andExpect(status().isForbidden());
    }

    @Test
    void roleIsCheckedAgainstTheDatabaseNotTheTokenAndAdminsStartEmpty() throws Exception {
        var organizer = actor(Role.ORGANIZER);
        mvc.perform(get(SUMMARY).header("Authorization", auth(organizer))).andExpect(status().isOk());
        jdbc.update("UPDATE users SET role='USER', version=version+1 WHERE id=?", organizer.id());
        mvc.perform(get(SUMMARY).header("Authorization", auth(organizer))).andExpect(status().isForbidden());
        var admin = actor(Role.ADMIN);
        mvc.perform(get(SUMMARY).header("Authorization", auth(admin))).andExpect(status().isOk())
                .andExpect(jsonPath("$.venues").value(0));
        mvc.perform(get(SHOWS).header("Authorization", auth(admin))).andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(0));
    }

    @Test
    void emptyOrganizerSeesZeroTotalsAndNoShows() throws Exception {
        var owner = organizer("City-" + UUID.randomUUID());
        mvc.perform(get(SUMMARY).header("Authorization", auth(owner.account()))).andExpect(status().isOk())
                .andExpect(jsonPath("$.venues").value(1)).andExpect(jsonPath("$.events").value(0))
                .andExpect(jsonPath("$.upcomingShows").value(0))
                .andExpect(jsonPath("$.upcomingBookedSeats").value(0))
                .andExpect(jsonPath("$.upcomingBookedValueMinor").value(0))
                .andExpect(jsonPath("$.upcomingActiveBookings").value(0))
                .andExpect(jsonPath("$.currency").value("INR"));
        mvc.perform(get(SHOWS).header("Authorization", auth(owner.account()))).andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(0)).andExpect(jsonPath("$.hasNext").value(false));
    }

    @Test
    void salesFollowHoldsBookingsExpiryAndCancellationAndStayPrivateToTheOwner() throws Exception {
        var owner = organizer("City-" + UUID.randomUUID());
        var rival = organizer("City-" + UUID.randomUUID());
        var f = showWithSeats(owner, "Sold", base.plusSeconds(86400));
        var bare = show(owner, "NoInventory", "MOVIE", "English", base.plusSeconds(2 * 86400), false);
        var customer = actor(Role.USER);

        var result = mvc.perform(get(SHOWS).header("Authorization", auth(owner.account())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(2))
                .andExpect(jsonPath("$.items[0].showId").value(f.show().toString()))
                .andExpect(jsonPath("$.items[0].inventoryInitialized").value(true))
                .andExpect(jsonPath("$.items[0].totalSeats").value(6))
                .andExpect(jsonPath("$.items[0].availableSeats").value(6))
                .andExpect(jsonPath("$.items[0].bookedSeats").value(0))
                .andExpect(jsonPath("$.items[1].showId").value(bare.toString()))
                .andExpect(jsonPath("$.items[1].inventoryInitialized").value(false))
                .andExpect(jsonPath("$.items[1].totalSeats").value(0))
                .andExpect(jsonPath("$.items[1].bookedValueMinor").value(0))
                .andReturn();
        assertThat(result.getResponse().getHeader("Cache-Control")).contains("no-store");
        assertThat(result.getResponse().getContentAsString()).doesNotContain("ownerId")
                .doesNotContain(owner.account().id().toString());

        UUID booked = hold(customer, f, f.seats().subList(0, 2));
        MvcResult booking = confirm(customer, booked);
        assertThat(booking.getResponse().getStatus()).isEqualTo(201);
        hold(customer, f, f.seats().subList(2, 3));
        assertShow(owner, 0, 2, 1, 3, 50000);
        mvc.perform(get(SUMMARY).header("Authorization", auth(owner.account()))).andExpect(status().isOk())
                .andExpect(jsonPath("$.venues").value(1)).andExpect(jsonPath("$.events").value(2))
                .andExpect(jsonPath("$.upcomingShows").value(2))
                .andExpect(jsonPath("$.upcomingBookedSeats").value(2))
                .andExpect(jsonPath("$.upcomingBookedValueMinor").value(50000))
                .andExpect(jsonPath("$.upcomingActiveBookings").value(1));

        current.set(current.get().plusSeconds(6 * 60));
        assertShow(owner, 0, 2, 0, 4, 50000);

        // Another organizer sees none of it.
        mvc.perform(get(SHOWS).header("Authorization", auth(rival.account()))).andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(0));
        mvc.perform(get(SUMMARY).header("Authorization", auth(rival.account())))
                .andExpect(jsonPath("$.events").value(0)).andExpect(jsonPath("$.upcomingBookedSeats").value(0))
                .andExpect(jsonPath("$.upcomingBookedValueMinor").value(0));

        UUID bookingId = UUID.fromString(JsonPath.read(booking.getResponse().getContentAsString(), "$.id"));
        assertThat(mvc.perform(put("/api/v1/bookings/" + bookingId + "/cancellation")
                .header("Authorization", auth(customer))).andReturn().getResponse().getStatus()).isEqualTo(200);
        assertShow(owner, 0, 0, 0, 6, 0);
        mvc.perform(get(SUMMARY).header("Authorization", auth(owner.account())))
                .andExpect(jsonPath("$.upcomingBookedSeats").value(0))
                .andExpect(jsonPath("$.upcomingBookedValueMinor").value(0))
                .andExpect(jsonPath("$.upcomingActiveBookings").value(0));
    }

    @Test
    void startedShowsStayListedButLeaveTheUpcomingTotals() throws Exception {
        var owner = organizer("City-" + UUID.randomUUID());
        var f = showWithSeats(owner, "Soon", base.plusSeconds(3600));
        var later = showWithSeats(owner, "Later", base.plusSeconds(2 * 86400));
        var customer = actor(Role.USER);
        assertThat(confirm(customer, hold(customer, f, f.seats().subList(0, 1))).getResponse().getStatus()).isEqualTo(201);
        assertThat(confirm(customer, hold(customer, later, later.seats().subList(0, 3))).getResponse().getStatus()).isEqualTo(201);
        mvc.perform(get(SUMMARY).header("Authorization", auth(owner.account())))
                .andExpect(jsonPath("$.upcomingShows").value(2)).andExpect(jsonPath("$.upcomingBookedSeats").value(4));
        current.set(base.plusSeconds(3600));
        mvc.perform(get(SUMMARY).header("Authorization", auth(owner.account())))
                .andExpect(jsonPath("$.upcomingShows").value(1)).andExpect(jsonPath("$.upcomingBookedSeats").value(3))
                .andExpect(jsonPath("$.upcomingBookedValueMinor").value(75000))
                .andExpect(jsonPath("$.upcomingActiveBookings").value(1));
        mvc.perform(get(SHOWS).header("Authorization", auth(owner.account())))
                .andExpect(jsonPath("$.items.length()").value(2))
                .andExpect(jsonPath("$.items[0].showId").value(f.show().toString()))
                .andExpect(jsonPath("$.items[0].bookedSeats").value(1));
    }

    @Test
    void windowAndPagingCoverEachShowOnceAndCursorsAreBoundToOwnerAndWindow() throws Exception {
        var owner = organizer("City-" + UUID.randomUUID());
        var rival = organizer("City-" + UUID.randomUUID());
        for (int i = 0; i < 3; i++) show(owner, "Same" + i, "MOVIE", "English", base.plusSeconds(3600), true);
        show(owner, "Next", "MOVIE", "English", base.plusSeconds(7200), true);
        show(owner, "Last", "MOVIE", "English", base.plusSeconds(10800), true);
        List<UUID> expected = jdbc.queryForList("SELECT sh.id FROM shows sh JOIN screens sc ON sh.screen_id = sc.id "
                        + "JOIN venues v ON sc.venue_id = v.id WHERE v.owner_id = ? ORDER BY sh.starts_at, sh.id",
                UUID.class, owner.account().id());
        var seen = new ArrayList<UUID>();
        String cursor = null;
        int[] sizes = {2, 1, 2, 5};
        int page = 0;
        String firstCursor = null;
        do {
            var request = get(SHOWS).param("limit", String.valueOf(sizes[page++])).header("Authorization", auth(owner.account()));
            if (cursor != null) request.param("cursor", cursor);
            String json = mvc.perform(request).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
            List<String> pageIds = JsonPath.read(json, "$.items[*].showId");
            pageIds.forEach(id -> seen.add(UUID.fromString(id)));
            boolean hasNext = JsonPath.read(json, "$.hasNext");
            cursor = JsonPath.read(json, "$.nextCursor");
            if (firstCursor == null) firstCursor = cursor;
            assertThat(cursor != null).isEqualTo(hasNext);
        } while (cursor != null);
        assertThat(seen).containsExactlyElementsOf(expected);
        mvc.perform(get(SHOWS).param("limit", "5").header("Authorization", auth(owner.account())))
                .andExpect(jsonPath("$.hasNext").value(false)).andExpect(jsonPath("$.nextCursor").doesNotExist());
        // Half-open window.
        mvc.perform(get(SHOWS).param("from", base.plusSeconds(3600).toString()).param("to", base.plusSeconds(7200).toString())
                .header("Authorization", auth(owner.account()))).andExpect(jsonPath("$.items.length()").value(3));
        mvc.perform(get(SHOWS).param("from", base.plusSeconds(3601).toString()).param("to", base.plusSeconds(10800).toString())
                .header("Authorization", auth(owner.account()))).andExpect(jsonPath("$.items.length()").value(1));
        // Cursor misuse.
        invalid(get(SHOWS).param("cursor", firstCursor).header("Authorization", auth(rival.account())));
        invalid(get(SHOWS).param("cursor", firstCursor).param("from", base.toString()).header("Authorization", auth(owner.account())));
        invalid(get(SHOWS).param("cursor", firstCursor + "A").header("Authorization", auth(owner.account())));
        invalid(get(SHOWS).param("cursor", "!!").header("Authorization", auth(owner.account())));
    }

    @Test
    void invalidParametersReturnTheSameProblemCode() throws Exception {
        var owner = organizer("City-" + UUID.randomUUID());
        var pairs = new String[][]{{"limit", "0"}, {"limit", "51"}, {"limit", "01"}, {"limit", "x"}, {"limit", ""},
                {"from", "tomorrow"}, {"to", "2027-01-01"}, {"from", "2027-01-01T10:00:00"},
                {"from", "2027-01-01T10:00:00+05:30"}, {"cursor", ""}, {"from", "1999-12-31T23:59:59Z"}};
        for (var pair : pairs) invalid(get(SHOWS).param(pair[0], pair[1]).header("Authorization", auth(owner.account())));
        invalid(get(SHOWS).param("from", "2027-01-02T00:00:00Z").param("to", "2027-01-02T00:00:00Z")
                .header("Authorization", auth(owner.account())));
        invalid(get(SHOWS).param("from", "2027-01-01T00:00:00Z").param("to", "2028-06-01T00:00:00Z")
                .header("Authorization", auth(owner.account())));
    }

    private void assertShow(Owner owner, int index, int booked, int held, int available, long value) throws Exception {
        mvc.perform(get(SHOWS).header("Authorization", auth(owner.account()))).andExpect(status().isOk())
                .andExpect(jsonPath("$.items[" + index + "].bookedSeats").value(booked))
                .andExpect(jsonPath("$.items[" + index + "].heldSeats").value(held))
                .andExpect(jsonPath("$.items[" + index + "].availableSeats").value(available))
                .andExpect(jsonPath("$.items[" + index + "].bookedValueMinor").value(value));
    }

    private void invalid(org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder request) throws Exception {
        mvc.perform(request).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_DASHBOARD_QUERY"));
    }

    private MvcResult confirm(Actor customer, UUID hold) throws Exception {
        return mvc.perform(put("/api/v1/holds/" + hold + "/booking").header("Authorization", auth(customer))).andReturn();
    }

    private static String auth(Actor actor) { return "Bearer " + actor.token(); }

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

    private UUID show(Owner owner, String title, String type, String language, Instant start, boolean initialize) throws Exception {
        return showWithSeats(owner, title, type, language, start, initialize).show();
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
                {"email":"dashboard-%s@example.com","password":"a-long-demo-password","fullName":"Demo"}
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

