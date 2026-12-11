package com.microserviciolugar;

import com.ticketya.security.JwtTestKeys;
import com.microserviciolugar.config.SecurityConfig;
import com.microserviciolugar.controller.ReservaGeneralController;
import com.microserviciolugar.security.InternoAuth;
import com.microserviciolugar.service.ReservaGeneralService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;

@WebMvcTest(ReservaGeneralController.class)
@Import({SecurityConfig.class, InternoAuth.class})
@TestPropertySource(properties = {
        "ticketya.internal.key=" + InternalCancellationScopeRedTest.LEGACY,
        "ticketya.internal.ticket-lugar.key=" + InternalCancellationScopeRedTest.TICKET,
        "ticketya.internal.evento-lugar.key=" + InternalCancellationScopeRedTest.EVENTO
})
class InternalCancellationScopeRedTest {
    static final String LEGACY = "synthetic-s0311-retired-shared-key";
    static final String TICKET = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";
    static final String EVENTO = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb";

    @DynamicPropertySource
    static void jwtKeyFiles(DynamicPropertyRegistry registry) {
        JwtTestKeys.publicProperty(registry);
    }

    @Autowired private MockMvc mvc;
    @MockitoBean private ReservaGeneralService reservaGeneralService;

    @Test
    void oldSharedKeyMustNotCancelReservation() throws Exception {
        denied(LEGACY);
    }

    @Test
    void ticketKeyCanCancelReservation() throws Exception {
        assertEquals(200, cancel(TICKET), "S03-11: authorized directional credential");
        verify(reservaGeneralService).cancelar(11L, 13L, "cliente-test");
    }

    @Test
    void eventKeyCannotCancelReservation() throws Exception {
        denied(EVENTO);
    }

    @Test
    void incorrectKeyCannotCancelReservation() throws Exception {
        denied("synthetic-wrong-key");
    }

    @Test
    void missingKeyCannotCancelReservation() throws Exception {
        denied(null);
    }

    private void denied(String key) throws Exception {
        assertEquals(401, cancel(key), "S03-11: unauthorized cancellation");
        verifyNoInteractions(reservaGeneralService);
    }

    private int cancel(String key) throws Exception {
        var request = delete("/lugares/sectores/generales/reservas/13")
                .param("idSector", "11")
                .param("idCliente", "cliente-test");
        if (key != null) request.header("X-TicketYa-Internal", key);
        return mvc.perform(request).andReturn().getResponse().getStatus();
    }
}
