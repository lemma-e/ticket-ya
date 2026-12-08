package com.microservicioticket.service;

import org.springframework.web.util.UriComponentsBuilder;

import java.net.URI;

/** Un unico contrato de ruta para consultar Evento desde Ticket. */
final class EventoInternoUri {
    private EventoInternoUri() {
    }

    static URI detalle(String baseUrl, String idEvento) {
        if (idEvento == null || idEvento.isBlank()
                || ".".equals(idEvento) || "..".equals(idEvento)) {
            throw new IllegalArgumentException("Evento no valido");
        }
        return UriComponentsBuilder.fromUriString(baseUrl)
                .pathSegment("evento", "interno", "eventos", "{idEvento}")
                .encode()
                .buildAndExpand(idEvento)
                .toUri();
    }
}
