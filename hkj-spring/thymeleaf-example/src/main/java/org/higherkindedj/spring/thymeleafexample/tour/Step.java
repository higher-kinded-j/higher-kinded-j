// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.thymeleafexample.tour;

import org.higherkindedj.hkt.maybe.Maybe;

/**
 * One step of the tour.
 *
 * @param number the step's place in the tour, from 1
 * @param title the step's title
 * @param text what the step says
 * @param demo the fragment in {@code templates/demos.html} that shows the step's feature working,
 *     if it has one
 */
public record Step(int number, String title, String text, Maybe<String> demo) {}
