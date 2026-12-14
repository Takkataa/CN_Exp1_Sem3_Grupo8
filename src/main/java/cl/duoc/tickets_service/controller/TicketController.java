package cl.duoc.tickets_service.controller;

import cl.duoc.tickets_service.dto.TicketRequest;
import cl.duoc.tickets_service.model.Ticket;
import cl.duoc.tickets_service.service.TicketService;
import cl.duoc.tickets_service.dto.TicketUpdateRequest;
import cl.duoc.tickets_service.dto.EstadisticasEventoResponse;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.Resource;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDate;
import java.util.List;

/**
 * Controlador REST que expone los endpoints del microservicio de tickets.
 *
 * <p>Su única responsabilidad es recibir las peticiones HTTP, validar la entrada
 * y delegar la lógica de negocio a {@link TicketService}.
 *
 * <p>Resumen de endpoints (todos bajo {@code /api/tickets}):
 * <ul>
 *   <li>{@code POST   /}                       crea un ticket y genera su PDF.</li>
 *   <li>{@code GET    /evento/{eventoId}}      lista los tickets de un evento.</li>
 *   <li>{@code GET    /usuario/{usuarioId}}    lista los tickets de un usuario.</li>
 *   <li>{@code GET    /evento/{eventoId}/descargar}   ZIP con los PDF de un evento.</li>
 *   <li>{@code GET    /usuario/{usuarioId}/descargar} ZIP con los PDF de un usuario.</li>
 *   <li>{@code GET    /historial}              historial con filtros opcionales (evento, usuario, estado, fechas).</li>
 *   <li>{@code GET    /estadisticas}           estadísticas de ventas y reservas de todos los eventos.</li>
 *   <li>{@code GET    /evento/{eventoId}/estadisticas} estadísticas de un evento.</li>
 *   <li>{@code GET    /{id}}                   obtiene un ticket por su id.</li>
 *   <li>{@code POST   /{id}/subir}             sube (o vuelve a subir) el PDF a S3.</li>
 *   <li>{@code GET    /{id}/descargar}         descarga el PDF del ticket desde S3.</li>
 *   <li>{@code PUT    /{id}}                   modifica precio y/o estado.</li>
 *   <li>{@code DELETE /{id}}                   elimina el ticket y su PDF.</li>
 * </ul>
 */
@RestController             // Controlador cuyas respuestas se serializan a JSON
@RequestMapping ("/api/tickets") // Prefijo común para todas las rutas de esta clase
@RequiredArgsConstructor    // Lombok: constructor con los campos final (inyección de dependencias)
public class TicketController {

    /** Servicio con la lógica de negocio; Spring lo inyecta por constructor. */
    private final TicketService ticketService;

    /**
     * Crea un nuevo ticket y genera su PDF.
     *
     * @param request datos del ticket; {@code @Valid} activa las validaciones del DTO
     *                y {@code @RequestBody} indica que vienen en el cuerpo JSON
     * @return 201 Created con el ticket creado
     */
    @PostMapping
    public ResponseEntity<Ticket> generarTicket(@Valid @RequestBody TicketRequest request) {

        Ticket ticket = ticketService.generarTicket(request);

        return ResponseEntity.status(HttpStatus.CREATED).body(ticket);
    }

    /**
     * Lista todos los tickets de un evento.
     *
     * @param eventoId id del evento, tomado de la URL
     * @return 200 OK con la lista (puede venir vacía)
     */
    @GetMapping("/evento/{eventoId}")
    public ResponseEntity<List<Ticket>> listarPorEvento(@PathVariable String eventoId) {
        return ResponseEntity.ok(ticketService.listarPorEvento(eventoId));
    }

    /**
     * Lista todos los tickets de un usuario.
     *
     * @param usuarioId id del usuario, tomado de la URL
     * @return 200 OK con la lista (puede venir vacía)
     */
    @GetMapping("/usuario/{usuarioId}")
    public ResponseEntity<List<Ticket>> listarPorUsuario(@PathVariable String usuarioId) {
        return ResponseEntity.ok(ticketService.listarPorUsuario(usuarioId));
    }

    /**
     * Descarga en un ZIP todos los PDF de un usuario (Semana 6).
     *
     * @param usuarioId id del usuario
     * @return 200 OK con el ZIP, o 404 si el usuario no tiene tickets en S3
     */
    @GetMapping("/usuario/{usuarioId}/descargar")
    public ResponseEntity<byte[]> descargarPorUsuario(@PathVariable String usuarioId, Authentication auth) {
        validarDueno(usuarioId, auth); // Semana 8: un cliente solo descarga sus propios tickets
        byte[] zip = ticketService.generarZip(ticketService.listarPorUsuario(usuarioId));
        return respuestaZip(zip, "tickets-usuario-" + usuarioId + ".zip");
    }

    /**
     * Descarga en un ZIP todos los PDF de un evento (Semana 6).
     *
     * @param eventoId id del evento
     * @return 200 OK con el ZIP, o 404 si el evento no tiene tickets en S3
     */
    @GetMapping("/evento/{eventoId}/descargar")
    public ResponseEntity<byte[]> descargarPorEvento(@PathVariable String eventoId, Authentication auth) {
        List<Ticket> tickets = ticketService.listarPorEvento(eventoId);
        // Semana 8: un cliente solo recibe sus propios tickets del evento
        if (!esAdmin(auth)) {
            tickets = tickets.stream()
                    .filter(t -> auth.getName().equals(t.getUsuarioId()))
                    .toList();
        }
        byte[] zip = ticketService.generarZip(tickets);
        return respuestaZip(zip, "tickets-evento-" + eventoId + ".zip");
    }

    /**
     * Consulta el historial de tickets generados con filtros opcionales.
     * Ejemplo: {@code /api/tickets/historial?eventoId=evento123&estado=VENDIDO&desde=2026-11-01&hasta=2026-11-30}
     *
     * @param eventoId  filtra por evento (opcional)
     * @param usuarioId filtra por usuario (opcional)
     * @param estado    filtra por estado: RESERVADO, VENDIDO o CANCELADO (opcional)
     * @param desde     fecha inicial en formato yyyy-MM-dd, inclusive (opcional)
     * @param hasta     fecha final en formato yyyy-MM-dd, inclusive (opcional)
     * @return 200 OK con la lista (puede venir vacía)
     */
    @GetMapping("/historial")
    public ResponseEntity<List<Ticket>> historial(
            @RequestParam(required = false) String eventoId,
            @RequestParam(required = false) String usuarioId,
            @RequestParam(required = false) String estado,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate desde,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate hasta) {
        return ResponseEntity.ok(ticketService.consultarHistorial(eventoId, usuarioId, estado, desde, hasta));
    }

    /**
     * Estadísticas de ventas y reservas de todos los eventos.
     *
     * @return 200 OK con una entrada por evento
     */
    @GetMapping("/estadisticas")
    public ResponseEntity<List<EstadisticasEventoResponse>> estadisticasGenerales() {
        return ResponseEntity.ok(ticketService.estadisticasGenerales());
    }

    /**
     * Estadísticas de ventas y reservas de un evento.
     *
     * @param eventoId id del evento
     * @return 200 OK con las estadísticas (en 0 si el evento no tiene tickets)
     */
    @GetMapping("/evento/{eventoId}/estadisticas")
    public ResponseEntity<EstadisticasEventoResponse> estadisticasPorEvento(@PathVariable String eventoId) {
        return ResponseEntity.ok(ticketService.estadisticasPorEvento(eventoId));
    }

    /**
     * Obtiene un ticket por su id.
     *
     * @param id id del ticket
     * @return 200 OK con el ticket, o 404 si no existe
     */
    @GetMapping("/{id}")
    public ResponseEntity<Ticket> obtenerPorId(@PathVariable Long id) {
        return ResponseEntity.ok(ticketService.obtenerPorId(id));
    }

    /**
     * Sube (o vuelve a subir) a S3 el PDF de un ticket que ya está en el EFS.
     *
     * @param id id del ticket
     * @return 200 OK con el ticket y su ruta de S3, o 404 si el ticket o su PDF no existen
     */
    @PostMapping("/{id}/subir")
    public ResponseEntity<Ticket> subirAS3(@PathVariable Long id) {
        return ResponseEntity.ok(ticketService.subirTicketAS3(id));
    }

    /**
     * Descarga desde S3 el PDF de un ticket.
     *
     * @param id id del ticket
     * @return 200 OK con el archivo PDF, o 404 si el ticket o su archivo no existen
     */
    @GetMapping("/{id}/descargar")
    public ResponseEntity<Resource> descargar(@PathVariable Long id, Authentication auth) {
        Ticket ticket = ticketService.obtenerPorId(id);
        validarDueno(ticket.getUsuarioId(), auth); // Semana 8: control por dueño
        Resource pdf = ticketService.obtenerPdf(id);

        // "attachment" le indica al navegador que descargue el archivo
        // (en vez de mostrarlo) y con qué nombre guardarlo
        ContentDisposition disposition = ContentDisposition.attachment()
                .filename(ticket.getNombreArchivo())
                .build();

        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_PDF) // Content-Type: application/pdf
                .header(HttpHeaders.CONTENT_DISPOSITION, disposition.toString())
                .body(pdf);
    }

    /**
     * Modifica el precio y/o el estado de un ticket y regenera su PDF.
     *
     * @param id      id del ticket a modificar
     * @param request campos a cambiar (los que vengan en null no se modifican)
     * @return 200 OK con el ticket actualizado, o 404 si no existe
     */
    @PutMapping("/{id}")
    public ResponseEntity<Ticket> modificarTicket(@PathVariable Long id,
                                                  @Valid @RequestBody TicketUpdateRequest request) {
        return ResponseEntity.ok(ticketService.modificarTicket(id, request));
    }

    /**
     * Elimina un ticket y su PDF.
     *
     * @param id id del ticket a eliminar
     * @return 204 No Content si se eliminó, o 404 si no existe
     */
    @DeleteMapping("/{id}")
    public ResponseEntity<Void> eliminarTicket(@PathVariable Long id) {
        ticketService.eliminarTicket(id);
        return ResponseEntity.noContent().build();
    }

    /**
     * Arma la respuesta HTTP para descargar un ZIP con el nombre indicado.
     */
    private ResponseEntity<byte[]> respuestaZip(byte[] zip, String nombre) {
        ContentDisposition disposition = ContentDisposition.attachment()
                .filename(nombre)
                .build();
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType("application/zip"))
                .header(HttpHeaders.CONTENT_DISPOSITION, disposition.toString())
                .body(zip);
    }

    /**
     * Control por dueño (Semana 8, observación del profesor): además del rol,
     * se revisa que el ticket pertenezca al usuario del token.
     * El usuario se identifica con el claim "sub" del JWT (Id. de objeto en Azure AD B2C),
     * que Spring entrega en {@code auth.getName()}. ADMIN puede ver todos.
     *
     * @throws ResponseStatusException 403 si un cliente pide tickets de otro usuario
     */
    private void validarDueno(String usuarioIdDelTicket, Authentication auth) {
        if (esAdmin(auth)) {
            return;
        }
        if (!auth.getName().equals(usuarioIdDelTicket)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "Solo puedes descargar tus propios tickets");
        }
    }

    private boolean esAdmin(Authentication auth) {
        return auth.getAuthorities().stream()
                .anyMatch(a -> "ROLE_ADMIN".equals(a.getAuthority()));
    }
}
