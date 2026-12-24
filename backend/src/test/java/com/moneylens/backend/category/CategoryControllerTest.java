package com.moneylens.backend.category;

import com.moneylens.backend.category.CategoryRepository.CategoryRow;
import com.moneylens.backend.config.JwtConfig;
import com.moneylens.backend.config.SecurityConfig;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.MockMvcPrint;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

@WebMvcTest(controllers = CategoryController.class, properties = {
        "moneylens.jwt.secret=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
        "moneylens.jwt.issuer=moneylens-backend"
})
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@Import({
        SecurityConfig.class,
        JwtConfig.class,
        CategoryService.class,
        AuthenticatedUserResolver.class,
        CategoryExceptionHandler.class,
        CategoryControllerTest.SecurityInfrastructure.class
})
class CategoryControllerTest {

    @TestConfiguration(proxyBeanMethods = false)
    @EnableWebSecurity
    static class SecurityInfrastructure {
        @org.springframework.context.annotation.Bean
        com.moneylens.backend.auth.session.SessionMode sessionMode() {
            return new com.moneylens.backend.auth.session.SessionMode(false);
        }

        @org.springframework.context.annotation.Bean
        com.moneylens.backend.auth.session.SessionRepository sessionRepository() {
            return mock(com.moneylens.backend.auth.session.SessionRepository.class);
        }

        @org.springframework.context.annotation.Bean
        java.time.Clock sessionClock() {
            return java.time.Clock.systemUTC();
        }
    }

    @Autowired private MockMvc mvc;
    @Autowired private JwtEncoder encoder;
    @MockitoBean private CategoryRepository repository;

    private String token(JwtEncoder signer, String subject, String issuer, Instant expiry) {
        var claims = JwtClaimsSet.builder()
                .issuer(issuer)
                .subject(subject)
                .issuedAt(Instant.now().minusSeconds(7200))
                .expiresAt(expiry)
                .build();
        return signer.encode(JwtEncoderParameters.from(
                JwsHeader.with(MacAlgorithm.HS256).type("JWT").build(),
                claims
        )).getTokenValue();
    }

    private String validToken(String subject) {
        return token(encoder, subject, "moneylens-backend", Instant.now().plusSeconds(1800));
    }

    @Test
    void jwtRequiredForAllCategoryEndpoints() throws Exception {
        assertEquals(401, mvc.perform(get("/api/v1/finance/categories")).andReturn().getResponse().getStatus());
        assertEquals(401, mvc.perform(post("/api/v1/finance/categories")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"type\":\"EXPENSE\",\"name\":\"Food\"}"))
                .andReturn().getResponse().getStatus());
        assertEquals(401, mvc.perform(put("/api/v1/finance/categories/11")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"type\":\"EXPENSE\",\"name\":\"Food\"}"))
                .andReturn().getResponse().getStatus());
        assertEquals(401, mvc.perform(patch("/api/v1/finance/categories/11/archive")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"archived\":true}"))
                .andReturn().getResponse().getStatus());
        verifyNoInteractions(repository);
    }

    @Test
    void invalidJwtRejectedBeforeService() throws Exception {
        byte[] otherKey = new byte[32];
        Arrays.fill(otherKey, (byte) 42);
        var otherSigner = new JwtConfig().jwtEncoder(new SecretKeySpec(otherKey, "HmacSHA256"));
        List<String> invalidTokens = List.of(
                "invalid-test-token",
                token(encoder, "101", "moneylens-backend", Instant.now().minusSeconds(3600)),
                token(otherSigner, "101", "moneylens-backend", Instant.now().plusSeconds(1800)),
                token(encoder, "101", "wrong-issuer", Instant.now().plusSeconds(1800))
        );
        for (String value : invalidTokens) {
            assertEquals(401, mvc.perform(get("/api/v1/finance/categories")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + value))
                    .andReturn().getResponse().getStatus());
        }
        assertEquals(401, mvc.perform(get("/api/v1/finance/categories")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + validToken("not-a-user")))
                .andReturn().getResponse().getStatus());
        verifyNoInteractions(repository);
    }

    @Test
    void getReturnsSystemAndOwnedActiveAndArchivedCategoriesForAuthenticatedUserOnly() throws Exception {
        when(repository.findVisibleCategories(101L, null, true)).thenReturn(List.of(
                new CategoryRow(10L, null, "Ăn uống", "EXPENSE", "food", "#FFE9CF", true, true),
                new CategoryRow(11L, 101L, "Cà phê", "EXPENSE", "food", "#E3F1FF", false, true),
                new CategoryRow(13L, 101L, "Cũ", "EXPENSE", null, null, false, false),
                new CategoryRow(14L, 101L, "Lương", "INCOME", "wallet", "#E3F3ED", false, true)
        ));

        var res = mvc.perform(get("/api/v1/finance/categories")
                .param("userId", "202")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + validToken("101")))
                .andReturn().getResponse();

        assertEquals(200, res.getStatus());
        String body = res.getContentAsString();
        assertTrue(body.contains("\"ownership\":\"SYSTEM\""));
        assertTrue(body.contains("\"systemCategory\":true"));
        assertTrue(body.contains("\"ownership\":\"USER\""));
        assertTrue(body.contains("\"systemCategory\":false"));
        assertTrue(body.contains("\"defaultCategory\":true"));
        assertTrue(body.contains("\"archived\":true"));
        assertTrue(body.contains("\"type\":\"INCOME\""));
        assertFalse(body.contains("\"userId\""));
        verify(repository).findVisibleCategories(101L, null, true);
        verify(repository, never()).findVisibleCategories(eq(202L), any(), anyBoolean());
    }

    @Test
    void postValidCategoryReturns201AndRejectsUnknownFieldsWith400() throws Exception {
        when(repository.lockUser(101L)).thenReturn(true);
        when(repository.findUserCategories(101L)).thenReturn(List.of());
        when(repository.insertUserCategory(101L, "Thưởng", "INCOME", "wallet", "#E3F3ED", false)).thenReturn(21L);
        when(repository.findByIdAndUserId(21L, 101L)).thenReturn(Optional.of(
                new CategoryRow(21L, 101L, "Thưởng", "INCOME", "wallet", "#E3F3ED", false, true)));

        var created = mvc.perform(post("/api/v1/finance/categories")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + validToken("101"))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"type\":\"INCOME\",\"name\":\"Thưởng\",\"iconKey\":\"wallet\",\"colorHex\":\"#e3f3ed\"}"))
                .andReturn().getResponse();
        assertEquals(201, created.getStatus());
        assertTrue(created.getContentAsString().contains("\"categoryId\":21"));
        assertTrue(created.getContentAsString().contains("\"colorHex\":\"#E3F3ED\""));

        var rejectedUnknown = mvc.perform(post("/api/v1/finance/categories")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + validToken("101"))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"type\":\"EXPENSE\",\"name\":\"Test\",\"userId\":888}"))
                .andReturn().getResponse();
        assertEquals(400, rejectedUnknown.getStatus());
        assertEquals("no-store", rejectedUnknown.getHeader(HttpHeaders.CACHE_CONTROL));
        assertFalse(rejectedUnknown.getContentAsString().contains("888"));
    }

    @Test
    void putAndPatchEnforceSystem403AndForeign404() throws Exception {
        when(repository.lockUser(101L)).thenReturn(true);
        when(repository.findUserCategories(101L)).thenReturn(List.of());
        when(repository.findByIdForUpdate(10L)).thenReturn(Optional.of(
                new CategoryRow(10L, null, "System", "EXPENSE", null, null, false, true)));
        when(repository.findByIdForUpdate(12L)).thenReturn(Optional.of(
                new CategoryRow(12L, 888L, "Secret User B Category", "EXPENSE", null, null, false, true)));

        var sysPut = mvc.perform(put("/api/v1/finance/categories/10")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + validToken("101"))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"type\":\"EXPENSE\",\"name\":\"Hack System\"}"))
                .andReturn().getResponse();
        assertEquals(403, sysPut.getStatus());

        var foreignPut = mvc.perform(put("/api/v1/finance/categories/12")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + validToken("101"))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"type\":\"EXPENSE\",\"name\":\"Hack Foreign\"}"))
                .andReturn().getResponse();
        assertEquals(404, foreignPut.getStatus());
        assertFalse(foreignPut.getContentAsString().contains("Secret"));
        assertFalse(foreignPut.getContentAsString().contains("888"));

        var sysArchive = mvc.perform(patch("/api/v1/finance/categories/10/archive")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + validToken("101"))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"archived\":true}"))
                .andReturn().getResponse();
        assertEquals(403, sysArchive.getStatus());

        var foreignArchive = mvc.perform(patch("/api/v1/finance/categories/12/archive")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + validToken("101"))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"archived\":true}"))
                .andReturn().getResponse();
        assertEquals(404, foreignArchive.getStatus());
    }
}
