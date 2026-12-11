import com.microserviciocliente.entity.ClienteEntity;
import com.microserviciocliente.repository.ClienteRepository;
import com.microserviciocliente.servise.JwtService;
import com.microserviciocliente.servise.LoginService;
import com.microserviciocliente.servise.RedisLoginAttemptLimiter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.support.PropertySourcesPlaceholderConfigurer;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.io.support.ResourcePropertySource;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

import java.io.IOException;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class PrivilegedCredentialPolicyTest {
    private static final String PASSWORD = "clave-privilegiada-sintetica";
    private static final String HASH = new BCryptPasswordEncoder(10).encode(PASSWORD);
    private ClienteRepository clientes;
    private BCryptPasswordEncoder encoder;
    private JwtService jwt;
    private RedisLoginAttemptLimiter limiter;
    private LoginService login;

    @BeforeEach
    void setup() {
        clientes = mock(ClienteRepository.class);
        encoder = spy(new BCryptPasswordEncoder(10));
        jwt = mock(JwtService.class);
        limiter = mock(RedisLoginAttemptLimiter.class);
        when(jwt.generarToken(anyString(), anyString())).thenReturn("jwt-sintetico");
        login = new LoginService(clientes, encoder, jwt, limiter);
        clearInvocations(encoder);
    }

    private void cuenta(String suffix, String id, String hash) {
        ReflectionTestUtils.setField(login, "id" + suffix, id);
        ReflectionTestUtils.setField(login, "clave" + suffix, hash);
    }

    @ParameterizedTest
    @ValueSource(strings = {"Admin", "Organizador", "Acceso"})
    void masDe72BytesNoSeTruncan(String suffix) {
        String limite = "é".repeat(36);
        String hash = new BCryptPasswordEncoder(10).encode(limite);
        cuenta(suffix, "reservado", hash);
        assertThrows(IllegalArgumentException.class, () -> login.ingresar("reservado", limite + "x"));
        verify(encoder, times(1)).matches(eq("ticketya-length-check"), anyString());
        verifyNoInteractions(clientes, jwt);
    }

    @ParameterizedTest
    @ValueSource(strings = {"Admin", "Organizador", "Acceso"})
    void idPrivilegiadoSinHashNoCaeEnCliente(String suffix) {
        cuenta(suffix, "reservado", "");
        ClienteEntity cliente = new ClienteEntity();
        cliente.setPasswordHash(HASH);
        when(clientes.findById("reservado")).thenReturn(Optional.of(cliente));
        assertThrows(IllegalArgumentException.class, () -> login.ingresar("reservado", PASSWORD));
        verify(encoder, times(1)).matches(eq(PASSWORD), anyString());
        verifyNoInteractions(clientes, jwt);
    }

    @Test
    void idsPrivilegiadosDuplicadosDenieganTodosLosRoles() {
        cuenta("Admin", "duplicado", HASH);
        cuenta("Organizador", "duplicado", HASH);
        assertThrows(IllegalArgumentException.class, () -> login.ingresar("duplicado", PASSWORD));
        verify(encoder, times(1)).matches(eq(PASSWORD), anyString());
        verifyNoInteractions(clientes, jwt);
    }

    @ParameterizedTest
    @ValueSource(strings = {"04", "09", "13", "31"})
    void costeFueraDePoliticaNoEjecutaHashConfigurado(String coste) {
        String invalido = HASH.substring(0, 4) + coste + HASH.substring(6);
        cuenta("Admin", "reservado", invalido);
        assertThrows(IllegalArgumentException.class, () -> login.ingresar("reservado", PASSWORD));
        verify(encoder, never()).matches(any(), eq(invalido));
        verify(encoder, times(1)).matches(eq(PASSWORD), anyString());
        verifyNoInteractions(clientes, jwt);
    }

    @Test
    void formatoNoCanonicoNoEjecutaHashConfigurado() {
        // BCrypt's final salt character has unused bits; B is not canonical.
        String invalido = HASH.substring(0, 28) + "B" + HASH.substring(29);
        cuenta("Admin", "reservado", invalido);
        assertThrows(IllegalArgumentException.class, () -> login.ingresar("reservado", PASSWORD));
        verify(encoder, never()).matches(any(), eq(invalido));
        verify(encoder, times(1)).matches(eq(PASSWORD), anyString());
        verifyNoInteractions(clientes, jwt);
    }

    private AnnotationConfigApplicationContext contexto(String hash) throws IOException {
        var ctx = new AnnotationConfigApplicationContext();
        ctx.getEnvironment().getPropertySources().addFirst(new MapPropertySource("synthetic", Map.of(
                "TICKETYA_ADMIN_ID", "admin-prueba", "TICKETYA_ADMIN_PASSWORD_HASH", hash,
                "TICKETYA_ORGANIZADOR_ID", "organizador-prueba", "TICKETYA_ORGANIZADOR_PASSWORD_HASH", hash,
                "TICKETYA_ACCESO_ID", "acceso-prueba", "TICKETYA_ACCESO_PASSWORD_HASH", hash,
                "TICKETYA_ADMIN_PASSWORD", PASSWORD, "TICKETYA_ORGANIZADOR_PASSWORD", PASSWORD,
                "TICKETYA_ACCESO_PASSWORD", PASSWORD)));
        ctx.getEnvironment().getPropertySources().addLast(new ResourcePropertySource("classpath:application.properties"));
        ctx.registerBean(PropertySourcesPlaceholderConfigurer.class);
        ctx.registerBean(ClienteRepository.class, () -> clientes);
        ctx.registerBean(PasswordEncoder.class, () -> encoder);
        ctx.registerBean(JwtService.class, () -> jwt);
        ctx.registerBean(RedisLoginAttemptLimiter.class, () -> limiter);
        ctx.register(LoginService.class);
        ctx.refresh();
        return ctx;
    }

    @Test
    void propiedadesVersionadasRecibenHashesSinPerderLosDolares() throws IOException {
        try (var ctx = contexto(HASH)) {
            var service = ctx.getBean(LoginService.class);
            assertEquals("ADMINISTRADOR", service.ingresar("admin-prueba", PASSWORD).get("rol"));
            assertEquals("ORGANIZADOR", service.ingresar("organizador-prueba", PASSWORD).get("rol"));
            assertEquals("PERSONAL_ACCESO", service.ingresar("acceso-prueba", PASSWORD).get("rol"));
            verifyNoInteractions(clientes);
        }
    }

    @Test
    void variablesAntiguasEnTextoPlanoNoSonFallback() throws IOException {
        try (var ctx = contexto("")) {
            var service = ctx.getBean(LoginService.class);
            for (String id : new String[]{"admin-prueba", "organizador-prueba", "acceso-prueba"}) {
                assertThrows(IllegalArgumentException.class, () -> service.ingresar(id, PASSWORD));
            }
            verifyNoInteractions(clientes, jwt);
        }
    }
}
