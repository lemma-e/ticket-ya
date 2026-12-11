package com.microservicioticket.service;

import com.microservicioticket.Repository.CompraRepository;
import com.microservicioticket.Repository.TicketRepository;
import org.springframework.stereotype.Service;
import org.springframework.beans.factory.annotation.Value;

import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;

@Service("permisosTicket")
public class PermisosTicketService {
    private final CompraRepository compras;
    private final TicketRepository tickets;

    @Value("${ticketya.acceso.id:${TICKETYA_ACCESO_ID:}}")
    private String operador = "";
    private Set<String> eventosAsignados = Set.of();

    @Value("${ticketya.acceso.event-ids:${TICKETYA_ACCESO_EVENT_IDS:}}")
    void configurarEventos(String ids) {
        eventosAsignados = Arrays.stream(ids.split(",", -1))
                .map(String::strip)
                .filter(id -> !id.isEmpty())
                .collect(Collectors.toUnmodifiableSet());
    }

    /** Solo la identidad configurada puede operar sobre eventos asignados. */
    public boolean accesoAsignado(String identidad, String idEvento) {
        return operador != null && !operador.isBlank() && operador.equals(identidad)
                && idEvento != null && !idEvento.isBlank()
                && eventosAsignados.contains(idEvento);
    }

    public PermisosTicketService(CompraRepository compras, TicketRepository tickets) {
        this.compras = compras;
        this.tickets = tickets;
    }

    public boolean esDuenioCompra(Long idCompra, String idCliente) {
        return idCliente != null && compras.findById(idCompra)
                .map(c -> idCliente.equals(c.getIdCliente())).orElse(false);
    }

    public boolean esDuenioTicket(Long idTicket, String idCliente) {
        return idCliente != null && tickets.findById(idTicket)
                .map(t -> idCliente.equals(t.getIdCliente())).orElse(false);
    }
}
