package cl.duoc.tickets_service.controller;

import cl.duoc.tickets_service.dto.EventoRequest;
import cl.duoc.tickets_service.model.Evento;
import cl.duoc.tickets_service.service.EventoService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * Eventos (Examen): se muestran a todos los usuarios autenticados y solo el ADMIN los agrega.
 */
@RestController
@RequestMapping("/api/eventos")
@RequiredArgsConstructor
public class EventoController {

    private final EventoService eventoService;

    /** Lista los eventos disponibles (ADMIN o CLIENTE). */
    @GetMapping
    public List<Evento> listar() {
        return eventoService.listar();
    }

    /** Detalle de un evento (ADMIN o CLIENTE). */
    @GetMapping("/{id}")
    public Evento obtener(@PathVariable Long id) {
        return eventoService.obtener(id);
    }

    /** Agrega un evento con nombre, fecha y precio (solo ADMIN). */
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public Evento crear(@Valid @RequestBody EventoRequest request) {
        return eventoService.crear(request);
    }
}
