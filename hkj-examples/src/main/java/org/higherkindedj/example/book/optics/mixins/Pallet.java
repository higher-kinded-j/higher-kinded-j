// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.example.book.optics.mixins;

/**
 * One pallet, for the shared-optics section of the book's spec-interface page.
 *
 * <p>It stands in for a class of a carrier's client library, so it is written as such a library
 * writes one: no HKJ annotation, and a copy made through its builder.
 */
public final class Pallet {

  private final String reference;
  private final int layers;

  private Pallet(String reference, int layers) {
    this.reference = reference;
    this.layers = layers;
  }

  /**
   * Starts an empty pallet.
   *
   * @return a builder with nothing set
   */
  public static Builder builder() {
    return new Builder();
  }

  public String reference() {
    return reference;
  }

  public int layers() {
    return layers;
  }

  /**
   * Starts a copy of this pallet.
   *
   * @return a builder holding this pallet's values
   */
  public Builder toBuilder() {
    return new Builder().reference(reference).layers(layers);
  }

  /** Builds a {@link Pallet}. */
  public static final class Builder {

    private String reference = "";
    private int layers;

    private Builder() {}

    public Builder reference(String reference) {
      this.reference = reference;
      return this;
    }

    public Builder layers(int layers) {
      this.layers = layers;
      return this;
    }

    public Pallet build() {
      return new Pallet(reference, layers);
    }
  }
}
