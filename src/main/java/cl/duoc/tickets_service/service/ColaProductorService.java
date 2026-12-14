package cl.duoc.tickets_service.service;

import cl.duoc.tickets_service.dto.TicketError;
import cl.duoc.tickets_service.dto.TicketMensaje;
import cl.duoc.tickets_service.model.Ticket;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.AmqpException;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;

/**
 * Productor de mensajes (Semana 8): el componente que transmite mensajes a las dos colas.
 *
 * <ul>
 *   <li>{@link #enviarACola(Ticket, String)}: publica los datos del ticket en la cola 1.</li>
 *   <li>{@link #enviarAErrores(String, String)}: publica un ticket fallido en la cola 2.</li>
 * </ul>
 *
 * Si RabbitMQ no está disponible, el error se registra en el log pero la operación
 * del ticket no se cae: la cola es un registro asíncrono, no parte de la respuesta.
 */
@Slf4j
@Service
public class ColaProductorService {

    private final RabbitTemplate rabbitTemplate;
    private final String colaTickets;
    private final String colaErrores;

    public ColaProductorService(RabbitTemplate rabbitTemplate,
                                @Value("${cola.tickets}") String colaTickets,
                                @Value("${cola.errores}") String colaErrores) {
        this.rabbitTemplate = rabbitTemplate;
        this.colaTickets = colaTickets;
        this.colaErrores = colaErrores;
    }

    /**
     * Envía los datos del ticket a la cola 1. Si no se puede publicar,
     * los datos se envían a la cola 2 con el motivo.
     */
    public void enviarACola(Ticket ticket, String operacion) {
        TicketMensaje mensaje = TicketMensaje.desde(ticket, operacion);
        try {
            // Exchange por defecto: la "routing key" es el nombre de la cola
            rabbitTemplate.convertAndSend(colaTickets, mensaje);
            log.info("Ticket {} enviado a la cola {} ({})", ticket.getId(), colaTickets, operacion);
        } catch (AmqpException e) {
            log.error("No se pudo publicar el ticket {} en la cola {}", ticket.getId(), colaTickets, e);
            enviarAErrores(mensaje.toString(), "No se pudo publicar en " + colaTickets + ": " + e.getMessage());
        }
    }

    /** Envía un ticket fallido a la cola 2, con sus datos y el motivo del error. */
    public void enviarAErrores(String datos, String motivo) {
        TicketError error = new TicketError(datos, motivo, LocalDateTime.now().toString());
        try {
            rabbitTemplate.convertAndSend(colaErrores, error);
            log.warn("Ticket enviado a la cola de errores {}: {}", colaErrores, motivo);
        } catch (AmqpException e) {
            log.error("No se pudo publicar en la cola de errores {}", colaErrores, e);
        }
    }
}
