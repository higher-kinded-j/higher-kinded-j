// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.openapi.app;

import java.util.List;
import org.higherkindedj.hkt.either.Either;
import org.higherkindedj.hkt.eitherorboth.EitherOrBoth;
import org.higherkindedj.hkt.nonemptylist.NonEmptyList;
import org.higherkindedj.hkt.validated.Validated;

/**
 * A DTO that refers to itself, through the Higher-Kinded-J types and through one of the JDK's.
 *
 * @param name the category's name
 * @param children its sub-categories, at least one
 * @param siblings the categories beside it
 * @param parent the category above it, or why there is none
 * @param checked the category once checked, or what was wrong with it
 * @param merged the category another was merged into, a warning, or both
 */
public record Category(
    String name,
    NonEmptyList<Category> children,
    List<Category> siblings,
    Either<String, Category> parent,
    Validated<List<String>, Category> checked,
    EitherOrBoth<String, Category> merged) {}
