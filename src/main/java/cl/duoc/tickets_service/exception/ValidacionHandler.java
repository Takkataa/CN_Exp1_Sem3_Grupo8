package cl.duoc.tickets_service.exception;

import cl.duoc.tickets_service.dto.TicketRequest;
import cl.duoc.tickets_service.service.ColaProductorService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Maneja los datos inválidos (Semana 8).
 *
 * <p>Si falla la validación al <b>generar</b> un ticket (por ejemplo, precio negativo),
 * además de responder 400 se envían los datos a la cola 2 de errores, como pide el caso:
 * "en caso de fallar este ticket debe ser enviado a la cola 2".
 */
@RestControllerAdvice
@RequiredArgsConstructor
public class ValidacionHandler {

    private final ColaProductorService productor;

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<Map<String, Object>> datosInvalidos(MethodArgumentNotValidException ex) {
        Map<String, String> errores = new LinkedHashMap<>();
        for (FieldError campo : ex.getBindingResult().getFieldErrors()) {
            errores.put(campo.getField(), campo.getDefaultMessage());
        }

        // Solo los tickets nuevos van a la cola de errores (no las modificaciones)
        if (ex.getBindingResult().getTarget() instanceof TicketRequest ticket) {
            productor.enviarAErrores(ticket.toString(), "Datos inválidos: " + errores);
        }

        Map<String, Object> cuerpo = new LinkedHashMap<>();
        cuerpo.put("status", 400);
        cuerpo.put("error", "Datos inválidos");
        cuerpo.put("campos", errores);
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(cuerpo);
    }
}
