package com.microServicioEvento.service;

import com.microServicioEvento.dto.BusquedaEventoFiltro;
import com.ticketya.http.Paginacion;
import org.springframework.data.domain.PageRequest;
import com.microServicioEvento.dto.EventoBusquedaDTO;
import com.microServicioEvento.entity.EventoEntity;
import com.microServicioEvento.entity.EventoParticipanteEntity;
import com.microServicioEvento.entity.ParticipanteEntity;
import com.microServicioEvento.repository.EventoRepository;
import com.microServicioEvento.repository.EventoParticipanteRepositoy;
import com.microServicioEvento.repository.ParticipanteRepository;
import jakarta.persistence.criteria.Predicate;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpMethod;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.util.UriComponentsBuilder;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.*;

@Service
public class EventoBusquedaService {

    private static final String URL_LUGAR =
            System.getenv().getOrDefault(
                    "TICKETYA_LUGAR_URL",
                    "http://localhost:8083");

    private final EventoRepository eventoRepository;
    private final EventoParticipanteRepositoy eventoParticipanteRepository;
    private final ParticipanteRepository participanteRepository;
    private final RestTemplate restTemplate;

    public EventoBusquedaService(
            EventoRepository eventoRepository,
            EventoParticipanteRepositoy eventoParticipanteRepository,
            ParticipanteRepository participanteRepository,
            RestTemplate restTemplate) {

        this.eventoRepository = eventoRepository;
        this.eventoParticipanteRepository = eventoParticipanteRepository;
        this.participanteRepository = participanteRepository;
        this.restTemplate = restTemplate;
    }

    /**
     * 9) Buscar solo eventos publicos y combinar todos los criterios
     * Los participantes se filtran por sus relaciones reales, no por descripcion
     */
    // Lombok @Data da a BusquedaEventoFiltro un toString estable segun sus campos.
    public List<EventoBusquedaDTO> buscarEventos(BusquedaEventoFiltro filtro) {
        if (filtro == null) {
            filtro = new BusquedaEventoFiltro();
        }
        Paginacion paginacion = Paginacion.opcional(filtro.getPagina(), filtro.getTamano());
        String orden = limpiar(filtro.getOrdenarPor());
        if (orden == null) orden = "fecha";
        orden = orden.toLowerCase(Locale.ROOT);
        if (!Set.of("fecha", "precio", "relevancia").contains(orden)) {
            throw new IllegalArgumentException("ordenarPor debe ser fecha, precio o relevancia");
        }
        if ((filtro.getLat() == null) != (filtro.getLon() == null)) {
            throw new IllegalArgumentException("Se deben indicar lat y lon juntos");
        }

        LocalDate desde = leerFecha(filtro.getFechaDesde(), "fechaDesde");
        LocalDate hasta = leerFecha(filtro.getFechaHasta(), "fechaHasta");
        if (desde != null && hasta != null && hasta.isBefore(desde)) {
            throw new IllegalArgumentException("fechaHasta no puede ser anterior a fechaDesde");
        }
        String texto = limpiar(filtro.getTexto());
        if (texto == null) texto = limpiar(filtro.getQ());
        String tipo = limpiar(filtro.getTipo());
        String organizador = limpiar(filtro.getOrganizador());
        String participante = limpiar(filtro.getParticipante());

        List<String> idsPorParticipante = null;
        if (participante != null) {
            idsPorParticipante = idsEventosPorParticipante(participante);
            if (idsPorParticipante.isEmpty()) return List.of();
        }

        // Lugar conoce las ciudades y coordenadas, se mantiene la consulta REST
        Set<Long> idsLugares = null;
        String ciudad = limpiar(filtro.getCiudad());
        if (ciudad != null) {
            java.net.URI url = UriComponentsBuilder.fromUriString(URL_LUGAR + "/lugares/buscarPorCiudad")
                    .queryParam("ciudad", ciudad).build().encode().toUri();
            Long[] ids = restTemplate.getForObject(url, Long[].class);
            idsLugares = new HashSet<>();
            if (ids != null) idsLugares.addAll(List.of(ids));
        }
        if (filtro.getLat() != null) {
            String url = UriComponentsBuilder.fromUriString(URL_LUGAR + "/lugares/buscarPorUbicacion")
                    .queryParam("lat", filtro.getLat())
                    .queryParam("lon", filtro.getLon()).toUriString();
            Long[] ids = restTemplate.getForObject(url, Long[].class);
            Set<Long> encontrados = new HashSet<>();
            if (ids != null) encontrados.addAll(List.of(ids));
            if (idsLugares == null) idsLugares = encontrados;
            else idsLugares.retainAll(encontrados);
        }
        if (idsLugares != null && idsLugares.isEmpty()) return List.of();

        List<String> idsPorTextoParticipante = texto == null ? List.of() : idsEventosPorParticipante(texto);
        final String textoFinal = texto;
        final Set<Long> lugaresFinal = idsLugares;
        final List<String> participantesFinal = idsPorParticipante;

        // Migracion de MongoTemplate/Criteria a JPA Specification (solo dios y el creado de java entendio esto 👌)
        Specification<EventoEntity> spec = (root, query, cb) -> {
            List<Predicate> condiciones = new ArrayList<>();
            condiciones.add(root.get("estado").in("PUBLICADO", "AGOTADO"));
            if (tipo != null) condiciones.add(cb.equal(cb.lower(root.get("tipo")), tipo.toLowerCase(Locale.ROOT)));
            if (organizador != null) condiciones.add(cb.like(cb.lower(root.get("organizador")),
                    "%" + escaparLike(organizador.toLowerCase(Locale.ROOT)) + "%", '\\'));
            if (participantesFinal != null) condiciones.add(root.get("id").in(participantesFinal));
            if (desde != null) condiciones.add(cb.greaterThanOrEqualTo(root.<String>get("fechaHora"),
                    desde.atStartOfDay().toString()));
            if (hasta != null) condiciones.add(cb.lessThan(root.<String>get("fechaHora"),
                    hasta.plusDays(1).atStartOfDay().toString()));
            if (lugaresFinal != null) condiciones.add(root.get("idLugar").in(lugaresFinal));
            if (textoFinal != null) {
                String patron = "%" + escaparLike(textoFinal.toLowerCase(Locale.ROOT)) + "%";
                List<Predicate> alternativas = new ArrayList<>();
                alternativas.add(cb.like(cb.lower(root.get("nombre")), patron, '\\'));
                alternativas.add(cb.like(cb.lower(root.get("descripcion")), patron, '\\'));
                alternativas.add(cb.like(cb.lower(root.get("tipo")), patron, '\\'));
                alternativas.add(cb.like(cb.lower(root.get("organizador")), patron, '\\'));
                if (!idsPorTextoParticipante.isEmpty()) alternativas.add(root.get("id").in(idsPorTextoParticipante));
                condiciones.add(cb.or(alternativas.toArray(new Predicate[0])));
            }
            return cb.and(condiciones.toArray(new Predicate[0]));
        };
        boolean paginarEnPostgres = paginacion != null
                && ("fecha".equals(orden) || ("relevancia".equals(orden) && texto == null));
        List<EventoEntity> eventos;
        if (paginarEnPostgres) {
            // PostgreSQL ordena los null al final para ASC. Limitar antes de consultar Lugar.
            eventos = new ArrayList<>(eventoRepository.findAll(spec, PageRequest.of(
                    paginacion.pagina(), paginacion.tamano(),
                    org.springframework.data.domain.Sort.by("fechaHora", "id"))).getContent());
        } else {
            eventos = new ArrayList<>(eventoRepository.findAll(spec));
        }
        if (eventos.isEmpty()) return List.of();

        List<String> idsEventos = eventos.stream().map(EventoEntity::getId).toList();
        Map<String, BigDecimal> precios = obtenerPreciosMinimos(idsEventos);
        Comparator<EventoEntity> porFecha = Comparator
                .comparing(EventoEntity::getFechaHora, Comparator.nullsLast(String::compareTo))
                .thenComparing(EventoEntity::getId);

        if ("precio".equals(orden)) {
            eventos.sort(Comparator.comparing((EventoEntity e) -> precios.get(e.getId()),
                    Comparator.nullsLast(BigDecimal::compareTo)).thenComparing(porFecha));
        } else if ("relevancia".equals(orden) && texto != null) {
            final String busqueda = texto;
            Map<String, List<String>> nombres = nombresParticipantesPorEvento(idsEventos);
            eventos.sort(Comparator.comparingInt(
                            (EventoEntity e) -> -puntajeRelevancia(e, busqueda, nombres.get(e.getId())))
                    .thenComparing(porFecha));
        } else if (!paginarEnPostgres) {
            eventos.sort(porFecha);
        }
        // Precio y relevancia necesitan el orden global antes de recortar.
        if (paginacion != null && !paginarEnPostgres) {
            int inicio = Math.min(paginacion.desplazamiento(), eventos.size());
            int fin = (int) Math.min((long) inicio + paginacion.tamano(), eventos.size());
            eventos = eventos.subList(inicio, fin);
        }
        List<EventoBusquedaDTO> resultado = new ArrayList<>();
        for (EventoEntity evento : eventos) {
            resultado.add(new EventoBusquedaDTO(evento, precios.get(evento.getId())));
        }
        return resultado;
    }

    private String escaparLike(String valor) {
        return valor.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    private String limpiar(String valor) {
        return valor == null || valor.isBlank() ? null : valor.trim();
    }

    private LocalDate leerFecha(String valor, String campo) {
        if (limpiar(valor) == null) {
            return null;
        }
        try {
            return LocalDate.parse(valor.trim());
        } catch (DateTimeParseException e) {
            throw new IllegalArgumentException(campo + " debe tener formato yyyy-MM-dd");
        }
    }

    private List<String> idsEventosPorParticipante(String nombre) {
        List<ParticipanteEntity> participantes = participanteRepository.findByNombreContainingIgnoreCase(nombre);
        if (participantes.isEmpty()) {
            return List.of();
        }
        List<String> ids = participantes.stream().map(ParticipanteEntity::getId).toList();
        return eventoParticipanteRepository.findByIdParticipanteIn(ids).stream()
                .map(EventoParticipanteEntity::getIdEvento).distinct().toList();
    }

    private Map<String, BigDecimal> obtenerPreciosMinimos(List<String> idsEventos) {
        Map<String, BigDecimal> respuesta = restTemplate.exchange(
                URL_LUGAR + "/lugares/interno/eventos/precios-minimos",
                HttpMethod.POST, new HttpEntity<>(idsEventos),
                new ParameterizedTypeReference<Map<String, BigDecimal>>() { }).getBody();
        if (respuesta == null) {
            throw new IllegalStateException("Lugar no devolvio los precios de los eventos");
        }
        return respuesta;
    }

    private Map<String, List<String>> nombresParticipantesPorEvento(List<String> idsEventos) {
        List<EventoParticipanteEntity> relaciones = eventoParticipanteRepository.findByIdEventoIn(idsEventos);
        Set<String> idsParticipantes = new LinkedHashSet<>();
        for (EventoParticipanteEntity relacion : relaciones) {
            idsParticipantes.add(relacion.getIdParticipante());
        }
        Map<String, String> nombrePorId = new HashMap<>();
        participanteRepository.findAllById(idsParticipantes)
                .forEach(p -> nombrePorId.put(p.getId(), p.getNombre()));
        Map<String, List<String>> nombresPorEvento = new HashMap<>();
        for (EventoParticipanteEntity relacion : relaciones) {
            String nombre = nombrePorId.get(relacion.getIdParticipante());
            if (nombre != null) {
                nombresPorEvento.computeIfAbsent(relacion.getIdEvento(), k -> new ArrayList<>()).add(nombre);
            }
        }
        return nombresPorEvento;
    }

    // Relevancia sencilla y determinista, pesa mas el titulo que la descripcion
    private int puntajeRelevancia(EventoEntity evento, String texto, List<String> participantes) {
        String buscado = texto.toLowerCase(Locale.ROOT);
        int puntos = 0;
        if (contiene(evento.getNombre(), buscado)) puntos += 5;
        if (contiene(evento.getOrganizador(), buscado)) puntos += 3;
        if (contiene(evento.getTipo(), buscado)) puntos += 2;
        if (contiene(evento.getDescripcion(), buscado)) puntos += 1;
        if (participantes != null) {
            for (String nombre : participantes) {
                if (contiene(nombre, buscado)) {
                    puntos += 4;
                    break;
                }
            }
        }
        return puntos;
    }

    private boolean contiene(String valor, String buscado) {
        return valor != null && valor.toLowerCase(Locale.ROOT).contains(buscado);
    }

}