package chatapp.admin.ui.shared;

import chatapp.common.ServiceException;
import chatapp.common.ServiceException.Code;
import org.junit.jupiter.api.Test;

import javax.swing.SwingUtilities;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BackgroundTest {

    @Test
    void swingRunsTheWorkOffTheSwingThreadAndAnswersOnIt() throws Exception {
        AtomicReference<Boolean> workOnEdt = new AtomicReference<>();
        AtomicReference<Boolean> answerOnEdt = new AtomicReference<>();
        AtomicReference<String> got = new AtomicReference<>();
        CountDownLatch done = new CountDownLatch(1);
        Background.swing().run(() -> {
            workOnEdt.set(SwingUtilities.isEventDispatchThread());
            return "result";
        }, value -> {
            answerOnEdt.set(SwingUtilities.isEventDispatchThread());
            got.set(value);
            done.countDown();
        }, error -> done.countDown());
        assertTrue(done.await(3, TimeUnit.SECONDS));
        assertEquals(false, workOnEdt.get());
        assertEquals(true, answerOnEdt.get());
        assertEquals("result", got.get());
    }

    @Test
    void aServiceExceptionIsPassedOnAndAnythingElseBecomesAGenericOne() throws Exception {
        AtomicReference<ServiceException> first = new AtomicReference<>();
        AtomicReference<ServiceException> second = new AtomicReference<>();
        CountDownLatch done = new CountDownLatch(2);
        Background.swing().run(() -> {
            throw new ServiceException("Rule broken.");
        }, v -> { }, e -> {
            first.set(e);
            done.countDown();
        });
        Background.swing().run(() -> {
            throw new IllegalStateException("internal detail");
        }, v -> { }, e -> {
            second.set(e);
            done.countDown();
        });
        assertTrue(done.await(3, TimeUnit.SECONDS));
        assertEquals("Rule broken.", first.get().getMessage());
        assertEquals(Code.SERVER, second.get().code());
        assertNotEquals("internal detail", second.get().getMessage());
    }

    @Test
    void inlineRunsAtOnceAndSeparatesSuccessFromFailure() {
        StringBuilder log = new StringBuilder();
        Background.INLINE.run(() -> "x", v -> log.append("ok:").append(v), e -> log.append("err"));
        Background.INLINE.run(() -> {
            throw new ServiceException("no");
        }, v -> log.append("ok"), e -> log.append("|err:").append(e.getMessage()));
        assertEquals("ok:x|err:no", log.toString());
    }
}
