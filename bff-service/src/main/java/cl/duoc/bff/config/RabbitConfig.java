package cl.duoc.bff.config;

import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Colas que usa el BFF (Examen). Se declaran con los mismos argumentos que en tickets-service,
 * así existen aunque el BFF arranque primero.
 */
@Configuration
public class RabbitConfig {

    /** Solicitudes de compra: el BFF las produce. Las rechazadas van a la DLQ. */
    @Bean
    public Queue colaCompras(@Value("${cola.compras}") String nombre, @Value("${cola.compras.dlq}") String dlq) {
        return QueueBuilder.durable(nombre)
                .withArgument("x-dead-letter-exchange", "")
                .withArgument("x-dead-letter-routing-key", dlq)
                .build();
    }

    @Bean
    public Queue colaComprasDlq(@Value("${cola.compras.dlq}") String nombre) {
        return QueueBuilder.durable(nombre).build();
    }

    /** Confirmaciones: las produce tickets-service y el BFF las consume. */
    @Bean
    public Queue colaComprasConfirmadas(@Value("${cola.compras.confirmadas}") String nombre) {
        return QueueBuilder.durable(nombre).build();
    }
}
