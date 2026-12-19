package cl.duoc.bff.controller;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.AmqpException;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClientResponseException;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Respuestas JSON controladas ante errores y caídas de los servicios (resiliencia).
 */
@RestControllerAdvice
public class ErroresHandler {

    private static final Logger log = LoggerFactory.getLogger(ErroresHandler.class);

    /** RabbitMQ no disponible: la compra no se pierde en silencio, se informa para reintentar. */
    @ExceptionHandler(AmqpException.class)
    public ResponseEntity<Map<String, Object>> colaNoDisponible(AmqpException e) {
        log.error("RabbitMQ no disponible: {}", e.getMessage());
        return error(HttpStatus.SERVICE_UNAVAILABLE,
                "El servicio de colas no está disponible. Intente nuevamente en unos segundos.");
    }

    /** tickets-service no responde (caído o reiniciándose). */
    @ExceptionHandler(ResourceAccessException.class)
    public ResponseEntity<Map<String, Object>> ticketsNoDisponible(ResourceAccessException e) {
        log.error("tickets-service no disponible: {}", e.getMessage());
        return error(HttpStatus.SERVICE_UNAVAILABLE,
                "El servicio de eventos no está disponible. Intente nuevamente en unos segundos.");
    }

    /** Error devuelto por tickets-service (400, 403, 404...): se reenvía con el mismo código. */
    @ExceptionHandler(RestClientResponseException.class)
    public ResponseEntity<String> errorDeTickets(RestClientResponseException e) {
        return ResponseEntity.status(e.getStatusCode())
                .contentType(MediaType.APPLICATION_JSON)
                .body(e.getResponseBodyAsString().isBlank()
                        ? "{\"error\":\"" + e.getStatusText() + "\"}"
                        : e.getResponseBodyAsString());
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<Map<String, Object>> datosInvalidos(MethodArgumentNotValidException e) {
        Map<String, String> campos = new LinkedHashMap<>();
        for (FieldError campo : e.getBindingResult().getFieldErrors()) {
            campos.put(campo.getField(), campo.getDefaultMessage());
        }
        Map<String, Object> cuerpo = new LinkedHashMap<>();
        cuerpo.put("status", 400);
        cuerpo.put("error", "Datos inválidos");
        cuerpo.put("campos", campos);
        return ResponseEntity.badRequest().body(cuerpo);
    }

    private ResponseEntity<Map<String, Object>> error(HttpStatus status, String mensaje) {
        Map<String, Object> cuerpo = new LinkedHashMap<>();
        cuerpo.put("status", status.value());
        cuerpo.put("error", mensaje);
        return ResponseEntity.status(status).body(cuerpo);
    }
}
