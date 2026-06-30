package hec.dependency;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import tech.tablesaw.api.IntColumn;
import tech.tablesaw.api.Row;
import tech.tablesaw.api.StringColumn;
import tech.tablesaw.api.Table;
import tech.tablesaw.selection.Selection;

import ktarbet.utility.JarUtility;
import ktarbet.utility.TextSearchUtility;

public class DependencyHunter {

    private static final String CLASSNAME = "ClassName";
    private static final String SIZE = "Size";
    private static final String JARS = "Jars";

    private final String resultsFileName;
    private final Set<String> monolithClasses;
    Table dataTable;

    /**
     * Builds the canonical monolith class set from referenceJar. Every class in
     * referenceJar (excluding inner/anonymous classes) becomes a row in the
     * results table; per-application columns are added later via addReferences.
     */
    public DependencyHunter(String referenceJar, String resultsFile) throws IOException {
        this.resultsFileName = resultsFile;
        Path resultsPath = Paths.get(resultsFile);

        String refJarName = Paths.get(referenceJar).getFileName().toString();
        this.monolithClasses = new HashSet<>();

        if (Files.exists(resultsPath)) {
            System.out.println("Loading existing results from " + resultsFile);
            dataTable = Table.read().csv(resultsFile);
            StringColumn names = dataTable.stringColumn(CLASSNAME);
            for (int i = 0; i < names.size(); i++) monolithClasses.add(names.get(i));
        } else {
            dataTable = Table.create(refJarName);
            dataTable.addColumns(StringColumn.create(CLASSNAME));
            dataTable.addColumns(IntColumn.create(SIZE));
            dataTable.addColumns(StringColumn.create(JARS));

            var classSizes = JarUtility.getClassSizes(referenceJar);
            for (var entry : classSizes.entrySet()) {
                String c = entry.getKey();
                if (c.contains("$")) continue;
                monolithClasses.add(c);
                Row r = dataTable.appendRow();
                r.setString(CLASSNAME, c);
                r.setInt(SIZE, entry.getValue().intValue());
                r.setString(JARS, refJarName);
            }
            System.out.println("Reference: " + refJarName + " — " + monolithClasses.size() + " classes");
        }
    }

    public void saveAsCsv() {
        List<String> columnNames = dataTable.columnNames();
        int jarsIndex = columnNames.indexOf(JARS);
        if (jarsIndex >= 0 && jarsIndex < columnNames.size() - 1) {
            List<String> sortCols = columnNames.subList(jarsIndex + 1, columnNames.size());
            for (String colName : sortCols) {
                IntColumn col = dataTable.intColumn(colName);
                for (int r = 0; r < col.size(); r++) {
                    if (col.isMissing(r)) col.set(r, 0);
                }
            }
            String[] descending = sortCols.stream().map(c -> "-" + c).toArray(String[]::new);
            dataTable.sortOn(descending).write().csv(resultsFileName);
        } else {
            dataTable.write().csv(resultsFileName);
        }
    }

    /**
     * Writes a CSV listing classes used by exactly one application, plus a
     * 'text-search' sanity-check column: package-aware source-tree hits for
     * the class outside both the owning app's SourceCode dir(s) and the
     * excluded dirs (matches there are expected and not counted as off-target —
     * e.g. the monolith's own source repo, where every class is naturally
     * defined, and the legacy shared-dev repo).
     *
     * @param filename          output CSV path
     * @param appSourceDirs     Application name -> its SourceCode dir(s), from input.csv
     * @param codeStudyRoot     root to grep (e.g. C:\project\code-study); skipped if null/missing
     * @param excludedDirNames  directory names whose hits don't count as off-target (e.g. "hecjavadev", "hec-monolith")
     */
    public void saveUniqueByApp(String filename, Map<String, List<Path>> appSourceDirs,
                                 Path codeStudyRoot, Set<String> excludedDirNames) {
        List<String> columnNames = dataTable.columnNames();
        int jarsIndex = columnNames.indexOf(JARS);
        if (jarsIndex < 0 || jarsIndex >= columnNames.size() - 1) {
            System.out.println("No application columns found; skipping " + filename);
            return;
        }
        List<String> appCols = columnNames.subList(jarsIndex + 1, columnNames.size());

        StringColumn classNameCol = dataTable.stringColumn(CLASSNAME);
        StringColumn jarsCol = dataTable.stringColumn(JARS);

        record Candidate(String app, String className, String jars, int count) {}
        List<Candidate> candidates = new ArrayList<>();
        Set<String> classNames = new HashSet<>();

        for (int r = 0; r < dataTable.rowCount(); r++) {
            String onlyApp = null;
            int onlyCount = 0;
            int nonzeroApps = 0;
            for (String app : appCols) {
                IntColumn c = dataTable.intColumn(app);
                int v = c.isMissing(r) ? 0 : c.get(r);
                if (v > 0) {
                    nonzeroApps++;
                    if (nonzeroApps > 1) break;
                    onlyApp = app;
                    onlyCount = v;
                }
            }
            if (nonzeroApps == 1) {
                String className = classNameCol.get(r);
                candidates.add(new Candidate(onlyApp, className, jarsCol.get(r), onlyCount));
                classNames.add(className);
            }
        }

        Map<String, List<TextSearchUtility.Hit>> hits;
        try {
            hits = TextSearchUtility.search(codeStudyRoot, classNames);
        } catch (IOException e) {
            System.out.println("[WARN] text-search scan of " + codeStudyRoot + " failed: " + e.getMessage());
            hits = Map.of();
        }

        Table out = Table.create("unique-by-app");
        out.addColumns(StringColumn.create("Application"));
        out.addColumns(StringColumn.create(CLASSNAME));
        out.addColumns(StringColumn.create(JARS));
        out.addColumns(IntColumn.create("Count"));
        out.addColumns(IntColumn.create("text-search"));

        for (Candidate cand : candidates) {
            List<TextSearchUtility.Hit> classHits = hits.getOrDefault(cand.className(), List.of());
            int offTarget = countOffTarget(classHits, appSourceDirs.get(cand.app()), excludedDirNames);

            Row nr = out.appendRow();
            nr.setString("Application", cand.app());
            nr.setString(CLASSNAME, cand.className());
            nr.setString(JARS, cand.jars());
            nr.setInt("Count", cand.count());
            nr.setInt("text-search", offTarget);
        }

        out.sortOn("Application", "-Count").write().csv(filename);
        System.out.println("Wrote " + out.rowCount() + " unique-by-app rows to " + filename);
    }

    /**
     * Sums hit counts that fall outside both the app's own SourceCode dir(s)
     * and the excluded dirs — i.e. hits that don't have an obvious explanation.
     */
    private static int countOffTarget(List<TextSearchUtility.Hit> classHits, List<Path> ownSourceDirs,
                                       Set<String> excludedDirNames) {
        int total = 0;
        for (TextSearchUtility.Hit hit : classHits) {
            Path file = hit.file();
            if (ownSourceDirs != null && ownSourceDirs.stream().anyMatch(file::startsWith)) continue;
            if (excludedDirNames != null && containsDirNamed(file, excludedDirNames)) continue;
            total += hit.count();
        }
        return total;
    }

    private static boolean containsDirNamed(Path file, Set<String> dirNames) {
        for (Path segment : file) {
            for (String dirName : dirNames) {
                if (segment.toString().equalsIgnoreCase(dirName)) return true;
            }
        }
        return false;
    }

    /**
     * Strips $InnerClass suffix from a fully-qualified class name so it can
     * be compared against the monolith class set (which holds outer-class
     * names only — inner classes were filtered when the set was built).
     */
    private static String stripInner(String fqn) {
        int i = fqn.indexOf('$');
        return i < 0 ? fqn : fqn.substring(0, i);
    }

    /**
     * Runs jdeps for one application and increments per-class hit counts.
     * Filtering is by classname membership in the canonical monolith set —
     * version- and rename-agnostic. Returns # of references kept (for diagnostics).
     */
    protected int addReferences(String classPath, String resultsColumn, String[] jarToAnalyze) {
        if (!dataTable.columnNames().contains(resultsColumn)) {
            dataTable.addColumns(IntColumn.create(resultsColumn, new int[dataTable.rowCount()]));
        }

        int kept = 0;
        try {
            JDeps jdepsAnalyzer = new JDeps(classPath, jarToAnalyze);
            List<JDeps.PackageDependency> dependencies = jdepsAnalyzer.run();

            if (dependencies.isEmpty()) {
                System.out.println("  [WARN] jdeps returned no dependencies for " + resultsColumn);
                return 0;
            }

            IntColumn col = dataTable.intColumn(resultsColumn);
            for (JDeps.PackageDependency dep : dependencies) {
                String depClass = dep.dependencyItem();
                if (depClass.contains("$")) continue;
                if (!monolithClasses.contains(depClass)) continue;
                // Skip monolith-internal references: if the calling class is
                // itself a monolith class (in the canonical jar, in a bundled
                // older monolith, or in a precursor like dssgui that was
                // absorbed), this is monolith-to-monolith wiring, not app usage.
                String callerClass = stripInner(dep.dependentItem());
                if (monolithClasses.contains(callerClass)) continue;

                Selection selection = dataTable.stringColumn(CLASSNAME).isEqualTo(depClass);
                if (selection.isEmpty()) continue; // shouldn't happen; set is the table's row keys

                int rowIndex = selection.get(0);
                int currentVal = col.isMissing(rowIndex) ? 0 : col.get(rowIndex);
                col.set(rowIndex, currentVal + 1);
                kept++;
            }
        } catch (IOException e) {
            System.err.println("\n[ERROR] I/O error running jdeps for " + resultsColumn + ": " + e.getMessage());
        }
        return kept;
    }
}
