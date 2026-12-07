package com.microserviciocliente.servise;

import com.microserviciocliente.entity.PreferenciasEntity;
import com.microserviciocliente.repository.PreferenciasRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.mongodb.core.FindAndReplaceOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.security.access.AccessDeniedException;
import java.util.List;

@Service
public class PreferenciasService {

    @Autowired
    private PreferenciasRepository preferenciasRepository;
    @Autowired
    private MongoTemplate mongoTemplate;

    /**
     * Busca las preferencias de un cliente por su ID
     *
     * @param idCliente ID del cliente
     * @return lista de preferencias del cliente
     */
    public List<PreferenciasEntity> findByidCliente(String idCliente) {
        return preferenciasRepository.findByIdCliente(idCliente);
    }

    /**
     * Guarda las preferencias de un cliente en la BD
     *
     * @param preferenciasEntity preferencias que queremos guardar
     * @return preferencias guardadas
     */
    public PreferenciasEntity savePreferencia(
            PreferenciasEntity preferenciasEntity) {

        // Si no tiene ID, generar uno nuevo e insertar sin sobrescribir
        if (preferenciasEntity.getId() == null
                || preferenciasEntity.getId().isBlank()) {

            preferenciasEntity.generarId();
            return preferenciasRepository.insert(preferenciasEntity);
        }

        // Validar la titularidad en la misma operacion de escritura
        Query filtro = Query.query(
                Criteria.where("id").is(preferenciasEntity.getId())
                        .and("idCliente").is(preferenciasEntity.getIdCliente())
        );

        // MongoTemplate requiere que el documento de reemplazo no tenga ID
        PreferenciasEntity reemplazo = new PreferenciasEntity(
                null,
                preferenciasEntity.getIdCliente(),
                preferenciasEntity.getIdEvento(),
                preferenciasEntity.getIdParticipante(),
                preferenciasEntity.getIdLugar(),
                preferenciasEntity.getCiudad(),
                preferenciasEntity.getTipo()
        );

        try {
            return mongoTemplate.findAndReplace(
                    filtro,
                    reemplazo,
                    FindAndReplaceOptions.options().upsert().returnNew()
            );
        } catch (DuplicateKeyException e) {

            // Si otra solicitud creo el ID, reintentar solo para el mismo propietario
            PreferenciasEntity actualizada = mongoTemplate.findAndReplace(
                    filtro,
                    reemplazo,
                    FindAndReplaceOptions.options().returnNew()
            );

            if (actualizada == null) {
                throw new AccessDeniedException(
                        "No tiene permisos para modificar esta preferencia");
            }

            return actualizada;
        }
    }
}