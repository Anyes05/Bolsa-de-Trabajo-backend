package uy.ccisj.api.oferta;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.sql.ResultSet;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.security.core.Authentication;
import org.springframework.web.server.ResponseStatusException;
import uy.ccisj.api.user.Role;
import uy.ccisj.api.user.User;
import uy.ccisj.api.user.UserRepository;

/** Postulaciones de una oferta en la vista del administrador (antes la pantalla mostraba datos de ejemplo). */
class AdminPostulacionControllerTest {
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final UserRepository users = mock(UserRepository.class);
    private final Authentication auth = mock(Authentication.class);
    private final User usuario = mock(User.class);
    private final AdminPostulacionController controller = new AdminPostulacionController(jdbc, users);

    @BeforeEach
    void setUp() {
        when(auth.getName()).thenReturn("admin@example.test");
        when(users.findByEmailIgnoreCase("admin@example.test")).thenReturn(Optional.of(usuario));
        when(usuario.isActivo()).thenReturn(true);
        when(usuario.getRole()).thenReturn(Role.ADMIN);
    }

    @Test
    void elAdministradorVeLasPostulacionesRealesDeCualquierOferta() throws Exception {
        ResultSet rs = mock(ResultSet.class);
        when(rs.getLong("id")).thenReturn(5L);
        when(rs.getString("nombre_completo")).thenReturn("Ana María Pérez");
        when(rs.getLong("perfil_id")).thenReturn(12L);
        when(rs.getString("perfil_nombre")).thenReturn("Ventas");
        when(rs.getString("rubros")).thenReturn("Comercio|Atención al cliente");
        when(rs.getString("estado")).thenReturn("CONTACTADA");
        when(rs.getObject("fecha", OffsetDateTime.class)).thenReturn(OffsetDateTime.parse("2026-12-05T10:00:00-03:00"));
        when(rs.getObject("cv_id", Long.class)).thenReturn(8L);
        when(jdbc.query(anyString(), org.mockito.ArgumentMatchers.<RowMapper<Object>>any(), isNull(), eq(42L)))
                .thenAnswer(invocation -> List.of(invocation.<RowMapper<Object>>getArgument(1).mapRow(rs, 0)));

        var postulaciones = controller.list(auth, 42L);

        assertEquals(1, postulaciones.size());
        var postulacion = postulaciones.get(0);
        assertEquals("Ana María Pérez", postulacion.fullName());
        assertEquals("AM", postulacion.initials());
        assertEquals("CONTACTADA", postulacion.status());
        assertEquals("5/12/2026", postulacion.appliedOn());
        assertEquals(List.of("Comercio", "Atención al cliente"), postulacion.tags());
        assertEquals(12L, postulacion.profileId());
        assertEquals(8L, postulacion.cvId());
        // Sin socio: el filtro por empresa queda abierto (COALESCE con el parámetro nulo).
        verify(jdbc).query(argThat(sql -> sql.contains("o.socio_id = COALESCE(CAST(? AS BIGINT), o.socio_id)")),
                org.mockito.ArgumentMatchers.<RowMapper<Object>>any(), isNull(), eq(42L));
    }

    @Test
    void soloUnAdministradorActivo() {
        when(usuario.getRole()).thenReturn(Role.SOCIO);
        assertEquals(HttpStatus.FORBIDDEN, assertThrows(ResponseStatusException.class,
                () -> controller.list(auth, 42L)).getStatusCode());

        when(usuario.getRole()).thenReturn(Role.ADMIN);
        when(usuario.isActivo()).thenReturn(false);
        assertEquals(HttpStatus.FORBIDDEN, assertThrows(ResponseStatusException.class,
                () -> controller.list(auth, 42L)).getStatusCode());

        when(users.findByEmailIgnoreCase("admin@example.test")).thenReturn(Optional.empty());
        assertEquals(HttpStatus.FORBIDDEN, assertThrows(ResponseStatusException.class,
                () -> controller.list(auth, 42L)).getStatusCode());
        verifyNoInteractions(jdbc);
    }
}
