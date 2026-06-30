package hec.dependency;

import java.io.IOException;
import java.nio.file.*;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import tech.tablesaw.api.Row;
import tech.tablesaw.api.Table;

/**
 * Analyzes which classes from a canonical hec-monolith jar are referenced by
 * each HEC Java application.
 *
 * Reference jar (the source of the canonical class list) is taken from the
 * row where Application == "DssVue", which tracks the bleeding-edge monolith.
 *
 * Per-app, jdeps scans every jar in the row's `jars` spec; references are
 * kept iff the dependency class name is in the canonical monolith set
 * (version- and rename-agnostic).
 *
 * input.csv columns: Application, vars, JarOfInterest, classpath1, jars
 *   - vars: semicolon-separated key=value pairs, supports {key} substitution.
 *           'dir' is required.
 *   - JarOfInterest: glob to find this app's bundled monolith jar (used for
 *           classpath resolution; the DssVue row's value also defines the
 *           global reference).
 *   - classpath1: jdeps -cp value (supports dir\* wildcards).
 *   - jars: space-separated jar specs to scan; supports * and ** globs.
 *
 * Usage: Main [input.csv] [output.csv]
 */
public class Main {

    private static final String DSSVUE = "DssVue";

    /** Root to grep for the unique-by-app 'text-search' sanity check. */
    private static final String CODE_STUDY_ROOT = "C:\\project\\code-study";
    /**
     * Directory names whose hits are expected and not counted as off-target:
     * the monolith's own source repo (every class is naturally defined there)
     * and the legacy shared-dev repo.
     */
    private static final Set<String> EXCLUDED_DIR_NAMES = Set.of("hecjavadev", "hec-monolith");

    public static void main(String[] args) throws IOException {
        String inputCsvPath = args.length > 0 ? args[0] : "input.csv";
        String outputCsvPath = args.length > 1 ? args[1] : "output.csv";

        Files.deleteIfExists(Path.of(outputCsvPath));

        Table inputTable = Table.read().csv(inputCsvPath);

        String referenceJar = findReferenceJar(inputTable);
        if (referenceJar == null) {
            System.err.println("FATAL: could not resolve reference jar from " + DSSVUE + " row");
            System.exit(1);
        }
        System.out.println("Reference jar: " + referenceJar);

        DependencyHunter hunter = new DependencyHunter(referenceJar, outputCsvPath);
        List<String> skipped = new ArrayList<>();
        List<String> emptyApps = new ArrayList<>();
        Map<String, List<Path>> appSourceDirs = new LinkedHashMap<>();

        boolean hasExcludeColumn = inputTable.columnNames().contains("excludeJars");
        boolean hasSourceCodeColumn = inputTable.columnNames().contains("SourceCode");

        for (Row row : inputTable) {
            String application = row.getString("Application").trim();
            String varsRaw = row.getString("vars").trim();
            String classpath = row.getString("classpath1").trim();
            String jarsSpec = row.getString("jars").trim();
            String excludeSpec = hasExcludeColumn ? row.getString("excludeJars").trim() : "";
            String sourceCodeSpec = hasSourceCodeColumn ? row.getString("SourceCode").trim() : "";

            Map<String, String> vars = parseVars(varsRaw);
            String dir = vars.get("dir");
            classpath = replaceVars(classpath, vars);
            jarsSpec = replaceVars(jarsSpec, vars);
            excludeSpec = replaceVars(excludeSpec, vars);

            if (!application.isEmpty() && !sourceCodeSpec.isEmpty()) {
                appSourceDirs.put(application, parseSourceDirs(sourceCodeSpec));
            }

            if (application.isEmpty() || dir == null || dir.isEmpty()) {
                String name = application.isEmpty() ? "(unnamed)" : application;
                skipped.add(name + " — incomplete row (missing Application or dir)");
                System.err.println("SKIP " + name + ": incomplete row");
                continue;
            }

            String[] allJars = resolveJars(jarsSpec);
            String[] jars = applyExcludes(allJars, excludeSpec);
            int dropped = allJars.length - jars.length;
            if (jars.length == 0) {
                skipped.add(application + " — no jars matched in: " + jarsSpec);
                System.err.println("SKIP " + application + ": no jars matched in: " + jarsSpec);
                continue;
            }

            System.out.println("Processing: " + application + " (" + jars.length + " jars to scan"
                    + (dropped > 0 ? ", " + dropped + " excluded" : "") + ")");
            int kept = hunter.addReferences(classpath, application, jars);
            System.out.println("  " + application + ": " + kept + " monolith references kept");
            if (kept == 0) emptyApps.add(application);
        }

        hunter.saveAsCsv();
        hunter.saveUniqueByApp(uniqueByAppPath(outputCsvPath), appSourceDirs,
                Path.of(CODE_STUDY_ROOT), EXCLUDED_DIR_NAMES);
        System.out.println("Dependency analysis complete. Output saved to " + outputCsvPath);

        if (!emptyApps.isEmpty()) {
            System.out.println();
            System.out.println("WARNING: " + emptyApps.size() + " app(s) produced ZERO monolith references — likely misconfigured:");
            for (String a : emptyApps) System.out.println("  - " + a);
        }
        if (!skipped.isEmpty()) {
            System.out.println();
            System.out.println("WARNING: " + skipped.size() + " row(s) skipped — these applications are MISSING from the output:");
            for (String s : skipped) System.out.println("  - " + s);
        }
    }

    /**
     * Resolves the canonical reference jar from the DssVue row.
     */
    private static String findReferenceJar(Table inputTable) throws IOException {
        for (Row row : inputTable) {
            if (!DSSVUE.equalsIgnoreCase(row.getString("Application").trim())) continue;
            Map<String, String> vars = parseVars(row.getString("vars").trim());
            String dir = vars.get("dir");
            String pattern = row.getString("JarOfInterest").trim();
            if (dir == null || dir.isEmpty() || pattern.isEmpty()) return null;
            return findJar(dir, pattern);
        }
        return null;
    }

    private static Map<String, String> parseVars(String vars) {
        Map<String, String> map = new LinkedHashMap<>();
        if (vars.isEmpty()) return map;
        for (String entry : vars.split(";")) {
            entry = entry.trim();
            if (entry.isEmpty()) continue;
            int eq = entry.indexOf('=');
            if (eq < 0) continue;
            String key = entry.substring(0, eq).trim();
            String value = entry.substring(eq + 1).trim();
            value = replaceVars(value, map);
            map.put(key, value);
        }
        return map;
    }

    private static String replaceVars(String text, Map<String, String> vars) {
        for (Map.Entry<String, String> e : vars.entrySet()) {
            text = text.replace("{" + e.getKey() + "}", e.getValue());
        }
        return text;
    }

    /**
     * Recursively searches dir for the first file whose name matches the glob.
     */
    private static String findJar(String dir, String pattern) throws IOException {
        Path dirPath = Path.of(dir);
        if (!Files.exists(dirPath)) return null;
        PathMatcher matcher = FileSystems.getDefault().getPathMatcher("glob:" + pattern);
        try (Stream<Path> walk = Files.walk(dirPath)) {
            return walk
                    .filter(Files::isRegularFile)
                    .filter(p -> matcher.matches(p.getFileName()))
                    .map(Path::toString)
                    .findFirst()
                    .orElse(null);
        }
    }

    /** Splits the SourceCode column (semicolon-separated dirs) into Paths. */
    private static List<Path> parseSourceDirs(String sourceCodeSpec) {
        return Arrays.stream(sourceCodeSpec.split(";"))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .map(Path::of)
                .collect(Collectors.toList());
    }

    private static String uniqueByAppPath(String outputCsvPath) {
        int dot = outputCsvPath.lastIndexOf('.');
        if (dot < 0) return outputCsvPath + "-unique-by-app";
        return outputCsvPath.substring(0, dot) + "-unique-by-app" + outputCsvPath.substring(dot);
    }

    /**
     * Drops jars matching any token in the per-app excludeJars spec
     * (space-separated). Two flavors of token:
     *   - filename glob (no path separator): e.g. dssgui*.jar — matched
     *     against the jar's filename only. Use for orphaned bundled
     *     libraries an app ships as dead weight (ResSim ships dssgui-*.jar
     *     but never invokes it; DSSVue does NOT exclude dssgui-*.jar
     *     because dssgui is its own primary code).
     *   - directory prefix (contains \ or /): e.g. C:\bin\...\jar\sys\ —
     *     drops every jar whose full path lives under that directory.
     *     Case-insensitive; trailing slash optional.
     */
    private static String[] applyExcludes(String[] jars, String excludeSpec) {
        if (excludeSpec == null || excludeSpec.isBlank()) return jars;
        List<PathMatcher> filenameExcludes = new ArrayList<>();
        List<String> dirExcludes = new ArrayList<>();
        for (String g : excludeSpec.split("\\s+")) {
            if (g.isEmpty()) continue;
            if (g.indexOf('\\') >= 0 || g.indexOf('/') >= 0) {
                String norm = g.replace('\\', '/').toLowerCase();
                if (!norm.endsWith("/")) norm = norm + "/";
                dirExcludes.add(norm);
            } else {
                filenameExcludes.add(FileSystems.getDefault().getPathMatcher("glob:" + g));
            }
        }
        if (filenameExcludes.isEmpty() && dirExcludes.isEmpty()) return jars;
        List<String> kept = new ArrayList<>();
        for (String j : jars) {
            String jNorm = j.replace('\\', '/').toLowerCase();
            boolean drop = dirExcludes.stream().anyMatch(jNorm::startsWith);
            if (!drop) {
                Path name = Path.of(j).getFileName();
                drop = filenameExcludes.stream().anyMatch(m -> m.matches(name));
            }
            if (!drop) kept.add(j);
        }
        return kept.toArray(new String[0]);
    }

    /**
     * Splits space-separated jar specs and expands glob patterns.
     * Supports:
     *   - literal paths: c:\foo\bar.jar
     *   - single-segment glob: c:\foo\*.jar
     *   - recursive glob: c:\foo\**\*.jar  (or c:\foo\** for all files)
     */
    private static String[] resolveJars(String jarsSpec) throws IOException {
        if (jarsSpec.isEmpty()) return new String[0];

        List<String> resolved = new ArrayList<>();
        for (String part : jarsSpec.split("\\s+")) {
            if (part.isEmpty()) continue;
            if (part.contains("**")) {
                expandRecursiveGlob(part, resolved);
            } else if (part.contains("*")) {
                int lastSep = Math.max(part.lastIndexOf('/'), part.lastIndexOf('\\'));
                if (lastSep < 0) {
                    resolved.add(part);
                    continue;
                }
                Path parent = Path.of(part.substring(0, lastSep));
                String filePattern = part.substring(lastSep + 1);
                if (Files.exists(parent)) {
                    try (DirectoryStream<Path> stream = Files.newDirectoryStream(parent, filePattern)) {
                        for (Path p : stream) resolved.add(p.toString());
                    }
                }
            } else {
                resolved.add(part);
            }
        }
        return resolved.toArray(new String[0]);
    }

    /**
     * Expands a glob containing ** to all matching files.
     * Splits the spec at the first ** segment: walks the prefix directory,
     * then matches each file's name against the suffix pattern (filename only).
     * Java's built-in **\/*.jar glob doesn't match top-level files, so we
     * roll our own.
     *
     * Examples:
     *   dir\**\*.jar         → walk dir, keep files matching *.jar
     *   dir\**               → walk dir, keep all files
     *   dir\sub\**\foo*.jar  → walk dir\sub, keep files matching foo*.jar
     */
    private static void expandRecursiveGlob(String spec, List<String> out) throws IOException {
        String normalized = spec.replace('\\', '/');
        int doubleStar = normalized.indexOf("**");
        if (doubleStar < 0) return;

        int prefixEnd = normalized.lastIndexOf('/', doubleStar);
        Path root = Path.of(prefixEnd < 0 ? "." : normalized.substring(0, prefixEnd));
        if (!Files.isDirectory(root)) return;

        // Suffix is everything after the ** segment (and its trailing /); empty means "match anything"
        String afterStars = normalized.substring(doubleStar + 2);
        if (afterStars.startsWith("/")) afterStars = afterStars.substring(1);
        String leafPattern = afterStars.isEmpty() ? "*" : afterStars;

        PathMatcher leafMatcher = FileSystems.getDefault().getPathMatcher("glob:" + leafPattern);
        try (Stream<Path> walk = Files.walk(root)) {
            walk.filter(Files::isRegularFile)
                .filter(p -> leafMatcher.matches(p.getFileName()))
                .forEach(p -> out.add(p.toString()));
        }
    }
}
