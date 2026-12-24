package com.moneylens.backend.smartsnap.hybrid;

import com.moneylens.backend.smartsnap.credit.SmartSnapRequestFingerprint;
import com.moneylens.backend.smartsnap.hybrid.dto.HybridAnalyzeRequest.CloudConsentAttestation;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Clock;
import java.util.Base64;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

@Profile("vision-qa")
@ConditionalOnProperty(name = "moneylens.vision.image-qa-enabled", havingValue = "true")
@RestController
@RequestMapping("/api/v1/smart-snap/vision-product-qa/image")
final class VisionProductQaImageController {
    private static final int IMAGE_LIMIT = 250_000;
    private static final long CONSENT_MS = 5 * 60_000;
    private static final String SCOPE = VisionProductLivePreparation.SCOPE;
    private static final String NOTICE = SmartSnapHybridProperties.DEFAULT_PRIVACY_NOTICE_VERSION;
    private static final String QA01 = "412721c244ba49bf9a9046b30bcf2fe9c81c67e5de51516cab81227740870378";

    private final VisionProductQaController review;
    private final VisionProductQaAccounts accounts = new VisionProductQaAccounts();
    private final CloudPrivacySanitizer sanitizer = new CloudPrivacySanitizer();
    private final ProcessingConsentService validator = new ProcessingConsentService();
    private final Clock clock = Clock.systemUTC();
    private final VisionProductQaConsentStore store;
    private final VisionProductQaHttpTransport transport;
    private final SmartSnapHybridProperties properties;
    private final ProviderBudgetGuard budget;
    private final Map<UUID, Thread> active = new ConcurrentHashMap<>();

    VisionProductQaImageController(VisionProductQaController review,
            @Value("${moneylens.vision.product-mode:DISABLED}") VisionProductQaController.Mode mode,
            @Value("${moneylens.vision.image-qa-storage}") Path directory,
            @Value("${moneylens.vision.image-qa-port}") int port,
            @Value("${server.address:}") String serverAddress) throws IOException {
        if (mode != VisionProductQaController.Mode.FAKE_QA || !"127.0.0.1".equals(serverAddress)) {
            throw new IllegalStateException("Image QA requires FAKE_QA mode and IPv4 loopback binding");
        }
        this.review = review;
        store = new VisionProductQaConsentStore(directory, clock);
        transport = new VisionProductQaHttpTransport(port);
        properties = new SmartSnapHybridProperties(true, SmartSnapHybridProperties.ProviderMode.FAKE_QA,
                false, "gemini-3.5-flash-lite", "local-qa-placeholder", null, 2000, 4000, IMAGE_LIMIT,
                1200, 2500, 15, 250000, 100, 2, 15, 100, 60, false,
                directory.resolve("qa-budget.json").toString());
        budget = new ProviderBudgetGuard(new AdaptiveProviderBudgetStore(null, JsonMapper.builder().build(), properties),
                properties, clock);
    }

    record Approval(UUID draftId, String sourceSha256, String payloadSha256, long expiresAt) {}

    @PostMapping(path = "/consent", consumes = "image/jpeg")
    ResponseEntity<Approval> consent(@AuthenticationPrincipal Jwt jwt, HttpServletRequest request,
            @RequestHeader("Vision-Consent-Scope") String scope,
            @RequestHeader("Vision-Notice-Version") String notice,
            @RequestHeader("Vision-Source-Sha256") String source,
            @RequestHeader("Vision-Payload-Sha256") String payload,
            @RequestHeader("Vision-Consent-Acknowledged") boolean acknowledged) throws IOException {
        long owner = SmartSnapHybridController.resolveUserId(jwt);
        if (!acknowledged || !SCOPE.equals(scope) || !NOTICE.equals(notice)) {
            throw error(HttpStatus.BAD_REQUEST, "Current scoped consent required");
        }
        String image = image(request);
        var sanitized = sanitized(image);
        requireOwnedFixture(owner, sanitized.rawUploadSha256Hex());
        if (!sanitized.rawUploadSha256Hex().equals(source) || !sanitized.sha256Hex().equals(payload)) {
            throw error(HttpStatus.BAD_REQUEST, "Consent image fingerprint mismatch");
        }
        var grant = new VisionProductQaConsentStore.Grant(owner, session(jwt), SCOPE, NOTICE,
                sanitized.rawUploadSha256Hex(), sanitized.sha256Hex(), clock.millis() + CONSENT_MS);
        UUID draft = UUID.randomUUID();
        store.grant(draft, grant);
        return ResponseEntity.status(HttpStatus.CREATED).cacheControl(CacheControl.noStore())
                .body(new Approval(draft, grant.sourceSha256(), grant.payloadSha256(), grant.expiresAt()));
    }

    @PostMapping(path = "/{draft}", consumes = "image/jpeg")
    ResponseEntity<VisionProductContract.Suggestion> recognize(@AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID draft, HttpServletRequest request) throws IOException {
        long owner = SmartSnapHybridController.resolveUserId(jwt);
        String image = image(request);
        var sanitized = sanitized(image);
        requireOwnedFixture(owner, sanitized.rawUploadSha256Hex());
        var grant = new VisionProductQaConsentStore.Grant(owner, session(jwt), SCOPE, NOTICE,
                sanitized.rawUploadSha256Hex(), sanitized.sha256Hex(), 0);
        if (!store.approved(draft, grant)) throw error(HttpStatus.NOT_FOUND, "Approved image draft not found");
        if (active.putIfAbsent(draft, Thread.currentThread()) != null) {
            throw error(HttpStatus.CONFLICT, "QA draft is already processing");
        }
        try {
            var pipeline = new VisionProductLivePreparation(properties, sanitizer, validator, budget,
                    draftAccess(draft, grant));
            var consent = new CloudConsentAttestation(true, true, true, true, true, false, NOTICE,
                    grant.sourceSha256());
            var input = new VisionProductLivePreparation.Input(draft.toString(), draft.toString(),
                    SCOPE, "image/jpeg", image, null, null, consent);
            var suggestion = pipeline.verifyQa(owner, input, transport);
            if (Thread.currentThread().isInterrupted() || !store.approved(draft, grant)) {
                throw error(HttpStatus.CONFLICT, "QA analysis cancelled");
            }
            return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(review.attachDraft(owner, session(jwt), suggestion));
        } catch (InterruptedException cancelled) {
            throw error(HttpStatus.CONFLICT, "QA analysis cancelled");
        } catch (java.net.http.HttpTimeoutException timedOut) {
            throw error(HttpStatus.GATEWAY_TIMEOUT, "QA provider timeout");
        } catch (java.io.UncheckedIOException unavailable) {
            throw error(HttpStatus.SERVICE_UNAVAILABLE, "QA consent storage unavailable");
        } catch (IllegalStateException duplicate) {
            throw error(HttpStatus.CONFLICT, "QA dispatch already claimed");
        } catch (IOException | IllegalArgumentException invalidReply) {
            throw error(HttpStatus.BAD_GATEWAY, "QA provider failed");
        } finally {
            active.remove(draft, Thread.currentThread());
            Thread.interrupted();
        }
    }

    @DeleteMapping("/{draft}")
    ResponseEntity<Void> revoke(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID draft) throws IOException {
        long owner = SmartSnapHybridController.resolveUserId(jwt);
        try {
            store.revoke(draft, owner, session(jwt));
        } catch (IllegalArgumentException missing) {
            throw error(HttpStatus.NOT_FOUND, "Approved image draft not found");
        }
        active.computeIfPresent(draft, (id, thread) -> {
            thread.interrupt();
            return thread;
        });
        return ResponseEntity.noContent().build();
    }

    private VisionProductLivePreparation.DraftAccess draftAccess(UUID draft,
            VisionProductQaConsentStore.Grant grant) {
        return new VisionProductLivePreparation.DraftAccess() {
            @Override public boolean belongsTo(long owner, String id) {
                return owner == grant.owner() && draft.toString().equals(id);
            }
            @Override public boolean hasPayloadApproval(long owner, String id, String scope, String notice,
                                                        String source, String payload) {
                if (!belongsTo(owner, id) || !grant.scope().equals(scope) || !grant.notice().equals(notice)
                        || !grant.sourceSha256().equals(source) || !grant.payloadSha256().equals(payload)) return false;
                try {
                    return store.approved(draft, grant);
                } catch (IOException error) {
                    throw new java.io.UncheckedIOException(error);
                }
            }
            @Override public Map<String, String> activeCategories(long owner) {
                return accounts.profile(owner).categories().stream().collect(Collectors.toUnmodifiableMap(
                        category -> Long.toString(category.categoryId()), category -> category.name()));
            }
            @Override public boolean claimOnce(long owner, String id, String requestId) {
                if (!belongsTo(owner, id) || !id.equals(requestId)) return false;
                try {
                    return store.claim(draft, grant);
                } catch (IOException error) {
                    throw new java.io.UncheckedIOException(error);
                }
            }
        };
    }

    private CloudPrivacySanitizer.SanitizedCloudPayload sanitized(String image) {
        return sanitizer.sanitizeAndValidate(image, null, null, IMAGE_LIMIT);
    }

    private static void requireOwnedFixture(long owner, String source) {
        if (owner != 1 || !QA01.equals(source)) throw error(HttpStatus.NOT_FOUND, "QA image not found");
    }

    private static String session(Jwt jwt) {
        return SmartSnapRequestFingerprint.sha256Hex(jwt.getTokenValue().getBytes(StandardCharsets.UTF_8));
    }

    private static String image(HttpServletRequest request) throws IOException {
        if (request.getContentLengthLong() > IMAGE_LIMIT) throw error(HttpStatus.PAYLOAD_TOO_LARGE, "QA image too large");
        byte[] bytes = request.getInputStream().readNBytes(IMAGE_LIMIT + 1);
        if (bytes.length > IMAGE_LIMIT) throw error(HttpStatus.PAYLOAD_TOO_LARGE, "QA image too large");
        if (bytes.length < 3 || bytes[0] != (byte) 0xff || bytes[1] != (byte) 0xd8 || bytes[2] != (byte) 0xff) {
            throw error(HttpStatus.BAD_REQUEST, "Invalid JPEG");
        }
        return Base64.getEncoder().encodeToString(bytes);
    }

    private static ResponseStatusException error(HttpStatus status, String message) {
        return new ResponseStatusException(status, message);
    }
}
