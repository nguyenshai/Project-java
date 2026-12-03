package chatapp.user;

import chatapp.common.ServiceException;
import chatapp.common.ServiceException.Code;
import chatapp.common.dto.user.Views.Chat;
import chatapp.common.dto.user.Views.Group;
import chatapp.common.net.ServerEvent;
import chatapp.common.net.ServerEvent.Type;
import chatapp.common.service.UserService;
import chatapp.user.preview.PreviewServer;
import chatapp.user.ui.ServerEvents;
import chatapp.user.ui.UserFrame;
import chatapp.user.ui.auth.Login;
import chatapp.user.ui.shared.Dialogs;
import chatapp.user.ui.shared.RowTable;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import chatapp.user.ui.shared.Background;
import javax.swing.*;
import java.awt.GraphicsEnvironment;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import static chatapp.user.UiFind.*;
import static chatapp.user.preview.PreviewServer.SAMPLE_PASSWORD;
import static chatapp.user.preview.PreviewServer.SAMPLE_USERNAME;
import static org.junit.jupiter.api.Assertions.*;

/** Server events refresh the open page without losing the UI state, and the terminal ones end the session. */
class ServerEventsTest {
    private static final String LOCKED = "Your account has been locked by an administrator.";
    private static final String DELETED = "Your account has been deleted.";
    private static final String LOST = "The connection to the server was lost. Please sign in again.";

    @BeforeAll
    static void inline() {
        Background.setInline(true);
    }

    @AfterAll
    static void restore() {
        Background.setInline(false);
    }

    private static PreviewServer mayaServer() {
        PreviewServer server = new PreviewServer();
        server.signIn(SAMPLE_USERNAME, SAMPLE_PASSWORD);
        return server;
    }

    private static void fire(JPanel shell, Type type) {
        ((ServerEvents) shell).onServerEvent(new ServerEvent(type, 0));
    }

    // ------------------------------------------------------------------ refresh keeps the state

    @Test
    void messageEventUpdatesTheListAndKeepsTheOpenChat() throws Exception {
        PreviewServer server = mayaServer();
        long ethan = server.chats("Ethan").getFirst().id();
        SwingUtilities.invokeAndWait(() -> {
            JPanel shell = UserFrame.createContent(server, () -> {});
            openChat(shell, "Noah Patel");
            assertNotNull(button(shell, "Clear history"));
            assertFalse(hasText(shell, "Fresh news from the service"));
            server.send(ethan, "Fresh news from the service");   // changes chat B behind the page's back
            fire(shell, Type.MESSAGE);
            assertTrue(hasText(shell, "Fresh news from the service"), "the list shows B's new last message");
            assertNotNull(button(shell, "Clear history"), "chat A is still open");
            assertTrue(all(shell, JLabel.class).stream().anyMatch(l -> "Noah Patel".equals(l.getText())));
        });
    }

    @Test
    void openChatShowsNewMessagesAndKeepsTheDraft() throws Exception {
        PreviewServer server = mayaServer();
        long noah = server.chats("Noah").getFirst().id();
        SwingUtilities.invokeAndWait(() -> {
            JPanel shell = UserFrame.createContent(server, () -> {});
            openChat(shell, "Noah Patel");
            field(shell, "Type a message...").setText("half-written reply");
            server.signOut();                                   // Noah writes to Maya meanwhile
            server.signIn("noahp", SAMPLE_PASSWORD);
            server.send(noah, "Are you there?");
            server.signOut();
            server.signIn(SAMPLE_USERNAME, SAMPLE_PASSWORD);
            fire(shell, Type.MESSAGE);
            assertEquals("half-written reply", field(shell, "Type a message...").getText());
            assertTrue(hasText(shell, "Are you there?"), "the open chat shows the new message");
        });
    }

    @Test
    void searchInTheChatSurvivesARefresh() throws Exception {
        PreviewServer server = mayaServer();
        SwingUtilities.invokeAndWait(() -> {
            JPanel shell = UserFrame.createContent(server, () -> {});
            openChat(shell, "Noah Patel");
            button(shell, "Search in chat").doClick(0);
            field(shell, "Search in this chat").setText("report");
            assertTrue(hasText(shell, "1 of 2"));
            fire(shell, Type.PRESENCE);
            assertEquals("report", field(shell, "Search in this chat").getText());
            assertTrue(hasText(shell, "1 of 2"));
        });
    }

    @Test
    void refreshUsesTheLostChatHandlingWhenTheOpenChatIsGone() throws Exception {
        PreviewServer server = mayaServer();
        long maya = server.me().id();
        Group study = server.groups("Java Study").getFirst();
        SwingUtilities.invokeAndWait(() -> {
            JPanel shell = UserFrame.createContent(server, () -> {});
            openChat(shell, "Java Study Group");
            server.signOut();
            server.signIn("sofiareyes", SAMPLE_PASSWORD);
            server.removeMember(study.id(), maya);
            server.signOut();
            server.signIn(SAMPLE_USERNAME, SAMPLE_PASSWORD);
            fire(shell, Type.GROUP);
            assertTrue(hasText(shell, "You are no longer in this conversation."));
            assertTrue(hasText(shell, "Select a conversation"));
        });
    }

    @Test
    void friendsEventRedrawsTheTabAndKeepsItsFilter() throws Exception {
        PreviewServer server = mayaServer();
        long ava = server.friends("Ava").getFirst().id();
        SwingUtilities.invokeAndWait(() -> {
            JPanel shell = UserFrame.createContent(server, () -> {});
            button(shell, "Friend").doClick(0);
            field(shell, "Filter friends by name").setText("Brooks");
            assertTrue(hasText(shell, "Ava Brooks"));
            server.unfriend(ava);
            fire(shell, Type.FRIENDS);
            assertFalse(hasText(shell, "Ava Brooks"), "the row is gone");
            assertEquals("Brooks", field(shell, "Filter friends by name").getText());
        });
    }

    @Test
    void groupEventRedrawsTheListAndTheOpenDetail() throws Exception {
        PreviewServer server = mayaServer();
        Group project = server.groups("Project").getFirst();
        int row = server.groups("").indexOf(server.groups("").stream().filter(g -> g.id() == project.id()).findFirst().orElseThrow());
        SwingUtilities.invokeAndWait(() -> {
            JPanel shell = UserFrame.createContent(server, () -> {});
            button(shell, "Group").doClick(0);
            assertTrue(hasText(shell, project.name()));
            server.rename(project.id(), "Renamed By Service");
            fire(shell, Type.GROUP);
            assertTrue(hasText(shell, "Renamed By Service"));
            assertFalse(hasText(shell, project.name()));

            all(shell, RowTable.class).getFirst().open(row);     // open that group's detail
            assertNotNull(button(shell, "Rename"));
            server.rename(project.id(), "Renamed Twice");
            fire(shell, Type.GROUP);
            assertNotNull(button(shell, "Rename"), "the detail stays open");
            assertTrue(hasText(shell, "Renamed Twice"));
        });
    }

    @Test
    void openGroupDetailFallsBackToTheListWhenTheGroupIsGone() throws Exception {
        PreviewServer server = mayaServer();
        long maya = server.me().id();
        Group study = server.groups("Java Study").getFirst();
        int row = server.groups("").stream().map(Group::id).toList().indexOf(study.id());
        SwingUtilities.invokeAndWait(() -> {
            JPanel shell = UserFrame.createContent(server, () -> {});
            button(shell, "Group").doClick(0);
            all(shell, RowTable.class).getFirst().open(row);
            assertNotNull(button(shell, "Rename"));
            server.signOut();
            server.signIn("sofiareyes", SAMPLE_PASSWORD);
            server.removeMember(study.id(), maya);
            server.signOut();
            server.signIn(SAMPLE_USERNAME, SAMPLE_PASSWORD);
            fire(shell, Type.GROUP);
            assertTrue(buttons(shell, "Rename").isEmpty());
            assertFalse(all(shell, RowTable.class).isEmpty(), "back on the list");
            assertTrue(all(shell, JTextArea.class).stream().anyMatch(a -> !a.getText().isBlank()
                && a.getText().toLowerCase().contains("group")), "with the page's error notice");
        });
    }

    @Test
    void accountPageIgnoresRefreshEvents() throws Exception {
        PreviewServer server = mayaServer();
        SwingUtilities.invokeAndWait(() -> {
            JPanel shell = UserFrame.createContent(server, () -> {});
            button(shell, "Account").doClick(0);
            button(shell, "Edit profile").doClick(0);
            field(shell, "Your full name").setText("Typing...");
            fire(shell, Type.PRESENCE);
            assertEquals("Typing...", field(shell, "Your full name").getText());
        });
    }

    // ------------------------------------------------------------------ ending the session

    @Test
    void eachTerminalEventEndsTheSessionOnceWithItsMessage() throws Exception {
        Map<Type, String> expected = Map.of(Type.ACCOUNT_LOCKED, LOCKED, Type.ACCOUNT_DELETED, DELETED, Type.DISCONNECTED, LOST);
        for (var entry : expected.entrySet()) {
            PreviewServer server = mayaServer();
            List<String> ended = new ArrayList<>();
            SwingUtilities.invokeAndWait(() -> {
                JPanel shell = UserFrame.createContent(server, () -> fail("not a normal sign out"), ended::add);
                fire(shell, entry.getKey());
                fire(shell, entry.getKey());
                fire(shell, Type.DISCONNECTED);
                fire(shell, Type.MESSAGE);
            });
            assertEquals(List.of(entry.getValue()), ended, entry.getKey().name());
            assertFalse(server.signedIn(), "signed out");
        }
    }

    @Test
    void aDeadConnectionDuringSignOutDoesNotStopTheSessionFromEnding() throws Exception {
        PreviewServer real = mayaServer();
        UserService dead = wrap(real, Map.of("signOut", a -> { throw new ServiceException(Code.CONNECTION, "down"); }));
        List<String> ended = new ArrayList<>();
        SwingUtilities.invokeAndWait(() -> {
            JPanel shell = UserFrame.createContent(dead, () -> {}, ended::add);
            fire(shell, Type.DISCONNECTED);
        });
        assertEquals(List.of(LOST), ended);
    }

    @Test
    void refreshFailingWithConnectionOrSignInErrorsEndsTheSessionOtherErrorsAreIgnored() throws Exception {
        for (Code code : List.of(Code.CONNECTION, Code.NOT_SIGNED_IN, Code.SERVER)) {
            PreviewServer real = mayaServer();
            boolean[] broken = {false};
            UserService flaky = wrap(real, Map.of("chats", a -> {
                if (broken[0]) throw new ServiceException(code, "boom");
                return real.chats((String) a[0]);
            }));
            List<String> ended = new ArrayList<>();
            SwingUtilities.invokeAndWait(() -> {
                JPanel shell = UserFrame.createContent(flaky, () -> {}, ended::add);
                broken[0] = true;
                fire(shell, Type.MESSAGE);
            });
            assertEquals(code == Code.SERVER ? List.of() : List.of(LOST), ended, code.name());
        }
    }

    @Test
    void endingTheSessionDisposesOpenDialogs() throws Exception {
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless(), "windows need a screen");
        PreviewServer server = mayaServer();
        JFrame[] frame = new JFrame[1];
        try {
            SwingUtilities.invokeAndWait(() -> {
                frame[0] = new JFrame();
                JDialog dialog = new JDialog(frame[0], "Open question", false);
                JPanel shell = UserFrame.createContent(server, () -> {}, m -> {});
                frame[0].setContentPane(shell);
                frame[0].pack();
                dialog.setVisible(true);
                assertEquals(1, frame[0].getOwnedWindows().length);
                fire(shell, Type.ACCOUNT_LOCKED);
                assertFalse(dialog.isDisplayable(), "disposed");
            });
        } finally {
            SwingUtilities.invokeAndWait(() -> frame[0].dispose());
        }
    }

    @Test
    void theLoginPageShowsTheNoticeUntilItIsReset() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            JPanel auth = UserFrame.createAuth(new PreviewServer(), () -> {});
            Login login = all(auth, Login.class).getFirst();
            assertFalse(hasText(auth, LOCKED));
            login.showNotice(LOCKED);
            assertTrue(hasText(auth, LOCKED));
            login.reset();
            assertFalse(hasText(auth, LOCKED));
        });
    }

    // ------------------------------------------------------------------ threads

    @Test
    void anyThreadMayFireAnEventAndTheRefreshHappensOnTheSwingThread() throws Exception {
        PreviewServer server = mayaServer();
        long ethan = server.chats("Ethan").getFirst().id();
        AtomicReference<JPanel> shell = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> shell.set(UserFrame.createContent(server, () -> {})));
        server.send(ethan, "Sent from a worker");
        AtomicReference<Throwable> thrown = new AtomicReference<>();
        Thread worker = new Thread(() -> {
            try {
                ((ServerEvents) shell.get()).onServerEvent(new ServerEvent(Type.MESSAGE, ethan));
            } catch (Throwable t) {
                thrown.set(t);
            }
        });
        worker.start();
        worker.join(2000);
        assertNull(thrown.get());
        SwingUtilities.invokeAndWait(() -> {});            // the queued refresh runs before this marker
        SwingUtilities.invokeAndWait(() -> assertTrue(hasText(shell.get(), "Sent from a worker")));
    }

    @Test
    void theFrameIgnoresEventsWhileNobodyIsSignedIn() throws Exception {
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless(), "windows need a screen");
        AtomicReference<Throwable> thrown = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> {
            try {
                UserFrame frame = new UserFrame();
                frame.onServerEvent(new ServerEvent(Type.ACCOUNT_LOCKED, 0));
                frame.onServerEvent(new ServerEvent(Type.MESSAGE, 1));
                frame.dispose();
            } catch (Throwable t) {
                thrown.set(t);
            }
        });
        SwingUtilities.invokeAndWait(() -> {});
        assertNull(thrown.get());
    }
}
