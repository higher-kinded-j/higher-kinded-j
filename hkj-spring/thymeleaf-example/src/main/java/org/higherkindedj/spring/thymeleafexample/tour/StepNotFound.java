// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.thymeleafexample.tour;

// ANCHOR: imports
import org.higherkindedj.spring.http.ViewCarrier;

// ANCHOR_END: imports

/**
 * The step asked for is not in the tour.
 *
 * <p>The starter writes it at 404, which the class name gives it. It names the view it renders in,
 * so a {@code Left} for the whole page renders the page and one for htmx renders only the panel.
 *
 * @param number the step asked for
 * @param viewName the view to render the error in
 */
// ANCHOR: step_not_found
public record StepNotFound(int number, String viewName) implements ViewCarrier {}
// ANCHOR_END: step_not_found
