package com.n33miaz.stats.visual;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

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
                () -> ProfileVisualRegressionTest.writeDiff("../visual-escape-probe", "", ""));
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
