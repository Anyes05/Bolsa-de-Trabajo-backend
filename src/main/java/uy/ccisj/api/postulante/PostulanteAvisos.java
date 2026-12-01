package uy.ccisj.api.postulante;

import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import uy.ccisj.api.mail.MailNotificationService;
import uy.ccisj.api.mail.MailTemplate;

/**
 * Avisos del ciclo de vida de la cuenta del postulante: bienvenida al registrarse y
 * confirmación al eliminar la cuenta. Los correos se envían recién cuando la transacción
 * se confirma, para no avisar de algo que después se deshizo; si el correo falla, la
 * operación no se revierte.
 */
@Service
public class PostulanteAvisos {
    private static final Logger LOGGER = LoggerFactory.getLogger(PostulanteAvisos.class);
    static final String TITULO_BIENVENIDA = "¡Te damos la bienvenida a la Bolsa de Empleo!";
    static final String CUERPO_BIENVENIDA = "Tu cuenta quedó creada. Completá tus perfiles profesionales y tu CV "
            + "para que las empresas socias del CCISJ puedan encontrarte, y postulate a las ofertas activas.";

    private final JdbcTemplate jdbc;
    private final MailNotificationService mail;
    private final String webUrl;

    public PostulanteAvisos(
            JdbcTemplate jdbc,
            MailNotificationService mail,
            @Value("${app.web-url:https://ccisj.cloud-ip.cc}") String webUrl) {
        this.jdbc = jdbc;
        this.mail = mail;
        this.webUrl = webUrl.trim().replaceAll("/+$", "");
    }

    /** Se llama dentro de la transacción del registro: la notificación se guarda junto con la cuenta. */
    public void bienvenida(Long usuarioId, String email, String nombre) {
        jdbc.update("INSERT INTO notificaciones (usuario_id, titulo, cuerpo, popup) VALUES (?, ?, ?, FALSE)",
                usuarioId, TITULO_BIENVENIDA, CUERPO_BIENVENIDA);
        enviarAlConfirmar(email, "CCISJ — Te damos la bienvenida a la Bolsa de Empleo", MailTemplate.build(
                "Bienvenida a la Bolsa de Empleo",
                "Hola, " + nombre.trim() + ":",
                List.of(
                        "Tu cuenta en la Bolsa de Empleo del Centro Comercial e Industrial de San José quedó creada.",
                        "Desde la plataforma podés crear varios perfiles profesionales, cada uno con su CV, y postularte a las ofertas que publican las empresas socias.",
                        "Mantené tus datos actualizados: así las empresas pueden encontrarte cuando buscan postulantes."),
                List.of(new MailTemplate.Detail("Usuario", email)),
                new MailTemplate.Cta("Ingresar a la Bolsa de Empleo", webUrl),
                "Correo automático: no respondas a este mensaje."));
    }

    /**
     * Aviso de que la cuenta se eliminó. Se llama después de confirmada la baja, y devuelve si el correo
     * salió, para que la pantalla no prometa un correo que no se pudo enviar.
     */
    public boolean cuentaEliminada(String email, String nombre) {
        return enviar(email, "CCISJ — Tu cuenta fue eliminada", MailTemplate.build(
                "Tu cuenta fue eliminada",
                "Hola, " + nombre.trim() + ":",
                List.of(
                        "Te confirmamos que eliminaste tu cuenta de la Bolsa de Empleo del CCISJ.",
                        "Se borraron tus datos personales, tus perfiles, tus CV y tus postulaciones. Las empresas ya no pueden verlos.",
                        "Si querés volver a usar la Bolsa de Empleo, podés registrarte nuevamente cuando quieras."),
                List.of(),
                null,
                "Si no fuiste vos quien eliminó la cuenta, comunicate con el CCISJ."));
    }

    private void enviarAlConfirmar(String email, String asunto, MailTemplate.Content contenido) {
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                enviar(email, asunto, contenido);
            }
        });
    }

    /** Envía el correo sin propagar fallas: devuelve true solo si Gmail lo aceptó. */
    boolean enviar(String email, String asunto, MailTemplate.Content contenido) {
        if (!mail.isConfigured()) {
            LOGGER.info("Correo al postulante omitido: SMTP no configurado asunto={}", asunto);
            return false;
        }
        try {
            mail.send(email, asunto, contenido);
            return true;
        } catch (RuntimeException exception) {
            LOGGER.warn("No se pudo enviar el correo al postulante asunto={}: {}", asunto, exception.getMessage());
            return false;
        }
    }
}
