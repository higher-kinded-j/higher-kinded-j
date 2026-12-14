// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.thymeleafexample.tour;

import org.higherkindedj.hkt.maybe.Maybe;
import org.higherkindedj.hkt.nonemptylist.NonEmptyList;
import org.higherkindedj.hkt.validated.Validated;

/**
 * The values the demos in {@code templates/demos.html} read, one or more for each feature the tour
 * shows.
 *
 * @param nickname a {@code Maybe} that holds a value
 * @param noNickname a {@code Maybe} that holds none
 * @param email a {@code Validated} that holds a valid email address
 * @param badEmail a {@code Validated} that holds validation errors
 */
public record Samples(
    Maybe<String> nickname,
    Maybe<String> noNickname,
    Validated<NonEmptyList<String>, String> email,
    Validated<NonEmptyList<String>, String> badEmail) {

  /** The values every demo reads. */
  public static final Samples TOUR =
      new Samples(
          Maybe.just("Ada"),
          Maybe.nothing(),
          Validated.valid("ada@example.com"),
          Validated.invalid(NonEmptyList.of("needs an @", "needs a domain")));
}
