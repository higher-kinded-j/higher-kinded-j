plugins {
  `java-library`
  alias(libs.plugins.spring.boot)
  alias(libs.plugins.spring.dependency.management)
}

dependencies {
  // Higher-Kinded-J Spring Boot Starter, and the Thymeleaf dialect beside it
  implementation(project(":hkj-spring:starter"))
  implementation(project(":hkj-spring:thymeleaf"))

  // Spring Boot Web MVC and Thymeleaf
  implementation(libs.spring.boot.starter.webmvc)
  implementation(libs.spring.boot.starter.thymeleaf)

  // htmx, served from its webjar at /webjars/htmx.org/dist/htmx.min.js without its version
  runtimeOnly(libs.webjars.htmx)
  runtimeOnly(libs.webjars.locator.lite)

  // Testing
  testImplementation(libs.spring.boot.starter.test)
  testImplementation(libs.spring.boot.webmvc.test)
  testImplementation(platform(libs.junit.bom))
  testImplementation(libs.junit.jupiter)
}

tasks.test {
  useJUnitPlatform()
}

// An example, never published: its API documentation is not generated, as in hkj-examples.
tasks.named("javadoc") {
    enabled = false
}
