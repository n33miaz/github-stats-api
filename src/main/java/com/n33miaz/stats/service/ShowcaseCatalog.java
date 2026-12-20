package com.n33miaz.stats.service;

import com.n33miaz.stats.config.ShowcaseProperties;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Resolves showcase presets from configuration. When no preset is configured,
 * a built-in default preset keeps the current featured project: the generic
 * banner and the pins listed in {@code cache.warmup.repositories}.
 */
@Component
public class ShowcaseCatalog {

    public static final String DEFAULT_OWNER = "n33miaz";
    static final String BUILT_IN_PRESET = "featured";

    public record RepoRef(String owner, String name) {

        static RepoRef parse(String value) {
            String v = value.trim();
            int slash = v.indexOf('/');
            if (slash > 0 && slash < v.length() - 1) {
                return new RepoRef(v.substring(0, slash), v.substring(slash + 1));
            }
            return new RepoRef(DEFAULT_OWNER, v);
        }
    }

    /** A resolved preset; {@code banner} is null for the built-in generic banner. */
    public record Showcase(String name, RepoRef banner, List<RepoRef> pins, String icon) {

        public Showcase(String name, RepoRef banner, List<RepoRef> pins) {
            this(name, banner, pins, null);
        }
    }

    @Autowired
    private ShowcaseProperties properties;

    @Value("${cache.warmup.repositories:}")
    private List<String> legacyPins = List.of();

    @Value("${showcase.max-pins:6}")
    private int maxPins = 6;

    /** The preset to render, with at most {@code showcase.max-pins} pins. */
    public Optional<Showcase> find(String name) {
        String wanted = name == null || name.isBlank() ? properties.defaultPreset() : name.trim();
        return all().stream().filter(s -> s.name().equalsIgnoreCase(wanted)).findFirst()
                .map(s -> new Showcase(s.name(), s.banner(),
                        s.pins().stream().limit(Math.max(maxPins, 0)).toList(), s.icon()));
    }

    public List<Showcase> all() {
        List<ShowcaseProperties.Preset> configured = properties.presets() == null ? List.of()
                : properties.presets().stream()
                        .filter(p -> p != null && p.name() != null && !p.name().isBlank())
                        .toList();
        if (configured.isEmpty()) {
            return List.of(new Showcase(BUILT_IN_PRESET, null, refs(legacyPins)));
        }
        List<Showcase> result = new ArrayList<>();
        for (ShowcaseProperties.Preset p : configured) {
            RepoRef banner = p.bannerRepository() == null || p.bannerRepository().isBlank() ? null
                    : RepoRef.parse(p.bannerRepository());
            result.add(new Showcase(p.name().trim(), banner, refs(p.pinRepositories()),
                    p.icon() == null || p.icon().isBlank() ? null : p.icon().trim()));
        }
        return result;
    }

    /** Every repository of every preset, without duplicates, in configuration order. */
    public List<RepoRef> warmupRepositories() {
        Set<RepoRef> unique = new LinkedHashSet<>();
        for (Showcase s : all()) {
            if (s.banner() != null) {
                unique.add(s.banner());
            }
            unique.addAll(s.pins());
        }
        return List.copyOf(unique);
    }

    private static List<RepoRef> refs(List<String> values) {
        if (values == null) {
            return List.of();
        }
        return values.stream()
                .filter(v -> v != null && !v.isBlank())
                .map(RepoRef::parse)
                .toList();
    }
}
