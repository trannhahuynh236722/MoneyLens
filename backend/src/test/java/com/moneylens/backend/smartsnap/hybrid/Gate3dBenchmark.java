package com.moneylens.backend.smartsnap.hybrid;

import com.moneylens.backend.smartsnap.credit.SmartSnapAnalysisMode;
import com.moneylens.backend.smartsnap.credit.SmartSnapRequestFingerprint;
import com.moneylens.backend.smartsnap.hybrid.dto.HybridAnalyzeRequest;
import com.moneylens.backend.smartsnap.hybrid.dto.HybridAnalyzeResponse;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;

final class Gate3dBenchmark {
    static final String MODEL = "gemini-3.5-flash-lite";
    static final String MANIFEST_HASH = "5b46feefed0b48d1f55500d980016764336d74ab289b0fbb67309282f6e57712";
    static final int CAP = 6;
    private final ObjectMapper mapper;
    private final Clock clock;

    Gate3dBenchmark(ObjectMapper mapper, Clock clock) {
        this.mapper = mapper;
        this.clock = clock;
    }

    record Crop(String id, String hash, byte[] jpeg, String skippedOutcome) {
        Crop(String id, String hash, byte[] jpeg, boolean cloudNeeded) {
            this(id, hash, jpeg, cloudNeeded ? null : "CLOUD_NOT_NEEDED");
        }
    }
    record Plan(String projectId, int limit, List<Crop> crops) {}
    interface Gateway {
        HybridAnalyzeResponse analyze(String key, HybridAnalyzeRequest request);
    }

    Plan loadPlan(Path root, Path approvalFile, Path routeFile) throws IOException {
        byte[] manifestBytes = Files.readAllBytes(root.resolve("manifest.json"));
        require(MANIFEST_HASH.equals(hash(manifestBytes)), "Frozen manifest mismatch");
        var manifest = mapper.readTree(manifestBytes);
        var approval = mapper.readTree(Files.readAllBytes(approvalFile));
        byte[] routingBytes = Files.readAllBytes(routeFile);
        require("SS-06-GATE-3D".equals(approval.path("gate").asString())
                && MODEL.equals(approval.path("model").asString())
                && approval.path("ownerApproved").asBoolean(false)
                && !approval.path("approvalReference").asString("").isBlank()
                && MANIFEST_HASH.equals(approval.path("manifestSha256").asString())
                && hash(routingBytes).equals(approval.path("routerEvidenceSha256").asString()),
                "Gate 3D approval is invalid");
        int limit = approval.path("maxRequests").asInt();
        require(limit > 0 && limit <= CAP, "Invalid dispatch limit");
        String project = approval.path("projectId").asString("");
        require(project.matches("[a-z][a-z0-9-]{4,28}[a-z0-9]"), "Invalid project ID");
        var allowed = new HashSet<String>();
        var approvals = approval.path("approvedCropHashes");
        require(approvals.isArray() && approvals.size() > 0 && approvals.size() <= CAP, "Invalid approval hashes");
        approvals.forEach(node -> require(allowed.add(node.asString()), "Duplicate approval hash"));
        var routing = mapper.readTree(routingBytes);
        require(MANIFEST_HASH.equals(routing.path("manifestSha256").asString()), "Router evidence manifest mismatch");
        var routes = new HashMap<String, String>();
        for (var row : routing.path("crops")) {
            require("ProductFocus/HybridRecognitionEngine".equals(row.path("source").asString()), "Router source missing");
            require(routes.putIfAbsent(row.path("sha256").asString(), row.path("decision").asString()) == null,
                    "Duplicate router evidence");
        }
        var items = new ArrayList<Crop>();
        for (var row : manifest.path("cases")) {
            String digest = row.path("sha256").asString();
            if (!allowed.remove(digest)) continue;
            String decision = routes.get(digest);
            require(decision != null, "Missing Smart Router decision");
            String skipped = switch (decision) {
                case "SKIP_LOCAL_SUFFICIENT" -> "CLOUD_NOT_NEEDED";
                case "RECOMMENDED_INCOMPLETE", "RECOMMENDED_AMBIGUOUS" -> null;
                case "BLOCKED_QUALITY_INSUFFICIENT", "BLOCKED_UNSELECTED_PRODUCT",
                     "BLOCKED_PRIVACY_SENSITIVE", "UNAVAILABLE_OFFLINE_OR_DISABLED" -> "CLOUD_NOT_ELIGIBLE";
                default -> throw new IllegalStateException("Unknown Smart Router decision");
            };
            Path jpeg = root.resolve(row.path("crop").asString()).toRealPath();
            require(jpeg.startsWith(root.resolve("crops").toRealPath()) && Files.size(jpeg) <= 900_000,
                    "Invalid crop path or size");
            byte[] bytes = Files.readAllBytes(jpeg);
            require(digest.equals(hash(bytes)) && Arrays.equals(bytes, CloudPrivacySanitizer.stripJpegMetadataSegments(bytes)),
                    "Crop hash or JPEG metadata mismatch");
            items.add(new Crop(row.path("id").asString(), digest, bytes, skipped));
        }
        require(allowed.isEmpty(), "Approval includes unknown manifest hash");
        return new Plan(project, limit, List.copyOf(items));
    }

    record Quota(int rpm, long tpm, int remainingRpd) {}

    Quota verifyProject(Path verification, String project, String keyHash, int requestsRemaining) throws IOException {
        var proof = mapper.readTree(Files.readAllBytes(verification));
        Instant checked = Instant.parse(proof.path("verifiedAt").asString());
        Instant expires = Instant.parse(proof.path("validUntil").asString());
        Instant now = clock.instant();
        require(project.equals(proof.path("projectId").asString())
                && keyHash.equals(proof.path("dpapiKeySha256").asString())
                && MODEL.equals(proof.path("model").asString())
                && proof.path("billingDisabled").asBoolean(false) && proof.path("freeTierVerified").asBoolean(false)
                && proof.path("modelAvailable").asBoolean(false)
                && !proof.path("evidenceReference").asString("").isBlank()
                && !checked.isAfter(now) && expires.isAfter(now)
                && expires.isAfter(checked) && !expires.isAfter(checked.plusSeconds(3600)), "Project verification missing or expired");
        var quota = new Quota(proof.path("rpm").asInt(), proof.path("tpm").asLong(), proof.path("remainingRpd").asInt());
        require(quota.rpm() > 0 && quota.tpm() >= 2224 && quota.remainingRpd() >= requestsRemaining,
                "Quota verification insufficient");
        return quota;
    }

    // Permanent one-shot claim. A restart, including after a torn/missing reservation, cannot resume dispatch.
    // The parent is a fixed per-user location outside the repository, build outputs and MariaDB lifecycle.
    void execute(Path stateDirectory, Plan plan, Runnable verify, DeepAnalysisProvider provider,
                 Function<DeepAnalysisProvider, Gateway> gatewayFactory, long dispatchIntervalMillis) throws IOException {
        require(MODEL.equals(provider.modelName()) && plan.limit() > 0 && plan.limit() <= CAP
                && plan.crops().size() <= CAP, "Invalid Gate 3D plan");
        require(plan.crops().stream().map(Crop::hash).distinct().count() == plan.crops().size(), "Duplicate crop");
        for (Crop crop : plan.crops()) {
            require(crop.id().matches("QA0[1-6]") && crop.hash().equals(hash(crop.jpeg())), "Crop hash mismatch");
        }
        verify.run();
        Files.createDirectory(stateDirectory);
        var journal = new HashMap<Path, String>();
        journal.put(stateDirectory.resolve("claim.json"), persist(stateDirectory.resolve("claim.json"),
                Map.of("gate", "SS-06-GATE-3D", "model", MODEL, "projectId", plan.projectId(),
                        "limit", plan.limit(), "createdAt", clock.instant().toString())));
        int count = 0;
        for (Crop crop : plan.crops()) {
            if (crop.skippedOutcome() != null) {
                persist(stateDirectory.resolve(crop.id() + "-gateway.json"), Map.of("imageId", crop.id(),
                        "sha256", crop.hash(), "modelId", MODEL, "outcome", crop.skippedOutcome(), "dispatchCount", count));
                continue;
            }
            if (count >= plan.limit()) break;
            if (count > 0 && dispatchIntervalMillis > 0) {
                try {
                    Thread.sleep(dispatchIntervalMillis);
                } catch (InterruptedException stopped) {
                    Thread.currentThread().interrupt();
                    throw new IOException("Benchmark pacing interrupted", stopped);
                }
            }
            verify.run();
            verifyJournal(journal);
            String requestId = UUID.randomUUID().toString();
            String jpeg = Base64.getEncoder().encodeToString(crop.jpeg());
            var sanitized = new CloudPrivacySanitizer().sanitizeAndValidate(jpeg, null, null, 900_000);
            var dispatch = new RecordedProvider(provider, stateDirectory, crop, requestId, count + 1,
                    sanitized.sha256Hex(), verify, journal);
            var gateway = gatewayFactory.apply(dispatch);
            var request = new HybridAnalyzeRequest(SmartSnapAnalysisMode.DEEP_OBJECT, jpeg, null, null,
                    new HybridAnalyzeRequest.CloudConsentAttestation(
                            true, true, true, true, true, false, "2026-12-v1", crop.hash()), requestId);
            long begin = System.nanoTime();
            try {
                var response = gateway.analyze(requestId, request);
                require(dispatch.called, "Gateway did not dispatch");
                var receipt = dispatch.evidence(response.requestStatus().name());
                receipt.put("gatewayRequestId", response.requestId());
                receipt.put("endToEndLatencyMs", (System.nanoTime() - begin) / 1_000_000);
                if (response.structuredOutput() != null) {
                    receipt.put("structuredResponse", provider instanceof GeminiDeepAnalysisProvider gemini
                            ? mapper.readTree(gemini.redactForEvidence(mapper.writeValueAsString(response.structuredOutput())))
                            : response.structuredOutput());
                }
                persist(stateDirectory.resolve(crop.id() + "-gateway.json"), receipt);
            } catch (RuntimeException failure) {
                var receipt = dispatch.evidence("STOPPED");
                receipt.put("errorCode", failure instanceof SmartSnapHybridException e
                        ? e.errorCode() : failure.getClass().getSimpleName());
                persist(stateDirectory.resolve(crop.id() + "-gateway.json"), receipt);
                break;
            }
            count++;
            if (dispatch.stop) break;
        }
    }

    private final class RecordedProvider implements DeepAnalysisProvider {
        private final DeepAnalysisProvider delegate;
        private final Path directory;
        private final Crop crop;
        private final String requestId;
        private final int count;
        private final String sanitizedHash;
        private final Runnable verify;
        private final Map<Path, String> journal;
        private boolean called;
        private boolean stop;

        private RecordedProvider(DeepAnalysisProvider delegate, Path directory, Crop crop, String requestId,
                                 int count, String sanitizedHash, Runnable verify, Map<Path, String> journal) {
            this.delegate = delegate;
            this.directory = directory;
            this.crop = crop;
            this.requestId = requestId;
            this.count = count;
            this.sanitizedHash = sanitizedHash;
            this.verify = verify;
            this.journal = journal;
        }

        public String providerType() { return delegate.providerType(); }
        public String modelName() { return delegate.modelName(); }
        public boolean isAvailable() { return delegate.isAvailable(); }

        Map<String, Object> evidence(String outcome) {
            var fields = new HashMap<String, Object>();
            fields.put("imageId", crop.id());
            fields.put("sha256", crop.hash());
            fields.put("requestId", requestId);
            fields.put("modelId", MODEL);
            fields.put("outcome", outcome);
            fields.put("dispatchCount", called ? count : count - 1);
            return fields;
        }

        private void recordHttpResponse(GeminiDeepAnalysisProvider.HttpEvidence response) {
            var fields = evidence("HTTP_RESPONSE_RECEIVED");
            fields.put("httpStatus", response.status());
            fields.put("providerLatencyMs", response.latencyMs());
            fields.put("responseBody", response.body());
            try {
                persist(directory.resolve(crop.id() + "-http.json"), fields);
            } catch (IOException failure) {
                throw new UncheckedIOException("Gate 3D HTTP evidence write failed", failure);
            }
        }

        @Override
        public synchronized ProviderResult analyze(ProviderRequest request) {
            require(!called && sanitizedHash.equals(request.sanitizedImageSha256())
                    && sanitizedHash.equals(hash(request.sanitizedImageBytes()))
                    && crop.hash().equals(hash(crop.jpeg()))
                    && request.ocrHint() == null && request.barcodeHint() == null, "Dispatch payload mismatch");
            verify.run();
            called = true;
            try {
                verifyJournal(journal);
                Path reservation = directory.resolve(crop.hash() + "-reserved.json");
                journal.put(reservation, persist(reservation, evidence("NOT_CAPTURED")));
                // Gateway sanitization was verified above. Only the pre-reviewed, metadata-free, frozen
                // bytes go to the external provider; do not substitute the re-encoded JPEG.
                var frozenRequest = new ProviderRequest(request.analysisMode(), crop.jpeg(),
                        "image/jpeg", crop.hash(), null, null);
                var result = delegate instanceof GeminiDeepAnalysisProvider gemini
                        ? gemini.analyzeWithEvidence(frozenRequest, this::recordHttpResponse)
                        : delegate.analyze(frozenRequest);
                var fields = evidence(result instanceof ProviderResult.Success ? "RESPONSE_RECEIVED" : "PROVIDER_FAILURE");
                if (result instanceof ProviderResult.Success success) {
                    fields.put("httpStatus", success.httpStatus());
                    fields.put("providerLatencyMs", success.latencyMs());
                    fields.put("inputTokens", success.inputTokens());
                    fields.put("outputTokensIncludingThinking", success.outputTokens());
                    fields.put("thinkingTokens", "NOT_CAPTURED");
                    fields.put("structuredResponse", "SEE_VALIDATOR_EVIDENCE");
                    // Persist evidence at the provider boundary before returning to Gateway SQL.
                    persist(directory.resolve(crop.id() + "-provider.json"), fields);
                    var validation = new StructuredResponseValidator(mapper)
                            .validateRawJson(success.rawJsonText(), success.finishReason());
                    var validationEvidence = evidence("VALIDATED");
                    if (delegate instanceof GeminiDeepAnalysisProvider gemini) {
                        validationEvidence.put("rawStructuredOutput", gemini.redactForEvidence(success.rawJsonText()));
                    } else {
                        validationEvidence.put("rawStructuredOutput", success.rawJsonText());
                    }
                    validationEvidence.put("validatorAccepted", validation.accepted());
                    validationEvidence.put("validatorCode", validation.errorCode());
                    validationEvidence.put("structuredResponse",
                            validation.accepted()
                                    ? (delegate instanceof GeminiDeepAnalysisProvider gemini
                                        ? mapper.readTree(gemini.redactForEvidence(mapper.writeValueAsString(validation.output())))
                                        : validation.output())
                                    : "NOT_CAPTURED");
                    persist(directory.resolve(crop.id() + "-validator.json"), validationEvidence);
                    stop = success.httpStatus() == 429 || success.httpStatus() == 503;
                } else if (result instanceof ProviderResult.Failure failure) {
                    fields.put("httpStatus", failure.httpStatus());
                    fields.put("providerLatencyMs", failure.latencyMs());
                    fields.put("errorCode", failure.errorCode());
                    fields.put("structuredResponse", "NOT_CAPTURED");
                    persist(directory.resolve(crop.id() + "-provider.json"), fields);
                    stop = true;
                }
                return result;
            } catch (IOException failure) {
                stop = true;
                throw new IllegalStateException("Gate 3D durable evidence write failed", failure);
            }
        }
    }

    private static void verifyJournal(Map<Path, String> journal) throws IOException {
        for (var entry : journal.entrySet()) {
            if (!entry.getValue().equals(hash(Files.readAllBytes(entry.getKey())))) {
                throw new IOException("Gate 3D dispatch journal is corrupted");
            }
        }
    }

    private String persist(Path file, Map<String, Object> record) throws IOException {
        byte[] payload = mapper.writeValueAsBytes(record);
        var bytes = ByteBuffer.wrap(payload);
        try (var channel = FileChannel.open(file, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
            while (bytes.hasRemaining()) channel.write(bytes);
            channel.force(true);
        }
        return hash(payload);
    }

    static String hash(byte[] bytes) {
        return SmartSnapRequestFingerprint.sha256Hex(bytes);
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new IllegalStateException(message);
    }
}
