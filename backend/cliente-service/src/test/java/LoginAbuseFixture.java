import com.microserviciocliente.controller.ClienteController;
import com.microserviciocliente.dto.LoginRequest;
import com.microserviciocliente.entity.ClienteEntity;
import com.microserviciocliente.repository.ClienteRepository;
import com.microserviciocliente.servise.JwtService;
import com.microserviciocliente.servise.LoginService;
import com.microserviciocliente.servise.RedisLoginAttemptLimiter;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

// Shared synthetic controller fixture; only the integration suite uses real Redis.
abstract class LoginAbuseFixture {
    static final String WRONG = "clave-incorrecta-sintetica";
    static final String CUSTOMER_PASSWORD = "cliente-clave-sintetica";
    static final String CUSTOMER_HASH = "$2a$10$" + "A".repeat(53);
    private static final BCryptPasswordEncoder FIXTURE_ENCODER = new BCryptPasswordEncoder(10);
    private static final String ADMIN_HASH = FIXTURE_ENCODER.encode("admin-clave-sintetica");
    private static final String ORGANIZADOR_HASH = FIXTURE_ENCODER.encode("organizador-clave-sintetica");
    private static final String ACCESO_HASH = FIXTURE_ENCODER.encode("acceso-clave-sintetica");
    static final String GENERIC_ERROR = "Usuario o contraseña incorrectos";
    ClienteRepository clientes;
    PasswordEncoder encoder;
    JwtService jwt;
    ClienteController controller;

    void configurar(RedisLoginAttemptLimiter limiter) {
        clientes = mock(ClienteRepository.class);
        encoder = mock(PasswordEncoder.class);
        jwt = mock(JwtService.class);
        when(encoder.encode(any(CharSequence.class))).thenReturn("hash-ficticio-sintetico");
        when(encoder.matches(CUSTOMER_PASSWORD, CUSTOMER_HASH)).thenReturn(true);
        when(encoder.matches("admin-clave-sintetica", ADMIN_HASH)).thenReturn(true);
        when(encoder.matches("organizador-clave-sintetica", ORGANIZADOR_HASH)).thenReturn(true);
        when(encoder.matches("acceso-clave-sintetica", ACCESO_HASH)).thenReturn(true);
        when(jwt.generarToken(anyString(), anyString())).thenReturn("jwt-sintetico");
        when(clientes.findById(anyString())).thenReturn(Optional.empty());
        ClienteEntity cliente = new ClienteEntity();
        cliente.setPasswordHash(CUSTOMER_HASH);
        when(clientes.findById("cliente-prueba")).thenReturn(Optional.of(cliente));
        when(clientes.findById("legacy-prueba")).thenReturn(Optional.of(new ClienteEntity()));

        LoginService login = new LoginService(clientes, encoder, jwt, limiter);
        ReflectionTestUtils.setField(login, "idAdmin", "admin-prueba");
        ReflectionTestUtils.setField(login, "claveAdmin", ADMIN_HASH);
        ReflectionTestUtils.setField(login, "idOrganizador", "organizador-prueba");
        ReflectionTestUtils.setField(login, "claveOrganizador", ORGANIZADOR_HASH);
        ReflectionTestUtils.setField(login, "idAcceso", "acceso-prueba");
        ReflectionTestUtils.setField(login, "claveAcceso", ACCESO_HASH);
        controller = new ClienteController();
        ReflectionTestUtils.setField(controller, "loginService", login);
        clearInvocations(clientes, encoder, jwt);
    }

    ResponseEntity<?> login(String id, String password) {
        return controller.login(new LoginRequest(id, password));
    }

    void assertUnauthorized(ResponseEntity<?> response) {
        assertEquals(401, response.getStatusCode().value());
        assertEquals(GENERIC_ERROR, response.getBody());
        assertEquals("no-store", response.getHeaders().getCacheControl());
    }

    void assertLimited(ResponseEntity<?> response, long maxSeconds) {
        assertEquals(429, response.getStatusCode().value());
        assertEquals("no-store", response.getHeaders().getCacheControl());
        String retry = response.getHeaders().getFirst(HttpHeaders.RETRY_AFTER);
        assertNotNull(retry, "Retry-After is required");
        long seconds = Long.parseLong(retry);
        assertTrue(seconds >= 1 && seconds <= maxSeconds);
        verifyNoInteractions(clientes, encoder, jwt);
    }

}
