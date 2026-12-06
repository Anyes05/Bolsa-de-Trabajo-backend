package uy.ccisj.api.socio.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * Reintegro programado o pendiente de facturar. {@code tipo}, {@code unico} y
 * {@code periodo} son informativos: el servidor los ignora al actualizar.
 */
public record ReintegroProgramadoDTO(
        Long id,
        @NotBlank @Size(max = 200) String concepto,
        @NotNull @DecimalMin("0.01") @Digits(integer = 10, fraction = 2) BigDecimal monto,
        boolean activo,
        String tipo,
        boolean unico,
        LocalDate periodo) {

    public ReintegroProgramadoDTO(Long id, String concepto, BigDecimal monto, boolean activo) {
        this(id, concepto, monto, activo, "RECURRENTE", false, null);
    }
}
