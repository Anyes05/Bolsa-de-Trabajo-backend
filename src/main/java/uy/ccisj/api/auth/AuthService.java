package uy.ccisj.api.auth;

import java.time.OffsetDateTime;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import uy.ccisj.api.postulante.PostulanteAvisos;
import uy.ccisj.api.postulante.PostulanteRepository;
import uy.ccisj.api.postulante.RetencionPermanenciaService;
import uy.ccisj.api.socio.Socio;
import uy.ccisj.api.socio.SocioRepository;
import uy.ccisj.api.user.Role;
import uy.ccisj.api.user.User;
import uy.ccisj.api.user.UserRepository;

@Service
public class AuthService {
    private final UserRepository userRepository;
    private final PostulanteRepository postulanteRepository;
    private final SocioRepository socioRepository;
    private final JdbcTemplate jdbcTemplate;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;
    private final RetencionPermanenciaService retencionPermanenciaService;
    private final PostulanteAvisos postulanteAvisos;

    public AuthService(
            UserRepository userRepository,
            PostulanteRepository postulanteRepository,
            SocioRepository socioRepository,
            JdbcTemplate jdbcTemplate,
            PasswordEncoder passwordEncoder,
            JwtService jwtService,
            RetencionPermanenciaService retencionPermanenciaService,
            PostulanteAvisos postulanteAvisos) {
        this.userRepository = userRepository;
        this.postulanteRepository = postulanteRepository;
        this.socioRepository = socioRepository;
        this.jdbcTemplate = jdbcTemplate;
        this.passwordEncoder = passwordEncoder;
        this.jwtService = jwtService;
        this.retencionPermanenciaService = retencionPermanenciaService;
        this.postulanteAvisos = postulanteAvisos;
    }

    @Transactional
    public AuthResponse login(LoginRequest request) {
        User user = resolveLoginUser(request)
                .filter(User::isActivo)
                .filter(candidate -> candidate.getRole() == request.role())
                .filter(candidate -> passwordEncoder.matches(request.password(), candidate.getPasswordHash()))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Credenciales invalidas"));
        assertProvisionalPasswordStillValid(user);
        if (user.getRole() == Role.SOCIO) {
            socioRepository.findByUsuarioId(user.getId())
                    .filter(socio -> !socio.isAccesoHabilitado())
                    .ifPresent(socio -> {
                        throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                                "Esta cuenta todavía no tiene acceso. Pedile al administrador que complete los datos y habilite el ingreso.");
                    });
        }
        retencionPermanenciaService.touchActividad(user);
        return authResponse(user);
    }

    @Transactional
    public AuthResponse changePassword(String principalEmail, ChangePasswordRequest request) {
        User user = userRepository.findByEmailIgnoreCase(principalEmail)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "No autenticado"));
        if (!passwordEncoder.matches(request.currentPassword(), user.getPasswordHash())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "La contraseña actual no es correcta");
        }
        if (passwordEncoder.matches(request.newPassword(), user.getPasswordHash())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "La nueva contraseña debe ser distinta a la actual");
        }
        if (user.isDebeCambiarPassword()) {
            assertProvisionalPasswordStillValid(user);
        }
        user.setPasswordHash(passwordEncoder.encode(request.newPassword()));
        user.setDebeCambiarPassword(false);
        user.setPasswordProvisionalHasta(null);
        user.bumpTokenVersion();
        userRepository.save(user);
        return authResponse(user);
    }

    private void assertProvisionalPasswordStillValid(User user) {
        if (!user.isDebeCambiarPassword()) {
            return;
        }
        OffsetDateTime deadline = user.getPasswordProvisionalHasta();
        if (deadline != null && OffsetDateTime.now().isAfter(deadline)) {
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    "El plazo de 24 horas para cambiar la clave provisional venció. Pedile al administrador que restablezca el acceso.");
        }
    }

    private Optional<User> resolveLoginUser(LoginRequest request) {
        if (request.role() == Role.SOCIO) {
            String identifier = normalizeDigits(request.identifier());
            if (identifier.isBlank()) {
                return Optional.empty();
            }
            // El socio ingresa solo con su número de BPS: no hay acceso de socios por cédula.
            return userRepository.findByBps(identifier);
        }
        return userRepository.findByEmailIgnoreCase(request.identifier());
    }

    private String normalizeDigits(String identifier) {
        return identifier == null ? "" : identifier.replaceAll("\\D", "");
    }

    @Transactional
    public void logout(String principalEmail) {
        User user = userRepository.findByEmailIgnoreCase(principalEmail)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "No autenticado"));
        user.bumpTokenVersion();
        userRepository.save(user);
    }

    @Transactional
    public AuthResponse registerApplicant(RegisterApplicantRequest request) {
        rejectIfTaken(request.email(), request.identityCard());
        Long userId = insertAndReturnId("INSERT INTO usuarios (email, password_hash, rol) VALUES (?, ?, 'POSTULANTE')",
                request.email().trim().toLowerCase(), passwordEncoder.encode(request.password()));
        persistApplicantProfile(userId, request.fullName(), request.identityCard(), request.phone(),
                request.residenceArea(), request.profileName(), request.availability(), request.hasVehicle(),
                request.latestJob(), request.experienceDescription(), request.sectors());
        User user = userRepository.findById(userId).orElseThrow();
        postulanteAvisos.bienvenida(userId, user.getEmail(), request.fullName());
        return authResponse(user);
    }

    @Transactional
    public AuthResponse registerGoogleApplicant(
            GoogleRegistrationRequest request,
            GoogleTokenVerifier.GoogleIdentity identity) {
        rejectIfTaken(identity.email(), request.identityCard());
        if (userRepository.findByGoogleSubject(identity.subject()).isPresent()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "No se pudo completar el registro. Iniciá sesión o usá otra cuenta.");
        }

        String passwordPlaceholder = passwordEncoder.encode(UUID.randomUUID().toString());
        Long userId = insertAndReturnId(
                """
                INSERT INTO usuarios (email, password_hash, rol, google_subject, google_photo_url)
                VALUES (?, ?, 'POSTULANTE', ?, ?)
                """,
                identity.email().trim().toLowerCase(),
                passwordPlaceholder,
                identity.subject(),
                identity.fotoUrl());
        persistApplicantProfile(userId, request.fullName(), request.identityCard(), request.phone(),
                request.residenceArea(), request.profileName(), request.availability(), request.hasVehicle(),
                request.latestJob(), request.experienceDescription(), request.sectors());
        User user = userRepository.findById(userId).orElseThrow();
        postulanteAvisos.bienvenida(userId, user.getEmail(), request.fullName());
        return authResponse(user);
    }

    private void persistApplicantProfile(
            Long userId,
            String fullName,
            String identityCard,
            String phone,
            String residenceArea,
            String profileName,
            String availability,
            boolean hasVehicle,
            String latestJob,
            String experienceDescription,
            List<String> sectors) {
        Long applicantId = insertAndReturnId(
                "INSERT INTO postulantes (usuario_id, nombre_completo, cedula_identidad, telefono, zona_residencia) VALUES (?, ?, ?, ?, ?)",
                userId, fullName, identityCard, phone, residenceArea);
        Long profileId = insertAndReturnId(
                "INSERT INTO perfiles_laborales (postulante_id, nombre, disponibilidad_horaria, tiene_vehiculo, ultimo_empleo, descripcion_experiencia) VALUES (?, ?, ?, ?, ?, ?)",
                applicantId, profileName, availability, hasVehicle, latestJob, experienceDescription);
        String placeholders = String.join(",", Collections.nCopies(sectors.size(), "?"));
        List<Long> sectorIds = jdbcTemplate.queryForList(
                "SELECT id FROM rubros_empleo WHERE activo = true AND nombre_rubro IN (" + placeholders + ")",
                Long.class,
                sectors.toArray());
        if (sectorIds.size() != sectors.stream().distinct().count()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Uno o mas rubros no son validos");
        }
        sectorIds.forEach(sectorId ->
                jdbcTemplate.update("INSERT INTO perfil_rubros (perfil_id, rubro_id) VALUES (?, ?)", profileId, sectorId));
    }

    private void rejectIfTaken(String email, String identityCard) {
        String message = duplicateMessage(registrationAvailability(email, identityCard));
        if (message != null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, message);
        }
    }

    AuthResponse authResponse(User user) {
        return new AuthResponse(
                jwtService.generate(user),
                user.getEmail(),
                user.getRole(),
                applicantFullName(user),
                socioEsDirectivo(user),
                user.isDebeCambiarPassword());
    }

    /** Mensaje para el usuario si el correo o la cédula ya tienen cuenta; null si ambos están libres. */
    static String duplicateMessage(AuthController.RegistrationAvailability availability) {
        if (availability.emailExists() && availability.identityCardExists()) {
            return "Ya existe una cuenta con este correo y esta cédula. Si es tuya, iniciá sesión.";
        }
        if (availability.emailExists()) {
            return "Ya existe una cuenta con este correo. Si es tuya, iniciá sesión o usá otro correo.";
        }
        if (availability.identityCardExists()) {
            return "Ya existe una cuenta con esta cédula. Si es tuya, iniciá sesión con el correo que registraste.";
        }
        return null;
    }

    public AuthController.RegistrationAvailability registrationAvailability(String email, String identityCard) {
        boolean emailExists = userRepository.existsByEmailIgnoreCase(email.trim());
        // Se comparan solo los números: "4.876.543-2" y "48765432" son la misma cédula.
        String digits = identityCard.replaceAll("\\D", "");
        boolean identityCardExists = Boolean.TRUE.equals(jdbcTemplate.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM postulantes
                                WHERE cedula_identidad = ?
                                   OR (? <> '' AND regexp_replace(cedula_identidad, '\\D', '', 'g') = ?))
                """, Boolean.class, identityCard, digits, digits));
        return new AuthController.RegistrationAvailability(emailExists, identityCardExists);
    }

    public String applicantFullName(String email) {
        return userRepository.findByEmailIgnoreCase(email)
            .map(this::applicantFullName)
            .orElse(null);
    }

    public Boolean socioEsDirectivo(String email) {
        return userRepository.findByEmailIgnoreCase(email)
            .map(this::socioEsDirectivo)
            .orElse(null);
    }

    public Boolean debeCambiarPassword(String email) {
        return userRepository.findByEmailIgnoreCase(email)
                .map(User::isDebeCambiarPassword)
                .orElse(false);
    }

    private String applicantFullName(User user) {
        if (user.getRole() == Role.POSTULANTE) {
            return postulanteRepository.findByUsuarioId(user.getId())
                .map(postulante -> postulante.getNombreCompleto())
                .orElse(null);
        }
        if (user.getRole() == Role.ADMIN) {
            return "Administrador";
        }
        // Role solo tiene ADMIN, SOCIO y POSTULANTE: lo que queda es SOCIO.
        return socioRepository.findByUsuarioId(user.getId())
            .map(Socio::getRazonSocial)
            .orElse(null);
    }

    private Boolean socioEsDirectivo(User user) {
        if (user.getRole() != Role.SOCIO) {
            return null;
        }
        return socioRepository.findByUsuarioId(user.getId())
            .map(Socio::isEsDirectivo)
            .orElse(false);
    }

    private Long insertAndReturnId(String sql, Object... values) {
        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbcTemplate.update(connection -> {
            var statement = connection.prepareStatement(sql, new String[] {"id"});
            for (int index = 0; index < values.length; index++) {
                statement.setObject(index + 1, values[index]);
            }
            return statement;
        }, keyHolder);
        Number generatedKey = keyHolder.getKey();
        if (generatedKey == null) {
            throw new IllegalStateException("No se genero el identificador");
        }
        return generatedKey.longValue();
    }
}
