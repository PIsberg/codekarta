package se.deversity.codekarta.render;

import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * One line of a class box: the member's text and what {@code fieldModifiers} or
 * {@code methodModifiers} says about it, {@code private static} for example. A graph built by hand
 * may have no modifiers, and the "more" line never does; both are drawn as they are.
 */
record MemberLine(String text, String modifiers) {

    /** The lines of {@code section}, {@code fields} or {@code methods}; empty when there are none. */
    static List<MemberLine> of(Map<String, String> props, String section) {
        List<MemberLine> lines = new ArrayList<>();
        @Nullable String text = props.get(section);
        if (text == null || text.isEmpty()) {
            return lines;
        }
        String[] modifiers = props.getOrDefault("fields".equals(section) ? "fieldModifiers" : "methodModifiers", "")
                .split("\n");
        for (String line : text.split("\n")) {
            lines.add(new MemberLine(line, lines.size() < modifiers.length ? modifiers[lines.size()] : ""));
        }
        return lines;
    }

    /** UML's visibility mark, which is Mermaid's too; empty when the visibility is not known. */
    String mark() {
        if (modifiers.startsWith("public")) {
            return "+";
        }
        if (modifiers.startsWith("protected")) {
            return "#";
        }
        if (modifiers.startsWith("private")) {
            return "-";
        }
        return modifiers.startsWith("package") ? "~" : "";
    }

    boolean isStatic() {
        return modifiers.contains(" static");
    }

    boolean isAbstract() {
        return modifiers.contains(" abstract");
    }
}
