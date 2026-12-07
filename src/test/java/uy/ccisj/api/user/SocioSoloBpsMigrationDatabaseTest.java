package uy.ccisj.api.user;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import uy.ccisj.api.support.DatabaseTestConfig;

/**
 * V44: el socio se registra e ingresa solo con BPS. Se prueba sobre PostgreSQL real (opt-in con
 * {@code -DtestJdbcUrl}): la cédula de ingreso queda vacía y bloqueada, el socio dado de alta con
 * cédula pasa a BPS provisional con el ingreso bloqueado (como la carga masiva), la base rechaza un
 * socio sin BPS aunque se saltee la API, y lo que no se puede resolver solo detiene la migración,
 * que se revierte entera.
 *
 * <p>V4 ya carga dos socios de demostración: {@code socio@ccisj.org.uy} (BPS 123456789) y
 * {@code socio.directivo@ccisj.org.uy} (BPS 111111111), con su ficha en {@code socios}.
 */
@EnabledIfSystemProperty(named = "testJdbcUrl", matches = ".+")
class SocioSoloBpsMigrationDatabaseTest {
    private static final String SOCIO_DEMO = "socio@ccisj.org.uy";
    private static final String DIRECTIVO_DEMO = "socio.directivo@ccisj.org.uy";
    private static final List<String> ESQUEMAS = new ArrayList<>();

    private record Esquema(String nombre, DriverManagerDataSource ds, JdbcTemplate jdbc) {
        static Esquema migradoHasta(String version) {
            String nombre = "solo_bps_" + UUID.randomUUID().toString().replace("-", "");
            ESQUEMAS.add(nombre);
            DriverManagerDataSource ds = DatabaseTestConfig.dataSource(nombre);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            jdbc.execute("CREATE EXTENSION IF NOT EXISTS pgcrypto WITH SCHEMA public");
            Flyway.configure().dataSource(ds).schemas(nombre).target(version).load().migrate();
            return new Esquema(nombre, ds, jdbc);
        }

        void migrarHastaElFinal() {
            Flyway.configure().dataSource(ds).schemas(nombre).load().migrate();
        }

        boolean tieneColumnaCedula() {
            return Boolean.TRUE.equals(jdbc.queryForObject("""
                    SELECT EXISTS (SELECT 1 FROM information_schema.columns
                                   WHERE table_schema = ? AND table_name = 'usuarios' AND column_name = 'cedula')
                    """, Boolean.class, nombre));
        }

        boolean tieneRestriccion(String restriccion) {
            return Boolean.TRUE.equals(jdbc.queryForObject("""
                    SELECT EXISTS (SELECT 1 FROM pg_constraint c JOIN pg_namespace n ON n.oid = c.connamespace
                                   WHERE n.nspname = ? AND c.conname = ?)
                    """, Boolean.class, nombre, restriccion));
        }

        /** Pasa un socio de demostración a "dado de alta con cédula", como lo dejaba la opción vieja. */
        void darDeAltaConCedula(String email, String cedula, String camposFicticios) {
            jdbc.update("UPDATE usuarios SET bps = NULL, cedula = ? WHERE email = ?", cedula, email);
            jdbc.update("UPDATE socios SET campos_ficticios = ? WHERE usuario_id = (SELECT id FROM usuarios WHERE email = ?)",
                    camposFicticios, email);
        }

        Map<String, Object> socio(String email) {
            return jdbc.queryForMap("""
                    SELECT u.id, u.bps, u.cedula, u.password_hash, u.activo, s.campos_ficticios, s.acceso_habilitado
                    FROM usuarios u JOIN socios s ON s.usuario_id = u.id
                    WHERE u.email = ?
                    """, email);
        }

        /** La base rechaza el cambio, y lo rechaza justamente por la restricción indicada. */
        void rechaza(String sql, String restriccion) {
            DataIntegrityViolationException error = assertThrows(DataIntegrityViolationException.class,
                    () -> jdbc.update(sql));
            String mensaje = String.valueOf(error.getMostSpecificCause().getMessage());
            assertTrue(mensaje.contains(restriccion), mensaje);
        }
    }

    private static String bpsProvisional(Map<String, Object> socio) {
        return String.format("97%010d", ((Number) socio.get("id")).longValue());
    }

    @AfterAll
    static void borrarEsquemas() {
        JdbcTemplate publico = new JdbcTemplate(DatabaseTestConfig.dataSource("public"));
        ESQUEMAS.forEach(esquema -> publico.execute("DROP SCHEMA IF EXISTS " + esquema + " CASCADE"));
    }

    @Test
    void laCedulaDeIngresoQuedaVaciaYLaBaseExigeBpsAlSocio() {
        Esquema esquema = Esquema.migradoHasta("43");
        // Otros BPS que los de V4 (111111111 y 123456789), para no chocar con su unicidad.
        esquema.jdbc().update("INSERT INTO usuarios (email, password_hash, rol, bps) "
                + "VALUES ('socio@example.test', 'hash', 'SOCIO', '200000001')");
        // Un texto en blanco no es una cédula: no detiene la migración y queda en NULL.
        esquema.jdbc().update("INSERT INTO usuarios (email, password_hash, rol, cedula) "
                + "VALUES ('blanco@example.test', 'hash', 'POSTULANTE', ' ')");

        esquema.migrarHastaElFinal();

        assertEquals("200000001", esquema.jdbc().queryForObject(
                "SELECT bps FROM usuarios WHERE email = 'socio@example.test'", String.class));
        assertNull(esquema.jdbc().queryForObject(
                "SELECT cedula FROM usuarios WHERE email = 'blanco@example.test'", String.class));

        // La columna sigue (la lee la versión anterior durante el deploy), pero no acepta ninguna cédula.
        assertTrue(esquema.tieneColumnaCedula());
        esquema.rechaza("UPDATE usuarios SET cedula = '12345678' WHERE email = 'socio@example.test'",
                "usuario_sin_cedula_check");
        esquema.rechaza("INSERT INTO usuarios (email, password_hash, rol, bps, cedula) "
                + "VALUES ('ced@example.test', 'hash', 'SOCIO', '200000002', '12345678')", "usuario_sin_cedula_check");

        // Un socio sin BPS no entra aunque se saltee la API: ni nulo, ni vacío, ni en blanco.
        esquema.rechaza("INSERT INTO usuarios (email, password_hash, rol) "
                + "VALUES ('sinbps@example.test', 'hash', 'SOCIO')", "socio_requiere_bps_check");
        esquema.rechaza("INSERT INTO usuarios (email, password_hash, rol, bps) "
                + "VALUES ('vacio@example.test', 'hash', 'SOCIO', '')", "socio_requiere_bps_check");
        esquema.rechaza("INSERT INTO usuarios (email, password_hash, rol, bps) "
                + "VALUES ('blancobps@example.test', 'hash', 'SOCIO', '   ')", "socio_requiere_bps_check");

        // Los demás roles se siguen identificando por correo, sin BPS.
        assertEquals(1, esquema.jdbc().update(
                "INSERT INTO usuarios (email, password_hash, rol) VALUES ('persona@example.test', 'hash', 'POSTULANTE')"));
    }

    @Test
    void elSocioDadoDeAltaConCedulaPasaABpsProvisionalConElIngresoBloqueado() {
        Esquema esquema = Esquema.migradoHasta("43");
        esquema.darDeAltaConCedula(SOCIO_DEMO, "12345678", "telefono");
        Map<String, Object> antes = esquema.socio(SOCIO_DEMO);
        Map<String, Object> directivoAntes = esquema.socio(DIRECTIVO_DEMO);

        esquema.migrarHastaElFinal();

        Map<String, Object> despues = esquema.socio(SOCIO_DEMO);
        assertEquals(bpsProvisional(antes), despues.get("bps"));
        assertNull(despues.get("cedula"));
        // El BPS queda marcado como dato provisional, sin perder los que ya tenía.
        assertEquals("telefono,bps", despues.get("campos_ficticios"));
        // No entra hasta que el admin cargue el BPS real y use "Habilitar acceso".
        assertEquals(Boolean.FALSE, despues.get("acceso_habilitado"));
        // El resto de la cuenta no cambia.
        assertEquals(antes.get("password_hash"), despues.get("password_hash"));
        assertEquals(antes.get("activo"), despues.get("activo"));

        // Un socio con BPS no se toca.
        assertEquals(directivoAntes, esquema.socio(DIRECTIVO_DEMO));
    }

    @Test
    void laMarcaDeBpsProvisionalSeAgregaUnaSolaVez() {
        Esquema esquema = Esquema.migradoHasta("43");
        esquema.darDeAltaConCedula(SOCIO_DEMO, "12345678", null);
        esquema.darDeAltaConCedula(DIRECTIVO_DEMO, "87654321", "rut,bps");
        Map<String, Object> socio = esquema.socio(SOCIO_DEMO);
        Map<String, Object> directivo = esquema.socio(DIRECTIVO_DEMO);

        esquema.migrarHastaElFinal();

        assertEquals("bps", esquema.socio(SOCIO_DEMO).get("campos_ficticios"));
        assertEquals("rut,bps", esquema.socio(DIRECTIVO_DEMO).get("campos_ficticios"));
        assertEquals(bpsProvisional(socio), esquema.socio(SOCIO_DEMO).get("bps"));
        assertEquals(bpsProvisional(directivo), esquema.socio(DIRECTIVO_DEMO).get("bps"));
    }

    @Test
    void siElBpsProvisionalChocaConUnoExistenteLaMigracionSeRevierte() {
        Esquema esquema = Esquema.migradoHasta("43");
        esquema.darDeAltaConCedula(SOCIO_DEMO, "12345678", null);
        String ocupado = bpsProvisional(esquema.socio(SOCIO_DEMO));
        esquema.jdbc().update("INSERT INTO usuarios (email, password_hash, rol, bps) "
                + "VALUES ('ocupado@example.test', 'hash', 'SOCIO', ?)", ocupado);

        assertThrows(FlywayException.class, esquema::migrarHastaElFinal);

        Map<String, Object> socio = esquema.socio(SOCIO_DEMO);
        assertEquals("12345678", socio.get("cedula"));
        assertNull(socio.get("bps"));
        assertNull(socio.get("campos_ficticios"));
        assertEquals(Boolean.TRUE, socio.get("acceso_habilitado"));
        assertTrue(esquema.tieneRestriccion("socio_bps_xor_cedula_check"));
    }

    @Test
    void unUsuarioQueNoEsSocioConCedulaDetieneLaMigracionSinBorrarla() {
        Esquema esquema = Esquema.migradoHasta("43");
        esquema.jdbc().update("INSERT INTO usuarios (email, password_hash, rol, cedula) "
                + "VALUES ('cedula@example.test', 'hash', 'POSTULANTE', '12345678')");

        assertThrows(FlywayException.class, esquema::migrarHastaElFinal);

        assertTrue(esquema.tieneColumnaCedula());
        assertEquals("12345678", esquema.jdbc().queryForObject(
                "SELECT cedula FROM usuarios WHERE email = 'cedula@example.test'", String.class));
        // Se revirtió entera: siguen las restricciones anteriores y no se agregó ninguna nueva.
        assertTrue(esquema.tieneRestriccion("socio_bps_xor_cedula_check"));
        assertFalse(esquema.tieneRestriccion("usuario_sin_cedula_check"));
    }

    @Test
    void unSocioConCedulaSinFichaDeSocioDetieneLaMigracion() {
        Esquema esquema = Esquema.migradoHasta("43");
        esquema.jdbc().update("INSERT INTO usuarios (email, password_hash, rol, cedula) "
                + "VALUES ('sinficha@example.test', 'hash', 'SOCIO', '12345678')");

        assertThrows(FlywayException.class, esquema::migrarHastaElFinal);

        assertEquals("12345678", esquema.jdbc().queryForObject(
                "SELECT cedula FROM usuarios WHERE email = 'sinficha@example.test'", String.class));
        assertNull(esquema.jdbc().queryForObject(
                "SELECT bps FROM usuarios WHERE email = 'sinficha@example.test'", String.class));
        assertFalse(esquema.tieneRestriccion("socio_requiere_bps_check"));
    }

    @Test
    void siHubieraUnSocioSinBpsUtilizableLaMigracionSeDetiene() {
        Esquema esquema = Esquema.migradoHasta("43");
        // V24 lo permitía: un BPS hecho solo de espacios no está vacío para su restricción.
        esquema.jdbc().update("INSERT INTO usuarios (email, password_hash, rol, bps) "
                + "VALUES ('espacios@example.test', 'hash', 'SOCIO', '   ')");

        assertThrows(FlywayException.class, esquema::migrarHastaElFinal);

        assertEquals("   ", esquema.jdbc().queryForObject(
                "SELECT bps FROM usuarios WHERE email = 'espacios@example.test'", String.class));
        assertTrue(esquema.tieneRestriccion("socio_bps_xor_cedula_check"));
        assertFalse(esquema.tieneRestriccion("socio_requiere_bps_check"));
    }
}
