package com.microserviciolugar.exception;

/** The reservation cannot be admitted safely; never expose database details. */
public class ReservaCuotaNoDisponibleException extends RuntimeException {

    public ReservaCuotaNoDisponibleException(Throwable causa) {
        super("No se pudo verificar el limite de reservas", causa);
    }
}
