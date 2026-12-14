// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.

/**
 * The engine that runs the groups of subtasks behind {@code Par}, {@code Scope} and the parallel
 * stream operations, and the seam another module provides one through.
 *
 * <p>{@link org.higherkindedj.hkt.vtask.spi.ScopeEngine} says which engine runs, how to provide one
 * and what each must guarantee. Application code forks through {@code Par} and {@code Scope}, and
 * has no need of this package.
 */
@NullMarked
package org.higherkindedj.hkt.vtask.spi;

import org.jspecify.annotations.NullMarked;
