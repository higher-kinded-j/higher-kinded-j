// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.thymeleafexample.booking;

import org.higherkindedj.hkt.nonemptylist.NonEmptyList;
import org.higherkindedj.hkt.validated.FieldError;
import org.higherkindedj.spring.http.HttpStatusCarrier;
import org.higherkindedj.spring.http.ViewCarrier;

/**
 * The booking form's {@code Left}. The starter renders it at 422, in the view it names.
 *
 * @param errors every problem with the form, each at its path
 * @param viewName the view that shows the form again: the whole page, or the form alone for htmx
 */
public record FormRejected(NonEmptyList<FieldError> errors, String viewName)
    implements ViewCarrier, HttpStatusCarrier {

  @Override
  public int httpStatus() {
    return 422;
  }
}
