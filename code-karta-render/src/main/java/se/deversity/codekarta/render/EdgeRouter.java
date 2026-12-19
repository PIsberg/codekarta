package se.deversity.codekarta.render;

import org.jspecify.annotations.Nullable;
import se.deversity.codekarta.core.model.Edge;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;

/**
 * Where the edges of a class, module or state diagram run, given where its boxes are.
 *
 * <p>An edge leaves the side of its source that faces the target, and edges sharing a side are
 * spread along it in the order of the boxes they lead to, so they neither start on one pixel nor
 * cross on the way out. The line is straight when nothing is in the way, and otherwise goes round
 * the other boxes on a {@link RoutingGrid}. Labels are placed last, each at the point nearest the
 * middle of its edge that is clear of every box and of the labels before it.
 *
 * <p>This works from the drawn boxes, not from a layout engine's own routes, so both engines get
 * the same result and the graph IR needs no field for bend points.
 */
final class EdgeRouter {

    record Point(double x, double y) {}

    record Box(double x, double y, double right, double bottom) {
        double cx() { return (x + right) / 2; }

        double cy() { return (y + bottom) / 2; }

        boolean overlaps(Box other) {
            return x < other.right && other.x < right && y < other.bottom && other.y < bottom;
        }
    }

    /** Which side of its box an edge attaches to, and the direction it leaves in. */
    enum Side {
        TOP(0, -1), BOTTOM(0, 1), LEFT(-1, 0), RIGHT(1, 0);

        final int dx;
        final int dy;

        Side(int dx, int dy) {
            this.dx = dx;
            this.dy = dy;
        }
    }

    /**
     * A drawn edge.
     *
     * @param path   the SVG path data
     * @param points the path's corners, for measuring how much canvas it needs
     * @param label  the centre of the label
     */
    record Route(String path, List<Point> points, Point label) {}

    private record Link(Edge edge, Box from, Box to, Side out, Side in) {}

    /** One end of a link, waiting for its place along the side it attaches to. */
    private record End(int link, boolean leaving, Box box, Side side, Box other) {}

    private static final double PORT_GAP      = 24.0;
    /** Kept free at each end of a side: the corner radius of a state box. */
    private static final double PORT_INSET    = 28.0;
    private static final double CLEARANCE     = 4.0;
    private static final double CORNER        = 8.0;
    private static final double LOOP_W        = 44.0;
    private static final double LOOP_H        = 14.0;
    /** Estimated size of 10px label text. */
    private static final double LABEL_CHAR_W  = 5.8;
    private static final double LABEL_H       = 12.0;

    private final Map<String, Box> boxes;
    private final List<Box> labels = new ArrayList<>();
    private @Nullable RoutingGrid grid;

    /** @param boxes every drawn box by node id, at the size it is drawn */
    EdgeRouter(Map<String, Box> boxes) {
        this.boxes = boxes;
    }

    /** The route of each edge by its position in {@code edges}; an edge with an undrawn end has none. */
    Map<Integer, Route> route(List<Edge> edges, Function<Edge, @Nullable String> labelOf) {
        Map<Integer, Link> links = new LinkedHashMap<>();
        for (int i = 0; i < edges.size(); i++) {
            Edge edge = edges.get(i);
            Box from = boxes.get(edge.getSourceId());
            Box to = boxes.get(edge.getTargetId());
            if (from != null && to != null) {
                Side out = facing(from, to);
                links.put(i, new Link(edge, from, to, out, facing(to, from)));
            }
        }
        Map<End, Point> ports = ports(links);

        Map<Integer, Route> routes = new LinkedHashMap<>();
        links.forEach((i, link) -> {
            Route route;
            String label = labelOf.apply(link.edge);
            if (isLoop(link)) {
                route = loop(link.from, label);
            } else {
                Point start = ports.get(leaving(i, link));
                Point end = ports.get(entering(i, link));
                List<Point> line = line(link, start, end);
                route = new Route(path(line), line, labelPoint(line, label));
            }
            routes.put(i, route);
        });
        return routes;
    }

    private static boolean isLoop(Link link) {
        return link.edge.getSourceId().equals(link.edge.getTargetId());
    }

    /** Top or bottom when the boxes are on different rows, however far apart they are sideways. */
    private static Side facing(Box box, Box other) {
        if (other.y >= box.bottom) return Side.BOTTOM;
        if (other.bottom <= box.y) return Side.TOP;
        return other.cx() >= box.cx() ? Side.RIGHT : Side.LEFT;
    }

    // ------------------------------------------------------------------ ports

    private static End leaving(int i, Link link) {
        return new End(i, true, link.from, link.out, link.to);
    }

    private static End entering(int i, Link link) {
        return new End(i, false, link.to, link.in, link.from);
    }

    private static Map<End, Point> ports(Map<Integer, Link> links) {
        Map<String, List<End>> sides = new LinkedHashMap<>();
        links.forEach((i, link) -> {
            if (isLoop(link)) return;
            sides.computeIfAbsent(link.out + " " + link.edge.getSourceId(), k -> new ArrayList<>()).add(leaving(i, link));
            sides.computeIfAbsent(link.in + " " + link.edge.getTargetId(), k -> new ArrayList<>()).add(entering(i, link));
        });
        Map<End, Point> ports = new LinkedHashMap<>();
        for (List<End> ends : sides.values()) {
            Side side = ends.get(0).side;
            Box box = ends.get(0).box;
            boolean upright = side.dx != 0;
            // By where the other boxes are. Of two in one line, the further one's edge comes round the
            // nearer box, on the side of the line this box is on, so it attaches further out. The sort
            // is stable, so parallel edges keep one order at both ends and do not cross.
            ends.sort(Comparator.<End>comparingDouble(end -> upright ? end.other.cy() : end.other.cx())
                    .thenComparingDouble(end -> outward(end, upright)));
            double length = upright ? box.bottom - box.y : box.right - box.x;
            double usable = Math.max(0, length - 2 * PORT_INSET);
            double gap = ends.size() > 1 ? Math.min(PORT_GAP, usable / (ends.size() - 1)) : 0;
            for (int k = 0; k < ends.size(); k++) {
                double shift = (k - (ends.size() - 1) / 2.0) * gap;
                ports.put(ends.get(k), switch (side) {
                    case TOP    -> new Point(box.cx() + shift, box.y);
                    case BOTTOM -> new Point(box.cx() + shift, box.bottom);
                    case LEFT   -> new Point(box.x, box.cy() + shift);
                    case RIGHT  -> new Point(box.right, box.cy() + shift);
                });
            }
        }
        return ports;
    }

    /** How far away the other box is, negative when this box is before it along the side. */
    private static double outward(End end, boolean upright) {
        double dx = end.box.cx() - end.other.cx();
        double dy = end.box.cy() - end.other.cy();
        return upright ? Math.signum(dy) * Math.abs(dx) : Math.signum(dx) * Math.abs(dy);
    }

    // ------------------------------------------------------------------ lines

    private List<Point> line(Link link, Point start, Point end) {
        List<Point> straight = List.of(start, end);
        boolean clear = boxes.values().stream()
                .filter(box -> !box.equals(link.from) && !box.equals(link.to))
                .noneMatch(box -> crosses(start, end, box));
        if (clear) return straight;
        if (grid == null) grid = new RoutingGrid(boxes.values());
        List<Point> around = corners(grid.find(start, link.out, end, link.in));
        // No way round, because the boxes are too close together: a crossing edge beats no edge.
        return around.isEmpty() ? straight : around;
    }

    /** Whether the segment comes within {@link #CLEARANCE} of the box (Liang-Barsky clipping). */
    private static boolean crosses(Point a, Point b, Box box) {
        double[] range = {0, 1};
        return clip(a.x, b.x - a.x, box.x - CLEARANCE, box.right + CLEARANCE, range)
                && clip(a.y, b.y - a.y, box.y - CLEARANCE, box.bottom + CLEARANCE, range);
    }

    /** Narrows {@code range} to the part of the segment between {@code lo} and {@code hi} on one axis. */
    private static boolean clip(double from, double delta, double lo, double hi, double[] range) {
        if (Math.abs(delta) < 1e-9) return from > lo && from < hi;
        double t1 = (lo - from) / delta;
        double t2 = (hi - from) / delta;
        range[0] = Math.max(range[0], Math.min(t1, t2));
        range[1] = Math.min(range[1], Math.max(t1, t2));
        return range[0] < range[1];
    }

    /** {@code points} without repeats and without the ones a line runs straight through. */
    private static List<Point> corners(List<Point> points) {
        List<Point> kept = new ArrayList<>();
        for (Point p : points) {
            if (!kept.isEmpty() && distance(kept.get(kept.size() - 1), p) < 0.05) continue;
            while (kept.size() > 1 && inLine(kept.get(kept.size() - 2), kept.get(kept.size() - 1), p)) {
                kept.remove(kept.size() - 1);
            }
            kept.add(p);
        }
        return kept;
    }

    private static boolean inLine(Point a, Point b, Point c) {
        return Math.abs((b.x - a.x) * (c.y - a.y) - (b.y - a.y) * (c.x - a.x)) < 1e-6;
    }

    private static double distance(Point a, Point b) {
        return Math.hypot(b.x - a.x, b.y - a.y);
    }

    private static Point along(Point a, Point b, double distance) {
        double t = distance / Math.max(1e-9, distance(a, b));
        return new Point(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t);
    }

    /** The line as path data, its corners rounded. */
    private static String path(List<Point> line) {
        StringBuilder d = new StringBuilder("M").append(xy(line.get(0)));
        for (int i = 1; i < line.size() - 1; i++) {
            Point corner = line.get(i);
            Point before = line.get(i - 1);
            Point after = line.get(i + 1);
            double r = Math.min(CORNER, Math.min(distance(before, corner), distance(corner, after)) / 2);
            d.append(" L").append(xy(along(corner, before, r)))
             .append(" Q").append(xy(corner)).append(' ').append(xy(along(corner, after, r)));
        }
        return d.append(" L").append(xy(line.get(line.size() - 1))).toString();
    }

    private static String xy(Point p) {
        return String.format(Locale.ROOT, "%.1f %.1f", p.x, p.y);
    }

    /** A transition from a state to itself: a loop on the box's right side. */
    private Route loop(Box box, @Nullable String label) {
        double x = box.right;
        Point top = new Point(x, box.cy() - LOOP_H);
        Point bottom = new Point(x, box.cy() + LOOP_H);
        Point outTop = new Point(x + LOOP_W, top.y);
        Point outBottom = new Point(x + LOOP_W, bottom.y);
        String path = "M" + xy(top) + " C" + xy(outTop) + " " + xy(outBottom) + " " + xy(bottom);
        double textW = label == null ? 0 : label.length() * LABEL_CHAR_W;
        Point text = new Point(x + LOOP_W + textW / 2, box.cy());
        labels.add(labelBox(text, textW));
        return new Route(path, List.of(top, outTop, outBottom, bottom), text);
    }

    // ------------------------------------------------------------------ labels

    static Box labelBox(Point centre, double width) {
        return new Box(centre.x - width / 2, centre.y - LABEL_H / 2, centre.x + width / 2, centre.y + LABEL_H / 2);
    }

    static double labelWidth(String label) {
        return label.length() * LABEL_CHAR_W;
    }

    private Point labelPoint(List<Point> line, @Nullable String label) {
        Point middle = at(line, 0.5);
        if (label == null) return middle;
        for (int step = 0; step < 19; step++) { // 0.5, 0.45, 0.55, 0.4, ... 0.05, 0.95
            double fraction = 0.5 + (step % 2 == 0 ? 1 : -1) * ((step + 1) / 2) * 0.05;
            Point p = at(line, fraction);
            Box text = labelBox(p, labelWidth(label));
            if (boxes.values().stream().noneMatch(text::overlaps) && labels.stream().noneMatch(text::overlaps)) {
                labels.add(text);
                return p;
            }
        }
        labels.add(labelBox(middle, labelWidth(label)));
        return middle;
    }

    /** The point {@code fraction} of the way along the line, by length. */
    private static Point at(List<Point> line, double fraction) {
        double length = 0;
        for (int i = 1; i < line.size(); i++) {
            length += distance(line.get(i - 1), line.get(i));
        }
        double left = length * fraction;
        for (int i = 1; i < line.size(); i++) {
            double step = distance(line.get(i - 1), line.get(i));
            if (left <= step) return along(line.get(i - 1), line.get(i), left);
            left -= step;
        }
        return line.get(line.size() - 1);
    }
}
