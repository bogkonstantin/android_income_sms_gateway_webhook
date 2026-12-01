package tech.bogomolov.incomingsmsgateway;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.database.ContentObserver;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;
import android.telephony.SubscriptionInfo;
import android.telephony.SubscriptionManager;
import android.util.Log;

import androidx.core.content.ContextCompat;

/**
 * Fallback SMS watcher on {@code content://sms} for messages (such as Android
 * 17 restricted OTP SMS) whose {@code SMS_RECEIVED} broadcast is withheld from
 * non-allowlisted receivers.
 * <p>
 * Runs inside {@link SmsReceiverService} on its own {@link HandlerThread} with
 * a short debounce so the primary {@link SmsBroadcastReceiver} path always runs
 * first and records normal SMS in {@link SmsDeduplicator} before the inbox is
 * queried.
 */
final class SmsInboxObserver {

    private static final String TAG = "SmsInboxObserver";
    private static final Uri CONTENT_SMS_URI = Uri.parse("content://sms");
    private static final Uri CONTENT_INBOX_URI = Uri.parse("content://sms/inbox");
    private static final long DEBOUNCE_MS = 1000L;
    private static final long MAX_MESSAGE_AGE_MS = 5 * 60 * 1000L;
    private static final long REGISTERED_CLOCK_SKEW_MS = 5_000L;
    private static final int MESSAGE_TYPE_INBOX = 1;

    private final Context appContext;
    private final SmsDeduplicator deduplicator;

    private HandlerThread thread;
    private Handler handler;
    private ContentObserver observer;
    private Runnable pollRunnable;
    private boolean registered = false;
    private long lastSeenId = 0L;
    private long registeredAtMs = 0L;

    SmsInboxObserver(Context context) {
        this(context, SmsDeduplicator.getDefault());
    }

    SmsInboxObserver(Context context, SmsDeduplicator deduplicator) {
        this.appContext = context.getApplicationContext();
        this.deduplicator = deduplicator;
    }

    /**
     * Registers the {@code content://sms} observer if {@code READ_SMS} is
     * granted and it is not already registered. Safe to call repeatedly (e.g.
     * after the user grants runtime permissions while the service is running).
     */
    synchronized boolean ensureRegistered() {
        if (registered) {
            return true;
        }
        if (ContextCompat.checkSelfPermission(appContext, Manifest.permission.READ_SMS)
                != PackageManager.PERMISSION_GRANTED) {
            return false;
        }

        if (thread == null) {
            thread = new HandlerThread("SmsInboxObserverThread");
            thread.start();
            handler = new Handler(thread.getLooper());
        }

        registeredAtMs = System.currentTimeMillis();
        lastSeenId = queryMaxInboxId();
        pollRunnable = this::pollInbox;
        observer = new ContentObserver(handler) {
            @Override
            public void onChange(boolean selfChange) {
                onChange(selfChange, null);
            }

            @Override
            public void onChange(boolean selfChange, Uri uri) {
                schedulePoll();
            }
        };

        try {
            appContext.getContentResolver().registerContentObserver(
                    CONTENT_SMS_URI, true, observer);
            registered = true;
            return true;
        } catch (SecurityException e) {
            Log.e(TAG, "registerContentObserver failed: " + e.getMessage());
            cleanupThread();
            return false;
        }
    }

    synchronized void unregister() {
        if (observer != null) {
            try {
                appContext.getContentResolver().unregisterContentObserver(observer);
            } catch (RuntimeException ignored) {
            }
            observer = null;
        }
        registered = false;
        cleanupThread();
    }

    private void cleanupThread() {
        if (handler != null && pollRunnable != null) {
            handler.removeCallbacks(pollRunnable);
        }
        if (thread != null) {
            thread.quit();
            thread = null;
        }
        handler = null;
        pollRunnable = null;
    }

    private synchronized void schedulePoll() {
        if (!registered || handler == null || pollRunnable == null) {
            return;
        }
        handler.removeCallbacks(pollRunnable);
        handler.postDelayed(pollRunnable, DEBOUNCE_MS);
    }

    private long queryMaxInboxId() {
        Cursor cursor = null;
        try {
            cursor = appContext.getContentResolver().query(
                    CONTENT_INBOX_URI,
                    new String[]{"_id"},
                    null,
                    null,
                    "_id DESC LIMIT 1");
            if (cursor != null && cursor.moveToFirst()) {
                return cursor.getLong(0);
            }
        } catch (SecurityException | IllegalArgumentException e) {
            Log.e(TAG, "initial inbox query failed: " + e.getMessage());
        } finally {
            if (cursor != null) {
                cursor.close();
            }
        }
        return 0L;
    }

    private void pollInbox() {
        Cursor cursor = null;
        try {
            cursor = appContext.getContentResolver().query(
                    CONTENT_INBOX_URI,
                    new String[]{"_id", "address", "body", "date", "date_sent", "sub_id"},
                    "_id > ? AND type = ?",
                    new String[]{String.valueOf(lastSeenId), String.valueOf(MESSAGE_TYPE_INBOX)},
                    "_id ASC");
            if (cursor == null) {
                return;
            }
            int idxId = cursor.getColumnIndex("_id");
            int idxAddress = cursor.getColumnIndex("address");
            int idxBody = cursor.getColumnIndex("body");
            int idxDate = cursor.getColumnIndex("date");
            int idxDateSent = cursor.getColumnIndex("date_sent");
            int idxSubId = cursor.getColumnIndex("sub_id");

            while (cursor.moveToNext()) {
                long id = idxId >= 0 ? cursor.getLong(idxId) : 0L;
                if (id > lastSeenId) {
                    lastSeenId = id;
                }
                String sender = idxAddress >= 0 ? cursor.getString(idxAddress) : null;
                String body = idxBody >= 0 ? cursor.getString(idxBody) : null;
                if (sender == null || sender.isEmpty() || body == null) {
                    continue;
                }

                long date = idxDate >= 0 ? cursor.getLong(idxDate) : 0L;
                if (!isFreshInboxMessage(date, registeredAtMs, System.currentTimeMillis())) {
                    continue;
                }
                long dateSent = idxDateSent >= 0 ? cursor.getLong(idxDateSent) : 0L;
                long timeStamp = dateSent > 0L ? dateSent : date;
                int subId = idxSubId >= 0 ? cursor.getInt(idxSubId) : -1;
                int slotId = resolveSlotId(appContext, subId);

                if (deduplicator.tryClaim(sender, body, SystemClock.elapsedRealtime())) {
                    SmsBroadcastReceiver.dispatchFromInbox(
                            appContext, sender, slotId, body, timeStamp);
                }
            }
        } catch (SecurityException | IllegalArgumentException e) {
            Log.e(TAG, "inbox poll failed: " + e.getMessage());
        } finally {
            if (cursor != null) {
                cursor.close();
            }
        }
    }

    static boolean isFreshInboxMessage(
            long messageDateMs, long observerRegisteredAtMs, long nowMs) {
        if (messageDateMs <= 0L) {
            return true;
        }
        if (observerRegisteredAtMs > 0L
                && messageDateMs < observerRegisteredAtMs - REGISTERED_CLOCK_SKEW_MS) {
            return false;
        }
        return nowMs - messageDateMs <= MAX_MESSAGE_AGE_MS;
    }

    private static int resolveSlotId(Context context, int subId) {
        if (subId < 0 || Build.VERSION.SDK_INT < Build.VERSION_CODES.LOLLIPOP_MR1) {
            return 0;
        }
        try {
            SubscriptionManager manager = (SubscriptionManager) context.getSystemService(
                    Context.TELEPHONY_SUBSCRIPTION_SERVICE);
            if (manager == null) {
                return 0;
            }
            SubscriptionInfo info = manager.getActiveSubscriptionInfo(subId);
            if (info == null) {
                return 0;
            }
            int index = info.getSimSlotIndex();
            return index >= 0 ? index + 1 : 0;
        } catch (RuntimeException ignored) {
            return 0;
        }
    }
}
