package com.microserviciocliente.tools;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import static org.junit.jupiter.api.Assertions.*;
import static com.microserviciocliente.tools.PrivilegedPasswordProvisioner.*;

class PrivilegedPasswordProvisionerTest {
    private static final String STRONG = "Synthetic-Only!42-example";
    private static char[] chars(String text) { return text.toCharArray(); }

    @Test void minimum14Rejected() { assertEquals(Policy.TOO_SHORT, evaluate(chars("a".repeat(14)))); }
    @Test void minimum15Accepted() { assertEquals(Policy.ACCEPTED, evaluate(chars("example-15chars"))); }
    @Test void byte72Accepted() { assertEquals(Policy.ACCEPTED, evaluate(chars("éà".repeat(18)))); }
    @Test void byte73Rejected() { assertEquals(Policy.TOO_LONG, evaluate(chars("éà".repeat(18) + "x"))); }
    @Test void supplementaryCharactersCountAsOne() {
        assertEquals(Policy.TOO_SHORT, evaluate(chars("\uD83D\uDE00\uD83D\uDE03".repeat(7))));
        assertEquals(Policy.ACCEPTED, evaluate(chars("\uD83D\uDE00\uD83D\uDE03".repeat(7) + "\uD83D\uDE04")));
    }
    @Test void asciiByteBoundary() {
        assertEquals(Policy.ACCEPTED, evaluate(chars("ab".repeat(36))));
        assertEquals(Policy.TOO_LONG, evaluate(chars("ab".repeat(36) + "x")));
    }
    @Test void blankOrNullRejected() {
        assertEquals(Policy.INVALID_TEXT, evaluate(null));
        assertEquals(Policy.INVALID_TEXT, evaluate(chars("")));
        assertEquals(Policy.INVALID_TEXT, evaluate(chars(" ".repeat(15))));
    }
    @Test void invalidUnicodeAndControlRejected() {
        assertEquals(Policy.INVALID_TEXT, evaluate(chars(STRONG + "\uD800")));
        assertEquals(Policy.INVALID_TEXT, evaluate(chars(STRONG + "\0")));
        assertEquals(Policy.INVALID_TEXT, evaluate(chars(STRONG + "\n")));
    }
    @ParameterizedTest
    @ValueSource(strings = {"passwordpassword", "PASSWORDPASSWORD", "  passwordpassword  ",
            "ｐａｓｓｗｏｒｄｐａｓｓｗｏｒｄ", "ticketya123456789", "123456789012345", "zzzzzzzzzzzzzzz"})
    void blockedVariants(String value) { assertEquals(Policy.BLOCKED, evaluate(chars(value))); }
    @Test void confirmationMismatchRejected() {
        assertThrows(IllegalArgumentException.class, () -> generate(chars(STRONG), chars(STRONG + "x")));
    }
    @Test void weakPasswordCannotGenerateHash() {
        assertThrows(IllegalArgumentException.class, () -> generate(chars("passwordpassword"), chars("passwordpassword")));
    }
    @Test void generatedHashIsSaltedAndCompatible() {
        String password = " " + STRONG + " ";
        String first = generate(chars(password), chars(password));
        String second = generate(chars(password), chars(password));
        assertTrue(first.startsWith("$2a$10$"));
        assertNotEquals(first, second);
        BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();
        assertTrue(encoder.matches(password, first));
        assertFalse(encoder.matches(STRONG, first));
        assertEquals(Existing.ACCEPTED, verifyExisting(chars(password), chars(first)));
    }
    @Test void existingWrongOrWeakPasswordDoesNotPass() {
        String hash = new BCryptPasswordEncoder(10).encode("weak-synthetic");
        assertEquals(Existing.POLICY_REJECTED, verifyExisting(chars("weak-synthetic"), chars(hash)));
        assertEquals(Existing.NOT_VERIFIED, verifyExisting(chars(STRONG), chars(hash)));
    }
    @Test void malformedOrExcessiveCostHashRejected() {
        String hash = new BCryptPasswordEncoder(10).encode(STRONG);
        assertEquals(Existing.NOT_VERIFIED, verifyExisting(chars(STRONG), chars("invalid")));
        assertEquals(Existing.NOT_VERIFIED, verifyExisting(chars(STRONG), chars(hash.substring(0,4) + "31" + hash.substring(6))));
    }
    @Test void overlongExistingPasswordRejectedBeforeBCrypt() {
        String hash = new BCryptPasswordEncoder(10).encode(STRONG);
        assertEquals(Existing.NOT_VERIFIED, verifyExisting(chars("é".repeat(37)), chars(hash)));
    }
}
