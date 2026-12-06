package chatapp.user.net;

import chatapp.common.ServiceException;
import chatapp.common.net.ClientConfig;
import chatapp.common.net.ServerEvent;
import chatapp.common.service.UserService;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * A {@link UserService} that connects on its first call and connects again, with a new {@link Link}, when the
 * connection is gone (an {@code RpcClient} never reconnects by itself). A failed connect is not remembered: the
 * next call simply tries again. A new connection is a new, signed-out server session, so the person signs in again.
 */
public final class ReconnectingUserService implements AutoCloseable {

    private final Supplier<Link> connector;
    private final Object lock = new Object();
    private final List<Consumer<ServerEvent>> listeners = new CopyOnWriteArrayList<>();
    private final UserService proxy;
    private Link link; // guarded by lock

    public ReconnectingUserService(Supplier<Link> connector) {
        this.connector = connector;
        this.proxy = (UserService) Proxy.newProxyInstance(UserService.class.getClassLoader(),
                new Class<?>[]{UserService.class}, (self, method, args) -> {
                    if (method.getDeclaringClass() == Object.class) {
                        return switch (method.getName()) {
                            case "equals" -> self == args[0];
                            case "hashCode" -> System.identityHashCode(self);
                            default -> "UserService (reconnecting)";
                        };
                    }
                    UserService target = target(method.getName().equals("signOut") && method.getParameterCount() == 0);
                    if (target == null) {
                        return null; // sign out with no live connection: nothing to sign out of
                    }
                    try {
                        return method.invoke(target, args);
                    } catch (InvocationTargetException e) {
                        throw e.getCause();
                    }
                });
    }

    public ReconnectingUserService(ClientConfig config) {
        this(() -> new RpcLink(config));
    }

    /** The service to call. Every call goes through here, so a dead connection is replaced before it is used. */
    public UserService service() {
        return proxy;
    }

    /**
     * The listener gets the events of the current connection and of every later one, including DISCONNECTED.
     * It runs on a connection's reader thread.
     */
    public void onEvent(Consumer<ServerEvent> listener) {
        listeners.add(listener);
    }

    /** Closes the current connection. A later call connects again. */
    @Override
    public void close() {
        Link old;
        synchronized (lock) {
            old = link;
            link = null;
        }
        if (old != null) {
            old.close();
        }
    }

    /** The service of the live link, connecting first if needed; null when {@code onlyIfConnected} and there is none. */
    private UserService target(boolean onlyIfConnected) {
        synchronized (lock) {
            if (link == null || !link.isConnected()) {
                if (onlyIfConnected) {
                    return null;
                }
                Link fresh = connector.get(); // may throw ServiceException(CONNECTION): tried again on the next call
                fresh.onEvent(this::forward);
                link = fresh;
            }
            return link.service();
        }
    }

    private void forward(ServerEvent event) {
        for (Consumer<ServerEvent> listener : listeners) {
            listener.accept(event);
        }
    }
}
