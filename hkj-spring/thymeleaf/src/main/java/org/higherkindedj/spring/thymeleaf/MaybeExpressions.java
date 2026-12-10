// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.thymeleaf;

import java.util.Objects;
import org.higherkindedj.hkt.maybe.Maybe;
import org.jspecify.annotations.Nullable;

/**
 * The {@code #maybe} expression object: reads a {@link Maybe} in a template without unwrapping it
 * in the controller first.
 *
 * <pre>{@code
 * <th:block th:with="prev=${#maybe.orNull(page.previous)}">
 *   <a th:if="${prev}" th:href="@{/steps/{n}(n=${prev.number})}" th:text="${prev.title}">Back</a>
 * </th:block>
 * <span th:text="${#maybe.orElse(page.subtitle, 'Untitled')}">Subtitle</span>
 * }</pre>
 *
 * <p>Thymeleaf evaluates expressions with SpEL under Spring, and SpEL has no lambda syntax, so a
 * template cannot pass a function to {@code map} or {@code fold}. {@link #orNull} with SpEL's
 * {@code ?.} reads into a value instead.
 *
 * <p>Every method rejects a {@code null} in place of the {@code Maybe}, which Thymeleaf reports
 * with the template and the line. {@link #orNull} is the one method that answers {@code null}, for
 * SpEL's {@code ?.} and a {@code th:if} to read.
 *
 * <p>The object holds no state, so one instance serves every template.
 */
public final class MaybeExpressions {

  MaybeExpressions() {}

  /**
   * Whether the {@code Maybe} holds a value.
   *
   * @param maybe the value to read; never {@code null}
   * @return {@code true} when it holds a value
   */
  public boolean isJust(Maybe<?> maybe) {
    return present(maybe, "isJust").isJust();
  }

  /**
   * Whether the {@code Maybe} is empty.
   *
   * @param maybe the value to read; never {@code null}
   * @return {@code true} when it holds none
   */
  public boolean isNothing(Maybe<?> maybe) {
    return present(maybe, "isNothing").isNothing();
  }

  /**
   * The value the {@code Maybe} holds, or {@code null} when it holds none, for SpEL's {@code ?.}
   * and a {@code th:if} to read.
   *
   * @param maybe the value to read; never {@code null}
   * @param <T> the type of the value
   * @return the value, or {@code null} when there is none
   */
  public <T> @Nullable T orNull(Maybe<T> maybe) {
    Maybe<T> read = present(maybe, "orNull");
    return read.isJust() ? read.get() : null;
  }

  /**
   * The value the {@code Maybe} holds, or {@code fallback} when it holds none.
   *
   * @param maybe the value to read; never {@code null}
   * @param fallback the value to answer when there is none; never {@code null}, as with {@link
   *     Maybe#orElse}: use {@link #orNull} to answer {@code null}
   * @param <T> the type of the value
   * @return the value, or {@code fallback} when there is none
   */
  public <T> T orElse(Maybe<T> maybe, T fallback) {
    Objects.requireNonNull(
        fallback, "#maybe.orElse needs a fallback, not null: use #maybe.orNull for null");
    return present(maybe, "orElse").orElse(fallback);
  }

  private static <T> Maybe<T> present(@Nullable Maybe<T> maybe, String method) {
    return Objects.requireNonNull(maybe, () -> "#maybe." + method + " needs a Maybe, not null");
  }
}
