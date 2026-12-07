package uy.ccisj.api.catalogo;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ResponseStatusException;

class RubroAdminServiceTest {
    private final RubroEmpleoRepository repository = mock(RubroEmpleoRepository.class);
    private RubroAdminService service;

    @BeforeEach
    void setUp() {
        service = new RubroAdminService(repository);
    }

    @Test
    void listaActivosOTodosSegunFiltro() {
        RubroEmpleo active = rubro(1L, "Comercio", true);
        RubroEmpleo inactive = rubro(2L, "Industria", false);
        when(repository.findByActivoTrueOrderByNombreRubroAsc()).thenReturn(List.of(active));
        when(repository.findAllByOrderByNombreRubroAsc()).thenReturn(List.of(active, inactive));

        assertEquals(List.of("Comercio"), service.list(false).stream().map(RubroAdminDTO::nombreRubro).toList());
        assertEquals(2, service.list(true).size());
    }

    @Test
    void creaNormalizandoEspaciosYRechazaDuplicadoOVacio() {
        when(repository.save(any(RubroEmpleo.class))).thenAnswer(invocation -> invocation.getArgument(0));

        assertEquals("Tecnología de la información",
                service.create("  Tecnología   de la información  ").nombreRubro());

        when(repository.findAllByOrderByNombreRubroAsc()).thenReturn(List.of(rubro(1L, "Comercio", true)));
        assertStatus(HttpStatus.CONFLICT, () -> service.create("Comercio"));
        assertStatus(HttpStatus.BAD_REQUEST, () -> service.create(" "));
        assertStatus(HttpStatus.BAD_REQUEST, () -> service.create(null));
    }

    @Test
    void rechazaNombreQueSoloCambiaTildesMayusculasOEspacios() {
        // CS17: «Construccion» no puede convivir con «Construcción». El rubro guardado con doble
        // espacio (dato viejo) también se compara normalizado.
        when(repository.findAllByOrderByNombreRubroAsc()).thenReturn(List.of(
                rubro(1L, "Construcción", true), rubro(2L, "Diseño  gráfico", false)));

        for (String variante : List.of("Construccion", "CONSTRUCCIÓN", "  construcción ")) {
            ResponseStatusException error = assertThrows(ResponseStatusException.class, () -> service.create(variante));
            assertEquals(HttpStatus.CONFLICT, error.getStatusCode());
            assertEquals("Ya existe el rubro «Construcción»", error.getReason());
        }
        ResponseStatusException inactivo = assertThrows(ResponseStatusException.class, () -> service.create("diseno grafico"));
        assertEquals("Ya existe el rubro «Diseño  gráfico», pero está desactivado: reactivalo en lugar de crear otro",
                inactivo.getReason());
        verify(repository, never()).save(any());
    }

    @Test
    void actualizaNombreYEstado() {
        RubroEmpleo rubro = rubro(1L, "Anterior", true);
        when(repository.findById(1L)).thenReturn(Optional.of(rubro));
        when(repository.findAllByOrderByNombreRubroAsc()).thenReturn(List.of(rubro));
        when(repository.save(rubro)).thenReturn(rubro);

        assertEquals("Nuevo nombre", service.update(1L, " Nuevo   nombre ").nombreRubro());
        assertEquals(false, service.setActivo(1L, false).activo());
    }

    @Test
    void renombrarPuedeCorregirSuPropiaTildePeroNoCopiarOtroRubro() {
        RubroEmpleo construccion = rubro(1L, "Construccion", true);
        RubroEmpleo comercio = rubro(2L, "Comercio", true);
        when(repository.findById(1L)).thenReturn(Optional.of(construccion));
        when(repository.findAllByOrderByNombreRubroAsc()).thenReturn(List.of(comercio, construccion));
        when(repository.save(construccion)).thenReturn(construccion);

        assertEquals("Construcción", service.update(1L, "Construcción").nombreRubro());
        assertStatus(HttpStatus.CONFLICT, () -> service.update(1L, "COMERCIO"));
        assertEquals("Construcción", construccion.getNombreRubro());
    }

    @Test
    void rechazaRubroInexistente() {
        assertStatus(HttpStatus.NOT_FOUND, () -> service.setActivo(99L, false));
        assertStatus(HttpStatus.NOT_FOUND, () -> service.update(99L, "Nombre"));
    }

    private RubroEmpleo rubro(Long id, String name, boolean active) {
        RubroEmpleo rubro = new RubroEmpleo(name);
        ReflectionTestUtils.setField(rubro, "id", id);
        rubro.setActivo(active);
        return rubro;
    }

    private void assertStatus(HttpStatus status, Runnable action) {
        assertEquals(status, assertThrows(ResponseStatusException.class, action::run).getStatusCode());
    }
}
