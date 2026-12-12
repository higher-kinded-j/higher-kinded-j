// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.optics.edit;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Objects;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Label;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import org.higherkindedj.hkt.Update;
import org.higherkindedj.optics.Lens;
import org.higherkindedj.optics.focus.FocusPath;

/**
 * Property-based tests for the laws {@link Edits#diff(Object, Object, FocusPath[])} documents, over
 * lawful fields that do not overlap:
 *
 * <ul>
 *   <li><b>Replay:</b> every listed field of {@code diff(prior, next).apply(prior)} reads as in
 *       {@code next}, so with every component listed the result equals {@code next};
 *   <li><b>Identity:</b> {@code diff(s, s)} is empty;
 *   <li><b>Locality:</b> on any source, each field that differs is written and every other field is
 *       left as the source has it.
 * </ul>
 *
 * <p>The values draw from small domains, so two values often agree on a field and a diff over them
 * is often sparse.
 */
class EditsDiffLawsPropertyTest {

  record Order(String email, String sku, int quantity) {}

  private static final FocusPath<Order, String> EMAIL =
      FocusPath.of(Lens.of(Order::email, (o, e) -> new Order(e, o.sku(), o.quantity())), "email");
  private static final FocusPath<Order, String> SKU =
      FocusPath.of(Lens.of(Order::sku, (o, s) -> new Order(o.email(), s, o.quantity())), "sku");
  private static final FocusPath<Order, Integer> QUANTITY =
      FocusPath.of(
          Lens.of(Order::quantity, (o, q) -> new Order(o.email(), o.sku(), q)), "quantity");

  private static final List<FocusPath<Order, ?>> EVERY_FIELD = List.of(EMAIL, SKU, QUANTITY);

  @Provide
  Arbitrary<Order> orders() {
    return Combinators.combine(
            Arbitraries.of("a@example.com", "b@example.com"),
            Arbitraries.of("LAMP", "DESK", "CHAIR"),
            Arbitraries.integers().between(1, 3))
        .as(Order::new);
  }

  @Provide
  Arbitrary<List<FocusPath<Order, ?>>> fields() {
    return Arbitraries.subsetOf(EVERY_FIELD).map(List::copyOf);
  }

  @Property(tries = 50)
  @Label("Replay: combine(diff(prior, next, every field)).apply(prior) == next")
  void replayRebuildsNextWhenEveryComponentIsListed(
      @ForAll("orders") Order prior, @ForAll("orders") Order next) {
    assertThat(Edits.combine(Edits.diff(prior, next, EVERY_FIELD)).apply(prior)).isEqualTo(next);
  }

  @Property(tries = 50)
  @Label("Replay: on prior, each listed field reads as in next and each unlisted one as in prior")
  void replayGivesEveryListedFieldItsValueInNext(
      @ForAll("orders") Order prior,
      @ForAll("orders") Order next,
      @ForAll("fields") List<FocusPath<Order, ?>> fields) {
    Order replayed = Edits.combine(Edits.diff(prior, next, fields)).apply(prior);

    for (FocusPath<Order, ?> field : EVERY_FIELD) {
      Order expected = fields.contains(field) ? next : prior;
      assertThat((Object) field.get(replayed)).isEqualTo(field.get(expected));
    }
  }

  @Property(tries = 50)
  @Label("Identity: diff(s, s, fields) is empty")
  void identityHasNoChanges(
      @ForAll("orders") Order order, @ForAll("fields") List<FocusPath<Order, ?>> fields) {
    assertThat(Edits.diff(order, order, fields)).isEmpty();
  }

  @Property(tries = 50)
  @Label("Locality: on any source, only the fields that differ are written")
  void localityWritesOnlyWhatDiffersOnAnySource(
      @ForAll("orders") Order prior,
      @ForAll("orders") Order next,
      @ForAll("orders") Order source,
      @ForAll("fields") List<FocusPath<Order, ?>> fields) {
    Update<Order> update = Edits.combine(Edits.diff(prior, next, fields));
    Order written = update.apply(source);

    for (FocusPath<Order, ?> field : EVERY_FIELD) {
      boolean differs =
          fields.contains(field) && !Objects.equals(field.get(prior), field.get(next));
      assertThat((Object) field.get(written)).isEqualTo(field.get(differs ? next : source));
    }
  }

  @Property(tries = 50)
  @Label("A change records its field's value on each side, and the two differ")
  void changesRecordBothSidesOfEachFieldThatDiffers(
      @ForAll("orders") Order prior, @ForAll("orders") Order next) {
    for (Change<Order, ?> change : Edits.diff(prior, next, EVERY_FIELD)) {
      assertThat((Object) change.before()).isEqualTo(change.path().get(prior));
      assertThat((Object) change.after()).isEqualTo(change.path().get(next));
      assertThat((Object) change.before()).isNotEqualTo(change.after());
    }
  }
}
