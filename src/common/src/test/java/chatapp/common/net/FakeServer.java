package chatapp.common.net;

import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.function.BiConsumer;

/** One-connection scripted server for client tests. */
final class FakeServer implements AutoCloseable {

    private final ServerSocket server;
    private final BiConsumer<FakeServer, Call> handler;
    private volatile ObjectOutputStream out;
    private volatile Socket client;

    FakeServer(BiConsumer<FakeServer, Call> handler) throws IOException {
        this.handler = handler;
        this.server = new ServerSocket(0);
        Thread t = new Thread(this::run, "fake-server");
        t.setDaemon(true);
        t.start();
    }

    int port() {
        return server.getLocalPort();
    }

    private void run() {
        try {
            client = server.accept();
            ObjectOutputStream o = new ObjectOutputStream(client.getOutputStream());
            o.flush();
            ObjectInputStream in = Wire.input(client.getInputStream());
            out = o;
            while (true) {
                Object message = in.readObject();
                if (message instanceof Call call) {
                    handler.accept(this, call);
                }
            }
        } catch (IOException | ClassNotFoundException e) {
            // client went away or we were closed
        }
    }

    /** Sends a reply or an event to the client. */
    synchronized void send(Object message) {
        try {
            Wire.write(out, message);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Waits until the client has connected and the streams are ready. */
    void awaitConnected() throws InterruptedException {
        for (int i = 0; i < 500 && out == null; i++) {
            Thread.sleep(10);
        }
    }

    /** Closes the connection without a goodbye, as a crashed server would. */
    void drop() {
        try {
            client.close();
        } catch (IOException ignored) {
            // already closed
        }
    }

    @Override
    public void close() {
        try {
            server.close();
        } catch (IOException ignored) {
            // already closed
        }
        if (client != null) {
            drop();
        }
    }
}
