import com.microserviciocliente.entity.PreferenciasEntity;
import com.microserviciocliente.repository.PreferenciasRepository;
import com.microserviciocliente.servise.PreferenciasService;
import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.repository.support.MongoRepositoryFactory;
import org.springframework.security.access.AccessDeniedException;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;

class PreferenciasOwnershipIT {

    private MongoClient mongo;
    private String base;
    private AnnotationConfigApplicationContext contexto;
    private PreferenciasRepository repositorio;
    private PreferenciasService servicio;

    @BeforeEach
    void preparar() {
        base = "ticketya_test_" + UUID.randomUUID();

        mongo = MongoClients.create(
                "mongodb://127.0.0.1:27018/?serverSelectionTimeoutMS=3000");

        MongoTemplate template = new MongoTemplate(mongo, base);

        contexto = new AnnotationConfigApplicationContext();

        contexto.registerBean(MongoTemplate.class, () -> template);
        contexto.registerBean(PreferenciasRepository.class,
                () -> new MongoRepositoryFactory(template)
                        .getRepository(PreferenciasRepository.class));
        contexto.registerBean(PreferenciasService.class);
        contexto.refresh();

        repositorio = contexto.getBean(PreferenciasRepository.class);
        servicio = contexto.getBean(PreferenciasService.class);
    }

    @AfterEach
    void limpiar() {
        try {
            if (mongo != null) {
                mongo.getDatabase(base).drop();
            }
        } finally {
            try {
                if (contexto != null) {
                    contexto.close();
                }
            } finally {
                if (mongo != null) {
                    mongo.close();
                }
            }
        }
    }

    private PreferenciasEntity preferencia(
            String id, String cliente, String evento) {

        PreferenciasEntity p = new PreferenciasEntity();
        p.setId(id);
        p.setIdCliente(cliente);
        p.setIdEvento(evento);
        return p;
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"cliente-2", " "})
    void noPermiteSobrescribirPreferenciaAjena(String propietario) {
        PreferenciasEntity original =
                preferencia("preferencia-1", "cliente-1", "evento-1");

        repositorio.insert(original);

        PreferenciasEntity solicitud =
                preferencia("preferencia-1", propietario, "evento-2");

        assertAll(
                () -> assertThrows(
                        AccessDeniedException.class,
                        () -> servicio.savePreferencia(solicitud)
                ),
                () -> assertEquals(original,
                        repositorio.findById("preferencia-1")
                                .orElseThrow()),
                () -> assertEquals(1, repositorio.count())
        );
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" "})
    void generaIdParaPreferenciaNueva(String id) {
        PreferenciasEntity solicitud =
                preferencia(id, "cliente-1", "evento-1");

        PreferenciasEntity resultado =
                servicio.savePreferencia(solicitud);

        assertNotNull(resultado.getId());
        assertDoesNotThrow(() -> UUID.fromString(resultado.getId()));

        assertEquals(resultado,
                repositorio.findById(resultado.getId()).orElseThrow());

        assertEquals(1, repositorio.count());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "preferencia-123",
            "507f1f77bcf86cd799439011"
    })
    void conservaIdDisponible(String id) {
        PreferenciasEntity solicitud =
                preferencia(id, "cliente-1", "evento-1");

        PreferenciasEntity resultado =
                servicio.savePreferencia(solicitud);

        assertEquals(id, resultado.getId());
        assertEquals(resultado,
                repositorio.findById(id).orElseThrow());

        assertEquals(1, repositorio.count());
    }

    @Test
    void permiteActualizarPreferenciaPropia() {
        PreferenciasEntity original =
                preferencia("preferencia-1", "cliente-1", "evento-1");

        original.setCiudad("Tandil");
        repositorio.insert(original);

        PreferenciasEntity solicitud =
                preferencia("preferencia-1", "cliente-1", "evento-2");

        PreferenciasEntity resultado =
                servicio.savePreferencia(solicitud);

        assertEquals("preferencia-1", resultado.getId());
        assertEquals("cliente-1", resultado.getIdCliente());
        assertEquals("evento-2", resultado.getIdEvento());
        assertNull(resultado.getCiudad());

        assertEquals(resultado,
                repositorio.findById("preferencia-1").orElseThrow());

        assertEquals(1, repositorio.count());
    }

    private boolean guardarConcurrente(
            PreferenciasEntity p,
            CountDownLatch listos,
            CountDownLatch inicio) throws InterruptedException {

        listos.countDown();

        if (!inicio.await(5, TimeUnit.SECONDS)) {
            throw new IllegalStateException("Tiempo de espera agotado");
        }

        try {
            servicio.savePreferencia(p);
            return true;
        } catch (AccessDeniedException e) {
            return false;
        }
    }

    private List<Boolean> guardarEnParalelo(
            PreferenciasEntity a,
            PreferenciasEntity b) throws Exception {

        ExecutorService executor = Executors.newFixedThreadPool(2);
        CountDownLatch listos = new CountDownLatch(2);
        CountDownLatch inicio = new CountDownLatch(1);

        try {
            Future<Boolean> resultadoA = executor.submit(
                    () -> guardarConcurrente(a, listos, inicio));

            Future<Boolean> resultadoB = executor.submit(
                    () -> guardarConcurrente(b, listos, inicio));

            assertTrue(listos.await(5, TimeUnit.SECONDS));
            inicio.countDown();

            return List.of(
                    resultadoA.get(10, TimeUnit.SECONDS),
                    resultadoB.get(10, TimeUnit.SECONDS)
            );
        } finally {
            inicio.countDown();
            executor.shutdownNow();
            assertTrue(executor.awaitTermination(10, TimeUnit.SECONDS));
        }
    }

    @Test
    void dosPropietariosNoPuedenGuardarElMismoId() throws Exception {
        PreferenciasEntity a =
                preferencia("preferencia-1", "cliente-1", "evento-1");

        PreferenciasEntity b =
                preferencia("preferencia-1", "cliente-2", "evento-2");

        List<Boolean> resultados = guardarEnParalelo(a, b);

        assertNotEquals(resultados.get(0), resultados.get(1));

        PreferenciasEntity ganadora = resultados.get(0) ? a : b;

        assertEquals(ganadora,
                repositorio.findById("preferencia-1").orElseThrow());

        assertEquals(1, repositorio.count());
    }

    @Test
    void permiteSolicitudesConcurrentesDelMismoPropietario()
            throws Exception {

        PreferenciasEntity a =
                preferencia("preferencia-1", "cliente-1", "evento-1");

        PreferenciasEntity b =
                preferencia("preferencia-1", "cliente-1", "evento-2");

        assertEquals(List.of(true, true), guardarEnParalelo(a, b));

        PreferenciasEntity guardada =
                repositorio.findById("preferencia-1").orElseThrow();

        assertEquals("cliente-1", guardada.getIdCliente());
        assertTrue(List.of("evento-1", "evento-2")
                .contains(guardada.getIdEvento()));

        assertEquals(1, repositorio.count());
    }
}