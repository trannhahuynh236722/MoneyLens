package com.moneylens.backend;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

// Full-context smoke test with no real DataSource or DB/JWT secrets.
@SpringBootTest(properties = {
        "moneylens.jwt.secret=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
        "moneylens.email.provider=disabled"
})
class MoneylensBackendApplicationTests {
    @org.springframework.test.context.bean.override.mockito.MockitoBean
    private javax.sql.DataSource dataSource;
    @org.springframework.test.context.bean.override.mockito.MockitoBean
    private org.springframework.jdbc.core.JdbcTemplate jdbcTemplate;

	@Test
	void contextLoads() throws Exception {
        org.mockito.Mockito.verify(dataSource, org.mockito.Mockito.never()).getConnection();
	}

}
