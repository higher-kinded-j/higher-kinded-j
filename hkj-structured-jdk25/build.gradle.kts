import com.vanniktech.maven.publish.JavaLibrary
import com.vanniktech.maven.publish.JavadocJar
import com.vanniktech.maven.publish.SourcesJar

plugins {
  `java-library`
  id("com.vanniktech.maven.publish")
}

dependencies {
  api(project(":hkj-core"))

  testImplementation(platform(libs.junit.bom))
  testImplementation(libs.junit.jupiter)
  testRuntimeOnly(libs.junit.platform.launcher)
  testImplementation(libs.assertj.core)
}

// The one module built with preview features: StructuredTaskScope is a preview API in JDK 25, so
// these class files load on JDK 25 alone, and only with --enable-preview.
tasks.withType<JavaCompile>().configureEach {
  options.compilerArgs.add("--enable-preview")
}

tasks.test {
  useJUnitPlatform()
  jvmArgs("--enable-preview")
}

tasks.javadoc {
  (options as StandardJavadocDocletOptions).addBooleanOption("-enable-preview", true)
  (options as? CoreJavadocOptions)?.addStringOption("Xdoclint:none", "-quiet")
}

mavenPublishing {
  publishToMavenCentral()
  signAllPublications()
  configure(JavaLibrary(
    javadocJar = JavadocJar.Javadoc(),
    sourcesJar = SourcesJar.Sources(),
  ))

  coordinates(
    groupId = project.group.toString(),
    artifactId = "hkj-structured-jdk25",
    version = project.version.toString()
  )

  pom {
    name.set("Higher-Kinded-J Structured Concurrency for JDK 25")
    description.set("Runs Higher-Kinded-J's Par, Scope and parallel stream operations on JDK 25's preview StructuredTaskScope. Opt-in: needs JDK 25 and --enable-preview.")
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
