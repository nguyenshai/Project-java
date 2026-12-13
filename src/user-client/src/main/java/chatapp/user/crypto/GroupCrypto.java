package chatapp.user.crypto;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.OAEPParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.PSource;
import javax.crypto.spec.SecretKeySpec;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.spec.MGF1ParameterSpec;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.Arrays;
import java.util.Base64;

/** Client-side codecs for the encrypted values defined in script/README.md. */
final class GroupCrypto {
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final int RSA_BITS = 2048;
    private static final int AES_BITS = 256;
    private static final int IV_BYTES = 12;
    private static final int TAG_BITS = 128;
    private static final int SALT_BYTES = 16;
    private static final int ITERATIONS = 210_000;
    private static final String AES_GCM = "AES/GCM/NoPadding";
    private static final String RSA_OAEP = "RSA/ECB/OAEPWithSHA-256AndMGF1Padding";
    private static final OAEPParameterSpec OAEP =
            new OAEPParameterSpec("SHA-256", "MGF1", MGF1ParameterSpec.SHA256, PSource.PSpecified.DEFAULT);

    private GroupCrypto() {}

    record SealedPrivateKey(String ciphertext, String salt) {}

    static KeyPair newIdentity() throws GeneralSecurityException {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(RSA_BITS, RANDOM);
        return generator.generateKeyPair();
    }

    static SecretKey newGroupKey() throws GeneralSecurityException {
        KeyGenerator generator = KeyGenerator.getInstance("AES");
        generator.init(AES_BITS, RANDOM);
        return generator.generateKey();
    }

    static String encodePublicKey(PublicKey key) {
        return encode(key.getEncoded());
    }

    static PublicKey decodePublicKey(String value) throws GeneralSecurityException {
        return KeyFactory.getInstance("RSA").generatePublic(new X509EncodedKeySpec(decode(value)));
    }

    static SealedPrivateKey seal(PrivateKey key, char[] password) throws GeneralSecurityException {
        byte[] salt = randomBytes(SALT_BYTES);
        byte[] raw = key.getEncoded();
        try {
            return new SealedPrivateKey(encode(encrypt(passwordKey(password, salt), raw)), encode(salt));
        } finally {
            Arrays.fill(raw, (byte) 0);
        }
    }

    static PrivateKey open(SealedPrivateKey sealed, char[] password) throws GeneralSecurityException {
        byte[] salt = decode(sealed.salt());
        if (salt.length != SALT_BYTES) {
            throw new GeneralSecurityException("Invalid password salt");
        }
        byte[] raw = decrypt(passwordKey(password, salt), decode(sealed.ciphertext()));
        try {
            return KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(raw));
        } finally {
            Arrays.fill(raw, (byte) 0);
        }
    }

    static String wrap(SecretKey key, PublicKey recipient) throws GeneralSecurityException {
        Cipher cipher = Cipher.getInstance(RSA_OAEP);
        cipher.init(Cipher.WRAP_MODE, recipient, OAEP, RANDOM);
        return encode(cipher.wrap(key));
    }

    static SecretKey unwrap(String wrapped, PrivateKey recipient) throws GeneralSecurityException {
        Cipher cipher = Cipher.getInstance(RSA_OAEP);
        cipher.init(Cipher.UNWRAP_MODE, recipient, OAEP);
        SecretKey key = (SecretKey) cipher.unwrap(decode(wrapped), "AES", Cipher.SECRET_KEY);
        byte[] raw = key.getEncoded();
        try {
            if (raw.length != AES_BITS / Byte.SIZE) {
                throw new GeneralSecurityException("Invalid group key length");
            }
            return key;
        } finally {
            Arrays.fill(raw, (byte) 0);
        }
    }

    static String encryptMessage(SecretKey key, String text) throws GeneralSecurityException {
        return encode(encrypt(key, text.getBytes(StandardCharsets.UTF_8)));
    }

    static String decryptMessage(SecretKey key, String ciphertext) throws GeneralSecurityException {
        return new String(decrypt(key, decode(ciphertext)), StandardCharsets.UTF_8);
    }

    private static SecretKey passwordKey(char[] password, byte[] salt) throws GeneralSecurityException {
        var spec = new PBEKeySpec(password, salt, ITERATIONS, AES_BITS);
        byte[] raw = null;
        try {
            raw = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
            return new SecretKeySpec(raw, "AES");
        } finally {
            spec.clearPassword();
            if (raw != null) Arrays.fill(raw, (byte) 0);
        }
    }

    private static byte[] encrypt(SecretKey key, byte[] plaintext) throws GeneralSecurityException {
        byte[] iv = randomBytes(IV_BYTES);
        Cipher cipher = Cipher.getInstance(AES_GCM);
        cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, iv));
        byte[] encrypted = cipher.doFinal(plaintext);
        return ByteBuffer.allocate(iv.length + encrypted.length).put(iv).put(encrypted).array();
    }

    private static byte[] decrypt(SecretKey key, byte[] ciphertext) throws GeneralSecurityException {
        if (ciphertext.length < IV_BYTES + TAG_BITS / Byte.SIZE) {
            throw new GeneralSecurityException("Encrypted data is incomplete");
        }
        Cipher cipher = Cipher.getInstance(AES_GCM);
        cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, ciphertext, 0, IV_BYTES));
        return cipher.doFinal(ciphertext, IV_BYTES, ciphertext.length - IV_BYTES);
    }

    private static byte[] randomBytes(int length) {
        byte[] bytes = new byte[length];
        RANDOM.nextBytes(bytes);
        return bytes;
    }

    private static byte[] decode(String value) throws GeneralSecurityException {
        if (value == null) {
            throw new GeneralSecurityException("Encrypted data is missing");
        }
        try {
            return Base64.getDecoder().decode(value);
        } catch (IllegalArgumentException e) {
            throw new GeneralSecurityException("Invalid Base64", e);
        }
    }

    private static String encode(byte[] value) {
        return Base64.getEncoder().encodeToString(value);
    }
}
