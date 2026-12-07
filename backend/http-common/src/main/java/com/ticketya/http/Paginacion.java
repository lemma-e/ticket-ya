package com.ticketya.http;

/** Contrato comun de paginacion HTTP opcional, sin dependencia de persistencia. */
public record Paginacion(int pagina, int tamano) {
    public Paginacion {
        if (pagina < 0 || tamano < 1 || tamano > 100
                || (long) pagina * tamano > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("pagina debe ser no negativa y tamano entre 1 y 100, sin exceder el desplazamiento maximo");
        }
    }

    public static Paginacion opcional(Integer pagina, Integer tamano) {
        if (pagina == null && tamano == null) return null;
        if (pagina == null || tamano == null) {
            throw new IllegalArgumentException("pagina y tamano deben indicarse juntos");
        }
        return new Paginacion(pagina, tamano);
    }

    public int desplazamiento() {
        return pagina * tamano;
    }
}
