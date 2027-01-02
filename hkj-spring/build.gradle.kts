plugins { java }

// Compile only the checker here. The libraries keep their normal compile classpath.
val linkage = sourceSets.create("linkage")
val bootFloor = configurations.create("bootFloor") {
  isCanBeConsumed = false
  attributes { attribute(Usage.USAGE_ATTRIBUTE, objects.named(Usage.JAVA_RUNTIME)) }
}
val floorVersion = providers.gradleProperty("bootFloor").orElse(libs.versions.boot.floor)

dependencies {
  add(linkage.annotationProcessorConfigurationName, project(":hkj-checker"))
  bootFloor(enforcedPlatform("org.springframework.boot:spring-boot-dependencies:${floorVersion.get()}"))
  bootFloor(libs.spring.boot.autoconfigure)
  bootFloor(libs.bundles.spring.web)
  bootFloor(libs.bundles.spring.actuator)
  bootFloor(libs.bundles.spring.security)
  bootFloor(libs.spring.boot.jackson)
  bootFloor(libs.spring.boot.restclient)
  bootFloor(libs.jackson.databind)
  bootFloor(libs.jakarta.validation.api)
}

// The starter has no classes. The processor runs in javac, and examples are not published.
val runtimeClasses = listOf("autoconfigure", "client", "http", "openapi", "thymeleaf").map {
  project(":hkj-spring:$it").extensions.getByType<SourceSetContainer>()
      .getByName("main").output.classesDirs
}

tasks.register<JavaExec>("checkBootFloorLinkage") {
  group = "verification"
  description = "Check compiled Spring references against the minimum supported Boot runtime."
  classpath(linkage.output, bootFloor)
  mainClass.set("LinkCheck")
  inputs.files(runtimeClasses)
  args(runtimeClasses.map { it.singleFile.absolutePath })
  val versionToCheck = floorVersion.get()
  doFirst { logger.lifecycle("Checking Spring Boot $versionToCheck") }
}
