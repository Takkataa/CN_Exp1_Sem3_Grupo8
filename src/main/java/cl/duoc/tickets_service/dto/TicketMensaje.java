package cl.duoc.tickets_service.dto;

import cl.duoc.tickets_service.model.Ticket;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;
import java.util.UUID;

/**
 * Mensaje que se publica en la cola 1 con los datos de un ticket (Semana 8).
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class TicketMensaje {

    /** Examen: identificador único del mensaje (UUID), usado para la idempotencia del consumidor. */
    private String mensajeId;

    private Long ticketId;
    /** Qué le pasó al ticket: GENERADO, MODIFICADO, SUBIDO_S3 o ELIMINADO. */
    private String operacion;
    private String eventoId;
    private String usuarioId;
    private Double precio;
    private String estado;
    private String rutaS3;
    /** Momento en que se publicó el mensaje (ISO-8601). */
    private String fecha;

    /** Arma el mensaje a partir de un ticket y la operación realizada. */
    public static TicketMensaje desde(Ticket ticket, String operacion) {
        return new TicketMensaje(
                UUID.randomUUID().toString(),
                ticket.getId(),
                operacion,
                ticket.getEventoId(),
                ticket.getUsuarioId(),
                ticket.getPrecio(),
                ticket.getEstado(),
                ticket.getRutaS3(),
                LocalDateTime.now().toString());
    }
}
