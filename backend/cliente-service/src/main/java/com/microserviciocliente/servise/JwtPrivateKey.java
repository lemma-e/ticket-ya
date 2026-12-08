package com.microserviciocliente.servise;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.Signature;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.Base64;

/** Private key loading belongs exclusively to the issuer. */
final class JwtPrivateKey {
    private JwtPrivateKey() {}

    static RSAPrivateKey load(String file, RSAPublicKey publicKey) {
        try {
            if (file == null || file.isBlank()) throw new IllegalArgumentException();
            Path path = Path.of(file);
            if (!Files.isRegularFile(path) || Files.size(path) > 32768) {
                throw new IllegalArgumentException();
            }
            String pem = Files.readString(path, StandardCharsets.US_ASCII).strip();
            String begin = "-----BEGIN PRIVATE KEY-----";
            String end = "-----END PRIVATE KEY-----";
            if (!pem.startsWith(begin) || !pem.endsWith(end)) throw new IllegalArgumentException();
            byte[] der = Base64.getDecoder().decode(
                    pem.substring(begin.length(), pem.length() - end.length()).replaceAll("\\s", ""));
            var key = KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(der));
            if (!(key instanceof RSAPrivateKey rsa) || !rsa.getModulus().equals(publicKey.getModulus())) {
                throw new IllegalArgumentException();
            }
            // Check that a mismatched or malformed private key fails at startup.
            byte[] challenge = "ticketya-key-pair-check".getBytes(StandardCharsets.US_ASCII);
            Signature signature = Signature.getInstance("SHA256withRSA");
            signature.initSign(rsa);
            signature.update(challenge);
            byte[] proof = signature.sign();
            signature.initVerify(publicKey);
            signature.update(challenge);
            if (!signature.verify(proof)) throw new IllegalArgumentException();
            return rsa;
        } catch (IOException | GeneralSecurityException | RuntimeException e) {
            throw new IllegalStateException("JWT private key file missing, invalid or does not match public key");
        }
    }
}
