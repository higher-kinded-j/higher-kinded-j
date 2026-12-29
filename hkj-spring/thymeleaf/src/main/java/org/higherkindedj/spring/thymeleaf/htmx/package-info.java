// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
/**
 * htmx support for Spring MVC handlers.
 *
 * <p>A handler that takes a {@link org.higherkindedj.spring.thymeleaf.htmx.PageOrFragment} learns
 * whether a request wants the whole page or one fragment of it, so one handler serves both. {@link
 * org.higherkindedj.spring.thymeleaf.htmx.PageOrFragmentArgumentResolver} reads it from the
 * request's htmx headers.
 */
@NullMarked
package org.higherkindedj.spring.thymeleaf.htmx;

import org.jspecify.annotations.NullMarked;
