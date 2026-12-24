package com.moneylens.backend.auth.google;

import com.moneylens.backend.auth.AuthService;
import com.moneylens.backend.auth.JwtService;
import com.moneylens.backend.auth.dto.GoogleLoginRequest;
import com.moneylens.backend.auth.dto.LoginResponse;
import com.moneylens.backend.user.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class GoogleAuthServiceTest {

    private UserRepository userRepository;
    private JwtService jwtService;
    private GoogleAuthProperties properties;
    private GoogleTokenVerifier tokenVerifier;
    private AuthService authService;

    private static final String SUB = "google-sub-123456789";
    private static final String EMAIL = "user@example.com";
    private static final String FULL_NAME = "Test Google User";
    private static final String VALID_TOKEN = "valid.jwt.id-token";

    @BeforeEach
    void setUp() {
        userRepository = Mockito.mock(UserRepository.class);
        jwtService = Mockito.mock(JwtService.class);
        properties = new GoogleAuthProperties();
        properties.setEnabled(true);
        properties.setClientId("test-client-id.apps.googleusercontent.com");
        tokenVerifier = Mockito.mock(GoogleTokenVerifier.class);

        authService = new AuthService(
                userRepository,
                jwtService,
                30L,
                properties,
                tokenVerifier
        );
    }

    @Test
    @DisplayName("Service disabled returns 503 SERVICE_UNAVAILABLE")
    void testGoogleSignInDisabled_Returns503() {
        properties.setEnabled(false);
        var request = new GoogleLoginRequest(VALID_TOKEN);

        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () -> authService.loginWithGoogle(request));
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, ex.getStatusCode());
        assertTrue(ex.getReason().contains("chua duoc kich hoat"));
    }

    @Test
    @DisplayName("Blank or null idToken returns 400 BAD_REQUEST")
    void testBlankToken_Returns400() {
        ResponseStatusException ex1 = assertThrows(ResponseStatusException.class, () ->
                authService.loginWithGoogle(new GoogleLoginRequest("")));
        assertEquals(HttpStatus.BAD_REQUEST, ex1.getStatusCode());

        ResponseStatusException ex2 = assertThrows(ResponseStatusException.class, () ->
                authService.loginWithGoogle(new GoogleLoginRequest("   ")));
        assertEquals(HttpStatus.BAD_REQUEST, ex2.getStatusCode());
    }

    @Test
    @DisplayName("Valid token for new user creates GOOGLE account and issues MoneyLens JWT")
    void testValidToken_NewUser_CreatesGoogleAccount() {
        when(tokenVerifier.verify(VALID_TOKEN))
                .thenReturn(new GoogleIdTokenClaims(SUB, EMAIL, true, FULL_NAME, "https://picture.url"));
        when(userRepository.findGoogleUserByGoogleId(SUB))
                .thenReturn(Optional.empty());
        when(userRepository.findUserSummaryByEmail(EMAIL))
                .thenReturn(Optional.empty());
        when(userRepository.createGoogleUser(FULL_NAME, EMAIL, SUB))
                .thenReturn(501L);
        when(jwtService.generateAccessToken(501L))
                .thenReturn("moneylens-jwt-token-501");

        LoginResponse response = authService.loginWithGoogle(new GoogleLoginRequest(VALID_TOKEN));

        assertNotNull(response);
        assertEquals(501L, response.userId());
        assertEquals(FULL_NAME, response.fullName());
        assertEquals(EMAIL, response.email());
        assertEquals("moneylens-jwt-token-501", response.accessToken());
        assertEquals("Bearer", response.tokenType());
        assertEquals(1800L, response.expiresIn());

        verify(userRepository, times(1)).createGoogleUser(FULL_NAME, EMAIL, SUB);
    }

    @Test
    @DisplayName("Valid token for existing active GOOGLE user logs in without creating new row")
    void testValidToken_ExistingGoogleUser_ReturnsJwt() {
        when(tokenVerifier.verify(VALID_TOKEN))
                .thenReturn(new GoogleIdTokenClaims(SUB, EMAIL, true, FULL_NAME, null));
        when(userRepository.findGoogleUserByGoogleId(SUB))
                .thenReturn(Optional.of(new UserRepository.GoogleUser(302L, "Existing Name", EMAIL, SUB, "ACTIVE")));
        when(jwtService.generateAccessToken(302L))
                .thenReturn("moneylens-jwt-token-302");

        LoginResponse response = authService.loginWithGoogle(new GoogleLoginRequest(VALID_TOKEN));

        assertNotNull(response);
        assertEquals(302L, response.userId());
        assertEquals("Existing Name", response.fullName());
        assertEquals(EMAIL, response.email());
        assertEquals("moneylens-jwt-token-302", response.accessToken());

        verify(userRepository, never()).createGoogleUser(any(), any(), any());
    }

    @Test
    @DisplayName("Email collision with LOCAL account returns 409 CONFLICT and never links or changes password")
    void testEmailCollision_LocalUser_Returns409Conflict() {
        when(tokenVerifier.verify(VALID_TOKEN))
                .thenReturn(new GoogleIdTokenClaims(SUB, EMAIL, true, FULL_NAME, null));
        when(userRepository.findGoogleUserByGoogleId(SUB))
                .thenReturn(Optional.empty());
        when(userRepository.findUserSummaryByEmail(EMAIL))
                .thenReturn(Optional.of(new UserRepository.UserSummary(101L, "Local User", EMAIL, "LOCAL", "ACTIVE")));

        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () ->
                authService.loginWithGoogle(new GoogleLoginRequest(VALID_TOKEN)));

        assertEquals(HttpStatus.CONFLICT, ex.getStatusCode());
        assertTrue(ex.getReason().contains("Email nay da duoc dang ky bang mat khau"));

        // Strictly verify NO account creation and NO password update
        verify(userRepository, never()).createGoogleUser(any(), any(), any());
        verify(userRepository, never()).updatePasswordHash(anyLong(), any());
    }

    @Test
    @DisplayName("Email collision with another GOOGLE sub returns 409 CONFLICT")
    void testEmailCollision_DifferentGoogleSub_Returns409Conflict() {
        when(tokenVerifier.verify(VALID_TOKEN))
                .thenReturn(new GoogleIdTokenClaims(SUB, EMAIL, true, FULL_NAME, null));
        when(userRepository.findGoogleUserByGoogleId(SUB))
                .thenReturn(Optional.empty());
        when(userRepository.findUserSummaryByEmail(EMAIL))
                .thenReturn(Optional.of(new UserRepository.UserSummary(102L, "Other Google", EMAIL, "GOOGLE", "ACTIVE")));

        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () ->
                authService.loginWithGoogle(new GoogleLoginRequest(VALID_TOKEN)));

        assertEquals(HttpStatus.CONFLICT, ex.getStatusCode());
        assertTrue(ex.getReason().contains("Thong tin xac thuc Google khong khop"));
    }

    @Test
    @DisplayName("Locked or Deleted GOOGLE account returns 403 FORBIDDEN")
    void testGoogleUser_LockedOrDeleted_Returns403Forbidden() {
        when(tokenVerifier.verify(VALID_TOKEN))
                .thenReturn(new GoogleIdTokenClaims(SUB, EMAIL, true, FULL_NAME, null));
        when(userRepository.findGoogleUserByGoogleId(SUB))
                .thenReturn(Optional.of(new UserRepository.GoogleUser(302L, FULL_NAME, EMAIL, SUB, "LOCKED")));

        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () ->
                authService.loginWithGoogle(new GoogleLoginRequest(VALID_TOKEN)));

        assertEquals(HttpStatus.FORBIDDEN, ex.getStatusCode());
        assertTrue(ex.getReason().contains("Tai khoan da bi khoa hoac vo hieu hoa"));
    }

    @Test
    @DisplayName("Verifier failure propagates 401 UNAUTHORIZED")
    void testVerifierFailure_Propagates401() {
        when(tokenVerifier.verify(VALID_TOKEN))
                .thenThrow(new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Google ID Token khong hop le"));

        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () ->
                authService.loginWithGoogle(new GoogleLoginRequest(VALID_TOKEN)));

        assertEquals(HttpStatus.UNAUTHORIZED, ex.getStatusCode());
    }

    @Test
    @DisplayName("Concurrent creation duplicate key exception recovers and returns 200 + JWT")
    void testConcurrentCreation_RecoversGracefully() {
        when(tokenVerifier.verify(VALID_TOKEN))
                .thenReturn(new GoogleIdTokenClaims(SUB, EMAIL, true, FULL_NAME, null));
        when(userRepository.findGoogleUserByGoogleId(SUB))
                .thenReturn(Optional.empty()) // first check: not found
                .thenReturn(Optional.of(new UserRepository.GoogleUser(505L, FULL_NAME, EMAIL, SUB, "ACTIVE"))); // retry check: found
        when(userRepository.findUserSummaryByEmail(EMAIL))
                .thenReturn(Optional.empty());
        when(userRepository.createGoogleUser(FULL_NAME, EMAIL, SUB))
                .thenThrow(new DuplicateKeyException("Duplicate entry"));
        when(jwtService.generateAccessToken(505L))
                .thenReturn("moneylens-jwt-token-505");

        LoginResponse response = authService.loginWithGoogle(new GoogleLoginRequest(VALID_TOKEN));

        assertNotNull(response);
        assertEquals(505L, response.userId());
        assertEquals("moneylens-jwt-token-505", response.accessToken());
    }

    @Test
    @DisplayName("SessionMode enabled without SessionLoginService fails closed with 503 SERVICE_UNAVAILABLE")
    void testSessionModeEnabled_FailsClosedWith503() {
        var sessionMode = new com.moneylens.backend.auth.session.SessionMode(true);
        var serviceWithSession = new AuthService(
                userRepository,
                jwtService,
                30L,
                sessionMode,
                null,
                null,
                null,
                properties,
                tokenVerifier
        );

        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () ->
                serviceWithSession.loginWithGoogle(new GoogleLoginRequest(VALID_TOKEN)));

        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, ex.getStatusCode());
        assertTrue(ex.getReason().contains("SessionMode"));
    }

    @Test
    @DisplayName("SessionMode enabled with SessionLoginService creates GOOGLE session for new user without legacy JWT")
    void testSessionModeEnabled_NewGoogleUser_IssuesSessionAndRefreshToken() {
        var sessionMode = new com.moneylens.backend.auth.session.SessionMode(true);
        var sessionLogin = mock(com.moneylens.backend.auth.session.SessionLoginService.class);
        @SuppressWarnings("unchecked")
        org.springframework.beans.factory.ObjectProvider<com.moneylens.backend.auth.session.SessionLoginService> provider =
                mock(org.springframework.beans.factory.ObjectProvider.class);
        when(provider.getObject()).thenReturn(sessionLogin);

        var serviceWithSession = new AuthService(
                userRepository,
                jwtService,
                30L,
                sessionMode,
                provider,
                null,
                null,
                properties,
                tokenVerifier
        );

        when(tokenVerifier.verify(VALID_TOKEN))
                .thenReturn(new GoogleIdTokenClaims(SUB, EMAIL, true, FULL_NAME, null));
        when(userRepository.findGoogleUserByGoogleId(SUB)).thenReturn(Optional.empty());
        when(userRepository.findUserSummaryByEmail(EMAIL)).thenReturn(Optional.empty());
        when(userRepository.createGoogleUser(FULL_NAME, EMAIL, SUB)).thenReturn(701L);

        var expectedGoogleUser = new UserRepository.GoogleUser(701L, FULL_NAME, EMAIL, SUB, "ACTIVE");
        var sessionResult = mock(com.moneylens.backend.auth.session.SessionLoginService.Result.class);
        when(sessionResult.accessToken()).thenReturn("session-google-access-701");
        when(sessionResult.refreshToken()).thenReturn("session-google-refresh-701");
        when(sessionResult.refreshExpiresIn()).thenReturn(604800L);
        when(sessionLogin.issueGoogle(expectedGoogleUser)).thenReturn(sessionResult);

        LoginResponse response = serviceWithSession.loginWithGoogle(new GoogleLoginRequest(VALID_TOKEN));

        assertEquals(701L, response.userId());
        assertEquals("session-google-access-701", response.accessToken());
        assertEquals("session-google-refresh-701", response.refreshToken());
        assertEquals(604800L, response.refreshExpiresIn());
        assertEquals(1800L, response.expiresIn());
        verify(sessionLogin, times(1)).issueGoogle(expectedGoogleUser);
        verify(sessionLogin, never()).issue(any());
        verifyNoInteractions(jwtService);
    }

    @Test
    @DisplayName("SessionMode enabled with SessionLoginService creates GOOGLE session for existing user and blocks LOCAL collision")
    void testSessionModeEnabled_ExistingGoogleAndLocalCollision() {
        var sessionMode = new com.moneylens.backend.auth.session.SessionMode(true);
        var sessionLogin = mock(com.moneylens.backend.auth.session.SessionLoginService.class);
        @SuppressWarnings("unchecked")
        org.springframework.beans.factory.ObjectProvider<com.moneylens.backend.auth.session.SessionLoginService> provider =
                mock(org.springframework.beans.factory.ObjectProvider.class);
        when(provider.getObject()).thenReturn(sessionLogin);

        var serviceWithSession = new AuthService(
                userRepository,
                jwtService,
                30L,
                sessionMode,
                provider,
                null,
                null,
                properties,
                tokenVerifier
        );

        var existingUser = new UserRepository.GoogleUser(702L, FULL_NAME, EMAIL, SUB, "ACTIVE");
        when(tokenVerifier.verify(VALID_TOKEN))
                .thenReturn(new GoogleIdTokenClaims(SUB, EMAIL, true, FULL_NAME, null));
        when(userRepository.findGoogleUserByGoogleId(SUB)).thenReturn(Optional.of(existingUser));
        var sessionResult = mock(com.moneylens.backend.auth.session.SessionLoginService.Result.class);
        when(sessionResult.accessToken()).thenReturn("session-google-access-702");
        when(sessionResult.refreshToken()).thenReturn("session-google-refresh-702");
        when(sessionResult.refreshExpiresIn()).thenReturn(604800L);
        when(sessionLogin.issueGoogle(existingUser)).thenReturn(sessionResult);

        LoginResponse existingRes = serviceWithSession.loginWithGoogle(new GoogleLoginRequest(VALID_TOKEN));
        assertEquals("session-google-access-702", existingRes.accessToken());
        assertEquals("session-google-refresh-702", existingRes.refreshToken());

        // Collision with LOCAL account must return 409 without creating any session
        String localEmail = "local@example.com";
        String sub2 = "google-sub-other";
        when(tokenVerifier.verify("tok-collision"))
                .thenReturn(new GoogleIdTokenClaims(sub2, localEmail, true, "Local Collision", null));
        when(userRepository.findGoogleUserByGoogleId(sub2)).thenReturn(Optional.empty());
        when(userRepository.findUserSummaryByEmail(localEmail))
                .thenReturn(Optional.of(new UserRepository.UserSummary(99L, "Local", localEmail, "LOCAL", "ACTIVE")));

        ResponseStatusException conflict = assertThrows(ResponseStatusException.class, () ->
                serviceWithSession.loginWithGoogle(new GoogleLoginRequest("tok-collision")));
        assertEquals(HttpStatus.CONFLICT, conflict.getStatusCode());
        verify(sessionLogin, times(1)).issueGoogle(any());
        verify(sessionLogin, never()).issue(any());
        verifyNoInteractions(jwtService);
    }
}

