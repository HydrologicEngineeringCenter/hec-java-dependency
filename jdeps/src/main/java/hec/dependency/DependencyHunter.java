package hec.dependency;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;

import tech.tablesaw.api.IntColumn;
import tech.tablesaw.api.Row;
import tech.tablesaw.api.StringColumn;
import tech.tablesaw.api.Table;
import tech.tablesaw.selection.Selection;

import ktarbet.utility.JarUtility;

public class DependencyHunter {


    private static final String CLASSNAME = "ClassName";
    private static final String JARS = "Jars";
    private String resultsFileName;
    Table dataTable;
    /**
     * DependencyHunter looks at the referenceJar and finds incoming references
     * @param referenceJar used to create list of classes to study
     */
    public DependencyHunter(String referenceJar, String resultsFile) throws IOException {

        this.resultsFileName = resultsFile;
        Path resultsPath = Paths.get(resultsFile);

        if (Files.exists(resultsPath)) {
            System.out.println("Loading existing results from " + resultsFile);
            dataTable = Table.read().csv(resultsFile);
        } else {
            String refJarName = Paths.get(referenceJar).getFileName().toString();
            dataTable = Table.create(refJarName);
            dataTable.addColumns(StringColumn.create(CLASSNAME));
            dataTable.addColumns(StringColumn.create(JARS));

            var classNames = JarUtility.getClassNames(referenceJar);
            for(var c : classNames) {
                 if (c.contains("$")) continue; // skip inner/anonymous classes
                 Row r = dataTable.appendRow();
                 r.setString(CLASSNAME, c);
                 r.setString(JARS, refJarName);
            }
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

    protected void addReferences(String classPath, String resultsColumn, String[] jarToAnalyze, String filter){

        if (!dataTable.columnNames().contains(resultsColumn)) {
            dataTable.addColumns(IntColumn.create(resultsColumn, new int[dataTable.rowCount()]));
        }

        try {
            JDeps jdepsAnalyzer = new JDeps(classPath, jarToAnalyze);
            List<JDeps.PackageDependency> dependencies = jdepsAnalyzer.run();

            if (dependencies.isEmpty()) {
                System.out.println("No package dependencies were found.");
                return;
            }

            List<JDeps.PackageDependency> filtered = dependencies.stream()
                    .filter(d -> filter.isEmpty() || d.location().contains(filter))
                    .toList();

            for (JDeps.PackageDependency dep : filtered) {

                if (dep.dependencyItem().contains("$")) continue; // skip inner/anonymous classes

                Selection selection = dataTable.stringColumn(CLASSNAME).isEqualTo(dep.dependencyItem());

                if (selection.isEmpty()) {
                    Row r =dataTable.appendRow();
                    r.setString(CLASSNAME,dep.dependencyItem());
                    r.setString(JARS, dep.location());
                    r.setInt(resultsColumn, 1);
                }
                else{
                    int rowIndex = selection.get(0);
                    IntColumn c = dataTable.intColumn(resultsColumn);
                    int currentVal = c.isMissing(rowIndex) ? 0 : c.get(rowIndex);
                    c.set(rowIndex,currentVal+1);
                }

            }

        } catch (IOException e) {
            System.err.println("\n[ERROR] An I/O error occurred while running jdeps: " + e.getMessage());
            System.err.println("Please ensure 'jdeps' is installed and available in your system's PATH.");
        } catch (InterruptedException e) {
            System.err.println("\n[ERROR] The dependency analysis process was interrupted.");
            Thread.currentThread().interrupt(); // Restore the interrupted status
        }
    }
}
