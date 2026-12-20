package com.n33miaz.stats.service;

import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** Maps a changed file to a language by its name or extension; unknown files return null. */
final class CodeLanguages {

    private static final Map<String, String> BY_EXTENSION = Map.ofEntries(
            Map.entry("java", "Java"), Map.entry("kt", "Kotlin"), Map.entry("kts", "Kotlin"),
            Map.entry("js", "JavaScript"), Map.entry("mjs", "JavaScript"), Map.entry("cjs", "JavaScript"),
            Map.entry("jsx", "JavaScript"), Map.entry("ts", "TypeScript"), Map.entry("tsx", "TypeScript"),
            Map.entry("py", "Python"), Map.entry("rs", "Rust"), Map.entry("go", "Go"),
            Map.entry("c", "C"), Map.entry("h", "C"), Map.entry("cpp", "C++"), Map.entry("cc", "C++"),
            Map.entry("hpp", "C++"), Map.entry("cs", "C#"), Map.entry("rb", "Ruby"), Map.entry("php", "PHP"),
            Map.entry("swift", "Swift"), Map.entry("dart", "Dart"), Map.entry("lua", "Lua"),
            Map.entry("sh", "Shell"), Map.entry("bash", "Bash"), Map.entry("zsh", "Shell"),
            Map.entry("ps1", "PowerShell"), Map.entry("psm1", "PowerShell"),
            Map.entry("html", "HTML"), Map.entry("htm", "HTML"), Map.entry("css", "CSS"),
            Map.entry("scss", "SCSS"), Map.entry("sass", "SCSS"), Map.entry("vue", "Vue"),
            Map.entry("svelte", "Svelte"), Map.entry("sql", "SQL"), Map.entry("md", "Markdown"),
            Map.entry("yml", "YAML"), Map.entry("yaml", "YAML"), Map.entry("json", "JSON"),
            Map.entry("xml", "XML"), Map.entry("toml", "TOML"));

    private static final Map<String, String> BY_NAME = Map.of("dockerfile", "Dockerfile", "npm-shrinkwrap.json", "Lock");
    private static final Pattern LOCK_FILE = Pattern.compile("(?:^|[._-])lock(?:file)?(?:[._-]|$)");
    /** Data formats lockfiles use; other mapped extensions are source code. */
    private static final Set<String> LOCKFILE_EXTENSIONS = Set.of("json", "yaml", "yml", "toml", "xml");

    private CodeLanguages() {
    }

    static String of(String path) {
        if (path == null || path.isBlank()) {
            return null;
        }
        String file = path.substring(path.lastIndexOf('/') + 1).toLowerCase(Locale.ROOT);
        int dot = file.lastIndexOf('.');
        String extension = dot < 0 ? "" : file.substring(dot + 1);
        // Lockfiles are generated data; a source file named after a lock is still code.
        boolean lockfile = LOCKFILE_EXTENSIONS.contains(extension) && LOCK_FILE.matcher(file).find();
        String language = lockfile ? "Lock" : BY_NAME.get(file);
        if (language == null) {
            language = BY_EXTENSION.get(extension);
        }
        return language == null || WeeklyFocus.REDISTRIBUTE_FULL.contains(language) ? null : language;
    }
}
