package chatapp.server.network;

import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

/**
 * The service interfaces the server answers to. Calls name an interface by its simple name and a method
 * by name only, so an overloaded method is refused at registration.
 */
public final class ServiceRegistry {

    /** One registered interface: who may use it, how to build it, which methods are callable. */
    record Entry(Class<?> api, Role role, Function<Session, ?> factory, Map<String, Method> methods) {
    }

    private final Map<String, Entry> entries = new ConcurrentHashMap<>();

    public <T> void register(Class<T> api, Role role, Function<Session, ? extends T> factory) {
        if (!api.isInterface()) {
            throw new IllegalArgumentException(api.getName() + " is not an interface");
        }
        Map<String, Method> methods = new HashMap<>();
        for (Method m : api.getMethods()) {
            if (methods.put(m.getName(), m) != null) {
                throw new IllegalArgumentException(api.getName() + " overloads method " + m.getName());
            }
        }
        if (entries.putIfAbsent(api.getSimpleName(), new Entry(api, role, factory, Map.copyOf(methods))) != null) {
            throw new IllegalArgumentException("Service " + api.getSimpleName() + " is already registered");
        }
    }

    Entry find(String serviceName) {
        return serviceName == null ? null : entries.get(serviceName);
    }
}
