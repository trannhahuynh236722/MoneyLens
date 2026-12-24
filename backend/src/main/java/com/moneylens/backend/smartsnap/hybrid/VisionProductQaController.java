package com.moneylens.backend.smartsnap.hybrid;

import java.io.IOException;
import com.moneylens.backend.smartsnap.scan.dto.ConfirmScanTransactionRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.web.bind.annotation.RequestHeader;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

/** Authenticated QA fixtures only. This route accepts an image digest or fixture ID, never image bytes. */
@Profile("vision-qa")
@RestController
public class VisionProductQaController {
    enum Mode { DISABLED, FAKE_QA, REPLAY_QA, GEMINI }

    private static final String QA01 = "412721c244ba49bf9a9046b30bcf2fe9c81c67e5de51516cab81227740870378";
    private static final Map<String, String> REPLAYS = Map.of(
            QA01, "qa01-replay.json",
            "8de5059977d638d9d24a2571cacab5064a748ef3e0ebabb2d335a92ef97184ae", "RW-ELEC-01-replay.json",
            "a0cf7f0cc5cc62fb82150e6163bff373aa933548c691b8eaec35d6fb9ee94d0b", "RW-PER-03-replay.json");
    private static final Set<String> CATEGORIES = Set.of("drinks", "food", "personal", "household", "electronics");
    private static final Map<String, String[]> FIXTURES = Map.of(
            "beverage", new String[]{"Nước giải khát", "Đồ uống", "drinks"},
            "food", new String[]{"Bánh quy", "Thực phẩm", "food"},
            "cosmetic", new String[]{"Dầu gội", "Chăm sóc cá nhân", "personal"},
            "household", new String[]{"Khăn lau", "Đồ dùng gia đình", "household"},
            "electronics", new String[]{"Tai nghe", "Thiết bị điện tử", "electronics"},
            "unknown", new String[]{"", "", ""}
    );
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final Mode mode;
    private final VisionProductQaAccounts accounts = new VisionProductQaAccounts();

    private final VisionQaConfirmationStore confirmations = new VisionQaConfirmationStore(accounts);

    public VisionProductQaController(@Value("${moneylens.vision.product-mode:DISABLED}") Mode mode) {
        this.mode = mode;
    }

    @GetMapping("/api/v1/smart-snap/vision-product-qa/account")
    public ResponseEntity<VisionProductQaAccounts.Profile> account(@AuthenticationPrincipal Jwt jwt) {
        long userId = SmartSnapHybridController.resolveUserId(jwt);
        requireQaMode();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(accounts.profile(userId));
    }

    private void requireQaMode() {
        if (mode == Mode.DISABLED || mode == Mode.GEMINI) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Vision QA disabled");
        }
    }

    @PostMapping("/api/v1/smart-snap/vision-product-qa")
    public ResponseEntity<VisionProductContract.Suggestion> recognize(
            @AuthenticationPrincipal Jwt jwt, @RequestBody Map<String, Object> input) {
        long userId = SmartSnapHybridController.resolveUserId(jwt);
        requireQaMode();
        var profile = accounts.profile(userId);
        if (!input.keySet().equals(Set.of("confirmedFixtureOnly", "fixture"))
                || !Boolean.TRUE.equals(input.get("confirmedFixtureOnly"))
                || !(input.get("fixture") instanceof String fixture) || fixture.length() > 64) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Explicit fixture selection required");
        }

        try {
            VisionProductContract.Suggestion suggestion = mode == Mode.REPLAY_QA
                    ? replay(fixture, profile) : fake(fixture);
            if (suggestion.title() != null) suggestion = attachDraft(userId, session(jwt), suggestion);
            return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(suggestion);
        } catch (IllegalArgumentException exception) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Invalid Vision fixture response");
        }
    }

    @PostMapping("/api/v1/smart-snap/vision-product-qa/manual")
    public ResponseEntity<Map<String, String>> manual(@AuthenticationPrincipal Jwt jwt, @RequestBody Map<String, Object> input) {
        long userId = SmartSnapHybridController.resolveUserId(jwt);
        requireQaMode();
        if (!input.equals(Map.of("manualReview", true))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Explicit manual review required");
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(Map.of("draftId", confirmations.allocate(userId, session(jwt)).clientUuid()));
    }

    @PostMapping("/api/v1/smart-snap/vision-product-qa/confirm")
    public ResponseEntity<VisionQaConfirmationStore.Saved> confirm(
            @AuthenticationPrincipal Jwt jwt, @RequestHeader HttpHeaders headers,
            @RequestBody ConfirmScanTransactionRequest request) {
        long userId = SmartSnapHybridController.resolveUserId(jwt);
        requireQaMode();
        try {
            var result = confirmations.confirm(userId, session(jwt), headers.get("Idempotency-Key"),
                    "true".equals(headers.getFirst("Vision-QA-Confirmed")),
                    headers.getFirst("Vision-QA-Currency"), request);
            return ResponseEntity.status(result.replayed() ? HttpStatus.OK : HttpStatus.CREATED)
                    .cacheControl(CacheControl.noStore()).header("Idempotency-Replayed", Boolean.toString(result.replayed()))
                    .body(result.transaction());
        } catch (com.moneylens.backend.smartsnap.scan.SmartSnapScanTransactionException error) {
            throw new ResponseStatusException(error.status(), error.errorCode());
        } catch (IllegalArgumentException error) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid QA confirmation");
        }
    }

    VisionProductContract.Suggestion attachDraft(long owner, String session, VisionProductContract.Suggestion suggestion) {
        return suggestion.title() == null ? suggestion : suggestion.withDraft(confirmations.allocate(owner, session).clientUuid());
    }

    static String session(Jwt jwt) {
        return com.moneylens.backend.smartsnap.credit.SmartSnapRequestFingerprint.sha256Hex(
                jwt.getTokenValue().getBytes(StandardCharsets.UTF_8));
    }

    private static VisionProductContract.Suggestion replay(String digest, VisionProductQaAccounts.Profile profile) {
        if ("unknown".equals(digest)) return fake(digest);
        if ("synthetic_503".equals(digest)) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Synthetic QA provider unavailable");
        }
        String resource = REPLAYS.get(digest);
        if (resource == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Unapproved QA image");
        try (var stream = VisionProductQaController.class.getResourceAsStream("/vision-qa/" + resource)) {
            if (stream == null) throw new IllegalArgumentException("Missing fixture");
            String body = new String(stream.readNBytes(65537), StandardCharsets.UTF_8);
            if (QA01.equals(digest)) {
                return VisionProductContract.parseEnvelope(body, Set.of("qa-drinks"), "HISTORICAL_RESPONSE_REPLAY");
            }
            var categories = profile.categories().stream().collect(Collectors.toUnmodifiableMap(
                    category -> Long.toString(category.categoryId()), category -> category.name()));
            return VisionProductContract.parseEnvelope(body, categories, "HISTORICAL_RESPONSE_REPLAY");
        } catch (IOException exception) {
            throw new IllegalArgumentException("Fixture unavailable");
        }
    }

    private static VisionProductContract.Suggestion fake(String fixture) {
        if ("provider_failure".equals(fixture)) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Synthetic provider failure");
        }
        String[] item = FIXTURES.get(fixture);
        if (item == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Unknown QA fixture");
        String text = JSON.writeValueAsString(Map.of("name", item[0], "type", item[1], "category", item[2],
                "brand", "", "description", ""));
        String raw = JSON.writeValueAsString(Map.of("candidates", new Object[]{
                Map.of("finishReason", "STOP", "content", Map.of("parts", new Object[]{ Map.of("text", text) }))
        }));
        return VisionProductContract.parseEnvelope(raw, CATEGORIES, "SYNTHETIC_FAKE");
    }
}
