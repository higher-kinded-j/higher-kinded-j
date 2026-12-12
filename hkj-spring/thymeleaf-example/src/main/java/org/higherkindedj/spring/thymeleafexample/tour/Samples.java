// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.thymeleafexample.tour;

import org.higherkindedj.hkt.maybe.Maybe;
import org.higherkindedj.hkt.trymonad.Try;

/**
 * The values the demos in {@code templates/demos.html} read, one or more for each feature the tour
 * shows.
 *
 * @param nickname a {@code Maybe} that holds a value
 * @param noNickname a {@code Maybe} that holds none
 * @param noteCount a {@code Try} that succeeded
 * @param unreadNotes a {@code Try} that failed
 */
public record Samples(
    Maybe<String> nickname,
    Maybe<String> noNickname,
    Try<Integer> noteCount,
    Try<Integer> unreadNotes) {

  /** The values every demo reads. */
  public static final Samples TOUR =
      new Samples(
          Maybe.just("Ada"),
          Maybe.nothing(),
          Try.success(7),
          Try.failure(new IllegalStateException("the notes are not loaded")));
}
