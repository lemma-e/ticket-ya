package com.microservicioticket.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;

@Service
public class PagoMockService {

    @Value("${ticketya.pagos.mock.reintegro-aprobado:true}")
    private boolean reintegroAprobado;
    @Value("${ticketya.pagos.mock.pago-aprobado:true}")
    private boolean pagoAprobado;

    /**
     * Simular el reintegro de una entrada
     * Devolver si la pasarela aprobo o rechazo
     *
     * @param idTicket ID del ticket
     * @param monto monto a reintegrar
     * @return true si se aprobo el reintegro
     */
    public boolean solicitarReintegro(Long idTicket, BigDecimal monto) {
        // 1) Verificar los datos del reintegro
        if (idTicket == null) {
            throw new RuntimeException("Datos del reintegro no validos");
        }
        try {
            ImporteMonetario.noNegativo(monto);
        } catch (IllegalArgumentException ex) {
            throw new RuntimeException("Datos del reintegro no validos", ex);
        }
        // 2) Simular la respuesta de la pasarela de pagos
        return reintegroAprobado;
    }
    /**
     * Simular el pago de una entrada
     * Verificar los datos y devolver si fue aprobado
     */
    public boolean procesarPago(String idCliente, BigDecimal monto) {
        // 1) Verificar los datos del pago
        if (idCliente == null || idCliente.isBlank()) {
            throw new RuntimeException("Datos del pago no validos");
        }
        try {
            ImporteMonetario.positivo(monto);
        } catch (IllegalArgumentException ex) {
            throw new RuntimeException("Datos del pago no validos", ex);
        }
        // 2) Simular la respuesta de la pasarela
        return pagoAprobado;
    }
}