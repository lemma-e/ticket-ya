package com.microserviciocliente.tools;

import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import java.io.Console;
import java.nio.CharBuffer;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.Arrays;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/** Local operator tool; deliberately outside the production artifact. */
public final class PrivilegedPasswordProvisioner {
    private static final int MIN_CODE_POINTS = 15;
    private static final int MAX_UTF8_BYTES = 72;
    private static final Pattern HASH = Pattern.compile(
            "\\A\\$2[aby]\\$1[012]\\$[./A-Za-z0-9]{21}[.Oeu][./A-Za-z0-9]{30}[.CGKOSWaeimquy26]\\z");
    // Small, offline baseline, not a comprehensive breached-password corpus.
    private static final Set<String> BLOCKED = Set.of(
            "password", "12345678", "qwerty123", "admin123", "letmein", "changeme",
            "passwordpassword", "password12345678", "123456789012345", "1234567890123456",
            "qwertyuiopasdfgh", "qwertyuiopasdfghjkl", "abcdefghijklmnop", "adminadminadmin",
            "administrator123", "administrator1234", "changemechangeme", "letmeinletmeinletmein",
            "contraseñacontraseña", "contraseña123456", "ticketya-ticketya", "ticketya123456789",
            "ticketyaadmin123", "ticketyaorganizador", "ticketyapersonalacceso", "welcome123456789");

    enum Policy { ACCEPTED, INVALID_TEXT, TOO_SHORT, TOO_LONG, BLOCKED }
    enum Existing { ACCEPTED, NOT_VERIFIED, POLICY_REJECTED }

    private PrivilegedPasswordProvisioner() {}

    private static boolean validText(char[] password) {
        if (password == null || password.length == 0 || password.length > MAX_UTF8_BYTES) return false;
        if (!StandardCharsets.UTF_8.newEncoder().canEncode(CharBuffer.wrap(password))) return false;
        return CharBuffer.wrap(password).codePoints().noneMatch(Character::isISOControl);
    }

    static Policy evaluate(char[] password) {
        if (password == null || password.length == 0) return Policy.INVALID_TEXT;
        // Every UTF-16 code unit needs at least one UTF-8 byte in well-formed text.
        if (password.length > MAX_UTF8_BYTES) return Policy.TOO_LONG;
        if (!validText(password)) return Policy.INVALID_TEXT;
        String text = new String(password);
        if (text.isBlank()) return Policy.INVALID_TEXT;
        if (text.getBytes(StandardCharsets.UTF_8).length > MAX_UTF8_BYTES) return Policy.TOO_LONG;
        if (text.codePointCount(0, text.length()) < MIN_CODE_POINTS) return Policy.TOO_SHORT;
        // Only the blocklist comparison is folded; BCrypt receives the exact input.
        String comparison = Normalizer.normalize(text, Normalizer.Form.NFKC)
                .strip().toLowerCase(Locale.ROOT);
        if (BLOCKED.contains(comparison) || comparison.codePoints().distinct().count() <= 1) {
            return Policy.BLOCKED;
        }
        return Policy.ACCEPTED;
    }

    static String generate(char[] password, char[] confirmation) {
        if (evaluate(password) != Policy.ACCEPTED || !Arrays.equals(password, confirmation)) {
            throw new IllegalArgumentException("Password policy or confirmation rejected");
        }
        return new BCryptPasswordEncoder(10).encode(CharBuffer.wrap(password));
    }

    static Existing verifyExisting(char[] password, char[] configuredHash) {
        if (!validText(password) || configuredHash == null || configuredHash.length != 60) {
            return Existing.NOT_VERIFIED;
        }
        String hash = new String(configuredHash);
        if (!HASH.matcher(hash).matches()
                || new String(password).getBytes(StandardCharsets.UTF_8).length > MAX_UTF8_BYTES
                || !new BCryptPasswordEncoder().matches(CharBuffer.wrap(password), hash)) {
            return Existing.NOT_VERIFIED;
        }
        return evaluate(password) == Policy.ACCEPTED ? Existing.ACCEPTED : Existing.POLICY_REJECTED;
    }

    private static void wipe(char[] value) {
        if (value != null) Arrays.fill(value, '\0');
    }

    public static void main(String[] args) {
        Console console = System.console();
        if (console == null || args.length != 1 || !(args[0].equals("generate") || args[0].equals("verify-existing"))) {
            System.err.println("Use a real interactive terminal with mode generate or verify-existing; no secrets in arguments.");
            System.exit(2);
            return;
        }
        char[] password = null;
        char[] confirmation = null;
        int result = 1;
        try {
            if (args[0].equals("generate")) {
                password = console.readPassword("New privileged password: ");
                Policy policy = evaluate(password);
                if (policy != Policy.ACCEPTED) {
                    console.printf("REJECTED: %s%n", policy);
                } else {
                    confirmation = console.readPassword("Confirm password: ");
                    if (!Arrays.equals(password, confirmation)) {
                        console.printf("REJECTED: confirmation mismatch%n");
                    } else {
                        console.printf("Private BCrypt hash (do not share):%n%s%n", generate(password, confirmation));
                        result = 0;
                    }
                }
            } else {
                password = console.readPassword("Existing password: ");
                confirmation = console.readPassword("Configured BCrypt hash (without quotes): ");
                Existing status = verifyExisting(password, confirmation);
                console.printf("%s%n", status);
                if (status == Existing.ACCEPTED) result = 0;
            }
        } catch (RuntimeException ex) {
            // Do not print exception details or submitted data.
            System.err.println("Credential operation failed.");
        } finally {
            wipe(password);
            wipe(confirmation);
        }
        System.exit(result);
    }
}
