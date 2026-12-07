// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.web.returnvalue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("DefaultErrorStatusCodeStrategy")
class DefaultErrorStatusCodeStrategyTest {

  record UserNotFoundError(String id) {}

  record DuplicateError(String id) {}

  @Test
  @DisplayName("null mappings argument is treated as empty")
  void nullMappingsTreatedAsEmpty() {
    DefaultErrorStatusCodeStrategy strategy = new DefaultErrorStatusCodeStrategy(null);
    assertThat(strategy.mappings()).isEmpty();
    assertThat(strategy.statusCodeFor(new DuplicateError("x"), 418)).isEqualTo(418);
  }

  @Test
  @DisplayName("Empty mappings falls through to heuristics")
  void emptyFallsThroughToHeuristics() {
    DefaultErrorStatusCodeStrategy strategy = new DefaultErrorStatusCodeStrategy(Map.of());
    assertThat(strategy.statusCodeFor(new UserNotFoundError("x"), 500)).isEqualTo(404);
  }

  @Test
  @DisplayName("Mapping overrides heuristic")
  void mappingOverridesHeuristic() {
    DefaultErrorStatusCodeStrategy strategy =
        new DefaultErrorStatusCodeStrategy(Map.of("UserNotFoundError", 410));
    assertThat(strategy.statusCodeFor(new UserNotFoundError("x"), 500)).isEqualTo(410);
  }

  @Test
  @DisplayName("Constructor takes a defensive copy")
  void defensiveCopy() {
    Map<String, Integer> mutable = new HashMap<>();
    mutable.put("UserNotFoundError", 410);
    DefaultErrorStatusCodeStrategy strategy = new DefaultErrorStatusCodeStrategy(mutable);

    mutable.put("UserNotFoundError", 999);
    mutable.put("AnotherError", 500);

    assertThat(strategy.statusCodeFor(new UserNotFoundError("x"), 500)).isEqualTo(410);
    assertThat(strategy.mappings()).containsOnlyKeys("UserNotFoundError");
  }

  @Test
  @DisplayName("mappings() view is immutable")
  void mappingsViewImmutable() {
    DefaultErrorStatusCodeStrategy strategy = new DefaultErrorStatusCodeStrategy(Map.of("X", 418));
    assertThatThrownBy(() -> strategy.mappings().put("Y", 2))
        .isInstanceOf(UnsupportedOperationException.class);
  }

  @Test
  @DisplayName("Unmatched error returns supplied default")
  void unmatchedReturnsDefault() {
    DefaultErrorStatusCodeStrategy strategy = new DefaultErrorStatusCodeStrategy(Map.of("X", 418));
    assertThat(strategy.statusCodeFor(new DuplicateError("x"), 422)).isEqualTo(422);
  }

  @Test
  @DisplayName("An entry outside 100 to 999 is refused when the table is built, naming the entry")
  void entryOutsideTheRangeRefused() {
    assertThatThrownBy(() -> new DefaultErrorStatusCodeStrategy(Map.of("CardDeclined", 4220)))
        .isInstanceOf(IllegalStateException.class)
        .hasMessage(
            "hkj.web.error-status-mappings.CardDeclined is 4220, but a status code is a"
                + " three-digit number from 100 to 999");
  }

  @Test
  @DisplayName("The ends of the range are accepted")
  void endsOfTheRangeAccepted() {
    DefaultErrorStatusCodeStrategy strategy =
        new DefaultErrorStatusCodeStrategy(Map.of("Low", 100, "High", 999));

    assertThat(strategy.mappings()).containsEntry("Low", 100).containsEntry("High", 999);
  }

  /** A non-final class: a value may be a subclass, which the table reads by its own names. */
  static class OpenError {}

  @Test
  @DisplayName("A final type's answer is the one statusCodeFor gives its values")
  void finalTypeAnswerMatchesTheValue() {
    DefaultErrorStatusCodeStrategy strategy =
        new DefaultErrorStatusCodeStrategy(Map.of("DuplicateError", 409));

    assertThat(strategy.statusCodeForType(DuplicateError.class, 500))
        .isEqualTo(ErrorTypeStatus.fixed(strategy.statusCodeFor(new DuplicateError("x"), 500)))
        .isEqualTo(ErrorTypeStatus.fixed(409));
    assertThat(strategy.statusCodeForType(UserNotFoundError.class, 500))
        .isEqualTo(ErrorTypeStatus.fixed(404));
    assertThat(strategy.statusCodeForType(String.class, 418)).isEqualTo(ErrorTypeStatus.fixed(418));
  }

  @Test
  @DisplayName("A type that can be extended is placed by the class of each value")
  void extensibleTypeIsByValue() {
    DefaultErrorStatusCodeStrategy strategy =
        new DefaultErrorStatusCodeStrategy(Map.of("OpenError", 409));
    ErrorTypeStatus byClass =
        ErrorTypeStatus.byValue("the class of the value, read by the mapping table and heuristic");

    assertThat(strategy.statusCodeForType(OpenError.class, 500)).isEqualTo(byClass);
    assertThat(strategy.statusCodeForType(Runnable.class, 500)).isEqualTo(byClass);
  }

  @Test
  @DisplayName(
      "An array is placed by the class of each value unless its component's class is fixed")
  void arrayFollowsItsComponent() {
    DefaultErrorStatusCodeStrategy strategy =
        new DefaultErrorStatusCodeStrategy(Map.of("Object[]", 409, "DuplicateError[]", 422));

    // An Object[] may be a String[], which the table does not name
    assertThat(strategy.statusCodeFor(new String[0], 500)).isEqualTo(500);
    assertThat(strategy.statusCodeForType(Object[].class, 500))
        .isEqualTo(
            ErrorTypeStatus.byValue(
                "the class of the value, read by the mapping table and heuristic"));
    assertThat(strategy.statusCodeForType(DuplicateError[].class, 500))
        .isEqualTo(ErrorTypeStatus.fixed(strategy.statusCodeFor(new DuplicateError[0], 500)))
        .isEqualTo(ErrorTypeStatus.fixed(422));
    assertThat(strategy.statusCodeForType(int[][].class, 418))
        .isEqualTo(ErrorTypeStatus.fixed(418));
  }

  @Test
  @DisplayName("A custom strategy says, by default, that the value chooses")
  void customStrategyIsByValue() {
    ErrorStatusCodeStrategy custom = (error, defaultStatus) -> 418;

    assertThat(custom.statusCodeForType(DuplicateError.class, 500))
        .isEqualTo(ErrorTypeStatus.byValue("the ErrorStatusCodeStrategy"));
  }
}
