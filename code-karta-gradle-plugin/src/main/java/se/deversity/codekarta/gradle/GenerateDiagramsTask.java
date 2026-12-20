package se.deversity.codekarta.gradle;

import org.gradle.api.DefaultTask;
import org.gradle.api.GradleException;
import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.provider.ListProperty;
import org.gradle.api.provider.Property;
import org.gradle.api.provider.SetProperty;
import org.gradle.api.tasks.Input;
import org.gradle.api.tasks.Nested;
import org.gradle.api.tasks.OutputDirectory;
import org.gradle.api.tasks.TaskAction;
import org.gradle.work.DisableCachingByDefault;
import se.deversity.codekarta.cli.KartaCli;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;

/**
 * Draws the diagrams of one {@code codekarta { }} block.
 *
 * <p>Where bytes land is decided by {@link KartaCli} alone, which refuses an output name that would
 * leave the output directory. Do not build an output path here.
 */
@DisableCachingByDefault(because = "the output directory may hold other files, such as docs/, that a cache hit would delete")
public abstract class GenerateDiagramsTask extends DefaultTask {

    @Nested
    public abstract ListProperty<DiagramSpec> getDiagrams();

    /** Left out of every diagram, besides what each leaves out itself. */
    @Input
    public abstract SetProperty<String> getExcludes();

    @OutputDirectory
    public abstract DirectoryProperty getOutputDirectory();

    @Input
    public abstract Property<Boolean> getViewer();

    @Input
    public abstract Property<Boolean> getFailOnEmpty();

    /** On Java 17 the {@code elk} layout falls back to {@code simple}, so the JVM is part of the result. */
    @Input
    public String getJavaVersion() {
        return System.getProperty("java.specification.version");
    }

    @TaskAction
    public void generate() {
        for (DiagramSpec diagram : getDiagrams().get()) {
            draw(diagram);
        }
        if (getViewer().get()) {
            writeViewer();
        }
    }

    private void draw(DiagramSpec diagram) {
        Path input = diagram.getInput().get().toPath();
        Path output = diagram.getOutputDirectory().get().getAsFile().toPath();
        List<Path> written;
        try {
            var options = diagram.toRunOptions(getExcludes().get());
            if (!diagram.getInput().get().exists()) {
                written = List.of();
            } else if (diagram.getSplitPackages().get()) {
                written = KartaCli.runPerPackage(input, output, options);
            } else {
                Path file = KartaCli.run(input, output, options);
                written = file == null ? List.of() : List.of(file);
            }
        } catch (IllegalArgumentException e) {
            throw new GradleException("code-karta: invalid configuration for diagram '" + diagram.getName()
                    + "': " + e.getMessage(), e);
        } catch (IOException e) {
            throw new GradleException("code-karta could not write diagram '" + diagram.getName()
                    + "' to " + output, e);
        }
        written.forEach(file -> getLogger().info("code-karta: {}", file));
        if (written.isEmpty()) {
            String message = "code-karta produced no diagram for " + input
                    + ". Either there was nothing to draw, or parsing failed: parsers log a warning"
                    + " and return an empty graph rather than throwing, so check the build log.";
            if (getFailOnEmpty().get()) {
                throw new GradleException(message);
            }
            getLogger().lifecycle(message + " Set failOnEmpty to true to make this a build failure.");
        }
    }

    private void writeViewer() {
        Path directory = getOutputDirectory().get().getAsFile().toPath();
        try {
            if (KartaCli.writeViewer(directory) == null) {
                getLogger().lifecycle("code-karta: no .svg diagrams under {}, so no viewer was written", directory);
            }
        } catch (IOException e) {
            throw new GradleException("code-karta could not write the viewer to " + directory, e);
        }
    }
}
