package se.deversity.codekarta.input.parser;

import com.github.javaparser.ast.Node;
import com.github.javaparser.ast.comments.Comment;
import com.github.javaparser.ast.expr.Expression;
import com.github.javaparser.ast.expr.MethodCallExpr;
import com.github.javaparser.ast.expr.MethodReferenceExpr;
import com.github.javaparser.ast.expr.ObjectCreationExpr;
import se.deversity.vibetags.annotations.AIArchitecture;

import java.util.List;
import java.util.function.Consumer;

/**
 * The calls in a method body in the order a sequence diagram numbers them, for all three sequence
 * parsers.
 *
 * <p>That is the order they are written in, except that a call comes before the calls in its own
 * arguments: {@code a(b())} is {@code a} then {@code b}, and {@code open().use(arg())} is
 * {@code open}, {@code use}, {@code arg}. JavaParser's own visitors do not give it: they go through
 * a statement's parts by name, so an else branch came before its then branch, a loop's body before
 * its condition and a catch clause before its try block (issue #338).
 */
@AIArchitecture(belongsTo = "input", cannotReference = {"layout", "render", "cli"})
public final class CallOrder {

    private CallOrder() {
    }

    /**
     * Hands every method call, method reference and object creation in {@code body} to {@code sink},
     * including those inside lambdas and anonymous classes.
     */
    public static void forEachCall(Node body, Consumer<Expression> sink) {
        List<Node> parts = body.getChildNodes().stream()
                .filter(part -> !(part instanceof Comment))
                .sorted(Node.NODE_BY_BEGIN_POSITION)
                .toList();
        // What a call is made on is written first and evaluated first.
        int receiver = hasReceiver(body) ? 1 : 0;
        parts.stream().limit(receiver).forEach(part -> forEachCall(part, sink));
        if (body instanceof MethodCallExpr || body instanceof MethodReferenceExpr || body instanceof ObjectCreationExpr) {
            sink.accept((Expression) body);
        }
        parts.stream().skip(receiver).forEach(part -> forEachCall(part, sink));
    }

    private static boolean hasReceiver(Node node) {
        return node instanceof MethodReferenceExpr
                || node instanceof MethodCallExpr call && call.getScope().isPresent()
                || node instanceof ObjectCreationExpr creation && creation.getScope().isPresent();
    }
}
