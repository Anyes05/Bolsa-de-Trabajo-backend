package uy.ccisj.api.socio;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import uy.ccisj.api.common.ListQuery;
import uy.ccisj.api.common.PageResponse;
import uy.ccisj.api.domain.EstadoCuota;
import uy.ccisj.api.domain.EstadoMorosidad;
import uy.ccisj.api.socio.dto.CajaResumenDTO;
import uy.ccisj.api.socio.dto.CuentaCajaDTO;
import uy.ccisj.api.socio.dto.HistorialCajaDTO;
import uy.ccisj.api.socio.dto.MovimientoCajaDTO;
import uy.ccisj.api.socio.dto.RegistrarCobroDTO;
import uy.ccisj.api.socio.dto.RegistrarReintegroDTO;
import uy.ccisj.api.socio.dto.ReintegroProgramadoDTO;

@Service
public class CajaService {
    private final SocioRepository socioRepository;
    private final CuotaRepository cuotaRepository;
    private final PagoRepository pagoRepository;
    private final ReintegroRepository reintegroRepository;
    private final ReintegroProgramadoRepository reintegroProgramadoRepository;
    private final EntityManager entityManager;

    public CajaService(
            SocioRepository socioRepository,
            CuotaRepository cuotaRepository,
            PagoRepository pagoRepository,
            ReintegroRepository reintegroRepository,
            ReintegroProgramadoRepository reintegroProgramadoRepository,
            EntityManager entityManager) {
        this.socioRepository = socioRepository;
        this.cuotaRepository = cuotaRepository;
        this.pagoRepository = pagoRepository;
        this.reintegroRepository = reintegroRepository;
        this.reintegroProgramadoRepository = reintegroProgramadoRepository;
        this.entityManager = entityManager;
    }

    /** Filtros de la tabla de Caja. DEUDA = deuda vencida mayor a cero, sin importar el estado. */
    public enum FiltroCaja { TODOS, DEUDA, AL_DIA, MOROSO, INACTIVO }

    /** Solo métricas; las cuentas se piden paginadas con {@link #listarCuentas}. */
    @Transactional(readOnly = true)
    public CajaResumenDTO getResumen() {
        List<CuentaCajaDTO> cuentas = socioRepository.findAllByOrderByRazonSocialAsc().stream()
                .map(this::toCuenta)
                .toList();
        return new CajaResumenDTO(
                cuentas.size(),
                cuentas.stream().filter(cuenta -> cuenta.estadoMorosidad() == EstadoMorosidad.AL_DIA).count(),
                cuentas.stream().filter(cuenta -> cuenta.deudaVencida().signum() > 0).count(),
                cuentas.stream().filter(cuenta -> cuenta.estadoMorosidad() == EstadoMorosidad.INACTIVO).count());
    }

    /**
     * Búsqueda, filtro y paginación del listado de Caja en el servidor.
     * Saldo y estado se calculan desde el historial; la búsqueda de texto se aplica antes,
     * sobre la entidad, para no calcular saldos de socios que no coinciden.
     */
    @Transactional(readOnly = true)
    public PageResponse<CuentaCajaDTO> listarCuentas(ListQuery query, FiltroCaja filtro) {
        FiltroCaja efectivo = filtro == null ? FiltroCaja.TODOS : filtro;
        return query.paginate(cuentasFiltradas(query, cuenta -> coincideFiltro(cuenta, efectivo)));
    }

    /** Cuentas para exportar a Excel: filtradas en servidor por estados y búsqueda, sin paginar. */
    @Transactional(readOnly = true)
    public List<CuentaCajaDTO> cuentasParaExportar(ListQuery query, Set<EstadoMorosidad> estados) {
        if (estados == null || estados.isEmpty()) return List.of();
        return cuentasFiltradas(query, cuenta -> estados.contains(cuenta.estadoMorosidad()));
    }

    private List<CuentaCajaDTO> cuentasFiltradas(ListQuery query, Predicate<CuentaCajaDTO> filtro) {
        return socioRepository.findAllByOrderByRazonSocialAsc().stream()
                .filter(socio -> query.matches(socio.getRazonSocial(), socio.getRut(), cedulaSocio(socio),
                        identificadorSocio(socio), socio.getRubro() == null ? null : socio.getRubro().getNombreRubro(),
                        socio.getTelefono()))
                .map(this::toCuenta)
                .filter(filtro)
                .toList();
    }

    static boolean coincideFiltro(CuentaCajaDTO cuenta, FiltroCaja filtro) {
        return switch (filtro) {
            case TODOS -> true;
            case DEUDA -> cuenta.deudaVencida().signum() > 0;
            case AL_DIA -> cuenta.estadoMorosidad() == EstadoMorosidad.AL_DIA;
            case MOROSO -> cuenta.estadoMorosidad() == EstadoMorosidad.MOROSO;
            case INACTIVO -> cuenta.estadoMorosidad() == EstadoMorosidad.INACTIVO;
        };
    }

    @Transactional(readOnly = true)
    public HistorialCajaDTO getHistorial(Long socioId) {
        Socio socio = findSocio(socioId, false);
        List<MovimientoCajaDTO> registros = listarHistorial(socioId);
        SaldoCuenta.Resultado resultado = calcularSaldo(registros);
        BigDecimal saldo = BigDecimal.ZERO;
        List<MovimientoCajaDTO> historial = new ArrayList<>();
        for (MovimientoCajaDTO registro : registros) {
            BigDecimal saldoAnterior = saldo;
            BigDecimal saldoFavorUtilizado = !esPago(registro) && saldoAnterior.signum() < 0
                    ? saldoAnterior.negate().min(registro.monto()) : BigDecimal.ZERO;
            saldo = saldo.add(esPago(registro) ? registro.monto().negate() : registro.monto());
            historial.add(new MovimientoCajaDTO(
                    registro.id(),
                    registro.tipo(),
                    registro.concepto(),
                    registro.fecha(),
                    registro.fechaVencimiento(),
                    registro.monto(),
                    saldoAnterior,
                    saldo,
                    resultado.pendientes().getOrDefault(claveCargo(registro), BigDecimal.ZERO),
                    registro.metodoPago(),
                    registro.referencia(),
                    registro.observaciones(),
                    saldoFavorUtilizado,
                    registro.recurrente()));
        }
        List<ReintegroProgramadoDTO> reintegrosProgramados = reintegroProgramadoRepository
                .findBySocioIdOrderByIdAsc(socioId).stream()
                .map(this::toProgramado)
                .toList();
        return new HistorialCajaDTO(
                socioId,
                socio.getRazonSocial(),
                identificadorSocio(socio),
                socio.getRubro() == null ? null : socio.getRubro().getNombreRubro(),
                calcularEstadoMorosidad(socio, resultado),
                resultado.saldo(),
                resultado.deudaVencida(),
                historial,
                reintegrosProgramados,
                socio.getRut(),
                cedulaSocio(socio));
    }

    @Transactional
    public CuentaCajaDTO registrarCobro(RegistrarCobroDTO dto) {
        iniciarRegistro("Cobro recibido");
        Socio socio = findSocio(dto.socioId(), true);
        SaldoCuenta.Resultado resultado = calcularSaldo(listarHistorial(socio.getId()));
        if (calcularEstadoMorosidad(socio, resultado) == EstadoMorosidad.INACTIVO
                && resultado.saldo().signum() <= 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "El socio inactivo no tiene deuda pendiente para cobrar");
        }
        Pago pago = new Pago(socio, dto.montoRecibido(), LocalDate.now(), dto.metodoPago());
        pago.setNroCobranzaExterno(trimToNull(dto.nroCobranzaExterno()));
        pago.setObservaciones(trimToNull(dto.observaciones()));
        pagoRepository.saveAndFlush(pago);
        actualizarMorosidad(socio);
        return toCuenta(socio);
    }

    /**
     * Mes vencido: el reintegro no se carga en la cuenta al registrarlo. Queda pendiente
     * para el período en curso y lo emite la facturación del mes siguiente, junto a la cuota
     * de ese período (recién ahí aparece en el historial).
     */
    @Transactional
    public CuentaCajaDTO registrarReintegro(Long socioId, RegistrarReintegroDTO dto) {
        Socio socio = findSocio(socioId, true);
        validarActivo(socio);
        LocalDate periodo = periodoEnCurso();
        String concepto = dto.concepto().trim();
        reintegroProgramadoRepository.saveAndFlush(dto.recurrente()
                ? new ReintegroProgramado(socio, concepto, dto.monto(), periodo)
                : ReintegroProgramado.puntual(socio, concepto, dto.monto(), periodo));
        sincronizarTimbreCuotaVigente(socio, dto.monto(), dto.recurrente());
        return toCuenta(socio);
    }

    /**
     * Si el reintegro es recurrente, deja marcado el timbre en la cuota vigente
     * para que la próxima facturación lo arrastre (RF-02).
     */
    private void sincronizarTimbreCuotaVigente(Socio socio, BigDecimal monto, boolean recurrente) {
        if (!recurrente) {
            return;
        }
        cuotaRepository.findFirstBySocioIdOrderByPeriodoDesc(socio.getId()).ifPresent(cuota -> {
            cuota.setMontoTimbre(monto);
            cuota.setTimbreRecurrente(true);
        });
    }

    /**
     * Recurrente: deja de generarse desde el próximo mes; el cargo del mes en curso queda
     * pendiente y se emite con la próxima facturación. Pendiente único: se cancela antes de
     * emitirse (nunca llegó a la cuenta, así que no hay movimiento contable que conservar).
     */
    @Transactional
    public void eliminarProgramado(Long socioId, Long reintegroId) {
        Socio socio = findSocio(socioId, true);
        ReintegroProgramado programado = findProgramado(socioId, reintegroId);
        if (programado.isRecurrenteMensual()) {
            conservarReintegroDelMes(socio, programado);
        }
        reintegroProgramadoRepository.delete(programado);
    }

    private ReintegroProgramado findProgramado(Long socioId, Long reintegroId) {
        return reintegroProgramadoRepository.findById(reintegroId)
                .filter(registro -> registro.getSocio().getId().equals(socioId))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "El reintegro no existe"));
    }

    /**
     * Cambia un reintegro recurrente. Los cambios rigen desde el próximo mes: el cargo del mes
     * en curso se conserva con los valores anteriores como pendiente de la próxima facturación.
     */
    @Transactional
    public ReintegroProgramadoDTO actualizarProgramado(Long socioId, Long reintegroId, ReintegroProgramadoDTO dto) {
        Socio socio = findSocio(socioId, true);
        ReintegroProgramado programado = findProgramado(socioId, reintegroId);
        if (programado.isUnico()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Un reintegro pendiente de facturar no se modifica: cancelalo y registralo de nuevo");
        }
        if (dto.activo()) {
            validarActivo(socio);
        }
        String concepto = dto.concepto().trim();
        boolean sinCambios = programado.isActivo() == dto.activo()
                && programado.getConcepto().equals(concepto)
                && programado.getMonto().compareTo(dto.monto()) == 0;
        if (sinCambios) {
            return toProgramado(programado);
        }
        conservarReintegroDelMes(socio, programado);
        if (!programado.isActivo() && dto.activo()) {
            programado.setDesdePeriodo(periodoEnCurso().plusMonths(1));
        }
        programado.setConcepto(concepto);
        programado.setMonto(dto.monto());
        programado.setActivo(dto.activo());
        return toProgramado(programado);
    }

    /** Emite los reintegros del período facturado (los llama la facturación mensual). */
    @Transactional
    public void generarReintegros(Socio socio, LocalDate periodo) {
        findSocio(socio.getId(), true);
        emitirPendientes(socio.getId(), periodo, false);
    }

    /**
     * Baja del socio: no habrá más facturaciones para él, así que los reintegros únicos
     * pendientes (gastos ya incurridos) se emiten ahora para no perderlos. Los recurrentes
     * no generan el mes parcial, igual que la cuota.
     */
    @Transactional
    public void liquidarPendientesPorBaja(Socio socio) {
        iniciarRegistro("Baja del socio: se emiten reintegros pendientes de facturar");
        emitirPendientes(socio.getId(), periodoEnCurso(), true);
        actualizarMorosidad(socio);
    }

    public void iniciarRegistro(String motivo) {
        ContabilidadContext.registrar(entityManager, motivo);
    }

    private void emitirPendientes(Long socioId, LocalDate periodo, boolean soloUnicos) {
        for (ReintegroProgramado programado : reintegroProgramadoRepository.findBySocioIdOrderByIdAsc(socioId)) {
            if (soloUnicos && !programado.isUnico()) {
                continue;
            }
            generarReintegro(programado, periodo);
        }
        reintegroRepository.flush();
    }

    /**
     * Antes de cambiar o borrar un recurrente, deja el cargo del mes en curso como pendiente
     * único con los valores actuales, y corre el recurrente al mes siguiente para no duplicarlo.
     */
    private void conservarReintegroDelMes(Socio socio, ReintegroProgramado programado) {
        LocalDate periodo = periodoEnCurso();
        if (socio.getEstadoMorosidad() == EstadoMorosidad.INACTIVO
                || !debeEmitirse(programado, periodo)
                || reintegroRepository.existsByOrigen(origenProgramado(programado, periodo))) {
            return;
        }
        reintegroProgramadoRepository.save(new ReintegroProgramado(socio, programado.getConcepto(),
                programado.getMonto(), periodo, programado.getTipo(), true));
        programado.setDesdePeriodo(periodo.plusMonths(1));
    }

    private static boolean debeEmitirse(ReintegroProgramado programado, LocalDate periodo) {
        return programado.isActivo() && !periodo.isBefore(programado.getDesdePeriodo());
    }

    private void generarReintegro(ReintegroProgramado programado, LocalDate periodo) {
        if (!debeEmitirse(programado, periodo)) {
            return;
        }
        String origen = origenProgramado(programado, periodo);
        if (!reintegroRepository.existsByOrigen(origen)) {
            reintegroRepository.save(new Reintegro(programado.getSocio(), programado.getConcepto(),
                    programado.getMonto(), periodo, SaldoCuenta.vencimiento(periodo), origen, programado.getTipo()));
        }
        if (programado.isUnico()) {
            reintegroProgramadoRepository.delete(programado);
        }
    }

    /** Período (primer día del mes) en curso: lo que se carga hoy se factura el mes que viene. */
    private static LocalDate periodoEnCurso() {
        return LocalDate.now(FacturacionMensualScheduler.ZONA).withDayOfMonth(1);
    }

    @Transactional
    public void actualizarMorosidad(Socio socio) {
        SaldoCuenta.Resultado resultado = calcularSaldo(listarHistorial(socio.getId()));
        for (Cuota cuota : cuotaRepository.findBySocioIdOrderByPeriodoDesc(socio.getId())) {
            cuota.setEstado(resultado.pendientes().get("CUOTA:" + cuota.getId()).signum() == 0
                    ? EstadoCuota.PAGADO : EstadoCuota.PENDIENTE);
        }
        socio.setEstadoMorosidad(calcularEstadoMorosidad(socio, resultado));
    }

    private List<MovimientoCajaDTO> listarHistorial(Long socioId) {
        List<MovimientoCajaDTO> historial = new ArrayList<>();
        for (Cuota cuota : cuotaRepository.findBySocioIdOrderByPeriodoDesc(socioId)) {
            historial.add(new MovimientoCajaDTO(cuota.getId(), "CUOTA",
                    "Cuota " + YearMonth.from(cuota.getPeriodo()), cuota.getPeriodo(),
                    cuota.getFechaVencimiento(), cuota.getMonto(), BigDecimal.ZERO, BigDecimal.ZERO,
                    BigDecimal.ZERO, null, null, null, BigDecimal.ZERO, null));
        }
        for (Reintegro reintegro : reintegroRepository.findBySocioIdOrderByFechaAscIdAsc(socioId)) {
            historial.add(new MovimientoCajaDTO(reintegro.getId(), "REINTEGRO", reintegro.getConcepto(),
                    reintegro.getFecha(), reintegro.getFechaVencimiento(), reintegro.getMonto(),
                    BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, null, null, null, BigDecimal.ZERO,
                    reintegro.isRecurrente()));
        }
        for (Pago pago : pagoRepository.findBySocioIdOrderByFechaEmisionAscIdAsc(socioId)) {
            historial.add(new MovimientoCajaDTO(pago.getId(), "PAGO", "Pago recibido", pago.getFechaEmision(),
                    null, pago.getMontoCobrado(), BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
                    pago.getMetodoPago(), pago.getNroCobranzaExterno(), pago.getObservaciones(), BigDecimal.ZERO,
                    null));
        }
        historial.sort(Comparator.comparing(MovimientoCajaDTO::fecha)
                .thenComparingInt(registro -> switch (registro.tipo()) {
                    case "CUOTA" -> 0;
                    case "REINTEGRO" -> 1;
                    default -> 2;
                })
                .thenComparing(MovimientoCajaDTO::id));
        return historial;
    }

    private SaldoCuenta.Resultado calcularSaldo(List<MovimientoCajaDTO> registros) {
        List<SaldoCuenta.Cargo> cargos = registros.stream()
                .filter(registro -> !esPago(registro))
                .map(registro -> new SaldoCuenta.Cargo(claveCargo(registro), registro.fecha(),
                        registro.fechaVencimiento(), registro.monto()))
                .toList();
        BigDecimal totalPagos = registros.stream()
                .filter(this::esPago)
                .map(MovimientoCajaDTO::monto)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        return SaldoCuenta.calcular(cargos, totalPagos, LocalDate.now());
    }

    private boolean esPago(MovimientoCajaDTO registro) {
        return "PAGO".equals(registro.tipo());
    }

    private String claveCargo(MovimientoCajaDTO registro) {
        return registro.tipo() + ":" + registro.id();
    }

    private CuentaCajaDTO toCuenta(Socio socio) {
        SaldoCuenta.Resultado resultado = calcularSaldo(listarHistorial(socio.getId()));
        Cuota cuota = cuotaRepository.findFirstBySocioIdOrderByPeriodoDesc(socio.getId()).orElse(null);
        List<ReintegroProgramado> programadosActivos = reintegroProgramadoRepository
                .findBySocioIdOrderByIdAsc(socio.getId()).stream()
                .filter(ReintegroProgramado::isActivo)
                .filter(ReintegroProgramado::isRecurrenteMensual)
                .toList();
        BigDecimal montoTimbre = programadosActivos.stream()
                .map(ReintegroProgramado::getMonto)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        if (montoTimbre.signum() == 0 && cuota != null && cuota.getMontoTimbre() != null) {
            montoTimbre = cuota.getMontoTimbre();
        }
        boolean timbreRecurrente = !programadosActivos.isEmpty()
                || (cuota != null && cuota.isTimbreRecurrente());
        return new CuentaCajaDTO(
                socio.getId(),
                identificadorSocio(socio),
                socio.getRazonSocial(),
                socio.getRubro() == null ? null : socio.getRubro().getNombreRubro(),
                socio.getTelefono(),
                calcularEstadoMorosidad(socio, resultado),
                cuota == null ? null : cuota.getId(),
                cuota == null ? null : cuota.getEstado(),
                cuota == null ? null : cuota.getMonto(),
                montoTimbre,
                timbreRecurrente,
                cuota == null ? null : cuota.getPeriodo(),
                cuota == null ? null : cuota.getFechaVencimiento(),
                resultado.saldo(),
                resultado.deudaVencida(),
                socio.getRut(),
                cedulaSocio(socio));
    }

    private EstadoMorosidad calcularEstadoMorosidad(Socio socio, SaldoCuenta.Resultado resultado) {
        return MorosidadRules.desdeDeuda(socio, resultado.deudaVencida());
    }

    private String identificadorSocio(Socio socio) {
        if (socio.getUsuario() == null) {
            return null;
        }
        if (socio.getUsuario().getBps() != null && !socio.getUsuario().getBps().isBlank()) {
            return socio.getUsuario().getBps();
        }
        return socio.getUsuario().getCedula();
    }

    private String cedulaSocio(Socio socio) {
        return socio.getUsuario() == null ? null : socio.getUsuario().getCedula();
    }

    private Socio findSocio(Long socioId, boolean bloquear) {
        Socio socio = bloquear ? entityManager.find(Socio.class, socioId, LockModeType.PESSIMISTIC_WRITE)
                : socioRepository.findById(socioId).orElse(null);
        if (socio == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "El socio no existe");
        }
        return socio;
    }

    private void validarActivo(Socio socio) {
        if (socio.getEstadoMorosidad() == EstadoMorosidad.INACTIVO) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "El socio esta inactivo");
        }
    }

    private ReintegroProgramadoDTO toProgramado(ReintegroProgramado registro) {
        return new ReintegroProgramadoDTO(registro.getId(), registro.getConcepto(), registro.getMonto(),
                registro.isActivo(), registro.getTipo(), registro.isUnico(), registro.getDesdePeriodo());
    }

    private String origenProgramado(ReintegroProgramado registro, LocalDate periodo) {
        return (registro.isUnico() ? "pendiente:" : "recurrente:") + registro.getId() + ":" + periodo.withDayOfMonth(1);
    }

    private static String trimToNull(String value) {
        if (value == null || value.trim().isEmpty()) {
            return null;
        }
        return value.trim();
    }
}