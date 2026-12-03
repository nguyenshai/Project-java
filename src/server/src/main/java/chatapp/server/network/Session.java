package chatapp.server.network;

import chatapp.common.net.Wire;

import java.io.Closeable;
import java.io.IOException;
import java.io.ObjectOutputStream;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * One client connection. Starts anonymous; a service calls {@link #signIn} after checking the password.
 * Calls on one session run one after another, so the sign-in state needs no locking beyond visibility.
 */
public final class Session implements AutoCloseable {

    private final ObjectOutputStream out;
    private final Closeable link;
    private final EventHub hub;
    private final AtomicBoolean closed = new AtomicBoolean();
    private final Map<String, Object> services = new ConcurrentHashMap<>();
    private volatile long accountId;
    private volatile Role role;
    private volatile boolean closeAfterReply;
    private final String address;

    public Session(ObjectOutputStream out, Closeable link, EventHub hub) {
        this(out, link, hub, "local");
    }

    /** {@code address} is the client's IP address, used to count wrong sign-ins across connections. */
    public Session(ObjectOutputStream out, Closeable link, EventHub hub, String address) {
        this.out = out;
        this.link = link;
        this.hub = hub;
        this.address = address;
    }

    /** The client's IP address ("local" for sessions made in tests). */
    public String address() {
        return address;
    }

    public boolean isSignedIn() {
        return role != null;
    }

    /** The signed-in account id; only meaningful when {@link #isSignedIn()}. */
    public long accountId() {
        return accountId;
    }

    /** The signed-in role, or null while anonymous. */
    public Role role() {
        return role;
    }

    public void signIn(long accountId, Role role) {
        if (closed.get()) {
            return;
        }
        signOut();
        this.accountId = accountId;
        this.role = role;
        hub.register(accountId, this);
    }

    public void signOut() {
        Role was = role;
        if (was != null) {
            hub.unregister(accountId, this);
        }
        role = null;
        accountId = 0;
    }

    /** Asks the server to close this connection once the reply to the current call has been sent. */
    public void closeAfterReply() {
        closeAfterReply = true;
    }

    public boolean closeRequested() {
        return closeAfterReply;
    }

    /** Service objects of this session, keyed by service name; built by the dispatcher. */
    Map<String, Object> services() {
        return services;
    }

    public boolean isOpen() {
        return !closed.get();
    }

    /** Sends a reply or event. A closed session ignores it; a write failure closes the session. */
    public void send(Object message) {
        if (closed.get()) {
            return;
        }
        try {
            synchronized (out) {
                Wire.write(out, message);
            }
        } catch (IOException e) {
            close();
        }
    }

    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) {
            return;
        }
        signOut();
        try {
            link.close();
        } catch (IOException ignored) {
            // already closed
        }
    }
}
