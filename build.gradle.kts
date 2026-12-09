plugins {
    java
    application
    alias(libs.plugins.shadow)
    alias(libs.plugins.cyclonedx)
}

group = "poc"
version = "0.1.0"

java {
    toolchain { languageVersion = JavaLanguageVersion.of(25) }
}

repositories { mavenCentral() }

dependencies {
    implementation(libs.postgresql)
    implementation(libs.hikaricp)
    implementation(libs.jackson.databind)
    implementation(libs.jackson.yaml)
    implementation(libs.jackson.jsr310)
    implementation(libs.picocli)
    implementation(libs.hdrhistogram)
    implementation(libs.flyway.core)
    implementation(libs.flyway.postgresql)
    implementation(libs.log4j.core)
    implementation(libs.log4j.slf4j2)
    testImplementation(libs.testng)
    testImplementation(libs.assertj)
}

application { mainClass = "poc.cli.Main" }

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
    options.compilerArgs.addAll(listOf("-Xlint:all,-serial,-processing", "-parameters"))
}

tasks.test {
    useTestNG()
    systemProperty("poc.home", rootDir.absolutePath)
}

tasks.shadowJar {
    archiveFileName = "poc-all.jar"
    // Service files (Flyway database plugins, Log4j providers) must be merged, not dropped.
    duplicatesStrategy = DuplicatesStrategy.INCLUDE
    mergeServiceFiles()
}

// The SBOM of the runtime classpath feeds the license gate that runs as part of `build`.
tasks.cyclonedxDirectBom {
    includeConfigs = listOf("runtimeClasspath")
}
