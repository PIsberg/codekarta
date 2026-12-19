package se.deversity.codekarta.render;

import org.jspecify.annotations.Nullable;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/** The key to a diagram: one strip of drawn samples with their names, wrapped to the canvas. */
final class Legend {

    /** A sample drawn from {@code x}, centred on {@code y}. */
    @FunctionalInterface
    private interface Sample {
        String at(double x, double y);
    }

    private static final double PAD      = 8.0;
    private static final double ROW_H    = 20.0;
    private static final double SAMPLE_W = 28.0;
    private static final double TEXT_GAP = 6.0;
    private static final double ITEM_GAP = 16.0;
    /** Width of a character of the 11px font, on the wide side. */
    private static final double CHAR_W   = 6.2;

    private final Map<String, Sample> samples = new LinkedHashMap<>();

    /** A box filled and outlined as its kind of node is. */
    void addBox(String name, String fill, String stroke, double radius) {
        samples.putIfAbsent(name, (x, y) -> String.format(Locale.ROOT,
            "<rect x=\"%.1f\" y=\"%.1f\" width=\"%.1f\" height=\"12.0\" rx=\"%.1f\" fill=\"%s\" stroke=\"%s\" stroke-width=\"1.4\"/>\n",
            x, y - 6, SAMPLE_W, radius, fill, stroke));
    }

    void addArrow(String name, String color, @Nullable String dash, String markerId) {
        String dashes = dash != null ? " stroke-dasharray=\"" + dash + "\"" : "";
        samples.putIfAbsent(name, (x, y) -> String.format(Locale.ROOT,
            "<line x1=\"%.1f\" y1=\"%.1f\" x2=\"%.1f\" y2=\"%.1f\" stroke=\"%s\" stroke-width=\"1.6\"%s marker-end=\"url(#%s)\"/>\n",
            x, y, x + SAMPLE_W, y, color, dashes, markerId));
    }

    void addDot(String name, String color) {
        samples.putIfAbsent(name, (x, y) -> String.format(Locale.ROOT,
            "<circle cx=\"%.1f\" cy=\"%.1f\" r=\"5.0\" fill=\"%s\"/>\n", x + SAMPLE_W / 2, y, color));
    }

    /** A box with a second border inside it. */
    void addDoubleBox(String name, String fill, String stroke) {
        samples.putIfAbsent(name, (x, y) -> String.format(Locale.ROOT,
            "<rect x=\"%.1f\" y=\"%.1f\" width=\"%.1f\" height=\"12.0\" rx=\"6.0\" fill=\"%s\" stroke=\"%s\" stroke-width=\"1.2\"/>\n" +
            "<rect x=\"%.1f\" y=\"%.1f\" width=\"%.1f\" height=\"7.0\" rx=\"3.5\" fill=\"none\" stroke=\"%s\" stroke-width=\"1\"/>\n",
            x, y - 6, SAMPLE_W, fill, stroke, x + 2.5, y - 3.5, SAMPLE_W - 5, stroke));
    }

    int size() {
        return samples.size();
    }

    /** The height of the strip on a canvas leaving it {@code maxWidth}; 0 when it is empty. */
    double height(double maxWidth) {
        return samples.isEmpty() ? 0 : draw(0, 0, maxWidth, new StringBuilder())[1];
    }

    String render(double left, double top, double maxWidth) {
        if (samples.isEmpty()) return "";
        StringBuilder items = new StringBuilder();
        double[] size = draw(left, top, maxWidth, items);
        return String.format(Locale.ROOT,
            "<g class=\"legend\">\n" +
            "<rect x=\"%.1f\" y=\"%.1f\" width=\"%.1f\" height=\"%.1f\" rx=\"6\" " +
            "fill=\"#ffffff\" stroke=\"#d1d5db\" stroke-width=\"1\"/>\n",
            left, top, size[0], size[1]) + items + "</g>\n";
    }

    /** Appends every sample with its name to {@code out} and returns the width and height taken. */
    private double[] draw(double left, double top, double maxWidth, StringBuilder out) {
        double x = left + PAD;
        double y = top + PAD + ROW_H / 2;
        double right = x;
        for (Map.Entry<String, Sample> sample : samples.entrySet()) {
            String name = sample.getKey();
            double w = SAMPLE_W + TEXT_GAP + name.length() * CHAR_W;
            if (x > left + PAD && x + w + PAD > left + maxWidth) {
                x = left + PAD;
                y += ROW_H;
            }
            out.append(sample.getValue().at(x, y));
            out.append(String.format(Locale.ROOT,
                "<text x=\"%.1f\" y=\"%.1f\" font-family=\"sans-serif\" font-size=\"11\" fill=\"#374151\">%s</text>\n",
                x + SAMPLE_W + TEXT_GAP, y + 4, name));
            right = Math.max(right, x + w);
            x += w + ITEM_GAP;
        }
        return new double[] {right + PAD - left, y + ROW_H / 2 + PAD - top};
    }
}
