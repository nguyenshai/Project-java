package chatapp.user;

import chatapp.common.service.UserService;
import chatapp.user.preview.PreviewServer;
import org.junit.jupiter.api.Test;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import static chatapp.user.preview.PreviewServer.SAMPLE_PASSWORD;
import static chatapp.user.preview.PreviewServer.SAMPLE_USERNAME;
import static org.junit.jupiter.api.Assertions.assertEquals;

/** The values of {@link UserService} will travel over a socket in Version 2, so each must survive serialization. */
class ViewsSerializableTest {
    @Test
    void everyUserServiceResultIsSerializable() throws Exception {
        UserService s = new PreviewServer();
        s.signIn(SAMPLE_USERNAME, SAMPLE_PASSWORD);
        long chatId = s.chats("").getFirst().id();
        long groupId = s.groups("").getFirst().id();
        roundTrip(s.me());
        roundTrip(s.friends(""));
        roundTrip(s.online(""));
        roundTrip(s.requests(""));
        roundTrip(s.sent());
        roundTrip(s.findPeople("a"));
        roundTrip(s.chats(""));
        roundTrip(s.messages(chatId));
        roundTrip(s.searchAll("a"));
        roundTrip(s.groups(""));
        roundTrip(s.group(groupId));
    }

    private static void roundTrip(Object original) throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ObjectOutputStream out = new ObjectOutputStream(bytes)) {
            out.writeObject(original);
        }
        Object copy;
        try (ObjectInputStream in = new ObjectInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
            copy = in.readObject();
        }
        assertEquals(original, copy);
    }
}
