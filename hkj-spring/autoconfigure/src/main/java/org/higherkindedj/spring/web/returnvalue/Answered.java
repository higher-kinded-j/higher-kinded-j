// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.web.returnvalue;

import org.jspecify.annotations.NullMarked;
import org.springframework.core.MethodParameter;

/**
 * What an asynchronous handler settles its request with once it has written the response itself.
 *
 * <p>Spring dispatches a settled request again and hands the result to a return-value handler as if
 * the controller method had returned it. Settled with {@code null}, the result is read as the
 * path's own type argument, which a {@code @ResponseBody} method's handler writes nothing for, and
 * which a {@code @Controller} method without it renders as a view over the response already
 * written. This value has a type the handler that settled with it takes back, and answers by
 * marking the request handled.
 */
@NullMarked
enum Answered {
  /** The response is written, and nothing is left to do. */
  ANSWERED;

  /**
   * Returns whether a return type is that of a request settled with {@link #ANSWERED}.
   *
   * @param returnType the return type Spring asks a handler about
   * @return whether the second dispatch is asking who takes {@link #ANSWERED}
   */
  static boolean settles(MethodParameter returnType) {
    return returnType.getParameterType() == Answered.class;
  }
}
