package uy.ccisj.api.socio.dto;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import java.time.LocalDate;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Seguridad (validación de entrada por lista blanca en la API): el alta de socio acepta solo un número
 * de BPS. No existe la opción de registrarlo con cédula: una cédula, letras, intentos de inyección o un
 * valor demasiado largo se rechazan con 400 antes de llegar al servicio.
 */
class SocioCreateDTOValidationTest {
    private static ValidatorFactory factory;
    private static Validator validator;

    @BeforeAll
    static void crearValidador() {
        factory = Validation.buildDefaultValidatorFactory();
        validator = factory.getValidator();
    }

    @AfterAll
    static void cerrarValidador() {
        factory.close();
    }

    private static SocioCreateDTO alta(String bps) {
        return new SocioCreateDTO(bps, "cuenta@empresa.test", "Empresa", "211111110011", "099123456", null,
                "Calle", "1", "San José de Mayo", 1L, false, LocalDate.of(2020, 1, 1), LocalDate.of(2020, 5, 10));
    }

    private static Set<String> erroresDelBps(String bps) {
        return validator.validate(alta(bps)).stream()
                .filter(violacion -> violacion.getPropertyPath().toString().equals("bps"))
                .map(ConstraintViolation::getMessage)
                .collect(Collectors.toSet());
    }

    @ParameterizedTest
    @ValueSource(strings = {"123456789", "123.456.789", "12-345-678-9", "1234567890123"})
    void aceptaUnBpsDeAlMenosNueveDigitos(String bps) {
        assertTrue(validator.validate(alta(bps)).isEmpty());
    }

    @ParameterizedTest
    @ValueSource(strings = {"12345678", "1.234.567-8", "1234567"})
    void rechazaUnaCedulaComoUsuarioDeIngreso(String cedula) {
        assertEquals(Set.of(SocioCreateDTO.BPS_MESSAGE), erroresDelBps(cedula));
    }

    @ParameterizedTest
    @ValueSource(strings = {"12345678a9", "123456789; DROP TABLE usuarios", "<script>123456789</script>"})
    void rechazaCaracteresQueNoSonNumeros(String bps) {
        assertEquals(Set.of(SocioCreateDTO.BPS_MESSAGE), erroresDelBps(bps));
    }

    @Test
    void exigeElBps() {
        assertEquals(Set.of("El número de BPS es obligatorio"), erroresDelBps(null));
    }

    @Test
    void rechazaUnBpsDemasiadoLargo() {
        assertEquals(Set.of("El número de BPS es demasiado largo"), erroresDelBps("1".repeat(31)));
    }
}
