// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.thymeleafexample.booking;

import java.util.List;
import java.util.Map;

/**
 * The booking form as the browser posts it. Every field is a string, so the parser, not Spring's
 * binder, decides what is wrong with each.
 *
 * @param name the name the table is booked under
 * @param email where the confirmation goes
 * @param guests a row for each guest
 * @param notes notes by subject, such as {@code diet}
 */
public record BookingForm(
    String name, String email, List<Guest> guests, Map<String, String> notes) {

  /**
   * Gives a list or a map the post left out an empty default. Without one the record would hold
   * {@code null}, and {@code th:field} cannot read through it: Spring cannot create a missing value
   * inside a record, as it can set one on a bean.
   */
  public BookingForm {
    guests = guests == null ? List.of() : guests;
    notes = notes == null ? Map.of() : notes;
  }

  /**
   * An empty form, with a row for each of two guests and a diet note.
   *
   * @return the form a visit gets
   */
  public static BookingForm empty() {
    return new BookingForm(
        "", "", List.of(new Guest("", ""), new Guest("", "")), Map.of("diet", ""));
  }

  /**
   * One guest's row.
   *
   * @param name the guest's name; a row with no name is left out
   * @param email the guest's email address
   */
  public record Guest(String name, String email) {}
}
