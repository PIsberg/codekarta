package se.deversity.codekarta.render;

import se.deversity.codekarta.core.model.Edge;
import se.deversity.codekarta.core.model.Graph;
import se.deversity.codekarta.core.model.Group;
import se.deversity.codekarta.core.model.Node;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class SequenceDiagramRendererTest {

    private final SvgRenderer renderer = new SvgRenderer();

    // ------------------------------------------------------------------ detection routing

    @Test
    void rendersAsSequenceDiagramWhenDetected() {
        Graph graph = twoMethodGraph();
        String svg = renderer.render(graph);
        assertTrue(svg.contains("<?xml"), "must produce valid SVG");
        // Sequence renderer emits lifelines (vertical dashed lines)
        assertTrue(svg.contains("stroke-dasharray=\"6,4\""), "lifeline dashed line must be present");
    }

    /** The sequence path writes committed files too — same hygiene contract as SvgRenderer. */
    @Test
    void sequenceOutputEndsWithATrailingNewlineAndNoTrailingWhitespace() {
        String svg = renderer.render(twoMethodGraph());
        assertTrue(svg.endsWith("</svg>\n"), "output must end with </svg> and a newline");
        String[] lines = svg.split("\n", -1);
        for (int i = 0; i < lines.length; i++) {
            assertEquals(lines[i].stripTrailing(), lines[i],
                    "line " + (i + 1) + " has trailing whitespace: [" + lines[i] + "]");
        }
    }

    // ------------------------------------------------------------------ participant extraction

    @Test
    void extractsParticipantFromMethodPrefix() {
        List<SequenceDiagramRenderer.Participant> participants =
            new SequenceDiagramRenderer(renderer).buildParticipants(twoMethodGraph());
        assertFalse(participants.isEmpty(), "must derive at least one participant");
        assertTrue(participants.stream().anyMatch(p -> p.id().equals("ServiceA")),
                "ServiceA participant must be derived from ServiceA.doWork");
        assertTrue(participants.stream().anyMatch(p -> p.id().equals("ServiceB")),
                "ServiceB participant must be derived from ServiceB.helper");
    }

    @Test
    void pinExceptionParticipantAtEnd() {
        Graph graph = twoMethodGraph();
        Node exc = new Node("exception:MyException", "EXCEPTION", "MyException");
        graph.addNode(exc);
        Edge propEdge = new Edge("ep1", "ServiceA.doWork", "exception:MyException", "EXCEPTION_PROPAGATION");
        graph.addEdge(propEdge);

        List<SequenceDiagramRenderer.Participant> participants =
            new SequenceDiagramRenderer(renderer).buildParticipants(graph);

        assertEquals("EXCEPTION",
            participants.get(participants.size() - 1).type(),
            "exception participant must be placed last");
    }

    // ------------------------------------------------------------------ message ordering

    @Test
    void ordersMessagesInDfsOrder() {
        Graph graph = twoMethodGraph();
        List<SequenceDiagramRenderer.Message> messages =
            new SequenceDiagramRenderer(renderer).orderMessages(graph);

        assertFalse(messages.isEmpty(), "must produce at least one message");
        // The one CALLS edge must appear as first message
        assertEquals("ServiceA.doWork", messages.get(0).fromId());
        assertEquals("ServiceB.helper", messages.get(0).toId());
    }

    @Test
    void appendsExceptionPropagationAfterCalls() {
        Graph graph = twoMethodGraph();
        Edge exc = new Edge("ep1", "ServiceB.helper", "ServiceA.doWork", "EXCEPTION_PROPAGATION");
        graph.addEdge(exc);

        List<SequenceDiagramRenderer.Message> messages =
            new SequenceDiagramRenderer(renderer).orderMessages(graph);

        assertEquals("CALLS", messages.get(0).type(), "first message must be CALLS");
        assertEquals("EXCEPTION_PROPAGATION", messages.get(messages.size() - 1).type(),
                "EXCEPTION_PROPAGATION must be last");
    }

    /** Every throws arrow was drawn after the last call of the whole diagram, away from its cause (#314). */
    @Test
    void anExceptionFollowsTheCallItComesOutOf() {
        Graph graph = callGraph(new String[][] {
                {"A.run", "B.find", "1"},
                {"B.find", "C.load", "1"},
                {"A.run", "C.next", "2"}},
                "A.run", "B.find", "C.load", "C.next");
        graph.addNode(new Node("exception:Boom", "EXCEPTION", "Boom"));
        graph.addEdge(new Edge("x0", "A.run", "exception:Boom", "EXCEPTION_PROPAGATION"));
        Edge propagated = new Edge("x1", "B.find", "A.run", "EXCEPTION_PROPAGATION");
        propagated.setLabel("throws IOException");
        graph.addEdge(propagated);

        List<SequenceDiagramRenderer.Message> messages = new SequenceDiagramRenderer(renderer).orderMessages(graph);

        assertEquals(List.of("1: find", "1: load", "throws IOException", "2: next", "throws Boom"),
                messages.stream().map(SequenceDiagramRenderer.Message::label).toList());
    }

    // ------------------------------------------------------------------ SVG structure

    @Test
    void rendersParticipantHeaders() {
        Graph graph = twoMethodGraph();
        String svg = renderer.render(graph);
        // Headers carry the node-rect CSS class
        assertTrue(svg.contains("class=\"node-rect\""), "participant header rects must have node-rect class");
        assertTrue(svg.contains("ServiceA"), "ServiceA label must appear");
        assertTrue(svg.contains("ServiceB"), "ServiceB label must appear");
    }

    @Test
    void rendersCallArrow() {
        Graph graph = twoMethodGraph();
        String svg = renderer.render(graph);
        // Message arrow uses edge-line class
        assertTrue(svg.contains("class=\"edge-line\""), "message arrow must carry edge-line class");
        // Amber fill marker for CALLS
        assertTrue(svg.contains("seq-marker-call"), "CALLS marker must be defined");
    }

    @Test
    void rendersClickableAttributionInSequenceDiagrams() {
        Graph graph = twoMethodGraph();
        String svg = renderer.render(graph);

        assertTrue(svg.contains("Created with https://github.com/PIsberg/codekarta"),
                "sequence diagrams must include attribution text");
        assertTrue(svg.contains("href=\"https://github.com/PIsberg/codekarta\""),
                "sequence diagram attribution must link to the project repository");
        assertTrue(svg.contains("text-anchor=\"end\""),
                "sequence diagram attribution must be anchored to the right edge");
        assertTrue(svg.contains("text-decoration=\"underline\""),
                "sequence diagram attribution must be visibly underlined");
        assertTrue(svg.indexOf("Created with https://github.com/PIsberg/codekarta") > svg.indexOf("ServiceA"),
                "attribution must be rendered after sequence content");
    }

    @Test
    void rendersActivationBars() {
        Graph graph = twoMethodGraph();
        String svg = renderer.render(graph);
        // Activation bars are plain rects with amber stroke
        assertTrue(svg.contains("fill=\"#ffffff\" stroke=\"#92400e\" stroke-width=\"0.9\""), "activation bar must use CALLS/METHOD amber color");
    }

    @Test
    void rendersTryCatchGroupAsFrame() {
        Graph graph = twoMethodGraph();
        Group catchGroup = new Group("catch-boundary", "catch(ServiceException)");
        catchGroup.addMember("ServiceB.helper");
        graph.addGroup(catchGroup);

        String svg = renderer.render(graph);

        assertTrue(svg.contains("group-rect"), "try/catch frame must carry group-rect class");
        assertTrue(svg.contains("catch(ServiceException)"), "try/catch label must appear");
    }

    /**
     * A frame records the callees invoked inside one method's try block. Selecting every message
     * to those callees, from anywhere, stretched frames across unrelated methods whenever a
     * shared helper was involved: 10,118px-tall frames in docs/diagrams/sequence-diagram.svg (#267).
     */
    @Test
    void aCatchFrameSpansOnlyTheCallsMadeByItsOwningMethod() {
        double guardedOnly = frameHeight(renderer.render(sharedHelperGraph(false)));
        double withUnguardedCaller = frameHeight(renderer.render(sharedHelperGraph(true)));

        assertEquals(guardedOnly, withUnguardedCaller,
                "another method calling the same helper outside any try block must not stretch the frame");
    }

    private static Graph sharedHelperGraph(boolean withUnguardedCaller) {
        Graph graph = new Graph();
        graph.addNode(new Node("X.guarded", "METHOD", "guarded"));
        graph.addNode(new Node("Y.helper", "METHOD", "helper"));
        graph.addNode(new Node("Y.other", "METHOD", "other"));
        Edge guarded = new Edge("e1", "X.guarded", "Y.helper", "CALLS");
        guarded.setLabel("1");
        graph.addEdge(guarded);
        Edge after = new Edge("e2", "X.guarded", "Y.other", "CALLS");
        after.setLabel("2");
        graph.addEdge(after);
        if (withUnguardedCaller) {
            graph.addNode(new Node("Z.plain", "METHOD", "plain"));
            Edge plain = new Edge("e3", "Z.plain", "Y.helper", "CALLS");
            plain.setLabel("1");
            graph.addEdge(plain);
        }
        Group frame = new Group("catch-boundary-X.guarded-0", "catch(IOException)");
        frame.addMember("Y.helper");
        frame.getProperties().put(Group.OWNER_PROPERTY, "X.guarded");
        graph.addGroup(frame);
        return graph;
    }

    private static double frameHeight(String svg) {
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("class=\"group-rect\"[^>]*height=\"([0-9.]+)\"").matcher(svg);
        assertTrue(m.find(), "a frame must be drawn");
        return Double.parseDouble(m.group(1));
    }

    @Test
    void rendersExceptionArrowWithRedColor() {
        Graph graph = twoMethodGraph();
        Node exc = new Node("exception:Boom", "EXCEPTION", "Boom");
        graph.addNode(exc);
        Edge propEdge = new Edge("ep1", "ServiceB.helper", "exception:Boom", "EXCEPTION_PROPAGATION");
        graph.addEdge(propEdge);

        String svg = renderer.render(graph);

        assertTrue(svg.contains("seq-marker-exc"), "exception marker must be defined");
        // Red color for EXCEPTION_PROPAGATION
        assertTrue(svg.contains("stroke=\"#dc2626\" stroke-width=\"1.6\""), "exception arrow must use red color");
    }

    // ------------------------------------------------------------------ helpers

    /**
     * Minimal interaction graph: ServiceA.doWork —CALLS(1)→ ServiceB.helper
     */
    private Graph twoMethodGraph() {
        Graph graph = new Graph();
        Node a = new Node("ServiceA.doWork", "METHOD", "doWork");
        a.setX(20.0); a.setY(20.0); a.setWidth(180.0); a.setHeight(70.0);
        Node b = new Node("ServiceB.helper", "METHOD", "helper");
        b.setX(240.0); b.setY(20.0); b.setWidth(180.0); b.setHeight(70.0);
        graph.addNode(a);
        graph.addNode(b);
        Edge e = new Edge("c1", "ServiceA.doWork", "ServiceB.helper", "CALLS");
        e.setLabel("1");
        graph.addEdge(e);
        return graph;
    }

    // ------------------------------------------------------------------ recursion and cycles (#229)

    private static Graph callGraph(String[][] calls, String... methods) {
        Graph graph = new Graph();
        for (String m : methods) {
            graph.addNode(new Node(m, "METHOD", m.substring(m.lastIndexOf('.') + 1)));
        }
        int i = 0;
        for (String[] call : calls) {
            Edge e = new Edge("e" + i++, call[0], call[1], "CALLS");
            e.setLabel(call[2]);
            graph.addEdge(e);
        }
        return graph;
    }

    @Test
    void aRecursiveEntryMethodStillStartsItsCallTree() {
        // walk(n) { visit(n); walk(n - 1); }  visit(n) { Helper.log(n); }
        Graph graph = callGraph(new String[][] {
                {"Walker.walk", "Walker.visit", "1"},
                {"Walker.walk", "Walker.walk", "2"},
                {"Walker.visit", "Helper.log", "1"}},
                "Walker.walk", "Walker.visit", "Helper.log");

        List<SequenceDiagramRenderer.Message> messages = new SequenceDiagramRenderer(renderer).orderMessages(graph);

        assertEquals(List.of("Walker.walk->Walker.visit", "Walker.visit->Helper.log", "Walker.walk->Walker.walk"),
                messages.stream().map(m -> m.fromId() + "->" + m.toId()).toList(),
                "a self-call is not a caller: walk is still the entry, and its whole tree is drawn");
    }

    @Test
    void aCycleWithNoOutsideCallerIsDrawnFromItsFirstMethod() {
        Graph graph = callGraph(new String[][] {
                {"A.ping", "B.pong", "1"},
                {"B.pong", "A.ping", "1"},
                {"B.pong", "C.log", "2"}},
                "A.ping", "B.pong", "C.log");

        List<SequenceDiagramRenderer.Message> messages = new SequenceDiagramRenderer(renderer).orderMessages(graph);

        assertEquals(List.of("A.ping->B.pong", "B.pong->A.ping", "B.pong->C.log"),
                messages.stream().map(m -> m.fromId() + "->" + m.toId()).toList());
    }

    // ------------------------------------------------------------------ interfaces (#237)

    @Test
    void anInterfaceKeepsItsPlaceInTheLifelineOrderAndItsType() {
        Graph graph = new Graph();
        graph.addNode(new Node("Api", "INTERFACE", "Api"));
        graph.addNode(new Node("Impl", "CLASS", "Impl"));
        graph.addNode(new Node("Api.call", "METHOD", "call"));
        graph.addNode(new Node("Impl.run", "METHOD", "run"));
        Edge call = new Edge("e1", "Impl.run", "Api.call", "CALLS");
        call.setLabel("1");
        graph.addEdge(call);

        List<SequenceDiagramRenderer.Participant> participants =
                new SequenceDiagramRenderer(renderer).buildParticipants(graph);

        assertEquals(List.of("Api", "Impl"), participants.stream().map(SequenceDiagramRenderer.Participant::id).toList(),
                "an INTERFACE node is placed where it is declared, exactly as a CLASS node would be");
        assertEquals("INTERFACE", participants.get(0).type(), "and keeps its type, so it is drawn as an interface");
    }
}
