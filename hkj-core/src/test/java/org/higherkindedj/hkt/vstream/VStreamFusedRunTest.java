// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.vstream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;

import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("A run of map and filter calls")
class VStreamFusedRunTest {

  @Test
  @DisplayName("30,000 alternating calls run without overflowing the stack")
  void deepAlternatingRun() {
    VStream<Integer> run = VStream.of(1);
    for (int i = 0; i < 30_000; i++) {
      run = i % 2 == 0 ? run.map(n -> n + 1) : run.filter(n -> n > 0);
    }

    assertThat(run.toList().run()).isEqualTo(List.of(15_001));
  }

  @Test
  @DisplayName("branches leave the shared run and each other unchanged")
  void branchesShareWithoutMutating() {
    VStream<Integer> shared = VStream.of(1, 2, 3, 4, 5).map(n -> n + 1).filter(n -> n % 2 == 0);
    VStream<Integer> mapped = shared.map(n -> n * 10);
    VStream<Integer> filtered = shared.filter(n -> n > 2);

    assertThat(mapped.toList().run()).isEqualTo(List.of(20, 40, 60));
    assertThat(filtered.toList().run()).isEqualTo(List.of(4, 6));
    assertThat(shared.toList().run()).isEqualTo(List.of(2, 4, 6));
  }

  @Test
  @DisplayName("null functions and predicates fail when the run is built")
  void nullArgumentsFailImmediately() {
    VStream<Integer> run = VStream.of(1).map(n -> n + 1).filter(n -> n > 0);

    assertThatNullPointerException()
        .isThrownBy(() -> run.map(null))
        .withMessage("f must not be null");
    assertThatNullPointerException()
        .isThrownBy(() -> run.filter(null))
        .withMessage("predicate must not be null");
  }
}
