package cl.duoc.tickets_service.examen;

import cl.duoc.tickets_service.config.SecurityConfig;
import cl.duoc.tickets_service.controller.CompraController;
import cl.duoc.tickets_service.controller.EventoController;
import cl.duoc.tickets_service.model.Compra;
import cl.duoc.tickets_service.service.ColaProductorService;
import cl.duoc.tickets_service.service.CompraService;
import cl.duoc.tickets_service.service.EventoService;
import org.junit.jupiter.api.Test;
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
import java.util.Map;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Examen: permisos de eventos y compras por rol y por dueño.
 */
@WebMvcTest(controllers = {EventoController.class, CompraController.class})
@Import(SecurityConfig.class)
@TestPropertySource(properties = {
        "azure.b2c.issuer=https://emisor-de-prueba/",
        "azure.b2c.jwk-set-uri=https://emisor-de-prueba/keys",
        "azure.b2c.audience=cliente-de-prueba",
        "azure.b2c.role-claim=extension_ticketRole"
})
class EventosYComprasSeguridadTest {

    private static final String EVENTO = "{\"nombre\":\"Concierto\",\"fecha\":\"2027-03-10\",\"precio\":25000}";

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private EventoService eventoService;

    @MockitoBean
    private CompraService compraService;

    @MockitoBean
    private ColaProductorService productor; // lo usa el manejador de validaciones

    private JwtRequestPostProcessor admin() {
        return jwt().jwt(j -> j.subject("admin-1")).authorities(new SimpleGrantedAuthority("ROLE_ADMIN"));
    }

    private JwtRequestPostProcessor cliente() {
        return jwt().jwt(j -> j.subject("cliente-1")).authorities(new SimpleGrantedAuthority("ROLE_CLIENTE"));
    }

    private Compra compraDe(String usuarioId) {
        Compra compra = new Compra();
        compra.setCompraId("c-1");
        compra.setUsuarioId(usuarioId);
        return compra;
    }

    @Test
    void clienteVeLosEventos() throws Exception {
        when(eventoService.listar()).thenReturn(List.of());
        mvc.perform(get("/api/eventos").with(cliente())).andExpect(status().isOk());
    }

    @Test
    void soloAdminAgregaEventos() throws Exception {
        mvc.perform(post("/api/eventos").with(cliente()).contentType(MediaType.APPLICATION_JSON).content(EVENTO))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/eventos").with(admin()).contentType(MediaType.APPLICATION_JSON).content(EVENTO))
                .andExpect(status().isCreated());
    }

    @Test
    void eventoConPrecioNegativoResponde400() throws Exception {
        mvc.perform(post("/api/eventos").with(admin()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"nombre\":\"X\",\"fecha\":\"2027-03-10\",\"precio\":-5}"))
                .andExpect(status().isBadRequest());
        verify(eventoService, never()).crear(any());
    }

    @Test
    void clienteVeSuCompraPeroNoLaDeOtro() throws Exception {
        when(compraService.obtener("c-1")).thenReturn(compraDe("cliente-1"));
        mvc.perform(get("/api/compras/c-1").with(cliente())).andExpect(status().isOk());

        when(compraService.obtener("c-2")).thenReturn(compraDe("otro-usuario"));
        mvc.perform(get("/api/compras/c-2").with(cliente())).andExpect(status().isForbidden());
    }

    @Test
    void soloAdminVeElMonitoreoDeColasYReintentaLaDlq() throws Exception {
        when(compraService.estadoColas()).thenReturn(Map.of());
        mvc.perform(get("/api/compras/colas/estado").with(cliente())).andExpect(status().isForbidden());
        mvc.perform(get("/api/compras/colas/estado").with(admin())).andExpect(status().isOk());
        mvc.perform(post("/api/compras/errores/reintentar").with(cliente())).andExpect(status().isForbidden());
    }

    @Test
    void sinTokenResponde401() throws Exception {
        mvc.perform(get("/api/eventos")).andExpect(status().isUnauthorized());
    }
}
