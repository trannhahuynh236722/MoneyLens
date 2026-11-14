
package com.moneylens.backend.auth;

import com.moneylens.backend.auth.dto.LoginRequest;
import com.moneylens.backend.auth.dto.LoginResponse;
import com.moneylens.backend.auth.dto.RegisterRequest;
import com.moneylens.backend.auth.dto.RegisterResponse;
import com.moneylens.backend.user.UserRepository;

import java.nio.charset.StandardCharsets;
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

    private final BCryptPasswordEncoder passwordEncoder =
            new BCryptPasswordEncoder(12);

    public AuthService(
            UserRepository userRepository,
            JwtService jwtService,
            @Value("${moneylens.jwt.access-token-minutes}")
            long accessTokenMinutes
    ) {
        this.userRepository = userRepository;
        this.jwtService = jwtService;
        this.accessTokenMinutes = accessTokenMinutes;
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

        if (request.password().getBytes(
                StandardCharsets.UTF_8).length > 72) {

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

        // Tai khoan hop le: tao JWT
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
}
