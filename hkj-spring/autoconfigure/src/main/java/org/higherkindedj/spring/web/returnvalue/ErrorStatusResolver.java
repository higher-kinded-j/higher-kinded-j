// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.web.returnvalue;

import java.util.List;
import java.util.Objects;
import java.util.OptionalInt;
import java.util.function.ToIntFunction;
import org.higherkindedj.spring.http.ErrorStatus;
import org.higherkindedj.spring.http.HttpStatusCarrier;
import org.jspecify.annotations.NullMarked;
import org.springframework.core.annotation.Order;

/**
 * A partial status rule for a {@code Left}: it answers for the errors it recognises and passes on
 * every other one.
 *
 * <p>Declare one as a Spring bean to choose a status from something the error value does not know,
 * such as a configured threshold, or to place an error type you cannot annotate, such as a
 * library's error record carried in a {@code Left}. A rule says only what it knows; nothing has to
 * rebuild the default resolution to change one answer:
 *
 * <pre>{@code
 * @Bean
 * ErrorStatusResolver mfaThrottling(@Value("${mfa.escalate-after-seconds:60}") int escalateAfter) {
 *     return ErrorStatusResolver.forType(
 *         MfaThrottledError.class, t -> t.retryAfterSeconds() > escalateAfter ? 503 : 429);
 * }
 * }</pre>
 *
 * <p>Every resolver bean is consulted for an {@code EitherPath} or {@code EitherOrBothPath} {@code
 * Left} whose value declares no status of its own, in {@link Order @Order} on the {@code @Bean}
 * method, and the first answer wins. When none answers, the {@link ErrorStatusCodeStrategy} bean
 * decides: by default the {@code hkj.web.error-status-mappings} table, then the class-name
 * heuristic, then {@code hkj.web.either.default-error-status}. The resolvers run in front of a
 * custom {@link ErrorStatusCodeStrategy} bean too, so a resolver bean always takes effect on a
 * {@code Left}.
 *
 * <p>Resolvers place the typed error channel only. A thrown failure, from a {@code TryPath}, {@code
 * IOPath}, {@code CompletableFuturePath}, {@code VTaskPath}, {@code VStreamPath} or {@code
 * FreePath}, and a {@code ValidationPath} {@code Invalid} payload take the status they declare, or
 * else their handler's configured status. Resolvers do not reach them, just as the mapping table
 * and the heuristic do not. A resolver never reaches an error that declares its own status, so a
 * type a resolver places should carry no {@link ErrorStatus @ErrorStatus}.
 *
 * <p>A class token cannot see a type argument: {@code forType(NonEmptyList.class, 403)} answers for
 * every {@code NonEmptyList}, accumulated validation errors included. Give such elements a type of
 * their own and annotate it, so a collection whose elements agree takes their status, or write the
 * rule by hand and test the elements, as in {@code error instanceof NonEmptyList<?> list &&
 * list.head() instanceof String}. A {@code Left} that is an {@code Iterable} but neither a {@code
 * Collection} nor a {@code NonEmptyList} reaches the resolvers as a {@code List} copy of its
 * elements, so place such a type with {@link ErrorStatus @ErrorStatus} or {@link
 * HttpStatusCarrier}, which are read from the original. In a {@code @WebMvcTest} slice,
 * {@code @Import} the configuration that declares the resolvers, since a slice does not scan it.
 *
 * <p>Resolvers run on the thread that writes the response and should be thread-safe and free of
 * side effects. An answer must be a three-digit code from 100 to 999; any other value fails the
 * response, and the {@link IllegalStateException} names the error type.
 *
 * @see ErrorStatus
 * @see HttpStatusCarrier
 * @see ErrorStatusCodeStrategy
 */
@NullMarked
@FunctionalInterface
public interface ErrorStatusResolver {

  /**
   * Answers the HTTP status for an error this rule recognises.
   *
   * @param error the error value about to be written
   * @return the status code, or {@link OptionalInt#empty()} to leave the error to the next rule
   */
  OptionalInt resolve(Object error);

  /**
   * Returns a rule that answers {@code status} for every instance of {@code type}, subtypes
   * included, and passes on everything else.
   *
   * @param type the error type this rule recognises
   * @param status the status code to answer, from 100 to 999
   * @return the rule
   * @throws IllegalArgumentException if {@code status} is not from 100 to 999, or {@code type} is a
   *     primitive type, which no error can be
   */
  static ErrorStatusResolver forType(Class<?> type, int status) {
    requireErrorType(type);
    if (!ErrorResponseStatus.isStatusCode(status)) {
      throw new IllegalArgumentException(
          "An ErrorStatusResolver for "
              + type.getName()
              + " cannot answer "
              + status
              + ": "
              + ErrorResponseStatus.STATUS_RANGE);
    }
    OptionalInt answer = OptionalInt.of(status);
    return error -> type.isInstance(error) ? answer : OptionalInt.empty();
  }

  /**
   * Returns a rule that computes the status for every instance of {@code type}, subtypes included,
   * and passes on everything else.
   *
   * <p>Use it for a type that is not generic. For a generic type the function receives the raw
   * type, and a generic call on it is an unchecked warning, so write that rule by hand with a type
   * pattern such as {@code error instanceof NonEmptyList<?> list}.
   *
   * @param type the error type this rule recognises
   * @param status computes the status code, from 100 to 999, from the error
   * @param <E> the error type
   * @return the rule
   * @throws IllegalArgumentException if {@code type} is a primitive type, which no error can be
   */
  static <E> ErrorStatusResolver forType(Class<E> type, ToIntFunction<? super E> status) {
    requireErrorType(type);
    Objects.requireNonNull(status, "status must not be null");
    return error ->
        type.isInstance(error)
            ? OptionalInt.of(status.applyAsInt(type.cast(error)))
            : OptionalInt.empty();
  }

  /**
   * Returns a rule that asks each of {@code resolvers} in turn and gives the first answer.
   *
   * @param resolvers the rules to ask, in order; copied, so later changes to the list have no
   *     effect
   * @return the rule, which passes when every one of {@code resolvers} passes
   */
  static ErrorStatusResolver firstOf(List<? extends ErrorStatusResolver> resolvers) {
    Objects.requireNonNull(resolvers, "resolvers must not be null");
    for (ErrorStatusResolver rule : resolvers) {
      Objects.requireNonNull(rule, "resolvers must not contain null");
    }
    List<ErrorStatusResolver> rules = List.copyOf(resolvers);
    return error -> {
      for (ErrorStatusResolver rule : rules) {
        OptionalInt answer = answerOf(rule, error);
        if (answer.isPresent()) {
          return answer;
        }
      }
      return OptionalInt.empty();
    };
  }

  /**
   * Returns a total strategy that gives this rule's answer, and asks {@code fallback} for every
   * error this rule passes on.
   *
   * <p>This is how the auto-configuration puts the resolver beans in front of the {@link
   * ErrorStatusCodeStrategy} bean: {@code firstOf(resolvers).orElse(strategy)}. An answer outside
   * 100 to 999 throws an {@link IllegalStateException} naming the error type.
   *
   * @param fallback the strategy that decides when this rule passes
   * @return the combined strategy
   */
  default ErrorStatusCodeStrategy orElse(ErrorStatusCodeStrategy fallback) {
    Objects.requireNonNull(fallback, "fallback must not be null");
    return (error, defaultStatus) -> {
      OptionalInt answer = answerOf(this, error);
      return answer.isPresent()
          ? ErrorResponseStatus.checked(answer.getAsInt(), "An ErrorStatusResolver", error)
          : fallback.statusCodeFor(error, defaultStatus);
    };
  }

  /** Rejects a missing type, and a primitive one, which no error value can be an instance of. */
  private static void requireErrorType(Class<?> type) {
    Objects.requireNonNull(type, "type must not be null");
    if (type.isPrimitive()) {
      throw new IllegalArgumentException(
          "An ErrorStatusResolver cannot place " + type.getName() + ": no error is a primitive");
    }
  }

  /**
   * Asks a rule for its answer, naming the rule's mistake when it answers {@code null}, which a
   * lambda such as {@code error -> null} compiles to without a warning.
   */
  private static OptionalInt answerOf(ErrorStatusResolver rule, Object error) {
    OptionalInt answer = rule.resolve(error);
    if (answer == null) {
      throw new NullPointerException(
          "An ErrorStatusResolver answered null for "
              + error.getClass().getName()
              + "; return OptionalInt.empty() to pass an error on");
    }
    return answer;
  }
}
