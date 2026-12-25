// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.thymeleafexample.tour;

// ANCHOR: imports
import org.higherkindedj.hkt.maybe.Maybe;

// ANCHOR_END: imports

/**
 * A step, with the steps either side of it. The first step has no previous step and the last has no
 * next, so each is a {@code Maybe}, which the template renders with {@code hkj:just}.
 *
 * @param step the step shown
 * @param previous the step before it, if any
 * @param next the step after it, if any
 */
// ANCHOR: step_page
public record StepPage(Step step, Maybe<Step> previous, Maybe<Step> next) {}
// ANCHOR_END: step_page
