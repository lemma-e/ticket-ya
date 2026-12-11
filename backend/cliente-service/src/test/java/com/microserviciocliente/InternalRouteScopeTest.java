package com.microserviciocliente;

import com.microserviciocliente.config.SecurityConfig;
import com.ticketya.security.InternalLink;
import com.ticketya.security.JwtTestKeys;
import jakarta.servlet.Filter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.junit.jupiter.web.SpringJUnitWebConfig;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringJUnitWebConfig(classes = InternalRouteScopeTest.Config.class)
@TestPropertySource(properties = {
        "ticketya.internal.evento-cliente.key=synthetic-EVENTO_CLIENTE",
        "ticketya.internal.ticket-cliente.key=synthetic-TICKET_CLIENTE"
})
class InternalRouteScopeTest {
    @TestConfiguration(proxyBeanMethods = false)
    @EnableWebMvc
    @Import({SecurityConfig.class, Probe.class})
    static class Config {}

    // Real filter chain; inert endpoint probes only. Existing controller tests remain in place.
    @TestComponent
    @RestController
    static class Probe {
        @RequestMapping({
                "/clientes/interno/notificaciones/publicacion",
                "/clientes/interno/notificaciones/compra",
                "/clientes/interno/notificaciones/cambio",
                "/clientes/interno/notificaciones/cancelacion"
        })
        public String authorized() { return "ok"; }
    }

    @DynamicPropertySource
    static void jwtKeys(DynamicPropertyRegistry registry) { JwtTestKeys.publicProperty(registry); }

    @Autowired WebApplicationContext context;
    private MockMvc mvc;

    @BeforeEach
    void setup() {
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(context.getBean("springSecurityFilterChain", Filter.class)).build();
    }

    @ParameterizedTest
    @CsvSource({
            "EVENTO_CLIENTE,POST,/clientes/interno/notificaciones/publicacion",
            "TICKET_CLIENTE,POST,/clientes/interno/notificaciones/compra",
            "TICKET_CLIENTE,POST,/clientes/interno/notificaciones/cambio",
            "TICKET_CLIENTE,POST,/clientes/interno/notificaciones/cancelacion"
    })
    void onlyCorrectDirectionAndMethodPassFilter(InternalLink allowed, String method, String path) throws Exception {
        String key = "synthetic-" + allowed.name();
        HttpMethod verb = HttpMethod.valueOf(method);
        mvc.perform(request(verb, path).header(InternalLink.HEADER, key)).andExpect(status().isOk());
        mvc.perform(request(verb, path)).andExpect(status().isUnauthorized());
        mvc.perform(request(verb, path).header(InternalLink.HEADER, "synthetic-old-global")).andExpect(status().isUnauthorized());
        mvc.perform(request(verb, path).header(InternalLink.HEADER, key, key)).andExpect(status().isUnauthorized());
        for (InternalLink other : InternalLink.values()) {
            if (other != allowed) {
                mvc.perform(request(verb, path).header(InternalLink.HEADER, "synthetic-" + other.name()))
                        .andExpect(status().isUnauthorized());
            }
        }
        mvc.perform(request(HttpMethod.PATCH, path).header(InternalLink.HEADER, key)).andExpect(status().isUnauthorized());
        mvc.perform(request(verb, path + "/extra").header(InternalLink.HEADER, key)).andExpect(status().isUnauthorized());
    }
}
