// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.thymeleaf.htmx;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.servlet.http.HttpServletRequest;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.core.MethodParameter;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.web.savedrequest.HttpSessionRequestCache;
import org.springframework.security.web.savedrequest.RequestCacheAwareFilter;
import org.springframework.security.web.servletapi.SecurityContextHolderAwareRequestFilter;
import org.springframework.web.context.request.ServletWebRequest;

@DisplayName("PageOrFragmentArgumentResolver")
class PageOrFragmentArgumentResolverTest {

  private static final String VARY =
      "HX-Request, HX-Request-Type, HX-Boosted, HX-History-Restore-Request";

  private final PageOrFragmentArgumentResolver resolver = new PageOrFragmentArgumentResolver();

  /** A handler's parameters, for the resolver to say which it supports. */
  @SuppressWarnings("unused")
  private static void handler(PageOrFragment asked, String other) {}

  private static MethodParameter parameter(int index) throws NoSuchMethodException {
    return new MethodParameter(
        PageOrFragmentArgumentResolverTest.class.getDeclaredMethod(
            "handler", PageOrFragment.class, String.class),
        index);
  }

  @Test
  @DisplayName("Supports a PageOrFragment parameter, and no other")
  void supports() throws NoSuchMethodException {
    assertThat(resolver.supportsParameter(parameter(0))).isTrue();
    assertThat(resolver.supportsParameter(parameter(1))).isFalse();
  }

  // Every row but the last is what a browser sent, measured with htmx 4.0.2 and 2.0.11. A dash is a
  // header the request did not carry.
  @ParameterizedTest(name = "{0}: {5}")
  @CsvSource(
      nullValues = "-",
      textBlock =
          """
          'a visit',                                      -,    -,       -,    -,    PAGE
          'htmx 4, hx-get into #panel',                   true, partial, -,    -,    FRAGMENT
          'htmx 4, hx-select',                            true, full,    -,    -,    PAGE
          'htmx 4, hx-target="body"',                     true, full,    -,    -,    PAGE
          'htmx 4, a boosted link',                       true, full,    true, -,    PAGE
          'htmx 4, a boosted link into #panel',           true, partial, true, -,    FRAGMENT
          'htmx 4, a history restore',                    -,    full,    -,    true, PAGE
          'htmx 2, hx-get into #panel',                   true, -,       -,    -,    FRAGMENT
          'htmx 2, a boosted link',                       true, -,       true, -,    PAGE
          'htmx 2, a history restore',                    true, -,       -,    true, PAGE
          'HX-Request-Type alone',                        -,    partial, -,    -,    FRAGMENT
          """)
  @DisplayName("Reads what a request wants, and names the headers that decide it in Vary")
  void asked(
      String request,
      @Nullable String hxRequest,
      @Nullable String requestType,
      @Nullable String boosted,
      @Nullable String historyRestore,
      PageOrFragment wants)
      throws NoSuchMethodException {
    MockHttpServletRequest sent = new MockHttpServletRequest("GET", "/steps/2");
    header(sent, "HX-Request", hxRequest);
    header(sent, "HX-Request-Type", requestType);
    header(sent, "HX-Boosted", boosted);
    header(sent, "HX-History-Restore-Request", historyRestore);
    MockHttpServletResponse response = new MockHttpServletResponse();
    response.addHeader(HttpHeaders.VARY, "Origin");

    PageOrFragment asked =
        resolver.resolveArgument(parameter(0), null, new ServletWebRequest(sent, response), null);

    assertThat(asked).isEqualTo(wants);
    assertThat(response.getHeaders(HttpHeaders.VARY)).containsExactly("Origin", VARY);
  }

  @Test
  @DisplayName("Names the headers in Vary once, however many parameters ask")
  void variesOnce() throws NoSuchMethodException {
    MockHttpServletResponse response = new MockHttpServletResponse();
    ServletWebRequest request = new ServletWebRequest(new MockHttpServletRequest(), response);

    resolver.resolveArgument(parameter(0), null, request, null);
    resolver.resolveArgument(parameter(0), null, request, null);

    assertThat(response.getHeaders(HttpHeaders.VARY)).containsExactly(VARY);
  }

  @ParameterizedTest(name = "{0}: {5}")
  @CsvSource(
      nullValues = "-",
      textBlock =
          """
          'htmx 4 saved, then a visit',  true, partial, -,    -,       PAGE
          'htmx 2 saved, then a visit',  true, -,       -,    -,       PAGE
          'a visit saved, then htmx 4',  -,    -,       true, partial, FRAGMENT
          'a visit saved, then htmx 2',  -,    -,       true, -,       FRAGMENT
          """)
  @DisplayName("Reads the request after a login, and not the one Spring Security saved before it")
  void afterLogin(
      String requests,
      @Nullable String savedHxRequest,
      @Nullable String savedType,
      @Nullable String hxRequest,
      @Nullable String requestType,
      PageOrFragment wants)
      throws Exception {
    MockHttpServletRequest saved = new MockHttpServletRequest("GET", "/steps/2");
    header(saved, "HX-Request", savedHxRequest);
    header(saved, "HX-Request-Type", savedType);
    MockHttpServletRequest sent = new MockHttpServletRequest("GET", "/steps/2");
    sent.setQueryString("continue"); // what a login's redirect adds
    header(sent, "HX-Request", hxRequest);
    header(sent, "HX-Request-Type", requestType);
    sent.setSession(saved.getSession());
    HttpSessionRequestCache cache = new HttpSessionRequestCache();
    cache.saveRequest(saved, new MockHttpServletResponse());
    MockHttpServletResponse response = new MockHttpServletResponse();
    MockFilterChain handler = new MockFilterChain();
    // Spring Security's next filter, which wraps the request again
    SecurityContextHolderAwareRequestFilter next = new SecurityContextHolderAwareRequestFilter();
    next.afterPropertiesSet();

    new RequestCacheAwareFilter(cache)
        .doFilter(sent, response, (request, to) -> next.doFilter(request, to, handler));

    HttpServletRequest handled = (HttpServletRequest) handler.getRequest();
    assertThat(handled).isNotNull();
    assertThat(handled.getHeader("HX-Request"))
        .as("the request reports the saved one's header")
        .isEqualTo(savedHxRequest);
    assertThat(
            resolver.resolveArgument(
                parameter(0), null, new ServletWebRequest(handled, response), null))
        .isEqualTo(wants);
  }

  private static void header(MockHttpServletRequest request, String name, @Nullable String value) {
    if (value != null) {
      request.addHeader(name, value);
    }
  }
}
