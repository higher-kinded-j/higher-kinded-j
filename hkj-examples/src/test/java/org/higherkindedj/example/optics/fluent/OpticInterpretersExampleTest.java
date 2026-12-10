// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.example.optics.fluent;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Instant;
import org.higherkindedj.example.optics.fluent.OpticInterpretersExample.MockingOpticInterpreter;
import org.higherkindedj.example.optics.fluent.model.Account;
import org.higherkindedj.example.optics.fluent.model.Transfer;
import org.higherkindedj.example.optics.fluent.model.TransferStatus;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("OpticInterpretersExample's mocking interpreter answers each read from its stub")
class OpticInterpretersExampleTest {

  private static final Transfer TRANSFER =
      new Transfer(
          "TXN-1",
          new Account("ACC-001", new BigDecimal("1000.00")),
          new Account("ACC-002", new BigDecimal("500.00")),
          new BigDecimal("100.00"),
          TransferStatus.PENDING,
          Instant.EPOCH);

  @Test
  @DisplayName("a stubbed balance short of the amount fails the transfer")
  void stubbedShortBalanceFailsTheTransfer() {
    MockingOpticInterpreter mocker = new MockingOpticInterpreter(_ -> new BigDecimal("50.00"));

    Transfer result = mocker.run(OpticInterpretersExample.checkedTransactionProgram(TRANSFER));

    assertThat(result.status()).isEqualTo(TransferStatus.FAILED);
    assertThat(result.fromAccount().balance()).isEqualByComparingTo("1000.00");
    assertThat(mocker.getLog())
        .containsExactly("GET -> 50.00 (stubbed; the source holds 1000.00)", "SET -> FAILED");
  }

  @Test
  @DisplayName("a stubbed balance that covers the amount runs the transfer's writes for real")
  void stubbedCoveringBalanceRunsTheTransfer() {
    MockingOpticInterpreter mocker = new MockingOpticInterpreter(_ -> new BigDecimal("999999.99"));

    Transfer result = mocker.run(OpticInterpretersExample.checkedTransactionProgram(TRANSFER));

    assertThat(result.status()).isEqualTo(TransferStatus.COMPLETED);
    assertThat(result.fromAccount().balance()).isEqualByComparingTo("900.00");
    assertThat(result.toAccount().balance()).isEqualByComparingTo("600.00");
    assertThat(mocker.getLog())
        .containsExactly(
            "GET -> 999999.99 (stubbed; the source holds 1000.00)",
            "SET -> PROCESSING",
            "MODIFY -> 900.00",
            "MODIFY -> 600.00",
            "SET -> COMPLETED");
  }
}
