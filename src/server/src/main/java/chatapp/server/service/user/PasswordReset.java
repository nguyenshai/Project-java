package chatapp.server.service.user;

import chatapp.common.ServiceException;
import chatapp.server.dao.AccountDao;
import chatapp.server.dao.Db;
import chatapp.server.dao.user.PasswordResetDao;
import chatapp.server.service.PasswordHasher;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/** Shared by the User service sessions so reopening the app does not reset the cooldown. */
final class PasswordReset {
    private static final String ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789";
    private static final int LENGTH = 12;
    private static final long COOLDOWN_SECONDS = 60;
    private static final Pattern EMAIL = Pattern.compile("[^@\\s]+@[^@\\s]+\\.[^@\\s]+");

    private final Db db;
    private final AccountDao accounts;
    private final Mailer mailer;
    private final Clock clock;
    private final PasswordResetDao dao = new PasswordResetDao();
    private final SecureRandom random = new SecureRandom();
    private final ConcurrentHashMap<Long, Instant> cooldowns = new ConcurrentHashMap<>();

    PasswordReset(Db db, AccountDao accounts, Mailer mailer, Clock clock) {
        this.db = db;
        this.accounts = accounts;
        this.mailer = mailer;
        this.clock = clock;
    }

    String reset(String input) {
        if (input == null || input.isBlank()) {
            throw new ServiceException("email", "Enter the email on your account.");
        }
        String email = input.strip();
        if (email.length() > AccountRules.MAX_EMAIL || !EMAIL.matcher(email).matches()
                || email.codePoints().anyMatch(Character::isISOControl)) {
            throw new ServiceException("email", "Enter a valid email address.");
        }
        return db.tx(c -> {
            var account = dao.findActiveForUpdate(c, email)
                    .orElseThrow(() -> new ServiceException("email", "No account uses this email."));
            Instant now = clock.instant();
            Instant allowedAt = cooldowns.get(account.id());
            if (allowedAt != null && now.isBefore(allowedAt)) {
                throw new ServiceException("email", "Wait one minute before requesting another email.");
            }
            if (cooldowns.size() >= 1_000) {
                cooldowns.entrySet().removeIf(entry -> !now.isBefore(entry.getValue()));
            }
            cooldowns.put(account.id(), now.plusSeconds(COOLDOWN_SECONDS));
            String temporary = randomPassword();
            String hash = PasswordHasher.hash(temporary);
            mailer.sendNewPassword(account.email(), account.fullName(), account.username(), temporary);
            accounts.setPasswordHash(c, account.id(), hash);
            return account.email();
        });
    }

    private String randomPassword() {
        var password = new StringBuilder(LENGTH);
        for (int i = 0; i < LENGTH; i++) {
            password.append(ALPHABET.charAt(random.nextInt(ALPHABET.length())));
        }
        return password.toString();
    }
}
