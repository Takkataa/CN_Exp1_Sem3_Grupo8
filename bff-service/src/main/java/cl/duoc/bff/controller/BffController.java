package cl.duoc.bff.controller;

import cl.duoc.bff.client.TicketsClient;
import cl.duoc.bff.dto.CompraRequest;
import cl.duoc.bff.dto.EventoDto;
import cl.duoc.bff.dto.ResumenCompra;
import cl.duoc.bff.service.CompraBffService;
import jakarta.validation.Valid;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.client.HttpClientErrorException;

import java.util.List;
import java.util.Map;

/**
 * Endpoints del BFF que usa el frontend (Examen).
 */
@RestController
@RequestMapping("/api/bff")
public class BffController {

    private final TicketsClient ticketsClient;
    private final CompraBffService compraService;

    public BffController(TicketsClient ticketsClient, CompraBffService compraService) {
        this.ticketsClient = ticketsClient;
        this.compraService = compraService;
    }

    /** Eventos disponibles con nombre, fecha y precio (ADMIN o CLIENTE). */
    @GetMapping("/eventos")
    public List<EventoDto> eventos(@AuthenticationPrincipal Jwt jwt) {
        return ticketsClient.listarEventos(jwt);
    }

    /** Agrega un evento (solo ADMIN; tickets-service valida los datos). */
    @PostMapping("/eventos")
    @ResponseStatus(HttpStatus.CREATED)
    public EventoDto crearEvento(@RequestBody Map<String, Object> evento, @AuthenticationPrincipal Jwt jwt) {
        return ticketsClient.crearEvento(jwt, evento);
    }

    /** PRODUCE: publica la compra en la cola y devuelve el resumen (202 Accepted). */
    @PostMapping("/compras")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public ResumenCompra comprar(@Valid @RequestBody CompraRequest request, @AuthenticationPrincipal Jwt jwt) {
        return compraService.comprar(request, jwt);
    }

    /** CONSUME: lee las confirmaciones de la cola compras.confirmadas (solo ADMIN). */
    @GetMapping("/compras/confirmaciones")
    public Map<String, Object> confirmaciones() {
        List<Map<String, Object>> lista = compraService.consumirConfirmaciones();
        return Map.of("consumidas", lista.size(), "confirmaciones", lista);
    }

    /** Compras del usuario del token. */
    @GetMapping("/compras")
    public List<Map<String, Object>> misCompras(@AuthenticationPrincipal Jwt jwt) {
        return ticketsClient.misCompras(jwt);
    }

    /** Estado de una compra: EN_PROCESO mientras sigue en la cola, CONFIRMADA cuando ya se guardó. */
    @GetMapping("/compras/{compraId}")
    public Map<String, Object> compra(@PathVariable String compraId, @AuthenticationPrincipal Jwt jwt) {
        try {
            return ticketsClient.obtenerCompra(jwt, compraId);
        } catch (HttpClientErrorException.NotFound e) {
            return Map.of("compraId", compraId, "estado", "EN_PROCESO");
        }
    }

    /** Comprobante PDF de la compra (guardado en Amazon S3). */
    @GetMapping("/compras/{compraId}/comprobante")
    public ResponseEntity<byte[]> comprobante(@PathVariable String compraId, @AuthenticationPrincipal Jwt jwt) {
        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_PDF)
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment().filename("comprobante-" + compraId + ".pdf").build().toString())
                .body(ticketsClient.comprobante(jwt, compraId));
    }
}
