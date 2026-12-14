package chatapp.server.network;

import chatapp.common.net.Call;
import chatapp.common.net.Wire;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Accepts connections; each gets a virtual thread that reads {@link Call}s one at a time and answers them.
 */
public final class TcpServer implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(TcpServer.class);
    static final int MAX_SESSIONS = 500;
    private static final int HANDSHAKE_TIMEOUT_MS = 10_000;

    private final int port;
    private final Dispatcher dispatcher;
    private final EventHub hub;
    private final Set<Session> open = ConcurrentHashMap.newKeySet();
    private final ExecutorService workers = Executors.newVirtualThreadPerTaskExecutor();
    private volatile ServerSocket server;

    public TcpServer(int port, Dispatcher dispatcher, EventHub hub) {
        this.port = port;
        this.dispatcher = dispatcher;
        this.hub = hub;
    }

    /** Starts listening. Port 0 picks a free port (see {@link #boundPort()}). */
    public void start() throws IOException {
        server = new ServerSocket(port);
        Thread acceptor = new Thread(this::acceptLoop, "tcp-accept");
        acceptor.start();
        LOG.info("Server listening on port {}", boundPort());
    }

    public int boundPort() {
        return server.getLocalPort();
    }

    private void acceptLoop() {
        while (!server.isClosed()) {
            try {
                Socket socket = server.accept();
                if (open.size() >= MAX_SESSIONS) {
                    socket.close();
                    continue;
                }
                workers.execute(() -> serve(socket));
            } catch (IOException e) {
                if (!server.isClosed()) {
                    LOG.warn("Accept failed: {}", e.getMessage());
                }
            }
        }
    }

    private void serve(Socket socket) {
        Session session = null;
        try {
            socket.setTcpNoDelay(true);
            socket.setSoTimeout(HANDSHAKE_TIMEOUT_MS);
            // Output stream first and flushed, then input: matches the client, so no header deadlock.
            ObjectOutputStream out = new ObjectOutputStream(socket.getOutputStream());
            out.flush();
            ObjectInputStream in = Wire.input(socket.getInputStream());
            socket.setSoTimeout(0);
            session = new Session(out, socket, hub, socket.getInetAddress().getHostAddress());
            session.queueEvents();
            open.add(session);
            while (session.isOpen()) {
                Object message = Wire.read(in);
                if (!(message instanceof Call call)) {
                    break; // clients only ever send calls
                }
                session.send(dispatcher.handle(session, call));
                if (session.closeRequested()) {
                    break; // a service asked to hang up after its reply (for example too many wrong passwords)
                }
            }
        } catch (IOException | ClassNotFoundException | RuntimeException e) {
            // client left, or sent something the filter refused: drop the connection
            LOG.debug("Connection ended: {}", e.toString());
        } finally {
            if (session != null) {
                open.remove(session);
                session.close();
            } else {
                try {
                    socket.close();
                } catch (IOException ignored) {
                    // already closed
                }
            }
        }
    }

    @Override
    public void close() {
        ServerSocket s = server;
        if (s != null) {
            try {
                s.close();
            } catch (IOException ignored) {
                // already closed
            }
        }
        for (Session session : Set.copyOf(open)) {
            session.close();
        }
        workers.shutdownNow();
    }
}
