package com.ticketya.security;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class InternalLinkTest {
    @ParameterizedTest
    @CsvSource({
            "EVENTO_CLIENTE,POST,/clientes/interno/notificaciones/publicacion",
            "EVENTO_LUGAR,GET,/lugares/interno/eventos/evento-1/configuracion",
            "EVENTO_LUGAR,POST,/lugares/interno/eventos/precios-minimos",
            "EVENTO_TICKET,POST,/ticket/interno/eventos/evento-1/bloquear-ventas",
            "EVENTO_TICKET,POST,/ticket/interno/eventos/evento-1/procesar-cancelacion",
            "EVENTO_TICKET,POST,/ticket/interno/eventos/evento-1/notificar-cambio",
            "TICKET_EVENTO,GET,/evento/interno/eventos/evento-1",
            "TICKET_CLIENTE,POST,/clientes/interno/notificaciones/compra",
            "TICKET_CLIENTE,POST,/clientes/interno/notificaciones/cambio",
            "TICKET_CLIENTE,POST,/clientes/interno/notificaciones/cancelacion",
            "TICKET_LUGAR,GET,/lugares/interno/sectores/11/precio",
            "TICKET_LUGAR,GET,/lugares/interno/reportes/eventos/evento-1/sectores",
            "TICKET_LUGAR,POST,/lugares/interno/reservas/validar",
            "TICKET_LUGAR,POST,/lugares/interno/sectores/generales/reservas/validar",
            "TICKET_LUGAR,POST,/lugares/asiento/confirmar",
            "TICKET_LUGAR,POST,/lugares/interno/sectores/generales/confirmar",
            "TICKET_LUGAR,POST,/lugares/interno/asientos/11/liberar-venta",
            "TICKET_LUGAR,POST,/lugares/interno/sectores/generales/11/liberar-venta",
            "TICKET_LUGAR,DELETE,/lugares/reservas/11",
            "TICKET_LUGAR,DELETE,/lugares/sectores/generales/reservas/11"
    })
    void operationBelongsToExactlyOneLink(InternalLink expected, String method, String path) {
        String key = "synthetic-" + expected.name();
        for (InternalLink candidate : InternalLink.values()) {
            assertEquals(candidate == expected, candidate.permits(method, path));
            assertEquals(candidate == expected, candidate.authenticates(key, List.of(key), method, path));
        }
        assertFalse(expected.authenticates(key, List.of("wrong"), method, path));
        assertFalse(expected.authenticates(key, List.of(), method, path));
        assertFalse(expected.authenticates(key, List.of(key, key), method, path));
        assertFalse(expected.authenticates("", List.of(key), method, path));
        assertFalse(expected.permits("PATCH", path));
        assertFalse(expected.permits(method, path + "/extra"));
        assertFalse(expected.permits(method, path + "/"));
    }

    @Test
    void ambiguousPathsAndDuplicateKeysAreRejected() {
        var link = InternalLink.TICKET_EVENTO;
        for (String id : List.of("..", ".", "x%2Fy", "x;y", "x%252Fy", "x/y", "x?y")) {
            assertFalse(link.permits("GET", "/evento/interno/eventos/" + id));
        }
        assertThrows(IllegalArgumentException.class, () -> InternalLink.requireDistinct("a", "a"));
        assertDoesNotThrow(() -> InternalLink.requireDistinct("a", "b", "", ""));
    }
}
