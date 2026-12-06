package uy.ccisj.api.socio;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.sql.ResultSet;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.ResultSetExtractor;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.security.core.Authentication;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;
import org.springframework.web.server.ResponseStatusException;
import uy.ccisj.api.mail.MailTemplate;
import uy.ccisj.api.oferta.EstadoPostulacion;
import uy.ccisj.api.oferta.PostulacionAvisos;
import uy.ccisj.api.storage.S3StorageService;
import uy.ccisj.api.user.Role;
import uy.ccisj.api.user.User;
import uy.ccisj.api.user.UserRepository;

/** «Contactar» desde la bolsa: cambia el estado de la postulación y avisa al postulante una sola vez. */
class SocioBolsaNotificationTest {
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final UserRepository users = mock(UserRepository.class);
    private final SocioRepository socios = mock(SocioRepository.class);
    private final PostulacionAvisos avisos = mock(PostulacionAvisos.class);
    private final PlatformTransactionManager transacciones = mock(PlatformTransactionManager.class);
    private final Authentication auth = mock(Authentication.class);
    private final User applicant = new User("applicant@example.test", null, "hash", Role.POSTULANTE);
    private final SocioBolsaController controller = new SocioBolsaController(
            jdbc, users, socios, mock(S3StorageService.class), avisos, transacciones, 15);
    private final PostulacionAvisos.Envio envio = new PostulacionAvisos.Envio("applicant@example.test",
            "CCISJ — Avance en el proceso de selección — Asistente administrativo",
            MailTemplate.simple("Aviso", "Hola,", "Texto"), "company@example.test");

    @BeforeEach
    void setUp() {
        User socioUser = mock(User.class);
        Socio socio = mock(Socio.class);
        when(auth.getName()).thenReturn("company@example.test");
        when(users.findByEmailIgnoreCase("company@example.test")).thenReturn(Optional.of(socioUser));
        when(socioUser.isActivo()).thenReturn(true);
        when(socioUser.getRole()).thenReturn(Role.SOCIO);
        when(socioUser.getId()).thenReturn(3L);
        when(socios.findByUsuarioId(3L)).thenReturn(Optional.of(socio));
        when(socio.getId()).thenReturn(7L);
        when(transacciones.getTransaction(any())).thenReturn(mock(TransactionStatus.class));
        when(avisos.registrar(eq(55L), any())).thenReturn(envio);
        when(avisos.enviar(envio)).thenReturn(true);
    }

    private void postulacion(boolean existe, String estado) throws Exception {
        ResultSet rs = mock(ResultSet.class);
        when(rs.next()).thenReturn(existe);
        when(rs.getLong("postulacion_id")).thenReturn(55L);
        when(rs.getString("estado")).thenReturn(estado);
        when(rs.getString("postulante_email")).thenReturn("applicant@example.test");
        when(rs.getString("socio_email")).thenReturn("company@example.test");
        when(jdbc.query(anyString(), org.mockito.ArgumentMatchers.<ResultSetExtractor<Object>>any(),
                eq(7L), eq(42L), eq(12L))).thenAnswer(invocation -> {
                    ResultSetExtractor<Object> extractor = invocation.getArgument(1);
                    return extractor.extractData(rs);
                });
    }

    @ParameterizedTest(name = "{0} + seleccionado={1} → {2}")
    @CsvSource({
        "RECIBIDA, true, CONTACTADA",
        "REVISADA, true, CONTACTADA",
        "RECIBIDA, false, DESCARTADA",
        "REVISADA, false, DESCARTADA",
        "CONTACTADA, false, DESCARTADA",
    })
    void cambiaElEstadoYAvisaConElMismoAvisoQueLasOfertas(String actual, boolean seleccionado, EstadoPostulacion destino)
            throws Exception {
        postulacion(true, actual);

        var respuesta = controller.notifyApplicant(auth, 12L,
                new SocioBolsaController.ContactNotificationRequest(seleccionado, 42L));

        var orden = inOrder(jdbc, avisos, transacciones);
        orden.verify(jdbc).update("UPDATE postulaciones SET estado = ? WHERE id = ?", destino.name(), 55L);
        orden.verify(avisos).registrar(55L, destino);
        // El correo sale recién después de confirmar la transacción.
        orden.verify(transacciones).commit(any());
        orden.verify(avisos).enviar(envio);
        assertEquals(destino, respuesta.estado());
        assertEquals("La postulación pasó a «" + destino.etiqueta() + "». Notificación enviada a applicant@example.test.",
                respuesta.message());
        verify(jdbc).query(argThat(sql -> sql.contains("o.socio_id = s.id AND o.id = ?")
                        && sql.contains("a.perfil_laboral_id = pl.id AND a.postulante_id = p.id")
                        && sql.contains("FOR UPDATE OF a")),
                org.mockito.ArgumentMatchers.<ResultSetExtractor<Object>>any(), eq(7L), eq(42L), eq(12L));
    }

    @ParameterizedTest(name = "{0} + seleccionado={1} no avisa de nuevo")
    @CsvSource({"CONTACTADA, true", "SELECCIONADA, true", "DESCARTADA, false"})
    void siElEstadoNoCambiaNoVuelveAAvisar(EstadoPostulacion actual, boolean seleccionado) throws Exception {
        postulacion(true, actual.name());

        var respuesta = controller.notifyApplicant(auth, 12L,
                new SocioBolsaController.ContactNotificationRequest(seleccionado, 42L));

        assertEquals(actual, respuesta.estado());
        assertEquals("La postulación ya estaba en «" + actual.etiqueta() + "»; no se envió un aviso nuevo.", respuesta.message());
        verify(jdbc, never()).update(anyString(), any(), any());
        verifyNoInteractions(avisos);
    }

    @ParameterizedTest(name = "{0} + seleccionado={1} → 409")
    @CsvSource({"DESCARTADA, true", "SELECCIONADA, false"})
    void unEstadoFinalNoCambiaDeSentido(EstadoPostulacion actual, boolean seleccionado) throws Exception {
        postulacion(true, actual.name());

        var error = assertThrows(ResponseStatusException.class, () -> controller.notifyApplicant(auth, 12L,
                new SocioBolsaController.ContactNotificationRequest(seleccionado, 42L)));

        assertEquals(HttpStatus.CONFLICT, error.getStatusCode());
        verify(transacciones).rollback(any());
        verify(jdbc, never()).update(anyString(), any(), any());
        verifyNoInteractions(avisos);
    }

    @Test
    void siElCorreoFallaElCambioYLaCampanaQuedanYElSocioLoSabe() throws Exception {
        postulacion(true, "REVISADA");
        when(avisos.enviar(envio)).thenReturn(false);

        var respuesta = controller.notifyApplicant(auth, 12L, new SocioBolsaController.ContactNotificationRequest(true, 42L));

        verify(transacciones).commit(any());
        assertEquals("La postulación pasó a «Contactada». El aviso quedó en la campana del postulante, pero no se pudo enviar el correo.",
                respuesta.message());
    }

    @Test
    void missingRecipientDoesNotChangeOrNotify() throws Exception {
        postulacion(false, "RECIBIDA");
        assertEquals(HttpStatus.NOT_FOUND, assertThrows(ResponseStatusException.class,
                () -> controller.notifyApplicant(auth, 12L,
                        new SocioBolsaController.ContactNotificationRequest(true, 42L))).getStatusCode());
        verify(jdbc, never()).update(anyString(), any(), any());
        verifyNoInteractions(avisos);
    }

    @Test
    void nonSocioCannotNotify() {
        when(users.findByEmailIgnoreCase("company@example.test")).thenReturn(Optional.of(applicant));
        assertEquals(HttpStatus.FORBIDDEN, assertThrows(ResponseStatusException.class,
                () -> controller.notifyApplicant(auth, 12L,
                        new SocioBolsaController.ContactNotificationRequest(true, 42L))).getStatusCode());
        verifyNoInteractions(jdbc, avisos, transacciones);
    }

    @Test
    void databaseFailurePreventsTheEmail() throws Exception {
        postulacion(true, "RECIBIDA");
        doThrow(new IllegalStateException("database unavailable")).when(avisos).registrar(anyLong(), any());
        assertThrows(IllegalStateException.class, () -> controller.notifyApplicant(auth, 12L,
                new SocioBolsaController.ContactNotificationRequest(false, 42L)));
        verify(transacciones).rollback(any());
        verify(avisos, never()).enviar(any());
    }

    @Test
    void requiresAnExplicitOfferAndOutcome() throws Exception {
        MockMvc mvc = MockMvcBuilders.standaloneSetup(controller).build();
        for (String body : new String[] {
                "{\"selected\":true}", "{\"ofertaId\":42}", "{\"selected\":null,\"ofertaId\":42}",
                "{\"selected\":true,\"ofertaId\":0}", "{\"selected\":false,\"ofertaId\":-1}"}) {
            mvc.perform(post("/socio/bolsa/12/notificacion")
                    .contentType("application/json").content(body).principal(auth))
                    .andExpect(status().isBadRequest());
        }
        verifyNoInteractions(jdbc, avisos);
    }

    @Test
    void listsRealApplicationsWithTheirOfferProfileAndStatusScopedToTheCompany() throws Exception {
        ResultSet rs = mock(ResultSet.class);
        when(rs.getLong("oferta_id")).thenReturn(42L);
        when(rs.getString("oferta_titulo")).thenReturn("Asistente administrativo");
        when(rs.getLong("perfil_id")).thenReturn(12L);
        when(rs.getString("perfil_nombre")).thenReturn("Administración");
        when(rs.getString("estado")).thenReturn("REVISADA");
        when(jdbc.query(anyString(), org.mockito.ArgumentMatchers.<RowMapper<Object>>any(), eq(7L), eq(33L)))
                .thenAnswer(invocation -> {
                    RowMapper<Object> mapper = invocation.getArgument(1);
                    return java.util.List.of(mapper.mapRow(rs, 0));
                });
        var applications = controller.contactApplications(auth, 33L);
        assertEquals(1, applications.size());
        assertEquals(42L, applications.getFirst().ofertaId());
        assertEquals("Asistente administrativo", applications.getFirst().ofertaTitulo());
        assertEquals(12L, applications.getFirst().perfilId());
        assertEquals("REVISADA", applications.getFirst().estado());
        verify(jdbc).query(argThat(sql -> sql.contains("o.socio_id = ?") && sql.contains("WHERE p.id = ?")
                        && sql.contains("p.id = pl.postulante_id")),
                org.mockito.ArgumentMatchers.<RowMapper<Object>>any(), eq(7L), eq(33L));
    }

    @Test
    void unrelatedOfferOrProfileDoesNotChangeOrNotify() throws Exception {
        postulacion(true, "RECIBIDA");
        assertEquals(HttpStatus.NOT_FOUND, assertThrows(ResponseStatusException.class,
                () -> controller.notifyApplicant(auth, 12L,
                        new SocioBolsaController.ContactNotificationRequest(true, 777L))).getStatusCode());
        assertEquals(HttpStatus.NOT_FOUND, assertThrows(ResponseStatusException.class,
                () -> controller.notifyApplicant(auth, 88L,
                        new SocioBolsaController.ContactNotificationRequest(false, 42L))).getStatusCode());
        verifyNoInteractions(avisos);
    }
}
