package com.egg.conceptsexplorer.ai;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.*;

class GeminiClientTest {

    @Test
    void extractMessageContent_handlesPlainStringAndMistralArrayParts() throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        var plain = mapper.readTree("\"{\\\"ok\\\":true}\"");
        assertEquals("{\"ok\":true}", GeminiClient.extractMessageContent(plain));

        var mistralArray = mapper.readTree("""
                [
                  {"type": "thinking", "thinking": [{"type": "text", "text": "reasoning..."}]},
                  {"type": "text", "text": "{\\"ok\\":true}"}
                ]
                """);
        assertEquals("{\"ok\":true}", GeminiClient.extractMessageContent(mistralArray));
    }

    @Test
    void normalizeModelName_stripsProviderRoutingTags() {
        assertEquals("openai/gpt-oss-120b", GeminiClient.normalizeModelName("openai/gpt-oss-120b:free"));
        assertEquals("openai/gpt-oss-120b", GeminiClient.normalizeModelName("openai/gpt-oss-120b"));
        assertEquals("gpt-oss-120b", GeminiClient.normalizeModelName(" gpt-oss-120b:nitro "));
    }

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
    void hasSpareQuota_pausesWhenExhaustedAndResumesAfterReset() {
        Instant t0 = Instant.parse("2026-12-19T10:00:00Z");
        var snapshot = new GeminiClient.QuotaSnapshot(
                100, 0,
                8000, 5000,
                "2m30s", "1m",
                null,
                t0
        );

        assertFalse(GeminiClient.hasSpareQuota(snapshot, t0.plusSeconds(60)));
        assertTrue(GeminiClient.hasSpareQuota(snapshot, t0.plusSeconds(151)));
    }

    @Test
    void hasSpareQuota_runsDownToLastRequest() {
        Instant t0 = Instant.parse("2026-12-19T10:00:00Z");
        var snapshot = new GeminiClient.QuotaSnapshot(
                100, 1,
                8000, 100,
                "1m", "1m",
                null,
                t0
        );

        assertTrue(GeminiClient.hasSpareQuota(snapshot, t0.plusSeconds(10)));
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

        assertFalse(GeminiClient.hasSpareQuota(snapshot, t0.plusSeconds(20)));
        assertTrue(GeminiClient.hasSpareQuota(snapshot, t0.plusSeconds(46)));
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

        assertFalse(GeminiClient.hasSpareQuota(snapshot, t0.plus(Duration.ofMinutes(10))));
        assertTrue(GeminiClient.hasSpareQuota(snapshot, t0.plus(Duration.ofMinutes(16))));
    }
}
