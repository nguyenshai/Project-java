package chatapp.common.net;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import chatapp.common.ServiceException;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ContractSerializationTest {

    @SuppressWarnings("unchecked")
    private static <T> T roundTrip(T value) throws Exception {
        var bytes = new ByteArrayOutputStream();
        try (var out = new ObjectOutputStream(bytes)) {
            out.writeObject(value);
        }
        try (var in = new ObjectInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
            return (T) in.readObject();
        }
    }

    @Test
    void callKeepsItsFields() throws Exception {
        var call = roundTrip(new Call(7, "UserService", "signIn", new Object[] {"mayachen", "chatapp123"}));
        assertEquals(7, call.id());
        assertEquals("UserService", call.service());
        assertEquals("signIn", call.method());
        assertArrayEquals(new Object[] {"mayachen", "chatapp123"}, call.args());
    }

    @Test
    void replyCarriesAResultOrAnError() throws Exception {
        var ok = roundTrip(Reply.ok(1, List.of("a", "b")));
        assertEquals(List.of("a", "b"), ok.result());
        assertNull(ok.error());

        var fail = roundTrip(Reply.fail(2, new ServiceException(ServiceException.Code.FORBIDDEN, "No.")));
        assertNull(fail.result());
        assertEquals(ServiceException.Code.FORBIDDEN, fail.error().code());
        assertEquals("No.", fail.error().getMessage());
    }

    @Test
    void serviceExceptionKeepsCodeAndFieldOrder() throws Exception {
        var fields = new LinkedHashMap<String, String>();
        fields.put("username", "Taken.");
        fields.put("email", "Invalid.");
        var copy = roundTrip(new ServiceException(fields));
        assertEquals(ServiceException.Code.RULE, copy.code());
        assertEquals("Taken.", copy.getMessage());
        assertEquals(List.of("username", "email"), List.copyOf(copy.fieldErrors().keySet()));
        assertEquals(Map.of("username", "Taken.", "email", "Invalid."), copy.fieldErrors());
    }

    @Test
    void serverEventKeepsTypeAndTarget() throws Exception {
        var event = roundTrip(new ServerEvent(ServerEvent.Type.MESSAGE, 42));
        assertEquals(new ServerEvent(ServerEvent.Type.MESSAGE, 42), event);
    }
}
