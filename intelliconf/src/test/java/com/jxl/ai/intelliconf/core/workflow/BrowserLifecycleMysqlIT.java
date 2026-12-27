package com.jxl.ai.intelliconf.core.workflow;

import com.jxl.ai.intelliconf.IntelliconfApplication;
import com.jxl.ai.intelliconf.dao.entity.ConfMemberInvitationDO;
import com.jxl.ai.intelliconf.service.EmailService;
import com.jxl.ai.intelliconf.service.impl.ConferenceTaskAttachmentServiceImpl;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.Answers;
import org.redisson.api.RedissonClient;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.core.io.FileSystemResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.util.ReflectionTestUtils;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

import static org.mockito.Mockito.*;
import static org.junit.jupiter.api.Assertions.*;

/** Opt in only on an empty, disposable loopback database. No fixture SQL after schema setup. */
@EnabledIfEnvironmentVariable(named="INTELLICONF_BROWSER_PORT",matches="[0-9]{4,5}")
@SpringBootTest(classes=IntelliconfApplication.class,webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties={"spring.config.name=isolated-browser","server.address=127.0.0.1",
                "spring.data.redis.host=127.0.0.1","spring.data.redis.port=1",
                "spring.mail.host=127.0.0.1","spring.mail.port=1","spring.mail.username=demo@example.invalid",
                "logging.level.root=WARN","spring.sql.init.mode=never",
                "mybatis-plus.global-config.db-config.id-type=auto"})
class BrowserLifecycleMysqlIT {
    @DynamicPropertySource
    static void setup(DynamicPropertyRegistry registry) {
        String url="jdbc:mysql://127.0.0.1:"+System.getenv("INTELLICONF_BROWSER_PORT")
                +"/browser_test?useSSL=false&allowPublicKeyRetrieval=true";
        var source=new DriverManagerDataSource(url,"root","");
        var db=new JdbcTemplate(source);
        assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=DATABASE()",Integer.class));
        var init=new ResourceDatabasePopulator(new FileSystemResource("../deploy/init/00_schema.sql"));
        init.setSqlScriptEncoding("UTF-8");
        init.execute(source);
        registry.add("spring.datasource.url",()->url);
        registry.add("spring.datasource.username",()->"root");
        registry.add("spring.datasource.password",()->"");
    }

    @LocalServerPort int port;
    @Autowired ConferenceTaskAttachmentServiceImpl attachments;
    @MockBean EmailService email;
    @MockBean(answer=Answers.RETURNS_DEEP_STUBS) RedissonClient redisson;
    @MockBean(answer=Answers.RETURNS_DEEP_STUBS) StringRedisTemplate redis;

    @Test void browserJourney(@TempDir Path temp) throws Exception {
        ReflectionTestUtils.setField(attachments,"attachmentRoot",temp.resolve("uploads"));
        when(redisson.getLock(anyString()).tryLock()).thenReturn(true);
        Map<String,Map<Object,Object>> sessions=new ConcurrentHashMap<>();
        var hashes=redis.opsForHash();
        doAnswer(call->{
            sessions.computeIfAbsent(call.getArgument(0),k->new ConcurrentHashMap<>())
                    .put(call.getArgument(1),call.getArgument(2));
            return null;
        }).when(hashes).put(anyString(),any(),any());
        when(hashes.entries(anyString())).thenAnswer(call->sessions.getOrDefault(call.getArgument(0),Map.of()));
        when(hashes.get(anyString(),any())).thenAnswer(call->sessions.getOrDefault(call.getArgument(0),Map.of()).get(call.getArgument(1)));
        doAnswer(call->{
            ConfMemberInvitationDO invitation=call.getArgument(1);
            Files.writeString(temp.resolve("invite-"+invitation.getId()),invitation.getInvitationToken());
            return null;
        }).when(email).sendCommitteeInvitationEmail(any(),any(),anyString());
        var process=new ProcessBuilder("node","tests/liveLifecycle.mjs",Integer.toString(port),temp.toString())
                .directory(Path.of("../IntelliConfFront").toFile()).redirectErrorStream(true).redirectOutput(temp.resolve("browser.log").toFile()).start();
        if (!process.waitFor(200,TimeUnit.SECONDS)) {
            process.destroyForcibly();
            fail("Browser journey timed out");
        }
        String report=Files.readString(temp.resolve("browser.log"));
        System.out.println(report);
        assertEquals(0,process.exitValue(),report);
        assertTrue(report.contains("L10 PASS"),report);
    }
}
