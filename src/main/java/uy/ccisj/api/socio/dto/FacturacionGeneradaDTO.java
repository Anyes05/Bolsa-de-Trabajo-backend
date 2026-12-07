package uy.ccisj.api.socio.dto;

import java.time.LocalDate;

/**
 * Resultado de facturar un período. {@code sociosActivos} cuenta a los socios activos al cierre de ese mes
 * (fecha de alta y último reingreso a más tardar el último día); {@code cuotasExistentes} son los que ya tenían la cuota.
 */
public record FacturacionGeneradaDTO(
        LocalDate periodo,
        Long tarifaId,
        int sociosActivos,
        int cuotasGeneradas,
        int cuotasExistentes) {
}