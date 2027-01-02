// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.tutorial.concurrency;

import static org.assertj.core.api.Assertions.assertThat;
import static org.higherkindedj.hkt.assertions.VStreamPathAssert.assertThatVStreamPath;

import java.util.Optional;
import org.higherkindedj.hkt.effect.Path;
import org.higherkindedj.hkt.effect.VStreamPath;
import org.higherkindedj.hkt.vstream.VStream;
import org.higherkindedj.hkt.vtask.VTask;
import org.higherkindedj.optics.Lens;
import org.higherkindedj.optics.focus.FocusPath;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * Tutorial: VStreamPath - Fluent Streaming with Effect Path API
 *
 * <p>VStreamPath wraps VStream to provide a fluent, chainable API for lazy streaming computations
 * on virtual threads. All intermediate operations are lazy; execution is deferred until a terminal
 * operation is called.
 *
 * <p>Key Concepts:
 *
 * <ul>
 *   <li>Path factory methods create VStreamPath instances
 *   <li>map, filter, flatMap compose lazy pipelines
 *   <li>Terminal operations (toList, fold, count) return VTaskPath
 *   <li>zipWith pairs streams positionally
 *   <li>Focus bridge navigates into stream elements with optics
 *   <li>Conversions bridge to StreamPath, ListPath, NonDetPath
 * </ul>
 *
 * <p>Prerequisites: Complete VStream Basics and VStream HKT tutorials first.
 *
 * <p>Replace each placeholder with the correct code to make the tests pass.
 *
 * <p>The answers use {@link Optional}, {@link VStream} and {@link VTask}.
 *
 * <p>Each exercise has a Nudge, a Strategy and a Spoiler. Stop reading once you have enough.
 */
@DisplayName("Tutorial: VStreamPath")
public class TutorialVStreamPath {

  /** Helper method for incomplete exercises that throws a clear exception. */
  private static <T> T answerRequired() {
    throw new RuntimeException("Answer required - replace answerRequired() with your solution");
  }

  // ===========================================================================
  // Part 1: Creating VStreamPath Instances
  // ===========================================================================

  @Nested
  @DisplayName("Part 1: Creating VStreamPath Instances")
  class CreatingInstances {

    /**
     * Exercise 1: Create a VStreamPath from varargs
     *
     * <p>The Path factory class provides methods for creating VStreamPath instances. The simplest
     * is Path.vstreamOf() which takes varargs.
     *
     * <p>Task: Create a VStreamPath containing the numbers 1, 2, 3 and collect to a list
     *
     * <pre>
     *   // Nudge:    Path is where every path type starts, and a few known values need no collection.
     *   // Strategy: vstreamOf takes the values one after the other.
     *   // Spoiler:  Path.vstreamOf(1, 2, 3)
     * </pre>
     */
    @Test
    @DisplayName("Exercise 1: Create from varargs")
    void exercise1_createFromVarargs() {
      // TODO: Create a path that streams the numbers one, two and three.
      VStreamPath<Integer> path = answerRequired();

      assertThatVStreamPath(path).producesElements(1, 2, 3);
    }

    /**
     * Exercise 2: Create a VStreamPath from a range
     *
     * <p>Path.vstreamRange(start, end) creates an integer range [start, end).
     *
     * <p>Task: Create a VStreamPath for the range [1, 6) and collect to a list
     *
     * <pre>
     *   // Nudge:    The numbers follow each other, so give the two ends instead of naming every one.
     *   // Strategy: vstreamRange takes a start and an end it leaves out.
     *   // Spoiler:  Path.vstreamRange(1, 6)
     * </pre>
     */
    @Test
    @DisplayName("Exercise 2: Create from range")
    void exercise2_createFromRange() {
      // TODO: Create a path that streams the whole numbers from one to five.
      VStreamPath<Integer> path = answerRequired();

      assertThatVStreamPath(path).producesElements(1, 2, 3, 4, 5);
    }

    /**
     * Exercise 3: Create an infinite stream and take elements
     *
     * <p>Path.vstreamIterate(seed, f) creates an infinite stream. Use take(n) to limit it.
     *
     * <p>Task: Create an infinite stream starting at 10, adding 10 each step, and take the first 4
     *
     * <pre>
     *   // Nudge:    The stream never ends by itself, so say how many elements you want.
     *   // Strategy: vstreamIterate takes the first value and the step to the next; take sets the limit.
     *   // Spoiler:  Path.vstreamIterate(10, n -&gt; n + 10).take(4)
     * </pre>
     */
    @Test
    @DisplayName("Exercise 3: Infinite stream with take")
    void exercise3_infiniteStreamWithTake() {
      // TODO: Create an endless stream that counts up in tens from ten, and keep the first
      // four elements.
      VStreamPath<Integer> path = answerRequired();

      assertThatVStreamPath(path).producesElements(10, 20, 30, 40);
    }

    /**
     * Exercise 4: Effectful unfold
     *
     * <p>Path.vstreamUnfold(seed, f) creates a stream by repeatedly applying an effectful function
     * to a state. The function returns Optional.empty() to signal completion.
     *
     * <p>Task: Unfold from seed 1, emitting state and incrementing, stopping when state > 3
     *
     * <pre>
     *   // Nudge:    Each step looks at the state and either gives a value with the next state, or says it is done.
     *   // Strategy: vstreamUnfold takes the first state and a function that returns a VTask of an Optional Seed.
     *   // Spoiler:  Path.vstreamUnfold(
     *   //               1,
     *   //               state -&gt;
     *   //                   VTask.succeed(
     *   //                       state &gt; 3
     *   //                           ? Optional.empty()
     *   //                           : Optional.of(new VStream.Seed&lt;&gt;(state, state + 1))))
     * </pre>
     */
    @Test
    @DisplayName("Exercise 4: Effectful unfold")
    void exercise4_effectfulUnfold() {
      // TODO: Count up from one, with the current number as the state, and stop after three.
      VStreamPath<Integer> path = answerRequired();

      assertThatVStreamPath(path).producesElements(1, 2, 3);
    }
  }

  // ===========================================================================
  // Part 2: Composing Operations
  // ===========================================================================

  @Nested
  @DisplayName("Part 2: Composing Operations")
  class ComposingOperations {

    /**
     * Exercise 5: Map elements
     *
     * <p>map() transforms each element lazily. Nothing executes until a terminal operation.
     *
     * <p>Task: Map the stream of names to uppercase
     *
     * <pre>
     *   // Nudge:    Each name changes by itself, and the count of elements stays the same.
     *   // Strategy: map takes a method reference; String has a method for capitals.
     *   // Spoiler:  names.map(String::toUpperCase)
     * </pre>
     */
    @Test
    @DisplayName("Exercise 5: Map elements")
    void exercise5_mapElements() {
      VStreamPath<String> names = Path.vstreamOf("alice", "bob");

      // TODO: Turn every name into capitals.
      VStreamPath<String> upper = answerRequired();

      assertThatVStreamPath(upper).producesElements("ALICE", "BOB");
    }

    /**
     * Exercise 6: Filter elements
     *
     * <p>filter() keeps only elements matching the predicate.
     *
     * <p>Task: Filter the range to keep only even numbers
     *
     * <pre>
     *   // Nudge:    Every element passes a yes-or-no question, and only a yes goes on.
     *   // Strategy: filter takes the question as a lambda; the remainder operator tells an even number.
     *   // Spoiler:  range.filter(n -&gt; n % 2 == 0)
     * </pre>
     */
    @Test
    @DisplayName("Exercise 6: Filter elements")
    void exercise6_filterElements() {
      VStreamPath<Integer> range = Path.vstreamRange(1, 11);

      // TODO: Keep only the even numbers of the range.
      VStreamPath<Integer> evens = answerRequired();

      assertThatVStreamPath(evens).producesElements(2, 4, 6, 8, 10);
    }

    /**
     * Exercise 7: FlatMap to sub-streams
     *
     * <p>flatMap() (or via()) expands each element into a sub-stream, then flattens the results.
     *
     * <p>Task: Expand each number into a pair [n, n*10]
     *
     * <pre>
     *   // Nudge:    One element becomes a small stream of its own, and the small streams are joined in order.
     *   // Strategy: flatMap takes a lambda that returns a path; vstreamOf builds the pair for each number.
     *   // Spoiler:  nums.flatMap(n -&gt; Path.vstreamOf(n, n * 10))
     * </pre>
     */
    @Test
    @DisplayName("Exercise 7: FlatMap to sub-streams")
    void exercise7_flatMapToSubStreams() {
      VStreamPath<Integer> nums = Path.vstreamOf(1, 2, 3);

      // TODO: Turn each number into itself and ten times itself, all in one stream.
      VStreamPath<Integer> expanded = answerRequired();

      assertThatVStreamPath(expanded).producesElements(1, 10, 2, 20, 3, 30);
    }

    /**
     * Exercise 8: Compose a pipeline
     *
     * <p>Chain multiple operations together. All are lazy until the terminal toList().
     *
     * <p>Task: From range [1,100), keep evens, map to strings, take 3
     *
     * <pre>
     *   // Nudge:    Describe the steps in the order the task gives them; nothing runs yet.
     *   // Strategy: vstreamRange starts it, then filter, map and take each add a step.
     *   // Spoiler:  Path.vstreamRange(1, 100)
     *   //               .filter(n -&gt; n % 2 == 0)
     *   //               .map(n -&gt; "Even:" + n)
     *   //               .take(3)
     * </pre>
     */
    @Test
    @DisplayName("Exercise 8: Compose a pipeline")
    void exercise8_composePipeline() {
      // TODO: Label the even numbers below one hundred with "Even:" and keep the first three.
      VStreamPath<String> pipeline = answerRequired();

      assertThatVStreamPath(pipeline).producesElements("Even:2", "Even:4", "Even:6");
    }
  }

  // ===========================================================================
  // Part 3: Terminal Operations and Zipping
  // ===========================================================================

  @Nested
  @DisplayName("Part 3: Terminal Operations and Zipping")
  class TerminalAndZipping {

    /**
     * Exercise 9: Fold to a sum
     *
     * <p>Terminal operations return VTaskPath. fold() reduces elements with a seed and operator.
     *
     * <p>Task: Fold the stream to compute the sum
     *
     * <pre>
     *   // Nudge:    Start from nothing and add each element to the total so far.
     *   // Strategy: fold takes the starting total and an operator, and unsafeRun runs the path it returns.
     *   // Spoiler:  stream.fold(0, Integer::sum).unsafeRun()
     * </pre>
     */
    @Test
    @DisplayName("Exercise 9: Fold to sum")
    void exercise9_foldToSum() {
      VStreamPath<Integer> stream = Path.vstreamOf(1, 2, 3, 4, 5);

      // TODO: Add up all the numbers in the stream.
      Integer sum = answerRequired();

      assertThat(sum).isEqualTo(15);
    }

    /**
     * Exercise 10: Check existence
     *
     * <p>exists() short-circuits; it returns true as soon as one element matches.
     *
     * <p>Task: Check if any element is greater than 4
     *
     * <pre>
     *   // Nudge:    One match is enough, so not every element has to be read.
     *   // Strategy: exists takes the question as a lambda, and unsafeRun runs the path it returns.
     *   // Spoiler:  stream.exists(n -&gt; n &gt; 4).unsafeRun()
     * </pre>
     */
    @Test
    @DisplayName("Exercise 10: Check existence")
    void exercise10_checkExistence() {
      VStreamPath<Integer> stream = Path.vstreamOf(1, 2, 3, 4, 5);

      // TODO: Ask whether the stream has a number greater than four.
      Boolean found = answerRequired();

      assertThat(found).isTrue();
    }

    /**
     * Exercise 11: Zip two streams
     *
     * <p>zipWith() pairs elements from two streams positionally, stopping at the shortest.
     *
     * <p>Task: Zip numbers with labels using (n, s) -> n + s
     *
     * <pre>
     *   // Nudge:    The first element meets the first, the second meets the second, and so on.
     *   // Strategy: zipWith takes the other path and a function that combines one element of each.
     *   // Spoiler:  nums.zipWith(labels, (n, s) -&gt; n + s)
     * </pre>
     */
    @Test
    @DisplayName("Exercise 11: Zip two streams")
    void exercise11_zipTwoStreams() {
      VStreamPath<Integer> nums = Path.vstreamOf(1, 2, 3);
      VStreamPath<String> labels = Path.vstreamOf("a", "b", "c");

      // TODO: Join each number with the label at the same place.
      VStreamPath<String> zipped = answerRequired();

      assertThatVStreamPath(zipped).producesElements("1a", "2b", "3c");
    }

    /**
     * Exercise 12: Focus bridge with lens
     *
     * <p>focus(FocusPath) extracts a field from every element using a lens.
     *
     * <p>Task: Extract names from a stream of Person records
     *
     * <pre>
     *   // Nudge:    The optic already knows where the field is; the stream only needs to be shown it.
     *   // Strategy: focus takes the FocusPath that is declared above.
     *   // Spoiler:  people.focus(nameFocus)
     * </pre>
     */
    @Test
    @DisplayName("Exercise 12: Focus bridge with lens")
    void exercise12_focusBridge() {
      record Person(String name, int age) {}

      Lens<Person, String> nameLens = Lens.of(Person::name, (p, n) -> new Person(n, p.age));
      FocusPath<Person, String> nameFocus = FocusPath.of(nameLens);

      VStreamPath<Person> people = Path.vstreamOf(new Person("Alice", 30), new Person("Bob", 25));

      // TODO: Stream the name of each person, using the optic declared above.
      VStreamPath<String> names = answerRequired();

      assertThatVStreamPath(names).producesElements("Alice", "Bob");
    }
  }

  /**
   * Congratulations! You've completed the VStreamPath tutorial.
   *
   * <p>You now understand:
   *
   * <ul>
   *   <li>How to create VStreamPath instances via Path factory methods
   *   <li>Composing lazy pipelines with map, filter, flatMap, take
   *   <li>Terminal operations that bridge to VTaskPath (toList, fold, exists)
   *   <li>Zipping streams positionally with zipWith
   *   <li>Using the optics focus bridge to navigate into stream elements
   * </ul>
   *
   * <p>Key Takeaways:
   *
   * <ul>
   *   <li>VStreamPath operations are lazy; nothing runs until a terminal operation
   *   <li>Terminal operations return VTaskPath, bridging stream to single-value effect
   *   <li>VStreamPath implements Chainable, fitting into the Effect Path hierarchy
   * </ul>
   */
}
