// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.example.book.effect.capstone;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.higherkindedj.example.book.effect.capstone.PlacingAnOrderBook.PAID;
import static org.higherkindedj.example.book.effect.capstone.PlacingAnOrderBook.PLACED;
import static org.higherkindedj.example.book.effect.capstone.PlacingAnOrderBook.SHIPPED;
import static org.higherkindedj.example.book.effect.capstone.PlacingAnOrderBook.UNKNOWN;
import static org.higherkindedj.example.book.effect.capstone.PlacingAnOrderBook.bad;
import static org.higherkindedj.example.book.effect.capstone.PlacingAnOrderBook.good;
import static org.higherkindedj.hkt.assertions.EitherAssert.assertThatEither;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.AbstractList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.higherkindedj.example.book.effect.Courier;
import org.higherkindedj.example.book.effect.JpaOrders;
import org.higherkindedj.example.book.effect.Notifier;
import org.higherkindedj.example.book.effect.PaymentGateway;
import org.higherkindedj.example.book.effect.PaymentReceipt;
import org.higherkindedj.example.book.effect.RailTrace;
import org.higherkindedj.example.book.effect.Rates;
import org.higherkindedj.example.book.effect.StubCourier;
import org.higherkindedj.example.book.effect.StubGateway;
import org.higherkindedj.example.book.effect.StubNotifier;
import org.higherkindedj.example.book.effect.StubRates;
import org.higherkindedj.example.book.effect.capstone.OrderService.Placed;
import org.higherkindedj.example.book.effect.capstone.OrderService.Priced;
import org.higherkindedj.example.book.effect.validation.ValidationPathBook.LineRequest;
import org.higherkindedj.example.book.effect.validation.ValidationPathBook.OrderRequest;
import org.higherkindedj.example.book.foundations.CheckoutError;
import org.higherkindedj.example.book.foundations.OrderError;
import org.higherkindedj.example.book.optics.cast.Customer;
import org.higherkindedj.example.book.optics.cast.EmailAddress;
import org.higherkindedj.example.book.optics.cast.Order;
import org.higherkindedj.example.book.optics.cast.OrderStatus;
import org.higherkindedj.hkt.effect.VResultPath;
import org.higherkindedj.hkt.either.Either;
import org.higherkindedj.hkt.resilience.CircuitBreaker;
import org.higherkindedj.hkt.resilience.CircuitBreakerConfig;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/** Holds what the capstone's order service does for each order, and what it leaves undone. */
@DisplayName("Placing an order: six steps in one method")
@Timeout(value = 20, unit = TimeUnit.SECONDS)
class OrderServiceTest {

  private static final Placed PLACED_ORDER =
      new Placed(
          PLACED, "Ada", new BigDecimal("43.50"), new BigDecimal("50.90"), "ch_00000000", true);

  /** The roles one test's service calls, each counting what it was asked. */
  private static final class Desk {
    final CountingOrders orders = new CountingOrders(PlacingAnOrderBook.orders());
    Rates rates = StubRates.live();
    Courier courier = StubCourier.quoting();
    PaymentGateway gateway = StubGateway.accepting();
    Notifier notifier = StubNotifier.sending();
    CircuitBreaker breaker = CircuitBreaker.withDefaults();
    Duration limit = Duration.ofSeconds(5);

    OrderService service() {
      return new OrderService(orders, rates, courier, gateway, notifier, breaker, limit);
    }

    OrderService traced(RailTrace trace) {
      return new TracedOrderService(this, trace);
    }

    OrderStatus statusOf(UUID id) {
      return orders.delegate.findById(id).orElseThrow().status();
    }
  }

  private static final class CountingOrders implements JpaOrders {
    final JpaOrders delegate;
    final AtomicInteger searches = new AtomicInteger();
    final AtomicInteger saves = new AtomicInteger();

    CountingOrders(JpaOrders delegate) {
      this.delegate = delegate;
    }

    @Override
    public Optional<Order> findById(UUID id) {
      searches.incrementAndGet();
      return delegate.findById(id);
    }

    @Override
    public Order save(Order order) {
      saves.incrementAndGet();
      return delegate.save(order);
    }
  }

  /** What a gateway was asked to take. */
  private record Charge(UUID orderId, BigDecimal amount) {}

  /** What a notifier was asked to send. */
  private record Notice(EmailAddress to, PaymentReceipt receipt) {}

  /**
   * The service itself, with each step's path named on a trace as the step is reached. {@code
   * place} is not overridden, so the railway a test draws is the one the real method runs.
   */
  private static final class TracedOrderService extends OrderService {
    private final RailTrace trace;

    TracedOrderService(Desk desk, RailTrace trace) {
      super(
          desk.orders,
          desk.rates,
          desk.courier,
          desk.gateway,
          desk.notifier,
          desk.breaker,
          desk.limit);
      this.trace = trace.expecting("validate", "find", "price", "pay", "save", "notify");
    }

    @Override
    VResultPath<OrderError, Customer> accepted(UUID id, OrderRequest request) {
      return trace.observe("validate", super.accepted(id, request));
    }

    @Override
    VResultPath<OrderError, Order> payable(UUID id) {
      return trace.observe("find", super.payable(id));
    }

    @Override
    VResultPath<OrderError, Priced> priced(Order order) {
      return trace.observe("price", super.priced(order));
    }

    @Override
    VResultPath<OrderError, PaymentReceipt> charged(Order order, Priced price) {
      return trace.observe("pay", super.charged(order, price));
    }

    @Override
    VResultPath<OrderError, Order> saved(Order order) {
      return trace.observe("save", super.saved(order));
    }

    @Override
    VResultPath<OrderError, Boolean> notified(Customer customer, PaymentReceipt receipt) {
      return trace.observe("notify", super.notified(customer, receipt));
    }
  }

  @Test
  @DisplayName(
      "a good request for a new order is charged once, saved as paid, and its customer told")
  void placesAnOrder() {
    Desk desk = new Desk();
    List<Charge> charges = new CopyOnWriteArrayList<>();
    List<Notice> notices = new CopyOnWriteArrayList<>();
    desk.gateway =
        (order, amount) -> {
          charges.add(new Charge(order.id(), amount));
          return StubGateway.accepting().charge(order, amount);
        };
    desk.notifier = (to, receipt) -> notices.add(new Notice(to, receipt));

    assertThatEither(desk.service().place(PLACED, good()).unsafeRun())
        .isRight()
        .hasRight(PLACED_ORDER);
    assertThat(desk.orders.searches).hasValue(1);
    // The gateway took the price, goods and delivery, and the customer was sent its receipt
    BigDecimal price = new BigDecimal("43.50");
    assertThat(charges).containsExactly(new Charge(PLACED, price));
    assertThat(desk.statusOf(PLACED)).isEqualTo(OrderStatus.PAID);
    assertThat(notices)
        .containsExactly(
            new Notice(
                new EmailAddress("ada@example.com"),
                new PaymentReceipt(PLACED, price, "ch_00000000")));
  }

  @Test
  @DisplayName("nothing is done until the path is run")
  void nothingHappensUntilRun() {
    // ANCHOR: waits
    Desk desk = new Desk();
    StubGateway gateway = StubGateway.accepting();
    desk.gateway = gateway;

    VResultPath<OrderError, Placed> later = desk.service().place(PLACED, good());

    assertThat(desk.orders.searches).hasValue(0);
    assertThat(gateway.charges()).isZero();
    // ANCHOR_END: waits
  }

  @Test
  @DisplayName("the request has been checked by the time place returns")
  void theRequestIsCheckedWhenPlaceIsCalled() {
    AtomicInteger reads = new AtomicInteger();
    List<LineRequest> counted =
        new AbstractList<>() {
          @Override
          public LineRequest get(int index) {
            reads.incrementAndGet();
            return new LineRequest("LAMP", 1);
          }

          @Override
          public int size() {
            return 1;
          }
        };

    VResultPath<OrderError, Placed> later =
        new Desk().service().place(PLACED, new OrderRequest("Ada", "ada@example.com", counted));

    // Read before any run method is called
    assertThat(reads).hasPositiveValue();
    assertThatEither(later.unsafeRun()).isRight();
  }

  @Test
  @DisplayName("checkpoint: a refused request carries every fault, and no service is called")
  void aRefusedRequestCallsNothing() {
    // ANCHOR: refused
    Desk desk = new Desk();
    StubGateway gateway = StubGateway.accepting();
    StubNotifier notifier = StubNotifier.sending();
    desk.gateway = gateway;
    desk.notifier = notifier;

    Either<OrderError, Placed> refused = desk.service().place(PLACED, bad()).unsafeRun();

    assertThat(refused.getLeft()).isInstanceOf(CheckoutError.Rejected.class);
    assertThat(((CheckoutError.Rejected) refused.getLeft()).faults().toJavaList()).hasSize(3);
    assertThat(desk.orders.searches).hasValue(0);
    assertThat(gateway.charges()).isZero();
    assertThat(desk.orders.saves).hasValue(0);
    assertThat(notifier.asked()).isZero();
    // ANCHOR_END: refused
  }

  @Test
  @DisplayName("an unknown, a shipped and a paid order are each refused: no charge, save or notice")
  void refusesAnOrderThatCannotBePaidFor() {
    Desk desk = new Desk();
    StubGateway gateway = StubGateway.accepting();
    StubNotifier notifier = StubNotifier.sending();
    desk.gateway = gateway;
    desk.notifier = notifier;
    OrderService service = desk.service();

    assertThatEither(service.place(UNKNOWN, good()).unsafeRun())
        .isLeft()
        .hasLeft(OrderError.notFound(UNKNOWN));
    assertThatEither(service.place(SHIPPED, good()).unsafeRun())
        .isLeft()
        .hasLeft(OrderError.alreadyShipped(SHIPPED));
    assertThatEither(service.place(PAID, good()).unsafeRun())
        .isLeft()
        .hasLeft(CheckoutError.alreadyPaid(PAID));
    assertThat(desk.orders.searches).hasValue(3);
    assertThat(gateway.charges()).isZero();
    assertThat(desk.orders.saves).hasValue(0);
    assertThat(notifier.asked()).isZero();
  }

  @Test
  @DisplayName("placing an order that was saved as paid charges nothing: it is AlreadyPaid")
  void aSecondPlacingIsNotChargedAgain() {
    Desk desk = new Desk();
    StubGateway gateway = StubGateway.accepting();
    desk.gateway = gateway;
    OrderService service = desk.service();

    assertThatEither(service.place(PLACED, good()).unsafeRun()).isRight();
    assertThatEither(service.place(PLACED, good()).unsafeRun())
        .isLeft()
        .hasLeft(CheckoutError.alreadyPaid(PLACED));
    assertThat(gateway.charges()).isEqualTo(1);
  }

  @Test
  @DisplayName("a declined charge was asked for once, leaves the order new, and tells no one")
  void aDeclinedChargeSavesNothing() {
    Desk desk = new Desk();
    StubGateway declining = StubGateway.declining("insufficient_funds");
    StubNotifier notifier = StubNotifier.sending();
    desk.gateway = declining;
    desk.notifier = notifier;

    assertThatEither(desk.service().place(PLACED, good()).unsafeRun())
        .isLeft()
        .hasLeft(CheckoutError.paymentDeclined(PLACED, "insufficient_funds"));
    assertThat(desk.orders.searches).hasValue(1);
    assertThat(declining.charges()).isEqualTo(1);
    assertThat(desk.statusOf(PLACED)).isEqualTo(OrderStatus.NEW);
    assertThat(desk.orders.saves).hasValue(0);
    assertThat(notifier.asked()).isZero();
  }

  @Test
  @DisplayName("checkpoint: a gateway that does not answer is PaymentUnavailable after one charge")
  void aStalledGatewayIsUnavailableAfterOneCharge() {
    CountDownLatch never = new CountDownLatch(1);
    try {
      // ANCHOR: stalled
      Desk desk = new Desk();
      StubGateway stalled = StubGateway.stalled(never);
      StubNotifier notifier = StubNotifier.sending();
      desk.gateway = stalled;
      desk.notifier = notifier;
      desk.limit = Duration.ofMillis(50);

      Either<OrderError, Placed> outcome = desk.service().place(PLACED, good()).unsafeRun();

      assertThatEither(outcome).isLeft().hasLeft(CheckoutError.paymentUnavailable(PLACED));
      // The gateway was asked once, and may have taken the money: the order is not saved as paid
      assertThat(desk.orders.searches).hasValue(1);
      assertThat(stalled.charges()).isEqualTo(1);
      assertThat(desk.statusOf(PLACED)).isEqualTo(OrderStatus.NEW);
      assertThat(notifier.asked()).isZero();
      // ANCHOR_END: stalled
    } finally {
      never.countDown();
    }
  }

  @Test
  @DisplayName(
      "a charge that ignores the interrupt is waited for: no answer is given while it is running")
  void aChargeThatIgnoresTheInterruptIsWaitedFor() throws Exception {
    CountDownLatch interrupted = new CountDownLatch(1);
    CountDownLatch release = new CountDownLatch(1);
    Desk desk = new Desk();
    desk.limit = Duration.ofMillis(50);
    desk.gateway =
        (order, amount) -> {
          awaitIgnoringInterrupts(release, interrupted::countDown);
          return Either.right(new PaymentReceipt(order.id(), amount, "ch_late"));
        };

    CompletableFuture<Either<OrderError, Placed>> run =
        desk.service().place(PLACED, good()).runAsync();
    try {
      assertThat(interrupted.await(5, TimeUnit.SECONDS)).isTrue();
      // Past the limit, with the charge still running: a detached one would have answered by now
      assertThatThrownBy(() -> run.get(100, TimeUnit.MILLISECONDS))
          .isInstanceOf(TimeoutException.class);
    } finally {
      release.countDown();
    }

    // The money was taken late, and the caller is still told that it is not known
    assertThatEither(run.get(5, TimeUnit.SECONDS))
        .isLeft()
        .hasLeft(CheckoutError.paymentUnavailable(PLACED));
    assertThat(desk.statusOf(PLACED)).isEqualTo(OrderStatus.NEW);
  }

  @Test
  @DisplayName(
      "a save that throws before it writes, after the charge, throws from the run and leaves the"
          + " order new")
  void aSaveThatThrowsLeavesAChargedOrderUnpaid() {
    Desk desk = new Desk();
    StubGateway gateway = StubGateway.accepting();
    StubNotifier notifier = StubNotifier.sending();
    JpaOrders failing =
        new JpaOrders() {
          @Override
          public Optional<Order> findById(UUID id) {
            return desk.orders.findById(id);
          }

          @Override
          public Order save(Order order) {
            throw new IllegalStateException("database unreachable");
          }
        };
    OrderService service =
        new OrderService(
            failing,
            desk.rates,
            desk.courier,
            gateway,
            notifier,
            CircuitBreaker.withDefaults(),
            desk.limit);

    assertThatThrownBy(() -> service.place(PLACED, good()).unsafeRun())
        .isInstanceOf(IllegalStateException.class)
        .hasMessage("database unreachable");
    assertThat(gateway.charges()).isEqualTo(1);
    assertThat(desk.statusOf(PLACED)).isEqualTo(OrderStatus.NEW);
    assertThat(notifier.asked()).isZero();
  }

  @Test
  @DisplayName("a gateway that throws is not a typed refusal: the run throws, and nothing is saved")
  void aGatewayThatThrowsThrowsFromTheRun() {
    Desk desk = new Desk();
    desk.gateway =
        (order, amount) -> {
          throw new IllegalStateException("connection refused");
        };

    assertThatThrownBy(() -> desk.service().place(PLACED, good()).unsafeRun())
        .isInstanceOf(IllegalStateException.class)
        .hasMessage("connection refused");
    assertThat(desk.orders.saves).hasValue(0);
  }

  @Test
  @DisplayName(
      "a notifier that does not answer in time is notified=false, on a paid order, even one that"
          + " ignores the interrupt")
  void aStalledNoticeDoesNotHoldTheOrder() {
    CountDownLatch never = new CountDownLatch(1);
    try {
      Desk desk = new Desk();
      desk.limit = Duration.ofMillis(200);
      desk.notifier = (to, receipt) -> awaitIgnoringInterrupts(never);

      Either<OrderError, Placed> outcome = desk.service().place(PLACED, good()).unsafeRun();

      assertThat(outcome.getRight().notified()).isFalse();
      assertThat(desk.statusOf(PLACED)).isEqualTo(OrderStatus.PAID);
    } finally {
      never.countDown();
    }
  }

  @Test
  @DisplayName(
      "a rate service and a courier that ignore the interrupt are left behind at the limit, with"
          + " their fallbacks")
  void callsThatIgnoreTheInterruptDoNotHoldThePrice() {
    CountDownLatch never = new CountDownLatch(1);
    try {
      Desk desk = new Desk();
      desk.limit = Duration.ofMillis(50);
      desk.rates =
          () -> {
            awaitIgnoringInterrupts(never);
            return new BigDecimal("1.17");
          };
      desk.courier =
          order -> {
            awaitIgnoringInterrupts(never);
            return new BigDecimal("3.50");
          };

      Either<OrderError, Placed> outcome = desk.service().place(PLACED, good()).unsafeRun();

      // 40.00 of goods and the standard 4.99 delivery, at the stored rate of 1.15
      assertThat(outcome.getRight().amount()).isEqualTo(new BigDecimal("44.99"));
      assertThat(outcome.getRight().euros()).isEqualTo(new BigDecimal("51.74"));
    } finally {
      never.countDown();
    }
  }

  /** Waits as a call an interrupt cannot reach does: only the latch ends the wait. */
  private static void awaitIgnoringInterrupts(CountDownLatch latch) {
    awaitIgnoringInterrupts(latch, () -> {});
  }

  /** The same, running {@code onInterrupt} at each interrupt it ignores. */
  private static void awaitIgnoringInterrupts(CountDownLatch latch, Runnable onInterrupt) {
    boolean interrupted = false;
    while (latch.getCount() > 0) {
      try {
        latch.await();
      } catch (InterruptedException e) {
        interrupted = true;
        onInterrupt.run();
      }
    }
    if (interrupted) {
      Thread.currentThread().interrupt();
    }
  }

  @Test
  @DisplayName("a notice that cannot be sent does not fail a paid order")
  void aFailedNoticeDoesNotFailTheOrder() {
    // ANCHOR: notice
    Desk desk = new Desk();
    StubNotifier down = StubNotifier.down();
    desk.notifier = down;

    Either<OrderError, Placed> outcome = desk.service().place(PLACED, good()).unsafeRun();

    assertThat(outcome.getRight().notified()).isFalse();
    assertThat(down.asked()).isEqualTo(1);
    assertThat(desk.statusOf(PLACED)).isEqualTo(OrderStatus.PAID);
    // ANCHOR_END: notice
  }

  @Test
  @DisplayName("an open circuit is PaymentUnavailable too, and the gateway is not asked at all")
  void anOpenCircuitChargesNothing() {
    // ANCHOR: open
    Desk desk = new Desk();
    StubGateway gateway = StubGateway.accepting();
    StubNotifier notifier = StubNotifier.sending();
    desk.gateway = gateway;
    desk.notifier = notifier;
    desk.breaker.tripOpen();

    Either<OrderError, Placed> outcome = desk.service().place(PLACED, good()).unsafeRun();

    assertThatEither(outcome).isLeft().hasLeft(CheckoutError.paymentUnavailable(PLACED));
    assertThat(gateway.charges()).isZero();
    assertThat(desk.statusOf(PLACED)).isEqualTo(OrderStatus.NEW);
    assertThat(notifier.asked()).isZero();
    // ANCHOR_END: open
  }

  @Test
  @DisplayName(
      "a breaker whose callTimeout is shorter than the limit counts a slow charge and opens, and"
          + " the answer is still PaymentUnavailable")
  void aShorterCallTimeoutLetsASlowGatewayOpenTheCircuit() {
    CountDownLatch never = new CountDownLatch(1);
    try {
      Desk desk = new Desk();
      StubGateway slow = StubGateway.stalled(never);
      desk.gateway = slow;
      desk.breaker =
          CircuitBreaker.create(
              CircuitBreakerConfig.builder()
                  .failureThreshold(2)
                  .callTimeout(Duration.ofMillis(20))
                  .build());
      OrderService service = desk.service();

      for (int placing = 0; placing < 3; placing++) {
        assertThatEither(service.place(PLACED, good()).unsafeRun())
            .isLeft()
            .hasLeft(CheckoutError.paymentUnavailable(PLACED));
      }

      // The third was turned away: only the first two reached the gateway
      assertThat(desk.breaker.currentStatus()).isEqualTo(CircuitBreaker.Status.OPEN);
      assertThat(slow.charges()).isEqualTo(2);
    } finally {
      never.countDown();
    }
  }

  @Test
  @DisplayName("the notice goes to the address in the request, not the one on the stored order")
  void theNoticeGoesToTheRequestsAddress() {
    Desk desk = new Desk();
    AtomicReference<EmailAddress> told = new AtomicReference<>();
    desk.notifier = (to, receipt) -> told.set(to);
    OrderRequest request =
        new OrderRequest("Ada", "ada.lovelace@example.org", List.of(new LineRequest("LAMP", 1)));

    assertThatEither(desk.service().place(PLACED, request).unsafeRun()).isRight();

    assertThat(told).hasValue(new EmailAddress("ada.lovelace@example.org"));
  }

  @Test
  @DisplayName("a courier that does not answer in time leaves the standard delivery charge")
  void aStalledCourierLeavesTheStandardCharge() {
    CountDownLatch never = new CountDownLatch(1);
    try {
      Desk desk = new Desk();
      desk.courier =
          order -> {
            awaitQuietly(never);
            return new BigDecimal("3.50");
          };
      desk.limit = Duration.ofMillis(50);

      Either<OrderError, Placed> outcome = desk.service().place(PLACED, good()).unsafeRun();

      assertThat(outcome.getRight().amount()).isEqualTo(new BigDecimal("44.99"));
    } finally {
      never.countDown();
    }
  }

  @Test
  @DisplayName("a rate service that does not answer in time leaves the stored rate")
  void aStalledRateServiceLeavesTheStoredRate() {
    CountDownLatch never = new CountDownLatch(1);
    try {
      Desk desk = new Desk();
      desk.rates =
          () -> {
            awaitQuietly(never);
            return new BigDecimal("1.17");
          };
      desk.limit = Duration.ofMillis(50);

      Either<OrderError, Placed> outcome = desk.service().place(PLACED, good()).unsafeRun();

      assertThat(outcome.getRight().euros()).isEqualTo(new BigDecimal("50.03"));
    } finally {
      never.countDown();
    }
  }

  private static void awaitQuietly(CountDownLatch latch) throws IOException {
    try {
      latch.await();
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IOException("interrupted", e);
    }
  }

  @Test
  @DisplayName("a courier that cannot be reached leaves the standard delivery charge")
  void aCourierDownLeavesTheStandardCharge() {
    Desk desk = new Desk();
    desk.courier = StubCourier.down();

    Either<OrderError, Placed> outcome = desk.service().place(PLACED, good()).unsafeRun();

    assertThat(outcome.getRight().amount()).isEqualTo(new BigDecimal("44.99"));
    assertThat(outcome.getRight().euros()).isEqualTo(new BigDecimal("52.64"));
  }

  @Test
  @DisplayName("a rate service that cannot be reached leaves the stored rate")
  void ratesDownLeavesTheStoredRate() {
    Desk desk = new Desk();
    desk.rates = StubRates.down();

    Either<OrderError, Placed> outcome = desk.service().place(PLACED, good()).unsafeRun();

    assertThat(outcome.getRight().amount()).isEqualTo(new BigDecimal("43.50"));
    assertThat(outcome.getRight().euros()).isEqualTo(new BigDecimal("50.03"));
  }

  @Test
  @DisplayName("the rate service and the courier are asked at the same time")
  void asksTheRateAndTheCourierAtOnce() {
    CountDownLatch bothStarted = new CountDownLatch(2);
    Desk desk = new Desk();
    desk.rates =
        () -> {
          awaitTheOther(bothStarted);
          return new BigDecimal("1.17");
        };
    desk.courier =
        order -> {
          awaitTheOther(bothStarted);
          return new BigDecimal("3.50");
        };

    // Asked one after the other, the first would fall back, and the euros would differ
    assertThatEither(desk.service().place(PLACED, good()).unsafeRun())
        .isRight()
        .hasRight(PLACED_ORDER);
  }

  @Test
  @DisplayName("the page's first railway is the one a placed order draws through all six steps")
  void drawsAPlacedOrder() {
    RailTrace trace = RailTrace.start();

    new Desk().traced(trace).place(PLACED, good()).unsafeRun();

    assertThat(trace.html())
        .as(replaceWith("effect-capstone-placed.html.golden"), trace.html())
        .isEqualTo(golden("effect-capstone-placed.html.golden"));
  }

  @Test
  @DisplayName(
      "the page's second railway is the one a declined card draws: save and notify skipped")
  void drawsADeclinedCard() {
    RailTrace trace = RailTrace.start();
    Desk desk = new Desk();
    desk.gateway = StubGateway.declining("insufficient_funds");

    desk.traced(trace).place(PLACED, good()).unsafeRun();

    assertThat(trace.html())
        .as(replaceWith("effect-capstone-declined.html.golden"), trace.html())
        .isEqualTo(golden("effect-capstone-declined.html.golden"));
  }

  private static String replaceWith(String name) {
    return "the railway the capstone page includes; if the change is intended, replace"
        + " hkj-examples/src/test/resources/golden/"
        + name
        + " with:%n%s";
  }

  private static String golden(String name) {
    try (InputStream in = OrderServiceTest.class.getResourceAsStream("/golden/" + name)) {
      assertThat(in).as("golden file " + name).isNotNull();
      return new String(in.readAllBytes(), StandardCharsets.UTF_8);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  private static void awaitTheOther(CountDownLatch bothStarted) throws IOException {
    bothStarted.countDown();
    try {
      if (!bothStarted.await(2, TimeUnit.SECONDS)) {
        throw new IOException("the other service was never asked");
      }
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IOException(e);
    }
  }
}
