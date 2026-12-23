package se.deversity.codekarta.input.parser;

import se.deversity.vibetags.annotations.AIArchitecture;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.logging.Logger;

/**
 * The public types of each {@code java.*} and {@code javax.*} package of Java SE, by simple name.
 *
 * <p>The single-file parsers have no symbol solver, so this is how they know that
 * {@code import java.util.*;} brings in {@code Properties}. The list is the committed resource
 * {@code jdk-types.txt}, not the running JDK's own, so that a diagram does not depend on the JDK it
 * is drawn with. It holds the types of several JDK versions together, since the source can be
 * written for any of them. {@code scripts/JdkTypes.java} generates it.
 */
@AIArchitecture(belongsTo = "input", cannotReference = {"layout", "render", "cli"})
final class JdkTypes {

    private static final Logger log = Logger.getLogger(JdkTypes.class.getName());
    private static final Map<String, Set<String>> BY_PACKAGE = load();

    private JdkTypes() {
    }

    /** The types of {@code packageName}; empty for a package that is not the JDK's. */
    static Set<String> in(String packageName) {
        return BY_PACKAGE.getOrDefault(packageName, Set.of());
    }

    /** The types {@code import module moduleName;} brings in; empty for a module that is not the JDK's. */
    static Set<String> inModule(String moduleName) {
        Set<String> types = new HashSet<>();
        in("module " + moduleName).forEach(packageName -> types.addAll(in(packageName)));
        return types;
    }

    /**
     * One package per line, {@code java.util: AbstractCollection AbstractList ...}, and one module
     * per line with the packages importing it brings in, {@code module java.sql: java.sql ...}.
     */
    private static Map<String, Set<String>> load() {
        Map<String, Set<String>> types = new HashMap<>();
        try (InputStream in = JdkTypes.class.getResourceAsStream("jdk-types.txt")) {
            if (in == null) {
                throw new IOException("not on the classpath");
            }
            BufferedReader lines = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            for (String line = lines.readLine(); line != null; line = lines.readLine()) {
                int colon = line.indexOf(": ");
                if (colon > 0) {
                    types.put(line.substring(0, colon), Set.of(line.substring(colon + 2).split(" ")));
                }
            }
        } catch (IOException e) {
            log.warning("Cannot read jdk-types.txt, JDK types may be drawn as participants: " + e.getMessage());
        }
        return types;
    }
}
