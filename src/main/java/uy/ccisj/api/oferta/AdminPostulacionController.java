package uy.ccisj.api.oferta;

import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import uy.ccisj.api.user.Role;
import uy.ccisj.api.user.UserRepository;

/**
 * Postulaciones de una oferta vistas por el administrador: las mismas que ve el socio dueño de la oferta,
 * de solo lectura (el estado lo decide la empresa). El CV se abre con el endpoint de CV de postulantes.
 */
@RestController
@RequestMapping("/admin/ofertas")
public class AdminPostulacionController {
    private final JdbcTemplate jdbcTemplate;
    private final UserRepository userRepository;

    public AdminPostulacionController(JdbcTemplate jdbcTemplate, UserRepository userRepository) {
        this.jdbcTemplate = jdbcTemplate;
        this.userRepository = userRepository;
    }

    @GetMapping("/{ofertaId}/postulaciones")
    public List<SocioPostulacionController.ReceivedApplication> list(Authentication authentication,
            @PathVariable Long ofertaId) {
        boolean isAdmin = userRepository.findByEmailIgnoreCase(authentication.getName())
                .filter(user -> user.isActivo() && user.getRole() == Role.ADMIN)
                .isPresent();
        if (!isAdmin) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Se requiere una cuenta de administrador activa");
        }
        return SocioPostulacionController.postulacionesDeOferta(jdbcTemplate, ofertaId, null);
    }
}
