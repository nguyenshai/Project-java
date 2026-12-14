package chatapp.server.network;

import java.util.concurrent.locks.ReentrantLock;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ArrayBlockingQueue;
import java.time.Duration;
import chatapp.common.net.ServerEvent;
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

    /** Events waiting to be written before the client is taken for dead. */
    static final int MAX_QUEUED = 1000;
    private static final Duration KICK_WAIT = Duration.ofSeconds(2);
    private static final Object CLOSE = new Object();

    // A lock, not synchronized: a blocked virtual thread would otherwise hold on to its carrier thread.
    private final ReentrantLock writing = new ReentrantLock();
    private volatile BlockingQueue<Object> queue; // null: events are written on the publisher's thread
    private volatile Thread writer;

    /**
     * From now on {@link #post} only queues the event and a thread of this session writes it, so a client that
     * stops reading cannot hold up whoever published it. Call once, before the session is signed in.
     */
    void queueEvents() {
        queue = new ArrayBlockingQueue<>(MAX_QUEUED);
        writer = Thread.ofVirtual().name("events").start(this::writeQueued);
    }

    /** Sends an event without waiting for the client. A client too far behind is disconnected. */
    void post(ServerEvent event) {
        if (queue == null) {
            send(event);
        } else if (!closed.get() && !queue.offer(event)) {
            close();
        }
    }

    /** Closes once what is already queued has gone out, or after a short wait if the client is not reading. */
    void closeAfterQueued() {
        if (queue != null && queue.offer(CLOSE)) {
            try {
                writer.join(KICK_WAIT);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        close();
    }

    private void writeQueued() {
        try {
            while (!closed.get()) {
                Object next = queue.take();
                if (next == CLOSE) {
                    close();
                } else {
                    send(next);
                }
            }
        } catch (InterruptedException e) {
            // closed while waiting for the next event
        }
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
            writing.lock();
            try {
                Wire.write(out, message);
            } finally {
                writing.unlock();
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
        long dropped = role == null ? 0 : accountId;
        signOut();
        if (dropped != 0 && !hub.isOnline(dropped)) {
            hub.disconnected(dropped);
        }
        try {
            link.close(); // also frees a writer stuck on a client that stopped reading
        } catch (IOException ignored) {
            // already closed
        }
        Thread events = writer;
        if (events != null && events != Thread.currentThread()) {
            events.interrupt();
        }
    }
}
