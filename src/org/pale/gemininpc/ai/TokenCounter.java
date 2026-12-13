package org.pale.gemininpc.ai;

import dev.langchain4j.model.chat.listener.ChatModelListener;
import dev.langchain4j.model.chat.listener.ChatModelResponseContext;
import dev.langchain4j.model.output.TokenUsage;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Locale;
import java.util.function.LongSupplier;

/// Counts the tokens used by requests to the model, since the server started and over the last hour, for
/// `/gemini usage`. Every request counts, including the extra ones a turn makes when the model calls tools.
///
/// It listens to the model (`Model` adds it to the model's builder), so it sees each response's usage as
/// the model reports it. Responses arrive on request threads, so it's synchronized.
public class TokenCounter implements ChatModelListener {
    /// Tokens used by one or more requests.
    /// @param in       the prompt: everything sent, which includes the system instruction, the conversation
    ///                 so far and any tool results
    /// @param out      the reply the model wrote
    /// @param thinking the model's thinking, which Gemini bills as output but doesn't count in `out`
    public record Counts(long requests, long in, long out, long thinking) {
        Counts plus(Counts c) {
            return new Counts(requests + c.requests, in + c.in, out + c.out, thinking + c.thinking);
        }

        static final Counts NONE = new Counts(0, 0, 0, 0);
    }

    private record Timed(long at, Counts counts) {}

    static final long HOUR_MS = 60 * 60 * 1000;

    private final LongSupplier clock;
    private Counts total = Counts.NONE;
    private final Deque<Timed> lastHour = new ArrayDeque<>();

    public TokenCounter() {
        this(System::currentTimeMillis);
    }

    /// With a clock other than the system's, for tests.
    TokenCounter(LongSupplier clock) {
        this.clock = clock;
    }

    @Override
    public void onResponse(ChatModelResponseContext ctx) {
        add(ctx.chatResponse().tokenUsage());
    }

    /// Count one response's usage. Gemini's total includes thinking, which its output count leaves out, so
    /// thinking is whatever of the total isn't input or output. A model that doesn't report a total (or
    /// usage at all) counts what it does report.
    synchronized void add(TokenUsage u) {
        long in = 0, out = 0, thinking = 0;
        if(u!=null) {
            in = n(u.inputTokenCount());
            out = n(u.outputTokenCount());
            if(u.totalTokenCount()!=null)
                thinking = Math.max(0, u.totalTokenCount() - in - out);
        }
        Counts c = new Counts(1, in, out, thinking);
        total = total.plus(c);
        lastHour.addLast(new Timed(clock.getAsLong(), c));
        prune();
    }

    private static long n(Integer i) {
        return i==null ? 0 : i;
    }

    public synchronized Counts total() {
        return total;
    }

    public synchronized Counts lastHour() {
        prune();
        return lastHour.stream().map(Timed::counts).reduce(Counts.NONE, Counts::plus);
    }

    private void prune() {
        long now = clock.getAsLong();
        while(!lastHour.isEmpty() && now - lastHour.getFirst().at() > HOUR_MS)
            lastHour.removeFirst();
    }

    /// e.g. "12 requests, 21,345 in, 620 out, 2,100 thinking"
    public static String describe(Counts c) {
        return String.format(Locale.ROOT, "%,d request%s, %,d in, %,d out, %,d thinking",
                c.requests(), c.requests()==1 ? "" : "s", c.in(), c.out(), c.thinking());
    }
}
