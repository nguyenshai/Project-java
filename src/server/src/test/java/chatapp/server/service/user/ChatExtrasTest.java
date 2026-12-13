package chatapp.server.service.user;

import chatapp.common.ServiceException;
import chatapp.common.ServiceException.Code;
import chatapp.common.dto.user.Views.Chat;
import chatapp.common.dto.user.Views.Message;
import chatapp.server.dao.AccountDao;
import chatapp.server.dao.DbTestBase;
import chatapp.server.network.EventHub;
import chatapp.server.network.Session;
import chatapp.server.service.SignInGuard;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.ObjectOutputStream;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class ChatExtrasTest extends DbTestBase {
    private final AccountDao accounts = new AccountDao();
    private final EventHub hub = new EventHub();

    @Test
    void reportsOnlyVisibleMessagesFromOthersAndPersistsTheReason() throws Exception {
        UserServiceImpl maya = signedIn("mayachen");
        UserServiceImpl ava = signedIn("avab");
        UserServiceImpl ethan = signedIn("ethanp");
        long chat = maya.chatWith(ava.me().id()).id();
        Message mine = maya.send(chat, "From Maya");
        Message theirs = ava.send(chat, "From Ava");

        assertThrows(ServiceException.class, () -> maya.reportSpam(mine.id(), "Spam"));
        assertThrows(ServiceException.class, () -> ethan.reportSpam(theirs.id(), "Spam"));
        assertThrows(ServiceException.class, () -> maya.reportSpam(theirs.id(), " "));
        maya.reportSpam(theirs.id(), "Unwanted promotion");
        assertTrue(maya.messages(chat).stream().filter(m -> m.id() == theirs.id()).findFirst().orElseThrow().reportedByMe());
        assertEquals("You already reported this message.",
                assertThrows(ServiceException.class, () -> maya.reportSpam(theirs.id(), "Other")).getMessage());
        db.read(c -> {
            try (var ps = c.prepareStatement("""
                    SELECT reason, reported_content FROM spam_report WHERE reporter_id = ? AND message_id = ?
                    """)) {
                ps.setLong(1, maya.me().id());
                ps.setLong(2, theirs.id());
                try (var rs = ps.executeQuery()) {
                    assertTrue(rs.next());
                    assertEquals("Unwanted promotion", rs.getString("reason"));
                    assertNull(rs.getString("reported_content"));
                    assertFalse(rs.next());
                }
            }
            return null;
        });

        Message hidden = ava.send(chat, "Hidden");
        maya.delete(chat, List.of(hidden.id()));
        assertThrows(ServiceException.class, () -> maya.reportSpam(hidden.id(), "Spam"));
    }

    @Test
    void passesOnlyRecentVisiblePlainTextToTheAssistant() throws Exception {
        UserServiceImpl maya = signedIn("mayachen");
        UserServiceImpl noah = signedIn("noahp");
        long chat = maya.chatWith(noah.me().id()).id();
        maya.clearHistory(chat);
        maya.send(chat, "Hello");
        Message hidden = noah.send(chat, "Hidden");
        noah.send(chat, "How are you?");
        maya.delete(chat, List.of(hidden.id()));

        AtomicReference<List<LlmMessage>> lines = new AtomicReference<>();
        Assistant stub = new Assistant() {
            public List<String> suggest(List<LlmMessage> recent) {
                lines.set(recent);
                return List.of("Good", "Fine", "Great");
            }

            public String improve(String draft, String tone) {
                return tone + " " + draft;
            }
        };

        var reader = new UserServiceImpl(session(), db, accounts, hub, new SignInGuard(), 0,
                new PasswordReset(db, accounts, new SmtpMailer(null), java.time.Clock.systemUTC()), stub);
        reader.signIn("mayachen", "chatapp123");
        assertEquals(List.of("Good", "Fine", "Great"), reader.suggest(chat));
        assertEquals(List.of(new LlmMessage(true, "Hello"), new LlmMessage(false, "How are you?")), lines.get());
        assertEquals("Formal Hi", reader.improve(chat, "Hi", "Formal"));
        assertThrows(ServiceException.class, () -> reader.improve(chat, "Hi", null));
        assertEquals(Code.FORBIDDEN,
                assertThrows(ServiceException.class, () -> reader.suggest(Long.MAX_VALUE)).code());
        long encrypted = reader.chats("").stream().filter(Chat::encrypted).findFirst().orElseThrow().id();
        assertEquals("The AI assistant can't read encrypted conversations.",
                assertThrows(ServiceException.class, () -> reader.improve(encrypted, "Hi", "Formal")).getMessage());
        reader.block(noah.me().id());
        assertEquals(ChatOps.CANT_MESSAGE,
                assertThrows(ServiceException.class, () -> reader.suggest(chat)).getMessage());
    }

    private UserServiceImpl signedIn(String username) throws Exception {
        Session session = session();
        UserServiceImpl service = new UserServiceImpl(session, db, accounts, hub, new SignInGuard(), 0);
        service.signIn(username, "chatapp123");
        return service;
    }

    private Session session() throws Exception {
        return new Session(new ObjectOutputStream(new ByteArrayOutputStream()), () -> {}, hub, "local");
    }

}
