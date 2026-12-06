package chatapp.user;

import chatapp.common.ServiceException;
import chatapp.common.ServiceException.Code;
import chatapp.common.service.UserService;
import chatapp.user.preview.PreviewServer;
import chatapp.user.ui.UserFrame;
import chatapp.user.ui.shared.Background;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import javax.swing.*;
import java.awt.GraphicsEnvironment;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import static chatapp.user.UiFind.*;
import static chatapp.user.preview.PreviewServer.SAMPLE_PASSWORD;
import static chatapp.user.preview.PreviewServer.SAMPLE_USERNAME;
import static org.junit.jupiter.api.Assertions.*;

/** Sign in runs off the Swing thread: the button says "Signing in..." and the window stays usable. */
class LoginTest {
    private static final String FRIENDLY = "Cannot reach the server. Check that it is running and try again.";

    @BeforeAll
    static void realThreads() {
        Background.setInline(false);
    }

    @AfterAll
    static void restore() {
        Background.setInline(false);
    }

    private static void fill(JPanel auth, String username, String password) {
        field(auth, "Enter your username").setText(username);
        all(auth, JPasswordField.class).stream()
            .filter(f -> "Enter your password".equals(f.getAccessibleContext().getAccessibleName()))
            .findFirst().orElseThrow().setText(password);
    }

    @Test
    void aConnectionFailureShowsTheFriendlyBannerAndTheButtonComesBack() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger calls = new AtomicInteger();
        UserService down = wrap(new PreviewServer(), Map.of("signIn", a -> {
            calls.incrementAndGet();
            try {
                release.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            throw new ServiceException(Code.CONNECTION, "Cannot connect to server localhost:5555");
        }));
        int[] signedIn = {0};
        JPanel[] auth = new JPanel[1];
        SwingUtilities.invokeAndWait(() -> {
            auth[0] = UserFrame.createAuth(down, () -> signedIn[0]++);
            fill(auth[0], SAMPLE_USERNAME, SAMPLE_PASSWORD);
            button(auth[0], "Sign in").doClick(0);
            JButton busy = button(auth[0], "Signing in...");
            assertFalse(busy.isEnabled());
            busy.doClick(0);                                    // a second click is ignored
            assertTrue(buttons(auth[0], "Sign in").isEmpty());
        });
        release.countDown();
        assertTrue(eventually(() -> hasText(auth[0], FRIENDLY)));
        SwingUtilities.invokeAndWait(() -> {
            assertTrue(button(auth[0], "Sign in").isEnabled());
            assertTrue(buttons(auth[0], "Signing in...").isEmpty());
            assertFalse(hasText(auth[0], "localhost:5555"), "no technical message");
        });
        assertEquals(1, calls.get());
        assertEquals(0, signedIn[0]);
    }

    @Test
    void aSuccessfulSignInStillCallsOnSignIn() throws Exception {
        int[] signedIn = {0};
        JPanel[] auth = new JPanel[1];
        SwingUtilities.invokeAndWait(() -> {
            auth[0] = UserFrame.createAuth(new PreviewServer(), () -> signedIn[0]++);
            fill(auth[0], SAMPLE_USERNAME, SAMPLE_PASSWORD);
            button(auth[0], "Sign in").doClick(0);
        });
        assertTrue(eventually(() -> signedIn[0] == 1));
        SwingUtilities.invokeAndWait(() -> assertTrue(button(auth[0], "Sign in").isEnabled()));
    }

    @Test
    void aWrongPasswordIsShownAsBefore() throws Exception {
        JPanel[] auth = new JPanel[1];
        SwingUtilities.invokeAndWait(() -> {
            auth[0] = UserFrame.createAuth(new PreviewServer(), () -> fail("must not sign in"));
            fill(auth[0], SAMPLE_USERNAME, "wrong-password");
            button(auth[0], "Sign in").doClick(0);
        });
        assertTrue(eventually(() -> hasText(auth[0], "Incorrect username or password.")));
        SwingUtilities.invokeAndWait(() -> assertTrue(button(auth[0], "Sign in").isEnabled()));
    }

    @Test
    void theFrameCanBeBuiltWithAnyService() throws Exception {
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless(), "windows need a screen");
        UserService fake = wrap(new PreviewServer(), Map.of());
        SwingUtilities.invokeAndWait(() -> {
            UserFrame frame = new UserFrame(fake);
            assertNotNull(frame.getContentPane());
            frame.dispose();
        });
    }
}
