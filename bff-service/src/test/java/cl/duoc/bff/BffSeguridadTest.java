package cl.duoc.bff;

import cl.duoc.bff.client.TicketsClient;
import cl.duoc.bff.config.SecurityConfig;
import cl.duoc.bff.controller.BffController;
import cl.duoc.bff.dto.ResumenCompra;
import cl.duoc.bff.service.CompraBffService;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.AmqpConnectException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Pruebas del BFF: permisos por rol, validación de la compra y respuesta ante la caída de RabbitMQ.
 */
@WebMvcTest(controllers = BffController.class)
@Import(SecurityConfig.class)
@TestPropertySource(properties = {
        "azure.b2c.issuer=https://emisor-de-prueba/",
        "azure.b2c.jwk-set-uri=https://emisor-de-prueba/keys",
        "azure.b2c.audience=cliente-de-prueba"
})
class BffSeguridadTest {

    private static final String COMPRA = "{\"eventoId\":1,\"cantidad\":2}";

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private TicketsClient ticketsClient;

    @MockitoBean
    private CompraBffService compraService;

    private JwtRequestPostProcessor admin() {
        return jwt().jwt(j -> j.subject("admin-1")).authorities(new SimpleGrantedAuthority("ROLE_ADMIN"));
    }

    private JwtRequestPostProcessor cliente() {
        return jwt().jwt(j -> j.subject("cliente-1")).authorities(new SimpleGrantedAuthority("ROLE_CLIENTE"));
    }

    @Test
    void sinTokenResponde401() throws Exception {
        mvc.perform(get("/api/bff/eventos")).andExpect(status().isUnauthorized());
    }

    @Test
    void clienteVeEventosPeroNoLosAgrega() throws Exception {
        when(ticketsClient.listarEventos(any())).thenReturn(List.of());
        mvc.perform(get("/api/bff/eventos").with(cliente())).andExpect(status().isOk());
        mvc.perform(post("/api/bff/eventos").with(cliente()).contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/bff/eventos").with(admin()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"nombre\":\"Concierto\",\"fecha\":\"2027-03-10\",\"precio\":25000}"))
                .andExpect(status().isCreated());
    }

    @Test
    void clienteCompraYRecibeElResumen() throws Exception {
        when(compraService.comprar(any(), any())).thenReturn(new ResumenCompra("c-1", "EN_PROCESO", 1L,
                "Concierto", "2027-03-10", 2, 25000.0, 50000.0, "Compra recibida"));
        mvc.perform(post("/api/bff/compras").with(cliente()).contentType(MediaType.APPLICATION_JSON).content(COMPRA))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.total").value(50000.0))
                .andExpect(jsonPath("$.precioUnitario").value(25000.0));
    }

    @Test
    void cantidadInvalidaResponde400SinPublicar() throws Exception {
        mvc.perform(post("/api/bff/compras").with(cliente()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"eventoId\":1,\"cantidad\":0}"))
                .andExpect(status().isBadRequest());
        verify(compraService, never()).comprar(any(), any());
    }

    @Test
    void soloAdminConsumeLasConfirmaciones() throws Exception {
        when(compraService.consumirConfirmaciones()).thenReturn(List.of());
        mvc.perform(get("/api/bff/compras/confirmaciones").with(cliente())).andExpect(status().isForbidden());
        mvc.perform(get("/api/bff/compras/confirmaciones").with(admin())).andExpect(status().isOk());
    }

    @Test
    void siRabbitMqEstaCaidoResponde503() throws Exception {
        when(compraService.comprar(any(), any())).thenThrow(new AmqpConnectException(new RuntimeException("Connection refused")));
        mvc.perform(post("/api/bff/compras").with(cliente()).contentType(MediaType.APPLICATION_JSON).content(COMPRA))
                .andExpect(status().isServiceUnavailable());
    }
}
