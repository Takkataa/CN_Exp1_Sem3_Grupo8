package cl.duoc.tickets_service.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/**
 * Evita la exposición directa del backend (Examen, retroalimentación de la Sumativa 3).
 *
 * <p>API Gateway agrega en cada integración la cabecera {@code X-Origin-Secret} con un valor
 * secreto (variable de etapa). Si alguien llama directo a la EC2 sin pasar por API Gateway,
 * no conoce el secreto y recibe <b>403</b> antes de llegar a los controladores.
 *
 * <p>Si el secreto no está configurado (desarrollo local y pruebas), el filtro no hace nada.
 */
public class OrigenSecretoFilter extends OncePerRequestFilter {

    public static final String CABECERA = "X-Origin-Secret";

    private final byte[] secreto;

    public OrigenSecretoFilter(String secreto) {
        this.secreto = secreto == null ? new byte[0] : secreto.getBytes(StandardCharsets.UTF_8);
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        // Solo se protege la API; /actuator/health queda disponible para el monitoreo
        return secreto.length == 0 || !request.getRequestURI().startsWith("/api/");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String recibido = request.getHeader(CABECERA);
        byte[] valor = recibido == null ? new byte[0] : recibido.getBytes(StandardCharsets.UTF_8);
        // Comparación en tiempo constante para no filtrar información del secreto
        if (!MessageDigest.isEqual(secreto, valor)) {
            response.setStatus(HttpServletResponse.SC_FORBIDDEN);
            response.setContentType("application/json");
            response.getWriter().write("{\"error\":\"Acceso directo no permitido: use API Gateway\"}");
            return;
        }
        chain.doFilter(request, response);
    }
}
