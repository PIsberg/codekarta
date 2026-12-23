package se.deversity.codekarta.input.parser;

import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.ImportDeclaration;
import com.github.javaparser.ast.body.TypeDeclaration;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import se.deversity.vibetags.annotations.AIContext;

@AIContext(
    focus = "SKIP_METHODS is a scoped-call filter only — it applies to receiver.method() calls. Unscoped calls (direct local method invocations) are never filtered because they represent intra-class domain logic. shouldSkipScopedCall() is the single decision point used by all parsers.",
    avoids = "Adding method names that could be legitimate domain operations (e.g. 'process', 'execute', 'run') — only add names that are unambiguously stdlib/infrastructure noise regardless of context."
)
final class SequenceFilterUtil {

    // Method names that produce noise in sequence diagrams: stdlib operations,
    // logging, IO, stream/optional pipelines — never cross-class domain calls.
    static final Set<String> SKIP_METHODS = Set.of(
            // Object
            "toString", "hashCode", "equals", "getClass",
            // Collections
            "add", "addAll", "remove", "removeAll", "removeIf", "clear",
            "contains", "containsKey", "containsValue", "size", "isEmpty",
            "get", "set", "put", "putAll", "putIfAbsent", "getOrDefault",
            "entrySet", "keySet", "values", "iterator", "toArray", "subList",
            "sort", "computeIfAbsent",
            // Stream / pipeline
            "stream", "parallelStream", "filter", "map", "flatMap",
            "mapToInt", "mapToLong", "mapToDouble", "collect", "toList",
            "toSet", "forEach", "forEachOrdered", "reduce", "count",
            "anyMatch", "allMatch", "noneMatch", "findFirst", "findAny",
            "sorted", "distinct", "limit", "skip", "peek", "boxed",
            // Optional
            "orElse", "orElseGet", "orElseThrow", "isPresent", "ifPresent",
            "ifPresentOrElse", "empty", "ofNullable", "of",
            // String operations
            "length", "charAt", "substring", "indexOf", "lastIndexOf",
            "startsWith", "endsWith", "replace", "replaceAll", "replaceFirst",
            "split", "trim", "strip", "stripLeading", "stripTrailing",
            "toLowerCase", "toUpperCase", "valueOf", "format", "join",
            "intern", "matches", "compareTo", "compareToIgnoreCase",
            "equalsIgnoreCase", "concat", "chars", "codePoints",
            // StringBuilder / StringBuffer
            "append", "insert", "delete", "deleteCharAt", "reverse",
            // Logging
            "warning", "info", "fine", "finer", "finest", "severe",
            "config", "log", "isLoggable", "entering", "exiting", "throwing",
            // java.nio.file.Files / Path
            "readString", "writeString", "createDirectories", "createFile",
            "deleteIfExists", "copy", "move", "walk", "list",
            "exists", "isDirectory", "isRegularFile", "isReadable",
            "resolve", "resolveSibling", "toAbsolutePath", "getFileName",
            "getParent", "normalize", "relativize", "toUri", "toFile",
            "toPath",
            // System / runtime
            "println", "print", "printf", "flush", "close", "exit",
            "currentTimeMillis", "nanoTime", "gc", "arraycopy",
            // Math
            "abs", "ceil", "floor", "round", "pow", "sqrt", "min", "max",
            // Comparator / functional
            "compare", "comparing", "thenComparing", "reversed",
            "naturalOrder", "reverseOrder",
            // Throwable / Exception — catch-block noise (e.getMessage(), t.getCause(), …)
            "getMessage", "getLocalizedMessage", "getCause", "getStackTrace",
            "printStackTrace", "fillInStackTrace", "getSuppressed", "addSuppressed",
            // Getter/setter noise for infrastructure objects
            "getLogger", "getName", "getSimpleName", "getCanonicalName"
    );

    /**
     * Returns true when a scoped call should be excluded from sequence diagrams.
     */
    static boolean shouldSkipScopedCall(String methodName) {
        return SKIP_METHODS.contains(methodName);
    }

    private static final Set<String> EXTERNAL_PACKAGE_PREFIXES = Set.of(
            "java.", "javax.", "jdk.", "sun.", "com.sun.");

    /**
     * Simple names that mean a JDK type in {@code cu}. Used by the single-file parsers (which have
     * no symbol resolution) to keep stdlib receivers such as {@code System}, {@code Files} or
     * {@code MemorySegment} out of diagrams.
     *
     * <p>They are the JDK types it imports by name, and those of {@code java.lang} and of every JDK
     * package it imports with a wildcard or JDK module it imports ({@link JdkTypes}). As in Java, a name from the latter
     * gives way to a type the file declares, imports by name or has next to it in its package.
     *
     * <p>An imported type whose qualified name matches {@code customExcludes} counts too. Calls on
     * it carry only its simple name, so {@code --exclude org.lib.*} could not reach it later.
     */
    static Set<String> externalTypeNames(CompilationUnit cu, Path sourceFile, Set<String> customExcludes) {
        Set<String> names = new HashSet<>(JdkTypes.in("java.lang"));
        cu.getImports().stream()
                .filter(imp -> imp.isModule() || imp.isAsterisk() && !imp.isStatic())
                .forEach(imp -> names.addAll(imp.isModule()
                        ? JdkTypes.inModule(imp.getNameAsString()) : JdkTypes.in(imp.getNameAsString())));
        cu.findAll(TypeDeclaration.class).forEach(type -> names.remove(type.getNameAsString()));
        names.removeAll(typesBeside(sourceFile));

        cu.getImports().stream()
                .filter(imp -> !imp.isModule() && (!imp.isAsterisk() || imp.isStatic()))
                .map(ImportDeclaration::getNameAsString)
                .forEach(qualified -> {
                    String name = qualified.substring(qualified.lastIndexOf('.') + 1);
                    if (isInExternalPackage(qualified) || FilterMatcher.matchesAny(qualified, customExcludes)) {
                        names.add(name);
                    } else {
                        names.remove(name);
                    }
                });
        return names;
    }

    /** The types of the source files in the same directory, which share the file's package. */
    private static Set<String> typesBeside(Path sourceFile) {
        Path dir = sourceFile.toAbsolutePath().getParent();
        if (dir == null) {
            return Set.of();
        }
        try (Stream<Path> files = Files.list(dir)) {
            return files.map(file -> String.valueOf(file.getFileName()))
                    .filter(name -> name.endsWith(".java"))
                    .map(name -> name.substring(0, name.length() - ".java".length()))
                    .collect(Collectors.toSet());
        } catch (IOException e) {
            return Set.of(); // the file itself was readable; without its neighbours the JDK name stands
        }
    }

    /**
     * The simple name a receiver of type {@code typeName} is drawn under, or null when it is not a
     * participant: an external type by simple name, one written in full where it is used
     * ({@code java.util.Properties}, which no import announces), or a type nested in one
     * ({@code Map.Entry}). Deciding on the name as written keeps a project's own {@code Date}
     * in the diagram next to a {@code java.util.Date} (issue #313).
     */
    static @Nullable String participantOf(@Nullable String typeName, Set<String> externalTypes) {
        if (typeName == null || isInExternalPackage(typeName)) {
            return null;
        }
        int dot = typeName.indexOf('.');
        String outermost = dot < 0 ? typeName : typeName.substring(0, dot);
        return externalTypes.contains(outermost) ? null : typeName.substring(typeName.lastIndexOf('.') + 1);
    }

    private static boolean isInExternalPackage(String qualifiedName) {
        return EXTERNAL_PACKAGE_PREFIXES.stream().anyMatch(qualifiedName::startsWith);
    }

    private SequenceFilterUtil() {}
}
