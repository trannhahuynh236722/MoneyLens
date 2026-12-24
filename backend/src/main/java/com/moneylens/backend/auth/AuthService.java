
package com.moneylens.backend.auth;

import com.moneylens.backend.auth.dto.GoogleLoginRequest;
import com.moneylens.backend.auth.dto.LoginRequest;
import com.moneylens.backend.auth.dto.LoginResponse;
import com.moneylens.backend.auth.dto.LogoutRequest;
import com.moneylens.backend.auth.dto.RefreshRequest;
import com.moneylens.backend.auth.dto.RefreshResponse;
import com.moneylens.backend.auth.dto.RegisterRequest;
import com.moneylens.backend.auth.dto.RegisterResponse;
import com.moneylens.backend.auth.google.GoogleAuthProperties;
import com.moneylens.backend.auth.google.GoogleTokenVerifier;
import com.moneylens.backend.auth.session.RefreshTokenRotationService;
import com.moneylens.backend.auth.session.SessionRevocationService;
import com.moneylens.backend.user.UserRepository;

import com.moneylens.backend.auth.security.Utf8PasswordValidator;
import java.util.Locale;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
public class AuthService {

    private final UserRepository userRepository;
    private final JwtService jwtService;
    private final long accessTokenMinutes;
    private final com.moneylens.backend.auth.session.SessionMode sessionMode;
    private final com.moneylens.backend.auth.session.SessionLoginService sessionLogin;
    private final RefreshTokenRotationService refreshRotation;
    private final SessionRevocationService sessionRevocation;
    private final GoogleAuthProperties googleAuthProperties;
    private final GoogleTokenVerifier googleTokenVerifier;

    private final BCryptPasswordEncoder passwordEncoder =
            new BCryptPasswordEncoder(12);

    public AuthService(
            UserRepository userRepository,
            JwtService jwtService,
            @Value("${moneylens.jwt.access-token-minutes}")
            long accessTokenMinutes
    ) {
        this(userRepository, jwtService, accessTokenMinutes, (com.moneylens.backend.auth.session.SessionMode) null, (com.moneylens.backend.auth.session.SessionLoginService) null, (RefreshTokenRotationService) null, (SessionRevocationService) null, null, null);
    }

    public AuthService(
            UserRepository userRepository,
            JwtService jwtService,
            @Value("${moneylens.jwt.access-token-minutes}")
            long accessTokenMinutes,
            GoogleAuthProperties googleAuthProperties,
            GoogleTokenVerifier googleTokenVerifier
    ) {
        this(userRepository, jwtService, accessTokenMinutes, (com.moneylens.backend.auth.session.SessionMode) null, (com.moneylens.backend.auth.session.SessionLoginService) null, (RefreshTokenRotationService) null, (SessionRevocationService) null, googleAuthProperties, googleTokenVerifier);
    }

    public AuthService(UserRepository users, JwtService jwt,
            long minutes,
            com.moneylens.backend.auth.session.SessionMode mode,
            org.springframework.beans.factory.ObjectProvider<com.moneylens.backend.auth.session.SessionLoginService> sessions,
            org.springframework.beans.factory.ObjectProvider<RefreshTokenRotationService> rotations,
            org.springframework.beans.factory.ObjectProvider<SessionRevocationService> revocations) {
        this(users, jwt, minutes, mode, sessions, rotations, revocations, null, null);
    }

    @org.springframework.beans.factory.annotation.Autowired
    public AuthService(UserRepository users, JwtService jwt,
            @Value("${moneylens.jwt.access-token-minutes}") long minutes,
            com.moneylens.backend.auth.session.SessionMode mode,
            org.springframework.beans.factory.ObjectProvider<com.moneylens.backend.auth.session.SessionLoginService> sessions,
            org.springframework.beans.factory.ObjectProvider<RefreshTokenRotationService> rotations,
            org.springframework.beans.factory.ObjectProvider<SessionRevocationService> revocations,
            @org.springframework.beans.factory.annotation.Autowired(required = false)
            GoogleAuthProperties googleAuthProperties,
            @org.springframework.beans.factory.annotation.Autowired(required = false)
            GoogleTokenVerifier googleTokenVerifier) {
        this(users, jwt, minutes,
                mode,
                (mode != null && mode.enabled() && sessions != null) ? sessions.getObject() : null,
                (mode != null && mode.enabled() && rotations != null) ? rotations.getObject() : null,
                (mode != null && mode.enabled() && revocations != null) ? revocations.getObject() : null,
                googleAuthProperties,
                googleTokenVerifier);
    }

    private AuthService(UserRepository userRepository, JwtService jwtService, long accessTokenMinutes,
            com.moneylens.backend.auth.session.SessionMode sessionMode,
            com.moneylens.backend.auth.session.SessionLoginService sessionLogin,
            RefreshTokenRotationService refreshRotation,
            SessionRevocationService sessionRevocation,
            GoogleAuthProperties googleAuthProperties,
            GoogleTokenVerifier googleTokenVerifier) {
        this.sessionMode = sessionMode;
        this.sessionLogin = sessionLogin;
        this.refreshRotation = refreshRotation;
        this.sessionRevocation = sessionRevocation;
        this.userRepository = userRepository;
        this.jwtService = jwtService;
        this.accessTokenMinutes = accessTokenMinutes;
        this.googleAuthProperties = googleAuthProperties;
        this.googleTokenVerifier = googleTokenVerifier;
    }

    // ================================
    // DANG KY TAI KHOAN
    // ================================

    public RegisterResponse register(RegisterRequest request) {

        String fullName = request.fullName().trim();

        String email = request.email()
                .trim()
                .toLowerCase(Locale.ROOT);

        if (fullName.isEmpty()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Ho ten khong duoc de trong"
            );
        }

        if (Utf8PasswordValidator.exceedsLimit(request.password())) {

            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Mat khau qua dai"
            );
        }

        String passwordHash =
                passwordEncoder.encode(request.password());

        try {
            long userId = userRepository.createLocalUser(
                    fullName,
                    email,
                    passwordHash
            );

            return new RegisterResponse(
                    userId,
                    fullName,
                    email
            );

        } catch (DuplicateKeyException ex) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Email da duoc su dung"
            );
        }
    }

    // ================================
    // DANG NHAP VA CAP JWT
    // ================================

    public LoginResponse login(LoginRequest request) {

        // Reject before repository access/BCrypt, including direct service callers.
        if (Utf8PasswordValidator.exceedsLimit(request.password())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Mat khau qua dai");
        }

        String email = request.email()
                .trim()
                .toLowerCase(Locale.ROOT);

        var user = userRepository
                .findLocalUserByEmail(email)
                .orElse(null);

        // Xac thuc tai khoan
        if (user == null
                || user.passwordHash() == null
                || !passwordEncoder.matches(
                request.password(),
                user.passwordHash())
                || !"ACTIVE".equals(user.accountStatus())) {

            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    "Thong tin dang nhap khong hop le"
            );
        }

        if (sessionMode != null && sessionMode.enabled() && sessionLogin == null) {
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "Dich vu quan ly phien chua san sang (SessionMode)"
            );
        }

        if (sessionLogin != null) {
            var session = sessionLogin.issue(user);
            return new LoginResponse(user.userId(), user.fullName(), user.email(),
                    session.accessToken(), "Bearer", accessTokenMinutes * 60L,
                    session.refreshToken(), session.refreshExpiresIn());
        }

        // Legacy mode is retained only while the QA opt-in is OFF.
        String accessToken =
                jwtService.generateAccessToken(user.userId());

        long expiresIn = accessTokenMinutes * 60L;

        // Tra thong tin nguoi dung va JWT
        return new LoginResponse(
                user.userId(),
                user.fullName(),
                user.email(),
                accessToken,
                "Bearer",
                expiresIn
        );
    }

    // ================================
    // DANG NHAP BANG GOOGLE ID TOKEN
    // ================================

    public LoginResponse loginWithGoogle(GoogleLoginRequest request) {
        if (sessionMode != null && sessionMode.enabled() && sessionLogin == null) {
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "Dang nhap Google chua ho tro quan ly phien trang thai (SessionMode)"
            );
        }

        if (googleAuthProperties != null && !googleAuthProperties.isEnabled()) {
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "Dang nhap Google chua duoc kich hoat"
            );
        }

        if (googleTokenVerifier == null) {
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "Dich vu xac minh Google chua duoc cau hinh"
            );
        }

        if (request == null || request.idToken() == null || request.idToken().isBlank()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Google ID Token khong hop le"
            );
        }

        var claims = googleTokenVerifier.verify(request.idToken());
        if (claims == null || claims.subject() == null || claims.subject().isBlank()) {
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    "Thong tin xac thuc Google khong hop le"
            );
        }

        String googleId = claims.subject().trim();
        String email = claims.email().trim().toLowerCase(Locale.ROOT);
        String fullName = (claims.name() != null && !claims.name().isBlank())
                ? claims.name().trim()
                : "Google User";

        // 1. Kiem tra tai khoan GOOGLE da ton tai theo google_id (sub)
        var existingGoogleUser = userRepository.findGoogleUserByGoogleId(googleId);
        if (existingGoogleUser.isPresent()) {
            var user = existingGoogleUser.get();
            if (!"ACTIVE".equals(user.accountStatus())) {
                throw new ResponseStatusException(
                        HttpStatus.FORBIDDEN,
                        "Tai khoan da bi khoa hoac vo hieu hoa"
                );
            }

            return issueGoogleLoginResponse(user);
        }

        // 2. Chua ton tai google_id, kiem tra xem email co bi trung voi bat ky user nao khong
        var existingSummary = userRepository.findUserSummaryByEmail(email);
        if (existingSummary.isPresent()) {
            var existing = existingSummary.get();
            if ("LOCAL".equalsIgnoreCase(existing.authProvider())) {
                // TUYET DOI KHONG TU DONG LIEN KET HOAC CHIEM QUYEN TAI KHOAN LOCAL
                throw new ResponseStatusException(
                        HttpStatus.CONFLICT,
                        "Email nay da duoc dang ky bang mat khau. Vui long dang nhap bang mat khau."
                );
            } else {
                // Email ton tai duoi dang GOOGLE nhung google_id khong khop
                throw new ResponseStatusException(
                        HttpStatus.CONFLICT,
                        "Thong tin xac thuc Google khong khop voi tai khoan."
                );
            }
        }

        // 3. Email chua ton tai: Tao tai khoan GOOGLE moi
        try {
            long newUserId = userRepository.createGoogleUser(fullName, email, googleId);
            var newUser = new UserRepository.GoogleUser(newUserId, fullName, email, googleId, "ACTIVE");
            return issueGoogleLoginResponse(newUser);
        } catch (DuplicateKeyException ex) {
            // Phong ngua race condition: mot request dong thoi khac vua tao xong
            var raceUser = userRepository.findGoogleUserByGoogleId(googleId);
            if (raceUser.isPresent()) {
                var user = raceUser.get();
                if (!"ACTIVE".equals(user.accountStatus())) {
                    throw new ResponseStatusException(
                            HttpStatus.FORBIDDEN,
                            "Tai khoan da bi khoa hoac vo hieu hoa"
                    );
                }
                return issueGoogleLoginResponse(user);
            }
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Khong the tao tai khoan Google do xung dot du lieu"
            );
        }
    }

    private LoginResponse issueGoogleLoginResponse(UserRepository.GoogleUser user) {
        if (sessionMode != null && sessionMode.enabled()) {
            if (sessionLogin == null) {
                throw new ResponseStatusException(
                        HttpStatus.SERVICE_UNAVAILABLE,
                        "Dang nhap Google chua ho tro quan ly phien trang thai (SessionMode)"
                );
            }
            var session = sessionLogin.issueGoogle(user);
            return new LoginResponse(
                    user.userId(),
                    user.fullName(),
                    user.email(),
                    session.accessToken(),
                    "Bearer",
                    accessTokenMinutes * 60L,
                    session.refreshToken(),
                    session.refreshExpiresIn()
            );
        }

        String accessToken = jwtService.generateAccessToken(user.userId());
        long expiresIn = accessTokenMinutes * 60L;
        return new LoginResponse(
                user.userId(),
                user.fullName(),
                user.email(),
                accessToken,
                "Bearer",
                expiresIn
        );
    }

    // ================================
    // LAM MOI PHIEN VA XOAY VONG REFRESH TOKEN
    // ================================

    public RefreshResponse refresh(RefreshRequest request) {
        if (refreshRotation == null) {
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    "Thong tin lam moi phien khong hop le"
            );
        }

        var rotation = refreshRotation.rotate(request.refreshToken());
        if (rotation.status() != RefreshTokenRotationService.Status.ROTATED) {
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    "Thong tin lam moi phien khong hop le"
            );
        }

        String accessToken = jwtService.generateAccessToken(
                rotation.userId(),
                rotation.sessionId(),
                rotation.authVersion()
        );

        return new RefreshResponse(
                accessToken,
                rotation.token(),
                "Bearer",
                accessTokenMinutes * 60L,
                rotation.refreshExpiresIn()
        );
    }

    // ================================
    // DANG XUAT SESSION HIEN TAI
    // ================================

    public void logout(LogoutRequest request) {
        if (sessionRevocation == null) {
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    "Thong tin dang xuat khong hop le"
            );
        }

        if (!sessionRevocation.revokeCurrent(request.refreshToken())) {
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    "Thong tin dang xuat khong hop le"
            );
        }
    }

    // ================================
    // DANG XUAT TAT CA SESSION
    // ================================

    public void logoutAll(org.springframework.security.oauth2.jwt.Jwt jwt) {
        if (sessionRevocation == null || jwt == null) {
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    "Phien xac thuc khong hop le"
            );
        }

        Object subClaim = jwt.getClaims().get("sub");
        Object sidClaim = jwt.getClaims().get("sid");
        Object versionClaim = jwt.getClaims().get("auth_version");
        if (!(subClaim instanceof String sub) || !sub.matches("[1-9][0-9]{0,18}")
                || !(sidClaim instanceof String sid)
                || !(versionClaim instanceof Integer || versionClaim instanceof Long)) {
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    "Phien xac thuc khong hop le"
            );
        }

        long userId = Long.parseLong(sub);
        long authVersion = ((Number) versionClaim).longValue();
        final byte[] sessionId;
        try {
            sessionId = com.moneylens.backend.auth.session.SessionIdCodec.decode(sid);
        } catch (IllegalArgumentException invalid) {
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    "Phien xac thuc khong hop le"
            );
        }

        if (userId <= 0 || authVersion < 0
                || !sessionRevocation.revokeAll(userId, sessionId, authVersion)) {
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    "Phien xac thuc khong hop le"
            );
        }
    }
}
