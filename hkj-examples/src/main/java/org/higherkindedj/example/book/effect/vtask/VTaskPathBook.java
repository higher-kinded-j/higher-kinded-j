// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.example.book.effect.vtask;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Currency;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.higherkindedj.example.book.effect.Courier;
import org.higherkindedj.example.book.effect.Rates;
import org.higherkindedj.example.book.optics.cast.Customer;
import org.higherkindedj.example.book.optics.cast.EmailAddress;
import org.higherkindedj.example.book.optics.cast.LineItem;
import org.higherkindedj.example.book.optics.cast.Order;
import org.higherkindedj.example.book.optics.cast.OrderStatus;
import org.higherkindedj.hkt.Unit;
import org.higherkindedj.hkt.effect.IOPath;
import org.higherkindedj.hkt.effect.Path;
import org.higherkindedj.hkt.effect.TryPath;
import org.higherkindedj.hkt.effect.VTaskPath;
import org.higherkindedj.hkt.trymonad.Try;
import org.higherkindedj.hkt.vtask.VTask;

/**
 * The code the VTaskPath page shows: the order service's price step, which asks the rate service
 * and the courier at the same time, and each operation the page lists, run on that step's values.
 * {@code VTaskPathBookTest} holds the claims the page makes, and the book's output gate runs {@link
 * #main} against the comments in the regions.
 */
public final class VTaskPathBook {

  private VTaskPathBook() {}

  static final UUID PLACED = UUID.fromString("00000000-0000-0000-0000-000000000001");

  static final BigDecimal CACHED_RATE = new BigDecimal("1.15");

  // ANCHOR: price_record
  /** What an order costs in euros: its goods, and the courier's charge for delivering them. */
  record Price(BigDecimal goods, BigDecimal delivery) {}

  // ANCHOR_END: price_record

  // ANCHOR: price
  static VTaskPath<Price> price(Rates rates, Courier courier, Order order) {
    VTaskPath<BigDecimal> rate = Path.vtask(rates::toEuros);
    VTaskPath<BigDecimal> quote = Path.vtask(() -> courier.quote(order));

    return rate.parZipWith(quote, (euros, delivery) -> inEuros(order, euros, delivery));
  }

  // ANCHOR_END: price

  // ANCHOR: guarded
  // A stored rate stands in when the rate service fails, and the courier is given a time limit
  static VTaskPath<Price> priceGuarded(Rates rates, Courier courier, Order order, Duration limit) {
    VTaskPath<BigDecimal> rate = Path.vtask(rates::toEuros).handleError(thrown -> CACHED_RATE);
    VTaskPath<BigDecimal> quote = Path.vtask(() -> courier.quote(order)).withTimeout(limit);

    return rate.parZipWith(quote, (euros, delivery) -> inEuros(order, euros, delivery));
  }

  // ANCHOR_END: guarded

  static Price inEuros(Order order, BigDecimal rate, BigDecimal delivery) {
    return new Price(euros(total(order), rate), euros(delivery, rate));
  }

  static BigDecimal euros(BigDecimal pounds, BigDecimal rate) {
    return pounds.multiply(rate).setScale(2, RoundingMode.HALF_UP);
  }

  static BigDecimal total(Order order) {
    return order.lines().stream()
        .map(line -> line.price().multiply(BigDecimal.valueOf(line.quantity())))
        .reduce(BigDecimal.ZERO, BigDecimal::add);
  }

  static Order order() {
    return new Order(
        PLACED,
        new Customer("Ada", new EmailAddress("ada@example.com")),
        List.of(new LineItem("LAMP", 1, new BigDecimal("40.00"))),
        Instant.parse("2026-10-01T09:00:00Z"),
        Currency.getInstance("GBP"),
        OrderStatus.NEW);
  }

  /** A rate service that answers 1.17. */
  static Rates liveRates() {
    return () -> new BigDecimal("1.17");
  }

  /** A rate service that cannot be reached. */
  static Rates ratesDown() {
    return () -> {
      throw new IOException("rates unreachable");
    };
  }

  /** A courier that quotes 3.50 for every order. */
  static Courier courier() {
    return order -> new BigDecimal("3.50");
  }

  public static void main(String[] args) throws Exception {
    Order order = order();
    Rates rates = liveRates();
    Rates down = ratesDown();
    Courier courier = courier();

    // ANCHOR: outcomes
    Try<Price> priced = price(rates, courier, order).runSafe();
    // Success(Price[goods=46.80, delivery=4.10])
    Try<Price> failed = price(down, courier, order).runSafe();
    // Failure(java.io.IOException: rates unreachable)
    Try<Price> guarded = priceGuarded(down, courier, order, Duration.ofSeconds(2)).runSafe();
    // Success(Price[goods=46.00, delivery=4.03])
    // ANCHOR_END: outcomes
    System.out.println(priced);
    System.out.println(failed);
    System.out.println(guarded);

    // ANCHOR: creation
    // From a call that blocks and may throw: the usual way
    VTaskPath<BigDecimal> rate = Path.vtask(rates::toEuros);

    // A value that is already there, and a failure that is
    VTaskPath<BigDecimal> stored = Path.vtaskPure(CACHED_RATE);
    VTaskPath<BigDecimal> unreachable = Path.vtaskFail(new IOException("rates unreachable"));

    // From a Runnable, which has nothing to return: the value is Unit
    List<String> log = new ArrayList<>();
    VTaskPath<Unit> noted = Path.vtaskExec(() -> log.add("pricing " + order.id()));

    // From a VTask that a method already returned
    VTaskPath<BigDecimal> wrapped = Path.vtaskPath(VTask.of(() -> courier.quote(order)));
    // ANCHOR_END: creation

    // ANCHOR: core
    // map changes the value
    Try<BigDecimal> goods = rate.map(euros -> euros(total(order), euros)).runSafe();
    // Success(46.80)

    // via chains a step that needs it: here the rate, to convert the courier's quote as well
    Try<BigDecimal> withDelivery =
        rate.via(euros -> wrapped.map(delivery -> euros(total(order).add(delivery), euros)))
            .runSafe();
    // Success(50.90)

    // then runs the next step once this one has finished, and drops its value
    Try<BigDecimal> afterNote = noted.then(() -> stored).runSafe();
    // Success(1.15)

    // peek looks at the value and hands the path on
    Try<BigDecimal> watched = stored.peek(value -> log.add("rate " + value)).runSafe();
    // Success(1.15)
    // ANCHOR_END: core
    System.out.println(goods);
    System.out.println(withDelivery);
    System.out.println(afterNote);
    System.out.println(watched);

    // ANCHOR: running
    // runSafe() waits for the result and gives it as a Try: prefer it
    Try<BigDecimal> safe = rate.runSafe();
    // Success(1.17)

    // unsafeRun() waits and gives the value, or throws
    BigDecimal value = rate.unsafeRun();
    // 1.17

    // runAsync() starts the task on a virtual thread and gives a CompletableFuture at once
    CompletableFuture<BigDecimal> future = rate.runAsync();
    BigDecimal later = future.get();
    // 1.17
    // ANCHOR_END: running
    System.out.println(safe);
    System.out.println(value);
    System.out.println(later);

    // ANCHOR: errors
    // handleError gives a value in place of a failure
    Try<BigDecimal> withStored = unreachable.handleError(thrown -> CACHED_RATE).runSafe();
    // Success(1.15)

    // handleErrorWith gives another path, which may fail in its turn
    Try<BigDecimal> secondSource = unreachable.handleErrorWith(thrown -> rate).runSafe();
    // Success(1.17)

    // A chain of them tries each source in order, and ends on a value that cannot fail
    Try<BigDecimal> resilient =
        unreachable
            .handleErrorWith(thrown -> Path.vtask(down::toEuros))
            .handleError(thrown -> CACHED_RATE)
            .runSafe();
    // Success(1.15)
    // ANCHOR_END: errors
    System.out.println(withStored);
    System.out.println(secondSource);
    System.out.println(resilient);

    // ANCHOR: converting
    // toTryPath runs the task now, and holds its result
    TryPath<BigDecimal> ran = rate.toTryPath();

    // toIOPath keeps it waiting
    IOPath<BigDecimal> waiting = rate.toIOPath();

    // run() hands back the VTask, without running it
    VTask<BigDecimal> task = rate.run();
    // ANCHOR_END: converting
    System.out.println(ran.run());
    System.out.println(waiting.runSafe());
    System.out.println(task.runSafe());
  }
}
