package uy.ccisj.api.postulante;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Baja definitiva de la cuenta, solo para el propio postulante (regla /postulante/** de SecurityConfig). */
@RestController
@RequestMapping("/postulante/cuenta")
public class PostulanteCuentaController {
    private final CuentaPostulanteService service;

    public PostulanteCuentaController(CuentaPostulanteService service) {
        this.service = service;
    }

    @DeleteMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void eliminar(Authentication authentication, @RequestBody EliminarCuentaRequest request) {
        service.eliminar(authentication.getName(), request.confirmacion());
    }

    public record EliminarCuentaRequest(String confirmacion) {}
}
