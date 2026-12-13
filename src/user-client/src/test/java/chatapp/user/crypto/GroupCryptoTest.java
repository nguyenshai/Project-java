package chatapp.user.crypto;

import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;

class GroupCryptoTest {
    @Test
    void opensTheSeededMayaShareAndMessageFromTheDatabaseScript() throws Exception {
        String sample = Files.readString(Path.of("..", "..", "script", "sample_data.sql"));
        String encoded = "'([A-Za-z0-9+/=]+)'";
        Matcher identity = match(sample, "\\(2, " + encoded + ", " + encoded + ", " + encoded + ",");
        Matcher share = match(sample, "\\(102, 2, 2, " + encoded + "\\)");
        Matcher message = match(sample, "\\(769, 102, \\d+, " + encoded + ", 2,");
        var privateKey = GroupCrypto.open(new GroupCrypto.SealedPrivateKey(identity.group(2), identity.group(3)),
                "chatapp123".toCharArray());
        var key = GroupCrypto.unwrap(share.group(1), privateKey);
        assertEquals("Is the lab due Friday or Sunday?", GroupCrypto.decryptMessage(key, message.group(1)));
    }

    @Test
    void generatedKeysRoundTripAndWrongKeysAndPasswordsFail() throws Exception {
        var identity = GroupCrypto.newIdentity();
        var other = GroupCrypto.newIdentity();
        var publicKey = GroupCrypto.decodePublicKey(GroupCrypto.encodePublicKey(identity.getPublic()));
        char[] password = "a-password".toCharArray();
        var wrappedIdentity = GroupCrypto.seal(identity.getPrivate(), password);
        var privateKey = GroupCrypto.open(wrappedIdentity, password);
        assertThrows(GeneralSecurityException.class,
                () -> GroupCrypto.open(wrappedIdentity, "another-password".toCharArray()));

        var key = GroupCrypto.newGroupKey();
        String wrapped = GroupCrypto.wrap(key, publicKey);
        assertThrows(GeneralSecurityException.class, () -> GroupCrypto.unwrap(wrapped, other.getPrivate()));
        var unwrapped = GroupCrypto.unwrap(wrapped, privateKey);
        String text = "Tiếng Việt 🎉 <html>";
        String encrypted = GroupCrypto.encryptMessage(key, text);
        assertNotEquals(encrypted, GroupCrypto.encryptMessage(key, text), "each ciphertext gets a fresh IV");
        assertEquals(text, GroupCrypto.decryptMessage(unwrapped, encrypted));
        assertThrows(GeneralSecurityException.class,
                () -> GroupCrypto.decryptMessage(GroupCrypto.newGroupKey(), encrypted));
    }

    private static Matcher match(String sql, String pattern) {
        Matcher matcher = Pattern.compile(pattern).matcher(sql);
        assertTrue(matcher.find(), pattern);
        return matcher;
    }
}
