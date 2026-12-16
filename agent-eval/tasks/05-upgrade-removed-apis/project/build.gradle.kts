plugins {
  java
  id("io.github.higher-kinded-j.hkj") version "0.4.11"
}

repositories { mavenCentral() }

dependencies {
  testImplementation(platform("org.junit:junit-bom:6.1.3"))
  testImplementation("org.junit.jupiter:junit-jupiter")
  testRuntimeOnly("org.junit.platform:junit-platform-launcher")
  testImplementation("org.assertj:assertj-core:3.27.7")
}

tasks.test { useJUnitPlatform() }
