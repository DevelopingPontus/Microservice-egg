package com.egg.conceptsexplorer.ai;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.*;

class GeminiClientTest {

    @Test
    void parseResetDuration_handlesProviderFormats() {
        assertEquals(Duration.ofMillis(1_452_500), GeminiClient.parseResetDuration("24m12.5s"));
        assertEquals(Duration.ofSeconds(3723), GeminiClient.parseResetDuration("1h2m3s"));
        assertEquals(Duration.ofMillis(600), GeminiClient.parseResetDuration("600ms"));
        assertEquals(Duration.ofSeconds(30), GeminiClient.parseResetDuration("30"));
        assertNull(GeminiClient.parseResetDuration(null));
        assertNull(GeminiClient.parseResetDuration(""));
        assertNull(GeminiClient.parseResetDuration("invalid"));
    }

    @Test
    void hasSpareQuota_pausesDuringWindowAndResumesAfterReset() {
        Instant t0 = Instant.parse("2026-12-19T10:00:00Z");
        var snapshot = new GeminiClient.QuotaSnapshot(
                100, 3,       // limit=100, remaining=3 (below reserve 5)
                8000, 5000,
                "2m30s", "1m",
                null,
                t0
        );

        // 1 minute later -> still paused
        assertFalse(GeminiClient.hasSpareQuota(snapshot, 5, 2000, t0.plusSeconds(60)));

        // 2m31s later -> reset window elapsed -> resumes automatically
        assertTrue(GeminiClient.hasSpareQuota(snapshot, 5, 2000, t0.plusSeconds(151)));
    }

    @Test
    void hasSpareQuota_scalesReserveDynamicallyForSmallLimitProvider() {
        Instant t0 = Instant.parse("2026-12-19T10:00:00Z");
        // Provider only allows 10 reqs/min; configured reserve=5 would block at 5,
        // but dynamic cap is 20% of 10 = 2, so remaining=4 is allowed.
        var snapshot = new GeminiClient.QuotaSnapshot(
                10, 4,
                null, null,
                "1m", null,
                null,
                t0
        );

        assertTrue(GeminiClient.hasSpareQuota(snapshot, 5, 2000, t0.plusSeconds(10)));
    }

    @Test
    void hasSpareQuota_respectsRetryAfterThenResumes() {
        Instant t0 = Instant.parse("2026-12-19T10:00:00Z");
        var snapshot = new GeminiClient.QuotaSnapshot(
                100, 50,
                8000, 6000,
                "1m", "1m",
                45,
                t0
        );

        assertFalse(GeminiClient.hasSpareQuota(snapshot, 5, 2000, t0.plusSeconds(20)));
        assertTrue(GeminiClient.hasSpareQuota(snapshot, 5, 2000, t0.plusSeconds(46)));
    }

    @Test
    void hasSpareQuota_usesFallbackTtlWhenResetHeaderMissing() {
        Instant t0 = Instant.parse("2026-12-19T10:00:00Z");
        var snapshot = new GeminiClient.QuotaSnapshot(
                100, 0,
                null, null,
                null, null,
                null,
                t0
        );

        assertFalse(GeminiClient.hasSpareQuota(snapshot, 5, 2000, t0.plus(Duration.ofMinutes(10))));
        assertTrue(GeminiClient.hasSpareQuota(snapshot, 5, 2000, t0.plus(Duration.ofMinutes(16))));
    }
}
