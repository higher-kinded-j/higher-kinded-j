// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.example.controller;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;

/**
 * Request DTO for a sign-up checked by Bean Validation before the handler runs. Used by {@link
 * ValidationController} to show the bean validation bridge.
 *
 * @param email the user's email address
 * @param firstName the user's first name
 * @param lastName the user's last name
 */
public record SignupRequest(
    @NotBlank @Email String email, @NotBlank String firstName, @NotBlank String lastName) {}
