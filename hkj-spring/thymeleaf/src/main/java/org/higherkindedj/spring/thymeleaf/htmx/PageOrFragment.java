// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.thymeleaf.htmx;

import java.util.Objects;

/**
 * What a request asks for: the whole page, or one fragment of it for htmx to swap in.
 *
 * <p>A Spring MVC handler takes it as a parameter, and {@link PageOrFragmentArgumentResolver} reads
 * it from the request's htmx headers. A handler whose two answers differ only in their view calls
 * {@link #view(String, String)}; one that does different work for each switches on it.
 *
 * <p>Where nothing adds that resolver, as in a WebFlux handler, the parameter is {@code null}. A
 * standalone {@code MockMvc}, or an application that extends {@code WebMvcConfigurationSupport},
 * adds it itself.
 *
 * <p>A handler that sets its own {@code ETag} must give the page and the fragment different ones.
 * Otherwise a browser that holds one can get a 304 for the other, and shows the wrong one.
 */
public enum PageOrFragment {
  /** The whole page: a visit, a reload, a boosted link that replaces it, or a history restore. */
  PAGE,
  /** One fragment of the page, for an htmx request that targets part of it. */
  FRAGMENT;

  /**
   * The view to render: the template for a page, or one fragment of it.
   *
   * @param template the template's name
   * @param fragment the name of the fragment in it
   * @return {@code template} for a page, or {@code template :: fragment} for a fragment
   */
  public String view(String template, String fragment) {
    Objects.requireNonNull(template, "PageOrFragment.view needs a template, not null");
    Objects.requireNonNull(fragment, "PageOrFragment.view needs a fragment, not null");
    return switch (this) {
      case PAGE -> template;
      case FRAGMENT -> template + " :: " + fragment;
    };
  }
}
