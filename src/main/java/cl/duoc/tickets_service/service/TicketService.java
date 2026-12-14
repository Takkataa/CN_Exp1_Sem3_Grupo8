package cl.duoc.tickets_service.service;

import cl.duoc.tickets_service.dto.TicketRequest;
import cl.duoc.tickets_service.model.Ticket;
import cl.duoc.tickets_service.repository.TicketRepository;
import com.lowagie.text.Document;
import com.lowagie.text.DocumentException;
import com.lowagie.text.Element;
import com.lowagie.text.Font;
import com.lowagie.text.FontFactory;
import com.lowagie.text.Paragraph;
import com.lowagie.text.pdf.PdfWriter;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import cl.duoc.tickets_service.dto.TicketUpdateRequest;
import cl.duoc.tickets_service.dto.EstadisticasEventoResponse;

import java.io.ByteArrayOutputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import cl.duoc.tickets_service.exception.TicketNotFoundException;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.Resource;
import java.util.List;

/**
 * Servicio con la lógica de negocio de los tickets.
 *
 * <p>Se encarga de:
 * <ul>
 *   <li>Crear, consultar, modificar y eliminar tickets en la base de datos.</li>
 *   <li>Generar el PDF de cada ticket (con la librería OpenPDF) y guardarlo
 *       en el EFS con la estructura {@code {efsPath}/{eventoId}/{usuarioId}/ticket-XXXXXX.pdf}.</li>
 *   <li>Subir, actualizar, descargar y eliminar ese PDF en Amazon S3
 *       con la misma estructura {@code {eventoId}/{usuarioId}/ticket-XXXXXX.pdf}.</li>
 * </ul>
 *
 * <p>El EFS funciona como almacenamiento temporal (donde se genera el archivo)
 * y S3 como almacenamiento definitivo (desde donde se descarga).
 */
@Service                 // Registra la clase como bean de servicio en Spring
@RequiredArgsConstructor // Lombok: constructor con los campos final (inyección de dependencias)
public class TicketService {

    /** Repositorio para acceder a la tabla de tickets. */
    private final TicketRepository ticketRepository;

    /** Servicio para las operaciones con Amazon S3. */
    private final S3Service s3Service;
    private final ColaProductorService productor; // Semana 8: envía los tickets a las colas

    /** Carpeta base donde se guardan los PDF. Se lee de {@code efs.path} en application.properties. */
    @Value("${efs.path}")
    private String efsPath;

    /**
     * Crea un ticket, genera su PDF en el EFS, lo sube a S3 y guarda ambas rutas en la base de datos.
     *
     * <p>El ticket se guarda primero para que la base de datos le asigne un id
     * (necesario para nombrar el PDF). Luego se guarda la ruta del EFS antes de subir
     * a S3: así, si la subida falla, el PDF queda registrado y se puede reintentar
     * con {@code POST /api/tickets/{id}/subir}.
     *
     * @param request datos validados del ticket
     * @return el ticket guardado, con su id, fecha, estado y rutas del PDF
     * @throws RuntimeException si no se puede generar el PDF o subirlo a S3
     */
    public Ticket generarTicket(TicketRequest request) {
        try {
            Ticket ticket = crearTicketConPdf(request);
            // Semana 8: los datos del ticket generado se envían a la cola 1
            productor.enviarACola(ticket, "GENERADO");
            return ticket;
        } catch (RuntimeException e) {
            // Semana 8: si el ticket falla, sus datos se envían a la cola 2 (errores)
            productor.enviarAErrores(request.toString(), "No se pudo generar el ticket: " + e.getMessage());
            throw e;
        }
    }

    /** Crea el ticket en la base de datos, genera su PDF y lo sube a S3. */
    private Ticket crearTicketConPdf(TicketRequest request) {
        //se crea para tener su id
        Ticket ticket = new Ticket();
        ticket.setEventoId(request.getEventoId());
        ticket.setUsuarioId(request.getUsuarioId());
        ticket.setPrecio(request.getPrecio());
        ticket = ticketRepository.save(ticket);

        try {
            //Se nombra el archivo y la carpeta
            // %06d rellena el id con ceros a la izquierda hasta 6 dígitos (ej. 42 -> ticket-000042.pdf)
            String nombreArchivo = String.format("ticket-%06d.pdf", ticket.getId());
            Path carpeta = Paths.get(efsPath, request.getEventoId(), request.getUsuarioId());

            //Crea la carpeta si no existe
            Files.createDirectories(carpeta);

            //Se genera el pdf
            Path rutaFinal = carpeta.resolve(nombreArchivo);
            generarPdf(ticket, rutaFinal);

            //Se actualiza el ticket en la base de datos con la ruta del EFS
            ticket.setNombreArchivo(nombreArchivo);
            ticket.setRutaEfs(rutaFinal.toString());
            ticket = ticketRepository.save(ticket);

        } catch (IOException | DocumentException e) {
            // Se envuelve en una RuntimeException para no obligar al controlador a manejarla
            throw new RuntimeException("No se pudo generar el PDF del ticket", e);
        }

        // Se sube el PDF a S3 y se registra la clave del objeto
        subirPdfAS3(ticket);
        return ticketRepository.save(ticket);
    }

    /**
     * Sube a S3 el PDF de un ticket que ya existe en el EFS.
     * Sirve para cumplir el endpoint "subir tickets a S3" y para reintentar
     * una subida que haya fallado al crear el ticket.
     *
     * @param id id del ticket
     * @return el ticket con su ruta de S3 actualizada
     * @throws TicketNotFoundException si el ticket no existe o su PDF no está en el EFS
     */
    public Ticket subirTicketAS3(Long id) {
        Ticket ticket = obtenerPorId(id);

        // Sin PDF en el EFS no hay nada que subir
        if (ticket.getRutaEfs() == null || !Files.exists(Paths.get(ticket.getRutaEfs()))) {
            throw new TicketNotFoundException("El ticket " + id + " no tiene un PDF en el EFS");
        }

        subirPdfAS3(ticket);
        Ticket guardado = ticketRepository.save(ticket);
        productor.enviarACola(guardado, "SUBIDO_S3"); // Semana 8
        return guardado;
    }

    /**
     * Sube el PDF del EFS a S3 con la clave {@code eventoId/usuarioId/nombreArchivo}
     * y deja esa clave en el ticket (sin guardarlo en la base de datos).
     * Si el objeto ya existe en S3, se reemplaza.
     *
     * @param ticket ticket con {@code rutaEfs} y {@code nombreArchivo} ya asignados
     */
    private void subirPdfAS3(Ticket ticket) {
        String key = s3Service.construirKey(ticket.getEventoId(), ticket.getUsuarioId(), ticket.getNombreArchivo());
        s3Service.subirArchivo(key, Paths.get(ticket.getRutaEfs()));
        ticket.setRutaS3(key);
    }

    /**
     * Genera el archivo PDF de un ticket en la ruta indicada.
     * Si el archivo ya existe, se sobrescribe.
     *
     * @param ticket      ticket cuyos datos se escriben en el PDF
     * @param rutaArchivo ruta completa del archivo a crear
     * @throws IOException       si no se puede escribir el archivo
     * @throws DocumentException si ocurre un error al construir el PDF
     */
    private void generarPdf(Ticket ticket, Path rutaArchivo) throws IOException, DocumentException{

        Document document = new Document();
        // try-with-resources: el FileOutputStream se cierra automáticamente al terminar
        try (FileOutputStream fos = new FileOutputStream(rutaArchivo.toFile())){

            // Asocia el documento con el archivo de salida y lo abre para escribir
            PdfWriter.getInstance(document, fos);
            document.open();

            // Fuentes del título y del cuerpo
            Font titulo = FontFactory.getFont(FontFactory.HELVETICA_BOLD,20);
            Font texto = FontFactory.getFont(FontFactory.HELVETICA, 12);

            // Encabezado centrado con espacio debajo
            Paragraph encabezado = new Paragraph("TICKET DEL EVENTO", titulo);
            encabezado.setAlignment(Element.ALIGN_CENTER);
            encabezado.setSpacingAfter(20);
            document.add(encabezado);

            // Datos del ticket, una línea por campo
            document.add(new Paragraph("Ticket N°: " + ticket.getId(), texto));
            document.add(new Paragraph("Evento: " + ticket.getEventoId(), texto));
            document.add(new Paragraph("Usuario: " + ticket.getUsuarioId(), texto));
            document.add(new Paragraph("Precio: $" + ticket.getPrecio(), texto));
            document.add(new Paragraph("Estado: " + ticket.getEstado(), texto));
            document.add(new Paragraph("Fecha: " + ticket.getFechaCreacion().format(DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm")), texto));

            // Cerrar el documento escribe el contenido final en el archivo
            document.close();
        }

    }

    /**
     * Lista los tickets de un evento.
     *
     * @param eventoId id del evento
     * @return lista de tickets (vacía si no hay)
     */
    public List<Ticket> listarPorEvento(String eventoId) {
        return ticketRepository.findByEventoId(eventoId);
    }

    /**
     * Lista los tickets de un usuario.
     *
     * @param usuarioId id del usuario
     * @return lista de tickets (vacía si no hay)
     */
    public List<Ticket> listarPorUsuario(String usuarioId) {
        return ticketRepository.findByUsuarioId(usuarioId);
    }

    /**
     * Consulta el historial de tickets generados aplicando los filtros indicados.
     * Todos los filtros son opcionales y se pueden combinar.
     *
     * @param eventoId  id del evento (opcional)
     * @param usuarioId id del usuario (opcional)
     * @param estado    estado del ticket (opcional)
     * @param desde     fecha inicial, inclusive (opcional)
     * @param hasta     fecha final, inclusive (opcional)
     * @return tickets que cumplen los filtros, del más reciente al más antiguo
     */
    public List<Ticket> consultarHistorial(String eventoId, String usuarioId, String estado,
                                           LocalDate desde, LocalDate hasta) {
        // "desde" parte a las 00:00 de ese día.
        // "hasta" se convierte en las 00:00 del día siguiente (exclusivo),
        // así se incluyen todos los tickets creados durante el día "hasta".
        LocalDateTime inicio = (desde != null) ? desde.atStartOfDay() : null;
        LocalDateTime fin = (hasta != null) ? hasta.plusDays(1).atStartOfDay() : null;

        return ticketRepository.buscarHistorial(eventoId, usuarioId, estado, inicio, fin);
    }

    /**
     * Calcula las estadísticas de ventas y reservas de un evento.
     * Si el evento no tiene tickets, devuelve todos los valores en 0.
     *
     * @param eventoId id del evento
     * @return estadísticas del evento
     */
    public EstadisticasEventoResponse estadisticasPorEvento(String eventoId) {
        EstadisticasEventoResponse estadisticas = new EstadisticasEventoResponse(eventoId);

        // Cada fila: [estado, cantidad, sumaPrecios]
        for (Object[] fila : ticketRepository.resumenPorEstado(eventoId)) {
            acumular(estadisticas, (String) fila[0], (Long) fila[1], ((Number) fila[2]).doubleValue());
        }
        return estadisticas;
    }

    /**
     * Calcula las estadísticas de ventas y reservas de todos los eventos.
     *
     * @return una entrada por evento, ordenadas por id de evento
     */
    public List<EstadisticasEventoResponse> estadisticasGenerales() {
        // LinkedHashMap mantiene el orden en que llegan los eventos desde la consulta
        Map<String, EstadisticasEventoResponse> porEvento = new LinkedHashMap<>();

        // Cada fila: [eventoId, estado, cantidad, sumaPrecios]
        for (Object[] fila : ticketRepository.resumenPorEventoYEstado()) {
            String eventoId = (String) fila[0];
            EstadisticasEventoResponse estadisticas =
                    porEvento.computeIfAbsent(eventoId, EstadisticasEventoResponse::new);
            acumular(estadisticas, (String) fila[1], (Long) fila[2], ((Number) fila[3]).doubleValue());
        }
        return new ArrayList<>(porEvento.values());
    }

    /**
     * Suma un grupo de tickets (mismo estado) a las estadísticas de un evento.
     *
     * @param estadisticas estadísticas a actualizar
     * @param estado       estado del grupo
     * @param cantidad     cantidad de tickets del grupo
     * @param suma         suma de precios del grupo
     */
    private void acumular(EstadisticasEventoResponse estadisticas, String estado, long cantidad, double suma) {
        estadisticas.setTotalTickets(estadisticas.getTotalTickets() + cantidad);

        if ("RESERVADO".equals(estado)) {
            estadisticas.setReservados(cantidad);
            estadisticas.setMontoReservado(suma);
        } else if ("VENDIDO".equals(estado)) {
            estadisticas.setVendidos(cantidad);
            estadisticas.setMontoVendido(suma);
        } else if ("CANCELADO".equals(estado)) {
            estadisticas.setCancelados(cantidad);
        }
    }

    /**
     * Busca un ticket por su id.
     *
     * @param id id del ticket
     * @return el ticket encontrado
     * @throws TicketNotFoundException si no existe (se traduce en HTTP 404)
     */
    public Ticket obtenerPorId(Long id) {
        // findById devuelve un Optional; si viene vacío se lanza la excepción
        return ticketRepository.findById(id)
                .orElseThrow(() -> new TicketNotFoundException(id));
    }

    /**
     * Descarga desde S3 el PDF de un ticket.
     *
     * @param id id del ticket
     * @return el PDF como {@link Resource}, listo para enviarse en la respuesta HTTP
     * @throws TicketNotFoundException si el ticket no existe, nunca se subió a S3
     *                                 o el objeto ya no está en el bucket
     */
    public Resource obtenerPdf(Long id) {
        Ticket ticket = obtenerPorId(id);

        // El ticket existe pero su PDF nunca se subió a S3
        if (ticket.getRutaS3() == null) {
            throw new TicketNotFoundException("El ticket " + id + " no tiene un PDF en S3");
        }

        byte[] contenido = s3Service.descargarArchivo(ticket.getRutaS3());
        return new ByteArrayResource(contenido);
    }

    /**
     * Modifica el precio y/o el estado de un ticket, regenera su PDF en el EFS
     * y reemplaza el archivo en S3. Solo se actualizan los campos que vienen distintos de {@code null}.
     *
     * @param id      id del ticket
     * @param request nuevos valores
     * @return el ticket actualizado
     * @throws TicketNotFoundException si el ticket no existe o no tiene un PDF generado
     * @throws RuntimeException        si no se puede regenerar el PDF o subirlo a S3
     */
    public Ticket modificarTicket(Long id, TicketUpdateRequest request) {
        Ticket ticket = obtenerPorId(id);

        // Sin ruta registrada no hay PDF que regenerar (evita un NullPointerException en Paths.get)
        if (ticket.getRutaEfs() == null) {
            throw new TicketNotFoundException("El ticket " + id + " no tiene un PDF generado");
        }

        // Actualización parcial: solo se cambian los campos enviados
        if (request.getPrecio() != null) {
            ticket.setPrecio(request.getPrecio());
        }
        if (request.getEstado() != null) {
            ticket.setEstado(request.getEstado());
        }

        try {
            // Regenerar el PDF en la misma ruta para que refleje los cambios
            generarPdf(ticket, Paths.get(ticket.getRutaEfs()));
        } catch (IOException | DocumentException e) {
            throw new RuntimeException("No se pudo actualizar el PDF del ticket", e);
        }

        // Se sube el PDF regenerado a S3 con la misma clave, reemplazando la versión anterior
        subirPdfAS3(ticket);
        Ticket guardado = ticketRepository.save(ticket);
        productor.enviarACola(guardado, "MODIFICADO"); // Semana 8
        return guardado;
    }

    /**
     * Elimina un ticket: borra su PDF de S3 y del EFS, y luego el registro de la base de datos.
     *
     * @param id id del ticket
     * @throws TicketNotFoundException si el ticket no existe
     * @throws RuntimeException        si no se puede borrar el PDF en S3 o en el EFS
     */
    public void eliminarTicket(Long id) {
        Ticket ticket = obtenerPorId(id);

        // Borrar el objeto en S3
        if (ticket.getRutaS3() != null) {
            s3Service.eliminarArchivo(ticket.getRutaS3());
        }

        // Borrar el archivo en el EFS
        if (ticket.getRutaEfs() != null) {
            try {
                // deleteIfExists no falla si el archivo ya no estaba
                Files.deleteIfExists(Paths.get(ticket.getRutaEfs()));
            } catch (IOException e) {
                throw new RuntimeException("No se pudo eliminar el PDF del ticket", e);
            }
        }

        ticketRepository.delete(ticket);
        productor.enviarACola(ticket, "ELIMINADO"); // Semana 8: se informa la eliminación
    }


    /**
     * Genera un ZIP con los PDF (descargados desde S3) de una lista de tickets.
     * Se usa para descargar todos los tickets de un usuario o de un evento (Semana 6).
     *
     * <p>Dentro del ZIP cada archivo conserva la estructura {@code eventoId/usuarioId/ticket-000001.pdf}.
     * Los tickets que aún no tienen PDF en S3 se omiten.
     *
     * @param tickets tickets a incluir
     * @return contenido del archivo ZIP
     * @throws TicketNotFoundException si ningún ticket tiene PDF en S3 (HTTP 404)
     */
    public byte[] generarZip(List<Ticket> tickets) {
        List<Ticket> conPdf = tickets.stream()
                .filter(t -> t.getRutaS3() != null)
                .toList();
        if (conPdf.isEmpty()) {
            throw new TicketNotFoundException("No hay tickets con PDF en S3 para descargar");
        }

        ByteArrayOutputStream salida = new ByteArrayOutputStream();
        // try-with-resources: el ZipOutputStream se cierra y escribe el índice del ZIP al terminar
        try (ZipOutputStream zip = new ZipOutputStream(salida)) {
            for (Ticket ticket : conPdf) {
                zip.putNextEntry(new ZipEntry(ticket.getRutaS3()));
                zip.write(s3Service.descargarArchivo(ticket.getRutaS3()));
                zip.closeEntry();
            }
        } catch (IOException e) {
            throw new RuntimeException("No se pudo generar el ZIP de tickets", e);
        }
        return salida.toByteArray();
    }
}
