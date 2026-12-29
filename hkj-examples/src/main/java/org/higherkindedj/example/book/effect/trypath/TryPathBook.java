// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.example.book.effect.trypath;

import java.io.IOException;
import java.math.BigDecimal;
import java.util.Map;
import org.higherkindedj.hkt.effect.Path;
import org.higherkindedj.hkt.effect.TryPath;
import org.higherkindedj.hkt.either.Either;
import org.higherkindedj.hkt.trymonad.Try;

/**
 * The code the TryPath page shows: a price read from a supplier's feed, where reading and parsing
 * can each throw, and each operation the page lists, run on that price. {@code TryPathBookTest}
 * holds the claims the page makes, and the book's output gate runs {@link #main} against the
 * comments in the regions.
 */
public final class TryPathBook {

  private TryPathBook() {}

  static final BigDecimal LIST_PRICE = new BigDecimal("45.00");

  /** The pricing step's own error, for a caller that wants a typed one. */
  record PriceUnknown(String sku) {}

  /** A supplier's price feed: one line of text for an item, read over the network. */
  @FunctionalInterface
  interface SupplierFeed {
    String line(String sku) throws IOException;
  }

  // ANCHOR: price
  // The feed answers "LAMP,40.00". Reading it can throw, and so can each step that parses it
  static TryPath<BigDecimal> priceOf(SupplierFeed feed, String sku) {
    return Path.tryPath(Try.attempt(() -> feed.line(sku)))
        .map(line -> line.split(",")[1])
        .map(BigDecimal::new);
  }

  // ANCHOR_END: price

  // ANCHOR: describe
  static String describe(TryPath<BigDecimal> price) {
    return price.fold(
        thrown -> "no price: " + thrown.getClass().getSimpleName(), amount -> "price " + amount);
  }

  // ANCHOR_END: describe

  /** A feed that holds a good line, a line with no price and a line whose price is not a number. */
  static SupplierFeed feed() {
    Map<String, String> lines = Map.of("LAMP", "LAMP,40.00", "DESK", "DESK", "RUG", "RUG,call us");
    return sku -> {
      String line = lines.get(sku);
      if (line == null) {
        throw new IOException("feed has no line for " + sku);
      }
      return line;
    };
  }

  public static void main(String[] args) {
    SupplierFeed feed = feed();

    // ANCHOR: outcomes
    Try<BigDecimal> lamp = priceOf(feed, "LAMP").run();
    // Success(40.00)
    String desk = describe(priceOf(feed, "DESK")); // the line has no comma
    // no price: ArrayIndexOutOfBoundsException
    String rug = describe(priceOf(feed, "RUG")); // "call us" is not a number
    // no price: NumberFormatException
    String chair = describe(priceOf(feed, "CHAIR")); // the feed has no such line
    // no price: IOException
    // ANCHOR_END: outcomes
    System.out.println(lamp);
    System.out.println(desk);
    System.out.println(rug);
    System.out.println(chair);

    // ANCHOR: creation
    // A success, and a failure
    TryPath<BigDecimal> known = Path.success(new BigDecimal("40.00"));
    TryPath<BigDecimal> failed = Path.failure(new IOException("feed unreachable"));

    // From code that may throw an unchecked exception
    TryPath<BigDecimal> parsed = Path.tryOf(() -> new BigDecimal("40.00"));

    // From code that may throw a checked exception: Try.attempt takes it, Path.tryPath wraps it
    TryPath<String> read = Path.tryPath(Try.attempt(() -> feed.line("LAMP")));
    // ANCHOR_END: creation

    // ANCHOR: core
    // map changes the value; an exception its function throws becomes the failure
    Try<BigDecimal> withTax = known.map(price -> price.multiply(new BigDecimal("1.20"))).run();
    // Success(48.0000)

    // via runs a step that returns a TryPath of its own
    Try<BigDecimal> deskPrice = read.via(line -> priceOf(feed, "DESK")).run();

    // zipWith joins two results that do not depend on each other
    Try<BigDecimal> pair = known.zipWith(parsed, BigDecimal::add).run();
    // Success(80.00)
    // ANCHOR_END: core
    System.out.println(withTax);
    System.out.println(pair);

    // ANCHOR: errors
    // recover puts a value in place of any exception
    Try<BigDecimal> orList = priceOf(feed, "RUG").recover(thrown -> LIST_PRICE).run();
    // Success(45.00)

    // recoverWith chooses by exception: a missing line has a list price, a bad line stays a failure
    TryPath<BigDecimal> missingOnly =
        priceOf(feed, "CHAIR")
            .recoverWith(
                thrown ->
                    thrown instanceof IOException
                        ? Path.success(LIST_PRICE)
                        : Path.failure(thrown));
    // Success(45.00)

    // orElse tries another computation, which runs only after a failure
    Try<BigDecimal> otherItem = priceOf(feed, "RUG").orElse(() -> priceOf(feed, "LAMP")).run();
    // Success(40.00)

    // mapException changes the exception and stays a TryPath
    String wrapped =
        describe(priceOf(feed, "RUG").mapException(thrown -> new IllegalStateException(thrown)));
    // no price: IllegalStateException

    // mapError leaves for an EitherPath, with an error of your own type
    Either<PriceUnknown, BigDecimal> typed =
        priceOf(feed, "CHAIR").mapError(thrown -> new PriceUnknown("CHAIR")).run();
    // Left(PriceUnknown[sku=CHAIR])
    // ANCHOR_END: errors
    System.out.println(orList);
    System.out.println(missingOnly.run());
    System.out.println(otherItem);
    System.out.println(wrapped);
    System.out.println(typed);

    // ANCHOR: extraction
    TryPath<BigDecimal> rugPrice = priceOf(feed, "RUG");

    Try<BigDecimal> asTry = rugPrice.run();
    BigDecimal orDefault = rugPrice.getOrElse(LIST_PRICE);
    // 45.00
    String described = describe(rugPrice);
    // ANCHOR_END: extraction
    System.out.println(orDefault);

    System.out.println(failed.run().isFailure() + " " + deskPrice.isFailure());
    System.out.println(asTry.isFailure() + " " + described);
  }
}
