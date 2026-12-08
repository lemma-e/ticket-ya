package com.ticketya.security;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPairGenerator;
import java.util.Base64;

import static org.junit.jupiter.api.Assertions.*;

class JwtPublicKeyTest {
    @TempDir Path directory;

    @Test
    void loadsValidPublicKey() {
        var keys = JwtTestKeys.current();
        assertEquals(keys.publicKey(), JwtPublicKey.load(keys.publicFile()));
        assertEquals(keys.kid(), JwtPublicKey.keyId(JwtPublicKey.load(keys.publicFile())));
    }

    @Test
    void rejectsMissingPublicKey() {
        assertThrows(IllegalStateException.class, () -> JwtPublicKey.load(directory.resolve("missing.pem").toString()));
    }

    @Test
    void rejectsMalformedPublicKey() throws Exception {
        Path path = Files.writeString(directory.resolve("malformed.pem"), "not a key");
        assertThrows(IllegalStateException.class, () -> JwtPublicKey.load(path.toString()));
    }

    @Test
    void rejectsPrivateKeyAsPublicKey() {
        assertThrows(IllegalStateException.class, () -> JwtPublicKey.load(JwtTestKeys.current().privateFile()));
    }

    @Test
    void rejectsWeakRsaPublicKey() throws Exception {
        var generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(1024);
        var pair = generator.generateKeyPair();
        String content = "-----BEGIN PUBLIC KEY-----\n"
                + Base64.getEncoder().encodeToString(pair.getPublic().getEncoded())
                + "\n-----END PUBLIC KEY-----\n";
        Path path = Files.writeString(directory.resolve("weak.pem"), content);
        assertThrows(IllegalStateException.class, () -> JwtPublicKey.load(path.toString()));
    }

    @Test
    void rejectsBlankConfiguration() {
        assertThrows(IllegalStateException.class, () -> JwtPublicKey.load(""));
    }
}
