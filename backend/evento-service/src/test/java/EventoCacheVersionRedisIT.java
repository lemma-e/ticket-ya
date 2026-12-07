import com.microServicioEvento.service.EventoCacheVersion;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.cache.RedisCacheConfiguration;
import org.springframework.data.redis.cache.RedisCacheManager;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;

import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;

class EventoCacheVersionRedisIT {
    private LettuceConnectionFactory conexionA;
    private LettuceConnectionFactory conexionB;
    private RedisCacheManager managerA;
    private RedisCacheManager managerB;
    private EventoCacheVersion versionA;
    private EventoCacheVersion versionB;

    @BeforeEach
    void conectar() {
        int puerto = Integer.getInteger("ticketya.cache-test.port", 6380);
        String prefijo = "ticketya-cache-it:" + UUID.randomUUID() + ":";

        conexionA = new LettuceConnectionFactory("127.0.0.1", puerto);
        conexionA.afterPropertiesSet();
        conexionB = new LettuceConnectionFactory("127.0.0.1", puerto);
        conexionB.afterPropertiesSet();

        managerA = manager(conexionA, prefijo);
        managerB = manager(conexionB, prefijo);
        versionA = new EventoCacheVersion(managerA);
        versionB = new EventoCacheVersion(managerB);
    }

    private RedisCacheManager manager(LettuceConnectionFactory conexion, String prefijo) {
        RedisCacheManager manager = RedisCacheManager.builder(conexion)
                .cacheDefaults(RedisCacheConfiguration.defaultCacheConfig()
                        .entryTtl(Duration.ofMinutes(5))
                        .disableCachingNullValues()
                        .prefixCacheNameWith(prefijo))
                .build();
        manager.afterPropertiesSet();
        return manager;
    }

    @AfterEach
    void cerrar() {
        try {
            if (managerA != null) {
                // Las claves tienen un prefijo exclusivo de esta prueba.
                managerA.getCache("version-eventos").clear();
                managerA.getCache("catalogo-eventos").clear();
                managerA.getCache("busqueda-eventos").clear();
            }
        } finally {
            if (conexionA != null) conexionA.destroy();
            if (conexionB != null) conexionB.destroy();
        }
    }

    @Test
    void dosInstanciasCompartenVersionYNoReutilizanEscriturasTardias() throws Exception {
        ExecutorService executor = Executors.newFixedThreadPool(2);
        CyclicBarrier inicio = new CyclicBarrier(2);

        try {
            Future<String> a = executor.submit(() -> {
                inicio.await(10, TimeUnit.SECONDS);
                return versionA.actual();
            });
            Future<String> b = executor.submit(() -> {
                inicio.await(10, TimeUnit.SECONDS);
                return versionB.actual();
            });

            String anterior = a.get(15, TimeUnit.SECONDS);
            assertEquals(anterior, b.get(15, TimeUnit.SECONDS));

            managerA.getCache("catalogo-eventos").put(anterior, "PUBLICADO");
            assertEquals("PUBLICADO",
                    managerB.getCache("catalogo-eventos").get(anterior, String.class));

            versionA.avanzar();
            String vigente = versionB.actual();
            assertNotEquals(anterior, vigente);
            assertEquals(vigente, versionA.actual());

            // Una consulta empezada con la version anterior termina tarde.
            managerB.getCache("catalogo-eventos").put(anterior, "PUBLICADO");
            managerB.getCache("busqueda-eventos").put(anterior + ":filtro", "PUBLICADO");

            assertNull(managerA.getCache("catalogo-eventos").get(vigente));
            assertNull(managerA.getCache("busqueda-eventos").get(vigente + ":filtro"));
            assertEquals(vigente, versionB.actual());
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void perderLaVersionNoReactivaEntradasAntiguas() {
        String anterior = versionA.actual();
        managerA.getCache("catalogo-eventos").put(anterior, "PUBLICADO");

        // Simula expiracion o eviction de la clave de version.
        managerB.getCache("version-eventos").evict("version");

        String vigente = versionB.actual();
        assertNotEquals(anterior, vigente);
        assertEquals(vigente, versionA.actual());
        assertNull(managerB.getCache("catalogo-eventos").get(vigente));
    }
}
