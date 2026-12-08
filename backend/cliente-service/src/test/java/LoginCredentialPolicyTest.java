import com.microserviciocliente.entity.ClienteEntity;
import com.microserviciocliente.servise.RedisLoginAttemptLimiter;
import com.microserviciocliente.servise.LoginProtectionUnavailableException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.ResponseEntity;

import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class LoginCredentialPolicyTest extends LoginAbuseFixture {
    private RedisLoginAttemptLimiter limiter;

    @BeforeEach
    void configurar() {
        limiter = mock(RedisLoginAttemptLimiter.class);
        super.configurar(limiter);
    }

    // Verifies the expensive operation structurally instead of flaky millisecond thresholds.
    @ParameterizedTest
    @ValueSource(strings = {"cliente-prueba", "desconocido-prueba", "legacy-prueba",
            "admin-prueba", "organizador-prueba", "acceso-prueba"})
    void cadaIdentidadConClaveIncorrectaEjecutaUnaVerificacionDeHash(String id) {
        assertUnauthorized(login(id, WRONG));
        verify(encoder, times(1)).matches(eq(WRONG), anyString());
        verifyNoInteractions(jwt);
    }

    @ParameterizedTest
    @ValueSource(strings = {"desconocido-prueba", "legacy-prueba"})
    void hashFicticioNuncaAutorizaUnaIdentidadSinCredenciales(String id) {
        when(encoder.matches(eq(WRONG), anyString())).thenReturn(true);
        assertUnauthorized(login(id, WRONG));
        verifyNoInteractions(jwt);
    }

    @ParameterizedTest
    @CsvSource({"cliente-prueba, cliente-clave-sintetica, CLIENTE",
            "admin-prueba, admin-clave-sintetica, ADMINISTRADOR",
            "organizador-prueba, organizador-clave-sintetica, ORGANIZADOR",
            "acceso-prueba, acceso-clave-sintetica, PERSONAL_ACCESO"})
    void credencialesLegitimasConservanContratoYRol(String id, String password, String role) {
        ResponseEntity<?> response = login(id, password);
        assertEquals(200, response.getStatusCode().value());
        assertEquals("no-store", response.getHeaders().getCacheControl());
        verify(encoder, times(1)).matches(eq(password), anyString());
        assertEquals(Map.of("token", "jwt-sintetico", "idUsuario", id, "rol", role), response.getBody());
        verify(jwt).generarToken(id, role);
    }

    @Test
    void hashMalformadoNoAutorizaYRealizaTrabajoFicticio() {
        ClienteEntity cliente = new ClienteEntity();
        cliente.setPasswordHash("hash-no-valido");
        when(clientes.findById("malformado-prueba")).thenReturn(Optional.of(cliente));
        when(encoder.matches(eq(WRONG), anyString())).thenReturn(true);
        assertUnauthorized(login("malformado-prueba", WRONG));
        verify(encoder).matches(WRONG, "hash-ficticio-sintetico");
        verifyNoInteractions(jwt);
    }

    @Test
    void claveClienteDeMasDe72BytesNoSeTruncaNiAutoriza() {
        String larga = "é".repeat(37);
        when(encoder.matches(any(CharSequence.class), anyString())).thenReturn(true);
        assertUnauthorized(login("cliente-prueba", larga));
        verify(encoder).matches("ticketya-length-check", "hash-ficticio-sintetico");
        verifyNoInteractions(jwt);
    }

    @Test
    void falloDelLimitadorDevuelve503SinConsultarCredenciales() {
        doThrow(new LoginProtectionUnavailableException()).when(limiter).acquire("cliente-prueba");
        ResponseEntity<?> response = login("cliente-prueba", CUSTOMER_PASSWORD);
        assertEquals(503, response.getStatusCode().value());
        assertEquals("Inicio de sesion temporalmente no disponible", response.getBody());
        assertEquals("no-store", response.getHeaders().getCacheControl());
        verifyNoInteractions(clientes, encoder, jwt);
    }

    @Test
    void datosVaciosNoEjecutanTrabajoDeAutenticacion() {
        assertUnauthorized(login("", WRONG));
        assertUnauthorized(login("cliente-prueba", null));
        verifyNoInteractions(limiter, clientes, encoder, jwt);
    }
}
