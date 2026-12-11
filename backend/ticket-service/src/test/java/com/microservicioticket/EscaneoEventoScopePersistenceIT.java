package com.microservicioticket;

import com.microservicioticket.Repository.CompraRepository;
import com.microservicioticket.Repository.TicketRepository;
import com.microservicioticket.entity.CompraEntity;
import com.microservicioticket.entity.TicketEntity;
import com.nimbusds.jwt.JWTClaimsSet;
import com.ticketya.security.JwtPolicy;
import com.ticketya.security.JwtTestKeys;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.web.client.RestTemplate;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.net.URI;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

// No transaction at test level: each HTTP request must commit or roll back independently.
@SpringBootTest(classes = TicketServiceApplication.class, properties = {
        "ticketya.demo.seed=false",
        "ticketya.flyway.adopt-existing=false",
        "spring.jpa.hibernate.ddl-auto=validate",
        "spring.flyway.enabled=true",
        "ticketya.internal.evento-ticket.key=fixture-interna-s0309-no-produccion",
        "ticketya.acceso.id=operador-s0309-persistencia",
        "ticketya.acceso.event-ids=evento-a-s0309, evento-b-s0309",
        "spring.data.redis.host=127.0.0.1",
        "spring.data.redis.port=1"
})
@AutoConfigureMockMvc
class EscaneoEventoScopePersistenceIT {
    private static final String OPERADOR = "operador-s0309-persistencia";
    private static final String A = "evento-a-s0309";
    private static final String B = "evento-b-s0309";
    private static final String C = "evento-c-s0309";
    @Autowired MockMvc mvc;
    @Autowired TicketRepository tickets;
    @Autowired CompraRepository compras;
    @Autowired JdbcTemplate jdbc;
    @MockitoBean RestTemplate eventos;
    @MockitoBean StringRedisTemplate redis;

    @DynamicPropertySource
    static void entorno(DynamicPropertyRegistry registry) {
        // Never fall back to the application datasource. The validation script supplies
        // a newly created loopback-only PostgreSQL and disposable credentials.
        String puerto = System.getProperty("ticketya.qr-scope-test.port", "");
        String clave = System.getenv("TICKETYA_QR_SCOPE_TEST_PASSWORD");
        if (!puerto.matches("[0-9]{1,5}") || Integer.parseInt(puerto) <= 1024
                || Integer.parseInt(puerto) > 65535 || clave == null || clave.isBlank()) {
            throw new IllegalStateException("Se requiere PostgreSQL sintetico S03-09");
        }
        String url = "jdbc:postgresql://127.0.0.1:" + puerto + "/ticketya_security_qr_scope_test";
        registry.add("spring.datasource.url", () -> url);
        registry.add("spring.datasource.username", () -> "ticketya_qr_test");
        registry.add("spring.datasource.password", () -> clave);
        registry.add("spring.flyway.url", () -> url);
        registry.add("spring.flyway.user", () -> "ticketya_qr_test");
        registry.add("spring.flyway.password", () -> clave);
        JwtTestKeys.publicProperty(registry);
    }

    @BeforeEach
    void configurarEvento() {
        when(eventos.getForObject(any(URI.class), eq(Map.class))).thenAnswer(invocation -> {
            URI uri = invocation.getArgument(0);
            String path = uri.getPath();
            String id = path.substring(path.lastIndexOf('/') + 1);
            return Map.of("id", id, "estado", "PUBLICADO");
        });
    }

    private TicketEntity entrada(String evento, String estadoCompra, String devolucion, boolean usada) {
        CompraEntity compra = new CompraEntity();
        compra.setIdCliente("cliente-s0309");
        compra.setIdEvento(evento);
        compra.setIdSector(101L);
        compra.setCantidadEntradas(1);
        compra.setTotal(new BigDecimal("100.00"));
        compra.setMedioPago("TARJETA");
        compra.setEstado(estadoCompra);
        compra.setFechaCompra(Instant.now());
        compra.setClaveIdempotencia(UUID.randomUUID().toString());
        compra.setHuellaSolicitud(UUID.randomUUID().toString());
        compra.setNotificacionEnviada(true);
        compra = compras.saveAndFlush(compra);

        TicketEntity ticket = new TicketEntity();
        ticket.setIdCompra(compra.getId());
        ticket.setIdEvento(evento);
        ticket.setIdCliente(compra.getIdCliente());
        ticket.setIdSector(compra.getIdSector());
        ticket.setIdAsiento(1000L + compra.getId());
        ticket.setPrecio(new BigDecimal("100.00"));
        ticket.setQrCode("S0309-" + UUID.randomUUID());
        ticket.setEstadoDevolucion(devolucion);
        ticket.setUsado(usada);
        return tickets.saveAndFlush(ticket);
    }

    private TicketEntity entrada(String evento) {
        return entrada(evento, "CONFIRMADA", "SIN_SOLICITUD", false);
    }

    private static String jwt(String rol, String sub) throws Exception {
        Instant ahora = Instant.now();
        return JwtTestKeys.current().sign(new JWTClaimsSet.Builder()
                .issuer(JwtPolicy.ISSUER).audience(JwtPolicy.AUDIENCE)
                .subject(sub).claim("roles", rol)
                .issueTime(Date.from(ahora.minusSeconds(5)))
                .expirationTime(Date.from(ahora.plusSeconds(300))).build());
    }

    private MvcResult escanear(String qr, String evento, String token) throws Exception {
        return mvc.perform(post("/ticket/escanearQrcode")
                .param("qrCode", qr).param("idEvento", evento)
                .header("Authorization", "Bearer " + token)).andReturn();
    }

    private void estado(TicketEntity ticket, boolean esperado) {
        TicketEntity persistido = tickets.findById(ticket.getId()).orElseThrow();
        assertEquals(esperado, persistido.isUsado());
        assertEquals(ticket.getEstadoDevolucion(), persistido.getEstadoDevolucion());
        assertEquals(ticket.getIdEvento(), persistido.getIdEvento());
        assertEquals(ticket.getIdCompra(), persistido.getIdCompra());
        assertEquals(ticket.getQrCode(), persistido.getQrCode());
    }

    @ParameterizedTest
    @ValueSource(strings = {A, B})
    void operadorAsignadoMarcaUsado(String evento) throws Exception {
        TicketEntity t = entrada(evento);
        assertEquals(200, escanear(t.getQrCode(), evento, jwt("PERSONAL_ACCESO", OPERADOR)).getResponse().getStatus());
        estado(t, true);
    }

    @Test
    void operadorNoAsignadoNoModificaTicketExistente() throws Exception {
        TicketEntity t = entrada(C);
        assertEquals(403, escanear(t.getQrCode(), C, jwt("PERSONAL_ACCESO", OPERADOR)).getResponse().getStatus());
        estado(t, false);
        verifyNoInteractions(eventos);
    }

    @Test
    void otraIdentidadNoModificaTicketExistente() throws Exception {
        TicketEntity t = entrada(A);
        assertEquals(403, escanear(t.getQrCode(), A, jwt("PERSONAL_ACCESO", "otro-operador")).getResponse().getStatus());
        estado(t, false);
        verifyNoInteractions(eventos);
    }

    @Test
    void qrAjenoEInexistenteNoSeDistinguen() throws Exception {
        TicketEntity t = entrada(C);
        String token = jwt("PERSONAL_ACCESO", OPERADOR);
        var ajeno = escanear(t.getQrCode(), A, token).getResponse();
        var inexistente = escanear("S0309-INEXISTENTE-" + UUID.randomUUID(), A, token).getResponse();
        assertEquals(404, ajeno.getStatus());
        assertEquals(404, inexistente.getStatus());
        assertEquals(inexistente.getContentAsString(), ajeno.getContentAsString());
        assertEquals("Ticket no encontrado", ajeno.getContentAsString());
        estado(t, false);
        verifyNoInteractions(eventos);
    }

    @Test
    void adminConservaAccesoGlobal() throws Exception {
        TicketEntity t = entrada(C);
        assertEquals(200, escanear(t.getQrCode(), C, jwt("ADMINISTRADOR", "admin-s0309")).getResponse().getStatus());
        estado(t, true);
    }

    @Test
    void entradaYaUsadaNoSeReutiliza() throws Exception {
        TicketEntity t = entrada(A, "CONFIRMADA", "SIN_SOLICITUD", true);
        assertEquals(409, escanear(t.getQrCode(), A, jwt("PERSONAL_ACCESO", OPERADOR)).getResponse().getStatus());
        estado(t, true);
        verifyNoInteractions(eventos);
    }

    @ParameterizedTest
    @ValueSource(strings = {"DEVUELTA", "PENDIENTE"})
    void devolucionNoHabilitaIngreso(String devolucion) throws Exception {
        TicketEntity t = entrada(A, "CONFIRMADA", devolucion, false);
        assertEquals(409, escanear(t.getQrCode(), A, jwt("PERSONAL_ACCESO", OPERADOR)).getResponse().getStatus());
        estado(t, false);
        verifyNoInteractions(eventos);
    }

    @ParameterizedTest
    @ValueSource(strings = {"PERSONAL_ACCESO", "ADMINISTRADOR"})
    void ticketSinCompraNoHabilitaIngreso(String rol) throws Exception {
        TicketEntity t = entrada(A);
        t.setIdCompra(null);
        t = tickets.saveAndFlush(t);
        String sub = "ADMINISTRADOR".equals(rol) ? "admin-s0309" : OPERADOR;
        var respuesta = escanear(t.getQrCode(), A, jwt(rol, sub)).getResponse();
        assertEquals(409, respuesta.getStatus());
        assertEquals("La entrada no tiene una compra asociada", respuesta.getContentAsString());
        estado(t, false);
        verifyNoInteractions(eventos);
    }

    @Test
    void compraPendienteNoHabilitaIngreso() throws Exception {
        TicketEntity t = entrada(A, "PENDIENTE_CONFIRMACION", "SIN_SOLICITUD", false);
        assertEquals(409, escanear(t.getQrCode(), A, jwt("PERSONAL_ACCESO", OPERADOR)).getResponse().getStatus());
        estado(t, false);
        verifyNoInteractions(eventos);
    }

    @Test
    void eventoCanceladoNoHabilitaIngreso() throws Exception {
        TicketEntity t = entrada(A);
        when(eventos.getForObject(any(URI.class), eq(Map.class)))
                .thenReturn(Map.of("id", A, "estado", "CANCELADO"));
        assertEquals(409, escanear(t.getQrCode(), A, jwt("PERSONAL_ACCESO", OPERADOR)).getResponse().getStatus());
        estado(t, false);
    }

    @Test
    void dosEscaneosConcurrentesSoloPermitenUnIngreso() throws Exception {
        TicketEntity t = entrada(A);
        String token = jwt("PERSONAL_ACCESO", OPERADOR);
        CountDownLatch primeroEnEvento = new CountDownLatch(1);
        CountDownLatch liberar = new CountDownLatch(1);
        CountDownLatch segundoIniciado = new CountDownLatch(1);
        when(eventos.getForObject(any(URI.class), eq(Map.class))).thenAnswer(invocation -> {
            primeroEnEvento.countDown();
            if (!liberar.await(25, TimeUnit.SECONDS)) throw new IllegalStateException("Timeout del fixture");
            return Map.of("id", A, "estado", "PUBLICADO");
        });
        var pool = Executors.newFixedThreadPool(2);
        try {
            var primero = pool.submit(() -> escanear(t.getQrCode(), A, token).getResponse().getStatus());
            assertTrue(primeroEnEvento.await(10, TimeUnit.SECONDS));
            var segundo = pool.submit(() -> {
                segundoIniciado.countDown();
                return escanear(t.getQrCode(), A, token).getResponse().getStatus();
            });
            assertTrue(segundoIniciado.await(10, TimeUnit.SECONDS));
            // Observe real PostgreSQL contention before letting the first transaction commit.
            boolean esperando = false;
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            while (!esperando && System.nanoTime() < deadline) {
                esperando = Boolean.TRUE.equals(jdbc.queryForObject("""
                        SELECT EXISTS (SELECT 1 FROM pg_stat_activity
                          WHERE datname = current_database() AND pid <> pg_backend_pid()
                          AND wait_event_type = 'Lock' AND query ILIKE '%ticket%')
                        """, Boolean.class));
                if (!esperando) Thread.sleep(50);
            }
            assertTrue(esperando, "El segundo escaneo debe esperar el bloqueo de PostgreSQL");
            liberar.countDown();
            assertEquals(List.of(200, 409), List.of(primero.get(15, TimeUnit.SECONDS), segundo.get(15, TimeUnit.SECONDS)));
            estado(t, true);
            verify(eventos, times(1)).getForObject(any(URI.class), eq(Map.class));
        } finally {
            liberar.countDown();
            pool.shutdownNow();
            pool.awaitTermination(15, TimeUnit.SECONDS);
        }
    }
}
