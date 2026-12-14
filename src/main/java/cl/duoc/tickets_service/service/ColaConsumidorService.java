package cl.duoc.tickets_service.service;

import cl.duoc.tickets_service.dto.TicketMensaje;
import cl.duoc.tickets_service.model.TicketProcesado;
import cl.duoc.tickets_service.repository.TicketProcesadoRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.QueueInformation;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Consumidor de la cola 1 (Semana 8).
 *
 * <p>No usa {@code @RabbitListener}: la instrucción pide un <b>endpoint</b> que consuma
 * los mensajes. Así los mensajes se quedan en la cola hasta que se llama al endpoint,
 * y se puede ver en la consola de RabbitMQ cómo la cola se llena y luego se vacía.
 */
@Slf4j
@Service
public class ColaConsumidorService {

    /** Tope de mensajes por llamada, para que una cola muy grande no bloquee la petición. */
    private static final int MAXIMO_POR_LLAMADA = 500;

    private final RabbitTemplate rabbitTemplate;
    private final AmqpAdmin amqpAdmin;
    private final TicketProcesadoRepository procesadoRepository;
    private final ColaProductorService productor;
    private final String colaTickets;
    private final String colaErrores;

    public ColaConsumidorService(RabbitTemplate rabbitTemplate,
                                 AmqpAdmin amqpAdmin,
                                 TicketProcesadoRepository procesadoRepository,
                                 ColaProductorService productor,
                                 @Value("${cola.tickets}") String colaTickets,
                                 @Value("${cola.errores}") String colaErrores) {
        this.rabbitTemplate = rabbitTemplate;
        this.amqpAdmin = amqpAdmin;
        this.procesadoRepository = procesadoRepository;
        this.productor = productor;
        this.colaTickets = colaTickets;
        this.colaErrores = colaErrores;
    }

    /**
     * Lee todos los mensajes pendientes de la cola 1 y los guarda en la tabla
     * {@code ticket_procesado}. Los que no se pueden procesar se envían a la cola 2.
     *
     * @return cuántos se guardaron y cuántos se enviaron a errores
     */
    public Map<String, Object> procesarCola() {
        int procesados = 0;
        int conError = 0;

        for (int i = 0; i < MAXIMO_POR_LLAMADA; i++) {
            // receive() saca un mensaje de la cola; devuelve null si está vacía
            Message mensaje = rabbitTemplate.receive(colaTickets);
            if (mensaje == null) {
                break;
            }
            try {
                Object contenido = rabbitTemplate.getMessageConverter().fromMessage(mensaje);
                if (!(contenido instanceof TicketMensaje ticket)) {
                    throw new IllegalArgumentException("El mensaje no tiene el formato de un ticket");
                }
                validar(ticket);
                procesadoRepository.save(TicketProcesado.desde(ticket));
                procesados++;
            } catch (Exception e) {
                // El mensaje ya salió de la cola 1: se guarda en la cola 2 para no perderlo
                String cuerpo = new String(mensaje.getBody(), StandardCharsets.UTF_8);
                productor.enviarAErrores(cuerpo, "No se pudo procesar: " + e.getMessage());
                conError++;
            }
        }

        log.info("Cola {} procesada: {} guardados, {} enviados a {}", colaTickets, procesados, conError, colaErrores);
        Map<String, Object> resultado = new LinkedHashMap<>();
        resultado.put("colaLeida", colaTickets);
        resultado.put("procesados", procesados);
        resultado.put("enviadosAErrores", conError);
        resultado.put("colaErrores", colaErrores);
        return resultado;
    }

    /** Cantidad de mensajes que esperan en cada cola. */
    public Map<String, Object> estadoColas() {
        Map<String, Object> estado = new LinkedHashMap<>();
        estado.put(colaTickets, mensajesEn(colaTickets));
        estado.put(colaErrores, mensajesEn(colaErrores));
        return estado;
    }

    /** Filas guardadas en la tabla ticket_procesado, las más recientes primero. */
    public List<TicketProcesado> listarProcesados() {
        return procesadoRepository.findAllByOrderByIdDesc();
    }

    private long mensajesEn(String cola) {
        QueueInformation info = amqpAdmin.getQueueInfo(cola);
        return info == null ? 0 : info.getMessageCount();
    }

    /** Un mensaje sin ticket, sin evento o con precio inválido no se guarda. */
    private void validar(TicketMensaje ticket) {
        if (ticket.getTicketId() == null) {
            throw new IllegalArgumentException("El mensaje no trae ticketId");
        }
        if (ticket.getEventoId() == null || ticket.getEventoId().isBlank()) {
            throw new IllegalArgumentException("El mensaje no trae eventoId");
        }
        if (ticket.getPrecio() == null || ticket.getPrecio() <= 0) {
            throw new IllegalArgumentException("El precio debe ser mayor a 0");
        }
        if (ticket.getOperacion() == null) {
            throw new IllegalArgumentException("El mensaje no trae la operación");
        }
    }
}
