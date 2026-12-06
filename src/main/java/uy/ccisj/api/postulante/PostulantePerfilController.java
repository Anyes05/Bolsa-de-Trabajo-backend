package uy.ccisj.api.postulante;

import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/postulante/perfiles")
public class PostulantePerfilController {
    static final String PERFIL_CON_POSTULACIONES = "Este perfil tiene postulaciones a ofertas y las empresas lo tienen "
            + "en sus procesos de selección, así que no se puede eliminar. Podés ocultarlo para que no aparezca en las búsquedas.";

    private final JdbcTemplate jdbcTemplate;
    private final PostulanteRepository postulanteRepository;

    public PostulantePerfilController(JdbcTemplate jdbcTemplate, PostulanteRepository postulanteRepository) {
        this.jdbcTemplate = jdbcTemplate;
        this.postulanteRepository = postulanteRepository;
    }

    @GetMapping
    public List<PerfilResponse> list(Authentication authentication) {
        Long postulanteId = postulanteId(authentication.getName());
        return jdbcTemplate.query("""
                SELECT id, nombre, disponibilidad_horaria, tiene_vehiculo, libreta, ultimo_empleo,
                       descripcion_experiencia, visible
                  FROM perfiles_laborales
                 WHERE postulante_id = ?
                 ORDER BY id
                """, (rs, rowNum) -> new PerfilResponse(
                rs.getLong("id"), rs.getString("nombre"), rs.getString("disponibilidad_horaria"),
                rs.getBoolean("tiene_vehiculo"), rs.getString("libreta"), rs.getString("ultimo_empleo"),
                rs.getString("descripcion_experiencia"), rs.getBoolean("visible"),
                rubros(rs.getLong("id"))), postulanteId);
    }

    @PutMapping("/{perfilId}")
    @Transactional
    public PerfilResponse update(Authentication authentication, @PathVariable Long perfilId,
            @RequestBody PerfilRequest request) {
        Long postulanteId = postulanteId(authentication.getName());
        if (request.nombre() == null || request.nombre().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "El nombre del perfil es obligatorio");
        }
        validateRubros(request.rubros());
        int updated = jdbcTemplate.update("""
                UPDATE perfiles_laborales
                   SET nombre = ?, disponibilidad_horaria = ?, tiene_vehiculo = ?, libreta = ?, ultimo_empleo = ?,
                       descripcion_experiencia = ?, visible = ?
                 WHERE id = ? AND postulante_id = ?
                """, request.nombre().trim(), request.disponibilidadHoraria(), request.tieneVehiculo(),
                nullIfBlank(request.libreta()), nullIfBlank(request.ultimoEmpleo()), nullIfBlank(request.descripcionExperiencia()),
                request.visible(), perfilId, postulanteId);
        if (updated == 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Perfil profesional no encontrado");
        }

        jdbcTemplate.update("DELETE FROM perfil_rubros WHERE perfil_id = ?", perfilId);
        for (String rubro : request.rubros() == null ? List.<String>of() : request.rubros()) {
            int inserted = jdbcTemplate.update("""
                    INSERT INTO perfil_rubros (perfil_id, rubro_id)
                    SELECT ?, id FROM rubros_empleo WHERE activo = TRUE AND nombre_rubro = ?
                    ON CONFLICT DO NOTHING
                    """, perfilId, rubro);
            if (inserted == 0) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Rubro no valido: " + rubro);
            }
        }
        return find(perfilId, postulanteId);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional
    public PerfilResponse create(Authentication authentication, @RequestBody PerfilRequest request) {
        Long postulanteId = postulanteId(authentication.getName());
        if (request.nombre() == null || request.nombre().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "El nombre del perfil es obligatorio");
        }
        validateRubros(request.rubros());
        Long perfilId = jdbcTemplate.queryForObject("""
                INSERT INTO perfiles_laborales (postulante_id, nombre, disponibilidad_horaria, tiene_vehiculo,
                    libreta, ultimo_empleo, descripcion_experiencia, visible)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                RETURNING id
                """, Long.class, postulanteId, request.nombre().trim(), request.disponibilidadHoraria(),
                request.tieneVehiculo(), nullIfBlank(request.libreta()), nullIfBlank(request.ultimoEmpleo()),
                nullIfBlank(request.descripcionExperiencia()), request.visible());
        for (String rubro : request.rubros() == null ? List.<String>of() : request.rubros()) {
            jdbcTemplate.update("""
                    INSERT INTO perfil_rubros (perfil_id, rubro_id)
                    SELECT ?, id FROM rubros_empleo WHERE activo = TRUE AND nombre_rubro = ?
                    ON CONFLICT DO NOTHING
                    """, perfilId, rubro);
        }
        return find(perfilId, postulanteId);
    }

    /**
     * Elimina un perfil propio con su CV (el PDF pasa a la cola de borrado de S3), los datos del CV y sus
     * rubros. Un perfil con postulaciones no se elimina: toda postulación necesita su perfil y las empresas
     * lo tienen en sus procesos de selección; para que no aparezca en las búsquedas se puede ocultar.
     */
    @DeleteMapping("/{perfilId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Transactional
    public void delete(Authentication authentication, @PathVariable Long perfilId) {
        Long postulanteId = postulanteId(authentication.getName());
        // El bloqueo frena una postulación nueva con este perfil hasta que termine el borrado.
        if (jdbcTemplate.queryForList("SELECT id FROM perfiles_laborales WHERE id = ? AND postulante_id = ? FOR UPDATE",
                Long.class, perfilId, postulanteId).isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Perfil profesional no encontrado");
        }
        if (Boolean.TRUE.equals(jdbcTemplate.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM postulaciones WHERE perfil_laboral_id = ?)", Boolean.class, perfilId))) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, PERFIL_CON_POSTULACIONES);
        }
        // S3 no participa de la transacción: el PDF se encola y CvFileCleanup lo borra una vez confirmado.
        jdbcTemplate.update("""
                INSERT INTO cv_archivos_pendientes_borrado (ruta)
                SELECT ruta_archivo_cv FROM cvs
                 WHERE perfil_laboral_id = ? AND ruta_archivo_cv IS NOT NULL AND ruta_archivo_cv <> ''
                ON CONFLICT DO NOTHING
                """, perfilId);
        // Experiencia, formación, idiomas y habilidades del CV, y los rubros del perfil, se borran en cascada.
        jdbcTemplate.update("DELETE FROM cvs WHERE perfil_laboral_id = ?", perfilId);
        jdbcTemplate.update("DELETE FROM perfiles_laborales WHERE id = ?", perfilId);
    }

    private PerfilResponse find(Long perfilId, Long postulanteId) {
        return jdbcTemplate.query("""
                SELECT id, nombre, disponibilidad_horaria, tiene_vehiculo, libreta, ultimo_empleo,
                       descripcion_experiencia, visible
                  FROM perfiles_laborales
                 WHERE id = ? AND postulante_id = ?
                """, (rs, rowNum) -> new PerfilResponse(
                rs.getLong("id"), rs.getString("nombre"), rs.getString("disponibilidad_horaria"),
                rs.getBoolean("tiene_vehiculo"), rs.getString("libreta"), rs.getString("ultimo_empleo"),
                rs.getString("descripcion_experiencia"), rs.getBoolean("visible"), rubros(rs.getLong("id"))),
                perfilId, postulanteId).stream().findFirst().orElse(null);
    }

    private List<String> rubros(Long perfilId) {
        return jdbcTemplate.queryForList("""
                SELECT r.nombre_rubro FROM perfil_rubros pr
                JOIN rubros_empleo r ON r.id = pr.rubro_id
                WHERE pr.perfil_id = ? ORDER BY r.nombre_rubro
                """, String.class, perfilId);
    }

    private Long postulanteId(String email) {
        return postulanteRepository.findByUsuarioEmailIgnoreCase(email)
                .map(Postulante::getId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN, "Perfil de postulante no encontrado"));
    }

    private String nullIfBlank(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private void validateRubros(List<String> rubros) {
        if (rubros != null && rubros.size() > 4) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Puedes seleccionar como máximo 4 rubros");
        }
    }

    public record PerfilRequest(String nombre, String disponibilidadHoraria, boolean tieneVehiculo, String libreta,
            String ultimoEmpleo, String descripcionExperiencia, boolean visible, List<String> rubros) {}

    public record PerfilResponse(Long id, String nombre, String disponibilidadHoraria, boolean tieneVehiculo, String libreta,
            String ultimoEmpleo, String descripcionExperiencia, boolean visible, List<String> rubros) {}
}