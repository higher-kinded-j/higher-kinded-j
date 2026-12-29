// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.thymeleafexample.tour;

import org.higherkindedj.hkt.either.Either;
import org.higherkindedj.hkt.maybe.Maybe;
import org.higherkindedj.hkt.nonemptylist.NonEmptyList;
import org.higherkindedj.hkt.trymonad.Try;
import org.higherkindedj.hkt.validated.Validated;

/**
 * The values the demos in {@code templates/demos.html} read, one or more for each feature the tour
 * shows.
 *
 * @param nickname a {@code Maybe} that holds a value
 * @param noNickname a {@code Maybe} that holds none
 * @param noteCount a {@code Try} that succeeded
 * @param unreadNotes a {@code Try} that failed
 * @param email a {@code Validated} that holds a valid email address
 * @param badEmail a {@code Validated} that holds validation errors
 * @param birthYear an {@code Either} that is a {@code Right}
 * @param badYear an {@code Either} that is a {@code Left}
 */
public record Samples(
    Maybe<String> nickname,
    Maybe<String> noNickname,
    Try<Integer> noteCount,
    Try<Integer> unreadNotes,
    Validated<NonEmptyList<String>, String> email,
    Validated<NonEmptyList<String>, String> badEmail,
    Either<String, Integer> birthYear,
    Either<String, Integer> badYear) {

  /** The values every demo reads. */
  public static final Samples TOUR =
      new Samples(
          Maybe.just("Ada"),
          Maybe.nothing(),
          Try.success(7),
          Try.failure(new IllegalStateException("the notes are not loaded")),
          Validated.valid("ada@example.com"),
          Validated.invalid(NonEmptyList.of("needs an @", "needs a domain")),
          Either.right(1815),
          Either.left("not a year: 18x5"));
}
