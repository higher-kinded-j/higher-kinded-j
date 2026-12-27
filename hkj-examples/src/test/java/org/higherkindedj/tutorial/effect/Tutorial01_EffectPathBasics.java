// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.tutorial.effect;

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

/**
 * Tutorial 01: Effect Path Basics — the primary user-facing API.
 *
 * <p>Pain → Promise. An order service meets a different shape for each way a step can fail:
 *
 * <pre>
 *   Order order =
 *       orders.findById(id)                          // an Optional, and then an exception
 *           .orElseThrow(() -&gt; new OrderNotFoundException(id));
 *
 *   if (order.status() == OrderStatus.SHIPPED) {     // an early return, for a refusal
 *     return Response.conflict("already shipped");
 *   }
 *
 *   try {                                            // and a catch, for a price we cannot read
 *     BigDecimal price = new BigDecimal(feedPrice);
 *   } catch (NumberFormatException e) {
 *     return Response.badRequest("not a price");
 *   }
 * </pre>
 *
 * <p>All three are the same idea: work out a value, or say why there is none. The {@link Path}
 * family gives them one shape, and the Paths here share four kinds of operation: {@code map},
 * {@code via}, recovery, and {@code zipWith}.
 *
 * <p>Java idiom anchor.
 *
 * <ul>
 *   <li>{@link MaybePath}{@code <A>} → an {@code Optional<A>} that turns into the other Paths.
 *   <li>{@link EitherPath}{@code <E, A>} → the {@code Result<E, A>} we keep rolling by hand, with
 *       chaining and recovery built in.
 *   <li>{@link TryPath}{@code <A>} → the {@code try}/{@code catch} ladder, held in a value.
 *   <li>{@link IOPath}{@code <A>} → a {@code Supplier} that waits to be run, and can be chained
 *       before it is.
 * </ul>
 *
 * <p>What we will do here:
 *
 * <ol>
 *   <li>Build each kind of Path from what an order service has to hand.
 *   <li>Change a value with {@code map}, and see that a failure passes through.
 *   <li>Chain steps that can fail with {@code via}, and see that nothing runs after a failure.
 *   <li>Recover from an error with {@code recover}, {@code recoverWith} and {@code orElse}, and
 *       translate one with {@code mapError}.
 *   <li>Combine independent paths with {@code zipWith}.
 *   <li>Write one whole service method, then practise telling {@code via} from {@code map}.
 * </ol>
 *
 * <p>Each exercise has a Nudge, a Strategy and a Spoiler. Stop reading once you have enough.
 *
 * <p>This is the journey to take first. It works on the order service that the Effect chapter
 * follows, so each exercise has a page beside it. The Foundations chapter explains <em>why</em> the
 * operations behave as they do.
 *
 * <p>For the chapter beside this tutorial see <a
 * href="../../../../../../../../hkj-book/src/effect/quickstart.md">Quickstart: One Service
 * Method</a> and <a href="../../../../../../../../hkj-book/src/effect/effect_path_overview.md">The
 * Railway</a>.
 */
@DisplayName("Tutorial 01: Effect Path Basics")
public class Tutorial01_EffectPathBasics {

  /** Helper for incomplete exercises that throws a clear exception. */
  private static <T> T answerRequired() {
    throw new RuntimeException("Answer required");
  }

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

  // ═════════════════════════════════════════════════════════════════════════
  // Part 1: Creating Paths
  // ═════════════════════════════════════════════════════════════════════════

  /**
   * Exercise 1: Creating a MaybePath.
   *
   * <p>{@link MaybePath} holds a value that may not be there, the same idea as {@link Optional}.
   * Three factory methods build one: {@code Path.just(value)}, {@code Path.nothing()}, and {@code
   * Path.maybe}, which takes an {@code Optional}, or a value that may be {@code null}.
   *
   * <pre>
   *   // Nudge:    An order we have, no order at all, and a search that may have found one.
   *   // Strategy: Path.just and Path.maybe each take one argument, and Path.nothing takes none.
   *   // Spoiler:  Path.just(lamp)
   *   //           Path.nothing()
   *   //           Path.maybe(search)
   * </pre>
   */
  @Test
  @DisplayName("Exercise 1: build MaybePath with just / nothing / maybe")
  void exercise1_creatingMaybePath() {
    Order lamp = order(PLACED, OrderStatus.NEW);

    // TODO: Make a path of `lamp`
    MaybePath<Order> present = answerRequired();

    assertThatMaybe(present.run()).hasValue(lamp);

    // TODO: Make a path of no order
    MaybePath<Order> absent = answerRequired();

    assertThatMaybe(absent.run()).isNothing();

    Optional<Order> search = orders.findById(PLACED);

    // TODO: Turn `search` into a path
    MaybePath<Order> found = answerRequired();

    assertThatMaybe(found.run()).hasValue(lamp);

    // Sanity: getOrElse leaves the path, and needs a value to fall back to.
    assertThat(absent.getOrElse(lamp)).isEqualTo(lamp);
  }

  /**
   * Exercise 2: Creating an EitherPath.
   *
   * <p>{@link EitherPath} carries a value, or a typed error that says why there is none. {@code
   * Path.right(value)} is a success, {@code Path.left(error)} is a failure, and {@code
   * Path.either(existing)} takes an {@link Either} that some other code gave us, as the payment
   * gateway does here.
   *
   * <pre>
   *   // Nudge:    One order went through, one was refused, and the gateway has already answered in
   *   //           its own Either.
   *   // Strategy: Path.right takes the order, Path.left takes the error, and Path.either takes the
   *   //           gateway's answer.
   *   // Spoiler:  Path.right(lamp)
   *   //           Path.left(OrderError.notFound(UNKNOWN))
   *   //           Path.either(answer)
   * </pre>
   */
  @Test
  @DisplayName("Exercise 2: build EitherPath with right / left / either")
  void exercise2_creatingEitherPath() {
    Order lamp = order(PLACED, OrderStatus.NEW);

    // TODO: Accept `lamp`
    EitherPath<OrderError, Order> accepted = answerRequired();

    assertThatEither(accepted.run()).hasRight(lamp);

    // TODO: Refuse, since no order has the id UNKNOWN
    EitherPath<OrderError, Order> refused = answerRequired();

    assertThatEither(refused.run()).hasLeft(OrderError.notFound(UNKNOWN));

    Either<GatewayDeclined, PaymentReceipt> answer = gateway.charge(lamp, total(lamp));

    // TODO: Turn the gateway's `answer` into a path
    EitherPath<GatewayDeclined, PaymentReceipt> charged = answerRequired();

    assertThatEither(charged.run())
        .hasRightSatisfying(receipt -> assertThat(receipt.amount()).isEqualByComparingTo("40.00"));
  }

  /**
   * Exercise 3: TryPath and IOPath.
   *
   * <p>{@link TryPath} runs code that may throw, and holds the outcome as a value: a {@code
   * Success} or a {@code Failure}, and no exception in flight. {@link IOPath} holds work that has
   * an effect, and does none of it until {@code unsafeRun()} is called.
   *
   * <pre>
   *   // Nudge:    Reading a price may throw. Saving an order must wait until it is asked for.
   *   // Strategy: Path.tryOf and Path.io each take a lambda that does the work.
   *   // Spoiler:  text -&gt; Path.tryOf(() -&gt; new BigDecimal(text))
   *   //           Path.io(() -&gt; orders.save(nowPaid))
   * </pre>
   */
  @Test
  @DisplayName("Exercise 3: TryPath captures throw; IOPath defers a side effect")
  void exercise3_tryPathAndIOPath() {
    // TODO: From the text of a price, read a BigDecimal, keeping any exception as a value
    Function<String, TryPath<BigDecimal>> readPrice = answerRequired();

    assertThatTry(readPrice.apply("40.00").run()).hasValue(new BigDecimal("40.00"));
    assertThatTry(readPrice.apply("forty pounds").run())
        .hasExceptionOfType(NumberFormatException.class);

    Order nowPaid = paid(order(PLACED, OrderStatus.NEW));

    // TODO: Describe saving `nowPaid`, without doing it yet
    IOPath<Order> saving = answerRequired();

    // Nothing has been saved yet: the stored order is still new.
    assertThat(orders.findById(PLACED).orElseThrow().status()).isEqualTo(OrderStatus.NEW);

    Order saved = saving.unsafeRun();

    assertThat(saved).isEqualTo(nowPaid);
    assertThat(orders.findById(PLACED).orElseThrow().status()).isEqualTo(OrderStatus.PAID);
  }

  // ═════════════════════════════════════════════════════════════════════════
  // Part 2: Transforming and Chaining
  // ═════════════════════════════════════════════════════════════════════════

  /**
   * Exercise 4: Changing the value with {@code map}.
   *
   * <p>{@code map} changes the value on the success track, with a step that cannot fail. A path
   * that has already failed passes through untouched.
   *
   * <pre>
   *   // Nudge:    The value changes and the shape around it does not.
   *   // Strategy: map, on the path, takes a function from the value to the new one.
   *   // Spoiler:  search -&gt; search.map(order -&gt; order.customer().name())
   *   //           checked -&gt; checked.map(order -&gt; paid(order))
   * </pre>
   */
  @Test
  @DisplayName("Exercise 4: map transforms success values; errors pass through")
  void exercise4_transformingWithMap() {
    // TODO: From a search for an order, give the name of its customer
    Function<MaybePath<Order>, MaybePath<String>> customerName = answerRequired();

    MaybePath<Order> found = Path.maybe(orders.findById(PLACED));
    assertThatMaybe(customerName.apply(found).run()).hasValue("Ada");

    // Nothing stays Nothing.
    MaybePath<Order> missing = Path.maybe(orders.findById(UNKNOWN));
    assertThatMaybe(customerName.apply(missing).run()).isNothing();

    // TODO: Mark an order as paid, with the method `paid` from the top of this class
    Function<EitherPath<OrderError, Order>, EitherPath<OrderError, Order>> markPaid =
        answerRequired();

    EitherPath<OrderError, Order> accepted = Path.right(order(PLACED, OrderStatus.NEW));
    assertThatEither(markPaid.apply(accepted).run()).hasRight(order(PLACED, OrderStatus.PAID));

    // An error stays as it was.
    EitherPath<OrderError, Order> refused = Path.left(OrderError.notFound(UNKNOWN));
    assertThatEither(markPaid.apply(refused).run()).hasLeft(OrderError.notFound(UNKNOWN));
  }

  /**
   * Exercise 5: Chaining with {@code via}.
   *
   * <p>{@code via} (also called {@code flatMap}) chains a step that needs the value before it, and
   * may itself fail. After the first failure no later step runs, so an order we refuse is never
   * charged.
   *
   * <p>The three steps are written for you. The last one turns the gateway's refusal into the
   * service's own error with {@code mapError}, which Exercise 6 practises.
   *
   * <pre>
   *   // Nudge:    Three steps, and each can fail, so each gives a path of its own. The id starts the
   *   //           first.
   *   // Strategy: Apply the first step to the id. via, on the path it gives, takes a function that
   *   //           returns a path: call it once for each step that is left.
   *   // Spoiler:  id -&gt; find.apply(id).via(requireNotShipped).via(charge)
   * </pre>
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

    // TODO: From an order's id: find the order, check the rule, then charge for it
    Function<UUID, EitherPath<OrderError, PaymentReceipt>> pay = answerRequired();

    assertThatEither(pay.apply(PLACED).run())
        .hasRightSatisfying(receipt -> assertThat(receipt.orderId()).isEqualTo(PLACED));
    assertThat(gateway.charges()).isEqualTo(1);

    // An order that has shipped stops at the rule, and the gateway is not asked again.
    assertThatEither(pay.apply(SHIPPED).run()).hasLeft(OrderError.alreadyShipped(SHIPPED));
    assertThat(gateway.charges()).isEqualTo(1);
  }

  // ═════════════════════════════════════════════════════════════════════════
  // Part 3: Error Recovery
  // ═════════════════════════════════════════════════════════════════════════

  /**
   * Exercise 6: Recovering, and changing the error.
   *
   * <p>A courier we cannot reach should not cost us the order. Four operations say what happens
   * next:
   *
   * <ul>
   *   <li>{@code recover(err -> value)} puts a value in place of the error.
   *   <li>{@code recoverWith(err -> path)} runs another path, chosen from the error.
   *   <li>{@code orElse(() -> path)} runs another path, without looking at the error.
   *   <li>{@code mapError(err -> e2)} changes the error's type, and stays failed.
   * </ul>
   *
   * <pre>
   *   // Nudge:    Ask of each one: does it end in a value, in another path, or in a different error?
   *   // Strategy: The four methods listed for this exercise, in the order the exercise needs them.
   *   //           Three take a function from the error, and orElse takes a supplier.
   *   // Spoiler:  quote.recover(down -&gt; standardDelivery)
   *   //           quote.recoverWith(askAnother)
   *   //           quote.orElse(() -&gt; storedQuote)
   *   //           declined.mapError(
   *   //               refusal -&gt; CheckoutError.paymentDeclined(PLACED, refusal.code()))
   * </pre>
   */
  @Test
  @DisplayName("Exercise 6: recover / recoverWith / orElse / mapError")
  void exercise6_errorRecovery() {
    record Unreachable(String courier) {}

    BigDecimal standardDelivery = new BigDecimal("4.99");
    EitherPath<Unreachable, BigDecimal> quote = Path.left(new Unreachable("ByHand"));

    // TODO: Charge the standard delivery when there is no quote
    EitherPath<Unreachable, BigDecimal> standard = answerRequired();

    assertThatEither(standard.run()).hasRight(new BigDecimal("4.99"));

    Function<Unreachable, EitherPath<Unreachable, BigDecimal>> askAnother =
        down ->
            down.courier().equals("ByHand") ? Path.right(new BigDecimal("4.25")) : Path.left(down);

    // TODO: Ask another courier, which depends on the one that is down
    EitherPath<Unreachable, BigDecimal> another = answerRequired();

    assertThatEither(another.run()).hasRight(new BigDecimal("4.25"));

    EitherPath<Unreachable, BigDecimal> storedQuote = Path.right(new BigDecimal("3.50"));

    // TODO: Use the stored quote, whatever went wrong
    EitherPath<Unreachable, BigDecimal> stored = answerRequired();

    assertThatEither(stored.run()).hasRight(new BigDecimal("3.50"));

    EitherPath<GatewayDeclined, PaymentReceipt> declined =
        Path.left(new GatewayDeclined("insufficient_funds"));

    // TODO: Turn the gateway's refusal into the service's own error, for the order PLACED
    EitherPath<OrderError, PaymentReceipt> refused = answerRequired();

    assertThatEither(refused.run())
        .hasLeft(CheckoutError.paymentDeclined(PLACED, "insufficient_funds"));
  }

  // ═════════════════════════════════════════════════════════════════════════
  // Part 4: Combining and a whole method
  // ═════════════════════════════════════════════════════════════════════════

  /**
   * Exercise 7: Combining independent paths with {@code zipWith}.
   *
   * <p>{@code zipWith} takes two paths that need nothing from each other, and joins their values
   * with a function. If either has failed, so has the result. The Foundations journey meets the
   * same operation as {@code Applicative.map2}.
   *
   * <pre>
   *   // Nudge:    Neither path needs the other's value, so there is nothing to chain.
   *   // Strategy: zipWith, on the first path, takes the second path and a function of both values. A
   *   //           constructor is such a function.
   *   // Spoiler:  (name, email) -&gt; name.zipWith(email, Customer::new)
   *   //           lamp.zipWith(desk, BigDecimal::add)
   * </pre>
   */
  @Test
  @DisplayName("Exercise 7: zipWith combines independent paths")
  void exercise7_combiningPaths() {
    // TODO: Make a Customer from a name and an email address, when both are there
    BiFunction<MaybePath<String>, MaybePath<EmailAddress>, MaybePath<Customer>> customer =
        answerRequired();

    MaybePath<EmailAddress> address = Path.just(new EmailAddress("ada@example.com"));
    assertThatMaybe(customer.apply(Path.just("Ada"), address).run())
        .hasValue(new Customer("Ada", new EmailAddress("ada@example.com")));

    // With a name or an address missing, there is no customer.
    assertThatMaybe(customer.apply(Path.nothing(), address).run()).isNothing();
    assertThatMaybe(customer.apply(Path.just("Ada"), Path.nothing()).run()).isNothing();

    EitherPath<OrderError, BigDecimal> lamp = Path.right(new BigDecimal("40.00"));
    EitherPath<OrderError, BigDecimal> desk = Path.right(new BigDecimal("120.00"));

    // TODO: Add the two orders' totals
    EitherPath<OrderError, BigDecimal> both = answerRequired();

    assertThatEither(both.run()).hasRight(new BigDecimal("160.00"));
  }

  /**
   * Exercise 8: A whole service method.
   *
   * <p>Write the method that marks an order as paid. An order that does not exist, and one that has
   * shipped, are each refused with an error of their own. The Effect chapter's Quickstart opens
   * with this method.
   *
   * <p>One operation is new: {@code toEitherPath(error)}, on a {@code MaybePath}, gives Nothing a
   * reason, and makes the path an {@code EitherPath}. The {@code find} step of Exercise 5 used it.
   *
   * <pre>
   *   // Nudge:    Start from the search. Two steps can end the chain, and two only change or store
   *   //           the value.
   *   // Strategy: Path.maybe takes the search, and toEitherPath takes the error for a missing order.
   *   //           via runs the rule. The method paid and orders::save each go in a map.
   *   // Spoiler:  id -&gt;
   *   //               Path.maybe(orders.findById(id))
   *   //                   .toEitherPath(OrderError.notFound(id))
   *   //                   .via(requireNotShipped)
   *   //                   .map(order -&gt; paid(order))
   *   //                   .map(orders::save)
   * </pre>
   */
  @Test
  @DisplayName("Exercise 8: a whole service method, find → check → change → save")
  void exercise8_realWorldWorkflow() {
    Function<Order, EitherPath<OrderError, Order>> requireNotShipped =
        order ->
            order.status() == OrderStatus.SHIPPED
                ? Path.left(OrderError.alreadyShipped(order.id()))
                : Path.right(order);

    // TODO: From an order's id: find it, check the rule, mark it as paid and save it
    Function<UUID, EitherPath<OrderError, Order>> markPaid = answerRequired();

    assertThatEither(markPaid.apply(PLACED).run()).hasRight(order(PLACED, OrderStatus.PAID));
    assertThat(orders.findById(PLACED).orElseThrow().status()).isEqualTo(OrderStatus.PAID);

    assertThatEither(markPaid.apply(UNKNOWN).run()).hasLeft(OrderError.notFound(UNKNOWN));

    assertThatEither(markPaid.apply(SHIPPED).run()).hasLeft(OrderError.alreadyShipped(SHIPPED));
    assertThat(orders.findById(SHIPPED).orElseThrow().status()).isEqualTo(OrderStatus.SHIPPED);
  }

  // ═════════════════════════════════════════════════════════════════════════
  // Diagnostic: Things People Get Wrong
  // ═════════════════════════════════════════════════════════════════════════

  /**
   * Diagnostic: {@code map} or {@code via}.
   *
   * <p>{@code map} takes a function that returns a value, and {@code via} takes one that returns a
   * path. Give {@code map} a function that returns a path, and the result is a path inside a path.
   *
   * <p>In the Quickstart, the declared type refused that. Declared as what it is, it compiles, and
   * the outer path is a success even when the rule has refused the order.
   *
   * <p>Here, {@code requireNotShipped} returns an {@code EitherPath}. The first assertion shows
   * what {@code map} makes of it.
   *
   * <pre>
   *   // Nudge:    The function already returns a path, and one path is enough.
   *   // Strategy: via flattens what the function returns, where map would wrap it again.
   *   // Spoiler:  search.via(requireNotShipped)
   * </pre>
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

    // TODO: Apply the rule to `search`, giving a path of the order and not a path of a path
    EitherPath<OrderError, Order> checked = answerRequired();

    assertThatEither(checked.run()).hasLeft(OrderError.alreadyShipped(SHIPPED));
  }

  /*
   * Where to next?
   *   • Tutorial 02 — Effect Path Advanced. ValidationPath, which reports every fault in a request;
   *     ForPath, for a workflow that needs several values at once; VTaskPath and VResultPath, for
   *     calls that block; the @GeneratePathBridge pattern; and optics inside a Path.
   *   • Foundations chapter — One Line, Six Layers. What lies beneath one line of this journey.
   */
}
