package chatapp.server.network;

import chatapp.common.net.ServerEvent;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.LongConsumer;

/** Knows which sessions belong to which account and pushes {@link ServerEvent}s to them. */
public final class EventHub {

    private final Map<Long, Set<Session>> sessions = new ConcurrentHashMap<>();
    private final List<LongConsumer> disconnectListeners = new CopyOnWriteArrayList<>();

    void register(long accountId, Session session) {
        sessions.computeIfAbsent(accountId, id -> ConcurrentHashMap.newKeySet()).add(session);
    }

    void unregister(long accountId, Session session) {
        sessions.computeIfPresent(accountId, (id, set) -> {
            set.remove(session);
            return set.isEmpty() ? null : set;
        });
    }

    /** Called when an account's last connection closes while still signed in (app closed, network lost, locked). */
    public void onDisconnect(LongConsumer listener) {
        disconnectListeners.add(listener);
    }

    void disconnected(long accountId) {
        for (LongConsumer listener : disconnectListeners) {
            listener.accept(accountId);
        }
    }

    public boolean isOnline(long accountId) {
        return sessions.containsKey(accountId);
    }

    /** Sends the event to every open session of the account. */
    public void publish(long accountId, ServerEvent event) {
        for (Session s : snapshot(accountId)) {
            s.post(event);
        }
    }

    public void publish(Collection<Long> accountIds, ServerEvent event) {
        for (long id : accountIds) {
            publish(id, event);
        }
    }

    /** Tells the account why, then closes all its sessions (after a lock or a delete). */
    public void kick(long accountId, ServerEvent event) {
        for (Session s : snapshot(accountId)) {
            s.post(event);
            s.closeAfterQueued();
        }
    }

    private List<Session> snapshot(long accountId) {
        Set<Session> set = sessions.get(accountId);
        return set == null ? List.of() : List.copyOf(set);
    }
}
