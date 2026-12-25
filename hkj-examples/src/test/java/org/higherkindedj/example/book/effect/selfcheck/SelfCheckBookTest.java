// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.example.book.effect.selfcheck;

import static java.math.RoundingMode.HALF_UP;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.higherkindedj.example.book.effect.selfcheck.SelfCheckBook.assembled;
import static org.higherkindedj.example.book.effect.selfcheck.SelfCheckBook.both;
import static org.higherkindedj.example.book.effect.selfcheck.SelfCheckBook.chained;
import static org.higherkindedj.example.book.effect.selfcheck.SelfCheckBook.chargeWithRetry;
import static org.higherkindedj.example.book.effect.selfcheck.SelfCheckBook.chargeWithin;
import static org.higherkindedj.example.book.effect.selfcheck.SelfCheckBook.deliveryInEuros;
import static org.higherkindedj.example.book.effect.selfcheck.SelfCheckBook.statusOrNew;
import static org.higherkindedj.hkt.assertions.EitherAssert.assertThatEither;
import static org.higherkindedj.hkt.assertions.TryAssert.assertThatTry;

import java.io.IOException;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.Currency;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.higherkindedj.example.book.effect.Courier;
import org.higherkindedj.example.book.effect.GatewayDeclined;
import org.higherkindedj.example.book.effect.InMemoryJpaOrders;
import org.higherkindedj.example.book.effect.JpaOrders;
import org.higherkindedj.example.book.effect.PaymentGateway;
import org.higherkindedj.example.book.effect.PaymentReceipt;
import org.higherkindedj.example.book.effect.Rates;
import org.higherkindedj.example.book.effect.StubCourier;
import org.higherkindedj.example.book.effect.StubGateway;
import org.higherkindedj.example.book.effect.StubNotifier;
import org.higherkindedj.example.book.effect.StubRates;
import org.higherkindedj.example.book.effect.capstone.OrderService;
import org.higherkindedj.example.book.effect.validation.ValidationPathBook.LineRequest;
import org.higherkindedj.example.book.effect.validation.ValidationPathBook.OrderRequest;
import org.higherkindedj.example.book.foundations.CheckoutError;
import org.higherkindedj.example.book.foundations.OrderError;
import org.higherkindedj.example.book.optics.cast.Customer;
import org.higherkindedj.example.book.optics.cast.EmailAddress;
import org.higherkindedj.example.book.optics.cast.LineItem;
import org.higherkindedj.example.book.optics.cast.Order;
import org.higherkindedj.example.book.optics.cast.OrderStatus;
import org.higherkindedj.hkt.effect.EitherPath;
import org.higherkindedj.hkt.effect.MaybePath;
import org.higherkindedj.hkt.effect.Path;
import org.higherkindedj.hkt.effect.VResultPath;
import org.higherkindedj.hkt.effect.VTaskPath;
import org.higherkindedj.hkt.either.Either;
import org.higherkindedj.hkt.expression.ForPath;
import org.higherkindedj.hkt.resilience.CircuitBreaker;
import org.higherkindedj.hkt.resilience.CircuitBreakerConfig;
import org.higherkindedj.hkt.resilience.RetryExhaustedException;
import org.higherkindedj.hkt.validated.FieldError;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/** Proves each answer on the Effect chapter's Check Your Understanding page. */
@DisplayName("the Effect chapter's self-check")
@Timeout(value = 30, unit = TimeUnit.SECONDS)
class SelfCheckBookTest {

  private static final UUID PLACED = UUID.fromString("00000000-0000-0000-0000-000000000001");
  private static final UUID SHIPPED = UUID.fromString("00000000-0000-0000-0000-000000000002");
  private static final UUID UNKNOWN = UUID.fromString("00000000-0000-0000-0000-000000000009");
  private static final BigDecimal AMOUNT = new BigDecimal("40.00");

  private static Order order(UUID id, OrderStatus status) {
    return new Order(
        id,
        new Customer("Ada", new EmailAddress("ada@example.com")),
        List.of(new LineItem("LAMP", 1, AMOUNT)),
        Instant.parse("2026-10-01T09:00:00Z"),
        Currency.getInstance("GBP"),
        status);
  }

  private static JpaOrders orders() {
    return InMemoryJpaOrders.of(
        order(PLACED, OrderStatus.NEW), order(SHIPPED, OrderStatus.SHIPPED));
  }

  private static EitherPath<OrderError, Order> found(JpaOrders orders, UUID id) {
    return Path.maybe(orders.findById(id)).toEitherPath(OrderError.notFound(id));
  }

  @Test
  @DisplayName("checkpoint 2: Path.maybe holds Nothing for an empty Optional, not a Just of it")
  void anEmptySearchIsNothing() {
    JpaOrders orders = orders();

    // ANCHOR: empty_search
    MaybePath<Order> search = Path.maybe(orders.findById(UNKNOWN));

    assertThat(search.run().isNothing()).isTrue();
    assertThatEither(search.toEitherPath(OrderError.notFound(UNKNOWN)).run())
        .isLeft()
        .hasLeft(OrderError.notFound(UNKNOWN));
    // ANCHOR_END: empty_search
  }

  @Test
  @DisplayName("checkpoint 3: a VResultPath holds back only the work it was given as a supplier")
  void chargedWhenBuiltOrWhenRun() {
    Order order = order(PLACED, OrderStatus.NEW);

    // ANCHOR: charged_when
    StubGateway first = StubGateway.accepting();
    VResultPath<GatewayDeclined, PaymentReceipt> built =
        Path.vresultEither(first.charge(order, AMOUNT));
    assertThat(first.charges()).isEqualTo(1);

    StubGateway second = StubGateway.accepting();
    VResultPath<GatewayDeclined, PaymentReceipt> described =
        Path.vresultDefer(() -> second.charge(order, AMOUNT));
    assertThat(second.charges()).isZero();

    built.unsafeRun();
    built.unsafeRun();
    assertThat(first.charges()).isEqualTo(1);

    described.unsafeRun();
    described.unsafeRun();
    assertThat(second.charges()).isEqualTo(2);
    // ANCHOR_END: charged_when
  }

  @Test
  @DisplayName("checkpoint 4: a rule called with map hides its refusal inside a success")
  @SuppressWarnings("map-nests-effect") // the nest is the point: this shows what it holds
  void aMappedRuleHidesItsRefusal() {
    // ANCHOR: hidden_refusal
    var checked = found(orders(), SHIPPED).map(order -> SelfCheckBook.requireNotShipped(order));

    // The outer path is a success, and the refusal sits inside it, on a path nobody reads
    assertThatEither(checked.run()).isRight();
    assertThatEither(checked.run().getRight().run())
        .isLeft()
        .hasLeft(OrderError.alreadyShipped(SHIPPED));
    // ANCHOR_END: hidden_refusal
  }

  @Test
  @DisplayName("checkpoint 5: a via chain stops at the first fault, and fields() keeps both")
  void aChainStopsWhereTheBuilderGoesOn() {
    LineRequest line = new LineRequest(" ", 0);

    assertThat(chained(line).run().getError().toJavaList())
        .extracting(FieldError::toString)
        .containsExactly("is required");
    assertThat(assembled(line).run().getError().toJavaList())
        .extracting(FieldError::toString)
        .containsExactly("sku: is required", "quantity: must be at least 1");
  }

  @Test
  @DisplayName("checkpoint 6: the pay line is given the price, and asks the gateway for it")
  void thePayLineChargesThePrice() {
    AtomicReference<BigDecimal> asked = new AtomicReference<>();
    PaymentGateway recording =
        (order, amount) -> {
          asked.set(amount);
          return Either.right(new PaymentReceipt(order.id(), amount, "ch_recorded"));
        };
    OrderService service =
        new OrderService(
            orders(),
            StubRates.live(),
            StubCourier.quoting(),
            recording,
            StubNotifier.sending(),
            CircuitBreaker.withDefaults(),
            Duration.ofSeconds(5));
    OrderRequest request =
        new OrderRequest("Ada", "ada@example.com", List.of(new LineRequest("LAMP", 1)));

    assertThatEither(service.place(PLACED, request).unsafeRun()).isRight();
    // The goods come to 40.00, and the price the step before worked out adds the courier's 3.50
    assertThat(asked).hasValue(new BigDecimal("43.50"));
  }

  @Test
  @DisplayName("checkpoint 7: five charges cut short by the time limit leave the circuit closed")
  void aSlowGatewayDoesNotOpenTheCircuit() {
    StubGateway slow = StubGateway.stalled(new CountDownLatch(1));
    CircuitBreaker breaker =
        CircuitBreaker.create(CircuitBreakerConfig.builder().failureThreshold(2).build());
    OrderService service =
        new OrderService(
            orders(),
            StubRates.live(),
            StubCourier.quoting(),
            slow,
            StubNotifier.sending(),
            breaker,
            Duration.ofMillis(20));
    OrderRequest request =
        new OrderRequest("Ada", "ada@example.com", List.of(new LineRequest("LAMP", 1)));

    for (int attempt = 0; attempt < 5; attempt++) {
      assertThatEither(service.place(PLACED, request).unsafeRun())
          .isLeft()
          .hasLeft(CheckoutError.paymentUnavailable(PLACED));
    }

    assertThat(breaker.currentStatus()).isEqualTo(CircuitBreaker.Status.CLOSED);
    assertThat(slow.charges()).isEqualTo(5);
  }

  @Test
  @DisplayName("checkpoint 8: a retry round a charge asks a gateway that threw a second time")
  void aRetryChargesTwice() {
    // ANCHOR: charged_twice
    AtomicInteger charges = new AtomicInteger();
    PaymentGateway dropping =
        (order, amount) -> {
          charges.incrementAndGet(); // the money is taken, and then the connection drops
          throw new IllegalStateException("connection reset");
        };

    VResultPath<OrderError, PaymentReceipt> charge =
        chargeWithRetry(dropping, order(PLACED, OrderStatus.NEW), AMOUNT);

    assertThatThrownBy(charge::unsafeRun).isInstanceOf(RetryExhaustedException.class);
    assertThat(charges).hasValue(2);
    // ANCHOR_END: charged_twice
  }

  @Test
  @DisplayName("checkpoint 9: ForPath.par searches for both orders at once")
  void bothOrdersAreSearchedForAtOnce() {
    CountDownLatch bothStarted = new CountDownLatch(2);
    JpaOrders stored = orders();
    JpaOrders waiting =
        new JpaOrders() {
          @Override
          public Optional<Order> findById(UUID id) {
            awaitTheOther(bothStarted);
            return stored.findById(id);
          }

          @Override
          public Order save(Order order) {
            return stored.save(order);
          }
        };

    // Run one after the other, the first search would wait for a second that never came
    assertThatEither(both(waiting, PLACED, SHIPPED).unsafeRun())
        .isRight()
        .hasRightSatisfying(
            found -> assertThat(found).extracting(Order::id).containsExactly(PLACED, SHIPPED));
  }

  @Test
  @DisplayName("checkpoint 9: an order that is missing ends both searches with its typed error")
  void aMissingOrderIsATypedRefusal() {
    assertThatEither(both(orders(), PLACED, UNKNOWN).unsafeRun())
        .isLeft()
        .hasLeft(OrderError.notFound(UNKNOWN));
  }

  @Test
  @DisplayName("checkpoint 10: an unknown order counts as NEW, and every other answer passes on")
  void onlyNotFoundIsRecovered() {
    JpaOrders orders = orders();

    assertThatEither(statusOrNew(found(orders, UNKNOWN)).run()).isRight().hasRight(OrderStatus.NEW);
    assertThatEither(statusOrNew(found(orders, SHIPPED)).run())
        .isRight()
        .hasRight(OrderStatus.SHIPPED);
    assertThatEither(
            statusOrNew(found(orders, SHIPPED).via(SelfCheckBook::requireNotShipped)).run())
        .isLeft()
        .hasLeft(OrderError.alreadyShipped(SHIPPED));
  }

  @Test
  @DisplayName("checkpoint 11: the delivery charge in euros, at the live rate or the stored one")
  void deliveryAtTheLiveRateOrTheStoredOne() {
    Order order = order(PLACED, OrderStatus.NEW);

    assertThatTry(deliveryInEuros(StubRates.live(), StubCourier.quoting(), order).runSafe())
        .isSuccess()
        .hasValue(new BigDecimal("4.10"));
    assertThatTry(deliveryInEuros(StubRates.down(), StubCourier.quoting(), order).runSafe())
        .isSuccess()
        .hasValue(new BigDecimal("4.03"));
    assertThatTry(deliveryInEuros(StubRates.live(), StubCourier.down(), order).runSafe())
        .isFailure()
        .hasExceptionOfType(IOException.class);
  }

  @Test
  @DisplayName("checkpoint 11: the rate service and the courier are asked at the same time")
  void rateAndCourierAreAskedAtOnce() {
    CountDownLatch bothStarted = new CountDownLatch(2);
    Rates rates =
        () -> {
          awaitTheOther(bothStarted);
          return new BigDecimal("1.17");
        };
    Courier courier =
        order -> {
          awaitTheOther(bothStarted);
          return new BigDecimal("3.50");
        };

    // Run one after the other, the first call would wait for a second that never came
    assertThatTry(deliveryInEuros(rates, courier, order(PLACED, OrderStatus.NEW)).runSafe())
        .isSuccess()
        .hasValue(new BigDecimal("4.10"));
  }

  @Test
  @DisplayName("checkpoint 11: ForPath.par is the same join")
  void aComprehensionIsTheSameJoin() {
    Order order = order(PLACED, OrderStatus.NEW);
    VTaskPath<BigDecimal> rate = Path.vtask(StubRates.live()::toEuros);
    VTaskPath<BigDecimal> quote = Path.vtask(() -> StubCourier.quoting().quote(order));

    assertThatTry(
            ForPath.par(rate, quote)
                .yield((euros, delivery) -> delivery.multiply(euros).setScale(2, HALF_UP))
                .runSafe())
        .isEqualTo(deliveryInEuros(StubRates.live(), StubCourier.quoting(), order).runSafe());
  }

  @Test
  @DisplayName("checkpoint 11: handleError after the join would hide the courier's failure too")
  void aFallbackAfterTheJoinHidesTheCourier() {
    Order order = order(PLACED, OrderStatus.NEW);
    VTaskPath<BigDecimal> rate = Path.vtask(StubRates.live()::toEuros);
    VTaskPath<BigDecimal> quote = Path.vtask(() -> StubCourier.down().quote(order));

    assertThatTry(
            rate.parZipWith(quote, BigDecimal::multiply)
                .handleError(thrown -> SelfCheckBook.STORED_RATE)
                .runSafe())
        .isSuccess()
        .hasValue(SelfCheckBook.STORED_RATE);
  }

  @Test
  @DisplayName(
      "checkpoint 12: a gateway that does not answer in time is a typed PaymentUnavailable")
  void aTimeLimitLandsAsATypedError() {
    Order order = order(PLACED, OrderStatus.NEW);
    StubGateway stalled = StubGateway.stalled(new CountDownLatch(1));

    assertThatEither(chargeWithin(stalled, order, AMOUNT, Duration.ofMillis(20)).unsafeRun())
        .isLeft()
        .hasLeft(CheckoutError.paymentUnavailable(PLACED));
    assertThat(stalled.charges()).isEqualTo(1);
  }

  @Test
  @DisplayName("checkpoint 12: a declined card and a charge that goes through are as they were")
  void theOtherAnswersAreUnchanged() {
    Order order = order(PLACED, OrderStatus.NEW);
    Duration limit = Duration.ofSeconds(5);

    assertThatEither(
            chargeWithin(StubGateway.declining("insufficient_funds"), order, AMOUNT, limit)
                .unsafeRun())
        .isLeft()
        .hasLeft(CheckoutError.paymentDeclined(PLACED, "insufficient_funds"));
    assertThatEither(chargeWithin(StubGateway.accepting(), order, AMOUNT, limit).unsafeRun())
        .isRight()
        .hasRight(new PaymentReceipt(PLACED, AMOUNT, "ch_00000000"));
  }

  private static void awaitTheOther(CountDownLatch bothStarted) {
    bothStarted.countDown();
    try {
      if (!bothStarted.await(5, TimeUnit.SECONDS)) {
        throw new IllegalStateException("the other call never started");
      }
    } catch (InterruptedException interrupted) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException("interrupted while waiting for the other call", interrupted);
    }
  }
}
