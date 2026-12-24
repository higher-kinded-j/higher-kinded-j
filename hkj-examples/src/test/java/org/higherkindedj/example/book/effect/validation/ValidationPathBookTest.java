// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.example.book.effect.validation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.higherkindedj.example.book.effect.validation.ValidationPathBook.accepted;
import static org.higherkindedj.example.book.effect.validation.ValidationPathBook.bad;
import static org.higherkindedj.example.book.effect.validation.ValidationPathBook.email;
import static org.higherkindedj.example.book.effect.validation.ValidationPathBook.good;
import static org.higherkindedj.example.book.effect.validation.ValidationPathBook.lines;
import static org.higherkindedj.example.book.effect.validation.ValidationPathBook.name;
import static org.higherkindedj.example.book.effect.validation.ValidationPathBook.validate;
import static org.higherkindedj.hkt.assertions.EitherAssert.assertThatEither;

import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.higherkindedj.example.book.effect.validation.ValidationPathBook.LineRequest;
import org.higherkindedj.example.book.effect.validation.ValidationPathBook.NewOrder;
import org.higherkindedj.example.book.effect.validation.ValidationPathBook.OrderRequest;
import org.higherkindedj.example.book.optics.cast.Customer;
import org.higherkindedj.example.book.optics.cast.EmailAddress;
import org.higherkindedj.hkt.effect.ValidationPath;
import org.higherkindedj.hkt.nonemptylist.NonEmptyList;
import org.higherkindedj.hkt.validated.FieldError;
import org.higherkindedj.hkt.validated.Validated;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Holds the claims the ValidationPath page makes about the order service's validate step. */
@DisplayName("ValidationPath: the validate step, and every fault in a request at once")
class ValidationPathBookTest {

  private static List<String> faults(Validated<NonEmptyList<FieldError>, ?> result) {
    return result.getError().stream().map(FieldError::toString).toList();
  }

  @Test
  @DisplayName("a request with nothing wrong gives the checked order")
  void acceptsAGoodRequest() {
    Validated<NonEmptyList<FieldError>, NewOrder> result = validate(good()).run();

    assertThat(result.isValid()).isTrue();
    assertThat(result.get())
        .isEqualTo(
            new NewOrder(
                new Customer("Ada", new EmailAddress("ada@example.com")),
                List.of(new LineRequest("LAMP", 1))));
  }

  @Test
  @DisplayName("a request with three faults reports all three, each under its field")
  void reportsEveryFaultUnderItsField() {
    assertThat(faults(validate(bad()).run()))
        .containsExactly(
            "name: is required",
            "email: is not an email address",
            "lines.1.quantity: must be at least 1");
  }

  @Test
  @DisplayName("each bad line is reported under its own position, and both its fields are checked")
  void locatesEachBadLine() {
    OrderRequest request =
        new OrderRequest(
            "Ada",
            "ada@example.com",
            List.of(new LineRequest(" ", 0), new LineRequest("LAMP", 1), new LineRequest("", 2)));

    assertThat(faults(validate(request).run()))
        .containsExactly(
            "lines.0.sku: is required",
            "lines.0.quantity: must be at least 1",
            "lines.2.sku: is required");
  }

  @Test
  @DisplayName("a request with no lines is refused under the lines field")
  void refusesARequestWithNoLines() {
    OrderRequest request = new OrderRequest("Ada", "ada@example.com", List.of());

    assertThat(faults(validate(request).run())).containsExactly("lines: needs at least one line");
  }

  @Test
  @DisplayName("a field that is missing, and so null, is a fault like any other")
  void reportsMissingFields() {
    OrderRequest nothing = new OrderRequest(null, null, null);
    OrderRequest nothingInItsLines =
        new OrderRequest("Ada", "ada@example.com", Arrays.asList(null, new LineRequest(null, 1)));

    assertThat(faults(validate(nothing).run()))
        .containsExactly(
            "name: is required",
            "email: is not an email address",
            "lines: needs at least one line");
    assertThat(faults(validate(nothingInItsLines).run()))
        .containsExactly("lines.0: is required", "lines.1.sku: is required");
  }

  @Test
  @DisplayName("checkpoint: zipWith3 over the same three checks keeps the first error only")
  void zipWith3KeepsTheFirstErrorOnly() {
    OrderRequest bad = bad();

    // ANCHOR: zip_first
    ValidationPath<NonEmptyList<FieldError>, NewOrder> zipped =
        name(bad.name())
            .zipWith3(
                email(bad.email()),
                lines(bad.lines()),
                (name, email, lines) -> new NewOrder(new Customer(name, email), lines));

    assertThat(faults(zipped.run())).containsExactly("is required");
    // ANCHOR_END: zip_first
  }

  @Test
  @DisplayName("checkpoint: errors come out in the order of the field calls")
  void errorsComeOutInFieldOrder() {
    // The faults sit in the second of the request's two lines, its email address and its name
    OrderRequest request =
        new OrderRequest("", "nobody", List.of(new LineRequest("LAMP", 1), new LineRequest("", 1)));

    assertThat(validate(request).run().getError().stream().map(FieldError::pathString).toList())
        .containsExactly("name", "email", "lines.1.sku");
  }

  @Test
  @DisplayName("toEitherPath keeps every error, as the Left")
  void joinsTheEitherRailwayWithEveryError() {
    assertThatEither(accepted(good()).run()).isRight();
    assertThat(accepted(bad()).run().getLeft().size()).isEqualTo(3);
  }

  @Test
  @DisplayName("via does not call its step after a failure, so the first error is the only one")
  void viaStopsAtTheFirstError() {
    AtomicInteger called = new AtomicInteger();

    Validated<NonEmptyList<FieldError>, EmailAddress> chained =
        name(" ")
            .via(
                given -> {
                  called.incrementAndGet();
                  return email("not an address");
                })
            .run();

    assertThat(faults(chained)).containsExactly("is required");
    assertThat(called).hasValue(0);
  }

  @Test
  @DisplayName("mapError throws for an invalid path, and mapErrorWith changes its errors")
  void mapErrorNeedsASemigroupForAnInvalidPath() {
    ValidationPath<NonEmptyList<FieldError>, String> unnamed = name(" ");

    // ANCHOR: map_error
    assertThatThrownBy(() -> unnamed.mapError(errors -> errors.map(FieldError::toString)))
        .isInstanceOf(UnsupportedOperationException.class);

    ValidationPath<NonEmptyList<String>, String> described =
        unnamed.mapErrorWith(errors -> errors.map(FieldError::message), NonEmptyList.semigroup());
    assertThat(described.run().getError().head()).isEqualTo("is required");
    // ANCHOR_END: map_error
  }

  @Test
  @DisplayName("fold gives one value from the errors or from the valid value, errors first")
  void foldTakesTheErrorsFirst() {
    String refused =
        validate(bad())
            .fold(
                errors -> errors.size() + " faults, the first in " + errors.head().pathString(),
                order -> "placed for " + order.customer().name());
    String placed =
        validate(good())
            .fold(errors -> "refused", order -> "placed for " + order.customer().name());

    assertThat(refused).isEqualTo("3 faults, the first in name");
    assertThat(placed).isEqualTo("placed for Ada");
  }
}
