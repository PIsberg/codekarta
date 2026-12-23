package se.deversity.codekarta.input.parser;

import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.ImportDeclaration;
import org.jspecify.annotations.Nullable;
import se.deversity.vibetags.annotations.AIArchitecture;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** What a type name written in one compilation unit can refer to: its package and imports. */
@AIArchitecture(belongsTo = "input", cannotReference = {"layout", "render", "cli"})
final class TypeScope {
    final @Nullable String packageName;
    private final Map<String, String> singleTypeImports = new HashMap<>();
    private final List<String> onDemandImports = new ArrayList<>();

    TypeScope(CompilationUnit cu) {
        this.packageName = packageOf(cu);
        for (ImportDeclaration imp : cu.getImports()) {
            if (imp.isStatic() || imp.isModule()) {
                continue;
            }
            String name = imp.getNameAsString();
            if (imp.isAsterisk()) {
                onDemandImports.add(name);
            } else {
                singleTypeImports.put(ClassDiagramParser.simpleName(name), name);
            }
        }
    }

    /**
     * What {@link #resolveWritten} says or, when it settles nothing for a simple name, the only declared
     * type that carries it, since diagrams are drawn from partial source trees too. When several do,
     * no edge beats a wrong one.
     */
    @Nullable String resolve(String typeName, TypeIndex index, List<String> enclosingIds) {
        return resolve(typeName, index, enclosingIds, true);
    }

    /**
     * The node id a type name written in this unit refers to, or {@code null} when it names
     * no type of this parse run or could name several. Java's own precedence: member types
     * of the enclosing types (innermost first), then a single-type import, then the unit's
     * package, then on-demand imports. A dotted name is either qualified ({@code b.Config})
     * or a member-type path ({@code Outer.Inner}) whose head resolves like a simple name.
     */
    @Nullable String resolveWritten(String typeName, TypeIndex index, List<String> enclosingIds) {
        return resolve(typeName, index, enclosingIds, false);
    }

    private @Nullable String resolve(String typeName, TypeIndex index, List<String> enclosingIds, boolean guess) {
        int dot = typeName.indexOf('.');
        if (dot >= 0) {
            if (index.contains(typeName)) {
                return typeName;
            }
            String head = resolve(typeName.substring(0, dot), index, enclosingIds, guess);
            String member = head != null ? head + typeName.substring(dot) : null;
            return member != null && index.contains(member) ? member : null;
        }
        for (String enclosing : enclosingIds) {
            String memberType = enclosing + "." + typeName;
            if (index.contains(memberType)) {
                return memberType;
            }
        }
        String imported = singleTypeImports.get(typeName);
        if (imported != null) {
            return index.contains(imported) ? imported : null;
        }
        String samePackage = ClassDiagramParser.typeId(packageName, typeName);
        if (index.contains(samePackage)) {
            return samePackage;
        }
        String onDemand = null;
        for (String pkg : onDemandImports) {
            String candidate = ClassDiagramParser.typeId(pkg, typeName);
            if (index.contains(candidate)) {
                if (onDemand != null) {
                    return null;
                }
                onDemand = candidate;
            }
        }
        return onDemand == null && guess ? index.unique(typeName) : onDemand;
    }

    static @Nullable String packageOf(CompilationUnit cu) {
        return cu.getPackageDeclaration().map(pd -> pd.getNameAsString()).orElse(null);
    }
}
