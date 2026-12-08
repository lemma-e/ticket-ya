import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.KeyPairGenerator;
import java.util.Base64;

/** Run with a JDK from the repository root; never overwrite existing keys. */
class GenerateJwtKeys {
    public static void main(String[] args) throws Exception {
        if (args.length != 1) throw new IllegalArgumentException("Usage: java GenerateJwtKeys.java <new-key-directory>");
        Path repository = Path.of("").toRealPath();
        Path requested = Path.of(args[0]).toAbsolutePath().normalize();
        Path directory = requested.getParent().toRealPath().resolve(requested.getFileName());
        if (directory.startsWith(repository) || Files.exists(directory)) {
            throw new IllegalArgumentException("Use a new directory outside the repository");
        }
        boolean posix = Files.getFileStore(directory.getParent()).supportsFileAttributeView("posix");
        if (posix) {
            Files.createDirectory(directory, PosixFilePermissions.asFileAttribute(
                    PosixFilePermissions.fromString("rwx------")));
        } else {
            Files.createDirectory(directory);
        }

        var generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(3072);
        var keys = generator.generateKeyPair();
        Path privateFile = directory.resolve("jwt-private.pem");
        Path publicFile = directory.resolve("jwt-public.pem");
        if (posix) {
            Files.createFile(privateFile, PosixFilePermissions.asFileAttribute(
                    PosixFilePermissions.fromString("rw-------")));
            Files.writeString(privateFile, pem("PRIVATE KEY", keys.getPrivate().getEncoded()),
                    StandardCharsets.US_ASCII, StandardOpenOption.WRITE);
        } else {
            Files.writeString(privateFile, pem("PRIVATE KEY", keys.getPrivate().getEncoded()),
                    StandardCharsets.US_ASCII, StandardOpenOption.CREATE_NEW);
        }
        Files.writeString(publicFile, pem("PUBLIC KEY", keys.getPublic().getEncoded()),
                StandardCharsets.US_ASCII, StandardOpenOption.CREATE_NEW);
        System.out.println("RSA key pair generated. Protect the key directory; never commit or print the private key.");
    }

    private static String pem(String type, byte[] der) {
        return "-----BEGIN " + type + "-----\n"
                + Base64.getMimeEncoder(64, new byte[]{'\n'}).encodeToString(der)
                + "\n-----END " + type + "-----\n";
    }
}
