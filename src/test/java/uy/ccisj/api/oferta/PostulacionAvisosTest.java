package uy.ccisj.api.oferta;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

import com.icegreen.greenmail.util.GreenMail;
import com.icegreen.greenmail.util.ServerSetup;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import java.sql.ResultSet;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentMatchers;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.ResultSetExtractor;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import uy.ccisj.api.mail.MailNotificationService;
import uy.ccisj.api.mail.MailTemplate;

/** Avisos al postulante al cambiar el estado de su postulación, con un servidor SMTP real de prueba (GreenMail). */
class PostulacionAvisosTest {
    private GreenMail smtp;
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private PostulacionAvisos avisos;

    @BeforeEach
    void startSmtp() {
        smtp = new GreenMail(new ServerSetup(0, "127.0.0.1", ServerSetup.PROTOCOL_SMTP));
        smtp.start();
        smtp.setUser("bolsa@example.test", "bolsa", "test-password");
        JavaMailSenderImpl sender = new JavaMailSenderImpl();
        sender.setHost("127.0.0.1");
        sender.setPort(smtp.getSmtp().getPort());
        sender.setUsername("bolsa");
        sender.setPassword("test-password");
        sender.getJavaMailProperties().setProperty("mail.smtp.auth", "true");
        MailNotificationService mail = new MailNotificationService(sender, "bolsa@example.test", "admin@example.test", "bolsa", "test-password");
        avisos = new PostulacionAvisos(jdbc, mail, "https://ccisj.example.test/");
    }

    @AfterEach
    void stopSmtp() {
        smtp.stop();
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    private void postulacion(String oferta, String correoEmpresa) throws Exception {
        ResultSet rs = mock(ResultSet.class);
        when(rs.next()).thenReturn(true);
        when(rs.getLong("usuario_id")).thenReturn(99L);
        when(rs.getString("nombre_completo")).thenReturn(" María González ");
        when(rs.getString("email")).thenReturn("postulante@example.test");
        when(rs.getString("titulo")).thenReturn(oferta);
        when(rs.getString("razon_social")).thenReturn("Ferretería Centro");
        when(rs.getString("correo_empresa")).thenReturn(correoEmpresa);
        when(jdbc.query(anyString(), ArgumentMatchers.<ResultSetExtractor<Object>>any(), eq(9L)))
                .thenAnswer(invocation -> invocation.<ResultSetExtractor<Object>>getArgument(1).extractData(rs));
    }

    private MimeMessage unicoCorreo() {
        assertEquals(1, smtp.getReceivedMessages().length);
        return smtp.getReceivedMessages()[0];
    }

    @Test
    void contactadaAvisaPorLaCampanaYPorCorreoConRespuestaALaEmpresa() throws Exception {
        postulacion("Vendedor/a", "rrhh@ferreteria.test");

        avisos.estadoActualizado(9L, EstadoPostulacion.CONTACTADA);

        verify(jdbc).update(contains("INSERT INTO notificaciones"), eq(99L), eq("Avance en el proceso de selección"),
                argThat((String cuerpo) -> cuerpo.contains("Ferretería Centro quiere contactarte") && cuerpo.contains("rrhh@ferreteria.test")));
        MimeMessage correo = unicoCorreo();
        assertEquals("postulante@example.test", ((InternetAddress) correo.getAllRecipients()[0]).getAddress());
        assertEquals("CCISJ — Avance en el proceso de selección — Vendedor/a", correo.getSubject());
        assertEquals("rrhh@ferreteria.test", ((InternetAddress) correo.getReplyTo()[0]).getAddress());
    }

    @Test
    void seleccionadaTambienIncluyeElContactoDeLaEmpresa() throws Exception {
        postulacion("Vendedor/a", "rrhh@ferreteria.test");

        avisos.estadoActualizado(9L, EstadoPostulacion.SELECCIONADA);

        verify(jdbc).update(contains("INSERT INTO notificaciones"), eq(99L), eq("Tu postulación fue seleccionada"),
                argThat((String cuerpo) -> cuerpo.contains("escribile a rrhh@ferreteria.test")));
        assertEquals("rrhh@ferreteria.test", ((InternetAddress) unicoCorreo().getReplyTo()[0]).getAddress());
    }

    @ParameterizedTest
    @EnumSource(value = EstadoPostulacion.class, names = {"REVISADA", "DESCARTADA"})
    void revisadaYDescartadaAvisanSinInvitarAResponder(EstadoPostulacion estado) throws Exception {
        postulacion("Vendedor/a", "rrhh@ferreteria.test");

        avisos.estadoActualizado(9L, estado);

        verify(jdbc).update(contains("INSERT INTO notificaciones"), eq(99L),
                eq(estado == EstadoPostulacion.REVISADA ? "Tu postulación fue revisada" : "Resultado del proceso de selección"), anyString());
        assertNull(unicoCorreo().getHeader("Reply-To"));
    }

    @Test
    void elCorreoEsperaALaConfirmacionDeLaTransaccion() throws Exception {
        postulacion("Vendedor/a", "rrhh@ferreteria.test");
        TransactionSynchronizationManager.initSynchronization();

        avisos.estadoActualizado(9L, EstadoPostulacion.CONTACTADA);

        verify(jdbc).update(contains("INSERT INTO notificaciones"), eq(99L), anyString(), anyString());
        assertEquals(0, smtp.getReceivedMessages().length);
        for (TransactionSynchronization sincronizacion : TransactionSynchronizationManager.getSynchronizations()) {
            sincronizacion.afterCommit();
        }
        assertEquals(1, smtp.getReceivedMessages().length);
    }

    @Test
    void unSaltoDeLineaEnElTituloNoLlegaAlAsunto() throws Exception {
        postulacion("Vendedor\r\nBcc: otra@example.test", "rrhh@ferreteria.test");

        avisos.estadoActualizado(9L, EstadoPostulacion.REVISADA);

        MimeMessage correo = unicoCorreo();
        assertEquals("CCISJ — Tu postulación fue revisada — Vendedor Bcc: otra@example.test", correo.getSubject());
        assertNull(correo.getHeader("Bcc"));
        assertEquals(1, correo.getAllRecipients().length);
    }

    @Test
    void recibidaOPostulanteInactivoNoAvisan() throws Exception {
        avisos.estadoActualizado(9L, EstadoPostulacion.RECIBIDA);
        verifyNoInteractions(jdbc);

        ResultSet vacio = mock(ResultSet.class);
        when(vacio.next()).thenReturn(false);
        when(jdbc.query(anyString(), ArgumentMatchers.<ResultSetExtractor<Object>>any(), eq(9L)))
                .thenAnswer(invocation -> invocation.<ResultSetExtractor<Object>>getArgument(1).extractData(vacio));
        avisos.estadoActualizado(9L, EstadoPostulacion.CONTACTADA);

        verify(jdbc).query(anyString(), ArgumentMatchers.<ResultSetExtractor<Object>>any(), eq(9L));
        verifyNoMoreInteractions(jdbc);
        assertEquals(0, smtp.getReceivedMessages().length);
    }

    @Test
    void sinCorreoDeLaEmpresaNoOfreceResponder() {
        var destinatario = new PostulacionAvisos.Destinatario(99L, "María", "postulante@example.test", "Vendedor/a", "Ferretería Centro", " ");
        var aviso = avisos.aviso(EstadoPostulacion.CONTACTADA, destinatario);
        assertNull(aviso.responderA());
        assertEquals("Ferretería Centro quiere contactarte por tu postulación a «Vendedor/a».", aviso.cuerpo());
        assertNull(avisos.aviso(EstadoPostulacion.SELECCIONADA, new PostulacionAvisos.Destinatario(99L, "María", "p@example.test", "Vendedor/a", "Ferretería Centro", null)).responderA());
        assertEquals("Resultado del proceso de selección", avisos.aviso(EstadoPostulacion.RECIBIDA, destinatario).titulo());
    }

    @Test
    void registrarGuardaLaCampanaYDevuelveElCorreoQueSaleRecienAlEnviarlo() throws Exception {
        postulacion("Vendedor/a", "rrhh@ferreteria.test");

        var envio = avisos.registrar(9L, EstadoPostulacion.CONTACTADA);

        verify(jdbc).update(contains("INSERT INTO notificaciones"), eq(99L), eq("Avance en el proceso de selección"), anyString());
        assertEquals(0, smtp.getReceivedMessages().length);
        assertEquals("postulante@example.test", envio.email());
        assertEquals("CCISJ — Avance en el proceso de selección — Vendedor/a", envio.asunto());
        assertEquals("rrhh@ferreteria.test", envio.responderA());
        // La URL de la plataforma se usa sin la barra final.
        assertTrue(envio.correo().html().contains("href=\"https://ccisj.example.test\""));
        assertTrue(avisos.enviar(envio));
        assertEquals(1, smtp.getReceivedMessages().length);
        assertNull(avisos.registrar(9L, EstadoPostulacion.RECIBIDA));
    }

    @Test
    void enviarAvisaSiElCorreoNoSalio() {
        var envio = new PostulacionAvisos.Envio("p@example.test", "Asunto", MailTemplate.simple("T", "Hola,", "Texto"), null);
        MailNotificationService sinConfigurar = mock(MailNotificationService.class);
        assertFalse(new PostulacionAvisos(jdbc, sinConfigurar, "https://ccisj.example.test//").enviar(envio));
        MailNotificationService fallando = mock(MailNotificationService.class);
        when(fallando.isConfigured()).thenReturn(true);
        doThrow(new IllegalStateException("SMTP caído")).when(fallando).send(anyString(), anyString(), any(MailTemplate.Content.class), any());
        assertFalse(new PostulacionAvisos(jdbc, fallando, " https://ccisj.example.test ").enviar(envio));
    }

    @Test
    void unaFallaDelCorreoNoRevierteElAviso() throws Exception {
        MailNotificationService sinConfigurar = mock(MailNotificationService.class);
        PostulacionAvisos conSinConfigurar = new PostulacionAvisos(jdbc, sinConfigurar, "https://ccisj.example.test");
        postulacion("Vendedor/a", "rrhh@ferreteria.test");
        conSinConfigurar.estadoActualizado(9L, EstadoPostulacion.CONTACTADA);
        verify(sinConfigurar, never()).send(anyString(), anyString(), any(MailTemplate.Content.class), any());

        MailNotificationService fallando = mock(MailNotificationService.class);
        when(fallando.isConfigured()).thenReturn(true);
        doThrow(new IllegalStateException("SMTP caído")).when(fallando).send(anyString(), anyString(), any(MailTemplate.Content.class), any());
        assertDoesNotThrow(() -> new PostulacionAvisos(jdbc, fallando, "https://ccisj.example.test").estadoActualizado(9L, EstadoPostulacion.CONTACTADA));
        verify(jdbc, times(2)).update(contains("INSERT INTO notificaciones"), eq(99L), anyString(), anyString());
    }
}
