package com.microserviciocliente.client;

import com.microserviciocliente.dto.EventoEntityDTO;
import com.microserviciocliente.dto.LugarEntityDTO;
import com.microserviciocliente.dto.ParticipanteEntityDTO;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import com.ticketya.http.HttpClientFactory;
import java.util.List;

@Service
public class ApiService {

    private final RestClient restClientEvento;
    private final RestClient restClientLugar;

    public ApiService(
            RestClient.Builder builder,
            @Value("${microservices.eventos.url}") String urlEvento,
            @Value("${microservices.lugar.url}") String urlLugar,
            @Value("${ticketya.http.connect-timeout-ms:2000}") int connectTimeout,
            @Value("${ticketya.http.read-timeout-ms:5000}") int readTimeout) {

        RestClient.Builder configurado = builder.clone()
                .requestFactory(HttpClientFactory.requestFactory(
                        connectTimeout, readTimeout))
                .requestInterceptor(HttpClientFactory.traceInterceptor());

        this.restClientEvento = configurado.clone()
                .baseUrl(urlEvento).build();
        this.restClientLugar = configurado.clone()
                .baseUrl(urlLugar).build();
    }

    // Busca los eventos publicados con su precio desde el servicio Evento
    public List<EventoEntityDTO> buscarEventos() {
        return restClientEvento.get()
                .uri("/evento/buscar")
                .retrieve()
                .body(new ParameterizedTypeReference<List<EventoEntityDTO>>() {});
    }

    // El filtro por participante ya existe en Evento
    public List<EventoEntityDTO> buscarPorParticipante(String nombre) {
        return restClientEvento.get()
                .uri(uri -> uri.path("/evento/buscar")
                        .queryParam("participante", nombre)
                        .build())
                .retrieve()
                .body(new ParameterizedTypeReference<List<EventoEntityDTO>>() {});
    }

    public List<ParticipanteEntityDTO> listarParticipantes() {
        return restClientEvento.get()
                .uri("/evento/participantes")
                .retrieve()
                .body(new ParameterizedTypeReference<List<ParticipanteEntityDTO>>() {});
    }

    public List<LugarEntityDTO> listarLugares() {
        return restClientLugar.get()
                .uri("/lugares")
                .retrieve()
                .body(new ParameterizedTypeReference<List<LugarEntityDTO>>() {});
    }
}
