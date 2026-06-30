package ktarbet.utility;

import java.nio.file.Path;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A Java source file's identity: its path, declared package, and raw
 * content. Used to decide whether a bare simple class name appearing in this
 * file could plausibly resolve to a given fully-qualified class name.
 */
public class JavaFile {

    private static final Pattern PACKAGE_DECL = Pattern.compile("(?m)^\\s*package\\s+([\\w.]+)\\s*;");

    private final Path path;
    private final String content;
    private final String packageName;

    public JavaFile(Path path, String content) {
        this.path = path;
        this.content = content;
        this.packageName = extractPackage(content);
    }

    public Path path() {
        return path;
    }

    public String packageName() {
        return packageName;
    }

    /**
     * True if a bare simple-name reference in this file could plausibly
     * resolve to {@code fqcn}: same package (no import needed), or the
     * fully-qualified name appears in the file (covers both an explicit
     * import and an inline qualified reference).
     */
    public boolean canResolve(String fqcn) {
        return packageName.equals(packageOf(fqcn)) || content.contains(fqcn);
    }

    private static String extractPackage(String content) {
        Matcher m = PACKAGE_DECL.matcher(content);
        return m.find() ? m.group(1) : "";
    }

    /** Package portion of a fully-qualified class name (empty if unpackaged). */
    public static String packageOf(String fqcn) {
        int i = fqcn.lastIndexOf('.');
        return i < 0 ? "" : fqcn.substring(0, i);
    }

    /** Last segment of a fully-qualified class name. */
    public static String simpleNameOf(String fqcn) {
        int i = fqcn.lastIndexOf('.');
        return i < 0 ? fqcn : fqcn.substring(i + 1);
    }
}
