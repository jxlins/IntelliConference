package com.jxl.ai.intelliconf.core.workflow;

import com.jxl.ai.intelliconf.common.biz.user.UserContext;
import com.jxl.ai.intelliconf.common.biz.user.UserInfoDTO;
import com.jxl.ai.intelliconf.common.convention.exception.ClientException;
import com.jxl.ai.intelliconf.core.data.*;
import com.jxl.ai.intelliconf.dao.entity.*;
import com.jxl.ai.intelliconf.dao.mapper.*;
import com.jxl.ai.intelliconf.dto.req.*;
import com.jxl.ai.intelliconf.service.*;
import com.jxl.ai.intelliconf.service.impl.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.ibatis.session.SqlSession;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.util.ReflectionTestUtils;

import java.nio.file.*;
import java.time.*;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Service integration using real rows, synthetic identities and no outbound mail. */
final class TeamRehearsal {
    private final JdbcTemplate db;
    private final SqlSession session;
    private final ConferenceMemberRoleServiceImpl members;
    private final ConfTaskMapper tasks;
    private final ConferenceTaskServiceImpl workflow;
    private final CommitteeInvitationServiceImpl invitations;
    private final ConferenceTaskAttachmentServiceImpl attachments;
    private final ReviewFlow reviews;
    private final PlanService plan;
    private final TaskInbox inbox;
    private final Operations records;
    private final ZoneId zone=ZoneId.of("Asia/Shanghai");
    private final LocalDateTime now=LocalDateTime.now(zone).withSecond(0).withNano(0);
    private boolean delegated;
    private boolean afterMeeting;
    private long committee;
    private final Map<String,Long> staff=Map.of("SECRETARY",2L,"GENERAL_CHAIR",3L,"PROGRAM_CHAIR",4L,
            "LOCAL_CHAIR",5L,"PUBLICITY_CHAIR",6L,"PUBLICATION_CHAIR",7L,"REGISTRATION_CHAIR",8L,"FINANCE_OFFICER",9L);

    private <T> T mapper(Class<T> type) { return session.getMapper(type); }

    TeamRehearsal(JdbcTemplate db, SqlSession session, Path uploads) {
        this.db=db;
        this.session=session;
        var conference=mapper(ConferenceMapper.class);
        var roles=mapper(ConfMemberRoleMapper.class);
        var defs=mapper(ConfCommitteeRoleDefMapper.class);
        tasks=mapper(ConfTaskMapper.class);
        members=new ConferenceMemberRoleServiceImpl(conference,roles);
        var permissions=new ConferencePermissionServiceImpl(conference);
        reviews=new ReviewFlow(db,members,tasks);
        var readiness=new ProgramReadiness(db);
        var gate=new TaskGate(new RegistrationService(db,members),tasks,mapper(ConferenceMailAccountMapper.class),readiness,
                new DeliveryReview(db,members)) {
            @Override public void check(ConfTaskDO row,Date instant) {
                // Only advance the scheduling check, never skip evidence, dependency or permission checks.
                super.check(row,afterMeeting ? Date.from(now.plusDays(60).atZone(zone).toInstant()) : instant);
            }
        };
        workflow=new ConferenceTaskServiceImpl(gate,mapper(ConfTaskMailPlanMapper.class),null,tasks,
                mapper(ConfTaskDefMapper.class),mapper(ConfStageMapper.class),mapper(ConfStageDefMapper.class),
                conference,null,null,mapper(ConfTaskAttachmentMapper.class),mapper(ConfTaskLogMapper.class),null,
                defs,roles,null,members,permissions,mock(StringRedisTemplate.class,RETURNS_DEEP_STUBS),reviews);
        invitations=new CommitteeInvitationServiceImpl(conference,tasks,defs,mapper(ConfMemberInvitationMapper.class),
                roles,mapper(UserMapper.class),members,mock(EmailService.class));
        attachments=new ConferenceTaskAttachmentServiceImpl(members,conference,tasks,mapper(ConfTaskAttachmentMapper.class),
                mapper(ConfTaskLogMapper.class),permissions,List.of());
        ReflectionTestUtils.setField(attachments,"attachmentRoot",uploads);
        plan=new PlanService(db,members,workflow,new ObjectMapper());
        inbox=new TaskInbox(db,members,tasks,conference);
        records=new Operations(db,members);
    }

    private String as(long id) {
        if (delegated) assertNotEquals(1L,id,"Creator returned after delegation");
        UserContext.removeUser();
        var user=mapper(UserMapper.class).selectById(id);
        UserContext.setUser(UserInfoDTO.builder().userId(Long.toString(user.getId())).username(user.getUsername()).build());
        return UserContext.getUserId();
    }

    private long invite(String role,long sender) {
        long uid=staff.get(role);
        var req=new CommitteeInvitationSaveReqDTO();
        req.setInviteeEmail("team"+uid+"@example.org");
        req.setSourceTaskId(committee);
        req.setRoleDefId(db.queryForObject("SELECT id FROM conf_committee_role_def WHERE role_code=?",Long.class,role));
        long id=invitations.saveInvitation(1L,req,as(sender)).getInvitationId();
        invitations.sendInvitation(1L,id,as(sender));
        String token=db.queryForObject("SELECT invitation_token FROM conf_member_invitation WHERE id=?",String.class,id);
        assertThrows(ClientException.class,()->invitations.acceptInvitation(token,as(12)));
        invitations.acceptInvitation(token,as(uid));
        return id;
    }

    private void record(String kind,long account) {
        records.save(1L,as(account),new Operations.Entry(kind,kind,"Demo "+kind,"CONFIRMED","","VENUE".equals(kind)?"B":"",null,null,
                "CNY",java.math.BigDecimal.ZERO,"sample receipt",0));
    }

    private long task(String code) {
        return db.queryForObject("SELECT id FROM conf_task WHERE conference_id=1 AND task_code=?",Long.class,code);
    }

    void run() throws Exception {
        for (int i=1;i<=12;i++) db.update("""
                INSERT INTO sys_user(id,username,password,email,del_flag) VALUES(?,?,'fixture',?,0)
                """,i,"team"+i,"team"+i+"@example.org");
        db.update("""
                INSERT INTO conferences(id,title,short_name,create_user,del_flag)
                VALUES(1,'Team rehearsal','TEAM','1',0),(2,'Other meeting','OTHER','12',0)
                """);
        var settings=new OrganizerPlan.Settings("ONSITE",zone.getId(),"English",Set.of("volunteers"),
                Map.of("launch",now.minusDays(100).toString(),"registration",now.minusDays(2).toString(),
                        "start",now.minusHours(2).toString(),"end",now.plusHours(2).toString(),"close",now.plusDays(30).toString()));
        plan.apply(1,as(1),new PlanService.Profile(0,settings));
        committee=task("CONFIRM_CONFERENCE_COMMITTEE");
        long secretary=invite("SECRETARY",1);
        invite("GENERAL_CHAIR",1);
        record("BUDGET",1); // existing owner-only ledger, no payment
        invitations.setDelegation(1L,secretary,true,as(1));
        long cut=db.queryForObject("SELECT COALESCE(MAX(id),0) FROM conf_task_log",Long.class);
        delegated=true;
        for (String role:List.of("PROGRAM_CHAIR","LOCAL_CHAIR","PUBLICITY_CHAIR","PUBLICATION_CHAIR","REGISTRATION_CHAIR","FINANCE_OFFICER")) {
            invite(role,2);
        }
        assertThrows(ClientException.class,()->workflow.listGeneratedTasksForConference(1L,as(12)));
        assertThrows(ClientException.class,()->workflow.listGeneratedTasksForConference(2L,as(2)));
        assertThrows(ClientException.class,()->inbox.list(1L,as(12)));
        plan.apply(1,as(2),new PlanService.Profile(1,settings));
        var ids=db.queryForList("""
                SELECT t.id FROM conf_task t JOIN conf_stage s ON s.id=t.stage_id
                WHERE t.conference_id=1 AND t.task_status<>'CANCELLED'
                ORDER BY (t.task_code='CLOSE_CONFERENCE_PROJECT'),s.stage_order,t.sort_order,t.id
                """,Long.class);
        assertTrue(ids.size()>20);
        for (long id:ids) {
            var row=tasks.selectById(id);
            assertNull(row.getPrincipalUserId(),"unexpected preset owner "+row.getTaskCode());
            Long assignee=staff.get(row.getPrincipalRole());
            assertNotNull(assignee,row.getTaskCode()+" role "+row.getPrincipalRole());
            var command=new TaskAssignReqDTO();
            command.setAssigneeUserId(assignee);
            workflow.assignTask(1L,id,as(2),command);
        }
        assertFalse(inbox.list(1L,as(5)).isEmpty());
        // A fixture dependency models handoff of the confirmed committee to the policy task.
        long policy=task("ACCESS_POLICY");
        db.update("INSERT INTO conf_task_dep(conference_id,from_task_id,to_task_id) VALUES(1,?,?)",committee,policy);
        assertTrue(reviews.board(1L,policy,as(2)).incoming().isEmpty());
        assertTrue(inbox.remind(1,committee,as(2),3));
        assertFalse(inbox.remind(1,committee,as(2),3));
        assertTrue(inbox.list(1,as(3)).stream().anyMatch(m->m.kind().equals("REMIND")));
        assertThrows(ClientException.class,()->attachments.uploadAttachment(1L,policy,
                new MockMultipartFile("file","fixture.txt","text/plain",new byte[]{1}),as(12)));
        assertThrows(ClientException.class,()->attachments.uploadAttachment(1L,committee,
                new MockMultipartFile("file","fixture.txt","text/plain",new byte[]{1}),as(2)));
        record("VENUE",5);
        record("GUEST",2);
        var collaboration=new Collaboration(db,members);
        long rehearsal=task("CONDUCT_SYSTEM_REHEARSAL");
        collaboration.change(1L,rehearsal,as(5),new Collaboration.Command(null,0,"CREATE","Audio",6L,"Test audio",""));
        var item=collaboration.board(1L,null,as(6)).items().get(0);
        collaboration.change(1L,rehearsal,as(6),new Collaboration.Command(item.key(),1,"DONE","",null,"Audio checked",""));
        var agenda=new ProgramService(db,members,new ProgramReadiness(db));
        var start=now.minusMinutes(20);
        for (int i=0;i<2;i++) agenda.save(1,as(4),new ProgramService.Slot("S1","Talk",i==0 ? "A":"B",
                "speaker@example.org","host@example.org","",start,now.plusMinutes(30),List.of(),
                "PLANNED","","",i));
        assertEquals(1,agenda.get(1,as(4)).slots().size());
        var checks=new ProgramReadiness(db);
        assertNotNull(checks.issue(1L,"FINAL_READINESS_CHECK"));
        var roster=new ShiftService(db,members);
        roster.assign(1,as(5),new ShiftService.Assignment("team10","AV","ROOM","B",
                now.minusHours(1),now.plusMinutes(10),"first",null));
        roster.assign(1,as(5),new ShiftService.Assignment("team11","AV","SUPERVISOR","B",
                now.plusMinutes(11),now.plusHours(1),"gap",null));
        assertNotNull(checks.issue(1L,"VOLUNTEER_ROTA"));
        roster.assign(1,as(5),new ShiftService.Assignment("team11","AV","SUPERVISOR","B",
                now.plusMinutes(10),now.plusHours(1),"handover",roster.mine(as(11)).get(0).id()));
        assertNull(checks.issue(1L,"FINAL_READINESS_CHECK"));
        roster.revoke(1,roster.mine(as(11)).get(0).id(),as(5));
        assertNotNull(checks.issue(1L,"FINAL_READINESS_CHECK"));
        roster.revoke(1,roster.mine(as(10)).get(0).id(),as(5));
        for (int i=10;i<=11;i++) roster.assign(1,as(5),new ShiftService.Assignment("team"+i,"AV",
                i==10 ? "ROOM":"SUPERVISOR","B",now.minusHours(1),now.plusHours(1),"Check room",null));
        assertNull(checks.issue(1L,"FINAL_READINESS_CHECK"));
        boolean held=false;
        for (long id:ids) {
            var row=tasks.selectById(id);
            if ("CONFERENCE_DAYS".equals(row.getStageCode()) && !held) {
               runOnsite();
                held=true;
            }
            if ("POST_CONFERENCE".equals(row.getStageCode()) && !afterMeeting) {
                assertTrue(held);
                afterMeeting=true;
                record("DELIVERY",2);
                record("FINANCE_CLOSE",staff.get("FINANCE_OFFICER"));
                long close=task(EvidenceCheck.CLOSE);
                attachments.uploadAttachment(1L,close,new MockMultipartFile("file","early.txt","text/plain",new byte[]{1}),as(2));
                var early=workflow.getTaskSystemCheck(1L,close,as(3));
                assertFalse(early.getCanComplete());
                assertTrue(early.getMessage().contains("核心"),early.getMessage());
            }
            if (id==policy) {
                var incoming=reviews.board(1L,id,as(2)).incoming();
                assertEquals(1,incoming.size());
                assertEquals(2,incoming.get(0).revision());
                assertThrows(ClientException.class,()->reviews.receive(1L,id,as(2),committee,1));
                reviews.receive(1L,id,as(2),committee,2);
                assertTrue(inbox.list(1L,as(3)).stream().anyMatch(m->m.kind().equals("RECEIPT")));
            }
            finish(row);
        }
        assertTrue(held && afterMeeting);
        assertEquals("ARCHIVED",mapper(ConferenceMapper.class).selectById(1L).getCurrentState());
        assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM conf_task_log WHERE conference_id=1 AND id>? AND operator_id=1",Integer.class,cut));
        assertEquals(ids.size(),db.queryForObject("SELECT COUNT(*) FROM conf_task WHERE conference_id=1 AND task_status='COMPLETED' AND completed_by=principal_user_id",Integer.class));
        assertThrows(ClientException.class,()->plan.apply(1,as(2),new PlanService.Profile(2,settings)));
        assertTrue(new ShiftService(db,members).mine(as(10)).isEmpty());
        assertEquals(5,db.queryForObject("SELECT COUNT(*) FROM conf_stage WHERE conference_id=1 AND stage_status='COMPLETED'",Integer.class));
        var approved=db.queryForObject("SELECT COUNT(*) FROM conf_task_review WHERE conference_id=1 AND state='APPROVED'",Integer.class);
        System.out.println("C10 delegated team archived "+ids.size()+" tasks, "+approved+" approvals, 1 resubmission, no creator actions");
    }

    private void runOnsite() {
        var roster=new ShiftService(db,members);
        var field=new FieldService(db,roster);
        long staffShift=roster.mine(as(10)).get(0).id();
        long supervisor=roster.mine(as(11)).get(0).id();
        assertThrows(ClientException.class,()->field.board(1,staffShift,as(12)));
        assertThrows(ClientException.class,()->workflow.listGeneratedTasksForConference(1L,as(10)));
        field.post(1,staffShift,as(10),new FieldService.Entry("team-event-00001","FAULT","audio","noise",null,null));
        var issue=field.board(1,supervisor,as(11)).events().get(0);
        field.act(1,supervisor,as(11),issue.id(),"CLAIM","");
        field.act(1,supervisor,as(11),issue.id(),"RESOLVE","fixed");
        var slot=field.board(1,staffShift,as(10)).slots().get(0);
        field.post(1,staffShift,as(10),new FieldService.Entry("team-event-00002","PRESENTED",slot.number(),"verified",null,slot.revision()));
        field.post(1,staffShift,as(10),new FieldService.Entry("team-event-00003","HANDOFF","AV","done",supervisor,null));
        long transfer=field.board(1,supervisor,as(11)).events().get(0).id();
        field.act(1,supervisor,as(11),transfer,"ACK","received");
    }

    private void finish(ConfTaskDO row) throws Exception {
        long id=row.getId(),lead=row.getPrincipalUserId();
        String code=row.getTaskCode();
        assertFalse(TaskGate.sendsMail(row));
        var cmd=new TaskCompleteReqDTO();
        cmd.setCompletionDesc("Checked "+code);
        if ("FILE_UPLOAD".equals(row.getCompletionType()) || EvidenceCheck.supports(code)) {
            boolean dual=EvidenceCheck.supports(code) && Integer.valueOf(1).equals(row.getNeedReview());
            var file=new MockMultipartFile("file","fixture.txt","text/plain",code.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            if (dual) {
                assertTrue(workflow.getTaskDetail(1L,id,as(2)).getCanProvideEvidence());
                assertThrows(ClientException.class,()->attachments.uploadAttachment(1L,id,file,as(6)));
            }
            var receipt=attachments.uploadAttachment(1L,id,file,as(dual ? 2 : lead));
            cmd.setEvidenceId(receipt.getAttachmentId());
            if (dual) {
                assertThrows(ClientException.class,()->attachments.downloadEvidence(1L,id,cmd.getEvidenceId(),as(2)));
                assertThrows(ClientException.class,()->attachments.deleteAttachment(1L,id,cmd.getEvidenceId(),as(2)));
                assertThrows(ClientException.class,()->workflow.completeTask(1L,id,as(2),cmd));
                assertEquals(code,Files.readString(attachments.downloadEvidence(1L,id,cmd.getEvidenceId(),as(lead))));
            }
        }
        assertTrue(workflow.listGeneratedTasksForConference(1L,as(lead)).stream()
                .anyMatch(r->r.getTaskId()==id && "ASSIGNED".equals(r.getPersonalState())),code);
        long reviewer=lead==3 ? 4 : 3;
        if (TaskGate.needsReview(row)) reviews.designate(1L,id,as(2),reviewer);
        var result=workflow.completeTask(1L,id,as(lead),cmd);
        if ("PENDING_REVIEW".equals(result.getTaskStatus())) {
            assertThrows(ClientException.class,()->workflow.reviewGeneratedTask(1L,id,as(lead),true,"self",1));
            if (id==committee) {
                workflow.reviewGeneratedTask(1L,id,as(reviewer),false,"check the roster",1);
                assertTrue(inbox.list(1,as(lead)).stream().anyMatch(m->m.kind().equals("RETURNED")));
                cmd.setCompletionDesc("Verified final roster");
                workflow.completeTask(1L,id,as(lead),cmd);
                assertThrows(ClientException.class,()->workflow.reviewGeneratedTask(1L,id,as(reviewer),true,"stale",1));
            }
            workflow.reviewGeneratedTask(1L,id,as(reviewer),true,"approved",id==committee ? 2 : 1);
        }
        assertEquals("COMPLETED",tasks.selectById(id).getTaskStatus(),code);
    }
}
