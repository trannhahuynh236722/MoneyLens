package com.moneylens.backend.category;

import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

@Component
public class AuthenticatedUserResolver {

    public long resolveUserId(Jwt jwt) {
        if (jwt == null) {
            throw invalidSubject();
        }
        return resolveUserId(jwt.getSubject());
    }

    public long resolveUserId(String subject) {
        if (subject == null || subject.isBlank()) {
            throw invalidSubject();
        }
        final long userId;
        try {
            userId = Long.parseLong(subject);
        } catch (NumberFormatException ex) {
            throw invalidSubject();
        }
        if (userId <= 0) {
            throw invalidSubject();
        }
        return userId;
    }

    private static ResponseStatusException invalidSubject() {
        return new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid authenticated user");
    }
}
