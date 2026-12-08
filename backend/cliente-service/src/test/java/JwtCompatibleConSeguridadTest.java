import com.ticketya.security.JwtTestKeys;
import com.microserviciocliente.config.SecurityConfig;
import com.microserviciocliente.servise.JwtService;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.server.resource.authentication.JwtGrantedAuthoritiesConverter;

import java.time.Duration;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

// Verifica firma, emisor y rol con el decoder real usado por Spring Security
class JwtCompatibleConSeguridadTest {
    private static final JwtTestKeys.KeyMaterial KEYS = JwtTestKeys.current();
    private static final JwtTestKeys.KeyMaterial OTHER_KEYS = JwtTestKeys.other();

    @Test
    void jwtGeneradoEsAceptadoPorElDecoderYConservaRol() {
        String token = new JwtService(KEYS.privateFile(), KEYS.publicFile()).generarToken("cliente-1", "CLIENTE");
        JwtDecoder decoder = new SecurityConfig().jwtDecoder(KEYS.publicFile());
        Jwt jwt = decoder.decode(token);

        assertEquals("cliente-1", jwt.getSubject());
        assertEquals("ticketya", jwt.getClaimAsString("iss"));
        assertEquals("CLIENTE", jwt.getClaimAsString("roles"));
        assertNotNull(jwt.getExpiresAt());
        assertNotNull(jwt.getIssuedAt());
        assertEquals("RS256", jwt.getHeaders().get("alg"));
        assertEquals(KEYS.kid(), jwt.getHeaders().get("kid"));
        assertEquals("JWT", jwt.getHeaders().get("typ"));
        assertEquals(java.util.List.of("ticketya-api"), jwt.getAudience());
        assertEquals(Duration.ofHours(1), Duration.between(jwt.getIssuedAt(), jwt.getExpiresAt()));
        assertInstanceOf(String.class, jwt.getClaims().get("roles"));

        JwtGrantedAuthoritiesConverter converter = new JwtGrantedAuthoritiesConverter();
        converter.setAuthoritiesClaimName("roles");
        converter.setAuthorityPrefix("ROLE_");
        Set<String> permisos = converter.convert(jwt).stream()
                .map(GrantedAuthority::getAuthority)
                .collect(Collectors.toSet());
        assertTrue(permisos.contains("ROLE_CLIENTE"));
        assertFalse(permisos.contains("ROLE_ADMINISTRADOR"));
    }

    @Test
    void jwtFirmadoConOtraClaveEsRechazado() {
        String token = new JwtService(KEYS.privateFile(), KEYS.publicFile()).generarToken("cliente-1", "CLIENTE");
        JwtDecoder decoder = new SecurityConfig().jwtDecoder(OTHER_KEYS.publicFile());
        assertThrows(JwtException.class, () -> decoder.decode(token));
    }
}
