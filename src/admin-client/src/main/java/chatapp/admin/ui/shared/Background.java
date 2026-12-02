package chatapp.admin.ui.shared;

import chatapp.common.ServiceException;
import chatapp.common.ServiceException.Code;

import javax.swing.SwingWorker;
import java.util.concurrent.ExecutionException;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Runs a server call so the Swing thread never waits for it. {@code onSuccess} and {@code onError} always run
 * on the Swing thread (in {@link #swing()}), so they may touch the screen.
 */
public interface Background {

    <T> void run(Supplier<T> work, Consumer<T> onSuccess, Consumer<ServiceException> onError);

    /** Runs the work at once on the calling thread. For tests and the in-memory preview only. */
    Background INLINE = new Background() {
        @Override
        public <T> void run(Supplier<T> work, Consumer<T> onSuccess, Consumer<ServiceException> onError) {
            T result;
            try {
                result = work.get();
            } catch (ServiceException e) {
                onError.accept(e);
                return;
            }
            onSuccess.accept(result);
        }
    };

    /** Runs the work on a background thread and hands the outcome back to the Swing thread. */
    static Background swing() {
        return new Background() {
            @Override
            public <T> void run(Supplier<T> work, Consumer<T> onSuccess, Consumer<ServiceException> onError) {
                new SwingWorker<T, Void>() {
                    @Override protected T doInBackground() {
                        return work.get();
                    }

                    @Override protected void done() {
                        T result;
                        try {
                            result = get();
                        } catch (ExecutionException e) {
                            onError.accept(e.getCause() instanceof ServiceException se ? se
                                : new ServiceException(Code.SERVER, "Something went wrong. Try again."));
                            return;
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                            return;
                        }
                        onSuccess.accept(result);
                    }
                }.execute();
            }
        };
    }
}
