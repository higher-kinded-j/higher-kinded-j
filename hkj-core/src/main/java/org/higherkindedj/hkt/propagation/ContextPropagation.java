// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.propagation;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;

/**
 * The {@link ScopedValue} keys whose bindings a forked task carries from the thread that forks it.
 *
 * <p>{@code Par}, {@code Scope}, {@code VStreamPar.parEvalMap} and the Path operations built on
 * them ({@code parZipWith}, a parallel {@code ForPath} step, {@code traverseWith}) fork their tasks
 * onto virtual threads. A fork reads each registered key as the forking thread has it bound at the
 * moment of the fork. A key that is not registered reads as unbound in the fork: {@code get()}
 * throws {@code NoSuchElementException}, and {@code orElse} and {@code isBound()} take the unbound
 * branch.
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
 * <p>The request and security contexts register their own keys. The registry is one for the whole
 * JVM, registering is thread-safe and a key registers once however often it is given. A key stays
 * registered, so register keys held in {@code static final} fields, not ones made for each call.
 *
 * <p>An engine that inherits every binding, as the {@code hkj-structured-jdk25} module's does on
 * JDK 25, has no need of the registry: its forks see unregistered keys too.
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
    for (ScopedValue<?> key : keys) {
      Objects.requireNonNull(key, "a key to register must not be null");
    }
    KEYS.updateAndGet(
        registered -> {
          List<ScopedValue<?>> grown = new ArrayList<>(registered);
          for (ScopedValue<?> key : keys) {
            if (!grown.contains(key)) {
              grown.add(key);
            }
          }
          return List.copyOf(grown);
        });
  }

  /**
   * The registered keys, in the order they were registered, for an engine to read when it forks.
   *
   * @return an unmodifiable list of the keys registered so far
   */
  public static List<ScopedValue<?>> keys() {
    return KEYS.get();
  }
}
