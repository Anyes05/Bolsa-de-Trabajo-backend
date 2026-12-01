package uy.ccisj.api.postulante;

import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Baja definitiva de la cuenta, solo para el propio postulante (regla /postulante/** de SecurityConfig). */
@RestController
@RequestMapping("/postulante/cuenta")
public class PostulanteCuentaController {
    private final CuentaPostulanteService service;
    private final PostulanteAvisos avisos;

    public PostulanteCuentaController(CuentaPostulanteService service, PostulanteAvisos avisos) {
        this.service = service;
        this.avisos = avisos;
    }

    /** La baja se confirma primero; recién después se envía el aviso, e informa si el correo salió. */
    @DeleteMapping
    public EliminacionResponse eliminar(Authentication authentication, @RequestBody EliminarCuentaRequest request) {
        var cuenta = service.eliminar(authentication.getName(), request.confirmacion());
        return new EliminacionResponse(avisos.cuentaEliminada(cuenta.email(), cuenta.nombre()));
    }

    public record EliminarCuentaRequest(String confirmacion) {}

    public record EliminacionResponse(boolean correoEnviado) {}
}
