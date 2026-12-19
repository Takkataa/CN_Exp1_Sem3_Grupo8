package cl.duoc.bff.dto;

/**
 * Mensaje JSON que el BFF publica en la cola compras.solicitudes.
 * {@code compraId} es un UUID: tickets-service lo usa para no duplicar la compra (idempotencia).
 */
public record CompraMensaje(String compraId, Long eventoId, Integer cantidad,
                            String usuarioId, String email, String fechaSolicitud) {
}
