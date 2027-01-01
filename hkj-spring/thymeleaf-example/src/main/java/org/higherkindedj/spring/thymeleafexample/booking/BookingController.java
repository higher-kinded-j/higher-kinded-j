// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.thymeleafexample.booking;

// ANCHOR: imports
import io.github.wimdeblauwe.htmx.spring.boot.mvc.HtmxRequest;
import org.higherkindedj.hkt.either.Either;
import org.higherkindedj.spring.web.validation.BindingResults;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;

// ANCHOR_END: imports

/**
 * Serves the booking form, and shows it again with every error beside its field when a post has
 * some.
 */
@Controller
@RequestMapping("/bookings")
public class BookingController {

  /** Creates the controller. */
  public BookingController() {}

  /**
   * The empty form.
   *
   * @param model the model, which gets the form
   * @return the booking page
   */
  @GetMapping
  public String form(Model model) {
    model.addAttribute("booking", BookingForm.empty());
    return "bookings";
  }

  // ANCHOR: book
  /**
   * Books a table, or shows the form again with every error beside its field.
   *
   * @param form the form as posted
   * @param result the result Spring made for the form, which gets the errors
   * @param htmx whether the request wants the whole page or the form alone
   * @return a redirect once booked, or the form's errors and the view that shows them
   */
  @PostMapping
  public Either<FormRejected, String> book(
      @ModelAttribute("booking") BookingForm form, BindingResult result, HtmxRequest htmx) {
    String view = htmx.isPartialRequest() ? "bookings :: form" : "bookings";
    return Bookings.parse(form)
        .toEither()
        .mapLeft(errors -> new FormRejected(BindingResults.reject(result, errors), view))
        .map(booking -> "redirect:/bookings/done");
  }

  // ANCHOR_END: book

  /**
   * Says the table is booked, where the redirect lands.
   *
   * @param htmx whether the request wants the whole page or the line alone
   * @param model the model, which says the table is booked
   * @return the whole page, or the line alone
   */
  @GetMapping("/done")
  public String done(HtmxRequest htmx, Model model) {
    model.addAttribute("booked", true);
    return htmx.isPartialRequest() ? "bookings :: booked" : "bookings";
  }
}
