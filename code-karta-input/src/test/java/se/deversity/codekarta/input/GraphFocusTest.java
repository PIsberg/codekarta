package se.deversity.codekarta.input;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import se.deversity.codekarta.core.model.Edge;
import se.deversity.codekarta.core.model.Graph;
import se.deversity.codekarta.core.model.Group;
import se.deversity.codekarta.core.model.Node;
import se.deversity.codekarta.input.parser.GraphFocus;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** a -> b -> c -> d, with x and y on their own; a, b and x in one group, d in another. */
class GraphFocusTest {

    private final Graph graph = new Graph();

    @BeforeEach
    void chain() {
        for (String id : List.of("p.a", "p.b", "q.c", "q.d", "p.x", "q.y")) {
            graph.addNode(new Node(id, "CLASS", id.substring(2)));
        }
        graph.addEdge(new Edge("1", "p.a", "p.b", "HAS"));
        graph.addEdge(new Edge("2", "p.b", "q.c", "HAS"));
        graph.addEdge(new Edge("3", "q.c", "q.d", "EXTENDS"));
        group("one", "p.a", "p.b", "p.x");
        group("two", "q.d");
    }

    @ParameterizedTest
    @CsvSource({
        "b,        0, p.b",
        "b,        1, p.a p.b q.c",      // both ways along an edge
        "p.b,      2, p.a p.b q.c q.d",
        "b,       99, p.a p.b q.c q.d",
        "q.*,      0, q.c q.d q.y",
        "x|d,      1, q.c q.d p.x",
    })
    void whatMatchesIsKeptWithWhatIsNearIt(String patterns, int depth, String kept) {
        GraphFocus.keepAround(graph, Set.of(patterns.split("\\|")), depth);

        assertEquals(kept, String.join(" ", graph.getNodes().stream().map(Node::getId).toList()));
    }

    @Test
    void edgesAndGroupsFollowTheirNodes() {
        GraphFocus.keepAround(graph, Set.of("b"), 1);

        assertEquals(List.of("1", "2"), graph.getEdges().stream().map(Edge::getId).toList());
        assertEquals(List.of("one"), graph.getGroups().stream().map(Group::getId).toList());
        assertEquals(List.of("p.a", "p.b"), graph.getGroups().get(0).getMemberIds());
    }

    @Test
    void aFocusThatMatchesNothingLeavesNothing() {
        GraphFocus.keepAround(graph, Set.of("Absent"), 3);

        assertEquals(List.of(), graph.getNodes());
        assertEquals(List.of(), graph.getGroups());
    }

    private void group(String id, String... members) {
        Group group = new Group(id, id);
        List.of(members).forEach(group::addMember);
        graph.addGroup(group);
    }
}
