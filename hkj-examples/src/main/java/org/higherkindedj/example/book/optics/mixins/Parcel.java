// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.example.book.optics.mixins;

/**
 * One parcel, for the shared-optics section of the book's spec-interface page.
 *
 * <p>It stands in for a class of a carrier's client library, so it is written as such a library
 * writes one: no HKJ annotation, and a copy made through its builder.
 */
public final class Parcel {

  private final String reference;
  private final int grams;

  private Parcel(String reference, int grams) {
    this.reference = reference;
    this.grams = grams;
  }

  /**
   * Starts an empty parcel.
   *
   * @return a builder with nothing set
   */
  public static Builder builder() {
    return new Builder();
  }

  public String reference() {
    return reference;
  }

  public int grams() {
    return grams;
  }

  /**
   * Starts a copy of this parcel.
   *
   * @return a builder holding this parcel's values
   */
  public Builder toBuilder() {
    return new Builder().reference(reference).grams(grams);
  }

  /** Builds a {@link Parcel}. */
  public static final class Builder {

    private String reference = "";
    private int grams;

    private Builder() {}

    public Builder reference(String reference) {
      this.reference = reference;
      return this;
    }

    public Builder grams(int grams) {
      this.grams = grams;
      return this;
    }

    public Parcel build() {
      return new Parcel(reference, grams);
    }
  }
}
