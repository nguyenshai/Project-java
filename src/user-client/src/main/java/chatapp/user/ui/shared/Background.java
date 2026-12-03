package chatapp.user.ui.shared;

import chatapp.common.ServiceException;
import chatapp.common.ServiceException.Code;
import javax.swing.*;
import java.util.concurrent.ExecutionException;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Runs one slow server call off the Swing thread so the window stays responsive, then hands the
 * result back on the Swing thread. Used only for calls that can take seconds: reset password and
 * the AI Suggest / Improve. Every other call stays synchronous.
 */
public final class Background {
    static final String GENERIC_FAILURE = "Something went wrong. Please try again.";

    private static volatile boolean inline;

    private Background() {}

    /**
     * Runs the work and the callbacks immediately on the calling thread, so a test can click a
     * button and assert in the same step. Tests only.
     */
    public static void setInline(boolean value) {
        inline = value;
    }

    /**
     * Runs {@code work} off the Swing thread; then {@code onDone} with its result, or {@code onFail}
     * with the failure, on the Swing thread. A {@link ServiceException} goes to {@code onFail} as it
     * is; any other exception goes as a {@link Code#SERVER} failure with a generic message.
     */
    public static <T> void run(Supplier<T> work, Consumer<T> onDone, Consumer<ServiceException> onFail) {
        if (inline) {
            T result;
            try {
                result = work.get();
            } catch (ServiceException e) {
                onFail.accept(e);
                return;
            } catch (RuntimeException e) {
                onFail.accept(generic());
                return;
            }
            onDone.accept(result);
            return;
        }
        new SwingWorker<T, Void>() {
            @Override protected T doInBackground() {
                return work.get();
            }

            @Override protected void done() {
                T result;
                try {
                    result = get();
                } catch (ExecutionException e) {
                    onFail.accept(e.getCause() instanceof ServiceException se ? se : generic());
                    return;
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    onFail.accept(generic());
                    return;
                }
                onDone.accept(result);
            }
        }.execute();
    }

    private static ServiceException generic() {
        return new ServiceException(Code.SERVER, GENERIC_FAILURE);
    }
}
