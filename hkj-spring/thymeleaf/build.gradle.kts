plugins {
  `java-library`
  id("com.vanniktech.maven.publish")
}

// A Thymeleaf dialect for the Higher-Kinded-J types a Spring Boot template receives. Thymeleaf is
// compileOnly: an application brings its own through spring-boot-starter-thymeleaf, and the
// auto-configuration stays off without it.
dependencies {
  // Built on the starter's auto-configuration, as hkj-spring-boot-openapi is, so the dialect works
  // beside the starter's view handling and adding the module never changes which of the
  // starter's auto-configurations run.
  api(project(":hkj-spring:autoconfigure"))

  compileOnly(platform(libs.spring.boot.bom))
  compileOnly(libs.spring.boot.autoconfigure)
  compileOnly(libs.thymeleaf.spring6)
  // PageOrFragment's resolver is for Spring MVC alone, and registers only in a servlet application
  // that has it, so a WebFlux application with the module still starts.
  compileOnly(libs.bundles.spring.web)

  annotationProcessor(platform(libs.spring.boot.bom))
  annotationProcessor(libs.spring.boot.autoconfigure.processor)

  testImplementation(platform(libs.spring.boot.bom))
  testImplementation(libs.spring.boot.starter.test)
  testImplementation(libs.spring.boot.thymeleaf)
  testImplementation(libs.thymeleaf.spring6)
  testImplementation(libs.bundles.spring.web)
  // For the request Spring Security saves at a login, whose headers PageOrFragment must not read
  testImplementation(libs.spring.security.web)
  testImplementation(libs.archunit)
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
    artifactId = "hkj-spring-boot-thymeleaf",
    version = project.version.toString()
  )

  pom {
    name.set("Higher-Kinded-J Spring Boot Thymeleaf")
    description.set(
      "Lets Spring Boot's Thymeleaf templates read Higher-Kinded-J types, such as a Maybe " +
        "through hkj:just and #maybe, and one handler serve a page and its htmx fragment")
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
