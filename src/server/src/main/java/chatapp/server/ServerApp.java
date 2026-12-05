package chatapp.server;

import chatapp.common.service.AdminService;
import chatapp.common.service.UserService;
import chatapp.server.config.ServerConfig;
import chatapp.server.network.Role;
import chatapp.server.service.AdminServiceImpl;
import chatapp.server.service.SignInGuard;
import chatapp.server.service.user.UserServiceImpl;
import chatapp.server.dao.AccountDao;
import chatapp.server.dao.Db;
import chatapp.server.network.Dispatcher;
import chatapp.server.network.EventHub;
import chatapp.server.network.ServiceRegistry;
import chatapp.server.network.TcpServer;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;

/**
 * Starts the chat server. Spring only wires and shuts down; the logic is plain classes in
 * {@code chatapp.server.network}. Services are registered in {@link #registry()} as they are built.
 */
@SpringBootApplication
public class ServerApp {

    public static void main(String[] args) {
        // The JDBC driver sends the JVM time zone to PostgreSQL. Windows reports Vietnam as the old name
        // "Asia/Saigon", which PostgreSQL 17 no longer knows ("invalid value for parameter TimeZone").
        if ("Asia/Saigon".equals(java.util.TimeZone.getDefault().getID())) {
            java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("Asia/Ho_Chi_Minh"));
        }
        SpringApplication.run(ServerApp.class, args);
    }

    @Bean
    ServerConfig config() {
        return ServerConfig.load();
    }

    @Bean
    EventHub eventHub() {
        return new EventHub();
    }

    @Bean
    Db db(ServerConfig config) {
        return new Db(config.dbUrl(), config.dbUser(), config.dbPassword());
    }

    @Bean
    AccountDao accountDao() {
        return new AccountDao();
    }

    /** One for the whole server: wrong sign-ins are counted per IP address across connections. */
    @Bean
    SignInGuard signInGuard() {
        return new SignInGuard();
    }

    @Bean
    ServiceRegistry registry(Db db, AccountDao accounts, EventHub hub, SignInGuard guard) {
        ServiceRegistry registry = new ServiceRegistry();
        registry.register(AdminService.class, Role.ADMIN,
                session -> new AdminServiceImpl(session, db, accounts, hub, guard));
        registry.register(UserService.class, Role.USER,
                session -> new UserServiceImpl(session, db, accounts, hub, guard));
        return registry;
    }

    @Bean(initMethod = "start", destroyMethod = "close")
    TcpServer tcpServer(ServerConfig config, ServiceRegistry registry, EventHub hub) {
        return new TcpServer(config.port(), new Dispatcher(registry), hub);
    }
}
