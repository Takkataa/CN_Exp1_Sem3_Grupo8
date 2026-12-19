package cl.duoc.bff.dto;

/**
 * Resumen que recibe el cliente al comprar: detalle del evento, número de entradas,
 * precio unitario y total.
 */
public record ResumenCompra(String compraId, String estado, Long eventoId, String evento, String fechaEvento,
                            Integer cantidad, Double precioUnitario, Double total, String mensaje) {
}
