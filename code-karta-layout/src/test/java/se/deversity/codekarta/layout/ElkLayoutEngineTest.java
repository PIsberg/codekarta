package se.deversity.codekarta.layout;

import se.deversity.codekarta.core.model.Edge;
import se.deversity.codekarta.core.model.Graph;
import se.deversity.codekarta.core.model.Group;
import se.deversity.codekarta.core.model.Node;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ElkLayoutEngineTest {

    private final LayoutEngine engine = new ElkLayoutEngine();

    @Test
    void assignsCoordinatesToSingleNode() {
        Graph graph = new Graph();
        graph.addNode(new Node("A", "CLASS", "A"));

        engine.layout(graph);

        Node a = graph.findNode("A");
        assertNotNull(a.getX(),      "ELK must assign x");
        assertNotNull(a.getY(),      "ELK must assign y");
        assertNotNull(a.getWidth(),  "ELK must assign width");
        assertNotNull(a.getHeight(), "ELK must assign height");
    }

    @Test
    void assignsPositiveCoordinates() {
        Graph graph = new Graph();
        graph.addNode(new Node("A", "CLASS", "A"));
        graph.addNode(new Node("B", "CLASS", "B"));
        graph.addEdge(new Edge("a-b", "A", "B", "EXTENDS"));

        engine.layout(graph);

        for (Node node : graph.getNodes()) {
            assertTrue(node.getX() >= 0, "x must be non-negative");
            assertTrue(node.getY() >= 0, "y must be non-negative");
            assertTrue(node.getWidth()  > 0, "width must be positive");
            assertTrue(node.getHeight() > 0, "height must be positive");
        }
    }

    @Test
    void parentPlacedAboveChild() {
        Graph graph = new Graph();
        graph.addNode(new Node("Parent", "CLASS", "Parent"));
        graph.addNode(new Node("Child",  "CLASS", "Child"));
        graph.addEdge(new Edge("p-c", "Parent", "Child", "EXTENDS"));

        engine.layout(graph);

        Node parent = graph.findNode("Parent");
        Node child  = graph.findNode("Child");
        assertNotEquals(parent.getY(), child.getY(),
                "ELK must place parent and child at different vertical positions");
    }

    @Test
    void siblingsReceiveDifferentXCoordinates() {
        Graph graph = new Graph();
        graph.addNode(new Node("Root",  "CLASS", "Root"));
        graph.addNode(new Node("Left",  "CLASS", "Left"));
        graph.addNode(new Node("Right", "CLASS", "Right"));
        graph.addEdge(new Edge("r-l", "Root", "Left",  "EXTENDS"));
        graph.addEdge(new Edge("r-r", "Root", "Right", "EXTENDS"));

        engine.layout(graph);

        Node left  = graph.findNode("Left");
        Node right = graph.findNode("Right");
        assertNotEquals(left.getX(), right.getX(),
                "siblings must have different x coordinates");
    }

    @Test
    void returnsGraphInstance() {
        Graph graph = new Graph();
        graph.addNode(new Node("X", "CLASS", "X"));
        Graph result = engine.layout(graph);
        assertSame(graph, result, "layout must return the same graph instance");
    }

    @Test
    void handlesEmptyGraph() {
        Graph graph = new Graph();
        assertDoesNotThrow(() -> engine.layout(graph));
    }

    @Test
    void handlesDisconnectedNodes() {
        Graph graph = new Graph();
        graph.addNode(new Node("A", "CLASS", "A"));
        graph.addNode(new Node("B", "CLASS", "B"));
        graph.addNode(new Node("C", "CLASS", "C"));

        engine.layout(graph);

        for (Node node : graph.getNodes()) {
            assertNotNull(node.getX(), "every node must receive x after ELK layout");
        }
    }

    @Test
    void handlesSelfLoopEdgeWithoutCrashing() {
        Graph graph = new Graph();
        graph.addNode(new Node("Self", "CLASS", "Self"));
        graph.addEdge(new Edge("self-loop", "Self", "Self", "CALLS"));

        assertDoesNotThrow(() -> engine.layout(graph),
                "self-loop edge must not crash ELK layout");
    }

    @Test
    void groupMembersReceiveAbsoluteCoordinates() {
        Graph graph = new Graph();
        graph.addNode(new Node("A", "CLASS", "A"));
        graph.addNode(new Node("B", "CLASS", "B"));
        graph.addEdge(new Edge("a-b", "A", "B", "EXTENDS"));
        Group group = new Group("pkg", "com.example");
        group.addMember("A");
        group.addMember("B");
        graph.addGroup(group);

        engine.layout(graph);

        Node a = graph.findNode("A");
        Node b = graph.findNode("B");
        assertNotNull(a.getX(), "grouped node A must receive x");
        assertNotNull(a.getY(), "grouped node A must receive y");
        assertNotNull(b.getX(), "grouped node B must receive x");
        assertNotNull(b.getY(), "grouped node B must receive y");
        assertTrue(a.getX() >= 0 && a.getY() >= 0, "A coordinates must be non-negative (absolute)");
        assertTrue(b.getX() >= 0 && b.getY() >= 0, "B coordinates must be non-negative (absolute)");
        // At least one axis must differ when there are two siblings in the group
        assertTrue(a.getX() != b.getX() || a.getY() != b.getY(),
                "group members must not occupy identical positions");
    }

    @Test
    void groupedAndUngroupedNodesAllReceiveCoordinates() {
        Graph graph = new Graph();
        graph.addNode(new Node("Grouped", "CLASS", "Grouped"));
        graph.addNode(new Node("Free",    "CLASS", "Free"));
        Group group = new Group("g1", "group-one");
        group.addMember("Grouped");
        graph.addGroup(group);

        engine.layout(graph);

        assertNotNull(graph.findNode("Grouped").getX(), "grouped node must receive x");
        assertNotNull(graph.findNode("Free").getX(),    "ungrouped node must receive x");
    }

    /**
     * SvgRenderer draws a frame 16px around a group's members and 28px above them, for its title
     * (issue #315), and a plain box 86px tall. Neither may reach into the next group.
     */
    @Test
    void groupFramesWithTheirTitleBandDoNotOverlap() {
        Graph graph = new Graph();
        for (String id : java.util.List.of("a1", "a2", "b1", "b2", "c1")) {
            graph.addNode(new Node(id, "CLASS", id));
        }
        graph.addEdge(new Edge("e1", "a1", "a2", "HAS"));
        graph.addEdge(new Edge("e2", "a2", "b1", "HAS"));
        graph.addEdge(new Edge("e3", "b1", "b2", "HAS"));
        graph.addEdge(new Edge("e4", "b2", "c1", "HAS"));
        java.util.List<double[]> frames = new java.util.ArrayList<>();
        for (String pkg : java.util.List.of("a", "b", "c")) {
            Group group = new Group(pkg, pkg);
            graph.getNodes().stream().map(Node::getId).filter(id -> id.startsWith(pkg)).forEach(group::addMember);
            graph.addGroup(group);
        }

        engine.layout(graph);

        for (Group group : graph.getGroups()) {
            double[] f = {Double.MAX_VALUE, Double.MAX_VALUE, -Double.MAX_VALUE, -Double.MAX_VALUE};
            for (String id : group.getMemberIds()) {
                Node n = graph.findNode(id);
                f[0] = Math.min(f[0], n.getX() - 16);
                f[1] = Math.min(f[1], n.getY() - 28);
                f[2] = Math.max(f[2], n.getX() + n.getWidth() + 16);
                f[3] = Math.max(f[3], n.getY() + 86 + 16);
            }
            for (double[] g : frames) {
                assertFalse(f[0] < g[2] && g[0] < f[2] && f[1] < g[3] && g[1] < f[3],
                        java.util.Arrays.toString(f) + " overlaps " + java.util.Arrays.toString(g));
            }
            frames.add(f);
        }
    }

    /** 20px between layers, ELK's default, left 4px between plain boxes for an edge and its label. */
    @Test
    void layersAreFarEnoughApartForAnEdgeAndItsLabel() {
        Graph graph = new Graph();
        graph.addNode(new Node("A", "CLASS", "A"));
        graph.addNode(new Node("B", "CLASS", "B"));
        graph.addEdge(new Edge("a-b", "A", "B", "HAS"));

        engine.layout(graph);

        double gap = graph.findNode("B").getY() - (graph.findNode("A").getY() + 86);
        assertTrue(gap >= 60, "gap between the drawn boxes: " + gap);
    }

    // ELK resolves its layout algorithms through ServiceLoader, so the realistic ways it breaks
    // are a missing or shaded-away SPI entry (ServiceConfigurationError) and a dependency built
    // for a newer JDK than the one running (UnsupportedClassVersionError, a LinkageError). Both
    // are Errors, so the `catch (Exception e)` this class used to have let them straight through
    // and the pipeline died, despite the class javadoc promising a fallback "for any reason".
    //
    // This is not hypothetical: on JDK 17 the ELK path throws ServiceConfigurationError caused by
    // UnsupportedClassVersionError, because org.eclipse.xtext.xbase.lib is compiled for 21.

    @Test
    void fallsBackWhenElkThrowsServiceConfigurationError() {
        Graph graph = new Graph();
        graph.addNode(new Node("A", "CLASS", "A"));
        graph.addNode(new Node("B", "CLASS", "B"));
        graph.addEdge(new Edge("a-b", "A", "B", "EXTENDS"));

        Graph result = new ElkLayoutEngine() {
            @Override
            Graph layoutWithElk(Graph g) {
                throw new java.util.ServiceConfigurationError("no layout algorithm registered");
            }
        }.layout(graph);

        assertSame(graph, result, "fallback must still mutate and return the same graph");
        assertNotNull(graph.findNode("A").getX(), "SimpleLayoutEngine must have positioned A");
        assertNotNull(graph.findNode("B").getX(), "SimpleLayoutEngine must have positioned B");
    }

    @Test
    void fallsBackWhenElkThrowsLinkageError() {
        Graph graph = new Graph();
        graph.addNode(new Node("A", "CLASS", "A"));

        Graph result = new ElkLayoutEngine() {
            @Override
            Graph layoutWithElk(Graph g) {
                throw new UnsupportedClassVersionError(
                        "org/eclipse/xtext/xbase/lib/CollectionLiterals has been compiled by a "
                                + "more recent version of the Java Runtime");
            }
        }.layout(graph);

        assertNotNull(result.findNode("A").getX(), "a LinkageError must not escape layout()");
    }

    @Test
    void doesNotSwallowOutOfMemoryError() {
        Graph graph = new Graph();
        graph.addNode(new Node("A", "CLASS", "A"));

        // The widened catch is deliberately narrow. An Error that says the JVM is out of resources
        // is not a layout problem and must not be turned into a diagram.
        assertThrows(OutOfMemoryError.class, () -> new ElkLayoutEngine() {
            @Override
            Graph layoutWithElk(Graph g) {
                throw new OutOfMemoryError("Java heap space");
            }
        }.layout(graph));
    }
}
