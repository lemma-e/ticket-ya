import com.microserviciocliente.controller.ClienteController;
import com.microserviciocliente.dto.LoginRequest;
import com.microserviciocliente.entity.ClienteEntity;
import com.microserviciocliente.repository.ClienteRepository;
import com.microserviciocliente.servise.JwtService;
import com.microserviciocliente.servise.LoginProtectionUnavailableException;
import com.microserviciocliente.servise.LoginRateLimitedException;
import com.microserviciocliente.servise.LoginService;
import com.microserviciocliente.servise.RedisLoginAttemptLimiter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.http.ResponseEntity;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

// Synthetic credentials only. No running Redis, PostgreSQL, MongoDB or real keys.
class PrivilegedCredentialRedTest {
    enum Rol {
        ADMINISTRADOR("admin-prueba", "idAdmin", "claveAdmin"),
        ORGANIZADOR("organizador-prueba", "idOrganizador", "claveOrganizador"),
        PERSONAL_ACCESO("acceso-prueba", "idAcceso", "claveAcceso");

        final String id;
        final String idField;
        final String passwordField;

        Rol(String id, String idField, String passwordField) {
            this.id = id;
            this.idField = idField;
            this.passwordField = passwordField;
        }
    }

    private static final String PASSWORD = "credencial-privilegiada-sintetica";
    private static final String WRONG = "credencial-incorrecta-sintetica";
    private static final String CUSTOMER_PASSWORD = "cliente-clave-sintetica";
    private static final BCryptPasswordEncoder FIXTURE_ENCODER = new BCryptPasswordEncoder(10);
    private static final String PRIVILEGED_HASH = FIXTURE_ENCODER.encode(PASSWORD);
    private static final String CUSTOMER_HASH = FIXTURE_ENCODER.encode(CUSTOMER_PASSWORD);

    private ClienteRepository clientes;
    private BCryptPasswordEncoder encoder;
    private JwtService jwt;
    private RedisLoginAttemptLimiter limiter;
    private LoginService service;
    private ClienteController controller;

    @BeforeEach
    void configurar() {
        clientes = mock(ClienteRepository.class);
        encoder = spy(new BCryptPasswordEncoder(10));
        jwt = mock(JwtService.class);
        limiter = mock(RedisLoginAttemptLimiter.class);
        when(clientes.findById(anyString())).thenReturn(Optional.empty());
        when(jwt.generarToken(anyString(), anyString())).thenReturn("jwt-sintetico");
        service = new LoginService(clientes, encoder, jwt, limiter);
        for (Rol rol : Rol.values()) {
            ReflectionTestUtils.setField(service, rol.idField, rol.id);
            configurarCredencial(rol, "");
        }
        controller = new ClienteController();
        ReflectionTestUtils.setField(controller, "loginService", service);
        clearInvocations(clientes, encoder, jwt, limiter);
    }

    private void configurarCredencial(Rol rol, String almacenada) {
        // Tests target existing private configuration fields; adapt wiring, not assertions, in GREEN.
        ReflectionTestUtils.setField(service, rol.passwordField, almacenada);
    }

    private ResponseEntity<?> login(String id, String password) {
        return controller.login(new LoginRequest(id, password));
    }

    private void denegado(ResponseEntity<?> response) {
        assertEquals(401, response.getStatusCode().value());
        assertEquals("Usuario o contrase\u00f1a incorrectos", response.getBody());
        assertEquals("no-store", response.getHeaders().getCacheControl());
        verifyNoInteractions(jwt);
    }

    private void autorizado(ResponseEntity<?> response, String id, String role) {
        assertEquals(200, response.getStatusCode().value());
        assertEquals("no-store", response.getHeaders().getCacheControl());
        assertEquals(Map.of("token", "jwt-sintetico", "idUsuario", id, "rol", role), response.getBody());
        verify(jwt).generarToken(id, role);
    }

    @ParameterizedTest
    @EnumSource(Rol.class)
    void aceptaClaveOriginalContraHashBCrypt(Rol rol) {
        configurarCredencial(rol, PRIVILEGED_HASH);
        autorizado(login(rol.id, PASSWORD), rol.id, rol.name());
        verify(encoder).matches(PASSWORD, PRIVILEGED_HASH);
        verify(limiter).acquire(rol.id);
        verifyNoInteractions(clientes);
    }

    @ParameterizedTest
    @EnumSource(Rol.class)
    void rechazaCredencialConfiguradaEnTextoPlano(Rol rol) {
        configurarCredencial(rol, PASSWORD);
        denegado(login(rol.id, PASSWORD));
    }

    @ParameterizedTest
    @EnumSource(Rol.class)
    void hashAlmacenadoNoEsUnaContrasenaValida(Rol rol) {
        configurarCredencial(rol, PRIVILEGED_HASH);
        denegado(login(rol.id, PRIVILEGED_HASH));
    }

    @ParameterizedTest
    @EnumSource(Rol.class)
    void rechazaHashMalformadoAunqueCoincidaLiteralmente(Rol rol) {
        String invalido = "$2a$10$hash-incompleto-sintetico";
        configurarCredencial(rol, invalido);
        denegado(login(rol.id, invalido));
    }

    @ParameterizedTest
    @EnumSource(Rol.class)
    void rechazaClaveIncorrecta(Rol rol) {
        configurarCredencial(rol, PRIVILEGED_HASH);
        denegado(login(rol.id, WRONG));
    }

    @ParameterizedTest
    @EnumSource(Rol.class)
    void credencialVaciaNoHabilitaAcceso(Rol rol) {
        configurarCredencial(rol, "");
        denegado(login(rol.id, PASSWORD));
    }

    private void configurarCliente() {
        ClienteEntity cliente = new ClienteEntity();
        cliente.setPasswordHash(CUSTOMER_HASH);
        when(clientes.findById("cliente-prueba")).thenReturn(Optional.of(cliente));
    }

    @Test
    void clienteConHashValidoConservaContrato() {
        configurarCliente();
        autorizado(login("cliente-prueba", CUSTOMER_PASSWORD), "cliente-prueba", "CLIENTE");
        verify(encoder).matches(CUSTOMER_PASSWORD, CUSTOMER_HASH);
        verify(limiter).acquire("cliente-prueba");
    }

    @Test
    void clienteConClaveIncorrectaSigueDenegado() {
        configurarCliente();
        denegado(login("cliente-prueba", WRONG));
    }

    @Test
    void cuotaAgotadaImpideConsultarCredencialesYEmitirJwt() {
        configurarCredencial(Rol.ADMINISTRADOR, PRIVILEGED_HASH);
        doThrow(new LoginRateLimitedException(30)).when(limiter).acquire(Rol.ADMINISTRADOR.id);
        ResponseEntity<?> response = login(Rol.ADMINISTRADOR.id, PASSWORD);
        assertEquals(429, response.getStatusCode().value());
        assertEquals("30", response.getHeaders().getFirst("Retry-After"));
        assertEquals("no-store", response.getHeaders().getCacheControl());
        verifyNoInteractions(clientes, encoder, jwt);
    }

    @Test
    void limitadorNoDisponibleImpideConsultarCredencialesYEmitirJwt() {
        configurarCredencial(Rol.ADMINISTRADOR, PRIVILEGED_HASH);
        doThrow(new LoginProtectionUnavailableException()).when(limiter).acquire(Rol.ADMINISTRADOR.id);
        ResponseEntity<?> response = login(Rol.ADMINISTRADOR.id, PASSWORD);
        assertEquals(503, response.getStatusCode().value());
        assertEquals("no-store", response.getHeaders().getCacheControl());
        verifyNoInteractions(clientes, encoder, jwt);
    }
}
