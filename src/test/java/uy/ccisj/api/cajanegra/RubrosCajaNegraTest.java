package uy.ccisj.api.cajanegra;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

/** CN-API-38: catálogo de rubros (RF-12 del informe, CS17). */
@DisplayName("Caja negra API — catálogo de rubros (RF-12)")
// La condición va en cada clase: JUnit no hereda @EnabledIfSystemProperty desde la clase base abstracta.
@EnabledIfSystemProperty(named = "testJdbcUrl", matches = ".+")
class RubrosCajaNegraTest extends ApiCajaNegraBase {

    @Test
    @DisplayName("CN-API-38 Un rubro no puede repetir otro aunque cambien tildes, mayúsculas o espacios")
    void rubroRepetidoAunqueCambienTildes() {
        String admin = tokenAdmin();
        String sufijo = unico("");
        String original = "Construcción " + sufijo;
        Respuesta alta = crear(admin, original);
        assertThat(alta.status()).isEqualTo(201);
        long id = alta.cuerpo().get("id").asLong();

        // Particiones inválidas: el mismo nombre sin tilde, en mayúsculas o con espacios de más.
        for (String variante : new String[] {"Construccion " + sufijo, original.toUpperCase(), "  construcción   " + sufijo + " "}) {
            Respuesta repetido = crear(admin, variante);
            assertThat(repetido.status()).as(variante).isEqualTo(409);
            assertThat(repetido.texto("detail")).isEqualTo("Ya existe el rubro «" + original + "»");
        }

        // Partición válida: un nombre distinto se crea; renombrarlo como variante del primero no se puede,
        // pero sí corregirle la tilde a su propio nombre.
        Respuesta otro = crear(admin, "Construcción liviana " + sufijo);
        assertThat(otro.status()).isEqualTo(201);
        long otroId = otro.cuerpo().get("id").asLong();
        assertThat(renombrar(admin, otroId, "Construccion " + sufijo).status()).isEqualTo(409);
        Respuesta corregido = renombrar(admin, otroId, "Construccion liviana " + sufijo);
        assertThat(corregido.status()).isEqualTo(200);
        assertThat(corregido.texto("nombreRubro")).isEqualTo("Construccion liviana " + sufijo);

        // Un rubro desactivado también cuenta: el mensaje pide reactivarlo en lugar de crear otro.
        assertThat(enviar("PUT", "/admin/rubros/" + id + "/activo", Map.of("activo", false), admin).status()).isEqualTo(200);
        Respuesta desactivado = crear(admin, "construccion " + sufijo);
        assertThat(desactivado.status()).isEqualTo(409);
        assertThat(desactivado.texto("detail")).isEqualTo(
                "Ya existe el rubro «" + original + "», pero está desactivado: reactivalo en lugar de crear otro");
    }

    private Respuesta crear(String admin, String nombre) {
        return enviar("POST", "/admin/rubros", Map.of("nombreRubro", nombre), admin);
    }

    private Respuesta renombrar(String admin, long id, String nombre) {
        return enviar("PUT", "/admin/rubros/" + id, Map.of("nombreRubro", nombre), admin);
    }
}
