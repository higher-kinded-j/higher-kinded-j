plugins {
  `java-library`
  id("com.vanniktech.maven.publish")
}

// Teaches springdoc-openapi what the Effect Path return-value handlers write: the unwrapped
// success body, one response per status a Left can be written with, the 422 leg, and the wire
// shapes HkjJacksonModule gives Either, Validated, EitherOrBoth, NonEmptyList and Unit. springdoc
// is compileOnly: the application brings its own, and the auto-configuration stays off without it.
dependencies {
  api(project(":hkj-spring:autoconfigure"))

  compileOnly(platform(libs.spring.boot.bom))
  compileOnly(libs.spring.boot.autoconfigure)
  compileOnly(libs.bundles.spring.web)
  compileOnly(libs.springdoc.openapi.webmvc.api)
  compileOnly("org.slf4j:slf4j-api")

  annotationProcessor(platform(libs.spring.boot.bom))
  annotationProcessor(libs.spring.boot.autoconfigure.processor)

  testImplementation(platform(libs.spring.boot.bom))
  testImplementation(libs.spring.boot.starter.test)
  testImplementation(libs.spring.boot.starter.webmvc)
  testImplementation(libs.spring.boot.webmvc.test)
  testImplementation(libs.springdoc.openapi.webmvc.api)
  // Bean Validation, for the @Valid endpoints the starter's bridge answers
  testImplementation(libs.spring.boot.starter.validation)
  testImplementation(libs.archunit.junit5)
  testImplementation(platform(libs.junit.bom))
  testImplementation(libs.junit.jupiter)
  testRuntimeOnly(libs.junit.platform.launcher)
}

tasks.test {
  useJUnitPlatform()
}

mavenPublishing {
  publishToMavenCentral()
  signAllPublications()

  coordinates(
    groupId = project.group.toString(),
    artifactId = "hkj-spring-boot-openapi",
    version = project.version.toString()
  )

  pom {
    name.set("Higher-Kinded-J Spring Boot OpenAPI")
    description.set(
      "Teaches springdoc-openapi the responses the Higher-Kinded-J Spring Boot return-value " +
        "handlers write: the unwrapped success body and one response per error status")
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
    inceptionYear.set("2026")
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
