package com.jxl.ai.intelliconf.core.data;

import com.jxl.ai.intelliconf.common.convention.exception.ClientException;
import com.jxl.ai.intelliconf.service.ConferenceMemberRoleService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

import java.util.List;
import com.jxl.ai.intelliconf.tools.ToolExecution;
import com.jxl.ai.intelliconf.tools.ToolRegistry;
import com.jxl.ai.intelliconf.common.biz.user.UserContext;
import com.jxl.ai.intelliconf.common.biz.user.UserInfoDTO;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

@EnabledIfEnvironmentVariable(named="INTELLICONF_TEST_PORT", matches="[0-9]{4,5}")
class PaperLedgerMysqlIT {
    @Test
    void importsIntoEmptyIsolatedSchema() {
        var source = new DriverManagerDataSource("jdbc:mysql://127.0.0.1:" + System.getenv("INTELLICONF_TEST_PORT")
                + "/ledger_test?useSSL=false&allowPublicKeyRetrieval=true", "root", "");
        for (String name : List.of("conferences", "conf_contact_pool", "conf_member", "conf_paper", "conf_paper",
                "conf_paper_milestone","conf_paper_milestone","conf_workflow_profile","conf_program","conf_registration",
                "conf_result_batch","conf_result_batch","conf_operation",
                "conf_paper_exception","conf_paper_exception",
                "conf_tool_run", "conf_tool_run")) {
            new ResourceDatabasePopulator(new ClassPathResource("database/" + name + ".sql")).execute(source);
        }
        var db = new JdbcTemplate(source);
        db.update("INSERT INTO conferences(id,del_flag) VALUES(1,0),(2,0)");
        db.update("INSERT INTO conf_contact_pool(id,owner_org_id,name,email) VALUES(9,42,'Demo','a@example.org')");
        db.update("INSERT INTO conf_member(conf_id,contact_id,role) VALUES(1,9,'AUTHOR'),(2,9,'AUTHOR')");
        var members = mock(ConferenceMemberRoleService.class);
        org.mockito.Mockito.when(members.getRoleCodes(1L,"42")).thenReturn(java.util.Set.of("PROGRAM_CHAIR"));
        org.mockito.Mockito.when(members.getRoleCodes(2L,"42")).thenReturn(java.util.Set.of("ORGANIZER"));
        org.mockito.Mockito.when(members.getRoleCodes(1L,"43")).thenReturn(java.util.Set.of("PUBLICATION_CHAIR"));
        var ledger = new PaperLedger(db, members);
        var first = new PaperLedger.Paper("1","Demo","ACCEPTED",List.of("a@example.org"));
        var other = new PaperLedger.Paper("1","Other","REJECTED",first.authors());
        ledger.importRows(1L,"42",List.of(first),false);
        assertTrue(ledger.list(1L,"42").isEmpty());
        ledger.importRows(1L,"42",List.of(first),true);
        ledger.importRows(1L,"42",List.of(first),true);
        ledger.importRows(2L,"42",List.of(other),true);
        assertThrows(ClientException.class, () -> ledger.importRows(1L,"42",List.of(other),true));
        assertEquals(List.of(first), ledger.list(1L,"42"));
        assertEquals(List.of(first), ledger.list(1L,"43"));
        assertThrows(ClientException.class, () -> ledger.list(2L,"43"));
        assertThrows(ClientException.class, () -> ledger.importRows(1L,"43",List.of(first),false));
        assertThrows(ClientException.class, () -> ledger.importRows(1L,"43",List.of(first),true));
        assertEquals(List.of(other), ledger.list(2L,"42"));

        var progress = new PaperProgress(db,members,ledger);
        var mark = new PaperProgress.Update("1","FINAL",true,"received",0);
        assertEquals("UNKNOWN",progress.view(1L,"43").publication());
        assertThrows(ClientException.class, () -> progress.record(1L,"43",mark));
        db.update("""
                INSERT INTO conf_workflow_profile(conference_id,revision,settings,changed_by)
                VALUES(1,1,'{"features":["papers","publication"]}','42')
                """);
        progress.record(1L,"43",mark);
        assertTrue(progress.view(2L,"42").rows().get(0).marks().isEmpty());
        assertThrows(ClientException.class, () -> progress.record(2L,"43",mark));
        db.update("UPDATE conferences SET current_state='ARCHIVED' WHERE id=1");
        assertFalse(progress.view(1L,"43").editable());
        assertEquals("received",progress.view(1L,"43").rows().get(0).marks().get("FINAL").evidence());
        assertThrows(ClientException.class, () -> progress.record(1L,"43",
                new PaperProgress.Update("1","FINAL",false,"late",1)));
        var results = new ResultBatches(db,members,new Operations(db,members));
        var withdrawal = new ResultBatches.Withdraw(1,"1","author request");
        assertThrows(ClientException.class, () -> results.withdraw(1L,"42",withdrawal));
        assertThrows(ClientException.class, () -> ledger.importRows(2L,"42",List.of(first),true,"old",0));
        // Simulate an existing conference after the additive upgrade.
        db.update("DELETE FROM conf_result_batch WHERE conference_id=2");
        results.sign(2L,"42",new ResultBatches.Sign(0,"old-list","verified baseline"));
        assertTrue(ResultBatches.signed(db,2L));
        assertFalse(ResultBatches.signed(db,1L));
        var extra = new PaperLedger.Paper("2","Talk","ACCEPTED",first.authors());
        ledger.importRows(2L,"42",List.of(extra),true,"external-02",1);
        assertFalse(ResultBatches.signed(db,2L));
        assertEquals("external-02",progress.view(2L,"42").batches().get(0).source());
        assertThrows(ClientException.class, () -> results.sign(2L,"42",new ResultBatches.Sign(2,"old-list","reused")));
        db.update("""
                INSERT INTO conf_program(conference_id,slot_no,title,room,speaker,chair,paper_no,starts_at,ends_at,
                    audience,outcome,presented_by,memo,revision,changed_by)
                VALUES(2,'T','Talk','Hall','a@example.org','b@example.org','2',NOW(),NOW(),'','PRESENTED','a@example.org','ok',1,'42')
                """);
        results.withdraw(2L,"42",new ResultBatches.Withdraw(2,"2","author request"));
        assertEquals("PRESENTED",progress.view(2L,"42").rows().get(1).slots().get(0).outcome());
        assertEquals("ACCEPTED",ledger.list(1L,"42").get(0).decision());

        var registry = mock(ToolRegistry.class);
        org.mockito.Mockito.when(registry.owner(1L)).thenReturn(true);
        var runs = new ToolExecution(registry, db);
        var calls = new AtomicInteger();
        UserContext.setUser(UserInfoDTO.builder().userId("42").username("demo").build());
        try {
            Runnable submit = () -> runs.execute(1L, 7L, "MAIL", "test-example-123456", ToolExecution.digest("demo"),
                    calls::incrementAndGet, count -> new ToolExecution.Outcome("SUCCESS", "test"));
            submit.run();
            assertThrows(ClientException.class, submit::run);
            assertEquals(1, calls.get());
            assertTrue(runs.recent(2L, null).isEmpty());
            assertTrue(runs.recent(1L, 8L).isEmpty());
            assertEquals("SUCCESS", runs.recent(1L, 7L).get(0).state());
            assertThrows(IllegalStateException.class, () -> runs.execute(1L, null, "MAIL", "test-example-123457",
                    ToolExecution.digest("demo"), () -> { throw new IllegalStateException("private"); }, result -> null));
            assertEquals("FAILED", runs.recent(1L, null).get(0).state());
            assertFalse(runs.recent(1L, null).get(0).summary().contains("private"));
        } finally {
            UserContext.removeUser();
        }
    }
}
