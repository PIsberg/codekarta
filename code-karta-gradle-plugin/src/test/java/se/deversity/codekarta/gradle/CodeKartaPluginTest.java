package se.deversity.codekarta.gradle;

import org.gradle.testkit.runner.BuildResult;
import org.gradle.testkit.runner.GradleRunner;
import org.gradle.testkit.runner.TaskOutcome;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Real Gradle builds through TestKit, the counterpart of the Maven plugin's invoker projects.
 *
 * <p>Most of these are about the second run. Drawing the diagram is the CLI's job and tested there;
 * what only a build can get wrong is calling a diagram up to date when the code has changed.
 */
class CodeKartaPluginTest {

    private static final String TASK = ":generateDiagrams";

    @TempDir
    Path project;

    @BeforeEach
    void aJavaProjectWithTwoClasses() throws IOException {
        write("settings.gradle", "rootProject.name = 'shop'\n");
        build("");
        write("src/main/java/com/example/Customer.java",
                "package com.example;\npublic class Customer { String name; }\n");
        write("src/main/java/com/example/Order.java",
                "package com.example;\npublic class Order { Customer customer; public void ship() { } }\n");
    }

    @Test
    void withNoConfigurationItDrawsTheMainSourceSet() throws IOException {
        BuildResult result = run(TASK);

        assertEquals(TaskOutcome.SUCCESS, result.task(TASK).getOutcome());
        String svg = read("build/code-karta/class-diagram.svg");
        assertTrue(svg.contains("Customer") && svg.contains("Order"), "both classes are drawn");
    }

    @Test
    void itRunsOnTheOldestGradleTheDocsName() throws IOException {
        String oldest = "8.5";
        assertTrue(Files.readString(Path.of("..", "docs", "GRADLE-PLUGIN.md")).contains("Gradle " + oldest),
                "docs/GRADLE-PLUGIN.md names the oldest Gradle this is tested on");

        BuildResult result = runner(TASK).withGradleVersion(oldest).build();

        assertEquals(TaskOutcome.SUCCESS, result.task(TASK).getOutcome());
        assertTrue(Files.exists(project.resolve("build/code-karta/class-diagram.svg")));
    }

    @Test
    void itIsUpToDateUntilASourceChanges() throws IOException {
        run(TASK);
        assertEquals(TaskOutcome.UP_TO_DATE, run(TASK).task(TASK).getOutcome());

        write("src/main/java/com/example/Order.java",
                "package com.example;\npublic class Order { Invoice invoice; }\nclass Invoice { }\n");

        assertEquals(TaskOutcome.SUCCESS, run(TASK).task(TASK).getOutcome());
        assertTrue(read("build/code-karta/class-diagram.svg").contains("Invoice"));
    }

    @Test
    void aNewFileIsSeenWhenTheConfigurationCacheIsReused() throws IOException {
        run(TASK, "--configuration-cache");
        write("src/main/java/com/example/Invoice.java", "package com.example;\npublic class Invoice { }\n");

        BuildResult second = run(TASK, "--configuration-cache");

        assertTrue(second.getOutput().contains("Reusing configuration cache"), second.getOutput());
        assertEquals(TaskOutcome.SUCCESS, second.task(TASK).getOutcome());
        assertTrue(read("build/code-karta/class-diagram.svg").contains("Invoice"));
    }

    @Test
    void aChangedOptionRunsItAgain() throws IOException {
        run(TASK);
        build("codekarta { excludes = ['*Customer'] }");

        assertEquals(TaskOutcome.SUCCESS, run(TASK).task(TASK).getOutcome());
        assertFalse(read("build/code-karta/class-diagram.svg").contains(">Customer<"));
    }

    /** A single-file sequence diagram reads the other files of the package to tell its types from the JDK's (#339). */
    @Test
    void aSingleFileDiagramRunsAgainWhenAFileBesideItChanges() throws IOException {
        build("codekarta { input = file('src/main/java/com/example/Order.java') }");
        write("src/main/java/com/example/Order.java",
                "package com.example;\npublic class Order { Customer c; public void ship() { c.notifyShipped(); } }\n");
        run(TASK);

        write("src/main/java/com/example/Process.java", "package com.example;\npublic class Process { }\n");

        assertEquals(TaskOutcome.SUCCESS, run(TASK).task(TASK).getOutcome());
    }

    @Test
    void eachDiagramIsNamedAfterItsEntryAndInheritsWhatItDoesNotSet() throws IOException {
        build("""
                codekarta {
                    outputDirectory = layout.projectDirectory.dir('docs/diagrams')
                    format = 'mermaid'
                    excludes = ['*Customer']
                    diagrams {
                        create('classes')
                        create('graph') { format = 'json'; excludes = ['*Invoice'] }
                        create('calls') { sequenceOnly = true; outputName = 'who-calls-whom.mmd' }
                        create('elsewhere') { outputDirectory = layout.buildDirectory.dir('other') }
                    }
                }
                """);
        write("src/main/java/com/example/Invoice.java", "package com.example;\npublic class Invoice { }\n");
        write("src/main/java/com/example/Shop.java",
                "package com.example;\npublic class Shop { Order o = new Order(); void sell() { o.ship(); } }\n");

        run(TASK);

        String classes = read("docs/diagrams/classes.mmd");
        assertTrue(classes.startsWith("classDiagram") && classes.contains("Invoice"), classes);
        String json = read("docs/diagrams/graph.json");
        assertTrue(json.contains("com.example.Order"));
        assertFalse(json.contains("com.example.Customer"), "the excludes set for all diagrams still apply");
        assertFalse(json.contains("com.example.Invoice"), "and the diagram's own are added to them");
        assertTrue(read("docs/diagrams/who-calls-whom.mmd").startsWith("sequenceDiagram"));
        assertTrue(Files.exists(project.resolve("build/other/elsewhere.mmd")));
        assertFalse(Files.exists(project.resolve("docs/diagrams/class-diagram.mmd")),
                "with a diagrams block there is no extra default diagram");
    }

    /** The block a reader copies, in the Kotlin DSL it is written in. */
    @Test
    void theDocumentedConfigurationRuns() throws IOException {
        String doc = Files.readString(Path.of("..", "docs", "GRADLE-PLUGIN.md"));
        int start = doc.indexOf("\ncodekarta {");
        Files.delete(project.resolve("build.gradle"));
        write("build.gradle.kts", "plugins {\n    java\n    id(\"se.deversity.codekarta\")\n}\n"
                + "tasks.assemble { dependsOn(tasks.generateDiagrams) }\n"
                + doc.substring(start, doc.indexOf("```", start)));
        write("src/main/java/com/example/domain/Money.java", "package com.example.domain;\npublic class Money { }\n");

        assertEquals(TaskOutcome.SUCCESS, run("assemble").task(TASK).getOutcome());

        for (String file : List.of("classes.svg", "graph.json", "domain.svg")) {
            assertTrue(Files.exists(project.resolve("docs/diagrams").resolve(file)), file);
        }
    }

    @Test
    void aDiagramCanSwitchOffWhatIsOnForAll() throws IOException {
        build("""
                codekarta {
                    format = 'mermaid'
                    sequenceOnly = true
                    diagrams { create('classes') { sequenceOnly = false } }
                }
                """);

        run(TASK);

        assertTrue(read("build/code-karta/classes.mmd").startsWith("classDiagram"));
    }

    @Test
    void splitPackagesMirrorsThePackageTreeAndTheViewerBrowsesIt() throws IOException {
        build("codekarta { splitPackages = true; viewer = true }");

        run(TASK);

        assertTrue(Files.exists(project.resolve("build/code-karta/com/example/class-diagram.svg")));
        assertTrue(read("build/code-karta/viewer.html").contains("com/example/class-diagram"));
    }

    /** The project root holds other tasks' output. Declaring it as input must not make Gradle object. */
    @Test
    void modulesOnlyOnTheProjectRootRunsBesideCompilationAndSeesBuildFileChanges() throws IOException {
        write("settings.gradle", "rootProject.name = 'shop'\ninclude 'core', 'app'\n");
        build("""
                subprojects { apply plugin: 'java' }
                codekarta { input = projectDir; modulesOnly = true; format = 'mermaid' }
                """);
        write("core/build.gradle", "");
        write("app/build.gradle", "");

        BuildResult first = run("compileJava", TASK);
        assertEquals(TaskOutcome.SUCCESS, first.task(TASK).getOutcome());
        assertEquals(TaskOutcome.UP_TO_DATE, run("compileJava", TASK).task(TASK).getOutcome(),
                "another task's output under the project is not an input");
        String independent = read("build/code-karta/modules-diagram.mmd");

        write("app/build.gradle", "dependencies { implementation project(':core') }\n");

        assertEquals(TaskOutcome.SUCCESS, run("compileJava", TASK).task(TASK).getOutcome());
        assertNotEquals(independent, read("build/code-karta/modules-diagram.mmd"), "app now depends on core");

        write("gradle.properties", "group=com.example\n"); // where an included build's group can be
        assertEquals(TaskOutcome.SUCCESS, run("compileJava", TASK).task(TASK).getOutcome());
        write("gradle/libs.versions.toml", "[libraries]\ncore = \"com.example:core:1\"\n"); // and its coordinates
        assertEquals(TaskOutcome.SUCCESS, run("compileJava", TASK).task(TASK).getOutcome());
    }

    @Test
    void anUnknownLayoutFailsTheBuildAndNamesTheDiagram() throws IOException {
        build("codekarta { diagrams { create('classes') { layoutEngine = 'elkk' } } }");

        BuildResult result = runner(TASK).buildAndFail();

        assertTrue(result.getOutput().contains("elkk") && result.getOutput().contains("classes"), result.getOutput());
    }

    @Test
    void packagesOnlyDrawsTheDependenciesBetweenPackages() throws IOException {
        build("codekarta { packagesOnly = true; format = 'mermaid' }");

        run(TASK);

        assertTrue(read("build/code-karta/package-diagram.mmd").contains("com.example"));
    }

    @Test
    void focusNarrowsTheDiagramAndADiagramsOwnReplacesTheBlocks() throws IOException {
        build("""
                codekarta {
                    focus = ['Order']; focusDepth = 0; format = 'mermaid'
                    diagrams { order { }; customer { focus = ['Customer'] } }
                }
                """);

        run(TASK);

        String order = read("build/code-karta/order.mmd");
        String customer = read("build/code-karta/customer.mmd");
        assertTrue(order.contains("[\"Order\"]") && !order.contains("[\"Customer\"]"), order);
        assertTrue(customer.contains("[\"Customer\"]") && !customer.contains("[\"Order\"]"), customer);
    }

    @Test
    void splitPackagesWithModulesOnlyFailsTheBuild() throws IOException {
        build("codekarta { splitPackages = true; modulesOnly = true }");

        assertTrue(runner(TASK).buildAndFail().getOutput().contains("cannot be combined"));
    }

    @Test
    void nothingToDrawIsAMessageUnlessFailOnEmptyIsSet() throws IOException {
        Files.delete(project.resolve("src/main/java/com/example/Order.java"));
        Files.delete(project.resolve("src/main/java/com/example/Customer.java"));

        assertTrue(run(TASK).getOutput().contains("produced no diagram"));

        build("codekarta { failOnEmpty = true }");
        assertTrue(runner(TASK).buildAndFail().getOutput().contains("produced no diagram"));
    }

    @Test
    void anOutputNameCannotLeaveTheOutputDirectory() throws IOException {
        build("codekarta { outputName = '../../escaped.svg' }");

        run(TASK);

        assertFalse(Files.exists(project.resolve("escaped.svg")));
        assertTrue(Files.exists(project.resolve("build/code-karta/class-diagram.svg")));
    }

    private void build(String configuration) throws IOException {
        write("build.gradle", "plugins {\n    id 'java'\n    id 'se.deversity.codekarta'\n}\n" + configuration + "\n");
    }

    private BuildResult run(String... arguments) {
        return runner(arguments).build();
    }

    private GradleRunner runner(String... arguments) {
        List<String> all = new ArrayList<>(List.of(arguments));
        all.add("--stacktrace");
        all.add("--warning-mode=fail");
        return GradleRunner.create().withProjectDir(project.toFile()).withPluginClasspath().withArguments(all);
    }

    private void write(String name, String content) throws IOException {
        Path file = project.resolve(name);
        Files.createDirectories(file.getParent());
        Files.writeString(file, content);
    }

    private String read(String name) throws IOException {
        return Files.readString(project.resolve(name));
    }
}
