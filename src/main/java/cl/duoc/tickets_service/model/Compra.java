package cl.duoc.tickets_service.model;

import jakarta.persistence.*;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * Compra de entradas ya procesada (Examen).
 *
 * <p><b>Idempotencia:</b> {@code compraId} lo genera el BFF y es único. Si el mismo mensaje
 * llega dos veces (reintento o reenvío), la restricción única impide guardar la compra duplicada.
 */
@Entity
@Table(name = "compras", uniqueConstraints = @UniqueConstraint(name = "uk_compras_compra_id", columnNames = "compra_id"))
@Data
@NoArgsConstructor
public class Compra {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** Identificador de la compra generado por el BFF (UUID). */
    @Column(name = "compra_id", nullable = false, length = 36)
    private String compraId;

    @Column(nullable = false)
    private Long eventoId;

    private String nombreEvento;
    private LocalDate fechaEvento;

    @Column(nullable = false)
    private Integer cantidad;

    @Column(nullable = false)
    private Double precioUnitario;

    @Column(nullable = false)
    private Double total;

    /** sub del token del comprador (dueño de la compra). */
    @Column(nullable = false)
    private String usuarioId;

    private String email;

    /** Estado final: CONFIRMADA. */
    private String estado;

    /** Ruta del comprobante PDF en Amazon S3. */
    private String rutaS3;

    private LocalDateTime fechaCompra;
}
