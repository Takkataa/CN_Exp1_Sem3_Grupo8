package cl.duoc.tickets_service.controller;

import cl.duoc.tickets_service.model.Compra;
import cl.duoc.tickets_service.service.CompraService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;

/**
 * Compras ya procesadas por el consumidor de la cola (Examen).
 * Un CLIENTE solo ve y descarga sus propias compras; el ADMIN ve todas y administra las colas.
 */
@RestController
@RequestMapping("/api/compras")
@RequiredArgsConstructor
public class CompraController {

    private final CompraService compraService;

    /** Todas las compras (solo ADMIN). */
    @GetMapping
    public List<Compra> listarTodas() {
        return compraService.listarTodas();
    }

    /** Compras del usuario del token (ADMIN o CLIENTE). */
    @GetMapping("/mias")
    public List<Compra> mias(Authentication auth) {
        return compraService.listarDe(auth.getName());
    }

    /** Monitoreo de las colas de compras: mensajes pendientes, consumidores y DLQ (solo ADMIN). */
    @GetMapping("/colas/estado")
    public Map<String, Object> estadoColas() {
        return compraService.estadoColas();
    }

    /** Reprocesa las compras que quedaron en la DLQ (solo ADMIN). */
    @PostMapping("/errores/reintentar")
    public Map<String, Object> reintentarErrores() {
        return Map.of("reenviados", compraService.reintentarErrores());
    }

    /** Estado de una compra: 404 mientras sigue en la cola, la compra cuando ya se guardó. */
    @GetMapping("/{compraId}")
    public Compra obtener(@PathVariable String compraId, Authentication auth) {
        Compra compra = compraService.obtener(compraId);
        validarDueno(compra, auth);
        return compra;
    }

    /** Descarga el comprobante PDF de la compra desde Amazon S3. */
    @GetMapping("/{compraId}/comprobante")
    public ResponseEntity<byte[]> comprobante(@PathVariable String compraId, Authentication auth) {
        Compra compra = compraService.obtener(compraId);
        validarDueno(compra, auth);
        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_PDF)
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment().filename("comprobante-" + compraId + ".pdf").build().toString())
                .body(compraService.comprobante(compra));
    }

    private void validarDueno(Compra compra, Authentication auth) {
        boolean admin = auth.getAuthorities().stream().anyMatch(a -> "ROLE_ADMIN".equals(a.getAuthority()));
        if (!admin && !auth.getName().equals(compra.getUsuarioId())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Solo puede ver sus propias compras");
        }
    }
}
