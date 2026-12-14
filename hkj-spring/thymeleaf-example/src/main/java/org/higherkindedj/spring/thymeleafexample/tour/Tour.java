// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.thymeleafexample.tour;

import java.util.List;
import org.higherkindedj.hkt.maybe.Maybe;
import org.springframework.stereotype.Service;

/**
 * The tour's steps, in order. A step that shows a feature working names its demo fragment in {@code
 * templates/demos.html}.
 */
@Service
public class Tour {

  private static final List<Step> STEPS =
      List.of(
          new Step(
              1,
              "A page that knows where it is",
              "This step has no previous step, and the last has no next. The controller does not"
                  + " unwrap either to null: the page holds both as a Maybe.",
              Maybe.nothing()),
          new Step(
              2,
              "Reading a Maybe in a template",
              "The links on this page come from #maybe.orNull, bound once on a th:block, so a"
                  + " link appears only where there is a step to go to. #maybe also reads a value"
                  + " with a fallback:",
              Maybe.just("maybe")),
          new Step(
              3,
              "Swapping the panel with htmx",
              "Previous and Next ask for this panel alone. htmx swaps it in and pushes the URL,"
                  + " so the back button and a reload still work.",
              Maybe.nothing()),
          new Step(
              4,
              "Reading a Try in a template",
              "#try.value answers what succeeded, and #try.message the failure's message, each"
                  + " as a Maybe:",
              Maybe.just("try")),
          new Step(
              5,
              "Asking for a step that is not there",
              "Ask for the step after the last one, below. The controller's Either is a Left,"
                  + " which the starter renders at 404, and htmx 4 swaps that in too.",
              Maybe.nothing()),
          new Step(
              6,
              "Reading a Validated in a template",
              "The #validated expression object reads a valid value or its validation errors"
                  + " without the controller unwrapping the Validated first:",
              Maybe.just("validated")));

  /** Creates the tour. */
  public Tour() {}

  /**
   * The page for a step, if the tour has it.
   *
   * @param number the step's place in the tour, from 1
   * @return the step with its neighbours, or nothing when the tour has no such step
   */
  public Maybe<StepPage> page(int number) {
    return step(number).map(step -> new StepPage(step, step(number - 1), step(number + 1)));
  }

  /**
   * The number of steps in the tour.
   *
   * @return the number of steps
   */
  public int size() {
    return STEPS.size();
  }

  private static Maybe<Step> step(int number) {
    return number >= 1 && number <= STEPS.size()
        ? Maybe.just(STEPS.get(number - 1))
        : Maybe.nothing();
  }
}
