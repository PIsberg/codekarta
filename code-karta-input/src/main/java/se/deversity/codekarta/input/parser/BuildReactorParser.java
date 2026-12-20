package se.deversity.codekarta.input.parser;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;
import se.deversity.codekarta.core.model.Edge;
import se.deversity.codekarta.core.model.EdgeType;
import se.deversity.codekarta.core.model.Graph;
import se.deversity.codekarta.core.model.Node;
import se.deversity.codekarta.core.model.NodeType;
import se.deversity.vibetags.annotations.AIArchitecture;
import se.deversity.vibetags.annotations.AIContext;
import se.deversity.vibetags.annotations.AIParallelTests;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.logging.Logger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads a build-tool reactor — Maven {@code <modules>} or Gradle {@code include(...)} — and
 * produces the same MODULE/REQUIRES shape that {@link ModuleInfoParser} produces from JPMS.
 *
 * <p>The cross-module question ("which of our modules depends on which?") is asked far more
 * often in build-tool multi-module projects than in JPMS ones, and most Java repositories —
 * including code-karta's own downstream consumers — have a reactor but no {@code
 * module-info.java} anywhere. Answering that question only for JPMS meant answering it for
 * almost nobody.
 *
 * <p>Two edge kinds come out of a reactor:
 * <ul>
 *   <li>{@code HAS} — the aggregator declares this module. This is containment, not dependency.</li>
 *   <li>{@code REQUIRES} — this module declares a dependency on a sibling in the same reactor.
 *       Dependencies outside the reactor (third-party, JDK) are dropped: they are numerous,
 *       and none of them answer the cross-module question.</li>
 * </ul>
 *
 * <p>A build that Gradle includes with {@code includeBuild} is drawn the same way when it lies inside
 * the input root, its projects as {@code :shared:core} (#299).
 */
@AIContext(
    focus = "Reactor membership comes from the build files, never from the directory layout: a directory holding a pom.xml is not a module unless some aggregator lists it. Only intra-reactor dependencies become REQUIRES edges.",
    avoids = "Resolving property placeholders, profiles, or dependencyManagement — this is a structural read, not a build. Following <module>, include() or includeBuild() paths outside the reactor root."
)
@AIArchitecture(belongsTo = "input", cannotReference = {"layout", "render", "cli"})
@AIParallelTests(reason = "BuildReactorParserTest writes a synthetic reactor into its own @TempDir rather than reading this repository's build files — the parser's whole job is reading build files, so a shared or real fixture would couple cases to each other and to unrelated build changes.")
public class BuildReactorParser {

    private static final Logger log = Logger.getLogger(BuildReactorParser.class.getName());

    private final Set<String> customExcludes;

    public BuildReactorParser() {
        this(java.util.Collections.emptySet());
    }

    /** @param customExcludes {@code --exclude} patterns; a matching module is dropped with its edges */
    public BuildReactorParser(Set<String> customExcludes) {
        this.customExcludes = ParserSupport.normalizeExcludes(customExcludes);
    }

    /** Guards against a pom that lists itself, directly or through a cycle of aggregators. */
    private static final int MAX_REACTOR_DEPTH = 32;

    /** {@code include("a", ":b:c")} — Kotlin and Groovy parenthesised form. */
    private static final Pattern GRADLE_INCLUDE_CALL =
            Pattern.compile("\\binclude\\s*\\(([^)]*)\\)", Pattern.DOTALL);
    /** {@code include ':a', ':b'} — Groovy command-syntax form. */
    private static final Pattern GRADLE_INCLUDE_BARE =
            Pattern.compile("(?m)^\\s*include\\s+([\"':][^\\n]*)$");
    /** {@code includeBuild("shared")} and {@code includeBuild 'shared'}, in {@code pluginManagement} too. */
    private static final Pattern GRADLE_INCLUDE_BUILD =
            Pattern.compile("\\bincludeBuild\\s*\\(?\\s*[\"']([^\"']+)[\"']");
    /** {@code "group:name"} or {@code "group:name:version"}. */
    private static final Pattern GRADLE_COORDINATES =
            Pattern.compile("[\"']([\\w.\\-]+:[\\w.\\-]+)(?::[^\"']*)?[\"']");
    /** {@code libs.acme.core}: an entry of the version catalog. */
    private static final Pattern GRADLE_CATALOG_ACCESSOR = Pattern.compile("\\blibs\\.([A-Za-z][\\w.]*)");
    private static final Pattern TOML_TABLE = Pattern.compile("\\s*\\[\\s*([\\w.\\-]+)\\s*]\\s*(?:#.*)?");
    private static final Pattern TOML_ENTRY = Pattern.compile("(?m)^\\s*[\"']?([\\w.\\-]+)[\"']?\\s*=\\s*(\\S.*)$");
    private static final Pattern TOML_ARRAY =
            Pattern.compile("(?m)^\\s*[\"']?([\\w.\\-]+)[\"']?\\s*=\\s*\\[([^]]*)]");
    private static final Pattern TOML_GROUP = Pattern.compile("\\bgroup\\s*=\\s*[\"']([^\"']+)[\"']");
    private static final Pattern TOML_NAME = Pattern.compile("\\bname\\s*=\\s*[\"']([^\"']+)[\"']");
    private static final Pattern GRADLE_GROUP =
            Pattern.compile("(?m)^\\s*(?:project\\.)?group\\s*=?\\s*[\"']([^\"']+)[\"']");
    private static final Pattern GRADLE_PROPERTIES_GROUP =
            Pattern.compile("(?m)^\\s*group\\s*[=:]\\s*(\\S+)");
    private static final Pattern GRADLE_ALL_PROJECTS = Pattern.compile("\\b(?:allprojects|subprojects)\\b");
    private static final Pattern QUOTED = Pattern.compile("[\"']([^\"']+)[\"']");
    private static final Pattern GRADLE_ROOT_NAME =
            Pattern.compile("rootProject\\.name\\s*=\\s*[\"']([^\"']+)[\"']");
    /** {@code implementation(project(":a"))} and the Groovy {@code project ':a'} spelling. */
    /** {@code implementation(projects.coreModel)}: a type-safe project accessor chain. */
    private static final Pattern GRADLE_PROJECT_ACCESSOR =
            Pattern.compile("\\bprojects\\.([A-Za-z_][\\w.]*)");
    private static final Pattern GRADLE_PROJECT_REF =
            Pattern.compile("\\bproject\\s*\\(?\\s*[\"']([:\\w.\\-]+)[\"']");

    /**
     * Reads whichever reactor the directory declares, preferring Maven when both are present.
     *
     * @return a MODULE graph, or an empty graph when the directory declares no reactor
     */
    public Graph parse(Path inputRoot) {
        Graph graph = new Graph();
        if (inputRoot == null || !Files.isDirectory(inputRoot)) {
            return graph;
        }
        // Absolutise before anything else. The reactor walk needs each pom's parent directory
        // to resolve its <module> entries against, and the caller's spelling decides whether
        // there is one: `--input .` normalises to the bare path "pom.xml", whose getParent()
        // is null, and every module then looks unreadable. Which is exactly how this was found
        // — against a real repo, where the Gradle fallback quietly covered for the failure.
        Path root = inputRoot.toAbsolutePath().normalize();
        Path realRoot = realPath(root);
        if (realRoot == null) {
            return graph;
        }
        Path rootPom = root.resolve("pom.xml");
        if (Files.isRegularFile(rootPom) && staysInside(root, realRoot, rootPom)) {
            parseMaven(root, realRoot, graph);
        }
        if (graph.getNodes().isEmpty()) {
            parseGradle(root, realRoot, graph);
        }
        ParserSupport.dropExcluded(graph, customExcludes);
        return graph;
    }

    // ------------------------------------------------------------------ Maven

    private void parseMaven(Path root, Path realRoot, Graph graph) {
        // artifactId → its own pom, in reactor declaration order
        Map<String, Path> reactor = new LinkedHashMap<>();
        // aggregator artifactId → the artifactIds it declares
        Map<String, List<String>> aggregation = new LinkedHashMap<>();

        Deque<Path> queue = new ArrayDeque<>();
        Set<Path> visited = new LinkedHashSet<>();
        queue.add(root.resolve("pom.xml"));

        int depth = 0;
        while (!queue.isEmpty() && depth++ < MAX_REACTOR_DEPTH * MAX_REACTOR_DEPTH) {
            Path pom = queue.poll().normalize();
            if (!visited.add(pom)) {
                continue;
            }
            Document doc = readXml(pom);
            if (doc == null) {
                continue;
            }
            Element project = doc.getDocumentElement();
            String artifactId = childText(project, "artifactId");
            if (artifactId == null) {
                log.warning(() -> "No <artifactId> in " + pom + ", skipping it.");
                continue;
            }
            reactor.put(artifactId, pom);

            Path base = pom.getParent();
            for (String module : moduleEntries(project)) {
                Path modulePom = resolveModulePom(root, realRoot, base, module);
                if (modulePom == null) {
                    log.warning(() -> "Module '" + module + "' declared in " + pom + " is not readable, skipping it.");
                    continue;
                }
                aggregation.computeIfAbsent(artifactId, k -> new ArrayList<>()).add(modulePom.toString());
                queue.add(modulePom);
            }
        }

        if (reactor.size() < 2) {
            // A single pom with no modules is not a reactor; saying so beats drawing one box.
            return;
        }

        for (String artifactId : reactor.keySet()) {
            graph.addNodeIfAbsent(new Node(artifactId, NodeType.MODULE, artifactId));
        }

        // Containment: rewrite the recorded pom paths back to artifactIds now that all are known.
        Map<Path, String> byPom = new LinkedHashMap<>();
        reactor.forEach((id, pom) -> byPom.put(pom, id));
        aggregation.forEach((parent, children) -> {
            for (String childPom : children) {
                String child = byPom.get(Path.of(childPom));
                if (child != null) {
                    addEdge(graph, parent, child, EdgeType.HAS);
                }
            }
        });

        // Dependency: only edges whose target is a sibling in this same reactor.
        reactor.forEach((artifactId, pom) -> {
            Document doc = readXml(pom);
            if (doc == null) {
                return;
            }
            for (String dep : dependencyArtifactIds(doc.getDocumentElement())) {
                if (!dep.equals(artifactId) && reactor.containsKey(dep)) {
                    addEdge(graph, artifactId, dep, EdgeType.REQUIRES);
                }
            }
        });
    }

    /**
     * Resolves a {@code <module>} entry, which may name a directory or a pom file directly.
     *
     * @return the module's pom, or {@code null} when it is missing or escapes the reactor root
     */
    private Path resolveModulePom(Path root, Path realRoot, Path base, String module) {
        if (base == null || module.isBlank()) {
            return null;
        }
        Path candidate = base.resolve(module).normalize();
        if (Files.isDirectory(candidate)) {
            candidate = candidate.resolve("pom.xml");
        }
        // A <module> reaching outside the tree the caller pointed at is not something to follow.
        if (!staysInside(root, realRoot, candidate)) {
            log.warning(() -> "Module '" + module + "' resolves outside " + root + ", skipping it.");
            return null;
        }
        return Files.isRegularFile(candidate) ? candidate : null;
    }

    private List<String> dependencyArtifactIds(Element project) {
        List<String> ids = new ArrayList<>();
        for (Element dependencies : directChildren(project, "dependencies")) {
            for (Element dependency : directChildren(dependencies, "dependency")) {
                String id = childText(dependency, "artifactId");
                if (id != null) {
                    ids.add(id);
                }
            }
        }
        return ids;
    }

    // ------------------------------------------------------------------ Gradle

    /**
     * One build of a Gradle composite. {@code path} is Gradle's own name for it: empty for the build
     * being read, {@code :shared} for one it includes from a directory {@code shared}.
     */
    private record GradleBuild(String path, String rootProject, Path dir, Map<String, Path> projects,
                               Map<String, String> accessors, Map<String, List<String>> catalog,
                               List<Path> includes) {

        /** Node id of the build's root project. */
        String rootId() {
            return path.isEmpty() ? rootProject : path;
        }

        /** Node id of a project: its name, or {@code :shared:core}, so one name in two builds is two nodes. */
        String idOf(String project) {
            return path.isEmpty() ? project : path + ":" + project;
        }
    }

    private void parseGradle(Path root, Path realRoot, Graph graph) {
        List<GradleBuild> builds = gradleBuilds(root, realRoot, graph);
        if (builds.isEmpty() || builds.size() == 1 && builds.get(0).projects().isEmpty()) {
            graph.setNodes(new ArrayList<>());
            return;
        }
        Map<String, String> includedByCoordinates = new LinkedHashMap<>();
        for (GradleBuild build : builds) {
            if (!build.path().isEmpty()) {
                addCoordinates(root, realRoot, build, includedByCoordinates);
            }
        }
        for (GradleBuild build : builds) {
            String rootScript = gradleScript(root, realRoot, build.dir());
            addIncludedRequires(graph, build, build.rootId(), rootScript, includedByCoordinates);
            build.projects().forEach((name, dir) -> {
                String script = gradleScript(root, realRoot, dir);
                addProjectRequires(graph, build, name, script);
                addIncludedRequires(graph, build, build.idOf(name), script, includedByCoordinates);
            });
        }
    }

    /**
     * The build at {@code root} and every build it includes, directly or through another, with their
     * nodes and HAS edges added. One outside the root is not read, as for modules (#264), and
     * builds that include each other are each read once.
     */
    private List<GradleBuild> gradleBuilds(Path root, Path realRoot, Graph graph) {
        List<GradleBuild> builds = new ArrayList<>();
        GradleBuild main = readGradleBuild(root, realRoot, root, "");
        if (main == null) {
            return builds;
        }
        Deque<GradleBuild> queue = new ArrayDeque<>(List.of(main));
        // Real paths: through a symlink back up the tree one build has endless spellings.
        Set<Path> seen = new LinkedHashSet<>(Set.of(realRoot));
        addBuildNodes(graph, main);
        while (!queue.isEmpty()) {
            GradleBuild build = queue.poll();
            builds.add(build);
            for (Path dir : build.includes()) {
                if (!staysInside(root, realRoot, dir)) {
                    log.info(() -> "Included build " + dir + " is outside " + root + ", leaving it out.");
                    continue;
                }
                Path real = Files.isDirectory(dir) ? realPath(dir) : null;
                GradleBuild included = real != null && seen.add(real)
                        ? readGradleBuild(root, realRoot, dir, ":" + dir.getFileName()) : null;
                if (included != null) {
                    addBuildNodes(graph, included);
                    addEdge(graph, build.rootId(), included.rootId(), EdgeType.HAS);
                    queue.add(included);
                }
            }
        }
        return builds;
    }

    private void addBuildNodes(Graph graph, GradleBuild build) {
        graph.addNodeIfAbsent(new Node(build.rootId(), NodeType.MODULE, label(build.rootId())));
        build.projects().keySet().forEach(name ->
                graph.addNodeIfAbsent(new Node(build.idOf(name), NodeType.MODULE, label(build.idOf(name)))));
        build.projects().keySet().forEach(name ->
                addEdge(graph, build.rootId(), build.idOf(name), EdgeType.HAS));
    }

    private static String label(String id) {
        return id.startsWith(":") ? id.substring(1) : id;
    }

    /** {@code null} when there is no build in {@code dir}. An included build may have no settings file. */
    private GradleBuild readGradleBuild(Path root, Path realRoot, Path dir, String path) {
        Path settings = firstExisting(dir, "settings.gradle.kts", "settings.gradle");
        String source = settings != null && staysInside(root, realRoot, settings) ? readText(settings) : null;
        if (source == null) {
            if (path.isEmpty() || gradleScript(root, realRoot, dir) == null) {
                return null;
            }
            source = "";
        }

        // ":a:b" is Gradle's project path; the last segment is the project's name.
        Map<String, Path> projects = new LinkedHashMap<>();
        // projects.libs.stringUtils, Gradle's type-safe accessor for ":libs:string_utils" -> project name
        Map<String, String> accessors = new LinkedHashMap<>();
        for (String projectPath : includedPaths(source)) {
            String name = projectPath.substring(projectPath.lastIndexOf(':') + 1);
            if (name.isEmpty()) {
                continue;
            }
            Path projectDir = dir;
            for (String segment : projectPath.split(":")) {
                if (!segment.isEmpty()) {
                    projectDir = projectDir.resolve(segment);
                }
            }
            // The same boundary parseMaven keeps: include("../x") or include(":..:x"), or a
            // project directory that is a symlink out of the checkout, is not part of this reactor.
            if (!staysInside(root, realRoot, projectDir)) {
                log.warning(() -> "Gradle project '" + projectPath + "' resolves outside " + root + ", skipping it.");
                continue;
            }
            projects.put(name, projectDir.normalize());
            accessors.put(accessor(projectPath), name);
        }
        List<Path> includes = new ArrayList<>();
        Matcher included = GRADLE_INCLUDE_BUILD.matcher(source);
        while (included.find()) {
            includes.add(dir.resolve(included.group(1)).normalize());
        }
        Matcher rootName = GRADLE_ROOT_NAME.matcher(source);
        String rootProject = rootName.find() ? rootName.group(1) : String.valueOf(dir.normalize().getFileName());
        return new GradleBuild(path, rootProject, dir, projects, accessors, versionCatalog(root, realRoot, dir), includes);
    }

    /**
     * What each accessor of the build's version catalog stands for (#351): {@code acme.core} for the
     * library {@code acme-core}, as {@code group:name}, and {@code bundles.shared} for all libraries
     * of a bundle. Only {@code gradle/libs.versions.toml}, the catalog that Gradle reads unasked.
     */
    private Map<String, List<String>> versionCatalog(Path root, Path realRoot, Path dir) {
        Map<String, List<String>> catalog = new LinkedHashMap<>();
        Path file = dir.resolve("gradle").resolve("libs.versions.toml");
        String toml = Files.isRegularFile(file) && staysInside(root, realRoot, file) ? readText(file) : null;
        if (toml == null) {
            return catalog;
        }
        Matcher library = TOML_ENTRY.matcher(tomlTable(toml, "libraries"));
        while (library.find()) {
            String value = library.group(2);
            String group = firstGroup(TOML_GROUP, value);
            String name = firstGroup(TOML_NAME, value);
            String coordinates = group != null && name != null ? group + ":" + name
                    : firstGroup(GRADLE_COORDINATES, value);
            if (coordinates != null) {
                catalog.put(catalogAccessor(library.group(1)), List.of(coordinates));
            }
        }
        Matcher bundle = TOML_ARRAY.matcher(tomlTable(toml, "bundles"));
        while (bundle.find()) {
            List<String> coordinates = new ArrayList<>();
            Matcher alias = QUOTED.matcher(bundle.group(2));
            while (alias.find()) {
                coordinates.addAll(catalog.getOrDefault(catalogAccessor(alias.group(1)), List.of()));
            }
            catalog.put("bundles." + catalogAccessor(bundle.group(1)), coordinates);
        }
        return catalog;
    }

    /** {@code my-lib_core} is {@code my.lib.core} in a build script. */
    private static String catalogAccessor(String alias) {
        return alias.replace('-', '.').replace('_', '.');
    }

    /** The lines of one {@code [table]}, without comment lines; empty when the file has no such table. */
    private static String tomlTable(String toml, String table) {
        StringBuilder body = new StringBuilder();
        boolean inside = false;
        for (String line : toml.split("\\R")) {
            Matcher header = TOML_TABLE.matcher(line);
            if (header.matches()) {
                inside = header.group(1).equals(table);
            } else if (inside && !line.isBlank() && line.strip().charAt(0) != '#') {
                body.append(line).append('\n');
            }
        }
        return body.toString();
    }

    /** The build script in {@code dir}, or {@code null} when there is none inside the root. */
    private String gradleScript(Path root, Path realRoot, Path dir) {
        Path file = firstExisting(dir, "build.gradle.kts", "build.gradle");
        return file == null || !staysInside(root, realRoot, file) ? null : readText(file);
    }

    /** Dependencies on projects of the same build, {@code project(":core")} or {@code projects.core}. */
    private void addProjectRequires(Graph graph, GradleBuild build, String name, String script) {
        if (script == null) {
            return;
        }
        Matcher refs = GRADLE_PROJECT_REF.matcher(script);
        while (refs.find()) {
            String target = refs.group(1);
            target = target.substring(target.lastIndexOf(':') + 1);
            if (!target.equals(name) && build.projects().containsKey(target)) {
                addEdge(graph, build.idOf(name), build.idOf(target), EdgeType.REQUIRES);
            }
        }
        // implementation(projects.coreModel): only the string form above used to count, so a
        // build written with type-safe accessors drew no dependencies at all (issue #277).
        Matcher typed = GRADLE_PROJECT_ACCESSOR.matcher(script);
        while (typed.find()) {
            String target = accessorTarget(typed.group(1), build.accessors());
            if (target != null && !target.equals(name)) {
                addEdge(graph, build.idOf(name), build.idOf(target), EdgeType.REQUIRES);
            }
        }
    }

    /** Dependencies on a project of an included build, which Gradle puts in place of the module it names. */
    private void addIncludedRequires(Graph graph, GradleBuild build, String source, String script,
                                     Map<String, String> byCoordinates) {
        if (script == null || byCoordinates.isEmpty()) {
            return;
        }
        List<String> dependencies = new ArrayList<>();
        Matcher written = GRADLE_COORDINATES.matcher(script);
        while (written.find()) {
            dependencies.add(written.group(1));
        }
        Matcher cataloged = GRADLE_CATALOG_ACCESSOR.matcher(script);
        while (cataloged.find()) {
            List<String> named = accessorTarget(cataloged.group(1), build.catalog());
            dependencies.addAll(named == null ? List.of() : named);
        }
        for (String dependency : dependencies) {
            String target = byCoordinates.get(dependency);
            if (target != null && !target.equals(source)) {
                addEdge(graph, source, target, EdgeType.REQUIRES);
            }
        }
    }

    /**
     * {@code group:name} of the build's projects. One whose group is not written where this can read
     * it, in a convention plugin for example, is left out: no edge beats a wrong one.
     */
    private void addCoordinates(Path root, Path realRoot, GradleBuild build, Map<String, String> byCoordinates) {
        String rootScript = gradleScript(root, realRoot, build.dir());
        Path file = build.dir().resolve("gradle.properties");
        String properties = Files.isRegularFile(file) && staysInside(root, realRoot, file) ? readText(file) : null;
        String fromProperties = firstGroup(GRADLE_PROPERTIES_GROUP, properties);
        String rootGroup = firstGroup(GRADLE_GROUP, rootScript);

        String ofRoot = rootGroup != null ? rootGroup : fromProperties;
        if (ofRoot != null) {
            byCoordinates.put(ofRoot + ":" + build.rootProject(), build.rootId());
        }
        // A plain "group =" in the root script is the root project's alone.
        boolean shared = rootScript != null && GRADLE_ALL_PROJECTS.matcher(rootScript).find();
        String inherited = shared && rootGroup != null ? rootGroup : fromProperties;
        build.projects().forEach((name, dir) -> {
            String own = firstGroup(GRADLE_GROUP, gradleScript(root, realRoot, dir));
            String group = own != null ? own : inherited;
            if (group != null) {
                byCoordinates.put(group + ":" + name, build.idOf(name));
            }
        });
    }

    private static String firstGroup(Pattern pattern, String source) {
        if (source == null) {
            return null;
        }
        Matcher matcher = pattern.matcher(source);
        return matcher.find() ? matcher.group(1) : null;
    }

    /**
     * Gradle's accessor for a project path: each segment camel-cased at its dashes and
     * underscores, joined by dots. {@code ":libs:string_utils"} is {@code libs.stringUtils}.
     */
    static String accessor(String path) {
        StringBuilder out = new StringBuilder();
        for (String segment : path.split(":")) {
            if (segment.isEmpty()) {
                continue;
            }
            if (out.length() > 0) {
                out.append('.');
            }
            boolean upper = false;
            boolean first = true;
            for (char c : segment.toCharArray()) {
                if (c == '-' || c == '_') {
                    upper = !first;
                    continue;
                }
                out.append(first ? Character.toLowerCase(c) : upper ? Character.toUpperCase(c) : c);
                upper = false;
                first = false;
            }
        }
        return out.toString();
    }

    /** What a chain such as {@code projects.a.b.c} names: its longest prefix that is an accessor, if any. */
    private static <T> T accessorTarget(String chain, Map<String, T> accessors) {
        String candidate = chain;
        while (true) {
            T target = accessors.get(candidate);
            if (target != null) {
                return target;
            }
            int dot = candidate.lastIndexOf('.');
            if (dot < 0) {
                return null;
            }
            candidate = candidate.substring(0, dot);
        }
    }

    private Set<String> includedPaths(String settingsSource) {
        Set<String> paths = new LinkedHashSet<>();
        collectQuoted(GRADLE_INCLUDE_CALL.matcher(settingsSource), paths);
        collectQuoted(GRADLE_INCLUDE_BARE.matcher(settingsSource), paths);
        return paths;
    }

    private void collectQuoted(Matcher includeMatcher, Set<String> sink) {
        while (includeMatcher.find()) {
            Matcher quoted = QUOTED.matcher(includeMatcher.group(1));
            while (quoted.find()) {
                sink.add(quoted.group(1));
            }
        }
    }

    private Path firstExisting(Path dir, String... names) {
        for (String name : names) {
            Path candidate = dir.resolve(name);
            if (Files.isRegularFile(candidate)) {
                return candidate;
            }
        }
        return null;
    }

    // ------------------------------------------------------------------ helpers

    /**
     * Whether a path stays inside the reactor root, both as spelled and once symlinks are followed.
     *
     * <p>{@code normalize()} alone is lexical: {@code root/linked/pom.xml} passes it even when
     * {@code linked} is a symlink to somewhere else entirely, and an untrusted checkout can ship
     * that link. A path that does not exist has nothing to follow, so only the lexical check
     * applies; the caller's own existence check then drops it.
     */
    private static boolean staysInside(Path root, Path realRoot, Path candidate) {
        if (!candidate.normalize().startsWith(root)) {
            return false;
        }
        if (!Files.exists(candidate)) {
            return !Files.isSymbolicLink(candidate);
        }
        Path real = realPath(candidate);
        return real != null && real.startsWith(realRoot);
    }

    private static Path realPath(Path path) {
        try {
            return path.toRealPath();
        } catch (IOException | RuntimeException e) {
            log.warning(() -> "Cannot resolve " + path + ": " + e.getMessage());
            return null;
        }
    }

    private void addEdge(Graph graph, String source, String target, String type) {
        graph.addEdge(new Edge(source + "-" + type.toLowerCase(java.util.Locale.ROOT) + "-" + target,
                source, target, type));
    }

    private String readText(Path file) {
        try {
            return Files.readString(file);
        } catch (IOException | RuntimeException e) {
            log.warning(() -> "Failed to read " + file + ": " + e.getMessage());
            return null;
        }
    }

    /**
     * Parses a build file as XML with entity resolution switched off.
     *
     * <p>The input is somebody else's pom, so it is untrusted: a DOCTYPE with an external
     * entity would otherwise turn "draw me a module diagram" into a file read.
     */
    private Document readXml(Path file) {
        try {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
            factory.setXIncludeAware(false);
            factory.setExpandEntityReferences(false);
            factory.setNamespaceAware(false);
            return factory.newDocumentBuilder().parse(file.toFile());
        } catch (Exception e) {
            log.warning(() -> "Failed to parse " + file + ": " + e.getMessage());
            return null;
        }
    }

    /** Direct-child elements by tag name — {@code getElementsByTagName} would reach into nested poms. */
    private List<Element> directChildren(Element parent, String tag) {
        List<Element> found = new ArrayList<>();
        NodeList children = parent.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            if (children.item(i) instanceof Element element && tag.equals(element.getTagName())) {
                found.add(element);
            }
        }
        return found;
    }

    private String childText(Element parent, String tag) {
        List<Element> matches = directChildren(parent, tag);
        if (matches.isEmpty()) {
            return null;
        }
        String text = matches.get(0).getTextContent();
        return text == null || text.isBlank() ? null : text.trim();
    }

    /**
     * The modules a pom declares: its own {@code <modules>} and those of every {@code <profile>}.
     * A module that only a profile lists is still part of the reactor when the profile is active,
     * and this structural read does not evaluate activation, so it counts (issue #277).
     */
    private List<String> moduleEntries(Element project) {
        List<String> modules = new ArrayList<>(directChildTexts(project, "modules", "module"));
        for (Element profiles : directChildren(project, "profiles")) {
            for (Element profile : directChildren(profiles, "profile")) {
                for (String module : directChildTexts(profile, "modules", "module")) {
                    if (!modules.contains(module)) {
                        modules.add(module);
                    }
                }
            }
        }
        return modules;
    }

    private List<String> directChildTexts(Element parent, String containerTag, String itemTag) {
        List<String> texts = new ArrayList<>();
        for (Element container : directChildren(parent, containerTag)) {
            for (Element item : directChildren(container, itemTag)) {
                String text = item.getTextContent();
                if (text != null && !text.isBlank()) {
                    texts.add(text.trim());
                }
            }
        }
        return texts;
    }
}
