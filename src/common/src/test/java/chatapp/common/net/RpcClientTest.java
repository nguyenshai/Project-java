package chatapp.common.net;

import chatapp.common.ServiceException;
import chatapp.common.ServiceException.Code;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RpcClientTest {

    public interface Echo {
        String echo(String text);

        int broken();

        void silent();

        String second(String text);
    }

    /** Answers echo with "echo:" + arg; broken with a field error. */
    private static void normal(FakeServer s, Call c) {
        switch (c.method()) {
            case "echo" -> s.send(Reply.ok(c.id(), "echo:" + c.args()[0]));
            case "broken" -> s.send(Reply.fail(c.id(),
                    new ServiceException(Map.of("username", "Taken"))));
            default -> { /* silent: never reply */ }
        }
    }

    @Test
    void returnsTheResultAndSendsServiceAndMethodNames() throws Exception {
        List<String> seen = new CopyOnWriteArrayList<>();
        try (FakeServer server = new FakeServer((s, c) -> {
            seen.add(c.service() + "." + c.method());
            normal(s, c);
        }); RpcClient client = new RpcClient("localhost", server.port())) {
            assertEquals("echo:hi", client.service(Echo.class).echo("hi"));
            assertEquals(List.of("Echo.echo"), seen);
        }
    }

    @Test
    void rethrowsTheServiceExceptionWithItsFields() throws Exception {
        try (FakeServer server = new FakeServer(RpcClientTest::normal);
             RpcClient client = new RpcClient("localhost", server.port())) {
            ServiceException e = assertThrows(ServiceException.class,
                    () -> client.service(Echo.class).broken());
            assertEquals(Code.RULE, e.code());
            assertEquals("Taken", e.fieldErrors().get("username"));
        }
    }

    @Test
    void deliversServerEventsToListeners() throws Exception {
        try (FakeServer server = new FakeServer(RpcClientTest::normal);
             RpcClient client = new RpcClient("localhost", server.port())) {
            List<ServerEvent> got = new CopyOnWriteArrayList<>();
            CountDownLatch latch = new CountDownLatch(1);
            client.onEvent(e -> {
                got.add(e);
                latch.countDown();
            });
            server.awaitConnected();
            server.send(new ServerEvent(ServerEvent.Type.MESSAGE, 7));
            assertTrue(latch.await(2, TimeUnit.SECONDS));
            assertEquals(new ServerEvent(ServerEvent.Type.MESSAGE, 7), got.get(0));
        }
    }

    @Test
    void droppedConnectionFailsPendingCallFiresDisconnectedOnceAndLaterCallsFailFast() throws Exception {
        try (FakeServer server = new FakeServer((s, c) -> s.drop());
             RpcClient client = new RpcClient("localhost", server.port())) {
            List<ServerEvent> got = new CopyOnWriteArrayList<>();
            CountDownLatch latch = new CountDownLatch(1);
            client.onEvent(e -> {
                got.add(e);
                latch.countDown();
            });
            ServiceException e = assertThrows(ServiceException.class,
                    () -> client.service(Echo.class).echo("x"));
            assertEquals(Code.CONNECTION, e.code());
            assertTrue(latch.await(2, TimeUnit.SECONDS));
            assertEquals(new ServerEvent(ServerEvent.Type.DISCONNECTED, 0), got.get(0));
            assertFalse(client.isConnected());
            assertEquals(Code.CONNECTION, assertThrows(ServiceException.class,
                    () -> client.service(Echo.class).echo("y")).code());
            Thread.sleep(100);
            assertEquals(1, got.size());
        }
    }

    @Test
    void timesOutWhenTheServerStaysSilent() throws Exception {
        try (FakeServer server = new FakeServer(RpcClientTest::normal);
             RpcClient client = new RpcClient("localhost", server.port(), 200)) {
            long start = System.nanoTime();
            ServiceException e = assertThrows(ServiceException.class,
                    () -> client.service(Echo.class).silent());
            assertEquals(Code.CONNECTION, e.code());
            assertTrue(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start) < 3000);
            // the connection is still usable after a timeout
            assertEquals("echo:ok", client.service(Echo.class).echo("ok"));
        }
    }

    @Test
    void repliesInReverseOrderStillReachTheRightCaller() throws Exception {
        List<Call> held = new ArrayList<>();
        try (FakeServer server = new FakeServer((s, c) -> {
            Call first = null;
            synchronized (held) {
                held.add(c);
                if (held.size() == 2) {
                    first = held.get(0);
                }
            }
            if (first != null) {
                s.send(Reply.ok(c.id(), "reply:" + c.args()[0]));
                s.send(Reply.ok(first.id(), "reply:" + first.args()[0]));
            }
        }); RpcClient client = new RpcClient("localhost", server.port());
             ExecutorService pool = Executors.newFixedThreadPool(2)) {
            Echo api = client.service(Echo.class);
            Future<String> a = pool.submit(() -> api.echo("a"));
            // make sure "a" is sent first so it is the held one
            Thread.sleep(100);
            Future<String> b = pool.submit(() -> api.second("b"));
            assertEquals("reply:a", a.get(3, TimeUnit.SECONDS));
            assertEquals("reply:b", b.get(3, TimeUnit.SECONDS));
        }
    }

    @Test
    void refusesAClassThatIsNotAnInterface() throws Exception {
        try (FakeServer server = new FakeServer(RpcClientTest::normal);
             RpcClient client = new RpcClient("localhost", server.port())) {
            assertThrows(IllegalArgumentException.class, () -> client.service(String.class));
        }
    }

    @Test
    void connectFailureIsAConnectionError() throws Exception {
        int freePort;
        try (java.net.ServerSocket s = new java.net.ServerSocket(0)) {
            freePort = s.getLocalPort();
        }
        ServiceException e = assertThrows(ServiceException.class,
                () -> new RpcClient("localhost", freePort));
        assertEquals(Code.CONNECTION, e.code());
    }
}
