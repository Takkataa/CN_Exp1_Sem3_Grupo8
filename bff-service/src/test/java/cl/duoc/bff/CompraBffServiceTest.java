package cl.duoc.bff;

import cl.duoc.bff.client.TicketsClient;
import cl.duoc.bff.dto.CompraRequest;
import cl.duoc.bff.dto.EventoDto;
import cl.duoc.bff.dto.ResumenCompra;
import cl.duoc.bff.service.CompraBffService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.security.oauth2.jwt.Jwt;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Prueba del endpoint productor: calcula el resumen y publica la compra en la cola.
 */
class CompraBffServiceTest {

    @Test
    void comprarCalculaElTotalYPublicaEnLaCola() {
        RabbitTemplate rabbit = mock(RabbitTemplate.class);
        TicketsClient tickets = mock(TicketsClient.class);
        CompraBffService servicio = new CompraBffService(rabbit, tickets, "compras.solicitudes", "compras.confirmadas");
        Jwt jwt = Jwt.withTokenValue("t").header("alg", "RS256")
                .subject("cliente-1").claim("emails", List.of("cliente@correo.cl")).build();
        when(tickets.obtenerEvento(any(), eq(1L))).thenReturn(new EventoDto(1L, "Concierto", "2027-03-10", 25000.0));

        ResumenCompra resumen = servicio.comprar(new CompraRequest(1L, 3), jwt);

        assertEquals(75000.0, resumen.total());
        assertEquals(25000.0, resumen.precioUnitario());
        assertEquals("EN_PROCESO", resumen.estado());

        ArgumentCaptor<Message> enviado = ArgumentCaptor.forClass(Message.class);
        verify(rabbit).send(eq("compras.solicitudes"), enviado.capture());
        String json = new String(enviado.getValue().getBody(), StandardCharsets.UTF_8);
        assertTrue(json.contains("\"compraId\":\"" + resumen.compraId() + "\""));
        assertTrue(json.contains("\"usuarioId\":\"cliente-1\""));
        assertTrue(json.contains("\"cantidad\":3"));
    }
}
