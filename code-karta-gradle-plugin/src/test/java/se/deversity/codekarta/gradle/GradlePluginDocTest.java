package se.deversity.codekarta.gradle;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/** docs/GRADLE-PLUGIN.md against the extension, as PluginDescriptorTest does for the Maven plugin. */
class GradlePluginDocTest {

    private static final Path DOC = Path.of("..", "docs", "GRADLE-PLUGIN.md");

    @Test
    void theSettingsTableNamesExactlyTheSettingsThatExist() throws Exception {
        Set<String> documented = Files.readAllLines(DOC).stream()
                .map(Pattern.compile("^\\| `([a-zA-Z]+)` \\|")::matcher)
                .filter(java.util.regex.Matcher::find)
                .map(m -> m.group(1))
                .collect(Collectors.toCollection(TreeSet::new));

        assertEquals(settingsOf(CodeKartaExtension.class), documented);
    }

    @Test
    void aDiagramEntryTakesNoSettingTheExtensionDoesNotHave() {
        Set<String> onlyInDiagram = settingsOf(DiagramSpec.class);
        onlyInDiagram.removeAll(settingsOf(CodeKartaExtension.class));

        assertEquals(Set.of(), onlyInDiagram, "every diagram setting has a value for all diagrams to inherit");
    }

    @Test
    void theDocumentedVersionIsTheVersionBeingBuilt() throws Exception {
        List<String> versions = Pattern.compile("se\\.deversity\\.codekarta\"\\) version \"([^\"]+)\"")
                .matcher(Files.readString(DOC)).results().map(r -> r.group(1)).distinct().toList();

        assertFalse(versions.isEmpty(), "the page shows how to apply the plugin");
        assertEquals(List.of(System.getProperty("codekarta.version")), versions);
    }

    private static Set<String> settingsOf(Class<?> type) {
        return Arrays.stream(type.getMethods())
                .filter(m -> org.gradle.api.provider.HasConfigurableValue.class.isAssignableFrom(m.getReturnType())
                        || org.gradle.api.NamedDomainObjectContainer.class.isAssignableFrom(m.getReturnType()))
                .map(Method::getName)
                .map(n -> Character.toLowerCase(n.charAt(3)) + n.substring(4))
                .collect(Collectors.toCollection(TreeSet::new));
    }
}
