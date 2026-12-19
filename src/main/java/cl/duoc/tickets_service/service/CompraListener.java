package cl.duoc.tickets_service.service;

import cl.duoc.tickets_service.dto.CompraMensaje;
import com.rabbitmq.client.Channel;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;

/**
 * Consumidor automático de la cola {@code compras.solicitudes} (Examen, retroalimentación de la Sumativa 3).
 *
 * <ul>
 *   <li><b>@RabbitListener:</b> procesa cada compra apenas llega, sin esperar a que alguien llame un endpoint.</li>
 *   <li><b>Retry con backoff exponencial:</b> si falla la base de datos o S3 (falla temporal), reintenta
 *       esperando 1 s, 2 s, 4 s...</li>
 *   <li><b>ACK después de guardar:</b> la confirmación es manual ({@code acknowledge-mode=manual}); el mensaje
 *       se confirma solo cuando la compra quedó guardada. Si la app se cae a mitad, RabbitMQ lo vuelve a entregar.</li>
 *   <li><b>DLQ:</b> si se agotan los reintentos o los datos son inválidos, se rechaza sin reencolar y RabbitMQ
 *       lo mueve a {@code compras.solicitudes.dlq}, de donde se puede reprocesar.</li>
 * </ul>
 */
@Slf4j
@Component
public class CompraListener {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final CompraService compraService;
    private final int maxIntentos;
    private final long esperaInicialMs;

    public CompraListener(CompraService compraService,
                          @Value("${compras.reintentos.maximo:3}") int maxIntentos,
                          @Value("${compras.reintentos.espera-inicial-ms:1000}") long esperaInicialMs) {
        this.compraService = compraService;
        this.maxIntentos = maxIntentos;
        this.esperaInicialMs = esperaInicialMs;
    }

    @RabbitListener(queues = "${cola.compras}")
    public void recibir(Message message, Channel channel) throws IOException {
        long tag = message.getMessageProperties().getDeliveryTag();

        CompraMensaje compra;
        try {
            compra = JSON.readValue(message.getBody(), CompraMensaje.class);
        } catch (RuntimeException e) {
            log.error("Mensaje con formato inválido: se envía a la DLQ", e);
            channel.basicNack(tag, false, false);
            return;
        }

        for (int intento = 1; ; intento++) {
            try {
                compraService.procesar(compra);
                channel.basicAck(tag, false); // ACK solo después de guardar en la base de datos
                log.info("ACK compra {} (intento {})", compra.getCompraId(), intento);
                return;
            } catch (IllegalArgumentException e) {
                // Datos inválidos: reintentar no lo arregla
                log.warn("Compra {} inválida ({}): se envía a la DLQ", compra.getCompraId(), e.getMessage());
                channel.basicNack(tag, false, false);
                return;
            } catch (RuntimeException e) {
                if (intento >= maxIntentos) {
                    log.error("Compra {} falló {} veces ({}): se envía a la DLQ",
                            compra.getCompraId(), intento, e.getMessage());
                    channel.basicNack(tag, false, false);
                    return;
                }
                long espera = esperaInicialMs * (1L << (intento - 1)); // 1 s, 2 s, 4 s...
                log.warn("Compra {} falló en el intento {} ({}); reintento en {} ms",
                        compra.getCompraId(), intento, e.getMessage(), espera);
                if (!esperar(espera)) {
                    // La app se está deteniendo: se devuelve el mensaje a la cola para no perderlo
                    channel.basicNack(tag, false, true);
                    return;
                }
            }
        }
    }

    private boolean esperar(long ms) {
        try {
            Thread.sleep(ms);
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }
}
