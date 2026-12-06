plugins {
  `java-library`
  id("com.vanniktech.maven.publish")
}

// The vocabulary an error type uses to declare its HTTP status, headers and view: @ErrorStatus,
// HttpStatusCarrier, HttpHeaderCarrier and ViewCarrier. It depends on nothing from Spring, so a
// shared API module that holds a service's error types can use it without the server's
// auto-configuration.
dependencies {
  api(libs.jspecify)
}

mavenPublishing {
  publishToMavenCentral()
  signAllPublications()

  coordinates(
    groupId = project.group.toString(),
    artifactId = "hkj-spring-boot-http",
    version = project.version.toString()
  )

  pom {
    name.set("Higher-Kinded-J Spring Boot HTTP")
    description.set(
      "The annotations and interfaces an error type uses to declare the HTTP status, headers and view " +
        "the Higher-Kinded-J Spring Boot integration writes for it. No Spring dependency, so a " +
        "shared API module can use them")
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
