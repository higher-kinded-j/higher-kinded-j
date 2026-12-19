// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.propagation;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;

/**
 * The context a forked task carries from the thread that forks it: the bindings of registered
 * {@link ScopedValue} keys, and the values of registered thread-locals.
 *
 * <p>{@code Par}, {@code Scope}, {@code VStreamPar.parEvalMap} and every Path operation built on
 * them, such as {@code VTaskPath.zipWith} and {@code race}, a parallel {@code ForPath} step and
 * {@code traverseWith}, fork their tasks onto virtual threads. A fork reads each registered key as
 * the forking thread has it bound at the moment of the fork. A key that is not registered reads as
 * unbound in the fork: {@code get()} throws {@code NoSuchElementException}, and {@code orElse} and
 * {@code isBound()} take the unbound branch.
 *
 * <p>Register a key once, in the static initialiser of the class that declares it, so no binding of
 * it can exist before it is registered:
 *
 * <pre>{@code
 * static final ScopedValue<String> CUSTOMER = ScopedValue.newInstance();
 *
 * static {
 *   ContextPropagation.register(CUSTOMER);
 * }
 * }</pre>
 *
 * <p>The request and security contexts register their own keys, and the library registers its own.
 * The registry is one for the whole JVM, registering is thread-safe and a key registers once
 * however often it is given. A key stays registered, so register keys held in {@code static final}
 * fields, not ones made for each call.
 *
 * <p>A value a thread holds outside a {@code ScopedValue}, such as the logging MDC, is in a {@link
 * ThreadLocal}, often behind a library's own methods. A fork does not see it unless it is
 * registered with {@link #registerThreadLocal(Supplier, Consumer, Runnable)}, which reads it on the
 * forking thread, sets it on the fork's thread around the task, and puts back afterwards what that
 * thread held:
 *
 * <pre>{@code
 * // At start-up; closing it stops forks carrying the MDC
 * ContextPropagation.Registration mdcInForks =
 *     ContextPropagation.registerThreadLocal(
 *         MDC::getCopyOfContextMap, MDC::setContextMap, MDC::clear);
 * }</pre>
 *
 * <p>Closing the {@link Registration} stops forks carrying the value, so a registration can last as
 * long as whatever made it, such as an application context.
 *
 * <p>An engine that inherits every binding, as the {@code hkj-structured-jdk25} module's does on
 * JDK 25, has no need of the keys: its forks see unregistered keys too. It carries the registered
 * thread-locals as the default engine does.
 *
 * <p>The Spring Boot starter uses the registry with any engine. It runs a {@code VTaskPath} or a
 * {@code VStreamPath} that a controller returns on a thread of its own, and carries the registered
 * keys and thread-locals from the request's thread to that one.
 *
 * <p>The name is this library's own; it has nothing to do with Micrometer's context-propagation
 * library.
 */
public final class ContextPropagation {

  // Each list is replaced, never changed, so a fork reads one consistent list without a lock
  private static final AtomicReference<List<ScopedValue<?>>> KEYS =
      new AtomicReference<>(List.of());
  private static final AtomicReference<List<Registration>> THREAD_LOCALS =
      new AtomicReference<>(List.of());

  private ContextPropagation() {}

  /**
   * Makes forks carry the bindings of these keys.
   *
   * @param keys the keys to register; none may be null
   * @throws NullPointerException if {@code keys} or any key is null
   */
  public static void register(ScopedValue<?>... keys) {
    Objects.requireNonNull(keys, "keys must not be null");
    // Copied first, so a caller that changes its array cannot change what is registered
    List<ScopedValue<?>> adding = new ArrayList<>(keys.length);
    for (ScopedValue<?> key : keys) {
      adding.add(Objects.requireNonNull(key, "a key to register must not be null"));
    }
    KEYS.updateAndGet(
        registered -> {
          List<ScopedValue<?>> grown = new ArrayList<>(registered);
          for (ScopedValue<?> key : adding) {
            if (!grown.contains(key)) {
              grown.add(key);
            }
          }
          return grown.size() == registered.size() ? registered : List.copyOf(grown);
        });
  }

  /**
   * Makes forks carry the value of this thread-local, until the registration is closed.
   *
   * <p>The same as {@link #registerThreadLocal(Supplier, Consumer, Runnable)} with {@code
   * threadLocal::get}, {@code threadLocal::set} and {@code threadLocal::remove}. It suits a
   * thread-local with no initial value, whose value is immutable or safe to share, since each fork
   * holds the very object the forking thread holds. Its {@code get} makes the initial value of a
   * thread-local that has one, so that value is carried every time, and every fork shares it. For
   * such a thread-local, or one that holds a mutable value, give the three functions instead, with
   * a {@code read} that gives null while the value is still the initial one, such as an empty map,
   * and copies a mutable value.
   *
   * <p>An {@link InheritableThreadLocal} needs no registering: a fork's thread inherits its value
   * when it starts.
   *
   * @param threadLocal the thread-local whose value forks carry; must not be null
   * @param <V> the type of its value
   * @return the registration, which stops forks carrying the value when closed
   * @throws NullPointerException if {@code threadLocal} is null
   */
  public static <V extends @Nullable Object> Registration registerThreadLocal(
      ThreadLocal<V> threadLocal) {
    Objects.requireNonNull(threadLocal, "threadLocal must not be null");
    return registerThreadLocal(threadLocal::get, threadLocal::set, threadLocal::remove);
  }

  /**
   * Makes forks carry a value a thread holds outside a {@link ScopedValue}, until the registration
   * is closed.
   *
   * <p>On the forking thread, at the moment of the fork, {@code read} gives the value; when it
   * gives null, the fork carries nothing for this registration. On the fork's thread, {@code read}
   * gives the value that thread holds, then {@code write} sets the forking thread's value before
   * the task runs. When the task ends, however it ends, {@code write} puts back what {@code read}
   * gave on that thread, or {@code clear} runs when it gave null. A {@code write} that throws is
   * taken to have set nothing: what it changed before it threw is not put back.
   *
   * <p>{@code read} must give null, not make a value, when the thread holds none. One that makes a
   * value, as Spring Security's {@code SecurityContextHolder.getContext} and the {@code get} of a
   * {@link ThreadLocal#withInitial} thread-local do, is carried every time, and leaves the value it
   * made on the fork's thread.
   *
   * <p>Each fork holds the very object that {@code read} gave on the forking thread, uncopied. A
   * {@code read} that gives the thread's own object, as a thread-local's {@code get} does, makes
   * the forks and the forking thread share it, so a change one makes is the others' too. For a
   * mutable value, give a {@code read} that copies it, as SLF4J's {@code MDC::getCopyOfContextMap}
   * does.
   *
   * <p>An exception from {@code read} on the forking thread reaches the code that forks. One from
   * {@code read} or {@code write} on the fork's thread fails the fork, after the values already set
   * are put back. One from putting a value back fails the fork when the task succeeded, and a
   * forked {@code VResultPath} that ends in a {@code Left} counts as having succeeded. When the
   * task failed, it is added to that failure as suppressed, as try-with-resources does, so a
   * failure that keeps no suppressed exception, such as a {@code StackOverflowError} or {@code
   * OutOfMemoryError} the JVM raises, is thrown without it.
   *
   * <p>The registry is one for the whole JVM, so a registration made for one application context
   * reaches the forks of every other until it is closed. Each call registers anew, and gives a
   * registration of its own: one value registered twice is carried twice. Forks carry the values in
   * the order they were registered, and put them back in the reverse order. A registration nobody
   * closes lasts as long as the JVM, as a registered key does.
   *
   * @param read gives the running thread's value, or null when it holds none; must not be null
   * @param write sets the running thread's value; must not be null
   * @param clear leaves the running thread holding no value; must not be null
   * @param <V> the type of the value
   * @return the registration, which stops forks carrying the value when closed
   * @throws NullPointerException if {@code read}, {@code write} or {@code clear} is null
   */
  public static <V> Registration registerThreadLocal(
      Supplier<? extends @Nullable V> read, Consumer<? super V> write, Runnable clear) {
    Objects.requireNonNull(read, "read must not be null");
    Objects.requireNonNull(write, "write must not be null");
    Objects.requireNonNull(clear, "clear must not be null");
    Registration registration = new Registration(new ThreadLocalAccessor<>(read, write, clear));
    THREAD_LOCALS.updateAndGet(
        registered -> {
          List<Registration> grown = new ArrayList<>(registered);
          grown.add(registration);
          return List.copyOf(grown);
        });
    return registration;
  }

  /**
   * Gives a task that runs {@code task} with every registered key bound, and every registered
   * thread-local set, as the calling thread has them now. An engine calls this on the forking
   * thread, and forks what it gives. The values are read once, here, so each run of the task it
   * gives sets the same objects.
   *
   * <p>The task it gives throws what a registered thread-local's {@code read} or {@code write}
   * throws on the running thread, before {@code task} runs, and what putting a value back throws
   * afterwards, as {@link #registerThreadLocal(Supplier, Consumer, Runnable)} says. To tell those
   * from the task's own failure, note in the task that it began and that it returned: a failure
   * before it began comes from a value that could not be set, and one after it returned from a
   * value that could not be put back.
   *
   * @param task the task a subtask is to run; must not be null
   * @param <U> the type of the task's result
   * @return {@code task} itself when the calling thread has no registered key bound and holds no
   *     registered thread-local's value, or a task that binds and sets each one around it
   * @throws NullPointerException if {@code task} is null
   * @see #carryingKeys
   */
  public static <U extends @Nullable Object> Callable<U> carrying(Callable<U> task) {
    Objects.requireNonNull(task, "task must not be null");
    ScopedValue.Carrier carrier = boundKeys();
    CarriedValues values = CarriedValues.read(THREAD_LOCALS.get());
    // The values are set inside the bindings, so a write or a clear sees the keys, as on an engine
    // whose subtasks inherit the bindings
    Callable<U> valued = values == null ? task : () -> values.around(task);
    return carrier == null ? valued : bindingAround(carrier, valued);
  }

  /**
   * Gives a task that runs {@code task} with every registered key bound as the calling thread has
   * it bound now, and sets no registered thread-local. Binding a key cannot fail, where setting a
   * thread-local can, so this suits work that must run even when {@link #carrying} would fail it,
   * such as the answer to a request whose thread-locals could not be set on the answering thread.
   * An engine forks what {@link #carrying} gives, not this.
   *
   * @param task the task to run on another thread; must not be null
   * @param <U> the type of the task's result
   * @return {@code task} itself when the calling thread has no registered key bound, or a task that
   *     binds each one around it
   * @throws NullPointerException if {@code task} is null
   */
  public static <U extends @Nullable Object> Callable<U> carryingKeys(Callable<U> task) {
    Objects.requireNonNull(task, "task must not be null");
    ScopedValue.Carrier carrier = boundKeys();
    return carrier == null ? task : bindingAround(carrier, task);
  }

  // The bindings of the registered keys the calling thread has bound, or null when it has none
  private static ScopedValue.@Nullable Carrier boundKeys() {
    ScopedValue.Carrier carrier = null;
    for (ScopedValue<?> key : KEYS.get()) {
      if (key.isBound()) {
        carrier = bound(carrier, key);
      }
    }
    return carrier;
  }

  private static <V> ScopedValue.Carrier bound(
      ScopedValue.@Nullable Carrier carrier, ScopedValue<V> key) {
    return carrier == null ? ScopedValue.where(key, key.get()) : carrier.where(key, key.get());
  }

  private static <U extends @Nullable Object> Callable<U> bindingAround(
      ScopedValue.Carrier carrier, Callable<U> task) {
    return () -> carrier.call(task::call);
  }

  // The registered keys, in the order they were registered; unmodifiable
  static List<ScopedValue<?>> keys() {
    return KEYS.get();
  }

  // The open registrations of thread-locals, in the order they were made; unmodifiable
  static List<Registration> threadLocals() {
    return THREAD_LOCALS.get();
  }

  /**
   * A thread-local whose value forks carry, from {@link #registerThreadLocal}. Closing it stops
   * them carrying it.
   */
  public static final class Registration implements AutoCloseable {

    private final ThreadLocalAccessor<?> accessor;

    private Registration(ThreadLocalAccessor<?> accessor) {
      this.accessor = accessor;
    }

    ThreadLocalAccessor<?> accessor() {
      return accessor;
    }

    /**
     * Stops forks carrying this value. A fork already made keeps the value it took. Closing again
     * does nothing.
     */
    @Override
    public void close() {
      THREAD_LOCALS.updateAndGet(
          registered -> {
            List<Registration> shrunk = new ArrayList<>(registered);
            // By identity: a registration is equal to itself alone
            return shrunk.remove(this) ? List.copyOf(shrunk) : registered;
          });
    }
  }
}
