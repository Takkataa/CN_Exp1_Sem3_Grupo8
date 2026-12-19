package cl.duoc.tickets_service.repository;

import cl.duoc.tickets_service.model.TicketProcesado;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface TicketProcesadoRepository extends JpaRepository<TicketProcesado, Long> {

    /** Los más recientes primero, para mostrarlos en el endpoint de consulta. */
    List<TicketProcesado> findAllByOrderByIdDesc();

    /** Examen: idempotencia del consumidor de la cola 1. */
    boolean existsByMensajeId(String mensajeId);
}
