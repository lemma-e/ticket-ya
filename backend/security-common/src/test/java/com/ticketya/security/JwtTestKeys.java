package com.ticketya.security;

import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import org.springframework.test.context.DynamicPropertyRegistry;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.util.Base64;

/** Ephemeral synthetic keys. This class is distributed only as a test JAR. */
public final class JwtTestKeys {
    private static final KeyMaterial CURRENT = generate();
    private static final KeyMaterial OTHER = generate();

    private JwtTestKeys() {}

    public static KeyMaterial current() { return CURRENT; }
    public static KeyMaterial other() { return OTHER; }

    public static void publicProperty(DynamicPropertyRegistry registry) {
        registry.add("ticketya.jwt.public-key-file", CURRENT::publicFile);
    }

    public static void issuerProperties(DynamicPropertyRegistry registry) {
        publicProperty(registry);
        registry.add("ticketya.jwt.private-key-file", CURRENT::privateFile);
    }

    public record KeyMaterial(RSAPublicKey publicKey, RSAPrivateKey privateKey,
                              String publicFile, String privateFile) {
        public String kid() { return JwtPublicKey.keyId(publicKey); }

        public String sign(JWTClaimsSet claims) throws Exception {
            return sign(claims, JWSAlgorithm.RS256, kid(), JOSEObjectType.JWT);
        }

        public String sign(JWTClaimsSet claims, JWSAlgorithm algorithm, String kid, JOSEObjectType type)
                throws Exception {
            var header = new JWSHeader.Builder(algorithm).keyID(kid).type(type).build();
            SignedJWT jwt = new SignedJWT(header, claims);
            jwt.sign(new RSASSASigner(privateKey));
            return jwt.serialize();
        }
    }

    private static KeyMaterial generate() {
        try {
            var generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            var pair = generator.generateKeyPair();
            Path directory = Files.createTempDirectory("ticketya-jwt-test-");
            directory.toFile().deleteOnExit();
            Path pub = directory.resolve("public.pem");
            Path priv = directory.resolve("private.pem");
            pub.toFile().deleteOnExit();
            priv.toFile().deleteOnExit();
            Files.writeString(pub, pem("PUBLIC KEY", pair.getPublic().getEncoded()), StandardCharsets.US_ASCII);
            Files.writeString(priv, pem("PRIVATE KEY", pair.getPrivate().getEncoded()), StandardCharsets.US_ASCII);
            return new KeyMaterial((RSAPublicKey) pair.getPublic(), (RSAPrivateKey) pair.getPrivate(),
                    pub.toString(), priv.toString());
        } catch (Exception e) {
            throw new IllegalStateException("Could not generate synthetic JWT test keys", e);
        }
    }

    private static String pem(String type, byte[] der) {
        return "-----BEGIN " + type + "-----\n"
                + Base64.getMimeEncoder(64, new byte[]{'\n'}).encodeToString(der)
                + "\n-----END " + type + "-----\n";
    }
}
