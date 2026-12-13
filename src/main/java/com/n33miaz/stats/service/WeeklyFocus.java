package com.n33miaz.stats.service;

import com.n33miaz.stats.dto.WakaTimeStatsResponse.Data;
import com.n33miaz.stats.dto.WakaTimeStatsResponse.Item;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Builds the language split shown in the Weekly Focus card.
 *
 * <p>Pipeline: alias merge, redistribution of hidden, ignored and noise entries, focus mode, top-N
 * cut and a final normalisation so the shares always add up to exactly 100%.
 */
public final class WeeklyFocus {

    /** How the weekly shares are computed. */
    public enum Mode {
        /**
         * WakaTime's own split: each row is the language's share of the whole week, hidden entries
         * and everything past the top rows fold into a final "Other" row instead of inflating the rest.
         */
        REAL,
        /** WakaTime time per language, hidden and ignored time handed to the remaining languages. */
        TIME,
        /** Share of the bytes of code changed in the week per language. */
        CODE,
        /** Time split with related languages merged into groups. */
        GROUPED,
        /** Average of the time and code shares. */
        HYBRID;

        public static final Mode DEFAULT = REAL;

        /** Parses a request value; null, blank or unknown values fall back to {@link #DEFAULT}. */
        public static Mode parse(String value) {
            return parse(value, DEFAULT);
        }

        /** Parses a request value; null, blank or unknown values give {@code fallback}. */
        public static Mode parse(String value, Mode fallback) {
            if (value == null) {
                return fallback;
            }
            try {
                return valueOf(value.trim().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException e) {
                return fallback;
            }
        }
    }

    /** Languages hidden unless the request or the configuration says otherwise. */
    public static final String DEFAULT_HIDDEN = "";

    /** Data, config and log entries that never get a row of their own. */
    public static final String DEFAULT_IGNORED = "JSON,Bash,YAML,XML,Text,Plain Text,Other,INI,Git Config,"
            + "TOML,Properties,Env File,Log,CSV,TSV,Diff,Git,GitHub Actions";

    static final int MAX_ITEMS = 6;

    /** Rows shown before the "Other" row in {@link Mode#REAL}. */
    public static final int DEFAULT_TOP = 5;
    /** Largest top-N the card has room for, the "Other" row coming on top of it. */
    public static final int MAX_TOP = 5;
    /** Name of the row that pools hidden entries and everything past the top rows. */
    public static final String OTHER = "Other";

    /** Sibling languages whose time counts towards the main one. */
    static final Map<String, String> LANG_ALIASES = Map.ofEntries(
            Map.entry("CSHTML", "C#"),
            Map.entry("Razor", "C#"),
            Map.entry("Razor Component", "C#"),
            Map.entry("ASP.NET", "C#"),
            Map.entry("Blazor", "C#"),
            Map.entry("XAML", "C#"),
            Map.entry("TSX", "TypeScript"),
            Map.entry("JSX", "JavaScript"),
            Map.entry("Vue.js", "Vue"),
            Map.entry("Vue Component", "Vue"),
            Map.entry("Svelte", "JavaScript"),
            Map.entry("SCSS", "CSS"),
            Map.entry("SASS", "CSS"),
            Map.entry("LESS", "CSS"),
            Map.entry("Stylus", "CSS"),
            Map.entry("PostCSS", "CSS"),
            Map.entry("Java Properties", "Java"),
            Map.entry("Java Server Pages", "Java"),
            Map.entry("Blade", "PHP"),
            Map.entry("Twig", "PHP"),
            Map.entry("ERB", "Ruby"),
            Map.entry("Objective-C++", "Objective-C"),
            Map.entry("Handlebars", "HTML"),
            Map.entry("Pug", "HTML"),
            Map.entry("EJS", "HTML"),
            Map.entry("Jinja", "HTML"),
            Map.entry("Thymeleaf", "HTML"));

    /** Languages whose time is fully handed to the others (noise, not real work). */
    static final Set<String> REDISTRIBUTE_FULL = Set.of(
            "Binary", "Image", "Images", "PDF", "Lock", "Unknown", "Plain Text", "GitIgnore File", "Gradle");

    /** Languages that keep only a fraction of their time; the rest is handed to the others. */
    static final Map<String, Double> REDISTRIBUTE_PARTIAL = Map.of(
            "Markdown", 0.30,
            "reStructuredText", 0.30,
            "AsciiDoc", 0.30);

    /** Language to group name, used by {@link Mode#GROUPED}. */
    static final Map<String, String> GROUPS = Map.ofEntries(
            Map.entry("Shell", "Scripts"),
            Map.entry("PowerShell", "Scripts"),
            Map.entry("Batch", "Scripts"),
            Map.entry("HTML", "Web"),
            Map.entry("CSS", "Web"),
            Map.entry("JavaScript", "Web"),
            Map.entry("TypeScript", "Web"),
            Map.entry("Markdown", "Docs"),
            Map.entry("Text", "Docs"),
            Map.entry("JSON", "Docs"),
            Map.entry("YAML", "Docs"));

    private WeeklyFocus() {
    }

    public static String aliasOf(String name) {
        return LANG_ALIASES.getOrDefault(name, name);
    }

    /** Splits a comma-separated list of language names, dropping blank entries. */
    public static Set<String> parseNames(String csv) {
        if (csv == null) {
            return Set.of();
        }
        return Arrays.stream(csv.split(","))
                .map(String::trim)
                .filter(name -> !name.isEmpty())
                .collect(Collectors.toUnmodifiableSet());
    }

    /** Case-insensitive comparison key of a language, with aliases applied. */
    private static String matchKey(String name) {
        String canonical = LANG_ALIASES.entrySet().stream()
                .filter(e -> e.getKey().equalsIgnoreCase(name))
                .map(Map.Entry::getValue)
                .findFirst()
                .orElse(name);
        return canonical.toLowerCase(Locale.ROOT);
    }

    private record Accum(String name, double percent, double seconds) {
        Accum plus(Accum o) {
            return new Accum(name, percent + o.percent, seconds + o.seconds);
        }
    }

    /**
     * Computes the split. The returned percentages add up to exactly 100 (one decimal place) unless
     * there is nothing to show, in which case the list is empty.
     *
     * @param handedOver hidden and ignored languages, matched case-insensitively with aliases
     *                   applied; their percent and time go to the remaining languages
     */
    public static List<Item> compute(Data wakaData, Set<String> handedOver, Mode mode) {
        return compute(wakaData, handedOver, mode, DEFAULT_TOP);
    }

    /**
     * @param top rows before the "Other" row in {@link Mode#REAL}, clamped to 1..{@link #MAX_TOP};
     *            the other modes keep their own cut
     */
    public static List<Item> compute(Data wakaData, Set<String> handedOver, Mode mode, int top) {
        return compute(wakaData, handedOver, mode, top, Map.of());
    }

    /**
     * @param codeBytes bytes of code changed in the week per language, from GitHub; used by
     *                  {@link Mode#CODE} and {@link Mode#HYBRID}. When empty both modes use the time split.
     */
    public static List<Item> compute(Data wakaData, Set<String> handedOver, Mode mode, int top,
            Map<String, Long> codeBytes) {
        if (wakaData == null || wakaData.languages() == null) {
            return List.of();
        }
        Mode effective = mode == null ? Mode.DEFAULT : mode;
        if (effective == Mode.REAL) {
            return real(wakaData.languages(), handedOver, clampTop(top));
        }

        Map<String, Accum> time = redistribute(wakaData.languages(), handedOver);
        Map<String, Accum> shares = switch (effective) {
            case REAL, TIME -> time;
            case GROUPED -> group(time);
            case CODE -> codeOnly(time, codeBytes, handedOver);
            case HYBRID -> average(time, codeShares(time, codeBytes, handedOver));
        };
        return finish(shares);
    }

    public static int clampTop(int top) {
        return Math.max(1, Math.min(MAX_TOP, top));
    }

    /**
     * Real split: aliases merged, nothing redistributed. Hidden and ignored names, WakaTime's own "Other" and the
     * non-language noise entries go to the "Other" row together with every language past {@code top}.
     */
    private static List<Item> real(List<Item> languages, Set<String> handedOver, int top) {
        Set<String> handedOverKeys = handedOver.stream().map(WeeklyFocus::matchKey).collect(Collectors.toSet());
        Map<String, Accum> bucket = new LinkedHashMap<>();
        Accum other = new Accum(OTHER, 0, 0);
        for (Item raw : languages) {
            if (raw == null || raw.name() == null || raw.percent() <= 0) {
                continue;
            }
            String name = aliasOf(raw.name());
            Accum acc = new Accum(name, raw.percent(), parseDurationToSeconds(raw.text()));
            if (handedOverKeys.contains(matchKey(name)) || REDISTRIBUTE_FULL.contains(name)
                    || OTHER.equalsIgnoreCase(name)) {
                other = other.plus(acc);
            } else {
                bucket.merge(name, acc, Accum::plus);
            }
        }
        List<Accum> sorted = bucket.values().stream()
                .sorted((a, b) -> Double.compare(b.percent, a.percent))
                .toList();
        Map<String, Accum> rows = new LinkedHashMap<>();
        for (int i = 0; i < sorted.size(); i++) {
            if (i < top) {
                rows.put(sorted.get(i).name, sorted.get(i));
            } else {
                other = other.plus(sorted.get(i));
            }
        }
        return normalise(new ArrayList<>(rows.values()), other);
    }

    /**
     * Code share per language: bytes changed in the week with aliases merged, hidden and ignored
     * languages removed and partial languages scaled like their time, so the remaining languages
     * take the whole share. Falls back to the time split when there are no usable bytes.
     */
    private static Map<String, Accum> codeShares(Map<String, Accum> time, Map<String, Long> codeBytes,
            Set<String> handedOver) {
        if (codeBytes == null || codeBytes.isEmpty()) {
            return time;
        }
        Map<String, Long> merged = new LinkedHashMap<>();
        for (var e : codeBytes.entrySet()) {
            if (e.getKey() == null || e.getValue() == null || e.getValue() <= 0) {
                continue;
            }
            String name = aliasOf(e.getKey());
            if (OTHER.equalsIgnoreCase(name)) {
                continue;
            }
            merged.merge(name, e.getValue(), Long::sum);
        }
        double total = merged.values().stream().mapToDouble(Long::doubleValue).sum();
        if (total <= 0) {
            return time;
        }
        double totalSeconds = time.values().stream().mapToDouble(Accum::seconds).sum();
        Map<String, Accum> bucket = new LinkedHashMap<>();
        for (var e : merged.entrySet()) {
            double share = e.getValue() / total;
            bucket.put(e.getKey(), new Accum(e.getKey(), share * 100.0, share * totalSeconds));
        }
        // Same hand-over as the time split, so both modes treat partial languages alike.
        Map<String, Accum> out = redistributeBucket(bucket, handedOver);
        return out.isEmpty() ? time : out;
    }

    private static Map<String, Accum> codeOnly(Map<String, Accum> time, Map<String, Long> codeBytes,
            Set<String> handedOver) {
        return codeShares(time, codeBytes, handedOver);
    }

    /** Mean of two splits over the union of their languages; time is shared out by the mixed percent. */
    private static Map<String, Accum> average(Map<String, Accum> a, Map<String, Accum> b) {
        double sumA = a.values().stream().mapToDouble(Accum::percent).sum();
        double sumB = b.values().stream().mapToDouble(Accum::percent).sum();
        double totalSeconds = a.values().stream().mapToDouble(Accum::seconds).sum();
        Map<String, Double> mixed = new LinkedHashMap<>();
        for (String name : a.keySet()) {
            mixed.put(name, 0.0);
        }
        for (String name : b.keySet()) {
            mixed.put(name, 0.0);
        }
        mixed.replaceAll((name, v) -> {
            Accum x = a.get(name);
            Accum y = b.get(name);
            double shareA = x == null || sumA <= 0 ? 0 : x.percent / sumA;
            double shareB = y == null || sumB <= 0 ? 0 : y.percent / sumB;
            return (shareA + shareB) / 2.0;
        });
        double sum = mixed.values().stream().mapToDouble(Double::doubleValue).sum();
        Map<String, Accum> out = new LinkedHashMap<>();
        for (var e : mixed.entrySet()) {
            double share = sum > 0 ? e.getValue() / sum : 0;
            out.put(e.getKey(), new Accum(e.getKey(), share * 100.0, share * totalSeconds));
        }
        return out;
    }

    private static Map<String, Accum> group(Map<String, Accum> in) {
        Map<String, Accum> out = new LinkedHashMap<>();
        for (var e : in.entrySet()) {
            String name = GROUPS.getOrDefault(e.getKey(), e.getKey());
            Accum acc = e.getValue();
            out.merge(name, new Accum(name, acc.percent, acc.seconds), Accum::plus);
        }
        return out;
    }

    /** Alias merge and hand-over of the pooled entries to the full-share languages. */
    private static Map<String, Accum> redistribute(List<Item> languages, Set<String> handedOver) {
        Map<String, Accum> bucket = new LinkedHashMap<>();
        for (Item raw : languages) {
            String name = aliasOf(raw.name());
            Accum acc = new Accum(name, raw.percent(), parseDurationToSeconds(raw.text()));
            bucket.merge(name, acc, Accum::plus);
        }
        return redistributeBucket(bucket, handedOver);
    }

    private static Map<String, Accum> redistributeBucket(Map<String, Accum> bucket, Set<String> handedOver) {
        Set<String> handedOverKeys = handedOver.stream().map(WeeklyFocus::matchKey).collect(Collectors.toSet());
        double poolPercent = 0;
        double poolSeconds = 0;
        Map<String, Accum> partial = new LinkedHashMap<>();
        Map<String, Accum> full = new LinkedHashMap<>();
        for (var e : bucket.entrySet()) {
            String name = e.getKey();
            Accum acc = e.getValue();
            if (handedOverKeys.contains(matchKey(name)) || REDISTRIBUTE_FULL.contains(name)) {
                poolPercent += acc.percent;
                poolSeconds += acc.seconds;
                continue;
            }
            Double keep = REDISTRIBUTE_PARTIAL.get(name);
            if (keep != null) {
                poolPercent += acc.percent * (1 - keep);
                poolSeconds += acc.seconds * (1 - keep);
                partial.put(name, new Accum(name, acc.percent * keep, acc.seconds * keep));
            } else {
                full.put(name, acc);
            }
        }

        // Only languages that keep their whole share receive the pool, so a partially kept
        // language never gets back part of what it gave away. If there are none, partial
        // languages share the pool instead.
        Map<String, Accum> receivers = full.isEmpty() ? partial : full;
        double receiverPercent = receivers.values().stream().mapToDouble(Accum::percent).sum();
        Map<String, Accum> result = new LinkedHashMap<>();
        for (var e : bucket.entrySet()) {
            String name = e.getKey();
            Accum acc = full.containsKey(name) ? full.get(name) : partial.get(name);
            if (acc == null) {
                continue;
            }
            if (receivers.containsKey(name) && receiverPercent > 0) {
                double share = acc.percent / receiverPercent;
                acc = new Accum(name, acc.percent + poolPercent * share, acc.seconds + poolSeconds * share);
            }
            result.put(name, acc);
        }
        return result;
    }

    /** Sorts, cuts to the top items and normalises the shares to exactly 100.0. */
    private static List<Item> finish(Map<String, Accum> shares) {
        return normalise(new ArrayList<>(shares.values().stream()
                .filter(a -> a.percent > 0)
                .sorted((a, b) -> Double.compare(b.percent, a.percent))
                .limit(MAX_ITEMS)
                .toList()), null);
    }

    /** Largest-remainder shares of the rows plus an optional trailing "Other" row, adding up to 100.0. */
    private static List<Item> normalise(List<Accum> top, Accum other) {
        if (other != null && other.percent > 0) {
            top.add(new Accum(OTHER, other.percent, other.seconds));
        }
        double total = top.stream().mapToDouble(Accum::percent).sum();
        if (total <= 0) {
            return List.of();
        }

        // Largest-remainder rounding to tenths so the displayed shares add up to exactly 100.0.
        int units = 1000;
        long[] floor = new long[top.size()];
        double[] frac = new double[top.size()];
        long assigned = 0;
        for (int i = 0; i < top.size(); i++) {
            double exact = top.get(i).percent / total * units;
            floor[i] = (long) Math.floor(exact);
            frac[i] = exact - floor[i];
            assigned += floor[i];
        }
        Integer[] order = new Integer[top.size()];
        for (int i = 0; i < order.length; i++) {
            order[i] = i;
        }
        Arrays.sort(order, (x, y) -> Double.compare(frac[y], frac[x]));
        for (int k = 0; k < units - assigned; k++) {
            floor[order[k % order.length]]++;
        }

        List<Item> out = new ArrayList<>();
        for (int i = 0; i < top.size(); i++) {
            Accum a = top.get(i);
            out.add(new Item(a.name, floor[i] / 10.0, formatDurationFromSeconds(Math.round(a.seconds))));
        }
        return out;
    }

    static double parseDurationToSeconds(String text) {
        if (text == null || text.isBlank()) {
            return 0;
        }
        double total = 0;
        Matcher matcher = Pattern.compile("(\\d+)\\s*(h|m|s|hrs?|mins?|secs?)").matcher(text.toLowerCase(Locale.ROOT));
        while (matcher.find()) {
            int value = Integer.parseInt(matcher.group(1));
            String unit = matcher.group(2);
            if (unit.startsWith("h")) {
                total += value * 3600.0;
            } else if (unit.startsWith("m")) {
                total += value * 60.0;
            } else {
                total += value;
            }
        }
        return total;
    }

    static String formatDurationFromSeconds(long totalSeconds) {
        if (totalSeconds <= 0) {
            return "0 secs";
        }
        long hours = totalSeconds / 3600;
        long minutes = (totalSeconds % 3600) / 60;
        if (hours > 0 && minutes > 0) {
            return hours + " hrs " + minutes + " mins";
        }
        if (hours > 0) {
            return hours + " hrs";
        }
        if (minutes > 0) {
            return minutes + " mins";
        }
        return totalSeconds + " secs";
    }
}
