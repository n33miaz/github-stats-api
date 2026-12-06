package com.n33miaz.stats;

import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class SourceCheckWorkflowTest {

    @Test
    @SuppressWarnings("unchecked")
    void isOptInWithMinimalPermissions() throws IOException {
        Map<String, Object> workflow;
        try (Reader reader = Files.newBufferedReader(Path.of(".github/workflows/source-check.yml"),
                StandardCharsets.UTF_8)) {
            workflow = new Yaml().load(reader);
        }

        assertThat((Map<String, String>) workflow.get("permissions"))
                .containsExactlyInAnyOrderEntriesOf(Map.of("contents", "read", "issues", "write"));
        Map<String, Map<String, Object>> jobs = (Map<String, Map<String, Object>>) workflow.get("jobs");
        assertThat(jobs).containsOnlyKeys("check");
        assertThat(jobs.get("check")).containsEntry("if", "vars.SOURCE_CHECK_ENABLED == 'true'")
                .doesNotContainKey("permissions");
    }
}
