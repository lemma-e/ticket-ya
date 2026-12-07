package com.microserviciolugar.exception;

public class ReservaAsientoException extends RuntimeException {

    public enum Motivo {
        SOLICITUD_INVALIDA,
        NO_ENCONTRADO,
        CONFLICTO
    }

    private final Motivo motivo;

    public ReservaAsientoException(Motivo motivo, String mensaje) {
        super(mensaje);
        this.motivo = motivo;
    }

    public Motivo getMotivo() {
        return motivo;
    }
}