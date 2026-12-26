// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.thymeleaf;

import java.util.Objects;
import org.higherkindedj.hkt.maybe.Maybe;
import org.higherkindedj.hkt.validated.Validated;
import org.jspecify.annotations.Nullable;

/**
 * The {@code #validated} expression object: reads a {@link Validated} in a template without
 * unwrapping it in the controller first.
 *
 * <pre>{@code
 * <span th:text="${#maybe.orElse(#validated.value(form.email), 'invalid')}">ada@example.com</span>
 * <ul>
 *   <li th:each="problem : ${#maybe.orNull(#validated.error(form.email))}"
 *       th:text="${problem}">needs a domain</li>
 * </ul>
 * }</pre>
 *
 * <p>{@link #value} and {@link #error} answer a {@link Maybe}, which {@code hkj:just} and {@code
 * #maybe} read. Where the error is a list, {@code th:each} walks it through {@code #maybe.orNull},
 * and walks nothing for a valid value, since Thymeleaf iterates nothing for {@code null}.
 *
 * <p>Thymeleaf evaluates expressions with SpEL under Spring, and SpEL has no lambda syntax, so a
 * template cannot pass a function to {@code map} or {@code fold}.
 *
 * <p>Every method rejects a {@code null} in place of the {@code Validated}, which Thymeleaf reports
 * with the template and the line.
 *
 * <p>The object holds no state, so one instance serves every template.
 */
public final class ValidatedExpressions {

  ValidatedExpressions() {}

  /**
   * Whether the {@code Validated} is a {@code Valid}.
   *
   * @param validated the value to read; never {@code null}
   * @return {@code true} when it holds a valid value
   */
  public boolean isValid(Validated<?, ?> validated) {
    return present(validated, "isValid").isValid();
  }

  /**
   * Whether the {@code Validated} is an {@code Invalid}.
   *
   * @param validated the value to read; never {@code null}
   * @return {@code true} when it holds an error
   */
  public boolean isInvalid(Validated<?, ?> validated) {
    return present(validated, "isInvalid").isInvalid();
  }

  /**
   * The valid value the {@code Validated} holds, as a {@link Maybe}: empty for an {@code Invalid}.
   *
   * <p>A {@code Valid} never holds {@code null}, so the {@code Maybe} is never a {@code null}
   * value.
   *
   * @param validated the value to read; never {@code null}
   * @param <A> the type of the valid value
   * @return the valid value, or an empty {@code Maybe} for an {@code Invalid}
   */
  public <A> Maybe<A> value(Validated<?, A> validated) {
    Validated<?, A> read = present(validated, "value");
    return read.isValid() ? Maybe.just(read.get()) : Maybe.nothing();
  }

  /**
   * The error the {@code Validated} holds, as a {@link Maybe}: empty for a {@code Valid}.
   *
   * <p>An {@code Invalid} never holds {@code null}, so the {@code Maybe} is never a {@code null}
   * value.
   *
   * @param validated the value to read; never {@code null}
   * @param <E> the type of the error
   * @return the error, or an empty {@code Maybe} for a {@code Valid}
   */
  public <E> Maybe<E> error(Validated<E, ?> validated) {
    Validated<E, ?> read = present(validated, "error");
    return read.isInvalid() ? Maybe.just(read.getError()) : Maybe.nothing();
  }

  private static <E, A> Validated<E, A> present(
      @Nullable Validated<E, A> validated, String method) {
    return Objects.requireNonNull(
        validated, () -> "#validated." + method + " needs a Validated, not null");
  }
}
