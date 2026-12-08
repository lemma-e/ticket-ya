import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.SimpleTransactionStatus;
import com.microservicioticket.Repository.CompraRepository;
import com.microservicioticket.Repository.TicketRepository;
import com.microservicioticket.dto.CompraGeneralRequest;
import com.microservicioticket.dto.CompraRequest;
import com.microservicioticket.dto.CompraResponse;
import com.microservicioticket.entity.CompraEntity;
import com.microservicioticket.entity.TicketEntity;
import com.microservicioticket.service.BloqueoVentaEventoService;
import com.microservicioticket.service.ColaService;
import com.microservicioticket.service.CompraService;
import com.microservicioticket.service.PagoMockService;
import jakarta.persistence.Column;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Query;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestTemplate;

import java.lang.reflect.Field;
import java.math.BigDecimal;
import java.util.List;
import java.util.ArrayList;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import static org.hamcrest.Matchers.endsWith;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import org.springframework.test.web.client.ExpectedCount;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

@ExtendWith(MockitoExtension.class)
class CompraMonetariaTest {
    private static final String CLIENTE = "cliente-1";
    private static final String EVENTO = "evento-1";
    private static final Long SECTOR = 5L;
    private static final Long RESERVA = 10L;
    private static final int CANTIDAD = 3;
    private static final List<Long> ASIENTOS = List.of(101L, 102L, 103L);

    @Mock private PlatformTransactionManager transactionManager;
    @Mock private EntityManager entityManager;
    @Mock private Query query;
    @Mock private CompraRepository compraRepository;
    @Mock private TicketRepository ticketRepository;
    @Mock private PagoMockService pagoMockService;
    @Mock private BloqueoVentaEventoService bloqueoVentaEventoService;
    @Mock private ColaService colaService;
    @InjectMocks private CompraService service;

    private MockRestServiceServer http;
    private final AtomicReference<BigDecimal> cobrado = new AtomicReference<>();
    private final AtomicReference<CompraEntity> compraGuardada = new AtomicReference<>();
    private final AtomicReference<BigDecimal> totalGuardado = new AtomicReference<>();

    @BeforeEach
    void preparar() {
        lenient().when(transactionManager.getTransaction(any(TransactionDefinition.class)))
                .thenAnswer(inv -> new SimpleTransactionStatus());
        RestTemplate restTemplate = new RestTemplate();
        http = MockRestServiceServer.bindTo(restTemplate).build();
        ReflectionTestUtils.setField(service, "restTemplate", restTemplate);
        ReflectionTestUtils.setField(service, "maxEntradas", 4);
    }

    private void prepararPrecio(String precioJson) {
        when(entityManager.createNativeQuery(anyString())).thenReturn(query);
        when(query.setParameter(eq("clave"), any())).thenReturn(query);
        when(query.getSingleResult()).thenReturn(1);
        when(compraRepository.findByClaveIdempotencia(anyString())).thenReturn(Optional.empty());

        http.expect(requestTo(endsWith("/evento/interno/eventos/" + EVENTO)))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("{\"estado\":\"PUBLICADO\",\"demanda\":\"NORMAL\"}",
                        MediaType.APPLICATION_JSON));
        http.expect(requestTo(endsWith("/lugares/interno/sectores/" + SECTOR + "/precio?idEvento=" + EVENTO)))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("{\"precio\":" + precioJson + "}", MediaType.APPLICATION_JSON));
    }

    private void prepararCompraAceptada(boolean general, String precio) {
        prepararPrecio(precio);

        if (general) {
            http.expect(requestTo(endsWith("/lugares/interno/sectores/generales/reservas/validar")))
                    .andExpect(method(HttpMethod.POST))
                    .andExpect(jsonPath("$.idReserva").value(RESERVA.intValue()))
                    .andExpect(jsonPath("$.cantidad").value(CANTIDAD))
                    .andRespond(withSuccess("ok", MediaType.TEXT_PLAIN));
            http.expect(requestTo(endsWith("/lugares/interno/sectores/generales/confirmar")))
                    .andExpect(method(HttpMethod.POST))
                    .andExpect(jsonPath("$.idCompra").value(99))
                    .andExpect(jsonPath("$.idsTickets.length()").value(CANTIDAD))
                    .andRespond(withSuccess("ok", MediaType.TEXT_PLAIN));
        } else {
            http.expect(ExpectedCount.times(CANTIDAD), requestTo(endsWith("/lugares/interno/reservas/validar")))
                    .andExpect(method(HttpMethod.POST))
                    .andRespond(withSuccess("ok", MediaType.TEXT_PLAIN));
            http.expect(ExpectedCount.times(CANTIDAD), requestTo(endsWith("/lugares/asiento/confirmar")))
                    .andExpect(method(HttpMethod.POST))
                    .andRespond(withSuccess("ok", MediaType.TEXT_PLAIN));
        }

        when(pagoMockService.procesarPago(eq(CLIENTE), any())).thenAnswer(inv -> {
            cobrado.set(decimal(inv.getArgument(1)));
            return true;
        });
        when(compraRepository.saveAndFlush(any(CompraEntity.class))).thenAnswer(inv -> {
            CompraEntity compra = inv.getArgument(0);
            compra.setId(99L);
            totalGuardado.set(decimal(compra.getTotal()));
            compraGuardada.set(compra);
            return compra;
        });
        AtomicLong ids = new AtomicLong(200);
        List<TicketEntity> persistidos = new ArrayList<>();
        when(ticketRepository.saveAndFlush(any(TicketEntity.class))).thenAnswer(inv -> {
            TicketEntity ticket = inv.getArgument(0);
            ticket.setId(ids.incrementAndGet());
            persistidos.add(ticket);
            return ticket;
        });
        when(compraRepository.findById(99L)).thenAnswer(inv -> Optional.of(compraGuardada.get()));
        when(ticketRepository.findByIdCompra(99L)).thenAnswer(inv -> new ArrayList<>(persistidos));
    }

    private CompraResponse comprar(boolean general) {
        if (general) {
            CompraGeneralRequest r = new CompraGeneralRequest();
            r.setIdCliente(CLIENTE);
            r.setIdEvento(EVENTO);
            r.setIdSector(SECTOR);
            r.setIdReserva(RESERVA);
            r.setCantidad(CANTIDAD);
            r.setMedioPago("TARJETA");
            return service.comprarGeneral(r);
        }
        CompraRequest r = new CompraRequest();
        r.setIdCliente(CLIENTE);
        r.setIdEvento(EVENTO);
        r.setIdSector(SECTOR);
        r.setIdsAsientos(ASIENTOS);
        r.setMedioPago("TARJETA");
        return service.comprar(r);
    }

    private static BigDecimal decimal(Number valor) {
        return new BigDecimal(valor.toString());
    }

    private void verificarImportes(boolean general, String precio) {
        prepararCompraAceptada(general, precio);
        CompraResponse respuesta = comprar(general);
        http.verify();

        BigDecimal unitario = new BigDecimal(precio);
        BigDecimal total = unitario.multiply(BigDecimal.valueOf(CANTIDAD));

        assertEquals("CONFIRMADA", respuesta.getEstado());
        assertEquals(99L, respuesta.getIdCompra());
        assertEquals(CANTIDAD, respuesta.getTickets().size());

        assertAll(
                () -> assertEquals(0, total.compareTo(cobrado.get()), "Monto cobrado"),
                () -> assertEquals(0, total.compareTo(totalGuardado.get()), "Total persistido"),
                () -> assertEquals(0, total.compareTo(decimal(respuesta.getTotal())), "Total JSON"),
                () -> assertEquals(0, total.compareTo(respuesta.getTickets().stream()
                        .map(t -> decimal(t.getPrecio())).reduce(BigDecimal.ZERO, BigDecimal::add)),
                        "El total debe coincidir con la suma reintegrable de los tickets")
        );

        for (TicketEntity ticket : respuesta.getTickets()) {
            assertEquals(0, unitario.compareTo(decimal(ticket.getPrecio())));
            assertEquals(99L, ticket.getIdCompra());
            assertEquals(CLIENTE, ticket.getIdCliente());
            assertEquals(EVENTO, ticket.getIdEvento());
            assertEquals(SECTOR, ticket.getIdSector());
            assertEquals("SIN_SOLICITUD", ticket.getEstadoDevolucion());
            assertFalse(ticket.isUsado());
            assertNotNull(ticket.getQrCode());
            if (general) {
                assertEquals(RESERVA, ticket.getIdReservaGeneral());
                assertNull(ticket.getIdAsiento());
            } else {
                assertNull(ticket.getIdReservaGeneral());
                assertTrue(ASIENTOS.contains(ticket.getIdAsiento()));
            }
        }
        assertEquals(CANTIDAD, respuesta.getTickets().stream().map(TicketEntity::getQrCode).distinct().count());
        verify(pagoMockService, times(1)).procesarPago(eq(CLIENTE), any());
        verify(ticketRepository, times(CANTIDAD)).saveAndFlush(any());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void compraNormalConCentavosConservaImportesYDatos(boolean general) {
        verificarImportes(general, "0.10");
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void precioDecimalGrandeNoPierdePrecisionEnHttpNiEnLaCompra(boolean general) {
        // Valor artificial de frontera para detectar perdida de precision,
        // no representa el precio comercial de una entrada real.
        verificarImportes(general, "99999999999999.99");
    }

    private void verificarRechazoAntesDeReservasYPago(boolean general, String precio) {
        prepararPrecio(precio);
        // Deliberadamente no se esperan POST: el importe invalido debe
        // rechazarse antes incluso de validar o modificar las reservas.
        assertThrows(IllegalStateException.class, () -> comprar(general));
        http.verify();
        verifyNoInteractions(pagoMockService);
        verify(compraRepository, never()).saveAndFlush(any());
        verify(ticketRepository, never()).saveAndFlush(any());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void precioConFraccionDeCentavoSeRechazaAntesDeCobrar(boolean general) {
        verificarRechazoAntesDeReservasYPago(general, "1.005");
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void totalQueExcedeNumeric19_2SeRechazaAntesDeCobrar(boolean general) {
        verificarRechazoAntesDeReservasYPago(general, "99999999999999999.99");
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void precioCeroSeRechazaAntesDeCobrar(boolean general) {
        verificarRechazoAntesDeReservasYPago(general, "0.00");
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void precioNoNumericoNoSeAcepta(boolean general) {
        verificarRechazoAntesDeReservasYPago(general, "\"12.30\"");
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void reintentarLaMismaCompraConservaImportesYQrSinCobrarOtraVez(boolean general) {
        prepararCompraAceptada(general, "19.99");
        CompraResponse primera = comprar(general);
        CompraEntity guardada = compraGuardada.get();
        when(compraRepository.findByClaveIdempotencia(guardada.getClaveIdempotencia()))
                .thenReturn(Optional.of(guardada));
        when(ticketRepository.findByIdCompra(guardada.getId())).thenReturn(primera.getTickets());

        CompraResponse repetida = comprar(general);

        http.verify();
        assertEquals(primera.getIdCompra(), repetida.getIdCompra());
        assertEquals("CONFIRMADA", repetida.getEstado());
        assertEquals(primera.getTotal(), repetida.getTotal());
        assertEquals(primera.getTickets(), repetida.getTickets());
        verify(pagoMockService, times(1)).procesarPago(eq(CLIENTE), any());
        verify(ticketRepository, times(CANTIDAD)).saveAndFlush(any());
        verify(compraRepository, times(2)).saveAndFlush(any());
    }

    @Test
    void importesDeCompraYTicketUsanDecimalEnPersistenciaYRespuesta() throws Exception {
        assertAll(
                () -> verificarColumnaDecimal(CompraEntity.class.getDeclaredField("total")),
                () -> verificarColumnaDecimal(TicketEntity.class.getDeclaredField("precio")),
                () -> assertEquals(BigDecimal.class, CompraResponse.class.getDeclaredField("total").getType())
        );
    }

    private void verificarColumnaDecimal(Field campo) {
        assertEquals(BigDecimal.class, campo.getType());
        Column columna = campo.getAnnotation(Column.class);
        assertNotNull(columna, "Declarar precision y escala de persistencia");
        assertEquals(19, columna.precision());
        assertEquals(2, columna.scale());
    }
}
