package chatapp.server.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PasswordHasherTest {

    // Copied from script/sample_data.sql: the admin and mayachen rows, password chatapp123.
    private static final String ADMIN =
            "pbkdf2$210000$1sWauSUn1gRIoRQbyr0Now==$OqT1TuqazxLk7GF3cy4IUBSOXFdXDP/ssAD8ApNZcAk=";
    private static final String MAYA =
            "pbkdf2$210000$+7yiaqijPKHTjrY6PtKwyw==$6HZMyv4s4rN+Nc9/uhSJJ0lMzq6Uo5FwwgD0EuHjp08=";

    @Test
    void acceptsTheSampleDataPassword() {
        assertTrue(PasswordHasher.matches("chatapp123", ADMIN));
        assertTrue(PasswordHasher.matches("chatapp123", MAYA));
    }

    @Test
    void rejectsAWrongPassword() {
        assertFalse(PasswordHasher.matches("chatapp124", ADMIN));
        assertFalse(PasswordHasher.matches("", ADMIN));
    }

    @Test
    void hashThenMatchRoundTrips() {
        String h = PasswordHasher.hash("s3cret pass");
        assertTrue(h.startsWith("pbkdf2$" + PasswordHasher.ITERATIONS + "$"));
        assertTrue(PasswordHasher.matches("s3cret pass", h));
        assertFalse(PasswordHasher.matches("s3cret pasS", h));
    }

    @Test
    void twoHashesOfOnePasswordDiffer() {
        assertNotEquals(PasswordHasher.hash("same"), PasswordHasher.hash("same"));
    }

    @Test
    void malformedStoredValuesAreNoMatchNotErrors() {
        for (String bad : new String[]{"", "plain", "pbkdf2$1$2", "md5$1$QQ==$QQ==", "pbkdf2$x$QQ==$QQ==",
                "pbkdf2$0$QQ==$QQ==", "pbkdf2$999999999$QQ==$QQ==", "pbkdf2$1000$%%%$%%%", "pbkdf2$1000$QQ==$QQ==$extra"}) {
            assertFalse(PasswordHasher.matches("chatapp123", bad), bad);
        }
        assertFalse(PasswordHasher.matches(null, ADMIN));
        assertFalse(PasswordHasher.matches("x", null));
    }

    @Test
    void storedIterationCountIsHonoured() throws Exception {
        // a hash made with fewer iterations (e.g. by an older version) must still verify
        byte[] salt = "0123456789abcdef".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        byte[] h = javax.crypto.SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                .generateSecret(new javax.crypto.spec.PBEKeySpec("pw".toCharArray(), salt, 1000, 256)).getEncoded();
        String stored = "pbkdf2$1000$" + java.util.Base64.getEncoder().encodeToString(salt) + "$"
                + java.util.Base64.getEncoder().encodeToString(h);
        assertTrue(PasswordHasher.matches("pw", stored));
        assertFalse(PasswordHasher.matches("pW", stored));
    }
}
