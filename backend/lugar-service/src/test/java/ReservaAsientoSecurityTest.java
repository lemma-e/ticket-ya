import com.ticketya.security.JwtTestKeys;
import com.microserviciolugar.config.SecurityConfig;
import com.microserviciolugar.controller.LugarController;
import com.microserviciolugar.entity.AsientoEntity;
import com.microserviciolugar.service.LugarService;
import com.microserviciolugar.LugarServiceApplication;
import org.springframework.test.context.ContextConfiguration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.context.annotation.Import;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.List;

import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(LugarController.class)
@ContextConfiguration(classes = LugarServiceApplication.class)
@Import(SecurityConfig.class)
@TestPropertySource(properties = {
        "ticketya.internal.ticket-lugar.key=clave-interna-prueba"
})
class ReservaAsientoSecurityTest {

    @org.springframework.test.context.DynamicPropertySource
    static void jwtKeyFiles(org.springframework.test.context.DynamicPropertyRegistry registry) {
        JwtTestKeys.publicProperty(registry);
    }

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private LugarService lugarService;

    @MockitoBean
    private JwtDecoder jwtDecoder;

    private static final String JSON =
            "{\"idAsiento\":1,\"idCliente\":\"cliente-1\"}";

    @ParameterizedTest
    @CsvSource({
            "cliente-1, CLIENTE, 200",
            "cliente-2, CLIENTE, 403",
            "admin, ADMINISTRADOR, 200"
    })
    void validaPropietarioYAdministrador(
            String usuario, String rol, int estado) throws Exception {

        Jwt jwt = Jwt.withTokenValue("token-prueba")
                .header("alg", "HS256")
                .claim("sub", usuario)
                .claim("roles", List.of(rol))
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(600))
                .build();

        when(jwtDecoder.decode("token-prueba")).thenReturn(jwt);

        if (estado == 200) {
            AsientoEntity asiento = new AsientoEntity();
            asiento.setId(1L);
            asiento.setEstado("RESERVADO");

            when(lugarService.reservarAsiento(1L, "cliente-1"))
                    .thenReturn(asiento);
        }

        mvc.perform(post("/lugares/reservar")
                        .header("Authorization", "Bearer token-prueba")
                        .contentType("application/json")
                        .content(JSON))
                .andExpect(status().is(estado));

        if (estado == 200) {
            verify(lugarService).reservarAsiento(1L, "cliente-1");
        } else {
            verifyNoInteractions(lugarService);
        }
    }

    @Test
    void rechazaSolicitudSinJwt() throws Exception {
        mvc.perform(post("/lugares/reservar")
                        .contentType("application/json")
                        .content(JSON))
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(lugarService);
    }
}