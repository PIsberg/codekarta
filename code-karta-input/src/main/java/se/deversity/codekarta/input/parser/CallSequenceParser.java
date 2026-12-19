package se.deversity.codekarta.input.parser;

import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.body.TypeDeclaration;
import com.github.javaparser.ast.expr.MethodCallExpr;
import se.deversity.codekarta.core.model.Edge;
import se.deversity.codekarta.core.model.Graph;
import se.deversity.codekarta.core.model.Node;
import java.util.Set;
import se.deversity.vibetags.annotations.AIArchitecture;
import se.deversity.vibetags.annotations.AIContext;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.logging.Logger;

@AIContext(
    focus = "Produces integer-labelled CALLS edges in textual call order within each method. Node IDs use 'ClassName.methodName' qualified form, with the parameter types appended, 'ClassName.methodName(String,int)', when the class declares that name more than once (MethodIds). These integer labels are the contract read by SequenceDiagramRenderer to order messages.",
    avoids = "Changing the CALLS edge label format — SequenceDiagramRenderer.isInteractionGraph() and orderMessages() depend on labels parsing as integers."
)
@AIArchitecture(belongsTo = "input", cannotReference = {"layout", "render", "cli"})
public class CallSequenceParser {

    private static final Logger log = Logger.getLogger(CallSequenceParser.class.getName());

    private final Set<String> customExcludes;

    public CallSequenceParser() {
        this(java.util.Collections.emptySet());
    }

    public CallSequenceParser(Set<String> customExcludes) {
        this.customExcludes = ParserSupport.normalizeExcludes(customExcludes);
    }

    public Graph parse(Path sourceFile) {
        Graph graph = new Graph();
        try {
            CompilationUnit cu = ParserSupport.parseJava21(sourceFile);
            Set<String> externalTypes = SequenceFilterUtil.externalTypeNames(cu, sourceFile, customExcludes);
            ParserSupport.forEachIncludedClass(cu, customExcludes, graph, (classDecl, className) -> {

                Map<String, TypeDeclaration<?>> fileTypes = typesByName(cu);

                // Direct methods and constructors only: findAll would reach into nested and
                // anonymous classes and draw their methods on this class's lifeline (#265). Calls
                // made inside an anonymous class or lambda still count, for the method declaring it.
                MethodIds.callables(classDecl).forEach(method -> {
                    String qualifiedMethod = MethodIds.of(className, classDecl, method);
                    String label = MethodIds.labelOf(method);
                    if (FilterMatcher.matchesAny(className + "." + label, customExcludes)
                            || FilterMatcher.matchesAny(qualifiedMethod, customExcludes) || FilterMatcher.matchesAny(label, customExcludes)) {
                        return;
                    }
                    graph.addNodeIfAbsent(new Node(qualifiedMethod, "METHOD", label));
                    SingleFileCallees callees = new SingleFileCallees(className, classDecl,
                            new ReceiverTypes(className, classDecl, method, fileTypes),
                            fileTypes, externalTypes, customExcludes);

                    int[] order = { 0 };
                    SingleFileCallees.forEachCall(method, callees, callee -> {
                        graph.addNodeIfAbsent(new Node(callee.id(), "METHOD", callee.label()));
                        int seq = ++order[0];
                        Edge edge = new Edge(qualifiedMethod + "-calls-" + callee.id() + "-" + seq,
                                qualifiedMethod, callee.id(), "CALLS");
                        edge.setLabel(String.valueOf(seq));
                        graph.addEdge(edge);
                    });
                });
            });
        } catch (Exception e) {
            log.warning("Failed to parse " + sourceFile + ": " + e.getMessage());
        }
        return graph;
    }

    /** Every class, interface, record and enum in the file, by simple name. */
    static Map<String, TypeDeclaration<?>> typesByName(CompilationUnit cu) {
        Map<String, TypeDeclaration<?>> types = new HashMap<>();
        ParserSupport.methodBearingTypes(cu).forEach(t -> types.putIfAbsent(t.getNameAsString(), t));
        return types;
    }

    /**
     * The callee id for a call on a receiver of type {@code scopeName}. When that type is declared
     * in this file, the id names the overload the way the declaration's own node does
     * ({@link MethodIds}); otherwise it is {@code scopeName.name}.
     */
    static String calleeIn(String scopeName, MethodCallExpr call, Map<String, TypeDeclaration<?>> fileTypes) {
        TypeDeclaration<?> declared = fileTypes.get(scopeName);
        String id = declared == null ? null : MethodIds.forLocalCall(scopeName, declared, call);
        return id != null ? id : scopeName + "." + call.getNameAsString();
    }
}
