package hec.dependency;

import java.io.IOException;
import java.nio.file.*;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import tech.tablesaw.api.Row;
import tech.tablesaw.api.Table;

/**
 * A program to analyze dependencies, and compare across different java
 * applications.
 * It uses the JDK tool 'jdeps' to mine dependency information.
 * https://docs.oracle.com/en/java/javase/11/tools/jdeps.html
 *
 * Reads application configurations from an input CSV file.
 * CSV columns: Application, vars, JarOfInterest, filter, classpath1, jars
 * vars contains semicolon-separated key=value pairs (e.g. dir=...; MV_MODULES=...).
 * 'dir' is required. Variables can reference earlier ones via {key} syntax.
 * Variable substitution is also applied to classpath1 and jars columns.
 *
 * Usage: Main [input.csv] [output.csv]
 */
public class Main {

    public static void main(String[] args) throws IOException {
        String inputCsvPath = args.length > 0 ? args[0] : "input.csv";
        String outputCsvPath = args.length > 1 ? args[1] : "output.csv";

        // Delete existing output file to start fresh
        Files.deleteIfExists(Path.of(outputCsvPath));

        Table inputTable = Table.read().csv(inputCsvPath);

        DependencyHunter hunter = null;
        List<String> skipped = new ArrayList<>();

        for (Row row : inputTable) {
            String application = row.getString("Application").trim();
            String varsRaw = row.getString("vars").trim();
            String jarOfInterest = row.getString("JarOfInterest").trim();
            String filter = row.getString("filter").trim();
            String classpath = row.getString("classpath1").trim();
            String jarsSpec = row.getString("jars").trim();

            // Parse vars and apply variable substitution
            Map<String, String> vars = parseVars(varsRaw);
            String dir = vars.get("dir");
            classpath = replaceVars(classpath, vars);
            jarsSpec = replaceVars(jarsSpec, vars);

            // Skip incomplete rows
            if (application.isEmpty() || dir == null || dir.isEmpty() || jarOfInterest.isEmpty()) {
                String name = application.isEmpty() ? "(unnamed)" : application;
                skipped.add(name + " — incomplete row (missing Application, dir, or JarOfInterest)");
                System.err.println("SKIP " + name + ": incomplete row");
                continue;
            }

            // Resolve reference jar by searching dir for JarOfInterest pattern
            String refJar = findJar(dir, jarOfInterest);
            if (refJar == null) {
                skipped.add(application + " — reference jar '" + jarOfInterest + "' not found in " + dir);
                System.err.println("SKIP " + application + ": reference jar '" + jarOfInterest + "' not found in " + dir);
                continue;
            }

            // Resolve jars to analyze (space-separated, may contain globs)
            String[] jars = resolveJars(jarsSpec);
            if (jars.length == 0) {
                skipped.add(application + " — no jars matched in: " + jarsSpec);
                System.err.println("SKIP " + application + ": no jars matched in: " + jarsSpec);
                continue;
            }

            // Create hunter on first valid row
            if (hunter == null) {
                hunter = new DependencyHunter(refJar, outputCsvPath);
            }

            System.out.println("Processing: " + application);
            hunter.addReferences(classpath, application, jars, filter);
        }

        if (hunter != null) {
            hunter.saveAsCsv();
            hunter.saveUniqueByApp(uniqueByAppPath(outputCsvPath));
            System.out.println("Dependency analysis complete. Output saved to " + outputCsvPath);
        } else {
            System.out.println("No valid entries found in " + inputCsvPath);
        }

        if (!skipped.isEmpty()) {
            System.out.println();
            System.out.println("WARNING: " + skipped.size() + " row(s) skipped — these applications are MISSING from the output:");
            for (String s : skipped) {
                System.out.println("  - " + s);
            }
        }
    }

    /**
     * Parses semicolon-separated key=value pairs from the vars string.
     * Variables defined earlier are substituted into later values using {key} syntax.
     */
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

    /**
     * Replaces {key} placeholders in text with values from the vars map.
     */
    private static String replaceVars(String text, Map<String, String> vars) {
        for (Map.Entry<String, String> e : vars.entrySet()) {
            text = text.replace("{" + e.getKey() + "}", e.getValue());
        }
        return text;
    }

    /**
     * Searches recursively within dir for a file matching the glob pattern.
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

    /**
     * Returns a sibling path with "-unique-by-app" inserted before the extension.
     * e.g. monolith-study.csv -> monolith-study-unique-by-app.csv
     */
    private static String uniqueByAppPath(String outputCsvPath) {
        int dot = outputCsvPath.lastIndexOf('.');
        if (dot < 0) return outputCsvPath + "-unique-by-app";
        return outputCsvPath.substring(0, dot) + "-unique-by-app" + outputCsvPath.substring(dot);
    }

    /**
     * Splits space-separated jar specs and expands any glob patterns.
     */
    private static String[] resolveJars(String jarsSpec) throws IOException {
        if (jarsSpec.isEmpty()) return new String[0];

        List<String> resolved = new ArrayList<>();
        for (String part : jarsSpec.split("\\s+")) {
            if (part.contains("*")) {
                int lastSep = Math.max(part.lastIndexOf('/'), part.lastIndexOf('\\'));
                Path parent = Path.of(part.substring(0, lastSep));
                String filePattern = part.substring(lastSep + 1);
                if (parent != null && Files.exists(parent)) {
                    try (DirectoryStream<Path> stream = Files.newDirectoryStream(parent, filePattern)) {
                        for (Path p : stream) {
                            resolved.add(p.toString());
                        }
                    }
                }
            } else {
                resolved.add(part);
            }
        }
        return resolved.toArray(new String[0]);
    }
}
