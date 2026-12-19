package se.deversity.codekarta.render;

import se.deversity.codekarta.render.EdgeRouter.Box;
import se.deversity.codekarta.render.EdgeRouter.Point;
import se.deversity.codekarta.render.EdgeRouter.Side;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.PriorityQueue;
import java.util.Queue;
import java.util.stream.DoubleStream;

/**
 * The channels between the boxes of a diagram, and the cheapest way through them.
 *
 * <p>Grid lines run beside every box, and a stretch of line that passes over a box is blocked.
 * {@link #find} is an A* search over what is left, where a bend costs {@link #BEND_COST} pixels and
 * a stretch another edge already uses costs its length again, so edges prefer few corners and lines
 * of their own. The search is bounded: {@link #MAX_STEPS} for the whole diagram, after which edges
 * get no way round rather than a slow one.
 */
final class RoutingGrid {

    /** Distances from a box at which lines run beside it. */
    private static final double[] OFFSETS = {16.0, 30.0, 44.0};
    /** Above this many boxes only the first offset is used; three make nine times the cells. */
    private static final int      MANY_BOXES = 150;
    private static final int      MAX_CELLS  = 1_000_000;
    private static final int      MAX_STEPS  = 4_000_000;
    private static final double   CLEARANCE  = 10.0;
    private static final double   BEND_COST  = 40.0;

    /** Where a port's edge can join the grid: {@code stub} is straight out from the port, {@code jog} along to the cell. */
    private record Anchor(int cell, Point stub, double cost, boolean jogs, boolean upright) {}

    private record Step(double estimate, int state) {}

    private final double[] offsets;
    private final double[] xs;
    private final double[] ys;
    /** By cell: whether the stretch to the next cell right, or down, is blocked, and how many edges use it. */
    private final BitSet blockedRight = new BitSet();
    private final BitSet blockedDown  = new BitSet();
    private final int[] usedRight;
    private final int[] usedDown;
    /** By state, a cell reached horizontally (even) or vertically (odd); the last state is the goal. */
    private final double[] cost;
    private final int[] previous;
    private final int[] visited;
    private int search;
    private int stepsLeft = MAX_STEPS;

    RoutingGrid(Collection<Box> boxes) {
        offsets = boxes.size() > MANY_BOXES ? new double[] {OFFSETS[0]} : OFFSETS.clone();
        xs = lines(boxes, true);
        ys = lines(boxes, false);
        int cells = (long) xs.length * ys.length > MAX_CELLS ? 0 : xs.length * ys.length;
        usedRight = new int[cells];
        usedDown = new int[cells];
        cost = new double[cells * 2 + 1];
        previous = new int[cells * 2 + 1];
        visited = new int[cells * 2 + 1];
        if (cells > 0) {
            boxes.forEach(this::block);
        }
    }

    private double[] lines(Collection<Box> boxes, boolean vertical) {
        return boxes.stream()
                .flatMapToDouble(box -> Arrays.stream(offsets).flatMap(offset -> vertical
                        ? DoubleStream.of(box.x() - offset, box.right() + offset)
                        : DoubleStream.of(box.y() - offset, box.bottom() + offset)))
                .sorted().distinct().toArray();
    }

    private int cell(int ix, int iy) {
        return iy * xs.length + ix;
    }

    private void block(Box box) {
        double left = box.x() - CLEARANCE;
        double right = box.right() + CLEARANCE;
        double top = box.y() - CLEARANCE;
        double bottom = box.bottom() + CLEARANCE;
        for (int iy = 0; iy < ys.length; iy++) {
            boolean rowInside = ys[iy] > top && ys[iy] < bottom;
            boolean nextBelow = iy + 1 < ys.length && ys[iy + 1] > top && ys[iy] < bottom;
            if (!rowInside && !nextBelow) continue;
            for (int ix = 0; ix < xs.length; ix++) {
                if (rowInside && ix + 1 < xs.length && xs[ix + 1] > left && xs[ix] < right) {
                    blockedRight.set(cell(ix, iy));
                }
                if (nextBelow && xs[ix] > left && xs[ix] < right) {
                    blockedDown.set(cell(ix, iy));
                }
            }
        }
    }

    /**
     * The corners of a way from {@code start}, leaving on side {@code out}, to {@code end}, entered
     * on side {@code in}; empty when there is none.
     */
    List<Point> find(Point start, Side out, Point end, Side in) {
        List<Anchor> starts = anchors(start, out);
        List<Anchor> goals = anchors(end, in);
        if (starts.isEmpty() || goals.isEmpty()) return List.of();
        search++;
        int goal = cost.length - 1;
        int reachedGoal = -1;
        Queue<Step> open = new PriorityQueue<>(
                Comparator.comparingDouble(Step::estimate).thenComparingInt(Step::state));
        for (int i = 0; i < starts.size(); i++) {
            Anchor a = starts.get(i);
            reach(a.cell * 2 + (a.jogs == a.upright ? 0 : 1), a.cost, -1 - i, end, open);
        }
        while (!open.isEmpty() && stepsLeft-- > 0) {
            Step step = open.poll();
            int state = step.state;
            if (state == goal) {
                return trace(start, starts, end, goals.get(reachedGoal), previous[goal]);
            }
            int at = state / 2;
            boolean vertical = state % 2 != 0;
            if (step.estimate > cost[state] + toGo(at, end) + 1e-6) continue; // reached cheaper since
            for (int i = 0; i < goals.size(); i++) {
                Anchor a = goals.get(i);
                if (a.cell != at) continue;
                boolean arrivesVertical = a.jogs != a.upright;
                double total = cost[state] + a.cost + (vertical == arrivesVertical ? 0 : BEND_COST);
                if (visited[goal] != search || total < cost[goal]) {
                    visited[goal] = search;
                    cost[goal] = total;
                    previous[goal] = state;
                    reachedGoal = i;
                    open.add(new Step(total, goal));
                }
            }
            int ix = at % xs.length;
            int iy = at / xs.length;
            if (ix + 1 < xs.length) move(state, at, at + 1, false, xs[ix + 1] - xs[ix], end, open);
            if (ix > 0) move(state, at - 1, at - 1, false, xs[ix] - xs[ix - 1], end, open);
            if (iy + 1 < ys.length) move(state, at, at + xs.length, true, ys[iy + 1] - ys[iy], end, open);
            if (iy > 0) move(state, at - xs.length, at - xs.length, true, ys[iy] - ys[iy - 1], end, open);
        }
        return List.of();
    }

    /** Steps to cell {@code to} along the stretch that starts at cell {@code stretch}, if it is free. */
    private void move(int state, int stretch, int to, boolean vertical, double length, Point end, Queue<Step> open) {
        if ((vertical ? blockedDown : blockedRight).get(stretch)) return;
        int used = (vertical ? usedDown : usedRight)[stretch];
        boolean turns = vertical == (state % 2 == 0);
        reach(to * 2 + (vertical ? 1 : 0), cost[state] + length * (1 + used) + (turns ? BEND_COST : 0), state, end, open);
    }

    private void reach(int state, double total, int from, Point end, Queue<Step> open) {
        if (visited[state] == search && cost[state] <= total) return;
        visited[state] = search;
        cost[state] = total;
        previous[state] = from;
        open.add(new Step(total + toGo(state / 2, end), state));
    }

    private double toGo(int cell, Point end) {
        return Math.abs(xs[cell % xs.length] - end.x()) + Math.abs(ys[cell / xs.length] - end.y());
    }

    /** Straight out from the port to each nearby line, then along it to the cells on either side. */
    private List<Anchor> anchors(Point port, Side side) {
        List<Anchor> anchors = new ArrayList<>();
        if (usedRight.length == 0) return anchors;
        boolean upright = side.dy != 0;
        for (double offset : offsets) {
            Point stub = new Point(port.x() + side.dx * offset, port.y() + side.dy * offset);
            int line = nearest(upright ? ys : xs, upright ? stub.y() : stub.x());
            double[] across = upright ? xs : ys;
            double position = upright ? stub.x() : stub.y();
            int after = Arrays.binarySearch(across, position);
            if (after >= 0) {
                anchors.add(new Anchor(upright ? cell(after, line) : cell(line, after), stub, offset, false, upright));
                continue;
            }
            after = -after - 1;
            if (after == 0 || after == across.length) continue;
            int stretch = upright ? cell(after - 1, line) : cell(line, after - 1);
            if ((upright ? blockedRight : blockedDown).get(stretch)) break; // a box this near blocks the rest too
            int used = (upright ? usedRight : usedDown)[stretch];
            for (int i = after - 1; i <= after; i++) {
                double jog = Math.abs(across[i] - position);
                anchors.add(new Anchor(upright ? cell(i, line) : cell(line, i), stub,
                        offset + jog * (1 + used) + BEND_COST, true, upright));
            }
        }
        return anchors;
    }

    private static int nearest(double[] lines, double at) {
        int i = Arrays.binarySearch(lines, at);
        return i >= 0 ? i : Math.min(lines.length - 1, -i - 1);
    }

    private List<Point> trace(Point start, List<Anchor> starts, Point end, Anchor goal, int last) {
        List<Point> points = new ArrayList<>(List.of(end, goal.stub));
        int state = last;
        int cell = last / 2;
        use(goal.stub, point(cell));
        points.add(point(cell));
        while (previous[state] >= 0) {
            state = previous[state];
            use(point(cell), point(state / 2));
            cell = state / 2;
            points.add(point(cell));
        }
        Point stub = starts.get(-1 - previous[state]).stub;
        use(point(cell), stub);
        points.add(stub);
        points.add(start);
        Collections.reverse(points);
        return points;
    }

    private Point point(int cell) {
        return new Point(xs[cell % xs.length], ys[cell / xs.length]);
    }

    /** Counts an edge on every stretch between two points of one line. */
    private void use(Point a, Point b) {
        boolean vertical = Math.abs(a.x() - b.x()) < Math.abs(a.y() - b.y());
        double[] lines = vertical ? ys : xs;
        double from = vertical ? Math.min(a.y(), b.y()) : Math.min(a.x(), b.x());
        double to = vertical ? Math.max(a.y(), b.y()) : Math.max(a.x(), b.x());
        int line = nearest(vertical ? xs : ys, vertical ? b.x() : b.y());
        for (int i = 0; i + 1 < lines.length; i++) {
            if (lines[i + 1] > from && lines[i] < to) {
                (vertical ? usedDown : usedRight)[vertical ? cell(line, i) : cell(i, line)]++;
            }
        }
    }
}
