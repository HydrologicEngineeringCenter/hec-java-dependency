package ktarbet.utility;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Recursive grep over a source tree for a batch of fully-qualified class
 * names, tallying per-file occurrence counts for each class in a single pass
 * over the tree.
 *
 * Matching is package-aware: a bare simple-name occurrence (e.g. {@code Unit})
 * only counts as a hit for a given class (e.g. {@code hec.util.Unit}) if the
 * file is plausibly able to resolve that name to that class — either the file
 * is in the same package, or the fully-qualified name appears in the file
 * (covering both an explicit import and an inline qualified reference). This
 * filters out coincidental same-named-but-unrelated classes; it does not
 * (yet) verify the import is for *this* class vs. a wildcard import of an
 * unrelated package that happens to also work syntactically.
 *
 * Text-vs-binary detection is extension-based, and matching is plain
 * substring (no comment/string-literal awareness yet) — both are deliberately
 * simple starting points; see class-level TODOs below for likely next steps.
 *
 * TODO ideas for later: skip hits inside comments/string literals; detect
 * charset instead of assuming ISO-8859-1; resolve wildcard imports against
 * the actual exported package contents rather than assuming a match.
 */
public class TextSearchUtility {

    private static final Set<String> SKIP_DIRS = Set.of(
            ".git", ".gradle", ".idea", ".vscode", "build", "out", "target", "bin", "node_modules");

    private static final Set<String> BINARY_EXTENSIONS = Set.of(
            "jar", "class", "zip", "exe", "dll", "so", "dylib", "png", "jpg", "jpeg", "gif", "ico", "bmp",
            "pdf", "xlsx", "xls", "doc", "docx", "ppt", "pptx", "bin", "dat", "war", "ear", "7z",
            "gz", "tar", "db", "sqlite", "ttf", "woff", "woff2", "eot", "svg", "psd",
            "dss" /* HEC's binary time-series data format, despite the text-like extension */);

    private static final long MAX_FILE_SIZE_BYTES = 5_000_000L;

    private static final Pattern PACKAGE_DECL = Pattern.compile("(?m)^\\s*package\\s+([\\w.]+)\\s*;");

    /** A search hit: the file it was found in, and how many times in that file. */
    public record Hit(Path file, int count) {}

    private TextSearchUtility() {
    }

    /**
     * Walks {@code root} and, in a single pass over every text file, counts
     * occurrences of each entry in {@code classNames} that are package-aware
     * (see class javadoc).
     *
     * @param classNames fully-qualified class names, e.g. "hec.util.Unit"
     * @return class name -> hits, one entry per class (only files with >=1 qualified match are listed)
     */
    public static Map<String, List<Hit>> search(Path root, Set<String> classNames) throws IOException {
        Map<String, List<Hit>> results = new HashMap<>();
        for (String fqcn : classNames) results.put(fqcn, new ArrayList<>());
        if (classNames.isEmpty() || root == null || !Files.exists(root)) return results;

        Map<String, List<String>> bySimpleName = new HashMap<>();
        for (String fqcn : classNames) {
            bySimpleName.computeIfAbsent(simpleName(fqcn), k -> new ArrayList<>()).add(fqcn);
        }

        StringBuilder regex = new StringBuilder("\\b(");
        boolean first = true;
        for (String simple : bySimpleName.keySet()) {
            if (!first) regex.append('|');
            first = false;
            regex.append(Pattern.quote(simple));
        }
        regex.append(")\\b");
        Pattern combined = Pattern.compile(regex.toString());

        Files.walkFileTree(root, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                Path name = dir.getFileName();
                if (name != null && SKIP_DIRS.contains(name.toString())) return FileVisitResult.SKIP_SUBTREE;
                if (isTestResourcesDir(dir)) return FileVisitResult.SKIP_SUBTREE;
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                if (!isProbablyText(file) || attrs.size() > MAX_FILE_SIZE_BYTES) {
                    return FileVisitResult.CONTINUE;
                }
                String content;
                try {
                    content = Files.readString(file, StandardCharsets.ISO_8859_1);
                } catch (IOException e) {
                    return FileVisitResult.CONTINUE;
                }
                Map<String, Integer> simpleNameHits = new HashMap<>();
                Matcher m = combined.matcher(content);
                while (m.find()) {
                    simpleNameHits.merge(m.group(1), 1, Integer::sum);
                }
                if (simpleNameHits.isEmpty()) return FileVisitResult.CONTINUE;

                String filePackage = extractPackage(content);
                for (var e : simpleNameHits.entrySet()) {
                    for (String fqcn : bySimpleName.get(e.getKey())) {
                        if (isQualified(fqcn, filePackage, content)) {
                            results.get(fqcn).add(new Hit(file, e.getValue()));
                        }
                    }
                }
                return FileVisitResult.CONTINUE;
            }
        });

        return results;
    }

    /**
     * A bare simple-name hit only counts for {@code fqcn} if the file could
     * plausibly resolve that name to it: same package (no import needed), or
     * the fully-qualified name appears in the file (import or inline qualified use).
     */
    private static boolean isQualified(String fqcn, String filePackage, String content) {
        return packageName(fqcn).equals(filePackage) || content.contains(fqcn);
    }

    private static String extractPackage(String content) {
        Matcher m = PACKAGE_DECL.matcher(content);
        return m.find() ? m.group(1) : "";
    }

    private static String packageName(String fqcn) {
        int i = fqcn.lastIndexOf('.');
        return i < 0 ? "" : fqcn.substring(0, i);
    }

    private static String simpleName(String fqcn) {
        int i = fqcn.lastIndexOf('.');
        return i < 0 ? fqcn : fqcn.substring(i + 1);
    }

    /** Matches src/test/resources-style dirs — test fixtures, not source. */
    private static boolean isTestResourcesDir(Path dir) {
        Path name = dir.getFileName();
        Path parent = dir.getParent();
        if (name == null || parent == null) return false;
        Path parentName = parent.getFileName();
        return parentName != null
                && name.toString().equalsIgnoreCase("resources")
                && parentName.toString().equalsIgnoreCase("test");
    }

    private static boolean isProbablyText(Path file) {
        String name = file.getFileName().toString();
        int dot = name.lastIndexOf('.');
        if (dot < 0) return true;
        return !BINARY_EXTENSIONS.contains(name.substring(dot + 1).toLowerCase());
    }
}
