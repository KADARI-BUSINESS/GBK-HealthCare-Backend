package com.gbkhealthcare.patient;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
class MedicineCatalogueControllerTest {
    @Test void escapesSearchWildcards() {
        assertEquals("a!%!_!!%", MedicineCatalogueController.prefix("a%_!"));
    }
    @Test void rejectsInvalidSearchBeforeDatabaseAccess() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        var controller = new MedicineCatalogueController(jdbc);
        assertThrows(ResponseStatusException.class, () -> controller.search("x",0,20));
        assertThrows(ResponseStatusException.class, () -> controller.search("Dolo",0,51));
        assertThrows(ResponseStatusException.class, () -> controller.search("Dolo",-1,20));
        verifyNoInteractions(jdbc);
    }
    @Test void refusesNonTestDatabase() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.queryForObject("SELECT DATABASE()",String.class)).thenReturn("gbk_healthcare");
        var exception = assertThrows(ResponseStatusException.class,
            () -> new MedicineCatalogueController(jdbc).search("Dolo",0,20));
        assertEquals(503,exception.getStatusCode().value());
        verify(jdbc).queryForObject("SELECT DATABASE()",String.class);
        verifyNoMoreInteractions(jdbc);
    }
}
