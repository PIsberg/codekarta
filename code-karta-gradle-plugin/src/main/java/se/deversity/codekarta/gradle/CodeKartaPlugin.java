package se.deversity.codekarta.gradle;

import org.gradle.api.Plugin;
import org.gradle.api.Project;
import se.deversity.codekarta.cli.RunOptions;

import java.util.List;

/** Adds the {@code codekarta} extension and the {@code generateDiagrams} task. */
public class CodeKartaPlugin implements Plugin<Project> {

    /** As {@code --max-members} and the Maven plugin's {@code maxMembers}. */
    private static final int DEFAULT_MAX_MEMBERS = RunOptions.defaults().maxMembers();

    @Override
    public void apply(Project project) {
        CodeKartaExtension all = project.getExtensions().create("codekarta", CodeKartaExtension.class);
        all.getInput().convention(project.getLayout().getProjectDirectory().dir("src/main/java").getAsFile());
        all.getOutputDirectory().convention(project.getLayout().getBuildDirectory().dir("code-karta"));
        all.getFormat().convention(RunOptions.FORMAT_SVG);
        all.getLayoutEngine().convention(RunOptions.LAYOUT_SIMPLE);
        all.getSequenceOnly().convention(false);
        all.getStateMachine().convention(false);
        all.getModulesOnly().convention(false);
        all.getPackagesOnly().convention(false);
        all.getSplitPackages().convention(false);
        all.getIncludeTests().convention(false);
        all.getFocusDepth().convention(RunOptions.DEFAULT_FOCUS_DEPTH);
        all.getMaxMembers().convention(DEFAULT_MAX_MEMBERS);
        all.getViewer().convention(false);
        all.getFailOnEmpty().convention(false);

        all.getDiagrams().configureEach(diagram -> {
            inherit(diagram, all);
            // Entries share a directory, and the name derived from the input would be the same for
            // several. Per package it is the directory that tells them apart.
            diagram.getOutputName().convention(diagram.getSplitPackages().zip(diagram.getFormat(),
                    (split, format) -> split ? null : diagram.getName() + extensionOf(format)));
        });
        DiagramSpec only = project.getObjects().newInstance(DiagramSpec.class, "default");
        inherit(only, all);
        only.getOutputName().convention(all.getOutputName());

        project.getTasks().register("generateDiagrams", GenerateDiagramsTask.class, task -> {
            task.setGroup("documentation");
            task.setDescription("Draws code-karta diagrams of this project's source.");
            task.getDiagrams().set(project.provider(() ->
                    all.getDiagrams().isEmpty() ? List.of(only) : List.copyOf(all.getDiagrams())));
            task.getExcludes().set(all.getExcludes());
            task.getOutputDirectory().set(all.getOutputDirectory());
            task.getViewer().set(all.getViewer());
            task.getFailOnEmpty().set(all.getFailOnEmpty());
        });
    }

    /** Everything but the output name, which cannot be shared, and the excludes, which add up in the task. */
    private static void inherit(DiagramSpec diagram, CodeKartaExtension all) {
        diagram.getInput().convention(all.getInput());
        diagram.getOutputDirectory().convention(all.getOutputDirectory());
        diagram.getFormat().convention(all.getFormat());
        diagram.getLayoutEngine().convention(all.getLayoutEngine());
        diagram.getSequenceOnly().convention(all.getSequenceOnly());
        diagram.getStateMachine().convention(all.getStateMachine());
        diagram.getModulesOnly().convention(all.getModulesOnly());
        diagram.getPackagesOnly().convention(all.getPackagesOnly());
        diagram.getSplitPackages().convention(all.getSplitPackages());
        diagram.getIncludeTests().convention(all.getIncludeTests());
        diagram.getFocus().convention(all.getFocus());
        diagram.getFocusDepth().convention(all.getFocusDepth());
        diagram.getMaxDepth().convention(all.getMaxDepth());
        diagram.getMaxMembers().convention(all.getMaxMembers());
    }

    private static String extensionOf(String format) {
        return RunOptions.FORMAT_MERMAID.equals(format) ? ".mmd" : "." + format;
    }
}
