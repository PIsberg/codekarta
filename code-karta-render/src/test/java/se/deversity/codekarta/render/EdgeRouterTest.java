package se.deversity.codekarta.render;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import se.deversity.codekarta.core.model.Edge;
import se.deversity.codekarta.render.EdgeRouter.Box;
import se.deversity.codekarta.render.EdgeRouter.Point;
import se.deversity.codekarta.render.EdgeRouter.Route;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Exact routes for small arrangements of 180x86 boxes; {@link EdgeRoutingTest} checks the same
 * rules on the drawn SVG. Lines run 16, 30 and 44px from each box, ports are at most 24px apart
 * and 28px from a corner, and corners are rounded by 8px.
 */
class EdgeRouterTest {

    private final Map<String, Box> boxes = new LinkedHashMap<>();
    private final List<Edge> edges = new ArrayList<>();

    // ------------------------------------------------------------------ straight or round

    /** The edge runs down x = 90 from y = 86 to 380; a box closer to it than 4px is in the way. */
    @ParameterizedTest
    @CsvSource({
        "94.5, 190, 200, 276, true",  // right of the line
        "93.5, 190, 200, 276, false",
        "-50, 190, 85.5, 276, true",  // left of it
        "-50, 190, 86.5, 276, false",
        "0, 500, 180, 586, true",     // on its extension, past the end
        "0, -300, 180, -200, true",   // and before the start
    })
    void aDownwardEdgeIsStraightUnlessABoxIsInTheWay(double x, double y, double right, double bottom, boolean straight) {
        box("a", 0, 0);
        box("c", 0, 380);
        boxes.put("b", new Box(x, y, right, bottom));
        edge("a", "c", null);

        assertEquals(straight, route().get(0).points().size() == 2);
    }

    /** The same along a row: y = 43 from x = 180 to 520. */
    @ParameterizedTest
    @CsvSource({
        "260, 47.5, 440, 130, true",
        "260, 46.5, 440, 130, false",
        "260, -50, 440, 38.5, true",
        "260, -50, 440, 39.5, false",
        "800, 0, 980, 86, true",
        "-300, 0, -120, 86, true",
    })
    void aSidewaysEdgeIsStraightUnlessABoxIsInTheWay(double x, double y, double right, double bottom, boolean straight) {
        box("a", 0, 0);
        box("c", 520, 0);
        boxes.put("b", new Box(x, y, right, bottom));
        edge("a", "c", null);

        assertEquals(straight, route().get(0).points().size() == 2);
    }

    /** From 90,86 to 690,386 the line falls 1 for every 2 across: at x = 400 it is at y = 241. */
    @ParameterizedTest
    @CsvSource({
        "400, 150, 500, 230, true",   // above the line, its nearest corner 400,230 about 10px off
        "400, 150, 500, 245, false",
        "300, 260, 400, 340, true",   // below it, corner 400,260
        "300, 238, 400, 340, false",
    })
    void aSlantedEdgeIsTestedAlongItsWholeLength(double x, double y, double right, double bottom, boolean straight) {
        box("a", 0, 0);
        box("c", 600, 386);
        boxes.put("b", new Box(x, y, right, bottom));
        edge("a", "c", null);

        assertEquals(straight, route().get(0).points().size() == 2);
    }

    @Test
    void aDetourDownAColumn() {
        box("a", 0, 0);
        box("b", 0, 190);
        box("c", 0, 380);
        edge("a", "c", "skip");

        Route route = route().get(0);

        // Out 44px, round the left side 16px from b, and in over the last 44px. The right side is
        // as short; the first found wins.
        assertEquals("M90.0 86.0 L90.0 122.0 Q90.0 130.0 82.0 130.0 L-8.0 130.0 Q-16.0 130.0 -16.0 138.0 "
                + "L-16.0 328.0 Q-16.0 336.0 -8.0 336.0 L82.0 336.0 Q90.0 336.0 90.0 344.0 L90.0 380.0", route.path());
        assertEquals(List.of(new Point(90, 86), new Point(90, 130), new Point(-16, 130),
                new Point(-16, 336), new Point(90, 336), new Point(90, 380)), route.points());
        assertEquals(new Point(-16, 233), route.label(), "half way along it");
    }

    @Test
    void aDetourAlongARow() {
        box("a", 0, 0);
        box("b", 260, 0);
        box("c", 520, 0);
        edge("a", "c", null);
        edge("c", "a", null);

        Map<Integer, Route> routes = route();

        for (Route route : routes.values()) {
            List<Point> p = route.points();
            assertEquals(6, p.size(), "out, along and in: " + p);
            double over = p.get(2).y();
            assertTrue(Math.abs(over + 16) < 0.01 || Math.abs(over - 102) < 0.01, "16px above or below the row: " + over);
            assertEquals(over, p.get(3).y(), 0.01);
        }
        assertNoSharedStretch(routes);
    }

    /** A box off to the right makes the left side the long way round. */
    @Test
    void theShorterWayRoundIsTaken() {
        box("a", 0, 0);
        boxes.put("wall", new Box(-400, 190, 140, 276));
        box("c", 0, 380);
        edge("a", "c", null);

        assertEquals(156.0, route().get(0).points().get(2).x(), "16px right of the wall");
    }

    @Test
    void edgesGoingTheSameWayDoNotShareALine() {
        box("a", 0, 0);
        box("b", 0, 190);
        box("c", 0, 380);
        for (int i = 0; i < 5; i++) {
            edge("a", "c", null);
        }

        Map<Integer, Route> routes = route();

        assertNoSharedStretch(routes);
        for (Route route : routes.values()) {
            for (Point p : route.points()) {
                assertTrue(p.x() >= -44 && p.x() <= 224 && p.y() >= 86 && p.y() <= 380, "stays near the boxes: " + p);
            }
        }
    }

    /** Two walls leave one gap, 60px wide, that is neither end's column. */
    @Test
    void aDetourUsesTheGapBetweenTwoBoxes() {
        box("a", 0, 0);
        boxes.put("left", new Box(-2000, 190, 400, 276));
        boxes.put("right", new Box(460, 190, 2000, 276));
        box("c", 0, 380);
        edge("a", "c", null);

        List<Point> points = route().get(0).points();

        assertTrue(points.stream().anyMatch(p -> p.x() >= 410 && p.x() <= 450), "through the gap: " + points);
    }

    @Test
    void anEdgeBoxedInIsDrawnStraight() {
        box("a", 0, 0);
        boxes.put("b", new Box(0, 90, 180, 376));
        box("c", 0, 380);
        edge("a", "c", null);

        assertEquals("M90.0 86.0 L90.0 380.0", route().get(0).path());
    }

    // ------------------------------------------------------------------ limits

    /** Above 150 boxes only the lines nearest each box are searched. */
    @Test
    void aLargeDiagramStillGetsDetours() {
        box("a", 0, 0);
        box("b", 0, 190);
        box("c", 0, 380);
        for (int i = 0; i < 150; i++) {
            box("far" + i, 2000 + (i % 15) * 260, (i / 15) * 190);
        }
        edge("a", "c", null);

        assertEquals(List.of(new Point(90, 86), new Point(90, 102), new Point(-16, 102),
                new Point(-16, 364), new Point(90, 364), new Point(90, 380)), route().get(0).points());
    }

    /** 600 boxes in no rows or columns would need 1200 x 1200 cells: too many, so no detours. */
    @Test
    void aDiagramTooLargeToSearchIsDrawnWithStraightEdges() {
        box("a", 0, 0);
        box("b", 0, 190);
        box("c", 0, 380);
        for (int i = 0; i < 600; i++) {
            box("far" + i, 2000 + i * 211, 1000 + i * 97);
        }
        edge("a", "c", null);

        assertEquals("M90.0 86.0 L90.0 380.0", route().get(0).path());
    }

    // ------------------------------------------------------------------ ports

    @Test
    void portsAre24pxApartAroundTheMiddle() {
        box("a", 0, 0);
        box("b", 0, 300);
        edge("a", "b", null);
        edge("a", "b", null);
        edge("b", "a", null);

        Map<Integer, Route> routes = route();

        assertEquals("M66.0 86.0 L66.0 300.0", routes.get(0).path());
        assertEquals("M90.0 86.0 L90.0 300.0", routes.get(1).path());
        assertEquals("M114.0 300.0 L114.0 86.0", routes.get(2).path(), "the way back has its own port");
    }

    /** 180px less 28px at each corner leaves 124 for 7 gaps; 86px leaves 30 for 2. */
    @Test
    void portsMoveCloserTogetherOnACrowdedSide() {
        box("a", 0, 0);
        box("below", 0, 300);
        for (int i = 0; i < 8; i++) {
            edge("a", "below", null);
        }
        box("beside", 400, 0);
        for (int i = 0; i < 3; i++) {
            edge("a", "beside", null);
        }

        Map<Integer, Route> routes = route();

        assertEquals(28.0, routes.get(0).points().get(0).x(), 0.001);
        assertEquals(28 + 124 / 7.0, routes.get(1).points().get(0).x(), 0.001);
        assertEquals(152.0, routes.get(7).points().get(0).x(), 0.001);
        assertEquals(new Point(180, 28), routes.get(8).points().get(0));
        assertEquals(new Point(180, 43), routes.get(9).points().get(0));
        assertEquals(new Point(400, 58), routes.get(10).points().get(1));
    }

    /** One pixel of overlap puts two boxes on the same row; touching rows are different rows. */
    @Test
    void anEdgeLeavesTheSideFacingTheOtherBox() {
        box("a", 0, 0);
        box("touching", 400, 86);
        box("overlapping", -400, 85);
        edge("a", "touching", null);
        edge("touching", "a", null);
        edge("a", "overlapping", null);

        Map<Integer, Route> routes = route();

        assertEquals(86.0, routes.get(0).points().get(0).y(), "down, though it is mostly sideways");
        assertEquals(86.0, routes.get(1).points().get(0).y(), "and up from its top");
        assertEquals(new Point(0, 43), routes.get(2).points().get(0), "left");
    }

    // ------------------------------------------------------------------ loops and labels

    @Test
    void aLoopStandsOutFromTheRightSideWithItsLabelBesideIt() {
        box("a", 0, 0);
        edge("a", "a", "retry");
        edge("a", "a", null);

        Map<Integer, Route> routes = route();

        assertEquals("M180.0 29.0 C224.0 29.0 224.0 57.0 180.0 57.0", routes.get(0).path());
        assertEquals(new Point(224 + 5 * 5.8 / 2, 43), routes.get(0).label());
        assertEquals(new Point(224, 43), routes.get(1).label());
    }

    /** Three edges 24px apart with 52px labels: the second and third move until 12px of text fits. */
    @Test
    void aLabelMovesAlongItsEdgeUntilItIsClear() {
        box("a", 0, 0);
        box("b", 0, 286);
        for (int i = 0; i < 3; i++) {
            edge("a", "b", "sameLabel");
        }

        Map<Integer, Route> routes = route();

        assertLabel(66, 186, routes.get(0).label()); // half way from 86 to 286
        assertLabel(90, 166, routes.get(1).label()); // 45% and 55% are 10px away, 40% is 20px
        assertLabel(114, 206, routes.get(2).label());
    }

    @Test
    void aLabelWithNowhereToGoStaysInTheMiddle() {
        box("a", 0, 0);
        box("b", 0, 92);
        edge("a", "b", "wide");

        assertLabel(90, 89, route().get(0).label()); // a 6px gap cannot hold 12px of text
    }

    @Test
    void anEdgeToAnUnplacedBoxHasNoRoute() {
        box("a", 0, 0);
        box("b", 0, 300);
        edge("a", "gone", null);
        edge("gone", "a", null);
        edge("a", "b", null);

        assertEquals(java.util.Set.of(2), route().keySet());
    }

    // ------------------------------------------------------------------ helpers

    private void box(String id, double x, double y) {
        boxes.put(id, new Box(x, y, x + 180, y + 86));
    }

    private void edge(String from, String to, String label) {
        Edge edge = new Edge("e" + edges.size(), from, to, "HAS");
        edge.setLabel(label);
        edges.add(edge);
    }

    private Map<Integer, Route> route() {
        return new EdgeRouter(boxes).route(edges, Edge::getLabel);
    }

    private static void assertLabel(double x, double y, Point label) {
        assertEquals(x, label.x(), 0.001);
        assertEquals(y, label.y(), 0.001);
    }

    /** No two routes run along one another; crossing is fine. */
    private static void assertNoSharedStretch(Map<Integer, Route> routes) {
        List<Route> all = List.copyOf(routes.values());
        for (int i = 0; i < all.size(); i++) {
            for (int j = i + 1; j < all.size(); j++) {
                for (int m = 1; m < all.get(i).points().size(); m++) {
                    for (int n = 1; n < all.get(j).points().size(); n++) {
                        Box p = span(all.get(i).points().get(m - 1), all.get(i).points().get(m));
                        Box q = span(all.get(j).points().get(n - 1), all.get(j).points().get(n));
                        double wide = Math.min(p.right(), q.right()) - Math.max(p.x(), q.x());
                        double high = Math.min(p.bottom(), q.bottom()) - Math.max(p.y(), q.y());
                        assertFalse(wide > 0.5 && Math.abs(high) < 0.01 || high > 0.5 && Math.abs(wide) < 0.01,
                                "edges " + i + " and " + j + " share " + p + " and " + q);
                    }
                }
            }
        }
    }

    private static Box span(Point a, Point b) {
        return new Box(Math.min(a.x(), b.x()), Math.min(a.y(), b.y()), Math.max(a.x(), b.x()), Math.max(a.y(), b.y()));
    }
}
