// Fixture for hkj-book/src/effect/effect_path_overview.md
//
// The page includes its code from RailwayBook. One snippet is left for the gate: the checkpoint
// whose answer is a compiler error, which needs the page's courier, its order and its quote step in
// scope.
//
// NOTE: imports in a fixture serve the snippets it is spliced into. Spotless excludes
// src/test/resources/fixtures so an "unused import" cleanup cannot break fixtures
// (see build.gradle.kts).

import java.math.BigDecimal;
import org.higherkindedj.example.book.effect.Courier;
import org.higherkindedj.example.book.optics.cast.Order;
import org.higherkindedj.hkt.effect.Path;
import org.higherkindedj.hkt.effect.TryPath;
import org.higherkindedj.hkt.trymonad.Try;

class Fixture {

  static final BigDecimal STANDARD_DELIVERY = new BigDecimal("4.99");

  Courier courier;
  Order order;

  static TryPath<BigDecimal> quote(Courier courier, Order order) {
    return Path.tryPath(Try.attempt(() -> courier.quote(order)));
  }
}
