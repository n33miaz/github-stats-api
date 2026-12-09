package com.n33miaz.stats;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

class NoConsoleLoggingTest {

    private static final Path SOURCE_ROOT = Path.of("src/main/java");
    private static final List<String> CONSOLE_CALLS = List.of("System.out", "System.err", "printStackTrace(");

    @Test
    void mainSourcesLogThroughSlf4j() throws IOException {
        assertThat(SOURCE_ROOT).as("main source root").isDirectory();

        List<String> offenders;
        try (Stream<Path> files = Files.walk(SOURCE_ROOT)) {
            offenders = files.filter(Files::isRegularFile)
                    .filter(path -> path.getFileName().toString().endsWith(".java"))
                    .filter(NoConsoleLoggingTest::writesToConsole)
                    .map(path -> SOURCE_ROOT.relativize(path).toString())
                    .sorted()
                    .toList();
        }

        assertThat(offenders)
                .as("files under src/main/java still writing to the console; use SLF4J instead")
                .isEmpty();
    }

    private static boolean writesToConsole(Path file) {
        String source;
        try {
            source = Files.readString(file, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return CONSOLE_CALLS.stream().anyMatch(source::contains);
    }
}
