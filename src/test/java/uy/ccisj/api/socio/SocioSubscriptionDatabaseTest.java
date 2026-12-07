package uy.ccisj.api.socio;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;
import java.util.List;
import java.util.function.Supplier;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.data.jpa.repository.support.JpaRepositoryFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.orm.jpa.JpaTransactionManager;
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean;
import org.springframework.orm.jpa.SharedEntityManagerCreator;
import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import uy.ccisj.api.domain.EstadoMorosidad;
import uy.ccisj.api.catalogo.RubroEmpleoRepository;
import uy.ccisj.api.socio.dto.GenerarFacturacionDTO;
import uy.ccisj.api.socio.dto.SocioUpdateDTO;
import uy.ccisj.api.user.UserRepository;

@EnabledIfSystemProperty(named = "testJdbcUrl", matches = ".+")
class SocioSubscriptionDatabaseTest {
    private static JdbcTemplate jdbc;
    private static LocalContainerEntityManagerFactoryBean factory;
    private SocioSubscriptionHistory history;
    private SocioService service;
    private TarifaService tarifas;
    private TransactionTemplate tx;
    private CajaService caja;
    private Long socioId;
    private static final LocalDate TODAY = LocalDate.of(2026, 11, 11);

    @BeforeAll
    static void migrate() {
        String schema = "subscriptions_" + java.util.UUID.randomUUID().toString().replace("-", "");
        var ds = uy.ccisj.api.support.DatabaseTestConfig.dataSource(schema);
        jdbc = new JdbcTemplate(ds);
        jdbc.execute("CREATE EXTENSION IF NOT EXISTS pgcrypto WITH SCHEMA public");
        Flyway.configure().dataSource(ds).schemas(schema).target("34").load().migrate();
        Long user = jdbc.queryForObject("""
                INSERT INTO usuarios (email, password_hash, rol, bps, activo, fecha_baja)
                VALUES ('legacy-history@example.test', 'test', 'SOCIO', 'legacy-history', FALSE, '2026-10-10T12:00:00Z') RETURNING id
                """, Long.class);
        jdbc.update("INSERT INTO socios (usuario_id, razon_social, fecha_alta, estado_morosidad) VALUES (?, 'Legacy', '2020-01-01', 'INACTIVO')", user);
        Flyway.configure().dataSource(ds).schemas(schema).load().migrate();
        assertEquals(2L, jdbc.queryForObject("SELECT count(*) FROM socio_historial_suscripcion WHERE origen = 'MIGRACION' AND socio_id = (SELECT id FROM socios WHERE razon_social = 'Legacy')", Long.class));
        factory = new LocalContainerEntityManagerFactoryBean();
        factory.setDataSource(ds);
        factory.setPackagesToScan("uy.ccisj.api");
        factory.setJpaVendorAdapter(new HibernateJpaVendorAdapter());
        factory.afterPropertiesSet();
    }

    @BeforeEach
    void setUp() {
        var emf = factory.getObject();
        var repos = new JpaRepositoryFactory(SharedEntityManagerCreator.createSharedEntityManager(emf));
        history = spy(new SocioSubscriptionHistory(jdbc));
        doReturn(TODAY).when(history).today();
        caja = mock(CajaService.class);
        service = new SocioService(
                repos.getRepository(SocioRepository.class),
                repos.getRepository(UserRepository.class),
                repos.getRepository(DireccionRepository.class),
                repos.getRepository(RubroEmpleoRepository.class),
                null, caja, null, "http://example.test", history);
        tarifas = new TarifaService(repos.getRepository(TarifaRepository.class), repos.getRepository(CuotaRepository.class),
                repos.getRepository(SocioRepository.class), caja, history);
        tx = new TransactionTemplate(new JpaTransactionManager(emf));
        String key = java.util.UUID.randomUUID().toString().substring(0, 24);
        Long user = jdbc.queryForObject("INSERT INTO usuarios (email, password_hash, rol, bps) VALUES (?, 'test', 'SOCIO', ?) RETURNING id",
                Long.class, key + "@example.test", key);
        socioId = jdbc.queryForObject("INSERT INTO socios (usuario_id, razon_social, fecha_alta) VALUES (?, 'Test', '2020-01-01') RETURNING id", Long.class, user);
        history.record(socioId, "ALTA", LocalDate.of(2020, 1, 1));
    }

    @AfterAll
    static void close() {
        if (factory != null) factory.destroy();
    }

    @Test
    void retainsEveryCycleAndOriginalDateWithoutIssuingCharges() {
        inTx(() -> service.deactivateSocio(socioId));
        inTx(() -> service.deactivateSocio(socioId));
        assertEquals(1, history.list(socioId).stream().filter(e -> e.tipo().equals("BAJA")).count());
        inTx(() -> service.activateSocio(socioId, TODAY));
        assertTrue(inTx(() -> service.getSocioById(socioId)).activo());
        assertEquals(LocalDate.of(2020, 1, 1), inTx(() -> service.getSocioById(socioId)).fechaAlta());
        assertNull(inTx(() -> service.getSocioById(socioId)).fechaBaja());
        inTx(() -> service.deactivateSocio(socioId));
        inTx(() -> service.activateSocio(socioId, TODAY));
        assertEquals(5, new SocioSubscriptionHistory(jdbc).list(socioId).size());
        verify(caja, times(2)).actualizarMorosidad(any());
        // Cada baja emite los reintegros pendientes de facturar (mes vencido) para no perderlos.
        verify(caja, times(3)).liquidarPendientesPorBaja(any());
        verifyNoMoreInteractions(caja);
    }

    @Test
    void futureDateKeepsInactiveUntilDueAndRunsOnce() {
        inTx(() -> service.deactivateSocio(socioId));
        LocalDate future = TODAY.plusDays(3);
        inTx(() -> service.activateSocio(socioId, future));
        assertFalse(inTx(() -> service.getSocioById(socioId)).activo());
        assertTrue(history.hasPending(socioId));
        assertFalse(history.dueSocios().contains(socioId));
        tx.executeWithoutResult(s -> service.applyScheduledReentry(socioId));
        assertFalse(inTx(() -> service.getSocioById(socioId)).activo());
        doReturn(future).when(history).today();
        assertTrue(history.dueSocios().contains(socioId));
        tx.executeWithoutResult(s -> service.applyScheduledReentry(socioId));
        tx.executeWithoutResult(s -> service.applyScheduledReentry(socioId));
        assertTrue(inTx(() -> service.getSocioById(socioId)).activo());
        assertFalse(history.hasPending(socioId));
        assertEquals(1, history.list(socioId).stream().filter(e -> e.tipo().equals("REINGRESO")).count());
        assertTrue(history.list(socioId).stream().anyMatch(e -> e.tipo().equals("REINGRESO") && e.fecha().equals(future)));
        verify(caja, times(1)).actualizarMorosidad(any());
    }

    @Test
    void cancellationIsRetainedAndAllowsRescheduling() {
        inTx(() -> service.deactivateSocio(socioId));
        inTx(() -> service.activateSocio(socioId, TODAY.plusDays(1)));
        assertThrows(ResponseStatusException.class, () -> inTx(() -> service.activateSocio(socioId, TODAY.plusDays(2))));
        tx.executeWithoutResult(s -> service.cancelScheduledReentry(socioId));
        assertFalse(history.hasPending(socioId));
        assertTrue(history.list(socioId).stream().anyMatch(e -> e.estado().equals("CANCELADO")));
        inTx(() -> service.activateSocio(socioId, TODAY.plusDays(2)));
        assertTrue(history.hasPending(socioId));
        assertFalse(inTx(() -> service.getSocioById(socioId)).activo());
    }

    @Test
    void rejectsMissingEarlierAndRepeatedReentryAndRollsBackOnFailure() throws Exception {
        var mvc = MockMvcBuilders.standaloneSetup(new SocioController(service, history)).build();
        for (String body : List.of("{}", "{\"fecha\":null}", "{\"fecha\":\"no-es-fecha\"}")) {
            mvc.perform(post("/admin/socios/" + socioId + "/activar").contentType("application/json").content(body))
                    .andExpect(status().isBadRequest());
        }
        assertThrows(ResponseStatusException.class, () -> inTx(() -> service.activateSocio(socioId, TODAY)));
        inTx(() -> service.deactivateSocio(socioId));
        assertThrows(ResponseStatusException.class, () -> inTx(() -> service.activateSocio(socioId, TODAY.minusDays(1))));
        doThrow(new IllegalStateException("Simulated accounting error")).when(caja).actualizarMorosidad(any());
        assertThrows(IllegalStateException.class, () -> inTx(() -> service.activateSocio(socioId, TODAY)));
        assertFalse(inTx(() -> service.getSocioById(socioId)).activo());
        assertEquals(2, history.list(socioId).size(), "El reingreso y el estado deben revertirse juntos");
        assertEquals(EstadoMorosidad.INACTIVO, inTx(() -> service.getSocioById(socioId)).estadoMorosidad());
    }

    @Test
    void billingSkipsMonthsBeforeAltaAndWhileInactiveBeforeReentry() {
        // La corrida diaria vuelve a facturar el mes anterior: no debe cobrárselo a quien se dio de alta
        // o reingresó después del cierre de ese mes (fallas de la prueba de admin del 2026-12-07).
        jdbc.update("INSERT INTO tarifas (anio, monto_base, dia_vencimiento) VALUES (2026, 1500, 10) ON CONFLICT (anio) DO NOTHING");
        LocalDate octubre = LocalDate.of(2026, 10, 1);
        LocalDate noviembre = LocalDate.of(2026, 11, 1);
        doReturn(LocalDate.of(2026, 9, 10)).when(history).today();
        inTx(() -> service.deactivateSocio(socioId));
        doReturn(LocalDate.of(2026, 11, 1)).when(history).today();
        facturar(octubre); // corrida del 1/11: el socio está de baja
        doReturn(TODAY).when(history).today();
        inTx(() -> service.activateSocio(socioId, TODAY));
        Long nuevo = socio("2026-11-11", true);
        Long antiguo = socio("2020-01-01", true);
        // Socio importado como inactivo: la baja queda con la fecha de la importación aunque venía de antes.
        Long importado = socio("2015-03-01", false);
        history.record(importado, "ALTA", LocalDate.of(2015, 3, 1));
        history.record(importado, "BAJA", TODAY);
        inTx(() -> service.activateSocio(importado, TODAY));

        doReturn(LocalDate.of(2026, 11, 12)).when(history).today();
        facturar(octubre); // corrida diaria del 12/11
        // Noviembre todavía no terminó: no se puede facturar (CS32a, se cobra a mes vencido).
        assertThrows(ResponseStatusException.class, () -> facturar(noviembre));
        assertEquals(List.of(), periodos(socioId), "Reingresó en noviembre: octubre no se cobra");
        assertEquals(List.of(), periodos(nuevo), "Alta en noviembre: octubre no se cobra");
        assertEquals(List.of(), periodos(importado), "Reingresó en noviembre: octubre no se cobra");
        assertEquals(List.of(octubre), periodos(antiguo));

        doReturn(LocalDate.of(2026, 12, 1)).when(history).today();
        facturar(noviembre); // corrida del 1/12: el mes del alta y el del reingreso sí se cobran
        assertEquals(List.of(noviembre), periodos(socioId));
        assertEquals(List.of(noviembre), periodos(nuevo));
        assertEquals(List.of(noviembre), periodos(importado));
        assertEquals(List.of(octubre, noviembre), periodos(antiguo));
    }

    private Long socio(String fechaAlta, boolean activo) {
        String key = java.util.UUID.randomUUID().toString().substring(0, 24);
        Long user = jdbc.queryForObject("INSERT INTO usuarios (email, password_hash, rol, bps, activo) VALUES (?, 'test', 'SOCIO', ?, ?) RETURNING id",
                Long.class, key + "@example.test", key, activo);
        return jdbc.queryForObject("INSERT INTO socios (usuario_id, razon_social, fecha_alta, estado_morosidad) VALUES (?, 'Facturación', ?::date, ?) RETURNING id",
                Long.class, user, fechaAlta, activo ? "AL_DIA" : "INACTIVO");
    }

    private void facturar(LocalDate periodo) {
        tx.executeWithoutResult(s -> tarifas.generarFacturacion(new GenerarFacturacionDTO(periodo)));
    }

    private List<LocalDate> periodos(Long id) {
        return jdbc.queryForList("SELECT periodo FROM cuotas WHERE socio_id = ? ORDER BY periodo", LocalDate.class, id);
    }

    private <T> T inTx(Supplier<T> operation) {
        return tx.execute(status -> operation.get());
    }

    @Test
    void editingSocioDoesNotChangeInactiveAccountStatus() {
        inTx(() -> service.deactivateSocio(socioId));
        var dto = new SocioUpdateDTO(null, null, "Test", "123456789012", "123", null, "Calle", "1",
                "San José de Mayo", 1L, false, null, TODAY);
        inTx(() -> service.updateSocio(socioId, dto));
        assertFalse(inTx(() -> service.getSocioById(socioId)).activo());
        assertEquals(EstadoMorosidad.INACTIVO, inTx(() -> service.getSocioById(socioId)).estadoMorosidad());
        assertEquals(2, history.list(socioId).size());
    }

    @Test
    void simultaneousSchedulingCreatesOnlyOnePendingEntry() throws Exception {
        inTx(() -> service.deactivateSocio(socioId));
        var start = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.Callable<Integer> operation = () -> {
            start.await();
            try {
                inTx(() -> service.activateSocio(socioId, TODAY.plusDays(2)));
                return 200;
            } catch (ResponseStatusException exception) {
                return exception.getStatusCode().value();
            }
        };
        try (var pool = java.util.concurrent.Executors.newFixedThreadPool(2)) {
            var first = pool.submit(operation);
            var second = pool.submit(operation);
            start.countDown();
            var results = List.of(first.get(10, java.util.concurrent.TimeUnit.SECONDS),
                    second.get(10, java.util.concurrent.TimeUnit.SECONDS));
            assertTrue(results.containsAll(List.of(200, 409)));
        }
        assertEquals(1, history.list(socioId).stream().filter(e -> e.estado().equals("PENDIENTE")).count());
    }
}
