package cl.duoc.tickets_service.service;

import cl.duoc.tickets_service.dto.EventoRequest;
import cl.duoc.tickets_service.exception.TicketNotFoundException;
import cl.duoc.tickets_service.model.Evento;
import cl.duoc.tickets_service.repository.EventoRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * Eventos disponibles para la venta de entradas (Examen).
 */
@Service
@RequiredArgsConstructor
public class EventoService {

    private final EventoRepository eventoRepository;

    public List<Evento> listar() {
        return eventoRepository.findAllByOrderByFechaAsc();
    }

    public Evento obtener(Long id) {
        return eventoRepository.findById(id)
                .orElseThrow(() -> new TicketNotFoundException("No existe el evento " + id));
    }

    public Evento crear(EventoRequest request) {
        Evento evento = new Evento(null, request.nombre().trim(), request.fecha(), request.precio());
        return eventoRepository.save(evento);
    }
}
