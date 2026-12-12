// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.structured;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;
import org.higherkindedj.hkt.vtask.Par;
import org.higherkindedj.hkt.vtask.ScopeJoiner;
import org.higherkindedj.hkt.vtask.VTask;
import org.higherkindedj.hkt.vtask.spi.ScopeEngine;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("StructuredScopeEngine")
@SuppressWarnings("preview")
class StructuredScopeEngineTest {

  private static final ScopedValue<String> UNREGISTERED = ScopedValue.newInstance();

  @Test
  @DisplayName("is the engine in use when the module is on the path")
  void isTheEngineInUse() {
    assertThat(ScopeEngine.current()).isInstanceOf(StructuredScopeEngine.class);
  }

  @Test
  @DisplayName("a fork inherits a binding of a key nobody registered")
  void forkInheritsUnregisteredBinding() throws Throwable {
    VTask<String> seen = Par.map2(VTask.of(UNREGISTERED::get), VTask.succeed(1), (s, n) -> s);
    String result = ScopedValue.where(UNREGISTERED, "bound").call(seen::run);
    assertThat(result).isEqualTo("bound");
  }

  @Test
  @DisplayName("StructuredJoiners.of gives a ScopeJoiner to a scope the caller opens")
  void joinerInterop() throws Exception {
    ScopeJoiner<BigDecimal, List<BigDecimal>> everyQuote = ScopeJoiner.allSucceed();

    assertThat(StructuredBook.twoQuotesByHand(everyQuote))
        .containsExactly(new BigDecimal("7.99"), new BigDecimal("6.50"));
    // The policy holds no scope's state, so a second scope joins the same way
    assertThat(StructuredBook.twoQuotesByHand(everyQuote)).hasSize(2);
  }
}
