// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.propagation;

import static org.assertj.core.api.Assertions.assertThat;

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
  @DisplayName("a key registers once, however often it is given")
  void registersOnce() {
    ScopedValue<String> key = ScopedValue.newInstance();

    ContextPropagation.register(key, key);
    ContextPropagation.register(key);

    assertThat(ContextPropagation.keys()).containsOnlyOnce(key);
  }
}
