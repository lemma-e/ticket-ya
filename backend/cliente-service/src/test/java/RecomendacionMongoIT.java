import com.microserviciocliente.client.ApiService;
import com.microserviciocliente.dto.EventoEntityDTO;
import com.microserviciocliente.entity.PreferenciasEntity;
import com.microserviciocliente.repository.ClienteRepository;
import com.microserviciocliente.repository.PreferenciasRepository;
import com.microserviciocliente.servise.RecomendacionService;
import com.mongodb.client.MongoClients;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.repository.support.MongoRepositoryFactory;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class RecomendacionMongoIT {

    @Test
    void recomendacionesConMongoRealYMultiplesLotes() {
        String base = "ticketya_test_" + UUID.randomUUID();

        try (var mongo = MongoClients.create(
                "mongodb://127.0.0.1:27018/?serverSelectionTimeoutMS=3000")) {

            try {
                MongoTemplate template = new MongoTemplate(mongo, base);

                PreferenciasRepository repositorio =
                        new MongoRepositoryFactory(template)
                                .getRepository(PreferenciasRepository.class);

                List<PreferenciasEntity> preferencias = new ArrayList<>();

                preferencias.add(pref("c1", " TANDÍL ", null));

                for (int i = 0; i < 205; i++) {
                    String cliente = "similar-" + i;

                    preferencias.add(pref(cliente, "tandíl", null));
                    preferencias.add(pref(cliente, null,
                            i == 0 ? "e2" : "e1"));
                }

                preferencias.add(pref("similar-0", null, "e2"));

                for (int i = 0; i < 100; i++) {
                    preferencias.add(pref(
                            "otro-" + i, "Azul", "e3"));
                }

                preferencias.add(pref(null, "tandíl", "e3"));
                preferencias.add(pref(" ", "tandíl", "e3"));

                repositorio.insert(preferencias);

                ClienteRepository clientes = mock(ClienteRepository.class);
                ApiService api = mock(ApiService.class);

                when(clientes.existsById("c1")).thenReturn(true);

                when(api.buscarEventos()).thenReturn(List.of(
                        evento("e1"),
                        evento("e2"),
                        evento("e3")
                ));

                RecomendacionService servicio =
                        new RecomendacionService();

                ReflectionTestUtils.setField(
                        servicio, "clienteRepository", clientes);

                ReflectionTestUtils.setField(
                        servicio, "preferenciasRepository", repositorio);

                ReflectionTestUtils.setField(
                        servicio, "apiService", api);

                assertEquals(List.of("e1", "e2"),
                        servicio.obtenerRecomendaciones("c1")
                                .stream()
                                .map(EventoEntityDTO::getId)
                                .toList());

                assertEquals(preferencias.size(), repositorio.count());

            } finally {
                mongo.getDatabase(base).drop();
            }
        }
    }

    private PreferenciasEntity pref(
            String cliente, String ciudad, String evento) {

        PreferenciasEntity pref = new PreferenciasEntity();
        pref.setId(UUID.randomUUID().toString());
        pref.setIdCliente(cliente);
        pref.setCiudad(ciudad);
        pref.setIdEvento(evento);

        return pref;
    }

    private EventoEntityDTO evento(String id) {
        EventoEntityDTO evento = new EventoEntityDTO();
        evento.setId(id);
        evento.setEstado("PUBLICADO");
        evento.setFechaHora("2099-05-20T20:00:00");

        return evento;
    }
}