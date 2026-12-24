package com.moneylens.backend.smartsnap.credit;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SmartSnapRequestFingerprintTest {

    private static final String IMG_HASH =
            "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";

    @Test
    void lengthPrefixedEncoding_preventsDelimiterCollisionAcrossOcrAndBarcode() {
        String fp1 = SmartSnapRequestFingerprint.compute(
                10L, SmartSnapAnalysisMode.DEEP_AUTO, IMG_HASH, "abc|def", "ghi"
        );
        String fp2 = SmartSnapRequestFingerprint.compute(
                10L, SmartSnapAnalysisMode.DEEP_AUTO, IMG_HASH, "abc", "def|ghi"
        );
        assertEquals(64, fp1.length());
        assertNotEquals(fp1, fp2);
    }

    @Test
    void normalization_treatsBlankHintsAsNullAndNormalizesLineEndings() {
        String fp1 = SmartSnapRequestFingerprint.compute(
                7L, SmartSnapAnalysisMode.DEEP_OBJECT, IMG_HASH, "line1\r\nline2  ", "   "
        );
        String fp2 = SmartSnapRequestFingerprint.compute(
                7L, SmartSnapAnalysisMode.DEEP_OBJECT, IMG_HASH, "  line1\nline2", null
        );
        assertEquals(fp1, fp2);
    }

    @Test
    void differentUserOrMode_producesDifferentFingerprint() {
        String fpUser1 = SmartSnapRequestFingerprint.compute(
                1L, SmartSnapAnalysisMode.DEEP_OBJECT, IMG_HASH, "coffee", null
        );
        String fpUser2 = SmartSnapRequestFingerprint.compute(
                2L, SmartSnapAnalysisMode.DEEP_OBJECT, IMG_HASH, "coffee", null
        );
        String fpAuto = SmartSnapRequestFingerprint.compute(
                1L, SmartSnapAnalysisMode.DEEP_AUTO, IMG_HASH, "coffee", null
        );
        assertNotEquals(fpUser1, fpUser2);
        assertNotEquals(fpUser1, fpAuto);
    }
}
