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
 * <span th:text="${#maybe.orElse(page.subtitle, 'Untitled')}">Subtitle</span>
 * <span th:text="${#maybe.orNull(page.previous)?.title}">The step before</span>
 * }</pre>
 *
 * <p>To render an element only for a {@code Maybe} that holds a value, use {@link HkjDialect}'s
 * {@code hkj:just}, which binds the value too.
 *
 * <p>Thymeleaf evaluates expressions with SpEL under Spring, and SpEL has no lambda syntax, so a
 * template cannot pass a function to {@code map} or {@code fold}. {@link #orNull} with SpEL's
 * {@code ?.} reads into a value instead.
 *
 * <p>Every method rejects a {@code null} in place of the {@code Maybe}, which Thymeleaf reports
 * with the template and the line. {@link #orNull} is the only method that answers {@code null}, for
 * SpEL's {@code ?.} to read through. Test what it answers with {@code != null}: a bare {@code
 * th:if} also treats a value such as {@code 0}, {@code false} or {@code "off"} as absent.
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
   * The value the {@code Maybe} holds, or {@code null} when it holds none, for SpEL's {@code ?.} to
   * read through, or a {@code th:if} to test with {@code != null}.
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
   * <p>A template's fallback may be of another type than the value, such as a {@code String} in
   * place of a missing record, since SpEL calls this method without its type arguments.
   *
   * @param maybe the value to read; never {@code null}
   * @param fallback the value to answer when there is none; never {@code null}, as {@link
   *     Maybe#orElse} asks: use {@link #orNull} to answer {@code null}
   * @param <T> the type of the answer: the value's type, or a supertype of it
   * @return the value, or {@code fallback} when there is none
   */
  public <T> T orElse(Maybe<? extends T> maybe, T fallback) {
    Maybe<? extends T> read = present(maybe, "orElse");
    Objects.requireNonNull(
        fallback, "#maybe.orElse needs a fallback, not null: use #maybe.orNull for null");
    return read.isJust() ? read.get() : fallback;
  }

  private static <T> Maybe<T> present(@Nullable Maybe<T> maybe, String method) {
    return Objects.requireNonNull(maybe, () -> "#maybe." + method + " needs a Maybe, not null");
  }
}
