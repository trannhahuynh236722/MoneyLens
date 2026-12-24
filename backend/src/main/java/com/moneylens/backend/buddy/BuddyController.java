package com.moneylens.backend.buddy;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/buddy")
public class BuddyController {
    private final BuddyService service;

    public BuddyController(BuddyService service) {
        this.service = service;
    }

    public record Reply(String text) {}

    @PostMapping("/assistant")
    public ResponseEntity<Reply> respond(@AuthenticationPrincipal Jwt jwt, @RequestBody BuddyRequest request) {
        String subject = jwt.getSubject();
        if (subject == null || !subject.matches("[1-9][0-9]{0,18}")) {
            return ResponseEntity.status(401).build();
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new Reply(service.respond(subject, request)));
    }

    @ExceptionHandler(IllegalArgumentException.class)
    ResponseEntity<Void> invalid() {
        return ResponseEntity.badRequest().cacheControl(CacheControl.noStore()).build();
    }

    @ExceptionHandler(BuddyProvider.Failure.class)
    ResponseEntity<Void> unavailable(BuddyProvider.Failure failure) {
        return ResponseEntity.status(failure.status()).cacheControl(CacheControl.noStore()).build();
    }
}
