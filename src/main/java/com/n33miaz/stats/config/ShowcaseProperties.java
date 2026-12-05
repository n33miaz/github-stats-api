package com.n33miaz.stats.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.util.List;

/**
 * Showcase presets. Each preset maps a name to a banner repository and a list
 * of pin repositories. Repositories are written as {@code owner/name}; a bare
 * {@code name} belongs to the profile owner. One request renders at most
 * {@code showcase.max-pins} pins of a preset (default 6).
 *
 * <pre>
 * showcase.default-preset=featured
 * showcase.presets[0].name=featured
 * showcase.presets[0].banner-repository=owner/banner-repo
 * showcase.presets[0].pin-repositories=owner/repo-a,owner/repo-b
 * </pre>
 */
@ConfigurationProperties("showcase")
public record ShowcaseProperties(
        @DefaultValue("featured") String defaultPreset,
        @DefaultValue List<Preset> presets) {

    public record Preset(
            String name,
            String bannerRepository,
            @DefaultValue List<String> pinRepositories) {
    }
}
