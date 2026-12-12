package com.n33miaz.stats.visual;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Input contracts of the profile comparator that need no running service. */
class ProfileVisualContractTest {

    private static Locale hostLocale;
    private static TimeZone hostTimeZone;

    // Loading the comparator class pins the JVM locale and zone; the rest of the suite gets the host values back.
    @BeforeAll
    static void rememberHostLocale() {
        hostLocale = Locale.getDefault();
        hostTimeZone = TimeZone.getDefault();
    }

    @AfterAll
    static void restoreHostLocale() {
        Locale.setDefault(hostLocale);
        TimeZone.setDefault(hostTimeZone);
    }

    @Test
    void parsesTheCommittedUrlList() {
        List<ProfileVisualRegressionTest.ProfileUrl> urls = ProfileVisualRegressionTest.profileUrls();
        assertEquals(ProfileVisualRegressionTest.EXPECTED_URL_COUNT, urls.size());
    }

    @ParameterizedTest
    @ValueSource(strings = { "../sample", "/sample", "sub/sample", "sub\\sample", "C:sample", ".", "..",
            "-sample", "sample.", "sample:alt" })
    void rejectsSnapshotNamesThatAreNotASingleFileComponent(String name) {
        assertThrows(IllegalArgumentException.class,
                () -> ProfileVisualRegressionTest.parseProfileUrls(name + " /api/sample\n"));
    }

    @Test
    void rejectsALineWithoutAPath() {
        assertThrows(IllegalArgumentException.class,
                () -> ProfileVisualRegressionTest.parseProfileUrls("01-sample\n"));
    }

    @ParameterizedTest
    @ValueSource(strings = { "@example.invalid/api/sample", "//example.invalid/api/sample",
            "http://example.invalid/api/sample", "api/sample", ".example.invalid/api/sample" })
    void rejectsPathsThatLeaveTheLocalOrigin(String path) {
        assertThrows(IllegalArgumentException.class,
                () -> ProfileVisualRegressionTest.parseProfileUrls("01-sample " + path + "\n"));
        assertThrows(IllegalArgumentException.class, () -> ProfileVisualRegressionTest.requestUri(8080, path));
    }

    @Test
    void buildsRequestsOnTheLocalServer() {
        URI uri = ProfileVisualRegressionTest.requestUri(8080, "/api/sample?theme=dark&size=2");
        assertEquals("http://localhost:8080/api/sample?theme=dark&size=2", uri.toString());
    }

    @Test
    void refusesToWriteDiffFilesOutsideTheDiffDirectory() {
        assertThrows(IllegalArgumentException.class,
                () -> ProfileVisualRegressionTest.writeDiff(ProfileVisualRegressionTest.DIFF_DIR,
                        "../visual-escape-probe", "", "", "#0d1117", "#0d1117"));
    }

    private static final String TRANSPARENT = """
            <svg xmlns="http://www.w3.org/2000/svg" width="1" height="1"></svg>
            """;
    private static String capture;

    @Test
    void removedCardIsRenderedAsMissing() throws Exception {
        String page = previewResult("removed-probe");
        assertTrue(page.contains("data-status=\"ready\"") && page.contains("data-absent=\"true\""), page);
    }

    @Test
    void unreadableSvgFailsTheDiff() throws Exception {
        String page = previewResult("decode-probe");
        assertTrue(page.contains("data-status=\"error\"") && page.contains("Before SVG could not be decoded")
                && page.contains("After SVG could not be decoded"), page);
    }

    @Test
    void lightThemeShowsAChangeFromTransparentToDark() throws Exception {
        String page = previewResult("13-banner-light");
        assertTrue(page.contains("1 of 1 pixels changed") && page.contains("data-background=\"#ffffff\""), page);
    }

    @Test
    void musicStillIsIdenticalAcrossSmilTimes() throws Exception {
        String start = previewResult("music-start");
        String end = previewResult("music-later");
        assertTrue(start.contains("data-smil=\"0\"") && end.contains("data-smil=\"0\""),
                () -> "Time-dependent SVG elements remain: " + start + " " + end);
        String first = start.split(">", 2)[1];
        String later = end.split(">", 2)[1];
        assertTrue(!first.isBlank(), "Chrome did not sample the music card");
        assertEquals(first, later, "equalizer heights at 0 and 0.4 s");
    }

    private static String previewResult(String name) throws Exception {
        String dom = capturePreviews();
        int start = dom.indexOf("<output id=\"" + name + "\"");
        assertTrue(start >= 0, "No browser result for " + name);
        return dom.substring(start, dom.indexOf("</output>", start));
    }

    private static void writeProbe(Path dir, String name, String before, String after) throws Exception {
        String background = ProfileVisualRegressionTest.approvedBackground(name,
                ProfileVisualRegressionTest.DEFAULT_BACKGROUND);
        ProfileVisualRegressionTest.writeDiff(dir, name, before, after, background, background);
    }

    private static synchronized String capturePreviews() throws Exception {
        if (capture != null) {
            return capture;
        }
        Path root = Files.createDirectories(Path.of("target", "visual-browser"));
        Path dir = Files.createTempDirectory(root, "capture-").toAbsolutePath();
        writeProbe(dir, "removed-probe", TRANSPARENT, null);
        writeProbe(dir, "decode-probe", "<svg", "");
        String filled = TRANSPARENT.replace("</svg>", "<rect width=\"1\" height=\"1\" fill=\"#0d1117\"/></svg>");
        writeProbe(dir, "13-banner-light", TRANSPARENT, filled);
        String music = ProfileVisualRegressionTest.resource("/visual/profile/12-music.svg");
        Files.writeString(dir.resolve("music.still.svg"), ProfileVisualRegressionTest.still(music));
        Path page = dir.resolve("probes.html");
        Files.writeString(page, """
                <!doctype html><style>
                body { margin: 0 }
                iframe { border: 0 }
                .music { position: absolute; width: 800px; height: 215px; background: #0d1117 }
                .later { top: 215px }
                .probe { position: absolute; top: 500px; visibility: hidden }
                </style>
                <body>
                <script>
                function sample(frame, time, name) {
                    const svg = frame.contentDocument.documentElement;
                    svg.pauseAnimations();
                    svg.setCurrentTime(time);
                    svg.getBoundingClientRect();
                    const result = document.createElement('output');
                    result.id = name;
                    result.dataset.smil = svg.querySelectorAll('animate, animateMotion, animateTransform, set').length;
                    result.hidden = true;
                    result.textContent = [...svg.querySelectorAll('rect')].map(rect => rect.height.animVal.value).join(',');
                    document.body.append(result);
                }
                function preview(frame, name) {
                    const doc = frame.contentDocument;
                    const result = document.createElement('output');
                    result.id = name;
                    result.dataset.status = doc.body.dataset.renderStatus ?? 'unknown';
                    result.dataset.absent = [...doc.querySelectorAll('p')].some(p => p.textContent === 'Card absent.');
                    result.dataset.background = doc.querySelector('.frame').style.getPropertyValue('--background').trim();
                    result.hidden = true;
                    result.textContent = doc.getElementById('note').textContent;
                    document.body.append(result);
                }
                </script>
                <iframe class="music" src="music.still.svg" onload="sample(this, 0, 'music-start')"></iframe>
                <iframe class="music later" src="music.still.svg" onload="sample(this, 0.4, 'music-later')"></iframe>
                <iframe class="probe" src="removed-probe.html" onload="preview(this, 'removed-probe')"></iframe>
                <iframe class="probe" src="decode-probe.html" onload="preview(this, 'decode-probe')"></iframe>
                <iframe class="probe" src="13-banner-light.html" onload="preview(this, '13-banner-light')"></iframe>
                """);
        capture = browserPage(dir, page);
        return capture;
    }

    private static String browserPage(Path dir, Path page) throws Exception {
        Path chrome = Path.of(System.getProperty("visual.chrome", System.getProperty("os.name").startsWith("Windows")
                ? "C:/Program Files/Google/Chrome/Application/chrome.exe" : "/usr/bin/google-chrome"));
        assumeTrue(Files.isRegularFile(chrome), "Chrome is needed to render the diff");
        Path output = dir.resolve("chrome.html");
        Path png = dir.resolve("capture.png");
        Process browser = new ProcessBuilder(chrome.toString(), "--headless", "--no-sandbox", "--disable-gpu",
                "--disable-breakpad", "--disable-background-networking", "--no-first-run",
                "--allow-file-access-from-files", "--timeout=20000", "--window-size=960,1200",
                "--user-data-dir=" + dir.resolve("chrome"), "--dump-dom", "--screenshot=" + png,
                page.toUri().toASCIIString())
                .redirectOutput(output.toFile()).redirectError(dir.resolve("chrome.log").toFile()).start();
        try {
            Files.writeString(dir.resolve("chrome.pid"), Long.toString(browser.pid()));
            long deadline = System.nanoTime() + Duration.ofSeconds(35).toNanos();
            while (System.nanoTime() < deadline) {
                String dom = Files.readString(output);
                if (dom.stripTrailing().endsWith("</html>") && Files.isRegularFile(png)) {
                    browser.waitFor(2, TimeUnit.SECONDS);
                    return dom;
                }
                Thread.sleep(100);
            }
            throw new AssertionError("Chrome did not write the document and capture: " + Files.readString(dir.resolve("chrome.log")));
        } finally {
            if (browser.isAlive()) {
                List<ProcessHandle> children = browser.descendants().toList();
                browser.destroyForcibly();
                children.forEach(ProcessHandle::destroyForcibly);
            }
        }
    }

    @Test
    void aMissingOrEmptyBaselineIsAnOperationalError(@TempDir Path dir) throws Exception {
        String previous = System.getProperty("visual.baseline");
        try {
            System.setProperty("visual.baseline", dir.resolve("absent").toString());
            assertThrows(IllegalStateException.class, () -> ProfileVisualRegressionTest.approvedSnapshot("01-sample"));
            System.setProperty("visual.baseline", dir.toString());
            assertThrows(IllegalStateException.class, () -> ProfileVisualRegressionTest.approvedSnapshot("01-sample"));
            Files.writeString(dir.resolve("02-other.svg"), "<svg/>");
            assertEquals(null, ProfileVisualRegressionTest.approvedSnapshot("01-sample"));
            assertEquals("<svg/>", ProfileVisualRegressionTest.approvedSnapshot("02-other"));
        } finally {
            if (previous == null) {
                System.clearProperty("visual.baseline");
            } else {
                System.setProperty("visual.baseline", previous);
            }
        }
    }
}
