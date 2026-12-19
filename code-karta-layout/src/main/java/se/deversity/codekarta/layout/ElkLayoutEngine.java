package se.deversity.codekarta.layout;

import se.deversity.codekarta.core.model.Edge;
import se.deversity.codekarta.core.model.Graph;
import se.deversity.codekarta.core.model.Group;
import se.deversity.codekarta.core.model.Node;
import se.deversity.codekarta.core.model.NodeDimensions;
import org.eclipse.elk.alg.layered.options.LayeredOptions;
import org.eclipse.elk.core.math.ElkPadding;
import org.eclipse.elk.core.IGraphLayoutEngine;
import org.eclipse.elk.core.RecursiveGraphLayoutEngine;
import org.eclipse.elk.core.options.CoreOptions;
import org.eclipse.elk.core.options.Direction;
import org.eclipse.elk.core.util.BasicProgressMonitor;
import org.eclipse.elk.graph.ElkNode;
import org.eclipse.elk.graph.util.ElkGraphUtil;

import se.deversity.vibetags.annotations.AIArchitecture;
import se.deversity.vibetags.annotations.AIContext;
import se.deversity.vibetags.annotations.AIExplain;
import se.deversity.vibetags.annotations.AIPerformance;
import se.deversity.vibetags.annotations.AIStrictClasspath;

import java.util.HashMap;
import java.util.Map;
import java.util.ServiceConfigurationError;
import java.util.logging.Logger;

/**
 * Layout engine backed by the Eclipse Layout Kernel (ELK) layered algorithm.
 *
 * <p>ELK's layered algorithm implements a full Sugiyama-framework pipeline —
 * layer assignment, crossing minimisation, node placement, and edge routing —
 * producing compact, orthogonally-routed diagrams that scale to large class
 * structures without the horizontal explosion of a naive BFS grid layout.
 *
 * <p>If ELK layout fails for any reason the engine falls back transparently to
 * {@link SimpleLayoutEngine}, so the pipeline never produces an empty diagram. That includes the
 * two Errors ELK raises in practice: a {@link java.util.ServiceConfigurationError} when its
 * ServiceLoader entries are missing, and a {@link LinkageError} when a transitive dependency was
 * built for a newer JDK than the running one. On a Java 17 runtime the latter is the normal
 * outcome, because {@code org.eclipse.xtext.xbase.lib} is compiled for Java 21.
 */
@AIContext(focus = "Group members must be laid out as children of compound ElkNodes; absolute coordinates are compound.x + child.x. ELK's SPI entries must be merged in the fat JAR.", avoids = "Adding ELK options that are unsupported by the layered algorithm — any unknown property silently breaks layout and triggers the SimpleLayoutEngine fallback.")
@AIArchitecture(belongsTo = "layout", cannotReference = {"input", "render", "cli"})
@AIStrictClasspath
public class ElkLayoutEngine implements LayoutEngine {

    private static final Logger log = Logger.getLogger(ElkLayoutEngine.class.getName());

    private static final double NODE_WIDTH  = NodeDimensions.DEFAULT_WIDTH;

    /** ELK's defaults, 20px both ways, leave no room to draw an edge and its label between boxes. */
    private static final double NODE_GAP  = 60.0;
    private static final double LAYER_GAP = 90.0;

    /**
     * Around a group's members: the frame SvgRenderer draws, 28px above them for the title and 16px
     * on the other sides, plus 16px below because it draws a plain box 86px tall, not 70.
     */
    private static final ElkPadding GROUP_PADDING = new ElkPadding(28, 16, 32, 16);

    @Override
    @AIPerformance(constraint = "Layout runs synchronously in the CLI pipeline — avoid O(n²) or heap-allocating operations on the full node list. ELK's layered algorithm is already O(n log n); the fallback SimpleLayoutEngine is O(n).")
    public Graph layout(Graph graph) {
        if (graph.getNodes().isEmpty()) return graph;
        try {
            return layoutWithElk(graph);
        // Exception is not enough. ELK resolves its algorithms through ServiceLoader, so its two
        // realistic failures are both Errors: ServiceConfigurationError when the SPI entry is
        // missing (a shaded jar that did not merge META-INF/services) and LinkageError when a
        // transitive dependency was built for a newer JDK than the one running. The narrower catch
        // let both escape, so the pipeline died on exactly the cases the javadoc promises to
        // survive. org.eclipse.xtext.xbase.lib is compiled for Java 21, which makes the second one
        // the normal outcome on a Java 17 runtime rather than an edge case.
        //
        // Errors outside these two still propagate on purpose: an OutOfMemoryError is not a layout
        // problem and must not be converted into a diagram.
        } catch (Exception | LinkageError | ServiceConfigurationError e) {
            log.warning("ELK layout failed (" + e + "), falling back to SimpleLayoutEngine");
            return new SimpleLayoutEngine().layout(graph);
        }
    }

    @AIExplain(AIExplain.ComplexityLevel.MEDIUM)
    // Package-private, not private, so a test can substitute a failing ELK call. ELK failures are
    // ServiceLoader failures in practice, and those cannot be provoked from a unit test otherwise.
    Graph layoutWithElk(Graph graph) {
        ElkNode root = ElkGraphUtil.createGraph();
        root.setProperty(CoreOptions.ALGORITHM, "org.eclipse.elk.layered");
        root.setProperty(CoreOptions.DIRECTION, Direction.DOWN);
        setSpacing(root);

        // Build reverse lookup: nodeId → groupId
        Map<String, String> nodeToGroup = new HashMap<>();
        for (Group group : graph.getGroups()) {
            for (String memberId : group.getMemberIds()) {
                nodeToGroup.put(memberId, group.getId());
            }
        }

        // Create compound ElkNode for each group that has members
        Map<String, ElkNode> groupElkNodes = new HashMap<>();
        for (Group group : graph.getGroups()) {
            if (!group.getMemberIds().isEmpty()) {
                ElkNode compound = ElkGraphUtil.createNode(root);
                compound.setIdentifier(group.getId());
                compound.setProperty(CoreOptions.ALGORITHM, "org.eclipse.elk.layered");
                // Not inherited from the root: without it a compound node lays its members out in
                // ELK's default direction, so a chain inside a package came out as one row.
                compound.setProperty(CoreOptions.DIRECTION, Direction.DOWN);
                compound.setProperty(CoreOptions.PADDING, new ElkPadding(GROUP_PADDING));
                setSpacing(compound);
                groupElkNodes.put(group.getId(), compound);
            }
        }

        // Create leaf ElkNodes under the correct parent (compound or root)
        Map<String, ElkNode> elkNodes = new HashMap<>();
        for (Node node : graph.getNodes()) {
            String groupId = nodeToGroup.get(node.getId());
            ElkNode parent = groupId != null && groupElkNodes.containsKey(groupId)
                    ? groupElkNodes.get(groupId) : root;
            ElkNode elkNode = ElkGraphUtil.createNode(parent);
            elkNode.setIdentifier(node.getId());
            elkNode.setWidth(NODE_WIDTH);
            // The height SvgRenderer will draw, not a fixed default: a class box with member
            // compartments is drawn as tall as its members need, and ELK must leave that room.
            elkNode.setHeight(RenderedSize.estimateHeight(node));
            elkNodes.put(node.getId(), elkNode);
        }

        for (Edge edge : graph.getEdges()) {
            ElkNode src = elkNodes.get(edge.getSourceId());
            ElkNode tgt = elkNodes.get(edge.getTargetId());
            if (src != null && tgt != null && !edge.getSourceId().equals(edge.getTargetId())) { // skip self-edges
                ElkGraphUtil.createSimpleEdge(src, tgt);
            }
        }

        IGraphLayoutEngine engine = new RecursiveGraphLayoutEngine();
        engine.layout(root, new BasicProgressMonitor());

        // Read back positions for grouped nodes (compound.x + member.x = absolute)
        for (Map.Entry<String, ElkNode> entry : groupElkNodes.entrySet()) {
            ElkNode compound = entry.getValue();
            double cx = compound.getX();
            double cy = compound.getY();
            for (ElkNode child : compound.getChildren()) {
                Node node = graph.findNode(child.getIdentifier());
                if (node != null) {
                    node.setX(cx + child.getX());
                    node.setY(cy + child.getY());
                    node.setWidth(child.getWidth());
                    node.setHeight(child.getHeight());
                }
            }
        }

        // Read back positions for non-grouped (root-level) nodes
        for (ElkNode elkNode : root.getChildren()) {
            if (groupElkNodes.containsKey(elkNode.getIdentifier())) continue;
            Node node = graph.findNode(elkNode.getIdentifier());
            if (node != null) {
                node.setX(elkNode.getX());
                node.setY(elkNode.getY());
                node.setWidth(elkNode.getWidth());
                node.setHeight(elkNode.getHeight());
            }
        }

        return graph;
    }

    private static void setSpacing(ElkNode parent) {
        parent.setProperty(CoreOptions.SPACING_NODE_NODE, NODE_GAP);
        parent.setProperty(CoreOptions.SPACING_COMPONENT_COMPONENT, NODE_GAP);
        parent.setProperty(LayeredOptions.SPACING_NODE_NODE_BETWEEN_LAYERS, LAYER_GAP);
    }
}
