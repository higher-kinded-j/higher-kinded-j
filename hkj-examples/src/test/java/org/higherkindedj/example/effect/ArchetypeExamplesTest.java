// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.example.effect;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Collections;
import java.util.List;
import org.higherkindedj.example.effect.ArchetypeExamples.Message;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Holds what the Stack Archetypes page says of counting a support ticket's messages. */
@DisplayName("counting the messages in a support ticket")
class ArchetypeExamplesTest {

  private static final Message REPLY = new Message("a reply", List.of());

  @Test
  @DisplayName("counts every message in a tree that branches")
  void countsABranchingTree() {
    Message ticket =
        new Message("the ticket", List.of(new Message("an answer", List.of(REPLY, REPLY)), REPLY));

    assertThat(ArchetypeExamples.countMessages(ticket).run()).isEqualTo(5);
  }

  @Test
  @DisplayName("counts replies 100,000 levels deep without overflowing the stack")
  void countsADeepTree() {
    Message ticket = ArchetypeExamples.conversation(100_000);

    assertThat(ArchetypeExamples.countMessages(ticket).run()).isEqualTo(100_000);
  }

  @Test
  @DisplayName("counts 100,000 replies to one message without overflowing the stack")
  void countsAWideTree() {
    Message ticket = new Message("the ticket", Collections.nCopies(100_000, REPLY));

    assertThat(ArchetypeExamples.countMessages(ticket).run()).isEqualTo(100_001);
  }
}
