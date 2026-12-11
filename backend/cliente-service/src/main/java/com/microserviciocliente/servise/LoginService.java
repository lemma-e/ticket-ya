package com.microserviciocliente.servise;

import com.microserviciocliente.entity.ClienteEntity;
import com.microserviciocliente.repository.ClienteRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

@Service
public class LoginService {
    private final ClienteRepository clientes;
    private final PasswordEncoder encoder;
    private final JwtService jwt;
    private final RedisLoginAttemptLimiter limiter;
    private final String dummyHash;
    private static final Pattern BCRYPT = Pattern.compile(
            "\\A\\$2[ayb]?\\$(0[4-9]|[12][0-9]|3[01])\\$[./A-Za-z0-9]{53}\\z");

    // Privileged hashes are provisioned by the operator; bound their verification cost.
    private static final Pattern PRIVILEGED_BCRYPT = Pattern.compile(
            "\\A\\$2[aby]\\$1[012]\\$[./A-Za-z0-9]{21}[.Oeu][./A-Za-z0-9]{30}[.CGKOSWaeimquy26]\\z");

    private record CredencialPrivilegiada(String id, String hash, String rol) {}

    @Value("${ticketya.auth.admin.id:}") private String idAdmin;
    @Value("${ticketya.auth.admin.password-hash:}") private String claveAdmin;
    @Value("${ticketya.auth.organizador.id:}") private String idOrganizador;
    @Value("${ticketya.auth.organizador.password-hash:}") private String claveOrganizador;
    @Value("${ticketya.auth.acceso.id:}") private String idAcceso;
    @Value("${ticketya.auth.acceso.password-hash:}") private String claveAcceso;

    public LoginService(ClienteRepository clientes, PasswordEncoder encoder, JwtService jwt,
                        RedisLoginAttemptLimiter limiter) {
        this.clientes = clientes;
        this.encoder = encoder;
        this.jwt = jwt;
        this.limiter = limiter;
        // One dummy hash per process, generated with the same encoder as new customers.
        this.dummyHash = encoder.encode(UUID.randomUUID().toString());
    }

    // El rol se decide en el servidor, no lo puede elegir el cliente
    public Map<String, String> ingresar(String id, String password) {
        if (id == null || id.isBlank() || password == null || password.isBlank()) {
            throw new IllegalArgumentException("Usuario o contraseña incorrectos");
        }
        limiter.acquire(id);
        // Resolve identity before checking credentials. Configured privileged IDs are
        // reserved, even when their hash is absent; duplicate IDs fail closed.
        var privilegiadas = List.of(
                new CredencialPrivilegiada(idAdmin, claveAdmin, "ADMINISTRADOR"),
                new CredencialPrivilegiada(idOrganizador, claveOrganizador, "ORGANIZADOR"),
                new CredencialPrivilegiada(idAcceso, claveAcceso, "PERSONAL_ACCESO"))
                .stream().filter(c -> id.equals(c.id())).toList();
        boolean privilegiado = !privilegiadas.isEmpty();
        String rol = null;
        String almacenado = null;
        if (privilegiadas.size() == 1) {
            var credencial = privilegiadas.get(0);
            rol = credencial.rol();
            almacenado = credencial.hash();
        } else if (!privilegiado) {
            ClienteEntity cliente = clientes.findById(id).orElse(null);
            almacenado = cliente == null ? null : cliente.getPasswordHash();
            rol = "CLIENTE";
        }
        // Exactly one BCrypt verification per admitted credential check, real or dummy.
        boolean dentroDeLimite = password.getBytes(StandardCharsets.UTF_8).length <= 72;
        boolean hashReal = dentroDeLimite && almacenado != null
                && (privilegiado ? PRIVILEGED_BCRYPT : BCRYPT).matcher(almacenado).matches();
        boolean coincideHash = encoder.matches(dentroDeLimite ? password : "ticketya-length-check",
                hashReal ? almacenado : dummyHash);
        if (rol == null || !hashReal || !coincideHash || (privilegiado && password.equals(almacenado))) {
            throw new IllegalArgumentException("Usuario o contraseña incorrectos");
        }
        return Map.of("token", jwt.generarToken(id, rol), "idUsuario", id, "rol", rol);
    }
}
