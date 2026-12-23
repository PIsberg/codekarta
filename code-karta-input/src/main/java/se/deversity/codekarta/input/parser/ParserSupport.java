package se.deversity.codekarta.input.parser;

import com.github.javaparser.JavaParser;
import com.github.javaparser.ParseResult;
import com.github.javaparser.ParserConfiguration;
import com.github.javaparser.Problem;
import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.body.ClassOrInterfaceDeclaration;
import com.github.javaparser.ast.body.EnumDeclaration;
import com.github.javaparser.ast.body.RecordDeclaration;
import com.github.javaparser.ast.body.TypeDeclaration;
import se.deversity.codekarta.core.model.Graph;
import se.deversity.codekarta.core.model.Group;
import se.deversity.codekarta.core.model.Node;
import se.deversity.codekarta.core.model.NodeType;
import se.deversity.vibetags.annotations.AIArchitecture;
import se.deversity.vibetags.annotations.AIContext;
import se.deversity.vibetags.annotations.AILoadBearing;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.logging.Logger;

/**
 * Shared building blocks for the single-file parsers. Extracted so
 * {@code CallSequenceParser}, {@code ExceptionFlowParser} and
 * {@code MultiFileSequenceParser} don't each carry their own copy of the
 * parse skeleton (fault-tolerance idioms stay in the individual parsers).
 */
@AIContext(
    focus = "Only the mechanical parse skeleton belongs here — JavaParser configuration, exclude normalisation, and the per-class iteration every single-file parser repeats. Helpers stay caller-agnostic: they take the Graph and a callback rather than deciding what nodes or edges mean.",
    avoids = "Absorbing diagram semantics from the callers. A helper that knows about CALLS labels, EXCEPTION_PROPAGATION edges, or try/catch Groups belongs in the parser that owns that diagram type, not in the shared skeleton."
)
@AIArchitecture(belongsTo = "input", cannotReference = {"layout", "render", "cli"})
@AILoadBearing(
    invariant = "parse propagates its failures instead of swallowing them; the try/catch that turns a failure into a partial graph stays in each calling parser.",
    breaksIf = "Wrapping the fault tolerance in here looks like deduplication and silently changes the contract: every caller would inherit one shared recovery policy, and a parser that needs to log its own diagnostic or return a differently-shaped partial graph could no longer do so. The repeated try/catch in the callers is the fault-tolerance rule being stated once per parser, not copy-paste.",
    suppressAudit = true)
public final class ParserSupport {

    /**
     * The newest Java that JavaParser reads. It follows the source people have, not the JDK this is
     * built for: 2,402 files of JDK 21's java.base parse at it exactly as they did at 21.
     */
    public static final ParserConfiguration.LanguageLevel LANGUAGE_LEVEL = ParserConfiguration.LanguageLevel.JAVA_27;

    private ParserSupport() {
    }

    /**
     * A new parser at {@link #LANGUAGE_LEVEL}, for one parse run on one thread.
     *
     * <p>A {@link JavaParser} reuses one internal generated parser between calls and is not safe
     * for concurrent use, so it is never held in a static field. The Maven plugin declares
     * {@code threadSafe = true}, and under {@code mvn -T} a shared instance made parses throw
     * {@link AssertionError} from inside JavaParser or return partial graphs (issue #225).
     * {@code ParserConcurrencyTest} fails if a parser goes back to sharing one.
     */
    public static JavaParser newParser() {
        return new JavaParser(
                new ParserConfiguration().setLanguageLevel(LANGUAGE_LEVEL));
    }

    /** Null-safe normalisation used by every parser constructor taking excludes. */
    public static Set<String> normalizeExcludes(Set<String> customExcludes) {
        return customExcludes != null ? customExcludes : Collections.emptySet();
    }

    /** {@link #parse(JavaParser, Path, Logger)} with a parser of its own, for a single file. */
    public static CompilationUnit parse(Path sourceFile, Logger log) throws IOException {
        return parse(newParser(), sourceFile, log);
    }

    /**
     * Parses {@code sourceFile}. JavaParser recovers from a syntax error by leaving out the code
     * around it, so what comes back can be part of the file; that is worth drawing, and worth a
     * warning on the calling parser's {@code log}, since nothing in the diagram shows it.
     *
     * <p>Callers keep their own try/catch — the fault-tolerance contract
     * (log a warning, return a partial graph) belongs to the parser;
     * unparseable sources surface as {@link java.util.NoSuchElementException}.
     */
    public static CompilationUnit parse(JavaParser parser, Path sourceFile, Logger log) throws IOException {
        ParseResult<CompilationUnit> result = parser.parse(read(sourceFile));
        CompilationUnit cu = result.getResult().orElseThrow();
        if (!result.isSuccessful()) {
            log.warning(() -> "Syntax errors in " + sourceFile + ", the diagram may lack code from it: "
                    + describe(result.getProblems()));
        }
        nameCompactClass(cu, sourceFile);
        return cu;
    }

    /**
     * Names the class of a compact source file (Java 25: methods with no class around them) after
     * the file, as the compiler does. JavaParser calls it {@code $COMPACT_CLASS}.
     */
    private static void nameCompactClass(CompilationUnit cu, Path sourceFile) {
        String fileName = String.valueOf(sourceFile.getFileName());
        cu.getTypes().stream()
                .filter(type -> type instanceof ClassOrInterfaceDeclaration declared && declared.isCompact())
                .forEach(type -> type.setName(fileName.replaceFirst("\\.java$", "")));
    }

    /**
     * The file as UTF-8 or, when it is not, as Latin-1, which any bytes are. Older code bases have such
     * files, and a single byte in a comment lost every type in the file. Java's syntax is ASCII,
     * so with any other encoding of one byte per character only the letters beyond it come out wrong.
     */
    private static String read(Path sourceFile) throws IOException {
        byte[] bytes = Files.readAllBytes(sourceFile);
        try {
            return StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
        } catch (CharacterCodingException e) {
            return new String(bytes, StandardCharsets.ISO_8859_1);
        }
    }

    private static final int MAX_PROBLEM_CHARS = 160;

    /** The first problem on one line, cut short: JavaParser goes on to list every token it expected. */
    private static String describe(List<Problem> problems) {
        String first = problems.get(0).getVerboseMessage().replaceAll("\\s+", " ");
        return (first.length() <= MAX_PROBLEM_CHARS ? first : first.substring(0, MAX_PROBLEM_CHARS) + "...")
                + (problems.size() == 1 ? "" : " (and " + (problems.size() - 1) + " more)");
    }

    /**
     * Every class, interface, record and enum declared in {@code root}, nested ones included,
     * in source order. Annotation types are left out: they declare no methods a call could reach.
     *
     * <p>Searching for {@code ClassOrInterfaceDeclaration} alone dropped records and enums, and
     * with them every method declared in one and every call into one (issue #227).
     */
    public static List<TypeDeclaration<?>> methodBearingTypes(com.github.javaparser.ast.Node root) {
        List<TypeDeclaration<?>> types = new ArrayList<>();
        root.walk(TypeDeclaration.class, type -> {
            if (type instanceof ClassOrInterfaceDeclaration
                    || type instanceof RecordDeclaration
                    || type instanceof EnumDeclaration) {
                types.add(type);
            }
        });
        return types;
    }

    /** {@link NodeType#INTERFACE} for an interface, {@link NodeType#CLASS} for every other type. */
    public static String nodeTypeOf(TypeDeclaration<?> type) {
        return type instanceof ClassOrInterfaceDeclaration coid && coid.isInterface()
                ? NodeType.INTERFACE
                : NodeType.CLASS;
    }

    /**
     * Shared per-class prologue of the single-file parsers: iterates the
     * compilation unit's class, interface, record and enum declarations, skips excluded names,
     * adds a CLASS node for each accepted declaration, and hands the
     * declaration plus its name to {@code body}.
     */
    public static void forEachIncludedClass(CompilationUnit cu, Set<String> customExcludes,
            Graph graph, java.util.function.BiConsumer<TypeDeclaration<?>, String> body) {
        methodBearingTypes(cu).forEach(classDecl -> {
            String className = classDecl.getNameAsString();
            if (FilterMatcher.matchesAny(className, customExcludes)
                    || classDecl.getFullyQualifiedName()
                            .map(fqn -> FilterMatcher.matchesAny(fqn, customExcludes)).orElse(false)) {
                return;
            }
            graph.addNodeIfAbsent(new Node(className, nodeTypeOf(classDecl), className));
            body.accept(classDecl, className);
        });
    }

    /**
     * Removes every node whose id or label matches {@code customExcludes}, with the edges that
     * touch one and its group memberships. For the parsers whose nodes are names and nothing
     * more (modules, packages), where filtering after the parse is the same as filtering during it.
     */
    public static void dropExcluded(Graph graph, Set<String> customExcludes) {
        drop(graph, matching(graph, customExcludes));
    }

    /** The ids of the nodes whose id or label matches one of {@code patterns}. */
    static Set<String> matching(Graph graph, Set<String> patterns) {
        Set<String> ids = new java.util.HashSet<>();
        for (Node node : graph.getNodes()) {
            if (FilterMatcher.matchesAny(node.getId(), patterns) || FilterMatcher.matchesAny(node.getLabel(), patterns)) {
                ids.add(node.getId());
            }
        }
        return ids;
    }

    /** Removes the nodes with these ids, the edges that touch one, their group memberships, and groups left empty. */
    static void drop(Graph graph, Set<String> dropped) {
        if (dropped.isEmpty()) {
            return;
        }
        graph.setNodes(new ArrayList<>(graph.getNodes().stream().filter(n -> !dropped.contains(n.getId())).toList()));
        graph.setEdges(new ArrayList<>(graph.getEdges().stream()
                .filter(e -> !dropped.contains(e.getSourceId()) && !dropped.contains(e.getTargetId()))
                .toList()));
        for (Group group : graph.getGroups()) {
            group.setMemberIds(new ArrayList<>(group.getMemberIds().stream().filter(id -> !dropped.contains(id)).toList()));
        }
        graph.setGroups(new ArrayList<>(graph.getGroups().stream().filter(g -> !g.getMemberIds().isEmpty()).toList()));
    }

    public static java.util.Set<String> collectProjectClasses(CompilationUnit cu) {
        java.util.Set<String> projectClasses = new java.util.HashSet<>();
        methodBearingTypes(cu).forEach(cd -> {
            projectClasses.add(cd.getFullyQualifiedName().orElse(cd.getNameAsString()));
            projectClasses.add(cd.getNameAsString());
        });
        return projectClasses;
    }
}
