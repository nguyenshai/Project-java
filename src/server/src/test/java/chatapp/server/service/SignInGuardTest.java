package chatapp.server.service;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Wrong sign-ins counted per IP address, with a clock the test moves. */
class SignInGuardTest {

    private Instant now = Instant.parse("2026-12-03T08:00:00Z");
    private final SignInGuard guard = new SignInGuard(new Clock() {
        @Override public ZoneOffset getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(java.time.ZoneId zone) { return this; }
        @Override public Instant instant() { return now; }
    });

    private void fail(String address, int times) {
        for (int i = 0; i < times; i++) {
            guard.failed(address);
        }
    }

    @Test
    void theFifthWrongTryBlocksOnlyThatAddress() {
        fail("1.1.1.1", SignInGuard.MAX_FAILURES - 1);
        assertFalse(guard.blocked("1.1.1.1"));
        assertTrue(guard.failed("1.1.1.1"));
        assertTrue(guard.blocked("1.1.1.1"));
        assertFalse(guard.blocked("2.2.2.2"));
    }

    @Test
    void theBlockEndsAfterTheWindowAndTheCountStartsAgain() {
        fail("1.1.1.1", SignInGuard.MAX_FAILURES);
        now = now.plus(SignInGuard.WINDOW).minusSeconds(1);
        assertTrue(guard.blocked("1.1.1.1"));
        now = now.plusSeconds(1);
        assertFalse(guard.blocked("1.1.1.1"));
        assertFalse(guard.failed("1.1.1.1")); // a fresh count, not the sixth try
    }

    @Test
    void wrongTriesSpreadOverMoreThanTheWindowDoNotAddUp() {
        fail("1.1.1.1", SignInGuard.MAX_FAILURES - 1);
        now = now.plus(SignInGuard.WINDOW);
        assertFalse(guard.failed("1.1.1.1"));
        assertFalse(guard.blocked("1.1.1.1"));
    }

    @Test
    void aRightPasswordResetsTheCount() {
        fail("1.1.1.1", SignInGuard.MAX_FAILURES - 1);
        guard.succeeded("1.1.1.1");
        fail("1.1.1.1", SignInGuard.MAX_FAILURES - 1);
        assertFalse(guard.blocked("1.1.1.1"));
    }
}
