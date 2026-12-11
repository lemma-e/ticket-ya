import com.microserviciocliente.servise.LoginProtectionUnavailableException;
import com.microserviciocliente.servise.LoginRateLimitedException;
import com.microserviciocliente.servise.RedisLoginAttemptLimiter;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

// Real, shared Redis with isolated per-test keys; repository, BCrypt and JWT are synthetic.
class LoginAbuseRedisIT extends LoginAbuseFixture {
    private static LettuceConnectionFactory connectionA;
    private static LettuceConnectionFactory connectionB;
    private static StringRedisTemplate redisA;
    private static StringRedisTemplate redisB;
    private String prefix;
    private RedisLoginAttemptLimiter limiterA;
    private RedisLoginAttemptLimiter limiterB;

    @BeforeAll
    static void conectar() {
        int port = Integer.getInteger("ticketya.cache-test.port", 6380);
        if (port == 6379 || port <= 0 || port > 65535) {
            throw new IllegalArgumentException("Usar Redis aislado, nunca el puerto principal");
        }
        connectionA = new LettuceConnectionFactory("127.0.0.1", port);
        connectionA.afterPropertiesSet();
        connectionB = new LettuceConnectionFactory("127.0.0.1", port);
        connectionB.afterPropertiesSet();
        redisA = new StringRedisTemplate(connectionA);
        redisB = new StringRedisTemplate(connectionB);
    }

    @AfterAll
    static void cerrar() {
        try {
            if (connectionB != null) connectionB.destroy();
        } finally {
            if (connectionA != null) connectionA.destroy();
        }
    }

    @BeforeEach
    void configurar() {
        prefix = "ticketya-login-it:" + UUID.randomUUID() + ":";
        limiterA = limiter(redisA, 5, 60, 60, 10);
        limiterB = limiter(redisB, 5, 60, 60, 10);
        super.configurar(limiterA);
    }

    private RedisLoginAttemptLimiter limiter(StringRedisTemplate redis, int account, int accountSeconds,
                                             int global, int globalSeconds) {
        return new RedisLoginAttemptLimiter(redis, account, accountSeconds, global, globalSeconds, prefix);
    }

    @ParameterizedTest
    @ValueSource(strings = {"cliente-prueba", "desconocido-prueba", "legacy-prueba",
            "admin-prueba", "organizador-prueba", "acceso-prueba"})
    void sextoIntentoPorIdentidadSeLimitaAntesDeCredenciales(String id) {
        for (int i = 0; i < 5; i++) assertUnauthorized(login(id, WRONG));
        clearInvocations(clientes, encoder, jwt);
        assertLimited(login(id, WRONG), 60);
    }

    @Test
    void limiteGlobalContieneIntentosSobreIdentidadesDistintas() {
        for (int i = 0; i < 60; i++) assertUnauthorized(login("sintetico-" + i, WRONG));
        clearInvocations(clientes, encoder, jwt);
        assertLimited(login("sintetico-60", WRONG), 10);
    }

    @Test
    void exitosTambienConsumenLaVentanaSinReiniciarla() {
        for (int i = 0; i < 5; i++) {
            assertEquals(200, login("cliente-prueba", CUSTOMER_PASSWORD).getStatusCode().value());
        }
        clearInvocations(clientes, encoder, jwt);
        assertLimited(login("cliente-prueba", CUSTOMER_PASSWORD), 60);
    }

    @Test
    void limiteDeUnaIdentidadNoImpideOtraCuentaLegitima() {
        for (int i = 0; i < 5; i++) assertUnauthorized(login("desconocido-prueba", WRONG));
        clearInvocations(clientes, encoder, jwt);
        assertLimited(login("desconocido-prueba", WRONG), 60);
        assertEquals(200, login("cliente-prueba", CUSTOMER_PASSWORD).getStatusCode().value());
    }

    @Test
    void bcryptRealPrivilegiadoCompartePresupuestoRedis() {
        var real = new org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder(10);
        var servicio = new com.microserviciocliente.servise.LoginService(clientes, real, jwt, limiterA);
        String password = "privilegiado-redis-sintetico";
        String hash = real.encode(password);
        org.springframework.test.util.ReflectionTestUtils.setField(servicio, "idAdmin", "admin-real-prueba");
        org.springframework.test.util.ReflectionTestUtils.setField(servicio, "claveAdmin", hash);
        assertEquals("ADMINISTRADOR", servicio.ingresar("admin-real-prueba", password).get("rol"));
        for (int i = 0; i < 4; i++) {
            assertThrows(IllegalArgumentException.class, () -> servicio.ingresar("admin-real-prueba", hash));
        }
        assertThrows(LoginRateLimitedException.class, () -> servicio.ingresar("admin-real-prueba", password));
        // The second independent connection observes the same budget.
        assertThrows(LoginRateLimitedException.class, () -> limiterB.acquire("admin-real-prueba"));
        verify(jwt, times(1)).generarToken("admin-real-prueba", "ADMINISTRADOR");
        verifyNoInteractions(clientes);
    }

    @Test
    void contratoHttp429NoStoreRetryAfterYNoConsultaCredenciales() throws Exception {
        var mvc = MockMvcBuilders.standaloneSetup(controller).build();
        String body = """
                {"idUsuario":"cliente-prueba","password":"clave-incorrecta-sintetica"}
                """;
        for (int i = 0; i < 5; i++) {
            mvc.perform(post("/clientes/login").contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isUnauthorized())
                    .andExpect(content().string(GENERIC_ERROR));
        }
        clearInvocations(clientes, encoder, jwt);
        mvc.perform(post("/clientes/login").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists(HttpHeaders.RETRY_AFTER))
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andExpect(content().string("Demasiados intentos. Intenta mas tarde"));
        verifyNoInteractions(clientes, encoder, jwt);
    }

    @Test
    void concurrenciaDeDosInstanciasRespetaLimiteDeUnaCuenta() throws Exception {
        assertEquals(5, concurrentAttempts(limiterA, limiterB, false));
    }

    @Test
    void concurrenciaDeDosInstanciasRespetaLimiteGlobalYAcotaClaves() throws Exception {
        var a = limiter(redisA, 5, 60, 6, 10);
        var b = limiter(redisB, 5, 60, 6, 10);
        assertEquals(6, concurrentAttempts(a, b, true));
        Set<String> keys = redisA.keys(prefix + "*");
        assertNotNull(keys);
        assertEquals(7, keys.size(), "One global key and six admitted account keys");
        assertTrue(keys.stream().allMatch(key -> key.equals(prefix + "global")
                || key.substring(prefix.length()).matches("account:[0-9a-f]{64}")));
    }

    private long concurrentAttempts(RedisLoginAttemptLimiter a, RedisLoginAttemptLimiter b,
                                    boolean distinctAccounts) throws Exception {
        int count = 12;
        ExecutorService pool = Executors.newFixedThreadPool(count);
        CyclicBarrier start = new CyclicBarrier(count);
        var futures = new ArrayList<Future<Boolean>>();
        try {
            for (int i = 0; i < count; i++) {
                RedisLoginAttemptLimiter target = i % 2 == 0 ? a : b;
                String id = distinctAccounts ? "cuenta-" + i : "misma-cuenta";
                futures.add(pool.submit(() -> {
                    start.await(10, TimeUnit.SECONDS);
                    try {
                        target.acquire(id);
                        return true;
                    } catch (LoginRateLimitedException ex) {
                        assertTrue(ex.retryAfterSeconds() >= 1);
                        return false;
                    }
                }));
            }
            long allowed = 0;
            for (var future : futures) if (future.get(15, TimeUnit.SECONDS)) allowed++;
            return allowed;
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void intentosRechazadosNoRenuevanTtlNiConsumenPresupuestoGlobal() {
        var a = limiter(redisA, 1, 60, 2, 10);
        var b = limiter(redisB, 1, 60, 2, 10);
        a.acquire("bloqueada");
        Set<String> keys = redisA.keys(prefix + "account:*");
        assertNotNull(keys);
        assertEquals(1, keys.size());
        String key = keys.iterator().next();
        Long before = redisA.getExpire(key, TimeUnit.MILLISECONDS);
        assertNotNull(before);
        assertTrue(before > 0 && before <= 60_000);
        for (int i = 0; i < 10; i++) {
            assertThrows(LoginRateLimitedException.class, () -> b.acquire("bloqueada"));
        }
        Long after = redisA.getExpire(key, TimeUnit.MILLISECONDS);
        assertNotNull(after);
        assertTrue(after > 0 && after <= before);
        assertEquals("1", redisA.opsForValue().get(prefix + "global"));
        assertDoesNotThrow(() -> b.acquire("otra-cuenta"));
    }

    @Test
    void expiracionDeCuentaPermiteNuevoIntento() throws Exception {
        var limiter = limiter(redisA, 1, 1, 60, 10);
        limiter.acquire("cuenta");
        assertThrows(LoginRateLimitedException.class, () -> limiter.acquire("cuenta"));
        Set<String> keys = redisA.keys(prefix + "account:*");
        assertNotNull(keys);
        assertEquals(1, keys.size());
        awaitExpiration(keys.iterator().next());
        assertDoesNotThrow(() -> limiter.acquire("cuenta"));
    }

    @Test
    void expiracionGlobalPermiteOtraCuentaSinDesbloquearLaAnterior() throws Exception {
        var limiter = limiter(redisB, 1, 60, 1, 1);
        limiter.acquire("cuenta");
        assertThrows(LoginRateLimitedException.class, () -> limiter.acquire("otra"));
        awaitExpiration(prefix + "global");
        assertThrows(LoginRateLimitedException.class, () -> limiter.acquire("cuenta"));
        assertDoesNotThrow(() -> limiter.acquire("otra"));
    }

    private void awaitExpiration(String key) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (Boolean.TRUE.equals(redisA.hasKey(key)) && System.nanoTime() < deadline) {
            Thread.sleep(25);
        }
        assertEquals(Boolean.FALSE, redisA.hasKey(key));
    }

    @Test
    void contadorSinExpiracionFallaCerradoYNoEmiteJwt() {
        // Corrupt only this test's uniquely namespaced key.
        redisA.opsForValue().set(prefix + "global", "1", Duration.ofSeconds(60));
        assertTrue(Boolean.TRUE.equals(redisA.persist(prefix + "global")));
        try {
            var response = login("cliente-prueba", CUSTOMER_PASSWORD);
            assertEquals(503, response.getStatusCode().value());
            assertEquals("Inicio de sesion temporalmente no disponible", response.getBody());
            verifyNoInteractions(clientes, encoder, jwt);
        } finally {
            redisA.delete(prefix + "global");
        }
    }

    @Test
    void contadorCorruptoFallaCerrado() {
        redisA.opsForValue().set(prefix + "global", "not-a-counter", Duration.ofSeconds(60));
        assertThrows(LoginProtectionUnavailableException.class, () -> limiterB.acquire("cuenta"));
    }
}
