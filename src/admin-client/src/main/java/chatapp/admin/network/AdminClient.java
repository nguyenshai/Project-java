package chatapp.admin.network;

import chatapp.common.ServiceException;
import chatapp.common.dto.admin.AdminProfile;
import chatapp.common.net.ClientConfig;
import chatapp.common.net.RpcClient;
import chatapp.common.net.ServerEvent;
import chatapp.common.service.AdminService;

import java.util.function.Supplier;

/**
 * The Admin client's one connection to the server. It connects when the administrator signs in (so a wrong
 * server address shows up as a sign-in error, not at start-up) and reconnects on the next sign-in after the link
 * is lost. Calls block: run them off the Swing thread.
 */
public final class AdminClient implements AutoCloseable {

    /** Signs in; used by the login page, so tests can replace the server with a lambda. */
    @FunctionalInterface
    public interface Authenticator {
        AdminProfile signIn(String username, String password) throws ServiceException;
    }

    private final Supplier<RpcClient> connector;
    private volatile RpcClient rpc;
    private volatile Runnable onLost = () -> { };

    public AdminClient(Supplier<RpcClient> connector) {
        this.connector = connector;
    }

    /** A client that reads the server address from {@code chatapp.properties}. */
    public static AdminClient fromConfig() {
        return new AdminClient(() -> new RpcClient(ClientConfig.load()));
    }

    /**
     * Called (on the connection's reader thread, not the Swing thread) when the server ends a signed-in
     * connection: stopped, account locked or deleted, network lost. Not called after {@link #signOut()}.
     */
    public void onConnectionLost(Runnable listener) {
        this.onLost = listener;
    }

    public synchronized AdminProfile signIn(String username, String password) {
        RpcClient current = rpc;
        if (current == null || !current.isConnected()) {
            closeQuietly(current);
            current = connector.get(); // throws ServiceException(CONNECTION) when the server cannot be reached
            RpcClient mine = current;
            current.onEvent(event -> {
                if (event.type() == ServerEvent.Type.DISCONNECTED && rpc == mine) {
                    onLost.run();
                }
            });
            rpc = current;
        }
        return current.service(AdminService.class).signIn(username, password);
    }

    /**
     * The administrator's service for the screens. It always talks to the current connection, so a screen keeps
     * working after a reconnect; with no connection every call fails with {@code CONNECTION}.
     */
    public AdminService service() {
        return (AdminService) java.lang.reflect.Proxy.newProxyInstance(AdminService.class.getClassLoader(),
                new Class<?>[]{AdminService.class}, (proxy, method, args) -> {
                    RpcClient current = rpc;
                    if (current == null) {
                        throw new ServiceException(ServiceException.Code.CONNECTION, "Not connected to the server.");
                    }
                    try {
                        return method.invoke(current.service(AdminService.class), args);
                    } catch (java.lang.reflect.InvocationTargetException e) {
                        throw e.getCause();
                    }
                });
    }

    /**
     * Leaves at once and is safe on the Swing thread: the connection is let go here, and telling the server and
     * closing that one connection happen on a background thread. A sign-in made right after therefore opens a new
     * connection, and the late close cannot cut it off.
     */
    public void signOut() {
        RpcClient current;
        synchronized (this) {
            current = rpc;
            rpc = null; // so closing it below is not reported as a lost connection
        }
        if (current == null) {
            return;
        }
        Thread.ofVirtual().name("admin-sign-out").start(() -> {
            try {
                current.service(AdminService.class).signOut();
            } catch (RuntimeException ignored) {
                // leaving anyway
            }
            closeQuietly(current);
        });
    }

    @Override
    public synchronized void close() {
        RpcClient current = rpc;
        rpc = null;
        closeQuietly(current);
    }

    private static void closeQuietly(RpcClient client) {
        if (client != null) {
            client.close();
        }
    }
}
