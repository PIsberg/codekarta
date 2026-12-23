import java.lang.module.ModuleFinder;
import java.lang.module.ModuleReference;
import java.lang.reflect.Modifier;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.SortedMap;
import java.util.SortedSet;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Collectors;

/**
 * Adds this JDK's part to code-karta-input's jdk-types.txt: the public top-level types of every exported
 * java.* and javax.* package, one package per line, and the packages {@code import module} brings in for
 * each module, one module per line. It only adds, since source written for an older JDK is drawn too, so
 * run it once with each JDK the list should cover. The committed list covers 21, 25 and 27.
 *
 * <pre>java --add-modules ALL-SYSTEM scripts/JdkTypes.java code-karta-input/src/main/resources/se/deversity/codekarta/input/parser/jdk-types.txt</pre>
 */
public class JdkTypes {
    public static void main(String[] args) throws Exception {
        Path list = Path.of(args[0]);
        SortedMap<String, SortedSet<String>> lines = new TreeMap<>();
        for (String line : Files.readAllLines(list)) {
            int colon = line.indexOf(": ");
            add(lines, line.substring(0, colon), List.of(line.substring(colon + 2).split(" ")));
        }
        for (ModuleReference module : ModuleFinder.ofSystem().findAll()) {
            String moduleName = module.descriptor().name();
            if (!moduleName.startsWith("java.")) continue;
            add(lines, "module " + moduleName, importedPackages(moduleName));
            var exported = exports(moduleName);
            try (var reader = module.open(); var names = reader.list()) {
                for (String name : (Iterable<String>) names::iterator) {
                    if (!name.endsWith(".class") || name.contains("$") || name.endsWith("-info.class")) continue;
                    String type = name.substring(0, name.length() - 6).replace('/', '.');
                    int dot = type.lastIndexOf('.');
                    if (dot < 0 || !exported.contains(type.substring(0, dot))) continue;
                    if (Modifier.isPublic(Class.forName(type, false, ClassLoader.getPlatformClassLoader()).getModifiers())) {
                        add(lines, type.substring(0, dot), List.of(type.substring(dot + 1)));
                    }
                }
            }
        }
        Files.writeString(list, lines.entrySet().stream()
                .map(e -> e.getKey() + ": " + String.join(" ", e.getValue()) + "\n").collect(Collectors.joining()));
    }

    private static void add(SortedMap<String, SortedSet<String>> lines, String key, Iterable<String> values) {
        values.forEach(value -> lines.computeIfAbsent(key, k -> new TreeSet<>()).add(value));
    }

    /** The java.* and javax.* packages the module exports to everyone. */
    private static List<String> exports(String module) {
        return ModuleFinder.ofSystem().find(module).orElseThrow().descriptor().exports().stream()
                .filter(e -> !e.isQualified()).map(e -> e.source()).filter(p -> p.startsWith("java")).toList();
    }

    /** What {@code import module} imports: the module's own packages, and those of every module it requires transitively. */
    private static SortedSet<String> importedPackages(String module) {
        SortedSet<String> packages = new TreeSet<>(exports(module));
        ModuleFinder.ofSystem().find(module).orElseThrow().descriptor().requires().stream()
                .filter(r -> r.modifiers().contains(java.lang.module.ModuleDescriptor.Requires.Modifier.TRANSITIVE))
                .filter(r -> r.name().startsWith("java."))
                .forEach(r -> packages.addAll(importedPackages(r.name())));
        return packages;
    }
}
