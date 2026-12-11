package com.microservicioticket.controller;

import com.microservicioticket.entity.TicketEntity;
import com.microservicioticket.dto.TicketEventoDTO;
import com.ticketya.http.Paginacion;
import com.microservicioticket.service.TicketService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.*;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.HttpStatusCodeException;
import java.util.List;
import java.util.NoSuchElementException;

@RestController
@RequestMapping("/ticket")
public class TicketController {

    @Autowired
    private TicketService ticketService;

    @GetMapping("/clientes/{idCliente}")
    @PreAuthorize("hasRole('ADMINISTRADOR') or (hasRole('CLIENTE') and #idCliente == authentication.name)")
    public ResponseEntity<?> obtenerPorCliente(@PathVariable String idCliente,
            @RequestParam(required = false) Integer pagina,
            @RequestParam(required = false) Integer tamano) {
        try {
            Paginacion paginacion = Paginacion.opcional(pagina, tamano);
            return ResponseEntity.ok(paginacion == null
                    ? ticketService.obtenerTicketsCliente(idCliente)
                    : ticketService.obtenerTicketsCliente(idCliente, paginacion));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(e.getMessage());
        }
    }

    @GetMapping("/devoluciones")
    @PreAuthorize("hasRole('ADMINISTRADOR')")
    public ResponseEntity<?> listarDevoluciones(@RequestParam(required = false) String estado,
            @RequestParam(required = false) Integer pagina,
            @RequestParam(required = false) Integer tamano) {
        try {
            Paginacion paginacion = Paginacion.opcional(pagina, tamano);
            return ResponseEntity.ok(paginacion == null
                    ? ticketService.listarDevoluciones(estado)
                    : ticketService.listarDevoluciones(estado, paginacion));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(e.getMessage());
        }
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasRole('ADMINISTRADOR') or (hasRole('CLIENTE') and @permisosTicket.esDuenioTicket(#id, authentication.name))")
    public ResponseEntity<TicketEntity> obtener(@PathVariable Long id) {
        TicketEntity ticket = ticketService.obtenerTicket(id);
        return ticket != null ? ResponseEntity.ok(ticket) : ResponseEntity.notFound().build();
    }

    /** Resumen restringido al titular de la entrada o un administrador. */
    @GetMapping("/{id}/evento")
    @PreAuthorize("hasAnyRole('CLIENTE', 'ADMINISTRADOR')")
    public ResponseEntity<TicketEventoDTO> obtenerEventoDeTicket(
            @PathVariable Long id, Authentication autenticacion) {
        try {
            return ResponseEntity.of(ticketService.obtenerEventoDeTicket(id, autenticacion));
        } catch (AccessDeniedException e) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        } catch (HttpClientErrorException.NotFound e) {
            return ResponseEntity.notFound().build();
        } catch (ResourceAccessException e) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).build();
        } catch (RestClientException e) {
            return ResponseEntity.status(HttpStatus.BAD_GATEWAY).build();
        }
    }

    /**
     * Solicitar la devolucion de un ticket
     *
     * @param id ID del ticket
     * @param idCliente ID del cliente
     * @return resultado de la solicitud
     */
    @PostMapping("/{id}/solicitar-devolucion")
    @PreAuthorize("hasRole('ADMINISTRADOR') or (hasRole('CLIENTE') and #idCliente == authentication.name and @permisosTicket.esDuenioTicket(#id, authentication.name))")
    public ResponseEntity<?> solicitarDevolucion(@PathVariable Long id, @RequestParam String idCliente) {
        try {
            // 1) Registrar la solicitud de devolucion
            TicketEntity ticket = ticketService.solicitarDevolucion(id, idCliente);
            // 2) Devolver el ticket con su nuevo estado
            return ResponseEntity.ok(ticket);
        } catch (RuntimeException e) {
            // 3) Informar si no se pudo realizar la solicitud
            return ResponseEntity.badRequest().body(e.getMessage());
        }
    }

    /**
     * Procesar el reintegro de una devolucion aprobada
     *
     * @param id ID del ticket
     * @return resultado del reintegro
     */
    @PatchMapping("/{id}/procesar-reintegro")
    @PreAuthorize("hasRole('ADMINISTRADOR')")
    public ResponseEntity<?> procesarReintegro(@PathVariable Long id) {
        try {
            // 1) Procesar el reintegro simulado
            TicketEntity ticket = ticketService.procesarReintegro(id);
            // 2) Devolver el ticket actualizado
            return ResponseEntity.ok(ticket);
        } catch (RuntimeException e) {
            // 3) Informar si no se pudo procesar
            return ResponseEntity.status(HttpStatus.CONFLICT).body(e.getMessage());
        }
    }

    /**
     * Finalizar una devolucion aprobada
     * Liberar el asiento y actualizar el ticket
     *
     * @param id ID del ticket
     * @return ticket actualizado
     */
    @PatchMapping("/{id}/finalizar-devolucion")
    @PreAuthorize("hasRole('ADMINISTRADOR')")
    public ResponseEntity<?> finalizarDevolucion(@PathVariable Long id) {
        try {
            // 1) Finalizar la devolucion
            TicketEntity ticket = ticketService.finalizarDevolucion(id);
            // 2) Devolver el ticket actualizado
            return ResponseEntity.ok(ticket);
        } catch (RuntimeException e) {
            // 3) Informar si no se pudo finalizar
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(e.getMessage());
        }
    }

    /**
     * Revisar una solicitud de devolucion
     * Permitir aprobar o rechazar
     *
     * @param id ID del ticket
     * @param parametros parametros de compatibilidad del cliente anterior
     * @param decision APROBAR o RECHAZAR
     * @param autenticacion identidad verificada por Spring Security
     * @return ticket actualizado
     */
    @PatchMapping("/{id}/revisar-devolucion")
    @PreAuthorize("hasRole('ADMINISTRADOR')")
    public ResponseEntity<?> revisarDevolucion(
            @PathVariable Long id,
            @RequestParam MultiValueMap<String, String> parametros,
            @RequestParam String decision,
            Authentication autenticacion) {
        if (autenticacion == null || !autenticacion.isAuthenticated()
                || autenticacion.getName() == null || autenticacion.getName().isBlank()) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        }

        String idAdministrador = autenticacion.getName();
        // Compatibilidad: el parametro antiguo nunca determina la identidad.
        // Leer todos los valores evita aceptar una identidad contradictoria duplicada.
        List<String> identidades = parametros.get("idAdministrador");
        if (identidades != null
                && (identidades.size() != 1 || !idAdministrador.equals(identidades.get(0)))) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        }

        try {
            // 1) Revisar la solicitud con la identidad autenticada
            TicketEntity ticket = ticketService.revisarDevolucion(id, idAdministrador, decision);
            // 2) Devolver el ticket actualizado
            return ResponseEntity.ok(ticket);

        } catch (RuntimeException e) {
            // 3) Informar si no se pudo revisar
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(e.getMessage());
        }
    }

    /**
     * escanear un QR en la puerta del evento
     * verificar el rol y el evento asignado antes de consultar el QR
     */
    @PostMapping("/escanearQrcode")
    @PreAuthorize("hasRole('ADMINISTRADOR') or " +
            "(hasRole('PERSONAL_ACCESO') and @permisosTicket.accesoAsignado(authentication.name, #idEvento))")
    public ResponseEntity<?> escanearQrcode(@RequestParam String qrCode,
                                             @RequestParam String idEvento) {
        try {
            return ResponseEntity.ok(ticketService.marcarEntradaUtilizada(qrCode, idEvento));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(e.getMessage());
        } catch (NoSuchElementException e) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(e.getMessage());
        } catch (ResourceAccessException e) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                    .body("No se pudo conectar con MicroServicioEvento");
        } catch (HttpStatusCodeException e) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body("No se pudo validar el estado del evento");
        } catch (IllegalStateException e) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(e.getMessage());
        }
    }

}
