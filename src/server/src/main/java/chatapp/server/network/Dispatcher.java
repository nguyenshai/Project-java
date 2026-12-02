package chatapp.server.network;

import chatapp.common.ServiceException;
import chatapp.common.ServiceException.Code;
import chatapp.common.net.Anonymous;
import chatapp.common.net.Call;
import chatapp.common.net.Reply;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.Serializable;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;

/**
 * Turns a {@link Call} into a {@link Reply}. Fail-closed: anything unknown is refused, and only methods
 * declared on a registered interface can ever run.
 */
public final class Dispatcher {

    private static final Logger LOG = LoggerFactory.getLogger(Dispatcher.class);

    private final ServiceRegistry registry;

    public Dispatcher(ServiceRegistry registry) {
        this.registry = registry;
    }

    public Reply handle(Session session, Call call) {
        try {
            return Reply.ok(call.id(), run(session, call));
        } catch (ServiceException e) {
            return Reply.fail(call.id(), e);
        } catch (RuntimeException e) {
            LOG.error("Call {}.{} failed", call.service(), call.method(), e);
            return Reply.fail(call.id(), new ServiceException(Code.SERVER, "Something went wrong on the server."));
        }
    }

    private Object run(Session session, Call call) {
        ServiceRegistry.Entry entry = registry.find(call.service());
        if (entry == null) {
            throw new ServiceException(Code.FORBIDDEN, "Unknown service.");
        }
        Method method = call.method() == null ? null : entry.methods().get(call.method());
        if (method == null) {
            throw new ServiceException(Code.FORBIDDEN, "Unknown method.");
        }
        if (!method.isAnnotationPresent(Anonymous.class)) {
            if (!session.isSignedIn()) {
                throw new ServiceException(Code.NOT_SIGNED_IN, "Please sign in first.");
            }
            if (session.role() != entry.role()) {
                throw new ServiceException(Code.FORBIDDEN, "You are not allowed to do this.");
            }
        }
        Object[] args = call.args() == null ? new Object[0] : call.args();
        if (args.length != method.getParameterCount()) {
            throw new IllegalArgumentException("Wrong number of arguments for " + method.getName());
        }
        Object service = session.services().computeIfAbsent(call.service(), name -> entry.factory().apply(session));
        Object result;
        try {
            result = method.invoke(service, args);
        } catch (InvocationTargetException e) {
            if (e.getCause() instanceof ServiceException se) {
                throw se;
            }
            if (e.getCause() instanceof RuntimeException re) {
                throw re;
            }
            throw new IllegalStateException(e.getCause());
        } catch (IllegalAccessException e) {
            throw new IllegalStateException(e);
        }
        if (result != null && !(result instanceof Serializable)) {
            throw new IllegalStateException(method.getName() + " returned a value that cannot be sent");
        }
        return result;
    }
}
