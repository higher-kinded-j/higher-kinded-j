// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.example.book.optics.mixins;

import org.higherkindedj.optics.Lens;
import org.higherkindedj.optics.annotations.ImportOptics;
import org.higherkindedj.optics.annotations.OpticsSpec;
import org.higherkindedj.optics.annotations.ViaBuilder;

/** A spec with a lens of its own beside the one it inherits. */
// ANCHOR: spec
@ImportOptics
public interface ParcelOpticsSpec extends OpticsSpec<Parcel>, Referenced<Parcel> {

  @ViaBuilder
  Lens<Parcel, Integer> grams();
}
// ANCHOR_END: spec
