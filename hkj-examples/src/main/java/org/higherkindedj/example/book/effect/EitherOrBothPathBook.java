// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.example.book.effect;

import java.math.BigDecimal;
import org.higherkindedj.example.book.optics.cast.LineItem;
import org.higherkindedj.hkt.Semigroups;
import org.higherkindedj.hkt.effect.EitherOrBothPath;
import org.higherkindedj.hkt.effect.Path;
import org.higherkindedj.hkt.eitherorboth.EitherOrBoth;
import org.higherkindedj.hkt.maybe.Maybe;
import org.higherkindedj.hkt.nonemptylist.NonEmptyList;

/**
 * The code shown on the book's <a
 * href="https://higher-kinded-j.github.io/effect/path_either_or_both.html">EitherOrBothPath</a>
 * page. The page {@code {{#include}}}s the anchored regions, so it cannot drift from the API.
 */
public final class EitherOrBothPathBook {

  private EitherOrBothPathBook() {}

  // ANCHOR: stocked
  // A line is sent as ordered, sent as another item with a warning, or cannot be sent at all
  static EitherOrBothPath<NonEmptyList<String>, LineItem> stocked(LineItem line) {
    return switch (line.sku()) {
      case "DESK" -> Path.rightNel(line);
      case "LAMP" ->
          Path.bothNel(
              "LAMP is discontinued: LAMP-2 sent in its place",
              new LineItem("LAMP-2", line.quantity(), line.price()));
      default -> Path.leftNel("no item called " + line.sku());
    };
  }

  // ANCHOR_END: stocked

  static LineItem line(String sku) {
    return new LineItem(sku, 1, new BigDecimal("40.00"));
  }

  public static void main(String[] args) {
    // ANCHOR: outcomes
    EitherOrBoth<NonEmptyList<String>, LineItem> desk = stocked(line("DESK")).run();
    // Right(LineItem[sku=DESK, quantity=1, price=40.00])
    EitherOrBoth<NonEmptyList<String>, LineItem> lamp = stocked(line("LAMP")).run();
    // Both(NonEmptyList[LAMP is discontinued: LAMP-2 sent in its place], LineItem[sku=LAMP-2,
    //   quantity=1, price=40.00])
    EitherOrBoth<NonEmptyList<String>, LineItem> sofa = stocked(line("SOFA")).run();
    // Left(NonEmptyList[no item called SOFA])
    // ANCHOR_END: outcomes
    System.out.println(desk);
    System.out.println(lamp);
    System.out.println(sofa);

    Config config = new Config(8080, 30);
    RawConfig raw = new RawConfig("8080", "30");

    // ANCHOR: create
    EitherOrBothPath<NonEmptyList<String>, Config> ok = Path.rightNel(config);
    EitherOrBothPath<NonEmptyList<String>, Config> warned = Path.bothNel("deprecated key", config);
    EitherOrBothPath<NonEmptyList<String>, Config> failed = Path.leftNel("config missing");
    // ANCHOR_END: create
    System.out.println(ok.run() + " / " + warned.run() + " / " + failed.run());

    // ANCHOR: custom_semigroup
    EitherOrBothPath<String, Integer> p = Path.both("warn", 42, Semigroups.string("; "));
    // ANCHOR_END: custom_semigroup
    System.out.println(p.run());

    // ANCHOR: via
    EitherOrBothPath<NonEmptyList<String>, Integer> result =
        Path.<String, Integer>bothNel("uses deprecated key", 8)
            .via(value -> value < 10 ? Path.bothNel("value is low", value) : Path.rightNel(value));

    EitherOrBoth<NonEmptyList<String>, Integer> outcome = result.run();
    // Both(NonEmptyList[uses deprecated key, value is low], 8)
    Maybe<NonEmptyList<String>> warnings = result.warnings();
    // Just(NonEmptyList[uses deprecated key, value is low])
    int value = result.getOrElse(0);
    // 8
    // ANCHOR_END: via
    System.out.println(outcome + " / " + warnings + " / " + value);

    // ANCHOR: zip_accum
    EitherOrBothPath<NonEmptyList<String>, String> name = Path.bothNel("name was trimmed", "Ada");
    EitherOrBothPath<NonEmptyList<String>, Integer> age = Path.bothNel("age defaulted", 30);

    EitherOrBothPath<NonEmptyList<String>, String> reg =
        name.zipWithAccum(age, (n, a) -> n + " (" + a + ")");
    EitherOrBoth<NonEmptyList<String>, String> registration = reg.run();
    // Both(NonEmptyList[name was trimmed, age defaulted], Ada (30))
    // ANCHOR_END: zip_accum
    System.out.println(registration);

    // ANCHOR: accumulate
    EitherOrBoth<NonEmptyList<String>, Config> cfg =
        EitherOrBoth.accumulate()
            .and(parsePortLenient(raw.port()))
            .and(parseTimeoutLenient(raw.timeout()))
            .apply(Config::new);
    // ANCHOR_END: accumulate
    System.out.println(cfg);

    // ANCHOR: recover
    EitherOrBoth<NonEmptyList<String>, Integer> recovered =
        Path.<String, Integer>leftNel("config missing").recover(errors -> 0).run();
    // Right(0)
    EitherOrBoth<NonEmptyList<String>, Integer> kept =
        Path.<String, Integer>bothNel("deprecated", 42).recover(errors -> 0).run();
    // Both(NonEmptyList[deprecated], 42)
    // ANCHOR_END: recover
    System.out.println(recovered + " / " + kept);
  }

  static EitherOrBoth<NonEmptyList<String>, Integer> parsePortLenient(String raw) {
    return EitherOrBoth.both(NonEmptyList.single("port defaulted"), 8080);
  }

  static EitherOrBoth<NonEmptyList<String>, Integer> parseTimeoutLenient(String raw) {
    return EitherOrBoth.right(30);
  }
}

record Config(int port, int timeout) {}

record RawConfig(String port, String timeout) {}
