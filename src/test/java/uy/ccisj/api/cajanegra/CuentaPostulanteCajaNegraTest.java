package uy.ccisj.api.cajanegra;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** CN-API-28 a CN-API-31: bienvenida y eliminación de la cuenta por el propio postulante (RF-05). */
@DisplayName("Caja negra API — bienvenida y eliminación de la cuenta del postulante (RF-05)")
class CuentaPostulanteCajaNegraTest extends ApiCajaNegraBase {
    private static final String RUTA = "/postulante/cuenta";
    private static final Map<String, Object> CONFIRMA = Map.of("confirmacion", "ELIMINAR");

    @Test
    @DisplayName("CN-API-28 Transición de estados: cuenta activa → eliminada → nueva cuenta con el mismo correo y cédula")
    void eliminarYVolverARegistrarse() {
        String admin = tokenAdmin();
        SocioConSesion socio = socioListo(admin);
        long rubroId = enviar("GET", "/ofertas/rubros", null, admin).cuerpo().get(0).get("id").asLong();
        long ofertaId = enviar("POST", "/ofertas", ofertaValida(socio.id(), rubroId), admin).cuerpo().get("id").asLong();

        String email = unico("baja") + "@example.test";
        Map<String, Object> registro = new HashMap<>(registroValido(email));
        Respuesta alta = enviar("POST", "/auth/register", registro, null);
        assertThat(alta.status()).isEqualTo(201);
        String token = alta.texto("token");
        long perfilId = enviar("GET", "/postulante/perfiles", null, token).cuerpo().get(0).get("id").asLong();
        assertThat(subirArchivo("/postulante/cvs", token, "cv.pdf", "application/pdf", pdfConTexto("CV"),
                Map.of("perfilLaboralId", String.valueOf(perfilId))).status()).isEqualTo(201);
        assertThat(enviar("POST", "/postulante/ofertas/" + ofertaId + "/postulaciones",
                Map.of("perfilId", perfilId), token).status()).isEqualTo(201);
        JsonNode recibida = enviar("GET", "/socio/ofertas/" + ofertaId + "/postulaciones", null, socio.token()).cuerpo().get(0);

        assertThat(enviar("DELETE", RUTA, CONFIRMA, token).status()).isEqualTo(204);

        // La sesión y la clave dejan de servir.
        assertThat(enviar("GET", "/postulante/perfiles", null, token).status()).isEqualTo(401);
        assertThat(login("POSTULANTE", email, CLAVE_VALIDA).status()).isEqualTo(401);
        // El socio y el admin ya no ven nada del postulante, sin errores.
        assertThat(enviar("GET", "/socio/ofertas/" + ofertaId + "/postulaciones", null, socio.token()).cuerpo()).isEmpty();
        assertThat(enviar("GET", "/ofertas/" + ofertaId, null, admin).cuerpo().get("postulaciones").asLong()).isZero();
        assertThat(enviar("GET", "/socio/postulaciones/" + recibida.get("id").asLong() + "/cv", null, socio.token()).status())
                .isEqualTo(404);
        assertThat(enviar("POST", "/socio/bolsa/" + perfilId + "/notificacion",
                Map.of("ofertaId", ofertaId, "selected", true), socio.token()).status()).isEqualTo(404);
        assertThat(enviar("GET", "/admin/postulantes?q=" + email, null, admin).cuerpo()
                .get("resultado").get("perfiles").asLong()).isZero();

        // Con el mismo correo y la misma cédula se puede crear una cuenta nueva.
        Respuesta otraVez = enviar("POST", "/auth/register", registro, null);
        assertThat(otraVez.status()).as("nuevo registro %s", otraVez).isEqualTo(201);
        assertThat(enviar("GET", "/postulante/ofertas/postulaciones", null, otraVez.texto("token")).cuerpo()).isEmpty();
    }

    @ParameterizedTest(name = "confirmación \"{0}\" → 400")
    @ValueSource(strings = {"", "eliminar", "ELIMINAR ", "BORRAR"})
    @DisplayName("CN-API-29 Partición de equivalencia: sin la palabra exacta ELIMINAR la cuenta no se borra")
    void confirmacionInvalida(String confirmacion) {
        String token = registrarPostulante(unico("confirma") + "@example.test");

        assertThat(enviar("DELETE", RUTA, Map.of("confirmacion", confirmacion), token).status()).isEqualTo(400);
        assertThat(enviar("DELETE", RUTA, Map.of(), token).status()).isEqualTo(400);
        assertThat(enviar("GET", "/postulante/perfiles", null, token).status()).isEqualTo(200);
    }

    @Test
    @DisplayName("CN-API-30 Tabla de decisión: solo el postulante puede eliminar su cuenta")
    void soloElPostulante() {
        String admin = tokenAdmin();
        SocioConSesion socio = socioListo(admin);

        assertThat(enviar("DELETE", RUTA, CONFIRMA, null).status()).isEqualTo(401);
        assertThat(enviar("DELETE", RUTA, CONFIRMA, socio.token()).status()).isEqualTo(403);
        assertThat(enviar("DELETE", RUTA, CONFIRMA, admin).status()).isEqualTo(403);
        assertThat(login("SOCIO", socio.cedula(), CLAVE_VALIDA).status()).isEqualTo(200);
        assertThat(login("ADMIN", ADMIN_EMAIL, ADMIN_PASSWORD).status()).isEqualTo(200);
    }

    @Test
    @DisplayName("CN-API-31 Al registrarse, el postulante recibe la notificación de bienvenida")
    void bienvenida() {
        String token = registrarPostulante(unico("bienvenida") + "@example.test");

        JsonNode notificaciones = enviar("GET", "/postulante/notificaciones", null, token).cuerpo();
        assertThat(notificaciones).hasSize(1);
        assertThat(notificaciones.get(0).get("titulo").asText()).contains("bienvenida");
        assertThat(notificaciones.get(0).get("leida").asBoolean()).isFalse();
    }
}
