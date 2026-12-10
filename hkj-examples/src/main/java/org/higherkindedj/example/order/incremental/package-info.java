// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.

/**
 * Three ways to accumulate the order workflow's results, compared side by side.
 *
 * <p>Each runs the same eight steps of {@link
 * org.higherkindedj.example.order.incremental.OrderSteps} through {@code For}, {@code toState()}
 * and {@code ForState}. They differ in what the accumulator's type says about the values a step has
 * not produced yet:
 *
 * <ul>
 *   <li>{@link org.higherkindedj.example.order.incremental.LensWorkflow}: one record, the later
 *       fields null until their step runs. The type says nothing.
 *   <li>{@link org.higherkindedj.example.order.incremental.StagedWorkflow}: one record per stage,
 *       each with exactly the values present so far.
 *   <li>{@link org.higherkindedj.example.order.incremental.PhasedWorkflow}: one class with a
 *       phantom type parameter per later field, recording whether it is filled.
 * </ul>
 */
@NullMarked
package org.higherkindedj.example.order.incremental;

import org.jspecify.annotations.NullMarked;
