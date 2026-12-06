package uy.ccisj.api.oferta;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Reglas de avance de una postulación: avanza, nunca vuelve atrás y los estados finales no cambian. */
class EstadoPostulacionTest {

    @ParameterizedTest(name = "desde {0} puede pasar a {1}")
    @CsvSource(delimiter = '|', value = {
        "RECIBIDA     | RECIBIDA,REVISADA,DESCARTADA",
        "REVISADA     | REVISADA,CONTACTADA,SELECCIONADA,DESCARTADA",
        "CONTACTADA   | CONTACTADA,SELECCIONADA,DESCARTADA",
        "SELECCIONADA | SELECCIONADA",
        "DESCARTADA   | DESCARTADA",
    })
    void matrizDeTransiciones(EstadoPostulacion desde, String permitidos) {
        List<EstadoPostulacion> esperados = Arrays.stream(permitidos.split(",")).map(EstadoPostulacion::valueOf).toList();
        List<EstadoPostulacion> reales = Arrays.stream(EstadoPostulacion.values()).filter(desde::puedePasarA).toList();
        assertEquals(esperados, reales);
    }

    @Test
    void etiquetasQueVenElPostulanteYElSocio() {
        assertEquals(List.of("Recibida", "Revisada", "Contactada", "Seleccionada", "Descartada"),
                Arrays.stream(EstadoPostulacion.values()).map(EstadoPostulacion::etiqueta).toList());
    }
}
