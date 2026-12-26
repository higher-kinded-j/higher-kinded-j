// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.example.book.effect.migration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.higherkindedj.example.book.effect.migration.MigrationBook.PLACED;
import static org.higherkindedj.example.book.effect.migration.MigrationBook.STANDARD_DELIVERY;
import static org.higherkindedj.example.book.effect.migration.MigrationBook.UNKNOWN;
import static org.higherkindedj.example.book.effect.migration.MigrationBook.buyer;
import static org.higherkindedj.example.book.effect.migration.MigrationBook.buyerBefore;
import static org.higherkindedj.example.book.effect.migration.MigrationBook.delivery;
import static org.higherkindedj.example.book.effect.migration.MigrationBook.deliveryBefore;
import static org.higherkindedj.example.book.effect.migration.MigrationBook.deliveryOrThrow;
import static org.higherkindedj.example.book.effect.migration.MigrationBook.order;
import static org.higherkindedj.example.book.effect.migration.MigrationBook.orders;
import static org.higherkindedj.example.book.effect.migration.MigrationBook.pay;
import static org.higherkindedj.example.book.effect.migration.MigrationBook.payBefore;
import static org.higherkindedj.example.book.effect.migration.MigrationBook.payWithin;
import static org.higherkindedj.example.book.effect.migration.MigrationBook.price;
import static org.higherkindedj.example.book.effect.migration.MigrationBook.priceBefore;
import static org.higherkindedj.example.book.effect.migration.MigrationBook.priceOrReason;
import static org.higherkindedj.example.book.effect.migration.MigrationBook.readdress;
import static org.higherkindedj.example.book.effect.migration.MigrationBook.readdressed;
import static org.higherkindedj.example.book.effect.migration.MigrationBook.readdressedBefore;
import static org.higherkindedj.example.book.effect.migration.MigrationBook.total;
import static org.higherkindedj.example.book.effect.migration.MigrationBook.totalBefore;
import static org.higherkindedj.example.book.effect.migration.MigrationBook.town;
import static org.higherkindedj.example.book.effect.migration.MigrationBook.townBefore;
import static org.higherkindedj.hkt.assertions.EitherAssert.assertThatEither;
import static org.higherkindedj.hkt.assertions.TryAssert.assertThatTry;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import java.io.IOException;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import org.higherkindedj.example.book.effect.PaymentReceipt;
import org.higherkindedj.example.book.effect.StubCourier;
import org.higherkindedj.example.book.effect.focus.EditError;
import org.higherkindedj.example.book.effect.migration.MigrationBook.BuyerForm;
import org.higherkindedj.example.book.effect.migration.MigrationBook.Calls;
import org.higherkindedj.example.book.effect.migration.MigrationBook.Depot;
import org.higherkindedj.example.book.effect.migration.MigrationBook.Paid;
import org.higherkindedj.example.book.effect.migration.MigrationBook.Tracking;
import org.higherkindedj.example.book.optics.cast.Address;
import org.higherkindedj.example.book.optics.cast.Order;
import org.higherkindedj.hkt.Unit;
import org.higherkindedj.hkt.effect.Path;
import org.higherkindedj.hkt.effect.TryPath;
import org.higherkindedj.hkt.effect.VTaskPath;
import org.higherkindedj.hkt.trymonad.Try;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Runs each recipe's Before and After on the same inputs, and holds them to the same answers. */
@DisplayName("Migration recipes: each After does what its Before did")
class MigrationBookTest {

  /** The three calls, answering at once, or failing where the test says so. */
  private static class StubCalls implements Calls {
    private final boolean courierDown;
    private final AtomicInteger charges = new AtomicInteger();

    StubCalls(boolean courierDown) {
      this.courierDown = courierDown;
    }

    @Override
    public CompletableFuture<Order> find(UUID id) {
      return id.equals(PLACED)
          ? CompletableFuture.completedFuture(order(id))
          : CompletableFuture.failedFuture(new NoSuchElementException("no order " + id));
    }

    @Override
    public CompletableFuture<BigDecimal> quote(Order order) {
      return courierDown
          ? CompletableFuture.failedFuture(new IOException("courier unreachable"))
          : CompletableFuture.completedFuture(new BigDecimal("3.50"));
    }

    @Override
    public CompletableFuture<PaymentReceipt> charge(Order order, BigDecimal amount) {
      charges.incrementAndGet();
      return CompletableFuture.completedFuture(new PaymentReceipt(order.id(), amount, "ch_1"));
    }
  }

  private static Order withNoLines() {
    Order order = order(PLACED);
    return new Order(
        order.id(),
        order.customer(),
        List.of(),
        order.placedAt(),
        order.currency(),
        order.status());
  }

  @Test
  @DisplayName("1: a quote, and a courier that cannot be reached, give the same charge and warning")
  void tryRecipeAgrees() {
    List<String> before = new ArrayList<>();
    List<String> after = new ArrayList<>();
    Order order = order(PLACED);

    assertThatTry(delivery(StubCourier.quoting(), order, after::add).run())
        .hasValue(deliveryBefore(StubCourier.quoting(), order, before::add));
    assertThat(after).isEqualTo(before).isEmpty();

    assertThatTry(delivery(StubCourier.down(), order, after::add).run())
        .hasValue(deliveryBefore(StubCourier.down(), order, before::add))
        .hasValue(STANDARD_DELIVERY);
    assertThat(after).isEqualTo(before).hasSize(1);
  }

  @Test
  @DisplayName("1: a bug in a later step is thrown by Before and kept by After, with no warning")
  void tryRecipeKeepsABug() {
    List<String> warnings = new ArrayList<>();
    Order broken = withNoLines();

    assertThatThrownBy(() -> deliveryBefore(StubCourier.quoting(), broken, warnings::add))
        .isInstanceOf(NoSuchElementException.class);
    assertThatTry(delivery(StubCourier.quoting(), broken, warnings::add).run())
        .hasExceptionOfType(NoSuchElementException.class);
    assertThat(warnings).isEmpty();
  }

  @Test
  @DisplayName("1: leaving with fold throws the bug with its cause, and getOrElse hides it")
  void leavingThrowsTheBug() {
    Order order = order(PLACED);
    Order broken = withNoLines();

    assertThat(deliveryOrThrow(StubCourier.quoting(), order, _ -> {}))
        .isEqualTo(deliveryBefore(StubCourier.quoting(), order, _ -> {}));
    assertThatThrownBy(() -> deliveryOrThrow(StubCourier.quoting(), broken, _ -> {}))
        .isInstanceOf(IllegalStateException.class)
        .hasCauseInstanceOf(NoSuchElementException.class);
    assertThat(delivery(StubCourier.quoting(), broken, _ -> {}).getOrElse(BigDecimal.ZERO))
        .isZero();
  }

  @Test
  @DisplayName("1: recover alone handles every exception, so it hides the bug")
  void recoverHidesABug() {
    Order broken = withNoLines();

    // ANCHOR: recover_hides
    TryPath<BigDecimal> hidden =
        Path.tryPath(Try.attempt(() -> StubCourier.quoting().quote(broken)))
            .map(quote -> quote.add(MigrationBook.handling(broken))) // throws: a bug
            .recover(thrown -> STANDARD_DELIVERY); // handles the bug too

    assertThat(hidden.run()).isEqualTo(Try.success(STANDARD_DELIVERY));
    // ANCHOR_END: recover_hides
  }

  @ParameterizedTest
  @CsvSource({"1, LAMP, 40.00", "1, RUG, 0", "9, LAMP, 0"})
  @DisplayName("2: found, no such line and no such order give the same price")
  void optionalRecipeAgrees(String lastDigit, String sku, BigDecimal expected) {
    UUID id = UUID.fromString("00000000-0000-0000-0000-00000000000" + lastDigit);

    assertThat(price(orders(), id, sku))
        .isEqualTo(priceBefore(orders(), id, sku))
        .isEqualTo(expected);
  }

  @Test
  @DisplayName("2: the typed form says which of the two was missing")
  void typedOptionalSaysWhichWasMissing() {
    assertThatEither(priceOrReason(orders(), UNKNOWN, "LAMP").run())
        .hasLeft(EditError.noSuchOrder(UNKNOWN));
    assertThatEither(priceOrReason(orders(), PLACED, "RUG").run())
        .hasLeft(EditError.noSuchLine(PLACED, "RUG"));
    assertThatEither(priceOrReason(orders(), PLACED, "LAMP").run())
        .hasRight(new BigDecimal("40.00"));
  }

  @Test
  @DisplayName("3: a null at each level gives the same town")
  void nullRecipeAgrees() {
    Address york = new Address("1 High Street", "York", "YO1 7HH");
    Map<UUID, Tracking> seen = Map.of(PLACED, new Tracking(new Depot(york)));
    Map<UUID, Tracking> noAddress = Map.of(PLACED, new Tracking(new Depot(null)));
    Map<UUID, Tracking> noDepot = Map.of(PLACED, new Tracking(null));
    Map<UUID, Tracking> nothing = new HashMap<>();

    assertThat(town(seen, PLACED)).isEqualTo(townBefore(seen, PLACED)).isEqualTo("York");
    for (Map<UUID, Tracking> trackings : List.of(noAddress, noDepot, nothing)) {
      assertThat(town(trackings, PLACED))
          .isEqualTo(townBefore(trackings, PLACED))
          .isEqualTo("not known");
    }
  }

  @Test
  @DisplayName("4: a total, with and without the courier, is the same future value")
  void futureRecipeAgrees() {
    for (boolean courierDown : List.of(false, true)) {
      Calls calls = new StubCalls(courierDown);

      assertThat(total(calls, PLACED).join()).isEqualTo(totalBefore(calls, PLACED).join());
    }
    assertThat(total(new StubCalls(false), PLACED).join()).isEqualTo(new BigDecimal("83.50"));
    assertThat(total(new StubCalls(true), PLACED).join()).isEqualTo(new BigDecimal("84.99"));
  }

  @Test
  @DisplayName("4: a missing order fails both, with the same cause")
  void futureRecipeFailsTheSame() {
    Calls calls = new StubCalls(false);

    assertThatThrownBy(() -> totalBefore(calls, UNKNOWN).join())
        .isInstanceOf(CompletionException.class)
        .hasCauseInstanceOf(NoSuchElementException.class);
    assertThatThrownBy(() -> total(calls, UNKNOWN).run().join())
        .isInstanceOf(CompletionException.class)
        .hasCauseInstanceOf(NoSuchElementException.class);
  }

  @Test
  @DisplayName("4: a courier that answers null fails the Before, and the After recovers from it")
  void aNullQuoteIsAFailureToAPath() {
    Calls calls =
        new StubCalls(false) {
          @Override
          public CompletableFuture<BigDecimal> quote(Order order) {
            return CompletableFuture.completedFuture(null);
          }
        };

    assertThatThrownBy(() -> totalBefore(calls, PLACED).join())
        .hasCauseInstanceOf(NullPointerException.class);
    assertThat(total(calls, PLACED).join()).isEqualTo(new BigDecimal("84.99"));
  }

  @Test
  @DisplayName("4: an Error from a call comes out of both as itself")
  void anErrorIsNotWrappedTwice() {
    AssertionError bug = new AssertionError("a bug in the client");
    Calls calls =
        new StubCalls(false) {
          @Override
          public CompletableFuture<BigDecimal> quote(Order order) {
            return CompletableFuture.failedFuture(bug);
          }
        };

    assertThatThrownBy(() -> payBefore(calls, PLACED).join()).hasCause(bug);
    assertThatThrownBy(() -> pay(calls, PLACED).runAsync().join()).hasCause(bug);
    assertThatThrownBy(() -> pay(calls, PLACED).runSafe()).isSameAs(bug);
  }

  @Test
  @DisplayName("4: recover is given the exception itself, though it comes from an earlier stage")
  void recoverIsGivenTheCause() {
    List<Throwable> before = new ArrayList<>();
    List<Throwable> after = new ArrayList<>();
    Calls calls = new StubCalls(false);

    calls
        .find(UNKNOWN)
        .thenApply(MigrationBook::goods)
        .exceptionally(
            thrown -> {
              before.add(thrown);
              return BigDecimal.ZERO;
            })
        .join();
    Path.future(calls.find(UNKNOWN))
        .map(MigrationBook::goods)
        .recover(
            thrown -> {
              after.add(thrown);
              return BigDecimal.ZERO;
            })
        .join();

    assertThat(before).singleElement().isInstanceOf(CompletionException.class);
    assertThat(after).singleElement().isInstanceOf(NoSuchElementException.class);
  }

  @Test
  @DisplayName("4: three dependent calls give the same receipt, and a failure charges nothing")
  void threeCallRecipeAgrees() {
    StubCalls calls = new StubCalls(false);
    Paid before = payBefore(calls, PLACED).join();

    assertThatTry(pay(calls, PLACED).runSafe()).hasValue(before);
    assertThat(before.receipt().amount()).isEqualTo(new BigDecimal("83.50"));

    StubCalls down = new StubCalls(true);
    assertThatThrownBy(() -> payBefore(down, PLACED).join())
        .isInstanceOf(CompletionException.class)
        .hasCauseInstanceOf(IOException.class);
    assertThatThrownBy(() -> pay(down, PLACED).runAsync().join())
        .isInstanceOf(CompletionException.class)
        .hasCauseInstanceOf(IOException.class);
    assertThatTry(pay(down, PLACED).runSafe()).hasExceptionOfType(IOException.class);
    assertThat(down.charges).hasValue(0);
  }

  @Test
  @DisplayName("4: the future version has begun when it returns, and the VTaskPath has not")
  void theVTaskPathWaitsToBeRun() {
    StubCalls calls = new StubCalls(false);

    // ANCHOR: future_eager
    CompletableFuture<Paid> begun = payBefore(calls, PLACED);
    assertThat(calls.charges).hasValue(1); // charged, and nobody has asked

    VTaskPath<Paid> described = pay(calls, PLACED);
    assertThat(calls.charges).hasValue(1); // nothing more has been charged

    described.runAsync().join(); // runs it, and waits, on a virtual thread
    assertThat(calls.charges).hasValue(2);
    // ANCHOR_END: future_eager
    assertThat(begun.join().order().id()).isEqualTo(PLACED);
  }

  @Test
  @DisplayName(
      "4: runAsync waits for the futures on a virtual thread, and unsafeRun on the caller's")
  void theCallerChoosesTheThreadThatWaits() {
    VTaskPath<Boolean> waitsOnVirtual =
        MigrationBook.waitFor(
            () -> CompletableFuture.completedFuture(Thread.currentThread().isVirtual()));

    assertThat(waitsOnVirtual.runAsync().join()).isTrue();
    assertThat(waitsOnVirtual.unsafeRun()).isEqualTo(Thread.currentThread().isVirtual());
  }

  @Test
  @DisplayName(
      "4: a timeout ends the wait on time, and leaves the charge behind the future running")
  void aTimeoutEndsTheWaitAndNotTheCharge() {
    CompletableFuture<PaymentReceipt> unanswered = new CompletableFuture<>();
    StubCalls calls =
        new StubCalls(false) {
          @Override
          public CompletableFuture<PaymentReceipt> charge(Order order, BigDecimal amount) {
            super.charge(order, amount);
            return unanswered;
          }
        };

    assertTimeoutPreemptively(
        Duration.ofSeconds(10),
        () ->
            assertThatTry(payWithin(calls, PLACED, Duration.ofMillis(100)).runSafe())
                .hasExceptionOfType(TimeoutException.class));
    assertThat(calls.charges).hasValue(1);
    assertThat(unanswered).isNotDone();
  }

  @Test
  @DisplayName("4: a future that completes with null is refused, until it is mapped to Unit")
  void aFutureOfNothingIsMappedToUnit() {
    CompletableFuture<Void> nothing = CompletableFuture.completedFuture(null);

    assertThatTry(MigrationBook.waitFor(() -> nothing).runSafe())
        .hasExceptionOfType(NullPointerException.class);
    assertThatTry(MigrationBook.waitFor(() -> nothing.thenApply(done -> Unit.INSTANCE)).runSafe())
        .hasValue(Unit.INSTANCE);
    assertThatThrownBy(() -> Path.future(nothing).join()).isInstanceOf(RuntimeException.class);
  }

  @ParameterizedTest
  @CsvSource({"Ada, ada@example.com, 1", "' ', ada@example.com, 1", "Ada, ada, 0", "' ', ada, 0"})
  @DisplayName("5: each form gives the same buyer, or the same errors in the same order")
  void errorsRecipeAgrees(String name, String email, int quantity) {
    BuyerForm form = new BuyerForm(name, email, quantity);

    buyer(form)
        .run()
        .fold(
            errors ->
                assertThatIllegalArgumentException()
                    .isThrownBy(() -> buyerBefore(form))
                    .withMessage(String.join("; ", errors.toJavaList())),
            valid -> assertThat(valid).isEqualTo(buyerBefore(form)));
  }

  @Test
  @DisplayName("6: both give the same order, and leave the first one alone")
  void recordRecipeAgrees() {
    Order order = order(PLACED);
    Order changed = readdressed(order, "ada@example.org");

    assertThat(changed).isEqualTo(readdressedBefore(order, "ada@example.org"));
    assertThat(changed.customer().email().value()).isEqualTo("ada@example.org");
    assertThat(order).isEqualTo(order(PLACED));
  }

  @Test
  @DisplayName("6: inside an EitherPath, a missing order or a refused address sets nothing")
  void recordRecipeInsideAnEffect() {
    assertThatEither(readdress(orders(), UNKNOWN, "ada@example.org").run())
        .hasLeft(EditError.noSuchOrder(UNKNOWN));
    assertThatEither(readdress(orders(), PLACED, "nowhere").run())
        .hasLeft(EditError.badEmail("nowhere"));
    assertThatEither(readdress(orders(), PLACED, "ada@example.org").run())
        .hasRight(readdressed(order(PLACED), "ada@example.org"));
  }
}
