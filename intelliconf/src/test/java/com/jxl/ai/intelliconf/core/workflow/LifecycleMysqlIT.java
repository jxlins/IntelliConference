package com.jxl.ai.intelliconf.core.workflow;

import cn.hutool.core.bean.BeanUtil;
import com.jxl.ai.intelliconf.core.data.PaperLedger;
import com.jxl.ai.intelliconf.core.data.ResultBatches;
import com.jxl.ai.intelliconf.core.data.PaperExceptions;
import com.jxl.ai.intelliconf.core.data.PaperProgress;
import com.jxl.ai.intelliconf.core.data.ProgramService;
import com.jxl.ai.intelliconf.core.data.ProgramReadiness;
import com.jxl.ai.intelliconf.core.data.DeliveryReview;
import com.jxl.ai.intelliconf.core.data.RegistrationService;
import com.jxl.ai.intelliconf.core.data.ShiftService;
import com.jxl.ai.intelliconf.core.data.FieldService;
import com.jxl.ai.intelliconf.core.data.FieldService.Entry;
import com.jxl.ai.intelliconf.core.data.ShiftService.Assignment;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import com.jxl.ai.intelliconf.common.biz.user.UserContext;
import com.jxl.ai.intelliconf.common.biz.user.UserInfoDTO;
import com.jxl.ai.intelliconf.common.convention.exception.ClientException;
import com.jxl.ai.intelliconf.config.*;
import com.jxl.ai.intelliconf.dao.entity.*;
import com.jxl.ai.intelliconf.dao.mapper.*;
import com.jxl.ai.intelliconf.dto.req.*;
import com.jxl.ai.intelliconf.service.*;
import com.jxl.ai.intelliconf.service.impl.*;
import org.apache.ibatis.session.SqlSession;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.core.io.FileSystemResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

import java.util.List;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@EnabledIfEnvironmentVariable(named="INTELLICONF_TEST_PORT", matches="[0-9]{4,5}")
class LifecycleMysqlIT {
    private JdbcTemplate db;
    private SqlSession session;
    private <T> T mapper(Class<T> type) { return session.getMapper(type); }

    private void login(String id) {
        UserContext.setUser(UserInfoDTO.builder().userId(id).username("test" + id).build());
    }

    private void verifyToolApproval(ConferenceMemberRoleServiceImpl members, ConfTaskMapper tasks, ConferenceTaskServiceImpl service, TaskInbox inbox) {
        var registry = new com.jxl.ai.intelliconf.tools.ToolRegistry(members,tasks,"");
        var runs = new com.jxl.ai.intelliconf.tools.ToolExecution(registry,db);
        long id = db.queryForObject("SELECT id FROM conf_task WHERE conference_id=1 AND task_code='PROCESS_VISA_INVITATION_LETTERS'",Long.class);
        db.update("UPDATE conf_task SET principal_user_id=2 WHERE conference_id=1 AND id=?",id);
        var calls = new java.util.concurrent.atomic.AtomicInteger();
        var request = new org.springframework.mock.web.MockHttpServletRequest();
        request.addHeader("X-Task-Id",String.valueOf(id));
        java.util.function.Function<String,Integer> submit = value -> runs.controlled(request,1L,"SEAL",
                com.jxl.ai.intelliconf.tools.ToolExecution.digest(value),"fixture",calls::incrementAndGet,
                result -> new com.jxl.ai.intelliconf.tools.ToolExecution.Outcome("SUCCESS","done"));
        login("2");
        assertThrows(ClientException.class, () -> submit.apply("a"));
        request.addHeader("X-Tool-Intent","REQUEST");
        request.addHeader("X-Review-Ref","mock-001");
        assertNull(submit.apply("a"));
        long approval = runs.recent(1L,id,"2").get(0).id();
        assertTrue(runs.recent(1L,id,"3").isEmpty());
        assertThrows(ClientException.class, () -> runs.review(1L,id,approval,"SEAL",true));
        login("1");
        assertThrows(ClientException.class, () -> runs.review(2L,id,approval,"SEAL",true));
        runs.review(1L,id,approval,"SEAL",true);
        assertThrows(ClientException.class, () -> runs.review(1L,id,approval,"SEAL",false));
        login("2");
        request.removeHeader("X-Tool-Intent");
        request.addHeader("X-Tool-Intent","EXECUTE");
        request.addHeader("X-Approval-Id",String.valueOf(approval));
        assertThrows(ClientException.class, () -> submit.apply("b"));
        assertEquals(0,calls.get());
        assertEquals(1,submit.apply("a"));
        assertThrows(ClientException.class, () -> submit.apply("a"));
        assertEquals(1,calls.get());
        request.removeHeader("X-Tool-Intent");
        request.addHeader("X-Tool-Intent","REQUEST");
        assertNull(submit.apply("a"));
        long rejected = runs.recent(1L,id,"2").get(0).id();
        login("1");
        runs.review(1L,id,rejected,"SEAL",false);
        login("2");
        request.removeHeader("X-Tool-Intent");
        request.removeHeader("X-Approval-Id");
        request.addHeader("X-Tool-Intent","EXECUTE");
        request.addHeader("X-Approval-Id",String.valueOf(rejected));
        assertThrows(ClientException.class, () -> submit.apply("a"));
        request.removeHeader("X-Tool-Intent");
        request.addHeader("X-Tool-Intent","REQUEST");
        assertNull(submit.apply("a"));
        long stale = runs.recent(1L,id,"2").get(0).id();
        login("1");
        runs.review(1L,id,stale,"SEAL",true);
        db.update("""
                INSERT INTO conf_member_role(conference_id,user_id,role_code,role_name,committee_type,committee_name)
                SELECT 1,4,role_code,role_name,committee_type,committee_name FROM conf_committee_role_def
                WHERE role_code='SECRETARY'
                """);
        var assign = new TaskAssignReqDTO();
        assign.setAssigneeUserId(4L);
        login("2");
        assertFalse(members.canManageStaff(1L,"2"));
        assertFalse(service.listTaskAssigneeCandidates(1L,id,"2").isEmpty());
        service.assignTask(1L,id,"2",assign);
        assertTrue(inbox.list(1L,"2").stream().anyMatch(m -> m.kind().equals("RELEASED") && m.taskId()==0));
        assertFalse(inbox.list(1L,"2").stream().anyMatch(m -> m.taskId()==id));
        assertThrows(ClientException.class, () -> submit.apply("a"));
        assign.setAssigneeUserId(2L);
        assertThrows(ClientException.class, () -> service.assignTask(1L,id,"2",assign));
        login("4");
        assertTrue(inbox.list(1L,"4").stream().anyMatch(m -> m.kind().equals("TRANSFER") && m.taskId()==id));
        service.assignTask(1L,id,"4",assign);
        login("1");
        assertEquals(2,new Collaboration(db,members).board(1L,id,"1").transfers().size());
        login("2");
        request.removeHeader("X-Tool-Intent");
        request.removeHeader("X-Approval-Id");
        request.addHeader("X-Tool-Intent","EXECUTE");
        request.addHeader("X-Approval-Id",String.valueOf(stale));
        assertThrows(ClientException.class, () -> submit.apply("a"));
        assertEquals("INVALIDATED",runs.recent(1L,id,"2").get(0).state());
        assertEquals(1,calls.get());
        login("1");
        db.update("UPDATE conf_member_role SET member_status='REMOVED' WHERE conference_id=1 AND user_id=4 AND role_code='SECRETARY'");
        db.update("""
                INSERT INTO conf_member_role(conference_id,user_id,role_code,role_name,committee_type,committee_name)
                SELECT 1,2,role_code,role_name,committee_type,committee_name FROM conf_committee_role_def
                WHERE role_code='PUBLICITY_CHAIR'
                """);
        long mail = db.queryForObject("SELECT id FROM conf_task WHERE conference_id=1 AND task_code='SEND_FIRST_CFP_EMAIL'",Long.class);
        service.assignTask(1L,mail,"1",assign);
        login("2");
        request.removeHeader("X-Task-Id");
        request.removeHeader("X-Tool-Intent");
        request.removeHeader("X-Approval-Id");
        request.addHeader("X-Task-Id",String.valueOf(mail));
        request.addHeader("X-Tool-Intent","REQUEST");
        java.util.function.Function<String,Integer> send = recipient -> runs.controlled(request,1L,"MAIL",
                com.jxl.ai.intelliconf.tools.ToolExecution.digest("sample","body",recipient),"fixture",calls::incrementAndGet,
                result -> new com.jxl.ai.intelliconf.tools.ToolExecution.Outcome("SUCCESS","mock only"));
        assertNull(send.apply("a@example.org"));
        var mailRun = runs.recent(1L,mail,"2").get(0);
        assertFalse(mailRun.summary().contains("example.org"));
        login("1");
        runs.review(1L,mail,mailRun.id(),"MAIL",true);
        login("2");
        request.removeHeader("X-Tool-Intent");
        request.addHeader("X-Tool-Intent","EXECUTE");
        request.addHeader("X-Approval-Id",String.valueOf(mailRun.id()));
        assertThrows(ClientException.class, () -> send.apply("b@example.org"));
        assertEquals(2,send.apply("a@example.org"));
        assertThrows(ClientException.class, () -> send.apply("a@example.org"));
        login("1");
    }

    private void verifyField(ShiftService shifts,FieldService field,long id,java.time.LocalDateTime start,java.time.LocalDateTime end) {
        login("1");
        shifts.assign(30,"1",new Assignment("test3","A","SUPERVISOR","Hall",start,end,"watch",null));
        shifts.assign(30,"1",new Assignment("test4","B","SUPERVISOR","Other",start,end,"other",null));
        long boss=shifts.roster(30,"1").stream().filter(r->r.username().equals("test3")).findFirst().orElseThrow().id();
        long other=shifts.roster(30,"1").stream().filter(r->r.username().equals("test4")).findFirst().orElseThrow().id();
        db.update("""
                INSERT INTO conf_program(conference_id,slot_no,title,room,speaker,chair,starts_at,ends_at,audience,outcome,memo,revision,changed_by)
                VALUES (30,'A1','Test','Hall','speaker@example.org','chair@example.org',DATE_SUB(NOW(),INTERVAL 1 MINUTE),
                DATE_ADD(NOW(),INTERVAL 5 MINUTE),'','PLANNED','',1,'1')
                """);
        login("90");
        var fault=new Entry("fixture-issue-01","FAULT","audio","offline",null,null);
        assertThrows(ClientException.class, () -> field.post(31,id,"90",fault));
        field.post(30,id,"90",fault);
        field.post(30,id,"90",fault);
        var board=field.board(30,id,"90");
        assertEquals(1,board.events().size());
        long event=board.events().get(0).id();
        assertThrows(ClientException.class, () -> field.post(30,id,"90",
                new Entry("fixture-issue-01","CHECK","audio","changed input",null,null)));
        field.post(30,id,"90",new Entry("fixture-check-01","CHECK","projector","OK",null,null));
        field.post(30,id,"90",new Entry("fixture-issue-02","ISSUE","power","needs inspection",null,null));
        assertEquals(3,field.board(30,id,"90").events().size());
        assertTrue(board.slots().isEmpty());
        assertThrows(ClientException.class, () -> field.board(31,id,"90"));
        assertThrows(ClientException.class, () -> field.board(30,boss,"90"));
        assertThrows(ClientException.class, () -> field.act(30,id,"90",event,"CLAIM",""));
        assertThrows(ClientException.class, () -> field.post(30,id,"90",new Entry("fixture-wrong-01","HANDOFF","next","notes",other,null)));
        field.post(30,id,"90",new Entry("fixture-handover","HANDOFF","next","notes",boss,null));
        var report=new Entry("fixture-report01","PRESENTED","A1","chair confirmed",null,1);
        assertThrows(ClientException.class, () -> field.post(30,id,"90",report));
        login("4");
        assertTrue(field.board(30,other,"4").events().isEmpty());
        assertThrows(ClientException.class, () -> field.act(30,other,"4",event,"CLAIM",""));
        assertThrows(ClientException.class, () -> field.post(30,other,"4",report));
        login("3");
        var team=field.board(30,boss,"3");
        assertEquals(1,team.slots().size());
        long handoff=team.events().stream().filter(e->e.kind().equals("HANDOFF")).findFirst().orElseThrow().id();
        login("90");
        assertThrows(ClientException.class, () -> field.act(30,id,"90",handoff,"ACK","wrong receiver"));
        login("3");
        assertThrows(ClientException.class, () -> field.act(30,boss,"3",event,"RESOLVE","not claimed"));
        field.act(30,boss,"3",handoff,"ACK","received");
        assertThrows(ClientException.class, () -> field.act(30,boss,"3",handoff,"ACK","again"));
        field.act(30,boss,"3",event,"CLAIM","");
        field.act(30,boss,"3",event,"RESOLVE","fixed");
        assertThrows(ClientException.class, () -> field.act(30,boss,"3",event,"RESOLVE","again"));
        assertThrows(ClientException.class, () -> field.post(30,boss,"3",
                new Entry("fixture-stale-01","PRESENTED","A1","old",null,0)));
        db.update("UPDATE conf_program SET starts_at=DATE_ADD(NOW(),INTERVAL 3 MINUTE) WHERE conference_id=30");
        assertThrows(ClientException.class, () -> field.post(30,boss,"3",report));
        db.update("UPDATE conf_program SET starts_at=DATE_SUB(NOW(),INTERVAL 1 MINUTE) WHERE conference_id=30");
        field.post(30,boss,"3",report);
        field.post(30,boss,"3",report);
        assertEquals("speaker@example.org",db.queryForObject("SELECT presented_by FROM conf_program WHERE conference_id=30",String.class));
        assertThrows(ClientException.class, () -> field.post(30,boss,"3",new Entry("fixture-report02","ABSENT","A1","changed",null,1)));
        login("90");
        assertTrue(field.board(30,id,"90").events().stream().anyMatch(e->"fixed".equals(e.result())));
        var guest = new Entry("field-checkin-01","CHECK_IN","Guest","verified",null,null,"guest@example.org");
        assertThrows(ClientException.class, () -> field.post(30,id,"90",guest));
        login("1");
        db.update("INSERT INTO sys_user(id,username,password,email,del_flag) VALUES(91,'desk91','demo','desk@example.org',0)");
        shifts.assign(30,"1",new Assignment("desk91","Desk","RECEPTION","Hall",start,end,"registration",null));
        var desk=shifts.mine("91").get(0).id();
        db.update("""
                INSERT INTO conf_registration(conference_id,email,name,state,currency,amount,revision,changed_by)
                VALUES(30,'guest@example.org','Guest','FREE','CNY',0,1,'1'),(31,'guest@example.org','Guest','FREE','CNY',0,1,'1')
                """);
        login("91");
        assertThrows(ClientException.class, () -> field.post(31,desk,"91",guest));
        assertThrows(ClientException.class, () -> field.post(30,desk,"91",
                new Entry("field-wrong-name","CHECK_IN","Other","verified",null,null,guest.email())));
        field.post(30,desk,"91",guest);
        field.post(30,desk,"91",guest);
        assertThrows(ClientException.class, () -> field.post(30,desk,"91",
                new Entry("field-checkin-02","CHECK_IN","Guest","verified",null,null,guest.email())));
        assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM conf_registration WHERE checked_in_at IS NOT NULL AND email='guest@example.org'",Integer.class));
        assertFalse(field.board(30,desk,"91").toString().contains("guest@example.org"));
        var manager=new ProgramService(db,new ConferenceMemberRoleServiceImpl(mapper(ConferenceMapper.class),
                mapper(ConfMemberRoleMapper.class)),new ProgramReadiness(db));
        login("1");
        var topic=new ProgramService.Slot("M1","Move","Hall","prev@example.org","host@example.org","",start,start.plusMinutes(2),
                List.of(),"PLANNED","","",0);
        manager.save(30,"1",topic);
        manager.save(30,"1",new ProgramService.Slot("M1","Move","Other",topic.speaker(),topic.chair(),"",start,topic.end(),
                List.of(),"PLANNED","","",1));
        var substitute=new Entry("field-substitute","SUBSTITUTE","M1","verified",null,2,"alt@example.org");
        login("3");
        assertEquals("Other",field.board(30,boss,"3").moves().get(0).toRoom());
        assertThrows(ClientException.class, () -> field.post(30,boss,"3",substitute));
        login("4");
        assertEquals(1,field.board(30,other,"4").moves().size());
        assertThrows(ClientException.class, () -> field.post(30,other,"4",
                new Entry("field-old-version","SUBSTITUTE","M1","verified",null,1,substitute.email())));
        field.post(30,other,"4",substitute);
        field.post(30,other,"4",substitute);
        assertThrows(ClientException.class, () -> field.post(30,other,"4",
                new Entry("field-substitute","SUBSTITUTE","M1","verified",null,2,"different@example.org")));
        assertEquals(substitute.email(),db.queryForObject("SELECT presented_by FROM conf_program WHERE conference_id=30 AND slot_no='M1'",String.class));
        login("90");
    }

    private void verifyShifts(ConferenceMemberRoleServiceImpl members) {
        var shifts=new ShiftService(db,members);
        var start=java.time.LocalDateTime.now(java.time.ZoneId.of("Asia/Shanghai")).withSecond(0).withNano(0).minusMinutes(5);
        var end=start.plusHours(1);
        db.update("INSERT INTO sys_user(id,username,password,email,del_flag) VALUES(90,'helper90','fixture','helper90@example.org',0)");
        for (long conf:List.of(30L,31L)) {
            db.update("""
                    INSERT INTO conferences(id,title,short_name,create_user,del_flag,conference_start_date,conference_end_date)
                    VALUES(?, 'Demo',?,'1',0,DATE_SUB(NOW(),INTERVAL 2 DAY),DATE_ADD(NOW(),INTERVAL 2 DAY))
                    """,conf,"SHIFT"+conf);
        }
        db.update("""
                INSERT INTO conf_member_role(conference_id,user_id,role_code,role_name,committee_type,committee_name)
                SELECT 30,4,role_code,role_name,committee_type,committee_name FROM conf_committee_role_def WHERE role_code='LOCAL_CHAIR'
                """);
        var work=new Assignment("helper90","A","VOLUNTEER","Hall",start,end,"test equipment",null);
        login("4");
        shifts.assign(30,"4",work);
        long id=shifts.roster(30,"4").get(0).id();
        assertThrows(ClientException.class, () -> ShiftService.checkWindow(db,30,new java.util.Date(),
                new java.util.Date(System.currentTimeMillis()+86400000L)));
        assertThrows(ClientException.class, () -> shifts.assign(30,"4",
                new Assignment("HELPER90","A","VOLUNTEER","Hall",end,end.plusHours(1),"invalid",null)));
        assertThrows(ClientException.class, () -> shifts.assign(30,"4",
                new Assignment("helper90","A","VOLUNTEER","Hall",end,end.plusDays(5),"invalid",null)));
        assertThrows(ClientException.class, () -> shifts.assign(30,"4",work));
        assertThrows(ClientException.class, () -> shifts.roster(31,"4"));
        assertThrows(ClientException.class, () -> shifts.assign(30,"4",
                new Assignment("helper90","A","VOLUNTEER","Hall",end,start,"bad",null)));
        login("1");
        assertThrows(ClientException.class, () -> shifts.assign(31,"1",work));
        shifts.assign(31,"1",new Assignment("helper90","B","TECH","Room",end,end.plusHours(1),"private",null));
        long next=shifts.roster(31,"1").get(0).id();
        login("90");
        assertFalse(members.isConferenceMember(30L,"90"));
        assertThrows(ClientException.class, () -> members.requireMember(30L,"90"));
        assertThrows(ClientException.class, () -> new Collaboration(db,members).board(30L,null,"90"));
        assertEquals(2,shifts.mine("90").size());
        assertEquals("test equipment",shifts.detail(30,id,"90").instructions());
        var field=new FieldService(db,shifts);
        verifyField(shifts,field,id,start,end);
        assertNull(shifts.mine("90").get(1).instructions());
        assertThrows(ClientException.class, () -> shifts.detail(31,next,"90"));
        assertThrows(ClientException.class, () -> shifts.detail(31,id,"90"));
        assertThrows(ClientException.class, () -> shifts.roster(30,"90"));
        assertThrows(ClientException.class, () -> shifts.revoke(30,id,"90"));
        login("1");
        assertThrows(ClientException.class, () -> shifts.detail(30,id,"1"));
        assertThrows(ClientException.class, () -> shifts.revoke(31,id,"1"));
        shifts.assign(30,"1",new Assignment("test2","B","TECH","Office",start,end,"handover",id));
        long replacement=shifts.roster(30,"1").stream().filter(r->r.username().equals("test2")).findFirst().orElseThrow().id();
        login("90");
        assertThrows(ClientException.class, () -> shifts.detail(30,id,"90"));
        assertThrows(ClientException.class, () -> field.board(30,id,"90"));
        login("2");
        assertEquals("handover",shifts.detail(30,replacement,"2").instructions());
        db.update("UPDATE conf_onsite_shift SET ends_at=NOW() WHERE id=?",replacement);
        assertThrows(ClientException.class, () -> shifts.detail(30,replacement,"2"));
        assertThrows(ClientException.class, () -> field.post(30,replacement,"2",
                new Entry("expire-test-0001","ISSUE","audio","offline",null,null)));
        login("1");
        shifts.revoke(31,next,"1");
        login("90");
        assertTrue(shifts.mine("90").isEmpty());
        login("1");
        assertThrows(ClientException.class, () -> shifts.revoke(31,next,"1"));
        db.update("UPDATE conferences SET current_state='ARCHIVED' WHERE id=30");
        assertThrows(ClientException.class, () -> shifts.assign(30,"1",work));
    }

    @AfterEach void close() {
        if (session != null) session.close();
        UserContext.removeUser();
    }

    private void initialize(String database) throws Exception {
        var data = new DriverManagerDataSource("jdbc:mysql://127.0.0.1:" + System.getenv("INTELLICONF_TEST_PORT")
                + "/" + database + "?useSSL=false&allowPublicKeyRetrieval=true", "root", "");
        db = new JdbcTemplate(data);
        var schema = new ResourceDatabasePopulator(new FileSystemResource("../deploy/init/00_schema.sql"));
        schema.setSqlScriptEncoding("UTF-8");
        schema.execute(data);
        new ConferenceTaskSchemaCompatibilityInitializer(db).run(null);
        new ConferenceSetupSchemaCompatibilityInitializer(db).run(null);
        // The isolated schema was just recreated. Rehearse an existing deployment, then a second startup.
        db.execute("ALTER TABLE conf_member_role DROP COLUMN staff_delegated");
        new CommitteeInvitationSchemaCompatibilityInitializer(db).run(null);
        new CommitteeInvitationSchemaCompatibilityInitializer(db).run(null);
        new TaskMailPlanSchemaInitializer(db).run(null);
        new ConferenceWorkflowTemplateInitializer(data,db).run(null);
        var config = new MybatisConfiguration();
        config.setMapUnderscoreToCamelCase(true);
        config.setLocalCacheScope(org.apache.ibatis.session.LocalCacheScope.STATEMENT);
        for (var type : List.of(ConferenceMapper.class, ConfTaskMapper.class, ConfTaskDefMapper.class,
                ConfStageMapper.class, ConfStageDefMapper.class, ConfTaskAttachmentMapper.class, ConfTaskLogMapper.class,
                ConfCommitteeRoleDefMapper.class, ConfMemberRoleMapper.class, ConfMemberInvitationMapper.class,
                ConferenceMailAccountMapper.class, ConfTaskMailPlanMapper.class, UserMapper.class)) config.addMapper(type);
        var factory = new MybatisSqlSessionFactoryBean();
        factory.setConfiguration(config);
        factory.setDataSource(data);
        session = factory.getObject().openSession(true);
    }

    @Test void delegatedTeam(@org.junit.jupiter.api.io.TempDir java.nio.file.Path uploads) throws Exception {
        initialize("team_test");
        new TeamRehearsal(db, session, uploads).run();
    }

    @Test void sevenStages() throws Exception {
        initialize("workflow_test");
        var data=db.getDataSource();
        var conference = mapper(ConferenceMapper.class);
        var tasks = mapper(ConfTaskMapper.class);
        var stages = mapper(ConfStageMapper.class);
        var roles = mapper(ConfMemberRoleMapper.class);
        var definitions = mapper(ConfCommitteeRoleDefMapper.class);
        var members = new ConferenceMemberRoleServiceImpl(conference, roles);
        var permissions = new ConferencePermissionServiceImpl(conference);
        var redis = mock(StringRedisTemplate.class, RETURNS_DEEP_STUBS);
        var registrations = new com.jxl.ai.intelliconf.core.data.RegistrationService(db,members);
        var reviews = new ReviewFlow(db,members,tasks);
        var readiness = new ProgramReadiness(db);
        var deliveryReview=new DeliveryReview(db,members);
        var taskGate = new TaskGate(registrations,tasks,mapper(ConferenceMailAccountMapper.class),readiness,deliveryReview);
        var service = new ConferenceTaskServiceImpl(taskGate,
                mapper(ConfTaskMailPlanMapper.class), null, tasks, mapper(ConfTaskDefMapper.class), stages,
                mapper(ConfStageDefMapper.class), conference, null, null, mapper(ConfTaskAttachmentMapper.class),
                mapper(ConfTaskLogMapper.class), null, definitions, roles, null, members, permissions, redis,reviews);
        login("1");
        db.update("""
                INSERT INTO conferences(id,title,short_name,create_user,create_time,del_flag,setup_status,
                paper_submission_deadline,notification_of_acceptance,camera_ready_submission,early_bird_registration,
                conference_start_date,conference_end_date)
                VALUES(1,'Demo','DEMO','1','2024-01-01',0,'DATES_COMPLETED','2024-02-01','2024-03-01',
                '2024-03-15','2024-04-01','2024-05-01','2024-05-03')
                """);
        var info = mock(ConferenceService.class);
        when(info.resolveConference("DEMO")).thenAnswer(call -> conference.selectById(1L));
        var setup = new ConferenceStageServiceImpl(members, info, permissions, conference,
                mapper(ConfStageDefMapper.class), stages, service, redis);
        var preview = setup.generateStagePreview("DEMO").stream()
                .map(r -> BeanUtil.toBean(r, ConferenceStageGenerateReqDTO.class)).toList();
        assertEquals(7, setup.confirmGenerateStages("DEMO",preview).size());
        assertEquals(82, service.generateTasksForConference(1L,"1").size());
        var invite = new CommitteeInvitationServiceImpl(conference,tasks,definitions,
                mapper(ConfMemberInvitationMapper.class),roles,mapper(UserMapper.class),members,mock(EmailService.class));
        var committeeId = db.queryForObject("SELECT id FROM conf_task WHERE task_code='CONFIRM_CONFERENCE_COMMITTEE'",Long.class);
        assertFalse(service.getTaskSystemCheck(1L,committeeId,"1").getCanComplete());
        long uid = 2;
        for (String role : List.of("SECRETARY","GENERAL_CHAIR","PROGRAM_CHAIR")) {
            String email = "demo"+uid+"@example.org";
            db.update("INSERT INTO sys_user(id,username,password,email,del_flag) VALUES(?,?,?, ?,0)",uid,"test"+uid,"fixture",email);
            var req = new CommitteeInvitationSaveReqDTO();
            req.setInviteeEmail(email);
            req.setRoleDefId(db.queryForObject("SELECT id FROM conf_committee_role_def WHERE role_code=?",Long.class,role));
            req.setSourceTaskId(committeeId);
            var id = invite.saveInvitation(1L,req,"1").getInvitationId();
            invite.sendInvitation(1L,id,"1");
            String token = db.queryForObject("SELECT invitation_token FROM conf_member_invitation WHERE id=?",String.class,id);
            login(String.valueOf(uid));
            invite.acceptInvitation(token,String.valueOf(uid));
            login("1");
            uid++;
        }
        assertTrue(service.getTaskSystemCheck(1L,committeeId,"1").getCanComplete());
        var pick = new TaskAssignReqDTO();
        pick.setAssigneeUserId(2L);
        assertThrows(ClientException.class, () -> service.assignTask(1L,committeeId,"1",pick));
        pick.setAssigneeUserId(3L);
        long secretary = db.queryForObject("SELECT id FROM conf_member_invitation WHERE accepted_user_id=2",Long.class);
        long chair = db.queryForObject("SELECT id FROM conf_member_invitation WHERE accepted_user_id=3",Long.class);
        login("2");
        assertThrows(ClientException.class, () -> service.assignTask(1L,committeeId,"2",pick));
        assertThrows(ClientException.class, () -> invite.setDelegation(1L,secretary,true,"2"));
        login("1");
        assertThrows(ClientException.class, () -> invite.setDelegation(1L,chair,true,"1"));
        invite.setDelegation(1L,secretary,true,"1");
        assertTrue(invite.listInvitations(1L,null,null,null,"1").stream()
                .anyMatch(row -> row.getInvitationId().equals(secretary) && row.isDelegated()));
        login("2");
        assertTrue(members.canManageStaff(1L,"2"));
        var delegatedPlan = new PlanService(db,members,service,new com.fasterxml.jackson.databind.ObjectMapper());
        assertEquals(0,delegatedPlan.get(1,"2").revision());
        assertFalse(members.canManageStaff(2L,"2"));
        assertThrows(ClientException.class, () -> members.requireOrganizer(1L,"2"));
        assertThrows(ClientException.class, () -> permissions.requireAtLeastRole(1L,
                com.jxl.ai.intelliconf.enums.ConferenceRole.COMMITTEE));
        assertThrows(ClientException.class, () -> invite.deleteInvitationAndMember(1L,chair,"2"));
        assertThrows(ClientException.class, () -> invite.deleteInvitationAndMember(1L,secretary,"2"));
        var staff = new CommitteeInvitationSaveReqDTO();
        staff.setSourceTaskId(committeeId);
        staff.setInviteeEmail("local@example.org");
        staff.setRoleDefId(db.queryForObject("SELECT id FROM conf_committee_role_def WHERE role_code='SECRETARY'",Long.class));
        assertThrows(ClientException.class, () -> invite.saveInvitation(1L,staff,"2"));
        staff.setRoleDefId(db.queryForObject("SELECT id FROM conf_committee_role_def WHERE role_code='LOCAL_CHAIR'",Long.class));
        long local = invite.saveInvitation(1L,staff,"2").getInvitationId();
        invite.sendInvitation(1L,local,"2");
        String oldLink = db.queryForObject("SELECT invitation_token FROM conf_member_invitation WHERE id=?",String.class,local);
        invite.cancelInvitation(1L,local,"2");
        assertThrows(ClientException.class, () -> invite.acceptInvitation(oldLink,"2"));
        assertTrue(service.listGeneratedTasksForConference(1L,"2").stream()
                .anyMatch(row -> row.getTaskId().equals(committeeId) && row.getPersonalState() == null));
        assertEquals(1,service.listTaskAssigneeCandidates(1L,committeeId,"2").size());
        service.assignTask(1L,committeeId,"2",pick);
        assertTrue(service.listGeneratedTasksForConference(1L,"2").stream()
                .noneMatch(row -> row.getTaskId().equals(committeeId) && row.getPersonalState() != null));
        login("3");
        assertTrue(service.listGeneratedTasksForConference(1L,"3").stream()
                .anyMatch(row -> row.getTaskId().equals(committeeId) && "ASSIGNED".equals(row.getPersonalState())));
        assertThrows(ClientException.class, () -> service.listGeneratedTasksForConference(2L,"3"));
        login("1");
        invite.setDelegation(1L,secretary,false,"1");
        login("2");
        assertThrows(ClientException.class, () -> invite.listCommitteeRoles(1L,"2"));
        assertThrows(ClientException.class, () -> delegatedPlan.get(1,"2"));
        assertThrows(ClientException.class, () -> service.assignTask(1L,committeeId,"2",pick));
        login("1");
        invite.setDelegation(1L,secretary,true,"1");
        invite.deleteInvitationAndMember(1L,secretary,"1");
        assertFalse(members.canManageStaff(1L,"2"));
        staff.setInviteeEmail("demo2@example.org");
        staff.setRoleDefId(db.queryForObject("SELECT id FROM conf_committee_role_def WHERE role_code='SECRETARY'",Long.class));
        invite.saveInvitation(1L,staff,"1");
        invite.sendInvitation(1L,secretary,"1");
        String rejoinToken = db.queryForObject("SELECT invitation_token FROM conf_member_invitation WHERE id=?",String.class,secretary);
        login("2");
        invite.acceptInvitation(rejoinToken,"2");
        assertTrue(members.hasRole(1L,"2","SECRETARY"));
        assertFalse(members.canManageStaff(1L,"2"));
        login("1");
        assertEquals(1,service.listTaskAssigneeCandidates(1L,committeeId,"1").size());
        assertThrows(ClientException.class, () -> service.assignTask(2L,committeeId,"1",pick));
        db.update("""
                INSERT INTO conference_mail_account(conference_id,provider_type,from_email,smtp_host,smtp_port,username,
                password_cipher,enabled,last_test_status) VALUES(1,'SMTP','test@example.org','localhost',25,'test','fixture',1,'SUCCESS')
                """);
        var all = service.generateTasksForConference(1L,"1");
        assertEquals(82, all.size());
        assertEquals("CONCLUDING",conference.selectById(1L).getCurrentState());
        var inbox=new TaskInbox(db,members,tasks,conference);
        verifyToolApproval(members,tasks,service,inbox);
        assertTrue(inbox.remind(1L,committeeId,"1",3L));
        assertFalse(inbox.remind(1L,committeeId,"1",3L));
        assertThrows(ClientException.class, () -> inbox.remind(1L,committeeId,"1",4L));
        login("3");
        assertThrows(ClientException.class, () -> inbox.remind(1L,committeeId,"3",3L));
        assertThrows(ClientException.class, () -> inbox.list(2L,"3"));
        var originalDue=tasks.selectById(committeeId).getPlannedEndTime();
        db.update("UPDATE conf_task SET planned_end_time=DATE_ADD(NOW(),INTERVAL 1 HOUR) WHERE id=?",committeeId);
        assertTrue(inbox.list(1L,"3").stream().anyMatch(m -> m.kind().equals("DUE") && m.taskId()==committeeId));
        db.update("UPDATE conf_task SET planned_end_time=DATE_SUB(NOW(),INTERVAL 1 HOUR) WHERE id=?",committeeId);
        assertTrue(inbox.list(1L,"3").stream().anyMatch(m -> m.kind().equals("OVERDUE") && m.taskId()==committeeId));
        db.update("UPDATE conf_task SET planned_end_time=? WHERE id=?",originalDue,committeeId);
        db.update("INSERT INTO conf_tool_run(conference_id,task_id,actor,tool_code,request_id,input_digest,state) VALUES(1,?,'3','MAIL','fixture-inbox','fixture','FAILED')",committeeId);
        var messages=inbox.list(1L,"3");
        assertTrue(messages.stream().anyMatch(m -> m.kind().equals("TOOL_ERROR") && m.taskId()==committeeId));
        assertTrue(messages.stream().anyMatch(m -> m.kind().equals("ASSIGN")));
        var reminder=messages.stream().filter(m -> m.kind().equals("REMIND")).findFirst().orElseThrow();
        inbox.read(1L,"3",List.of(reminder.key(),reminder.key()));
        assertEquals(1,inbox.list(1L,"3").stream().filter(m->m.read() && m.kind().equals("REMIND")).count());
        db.update("UPDATE conf_member_role SET member_status='INACTIVE' WHERE conference_id=1 AND user_id=3");
        assertThrows(ClientException.class, () -> inbox.list(1L,"3"));
        db.update("UPDATE conf_member_role SET member_status='ACTIVE' WHERE conference_id=1 AND user_id=3");
        login("4");
        assertThrows(ClientException.class, () -> inbox.read(1L,"4",List.of(reminder.key())));
        login("1");
        var work = new Collaboration(db,members);
        login("3");
        var create = new Collaboration.Command(null,0,"CREATE","设备确认",2L,"核对设备","https://example.org/list");
        work.change(1L,committeeId,"3",create);
        assertThrows(ClientException.class, () -> work.change(1L,committeeId,"3",create));
        assertThrows(ClientException.class, () -> work.change(1L,committeeId,"3",
                new Collaboration.Command(null,0,"CREATE","非法链接",2L,"说明","javascript:void(0)")));
        assertThrows(ClientException.class, () -> work.change(1L,committeeId,"3",
                new Collaboration.Command(null,0,"CREATE","外部人员",999L,"说明","")));
        login("2");
        assertTrue(inbox.list(1L,"2").stream().anyMatch(m -> m.kind().equals("WORK")));
        var mine = work.board(1L,null,"2");
        assertEquals(1,mine.items().size());
        var key = mine.items().get(0).key();
        assertThrows(ClientException.class, () -> work.board(2L,null,"2"));
        assertThrows(ClientException.class, () -> work.board(1L,committeeId,"2"));
        assertThrows(ClientException.class, () -> work.change(1L,committeeId,"2",create));
        login("1");
        assertThrows(ClientException.class, () -> service.completeTask(1L,committeeId,"1",new TaskCompleteReqDTO()));
        assertEquals(1,tasks.openWork(1L,committeeId));
        login("3");
        work.change(1L,committeeId,"3",new Collaboration.Command(key,1,"TRANSFER","",4L,"交给现场组",""));
        login("2");
        assertTrue(work.board(1L,null,"2").items().isEmpty());
        assertFalse(inbox.list(1L,"2").stream().anyMatch(m -> m.kind().equals("WORK")));
        var done = new Collaboration.Command(key,2,"DONE","",null,"确认完成","https://example.org/result");
        assertThrows(ClientException.class, () -> work.change(1L,committeeId,"2",done));
        login("1");
        long programInvite=db.queryForObject("SELECT id FROM conf_member_invitation WHERE accepted_user_id=4",Long.class);
        assertThrows(ClientException.class, () -> invite.deleteInvitationAndMember(1L,programInvite,"1"));
        login("4");
        assertEquals("https://example.org/list",work.board(1L,null,"4").items().get(0).material());
        work.change(1L,committeeId,"4",done);
        assertThrows(ClientException.class, () -> work.change(1L,committeeId,"4",done));
        login("1");
        assertEquals(0,tasks.openWork(1L,committeeId));
        assertEquals(3,work.board(1L,committeeId,"1").items().size());
        work.change(1L,committeeId,"1",new Collaboration.Command(null,0,"CREATE","备用会场",4L,"检查设备",""));
        String cancelled=work.board(1L,committeeId,"1").items().get(0).key();
        work.change(1L,committeeId,"1",new Collaboration.Command(cancelled,1,"CANCEL","",null,"无需备用会场",""));
        assertEquals(0,tasks.openWork(1L,committeeId));
        var first = all.get(0).getTaskId();
        var second = all.get(1).getTaskId();
        db.update("INSERT INTO conf_task_dep(conference_id,from_task_id,to_task_id) VALUES(1,?,?)", first,second);
        assertEquals(1,tasks.outstandingDependencies(1L, second));
        assertTrue(tasks.blockedTaskIds(1L).contains(second));
        assertFalse(tasks.blockedTaskIds(2L).contains(second));
        assertThrows(ClientException.class, () -> service.completeTask(1L,second,"1",new TaskCompleteReqDTO()));
        assertThrows(ClientException.class, () -> service.transferTask(1L,first,"1",new TaskActionReqDTO()));
        assertThrows(ClientException.class, () -> invite.deleteInvitationAndMember(1L,
                db.queryForObject("SELECT id FROM conf_member_invitation WHERE accepted_user_id=3",Long.class),"1"));
        assertEquals(3L,tasks.selectById(committeeId).getPrincipalUserId());
        for (var row : all) {
            var id = row.getTaskId();
            var task = tasks.selectById(id);
            if (TaskGate.sendsMail(task)) {
                db.update("""
                        INSERT INTO conf_task_mail_plan(conference_id,task_id,target_role,subject,content_body,planned_send_time,
                        status,recipient_count,success_count,fail_count,generated_at,created_at,updated_at)
                        VALUES(1,?,'AUTHOR','demo','demo',NOW(),'SENT',1,1,0,NOW(),NOW(),NOW())
                        """,id);
                service.finishMailTask(1L,id);
                continue;
            }
            var command = new TaskCompleteReqDTO();
            command.setCompletionDesc("Fixture checked");
            if ("FILE_UPLOAD".equals(task.getCompletionType()) || EvidenceCheck.supports(task.getTaskCode())) {
                assertThrows(ClientException.class, () -> service.completeTask(1L,id,"1",command));
                db.update("""
                        INSERT INTO conf_task_attachment(conference_id,task_id,file_name,file_url,file_size,uploaded_by,
                        process_type,process_status,success_count) VALUES(1,?,'demo','fixture',10,2,'POTENTIAL_AUTHOR_IMPORT','SUCCESS',1)
                        """,id);
                command.setEvidenceId(db.queryForObject("SELECT id FROM conf_task_attachment WHERE task_id=?",Long.class,id));
            }
            if (id.equals(committeeId)) {
                assertThrows(ClientException.class, () -> reviews.designate(1L,id,"1",999L));
                login("4");
                assertThrows(ClientException.class, () -> reviews.designate(1L,id,"4",4L));
                login("1");
                reviews.designate(1L,id,"1",4L);
                command.setCompletionUrl("https://example.org/draft");
            }
            var result = service.completeTask(1L,id,"1",command);
            if ("PENDING_REVIEW".equals(result.getTaskStatus())) {
                assertTrue(service.listGeneratedTasksForConference(1L,"1").stream()
                        .anyMatch(entry -> entry.getTaskId().equals(id) && "WAIT_REVIEW".equals(entry.getPersonalState())));
                assertThrows(ClientException.class, () -> service.reviewGeneratedTask(1L,id,"1",true,"self",1));
                login("3");
                if (id.equals(committeeId)) {
                    assertThrows(ClientException.class, () -> service.reviewGeneratedTask(1L,id,"3",true,"wrong reviewer",1));
                    login("4");
                    assertTrue(inbox.list(1L,"4").stream().anyMatch(m -> m.kind().equals("REVIEW") && m.taskId()==id.longValue()));
                    assertTrue(service.getTaskDetail(1L,id,"4").getCanReview());
                    assertTrue(service.listGeneratedTasksForConference(1L,"4").stream()
                            .anyMatch(item -> item.getTaskId().equals(id) && "REVIEW".equals(item.getPersonalState())));
                    service.reviewGeneratedTask(1L,id,"4",false,"please recheck",1);
                    login("1");
                    reviews.designate(1L,id,"1",3L);
                    command.setCompletionDesc("approved revision");
                    command.setCompletionUrl(null);
                    service.completeTask(1L,id,"1",command);
                    login("3");
                    assertThrows(ClientException.class, () -> service.reviewGeneratedTask(1L,id,"3",true,"stale",1));
                }
                assertTrue(service.listGeneratedTasksForConference(1L,"3").stream()
                        .anyMatch(entry -> entry.getTaskId().equals(id) && "REVIEW".equals(entry.getPersonalState())));
                service.reviewGeneratedTask(1L,id,"3",true,"checked",id.equals(committeeId) ? 2 : 1);
                if (id.equals(committeeId)) {
                    long target=db.queryForObject("SELECT id FROM conf_task WHERE conference_id=1 AND task_code='PROCESS_VISA_INVITATION_LETTERS'",Long.class);
                    db.update("INSERT INTO conf_task_dep(conference_id,from_task_id,to_task_id,lag_days) VALUES(1,?,?,1)",id,target);
                    login("2");
                    assertTrue(reviews.board(1L,target,"2").incoming().isEmpty());
                    assertThrows(ClientException.class, () -> reviews.receive(1L,target,"2",id,2));
                    db.update("UPDATE conf_task_dep SET lag_days=0 WHERE conference_id=1 AND to_task_id=?",target);
                    assertTrue(inbox.list(1L,"2").stream().anyMatch(m -> m.kind().equals("DELIVERY") && m.taskId()==target));
                    var delivery = reviews.board(1L,target,"2").incoming().get(0);
                    assertEquals("approved revision",delivery.description());
                    assertNull(delivery.material());
                    assertNull(tasks.selectById(id).getCompletionUrl());
                    assertEquals(2,delivery.revision());
                    assertThrows(ClientException.class, () -> reviews.receive(1L,target,"2",id,1));
                    assertThrows(ClientException.class, () -> reviews.receive(2L,target,"2",id,2));
                    reviews.receive(1L,target,"2",id,2);
                    assertFalse(inbox.list(1L,"2").stream().anyMatch(m -> m.kind().equals("DELIVERY") && m.taskId()==target));
                    assertThrows(ClientException.class, () -> reviews.receive(1L,target,"2",id,2));
                    assertNotNull(reviews.board(1L,target,"2").incoming().get(0).receivedAt());
                    login("3");
                    assertTrue(inbox.list(1L,"3").stream().anyMatch(m -> m.kind().equals("RECEIPT")));
                    assertEquals(2L,reviews.board(1L,id,"3").receipts().get(0).receiver());
                    login("4");
                    assertThrows(ClientException.class, () -> reviews.receive(1L,target,"4",id,2));
                }
                login("1");
            }
            assertEquals("COMPLETED",tasks.selectById(id).getTaskStatus(),task.getTaskCode());
            assertThrows(ClientException.class, () -> service.completeTask(1L,id,"1",command));
        }
        assertEquals(82,db.queryForObject("SELECT COUNT(*) FROM conf_task WHERE task_status='COMPLETED'",Integer.class));
        assertEquals(7,db.queryForObject("SELECT COUNT(*) FROM conf_stage WHERE stage_status='COMPLETED' AND progress=100",Integer.class));
        assertEquals("ARCHIVED",conference.selectById(1L).getCurrentState());
        assertTrue(inbox.list(1L,"1").isEmpty());
        assertThrows(ClientException.class, () -> inbox.remind(1L,committeeId,"1",3L));
        assertThrows(ClientException.class, () -> work.change(1L,committeeId,"1",create));
        assertThrows(ClientException.class, () -> invite.setDelegation(1L,secretary,true,"1"));
        assertThrows(ClientException.class, () -> invite.sendInvitation(1L,local,"1"));
        assertEquals(0,tasks.outstandingDependencies(1L, second));
        assertThrows(ClientException.class, () -> service.assignTask(1L,committeeId,"1",pick));
        assertThrows(ClientException.class, () -> setup.confirmGenerateStages("DEMO",preview));
        db.update("INSERT INTO conferences(id,title,short_name,create_user,del_flag) VALUES(2,'Test','WEB','1',0)");
        var planner = new PlanService(db,members,service,new com.fasterxml.jackson.databind.ObjectMapper());
        var dates = new java.util.HashMap<String,String>();
        dates.put("launch","2027-01-01T08:00");
        dates.put("registration","2027-05-25T18:00");
        dates.put("start","2027-06-01T09:00");
        dates.put("end","2027-06-05T17:00");
        dates.put("close","2027-09-01T18:00");
        var online = new OrganizerPlan.Settings("ONLINE","Asia/Shanghai","English",java.util.Set.of(),dates);
        var firstPlan = new PlanService.Profile(0,online);
        var web = planner.preview(2,"1",firstPlan);
        assertEquals(5,web.stages().size());
        assertTrue(web.handoffs().isEmpty());
        assertTrue(web.items().stream().noneMatch(i -> i.code().contains("HOTEL") || i.code().contains("VENUE")
                || i.code().contains("PAYMENT") || i.code().contains("REVIEW") || i.code().contains("SPONSOR")));
        assertThrows(ClientException.class, () -> planner.apply(1,"1",firstPlan));
        login("3");
        assertThrows(ClientException.class, () -> planner.apply(2,"3",firstPlan));
        login("1");
        planner.apply(2,"1",firstPlan);
        assertThrows(ClientException.class, () -> planner.apply(2,"1",firstPlan));
        assertEquals(1,planner.get(2,"1").revision());
        var optional = db.queryForObject("SELECT id FROM conf_task WHERE conference_id=2 AND is_core=0 LIMIT 1",Long.class);
        var mandatory = db.queryForObject("SELECT id FROM conf_task WHERE conference_id=2 AND is_core=1 LIMIT 1",Long.class);
        assertThrows(ClientException.class, () -> service.waiveTask(2L,mandatory,"1","skip"));
        assertThrows(ClientException.class, () -> service.waiveTask(2L,optional,"1"," "));
        login("2");
        var scopedRecords = new com.jxl.ai.intelliconf.core.data.Operations(db,members);
        assertThrows(ClientException.class, () -> scopedRecords.list(2L,"2"));
        login("1");
        db.update("""
                INSERT INTO conf_member_role(conference_id,user_id,role_code,role_name,committee_type,committee_name)
                SELECT 2,user_id,role_code,role_name,committee_type,committee_name FROM conf_member_role
                WHERE conference_id=1 AND member_status='ACTIVE'
                """);
        var records = new com.jxl.ai.intelliconf.core.data.Operations(db,members);
        var budget = new com.jxl.ai.intelliconf.core.data.Operations.Entry("BUDGET","B1","venue",
                "CONFIRMED","","",null,null,"USD",java.math.BigDecimal.TEN,"approved",0);
        assertEquals(1,tasks.unresolvedRecords(2L,"BUDGET"));
        login("3");
        assertThrows(ClientException.class, () -> records.save(2L,"3",budget));
        login("1");
        records.save(2L,"1",budget);
        assertEquals(0,tasks.unresolvedRecords(2L,"BUDGET"));
        assertThrows(ClientException.class, () -> records.save(2L,"1",budget));
        assertTrue(records.list(1L,"1").isEmpty());
        assertEquals(1,records.list(2L,"1").size());
        login("2");
        assertTrue(records.list(2L,"2").isEmpty());
        assertThrows(ClientException.class, () -> records.save(2L,"2",budget));
        var venue = new com.jxl.ai.intelliconf.core.data.Operations.Entry("VENUE","V1","Room",
                "CONFIRMED","","",null,null,"CNY",java.math.BigDecimal.ZERO,"verified",0);
        assertThrows(ClientException.class, () -> records.save(1L,"2",venue));
        records.save(2L,"2",venue);
        assertEquals(List.of(venue.ref()),records.list(2L,"2").stream().map(e -> e.ref()).toList());
        db.update("UPDATE conf_operation SET amount=10,currency='USD' WHERE conference_id=2 AND kind='VENUE'");
        assertEquals(0,records.list(2L,"2").get(0).amount().signum());
        records.save(2L,"2",new com.jxl.ai.intelliconf.core.data.Operations.Entry("VENUE","V1","Hall",
                "CONFIRMED","","",null,null,"CNY",java.math.BigDecimal.ZERO,"updated",1));
        assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM conf_operation WHERE conference_id=2 AND kind='VENUE' AND currency='USD' AND amount=10",Integer.class));
        db.update("UPDATE conf_member_role SET member_status='INACTIVE' WHERE conference_id=2 AND user_id=2");
        assertThrows(ClientException.class, () -> records.list(2L,"2"));
        db.update("UPDATE conf_member_role SET member_status='ACTIVE' WHERE conference_id=2 AND user_id=2");
        login("1");
        new ConferenceWorkflowTemplateInitializer(data,db).run(null);
        assertEquals(web.items().size(),db.queryForObject("SELECT COUNT(*) FROM conf_task WHERE conference_id=2",Integer.class));
        dates.put("submission","2027-03-01T18:00");
        dates.put("notice","2027-04-01T18:00");
        dates.put("author","2027-05-20T18:00");
        dates.put("early","2027-04-08T18:00");
        dates.put("final","2027-05-10T18:00");
        dates.put("rights","2027-05-11T18:00");
        dates.put("delivery","2027-08-01T18:00");
        var hybrid = new PlanService.Profile(1,new OrganizerPlan.Settings("HYBRID","Asia/Shanghai","English",
                java.util.Set.of("papers","publication","paid","early","sponsor","tracks","hotel","mail","certificate"),dates));
        var mixed = planner.preview(2,"1",hybrid);
        assertEquals(7,mixed.stages().size());
        assertEquals(3,mixed.handoffs().size());
        assertTrue(mixed.missingRoles().contains("REGISTRATION_CHAIR"));
        assertEquals("2027-05-10T10:00:00Z",mixed.items().stream().filter(i -> i.code().equals("COLLECT_CAMERA_READY_PAPERS"))
                .findFirst().orElseThrow().end().toInstant().toString());
        assertFalse(mixed.items().stream().anyMatch(i -> i.code().equals("SEND_REVIEW_INVITATIONS")));
        planner.apply(2,"1",hybrid);
        db.update("INSERT INTO conf_contact_pool(id,owner_org_id,name,email) VALUES(101,1,'Demo','demo@example.org')");
        db.update("INSERT INTO conf_member(conf_id,contact_id,role) VALUES(2,101,'AUTHOR')");
        var papers = new PaperLedger(db, members);
        db.update("""
                INSERT INTO conf_member_role(conference_id,user_id,role_code,role_name,committee_type,committee_name,member_name)
                SELECT 2,51,role_code,role_name,committee_type,committee_name,'Demo Registrar'
                FROM conf_committee_role_def WHERE role_code='REGISTRATION_CHAIR'
                """);
        db.update("UPDATE conf_task SET planned_start_time='2024-01-01' WHERE conference_id=2 AND stage_code IN ('REVIEW','REGISTRATION')");
        java.util.function.Function<String,Long> taskIdFor = code -> db.queryForObject(
                "SELECT id FROM conf_task WHERE conference_id=2 AND task_code=?",Long.class,code);
        var imported = taskIdFor.apply("IMPORT_EXTERNAL_RESULTS");
        var ack = taskIdFor.apply("ACK_RESULTS");
        var tracking = taskIdFor.apply("TRACK_AUTHOR_REGISTRATION");
        var assignHandoff = new TaskAssignReqDTO();
        for (var pair : java.util.Map.of(imported,4L,ack,2L,tracking,51L).entrySet()) {
            assignHandoff.setAssigneeUserId(pair.getValue());
            service.assignTask(2L,pair.getKey(),"1",assignHandoff);
        }
        var handoffCmd = new TaskCompleteReqDTO();
        handoffCmd.setCompletionDesc("verified");
        service.completeTask(2L,taskIdFor.apply("HANDOVER_BATCH"),"1",handoffCmd);
        login("4");
        assertTrue(service.getTaskDetail(2L,imported,"4").getTaskDesc().contains("下一步负责人"));
        assertThrows(ClientException.class, () -> service.completeTask(2L,imported,"4",handoffCmd));
        assertNotNull(registrations.resultIssue(2));
        var authors = List.of("demo@example.org");
        var results = List.of(new PaperLedger.Paper("P1","Example","ACCEPTED",authors),
                new PaperLedger.Paper("P2","Example","ACCEPTED",authors),
                new PaperLedger.Paper("P3","Example","WITHDRAWN",authors));
        login("3");
        assertThrows(ClientException.class, () -> papers.importRows(2L,"3",results,true));
        login("4");
        papers.importRows(2L,"4",results,false);
        assertTrue(registrations.gaps(2).isEmpty());
        papers.importRows(2L,"4",List.of(results.get(2)),true);
        assertTrue(registrations.coverage(2).zeroAccepted());
        var pendingPaper = new PaperLedger.Paper("P1","Example","PENDING",authors);
        papers.importRows(2L,"4",List.of(pendingPaper),true);
        assertThrows(ClientException.class, () -> service.completeTask(2L,imported,"4",handoffCmd));
        assertEquals("补录决议",papers.importRows(2L,"4",results,false).get(0).status());
        assertNotNull(registrations.resultIssue(2));
        var mismatchPaper = new PaperLedger.Paper("P1","Different","ACCEPTED",authors);
        assertThrows(ClientException.class, () -> papers.importRows(2L,"4",List.of(mismatchPaper),true));
        papers.importRows(2L,"4",results,true);
        papers.importRows(2L,"4",results,true);
        var batches = new ResultBatches(db,members,records);
        var progress = new PaperProgress(db,members,papers);
        var history = progress.view(2L,"4").batches();
        assertEquals(3,history.size());
        assertEquals(2,history.get(0).accepted());
        assertEquals(1,history.get(1).pending());
        var sign = new ResultBatches.Sign(3,"receipt-03","verified");
        assertThrows(ClientException.class, () -> batches.sign(2L,"4",sign));
        service.completeTask(2L,imported,"4",handoffCmd);
        login("2");
        assertTrue(service.getTaskDetail(2L,ack,"2").getTaskDesc().contains("Demo Registrar"));
        assertThrows(ClientException.class, () -> service.completeTask(2L,ack,"2",handoffCmd));
        var receipt = new com.jxl.ai.intelliconf.core.data.Operations.Entry("RESULT","R1","Results",
                "CONFIRMED","","",null,null,"CNY",java.math.BigDecimal.ZERO,"verified",0);
        records.save(2L,"2",receipt);
        assertThrows(ClientException.class, () -> records.save(2L,"2",receipt));
        assertThrows(ClientException.class, () -> service.completeTask(2L,ack,"2",handoffCmd));
        assertThrows(ClientException.class, () -> batches.sign(2L,"2",new ResultBatches.Sign(2,"old","old")));
        batches.sign(2L,"2",sign);
        assertThrows(ClientException.class, () -> batches.sign(2L,"2",sign));
        var editReceipt = new com.jxl.ai.intelliconf.core.data.Operations.Entry("RESULT","receipt-03","edited",
                "CANCELLED","","",null,null,"CNY",java.math.BigDecimal.ZERO,"removed",1);
        assertThrows(ClientException.class, () -> records.save(2L,"2",editReceipt));
        login("51");
        assertFalse(service.getTaskSystemCheck(2L,tracking,"51").getCanComplete());
        assertTrue(service.getTaskSystemCheck(2L,tracking,"51").getMissingPaperNumbers().isEmpty());
        login("2");
        service.completeTask(2L,ack,"2",handoffCmd);
        assertThrows(ClientException.class, () -> service.completeTask(2L,ack,"2",handoffCmd));
        login("51");
        assertEquals(List.of("P1","P2"),service.getTaskSystemCheck(2L,tracking,"51").getMissingPaperNumbers());
        assertThrows(ClientException.class, () -> service.getTaskSystemCheck(1L,tracking,"51"));
        assertThrows(ClientException.class, () -> registrations.ledger(2,"51"));
        db.update("UPDATE conf_member_role SET member_status='INACTIVE' WHERE conference_id=2 AND user_id=51");
        assertThrows(ClientException.class, () -> service.getTaskSystemCheck(2L,tracking,"51"));
        db.update("""
                INSERT INTO conf_member_role(conference_id,user_id,role_code,role_name,committee_type,committee_name)
                SELECT 2,51,role_code,role_name,committee_type,committee_name FROM conf_committee_role_def
                WHERE role_code='LOCAL_CHAIR'
                """);
        assertTrue(members.isConferenceMember(2L,"51"));
        assertThrows(ClientException.class, () -> service.getTaskDetail(2L,tracking,"51"));
        assertThrows(ClientException.class, () -> service.listTaskAssigneeCandidates(2L,tracking,"51"));
        assertThrows(ClientException.class, () -> reviews.board(2L,tracking,"51"));
        assertThrows(ClientException.class, () -> new Collaboration(db,members).board(2L,tracking,"51"));
        assertTrue(service.listGeneratedTasksForConference(2L,"51").stream().noneMatch(t -> tracking.equals(t.getTaskId())));
        login("1");
        assertTrue(planner.preview(2,"1",hybrid).impact().reassign().contains("跟踪作者注册状态"));
        assertTrue(planner.preview(2,"1",hybrid).handoffs().stream().anyMatch(h -> h.status().equals("需改派")));
        db.update("UPDATE conf_member_role SET member_status='ACTIVE' WHERE conference_id=2 AND user_id=51");
        assertEquals(results,papers.list(2L,"1"));
        assertTrue(registrations.gaps(1).isEmpty());
        var expectedGaps = List.of(new RegistrationService.Gap("P1","Example",authors),
                new RegistrationService.Gap("P2","Example",authors));
        assertEquals(expectedGaps, registrations.gaps(2));
        assertThrows(ClientException.class, () -> progress.view(2L,"51"));
        var initial = progress.view(2L,"1");
        assertTrue(initial.editable());
        assertFalse(initial.rows().get(0).covered());
        assertTrue(initial.rows().get(0).slots().isEmpty());
        var manuscript = new PaperProgress.Update("P1","FINAL",true,"external-001",0);
        assertThrows(ClientException.class, () -> progress.record(1L,"1",manuscript));
        assertThrows(ClientException.class, () -> progress.record(2L,"4",manuscript));
        assertThrows(ClientException.class, () -> progress.record(2L,"1",new PaperProgress.Update("P3","FINAL",true,"withdrawn",0)));
        db.update("""
                INSERT INTO conf_member_role(conference_id,user_id,role_code,role_name,committee_type,committee_name)
                SELECT 2,52,role_code,role_name,committee_type,committee_name FROM conf_committee_role_def
                WHERE role_code='PUBLICATION_CHAIR'
                """);
        login("52");
        progress.record(2L,"52",manuscript);
        assertThrows(ClientException.class, () -> progress.record(2L,"52",manuscript));
        assertThrows(ClientException.class, () -> progress.record(2L,"52",new PaperProgress.Update("P1","RIGHTS",true," ",0)));
        assertEquals("external-001",progress.view(2L,"52").rows().get(0).marks().get("FINAL").evidence());
        progress.record(2L,"52",new PaperProgress.Update("P1","FINAL",false,"wrong version",1));
        assertFalse(progress.view(2L,"52").rows().get(0).marks().get("FINAL").confirmed());
        progress.record(2L,"52",new PaperProgress.Update("P1","FINAL",true,"corrected",2));
        progress.record(2L,"52",new PaperProgress.Update("P1","RIGHTS",true,"signed",0));
        progress.record(2L,"52",new PaperProgress.Update("P1","DELIVERY",true,"receipt-001",0));
        assertEquals(5,db.queryForObject("SELECT COUNT(*) FROM conf_paper_milestone WHERE conference_id=2 AND paper_no='P1'",Integer.class));
        assertThrows(ClientException.class, () -> progress.view(1L,"52"));
        db.update("UPDATE conf_member_role SET member_status='INACTIVE' WHERE conference_id=2 AND user_id=52");
        assertThrows(ClientException.class, () -> progress.view(2L,"52"));
        login("1");
        assertEquals(1, registrations.reminders(2).size());
        var exceptions = new PaperExceptions(db,members);
        var finals = taskIdFor.apply("COLLECT_CAMERA_READY_PAPERS");
        assertTrue(deliveryReview.issue(2,"PUBLISH_PROCEEDINGS").contains("交付"));
        assertThrows(ClientException.class, () -> deliveryReview.list(1L,"51"));
        assertThrows(ClientException.class, () -> deliveryReview.list(2L,"4"));
        assertNotNull(deliveryReview.issue(2L,"ISSUE_CERTIFICATES"));
        records.save(2L,"2",new com.jxl.ai.intelliconf.core.data.Operations.Entry("CERTIFICATE","C1","Proof",
                "CONFIRMED","","",null,null,"CNY",java.math.BigDecimal.ZERO,"batch",0));
        assertNull(deliveryReview.issue(2L,"ISSUE_CERTIFICATES"));
        records.save(2L,"1",new com.jxl.ai.intelliconf.core.data.Operations.Entry("PUBLICATION","P1","Proceedings",
                "CONFIRMED","","",null,null,"CNY",java.math.BigDecimal.ZERO,"batch",0));
        assertTrue(deliveryReview.issue(2,"PUBLISH_PROCEEDINGS").contains("P2"));
        var rights = taskIdFor.apply("COLLECT_COPYRIGHT_FORMS");
        assertEquals(List.of("P2"),service.getTaskSystemCheck(2L,finals,"1").getMissingPaperNumbers());
        assertFalse(service.getTaskSystemCheck(2L,rights,"1").getCanComplete());
        assertThrows(ClientException.class, () -> service.completeTask(2L,finals,"1",handoffCmd));
        var finalRequest = new PaperExceptions.Command("P2","FINAL",3,"REQUEST",null,"external proceedings");
        assertThrows(ClientException.class, () -> exceptions.change(2L,"52",finalRequest));
        assertThrows(ClientException.class, () -> exceptions.change(1L,"1",finalRequest));
        exceptions.change(2L,"1",finalRequest);
        assertThrows(ClientException.class, () -> exceptions.change(2L,"1",finalRequest));
        var requestId = progress.view(2L,"1").rows().get(1).exceptions().get(0).id();
        var approveFinal = new PaperExceptions.Command("P2","FINAL",3,"APPROVE",requestId,"approved");
        assertThrows(ClientException.class, () -> exceptions.change(2L,"1",approveFinal));
        login("4");
        assertThrows(ClientException.class, () -> exceptions.change(2L,"4",approveFinal));
        login("3");
        exceptions.change(2L,"3",approveFinal);
        assertThrows(ClientException.class, () -> exceptions.change(2L,"3",approveFinal));
        login("1");
        assertTrue(service.getTaskSystemCheck(2L,finals,"1").getCanComplete());
        assertFalse(service.getTaskSystemCheck(2L,rights,"1").getCanComplete());
        var rightsRequest = new PaperExceptions.Command("P2","RIGHTS",3,"REQUEST",null,"pending license");
        exceptions.change(2L,"1",rightsRequest);
        var rightsId = progress.view(2L,"1").rows().get(1).exceptions().get(0).id();
        login("3");
        exceptions.change(2L,"3",new PaperExceptions.Command("P2","RIGHTS",3,"REJECT",rightsId,"need record"));
        login("1");
        assertFalse(service.getTaskSystemCheck(2L,rights,"1").getCanComplete());
        exceptions.change(2L,"1",rightsRequest);
        var newId = progress.view(2L,"1").rows().get(1).exceptions().get(0).id();
        login("3");
        assertThrows(ClientException.class, () -> exceptions.change(2L,"3",
                new PaperExceptions.Command("P2","RIGHTS",3,"APPROVE",rightsId,"stale")));
        exceptions.change(2L,"3",new PaperExceptions.Command("P2","RIGHTS",3,"APPROVE",newId,"confirmed"));
        exceptions.change(2L,"3",new PaperExceptions.Command("P2","RIGHTS",3,"REVOKE",newId,"request changed"));
        login("1");
        assertFalse(service.getTaskSystemCheck(2L,rights,"1").getCanComplete());
        progress.record(2L,"1",new PaperProgress.Update("P2","FINAL",true,"actual",0));
        progress.record(2L,"1",new PaperProgress.Update("P2","FINAL",false,"retracted",1));
        assertFalse(service.getTaskSystemCheck(2L,finals,"1").getCanComplete());
        login("51");
        exceptions.change(2L,"51",new PaperExceptions.Command("P1","REGISTRATION",3,"REQUEST",null,"invited"));
        assertEquals(List.of("P1"),service.getTaskSystemCheck(2L,tracking,"51").getPendingExceptionNumbers());
        login("1");
        var regRequest = progress.view(2L,"1").rows().get(0).exceptions().get(0);
        exceptions.change(2L,"1",new PaperExceptions.Command("P1","REGISTRATION",3,"APPROVE",regRequest.id(),"confirmed"));
        assertEquals(List.of(expectedGaps.get(1)),registrations.gaps(2));
        assertFalse(progress.view(2L,"1").rows().get(0).covered());
        var paid = new com.jxl.ai.intelliconf.core.data.RegistrationService.Registration("demo@example.org","Demo",
                "PAID","USD",java.math.BigDecimal.TEN,"receipt",List.of("P1","P2"),0,null);
        assertThrows(ClientException.class, () -> registrations.save(1,"1",paid));
        login("3");
        assertThrows(ClientException.class, () -> registrations.save(2,"3",paid));
        login("1");
        registrations.save(2,"1",paid);
        login("51");
        assertThrows(ClientException.class, () -> registrations.save(2,"51",paid));
        assertTrue(service.getTaskSystemCheck(2L,tracking,"51").getCanComplete());
        assertEquals("COMPLETED",service.completeTask(2L,tracking,"51",handoffCmd).getTaskStatus());
        login("1");
        assertThrows(ClientException.class, () -> registrations.save(2,"1",paid));
        assertTrue(registrations.reminders(2).isEmpty());
        assertNull(registrations.coverage(2).issue());
        // Current import contract rejects a changed decision, even after registration.
        var withdrawal = List.of(new PaperLedger.Paper("P1","Example","WITHDRAWN",authors));
        assertThrows(ClientException.class, () -> papers.importRows(2L,"1",withdrawal,true));
        assertEquals(results,papers.list(2L,"1"));
        assertTrue(registrations.gaps(2).isEmpty());
        var program = new ProgramService(db,members,readiness);
        var sessionStart = java.time.LocalDateTime.parse("2027-06-01T10:00");
        var presenter = new ProgramService.Presenter("P1",paid.email(),"confirmation",0);
        assertEquals(2,program.get(2L,"1").checks().papers().size());
        assertTrue(program.get(2L,"3").checks().papers().get(0).authors().isEmpty());
        assertNotNull(readiness.issue(2L,"CONFIRM_PRESENTER_LIST"));
        login("3");
        assertThrows(ClientException.class, () -> program.confirm(2L,"3",presenter));
        login("4");
        assertThrows(ClientException.class, () -> program.confirm(1L,"4",presenter));
        program.confirm(2L,"4",presenter);
        assertThrows(ClientException.class, () -> program.confirm(2L,"4",presenter));
        assertThrows(ClientException.class, () -> program.confirm(2L,"4",new ProgramService.Presenter("P3",paid.email(),"withdrawn",0)));
        program.confirm(2L,"4",new ProgramService.Presenter("P2",paid.email(),"confirmation",0));
        assertNull(readiness.issue(2L,"CONFIRM_PRESENTER_LIST"));
        var slotOne=new ProgramService.Slot("S5","Paper one","A",paid.email(),"chair@example.org","P1",
                sessionStart.plusMinutes(15),sessionStart.plusMinutes(30),List.of(),"PLANNED","","",0);
        program.save(2L,"4",slotOne);
        assertTrue(readiness.issue(2L,"PUBLISH_FINAL_PROGRAM").contains("未排期"));
        var slotTwo=new ProgramService.Slot("S6","Paper two","A",paid.email(),"chair@example.org","P2",
                sessionStart,sessionStart.plusMinutes(15),List.of(),"PLANNED","","",0);
        program.save(2L,"4",slotTwo);
        assertTrue(readiness.issue(2L,"PUBLISH_FINAL_PROGRAM").contains("会场"));
        login("1");
        var shiftedDates = new java.util.HashMap<>(dates);
        shiftedDates.put("start","2027-06-02T09:00");
        var shifted = new PlanService.Profile(2,new OrganizerPlan.Settings("HYBRID","Asia/Shanghai","English",
                hybrid.settings().features(),shiftedDates));
        var conflicts=planner.preview(2,"1",shifted).impact();
        assertEquals(List.of("S5","S6"),conflicts.slots());
        assertTrue(conflicts.blocked());
        assertThrows(ClientException.class, () -> planner.apply(2,"1",shifted));
        assertEquals(2,planner.get(2,"1").revision());
        assertThrows(ClientException.class, () -> planner.preview(2,"3",shifted));
        records.save(2L,"1",new com.jxl.ai.intelliconf.core.data.Operations.Entry("VENUE","V2","Room A",
                "CONFIRMED","","A",null,null,"CNY",java.math.BigDecimal.ZERO,"verified",0));
        assertNull(readiness.issue(2L,"PUBLISH_FINAL_PROGRAM"));
        assertThrows(ClientException.class, () -> program.save(2L,"1",new ProgramService.Slot("S7","Duplicate","B",
                paid.email(),"chair@example.org","P2",sessionStart.plusHours(1),sessionStart.plusHours(2),List.of(),"PLANNED","","",0)));
        program.confirm(2L,"1",new ProgramService.Presenter("P2","alternate@example.org","replacement",1));
        assertTrue(readiness.issue(2L,"PUBLISH_FINAL_PROGRAM").contains("不一致"));
        program.confirm(2L,"1",new ProgramService.Presenter("P2",paid.email(),"restored",2));
        var withdrawnSlot = new ProgramService.Slot("S3","Talk","A",paid.email(),
                "chair@example.org","P3",sessionStart,sessionStart.plusMinutes(15),List.of(),"PLANNED","","",0);
        var rejected = assertThrows(ClientException.class, () -> program.save(2L,"1",withdrawnSlot));
        assertTrue(rejected.getMessage().contains("已录用论文编号"));
        registrations.checkIn(2,"1",paid.email());
        assertEquals(authors,program.get(2L,"1").attendance());
        var registered = progress.view(2L,"1").rows();
        assertTrue(registered.get(0).covered());
        assertTrue(registered.get(1).registrations().get(0).checkedIn());
        assertEquals(java.util.Set.of("FINAL"),registered.get(1).marks().keySet());
        assertFalse(registered.get(1).marks().get("FINAL").confirmed());
        assertEquals("已补齐",registered.get(0).exceptions().get(0).closeNote());
        login("4");
        var restricted = progress.view(2L,"4");
        assertFalse(restricted.editable());
        assertTrue(restricted.rows().get(0).registrations().isEmpty());
        assertNull(restricted.rows().get(0).marks().get("FINAL").evidence());
        login("1");
        assertThrows(ClientException.class, () -> registrations.checkIn(2,"1",paid.email()));
        registrations.save(2,"1",new com.jxl.ai.intelliconf.core.data.RegistrationService.Registration(
                paid.email(),"Demo","REFUNDED","USD",paid.amount(),"refund",paid.papers(),2,null));
        assertEquals(expectedGaps,registrations.gaps(2));
        assertTrue(readiness.issue(2L,"PUBLISH_FINAL_PROGRAM").contains("注册"));
        for (var slot : List.of(slotOne,slotTwo)) {
            program.save(2L,"1",new ProgramService.Slot(slot.number(),slot.title(),slot.room(),slot.speaker(),
                    slot.chair(),slot.paper(),slot.start(),slot.end(),List.of(),"CANCELLED","","reschedule",1));
        }
        for (var code : List.of("PUBLISH_PROCEEDINGS","CLOSE_CONFERENCE_PROJECT")) {
            var downstream = ConfTaskDO.builder().conferenceId(2L).taskCode(code).build();
            assertTrue(assertThrows(ClientException.class, () -> taskGate.check(downstream,new java.util.Date()))
                    .getMessage().contains("有效注册"));
        }
        var newRequest = new PaperExceptions.Command("P1","REGISTRATION",3,"REQUEST",null,"new reason");
        exceptions.change(2L,"1",newRequest);
        var pendingId=progress.view(2L,"1").rows().get(0).exceptions().get(0).id();
        login("3");
        exceptions.change(2L,"3",new PaperExceptions.Command("P1","REGISTRATION",3,"APPROVE",pendingId,"verified"));
        login("1");
        assertTrue(program.get(2L,"1").attendance().isEmpty());
        assertFalse(progress.view(2L,"1").rows().get(0).covered());
        registrations.save(2,"1",new com.jxl.ai.intelliconf.core.data.RegistrationService.Registration(
                "guest@example.org","Guest","WAIVED","USD",java.math.BigDecimal.ZERO,"approved",List.of(),0,null));
        assertEquals(2,registrations.ledger(2,"1").rows().size());
        var cancel = new ResultBatches.Withdraw(3,"P2","author request");
        var beforeSchedule = batches.impact(2L,"1","P2");
        var planned = new ProgramService.Slot("S4","Second","A",paid.email(),"chair@example.org",
                "P2",sessionStart,sessionStart.plusMinutes(15),List.of(),"PLANNED","","",0);
        program.save(2L,"1",planned);
        assertThrows(ClientException.class, () -> batches.withdraw(2L,"1",
                new ResultBatches.Withdraw(3,"P2","author request",beforeSchedule)));
        assertEquals(List.of("S4"),batches.impact(2L,"1","P2").slots());
        login("3");
        assertThrows(ClientException.class, () -> batches.withdraw(2L,"3",cancel));
        login("4");
        assertThrows(ClientException.class, () -> batches.withdraw(1L,"4",cancel));
        batches.withdraw(2L,"4",cancel);
        assertThrows(ClientException.class, () -> batches.withdraw(2L,"4",cancel));
        var afterWithdrawal=progress.view(2L,"4");
        assertEquals(4,afterWithdrawal.batches().size());
        assertNotNull(afterWithdrawal.rows().get(0).exceptions().get(0).closeNote());
        assertNull(afterWithdrawal.rows().get(0).exceptions().get(0).basis());
        assertEquals(List.of(expectedGaps.get(0)),registrations.gaps(2));
        assertThrows(ClientException.class, () -> registrations.reminders(2));
        login("51");
        assertTrue(service.getTaskSystemCheck(2L,tracking,"51").getMissingPaperNumbers().isEmpty());
        login("2");
        batches.sign(2L,"2",new ResultBatches.Sign(4,"receipt-04","withdrawal checked"));
        login("1");
        assertThrows(ClientException.class, () -> exceptions.change(2L,"1",finalRequest));
        assertTrue(service.getTaskSystemCheck(2L,rights,"1").getCanComplete());
        assertEquals("COMPLETED",service.completeTask(2L,rights,"1",handoffCmd).getTaskStatus());
        assertEquals(1,registrations.reminders(2).size());
        assertEquals("CANCELLED",program.get(2L,"1").slots().get(0).outcome());
        assertTrue(program.get(2L,"1").withdrawnSlots().containsAll(List.of("S4","S6")));
        assertEquals(2,program.get(2L,"1").changes().stream().filter(c -> c.number().equals("S4")).findFirst().orElseThrow().recipients().size());
        assertEquals(List.of("P1"),registrations.ledger(2,"1").rows().stream()
                .filter(r -> r.email().equals(paid.email())).findFirst().orElseThrow().papers());
        assertEquals(mixed.items().size(),db.queryForObject("SELECT COUNT(*) FROM conf_task WHERE conference_id=2 AND task_status<>'CANCELLED'",Integer.class));
        var stalePlan = new PlanService.Profile(2,online,conflicts);
        assertThrows(ClientException.class, () -> planner.apply(2,"1",stalePlan));
        var recovery = planner.preview(2,"1",new PlanService.Profile(2,online)).impact();
        assertFalse(recovery.blocked());
        planner.apply(2,"1",new PlanService.Profile(2,online,recovery));
        assertThrows(ClientException.class, () -> planner.apply(2,"1",new PlanService.Profile(2,online,recovery)));
        // Switching back keeps the three completed review steps as history.
        assertEquals(List.of("ACK_RESULTS","HANDOVER_BATCH","IMPORT_EXTERNAL_RESULTS"),db.queryForList("""
                SELECT task_code FROM conf_task WHERE conference_id=2 AND stage_code='REVIEW'
                AND task_status='COMPLETED' ORDER BY task_code
                """,String.class));
        assertEquals(web.items().size(),db.queryForObject("""
                SELECT COUNT(*) FROM conf_task WHERE conference_id=2 AND task_status NOT IN ('CANCELLED','COMPLETED')
                """,Integer.class));
        db.update("UPDATE conferences SET conference_start_date='2024-01-01',conference_end_date='2024-01-03' WHERE id=2");
        var ten = java.time.LocalDateTime.parse("2024-01-02T10:00");
        var a = new com.jxl.ai.intelliconf.core.data.ProgramService.Slot("S1","Talk","A","a@example.org",
                "chair@example.org","P1",ten,ten.plusHours(1),List.of("guest@example.org"),"PLANNED","","",0);
        login("3");
        assertThrows(ClientException.class, () -> program.save(2L,"3",a));
        login("1");
        assertThrows(ClientException.class, () -> program.save(1L,"1",a));
        login("4");
        program.save(2L,"4",a);
        login("3");
        var readOnly = program.get(2L,"3");
        assertTrue(readOnly.slots().get(0).audience().isEmpty());
        assertTrue(readOnly.attendance().isEmpty());
        assertTrue(readOnly.changes().isEmpty());
        login("1");
        assertEquals(1,tasks.incompleteProgram(2L,true));
        for (String room : List.of("A","B")) {
            var clash = new com.jxl.ai.intelliconf.core.data.ProgramService.Slot("S2","Other",room,"b@example.org",
                    room.equals("A") ? "unrelated@example.org" : "a@example.org","",ten,ten.plusMinutes(15),List.of(),"PLANNED","","",0);
            assertThrows(ClientException.class, () -> program.save(2L,"1",clash));
        }
        var moved = new com.jxl.ai.intelliconf.core.data.ProgramService.Slot("S1","Talk","B","a@example.org",
                "chair@example.org","P1",ten,ten.plusHours(1),List.of("guest@example.org"),"SUBSTITUTE","other@example.org","confirmed",1);
        program.save(2L,"1",moved);
        assertThrows(ClientException.class, () -> program.save(2L,"1",moved));
        var agenda=program.get(2L,"1");
        assertEquals("other@example.org",agenda.slots().stream().filter(s -> s.number().equals("S1")).findFirst().orElseThrow().presenter());
        var afterSwitch = progress.view(2L,"1");
        assertFalse(afterSwitch.editable());
        assertEquals("other@example.org",afterSwitch.rows().get(0).slots().get(0).presenter());
        assertEquals(3,afterSwitch.rows().get(0).marks().get("FINAL").revision());
        assertTrue(afterSwitch.rows().get(1).slots().isEmpty());
        assertEquals(4,agenda.changes().stream().filter(c -> c.number().equals("S1")).findFirst().orElseThrow().recipients().size());
        assertEquals(0,tasks.incompleteProgram(2L,true));
        service.waiveTask(2L,optional,"1","not required");
        assertEquals("CANCELLED",tasks.selectById(optional).getTaskStatus());

        // Rehearse the online profile with no submissions, registration fees, venue, publication or sponsor.
        var past = new OrganizerPlan.Settings("ONLINE","Asia/Shanghai","English",java.util.Set.of(),
                java.util.Map.of("launch","2023-11-01T10:00","registration","2023-12-31T10:00",
                        "start","2024-01-01T09:00","end","2024-01-03T16:00","close","2024-04-01T10:00"));
        planner.apply(2,"1",new PlanService.Profile(3,past));
        assertTrue(deliveryReview.issue(2,"SETTLE_CONFERENCE_FINANCES").contains("财务"));
        for (var kind:List.of("GUEST","DELIVERY","FINANCE_CLOSE")) {
            records.save(2L,"1",new com.jxl.ai.intelliconf.core.data.Operations.Entry(kind,"test","Receipt",
                    "CONFIRMED","","",null,null,"USD",java.math.BigDecimal.ZERO,"verified",0));
        }
        assertNull(deliveryReview.issue(2,"SETTLE_CONFERENCE_FINANCES"));
        assertFalse(deliveryReview.list(2L,"1").stream().anyMatch(r -> r.kind().equals("CERTIFICATE")));
        assertThrows(ClientException.class, () -> records.save(2L,"1",new com.jxl.ai.intelliconf.core.data.Operations.Entry(
                "FIELD_REVIEW","FIELD-9999999","unknown","CONFIRMED","","",null,null,"CNY",java.math.BigDecimal.ZERO,"invalid",0)));
        assertThrows(ClientException.class, () -> records.save(2L,"2",new com.jxl.ai.intelliconf.core.data.Operations.Entry(
                "FINANCE_CLOSE","test","Receipt","CANCELLED","","",null,null,"CNY",java.math.BigDecimal.ZERO,"wrong role",1)));
        var openTasks=db.queryForList("""
                SELECT t.id FROM conf_task t JOIN conf_stage s ON s.id=t.stage_id
                WHERE t.conference_id=2 AND t.task_status NOT IN ('COMPLETED','CANCELLED')
                ORDER BY (t.task_code='CLOSE_CONFERENCE_PROJECT'),s.stage_order,t.sort_order,t.id
                """,Long.class);
        assertTrue(openTasks.size()>10);
        for (Long taskId:openTasks) {
            var task=tasks.selectById(taskId);
            assertFalse(TaskGate.sendsMail(task));
            assertFalse(List.of("REVIEW","CALL_FOR_PAPERS").contains(task.getStageCode()));
            var cmd=new TaskCompleteReqDTO();
            cmd.setCompletionDesc("checked");
            if ("FILE_UPLOAD".equals(task.getCompletionType()) || EvidenceCheck.supports(task.getTaskCode())) {
                db.update("""
                        INSERT INTO conf_task_attachment(conference_id,task_id,file_name,file_url,file_size,uploaded_by)
                        VALUES(2,?,'demo','fixture',10,2)
                        """,taskId);
                cmd.setEvidenceId(db.queryForObject("SELECT id FROM conf_task_attachment WHERE task_id=?",Long.class,taskId));
            }
            var result=service.completeTask(2L,taskId,"1",cmd);
            if ("PENDING_REVIEW".equals(result.getTaskStatus())) {
                login("3");
                service.reviewGeneratedTask(2L,taskId,"3",true,"verified",1);
                login("1");
            }
        }
        assertEquals("ARCHIVED",conference.selectById(2L).getCurrentState());
        assertThrows(ClientException.class, () -> records.save(2L,"1",new com.jxl.ai.intelliconf.core.data.Operations.Entry(
                "FINANCE_CLOSE","test","Receipt","CANCELLED","","",null,null,"CNY",java.math.BigDecimal.ZERO,"late",1)));
        assertThrows(ClientException.class, () -> program.confirm(2L,"1",presenter));
        assertFalse(progress.view(2L,"1").editable());
        assertThrows(ClientException.class, () -> progress.record(2L,"1",new PaperProgress.Update("P1","FINAL",false,"closed",3)));
        verifyShifts(members);
        assertEquals(5,db.queryForObject("SELECT COUNT(*) FROM conf_stage WHERE conference_id=2 AND stage_status='COMPLETED'",Integer.class));
        assertThrows(ClientException.class, () -> planner.apply(2,"1",new PlanService.Profile(4,past)));
        assertEquals(82,db.queryForObject("SELECT COUNT(*) FROM conf_task WHERE conference_id=1 AND task_status='COMPLETED'",Integer.class));
    }
}
