package se.deversity.codekarta.render;

import org.junit.jupiter.api.Test;
import se.deversity.codekarta.core.model.Edge;
import se.deversity.codekarta.core.model.Graph;
import se.deversity.codekarta.core.model.Group;
import se.deversity.codekarta.core.model.Node;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Exact geometry of sequence diagrams (issue #273). With the renderer's constants (lane 220,
 * margin 80, header 170 x 58 at y 40, first row at y 130, 54 between rows), lane n's centre is
 * 190 + 220 n unless a long label widens a gap. A call tree starts with a row naming its entry
 * method, so its first message is on row 1, at y 184.
 */
class SequenceDiagramGeometryTest {

    private final SvgRenderer svg = new SvgRenderer();
    private final SequenceDiagramRenderer renderer = new SequenceDiagramRenderer(svg);

    /** A.run calls B.find (1), then itself through A.helper (2). */
    private static Graph twoLanes() {
        Graph graph = new Graph();
        graph.addNode(new Node("A.run", "METHOD", "run"));
        graph.addNode(new Node("B.find", "METHOD", "find"));
        graph.addNode(new Node("A.helper", "METHOD", "helper"));
        graph.addEdge(call("c1", "A.run", "B.find", "1"));
        graph.addEdge(call("c2", "A.run", "A.helper", "2"));
        return graph;
    }

    @Test
    void lanesLifelinesAndHeadersSitAtTheirLaneCentres() {
        String out = renderer.render(twoLanes(), null);

        assertTrue(out.contains("width=\"960\" height=\"560\""), "small diagrams keep the minimum canvas");
        // lifelines from under the headers (40 + 58) to 130 + 3 * 54 + 50
        assertTrue(out.contains("<line x1=\"190.0\" y1=\"98.0\" x2=\"190.0\" y2=\"342.0\""));
        assertTrue(out.contains("<line x1=\"410.0\" y1=\"98.0\" x2=\"410.0\" y2=\"342.0\""));
        assertTrue(out.contains("<g id=\"A\">\n  <title>A</title>\n  <rect class=\"node-rect\" x=\"105.0\" y=\"40.0\" width=\"170.0\" height=\"58.0\" rx=\"6\" fill=\"url(#grad-CLASS)\" stroke=\"#374151\""), out);
        assertTrue(out.contains("<g id=\"B\">"));
    }

    @Test
    void aCallIsAnArrowBetweenTheEdgesOfTwoActivationBars() {
        String out = renderer.render(twoLanes(), null);

        assertTrue(out.contains("x1=\"195.0\" y1=\"184.0\" x2=\"405.0\" y2=\"184.0\" stroke=\"#92400e\" stroke-width=\"1.6\" marker-end=\"url(#seq-marker-call)\""), out);
        assertTrue(out.contains("x=\"300.0\" y=\"175.0\" text-anchor=\"middle\""), "label centred, 9px above");
        assertTrue(out.contains(">1: find</text>"));
        // activation bars: 10 wide, 26 tall, starting a quarter of their height above the arrow
        assertTrue(out.contains("<rect x=\"405.0\" y=\"177.5\" width=\"10.0\" height=\"26.0\""), out);
    }

    @Test
    void aSelfCallIsALoopToTheRightOfItsLifeline() {
        String out = renderer.render(twoLanes(), null);

        // from the caller's bar back to the callee's, which is nested 5px to its right and starts where the loop lands
        assertTrue(out.contains("d=\"M195.0 238.0 C231.0 233.0 231.0 267.3 200.0 262.3\""), out);
        assertTrue(out.contains("<rect x=\"190.0\" y=\"255.8\" width=\"10.0\" height=\"18.0\""),
                "ends at 273.8, above a separator at 238 + 54 - 16 = 276");
        assertTrue(out.contains("x=\"235.0\" y=\"242.0\" text-anchor=\"start\""));
        assertTrue(out.contains(">2: helper</text>"));
    }

    @Test
    void aCallBackToAnEarlierLanePointsLeft() {
        Graph graph = new Graph();
        graph.addNode(new Node("A.run", "METHOD", "run"));
        graph.addNode(new Node("B.find", "METHOD", "find"));
        graph.addNode(new Node("A.back", "METHOD", "back"));
        graph.addEdge(call("c1", "A.run", "B.find", "1"));
        graph.addEdge(call("c2", "B.find", "A.back", "1"));

        String out = renderer.render(graph, null);

        // A.run is still active, so A.back's bar is nested and the arrow stops at its right edge
        assertTrue(out.contains("x1=\"405.0\" y1=\"238.0\" x2=\"200.0\" y2=\"238.0\""), out);
    }

    /** Only the callee had a bar, 26px tall whatever it did, so nothing showed who was calling (#314). */
    @Test
    void anActivationBarSpansEverythingTheMethodDoes() {
        Graph graph = new Graph();
        for (String id : List.of("A.run", "B.find", "C.load", "B.other")) {
            graph.addNode(new Node(id, "METHOD", id.substring(2)));
        }
        graph.addEdge(call("c1", "A.run", "B.find", "1"));
        graph.addEdge(call("c2", "B.find", "C.load", "1"));
        graph.addEdge(call("c3", "A.run", "B.other", "2"));

        String out = renderer.render(graph, null);

        // rows: 0 entry, 1 find, 2 load, 3 other
        assertTrue(out.contains("<rect x=\"185.0\" y=\"123.5\" width=\"10.0\" height=\"188.0\""), "A.run: rows 0 to 3" + out);
        assertTrue(out.contains("<rect x=\"405.0\" y=\"177.5\" width=\"10.0\" height=\"80.0\""), "B.find: rows 1 to 2");
        assertTrue(out.contains("<rect x=\"625.0\" y=\"231.5\" width=\"10.0\" height=\"26.0\""), "C.load: row 2");
    }

    /** Calls from every entry method started on a bare lifeline, with nothing between one tree and the next (#314). */
    @Test
    void eachCallTreeStartsWithItsEntryMethodAndIsSeparatedFromTheOneBefore() {
        Graph graph = twoLanes();
        graph.addNode(new Node("B.stop(int)", "METHOD", "stop"));
        graph.addNode(new Node("A.quiet", "METHOD", "quiet"));
        graph.addEdge(call("c3", "B.stop(int)", "A.helper", "1"));

        String out = renderer.render(graph, null);

        assertTrue(out.contains(">run</text>"), out);
        assertTrue(out.contains(">stop(int)</text>"));
        assertFalse(out.contains(">quiet</text>"), "a method that neither calls nor is called starts no tree");
        assertEquals(2, out.split("<g class=\"seq-entry\">", -1).length - 1);
        assertEquals(1, out.split("<line class=\"seq-separator\"", -1).length - 1, "a separator between the two trees only");
        // the second tree's entry is row 3, after entry, find and helper
        assertTrue(out.contains("<text x=\"410.0\" y=\"292.0\" text-anchor=\"middle\""), out);
    }

    /** A 56-character self-call label ran through the next lifeline (#314). */
    @Test
    void aLongLabelIsShortenedWithItsFullTextInATooltipAndTheLaneMakesRoomForIt() {
        Graph graph = new Graph();
        String overload = "A.run(Path,Path,boolean,String,boolean,Set,int,boolean)";
        graph.addNode(new Node("A.run(Path)", "METHOD", "run"));
        graph.addNode(new Node(overload, "METHOD", "run"));
        graph.addNode(new Node("B.find", "METHOD", "find"));
        graph.addEdge(call("c1", "A.run(Path)", overload, "1"));
        graph.addEdge(call("c2", "A.run(Path)", "B.find", "2"));

        String out = renderer.render(graph, null);

        String shown = "1: run(Path,Path,boolean,String,…)";
        assertTrue(out.contains(">" + shown + "<title>1: run(Path,Path,boolean,String,boolean,Set,int,boolean)</title></text>"), out);
        java.util.regex.Matcher lane = java.util.regex.Pattern.compile("<line x1=\"([0-9.]+)\" y1=\"98.0\"").matcher(out);
        assertTrue(lane.find() && lane.find(), "two lifelines");
        double labelEnd = 235 + shown.length() * 5.8;
        assertTrue(Double.parseDouble(lane.group(1)) - 5 > labelEnd, "B's bar starts after the label ends at " + labelEnd);
    }

    /** Reading a lifeline's name in a 19,660px diagram meant scrolling back to the top (#314). */
    @Test
    void aTallDiagramRepeatsItsHeadersAtTheBottomOfTheLifelines() {
        assertFalse(renderer.render(twoLanes(), null).contains("data-node="), "a short diagram shows them once");
        Graph graph = new Graph();
        graph.addNode(new Node("A.run", "METHOD", "run"));
        for (int i = 1; i <= 25; i++) {
            graph.addNode(new Node("B.m" + i, "METHOD", "m" + i));
            graph.addEdge(call("c" + i, "A.run", "B.m" + i, String.valueOf(i)));
        }

        String out = renderer.render(graph, null);

        // lifelines end at 130 + 26 * 54 + 50 = 1584, and the canvas holds a header below them
        assertTrue(out.contains("height=\"1736\""), "1584 + 58 + 60 + 34");
        assertTrue(out.contains("<g data-node=\"A\">\n  <title>A</title>\n  <rect class=\"node-rect\" x=\"105.0\" y=\"1584.0\""), out);
        assertEquals(2, out.split("<g id=\"[AB]\">", -1).length - 1, "ids stay unique");
        assertTrue(out.contains("n.id || n.getAttribute('data-node')"), "hovering a bottom header highlights like the top one");
    }

    @Test
    void anExceptionIsADashedRedArrowToItsOwnLaneWhereItIsThrown() {
        Graph graph = twoLanes();
        graph.addNode(new Node("exception:Boom", "EXCEPTION", "Boom"));
        graph.addEdge(new Edge("x1", "B.find", "exception:Boom", "EXCEPTION_PROPAGATION"));
        graph.addEdge(new Edge("x2", "A.helper", "B.find", "EXCEPTION_PROPAGATION"));

        String out = renderer.render(graph, null);

        assertTrue(out.contains("<g id=\"exception:Boom\">\n  <title>Boom</title>"), "the exception lane is labelled without its prefix");
        assertTrue(out.contains("stroke=\"#dc2626\" stroke-width=\"1.6\" stroke-dasharray=\"6,3\" marker-end=\"url(#seq-marker-exc)\""));
        assertTrue(out.contains(">throws Boom</text>"));
        assertTrue(out.contains(">throws</text>"), "propagation to a caller has no type to name");
        // Boom right after the call to find that throws it (row 2), helper's call on row 3, and
        // the propagation that matches no drawn call after everything else (row 4)
        assertTrue(out.contains("x1=\"415.0\" y1=\"238.0\" x2=\"625.0\" y2=\"238.0\""), out);
        assertTrue(out.contains("x1=\"195.0\" y1=\"346.0\" x2=\"405.0\" y2=\"346.0\""), out);
        assertFalse(out.contains("<rect x=\"625.0\""), "an exception gets no activation bar");
    }

    @Test
    void participantsThatNeverSendOrReceiveAreDropped() {
        Graph graph = twoLanes();
        graph.addNode(new Node("Unused", "CLASS", "Unused"));
        graph.addNode(new Node("Api", "INTERFACE", "Api"));

        String out = renderer.render(graph, null);

        assertFalse(out.contains("<g id=\"Unused\">"));
        assertFalse(out.contains("<g id=\"Api\">"));
        List<SequenceDiagramRenderer.Participant> all = renderer.buildParticipants(graph);
        assertEquals(List.of("A", "B", "Unused", "Api"), all.stream().map(SequenceDiagramRenderer.Participant::id).toList());
        assertEquals("INTERFACE", all.get(3).type());
    }

    @Test
    void messagesFollowTheNumericSequenceNotTheTextOne() {
        Graph graph = new Graph();
        graph.addNode(new Node("A.run", "METHOD", "run"));
        for (int i = 1; i <= 10; i++) {
            graph.addNode(new Node("B.m" + i, "METHOD", "m" + i));
        }
        for (int i = 10; i >= 1; i--) {
            graph.addEdge(call("c" + i, "A.run", "B.m" + i, String.valueOf(i)));
        }

        List<SequenceDiagramRenderer.Message> messages = renderer.orderMessages(graph);

        assertEquals("2: m2", messages.get(1).label());
        assertEquals("10: m10", messages.get(9).label());
        String out = renderer.render(graph, null);
        // 130 + 11 * 54 + 50 + 60 + 34
        assertTrue(out.contains("height=\"868\""), "the canvas grows with the number of rows");
    }

    @Test
    void aWideDiagramGrowsPastTheMinimumWidth() {
        Graph graph = new Graph();
        graph.addNode(new Node("A.a", "METHOD", "a"));
        for (String p : List.of("B", "C", "D", "E")) {
            graph.addNode(new Node(p + ".x", "METHOD", "x"));
            graph.addEdge(call("c" + p, "A.a", p + ".x", "1"));
        }

        assertTrue(renderer.render(graph, null).contains("width=\"1260\""), "80 * 2 + 5 * 220");
    }

    @Test
    void anInterfaceParticipantKeepsItsHeaderStyle() {
        Graph graph = twoLanes();
        graph.getNodes().add(0, new Node("B", "INTERFACE", "B"));

        String out = renderer.render(graph, null);

        assertTrue(out.contains("fill=\"url(#grad-INTERFACE)\" stroke=\"#1d4ed8\""), out);
        assertTrue(out.contains(">«interface»</text>"));
    }

    @Test
    void aFrameSpansItsOwnersLanesAndStepsWithATab() {
        Graph graph = twoLanes();
        Group frame = new Group("g", "catch(IOException)");
        frame.addMember("B.find");
        frame.getProperties().put(Group.OWNER_PROPERTY, "A.run");
        graph.addGroup(frame);

        String out = renderer.render(graph, null);

        // lanes 0..1, row 1: x 190 - 85 - 14, y 184 - 18, width 220 + 170 + 28, height 54 + 20
        assertTrue(out.contains("<rect class=\"group-rect\" x=\"91.0\" y=\"166.0\" width=\"418.0\" height=\"74.0\""), out);
        assertTrue(out.contains("<rect x=\"91.0\" y=\"166.0\" width=\"138.0\" height=\"16\""), "tab 18 chars * 7 + 12 wide");
        assertTrue(out.contains("<text x=\"95.0\" y=\"177.0\""));
    }

    /** The caller's bar runs down the lane the tab starts in, and was drawn over its text. */
    @Test
    void aFramesTabIsDrawnOverTheActivationBars() {
        Graph graph = twoLanes();
        Group frame = new Group("g", "catch(IOException)");
        frame.addMember("B.find");
        graph.addGroup(frame);

        String out = renderer.render(graph, null);

        assertTrue(out.indexOf(">catch(IOException)</text>") > out.lastIndexOf("stroke=\"#92400e\" stroke-width=\"0.9\"/>\n<"), out);
        assertTrue(out.indexOf("class=\"group-rect\"") < out.indexOf("stroke-dasharray=\"6,4\""), "the frame itself stays at the bottom");
    }

    @Test
    void aFrameWithNoMatchingMessageIsNotDrawnAndAnUnlabelledOneShowsItsId() {
        Graph graph = twoLanes();
        Group none = new Group("g-none", "never");
        none.addMember("Nowhere.x");
        graph.addGroup(none);
        Group unlabelled = new Group("g-id", null);
        unlabelled.addMember("B.find");
        graph.addGroup(unlabelled);

        String out = renderer.render(graph, null);

        assertFalse(out.contains(">never</text>"));
        assertTrue(out.contains(">g-id</text>"));
    }

    @Test
    void theStylesheetCanBeReplaced() {
        assertTrue(renderer.render(twoLanes(), ".x{}").contains("<style>\n.x{}</style>"));
        assertTrue(renderer.render(twoLanes(), null).contains("<style>\n" + svg.defaultCss() + "</style>"));
    }

    @Test
    void idHelpersSplitOnTheLastDot() {
        assertEquals("a.B", SequenceDiagramRenderer.participantPrefix("a.B.run(String,int)"));
        assertEquals("run(String,int)", SequenceDiagramRenderer.simpleMethodName("a.B.run(String,int)"));
        assertEquals("solo", SequenceDiagramRenderer.participantPrefix("solo"));
        assertEquals("solo", SequenceDiagramRenderer.simpleMethodName("solo"));
        assertEquals(0, SequenceDiagramRenderer.safeInt(null));
        assertEquals(0, SequenceDiagramRenderer.safeInt("x"));
        assertEquals(7, SequenceDiagramRenderer.safeInt(" 7 "));
    }

    private static Edge call(String id, String from, String to, String label) {
        Edge edge = new Edge(id, from, to, "CALLS");
        edge.setLabel(label);
        return edge;
    }
}
