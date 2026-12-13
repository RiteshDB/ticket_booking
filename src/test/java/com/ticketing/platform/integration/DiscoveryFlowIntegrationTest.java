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
class DiscoveryFlowIntegrationTest {
    private static final String BASE = "/api/v1/discovery/shows";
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
    void anonymousCallerGetsOrderedShowsWithSharedCacheHeaderAndNoOwnerData() throws Exception {
        var owner = organizer("City-" + UUID.randomUUID());
        var other = organizer("City-" + UUID.randomUUID());
        var late = show(owner, "Late", "MOVIE", "English", base.plusSeconds(7200), true);
        var early = show(owner, "Early", "MOVIE", "English", base.plusSeconds(3600), true);
        show(other, "Elsewhere", "MOVIE", "English", base.plusSeconds(3600), true);

        var result = mvc.perform(get(BASE).param("city", owner.city())).andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(2))
                .andExpect(jsonPath("$.items[0].showId").value(early.toString()))
                .andExpect(jsonPath("$.items[1].showId").value(late.toString()))
                .andExpect(jsonPath("$.items[0].event.title").value("Early"))
                .andExpect(jsonPath("$.items[0].venue.city").value(owner.city()))
                .andExpect(jsonPath("$.items[0].totalSeats").value(6))
                .andExpect(jsonPath("$.items[0].availableSeats").value(6))
                .andExpect(jsonPath("$.items[0].minPriceMinor").value(25000))
                .andExpect(jsonPath("$.items[0].maxPriceMinor").value(25000))
                .andExpect(jsonPath("$.items[0].currency").value("INR"))
                .andExpect(jsonPath("$.items[0].availability").value("AVAILABLE"))
                .andExpect(jsonPath("$.hasNext").value(false))
                .andReturn();
        String cache = result.getResponse().getHeader("Cache-Control");
        assertThat(cache).contains("public").contains("max-age=10");
        String body = result.getResponse().getContentAsString();
        assertThat(body).doesNotContain("ownerId").doesNotContain("owner").doesNotContain(owner.account().id().toString());
    }

    @Test
    void uninitializedStartedAndPastShowsAreNotListed() throws Exception {
        var owner = organizer("City-" + UUID.randomUUID());
        var visible = show(owner, "Visible", "MOVIE", "English", base.plusSeconds(3 * 86400), true);
        show(owner, "NoInventory", "MOVIE", "English", base.plusSeconds(86400), false);
        var starting = show(owner, "Starting", "MOVIE", "English", base.plusSeconds(2 * 86400), true);
        assertThat(ids(owner.city())).contains(visible, starting).hasSize(2);
        current.set(base.plusSeconds(2 * 86400).minusSeconds(1));
        assertThat(ids(owner.city())).contains(visible, starting);
        current.set(base.plusSeconds(2 * 86400));
        assertThat(ids(owner.city())).containsExactly(visible);
        current.set(base.plusSeconds(2 * 86400 + 60));
        assertThat(ids(owner.city())).containsExactly(visible);
    }

    @Test
    void filtersByTypeLanguageAndTitleTextWithLiteralWildcards() throws Exception {
        var owner = organizer("City-" + UUID.randomUUID());
        var movie = show(owner, "Dune Part Two", "MOVIE", "English", base.plusSeconds(3600), true);
        var concert = show(owner, "Dune Live", "CONCERT", "Hindi", base.plusSeconds(7200), true);
        var percent = show(owner, "100%_Sure", "THEATRE", "Tamil", base.plusSeconds(10800), true);
        var lookalike = show(owner, "100XSure", "THEATRE", "Tamil", base.plusSeconds(14400), true);
        assertThat(ids(owner.city(), "type", "MOVIE")).containsExactly(movie);
        assertThat(ids(owner.city(), "type", "THEATRE")).containsExactly(percent, lookalike);
        assertThat(ids(owner.city(), "language", "hINdi")).containsExactly(concert);
        assertThat(ids(owner.city(), "q", "dune")).containsExactly(movie, concert);
        assertThat(ids(owner.city(), "q", "100%_")).containsExactly(percent);
        assertThat(ids(owner.city(), "q", "%_")).containsExactly(percent);
        assertThat(ids(owner.city(), "q", "_S")).containsExactly(percent);
        assertThat(ids(owner.city(), "q", "ure")).containsExactly(percent, lookalike);
        assertThat(ids(owner.city().toUpperCase(Locale.ROOT))).containsExactly(movie, concert, percent, lookalike);
        assertThat(ids(owner.city(), "type", "MOVIE", "language", "Hindi")).isEmpty();
    }

    @Test
    void timeWindowIsInclusiveAtFromAndExclusiveAtTo() throws Exception {
        var owner = organizer("City-" + UUID.randomUUID());
        var first = show(owner, "One", "MOVIE", "English", base.plusSeconds(3600), true);
        var second = show(owner, "Two", "MOVIE", "English", base.plusSeconds(7200), true);
        var third = show(owner, "Three", "MOVIE", "English", base.plusSeconds(10800), true);
        assertThat(ids(owner.city(), "from", base.plusSeconds(3600).toString(), "to", base.plusSeconds(10800).toString()))
                .containsExactly(first, second);
        assertThat(ids(owner.city(), "from", base.plusSeconds(3601).toString())).containsExactly(second, third);
        assertThat(ids(owner.city(), "to", base.plusSeconds(3600).toString())).isEmpty();
    }

    @Test
    void pagesCoverEveryShowOnceInDatabaseOrderEvenWithEqualStartTimes() throws Exception {
        var owner = organizer("City-" + UUID.randomUUID());
        var same = base.plusSeconds(3600);
        for (int i = 0; i < 3; i++) show(owner, "Same" + i, "MOVIE", "English", same, true);
        show(owner, "Later", "MOVIE", "English", base.plusSeconds(7200), true);
        show(owner, "Latest", "MOVIE", "English", base.plusSeconds(10800), true);
        List<UUID> expected = jdbc.queryForList("SELECT sh.id FROM shows sh JOIN screens sc ON sh.screen_id = sc.id "
                + "JOIN venues v ON sc.venue_id = v.id WHERE v.city = ? ORDER BY sh.starts_at, sh.id", UUID.class, owner.city());
        var seen = new ArrayList<UUID>();
        String cursor = null;
        int[] sizes = {2, 1, 2, 5};
        int page = 0;
        do {
            var request = get(BASE).param("city", owner.city()).param("limit", String.valueOf(sizes[page++]));
            if (cursor != null) request.param("cursor", cursor);
            String json = mvc.perform(request).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
            List<String> pageIds = JsonPath.read(json, "$.items[*].showId");
            pageIds.forEach(id -> seen.add(UUID.fromString(id)));
            boolean hasNext = JsonPath.read(json, "$.hasNext");
            cursor = JsonPath.read(json, "$.nextCursor");
            assertThat(cursor != null).isEqualTo(hasNext);
        } while (cursor != null);
        assertThat(seen).containsExactlyElementsOf(expected);
        // An exactly full page does not advertise another page.
        mvc.perform(get(BASE).param("city", owner.city()).param("limit", "5")).andExpect(status().isOk())
                .andExpect(jsonPath("$.hasNext").value(false)).andExpect(jsonPath("$.nextCursor").doesNotExist());
    }

    @Test
    void cursorCannotBeReusedWithOtherFiltersOrAfterTampering() throws Exception {
        var owner = organizer("City-" + UUID.randomUUID());
        for (int i = 0; i < 3; i++) show(owner, "Show" + i, "MOVIE", "English", base.plusSeconds(3600L * (i + 1)), true);
        String json = mvc.perform(get(BASE).param("city", owner.city()).param("limit", "1"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String cursor = JsonPath.read(json, "$.nextCursor");
        mvc.perform(get(BASE).param("city", owner.city()).param("cursor", cursor)).andExpect(status().isOk());
        invalid(get(BASE).param("city", owner.city() + "x").param("cursor", cursor));
        invalid(get(BASE).param("city", owner.city()).param("type", "MOVIE").param("cursor", cursor));
        invalid(get(BASE).param("city", owner.city()).param("cursor", cursor + "A"));
        invalid(get(BASE).param("city", owner.city()).param("cursor", cursor.substring(0, cursor.length() - 2)));
        invalid(get(BASE).param("city", owner.city()).param("cursor", "!!"));
        invalid(get(BASE).param("city", owner.city()).param("cursor", ""));
    }

    @Test
    void invalidParametersReturnTheSameProblemCode() throws Exception {
        var pairs = new String[][]{{"limit", "0"}, {"limit", "51"}, {"limit", "01"}, {"limit", "x"}, {"city", ""},
                {"city", "x".repeat(81)}, {"type", "movie"}, {"type", "SPORTS"}, {"language", ""}, {"q", "a"},
                {"from", "tomorrow"}, {"to", "2027-01-01"}, {"from", "2027-01-01T10:00:00"},
                {"from", "2027-01-01T10:00:00+05:30"}};
        for (var pair : pairs) invalid(get(BASE).param(pair[0], pair[1]));
        invalid(get(BASE).param("from", "2027-01-02T00:00:00Z").param("to", "2027-01-02T00:00:00Z"));
        invalid(get(BASE).param("from", "2027-01-02T00:00:00Z").param("to", "2027-01-01T00:00:00Z"));
        invalid(get(BASE).param("from", "2027-01-01T00:00:00Z").param("to", "2028-06-01T00:00:00Z"));
        invalid(get(BASE).param("offset", "x").param("limit", "0"));
    }

    @Test
    void availabilityFollowsHoldsExpiryBookingsAndCancellation() throws Exception {
        var owner = organizer("City-" + UUID.randomUUID());
        var f = showWithSeats(owner, "Seats", base.plusSeconds(86400));
        var customer = actor(Role.USER);

        assertAvailability(owner, 6, "AVAILABLE");
        UUID hold = hold(customer, f, f.seats().subList(0, 1));
        assertAvailability(owner, 5, "AVAILABLE");
        current.set(current.get().plusSeconds(6 * 60));
        assertThat(jdbc.queryForObject("SELECT status FROM show_seats WHERE id = ?", String.class, f.seats().getFirst()))
                .isEqualTo("HELD");
        assertAvailability(owner, 6, "AVAILABLE");

        UUID second = hold(customer, f, f.seats());
        assertThat(second).isNotEqualTo(hold);
        assertAvailability(owner, 0, "SOLD_OUT");
        mvc.perform(get(BASE).param("city", owner.city())).andExpect(jsonPath("$.items[0].minPriceMinor").doesNotExist())
                .andExpect(jsonPath("$.items[0].maxPriceMinor").doesNotExist());
        MvcResult booking = mvc.perform(put("/api/v1/holds/" + second + "/booking")
                .header("Authorization", "Bearer " + customer.token())).andReturn();
        assertThat(booking.getResponse().getStatus()).isEqualTo(201);
        assertAvailability(owner, 0, "SOLD_OUT");
        UUID bookingId = UUID.fromString(JsonPath.read(booking.getResponse().getContentAsString(), "$.id"));
        assertThat(mvc.perform(put("/api/v1/bookings/" + bookingId + "/cancellation")
                .header("Authorization", "Bearer " + customer.token())).andReturn().getResponse().getStatus()).isEqualTo(200);
        assertAvailability(owner, 6, "AVAILABLE");
    }

    private void assertAvailability(Owner owner, int available, String label) throws Exception {
        mvc.perform(get(BASE).param("city", owner.city())).andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].availableSeats").value(available))
                .andExpect(jsonPath("$.items[0].availability").value(label));
    }

    private void invalid(org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder request) throws Exception {
        mvc.perform(request).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_DISCOVERY_QUERY"));
    }

    private List<UUID> ids(String city, String... extra) throws Exception {
        var request = get(BASE).param("city", city).param("limit", "50");
        for (int i = 0; i < extra.length; i += 2) request.param(extra[i], extra[i + 1]);
        String json = mvc.perform(request).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        List<String> found = JsonPath.read(json, "$.items[*].showId");
        return found.stream().map(UUID::fromString).collect(Collectors.toList());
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
                {"email":"discovery-%s@example.com","password":"a-long-demo-password","fullName":"Demo"}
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

