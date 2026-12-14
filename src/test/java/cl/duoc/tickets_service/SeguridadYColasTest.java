package cl.duoc.tickets_service;

import cl.duoc.tickets_service.config.SecurityConfig;
import cl.duoc.tickets_service.controller.ColaController;
import cl.duoc.tickets_service.controller.TicketController;
import cl.duoc.tickets_service.model.Ticket;
import cl.duoc.tickets_service.service.ColaConsumidorService;
import cl.duoc.tickets_service.service.ColaProductorService;
import cl.duoc.tickets_service.service.TicketService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.Map;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Pruebas automáticas que corren en el pipeline antes de construir la imagen Docker (Semana 8).
 *
 * <p>Solo levantan la capa web y la seguridad (@WebMvcTest): los servicios se simulan con Mockito
 * y los tokens con jwt(), así que no necesitan base de datos, RabbitMQ, S3 ni Azure.
 */
@WebMvcTest(controllers = {TicketController.class, ColaController.class})
@Import(SecurityConfig.class)
@TestPropertySource(properties = {
        "azure.b2c.issuer=https://emisor-de-prueba/",
        "azure.b2c.jwk-set-uri=https://emisor-de-prueba/keys",
        "azure.b2c.audience=cliente-de-prueba",
        "azure.b2c.role-claim=extension_ticketRole"
})
class SeguridadYColasTest {

    private static final String CLIENTE_ID = "cliente-1";
    private static final String TICKET_VALIDO =
            "{\"eventoId\":\"evento123\",\"usuarioId\":\"cliente-1\",\"precio\":15000}";

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private TicketService ticketService;

    @MockitoBean
    private ColaProductorService productor;

    @MockitoBean
    private ColaConsumidorService consumidor;

    private JwtRequestPostProcessor admin() {
        return jwt().jwt(j -> j.subject("admin-1"))
                .authorities(new SimpleGrantedAuthority("ROLE_ADMIN"));
    }

    private JwtRequestPostProcessor cliente() {
        return jwt().jwt(j -> j.subject(CLIENTE_ID))
                .authorities(new SimpleGrantedAuthority("ROLE_CLIENTE"));
    }

    private Ticket ticketDe(String usuarioId) {
        Ticket ticket = new Ticket();
        ticket.setId(1L);
        ticket.setEventoId("evento123");
        ticket.setUsuarioId(usuarioId);
        ticket.setNombreArchivo("ticket-000001.pdf");
        return ticket;
    }

    // ---------- Autenticación ----------

    @Test
    void sinTokenResponde401() throws Exception {
        mvc.perform(get("/api/tickets/estadisticas")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/tickets/1/descargar")).andExpect(status().isUnauthorized());
    }

    // ---------- Roles: cliente solo descarga, admin el resto ----------

    @Test
    void clienteNoPuedeGenerarNiVerEstadisticasNiUsarLasColas() throws Exception {
        mvc.perform(post("/api/tickets").with(cliente())
                        .contentType(MediaType.APPLICATION_JSON).content(TICKET_VALIDO))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/tickets/estadisticas").with(cliente())).andExpect(status().isForbidden());
        mvc.perform(delete("/api/tickets/1").with(cliente())).andExpect(status().isForbidden());
        mvc.perform(post("/api/tickets/cola/procesar").with(cliente())).andExpect(status().isForbidden());
    }

    @Test
    void adminGeneraTicket() throws Exception {
        when(ticketService.generarTicket(any())).thenReturn(ticketDe(CLIENTE_ID));
        mvc.perform(post("/api/tickets").with(admin())
                        .contentType(MediaType.APPLICATION_JSON).content(TICKET_VALIDO))
                .andExpect(status().isCreated());
    }

    // ---------- Control por dueño ----------

    @Test
    void clienteDescargaSuPropioTicket() throws Exception {
        when(ticketService.obtenerPorId(1L)).thenReturn(ticketDe(CLIENTE_ID));
        when(ticketService.obtenerPdf(1L)).thenReturn(new ByteArrayResource(new byte[]{1, 2, 3}));
        mvc.perform(get("/api/tickets/1/descargar").with(cliente())).andExpect(status().isOk());
    }

    @Test
    void clienteNoPuedeDescargarTicketDeOtroUsuario() throws Exception {
        when(ticketService.obtenerPorId(1L)).thenReturn(ticketDe("otro-usuario"));
        mvc.perform(get("/api/tickets/1/descargar").with(cliente())).andExpect(status().isForbidden());
        mvc.perform(get("/api/tickets/usuario/otro-usuario/descargar").with(cliente()))
                .andExpect(status().isForbidden());
    }

    @Test
    void adminDescargaCualquierTicket() throws Exception {
        when(ticketService.obtenerPorId(1L)).thenReturn(ticketDe("otro-usuario"));
        when(ticketService.obtenerPdf(1L)).thenReturn(new ByteArrayResource(new byte[]{1, 2, 3}));
        mvc.perform(get("/api/tickets/1/descargar").with(admin())).andExpect(status().isOk());
    }

    // ---------- Colas ----------

    @Test
    void ticketInvalidoVaALaColaDeErrores() throws Exception {
        String precioNegativo = "{\"eventoId\":\"evento123\",\"usuarioId\":\"cliente-1\",\"precio\":-500}";
        mvc.perform(post("/api/tickets").with(admin())
                        .contentType(MediaType.APPLICATION_JSON).content(precioNegativo))
                .andExpect(status().isBadRequest());
        verify(productor).enviarAErrores(anyString(), contains("precio"));
        verify(ticketService, never()).generarTicket(any());
    }

    @Test
    void adminProcesaLaCola() throws Exception {
        when(consumidor.procesarCola()).thenReturn(Map.of("procesados", 3, "enviadosAErrores", 0));
        mvc.perform(post("/api/tickets/cola/procesar").with(admin())).andExpect(status().isOk());
        verify(consumidor).procesarCola();
    }
}
