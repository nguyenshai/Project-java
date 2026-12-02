package chatapp.server.network;

import chatapp.common.net.Anonymous;

/** Test-only service interfaces and their implementation. */
final class Probe {

    private Probe() {
    }

    public interface UserApi {
        @Anonymous
        String signInAs(String role);

        @Anonymous
        String hello(String name);

        String whoAmI();

        Object notSendable();

        void crash();
    }

    public interface AdminApi {
        String adminOnly();
    }

    public interface Overloaded {
        void a(String x);

        void a(int x);
    }

    /** The implementation also has a method that is not on the interface. */
    static final class UserImpl implements UserApi {
        private final Session session;

        UserImpl(Session session) {
            this.session = session;
        }

        @Override
        public String signInAs(String role) {
            session.signIn(7, Role.valueOf(role));
            return "ok";
        }

        @Override
        public String hello(String name) {
            return "hello " + name;
        }

        @Override
        public String whoAmI() {
            return "account " + session.accountId();
        }

        @Override
        public Object notSendable() {
            return new Object();
        }

        @Override
        public void crash() {
            throw new IllegalStateException("secret internal detail");
        }

        public String hidden() {
            return "not on the interface";
        }
    }

    static ServiceRegistry registry() {
        ServiceRegistry r = new ServiceRegistry();
        r.register(UserApi.class, Role.USER, UserImpl::new);
        r.register(AdminApi.class, Role.ADMIN, s -> () -> "admin data");
        return r;
    }
}
