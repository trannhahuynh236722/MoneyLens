package com.moneylens.backend.buddy;

import java.time.Clock;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class BuddyControllerContractTest {
    @AfterEach
    void clearAuthentication() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void androidPayloadReturnsExpectedEnvelopeAndStatuses() throws Exception {
        var quota = new BuddyQuota(Clock.systemUTC(), 1, 10);
        var service = new BuddyService(request -> "Xin chào", quota, true);
        var mvc = MockMvcBuilders.standaloneSetup(new BuddyController(service))
                .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver()).build();
        var jwt = Jwt.withTokenValue("mock").header("alg", "HS256").subject("1").build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt));
        String payload = """
                {"mode":"translate","messages":[{"role":"user","text":"Hello"}],
                 "targetLanguage":"vi","maxOutputTokens":384}
                """;
        mvc.perform(post("/api/buddy/assistant").contentType(MediaType.APPLICATION_JSON).content(payload))
                .andExpect(status().isOk()).andExpect(jsonPath("$.text").value("Xin chào"));
        mvc.perform(post("/api/buddy/assistant").contentType(MediaType.APPLICATION_JSON).content(payload))
                .andExpect(status().isTooManyRequests());
        mvc.perform(post("/api/buddy/assistant").contentType(MediaType.APPLICATION_JSON)
                .content(payload.replace("384", "385"))).andExpect(status().isBadRequest());
    }
}
