// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.http;

import org.jspecify.annotations.NullMarked;

/**
 * Mix-in implemented by error values that name the view they are rendered with.
 *
 * <p>A view-returning controller method, one with no {@code @ResponseBody} that returns {@code
 * Either<E, String>}, {@code Either<E, ModelAndView>}, {@code Either<E, View>} or {@code Either<E,
 * FragmentsRendering>} (or the {@code EitherPath} of one), renders the view a {@code Right} names.
 * A {@code Left} is written with the status every other {@code Left} gets, and renders the view
 * this method names. A {@code Left} that is not a carrier renders the configured error view, {@code
 * hkj.web.either.error-view}, which is {@code error} unless set.
 *
 * <p>The usual carrier wraps a form's errors with the view that shows them, so the same form comes
 * back with its errors in place:
 *
 * <pre>{@code
 * public record FormRejected(NonEmptyList<FieldError> errors, String viewName)
 *     implements ViewCarrier, HttpStatusCarrier {
 *   @Override
 *   public int httpStatus() {
 *     return 422;
 *   }
 * }
 * }</pre>
 *
 * <p>The view is rendered with the request's model, which still holds everything the handler put in
 * it, and with three attributes added: {@code left}, the {@code Left} value itself, {@code status},
 * the status the response is written with, and {@code error}, that status's reason phrase.
 *
 * <p>A redirect view name, such as {@code "redirect:/orders"}, is followed as Spring follows it
 * from any other handler. The redirect is the response, so it is sent with the error's headers but
 * without its status or the three attributes; carry a message across it with flash attributes.
 *
 * <p>The method is named {@code viewName()}, the name Spring gives a view's name, so that it never
 * clashes with a domain {@code view()}.
 *
 * <p>This interface is in {@code hkj-spring-boot-http}, which depends on nothing from Spring, so an
 * error type in a shared module can implement it.
 *
 * @see HttpStatusCarrier
 * @see HttpHeaderCarrier
 */
@NullMarked
public interface ViewCarrier {

  /**
   * Returns the name of the view to render for this error.
   *
   * @return the view name, resolved as a handler's returned view name is; never blank
   */
  String viewName();
}
