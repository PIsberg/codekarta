package se.deversity.codekarta.input.parser;

import com.github.javaparser.Position;
import com.github.javaparser.ast.Node;
import com.github.javaparser.ast.NodeList;
import com.github.javaparser.ast.body.CallableDeclaration;
import com.github.javaparser.ast.body.MethodDeclaration;
import com.github.javaparser.ast.body.Parameter;
import com.github.javaparser.ast.body.RecordDeclaration;
import com.github.javaparser.ast.body.TypeDeclaration;
import com.github.javaparser.ast.body.VariableDeclarator;
import com.github.javaparser.ast.expr.Expression;
import com.github.javaparser.ast.expr.LambdaExpr;
import com.github.javaparser.ast.expr.MethodCallExpr;
import com.github.javaparser.ast.expr.TypePatternExpr;
import com.github.javaparser.ast.nodeTypes.NodeWithTypeParameters;
import com.github.javaparser.ast.stmt.BlockStmt;
import com.github.javaparser.ast.stmt.CatchClause;
import com.github.javaparser.ast.stmt.ForEachStmt;
import com.github.javaparser.ast.stmt.ForStmt;
import com.github.javaparser.ast.stmt.SwitchEntry;
import com.github.javaparser.ast.stmt.TryStmt;
import com.github.javaparser.ast.type.ArrayType;
import com.github.javaparser.ast.type.ClassOrInterfaceType;
import com.github.javaparser.ast.type.Type;
import org.jspecify.annotations.Nullable;
import se.deversity.vibetags.annotations.AIArchitecture;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The type a call's receiver has inside one method of one class, read from declarations alone:
 * the single-file sequence parsers have no symbol solver.
 *
 * <p>A variable is looked up the way Java scopes it, innermost declaration first: parameters,
 * locals, catch, for-each and pattern variables ({@code x instanceof Circle c}), lambda
 * parameters, then the fields of the class and of the classes around it. A receiver named by its variable instead of its type
 * escapes the stdlib filter, which knows type names, and draws one lifeline per variable
 * (issues #268 and #313).
 */
@AIArchitecture(belongsTo = "input", cannotReference = {"layout", "render", "cli"})
final class ReceiverTypes {

    /** JDK types whose one type argument is the type of what they hold. */
    private static final Set<String> CONTAINERS = Set.of(
            "Iterable", "Collection", "List", "ArrayList", "LinkedList", "Set", "HashSet", "LinkedHashSet",
            "SortedSet", "TreeSet", "Queue", "Deque", "ArrayDeque", "Stream", "Optional");

    private static final Set<String> MAPS = Set.of(
            "Map", "HashMap", "LinkedHashMap", "SortedMap", "TreeMap", "ConcurrentMap", "ConcurrentHashMap");

    /** Container methods that return a container of the same elements. */
    private static final Set<String> SAME_ELEMENTS = Set.of(
            "stream", "parallelStream", "filter", "sorted", "distinct", "limit", "skip", "peek",
            "takeWhile", "dropWhile", "findFirst", "findAny", "toList");

    /** Container methods whose lambda takes elements and nothing else. */
    private static final Set<String> TAKES_ELEMENTS = Set.of(
            "forEach", "forEachOrdered", "filter", "map", "flatMap", "mapToInt", "mapToLong", "mapToDouble",
            "anyMatch", "allMatch", "noneMatch", "peek", "takeWhile", "dropWhile", "removeIf",
            "ifPresent", "ifPresentOrElse", "sorted", "sort", "min", "max");

    /** A variable: visible inside {@code scope}; {@code type} is null when it cannot be read. */
    private record Binding(String name, Position declaredAt, Node scope, @Nullable Type type) {}

    private final String className;
    private final TypeDeclaration<?> classDecl;
    private final CallableDeclaration<?> method;
    private final Map<String, TypeDeclaration<?>> fileTypes;
    private final Map<String, Type> fields = new HashMap<>();
    private final List<Binding> locals = new ArrayList<>();

    ReceiverTypes(String className, TypeDeclaration<?> classDecl, CallableDeclaration<?> method,
                  Map<String, TypeDeclaration<?>> fileTypes) {
        this.className = className;
        this.classDecl = classDecl;
        this.method = method;
        this.fileTypes = fileTypes;
        addFields(classDecl);
        // In source order, so that inferring one type can use every variable declared before it.
        method.findAll(Node.class, ReceiverTypes::declaresVariable).stream()
                .sorted(Comparator.comparing(ReceiverTypes::position))
                .forEach(this::bind);
    }

    /** The fields {@code type} sees: the enclosing classes' first, so that its own win over them. */
    private void addFields(TypeDeclaration<?> type) {
        type.getParentNode().ifPresent(parent -> {
            if (parent instanceof TypeDeclaration<?> enclosing) {
                addFields(enclosing);
            }
        });
        if (type instanceof RecordDeclaration components) {
            components.getParameters().forEach(p -> fields.put(p.getNameAsString(), p.getType()));
        }
        type.getFields().forEach(field -> field.getVariables()
                .forEach(v -> fields.put(v.getNameAsString(), v.getType())));
    }

    /**
     * The type name of the receiver {@code scope}, qualified only when the source qualifies it
     * ({@code java.util.Properties}, {@code Map.Entry}); the class itself for {@code this}; the
     * name as written when it is not a variable, which makes it a type (a static call). Null when
     * the type cannot be read, and the call is then left out.
     */
    @Nullable String of(Expression scope) {
        if (scope.isNameExpr()) {
            return ofName(scope.asNameExpr().getNameAsString(), scope);
        }
        if (scope.isThisExpr()) {
            return className;
        }
        boolean localCall = scope.isMethodCallExpr() && scope.asMethodCallExpr().getScope().isEmpty();
        // Anything longer (field access chains, casts, chained calls) is too complex to name.
        return localCall || scope.isObjectCreationExpr() ? nameOf(typeOf(scope)) : null;
    }

    /** As {@link #of}, for a simple name used at {@code use}. */
    @Nullable String ofName(String name, Node use) {
        Binding local = localNamed(name, use);
        if (local != null) {
            return nameOf(local.type());
        }
        return fields.containsKey(name) ? nameOf(fields.get(name)) : name;
    }

    /** {@code a.b.C<D>} is {@code a.b.C}; null for an array, which has no domain methods. */
    private static @Nullable String nameOf(@Nullable Type type) {
        if (type == null || type.isArrayType()) {
            return null;
        }
        return type.isClassOrInterfaceType()
                ? type.asClassOrInterfaceType().getNameWithScope()
                : MethodIds.simpleType(type);
    }

    // ── Variables ────────────────────────────────────────────────────────────

    private static boolean declaresVariable(Node node) {
        return node instanceof Parameter || node instanceof VariableDeclarator || node instanceof TypePatternExpr;
    }

    private void bind(Node declaration) {
        String name;
        Type type;
        if (declaration instanceof Parameter parameter) {
            name = parameter.getNameAsString();
            type = parameterType(parameter);
        } else if (declaration instanceof VariableDeclarator variable) {
            name = variable.getNameAsString();
            type = variableType(variable);
        } else {
            TypePatternExpr pattern = (TypePatternExpr) declaration;
            name = pattern.getNameAsString();
            type = pattern.getType().isVarType() ? null : pattern.getType();
        }
        locals.add(new Binding(name, position(declaration), scopeOf(declaration), type));
    }

    /** The innermost visible local: of those whose scope holds {@code use}, the last declared before it. */
    private @Nullable Binding localNamed(String name, Node use) {
        return locals.stream()
                .filter(b -> b.name().equals(name)
                        && b.declaredAt().compareTo(position(use)) <= 0
                        && b.scope().isAncestorOf(use))
                .reduce((outer, inner) -> inner)
                .orElse(null);
    }

    private Node scopeOf(Node declaration) {
        Node node = declaration;
        while (node.getParentNode().isPresent()) {
            node = node.getParentNode().get();
            if (node instanceof BlockStmt || node instanceof LambdaExpr || node instanceof SwitchEntry
                    || node instanceof ForStmt || node instanceof ForEachStmt || node instanceof TryStmt
                    || node instanceof CatchClause || node instanceof CallableDeclaration) {
                return node;
            }
        }
        return method;
    }

    private static Position position(Node node) {
        return node.getBegin().orElse(Position.HOME);
    }

    private @Nullable Type parameterType(Parameter parameter) {
        if (parameter.getType().isUnknownType() || parameter.getType().isVarType()) {
            return parameter.getParentNode().orElse(null) instanceof LambdaExpr lambda
                    ? lambdaParameter(lambda, lambda.getParameters().indexOf(parameter))
                    : null;
        }
        return parameter.isVarArgs() ? new ArrayType(parameter.getType().clone()) : parameter.getType();
    }

    private Type variableType(VariableDeclarator variable) {
        if (!variable.getType().isVarType()) {
            return variable.getType();
        }
        Type inferred = variable.getInitializer().map(this::typeOf).orElse(null);
        Node statement = variable.getParentNode().flatMap(Node::getParentNode).orElse(null);
        if (statement instanceof ForEachStmt loop) {
            inferred = elementOf(typeOf(loop.getIterable()));
        }
        // A var that cannot be inferred stays drawn under its own name.
        return inferred != null ? inferred : new ClassOrInterfaceType(null, variable.getNameAsString());
    }

    // ── Inference ────────────────────────────────────────────────────────────

    /**
     * The type of an untyped lambda parameter when the lambda is handed to a collection, stream,
     * optional or map whose type arguments are declared in this file:
     * {@code orders.stream().filter(o -> ...)} with {@code List<Order> orders}. Null otherwise.
     */
    private @Nullable Type lambdaParameter(LambdaExpr lambda, int index) {
        if (!(lambda.getParentNode().orElse(null) instanceof MethodCallExpr call) || call.getScope().isEmpty()
                || !TAKES_ELEMENTS.contains(call.getNameAsString())) {
            return null;
        }
        Type receiver = typeOf(call.getScope().get());
        if (isOneOf(MAPS, receiver)) {
            return lambda.getParameters().size() == 2 ? typeArgument(receiver, index) : null;
        }
        return elementOf(receiver);
    }

    private @Nullable Type typeOf(Expression expr) {
        if (expr.isNameExpr()) {
            String name = expr.asNameExpr().getNameAsString();
            Binding local = localNamed(name, expr);
            return local != null ? local.type() : fields.get(name);
        }
        if (expr.isFieldAccessExpr() && expr.asFieldAccessExpr().getScope().isThisExpr()) {
            return fields.get(expr.asFieldAccessExpr().getNameAsString());
        }
        if (expr.isObjectCreationExpr()) {
            return expr.asObjectCreationExpr().getType();
        }
        return expr.isMethodCallExpr() ? returnTypeOf(expr.asMethodCallExpr()) : null;
    }

    private @Nullable Type returnTypeOf(MethodCallExpr call) {
        String name = call.getNameAsString();
        Expression scope = call.getScope().orElse(null);
        if (scope == null || scope.isThisExpr()) {
            return declaredReturnType(classDecl, name);
        }
        Type receiver = typeOf(scope);
        if (isOneOf(CONTAINERS, receiver)) {
            return SAME_ELEMENTS.contains(name) ? receiver : null;
        }
        if (isOneOf(MAPS, receiver)) {
            return "keySet".equals(name) ? collectionOf(typeArgument(receiver, 0))
                    : "values".equals(name) ? collectionOf(typeArgument(receiver, 1)) : null;
        }
        String owner = nameOf(receiver);
        return owner == null ? null : declaredReturnType(fileTypes.get(owner), name);
    }

    private static @Nullable Type declaredReturnType(@Nullable TypeDeclaration<?> owner, String method) {
        List<MethodDeclaration> declared = owner == null ? List.of() : owner.getMethodsByName(method);
        return declared.isEmpty() ? null : declared.get(0).getType();
    }

    private static @Nullable Type collectionOf(@Nullable Type element) {
        return element == null ? null
                : new ClassOrInterfaceType(null, "Collection").setTypeArguments(new NodeList<>(element.clone()));
    }

    private @Nullable Type elementOf(@Nullable Type container) {
        if (container != null && container.isArrayType()) {
            return container.asArrayType().getComponentType();
        }
        return isOneOf(CONTAINERS, container) ? typeArgument(container, 0) : null;
    }

    private static boolean isOneOf(Set<String> names, @Nullable Type type) {
        return type != null && type.isClassOrInterfaceType()
                && names.contains(type.asClassOrInterfaceType().getNameAsString());
    }

    /** The type argument at {@code index}, {@code ? extends Foo} read as {@code Foo}; null when it names no type. */
    private @Nullable Type typeArgument(Type type, int index) {
        List<Type> arguments = type.asClassOrInterfaceType().getTypeArguments().<List<Type>>map(a -> a).orElse(List.of());
        if (index >= arguments.size()) {
            return null;
        }
        Type argument = arguments.get(index);
        if (argument.isWildcardType()) {
            argument = argument.asWildcardType().getExtendedType().<Type>map(t -> t).orElse(null);
        }
        return argument == null || isTypeVariable(argument) ? null : argument;
    }

    private boolean isTypeVariable(Type type) {
        return declaresTypeVariable(method, type) || declaresTypeVariable(classDecl, type);
    }

    private static boolean declaresTypeVariable(Node declaration, Type type) {
        return declaration instanceof NodeWithTypeParameters<?> generic
                && generic.getTypeParameters().stream().anyMatch(p -> p.getNameAsString().equals(type.asString()));
    }
}
