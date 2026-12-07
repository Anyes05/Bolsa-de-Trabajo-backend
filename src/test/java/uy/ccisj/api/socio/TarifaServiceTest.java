package uy.ccisj.api.socio;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import uy.ccisj.api.domain.EstadoMorosidad;
import uy.ccisj.api.socio.dto.GenerarFacturacionDTO;
import uy.ccisj.api.socio.dto.GuardarTarifaDTO;

class TarifaServiceTest {
    private final TarifaRepository tarifas = mock(TarifaRepository.class);
    private final CuotaRepository cuotas = mock(CuotaRepository.class);
    private final SocioRepository socios = mock(SocioRepository.class);
    private final CajaService caja = mock(CajaService.class);
    private final SocioSubscriptionHistory historial = mock(SocioSubscriptionHistory.class);
    private TarifaService service;

    @BeforeEach
    void setUp() {
        service = new TarifaService(tarifas, cuotas, socios, caja, historial);
        when(historial.today()).thenReturn(LocalDate.of(2026, 12, 7));
    }

    @Test
    void rechazaFacturarElMesEnCursoOUnoFuturoSinTocarNada() {
        // CS32a: se cobra a mes vencido. Hoy es 07/12/2026: noviembre ya terminó, diciembre no.
        when(tarifas.findByAnio(any(Integer.class))).thenReturn(Optional.of(new Tarifa(2026, new BigDecimal("1500.00"), 10)));

        for (LocalDate pedido : List.of(LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 7),
                LocalDate.of(2026, 12, 31), LocalDate.of(2027, 1, 1))) {
            ResponseStatusException error = assertThrows(ResponseStatusException.class,
                    () -> service.generarFacturacion(new GenerarFacturacionDTO(pedido)));
            assertEquals(HttpStatus.BAD_REQUEST, error.getStatusCode());
            assertEquals("Solo se pueden facturar meses que ya terminaron: la cuota de cada mes se genera a partir del 1° del mes siguiente",
                    error.getReason());
        }
        verify(caja, never()).iniciarRegistro(any());
        verify(socios, never()).findAllByOrderByRazonSocialAsc();
        verify(cuotas, never()).saveAll(any());
    }

    @Test
    void listaYGuardaNuevaTarifa() {
        Tarifa existing = new Tarifa(2025, new BigDecimal("1200.00"), 10);
        when(tarifas.findAllByOrderByAnioDesc()).thenReturn(List.of(existing));
        when(tarifas.findByAnio(2026)).thenReturn(Optional.empty());
        when(tarifas.save(any(Tarifa.class))).thenAnswer(invocation -> invocation.getArgument(0));

        assertEquals(2025, service.listar().get(0).anio());
        var saved = service.guardar(new GuardarTarifaDTO(2026, new BigDecimal("1500.00"), 15));
        assertEquals(2026, saved.anio());
        assertEquals(new BigDecimal("1500.00"), saved.montoBase());
        assertEquals(15, saved.diaVencimiento());
    }

    @Test
    void actualizaTarifaSinCuotasYProtegeLaYaFacturada() {
        Tarifa tarifa = new Tarifa(2026, new BigDecimal("1000.00"), 10);
        when(tarifas.findByAnio(2026)).thenReturn(Optional.of(tarifa));
        when(tarifas.save(tarifa)).thenReturn(tarifa);

        var updated = service.guardar(new GuardarTarifaDTO(2026, new BigDecimal("1700.00"), 20));
        assertEquals(new BigDecimal("1700.00"), updated.montoBase());
        assertEquals(20, updated.diaVencimiento());

        when(cuotas.existsByTarifaId(tarifa.getId())).thenReturn(true);
        assertStatus(HttpStatus.CONFLICT, () -> service.guardar(
                new GuardarTarifaDTO(2026, new BigDecimal("1800.00"), 25)));
    }

    @Test
    void facturacionRequiereTarifaDelAnio() {
        LocalDate period = LocalDate.of(2026, 11, 21);

        assertStatus(HttpStatus.NOT_FOUND,
                () -> service.generarFacturacion(new GenerarFacturacionDTO(period)));
        verify(caja).iniciarRegistro("Facturación del período " + period);
    }

    @Test
    void facturaSoloSociosActivosSinCuotaPreviaYActualizaCaja() {
        LocalDate requested = LocalDate.of(2026, 11, 21);
        LocalDate period = LocalDate.of(2026, 11, 1);
        Tarifa tarifa = new Tarifa(2026, new BigDecimal("1500.00"), 10);
        Socio nuevo = socio(1L, EstadoMorosidad.AL_DIA);
        Socio existente = socio(2L, EstadoMorosidad.MOROSO);
        Socio inactivo = socio(3L, EstadoMorosidad.INACTIVO);
        Cuota anterior = mock(Cuota.class);
        when(anterior.isTimbreRecurrente()).thenReturn(true);
        when(anterior.getMontoTimbre()).thenReturn(new BigDecimal("250.00"));
        when(tarifas.findByAnio(2026)).thenReturn(Optional.of(tarifa));
        when(socios.findAllByOrderByRazonSocialAsc()).thenReturn(List.of(nuevo, existente, inactivo));
        when(cuotas.existsBySocioIdAndPeriodo(1L, period)).thenReturn(false);
        when(cuotas.existsBySocioIdAndPeriodo(2L, period)).thenReturn(true);
        when(cuotas.findFirstBySocioIdOrderByPeriodoDesc(1L)).thenReturn(Optional.of(anterior));

        var result = service.generarFacturacion(new GenerarFacturacionDTO(requested));

        assertEquals(period, result.periodo());
        assertEquals(2, result.sociosActivos());
        assertEquals(1, result.cuotasGeneradas());
        assertEquals(1, result.cuotasExistentes());
        verify(cuotas).saveAll(any());
        verify(cuotas).flush();
        verify(caja).generarReintegros(nuevo, period);
        verify(caja).generarReintegros(existente, period);
        verify(caja).actualizarMorosidad(nuevo);
        verify(caja).actualizarMorosidad(existente);
    }

    @Test
    void soloFacturaElMesSiElAltaYElUltimoReingresoSonHastaElCierre() {
        // Regla del CCISJ y CS9 (sin cuotas retroactivas): no se cobra un mes anterior a la fecha de alta
        // ni un mes en que el socio estaba de baja antes de reingresar. El mes del alta o del reingreso sí.
        LocalDate period = LocalDate.of(2026, 11, 1);
        when(tarifas.findByAnio(2026)).thenReturn(Optional.of(new Tarifa(2026, new BigDecimal("1500.00"), 10)));
        Socio antiguo = socio(1L, EstadoMorosidad.AL_DIA);
        Socio altaUltimoDia = socio(2L, EstadoMorosidad.AL_DIA, LocalDate.of(2026, 11, 30));
        Socio altaMesSiguiente = socio(3L, EstadoMorosidad.AL_DIA, LocalDate.of(2026, 12, 1));
        Socio reingresoEnElMes = socio(4L, EstadoMorosidad.AL_DIA);
        Socio reingresoMesSiguiente = socio(5L, EstadoMorosidad.MOROSO);
        Socio reingresoViejo = socio(6L, EstadoMorosidad.AL_DIA);
        when(socios.findAllByOrderByRazonSocialAsc()).thenReturn(List.of(antiguo, altaUltimoDia, altaMesSiguiente,
                reingresoEnElMes, reingresoMesSiguiente, reingresoViejo));
        when(historial.lastReentries()).thenReturn(Map.of(4L, LocalDate.of(2026, 11, 20),
                5L, LocalDate.of(2026, 12, 7), 6L, LocalDate.of(2025, 3, 10)));

        var result = service.generarFacturacion(new GenerarFacturacionDTO(period));

        assertEquals(4, result.sociosActivos());
        assertEquals(4, result.cuotasGeneradas());
        assertEquals(0, result.cuotasExistentes());
        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<Cuota>> guardadas = ArgumentCaptor.forClass(List.class);
        verify(cuotas).saveAll(guardadas.capture());
        assertEquals(List.of(1L, 2L, 4L, 6L), guardadas.getValue().stream().map(c -> c.getSocio().getId()).toList());
        // Los reintegros del mes siguen la misma regla; la morosidad se recalcula a todos los activos.
        verify(caja, never()).generarReintegros(eq(altaMesSiguiente), any());
        verify(caja, never()).generarReintegros(eq(reingresoMesSiguiente), any());
        verify(caja).generarReintegros(reingresoEnElMes, period);
        verify(caja).actualizarMorosidad(altaMesSiguiente);
        verify(caja).actualizarMorosidad(reingresoMesSiguiente);
    }

    private Socio socio(Long id, EstadoMorosidad status) {
        return socio(id, status, LocalDate.of(2020, 1, 1));
    }

    private Socio socio(Long id, EstadoMorosidad status, LocalDate fechaAlta) {
        Socio socio = mock(Socio.class);
        when(socio.getId()).thenReturn(id);
        when(socio.getEstadoMorosidad()).thenReturn(status);
        when(socio.getFechaAlta()).thenReturn(fechaAlta);
        return socio;
    }

    private void assertStatus(HttpStatus expected, Runnable action) {
        ResponseStatusException error = assertThrows(ResponseStatusException.class, action::run);
        assertEquals(expected, error.getStatusCode());
    }
}
