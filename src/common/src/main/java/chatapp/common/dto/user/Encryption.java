package chatapp.common.dto.user;

import java.io.Serializable;
import java.util.List;

/** The server exchanges public values, sealed private keys and wrapped group keys. */
public final class Encryption {
    private Encryption() {}

    public record Identity(String publicKey, String encryptedPrivateKey, String salt) implements Serializable {}
    public record MemberKey(long userId, String publicKey) implements Serializable {}
    public record WrappedKey(long userId, String publicKey, String ciphertext) implements Serializable {}
    public record VersionedKey(int version, String ciphertext) implements Serializable {}

    public record GroupKeys(int version, boolean encrypted, boolean admin, List<MemberKey> members,
                            List<MemberKey> missing, List<VersionedKey> ownShares) implements Serializable {
        public GroupKeys {
            members = List.copyOf(members);
            missing = List.copyOf(missing);
            ownShares = List.copyOf(ownShares);
        }
    }
}
