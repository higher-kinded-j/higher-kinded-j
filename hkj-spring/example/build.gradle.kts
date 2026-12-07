plugins {
  `java-library`
  alias(libs.plugins.spring.boot)
  alias(libs.plugins.spring.dependency.management)
}

dependencies {
  // Higher-Kinded-J Spring Boot Starter
  implementation(project(":hkj-spring:starter"))

  // Annotation processing for optics generation
  annotationProcessor(project(":hkj-processor"))
  annotationProcessor(project(":hkj-processor-plugins"))

  // Spring Boot Web MVC (already included via starter, but explicit for clarity)
  implementation(libs.spring.boot.starter.webmvc)

  // Spring Boot Actuator for metrics and health endpoints
  implementation(libs.spring.boot.starter.actuator)

  // Bean Validation, for the @Valid endpoints the starter's bridge answers
  implementation(libs.spring.boot.starter.validation)

  // OpenAPI: springdoc builds the document, hkj-spring-boot-openapi describes the HKJ responses
  implementation(project(":hkj-spring:openapi"))
  implementation(libs.springdoc.openapi.webmvc.api)

  // Testing
  testImplementation(libs.spring.boot.starter.test)
  testImplementation(libs.spring.boot.webmvc.test)
  testImplementation(project(":hkj-test"))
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
