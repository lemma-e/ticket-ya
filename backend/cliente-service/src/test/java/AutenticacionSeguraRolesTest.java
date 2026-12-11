import com.ticketya.security.JwtTestKeys;
import com.microserviciocliente.entity.ClienteEntity;
import com.microserviciocliente.repository.ClienteRepository;
import com.microserviciocliente.servise.JwtService;
import com.microserviciocliente.servise.LoginService;
import com.microserviciocliente.servise.RedisLoginAttemptLimiter;
import com.microserviciocliente.config.SecurityConfig;
import org.springframework.security.oauth2.jwt.Jwt;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

// El rol nunca se recibe del usuario; se decide segun sus credenciales
class AutenticacionSeguraRolesTest {
    private static final JwtTestKeys.KeyMaterial KEYS = JwtTestKeys.current();
    private ClienteRepository clientes;
    private BCryptPasswordEncoder encoder;
    private LoginService login;

    @BeforeEach
    void configurar() {
        clientes = mock(ClienteRepository.class);
        encoder = new BCryptPasswordEncoder();
        login = new LoginService(clientes, encoder, new JwtService(KEYS.privateFile(), KEYS.publicFile()),
                mock(RedisLoginAttemptLimiter.class));
        ReflectionTestUtils.setField(login, "idAdmin", "admin-test");
        ReflectionTestUtils.setField(login, "claveAdmin", encoder.encode("clave-admin-correcta"));
        ReflectionTestUtils.setField(login, "idOrganizador", "organizador-test");
        ReflectionTestUtils.setField(login, "claveOrganizador", encoder.encode("clave-organizador-correcta"));
        ReflectionTestUtils.setField(login, "idAcceso", "personal-test");
        ReflectionTestUtils.setField(login, "claveAcceso", encoder.encode("clave-personal-correcta"));
    }

    private Jwt claims(String token) {
        return new SecurityConfig().jwtDecoder(KEYS.publicFile()).decode(token);
    }

    @Test
    void administradorConClaveCorrectaRecibeRolYEmisorValidos() {
        Map<String, String> respuesta = login.ingresar("admin-test", "clave-admin-correcta");
        Jwt jwt = claims(respuesta.get("token"));
        assertEquals("ADMINISTRADOR", respuesta.get("rol"));
        assertEquals("admin-test", jwt.getSubject());
        assertEquals("ADMINISTRADOR", jwt.getClaimAsString("roles"));
        assertEquals("ticketya", jwt.getClaimAsString("iss"));
        assertNotNull(jwt.getExpiresAt());
    }

    @Test
    void passwordIncorrectoNoPermiteHacersePasarPorAdministrador() {
        when(clientes.findById("admin-test")).thenReturn(Optional.empty());
        assertThrows(IllegalArgumentException.class,
                () -> login.ingresar("admin-test", "clave-invalida"));
    }

    @Test
    void clienteNormalNoObtieneRolAdministrador() {
        ClienteEntity cliente = new ClienteEntity();
        cliente.setId("cliente-test");
        cliente.setPasswordHash(encoder.encode("clave-cliente-correcta"));
        when(clientes.findById("cliente-test")).thenReturn(Optional.of(cliente));
        Map<String, String> respuesta = login.ingresar("cliente-test", "clave-cliente-correcta");
        assertEquals("CLIENTE", respuesta.get("rol"));
        assertEquals("CLIENTE", claims(respuesta.get("token")).getClaimAsString("roles"));
    }

    @Test
    void organizadorYPersonalRecibenSoloSuRolConfigurado() {
        assertEquals("ORGANIZADOR", login.ingresar("organizador-test", "clave-organizador-correcta").get("rol"));
        assertEquals("PERSONAL_ACCESO", login.ingresar("personal-test", "clave-personal-correcta").get("rol"));
    }

    @Test
    void usuarioSinPasswordNoPuedeIngresar() {
        assertThrows(IllegalArgumentException.class, () -> login.ingresar("admin-test", null));
        assertThrows(IllegalArgumentException.class, () -> login.ingresar("", "algo"));
    }
}
