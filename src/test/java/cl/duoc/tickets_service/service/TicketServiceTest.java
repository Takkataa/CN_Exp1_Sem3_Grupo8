package cl.duoc.tickets_service.service;

import cl.duoc.tickets_service.dto.EstadisticasEventoResponse;
import cl.duoc.tickets_service.dto.TicketRequest;
import cl.duoc.tickets_service.dto.TicketUpdateRequest;
import cl.duoc.tickets_service.exception.TicketNotFoundException;
import cl.duoc.tickets_service.model.Ticket;
import cl.duoc.tickets_service.repository.TicketRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Pruebas de las funcionalidades de las sumativas anteriores (Semanas 3 y 6):
 * generar, subir a S3, descargar (ZIP), modificar, eliminar y estadísticas.
 *
 * <p>Son pruebas unitarias: la base de datos, S3 y RabbitMQ se simulan con Mockito,
 * y los PDF se generan de verdad en una carpeta temporal. Corren en el pipeline sin AWS.
 */
@ExtendWith(MockitoExtension.class)
class TicketServiceTest {

    private static final String KEY = "evento123/cliente-1/ticket-000001.pdf";

    @Mock
    private TicketRepository ticketRepository;

    @Mock
    private S3Service s3Service;

    @Mock
    private ColaProductorService productor;

    @InjectMocks
    private TicketService ticketService;

    @TempDir
    Path carpetaTemporal;

    @BeforeEach
    void configurar() {
        // Reemplaza efs.path de application.properties por una carpeta temporal
        ReflectionTestUtils.setField(ticketService, "efsPath", carpetaTemporal.toString());
    }

    /** Simula la base de datos: asigna id 1 y fecha de creación como lo haría JPA. */
    private void simularGuardado() {
        when(ticketRepository.save(any(Ticket.class))).thenAnswer(invocacion -> {
            Ticket ticket = invocacion.getArgument(0);
            if (ticket.getId() == null) {
                ticket.setId(1L);
            }
            if (ticket.getFechaCreacion() == null) {
                ticket.prePersist();
            }
            return ticket;
        });
    }

    private TicketRequest solicitud(double precio) {
        TicketRequest request = new TicketRequest();
        request.setEventoId("evento123");
        request.setUsuarioId("cliente-1");
        request.setPrecio(precio);
        return request;
    }

    private Ticket ticketGuardado() {
        Ticket ticket = new Ticket();
        ticket.setId(1L);
        ticket.setEventoId("evento123");
        ticket.setUsuarioId("cliente-1");
        ticket.setPrecio(15000.0);
        ticket.prePersist(); // estado RESERVADO y fecha de creación
        return ticket;
    }

    // ---------- Generar tickets + subir a S3 ----------

    @Test
    void generarTicketCreaElPdfLoSubeAS3YLoEnviaALaCola() {
        simularGuardado();
        when(s3Service.construirKey("evento123", "cliente-1", "ticket-000001.pdf")).thenReturn(KEY);

        Ticket ticket = ticketService.generarTicket(solicitud(15000));

        // PDF generado en la carpeta evento/usuario
        Path pdf = carpetaTemporal.resolve("evento123").resolve("cliente-1").resolve("ticket-000001.pdf");
        assertTrue(Files.exists(pdf), "El PDF debe existir en la carpeta del evento y usuario");
        assertEquals("RESERVADO", ticket.getEstado());
        // Subido a S3 con la clave organizada por evento y usuario
        verify(s3Service).subirArchivo(KEY, pdf);
        assertEquals(KEY, ticket.getRutaS3());
        // Datos enviados a la cola 1
        verify(productor).enviarACola(ticket, "GENERADO");
    }

    @Test
    void siFallaLaSubidaAS3ElTicketVaALaColaDeErrores() {
        simularGuardado();
        when(s3Service.construirKey(anyString(), anyString(), anyString())).thenReturn(KEY);
        doThrow(new RuntimeException("S3 no disponible")).when(s3Service).subirArchivo(eq(KEY), any(Path.class));

        assertThrows(RuntimeException.class, () -> ticketService.generarTicket(solicitud(15000)));

        verify(productor).enviarAErrores(anyString(), contains("No se pudo generar el ticket"));
    }

    // ---------- Descargar tickets por usuario o evento (ZIP) ----------

    @Test
    void elZipIncluyeSoloLosTicketsQueEstanEnS3() throws IOException {
        Ticket conPdf = ticketGuardado();
        conPdf.setRutaS3(KEY);
        Ticket sinPdf = ticketGuardado();
        sinPdf.setId(2L);
        when(s3Service.descargarArchivo(KEY)).thenReturn(new byte[]{1, 2, 3});

        byte[] zip = ticketService.generarZip(List.of(conPdf, sinPdf));

        List<String> archivos = new ArrayList<>();
        try (ZipInputStream entrada = new ZipInputStream(new ByteArrayInputStream(zip))) {
            ZipEntry entry;
            while ((entry = entrada.getNextEntry()) != null) {
                archivos.add(entry.getName());
            }
        }
        assertEquals(List.of(KEY), archivos);
    }

    @Test
    void sinTicketsEnS3ElZipRespondeNoEncontrado() {
        assertThrows(TicketNotFoundException.class,
                () -> ticketService.generarZip(List.of(ticketGuardado())));
    }

    // ---------- Modificar detalles del ticket ----------

    @Test
    void modificarActualizaEstadoYPrecioYRegeneraElPdf() {
        Ticket ticket = ticketGuardado();
        ticket.setRutaEfs(carpetaTemporal.resolve("ticket-000001.pdf").toString());
        ticket.setNombreArchivo("ticket-000001.pdf");
        when(ticketRepository.findById(1L)).thenReturn(Optional.of(ticket));
        when(s3Service.construirKey("evento123", "cliente-1", "ticket-000001.pdf")).thenReturn(KEY);
        simularGuardado();

        TicketUpdateRequest cambios = new TicketUpdateRequest();
        cambios.setEstado("VENDIDO");
        cambios.setPrecio(18000.0);
        Ticket modificado = ticketService.modificarTicket(1L, cambios);

        assertEquals("VENDIDO", modificado.getEstado());
        assertEquals(18000.0, modificado.getPrecio());
        assertTrue(Files.exists(Path.of(ticket.getRutaEfs())), "El PDF se regenera con los datos nuevos");
        verify(s3Service).subirArchivo(eq(KEY), any(Path.class)); // reemplaza el PDF en S3
        verify(productor).enviarACola(modificado, "MODIFICADO");
    }

    // ---------- Eliminar tickets ----------

    @Test
    void eliminarBorraElPdfDeS3YElRegistro() {
        Ticket ticket = ticketGuardado();
        ticket.setRutaS3(KEY);
        when(ticketRepository.findById(1L)).thenReturn(Optional.of(ticket));

        ticketService.eliminarTicket(1L);

        verify(s3Service).eliminarArchivo(KEY);
        verify(ticketRepository).delete(ticket);
        verify(productor).enviarACola(ticket, "ELIMINADO");
    }

    @Test
    void ticketInexistenteRespondeNoEncontrado() {
        when(ticketRepository.findById(99L)).thenReturn(Optional.empty());
        assertThrows(TicketNotFoundException.class, () -> ticketService.obtenerPorId(99L));
    }

    // ---------- Estadísticas de ventas y reservas ----------

    @Test
    void estadisticasSeparanVentasYReservas() {
        List<Object[]> filas = List.of(
                new Object[]{"RESERVADO", 2L, 30000.0},
                new Object[]{"VENDIDO", 1L, 18000.0},
                new Object[]{"CANCELADO", 1L, 15000.0});
        when(ticketRepository.resumenPorEstado("evento123")).thenReturn(filas);

        EstadisticasEventoResponse estadisticas = ticketService.estadisticasPorEvento("evento123");

        assertEquals(4, estadisticas.getTotalTickets());
        assertEquals(2, estadisticas.getReservados());
        assertEquals(30000.0, estadisticas.getMontoReservado());
        assertEquals(1, estadisticas.getVendidos());
        assertEquals(18000.0, estadisticas.getMontoVendido());
        assertEquals(1, estadisticas.getCancelados());
    }
}
