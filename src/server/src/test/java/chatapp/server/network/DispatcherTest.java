package chatapp.server.network;

import chatapp.common.ServiceException.Code;
import chatapp.common.net.Call;
import chatapp.common.net.Reply;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.ObjectOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class DispatcherTest {

    private final EventHub hub = new EventHub();
    private final Dispatcher dispatcher = new Dispatcher(Probe.registry());

    private Session session() throws IOException {
        return new Session(new ObjectOutputStream(new ByteArrayOutputStream()), () -> { }, hub);
    }

    private Reply call(Session s, String service, String method, Object... args) {
        return dispatcher.handle(s, new Call(1, service, method, args));
    }

    @Test
    void anonymousMethodWorksWithoutSignIn() throws IOException {
        Reply r = call(session(), "UserApi", "hello", "Ann");
        assertEquals("hello Ann", r.result());
        assertNull(r.error());
    }

    @Test
    void unsignedCallIsRefused() throws IOException {
        assertEquals(Code.NOT_SIGNED_IN, call(session(), "UserApi", "whoAmI").error().code());
    }

    @Test
    void signedInUserCanCallUserMethods() throws IOException {
        Session s = session();
        call(s, "UserApi", "signInAs", "USER");
        assertEquals("account 7", call(s, "UserApi", "whoAmI").result());
    }

    @Test
    void wrongRoleIsForbidden() throws IOException {
        Session s = session();
        call(s, "UserApi", "signInAs", "USER");
        assertEquals(Code.FORBIDDEN, call(s, "AdminApi", "adminOnly").error().code());
        Session admin = session();
        call(admin, "UserApi", "signInAs", "ADMIN");
        assertEquals("admin data", call(admin, "AdminApi", "adminOnly").result());
    }

    @Test
    void unknownServiceAndMethodAreForbidden() throws IOException {
        Session s = session();
        assertEquals(Code.FORBIDDEN, call(s, "Nope", "x").error().code());
        assertEquals(Code.FORBIDDEN, call(s, "UserApi", "hidden").error().code());
        assertEquals(Code.FORBIDDEN, call(s, "UserApi", "toString").error().code());
        assertEquals(Code.FORBIDDEN, call(s, "UserApi", "getClass").error().code());
    }

    @Test
    void unexpectedFailureHidesTheDetails() throws IOException {
        Session s = session();
        call(s, "UserApi", "signInAs", "USER");
        Reply r = call(s, "UserApi", "crash");
        assertEquals(Code.SERVER, r.error().code());
        assertEquals("Something went wrong on the server.", r.error().getMessage());
    }

    @Test
    void wrongArgumentsAndUnsendableResultsAreServerErrors() throws IOException {
        Session s = session();
        call(s, "UserApi", "signInAs", "USER");
        assertEquals(Code.SERVER, call(s, "UserApi", "hello").error().code());
        assertEquals(Code.SERVER, call(s, "UserApi", "hello", 5).error().code());
        assertEquals(Code.SERVER, call(s, "UserApi", "notSendable").error().code());
    }

    @Test
    void serviceObjectIsBuiltOncePerSession() throws IOException {
        Session s = session();
        call(s, "UserApi", "hello", "a");
        assertNotNull(s.services().get("UserApi"));
        Object first = s.services().get("UserApi");
        call(s, "UserApi", "hello", "b");
        assertEquals(first, s.services().get("UserApi"));
    }

    @Test
    void overloadedInterfacesAndDuplicatesAreRefusedAtRegistration() {
        ServiceRegistry r = new ServiceRegistry();
        assertThrows(IllegalArgumentException.class,
                () -> r.register(Probe.Overloaded.class, Role.USER, s -> null));
        assertThrows(IllegalArgumentException.class,
                () -> r.register(String.class, Role.USER, s -> null));
        r.register(Probe.AdminApi.class, Role.ADMIN, s -> () -> "x");
        assertThrows(IllegalArgumentException.class,
                () -> r.register(Probe.AdminApi.class, Role.ADMIN, s -> () -> "y"));
    }
}
