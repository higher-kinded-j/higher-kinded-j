// Fixture for hkj-book/src/effect/path_types.md
//
// The page's sampler of factory methods names a repository, an id and a configuration loader, which
// live here.
//
// NOTE: imports in a fixture serve the snippets it is spliced into. Spotless excludes
// src/test/resources/fixtures so an "unused import" cleanup cannot break fixtures
// (see build.gradle.kts).

import java.time.Instant;
import org.higherkindedj.hkt.effect.EitherPath;
import org.higherkindedj.hkt.effect.IOPath;
import org.higherkindedj.hkt.effect.MaybePath;
import org.higherkindedj.hkt.effect.Path;
import org.higherkindedj.hkt.effect.TryPath;
import org.higherkindedj.hkt.maybe.Maybe;

record User(String name) {}

record Config(String name) {}

class Fixture {

  static final String id = "u-1";

  static final Repository repository = new Repository();

  static Config loadConfig() {
    return new Config("app");
  }

  static final class Repository {

    Maybe<User> findById(String id) {
      return Maybe.just(new User(id));
    }
  }
}
