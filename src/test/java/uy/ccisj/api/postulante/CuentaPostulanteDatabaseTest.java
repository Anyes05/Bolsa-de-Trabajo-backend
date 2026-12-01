package uy.ccisj.api.postulante;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.spy;

import java.util.UUID;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import uy.ccisj.api.support.DatabaseTestConfig;

/** Eliminación de la cuenta del postulante contra PostgreSQL real, con el esquema de Flyway. */
@EnabledIfSystemProperty(named = "testJdbcUrl", matches = ".+")
class CuentaPostulanteDatabaseTest {
    private static JdbcTemplate jdbc;
    private static TransactionTemplate tx;
    private static Long ofertaId;
    private CuentaPostulanteService service;

    @BeforeAll
    static void migrar() {
        String schema = "cuenta_" + UUID.randomUUID().toString().replace("-", "");
        DataSource ds = DatabaseTestConfig.dataSource(schema);
        jdbc = new JdbcTemplate(ds);
        jdbc.execute("CREATE EXTENSION IF NOT EXISTS pgcrypto WITH SCHEMA public");
        Flyway.configure().dataSource(ds).schemas(schema).load().migrate();
        tx = new TransactionTemplate(new DataSourceTransactionManager(ds));
        Long socioUsuario = jdbc.queryForObject(
                "INSERT INTO usuarios (email, password_hash, rol, bps) VALUES ('cuenta-socio@example.test', 'x', 'SOCIO', '777') RETURNING id",
                Long.class);
        Long socio = jdbc.queryForObject("INSERT INTO socios (usuario_id, razon_social) VALUES (?, 'Empresa') RETURNING id",
                Long.class, socioUsuario);
        ofertaId = jdbc.queryForObject("""
                INSERT INTO ofertas_empleo (socio_id, rubro_id, titulo, descripcion)
                VALUES (?, (SELECT id FROM rubros_empleo ORDER BY id LIMIT 1), 'Oferta', 'Descripción') RETURNING id
                """, Long.class, socio);
    }

    @BeforeEach
    void setUp() {
        service = new CuentaPostulanteService(jdbc);
    }

    /** Postulante con dos perfiles: uno con CV en PDF y otro con CV manual completo, postulaciones y notificaciones. */
    private Long[] postulanteCompleto(String email) {
        Long usuario = jdbc.queryForObject(
                "INSERT INTO usuarios (email, password_hash, rol, google_subject) VALUES (?, 'x', 'POSTULANTE', ?) RETURNING id",
                Long.class, email, "google-" + email);
        Long postulante = jdbc.queryForObject("""
                INSERT INTO postulantes (usuario_id, nombre_completo, cedula_identidad, telefono, zona_residencia, foto_perfil, foto_mime)
                VALUES (?, 'Ana Pérez', ?, '099123456', 'San José', decode('ffd8ff', 'hex'), 'image/jpeg') RETURNING id
                """, Long.class, usuario, "ci-" + email);
        Long perfilPdf = perfil(postulante);
        Long perfilManual = perfil(postulante);
        Long cvPdf = jdbc.queryForObject("""
                INSERT INTO cvs (postulante_id, perfil_laboral_id, ruta_archivo_cv, nombre_archivo)
                VALUES (?, ?, ?, 'cv.pdf') RETURNING id
                """, Long.class, postulante, perfilPdf, "cvs/" + email + ".pdf");
        Long cvManual = jdbc.queryForObject(
                "INSERT INTO cvs (postulante_id, perfil_laboral_id, resumen) VALUES (?, ?, 'Resumen') RETURNING id",
                Long.class, postulante, perfilManual);
        jdbc.update("INSERT INTO experiencias_laborales (cv_id, nombre_empresa, cargo, fecha_inicio) VALUES (?, 'Empresa', 'Cargo', '2020-01-01')", cvManual);
        jdbc.update("INSERT INTO formaciones_academicas (cv_id, institucion, titulo, nivel) VALUES (?, 'UTEC', 'Tecnólogo', 'EDUCACION_TERCIARIA')", cvManual);
        jdbc.update("INSERT INTO cv_idiomas (cv_id, idioma_id, nivel) VALUES (?, (SELECT id FROM idiomas ORDER BY id LIMIT 1), 'B1')", cvManual);
        jdbc.update("INSERT INTO cv_habilidades (cv_id, habilidad_id) VALUES (?, (SELECT id FROM habilidades_estandar ORDER BY id LIMIT 1))", cvManual);
        jdbc.update("INSERT INTO postulaciones (postulante_id, oferta_id, perfil_laboral_id, cv_id) VALUES (?, ?, ?, ?)",
                postulante, ofertaId, perfilPdf, cvPdf);
        jdbc.update("INSERT INTO notificaciones (usuario_id, titulo, cuerpo) VALUES (?, 'Aviso', 'Texto')", usuario);
        return new Long[] {usuario, postulante, perfilPdf, perfilManual, cvPdf, cvManual};
    }

    private Long perfil(Long postulante) {
        Long perfil = jdbc.queryForObject(
                "INSERT INTO perfiles_laborales (postulante_id, nombre, disponibilidad_horaria) VALUES (?, 'Perfil', 'FULL_TIME') RETURNING id",
                Long.class, postulante);
        jdbc.update("INSERT INTO perfil_rubros (perfil_id, rubro_id) VALUES (?, (SELECT id FROM rubros_empleo ORDER BY id LIMIT 1))", perfil);
        return perfil;
    }

    private long contar(String sql, Object... args) {
        return jdbc.queryForObject(sql, Long.class, args);
    }

    private CuentaPostulanteService.CuentaEliminada eliminar(String email, String confirmacion) {
        return tx.execute(status -> service.eliminar(email, confirmacion));
    }

    @Test
    void borraTodoLoDelPostulanteYEncolaSusArchivosSinTocarAOtros() {
        Long[] ana = postulanteCompleto("ana-baja@example.test");
        Long[] otro = postulanteCompleto("otro-queda@example.test");

        var eliminada = eliminar("Ana-Baja@Example.test", "ELIMINAR");

        assertThat(contar("SELECT count(*) FROM usuarios WHERE id = ?", ana[0])).isZero();
        assertThat(contar("SELECT count(*) FROM postulantes WHERE id = ?", ana[1])).isZero();
        assertThat(contar("SELECT count(*) FROM perfiles_laborales WHERE postulante_id = ?", ana[1])).isZero();
        assertThat(contar("SELECT count(*) FROM perfil_rubros WHERE perfil_id IN (?, ?)", ana[2], ana[3])).isZero();
        assertThat(contar("SELECT count(*) FROM cvs WHERE postulante_id = ?", ana[1])).isZero();
        assertThat(contar("SELECT count(*) FROM experiencias_laborales WHERE cv_id = ?", ana[5])).isZero();
        assertThat(contar("SELECT count(*) FROM formaciones_academicas WHERE cv_id = ?", ana[5])).isZero();
        assertThat(contar("SELECT count(*) FROM cv_idiomas WHERE cv_id = ?", ana[5])).isZero();
        assertThat(contar("SELECT count(*) FROM cv_habilidades WHERE cv_id = ?", ana[5])).isZero();
        assertThat(contar("SELECT count(*) FROM postulaciones WHERE postulante_id = ?", ana[1])).isZero();
        assertThat(contar("SELECT count(*) FROM notificaciones WHERE usuario_id = ?", ana[0])).isZero();
        assertThat(jdbc.queryForList("SELECT ruta FROM cv_archivos_pendientes_borrado", String.class))
                .containsExactly("cvs/ana-baja@example.test.pdf");

        // El otro postulante y la oferta del socio siguen intactos; la oferta conserva solo su postulación.
        assertThat(contar("SELECT count(*) FROM usuarios WHERE id = ?", otro[0])).isOne();
        assertThat(contar("SELECT count(*) FROM cvs WHERE postulante_id = ?", otro[1])).isEqualTo(2);
        assertThat(contar("SELECT count(*) FROM experiencias_laborales WHERE cv_id = ?", otro[5])).isOne();
        assertThat(contar("SELECT count(*) FROM postulaciones WHERE oferta_id = ?", ofertaId)).isOne();
        assertThat(contar("SELECT count(*) FROM notificaciones WHERE usuario_id = ?", otro[0])).isOne();
        assertThat(eliminada).isEqualTo(new CuentaPostulanteService.CuentaEliminada("ana-baja@example.test", "Ana Pérez"));

        // El correo, la cédula y la cuenta de Google quedan libres para un registro nuevo.
        Long[] deNuevo = postulanteCompleto("ana-baja@example.test");
        assertThat(contar("SELECT count(*) FROM postulantes WHERE id = ?", deNuevo[1])).isOne();
    }

    @Test
    void siAlgoFallaNoSeBorraNada() {
        Long[] luis = postulanteCompleto("luis-rollback@example.test");
        // La base falla en el último paso (borrar el usuario): todo lo anterior tiene que deshacerse.
        JdbcTemplate falla = spy(jdbc);
        doThrow(new IllegalStateException("falla")).when(falla).update(eq("DELETE FROM usuarios WHERE id = ?"), any(Object[].class));
        var conFalla = new CuentaPostulanteService(falla);

        assertThatThrownBy(() -> tx.executeWithoutResult(status -> conFalla.eliminar("luis-rollback@example.test", "ELIMINAR")))
                .isInstanceOf(IllegalStateException.class);

        assertThat(contar("SELECT count(*) FROM usuarios WHERE id = ?", luis[0])).isOne();
        assertThat(contar("SELECT count(*) FROM cvs WHERE postulante_id = ?", luis[1])).isEqualTo(2);
        assertThat(contar("SELECT count(*) FROM postulaciones WHERE postulante_id = ?", luis[1])).isOne();
        assertThat(contar("SELECT count(*) FROM cv_archivos_pendientes_borrado WHERE ruta = 'cvs/luis-rollback@example.test.pdf'")).isZero();
    }

    @Test
    void exigeLaPalabraDeConfirmacionExacta() {
        Long[] eva = postulanteCompleto("eva-confirma@example.test");
        for (String confirmacion : new String[] {null, "", "eliminar", "ELIMINAR "}) {
            assertThatThrownBy(() -> eliminar("eva-confirma@example.test", confirmacion))
                    .isInstanceOfSatisfying(ResponseStatusException.class,
                            error -> assertThat(error.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST));
        }
        assertThat(contar("SELECT count(*) FROM usuarios WHERE id = ?", eva[0])).isOne();
    }

    @Test
    void soloEliminaCuentasDePostulante() {
        assertThatThrownBy(() -> eliminar("cuenta-socio@example.test", "ELIMINAR"))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        error -> assertThat(error.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));
        assertThat(contar("SELECT count(*) FROM usuarios WHERE email = 'cuenta-socio@example.test'")).isOne();
    }
}
