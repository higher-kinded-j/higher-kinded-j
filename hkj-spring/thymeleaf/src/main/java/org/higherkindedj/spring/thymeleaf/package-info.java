// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
/**
 * A Thymeleaf dialect for the Higher-Kinded-J types a template receives.
 *
 * <p>{@link org.higherkindedj.spring.thymeleaf.HkjDialect} gives every template attributes that
 * render an element for one branch of a value, such as {@code hkj:just} for a {@link
 * org.higherkindedj.hkt.maybe.Maybe} and {@code hkj:right} for an {@link
 * org.higherkindedj.hkt.either.Either}. It also gives expression objects that read a value inside
 * an expression: {@code #maybe} reads a {@code Maybe} through {@link
 * org.higherkindedj.spring.thymeleaf.MaybeExpressions}. {@link
 * org.higherkindedj.spring.thymeleaf.autoconfigure.HkjThymeleafAutoConfiguration} registers the
 * dialect with Spring Boot's template engine.
 */
@NullMarked
package org.higherkindedj.spring.thymeleaf;

import org.jspecify.annotations.NullMarked;
