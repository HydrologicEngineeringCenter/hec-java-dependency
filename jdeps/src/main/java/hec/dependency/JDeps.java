package hec.dependency;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.spi.ToolProvider;

/**
 * A Java wrapper for the jdeps tool. Uses the in-process ToolProvider API
 * (java.util.spi.ToolProvider, public since JDK 9) instead of spawning a
 * subprocess — this avoids the Windows ~32K command-line length limit when
 * classpaths and jar lists get large.
 */
public class JDeps {

    /**
     * Represents a dependency between two classes.
     *
     * @param dependentItem  The class that has a dependency.
     * @param dependencyItem The class that is being depended on.
     * @param location       Where the dependency lives (jar name or module name).
     */
    public record PackageDependency(
            String dependentItem,
            String dependencyItem,
            String location
    ) {}

    private static final ToolProvider JDEPS = ToolProvider.findFirst("jdeps")
            .orElseThrow(() -> new IllegalStateException(
                    "jdeps tool not available — run on a JDK (not a JRE)."));

    private final String classPath;
    private final String[] jarPath;

    public JDeps(String classPath, String[] jarPath) {
        if (classPath == null || classPath.trim().isEmpty()) {
            throw new IllegalArgumentException("Class path cannot be null or empty.");
        }
        if (jarPath == null || jarPath.length == 0) {
            throw new IllegalArgumentException("JAR path cannot be null or empty.");
        }
        this.classPath = classPath;
        this.jarPath = jarPath;
    }

    /**
     * Runs jdeps in-process and parses its output into a list of class dependencies.
     */
    public List<PackageDependency> run() throws IOException {
        // ToolProvider.run() does not shell-expand classpath wildcards (dir\*)
        // the way the CLI does — we have to expand them ourselves before passing
        // to jdeps, otherwise jdeps treats the literal "*" as a Path and throws
        // InvalidPathException.
        String expandedCp = expandClassPathWildcards(classPath);
        System.err.println("jdeps: -cp has " + expandedCp.split(java.io.File.pathSeparator, -1).length
                + " entries; scanning " + jarPath.length + " jars (one at a time)");

        // Run jdeps once per jar so a single malformed jar (bad module-info,
        // duplicate package across modules, etc.) doesn't abort the whole batch.
        List<PackageDependency> dependencies = new ArrayList<>();
        int failures = 0;
        for (String jar : jarPath) {
            try {
                dependencies.addAll(runOne(expandedCp, jar));
            } catch (RuntimeException ex) {
                failures++;
                System.err.println("  [skip] " + jar + " — " + ex.getClass().getSimpleName()
                        + ": " + ex.getMessage());
            }
        }
        if (failures > 0) {
            System.err.println("  [WARN] " + failures + " jar(s) skipped due to jdeps errors");
        }
        return dependencies;
    }

    private List<PackageDependency> runOne(String expandedCp, String jar) throws IOException {
        List<String> args = new ArrayList<>();
        args.add("--multi-release");
        args.add("11");
        args.add("--ignore-missing-deps");
        args.add("-verbose:class");
        args.add("-cp");
        args.add(expandedCp);
        args.add(jar);

        ByteArrayOutputStream outBuf = new ByteArrayOutputStream();
        ByteArrayOutputStream errBuf = new ByteArrayOutputStream();
        int rc;
        try (PrintStream out = new PrintStream(outBuf, true, StandardCharsets.UTF_8);
             PrintStream err = new PrintStream(errBuf, true, StandardCharsets.UTF_8)) {
            rc = JDEPS.run(out, err, args.toArray(new String[0]));
        }
        if (rc != 0) {
            String errStr = errBuf.toString(StandardCharsets.UTF_8);
            // jdeps often exits non-zero with useful output; show err only on failure.
            if (!errStr.isBlank()) System.err.println(errStr.trim());
        }

        List<PackageDependency> dependencies = new ArrayList<>();
        String outStr = outBuf.toString(StandardCharsets.UTF_8);
        for (String line : outStr.split("\\R")) {
            /* example output:
   hec.dssgui.AbstractGridInfoTab  -> hec.heclib.grid.GridData          hec-monolith-7.0.4.jar
   hec.dssgui.AbstractGridInfoTab  -> java.awt.LayoutManager             java.desktop
            */
            if (line.startsWith("Warning:") || !line.startsWith(" ")) {
                continue;
            }
            String[] parts = line.trim().split("->");
            if (parts.length > 1) {
                String dependent = parts[0].trim();
                String dependencyPart = parts[1].trim();
                int idx = dependencyPart.indexOf(' ');
                if (idx > 0) {
                    String dependency = dependencyPart.substring(0, idx);
                    String location = dependencyPart.substring(idx).trim();
                    dependencies.add(new PackageDependency(dependent, dependency, location));
                }
            }
        }
        return dependencies;
    }

    /**
     * Expands Java-style classpath wildcards (entries ending in \* or /*)
     * into the explicit list of *.jar / *.JAR files in that directory.
     * Non-wildcard entries pass through unchanged. Mirrors what the java/jdeps
     * launchers do internally when invoked from a shell.
     */
    static String expandClassPathWildcards(String cp) throws IOException {
        if (cp == null || cp.isEmpty()) return cp;
        String sep = java.io.File.pathSeparator;
        List<String> out = new ArrayList<>();
        for (String entry : cp.split(sep, -1)) {
            String e = entry.trim();
            if (e.isEmpty()) continue;
            boolean wild = e.endsWith("\\*") || e.endsWith("/*");
            if (!wild) {
                out.add(e);
                continue;
            }
            Path dir = Path.of(e.substring(0, e.length() - 2));
            if (!Files.isDirectory(dir)) continue;
            try (DirectoryStream<Path> stream = Files.newDirectoryStream(dir, "*.{jar,JAR}")) {
                for (Path p : stream) out.add(p.toString());
            }
        }
        return String.join(sep, out);
    }
}
