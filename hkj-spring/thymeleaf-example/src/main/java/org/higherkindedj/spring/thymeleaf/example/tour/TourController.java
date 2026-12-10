// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.thymeleaf.example.tour;

import org.higherkindedj.hkt.either.Either;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;

/**
 * Serves the tour, a whole page for a visit and the panel alone for htmx.
 *
 * <p>Each handler returns an {@code Either}. The starter renders a {@code Right}'s view, and a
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
   * A step as a whole page, for a visit, a reload, or a link followed without htmx.
   *
   * @param number the step's place in the tour
   * @param model the model the view renders with
   * @return the page's view, or the step that is not there
   */
  @GetMapping("/steps/{number}")
  public Either<StepNotFound, String> page(@PathVariable int number, Model model) {
    return show(number, model, "tour");
  }

  /**
   * A step as the panel alone, for htmx 4, which says it wants part of a page in the {@code
   * HX-Request-Type} header.
   *
   * @param number the step's place in the tour
   * @param model the model the view renders with
   * @return the panel's view, or the step that is not there
   */
  @GetMapping(value = "/steps/{number}", headers = "HX-Request-Type=partial")
  public Either<StepNotFound, String> panel(@PathVariable int number, Model model) {
    return show(number, model, "tour :: panel");
  }

  private Either<StepNotFound, String> show(int number, Model model, String view) {
    return tour.page(number)
        .toEither(new StepNotFound(number, view))
        .map(
            page -> {
              model.addAttribute("page", page);
              return view;
            });
  }
  // ANCHOR_END: tour_controller
}
