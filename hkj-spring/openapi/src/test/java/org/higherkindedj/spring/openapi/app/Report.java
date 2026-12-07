// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.openapi.app;

import java.util.List;
import org.higherkindedj.hkt.Unit;
import org.higherkindedj.hkt.either.Either;
import org.higherkindedj.hkt.eitherorboth.EitherOrBoth;
import org.higherkindedj.hkt.nonemptylist.NonEmptyList;
import org.higherkindedj.hkt.validated.Validated;

/**
 * A plain DTO that nests the Higher-Kinded-J types, which Jackson writes in their wire shapes.
 *
 * @param lookups one Either per lookup
 * @param tags at least one tag
 * @param score a validated score
 * @param partial a result that may carry a warning beside its value
 * @param acknowledged always null
 */
public record Report(
    List<Either<ShopError, Item>> lookups,
    NonEmptyList<String> tags,
    Validated<List<String>, Integer> score,
    EitherOrBoth<String, Integer> partial,
    Unit acknowledged) {}
