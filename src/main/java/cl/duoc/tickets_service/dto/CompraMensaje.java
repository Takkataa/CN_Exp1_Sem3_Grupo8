package cl.duoc.tickets_service.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Mensaje JSON de la cola {@code compras.solicitudes} (Examen). Lo publica el BFF.
 * Las fechas viajan como texto para que el formato sea el mismo en ambos microservicios.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class CompraMensaje {

    /** UUID generado por el BFF: clave de idempotencia. */
    private String compraId;
    private Long eventoId;
    private Integer cantidad;
    private String usuarioId;
    private String email;
    private String fechaSolicitud;
}
