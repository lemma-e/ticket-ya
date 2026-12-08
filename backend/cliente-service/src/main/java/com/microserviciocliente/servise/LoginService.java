package com.microserviciocliente.servise;

import com.microserviciocliente.entity.ClienteEntity;
import com.microserviciocliente.repository.ClienteRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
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

    @Value("${ticketya.auth.admin.id:}") private String idAdmin;
    @Value("${ticketya.auth.admin.password:}") private String claveAdmin;
    @Value("${ticketya.auth.organizador.id:}") private String idOrganizador;
    @Value("${ticketya.auth.organizador.password:}") private String claveOrganizador;
    @Value("${ticketya.auth.acceso.id:}") private String idAcceso;
    @Value("${ticketya.auth.acceso.password:}") private String claveAcceso;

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
        String rol = null;
        if (coincide(id, password, idAdmin, claveAdmin)) rol = "ADMINISTRADOR";
        else if (coincide(id, password, idOrganizador, claveOrganizador)) rol = "ORGANIZADOR";
        else if (coincide(id, password, idAcceso, claveAcceso)) rol = "PERSONAL_ACCESO";
        ClienteEntity cliente = rol == null ? clientes.findById(id).orElse(null) : null;
        String almacenado = cliente == null ? null : cliente.getPasswordHash();
        // BCrypt has a 72-byte input boundary. Never truncate a customer password.
        boolean dentroDeLimite = password.getBytes(StandardCharsets.UTF_8).length <= 72;
        boolean hashReal = dentroDeLimite && almacenado != null && BCRYPT.matcher(almacenado).matches();
        boolean coincideHash = encoder.matches(dentroDeLimite ? password : "ticketya-length-check",
                hashReal ? almacenado : dummyHash);
        // Matching the dummy hash must never authenticate a missing or legacy account.
        if (rol == null && hashReal && coincideHash) rol = "CLIENTE";
        if (rol == null) throw new IllegalArgumentException("Usuario o contraseña incorrectos");
        return Map.of("token", jwt.generarToken(id, rol), "idUsuario", id, "rol", rol);
    }

    private boolean coincide(String id, String password, String configurado, String clave) {
        if (configurado == null || configurado.isBlank() || clave == null || clave.isBlank()) return false;
        return MessageDigest.isEqual(id.getBytes(StandardCharsets.UTF_8), configurado.getBytes(StandardCharsets.UTF_8))
                && MessageDigest.isEqual(password.getBytes(StandardCharsets.UTF_8), clave.getBytes(StandardCharsets.UTF_8));
    }
}
