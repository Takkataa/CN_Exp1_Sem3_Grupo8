package cl.duoc.tickets_service.controller;

import cl.duoc.tickets_service.model.TicketProcesado;
import cl.duoc.tickets_service.service.ColaConsumidorService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * Endpoints de las colas (Semana 8). Solo ADMIN (ver SecurityConfig).
 *
 * <ul>
 *   <li>{@code POST /api/tickets/cola/procesar}: consume la cola 1 y guarda en la tabla ticket_procesado.</li>
 *   <li>{@code GET  /api/tickets/cola/estado}: mensajes pendientes en cada cola.</li>
 *   <li>{@code GET  /api/tickets/cola/procesados}: filas guardadas en ticket_procesado.</li>
 * </ul>
 */
@RestController
@RequestMapping("/api/tickets/cola")
@RequiredArgsConstructor
public class ColaController {

    private final ColaConsumidorService consumidor;

    @PostMapping("/procesar")
    public ResponseEntity<Map<String, Object>> procesar() {
        return ResponseEntity.ok(consumidor.procesarCola());
    }

    @GetMapping("/estado")
    public ResponseEntity<Map<String, Object>> estado() {
        return ResponseEntity.ok(consumidor.estadoColas());
    }

    @GetMapping("/procesados")
    public ResponseEntity<List<TicketProcesado>> procesados() {
        return ResponseEntity.ok(consumidor.listarProcesados());
    }
}
