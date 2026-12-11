package com.microserviciolugar;

import com.ticketya.security.JwtTestKeys;
import com.microserviciolugar.config.SecurityConfig;
import com.microserviciolugar.controller.ReservaGeneralController;
import com.microserviciolugar.security.InternoAuth;
import com.microserviciolugar.service.ReservaGeneralService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(ReservaGeneralController.class)
@Import({SecurityConfig.class, InternoAuth.class})
@TestPropertySource(properties = {
        "ticketya.internal.ticket-lugar.key=clave-interna-prueba-2026"
})
class CancelacionReservaSecurityTest {

    @org.springframework.test.context.DynamicPropertySource
    static void jwtKeyFiles(org.springframework.test.context.DynamicPropertyRegistry registry) {
        JwtTestKeys.publicProperty(registry);
    }

    @Autowired private MockMvc mockMvc;
    @MockitoBean private ReservaGeneralService reservaGeneralService;

    @Test
    void ticketPuedeCancelarReservaConClaveInternaSinJwt() throws Exception {
        mockMvc.perform(delete("/lugares/sectores/generales/reservas/13")
                        .param("idSector", "11")
                        .param("idCliente", "cliente-test")
                        .header("X-TicketYa-Internal", "clave-interna-prueba-2026"))
                .andExpect(status().isOk());

        verify(reservaGeneralService).cancelar(11L, 13L, "cliente-test");
    }

    @Test
    void noPermiteCancelarReservaSinAutenticacion() throws Exception {
        mockMvc.perform(delete("/lugares/sectores/generales/reservas/13")
                        .param("idSector", "11")
                        .param("idCliente", "cliente-test"))
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(reservaGeneralService);
    }

    @Test
    void noPermiteCancelarReservaConClaveIncorrecta() throws Exception {
        mockMvc.perform(delete("/lugares/sectores/generales/reservas/13")
                        .param("idSector", "11")
                        .param("idCliente", "cliente-test")
                        .header("X-TicketYa-Internal", "clave-incorrecta"))
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(reservaGeneralService);
    }
}
