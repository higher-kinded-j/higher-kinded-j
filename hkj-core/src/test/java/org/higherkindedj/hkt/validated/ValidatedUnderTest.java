// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.validated;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;
import static org.higherkindedj.hkt.assertions.ValidatedAssert.assertThatValidated;

import java.util.Arrays;
import java.util.List;
import org.higherkindedj.hkt.nonemptylist.NonEmptyList;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("Validated.under and Validated.traverse locate a child's errors")
class ValidatedUnderTest {
  private static Validated<NonEmptyList<FieldError>, String> badRule() {
    return Validated.invalid(
        NonEmptyList.of(FieldError.of("blank").at("key"), FieldError.of("missing").at("value")));
  }

  @Test
  void prefixesEveryErrorInOrderJustLikeField() {
    var child = badRule();
    var result = Validated.under("rule", child);
    assertThatValidated(result).hasFieldErrors("rule.key: blank", "rule.value: missing");
    assertThat(result).isEqualTo(Validated.fields().field("rule", child).apply(rule -> rule));
  }

  @Test
  void nestsAnIndexUnderAName() {
    assertThatValidated(Validated.under("overrides", Validated.under(2, badRule())))
        .hasFieldErrors("overrides.2.key: blank", "overrides.2.value: missing");
  }

  @Test
  void preservesAValidChild() {
    var child = Validated.<FieldError, String>validNel("ok");
    assertThat(Validated.under("rule", child)).isEqualTo(child);
    assertThat(Validated.under(0, child)).isEqualTo(child);
  }

  @Test
  void collectsAllErrorsAtTheirOriginalPositionsInsideAField() {
    var result =
        Validated.fields()
            .field(
                "overrides",
                Validated.traverse(
                    List.of("", "ok", ""),
                    (String s) -> s.isEmpty() ? badRule() : Validated.validNel(s)))
            .apply(rules -> rules);
    assertThatValidated(result)
        .hasFieldErrors(
            "overrides.0.key: blank", "overrides.0.value: missing",
            "overrides.2.key: blank", "overrides.2.value: missing");
  }

  private static Validated<NonEmptyList<FieldError>, Integer> length(String s) {
    return Validated.validNel(s.length());
  }

  @Test
  void returnsCheckedValuesInOrder() {
    assertThat(Validated.traverse(List.of("abc", "x"), ValidatedUnderTest::length).get())
        .containsExactly(3, 1);
    assertThat(Validated.traverse(List.of(), ValidatedUnderTest::length).get()).isEmpty();
  }

  @Test
  void locatesANullElementWithoutCallingTheCheckOnIt() {
    assertThatValidated(Validated.traverse(Arrays.asList("abc", null), ValidatedUnderTest::length))
        .hasFieldErrors("1: must not be null");
  }

  @Test
  void rejectsANegativePosition() {
    assertThatIllegalArgumentException()
        .isThrownBy(() -> Validated.under(-1, badRule()))
        .withMessageContaining("-1");
  }

  @Test
  void namesEachNullArgument() {
    assertThatNullPointerException()
        .isThrownBy(() -> Validated.under(null, badRule()))
        .withMessageContaining("segment");
    assertThatNullPointerException()
        .isThrownBy(() -> Validated.under(null, Validated.<FieldError, String>validNel("ok")))
        .withMessageContaining("segment");
    assertThatNullPointerException()
        .isThrownBy(() -> Validated.under("rule", null))
        .withMessageContaining("child");
    assertThatNullPointerException()
        .isThrownBy(() -> Validated.under(0, null))
        .withMessageContaining("child");
    assertThatNullPointerException()
        .isThrownBy(() -> Validated.traverse(null, ValidatedUnderTest::length))
        .withMessageContaining("items");
    assertThatNullPointerException()
        .isThrownBy(() -> Validated.traverse(List.of("a"), null))
        .withMessageContaining("check");
  }
}
