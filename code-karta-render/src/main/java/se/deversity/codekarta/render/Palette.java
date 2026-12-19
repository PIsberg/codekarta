package se.deversity.codekarta.render;

import java.util.List;

/**
 * Every colour a diagram is drawn in, and what it becomes on a dark page.
 *
 * <p>The SVG elements carry the light colours as plain attributes, so a program that knows no CSS
 * variables draws them as they are. The stylesheet maps each attribute value to a variable, which a
 * page can set ({@code svg { --karta-bg: #fff; }}) and which the dark theme sets. A colour drawn but
 * missing here would stay light in the dark; DiagramDetailsTest looks for those.
 */
final class Palette {

    private record Colour(String name, String light, String dark, List<String> attributes) {
        Colour(String name, String light, String dark, String... attributes) {
            this(name, light, dark, List.of(attributes));
        }
    }

    private static final List<Colour> COLOURS = List.of(
        new Colour("bg",             "#f9fafb", "#0f172a", "fill"),
        new Colour("grid",           "#e5e7eb", "#1e293b", "fill"),
        new Colour("surface",        "#ffffff", "#1e293b", "fill", "stop-color"),
        new Colour("surface-alt",    "#f3f4f6", "#273449", "fill", "stop-color"),
        new Colour("border",         "#d1d5db", "#475569", "stroke"),
        new Colour("line",           "#9ca3af", "#94a3b8", "fill", "stroke"),
        new Colour("shadow",         "#0f172a", "#000000", "flood-color"),
        new Colour("text",           "#1f2937", "#f1f5f9", "fill"),
        new Colour("text-soft",      "#4b5563", "#cbd5e1", "fill"),
        new Colour("text-muted",     "#6b7280", "#a3afc0", "fill", "stroke"),
        new Colour("ink",            "#374151", "#cbd5e1", "fill", "stroke"),
        new Colour("interface",      "#1d4ed8", "#93c5fd", "fill", "stroke"),
        new Colour("interface-top",  "#eff6ff", "#172554", "stop-color"),
        new Colour("interface-fill", "#dbeafe", "#1e3a8a", "stop-color"),
        new Colour("module",         "#6d28d9", "#c4b5fd", "fill", "stroke"),
        new Colour("module-top",     "#faf5ff", "#2e1065", "stop-color"),
        new Colour("module-fill",    "#ede9fe", "#3b1a78", "stop-color"),
        new Colour("method",         "#92400e", "#fcd34d", "fill", "stroke"),
        new Colour("method-top",     "#fffbeb", "#451a03", "fill", "stop-color"),
        new Colour("method-fill",    "#fef3c7", "#5b2a08", "stop-color"),
        new Colour("package",        "#065f46", "#6ee7b7", "fill", "stroke"),
        new Colour("package-top",    "#ecfdf5", "#022c22", "stop-color"),
        new Colour("package-fill",   "#d1fae5", "#064e3b", "stop-color"),
        new Colour("exception",      "#dc2626", "#fca5a5", "fill", "stroke"),
        new Colour("exception-top",  "#fef2f2", "#450a0a", "stop-color"),
        new Colour("exception-fill", "#fee2e2", "#5f1414", "stop-color"),
        new Colour("state",          "#0369a1", "#7dd3fc", "fill", "stroke"),
        new Colour("state-top",      "#f0f9ff", "#082f49", "stop-color"),
        new Colour("state-fill",     "#e0f2fe", "#0c4a6e", "stop-color"),
        new Colour("frame-fill",     "#fef9c3", "#713f12", "fill"),
        new Colour("frame-tab",      "#fef08a", "#854d0e", "fill"),
        new Colour("frame-line",     "#ca8a04", "#eab308", "stroke"),
        new Colour("frame-text",     "#713f12", "#fef9c3", "fill"));

    private Palette() {
    }

    /**
     * The rules that make each colour a variable, and the dark values. A diagram goes dark inside
     * an element of class {@code dark}, or, when the SVG is the whole document or an {@code <img>},
     * with the reader's system. Inlined in a page it never follows the system, since the page
     * around it may not.
     */
    static String css() {
        StringBuilder css = new StringBuilder(8192);
        StringBuilder dark = new StringBuilder(1024);
        for (Colour colour : COLOURS) {
            for (String attribute : colour.attributes) {
                css.append('[').append(attribute).append("=\"").append(colour.light).append("\"] { ")
                   .append(attribute).append(": var(--karta-").append(colour.name).append(", ")
                   .append(colour.light).append("); }\n");
            }
            dark.append(" --karta-").append(colour.name).append(": ").append(colour.dark).append(';');
        }
        return css.append(".dark svg, svg.dark {").append(dark).append(" }\n")
                  .append("@media (prefers-color-scheme: dark) { svg:root {").append(dark).append(" } }\n")
                  .toString();
    }
}
