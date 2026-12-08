import com.microserviciocliente.config.SecurityConfig;
import com.ticketya.security.JwtTestKeys;
import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.PlainJWT;
import com.nimbusds.jwt.SignedJWT;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtException;

import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.function.BiConsumer;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

// Exercise the production decoder without starting a server or a database.
// Valid RS256 signatures isolate claim validation; legacy HS256 is rejected separately.
class JwtClaimsPolicyRedTest {
    private static final JwtTestKeys.KeyMaterial CLAVE = JwtTestKeys.current();
    private static final JwtTestKeys.KeyMaterial OTRA_CLAVE = JwtTestKeys.other();
    private static final String EMISOR = "ticketya";
    private static final String AUDIENCIA = "ticketya-api";
    private static final String USUARIO = "security-test-user";

    private final org.springframework.security.oauth2.jwt.JwtDecoder decoder = new SecurityConfig().jwtDecoder(CLAVE.publicFile());

    @ParameterizedTest
    @ValueSource(strings = {"CLIENTE", "ORGANIZADOR", "ADMINISTRADOR", "PERSONAL_ACCESO"})
    void aceptaTokenValidoConCadaRol(String rol) throws Exception {
        String token = firmar(claims(ahora()).claim("roles", rol).build(), CLAVE, JWSAlgorithm.RS256);
        Jwt jwt = decodificar(token);

        assertEquals(USUARIO, jwt.getSubject());
        assertEquals(List.of(AUDIENCIA), jwt.getAudience());
        assertEquals(rol, jwt.getClaimAsString("roles"));
    }

    @Test
    void aceptaTokenConNotBeforePasado() throws Exception {
        Instant ahora = ahora();
        String token = firmar(claims(ahora).notBeforeTime(fecha(ahora.minusSeconds(120))).build(),
                CLAVE, JWSAlgorithm.RS256);
        assertEquals(USUARIO, decodificar(token).getSubject());
    }

    static Stream<Arguments> claimsInvalidos() {
        return Stream.of(
                caso("audiencia ausente", (c, t) -> c.claim("aud", null)),
                caso("audiencia incorrecta", (c, t) -> c.audience("otra-api")),
                caso("expiracion ausente", (c, t) -> c.claim("exp", null)),
                caso("subject ausente", (c, t) -> c.claim("sub", null)),
                caso("subject vacio", (c, t) -> c.subject("")),
                caso("subject en blanco", (c, t) -> c.subject("   ")),
                caso("rol ausente", (c, t) -> c.claim("roles", null)),
                caso("rol desconocido", (c, t) -> c.claim("roles", "SUPERADMIN")),
                caso("rol vacio", (c, t) -> c.claim("roles", "")),
                caso("rol numerico", (c, t) -> c.claim("roles", 7)),
                caso("rol en lista", (c, t) -> c.claim("roles", List.of("CLIENTE"))),
                caso("roles multiples en un string", (c, t) -> c.claim("roles", "CLIENTE ADMINISTRADOR")),
                caso("iat ausente", (c, t) -> c.claim("iat", null)),
                caso("iat futuro", (c, t) -> c.issueTime(fecha(t.plusSeconds(300)))),
                caso("vida mayor a una hora", (c, t) -> c.expirationTime(fecha(t.plusSeconds(7200)))),
                caso("emisor ausente", (c, t) -> c.claim("iss", null)),
                caso("emisor incorrecto", (c, t) -> c.issuer("otro-emisor")),
                caso("token vencido", (c, t) -> c.issueTime(fecha(t.minusSeconds(1800)))
                        .expirationTime(fecha(t.minusSeconds(180)))),
                caso("nbf futuro", (c, t) -> c.notBeforeTime(fecha(t.plusSeconds(300))))
        );
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("claimsInvalidos")
    void rechazaClaimInvalido(String caso, BiConsumer<JWTClaimsSet.Builder, Instant> cambio) throws Exception {
        Instant ahora = ahora();
        JWTClaimsSet.Builder builder = claims(ahora);
        cambio.accept(builder, ahora);
        String token = firmar(builder.build(), CLAVE, JWSAlgorithm.RS256);

        assertThrows(JwtException.class, () -> decodificar(token),
                "El decoder no debe aceptar: " + caso);
    }

    @Test
    void rechazaFirmaDeOtraClave() throws Exception {
        String token = OTRA_CLAVE.sign(claims(ahora()).build(), JWSAlgorithm.RS256,
                CLAVE.kid(), JOSEObjectType.JWT);
        assertThrows(JwtException.class, () -> decodificar(token));
    }

    @Test
    void rechazaAlgoritmoNoPermitido() throws Exception {
        String token = firmar(claims(ahora()).build(), CLAVE, JWSAlgorithm.RS384);
        assertThrows(JwtException.class, () -> decodificar(token));
    }

    @Test
    void rechazaTokenSinFirma() {
        String token = new PlainJWT(claims(ahora()).build()).serialize();
        assertThrows(JwtException.class, () -> decodificar(token));
    }

    @Test
    void rechazaPayloadManipulado() throws Exception {
        Instant ahora = ahora();
        String[] original = firmar(claims(ahora).build(), CLAVE, JWSAlgorithm.RS256).split("\\.");
        String[] alterado = firmar(claims(ahora).claim("roles", "ADMINISTRADOR").build(),
                CLAVE, JWSAlgorithm.RS256).split("\\.");
        String token = original[0] + "." + alterado[1] + "." + original[2];

        assertThrows(JwtException.class, () -> decodificar(token));
    }

    @Test
    void rechazaTokenMalformado() {
        assertThrows(JwtException.class, () -> decodificar("token-sintetico-invalido"));
    }

    @Test
    void emisorIncluyeAudienciaDelSistema() throws Exception {
        String token = new com.microserviciocliente.servise.JwtService(CLAVE.privateFile(), CLAVE.publicFile())
                .generarToken(USUARIO, "CLIENTE");

        // Inspect a token actually generated by the production issuer.
        assertEquals(List.of(AUDIENCIA), SignedJWT.parse(token).getJWTClaimsSet().getAudience());
    }

    @Test
    void emisorConservaIdentidadRolYDuracion() {
        String token = new com.microserviciocliente.servise.JwtService(CLAVE.privateFile(), CLAVE.publicFile())
                .generarToken(USUARIO, "ORGANIZADOR");
        Jwt jwt = decodificar(token);

        assertEquals(EMISOR, jwt.getClaimAsString("iss"));
        assertEquals(USUARIO, jwt.getSubject());
        assertEquals("ORGANIZADOR", jwt.getClaimAsString("roles"));
        assertEquals(Duration.ofHours(1), Duration.between(jwt.getIssuedAt(), jwt.getExpiresAt()));
    }

    @Test
    void rechazaTokenHs256Legado() throws Exception {
        SignedJWT jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.HS256)
                .type(JOSEObjectType.JWT).keyID(CLAVE.kid()).build(), claims(ahora()).build());
        jwt.sign(new MACSigner(nuevaClave().getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        assertThrows(JwtException.class, () -> decodificar(jwt.serialize()));
    }

    @Test
    void rechazaKidIncorrectoAunqueLaFirmaSeaValida() throws Exception {
        String token = CLAVE.sign(claims(ahora()).build(), JWSAlgorithm.RS256,
                "incorrecto", JOSEObjectType.JWT);
        assertThrows(JwtException.class, () -> decodificar(token));
    }

    @Test
    void rechazaTipoAusenteAunqueLaFirmaSeaValida() throws Exception {
        String token = CLAVE.sign(claims(ahora()).build(), JWSAlgorithm.RS256, CLAVE.kid(), null);
        assertThrows(JwtException.class, () -> decodificar(token));
    }

    @Test
    void rechazaAudienciaMultiple() throws Exception {
        String token = CLAVE.sign(claims(ahora()).audience(List.of(AUDIENCIA, "otra-api")).build());
        assertThrows(JwtException.class, () -> decodificar(token));
    }

    @Test
    void aceptaVidaDeUnaHora() throws Exception {
        Instant ahora = ahora();
        String token = CLAVE.sign(claims(ahora).expirationTime(fecha(ahora.plusSeconds(3600))).build());
        assertEquals(USUARIO, decodificar(token).getSubject());
    }

    private Jwt decodificar(String token) {
        return decoder.decode(token);
    }

    private static Arguments caso(String nombre, BiConsumer<JWTClaimsSet.Builder, Instant> cambio) {
        return Arguments.of(nombre, cambio);
    }

    private static JWTClaimsSet.Builder claims(Instant ahora) {
        return new JWTClaimsSet.Builder()
                .issuer(EMISOR)
                .audience(AUDIENCIA)
                .subject(USUARIO)
                .claim("roles", "CLIENTE")
                .issueTime(fecha(ahora))
                .expirationTime(fecha(ahora.plusSeconds(600)));
    }

    private static String firmar(JWTClaimsSet claims, JwtTestKeys.KeyMaterial clave, JWSAlgorithm algoritmo) throws Exception {
        return clave.sign(claims, algoritmo, clave.kid(), JOSEObjectType.JWT);
    }

    private static Instant ahora() {
        return Instant.now().truncatedTo(ChronoUnit.SECONDS);
    }

    private static Date fecha(Instant instante) {
        return Date.from(instante);
    }

    private static String nuevaClave() {
        byte[] bytes = new byte[48];
        new SecureRandom().nextBytes(bytes);
        return Base64.getEncoder().encodeToString(bytes);
    }
}
