// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.example.book.foundations.vstream;

import static org.higherkindedj.example.book.foundations.vstream.VStreamBook.FLAT_RATE;
import static org.higherkindedj.example.book.foundations.vstream.VStreamBook.ORDERS;
import static org.higherkindedj.example.book.foundations.vstream.VStreamBook.PATCHY_COURIER;
import static org.higherkindedj.example.book.foundations.vstream.VStreamBook.customer;
import static org.higherkindedj.example.book.foundations.vstream.VStreamBook.orders;

import java.io.IOException;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.higherkindedj.example.book.foundations.vstream.VStreamBook.Courier;
import org.higherkindedj.example.book.foundations.vstream.VStreamBook.PagedFeed;
import org.higherkindedj.example.book.optics.cast.Order;
import org.higherkindedj.example.book.optics.cast.OrderLenses;
import org.higherkindedj.hkt.effect.Path;
import org.higherkindedj.hkt.trymonad.Try;
import org.higherkindedj.hkt.vstream.VStream;
import org.higherkindedj.hkt.vstream.VStreamPar;
import org.higherkindedj.hkt.vstream.Watermark;
import org.higherkindedj.hkt.vstream.Windowed;
import org.higherkindedj.hkt.vtask.VTask;

/**
 * The code shown on the book's <a
 * href="https://higher-kinded-j.github.io/latest/monads/vstream_parallel.html">VStream Parallel
 * Operations</a> page: a courier's quote for each paid order, asked for several orders at once, in
 * order and as each quote arrives; orders batched for a warehouse that packs several at a time; the
 * orders placed in each minute, though some arrive out of order; two feeds merged; and a failed
 * quote, recovered after the stream and inside the task. The page {@code {{#include}}}s the
 * anchored regions, {@code VStreamParBookTest} holds the claims the page makes, and the book's
 * output gate runs {@link #main} against the comments in the regions.
 */
public final class VStreamParBook {

  // ANCHOR: zoned
  // A courier whose quote depends on where the customer lives
  static final Map<String, BigDecimal> RATES =
      Map.of(
          "Ada", new BigDecimal("4.99"),
          "Alan", new BigDecimal("6.49"),
          "Edsger", new BigDecimal("3.99"),
          "Ken", new BigDecimal("5.49"));

  static final Courier ZONED_COURIER = order -> RATES.get(customer(order));

  // ANCHOR_END: zoned

  // ANCHOR: warehouse
  // A warehouse packs several orders in one call, which blocks until it answers
  interface Warehouse {
    List<String> pack(List<Order> orders) throws IOException;
  }

  // ANCHOR_END: warehouse

  /** Packs each order in a box labelled with its customer. */
  static final Warehouse WAREHOUSE =
      batch -> batch.stream().map(order -> "box for " + customer(order)).toList();

  /** Every order in the order it reaches the feed, with when it was placed: Ken's comes last. */
  static final List<Order> AS_THEY_ARRIVE =
      List.of(
          placed(0, "2026-11-03T09:00:05Z"),
          placed(1, "2026-11-03T09:00:40Z"),
          placed(2, "2026-11-03T09:01:04Z"),
          placed(3, "2026-11-03T09:00:58Z"),
          placed(4, "2026-11-03T09:01:30Z"),
          placed(5, "2026-11-03T09:00:20Z"));

  private VStreamParBook() {}

  private static Order placed(int order, String at) {
    return OrderLenses.placedAt().set(Instant.parse(at), ORDERS.get(order));
  }

  // ANCHOR: paid
  static VStream<Order> paidOrders() {
    return orders(new PagedFeed(ORDERS)).filter(VStreamBook::paid);
  }

  // ANCHOR_END: paid

  // ANCHOR: by_minute
  // The orders placed in each minute. One may arrive after an order placed up to
  // ten seconds later, and still be in its minute
  static VStream<Windowed<Order>> byMinute(VStream<Order> orders) {
    Watermark watermark = Watermark.boundedLateness(Duration.ofSeconds(10));
    return orders.windowByTime(Duration.ofMinutes(1), Order::placedAt, watermark);
  }

  // ANCHOR_END: by_minute

  // ANCHOR: window_or_late
  // A minute's customers, or the one whose order came too late for its minute
  static String customers(Windowed<Order> windowed) {
    return switch (windowed) {
      case Windowed.Window<Order> window ->
          window.elements().map(VStreamBook::customer).toJavaList().toString();
      case Windowed.Late<Order> late -> "late: " + customer(late.element());
    };
  }

  // ANCHOR_END: window_or_late

  // ANCHOR: per_minute
  // How many orders each minute had, leaving out any too late to be counted
  static VStream<Integer> ordersPerMinute(VStream<Order> orders) {
    return byMinute(orders)
        .flatMap(
            windowed ->
                switch (windowed) {
                  case Windowed.Window<Order> window -> VStream.of(window.elements().size());
                  case Windowed.Late<Order> _ -> VStream.empty();
                });
  }

  // ANCHOR_END: per_minute

  // ANCHOR: corrected
  // How many orders each minute had, with a late one added to the minute it missed
  static Map<Instant, Integer> correctedCounts(VStream<Order> orders) {
    Map<Instant, Integer> counts = new TreeMap<>();
    byMinute(orders)
        .forEach(windowed -> counts.merge(windowed.start(), added(windowed), Integer::sum))
        .run();
    return counts;
  }

  static int added(Windowed<Order> windowed) {
    return switch (windowed) {
      case Windowed.Window<Order> window -> window.elements().size();
      case Windowed.Late<Order> _ -> 1;
    };
  }

  // ANCHOR_END: corrected

  public static void main(String[] args) {
    // ANCHOR: in_order
    // At most four quotes asked for at once, and given in the orders' order
    VStream<BigDecimal> quotes =
        VStreamPar.parEvalMap(paidOrders(), 4, order -> VTask.of(() -> ZONED_COURIER.quote(order)));

    List<BigDecimal> inOrder = quotes.toList().run();
    // [4.99, 6.49, 3.99, 5.49]
    // ANCHOR_END: in_order
    System.out.println(inOrder);

    // ANCHOR: as_they_arrive
    // Each quote given as soon as the courier answers it
    VStream<String> arriving =
        VStreamPar.parEvalMapUnordered(
            paidOrders(),
            4,
            order -> VTask.of(() -> customer(order) + " " + ZONED_COURIER.quote(order)));

    List<String> asTheyArrived = arriving.toList().run();
    List<String> sorted = asTheyArrived.stream().sorted().toList();
    // [Ada 4.99, Alan 6.49, Edsger 3.99, Ken 5.49]
    // ANCHOR_END: as_they_arrive
    System.out.println(sorted);

    // ANCHOR: chunks
    List<List<String>> pairs =
        paidOrders()
            .chunk(2)
            .map(batch -> batch.map(VStreamBook::customer).toJavaList())
            .toList()
            .run();
    // [[Ada, Alan], [Edsger, Ken]]
    List<List<String>> byStatus =
        orders(new PagedFeed(ORDERS))
            .chunkWhile((earlier, later) -> earlier.status() == later.status())
            .map(batch -> batch.map(VStreamBook::customer).toJavaList())
            .toList()
            .run();
    // [[Ada], [Grace], [Alan, Edsger], [Barbara], [Ken]]
    // ANCHOR_END: chunks
    System.out.println(pairs);
    System.out.println(byStatus);

    // ANCHOR: packed
    // Two orders to a call, and two calls at once
    VStream<List<String>> boxes =
        VStreamPar.parEvalMap(
            paidOrders().chunk(2), 2, batch -> VTask.of(() -> WAREHOUSE.pack(batch.toJavaList())));

    List<List<String>> packed = boxes.toList().run();
    // [[box for Ada, box for Alan], [box for Edsger, box for Ken]]
    List<String> labels =
        paidOrders()
            .mapChunked(2, batch -> batch.map(order -> "label for " + customer(order)).toJavaList())
            .toList()
            .run();
    // [label for Ada, label for Alan, label for Edsger, label for Ken]
    // ANCHOR_END: packed
    System.out.println(packed);
    System.out.println(labels);

    // ANCHOR: windows
    VStream<Order> outOfOrder = orders(new PagedFeed(AS_THEY_ARRIVE));
    VStream<String> described = byMinute(outOfOrder).map(VStreamParBook::customers);

    List<String> minutes = described.toList().run();
    // [[Ada, Grace, Edsger], late: Ken, [Alan, Barbara]]
    List<Integer> counts = ordersPerMinute(outOfOrder).toList().run();
    // [3, 2]
    Map<Instant, Integer> corrected = correctedCounts(outOfOrder);
    // {2026-11-03T09:00:00Z=4, 2026-11-03T09:01:00Z=2}
    // ANCHOR_END: windows
    System.out.println(minutes);
    System.out.println(counts);
    System.out.println(corrected);

    // ANCHOR: merged
    VStream<String> london = orders(new PagedFeed(ORDERS.subList(0, 3))).map(VStreamBook::customer);
    VStream<String> edinburgh =
        orders(new PagedFeed(ORDERS.subList(3, 6))).map(VStreamBook::customer);

    List<String> everyCustomer = VStreamPar.merge(List.of(london, edinburgh), 16).toList().run();
    List<String> alphabetical = everyCustomer.stream().sorted().toList();
    // [Ada, Alan, Barbara, Edsger, Grace, Ken]
    // ANCHOR_END: merged
    System.out.println(alphabetical);

    // ANCHOR: failures
    VStream<BigDecimal> patchy =
        VStreamPar.parEvalMap(
            paidOrders(), 4, order -> VTask.of(() -> PATCHY_COURIER.quote(order)));

    Try<List<BigDecimal>> held = patchy.toList().runSafe();
    // Failure(java.io.IOException: no courier serves Edsger's address)
    List<BigDecimal> recovered = patchy.recover(error -> FLAT_RATE).toList().run();
    // [4.99, 4.99, 9.99, 4.99]
    // ANCHOR_END: failures
    System.out.println(held);
    System.out.println(recovered);

    // ANCHOR: path
    List<BigDecimal> viaPath =
        Path.vstream(paidOrders())
            .parEvalMap(4, order -> VTask.of(() -> ZONED_COURIER.quote(order)))
            .toList()
            .unsafeRun();
    // [4.99, 6.49, 3.99, 5.49]
    // ANCHOR_END: path
    System.out.println(viaPath);
  }
}
