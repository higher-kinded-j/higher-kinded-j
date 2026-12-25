// Fixture for hkj-book/src/effect/quickstart.md
//
// The page includes its code from QuickstartBook. One snippet is left for the gate: the checkpoint
// whose answer is a compiler error, which needs the page's repository, its id and its rule in scope.
//
// NOTE: imports in a fixture serve the snippets it is spliced into. Spotless excludes
// src/test/resources/fixtures so an "unused import" cleanup cannot break fixtures
// (see build.gradle.kts).

import java.util.UUID;
import org.higherkindedj.example.book.effect.JpaOrders;
import org.higherkindedj.example.book.foundations.OrderError;
import org.higherkindedj.example.book.optics.cast.Order;
import org.higherkindedj.example.book.optics.cast.OrderStatus;
import org.higherkindedj.hkt.effect.EitherPath;
import org.higherkindedj.hkt.effect.Path;

class Fixture {

  JpaOrders orders;
  UUID id;

  static EitherPath<OrderError, Order> requireNotShipped(Order order) {
    return order.status() == OrderStatus.SHIPPED
        ? Path.left(OrderError.alreadyShipped(order.id()))
        : Path.right(order);
  }
}
