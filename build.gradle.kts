plugins {
    // Support writing the extension in Groovy (remove this if you don't want to)
    groovy
    // To optionally create a shadow/fat jar that bundle up any non-core dependencies
    id("com.gradleup.shadow") version "8.3.5"
    // QuPath Gradle extension convention plugin
    id("qupath-conventions")
}

qupathExtension {
    name = "qupath-extension-savia"
    group = "io.github.qupath"
    version = "1.0.0"
    description = "Export image patches and bounding-box labels for object detection. Labels are written in YOLO format."
    automaticModule = "io.github.qupath.extension.savia"
}

dependencies {

    // Main dependencies for most QuPath extensions
    shadow(libs.bundles.qupath)
    shadow(libs.bundles.logging)
    shadow(libs.qupath.fxtras)

    // If you aren't using Groovy, this can be removed
    shadow(libs.bundles.groovy)

    // For testing
    testImplementation(libs.bundles.qupath)
    testImplementation(libs.bundles.groovy)
    testImplementation(libs.bundles.logging)
    testImplementation(libs.junit)

}

tasks.test {
    useJUnitPlatform()
    systemProperty("java.awt.headless", "true")
}
dependencies {
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
    // Include the JavaFX API supplied by QuPath when testing observable class lists.
    testImplementation(files(sourceSets.main.get().compileClasspath))
}
