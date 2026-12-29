// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.example.book.effect.cookbook;

import static org.assertj.core.api.Assertions.assertThat;
import static org.higherkindedj.example.book.effect.cookbook.CookbookBook.address;

import java.util.stream.Stream;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import org.higherkindedj.example.book.effect.cookbook.CookbookBook.AddressForm;
import org.higherkindedj.hkt.nonemptylist.NonEmptyList;

/** The Cookbook page's example of a property: one rule, held over many inputs. */
class CookbookBookPropertyTest {

  // ANCHOR: test_property
  @Property(tries = 50)
  void reportsOneFaultForEachBlankField(
      @ForAll("fields") String street,
      @ForAll("fields") String city,
      @ForAll("fields") String postcode) {
    long blank = Stream.of(street, city, postcode).filter(String::isBlank).count();

    int faults =
        address(new AddressForm(street, city, postcode)).run().fold(NonEmptyList::size, valid -> 0);

    assertThat(faults).isEqualTo((int) blank);
  }

  @Provide
  Arbitrary<String> fields() {
    return Arbitraries.of("", "  ", "York", "YO1 7HH");
  }
  // ANCHOR_END: test_property
}
