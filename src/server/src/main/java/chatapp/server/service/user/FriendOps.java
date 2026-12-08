package chatapp.server.service.user;

import chatapp.common.ServiceException;
import chatapp.common.dto.user.Views.Person;
import chatapp.common.dto.user.Views.Request;
import chatapp.common.net.ServerEvent;
import chatapp.common.net.ServerEvent.Type;
import chatapp.server.dao.Db;
import chatapp.server.dao.user.FriendDao;
import chatapp.server.dao.user.FriendDao.Pending;
import chatapp.server.dao.user.FriendDao.PersonRow;
import chatapp.server.dao.user.FriendDao.RequestRow;
import chatapp.server.network.EventHub;
import chatapp.server.network.Session;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.sql.SQLException;
import java.util.List;

/**
 * Friends, friend requests, online friends, Find people and blocking (F06-F09) for one connection. Every write runs
 * in one transaction, and the people it concerns are told ({@code FRIENDS}) only after it has committed.
 */
final class FriendOps {

    static final String GONE = "This account no longer exists.";
    static final String NOT_PENDING = "This request is no longer pending.";
    static final String ALREADY_PENDING = "Your request is already pending.";
    static final String ALREADY_BLOCKED = "You already blocked this person.";
    static final String LOCKED_ACCEPT = "This account is locked. You can only decline the request.";
    static final String LOCKED_REQUEST = "This account is locked. You can't send it a friend request.";
    static final String LOCKED_BLOCK = "This account is locked. You can only unfriend it.";

    private static final Logger LOG = LoggerFactory.getLogger(FriendOps.class);
    private static final String SQL_UNIQUE_VIOLATION = "23505";

    private final Session session;
    private final Db db;
    private final EventHub hub;
    private final FriendDao dao = new FriendDao();

    FriendOps(Session session, Db db, EventHub hub) {
        this.session = session;
        this.db = db;
        this.hub = hub;
    }

    // ------------------------------------------------------------------ reading

    /** F06. My friends, filtered by name or username. */
    List<Person> friends(String query) {
        long me = AccountOps.requireUser(session);
        return db.read(c -> dao.friends(c, me, query)).stream().map(this::person).toList();
    }

    /** F08. Friends who are online now. */
    List<Person> online(String query) {
        return friends(query).stream().filter(Person::online).toList();
    }

    /** F07. Requests sent to me; the "sender" of each is the person who asked. */
    List<Request> requests(String query) {
        long me = AccountOps.requireUser(session);
        return db.read(c -> dao.requests(c, me, query)).stream().map(this::request).toList();
    }

    /** Requests I sent and are still pending; the "sender" of each is the person I asked. */
    List<Request> sent() {
        long me = AccountOps.requireUser(session);
        return db.read(c -> dao.sent(c, me)).stream().map(this::request).toList();
    }

    /** F09. Nothing for a blank query. */
    List<Person> findPeople(String query) {
        long me = AccountOps.requireUser(session);
        if (query == null || query.isBlank()) {
            return List.of();
        }
        return db.read(c -> dao.findPeople(c, me, query)).stream().map(this::person).toList();
    }

    // ------------------------------------------------------------------ requests

    /** F06b. If they already asked me, this accepts their request instead. */
    void sendRequest(long personId) {
        long me = AccountOps.requireUser(session);
        if (personId == me) {
            throw new ServiceException("You can't send a friend request to yourself.");
        }
        db.tx(c -> {
            var target = dao.findTarget(c, personId).orElseThrow(() -> new ServiceException(GONE));
            if (dao.isBlocked(c, personId, me)) {
                throw new ServiceException("You can't send a friend request to this person.");
            }
            if (target.locked()) {
                throw new ServiceException(LOCKED_REQUEST);
            }
            if (dao.isBlocked(c, me, personId)) {
                throw new ServiceException("You blocked this person.");
            }
            if (dao.areFriends(c, me, personId)) {
                throw new ServiceException("You are already friends.");
            }
            var open = dao.pendingBetween(c, me, personId);
            if (open.isPresent()) {
                if (open.get().senderId() == me) {
                    throw new ServiceException(ALREADY_PENDING);
                }
                acceptRequest(c, open.get());
                return null;
            }
            try {
                dao.insertRequest(c, me, personId);
            } catch (SQLException e) {
                if (SQL_UNIQUE_VIOLATION.equals(e.getSQLState())) { // two requests crossed: the unique index decided
                    throw new ServiceException(ALREADY_PENDING);
                }
                throw e;
            }
            return null;
        });
        friendsChanged(me, personId);
    }

    /** F07. A request from a locked account can only be declined. */
    void accept(long requestId) {
        long me = AccountOps.requireUser(session);
        long other = db.tx(c -> {
            Pending request = dao.pendingById(c, requestId).filter(p -> p.receiverId() == me)
                    .orElseThrow(() -> new ServiceException(NOT_PENDING));
            acceptRequest(c, request);
            return request.senderId();
        });
        friendsChanged(me, other);
    }

    /** Accepts the pending request from this person (used by Find people). */
    void acceptFrom(long personId) {
        long me = AccountOps.requireUser(session);
        db.tx(c -> {
            Pending request = dao.pendingBetween(c, me, personId).filter(p -> p.senderId() == personId)
                    .orElseThrow(() -> new ServiceException(NOT_PENDING));
            acceptRequest(c, request);
            return null;
        });
        friendsChanged(me, personId);
    }

    void decline(long requestId) {
        long me = AccountOps.requireUser(session);
        long other = db.tx(c -> {
            Pending request = dao.pendingById(c, requestId).filter(p -> p.receiverId() == me)
                    .orElseThrow(() -> new ServiceException(NOT_PENDING));
            if (!dao.respond(c, request.id(), "DECLINED")) {
                throw new ServiceException(NOT_PENDING);
            }
            return request.senderId();
        });
        friendsChanged(me, other);
    }

    // ------------------------------------------------------------------ unfriend and block

    void unfriend(long personId) {
        long me = AccountOps.requireUser(session);
        db.tx(c -> {
            if (!dao.deleteFriendship(c, me, personId)) {
                throw new ServiceException("You are not friends with this person.");
            }
            return null;
        });
        friendsChanged(me, personId);
    }

    /** F06d. Blocking also removes the friendship and any pending request; they can't request again. */
    void block(long personId) {
        long me = AccountOps.requireUser(session);
        if (personId == me) {
            throw new ServiceException("You can't block yourself.");
        }
        db.tx(c -> {
            var target = dao.findTarget(c, personId).orElseThrow(() -> new ServiceException(GONE));
            if (target.locked()) {
                throw new ServiceException(LOCKED_BLOCK);
            }
            if (dao.isBlocked(c, me, personId)) {
                throw new ServiceException(ALREADY_BLOCKED);
            }
            dao.deleteFriendship(c, me, personId);
            dao.declinePendingBetween(c, me, personId);
            try {
                dao.insertBlock(c, me, personId);
            } catch (SQLException e) {
                if (SQL_UNIQUE_VIOLATION.equals(e.getSQLState())) {
                    throw new ServiceException(ALREADY_BLOCKED);
                }
                throw e;
            }
            return null;
        });
        friendsChanged(me, personId);
    }

    // ------------------------------------------------------------------ events

    /**
     * Tells the friends of {@code userId} that this person came online or went offline. Called after the sign in
     * or sign out has happened; a problem here never fails the sign in or sign out itself.
     */
    void presenceChanged(long userId) {
        try {
            List<Long> friends = db.read(c -> dao.activeFriendIds(c, userId));
            hub.publish(friends, new ServerEvent(Type.PRESENCE, userId));
        } catch (RuntimeException e) {
            LOG.warn("Could not tell friends about a presence change: {}", e.getClass().getSimpleName());
        }
    }

    /** Both people hear it (so my other windows refresh too); the event carries my id and no data. */
    private void friendsChanged(long me, long other) {
        hub.publish(List.of(me, other), new ServerEvent(Type.FRIENDS, me));
    }

    // ------------------------------------------------------------------ helpers

    /** ACCEPTED plus the friendship, in the caller's transaction. */
    private void acceptRequest(java.sql.Connection c, Pending request) throws SQLException {
        var sender = dao.findTarget(c, request.senderId()).orElseThrow(() -> new ServiceException(GONE));
        if (sender.locked()) {
            throw new ServiceException(LOCKED_ACCEPT);
        }
        if (!dao.respond(c, request.id(), "ACCEPTED")) {
            throw new ServiceException(NOT_PENDING);
        }
        dao.insertFriendship(c, request.senderId(), request.receiverId());
    }

    private Person person(PersonRow row) {
        boolean online = !row.locked() && hub.isOnline(row.id());
        return new Person(row.id(), row.fullName(), row.username(), online, row.locked(), row.relation(), row.since());
    }

    private Request request(RequestRow row) {
        return new Request(row.id(), person(row.person()), row.sentAt());
    }
}
