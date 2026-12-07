package com.microserviciocliente.servise;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.util.Date;

@Service
public class JwtService {
    private final byte[] clave;

    public JwtService(@Value("${ticketya.jwt.secret}") String secret) {
        if (secret.getBytes(StandardCharsets.UTF_8).length < 32) {
            throw new IllegalArgumentException("TICKETYA_JWT_SECRET debe tener al menos 32 bytes");
        }
        clave = secret.getBytes(StandardCharsets.UTF_8);
    }

    public String generarToken(String idUsuario, String rol) {
        Date ahora = new Date();
        JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .issuer("ticketya")
                .subject(idUsuario)
                .claim("roles", rol)
                .issueTime(ahora)
                .expirationTime(new Date(ahora.getTime() + 3600000))
                .build();

        SignedJWT jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.HS256), claims);
        try {
            jwt.sign(new MACSigner(clave));
            return jwt.serialize();
        } catch (JOSEException e) {
            throw new IllegalStateException("No se pudo firmar el JWT", e);
        }
    }
}
