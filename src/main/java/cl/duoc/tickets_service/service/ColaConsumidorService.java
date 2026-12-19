package cl.duoc.tickets_service.service;

import cl.duoc.tickets_service.dto.TicketMensaje;
import cl.duoc.tickets_service.model.TicketProcesado;
import cl.duoc.tickets_service.repository.TicketProcesadoRepository;
import lombok.extern.slf4j.Slf4j;
import com.rabbitmq.client.GetResponse;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.amqp.core.QueueInformation;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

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
    private static final JsonMapper JSON = JsonMapper.builder().build();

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
        int[] contadores = new int[3]; // 0 = guardados, 1 = repetidos, 2 = con error

        for (int i = 0; i < MAXIMO_POR_LLAMADA; i++) {
            // basicGet con autoAck=false: el mensaje queda "reservado" hasta confirmarlo.
            // Examen: el ACK se envía solo después de guardar en la base de datos;
            // si la app se cae antes, RabbitMQ lo vuelve a entregar.
            Boolean hubo = rabbitTemplate.execute(channel -> {
                GetResponse respuesta = channel.basicGet(colaTickets, false);
                if (respuesta == null) {
                    return false;
                }
                long tag = respuesta.getEnvelope().getDeliveryTag();
                String cuerpo = new String(respuesta.getBody(), StandardCharsets.UTF_8);
                try {
                    TicketMensaje ticket = JSON.readValue(respuesta.getBody(), TicketMensaje.class);
                    validar(ticket);
                    // Examen: idempotencia, un mismo mensaje no se guarda dos veces
                    if (ticket.getMensajeId() != null && procesadoRepository.existsByMensajeId(ticket.getMensajeId())) {
                        contadores[1]++;
                    } else {
                        procesadoRepository.save(TicketProcesado.desde(ticket));
                        contadores[0]++;
                    }
                    channel.basicAck(tag, false);
                } catch (IllegalArgumentException | tools.jackson.core.JacksonException e) {
                    // Datos inválidos: se copian a la cola 2 y recién entonces se confirma
                    productor.enviarAErrores(cuerpo, "No se pudo procesar: " + e.getMessage());
                    channel.basicAck(tag, false);
                    contadores[2]++;
                } catch (RuntimeException e) {
                    // Falla temporal (por ejemplo, la base de datos): se devuelve a la cola 1 y se detiene
                    channel.basicNack(tag, false, true);
                    throw e;
                }
                return true;
            });
            if (!Boolean.TRUE.equals(hubo)) {
                break;
            }
        }

        log.info("Cola {} procesada: {} guardados, {} repetidos, {} enviados a {}",
                colaTickets, contadores[0], contadores[1], contadores[2], colaErrores);
        Map<String, Object> resultado = new LinkedHashMap<>();
        resultado.put("colaLeida", colaTickets);
        resultado.put("procesados", contadores[0]);
        resultado.put("repetidosIgnorados", contadores[1]);
        resultado.put("enviadosAErrores", contadores[2]);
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
