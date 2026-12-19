package cl.duoc.bff.client;

import cl.duoc.bff.dto.EventoDto;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Cliente HTTP hacia tickets-service (red interna de Docker).
 *
 * <p>Reenvía el access token del usuario, así tickets-service aplica sus propios permisos
 * (por ejemplo, que un cliente solo vea sus compras), y la cabecera secreta de origen.
 */
@Component
public class TicketsClient {

    private final RestClient rest;
    private final String origenSecreto;

    public TicketsClient(@Value("${tickets.url}") String url,
                         @Value("${seguridad.origen.secreto:}") String origenSecreto) {
        this.rest = RestClient.builder().baseUrl(url).build();
        this.origenSecreto = origenSecreto;
    }

    public List<EventoDto> listarEventos(Jwt jwt) {
        return rest.get().uri("/api/eventos").headers(cabeceras(jwt))
                .retrieve().body(new ParameterizedTypeReference<List<EventoDto>>() { });
    }

    public EventoDto obtenerEvento(Jwt jwt, Long id) {
        return rest.get().uri("/api/eventos/{id}", id).headers(cabeceras(jwt))
                .retrieve().body(EventoDto.class);
    }

    public EventoDto crearEvento(Jwt jwt, Map<String, Object> evento) {
        return rest.post().uri("/api/eventos").headers(cabeceras(jwt))
                .contentType(MediaType.APPLICATION_JSON).body(evento)
                .retrieve().body(EventoDto.class);
    }

    public List<Map<String, Object>> misCompras(Jwt jwt) {
        return rest.get().uri("/api/compras/mias").headers(cabeceras(jwt))
                .retrieve().body(new ParameterizedTypeReference<List<Map<String, Object>>>() { });
    }

    public Map<String, Object> obtenerCompra(Jwt jwt, String compraId) {
        return rest.get().uri("/api/compras/{id}", compraId).headers(cabeceras(jwt))
                .retrieve().body(new ParameterizedTypeReference<Map<String, Object>>() { });
    }

    public byte[] comprobante(Jwt jwt, String compraId) {
        return rest.get().uri("/api/compras/{id}/comprobante", compraId).headers(cabeceras(jwt))
                .retrieve().body(byte[].class);
    }

    private Consumer<HttpHeaders> cabeceras(Jwt jwt) {
        return h -> {
            h.setBearerAuth(jwt.getTokenValue());
            if (origenSecreto != null && !origenSecreto.isBlank()) {
                h.set("X-Origin-Secret", origenSecreto);
            }
        };
    }
}
