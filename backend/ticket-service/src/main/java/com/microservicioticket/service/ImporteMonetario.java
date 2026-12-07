package com.microservicioticket.service;

import java.math.BigDecimal;
import java.math.RoundingMode;

/** Importes exactos de la moneda, compatibles con NUMERIC(19,2). */
final class ImporteMonetario {
    private static final BigDecimal LIMITE = new BigDecimal("100000000000000000");

    private ImporteMonetario() { }

    static BigDecimal positivo(BigDecimal importe) {
        if (importe == null || importe.signum() <= 0) {
            throw new IllegalArgumentException("Importe no positivo");
        }
        return noNegativo(importe);
    }

    static BigDecimal noNegativo(BigDecimal importe) {
        if (importe == null || importe.signum() < 0 ||
                importe.compareTo(LIMITE) >= 0 ||
                importe.stripTrailingZeros().scale() > 2) {
            throw new IllegalArgumentException("Importe fuera de precision monetaria");
        }
        return importe.setScale(2, RoundingMode.UNNECESSARY);
    }
}
