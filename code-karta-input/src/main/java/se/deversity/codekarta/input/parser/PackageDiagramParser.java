package se.deversity.codekarta.input.parser;

import com.github.javaparser.JavaParser;
import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.ImportDeclaration;
import com.github.javaparser.ast.body.TypeDeclaration;
import com.github.javaparser.ast.expr.AnnotationExpr;
import com.github.javaparser.ast.expr.Expression;
import com.github.javaparser.ast.expr.FieldAccessExpr;
import com.github.javaparser.ast.expr.MethodCallExpr;
import com.github.javaparser.ast.expr.NameExpr;
import com.github.javaparser.ast.type.ClassOrInterfaceType;
import org.jspecify.annotations.Nullable;
import se.deversity.codekarta.core.model.Edge;
import se.deversity.codekarta.core.model.EdgeType;
import se.deversity.codekarta.core.model.Graph;
import se.deversity.codekarta.core.model.Group;
import se.deversity.codekarta.core.model.Node;
import se.deversity.codekarta.core.model.NodeType;
import se.deversity.vibetags.annotations.AIArchitecture;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.logging.Logger;

/**
 * Which package uses which: a PACKAGE node for each package that declares a type, and a REQUIRES edge
 * from one to another labelled with how many times its source names a type of the other. Packages that
 * depend on each other, directly or round a longer loop, share a {@link Group}.
 *
 * <p>Uses are read from the code, not the imports, so an unused import is no dependency and a name
 * written in full is one. Only names that the source settles are counted
 * ({@link TypeScope#resolveWritten}): a class diagram may link a name to the one type that carries
 * it, but here that would be a dependency nobody wrote.
 */
@AIArchitecture(belongsTo = "input", cannotReference = {"layout", "render", "cli"})
public class PackageDiagramParser {

    private static final Logger log = Logger.getLogger(PackageDiagramParser.class.getName());

    private static final String DEFAULT_PACKAGE = "(default package)";

    private final Set<String> customExcludes;
    private final boolean includeTests;

    public PackageDiagramParser() {
        this(Set.of(), false);
    }

    /**
     * @param customExcludes {@code --exclude} patterns; a matching package is dropped, and a matching
     *                       type neither counts as a use nor has its own uses counted
     * @param includeTests   {@code true} to read test source sets too; see {@link SourceTree}
     */
    public PackageDiagramParser(Set<String> customExcludes, boolean includeTests) {
        this.customExcludes = ParserSupport.normalizeExcludes(customExcludes);
        this.includeTests = includeTests;
    }

    public Graph parse(Path source) {
        List<CompilationUnit> units = parseUnits(source);
        TypeIndex index = TypeIndex.of(units);
        SortedMap<String, SortedMap<String, Integer>> uses = new TreeMap<>();
        for (CompilationUnit unit : units) {
            try {
                countUses(unit, index, uses);
            } catch (Exception e) {
                log.warning("Failed to process compilation unit: " + e.getMessage());
            }
        }
        return toGraph(uses);
    }

    private List<CompilationUnit> parseUnits(Path source) {
        List<CompilationUnit> units = new ArrayList<>();
        JavaParser parser = ParserSupport.newParser();
        try {
            for (Path file : SourceTree.javaFiles(source, includeTests)) {
                try {
                    units.add(ParserSupport.parse(parser, file, log));
                } catch (Exception e) {
                    log.warning("Failed to parse " + file + ": " + e.getMessage());
                }
            }
        } catch (IOException e) {
            log.warning("Error walking directory " + source + ": " + e.getMessage());
        }
        return units;
    }

    /** Part of a compilation unit still to be read, and the ids of the types around it, innermost first. */
    private record Pending(com.github.javaparser.ast.Node node, List<String> enclosingIds) {}

    /** Adds the uses in {@code unit} to {@code uses}, by its own package and the package used. */
    private void countUses(CompilationUnit unit, TypeIndex index, Map<String, SortedMap<String, Integer>> uses) {
        TypeScope scope = new TypeScope(unit);
        String self = scope.packageName == null ? "" : scope.packageName;
        List<String> used = new ArrayList<>();
        boolean declares = false;
        // A stack of its own rather than recursion: an expression can nest thousands deep.
        Deque<Pending> pending = new ArrayDeque<>();
        unit.getTypes().forEach(type -> pending.push(new Pending(type, List.of())));
        while (!pending.isEmpty()) {
            Pending next = pending.pop();
            List<String> enclosing = next.enclosingIds();
            if (next.node() instanceof TypeDeclaration<?> type) {
                String id = enclosing.isEmpty() ? ClassDiagramParser.typeId(self, type.getNameAsString())
                        : enclosing.get(0) + "." + type.getNameAsString();
                if (excluded(id, self)) {
                    continue;
                }
                declares = true;
                enclosing = new ArrayList<>(enclosing);
                enclosing.add(0, id);
            }
            String target = typeNamedBy(next.node(), scope, index, enclosing);
            if (target != null) {
                used.add(target);
            }
            for (com.github.javaparser.ast.Node child : next.node().getChildNodes()) {
                pending.push(new Pending(child, enclosing));
            }
        }
        if (!declares) {
            return;
        }
        unit.getImports().stream().filter(ImportDeclaration::isStatic).forEach(imp -> {
            String name = imp.getNameAsString();
            String type = imp.isAsterisk() ? name : name.substring(0, name.lastIndexOf('.'));
            if (index.contains(type)) {
                used.add(type);
            }
        });
        SortedMap<String, Integer> counts = uses.computeIfAbsent(self, k -> new TreeMap<>());
        for (String type : used) {
            String packageName = index.packageOf(type);
            if (!packageName.equals(self) && !excluded(type, packageName)) {
                counts.merge(packageName, 1, Integer::sum);
            }
        }
    }

    /** Whether a pattern matches a type, a type around it, or its package. */
    private boolean excluded(String typeId, String packageName) {
        for (String id = typeId; id.length() > packageName.length(); id = id.substring(0, Math.max(0, id.lastIndexOf('.')))) {
            if (FilterMatcher.matchesAny(id, customExcludes)) {
                return true;
            }
        }
        return FilterMatcher.matchesAny(packageName, customExcludes);
    }

    /** The declared type that {@code node} names; null when it names none, or is part of a longer name that does. */
    // Identity on purpose: JavaParser's equals() compares structure, and in B.of(B.X) the argument's
    // qualifier would pass for the call's.
    @SuppressWarnings("PMD.CompareObjectsWithEquals")
    private static @Nullable String typeNamedBy(com.github.javaparser.ast.Node node, TypeScope scope,
                                                TypeIndex index, List<String> enclosing) {
        com.github.javaparser.ast.Node parent = node.getParentNode().orElse(null);
        if (node instanceof ClassOrInterfaceType type) {
            boolean qualifier = parent instanceof ClassOrInterfaceType outer && outer.getScope().orElse(null) == node;
            return qualifier ? null : scope.resolveWritten(type.getNameWithScope(), index, enclosing);
        }
        if (node instanceof AnnotationExpr annotation) {
            return scope.resolveWritten(annotation.getNameAsString(), index, enclosing);
        }
        // B.run() and B.SIZE: an expression names a type only in front of a member.
        if (parent instanceof MethodCallExpr call && call.getScope().orElse(null) == node) {
            return resolveQualifier(node, scope, index, enclosing);
        }
        if (parent instanceof FieldAccessExpr access && access.getScope() == node) {
            return resolveQualifier(access, scope, index, enclosing) == null
                    ? resolveQualifier(node, scope, index, enclosing) : null;
        }
        return null;
    }

    private static @Nullable String resolveQualifier(com.github.javaparser.ast.Node node, TypeScope scope,
                                                     TypeIndex index, List<String> enclosing) {
        String name = node instanceof Expression expression ? dottedName(expression) : null;
        return name == null ? null : scope.resolveWritten(name, index, enclosing);
    }

    /** {@code a.b.C} for an expression that is nothing but names and dots, otherwise null. */
    private static @Nullable String dottedName(Expression expression) {
        StringBuilder name = new StringBuilder();
        Expression rest = expression;
        while (rest instanceof FieldAccessExpr access) {
            name.insert(0, "." + access.getNameAsString());
            rest = access.getScope();
        }
        return rest instanceof NameExpr first ? first.getNameAsString() + name : null;
    }

    private static Graph toGraph(SortedMap<String, SortedMap<String, Integer>> uses) {
        Graph graph = new Graph();
        uses.keySet().forEach(name -> graph.addNode(new Node(nodeId(name), NodeType.PACKAGE, nodeId(name))));
        uses.forEach((source, targets) -> targets.forEach((target, count) -> {
            Edge edge = new Edge(nodeId(source) + "-requires-" + nodeId(target), nodeId(source), nodeId(target), EdgeType.REQUIRES);
            edge.setLabel(count + (count == 1 ? " use" : " uses"));
            graph.addEdge(edge);
        }));
        for (Collection<String> cycle : cycles(uses)) {
            Group group = new Group("cycle-" + cycle.iterator().next(), "dependency cycle");
            cycle.forEach(name -> group.addMember(nodeId(name)));
            graph.addGroup(group);
        }
        return graph;
    }

    private static String nodeId(String packageName) {
        return packageName.isEmpty() ? DEFAULT_PACKAGE : packageName;
    }

    /** The sets of packages that all reach each other: what is reachable from a package and also reaches it. */
    private static List<Collection<String>> cycles(SortedMap<String, SortedMap<String, Integer>> uses) {
        Map<String, Set<String>> targets = new TreeMap<>();
        Map<String, Set<String>> sources = new TreeMap<>();
        uses.forEach((source, counts) -> counts.keySet().forEach(target -> {
            targets.computeIfAbsent(source, k -> new HashSet<>()).add(target);
            sources.computeIfAbsent(target, k -> new HashSet<>()).add(source);
        }));
        List<Collection<String>> cycles = new ArrayList<>();
        Set<String> placed = new HashSet<>();
        for (String start : uses.keySet()) {
            if (placed.contains(start)) {
                continue;
            }
            Set<String> cycle = new TreeSet<>(reachable(start, targets));
            cycle.retainAll(reachable(start, sources));
            if (cycle.size() > 1) {
                placed.addAll(cycle);
                cycles.add(cycle);
            }
        }
        return cycles;
    }

    private static Set<String> reachable(String start, Map<String, Set<String>> next) {
        Set<String> seen = new HashSet<>(Set.of(start));
        Deque<String> pending = new ArrayDeque<>(seen);
        while (!pending.isEmpty()) {
            for (String name : next.getOrDefault(pending.pop(), Set.of())) {
                if (seen.add(name)) {
                    pending.push(name);
                }
            }
        }
        return seen;
    }
}
