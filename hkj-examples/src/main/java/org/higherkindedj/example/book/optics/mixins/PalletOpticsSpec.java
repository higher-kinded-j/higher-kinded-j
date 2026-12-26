// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.example.book.optics.mixins;

import org.higherkindedj.optics.annotations.ImportOptics;
import org.higherkindedj.optics.annotations.OpticsSpec;

/** A spec whose only lens is the one it inherits. */
// ANCHOR: spec
@ImportOptics
public interface PalletOpticsSpec extends OpticsSpec<Pallet>, Referenced<Pallet> {}
// ANCHOR_END: spec
