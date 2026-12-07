package uy.ccisj.api.user;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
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
 * {@code -DtestJdbcUrl}): la cédula de ingreso queda vacía y bloqueada, la base rechaza un socio sin
 * BPS aunque se saltee la API (defensa en profundidad) y, si hubiera una cédula cargada o un socio
 * sin BPS, la migración se detiene y se revierte en lugar de borrar o romper esos datos.
 */
@EnabledIfSystemProperty(named = "testJdbcUrl", matches = ".+")
class SocioSoloBpsMigrationDatabaseTest {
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

        /** La base rechaza el cambio, y lo rechaza justamente por la restricción indicada. */
        void rechaza(String sql, String restriccion) {
            DataIntegrityViolationException error = assertThrows(DataIntegrityViolationException.class,
                    () -> jdbc.update(sql));
            String mensaje = String.valueOf(error.getMostSpecificCause().getMessage());
            assertTrue(mensaje.contains(restriccion), mensaje);
        }
    }

    @AfterAll
    static void borrarEsquemas() {
        JdbcTemplate publico = new JdbcTemplate(DatabaseTestConfig.dataSource("public"));
        ESQUEMAS.forEach(esquema -> publico.execute("DROP SCHEMA IF EXISTS " + esquema + " CASCADE"));
    }

    @Test
    void laCedulaDeIngresoQuedaVaciaYLaBaseExigeBpsAlSocio() {
        Esquema esquema = Esquema.migradoHasta("43");
        // Otros BPS que los de V4: esa migración ya carga socios de demostración con 111111111 y 123456789.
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
    void siHubieraUnaCedulaCargadaLaMigracionSeDetieneSinBorrarla() {
        Esquema esquema = Esquema.migradoHasta("43");
        esquema.jdbc().update("INSERT INTO usuarios (email, password_hash, rol, cedula) "
                + "VALUES ('cedula@example.test', 'hash', 'SOCIO', '12345678')");

        assertThrows(FlywayException.class, esquema::migrarHastaElFinal);

        assertTrue(esquema.tieneColumnaCedula());
        assertEquals("12345678", esquema.jdbc().queryForObject(
                "SELECT cedula FROM usuarios WHERE email = 'cedula@example.test'", String.class));
        // Se revirtió entera: siguen las restricciones anteriores y no se agregó ninguna nueva.
        assertTrue(esquema.tieneRestriccion("socio_bps_xor_cedula_check"));
        assertFalse(esquema.tieneRestriccion("usuario_sin_cedula_check"));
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
