package cl.duoc.tickets_service.examen;

import cl.duoc.tickets_service.config.OrigenSecretoFilter;
import cl.duoc.tickets_service.config.SecurityConfig;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.jwt.Jwt;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * Examen: access token obligatorio, rol que el usuario no puede autoasignarse
 * y bloqueo de las llamadas que no pasan por API Gateway.
 */
class TokenYOrigenTest {

    private Jwt token(String claim, Object valor) {
        return Jwt.withTokenValue("t").header("alg", "RS256").claim("sub", "u1").claim(claim, valor).build();
    }

    @Test
    void soloSeAceptanAccessTokensConElScope() {
        OAuth2TokenValidator<Jwt> validador = SecurityConfig.validadorScope("tickets.access");
        assertFalse(validador.validate(token("scp", "tickets.access")).hasErrors());
        // Un ID token no trae scp: se rechaza
        assertTrue(validador.validate(token("name", "x")).hasErrors());
    }

    @Test
    void soloElValorAdminDaRolAdmin() {
        assertEquals("ROLE_ADMIN", SecurityConfig.rolDesdeClaim("admin"));
        assertEquals("ROLE_CLIENTE", SecurityConfig.rolDesdeClaim("cliente"));
        assertEquals("ROLE_CLIENTE", SecurityConfig.rolDesdeClaim(null)); // usuario nuevo sin rol
        assertEquals("ROLE_CLIENTE", SecurityConfig.rolDesdeClaim("superusuario"));
    }

    @Test
    void llamadaDirectaSinLaCabeceraDeApiGatewayResponde403() throws Exception {
        OrigenSecretoFilter filtro = new OrigenSecretoFilter("secreto-123");
        FilterChain cadena = mock(FilterChain.class);

        MockHttpServletRequest directa = new MockHttpServletRequest("GET", "/api/eventos");
        directa.setRequestURI("/api/eventos");
        MockHttpServletResponse respuesta = new MockHttpServletResponse();
        filtro.doFilter(directa, respuesta, cadena);
        assertEquals(403, respuesta.getStatus());
        verify(cadena, never()).doFilter(directa, respuesta);

        MockHttpServletRequest viaGateway = new MockHttpServletRequest("GET", "/api/eventos");
        viaGateway.setRequestURI("/api/eventos");
        viaGateway.addHeader(OrigenSecretoFilter.CABECERA, "secreto-123");
        MockHttpServletResponse ok = new MockHttpServletResponse();
        filtro.doFilter(viaGateway, ok, cadena);
        verify(cadena).doFilter(viaGateway, ok);
    }
}
