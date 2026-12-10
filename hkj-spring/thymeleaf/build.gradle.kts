plugins {
  `java-library`
  id("com.vanniktech.maven.publish")
}

// A Thymeleaf dialect for the Higher-Kinded-J types a Spring Boot template receives. Thymeleaf is
// compileOnly: an application brings its own through spring-boot-starter-thymeleaf, and the
// auto-configuration stays off without it.
dependencies {
  api(project(":hkj-spring:autoconfigure"))

  compileOnly(platform(libs.spring.boot.bom))
  compileOnly(libs.spring.boot.autoconfigure)
  compileOnly(libs.thymeleaf.spring6)

  annotationProcessor(platform(libs.spring.boot.bom))
  annotationProcessor(libs.spring.boot.autoconfigure.processor)

  testImplementation(platform(libs.spring.boot.bom))
  testImplementation(libs.spring.boot.starter.test)
  testImplementation(libs.spring.boot.thymeleaf)
  testImplementation(libs.thymeleaf.spring6)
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
    artifactId = "hkj-spring-boot-thymeleaf",
    version = project.version.toString()
  )

  pom {
    name.set("Higher-Kinded-J Spring Boot Thymeleaf")
    description.set(
      "A Thymeleaf dialect for Higher-Kinded-J types in Spring Boot templates, starting with " +
        "the #maybe expression object")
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
