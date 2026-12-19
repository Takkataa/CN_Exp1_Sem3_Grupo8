package cl.duoc.tickets_service.repository;

import cl.duoc.tickets_service.model.Evento;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface EventoRepository extends JpaRepository<Evento, Long> {

    /** Eventos ordenados por fecha (los más próximos primero). */
    List<Evento> findAllByOrderByFechaAsc();
}
