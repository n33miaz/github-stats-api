package com.n33miaz.stats.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.util.List;

/**
 * Showcase presets. Each preset maps a name to a banner repository and a list
 * of pin repositories. Repositories are written as {@code owner/name}; a bare
 * {@code name} belongs to the profile owner. One request renders at most
 * {@code showcase.max-pins} pins of a preset (default 6). The optional
 * {@code icon} is {@code none}, {@code book}, {@code monogram} or a badge icon
 * name; without it the banner uses the monogram. The book is the default of
 * repositories named {@code lumilivre*} and is only drawn for them.
 *
 * <pre>
 * showcase.default-preset=featured
 * showcase.presets[0].name=featured
 * showcase.presets[0].banner-repository=owner/banner-repo
 * showcase.presets[0].pin-repositories=owner/repo-a,owner/repo-b
 * showcase.presets[0].icon=monogram
 * </pre>
 */
@ConfigurationProperties("showcase")
public record ShowcaseProperties(
        @DefaultValue("featured") String defaultPreset,
        @DefaultValue List<Preset> presets) {

    public record Preset(
            String name,
            String bannerRepository,
            @DefaultValue List<String> pinRepositories,
            String icon) {

        @ConstructorBinding
        public Preset {
        }

        public Preset(String name, String bannerRepository, List<String> pinRepositories) {
            this(name, bannerRepository, pinRepositories, null);
        }
    }
}
