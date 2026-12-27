// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.tutorial.effect;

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

/**
 * Tutorial 02: Effect Path Advanced — every fault at once, several values, and calls that block.
 *
 * <p>Pain → Promise. A chain of {@code via} keeps only the newest value, so a last line that needs
 * three of them pushes each step inside the one before:
 *
 * <pre>
 *   open(id)
 *     .via(order -&gt;
 *         charge(gateway, order, total(order))
 *             .map(receipt -&gt;
 *                 new Confirmation(
 *                     order.customer().name(), total(order), receipt.reference())));
 * </pre>
 *
 * <p>{@link ForPath} writes the same steps as a flat list, with a name for each value. The other
 * exercises meet what an order service needs next: a request with several faults, two services
 * asked at once, and a payment with a time limit.
 *
 * <p>Java idiom anchor.
 *
 * <ul>
 *   <li>{@link ValidationPath} is Bean Validation's list of violations, as a value the compiler
 *       makes us look at.
 *   <li>{@link VTaskPath} is a {@code Callable} that waits to be run, and can run beside another on
 *       a virtual thread of its own.
 *   <li>{@link VResultPath} stands in for {@code CompletableFuture<Either<Error, A>>}: work that
 *       blocks and has typed errors, in one type.
 *   <li>{@code @GeneratePathBridge} generates a wrapper around a service's interface, which returns
 *       {@link Path}s in place of each {@code Optional} or {@code Either}.
 * </ul>
 *
 * <p>What we will do here:
 *
 * <ol>
 *   <li>Report every fault in a request, with {@link ValidationPath}.
 *   <li>Keep several values at once with {@link ForPath}, and bind a plain one with {@code let}.
 *   <li>Ask two services at the same time with {@link VTaskPath}, and fall back when one is down.
 *   <li>Charge a card with {@link VResultPath}, where a time limit becomes a typed error.
 *   <li>Write by hand what {@code @GeneratePathBridge} generates.
 *   <li>Go into a nested record with {@code focus}.
 *   <li>Build a workflow first, and run it once.
 * </ol>
 *
 * <p>Prerequisites: complete Tutorial 01 (Effect Path Basics) first. This one uses the same order
 * service and the four operations from there.
 *
 * <p>For the chapter beside this tutorial see <a
 * href="../../../../../../../../hkj-book/src/effect/path_validation.md">ValidationPath</a>, <a
 * href="../../../../../../../../hkj-book/src/effect/forpath_comprehension.md">ForPath
 * Comprehension</a> and <a
 * href="../../../../../../../../hkj-book/src/effect/path_vresult.md">VResultPath</a>.
 *
 * <p>Each exercise has a Nudge, a Strategy and a Spoiler. Stop reading once you have enough.
 */
@DisplayName("Tutorial 02: Effect Path Advanced")
public class Tutorial02_EffectPathAdvanced {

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

  // ═════════════════════════════════════════════════════════════════════════
  // Part 1: Every fault at once
  // ═════════════════════════════════════════════════════════════════════════

  /**
   * Exercise 1: {@link ValidationPath}, which keeps every error.
   *
   * <p>An {@code EitherPath} stops at the first error, so a customer who got three fields wrong
   * hears about one at a time. {@code Path.fields()} takes the answer of every check, and files
   * each fault under the name of its field. When all of them pass, {@code apply} builds the value.
   *
   * <p>The faults travel in a {@link NonEmptyList}, a list that cannot be empty, which is the
   * {@code Nel} in {@code validNel} and {@code invalidNel}. {@code FieldError.of} makes a fault
   * from a message, and {@code field} adds the name.
   *
   * <p>{@code toEitherPath()} then leaves the checks behind. Its error is still the list of faults,
   * so joining the service's other steps takes a {@code mapError} too.
   *
   * <pre>
   *   // Nudge:    Name each field beside its check. The last call says what to build when every
   *   //           check has passed.
   *   // Strategy: field, on Path.fields(), takes a name and a check that has already run, once for
   *   //           each field. apply takes a function of the checked values, and a constructor is
   *   //           one. For the second answer, toEitherPath takes no argument, and mapError takes a
   *   //           function from the faults to the error.
   *   // Spoiler:  (name, email) -&gt;
   *   //               Path.fields()
   *   //                   .field("name", checkName.apply(name))
   *   //                   .field("email", checkEmail.apply(email))
   *   //                   .apply(Customer::new)
   *   //           refused.toEitherPath().mapError(faults -&gt; CheckoutError.rejected(PLACED, faults))
   * </pre>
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

    // TODO: From a name and an email address, make a Customer, checking the fields "name" and
    //       "email" and keeping every fault
    BiFunction<String, String, ValidationPath<NonEmptyList<FieldError>, Customer>> checkCustomer =
        answerRequired();

    assertThatValidated(checkCustomer.apply("Ada", "ada@example.com").run())
        .hasValue(new Customer("Ada", new EmailAddress("ada@example.com")));

    ValidationPath<NonEmptyList<FieldError>, Customer> refused =
        checkCustomer.apply(" ", "ada.example.com");
    assertThatValidated(refused.run())
        .hasFieldErrors("name: is required", "email: is not an email address");

    // TODO: Take the refused request to the track the other steps use, with its faults in a
    //       `rejected` error for the order PLACED, from CheckoutError
    EitherPath<OrderError, Customer> joined = answerRequired();

    assertThatEither(joined.run())
        .hasLeftSatisfying(
            error ->
                assertThat(error)
                    .isInstanceOfSatisfying(
                        CheckoutError.Rejected.class,
                        rejected -> assertThat(rejected.faults().size()).isEqualTo(2)));
  }

  // ═════════════════════════════════════════════════════════════════════════
  // Part 2: ForPath comprehensions
  // ═════════════════════════════════════════════════════════════════════════

  /**
   * Exercise 2: {@link ForPath}, when the last line needs more than one value.
   *
   * <p>After a {@code via}, only the newest value is in hand. {@code ForPath.from(path)} starts a
   * comprehension, each further {@code from} runs a step that returns a path, and {@code yield} is
   * given every value so far.
   *
   * <pre>
   *   // Nudge:    Three pieces: start, a step that depends on it, and a last line that uses both.
   *   // Strategy: ForPath.from starts it. The next from takes a function from the order to a path,
   *   //           and yield takes a function of the order and the receipt.
   *   // Spoiler:  id -&gt;
   *   //               ForPath.from(open(id))
   *   //                   .from(order -&gt; charge(gateway, order, total(order)))
   *   //                   .yield((order, receipt) -&gt; order.customer().name() + " paid " + receipt.amount())
   * </pre>
   */
  @Test
  @DisplayName("Exercise 2: ForPath binds steps as named locals")
  void exercise2_forPathBasics() {
    // TODO: From an order's id: open the order and charge its total, with the methods `open` and
    //       `charge` from the top of this class. Answer with, for example, "Ada paid 40.00"
    Function<UUID, EitherPath<OrderError, String>> notice = answerRequired();

    assertThatEither(notice.apply(PLACED).run()).hasRight("Ada paid 40.00");
    assertThat(gateway.charges()).isEqualTo(1);

    // An order that has shipped stops the comprehension, and is not charged.
    assertThatEither(notice.apply(SHIPPED).run()).hasLeft(OrderError.alreadyShipped(SHIPPED));
    assertThat(gateway.charges()).isEqualTo(1);
  }

  /**
   * Exercise 3: {@code let}, and the tuple of values so far.
   *
   * <p>{@code let} binds a value that needs no path, such as a total. While one value is bound, a
   * lambda is given that value. Once two or more are bound, it is given a tuple of them all, read
   * with {@code _1()}, {@code _2()} and so on. {@code yield} still takes them one by one.
   *
   * <pre>
   *   // Nudge:    Work out the amount once, then use it twice: for the charge and for the
   *   //           confirmation.
   *   // Strategy: let takes a function from the order to its total. The next from is given a tuple,
   *   //           where _1() is the order and _2() is the amount. yield takes a function of all
   *   //           three values.
   *   // Spoiler:  paidThrough -&gt;
   *   //               ForPath.from(open(PLACED))
   *   //                   .let(order -&gt; total(order))
   *   //                   .from(bound -&gt; charge(paidThrough, bound._1(), bound._2()))
   *   //                   .yield(
   *   //                       (order, amount, receipt) -&gt;
   *   //                           new Confirmation(order.customer().name(), amount, receipt.reference()))
   * </pre>
   */
  @Test
  @DisplayName("Exercise 3: let binds a plain value, and later steps read a tuple")
  void exercise3_forPathWithLet() {
    record Confirmation(String customer, BigDecimal amount, String reference) {}

    // TODO: For the gateway it is given: open the order PLACED, name its total, charge that
    //       amount, and answer with a Confirmation
    Function<PaymentGateway, EitherPath<OrderError, Confirmation>> pay = answerRequired();

    assertThatEither(pay.apply(gateway).run())
        .hasRight(new Confirmation("Ada", new BigDecimal("40.00"), "ch_00000000"));

    // A card that is declined ends it with the service's error.
    assertThatEither(pay.apply(StubGateway.declining("insufficient_funds")).run())
        .hasLeft(CheckoutError.paymentDeclined(PLACED, "insufficient_funds"));
  }

  // ═════════════════════════════════════════════════════════════════════════
  // Part 3: Calls that block
  // ═════════════════════════════════════════════════════════════════════════

  /**
   * Exercise 4: {@link VTaskPath}, for calls that block.
   *
   * <p>The rate service and the courier each block until they answer, and each may throw an {@code
   * IOException}. {@code Path.vtask} describes such a call, and makes it only when the path is run.
   * {@code parZipWith} joins two such paths and runs both at the same time, each on a virtual
   * thread.
   *
   * <p>A {@code VTaskPath} fails with an exception and not a typed error, and what {@code
   * EitherPath} and {@code TryPath} call {@code recover} is {@code handleError} here. {@code
   * runSafe()} runs the path, and holds an exception as a {@code Failure}.
   *
   * <p>Here each service answers only once the other has been asked too, and gives up after five
   * seconds. Asked one after the other, they fail.
   *
   * <pre>
   *   // Nudge:    Describe a call, run two of them together, and have a rate ready for when the
   *   //           service is down.
   *   // Strategy: Path.vtask takes the call, and a checked exception is allowed there. parZipWith,
   *   //           on the rate, takes the quote and a function of both values. handleError takes a
   *   //           function from the exception to a value.
   *   // Spoiler:  Path.vtask(rates::toEuros)
   *   //           Path.vtask(() -&gt; courier.quote(lamp))
   *   //           rate.parZipWith(quote, (euros, delivery) -&gt; inEuros(lamp, delivery, euros))
   *   //           unreachable.handleError(thrown -&gt; storedRate)
   * </pre>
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

    // TODO: Describe asking `rates` for its rate, toEuros
    VTaskPath<BigDecimal> rate = answerRequired();

    // TODO: Describe asking `courier` for its quote for the order `lamp`
    VTaskPath<BigDecimal> quote = answerRequired();

    // TODO: Ask for both at once, and work out the price with the method `inEuros`
    VTaskPath<BigDecimal> price = answerRequired();

    assertThatTry(price.runSafe()).hasValue(new BigDecimal("50.90"));

    VTaskPath<BigDecimal> unreachable = Path.vtaskFail(new IOException("rates unreachable"));
    BigDecimal storedRate = new BigDecimal("1.15");

    // TODO: Use the stored rate when the service cannot be reached
    VTaskPath<BigDecimal> guarded = answerRequired();

    assertThatTry(guarded.runSafe()).hasValue(storedRate);
  }

  /**
   * Exercise 5: {@link VResultPath}, for a call that blocks and can be refused.
   *
   * <p>A charge blocks, as a {@code VTaskPath}'s work does, and can end in a typed error, as an
   * {@code EitherPath} can. {@code VResultPath} is both. Nothing is charged until the path is run,
   * and a time limit lands on the same track as a refusal.
   *
   * <p>A charge that ran out of time may still have been taken, so it is never retried.
   *
   * <pre>
   *   // Nudge:    Wait to make the call, translate a refusal, and say which error a slow gateway
   *   //           becomes.
   *   // Strategy: Path.vresultDefer takes a supplier of the gateway's answer. mapError turns a
   *   //           refusal into the service's error. withTimeout takes the limit and a supplier of
   *   //           the error to give when it passes.
   *   // Spoiler:  paidThrough -&gt;
   *   //               Path.vresultDefer(
   *   //                       () -&gt; paidThrough.charge(lamp, total(lamp)))
   *   //                   .mapError(refusal -&gt; CheckoutError.paymentDeclined(lamp.id(), refusal.code()))
   *   //           slow.withTimeout(limit, () -&gt; CheckoutError.paymentUnavailable(lamp.id()))
   * </pre>
   */
  @Test
  @Timeout(5)
  @DisplayName("Exercise 5: VResultPath charges a card, with a time limit")
  void exercise5_vresultPath() {
    Order lamp = order(PLACED, OrderStatus.NEW);

    // TODO: For the gateway it is given: charge the total of `lamp` when the path is run, with a
    //       refusal as a `paymentDeclined` error, from CheckoutError
    Function<PaymentGateway, VResultPath<OrderError, PaymentReceipt>> chargeThrough =
        answerRequired();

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

    // TODO: Give `slow` the time limit, with a `paymentUnavailable` error when it passes
    VResultPath<OrderError, PaymentReceipt> guarded = answerRequired();

    assertThatEither(guarded.unsafeRun()).hasLeft(CheckoutError.paymentUnavailable(PLACED));
  }

  // ═════════════════════════════════════════════════════════════════════════
  // Part 4: Annotations and optics
  // ═════════════════════════════════════════════════════════════════════════

  /**
   * Exercise 6: The {@code @GeneratePathBridge} pattern, by hand.
   *
   * <p>In production code we annotate a service's interface:
   *
   * <pre>{@code
   * @GeneratePathBridge
   * public interface OrderLookup {
   *     @PathVia
   *     Optional<Order> findById(UUID id);
   *
   *     @PathVia
   *     Either<GatewayDeclined, PaymentReceipt> charge(Order order, BigDecimal amount);
   * }
   * }</pre>
   *
   * <p>{@code @PathVia} marks each method to wrap. The annotation processor then generates {@code
   * OrderLookupPaths}, whose methods return {@code OptionalPath<Order>} and {@code
   * EitherPath<GatewayDeclined, PaymentReceipt>}. It goes by the return type, so an {@code
   * Optional} becomes an {@code OptionalPath}, where {@code Path.maybe} gives a {@code MaybePath}.
   * This exercise writes one of those wrappers by hand, to see what is generated.
   *
   * <pre>
   *   // Nudge:    Call the service, then wrap what it returns.
   *   // Strategy: Path.optional makes a path from an Optional. The answer is a lambda that takes the
   *   //           id.
   *   // Spoiler:  id -&gt; Path.optional(orders.findById(id))
   * </pre>
   */
  @Test
  @DisplayName("Exercise 6: @GeneratePathBridge — wrap a service method by hand")
  void exercise6_generatePathBridgePattern() {
    // TODO: From an id, search `orders` and give the result as a path
    Function<UUID, OptionalPath<Order>> findByIdPath = answerRequired();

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

  /**
   * Exercise 7: {@code focus}, which goes into a record inside a Path.
   *
   * <p>{@code focus} takes a {@code FocusPath}, which leads from a record to one of its fields, and
   * gives a path of that field. {@code Order} carries {@code @GenerateFocus}, so {@code OrderFocus}
   * is generated, with a method for each field. What {@code OrderFocus.customer()} gives has a
   * method for each field of a {@code Customer} in its turn: a {@code name}, and an {@code email},
   * which holds its text in {@code value}.
   *
   * <p>Tutorial 14, in the Focus DSL journey, covers {@code focus} on a Path in detail.
   *
   * <pre>
   *   // Nudge:    Go from the order to its customer, from the customer to the email address, and
   *   //           from there to its text.
   *   // Strategy: focus, on the path, takes a FocusPath. Build that from OrderFocus, with one call
   *   //           for each field on the way.
   *   // Spoiler:  stored -&gt; stored.focus(OrderFocus.customer().email().value())
   * </pre>
   */
  @Test
  @DisplayName("Exercise 7: focus narrows an Effect Path into a nested field")
  void exercise7_focusEffectIntegration() {
    // TODO: Go from an order to the text of its customer's email address
    Function<EitherPath<OrderError, Order>, EitherPath<OrderError, String>> emailOf =
        answerRequired();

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

  // ═════════════════════════════════════════════════════════════════════════
  // Diagnostic: Things People Get Wrong
  // ═════════════════════════════════════════════════════════════════════════

  /**
   * Diagnostic: do not run a path in the middle of a workflow.
   *
   * <p>A {@code VResultPath} describes work. {@code unsafeRun()} does that work, there and then.
   * Called half way, it asks the database while the workflow is still being built, whether or not
   * anything runs the rest.
   *
   * <p>The first assertion shows the wrong shape: the order is looked up though nobody has run
   * {@code early}. Write the right one, where building the workflow does nothing at all.
   *
   * <pre>
   *   // Nudge:    Describe all of the work first. The test runs it, on the last lines only.
   *   // Strategy: via, on the search, takes a function from the order to its charge, and map turns
   *   //           the receipt into its reference. Leave unsafeRun to the test.
   *   // Spoiler:  search.via(chargeLater).map(PaymentReceipt::reference)
   * </pre>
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

    // TODO: Chain the search and the charge, down to the receipt's reference, without running them
    VResultPath<OrderError, String> workflow = answerRequired();

    assertThat(lookups).as("lookups before the workflow is run").hasValue(0);

    assertThatEither(workflow.unsafeRun()).hasRight("ch_00000000");
    assertThat(lookups).as("lookups after one run").hasValue(1);
    assertThat(gateway.charges()).as("charges after one run").isEqualTo(1);
  }

  /*
   * Where to next?
   *   • The Effect chapter's Capstone — Placing an Order. One order is checked, priced, paid for and
   *     saved in one method, and the answer goes out over HTTP.
   *   • Concurrency journeys — VTask and Scope/Resource. More on work that runs on virtual threads.
   *   • Resilience journey — a retry and a circuit breaker on VTaskPath, then each pattern on a
   *     plain VTask.
   *   • Monad Transformers journey — its Tutorial 05 practises ErrorContext, ConfigContext and
   *     MutableContext.
   */
}
