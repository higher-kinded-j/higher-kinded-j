// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.thymeleaf.htmx;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.springframework.core.MethodParameter;
import org.springframework.http.HttpHeaders;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;

/**
 * Gives a Spring MVC handler the {@link PageOrFragment} its request asks for, and names the headers
 * that decide it in the response's {@code Vary}, so a cache keeps the page and the fragment apart.
 *
 * <p>htmx 4 says what it wants in {@code HX-Request-Type}: {@code partial} for a fragment, and
 * {@code full} for the whole page, which it asks for with {@code hx-select}, a {@code body} target,
 * as a boosted link has by default, or a history restore. htmx 2 sends no {@code HX-Request-Type},
 * so its request is for a fragment when it carries {@code HX-Request} and neither {@code
 * HX-Boosted} nor {@code HX-History-Restore-Request}. htmx 2 does not mark a request with {@code
 * hx-select} or a {@code body} target, so those get the fragment.
 *
 * <p>It reads the headers the browser sent, from the request beneath every wrapper, so it does not
 * see a header that a filter sets on a wrapper. Spring Security is the reason. It saves a request
 * that needs a login, and the first request after the login then reports the saved one's headers.
 * Where htmx sent the saved one, reading those would give a visit the fragment.
 */
public final class PageOrFragmentArgumentResolver implements HandlerMethodArgumentResolver {

  private static final String VARY =
      "HX-Request, HX-Request-Type, HX-Boosted, HX-History-Restore-Request";

  /** Creates the resolver. */
  public PageOrFragmentArgumentResolver() {}

  @Override
  public boolean supportsParameter(MethodParameter parameter) {
    return parameter.getParameterType() == PageOrFragment.class;
  }

  @Override
  public PageOrFragment resolveArgument(
      MethodParameter parameter,
      @Nullable ModelAndViewContainer mavContainer,
      NativeWebRequest webRequest,
      @Nullable WebDataBinderFactory binderFactory) {
    HttpServletResponse response = webRequest.getNativeResponse(HttpServletResponse.class);
    // Once only: another parameter may have asked, and nginx caches no Vary over 128 characters
    if (response != null && !response.getHeaders(HttpHeaders.VARY).contains(VARY)) {
      response.addHeader(HttpHeaders.VARY, VARY);
    }
    HttpServletRequest sent = sentRequest(webRequest);
    String type = sent.getHeader("HX-Request-Type");
    if (type != null) {
      return type.equals("partial") ? PageOrFragment.FRAGMENT : PageOrFragment.PAGE;
    }
    boolean fragment =
        sent.getHeader("HX-Request") != null
            && sent.getHeader("HX-Boosted") == null
            && sent.getHeader("HX-History-Restore-Request") == null;
    return fragment ? PageOrFragment.FRAGMENT : PageOrFragment.PAGE;
  }

  /** The request as it reached the application, beneath every wrapper. */
  private static HttpServletRequest sentRequest(NativeWebRequest webRequest) {
    HttpServletRequest request =
        Objects.requireNonNull(
            webRequest.getNativeRequest(HttpServletRequest.class),
            "PageOrFragmentArgumentResolver needs a servlet request, not null");
    while (request instanceof HttpServletRequestWrapper wrapper) {
      request = (HttpServletRequest) wrapper.getRequest();
    }
    return request;
  }
}
