// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.thymeleafexample.tour;

// ANCHOR: imports
import java.util.Map;
import org.higherkindedj.hkt.either.Either;
import org.higherkindedj.spring.thymeleaf.htmx.PageOrFragment;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.servlet.ModelAndView;

// ANCHOR_END: imports

/**
 * Serves the tour, a whole page for a visit and the panel alone for htmx.
 *
 * <p>{@link #step} returns an {@code Either}. The starter renders a {@code Right}'s view, and a
 * {@code Left} in the view it names, at the status its class name gives it.
 */
@Controller
public class TourController {

  private final Tour tour;

  /**
   * Creates the controller.
   *
   * @param tour the tour's steps
   */
  public TourController(Tour tour) {
    this.tour = tour;
  }

  /**
   * The number of steps, for every view, a {@code Left}'s included.
   *
   * @return the number of steps in the tour
   */
  @ModelAttribute("size")
  public int size() {
    return tour.size();
  }

  /**
   * The values the demos read, for every view.
   *
   * @return the demos' values
   */
  @ModelAttribute("samples")
  public Samples samples() {
    return Samples.TOUR;
  }

  /**
   * Starts the tour.
   *
   * @return a redirect to the first step
   */
  @GetMapping("/")
  public String start() {
    return "redirect:/steps/1";
  }

  // ANCHOR: tour_controller
  /**
   * A step: the whole page for a visit, a reload or a link followed without htmx, and the panel
   * alone for htmx.
   *
   * @param number the step's place in the tour
   * @param asked whether the request wants the whole page or the panel
   * @return the page or the panel, or the step that is not there
   */
  @GetMapping("/steps/{number}")
  public Either<StepNotFound, ModelAndView> step(@PathVariable int number, PageOrFragment asked) {
    String view = asked.view("tour", "panel"); // "tour", or "tour :: panel"
    return tour.page(number)
        .toEither(new StepNotFound(number, view))
        .map(page -> new ModelAndView(view, Map.of("page", page)));
  }
  // ANCHOR_END: tour_controller
}
