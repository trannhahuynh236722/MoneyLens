package com.moneylens.backend.auth;

import com.moneylens.backend.auth.dto.LoginRequest;
import com.moneylens.backend.user.UserRepository;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AuthServiceTest {
    private final UserRepository users = mock(UserRepository.class);
    private final JwtService tokens = mock(JwtService.class);
    private final AuthService service = new AuthService(users, tokens, 30);
    private final String email = "unit-test@example.com";
    private final String password = "UnitTestPassword123!";

    private void localUser(String status) {
        when(users.findLocalUserByEmail(email)).thenReturn(Optional.of(
                new UserRepository.LocalUser(7, "Unit Test", email,
                        new BCryptPasswordEncoder(4).encode(password), status)));
    }

    @Test
    void wrongPasswordReturnsUnauthorizedWithoutIssuingToken() {
        localUser("ACTIVE");
        var error = assertThrows(ResponseStatusException.class,
                () -> service.login(new LoginRequest(email, "wrong-password")));
        assertEquals(HttpStatus.UNAUTHORIZED, error.getStatusCode());
        verifyNoInteractions(tokens);
    }

    @Test
    void unknownUserReturnsUnauthorized() {
        when(users.findLocalUserByEmail(email)).thenReturn(Optional.empty());
        var error = assertThrows(ResponseStatusException.class,
                () -> service.login(new LoginRequest(email, password)));
        assertEquals(HttpStatus.UNAUTHORIZED, error.getStatusCode());
        verifyNoInteractions(tokens);
    }

    @Test
    void inactiveUserReturnsUnauthorized() {
        localUser("DELETED");
        var error = assertThrows(ResponseStatusException.class,
                () -> service.login(new LoginRequest(email, password)));
        assertEquals(HttpStatus.UNAUTHORIZED, error.getStatusCode());
        verifyNoInteractions(tokens);
    }

    @Test
    void validPasswordReturnsUserAndTokenContract() {
        localUser("ACTIVE");
        when(tokens.generateAccessToken(7)).thenReturn("unit-test-token");
        var response = service.login(new LoginRequest(" UNIT-TEST@EXAMPLE.COM ", password));
        assertEquals(7, response.userId());
        assertEquals("Unit Test", response.fullName());
        assertEquals(email, response.email());
        assertEquals("Bearer", response.tokenType());
        assertEquals(1800, response.expiresIn());
        assertEquals("unit-test-token", response.accessToken());
    }

    @Test
    void registerTrimsAndNormalizesBeforePersistingBcrypt() {
        when(users.createLocalUser(eq("QA User"), eq(email), anyString())).thenReturn(9L);
        var response = service.register(new com.moneylens.backend.auth.dto.RegisterRequest(
                " QA User ", " UNIT-TEST@EXAMPLE.COM ", password));
        var hash = org.mockito.ArgumentCaptor.forClass(String.class);
        verify(users).createLocalUser(eq("QA User"), eq(email), hash.capture());
        assertTrue(hash.getValue().startsWith("$2a$12$"));
        assertTrue(new BCryptPasswordEncoder().matches(password, hash.getValue()));
        assertEquals(9L, response.userId());
        assertEquals(email, response.email());
        assertEquals("QA User", response.fullName());
        verifyNoInteractions(tokens);
    }

    @Test
    void registerDatabaseFailureIsNotMisclassifiedAsDuplicate() {
        when(users.createLocalUser(anyString(), anyString(), anyString())).thenThrow(
                new org.springframework.jdbc.CannotGetJdbcConnectionException("unavailable"));
        assertThrows(org.springframework.jdbc.CannotGetJdbcConnectionException.class,
                () -> service.register(new com.moneylens.backend.auth.dto.RegisterRequest(
                        "QA User", email, password)));
        verifyNoInteractions(tokens);
    }

    @Test
    void databaseFailureMustNotBeReportedAsInvalidCredentials() {
        when(users.findLocalUserByEmail(email)).thenThrow(
                new org.springframework.jdbc.CannotGetJdbcConnectionException("unavailable"));
        assertThrows(org.springframework.jdbc.CannotGetJdbcConnectionException.class,
                () -> service.login(new LoginRequest(email, password)));
        verifyNoInteractions(tokens);
    }
}
