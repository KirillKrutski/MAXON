import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

// Коды действуют до перезапуска сервера.
final class ResetCodes {
    record Account(int id, long version) {}
    private record Challenge(Account account, byte[] digest, long expires, int attempts) {}
    private final Map<String,Challenge> codes = new HashMap<>();
    private final Map<String,Long> cooldown = new HashMap<>();
    private final SecureRandom rng = new SecureRandom();
    private final Mac mac;

    ResetCodes() {
        try {
            mac = Mac.getInstance("HmacSHA256");
            byte[] key = new byte[32];
            rng.nextBytes(key);
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
        } catch (java.security.GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    // Одинаковая задержка скрывает наличие аккаунта.
    synchronized boolean reserve(String username, long now) {
        cooldown.values().removeIf(until -> until <= now);
        codes.values().removeIf(c -> c.expires <= now);
        if (cooldown.size() >= 500 || codes.size() >= 2000) return false;
        return cooldown.putIfAbsent(username, now + 60_000) == null;
    }

    private byte[] digest(String code) {
        return mac.doFinal(code.getBytes(StandardCharsets.US_ASCII));
    }

    synchronized String issue(String username, Account user, long now) {
        String code = String.format(Locale.ROOT, "%08d", rng.nextInt(100_000_000));
        codes.put(username, new Challenge(user, digest(code), now + Duration.ofMinutes(15).toMillis(), 5));
        return code;
    }

    synchronized void discard(String username, String code) {
        Challenge current = codes.get(username);
        if (current != null && MessageDigest.isEqual(current.digest, digest(code))) codes.remove(username);
    }

    synchronized Account consume(String username, String code, long now) {
        Challenge challenge = codes.remove(username);
        if (challenge == null || challenge.expires <= now) return null;
        if (MessageDigest.isEqual(challenge.digest, digest(code))) return challenge.account;
        if (challenge.attempts > 1) {
            codes.put(username, new Challenge(challenge.account, challenge.digest, challenge.expires, challenge.attempts-1));
        }
        return null;
    }
}
