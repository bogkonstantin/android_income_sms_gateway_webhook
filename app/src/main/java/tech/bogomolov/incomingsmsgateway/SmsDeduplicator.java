package tech.bogomolov.incomingsmsgateway;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Short-lived in-memory deduplicator shared between {@link SmsBroadcastReceiver}
 * and {@link SmsInboxObserver}. Prevents the inbox ContentObserver fallback from
 * re-forwarding an SMS that {@code SMS_RECEIVED} already dispatched, and
 * prevents repeated ContentObserver notifications for the same inbox row from
 * firing twice.
 */
final class SmsDeduplicator {

    static final long DEFAULT_WINDOW_MS = 60_000L;
    static final int DEFAULT_MAX_ENTRIES = 64;

    private static final SmsDeduplicator INSTANCE =
            new SmsDeduplicator(DEFAULT_WINDOW_MS, DEFAULT_MAX_ENTRIES);

    private final long windowMs;
    private final int maxEntries;
    private final LinkedHashMap<String, Long> seen = new LinkedHashMap<>();

    SmsDeduplicator(long windowMs, int maxEntries) {
        this.windowMs = windowMs;
        this.maxEntries = maxEntries;
    }

    static SmsDeduplicator getDefault() {
        return INSTANCE;
    }

    /**
     * Marks {@code (sender, body)} as handled at {@code nowMs}. Used by the
     * authoritative {@code SMS_RECEIVED} broadcast path so subsequent inbox
     * observer runs skip it without blocking back-to-back broadcasts.
     */
    synchronized void record(String sender, String body, long nowMs) {
        pruneExpired(nowMs);
        String key = makeKey(sender, body);
        seen.remove(key);
        seen.put(key, nowMs);
        trimToMax();
    }

    /**
     * Atomically checks whether {@code (sender, body)} was already handled
     * within the deduplication window; if not, records it and returns
     * {@code true}.
     */
    synchronized boolean tryClaim(String sender, String body, long nowMs) {
        pruneExpired(nowMs);
        String key = makeKey(sender, body);
        if (seen.containsKey(key)) {
            return false;
        }
        seen.put(key, nowMs);
        trimToMax();
        return true;
    }

    private void pruneExpired(long nowMs) {
        Iterator<Map.Entry<String, Long>> it = seen.entrySet().iterator();
        while (it.hasNext()) {
            long recordedAt = it.next().getValue();
            if (nowMs - recordedAt > windowMs) {
                it.remove();
            } else {
                // LinkedHashMap maintains insertion/re-insertion order, so
                // entries are monotonically ordered by timestamp.
                break;
            }
        }
    }

    private void trimToMax() {
        Iterator<Map.Entry<String, Long>> it = seen.entrySet().iterator();
        while (seen.size() > maxEntries && it.hasNext()) {
            it.next();
            it.remove();
        }
    }

    private static String makeKey(String sender, String body) {
        return (sender == null ? "" : sender) + '\0' + (body == null ? "" : body);
    }
}
