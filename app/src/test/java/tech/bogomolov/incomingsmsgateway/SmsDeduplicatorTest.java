package tech.bogomolov.incomingsmsgateway;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * Pure-JVM unit tests for {@link SmsDeduplicator}.
 */
public class SmsDeduplicatorTest {

    @Test
    public void recordBlocksTryClaimWithinWindow() {
        SmsDeduplicator dedup = new SmsDeduplicator(60_000L, 64);
        dedup.record("AX-IDFCFB-S", "<#> 123456 is the OTP", 1_000L);

        assertFalse(dedup.tryClaim("AX-IDFCFB-S", "<#> 123456 is the OTP", 2_000L));
    }

    @Test
    public void tryClaimAllowsFirstAndBlocksSecondWithinWindow() {
        SmsDeduplicator dedup = new SmsDeduplicator(60_000L, 64);

        assertTrue(dedup.tryClaim("AX-IDFCFB-S", "<#> 123456 is the OTP", 1_000L));
        assertFalse(dedup.tryClaim("AX-IDFCFB-S", "<#> 123456 is the OTP", 30_000L));
    }

    @Test
    public void differentSenderOrBodyAreNotDeduplicated() {
        SmsDeduplicator dedup = new SmsDeduplicator(60_000L, 64);
        dedup.record("AX-IDFCFB-S", "<#> 123456 is the OTP", 1_000L);

        assertTrue(dedup.tryClaim("AX-IDFCFB-S", "<#> 654321 is the OTP", 1_500L));
        assertTrue(dedup.tryClaim("AD-SBYONO-S", "<#> 123456 is the OTP", 1_500L));
    }

    @Test
    public void expiredEntryCanBeClaimedAgain() {
        SmsDeduplicator dedup = new SmsDeduplicator(60_000L, 64);
        dedup.record("AX-IDFCFB-S", "<#> 123456 is the OTP", 1_000L);

        assertTrue(dedup.tryClaim("AX-IDFCFB-S", "<#> 123456 is the OTP", 61_001L));
    }

    @Test
    public void maxEntriesEvictsOldest() {
        SmsDeduplicator dedup = new SmsDeduplicator(60_000L, 2);
        dedup.record("S1", "B1", 1_000L);
        dedup.record("S2", "B2", 2_000L);
        dedup.record("S3", "B3", 3_000L);

        // S1/B1 was evicted when S3/B3 arrived.
        assertTrue(dedup.tryClaim("S1", "B1", 4_000L));
        assertFalse(dedup.tryClaim("S3", "B3", 4_000L));
    }
}
