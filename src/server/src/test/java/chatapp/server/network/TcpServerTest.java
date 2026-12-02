package chatapp.server.network;

import chatapp.common.ServiceException;
import chatapp.common.ServiceException.Code;
import chatapp.common.net.Call;
import chatapp.common.net.RpcClient;
import chatapp.common.net.ServerEvent;
import chatapp.common.net.Wire;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.net.Socket;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TcpServerTest {

    private EventHub hub;
    private TcpServer server;

    @BeforeEach
    void start() throws IOException {
        hub = new EventHub();
        server = new TcpServer(0, new Dispatcher(Probe.registry()), hub);
        server.start();
    }

    @AfterEach
    void stop() {
        server.close();
    }

    @Test
    void anonymousRoundTripAndRoleChecksOverTheRealSocket() throws Exception {
        try (RpcClient client = new RpcClient("localhost", server.boundPort())) {
            Probe.UserApi user = client.service(Probe.UserApi.class);
            assertEquals("hello Ann", user.hello("Ann"));
            assertEquals(Code.NOT_SIGNED_IN, assertThrows(ServiceException.class, user::whoAmI).code());
            user.signInAs("USER");
            assertEquals("account 7", user.whoAmI());
            assertEquals(Code.FORBIDDEN, assertThrows(ServiceException.class,
                    () -> client.service(Probe.AdminApi.class).adminOnly()).code());
            assertEquals(Code.SERVER, assertThrows(ServiceException.class, user::crash).code());
            assertEquals("account 7", user.whoAmI()); // still usable after a server error
        }
    }

    @Test
    void eventsAndKickReachTheClient() throws Exception {
        try (RpcClient client = new RpcClient("localhost", server.boundPort())) {
            List<ServerEvent> got = new CopyOnWriteArrayList<>();
            client.onEvent(got::add);
            client.service(Probe.UserApi.class).signInAs("USER");
            hub.publish(7, new ServerEvent(ServerEvent.Type.MESSAGE, 3));
            hub.kick(7, new ServerEvent(ServerEvent.Type.ACCOUNT_LOCKED, 7));
            for (int i = 0; i < 100 && client.isConnected(); i++) {
                Thread.sleep(20);
            }
            assertFalse(client.isConnected());
            assertEquals(new ServerEvent(ServerEvent.Type.MESSAGE, 3), got.get(0));
            assertEquals(new ServerEvent(ServerEvent.Type.ACCOUNT_LOCKED, 7), got.get(1));
            assertEquals(ServerEvent.Type.DISCONNECTED, got.get(2).type());
        }
    }

    @Test
    void severalClientsAreServedAtOnce() throws Exception {
        try (RpcClient a = new RpcClient("localhost", server.boundPort());
             RpcClient b = new RpcClient("localhost", server.boundPort())) {
            assertEquals("hello a", a.service(Probe.UserApi.class).hello("a"));
            assertEquals("hello b", b.service(Probe.UserApi.class).hello("b"));
        }
    }

    @Test
    void aClassOutsideTheAllowListDropsTheConnection() throws Exception {
        try (Socket s = new Socket("localhost", server.boundPort())) {
            s.setSoTimeout(3000);
            ObjectOutputStream out = new ObjectOutputStream(s.getOutputStream());
            out.flush();
            ObjectInputStream in = Wire.input(s.getInputStream());
            // java.sql is not java.base and not chatapp: the filter must refuse it
            try {
                out.writeObject(new Call(1, "UserApi", "hello", new Object[]{new java.sql.Timestamp(0)}));
                out.flush();
            } catch (IOException serverAlreadyHungUp) {
                // on Windows the reset can arrive while we are still writing; that is the same outcome
            }
            assertThrows(IOException.class, in::readObject);
        }
    }

    @Test
    void aMessageThatIsNotACallDropsTheConnection() throws Exception {
        try (Socket s = new Socket("localhost", server.boundPort())) {
            s.setSoTimeout(3000);
            ObjectOutputStream out = new ObjectOutputStream(s.getOutputStream());
            out.flush();
            ObjectInputStream in = Wire.input(s.getInputStream());
            try {
                out.writeObject("hello");
                out.flush();
            } catch (IOException serverAlreadyHungUp) {
                // same as above
            }
            assertThrows(IOException.class, in::readObject);
        }
    }

    @Test
    void closingTheServerClosesClients() throws Exception {
        try (RpcClient client = new RpcClient("localhost", server.boundPort())) {
            client.service(Probe.UserApi.class).hello("x");
            server.close();
            for (int i = 0; i < 100 && client.isConnected(); i++) {
                TimeUnit.MILLISECONDS.sleep(20);
            }
            assertTrue(!client.isConnected());
        }
    }
}
