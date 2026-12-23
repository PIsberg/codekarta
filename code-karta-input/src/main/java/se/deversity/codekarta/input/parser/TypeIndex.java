package se.deversity.codekarta.input.parser;

import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.body.BodyDeclaration;
import com.github.javaparser.ast.body.TypeDeclaration;
import org.jspecify.annotations.Nullable;
import se.deversity.vibetags.annotations.AIArchitecture;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** The types declared in a parse run, by node id and by simple name. What is not in it is external (JDK, third-party). */
@AIArchitecture(belongsTo = "input", cannotReference = {"layout", "render", "cli"})
final class TypeIndex {
    private final Map<String, String> labelsById = new HashMap<>();
    private final Map<String, Set<String>> idsBySimpleName = new HashMap<>();
    private final Map<String, String> packagesById = new HashMap<>();

    static TypeIndex of(Iterable<CompilationUnit> units) {
        TypeIndex index = new TypeIndex();
        for (CompilationUnit cu : units) {
            String packageName = TypeScope.packageOf(cu);
            cu.getTypes().forEach(t -> index.addWithMembers(packageName, null, t));
        }
        return index;
    }

    /** Indexes {@code type} and, recursively, its member types. */
    private void addWithMembers(@Nullable String packageName, @Nullable String outerRelativeName,
                                TypeDeclaration<?> type) {
        String relative = relativeName(outerRelativeName, type);
        String id = ClassDiagramParser.typeId(packageName, relative);
        labelsById.put(id, relative);
        packagesById.put(id, packageName == null ? "" : packageName);
        idsBySimpleName.computeIfAbsent(type.getNameAsString(), k -> new LinkedHashSet<>()).add(id);
        for (TypeDeclaration<?> nested : memberTypes(type)) {
            addWithMembers(packageName, relative, nested);
        }
    }

    boolean contains(String id) {
        return labelsById.containsKey(id);
    }

    /** Display name of a declared type: its name relative to its package. */
    String label(String id) {
        return labelsById.getOrDefault(id, ClassDiagramParser.simpleName(id));
    }

    /** The package a declared type is in, empty for the default package. */
    String packageOf(String id) {
        return packagesById.getOrDefault(id, "");
    }

    /** The only declared type with this simple name, or {@code null} if none or several. */
    @Nullable String unique(String simpleName) {
        Set<String> candidates = idsBySimpleName.getOrDefault(simpleName, Set.of());
        return candidates.size() == 1 ? candidates.iterator().next() : null;
    }

    /** Name of a type relative to its package: {@code Calc} or, nested, {@code Calc.Inner}. */
    static String relativeName(@Nullable String outerRelativeName, TypeDeclaration<?> type) {
        return outerRelativeName == null
                ? type.getNameAsString()
                : outerRelativeName + "." + type.getNameAsString();
    }

    /** Member types of {@code type}: nested classes, interfaces, records and enums. */
    static List<TypeDeclaration<?>> memberTypes(TypeDeclaration<?> type) {
        List<TypeDeclaration<?>> members = new ArrayList<>();
        for (BodyDeclaration<?> member : type.getMembers()) {
            if (member instanceof TypeDeclaration<?> nested) {
                members.add(nested);
            }
        }
        return members;
    }
}
