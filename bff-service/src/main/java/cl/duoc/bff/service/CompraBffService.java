package cl.duoc.bff.service;

import cl.duoc.bff.client.TicketsClient;
import cl.duoc.bff.dto.CompraMensaje;
import cl.duoc.bff.dto.CompraRequest;
import cl.duoc.bff.dto.EventoDto;
import cl.duoc.bff.dto.ResumenCompra;
import com.rabbitmq.client.GetResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Orquesta las colas de compras (Examen).
 *
 * <ul>
 *   <li><b>Productor:</b> {@link #comprar} publica la solicitud en {@code compras.solicitudes}
 *       y responde de inmediato con el resumen (evento, entradas, precio unitario y total).</li>
 *   <li><b>Consumidor:</b> {@link #consumirConfirmaciones} lee {@code compras.confirmadas},
 *       confirmando cada mensaje (ACK) recién después de agregarlo a la respuesta.</li>
 * </ul>
 */
@Service
public class CompraBffService {

    private static final Logger log = LoggerFactory.getLogger(CompraBffService.class);
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final int MAXIMO_POR_LLAMADA = 100;

    private final RabbitTemplate rabbitTemplate;
    private final TicketsClient ticketsClient;
    private final String colaCompras;
    private final String colaConfirmadas;

    public CompraBffService(RabbitTemplate rabbitTemplate, TicketsClient ticketsClient,
                            @Value("${cola.compras}") String colaCompras,
                            @Value("${cola.compras.confirmadas}") String colaConfirmadas) {
        this.rabbitTemplate = rabbitTemplate;
        this.ticketsClient = ticketsClient;
        this.colaCompras = colaCompras;
        this.colaConfirmadas = colaConfirmadas;
    }

    /**
     * Endpoint productor: valida el evento, calcula el total y publica la compra en la cola.
     */
    public ResumenCompra comprar(CompraRequest request, Jwt jwt) {
        EventoDto evento = ticketsClient.obtenerEvento(jwt, request.eventoId());
        double total = evento.precio() * request.cantidad();
        String compraId = UUID.randomUUID().toString();

        List<String> emails = jwt.getClaimAsStringList("emails");
        CompraMensaje mensaje = new CompraMensaje(compraId, evento.id(), request.cantidad(), jwt.getSubject(),
                emails == null || emails.isEmpty() ? null : emails.get(0), LocalDateTime.now().toString());

        MessageProperties propiedades = new MessageProperties();
        propiedades.setContentType(MessageProperties.CONTENT_TYPE_JSON);
        propiedades.setDeliveryMode(MessageDeliveryMode.PERSISTENT); // sobrevive a un reinicio de RabbitMQ
        propiedades.setMessageId(compraId);
        rabbitTemplate.send(colaCompras, new Message(JSON.writeValueAsBytes(mensaje), propiedades));
        log.info("Compra {} publicada en {}: {} entradas para el evento {}", compraId, colaCompras,
                request.cantidad(), evento.id());

        return new ResumenCompra(compraId, "EN_PROCESO", evento.id(), evento.nombre(), evento.fecha(),
                request.cantidad(), evento.precio(), total,
                "Compra recibida. Se está procesando y el comprobante quedará disponible en unos segundos.");
    }

    /**
     * Endpoint consumidor: lee las confirmaciones pendientes de la cola.
     */
    @SuppressWarnings("unchecked")
    public List<Map<String, Object>> consumirConfirmaciones() {
        List<Map<String, Object>> confirmaciones = new ArrayList<>();
        for (int i = 0; i < MAXIMO_POR_LLAMADA; i++) {
            Boolean hubo = rabbitTemplate.execute(channel -> {
                GetResponse respuesta = channel.basicGet(colaConfirmadas, false);
                if (respuesta == null) {
                    return false;
                }
                long tag = respuesta.getEnvelope().getDeliveryTag();
                try {
                    confirmaciones.add(JSON.readValue(respuesta.getBody(), Map.class));
                    channel.basicAck(tag, false);
                } catch (RuntimeException e) {
                    log.error("Confirmación con formato inválido: se descarta", e);
                    channel.basicNack(tag, false, false);
                }
                return true;
            });
            if (!Boolean.TRUE.equals(hubo)) {
                break;
            }
        }
        log.info("{} confirmaciones consumidas de {}", confirmaciones.size(), colaConfirmadas);
        return confirmaciones;
    }
}
