package com.ticketya.security;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/** Shared, closed allowlist of directed service operations. No global key fallback. */
public enum InternalLink {
    EVENTO_CLIENTE(
            "POST /clientes/interno/notificaciones/publicacion"),
    EVENTO_LUGAR(
            "GET /lugares/interno/eventos/[A-Za-z0-9_-]+/configuracion",
            "POST /lugares/interno/eventos/precios-minimos"),
    EVENTO_TICKET(
            "POST /ticket/interno/eventos/[A-Za-z0-9_-]+/bloquear-ventas",
            "POST /ticket/interno/eventos/[A-Za-z0-9_-]+/procesar-cancelacion",
            "POST /ticket/interno/eventos/[A-Za-z0-9_-]+/notificar-cambio"),
    TICKET_EVENTO(
            "GET /evento/interno/eventos/[A-Za-z0-9_-]+"),
    TICKET_CLIENTE(
            "POST /clientes/interno/notificaciones/compra",
            "POST /clientes/interno/notificaciones/cambio",
            "POST /clientes/interno/notificaciones/cancelacion"),
    TICKET_LUGAR(
            "GET /lugares/interno/sectores/[0-9]+/precio",
            "GET /lugares/interno/reportes/eventos/[A-Za-z0-9_-]+/sectores",
            "POST /lugares/interno/reservas/validar",
            "POST /lugares/interno/sectores/generales/reservas/validar",
            "POST /lugares/asiento/confirmar",
            "POST /lugares/interno/sectores/generales/confirmar",
            "POST /lugares/interno/asientos/[0-9]+/liberar-venta",
            "POST /lugares/interno/sectores/generales/[0-9]+/liberar-venta",
            "DELETE /lugares/reservas/[0-9]+",
            "DELETE /lugares/sectores/generales/reservas/[0-9]+");

    public static final String HEADER = "X-TicketYa-Internal";
    private final List<Pattern> operations;

    InternalLink(String... operations) {
        this.operations = Arrays.stream(operations).map(Pattern::compile).toList();
    }

    /** Match the raw, absolute path only (no decoding, query, wildcard suffix or prefix). */
    public boolean permits(String method, String path) {
        if (method == null || path == null) return false;
        return operations.stream().anyMatch(rule -> rule.matcher(method + " " + path).matches());
    }

    /** Exactly one credential header, bound to this link and operation. */
    public boolean authenticates(String configured, List<String> received, String method, String path) {
        if (!permits(method, path) || configured == null || configured.isBlank()
                || received == null || received.size() != 1 || received.get(0) == null) return false;
        return MessageDigest.isEqual(configured.getBytes(StandardCharsets.UTF_8),
                received.get(0).getBytes(StandardCharsets.UTF_8));
    }

    /** Empty configuration disables the link. Duplicate configured keys fail startup. */
    public static void requireDistinct(String... keys) {
        Set<String> seen = new HashSet<>();
        for (String key : keys) {
            if (key != null && !key.isBlank() && !seen.add(key)) {
                throw new IllegalArgumentException("Duplicate internal credential configuration");
            }
        }
    }
}
