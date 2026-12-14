package chatapp.server.service.user;

import chatapp.common.ServiceException;
import chatapp.common.ServiceException.Code;
import chatapp.common.dto.user.Views.Access;
import chatapp.common.dto.user.Views.Chat;
import chatapp.common.dto.user.Views.Delivery;
import chatapp.common.dto.user.Views.Message;
import chatapp.common.dto.user.Views.SearchHit;
import chatapp.common.net.ServerEvent;
import chatapp.common.net.ServerEvent.Type;
import chatapp.server.dao.Db;
import chatapp.server.dao.user.ChatDao;
import chatapp.server.dao.user.ChatDao.ChatRow;
import chatapp.server.dao.user.ChatDao.Delivered;
import chatapp.server.dao.user.ChatDao.MessageRow;
import chatapp.server.dao.user.ChatDao.Standing;
import chatapp.server.dao.user.EncryptionDao;
import chatapp.server.dao.user.FriendDao;
import chatapp.server.dao.user.GroupDao;
import chatapp.server.network.EventHub;
import chatapp.server.network.Session;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;

/**
 * Chats, history, sending, deleting, clearing and searching (F11a-g) for one connection. A message is announced
 * ({@code MESSAGE}) only after it has been stored and committed; waiting messages are delivered at sign in.
 */
final class ChatOps {

    static final String CANT_OPEN = "You can't open this conversation.";
    static final String LEFT = "You are no longer in this conversation.";
    static final String CANT_MESSAGE = "You can't message this person.";
    static final String LOCKED = "This account is locked. You can't message it.";
    static final String GONE = "This account no longer exists.";
    static final String ENCRYPTED_ONLY = "Messages in encrypted groups must be sent encrypted.";
    static final String NOT_IN_CHAT = "That message is no longer in this chat.";
    static final int MAX_MESSAGE = 2000;
    static final int MAX_QUERY = 100;
    static final int MAX_DELETE = 500;
    static final int MAX_PREVIEW = 120;
    /** A history reply is one message on the wire, so it stays well under {@code Wire}'s 4 MB and object limits. */
    static final int MAX_HISTORY = 2000;
    static final int MAX_HISTORY_BYTES = 3 * 1024 * 1024;
    private static final int ROW_BYTES = 200; // generous: everything in a row except its text
    static final String DELETED_ACCOUNT = "Deleted account";

    private static final Logger LOG = LoggerFactory.getLogger(ChatOps.class);

    private final Session session;
    private final Db db;
    private final EventHub hub;
    private final ChatDao dao = new ChatDao();
    private final FriendDao people = new FriendDao();
    private final GroupDao groupDao = new GroupDao();
    private final EncryptionDao keys = new EncryptionDao();

    ChatOps(Session session, Db db, EventHub hub) {
        this.session = session;
        this.db = db;
        this.hub = hub;
    }

    // ------------------------------------------------------------------ chats

    /** My conversations, newest activity first, filtered by title (any case). */
    List<Chat> chats(String query) {
        long me = AccountOps.requireUser(session);
        String needle = query == null ? "" : query.strip().toLowerCase(Locale.ROOT);
        return db.read(c -> dao.chats(c, me, null)).stream().map(this::chat)
                .filter(chat -> needle.isEmpty() || chat.title().toLowerCase(Locale.ROOT).contains(needle))
                .sorted(Comparator.comparing(Chat::lastActivity).thenComparing(Chat::id).reversed()).toList();
    }

    Chat chat(long chatId) {
        long me = AccountOps.requireUser(session);
        return db.read(c -> {
            requireActive(c, me, chatId);
            return chat(one(c, me, chatId));
        });
    }

    /** Opens, or creates, my private conversation with this person. Two calls at once create one conversation. */
    Chat chatWith(long personId) {
        long me = AccountOps.requireUser(session);
        if (personId == me) {
            throw new ServiceException("You can't chat with yourself.");
        }
        return db.tx(c -> {
            var other = people.findTarget(c, personId).orElseThrow(() -> new ServiceException(GONE));
            if (people.isBlocked(c, me, personId) || people.isBlocked(c, personId, me)) {
                throw new ServiceException(CANT_MESSAGE);
            }
            if (other.locked()) {
                throw new ServiceException(LOCKED);
            }
            dao.lockPair(c, me, personId);
            var existing = dao.findPrivate(c, me, personId);
            long id;
            if (existing.isPresent()) {
                id = existing.get();
            } else {
                id = dao.insertPrivate(c, me, personId);
            }
            return chat(one(c, me, id));
        });
    }

    // ------------------------------------------------------------------ messages

    /** The history I can still see, oldest first. */
    List<Message> messages(long chatId) {
        long me = AccountOps.requireUser(session);
        return db.read(c -> {
            requireActive(c, me, chatId);
            return newestThatFit(dao.messages(c, me, chatId, MAX_HISTORY)).stream().map(row -> message(me, row)).toList();
        });
    }

    private static List<MessageRow> newestThatFit(List<MessageRow> rows) {
        int bytes = 0;
        for (int i = rows.size() - 1; i >= 0; i--) {
            bytes += ROW_BYTES + rows.get(i).text().getBytes(StandardCharsets.UTF_8).length;
            if (bytes > MAX_HISTORY_BYTES) {
                return rows.subList(i + 1, rows.size());
            }
        }
        return rows;
    }

    private record Sent(Message message, List<Long> members) {
    }

    Message send(long chatId, String text) {
        return send(chatId, text, null);
    }

    Message sendEncrypted(long chatId, int version, String ciphertext) {
        return send(chatId, ciphertext, version);
    }

    private Message send(long chatId, String text, Integer version) {
        long me = AccountOps.requireUser(session);
        Sent sent = db.tx(c -> {
            requireActive(c, me, chatId);
            ChatRow row = one(c, me, chatId);
            if (row.group()) {
                groupDao.lock(c, chatId); // serialize sends with membership changes and key rotation
                requireActive(c, me, chatId);
                row = one(c, me, chatId);
            } else {
                refuseClosed(access(row));
            }
            String body;
            if (version == null) {
                if (row.encrypted()) {
                    throw new ServiceException(ENCRYPTED_ONLY);
                }
                body = plainText(text);
            } else {
                if (!row.encrypted() || version <= 0 || keys.version(c, chatId) != version) {
                    throw new ServiceException(EncryptionOps.STALE);
                }
                if (!keys.sharedWith(c, chatId, version).contains(me)) {
                    throw new ServiceException("You do not have the active group key.");
                }
                EncryptionOps.envelope(text, 29, MAX_MESSAGE * 4 + 28);
                body = text;
            }
            boolean deliveredNow = !row.group() && row.otherId() != null && hub.isOnline(row.otherId());
            long id = dao.insertMessage(c, chatId, me, body, deliveredNow, version);
            MessageRow stored = dao.messageById(c, me, id).orElseThrow(() -> new ServiceException(Code.SERVER, Db.GENERIC));
            return new Sent(message(me, stored), dao.activeMemberIds(c, chatId));
        });
        publish(sent.members(), new ServerEvent(Type.MESSAGE, chatId));
        return sent.message();
    }

    private static String plainText(String text) {
        if (text == null || text.isBlank()) {
            throw new ServiceException("Type a message first.");
        }
        String body = text.strip();
        if (body.codePointCount(0, body.length()) > MAX_MESSAGE) {
            throw new ServiceException("Messages can be at most " + MAX_MESSAGE + " characters.");
        }
        if (body.indexOf(0) >= 0) {
            throw new ServiceException("This message contains a character that can't be stored.");
        }
        return body;
    }

    /** Hides the messages for me only. Nothing is hidden unless every id is one of my visible messages in this chat. */
    void delete(long chatId, Collection<Long> messageIds) {
        long me = AccountOps.requireUser(session);
        db.tx(c -> {
            requireActive(c, me, chatId);
            if (messageIds == null || messageIds.isEmpty()) {
                throw new ServiceException("Select at least one message.");
            }
            if (messageIds.size() > MAX_DELETE) {
                throw new ServiceException("Select at most " + MAX_DELETE + " messages.");
            }
            var wanted = new HashSet<>(messageIds);
            if (wanted.contains(null)) {
                throw new ServiceException(NOT_IN_CHAT);
            }
            if (!dao.visibleIds(c, me, chatId, wanted).containsAll(wanted)) {
                throw new ServiceException(NOT_IN_CHAT);
            }
            dao.hide(c, me, wanted);
            return null;
        });
    }

    /** Clears my history of this conversation; the others keep theirs. */
    void clearHistory(long chatId) {
        long me = AccountOps.requireUser(session);
        db.tx(c -> {
            requireActive(c, me, chatId);
            dao.clearHistory(c, me, chatId);
            return null;
        });
    }

    // ------------------------------------------------------------------ search

    /** Plain-text matches in one conversation, oldest first; an encrypted conversation is searched by the client. */
    List<SearchHit> search(long chatId, String query) {
        long me = AccountOps.requireUser(session);
        return db.read(c -> {
            requireActive(c, me, chatId);
            if (blank(query) || one(c, me, chatId).encrypted()) {
                return List.<SearchHit>of();
            }
            return dao.search(c, me, chatId, cut(query, MAX_QUERY)).stream().map(h -> hit(me, h)).toList();
        });
    }

    /** Plain-text matches in all my conversations, newest first. */
    List<SearchHit> searchAll(String query) {
        long me = AccountOps.requireUser(session);
        if (blank(query)) {
            return List.of();
        }
        return db.read(c -> dao.search(c, me, null, cut(query, MAX_QUERY))).stream().map(h -> hit(me, h)).toList();
    }

    // ------------------------------------------------------------------ offline delivery

    /**
     * Called after a sign in: the messages other people sent while this person was away are delivered now, and
     * their senders are told ({@code DELIVERY}). A problem here never fails the sign in.
     */
    void deliverWaiting(long userId) {
        try {
            List<Delivered> delivered = db.tx(c -> dao.deliverWaiting(c, userId));
            for (Delivered d : delivered) {
                publish(List.of(d.senderId()), new ServerEvent(Type.DELIVERY, d.conversationId()));
            }
        } catch (RuntimeException e) {
            LOG.warn("Could not deliver waiting messages: {}", e.getClass().getSimpleName());
        }
    }

    // ------------------------------------------------------------------ helpers

    /** No row, or no such conversation: FORBIDDEN (the same for both); a conversation I left: a rule error. */
    private void requireActive(Connection c, long me, long chatId) throws SQLException {
        Standing standing = dao.standing(c, chatId, me);
        if (standing == Standing.NONE) {
            throw new ServiceException(Code.FORBIDDEN, CANT_OPEN);
        }
        if (standing == Standing.LEFT) {
            throw new ServiceException(LEFT);
        }
    }

    private ChatRow one(Connection c, long me, long chatId) throws SQLException {
        List<ChatRow> rows = dao.chats(c, me, chatId);
        if (rows.isEmpty()) {
            throw new ServiceException(Code.FORBIDDEN, CANT_OPEN);
        }
        return rows.get(0);
    }

    /** A private chat closes when either side blocks, or the other account is locked or deleted. */
    private static Access access(ChatRow row) {
        if (row.group()) {
            return Access.OPEN;
        }
        if (row.youBlocked()) {
            return Access.YOU_BLOCKED;
        }
        if (row.blockedYou()) {
            return Access.BLOCKED_YOU;
        }
        if (row.otherStatus() == null || !row.otherStatus().equals("ACTIVE")) {
            return Access.LOCKED;
        }
        return Access.OPEN;
    }

    static void refuseClosed(Access access) {
        switch (access) {
            case YOU_BLOCKED, BLOCKED_YOU -> throw new ServiceException(CANT_MESSAGE);
            case LOCKED -> throw new ServiceException(LOCKED);
            case OPEN -> { }
        }
    }

    private Chat chat(ChatRow row) {
        Access access = access(row);
        boolean online = !row.group() && access == Access.OPEN && row.otherId() != null && hub.isOnline(row.otherId());
        LocalDateTime activity = row.lastSentAt() != null ? row.lastSentAt() : row.createdAt();
        return new Chat(row.id(), row.group(), row.title(), preview(row), activity, online,
                row.group() && row.encrypted(), access);
    }

    /** The last visible message, short; ciphertext is never shown. */
    private String preview(ChatRow row) {
        if (row.lastText() == null) {
            return "No messages yet";
        }
        long me = session.accountId();
        String who = "";
        if (row.lastSenderId() != null && row.lastSenderId() == me) {
            who = "You: ";
        } else if (row.group()) {
            who = firstName(row.lastSenderName()) + ": ";
        }
        String text = row.lastKeyVersion() != null ? "Encrypted message" : row.lastText().replaceAll("\\s+", " ").strip();
        return cut(who + text, MAX_PREVIEW);
    }

    private static String firstName(String fullName) {
        String name = fullName == null ? "" : fullName.strip();
        int space = name.indexOf(' ');
        return space < 0 ? name : name.substring(0, space);
    }

    private static Message message(long me, MessageRow row) {
        Delivery delivery = row.group() ? Delivery.SENT : row.deliveredAt() == null ? Delivery.WAITING : Delivery.DELIVERED;
        return new Message(row.id(), row.conversationId(), row.senderId(), row.senderName(), row.senderId() == me,
                row.text(), row.keyVersion() != null, row.sentAt(), row.deliveredAt(), delivery, row.reportedByMe(),
                row.keyVersion());
    }

    private static SearchHit hit(long me, ChatDao.HitRow hit) {
        return new SearchHit(hit.message().conversationId(), hit.title(), message(me, hit.message()));
    }

    private void publish(Collection<Long> people, ServerEvent event) {
        try {
            hub.publish(people, event);
        } catch (RuntimeException e) {
            LOG.warn("Could not publish an event: {}", e.getClass().getSimpleName());
        }
    }

    private static boolean blank(String text) {
        return text == null || text.isBlank();
    }

    /** At most {@code max} characters (code points), without splitting an emoji. */
    private static String cut(String text, int max) {
        int length = text.codePointCount(0, text.length());
        return length <= max ? text : text.substring(0, text.offsetByCodePoints(0, max));
    }
}
