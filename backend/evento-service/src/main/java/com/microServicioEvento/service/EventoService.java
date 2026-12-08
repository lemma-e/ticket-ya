package com.microServicioEvento.service;

import com.microServicioEvento.dto.BusquedaEventoFiltro;
import com.microServicioEvento.dto.EventoBusquedaDTO;
import com.microServicioEvento.dto.EventoInternoDTO;
import com.microServicioEvento.entity.CambioAvisoEntity;
import com.microServicioEvento.entity.EventoEntity;
import com.microServicioEvento.entity.EventoParticipanteEntity;
import com.microServicioEvento.entity.ParticipanteEntity;
import com.microServicioEvento.repository.CambioAvisoRepository;
import com.microServicioEvento.repository.EventoParticipanteRepositoy;
import com.microServicioEvento.repository.EventoRepository;
import com.microServicioEvento.repository.ParticipanteRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.cache.annotation.Caching;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.util.UriComponentsBuilder;

import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.util.*;

@Service
public class EventoService {
    private static final String URL_TICKET = System.getenv().getOrDefault("TICKETYA_TICKET_URL", "http://localhost:8084");

    private static final String URL_LUGAR = System.getenv().getOrDefault("TICKETYA_LUGAR_URL", "http://localhost:8083");


    @Autowired
    private EventoRepository eventoRepository;
    @Autowired
    private CambioAvisoRepository cambioAvisoRepository;
    @Autowired
    private EventoParticipanteRepositoy eventoParticipanteRepository;
    @Autowired
    private ParticipanteRepository participanteRepository;
    @Autowired
    private RestTemplate restTemplate;
    @Autowired
    private EventoBusquedaService eventoBusquedaService;
    @Autowired
    private EventoCacheVersion eventoCacheVersion;

    /**
     * Crear un evento siempre en BORRADOR
     * El cliente no puede elegir el ID ni el estado
     */
    @Caching(evict = {
            @CacheEvict(cacheNames = "catalogo-eventos", allEntries = true),
            @CacheEvict(cacheNames = "busqueda-eventos", allEntries = true)
    })
    public EventoEntity crearEvento(EventoEntity evento) {
        validarDatos(evento);
        evento.setId(null);
        evento.setEstado("BORRADOR");
        normalizarDemanda(evento);
        return eventoRepository.save(evento);
    }

    /**
     * Editar un borrador
     * Solo lo puede hacer el organizador que creo el evento
     */
    @Caching(evict = {
            @CacheEvict(cacheNames = "catalogo-eventos", allEntries = true),
            @CacheEvict(cacheNames = "busqueda-eventos", allEntries = true)
    })
    public EventoEntity actualizarBorrador(String id, String idOrganizador, EventoEntity datos) {
        EventoEntity original = buscarObligatorio(id);
        verificarOrganizador(original, idOrganizador);
        exigirEstado(original, "BORRADOR");
        validarDatos(datos);
        if (!original.getOrganizador().equals(datos.getOrganizador())) {
            throw new IllegalArgumentException("No se puede cambiar el organizador del evento");
        }
        original.setNombre(datos.getNombre());
        original.setDescripcion(datos.getDescripcion());
        original.setTipo(datos.getTipo());
        original.setFechaHora(datos.getFechaHora());
        original.setIdLugar(datos.getIdLugar());
        original.setDemanda(datos.getDemanda());
        normalizarDemanda(original);
        return eventoRepository.save(original);
    }

    /**
     * Publicar un borrador solo cuando tiene los datos y sectores configurados
     */
    @Caching(evict = {
            @CacheEvict(cacheNames = "catalogo-eventos", allEntries = true),
            @CacheEvict(cacheNames = "busqueda-eventos", allEntries = true)
    })
    public EventoEntity publicarEvento(String id, String idOrganizador) {
        EventoEntity evento = buscarObligatorio(id);
        verificarOrganizador(evento, idOrganizador);
        exigirEstado(evento, "BORRADOR");
        validarDatos(evento);
        validarConfiguracionPublicacion(evento);
        evento.setEstado("PUBLICADO");
        evento.setPublicacionAvisada(false);
        return eventoRepository.save(evento);
    }

    /** Modificar un evento publicado sin alterar lugar, precios ni asientos */
    @Caching(evict = {
            @CacheEvict(cacheNames = "catalogo-eventos", allEntries = true),
            @CacheEvict(cacheNames = "busqueda-eventos", allEntries = true)
    })
    @Transactional
    public EventoEntity modificarPublicado(String id, String idOrganizador, EventoEntity datos) {
        EventoEntity evento = buscarObligatorio(id);
        verificarOrganizador(evento, idOrganizador);
        exigirEstado(evento, "PUBLICADO");
        if (datos == null || vacio(datos.getNombre()) || vacio(datos.getDescripcion()) ||
                vacio(datos.getFechaHora())) {
            throw new IllegalArgumentException("Nombre, descripcion y fecha son obligatorios");
        }
        try {
            LocalDateTime.parse(datos.getFechaHora());
        } catch (DateTimeParseException ex) {
            throw new IllegalArgumentException("fechaHora debe tener formato yyyy-MM-ddTHH:mm:ss");
        }
        if (java.util.Objects.equals(evento.getNombre(), datos.getNombre()) &&
                java.util.Objects.equals(evento.getDescripcion(), datos.getDescripcion()) &&
                java.util.Objects.equals(evento.getFechaHora(), datos.getFechaHora())) return evento;
        evento.setNombre(datos.getNombre());
        evento.setDescripcion(datos.getDescripcion());
        evento.setFechaHora(datos.getFechaHora());
        EventoEntity actualizado = eventoRepository.save(evento);
        cambioAvisoRepository.save(new CambioAvisoEntity(id,
                "El evento " + evento.getNombre() + " fue modificado. Nueva fecha: "
                        + evento.getFechaHora() + "."));
        return actualizado;
    }

    // Un administrador puede detener temporalmente la venta
    @Caching(evict = {
            @CacheEvict(cacheNames = "catalogo-eventos", allEntries = true),
            @CacheEvict(cacheNames = "busqueda-eventos", allEntries = true)
    })
    public EventoEntity suspenderEvento(String id, String idAdministrador) {
        verificarAdministrador(idAdministrador);
        EventoEntity evento = buscarObligatorio(id);
        if (!"PUBLICADO".equals(evento.getEstado()) && !"AGOTADO".equals(evento.getEstado())) {
            throw new IllegalStateException("Solo se puede suspender un evento publicado o agotado");
        }
        evento.setEstado("SUSPENDIDO");
        return eventoRepository.save(evento);
    }

    // Solo un administrador reactiva un evento suspendido
    @Caching(evict = {
            @CacheEvict(cacheNames = "catalogo-eventos", allEntries = true),
            @CacheEvict(cacheNames = "busqueda-eventos", allEntries = true)
    })
    public EventoEntity reactivarEvento(String id, String idAdministrador) {
        verificarAdministrador(idAdministrador);
        EventoEntity evento = buscarObligatorio(id);
        exigirEstado(evento, "SUSPENDIDO");
        validarConfiguracionPublicacion(evento);
        evento.setEstado("PUBLICADO");
        return eventoRepository.save(evento);
    }

    /**
     * Cancelar un evento y procesar las devoluciones de todas sus entradas
     * Primero guardar CANCELADO para impedir nuevas compras
     * Si Ticket no responde, el evento queda cancelado y se puede reintentar
     */
    public EventoEntity cancelarEvento(String id, String idAdministrador) {
        verificarAdministrador(idAdministrador);
        EventoEntity evento = buscarObligatorio(id);
        if ("FINALIZADO".equals(evento.getEstado())) {
            throw new IllegalStateException("No se puede cancelar un evento finalizado");
        }
        // 1) Ticket espera que terminen las compras en curso y bloquea otras nuevas
        // Si Ticket no esta disponible NO se cambia el estado de Evento
        bloquearVentasAntesDeCancelar(id);
        if (!"CANCELADO".equals(evento.getEstado())) {
            evento.setEstado("CANCELADO");
            evento = eventoRepository.save(evento);
        }
        // save termina su transaccion antes de cambiar la version de cache.
        // Incluso si fallan los reintegros el catalogo debe dejar de mostrar el evento.
        invalidarCacheCancelacion(id);
        // 2) Procesar pendientes & Repetir esta llamada no duplica reintegros
        procesarReintegrosCancelacion(id, idAdministrador);
        return evento;
    }

    /**
     * Reintentar reintegros de un evento ya cancelado
     * Se usa si Ticket o Lugar fallaron durante la primera solicitud
     */
    public Map<String, Object> reintentarCancelacion(String id, String idAdministrador) {
        verificarAdministrador(idAdministrador);
        EventoEntity evento = buscarObligatorio(id);
        exigirEstado(evento, "CANCELADO");
        invalidarCacheCancelacion(id);
        bloquearVentasAntesDeCancelar(id);
        return procesarReintegrosCancelacion(id, idAdministrador);
    }

    private void invalidarCacheCancelacion(String id) {
        try {
            eventoCacheVersion.avanzar();
        } catch (org.springframework.dao.DataAccessException ex) {
            throw new IllegalStateException("Evento CANCELADO, pero no se pudo actualizar la cache. "
                    + "Usar /evento/" + id + "/reintentar-cancelacion", ex);
        }
    }

    private void bloquearVentasAntesDeCancelar(String id) {
        String url = URL_TICKET + "/ticket/interno/eventos/" + id + "/bloquear-ventas";
        try {
            restTemplate.postForEntity(url, null, String.class);
        } catch (org.springframework.web.client.RestClientException ex) {
            throw new IllegalStateException("No se pudo bloquear la venta del evento en Ticket; no cancelar todavia", ex);
        }
    }

    private Map<String, Object> procesarReintegrosCancelacion(String id, String idAdministrador) {
        String url = UriComponentsBuilder
                .fromUriString(URL_TICKET + "/ticket/interno/eventos/" + id + "/procesar-cancelacion")
                .queryParam("idAdministrador", idAdministrador)
                .toUriString();
        Map<String, Object> resultado;
        try {
            resultado = restTemplate.postForObject(url, null, Map.class);
        } catch (org.springframework.web.client.RestClientException ex) {
            throw new IllegalStateException("Evento CANCELADO, pero no se completaron los reintegros. "
                    + "Usar /evento/" + id + "/reintentar-cancelacion", ex);
        }
        if (resultado == null || !(resultado.get("pendientes") instanceof Number)) {
            throw new IllegalStateException("Evento CANCELADO, pero Ticket no devolvio el resumen de reintegros");
        }
        int pendientes = ((Number) resultado.get("pendientes")).intValue();
        if (pendientes > 0) {
            throw new IllegalStateException("Evento CANCELADO. Quedan " + pendientes
                    + " reintegros pendientes. Reintentar la cancelacion cuando se resuelva el error");
        }
        if (resultado.get("errores") instanceof List<?> errores && !errores.isEmpty()) {
            throw new IllegalStateException("Evento CANCELADO. Hubo " + errores.size()
                    + " errores al procesar devoluciones o avisos. Reintentar la cancelacion");
        }
        return resultado;
    }

    // Estado manual mientras no exista la sincronizacion automatica de disponibilidad
    @Caching(evict = {
            @CacheEvict(cacheNames = "catalogo-eventos", allEntries = true),
            @CacheEvict(cacheNames = "busqueda-eventos", allEntries = true)
    })
    public EventoEntity marcarAgotado(String id, String idAdministrador) {
        verificarAdministrador(idAdministrador);
        EventoEntity evento = buscarObligatorio(id);
        exigirEstado(evento, "PUBLICADO");
        evento.setEstado("AGOTADO");
        return eventoRepository.save(evento);
    }

    // Finalizar un evento que ya ocurrio
    @Caching(evict = {
            @CacheEvict(cacheNames = "catalogo-eventos", allEntries = true),
            @CacheEvict(cacheNames = "busqueda-eventos", allEntries = true)
    })
    public EventoEntity finalizarEvento(String id, String idAdministrador) {
        verificarAdministrador(idAdministrador);
        EventoEntity evento = buscarObligatorio(id);
        if (!"PUBLICADO".equals(evento.getEstado()) && !"AGOTADO".equals(evento.getEstado())) {
            throw new IllegalStateException("Solo se puede finalizar un evento publicado o agotado");
        }
        if (LocalDateTime.parse(evento.getFechaHora()).isAfter(LocalDateTime.now())) {
            throw new IllegalStateException("El evento todavia no comenzo");
        }
        evento.setEstado("FINALIZADO");
        return eventoRepository.save(evento);
    }

    /** Consulta sin cache: la visibilidad depende del estado y de la identidad actual. */
    public EventoEntity obtenerEvento(String id, Authentication autenticacion) {
        return eventoRepository.findById(id)
                .filter(evento -> esVisible(evento, autenticacion))
                .orElse(null);
    }

    /** Sin cache: los consumidores internos necesitan el estado actual, incluso CANCELADO. */
    public Optional<EventoInternoDTO> obtenerEventoInterno(String id) {
        return eventoRepository.findById(id).map(evento -> new EventoInternoDTO(
                evento.getId(), evento.getNombre(), evento.getFechaHora(),
                evento.getEstado(), evento.getDemanda(), evento.getOrganizador()));
    }

    private boolean esVisible(EventoEntity evento, Authentication autenticacion) {
        // Solo estos estados son publicos. Un estado nulo o nuevo no publica el evento.
        if ("PUBLICADO".equals(evento.getEstado()) || "AGOTADO".equals(evento.getEstado())) {
            return true;
        }
        if (autenticacion == null || !autenticacion.isAuthenticated()
                || vacio(autenticacion.getName())) {
            return false;
        }
        if (autenticacion.getAuthorities().stream()
                .anyMatch(a -> "ROLE_ADMINISTRADOR".equals(a.getAuthority()))) {
            return true;
        }
        return autenticacion.getName().equals(evento.getOrganizador())
                && autenticacion.getAuthorities().stream()
                .anyMatch(a -> "ROLE_ORGANIZADOR".equals(a.getAuthority()));
    }

    public List<EventoEntity> eventosDelOrganizador(String idOrganizador) {
        if (vacio(idOrganizador)) throw new IllegalArgumentException("Organizador no valido");
        return eventoRepository.findByOrganizadorOrderByFechaHoraAsc(idOrganizador);
    }

    public List<EventoEntity> listarTodosParaAdmin() {
        return eventoRepository.findAllByOrderByFechaHoraAsc();
    }

    /**
     * Listar publicados y agotados para que sigan apareciendo en el catalogo
     * Los compradores solo pueden adquirir tickets de PUBLICADO
     */
    @Cacheable(
            cacheNames = "busqueda-eventos",
            key = "'paginacion-v1:' + @eventoCacheVersion.actual() + ':' + (#p0 == null ? 'sin-filtros' : #p0.toString())"
    )
    public List<EventoBusquedaDTO> buscarEventos(BusquedaEventoFiltro filtro) {
        return eventoBusquedaService.buscarEventos(filtro);
    }

    @Caching(evict = {
            @CacheEvict(cacheNames = "catalogo-eventos", allEntries = true),
            @CacheEvict(cacheNames = "busqueda-eventos", allEntries = true)
    })
    public ParticipanteEntity crearParticipante(ParticipanteEntity participante) {
        if (participante == null || vacio(participante.getNombre())) {
            throw new IllegalArgumentException("El participante necesita un nombre");
        }
        participante.setId(null);
        participante.setNombre(participante.getNombre().trim());
        return participanteRepository.save(participante);
    }

    public List<ParticipanteEntity> listarParticipantes() {
        return participanteRepository.findAll();
    }

    /**
     * Asociar un participante existente con un evento borrador
     * Se evita duplicar la misma asociacion
     */
    @Caching(evict = {
            @CacheEvict(cacheNames = "catalogo-eventos", allEntries = true),
            @CacheEvict(cacheNames = "busqueda-eventos", allEntries = true)
    })
    public EventoParticipanteEntity agregarParticipante(String idEvento, String idParticipante,
                                                         String idOrganizador) {
        EventoEntity evento = buscarObligatorio(idEvento);
        verificarOrganizador(evento, idOrganizador);
        exigirEstado(evento, "BORRADOR");
        if (!participanteRepository.existsById(idParticipante)) {
            throw new NoSuchElementException("Participante no encontrado");
        }
        return eventoParticipanteRepository
                .findByIdEventoAndIdParticipante(idEvento, idParticipante)
                .orElseGet(() -> {
                    EventoParticipanteEntity relacion = new EventoParticipanteEntity();
                    relacion.setIdEvento(idEvento);
                    relacion.setIdParticipante(idParticipante);
                    return eventoParticipanteRepository.save(relacion);
                });
    }

    @Caching(evict = {
            @CacheEvict(cacheNames = "catalogo-eventos", allEntries = true),
            @CacheEvict(cacheNames = "busqueda-eventos", allEntries = true)
    })
    public void quitarParticipante(String idEvento, String idParticipante, String idOrganizador) {
        EventoEntity evento = buscarObligatorio(idEvento);
        verificarOrganizador(evento, idOrganizador);
        exigirEstado(evento, "BORRADOR");
        EventoParticipanteEntity relacion = eventoParticipanteRepository
                .findByIdEventoAndIdParticipante(idEvento, idParticipante)
                .orElseThrow(() -> new NoSuchElementException("El participante no esta asociado al evento"));
        eventoParticipanteRepository.delete(relacion);
    }

    public List<ParticipanteEntity> participantesDelEvento(String idEvento, Authentication autenticacion) {
        // No consultar relaciones antes de autorizar el evento al que pertenecen.
        if (obtenerEvento(idEvento, autenticacion) == null) {
            throw new NoSuchElementException("Evento no encontrado");
        }

        List<EventoParticipanteEntity> relaciones =
                eventoParticipanteRepository.findByIdEvento(idEvento);

        List<ParticipanteEntity> participantes = new ArrayList<>();

        if (relaciones.isEmpty()) {
            return participantes;
        }

        List<String> ids = relaciones.stream()
                .map(EventoParticipanteEntity::getIdParticipante)
                .distinct()
                .toList();

        if (ids.stream().anyMatch(java.util.Objects::isNull)) {
            throw new IllegalArgumentException("The given id must not be null");
        }

        Map<String, ParticipanteEntity> porId = new HashMap<>();

        participanteRepository.findAllById(ids)
                .forEach(p -> porId.put(p.getId(), p));

        for (EventoParticipanteEntity relacion : relaciones) {
            ParticipanteEntity participante =
                    porId.get(relacion.getIdParticipante());

            if (participante != null) {
                participantes.add(participante);
            }
        }

        return participantes;
    }

    // Comprobar los requisitos antes de publicar o reactivar
    private void validarConfiguracionPublicacion(EventoEntity evento) {
        if (eventoParticipanteRepository.findByIdEvento(evento.getId()).isEmpty()) {
            throw new IllegalStateException("El evento necesita al menos un participante");
        }
        String url = UriComponentsBuilder
                .fromUriString(URL_LUGAR + "/lugares/interno/eventos/" + evento.getId() + "/configuracion")
                .queryParam("idLugar", evento.getIdLugar())
                .toUriString();
        Map<String, Object> datos = restTemplate.getForObject(url, Map.class);
        if (datos == null || !Boolean.TRUE.equals(datos.get("listo"))) {
            String detalle = datos == null ? "Lugar no respondio" : String.valueOf(datos.get("errores"));
            throw new IllegalStateException("No se puede publicar: " + detalle);
        }
    }

    private EventoEntity buscarObligatorio(String id) {
        return eventoRepository.findById(id)
                .orElseThrow(() -> new NoSuchElementException("Evento no encontrado"));
    }

    private void verificarOrganizador(EventoEntity evento, String idOrganizador) {
        if (vacio(idOrganizador) || !evento.getOrganizador().equals(idOrganizador)) {
            throw new SecurityException("El organizador no corresponde a este evento");
        }
    }

    private void verificarAdministrador(String idAdministrador) {
        if (vacio(idAdministrador)) {
            throw new IllegalArgumentException("Administrador no valido");
        }
    }

    private void exigirEstado(EventoEntity evento, String estado) {
        if (!estado.equals(evento.getEstado())) {
            throw new IllegalStateException("El evento debe estar en estado " + estado);
        }
    }

    private boolean vacio(String valor) {
        return valor == null || valor.isBlank();
    }

    private void validarDatos(EventoEntity evento) {
        if (evento == null || vacio(evento.getNombre()) || vacio(evento.getDescripcion()) ||
                vacio(evento.getTipo()) || vacio(evento.getOrganizador()) ||
                vacio(evento.getFechaHora()) || evento.getIdLugar() == null || evento.getIdLugar() <= 0) {
            throw new IllegalArgumentException("Faltan datos obligatorios del evento");
        }
        try {
            LocalDateTime.parse(evento.getFechaHora());
        } catch (DateTimeParseException e) {
            throw new IllegalArgumentException("fechaHora debe tener formato yyyy-MM-ddTHH:mm:ss");
        }
    }

    private void normalizarDemanda(EventoEntity evento) {
        if (vacio(evento.getDemanda())) {
            evento.setDemanda("BAJA");
        } else {
            evento.setDemanda(evento.getDemanda().trim().toUpperCase());
            if (!"BAJA".equals(evento.getDemanda()) && !"ALTA".equals(evento.getDemanda())) {
                throw new IllegalArgumentException("Demanda debe ser BAJA o ALTA");
            }
        }
    }

    @Cacheable(cacheNames = "catalogo-eventos", key = "@eventoCacheVersion.actual()")
    public List<EventoEntity> buscarEventosPublicados() {
        return eventoRepository.findByEstadoIn(
                List.of("PUBLICADO", "AGOTADO"));
    }
}
