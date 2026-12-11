import com.microservicioticket.Repository.CompraRepository;
import com.microservicioticket.Repository.TicketRepository;
import com.microservicioticket.controller.TicketController;
import com.microservicioticket.entity.CompraEntity;
import com.microservicioticket.entity.TicketEntity;
import com.microservicioticket.service.TicketService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.client.RestTemplate;

import java.net.URI;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

// Real service and controller, mocked persistence and remote HTTP. No database.
// Authorization and transactional locking are covered separately by S03-09.
@ExtendWith(MockitoExtension.class)
class LegacyTicketValidationRedTest {
    private static final String QR = "QR-SINTETICO-S0308";
    private static final String EVENTO = "evento-s0308";
    private static final long COMPRA = 10L;

    @Mock TicketRepository tickets;
    @Mock CompraRepository compras;
    @Mock RestTemplate evento;
    @InjectMocks TicketService service;
    private TicketController controller;

    @BeforeEach
    void prepararController() {
        controller = new TicketController();
        ReflectionTestUtils.setField(controller, "ticketService", service);
    }

    private TicketEntity entrada(Long idCompra) {
        TicketEntity ticket = new TicketEntity();
        ticket.setId(24L);
        ticket.setQrCode(QR);
        ticket.setIdEvento(EVENTO);
        ticket.setIdCliente("cliente-sintetico-s0308");
        ticket.setIdCompra(idCompra);
        ticket.setEstadoDevolucion("SIN_SOLICITUD");
        ticket.setUsado(false);
        when(tickets.findByQrCodeYEventoParaRevision(QR, EVENTO))
                .thenReturn(Optional.of(ticket));
        return ticket;
    }

    private CompraEntity compra(String estado) {
        CompraEntity compra = new CompraEntity();
        compra.setId(COMPRA);
        compra.setEstado(estado);
        return compra;
    }

    @ParameterizedTest
    @ValueSource(strings = {"PUBLICADO", "AGOTADO"})
    void sinCompraDebeRechazar(String estado) {
        TicketEntity ticket = entrada(null);
        // The current defect reaches these mocks; GREEN must not use them.
        lenient().when(evento.getForObject(any(URI.class), eq(Map.class)))
                .thenReturn(Map.of("id", EVENTO, "estado", estado));
        lenient().when(tickets.saveAndFlush(ticket)).thenReturn(ticket);

        ResponseEntity<?> respuesta = controller.escanearQrcode(QR, EVENTO);

        assertEquals(HttpStatus.CONFLICT, respuesta.getStatusCode(),
                "S03-08: ticket sin compra debe rechazarse; usado=" + ticket.isUsado());
        assertFalse(ticket.isUsado());
        verify(tickets).findByQrCodeYEventoParaRevision(QR, EVENTO);
        verifyNoMoreInteractions(tickets);
        verifyNoInteractions(compras, evento);
    }

    @ParameterizedTest
    @ValueSource(strings = {"PUBLICADO", "AGOTADO"})
    void compraConfirmadaPermiteIngreso(String estado) {
        TicketEntity ticket = entrada(COMPRA);
        when(compras.findById(COMPRA)).thenReturn(Optional.of(compra("CONFIRMADA")));
        when(evento.getForObject(any(URI.class), eq(Map.class)))
                .thenReturn(Map.of("id", EVENTO, "estado", estado));
        when(tickets.saveAndFlush(ticket)).thenReturn(ticket);

        ResponseEntity<?> respuesta = controller.escanearQrcode(QR, EVENTO);

        assertEquals(HttpStatus.OK, respuesta.getStatusCode());
        assertSame(ticket, respuesta.getBody());
        assertTrue(ticket.isUsado());
        verify(tickets).findByQrCodeYEventoParaRevision(QR, EVENTO);
        verify(compras).findById(COMPRA);
        verify(evento).getForObject(any(URI.class), eq(Map.class));
        verify(tickets).saveAndFlush(ticket);
        verifyNoMoreInteractions(tickets, compras, evento);
    }

    @Test
    void compraInexistenteRechazada() {
        TicketEntity ticket = entrada(COMPRA);
        when(compras.findById(COMPRA)).thenReturn(Optional.empty());
        comprobarRechazoCompra(ticket);
    }

    @Test
    void compraPendienteRechazada() {
        TicketEntity ticket = entrada(COMPRA);
        when(compras.findById(COMPRA)).thenReturn(Optional.of(compra("PENDIENTE_CONFIRMACION")));
        comprobarRechazoCompra(ticket);
    }

    private void comprobarRechazoCompra(TicketEntity ticket) {
        assertEquals(HttpStatus.CONFLICT, controller.escanearQrcode(QR, EVENTO).getStatusCode());
        assertFalse(ticket.isUsado());
        verify(tickets).findByQrCodeYEventoParaRevision(QR, EVENTO);
        verify(compras).findById(COMPRA);
        verifyNoMoreInteractions(tickets, compras);
        verifyNoInteractions(evento);
    }
}
