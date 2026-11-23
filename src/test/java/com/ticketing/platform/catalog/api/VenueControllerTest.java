package com.ticketing.platform.catalog.api;

import com.ticketing.platform.catalog.service.VenueService;
import com.ticketing.platform.common.api.GlobalExceptionHandler;
import com.ticketing.platform.common.api.PageResponse;
import com.ticketing.platform.common.exception.ResourceNotFoundException;
import com.ticketing.platform.security.SecurityConfig;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(VenueController.class)
@Import({SecurityConfig.class, GlobalExceptionHandler.class})
class VenueControllerTest {
    @Autowired MockMvc mvc;
    @MockitoBean VenueService venues;
    @MockitoBean JwtDecoder decoder;

    private static final String VALID = """
            {"name":"Demo Hall","city":"Ankola","address":"Demo Road","timeZone":"Asia/Kolkata"}
            """;

    @Test
    void anonymousCreationReturnsUnauthorized() throws Exception {
        mvc.perform(post("/api/v1/venues").contentType(MediaType.APPLICATION_JSON).content(VALID))
                .andExpect(status().isUnauthorized());
        verifyNoInteractions(venues);
    }

    @Test
    void creationUsesIdentityFromJwtAndReturnsLocation() throws Exception {
        UUID owner = UUID.randomUUID();
        VenueResponse response = response();
        when(venues.create(any(), eq(owner))).thenReturn(response);
        mvc.perform(post("/api/v1/venues").with(jwt().jwt(j -> j.subject(owner.toString())))
                        .contentType(MediaType.APPLICATION_JSON).content(VALID))
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", "/api/v1/venues/" + response.id()))
                .andExpect(jsonPath("$.timeZone").value("Asia/Kolkata"));
        verify(venues).create(any(), eq(owner));
    }

    @Test
    void publicListReturnsPageEnvelope() throws Exception {
        when(venues.list("Ankola", 0, 20)).thenReturn(
                new PageResponse<>(List.of(response()), 0, 20, 1, 1));
        mvc.perform(get("/api/v1/venues").param("city", "Ankola"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].name").value("Demo Hall"))
                .andExpect(jsonPath("$.totalElements").value(1));
    }

    @Test
    void missingVenueReturnsNotFoundProblem() throws Exception {
        UUID id = UUID.randomUUID();
        when(venues.get(id)).thenThrow(new ResourceNotFoundException("Venue"));
        mvc.perform(get("/api/v1/venues/" + id))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.detail").value("Venue not found."));
    }

    @Test
    void rejectsOversizedPagesBeforeCallingService() throws Exception {
        mvc.perform(get("/api/v1/venues").param("size", "101"))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(venues);
    }

    @Test
    void rejectsBlankNameBeforeCallingService() throws Exception {
        mvc.perform(post("/api/v1/venues")
                        .with(jwt().jwt(j -> j.subject(UUID.randomUUID().toString())))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":" ","city":"Ankola","address":"Road","timeZone":"Asia/Kolkata"}
                                """))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(venues);
    }

    private VenueResponse response() {
        return new VenueResponse(UUID.randomUUID(), "Demo Hall", "Ankola", "Demo Road",
                "Asia/Kolkata", Instant.now());
    }
}
