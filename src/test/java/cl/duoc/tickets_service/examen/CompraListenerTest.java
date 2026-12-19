package cl.duoc.tickets_service.examen;

import cl.duoc.tickets_service.dto.CompraMensaje;
import cl.duoc.tickets_service.service.CompraListener;
import cl.duoc.tickets_service.service.CompraService;
import com.rabbitmq.client.Channel;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;

import java.nio.charset.StandardCharsets;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Examen: reintentos con backoff, ACK después de guardar y envío a la DLQ.
 */
class CompraListenerTest {

    private static final long TAG = 7L;

    private final CompraService servicio = mock(CompraService.class);
    private final Channel canal = mock(Channel.class);
    // Espera inicial de 1 ms para que la prueba sea rápida
    private final CompraListener listener = new CompraListener(servicio, 3, 1);

    private Message mensaje() {
        MessageProperties props = new MessageProperties();
        props.setDeliveryTag(TAG);
        String json = "{\"compraId\":\"c-1\",\"eventoId\":1,\"cantidad\":2,\"usuarioId\":\"u1\"}";
        return new Message(json.getBytes(StandardCharsets.UTF_8), props);
    }

    @Test
    void fallaTemporalSeReintentaYSeConfirmaAlGuardar() throws Exception {
        when(servicio.procesar(any(CompraMensaje.class)))
                .thenThrow(new RuntimeException("Base de datos no disponible"))
                .thenThrow(new RuntimeException("Base de datos no disponible"))
                .thenReturn(null);

        listener.recibir(mensaje(), canal);

        verify(servicio, times(3)).procesar(any(CompraMensaje.class));
        verify(canal).basicAck(TAG, false);
        verify(canal, never()).basicNack(anyLong(), anyBoolean(), anyBoolean());
    }

    @Test
    void siSeAgotanLosReintentosVaALaDlq() throws Exception {
        when(servicio.procesar(any(CompraMensaje.class))).thenThrow(new RuntimeException("S3 no disponible"));

        listener.recibir(mensaje(), canal);

        verify(servicio, times(3)).procesar(any(CompraMensaje.class));
        verify(canal).basicNack(TAG, false, false); // sin reencolar: RabbitMQ lo mueve a la DLQ
        verify(canal, never()).basicAck(anyLong(), anyBoolean());
    }

    @Test
    void datosInvalidosNoSeReintentan() throws Exception {
        when(servicio.procesar(any(CompraMensaje.class))).thenThrow(new IllegalArgumentException("cantidad inválida"));

        listener.recibir(mensaje(), canal);

        verify(servicio, times(1)).procesar(any(CompraMensaje.class));
        verify(canal).basicNack(TAG, false, false);
    }
}
