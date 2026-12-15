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

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

@EnabledIfEnvironmentVariable(named="INTELLICONF_TEST_PORT", matches="[0-9]{4,5}")
class PaperLedgerMysqlIT {
    @Test
    void importsIntoEmptyIsolatedSchema() {
        var source = new DriverManagerDataSource("jdbc:mysql://127.0.0.1:" + System.getenv("INTELLICONF_TEST_PORT")
                + "/ledger_test?useSSL=false&allowPublicKeyRetrieval=true", "root", "");
        for (String name : List.of("conferences", "conf_contact_pool", "conf_member", "conf_paper", "conf_paper")) {
            new ResourceDatabasePopulator(new ClassPathResource("database/" + name + ".sql")).execute(source);
        }
        var db = new JdbcTemplate(source);
        db.update("INSERT INTO conferences(id,del_flag) VALUES(1,0),(2,0)");
        db.update("INSERT INTO conf_contact_pool(id,owner_org_id,name,email) VALUES(9,42,'Demo','a@example.org')");
        db.update("INSERT INTO conf_member(conf_id,contact_id,role) VALUES(1,9,'AUTHOR'),(2,9,'AUTHOR')");
        var ledger = new PaperLedger(db, mock(ConferenceMemberRoleService.class));
        var first = new PaperLedger.Paper("1","Demo","ACCEPTED",List.of("a@example.org"));
        var other = new PaperLedger.Paper("1","Other","REJECTED",first.authors());
        ledger.importRows(1L,"42",List.of(first),false);
        assertTrue(ledger.list(1L,"42").isEmpty());
        ledger.importRows(1L,"42",List.of(first),true);
        ledger.importRows(1L,"42",List.of(first),true);
        ledger.importRows(2L,"42",List.of(other),true);
        assertThrows(ClientException.class, () -> ledger.importRows(1L,"42",List.of(other),true));
        assertEquals(List.of(first), ledger.list(1L,"42"));
        assertEquals(List.of(other), ledger.list(2L,"42"));
    }
}
