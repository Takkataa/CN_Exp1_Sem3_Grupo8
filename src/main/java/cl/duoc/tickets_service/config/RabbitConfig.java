package cl.duoc.tickets_service.config;

import org.springframework.amqp.core.Queue;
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
    @Bean
    public MessageConverter messageConverter() {
        return new JacksonJsonMessageConverter("cl.duoc.tickets_service.dto");
    }
}
