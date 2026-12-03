package chatapp.user;

import chatapp.common.ServiceException;
import chatapp.common.ServiceException.Code;
import chatapp.common.service.UserService;
import chatapp.user.preview.PreviewServer;
import chatapp.user.ui.UserFrame;
import chatapp.user.ui.shared.Background;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import javax.swing.*;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import static chatapp.user.UiFind.*;
import static chatapp.user.preview.PreviewServer.SAMPLE_PASSWORD;
import static chatapp.user.preview.PreviewServer.SAMPLE_USERNAME;
import static org.junit.jupiter.api.Assertions.*;

/** {@link Background} with real threads, and the three calls that use it: reset password, Suggest, Improve. */
class BackgroundTest {
    @BeforeAll
    static void realThreads() {
        Background.setInline(false);
    }

    @AfterAll
    static void restore() {
        Background.setInline(false);
    }

    // ------------------------------------------------------------------ the helper itself

    @Test
    void successRunsTheWorkOffTheSwingThreadAndTheCallbackOnIt() throws Exception {
        CountDownLatch done = new CountDownLatch(1);
        AtomicReference<Boolean> workOnEdt = new AtomicReference<>(), doneOnEdt = new AtomicReference<>();
        AtomicReference<String> result = new AtomicReference<>();
        Background.run(() -> {
            workOnEdt.set(SwingUtilities.isEventDispatchThread());
            return "ok";
        }, value -> {
            doneOnEdt.set(SwingUtilities.isEventDispatchThread());
            result.set(value);
            done.countDown();
        }, e -> fail("no failure expected"));
        assertTrue(done.await(2, TimeUnit.SECONDS));
        assertEquals("ok", result.get());
        assertFalse(workOnEdt.get());
        assertTrue(doneOnEdt.get());
    }

    @Test
    void aServiceExceptionGoesToOnFailOnTheSwingThread() throws Exception {
        CountDownLatch done = new CountDownLatch(1);
        AtomicReference<ServiceException> failure = new AtomicReference<>();
        AtomicReference<Boolean> onEdt = new AtomicReference<>();
        ServiceException original = new ServiceException(Code.FORBIDDEN, "Not yours.");
        Background.<String>run(() -> { throw original; }, v -> fail("no result expected"), e -> {
            onEdt.set(SwingUtilities.isEventDispatchThread());
            failure.set(e);
            done.countDown();
        });
        assertTrue(done.await(2, TimeUnit.SECONDS));
        assertSame(original, failure.get());
        assertTrue(onEdt.get());
    }

    @Test
    void anyOtherExceptionBecomesAGenericServerFailure() throws Exception {
        CountDownLatch done = new CountDownLatch(1);
        AtomicReference<ServiceException> failure = new AtomicReference<>();
        Background.<String>run(() -> { throw new IllegalStateException("secret detail"); }, v -> fail("no result expected"), e -> {
            failure.set(e);
            done.countDown();
        });
        assertTrue(done.await(2, TimeUnit.SECONDS));
        assertEquals(Code.SERVER, failure.get().code());
        assertEquals("Something went wrong. Please try again.", failure.get().getMessage());
    }

    @Test
    void inlineModeRunsEverythingOnTheCallingThread() {
        Background.setInline(true);
        try {
            Thread caller = Thread.currentThread();
            Thread[] seen = new Thread[2];
            String[] result = new String[1];
            Background.run(() -> { seen[0] = Thread.currentThread(); return "now"; },
                v -> { seen[1] = Thread.currentThread(); result[0] = v; }, e -> fail("no failure expected"));
            assertEquals("now", result[0]);
            assertSame(caller, seen[0]);
            assertSame(caller, seen[1]);
            ServiceException[] failure = new ServiceException[1];
            Background.<String>run(() -> { throw new IllegalStateException(); }, v -> fail("no result expected"), e -> failure[0] = e);
            assertEquals(Code.SERVER, failure[0].code());
        } finally {
            Background.setInline(false);
        }
    }

    // ------------------------------------------------------------------ Reset password

    @Test
    void resetPasswordShowsSendingWhileTheServerWorksThenTheConfirmation() throws Exception {
        PreviewServer real = new PreviewServer();
        CountDownLatch release = new CountDownLatch(1);
        UserService slow = wrap(real, Map.of("resetPassword", a -> {
            await(release);
            return real.resetPassword((String) a[0]);
        }));
        JPanel[] auth = new JPanel[1];
        SwingUtilities.invokeAndWait(() -> {
            auth[0] = UserFrame.createAuth(slow, () -> {});
            button(auth[0], "Forgot password?").doClick(0);
            field(auth[0], "name@example.com").setText("maya.chen@example.com");
            button(auth[0], "Send new password").doClick(0);
            JButton sending = button(auth[0], "Sending...");
            assertFalse(sending.isEnabled());
            sending.doClick(0);                                // a second click does nothing while waiting
        });
        release.countDown();
        assertTrue(eventually(() -> hasText(auth[0], "A new password was sent to maya.chen@example.com.")));
    }

    @Test
    void resetPasswordFailureRestoresTheButtonAndShowsTheFieldError() throws Exception {
        PreviewServer real = new PreviewServer();
        CountDownLatch release = new CountDownLatch(1);
        UserService failing = wrap(real, Map.of("resetPassword", a -> {
            await(release);
            throw new ServiceException("email", "No account uses this email.");
        }));
        JPanel[] auth = new JPanel[1];
        SwingUtilities.invokeAndWait(() -> {
            auth[0] = UserFrame.createAuth(failing, () -> {});
            button(auth[0], "Forgot password?").doClick(0);
            field(auth[0], "name@example.com").setText("nobody@example.com");
            button(auth[0], "Send new password").doClick(0);
            assertFalse(buttons(auth[0], "Sending...").isEmpty());
        });
        release.countDown();
        assertTrue(eventually(() -> hasText(auth[0], "No account uses this email.")));
        SwingUtilities.invokeAndWait(() -> {
            assertTrue(button(auth[0], "Send new password").isEnabled());
            assertTrue(buttons(auth[0], "Sending...").isEmpty());
        });
    }

    // ------------------------------------------------------------------ Suggest and Improve

    @Test
    void suggestShowsThinkingThenTheIdeas() throws Exception {
        PreviewServer real = signedInMaya();
        CountDownLatch release = new CountDownLatch(1);
        UserService slow = wrap(real, Map.of("suggest", a -> {
            await(release);
            return real.suggest((Long) a[0]);
        }));
        JPanel[] shell = new JPanel[1];
        SwingUtilities.invokeAndWait(() -> {
            shell[0] = UserFrame.createContent(slow, () -> {});
            openChat(shell[0], "Noah Patel");
            button(shell[0], "Suggest").doClick(0);
            assertTrue(hasText(shell[0], "Thinking..."));
        });
        release.countDown();
        assertTrue(eventually(() -> hasText(shell[0], "Suggested replies")));
        SwingUtilities.invokeAndWait(() -> assertFalse(hasText(shell[0], "Thinking...")));
    }

    @Test
    void aLateResultIsIgnoredWhenThePanelWasClosedOrTheChatChanged() throws Exception {
        PreviewServer real = signedInMaya();
        CountDownLatch release = new CountDownLatch(1), finished = new CountDownLatch(2);
        UserService slow = wrap(real, Map.of("suggest", a -> {
            await(release);
            try {
                return real.suggest((Long) a[0]);
            } finally {
                finished.countDown();
            }
        }));
        JPanel[] shell = new JPanel[1];
        SwingUtilities.invokeAndWait(() -> {
            shell[0] = UserFrame.createContent(slow, () -> {});
            openChat(shell[0], "Noah Patel");
            button(shell[0], "Suggest").doClick(0);
            buttonNamed(shell[0], "Close suggestions").doClick(0);       // the person closes the panel
            assertFalse(hasText(shell[0], "Thinking..."));
            openChat(shell[0], "Ava Brooks");
            button(shell[0], "Suggest").doClick(0);                      // a second request in another chat ...
            openChat(shell[0], "Noah Patel");                            // ... then back to the first chat
        });
        release.countDown();
        assertTrue(finished.await(2, TimeUnit.SECONDS));
        Thread.sleep(300);                                               // let the callbacks reach the Swing thread
        SwingUtilities.invokeAndWait(() -> {
            assertFalse(hasText(shell[0], "Suggested replies"));
            assertFalse(hasText(shell[0], "Thinking..."));
        });
    }

    @Test
    void aFailedImproveShowsTheErrorBannerAndClosesThePanel() throws Exception {
        PreviewServer real = signedInMaya();
        CountDownLatch release = new CountDownLatch(1);
        UserService failing = wrap(real, Map.of("improve", a -> {
            await(release);
            throw new ServiceException(Code.SERVER, "The AI assistant is not available right now.");
        }));
        JPanel[] shell = new JPanel[1];
        SwingUtilities.invokeAndWait(() -> {
            shell[0] = UserFrame.createContent(failing, () -> {});
            openChat(shell[0], "Noah Patel");
            field(shell[0], "Type a message...").setText("can u send me the report tmr pls");
            button(shell[0], "Improve").doClick(0);
            assertTrue(hasText(shell[0], "Thinking..."));
        });
        release.countDown();
        assertTrue(eventually(() -> hasText(shell[0], "The AI assistant is not available right now.")));
        SwingUtilities.invokeAndWait(() -> {
            assertFalse(hasText(shell[0], "Thinking..."));
            assertEquals("can u send me the report tmr pls", field(shell[0], "Type a message...").getText());
        });
    }

    private static PreviewServer signedInMaya() {
        PreviewServer server = new PreviewServer();
        server.signIn(SAMPLE_USERNAME, SAMPLE_PASSWORD);
        return server;
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(5, TimeUnit.SECONDS)) throw new IllegalStateException("test did not release the call");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
