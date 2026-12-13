package chatapp.common.service;
import chatapp.common.ServiceException;
import chatapp.common.dto.user.Encryption.GroupKeys;
import chatapp.common.dto.user.Encryption.Identity;
import chatapp.common.dto.user.Encryption.MemberKey;
import chatapp.common.dto.user.Encryption.WrappedKey;
import chatapp.common.net.Anonymous;
import chatapp.common.dto.user.Views.Account;
import chatapp.common.dto.user.Views.Chat;
import chatapp.common.dto.user.Views.Group;
import chatapp.common.dto.user.Views.Message;
import chatapp.common.dto.user.Views.Person;
import chatapp.common.dto.user.Views.Request;
import chatapp.common.dto.user.Views.SearchHit;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;

/**
 * Everything the User client asks of the server. The preview server implements it in memory; a network client
 * will implement it over the wire. Method names are unique (no overloads), arguments and results are
 * serializable, and failures are the unchecked {@code ServiceException}, whose message is shown to the user as-is.
 */
public interface UserService {
    int MIN_PASSWORD = 8;
    /** A group always has at least this many people: creating needs one other member, removing stops here. */
    int MIN_GROUP_SIZE = 2;
    List<String> TONES = List.of("Friendly", "Formal", "Shorter");

    // ------------------------------------------------------------------ account (F01-F05)

    /** F02. Signs in and marks the user online; their waiting messages are delivered. */
    @Anonymous
    Account signIn(String username, String password);

    /** Signs out and marks the user offline. */
    void signOut();

    /** F01. Creates the account and signs it in. Every failed field is reported at once. */
    @Anonymous
    Account register(String username, String fullName, String email, String address, String birthDate,
                     String gender, String password, String confirm);

    /** F04. Sets a new random password and sends it by email; returns the address only. */
    @Anonymous
    String resetPassword(String email);

    /** The signed-in account. */
    Account me();

    /** F03. The username cannot be changed. */
    Account updateProfile(String fullName, String email, String address, String birthDate, String gender);

    /** F05. Changes my password. */
    void changePassword(String current, String password, String confirm);

    // ------------------------------------------------------------------ friends (F06-F09)

    /** F06. My friends, filtered by name or username. */
    List<Person> friends(String query);

    /** F08. Friends who are online now. */
    List<Person> online(String query);

    /** F07. Requests sent to me; {@code Request.sender()} is the person who asked. */
    List<Request> requests(String query);

    /** Requests I sent and are still pending; here {@code Request.sender()} holds the recipient. */
    List<Request> sent();

    /** F07. A request from a locked account can only be declined. */
    void accept(long requestId);

    /** Accepts the pending request from this person (used by Find people). */
    void acceptFrom(long personId);

    /** Declines a request sent to me. */
    void decline(long requestId);

    /** Removes this person from my friends. */
    void unfriend(long personId);

    /** F06d. Blocking also removes the friendship and any pending request; they can't request again. */
    void block(long personId);

    /** F09. Search by username or full name; people who blocked me are never returned. */
    List<Person> findPeople(String query);

    /** F06b. If they already asked me, this accepts their request instead. */
    void sendRequest(long personId);

    // ------------------------------------------------------------------ chat (F10, F11, F12f)

    /** Private and group conversations I belong to, most recent first, filtered by title. */
    List<Chat> chats(String query);

    /** One conversation I belong to. */
    Chat chat(long chatId);

    /** Opens (or creates) my private conversation with this person. */
    Chat chatWith(long personId);

    /** F11c. History I can still see, oldest first. */
    List<Message> messages(long chatId);

    /** F11a/b and F12f. Sends a message; a private one is delivered at once if the recipient is online. */
    Message send(long chatId, String text);

    /** F11e. Hides the selected messages for me only. */
    void delete(long chatId, Collection<Long> messageIds);

    /** F11d. Clears the whole history for me only; the other members keep theirs. */
    void clearHistory(long chatId);

    /** F11f. Matches in one conversation, oldest first. */
    List<SearchHit> search(long chatId, String query);

    /** F11g. Matches across all my conversations, newest first. */
    List<SearchHit> searchAll(String query);

    /** F11h. Reply ideas from the last messages; refused in encrypted conversations. */
    List<String> suggest(long chatId);

    /** F11h. Rewrites a draft for this conversation in one of {@link #TONES}; refused in encrypted conversations. */
    String improve(long chatId, String draft, String tone);

    /** F10. Reports a message someone sent me; admins review it on the Spam Reports page. */
    void reportSpam(long messageId, String reason);

    // ------------------------------------------------------------------ groups (F12)

    /** My groups, newest first, filtered by name. */
    List<Group> groups(String query);

    /** One group I belong to. */
    Group group(long groupId);

    /** F12a. Needs a name and at least one other existing username; I become the group admin. */
    Group createGroup(String name, Collection<String> usernames);

    /** F12b. Group admins only. */
    Group rename(long groupId, String name);

    /** F12c. Group admins can add people with active accounts. */
    Group addMember(long groupId, String username);

    /** F12d. Group admins only; a locked member can only be removed. */
    Group makeAdmin(long groupId, long userId);

    /** F12e. Group admins only; the removed member's messages stay in the history. */
    Group removeMember(long groupId, long userId);

    /** F12g. Group admins only. New messages are stored encrypted while it is on. */
    Group setEncrypted(long groupId, boolean encrypted);


    // ------------------------------------------------------------------ group encryption (F12g)

    default Identity encryptionIdentity() { throw encryptionUnavailable(); }
    default void saveEncryptionIdentity(String previousPublicKey, Identity identity) { throw encryptionUnavailable(); }
    default GroupKeys groupEncryption(long groupId) { throw encryptionUnavailable(); }
    default MemberKey inviteEncryptionKey(long groupId, String username) { throw encryptionUnavailable(); }

    default Group enableGroupEncryption(long groupId, int version, List<WrappedKey> shares) {
        throw encryptionUnavailable();
    }

    default Group addEncryptedMember(long groupId, String username, int version, WrappedKey share) {
        throw encryptionUnavailable();
    }

    default Group removeEncryptedMember(long groupId, long userId, int version, List<WrappedKey> shares) {
        throw encryptionUnavailable();
    }

    default void shareGroupEncryption(long groupId, int version, List<WrappedKey> shares) {
        throw encryptionUnavailable();
    }

    default Message sendEncrypted(long chatId, int version, String ciphertext) { throw encryptionUnavailable(); }

    default void reportEncryptedSpam(long chatId, long messageId, String reason, String plainText) {
        throw encryptionUnavailable();
    }

    private static ServiceException encryptionUnavailable() {
        return new ServiceException("Encryption is not available yet.");
    }

    // ------------------------------------------------------------------ clock

    /** The current date on the server, used to show "Today" and "Yesterday". */
    LocalDate today();
}
