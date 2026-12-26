// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.example.book.optics.mixins;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Arrays;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Holds what the Taming JSON with Jackson page says of an optic two specs share. */
@DisplayName("Sharing optics between specs: one lens declared once, over two external types")
class SpecMixinsBookTest {

  private static final Parcel PARCEL = Parcel.builder().reference("SOUTH-1").grams(750).build();
  private static final Pallet PALLET = Pallet.builder().reference("SOUTH-2").layers(4).build();

  @Test
  @DisplayName("each spec's lens writes its own type and leaves the rest of it alone")
  void eachSpecWritesItsOwnType() {
    SpecMixinsBook.Rebooked rebooked = SpecMixinsBook.rebook(PARCEL, PALLET);

    assertThat(rebooked.parcel().reference()).isEqualTo("NORTH-7");
    assertThat(rebooked.parcel().grams()).isEqualTo(750);
    assertThat(rebooked.pallet().reference()).isEqualTo("NORTH-7");
    assertThat(rebooked.pallet().layers()).isEqualTo(4);
    assertThat(PARCEL.reference()).isEqualTo("SOUTH-1");
    assertThat(PALLET.reference()).isEqualTo("SOUTH-2");
  }

  @Test
  @DisplayName("a spec has the optics it declares and the ones it inherits, and no others")
  void aSpecHasItsOwnOpticsAndTheInheritedOnes() {
    assertThat(publicMethodsOf(ParcelOptics.class)).containsExactlyInAnyOrder("grams", "reference");
    assertThat(publicMethodsOf(PalletOptics.class)).containsExactly("reference");
  }

  private static String[] publicMethodsOf(Class<?> generated) {
    return Arrays.stream(generated.getDeclaredMethods())
        .filter(method -> Modifier.isPublic(method.getModifiers()))
        .map(Method::getName)
        .toArray(String[]::new);
  }
}
