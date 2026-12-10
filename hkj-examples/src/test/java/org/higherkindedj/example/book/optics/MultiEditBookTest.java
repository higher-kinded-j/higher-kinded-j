// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.example.book.optics;

import static org.assertj.core.api.Assertions.assertThat;
import static org.higherkindedj.optics.edit.Edit.modify;
import static org.higherkindedj.optics.edit.Edit.modifyIfPresent;
import static org.higherkindedj.optics.edit.Edit.parseIfPresent;
import static org.higherkindedj.optics.edit.Edit.setIfPresent;

import java.math.BigDecimal;
import java.util.List;
import org.higherkindedj.example.book.optics.cast.OrderFocus;
import org.higherkindedj.optics.edit.Change;
import org.higherkindedj.optics.edit.Edits;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Holds the Many Edits at Once page's claims that its output comments cannot: {@code
 * BookExampleOutputTest} runs {@link MultiEditBook}'s {@code main} for the rest.
 */
@DisplayName("the Many Edits at Once page")
class MultiEditBookTest {

  @Test
  @DisplayName("a generated path is labelled with its component, and a composed one joins them")
  void generatedPathsLabelThemselves() {
    assertThat(LineItemFocus.sku().pathString()).isEqualTo("sku");
    assertThat(OrderFocus.customer().email().value().pathString())
        .isEqualTo("customer.email.value");
  }

  @Test
  @DisplayName("checkpoint: two edits on one path run left to right, each seeing the last")
  void checkpointOverlappingEdits() {
    LineItem three = new LineItem("LAMP", 3, new BigDecimal("40.00"));

    LineItem after =
        Edits.combine(
                modify(MultiEditBook.QUANTITY, q -> q + 1),
                modify(MultiEditBook.QUANTITY, q -> q * 2))
            .apply(three);

    assertThat(after.quantity()).isEqualTo(8);
  }

  @Test
  @DisplayName("checkpoint: one bad field and nothing is written, not even the good edit")
  void checkpointValidateThenWrite() {
    LineItem lamp = new LineItem("LAMP", 1, new BigDecimal("40.00"));

    var patched =
        Edits.accumulate(
                parseIfPresent(MultiEditBook.SKU, "  ", SkuParser::parse),
                modifyIfPresent(MultiEditBook.QUANTITY, 2, (delta, qty) -> qty + delta),
                parseIfPresent(MultiEditBook.PRICE, "forty", PriceParser::parse))
            .apply(lamp);

    assertThat(patched).hasToString("Invalid(NonEmptyList[sku: not a SKU, price: not a price])");
  }

  @Test
  @DisplayName("a change names its path and both values, and equal values make no changes")
  void changesRecordWhatDiffers() {
    LineItem stored = new LineItem("LAMP", 1, new BigDecimal("40.00"));
    LineItem submitted = new LineItem("LAMP", 4, new BigDecimal("40.00"));

    List<Change<LineItem, ?>> changes =
        Edits.diff(
            stored, submitted, MultiEditBook.SKU, MultiEditBook.QUANTITY, MultiEditBook.PRICE);

    assertThat(changes)
        .singleElement()
        .satisfies(
            change -> {
              assertThat(change.pathString()).isEqualTo("quantity");
              assertThat((Object) change.before()).isEqualTo(1);
              assertThat((Object) change.after()).isEqualTo(4);
            });
    assertThat(Edits.diff(stored, stored, MultiEditBook.SKU, MultiEditBook.QUANTITY)).isEmpty();
  }

  @Test
  @DisplayName("with every field listed, the changes take the first value to the second")
  void changesRebuildTheSecondValue() {
    LineItem stored = new LineItem("LAMP", 1, new BigDecimal("40.00"));
    LineItem submitted = new LineItem("LAMP-2", 4, new BigDecimal("45.00"));

    var changes =
        Edits.diff(
            stored, submitted, MultiEditBook.SKU, MultiEditBook.QUANTITY, MultiEditBook.PRICE);

    assertThat(Edits.combine(changes).apply(stored)).isEqualTo(submitted);
    assertThat(Edits.accumulate(changes).apply(stored))
        .hasToString("Valid(LineItem[sku=LAMP-2, quantity=4, price=45.00])");
  }

  @Test
  @DisplayName("a field resubmitted unchanged is not written, where setIfPresent writes it")
  void unchangedFieldIsNotWritten() {
    LineItem stored = new LineItem("LAMP", 1, new BigDecimal("40.00"));
    LineItem submitted = new LineItem("LAMP", 4, new BigDecimal("40.00"));
    LineItem renamedSince = new LineItem("LAMP-B", 1, new BigDecimal("40.00"));

    LineItem fromDiff =
        Edits.combine(Edits.diff(stored, submitted, MultiEditBook.SKU, MultiEditBook.QUANTITY))
            .apply(renamedSince);
    LineItem fromCapture =
        Edits.combine(
                setIfPresent(MultiEditBook.SKU, submitted.sku()),
                setIfPresent(MultiEditBook.QUANTITY, submitted.quantity()))
            .apply(renamedSince);

    assertThat(fromDiff.sku()).isEqualTo("LAMP-B");
    assertThat(fromCapture.sku()).isEqualTo("LAMP");
  }
}
