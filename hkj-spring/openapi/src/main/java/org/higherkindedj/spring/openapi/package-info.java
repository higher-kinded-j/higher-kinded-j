// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
/**
 * Teaches springdoc-openapi what the Higher-Kinded-J Effect Path return-value handlers write.
 *
 * <p>springdoc reads a controller method's declared return type. A method that returns {@code
 * Either<DomainError, User>} is written as the {@code User}, or as an error body at a status
 * resolved from the error, so the type springdoc reads is not the response. {@link
 * org.higherkindedj.spring.openapi.HkjOperationCustomizer} describes the responses the handlers
 * write, and {@link org.higherkindedj.spring.openapi.HkjModelConverter} describes the
 * Higher-Kinded-J types as the Jackson module writes them. {@link
 * org.higherkindedj.spring.openapi.autoconfigure.HkjOpenApiAutoConfiguration} registers both.
 */
@NullMarked
package org.higherkindedj.spring.openapi;

import org.jspecify.annotations.NullMarked;
