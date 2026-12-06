package uy.ccisj.api.socio;

import java.time.Duration;
import java.util.List;
import java.util.Objects;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import uy.ccisj.api.auth.ProfilePhotoService;
import uy.ccisj.api.common.ApplicantListing;
import uy.ccisj.api.common.ApplicantViews;
import uy.ccisj.api.common.ListQuery;
import uy.ccisj.api.oferta.EstadoPostulacion;
import uy.ccisj.api.oferta.PostulacionAvisos;
import uy.ccisj.api.storage.S3StorageService;
import uy.ccisj.api.user.Role;
import uy.ccisj.api.user.UserRepository;

@RestController
@RequestMapping("/socio/bolsa")
public class SocioBolsaController {
    private final JdbcTemplate jdbcTemplate;
    private final UserRepository userRepository;
    private final SocioRepository socioRepository;
    private final S3StorageService storageService;
    private final PostulacionAvisos avisos;
    private final TransactionTemplate transactionTemplate;
    private final int presignedMinutes;

    public SocioBolsaController(JdbcTemplate jdbcTemplate, UserRepository userRepository,
                        SocioRepository socioRepository, S3StorageService storageService,
                        PostulacionAvisos avisos, PlatformTransactionManager transactionManager,
                        @Value("${app.storage.presigned-minutes:15}") int presignedMinutes) {
        this.jdbcTemplate = jdbcTemplate;
        this.userRepository = userRepository;
        this.socioRepository = socioRepository;
        this.storageService = storageService;
        this.avisos = avisos;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
        this.presignedMinutes = presignedMinutes;
    }

    /**
     * Bolsa paginada: búsqueda, rubro, disponibilidad, libreta y orden en el servidor; se pagina por postulante.
     * La elegibilidad del socio y el enmascaramiento de datos sin postulación se mantienen (vía {@link #search}).
     */
    @GetMapping
    public ApplicantListing.Page<ApplicantProfileCard> page(Authentication authentication,
            @RequestParam(required = false) String q,
            @RequestParam(required = false) String rubro,
            @RequestParam(required = false) String disponibilidad,
            @RequestParam(required = false) String libreta,
            @RequestParam(required = false) Orden orden,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size) {
        ListQuery query = ListQuery.of(q, page, size);
        ApplicantListing.Filters filters = ApplicantListing.Filters.of(rubro, disponibilidad, libreta);
        List<ApplicantProfileCard> all = search(authentication, null);
        java.util.stream.Stream<ApplicantProfileCard> filtered = all.stream()
                .filter(card -> ApplicantListing.matches(fields(card), query, filters));
        if (orden == Orden.NOMBRE) {
            filtered = filtered.sorted(java.util.Comparator.comparing(ApplicantProfileCard::fullName,
                    java.text.Collator.getInstance(java.util.Locale.forLanguageTag("es"))));
        }
        return ApplicantListing.page(all, filtered.toList(), SocioBolsaController::fields, query);
    }

    public enum Orden { RECIENTES, NOMBRE }

    private static ApplicantListing.Fields fields(ApplicantProfileCard c) {
        return new ApplicantListing.Fields(c.applicantId(), c.fullName(), c.email(), c.phone(), c.identityCard(),
                c.profileName(), c.sectors(), c.availability(), c.license());
    }

    /** Todos los perfiles visibles (uso interno y tests); la API expone solo la versión paginada. */
    public List<ApplicantProfileCard> search(Authentication authentication, String rubro) {
        Long socioId = requireEligibleSocio(authentication.getName());
        return jdbcTemplate.query("""
                SELECT pl.id, p.id AS postulante_id, p.nombre_completo, u.email, p.telefono, pl.nombre AS perfil_nombre, p.zona_residencia,
                       pl.disponibilidad_horaria, pl.libreta, pl.tiene_vehiculo,
                       COALESCE(string_agg(DISTINCT r.nombre_rubro, '|'), '') AS rubros,
                       CASE WHEN application.id IS NOT NULL THEN p.cedula_identidad END AS cedula_identidad,
                       CASE WHEN application.id IS NOT NULL
                              THEN EXTRACT(YEAR FROM age(current_date, p.fecha_nacimiento))::integer END AS edad,
                       CASE WHEN application.id IS NOT NULL THEN pl.descripcion_experiencia END AS descripcion_experiencia,
                       CASE WHEN application.id IS NOT NULL THEN pl.ultimo_empleo END AS ultimo_empleo,
                       application.id IS NOT NULL AS tiene_postulacion,
                       cv.id IS NOT NULL AS tiene_cv,
                       cv.nombre_archivo, cv.size_bytes, u.foto_perfil, u.foto_mime, u.google_photo_url
                  FROM perfiles_laborales pl
                  JOIN postulantes p ON p.id = pl.postulante_id
                  JOIN usuarios u ON u.id = p.usuario_id AND u.activo = TRUE
                  LEFT JOIN perfil_rubros pr ON pr.perfil_id = pl.id
                  LEFT JOIN rubros_empleo r ON r.id = pr.rubro_id
                  LEFT JOIN LATERAL (
                      SELECT a.id, a.cv_id FROM postulaciones a
                      JOIN ofertas_empleo o ON o.id = a.oferta_id
                      WHERE a.postulante_id = p.id AND a.perfil_laboral_id = pl.id
                        AND o.socio_id = ? AND a.cv_id IS NOT NULL
                      ORDER BY a.fecha DESC LIMIT 1
                  ) application ON TRUE
                  LEFT JOIN cvs cv ON cv.id = application.cv_id
                 WHERE pl.visible = TRUE AND p.visible = TRUE AND p.busqueda_pausada = FALSE
                   AND (CAST(? AS VARCHAR) IS NULL OR EXISTS (
                       SELECT 1 FROM perfil_rubros filter_pr
                       JOIN rubros_empleo filter_r ON filter_r.id = filter_pr.rubro_id
                       WHERE filter_pr.perfil_id = pl.id AND filter_r.nombre_rubro = ?))
                 GROUP BY p.id, p.nombre_completo, u.email, p.telefono, pl.id, pl.nombre, p.zona_residencia,
                          pl.disponibilidad_horaria, pl.libreta, pl.tiene_vehiculo,
                          p.cedula_identidad, p.fecha_nacimiento, pl.descripcion_experiencia,
                          pl.ultimo_empleo, application.id, cv.id, cv.nombre_archivo, cv.size_bytes,
                          u.foto_perfil, u.foto_mime, u.google_photo_url
                 ORDER BY pl.id DESC
                """, (rs, rowNum) -> {
                    String fullName = rs.getString("nombre_completo");
                    List<String> sectors = ApplicantViews.splitRubros(rs.getString("rubros"));
                    String availability = rs.getString("disponibilidad_horaria");
                    return new ApplicantProfileCard(rs.getLong("id"), rs.getLong("postulante_id"), fullName,
                            rs.getString("email"), rs.getString("telefono"), ApplicantViews.initials(fullName),
                            rs.getString("perfil_nombre"), sectors.isEmpty() ? "OTROS" : sectors.getFirst().toUpperCase(),
                            rs.getString("zona_residencia"), sectors, availability, rs.getString("libreta"),
                            rs.getBoolean("tiene_vehiculo"), rs.getBoolean("tiene_postulacion"),
                            rs.getBoolean("tiene_cv"),
                            rs.getString("cedula_identidad"), (Integer) rs.getObject("edad"),
                            rs.getString("descripcion_experiencia"), rs.getString("ultimo_empleo"),
                            rs.getString("nombre_archivo"), ApplicantViews.cvMeta(rs.getLong("size_bytes"), rs.wasNull()),
                            ProfilePhotoService.photoUrl(rs.getBytes("foto_perfil"), rs.getString("foto_mime"),
                                    rs.getString("google_photo_url")));
                }, socioId, rubro == null || rubro.isBlank() ? null : rubro.trim(),
                        rubro == null || rubro.isBlank() ? null : rubro.trim());
    }

    @GetMapping("/{profileId}/cvs")
    public List<ProfileCv> listCvs(Authentication authentication, @PathVariable Long profileId) {
        Long socioId = requireEligibleSocio(authentication.getName());
        return jdbcTemplate.query("""
                SELECT cv.id, cv.nombre_archivo, cv.size_bytes, cv.activo, cv.fecha_carga
                  FROM cvs cv
                 WHERE cv.id IN (
                     SELECT a.cv_id
                       FROM postulaciones a
                       JOIN ofertas_empleo o ON o.id = a.oferta_id
                      WHERE a.perfil_laboral_id = ? AND o.socio_id = ? AND a.cv_id IS NOT NULL
                 )
                 ORDER BY cv.fecha_carga DESC, cv.id DESC
                """, (rs, rowNum) -> new ProfileCv(rs.getLong("id"), rs.getString("nombre_archivo"),
                        ApplicantViews.cvMeta(rs.getLong("size_bytes"), rs.wasNull()), rs.getBoolean("activo"),
                        rs.getObject("fecha_carga", java.time.OffsetDateTime.class)), profileId, socioId);
    }

    @GetMapping("/{profileId}/cvs/{cvId}")
    public CvLink downloadCv(Authentication authentication, @PathVariable Long profileId, @PathVariable Long cvId) {
        Long socioId = requireEligibleSocio(authentication.getName());
        String key = jdbcTemplate.query("""
                SELECT cv.ruta_archivo_cv
                  FROM cvs cv
                  JOIN postulaciones a ON a.cv_id = cv.id
                  JOIN ofertas_empleo o ON o.id = a.oferta_id
                 WHERE cv.id = ? AND a.perfil_laboral_id = ? AND o.socio_id = ?
                 LIMIT 1
                """, rs -> rs.next() ? rs.getString(1) : null, cvId, profileId, socioId);
        if (key == null || key.isBlank()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "CV no encontrado para este perfil");
        }
        return new CvLink(storageService.presignedDownloadUrl(key, Duration.ofMinutes(presignedMinutes)));
    }

    @GetMapping("/postulantes/{postulanteId}/postulaciones")
    public List<ContactApplication> contactApplications(Authentication authentication, @PathVariable Long postulanteId) {
        Long socioId = requireEligibleSocio(authentication.getName());
        return jdbcTemplate.query("""
                SELECT o.id AS oferta_id, o.titulo AS oferta_titulo, pl.id AS perfil_id, pl.nombre AS perfil_nombre,
                       a.estado
                  FROM postulaciones a
                  JOIN ofertas_empleo o ON o.id = a.oferta_id AND o.socio_id = ?
                  JOIN perfiles_laborales pl ON pl.id = a.perfil_laboral_id AND pl.visible = TRUE
                  JOIN postulantes p ON p.id = a.postulante_id AND p.id = pl.postulante_id AND p.visible = TRUE
                  JOIN usuarios u ON u.id = p.usuario_id AND u.activo = TRUE
                 WHERE p.id = ?
                 ORDER BY a.fecha DESC, a.id DESC
                """, (rs, rowNum) -> new ContactApplication(
                        rs.getLong("oferta_id"), rs.getString("oferta_titulo"),
                        rs.getLong("perfil_id"), rs.getString("perfil_nombre"), rs.getString("estado")),
                socioId, postulanteId);
    }

    /**
     * «Contactar» desde la bolsa: el socio comunica el resultado de una postulación a una de sus ofertas.
     * Seleccionado la pasa a contactada (o la deja en seleccionada) y no seleccionado, a descartada. El aviso al
     * postulante (campana y correo) es el mismo que cuando el socio cambia el estado desde sus ofertas, y sale una
     * sola vez por cambio. El correo se envía después de confirmar el cambio, para poder decirle al socio si salió.
     */
    @PostMapping("/{profileId}/notificacion")
    public ContactNotification notifyApplicant(Authentication authentication, @PathVariable Long profileId,
            @Valid @RequestBody ContactNotificationRequest request) {
        Long socioId = requireEligibleSocio(authentication.getName());
        Contacto contacto = Objects.requireNonNull(
                transactionTemplate.execute(status -> registrarContacto(socioId, profileId, request)));
        String estado = "«" + contacto.estado().etiqueta() + "»";
        if (contacto.envio() == null) {
            return new ContactNotification("La postulación ya estaba en " + estado + "; no se envió un aviso nuevo.",
                    contacto.estado());
        }
        boolean correoEnviado = avisos.enviar(contacto.envio());
        return new ContactNotification(correoEnviado
                ? "La postulación pasó a " + estado + ". Notificación enviada a " + contacto.envio().email() + "."
                : "La postulación pasó a " + estado + ". El aviso quedó en la campana del postulante, pero no se pudo enviar el correo.",
                contacto.estado());
    }

    /** Valida la postulación, cambia su estado y guarda el aviso de la campana, todo en la misma transacción. */
    private Contacto registrarContacto(Long socioId, Long profileId, ContactNotificationRequest request) {
        // FOR UPDATE: si el socio confirma dos veces seguidas, la segunda espera a la primera y ya no avisa de nuevo.
        Postulacion postulacion = jdbcTemplate.query("""
            SELECT a.id AS postulacion_id, a.estado, u.email AS postulante_email,
                   COALESCE(NULLIF(s.email_contacto, ''), socio_usuario.email) AS socio_email
              FROM perfiles_laborales pl
              JOIN postulantes p ON p.id = pl.postulante_id AND p.visible = TRUE
              JOIN usuarios u ON u.id = p.usuario_id AND u.activo = TRUE
              JOIN socios s ON s.id = ?
              JOIN usuarios socio_usuario ON socio_usuario.id = s.usuario_id AND socio_usuario.activo = TRUE
              JOIN postulaciones a ON a.perfil_laboral_id = pl.id AND a.postulante_id = p.id
              JOIN ofertas_empleo o ON o.id = a.oferta_id AND o.socio_id = s.id AND o.id = ?
             WHERE pl.id = ? AND pl.visible = TRUE
               FOR UPDATE OF a
            """, rs -> rs.next()
                ? new Postulacion(rs.getLong("postulacion_id"), EstadoPostulacion.valueOf(rs.getString("estado")),
                        rs.getString("postulante_email"), rs.getString("socio_email"))
                : null, socioId, request.ofertaId(), profileId);
        if (postulacion == null || postulacion.postulanteEmail() == null || postulacion.postulanteEmail().isBlank()
                || postulacion.socioEmail() == null || postulacion.socioEmail().isBlank()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND,
                    "No se encontró una postulación a esta oferta de tu empresa con datos de contacto disponibles");
        }
        EstadoPostulacion destino = destinoDelContacto(postulacion.estado(), request.selected());
        if (destino == postulacion.estado()) {
            return new Contacto(destino, null);
        }
        jdbcTemplate.update("UPDATE postulaciones SET estado = ? WHERE id = ?", destino.name(), postulacion.id());
        return new Contacto(destino, avisos.registrar(postulacion.id(), destino));
    }

    /**
     * Estado al que lleva «Contactar». Contactar implica que la empresa ya revisó la postulación, por eso puede
     * pasar de recibida a contactada. Nunca vuelve atrás: una seleccionada no se descarta ni una descartada se
     * selecciona.
     */
    static EstadoPostulacion destinoDelContacto(EstadoPostulacion actual, boolean seleccionado) {
        if (seleccionado) {
            if (actual == EstadoPostulacion.DESCARTADA) {
                throw new ResponseStatusException(HttpStatus.CONFLICT,
                        "La postulación ya fue descartada: no se puede marcar como seleccionada.");
            }
            return actual == EstadoPostulacion.SELECCIONADA ? EstadoPostulacion.SELECCIONADA : EstadoPostulacion.CONTACTADA;
        }
        if (actual == EstadoPostulacion.SELECCIONADA) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "La postulación ya fue seleccionada: no se puede descartar.");
        }
        return EstadoPostulacion.DESCARTADA;
    }

    private Long requireEligibleSocio(String email) {
        var user = userRepository.findByEmailIgnoreCase(email)
                .filter(candidate -> candidate.isActivo() && candidate.getRole() == Role.SOCIO)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN,
                        "Se requiere una cuenta de socio activa"));
        var socio = socioRepository.findByUsuarioId(user.getId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN, "Socio no encontrado"));
        return socio.getId();
    }

        public record ApplicantProfileCard(Long id, Long applicantId, String fullName, String email, String phone, String initials, String profileName,
            String categoryLabel, String location, List<String> sectors, String availability, String license,
            boolean hasVehicle, boolean hasApplication, boolean hasCv, String identityCard, Integer age,
            String experienceSummary, String latestJob, String cvFileName, String cvMeta, String fotoUrl) {}

        public record ProfileCv(Long id, String fileName, String meta, boolean active, java.time.OffsetDateTime uploadedAt) {}

    public record CvLink(String url) {}

    public record ContactApplication(Long ofertaId, String ofertaTitulo, Long perfilId, String perfilNombre, String estado) {}

    public record ContactNotificationRequest(@NotNull Boolean selected, @NotNull @Positive Long ofertaId) {}

    public record ContactNotification(String message, EstadoPostulacion estado) {}

    private record Postulacion(Long id, EstadoPostulacion estado, String postulanteEmail, String socioEmail) {}

    private record Contacto(EstadoPostulacion estado, PostulacionAvisos.Envio envio) {}
}