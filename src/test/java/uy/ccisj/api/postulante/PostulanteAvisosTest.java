package uy.ccisj.api.postulante;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import uy.ccisj.api.mail.MailNotificationService;
import uy.ccisj.api.mail.MailTemplate;

class PostulanteAvisosTest {
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final MailNotificationService mail = mock(MailNotificationService.class);
    private final PostulanteAvisos avisos = new PostulanteAvisos(jdbc, mail, " https://ccisj.example/ ");

    @BeforeEach
    void abrirTransaccion() {
        TransactionSynchronizationManager.initSynchronization();
    }

    @AfterEach
    void cerrarTransaccion() {
        TransactionSynchronizationManager.clearSynchronization();
    }

    /** Simula la confirmación de la transacción, que es cuando deben salir los correos. */
    private void confirmar() {
        TransactionSynchronizationManager.getSynchronizations().forEach(TransactionSynchronization::afterCommit);
    }

    @Test
    void bienvenidaGuardaLaNotificacionYEnviaElCorreoRecienAlConfirmar() {
        when(mail.isConfigured()).thenReturn(true);

        avisos.bienvenida(7L, "ana@example.test", "  Ana Pérez ");

        verify(jdbc).update(any(String.class), eq(7L), eq(PostulanteAvisos.TITULO_BIENVENIDA), eq(PostulanteAvisos.CUERPO_BIENVENIDA));
        verify(mail, never()).send(any(), any(), any(MailTemplate.Content.class));

        confirmar();

        ArgumentCaptor<MailTemplate.Content> contenido = ArgumentCaptor.forClass(MailTemplate.Content.class);
        verify(mail).send(eq("ana@example.test"), eq("CCISJ — Te damos la bienvenida a la Bolsa de Empleo"), contenido.capture());
        assertThat(contenido.getValue().plain()).contains("Hola, Ana Pérez:", "https://ccisj.example");
        assertThat(contenido.getValue().plain()).doesNotContain("https://ccisj.example/ ");
    }

    @Test
    void cuentaEliminadaEnviaElAvisoEnElMomentoEInformaQueSalio() {
        when(mail.isConfigured()).thenReturn(true);

        assertThat(avisos.cuentaEliminada("ana@example.test", "Ana")).isTrue();

        ArgumentCaptor<MailTemplate.Content> contenido = ArgumentCaptor.forClass(MailTemplate.Content.class);
        verify(mail).send(eq("ana@example.test"), eq("CCISJ — Tu cuenta fue eliminada"), contenido.capture());
        assertThat(contenido.getValue().plain()).contains("Hola, Ana:", "registrarte nuevamente");
    }

    @Test
    void sinCorreoConfiguradoNoIntentaEnviar() {
        when(mail.isConfigured()).thenReturn(false);

        assertThat(avisos.enviar("ana@example.test", "Asunto", MailTemplate.simple("Título", "Hola"))).isFalse();

        verify(mail, never()).send(any(), any(), any(MailTemplate.Content.class));
    }

    @Test
    void unFalloDelCorreoNoSePropaga() {
        when(mail.isConfigured()).thenReturn(true);
        doThrow(new IllegalStateException("SMTP caído")).when(mail).send(any(), any(), any(MailTemplate.Content.class));

        assertThat(avisos.enviar("ana@example.test", "Asunto", MailTemplate.simple("Título", "Hola"))).isFalse();

        verify(mail).send(eq("ana@example.test"), eq("Asunto"), any(MailTemplate.Content.class));
    }
}
