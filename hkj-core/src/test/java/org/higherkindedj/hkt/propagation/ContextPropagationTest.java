// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.propagation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicReference;
import org.higherkindedj.hkt.context.RequestContext;
import org.higherkindedj.hkt.context.SecurityContext;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("ContextPropagation: the keys a fork carries")
class ContextPropagationTest {

  @Test
  @DisplayName("the request and security contexts register their own keys")
  void contextsRegisterTheirKeys() {
    // Naming a key initialises its class, which is when it registers, so the keys are named
    // before the registered ones are read
    List<ScopedValue<?>> named =
        List.of(
            RequestContext.TRACE_ID,
            RequestContext.DEADLINE,
            SecurityContext.PRINCIPAL,
            SecurityContext.SESSION_ID);

    assertThat(ContextPropagation.keys()).containsAll(named);
  }

  @Test
  @DisplayName("a key registers once, however often it is given, after those before it")
  void registersOnce() {
    ScopedValue<String> first = ScopedValue.newInstance();
    ScopedValue<String> second = ScopedValue.newInstance();

    ContextPropagation.register(first, first);
    ContextPropagation.register(second, first);

    assertThat(ContextPropagation.keys())
        .containsOnlyOnce(first)
        .containsSubsequence(first, second);
  }

  @Test
  @DisplayName("the keys cannot be changed through the list, which a later register replaces")
  void keysAreASnapshot() {
    List<ScopedValue<?>> before = ContextPropagation.keys();
    ScopedValue<String> key = ScopedValue.newInstance();

    assertThatThrownBy(before::clear).isInstanceOf(UnsupportedOperationException.class);
    assertThatThrownBy(() -> before.add(key)).isInstanceOf(UnsupportedOperationException.class);

    ContextPropagation.register(key);

    assertThat(before).doesNotContain(key);
    assertThat(ContextPropagation.keys()).contains(key);
  }

  @Test
  @DisplayName("a null key is refused by name, and registers nothing given with it")
  void refusesNull() {
    ScopedValue<String> key = ScopedValue.newInstance();

    assertThatThrownBy(() -> ContextPropagation.register(key, null))
        .isInstanceOf(NullPointerException.class)
        .hasMessage("a key to register must not be null");
    assertThatThrownBy(() -> ContextPropagation.register((ScopedValue<?>[]) null))
        .isInstanceOf(NullPointerException.class)
        .hasMessage("keys must not be null");
    assertThat(ContextPropagation.keys()).doesNotContain(key);
  }

  @Test
  @DisplayName("registering nothing new leaves the registered keys as they are")
  void registeringAgainChangesNothing() {
    ScopedValue<String> key = ScopedValue.newInstance();
    ContextPropagation.register(key);
    List<ScopedValue<?>> before = ContextPropagation.keys();

    ContextPropagation.register(key);
    ContextPropagation.register();

    assertThat(ContextPropagation.keys()).isSameAs(before);
  }

  @Test
  @DisplayName("carrying gives the task itself when no registered key is bound")
  void carryingNothingGivesTheTask() {
    Callable<String> task = () -> "a";

    assertThat(ContextPropagation.carrying(task)).isSameAs(task);
  }

  @Test
  @DisplayName("carrying binds each registered key as the calling thread has it, and no other")
  void carryingBindsRegisteredKeys() throws Exception {
    ScopedValue<String> unregistered = ScopedValue.newInstance();
    Callable<String> task =
        () ->
            RequestContext.TRACE_ID.get()
                + "/"
                + RequestContext.TENANT_ID.get()
                + "/"
                + unregistered.isBound();

    Callable<? extends String> carried =
        ScopedValue.where(RequestContext.TRACE_ID, "req-7")
            .where(RequestContext.TENANT_ID, "acme")
            .where(unregistered, "left behind")
            .call(() -> ContextPropagation.carrying(task));

    // Run on a thread that has nothing bound, as a fork is
    AtomicReference<@Nullable String> seen = new AtomicReference<>();
    Thread fork =
        Thread.ofVirtual()
            .start(
                () -> {
                  try {
                    seen.set(carried.call());
                  } catch (Exception e) {
                    seen.set(e.toString());
                  }
                });
    fork.join();

    assertThat(seen.get()).isEqualTo("req-7/acme/false");
  }

  @Test
  @DisplayName("carrying refuses a null task by name")
  void carryingRefusesNull() {
    assertThatThrownBy(() -> ContextPropagation.carrying(null))
        .isInstanceOf(NullPointerException.class)
        .hasMessage("task must not be null");
  }
}
