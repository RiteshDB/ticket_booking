package com.ticketing.platform.integration;

import com.ticketing.platform.TestcontainersConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {"booking.holds.sweeper-enabled=false", "app.payments.webhook.secret="})
@Import(TestcontainersConfiguration.class)
@AutoConfigureMockMvc
class PaymentWebhookDisabledIntegrationTest {
    @Autowired MockMvc mvc;

    @Test
    void withoutASecretTheEndpointIsSwitchedOffEvenForWellFormedRequests() throws Exception {
        mvc.perform(post("/api/v1/webhooks/payments").contentType(MediaType.APPLICATION_JSON)
                        .header("Payment-Signature", "t=1,v1=" + "0".repeat(64)).content("{}"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("WEBHOOK_NOT_CONFIGURED"));
    }
}

