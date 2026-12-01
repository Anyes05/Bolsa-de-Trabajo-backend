package uy.ccisj.api.postulante;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * Eliminación de la cuenta por el propio postulante. Borra en una sola transacción todo lo
 * que le pertenece (postulaciones, CV, perfiles, datos personales con la foto, notificaciones
 * y usuario), de modo que el correo, la cédula y la cuenta de Google quedan libres para un
 * registro nuevo. Los PDF de S3 pasan a la cola de borrado, que los elimina en segundo plano.
 */
@Service
public class CuentaPostulanteService {
    static final String CONFIRMACION = "ELIMINAR";

    private final JdbcTemplate jdbc;

    public CuentaPostulanteService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Borra la cuenta y devuelve el correo y el nombre, para avisarle una vez confirmada la baja. */
    @Transactional
    public CuentaEliminada eliminar(String email, String confirmacion) {
        if (!CONFIRMACION.equals(confirmacion)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Para eliminar la cuenta escribí ELIMINAR");
        }
        Cuenta cuenta = jdbc.query("""
                SELECT u.id AS usuario_id, p.id AS postulante_id, u.email, p.nombre_completo
                  FROM usuarios u
                  JOIN postulantes p ON p.usuario_id = u.id
                 WHERE lower(u.email) = lower(?) AND u.rol = 'POSTULANTE'
                 FOR UPDATE OF u, p
                """, (rs, row) -> new Cuenta(rs.getLong("usuario_id"), rs.getLong("postulante_id"),
                        rs.getString("email"), rs.getString("nombre_completo")), email)
                .stream().findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Postulante no encontrado"));

        // S3 no participa de la transacción: los archivos se encolan y se borran tras confirmarse la baja.
        jdbc.update("""
                INSERT INTO cv_archivos_pendientes_borrado (ruta)
                SELECT ruta_archivo_cv FROM cvs
                 WHERE postulante_id = ? AND ruta_archivo_cv IS NOT NULL AND ruta_archivo_cv <> ''
                ON CONFLICT DO NOTHING
                """, cuenta.postulanteId());
        // El orden respeta las claves foráneas; experiencia, formación, idiomas, habilidades
        // y rubros de cada perfil se borran en cascada.
        jdbc.update("DELETE FROM postulaciones WHERE postulante_id = ?", cuenta.postulanteId());
        jdbc.update("DELETE FROM cvs WHERE postulante_id = ?", cuenta.postulanteId());
        jdbc.update("DELETE FROM perfiles_laborales WHERE postulante_id = ?", cuenta.postulanteId());
        jdbc.update("DELETE FROM postulantes WHERE id = ?", cuenta.postulanteId());
        jdbc.update("DELETE FROM notificaciones WHERE usuario_id = ?", cuenta.usuarioId());
        jdbc.update("DELETE FROM usuarios WHERE id = ?", cuenta.usuarioId());
        return new CuentaEliminada(cuenta.email(), cuenta.nombre());
    }

    public record CuentaEliminada(String email, String nombre) {}

    private record Cuenta(Long usuarioId, Long postulanteId, String email, String nombre) {}
}
