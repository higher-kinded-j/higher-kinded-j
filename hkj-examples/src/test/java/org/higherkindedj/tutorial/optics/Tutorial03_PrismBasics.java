// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.tutorial.optics;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Optional;
import org.higherkindedj.hkt.Unit;
import org.higherkindedj.optics.Prism;
import org.higherkindedj.optics.annotations.GeneratePrisms;
import org.higherkindedj.optics.util.Prisms;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Tutorial 03: Prism Basics — working with sum types.
 *
 * <p>Pain → Promise. Java pattern-matching on a sealed interface plus a "modify just this variant"
 * method is two pieces of code that have to stay in sync:
 *
 * <pre>
 *   if (status instanceof Shipped s) {
 *       return new Shipped(s.tracking().toUpperCase()); // mutate one variant
 *   }
 *   return status; // every other variant passes through
 * </pre>
 *
 * <p>A {@link Prism} captures both the {@code instanceof} check and the rebuild in one value:
 *
 * <pre>
 *   OrderStatusPrisms.shipped()
 *       .modify(s -&gt; new Shipped(s.tracking().toUpperCase()), status);
 * </pre>
 *
 * <p>Java idiom anchor:
 *
 * <ul>
 *   <li>{@code prism.getOptional(s)} ↔ {@code instanceof X x ? Optional.of(x) : Optional.empty()}.
 *   <li>{@code prism.build(a)} ↔ {@code new X(a)} — the variant constructor.
 *   <li>{@code prism.modify(fn, s)} ↔ pattern-match-and-rebuild, in one call.
 *   <li>{@link GeneratePrisms} ↔ generated companion class, one prism per sealed-interface variant.
 * </ul>
 *
 * <p>Key concepts: getOptional / build / modify; the {@code matches} convenience; prism
 * composition.
 *
 * <p>When to use: - Sealed interfaces with multiple implementations - Either (Left vs Right prisms)
 * - Validated (Valid vs Invalid prisms) - Any sum type where you need to focus on one case
 *
 * <p>The answers use {@link Prisms}.
 */
public class Tutorial03_PrismBasics {

  /** Helper method for incomplete exercises that throws a clear exception. */
  private static <T> T answerRequired() {
    throw new RuntimeException("Answer required");
  }

  /*
   * ========================================================================
   * IMPORTANT: Manual Prism Implementation (For Educational Purposes Only)
   * ========================================================================
   *
   * In this tutorial, we manually create prisms to help you understand sum type optics.
   * This is ONLY for learning - in real projects, NEVER write these manually!
   *
   * What you should do in real projects:
   * ────────────────────────────────────────────────────────────────────────
   * 1. Annotate your sealed interfaces with @GeneratePrisms
   * 2. The annotation processor automatically generates prisms for each case
   * 3. Use the generated prisms from companion classes (e.g., ShapePrisms.circle())
   *
   * Example of real-world usage:
   *
   *   @GeneratePrisms
   *   sealed interface Shape {}
   *   record Circle(double radius) implements Shape {}
   *   record Rectangle(double width, double height) implements Shape {}
   *
   *   // The processor generates:
   *   // - ShapePrisms.circle()     -> Prism<Shape, Circle>
   *   // - ShapePrisms.rectangle()  -> Prism<Shape, Rectangle>
   *
   *   // Usage:
   *   Optional<Circle> maybeCircle = ShapePrisms.circle().getOptional(shape);
   *
   * Why we show manual implementations here:
   * ────────────────────────────────────────────────────────────────────────
   * - Understanding how Prisms work with pattern matching helps demystify sum types
   * - You'll appreciate the annotation processor's type-safe case handling
   * - Helpful for debugging or when you need custom prisms for special cases
   */

  @GeneratePrisms
  sealed interface Shape {}

  record Circle(double radius) implements Shape {}

  record Rectangle(double width, double height) implements Shape {}

  record Triangle(double base, double height) implements Shape {}

  // Manual prism implementations (simulating what @GeneratePrisms creates - FOR LEARNING ONLY)
  static class ShapePrisms {
    public static Prism<Shape, Circle> circle() {
      return Prism.of(s -> s instanceof Circle c ? Optional.of(c) : Optional.empty(), c -> c);
    }

    public static Prism<Shape, Rectangle> rectangle() {
      return Prism.of(s -> s instanceof Rectangle r ? Optional.of(r) : Optional.empty(), r -> r);
    }

    public static Prism<Shape, Triangle> triangle() {
      return Prism.of(s -> s instanceof Triangle t ? Optional.of(t) : Optional.empty(), t -> t);
    }
  }

  // JsonValue sealed interface for exercises 5-6 (also with manual prisms for learning)
  @GeneratePrisms
  sealed interface JsonValue {}

  record JsonString(String value) implements JsonValue {}

  record JsonNumber(double value) implements JsonValue {}

  // Manual prism implementations (simulating what @GeneratePrisms creates - FOR LEARNING ONLY)
  static class JsonValuePrisms {
    public static Prism<JsonValue, JsonString> jsonString() {
      return Prism.of(
          jv -> jv instanceof JsonString js ? Optional.of(js) : Optional.empty(), js -> js);
    }

    public static Prism<JsonValue, JsonNumber> jsonNumber() {
      return Prism.of(
          jv -> jv instanceof JsonNumber jn ? Optional.of(jn) : Optional.empty(), jn -> jn);
    }
  }

  /**
   * Exercise 1: Getting a value with a Prism.
   *
   * <pre>
   *   // Nudge:    A Prism's extraction is partial and returns empty when the variant mismatches.
   *   // Strategy: Call circlePrism.getOptional(...) with circle.
   *   // Spoiler:  circlePrism.getOptional(circle)
   * </pre>
   */
  @Test
  @DisplayName("Exercise 1: prism.getOptional extracts the matching variant")
  void exercise1_gettingWithPrism() {
    Shape circle = new Circle(5.0);
    Shape rectangle = new Rectangle(10.0, 20.0);

    Prism<Shape, Circle> circlePrism = ShapePrisms.circle();

    // TODO: Extract the circle from 'circle' using circlePrism
    Optional<Circle> extracted = answerRequired();

    assertThat(extracted.isPresent()).isTrue();
    assertThat(extracted.get().radius()).isEqualTo(5.0);

    // Prism fails when shape doesn't match
    Optional<Circle> notACircle = circlePrism.getOptional(rectangle);
    assertThat(notACircle.isEmpty()).isTrue();
  }

  /**
   * Exercise 2: Building with a Prism.
   *
   * <pre>
   *   // Nudge:    Constructing the outer sum type from a matching variant is total.
   *   // Strategy: Call circlePrism.build(...) with circle.
   *   // Spoiler:  circlePrism.build(circle)
   * </pre>
   */
  @Test
  @DisplayName("Exercise 2: prism.build constructs the outer from the inner")
  void exercise2_buildingWithPrism() {
    Prism<Shape, Circle> circlePrism = ShapePrisms.circle();

    Circle circle = new Circle(7.5);

    // TODO: Construct a Shape from circle using circlePrism
    Shape shape = answerRequired();

    assertThat(shape).isInstanceOf(Circle.class);
    assertThat(((Circle) shape).radius()).isEqualTo(7.5);
  }

  /**
   * Exercise 3: Modifying with a Prism.
   *
   * <pre>
   *   // Nudge:    Transforming through a prism applies the function only when the variant matches.
   *   // Strategy: Call circlePrism.modify(...) with a radius-doubling lambda and circle.
   *   // Spoiler:  circlePrism.modify(c -&gt; new Circle(c.radius() * 2), circle)
   * </pre>
   */
  @Test
  @DisplayName("Exercise 3: prism.modify only updates the matching variant")
  void exercise3_modifyingWithPrism() {
    Shape circle = new Circle(5.0);
    Shape rectangle = new Rectangle(10.0, 20.0);

    Prism<Shape, Circle> circlePrism = ShapePrisms.circle();

    // TODO: Double the circle's radius using circlePrism
    Shape doubledCircle = answerRequired();

    assertThat(((Circle) doubledCircle).radius()).isEqualTo(10.0);

    // Modify does nothing if the shape doesn't match
    Shape unchangedRectangle = circlePrism.modify(c -> new Circle(c.radius() * 2), rectangle);
    assertThat(unchangedRectangle).isSameAs(rectangle); // Unchanged
  }

  /**
   * Exercise 4: Pattern matching with multiple prisms.
   *
   * <pre>
   *   // Nudge:    Try each variant prism in turn, map a match to its area, and fall back to a default.
   *   // Strategy: Chain getOptional(shape).map(...) across circlePrism, rectanglePrism, and
   *   //           trianglePrism with .or(...) and .orElse(0.0).
   *   // Spoiler:  circlePrism.getOptional(shape)
   *   //               .map(c -&gt; Math.PI * c.radius() * c.radius())
   *   //               .or(() -&gt; rectanglePrism.getOptional(shape).map(r -&gt; r.width() * r.height()))
   *   //               .or(() -&gt; trianglePrism.getOptional(shape).map(t -&gt; 0.5 * t.base() * t.height()))
   *   //               .orElse(0.0)
   * </pre>
   */
  @Test
  @DisplayName("Exercise 4: pattern match across multiple prisms")
  void exercise4_patternMatching() {
    Prism<Shape, Circle> circlePrism = ShapePrisms.circle();
    Prism<Shape, Rectangle> rectanglePrism = ShapePrisms.rectangle();
    Prism<Shape, Triangle> trianglePrism = ShapePrisms.triangle();

    Shape shape = new Rectangle(5.0, 10.0);

    // TODO: Calculate the area of shape using the three prisms
    double area = answerRequired();

    assertThat(area).isEqualTo(50.0); // 5 * 10
  }

  /**
   * Exercise 5: Composing Prism + extract via map.
   *
   * <pre>
   *   // Nudge:    Extract the matching variant first, then transform the result to read its field.
   *   // Strategy: Call stringPrism.getOptional(stringValue) and chain .map(...) to extract value.
   *   // Spoiler:  stringPrism.getOptional(stringValue).map(js -&gt; js.value())
   * </pre>
   */
  @Test
  @DisplayName("Exercise 5: compose Prism extraction with a field map")
  void exercise5_composingPrismWithLens() {
    JsonValue stringValue = new JsonString("Hello");

    Prism<JsonValue, JsonString> stringPrism = JsonValuePrisms.jsonString();

    // TODO: Extract the String value from stringValue using stringPrism
    Optional<String> value = answerRequired();

    assertThat(value.get()).isEqualTo("Hello");
  }

  /**
   * Exercise 6: Conditional updates via prism.modify.
   *
   * <pre>
   *   // Nudge:    Apply the same conditional transformation used for the first string to the second.
   *   // Strategy: Call stringPrism.modify(...) on string2 with an uppercasing lambda.
   *   // Spoiler:  stringPrism.modify(js -&gt; new JsonString(js.value().toUpperCase()), string2)
   * </pre>
   */
  @Test
  @DisplayName("Exercise 6: modify only the matching variants in a collection")
  void exercise6_conditionalUpdates() {
    JsonValue string1 = new JsonString("hello");
    JsonValue string2 = new JsonString("world");
    JsonValue number = new JsonNumber(42.0);

    Prism<JsonValue, JsonString> stringPrism = JsonValuePrisms.jsonString();

    // TODO: Uppercase string2 using stringPrism
    JsonValue updated1 =
        stringPrism.modify(js -> new JsonString(js.value().toUpperCase()), string1);
    JsonValue updated2 = answerRequired();
    JsonValue updated3 = stringPrism.modify(js -> new JsonString(js.value().toUpperCase()), number);

    assertThat(((JsonString) updated1).value()).isEqualTo("HELLO");
    assertThat(((JsonString) updated2).value()).isEqualTo("WORLD");
    assertThat(updated3).isSameAs(number); // Number unchanged
  }

  /**
   * Exercise 7: matches() for type checking.
   *
   * <pre>
   *   // Nudge:    A prism can answer whether a value belongs to its variant without extracting it.
   *   // Strategy: Call circlePrism.matches(...) on each shape.
   *   // Spoiler:  circlePrism.matches(shape1)
   *   //           circlePrism.matches(shape2)
   *   //           circlePrism.matches(shape3)
   * </pre>
   */
  @Test
  @DisplayName("Exercise 7: prism.matches as a type-safe instanceof")
  void exercise7_usingMatches() {
    Prism<Shape, Circle> circlePrism = ShapePrisms.circle();

    Shape shape1 = new Circle(5.0);
    Shape shape2 = new Rectangle(10.0, 20.0);
    Shape shape3 = new Circle(3.0);

    // TODO: Check whether each shape is a Circle using circlePrism
    boolean isCircle1 = answerRequired();
    boolean isCircle2 = answerRequired();
    boolean isCircle3 = answerRequired();

    assertThat(isCircle1).isTrue();
    assertThat(isCircle2).isFalse();
    assertThat(isCircle3).isTrue();
  }

  /**
   * Exercise 8: doesNotMatch for exclusion filtering.
   *
   * <pre>
   *   // Nudge:    Filter the stream with the prism's negation predicate to keep non-matching shapes.
   *   // Strategy: Stream shapes and filter with circlePrism::doesNotMatch before collecting.
   *   // Spoiler:  shapes.stream().filter(circlePrism::doesNotMatch).toList()
   * </pre>
   */
  @Test
  @DisplayName("Exercise 8: prism.doesNotMatch for exclusion filtering")
  void exercise8_usingDoesNotMatch() {
    Prism<Shape, Circle> circlePrism = ShapePrisms.circle();

    List<Shape> shapes =
        List.of(
            new Circle(5.0),
            new Rectangle(10.0, 20.0),
            new Circle(3.0),
            new Triangle(6.0, 8.0),
            new Rectangle(2.0, 4.0));

    // TODO: Filter shapes to keep only non-circle variants
    List<Shape> nonCircles = answerRequired();

    assertThat(nonCircles).hasSize(3);
    assertThat(nonCircles).noneMatch(s -> s instanceof Circle);
    assertThat(nonCircles).allMatch(s -> s instanceof Rectangle || s instanceof Triangle);
  }

  /**
   * Exercise 9: The {@code nearly} prism for predicate-based matching.
   *
   * <pre>
   *   // Nudge:    A predicate-based prism needs a fallback value for building and a match condition.
   *   // Strategy: Build positivePrism with Prisms.nearly(...) using 1 as default, then filter
   *   //           numbers with positivePrism::matches.
   *   // Spoiler:  Prisms.nearly(1, n -&gt; n &gt; 0)
   *   //           numbers.stream().filter(positivePrism::matches).toList()
   * </pre>
   */
  @Test
  @DisplayName("Exercise 9: predicate-based prism via Prisms.nearly")
  void exercise9_usingNearlyPrism() {
    // TODO: Create a prism that matches positive integers, with 1 as the build default
    Prism<Integer, Unit> positivePrism = answerRequired();

    List<Integer> numbers = List.of(-5, 0, 3, -2, 7, 10, -1);

    // TODO: Filter numbers to keep only positive integers
    List<Integer> positives = answerRequired();

    assertThat(positives).containsExactly(3, 7, 10);

    // Verify the build method returns the default value
    Integer builtValue = positivePrism.build(Unit.INSTANCE);
    assertThat(builtValue).isEqualTo(1);
  }

  /**
   * Congratulations! You've completed Tutorial 03: Prism Basics
   *
   * <p>You now understand: ✓ How to use getOptional to safely extract values ✓ How to use build to
   * construct sum type values ✓ How to use modify to conditionally update values ✓ How to pattern
   * match with multiple prisms ✓ How to compose prisms with lenses ✓ How to use matches for type
   * checking ✓ How to use doesNotMatch for exclusion filtering ✓ How to use nearly for
   * predicate-based matching ✓ When to use prisms (sum types, sealed interfaces)
   *
   * <p>Next: Tutorial 04 - Affine Basics
   */
}
