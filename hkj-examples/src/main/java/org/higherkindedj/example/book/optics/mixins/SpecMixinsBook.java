// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.example.book.optics.mixins;

/**
 * The shared lens at work, shown on the book's <a
 * href="https://higher-kinded-j.github.io/latest/optics/optics_spec_interfaces.html">Taming JSON
 * with Jackson</a> page. The page {@code {{#include}}}s the anchored region, and {@code
 * SpecMixinsBookTest} holds the values its comments claim.
 */
public final class SpecMixinsBook {

  private SpecMixinsBook() {}

  /** What the page's writes return, so the test can read each. */
  record Rebooked(Parcel parcel, Pallet pallet) {}

  static Rebooked rebook(Parcel parcel, Pallet pallet) {
    // ANCHOR: use
    Parcel rebookedParcel = ParcelOptics.reference().set("NORTH-7", parcel);
    Pallet rebookedPallet = PalletOptics.reference().set("NORTH-7", pallet);
    // each a copy under the new reference; the parcel's grams and the pallet's layers are untouched
    // ANCHOR_END: use
    return new Rebooked(rebookedParcel, rebookedPallet);
  }
}
