package com.microservicioticket.service;

import com.microservicioticket.Repository.CompraRepository;
import com.microservicioticket.Repository.TicketRepository;
import com.microservicioticket.dto.CompraRequest;
import com.microservicioticket.dto.CompraResponse;
import com.microservicioticket.dto.CompraGeneralRequest;
import com.microservicioticket.dto.PrecioSectorResponse;
import com.microservicioticket.entity.CompraEntity;
import com.microservicioticket.entity.TicketEntity;
import jakarta.persistence.EntityManager;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpMethod;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.client.RestClientException;
import org.springframework.web.util.UriComponentsBuilder;

import java.time.Instant;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Collections;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

@Service
public class CompraService {
    private static final Logger log = LoggerFactory.getLogger(CompraService.class);
    private static final String URL_LUGAR = System.getenv().getOrDefault("TICKETYA_LUGAR_URL", "http://localhost:8083");

    private static final String URL_EVENTO = System.getenv().getOrDefault("TICKETYA_EVENTO_URL", "http://localhost:8082");


    @Autowired
    private EntityManager entityManager;
    @Autowired
    private CompraRepository compraRepository;
    @Autowired
    private TicketRepository ticketRepository;
    @Autowired
    private RestTemplate restTemplate;
    @Autowired
    private PagoMockService pagoMockService;
    @Autowired
    private BloqueoVentaEventoService bloqueoVentaEventoService;
    @Autowired
    private ColaService colaService;
    @Autowired
    private PlatformTransactionManager transactionManager;

    @Value("${ticketya.compra.max-entradas:4}")
    private int maxEntradas;

    /** Comprar uno o varios asientos numerados. */
    @Transactional(propagation = Propagation.NEVER)
    public CompraResponse comprar(CompraRequest request) {
        validarDatos(request);
        return procesarCompra(new DatosCompra(
                request.getIdCliente(), request.getIdEvento(), request.getIdSector(),
                null, request.getIdsAsientos(), request.getIdsAsientos().size(),
                request.getMedioPago(), claveNumerada(request), huellaNumerada(request)));
    }

    /** Comprar entradas de un sector NO_NUMERADO. */
    @Transactional(propagation = Propagation.NEVER)
    public CompraResponse comprarGeneral(CompraGeneralRequest request) {
        validarDatosGeneral(request);
        return procesarCompra(new DatosCompra(
                request.getIdCliente(), request.getIdEvento(), request.getIdSector(),
                request.getIdReserva(), List.of(), request.getCantidad(),
                request.getMedioPago(), claveGeneral(request), huellaGeneral(request)));
    }

    private record DatosCompra(String idCliente, String idEvento, Long idSector,
                               Long idReserva, List<Long> asientos, int cantidad,
                               String medioPago, String clave, String huella) {
        boolean general() {
            return idReserva != null;
        }
    }

    private void bloquearCompra(String idCliente, String idEvento) {
        // Mismo orden que la cancelacion. Los locks duran hasta el commit.
        bloqueoVentaEventoService.bloquearOperacion(idEvento);
        bloquearComprasClienteEvento(idCliente, idEvento);
    }

    // Cada fase tiene un commit propio; nunca confirmar Lugar desde la transaccion
    // que crea sus identificadores. No se permite una transaccion exterior.
    private <T> T enTransaccion(Supplier<T> operacion) {
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        return tx.execute(status -> operacion.get());
    }

    private CompraResponse procesarCompra(DatosCompra datos) {
        CompraResponse preparada = enTransaccion(() -> {
            bloquearCompra(datos.idCliente(), datos.idEvento());
            return prepararCompra(datos);
        });
        CompraResponse resultado = "PENDIENTE_CONFIRMACION".equals(preparada.getEstado())
                ? confirmarConBloqueos(preparada.getIdCompra(), false, true)
                : preparada;
        avanzarFila(resultado, datos.idEvento(), datos.idCliente());
        return resultado;
    }

    private CompraResponse prepararCompra(DatosCompra datos) {
        CompraEntity anterior = compraRepository.findByClaveIdempotencia(datos.clave()).orElse(null);
        if (anterior != null) {
            verificarReintento(anterior, datos.huella());
            if (bloqueoVentaEventoService.estaBloqueado(datos.idEvento()) &&
                    "PENDIENTE_CONFIRMACION".equals(anterior.getEstado())) {
                throw new IllegalStateException("Evento cancelado, compra pendiente de revision");
            }
            return respuestaReintentable(anterior);
        }
        if (bloqueoVentaEventoService.estaBloqueado(datos.idEvento())) {
            throw new IllegalStateException("El evento no admite nuevas compras");
        }

        validarEventoYLimite(datos);
        BigDecimal precio = consultarPrecio(datos);
        BigDecimal total;
        try {
            total = ImporteMonetario.positivo(precio.multiply(BigDecimal.valueOf(datos.cantidad())));
        } catch (IllegalArgumentException ex) {
            throw new IllegalStateException("Total de la compra no valido", ex);
        }

        validarReservas(datos);
        if (!pagoMockService.procesarPago(datos.idCliente(), total)) {
            if (datos.general()) {
                cancelarReservaGeneral(datos.idReserva(), datos.idSector(), datos.idCliente());
            } else {
                cancelarReservas(datos.asientos(), datos.idCliente());
            }
            throw new IllegalStateException("El pago fue rechazado");
        }

        CompraEntity compra = guardarCompra(datos, total);
        List<TicketEntity> tickets = guardarTickets(datos, compra, precio);
        // El resultado pendiente se compromete antes de cualquier confirmacion remota.
        return respuesta(compra, tickets);
    }

    private void validarEventoYLimite(DatosCompra datos) {
        Map<String, Object> evento = restTemplate.getForObject(
                EventoInternoUri.detalle(URL_EVENTO, datos.idEvento()), Map.class);
        if (evento == null || !"PUBLICADO".equals(evento.get("estado"))) {
            throw new IllegalStateException("El evento no esta publicado");
        }
        colaService.validarTurno(datos.idEvento(), datos.idCliente(), String.valueOf(evento.get("demanda")));

        long activos = ticketRepository.contarActivos(datos.idCliente(), datos.idEvento());
        if (activos + datos.cantidad() > maxEntradas) {
            throw new IllegalStateException("Limite de entradas por cliente y evento superado");
        }
    }

    private BigDecimal consultarPrecio(DatosCompra datos) {
        String urlPrecio = UriComponentsBuilder
                .fromUriString(URL_LUGAR + "/lugares/interno/sectores/" + datos.idSector() + "/precio")
                .queryParam("idEvento", datos.idEvento()).toUriString();
        PrecioSectorResponse respuesta = restTemplate.getForObject(urlPrecio, PrecioSectorResponse.class);
        if (respuesta == null || respuesta.getPrecio() == null) {
            throw new IllegalStateException(datos.general()
                    ? "No se pudo consultar el precio general"
                    : "No se pudo consultar el precio del sector");
        }
        try {
            return ImporteMonetario.positivo(respuesta.getPrecio());
        } catch (IllegalArgumentException ex) {
            throw new IllegalStateException("Precio del sector no valido", ex);
        }
    }

    private void validarReservas(DatosCompra datos) {
        if (datos.general()) {
            restTemplate.postForEntity(
                    URL_LUGAR + "/lugares/interno/sectores/generales/reservas/validar",
                    Map.of("idSector", datos.idSector(), "idReserva", datos.idReserva(),
                           "idCliente", datos.idCliente(), "idEvento", datos.idEvento(),
                           "cantidad", datos.cantidad()), String.class);
        } else {
            for (Long idAsiento : datos.asientos()) {
                restTemplate.postForEntity(URL_LUGAR + "/lugares/interno/reservas/validar",
                        Map.of("idAsiento", idAsiento, "idCliente", datos.idCliente(),
                               "idSector", datos.idSector(), "idEvento", datos.idEvento()),
                        String.class);
            }
        }
    }

    private CompraEntity guardarCompra(DatosCompra datos, BigDecimal total) {
        CompraEntity compra = new CompraEntity();
        compra.setClaveIdempotencia(datos.clave());
        compra.setHuellaSolicitud(datos.huella());
        compra.setIdCliente(datos.idCliente());
        compra.setIdEvento(datos.idEvento());
        compra.setIdSector(datos.idSector());
        compra.setIdReservaGeneral(datos.idReserva());
        compra.setCantidadEntradas(datos.cantidad());
        compra.setTotal(total);
        compra.setMedioPago(datos.medioPago().toUpperCase());
        compra.setEstado("PENDIENTE_CONFIRMACION");
        compra.setFechaCompra(Instant.now());
        return compraRepository.saveAndFlush(compra);
    }

    private List<TicketEntity> guardarTickets(DatosCompra datos, CompraEntity compra, BigDecimal precio) {
        List<TicketEntity> tickets = new ArrayList<>();
        for (int i = 0; i < datos.cantidad(); i++) {
            TicketEntity ticket = new TicketEntity();
            ticket.setIdCompra(compra.getId());
            ticket.setIdCliente(datos.idCliente());
            ticket.setIdEvento(datos.idEvento());
            ticket.setIdSector(datos.idSector());
            ticket.setIdAsiento(datos.general() ? null : datos.asientos().get(i));
            ticket.setIdReservaGeneral(datos.idReserva());
            ticket.setPrecio(precio);
            ticket.setQrCode("TICKETYA-" + UUID.randomUUID().toString().toUpperCase());
            ticket.setEstadoDevolucion("SIN_SOLICITUD");
            ticket.setUsado(false);
            tickets.add(ticketRepository.saveAndFlush(ticket));
        }
        return tickets;
    }

    /**
     * Reintenta una compra pendiente sin cobrar nuevamente ni crear otro QR.
     * Es util cuando la respuesta de Lugar se pierde despues de confirmar.
     */
    @Transactional(propagation = Propagation.NEVER)
    public CompraResponse reintentarConfirmacion(Long idCompra) {
        CompraResponse resultado = confirmarConBloqueos(idCompra, false, false);
        if ("CONFIRMADA".equals(resultado.getEstado()) && !resultado.getTickets().isEmpty()) {
            TicketEntity ticket = resultado.getTickets().get(0);
            avanzarFila(resultado, ticket.getIdEvento(), ticket.getIdCliente());
        }
        return resultado;
    }

    /** Recuperacion interna durante cancelacion: no procesa un segundo pago. */
    @Transactional(propagation = Propagation.NEVER)
    public CompraResponse reintentarParaCancelacion(Long idCompra) {
        return confirmarConBloqueos(idCompra, true, false);
    }

    private CompraResponse confirmarConBloqueos(Long idCompra,
                                                 boolean desdeCancelacion,
                                                 boolean continuacionCompra) {
        return enTransaccion(() -> {
            CompraEntity compra = compraRepository.findById(idCompra)
                    .orElseThrow(() -> new IllegalArgumentException("Compra no encontrada"));
            bloquearCompra(compra.getIdCliente(), compra.getIdEvento());
            // El estado pudo cambiar mientras esperabamos el bloqueo.
            entityManager.refresh(compra);

            boolean bloqueado = bloqueoVentaEventoService.estaBloqueado(compra.getIdEvento());
            if (desdeCancelacion && !bloqueado) {
                throw new IllegalStateException("El evento aun admite ventas");
            }
            if (!desdeCancelacion && bloqueado &&
                    "PENDIENTE_CONFIRMACION".equals(compra.getEstado())) {
                // Si la cancelacion gano entre commits, conservar la compra durable
                // para el proceso de reintegros, sin confirmar desde el flujo normal.
                if (continuacionCompra) return respuestaReintentable(compra);
                throw new IllegalStateException("Evento cancelado: recuperacion solo por el proceso de reintegros");
            }

            CompraResponse actual = respuestaReintentable(compra);
            if ("CONFIRMADA".equals(actual.getEstado())) return actual;
            if (compra.getIdReservaGeneral() != null) {
                return completarCompraGeneral(compra, actual.getTickets());
            }
            return completarCompraNumerada(compra, actual.getTickets());
        });
    }

    private CompraResponse respuestaReintentable(CompraEntity compra) {
        List<TicketEntity> tickets = ticketRepository.findByIdCompra(compra.getId());
        if ("CONFIRMADA".equals(compra.getEstado())) return respuesta(compra, tickets);
        if (!"PENDIENTE_CONFIRMACION".equals(compra.getEstado())) {
            throw new IllegalStateException("La compra no puede reintentarse en estado " + compra.getEstado());
        }
        if (tickets.isEmpty() || tickets.size() != compra.getCantidadEntradas()) {
            throw new IllegalStateException("La compra pendiente tiene tickets incompletos");
        }
        return respuesta(compra, tickets);
    }

    // Solo despues del commit confirmado. Redis no puede revertir la compra.
    private void avanzarFila(CompraResponse respuesta, String idEvento, String idCliente) {
        if (!"CONFIRMADA".equals(respuesta.getEstado())) return;
        try {
            colaService.finalizarCompra(idEvento, idCliente);
        } catch (RuntimeException e) {
            log.warn("Compra {} confirmada pero no se pudo liberar el turno de fila", respuesta.getIdCompra(), e);
        }
    }

    /**
     * Cada asiento acepta solo su mismo ID de ticket en el reintento.
     * Si Lugar no responde guardamos PENDIENTE_CONFIRMACION para recuperacion.
     */
    private CompraResponse completarCompraNumerada(CompraEntity compra, List<TicketEntity> tickets) {
        try {
            for (TicketEntity ticket : tickets) {
                restTemplate.postForEntity(URL_LUGAR + "/lugares/asiento/confirmar",
                        Map.of("idAsiento", ticket.getIdAsiento(),
                               "idCliente", compra.getIdCliente(),
                               "idTicket", ticket.getId()), String.class);
            }
        } catch (RestClientException e) {
            // No liberar asientos en un resultado ambiguo: Lugar pudo haberlos vendido
            System.err.println("Compra " + compra.getId() + " pendiente de confirmacion numerada: "
                    + e.getMessage());
            return respuesta(compra, tickets);
        }
        compra.setEstado("CONFIRMADA");
        compraRepository.saveAndFlush(compra);
        return respuesta(compra, tickets);
    }

    /**
     * Lugar ya es idempotente para una reserva general vendida
     * Reusar idCompra y los mismos tickets evita gastar cupos dos veces
     */
    private CompraResponse completarCompraGeneral(CompraEntity compra, List<TicketEntity> tickets) {
        try {
            List<Long> idsTickets = tickets.stream().map(TicketEntity::getId).toList();
            restTemplate.postForEntity(
                    URL_LUGAR + "/lugares/interno/sectores/generales/confirmar",
                    Map.of("idSector", compra.getIdSector(),
                           "idReserva", compra.getIdReservaGeneral(),
                           "idCliente", compra.getIdCliente(),
                           "idCompra", compra.getId(),
                           "idsTickets", idsTickets), String.class);
        } catch (RestClientException e) {
            System.err.println("Compra " + compra.getId() + " pendiente de confirmacion general: "
                    + e.getMessage());
            return respuesta(compra, tickets);
        }
        compra.setEstado("CONFIRMADA");
        compraRepository.saveAndFlush(compra);
        return respuesta(compra, tickets);
    }

    private CompraResponse respuesta(CompraEntity compra, List<TicketEntity> tickets) {
        return new CompraResponse(compra.getId(), compra.getEstado(),
                compra.getMedioPago(), compra.getTotal(), tickets);
    }

    private void verificarReintento(CompraEntity anterior, String huella) {
        if (!huella.equals(anterior.getHuellaSolicitud())) {
            throw new IllegalStateException(
                    "La clave de idempotencia ya se utilizo con otros datos");
        }
    }

    private String huellaNumerada(CompraRequest request) {
        List<Long> ids = new ArrayList<>(request.getIdsAsientos());
        Collections.sort(ids);
        return hash("NUM|" + request.getIdCliente() + "|" + request.getIdEvento() + "|"
                + request.getIdSector() + "|" + ids + "|" + request.getMedioPago().toUpperCase());
    }

    private String huellaGeneral(CompraGeneralRequest request) {
        return hash("GEN|" + request.getIdCliente() + "|" + request.getIdEvento() + "|"
                + request.getIdSector() + "|" + request.getIdReserva() + "|"
                + request.getCantidad() + "|" + request.getMedioPago().toUpperCase());
    }

    private String claveNumerada(CompraRequest request) {
        List<Long> ids = new ArrayList<>(request.getIdsAsientos());
        Collections.sort(ids);
        String natural = "NUM|" + request.getIdSector() + "|" + ids;
        return claveCompra(request.getIdCliente(), request.getIdEvento(),
                request.getClaveIdempotencia(), natural);
    }

    private String claveGeneral(CompraGeneralRequest request) {
        return claveCompra(request.getIdCliente(), request.getIdEvento(),
                request.getClaveIdempotencia(), "GEN|" + request.getIdReserva());
    }

    private String claveCompra(String idCliente, String idEvento, String explicita, String natural) {
        if (explicita != null && !explicita.isBlank()) {
            String limpia = explicita.trim();
            if (limpia.length() < 8 || limpia.length() > 100 ||
                    !limpia.matches("[A-Za-z0-9._:-]+")) {
                throw new IllegalArgumentException("Clave de idempotencia no valida");
            }
            return hash("CLIENTE|" + idCliente + "|" + idEvento + "|" + limpia);
        }
        // Compatibilidad: sin clave explicita se deduce de la misma reserva
        return hash("AUTO|" + idCliente + "|" + idEvento + "|" + natural);
    }

    /**
     * Bloqueo transaccional de PostgreSQL compartido entre todas las instancias de Ticket.
     * Dos compras del mismo cliente/evento no superan el limite por carrera.
     */
    private void bloquearComprasClienteEvento(String idCliente, String idEvento) {
        entityManager.createNativeQuery(
                "SELECT 1 FROM pg_advisory_xact_lock(CAST(hashtext(:clave) AS BIGINT))")
                .setParameter("clave", "ticketya|" + idCliente + "|" + idEvento)
                .getSingleResult();
    }

    private String hash(String valor) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(valor.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("No se pudo calcular la clave de compra", e);
        }
    }

    private void validarDatosGeneral(CompraGeneralRequest request) {
        if (request == null || !datosBasicosValidos(request.getIdCliente(), request.getIdEvento(),
                request.getIdSector(), request.getMedioPago()) ||
                request.getIdReserva() == null || request.getCantidad() == null ||
                request.getCantidad() <= 0 || request.getCantidad() > maxEntradas) {
            throw new IllegalArgumentException("Datos de la compra general no validos");
        }
        validarMedioPago(request.getMedioPago());
    }

    private void cancelarReservaGeneral(Long idReserva, Long idSector, String idCliente) {
        try {
            String url = UriComponentsBuilder.fromUriString(
                    URL_LUGAR + "/lugares/sectores/generales/reservas/" + idReserva)
                    .queryParam("idSector", idSector)
                    .queryParam("idCliente", idCliente).toUriString();
            restTemplate.exchange(url, HttpMethod.DELETE, null, String.class);
        } catch (RuntimeException e) {
            System.err.println("No se pudo cancelar la reserva general " + idReserva
                    + ": " + e.getMessage());
        }
    }

    /**
     * Consultar el detalle de una compra ya registrada
     */
    @Transactional(readOnly = true)
    public CompraResponse obtenerCompra(Long idCompra) {
        CompraEntity compra = compraRepository.findById(idCompra)
                .orElseThrow(() -> new IllegalArgumentException("Compra no encontrada"));
        List<TicketEntity> tickets = ticketRepository.findByIdCompra(idCompra);
        return respuesta(compra, tickets);
    }

    /**
     * Verificar los datos recibidos
     * El usuario no puede enviar precio ni tickets creados
     */
    private void validarDatos(CompraRequest request) {
        if (request == null || !datosBasicosValidos(request.getIdCliente(), request.getIdEvento(),
                request.getIdSector(), request.getMedioPago()) ||
                request.getIdsAsientos() == null || request.getIdsAsientos().isEmpty()) {
            throw new IllegalArgumentException("Datos de la compra incompletos");
        }
        List<Long> ids = request.getIdsAsientos();
        if (maxEntradas < 1 || ids.size() > maxEntradas) {
            throw new IllegalArgumentException("Cantidad de entradas no valida");
        }
        Set<Long> unicos = new HashSet<>(ids);
        if (unicos.size() != ids.size() || ids.stream().anyMatch(id -> id == null || id <= 0)) {
            throw new IllegalArgumentException("Asientos repetidos o invalidos");
        }
        validarMedioPago(request.getMedioPago());
    }

    private boolean datosBasicosValidos(String idCliente, String idEvento, Long idSector,
                                        String medioPago) {
        return idCliente != null && !idCliente.isBlank() &&
                idEvento != null && !idEvento.isBlank() && idSector != null &&
                medioPago != null && !medioPago.isBlank();
    }

    private void validarMedioPago(String medioPago) {
        String medio = medioPago.toUpperCase();
        if (!"TARJETA".equals(medio) && !"TRANSFERENCIA".equals(medio)
                && !"BILLETERA_VIRTUAL".equals(medio)) {
            throw new IllegalArgumentException("Medio de pago no valido");
        }
    }

    /**
     * Cancelar reservas luego de un pago rechazado
     * Se verifica el propietario en Lugar
     */
    private void cancelarReservas(List<Long> ids, String idCliente) {
        for (Long idAsiento : ids) {
            try {
                String url = UriComponentsBuilder.fromUriString(
                        URL_LUGAR + "/lugares/reservas/" + idAsiento)
                        .queryParam("idCliente", idCliente).toUriString();
                restTemplate.exchange(url, HttpMethod.DELETE, null, String.class);
            } catch (RuntimeException e) {
                // La limpieza de Lugar libera las reservas vencidas
                System.err.println("No se pudo cancelar la reserva " + idAsiento
                        + ": " + e.getMessage());
            }
        }
    }
}
