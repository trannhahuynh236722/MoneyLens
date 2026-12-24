package com.moneylens.backend.auth.session;

import java.time.*;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class RefreshTokenRotationTest {
    @Test void rejectsMalformedTokensBeforeDatabaseAndNeverEchoesSecrets() {
        var jdbc=mock(JdbcTemplate.class);
        var manager=mock(org.springframework.transaction.PlatformTransactionManager.class);
        var service=new RefreshTokenRotationService(jdbc,manager,new SessionSecrets(),
                Clock.systemUTC(),Duration.ofDays(1));
        var result=service.rotate("secret-invalid");
        assertEquals(RefreshTokenRotationService.Status.INVALID,result.status());
        assertNull(result.token());
        assertFalse(result.toString().contains("secret"));
        verifyNoInteractions(jdbc,manager);
    }
}
