package com.jxl.ai.intelliconf.core.review;

import com.jxl.ai.intelliconf.common.convention.exception.ClientException;
import com.jxl.ai.intelliconf.service.ConferenceMemberRoleService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.transaction.support.TransactionTemplate;
import java.time.LocalDate;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@EnabledIfEnvironmentVariable(named="INTELLICONF_TEST_PORT", matches="[0-9]{4,5}")
class ReviewMysqlIT {
    @Test void workflow() {
        var source = new DriverManagerDataSource("jdbc:mysql://127.0.0.1:" + System.getenv("INTELLICONF_TEST_PORT")
                + "/review_test?useSSL=false&allowPublicKeyRetrieval=true", "root", "");
        for (String file : List.of("conferences","conf_member","conf_contact_pool","conf_paper",
                "conf_paper_review","conf_paper_review","conf_paper_decision","conf_paper_decision")) {
            new ResourceDatabasePopulator(new ClassPathResource("database/" + file + ".sql")).execute(source);
        }
        var db = new JdbcTemplate(source);
        var tx = new TransactionTemplate(new DataSourceTransactionManager(source));
        db.update("INSERT INTO conferences(id,del_flag) VALUES(1,0),(2,0)");
        db.update("""
                INSERT INTO conf_contact_pool(id,owner_org_id,name,email,institution) VALUES
                (1,42,'Author','a@example.org','A'),(2,42,'Peer','b@example.org','A'),
                (3,42,'Expert','c@example.org','B'),(4,42,'Other','d@example.org','C')
                """);
        db.update("INSERT INTO conf_member(conf_id,contact_id,role) VALUES(1,1,'REVIEWER'),(1,2,'REVIEWER'),(1,3,'REVIEWER'),(2,4,'REVIEWER')");
        db.update("INSERT INTO conf_paper VALUES(1,'P1','Demo','PENDING','42',NOW()),(2,'P1','Other','PENDING','42',NOW())");
        db.update("INSERT INTO conf_paper_author VALUES(1,'P1',1,1)");
        var roles = mock(ConferenceMemberRoleService.class);
        when(roles.isOrganizer(1L,"42")).thenReturn(true);
        var service = new ReviewService(db,roles);
        assertThrows(ClientException.class, () -> service.board(2,"42"));
        assertThrows(ClientException.class, () -> service.board(1,"99"));
        for (long reviewer : List.of(1L,2L,4L)) {
            assertThrows(ClientException.class, () -> tx.executeWithoutResult(s -> service.change(1,"42",
                    new ReviewService.Change("P1",reviewer,"ASSIGNED",LocalDate.now(),null))));
        }
        assertTrue(service.assignments(1).isEmpty());
        var assign = new ReviewService.Change("P1",3,"ASSIGNED",LocalDate.now(),null);
        service.change(1,"42",assign);
        assertThrows(ClientException.class, () -> service.change(1,"42",assign));
        assertEquals(1, service.board(1,"42").reviewers().stream().mapToInt(ReviewService.Reviewer::workload).sum());
        var accept = new ReviewService.DecisionAction("P1",0,"ACCEPTED","recommended");
        assertThrows(ClientException.class, () -> service.decide(1,"42",accept));
        service.change(1,"42",new ReviewService.Change("P1",3,"COMPLETED",null,"clear"));
        assertEquals("COMPLETED", service.assignments(1).get(0).state());
        when(roles.hasRole(1L,"43","PROGRAM_CHAIR")).thenReturn(true);
        assertThrows(ClientException.class, () -> service.decide(2,"42",accept));
        service.decide(1,"42",accept);
        var approval = new ReviewService.DecisionAction("P1",1,"APPROVE","confirmed");
        assertThrows(ClientException.class, () -> service.decide(1,"42",approval));
        assertThrows(ClientException.class, () -> service.decide(1,"99",approval));
        service.decide(1,"43",new ReviewService.DecisionAction("P1",1,"RETURN","explain"));
        assertEquals("PENDING",service.board(1,"42").papers().get(0).decision());
        service.decide(1,"42",new ReviewService.DecisionAction("P1",1,"ACCEPTED","revised"));
        assertThrows(ClientException.class, () -> service.decide(1,"43",approval));
        service.decide(1,"43",new ReviewService.DecisionAction("P1",2,"APPROVE","confirmed"));
        assertEquals("ACCEPTED",service.board(1,"42").papers().get(0).decision());
        service.decide(1,"42",new ReviewService.DecisionAction("P1",2,"WITHDRAWN","author request"));
        service.decide(1,"43",new ReviewService.DecisionAction("P1",3,"APPROVE","confirmed"));
        assertEquals("WITHDRAWN",service.board(1,"42").papers().get(0).decision());
        assertEquals(3,service.board(1,"42").decisions().size());
        assertEquals("PENDING",db.queryForObject("SELECT decision FROM conf_paper WHERE conference_id=2",String.class));
        db.update("UPDATE conferences SET current_state='ARCHIVED' WHERE id=1");
        assertThrows(ClientException.class, () -> service.change(1,"42",assign));
    }
}
