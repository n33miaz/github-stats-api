package com.n33miaz.stats.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.ExchangeFunction;
import org.springframework.web.reactive.function.client.WebClient;

import reactor.core.publisher.Mono;

class BadgeServiceIconTest {

    private static final String PREFIX = "data:image/svg+xml;base64,";
    private static final int CAP = 20 * 1024;

    private static final byte[] NO_BODY = new byte[0];

    private final List<String> requested = new CopyOnWriteArrayList<>();

    private BadgeService service(Map<String, byte[]> responses) {
        ExchangeFunction fn = req -> {
            String url = req.url().toString();
            requested.add(url);
            byte[] body = responses.get(url);
            if (body == null) {
                return Mono.just(ClientResponse.create(HttpStatus.NOT_FOUND).build());
            }
            ClientResponse.Builder ok = ClientResponse.create(HttpStatus.OK)
                    .header("Content-Type", MediaType.parseMediaType("image/svg+xml").toString());
            if (body != NO_BODY) {
                ok.body(new String(body, StandardCharsets.UTF_8));
            }
            return Mono.just(ok.build());
        };
        return new BadgeService(WebClient.builder().exchangeFunction(fn));
    }

    private static byte[] svgOfSize(int bytes) {
        StringBuilder sb = new StringBuilder("<svg xmlns=\"http://www.w3.org/2000/svg\"><path d=\"");
        while (sb.length() < bytes - 10) {
            sb.append("M0 0L1 1");
        }
        return sb.append("\"/></svg>").toString().getBytes(StandardCharsets.UTF_8);
    }

    private static int decodedSize(String dataUri) {
        return Base64.getDecoder().decode(dataUri.substring(PREFIX.length())).length;
    }

    private static final String BASE = "https://cdn.jsdelivr.net/gh/devicons/devicon@latest/icons/";

    @Test
    void oversizedIconIsReplacedByTheMonochromeVariant() {
        byte[] big = svgOfSize(150_000);
        byte[] mono = "<svg viewBox=\"0 0 24 24\"><path d=\"M1 1h2\"/></svg>".getBytes(StandardCharsets.UTF_8);
        BadgeService s = service(Map.of(
                BASE + "bigtux/bigtux-original.svg", big,
                "https://cdn.simpleicons.org/bigtux", mono));

        String icon = s.getIconBase64("bigtux").block();

        assertTrue(icon.startsWith(PREFIX));
        assertTrue(decodedSize(icon) <= CAP, "icon must not exceed the cap");
        assertNotEquals(Base64.getEncoder().encodeToString(big), icon.substring(PREFIX.length()));
    }

    @Test
    void neverEmbedsMoreThanTheCapEvenWhenEverySourceIsLarge() {
        byte[] big = svgOfSize(60_000);
        BadgeService s = service(Map.of(
                BASE + "hugeone/hugeone-original.svg", big,
                BASE + "hugeone/hugeone-plain.svg", big,
                "https://cdn.simpleicons.org/hugeone", big));

        String icon = s.getIconBase64("hugeone").block();

        assertTrue(icon.isEmpty() || decodedSize(icon) <= CAP);
    }

    @Test
    void iconUnderTheCapIsKeptAsIs() {
        byte[] ok = svgOfSize(5_000);
        BadgeService s = service(Map.of(BASE + "smallone/smallone-original.svg", ok));

        String icon = s.getIconBase64("smallone").block();

        assertTrue(icon.endsWith(Base64.getEncoder().encodeToString(ok)));
    }

    private static final byte[] MONO = "<svg viewBox=\"0 0 24 24\"><path d=\"M1 1h2\"/></svg>"
            .getBytes(StandardCharsets.UTF_8);
    private static final byte[] PLAIN = "<svg viewBox=\"0 0 128 128\"><path d=\"M3 3h4\"/></svg>"
            .getBytes(StandardCharsets.UTF_8);

    @Test
    void originalAboveTheCodecLimitIsReplacedByTheMonochromeVariant() {
        BadgeService s = service(Map.of(
                BASE + "codectux/codectux-original.svg", svgOfSize(300_000),
                BASE + "codectux/codectux-plain.svg", PLAIN,
                "https://cdn.simpleicons.org/codectux", MONO));

        String icon = s.getIconBase64("codectux").block();

        assertEquals(PREFIX + Base64.getEncoder().encodeToString(MONO), icon);
        assertEquals("https://cdn.simpleicons.org/codectux", requested.get(1));
    }

    @Test
    void emptyResponseFallsThroughToTheNextSource() {
        BadgeService s = service(Map.of(
                BASE + "blanktux/blanktux-original.svg", svgOfSize(60_000),
                BASE + "blanktux/blanktux-plain.svg", PLAIN,
                "https://cdn.simpleicons.org/blanktux", NO_BODY));

        String icon = s.getIconBase64("blanktux").block();

        assertEquals(PREFIX + Base64.getEncoder().encodeToString(PLAIN), icon);
    }

    @Test
    void zeroLengthBodyFallsThroughToTheNextSource() {
        BadgeService s = service(Map.of(
                BASE + "hollowtux/hollowtux-original.svg", svgOfSize(60_000),
                BASE + "hollowtux/hollowtux-plain.svg", PLAIN,
                "https://cdn.simpleicons.org/hollowtux", "".getBytes(StandardCharsets.UTF_8)));

        String icon = s.getIconBase64("hollowtux").block();

        assertEquals(PREFIX + Base64.getEncoder().encodeToString(PLAIN), icon);
    }

    private static String decoded(String dataUri) {
        return new String(Base64.getDecoder().decode(dataUri.substring(PREFIX.length())), StandardCharsets.UTF_8);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "java/ff0000", "x/../../../../../npm/pkg/file.svg?", "..", ".", "x?y", "f#", "%2e%2e%2f", "{x}",
            "a\\b", "a:b", "a&b", "" })
    void unsafeIconNameGetsTheFallbackWithoutNetwork(String name) {
        BadgeService s = service(Map.of());

        String icon = s.getIconBase64(name).block();

        assertTrue(requested.isEmpty(), () -> "unexpected requests: " + requested);
        assertTrue(decoded(icon).contains("stroke=\"#8b949e\""), "must be the fallback icon");
    }

    @Test
    void rejectedNameIsNotCached() {
        String url = BASE + "q?z/q?z-original.svg";
        BadgeService s = service(Map.of(url, svgOfSize(1_000)));

        String first = s.getIconBase64("q?z").block();
        String second = s.getIconBase64("q?z").block();

        assertTrue(requested.isEmpty(), () -> "unexpected requests: " + requested);
        assertEquals(first, second);
        assertTrue(decoded(second).contains("stroke=\"#8b949e\""), "must be the fallback icon");
    }

    @Test
    void nameLengthIsCapped() {
        BadgeService s = service(Map.of());

        s.getIconBase64("a".repeat(65)).block();
        s.getIconBase64("a" + " ".repeat(64)).block();
        assertTrue(requested.isEmpty(), () -> "unexpected requests: " + requested);

        s.getIconBase64("a".repeat(64)).block();
        assertFalse(requested.isEmpty(), "a name at the limit is still looked up");
    }

    @ParameterizedTest
    @CsvSource({
            "java, java",
            "Node.js, nodedotjs",
            "node.js, nodedotjs",
            ".net, dotnet",
            "c++, c++",
            "visual studio, visualstudio",
            "html5, html5",
            "scikit-learn, scikit-learn",
            "a_b, a_b" })
    void ordinaryNamesAreStillLookedUp(String name, String slug) {
        BadgeService s = service(Map.of());

        s.getIconBase64(name).block();

        assertTrue(requested.contains("https://cdn.simpleicons.org/" + slug), () -> "requests: " + requested);
        assertEquals(3, requested.size());
    }

    @ParameterizedTest
    @ValueSource(strings = { "c#", "C#", "c-sharp", "cs", "cdotsharp", "rs", "pwsh", "ps", "gmail", "instagram" })
    void builtInNamesAndAliasesNeedNoNetwork(String name) {
        BadgeService s = service(Map.of());

        String icon = s.getIconBase64(name).block();

        assertTrue(requested.isEmpty(), () -> "unexpected requests: " + requested);
        assertFalse(decoded(icon).contains("stroke=\"#8b949e\""), "must not be the fallback icon");
    }

    @Test
    void newLanguageBadgesRenderWithoutNetwork() {
        BadgeService s = service(Map.of());
        SvgService svg = new SvgService(java.time.Clock.systemDefaultZone());
        for (String name : List.of("csharp", "c#", "rust", "powershell")) {
            String icon = s.getIconBase64(name).block();
            assertTrue(icon.startsWith(PREFIX), name);
            assertTrue(decodedSize(icon) <= CAP, name);
            String body = new String(Base64.getDecoder().decode(icon.substring(PREFIX.length())),
                    StandardCharsets.UTF_8);
            assertTrue(body.contains("<svg"), name);
            assertFalse(body.contains("stroke=\"#8b949e\""), name + " must not be the fallback icon");
            String out = svg.generateStandaloneBadge(name, icon, Map.of(), null);
            assertTrue(out.contains("<image") && out.contains("base64"), name);
        }
        assertTrue(requested.isEmpty(), "built-in icons need no download");
    }

    @Test
    void linuxBadgeNeedsNoNetwork() {
        BadgeService s = service(Map.of());

        String icon = s.getIconBase64("linux").block();

        assertTrue(requested.isEmpty(), () -> "unexpected requests: " + requested);
        assertFalse(decoded(icon).contains("stroke=\"#8b949e\""), "must not be the fallback icon");
    }

    @ParameterizedTest
    @ValueSource(strings = { "csharp", "rust", "powershell", "linux" })
    void bundledIconsStayVisibleOnTheDarkBadge(String name) {
        BadgeService s = service(Map.of());

        String body = decoded(s.getIconBase64(name).block());

        java.util.regex.Matcher fills = java.util.regex.Pattern
                .compile("fill=\"#([0-9a-fA-F]{6}|[0-9a-fA-F]{3})\"").matcher(body);
        boolean visible = false;
        while (fills.find()) {
            String hex = fills.group(1);
            if (hex.length() == 3) {
                hex = hex.replaceAll("(.)", "$1$1");
            }
            int rgb = Integer.parseInt(hex, 16);
            int brightest = Math.max((rgb >> 16) & 0xff, Math.max((rgb >> 8) & 0xff, rgb & 0xff));
            visible |= brightest >= 0x60;
        }
        assertTrue(visible, name + " has no colour that shows on #0d1117");
    }
}
