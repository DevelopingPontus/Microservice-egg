package com.egg.conceptsexplorer.ai;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.*;

class AiClientTest {

    @Test
    void extractMessageContent_handlesPlainStringAndMistralArrayParts() throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        var plain = mapper.readTree("\"{\\\"ok\\\":true}\"");
        assertEquals("{\"ok\":true}", AiClient.extractMessageContent(plain));

        var mistralArray = mapper.readTree("""
                [
                  {"type": "thinking", "thinking": [{"type": "text", "text": "reasoning..."}]},
                  {"type": "text", "text": "{\\"ok\\":true}"}
                ]
                """);
        assertEquals("{\"ok\":true}", AiClient.extractMessageContent(mistralArray));
    }

    @Test
    void normalizeModelName_stripsProviderRoutingTags() {
        assertEquals("openai/gpt-oss-120b", AiClient.normalizeModelName("openai/gpt-oss-120b:free"));
        assertEquals("openai/gpt-oss-120b", AiClient.normalizeModelName("openai/gpt-oss-120b"));
        assertEquals("gpt-oss-120b", AiClient.normalizeModelName(" gpt-oss-120b:nitro "));
        assertEquals("mistral-5-flash@t=0", AiClient.normalizeModelName("mistral-5-flash", 0.0));
        assertEquals("mistral-5-flash@t=0.2", AiClient.normalizeModelName("mistral-5-flash", 0.2));
    }

    @Test
    void parseResetDuration_handlesProviderFormats() {
        assertEquals(Duration.ofMillis(1_452_500), AiClient.parseResetDuration("24m12.5s"));
        assertEquals(Duration.ofSeconds(3723), AiClient.parseResetDuration("1h2m3s"));
        assertEquals(Duration.ofMillis(600), AiClient.parseResetDuration("600ms"));
        assertEquals(Duration.ofSeconds(30), AiClient.parseResetDuration("30"));
        assertNull(AiClient.parseResetDuration(null));
        assertNull(AiClient.parseResetDuration(""));
        assertNull(AiClient.parseResetDuration("invalid"));
    }

    @Test
    void hasSpareQuota_pausesWhenExhaustedAndResumesAfterReset() {
        Instant t0 = Instant.parse("2026-12-19T10:00:00Z");
        var snapshot = new AiClient.QuotaSnapshot(
                100, 0,
                8000, 5000,
                "2m30s", "1m",
                null,
                t0
        );

        assertFalse(AiClient.hasSpareQuota(snapshot, t0.plusSeconds(60)));
        assertTrue(AiClient.hasSpareQuota(snapshot, t0.plusSeconds(151)));
    }

    @Test
    void hasSpareQuota_runsDownToLastRequest() {
        Instant t0 = Instant.parse("2026-12-19T10:00:00Z");
        var snapshot = new AiClient.QuotaSnapshot(
                100, 1,
                8000, 100,
                "1m", "1m",
                null,
                t0
        );

        assertTrue(AiClient.hasSpareQuota(snapshot, t0.plusSeconds(10)));
    }

    @Test
    void hasSpareQuota_respectsRetryAfterThenResumes() {
        Instant t0 = Instant.parse("2026-12-19T10:00:00Z");
        var snapshot = new AiClient.QuotaSnapshot(
                100, 50,
                8000, 6000,
                "1m", "1m",
                45,
                t0
        );

        assertFalse(AiClient.hasSpareQuota(snapshot, t0.plusSeconds(20)));
        assertTrue(AiClient.hasSpareQuota(snapshot, t0.plusSeconds(46)));
    }

    @Test
    void hasSpareQuota_capsRolling24hResetToPeriodicReprobe() {
        Instant t0 = Instant.parse("2026-12-19T10:00:00Z");
        var snapshot = new AiClient.QuotaSnapshot(
                100, 0,
                8000, 5000,
                "24h0m0s", "23s",
                null,
                t0
        );

        assertFalse(AiClient.hasSpareQuota(snapshot, t0.plus(Duration.ofMinutes(10))));
        assertTrue(AiClient.hasSpareQuota(snapshot, t0.plus(Duration.ofMinutes(16))));
    }

    @Test
    void hasSpareQuota_usesFallbackTtlWhenResetHeaderMissing() {
        Instant t0 = Instant.parse("2026-12-19T10:00:00Z");
        var snapshot = new AiClient.QuotaSnapshot(
                100, 0,
                null, null,
                null, null,
                null,
                t0
        );

        assertFalse(AiClient.hasSpareQuota(snapshot, t0.plus(Duration.ofMinutes(10))));
        assertTrue(AiClient.hasSpareQuota(snapshot, t0.plus(Duration.ofMinutes(16))));
    }

    @Test
    void extractMessageContent_rejectsEmptyOrThinkingOnlyArray() throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        assertThrows(IllegalStateException.class, () -> AiClient.extractMessageContent(null));
        assertThrows(IllegalStateException.class, () -> AiClient.extractMessageContent(mapper.readTree("[]")));
        assertThrows(IllegalStateException.class, () -> AiClient.extractMessageContent(
                mapper.readTree("[{\"type\":\"thinking\",\"thinking\":[]}]")));
    }

    @Test
    void isPaidProvider_separatesFreeAndPaidEndpoints() {
        ObjectMapper mapper = new ObjectMapper();
        assertFalse(new AiClient("https://api.groq.com/openai/v1", "k", "openai/gpt-oss-120b", "low", mapper).isPaidProvider());
        assertFalse(new AiClient("http://localhost:1234/v1", "k", "local-model", "", mapper).isPaidProvider());
        assertFalse(new AiClient("https://openrouter.ai/api/v1", "k", "openai/gpt-oss-120b:free", "", mapper).isPaidProvider());
        assertTrue(new AiClient("https://api.mistral.ai/v1", "k", "mistral-5-flash", "low", mapper).isPaidProvider());
        assertTrue(new AiClient("https://openrouter.ai/api/v1", "k", "openai/gpt-oss-120b", "", mapper).isPaidProvider());
    }
}
