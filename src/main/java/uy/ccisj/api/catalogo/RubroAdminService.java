package uy.ccisj.api.catalogo;

import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import uy.ccisj.api.common.ListQuery;

@Service
public class RubroAdminService {
    private final RubroEmpleoRepository rubroEmpleoRepository;

    public RubroAdminService(RubroEmpleoRepository rubroEmpleoRepository) {
        this.rubroEmpleoRepository = rubroEmpleoRepository;
    }

    @Transactional(readOnly = true)
    public List<RubroAdminDTO> list(boolean incluirInactivos) {
        List<RubroEmpleo> rubros = incluirInactivos
                ? rubroEmpleoRepository.findAllByOrderByNombreRubroAsc()
                : rubroEmpleoRepository.findByActivoTrueOrderByNombreRubroAsc();
        return rubros.stream().map(this::toDto).toList();
    }

    @Transactional
    public RubroAdminDTO create(String nombreRubro) {
        String nombre = normalize(nombreRubro);
        rechazarRepetido(nombre, null);
        return toDto(rubroEmpleoRepository.save(new RubroEmpleo(nombre)));
    }

    @Transactional
    public RubroAdminDTO update(Long id, String nombreRubro) {
        RubroEmpleo rubro = find(id);
        String nombre = normalize(nombreRubro);
        rechazarRepetido(nombre, id);
        rubro.setNombreRubro(nombre);
        return toDto(rubroEmpleoRepository.save(rubro));
    }

    /**
     * CS17: el nombre no puede repetir el de otro rubro, activo o no. Se compara sin mayúsculas,
     * tildes ni espacios de más, para que «Construccion» no conviva con «Construcción».
     */
    private void rechazarRepetido(String nombre, Long id) {
        String clave = clave(nombre);
        rubroEmpleoRepository.findAllByOrderByNombreRubroAsc().stream()
                .filter(otro -> !otro.getId().equals(id))
                .filter(otro -> clave(otro.getNombreRubro()).equals(clave))
                .findFirst()
                .ifPresent(otro -> {
                    throw new ResponseStatusException(HttpStatus.CONFLICT, "Ya existe el rubro «" + otro.getNombreRubro() + "»"
                            + (otro.isActivo() ? "" : ", pero está desactivado: reactivalo en lugar de crear otro"));
                });
    }

    private static String clave(String nombre) {
        return ListQuery.normalize(nombre).trim().replaceAll("\\s+", " ");
    }

    @Transactional
    public RubroAdminDTO setActivo(Long id, boolean activo) {
        RubroEmpleo rubro = find(id);
        rubro.setActivo(activo);
        return toDto(rubroEmpleoRepository.save(rubro));
    }

    private RubroEmpleo find(Long id) {
        return rubroEmpleoRepository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Rubro no encontrado"));
    }

    private String normalize(String value) {
        String nombre = value == null ? "" : value.trim().replaceAll("\\s+", " ");
        if (nombre.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "El nombre del rubro es obligatorio");
        }
        return nombre;
    }

    private RubroAdminDTO toDto(RubroEmpleo rubro) {
        return new RubroAdminDTO(rubro.getId(), rubro.getNombreRubro(), rubro.isActivo());
    }
}
