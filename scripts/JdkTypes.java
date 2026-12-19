import java.lang.module.ModuleFinder;
import java.lang.module.ModuleReference;
import java.lang.reflect.Modifier;
import java.util.Map;
import java.util.SortedMap;
import java.util.SortedSet;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Prints the public top-level types of every exported java.* and javax.* package of the Java SE
 * modules, one package per line, for code-karta-input's jdk-types.txt. The committed list is JDK 21's.
 * From the repository root, with a JDK 21:
 *
 * <pre>java --add-modules ALL-SYSTEM scripts/JdkTypes.java &gt; code-karta-input/src/main/resources/se/deversity/codekarta/input/parser/jdk-types.txt</pre>
 */
public class JdkTypes {
    public static void main(String[] args) throws Exception {
        SortedMap<String, SortedSet<String>> types = new TreeMap<>();
        for (ModuleReference module : ModuleFinder.ofSystem().findAll()) {
            if (!module.descriptor().name().startsWith("java.")) continue;
            var exported = module.descriptor().exports().stream().filter(e -> !e.isQualified()).map(e -> e.source()).toList();
            try (var reader = module.open(); var names = reader.list()) {
                for (String name : (Iterable<String>) names::iterator) {
                    if (!name.endsWith(".class") || name.contains("$") || name.endsWith("-info.class")) continue;
                    String type = name.substring(0, name.length() - 6).replace('/', '.');
                    int dot = type.lastIndexOf('.');
                    if (dot < 0 || !exported.contains(type.substring(0, dot)) || !type.startsWith("java")) continue;
                    if (Modifier.isPublic(Class.forName(type, false, ClassLoader.getPlatformClassLoader()).getModifiers())) {
                        types.computeIfAbsent(type.substring(0, dot), k -> new TreeSet<>()).add(type.substring(dot + 1));
                    }
                }
            }
        }
        for (Map.Entry<String, SortedSet<String>> e : types.entrySet()) {
            System.out.print(e.getKey() + ": " + String.join(" ", e.getValue()) + "\n");
        }
    }
}
