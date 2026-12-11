// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.example.book.optics.trees;

import java.util.List;
import java.util.Optional;
import org.higherkindedj.optics.annotations.GenerateLenses;

/**
 * A product category as a table holds it: one row for each category, naming its parent and listing
 * its ancestors from the top.
 */
// ANCHOR: category_row
@GenerateLenses
public record CategoryRow(String code, Optional<String> parentCode, List<String> ancestors) {}
// ANCHOR_END: category_row
