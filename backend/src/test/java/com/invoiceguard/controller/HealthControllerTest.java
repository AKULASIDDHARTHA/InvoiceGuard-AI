package com.invoiceguard.controller;

import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class HealthControllerTest {

    @Test
    void healthReturnsUpWithoutSecrets() throws Exception {
        Clock fixed = Clock.fixed(Instant.parse("2026-12-30T16:30:00Z"), ZoneOffset.UTC);
        MockMvc mockMvc = MockMvcBuilders.standaloneSetup(new HealthController(fixed)).build();

        mockMvc.perform(get("/api/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"))
                .andExpect(jsonPath("$.service").value("InvoiceGuard AI"))
                .andExpect(jsonPath("$.timestamp").value("2026-12-30T16:30:00Z"));
    }
}
