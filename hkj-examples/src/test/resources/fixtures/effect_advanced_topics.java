// Fixture for hkj-book/src/effect/advanced_topics.md
//
// The page is a tour: each section includes a tested example from its topic's home page. One
// snippet is compiled here, the retry that falls back from a primary source to a backup.
//
// NOTE: imports in a fixture serve the snippets it is spliced into. Spotless excludes
// src/test/resources/fixtures so an "unused import" cleanup cannot break fixtures
// (see build.gradle.kts).
import java.time.Duration;
import org.higherkindedj.hkt.effect.IOPath;
import org.higherkindedj.hkt.effect.Path;
import org.higherkindedj.hkt.resilience.RetryPolicy;

record Data(String value) {
  static Data empty() {
    return new Data("");
  }
}

final class Logger {
  void warn(String format, Object... arguments) {}

  void error(String format, Object... arguments) {}
}

final class Source {
  Data fetch() {
    return new Data("source");
  }
}

class Fixture {
  static final Logger log = new Logger();
  static final Source primarySource = new Source();
  static final Source backupSource = new Source();
}
