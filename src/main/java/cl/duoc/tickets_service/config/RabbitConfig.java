package cl.duoc.tickets_service.config;

import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.support.converter.JacksonJsonMessageConverter;
import org.springframework.amqp.support.converter.MessageConverter;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Configuración de RabbitMQ (Semana 8).
 *
 * <p>Declara las dos colas del sistema. Spring las crea automáticamente en RabbitMQ
 * la primera vez que la app se conecta, por eso aparecen solas en la consola web
 * (pestaña Queues) sin crearlas a mano.
 *
 * <ul>
 *   <li><b>Cola 1</b> ({@code tickets.cola}): datos de cada ticket generado, modificado o eliminado.</li>
 *   <li><b>Cola 2</b> ({@code tickets.errores}): tickets que fallaron, con el motivo del error.</li>
 * </ul>
 *
 * Ambas son <b>durables</b>: si RabbitMQ se reinicia, las colas siguen existiendo.
 */
@Configuration
public class RabbitConfig {

    @Bean
    public Queue colaTickets(@Value("${cola.tickets}") String nombre) {
        return new Queue(nombre, true); // true = durable
    }

    @Bean
    public Queue colaErrores(@Value("${cola.errores}") String nombre) {
        return new Queue(nombre, true);
    }

    /**
     * Los mensajes viajan en formato JSON (legibles en la consola de RabbitMQ)
     * en vez de serialización binaria de Java. Spring Boot usa este converter
     * automáticamente en el RabbitTemplate.
     *
     * <p>Por seguridad, al leer un mensaje el converter solo reconstruye clases de
     * paquetes declarados como confiables. Se confía únicamente en los DTO del proyecto
     * (TicketMensaje y TicketError); cualquier otro tipo se rechaza y va a la cola de errores.
     */
    /**
     * Examen: cola de solicitudes de compra (la llena el BFF).
     * Si un mensaje se rechaza después de los reintentos, RabbitMQ lo mueve a la DLQ
     * gracias a los argumentos x-dead-letter-*. El BFF declara la cola con los mismos argumentos.
     */
    @Bean
    public Queue colaCompras(@Value("${cola.compras}") String nombre, @Value("${cola.compras.dlq}") String dlq) {
        return QueueBuilder.durable(nombre)
                .withArgument("x-dead-letter-exchange", "")
                .withArgument("x-dead-letter-routing-key", dlq)
                .build();
    }

    /** Examen: dead letter queue con las compras que fallaron después de todos los reintentos. */
    @Bean
    public Queue colaComprasDlq(@Value("${cola.compras.dlq}") String nombre) {
        return QueueBuilder.durable(nombre).build();
    }

    /** Examen: confirmaciones de compras guardadas (las consume el endpoint del BFF). */
    @Bean
    public Queue colaComprasConfirmadas(@Value("${cola.compras.confirmadas}") String nombre) {
        return QueueBuilder.durable(nombre).build();
    }

    @Bean
    public MessageConverter messageConverter() {
        return new JacksonJsonMessageConverter("cl.duoc.tickets_service.dto");
    }
}
