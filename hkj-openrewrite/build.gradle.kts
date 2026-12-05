// Copyright (c) 2025 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.

plugins {
    `java-library`
    id("com.vanniktech.maven.publish")
}

// The published 0.5.0 library. A recipe for an API that 0.6.0 removes runs while a project is
// still on 0.5.x, so its tests read that release. A configuration of its own, since one that also
// held project(":hkj-core") would resolve both to the project, which has the same module name.
val hkj050: Configuration by configurations.creating {
    isCanBeConsumed = false
}

dependencies {
    // OpenRewrite core dependencies
    compileOnly(libs.rewrite.java)
    compileOnly(libs.rewrite.core)

    // Required for recipe testing
    testImplementation(libs.rewrite.java)
    testImplementation(libs.rewrite.test)
    testImplementation(libs.rewrite.java25)
    // To parse a recipe test against the library as it is, for a recipe that runs on 0.6.x
    testRuntimeOnly(project(":hkj-core"))
    hkj050("io.github.higher-kinded-j:hkj-core:0.5.0")

    // Testing dependencies
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platform.launcher)
    testImplementation(libs.assertj.core)
}

tasks.test {
    useJUnitPlatform()
    inputs.files(hkj050).withPropertyName("hkj050").withNormalizer(ClasspathNormalizer::class)
    jvmArgumentProviders.add(CommandLineArgumentProvider { listOf("-Dhkj050.classpath=${hkj050.asPath}") })
}

// The recipes run inside the rewrite plugin's JVM, which may not enable preview features, so the
// shipped classes are compiled without them, as the Maven plugin's are.
tasks.compileJava {
    doFirst {
        options.compilerArgs.removeIf { it == "--enable-preview" }
    }
}

// Central configuration for publishing. OpenRewrite is compileOnly: the rewrite Gradle or Maven
// plugin that runs these recipes supplies it.
mavenPublishing {
    publishToMavenCentral()

    signAllPublications()

    coordinates(
        groupId = project.group.toString(),
        artifactId = "hkj-openrewrite",
        version = project.version.toString()
    )

    pom {
        name.set("Higher-Kinded-J OpenRewrite Recipes")
        description.set("OpenRewrite recipes for migrating between Higher-Kinded-J releases")
        url.set("https://github.com/higher-kinded-j/higher-kinded-j")

        licenses {
            license {
                name.set("The MIT License")
                url.set("https://opensource.org/licenses/MIT")
            }
        }
        developers {
            developer {
                id.set("higher-kinded-j")
                name.set("Magnus Smith")
                email.set("simulation-hkt@gmail.com")
            }
        }
        scm {
            connection.set("scm:git:git://github.com/higher-kinded-j/higher-kinded-j.git")
            developerConnection.set("scm:git:ssh://github.com/higher-kinded-j/higher-kinded-j.git")
            url.set("https://github.com/higher-kinded-j/higher-kinded-j")
        }
        inceptionYear.set("2025")
        organization {
            name.set("The Higher-Kinded-J Team")
            url.set("https://github.com/higher-kinded-j")
        }
        issueManagement {
            system.set("GitHub")
            url.set("https://github.com/higher-kinded-j/higher-kinded-j/issues")
        }
    }
}
