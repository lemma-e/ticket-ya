package com.ticketya.security;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;

public final class JwtPublicKey {
    private JwtPublicKey() {}

    public static RSAPublicKey load(String file) {
        try {
            if (file == null || file.isBlank()) throw new IllegalArgumentException();
            Path path = Path.of(file);
            if (!Files.isRegularFile(path) || Files.size(path) > 32768) {
                throw new IllegalArgumentException();
            }
            String pem = Files.readString(path, StandardCharsets.US_ASCII).strip();
            String begin = "-----BEGIN PUBLIC KEY-----";
            String end = "-----END PUBLIC KEY-----";
            if (!pem.startsWith(begin) || !pem.endsWith(end)) throw new IllegalArgumentException();
            byte[] der = Base64.getDecoder().decode(
                    pem.substring(begin.length(), pem.length() - end.length()).replaceAll("\\s", ""));
            var key = KeyFactory.getInstance("RSA").generatePublic(new X509EncodedKeySpec(der));
            if (!(key instanceof RSAPublicKey rsa) || rsa.getModulus().bitLength() < 2048) {
                throw new IllegalArgumentException();
            }
            return rsa;
        } catch (IOException | GeneralSecurityException | RuntimeException e) {
            // Do not expose key material or file contents in startup errors.
            throw new IllegalStateException("JWT public key file missing or invalid (RSA, X.509 PEM, >= 2048 bits)");
        }
    }

    public static String keyId(RSAPublicKey key) {
        try {
            return Base64.getUrlEncoder().withoutPadding().encodeToString(
                    MessageDigest.getInstance("SHA-256").digest(key.getEncoded()));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }
}
