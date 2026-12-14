package chatapp.server.service.user;

import chatapp.common.net.Reply;
import chatapp.common.net.Wire;
import chatapp.common.ServiceException;
import chatapp.common.ServiceException.Code;
import chatapp.common.dto.user.Views.Access;
import chatapp.common.dto.user.Views.Account;
import chatapp.common.dto.user.Views.Chat;
import chatapp.common.dto.user.Views.Delivery;
import chatapp.common.dto.user.Views.Message;
import chatapp.common.dto.user.Views.SearchHit;
import chatapp.common.enums.AccountStatus;
import chatapp.common.net.RpcClient;
import chatapp.common.net.ServerEvent;
import chatapp.common.net.ServerEvent.Type;
import chatapp.common.service.UserService;
import chatapp.server.dao.AccountDao;
import chatapp.server.dao.DbTestBase;
import chatapp.server.dao.Times;
import chatapp.server.network.Dispatcher;
import chatapp.server.network.EventHub;
import chatapp.server.network.Role;
import chatapp.server.network.ServiceRegistry;
import chatapp.server.network.Session;
import chatapp.server.network.TcpServer;
import chatapp.server.service.SignInGuard;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.ObjectOutputStream;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** F11a-g on the real database. Tests register their own people; groups are made with SQL (the group methods come later). */
class ChatTest extends DbTestBase {

    private static final AtomicInteger NEXT = new AtomicInteger();
    private static final String CANT_OPEN = "You can't open this conversation.";
    private static final String CANT_MESSAGE = "You can't message this person.";

    private final EventHub hub = new EventHub();
    private final AccountDao accounts = new AccountDao();

    private record U(UserServiceImpl svc, Session session, long id, String username, String fullName) {
    }

    // ------------------------------------------------------------------ helpers

    private static String unique() {
        return "c" + System.nanoTime() % 1_000_000_000L + "x" + NEXT.incrementAndGet();
    }

    private Session session() throws IOException {
        return new Session(new ObjectOutputStream(new ByteArrayOutputStream()), () -> { }, hub, "local");
    }

    private UserServiceImpl serviceFor(Session s) {
        return new UserServiceImpl(s, db, accounts, hub, new SignInGuard(), 0);
    }

    private U person(String fullName) throws IOException {
        String name = unique();
        Session s = session();
        UserServiceImpl svc = serviceFor(s);
        Account a = svc.register(name, fullName, name + "@example.com", null, null, "Other", "secret123", "secret123");
        return new U(svc, s, a.id(), name, fullName);
    }

    private U person() throws IOException {
        return person("Chatter " + NEXT.incrementAndGet());
    }

    private UserServiceImpl asUser(long id) throws IOException {
        Session s = session();
        s.signIn(id, Role.USER);
        return serviceFor(s);
    }

    /** My private conversation with the other person (created if needed). */
    private static long chatBetween(U a, U b) {
        return a.svc().chatWith(b.id()).id();
    }

    private static ServiceException refused(Runnable call) {
        return assertThrows(ServiceException.class, call::run);
    }

    private static List<String> texts(List<Message> messages) {
        return messages.stream().map(Message::text).toList();
    }

    private void lock(long id) {
        boolean done = db.tx(c -> accounts.changeStatus(c, id, AccountStatus.ACTIVE, AccountStatus.LOCKED));
        assertTrue(done);
    }

    private void delete(long id) {
        boolean done = db.tx(c -> accounts.softDelete(c, id));
        assertTrue(done);
    }

    private static int execute(String sql, Object... args) {
        return db.tx(c -> {
            try (var ps = c.prepareStatement(sql)) {
                for (int i = 0; i < args.length; i++) {
                    ps.setObject(i + 1, args[i]);
                }
                return ps.executeUpdate();
            }
        });
    }

    private static List<Long> longs(String sql, Object... args) {
        return db.read(c -> {
            try (var ps = c.prepareStatement(sql)) {
                for (int i = 0; i < args.length; i++) {
                    ps.setObject(i + 1, args[i]);
                }
                List<Long> out = new ArrayList<>();
                try (var rs = ps.executeQuery()) {
                    while (rs.next()) {
                        out.add(rs.getLong(1));
                    }
                }
                return out;
            }
        });
    }

    private static String text(String sql, Object... args) {
        return db.read(c -> {
            try (var ps = c.prepareStatement(sql)) {
                for (int i = 0; i < args.length; i++) {
                    ps.setObject(i + 1, args[i]);
                }
                try (var rs = ps.executeQuery()) {
                    return rs.next() ? rs.getString(1) : null;
                }
            }
        });
    }

    private static int count(String sql, Object... args) {
        return Integer.parseInt(text(sql, args));
    }

    /** A group conversation made directly in the database; the first person is its admin. */
    private static long group(String name, boolean encrypted, long creator, long... others) {
        return db.tx(c -> {
            long id;
            try (var ps = c.prepareStatement("INSERT INTO conversation (type, group_name, creator_id, is_encrypted) "
                    + "VALUES ('GROUP', ?, ?, ?) RETURNING id")) {
                ps.setString(1, name);
                ps.setLong(2, creator);
                ps.setBoolean(3, encrypted);
                try (var rs = ps.executeQuery()) {
                    rs.next();
                    id = rs.getLong(1);
                }
            }
            try (var ps = c.prepareStatement("INSERT INTO conversation_member (conversation_id, user_id, member_role) VALUES (?, ?, ?)")) {
                ps.setLong(1, id);
                ps.setLong(2, creator);
                ps.setString(3, "ADMIN");
                ps.executeUpdate();
                for (long other : others) {
                    ps.setLong(2, other);
                    ps.setString(3, "MEMBER");
                    ps.executeUpdate();
                }
            }
            if (encrypted) {
                try (var ps = c.prepareStatement("INSERT INTO group_key (conversation_id, key_version, created_by_id) VALUES (?, 1, ?)")) {
                    ps.setLong(1, id);
                    ps.setLong(2, creator);
                    ps.executeUpdate();
                }
            }
            return id;
        });
    }

    // ------------------------------------------------------------------ 1. sample data against SQL

    private static final String VISIBLE_SQL = "NOT EXISTS (SELECT 1 FROM hidden_message h WHERE h.user_id = me.user_id "
            + "AND h.message_id = m.id) AND (me.history_cleared_at IS NULL OR m.sent_at > me.history_cleared_at)";

    @Test
    void chatsAndHistoriesMatchTheDatabaseForEverySampleUser() throws IOException {
        List<Long> users = longs("SELECT id FROM user_account WHERE system_role = 'USER' AND status <> 'DELETED' ORDER BY id");
        int withChats = 0;
        for (long me : users) {
            UserServiceImpl svc = asUser(me);
            List<Long> expected = longs("SELECT conversation_id FROM conversation_member WHERE user_id = ? AND left_at IS NULL", me);
            List<Chat> chats = svc.chats("");
            assertEquals(expected.stream().sorted().toList(), chats.stream().map(Chat::id).sorted().toList(), "chats of " + me);
            for (int i = 1; i < chats.size(); i++) {
                assertFalse(chats.get(i - 1).lastActivity().isBefore(chats.get(i).lastActivity()), "newest activity first");
            }
            for (Chat chat : chats) {
                int visible = count("SELECT count(*) FROM message m JOIN conversation_member me ON me.conversation_id = "
                        + "m.conversation_id AND me.user_id = ? WHERE m.conversation_id = ? AND " + VISIBLE_SQL, me, chat.id());
                List<Message> history = svc.messages(chat.id());
                assertEquals(visible, history.size(), "messages of " + chat.id() + " for " + me);
                assertEquals(chat, svc.chat(chat.id()));
                for (int i = 1; i < history.size(); i++) {
                    assertFalse(history.get(i - 1).sentAt().isAfter(history.get(i).sentAt()), "oldest first");
                }
                if (history.isEmpty()) {
                    assertEquals("No messages yet", chat.preview());
                }
            }
            if (!chats.isEmpty()) {
                withChats++;
            }
        }
        assertTrue(withChats > 3, "the sample data has chats");
    }

    // ------------------------------------------------------------------ 2. access

    @Test
    void anotherPersonsConversationAndUnknownIdsAreForbiddenAndLeavingIsARuleError() throws IOException {
        U a = person();
        U b = person();
        U outsider = person();
        long chatId = chatBetween(a, b);
        a.svc().send(chatId, "secret");
        UserServiceImpl svc = outsider.svc();
        for (long id : new long[]{chatId, Long.MAX_VALUE, -1L, 0L}) {
            List<Consumer<UserService>> calls = List.of(s -> s.chat(id), s -> s.messages(id), s -> s.send(id, "hi"),
                    s -> s.delete(id, List.of(1L)), s -> s.clearHistory(id), s -> s.search(id, "secret"));
            for (Consumer<UserService> call : calls) {
                ServiceException e = assertThrows(ServiceException.class, () -> call.accept(svc));
                assertEquals(Code.FORBIDDEN, e.code(), "id " + id);
                assertEquals(CANT_OPEN, e.getMessage());
            }
        }
        assertTrue(svc.chats("").isEmpty());

        U leaver = person();
        long groupId = group("Leaving " + unique(), false, a.id(), leaver.id());
        assertEquals(1, leaver.svc().chats("Leaving").size());
        execute("UPDATE conversation_member SET left_at = now() WHERE conversation_id = ? AND user_id = ?", groupId, leaver.id());
        List<Consumer<UserService>> calls = List.of(s -> s.chat(groupId), s -> s.messages(groupId), s -> s.send(groupId, "hi"),
                s -> s.delete(groupId, List.of(1L)), s -> s.clearHistory(groupId), s -> s.search(groupId, "x"));
        for (Consumer<UserService> call : calls) {
            ServiceException e = assertThrows(ServiceException.class, () -> call.accept(leaver.svc()));
            assertEquals(Code.RULE, e.code());
            assertEquals("You are no longer in this conversation.", e.getMessage());
        }
        assertTrue(leaver.svc().chats("Leaving").isEmpty(), "a conversation I left is not listed");
    }

    // ------------------------------------------------------------------ 3. chatWith

    @Test
    void chatWithRefusesBadTargetsAndReusesTheConversation() throws IOException {
        U a = person("Alice Opens");
        U b = person("Bob Opens");
        assertEquals("You can't chat with yourself.", refused(() -> a.svc().chatWith(a.id())).getMessage());
        assertEquals("This account no longer exists.", refused(() -> a.svc().chatWith(Long.MAX_VALUE)).getMessage());
        U gone = person();
        delete(gone.id());
        assertEquals("This account no longer exists.", refused(() -> a.svc().chatWith(gone.id())).getMessage());
        U locked = person();
        lock(locked.id());
        assertEquals("This account is locked. You can't message it.", refused(() -> a.svc().chatWith(locked.id())).getMessage());

        Chat first = a.svc().chatWith(b.id());
        assertEquals("Bob Opens", first.title());
        assertFalse(first.group());
        assertEquals(Access.OPEN, first.access());
        assertTrue(first.online(), "Bob is signed in");
        assertEquals("No messages yet", first.preview());
        assertEquals(first.id(), a.svc().chatWith(b.id()).id());
        assertEquals(first.id(), b.svc().chatWith(a.id()).id(), "the same conversation from the other side");
        assertEquals("Alice Opens", b.svc().chatWith(a.id()).title());
        assertEquals(1, count("SELECT count(*) FROM conversation cv JOIN conversation_member x ON x.conversation_id = cv.id "
                + "AND x.user_id = ? JOIN conversation_member y ON y.conversation_id = cv.id AND y.user_id = ? "
                + "WHERE cv.type = 'PRIVATE'", a.id(), b.id()));
        assertEquals(a.id(), Long.parseLong(text("SELECT creator_id FROM conversation WHERE id = ?", first.id())));

        a.svc().block(b.id());
        assertEquals(CANT_MESSAGE, refused(() -> a.svc().chatWith(b.id())).getMessage());
        assertEquals(CANT_MESSAGE, refused(() -> b.svc().chatWith(a.id())).getMessage());
    }

    @Test
    void twoCallsAtTheSameTimeCreateOneConversation() throws Exception {
        for (int round = 0; round < 3; round++) {
            U x = person();
            U y = person();
            CountDownLatch start = new CountDownLatch(1);
            ExecutorService pool = Executors.newFixedThreadPool(2);
            try {
                Future<Long> one = pool.submit(() -> {
                    start.await();
                    return x.svc().chatWith(y.id()).id();
                });
                Future<Long> two = pool.submit(() -> {
                    start.await();
                    return y.svc().chatWith(x.id()).id();
                });
                start.countDown();
                assertEquals(one.get(5, TimeUnit.SECONDS), two.get(5, TimeUnit.SECONDS));
            } finally {
                pool.shutdownNow();
            }
            assertEquals(1, count("SELECT count(*) FROM conversation cv JOIN conversation_member p ON p.conversation_id = cv.id "
                    + "AND p.user_id = ? JOIN conversation_member q ON q.conversation_id = cv.id AND q.user_id = ? "
                    + "WHERE cv.type = 'PRIVATE'", x.id(), y.id()));
        }
    }

    // ------------------------------------------------------------------ 4. send and delivery

    @Test
    void sendStoresTheStrippedTextExactlyAndEnforcesTheLimits() throws IOException {
        U a = person();
        U b = person();
        long id = chatBetween(a, b);
        String typed = "Xin ch\u00E0o \uD83D\uDE00 <html><b>b</b></html> & co";
        Message sent = a.svc().send(id, "  \n" + typed + "  ");
        assertEquals(typed, sent.text());
        assertEquals(typed, text("SELECT content FROM message WHERE id = ?", sent.id()));
        assertEquals(id, sent.conversationId());
        assertEquals(a.id(), sent.senderId());
        assertTrue(sent.mine());
        assertFalse(sent.encrypted());
        assertNull(sent.keyVersion());
        assertFalse(sent.reportedByMe());
        assertNotNull(sent.sentAt());
        assertEquals(sent, a.svc().messages(id).get(0));
        assertFalse(b.svc().messages(id).get(0).mine());

        assertEquals("Type a message first.", refused(() -> a.svc().send(id, "   ")).getMessage());
        assertEquals("Type a message first.", refused(() -> a.svc().send(id, null)).getMessage());
        assertEquals("Messages can be at most 2000 characters.", refused(() -> a.svc().send(id, "x".repeat(2001))).getMessage());
        assertEquals("Messages can be at most 2000 characters.",
                refused(() -> a.svc().send(id, "\uD83D\uDE00".repeat(2001))).getMessage());
        assertEquals(2000, a.svc().send(id, "x".repeat(2000)).text().length());
        assertEquals(4000, a.svc().send(id, "\uD83D\uDE00".repeat(2000)).text().length(), "2000 emoji are 2000 characters");
        assertEquals(3, a.svc().messages(id).size(), "refused messages were not stored");
    }

    @Test
    void sendingIsRefusedWhenTheChatIsClosed() throws IOException {
        U a = person();
        U b = person();
        long id = chatBetween(a, b);
        a.svc().block(b.id());
        assertEquals(CANT_MESSAGE, refused(() -> a.svc().send(id, "hi")).getMessage());
        assertEquals(CANT_MESSAGE, refused(() -> b.svc().send(id, "hi")).getMessage());
        assertEquals(Access.YOU_BLOCKED, a.svc().chat(id).access());
        assertEquals(Access.BLOCKED_YOU, b.svc().chat(id).access());
        assertFalse(a.svc().chat(id).online());
        assertEquals(0, count("SELECT count(*) FROM message WHERE conversation_id = ?", id));

        U c = person();
        U d = person("Dana Locked");
        long closed = chatBetween(c, d);
        lock(d.id());
        assertEquals("This account is locked. You can't message it.", refused(() -> c.svc().send(closed, "hi")).getMessage());
        Chat shown = c.svc().chat(closed);
        assertEquals(Access.LOCKED, shown.access());
        assertFalse(shown.online());
        assertEquals("Dana Locked", shown.title());
        delete(d.id());
        assertEquals("Deleted account", c.svc().chat(closed).title());
        assertEquals(Access.LOCKED, c.svc().chat(closed).access());
    }

    @Test
    void anEncryptedConversationRefusesPlainMessagesAndStoresNothing() throws IOException {
        U a = person();
        U b = person();
        long groupId = group("Secret " + unique(), true, a.id(), b.id());
        ServiceException e = refused(() -> a.svc().send(groupId, "plain text"));
        assertEquals(Code.RULE, e.code());
        assertEquals("Messages in encrypted groups must be sent encrypted.", e.getMessage());
        assertEquals(0, count("SELECT count(*) FROM message WHERE conversation_id = ?", groupId));
        assertTrue(a.svc().chat(groupId).encrypted());
    }

    @Test
    void messagesAreDeliveredAtOnceToAnOnlineRecipientAndLaterToAnOfflineOne() throws IOException {
        U a = person();
        U b = person();
        long id = chatBetween(a, b);

        Message now = a.svc().send(id, "you are online");
        assertEquals(Delivery.DELIVERED, now.delivery());
        assertNotNull(now.deliveredAt());
        assertEquals("true", text("SELECT (delivered_at = sent_at)::text FROM message WHERE id = ?", now.id()));

        b.svc().signOut();
        Message later = a.svc().send(id, "you are away");
        assertEquals(Delivery.WAITING, later.delivery());
        assertNull(later.deliveredAt());
        assertNull(text("SELECT delivered_at::text FROM message WHERE id = ?", later.id()));
        assertEquals(Delivery.WAITING, a.svc().messages(id).get(1).delivery());

        b.svc().signIn(b.username(), "secret123");
        Message delivered = a.svc().messages(id).get(1);
        assertEquals(Delivery.DELIVERED, delivered.delivery());
        assertNotNull(delivered.deliveredAt());
        assertFalse(delivered.deliveredAt().isBefore(delivered.sentAt()));

        // only messages TO me are delivered by my sign in: my own waiting message to B stays waiting
        a.svc().signOut();
        Message toB = b.svc().send(id, "a reply to someone away");
        assertEquals(Delivery.WAITING, toB.delivery());
        b.svc().signOut();
        b.svc().signIn(b.username(), "secret123");
        assertEquals(Delivery.WAITING, b.svc().messages(id).get(2).delivery());
    }

    @Test
    void groupMessagesAreSentAndNeverWaiting() throws IOException {
        U a = person();
        U b = person();
        long groupId = group("Group " + unique(), false, a.id(), b.id());
        Message m = a.svc().send(groupId, "hello group");
        assertEquals(Delivery.SENT, m.delivery());
        assertNull(m.deliveredAt());
        assertNull(text("SELECT delivered_at::text FROM message WHERE id = ?", m.id()));
        b.svc().signOut();
        b.svc().signIn(b.username(), "secret123");
        assertNull(text("SELECT delivered_at::text FROM message WHERE id = ?", m.id()), "sign in delivers private messages only");
        assertTrue(a.svc().chat(groupId).group());
        assertFalse(a.svc().chat(groupId).online());
        assertEquals("You: hello group", a.svc().chat(groupId).preview());
        assertEquals(a.fullName().split(" ")[0] + ": hello group", b.svc().chat(groupId).preview());
    }

    // ------------------------------------------------------------------ 5. events over sockets

    @Test
    void membersHearAboutNewMessagesAndSendersAboutDelivery() throws Exception {
        ServiceRegistry registry = new ServiceRegistry();
        registry.register(UserService.class, Role.USER, s -> new UserServiceImpl(s, db, accounts, hub, new SignInGuard()));
        try (TcpServer server = new TcpServer(0, new Dispatcher(registry), hub)) {
            server.start();
            try (RpcClient ca = new RpcClient("localhost", server.boundPort()); RpcClient cb = new RpcClient("localhost", server.boundPort());
                 RpcClient cc = new RpcClient("localhost", server.boundPort()); RpcClient cd = new RpcClient("localhost", server.boundPort())) {
                events(ca, cb, cc, cd);
            }
        }
    }

    private void events(RpcClient ca, RpcClient cb, RpcClient cc, RpcClient cd) throws Exception {
        List<ServerEvent> ea = Collections.synchronizedList(new ArrayList<>());
        List<ServerEvent> eb = Collections.synchronizedList(new ArrayList<>());
        List<ServerEvent> ec = Collections.synchronizedList(new ArrayList<>());
        List<ServerEvent> ed = Collections.synchronizedList(new ArrayList<>());
        ca.onEvent(ea::add);
        cb.onEvent(eb::add);
        cc.onEvent(ec::add);
        cd.onEvent(ed::add);
        UserService a = ca.service(UserService.class), b = cb.service(UserService.class);
        UserService c = cc.service(UserService.class), d = cd.service(UserService.class);
        String na = unique(), nb = unique(), nc = unique(), nd = unique();
        long ia = a.register(na, "Ev A", na + "@example.com", null, null, "Other", "secret123", "secret123").id();
        long ib = b.register(nb, "Ev B", nb + "@example.com", null, null, "Other", "secret123", "secret123").id();
        long ic = c.register(nc, "Ev C", nc + "@example.com", null, null, "Other", "secret123", "secret123").id();
        d.register(nd, "Ev D", nd + "@example.com", null, null, "Other", "secret123", "secret123");

        // private: the other person and my other windows hear MESSAGE with the conversation id
        long priv = a.chatWith(ib).id();
        a.send(priv, "hello B");
        assertTrue(heard(eb, Type.MESSAGE, priv), "B " + eb);
        assertTrue(heard(ea, Type.MESSAGE, priv), "A's own windows " + ea);
        assertFalse(ec.stream().anyMatch(e -> e.type() == Type.MESSAGE), "C is not in the chat");

        // group: every active member hears it, nobody else
        long groupId = group("Events " + unique(), false, ia, ib, ic);
        ea.clear();
        eb.clear();
        ec.clear();
        ed.clear();
        a.send(groupId, "hello group");
        assertTrue(heard(eb, Type.MESSAGE, groupId), "B " + eb);
        assertTrue(heard(ec, Type.MESSAGE, groupId), "C " + ec);
        assertTrue(heard(ea, Type.MESSAGE, groupId), "A " + ea);
        Thread.sleep(100);
        assertFalse(ed.stream().anyMatch(e -> e.type() == Type.MESSAGE), "D is not a member");
        execute("UPDATE conversation_member SET left_at = now() WHERE conversation_id = ? AND user_id = ?", groupId, ic);
        ec.clear();
        eb.clear();
        a.send(groupId, "after C left");
        assertTrue(heard(eb, Type.MESSAGE, groupId));
        Thread.sleep(100);
        assertFalse(ec.stream().anyMatch(e -> e.type() == Type.MESSAGE), "a member who left hears nothing");

        // delivery: B is away, A writes, B signs in, A is told
        b.signOut();
        Message waiting = a.send(priv, "are you there?");
        assertEquals(Delivery.WAITING, waiting.delivery());
        ea.clear();
        b.signIn(nb, "secret123");
        assertTrue(heard(ea, Type.DELIVERY, priv), "A hears DELIVERY " + ea);
        assertEquals(Delivery.DELIVERED, a.messages(priv).get(1).delivery());
    }

    private static boolean heard(List<ServerEvent> events, Type type, long targetId) throws InterruptedException {
        BooleanSupplier seen = () -> events.stream().anyMatch(e -> e.type() == type && e.targetId() == targetId);
        long end = System.nanoTime() + 2_000_000_000L;
        while (System.nanoTime() < end) {
            if (seen.getAsBoolean()) {
                return true;
            }
            Thread.sleep(20);
        }
        return seen.getAsBoolean();
    }

    // ------------------------------------------------------------------ 6. delete

    @Test
    void deleteHidesForMeOnlyAndChecksEveryId() throws IOException {
        U a = person();
        U b = person();
        U c = person();
        long id = chatBetween(a, b);
        long other = chatBetween(a, c);
        long m1 = a.svc().send(id, "one").id();
        long m2 = b.svc().send(id, "two").id();
        long m3 = a.svc().send(id, "three").id();
        long foreign = a.svc().send(other, "elsewhere").id();

        assertEquals("Select at least one message.", refused(() -> b.svc().delete(id, List.of())).getMessage());
        assertEquals("Select at least one message.", refused(() -> b.svc().delete(id, null)).getMessage());
        List<Long> many = new ArrayList<>();
        for (long i = 1; i <= 501; i++) {
            many.add(i);
        }
        assertEquals("Select at most 500 messages.", refused(() -> b.svc().delete(id, many)).getMessage());
        assertEquals("That message is no longer in this chat.", refused(() -> b.svc().delete(id, List.of(Long.MAX_VALUE))).getMessage());
        assertEquals("That message is no longer in this chat.", refused(() -> b.svc().delete(id, List.of(foreign))).getMessage());
        assertEquals("That message is no longer in this chat.", refused(() -> b.svc().delete(id, List.of(m1, foreign))).getMessage());
        assertEquals(List.of("one", "two", "three"), texts(b.svc().messages(id)), "nothing was hidden by the failed tries");

        b.svc().delete(id, List.of(m1, m1));
        assertEquals(List.of("two", "three"), texts(b.svc().messages(id)));
        assertEquals(List.of("one", "two", "three"), texts(a.svc().messages(id)), "the other person still sees everything");
        assertEquals("That message is no longer in this chat.", refused(() -> b.svc().delete(id, List.of(m1))).getMessage(), "hidden twice");
        a.svc().delete(id, List.of(m2, m3));
        assertEquals(List.of("one"), texts(a.svc().messages(id)));
        assertEquals(1, count("SELECT count(*) FROM hidden_message WHERE user_id = ? AND message_id = ?", b.id(), m1));
    }

    // ------------------------------------------------------------------ 7. clear history

    @Test
    void clearHistoryIsPrivateAndTheChatFollowsTheVisibleMessages() throws IOException {
        U a = person("Ann Clear");
        U b = person("Ben Clear");
        long id = chatBetween(a, b);
        a.svc().send(id, "first");
        b.svc().send(id, "second");
        a.svc().send(id, "third");
        assertEquals("You: third", a.svc().chat(id).preview());

        a.svc().clearHistory(id);
        assertTrue(a.svc().messages(id).isEmpty());
        assertEquals(List.of("first", "second", "third"), texts(b.svc().messages(id)));
        Chat cleared = a.svc().chat(id);
        assertEquals("No messages yet", cleared.preview());
        assertEquals(createdAt(id), cleared.lastActivity(), "without messages the creation time is the activity");
        assertEquals("third", b.svc().chat(id).preview(), "B still sees A's last message");

        b.svc().send(id, "after the clear");
        assertEquals(List.of("after the clear"), texts(a.svc().messages(id)));
        assertEquals("after the clear", a.svc().chat(id).preview());
        assertEquals(4, b.svc().messages(id).size());
        assertEquals("You: after the clear", b.svc().chat(id).preview());
    }

    // ------------------------------------------------------------------ chat list: filter, order, preview

    @Test
    void theChatListIsFilteredSortedAndHasShortPreviews() throws IOException {
        U me = person("Owner");
        U old = person("Zed Older");
        U recent = person("Amy Recent");
        long oldChat = chatBetween(me, old);
        long recentChat = chatBetween(me, recent);
        me.svc().send(oldChat, "oldest");
        me.svc().send(recentChat, "y".repeat(300));
        long groupId = group("Zebra Club " + unique(), false, old.id(), me.id());
        old.svc().send(groupId, "newest in group");

        List<Chat> all = me.svc().chats("");
        assertEquals(groupId, all.get(0).id(), "the group has the newest message");
        assertEquals(recentChat, all.get(1).id());
        assertEquals(oldChat, all.get(2).id());
        assertEquals(120, all.get(1).preview().length(), "long previews are cut");
        assertTrue(all.get(1).preview().startsWith("You: yyy"));
        assertEquals("Zed: newest in group", all.get(0).preview());
        assertEquals(List.of(oldChat), me.svc().chats("  OLDER ").stream().map(Chat::id).toList());
        assertEquals(List.of(recentChat), me.svc().chats("amy").stream().map(Chat::id).toList());
        assertEquals(List.of(groupId), me.svc().chats("zebra club").stream().map(Chat::id).toList());
        assertTrue(me.svc().chats("nothing like this").isEmpty());
        assertEquals(3, me.svc().chats(null).size());
    }

    // ------------------------------------------------------------------ 8. search

    @Test
    void searchMatchesLiterallyIgnoringCaseAndRespectsWhatIsHidden() throws IOException {
        U a = person();
        U b = person();
        long id = chatBetween(a, b);
        a.svc().send(id, "Nguy\u1EC5n V\u0103n is here");
        a.svc().send(id, "I am 100% sure");
        b.svc().send(id, "a_b under_score");
        a.svc().send(id, "back\\slash path");
        b.svc().send(id, "Hello WORLD @maya");
        a.svc().send(id, "plain filler");

        assertEquals(List.of("Nguy\u1EC5n V\u0103n is here"), hits(a.svc().search(id, "nguy\u1EC5n")));
        assertEquals(List.of("Nguy\u1EC5n V\u0103n is here"), hits(a.svc().search(id, "  Nguy\u1EC5n  ")));
        assertEquals(List.of("Hello WORLD @maya"), hits(a.svc().search(id, "hello world")));
        assertEquals(List.of("Hello WORLD @maya"), hits(a.svc().search(id, "@maya")), "a leading @ is part of the text");
        assertEquals(List.of("I am 100% sure"), hits(a.svc().search(id, "%")));
        assertEquals(List.of("a_b under_score"), hits(a.svc().search(id, "_")));
        assertEquals(List.of("back\\slash path"), hits(a.svc().search(id, "\\")));
        assertTrue(a.svc().search(id, "%%").isEmpty());
        assertTrue(a.svc().search(id, "").isEmpty());
        assertTrue(a.svc().search(id, "   ").isEmpty());
        assertTrue(a.svc().search(id, null).isEmpty());

        List<SearchHit> two = a.svc().search(id, "s");
        for (int i = 1; i < two.size(); i++) {
            assertFalse(two.get(i - 1).message().sentAt().isAfter(two.get(i).message().sentAt()), "oldest first");
        }
        assertEquals(b.fullName(), two.get(0).conversationTitle());
        assertEquals(id, two.get(0).conversationId());

        // hidden and cleared messages are not found; the other person still finds them
        long hidden = b.svc().messages(id).stream().filter(m -> m.text().startsWith("Hello")).findFirst().orElseThrow().id();
        b.svc().delete(id, List.of(hidden));
        assertTrue(b.svc().search(id, "hello").isEmpty());
        assertEquals(1, a.svc().search(id, "hello").size());
        a.svc().clearHistory(id);
        assertTrue(a.svc().search(id, "hello").isEmpty());
        assertTrue(a.svc().searchAll("hello").isEmpty());
        assertEquals(1, b.svc().search(id, "sure").size());
    }

    private static LocalDateTime createdAt(long chatId) {
        return db.read(c -> {
            try (var ps = c.prepareStatement("SELECT created_at FROM conversation WHERE id = ?")) {
                ps.setLong(1, chatId);
                try (var rs = ps.executeQuery()) {
                    rs.next();
                    return Times.dateTime(rs, "created_at");
                }
            }
        });
    }

    private static List<String> hits(List<SearchHit> hits) {
        return hits.stream().map(h -> h.message().text()).toList();
    }

    @Test
    void searchAllCoversMyActiveChatsNewestFirstAndNeverOtherPeoplesChats() throws IOException {
        U a = person();
        U b = person();
        U c = person();
        String token = "tok" + unique();
        long ab = chatBetween(a, b);
        long bc = chatBetween(b, c);
        long groupId = group("Search " + unique(), false, a.id(), c.id());
        a.svc().send(ab, token + " one");
        c.svc().send(groupId, token + " two");
        b.svc().send(bc, token + " private between b and c");
        a.svc().send(ab, token + " three");

        List<SearchHit> found = a.svc().searchAll(token.toUpperCase());
        assertEquals(List.of(token + " three", token + " two", token + " one"), hits(found), "newest first");
        assertEquals(List.of(ab, groupId, ab), found.stream().map(SearchHit::conversationId).toList());
        assertEquals(b.fullName(), found.get(0).conversationTitle());
        assertEquals(1, c.svc().searchAll(token + " private").size());
        assertEquals(0, a.svc().searchAll(token + " private").size(), "A is not in the chat of B and C");
        assertTrue(a.svc().searchAll("").isEmpty());
        assertTrue(a.svc().searchAll(null).isEmpty());

        // a conversation I left is not searched
        execute("UPDATE conversation_member SET left_at = now() WHERE conversation_id = ? AND user_id = ?", groupId, a.id());
        assertEquals(2, a.svc().searchAll(token).size());
    }

    @Test
    void encryptedConversationsAreNotSearchedOnTheServer() throws IOException {
        U a = person();
        U b = person();
        long groupId = group("Hidden " + unique(), true, a.id(), b.id());
        execute("INSERT INTO message (conversation_id, sender_id, content) VALUES (?, ?, ?)", groupId, a.id(), "plain before encryption zebra");
        execute("INSERT INTO message (conversation_id, sender_id, content, key_version) VALUES (?, ?, ?, 1)", groupId, a.id(), "zebracipher");
        assertTrue(a.svc().search(groupId, "zebra").isEmpty());
        assertTrue(a.svc().searchAll("zebra").isEmpty());
        assertEquals(2, a.svc().messages(groupId).size(), "the history itself is still returned");
    }

    @Test
    void searchShowsAtMost200HitsAndTheQueryIsCutTo100Characters() throws IOException {
        U a = person();
        U b = person();
        long id = chatBetween(a, b);
        String token = "cap" + unique();
        execute("INSERT INTO message (conversation_id, sender_id, content, sent_at) "
                + "SELECT ?, ?, ? || ' ' || g, now() - (g || ' seconds')::interval FROM generate_series(1, 230) AS g", id, a.id(), token);
        List<SearchHit> inChat = a.svc().search(id, token);
        assertEquals(200, inChat.size());
        assertEquals(token + " 200", inChat.getFirst().message().text(), "the 30 oldest are the ones left out");
        assertEquals(token + " 1", inChat.getLast().message().text(), "the newest is there, listed last");
        assertEquals(200, a.svc().searchAll(token).size());
        assertEquals(230, a.svc().messages(id).size());
        List<SearchHit> top = a.svc().searchAll(token);
        assertTrue(top.get(0).message().sentAt().isAfter(top.get(199).message().sentAt()), "newest first");
        String longQuery = token + " 1 " + "z".repeat(200);
        assertTrue(a.svc().search(id, longQuery).isEmpty());
        assertEquals(1, a.svc().search(id, token + " 230").size());
    }

    @Test
    void aLongHistoryReturnsOnlyTheNewestMessagesSoTheReplyStillArrives() throws Exception {
        U a = person();
        U b = person();
        long many = chatBetween(a, b);
        execute("INSERT INTO message (conversation_id, sender_id, content, sent_at) "
                + "SELECT ?, ?, 'n' || g, now() - (g || ' seconds')::interval FROM generate_series(1, 2100) AS g", many, a.id());
        List<Message> shown = a.svc().messages(many);
        assertEquals(2000, shown.size());
        assertEquals("n2000", shown.getFirst().text(), "oldest first, and the 100 oldest are left out");
        assertEquals("n1", shown.getLast().text());

        U c = person();
        long heavy = chatBetween(a, c);
        execute("INSERT INTO message (conversation_id, sender_id, content, sent_at) "
                + "SELECT ?, ?, repeat(?, 1999) || g % 10, now() - (g || ' seconds')::interval FROM generate_series(1, 800) AS g",
                heavy, a.id(), "\u1EC7");                  // about 4.8 MB of Vietnamese text: over the 4 MB limit
        List<Message> long_ = a.svc().messages(heavy);
        assertTrue(long_.size() > 300 && long_.size() < 800, "trimmed by size: " + long_.size());
        assertTrue(long_.getLast().text().endsWith("1"), "the newest stays");

        var bytes = new ByteArrayOutputStream();
        try (var out = new ObjectOutputStream(bytes)) {
            Wire.write(out, Reply.ok(1, new java.util.ArrayList<>(long_)));
        }
        Wire.read(Wire.input(new java.io.ByteArrayInputStream(bytes.toByteArray())));   // the client accepts it
    }

    // ------------------------------------------------------------------ 9. the encrypted sample group

    @Test
    void encryptedMessagesComeBackAsStoredAndPreviewsNeverShowCiphertext() throws IOException {
        List<Long> encrypted = longs("SELECT id FROM conversation WHERE is_encrypted ORDER BY id");
        assertTrue(encrypted.size() >= 2, "the sample data has encrypted groups");
        int checked = 0;
        for (long chatId : encrypted) {
            for (long member : longs("SELECT user_id FROM conversation_member WHERE conversation_id = ? AND left_at IS NULL", chatId)) {
                UserServiceImpl svc = asUser(member);
                List<Message> history = svc.messages(chatId);
                List<Message> secret = history.stream().filter(Message::encrypted).toList();
                if (secret.isEmpty()) {
                    continue;
                }
                for (Message m : secret) {
                    assertEquals(text("SELECT content FROM message WHERE id = ?", m.id()), m.text(), "ciphertext is untouched");
                    assertEquals(Integer.valueOf(text("SELECT key_version FROM message WHERE id = ?", m.id())), m.keyVersion());
                }
                Chat chat = svc.chat(chatId);
                assertTrue(chat.encrypted());
                Message last = history.get(history.size() - 1);
                if (last.encrypted()) {
                    assertTrue(chat.preview().endsWith("Encrypted message"), chat.preview());
                    assertFalse(chat.preview().contains(last.text()));
                }
                for (Chat any : svc.chats("")) {
                    assertFalse(any.preview().contains(secret.get(0).text()), "no ciphertext in any preview");
                }
                checked++;
            }
        }
        assertTrue(checked > 0, "some member sees encrypted messages");
    }

    @Test
    void anEncryptedLastMessageGivesTheEncryptedPreview() throws IOException {
        U a = person("Eve Cipher");
        U b = person();
        long groupId = group("Cipher " + unique(), true, a.id(), b.id());
        execute("INSERT INTO message (conversation_id, sender_id, content, key_version) VALUES (?, ?, ?, 1)", groupId, a.id(), "Q0lQSEVSVEVYVA==");
        assertEquals("You: Encrypted message", a.svc().chat(groupId).preview());
        assertEquals("Eve: Encrypted message", b.svc().chat(groupId).preview());
        Message m = b.svc().messages(groupId).get(0);
        assertEquals("Q0lQSEVSVEVYVA==", m.text());
        assertTrue(m.encrypted());
        assertEquals(Integer.valueOf(1), m.keyVersion());
        assertEquals(Delivery.SENT, m.delivery());
    }

    // ------------------------------------------------------------------ 10. signed out

    @Test
    void everyMethodNeedsASignedInUser() throws IOException {
        UserServiceImpl svc = serviceFor(session());
        List<Consumer<UserService>> calls = List.of(s -> s.chats(""), s -> s.chat(1), s -> s.chatWith(1), s -> s.messages(1),
                s -> s.send(1, "x"), s -> s.delete(1, List.of(1L)), s -> s.clearHistory(1), s -> s.search(1, "x"),
                s -> s.searchAll("x"));
        assertEquals(9, calls.size());
        for (Consumer<UserService> call : calls) {
            ServiceException e = assertThrows(ServiceException.class, () -> call.accept(svc));
            assertEquals(Code.NOT_SIGNED_IN, e.code());
            assertEquals("Please sign in first.", e.getMessage());
        }
    }
}
