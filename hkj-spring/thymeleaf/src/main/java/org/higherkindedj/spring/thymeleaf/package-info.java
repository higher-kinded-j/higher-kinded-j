// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
/**
 * A Thymeleaf dialect for the Higher-Kinded-J types a template receives.
 *
 * <p>{@link org.higherkindedj.spring.thymeleaf.HkjDialect} gives every template expression objects
 * that read a Higher-Kinded-J type without unwrapping it in the controller first: {@code #maybe}
 * reads a {@link org.higherkindedj.hkt.maybe.Maybe} through {@link
 * org.higherkindedj.spring.thymeleaf.MaybeExpressions}. {@link
 * org.higherkindedj.spring.thymeleaf.autoconfigure.HkjThymeleafAutoConfiguration} registers the
 * dialect with Spring Boot's template engine.
 */
@NullMarked
package org.higherkindedj.spring.thymeleaf;

import org.jspecify.annotations.NullMarked;
