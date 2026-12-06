package uy.ccisj.api.socio;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import uy.ccisj.api.domain.EstadoMorosidad;

public interface SocioRepository extends JpaRepository<Socio, Long> {
    @EntityGraph(attributePaths = {"usuario", "direccion", "rubro"})
    List<Socio> findAllByOrderByRazonSocialAsc();

    @EntityGraph(attributePaths = {"usuario", "direccion", "rubro"})
    @Override
    Optional<Socio> findById(Long id);

    boolean existsByRutIgnoreCase(String rut);

    boolean existsByRutIgnoreCaseAndIdNot(String rut, Long id);

    Optional<Socio> findByUsuarioId(Long usuarioId);

    @EntityGraph(attributePaths = {"usuario"})
    @Query("""
            select s from Socio s
            join s.usuario u
            where u.activo = true
              and s.estadoMorosidad <> uy.ccisj.api.domain.EstadoMorosidad.INACTIVO
              and s.accesoHabilitado = true
            order by s.razonSocial asc
            """)
    List<Socio> findActivosWithUsuario();

    @EntityGraph(attributePaths = {"usuario"})
    @Query("""
            select s from Socio s
            join s.usuario u
            where u.activo = true
              and s.estadoMorosidad <> uy.ccisj.api.domain.EstadoMorosidad.INACTIVO
              and s.accesoHabilitado = true
              and s.esDirectivo = true
            order by s.razonSocial asc
            """)
    List<Socio> findDirectivosActivosWithUsuario();

    @Query("""
            select count(s) from Socio s
            join s.usuario u
            where u.activo = true
              and s.estadoMorosidad <> :inactivo
              and s.accesoHabilitado = true
            """)
    long countActivos(EstadoMorosidad inactivo);

    @Query("""
            select count(s) from Socio s
            join s.usuario u
            where u.activo = true
              and s.estadoMorosidad <> :inactivo
              and s.accesoHabilitado = true
              and s.esDirectivo = true
            """)
    long countDirectivosActivos(EstadoMorosidad inactivo);

    @EntityGraph(attributePaths = {"usuario"})
    @Query("""
            select s from Socio s
            join s.usuario u
            where u.activo = true
              and s.estadoMorosidad <> uy.ccisj.api.domain.EstadoMorosidad.INACTIVO
              and s.accesoHabilitado = true
              and s.fechaAniversario is not null
              and month(s.fechaAniversario) = :month
              and day(s.fechaAniversario) in :days
            order by s.razonSocial asc
            """)
    List<Socio> findActivosWithAnniversaryOn(
            @Param("month") int month,
            @Param("days") List<Integer> days);
}
