package org.pale.gemininpc.ai;

import dev.langchain4j.model.output.TokenUsage;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/// Counting the tokens requests use, for `/gemini usage`.
public class TokenCounterTest {
    long now = 0;
    final TokenCounter counter = new TokenCounter(() -> now);

    @Test
    void thinkingIsWhatTheTotalHasOverInAndOut() {
        // as Gemini reports it: the total includes thinking, which the output count leaves out
        counter.add(new TokenUsage(1000, 50, 1300));
        assertEquals(new TokenCounter.Counts(1, 1000, 50, 250), counter.total());
    }

    @Test
    void noTotalOrNoUsage() {
        counter.add(new TokenUsage(200, 30));    // e.g. Ollama
        counter.add(null);
        assertEquals(new TokenCounter.Counts(2, 200, 30, 0), counter.total());
    }

    @Test
    void lastHourForgetsOlderRequests() {
        counter.add(new TokenUsage(1000, 10, 1010));
        now = 30 * 60 * 1000;
        counter.add(new TokenUsage(500, 5, 505));
        assertEquals(new TokenCounter.Counts(2, 1500, 15, 0), counter.lastHour());
        now = 61 * 60 * 1000;   // the first is over an hour old
        assertEquals(new TokenCounter.Counts(1, 500, 5, 0), counter.lastHour());
        assertEquals(new TokenCounter.Counts(2, 1500, 15, 0), counter.total());
    }

    @Test
    void described() {
        assertEquals("12 requests, 21,345 in, 620 out, 2,100 thinking",
                TokenCounter.describe(new TokenCounter.Counts(12, 21345, 620, 2100)));
        assertEquals("1 request, 0 in, 0 out, 0 thinking",
                TokenCounter.describe(new TokenCounter.Counts(1, 0, 0, 0)));
    }
}
