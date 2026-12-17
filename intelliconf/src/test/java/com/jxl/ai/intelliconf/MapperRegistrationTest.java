package com.jxl.ai.intelliconf;

import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import com.jxl.ai.intelliconf.dao.mapper.ConferenceMapper;
import com.jxl.ai.intelliconf.invitation.ConferenceInvitationConfigMapper;
import com.jxl.ai.intelliconf.invitation.InvitationGatewayProperties;
import com.jxl.ai.intelliconf.invitation.InvitationGatewayService;
import com.jxl.ai.intelliconf.service.ConferenceService;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.annotation.MapperScannerRegistrar;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.type.AnnotationMetadata;

import javax.sql.DataSource;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

class MapperRegistrationTest {
    @Test
    void applicationScanWiresInvitationGatewayWithoutScanningServiceInterfaces() throws Exception {
        var factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(mock(DataSource.class));
        try (var context = new AnnotationConfigApplicationContext()) {
            context.getBeanFactory().registerSingleton("sqlSessionFactory", factory.getObject());
            new MapperScannerRegistrar().registerBeanDefinitions(
                    AnnotationMetadata.introspect(IntelliconfApplication.class), context);
            context.register(InvitationGatewayProperties.class, InvitationGatewayService.class);
            context.refresh();
            assertNotNull(context.getBean(ConferenceInvitationConfigMapper.class));
            assertNotNull(context.getBean(InvitationGatewayService.class));
            assertNotNull(context.getBean(ConferenceMapper.class));
            assertTrue(context.containsBean("authorDiscoveryJobMapper"));
            assertTrue(context.getBeansOfType(ConferenceService.class).isEmpty());
        }
    }
}
