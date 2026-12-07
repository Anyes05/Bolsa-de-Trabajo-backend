package uy.ccisj.api.cajanegra;

import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** CN-API-34 a CN-API-37: facturación automática de cuotas (RF-10) e importación del padrón de socios (RF-07). */
@DisplayName("Caja negra API — facturación e importación del padrón")
// La condición va en cada clase: JUnit no hereda @EnabledIfSystemProperty desde la clase base abstracta.
@EnabledIfSystemProperty(named = "testJdbcUrl", matches = ".+")
class ProcesosDeCajaCajaNegraTest extends ApiCajaNegraBase {

    private static final String XLSX = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";

    @Test
    @DisplayName("CN-API-34 Facturar dos veces el mismo período no duplica cuotas")
    void facturacionNoDuplicaCuotas() {
        String admin = tokenAdmin();
        // Un año pasado propio de esta prueba (solo se facturan meses que ya terminaron), con un socio
        // que ya lo era entonces: así la tarifa y el período no dependen de otras pruebas.
        socioConAlta(admin, "2021-06-01");
        Map<String, Object> tarifa = Map.of("anio", 2022, "montoBase", 500, "diaVencimiento", 10);
        assertThat(enviar("PUT", "/admin/tarifas", tarifa, admin).status()).isEqualTo(200);
        Map<String, Object> periodo = Map.of("periodo", "2022-03-01");

        Respuesta primera = enviar("POST", "/admin/tarifas/facturacion", periodo, admin);
        assertThat(primera.status()).isEqualTo(201);
        int activos = primera.cuerpo().get("sociosActivos").asInt();
        assertThat(activos).isPositive();
        assertThat(primera.cuerpo().get("cuotasGeneradas").asInt() + primera.cuerpo().get("cuotasExistentes").asInt())
                .isEqualTo(activos);

        // Transición de estados: el período ya facturado queda igual si la tarea vuelve a ejecutarse.
        Respuesta segunda = enviar("POST", "/admin/tarifas/facturacion", periodo, admin);
        assertThat(segunda.status()).isEqualTo(201);
        assertThat(segunda.cuerpo().get("cuotasGeneradas").asInt()).isZero();
        assertThat(segunda.cuerpo().get("cuotasExistentes").asInt()).isEqualTo(activos);
    }

    @Test
    @DisplayName("CN-API-36 La facturación del mes anterior no cobra a un socio dado de alta o reactivado este mes")
    void facturacionNoCobraMesesAnterioresAlAltaNiAlReingreso() {
        String admin = tokenAdmin();
        LocalDate hoy = LocalDate.now(ZoneId.of("America/Montevideo"));
        LocalDate mesAnterior = hoy.withDayOfMonth(1).minusMonths(1);
        // Si otra prueba ya facturó ese año, la tarifa existe con cuotas: el cambio da 409 y la tarifa sirve igual.
        Map<String, Object> tarifa = Map.of("anio", mesAnterior.getYear(), "montoBase", 500, "diaVencimiento", 10);
        assertThat(enviar("PUT", "/admin/tarifas", tarifa, admin).status()).isIn(200, 409);
        long antiguo = socioConAlta(admin, "2025-05-01");
        long nuevo = socioConAlta(admin, null); // sin fecha: el alta queda con la de hoy
        long reactivado = socioConAlta(admin, "2025-05-01");
        Map<String, Object> periodo = Map.of("periodo", mesAnterior.toString());

        // Transición de estados: baja → corrida del día 1 (no le cobra) → reingreso hoy → la corrida diaria repite el mes.
        assertThat(enviar("DELETE", "/admin/socios/" + reactivado, null, admin).status()).isIn(200, 204);
        assertThat(enviar("POST", "/admin/tarifas/facturacion", periodo, admin).status()).isEqualTo(201);
        assertThat(enviar("POST", "/admin/socios/" + reactivado + "/activar", Map.of("fecha", hoy.toString()), admin)
                .status()).isEqualTo(200);
        assertThat(enviar("POST", "/admin/tarifas/facturacion", periodo, admin).status()).isEqualTo(201);

        assertThat(periodosConCuota(admin, antiguo)).containsExactly(mesAnterior.toString());
        assertThat(periodosConCuota(admin, nuevo)).isEmpty();
        assertThat(periodosConCuota(admin, reactivado)).isEmpty();
    }

    @Test
    @DisplayName("CN-API-37 Solo se factura un mes que ya terminó: el mes en curso y uno futuro dan 400 y no crean cuotas")
    void facturacionSoloDeMesesVencidos() {
        String admin = tokenAdmin();
        LocalDate mesActual = LocalDate.now(ZoneId.of("America/Montevideo")).withDayOfMonth(1);
        LocalDate mesAnterior = mesActual.minusMonths(1);
        Map<String, Object> tarifa = Map.of("anio", mesAnterior.getYear(), "montoBase", 500, "diaVencimiento", 10);
        assertThat(enviar("PUT", "/admin/tarifas", tarifa, admin).status()).isIn(200, 409);
        long socio = socioConAlta(admin, "2025-05-01");

        // Valores límite: el último mes que ya terminó se factura; el mes en curso (hasta su último día) y el siguiente no.
        for (LocalDate pedido : List.of(mesActual, mesActual.plusMonths(1).minusDays(1), mesActual.plusMonths(1))) {
            Respuesta rechazo = enviar("POST", "/admin/tarifas/facturacion", Map.of("periodo", pedido.toString()), admin);
            assertThat(rechazo.status()).as("periodo %s", pedido).isEqualTo(400);
            assertThat(rechazo.texto("detail")).contains("meses que ya terminaron");
        }
        assertThat(periodosConCuota(admin, socio)).isEmpty();
        assertThat(enviar("POST", "/admin/tarifas/facturacion", Map.of("periodo", mesAnterior.toString()), admin).status())
                .isEqualTo(201);
        assertThat(periodosConCuota(admin, socio)).containsExactly(mesAnterior.toString());
    }

    private long socioConAlta(String admin, String fechaAlta) {
        Map<String, Object> socio = socioValido(admin, bpsUnico());
        if (fechaAlta != null) socio.put("fechaAlta", fechaAlta);
        Respuesta alta = enviar("POST", "/admin/socios", socio, admin);
        assertThat(alta.status()).isEqualTo(201);
        return alta.cuerpo().get("id").asLong();
    }

    /** Períodos de las cuotas del socio, leídos del historial de caja que ve el admin. */
    private List<String> periodosConCuota(String admin, long socioId) {
        Respuesta historial = enviar("GET", "/admin/caja/socios/" + socioId + "/historial", null, admin);
        assertThat(historial.status()).isEqualTo(200);
        List<String> periodos = new ArrayList<>();
        historial.cuerpo().get("movimientos").forEach(movimiento -> {
            if ("CUOTA".equals(movimiento.get("tipo").asText())) periodos.add(movimiento.get("fecha").asText());
        });
        return periodos;
    }

    @Test
    @DisplayName("CN-API-35 Importación del padrón: la vista previa no crea socios y omite filas repetidas o sin razón social")
    void importacionDelPadron() throws IOException {
        String admin = tokenAdmin();
        String bps = bpsUnico();
        String rut = "21" + bps + "0";
        byte[] excel = padron(List.of(
                List.of("Importada " + unico("cn"), rut, bps, unico("padron") + "@example.test"),
                List.of("Repetida " + unico("cn"), "", bps, ""),
                List.of("", "", "", unico("sinrazon") + "@example.test")));

        // Particiones de equivalencia: una fila válida, una con el BPS repetido en el Excel y una sin razón social.
        Respuesta vista = subirArchivo("/admin/socios/importacion/preview", admin, "padron.xlsx", XLSX, excel, Map.of());
        assertThat(vista.status()).isEqualTo(200);
        assertThat(vista.cuerpo().at("/resumen/importables").asInt()).isEqualTo(1);
        assertThat(vista.cuerpo().at("/resumen/duplicados").asInt()).isEqualTo(1);
        assertThat(vista.cuerpo().at("/resumen/errores").asInt()).isEqualTo(1);
        assertThat(vista.cuerpo().at("/resumen/creados").asInt()).isZero();

        Respuesta importacion = subirArchivo("/admin/socios/importacion", admin, "padron.xlsx", XLSX, excel, Map.of());
        assertThat(importacion.status()).isEqualTo(200);
        assertThat(importacion.cuerpo().at("/resumen/creados").asInt()).isEqualTo(1);
        assertThat(importacion.cuerpo().get("omitidas")).hasSize(2);

        // Volver a importar el mismo archivo no crea el socio otra vez: su BPS ya existe.
        Respuesta repetida = subirArchivo("/admin/socios/importacion", admin, "padron.xlsx", XLSX, excel, Map.of());
        assertThat(repetida.cuerpo().at("/resumen/creados").asInt()).isZero();
        assertThat(repetida.cuerpo().at("/resumen/duplicados").asInt()).isEqualTo(2);
    }

    private static byte[] padron(List<List<String>> filas) throws IOException {
        try (XSSFWorkbook libro = new XSSFWorkbook(); ByteArrayOutputStream salida = new ByteArrayOutputStream()) {
            Sheet hoja = libro.createSheet("Padrón");
            Row encabezado = hoja.createRow(0);
            String[] columnas = {"Razón social", "RUT", "BPS", "Mail"};
            for (int i = 0; i < columnas.length; i++) {
                encabezado.createCell(i).setCellValue(columnas[i]);
            }
            for (int f = 0; f < filas.size(); f++) {
                Row fila = hoja.createRow(f + 1);
                for (int c = 0; c < filas.get(f).size(); c++) {
                    fila.createCell(c).setCellValue(filas.get(f).get(c));
                }
            }
            libro.write(salida);
            return salida.toByteArray();
        }
    }
}
