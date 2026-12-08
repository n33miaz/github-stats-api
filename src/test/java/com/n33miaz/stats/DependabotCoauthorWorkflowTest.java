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
        Assumptions.assumeTrue(git(dir, "--version") == 0, "git not available");
        git(dir, "init", "-q", "-b", "main");
        git(dir, "config", "user.name", "t");
        git(dir, "config", "user.email", "t@t");
        git(dir, "config", "core.autocrlf", "false");
        Files.writeString(dir.resolve("a.txt"), "a\n");
        Files.writeString(dir.resolve(".gitattributes"), "*.cmd text eol=crlf\n");
        git(dir, "add", ".");
        git(dir, "commit", "-q", "-m", "base");
        git(dir, "checkout", "-q", "-b", "dependabot/x");
        // A blob that keeps CRLF, as Dependabot committed mvnw.cmd.
        Files.write(dir.resolve("mvnw.cmd"), "@REM x\r\n@echo off\r\n".getBytes(StandardCharsets.UTF_8));
        git(dir, "-c", "core.autocrlf=false", "add", "--renormalize", ".");
        git(dir, "update-index", "--add", "--cacheinfo", "100644,"
                + hashRaw(dir, "@REM x\r\n@echo off\r\n") + ",mvnw.cmd");
        git(dir, "commit", "-q", "-m", "bump");
        String head = output(dir, "rev-parse", "HEAD");
        git(dir, "rm", "-q", "--cached", "-f", "mvnw.cmd");
        git(dir, "reset", "-q", "--hard", "HEAD");
        Files.delete(dir.resolve("mvnw.cmd"));
        git(dir, "checkout", "-q", "--", "mvnw.cmd");

        assertThat(git(dir, "diff", "--quiet")).as("dirty after checkout (the reported failure)").isEqualTo(1);
        assertThat(git(dir, "rebase", "main")).isNotZero();

        Files.writeString(dir.resolve(".git/info/attributes"), "* -text\n");
        git(dir, "reset", "--hard", "--quiet", head);

        assertThat(git(dir, "diff", "--quiet")).as("clean after the fix").isZero();
        assertThat(git(dir, "rebase", "--committer-date-is-author-date", "main")).isZero();
    }

    private static String hashRaw(Path dir, String content) throws Exception {
        Path tmp = Files.createTempFile(dir.getParent() == null ? dir : dir.resolve(".git"), "blob", ".bin");
        Files.write(tmp, content.getBytes(StandardCharsets.UTF_8));
        return output(dir, "hash-object", "-w", "--no-filters", tmp.toString());
    }

    private static int git(Path dir, String... args) throws IOException, InterruptedException {
        Process p = start(dir, args);
        p.getInputStream().readAllBytes();
        p.waitFor(30, TimeUnit.SECONDS);
        return p.exitValue();
    }

    private static String output(Path dir, String... args) throws IOException, InterruptedException {
        Process p = start(dir, args);
        String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8).trim();
        p.waitFor(30, TimeUnit.SECONDS);
        return out;
    }

    private static Process start(Path dir, String... args) throws IOException {
        List<String> command = new ArrayList<>(List.of("git"));
        command.addAll(List.of(args));
        return new ProcessBuilder(command).directory(dir.toFile()).redirectErrorStream(true).start();
    }
}
