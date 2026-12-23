package se.deversity.codekarta.gradle;

import org.gradle.api.Named;
import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.tasks.Input;
import org.gradle.api.tasks.InputFiles;
import org.gradle.api.tasks.OutputDirectory;
import org.gradle.api.tasks.PathSensitive;
import org.gradle.api.tasks.PathSensitivity;
import se.deversity.codekarta.cli.RunOptions;
import se.deversity.codekarta.input.parser.SourceTree;

import javax.inject.Inject;
import java.io.File;
import java.io.IOException;
import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** One diagram to draw. */
public abstract class DiagramSpec implements DiagramOptions, Named {

    private static final Set<String> BUILD_FILES = Set.of("pom.xml", "build.gradle", "build.gradle.kts",
            "settings.gradle", "settings.gradle.kts", "gradle.properties", "libs.versions.toml");

    private final String name;

    // Gradle generates the subclass and injects the name through this constructor.
    @SuppressWarnings("InjectOnConstructorOfAbstractClass")
    @Inject
    public DiagramSpec(String name) {
        this.name = name;
    }

    @Override
    @Input
    public String getName() {
        return name;
    }

    // Declared here and not on DiagramOptions: an extension with an output annotation but no task
    // behind it is refused when the configuration cache is stored.
    @Override
    @OutputDirectory
    public abstract DirectoryProperty getOutputDirectory();

    /**
     * The files a run can read, so that Gradle runs it again when one changes, appears or goes away.
     *
     * <p>A getter and not a file tree on the extension: Gradle calls it on every run, also when it
     * reuses the configuration cache, and {@link SourceTree} leaves out build output, which other
     * tasks own. Tests are always in, because the symbol solver resolves against them even when
     * they are not drawn.
     */
    @InputFiles
    @PathSensitive(PathSensitivity.ABSOLUTE) // a file's directory decides its package diagram
    public List<File> getSourceFiles() throws IOException {
        File input = getInput().get();
        if (!input.exists()) {
            return List.of();
        }
        boolean buildFiles = getModulesOnly().get();
        // A single file's sequence diagram also looks at the files beside it, to tell a type of
        // the package from a JDK type of the same name (#339).
        Path root = (input.isDirectory() ? input : input.getAbsoluteFile().getParentFile()).toPath();
        return SourceTree.files(root, true,
                        file -> file.endsWith(".java") || (buildFiles && BUILD_FILES.contains(file)))
                .stream().map(Path::toFile).toList();
    }

    /** @throws IllegalArgumentException for a layout or format that does not exist */
    RunOptions toRunOptions(Set<String> excludesForAll) {
        Set<String> excludes = new LinkedHashSet<>(excludesForAll);
        excludes.addAll(getExcludes().get());
        return RunOptions.builder()
                .sequenceOnly(getSequenceOnly().get())
                .layout(getLayoutEngine().get())
                .stateMachine(getStateMachine().get())
                .customExcludes(excludes)
                .maxDepth(getMaxDepth().getOrElse(Integer.MAX_VALUE))
                .modulesOnly(getModulesOnly().get())
                .packagesOnly(getPackagesOnly().get())
                .focus(getFocus().get())
                .focusDepth(getFocusDepth().get())
                .outputName(getOutputName().getOrNull())
                .maxMembers(getMaxMembers().get())
                .format(getFormat().get())
                .includeTests(getIncludeTests().get())
                .build();
    }
}
