package com.n33miaz.stats;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

class DependabotCoauthorWorkflowTest {

    private static final Path WORKFLOW = Path.of(".github/workflows/dependabot-coauthor.yml");

    @Test
    void workflowResyncsTheWorkTreeBeforeRebasing() throws IOException {
        String text = Files.readString(WORKFLOW, StandardCharsets.UTF_8).replace("\r\n", "\n");

        int ignoreAttributes = text.indexOf("printf '* -text\\n'");
        int reset = text.indexOf("git reset --hard --quiet \"$HEAD_SHA\"");
        int rebase = text.indexOf("git rebase --committer-date-is-author-date");

        assertThat(ignoreAttributes).isPositive();
        assertThat(reset).isGreaterThan(ignoreAttributes);
        assertThat(rebase).isGreaterThan(reset);
    }

    @Test
    void crlfBlobUnderEolAttributeBlocksRebaseUnlessResynced(@TempDir Path dir) throws Exception {
        Assumptions.assumeTrue(git(dir, "--version").exitCode() == 0, "git not available");
        setup(dir, "init", "-q", "-b", "main");
        setup(dir, "config", "commit.gpgsign", "false");
        setup(dir, "config", "core.hooksPath", ".git/no-hooks");
        setup(dir, "config", "rebase.autoStash", "false");
        setup(dir, "config", "user.name", "t");
        setup(dir, "config", "user.email", "t@t");
        setup(dir, "config", "core.autocrlf", "false");
        Files.writeString(dir.resolve("a.txt"), "a\n");
        Files.writeString(dir.resolve(".gitattributes"), "*.cmd text eol=crlf\n");
        setup(dir, "add", ".");
        setup(dir, "commit", "-q", "-m", "base");
        setup(dir, "checkout", "-q", "-b", "dependabot/x");
        // A blob that keeps CRLF, as Dependabot committed mvnw.cmd.
        Files.write(dir.resolve("mvnw.cmd"), "@REM x\r\n@echo off\r\n".getBytes(StandardCharsets.UTF_8));
        setup(dir, "-c", "core.autocrlf=false", "add", "--renormalize", ".");
        setup(dir, "update-index", "--add", "--cacheinfo", "100644,"
                + hashRaw(dir, "@REM x\r\n@echo off\r\n") + ",mvnw.cmd");
        setup(dir, "commit", "-q", "-m", "bump");
        String head = output(dir, "rev-parse", "HEAD");
        setup(dir, "rm", "-q", "--cached", "-f", "mvnw.cmd");
        setup(dir, "reset", "-q", "--hard", "HEAD");
        Files.delete(dir.resolve("mvnw.cmd"));
        setup(dir, "checkout", "-q", "--", "mvnw.cmd");

        assertThat(git(dir, "diff", "--quiet").exitCode()).as("dirty after checkout (the reported failure)").isEqualTo(1);
        assertThat(git(dir, "rebase", "main").exitCode()).isNotZero();

        Files.writeString(dir.resolve(".git/info/attributes"), "* -text\n");
        setup(dir, "reset", "--hard", "--quiet", head);

        assertThat(git(dir, "diff", "--quiet").exitCode()).as("clean after the fix").isZero();
        assertThat(git(dir, "rebase", "--committer-date-is-author-date", "main").exitCode()).isZero();
    }

    private static String hashRaw(Path dir, String content) throws Exception {
        Path tmp = Files.createTempFile(dir.getParent() == null ? dir : dir.resolve(".git"), "blob", ".bin");
        Files.write(tmp, content.getBytes(StandardCharsets.UTF_8));
        return output(dir, "hash-object", "-w", "--no-filters", tmp.toString());
    }

    private record Result(int exitCode, String output) {
    }

    private static String output(Path dir, String... args) throws IOException, InterruptedException {
        return setup(dir, args).output();
    }

    private static Result setup(Path dir, String... args) throws IOException, InterruptedException {
        Result result = git(dir, args);
        assertThat(result.exitCode())
                .as("fixture command failed: git %s%n%s", String.join(" ", args), result.output())
                .isZero();
        return result;
    }

    private static Result git(Path dir, String... args) throws IOException, InterruptedException {
        List<String> command = new ArrayList<>(List.of("git"));
        command.addAll(List.of(args));
        Path log = Files.createTempFile("git-output", ".log");
        try {
            Process process = new ProcessBuilder(command)
                    .directory(dir.toFile())
                    .redirectErrorStream(true)
                    .redirectOutput(log.toFile())
                    .start();
            if (!process.waitFor(30, TimeUnit.SECONDS)) {
                process.descendants().forEach(ProcessHandle::destroyForcibly);
                process.destroyForcibly().waitFor(5, TimeUnit.SECONDS);
                throw new AssertionError("timed out: " + String.join(" ", command)
                        + System.lineSeparator() + read(log));
            }
            return new Result(process.exitValue(), read(log));
        } finally {
            log.toFile().delete();
        }
    }

    private static String read(Path log) throws IOException {
        return new String(Files.readAllBytes(log), StandardCharsets.UTF_8).trim();
    }
}
