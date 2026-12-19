package se.deversity.codekarta.render;

import se.deversity.codekarta.core.model.Edge;
import se.deversity.codekarta.core.model.Graph;
import se.deversity.codekarta.core.model.Group;
import se.deversity.codekarta.core.model.Node;
import org.jspecify.annotations.Nullable;
import se.deversity.vibetags.annotations.AIArchitecture;
import se.deversity.vibetags.annotations.AIContext;
import se.deversity.vibetags.annotations.AIKeepInSync;
import se.deversity.vibetags.annotations.AIParallelTests;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Renders interaction (sequence / exception-flow) diagrams in the classic UML style:
 * participant header boxes across the top (and the bottom of a tall diagram), dashed lifelines down,
 * the entry method of each call tree, horizontal message arrows ordered by call-sequence label,
 * activation bars spanning what a method does, and try/catch region frames.
 *
 * Invoked automatically by {@link SvgRenderer} when {@link SvgRenderer#isInteractionGraph}
 * returns {@code true}.
 */
@AIContext(
    focus = "Participants are derived from METHOD node-id prefixes (before last dot). Messages are DFS-ordered by integer CALLS label from entry methods (no incoming CALLS), each tree opening with a row that names its entry method, and each EXCEPTION_PROPAGATION following the call it comes out of. EXCEPTION nodes (id prefix 'exception:') are pinned last. Groups become UML region frames spanning the Y-range of their member messages.",
    avoids = "Reading Node.x/y from the Graph — this renderer ignores BFS coordinates entirely and computes its own lane geometry from LANE_W, participant index and label widths."
)
@AIArchitecture(belongsTo = "render", cannotReference = {"input", "layout", "cli"})
@AIParallelTests(reason = "SequenceDiagramRendererTest constructs a fresh Graph per case and asserts on returned SVG strings. No shared fixture, no temp files, no fixed ports — keep it that way so the suite stays safe under Surefire forkCount > 1.")
class SequenceDiagramRenderer {

    private static final double LANE_W          = 220.0;
    private static final double MARGIN_X        = 80.0;
    private static final double MARGIN_TOP      = 40.0;
    private static final double HEADER_W        = 170.0;
    private static final double HEADER_H        = 58.0;
    private static final double LIFELINE_EXTRA  = 50.0;
    private static final double STEP_GAP        = 54.0;
    private static final double DIAGRAM_OFFSET  = 32.0;
    private static final double ACTIVATION_W    = 10.0;
    private static final double ACTIVATION_H    = 26.0;
    private static final double LABEL_OFFSET    = 9.0;
    /** How far right a bar sits of the one it is nested in, on the same lifeline. */
    private static final double NEST_OFFSET     = 5.0;
    /** A self-call's arrow lands this fraction of a row below where it leaves. */
    private static final double LOOP_ROWS       = 0.45;
    private static final double LOOP_W          = 36.0;
    /** Taken off a bar that ends in a self-call, so that it stays above the next tree's separator. */
    private static final double LOOP_TRIM       = 8.0;
    /** Width of a character of the 10px message font, on the wide side. */
    private static final double LABEL_CHAR_W    = 5.8;
    private static final double LABEL_GAP       = 12.0;
    private static final int    MAX_LABEL       = 40;
    /** Above this height the headers are repeated below the lifelines. */
    private static final double TALL_DIAGRAM    = 1500.0;

    private final SvgRenderer parent;

    SequenceDiagramRenderer(SvgRenderer parent) {
        this.parent = parent;
    }

    // ------------------------------------------------------------------ public entry

    String render(Graph graph, @Nullable String cssOverride) {
        CallWalk          walk     = walk(graph);
        List<Message>     messages = walk.messages;
        List<Participant> lanes    = placeLanes(pruneUnreferenced(buildParticipants(graph), messages), messages);

        double svgWidth  = Math.max(960.0, rightEdge(lanes, messages) + MARGIN_X);
        double diagramY  = MARGIN_TOP + HEADER_H + DIAGRAM_OFFSET;
        double lifelineBottom = diagramY + Math.max(1, walk.row) * STEP_GAP + LIFELINE_EXTRA;
        double svgHeight = Math.max(560.0, lifelineBottom + 60 + SvgRenderer.ATTRIBUTION_H);
        boolean tall     = svgHeight > TALL_DIAGRAM;
        if (tall) {
            svgHeight += HEADER_H;
        }

        StringBuilder sb = new StringBuilder();
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
        sb.append(String.format(Locale.ROOT,
            "<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"%.0f\" height=\"%.0f\" " +
            "viewBox=\"0 0 %.0f %.0f\">\n",
            svgWidth, svgHeight, svgWidth, svgHeight));

        sb.append("<defs>\n");
        sb.append("<style>\n").append(cssOverride != null ? cssOverride : parent.defaultCss()).append("</style>\n");
        sb.append(SvgRenderer.dropShadowFilter());
        sb.append(SvgRenderer.buildGradients());
        sb.append(SvgRenderer.dotGridPattern());
        sb.append(seqMarkers());
        sb.append("</defs>\n");

        sb.append(String.format(Locale.ROOT,
            "<rect width=\"%.0f\" height=\"%.0f\" fill=\"#f9fafb\"/>\n", svgWidth, svgHeight));
        sb.append(String.format(Locale.ROOT,
            "<rect width=\"%.0f\" height=\"%.0f\" fill=\"url(#dotGrid)\"/>\n", svgWidth, svgHeight));

        // 1. Group frames (bottom layer)
        List<Frame> frames = graph.getGroups().stream()
                .map(group -> renderFrame(group, messages, lanes, diagramY))
                .filter(Objects::nonNull)
                .toList();
        frames.forEach(frame -> sb.append(frame.box));

        // 2. Lifelines
        for (Participant p : lanes) {
            double lx = p.x();
            sb.append(String.format(Locale.ROOT,
                "<line x1=\"%.1f\" y1=\"%.1f\" x2=\"%.1f\" y2=\"%.1f\" " +
                "stroke=\"#9ca3af\" stroke-width=\"1.2\" stroke-dasharray=\"6,4\"/>\n",
                lx, MARGIN_TOP + HEADER_H, lx, lifelineBottom));
        }

        // 3. Activation bars, outer ones first so that a nested bar stays visible
        for (Activation bar : walk.activations.stream().sorted(Comparator.comparingInt(Activation::depth)).toList()) {
            Participant on = participantFor(bar.methodId, lanes);
            if (on != null) {
                sb.append(String.format(Locale.ROOT,
                    "<rect x=\"%.1f\" y=\"%.1f\" width=\"%.1f\" height=\"%.1f\" " +
                    "fill=\"#ffffff\" stroke=\"#92400e\" stroke-width=\"0.9\"/>\n",
                    on.x() - ACTIVATION_W / 2 + bar.depth * NEST_OFFSET,
                    diagramY + bar.fromRow * STEP_GAP - ACTIVATION_H / 4.0,
                    ACTIVATION_W, (bar.toRow - bar.fromRow) * STEP_GAP + ACTIVATION_H
                            - (bar.toRow % 1 > 0 ? LOOP_TRIM : 0)));
            }
        }

        // A frame's tab starts on its leftmost lane, where the caller's bar would cover it.
        frames.forEach(frame -> sb.append(frame.tab));

        // 4. Messages (arrows)
        for (Message msg : messages) {
            sb.append(renderMessage(msg, lanes, diagramY));
        }

        // 5. The entry method of each call tree
        for (Entry entry : walk.entries) {
            sb.append(renderEntry(entry, lanes, diagramY, svgWidth));
        }

        // 6. Participant headers (top layer — drawn last so they occlude lifelines)
        for (Participant p : lanes) {
            sb.append(renderHeader(p, MARGIN_TOP, "id"));
        }
        if (tall) {
            // Under data-node, not id: an id may occur once in a document.
            for (Participant p : lanes) {
                sb.append(renderHeader(p, lifelineBottom, "data-node"));
            }
        }

        // 7. The legend, in the space between the lifelines and the attribution
        Legend legend = legend(messages, !frames.isEmpty());
        double legendW = svgWidth - MARGIN_X;
        sb.append(legend.render(MARGIN_X / 2,
                svgHeight - SvgRenderer.ATTRIBUTION_H - legend.height(legendW) - 4, legendW));

        sb.append(parent.renderAttribution(svgWidth, svgHeight));
        sb.append(SvgRenderer.embeddedJs());
        sb.append("</svg>\n"); // see SvgRenderer#render — committed diagrams need the final newline
        return sb.toString();
    }

    // ------------------------------------------------------------------ participants

    List<Participant> buildParticipants(Graph graph) {
        // Maintain insertion order; CLASS/METHOD participants first, EXCEPTION last
        Map<String, String> seen = new LinkedHashMap<>();
        for (Node node : graph.getNodes()) {
            String type = node.getType() != null ? node.getType() : "CLASS";
            if ("METHOD".equals(type)) {
                String prefix = participantPrefix(node.getId());
                seen.putIfAbsent(prefix, "CLASS");
            } else if ("CLASS".equals(type) || "INTERFACE".equals(type)) {
                // An interface takes its lane where it is declared, exactly like a class, and keeps
                // its type so the header is drawn as an interface (issue #237).
                seen.putIfAbsent(node.getId(), type);
            }
        }

        List<Participant> result = new ArrayList<>();
        int lane = 0;
        for (Map.Entry<String, String> e : seen.entrySet()) {
            result.add(new Participant(e.getKey(), e.getKey(), e.getValue(), lane, defaultX(lane++)));
        }
        for (Node node : graph.getNodes()) {
            if ("EXCEPTION".equals(node.getType())) {
                String label = node.getId().startsWith("exception:")
                        ? node.getId().substring("exception:".length()) : node.getId();
                result.add(new Participant(node.getId(), label, "EXCEPTION", lane, defaultX(lane++)));
            }
        }
        return result;
    }

    /**
     * Drops participants that never send or receive a message — every CLASS
     * node in the graph becomes a candidate lane, but classes with no calls
     * would render as empty lifelines. Lanes are re-indexed to stay compact.
     * When there are no messages at all, the original list is kept so the
     * diagram still shows its participants.
     */
    private static List<Participant> pruneUnreferenced(List<Participant> participants,
                                                       List<Message> messages) {
        if (messages.isEmpty()) return participants;
        Set<Participant> referenced = new HashSet<>();
        for (Message m : messages) {
            Participant from = participantFor(m.fromId(), participants);
            Participant to   = participantFor(m.toId(),   participants);
            if (from != null) referenced.add(from);
            if (to   != null) referenced.add(to);
        }
        if (referenced.isEmpty()) return participants;
        List<Participant> kept = new ArrayList<>();
        int lane = 0;
        for (Participant p : participants) {
            if (referenced.contains(p)) {
                kept.add(new Participant(p.id(), p.label(), p.type(), lane, defaultX(lane++)));
            }
        }
        return kept;
    }

    // ------------------------------------------------------------------ message ordering

    /** The messages in the order they are drawn. */
    List<Message> orderMessages(Graph graph) {
        return walk(graph).messages;
    }

    @AIKeepInSync(
        mirrors = "se.deversity.codekarta.input.MultiFileSequenceParser#pruneToMaxDepth",
        reason = "Both decide where a call tree starts: a METHOD no other method calls (self-calls do not count), then, for a cycle nothing outside calls, its first method in graph order. The tiers cannot share code (input and render may not reference each other), so they are two copies; if they disagree, --max-depth keeps a tree the renderer never draws, or the reverse (issue #229).",
        enforcedBy = "SequenceDiagramRendererTest.aRecursiveEntryMethodStillStartsItsCallTree / aCycleWithNoOutsideCallerIsDrawnFromItsFirstMethod, and the MultiFileSequenceParserTest maxDepth twins")
    private static CallWalk walk(Graph graph) {
        CallWalk walk = new CallWalk(graph);

        // Entry points: methods no other method calls. Kept in step with
        // MultiFileSequenceParser.pruneToMaxDepth, which must agree on where a tree starts.
        for (Node n : graph.getNodes()) {
            if ("METHOD".equals(n.getType()) && !walk.calledByOthers.contains(n.getId())) {
                walk.startTree(n.getId());
            }
        }
        // A cycle nothing outside calls (a -> b -> a) has no entry point: start it from its
        // first method in graph order, which is deterministic because node order is.
        for (Node n : graph.getNodes()) {
            if ("METHOD".equals(n.getType()) && !walk.visitedNodes.contains(n.getId())
                    && walk.outgoing.containsKey(n.getId())) {
                walk.startTree(n.getId());
            }
        }
        // What is left propagates along no drawn call.
        for (Edge e : graph.getEdges()) {
            if ("EXCEPTION_PROPAGATION".equals(e.getType())) {
                walk.throwAlong(e, 0, 0);
            }
        }
        return walk;
    }

    /** Depth-first over the call trees, giving every entry method, call and exception a row of its own. */
    private static final class CallWalk {

        private final Map<String, List<Edge>> outgoing = new LinkedHashMap<>();
        private final Map<String, List<Edge>> thrown = new LinkedHashMap<>();
        private final Set<String> calledByOthers = new HashSet<>();
        private final Set<String> visitedNodes = new HashSet<>();
        private final Set<Edge> visitedEdges = Collections.newSetFromMap(new IdentityHashMap<>());
        /** Activations open right now, per participant. */
        private final Map<String, Integer> open = new HashMap<>();

        private final List<Message> messages = new ArrayList<>();
        private final List<Activation> activations = new ArrayList<>();
        private final List<Entry> entries = new ArrayList<>();
        private int row;
        /** Where the last message landed: its row, or a little below it for a self-call. */
        private double lastRow;

        CallWalk(Graph graph) {
            for (Edge e : graph.getEdges()) {
                if ("CALLS".equals(e.getType())) {
                    outgoing.computeIfAbsent(e.getSourceId(), k -> new ArrayList<>()).add(e);
                    // A self-call does not make a method a callee: a recursive method that nothing
                    // else calls is still where its call tree starts (issue #229).
                    if (!e.getSourceId().equals(e.getTargetId())) {
                        calledByOthers.add(e.getTargetId());
                    }
                } else if ("EXCEPTION_PROPAGATION".equals(e.getType())) {
                    thrown.computeIfAbsent(e.getSourceId(), k -> new ArrayList<>()).add(e);
                }
            }
            outgoing.values().forEach(list -> list.sort(Comparator.comparingInt(e -> safeInt(e.getLabel()))));
        }

        void startTree(String methodId) {
            boolean throwsOut = thrown.getOrDefault(methodId, List.of()).stream().anyMatch(CallWalk::leavesTheDiagram);
            if (!outgoing.containsKey(methodId) && !throwsOut) {
                return;
            }
            entries.add(new Entry(methodId, row));
            lastRow = row;
            activate(methodId, null, 0, row++);
        }

        /** Everything {@code methodId} does while active: its calls, then what it throws at its caller or out. */
        private void activate(String methodId, @Nullable String caller, int callerDepth, double fromRow) {
            String lifeline = participantPrefix(methodId);
            int depth = open.merge(lifeline, 1, Integer::sum) - 1;
            visitedNodes.add(methodId);
            for (Edge call : outgoing.getOrDefault(methodId, List.of())) {
                if (visitedEdges.add(call)) { // guard against cycles
                    call(call, depth);
                }
            }
            for (Edge e : thrown.getOrDefault(methodId, List.of())) {
                if (e.getTargetId().equals(caller)) {
                    throwAlong(e, depth, callerDepth);
                } else if (leavesTheDiagram(e)) {
                    throwAlong(e, depth, 0);
                }
            }
            activations.add(new Activation(methodId, fromRow, lastRow, depth));
            open.merge(lifeline, -1, Integer::sum);
        }

        private void call(Edge e, int depth) {
            String methodName = simpleMethodName(e.getTargetId());
            String seqNum     = e.getLabel() != null ? e.getLabel() : "";
            String from       = participantPrefix(e.getSourceId());
            String to         = participantPrefix(e.getTargetId());
            messages.add(new Message(e.getSourceId(), e.getTargetId(), row,
                    seqNum.isEmpty() ? methodName : seqNum + ": " + methodName, "CALLS",
                    depth, open.getOrDefault(to, 0)));
            lastRow = from.equals(to) ? row + LOOP_ROWS : row;
            row++;
            activate(e.getTargetId(), e.getSourceId(), depth, lastRow);
        }

        void throwAlong(Edge e, int fromDepth, int toDepth) {
            if (!visitedEdges.add(e)) {
                return;
            }
            String label = e.getLabel();
            if (label == null) {
                label = leavesTheDiagram(e) ? "throws " + e.getTargetId().substring("exception:".length()) : "throws";
            }
            messages.add(new Message(e.getSourceId(), e.getTargetId(), row, label, "EXCEPTION_PROPAGATION",
                    fromDepth, toDepth));
            lastRow = participantPrefix(e.getSourceId()).equals(participantPrefix(e.getTargetId()))
                    ? row + LOOP_ROWS : row;
            row++;
        }

        private static boolean leavesTheDiagram(Edge e) {
            return e.getTargetId().startsWith("exception:");
        }
    }

    // ------------------------------------------------------------------ rendering

    /** The method a call tree starts with, named on its lifeline, under a line parting it from the tree before. */
    private String renderEntry(Entry entry, List<Participant> participants, double diagramY, double svgWidth) {
        Participant on = participantFor(entry.methodId, participants);
        if (on == null) return "";
        double y = diagramY + entry.row * STEP_GAP;
        String name = simpleMethodName(entry.methodId);
        double w = Math.max(40, compactLabel(name).length() * LABEL_CHAR_W + 20);
        StringBuilder sb = new StringBuilder();
        if (entry.row > 0) {
            sb.append(String.format(Locale.ROOT,
                "<line class=\"seq-separator\" x1=\"%.1f\" y1=\"%.1f\" x2=\"%.1f\" y2=\"%.1f\" " +
                "stroke=\"#d1d5db\" stroke-width=\"1\"/>\n",
                MARGIN_X / 2, y - 16, svgWidth - MARGIN_X / 2, y - 16));
        }
        sb.append("<g class=\"seq-entry\">\n");
        sb.append(String.format(Locale.ROOT,
            "  <rect x=\"%.1f\" y=\"%.1f\" width=\"%.1f\" height=\"18\" rx=\"9\" " +
            "fill=\"#fffbeb\" stroke=\"#92400e\" stroke-width=\"0.9\"/>\n",
            on.x() - w / 2, y - 9, w));
        sb.append(String.format(Locale.ROOT,
            "  <text x=\"%.1f\" y=\"%.1f\" text-anchor=\"middle\" dominant-baseline=\"central\" " +
            "font-family=\"sans-serif\" font-size=\"10\" font-weight=\"bold\" fill=\"#92400e\">%s</text>\n",
            on.x(), y, labelText(name)));
        sb.append("</g>\n");
        return sb.toString();
    }

    private String renderHeader(Participant p, double top, String idAttribute) {
        double cx     = p.x();
        double x      = cx - HEADER_W / 2;
        String fill = "url(#grad-" + p.type + ")";
        if (!SvgRenderer.NODE_FILL.containsKey(p.type)) {
            fill = "url(#grad-CLASS)";
        }
        String stroke = SvgRenderer.NODE_STROKE.getOrDefault(p.type, "#374151");
        String stereo = SvgRenderer.STEREOTYPE.get(p.type);

        StringBuilder sb = new StringBuilder();
        sb.append(String.format(Locale.ROOT, "<g %s=\"%s\">\n", idAttribute, parent.escapeXml(p.id())));
        sb.append("  <title>").append(parent.escapeXml(p.label)).append("</title>\n");
        sb.append(String.format(Locale.ROOT,
            "  <rect class=\"node-rect\" x=\"%.1f\" y=\"%.1f\" width=\"%.1f\" height=\"%.1f\" " +
            "rx=\"6\" fill=\"%s\" stroke=\"%s\" stroke-width=\"1.8\" filter=\"url(#nodeShadow)\"/>\n",
            x, top, HEADER_W, HEADER_H, fill, stroke));
        parent.appendBoxLabel(sb, cx, top, HEADER_H, HEADER_W, p.label, stereo, stroke);
        sb.append("</g>\n");
        return sb.toString();
    }

    private String renderMessage(Message msg, List<Participant> participants, double diagramY) {
        Participant from = participantFor(msg.fromId, participants);
        Participant to   = participantFor(msg.toId, participants);
        if (from == null || to == null) return "";

        double arrowY  = diagramY + msg.step * STEP_GAP;
        double fromX   = from.x() + msg.fromDepth * NEST_OFFSET;
        double toX     = to.x() + msg.toDepth * NEST_OFFSET;
        String color   = SvgRenderer.EDGE_COLOR.getOrDefault(msg.type, "#6b7280");
        boolean isExc  = "EXCEPTION_PROPAGATION".equals(msg.type);
        String markerId = isExc ? "seq-marker-exc" : "seq-marker-call";
        String dashAttr = isExc ? " stroke-dasharray=\"6,3\"" : "";

        StringBuilder sb = new StringBuilder();

        if (from.lane == to.lane) {
            // Self-call: small loop to the right
            double lx = fromX + ACTIVATION_W / 2;
            double xEnd = toX + ACTIVATION_W / 2, yEnd = arrowY + STEP_GAP * LOOP_ROWS;
            sb.append(String.format(Locale.ROOT,
                "<path class=\"edge-line\" data-source=\"%s\" data-target=\"%s\" data-type=\"%s\" d=\"M%.1f %.1f C%.1f %.1f %.1f %.1f %.1f %.1f\" " +
                "fill=\"none\" stroke=\"%s\" stroke-width=\"1.6\"%s marker-end=\"url(#%s)\"/>\n",
                parent.escapeXml(msg.fromId), parent.escapeXml(msg.toId), parent.escapeXml(msg.type),
                lx, arrowY,
                lx + LOOP_W, arrowY - 5,
                lx + LOOP_W, yEnd + 5,
                xEnd, yEnd,
                color, dashAttr, markerId));
            sb.append(String.format(Locale.ROOT,
                "<text class=\"edge-label\" data-source=\"%s\" data-target=\"%s\" data-type=\"%s\" x=\"%.1f\" y=\"%.1f\" text-anchor=\"start\" " +
                "font-family=\"sans-serif\" font-size=\"10\" fill=\"%s\" " +
                "font-style=\"italic\">%s</text>\n",
                parent.escapeXml(msg.fromId), parent.escapeXml(msg.toId), parent.escapeXml(msg.type),
                lx + LOOP_W + 4, arrowY + 4, color, labelText(msg.label)));
        } else {
            boolean goRight = toX > fromX;
            double arrowToX = toX + (goRight ? -ACTIVATION_W / 2 : ACTIVATION_W / 2);
            sb.append(String.format(Locale.ROOT,
                "<line class=\"edge-line\" data-source=\"%s\" data-target=\"%s\" data-type=\"%s\" x1=\"%.1f\" y1=\"%.1f\" x2=\"%.1f\" y2=\"%.1f\" " +
                "stroke=\"%s\" stroke-width=\"1.6\"%s marker-end=\"url(#%s)\"/>\n",
                parent.escapeXml(msg.fromId), parent.escapeXml(msg.toId), parent.escapeXml(msg.type),
                fromX + (goRight ? ACTIVATION_W / 2 : -ACTIVATION_W / 2), arrowY, arrowToX, arrowY,
                color, dashAttr, markerId));
            double lx = (from.x() + to.x()) / 2;
            sb.append(String.format(Locale.ROOT,
                "<text class=\"edge-label\" data-source=\"%s\" data-target=\"%s\" data-type=\"%s\" x=\"%.1f\" y=\"%.1f\" text-anchor=\"middle\" " +
                "font-family=\"sans-serif\" font-size=\"10\" fill=\"%s\" " +
                "font-style=\"italic\">%s</text>\n",
                parent.escapeXml(msg.fromId), parent.escapeXml(msg.toId), parent.escapeXml(msg.type),
                lx, arrowY - LABEL_OFFSET, color, labelText(msg.label)));
        }
        return sb.toString();
    }

    private @Nullable Frame renderFrame(Group group, List<Message> messages,
                                List<Participant> participants, double diagramY) {
        Set<String> memberIds = new HashSet<>(group.getMemberIds());
        // A try/catch frame names the method holding the try block. Only its calls belong in the
        // frame: selecting by callee alone pulled in every call to a shared helper from anywhere,
        // and frames grew to 10,000px across unrelated classes (issue #267). A group without an
        // owner, such as one from an older JSON file, keeps the callee-only selection.
        String owner = group.getProperties() == null ? null : group.getProperties().get(Group.OWNER_PROPERTY);
        List<Message> memberMsgs = messages.stream()
                .filter(m -> memberIds.contains(m.toId))
                .filter(m -> owner == null || owner.equals(m.fromId))
                .toList();
        if (memberMsgs.isEmpty()) return null;

        int minStep = memberMsgs.stream().mapToInt(m -> m.step).min().orElse(0);
        int maxStep = memberMsgs.stream().mapToInt(m -> m.step).max().orElse(0);

        int minLane = participants.size(), maxLane = 0;
        for (Message m : memberMsgs) {
            Participant from = participantFor(m.fromId, participants);
            Participant to   = participantFor(m.toId,   participants);
            if (from != null) { minLane = Math.min(minLane, from.lane); maxLane = Math.max(maxLane, from.lane); }
            if (to   != null) { minLane = Math.min(minLane, to.lane);   maxLane = Math.max(maxLane, to.lane); }
        }

        double pad  = 14;
        double fx   = participants.get(minLane).x() - HEADER_W / 2 - pad;
        double fy   = diagramY + minStep * STEP_GAP - 18;
        double fw   = participants.get(maxLane).x() - participants.get(minLane).x() + HEADER_W + pad * 2;
        double fh   = Math.max(36, (maxStep - minStep + 1) * STEP_GAP + 20);
        String lbl  = parent.escapeXml(group.getLabel() != null ? group.getLabel() : group.getId());
        double tabW = Math.min(fw - 4, lbl.length() * 7.0 + 12);

        return new Frame(
            String.format(Locale.ROOT,
                "<rect class=\"group-rect\" x=\"%.1f\" y=\"%.1f\" width=\"%.1f\" height=\"%.1f\" " +
                "rx=\"4\" fill=\"#fef9c3\" fill-opacity=\"0.35\" stroke=\"#ca8a04\" " +
                "stroke-dasharray=\"6,3\" stroke-width=\"1.2\"/>\n",
                fx, fy, fw, fh),
            String.format(Locale.ROOT,
                "<rect x=\"%.1f\" y=\"%.1f\" width=\"%.1f\" height=\"16\" rx=\"2\" fill=\"#fef08a\"/>\n" +
                "<text x=\"%.1f\" y=\"%.1f\" font-family=\"sans-serif\" font-size=\"10\" " +
                "fill=\"#713f12\">%s</text>\n",
                fx, fy, tabW, fx + 4, fy + 11, lbl));
    }

    /** Empty for a diagram of nothing but calls, which need no explaining. */
    private static Legend legend(List<Message> messages, boolean hasFrames) {
        Legend legend = new Legend();
        boolean hasExceptions = messages.stream().anyMatch(m -> "EXCEPTION_PROPAGATION".equals(m.type));
        if (hasExceptions || hasFrames) {
            legend.addArrow("call", SvgRenderer.EDGE_COLOR.get("CALLS"), null, "seq-marker-call");
        }
        if (hasExceptions) {
            legend.addArrow("exception", SvgRenderer.EDGE_COLOR.get("EXCEPTION_PROPAGATION"), "6,3", "seq-marker-exc");
        }
        if (hasFrames) {
            legend.addBox("try/catch", "#fef9c3", "#ca8a04", 2);
        }
        return legend;
    }

    // ------------------------------------------------------------------ markers

    private static String seqMarkers() {
        String callColor = SvgRenderer.EDGE_COLOR.getOrDefault("CALLS", "#92400e");
        String excColor  = SvgRenderer.EDGE_COLOR.getOrDefault("EXCEPTION_PROPAGATION", "#dc2626");
        return SvgRenderer.buildMarkerSvg("seq-marker-call", "filled", callColor)
             + SvgRenderer.buildMarkerSvg("seq-marker-exc",  "filled", excColor);
    }

    // ------------------------------------------------------------------ geometry

    private static double defaultX(int lane) {
        return MARGIN_X + lane * LANE_W + LANE_W / 2;
    }

    /** Lanes {@link #LANE_W} apart, or as far as the labels drawn between two neighbours need. */
    private static List<Participant> placeLanes(List<Participant> participants, List<Message> messages) {
        double[] gap = new double[participants.size()];
        Arrays.fill(gap, LANE_W);
        for (Message m : messages) {
            Participant from = participantFor(m.fromId, participants);
            Participant to   = participantFor(m.toId, participants);
            if (from == null || to == null) continue;
            if (from.lane == to.lane) {
                gap[from.lane] = Math.max(gap[from.lane], selfCallReach(m) + LABEL_GAP);
            } else if (Math.abs(from.lane - to.lane) == 1) {
                int left = Math.min(from.lane, to.lane);
                gap[left] = Math.max(gap[left], labelWidth(m) + ACTIVATION_W + 2 * LABEL_GAP);
            }
        }
        List<Participant> placed = new ArrayList<>();
        double x = defaultX(0);
        for (Participant p : participants) {
            placed.add(new Participant(p.id, p.label, p.type, p.lane, x));
            x += gap[p.lane];
        }
        return placed;
    }

    /** How far right of its lifeline a self-call's label ends. */
    private static double selfCallReach(Message m) {
        return ACTIVATION_W / 2 + m.fromDepth * NEST_OFFSET + LOOP_W + 4 + labelWidth(m);
    }

    private static double rightEdge(List<Participant> participants, List<Message> messages) {
        if (participants.isEmpty()) return 0;
        Participant last = participants.get(participants.size() - 1);
        double reach = LANE_W / 2;
        for (Message m : messages) {
            if (last.equals(participantFor(m.fromId, participants)) && last.equals(participantFor(m.toId, participants))) {
                reach = Math.max(reach, selfCallReach(m));
            }
        }
        return last.x + reach;
    }

    private static double labelWidth(Message m) {
        return compactLabel(m.label).length() * LABEL_CHAR_W;
    }

    /** {@code run(Path,Path,boolean,…)}: a label longer than {@link #MAX_LABEL} loses its last parameters. */
    private static String compactLabel(String label) {
        if (label.length() <= MAX_LABEL) {
            return label;
        }
        int open = label.indexOf('(');
        if (open < 0 || open > MAX_LABEL - 3) {
            return label.substring(0, MAX_LABEL - 1) + "…";
        }
        int comma = label.lastIndexOf(',', MAX_LABEL - 3);
        return label.substring(0, Math.max(open, comma) + 1) + "…)";
    }

    /** The escaped label, with the full text as a tooltip when it had to be shortened. */
    private String labelText(String label) {
        String shown = compactLabel(label);
        String text = parent.escapeXml(shown);
        return shown.equals(label) ? text : text + "<title>" + parent.escapeXml(label) + "</title>";
    }

    // ------------------------------------------------------------------ data / utilities

    static Participant participantFor(String nodeId, List<Participant> participants) {
        if (nodeId == null || participants == null) return null;
        String prefix = participantPrefix(nodeId);
        for (Participant p : participants) {
            if (p.id.equals(nodeId) || p.id.equals(prefix)) return p;
        }
        return null;
    }

    static String participantPrefix(String nodeId) {
        int dot = nodeId.lastIndexOf('.');
        return dot > 0 ? nodeId.substring(0, dot) : nodeId;
    }

    static String simpleMethodName(String nodeId) {
        int dot = nodeId.lastIndexOf('.');
        return dot >= 0 ? nodeId.substring(dot + 1) : nodeId;
    }

    static int safeInt(String s) {
        if (s == null) return 0;
        try { return Integer.parseInt(s.trim()); } catch (NumberFormatException e) { return 0; }
    }

    /** {@code x}: the centre of the lifeline. */
    record Participant(String id, String label, String type, int lane, double x) {}

    /** {@code step}: the row it is drawn on. The depths say how nested the two activation bars it joins are. */
    record Message(String fromId, String toId, int step, String label, String type, int fromDepth, int toDepth) {}

    private record Activation(String methodId, double fromRow, double toRow, int depth) {}

    private record Entry(String methodId, int row) {}

    private record Frame(String box, String tab) {}
}
