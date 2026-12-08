package com.microserviciolugar.service;

import com.microserviciolugar.dto.AsientoPublicoDTO;
import com.microserviciolugar.dto.CrearLugarRequest;
import com.microserviciolugar.dto.CrearSectorRequest;
import com.microserviciolugar.entity.AsientoEntity;
import com.microserviciolugar.entity.LugarEntity;
import com.microserviciolugar.entity.SectorEntity;
import com.microserviciolugar.exception.ReservaCuotaNoDisponibleException;
import com.microserviciolugar.repository.AsientoRepository;
import com.microserviciolugar.repository.LugarRepository;
import com.microserviciolugar.repository.SectorRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.List;
import java.util.ArrayList;
import java.util.Map;
import java.util.stream.Collectors;
import java.time.Instant;
import java.math.BigDecimal;
import java.math.RoundingMode;
import com.microserviciolugar.entity.LiberacionAsientoEntity;
import com.microserviciolugar.repository.LiberacionAsientoRepository;
import com.microserviciolugar.exception.ReservaAsientoException;

import static com.microserviciolugar.exception.ReservaAsientoException.Motivo.*;

@Service
public class LugarService {

    @Autowired
    private AsientoRepository asientoRepository;
    @Autowired
    private LugarRepository lugarRepository;
    @Autowired
    private SectorRepository sectorRepository;

    @Autowired
    private LiberacionAsientoRepository liberacionAsientoRepository;

    @Autowired
    private ReservaCuotaService reservaCuotaService;

    /**
     * Reservar un asiento por 10 minutos
     * Verificar si esta disponible o si vencio una reserva anterior
     *
     * @param idAsiento ID del asiento
     * @param idCliente ID del cliente
     * @return asiento reservado
     */
    @Transactional
    public AsientoEntity reservarAsiento(Long idAsiento, String idCliente) {

        // 1) Verificar el cliente
        if (idCliente == null || idCliente.isBlank()) {
            throw new ReservaAsientoException(
                    SOLICITUD_INVALIDA, "Cliente no valido");
        }

        // 2) Resolver el evento persistido y bloquear la cuota antes del inventario.
        String idEvento;
        try {
            idEvento = asientoRepository.findEventoParaReserva(idAsiento)
                    .orElseThrow(() -> new ReservaAsientoException(
                            NO_ENCONTRADO, "Asiento no encontrado"));
        } catch (DataAccessException e) {
            throw new ReservaCuotaNoDisponibleException(e);
        }
        reservaCuotaService.validarNuevaReserva(idCliente, idEvento, 1);

        AsientoEntity asiento = asientoRepository
                .findByIdWithLugar(idAsiento)
                .orElseThrow(() -> new ReservaAsientoException(
                        NO_ENCONTRADO, "Asiento no encontrado"));

        if (asiento.getSector() == null || !idEvento.equals(asiento.getSector().getIdEvento())) {
            throw new ReservaAsientoException(CONFLICTO, "El asiento no corresponde a un evento reservable");
        }

        Instant ahora = Instant.now();

        // 3) Verificar si el asiento ya fue vendido
        if ("VENDIDO".equals(asiento.getEstado())) {
            throw new ReservaAsientoException(
                    CONFLICTO, "El asiento ya fue vendido");
        }

        // 4) Verificar si tiene una reserva activa
        if ("RESERVADO".equals(asiento.getEstado())) {

            if (asiento.getReservaHasta() == null) {
                throw new ReservaAsientoException(
                        CONFLICTO, "Reserva sin vencimiento registrado");
            }

            if (asiento.getReservaHasta().isAfter(ahora)) {
                throw new ReservaAsientoException(
                        CONFLICTO, "El asiento ya esta reservado");
            }

        } else if (!"DISPONIBLE".equals(asiento.getEstado())) {
            throw new ReservaAsientoException(
                    CONFLICTO, "Estado del asiento no valido");
        }

        // 5) Reservar el asiento por 10 minutos
        asiento.setEstado("RESERVADO");
        asiento.setIdClienteReserva(idCliente);
        asiento.setReservaHasta(ahora.plusSeconds(600));

        // 6) Guardar los cambios en PostgreSQL
        asientoRepository.save(asiento);

        return asiento;
    }


    /**
     * Validar que una reserva siga vigente
     * Comprobar cliente, sector y evento
     */
    @Transactional(readOnly = true)
    public void validarReserva(Long idAsiento, String idCliente, Long idSector, String idEvento) {
        // 1) Buscar el asiento
        AsientoEntity asiento = asientoRepository.findById(idAsiento)
                .orElseThrow(() -> new RuntimeException("Asiento no encontrado"));
        // 2) Verificar el estado
        if (!"RESERVADO".equals(asiento.getEstado())) {
            throw new RuntimeException("El asiento no esta reservado");
        }
        // 3) Verificar el cliente
        if (!idCliente.equals(asiento.getIdClienteReserva())) {
            throw new RuntimeException("La reserva pertenece a otro cliente");
        }
        // 4) Verificar el vencimiento
        if (asiento.getReservaHasta() == null ||
                !asiento.getReservaHasta().isAfter(Instant.now())) {
            throw new RuntimeException("La reserva esta vencida");
        }
        // 5) Verificar sector y evento
        if (!idSector.equals(asiento.getSector().getId()) ||
                !idEvento.equals(asiento.getSector().getIdEvento())) {
            throw new RuntimeException("El asiento no pertenece al evento");
        }

    }

    /**
     * Confirmar la venta de un asiento reservado
     * Guardar el ticket asociado a la venta
     *
     * @param idAsiento ID del asiento
     * @param idCliente ID del cliente
     * @param idTicket ID del ticket emitido
     */
    @Transactional
    public void confirmarVenta(Long idAsiento, String idCliente, Long idTicket) {
        // 1) Verificar los datos
        if (idCliente == null || idCliente.isBlank() || idTicket == null || idTicket <= 0) {
            throw new RuntimeException("Datos de la venta no validos");
        }
        // 2) Buscar el asiento y bloquearlo
        AsientoEntity asiento = asientoRepository.findByIdWithLugar(idAsiento).orElseThrow(() -> new RuntimeException("Asiento no encontrado"));
        // 3) Si Lugar ya confirmo esta misma venta, el reintento es seguro
        if ("VENDIDO".equals(asiento.getEstado()) &&
                idTicket.equals(asiento.getIdTicketVendido())) {
            return;
        }
        // Rechazar un segundo ticket para el mismo asiento
        if ("VENDIDO".equals(asiento.getEstado())) {
            throw new IllegalStateException("El asiento ya pertenece a otro ticket");
        }
        if (!"RESERVADO".equals(asiento.getEstado())) {
            throw new RuntimeException("El asiento no tiene una reserva activa");
        }
        // 4) Verificar el cliente
        if (!idCliente.equals(asiento.getIdClienteReserva())) {
            throw new RuntimeException("La reserva pertenece a otro cliente");
        }
        // 5) Verificar el vencimiento
        if (asiento.getReservaHasta() == null || !asiento.getReservaHasta().isAfter(Instant.now())) {
            throw new RuntimeException("La reserva ya vencio");
        }
        // 6) Confirmar la venta y asociar el ticket
        asiento.setEstado("VENDIDO");
        asiento.setIdTicketVendido(idTicket);
        asiento.setIdClienteReserva(null);
        asiento.setReservaHasta(null);
        // 7) Guardar los cambios
        asientoRepository.save(asiento);
    }

    /**
     * Obtener el precio oficial para un sector de un evento
     * No confiar en el precio que informa el cliente
     */
    public BigDecimal obtenerPrecioSector(Long idSector, String idEvento) {
        if (idSector == null || idEvento == null || idEvento.isBlank()) {
            throw new IllegalArgumentException("Sector o evento no valido");
        }
        SectorEntity sector = sectorRepository.findById(idSector)
                .orElseThrow(() -> new IllegalArgumentException("Sector no encontrado"));
        if (!idEvento.equals(sector.getIdEvento())) {
            throw new IllegalArgumentException("El sector no corresponde al evento");
        }
        if (sector.getPrecio() == null || sector.getPrecio().signum() <= 0) {
            throw new IllegalStateException("El sector no tiene un precio valido");
        }
        return sector.getPrecio();
    }

    /**
     * Liberar reservas que vencieron
     * Se ejecuta periodicamente y vuelve a comprobar el estado con bloqueo
     */
    @org.springframework.scheduling.annotation.Scheduled(
            fixedDelayString = "${ticketya.reservas.limpieza-ms:30000}",
            initialDelayString = "${ticketya.reservas.limpieza-ms:30000}")
    @Transactional
    public void liberarReservasVencidas() {
        List<AsientoEntity> vencidos = asientoRepository
                .findTop100ByEstadoAndReservaHastaBeforeOrderByReservaHastaAsc(
                        "RESERVADO", Instant.now());

        for (AsientoEntity anterior : vencidos) {
            AsientoEntity asiento = asientoRepository.findByIdWithLugar(anterior.getId())
                    .orElse(null);
            if (asiento == null) {
                continue;
            }
            if ("RESERVADO".equals(asiento.getEstado()) &&
                    asiento.getReservaHasta() != null &&
                    !asiento.getReservaHasta().isAfter(Instant.now())) {
                asiento.setEstado("DISPONIBLE");
                asiento.setIdClienteReserva(null);
                asiento.setReservaHasta(null);
                asientoRepository.save(asiento);
            }
        }
    }

    public LugarEntity guardarLugar(CrearLugarRequest solicitud) {
        if (solicitud == null) {
            throw new IllegalArgumentException("Lugar no valido");
        }
        LugarEntity lugar = new LugarEntity();
        lugar.setNombre(solicitud.getNombre());
        lugar.setDireccion(solicitud.getDireccion());
        lugar.setLatitud(solicitud.getLatitud());
        lugar.setLongitud(solicitud.getLongitud());
        if (solicitud.getCiudad() != null) {
            lugar.setCiudad(solicitud.getCiudad().trim());
        }
        return lugarRepository.save(lugar);
    }

    /** Completar la ciudad de recintos creados antes del punto 9. */
    @Transactional
    public LugarEntity actualizarCiudad(Long idLugar, String ciudad) {
        if (idLugar == null || ciudad == null || ciudad.isBlank()) {
            throw new IllegalArgumentException("El lugar y la ciudad son obligatorios");
        }
        LugarEntity lugar = lugarRepository.findById(idLugar)
                .orElseThrow(() -> new IllegalArgumentException("Lugar no encontrado"));
        lugar.setCiudad(ciudad.trim());
        return lugarRepository.save(lugar);
    }

    @Transactional(readOnly = true)
    public List<Long> buscarIdsPorCiudad(String ciudad) {
        if (ciudad == null || ciudad.isBlank()) {
            throw new IllegalArgumentException("Ciudad obligatoria");
        }
        return lugarRepository.findByCiudadIgnoreCase(ciudad.trim()).stream()
                .map(LugarEntity::getId).collect(Collectors.toList());
    }

    /** Precios minimos reales de cada evento, sin solicitar un endpoint por cada uno. */
    @Transactional(readOnly = true)
    public Map<String, BigDecimal> preciosMinimosPorEvento(List<String> idsEventos) {
        Map<String, BigDecimal> precios = new java.util.HashMap<>();
        if (idsEventos == null || idsEventos.isEmpty()) {
            return precios;
        }
        for (Object[] fila : sectorRepository.findPreciosMinimosPorEvento(idsEventos)) {
            precios.put((String) fila[0], (BigDecimal) fila[1]);
        }
        return precios;
    }

    public List<LugarEntity> listarTodosLosLugares() {
        return lugarRepository.findAll();
    }

    @Transactional
    public SectorEntity guardarSector(CrearSectorRequest solicitud) {
        if (solicitud == null) {
            throw new IllegalArgumentException("Sector no valido");
        }
        SectorEntity sector = new SectorEntity();
        sector.setNombre(solicitud.getNombre());
        sector.setIdEvento(solicitud.getIdEvento());
        sector.setCupos(solicitud.getCupos());
        sector.setPrecio(solicitud.getPrecio());
        sector.setTipo(solicitud.getTipo());
        if (sector.getTipo() == null || sector.getTipo().isBlank()) {
            sector.setTipo("NUMERADO");
        }
        sector.setTipo(sector.getTipo().toUpperCase(java.util.Locale.ROOT));
        if (!"NUMERADO".equals(sector.getTipo()) && !"NO_NUMERADO".equals(sector.getTipo())) {
            throw new IllegalArgumentException("Tipo de sector no valido");
        }
        if ("NO_NUMERADO".equals(sector.getTipo())) {
            if (sector.getCupos() == null || sector.getCupos() <= 0 ||
                    sector.getPrecio() == null || sector.getPrecio().signum() <= 0 ||
                    sector.getIdEvento() == null || sector.getIdEvento().isBlank()) {
                throw new IllegalArgumentException("El sector general requiere cupos, precio y evento");
            }
        }
        // Se permite precio nulo o cero en un sector numerado aun sin configurar.
        // Toda cifra asignada debe caber sin redondeo en NUMERIC(19,2).
        if (sector.getPrecio() != null) {
            sector.setPrecio(normalizarPrecio(sector.getPrecio()));
        }
        if (solicitud.getLugar() == null || solicitud.getLugar().getId() == null ||
                solicitud.getLugar().getId() <= 0) {
            throw new IllegalArgumentException("El sector requiere un lugar valido");
        }
        LugarEntity lugar = lugarRepository.findById(solicitud.getLugar().getId())
                .orElseThrow(() -> new IllegalArgumentException("Lugar no encontrado"));
        sector.setLugar(lugar);
        // Ambos tipos empiezan sin reservas ni ventas; el caller no controla estos campos.
        sector.setCuposReservados(0);
        sector.setCuposVendidos(0);
        return sectorRepository.save(sector);
    }

    private BigDecimal normalizarPrecio(BigDecimal precio) {
        if (precio.signum() < 0 ||
                precio.compareTo(new BigDecimal("100000000000000000")) >= 0 ||
                precio.stripTrailingZeros().scale() > 2) {
            throw new IllegalArgumentException("Precio del sector no valido");
        }
        return precio.setScale(2, RoundingMode.UNNECESSARY);
    }

    /**
     * Crear un asiento dentro de un sector
     * Verificar que el sector exista
     *
     * @param idSector ID del sector
     * @param fila fila del asiento
     * @param columna numero del asiento
     * @return asiento creado
     */
    @Transactional
    public AsientoEntity crearAsiento(Long idSector, String fila, Integer columna) {
        // 1) Verificar los datos
        if (idSector == null || fila == null || fila.isBlank()
                || columna == null || columna <= 0) {
            throw new RuntimeException("Datos del asiento no validos");
        }
        // 2) Buscar el sector
        SectorEntity sector = sectorRepository.findById(idSector).orElseThrow(() -> new RuntimeException("Sector no encontrado"));
        // 3) No se crean asientos en sectores generales
        if ("NO_NUMERADO".equals(sector.getTipo())) {
            throw new RuntimeException("Un sector no numerado no tiene asientos individuales");
        }
        // 4) No permitir dos IDs para el mismo asiento fisico
        String filaNormalizada = fila.trim().toUpperCase(java.util.Locale.ROOT);
        if (asientoRepository.contarMismaUbicacion(idSector, filaNormalizada, columna) > 0) {
            throw new IllegalStateException("Ya existe un asiento con esa fila y columna en el sector");
        }
        AsientoEntity asiento = new AsientoEntity();
        asiento.setSector(sector);
        asiento.setFila(filaNormalizada);
        asiento.setColumna(columna);
        asiento.setEstado("DISPONIBLE");
        // 4) Guardar el asiento en PostgreSQL
        return asientoRepository.save(asiento);
    }

    @Transactional(readOnly = true)
    public List<AsientoPublicoDTO> listarAsientosPublicos(Long idSector) {
        if (idSector == null || idSector <= 0) {
            throw new IllegalArgumentException("Sector no valido");
        }

        SectorEntity sector = sectorRepository.findById(idSector)
                .orElseThrow(() -> new IllegalArgumentException("Sector no encontrado"));

        if ("NO_NUMERADO".equals(sector.getTipo())) {
            throw new IllegalStateException("El sector no numerado no tiene asientos");
        }

        return asientoRepository.findBySector_IdOrderByFilaAscColumnaAsc(idSector).stream()
                .map(asiento -> new AsientoPublicoDTO(
                        asiento.getId(),
                        idSector,
                        asiento.getFila(),
                        asiento.getColumna(),
                        asiento.getEstado()))
                .toList();
    }

    /**
     * Cancelar la reserva de un asiento
     * Verificar que pertenezca al cliente
     *
     * @param idAsiento ID del asiento
     * @param idCliente ID del cliente
     */
    @Transactional
    public void cancelarReserva(Long idAsiento, String idCliente) {
        // 1) Verificar el cliente
        if (idCliente == null || idCliente.isBlank()) {
            throw new RuntimeException("Cliente no valido");
        }
        // 2) Buscar el asiento y bloquearlo
        AsientoEntity asiento = asientoRepository.findByIdWithLugar(idAsiento).orElseThrow(() -> new RuntimeException("Asiento no encontrado"));
        // Rechazar un segundo ticket para el mismo asiento
        if ("VENDIDO".equals(asiento.getEstado())) {
            throw new IllegalStateException("El asiento ya pertenece a otro ticket");
        }
        if (!"RESERVADO".equals(asiento.getEstado())) {
            throw new RuntimeException("El asiento no tiene una reserva activa");
        }
        // 4) Verificar que la reserva pertenezca al cliente
        if (!idCliente.equals(asiento.getIdClienteReserva())) {
            throw new RuntimeException("La reserva pertenece a otro cliente");
        }
        // 5) Liberar el asiento
        asiento.setEstado("DISPONIBLE");
        asiento.setIdClienteReserva(null);
        asiento.setReservaHasta(null);
        // 6) Guardar los cambios en PostgreSQL
        asientoRepository.save(asiento);
    }


    /**
     * Liberar un asiento vendido luego de una devolucion
     * Evitar procesar dos veces la misma liberacion
     *
     * @param idAsiento ID del asiento
     * @param idTicket ID del ticket devuelto
     */
    @Transactional
    public void liberarAsientoVendido(Long idAsiento, Long idTicket) {
        // 1) Verificar los datos recibidos
        if (idAsiento == null || idTicket == null || idTicket <= 0) {
            throw new RuntimeException("Datos de la devolucion no validos");
        }
        // 2) Verificar si el ticket ya fue devuelto
        LiberacionAsientoEntity liberacionAnterior = liberacionAsientoRepository.findById(idTicket).orElse(null);
        if (liberacionAnterior != null) {
            if (!idAsiento.equals(liberacionAnterior.getIdAsiento())) {
                throw new RuntimeException("El ticket fue liberado para otro asiento");
            }
            return;
        }
        // 3) Buscar el asiento y bloquearlo
        AsientoEntity asiento = asientoRepository.findByIdWithLugar(idAsiento).orElseThrow(() -> new RuntimeException("Asiento no encontrado"));
        // 4) Volver a verificar por si otra transaccion lo libero
        liberacionAnterior = liberacionAsientoRepository.findById(idTicket).orElse(null);
        if (liberacionAnterior != null) {
            if (!idAsiento.equals(liberacionAnterior.getIdAsiento())) {
                throw new RuntimeException("El ticket fue liberado para otro asiento");
            }
            return;
        }
        // 5) Verificar que el asiento este vendido
        if (!"VENDIDO".equals(asiento.getEstado())) {
            throw new RuntimeException("El asiento no esta vendido");
        }
        // 6) Verificar que el ticket corresponda al asiento
        if (!idTicket.equals(asiento.getIdTicketVendido())) {
            throw new RuntimeException("El ticket no corresponde a la venta");
        }
        // 7) Liberar el asiento
        asiento.setEstado("DISPONIBLE");
        asiento.setIdTicketVendido(null);
        asiento.setIdClienteReserva(null);
        asiento.setReservaHasta(null);
        asientoRepository.save(asiento);
        // 8) Registrar que el ticket ya fue liberado
        LiberacionAsientoEntity liberacion = new LiberacionAsientoEntity();
        liberacion.setIdTicket(idTicket);
        liberacion.setIdAsiento(idAsiento);
        liberacion.setFechaLiberacion(Instant.now());
        // 9) Guardar la liberacion
        liberacionAsientoRepository.save(liberacion);
    }

    public List<Long> buscarIdsPorUbicacionExacta(Double lat, Double lon) {
        List<LugarEntity> lugares = lugarRepository.findByLatitudAndLongitud(lat, lon);

        return lugares.stream()
                .map(LugarEntity::getId)
                .collect(Collectors.toList());
    }

    /**
     * Comprobar la configuracion de sectores antes de publicar un evento
     * Este metodo solo consulta PostgreSQL, no modifica reservas ni ventas
     */
    @Transactional(readOnly = true)
    public Map<String, Object> verificarConfiguracionEvento(String idEvento, Long idLugar) {
        List<String> errores = new ArrayList<>();
        if (idEvento == null || idEvento.isBlank() || idLugar == null || idLugar <= 0) {
            throw new IllegalArgumentException("Evento o lugar no validos");
        }
        if (!lugarRepository.existsById(idLugar)) {
            errores.add("El lugar no existe");
        }
        List<SectorEntity> sectores = sectorRepository.findByIdEvento(idEvento);
        if (sectores.isEmpty()) {
            errores.add("El evento no tiene sectores configurados");
        }
        for (SectorEntity sector : sectores) {
            if (sector.getLugar() == null || !idLugar.equals(sector.getLugar().getId())) {
                errores.add("El sector " + sector.getId() + " no pertenece al lugar del evento");
            }
            if (sector.getPrecio() == null || sector.getPrecio().signum() <= 0) {
                errores.add("El sector " + sector.getId() + " no tiene un precio valido");
            }
            // Los sectores creados antes de agregar la columna tipo eran numerados
            String tipo = sector.getTipo() == null || sector.getTipo().isBlank()
                    ? "NUMERADO" : sector.getTipo();
            if ("NUMERADO".equals(tipo)) {
                if (asientoRepository.countBySector_Id(sector.getId()) == 0) {
                    errores.add("El sector " + sector.getId() + " no tiene asientos configurados");
                }
            } else if ("NO_NUMERADO".equals(tipo)) {
                if (sector.getCupos() == null || sector.getCupos() <= 0) {
                    errores.add("El sector " + sector.getId() + " no tiene cupos validos");
                }
            } else {
                errores.add("El sector " + sector.getId() + " tiene tipo no valido");
            }
        }
        return Map.of("idEvento", idEvento, "idLugar", idLugar,
                "sectores", sectores.size(), "listo", errores.isEmpty(), "errores", errores);
    }
}
