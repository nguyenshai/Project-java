package chatapp.server.service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;

/**
 * Counts wrong sign-ins per client IP address, shared by every connection, so opening a new connection does not
 * reset the count. After {@link #MAX_FAILURES} wrong tries within {@link #WINDOW}, that address may not try again
 * until {@link #WINDOW} has passed. A right password resets the address's count.
 */
public final class SignInGuard {

    public static final int MAX_FAILURES = 5;
    public static final Duration WINDOW = Duration.ofMinutes(15);
    private static final int PRUNE_AT = 10_000; // addresses kept before old entries are swept out

    private record Entry(int failures, Instant first, Instant blockedUntil) { }

    private final Clock clock;
    private final Map<String, Entry> byAddress = new HashMap<>();

    public SignInGuard() {
        this(Clock.systemUTC());
    }

    SignInGuard(Clock clock) {
        this.clock = clock;
    }

    /** True while the address must wait before trying again. */
    public synchronized boolean blocked(String address) {
        Entry e = byAddress.get(address);
        return e != null && e.blockedUntil() != null && clock.instant().isBefore(e.blockedUntil());
    }

    /** Records a wrong try and returns true when it makes the address wait. */
    public synchronized boolean failed(String address) {
        Instant now = clock.instant();
        if (byAddress.size() >= PRUNE_AT) {
            byAddress.values().removeIf(e -> expired(e, now));
        }
        Entry e = byAddress.get(address);
        if (e == null || expired(e, now)) {
            e = new Entry(0, now, null);
        }
        int failures = e.failures() + 1;
        Instant blockedUntil = failures >= MAX_FAILURES ? now.plus(WINDOW) : null;
        byAddress.put(address, new Entry(failures, e.first(), blockedUntil));
        return blockedUntil != null;
    }

    public synchronized void succeeded(String address) {
        byAddress.remove(address);
    }

    /** A block that is over, or a count whose window is over, starts again from zero. */
    private static boolean expired(Entry e, Instant now) {
        return e.blockedUntil() != null ? !now.isBefore(e.blockedUntil()) : !now.isBefore(e.first().plus(WINDOW));
    }
}
