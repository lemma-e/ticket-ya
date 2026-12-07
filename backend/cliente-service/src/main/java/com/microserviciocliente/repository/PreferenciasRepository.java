package com.microserviciocliente.repository;

import com.microserviciocliente.entity.PreferenciasEntity;
import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.stream.Stream;

@Repository
public interface PreferenciasRepository extends MongoRepository<PreferenciasEntity, String> {
    List<PreferenciasEntity> findByIdCliente(String idCliente);
    List<PreferenciasEntity> findByIdParticipanteIn(List<String> idsParticipantes);
    Stream<PreferenciasEntity> streamByIdClienteNot(String idCliente);
    Stream<PreferenciasEntity> streamByIdClienteInAndIdEventoIsNotNull(List<String> idsClientes);
}
