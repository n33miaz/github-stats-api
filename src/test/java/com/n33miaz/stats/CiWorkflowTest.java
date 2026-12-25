package com.n33miaz.stats;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;

class CiWorkflowTest {

    @SuppressWarnings("unchecked")
    private static Map<String, Object> workflow() throws IOException {
        try (Reader reader = Files.newBufferedReader(Path.of(".github/workflows/ci.yml"), StandardCharsets.UTF_8)) {
            return new Yaml().load(reader);
        }
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> buildSteps() throws IOException {
        Map<String, Map<String, Object>> jobs = (Map<String, Map<String, Object>>) workflow().get("jobs");
        return (List<Map<String, Object>>) jobs.get("build").get("steps");
    }

    private static Map<String, Object> step(String name) throws IOException {
        return buildSteps().stream().filter(s -> name.equals(s.get("name"))).findFirst().orElseThrow();
    }

    @Test
    @SuppressWarnings("unchecked")
    void keepsReadOnlyPermissions() throws IOException {
        assertThat((Map<String, String>) workflow().get("permissions"))
                .containsExactlyInAnyOrderEntriesOf(Map.of("contents", "read"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void gatesCiOkOnAnImageBuildThatAlwaysRuns() throws IOException {
        Map<String, Map<String, Object>> jobs = (Map<String, Map<String, Object>>) workflow().get("jobs");
        assertThat((List<String>) jobs.get("ci-ok").get("needs")).contains("image");
        Map<String, Object> image = jobs.get("image");
        assertThat(image).doesNotContainKeys("if", "needs", "continue-on-error");
        assertThat((List<Map<String, Object>>) image.get("steps"))
                .anySatisfy(s -> {
                    assertThat(s.get("run")).isEqualTo("docker build .");
                    assertThat(s).doesNotContainKeys("if", "continue-on-error");
                });
    }

    @Test
    void passesEventDataToScriptsOnlyThroughTheEnvironment() throws IOException {
        for (Map<String, Object> step : buildSteps()) {
            assertThat(String.valueOf(step.getOrDefault("run", ""))).as("run of %s", step.get("name"))
                    .doesNotContain("${{");
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void bindsTheVisualApprovalToTheHeadCommitAndRequiresTheComparator() throws IOException {
        Map<String, Object> compare = step("Compare profile cards with the base branch");
        Map<String, String> env = (Map<String, String>) compare.get("env");
        assertThat(env).containsEntry("HEAD_SHA", "${{ github.event.pull_request.head.sha }}")
                .containsKeys("APPROVAL_PREFIX", "APPROVAL_SHA_LENGTH", "LABELS_JSON")
                .doesNotContainKey("APPROVED");
        String script = Files.readString(Path.of(".github/scripts/compare-profile-cards.sh"), StandardCharsets.UTF_8);
        assertThat(String.valueOf(compare.get("run"))).contains(".github/scripts/compare-profile-cards.sh");
        assertThat(script).contains("set -euo pipefail").doesNotContain("failIfNoSpecifiedTests");
    }

    @Test
    void checksThatEveryBeforeAndAfterPageHasAnImage() throws IOException {
        String render = String.valueOf(step("Render before and after images").get("run"));
        assertThat(render).doesNotContain("|| true")
                .contains("89504e470d0a1a0a");
    }

    @Test
    void visualRenderRequiresADecodedComparisonPage() throws IOException {
        String render = String.valueOf(step("Render before and after images").get("run"));
        assertThat(render).contains("--dump-dom", "data-render-status=\"ready\"", "exit 1");
    }
}
