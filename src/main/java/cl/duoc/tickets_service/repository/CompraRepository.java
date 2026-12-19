package cl.duoc.tickets_service.repository;

import cl.duoc.tickets_service.model.Compra;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface CompraRepository extends JpaRepository<Compra, Long> {

    Optional<Compra> findByCompraId(String compraId);

    List<Compra> findByUsuarioIdOrderByIdDesc(String usuarioId);

    List<Compra> findAllByOrderByIdDesc();
}
