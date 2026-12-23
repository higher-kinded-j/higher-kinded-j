// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.io;

import static org.higherkindedj.hkt.util.validation.Operation.*;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Objects;
import java.util.concurrent.Callable;
import java.util.function.Function;
import java.util.function.Supplier;
import org.higherkindedj.hkt.Unit;
import org.higherkindedj.hkt.io.internal.IOStep;
import org.higherkindedj.hkt.util.validation.Validation;

/**
 * Represents a computation that, when executed, can perform side effects and produce a value of
 * type {@code A}. The {@code IO} monad is a core pattern in functional programming for isolating
 * and managing side effects (e.g., network requests, file system operations, database calls,
 * console I/O) in a controlled manner.
 *
 * <p>An {@code IO<A>} instance does not perform any action when it's created. Instead, it acts as a
 * description or a "recipe" for a computation that will be executed only when explicitly
 * instructed, typically by calling {@link #unsafeRunSync()}. This deferred execution allows for
 * referential transparency and enables building complex effectful programs that remain testable and
 * composable.
 *
 * <p><b>Key Characteristics:</b>
 *
 * <ul>
 *   <li><b>Laziness:</b> Effects are not executed upon creation of an {@code IO} value, but only
 *       when explicitly run.
 *   <li><b>Purity:</b> Constructing and combining {@code IO} values are pure operations. The
 *       impurity (side effect) is deferred until execution.
 *   <li><b>Composability:</b> {@code IO} operations can be easily chained and combined using
 *       methods like {@link #map(Function)} and {@link #flatMap(Function)} to build more complex
 *       effectful workflows.
 *   <li><b>HKT Integration:</b> {@code IO<A>} directly extends {@link IOKind IOKind<A>}, making it
 *       a first-class participant in the Higher-Kinded-J HKT simulation. This means widen/narrow
 *       operations via {@link IOKindHelper} have zero runtime overhead (simple type-safe casts
 *       rather than wrapper object allocation).
 *   <li><b>Always a value:</b> a computation gives a value, never {@code null}. A step that
 *       produces {@code null} fails the computation with a {@link NullPointerException} naming that
 *       step. A computation with nothing to return gives {@link Unit#INSTANCE}, as {@link
 *       #fromRunnable(Runnable)} does.
 * </ul>
 *
 * <p><b>Example:</b>
 *
 * <pre>{@code
 * // Describes reading a line from the console
 * IO<String> readLine = IO.delay(() -> {
 *     System.out.print("Enter your name: ");
 *     return new java.util.Scanner(System.in).nextLine();
 * });
 *
 * // Describes printing a string to the console
 * IO<Unit> printLine(String message) {
 *     return IO.delay(() -> {
 *         System.out.println(message);
 *         return Unit.INSTANCE;
 *     });
 * }
 *
 * // Combine descriptions
 * IO<Unit> greetUser = readLine.flatMap(name ->
 *     printLine("Hello, " + name + "!")
 * );
 *
 * // Nothing has happened yet.
 * // To actually perform the I/O:
 * // greetUser.unsafeRunSync(); // This will prompt for input and then print the greeting.
 * }</pre>
 *
 * <p>The name {@code unsafeRunSync} highlights that executing the {@code IO} operation can have
 * side effects and, in a synchronous context, may block. In more advanced scenarios, {@code IO}
 * types often provide asynchronous execution methods (e.g., {@code unsafeRunAsync}).
 *
 * @param <A> The type of the value produced by the computation when it is executed. For {@code IO}
 *     actions that don't produce a meaningful value (e.g., printing to console), {@link Unit} is
 *     often used as the type parameter {@code A}.
 */
@FunctionalInterface
public interface IO<A> extends IOKind<A> {

  /**
   * Executes the described computation synchronously, potentially performing side effects and
   * returning a result of type {@code A}.
   *
   * <p>This method is typically called at the "end of the world" in an application, where the
   * declarative description of the program (built using {@code IO}) is finally interpreted and
   * executed.
   *
   * <p><b>Warning:</b> As the name suggests, calling this method can be "unsafe" in a purely
   * functional context because it triggers the actual side effects. If the computation involves
   * blocking operations, this method will block the calling thread. Any exceptions thrown by the
   * underlying computation will propagate out of this method.
   *
   * @return The result of the computation of type {@code A}. Never null. If {@code A} is {@link
   *     Unit}, this returns {@link Unit#INSTANCE}.
   */
  A unsafeRunSync();

  /**
   * Defers a call that may throw a checked exception. Each run calls it once. Unlike a supplier,
   * the callable can perform operations such as reading a file without a wrapper. {@link
   * #unsafeRunSync()} propagates the original exception without declaring it.
   *
   * @param callable the call to defer
   * @param <A> the result type
   * @return a deferred computation
   * @throws NullPointerException if the callable is null or, at execution, returns null
   * @since 0.7.0
   */
  static <A> IO<A> fromCallable(Callable<A> callable) {
    Objects.requireNonNull(callable, "callable must not be null");
    return () -> Objects.requireNonNull(callUnchecked(callable), "callable must not return null");
  }

  @SuppressWarnings("unchecked") // T is erased, preserving the exception for IOPath handlers.
  private static <A, T extends Throwable> A callUnchecked(Callable<A> callable) throws T {
    try {
      return callable.call();
    } catch (InterruptedException interrupt) {
      Thread.currentThread().interrupt();
      throw (T) interrupt;
    } catch (Exception failure) {
      throw (T) failure;
    }
  }

  /**
   * Creates an {@code IO<A>} instance that defers a computation described by the given {@link
   * Supplier}. The provided {@code Supplier} (often referred to as a "thunk") encapsulates the
   * effectful operation. It will only be executed when {@link #unsafeRunSync()} is called on the
   * resulting {@code IO} instance.
   *
   * <p>This is the primary way to lift an arbitrary block of code (especially one with side
   * effects) into an {@code IO} context, making it lazy and composable.
   *
   * @param thunk A {@link Supplier} that, when called, will execute the desired computation and
   *     produce a value of type {@code A}. Must not be null, and must not return null: a null
   *     result fails the computation with a {@link NullPointerException}.
   * @param <A> The type of the value produced by the thunk.
   * @return A new {@code IO<A>} instance representing the deferred computation. Never null.
   * @throws NullPointerException if {@code thunk} is null.
   */
  static <A> IO<A> delay(Supplier<A> thunk) {
    Validation.function().require(thunk, "thunk", DELAY);
    return () -> Objects.requireNonNull(thunk.get(), "thunk must not return null");
  }

  /**
   * Transforms the result of this {@code IO} computation using the provided mapping function {@code
   * f}, without altering its effectful nature. The original {@code IO} action is performed, and its
   * result is then passed to the function {@code f}. The entire operation remains deferred until
   * {@link #unsafeRunSync()} is called.
   *
   * <p>This is the Functor {@code map} operation for {@code IO}.
   *
   * <p>If this {@code IO} instance represents the computation {@code effectfulGetA()}, then {@code
   * map(f)} represents {@code effectfulGetA().thenApply(f)}.
   *
   * @param f A non-null function to apply to the result of this {@code IO} computation. It takes a
   *     value of type {@code A} and returns a value of type {@code B}, never null: a null result
   *     fails the computation with a {@link NullPointerException}.
   * @param <B> The type of the value produced by the mapping function and thus by the new {@code
   *     IO}.
   * @return A new {@code IO<B>} that, when run, will execute this {@code IO}'s computation and then
   *     apply the mapping function {@code f} to its result. Never null.
   * @throws NullPointerException if {@code f} is null.
   */
  default <B> IO<B> map(Function<? super A, ? extends B> f) {
    Validation.function().require(f, "f", MAP);
    // Through flatMap, so a long chain of maps runs in the run loop.
    return flatMap(
        a -> {
          B b = Objects.requireNonNull(f.apply(a), "f must not return null");
          return () -> b;
        });
  }

  /**
   * Composes this {@code IO} computation with another {@code IO}-producing function {@code f}. This
   * method allows sequencing of {@code IO} operations, where the next operation depends on the
   * result of the current one.
   *
   * <p>First, this {@code IO} computation is run (when the resulting {@code IO} is eventually run).
   * Its result (of type {@code A}) is then passed to the function {@code f}, which produces a new
   * {@code IO<B>}. This new {@code IO<B>} is then also run. The entire sequence is deferred.
   *
   * <p>This is the Monad {@code flatMap} (or {@code bind}) operation for {@code IO}. It is
   * essential for chaining operations that themselves produce {@code IO} values, ensuring that
   * effects are properly sequenced and encapsulated.
   *
   * @param f A non-null function that takes the result of this {@code IO} computation (type {@code
   *     A}) and returns a new {@code IO<B>} representing the next computation. The {@code IO}
   *     returned by this function must not be null.
   * @param <B> The type of the value produced by the {@code IO} returned by function {@code f}.
   * @return A new {@code IO<B>} that, when run, will execute this {@code IO}'s computation, apply
   *     function {@code f} to its result to get a new {@code IO}, and then execute that new {@code
   *     IO}. Never null.
   * @throws NullPointerException if {@code f} is null, or if {@code f} returns a null {@code IO}.
   */
  default <B> IO<B> flatMap(Function<? super A, ? extends IO<B>> f) {
    Validation.function().require(f, "f", FLAT_MAP);
    return IOStep.flatMap(this, f);
  }

  /**
   * Internal representation of a flatMap chain that evaluates iteratively to avoid stack overflow.
   *
   * @deprecated {@code flatMap} no longer builds one: an {@code IO} chain is now a step the run
   *     loop reads, which also runs an {@code IOPath}'s error handlers. Nothing outside the library
   *     could build one, so there is nothing to replace.
   */
  @Deprecated(since = "0.7.0", forRemoval = true)
  final class FlatMappedIO<A, B> implements IO<B> {
    private final IO<A> source;
    private final Function<? super A, ? extends IO<B>> f;

    FlatMappedIO(IO<A> source, Function<? super A, ? extends IO<B>> f) {
      this.source = source;
      this.f = f;
    }

    @Override
    @SuppressWarnings("unchecked")
    public B unsafeRunSync() {
      IO<?> current = this;
      Deque<Function<Object, IO<?>>> continuations = new ArrayDeque<>();

      while (true) {
        if (current instanceof FlatMappedIO<?, ?> fm) {
          continuations.push((Function<Object, IO<?>>) (Function<?, ?>) fm.f);
          current = fm.source;
        } else {
          Object result = current.unsafeRunSync();
          if (continuations.isEmpty()) {
            return (B) result;
          }
          IO<?> next = continuations.pop().apply(result);
          Validation.function().requireNonNullResult(next, "f", FLAT_MAP);
          current = next;
        }
      }
    }
  }

  /**
   * Creates an IO from a side-effecting Runnable. The IO will execute the runnable and return Unit.
   *
   * <p>This is the preferred way to lift side effects into IO when no return value is needed.
   *
   * <p><b>Example:</b>
   *
   * <pre>{@code
   * IO<Unit> print = IO.fromRunnable(() -> System.out.println("Hello"));
   * IO<Unit> sequence = print
   *     .flatMap(_ -> IO.fromRunnable(() -> System.out.println("World")));
   * }</pre>
   *
   * @param runnable The side effect to execute, must not be null
   * @return An IO<Unit> that executes the runnable
   * @throws NullPointerException if runnable is null
   */
  static IO<Unit> fromRunnable(Runnable runnable) {
    Validation.function().require(runnable, "runnable", FROM_RUNNABLE);
    return IO.delay(
        () -> {
          runnable.run();
          return Unit.INSTANCE;
        });
  }

  /**
   * Discards the result of this IO, replacing it with Unit. Useful for side-effecting operations
   * where the return value is not interesting.
   *
   * <p><b>Example:</b>
   *
   * <pre>{@code
   * IO<Integer> writeDb = database.write(data); // Returns row count
   * IO<Unit> justWrite = writeDb.asUnit(); // Discard the count
   * }</pre>
   *
   * @return An IO<Unit> that performs the same side effect but returns Unit
   */
  default IO<Unit> asUnit() {
    return this.map(a -> Unit.INSTANCE);
  }
}
