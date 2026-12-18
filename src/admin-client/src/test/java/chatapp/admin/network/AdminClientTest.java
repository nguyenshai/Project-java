package chatapp.admin.network;

import chatapp.common.ServiceException;
import chatapp.common.ServiceException.Code;
import chatapp.common.dto.admin.AdminProfile;
import chatapp.common.net.Call;
import chatapp.common.net.Reply;
import chatapp.common.net.RpcClient;
import chatapp.common.net.Wire;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** AdminClient against a tiny fake server that knows signIn (password "ok") and signOut. */
class AdminClientTest {

    private ServerSocket listener;
    private final List<Socket> open = new CopyOnWriteArrayList<>();
    private final List<String> calls = new CopyOnWriteArrayList<>();
    private AdminClient client;

    @BeforeEach
    void start() throws IOException {
        listener = new ServerSocket(0);
        Thread accept = new Thread(() -> {
            try {
                while (!listener.isClosed()) {
                    Socket s = listener.accept();
                    open.add(s);
                    Thread.startVirtualThread(() -> serve(s));
                }
            } catch (IOException ignored) {
                // closed
            }
        });
        accept.setDaemon(true);
        accept.start();
        client = new AdminClient(() -> new RpcClient("localhost", listener.getLocalPort()));
    }

    @AfterEach
    void stop() throws IOException {
        client.close();
        listener.close();
        for (Socket s : open) {
            s.close();
        }
    }

    private void serve(Socket s) {
        try {
            ObjectOutputStream out = new ObjectOutputStream(s.getOutputStream());
            out.flush();
            ObjectInputStream in = Wire.input(s.getInputStream());
            while (true) {
                Call call = (Call) in.readObject();
                calls.add(call.method());
                Reply reply = switch (call.method()) {
                    case "signIn" -> "ok".equals(call.args()[1])
                            ? Reply.ok(call.id(), new AdminProfile(1, "admin", "Admin"))
                            : Reply.fail(call.id(), new ServiceException("Wrong username or password."));
                    default -> Reply.ok(call.id(), null);
                };
                Wire.write(out, reply);
            }
        } catch (IOException | ClassNotFoundException ignored) {
            // client or test closed the socket
        }
    }

    private void dropEveryConnection() throws IOException {
        for (Socket s : open) {
            s.close();
        }
    }

    @Test
    void signInReturnsTheProfileAndAWrongPasswordKeepsTheConnection() {
        assertEquals("Wrong username or password.",
                assertThrows(ServiceException.class, () -> client.signIn("admin", "bad")).getMessage());
        assertEquals("Admin", client.signIn("admin", "ok").fullName());
        assertEquals(1, open.size()); // both tries used one connection
    }

    @Test
    void anUnreachableServerIsAConnectionError() throws IOException {
        int port = listener.getLocalPort();
        listener.close();
        try (AdminClient lost = new AdminClient(() -> new RpcClient("localhost", port))) {
            assertEquals(Code.CONNECTION, assertThrows(ServiceException.class, () -> lost.signIn("a", "b")).code());
        }
    }

    @Test
    void aLostConnectionIsReportedOnceAndTheNextSignInReconnects() throws Exception {
        CountDownLatch lost = new CountDownLatch(1);
        AtomicInteger times = new AtomicInteger();
        client.onConnectionLost(() -> {
            times.incrementAndGet();
            lost.countDown();
        });
        client.signIn("admin", "ok");
        dropEveryConnection();
        assertTrue(lost.await(3, TimeUnit.SECONDS));
        Thread.sleep(100);
        assertEquals(1, times.get());
        assertEquals("Admin", client.signIn("admin", "ok").fullName());
        assertEquals(2, open.size());
    }

    @Test
    void signOutTellsTheServerAndIsNotReportedAsALostConnection() throws Exception {
        AtomicInteger times = new AtomicInteger();
        client.onConnectionLost(times::incrementAndGet);
        client.signIn("admin", "ok");
        client.signOut();
        Thread.sleep(200);
        assertTrue(calls.contains("signOut"));
        assertEquals(0, times.get());
        client.signOut(); // signing out twice is harmless
    }

    @Test
    void signingInRightAfterSigningOutGetsItsOwnConnection() throws Exception {
        AtomicInteger lost = new AtomicInteger();
        client.onConnectionLost(lost::incrementAndGet);
        client.signIn("admin", "ok");
        client.signOut(); // the old connection is closed later, in the background
        client.signIn("admin", "ok");
        Thread.sleep(300);
        assertEquals(2, open.size()); // a second connection was made instead of reusing the one being closed
        assertEquals(0, lost.get());
        client.service().listUsers(null, null); // still connected: this would fail with "Not connected" otherwise
    }
}
