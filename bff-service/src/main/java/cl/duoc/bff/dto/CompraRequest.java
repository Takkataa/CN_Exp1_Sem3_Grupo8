package cl.duoc.bff.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

/**
 * Compra que envía el frontend: el evento elegido y la cantidad de entradas.
 */
public record CompraRequest(
        @NotNull(message = "Debe elegir un evento") Long eventoId,
        @NotNull(message = "Debe indicar la cantidad") @Min(value = 1, message = "Mínimo 1 entrada")
        @Max(value = 10, message = "Máximo 10 entradas por compra") Integer cantidad) {
}
