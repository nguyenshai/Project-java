package chatapp.server.service.user;

import chatapp.common.ServiceException;
import chatapp.common.ServiceException.Code;
import chatapp.common.dto.user.Views.Group;
import chatapp.common.dto.user.Views.Member;
import chatapp.common.net.RpcClient;
import chatapp.common.net.ServerEvent;
import chatapp.common.service.UserService;
import chatapp.server.dao.AccountDao;
import chatapp.server.dao.DbTestBase;
import chatapp.server.network.Dispatcher;
import chatapp.server.network.EventHub;
import chatapp.server.network.Role;
import chatapp.server.network.ServiceRegistry;
import chatapp.server.network.TcpServer;
import chatapp.server.service.SignInGuard;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class GroupsTest extends DbTestBase {
    @Test
    void groupChangesReachMembersAndWriteActivityHistory() throws Exception {
        EventHub hub = new EventHub();
        AccountDao accounts = new AccountDao();
        SignInGuard guard = new SignInGuard();
        ServiceRegistry registry = new ServiceRegistry();
        registry.register(UserService.class, Role.USER,
                session -> new UserServiceImpl(session, db, accounts, hub, guard, 0));

        try (TcpServer server = new TcpServer(0, new Dispatcher(registry), hub)) {
            server.start();
            try (RpcClient client = new RpcClient("localhost", server.boundPort());
                 RpcClient friend = new RpcClient("localhost", server.boundPort())) {
                var events = new LinkedBlockingQueue<ServerEvent>();
                friend.onEvent(event -> {
                    if (event.type() == ServerEvent.Type.GROUP) {
                        events.add(event);
                    }
                });
                UserService maya = client.service(UserService.class);
                UserService noah = friend.service(UserService.class);
                maya.signIn("mayachen", "chatapp123");
                long noahId = noah.signIn("noahp", "chatapp123").id();

                assertEquals("Add at least one other member.", assertThrows(ServiceException.class,
                        () -> maya.createGroup("Solo", List.of("mayachen"))).fieldErrors().get("members"));
                Group group = maya.createGroup("Nhóm 100%_🎉 <html>", List.of("@NOAHP", "noahp"));
                long id = group.id();
                assertEquals(new ServerEvent(ServerEvent.Type.GROUP, id), events.poll(5, TimeUnit.SECONDS));
                assertTrue(maya.group(id).meAdmin());
                assertFalse(noah.group(id).meAdmin());
                assertEquals(List.of(id), noah.groups("%_🎉").stream().map(Group::id).toList());
                assertEquals(2, group.members().size());
                assertEquals(Code.FORBIDDEN,
                        assertThrows(ServiceException.class, () -> maya.group(Long.MAX_VALUE)).code());
                assertThrows(ServiceException.class, () -> noah.rename(id, "Denied"));
                assertThrows(ServiceException.class, () -> noah.addMember(id, "avab"));
                assertThrows(ServiceException.class, () -> noah.makeAdmin(id, noahId));
                assertThrows(ServiceException.class, () -> maya.removeMember(id, noahId));
                assertThrows(ServiceException.class, () -> maya.addMember(id, "linhng"));

                maya.rename(id, "Renamed");
                assertEquals(new ServerEvent(ServerEvent.Type.GROUP, id), events.poll(5, TimeUnit.SECONDS));
                Group expanded = maya.addMember(id, "avab");
                assertEquals(new ServerEvent(ServerEvent.Type.GROUP, id), events.poll(5, TimeUnit.SECONDS));
                long ava = expanded.members().stream().filter(m -> m.username().equals("avab"))
                        .mapToLong(Member::userId).findFirst().orElseThrow();
                maya.makeAdmin(id, noahId);
                assertEquals(new ServerEvent(ServerEvent.Type.GROUP, id), events.poll(5, TimeUnit.SECONDS));
                assertTrue(noah.group(id).meAdmin());

                long message = noah.send(id, "Hello group!").id();
                maya.removeMember(id, noahId);
                assertEquals(new ServerEvent(ServerEvent.Type.GROUP, id), events.poll(5, TimeUnit.SECONDS));
                assertEquals(Code.FORBIDDEN, assertThrows(ServiceException.class, () -> noah.group(id)).code());
                assertEquals("You are no longer in this conversation.",
                        assertThrows(ServiceException.class, () -> noah.messages(id)).getMessage());
                assertTrue(maya.messages(id).stream().anyMatch(m -> m.id() == message));
                assertTrue(maya.group(id).members().stream().anyMatch(m -> m.userId() == ava));

                assertEquals(List.of("CREATED", "MEMBER_ADDED", "RENAMED", "MEMBER_ADDED",
                        "ROLE_CHANGED", "MEMBER_REMOVED"), eventTypes(id));
                assertFalse(maya.addMember(id, "noahp").members().stream()
                        .filter(m -> m.userId() == noahId).findFirst().orElseThrow().admin());
            }
        }
    }

    private List<String> eventTypes(long id) {
        return db.read(c -> {
            try (var ps = c.prepareStatement("SELECT type FROM group_event WHERE conversation_id = ? ORDER BY id")) {
                ps.setLong(1, id);
                try (var rs = ps.executeQuery()) {
                    List<String> types = new ArrayList<>();
                    while (rs.next()) {
                        types.add(rs.getString(1));
                    }
                    return types;
                }
            }
        });
    }
}
