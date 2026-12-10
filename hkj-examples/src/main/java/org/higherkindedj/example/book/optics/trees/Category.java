// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.example.book.optics.trees;

import java.util.List;
import org.higherkindedj.optics.annotations.GenerateLenses;

/** A product category that holds its sub-categories: the nested shape of a tree. */
// ANCHOR: category
@GenerateLenses
public record Category(String name, List<Category> children) {}
// ANCHOR_END: category
