// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.openapi.app;

import jakarta.validation.constraints.NotBlank;

/**
 * A sign-up request, which Bean Validation checks before a handler that takes it {@code @Valid}
 * runs.
 *
 * @param id the customer's identifier
 * @param name the customer's name
 */
public record Signup(@NotBlank String id, @NotBlank String name) {}
