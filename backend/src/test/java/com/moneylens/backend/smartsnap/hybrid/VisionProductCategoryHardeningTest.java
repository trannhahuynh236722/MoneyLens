package com.moneylens.backend.smartsnap.hybrid;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.text.Normalizer;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;

class VisionProductCategoryHardeningTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Map<String, String> CATS = Map.of("electronics", "Thiết bị điện tử",
            "food", "Thực phẩm", "drinks", "Đồ uống", "personal", "Chăm sóc cá nhân", "household", "Đồ dùng gia đình");

    @Test void canonicalIdRemainsExactEvenIfLabelsCollide() {
        assertEquals("electronics", resolve("electronics", Map.of("electronics","Điện tử","second","Điện tử")));
    }

    @Test void vietnameseLabelAndTaxonomyAliasResolveWithinSuppliedMap() {
        assertEquals("electronics", resolve("Điện tử", CATS));
        assertEquals("electronics", resolve("Thiết bị điện tử", CATS));
        assertEquals("food", resolve("Thực phẩm", CATS));
        assertEquals("drinks", resolve("Đồ uống", CATS));
        assertEquals("personal", resolve("Chăm sóc cá nhân", CATS));
        assertEquals("household", resolve("Đồ gia dụng", CATS));
        assertEquals("acct-drink-987", resolve("Đồ uống", Map.of("acct-drink-987","Đồ uống")));
    }

    @Test void unicodeCaseAndSpaceNormalizeButAccentsAreNotFuzzilyRemoved() {
        assertEquals("electronics", resolve(Normalizer.normalize("  ĐIỆN\u00a0  TỬ  ", Normalizer.Form.NFD), CATS));
        assertEquals("electronics", resolve("\t ĐiỆn   Tử\n", CATS));
        assertNull(resolve("dien tu", CATS));
        assertNull(resolve("điện tử khác", CATS));
        assertThrows(IllegalArgumentException.class, () -> resolve("Điện\u200b tử", CATS));
        assertThrows(IllegalArgumentException.class, () -> resolve("Điện\u0000 tử", CATS));
    }

    @Test void ambiguousLabelFallsBackToManualAndNeverPicksFirst() {
        var cats = Map.of("one","Điện tử","two","Thiết bị điện tử");
        assertNull(resolve("Điện tử",cats));
        assertEquals("AMBIGUOUS",VisionProductCategoryNormalizer.resolve("Điện tử",cats).status());
        assertNull(parse("Điện tử",cats).category());
    }

    @Test void unknownOrUnavailableCategoryFallsBackWithoutGuessing() {
        assertNull(parse("other",CATS).category());
        assertNull(parse("electronics",Map.of("food","Thực phẩm")).category());
        assertNull(parse("Điện tử",Map.of("food","Thực phẩm")).category());
        assertTrue(parse("other",CATS).needsUserReview());
        // The downstream strict validator still rejects foreign IDs directly.
        assertThrows(IllegalArgumentException.class, () ->
                VisionProductContract.validateCandidate(candidate("other"), CATS.keySet()));
    }

    private static Map<String,String> visible(long owner) {
        return new VisionProductQaAccounts().profile(owner).categories().stream()
                .filter(c -> c.active() && !c.archived() && "EXPENSE".equals(c.type()))
                .collect(Collectors.toMap(c -> Long.toString(c.categoryId()), c -> c.name()));
    }

    @Test void inactiveCategoryNeverEntersActiveAllowlist() {
        var cats=visible(1);
        assertFalse(cats.containsKey("215"));
        assertNull(parse("215",cats).category());
        assertNull(parse("Đã lưu trữ",cats).category());
    }

    @Test void otherAccountCategoryIsUnavailableAndNoQaIdIsHardcoded() {
        var cats=visible(2);
        assertFalse(cats.containsKey("214"));
        assertNull(parse("214",cats).category());
        assertNull(parse("Thiết bị điện tử",cats).category());
        assertEquals("987654",parse("Điện tử",Map.of("987654","Thiết bị điện tử")).category());
        assertEquals("310",parse("Đồ uống",cats).category());
    }

    @Test void unknownStaysUnmappedAndProductFieldsOnUnknownAreRejected() {
        var unknown=JSON.writeValueAsString(Map.of("captureType","UNKNOWN","name","","type","","category","",
                "brand","","description","Góc tường","priceEvidencePresent",false,"visiblePriceText",""));
        var draft=VisionProductContract.parseEnvelope(envelope(unknown),CATS,"OFFLINE_REPLAY");
        assertNull(draft.category());assertNull(draft.title());assertNull(draft.brand());assertTrue(draft.needsUserReview());
        assertThrows(IllegalArgumentException.class, () -> VisionProductContract.parseEnvelope(
                envelope(unknown.replace("\"category\":\"\"","\"category\":\"Điện tử\"")),CATS,"OFFLINE_REPLAY"));
    }

    @Test void unverifiedBrandModelAndConnectivityNeverBecomeVerifiedDraftFacts() {
        String value=candidate("electronics").replace("\"name\":\"Chuột máy tính không dây\"",
                "\"name\":\"Chuột Acme M999 không dây\"").replace("\"brand\":\"\"","\"brand\":\"Acme\"");
        var draft=VisionProductContract.parseEnvelope(envelope(value),CATS,"OFFLINE_REPLAY");
        assertEquals("Chuột máy tính",draft.title());assertNull(draft.brand());
        assertTrue(draft.modelObservation().contains("Acme"));
        assertTrue(draft.modelObservation().startsWith("AI chưa xác minh:"));
        assertTrue(draft.needsUserReview());
        var spec=VisionProductContract.parseEnvelope(envelope(value.replace(
                "\"type\":\"Chuột máy tính\"","\"type\":\"Chuột Acme M999\"")),CATS,"OFFLINE_REPLAY");
        assertEquals("Vật phẩm cần xác nhận",spec.title());
    }

    @Test void fabricatedPricesCannotPopulateAmountOrHideBehindNormalization() {
        String value=candidate("Điện tử").replace("\"priceEvidencePresent\":false","\"priceEvidencePresent\":true")
                .replace("\"visiblePriceText\":\"\"","\"visiblePriceText\":\"199000 VND\"");
        var draft=VisionProductContract.parseEnvelope(envelope(value),CATS,"OFFLINE_REPLAY");
        assertNull(draft.amount());assertTrue(draft.needsUserReview());
        assertThrows(IllegalArgumentException.class, () -> VisionProductContract.parseEnvelope(
                envelope(candidate("Điện tử").replace("Chuột máy tính không dây","Chuột giá 199000 VND")),CATS,"OFFLINE_REPLAY"));
    }

    @Test void malformedFieldsAndUnknownEnumsStillFailStrictValidation() {
        for(String value:List.of(candidate("Điện tử").replace("\"priceEvidencePresent\":false","\"priceEvidencePresent\":\"false\""),
                candidate("Điện tử").replace("\"captureType\":\"PRODUCT\"","\"captureType\":\"OTHER\""),
                candidate("Điện tử").replace("\"brand\":\"\"","\"brand\":\"\",\"brand\":\"\""))) {
            assertThrows(IllegalArgumentException.class, () -> VisionProductContract.parseEnvelope(envelope(value),CATS,"OFFLINE_REPLAY"));
        }
    }

    @Test void thoughtSignatureIsAcceptedByEnvelopeButNeverCopiedToDraft() {
        var draft=parse("Điện tử",CATS);
        assertFalse(JSON.writeValueAsString(draft).contains("opaque-test-signature"));
        assertEquals("Chuột máy tính",draft.title());
    }

    @Test void actualRawBytesReproduceOldFailureAndRecoverThroughNewPipeline() throws Exception {
        byte[] bytes=Files.readAllBytes(Path.of("../qa/vision-03.5B/actual-provider-responses/RW-ELEC-01.json"));
        assertEquals("766c5b609f0564b80fd98fea1fe9b7c233e33e71cc0ce46c5c9dfe6bfe172cbd",
                HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)));
        String raw=new String(bytes,java.nio.charset.StandardCharsets.UTF_8);
        String candidate=VisionProductContract.extractCandidateText(raw);
        assertThrows(IllegalArgumentException.class, () -> VisionProductContract.validateCandidate(candidate,CATS.keySet()));
        var draft=VisionProductContract.parseEnvelope(raw,CATS,"REAL_RESPONSE_OFFLINE_REPLAY");
        assertEquals("electronics",draft.category());assertEquals("Chuột máy tính",draft.title());
        assertNull(draft.brand());assertNull(draft.amount());assertTrue(draft.needsUserReview());
        var account=new VisionProductQaAccounts().profile(1);
        Long accountCategory=account.suggestedCategoryIds().get(draft.category());
        assertEquals(214L,accountCategory);
        assertEquals(accountCategory,account.suggestedCategoryIds().get(Long.toString(accountCategory)));
        assertNull(new VisionProductQaAccounts().profile(2).suggestedCategoryIds().get("214"));
        assertTrue(account.categories().stream().anyMatch(c -> c.categoryId()==accountCategory&&c.active()&&!c.archived()));
        // Also supports direct account numeric IDs; no QA ID constant is used by the normalizer.
        assertEquals(Long.toString(accountCategory),VisionProductContract.parseEnvelope(raw,visible(1),"OFFLINE_REPLAY").category());
    }

    private static String resolve(String value,Map<String,String> cats) {
        return VisionProductCategoryNormalizer.resolve(value,cats).categoryId();
    }
    private static VisionProductContract.Suggestion parse(String category,Map<String,String> cats) {
        return VisionProductContract.parseEnvelope(envelope(candidate(category)),cats,"OFFLINE_REPLAY");
    }
    private static String candidate(String category) {
        return JSON.writeValueAsString(Map.of("captureType","PRODUCT","name","Chuột máy tính không dây",
                "type","Chuột máy tính","category",category,"brand","","description","Chuột màu đen",
                "priceEvidencePresent",false,"visiblePriceText",""));
    }
    private static String envelope(String candidate) {
        return JSON.writeValueAsString(Map.of("modelVersion","gemini-3.5-flash-lite",
                "candidates",List.of(Map.of("finishReason","STOP","content",Map.of("parts",
                        List.of(Map.of("text",candidate,"thoughtSignature","opaque-test-signature")))))));
    }
}
