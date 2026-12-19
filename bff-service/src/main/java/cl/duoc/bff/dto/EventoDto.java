package cl.duoc.bff.dto;

/** Evento tal como lo devuelve tickets-service. */
public record EventoDto(Long id, String nombre, String fecha, Double precio) {
}
