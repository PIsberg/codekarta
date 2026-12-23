package se.deversity.codekarta.gradle;

import org.gradle.api.NamedDomainObjectContainer;
import org.gradle.api.provider.Property;

/** {@code codekarta { }} in a build script. See {@code docs/GRADLE-PLUGIN.md}. */
public interface CodeKartaExtension extends DiagramOptions {

    /** Write {@code viewer.html} into the output directory, browsing every SVG under it. */
    Property<Boolean> getViewer();

    /** Fail the build when a diagram has nothing to draw, or nothing could be parsed. */
    Property<Boolean> getFailOnEmpty();

    /** One entry per diagram, named after its file. Empty means one diagram from the settings above. */
    NamedDomainObjectContainer<DiagramSpec> getDiagrams();
}
