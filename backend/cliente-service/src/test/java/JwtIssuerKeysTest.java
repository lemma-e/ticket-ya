import com.microserviciocliente.servise.JwtService;
import com.ticketya.security.JwtTestKeys;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class JwtIssuerKeysTest {
    @TempDir Path directory;

    @Test
    void rejectsMissingPrivateKey() {
        assertThrows(IllegalStateException.class, () -> new JwtService(
                directory.resolve("missing.pem").toString(), JwtTestKeys.current().publicFile()));
    }

    @Test
    void rejectsMalformedPrivateKey() throws Exception {
        Path path = Files.writeString(directory.resolve("malformed.pem"), "not a key");
        assertThrows(IllegalStateException.class,
                () -> new JwtService(path.toString(), JwtTestKeys.current().publicFile()));
    }

    @Test
    void rejectsMismatchedKeyPair() {
        assertThrows(IllegalStateException.class, () -> new JwtService(
                JwtTestKeys.other().privateFile(), JwtTestKeys.current().publicFile()));
    }

    @Test
    void rejectsMissingPublicKey() {
        assertThrows(IllegalStateException.class, () -> new JwtService(
                JwtTestKeys.current().privateFile(), directory.resolve("missing.pem").toString()));
    }

    @Test
    void refusesToIssueInvalidIdentityOrRole() {
        var keys = JwtTestKeys.current();
        var issuer = new JwtService(keys.privateFile(), keys.publicFile());
        assertThrows(IllegalArgumentException.class, () -> issuer.generarToken(" ", "CLIENTE"));
        assertThrows(IllegalArgumentException.class, () -> issuer.generarToken("cliente", "SUPERADMIN"));
    }
}
