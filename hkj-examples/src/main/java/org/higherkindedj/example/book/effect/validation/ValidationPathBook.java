// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.example.book.effect.validation;

import java.util.List;
import java.util.Locale;
import java.util.stream.IntStream;
import org.higherkindedj.example.book.optics.cast.Customer;
import org.higherkindedj.example.book.optics.cast.EmailAddress;
import org.higherkindedj.hkt.Semigroups;
import org.higherkindedj.hkt.effect.EitherPath;
import org.higherkindedj.hkt.effect.Path;
import org.higherkindedj.hkt.effect.PathOps;
import org.higherkindedj.hkt.effect.ValidationPath;
import org.higherkindedj.hkt.either.Either;
import org.higherkindedj.hkt.nonemptylist.NonEmptyList;
import org.higherkindedj.hkt.validated.FieldError;
import org.higherkindedj.hkt.validated.Validated;

/**
 * The code the ValidationPath page shows: the order service's validate step, which checks a request
 * to place an order and reports every fault in it at once, and each operation the page lists, run
 * on that step's values. {@code ValidationPathBookTest} holds the claims the page makes, and the
 * book's output gate runs {@link #main} against the comments in the regions.
 */
public final class ValidationPathBook {

  private ValidationPathBook() {}

  // ANCHOR: request
  /** What a customer sends to place an order: text and numbers, none of it checked. */
  public record OrderRequest(String name, String email, List<LineRequest> lines) {}

  public record LineRequest(String sku, int quantity) {}

  /** The same request once every part of it has passed its check. */
  public record NewOrder(Customer customer, List<LineRequest> lines) {}

  // ANCHOR_END: request

  // ANCHOR: validate
  public static ValidationPath<NonEmptyList<FieldError>, NewOrder> validate(OrderRequest request) {
    return Path.fields()
        .field("name", name(request.name()))
        .field("email", email(request.email()))
        .field("lines", lines(request.lines()))
        .apply((name, email, lines) -> new NewOrder(new Customer(name, email), lines));
  }

  // ANCHOR_END: validate

  // ANCHOR: checks
  // A field the request left out is null, and is refused as a blank one is
  static ValidationPath<NonEmptyList<FieldError>, String> name(String raw) {
    return raw == null || raw.isBlank()
        ? Path.invalidNel(FieldError.of("is required"))
        : Path.validNel(raw);
  }

  static ValidationPath<NonEmptyList<FieldError>, EmailAddress> email(String raw) {
    return raw != null && raw.contains("@")
        ? Path.validNel(new EmailAddress(raw))
        : Path.invalidNel(FieldError.of("is not an email address"));
  }

  // ANCHOR_END: checks

  // ANCHOR: lines
  // Each line is checked under its position, so an error says which line it belongs to
  static ValidationPath<NonEmptyList<FieldError>, List<LineRequest>> lines(
      List<LineRequest> lines) {
    if (lines == null || lines.isEmpty()) {
      return Path.invalidNel(FieldError.of("needs at least one line"));
    }
    return PathOps.traverseValidated(
        IntStream.range(0, lines.size()).boxed().toList(),
        index -> Path.fields().field("" + index, line(lines.get(index))).apply(line -> line),
        NonEmptyList.semigroup());
  }

  static ValidationPath<NonEmptyList<FieldError>, LineRequest> line(LineRequest line) {
    if (line == null) {
      return Path.invalidNel(FieldError.of("is required"));
    }
    return Path.fields()
        .field("sku", sku(line.sku()))
        .field("quantity", quantity(line.quantity()))
        .apply(LineRequest::new);
  }

  // ANCHOR_END: lines

  static ValidationPath<NonEmptyList<FieldError>, String> sku(String raw) {
    return raw == null || raw.isBlank()
        ? Path.invalidNel(FieldError.of("is required"))
        : Path.validNel(raw);
  }

  // ANCHOR: rules
  static ValidationPath<NonEmptyList<FieldError>, String> upperCase(String raw) {
    return raw.equals(raw.toUpperCase(Locale.ROOT))
        ? Path.validNel(raw)
        : Path.invalidNel(FieldError.of("must be upper case"));
  }

  static ValidationPath<NonEmptyList<FieldError>, String> noSpaces(String raw) {
    return raw.contains(" ")
        ? Path.invalidNel(FieldError.of("must not contain spaces"))
        : Path.validNel(raw);
  }

  // ANCHOR_END: rules

  static ValidationPath<NonEmptyList<FieldError>, Integer> quantity(int raw) {
    return raw < 1 ? Path.invalidNel(FieldError.of("must be at least 1")) : Path.validNel(raw);
  }

  // ANCHOR: join
  // From here the request is on the EitherPath railway, where the first failure ends the chain
  static EitherPath<NonEmptyList<FieldError>, NewOrder> accepted(OrderRequest request) {
    return validate(request).toEitherPath();
  }

  // ANCHOR_END: join

  static OrderRequest good() {
    return new OrderRequest("Ada", "ada@example.com", List.of(new LineRequest("LAMP", 1)));
  }

  static OrderRequest bad() {
    return new OrderRequest(
        " ", "ada.example.com", List.of(new LineRequest("LAMP", 1), new LineRequest("DESK", 0)));
  }

  public static void main(String[] args) {
    OrderRequest good = good();
    OrderRequest bad = bad();

    // ANCHOR: outcomes
    Validated<NonEmptyList<FieldError>, NewOrder> placed = validate(good).run();
    // Valid(NewOrder[customer=Customer[name=Ada, email=EmailAddress[value=ada@example.com]],
    //   lines=[LineRequest[sku=LAMP, quantity=1]]])
    Validated<NonEmptyList<FieldError>, NewOrder> refused = validate(bad).run();
    // Invalid(NonEmptyList[name: is required, email: is not an email address,
    //   lines.1.quantity: must be at least 1])
    // ANCHOR_END: outcomes
    System.out.println(placed);
    System.out.println(refused);

    // ANCHOR: joined
    Either<NonEmptyList<FieldError>, NewOrder> either = accepted(bad).run();
    // Left(NonEmptyList[name: is required, email: is not an email address,
    //   lines.1.quantity: must be at least 1])
    // ANCHOR_END: joined
    System.out.println(either);

    // ANCHOR: creation
    // A valid value and an invalid one, with the errors in a NonEmptyList
    ValidationPath<NonEmptyList<FieldError>, String> named = Path.validNel("Ada");
    ValidationPath<NonEmptyList<FieldError>, String> unnamed =
        Path.invalidNel(FieldError.of("is required"));

    // With any other error type, say how two errors join: a Semigroup
    ValidationPath<List<String>, Integer> one = Path.valid(1, Semigroups.list());
    ValidationPath<List<String>, Integer> none =
        Path.invalid(List.of("must be at least 1"), Semigroups.list());

    // From a Validated that a method already returned
    Validated<List<String>, Integer> checked = Validated.valid(2);
    ValidationPath<List<String>, Integer> two = Path.validated(checked, Semigroups.list());
    // ANCHOR_END: creation

    // ANCHOR: core
    // map changes a valid value, and leaves an invalid one as it is
    Validated<NonEmptyList<FieldError>, Integer> length = named.map(String::length).run();
    // Valid(3)

    // via runs a step that needs the value, so it cannot run after a failure: the first error stays
    Validated<NonEmptyList<FieldError>, EmailAddress> chained =
        unnamed.via(given -> email(given)).run();
    // Invalid(NonEmptyList[is required])
    // ANCHOR_END: core
    System.out.println(length);
    System.out.println(chained);

    // ANCHOR: accumulation
    ValidationPath<NonEmptyList<FieldError>, String> nameCheck = name(bad.name());
    ValidationPath<NonEmptyList<FieldError>, EmailAddress> emailCheck = email(bad.email());
    ValidationPath<NonEmptyList<FieldError>, List<LineRequest>> linesCheck = lines(bad.lines());

    // zipWith3Accum keeps every error
    Validated<NonEmptyList<FieldError>, NewOrder> all =
        nameCheck
            .zipWith3Accum(emailCheck, linesCheck, (n, e, l) -> new NewOrder(new Customer(n, e), l))
            .run();
    // Invalid(NonEmptyList[is required, is not an email address, 1.quantity: must be at least 1])

    // zipWith3 stops at the first
    Validated<NonEmptyList<FieldError>, NewOrder> first =
        nameCheck
            .zipWith3(emailCheck, linesCheck, (n, e, l) -> new NewOrder(new Customer(n, e), l))
            .run();
    // Invalid(NonEmptyList[is required])
    // ANCHOR_END: accumulation
    System.out.println(all);
    System.out.println(first);

    // ANCHOR: combining
    // andAlso runs a second rule on the same text, keeps both errors, and keeps the first value
    Validated<NonEmptyList<FieldError>, String> twoFaults =
        upperCase("lamp 1").andAlso(noSpaces("lamp 1")).run();
    // Invalid(NonEmptyList[must be upper case, must not contain spaces])
    Validated<NonEmptyList<FieldError>, String> passed =
        upperCase("LAMP").andAlso(noSpaces("LAMP")).run();
    // Valid(LAMP)
    // ANCHOR_END: combining
    System.out.println(twoFaults);
    System.out.println(passed);

    // ANCHOR: extraction
    ValidationPath<NonEmptyList<FieldError>, NewOrder> result = validate(bad);

    // run() gives the Validated itself, to return or to switch over
    Validated<NonEmptyList<FieldError>, NewOrder> validated = result.run();
    // Invalid(NonEmptyList[name: is required, email: is not an email address,
    //   lines.1.quantity: must be at least 1])

    // fold gives one value, from the errors or from the valid value, errors first
    String reply =
        result.fold(
            errors -> errors.size() + " faults, the first in " + errors.head().pathString(),
            order -> "placed for " + order.customer().name());
    // 3 faults, the first in name
    // ANCHOR_END: extraction
    System.out.println(validated);
    System.out.println(reply);
  }
}
