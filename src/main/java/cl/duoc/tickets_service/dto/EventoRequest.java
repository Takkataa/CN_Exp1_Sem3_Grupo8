package cl.duoc.tickets_service.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

import java.time.LocalDate;

/**
 * Datos para agregar un evento (Examen).
 *
 * @param nombre nombre del evento
 * @param fecha  fecha del evento (formato aaaa-mm-dd)
 * @param precio precio unitario de la entrada, mayor a 0
 */
public record EventoRequest(
        @NotBlank(message = "El nombre es obligatorio") String nombre,
        @NotNull(message = "La fecha es obligatoria") LocalDate fecha,
        @NotNull(message = "El precio es obligatorio") @Positive(message = "El precio debe ser mayor a 0") Double precio) {
}
