package com.microserviciocliente.repository;

import com.microserviciocliente.entity.NotificacionEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.domain.Pageable;
import java.util.List;
import java.util.Optional;

public interface NotificacionRepository extends JpaRepository<NotificacionEntity, Long> {
    Optional<NotificacionEntity> findByTipoAndReferenciaAndIdEventoAndIdCliente(
            String tipo, String referencia, String idEvento, String idCliente);
    List<NotificacionEntity> findByIdClienteOrderByFechaCreacionDesc(String idCliente);
    List<NotificacionEntity> findByIdClienteOrderByFechaCreacionDescIdDesc(String idCliente, Pageable pageable);
    List<NotificacionEntity> findTop50ByEstadoEmailInAndIntentosEmailLessThanOrderByFechaCreacionAsc(
            List<String> estados, int intentos);
    List<NotificacionEntity> findByIdClienteAndEstadoEmail(String idCliente, String estadoEmail);
}
