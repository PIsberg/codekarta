package se.deversity.codekarta.cli;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * RunOptions.builder() (issue #278): the record had grown two deprecated constructors,
 * and every new flag would have added another. The builder is the construction API that a new
 * option extends without breaking anyone.
 */
class RunOptionsBuilderTest {

    @Test
    void anEmptyBuilderGivesTheDefaults() {
        assertEquals(RunOptions.defaults(), RunOptions.builder().build());
    }

    @Test
    void everySetterReachesItsComponent() {
        RunOptions options = RunOptions.builder()
                .packagesOnly(true)
                .focus(Set.of("Order"))
                .focusDepth(2)
                .layout("ELK")
                .customExcludes(Set.of("*Test"))
                .maxDepth(3)
                .outputName("x.svg")
                .maxMembers(9)
                .format("json")
                .includeTests(true)
                .build();

        assertEquals(new RunOptions(false, "elk", false, Set.of("*Test"), 3, false, "x.svg", 9, "json", true, true, Set.of("Order"), 2), options);

        RunOptions modes = RunOptions.builder().sequenceOnly(true).stateMachine(true).modulesOnly(true).build();
        assertTrue(modes.sequenceOnly() && modes.stateMachine() && modes.modulesOnly());
    }

    /** A sequence or state diagram is not a neighbourhood; ignoring the focus would draw everything. */
    @Test
    void aFocusNeedsADiagramWithNeighbours() {
        RunOptions.Builder focused = RunOptions.builder().focus(Set.of("Order"));
        assertTrue(assertThrows(IllegalArgumentException.class, () -> focused.sequenceOnly(true).build())
                .getMessage().contains("focus"));
        assertTrue(assertThrows(IllegalArgumentException.class, () -> focused.sequenceOnly(false).stateMachine(true).build())
                .getMessage().contains("focus"));
        assertTrue(assertThrows(IllegalArgumentException.class, () -> RunOptions.builder().focusDepth(-1).build())
                .getMessage().contains("-1"));
    }

    /** Each names a different diagram of the same input; drawing one of them in silence would hide the mistake. */
    @Test
    void packagesOnlyIsAModeOfItsOwn() {
        for (RunOptions other : new RunOptions[] {RunOptions.builder().sequenceOnly(true).build(),
                RunOptions.builder().stateMachine(true).build(), RunOptions.builder().modulesOnly(true).build()}) {
            IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                    () -> other.toBuilder().packagesOnly(true).build());
            assertTrue(e.getMessage().contains("packages-only"), e.getMessage());
        }
    }

    @Test
    void buildValidatesLikeTheConstructor() {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> RunOptions.builder().format("png").build());
        assertTrue(e.getMessage().contains("format"), e.getMessage());
        assertThrows(IllegalArgumentException.class, () -> RunOptions.builder().layout("elkk").build());
    }

    @Test
    void toBuilderCopiesEverythingAndChangesOnlyWhatIsSet() {
        RunOptions original = RunOptions.builder().stateMachine(true).maxDepth(4).outputName("a.svg").build();

        RunOptions changed = original.toBuilder().layout(RunOptions.LAYOUT_ELK).build();

        assertEquals(RunOptions.LAYOUT_ELK, changed.layout());
        assertEquals(original, changed.toBuilder().layout(RunOptions.LAYOUT_SIMPLE).build(),
                "every other component survives the round trip");
    }

    @Test
    void theExcludesAreCopiedNotShared() {
        Set<String> patterns = new HashSet<>(Set.of("*Test"));
        RunOptions.Builder builder = RunOptions.builder().customExcludes(patterns);
        RunOptions options = builder.build();

        patterns.add("*Impl");

        assertEquals(Set.of("*Test"), options.customExcludes());
        assertEquals(Set.of("*Test"), builder.build().customExcludes(), "nor does the builder hold the caller's set");
    }
}
