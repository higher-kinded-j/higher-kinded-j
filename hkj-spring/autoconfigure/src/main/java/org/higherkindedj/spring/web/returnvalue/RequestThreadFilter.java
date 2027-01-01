// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.web.returnvalue;

import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import java.io.IOException;
import java.util.concurrent.CompletableFuture;
import org.jspecify.annotations.NullMarked;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.context.request.RequestAttributes;

/**
 * Tells a handler that answers on a thread of its own when the request's thread has left the
 * filters.
 *
 * <p>A response is not safe for two threads. The request's thread is still in the filter chain when
 * a deferred path starts, and a filter may set headers on the way out, as Spring Security's do. So
 * nothing else may touch the response until that thread has left, which is what this filter, the
 * outermost, sees.
 *
 * <p>{@code HkjWebMvcAutoConfiguration} registers it first in the chain, for the request, async and
 * error dispatches. Registered elsewhere, it covers only the filters inside it. Where it is not
 * installed, the handlers do not wait.
 */
@NullMarked
public final class RequestThreadFilter implements Filter {

  private static final String LEFT = RequestThreadFilter.class.getName() + ".LEFT";
  private static final CompletableFuture<?> ALREADY = CompletableFuture.completedFuture(null);

  /** Creates the filter. */
  public RequestThreadFilter() {}

  @Override
  public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain)
      throws IOException, ServletException {
    if (request.getAttribute(LEFT) instanceof CompletableFuture<?> outer && !outer.isDone()) {
      // Inside another dispatch, as when registered twice or for a forward: the outer one has the
      // last word
      chain.doFilter(request, response);
      return;
    }
    CompletableFuture<?> left = new CompletableFuture<>();
    request.setAttribute(LEFT, left);
    try {
      chain.doFilter(request, response);
    } finally {
      // Runs, here, what a handler has waiting: the thread has no more to do with the response
      left.complete(null);
    }
  }

  /**
   * Completes once the request's thread has left the filters, or is complete already where this
   * filter is not installed. Call this on the request's thread: a later dispatch has a future of
   * its own.
   */
  static CompletableFuture<?> leftBy(NativeWebRequest request) {
    return request.getAttribute(LEFT, RequestAttributes.SCOPE_REQUEST)
            instanceof CompletableFuture<?> left
        ? left
        : ALREADY;
  }
}
