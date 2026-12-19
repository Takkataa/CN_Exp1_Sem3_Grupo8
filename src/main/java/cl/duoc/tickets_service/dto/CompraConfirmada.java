package cl.duoc.tickets_service.dto;

import cl.duoc.tickets_service.model.Compra;

/**
 * Mensaje JSON de la cola {@code compras.confirmadas} (Examen): resumen de la compra guardada.
 */
public record CompraConfirmada(
        String compraId,
        Long eventoId,
        String nombreEvento,
        String fechaEvento,
        Integer cantidad,
        Double precioUnitario,
        Double total,
        String usuarioId,
        String estado,
        String rutaS3,
        String fechaCompra) {

    public static CompraConfirmada desde(Compra c) {
        return new CompraConfirmada(c.getCompraId(), c.getEventoId(), c.getNombreEvento(),
                String.valueOf(c.getFechaEvento()), c.getCantidad(), c.getPrecioUnitario(), c.getTotal(),
                c.getUsuarioId(), c.getEstado(), c.getRutaS3(), String.valueOf(c.getFechaCompra()));
    }
}
