package hec.dependency;

import java.io.IOException;
import java.nio.file.*;
import java.util.ArrayList;
import java.util.List;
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
 * CSV columns: Application, Dir, JarOfInterest, filter, classpath1, jars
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

        for (Row row : inputTable) {
            String application = row.getString("Application").trim();
            String dir = row.getString("Dir").trim();
            String jarOfInterest = row.getString("JarOfInterest").trim();
            String filter = row.getString("filter").trim();
            String classpath = row.getString("classpath1").trim();
            String jarsSpec = row.getString("jars").trim();

            // Skip incomplete rows
            if (application.isEmpty() || dir.isEmpty() || jarOfInterest.isEmpty()) {
                if (!application.isEmpty())
                    System.out.println("Skipping incomplete row: " + application);
                continue;
            }

            // Resolve reference jar by searching Dir for JarOfInterest pattern
            String refJar = findJar(dir, jarOfInterest);
            if (refJar == null) {
                System.err.println("Could not find reference jar " + jarOfInterest + " in " + dir);
                continue;
            }

            // Resolve jars to analyze (space-separated, may contain globs)
            String[] jars = resolveJars(jarsSpec);
            if (jars.length == 0) {
                System.err.println("No jars to analyze for " + application);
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
            System.out.println("Dependency analysis complete. Output saved to " + outputCsvPath);
        } else {
            System.out.println("No valid entries found in " + inputCsvPath);
        }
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
