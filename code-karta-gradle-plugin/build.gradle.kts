// The Gradle plugin (#298). Built by Gradle only: the Gradle API is not on Maven Central, so the Maven
// reactor cannot compile this module, and `mvn verify` does not see it. CI's Gradle job tests it.
plugins {
    `java-gradle-plugin`
    // For publishToMavenLocal, which is how to try the plugin. No remote repository is configured.
    `maven-publish`
    checkstyle
    pmd
    id("com.github.spotbugs") version "6.5.15"
}

// Maven runs the same four tools over the other modules, with these versions and rule files (#348).
// scripts/check-build-parity.py fails when a version here differs from pom.xml.
val checkstyleVersion = "14.5.0"
val pmdVersion = "7.30.0"
val spotbugsVersion = "4.10.5"
val errorproneVersion = "2.54.0"

// Main sources only, as in Maven.
checkstyle {
    toolVersion = checkstyleVersion
    configFile = rootProject.file("checkstyle.xml")
    sourceSets = listOf(project.sourceSets.main.get())
}

pmd {
    toolVersion = pmdVersion
    ruleSets = emptyList()
    ruleSetFiles = files(rootProject.file("pmd-ruleset.xml"))
    isConsoleOutput = true
    sourceSets = listOf(project.sourceSets.main.get())
}

spotbugs {
    toolVersion = spotbugsVersion
    effort = com.github.spotbugs.snom.Effort.MAX
    reportLevel = com.github.spotbugs.snom.Confidence.LOW
    excludeFilter = rootProject.file("spotbugs-exclude.xml")
}
tasks.named("spotbugsTest") { enabled = false }
tasks.named<com.github.spotbugs.snom.SpotBugsTask>("spotbugsMain") {
    reports.create("text") { required = true } // the failure names no bug; CI prints this file
}

tasks.named<JavaCompile>("compileJava") {
    options.compilerArgs.addAll(listOf("-XDcompilePolicy=simple", "-XDaddTypeAnnotationsToSymbol=true",
        "-Xplugin:ErrorProne", "-XDshould-stop.ifError=FLOW"))
    // Error Prone reads javac's internals, which need opening; .mvn/jvm.config is the one list of them.
    options.isFork = true
    options.forkOptions.jvmArgs = rootProject.file(".mvn/jvm.config").readText().trim().split(Regex("\\s+"))
}

dependencies {
    implementation(project(":code-karta-cli"))
    implementation(project(":code-karta-input"))
    annotationProcessor("com.google.errorprone:error_prone_core:$errorproneVersion")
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
