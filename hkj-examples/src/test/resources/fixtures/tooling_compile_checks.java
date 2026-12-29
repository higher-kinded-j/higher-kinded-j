// Fixture for hkj-book/src/tooling/compile_checks.md
//
// The page shows what the HKJ checker refuses and what it merely nudges about, so its snippets are
// held to the checker's own diagnostics. Only the order the first discarded-effect example saves,
// and the consumer the second peeks with, are elided.
//
// NOTE: imports in a fixture serve the snippets it is spliced into. Spotless excludes
// src/test/resources/fixtures so an "unused import" cleanup cannot break fixtures
// (see build.gradle.kts).

import java.util.function.Consumer;
import org.higherkindedj.hkt.effect.IOPath;
import org.higherkindedj.hkt.effect.MaybePath;
import org.higherkindedj.hkt.effect.Path;

record Order(String id) {}

class Fixture {

  static final Order order = new Order("o-1");

  static final Consumer<Integer> log = value -> {};

  static Order save(Order order) {
    return order;
  }
}
