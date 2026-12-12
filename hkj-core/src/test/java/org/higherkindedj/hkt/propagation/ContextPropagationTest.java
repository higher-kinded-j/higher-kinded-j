// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.propagation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.higherkindedj.hkt.context.RequestContext;
import org.higherkindedj.hkt.context.SecurityContext;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("ContextPropagation: the keys a fork carries")
class ContextPropagationTest {

  @Test
  @DisplayName("the request and security contexts register their own keys")
  void contextsRegisterTheirKeys() {
    // Naming a key initialises its class, which is when it registers
    assertThat(ContextPropagation.keys())
        .contains(RequestContext.TRACE_ID, RequestContext.DEADLINE)
        .contains(SecurityContext.PRINCIPAL, SecurityContext.SESSION_ID);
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
}
