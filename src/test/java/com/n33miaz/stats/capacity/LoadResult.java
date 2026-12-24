package com.n33miaz.stats.capacity;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** What the load passes got back, one entry per request. Percentiles cover complete cards only. */
record LoadResult(List<Response> responses) {

    enum Outcome {
        /** A card with every part the stub has data for. */
        COMPLETE,
        /** A placeholder, a card with a missing part, or one drawn from stale data. */
        DEGRADED,
        /** Turned away by a usage limit or by the list of allowed users. */
        REFUSED,
        /** No answer, or one that is not a card. */
        FAILED
    }

    record Response(Outcome outcome, long millis) {
    }

    /**
     * Text the card shows only when the data the stub always returns has reached it, once per part.
     * The contribution grid and the languages card also print a zero, see {@link #DEGRADED_MARKS}.
     */
    private static List<String> expected(String path) {
        return switch (path) {
            case "/api/stats" -> List.of(">" + CapacityHarness.COMMITS + "<", ">" + CapacityHarness.ALL_TIME + "<");
            case "/api/streak" -> List.of(">" + CapacityHarness.DAY_TIME + "<");
            case "/api/graph" -> List.of(">Time: ");
            case "/api/music" -> List.of(">NOW PLAYING<");
            case "/api/contrib" -> List.of(" contributions in the last year<");
            case "/api/langs" -> List.of(">Most Used<", ">Weekly Focus<");
            case "/api/layout/pins" -> Collections.nCopies(CapacityHarness.PINS, ">" + CapacityHarness.REPO_COMMITS + "<");
            default -> throw new IllegalArgumentException("no data check for " + path);
        };
    }

    /** Loading and not found placeholders, empty lists, zero totals and the age note of stale data. */
    private static final List<String> DEGRADED_MARKS = List.of("Refresh later.", ">No Data<", "class=\"data-age\"",
            ">0 contributions in the last year<", "class=\"center-txt\">0<");

    private static final String ACCESS_DENIED_MARK = "Access Restricted";

    static Outcome outcome(String path, int status, String body) {
        if (status == 429 || body.contains(ACCESS_DENIED_MARK)) {
            return Outcome.REFUSED;
        }
        if (status != 200 || !body.contains("<svg")) {
            return Outcome.FAILED;
        }
        boolean degraded = DEGRADED_MARKS.stream().anyMatch(body::contains)
                || !containsAll(body, expected(path));
        return degraded ? Outcome.DEGRADED : Outcome.COMPLETE;
    }

    /** Whether the body has every text, a repeated one as many times as it is listed. */
    private static boolean containsAll(String body, List<String> texts) {
        return texts.stream().distinct()
                .allMatch(text -> body.split(Pattern.quote(text), -1).length - 1 >= Collections.frequency(texts, text));
    }

    LoadResult plus(LoadResult other) {
        List<Response> all = new ArrayList<>(responses);
        all.addAll(other.responses);
        return new LoadResult(all);
    }

    long count(Outcome outcome) {
        return responses.stream().filter(r -> r.outcome() == outcome).count();
    }

    String counts() {
        return Arrays.stream(Outcome.values())
                .map(o -> o.name().toLowerCase(Locale.ROOT) + "=" + count(o))
                .collect(Collectors.joining(" "));
    }

    /** Nearest-rank percentiles of the complete cards. */
    String latency() {
        List<Long> sorted = responses.stream().filter(r -> r.outcome() == Outcome.COMPLETE)
                .map(Response::millis).sorted().toList();
        if (sorted.isEmpty()) {
            return "n/a (no complete card)";
        }
        return "p50=" + percentile(sorted, 50) + " p95=" + percentile(sorted, 95)
                + " max=" + percentile(sorted, 100) + " ms";
    }

    private static long percentile(List<Long> sorted, int percentile) {
        return sorted.get(Math.max(0, (int) Math.ceil(percentile / 100.0 * sorted.size()) - 1));
    }

    /** Fails the run when a request did not get a complete card, unless {@code allowed}. */
    void requireComplete(boolean allowed) {
        if (!allowed && count(Outcome.COMPLETE) < responses.size()) {
            throw new IllegalStateException("not every request got a complete card: " + counts());
        }
    }
}
