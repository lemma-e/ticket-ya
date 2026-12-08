import java.net.URI;
import java.math.BigDecimal;
import com.microservicioticket.Repository.TicketRepository;
import com.microservicioticket.entity.TicketEntity;
import com.microservicioticket.service.PagoMockService;
import com.microservicioticket.service.TicketService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestTemplate;

import java.time.LocalDateTime;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
public class TicketServiceTest {

    private static final URI URL_EVENTO =
            URI.create("http://localhost:8082/evento/interno/eventos/evento-prueba");
    private static final String URL_LIBERAR =
            "http://localhost:8083/lugares/interno/asientos/1/liberar-venta?idTicket=10";

    @Mock
    private TicketRepository ticketRepository;

    @Mock
    private RestTemplate restTemplate;

    @Mock
    private PagoMockService pagoMockService;

    @InjectMocks
    private TicketService ticketService;

    // Crear un ticket valido para reutilizar en las pruebas
    private TicketEntity ticketDePrueba() {
        TicketEntity ticket = new TicketEntity();
        ticket.setId(10L);
        ticket.setIdAsiento(1L);
        ticket.setIdSector(2L);
        ticket.setIdCliente("cliente1");
        ticket.setIdEvento("evento-prueba");
        ticket.setPrecio(new BigDecimal("15000.00"));
        ticket.setEstadoDevolucion("SIN_SOLICITUD");
        return ticket;
    }

    // Simular un evento en el futuro
    private void simularEvento(LocalDateTime fecha) {
        when(restTemplate.getForObject(eq(URL_EVENTO), eq(Map.class)))
                .thenReturn(Map.of("fechaHora", fecha.toString()));
    }

    @Test
    public void testObtenerTicket_Encontrado() {
        TicketEntity ticket = ticketDePrueba();
        when(ticketRepository.findById(10L)).thenReturn(Optional.of(ticket));
        assertSame(ticket, ticketService.obtenerTicket(10L));
    }

    @Test
    public void testObtenerTicket_NoEncontrado() {
        when(ticketRepository.findById(10L)).thenReturn(Optional.empty());
        assertNull(ticketService.obtenerTicket(10L));
    }

    @Test
    public void testDevolucion_TicketNoEncontrado() {
        when(ticketRepository.findById(10L)).thenReturn(Optional.empty());
        assertThrows(RuntimeException.class,
                () -> ticketService.solicitarDevolucion(10L, "cliente1"));
        verifyNoInteractions(restTemplate);
    }

    @Test
    public void testDevolucion_ClienteIncorrecto() {
        when(ticketRepository.findById(10L)).thenReturn(Optional.of(ticketDePrueba()));
        RuntimeException error = assertThrows(RuntimeException.class,
                () -> ticketService.solicitarDevolucion(10L, "otroCliente"));
        assertEquals("El ticket no pertenece al cliente", error.getMessage());
        verifyNoInteractions(restTemplate);
    }

    @Test
    public void testDevolucion_SolicitudDuplicada() {
        TicketEntity ticket = ticketDePrueba();
        ticket.setEstadoDevolucion("PENDIENTE");
        when(ticketRepository.findById(10L)).thenReturn(Optional.of(ticket));
        assertThrows(RuntimeException.class,
                () -> ticketService.solicitarDevolucion(10L, "cliente1"));
        verify(ticketRepository, never()).save(any(TicketEntity.class));
    }

    @Test
    public void testDevolucion_EventoSinFecha() {
        when(ticketRepository.findById(10L)).thenReturn(Optional.of(ticketDePrueba()));
        when(restTemplate.getForObject(eq(URL_EVENTO), eq(Map.class)))
                .thenReturn(Map.of());
        assertThrows(RuntimeException.class,
                () -> ticketService.solicitarDevolucion(10L, "cliente1"));
        verify(ticketRepository, never()).save(any(TicketEntity.class));
    }

    @Test
    public void testDevolucion_RechazadaPorTiempo() {
        when(ticketRepository.findById(10L)).thenReturn(Optional.of(ticketDePrueba()));
        simularEvento(LocalDateTime.now().plusHours(24));
        RuntimeException error = assertThrows(RuntimeException.class,
                () -> ticketService.solicitarDevolucion(10L, "cliente1"));
        assertEquals("No se puede solicitar la devolucion: faltan menos de 72 horas",
                error.getMessage());
        verify(ticketRepository, never()).save(any(TicketEntity.class));
    }

    @Test
    public void testDevolucion_Valida() {
        TicketEntity ticket = ticketDePrueba();
        when(ticketRepository.findById(10L)).thenReturn(Optional.of(ticket));
        simularEvento(LocalDateTime.now().plusDays(10));
        when(ticketRepository.save(ticket)).thenReturn(ticket);

        TicketEntity resultado = ticketService.solicitarDevolucion(10L, "cliente1");
        assertEquals("PENDIENTE", resultado.getEstadoDevolucion());
        verify(ticketRepository).save(ticket);
    }

    @Test
    public void testRevision_AdministradorInvalido() {
        assertThrows(RuntimeException.class,
                () -> ticketService.revisarDevolucion(10L, " ", "APROBAR"));
        verifyNoInteractions(ticketRepository);
    }

    @Test
    public void testRevision_DecisionInvalida() {
        assertThrows(RuntimeException.class,
                () -> ticketService.revisarDevolucion(10L, "admin1", "OTRA"));
        verifyNoInteractions(ticketRepository);
    }

    @Test
    public void testRevision_SinSolicitudPendiente() {
        when(ticketRepository.findByIdParaRevision(10L))
                .thenReturn(Optional.of(ticketDePrueba()));
        assertThrows(RuntimeException.class,
                () -> ticketService.revisarDevolucion(10L, "admin1", "APROBAR"));
        verify(ticketRepository, never()).save(any(TicketEntity.class));
    }

    @Test
    public void testRevision_Aprobar() {
        TicketEntity ticket = ticketDePrueba();
        ticket.setEstadoDevolucion("PENDIENTE");
        when(ticketRepository.findByIdParaRevision(10L)).thenReturn(Optional.of(ticket));
        when(ticketRepository.save(ticket)).thenReturn(ticket);

        TicketEntity resultado = ticketService.revisarDevolucion(10L, "admin1", "APROBAR");
        assertEquals("APROBADA_PENDIENTE_REINTEGRO", resultado.getEstadoDevolucion());
        assertEquals("admin1", resultado.getIdAdministradorRevision());
        assertNotNull(resultado.getFechaRevision());
    }

    @Test
    public void testRevision_Rechazar() {
        TicketEntity ticket = ticketDePrueba();
        ticket.setEstadoDevolucion("PENDIENTE");
        when(ticketRepository.findByIdParaRevision(10L)).thenReturn(Optional.of(ticket));
        when(ticketRepository.save(ticket)).thenReturn(ticket);

        TicketEntity resultado = ticketService.revisarDevolucion(10L, "admin1", "RECHAZAR");
        assertEquals("RECHAZADA", resultado.getEstadoDevolucion());
        assertEquals("admin1", resultado.getIdAdministradorRevision());
    }

    @Test
    public void testReintegro_SinAprobacion() {
        when(ticketRepository.findByIdParaRevision(10L))
                .thenReturn(Optional.of(ticketDePrueba()));
        assertThrows(RuntimeException.class, () -> ticketService.procesarReintegro(10L));
        verifyNoInteractions(pagoMockService);
    }

    @Test
    public void testReintegro_YaProcesado() {
        TicketEntity ticket = ticketDePrueba();
        ticket.setEstadoDevolucion("REINTEGRADA_PENDIENTE_LIBERACION");
        when(ticketRepository.findByIdParaRevision(10L)).thenReturn(Optional.of(ticket));
        assertSame(ticket, ticketService.procesarReintegro(10L));
        verifyNoInteractions(pagoMockService);
        verify(ticketRepository, never()).save(any(TicketEntity.class));
    }

    @Test
    public void testReintegro_RechazadoPorPasarela() {
        TicketEntity ticket = ticketDePrueba();
        ticket.setEstadoDevolucion("APROBADA_PENDIENTE_REINTEGRO");
        when(ticketRepository.findByIdParaRevision(10L)).thenReturn(Optional.of(ticket));
        when(pagoMockService.solicitarReintegro(10L, new BigDecimal("15000.00"))).thenReturn(false);

        assertThrows(RuntimeException.class, () -> ticketService.procesarReintegro(10L));
        assertEquals("APROBADA_PENDIENTE_REINTEGRO", ticket.getEstadoDevolucion());
        verify(ticketRepository, never()).save(any(TicketEntity.class));
    }

    @Test
    public void testReintegro_Aprobado() {
        TicketEntity ticket = ticketDePrueba();
        ticket.setEstadoDevolucion("APROBADA_PENDIENTE_REINTEGRO");
        when(ticketRepository.findByIdParaRevision(10L)).thenReturn(Optional.of(ticket));
        when(pagoMockService.solicitarReintegro(10L, new BigDecimal("15000.00"))).thenReturn(true);
        when(ticketRepository.save(ticket)).thenReturn(ticket);

        TicketEntity resultado = ticketService.procesarReintegro(10L);
        assertEquals("REINTEGRADA_PENDIENTE_LIBERACION", resultado.getEstadoDevolucion());
        verify(ticketRepository).save(ticket);
    }

    @Test
    public void testFinalizacion_YaDevuelta() {
        TicketEntity ticket = ticketDePrueba();
        ticket.setEstadoDevolucion("DEVUELTA");
        when(ticketRepository.findByIdParaRevision(10L)).thenReturn(Optional.of(ticket));
        assertSame(ticket, ticketService.finalizarDevolucion(10L));
        verifyNoInteractions(restTemplate);
        verify(ticketRepository, never()).save(any(TicketEntity.class));
    }

    @Test
    public void testFinalizacion_SinReintegro() {
        when(ticketRepository.findByIdParaRevision(10L))
                .thenReturn(Optional.of(ticketDePrueba()));
        assertThrows(RuntimeException.class, () -> ticketService.finalizarDevolucion(10L));
        verifyNoInteractions(restTemplate);
    }

    @Test
    public void testFinalizacion_SinAsiento() {
        TicketEntity ticket = ticketDePrueba();
        ticket.setEstadoDevolucion("REINTEGRADA_PENDIENTE_LIBERACION");
        ticket.setIdAsiento(null);
        when(ticketRepository.findByIdParaRevision(10L)).thenReturn(Optional.of(ticket));
        assertThrows(RuntimeException.class, () -> ticketService.finalizarDevolucion(10L));
        verifyNoInteractions(restTemplate);
    }

    @Test
    public void testFinalizacion_LiberacionFallida() {
        TicketEntity ticket = ticketDePrueba();
        ticket.setEstadoDevolucion("REINTEGRADA_PENDIENTE_LIBERACION");
        when(ticketRepository.findByIdParaRevision(10L)).thenReturn(Optional.of(ticket));
        when(restTemplate.postForEntity(eq(URL_LIBERAR), isNull(), eq(String.class)))
                .thenThrow(new HttpClientErrorException(HttpStatus.CONFLICT, "Asiento no liberado"));

        assertThrows(HttpClientErrorException.class,
                () -> ticketService.finalizarDevolucion(10L));
        assertEquals("REINTEGRADA_PENDIENTE_LIBERACION", ticket.getEstadoDevolucion());
        verify(ticketRepository, never()).save(any(TicketEntity.class));
    }

    @Test
    public void testFinalizacion_Correcta() {
        TicketEntity ticket = ticketDePrueba();
        ticket.setEstadoDevolucion("REINTEGRADA_PENDIENTE_LIBERACION");
        when(ticketRepository.findByIdParaRevision(10L)).thenReturn(Optional.of(ticket));
        when(ticketRepository.save(ticket)).thenReturn(ticket);

        TicketEntity resultado = ticketService.finalizarDevolucion(10L);
        assertEquals("DEVUELTA", resultado.getEstadoDevolucion());
        verify(restTemplate).postForEntity(eq(URL_LIBERAR), isNull(), eq(String.class));
        verify(ticketRepository).save(ticket);
    }
}
