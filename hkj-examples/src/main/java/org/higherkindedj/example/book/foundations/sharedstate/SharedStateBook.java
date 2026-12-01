// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.example.book.foundations.sharedstate;

import java.io.IOException;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Collections;
import java.util.Currency;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.higherkindedj.example.book.optics.cast.Customer;
import org.higherkindedj.example.book.optics.cast.EmailAddress;
import org.higherkindedj.example.book.optics.cast.LineItem;
import org.higherkindedj.example.book.optics.cast.Order;
import org.higherkindedj.example.book.optics.cast.OrderStatus;
import org.higherkindedj.hkt.Pair;
import org.higherkindedj.hkt.Unit;
import org.higherkindedj.hkt.effect.Path;
import org.higherkindedj.hkt.effect.VTaskPath;
import org.higherkindedj.hkt.maybe.Maybe;
import org.higherkindedj.hkt.trymonad.Try;
import org.higherkindedj.hkt.vtask.Par;
import org.higherkindedj.hkt.vtask.Promise;
import org.higherkindedj.hkt.vtask.Ref;
import org.higherkindedj.hkt.vtask.VTask;

/**
 * The code shown on the book's <a
 * href="https://higher-kinded-j.github.io/latest/monads/vtask_shared_state.html">Shared State</a>
 * page: a count kept by tasks packing an order at the same time, tracking numbers handed out with
 * {@code modify}, a tracking number handed from one task to another through a {@code Promise}, a
 * courier token fetched once and shared by every quote that needs it, a failure kept or retried,
 * and a dispatch desk that keeps its state in {@code final} fields. The page {@code {{#include}}}s
 * the anchored regions, {@code SharedStateBookTest} holds the claims the page makes, and the book's
 * output gate runs {@link #main} against the comments in the regions.
 */
public final class SharedStateBook {

  /** An order for two lamps and a shade, placed by Ada. */
  static final Order ORDER =
      new Order(
          UUID.fromString("00000000-0000-0000-0000-000000000001"),
          new Customer("Ada", new EmailAddress("ada@example.com")),
          List.of(
              new LineItem("LAMP", 2, new BigDecimal("40.00")),
              new LineItem("SHADE", 1, new BigDecimal("12.50"))),
          Instant.parse("2026-10-30T15:00:00Z"),
          Currency.getInstance("GBP"),
          OrderStatus.PAID);

  private SharedStateBook() {}

  // ANCHOR: services
  // Packs one line of an order, which blocks while the warehouse works
  static VTask<LineItem> pack(LineItem line) {
    return VTask.delay(() -> line);
  }

  // Books a courier for the order, and gives the parcel's tracking number
  static VTask<String> bookCourier(Order order) {
    return VTask.delay(() -> "TRK-4471");
  }

  // Lists an order's lines for the packing slip
  static VTask<List<String>> packingList(Order order) {
    return VTask.delay(
        () -> order.lines().stream().map(l -> l.quantity() + " x " + l.sku()).toList());
  }

  // The packing slip, which needs the tracking number the booking gives
  record Slip(String customer, List<String> lines, String tracking) {}

  // The courier's token service, which issues a new token each time it is asked
  static final class TokenService {
    private final AtomicInteger issued = new AtomicInteger();

    VTask<String> fetch() {
      return VTask.delay(() -> "token-" + issued.incrementAndGet());
    }
  }

  // Asks one courier for a quote, which needs a token
  static VTask<String> quote(String courier, String token) {
    return VTask.delay(() -> courier + " with " + token);
  }

  // The courier's depot directory, which counts its lookups
  static final class DepotDirectory {
    private final AtomicInteger lookups = new AtomicInteger();

    VTask<String> nearestDepot() {
      return VTask.delay(
          () -> {
            lookups.incrementAndGet();
            return "Leeds";
          });
    }

    int lookups() {
      return lookups.get();
    }
  }

  // ANCHOR_END: services

  // ANCHOR: desk
  // A dispatch desk, built before any program runs, keeps its state in final fields
  static final class DispatchDesk {
    private final Promise<Unit> opened = Promise.unsafeCreate();
    private final Ref<Integer> dispatched = Ref.unsafeCreate(0);
    private final VTask<String> depot;

    DispatchDesk(DepotDirectory directory) {
      // Makes the cache, not the lookup: the first dispatch looks the depot up
      this.depot = directory.nearestDepot().memoize().run();
    }

    // Opens the desk, which lets every waiting dispatch through
    VTask<Boolean> open() {
      return opened.complete(Unit.INSTANCE);
    }

    // Waits until the desk is open, then numbers the dispatch
    VTask<String> dispatch() {
      return opened
          .get()
          .then(() -> dispatched.updateAndGet(n -> n + 1))
          .flatMap(n -> depot.map(d -> "dispatch " + n + " from " + d));
    }
  }

  // ANCHOR_END: desk

  public static void main(String[] args) {
    // ANCHOR: count
    VTask<Integer> parcels =
        Ref.of(0)
            .flatMap(
                packed ->
                    Par.traverse(
                            ORDER.lines(),
                            line -> pack(line).flatMap(p -> packed.update(n -> n + p.quantity())))
                        .flatMap(_ -> packed.get()));

    int packed = parcels.run();
    // 3
    int packedAgain = parcels.run();
    // 3
    // ANCHOR_END: count
    System.out.println(packed);
    System.out.println(packedAgain);

    // ANCHOR: modify
    VTask<List<String>> labels =
        Ref.of(1000)
            .flatMap(
                next ->
                    Par.all(Collections.nCopies(3, next.modify(n -> Pair.of(n + 1, "TRK-" + n)))));

    List<String> numbers = labels.run().stream().sorted().toList();
    // [TRK-1000, TRK-1001, TRK-1002]
    // ANCHOR_END: modify
    System.out.println(numbers);

    // ANCHOR: pure
    AtomicInteger calls = new AtomicInteger();
    VTask<Integer> taken =
        Ref.of(10)
            .flatMap(
                stock ->
                    stock.updateAndGet(
                        n -> {
                          if (calls.incrementAndGet() == 1) {
                            // Stands in for another task taking three while this one decides
                            stock.set(7).run();
                          }
                          return n - 1;
                        }));

    int left = taken.run();
    // 6
    int timesRun = calls.get();
    // 2
    // ANCHOR_END: pure
    System.out.println(left);
    System.out.println(timesRun);

    // ANCHOR: handover
    VTask<Slip> slip =
        Promise.<String>create()
            .flatMap(
                label ->
                    Par.map2(
                        bookCourier(ORDER).flatMap(label::complete),
                        packingList(ORDER)
                            .flatMap(
                                lines ->
                                    label
                                        .get()
                                        .map(
                                            tracking ->
                                                new Slip(
                                                    ORDER.customer().name(), lines, tracking))),
                        (_, printed) -> printed));

    Slip printed = slip.run();
    // Slip[customer=Ada, lines=[2 x LAMP, 1 x SHADE], tracking=TRK-4471]
    // ANCHOR_END: handover
    System.out.println(printed);

    // ANCHOR: complete_once
    Promise<String> label = Promise.<String>create().run();

    boolean first = label.complete("TRK-4471").run();
    // true
    boolean second = label.complete("TRK-9999").run();
    // false
    Maybe<String> kept = label.tryGet().run();
    // Just(TRK-4471)
    // ANCHOR_END: complete_once
    System.out.println(first);
    System.out.println(second);
    System.out.println(kept);

    // ANCHOR: memoise
    TokenService tokens = new TokenService();
    List<String> couriers = List.of("Swift", "Parcelo", "Northwind");

    VTask<List<String>> quotes =
        tokens
            .fetch()
            .memoize()
            .flatMap(
                token -> Par.traverse(couriers, courier -> token.flatMap(t -> quote(courier, t))));

    List<String> firstRun = quotes.run();
    // [Swift with token-1, Parcelo with token-1, Northwind with token-1]
    List<String> secondRun = quotes.run();
    // [Swift with token-2, Parcelo with token-2, Northwind with token-2]
    // ANCHOR_END: memoise
    System.out.println(firstRun);
    System.out.println(secondRun);

    // ANCHOR: failure
    AtomicInteger attempts = new AtomicInteger();
    VTask<String> busyOnce =
        VTask.of(
            () -> {
              if (attempts.incrementAndGet() == 1) {
                throw new IOException("the depot directory is busy");
              }
              return "Leeds";
            });
    VTask<String> depot = busyOnce.memoize().run();

    Try<String> firstTry = depot.runSafe();
    // Failure(java.io.IOException: the depot directory is busy)
    Try<String> secondTry = depot.runSafe();
    // Success(Leeds)
    Try<String> thirdTry = depot.runSafe();
    // Success(Leeds)
    // ANCHOR_END: failure
    System.out.println(firstTry);
    System.out.println(secondTry);
    System.out.println(thirdTry);

    // ANCHOR: keep_failure
    AtomicInteger asked = new AtomicInteger();
    VTask<String> down =
        VTask.of(
            () -> {
              asked.incrementAndGet();
              throw new IllegalArgumentException("no such SKU: LAMP-9");
            });
    // Hold a failure as a value, and let a cancellation through
    VTask<Try<String>> held =
        down.map(Try::success)
            .recoverWith(
                e ->
                    e instanceof InterruptedException
                            || e.getCause() instanceof InterruptedException
                            || Thread.currentThread().isInterrupted()
                        ? VTask.fail(e)
                        : VTask.succeed(Try.failure(e)));
    VTask<Try<String>> remembered = held.memoize().run();

    Try<String> once = remembered.run();
    // Failure(java.lang.IllegalArgumentException: no such SKU: LAMP-9)
    Try<String> twice = remembered.run();
    // Failure(java.lang.IllegalArgumentException: no such SKU: LAMP-9)
    int timesAsked = asked.get();
    // 1
    // ANCHOR_END: keep_failure
    System.out.println(once);
    System.out.println(twice);
    System.out.println(timesAsked);

    // ANCHOR: path
    Ref<Integer> served = Ref.unsafeCreate(0);
    VTaskPath<Integer> serve = Path.vtaskPath(served.updateAndGet(n -> n + 1));

    serve.unsafeRun();
    int servedTwice = serve.unsafeRun();
    // 2

    VTaskPath<List<String>> sharedToken =
        Path.vtaskPath(new TokenService().fetch())
            .memoize()
            .via(t -> t.zipWith(t, (a, b) -> List.of(a, b)));

    List<String> bothBranches = sharedToken.unsafeRun();
    // [token-1, token-1]
    // ANCHOR_END: path
    System.out.println(servedTwice);
    System.out.println(bothBranches);

    // ANCHOR: desk_use
    DepotDirectory directory = new DepotDirectory();
    DispatchDesk desk = new DispatchDesk(directory);
    VTask<List<String>> day =
        Par.all(List.of(desk.dispatch(), desk.dispatch(), desk.open().map(_ -> "opened")));

    List<String> log = day.run().stream().sorted().toList();
    // [dispatch 1 from Leeds, dispatch 2 from Leeds, opened]
    int lookups = directory.lookups();
    // 1
    // ANCHOR_END: desk_use
    System.out.println(log);
    System.out.println(lookups);
  }
}
