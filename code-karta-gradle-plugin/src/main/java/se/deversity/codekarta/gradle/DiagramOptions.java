package se.deversity.codekarta.gradle;

import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.provider.Property;
import org.gradle.api.provider.SetProperty;
import org.gradle.api.tasks.Input;
import org.gradle.api.tasks.Internal;
import org.gradle.api.tasks.Optional;

import java.io.File;

/**
 * What can be set both for all diagrams, in {@code codekarta { }}, and for one, in an entry of
 * {@code diagrams { }}. Each setting mirrors the CLI flag of the same name.
 */
public interface DiagramOptions {

    /** A Java file, a directory or a {@code module-info.java}. {@link DiagramSpec#getSourceFiles} tracks its content. */
    @Internal("the files a run reads are the input, not the path")
    Property<File> getInput();

    @Internal("declared as output by what writes to it: DiagramSpec and the task")
    DirectoryProperty getOutputDirectory();

    /** A plain file name. One with separators or {@code ..} is ignored with a warning. */
    @Input
    @Optional
    Property<String> getOutputName();

    /** {@code svg}, {@code json}, {@code mermaid} or {@code dot}. */
    @Input
    Property<String> getFormat();

    /**
     * {@code simple} or {@code elk}, the CLI's {@code --layout}. {@code elk} needs Gradle to run on Java 21.
     *
     * <p>Not called {@code layout}: inside {@code codekarta { }} that would hide Gradle's own, and
     * {@code outputDirectory = layout.buildDirectory.dir("x")} would not compile.
     */
    @Input
    Property<String> getLayoutEngine();

    @Input
    Property<Boolean> getSequenceOnly();

    @Input
    Property<Boolean> getStateMachine();

    @Input
    Property<Boolean> getModulesOnly();

    @Input
    Property<Boolean> getPackagesOnly();

    @Input
    Property<Boolean> getSplitPackages();

    @Input
    Property<Boolean> getIncludeTests();

    /** Wildcard patterns of types or methods to leave out. A diagram's own are added to those for all. */
    @Input
    SetProperty<String> getExcludes();

    /** Patterns of the classes, packages or modules to draw, with what is next to them; everything when empty. */
    @Input
    SetProperty<String> getFocus();

    /** How many steps away from {@link #getFocus} to draw. */
    @Input
    Property<Integer> getFocusDepth();

    /** Unbounded when unset. */
    @Input
    @Optional
    Property<Integer> getMaxDepth();

    /** Field and method lines per class box; 0 shows them all. */
    @Input
    Property<Integer> getMaxMembers();
}
