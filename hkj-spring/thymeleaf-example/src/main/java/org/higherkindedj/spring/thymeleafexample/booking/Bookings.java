// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.thymeleafexample.booking;

import java.util.ArrayList;
import java.util.List;
import org.higherkindedj.hkt.nonemptylist.NonEmptyList;
import org.higherkindedj.hkt.validated.FieldError;
import org.higherkindedj.hkt.validated.Validated;

/**
 * Parses a posted booking form. It reports every problem at once, each at the path of what it is
 * about, as a {@code @GenerateMapping} mapper's {@code parse} does.
 */
public final class Bookings {

  /** The seats left tonight. */
  public static final int SEATS_LEFT = 2;

  private static final String EMAIL = "expected an email address, such as ada@example.com";

  private Bookings() {}

  /**
   * A booking that parsed.
   *
   * @param name the name the table is booked under
   * @param email where the confirmation goes
   * @param seats the seats it takes, one for the booker and one for each guest
   */
  public record Booking(String name, String email, int seats) {}

  /**
   * Parses a form.
   *
   * @param form the form as posted
   * @return the booking, or every problem with the form
   */
  public static Validated<NonEmptyList<FieldError>, Booking> parse(BookingForm form) {
    List<FieldError> errors = new ArrayList<>();
    if (isBlank(form.name())) {
      errors.add(new FieldError(List.of("name"), "must not be blank"));
    }
    if (!isEmail(form.email())) {
      errors.add(new FieldError(List.of("email"), EMAIL));
    }
    int seats = 1;
    for (int i = 0; i < form.guests().size(); i++) {
      BookingForm.Guest guest = form.guests().get(i);
      if (guest == null || isBlank(guest.name())) {
        continue;
      }
      seats++;
      if (!isEmail(guest.email())) {
        errors.add(new FieldError(List.of("guests", String.valueOf(i), "email"), EMAIL));
      }
    }
    if (form.notes().getOrDefault("diet", "").length() > 20) {
      errors.add(new FieldError(List.of("notes", "diet"), "at most 20 characters"));
    }
    // A rule about the booking, at a path of the booking rather than of the form
    if (seats > SEATS_LEFT) {
      errors.add(new FieldError(List.of("seats"), "only " + SEATS_LEFT + " seats are left"));
    }
    Booking booking = new Booking(form.name(), form.email(), seats);
    return NonEmptyList.fromList(errors).fold(() -> Validated.valid(booking), Validated::invalid);
  }

  private static boolean isBlank(String value) {
    return value == null || value.isBlank();
  }

  private static boolean isEmail(String value) {
    return value != null && value.indexOf('@') > 0;
  }
}
