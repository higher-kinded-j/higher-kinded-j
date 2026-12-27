// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.tutorial.solutions.effect;

import static org.assertj.core.api.Assertions.assertThat;
import static org.higherkindedj.hkt.assertions.EitherAssert.assertThatEither;
import static org.higherkindedj.hkt.assertions.MaybeAssert.assertThatMaybe;
import static org.higherkindedj.hkt.assertions.TryAssert.assertThatTry;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Currency;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BiFunction;
import java.util.function.Function;
import org.higherkindedj.example.book.effect.GatewayDeclined;
import org.higherkindedj.example.book.effect.InMemoryJpaOrders;
import org.higherkindedj.example.book.effect.JpaOrders;
import org.higherkindedj.example.book.effect.PaymentReceipt;
import org.higherkindedj.example.book.effect.StubGateway;
import org.higherkindedj.example.book.foundations.CheckoutError;
import org.higherkindedj.example.book.foundations.OrderError;
import org.higherkindedj.example.book.optics.cast.Customer;
import org.higherkindedj.example.book.optics.cast.EmailAddress;
import org.higherkindedj.example.book.optics.cast.LineItem;
import org.higherkindedj.example.book.optics.cast.Order;
import org.higherkindedj.example.book.optics.cast.OrderStatus;
import org.higherkindedj.hkt.effect.EitherPath;
import org.higherkindedj.hkt.effect.IOPath;
import org.higherkindedj.hkt.effect.MaybePath;
import org.higherkindedj.hkt.effect.Path;
import org.higherkindedj.hkt.effect.TryPath;
import org.higherkindedj.hkt.either.Either;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Solution for Tutorial 01: Effect Path Basics — teaching-solution format. */
@DisplayName("Tutorial 01 Solution: Effect Path Basics")
public class Tutorial01_EffectPathBasics_Solution {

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

  /** A copy of the order, marked as paid. */
  private static Order paid(Order order) {
    return new Order(
        order.id(),
        order.customer(),
        order.lines(),
        order.placedAt(),
        order.currency(),
        OrderStatus.PAID);
  }

  /** The price of the order's lines, added up. */
  private static BigDecimal total(Order order) {
    return order.lines().stream()
        .map(line -> line.price().multiply(BigDecimal.valueOf(line.quantity())))
        .reduce(BigDecimal.ZERO, BigDecimal::add);
  }

  // ─── Exercise 1 ────────────────────────────────────────────────────────────────

  /**
   * Why this is idiomatic: each factory states what we know. {@code Path.just} says the value is
   * there, {@code Path.nothing} says it is not, and {@code Path.maybe} leaves the question to the
   * search.
   *
   * <p>Alternative: {@code Path.maybe(lamp)} also gives a Just, since the order is not {@code
   * null}. {@code Path.just} says more, and refuses a {@code null} at once instead of turning it
   * into Nothing.
   *
   * <p>Common wrong attempt: {@code Path.just(search)}. It compiles where the type is left out, and
   * gives a path of an {@code Optional}, which is never Nothing.
   */
  @Test
  @DisplayName("Exercise 1: build MaybePath with just / nothing / maybe")
  void exercise1_creatingMaybePath() {
    Order lamp = order(PLACED, OrderStatus.NEW);
    MaybePath<Order> present = Path.just(lamp);

    assertThatMaybe(present.run()).hasValue(lamp);
    MaybePath<Order> absent = Path.nothing();

    assertThatMaybe(absent.run()).isNothing();

    Optional<Order> search = orders.findById(PLACED);
    MaybePath<Order> found = Path.maybe(search);

    assertThatMaybe(found.run()).hasValue(lamp);

    // Sanity: getOrElse leaves the path, and needs a value to fall back to.
    assertThat(absent.getOrElse(lamp)).isEqualTo(lamp);
  }

  // ─── Exercise 2 ────────────────────────────────────────────────────────────────

  /**
   * Why this is idiomatic: {@code Path.right} and {@code Path.left} have the names {@code Either}
   * gives its two sides, so the code reads the same before and after we lift it.
   *
   * <p>Alternative: {@code Path.either(Either.right(lamp))} gives the same path. It earns its place
   * only when the {@code Either} already exists.
   *
   * <p>Common wrong attempt: writing the types out on every call, as in {@code Path.<OrderError,
   * Order>right(lamp)}. The declaration on the left already says them. They are needed at the head
   * of a chain, where there is no declaration to read them from.
   */
  @Test
  @DisplayName("Exercise 2: build EitherPath with right / left / either")
  void exercise2_creatingEitherPath() {
    Order lamp = order(PLACED, OrderStatus.NEW);
    EitherPath<OrderError, Order> accepted = Path.right(lamp);

    assertThatEither(accepted.run()).hasRight(lamp);
    EitherPath<OrderError, Order> refused = Path.left(OrderError.notFound(UNKNOWN));

    assertThatEither(refused.run()).hasLeft(OrderError.notFound(UNKNOWN));

    Either<GatewayDeclined, PaymentReceipt> answer = gateway.charge(lamp, total(lamp));
    EitherPath<GatewayDeclined, PaymentReceipt> charged = Path.either(answer);

    assertThatEither(charged.run())
        .hasRightSatisfying(receipt -> assertThat(receipt.amount()).isEqualByComparingTo("40.00"));
  }

  // ─── Exercise 3 ────────────────────────────────────────────────────────────────

  /**
   * Why this is idiomatic: {@code Path.tryOf} keeps the exception as a value, and {@code Path.io}
   * keeps the save as a description. Neither one makes the caller write a {@code try} or remember
   * an order of calls.
   *
   * <p>Alternative: {@code Path.tryPath(Try.attempt(...))} for a call that throws a checked
   * exception, since {@code Path.tryOf} takes a {@code Supplier}, which may not throw one.
   *
   * <p>Common wrong attempt: saving first and wrapping the result, as in {@code
   * Path.ioPure(orders.save(nowPaid))}. The order is stored before anything asks for it, and the
   * path has nothing left to defer.
   */
  @Test
  @DisplayName("Exercise 3: TryPath captures throw; IOPath defers a side effect")
  void exercise3_tryPathAndIOPath() {
    Function<String, TryPath<BigDecimal>> readPrice =
        text -> Path.tryOf(() -> new BigDecimal(text));

    assertThatTry(readPrice.apply("40.00").run()).hasValue(new BigDecimal("40.00"));
    assertThatTry(readPrice.apply("forty pounds").run())
        .hasExceptionOfType(NumberFormatException.class);

    Order nowPaid = paid(order(PLACED, OrderStatus.NEW));
    IOPath<Order> saving = Path.io(() -> orders.save(nowPaid));

    // Nothing has been saved yet: the stored order is still new.
    assertThat(orders.findById(PLACED).orElseThrow().status()).isEqualTo(OrderStatus.NEW);

    Order saved = saving.unsafeRun();

    assertThat(saved).isEqualTo(nowPaid);
    assertThat(orders.findById(PLACED).orElseThrow().status()).isEqualTo(OrderStatus.PAID);
  }

  // ─── Exercise 4 ────────────────────────────────────────────────────────────────

  /**
   * Why this is idiomatic: {@code map} says that the step cannot fail, so a reader need not look
   * inside it for a refusal.
   *
   * <p>Alternative: take the value out, change it, and wrap it again. That is {@code map} written
   * by hand, with a place to forget the failed case.
   *
   * <p>Common wrong attempt: a {@code map} whose function checks a rule and throws. The path cannot
   * see the exception coming, and its type no longer tells the truth. A step that can refuse
   * belongs in {@code via}, in Exercise 5.
   */
  @Test
  @DisplayName("Exercise 4: map transforms success values; errors pass through")
  void exercise4_transformingWithMap() {
    Function<MaybePath<Order>, MaybePath<String>> customerName =
        search -> search.map(order -> order.customer().name());

    MaybePath<Order> found = Path.maybe(orders.findById(PLACED));
    assertThatMaybe(customerName.apply(found).run()).hasValue("Ada");

    // Nothing stays Nothing.
    MaybePath<Order> missing = Path.maybe(orders.findById(UNKNOWN));
    assertThatMaybe(customerName.apply(missing).run()).isNothing();
    Function<EitherPath<OrderError, Order>, EitherPath<OrderError, Order>> markPaid =
        checked -> checked.map(order -> paid(order));

    EitherPath<OrderError, Order> accepted = Path.right(order(PLACED, OrderStatus.NEW));
    assertThatEither(markPaid.apply(accepted).run()).hasRight(order(PLACED, OrderStatus.PAID));

    // An error stays as it was.
    EitherPath<OrderError, Order> refused = Path.left(OrderError.notFound(UNKNOWN));
    assertThatEither(markPaid.apply(refused).run()).hasLeft(OrderError.notFound(UNKNOWN));
  }

  // ─── Exercise 5 ────────────────────────────────────────────────────────────────

  /**
   * Why this is idiomatic: the chain names the three steps in the order they happen, and the error
   * type covers all three.
   *
   * <p>Alternative: nested {@code if} statements with an early return for each refusal. The steps
   * are the same, and the reader has to find them between the checks.
   *
   * <p>Common wrong attempt: charging before the rule. {@code find.apply(id).via(charge)} compiles,
   * and takes money for an order that has shipped.
   */
  @Test
  @DisplayName("Exercise 5: via chains find → check → charge and short-circuits on failure")
  void exercise5_chainingWithVia() {
    Function<UUID, EitherPath<OrderError, Order>> find =
        id -> Path.maybe(orders.findById(id)).toEitherPath(OrderError.notFound(id));

    Function<Order, EitherPath<OrderError, Order>> requireNotShipped =
        order ->
            order.status() == OrderStatus.SHIPPED
                ? Path.left(OrderError.alreadyShipped(order.id()))
                : Path.right(order);

    Function<Order, EitherPath<OrderError, PaymentReceipt>> charge =
        order ->
            Path.either(gateway.charge(order, total(order)))
                .mapError(declined -> CheckoutError.paymentDeclined(order.id(), declined.code()));
    Function<UUID, EitherPath<OrderError, PaymentReceipt>> pay =
        id -> find.apply(id).via(requireNotShipped).via(charge);

    assertThatEither(pay.apply(PLACED).run())
        .hasRightSatisfying(receipt -> assertThat(receipt.orderId()).isEqualTo(PLACED));
    assertThat(gateway.charges()).isEqualTo(1);

    // An order that has shipped stops at the rule, and the gateway is not asked again.
    assertThatEither(pay.apply(SHIPPED).run()).hasLeft(OrderError.alreadyShipped(SHIPPED));
    assertThat(gateway.charges()).isEqualTo(1);
  }

  // ─── Exercise 6 ────────────────────────────────────────────────────────────────

  /**
   * Why this is idiomatic: each call says how much of the failure it uses. {@code recover} ends it
   * with a value, {@code recoverWith} reads it to choose the next path, {@code orElse} ignores it,
   * and {@code mapError} translates it.
   *
   * <p>Alternative: {@code recoverWith(down -> storedQuote)} does what {@code orElse} does here.
   * {@code orElse} tells the reader that the reason made no difference.
   *
   * <p>Common wrong attempt: {@code recover} on the payment. A charge that was refused has no value
   * to stand in for it, so its error is translated with {@code mapError} and still ends the chain.
   */
  @Test
  @DisplayName("Exercise 6: recover / recoverWith / orElse / mapError")
  void exercise6_errorRecovery() {
    record Unreachable(String courier) {}

    BigDecimal standardDelivery = new BigDecimal("4.99");
    EitherPath<Unreachable, BigDecimal> quote = Path.left(new Unreachable("ByHand"));
    EitherPath<Unreachable, BigDecimal> standard = quote.recover(down -> standardDelivery);

    assertThatEither(standard.run()).hasRight(new BigDecimal("4.99"));

    Function<Unreachable, EitherPath<Unreachable, BigDecimal>> askAnother =
        down ->
            down.courier().equals("ByHand") ? Path.right(new BigDecimal("4.25")) : Path.left(down);
    EitherPath<Unreachable, BigDecimal> another = quote.recoverWith(askAnother);

    assertThatEither(another.run()).hasRight(new BigDecimal("4.25"));

    EitherPath<Unreachable, BigDecimal> storedQuote = Path.right(new BigDecimal("3.50"));
    EitherPath<Unreachable, BigDecimal> stored = quote.orElse(() -> storedQuote);

    assertThatEither(stored.run()).hasRight(new BigDecimal("3.50"));

    EitherPath<GatewayDeclined, PaymentReceipt> declined =
        Path.left(new GatewayDeclined("insufficient_funds"));
    EitherPath<OrderError, PaymentReceipt> refused =
        declined.mapError(refusal -> CheckoutError.paymentDeclined(PLACED, refusal.code()));

    assertThatEither(refused.run())
        .hasLeft(CheckoutError.paymentDeclined(PLACED, "insufficient_funds"));
  }

  // ─── Exercise 7 ────────────────────────────────────────────────────────────────

  /**
   * Why this is idiomatic: {@code zipWith} says that the two values are independent. A reader of a
   * {@code via} would look for the dependence.
   *
   * <p>Alternative: {@code name.via(n -> email.map(e -> new Customer(n, e)))}. The result is the
   * same, with one lambda inside another.
   *
   * <p>Common wrong attempt: expecting both errors when both paths have failed. {@code zipWith} on
   * an {@code EitherPath} keeps the first. Tutorial 02 begins with {@code ValidationPath}, which
   * keeps them all.
   */
  @Test
  @DisplayName("Exercise 7: zipWith combines independent paths")
  void exercise7_combiningPaths() {
    BiFunction<MaybePath<String>, MaybePath<EmailAddress>, MaybePath<Customer>> customer =
        (name, email) -> name.zipWith(email, Customer::new);

    MaybePath<EmailAddress> address = Path.just(new EmailAddress("ada@example.com"));
    assertThatMaybe(customer.apply(Path.just("Ada"), address).run())
        .hasValue(new Customer("Ada", new EmailAddress("ada@example.com")));

    // With a name or an address missing, there is no customer.
    assertThatMaybe(customer.apply(Path.nothing(), address).run()).isNothing();
    assertThatMaybe(customer.apply(Path.just("Ada"), Path.nothing()).run()).isNothing();

    EitherPath<OrderError, BigDecimal> lamp = Path.right(new BigDecimal("40.00"));
    EitherPath<OrderError, BigDecimal> desk = Path.right(new BigDecimal("120.00"));
    EitherPath<OrderError, BigDecimal> both = lamp.zipWith(desk, BigDecimal::add);

    assertThatEither(both.run()).hasRight(new BigDecimal("160.00"));
  }

  // ─── Exercise 8 ────────────────────────────────────────────────────────────────

  /**
   * Why this is idiomatic: the method is one expression, and its type names every reason it can
   * refuse. No step after a refusal runs, so an order that has shipped is not saved.
   *
   * <p>Alternative: {@code find.apply(id)}, with the {@code find} of Exercise 5, in place of the
   * first two lines. It is worth it once several methods share the search.
   *
   * <p>Common wrong attempt: {@code .via(orders::save)}. The repository gives back an {@code Order}
   * and not a path, so the step is a {@code map}, and the compiler says so.
   */
  @Test
  @DisplayName("Exercise 8: a whole service method, find → check → change → save")
  void exercise8_realWorldWorkflow() {
    Function<Order, EitherPath<OrderError, Order>> requireNotShipped =
        order ->
            order.status() == OrderStatus.SHIPPED
                ? Path.left(OrderError.alreadyShipped(order.id()))
                : Path.right(order);
    Function<UUID, EitherPath<OrderError, Order>> markPaid =
        id ->
            Path.maybe(orders.findById(id))
                .toEitherPath(OrderError.notFound(id))
                .via(requireNotShipped)
                .map(order -> paid(order))
                .map(orders::save);

    assertThatEither(markPaid.apply(PLACED).run()).hasRight(order(PLACED, OrderStatus.PAID));
    assertThat(orders.findById(PLACED).orElseThrow().status()).isEqualTo(OrderStatus.PAID);

    assertThatEither(markPaid.apply(UNKNOWN).run()).hasLeft(OrderError.notFound(UNKNOWN));

    assertThatEither(markPaid.apply(SHIPPED).run()).hasLeft(OrderError.alreadyShipped(SHIPPED));
    assertThat(orders.findById(SHIPPED).orElseThrow().status()).isEqualTo(OrderStatus.SHIPPED);
  }

  // ─── Diagnostic ────────────────────────────────────────────────────────────────

  /**
   * Why this is idiomatic: the step can refuse the order, so it returns a path, and {@code via}
   * puts its answer on the track.
   *
   * <p>Alternative: none worth having. Taking the inner path out of a nested one by hand is what
   * {@code via} does.
   *
   * <p>Common wrong attempt: leaving the {@code map} and testing {@code isRight()} on the result.
   * It passes for every order, the ones that have shipped among them.
   */
  @Test
  @DisplayName("Diagnostic: via for Path-returning functions, map for plain ones")
  void diagnostic_viaVsMap() {
    Function<Order, EitherPath<OrderError, Order>> requireNotShipped =
        order ->
            order.status() == OrderStatus.SHIPPED
                ? Path.left(OrderError.alreadyShipped(order.id()))
                : Path.right(order);

    EitherPath<OrderError, Order> search = Path.right(order(SHIPPED, OrderStatus.SHIPPED));

    // Wrong: the outer path is a success, though the rule refused the order.
    EitherPath<OrderError, EitherPath<OrderError, Order>> nested = search.map(requireNotShipped);
    assertThatEither(nested.run()).isRight();
    EitherPath<OrderError, Order> checked = search.via(requireNotShipped);

    assertThatEither(checked.run()).hasLeft(OrderError.alreadyShipped(SHIPPED));
  }
}
