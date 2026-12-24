// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.example.book.effect.vstream;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Currency;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.higherkindedj.example.book.optics.cast.Customer;
import org.higherkindedj.example.book.optics.cast.EmailAddress;
import org.higherkindedj.example.book.optics.cast.LineItem;
import org.higherkindedj.example.book.optics.cast.Order;
import org.higherkindedj.example.book.optics.cast.OrderStatus;
import org.higherkindedj.hkt.effect.Path;
import org.higherkindedj.hkt.effect.VStreamPath;
import org.higherkindedj.hkt.effect.VTaskPath;
import org.higherkindedj.hkt.vstream.VStream;
import org.higherkindedj.hkt.vtask.VTask;

/**
 * The code the VStreamPath page shows: the order service's nightly walk through every stored order,
 * a page at a time, and each operation the page lists. {@code VStreamPathBookTest} holds the claims
 * the page makes, and the book's output gate runs {@link #main} against the comments in the
 * regions.
 */
public final class VStreamPathBook {

  private VStreamPathBook() {}

  /** The order store, read a page at a time. It counts the pages it has been asked for. */
  static final class OrderPages {
    private final List<List<Order>> pages;
    private final AtomicInteger fetched = new AtomicInteger();

    OrderPages(List<List<Order>> pages) {
      this.pages = pages;
    }

    /** The orders on that page, or none once the pages have run out. The call blocks. */
    List<Order> page(int number) {
      fetched.incrementAndGet();
      return number < pages.size() ? pages.get(number) : List.of();
    }

    int fetched() {
      return fetched.get();
    }
  }

  // ANCHOR: all_orders
  // Every stored order, a page at a time. No page is fetched until something asks for an order
  static VStreamPath<Order> allOrders(OrderPages store) {
    return Path.vstreamUnfold(
            0,
            (Integer number) ->
                VTask.of(
                    () -> {
                      List<Order> page = store.page(number);
                      return page.isEmpty()
                          ? Optional.<VStream.Seed<List<Order>, Integer>>empty()
                          : Optional.of(new VStream.Seed<>(page, number + 1));
                    }))
        .via(Path::vstreamFromList);
  }

  // The first few orders still waiting to be shipped
  static VTaskPath<List<UUID>> nextToShip(OrderPages store, int howMany) {
    return allOrders(store)
        .filter(order -> order.status() == OrderStatus.NEW)
        .map(Order::id)
        .take(howMany)
        .toList();
  }

  // ANCHOR_END: all_orders

  static UUID id(int n) {
    return UUID.fromString("00000000-0000-0000-0000-00000000000" + n);
  }

  static Order order(int n, OrderStatus status) {
    return new Order(
        id(n),
        new Customer("Ada", new EmailAddress("ada@example.com")),
        List.of(new LineItem("LAMP", n, new BigDecimal("40.00"))),
        Instant.parse("2026-10-01T09:00:00Z"),
        Currency.getInstance("GBP"),
        status);
  }

  /** Three pages of two orders: orders 1, 2 and 5 are new, and the rest have shipped. */
  static OrderPages store() {
    return new OrderPages(
        List.of(
            List.of(order(1, OrderStatus.NEW), order(2, OrderStatus.NEW)),
            List.of(order(3, OrderStatus.SHIPPED), order(4, OrderStatus.SHIPPED)),
            List.of(order(5, OrderStatus.NEW), order(6, OrderStatus.SHIPPED))));
  }

  public static void main(String[] args) {
    OrderPages store = store();

    // ANCHOR: outcomes
    VTaskPath<List<UUID>> next = nextToShip(store, 2);
    int fetchedBeforeRunning = store.fetched();
    // 0
    List<UUID> ids = next.unsafeRun();
    // [00000000-0000-0000-0000-000000000001, 00000000-0000-0000-0000-000000000002]
    int fetchedForTwoOrders = store.fetched(); // the first page held both
    // 1
    // ANCHOR_END: outcomes
    System.out.println(fetchedBeforeRunning);
    System.out.println(ids);
    System.out.println(fetchedForTwoOrders);

    // ANCHOR: creation
    // From values, from a list, and from one value
    VStreamPath<Integer> numbers = Path.vstreamOf(1, 2, 3, 4, 5);
    VStreamPath<String> skus = Path.vstreamFromList(List.of("LAMP", "DESK", "RUG"));
    VStreamPath<String> single = Path.vstreamPure("LAMP");
    VStreamPath<Integer> empty = Path.vstreamEmpty();

    // A range of integers, from the first up to but not including the second
    VStreamPath<Integer> range = Path.vstreamRange(1, 100);

    // Streams with no end: bound them with take or takeWhile before collecting
    VStreamPath<Integer> powers = Path.vstreamIterate(1, n -> n * 2);
    VStreamPath<Double> randoms = Path.vstreamGenerate(Math::random);

    // From a VStream that a method already returned
    VStreamPath<String> wrapped = Path.vstream(VStream.of("a", "b", "c"));
    // ANCHOR_END: creation

    // ANCHOR: core
    // map changes each element
    List<String> tags = numbers.map(n -> "#" + n).toList().unsafeRun();
    // [#1, #2, #3, #4, #5]

    // via replaces each element with a stream, and joins the streams end to end
    List<Integer> expanded =
        Path.vstreamOf(1, 2, 3).via(n -> Path.vstreamOf(n, n * 10)).toList().unsafeRun();
    // [1, 10, 2, 20, 3, 30]

    // then runs the next stream once for each element, and takes nothing from the element
    List<String> afterEach =
        Path.vstreamOf(1, 2).then(() -> Path.vstreamOf("a", "b")).toList().unsafeRun();
    // [a, b, a, b]

    // peek watches each element go by
    List<Integer> seen = new ArrayList<>();
    List<Integer> watched = Path.vstreamOf(1, 2, 3).peek(seen::add).toList().unsafeRun();
    // [1, 2, 3]

    // zipWith pairs elements by position, and stops at the shorter stream
    List<String> zipped = skus.zipWith(numbers, (sku, n) -> sku + " x" + n).toList().unsafeRun();
    // [LAMP x1, DESK x2, RUG x3]
    // ANCHOR_END: core
    System.out.println(tags);
    System.out.println(expanded);
    System.out.println(afterEach);
    System.out.println(watched);
    System.out.println(zipped);

    // ANCHOR: stream_ops
    List<Integer> firstEvens =
        range
            .filter(n -> n % 2 == 0) // keep the even numbers
            .take(5) // the first five of them
            .map(n -> n * 3)
            .toList()
            .unsafeRun();
    // [6, 12, 18, 24, 30]

    List<Integer> underFifty = powers.takeWhile(n -> n < 50).toList().unsafeRun();
    // [1, 2, 4, 8, 16, 32]
    // ANCHOR_END: stream_ops
    System.out.println(firstEvens);
    System.out.println(underFifty);

    // ANCHOR: terminal
    // Each of these gives a VTaskPath, and nothing is pulled until that path is run
    VTaskPath<List<Integer>> all = numbers.toList();
    VTaskPath<Integer> sum = numbers.fold(0, Integer::sum);
    VTaskPath<Optional<Integer>> head = numbers.headOption();
    VTaskPath<Boolean> hasEven = numbers.exists(n -> n % 2 == 0);

    Integer total = sum.unsafeRun();
    // 15
    Optional<Integer> first = head.unsafeRun();
    // Optional[1]
    Boolean anyEven = hasEven.unsafeRun();
    // true
    // ANCHOR_END: terminal
    System.out.println(total);
    System.out.println(first);
    System.out.println(anyEven);

    // ANCHOR: chaining
    // The VTaskPath a terminal operation gives takes further steps of its own
    String summary =
        Path.vstreamRange(1, 1001)
            .filter(n -> n % 7 == 0)
            .take(10)
            .toList()
            .map(list -> "Found " + list.size() + " multiples of 7")
            .unsafeRun();
    // Found 10 multiples of 7
    // ANCHOR_END: chaining
    System.out.println(summary);

    List<Object> rest = new ArrayList<>();
    rest.add(all.unsafeRun().size());
    rest.add(single.toList().unsafeRun());
    rest.add(empty.toList().unsafeRun());
    rest.add(randoms.take(1).toList().unsafeRun().size());
    rest.add(wrapped.toList().unsafeRun());
    rest.add(seen);
    System.out.println(rest);
  }
}
