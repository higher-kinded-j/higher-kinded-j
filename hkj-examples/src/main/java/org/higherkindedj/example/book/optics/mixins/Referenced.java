// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.example.book.optics.mixins;

import org.higherkindedj.optics.Lens;
import org.higherkindedj.optics.annotations.ViaBuilder;

/**
 * The lens every type of the carrier's library that has a reference shares. It names no source type
 * of its own: each spec extending it names one.
 *
 * @param <S> the source type the spec extending this is for
 */
// ANCHOR: mixin
public interface Referenced<S> {

  @ViaBuilder
  Lens<S, String> reference();
}
// ANCHOR_END: mixin
