package ktarbet.utility;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.jar.JarFile;
import java.util.stream.Collectors;
import java.util.zip.ZipEntry;

public class JarUtility {

    /**
     * gets class names, including package prefix from a jar
     *
     * @param jarFilename name of jar file
     * @return list of class names
     * @throws IOException
     */
    public static List<String> getClassNames(String jarFilename) throws IOException {
        try (JarFile jarFile = new JarFile(jarFilename)) {
            return jarFile.stream()
                    .map(ZipEntry::getName)
                    .filter(name -> name.endsWith(".class"))
                    .map(name -> name.replaceFirst("\\.class$", ""))
                    .map(name -> name.replace('/', '.'))
                    .sorted()
                    .collect(Collectors.toList());
        }
    }

    /**
     * Returns a map of class name → uncompressed .class size in bytes,
     * sorted by class name.
     */
    public static Map<String, Long> getClassSizes(String jarFilename) throws IOException {
        Map<String, Long> out = new TreeMap<>();
        try (JarFile jarFile = new JarFile(jarFilename)) {
            jarFile.stream()
                    .filter(e -> e.getName().endsWith(".class"))
                    .forEach(e -> {
                        String fqn = e.getName()
                                .replaceFirst("\\.class$", "")
                                .replace('/', '.');
                        out.put(fqn, e.getSize());
                    });
        }
        return out;
    }

}
