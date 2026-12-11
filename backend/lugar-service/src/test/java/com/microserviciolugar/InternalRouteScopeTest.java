package com.microserviciolugar;

import com.microserviciolugar.config.SecurityConfig;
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
        "ticketya.internal.evento-lugar.key=synthetic-EVENTO_LUGAR",
        "ticketya.internal.ticket-lugar.key=synthetic-TICKET_LUGAR"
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
                "/lugares/interno/eventos/{id}/configuracion",
                "/lugares/interno/eventos/precios-minimos",
                "/lugares/interno/sectores/{id}/precio",
                "/lugares/interno/reportes/eventos/{id}/sectores",
                "/lugares/interno/reservas/validar",
                "/lugares/interno/sectores/generales/reservas/validar",
                "/lugares/asiento/confirmar",
                "/lugares/interno/sectores/generales/confirmar",
                "/lugares/interno/asientos/{id}/liberar-venta",
                "/lugares/interno/sectores/generales/{id}/liberar-venta",
                "/lugares/reservas/{id}",
                "/lugares/sectores/generales/reservas/{id}"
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
            "EVENTO_LUGAR,GET,/lugares/interno/eventos/evento-1/configuracion",
            "EVENTO_LUGAR,POST,/lugares/interno/eventos/precios-minimos",
            "TICKET_LUGAR,GET,/lugares/interno/sectores/11/precio",
            "TICKET_LUGAR,GET,/lugares/interno/reportes/eventos/evento-1/sectores",
            "TICKET_LUGAR,POST,/lugares/interno/reservas/validar",
            "TICKET_LUGAR,POST,/lugares/interno/sectores/generales/reservas/validar",
            "TICKET_LUGAR,POST,/lugares/asiento/confirmar",
            "TICKET_LUGAR,POST,/lugares/interno/sectores/generales/confirmar",
            "TICKET_LUGAR,POST,/lugares/interno/asientos/11/liberar-venta",
            "TICKET_LUGAR,POST,/lugares/interno/sectores/generales/11/liberar-venta",
            "TICKET_LUGAR,DELETE,/lugares/reservas/11",
            "TICKET_LUGAR,DELETE,/lugares/sectores/generales/reservas/11"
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
