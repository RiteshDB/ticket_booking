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
import java.sql.Timestamp;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.concurrent.atomic.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = "booking.holds.sweeper-enabled=false")
@Import(TestcontainersConfiguration.class)
@AutoConfigureMockMvc
class BookingHistoryFlowIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired com.ticketing.platform.booking.service.BookingHistoryService history;
    @Autowired org.springframework.security.oauth2.jwt.JwtDecoder decoder;
    @MockitoSpyBean DatabaseTime time;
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
    void emptyHistoryIsAnEmptyPrivatePage() throws Exception {
        var customer=actor(Role.USER);
        mvc.perform(get("/api/v1/bookings").header("Authorization",bearer(customer)))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control",org.hamcrest.Matchers.containsString("no-store")))
                .andExpect(jsonPath("$.items").isEmpty()).andExpect(jsonPath("$.hasNext").value(false))
                .andExpect(jsonPath("$.nextCursor").isEmpty());
    }

    @Test
    void listRequiresAuthenticationAndDoesNotExposeAWriteRoute() throws Exception {
        mvc.perform(get("/api/v1/bookings")).andExpect(status().isUnauthorized());
        var customer=actor(Role.USER);
        mvc.perform(post("/api/v1/bookings").with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf())
                .header("Authorization",bearer(customer))).andExpect(status().isForbidden());
    }

    @Test
    void listIsAlwaysScopedToTheJwtOwnerEvenWithAnotherCustomerQueryParameter() throws Exception {
        var f=fixture("STANDARD"); var first=actor(Role.USER); var second=actor(Role.USER);
        UUID firstBooking=book(first,f,0,false),secondBooking=book(second,f,1,false);
        var result=page(first,null,"100",null);
        assertThat(ids(result)).containsExactly(firstBooking);
        mvc.perform(get("/api/v1/bookings").header("Authorization",bearer(first))
                        .param("customerId",second.id().toString())).andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value(firstBooking.toString()))
                .andExpect(jsonPath("$.items.length()").value(1));
        assertThat(ids(page(second,null,"100",null))).containsExactly(secondBooking);
    }

    @Test
    void summaryUsesOwnHistoricalTotalsAndDoesNotJoinResoldSeats() throws Exception {
        var f=fixture("PREMIUM"); var first=actor(Role.USER); var second=actor(Role.USER);
        UUID old=book(first,f,0,true),replacement=book(second,f,0,false);
        var firstPage=page(first,null,"20",null);
        assertThat(ids(firstPage)).containsExactly(old);
        assertThat((String)value(firstPage,"$.items[0].status")).isEqualTo("CANCELLED");
        assertThat((Integer)value(firstPage,"$.items[0].totalMinor")).isEqualTo(50000);
        assertThat((Integer)value(firstPage,"$.items[0].seatCount")).isEqualTo(1);
        assertThat((String)value(firstPage,"$.items[0].currency")).isEqualTo("INR");
        assertThat((Object)value(firstPage,"$.items[0].cancelledAt")).isNotNull();
        String body=firstPage.getResponse().getContentAsString();
        assertThat(body).doesNotContain("customerId","bookingAllocations","password","accessToken","\"seats\"");
        assertThat(ids(page(second,null,"20",null))).containsExactly(replacement);
        assertThat(jdbc.queryForObject("SELECT booking_id FROM booking_allocations WHERE show_seat_id=?",
                UUID.class,f.seats().getFirst())).isEqualTo(replacement);
    }

    @Test
    void equalTimestampsTraverseEveryUuidExactlyOnceAcrossPages() throws Exception {
        var f=fixture("STANDARD"); var customer=actor(Role.USER);
        for(int i=0;i<5;i++) book(customer,f,i,false);
        var expected=ordered(customer,null);
        var actual=new ArrayList<UUID>(); String cursor=null; int pages=0;
        do {
            var result=page(customer,null,"2",cursor);
            assertThat(ids(result)).hasSizeLessThanOrEqualTo(2);
            actual.addAll(ids(result)); cursor=value(result,"$.nextCursor"); pages++;
            assertThat(pages).isLessThanOrEqualTo(3);
            assertThat((Boolean)value(result,"$.hasNext")).isEqualTo(cursor!=null);
        } while(cursor!=null);
        assertThat(actual).containsExactlyElementsOf(expected).doesNotHaveDuplicates();
        assertThat(pages).isEqualTo(3);
        assertThat(jdbc.queryForObject("SELECT count(DISTINCT confirmed_at) FROM bookings WHERE customer_id=?",
                Integer.class,customer.id())).isEqualTo(1);
    }

    @Test
    void newerInsertionDoesNotShiftTheExistingContinuationWindow() throws Exception {
        var f=fixture("STANDARD"); var customer=actor(Role.USER);
        var initial=new ArrayList<UUID>();
        for(int i=0;i<3;i++){initial.add(book(customer,f,i,false));current.set(current.get().plusSeconds(1));}
        var expected=ordered(customer,null);
        var first=page(customer,null,"2",null);
        current.set(current.get().plusSeconds(60));
        UUID newer=book(customer,f,3,false);
        var next=page(customer,null,"2",value(first,"$.nextCursor"));
        var traversal=new ArrayList<>(ids(first));traversal.addAll(ids(next));
        assertThat(traversal).containsExactlyElementsOf(expected).doesNotContain(newer);
        assertThat((Boolean)value(next,"$.hasNext")).isFalse();
        assertThat(ids(page(customer,null,"2",null)).getFirst()).isEqualTo(newer);
    }

    @Test
    void statusFilterAndFilteredCursorExcludeAllOtherStatusesAndCustomers() throws Exception {
        var f=fixture("STANDARD"); var customer=actor(Role.USER); var other=actor(Role.USER);
        UUID first=book(customer,f,0,true);current.set(current.get().plusSeconds(1));
        UUID active=book(customer,f,1,false);current.set(current.get().plusSeconds(1));
        UUID second=book(customer,f,2,true);book(other,f,3,true);
        var cancelled=page(customer,"CANCELLED","1",null);
        assertThat(ids(cancelled)).containsExactly(second);
        var next=page(customer,"CANCELLED","1",value(cancelled,"$.nextCursor"));
        assertThat(ids(next)).containsExactly(first);
        assertThat((Boolean)value(next,"$.hasNext")).isFalse();
        assertThat(ids(page(customer,"CONFIRMED","100",null))).containsExactly(active);
    }

    @Test
    void changedFilterOrCustomerRejectsTheOriginalCursor() throws Exception {
        var f=fixture("STANDARD");var first=actor(Role.USER);var other=actor(Role.USER);
        book(first,f,0,false);book(first,f,1,false);
        var result=page(first,null,"1",null);String cursor=value(result,"$.nextCursor");
        invalid(other,null,"1",cursor);
        invalid(first,"CONFIRMED","1",cursor);
    }

    @Test
    void pageSizeMayChangeDuringContinuationAndExactlyFullLastPageHasNoCursor() throws Exception {
        var f=fixture("STANDARD");var customer=actor(Role.USER);
        for(int i=0;i<3;i++)book(customer,f,i,false);
        var first=page(customer,null,"1",null);
        var rest=page(customer,null,"2",value(first,"$.nextCursor"));
        assertThat(ids(rest)).hasSize(2);
        assertThat((Boolean)value(rest,"$.hasNext")).isFalse();
        assertThat((Object)value(rest,"$.nextCursor")).isNull();
        var all=new ArrayList<>(ids(first));all.addAll(ids(rest));
        assertThat(all).containsExactlyElementsOf(ordered(customer,null));
    }

    @Test
    void defaultsToTwentyAndCapsAnExplicitPageAtOneHundred() throws Exception {
        var f=fixture("STANDARD");var customer=actor(Role.USER);
        for(int i=0;i<21;i++){book(customer,f,0,true);current.set(current.get().plusSeconds(1));}
        var first=page(customer,null,null,null);
        assertThat(ids(first)).hasSize(20);
        assertThat((Boolean)value(first,"$.hasNext")).isTrue();
        var next=page(customer,null,null,value(first,"$.nextCursor"));
        assertThat(ids(next)).hasSize(1);
        assertThat((Boolean)value(next,"$.hasNext")).isFalse();
        assertThat(ids(page(customer,null,"100",null))).hasSize(21);
    }

    @Test
    void invalidQueriesReturnFourHundredWithStableCode() throws Exception {
        var customer=actor(Role.USER);
        for(String limit:List.of("","0","-1","101","01"," 2","999999999999","x"))invalid(customer,null,limit,null);
        for(String filter:List.of("","confirmed","ALL","PENDING","CONFIRMED,CANCELLED"))invalid(customer,filter,"20",null);
        for(String cursor:List.of("","%%%","a","a".repeat(513)))invalid(customer,null,"20",cursor);
        String outOfRange="1|"+customer.id()+"|ALL|+1000000000-12-31T23:59:59.999999Z|"+UUID.randomUUID();
        invalid(customer,null,"20",java.util.Base64.getUrlEncoder().withoutPadding()
                .encodeToString(outOfRange.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
    }

    @Test
    void unsignedInventedCursorNeverGrantsAccessToAnotherOwnersRows() throws Exception {
        var f=fixture("STANDARD");var first=actor(Role.USER);var other=actor(Role.USER);
        UUID own=book(first,f,0,false),foreign=book(other,f,1,false);
        // A client can invent navigation data. Authorization must not depend on cursor secrecy.
        String payload="1|"+first.id()+"|ALL|"+current.get().plusSeconds(60)+"|"+foreign;
        String invented=java.util.Base64.getUrlEncoder().withoutPadding()
                .encodeToString(payload.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        assertThat(ids(page(first,null,"100",invented))).containsExactly(own);
    }

    @Test
    void existingOwnerCanReadHistoryAfterRoleChangeWithoutAdminCrossOwnerAccess() throws Exception {
        var f=fixture("STANDARD");var customer=actor(Role.USER);var other=actor(Role.USER);
        UUID own=book(customer,f,0,false);book(other,f,1,false);
        jdbc.update("UPDATE users SET role='ADMIN',version=version+1 WHERE id=?",customer.id());
        assertThat(ids(page(customer,null,"20",null))).containsExactly(own);
    }

    @Test
    void deletedAccountCannotUseItsStillUnexpiredJwtToReadHistory() throws Exception {
        var customer=actor(Role.USER);
        jdbc.update("DELETE FROM users WHERE id=?",customer.id());
        mvc.perform(get("/api/v1/bookings").header("Authorization",bearer(customer)))
                .andExpect(status().isForbidden());
    }

    @Test
    void serviceProxyRejectsForgedCustomerAndMissingAuthentication() throws Exception {
        var first=actor(Role.USER);var other=actor(Role.USER);
        var jwt=decoder.decode(first.token());
        SecurityContextHolder.getContext().setAuthentication(
                new org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken(jwt,List.of()));
        assertThatThrownBy(()->history.list(other.id(),null,"20",null))
                .isInstanceOf(org.springframework.security.access.AccessDeniedException.class);
        SecurityContextHolder.clearContext();
        assertThatThrownBy(()->history.list(first.id(),null,"20",null))
                .hasRootCauseInstanceOf(org.springframework.security.authentication.AuthenticationCredentialsNotFoundException.class);
    }

    @Test
    void statusChangesBetweenPagesHaveLiveRatherThanSnapshotSemantics() throws Exception {
        var f=fixture("STANDARD");var customer=actor(Role.USER);
        UUID oldest=book(customer,f,0,false);current.set(current.get().plusSeconds(1));
        UUID middle=book(customer,f,1,false);current.set(current.get().plusSeconds(1));
        UUID newest=book(customer,f,2,false);
        var first=page(customer,"CONFIRMED","1",null);
        assertThat(ids(first)).containsExactly(newest);
        assertThat(cancel(customer,middle).getResponse().getStatus()).isEqualTo(200);
        var next=page(customer,"CONFIRMED","10",value(first,"$.nextCursor"));
        assertThat(ids(next)).containsExactly(oldest);
        assertThat((Boolean)value(next,"$.hasNext")).isFalse();
    }

    @Test
    void ordinaryHistoryReadsDoNotMutateBookingOrAllocationState() throws Exception {
        var f=fixture("STANDARD");var customer=actor(Role.USER);
        UUID original=book(customer,f,0,true);book(customer,f,0,false);
        var before=jdbc.queryForList("SELECT * FROM bookings WHERE show_id=? ORDER BY id",f.show());
        var claims=jdbc.queryForList("SELECT * FROM show_seats WHERE show_id=? ORDER BY id",f.show());
        var allocations=jdbc.queryForList("SELECT * FROM booking_allocations WHERE show_id=? ORDER BY show_seat_id",f.show());
        page(customer,null,"1",null);page(customer,"CANCELLED","100",null);page(customer,"CONFIRMED","100",null);
        assertThat(jdbc.queryForList("SELECT * FROM bookings WHERE show_id=? ORDER BY id",f.show())).isEqualTo(before);
        assertThat(jdbc.queryForList("SELECT * FROM show_seats WHERE show_id=? ORDER BY id",f.show())).isEqualTo(claims);
        assertThat(jdbc.queryForList("SELECT * FROM booking_allocations WHERE show_id=? ORDER BY show_seat_id",f.show())).isEqualTo(allocations);
        mvc.perform(get(bookingPath(original)).header("Authorization",bearer(customer)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("CANCELLED"));
    }

    private UUID book(Actor customer,Fixture f,int index,boolean cancel) throws Exception {
        UUID hold=createHold(customer,f,UUID.randomUUID(),List.of(f.seats().get(index)));
        var result=confirm(customer,hold);
        assertThat(result.getResponse().getStatus()).isEqualTo(201);
        UUID booking=id(result);
        if(cancel)assertThat(cancel(customer,booking).getResponse().getStatus()).isEqualTo(200);
        return booking;
    }

    private MvcResult cancel(Actor customer,UUID booking) throws Exception {
        return mvc.perform(put(bookingPath(booking)+"/cancellation").header("Authorization",bearer(customer))).andReturn();
    }

    private MvcResult page(Actor customer,String filter,String limit,String cursor) throws Exception {
        var request=get("/api/v1/bookings").header("Authorization",bearer(customer));
        if(filter!=null)request.param("status",filter);
        if(limit!=null)request.param("limit",limit);
        if(cursor!=null)request.param("cursor",cursor);
        return mvc.perform(request).andExpect(status().isOk()).andReturn();
    }

    private void invalid(Actor customer,String filter,String limit,String cursor) throws Exception {
        var request=get("/api/v1/bookings").header("Authorization",bearer(customer));
        if(filter!=null)request.param("status",filter);
        if(limit!=null)request.param("limit",limit);
        if(cursor!=null)request.param("cursor",cursor);
        mvc.perform(request).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_BOOKING_HISTORY_QUERY"));
    }

    private static List<UUID> ids(MvcResult result) throws Exception {
        List<String> ids=value(result,"$.items[*].id");
        return ids.stream().map(UUID::fromString).toList();
    }

    private List<UUID> ordered(Actor customer,String filter) {
        if(filter==null)return jdbc.queryForList(
                "SELECT id FROM bookings WHERE customer_id=? ORDER BY confirmed_at DESC,id DESC",UUID.class,customer.id());
        return jdbc.queryForList("SELECT id FROM bookings WHERE customer_id=? AND status=? ORDER BY confirmed_at DESC,id DESC",
                UUID.class,customer.id(),filter);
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
