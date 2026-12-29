// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
/**
 * The Spring Boot auto-configuration that registers {@link
 * org.higherkindedj.spring.thymeleaf.HkjDialect} with Thymeleaf, and lets a Spring MVC handler take
 * a {@link org.higherkindedj.spring.thymeleaf.htmx.PageOrFragment}. Set {@code
 * hkj.thymeleaf.enabled} to {@code false} to leave the dialect out, or exclude {@link
 * org.higherkindedj.spring.thymeleaf.autoconfigure.HkjThymeleafAutoConfiguration} to leave out
 * both.
 */
@NullMarked
package org.higherkindedj.spring.thymeleaf.autoconfigure;

import org.jspecify.annotations.NullMarked;
