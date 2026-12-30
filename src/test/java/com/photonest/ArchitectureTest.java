package com.photonest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Verifies package layering and ensures core/headless packages remain free of JavaFX dependencies.
 */
class ArchitectureTest {

    private static final Path SOURCE_ROOT = Path.of("src", "main", "java", "com", "photonest");

    private static final List<String> HEADLESS_PACKAGES =
            List.of("core", "engine", "history", "selection", "filter", "io", "tool");

    private static final Map<String, Set<String>> FORBIDDEN_DEPENDENCIES = Map.of(
            "core", Set.of("engine", "history", "selection", "filter", "io", "tool", "session", "ui", "app"),
            "engine", Set.of("io", "tool", "session", "ui", "app"),
            "history", Set.of("io", "tool", "session", "ui", "app"),
            "selection", Set.of("io", "tool", "session", "ui", "app"),
            "filter", Set.of("io", "tool", "session", "ui", "app"),
            "io", Set.of("tool", "engine", "history", "selection", "session", "ui", "app"),
            "tool", Set.of("io", "session", "ui", "app"),
            "session", Set.of("ui", "app"),
            "ui", Set.of("app"));

    private static final Pattern QUALIFIED_PHOTONEST_REF =
            Pattern.compile("\\bcom\\.photonest\\.([a-z]+)\\.[A-Za-z_*]");

    private static final Pattern QUALIFIED_JAVAFX_REF =
            Pattern.compile("\\b(?:javafx|atlantafx)\\.[A-Za-z_*]");

    @Test
    void sourceRootAndPhase0PackagesExist() throws IOException {
        assertTrue(Files.isDirectory(SOURCE_ROOT), "Expected source root at " + SOURCE_ROOT.toAbsolutePath());
        for (String pkg : List.of("core", "history", "filter", "tool", "app")) {
            Path pkgDir = SOURCE_ROOT.resolve(pkg);
            assertTrue(Files.isDirectory(pkgDir), "Expected package directory: " + pkgDir);
            assertFalse(javaFilesIn(pkgDir).isEmpty(), "Expected Java source files in " + pkgDir);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"core", "engine", "history", "selection", "filter", "io", "tool"})
    void headlessPackageHasNoJavaFxImportsOrReferences(String pkg) throws IOException {
        Path pkgDir = SOURCE_ROOT.resolve(pkg);
        if (!Files.isDirectory(pkgDir)) {
            return;
        }
        List<String> violations = new ArrayList<>();
        for (Path file : javaFilesIn(pkgDir)) {
            String stripped = stripCommentsAndLiterals(Files.readString(file, StandardCharsets.UTF_8));
            for (String target : extractImports(stripped)) {
                if (target.startsWith("javafx.") || target.startsWith("atlantafx.")) {
                    violations.add(SOURCE_ROOT.relativize(file) + " -> import " + target);
                }
            }
            Matcher qualified = QUALIFIED_JAVAFX_REF.matcher(stripped);
            while (qualified.find()) {
                violations.add(SOURCE_ROOT.relativize(file) + " -> qualified reference " + qualified.group());
            }
        }
        assertTrue(
                violations.isEmpty(),
                () -> "Forbidden JavaFX dependency in package '" + pkg + "':\n" + String.join("\n", violations));
    }

    @ParameterizedTest
    @ValueSource(strings = {"core", "engine", "history", "selection", "filter", "io", "tool", "session", "ui"})
    void packageRespectsLayeringRules(String pkg) throws IOException {
        Path pkgDir = SOURCE_ROOT.resolve(pkg);
        if (!Files.isDirectory(pkgDir)) {
            return;
        }
        Set<String> forbidden = FORBIDDEN_DEPENDENCIES.get(pkg);
        List<String> violations = new ArrayList<>();
        for (Path file : javaFilesIn(pkgDir)) {
            String stripped = stripCommentsAndLiterals(Files.readString(file, StandardCharsets.UTF_8));
            for (String target : extractImports(stripped)) {
                String importedPkg = photonestSubpackage(target);
                if (importedPkg != null && forbidden.contains(importedPkg)) {
                    violations.add(SOURCE_ROOT.relativize(file) + " -> import " + target);
                }
            }
            Matcher qualified = QUALIFIED_PHOTONEST_REF.matcher(stripped);
            while (qualified.find()) {
                String referencedPkg = qualified.group(1);
                if (forbidden.contains(referencedPkg)) {
                    violations.add(SOURCE_ROOT.relativize(file) + " -> qualified reference " + qualified.group());
                }
            }
        }
        assertTrue(
                violations.isEmpty(),
                () -> "Forbidden layer dependency in package '" + pkg + "':\n" + String.join("\n", violations));
    }

    @Test
    void sessionPackageUsesPropertiesAndConcurrencyOnly() throws IOException {
        Path pkgDir = SOURCE_ROOT.resolve("session");
        if (!Files.isDirectory(pkgDir)) {
            return;
        }
        List<String> violations = new ArrayList<>();
        for (Path file : javaFilesIn(pkgDir)) {
            String stripped = stripCommentsAndLiterals(Files.readString(file, StandardCharsets.UTF_8));
            for (String target : extractImports(stripped)) {
                if (target.startsWith("javafx.scene.")
                        || target.startsWith("javafx.stage.")
                        || target.startsWith("atlantafx.")) {
                    violations.add(SOURCE_ROOT.relativize(file) + " -> import " + target);
                }
            }
            Matcher qualified = QUALIFIED_JAVAFX_REF.matcher(stripped);
            while (qualified.find()) {
                String ref = qualified.group();
                if (ref.startsWith("javafx.scene.")
                        || ref.startsWith("javafx.stage.")
                        || ref.startsWith("atlantafx.")) {
                    violations.add(SOURCE_ROOT.relativize(file) + " -> qualified reference " + ref);
                }
            }
        }
        assertTrue(
                violations.isEmpty(),
                () -> "Session package must not reference JavaFX UI/scene controls:\n" + String.join("\n", violations));
    }

    @Test
    void allHeadlessPackagesAndUiAreCoveredByLayeringRules() {
        Set<String> expected = new java.util.HashSet<>(HEADLESS_PACKAGES);
        expected.add("session");
        expected.add("ui");
        assertEquals(expected, FORBIDDEN_DEPENDENCIES.keySet());
    }

    @Test
    void parserIgnoresCommentsAndLiteralsWhileDetectingRealImports() {
        String sample = """
                package com.photonest.core;
                // import javafx.scene.Node;
                /*
                 * JavaFX mention and fake import:
                 * import javafx.stage.Stage;
                 * import com.photonest.ui.MainWindow;
                 */
                import /* inline comment */ javafx.scene.Scene;
                import static javafx.application.Platform.runLater;
                import com.photonest.ui.MainWindow;
                import static com.photonest.app.App.*;

                /** Runs on the JavaFX Application Thread. */
                class Sample {
                    String text = "import javafx.scene.control.Button;";
                    String block = \"\"\"
                            import javafx.scene.layout.Pane;
                            \"\"\";
                }
                """;
        String stripped = stripCommentsAndLiterals(sample);
        List<String> imports = extractImports(stripped);
        assertEquals(
                List.of(
                        "javafx.scene.Scene",
                        "javafx.application.Platform.runLater",
                        "com.photonest.ui.MainWindow",
                        "com.photonest.app.App.*"),
                imports);
    }

    private static List<Path> javaFilesIn(Path dir) throws IOException {
        try (Stream<Path> walk = Files.walk(dir)) {
            return walk.filter(Files::isRegularFile)
                    .filter(path -> path.getFileName().toString().endsWith(".java"))
                    .sorted()
                    .toList();
        }
    }

    private static String photonestSubpackage(String importTarget) {
        String prefix = "com.photonest.";
        if (!importTarget.startsWith(prefix)) {
            return null;
        }
        String remainder = importTarget.substring(prefix.length());
        int dot = remainder.indexOf('.');
        return dot > 0 ? remainder.substring(0, dot) : null;
    }

    private static List<String> extractImports(String strippedJava) {
        List<String> imports = new ArrayList<>();
        String[] segments = strippedJava.split("[;{}]");
        for (String segment : segments) {
            String normalized = segment.trim().replaceAll("\\s+", " ");
            if (normalized.startsWith("import ")) {
                String target = normalized.substring("import ".length()).trim();
                if (target.startsWith("static ")) {
                    target = target.substring("static ".length()).trim();
                }
                target = target.replaceAll("\\s+", "");
                if (!target.isEmpty()) {
                    imports.add(target);
                }
            }
        }
        return imports;
    }

    /**
     * Strips line comments, block comments, char literals, string literals, and text blocks
     * so import scanning is immune to Javadoc mentions and string constants.
     */
    private static String stripCommentsAndLiterals(String source) {
        StringBuilder out = new StringBuilder(source.length());
        int len = source.length();
        int i = 0;
        while (i < len) {
            char c = source.charAt(i);
            char next = i + 1 < len ? source.charAt(i + 1) : '\0';

            if (c == '/' && next == '/') {
                i += 2;
                while (i < len && source.charAt(i) != '\n' && source.charAt(i) != '\r') {
                    i++;
                }
                continue;
            }
            if (c == '/' && next == '*') {
                i += 2;
                while (i + 1 < len && !(source.charAt(i) == '*' && source.charAt(i + 1) == '/')) {
                    i++;
                }
                i = Math.min(len, i + 2);
                out.append(' ');
                continue;
            }
            if (c == '"' && i + 2 < len && source.charAt(i + 1) == '"' && source.charAt(i + 2) == '"') {
                i += 3;
                while (i < len) {
                    if (source.charAt(i) == '\\') {
                        i += 2;
                        continue;
                    }
                    if (i + 2 < len
                            && source.charAt(i) == '"'
                            && source.charAt(i + 1) == '"'
                            && source.charAt(i + 2) == '"') {
                        i += 3;
                        break;
                    }
                    i++;
                }
                out.append(' ');
                continue;
            }
            if (c == '"') {
                i++;
                while (i < len) {
                    char sc = source.charAt(i);
                    if (sc == '\\') {
                        i += 2;
                        continue;
                    }
                    if (sc == '"' || sc == '\n' || sc == '\r') {
                        i++;
                        break;
                    }
                    i++;
                }
                out.append(' ');
                continue;
            }
            if (c == '\'') {
                i++;
                while (i < len) {
                    char cc = source.charAt(i);
                    if (cc == '\\') {
                        i += 2;
                        continue;
                    }
                    if (cc == '\'' || cc == '\n' || cc == '\r') {
                        i++;
                        break;
                    }
                    i++;
                }
                out.append(' ');
                continue;
            }
            out.append(c);
            i++;
        }
        return out.toString();
    }
}
