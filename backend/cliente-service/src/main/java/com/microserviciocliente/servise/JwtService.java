package com.microserviciocliente.servise;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.ticketya.security.JwtPolicy;
import com.ticketya.security.JwtPublicKey;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.security.interfaces.RSAPrivateKey;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Date;

@Service
public class JwtService {
    private final RSAPrivateKey clave;
    private final String keyId;

    public JwtService(@Value("${ticketya.jwt.private-key-file}") String privateFile,
                      @Value("${ticketya.jwt.public-key-file}") String publicFile) {
        var publicKey = JwtPublicKey.load(publicFile);
        clave = JwtPrivateKey.load(privateFile, publicKey);
        keyId = JwtPublicKey.keyId(publicKey);
    }

    public String generarToken(String idUsuario, String rol) {
        if (!JwtPolicy.validSubject(idUsuario) || !JwtPolicy.validRole(rol)) {
            throw new IllegalArgumentException("Identidad o rol JWT invalido");
        }
        Instant ahora = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .issuer(JwtPolicy.ISSUER)
                .audience(JwtPolicy.AUDIENCE)
                .subject(idUsuario)
                .claim("roles", rol)
                .issueTime(Date.from(ahora))
                .expirationTime(Date.from(ahora.plus(JwtPolicy.LIFETIME)))
                .build();

        SignedJWT jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256)
                .type(JOSEObjectType.JWT).keyID(keyId).build(), claims);
        try {
            jwt.sign(new RSASSASigner(clave));
            return jwt.serialize();
        } catch (JOSEException e) {
            throw new IllegalStateException("No se pudo firmar el JWT", e);
        }
    }
}
