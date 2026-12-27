// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.tutorial.solutions.effect;

import static org.assertj.core.api.Assertions.assertThat;
import static org.higherkindedj.hkt.assertions.EitherAssert.assertThatEither;
import static org.higherkindedj.hkt.assertions.MaybeAssert.assertThatMaybe;
import static org.higherkindedj.hkt.assertions.TryAssert.assertThatTry;
import static org.higherkindedj.hkt.assertions.ValidatedAssert.assertThatValidated;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.util.Currency;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.BrokenBarrierException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiFunction;
import java.util.function.Function;
import org.higherkindedj.example.book.effect.Courier;
import org.higherkindedj.example.book.effect.GatewayDeclined;
import org.higherkindedj.example.book.effect.InMemoryJpaOrders;
import org.higherkindedj.example.book.effect.JpaOrders;
import org.higherkindedj.example.book.effect.PaymentGateway;
import org.higherkindedj.example.book.effect.PaymentReceipt;
import org.higherkindedj.example.book.effect.Rates;
import org.higherkindedj.example.book.effect.StubGateway;
import org.higherkindedj.example.book.foundations.CheckoutError;
import org.higherkindedj.example.book.foundations.OrderError;
import org.higherkindedj.example.book.optics.cast.Customer;
import org.higherkindedj.example.book.optics.cast.EmailAddress;
import org.higherkindedj.example.book.optics.cast.LineItem;
import org.higherkindedj.example.book.optics.cast.Order;
import org.higherkindedj.example.book.optics.cast.OrderFocus;
import org.higherkindedj.example.book.optics.cast.OrderStatus;
import org.higherkindedj.hkt.effect.EitherPath;
import org.higherkindedj.hkt.effect.MaybePath;
import org.higherkindedj.hkt.effect.OptionalPath;
import org.higherkindedj.hkt.effect.Path;
import org.higherkindedj.hkt.effect.VResultPath;
import org.higherkindedj.hkt.effect.VTaskPath;
import org.higherkindedj.hkt.effect.ValidationPath;
import org.higherkindedj.hkt.expression.ForPath;
import org.higherkindedj.hkt.nonemptylist.NonEmptyList;
import org.higherkindedj.hkt.validated.FieldError;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/** Solution for Tutorial 02: Effect Path Advanced — teaching-solution format. */
@DisplayName("Tutorial 02 Solution: Effect Path Advanced")
public class Tutorial02_EffectPathAdvanced_Solution {

  // The order service this journey works on, with one order that is new and one that has shipped.

  private static final UUID PLACED = UUID.fromString("00000000-0000-0000-0000-000000000001");
  private static final UUID SHIPPED = UUID.fromString("00000000-0000-0000-0000-000000000002");
  private static final UUID UNKNOWN = UUID.fromString("00000000-0000-0000-0000-000000000009");

  private final JpaOrders orders =
      InMemoryJpaOrders.of(order(PLACED, OrderStatus.NEW), order(SHIPPED, OrderStatus.SHIPPED));

  /** Takes every charge, and counts them. */
  private final StubGateway gateway = StubGateway.accepting();

  /** Ada's order for one lamp, at 40.00. */
  private static Order order(UUID id, OrderStatus status) {
    return new Order(
        id,
        new Customer("Ada", new EmailAddress("ada@example.com")),
        List.of(new LineItem("LAMP", 1, new BigDecimal("40.00"))),
        Instant.parse("2026-10-01T09:00:00Z"),
        Currency.getInstance("GBP"),
        status);
  }

  /** The price of the order's lines, added up. */
  private static BigDecimal total(Order order) {
    return order.lines().stream()
        .map(line -> line.price().multiply(BigDecimal.valueOf(line.quantity())))
        .reduce(BigDecimal.ZERO, BigDecimal::add);
  }

  /** An order that exists and has not shipped, as Tutorial 01 finds one. */
  private EitherPath<OrderError, Order> open(UUID id) {
    return Path.maybe(orders.findById(id))
        .toEitherPath(OrderError.notFound(id))
        .via(
            order ->
                order.status() == OrderStatus.SHIPPED
                    ? Path.left(OrderError.alreadyShipped(order.id()))
                    : Path.right(order));
  }

  /** Charges the amount for the order, with a refusal as the service's own error. */
  private static EitherPath<OrderError, PaymentReceipt> charge(
      PaymentGateway gateway, Order order, BigDecimal amount) {
    return Path.either(gateway.charge(order, amount))
        .mapError(refusal -> CheckoutError.paymentDeclined(order.id(), refusal.code()));
  }

  /** The order's total and its delivery, in euros to the cent. */
  private static BigDecimal inEuros(Order order, BigDecimal delivery, BigDecimal rate) {
    return total(order).add(delivery).multiply(rate).setScale(2, RoundingMode.HALF_UP);
  }

  /** Waits for the other service to be asked too, and gives up after five seconds. */
  private static void meet(CyclicBarrier bothAsked) throws IOException {
    try {
      bothAsked.await(5, TimeUnit.SECONDS);
    } catch (InterruptedException interrupted) {
      Thread.currentThread().interrupt();
      throw new IOException("interrupted", interrupted);
    } catch (BrokenBarrierException | TimeoutException alone) {
      throw new IOException("the other service was not asked at the same time", alone);
    }
  }

  // ─── Exercise 1 ────────────────────────────────────────────────────────────────

  /**
   * Why this is idiomatic: the checks do not depend on each other, so nothing is gained by stopping
   * at the first. Each fault carries the name of its field, which is what a form needs to show it.
   *
   * <p>Alternative: {@code checkName.apply(name).zipWithAccum(checkEmail.apply(email),
   * Customer::new)}. It keeps both faults too, without the field names.
   *
   * <p>Common wrong attempt: chaining the checks with {@code via}. A {@code via} needs the value
   * before it, so it cannot run after a failure, and the second fault is lost.
   */
  @Test
  @DisplayName("Exercise 1: ValidationPath reports every fault in a request")
  void exercise1_validationPath() {
    Function<String, ValidationPath<NonEmptyList<FieldError>, String>> checkName =
        name ->
            name.isBlank() ? Path.invalidNel(FieldError.of("is required")) : Path.validNel(name);

    Function<String, ValidationPath<NonEmptyList<FieldError>, EmailAddress>> checkEmail =
        email ->
            email.contains("@")
                ? Path.validNel(new EmailAddress(email))
                : Path.invalidNel(FieldError.of("is not an email address"));
    BiFunction<String, String, ValidationPath<NonEmptyList<FieldError>, Customer>> checkCustomer =
        (name, email) ->
            Path.fields()
                .field("name", checkName.apply(name))
                .field("email", checkEmail.apply(email))
                .apply(Customer::new);

    assertThatValidated(checkCustomer.apply("Ada", "ada@example.com").run())
        .hasValue(new Customer("Ada", new EmailAddress("ada@example.com")));

    ValidationPath<NonEmptyList<FieldError>, Customer> refused =
        checkCustomer.apply(" ", "ada.example.com");
    assertThatValidated(refused.run())
        .hasFieldErrors("name: is required", "email: is not an email address");
    EitherPath<OrderError, Customer> joined =
        refused.toEitherPath().mapError(faults -> CheckoutError.rejected(PLACED, faults));

    assertThatEither(joined.run())
        .hasLeftSatisfying(
            error ->
                assertThat(error)
                    .isInstanceOfSatisfying(
                        CheckoutError.Rejected.class,
                        rejected -> assertThat(rejected.faults().size()).isEqualTo(2)));
  }

  // ─── Exercise 2 ────────────────────────────────────────────────────────────────

  /**
   * Why this is idiomatic: both values are in scope in {@code yield}, each with a name, and no
   * lambda sits inside another.
   *
   * <p>Alternative: {@code open(id).via(order -> charge(...).map(receipt -> ...))}. It does the
   * same, one level deeper for each value that has to be kept.
   *
   * <p>Common wrong attempt: two {@code via} calls in a row. The second is given the receipt alone,
   * and the order it needs is out of scope.
   */
  @Test
  @DisplayName("Exercise 2: ForPath binds steps as named locals")
  void exercise2_forPathBasics() {
    Function<UUID, EitherPath<OrderError, String>> notice =
        id ->
            ForPath.from(open(id))
                .from(order -> charge(gateway, order, total(order)))
                .yield((order, receipt) -> order.customer().name() + " paid " + receipt.amount());

    assertThatEither(notice.apply(PLACED).run()).hasRight("Ada paid 40.00");
    assertThat(gateway.charges()).isEqualTo(1);

    // An order that has shipped stops the comprehension, and is not charged.
    assertThatEither(notice.apply(SHIPPED).run()).hasLeft(OrderError.alreadyShipped(SHIPPED));
    assertThat(gateway.charges()).isEqualTo(1);
  }

  // ─── Exercise 3 ────────────────────────────────────────────────────────────────

  /**
   * Why this is idiomatic: the amount is worked out once and has a name, so the charge and the
   * confirmation cannot disagree.
   *
   * <p>Alternative: call {@code total(order)} in both places. It is safe only while the total is
   * cheap, and depends on nothing that changes.
   *
   * <p>Common wrong attempt: {@code .from(order -> Path.right(total(order)))}. It works, and tells
   * the reader to look for a failure that cannot happen.
   */
  @Test
  @DisplayName("Exercise 3: let binds a plain value, and later steps read a tuple")
  void exercise3_forPathWithLet() {
    record Confirmation(String customer, BigDecimal amount, String reference) {}
    Function<PaymentGateway, EitherPath<OrderError, Confirmation>> pay =
        paidThrough ->
            ForPath.from(open(PLACED))
                .let(order -> total(order))
                .from(bound -> charge(paidThrough, bound._1(), bound._2()))
                .yield(
                    (order, amount, receipt) ->
                        new Confirmation(order.customer().name(), amount, receipt.reference()));

    assertThatEither(pay.apply(gateway).run())
        .hasRight(new Confirmation("Ada", new BigDecimal("40.00"), "ch_00000000"));

    // A card that is declined ends it with the service's error.
    assertThatEither(pay.apply(StubGateway.declining("insufficient_funds")).run())
        .hasLeft(CheckoutError.paymentDeclined(PLACED, "insufficient_funds"));
  }

  // ─── Exercise 4 ────────────────────────────────────────────────────────────────

  /**
   * Why this is idiomatic: neither call needs the other's answer, and {@code parZipWith} says so.
   * The order waits for the slower of the two, and not for one after the other.
   *
   * <p>Alternative: {@code zipWith}, which does the same on a {@code VTaskPath}, though not on an
   * {@code IOPath}, and {@code ForPath.par(rate, quote)}, which reads better once later steps need
   * both answers by name.
   *
   * <p>Common wrong attempt: {@code rate.via(euros -> quote.map(...))}. It asks the courier only
   * once the rate has arrived, so the order waits for both answers in turn.
   */
  @Test
  @DisplayName("Exercise 4: VTaskPath asks two services at once")
  void exercise4_vtaskPath() {
    Order lamp = order(PLACED, OrderStatus.NEW);
    CyclicBarrier bothAsked = new CyclicBarrier(2);
    Rates rates =
        () -> {
          meet(bothAsked);
          return new BigDecimal("1.17");
        };
    Courier courier =
        order -> {
          meet(bothAsked);
          return new BigDecimal("3.50");
        };
    VTaskPath<BigDecimal> rate = Path.vtask(rates::toEuros);
    VTaskPath<BigDecimal> quote = Path.vtask(() -> courier.quote(lamp));
    VTaskPath<BigDecimal> price =
        rate.parZipWith(quote, (euros, delivery) -> inEuros(lamp, delivery, euros));

    assertThatTry(price.runSafe()).hasValue(new BigDecimal("50.90"));

    VTaskPath<BigDecimal> unreachable = Path.vtaskFail(new IOException("rates unreachable"));
    BigDecimal storedRate = new BigDecimal("1.15");
    VTaskPath<BigDecimal> guarded = unreachable.handleError(thrown -> storedRate);

    assertThatTry(guarded.runSafe()).hasValue(storedRate);
  }

  // ─── Exercise 5 ────────────────────────────────────────────────────────────────

  /**
   * Why this is idiomatic: a refusal and a time limit are both {@code OrderError} values, so the
   * caller handles one type. Building the path charges nothing.
   *
   * <p>Alternative: {@code Path.vresultDefer(() -> charge(paidThrough, lamp, total(lamp)).run())},
   * with the method {@code charge} from the top of this class, which translates the refusal
   * already.
   *
   * <p>Common wrong attempt: {@code Path.vresultEither(gateway.charge(...))}. The gateway is called
   * while the path is being built, so the card is charged even if the path is never run.
   */
  @Test
  @Timeout(5)
  @DisplayName("Exercise 5: VResultPath charges a card, with a time limit")
  void exercise5_vresultPath() {
    Order lamp = order(PLACED, OrderStatus.NEW);
    Function<PaymentGateway, VResultPath<OrderError, PaymentReceipt>> chargeThrough =
        paidThrough ->
            Path.vresultDefer(() -> paidThrough.charge(lamp, total(lamp)))
                .mapError(refusal -> CheckoutError.paymentDeclined(lamp.id(), refusal.code()));

    // Building the path charged nothing.
    VResultPath<OrderError, PaymentReceipt> charge = chargeThrough.apply(gateway);
    assertThat(gateway.charges()).isZero();

    assertThatEither(charge.unsafeRun())
        .hasRightSatisfying(receipt -> assertThat(receipt.reference()).isEqualTo("ch_00000000"));
    assertThat(gateway.charges()).isEqualTo(1);

    // A card that is declined becomes the service's error.
    assertThatEither(chargeThrough.apply(StubGateway.declining("insufficient_funds")).unsafeRun())
        .hasLeft(CheckoutError.paymentDeclined(PLACED, "insufficient_funds"));

    // A gateway that never answers.
    VResultPath<OrderError, PaymentReceipt> slow =
        chargeThrough.apply(StubGateway.stalled(new CountDownLatch(1)));
    Duration limit = Duration.ofMillis(50);
    VResultPath<OrderError, PaymentReceipt> guarded =
        slow.withTimeout(limit, () -> CheckoutError.paymentUnavailable(lamp.id()));

    assertThatEither(guarded.unsafeRun()).hasLeft(CheckoutError.paymentUnavailable(PLACED));
  }

  // ─── Exercise 6 ────────────────────────────────────────────────────────────────

  /**
   * Why this is idiomatic: the wrapper adds nothing but the path, so it is safe to generate, and
   * there is nothing in it to test.
   *
   * <p>Alternative: {@code Path.maybe(orders.findById(id))} gives a {@code MaybePath}. The bridge
   * chooses {@code OptionalPath}, since it goes by the return type.
   *
   * <p>Common wrong attempt: calling the service first, as in {@code Optional<Order> found =
   * orders.findById(PLACED)}, and wrapping {@code found} in the lambda. The lambda then gives the
   * same order for every id.
   */
  @Test
  @DisplayName("Exercise 6: @GeneratePathBridge — wrap a service method by hand")
  void exercise6_generatePathBridgePattern() {
    Function<UUID, OptionalPath<Order>> findByIdPath = id -> Path.optional(orders.findById(id));

    OptionalPath<String> customer =
        findByIdPath.apply(PLACED).map(order -> order.customer().name());
    assertThat(customer.run()).contains("Ada");

    assertThat(findByIdPath.apply(UNKNOWN).run()).isEmpty();

    // Sanity: a method that returns an Either is wrapped in the same way.
    BiFunction<Order, BigDecimal, EitherPath<GatewayDeclined, PaymentReceipt>> chargePath =
        (order, amount) -> Path.either(gateway.charge(order, amount));
    assertThatEither(
            chargePath
                .apply(order(PLACED, OrderStatus.NEW), new BigDecimal("40.00"))
                .map(PaymentReceipt::reference)
                .run())
        .hasRight("ch_00000000");
  }

  // ─── Exercise 7 ────────────────────────────────────────────────────────────────

  /**
   * Why this is idiomatic: the path to the field is one value, and the compiler checks each name in
   * it. An error passes through {@code focus}, as it does through {@code map}.
   *
   * <p>Alternative: {@code .map(order -> order.customer().email().value())}. For reading alone it
   * does the same, and needs no generated class. A {@code FocusPath} is a value, so the same one
   * can also write the field.
   *
   * <p>Common wrong attempt: {@code .map(OrderFocus.customer())}. A {@code FocusPath} is not a
   * function, so the compiler refuses it.
   */
  @Test
  @DisplayName("Exercise 7: focus narrows an Effect Path into a nested field")
  void exercise7_focusEffectIntegration() {
    Function<EitherPath<OrderError, Order>, EitherPath<OrderError, String>> emailOf =
        stored -> stored.focus(OrderFocus.customer().email().value());

    assertThatEither(emailOf.apply(open(PLACED)).run()).hasRight("ada@example.com");

    // focus leaves an error as it was.
    assertThatEither(emailOf.apply(open(UNKNOWN)).run()).hasLeft(OrderError.notFound(UNKNOWN));

    // ForPath can focus too, and keeps the values before it.
    MaybePath<String> summary =
        ForPath.from(Path.maybe(orders.findById(PLACED)))
            .focus(OrderFocus.status())
            .yield((order, status) -> order.customer().name() + "'s order is " + status);
    assertThatMaybe(summary.run()).hasValue("Ada's order is NEW");
  }

  // ─── Diagnostic ────────────────────────────────────────────────────────────────

  /**
   * Why this is idiomatic: the workflow is a value until the edge of the program runs it, so the
   * caller decides when the work happens, and how often.
   *
   * <p>Alternative: a test may call {@code unsafeRun()} several times, once for each case. Each
   * call does the whole of the work again.
   *
   * <p>Common wrong attempt: {@code Path.vresultEither(search.unsafeRun()).via(...)}. It passes
   * every check on the value. Only the count of lookups shows that the search ran too soon.
   */
  @Test
  @DisplayName("Diagnostic: build the whole workflow first, then run once at the boundary")
  void diagnostic_runOnlyAtTheBoundary() {
    AtomicInteger lookups = new AtomicInteger();
    VResultPath<OrderError, Order> search =
        Path.vresultDefer(
            () -> {
              lookups.incrementAndGet();
              return open(PLACED).run();
            });
    Function<Order, VResultPath<OrderError, PaymentReceipt>> chargeLater =
        order -> Path.vresultDefer(() -> charge(gateway, order, total(order)).run());

    // Wrong: the search has run, and nobody has run `early`.
    VResultPath<OrderError, PaymentReceipt> early =
        Path.vresultEither(search.unsafeRun()).via(chargeLater);
    assertThat(lookups).hasValue(1);
    lookups.set(0);
    VResultPath<OrderError, String> workflow =
        search.via(chargeLater).map(PaymentReceipt::reference);

    assertThat(lookups).as("lookups before the workflow is run").hasValue(0);

    assertThatEither(workflow.unsafeRun()).hasRight("ch_00000000");
    assertThat(lookups).as("lookups after one run").hasValue(1);
    assertThat(gateway.charges()).as("charges after one run").isEqualTo(1);
  }
}
