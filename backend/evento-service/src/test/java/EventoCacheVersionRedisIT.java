import com.microServicioEvento.config.RedisCacheConfig;
import com.microServicioEvento.service.EventoCacheVersion;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.cache.autoconfigure.CacheAutoConfiguration;
import org.springframework.cache.Cache;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.MapPropertySource;
import org.springframework.data.redis.cache.RedisCacheManager;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;

import org.springframework.data.redis.core.StringRedisTemplate;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;

class EventoCacheVersionRedisIT {
    private AnnotationConfigApplicationContext contextoA;
    private AnnotationConfigApplicationContext contextoB;
    private String prefijo;
    private RedisCacheManager managerA;
    private RedisCacheManager managerB;
    private EventoCacheVersion versionA;
    private EventoCacheVersion versionB;

    @BeforeEach
    void conectar() {
        int puerto = Integer.getInteger("ticketya.cache-test.port", 6380);
        prefijo = "ticketya-cache-it:" + UUID.randomUUID() + ":";

        contextoA = contexto(puerto);
        contextoB = contexto(puerto);
        managerA = contextoA.getBean(RedisCacheManager.class);
        managerB = contextoB.getBean(RedisCacheManager.class);
        versionA = new EventoCacheVersion(managerA);
        versionB = new EventoCacheVersion(managerB);
    }

    private AnnotationConfigApplicationContext contexto(int puerto) {
        AnnotationConfigApplicationContext contexto = new AnnotationConfigApplicationContext();
        contexto.getEnvironment().getPropertySources().addFirst(new MapPropertySource(
                "redis-it", Map.of(
                        "spring.cache.type", "redis",
                        "spring.cache.redis.time-to-live", "5m",
                        "spring.cache.redis.cache-null-values", "false",
                        "spring.cache.redis.key-prefix", prefijo,
                        "spring.cache.redis.use-key-prefix", "true")));
        contexto.registerBean(LettuceConnectionFactory.class,
                () -> new LettuceConnectionFactory("127.0.0.1", puerto));
        contexto.register(Config.class);
        try {
            contexto.refresh();
            return contexto;
        } catch (RuntimeException ex) {
            contexto.close();
            throw ex;
        }
    }

    @Configuration(proxyBeanMethods = false)
    @EnableCaching
    @Import(RedisCacheConfig.class)
    @ImportAutoConfiguration(CacheAutoConfiguration.class)
    static class Config {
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
            try {
                if (contextoA != null) contextoA.close();
            } finally {
                if (contextoB != null) contextoB.close();
            }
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

    @Test
    void politicaRealConservaTtlYVisibilidadDeEscriturasYBorrados() {
        Cache catalogoA = managerA.getCache("catalogo-eventos");
        Cache catalogoB = managerB.getCache("catalogo-eventos");
        StringRedisTemplate redis = new StringRedisTemplate(
                contextoA.getBean(LettuceConnectionFactory.class));

        catalogoA.put("prueba", "PUBLICADO");
        assertEquals("PUBLICADO", catalogoB.get("prueba", String.class));

        Long ttl = redis.getExpire(prefijo + "catalogo-eventos::prueba", TimeUnit.MILLISECONDS);
        assertNotNull(ttl);
        assertTrue(ttl > 0 && ttl <= 300_000, "TTL debe conservar el limite de cinco minutos");
        assertThrows(IllegalArgumentException.class, () -> catalogoA.put("nulo", null));
        assertNull(catalogoB.get("nulo"));

        catalogoA.evict("prueba");
        assertNull(catalogoB.get("prueba"));

        catalogoB.put("otra", "PUBLICADO");
        assertEquals("PUBLICADO", catalogoA.get("otra", String.class));
        catalogoA.clear();
        assertNull(catalogoB.get("otra"));
    }

}
