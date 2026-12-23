package se.deversity.codekarta.input.parser;

import se.deversity.codekarta.core.model.Edge;
import se.deversity.codekarta.core.model.Graph;
import se.deversity.codekarta.core.model.Node;
import se.deversity.vibetags.annotations.AIArchitecture;

import java.util.HashSet;
import java.util.Set;

/** Cuts a parsed class, package or module graph down to the part around some of its nodes. */
@AIArchitecture(belongsTo = "input", cannotReference = {"layout", "render", "cli"})
public final class GraphFocus {

    private GraphFocus() {
    }

    /**
     * Keeps the nodes whose id or label matches one of {@code patterns} and those at most
     * {@code depth} edges away from one, whichever way the edges point: what a class uses and what
     * uses it. Other nodes go, with their edges and group memberships.
     *
     * <p>The graph is changed in place, and is empty afterwards when nothing matches.
     *
     * @param patterns as {@code --exclude} takes them; see {@link FilterMatcher}
     */
    public static void keepAround(Graph graph, Set<String> patterns, int depth) {
        Set<String> kept = ParserSupport.matching(graph, patterns);
        Set<String> edgeOfFocus = kept;
        for (int step = 0; step < depth && !edgeOfFocus.isEmpty(); step++) {
            Set<String> next = new HashSet<>();
            for (Edge edge : graph.getEdges()) {
                if (edgeOfFocus.contains(edge.getSourceId())) {
                    next.add(edge.getTargetId());
                }
                if (edgeOfFocus.contains(edge.getTargetId())) {
                    next.add(edge.getSourceId());
                }
            }
            next.removeAll(kept);
            kept.addAll(next);
            edgeOfFocus = next;
        }
        Set<String> dropped = new HashSet<>();
        for (Node node : graph.getNodes()) {
            if (!kept.contains(node.getId())) {
                dropped.add(node.getId());
            }
        }
        ParserSupport.drop(graph, dropped);
    }
}
