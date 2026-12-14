package cl.duoc.tickets_service.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Mensaje que se publica en la cola 2 cuando un ticket falla (Semana 8).
 * Guarda los datos del ticket y el motivo, para poder revisarlo o reintentarlo.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class TicketError {

    /** Datos del ticket que falló, en texto. */
    private String datos;
    /** Por qué falló. */
    private String motivo;
    /** Momento del error (ISO-8601). */
    private String fecha;
}
