import com.microservicioticket.Repository.TicketRepository;
import com.microservicioticket.entity.TicketEntity;
import com.microservicioticket.service.TicketService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestTemplate;

import java.net.URI;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.microservicioticket.Repository.CompraRepository;
import com.microservicioticket.entity.CompraEntity;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.params.provider.NullSource;

@ExtendWith(MockitoExtension.class)
public class    EscaneoQrServiceTest {
    private static final String QR = "TICKETYA-QR-PRUEBA";
    private static final String EVENTO = "evento-1";
    private static final URI URL = URI.create("http://localhost:8082/evento/interno/eventos/" + EVENTO);

    @Mock
    private TicketRepository ticketRepository;
    @Mock
    private RestTemplate restTemplate;
    @InjectMocks
    private TicketService ticketService;
    @Mock
    private CompraRepository compraRepository;

    private TicketEntity ticket() {
        TicketEntity t = new TicketEntity();
        t.setId(24L);
        t.setQrCode(QR);
        t.setIdEvento(EVENTO);
        t.setEstadoDevolucion("SIN_SOLICITUD");
        t.setUsado(false);
        return t;
    }

    @Test
    void qrValidoMarcaUsado() {
        TicketEntity t = ticketConCompra();
        when(ticketRepository.findByQrCodeYEventoParaRevision(QR, EVENTO)).thenReturn(Optional.of(t));
        when(compraRepository.findById(10L)).thenReturn(Optional.of(compra("CONFIRMADA")));
        when(restTemplate.getForObject(URL, Map.class))
                .thenReturn(Map.of("id", EVENTO, "estado", "PUBLICADO"));
        when(ticketRepository.saveAndFlush(t)).thenReturn(t);

        TicketEntity resultado = ticketService.marcarEntradaUtilizada(QR, EVENTO);

        assertTrue(resultado.isUsado());
        verify(ticketRepository).saveAndFlush(t);
        assertEquals(10L, t.getIdCompra());
        verify(compraRepository).findById(10L);
    }

    @Test
    void qrDeEventoAgotadoPuedeIngresar() {
        TicketEntity t = ticketConCompra();
        when(ticketRepository.findByQrCodeYEventoParaRevision(QR, EVENTO)).thenReturn(Optional.of(t));
        when(compraRepository.findById(10L)).thenReturn(Optional.of(compra("CONFIRMADA")));
        when(restTemplate.getForObject(URL, Map.class))
                .thenReturn(Map.of("id", EVENTO, "estado", "AGOTADO"));
        when(ticketRepository.saveAndFlush(t)).thenReturn(t);

        assertTrue(ticketService.marcarEntradaUtilizada(QR, EVENTO).isUsado());
    }

    @Test
    void noPermiteReutilizarElQr() {
        TicketEntity t = ticket();
        t.setUsado(true);
        when(ticketRepository.findByQrCodeYEventoParaRevision(QR, EVENTO)).thenReturn(Optional.of(t));

        IllegalStateException error = assertThrows(IllegalStateException.class,
                () -> ticketService.marcarEntradaUtilizada(QR, EVENTO));
        assertEquals("La entrada ya fue utilizada", error.getMessage());
        verify(ticketRepository, never()).saveAndFlush(any());
        verifyNoInteractions(restTemplate);
    }

    @Test
    void noPermiteQrDeOtroEvento() {
        when(ticketRepository.findByQrCodeYEventoParaRevision(QR, "evento-2")).thenReturn(Optional.empty());

        NoSuchElementException error = assertThrows(NoSuchElementException.class,
                () -> ticketService.marcarEntradaUtilizada(QR, "evento-2"));
        assertEquals("Ticket no encontrado", error.getMessage());
        verifyNoInteractions(restTemplate);
        verify(ticketRepository, never()).saveAndFlush(any());
    }

    @Test
    void noPermiteEntradaDevuelta() {
        TicketEntity t = ticket();
        t.setEstadoDevolucion("DEVUELTA");
        when(ticketRepository.findByQrCodeYEventoParaRevision(QR, EVENTO)).thenReturn(Optional.of(t));

        assertThrows(IllegalStateException.class,
                () -> ticketService.marcarEntradaUtilizada(QR, EVENTO));
        verifyNoInteractions(restTemplate);
        verify(ticketRepository, never()).saveAndFlush(any());
    }

    @Test
    void noPermiteDevolucionPendiente() {
        TicketEntity t = ticket();
        t.setEstadoDevolucion("PENDIENTE");
        when(ticketRepository.findByQrCodeYEventoParaRevision(QR, EVENTO)).thenReturn(Optional.of(t));

        assertThrows(IllegalStateException.class,
                () -> ticketService.marcarEntradaUtilizada(QR, EVENTO));
        verifyNoInteractions(restTemplate);
    }

    @Test
    void noPermiteEventoCancelado() {
        TicketEntity t = ticketConCompra();
        when(ticketRepository.findByQrCodeYEventoParaRevision(QR, EVENTO)).thenReturn(Optional.of(t));
        when(compraRepository.findById(10L)).thenReturn(Optional.of(compra("CONFIRMADA")));
        when(restTemplate.getForObject(URL, Map.class))
                .thenReturn(Map.of("id", EVENTO, "estado", "CANCELADO"));

        assertThrows(IllegalStateException.class,
                () -> ticketService.marcarEntradaUtilizada(QR, EVENTO));
        verify(ticketRepository, never()).saveAndFlush(any());
    }

    @Test
    void noPermiteQrInexistente() {
        when(ticketRepository.findByQrCodeYEventoParaRevision(QR, EVENTO)).thenReturn(Optional.empty());
        assertThrows(NoSuchElementException.class,
                () -> ticketService.marcarEntradaUtilizada(QR, EVENTO));
        verifyNoInteractions(restTemplate);
    }

    @Test
    void validaParametrosVacios() {
        assertThrows(IllegalArgumentException.class,
                () -> ticketService.marcarEntradaUtilizada("  ", EVENTO));
        assertThrows(IllegalArgumentException.class,
                () -> ticketService.marcarEntradaUtilizada(QR, ""));
        verifyNoInteractions(ticketRepository, restTemplate);
    }

    @Test
    void siEventoNoRespondeNoMarcaUsado() {
        when(ticketRepository.findByQrCodeYEventoParaRevision(QR, EVENTO)).thenReturn(Optional.of(ticketConCompra()));
        when(compraRepository.findById(10L)).thenReturn(Optional.of(compra("CONFIRMADA")));
        when(restTemplate.getForObject(URL, Map.class))
                .thenThrow(new ResourceAccessException("Servicio caido"));
        assertThrows(ResourceAccessException.class,
                () -> ticketService.marcarEntradaUtilizada(QR, EVENTO));
        verify(ticketRepository, never()).saveAndFlush(any());
    }

    private TicketEntity ticketConCompra() {
        TicketEntity t = ticket();
        t.setIdCompra(10L);
        return t;
    }

    private CompraEntity compra(String estado) {
        CompraEntity compra = new CompraEntity();
        compra.setId(10L);
        compra.setEstado(estado);
        return compra;
    }

    private void verificarRechazo(TicketEntity t, String mensaje) {
        IllegalStateException error = assertThrows(
                IllegalStateException.class,
                () -> ticketService.marcarEntradaUtilizada(QR, EVENTO)
        );

        assertEquals(mensaje, error.getMessage());
        assertFalse(t.isUsado());

        verify(ticketRepository).findByQrCodeYEventoParaRevision(QR, EVENTO);
        verifyNoMoreInteractions(ticketRepository);
    }

    @Test
    void noPermiteQrDeCompraPendiente() {
        TicketEntity t = ticketConCompra();

        when(ticketRepository.findByQrCodeYEventoParaRevision(QR, EVENTO))
                .thenReturn(Optional.of(t));

        when(compraRepository.findById(10L))
                .thenReturn(Optional.of(compra("PENDIENTE_CONFIRMACION")));

        verificarRechazo(t, "La compra asociada al ticket no esta confirmada");

        verify(compraRepository).findById(10L);
        verifyNoMoreInteractions(compraRepository);
        verifyNoInteractions(restTemplate);
    }

    @ParameterizedTest
    @CsvSource({
            "PUBLICADO, SIN_SOLICITUD",
            "AGOTADO, SIN_SOLICITUD",
            "PUBLICADO, RECHAZADA"
    })
    void permiteQrDeCompraConfirmada(String estadoEvento,
                                     String estadoDevolucion) {
        TicketEntity t = ticketConCompra();
        t.setEstadoDevolucion(estadoDevolucion);

        when(ticketRepository.findByQrCodeYEventoParaRevision(QR, EVENTO))
                .thenReturn(Optional.of(t));

        when(compraRepository.findById(10L))
                .thenReturn(Optional.of(compra("CONFIRMADA")));

        when(restTemplate.getForObject(URL, Map.class))
                .thenReturn(Map.of(
                        "id", EVENTO,
                        "estado", estadoEvento
                ));

        when(ticketRepository.saveAndFlush(t)).thenReturn(t);

        TicketEntity resultado =
                ticketService.marcarEntradaUtilizada(QR, EVENTO);

        assertSame(t, resultado);
        assertTrue(resultado.isUsado());

        verify(compraRepository).findById(10L);
        verify(ticketRepository).saveAndFlush(t);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {
            "REINTEGRADA",
            "CANCELADA",
            "DEVUELTA",
            "DESCONOCIDO",
            ""
    })
    void noPermiteQrDeCompraNoConfirmada(String estado) {
        TicketEntity t = ticketConCompra();

        when(ticketRepository.findByQrCodeYEventoParaRevision(QR, EVENTO))
                .thenReturn(Optional.of(t));

        when(compraRepository.findById(10L))
                .thenReturn(Optional.of(compra(estado)));

        verificarRechazo(t, "La compra asociada al ticket no esta confirmada");

        verify(compraRepository).findById(10L);
        verifyNoMoreInteractions(compraRepository);
        verifyNoInteractions(restTemplate);
    }

    @Test
    void noPermiteQrDeCompraInexistente() {
        TicketEntity t = ticketConCompra();

        when(ticketRepository.findByQrCodeYEventoParaRevision(QR, EVENTO))
                .thenReturn(Optional.of(t));

        when(compraRepository.findById(10L))
                .thenReturn(Optional.empty());

        verificarRechazo(t, "La compra asociada al ticket no existe");

        verify(compraRepository).findById(10L);
        verifyNoMoreInteractions(compraRepository);
        verifyNoInteractions(restTemplate);
    }

    @Test
    void compraConfirmadaNoPermiteIngresoAEventoCancelado() {
        TicketEntity t = ticketConCompra();

        when(ticketRepository.findByQrCodeYEventoParaRevision(QR, EVENTO))
                .thenReturn(Optional.of(t));

        when(compraRepository.findById(10L))
                .thenReturn(Optional.of(compra("CONFIRMADA")));

        when(restTemplate.getForObject(URL, Map.class))
                .thenReturn(Map.of(
                        "id", EVENTO,
                        "estado", "CANCELADO"
                ));

        verificarRechazo(t, "El evento no admite ingresos en su estado actual");

        verify(compraRepository).findById(10L);
        verifyNoMoreInteractions(compraRepository);
        verify(restTemplate).getForObject(URL, Map.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "PENDIENTE",
            "APROBADA_PENDIENTE_REINTEGRO",
            "CANCELACION_PENDIENTE_REINTEGRO",
            "REINTEGRADA_PENDIENTE_LIBERACION",
            "DEVUELTA"
    })
    void noPermiteDevolucionDeTicketConCompra(String estado) {
        TicketEntity t = ticketConCompra();
        t.setEstadoDevolucion(estado);

        when(ticketRepository.findByQrCodeYEventoParaRevision(QR, EVENTO))
                .thenReturn(Optional.of(t));

        verificarRechazo(
                t,
                "La entrada no esta habilitada por su estado de devolucion"
        );

        verifyNoInteractions(compraRepository, restTemplate);
    }
}
