// Fixture for hkj-book/src/effect/path_try.md
//
// NOTE: imports in a fixture serve the snippets it is spliced into. Spotless excludes
// src/test/resources/fixtures so an "unused import" cleanup cannot break fixtures
// (see build.gradle.kts).

import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import org.higherkindedj.hkt.effect.Path;
import org.higherkindedj.hkt.effect.TryPath;
import org.higherkindedj.hkt.trymonad.Try;

record Config(String name) {}

record Data(String value) {}

class Fixture {

  static final java.nio.file.Path path = java.nio.file.Path.of("data.txt");


  static final String input = "42";

  static final String fallbackInput = "0";

  static final Integer defaultValue = 0;

  static Try<Config> loadConfigTry() {
    return Try.success(new Config("app"));
  }

  static Data parseJson(String content) {
    return new Data(content);
  }

  static String readFile(String name) {
    return "contents of " + name;
  }
}
