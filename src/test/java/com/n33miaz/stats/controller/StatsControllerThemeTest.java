package com.n33miaz.stats.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.core.io.ClassPathResource;
import org.springframework.test.util.ReflectionTestUtils;

import com.n33miaz.stats.service.SvgService;

class StatsControllerThemeTest {

    private SvgService svgService;
    private StatsController controller;

    @BeforeEach
    void setUp() {
        svgService = mock(SvgService.class);
        when(svgService.generateProjectBanner(anyString(), anyString(), anyString(), any(), anyString(), anyString()))
                .thenReturn("<svg/>");
        controller = new StatsController();
        ReflectionTestUtils.setField(controller, "svgService", svgService);
    }

    @SuppressWarnings("unchecked")
    private Map<String, String> bannerColors(String titleColor, String textColor, String theme) {
        controller.getProjectBanner("T", "S", "G", titleColor, textColor, theme, null, null, null, null, Map.of()).block();
        ArgumentCaptor<Map<String, String>> captor = ArgumentCaptor.forClass(Map.class);
        verify(svgService).generateProjectBanner(anyString(), anyString(), anyString(), captor.capture(),
                anyString(), eq("monogram"));
        return captor.getValue();
    }

    @Test
    void themeSuppliesColoursWhenNoneAreExplicit() {
        Map<String, String> colors = bannerColors(null, null, "dracula");
        assertEquals("ff6e96", colors.get("title_color"));
        assertEquals("f8f8f2", colors.get("text_color"));
        assertEquals("282a36", colors.get("bg_color"));
    }

    @Test
    void explicitParameterOverridesThePreset() {
        Map<String, String> colors = bannerColors("123456", null, "nord");
        assertEquals("123456", colors.get("title_color"));
        assertEquals("d8dee9", colors.get("text_color"));
    }

    @Test
    void noThemeAndNoColoursPassTheBannerDefault() {
        assertEquals(Map.of("title_color", "2f81f7"), bannerColors(null, null, null));
    }

    @Test
    void defaultPresetPassesTheBannerDefault() {
        assertEquals(Map.of("title_color", "2f81f7"), bannerColors(null, null, "n33miaz"));
    }

    @Test
    void snapshotsAreCheckedOutWithLfEndings() throws IOException, InterruptedException {
        Process git = new ProcessBuilder("git", "check-attr", "eol", "--",
                "src/test/resources/snapshots/banner-default.svg").redirectErrorStream(true).start();
        String output = new String(git.getInputStream().readAllBytes(), StandardCharsets.UTF_8).trim();
        assertEquals(0, git.waitFor(), output);
        assertTrue(output.endsWith(": eol: lf"), output);
    }

    @Test
    void defaultBannerMatchesSnapshot() throws IOException {
        SvgService real = new SvgService(java.time.Clock.systemDefaultZone());
        String expected = new String(new ClassPathResource("snapshots/banner-default.svg").getInputStream()
                .readAllBytes(), StandardCharsets.UTF_8);
        String url = "https://example.com/project";
        assertEquals(expected, real.generateProjectBanner("Title", "Subtitle", "Tag", Map.of(), url, SvgService.BANNER_ICON_BOOK));
        assertEquals(expected, real.generateProjectBanner("Title", "Subtitle", "Tag",
                new java.util.HashMap<>(com.n33miaz.stats.theme.Themes.colors("n33miaz")), url,
                SvgService.BANNER_ICON_BOOK));
    }
}
