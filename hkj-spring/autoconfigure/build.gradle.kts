plugins {
  `java-library`
  id("com.vanniktech.maven.publish")
}

dependencies {
  // Higher-Kinded-J core dependencies
  api(project(":hkj-core"))
  api(project(":hkj-api"))
  // @ErrorStatus, HttpStatusCarrier and HttpHeaderCarrier, which error types implement
  api(project(":hkj-spring:http"))

  // Spring Boot auto-configuration
  implementation(platform(libs.spring.boot.bom))
  implementation(libs.spring.boot.autoconfigure)
  annotationProcessor(platform(libs.spring.boot.bom))
  annotationProcessor(libs.spring.boot.autoconfigure.processor)
  annotationProcessor(libs.spring.boot.configuration.processor)

  // Apply BOM to compileOnly configuration for version management
  compileOnly(platform(libs.spring.boot.bom))

  // Spring Web MVC (optional - for web integration)
  compileOnly(libs.bundles.spring.web)

  // Jackson (optional - for JSON serialisation)
  compileOnly(libs.jackson.databind)
  compileOnly(libs.spring.boot.jackson)

  // Spring Boot Actuator (optional - for metrics and health indicators)
  compileOnly(libs.bundles.spring.actuator)

  // Spring Security (optional - for security integration)
  compileOnly(libs.bundles.spring.security)

  // Jakarta Bean Validation (optional - for the bean validation bridge)
  compileOnly(libs.jakarta.validation.api)

  // SLF4J for logging (optional - used by return value handlers)
  compileOnly("org.slf4j:slf4j-api")

  // Testing
  testImplementation(platform(libs.spring.boot.bom))
  testImplementation(libs.spring.boot.starter.test)
  // @WebMvcTest, for the slice tests that prove the starter's slice imports files
  testImplementation(libs.spring.boot.webmvc.test)
  // A server, for the test that a path from a plain @Controller ends its response whole
  testRuntimeOnly(libs.spring.boot.starter.tomcat)
  testImplementation(platform(libs.junit.bom))
  testImplementation(libs.junit.jupiter)
  testRuntimeOnly(libs.junit.platform.launcher)

  // Test dependencies for optional features
  testImplementation(libs.bundles.spring.web)
  testImplementation(libs.jackson.databind)
  testImplementation(libs.spring.boot.jackson)
  testImplementation(libs.bundles.spring.actuator)
  testImplementation(libs.spring.boot.micrometer.metrics)
  testImplementation(libs.bundles.spring.security)
  testImplementation(libs.spring.boot.starter.validation)
  testImplementation(libs.archunit)
  testImplementation(libs.awaitility)
}

tasks.test {
  useJUnitPlatform()
}

mavenPublishing {
  publishToMavenCentral()
  signAllPublications()

  coordinates(
    groupId = project.group.toString(),
    artifactId = "hkj-spring-boot-autoconfigure",
    version = project.version.toString()
  )

  pom {
    name.set("Higher-Kinded-J Spring Boot Auto-Configuration")
    description.set("Spring Boot auto-configuration for Higher-Kinded-J - Automatic setup for functional programming patterns")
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
