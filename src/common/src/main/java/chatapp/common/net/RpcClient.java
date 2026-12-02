package chatapp.common.net;

import chatapp.common.ServiceException;
import chatapp.common.ServiceException.Code;

import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

/**
 * One TCP connection to the server. {@link #service(Class)} gives a proxy: each method
 * call becomes a {@link Call}, the calling thread waits for the matching {@link Reply}
 * (at most the timeout), and a reader thread delivers replies and {@link ServerEvent}s.
 * <p>
 * No automatic reconnect: when the connection drops, pending calls fail with
 * {@link Code#CONNECTION} and one {@code DISCONNECTED} event is sent.
 */
public final class RpcClient implements AutoCloseable {

    public static final long DEFAULT_TIMEOUT_MS = 10_000;
    private static final int CONNECT_TIMEOUT_MS = 5_000;

    private final Socket socket;
    private final ObjectOutputStream out;
    private final ObjectInputStream in;
    private final long timeoutMs;
    private final AtomicLong nextId = new AtomicLong(1);
    private final Map<Long, CompletableFuture<Reply>> pending = new ConcurrentHashMap<>();
    private final List<Consumer<ServerEvent>> listeners = new CopyOnWriteArrayList<>();
    private final AtomicBoolean closed = new AtomicBoolean();
    private final AtomicBoolean dead = new AtomicBoolean();

    public RpcClient(ClientConfig config) {
        this(config.host(), config.port());
    }

    public RpcClient(String host, int port) {
        this(host, port, DEFAULT_TIMEOUT_MS);
    }

    RpcClient(String host, int port, long timeoutMs) {
        this.timeoutMs = timeoutMs;
        Socket s = new Socket();
        try {
            s.connect(new InetSocketAddress(host, port), CONNECT_TIMEOUT_MS);
            s.setTcpNoDelay(true);
            // Output stream first and flushed, so both ends can read each other's header: no deadlock.
            this.out = new ObjectOutputStream(s.getOutputStream());
            this.out.flush();
            this.in = Wire.input(s.getInputStream());
        } catch (IOException e) {
            try {
                s.close();
            } catch (IOException ignored) {
                // nothing more to do
            }
            throw new ServiceException(Code.CONNECTION,
                    "Cannot connect to server " + host + ":" + port);
        }
        this.socket = s;
        Thread reader = new Thread(this::readLoop, "rpc-reader");
        reader.setDaemon(true);
        reader.start();
    }

    /** A proxy for {@code api}; its methods throw {@link ServiceException} on any failure. */
    public <T> T service(Class<T> api) {
        if (!api.isInterface()) {
            throw new IllegalArgumentException(api.getName() + " is not an interface");
        }
        InvocationHandler handler = (proxy, method, args) -> {
            if (method.getDeclaringClass() == Object.class) {
                return switch (method.getName()) {
                    case "equals" -> proxy == args[0];
                    case "hashCode" -> System.identityHashCode(proxy);
                    default -> api.getSimpleName() + " proxy";
                };
            }
            return invoke(api.getSimpleName(), method, args);
        };
        return api.cast(Proxy.newProxyInstance(api.getClassLoader(), new Class<?>[]{api}, handler));
    }

    /** Listener runs on the reader thread: Swing code must use {@code SwingUtilities.invokeLater}. */
    public void onEvent(Consumer<ServerEvent> listener) {
        listeners.add(listener);
    }

    public boolean isConnected() {
        return !dead.get() && !closed.get();
    }

    @Override
    public void close() {
        if (closed.compareAndSet(false, true)) {
            closeSocket();
            failAll(new ServiceException(Code.CONNECTION, "Connection closed"));
        }
    }

    private Object invoke(String service, Method method, Object[] args) {
        if (!isConnected()) {
            throw new ServiceException(Code.CONNECTION, "Not connected to the server");
        }
        long id = nextId.getAndIncrement();
        CompletableFuture<Reply> future = new CompletableFuture<>();
        pending.put(id, future);
        try {
            synchronized (out) {
                Wire.write(out, new Call(id, service, method.getName(),
                        args == null ? new Object[0] : args));
            }
        } catch (IOException e) {
            pending.remove(id);
            connectionLost();
            throw new ServiceException(Code.CONNECTION, "Connection lost");
        }
        Reply reply;
        try {
            reply = future.get(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            pending.remove(id);
            throw new ServiceException(Code.CONNECTION, "The server did not respond");
        } catch (InterruptedException e) {
            pending.remove(id);
            Thread.currentThread().interrupt();
            throw new ServiceException(Code.CONNECTION, "Interrupted while waiting for the server");
        } catch (ExecutionException e) {
            if (e.getCause() instanceof ServiceException se) {
                throw se;
            }
            throw new ServiceException(Code.CONNECTION, "Connection lost");
        }
        if (reply.error() != null) {
            throw reply.error();
        }
        return reply.result();
    }

    private void readLoop() {
        try {
            while (true) {
                Object message = in.readObject();
                if (message instanceof Reply reply) {
                    CompletableFuture<Reply> f = pending.remove(reply.id());
                    if (f != null) {
                        f.complete(reply);
                    }
                } else if (message instanceof ServerEvent event) {
                    fire(event);
                }
            }
        } catch (IOException | ClassNotFoundException | RuntimeException e) {
            // end of stream, or a message the filter refused: the link is unusable
        }
        connectionLost();
    }

    private void connectionLost() {
        if (!dead.compareAndSet(false, true)) {
            return;
        }
        closeSocket();
        failAll(new ServiceException(Code.CONNECTION, "Connection lost"));
        if (!closed.get()) {
            fire(new ServerEvent(ServerEvent.Type.DISCONNECTED, 0));
        }
    }

    private void fire(ServerEvent event) {
        for (Consumer<ServerEvent> l : listeners) {
            try {
                l.accept(event);
            } catch (RuntimeException ignored) {
                // a bad listener must not stop the reader
            }
        }
    }

    private void failAll(ServiceException error) {
        for (Long id : List.copyOf(pending.keySet())) {
            CompletableFuture<Reply> f = pending.remove(id);
            if (f != null) {
                f.completeExceptionally(error);
            }
        }
    }

    private void closeSocket() {
        try {
            socket.close();
        } catch (IOException ignored) {
            // already closed
        }
    }
}
