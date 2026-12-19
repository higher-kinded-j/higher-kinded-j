// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.expression;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
import org.higherkindedj.hkt.effect.Path;
import org.higherkindedj.hkt.effect.VResultPath;
import org.higherkindedj.hkt.either.Either;
import org.higherkindedj.hkt.propagation.ContextPropagation;
import org.higherkindedj.hkt.vtask.VTask;
import org.higherkindedj.optics.Lens;
import org.higherkindedj.optics.focus.FocusPath;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/**
 * Tests for {@link ForPath} over {@link VResultPath}: the comprehension's steps, and {@code par},
 * which runs its paths at once.
 */
@DisplayName("ForPath over VResultPath")
class ForPathVResultPathTest {

  sealed interface OrderError permits OutOfStock, Declined {}

  record OutOfStock(String sku) implements OrderError {}

  record Declined(String reason) implements OrderError {}

  record Customer(String name, Address address) {}

  record Address(String city) {}

  static final FocusPath<Customer, Address> addressFocus =
      FocusPath.of(Lens.of(Customer::address, (c, a) -> new Customer(c.name(), a)));

  @Nested
  @DisplayName("from, let, focus and yield")
  class Steps {

    @Test
    @DisplayName("Each step reads every value bound before it")
    void stepsReadEarlierValues() {
      VResultPath<String, String> greeting =
          ForPath.from(Path.<String, String>vresultRight("Ada"))
              .from(name -> Path.vresultRight(name.length()))
              .let(t -> t._1().toUpperCase())
              .from(t -> Path.vresultRight(t._3() + "!"))
              .yield((name, length, upper, shout) -> shout + length);

      assertThat(greeting.unsafeRun()).isEqualTo(Either.right("ADA!3"));
    }

    @Test
    @DisplayName("The first step's let, focus and yield")
    void firstStep() {
      Customer customer = new Customer("Ada", new Address("Leeds"));

      VResultPath<String, Integer> doubled =
          ForPath.from(Path.<String, Integer>vresultRight(21)).let(a -> a * 2).yield((_, b) -> b);
      VResultPath<String, String> city =
          ForPath.from(Path.<String, Customer>vresultRight(customer))
              .focus(addressFocus)
              .yield((_, address) -> address.city());
      VResultPath<String, String> name =
          ForPath.from(Path.<String, Customer>vresultRight(customer)).yield(Customer::name);

      assertThat(doubled.unsafeRun()).isEqualTo(Either.right(42));
      assertThat(city.unsafeRun()).isEqualTo(Either.right("Leeds"));
      assertThat(name.unsafeRun()).isEqualTo(Either.right("Ada"));
    }

    @Test
    @DisplayName("A Left ends the comprehension, and the steps after it do not run")
    void leftEndsTheComprehension() {
      AtomicInteger laterSteps = new AtomicInteger();

      VResultPath<String, Integer> total =
          ForPath.from(Path.<String, Integer>vresultRight(1))
              .from(_ -> Path.<String, Integer>vresultLeft("out of stock"))
              .from(
                  _ -> {
                    laterSteps.incrementAndGet();
                    return Path.vresultRight(3);
                  })
              .yield((a, b, c) -> a + b + c);

      assertThat(total.unsafeRun()).isEqualTo(Either.left("out of stock"));
      assertThat(laterSteps).hasValue(0);
    }

    @Test
    @DisplayName("Nothing runs until the path runs, and each run runs every step again")
    void lazy() {
      AtomicInteger calls = new AtomicInteger();

      VResultPath<String, Integer> path =
          ForPath.from(
                  Path.<String, Integer>vresultDefer(() -> Either.right(calls.incrementAndGet())))
              .from(a -> Path.vresultDefer(() -> Either.right(a + calls.incrementAndGet())))
              .yield((_, b) -> b);

      assertThat(calls).hasValue(0);
      assertThat(path.unsafeRun()).isEqualTo(Either.right(3));
      assertThat(path.unsafeRun()).isEqualTo(Either.right(7));
    }

    @Test
    @DisplayName("A step may fail with a subtype of the comprehension's error")
    void stepsFailWithSubtypes() {
      VResultPath<OrderError, String> order =
          ForPath.from(Path.<OrderError, String>vresultRight("sku-1"))
              .from(sku -> Path.<OutOfStock, Integer>vresultRight(sku.length()))
              .from(_ -> Path.<Declined, String>vresultLeft(new Declined("card")))
              .yield((sku, quantity, receipt) -> sku + quantity + receipt);

      assertThat(order.unsafeRun()).isEqualTo(Either.left(new Declined("card")));
    }

    @Test
    @DisplayName("A source that fails with one variant starts a comprehension on the wider error")
    void sourceWidensWithAWitness() {
      VResultPath<OrderError, String> order =
          ForPath.<OrderError, String>from(Path.<OutOfStock, String>vresultRight("sku-1"))
              .from(_ -> Path.<Declined, Integer>vresultLeft(new Declined("card")))
              .yield((sku, quantity) -> sku + quantity);
      VResultPath<OrderError, String> refused =
          ForPath.<OrderError, String>from(
                  Path.<OutOfStock, String>vresultLeft(new OutOfStock("sku-1")))
              .yield(sku -> sku);

      assertThat(order.unsafeRun()).isEqualTo(Either.left(new Declined("card")));
      assertThat(refused.unsafeRun()).isEqualTo(Either.left(new OutOfStock("sku-1")));
    }

    @Test
    @DisplayName("Twelve bindings, yielded as values and as a tuple")
    void twelveBindings() {
      VResultPath<String, Integer> spread =
          ForPath.from(Path.<String, Integer>vresultRight(1))
              .from(_ -> Path.vresultRight(2))
              .from(_ -> Path.vresultRight(3))
              .from(_ -> Path.vresultRight(4))
              .from(_ -> Path.vresultRight(5))
              .from(_ -> Path.vresultRight(6))
              .from(_ -> Path.vresultRight(7))
              .from(_ -> Path.vresultRight(8))
              .from(_ -> Path.vresultRight(9))
              .from(_ -> Path.vresultRight(10))
              .from(_ -> Path.vresultRight(11))
              .let(_ -> 12)
              .yield(
                  (a, b, c, d, e, f, g, h, i, j, k, l) ->
                      a + b + c + d + e + f + g + h + i + j + k + l);
      VResultPath<String, Integer> tuple =
          ForPath.from(Path.<String, Integer>vresultRight(1))
              .from(_ -> Path.vresultRight(2))
              .let(t -> t._1() + t._2())
              .yield(t -> t._3());

      assertThat(spread.unsafeRun()).isEqualTo(Either.right(78));
      assertThat(tuple.unsafeRun()).isEqualTo(Either.right(3));
    }

    @Test
    @DisplayName("A null source, focus, step or yield is refused")
    void nullsRefused() {
      VResultPath<String, Integer> nullFirstStep =
          ForPath.from(Path.<String, Integer>vresultRight(1))
              .<Integer>from(_ -> null)
              .yield((a, b) -> a + b);
      VResultPath<String, Integer> nullLaterStep =
          ForPath.from(Path.<String, Integer>vresultRight(1))
              .from(_ -> Path.vresultRight(2))
              .<Integer>from(_ -> null)
              .yield((a, b, c) -> a + b + c);
      VResultPath<String, Integer> nullYield =
          ForPath.from(Path.<String, Integer>vresultRight(1))
              .from(_ -> Path.vresultRight(2))
              .yield((_, _) -> null);

      assertThatThrownBy(() -> ForPath.from((VResultPath<String, Integer>) null))
          .isInstanceOf(NullPointerException.class)
          .hasMessage("source must not be null");
      Customer customer = new Customer("Ada", new Address("Leeds"));
      assertThatThrownBy(
              () -> ForPath.from(Path.<String, Customer>vresultRight(customer)).focus(null))
          .isInstanceOf(NullPointerException.class)
          .hasMessage("focusPath must not be null");
      assertThatThrownBy(nullFirstStep::unsafeRun)
          .isInstanceOf(NullPointerException.class)
          .hasMessage("a step must not return null");
      assertThatThrownBy(nullLaterStep::unsafeRun)
          .isInstanceOf(NullPointerException.class)
          .hasMessage("a step must not return null");
      assertThatThrownBy(nullYield::unsafeRun)
          .isInstanceOf(NullPointerException.class)
          .hasMessage("The yield function must not return null.");
    }
  }

  @Nested
  @DisplayName("ForPath.par runs its paths at once")
  class ParEntryPoints {

    @Test
    @Timeout(value = 30, unit = SECONDS)
    @DisplayName("par(a, b) and par(a, b, c) combine the values of paths that run together")
    void parRunsTogether() {
      CountDownLatch two = new CountDownLatch(2);
      CountDownLatch three = new CountDownLatch(3);

      VResultPath<String, Integer> pair =
          ForPath.par(meeting(two, 1), meeting(two, 2)).yield(Integer::sum);
      VResultPath<String, Integer> triple =
          ForPath.par(meeting(three, 1), meeting(three, 2), meeting(three, 3))
              .yield((a, b, c) -> a + b + c);

      assertThat(pair.unsafeRun()).isEqualTo(Either.right(3));
      assertThat(triple.unsafeRun()).isEqualTo(Either.right(6));
    }

    @Test
    @DisplayName("A value a fork cannot put back fails a Left, as it fails a Right")
    void aValueAForkCannotPutBackFailsALeft() {
      Thread holder = Thread.currentThread();
      try (ContextPropagation.Registration _ =
          ContextPropagation.registerThreadLocal(
              () -> Thread.currentThread() == holder ? "held" : null,
              _ -> {},
              () -> {
                throw new IllegalStateException("cannot clear");
              })) {
        VResultPath<String, Integer> lefts =
            ForPath.par(
                    VResultPath.<String, Integer>raiseError("a"),
                    VResultPath.<String, Integer>raiseError("b"))
                .yield(Integer::sum);
        VResultPath<String, Integer> rights =
            ForPath.par(VResultPath.<String, Integer>pure(1), VResultPath.<String, Integer>pure(2))
                .yield(Integer::sum);

        assertThatThrownBy(lefts::unsafeRun)
            .isInstanceOf(IllegalStateException.class)
            .hasMessage("cannot clear");
        assertThatThrownBy(rights::unsafeRun)
            .isInstanceOf(IllegalStateException.class)
            .hasMessage("cannot clear");
      }
    }

    @Test
    @Timeout(value = 10, unit = SECONDS)
    @DisplayName("The first Left cancels the other path and becomes the result")
    void leftCancelsTheOthers() {
      CountDownLatch started = new CountDownLatch(1);
      CountDownLatch cancelled = new CountDownLatch(1);

      VResultPath<String, Integer> pair =
          ForPath.par(waitingToBeCancelled(started, cancelled), refusingOnce(started))
              .yield(Integer::sum);

      assertThat(pair.unsafeRun()).isEqualTo(Either.left("declined"));
      assertThat(cancelled.getCount()).isZero();
    }

    @Test
    @Timeout(value = 10, unit = SECONDS)
    @DisplayName("A thrown exception cancels the other path and fails the comprehension as it is")
    void thrownExceptionCancelsTheOthers() {
      CountDownLatch started = new CountDownLatch(1);
      CountDownLatch cancelled = new CountDownLatch(1);
      IllegalStateException boom = new IllegalStateException("boom");
      VResultPath<String, Integer> throwing =
          Path.vresult(
              VTask.of(
                  () -> {
                    started.await();
                    throw boom;
                  }));

      VResultPath<String, Integer> pair =
          ForPath.par(waitingToBeCancelled(started, cancelled), throwing).yield(Integer::sum);

      assertThatThrownBy(pair::unsafeRun).isSameAs(boom);
      assertThat(cancelled.getCount()).isZero();
    }

    @Test
    @DisplayName("The paths may fail with subtypes of the error, named with a witness")
    void parAcceptsSubtypesOfTheError() {
      VResultPath<OrderError, Integer> two =
          ForPath.<OrderError, Integer, Integer>par(
                  Path.<OutOfStock, Integer>vresultRight(1),
                  Path.<Declined, Integer>vresultLeft(new Declined("card")))
              .yield(Integer::sum);
      VResultPath<OrderError, Integer> three =
          ForPath.<OrderError, Integer, Integer, Integer>par(
                  Path.<OutOfStock, Integer>vresultRight(1),
                  Path.<Declined, Integer>vresultRight(2),
                  Path.<OrderError, Integer>vresultRight(3))
              .yield((a, b, c) -> a + b + c);

      assertThat(two.unsafeRun()).isEqualTo(Either.left(new Declined("card")));
      assertThat(three.unsafeRun()).isEqualTo(Either.right(6));
    }

    @Test
    @DisplayName("Each run of a par comprehension runs every path again")
    void eachRunRunsEveryPathAgain() {
      AtomicInteger calls = new AtomicInteger();
      VResultPath<String, Integer> counted =
          Path.vresultDefer(() -> Either.right(calls.incrementAndGet()));

      VResultPath<String, Integer> pair = ForPath.par(counted, counted).yield(Integer::sum);
      VResultPath<String, Integer> step =
          ForPath.from(Path.<String, Integer>vresultRight(0))
              .let(a -> a)
              .par(_ -> counted, _ -> counted)
              .yield((a, b, c, d) -> c + d);

      assertThat(calls).hasValue(0);
      pair.unsafeRun();
      pair.unsafeRun();
      assertThat(calls).hasValue(4);
      step.unsafeRun();
      step.unsafeRun();
      assertThat(calls).hasValue(8);
    }

    @Test
    @DisplayName("A null path is refused")
    void nullPathRefused() {
      assertThatThrownBy(() -> ForPath.par(Path.<String, Integer>vresultRight(1), null))
          .isInstanceOf(NullPointerException.class)
          .hasMessage("a par path must not be null");
    }
  }

  @Nested
  @DisplayName("A par step inside a comprehension runs its paths at once")
  class ParStep {

    @Test
    @Timeout(value = 30, unit = SECONDS)
    @DisplayName("par with two, three and four paths")
    void parStepRunsTogether() {
      CountDownLatch two = new CountDownLatch(2);
      CountDownLatch three = new CountDownLatch(3);
      CountDownLatch four = new CountDownLatch(4);

      VResultPath<String, Integer> pair =
          ForPath.from(Path.<String, Integer>vresultRight(1))
              .let(a -> a)
              .par(_ -> meeting(two, 2), _ -> meeting(two, 3))
              .yield((a, b, c, d) -> a + b + c + d);
      VResultPath<String, Integer> triple =
          ForPath.from(Path.<String, Integer>vresultRight(1))
              .let(a -> a)
              .par(_ -> meeting(three, 2), _ -> meeting(three, 3), _ -> meeting(three, 4))
              .yield((a, b, c, d, e) -> a + b + c + d + e);
      VResultPath<String, Integer> quadruple =
          ForPath.from(Path.<String, Integer>vresultRight(1))
              .let(a -> a)
              .par(
                  _ -> meeting(four, 2),
                  _ -> meeting(four, 3),
                  _ -> meeting(four, 4),
                  _ -> meeting(four, 5))
              .yield((a, b, c, d, e, f) -> a + b + c + d + e + f);

      assertThat(pair.unsafeRun()).isEqualTo(Either.right(7));
      assertThat(triple.unsafeRun()).isEqualTo(Either.right(11));
      assertThat(quadruple.unsafeRun()).isEqualTo(Either.right(16));
    }

    @Test
    @Timeout(value = 10, unit = SECONDS)
    @DisplayName(
        "A Left among four paths cancels the other three at once, past a path that ignores"
            + " interrupts")
    void leftAmongFourCancelsTheOthersAtOnce() {
      CountDownLatch started = new CountDownLatch(3);
      CountDownLatch cancelled = new CountDownLatch(1);

      VResultPath<String, Integer> quadruple =
          ForPath.from(Path.<String, Integer>vresultRight(1))
              .let(a -> a)
              .par(
                  _ -> refusingOnce(started),
                  _ -> ignoringInterruptsUntil(started, cancelled),
                  _ -> waitingToBeCancelled(started, cancelled),
                  _ -> waitingToBeCancelled(started, cancelled))
              .yield((a, b, c, d, e, f) -> a + b + c + d + e + f);

      assertThat(quadruple.unsafeRun()).isEqualTo(Either.left("declined"));
      assertThat(cancelled.getCount()).isZero();
    }
  }

  /**
   * A path that counts itself in, then waits for the others the latch counts. It gives its value
   * only when every one of them is running at the same time.
   */
  static VResultPath<String, Integer> meeting(CountDownLatch started, int value) {
    return Path.vresult(
        VTask.of(
            () -> {
              started.countDown();
              return started.await(5, SECONDS)
                  ? Either.<String, Integer>right(value)
                  : Either.<String, Integer>left("ran alone");
            }));
  }

  /** A path that says it has started, then waits until it is cancelled, which it reports. */
  static VResultPath<String, Integer> waitingToBeCancelled(
      CountDownLatch started, CountDownLatch cancelled) {
    return Path.vresult(
        VTask.of(
            () -> {
              started.countDown();
              try {
                new CountDownLatch(1).await();
                return Either.<String, Integer>right(0);
              } catch (InterruptedException e) {
                cancelled.countDown();
                throw e;
              }
            }));
  }

  /**
   * A path that says it has started, then ignores every interrupt until another path reports that
   * it was cancelled. Were the others cancelled only once this path ended, none would end.
   */
  static VResultPath<String, Integer> ignoringInterruptsUntil(
      CountDownLatch started, CountDownLatch cancelled) {
    return Path.vresult(
        VTask.of(
            () -> {
              started.countDown();
              while (true) {
                try {
                  cancelled.await();
                  return Either.<String, Integer>right(0);
                } catch (InterruptedException ignored) {
                  // this path ignores cancelling, as a CPU loop or some blocking calls do
                }
              }
            }));
  }

  /** A path that fails with a Left once the others have started. */
  static VResultPath<String, Integer> refusingOnce(CountDownLatch othersStarted) {
    return Path.vresult(
        VTask.of(
            () -> {
              othersStarted.await();
              return Either.<String, Integer>left("declined");
            }));
  }
}
