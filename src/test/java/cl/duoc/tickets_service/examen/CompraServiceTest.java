package cl.duoc.tickets_service.examen;

import cl.duoc.tickets_service.dto.CompraMensaje;
import cl.duoc.tickets_service.model.Compra;
import cl.duoc.tickets_service.model.Evento;
import cl.duoc.tickets_service.repository.CompraRepository;
import cl.duoc.tickets_service.repository.EventoRepository;
import cl.duoc.tickets_service.service.CompraService;
import cl.duoc.tickets_service.service.S3Service;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.amqp.rabbit.core.RabbitTemplate;

import java.time.LocalDate;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Examen: cálculo del total, comprobante en S3 e idempotencia del consumidor.
 */
class CompraServiceTest {

    private final CompraRepository compras = mock(CompraRepository.class);
    private final EventoRepository eventos = mock(EventoRepository.class);
    private final S3Service s3 = mock(S3Service.class);
    private final RabbitTemplate rabbit = mock(RabbitTemplate.class);
    private CompraService servicio;

    @BeforeEach
    void preparar() {
        servicio = new CompraService(compras, eventos, s3, rabbit, mock(AmqpAdmin.class),
                "compras.solicitudes", "compras.solicitudes.dlq", "compras.confirmadas");
        when(eventos.findById(1L)).thenReturn(Optional.of(new Evento(1L, "Concierto", LocalDate.of(2027, 3, 10), 25000.0)));
        when(compras.save(any(Compra.class))).thenAnswer(i -> i.getArgument(0));
    }

    private CompraMensaje mensaje(int cantidad) {
        return new CompraMensaje("c-1", 1L, cantidad, "u1", "u1@correo.cl", "2026-12-19T10:00");
    }

    @Test
    void compraNuevaCalculaElTotalSubeElComprobanteYConfirma() {
        when(compras.findByCompraId("c-1")).thenReturn(Optional.empty());

        Compra compra = servicio.procesar(mensaje(3));

        assertEquals(25000.0, compra.getPrecioUnitario());
        assertEquals(75000.0, compra.getTotal());
        assertEquals("compras/u1/c-1.pdf", compra.getRutaS3());
        verify(s3).subirBytes(eq("compras/u1/c-1.pdf"), any());
        verify(compras).save(any(Compra.class));
        verify(rabbit).convertAndSend(eq("compras.confirmadas"), any(Object.class));
    }

    @Test
    void mensajeRepetidoNoDuplicaLaCompra() {
        Compra yaGuardada = new Compra();
        yaGuardada.setCompraId("c-1");
        when(compras.findByCompraId("c-1")).thenReturn(Optional.of(yaGuardada));

        servicio.procesar(mensaje(3));

        verify(compras, never()).save(any(Compra.class));
        verify(s3, never()).subirBytes(anyString(), any());
    }

    @Test
    void cantidadInvalidaSeRechaza() {
        assertThrows(IllegalArgumentException.class, () -> servicio.procesar(mensaje(0)));
        assertThrows(IllegalArgumentException.class, () -> servicio.procesar(mensaje(11)));
    }
}
