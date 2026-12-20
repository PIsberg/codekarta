// The Gradle plugin (#298). Built by Gradle only: the Gradle API is not on Maven Central, so the Maven
// reactor cannot compile this module, and `mvn verify` does not see it. CI's Gradle job tests it.
plugins {
    `java-gradle-plugin`
    // For publishToMavenLocal, which is how to try the plugin. No remote repository is configured.
    `maven-publish`
}

dependencies {
    implementation(project(":code-karta-cli"))
    implementation(project(":code-karta-input"))
}

gradlePlugin {
    plugins {
        create("codekarta") {
            id = "se.deversity.codekarta"
            implementationClass = "se.deversity.codekarta.gradle.CodeKartaPlugin"
            displayName = "code-karta"
            description = "Draws class, module, sequence and state diagrams from Java source"
        }
    }
}

tasks.named<Test>("test") {
    systemProperty("codekarta.version", project.version.toString())
    // GradlePluginDocTest reads it, so a docs-only change must run the tests again.
    inputs.file(rootProject.file("docs/GRADLE-PLUGIN.md")).withPathSensitivity(PathSensitivity.RELATIVE)
}
