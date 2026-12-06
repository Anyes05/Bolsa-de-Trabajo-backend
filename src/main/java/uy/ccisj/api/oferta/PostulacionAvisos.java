package uy.ccisj.api.oferta;

import java.util.ArrayList;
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
 * Avisos al postulante cuando el socio cambia el estado de su postulación (revisada, contactada,
 * seleccionada o descartada). La notificación de la campana se guarda en la misma transacción que el
 * cambio de estado; el correo sale recién cuando la transacción se confirma, para no avisar de algo que
 * se deshizo. Si el correo falla, el cambio y la notificación quedan igual. Cuando la empresa quiere
 * contactar al postulante (contactada o seleccionada), el correo incluye su dirección y las respuestas
 * le llegan a ella.
 */
@Service
public class PostulacionAvisos {
    private static final Logger LOGGER = LoggerFactory.getLogger(PostulacionAvisos.class);

    private final JdbcTemplate jdbc;
    private final MailNotificationService mail;
    private final String webUrl;

    public PostulacionAvisos(
            JdbcTemplate jdbc,
            MailNotificationService mail,
            @Value("${app.web-url:https://ccisj.cloud-ip.cc}") String webUrl) {
        this.jdbc = jdbc;
        this.mail = mail;
        String url = webUrl.trim();
        while (url.endsWith("/")) {
            url = url.substring(0, url.length() - 1);
        }
        this.webUrl = url;
    }

    record Destinatario(Long usuarioId, String nombre, String email, String oferta, String empresa, String correoEmpresa) {}

    record Aviso(String titulo, String cuerpo, MailTemplate.Content correo, String responderA) {}

    /** Correo listo para enviar al postulante, una vez guardado el aviso de la campana. */
    public record Envio(String email, String asunto, MailTemplate.Content correo, String responderA) {}

    /**
     * Se llama dentro de la transacción del cambio de estado, solo si el estado realmente cambió. El correo
     * sale cuando la transacción se confirma.
     */
    public void estadoActualizado(Long postulacionId, EstadoPostulacion estado) {
        Envio envio = registrar(postulacionId, estado);
        if (envio == null) {
            return;
        }
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    enviar(envio);
                }
            });
        } else {
            enviar(envio);
        }
    }

    /**
     * Guarda el aviso de la campana del postulante (en la transacción en curso) y devuelve el correo que
     * corresponde enviar. Devuelve null si no hay a quién avisar: estado recibida o postulante inactivo.
     */
    public Envio registrar(Long postulacionId, EstadoPostulacion estado) {
        if (estado == EstadoPostulacion.RECIBIDA) {
            return null;
        }
        Destinatario destinatario = jdbc.query("""
                SELECT u.id AS usuario_id, p.nombre_completo, u.email, o.titulo, s.razon_social,
                       COALESCE(NULLIF(s.email_contacto, ''), socio_usuario.email) AS correo_empresa
                  FROM postulaciones a
                  JOIN postulantes p ON p.id = a.postulante_id
                  JOIN usuarios u ON u.id = p.usuario_id AND u.activo = TRUE
                  JOIN ofertas_empleo o ON o.id = a.oferta_id
                  JOIN socios s ON s.id = o.socio_id
                  JOIN usuarios socio_usuario ON socio_usuario.id = s.usuario_id
                 WHERE a.id = ?
                """, rs -> rs.next()
                ? new Destinatario(rs.getLong("usuario_id"), rs.getString("nombre_completo"), rs.getString("email"),
                        rs.getString("titulo"), rs.getString("razon_social"), rs.getString("correo_empresa"))
                : null, postulacionId);
        if (destinatario == null) {
            LOGGER.info("Aviso de estado omitido: la postulación {} no tiene un postulante activo", postulacionId);
            return null;
        }
        Aviso aviso = aviso(estado, destinatario);
        jdbc.update("INSERT INTO notificaciones (usuario_id, titulo, cuerpo, popup) VALUES (?, ?, ?, FALSE)",
                destinatario.usuarioId(), aviso.titulo(), aviso.cuerpo());
        return new Envio(destinatario.email(), "CCISJ — " + aviso.titulo() + " — " + destinatario.oferta(),
                aviso.correo(), aviso.responderA());
    }

    Aviso aviso(EstadoPostulacion estado, Destinatario d) {
        String oferta = "«" + d.oferta() + "»";
        String laEmpresa = "La empresa " + d.empresa();
        boolean conContacto = estado == EstadoPostulacion.CONTACTADA || estado == EstadoPostulacion.SELECCIONADA;
        String correoEmpresa = d.correoEmpresa() == null || d.correoEmpresa().isBlank() ? null : d.correoEmpresa().trim();
        String titulo;
        String cuerpo;
        List<String> parrafos = new ArrayList<>();
        switch (estado) {
            case REVISADA -> {
                titulo = "Tu postulación fue revisada";
                cuerpo = d.empresa() + " revisó tu postulación a " + oferta + ".";
                parrafos.add(laEmpresa + " revisó tu postulación a la oferta " + oferta + ".");
                parrafos.add("Te vamos a avisar por la campana de la Bolsa de Empleo y por correo cuando haya novedades.");
            }
            case CONTACTADA -> {
                titulo = "Avance en el proceso de selección";
                cuerpo = d.empresa() + " quiere contactarte por tu postulación a " + oferta + "."
                        + (correoEmpresa == null ? "" : " Podés escribirle a " + correoEmpresa + ".");
                parrafos.add(laEmpresa + " quiere contactarte por tu postulación a la oferta " + oferta + ".");
            }
            case SELECCIONADA -> {
                titulo = "Tu postulación fue seleccionada";
                cuerpo = d.empresa() + " seleccionó tu postulación a " + oferta + "."
                        + (correoEmpresa == null ? "" : " Para coordinar los próximos pasos, escribile a " + correoEmpresa + ".");
                parrafos.add(laEmpresa + " seleccionó tu postulación a la oferta " + oferta + ".");
                parrafos.add("Esta comunicación no constituye una confirmación de contratación.");
            }
            default -> {
                titulo = "Resultado del proceso de selección";
                cuerpo = "En esta oportunidad, tu postulación a " + oferta + " de " + d.empresa()
                        + " no continuará en el proceso de selección.";
                parrafos.add("Te informamos que, en esta oportunidad, tu postulación a la oferta " + oferta + " de "
                        + d.empresa() + " no continuará en el proceso de selección.");
                parrafos.add("Gracias por tu interés. Te invitamos a seguir postulándote a otras ofertas de la Bolsa de Empleo.");
            }
        }
        List<MailTemplate.Detail> detalles = new ArrayList<>(List.of(
                new MailTemplate.Detail("Oferta laboral", d.oferta()),
                new MailTemplate.Detail("Empresa", d.empresa()),
                new MailTemplate.Detail("Estado", estado.etiqueta())));
        String responderA = null;
        if (conContacto && correoEmpresa != null) {
            parrafos.add("Podés comunicarte con la empresa escribiendo a " + correoEmpresa
                    + ". Si respondés este correo, tu mensaje le llega directamente a la empresa.");
            detalles.add(new MailTemplate.Detail("Correo de la empresa", correoEmpresa));
            responderA = correoEmpresa;
        }
        MailTemplate.Content correo = MailTemplate.build(
                titulo,
                "Hola, " + d.nombre().trim() + ":",
                parrafos,
                detalles,
                new MailTemplate.Cta("Ingresar a la Bolsa de Empleo", webUrl),
                responderA == null
                        ? "Correo automático: no respondas a este mensaje."
                        : "Comunicación emitida a solicitud de la empresa a través de la Bolsa de Empleo del Centro Comercial e Industrial de San José.");
        return new Aviso(titulo, cuerpo, correo, responderA);
    }

    /**
     * Envía el correo sin propagar fallas: el aviso en la campana ya quedó guardado. Devuelve true solo si
     * el servidor de correo lo aceptó.
     */
    public boolean enviar(Envio envio) {
        if (!mail.isConfigured()) {
            LOGGER.info("Correo de estado de postulación omitido: SMTP no configurado");
            return false;
        }
        try {
            mail.send(envio.email(), envio.asunto(), envio.correo(), envio.responderA());
            return true;
        } catch (RuntimeException exception) {
            LOGGER.warn("No se pudo enviar el correo de estado de postulación: {}", exception.getMessage());
            return false;
        }
    }
}
