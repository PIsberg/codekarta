package se.deversity.codekarta.input;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import se.deversity.codekarta.core.model.Edge;
import se.deversity.codekarta.core.model.EdgeType;
import se.deversity.codekarta.core.model.Graph;
import se.deversity.codekarta.input.parser.BuildReactorParser;

import org.junit.jupiter.api.Assumptions;

import java.io.IOException;
import java.nio.file.FileSystemException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Every fixture here is written into a {@code @TempDir} rather than pointing at a real
 * repository: the parser's whole job is reading build files, so a test that read the
 * project's own would pass or fail on unrelated build changes.
 */
class BuildReactorParserTest {

    private final BuildReactorParser parser = new BuildReactorParser();

    // ------------------------------------------------------------------ Maven

    @Test
    void readsMavenModulesAsModuleNodes(@TempDir Path root) throws IOException {
        mavenReactor(root, "parent", "alpha", "beta");

        Graph graph = parser.parse(root);

        assertEquals(Set.of("parent", "alpha", "beta"), ids(graph));
        assertTrue(graph.getNodes().stream().allMatch(n -> "MODULE".equals(n.getType())),
                "reactor members must be MODULE nodes");
    }

    @Test
    void aggregatorDeclaresItsModulesWithHasEdges(@TempDir Path root) throws IOException {
        mavenReactor(root, "parent", "alpha", "beta");

        Graph graph = parser.parse(root);

        assertTrue(hasEdge(graph, "parent", "alpha", "HAS"));
        assertTrue(hasEdge(graph, "parent", "beta", "HAS"));
    }

    @Test
    void intraReactorDependencyBecomesRequires(@TempDir Path root) throws IOException {
        mavenReactor(root, "parent", "alpha", "beta");
        writeModulePom(root.resolve("beta"), "beta", "alpha");

        Graph graph = parser.parse(root);

        assertTrue(hasEdge(graph, "beta", "alpha", "REQUIRES"),
                "beta depends on its sibling alpha");
    }

    @Test
    void dependenciesOutsideTheReactorAreDropped(@TempDir Path root) throws IOException {
        mavenReactor(root, "parent", "alpha", "beta");
        writeModulePom(root.resolve("beta"), "beta", "junit-jupiter");

        Graph graph = parser.parse(root);

        assertFalse(ids(graph).contains("junit-jupiter"),
                "third-party dependencies answer no cross-module question");
    }

    @Test
    void nestedAggregatorsAreFollowed(@TempDir Path root) throws IOException {
        mavenReactor(root, "parent", "group");
        Path group = root.resolve("group");
        Files.writeString(group.resolve("pom.xml"), aggregatorPom("group", "leaf"));
        Files.createDirectories(group.resolve("leaf"));
        writeModulePom(group.resolve("leaf"), "leaf");

        Graph graph = parser.parse(root);

        assertTrue(ids(graph).contains("leaf"), "a module of a module is still in the reactor");
        assertTrue(hasEdge(graph, "group", "leaf", "HAS"));
    }

    @Test
    void aSinglePomWithNoModulesIsNotAReactor(@TempDir Path root) throws IOException {
        writeModulePom(root, "solo");

        Graph graph = parser.parse(root);

        assertTrue(graph.getNodes().isEmpty(), "one box is not a module diagram");
    }

    @Test
    void moduleEntriesEscapingTheRootAreNotFollowed(@TempDir Path root) throws IOException {
        Path repo = Files.createDirectories(root.resolve("repo"));
        Path outside = Files.createDirectories(root.resolve("outside"));
        writeModulePom(outside, "outside-module");
        Files.writeString(repo.resolve("pom.xml"), aggregatorPom("parent", "../outside"));

        Graph graph = parser.parse(repo);

        assertFalse(ids(graph).contains("outside-module"),
                "a <module> pointing out of the tree must not be followed");
    }

    /**
     * The lexical check above cannot see a symlink: {@code repo/linked} normalises to a path
     * inside the root while the pom it reaches lives outside it. An untrusted checkout can ship
     * exactly that link.
     */
    @Test
    void aSymlinkedModuleDirectoryLeadingOutOfTheRootIsNotFollowed(@TempDir Path root) throws IOException {
        Path repo = Files.createDirectories(root.resolve("repo"));
        Path outside = Files.createDirectories(root.resolve("outside"));
        writeModulePom(outside, "outside-module");
        writeModulePom(repo.resolve("alpha"), "alpha");
        Files.writeString(repo.resolve("pom.xml"), aggregatorPom("parent", "alpha", "linked"));
        symlinkOrAbort(repo.resolve("linked"), outside);

        Graph graph = parser.parse(repo);

        assertFalse(ids(graph).contains("outside-module"),
                "a <module> reached through a symlink out of the tree must not be followed");
        assertTrue(ids(graph).contains("alpha"), "the legitimate module is still read");
    }

    @Test
    void anExternalEntityInAPomIsNotResolved(@TempDir Path root) throws IOException {
        Path secret = root.resolve("secret.txt");
        Files.writeString(secret, "top-secret");
        Files.writeString(root.resolve("pom.xml"),
                "<?xml version=\"1.0\"?>\n"
              + "<!DOCTYPE project [ <!ENTITY xxe SYSTEM \"" + secret.toUri() + "\"> ]>\n"
              + "<project><artifactId>&xxe;</artifactId>\n"
              + "  <modules><module>alpha</module></modules>\n"
              + "</project>\n");
        Files.createDirectories(root.resolve("alpha"));
        writeModulePom(root.resolve("alpha"), "alpha");

        Graph graph = parser.parse(root);

        assertFalse(ids(graph).contains("top-secret"), "a DOCTYPE must not turn into a file read");
    }

    /**
     * A relative root must work as well as an absolute one. {@code --input .} normalises to
     * the bare path "pom.xml", whose parent directory is null, and every {@code <module>}
     * then resolves against nothing. Found against a real repo, where the Gradle fallback
     * produced a plausible-looking diagram and hid it.
     */
    @Test
    void aRelativeRootResolvesItsModulesTheSameWayAnAbsoluteOneDoes(@TempDir Path root) throws IOException {
        mavenReactor(root, "parent", "alpha", "beta");
        Path relative = relativeTo(Path.of("").toAbsolutePath(), root);

        Graph graph = parser.parse(relative);

        assertEquals(Set.of("parent", "alpha", "beta"), ids(graph));
    }

    /** @return {@code target} expressed relative to {@code from}, or {@code target} itself when they share no root */
    private Path relativeTo(Path from, Path target) {
        try {
            return from.relativize(target);
        } catch (IllegalArgumentException differentRoots) {
            return target;
        }
    }

    /** --exclude was never handed to the module parsers, so --modules-only ignored it (#266). */
    @Test
    void anExcludedModuleIsDroppedWithItsEdges(@TempDir Path root) throws IOException {
        Files.createDirectories(root);
        Files.writeString(root.resolve("pom.xml"), aggregatorPom("parent", "alpha", "legacy-beta"));
        writeModulePom(root.resolve("alpha"), "alpha", "legacy-beta");
        writeModulePom(root.resolve("legacy-beta"), "legacy-beta");

        Graph graph = new BuildReactorParser(Set.of("legacy-*")).parse(root);

        assertEquals(Set.of("parent", "alpha"), ids(graph));
        assertFalse(hasEdge(graph, "alpha", "legacy-beta", "REQUIRES"));
    }

    // ------------------------------------------------------------------ Gradle

    @Test
    void readsGradleIncludesWhenThereIsNoPom(@TempDir Path root) throws IOException {
        Files.writeString(root.resolve("settings.gradle.kts"),
                "rootProject.name = \"demo\"\n"
              + "include(\"alpha\")\n"
              + "include(\"beta\")\n");

        Graph graph = parser.parse(root);

        assertEquals(Set.of("demo", "alpha", "beta"), ids(graph));
        assertTrue(hasEdge(graph, "demo", "alpha", "HAS"));
    }

    /**
     * {@code include("../outside")} and the colon spelling {@code include(":..:outside")} both
     * resolve to a directory beside the root. Maven's walk already refused that; Gradle's did not.
     */
    @Test
    void gradleIncludesEscapingTheRootAreNotFollowed(@TempDir Path root) throws IOException {
        Path repo = Files.createDirectories(root.resolve("repo"));
        Path outside = Files.createDirectories(root.resolve("outside"));
        Files.writeString(outside.resolve("build.gradle.kts"), "dependencies { implementation(project(\":alpha\")) }\n");
        Files.writeString(repo.resolve("settings.gradle.kts"),
                "rootProject.name = \"demo\"\n"
              + "include(\"alpha\")\n"
              + "include(\"../outside\")\n"
              + "include(\":..:..:outside\")\n");

        Graph graph = parser.parse(repo);

        assertEquals(Set.of("demo", "alpha"), ids(graph),
                "an include() resolving outside the root must not become a module");
    }

    @Test
    void aSymlinkedGradleProjectLeadingOutOfTheRootIsNotFollowed(@TempDir Path root) throws IOException {
        Path repo = Files.createDirectories(root.resolve("repo"));
        Path outside = Files.createDirectories(root.resolve("outside"));
        Files.writeString(outside.resolve("build.gradle.kts"), "dependencies { implementation(project(\":alpha\")) }\n");
        Files.writeString(repo.resolve("settings.gradle.kts"),
                "rootProject.name = \"demo\"\ninclude(\"alpha\", \"linked\")\n");
        symlinkOrAbort(repo.resolve("linked"), outside);

        Graph graph = parser.parse(repo);

        assertEquals(Set.of("demo", "alpha"), ids(graph),
                "a project reached through a symlink out of the tree must not become a module");
    }

    @Test
    void readsMultipleProjectsFromOneIncludeCall(@TempDir Path root) throws IOException {
        Files.writeString(root.resolve("settings.gradle.kts"),
                "rootProject.name = \"demo\"\n"
              + "include(\"alpha\", \"beta\", \"gamma\")\n");

        Graph graph = parser.parse(root);

        assertTrue(ids(graph).containsAll(Set.of("alpha", "beta", "gamma")));
    }

    @Test
    void readsGroovyCommandSyntaxIncludes(@TempDir Path root) throws IOException {
        Files.writeString(root.resolve("settings.gradle"),
                "rootProject.name = 'demo'\n"
              + "include ':alpha', ':beta'\n");

        Graph graph = parser.parse(root);

        assertTrue(ids(graph).containsAll(Set.of("alpha", "beta")));
    }

    @Test
    void projectDependenciesBetweenGradleModulesBecomeRequires(@TempDir Path root) throws IOException {
        Files.writeString(root.resolve("settings.gradle.kts"),
                "rootProject.name = \"demo\"\ninclude(\"alpha\", \"beta\")\n");
        Path beta = Files.createDirectories(root.resolve("beta"));
        Files.createDirectories(root.resolve("alpha"));
        Files.writeString(beta.resolve("build.gradle.kts"),
                "dependencies {\n    implementation(project(\":alpha\"))\n}\n");

        Graph graph = parser.parse(root);

        assertTrue(hasEdge(graph, "beta", "alpha", "REQUIRES"));
    }

    // --- modern reactor constructs (#277) ---

    /**
     * Gradle's type-safe project accessors name a project by its camel-cased path:
     * include("core-model") is projects.coreModel and :libs:util is projects.libs.util. Only the
     * string form project(":x") used to count, so a build on accessors drew no REQUIRES at all.
     */
    @Test
    void typeSafeProjectAccessorsBecomeRequires(@TempDir Path root) throws IOException {
        Files.writeString(root.resolve("settings.gradle.kts"),
                "rootProject.name = \"demo\"\n"
              + "include(\"core-model\", \"app\", \":libs:string_utils\")\n");
        Files.createDirectories(root.resolve("core-model"));
        Files.writeString(root.resolve("core-model/build.gradle.kts"), "plugins { java }\n");
        Files.createDirectories(root.resolve("libs/string_utils"));
        Files.writeString(root.resolve("libs/string_utils/build.gradle.kts"), "plugins { java }\n");
        Files.createDirectories(root.resolve("app"));
        Files.writeString(root.resolve("app/build.gradle.kts"), """
                dependencies {
                    implementation(projects.coreModel)
                    implementation(projects.libs.stringUtils)
                }
                """);

        Graph graph = parser.parse(root);

        assertTrue(hasEdge(graph, "app", "core-model", "REQUIRES"), "projects.coreModel is core-model");
        assertTrue(hasEdge(graph, "app", "string_utils", "REQUIRES"), "projects.libs.stringUtils is :libs:string_utils");
    }

    /** A module declared only inside a <profile> is still part of the reactor when that profile is active. */
    @Test
    void mavenModulesDeclaredInProfilesAreModules(@TempDir Path root) throws IOException {
        Files.createDirectories(root);
        Files.writeString(root.resolve("pom.xml"), """
                <project><artifactId>parent</artifactId>
                  <modules><module>alpha</module></modules>
                  <profiles>
                    <profile><id>extra</id><modules><module>beta</module></modules></profile>
                  </profiles>
                </project>
                """);
        writeModulePom(root.resolve("alpha"), "alpha");
        writeModulePom(root.resolve("beta"), "beta", "alpha");

        Graph graph = parser.parse(root);

        assertEquals(Set.of("parent", "alpha", "beta"), ids(graph));
        assertTrue(hasEdge(graph, "parent", "beta", "HAS"));
        assertTrue(hasEdge(graph, "beta", "alpha", "REQUIRES"));
    }

    // ------------------------------------------------------------------ Gradle composite builds (#299)

    private static void write(Path root, String relative, String content) throws IOException {
        Path file = root.resolve(relative);
        Files.createDirectories(file.getParent());
        Files.writeString(file, content);
    }

    /** demo (alpha, beta) including the build shared (core, util), whose group is com.acme. */
    private static void compositeBuild(Path root) throws IOException {
        write(root, "settings.gradle.kts",
                "rootProject.name = \"demo\"\nincludeBuild(\"shared\")\ninclude(\"alpha\", \"beta\")\n");
        write(root, "alpha/build.gradle.kts", "");
        write(root, "beta/build.gradle.kts", "");
        write(root, "shared/settings.gradle.kts", "rootProject.name = \"acme-shared\"\ninclude(\"core\", \"util\")\n");
        write(root, "shared/build.gradle.kts", "allprojects { \n    group = \"com.acme\"\n}\n");
        write(root, "shared/core/build.gradle.kts", "");
        write(root, "shared/util/build.gradle.kts", "dependencies { api(project(\":core\")) }\n");
    }

    @Test
    void anIncludedBuildInsideTheRootIsDrawnWithItsProjects(@TempDir Path root) throws IOException {
        compositeBuild(root);

        Graph graph = parser.parse(root);

        assertEquals(Set.of("demo", "alpha", "beta", ":shared", ":shared:core", ":shared:util"), ids(graph));
        assertEquals("shared", graph.findNode(":shared").getLabel());
        assertEquals("shared:core", graph.findNode(":shared:core").getLabel());
        assertTrue(hasEdge(graph, "demo", ":shared", EdgeType.HAS));
        assertTrue(hasEdge(graph, ":shared", ":shared:core", EdgeType.HAS));
        assertFalse(hasEdge(graph, "demo", ":shared:core", EdgeType.HAS));
        assertTrue(hasEdge(graph, ":shared:util", ":shared:core", EdgeType.REQUIRES));
    }

    /** Gradle replaces com.acme:core by the included project of that group and name, whatever the version. */
    @Test
    void aDependencyOnTheCoordinatesOfAnIncludedProjectBecomesRequires(@TempDir Path root) throws IOException {
        compositeBuild(root);
        write(root, "alpha/build.gradle.kts", "dependencies { implementation(\"com.acme:core:1.2\") }\n");
        write(root, "beta/build.gradle.kts", "dependencies { implementation 'com.acme:acme-shared'\n"
                + " implementation 'org.other:core:1.0' }\n");

        Graph graph = parser.parse(root);

        assertTrue(hasEdge(graph, "alpha", ":shared:core", EdgeType.REQUIRES));
        assertTrue(hasEdge(graph, "beta", ":shared", EdgeType.REQUIRES), "the build's own root project");
        assertFalse(hasEdge(graph, "beta", ":shared:core", EdgeType.REQUIRES), "another group's core is third-party");
    }

    @Test
    void aGroupIsReadFromTheProjectOrGradlePropertiesAndNeverGuessed(@TempDir Path root) throws IOException {
        compositeBuild(root);
        write(root, "shared/build.gradle.kts", "group = \"com.root.only\"\n"); // not its subprojects'
        write(root, "shared/util/build.gradle.kts", "group = 'com.util'\n");
        write(root, "alpha/build.gradle.kts",
                "dependencies { api(\"com.util:util:1\")\n api(\"com.root.only:core:1\")\n api(\"com.props:core:1\") }\n");

        Graph withoutProperties = parser.parse(root);
        write(root, "shared/gradle.properties", "version=1\ngroup=com.props\n");
        Graph withProperties = parser.parse(root);

        assertTrue(hasEdge(withoutProperties, "alpha", ":shared:util", EdgeType.REQUIRES));
        assertFalse(hasEdge(withoutProperties, "alpha", ":shared:core", EdgeType.REQUIRES), "no edge beats a wrong one");
        assertTrue(hasEdge(withProperties, "alpha", ":shared:core", EdgeType.REQUIRES));
    }

    @Test
    void aSingleProjectBuildThatIncludesAnotherIsDrawn(@TempDir Path root) throws IOException {
        write(root, "settings.gradle", "rootProject.name = 'app'\npluginManagement {\n    includeBuild 'build-logic'\n}\nincludeBuild 'lib'\n");
        write(root, "build.gradle", "dependencies { implementation 'com.acme:lib:1.0' }\n");
        write(root, "lib/settings.gradle", "");
        write(root, "lib/build.gradle", "group 'com.acme'\n");
        write(root, "build-logic/build.gradle", "");

        Graph graph = parser.parse(root);

        assertEquals(Set.of("app", ":lib", ":build-logic"), ids(graph));
        assertTrue(hasEdge(graph, "app", ":lib", EdgeType.REQUIRES));
    }

    @Test
    void buildsIncludingEachOtherAreEachDrawnOnce(@TempDir Path root) throws IOException {
        compositeBuild(root);
        write(root, "shared/settings.gradle.kts", "includeBuild(\"..\")\nincludeBuild(\"../tools\")\ninclude(\"core\")\n");
        write(root, "tools/settings.gradle.kts", "includeBuild(\"../shared\")\n");

        Graph graph = parser.parse(root);

        assertEquals(Set.of("demo", "alpha", "beta", ":shared", ":shared:core", ":tools"), ids(graph));
        assertTrue(hasEdge(graph, ":shared", ":tools", EdgeType.HAS));
    }

    @Test
    void aProjectNameInBothBuildsIsTwoModules(@TempDir Path root) throws IOException {
        compositeBuild(root);
        write(root, "settings.gradle.kts", "rootProject.name = \"demo\"\nincludeBuild(\"shared\")\ninclude(\"core\", \"beta\")\n");
        write(root, "core/build.gradle.kts", "");
        write(root, "beta/build.gradle.kts", "dependencies { api(project(\":core\")) }\n");

        Graph graph = parser.parse(root);

        assertTrue(hasEdge(graph, "beta", "core", EdgeType.REQUIRES));
        assertFalse(hasEdge(graph, "beta", ":shared:core", EdgeType.REQUIRES));
    }

    /** The three ways to write a library in gradle/libs.versions.toml, and a bundle of them (#351). */
    @Test
    void aDependencyThroughAVersionCatalogBecomesRequires(@TempDir Path root) throws IOException {
        compositeBuild(root);
        write(root, "settings.gradle.kts", "rootProject.name = \"demo\"\nincludeBuild(\"shared\")\n"
                + "include(\"alpha\", \"beta\", \"gamma\", \"delta\")\n");
        write(root, "gradle/libs.versions.toml", """
                [versions]
                acme = "1.0"

                [libraries]
                acme-core = { module = "com.acme:core", version.ref = "acme" } # the shared core
                acmeUtil = { group = "com.acme", name = "util", version = "1.0" }
                whole_thing = "com.acme:acme-shared:1.0"
                acme-core-extras = "org.other:extras:2.0"
                # old = "com.acme:core:0.1"

                [bundles]
                shared = [
                    "acme-core", # comes with util
                    "acmeUtil",
                ]
                """);
        write(root, "alpha/build.gradle.kts", "dependencies { implementation(libs.acme.core)\n api(libs.acmeUtil.get()) }\n");
        write(root, "beta/build.gradle.kts", "dependencies { implementation(libs.acme.core.extras)\n api(libs.old) }\n");
        write(root, "gamma/build.gradle", "dependencies { implementation libs.bundles.shared }\n");
        write(root, "delta/build.gradle.kts", "dependencies { implementation(libs.whole.thing) }\n");

        Graph graph = parser.parse(root);

        assertEquals(Set.of(":shared:core", ":shared:util"), requiredBy(graph, "alpha"));
        assertEquals(Set.of(), requiredBy(graph, "beta"), "another group's library, and an alias in a comment");
        assertEquals(Set.of(":shared:core", ":shared:util"), requiredBy(graph, "gamma"));
        assertEquals(Set.of(":shared"), requiredBy(graph, "delta"));
    }

    @Test
    void aBuildReadsItsOwnVersionCatalog(@TempDir Path root) throws IOException {
        compositeBuild(root);
        write(root, "settings.gradle.kts", "includeBuild(\"shared\")\nincludeBuild(\"tools\")\ninclude(\"alpha\")\n");
        write(root, "tools/build.gradle.kts", "dependencies { implementation(libs.core) }\n");
        write(root, "tools/gradle/libs.versions.toml", "[libraries]\ncore = \"com.acme:core:1.0\"\n");
        write(root, "alpha/build.gradle.kts", "dependencies { implementation(libs.core) }\n"); // has no catalog

        Graph graph = parser.parse(root);

        assertEquals(Set.of(":shared:core"), requiredBy(graph, ":tools"));
        assertEquals(Set.of(), requiredBy(graph, "alpha"));
    }

    private static Set<String> requiredBy(Graph graph, String source) {
        return graph.getEdges().stream()
                .filter(e -> e.getType().equals(EdgeType.REQUIRES) && e.getSourceId().equals(source))
                .map(e -> e.getTargetId()).collect(java.util.stream.Collectors.toSet());
    }

    /** Compared as spelled, loop/loop and other/loop/other would all be new builds, without end. */
    @Test
    void aBuildReachedAgainThroughASymlinkIsNotReadAgain(@TempDir Path root) throws IOException {
        compositeBuild(root);
        write(root, "shared/settings.gradle.kts",
                "includeBuild(\"loop\")\nincludeBuild(\"other\")\ninclude(\"core\")\n");
        symlinkOrAbort(root.resolve("shared/loop"), root.resolve("shared"));
        symlinkOrAbort(root.resolve("shared/other"), root.resolve("shared"));

        assertEquals(Set.of("demo", "alpha", "beta", ":shared", ":shared:core"), ids(parser.parse(root)));
    }

    @Test
    void anIncludedBuildOutsideTheRootIsNotRead(@TempDir Path dir) throws IOException {
        Path root = Files.createDirectories(dir.resolve("repo"));
        write(dir, "other-build/settings.gradle.kts", "include(\"secret\")\n");
        write(root, "settings.gradle.kts",
                "rootProject.name = \"demo\"\nincludeBuild(\"../other-build\")\ninclude(\"alpha\")\n");

        assertEquals(Set.of("demo", "alpha"), ids(parser.parse(root)));
    }

    @Test
    void aSymlinkedIncludedBuildLeadingOutOfTheRootIsNotRead(@TempDir Path dir) throws IOException {
        Path root = Files.createDirectories(dir.resolve("repo"));
        write(dir, "other-build/settings.gradle.kts", "include(\"secret\")\n");
        write(root, "settings.gradle.kts", "rootProject.name = \"demo\"\nincludeBuild(\"linked\")\ninclude(\"alpha\")\n");
        symlinkOrAbort(root.resolve("linked"), dir.resolve("other-build"));

        assertEquals(Set.of("demo", "alpha"), ids(parser.parse(root)));
    }

    @Test
    void mavenWinsWhenBothBuildSystemsAreDeclared(@TempDir Path root) throws IOException {
        mavenReactor(root, "parent", "alpha");
        Files.writeString(root.resolve("settings.gradle.kts"),
                "rootProject.name = \"gradle-name\"\ninclude(\"gradle-only\")\n");

        Graph graph = parser.parse(root);

        assertTrue(ids(graph).contains("parent"));
        assertFalse(ids(graph).contains("gradle-only"));
    }

    @Test
    void aDirectoryWithNoBuildFilesYieldsAnEmptyGraph(@TempDir Path root) {
        Graph graph = parser.parse(root);

        assertTrue(graph.getNodes().isEmpty());
        assertTrue(graph.getEdges().isEmpty());
    }

    @Test
    void anUnreadableInputYieldsAnEmptyGraphRatherThanAnException(@TempDir Path root) {
        Graph graph = parser.parse(root.resolve("does-not-exist"));

        assertTrue(graph.getNodes().isEmpty());
        assertTrue(parser.parse(null).getNodes().isEmpty());
    }

    // ------------------------------------------------------------------ fixtures

    private void mavenReactor(Path root, String parentArtifactId, String... modules) throws IOException {
        Files.createDirectories(root);
        Files.writeString(root.resolve("pom.xml"), aggregatorPom(parentArtifactId, modules));
        for (String module : modules) {
            Path dir = Files.createDirectories(root.resolve(module));
            if (!Files.exists(dir.resolve("pom.xml"))) {
                writeModulePom(dir, module);
            }
        }
    }

    private String aggregatorPom(String artifactId, String... modules) {
        StringBuilder sb = new StringBuilder("<project><artifactId>").append(artifactId)
                .append("</artifactId>\n  <modules>\n");
        for (String module : modules) {
            sb.append("    <module>").append(module).append("</module>\n");
        }
        return sb.append("  </modules>\n</project>\n").toString();
    }

    private void writeModulePom(Path dir, String artifactId, String... dependencies) throws IOException {
        Files.createDirectories(dir);
        StringBuilder sb = new StringBuilder("<project><artifactId>").append(artifactId)
                .append("</artifactId>\n  <dependencies>\n");
        for (String dependency : dependencies) {
            sb.append("    <dependency><groupId>x</groupId><artifactId>")
              .append(dependency).append("</artifactId></dependency>\n");
        }
        Files.writeString(dir.resolve("pom.xml"), sb.append("  </dependencies>\n</project>\n").toString());
    }

    /**
     * Creating a symlink needs a privilege Windows withholds by default, so the symlink cases run
     * on CI (Linux) and report as aborted, not passed, where the link cannot be made.
     */
    static void symlinkOrAbort(Path link, Path target) throws IOException {
        try {
            Files.createSymbolicLink(link, target);
        } catch (UnsupportedOperationException | FileSystemException e) {
            Assumptions.abort("cannot create a symbolic link here: " + e.getMessage());
        }
    }

    private Set<String> ids(Graph graph) {
        return graph.getNodes().stream().map(n -> n.getId()).collect(Collectors.toSet());
    }

    private boolean hasEdge(Graph graph, String source, String target, String type) {
        return graph.getEdges().stream().anyMatch(e -> matches(e, source, target, type));
    }

    private boolean matches(Edge edge, String source, String target, String type) {
        return source.equals(edge.getSourceId())
                && target.equals(edge.getTargetId())
                && type.equals(edge.getType());
    }
}
