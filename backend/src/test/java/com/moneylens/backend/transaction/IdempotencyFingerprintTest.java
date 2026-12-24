package com.moneylens.backend.transaction;

import com.moneylens.backend.transaction.dto.CreateTransactionRequest;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.security.MessageDigest;
import java.util.HexFormat;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class IdempotencyFingerprintTest {
    CreateTransactionRequest request(String amount,String note) {
        return new CreateTransactionRequest("EXPENSE","  Ăn sáng 😀  ",new BigDecimal(amount),
            LocalDateTime.of(2026,11,21,8,30),null,note);
    }
    @Test void frozenV1GoldenVectors() throws Exception {
        // Fixed canonical bytes, independently encoded from the design's UTF-8/BE format.
        String[] canonical = { "4d6f6e65794c656e732f504f53542f6170692f7472616e73616374696f6e730000010000000331303100000007455850454e53450000000ec4826e2073c3a16e6720f09f988000000004312e303000000013323032362d31312d32315430383a33303a3030ffffffffffffffff000000064d414e55414c",
            "4d6f6e65794c656e732f504f53542f6170692f7472616e73616374696f6e730000010000000331303100000007455850454e53450000000ec4826e2073c3a16e6720f09f988000000004312e303000000013323032362d31312d32315430383a33303a3030ffffffff00000000000000064d414e55414c",
            "4d6f6e65794c656e732f504f53542f6170692f7472616e73616374696f6e730000010000000331303100000007455850454e53450000000ec4826e2073c3a16e6720f09f988000000004312e303000000013323032362d31312d32315430383a33303a3030ffffffff0000001042c3a16e68206dc3ac20f09f98800d0a000000064d414e55414c",
            "4d6f6e65794c656e732f504f53542f6170692f7472616e73616374696f6e730000010000000331303100000007455850454e53450000000ec4826e2073c3a16e6720f09f988000000004312e303000000013323032362d31312d32315430383a33303a3030ffffffff0000000f42c3a16e68206dc3ac20f09f98800a000000064d414e55414c" };
        String[] notes = {null,"","Bánh mì 😀\r\n","Bánh mì 😀\n"};
        for(int i=0;i<notes.length;i++) {
            byte[] expected=MessageDigest.getInstance("SHA-256").digest(HexFormat.of().parseHex(canonical[i]));
            for(String amount:new String[]{"1","1.0","1.00"})
                assertArrayEquals(expected,IdempotencyFingerprint.v1(101,request(amount,notes[i])));
        }
        assertFalse(java.util.Arrays.equals(IdempotencyFingerprint.v1(101,request("1",null)),
            IdempotencyFingerprint.v1(202,request("1",null))));
    }
    @Test void excessiveDecimalPrecisionRejectedBeforeCanonicalization() {
        assertThrows(org.springframework.web.server.ResponseStatusException.class,
            ()->IdempotencyFingerprint.v1(101,request("1.000",null)));
    }
}
