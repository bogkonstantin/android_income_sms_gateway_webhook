package tech.bogomolov.incomingsmsgateway;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * Pure-JVM unit tests for {@link SmsInboxObserver} freshness filtering.
 */
public class SmsInboxObserverTest {

    @Test
    public void acceptsFreshMessageArrivingAfterRegistration() {
        long registeredAt = 1_000_000L;
        long messageDate = 1_010_000L;
        long now = 1_011_000L;

        assertTrue(SmsInboxObserver.isFreshInboxMessage(messageDate, registeredAt, now));
    }

    @Test
    public void rejectsMessageReceivedBeforeObserverRegistration() {
        long registeredAt = 1_000_000L;
        // e.g. an OTP hidden from initial queryMaxInboxId() by Android 17 SmsProvider
        long messageDate = registeredAt - 60_000L;
        long now = registeredAt + 10_000L;

        assertFalse(SmsInboxObserver.isFreshInboxMessage(messageDate, registeredAt, now));
    }

    @Test
    public void acceptsMessageWithinRegistrationClockSkewWindow() {
        long registeredAt = 1_000_000L;
        long messageDate = registeredAt - 2_000L;
        long now = registeredAt + 1_000L;

        assertTrue(SmsInboxObserver.isFreshInboxMessage(messageDate, registeredAt, now));
    }

    @Test
    public void rejectsStaleMessageOlderThanMaxAge() {
        long registeredAt = 1_000_000L;
        long messageDate = 1_010_000L;
        long now = messageDate + (5 * 60 * 1000L) + 1L;

        assertFalse(SmsInboxObserver.isFreshInboxMessage(messageDate, registeredAt, now));
    }

    @Test
    public void acceptsMessageWithMissingDate() {
        assertTrue(SmsInboxObserver.isFreshInboxMessage(0L, 1_000_000L, 2_000_000L));
    }
}
