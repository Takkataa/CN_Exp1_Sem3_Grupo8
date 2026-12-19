package cl.duoc.tickets_service.service;

import cl.duoc.tickets_service.dto.CompraConfirmada;
import cl.duoc.tickets_service.dto.CompraMensaje;
import cl.duoc.tickets_service.exception.TicketNotFoundException;
import cl.duoc.tickets_service.model.Compra;
import cl.duoc.tickets_service.model.Evento;
import cl.duoc.tickets_service.repository.CompraRepository;
import cl.duoc.tickets_service.repository.EventoRepository;
import com.lowagie.text.Document;
import com.lowagie.text.DocumentException;
import com.lowagie.text.Font;
import com.lowagie.text.FontFactory;
import com.lowagie.text.Paragraph;
import com.lowagie.text.pdf.PdfWriter;
import com.rabbitmq.client.GetResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.amqp.core.QueueInformation;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

import java.io.ByteArrayOutputStream;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Procesa las compras de entradas que llegan por la cola {@code compras.solicitudes} (Examen).
 *
 * <p>Orden pensado para que reintentar sea seguro:
 * <ol>
 *   <li>Si la compra ya existe (mismo {@code compraId}), no se vuelve a guardar: <b>idempotencia</b>.</li>
 *   <li>Se genera el comprobante PDF y se sube a S3 (subir la misma clave dos veces lo sobrescribe).</li>
 *   <li>Se guarda la compra en la base de datos (la restricción única evita duplicados concurrentes).</li>
 *   <li>Se publica la confirmación en {@code compras.confirmadas}.</li>
 * </ol>
 * Recién cuando este método termina sin errores, {@link CompraListener} confirma el mensaje (ACK).
 */
@Slf4j
@Service
public class CompraService {

    private final CompraRepository compraRepository;
    private final EventoRepository eventoRepository;
    private final S3Service s3Service;
    private final RabbitTemplate rabbitTemplate;
    private final AmqpAdmin amqpAdmin;
    private final String colaCompras;
    private final String colaDlq;
    private final String colaConfirmadas;

    public CompraService(CompraRepository compraRepository,
                         EventoRepository eventoRepository,
                         S3Service s3Service,
                         RabbitTemplate rabbitTemplate,
                         AmqpAdmin amqpAdmin,
                         @Value("${cola.compras}") String colaCompras,
                         @Value("${cola.compras.dlq}") String colaDlq,
                         @Value("${cola.compras.confirmadas}") String colaConfirmadas) {
        this.compraRepository = compraRepository;
        this.eventoRepository = eventoRepository;
        this.s3Service = s3Service;
        this.rabbitTemplate = rabbitTemplate;
        this.amqpAdmin = amqpAdmin;
        this.colaCompras = colaCompras;
        this.colaDlq = colaDlq;
        this.colaConfirmadas = colaConfirmadas;
    }

    /**
     * Procesa una solicitud de compra.
     *
     * @param mensaje solicitud publicada por el BFF
     * @return la compra guardada (o la que ya existía, si el mensaje llegó repetido)
     * @throws IllegalArgumentException si los datos son inválidos (no tiene sentido reintentar)
     * @throws RuntimeException         si falla la base de datos o S3 (falla temporal: se reintenta)
     */
    public Compra procesar(CompraMensaje mensaje) {
        validar(mensaje);

        // 1. Idempotencia: si ya se guardó, solo se vuelve a confirmar
        Optional<Compra> existente = compraRepository.findByCompraId(mensaje.getCompraId());
        if (existente.isPresent()) {
            log.info("Compra {} repetida: ya estaba guardada, no se duplica", mensaje.getCompraId());
            publicarConfirmacion(existente.get());
            return existente.get();
        }

        Evento evento = eventoRepository.findById(mensaje.getEventoId())
                .orElseThrow(() -> new IllegalArgumentException("No existe el evento " + mensaje.getEventoId()));

        // El precio se toma del evento guardado (no del mensaje) para que no se pueda alterar
        Compra compra = new Compra();
        compra.setCompraId(mensaje.getCompraId());
        compra.setEventoId(evento.getId());
        compra.setNombreEvento(evento.getNombre());
        compra.setFechaEvento(evento.getFecha());
        compra.setCantidad(mensaje.getCantidad());
        compra.setPrecioUnitario(evento.getPrecio());
        compra.setTotal(evento.getPrecio() * mensaje.getCantidad());
        compra.setUsuarioId(mensaje.getUsuarioId());
        compra.setEmail(mensaje.getEmail());
        compra.setEstado("CONFIRMADA");
        compra.setFechaCompra(LocalDateTime.now());

        // 2. Comprobante PDF en S3 (almacenamiento cloud)
        String key = "compras/" + compra.getUsuarioId() + "/" + compra.getCompraId() + ".pdf";
        s3Service.subirBytes(key, generarComprobante(compra));
        compra.setRutaS3(key);

        // 3. Base de datos
        Compra guardada;
        try {
            guardada = compraRepository.save(compra);
        } catch (DataIntegrityViolationException e) {
            // Otro consumidor la guardó al mismo tiempo: se usa esa (idempotencia)
            log.info("Compra {} guardada por otro consumidor", compra.getCompraId());
            guardada = compraRepository.findByCompraId(compra.getCompraId()).orElseThrow(() -> e);
        }

        // 4. Confirmación para el BFF
        publicarConfirmacion(guardada);
        log.info("Compra {} guardada: {} entradas para {} (total {})",
                guardada.getCompraId(), guardada.getCantidad(), guardada.getNombreEvento(), guardada.getTotal());
        return guardada;
    }

    public List<Compra> listarTodas() {
        return compraRepository.findAllByOrderByIdDesc();
    }

    public List<Compra> listarDe(String usuarioId) {
        return compraRepository.findByUsuarioIdOrderByIdDesc(usuarioId);
    }

    public Compra obtener(String compraId) {
        return compraRepository.findByCompraId(compraId)
                .orElseThrow(() -> new TicketNotFoundException("La compra " + compraId + " no existe o aún está en proceso"));
    }

    public byte[] comprobante(Compra compra) {
        return s3Service.descargarArchivo(compra.getRutaS3());
    }

    /**
     * Monitoreo: mensajes pendientes y consumidores conectados en cada cola de compras.
     * Una DLQ con mensajes o una cola de solicitudes que crece indican un problema.
     */
    public Map<String, Object> estadoColas() {
        Map<String, Object> estado = new LinkedHashMap<>();
        for (String cola : List.of(colaCompras, colaDlq, colaConfirmadas)) {
            QueueInformation info = amqpAdmin.getQueueInfo(cola);
            Map<String, Object> datos = new LinkedHashMap<>();
            datos.put("mensajes", info == null ? 0 : info.getMessageCount());
            datos.put("consumidores", info == null ? 0 : info.getConsumerCount());
            estado.put(cola, datos);
        }
        Object dlq = ((Map<?, ?>) estado.get(colaDlq)).get("mensajes");
        estado.put("alerta", ((Number) dlq).longValue() > 0
                ? "Hay compras en la DLQ: revise el error y use POST /api/compras/errores/reintentar"
                : "Sin errores");
        return estado;
    }

    /**
     * Devuelve los mensajes de la DLQ a la cola de solicitudes para procesarlos otra vez
     * (por ejemplo, después de que la base de datos o S3 vuelvan a estar disponibles).
     * Cada mensaje se confirma en la DLQ solo después de publicarse en la cola principal.
     *
     * @return cantidad de mensajes reenviados
     */
    public int reintentarErrores() {
        int reenviados = 0;
        for (int i = 0; i < 500; i++) {
            Boolean movido = rabbitTemplate.execute(channel -> {
                GetResponse respuesta = channel.basicGet(colaDlq, false);
                if (respuesta == null) {
                    return false;
                }
                channel.basicPublish("", colaCompras, respuesta.getProps(), respuesta.getBody());
                channel.basicAck(respuesta.getEnvelope().getDeliveryTag(), false);
                return true;
            });
            if (!Boolean.TRUE.equals(movido)) {
                break;
            }
            reenviados++;
        }
        log.info("{} compras devueltas desde {} a {}", reenviados, colaDlq, colaCompras);
        return reenviados;
    }

    private void publicarConfirmacion(Compra compra) {
        rabbitTemplate.convertAndSend(colaConfirmadas, CompraConfirmada.desde(compra));
    }

    private void validar(CompraMensaje m) {
        if (m.getCompraId() == null || m.getCompraId().isBlank()) {
            throw new IllegalArgumentException("La compra no trae compraId");
        }
        if (m.getEventoId() == null) {
            throw new IllegalArgumentException("La compra no trae eventoId");
        }
        if (m.getCantidad() == null || m.getCantidad() < 1 || m.getCantidad() > 10) {
            throw new IllegalArgumentException("La cantidad debe estar entre 1 y 10");
        }
        if (m.getUsuarioId() == null || m.getUsuarioId().isBlank()) {
            throw new IllegalArgumentException("La compra no trae el usuario");
        }
    }

    private byte[] generarComprobante(Compra c) {
        ByteArrayOutputStream salida = new ByteArrayOutputStream();
        Document documento = new Document();
        try {
            PdfWriter.getInstance(documento, salida);
            documento.open();
            Font titulo = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 20);
            Font texto = FontFactory.getFont(FontFactory.HELVETICA, 12);
            documento.add(new Paragraph("COMPROBANTE DE COMPRA", titulo));
            documento.add(new Paragraph(" "));
            documento.add(new Paragraph("Compra: " + c.getCompraId(), texto));
            documento.add(new Paragraph("Evento: " + c.getNombreEvento(), texto));
            documento.add(new Paragraph("Fecha del evento: " + c.getFechaEvento(), texto));
            documento.add(new Paragraph("Cantidad de entradas: " + c.getCantidad(), texto));
            documento.add(new Paragraph("Precio unitario: $" + Math.round(c.getPrecioUnitario()), texto));
            documento.add(new Paragraph("Total: $" + Math.round(c.getTotal()), texto));
            documento.add(new Paragraph("Comprador: " + (c.getEmail() != null ? c.getEmail() : c.getUsuarioId()), texto));
            documento.add(new Paragraph("Fecha de compra: " + c.getFechaCompra(), texto));
        } catch (DocumentException e) {
            throw new IllegalStateException("No se pudo generar el comprobante PDF", e);
        } finally {
            documento.close();
        }
        return salida.toByteArray();
    }
}
