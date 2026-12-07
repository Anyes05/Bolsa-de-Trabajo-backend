package uy.ccisj.api.socio;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import uy.ccisj.api.domain.EstadoMorosidad;
import uy.ccisj.api.socio.dto.FacturacionGeneradaDTO;
import uy.ccisj.api.socio.dto.GenerarFacturacionDTO;
import uy.ccisj.api.socio.dto.GuardarTarifaDTO;
import uy.ccisj.api.socio.dto.TarifaDTO;

@Service
public class TarifaService {
    private final TarifaRepository tarifaRepository;
    private final CuotaRepository cuotaRepository;
    private final SocioRepository socioRepository;
    private final CajaService cajaService;
    private final SocioSubscriptionHistory subscriptionHistory;

    public TarifaService(
            TarifaRepository tarifaRepository,
            CuotaRepository cuotaRepository,
            SocioRepository socioRepository,
            CajaService cajaService,
            SocioSubscriptionHistory subscriptionHistory) {
        this.tarifaRepository = tarifaRepository;
        this.cuotaRepository = cuotaRepository;
        this.socioRepository = socioRepository;
        this.cajaService = cajaService;
        this.subscriptionHistory = subscriptionHistory;
    }

    @Transactional(readOnly = true)
    public List<TarifaDTO> listar() {
        return tarifaRepository.findAllByOrderByAnioDesc().stream().map(this::toDto).toList();
    }

    @Transactional
    public TarifaDTO guardar(GuardarTarifaDTO dto) {
        Tarifa tarifa = tarifaRepository.findByAnio(dto.anio()).orElse(null);
        if (tarifa != null && cuotaRepository.existsByTarifaId(tarifa.getId())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "La tarifa no se puede modificar porque ya tiene cuotas emitidas");
        }
        if (tarifa == null) {
            tarifa = new Tarifa(dto.anio(), dto.montoBase(), dto.diaVencimiento());
        } else {
            tarifa.setMontoBase(dto.montoBase());
            tarifa.setDiaVencimiento(dto.diaVencimiento());
        }
        return toDto(tarifaRepository.save(tarifa));
    }

    @Transactional
    public FacturacionGeneradaDTO generarFacturacion(GenerarFacturacionDTO dto) {
        LocalDate periodo = primerDiaDelMes(dto.periodo());
        // CS32a: el CCISJ cobra a mes vencido (la cuota de noviembre se genera el 1 de diciembre).
        // La tarea diaria siempre factura el mes anterior; esto frena al endpoint del admin.
        if (!periodo.isBefore(primerDiaDelMes(subscriptionHistory.today()))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Solo se pueden facturar meses que ya terminaron: la cuota de cada mes se genera a partir del 1° del mes siguiente");
        }
        cajaService.iniciarRegistro("Facturación del período " + dto.periodo());
        Tarifa tarifa = tarifaRepository.findByAnio(periodo.getYear())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND,
                "Primero debe definir la tarifa anual para el año seleccionado"));
        List<Socio> sociosActivos = socioRepository.findAllByOrderByRazonSocialAsc().stream()
                .filter(socio -> socio.getEstadoMorosidad() != EstadoMorosidad.INACTIVO)
                .toList();
        // Solo se cobra el mes a quien ya era socio activo al cierre: ni los meses anteriores a la
        // fecha de alta ni los meses de baja anteriores a un reingreso (CS9: sin cuotas retroactivas).
        // La corrida diaria vuelve a facturar el mes anterior, así que sin este filtro un alta o un
        // reingreso de hoy recibiría la cuota de un mes en el que no era socio activo.
        LocalDate cierre = periodo.plusMonths(1).minusDays(1);
        Map<Long, LocalDate> reingresos = subscriptionHistory.lastReentries();
        List<Socio> sociosDelPeriodo = sociosActivos.stream()
                .filter(socio -> vigenteAlCierre(socio, reingresos.get(socio.getId()), cierre))
                .toList();
        List<Cuota> cuotasNuevas = sociosDelPeriodo.stream()
                .filter(socio -> !cuotaRepository.existsBySocioIdAndPeriodo(socio.getId(), periodo))
                .map(socio -> crearCuota(socio, tarifa, periodo))
                .toList();

        cuotaRepository.saveAll(cuotasNuevas);
        cuotaRepository.flush();
        // Los reintegros siguen la misma regla que la cuota; la morosidad se recalcula a todos los activos.
        sociosDelPeriodo.forEach(socio -> cajaService.generarReintegros(socio, periodo));
        sociosActivos.forEach(cajaService::actualizarMorosidad);

        return new FacturacionGeneradaDTO(periodo, tarifa.getId(), sociosDelPeriodo.size(), cuotasNuevas.size(),
                sociosDelPeriodo.size() - cuotasNuevas.size());
    }

    /** La suscripción vigente (fecha de alta o último reingreso) empezó a más tardar el último día del período. */
    private static boolean vigenteAlCierre(Socio socio, LocalDate ultimoReingreso, LocalDate cierre) {
        return !socio.getFechaAlta().isAfter(cierre)
                && (ultimoReingreso == null || !ultimoReingreso.isAfter(cierre));
    }

    private Cuota crearCuota(Socio socio, Tarifa tarifa, LocalDate periodo) {
        Cuota cuota = new Cuota(socio, periodo, tarifa.getMontoBase(), SaldoCuenta.vencimiento(periodo));
        cuota.setTarifa(tarifa);
        // RF-02: si el socio tiene timbre recurrente en la cuota anterior, se arrastra.
        cuotaRepository.findFirstBySocioIdOrderByPeriodoDesc(socio.getId())
                .filter(Cuota::isTimbreRecurrente)
                .filter(anterior -> anterior.getMontoTimbre() != null
                        && anterior.getMontoTimbre().signum() > 0)
                .ifPresent(anterior -> {
                    cuota.setMontoTimbre(anterior.getMontoTimbre());
                    cuota.setTimbreRecurrente(true);
                });
        return cuota;
    }

    private TarifaDTO toDto(Tarifa tarifa) {
        return new TarifaDTO(tarifa.getId(), tarifa.getAnio(), tarifa.getMontoBase(), tarifa.getDiaVencimiento(), tarifa.getCreatedAt());
    }

    private LocalDate primerDiaDelMes(LocalDate fecha) {
        return fecha.withDayOfMonth(1);
    }
}