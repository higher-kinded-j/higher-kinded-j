// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.propagation;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicReference;
import org.jspecify.annotations.Nullable;

/**
 * The {@link ScopedValue} keys whose bindings a forked task carries from the thread that forks it.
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
 * <p>An engine that inherits every binding, as the {@code hkj-structured-jdk25} module's does on
 * JDK 25, has no need of the registry: its forks see unregistered keys too.
 *
 * <p>The Spring Boot starter uses the registry with any engine. It runs a {@code VTaskPath} or a
 * {@code VStreamPath} that a controller returns on a thread of its own, and carries these keys from
 * the request's thread to that one.
 *
 * <p>The name is this library's own; it has nothing to do with Micrometer's context-propagation
 * library.
 */
public final class ContextPropagation {

  // Replaced, never changed, so a fork reads one consistent list without a lock
  private static final AtomicReference<List<ScopedValue<?>>> KEYS =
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
   * Gives a task that runs {@code task} with every registered key bound as the calling thread has
   * it bound now. An engine whose subtasks do not inherit bindings calls this on the forking
   * thread, and forks what it gives.
   *
   * @param task the task a subtask is to run; must not be null
   * @param <U> the type of the task's result
   * @return {@code task} itself when the calling thread has no registered key bound, or a task that
   *     binds each one around it
   * @throws NullPointerException if {@code task} is null
   */
  public static <U extends @Nullable Object> Callable<U> carrying(Callable<U> task) {
    Objects.requireNonNull(task, "task must not be null");
    ScopedValue.Carrier carrier = null;
    for (ScopedValue<?> key : KEYS.get()) {
      if (key.isBound()) {
        carrier = bound(carrier, key);
      }
    }
    if (carrier == null) {
      return task;
    }
    ScopedValue.Carrier carried = carrier;
    return () -> carried.call(task::call);
  }

  private static <V> ScopedValue.Carrier bound(
      ScopedValue.@Nullable Carrier carrier, ScopedValue<V> key) {
    return carrier == null ? ScopedValue.where(key, key.get()) : carrier.where(key, key.get());
  }

  // The registered keys, in the order they were registered; unmodifiable
  static List<ScopedValue<?>> keys() {
    return KEYS.get();
  }
}
