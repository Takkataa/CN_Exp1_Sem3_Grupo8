package cl.duoc.tickets_service.model;

import cl.duoc.tickets_service.dto.TicketMensaje;
import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * Tabla nueva de la Semana 8 ({@code ticket_procesado}), distinta a la tabla {@code tickets}
 * de las sumativas anteriores. Guarda cada mensaje que el endpoint consumidor
 * leyó de la cola 1.
 */
@Entity
@Table(name = "ticket_procesado")
@Data
@NoArgsConstructor
@AllArgsConstructor
public class TicketProcesado {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** Examen: id del mensaje (único) para no guardar dos veces el mismo mensaje. */
    @Column(unique = true, length = 36)
    private String mensajeId;

    @Column(nullable = false)
    private Long ticketId;

    @Column(nullable = false)
    private String operacion;

    private String eventoId;
    private String usuarioId;
    private Double precio;
    private String estado;
    private String rutaS3;

    /** Cuándo se publicó el mensaje en la cola. */
    private String fechaMensaje;

    /** Cuándo el consumidor lo guardó en la base de datos. */
    private LocalDateTime fechaProcesado;

    /** Convierte un mensaje de la cola en una fila de la tabla. */
    public static TicketProcesado desde(TicketMensaje mensaje) {
        TicketProcesado fila = new TicketProcesado();
        fila.setMensajeId(mensaje.getMensajeId());
        fila.setTicketId(mensaje.getTicketId());
        fila.setOperacion(mensaje.getOperacion());
        fila.setEventoId(mensaje.getEventoId());
        fila.setUsuarioId(mensaje.getUsuarioId());
        fila.setPrecio(mensaje.getPrecio());
        fila.setEstado(mensaje.getEstado());
        fila.setRutaS3(mensaje.getRutaS3());
        fila.setFechaMensaje(mensaje.getFecha());
        fila.setFechaProcesado(LocalDateTime.now());
        return fila;
    }
}
