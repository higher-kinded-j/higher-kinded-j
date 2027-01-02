// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.tutorial.optics;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Optional;
import org.higherkindedj.hkt.Unit;
import org.higherkindedj.optics.Affine;
import org.higherkindedj.optics.Lens;
import org.higherkindedj.optics.Prism;
import org.higherkindedj.optics.Traversal;
import org.higherkindedj.optics.util.Prisms;
import org.higherkindedj.optics.util.Traversals;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Tutorial 10: Advanced Prism Patterns.
 *
 * <p>Pain → Promise. Once we have a basic prism per sum-type variant we want to filter on
 * predicates ("only orders with quantity > 0"), exclude ("everything that is not Cancelled"), and
 * compose lenses across the focused part of a variant. Hand-rolled, that is a maze of {@code
 * instanceof} + boolean logic per call site.
 *
 * <pre>
 *   // We want: every PaidOrder where amount &gt; threshold, mark as VIP.
 *   // Imperative: instanceof PaidOrder, getter chains, copy-construct, repeat.
 * </pre>
 *
 * <p>This tutorial introduces the building blocks that make those queries declarative: {@code
 * nearly} (predicate matching), {@code doesNotMatch} (exclusion), and the composition rules (Lens +
 * Prism = Affine; Prism + Lens = Affine).
 *
 * <p>Key Concepts:
 *
 * <ul>
 *   <li>{@code nearly}: Predicate-based matching (complement to {@code only})
 *   <li>{@code doesNotMatch}: Exclusion filtering
 *   <li>Lens + Prism = Affine: Composing through optional paths
 *   <li>Prism + Lens = Affine: Accessing fields of sum type variants
 * </ul>
 *
 * <p>When to use these patterns:
 *
 * <ul>
 *   <li>Validation and filtering based on predicates
 *   <li>Excluding certain variants from processing
 *   <li>Navigating complex data with optional/variant fields
 * </ul>
 *
 * <p>The answer to exercise 8 uses {@link Traversals}.
 */
public class Tutorial10_AdvancedPrismPatterns {

  /** Helper method for incomplete exercises that throws a clear exception. */
  private static <T> T answerRequired() {
    throw new RuntimeException("Answer required");
  }

  // --- Domain models for exercises ---

  /** API response sum type for cross-optic composition exercises. */
  sealed interface ApiResponse permits Success, ClientError, ServerError {}

  record Success(ResponseData data, String timestamp) implements ApiResponse {}

  record ClientError(String message, int code) implements ApiResponse {}

  record ServerError(String message, String stackTrace) implements ApiResponse {}

  record ResponseData(String content, int size) {}

  /** Configuration with optional database settings. */
  record Config(String name, Optional<DatabaseSettings> database) {}

  record DatabaseSettings(String host, int port) {}

  // Manual prisms for exercises
  static class ApiResponsePrisms {
    public static Prism<ApiResponse, Success> success() {
      return Prism.of(
          resp -> resp instanceof Success s ? Optional.of(s) : Optional.empty(), s -> s);
    }

    public static Prism<ApiResponse, ClientError> clientError() {
      return Prism.of(
          resp -> resp instanceof ClientError e ? Optional.of(e) : Optional.empty(), e -> e);
    }

    public static Prism<ApiResponse, ServerError> serverError() {
      return Prism.of(
          resp -> resp instanceof ServerError e ? Optional.of(e) : Optional.empty(), e -> e);
    }
  }

  // =========================================================================
  // Part 1: The 'nearly' Prism - Predicate-Based Matching
  // =========================================================================

  /**
   * Exercise 1: Creating a nearly prism for validation
   *
   * <p>The {@code nearly} prism matches values that satisfy a predicate. Unlike {@code only} which
   * matches exact values, {@code nearly} matches categories of values.
   *
   * <pre>
   *   // Nudge:    This prism matches any string that passes a test. Its default is the string it
   *   //           builds.
   *   // Strategy: nearly, on Prisms, takes the default value and a predicate that is true for a
   *   //           string that is not empty.
   *   // Spoiler:  Prisms.nearly("default", s -&gt; !s.isEmpty())
   * </pre>
   */
  @Test
  @DisplayName("Exercise 1: Prisms.nearly for predicate-based prisms")
  void exercise1_nearlyForNonEmptyStrings() {
    // TODO: Create a nearly prism that matches non-empty strings
    // The default value is used when building - use "default" as the default
    Prism<String, Unit> nonEmptyPrism = answerRequired();

    // Test matching
    assertThat(nonEmptyPrism.matches("hello")).isTrue();
    assertThat(nonEmptyPrism.matches("")).isFalse();
    assertThat(nonEmptyPrism.matches("  ")).isTrue(); // Whitespace is non-empty

    // Test build returns default
    assertThat(nonEmptyPrism.build(Unit.INSTANCE)).isEqualTo("default");
  }

  /**
   * Exercise 2: nearly for numeric validation.
   *
   * <pre>
   *   // Nudge:    Any number above zero matches. The same prism then decides which numbers to
   *   //           keep.
   *   // Strategy: nearly, on Prisms, takes the default value and a predicate. filter, on the
   *   //           stream of numbers, takes the prism's matches method, and toList collects the
   *   //           result.
   *   // Spoiler:  Prisms.nearly(1, n -&gt; n &gt; 0)
   *   //           numbers.stream().filter(positivePrism::matches).toList()
   * </pre>
   */
  @Test
  @DisplayName("Exercise 2: Prisms.nearly for positive integers")
  void exercise2_nearlyForPositiveNumbers() {
    // TODO: Create a nearly prism that matches positive integers (> 0)
    // Use 1 as the default value
    Prism<Integer, Unit> positivePrism = answerRequired();

    List<Integer> numbers = List.of(-5, 0, 3, -2, 7, 10, -1);

    // TODO: Filter to get only positive numbers using the prism
    List<Integer> positives = answerRequired();

    assertThat(positives).containsExactly(3, 7, 10);
  }

  /**
   * Exercise 3: only vs nearly.
   *
   * <pre>
   *   // Nudge:    Many strings begin with the same word, so match by a test, not by one exact
   *   //           value.
   *   // Strategy: nearly, on Prisms, takes the default value and a predicate that calls
   *   //           startsWith.
   *   // Spoiler:  Prisms.nearly("hello", s -&gt; s.startsWith("hello"))
   * </pre>
   */
  @Test
  @DisplayName("Exercise 3: only matches exact values; nearly matches by predicate")
  void exercise3_onlyVsNearly() {
    // 'only' matches exact values
    Prism<String, Unit> exactHelloPrism = Prisms.only("hello");

    // TODO: Create a 'nearly' prism that matches any string starting with "hello"
    // Use "hello" as the default value
    Prism<String, Unit> startsWithHelloPrism = answerRequired();

    // Test exact matching with 'only'
    assertThat(exactHelloPrism.matches("hello")).isTrue();
    assertThat(exactHelloPrism.matches("hello world")).isFalse();
    assertThat(exactHelloPrism.matches("Hello")).isFalse();

    // Test predicate matching with 'nearly'
    assertThat(startsWithHelloPrism.matches("hello")).isTrue();
    assertThat(startsWithHelloPrism.matches("hello world")).isTrue();
    assertThat(startsWithHelloPrism.matches("Hello")).isFalse(); // Case sensitive
  }

  // =========================================================================
  // Part 2: doesNotMatch - Exclusion Filtering
  // =========================================================================

  /**
   * Exercise 4: doesNotMatch for exclusion.
   *
   * <pre>
   *   // Nudge:    Keep each response that the success prism does not recognise.
   *   // Strategy: filter, on the stream of responses, takes the prism's doesNotMatch method, and
   *   //           toList collects the result.
   *   // Spoiler:  responses.stream().filter(successPrism::doesNotMatch).toList()
   * </pre>
   */
  @Test
  @DisplayName("Exercise 4: doesNotMatch filters out the focused variant")
  void exercise4_doesNotMatchFiltering() {
    Prism<ApiResponse, Success> successPrism = ApiResponsePrisms.success();

    List<ApiResponse> responses =
        List.of(
            new Success(new ResponseData("OK", 100), "2024-01-01"),
            new ClientError("Not Found", 404),
            new Success(new ResponseData("Created", 50), "2024-01-02"),
            new ServerError("Internal Error", "stack..."),
            new ClientError("Bad Request", 400));

    // TODO: Filter to get only non-success responses (errors)
    List<ApiResponse> errors = answerRequired();

    assertThat(errors).hasSize(3);
    assertThat(errors).noneMatch(r -> r instanceof Success);
  }

  /**
   * Exercise 5: matches + doesNotMatch to partition a list.
   *
   * <pre>
   *   // Nudge:    The same prism splits the list in two: what it recognises, and the rest.
   *   // Strategy: filter, on the stream of responses, takes the prism's matches method for the
   *   //           successes and its doesNotMatch method for the errors. toList collects each
   *   //           result.
   *   // Spoiler:  responses.stream().filter(successPrism::matches).toList()
   *   //           responses.stream().filter(successPrism::doesNotMatch).toList()
   * </pre>
   */
  @Test
  @DisplayName("Exercise 5: partition via matches + doesNotMatch")
  void exercise5_partitioningWithPrisms() {
    Prism<ApiResponse, Success> successPrism = ApiResponsePrisms.success();

    List<ApiResponse> responses =
        List.of(
            new Success(new ResponseData("OK", 100), "2024-01-01"),
            new ClientError("Not Found", 404),
            new Success(new ResponseData("Created", 50), "2024-01-02"),
            new ServerError("Internal Error", "stack..."));

    // TODO: Get all successful responses
    List<ApiResponse> successes = answerRequired();

    // TODO: Get all error responses (non-successes)
    List<ApiResponse> errors = answerRequired();

    assertThat(successes).hasSize(2);
    assertThat(errors).hasSize(2);
    assertThat(successes.size() + errors.size()).isEqualTo(responses.size());
  }

  // =========================================================================
  // Part 3: Cross-Optic Composition - Lens + Prism
  // =========================================================================

  /**
   * Exercise 6: Lens andThen Prism = Affine.
   *
   * <pre>
   *   // Nudge:    Go to the field first, then inside the Optional it holds. There may be nothing
   *   //           there, so reading gives an Optional.
   *   // Strategy: andThen, on the database lens, takes the prism. getOptional, on the affine,
   *   //           takes a config.
   *   // Spoiler:  databaseLens.andThen(somePrism)
   *   //           databaseAffine.getOptional(withDb)
   *   //           databaseAffine.getOptional(withoutDb)
   * </pre>
   */
  @Test
  @DisplayName("Exercise 6: Lens andThen Prism produces an Affine")
  void exercise6_lensThenPrism() {
    Lens<Config, Optional<DatabaseSettings>> databaseLens =
        Lens.of(Config::database, (config, db) -> new Config(config.name(), db));

    Prism<Optional<DatabaseSettings>, DatabaseSettings> somePrism = Prisms.some();

    // TODO: Compose the lens with the prism to get an Affine
    Affine<Config, DatabaseSettings> databaseAffine = answerRequired();

    Config withDb = new Config("prod", Optional.of(new DatabaseSettings("localhost", 5432)));
    Config withoutDb = new Config("dev", Optional.empty());

    // TODO: Get the database settings from withDb (should be present)
    Optional<DatabaseSettings> foundDb = answerRequired();

    // TODO: Get the database settings from withoutDb (should be empty)
    Optional<DatabaseSettings> notFoundDb = answerRequired();

    assertThat(foundDb).isPresent();
    assertThat(foundDb.get().host()).isEqualTo("localhost");
    assertThat(notFoundDb).isEmpty();
  }

  // =========================================================================
  // Part 4: Cross-Optic Composition - Prism + Lens
  // =========================================================================

  /**
   * Exercise 7: Prism andThen Lens = Affine.
   *
   * <pre>
   *   // Nudge:    Only a success has data, so match the variant first, then go to its field.
   *   // Strategy: andThen, on the success prism, takes the data lens. getOptional, on the affine,
   *   //           takes a response.
   *   // Spoiler:  successPrism.andThen(dataLens)
   *   //           successDataAffine.getOptional(success)
   *   //           successDataAffine.getOptional(error)
   * </pre>
   */
  @Test
  @DisplayName("Exercise 7: Prism andThen Lens produces an Affine")
  void exercise7_prismThenLens() {
    Prism<ApiResponse, Success> successPrism = ApiResponsePrisms.success();

    Lens<Success, ResponseData> dataLens =
        Lens.of(Success::data, (success, data) -> new Success(data, success.timestamp()));

    Lens<ResponseData, String> contentLens =
        Lens.of(ResponseData::content, (rd, content) -> new ResponseData(content, rd.size()));

    // TODO: Compose successPrism with dataLens to get an Affine to ResponseData
    Affine<ApiResponse, ResponseData> successDataAffine = answerRequired();

    ApiResponse success = new Success(new ResponseData("Hello", 5), "2024-01-01");
    ApiResponse error = new ClientError("Not Found", 404);

    // TODO: Get ResponseData from success (should be present)
    Optional<ResponseData> successData = answerRequired();

    // TODO: Get ResponseData from error (should be empty)
    Optional<ResponseData> errorData = answerRequired();

    assertThat(successData).isPresent();
    assertThat(successData.get().content()).isEqualTo("Hello");
    assertThat(errorData).isEmpty();
  }

  /**
   * Exercise 8: Chain Prism + Lens + Lens (with asTraversal at the end).
   *
   * <pre>
   *   // Nudge:    Go one step further than exercise 7, from the data to its content. A change
   *   //           passes over a response that is not a success.
   *   // Strategy: andThen, on the success prism, takes the data lens, then the content lens,
   *   //           lifted by asTraversal. Traversals.modify takes that traversal, a function for
   *   //           the content, and a response.
   *   // Spoiler:  successPrism.andThen(dataLens).andThen(contentLens.asTraversal())
   *   //           Traversals.modify(contentTraversal, String::toUpperCase, success)
   *   //           Traversals.modify(contentTraversal, String::toUpperCase, error)
   * </pre>
   */
  @Test
  @DisplayName("Exercise 8: chain Prism + Lens + Lens via asTraversal")
  void exercise8_chainingCompositions() {
    Prism<ApiResponse, Success> successPrism = ApiResponsePrisms.success();

    Lens<Success, ResponseData> dataLens =
        Lens.of(Success::data, (success, data) -> new Success(data, success.timestamp()));

    Lens<ResponseData, String> contentLens =
        Lens.of(ResponseData::content, (rd, content) -> new ResponseData(content, rd.size()));

    // TODO: Build a traversal from ApiResponse to content String
    Traversal<ApiResponse, String> contentTraversal = answerRequired();

    ApiResponse success = new Success(new ResponseData("hello world", 11), "2024-01-01");
    ApiResponse error = new ClientError("Not Found", 404);

    // TODO: Modify the content to uppercase for success response
    ApiResponse modifiedSuccess = answerRequired();

    // TODO: Try to modify error (should be unchanged)
    ApiResponse unchangedError = answerRequired();

    // Verify success was modified
    assertThat(modifiedSuccess).isInstanceOf(Success.class);
    Success s = (Success) modifiedSuccess;
    assertThat(s.data().content()).isEqualTo("HELLO WORLD");

    // Verify error is unchanged
    assertThat(unchangedError).isEqualTo(error);
  }

  /**
   * Congratulations! You've completed Tutorial 10: Advanced Prism Patterns
   *
   * <p>You now understand:
   *
   * <ul>
   *   <li>✓ How to use {@code nearly} for predicate-based matching
   *   <li>✓ The difference between {@code only} (exact) and {@code nearly} (predicate)
   *   <li>✓ How to use {@code doesNotMatch} for exclusion filtering
   *   <li>✓ Lens + Prism = Affine composition pattern
   *   <li>✓ Prism + Lens = Affine composition pattern
   *   <li>✓ How to chain compositions using {@code lens.asTraversal()}
   * </ul>
   *
   * <p>These patterns are essential for working with complex domain models that mix product types
   * (records) with sum types (sealed interfaces) and optional values.
   */
}
