package com.n33miaz.stats.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.fail;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import com.n33miaz.stats.filter.UserRestrictionFilter;

/** Output of every card without colour parameters, compared byte for byte. */
class SvgServiceSnapshotTest {

    private static Locale previous;

    @BeforeAll
    static void fixLocale() {
        previous = Locale.getDefault();
        Locale.setDefault(Locale.US);
    }

    @AfterAll
    static void restoreLocale() {
        Locale.setDefault(previous);
    }

    @ParameterizedTest
    @EnumSource(SampleCard.class)
    void defaultOutputMatchesSnapshot(SampleCard card) throws Exception {
        SvgService service = new SvgService(SampleCard.CLOCK);
        String actual = card.render(service, java.util.Map.of());
        Path file = Path.of("src/test/resources/snapshots/cards", card.name().toLowerCase(Locale.ROOT) + "-default.svg");
        if (!Files.exists(file)) {
            Files.writeString(file, actual, StandardCharsets.UTF_8);
            fail("Snapshot created, run again: " + file);
        }
        assertEquals(Files.readString(file, StandardCharsets.UTF_8), actual);
    }

    @org.junit.jupiter.api.Test
    void accessDeniedCardMatchesSnapshot() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/stats");
        request.addParameter("username", "someone-else");
        MockHttpServletResponse response = new MockHttpServletResponse();
        new UserRestrictionFilter(new com.n33miaz.stats.limit.AllowedUsers("sample-user", "", 10)).doFilter(request, response, new MockFilterChain());
        Path file = Path.of("src/test/resources/snapshots/cards/denied-default.svg");
        String actual = response.getContentAsString(StandardCharsets.UTF_8).replace("\r\n", "\n");
        if (!Files.exists(file)) {
            Files.writeString(file, actual, StandardCharsets.UTF_8);
            fail("Snapshot created, run again: " + file);
        }
        assertEquals(Files.readString(file, StandardCharsets.UTF_8), actual);
    }
}
