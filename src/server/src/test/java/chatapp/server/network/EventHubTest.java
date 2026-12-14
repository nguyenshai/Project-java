package chatapp.server.network;

import chatapp.common.net.ServerEvent;
import chatapp.common.net.ServerEvent.Type;
import chatapp.common.net.Wire;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.io.OutputStream;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EventHubTest {

    /** A session whose output is captured in memory. */
    private static final class Capture {
        final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        final AtomicBoolean closed = new AtomicBoolean();
        final Session session;

        Capture(EventHub hub, long id) throws IOException {
            session = new Session(new ObjectOutputStream(bytes), () -> closed.set(true), hub);
            session.signIn(id, Role.USER);
        }

        /** Events received so far, in order. */
        int received() throws IOException, ClassNotFoundException {
            int n = 0;
            try (ObjectInputStream in = Wire.input(new ByteArrayInputStream(bytes.toByteArray()))) {
                while (true) {
                    in.readObject();
                    n++;
                }
            } catch (java.io.EOFException end) {
                return n;
            }
        }
    }

    /** A client that has stopped reading: every write blocks until the connection is closed. */
    private static final class Stalled extends OutputStream {
        private final CountDownLatch closed = new CountDownLatch(1);
        private volatile boolean stalled;

        static Stalled signedIn(EventHub hub, long id) throws IOException {
            Stalled client = new Stalled();
            Session session = new Session(new ObjectOutputStream(client), client.closed::countDown, hub);
            session.queueEvents();
            session.signIn(id, Role.USER);
            client.stalled = true;
            return client;
        }

        boolean isClosed() {
            return closed.getCount() == 0;
        }

        @Override
        public void write(int b) throws IOException {
            if (stalled) {
                try {
                    closed.await();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                throw new IOException("closed");
            }
        }
    }

    @Test
    void aClientThatStopsReadingDoesNotHoldUpTheSender() throws Exception {
        EventHub hub = new EventHub();
        Stalled stuck = Stalled.signedIn(hub, 1);
        Capture b = new Capture(hub, 2);
        assertTimeoutPreemptively(Duration.ofSeconds(5),
                () -> hub.publish(java.util.List.of(1L, 2L), new ServerEvent(Type.MESSAGE, 9)));
        assertEquals(1, b.received());
        assertFalse(stuck.isClosed(), "one slow moment is not a reason to disconnect");
    }

    @Test
    void aClientThatFallsTooFarBehindIsDisconnected() throws Exception {
        EventHub hub = new EventHub();
        Stalled stuck = Stalled.signedIn(hub, 1);
        assertTimeoutPreemptively(Duration.ofSeconds(5), () -> {
            for (int i = 0; i < Session.MAX_QUEUED + 5; i++) {
                hub.publish(1, new ServerEvent(Type.MESSAGE, i));
            }
        });
        assertTrue(stuck.isClosed());
        assertFalse(hub.isOnline(1));
    }

    @Test
    void kickingAStalledClientStillClosesIt() throws Exception {
        EventHub hub = new EventHub();
        Stalled stuck = Stalled.signedIn(hub, 1);
        assertTimeoutPreemptively(Duration.ofSeconds(10),
                () -> hub.kick(1, new ServerEvent(Type.ACCOUNT_LOCKED, 1)));
        assertTrue(stuck.isClosed());
        assertFalse(hub.isOnline(1));
    }

    @Test
    void aQueuedKickStillSendsTheNoticeBeforeClosing() throws Exception {
        EventHub hub = new EventHub();
        Capture a = new Capture(hub, 1);
        a.session.queueEvents();
        hub.kick(1, new ServerEvent(Type.ACCOUNT_LOCKED, 1));
        assertEquals(1, a.received());
        assertTrue(a.closed.get());
    }

    @Test
    void publishReachesOnlyTheTargetAccount() throws Exception {
        EventHub hub = new EventHub();
        Capture a = new Capture(hub, 1);
        Capture b = new Capture(hub, 2);
        hub.publish(1, new ServerEvent(Type.MESSAGE, 9));
        assertEquals(1, a.received());
        assertEquals(0, b.received());
    }

    @Test
    void publishToManyAndToEveryOpenSessionOfOneAccount() throws Exception {
        EventHub hub = new EventHub();
        Capture a1 = new Capture(hub, 1);
        Capture a2 = new Capture(hub, 1);
        Capture b = new Capture(hub, 2);
        hub.publish(java.util.List.of(1L, 2L), new ServerEvent(Type.FRIENDS, 0));
        assertEquals(1, a1.received());
        assertEquals(1, a2.received());
        assertEquals(1, b.received());
    }

    @Test
    void kickSendsTheEventThenClosesAndForgetsTheSession() throws Exception {
        EventHub hub = new EventHub();
        Capture a = new Capture(hub, 1);
        assertTrue(hub.isOnline(1));
        hub.kick(1, new ServerEvent(Type.ACCOUNT_LOCKED, 1));
        assertEquals(1, a.received());
        assertTrue(a.closed.get());
        assertFalse(hub.isOnline(1));
    }

    @Test
    void signOutAndCloseUnregister() throws Exception {
        EventHub hub = new EventHub();
        Capture a = new Capture(hub, 1);
        a.session.signOut();
        assertFalse(hub.isOnline(1));
        a.session.signIn(1, Role.USER);
        assertTrue(hub.isOnline(1));
        a.session.close();
        assertFalse(hub.isOnline(1));
        hub.publish(1, new ServerEvent(Type.MESSAGE, 1)); // nobody there: no error
    }
}
