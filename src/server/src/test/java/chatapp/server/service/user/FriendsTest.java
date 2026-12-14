package chatapp.server.service.user;

import chatapp.common.ServiceException;
import chatapp.common.ServiceException.Code;
import chatapp.common.dto.admin.UserForm;
import chatapp.common.dto.user.Views.Account;
import chatapp.common.dto.user.Views.Person;
import chatapp.common.dto.user.Views.Relation;
import chatapp.common.dto.user.Views.Request;
import chatapp.common.enums.AccountStatus;
import chatapp.common.net.RpcClient;
import chatapp.common.net.ServerEvent;
import chatapp.common.net.ServerEvent.Type;
import chatapp.common.service.UserService;
import chatapp.server.dao.AccountDao;
import chatapp.server.dao.DbTestBase;
import chatapp.server.network.Dispatcher;
import chatapp.server.network.EventHub;
import chatapp.server.network.Role;
import chatapp.server.network.ServiceRegistry;
import chatapp.server.network.Session;
import chatapp.server.network.TcpServer;
import chatapp.server.service.PasswordHasher;
import chatapp.server.service.SignInGuard;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.ObjectOutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** F06-F09 on the real database. Tests register their own people (unique names) and never change sample users. */
class FriendsTest extends DbTestBase {

    private static final AtomicInteger NEXT = new AtomicInteger();

    private final EventHub hub = new EventHub();
    private final AccountDao accounts = new AccountDao();

    /** A person with their own connection. */
    private record U(UserServiceImpl svc, Session session, long id, String username, String fullName) {
    }

    // ------------------------------------------------------------------ helpers

    private static String unique() {
        return "f" + System.nanoTime() % 1_000_000_000L + "x" + NEXT.incrementAndGet();
    }

    private Session session() throws IOException {
        return new Session(new ObjectOutputStream(new ByteArrayOutputStream()), () -> { }, hub, "local");
    }

    private UserServiceImpl serviceFor(Session s) {
        return new UserServiceImpl(s, db, accounts, hub, new SignInGuard(), 0);
    }

    /** A new account, registered and signed in on its own connection. */
    private U person(String fullName) throws IOException {
        String name = unique();
        Session s = session();
        UserServiceImpl svc = serviceFor(s);
        Account a = svc.register(name, fullName, name + "@example.com", null, null, "Other", "secret123", "secret123");
        return new U(svc, s, a.id(), name, fullName);
    }

    private U person() throws IOException {
        return person("Friend " + NEXT.incrementAndGet());
    }

    /** An existing account (sample data), signed in without a password check. */
    private UserServiceImpl asUser(long id) throws IOException {
        Session s = session();
        s.signIn(id, Role.USER);
        return serviceFor(s);
    }

    @Test
    void aDroppedConnectionTellsFriendsThePersonWentOffline() throws Exception {
        var factory = UserServiceImpl.factory(db, accounts, hub, new SignInGuard());
        U watcher = person();
        U leaver = person();
        befriend(watcher, leaver);
        var bytes = new ByteArrayOutputStream();
        Session listening = new Session(new ObjectOutputStream(bytes), () -> { }, hub, "local");
        listening.signIn(watcher.id(), Role.USER);
        factory.apply(listening);

        leaver.session().close();                       // the app was closed: no signOut call

        var events = new java.util.ArrayList<ServerEvent>();
        try (var in = new java.io.ObjectInputStream(new java.io.ByteArrayInputStream(bytes.toByteArray()))) {
            while (true) {
                events.add((ServerEvent) in.readObject());
            }
        } catch (java.io.EOFException end) {
            // all read
        }
        assertEquals(List.of(new ServerEvent(ServerEvent.Type.PRESENCE, leaver.id())), events);
    }

    private static void befriend(U a, U b) {
        a.svc().sendRequest(b.id());
        b.svc().acceptFrom(a.id());
    }

    private static ServiceException refused(Runnable call) {
        ServiceException e = assertThrows(ServiceException.class, call::run);
        assertEquals(Code.RULE, e.code());
        return e;
    }

    private static List<Long> ids(List<Person> people) {
        return people.stream().map(Person::id).toList();
    }

    private static Person only(List<Person> people, long id) {
        return people.stream().filter(p -> p.id() == id).findFirst().orElseThrow(() -> new AssertionError("missing " + id));
    }

    private void lock(long id) {
        boolean changed = db.tx(c -> accounts.changeStatus(c, id, AccountStatus.ACTIVE, AccountStatus.LOCKED));
        assertTrue(changed);
    }

    private void delete(long id) {
        boolean deleted = db.tx(c -> accounts.softDelete(c, id));
        assertTrue(deleted);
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

    // ------------------------------------------------------------------ 1. sample data against SQL

    @Test
    void listsMatchTheDatabaseForEverySampleUser() throws IOException {
        List<Long> users = longs("SELECT id FROM user_account WHERE system_role = 'USER' AND status <> 'DELETED' ORDER BY id");
        assertTrue(users.size() > 3, "the sample data has users");
        int withFriends = 0;
        for (long me : users) {
            UserServiceImpl svc = asUser(me);
            List<Long> friends = longs("SELECT u.id FROM friendship f JOIN user_account u ON u.id = "
                    + "CASE WHEN f.user_id1 = ? THEN f.user_id2 ELSE f.user_id1 END WHERE (f.user_id1 = ? OR f.user_id2 = ?) "
                    + "AND u.status <> 'DELETED' ORDER BY lower(u.full_name), lower(u.username), u.id", me, me, me);
            List<Long> received = longs("SELECT r.id FROM friend_request r JOIN user_account u ON u.id = r.sender_id "
                    + "WHERE r.receiver_id = ? AND r.status = 'PENDING' AND u.status <> 'DELETED' "
                    + "ORDER BY r.created_at DESC, r.id DESC", me);
            List<Long> sent = longs("SELECT r.id FROM friend_request r JOIN user_account u ON u.id = r.receiver_id "
                    + "WHERE r.sender_id = ? AND r.status = 'PENDING' AND u.status <> 'DELETED' "
                    + "ORDER BY r.created_at DESC, r.id DESC", me);

            List<Person> listed = svc.friends("");
            assertEquals(friends, ids(listed), "friends of " + me);
            assertTrue(listed.stream().allMatch(p -> p.relation() == Relation.FRIEND && p.since() != null));
            assertEquals(received, svc.requests("").stream().map(Request::id).toList(), "requests of " + me);
            assertTrue(svc.requests("").stream().allMatch(r -> r.sender().relation() == Relation.REQUEST_RECEIVED
                    && r.sender().since() != null && r.sentAt() != null));
            assertEquals(sent, svc.sent().stream().map(Request::id).toList(), "sent by " + me);
            assertTrue(svc.sent().stream().allMatch(r -> r.sender().relation() == Relation.REQUEST_SENT));
            assertTrue(svc.online("").size() <= listed.size());
            if (!friends.isEmpty()) {
                withFriends++;
            }
        }
        assertTrue(withFriends > 0, "somebody in the sample data has friends");
    }

    // ------------------------------------------------------------------ 2. filtering

    @Test
    void filterByNameOrUsernameIgnoringCaseAndAccents() throws IOException {
        U me = person("Owner");
        U vn = person("Nguy\u1EC5n V\u0103n An");
        U plain = person("Plain Friend");
        befriend(me, vn);
        befriend(me, plain);

        assertEquals(List.of(vn.id()), ids(me.svc().friends("Nguy\u1EC5n")));
        assertEquals(List.of(vn.id()), ids(me.svc().friends("nguy\u1EC5n")));
        assertEquals(List.of(vn.id()), ids(me.svc().friends("  NGUY  ")));
        assertEquals(List.of(plain.id()), ids(me.svc().friends("plain")));
        assertEquals(List.of(plain.id()), ids(me.svc().friends(plain.username().toUpperCase())));
        assertEquals(List.of(plain.id()), ids(me.svc().friends("@" + plain.username())), "a leading @ is ignored");
        assertEquals(2, me.svc().friends("").size());
        assertEquals(2, me.svc().friends(null).size());
        assertEquals(2, me.svc().friends("   ").size());
        assertTrue(me.svc().friends("no such person").isEmpty());
    }

    @Test
    void percentUnderscoreAndBackslashMatchOnlyLiterally() throws IOException {
        U me = person("Owner");
        U pct = person("Per%cent Friend");
        U under = person("Under_score Friend");
        U slash = person("Back\\slash Friend");
        U plain = person("Plain Friend");
        for (U other : List.of(pct, under, slash, plain)) {
            befriend(me, other);
        }
        assertEquals(List.of(pct.id()), ids(me.svc().friends("%")));
        assertEquals(List.of(under.id()), ids(me.svc().friends("_")));
        assertEquals(List.of(slash.id()), ids(me.svc().friends("\\")));
        assertEquals(List.of(under.id()), ids(me.svc().friends("r_s")));
        assertTrue(me.svc().friends("%%").isEmpty());
        assertEquals(List.of(slash.id()), ids(me.svc().friends("k\\s")));

        // Find people: the same, checked against a plain substring test in SQL
        List<Long> expected = longs("SELECT id FROM user_account WHERE system_role = 'USER' AND status <> 'DELETED' "
                + "AND id <> ? AND (strpos(lower(full_name), '%') > 0 OR strpos(lower(username), '%') > 0) "
                + "AND NOT EXISTS (SELECT 1 FROM user_block x WHERE x.blocker_id = user_account.id AND x.blocked_user_id = ?) "
                + "ORDER BY lower(full_name), lower(username), id", me.id(), me.id());
        assertTrue(expected.contains(pct.id()));
        assertEquals(expected, ids(me.svc().findPeople("%")));
    }

    // ------------------------------------------------------------------ 3. the normal flow

    @Test
    void requestAcceptAndUnfriendBothWays() throws IOException {
        U a = person("Alice Flow");
        U b = person("Bob Flow");

        a.svc().sendRequest(b.id());
        List<Request> received = b.svc().requests("");
        assertEquals(1, received.size());
        assertEquals(a.id(), received.get(0).sender().id());
        assertEquals("Alice Flow", received.get(0).sender().fullName());
        assertEquals(Relation.REQUEST_RECEIVED, received.get(0).sender().relation());
        assertNotNull(received.get(0).sender().since());
        assertEquals(1, a.svc().sent().size());
        assertEquals(b.id(), a.svc().sent().get(0).sender().id());
        assertEquals(Relation.REQUEST_SENT, a.svc().sent().get(0).sender().relation());
        assertEquals(received.get(0).id(), a.svc().sent().get(0).id());
        assertTrue(a.svc().requests("").isEmpty());
        assertEquals(1, b.svc().requests("flow").size());
        assertTrue(b.svc().requests("zzz").isEmpty());
        assertEquals(Relation.REQUEST_SENT, only(a.svc().findPeople(b.username()), b.id()).relation());
        assertEquals(Relation.REQUEST_RECEIVED, only(b.svc().findPeople(a.username()), a.id()).relation());

        b.svc().accept(received.get(0).id());
        assertTrue(b.svc().requests("").isEmpty());
        assertTrue(a.svc().sent().isEmpty());
        assertEquals(List.of(b.id()), ids(a.svc().friends("")));
        assertEquals(List.of(a.id()), ids(b.svc().friends("")));
        assertEquals(Relation.FRIEND, a.svc().friends("").get(0).relation());
        assertNotNull(a.svc().friends("").get(0).since());
        assertEquals("ACCEPTED", text("SELECT status FROM friend_request WHERE id = ?", received.get(0).id()));
        assertNotNull(text("SELECT responded_at::text FROM friend_request WHERE id = ?", received.get(0).id()));

        a.svc().unfriend(b.id());                       // the smaller id unfriends
        assertTrue(a.svc().friends("").isEmpty());
        assertTrue(b.svc().friends("").isEmpty());
        assertEquals("You are not friends with this person.", refused(() -> a.svc().unfriend(b.id())).getMessage());
        assertEquals("You are not friends with this person.", refused(() -> b.svc().unfriend(a.id())).getMessage());

        b.svc().sendRequest(a.id());                    // and the other direction
        a.svc().accept(a.svc().requests("").get(0).id());
        assertEquals(List.of(b.id()), ids(a.svc().friends("")));
        b.svc().unfriend(a.id());                       // the larger id unfriends
        assertTrue(a.svc().friends("").isEmpty());
        assertTrue(b.svc().friends("").isEmpty());
    }

    @Test
    void declineClosesTheRequestAndAllowsAnotherOne() throws IOException {
        U a = person();
        U b = person();
        a.svc().sendRequest(b.id());
        long id = b.svc().requests("").get(0).id();
        b.svc().decline(id);
        assertTrue(b.svc().requests("").isEmpty());
        assertTrue(a.svc().sent().isEmpty());
        assertEquals("DECLINED", text("SELECT status FROM friend_request WHERE id = ?", id));
        assertEquals("This request is no longer pending.", refused(() -> b.svc().decline(id)).getMessage());
        assertEquals("This request is no longer pending.", refused(() -> b.svc().accept(id)).getMessage());
        a.svc().sendRequest(b.id());                    // a declined request does not stop a new one
        assertEquals(1, b.svc().requests("").size());
    }

    // ------------------------------------------------------------------ 4. sending a request

    @Test
    void sendingARequestHasExactMessagesForEveryRefusal() throws IOException {
        U a = person();
        U b = person();
        assertEquals("You can't send a friend request to yourself.", refused(() -> a.svc().sendRequest(a.id())).getMessage());
        assertEquals("This account no longer exists.", refused(() -> a.svc().sendRequest(Long.MAX_VALUE)).getMessage());

        U gone = person();
        delete(gone.id());
        assertEquals("This account no longer exists.", refused(() -> a.svc().sendRequest(gone.id())).getMessage());

        U locked = person();
        lock(locked.id());
        assertEquals("This account is locked. You can't send it a friend request.",
                refused(() -> a.svc().sendRequest(locked.id())).getMessage());

        a.svc().sendRequest(b.id());
        assertEquals("Your request is already pending.", refused(() -> a.svc().sendRequest(b.id())).getMessage());
        b.svc().acceptFrom(a.id());
        assertEquals("You are already friends.", refused(() -> a.svc().sendRequest(b.id())).getMessage());
        assertEquals("You are already friends.", refused(() -> b.svc().sendRequest(a.id())).getMessage());

        U c = person();
        a.svc().block(c.id());
        assertEquals("You blocked this person.", refused(() -> a.svc().sendRequest(c.id())).getMessage());
        assertEquals("You can't send a friend request to this person.", refused(() -> c.svc().sendRequest(a.id())).getMessage());
    }

    @Test
    void sendingARequestToSomeoneWhoAskedMeAcceptsIt() throws IOException {
        U a = person();
        U b = person();
        a.svc().sendRequest(b.id());
        b.svc().sendRequest(a.id());
        assertEquals(List.of(a.id()), ids(b.svc().friends("")));
        assertEquals(List.of(b.id()), ids(a.svc().friends("")));
        assertTrue(a.svc().sent().isEmpty());
        assertTrue(b.svc().requests("").isEmpty());
        assertTrue(b.svc().sent().isEmpty());
        assertEquals(0, longs("SELECT id FROM friend_request WHERE status = 'PENDING' AND "
                + "((sender_id = ? AND receiver_id = ?) OR (sender_id = ? AND receiver_id = ?))",
                a.id(), b.id(), b.id(), a.id()).size());
    }

    // ------------------------------------------------------------------ 5. block

    @Test
    void blockRemovesTheFriendshipAndEveryPendingRequest() throws IOException {
        U a = person();
        U b = person();
        U c = person();
        U d = person();
        befriend(a, b);
        c.svc().sendRequest(a.id());
        a.svc().sendRequest(d.id());
        long toD = a.svc().sent().get(0).id();

        a.svc().block(b.id());
        a.svc().block(c.id());
        a.svc().block(d.id());
        assertTrue(a.svc().friends("").isEmpty());
        assertTrue(b.svc().friends("").isEmpty());
        assertTrue(a.svc().requests("").isEmpty());
        assertTrue(c.svc().sent().isEmpty());
        assertTrue(a.svc().sent().isEmpty());
        assertTrue(d.svc().requests("").isEmpty());
        assertEquals("DECLINED", text("SELECT status FROM friend_request WHERE id = ?", toD));
        assertNotNull(text("SELECT responded_at::text FROM friend_request WHERE id = ?", toD));
        assertEquals(3, longs("SELECT blocked_user_id FROM user_block WHERE blocker_id = ?", a.id()).size());

        // B can't find A or ask A again; A still finds B, marked as blocked
        assertTrue(b.svc().findPeople(a.username()).isEmpty());
        assertEquals("You can't send a friend request to this person.", refused(() -> b.svc().sendRequest(a.id())).getMessage());
        Person seen = only(a.svc().findPeople(b.username()), b.id());
        assertEquals(Relation.BLOCKED, seen.relation());
        assertNull(seen.since());
    }

    @Test
    void blockingTwiceAndBlockingBadTargetsHaveExactMessages() throws IOException {
        U a = person();
        U b = person();
        assertEquals("You can't block yourself.", refused(() -> a.svc().block(a.id())).getMessage());
        assertEquals("This account no longer exists.", refused(() -> a.svc().block(Long.MAX_VALUE)).getMessage());
        a.svc().block(b.id());
        assertEquals("You already blocked this person.", refused(() -> a.svc().block(b.id())).getMessage());
        U locked = person();
        lock(locked.id());
        assertEquals("This account is locked. You can only unfriend it.", refused(() -> a.svc().block(locked.id())).getMessage());
        assertEquals(1, longs("SELECT blocked_user_id FROM user_block WHERE blocker_id = ?", a.id()).size());
    }

    // ------------------------------------------------------------------ 6. locked senders

    @Test
    void aRequestFromALockedAccountCanOnlyBeDeclined() throws IOException {
        U a = person();
        U sender = person();
        U other = person();
        sender.svc().sendRequest(a.id());
        long id = a.svc().requests("").get(0).id();
        lock(sender.id());
        Request shown = a.svc().requests("").get(0);
        assertTrue(shown.sender().locked());
        assertFalse(shown.sender().online());
        assertEquals("This account is locked. You can only decline the request.", refused(() -> a.svc().accept(id)).getMessage());
        assertEquals("This account is locked. You can only decline the request.",
                refused(() -> a.svc().acceptFrom(sender.id())).getMessage());
        assertTrue(a.svc().friends("").isEmpty());
        a.svc().decline(id);
        assertTrue(a.svc().requests("").isEmpty());

        // an id that is not mine, not pending, or does not exist
        other.svc().sendRequest(a.id());
        long mine = a.svc().requests("").get(0).id();
        assertEquals("This request is no longer pending.", refused(() -> other.svc().accept(mine)).getMessage());
        assertEquals("This request is no longer pending.", refused(() -> other.svc().decline(mine)).getMessage());
        assertEquals("This request is no longer pending.", refused(() -> a.svc().accept(Long.MAX_VALUE)).getMessage());
        assertEquals("This request is no longer pending.", refused(() -> a.svc().acceptFrom(Long.MAX_VALUE)).getMessage());
        long stranger = person().id();
        assertEquals("This request is no longer pending.", refused(() -> a.svc().acceptFrom(stranger)).getMessage());
        assertEquals(1, a.svc().requests("").size(), "nothing changed");
        assertEquals("This request is no longer pending.", refused(() -> other.svc().acceptFrom(a.id())).getMessage(),
                "my own request is not one I can accept");
    }

    // ------------------------------------------------------------------ 7. deleted and locked

    @Test
    void deletedAccountsNeverAppearAndLockedOnesAreMarked() throws IOException {
        U a = person();
        U deleted = person("Deleted Friend");
        U lockedFriend = person("Locked Friend");
        U pendingDeleted = person("Deleted Asker");
        U askedDeleted = person("Deleted Asked");
        befriend(a, deleted);
        befriend(a, lockedFriend);
        pendingDeleted.svc().sendRequest(a.id());
        a.svc().sendRequest(askedDeleted.id());

        delete(deleted.id());
        delete(pendingDeleted.id());
        delete(askedDeleted.id());
        lock(lockedFriend.id());

        assertEquals(List.of(lockedFriend.id()), ids(a.svc().friends("")));
        Person locked = a.svc().friends("").get(0);
        assertTrue(locked.locked());
        assertFalse(locked.online(), "a locked account is never shown online, even with a connection open");
        assertEquals(Relation.FRIEND, locked.relation());
        assertTrue(a.svc().online("").isEmpty());
        assertTrue(a.svc().requests("").isEmpty());
        assertTrue(a.svc().sent().isEmpty());
        assertFalse(ids(a.svc().findPeople("Deleted")).contains(deleted.id()));
        assertTrue(a.svc().findPeople("Deleted").isEmpty());
        assertTrue(a.svc().findPeople("Locked Friend").get(0).locked());
    }

    // ------------------------------------------------------------------ 8. online, find people

    @Test
    void aFriendIsOnlineOnlyWhileTheyHaveASession() throws IOException {
        U a = person();
        U b = person();
        befriend(a, b);
        assertEquals(List.of(b.id()), ids(a.svc().online("")));
        assertTrue(a.svc().friends("").get(0).online());
        assertEquals(List.of(b.id()), ids(a.svc().online(b.username())));
        assertTrue(a.svc().online("zzzz").isEmpty());

        b.svc().signOut();
        assertTrue(a.svc().online("").isEmpty());
        assertFalse(a.svc().friends("").get(0).online());
        assertEquals(1, a.svc().friends("").size());

        b.svc().signIn(b.username(), "secret123");
        assertEquals(List.of(b.id()), ids(a.svc().online("")));
    }

    @Test
    void findPeopleIsEmptyForABlankQueryAndShowsAtMostFiftyIncludingMyRelations() throws IOException {
        U a = person();
        assertTrue(a.svc().findPeople("").isEmpty());
        assertTrue(a.svc().findPeople("   ").isEmpty());
        assertTrue(a.svc().findPeople(null).isEmpty());
        assertFalse(ids(a.svc().findPeople(a.username())).contains(a.id()), "never me");

        String token = "Bulk" + unique();
        String hash = PasswordHasher.hash("secret123");
        db.tx(c -> {
            for (int i = 0; i < 60; i++) {
                String name = unique();
                accounts.insertUser(c, new UserForm(token + " " + String.format("%02d", i), name, name + "@example.com",
                        null, null, "Other", null), hash);
            }
            return null;
        });
        List<Person> found = a.svc().findPeople(token);
        assertEquals(50, found.size());
        assertTrue(found.stream().allMatch(p -> p.relation() == Relation.NONE && p.since() == null));
        assertEquals(token + " 00", found.get(0).fullName(), "sorted by name");
        assertEquals(token + " 49", found.get(49).fullName());

        U friend = person("Relation Friend");
        U asked = person("Relation Asked");
        U asker = person("Relation Asker");
        U blocked = person("Relation Blocked");
        U stranger = person("Relation Stranger");
        befriend(a, friend);
        a.svc().sendRequest(asked.id());
        asker.svc().sendRequest(a.id());
        a.svc().block(blocked.id());
        List<Person> related = a.svc().findPeople("Relation ");
        assertEquals(Relation.FRIEND, only(related, friend.id()).relation());
        assertNotNull(only(related, friend.id()).since());
        assertEquals(Relation.REQUEST_SENT, only(related, asked.id()).relation());
        assertEquals(Relation.REQUEST_RECEIVED, only(related, asker.id()).relation());
        assertEquals(Relation.BLOCKED, only(related, blocked.id()).relation());
        assertEquals(Relation.NONE, only(related, stranger.id()).relation());
        assertEquals(5, related.size());
    }

    // ------------------------------------------------------------------ 9. events over real sockets

    @Test
    void peopleAreToldAboutFriendsAndPresenceChanges() throws Exception {
        ServiceRegistry registry = new ServiceRegistry();
        registry.register(UserService.class, Role.USER, s -> new UserServiceImpl(s, db, accounts, hub, new SignInGuard()));
        try (TcpServer server = new TcpServer(0, new Dispatcher(registry), hub)) {
            server.start();
            try (RpcClient clientA = new RpcClient("localhost", server.boundPort());
                 RpcClient clientB = new RpcClient("localhost", server.boundPort())) {
                events(clientA, clientB);
            }
        }
    }

    private void events(RpcClient clientA, RpcClient clientB) throws Exception {
        {
            List<ServerEvent> eventsA = Collections.synchronizedList(new ArrayList<>());
            List<ServerEvent> eventsB = Collections.synchronizedList(new ArrayList<>());
            clientA.onEvent(eventsA::add);
            clientB.onEvent(eventsB::add);
            UserService a = clientA.service(UserService.class);
            UserService b = clientB.service(UserService.class);
            String nameA = unique(), nameB = unique();
            long idA = a.register(nameA, "Event A", nameA + "@example.com", null, null, "Other", "secret123", "secret123").id();
            long idB = b.register(nameB, "Event B", nameB + "@example.com", null, null, "Other", "secret123", "secret123").id();

            // a request: both people hear FRIENDS with the id of the person who acted
            a.sendRequest(idB);
            assertTrue(heard(eventsB, Type.FRIENDS, idA), "B hears the request " + eventsB);
            assertTrue(heard(eventsA, Type.FRIENDS, idA), "A's other windows hear it too " + eventsA);

            eventsA.clear();
            eventsB.clear();
            b.acceptFrom(idA);
            assertTrue(heard(eventsA, Type.FRIENDS, idB), "A hears the accept " + eventsA);
            assertTrue(heard(eventsB, Type.FRIENDS, idB));

            // presence: B is A's friend now and hears when A signs out and in
            eventsB.clear();
            a.signOut();
            assertTrue(heard(eventsB, Type.PRESENCE, idA), "B hears A go offline " + eventsB);
            assertTrue(b.online("").isEmpty());
            eventsB.clear();
            a.signIn(nameA, "secret123");
            assertTrue(heard(eventsB, Type.PRESENCE, idA), "B hears A come online " + eventsB);
            assertEquals(List.of(idA), ids(b.online("")));

            // blocking
            eventsB.clear();
            a.block(idB);
            assertTrue(heard(eventsB, Type.FRIENDS, idA), "B hears the block " + eventsB);

            // nobody who is not a friend hears presence
            eventsB.clear();
            a.signOut();
            a.signIn(nameA, "secret123");
            Thread.sleep(150);
            assertFalse(eventsB.stream().anyMatch(e -> e.type() == Type.PRESENCE), "no longer friends: " + eventsB);
        }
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

    // ------------------------------------------------------------------ 10. signed out, unicode

    @Test
    void everyMethodNeedsASignedInUser() throws IOException {
        UserServiceImpl svc = serviceFor(session());
        List<Consumer<UserService>> calls = List.of(
                s -> s.friends(""), s -> s.online(""), s -> s.requests(""), s -> s.sent(), s -> s.findPeople("a"),
                s -> s.accept(1), s -> s.acceptFrom(1), s -> s.decline(1), s -> s.unfriend(1), s -> s.block(1),
                s -> s.sendRequest(1));
        assertEquals(11, calls.size());
        for (Consumer<UserService> call : calls) {
            ServiceException e = assertThrows(ServiceException.class, () -> call.accept(svc));
            assertEquals(Code.NOT_SIGNED_IN, e.code());
            assertEquals("Please sign in first.", e.getMessage());
        }
    }

    @Test
    void namesWithAccentsAndEmojiAreSearchableAndReturnedAsStored() throws IOException {
        U a = person();
        String stored = "Tr\u1EA7n Th\u1ECB H\u1EA3i \uD83D\uDE00 <b>x</b>";
        U vn = person(stored);
        befriend(a, vn);
        assertEquals(stored, a.svc().friends("").get(0).fullName());
        assertEquals(List.of(vn.id()), ids(a.svc().friends("\uD83D\uDE00")));
        assertEquals(List.of(vn.id()), ids(a.svc().friends("h\u1EA3i")));
        assertEquals(List.of(vn.id()), ids(a.svc().friends("<b>")));
        assertEquals(stored, only(a.svc().findPeople("\uD83D\uDE00"), vn.id()).fullName());
        assertEquals(stored, vn.svc().me().fullName());
    }
}
