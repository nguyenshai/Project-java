package chatapp.user.net;

import chatapp.common.ServiceException;
import chatapp.common.ServiceException.Code;
import chatapp.common.net.ServerEvent;
import chatapp.common.net.ServerEvent.Type;
import chatapp.common.service.UserService;
import org.junit.jupiter.api.Test;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import static org.junit.jupiter.api.Assertions.*;

@SuppressWarnings("resource") // the links are fakes: nothing real to close
class ReconnectingUserServiceTest {

    /** A hand-written link: it counts calls, can be "disconnected", and its service throws {@code failure} from me(). */
    static final class FakeLink implements Link {
        volatile boolean connected = true;
        volatile boolean closed;
        volatile RuntimeException failure;
        final AtomicInteger calls = new AtomicInteger();
        private final List<Consumer<ServerEvent>> listeners = new ArrayList<>();
        private final UserService service = (UserService) Proxy.newProxyInstance(UserService.class.getClassLoader(),
                new Class<?>[]{UserService.class}, (proxy, method, args) -> {
                    calls.incrementAndGet();
                    if (method.getName().equals("me") && failure != null) {
                        throw failure;
                    }
                    return method.getReturnType() == List.class ? List.of() : null;
                });

        @Override public UserService service() { return service; }
        @Override public boolean isConnected() { return connected && !closed; }
        @Override public void onEvent(Consumer<ServerEvent> listener) { listeners.add(listener); }
        @Override public void close() { closed = true; }

        int listenerCount() { return listeners.size(); }

        void fire(ServerEvent event) {
            for (Consumer<ServerEvent> l : List.copyOf(listeners)) l.accept(event);
        }
    }

    /** Counts how often it ran and keeps every link it made. */
    static final class Connector implements java.util.function.Supplier<Link> {
        final AtomicInteger runs = new AtomicInteger();
        final List<FakeLink> made = Collections.synchronizedList(new ArrayList<>());
        volatile ServiceException failNext;
        volatile long delayMillis;

        @Override public Link get() {
            runs.incrementAndGet();
            if (delayMillis > 0) {
                try {
                    Thread.sleep(delayMillis);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            ServiceException f = failNext;
            if (f != null) {
                failNext = null;
                throw f;
            }
            FakeLink link = new FakeLink();
            made.add(link);
            return link;
        }
    }

    @Test
    void theFirstCallConnectsAndLaterCallsReuseTheLink() {
        Connector connector = new Connector();
        UserService service = new ReconnectingUserService(connector).service();
        assertEquals(0, connector.runs.get(), "nothing connects before the first call");
        service.friends("");
        service.friends("a");
        service.online("");
        assertEquals(1, connector.runs.get());
        assertEquals(3, connector.made.get(0).calls.get());
    }

    @Test
    void aDeadLinkIsReplacedOnTheNextCall() {
        Connector connector = new Connector();
        UserService service = new ReconnectingUserService(connector).service();
        service.friends("");
        connector.made.get(0).connected = false;
        service.friends("");
        assertEquals(2, connector.runs.get());
        assertEquals(1, connector.made.get(1).calls.get(), "the new link is the one used");
        assertEquals(1, connector.made.get(0).calls.get());
    }

    @Test
    void aFailedConnectIsThrownAndTriedAgainOnTheNextCall() {
        Connector connector = new Connector();
        connector.failNext = new ServiceException(Code.CONNECTION, "Cannot connect to server localhost:5555");
        UserService service = new ReconnectingUserService(connector).service();
        ServiceException e = assertThrows(ServiceException.class, () -> service.friends(""));
        assertEquals(Code.CONNECTION, e.code());
        assertEquals(1, connector.runs.get());
        service.friends("");
        assertEquals(2, connector.runs.get());
        assertEquals(1, connector.made.size());
    }

    @Test
    void signOutWithoutALiveLinkDoesNotConnect() {
        Connector connector = new Connector();
        UserService service = new ReconnectingUserService(connector).service();
        service.signOut();
        assertEquals(0, connector.runs.get());

        service.friends("");                       // now there is a link ...
        connector.made.get(0).connected = false;   // ... and it dies
        service.signOut();
        assertEquals(1, connector.runs.get(), "still no new connection just to sign out");
        assertEquals(0, connector.made.get(0).calls.get() - 1);
    }

    @Test
    void signOutWithALiveLinkIsPassedOn() {
        Connector connector = new Connector();
        UserService service = new ReconnectingUserService(connector).service();
        service.friends("");
        service.signOut();
        assertEquals(2, connector.made.get(0).calls.get());
    }

    @Test
    void aServiceExceptionFromTheLinkReachesTheCallerUnchanged() {
        Connector connector = new Connector();
        UserService service = new ReconnectingUserService(connector).service();
        service.friends("");
        ServiceException original = new ServiceException(Code.NOT_SIGNED_IN, "Please sign in first.");
        connector.made.get(0).failure = original;
        ServiceException seen = assertThrows(ServiceException.class, service::me);
        assertSame(original, seen);
        assertEquals(Code.NOT_SIGNED_IN, seen.code());
        assertEquals("Please sign in first.", seen.getMessage());
    }

    @Test
    void theListenerGetsEventsOfEveryLinkWithOneForwarderEach() {
        Connector connector = new Connector();
        ReconnectingUserService link = new ReconnectingUserService(connector);
        List<ServerEvent> got = new ArrayList<>();
        link.onEvent(got::add);
        UserService service = link.service();

        service.friends("");
        ServerEvent message = new ServerEvent(Type.MESSAGE, 7);
        connector.made.get(0).fire(message);
        connector.made.get(0).fire(new ServerEvent(Type.DISCONNECTED, 0));
        connector.made.get(0).connected = false;

        service.friends("");                       // reconnects
        ServerEvent friends = new ServerEvent(Type.FRIENDS, 9);
        connector.made.get(1).fire(friends);

        assertEquals(1, connector.made.get(0).listenerCount());
        assertEquals(1, connector.made.get(1).listenerCount());
        assertEquals(List.of(message, new ServerEvent(Type.DISCONNECTED, 0), friends), got);
    }

    @Test
    void closeClosesTheLinkAndALaterCallReconnects() {
        Connector connector = new Connector();
        ReconnectingUserService link = new ReconnectingUserService(connector);
        link.service().friends("");
        link.close();
        assertTrue(connector.made.get(0).closed);
        link.close();                              // closing twice is harmless
        link.service().friends("");
        assertEquals(2, connector.runs.get());
        assertFalse(connector.made.get(1).closed);
    }

    @Test
    void twoThreadsCallingAtOnceConnectOnlyOnce() throws Exception {
        Connector connector = new Connector();
        connector.delayMillis = 200;
        UserService service = new ReconnectingUserService(connector).service();
        CountDownLatch start = new CountDownLatch(1);
        List<Throwable> errors = Collections.synchronizedList(new ArrayList<>());
        List<Thread> threads = new ArrayList<>();
        for (int i = 0; i < 2; i++) {
            Thread t = new Thread(() -> {
                try {
                    start.await();
                    service.friends("");
                } catch (Throwable e) {
                    errors.add(e);
                }
            });
            t.start();
            threads.add(t);
        }
        start.countDown();
        for (Thread t : threads) {
            t.join(TimeUnit.SECONDS.toMillis(2));
        }
        assertTrue(errors.isEmpty(), String.valueOf(errors));
        assertEquals(1, connector.runs.get());
        assertEquals(2, connector.made.get(0).calls.get());
    }
}
