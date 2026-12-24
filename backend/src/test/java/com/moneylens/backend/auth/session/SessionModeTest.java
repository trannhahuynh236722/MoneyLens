package com.moneylens.backend.auth.session;

import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.test.context.support.TestPropertySourceUtils;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class SessionModeTest {
    @Test void defaultsOffWithoutResolvingOrConnectingDatasource() {
        try(var ctx=new AnnotationConfigApplicationContext()) {
            ctx.register(SessionMode.Config.class); ctx.refresh();
            assertFalse(ctx.getBean(SessionMode.class).enabled());
        }
    }
    @Test void optInRejectsOrdinaryDatasourceWithoutConnecting() {
        DataSource ds=mock(DataSource.class);
        try(var ctx=new AnnotationConfigApplicationContext()) {
            TestPropertySourceUtils.addInlinedPropertiesToEnvironment(ctx,"moneylens.auth.session-qa-enabled=true");
            ctx.registerBean(DataSource.class,()->ds); ctx.register(SessionMode.Config.class);
            assertThrows(org.springframework.beans.BeansException.class,ctx::refresh);
            verifyNoInteractions(ds);
        }
    }
}
