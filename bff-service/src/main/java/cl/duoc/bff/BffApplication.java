package cl.duoc.bff;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * BFF (Backend for Frontend) de la venta de entradas (Examen).
 *
 * <p>Es la única puerta del frontend: muestra y agrega eventos (llamando a tickets-service),
 * <b>produce</b> las solicitudes de compra en RabbitMQ y <b>consume</b> las confirmaciones.
 */
@SpringBootApplication
public class BffApplication {

    public static void main(String[] args) {
        SpringApplication.run(BffApplication.class, args);
    }
}
