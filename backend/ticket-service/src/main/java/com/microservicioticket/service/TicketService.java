package com.microservicioticket.service;

import com.microservicioticket.entity.TicketEntity;
import com.microservicioticket.dto.TicketEventoDTO;
import com.ticketya.http.Paginacion;
import org.springframework.data.domain.PageRequest;
import java.util.Locale;
import com.microservicioticket.Repository.TicketRepository;
import jakarta.transaction.Transactional;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.util.Map;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.Set;

import com.microservicioticket.Repository.CompraRepository;
import com.microservicioticket.entity.CompraEntity;

@Service
public class TicketService {
    private static final String URL_LUGAR = System.getenv().getOrDefault("TICKETYA_LUGAR_URL", "http://localhost:8083");

    private static final String URL_EVENTO = System.getenv().getOrDefault("TICKETYA_EVENTO_URL", "http://localhost:8082");

    @Autowired
    private TicketRepository ticketRepository;
    @Autowired
    private RestTemplate restTemplate;
    @Autowired
    private PagoMockService pagoMockService;
    @Autowired
    private CompraRepository compraRepository;

    public TicketEntity obtenerTicket(Long id) {
        return ticketRepository.findById(id).orElse(null);
    }

    /** El vinculo con Evento se toma del ticket persistido, nunca del solicitante. */
    public Optional<TicketEventoDTO> obtenerEventoDeTicket(Long id, Authentication autenticacion) {
        if (autenticacion == null || !autenticacion.isAuthenticated()
                || autenticacion.getName() == null || autenticacion.getName().isBlank()) {
            throw new AccessDeniedException("Identidad no autorizada");
        }
        boolean administrador = autenticacion.getAuthorities().stream()
                .anyMatch(a -> "ROLE_ADMINISTRADOR".equals(a.getAuthority()));
        boolean cliente = autenticacion.getAuthorities().stream()
                .anyMatch(a -> "ROLE_CLIENTE".equals(a.getAuthority()));
        if (!administrador && !cliente) {
            throw new AccessDeniedException("Rol no autorizado");
        }

        TicketEntity ticket = ticketRepository.findById(id).orElse(null);
        if (ticket == null || (!administrador && !autenticacion.getName().equals(ticket.getIdCliente()))) {
            return Optional.empty();
        }

        // La titularidad de la entrada, incluso historica o devuelta, habilita solo esta lectura.
        // No modifica las reglas de confirmacion de compra, QR ni reintegros.
        String idEvento = ticket.getIdEvento();
        if (idEvento == null || idEvento.isBlank() || ".".equals(idEvento) || "..".equals(idEvento)) {
            return Optional.empty();
        }
        Map<?, ?> evento = restTemplate.getForObject(
                EventoInternoUri.detalle(URL_EVENTO, idEvento), Map.class);
        if (evento == null || !idEvento.equals(evento.get("id"))
                || !(evento.get("estado") instanceof String estado)
                || !Set.of("BORRADOR", "PUBLICADO", "AGOTADO", "SUSPENDIDO", "CANCELADO", "FINALIZADO")
                        .contains(estado)) {
            throw new RestClientException("Respuesta de Evento no valida");
        }
        // Un borrador nunca se expone a un comprador por una relacion inconsistente.
        if (!administrador && "BORRADOR".equals(estado)) {
            return Optional.empty();
        }
        if (!(evento.get("nombre") instanceof String nombre) || nombre.isBlank()
                || !(evento.get("fechaHora") instanceof String fechaHora)) {
            throw new RestClientException("Respuesta de Evento no valida");
        }
        try {
            LocalDateTime.parse(fechaHora);
        } catch (DateTimeParseException ex) {
            throw new RestClientException("Respuesta de Evento no valida", ex);
        }
        return Optional.of(new TicketEventoDTO(idEvento, nombre, fechaHora, estado));
    }

    public List<TicketEntity> obtenerTicketsCliente(String idCliente) {
        return ticketRepository.findByIdClienteOrderByIdDesc(idCliente);
    }

    public List<TicketEntity> obtenerTicketsCliente(String idCliente, Paginacion paginacion) {
        if (paginacion == null) return obtenerTicketsCliente(idCliente);
        return ticketRepository.findByIdClienteOrderByIdDesc(idCliente,
                PageRequest.of(paginacion.pagina(), paginacion.tamano()));
    }

    public List<TicketEntity> listarDevoluciones(String estado, Paginacion paginacion) {
        if (paginacion == null) return listarDevoluciones(estado);
        PageRequest pagina = PageRequest.of(paginacion.pagina(), paginacion.tamano());
        if (estado == null || estado.isBlank()) {
            return ticketRepository.findByEstadoDevolucionNotOrderByIdDesc("SIN_SOLICITUD", pagina);
        }
        return ticketRepository.findByEstadoDevolucionOrderByIdDesc(estado.trim().toUpperCase(Locale.ROOT), pagina);
    }

    public List<TicketEntity> listarDevoluciones(String estado) {
        if (estado == null || estado.isBlank()) {
            return ticketRepository.findByEstadoDevolucionNotOrderByIdDesc("SIN_SOLICITUD");
        }
        return ticketRepository.findByEstadoDevolucionOrderByIdDesc(estado.trim().toUpperCase(Locale.ROOT));
    }

    /**
     * Solicitar la devolucion de una entrada
     * Verificar el cliente y el limite de 72 horas
     *
     * @param idTicket ID del ticket
     * @param idCliente ID del cliente
     * @return ticket con solicitud pendiente
     */
    @Transactional
    public TicketEntity solicitarDevolucion(Long idTicket, String idCliente) {
        // 1) Buscar el ticket
        TicketEntity ticket = ticketRepository.findById(idTicket).orElseThrow(() -> new RuntimeException("Ticket no encontrado"));
        // 2) Verificar el cliente
        if (idCliente == null || !idCliente.equals(ticket.getIdCliente())) {
            throw new RuntimeException("El ticket no pertenece al cliente");
        }
        // 3) Verificar que no exista otra solicitud
        if (ticket.getEstadoDevolucion() != null && !"SIN_SOLICITUD".equals(ticket.getEstadoDevolucion())) {
            throw new RuntimeException("El ticket ya tiene una solicitud de devolucion");
        }
        // 4) Consultar la fecha del evento
        Map<String, Object> evento = restTemplate.getForObject(
                EventoInternoUri.detalle(URL_EVENTO, ticket.getIdEvento()), Map.class);
        if (evento == null || evento.get("fechaHora") == null) {
            throw new RuntimeException("No se pudo consultar la fecha del evento");
        }
        LocalDateTime fechaEvento = LocalDateTime.parse(evento.get("fechaHora").toString());
        // 5) Verificar el limite de 72 horas
        Duration tiempoRestante = Duration.between(LocalDateTime.now(), fechaEvento);
        if (tiempoRestante.compareTo(Duration.ofHours(72)) < 0) {
            throw new RuntimeException("No se puede solicitar la devolucion: faltan menos de 72 horas");
        }
        // 6) Registrar la solicitud
        ticket.setEstadoDevolucion("PENDIENTE");
        // 7) Guardar los cambios
        return ticketRepository.save(ticket);
    }

    /**
     * Revisar una solicitud de devolucion
     * Aprobar o rechazar segun la decision del administrador
     *
     * @param idTicket ID del ticket
     * @param idAdministrador administrador que revisa
     * @param decision APROBAR o RECHAZAR
     * @return ticket actualizado
     */
    @Transactional
    public TicketEntity revisarDevolucion(Long idTicket, String idAdministrador, String decision) {
        // 1) Verificar el administrador
        if (idAdministrador == null || idAdministrador.isBlank()) {
            throw new RuntimeException("Administrador no valido");
        }
        // 2) Verificar la decision
        if (decision == null || (!"APROBAR".equalsIgnoreCase(decision) && !"RECHAZAR".equalsIgnoreCase(decision))) {
            throw new RuntimeException("Decision no valida");
        }
        // 3) Buscar el ticket y bloquearlo
        TicketEntity ticket = ticketRepository.findByIdParaRevision(idTicket).orElseThrow(() -> new RuntimeException("Ticket no encontrado"));
        // 4) Verificar que exista una solicitud pendiente
        if (!"PENDIENTE".equals(ticket.getEstadoDevolucion())) {
            throw new RuntimeException("El ticket no tiene una solicitud pendiente");
        }
        // 5) Registrar la decision
        if ("APROBAR".equalsIgnoreCase(decision)) {
            ticket.setEstadoDevolucion("APROBADA_PENDIENTE_REINTEGRO");
        } else {
            ticket.setEstadoDevolucion("RECHAZADA");
        }
        // 6) Registrar quien reviso y cuando
        ticket.setIdAdministradorRevision(idAdministrador);
        ticket.setFechaRevision(Instant.now());
        // 7) Guardar los cambios
        return ticketRepository.save(ticket);
    }

    /**
     * Registrar la devolucion obligatoria por evento cancelado
     * No hay limite de 72 horas ni aprobacion individual
     */
    @Transactional
    public TicketEntity marcarDevolucionPorCancelacion(Long idTicket, String idAdministrador) {
        if (idAdministrador == null || idAdministrador.isBlank()) {
            throw new IllegalArgumentException("Administrador no valido");
        }
        TicketEntity ticket = ticketRepository.findByIdParaRevision(idTicket)
                .orElseThrow(() -> new IllegalArgumentException("Ticket no encontrado"));
        String estado = ticket.getEstadoDevolucion();
        if ("DEVUELTA".equals(estado) || "REINTEGRADA_PENDIENTE_LIBERACION".equals(estado)
                || "CANCELACION_PENDIENTE_REINTEGRO".equals(estado)) {
            return ticket;
        }
        // La cancelacion del evento prevalece sobre una solicitud individual pendiente o rechazada
        ticket.setEstadoDevolucion("CANCELACION_PENDIENTE_REINTEGRO");
        ticket.setIdAdministradorRevision(idAdministrador);
        ticket.setFechaRevision(Instant.now());
        return ticketRepository.save(ticket);
    }

    /**
     * Procesar el reintegro de una solicitud aprobada
     * Simular la respuesta de la pasarela de pagos
     *
     * @param idTicket ID del ticket
     * @return ticket actualizado
     */
    @Transactional
    public TicketEntity procesarReintegro(Long idTicket) {
        // 1) Buscar el ticket y bloquearlo
        TicketEntity ticket = ticketRepository.findByIdParaRevision(idTicket).orElseThrow(() -> new RuntimeException("Ticket no encontrado"));
        // 2) Verificar si el reintegro ya fue procesado
        if ("REINTEGRADA_PENDIENTE_LIBERACION".equals(ticket.getEstadoDevolucion())) {
            return ticket;
        }
        // 3) Verificar que la devolucion haya sido aprobada
        if (!"APROBADA_PENDIENTE_REINTEGRO".equals(ticket.getEstadoDevolucion()) &&
                !"CANCELACION_PENDIENTE_REINTEGRO".equals(ticket.getEstadoDevolucion())) {
            throw new RuntimeException("La devolucion no esta aprobada");
        }
        // 4) Solicitar el reintegro a la pasarela simulada
        boolean aprobado = pagoMockService.solicitarReintegro(ticket.getId(), ticket.getPrecio());
        // 5) Verificar la respuesta del reintegro
        if (!aprobado) {
            throw new RuntimeException("El reintegro fue rechazado por la pasarela");
        }
        // 6) Registrar el reintegro aprobado
        ticket.setEstadoDevolucion("REINTEGRADA_PENDIENTE_LIBERACION");
        // 7) Guardar el nuevo estado
        return ticketRepository.save(ticket);
    }

    /**
     * Finalizar la devolucion de un ticket
     * Liberar el asiento luego del reintegro
     *
     * @param idTicket ID del ticket
     * @return ticket actualizado
     */
    @Transactional
    public TicketEntity finalizarDevolucion(Long idTicket) {
        // 1) Buscar el ticket y bloquearlo
        TicketEntity ticket = ticketRepository.findByIdParaRevision(idTicket).orElseThrow(() -> new RuntimeException("Ticket no encontrado"));
        // 2) Verificar si la devolucion ya finalizo
        if ("DEVUELTA".equals(ticket.getEstadoDevolucion())) {
            return ticket;
        }
        // 3) Verificar que el reintegro este procesado
        if (!"REINTEGRADA_PENDIENTE_LIBERACION".equals(ticket.getEstadoDevolucion())) {
            throw new RuntimeException("El ticket no tiene un reintegro procesado");
        }
        // 4) Liberar el asiento numerado o un cupo de Campo General
        String urlLugar;
        if (ticket.getIdAsiento() != null) {
            urlLugar = URL_LUGAR + "/lugares/interno/asientos/"
                    + ticket.getIdAsiento() + "/liberar-venta?idTicket=" + ticket.getId();
        } else if (ticket.getIdReservaGeneral() != null && ticket.getIdSector() != null) {
            urlLugar = URL_LUGAR + "/lugares/interno/sectores/generales/"
                    + ticket.getIdSector() + "/liberar-venta?idTicket=" + ticket.getId();
        } else {
            throw new RuntimeException("El ticket no tiene un asiento ni una reserva general");
        }
        // 5) Solicitar la liberacion en Lugar
        restTemplate.postForEntity(urlLugar, null, String.class);
        // 7) Registrar la devolucion finalizada
        ticket.setEstadoDevolucion("DEVUELTA");
        // 8) Guardar el ticket en PostgreSQL
        return ticketRepository.save(ticket);
    }

    /**
     * validar un QR en la puerta y registrar el ingreso
     * bloquear la fila hasta guardar para que no pueda usarse dos veces
     */
    @Transactional
    public TicketEntity marcarEntradaUtilizada(String qrCode, String idEvento) {
        if (qrCode == null || qrCode.isBlank() || idEvento == null || idEvento.isBlank()) {
            throw new IllegalArgumentException("Debe indicar el QR y el evento");
        }

        // consultar solo dentro del evento autorizado y conservar el bloqueo de fila
        TicketEntity ticket = ticketRepository.findByQrCodeYEventoParaRevision(qrCode, idEvento)
                .filter(t -> idEvento.equals(t.getIdEvento()))
                .orElseThrow(() -> new NoSuchElementException("Ticket no encontrado"));
        if (ticket.isUsado()) {
            throw new IllegalStateException("La entrada ya fue utilizada");
        }

        // no permitir entradas que estan en proceso de devolucion o ya fueron devueltas
        String devolucion = ticket.getEstadoDevolucion();
        if (devolucion != null && !"SIN_SOLICITUD".equals(devolucion)
                && !"RECHAZADA".equals(devolucion)) {
            throw new IllegalStateException("La entrada no esta habilitada por su estado de devolucion");
        }

        // exigir una compra confirmada para habilitar el ingreso
        if (ticket.getIdCompra() == null) {
            throw new IllegalStateException("La entrada no tiene una compra asociada");
        }
        CompraEntity compra = compraRepository.findById(ticket.getIdCompra())
                .orElseThrow(() -> new IllegalStateException(
                        "La compra asociada al ticket no existe"));

        if (!"CONFIRMADA".equals(compra.getEstado())) {
            throw new IllegalStateException(
                    "La compra asociada al ticket no esta confirmada");
        }

        // consultar que el evento siga habilitado
        Map<?, ?> evento = restTemplate.getForObject(
                EventoInternoUri.detalle(URL_EVENTO, idEvento), Map.class);
        if (evento == null || !idEvento.equals(evento.get("id"))) {
            throw new IllegalStateException("No se pudo validar el evento");
        }
        String estado = String.valueOf(evento.get("estado"));
        if (!"PUBLICADO".equals(estado) && !"AGOTADO".equals(estado)) {
            throw new IllegalStateException("El evento no admite ingresos en su estado actual");
        }

        ticket.setUsado(true);
        return ticketRepository.saveAndFlush(ticket);
    }
}
