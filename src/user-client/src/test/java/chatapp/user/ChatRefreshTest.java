package chatapp.user;

import chatapp.common.ServiceException;
import chatapp.common.ServiceException.Code;
import chatapp.common.net.ServerEvent;
import chatapp.common.service.UserService;
import chatapp.user.preview.PreviewServer;
import chatapp.user.ui.ServerEvents;
import chatapp.user.ui.UserFrame;
import chatapp.user.ui.shared.Dialogs;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import javax.swing.*;
import java.awt.*;
import java.awt.event.ContainerAdapter;
import java.awt.event.ContainerEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static chatapp.user.UiFind.*;
import static chatapp.user.preview.PreviewServer.SAMPLE_PASSWORD;
import static chatapp.user.preview.PreviewServer.SAMPLE_USERNAME;
import static org.junit.jupiter.api.Assertions.*;

/** A server event redraws the open chat: it must not get in the way of the person using it. */
class ChatRefreshTest {
    @AfterEach
    void restoreDialogs() {
        Dialogs.answerForTests(null);
    }

    @Test
    void theMessageBoxStaysInPlaceSoItKeepsTheKeyboard() throws Exception {
        PreviewServer server = signedIn();
        SwingUtilities.invokeAndWait(() -> {
            JPanel shell = UserFrame.createContent(server, () -> {});
            openChat(shell, "Noah Patel");
            Container composer = field(shell, "Type a message...").getParent().getParent();
            List<Component> removed = new ArrayList<>();
            composer.getParent().addContainerListener(new ContainerAdapter() {
                @Override public void componentRemoved(ContainerEvent e) {
                    removed.add(e.getChild());
                }
            });
            fire(shell, ServerEvent.Type.PRESENCE);
            assertEquals(List.of(), removed, "taking the box out of the window drops its keyboard focus");
        });
    }

    @Test
    void readingOlderMessagesIsNotInterruptedAndTheBottomStaysFollowed() throws Exception {
        PreviewServer server = signedIn();
        long noah = server.chats("Noah").getFirst().id();
        for (int i = 0; i < 40; i++) server.send(noah, "line " + i);
        SwingUtilities.invokeAndWait(() -> {
            JPanel shell = UserFrame.createContent(server, () -> {});
            openChat(shell, "Noah Patel");
            JScrollPane pane = messages(shell);
            int bottom = pane.getViewport().getViewPosition().y;
            assertTrue(bottom > 100, "a new chat opens at the bottom");

            pane.getViewport().setViewPosition(new Point(0, 40));
            fire(shell, ServerEvent.Type.PRESENCE);
            assertEquals(40, messages(shell).getViewport().getViewPosition().y, "stays where the person was reading");

            JScrollPane again = messages(shell);
            again.getViewport().setViewPosition(new Point(0, bottom));
            server.send(noah, "one more");
            fire(shell, ServerEvent.Type.MESSAGE);
            assertTrue(messages(shell).getViewport().getViewPosition().y > bottom, "at the bottom, follows new messages");
        });
    }

    @Test
    void signingOutStillLeavesWhenTheServerDoesNotAnswer() throws Exception {
        PreviewServer real = signedIn();
        UserService stuck = wrap(real, Map.of("signOut", a -> {
            throw new ServiceException(Code.CONNECTION, "The server did not respond");
        }));
        Dialogs.answerForTests(ask -> true);
        boolean[] left = {false};
        SwingUtilities.invokeAndWait(() -> {
            JPanel shell = UserFrame.createContent(stuck, () -> left[0] = true);
            button(shell, "Sign Out").doClick(0);
        });
        assertTrue(left[0]);
    }

    private static PreviewServer signedIn() {
        PreviewServer server = new PreviewServer();
        server.signIn(SAMPLE_USERNAME, SAMPLE_PASSWORD);
        return server;
    }

    private static void fire(JPanel shell, ServerEvent.Type type) {
        ((ServerEvents) shell).onServerEvent(new ServerEvent(type, 0));
    }

    /** The message pane, laid out at window size (there is no window in a test). */
    private static JScrollPane messages(JPanel shell) {
        shell.setSize(1280, 800);
        layOut(shell);
        return all(shell, JScrollPane.class).stream()
                .filter(p -> p.getClass().getSimpleName().equals("MessagePane")).findFirst().orElseThrow();
    }

    private static void layOut(Container root) {
        root.doLayout();
        for (Component child : root.getComponents()) if (child instanceof Container c) layOut(c);
    }
}
