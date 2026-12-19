package cl.duoc.bff.client;

import cl.duoc.bff.dto.EventoDto;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

import java.time.Duration;
import java.util.concurrent.ConcurrentHashMap;

import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Cliente HTTP hacia tickets-service (red interna de Docker).
 *
 * <p>Reenvía el access token del usuario, así tickets-service aplica sus propios permisos
 * (por ejemplo, que un cliente solo vea sus compras), y la cabecera secreta de origen.
 *
 * <p><b>Resiliencia:</b> guarda en caché los eventos consultados. Si tickets-service o la base de datos
 * no responden, la compra usa el evento del caché y se publica igual en la cola; el consumidor la
 * reintenta y, si sigue fallando, queda en la DLQ para reprocesarla. La compra no se pierde.
 */
@Component
public class TicketsClient {

    private static final Logger log = LoggerFactory.getLogger(TicketsClient.class);

    private final RestClient rest;
    private final String origenSecreto;
    private final Map<Long, EventoDto> cacheEventos = new ConcurrentHashMap<>();

    public TicketsClient(@Value("${tickets.url}") String url,
                         @Value("${seguridad.origen.secreto:}") String origenSecreto) {
        // Tiempos límite: si tickets-service no responde, el BFF no se queda esperando indefinidamente
        SimpleClientHttpRequestFactory fabrica = new SimpleClientHttpRequestFactory();
        fabrica.setConnectTimeout(Duration.ofSeconds(3));
        fabrica.setReadTimeout(Duration.ofSeconds(10));
        this.rest = RestClient.builder().baseUrl(url).requestFactory(fabrica).build();
        this.origenSecreto = origenSecreto;
    }

    public List<EventoDto> listarEventos(Jwt jwt) {
        List<EventoDto> eventos = rest.get().uri("/api/eventos").headers(cabeceras(jwt))
                .retrieve().body(new ParameterizedTypeReference<List<EventoDto>>() { });
        if (eventos != null) {
            eventos.forEach(e -> cacheEventos.put(e.id(), e));
        }
        return eventos;
    }

    /**
     * Obtiene un evento; si tickets-service o la base de datos fallan, usa el caché.
     */
    public EventoDto obtenerEvento(Jwt jwt, Long id) {
        try {
            EventoDto evento = rest.get().uri("/api/eventos/{id}", id).headers(cabeceras(jwt))
                    .retrieve().body(EventoDto.class);
            if (evento != null) {
                cacheEventos.put(id, evento);
            }
            return evento;
        } catch (ResourceAccessException | HttpServerErrorException e) {
            EventoDto enCache = cacheEventos.get(id);
            if (enCache == null) {
                throw e;
            }
            log.warn("tickets-service no disponible ({}): se usa el evento {} del caché", e.getMessage(), id);
            return enCache;
        }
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
