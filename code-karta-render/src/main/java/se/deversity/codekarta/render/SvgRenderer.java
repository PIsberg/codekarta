package se.deversity.codekarta.render;

import se.deversity.codekarta.core.model.Edge;
import se.deversity.codekarta.core.model.Graph;
import org.jspecify.annotations.Nullable;
import se.deversity.codekarta.core.model.Group;
import se.deversity.codekarta.core.model.Node;
import se.deversity.codekarta.core.model.NodeDimensions;
import se.deversity.vibetags.annotations.AIArchitecture;
import se.deversity.vibetags.annotations.AIContext;
import se.deversity.vibetags.annotations.AILoadBearing;
import se.deversity.vibetags.annotations.AIParallelTests;
import se.deversity.vibetags.annotations.AIPublicAPI;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

@AIContext(
    focus = "CSS class names node-rect, edge-line, group-rect, node-label, edge-label are stable contract points — consumers inject custom themes via the cssString param. Interaction graphs (METHOD nodes + integer CALLS labels) are automatically routed to SequenceDiagramRenderer.",
    avoids = "Renaming or removing any CSS class — breaks existing stylesheets. Hardcoding a diagram-type field on Graph — detection must remain content-based."
)
@AIPublicAPI
@AIArchitecture(belongsTo = "render", cannotReference = {"input", "layout", "cli"})
@AIParallelTests(reason = "SvgRendererTest builds its own Graph per case and asserts on returned strings — nothing is written to disk and no static renderer state exists. Keep it that way so the suite stays safe under Surefire forkCount > 1.")
public class SvgRenderer {

    /** Room for a few legend entries and for the attribution line. */
    private static final double MIN_WIDTH    = 320.0;
    /** Most and least space between the drawing and the edge of the canvas. */
    private static final double PADDING      = 60.0;
    private static final double MIN_PADDING  = 24.0;
    /** A group's frame around its members; the top holds the title. ElkLayoutEngine.GROUP_PADDING leaves this room. */
    private static final double FRAME_PAD    = 16.0;
    private static final double FRAME_TOP    = 28.0;
    private static final double LEGEND_INSET = 16.0;
    static final double ATTRIBUTION_H        = 34.0;
    static final double ATTRIBUTION_PAD      = 16.0;
    static final String ATTRIBUTION_TEXT     = "Created with https://github.com/PIsberg/codekarta";
    static final String ATTRIBUTION_URL      = "https://github.com/PIsberg/codekarta";

    // Renderer-local sizing — layout engines use NodeDimensions constants (locked @AILocked)
    static final double RENDER_NODE_W        = NodeDimensions.DEFAULT_WIDTH;
    static final double RENDER_NODE_H        = 86.0;
    static final double COMPARTMENT_HEADER_H = 44.0;
    static final double COMPARTMENT_LINE_H   = 15.0;
    static final double COMPARTMENT_PADDING  = 6.0;

    // Package-private so SequenceDiagramRenderer can reuse the same palette
    static final Map<String, String> NODE_FILL = Map.of(
        "INTERFACE", "#dbeafe",
        "MODULE",    "#ede9fe",
        "METHOD",    "#fef3c7",
        "PACKAGE",   "#d1fae5",
        "EXCEPTION", "#fee2e2",
        "STATE",     "#e0f2fe"
    );
    static final Map<String, String> NODE_STROKE = Map.of(
        "CLASS",     "#374151",
        "INTERFACE", "#1d4ed8",
        "MODULE",    "#6d28d9",
        "METHOD",    "#92400e",
        "PACKAGE",   "#065f46",
        "EXCEPTION", "#dc2626",
        "STATE",     "#0369a1"
    );
    static final Map<String, String> STEREOTYPE = Map.of(
        "INTERFACE", "«interface»",
        "MODULE",    "«mod»",
        "METHOD",    "«method»",
        "PACKAGE",   "«pkg»",
        "EXCEPTION", "«exception»",
        "STATE",     "«state»"
    );
    static final Map<String, String> EDGE_COLOR = Map.ofEntries(
        Map.entry("EXTENDS",               "#374151"),
        Map.entry("IMPLEMENTS",            "#1d4ed8"),
        Map.entry("CALLS",                 "#92400e"),
        Map.entry("HAS",                   "#374151"),
        Map.entry("REQUIRES",              "#6d28d9"),
        Map.entry("EXPORTS",               "#065f46"),
        Map.entry("EXCEPTION_PROPAGATION", "#dc2626"),
        Map.entry("TRANSITION",            "#0369a1")
    );
    static final Map<String, String> EDGE_DASH = Map.of(
        "IMPLEMENTS",            "8,4",
        "EXPORTS",               "4,4",
        "EXCEPTION_PROPAGATION", "6,3"
    );
    static final Map<String, String> MARKER_SHAPE = Map.ofEntries(
        Map.entry("EXTENDS",               "hollow"),
        Map.entry("IMPLEMENTS",            "hollow"),
        Map.entry("CALLS",                 "filled"),
        Map.entry("REQUIRES",              "filled"),
        Map.entry("EXPORTS",               "open"),
        Map.entry("HAS",                   "open"),
        Map.entry("EXCEPTION_PROPAGATION", "filled"),
        Map.entry("TRANSITION",            "filled")
    );
    private static final Map<String, String> EDGE_RELATION_LABEL = Map.of(
        "EXTENDS",               "extends",
        "IMPLEMENTS",            "implements",
        "REQUIRES",              "requires",
        "EXPORTS",               "exports",
        "EXCEPTION_PROPAGATION", "throws"
    );

    // ------------------------------------------------------------------ public API

    public String render(Graph graph) {
        return render(graph, null);
    }

    public String render(Graph graph, @Nullable String cssOverride) {
        if (isInteractionGraph(graph)) {
            return new SequenceDiagramRenderer(this).render(graph, cssOverride);
        }

        Set<String> initial     = endStates(graph, true);
        Set<String> terminal    = endStates(graph, false);
        Legend      legend      = legend(graph, !initial.isEmpty(), !terminal.isEmpty());
        Map<Integer, EdgeRouter.Route> routes = new EdgeRouter(boxes(graph)).route(graph.getEdges(), this::edgeLabel);
        EdgeRouter.Box drawn    = computeBounds(graph, routes);
        // The canvas starts at 0,0 unless something is drawn left of or above it, and leaves the
        // same space after the drawing as before it.
        double      left        = Math.floor(Math.min(0, drawn.x() - MIN_PADDING));
        double      top         = Math.floor(Math.min(0, drawn.y() - MIN_PADDING));
        double      svgW        = Math.ceil(Math.max(MIN_WIDTH, drawn.right() + Math.min(PADDING, drawn.x() - left) - left));
        double      legendTop   = drawn.bottom() + Math.min(PADDING, drawn.y() - top);
        double      legendW     = svgW - 2 * LEGEND_INSET;
        double      svgH        = Math.ceil(legendTop + legend.height(legendW) + ATTRIBUTION_H - top);

        StringBuilder sb = new StringBuilder();
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
        sb.append(String.format(Locale.ROOT,
            "<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"%.0f\" height=\"%.0f\" " +
            "viewBox=\"%.0f %.0f %.0f %.0f\">\n", svgW, svgH, left, top, svgW, svgH));

        sb.append("<defs>\n");
        sb.append("<style>\n").append(cssOverride != null ? cssOverride : defaultCss()).append("</style>\n");
        sb.append(dropShadowFilter());
        sb.append(buildGradients());
        sb.append(dotGridPattern());
        sb.append(buildMarkers(graph));
        sb.append("</defs>\n");

        sb.append(String.format(Locale.ROOT,
            "<rect x=\"%.0f\" y=\"%.0f\" width=\"%.0f\" height=\"%.0f\" fill=\"#f9fafb\"/>\n", left, top, svgW, svgH));
        sb.append(String.format(Locale.ROOT,
            "<rect x=\"%.0f\" y=\"%.0f\" width=\"%.0f\" height=\"%.0f\" fill=\"url(#dotGrid)\"/>\n", left, top, svgW, svgH));

        for (Group group : graph.getGroups()) sb.append(renderGroup(group, graph));
        routes.forEach((i, route) -> sb.append(renderEdge(graph.getEdges().get(i), route)));
        for (Node node : graph.getNodes()) {
            sb.append(renderNode(node, initial.contains(node.getId()), terminal.contains(node.getId())));
        }

        sb.append(legend.render(left + LEGEND_INSET, legendTop, legendW));
        sb.append(embeddedJs());
        sb.append(renderAttribution(left + svgW, top + svgH));
        // The trailing newline is not cosmetic. Generated SVGs get committed, and every
        // end-of-file-fixer hook (pre-commit, editorconfig, git's own "\ No newline at end
        // of file") rewrites a file that lacks one — so a regenerated diagram would show a
        // one-byte diff nobody made, on every run, forever.
        sb.append("</svg>\n");
        return sb.toString();
    }

    // ------------------------------------------------------------------ node

    String renderNode(Node node) {
        return renderNode(node, false, false);
    }

    @AILoadBearing(
        invariant = "A node with a null x or y renders as the empty string rather than raising or substituting a default position.",
        breaksIf = "Throwing here turns a partially-laid-out graph into no diagram at all, and defaulting the coordinate to 0 stacks every unpositioned node on the origin — both are worse than the node being absent. The LayoutEngine contract deliberately leaves unresolvable positions null and names this skip as the counterpart.",
        suppressAudit = true)
    private String renderNode(Node node, boolean initial, boolean terminal) {
        if (node.getX() == null || node.getY() == null) return "";
        double x  = node.getX();
        double y  = node.getY();
        double w  = node.getWidth() != null ? node.getWidth() : RENDER_NODE_W;
        String type   = node.getType() != null ? node.getType() : "CLASS";
        String label  = escapeXml(node.getLabel() != null ? node.getLabel() : node.getId());
        String fill = "url(#grad-" + type + ")";
        if (!NODE_FILL.containsKey(type)) {
            fill = "url(#grad-CLASS)";
        }
        String stroke = NODE_STROKE.getOrDefault(type, "#374151");
        Map<String, String> props = node.getProperties();
        // JDK/stdlib modules get a muted palette so they don't visually compete with project modules
        String rawLabel = node.getLabel() != null ? node.getLabel() : node.getId();
        if (isJdkModule(type, rawLabel)) {
            fill = "#f3f4f6";
            stroke = "#9ca3af";
        }
        String stereo = STEREOTYPE.get(type);
        if (stereo == null && props != null) {
            stereo = props.get("stereotype"); // custom override (e.g. «constants» from ClassDiagramParser)
        }
        boolean compartments = props != null
                && (props.containsKey("fields") || props.containsKey("methods"))
                && ("CLASS".equals(type) || "INTERFACE".equals(type));
        double h = compartments ? computeCompartmentHeight(props)
                 : node.getHeight() != null ? Math.max(node.getHeight(), RENDER_NODE_H) : RENDER_NODE_H;

        StringBuilder sb = new StringBuilder();
        sb.append(String.format(Locale.ROOT, "<g id=\"%s\">\n", escapeXml(node.getId())));
        sb.append("  <title>").append(label).append(" [").append(type).append("]</title>\n");
        double rx = "STATE".equals(type) ? Math.min(28.0, h / 2.0) : 6.0;
        sb.append(String.format(Locale.ROOT,
            "  <rect class=\"node-rect\" x=\"%.1f\" y=\"%.1f\" width=\"%.1f\" height=\"%.1f\" " +
            "rx=\"%.1f\" fill=\"%s\" stroke=\"%s\" stroke-width=\"1.8\" filter=\"url(#nodeShadow)\"/>\n",
            x, y, w, h, rx, fill, stroke));

        if (compartments) {
            appendCompartments(sb, x, y, w, rawLabel, stereo, stroke, props);
        } else {
            appendBoxLabel(sb, x + w / 2, y, h, w, rawLabel, stereo, stroke);
        }
        if (initial) {
            sb.append(String.format(Locale.ROOT,
                "  <circle class=\"state-initial\" cx=\"%.1f\" cy=\"%.1f\" r=\"5.0\" fill=\"%s\"/>\n",
                x + w / 2, y + 14, stroke));
        }
        if (terminal) {
            sb.append(String.format(Locale.ROOT,
                "  <rect class=\"state-final\" x=\"%.1f\" y=\"%.1f\" width=\"%.1f\" height=\"%.1f\" " +
                "rx=\"%.1f\" fill=\"none\" stroke=\"%s\" stroke-width=\"1.2\"/>\n",
                x + 4, y + 4, w - 8, h - 8, rx - 4, stroke));
        }
        sb.append("</g>\n");
        return sb.toString();
    }

    private static boolean isJdkModule(String type, String label) {
        return "MODULE".equals(type) && label.startsWith("java.");
    }

    /**
     * The states transitions only leave ({@code initial}), where a machine starts, or only enter,
     * where it ends. A transition back to the same state counts for neither.
     */
    private static Set<String> endStates(Graph graph, boolean initial) {
        Set<String> touched = new LinkedHashSet<>();
        Set<String> excluded = new LinkedHashSet<>();
        for (Edge edge : graph.getEdges()) {
            if ("TRANSITION".equals(edge.getType()) && !edge.getSourceId().equals(edge.getTargetId())) {
                touched.add(initial ? edge.getSourceId() : edge.getTargetId());
                excluded.add(initial ? edge.getTargetId() : edge.getSourceId());
            }
        }
        touched.removeAll(excluded);
        return touched;
    }

    private void appendCompartments(StringBuilder sb, double x, double y, double w,
                                     String rawLabel, String stereo, String stroke,
                                     Map<String, String> props) {
        double headerH = COMPARTMENT_HEADER_H;
        appendBoxLabel(sb, x + w / 2, y, headerH, w, rawLabel, stereo, stroke);
        double curY = y + headerH;
        for (String section : new String[]{"fields", "methods"}) {
            List<MemberLine> members = MemberLine.of(props, section);
            if (members.isEmpty()) continue;
            sb.append(String.format(Locale.ROOT,
                "  <line x1=\"%.1f\" y1=\"%.1f\" x2=\"%.1f\" y2=\"%.1f\" " +
                "stroke=\"%s\" stroke-width=\"0.8\" opacity=\"0.4\"/>\n",
                x, curY, x + w, curY, stroke));
            curY += COMPARTMENT_PADDING;
            for (MemberLine member : members) {
                // UML underlines what is static and slants what is abstract.
                String style = (member.isStatic() ? " text-decoration=\"underline\"" : "")
                        + (member.isAbstract() ? " font-style=\"italic\"" : "");
                sb.append(String.format(Locale.ROOT,
                    "  <text class=\"member\" x=\"%.1f\" y=\"%.1f\" font-family=\"monospace\" font-size=\"10\" " +
                    "fill=\"#1f2937\" dominant-baseline=\"central\"%s>%s</text>\n",
                    x + 8, curY + COMPARTMENT_LINE_H / 2, style,
                    memberText(member.mark() + member.text(), maxCompartmentChars(w))));
                curY += COMPARTMENT_LINE_H;
            }
            curY += COMPARTMENT_PADDING;
        }
    }

    /** A member line, {@code name: Type}, its type set apart; shortened to fit, with the whole line as a tooltip. */
    private String memberText(String line, int maxChars) {
        String shown = truncate(line, maxChars);
        String tooltip = shown.equals(line) ? "" : "<title>" + escapeXml(line) + "</title>";
        int type = shown.lastIndexOf(": ");
        return tooltip + (type < 0 ? escapeXml(shown) : escapeXml(shown.substring(0, type))
                + "<tspan fill=\"#4b5563\">" + escapeXml(shown.substring(type)) + "</tspan>");
    }

    double computeCompartmentHeight(Map<String, String> props) {
        double h = COMPARTMENT_HEADER_H;
        for (String key : new String[]{"fields", "methods"}) {
            String text = props.get(key);
            if (text != null && !text.isEmpty()) {
                h += 1.0 + COMPARTMENT_PADDING * 2 + text.split("\n").length * COMPARTMENT_LINE_H;
            }
        }
        return Math.max(h, RENDER_NODE_H);
    }

    // ------------------------------------------------------------------ box labels

    private static final double NAME_FONT     = 13.0;
    private static final double MIN_NAME_FONT = 8.0;
    private static final double PKG_FONT      = 9.0;
    // Approximate glyph-width/font-size ratios for the sans-serif stack
    private static final double BOLD_CHAR_W   = 0.62;
    private static final double REG_CHAR_W    = 0.55;

    /**
     * Emits a centred label block for a node box: optional stereotype line,
     * optional package line (small, muted — split off a dot-qualified label),
     * and the simple name (bold, font auto-shrunk and ellipsized to fit the
     * box width). Keeps long qualified names inside the box instead of
     * overflowing it; the full name stays available via the node's title.
     */
    void appendBoxLabel(StringBuilder sb, double cx, double top, double h, double w,
                        String rawLabel, @Nullable String stereo, String stroke) {
        double maxW    = w - 12.0;
        int    lastDot = rawLabel.lastIndexOf('.');
        String pkg     = lastDot > 0 ? rawLabel.substring(0, lastDot) : null;
        String simple  = lastDot > 0 ? rawLabel.substring(lastDot + 1) : rawLabel;

        double nameFont = clamp(maxW / (Math.max(1, simple.length()) * BOLD_CHAR_W),
                                MIN_NAME_FONT, NAME_FONT);
        String nameText = ellipsizeRight(simple, nameFont * BOLD_CHAR_W, maxW);

        double stereoH = stereo != null ? 13.0 : 0.0;
        double pkgH    = pkg    != null ? 11.0 : 0.0;
        double nameH   = nameFont + 4.0;
        double yCursor = top + (h - (stereoH + pkgH + nameH)) / 2.0;

        if (stereo != null) {
            sb.append(String.format(Locale.ROOT,
                "  <text class=\"node-label\" x=\"%.1f\" y=\"%.1f\" text-anchor=\"middle\" " +
                "dominant-baseline=\"central\" font-family=\"sans-serif\" font-size=\"10\" " +
                "fill=\"%s\" font-style=\"italic\">%s</text>\n",
                cx, yCursor + stereoH / 2, stroke, escapeXml(stereo)));
            yCursor += stereoH;
        }
        if (pkg != null) {
            sb.append(String.format(Locale.ROOT,
                "  <text class=\"node-label\" x=\"%.1f\" y=\"%.1f\" text-anchor=\"middle\" " +
                "dominant-baseline=\"central\" font-family=\"sans-serif\" font-size=\"%.1f\" " +
                "fill=\"#6b7280\">%s</text>\n",
                cx, yCursor + pkgH / 2, PKG_FONT,
                escapeXml(ellipsizeLeft(pkg, PKG_FONT * REG_CHAR_W, maxW))));
            yCursor += pkgH;
        }
        sb.append(String.format(Locale.ROOT,
            "  <text class=\"node-label\" x=\"%.1f\" y=\"%.1f\" text-anchor=\"middle\" " +
            "dominant-baseline=\"central\" font-family=\"sans-serif\" font-size=\"%.1f\" " +
            "font-weight=\"bold\" fill=\"#1f2937\">%s</text>\n",
            cx, yCursor + nameH / 2, nameFont, escapeXml(nameText)));
    }

    private static double clamp(double v, double lo, double hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    /** Truncates the tail, keeping the start: {@code VeryLongClassNa…}. */
    static String ellipsizeRight(String text, double charW, double maxW) {
        int maxChars = (int) (maxW / charW);
        if (text.length() <= maxChars) return text;
        return maxChars <= 1 ? "…" : text.substring(0, maxChars - 1) + "…";
    }

    /** Truncates the head, keeping trailing package segments: {@code …blindbean.fhe}. */
    static String ellipsizeLeft(String text, double charW, double maxW) {
        int maxChars = (int) (maxW / charW);
        if (text.length() <= maxChars) return text;
        return maxChars <= 1 ? "…" : "…" + text.substring(text.length() - (maxChars - 1));
    }

    /** Character budget for a compartment text line at font-size 10 with 8px inset. */
    private static int maxCompartmentChars(double w) {
        return Math.max(8, (int) ((w - 16) / 6.0));
    }
    // ------------------------------------------------------------------ edge

    /** {@code edge} as it is drawn when it is the only one in the graph; empty when an end is not drawn. */
    String renderEdge(Edge edge, Graph graph) {
        EdgeRouter.Route route = new EdgeRouter(boxes(graph)).route(List.of(edge), this::edgeLabel).get(0);
        return route == null ? "" : renderEdge(edge, route);
    }

    private String renderEdge(Edge edge, EdgeRouter.Route route) {
        String type     = edge.getType() != null ? edge.getType() : "";
        String color    = EDGE_COLOR.getOrDefault(type, "#6b7280");
        String dash     = EDGE_DASH.get(type);
        String markerId = markerIdFor(type, color);

        StringBuilder sb = new StringBuilder();
        String dashAttr = dash != null ? String.format(Locale.ROOT, " stroke-dasharray=\"%s\"", dash) : "";
        sb.append(String.format(Locale.ROOT,
            "<path class=\"edge-line\" data-source=\"%s\" data-target=\"%s\" data-type=\"%s\" d=\"%s\" " +
            "fill=\"none\" stroke=\"%s\" stroke-width=\"1.6\"%s marker-end=\"url(#%s)\"/>\n",
            escapeXml(edge.getSourceId()), escapeXml(edge.getTargetId()), escapeXml(type), route.path(), color, dashAttr, markerId));

        String label = edgeLabel(edge);
        if (label != null) {
            sb.append(String.format(Locale.ROOT,
                "<text class=\"edge-label\" data-source=\"%s\" data-target=\"%s\" data-type=\"%s\" x=\"%.1f\" y=\"%.1f\" text-anchor=\"middle\" " +
                "font-family=\"sans-serif\" font-size=\"10\" fill=\"%s\" " +
                "font-style=\"italic\">%s</text>\n",
                escapeXml(edge.getSourceId()), escapeXml(edge.getTargetId()), escapeXml(type),
                route.label().x(), route.label().y() + LABEL_BASELINE, color, escapeXml(label)));
        }
        return sb.toString();
    }

    /** From the middle of a line of 10px text down to its baseline. */
    private static final double LABEL_BASELINE = 3.5;

    private @Nullable String edgeLabel(Edge edge) {
        if ("REQUIRES".equals(edge.getType()) && edge.getLabel() != null) {
            return edge.getLabel(); // how much, in a package diagram
        }
        String relation = edge.getType() == null ? null : EDGE_RELATION_LABEL.get(edge.getType());
        return relation != null ? relation : edge.getLabel();
    }

    // ------------------------------------------------------------------ group

    private String renderGroup(Group group, Graph graph) {
        EdgeRouter.Box frame = groupFrame(group, graph);
        if (frame == null) return "";
        return String.format(Locale.ROOT,
            "<rect class=\"group-rect\" x=\"%.1f\" y=\"%.1f\" width=\"%.1f\" height=\"%.1f\" " +
            "rx=\"8\" fill=\"#f3f4f6\" fill-opacity=\"0.5\" stroke=\"#9ca3af\" " +
            "stroke-dasharray=\"6,4\" stroke-width=\"1.2\"/>\n" +
            "<text x=\"%.1f\" y=\"%.1f\" font-family=\"sans-serif\" font-size=\"11\" " +
            "fill=\"#6b7280\" font-style=\"italic\">%s</text>\n",
            frame.x(), frame.y(), frame.right() - frame.x(), frame.bottom() - frame.y(),
            frame.x() + 8, frame.y() + 17,
            escapeXml(group.getLabel() != null ? group.getLabel() : group.getId()));
    }

    /** The frame around a group's drawn members, or null when none is drawn. */
    private EdgeRouter.@Nullable Box groupFrame(Group group, Graph graph) {
        double minX = Double.MAX_VALUE, minY = Double.MAX_VALUE;
        double maxX = -Double.MAX_VALUE, maxY = -Double.MAX_VALUE;
        boolean any = false;
        for (String memberId : group.getMemberIds()) {
            Node node = graph.findNode(memberId);
            EdgeRouter.Box box = node == null ? null : box(node);
            if (box == null) continue;
            minX = Math.min(minX, box.x());
            minY = Math.min(minY, box.y());
            maxX = Math.max(maxX, box.right());
            maxY = Math.max(maxY, box.bottom());
            any  = true;
        }
        return any ? new EdgeRouter.Box(minX - FRAME_PAD, minY - FRAME_TOP, maxX + FRAME_PAD, maxY + FRAME_PAD) : null;
    }

    // ------------------------------------------------------------------ markers

    String buildMarkers(Graph graph) {
        Map<String, String> defs = new LinkedHashMap<>();
        for (Edge edge : graph.getEdges()) {
            String type  = edge.getType() != null ? edge.getType() : "";
            String color = EDGE_COLOR.getOrDefault(type, "#6b7280");
            String id    = markerIdFor(type, color);
            defs.computeIfAbsent(id, k -> buildMarkerSvg(id,
                    MARKER_SHAPE.getOrDefault(type, "open"), color));
        }
        StringBuilder sb = new StringBuilder();
        defs.values().forEach(sb::append);
        return sb.toString();
    }

    static String markerIdFor(String edgeType, String color) {
        String shape = MARKER_SHAPE.getOrDefault(edgeType != null ? edgeType : "", "open");
        return "marker-" + shape + "-" + color.replace("#", "");
    }

    static String buildMarkerSvg(String id, String shape, String color) {
        return switch (shape) {
            case "hollow" -> String.format(Locale.ROOT,
                "<marker id=\"%s\" markerWidth=\"12\" markerHeight=\"12\" " +
                "refX=\"10\" refY=\"5\" orient=\"auto\">\n" +
                "  <path d=\"M0,0 L10,5 L0,10 Z\" fill=\"#ffffff\" stroke=\"%s\" stroke-width=\"1\"/>\n" +
                "</marker>\n", id, color);
            case "filled" -> String.format(Locale.ROOT,
                "<marker id=\"%s\" markerWidth=\"10\" markerHeight=\"8\" " +
                "refX=\"8\" refY=\"4\" orient=\"auto\">\n" +
                "  <path d=\"M0,0 L8,4 L0,8 Z\" fill=\"%s\"/>\n" +
                "</marker>\n", id, color);
            default -> String.format(Locale.ROOT,
                "<marker id=\"%s\" markerWidth=\"10\" markerHeight=\"8\" " +
                "refX=\"8\" refY=\"4\" orient=\"auto\">\n" +
                "  <path d=\"M0,0 L8,4 L0,8\" fill=\"none\" stroke=\"%s\" stroke-width=\"1.2\"/>\n" +
                "</marker>\n", id, color);
        };
    }

    // ------------------------------------------------------------------ legend

    private Set<String> collectLegendTypes(Graph graph) {
        Set<String> types = new LinkedHashSet<>();
        for (Edge e : graph.getEdges()) {
            if (e.getType() == null || !EDGE_COLOR.containsKey(e.getType())) continue;
            Node src = graph.findNode(e.getSourceId());
            Node tgt = graph.findNode(e.getTargetId());
            if (src != null && tgt != null && src.getX() != null && tgt.getX() != null) {
                types.add(e.getType());
            }
        }
        return types;
    }

    /** The kinds of box and edge drawn; empty when there is a single kind of box and no edge. */
    private Legend legend(Graph graph, boolean initial, boolean terminal) {
        Legend legend = new Legend();
        for (Node node : graph.getNodes()) {
            String type = node.getType() != null ? node.getType() : "CLASS";
            if (node.getX() == null || node.getY() == null || !NODE_STROKE.containsKey(type)) continue;
            if (isJdkModule(type, node.getLabel() != null ? node.getLabel() : node.getId())) {
                legend.addBox("java.* module", "#f3f4f6", "#9ca3af", 3);
            } else {
                legend.addBox(kindName(type), "url(#grad-" + type + ")", NODE_STROKE.get(type), "STATE".equals(type) ? 6 : 3);
            }
        }
        if (initial) legend.addDot("initial state", NODE_STROKE.get("STATE"));
        if (terminal) legend.addDoubleBox("final state", "url(#grad-STATE)", NODE_STROKE.get("STATE"));
        Set<String> edgeTypes = collectLegendTypes(graph);
        if (edgeTypes.isEmpty() && legend.size() < 2) return new Legend();
        for (String type : edgeTypes) {
            String color = EDGE_COLOR.get(type);
            legend.addArrow(kindName(type), color, EDGE_DASH.get(type), markerIdFor(type, color));
        }
        return legend;
    }

    private static String kindName(String type) {
        return type.toLowerCase(Locale.ROOT).replace('_', ' ');
    }

    // ------------------------------------------------------------------ CSS & SVG filters

    String defaultCss() {
        return "svg { font-family: 'Outfit', 'Inter', -apple-system, BlinkMacSystemFont, 'Segoe UI', sans-serif; }\n"
             + "text { font-family: 'Outfit', 'Inter', -apple-system, BlinkMacSystemFont, 'Segoe UI', sans-serif !important; }\n"
             + ".node-rect { transition: filter 0.2s ease, stroke-width 0.2s ease, stroke 0.2s ease; }\n"
             + ".node-rect:hover { stroke-width: 2.2 !important; filter: drop-shadow(0 8px 16px rgba(15, 23, 42, 0.12)) !important; }\n"
             + ".edge-line { stroke-linecap: round; stroke-linejoin: round; transition: stroke-width 0.2s ease; }\n"
             + ".edge-line:hover { stroke-width: 2.5 !important; }\n"
             + ".edge-label { paint-order: stroke; stroke: var(--karta-bg, #f9fafb); stroke-width: 3; font-weight: 500; }\n"
             + ".diagram-attribution { fill: #9ca3af; text-decoration: none; transition: fill 0.2s ease; }\n"
             + ".diagram-attribution:hover { fill: #4b5563; text-decoration: underline; }\n"
             + ".group-rect { transition: stroke-width 0.2s ease; }\n"
             + ".node-label { pointer-events: none; }\n"
             + ".member { font-family: 'JetBrains Mono', 'Fira Code', ui-monospace, Consolas, monospace !important; }\n"
             + Palette.css();
    }

    String renderAttribution(double svgWidth, double svgHeight) {
        return String.format(Locale.ROOT,
            "<a class=\"diagram-attribution\" href=\"%s\" target=\"_blank\" rel=\"noopener noreferrer\">\n" +
            "  <text x=\"%.1f\" y=\"%.1f\" text-anchor=\"end\" font-family=\"sans-serif\" " +
            "font-size=\"11\" fill=\"#6b7280\" text-decoration=\"underline\">%s</text>\n" +
            "</a>\n",
            ATTRIBUTION_URL,
            svgWidth - ATTRIBUTION_PAD,
            svgHeight - ATTRIBUTION_PAD,
            escapeXml(ATTRIBUTION_TEXT));
    }

    static String dropShadowFilter() {
        return "<filter id=\"nodeShadow\" x=\"-20%\" y=\"-20%\" width=\"140%\" height=\"140%\">\n"
             + "  <feDropShadow dx=\"0\" dy=\"3\" stdDeviation=\"4\" flood-color=\"#0f172a\" flood-opacity=\"0.08\"/>\n"
             + "</filter>\n";
    }

    static String dotGridPattern() {
        return "<pattern id=\"dotGrid\" width=\"24\" height=\"24\" patternUnits=\"userSpaceOnUse\">\n"
             + "  <circle cx=\"2\" cy=\"2\" r=\"1\" fill=\"#e5e7eb\"/>\n"
             + "</pattern>\n";
    }

    static String buildGradients() {
        StringBuilder sb = new StringBuilder();
        // CLASS
        sb.append("<linearGradient id=\"grad-CLASS\" x1=\"0%\" y1=\"0%\" x2=\"0%\" y2=\"100%\">\n")
          .append("  <stop offset=\"0%\" stop-color=\"#ffffff\"/>\n")
          .append("  <stop offset=\"100%\" stop-color=\"#f3f4f6\"/>\n")
          .append("</linearGradient>\n");
        // INTERFACE
        sb.append("<linearGradient id=\"grad-INTERFACE\" x1=\"0%\" y1=\"0%\" x2=\"0%\" y2=\"100%\">\n")
          .append("  <stop offset=\"0%\" stop-color=\"#eff6ff\"/>\n")
          .append("  <stop offset=\"100%\" stop-color=\"#dbeafe\"/>\n")
          .append("</linearGradient>\n");
        // MODULE
        sb.append("<linearGradient id=\"grad-MODULE\" x1=\"0%\" y1=\"0%\" x2=\"0%\" y2=\"100%\">\n")
          .append("  <stop offset=\"0%\" stop-color=\"#faf5ff\"/>\n")
          .append("  <stop offset=\"100%\" stop-color=\"#ede9fe\"/>\n")
          .append("</linearGradient>\n");
        // METHOD
        sb.append("<linearGradient id=\"grad-METHOD\" x1=\"0%\" y1=\"0%\" x2=\"0%\" y2=\"100%\">\n")
          .append("  <stop offset=\"0%\" stop-color=\"#fffbeb\"/>\n")
          .append("  <stop offset=\"100%\" stop-color=\"#fef3c7\"/>\n")
          .append("</linearGradient>\n");
        // PACKAGE
        sb.append("<linearGradient id=\"grad-PACKAGE\" x1=\"0%\" y1=\"0%\" x2=\"0%\" y2=\"100%\">\n")
          .append("  <stop offset=\"0%\" stop-color=\"#ecfdf5\"/>\n")
          .append("  <stop offset=\"100%\" stop-color=\"#d1fae5\"/>\n")
          .append("</linearGradient>\n");
        // EXCEPTION
        sb.append("<linearGradient id=\"grad-EXCEPTION\" x1=\"0%\" y1=\"0%\" x2=\"0%\" y2=\"100%\">\n")
          .append("  <stop offset=\"0%\" stop-color=\"#fef2f2\"/>\n")
          .append("  <stop offset=\"100%\" stop-color=\"#fee2e2\"/>\n")
          .append("</linearGradient>\n");
        // STATE
        sb.append("<linearGradient id=\"grad-STATE\" x1=\"0%\" y1=\"0%\" x2=\"0%\" y2=\"100%\">\n")
          .append("  <stop offset=\"0%\" stop-color=\"#f0f9ff\"/>\n")
          .append("  <stop offset=\"100%\" stop-color=\"#e0f2fe\"/>\n")
          .append("</linearGradient>\n");
        return sb.toString();
    }

    // ------------------------------------------------------------------ sequence detection

    /**
     * Whether {@link #render} draws {@code graph} as a sequence diagram: METHOD nodes joined by
     * integer-labelled CALLS edges. That path computes its own geometry and ignores node
     * coordinates, so a caller can skip layout for it.
     */
    public boolean isInteractionGraph(Graph graph) {
        if (graph.getNodes().size() < 2 || graph.getEdges().isEmpty()) return false;
        long methodCount = graph.getNodes().stream()
                .filter(n -> "METHOD".equals(n.getType())).count();
        if (methodCount < 2) return false;
        long interactionEdges = graph.getEdges().stream()
                .filter(e -> "CALLS".equals(e.getType()) || "EXCEPTION_PROPAGATION".equals(e.getType()))
                .count();
        if (interactionEdges * 2 < graph.getEdges().size()) return false;
        // Need at least one integer-labeled CALLS edge
        boolean hasIntegerCalls = graph.getEdges().stream()
                .filter(e -> "CALLS".equals(e.getType()))
                .anyMatch(e -> {
                    if (e.getLabel() == null) return false;
                    try { Integer.parseInt(e.getLabel()); return true; }
                    catch (NumberFormatException ex) { return false; }
                });
        if (!hasIntegerCalls) return false;
        return graph.getEdges().stream()
                .filter(e -> "CALLS".equals(e.getType()))
                .allMatch(e -> {
                    if (e.getLabel() == null) return false;
                    try { Integer.parseInt(e.getLabel()); return true; }
                    catch (NumberFormatException ex) { return false; }
                });
    }

    // ------------------------------------------------------------------ helpers

    double nodeRenderH(Node node) {
        Map<String, String> props = node.getProperties();
        String type = node.getType() != null ? node.getType() : "CLASS";
        boolean compartments = props != null
                && (props.containsKey("fields") || props.containsKey("methods"))
                && ("CLASS".equals(type) || "INTERFACE".equals(type));
        if (compartments) return computeCompartmentHeight(props);
        return node.getHeight() != null ? Math.max(node.getHeight(), RENDER_NODE_H) : RENDER_NODE_H;
    }

    /** The node's box at the size it is drawn, or null when the layout did not place it. */
    private EdgeRouter.@Nullable Box box(Node node) {
        Double x = node.getX();
        Double y = node.getY();
        if (x == null || y == null) return null;
        double w = node.getWidth() != null ? node.getWidth() : RENDER_NODE_W;
        return new EdgeRouter.Box(x, y, x + w, y + nodeRenderH(node));
    }

    private Map<String, EdgeRouter.Box> boxes(Graph graph) {
        Map<String, EdgeRouter.Box> boxes = new LinkedHashMap<>();
        for (Node node : graph.getNodes()) {
            EdgeRouter.Box box = box(node);
            if (box != null) boxes.put(node.getId(), box);
        }
        return boxes;
    }

    /** Everything drawn except the legend: boxes, group frames, edges and their labels. */
    private EdgeRouter.Box computeBounds(Graph graph, Map<Integer, EdgeRouter.Route> routes) {
        List<EdgeRouter.Box> drawn = new ArrayList<>(boxes(graph).values());
        for (Group group : graph.getGroups()) {
            EdgeRouter.Box frame = groupFrame(group, graph);
            if (frame != null) drawn.add(frame);
        }
        routes.forEach((i, route) -> {
            route.points().forEach(p -> drawn.add(new EdgeRouter.Box(p.x(), p.y(), p.x(), p.y())));
            String label = edgeLabel(graph.getEdges().get(i));
            if (label != null) drawn.add(EdgeRouter.labelBox(route.label(), EdgeRouter.labelWidth(label)));
        });
        return drawn.stream()
                .reduce((a, b) -> new EdgeRouter.Box(Math.min(a.x(), b.x()), Math.min(a.y(), b.y()),
                        Math.max(a.right(), b.right()), Math.max(a.bottom(), b.bottom())))
                .orElse(new EdgeRouter.Box(0, 0, 0, 0));
    }

    static String truncate(String s, int maxLen) {
        return s.length() <= maxLen ? s : s.substring(0, maxLen - 1) + "…";
    }

    String escapeXml(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
                .replace("'", "&apos;");
    }

    static String embeddedJs() {
        return "<script type=\"text/javascript\">\n"
             + "<![CDATA[\n"
             + "document.addEventListener('DOMContentLoaded', () => {\n"
             + "  const svg = document.querySelector('svg');\n"
             + "  if (!svg) return;\n"
             + "  const nodes = Array.from(svg.querySelectorAll('g')).filter(g => g.querySelector('.node-rect'));\n"
             + "  const idOf = n => n.id || n.getAttribute('data-node');\n"
             + "  const edges = Array.from(svg.querySelectorAll('.edge-line, .edge-label'));\n"
             + "  nodes.forEach(node => {\n"
             + "    node.style.cursor = 'pointer';\n"
             + "    node.addEventListener('mouseenter', () => {\n"
             + "      const nodeId = idOf(node);\n"
             + "      nodes.forEach(n => {\n"
             + "        if (idOf(n) !== nodeId) {\n"
             + "          n.style.opacity = '0.15';\n"
             + "          n.style.transition = 'opacity 0.2s ease';\n"
             + "        }\n"
             + "      });\n"
             + "      const connectedNodeIds = new Set([nodeId]);\n"
             + "      edges.forEach(edge => {\n"
             + "        const source = edge.getAttribute('data-source');\n"
             + "        const target = edge.getAttribute('data-target');\n"
             // No trailing space before the \n on any line here: these strings are emitted
             // verbatim into the file, and a trailing-whitespace hook will rewrite them.
             + "        const isConnected = (source === nodeId || target === nodeId ||\n"
             + "                             (source && source.startsWith(nodeId + '.')) ||\n"
             + "                             (target && target.startsWith(nodeId + '.')) ||\n"
             + "                             (nodeId && nodeId.startsWith(source + '.')) ||\n"
             + "                             (nodeId && nodeId.startsWith(target + '.')));\n"
             + "        if (isConnected) {\n"
             + "          if (source) connectedNodeIds.add(source);\n"
             + "          if (target) connectedNodeIds.add(target);\n"
             + "          const dotSrc = source ? source.lastIndexOf('.') : -1;\n"
             + "          if (dotSrc > 0) connectedNodeIds.add(source.substring(0, dotSrc));\n"
             + "          const dotTgt = target ? target.lastIndexOf('.') : -1;\n"
             + "          if (dotTgt > 0) connectedNodeIds.add(target.substring(0, dotTgt));\n"
             + "          edge.style.opacity = '1';\n"
             + "          if (edge.classList.contains('edge-line')) {\n"
             + "            edge.style.strokeWidth = '2.8px';\n"
             + "          }\n"
             + "          edge.style.fontWeight = 'bold';\n"
             + "          edge.style.transition = 'opacity 0.2s ease, stroke-width 0.2s ease';\n"
             + "        } else {\n"
             + "          edge.style.opacity = '0.08';\n"
             + "          edge.style.transition = 'opacity 0.2s ease';\n"
             + "        }\n"
             + "      });\n"
             + "      nodes.forEach(n => {\n"
             + "        if (connectedNodeIds.has(idOf(n))) {\n"
             + "          n.style.opacity = '1';\n"
             + "        }\n"
             + "      });\n"
             + "    });\n"
             + "    node.addEventListener('mouseleave', () => {\n"
             + "      nodes.forEach(n => {\n"
             + "        n.style.opacity = '1';\n"
             + "      });\n"
             + "      edges.forEach(edge => {\n"
             + "        edge.style.opacity = '1';\n"
             + "        edge.style.strokeWidth = '';\n"
             + "        edge.style.fontWeight = '';\n"
             + "      });\n"
             + "    });\n"
             + "  });\n"
             + "});\n"
             + "]]>\n"
             + "</script>\n";
    }
}
