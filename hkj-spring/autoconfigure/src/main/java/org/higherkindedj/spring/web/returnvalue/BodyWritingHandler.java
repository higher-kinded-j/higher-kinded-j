// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.web.returnvalue;

import org.jspecify.annotations.NullMarked;
import org.springframework.core.MethodParameter;
import org.springframework.web.method.support.HandlerMethodReturnValueHandler;

/**
 * A return-value handler that says, for a return type it supports, whether it writes the response
 * body or renders a view.
 *
 * <p>Every handler the starter registers implements it, and an architecture rule keeps it so. Code
 * that must treat the two kinds of response differently asks the handler that will write the
 * response, rather than keeping a list of types of its own. The bean validation bridge asks it, to
 * answer a failed {@code @Valid} request with JSON only where the handler would have written JSON.
 *
 * <p>Most handlers always write a body. {@link EitherPathReturnValueHandler} renders a view for a
 * handler method without {@code @ResponseBody} whose declared {@code Right} type is one Spring
 * renders as a view, and then for a {@code Left} too.
 *
 * <p>Implement it on a return-value handler of your own whose answer differs from
 * {@code @ResponseBody}: one that writes JSON for a {@code @Controller} method, say. A handler that
 * does not implement it is taken to write a body exactly when the method or its class carries
 * {@code @ResponseBody}, as Spring's own body-writing handler decides.
 */
@NullMarked
public interface BodyWritingHandler extends HandlerMethodReturnValueHandler {

  /**
   * Returns whether this handler writes the response body for a return type it supports, rather
   * than rendering a view.
   *
   * @param returnType a return type {@link #supportsReturnType} accepts
   * @return whether the response is a body this handler writes
   */
  boolean writesBody(MethodParameter returnType);
}
