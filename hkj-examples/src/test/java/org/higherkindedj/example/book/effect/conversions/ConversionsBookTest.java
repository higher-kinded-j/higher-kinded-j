// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.example.book.effect.conversions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.higherkindedj.example.book.effect.conversions.ConversionsBook.PLACED;
import static org.higherkindedj.example.book.effect.conversions.ConversionsBook.UNKNOWN;
import static org.higherkindedj.example.book.effect.conversions.ConversionsBook.checked;
import static org.higherkindedj.example.book.effect.conversions.ConversionsBook.find;
import static org.higherkindedj.example.book.effect.conversions.ConversionsBook.findTheLongWayRound;
import static org.higherkindedj.example.book.effect.conversions.ConversionsBook.fromEither;
import static org.higherkindedj.example.book.effect.conversions.ConversionsBook.fromTask;
import static org.higherkindedj.example.book.effect.conversions.ConversionsBook.lineTotal;
import static org.higherkindedj.example.book.effect.conversions.ConversionsBook.order;
import static org.higherkindedj.example.book.effect.conversions.ConversionsBook.orders;
import static org.higherkindedj.example.book.effect.conversions.ConversionsBook.pair;
import static org.higherkindedj.example.book.effect.conversions.ConversionsBook.pay;
import static org.higherkindedj.example.book.effect.conversions.ConversionsBook.quote;
import static org.higherkindedj.hkt.assertions.EitherAssert.assertThatEither;
import static org.higherkindedj.hkt.assertions.TryAssert.assertThatTry;
import static org.higherkindedj.hkt.assertions.ValidatedAssert.assertThatValidated;

import java.io.IOException;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import org.higherkindedj.example.book.effect.InMemoryJpaOrders;
import org.higherkindedj.example.book.effect.PaymentGateway;
import org.higherkindedj.example.book.effect.PaymentReceipt;
import org.higherkindedj.example.book.effect.StubCourier;
import org.higherkindedj.example.book.effect.StubGateway;
import org.higherkindedj.example.book.foundations.CheckoutError;
import org.higherkindedj.example.book.foundations.OrderError;
import org.higherkindedj.example.book.optics.cast.LineItem;
import org.higherkindedj.example.book.optics.cast.Order;
import org.higherkindedj.hkt.effect.EitherPath;
import org.higherkindedj.hkt.effect.IOPath;
import org.higherkindedj.hkt.effect.IdPath;
import org.higherkindedj.hkt.effect.MaybePath;
import org.higherkindedj.hkt.effect.Path;
import org.higherkindedj.hkt.effect.TryPath;
import org.higherkindedj.hkt.effect.VResultPath;
import org.higherkindedj.hkt.effect.VTaskPath;
import org.higherkindedj.hkt.effect.ValidationPath;
import org.higherkindedj.hkt.either.Either;
import org.higherkindedj.hkt.nonemptylist.NonEmptyList;
import org.higherkindedj.hkt.trymonad.Try;
import org.higherkindedj.hkt.validated.FieldError;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Holds the claims the Type Conversions page makes about what each conversion does and when. */
@DisplayName("Type conversions: what is kept, what is dropped, and what runs")
class ConversionsBookTest {

  private static final OrderError NOT_FOUND = OrderError.notFound(UNKNOWN);

  private final List<Throwable> logged = new ArrayList<>();
  private final MaybePath<Order> found = Path.maybe(orders().findById(PLACED));
  private final MaybePath<Order> missing = Path.maybe(orders().findById(UNKNOWN));

  @Test
  @DisplayName("toEitherPath with a supplier builds the error only when there is nothing")
  void buildsADeferredErrorOnlyWhenEmpty() {
    AtomicInteger built = new AtomicInteger();
    Supplier<OrderError> error =
        () -> {
          built.incrementAndGet();
          return NOT_FOUND;
        };

    assertThatEither(found.toEitherPath(error).run()).isRight();
    assertThat(built).hasValue(0);
    assertThatEither(missing.toEitherPath(error).run()).hasLeft(NOT_FOUND);
    assertThat(built).hasValue(1);
  }

  @Test
  @DisplayName("toValidationPathGet builds the error only when there is nothing, as the page says")
  void buildsADeferredValidationErrorOnlyWhenEmpty() {
    AtomicInteger built = new AtomicInteger();
    Supplier<NonEmptyList<FieldError>> error =
        () -> {
          built.incrementAndGet();
          return NonEmptyList.of(FieldError.of("no such order"));
        };

    assertThatValidated(found.toValidationPathGet(error, NonEmptyList.semigroup()).run()).isValid();
    assertThat(built).hasValue(0);
    assertThatValidated(missing.toValidationPathGet(error, NonEmptyList.semigroup()).run())
        .hasFieldErrors("no such order");
    assertThat(built).hasValue(1);
  }

  @Test
  @DisplayName("a missing order joins another failed check, and neither error is dropped")
  void aMissingOrderJoinsAnotherError() {
    ValidationPath<NonEmptyList<FieldError>, String> noName =
        Path.invalidNel(FieldError.of("a name is required"));

    assertThatValidated(
            checked(orders(), UNKNOWN).zipWithAccum(noName, (order, name) -> name).run())
        .hasFieldErrors("no such order", "a name is required");
  }

  @Test
  @DisplayName("two typed errors are kept, each in the order it was found")
  void keepsBothTypedErrors() {
    UUID other = new UUID(0, 8);

    assertThatValidated(pair(orders(), UNKNOWN, other).run())
        .hasError(NonEmptyList.of(NOT_FOUND, OrderError.notFound(other)));
    assertThatValidated(pair(orders(), PLACED, PLACED).run()).isValid();
  }

  @Test
  @DisplayName("a mistake in adding up the goods is thrown, and is not a payment that failed")
  void aMistakeInTheAmountIsThrown() {
    Order placed = order(PLACED);
    Order noPrice =
        new Order(
            PLACED,
            placed.customer(),
            List.of(new LineItem("LAMP", 2, null)),
            placed.placedAt(),
            placed.currency(),
            placed.status());

    assertThatNullPointerException()
        .isThrownBy(
            () -> pay(InMemoryJpaOrders.of(noPrice), StubGateway.accepting(), PLACED, logged::add));
    assertThat(logged).isEmpty();
  }

  @Test
  @DisplayName("peekFailure logs the exception that toEitherPath then drops")
  void logsTheExceptionTheErrorDrops() {
    assertThatEither(quote(StubCourier.quoting(), order(PLACED), logged::add).run()).isRight();
    assertThat(logged).isEmpty();
    assertThatEither(quote(StubCourier.down(), order(PLACED), logged::add).run()).isLeft();
    assertThat(logged).singleElement().isInstanceOf(IOException.class);
  }

  @Test
  @DisplayName(
      "a VResultPath takes an EitherPath's answer, and a VTaskPath's task without running it")
  void makesAVResultPath() {
    AtomicInteger asked = new AtomicInteger();
    VTaskPath<BigDecimal> down =
        Path.vtask(
            () -> {
              asked.incrementAndGet();
              return StubCourier.down().quote(order(PLACED));
            });

    assertThatEither(fromEither(find(orders(), UNKNOWN)).toEitherPath().run()).hasLeft(NOT_FOUND);
    VResultPath<String, BigDecimal> quote = fromTask(down);
    assertThat(asked).hasValue(0);
    assertThatEither(quote.toEitherPath().run())
        .hasLeft("java.io.IOException: courier unreachable");
    assertThat(asked).hasValue(1);
  }

  @Test
  @DisplayName("a VResultPath whose task throws throws from toEitherPath, as its row says")
  void aThrowingTaskIsThrownByTheConversion() {
    VResultPath<OrderError, Order> broken =
        Path.vresultDefer(
            () -> {
              throw new IllegalStateException("a bug");
            });

    assertThatThrownBy(broken::toEitherPath).isInstanceOf(IllegalStateException.class);
  }

  @Test
  @DisplayName("neither form takes a null error, and the message names the supplier")
  void refusesANullError() {
    OrderError none = null;
    Supplier<OrderError> givesNull = () -> null;

    assertThatNullPointerException().isThrownBy(() -> found.toEitherPath(none));
    assertThatNullPointerException()
        .isThrownBy(() -> found.toEitherPath(null))
        .withMessageContaining("errorSupplier must not be null");
    assertThatNullPointerException().isThrownBy(() -> missing.toEitherPath(givesNull));
    assertThatEither(found.toEitherPath(givesNull).run()).isRight();
  }

  @Test
  @DisplayName("a TryPath's error function may not give null, as getMessage can")
  void refusesANullDescription() {
    TryPath<BigDecimal> failed = Path.failure(new IllegalStateException());

    assertThatNullPointerException().isThrownBy(() -> failed.toEitherPath(Throwable::getMessage));
    assertThatEither(failed.toEitherPath(Throwable::toString).run())
        .hasLeft("java.lang.IllegalStateException");
  }

  @Test
  @DisplayName("toTryPath runs the IO at the call, and runSafe each time it is called")
  void runsTheIoAtTheCall() {
    AtomicInteger asked = new AtomicInteger();

    // ANCHOR: io_to_try
    IOPath<BigDecimal> quote =
        Path.ioCallable(
            () -> {
              asked.incrementAndGet();
              return StubCourier.quoting().quote(order(PLACED));
            });
    assertThat(asked).hasValue(0); // the courier has not been asked

    TryPath<BigDecimal> outcome = quote.toTryPath();
    assertThat(asked).hasValue(1); // the conversion asked it

    outcome.map(BigDecimal::negate).run();
    assertThat(asked).hasValue(1); // the TryPath holds the answer, and asks no more

    Try<BigDecimal> again = quote.runSafe();
    assertThat(asked).hasValue(2); // the IOPath asks each time it is run
    // ANCHOR_END: io_to_try
    assertThatTry(outcome.run()).isSuccess().hasValue(new BigDecimal("3.50"));
    assertThatTry(again).isSuccess();
  }

  @Test
  @DisplayName("toIdPath throws the supplied exception at the call when there is nothing")
  void throwsWhenThereIsNothingForTheIdPath() {
    // ANCHOR: maybe_to_id
    IdPath<Order> held = found.toIdPath(() -> new NoSuchElementException("no such order"));

    assertThatThrownBy(() -> missing.toIdPath(() -> new NoSuchElementException("no such order")))
        .isInstanceOf(NoSuchElementException.class)
        .hasMessage("no such order");
    // ANCHOR_END: maybe_to_id
    assertThat(held.get()).isEqualTo(order(PLACED));
  }

  @Test
  @DisplayName("two EitherPath checks made into ValidationPaths report both errors")
  void reportsBothErrors() {
    BigDecimal price = new BigDecimal("40.00");

    assertThatEither(lineTotal(" ", 0, price).run())
        .hasLeft("an item code is required; the quantity must be at least 1");
    assertThatEither(lineTotal("LAMP", 0, price).run()).hasLeft("the quantity must be at least 1");
    assertThatEither(lineTotal("LAMP", 2, price).run()).hasRight(new BigDecimal("80.00"));
  }

  @Test
  @DisplayName("a chain that starts from an Optional, a throw and an Either has one error type")
  void joinsThreeKindsOfFailure() {
    PaymentGateway down =
        (order, amount) -> {
          throw new IllegalStateException("gateway unreachable");
        };

    assertThatEither(payFor(PLACED, StubGateway.accepting())).isRight();
    assertThatEither(payFor(UNKNOWN, StubGateway.accepting())).hasLeft(NOT_FOUND);
    assertThatEither(payFor(PLACED, StubGateway.declining("card_expired")))
        .hasLeft(CheckoutError.paymentDeclined(PLACED, "card_expired"));
    assertThat(logged).isEmpty();
    assertThatEither(payFor(PLACED, down)).hasLeft(CheckoutError.paymentUnavailable(PLACED));
    assertThat(logged).singleElement().isInstanceOf(IllegalStateException.class);
  }

  private Either<OrderError, PaymentReceipt> payFor(UUID id, PaymentGateway gateway) {
    return pay(orders(), gateway, id, logged::add).run();
  }

  @Test
  @DisplayName("converting back and forth gives what converting once does")
  void theLongWayRoundGivesTheSame() {
    EitherPath<OrderError, Order> once = find(orders(), UNKNOWN);

    assertThatEither(once.run()).hasLeft(NOT_FOUND);
    assertThat(findTheLongWayRound(orders(), UNKNOWN).run()).isEqualTo(once.run());
    assertThat(findTheLongWayRound(orders(), PLACED).run()).isEqualTo(find(orders(), PLACED).run());
  }
}
