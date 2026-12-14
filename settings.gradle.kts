pluginManagement {
    repositories {
        gradlePluginPortal()
        mavenCentral()
    }
}

// Auto-provisions the Java 25 toolchain (build.gradle.kts) when no matching
// local JDK is present, e.g. in fresh CI / Claude Code on the web containers.
plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}


rootProject.name = "higher-kinded-j"
include(
    "hkj-core",
    "hkj-test",
    "hkj-processor",
    "hkj-examples",
    // The estate capstone: three modules, the shape of a multi-service estate
    "hkj-examples:estate-api",
    "hkj-examples:estate-clients",
    "hkj-examples:estate-service",
    "hkj-annotations", "hkj-api",
    "hkj-processor-plugins",
    "hkj-benchmarks",
    "hkj-openrewrite",
    "hkj-checker",
    "hkj-bom",
    // Opt-in: the StructuredTaskScope engine, built with JDK 25 preview features
    "hkj-structured-jdk25",
    // Plugin modules (under plugins/ directory)
    "hkj-gradle-plugin",
    "hkj-maven-plugin",
    // Spring Boot integration modules
    "hkj-spring:http",
    "hkj-spring:autoconfigure",
    "hkj-spring:client",
    "hkj-spring:client-processor",
    "hkj-spring:openapi",
    "hkj-spring:thymeleaf",
    "hkj-spring:starter",
    "hkj-spring:example",
    "hkj-spring:client-example",
    "hkj-spring:effect-example",
    "hkj-spring:thymeleaf-example"
)

// Remap plugin modules to plugins/ subdirectory
project(":hkj-gradle-plugin").projectDir = file("plugins/hkj-gradle-plugin")
project(":hkj-maven-plugin").projectDir = file("plugins/hkj-maven-plugin")
