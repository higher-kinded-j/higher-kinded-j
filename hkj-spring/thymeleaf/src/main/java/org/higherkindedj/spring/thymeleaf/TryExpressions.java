// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.thymeleaf;

import java.util.Objects;
import org.higherkindedj.hkt.maybe.Maybe;
import org.higherkindedj.hkt.trymonad.Try;
import org.jspecify.annotations.Nullable;

/**
 * The {@code #try} expression object: reads a {@link Try} in a template without calling {@code
 * get()} on it, which throws for a failure in the middle of rendering.
 *
 * <pre>{@code
 * <p th:if="${#try.isFailure(result)}"
 *    th:text="${#maybe.orElse(#try.message(result), 'Something went wrong')}">Error</p>
 * <span th:text="${#maybe.orElse(#try.value(count), 0)}">0</span>
 * }</pre>
 *
 * <p>{@link #value} and {@link #message} answer a {@link Maybe}, which {@code hkj:just} and {@code
 * #maybe} read. Guard a failure with {@link #isFailure}, not with {@code hkj:just} on its message:
 * an exception may have none. SpEL has no lambda syntax, so there is no {@code map} or {@code
 * fold}.
 *
 * <p>{@link #message} answers the failure's message, not the exception: Thymeleaf 3.1 does not let
 * a template read a member of a JDK class. A page that needs more than the message should have the
 * controller turn the failure into a domain error first.
 *
 * <p>Every method rejects a {@code null} in place of the {@code Try}, which Thymeleaf reports with
 * the template and the line.
 *
 * <p>The object holds no state, so one instance serves every template.
 */
public final class TryExpressions {

  TryExpressions() {}

  /**
   * Whether the {@code Try} is a success.
   *
   * @param attempt the value to read; never {@code null}
   * @return {@code true} when it is a {@link Try.Success}
   */
  public boolean isSuccess(Try<?> attempt) {
    return present(attempt, "isSuccess") instanceof Try.Success<?>;
  }

  /**
   * Whether the {@code Try} is a failure.
   *
   * @param attempt the value to read; never {@code null}
   * @return {@code true} when it is a {@link Try.Failure}
   */
  public boolean isFailure(Try<?> attempt) {
    return present(attempt, "isFailure") instanceof Try.Failure<?>;
  }

  /**
   * The success's value, or an empty {@code Maybe} for a failure.
   *
   * @param attempt the value to read; never {@code null}
   * @param <T> the type of the value
   * @return the value, or nothing for a failure
   */
  public <T> Maybe<T> value(Try<T> attempt) {
    return present(attempt, "value") instanceof Try.Success<T>(T value)
        ? Maybe.just(value)
        : Maybe.nothing();
  }

  /**
   * The failure's message, or an empty {@code Maybe} for a success or for a failure whose exception
   * has no message.
   *
   * @param attempt the value to read; never {@code null}
   * @return the message, or nothing
   */
  public Maybe<String> message(Try<?> attempt) {
    return present(attempt, "message") instanceof Try.Failure<?>(Throwable cause)
        ? Maybe.fromNullable(cause.getMessage())
        : Maybe.nothing();
  }

  private static <T> Try<T> present(@Nullable Try<T> attempt, String method) {
    return Objects.requireNonNull(attempt, () -> "#try." + method + " needs a Try, not null");
  }
}
