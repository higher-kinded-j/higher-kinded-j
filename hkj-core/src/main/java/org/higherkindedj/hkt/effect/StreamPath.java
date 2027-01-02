// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.effect;

import java.util.Arrays;
import java.util.Comparator;
import java.util.Iterator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Spliterator;
import java.util.Spliterators;
import java.util.function.BiFunction;
import java.util.function.BinaryOperator;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import java.util.stream.StreamSupport;
import org.higherkindedj.hkt.Monoid;
import org.higherkindedj.hkt.Pair;
import org.higherkindedj.hkt.effect.capability.Chainable;
import org.higherkindedj.hkt.effect.capability.Combinable;
import org.higherkindedj.hkt.effect.capability.Deferred;
import org.higherkindedj.hkt.function.Function3;
import org.higherkindedj.hkt.maybe.Maybe;

/**
 * A fluent path wrapper for {@link Stream} representing lazy sequence computations.
 *
 * <p>{@code StreamPath} provides lazy evaluation of sequences. Operations are not executed until a
 * terminal operation is called. Unlike raw Streams, StreamPath uses a supplier to allow multiple
 * terminal operations.
 *
 * <h2>Important</h2>
 *
 * <p>Each terminal operation gets a fresh stream from the supplier. Intermediate operations,
 * including side effects, run again for each terminal operation. A supplier passed to {@link
 * #fromSupplier(Supplier)} must return a fresh, unused stream each time.
 *
 * <p>Some operations materialise their input: {@code foldRight}, {@code sorted}, {@code
 * toNonDetPath} and {@code toListPath}. They use memory proportional to the input and cannot finish
 * on an infinite source. Use them only with finite streams, even when the source came from a lazy
 * factory.
 *
 * <p>The factory determines when source elements are read: {@link #of(Stream)} reads its entire
 * source when called. For very large or infinite sources, use {@link #iterate(Object,
 * UnaryOperator)}, {@link #generate(Supplier)} or {@link #fromSupplier(Supplier)}, then limit the
 * result with {@link #take(long)} or {@link #takeWhile(Predicate)}.
 *
 * <h2>Use Cases</h2>
 *
 * <ul>
 *   <li>Large data processing from a lazy source factory
 *   <li>Infinite sequences from {@link #iterate(Object, UnaryOperator)}, {@link
 *       #generate(Supplier)} or {@link #fromSupplier(Supplier)}, limited with {@link #take(long)}
 *       or {@link #takeWhile(Predicate)}
 *   <li>Pipeline transformations
 *   <li>Memory-efficient processing when the source is incremental and the pipeline avoids
 *       operations that materialise the input
 * </ul>
 *
 * <h2>Creating StreamPath instances</h2>
 *
 * <pre>{@code
 * // From a stream
 * StreamPath<Integer> numbers = StreamPath.of(Stream.of(1, 2, 3));
 *
 * // From a list
 * StreamPath<String> fromList = StreamPath.fromList(myList);
 *
 * // Infinite sequence
 * StreamPath<Integer> naturals = StreamPath.iterate(1, n -> n + 1);
 *
 * // Generate values
 * StreamPath<Double> randoms = StreamPath.generate(Math::random);
 * }</pre>
 *
 * <h2>Composing operations</h2>
 *
 * <pre>{@code
 * List<Integer> firstTenSquares = StreamPath.iterate(1, n -> n + 1)
 *     .map(n -> n * n)
 *     .take(10)
 *     .toList();
 * }</pre>
 *
 * @param <A> the element type
 */
public final class StreamPath<A> implements Chainable<StreamPath<?>, A>, Deferred<A> {

  private final Supplier<Stream<A>> streamSupplier;

  /**
   * Creates a new StreamPath with the given stream supplier.
   *
   * @param streamSupplier the supplier for streams; must not be null
   */
  StreamPath(Supplier<Stream<A>> streamSupplier) {
    this.streamSupplier = Objects.requireNonNull(streamSupplier, "streamSupplier must not be null");
  }

  // ===== Factory Methods =====

  /**
   * Creates a StreamPath from a stream.
   *
   * <p>The stream is read completely when this method is called, before any terminal operation. The
   * source must be finite. For very large or infinite sources, use {@link #iterate(Object,
   * UnaryOperator)}, {@link #generate(Supplier)} or {@link #fromSupplier(Supplier)} and limit the
   * result with {@link #take(long)} or {@link #takeWhile(Predicate)}.
   *
   * @param stream the stream to wrap; must not be null, and must not contain null
   * @param <A> the element type
   * @return a StreamPath wrapping the stream
   * @throws NullPointerException if stream is null, or contains null
   */
  public static <A> StreamPath<A> of(Stream<A> stream) {
    Objects.requireNonNull(stream, "stream must not be null");
    // Materialise to allow multiple uses
    List<A> materialized =
        stream.map(a -> Objects.requireNonNull(a, "stream must not contain null")).toList();
    return new StreamPath<>(materialized::stream);
  }

  /**
   * Creates a StreamPath from a supplier that produces streams.
   *
   * <p>The supplier is called for each terminal operation and must return a fresh, unused stream
   * each time. Reusing a consumed stream will fail.
   *
   * <p>A null element fails the stream when it is consumed.
   *
   * @param supplier the stream supplier; must not be null, and its streams must not contain null
   * @param <A> the element type
   * @return a StreamPath using the supplier
   * @throws NullPointerException if supplier is null
   */
  public static <A> StreamPath<A> fromSupplier(Supplier<Stream<A>> supplier) {
    Objects.requireNonNull(supplier, "supplier must not be null");
    return new StreamPath<>(
        () ->
            supplier
                .get()
                .map(a -> Objects.requireNonNull(a, "supplier's stream must not contain null")));
  }

  /**
   * Creates a StreamPath from a list.
   *
   * <p>A null element fails the stream when it is consumed.
   *
   * @param list the list to wrap; must not be null, and must not contain null
   * @param <A> the element type
   * @return a StreamPath streaming the list
   * @throws NullPointerException if list is null
   */
  public static <A> StreamPath<A> fromList(List<A> list) {
    Objects.requireNonNull(list, "list must not be null");
    return new StreamPath<>(
        () -> list.stream().map(a -> Objects.requireNonNull(a, "list must not contain null")));
  }

  /**
   * Creates a StreamPath from varargs.
   *
   * @param elements the elements; must not be null, and must not contain null
   * @param <A> the element type
   * @return a StreamPath containing the elements
   * @throws NullPointerException if elements is null, or contains null
   */
  @SafeVarargs
  public static <A> StreamPath<A> of(A... elements) {
    Objects.requireNonNull(elements, "elements must not be null");
    List<A> list =
        Arrays.stream(elements)
            .map(a -> Objects.requireNonNull(a, "elements must not contain null"))
            .toList();
    return new StreamPath<>(list::stream);
  }

  /**
   * Creates a StreamPath with a single element.
   *
   * @param value the single element; must not be null
   * @param <A> the element type
   * @return a StreamPath containing one element
   * @throws NullPointerException if value is null
   */
  public static <A> StreamPath<A> pure(A value) {
    Objects.requireNonNull(value, "value must not be null");
    return new StreamPath<>(() -> Stream.of(value));
  }

  /**
   * Creates an empty StreamPath.
   *
   * @param <A> the element type
   * @return an empty StreamPath
   */
  public static <A> StreamPath<A> empty() {
    return new StreamPath<>(Stream::empty);
  }

  /**
   * Creates an infinite StreamPath by iterating a function.
   *
   * <p><b>Warning:</b> This creates an infinite stream. Use {@link #take(long)} to limit.
   *
   * @param seed the initial value; must not be null
   * @param f the function to generate next values; must not be null, and must not return null
   * @param <A> the element type
   * @return an infinite StreamPath
   * @throws NullPointerException if seed or f is null
   */
  public static <A> StreamPath<A> iterate(A seed, UnaryOperator<A> f) {
    Objects.requireNonNull(seed, "seed must not be null");
    Objects.requireNonNull(f, "f must not be null");
    return new StreamPath<>(
        () ->
            Stream.iterate(
                seed, a -> Objects.requireNonNull(f.apply(a), "f must not return null")));
  }

  /**
   * Creates an infinite StreamPath from a supplier.
   *
   * <p><b>Warning:</b> This creates an infinite stream. Use {@link #take(long)} to limit.
   *
   * @param supplier the element supplier; must not be null, and must not return null
   * @param <A> the element type
   * @return an infinite StreamPath
   * @throws NullPointerException if supplier is null
   */
  public static <A> StreamPath<A> generate(Supplier<A> supplier) {
    Objects.requireNonNull(supplier, "supplier must not be null");
    return new StreamPath<>(
        () ->
            Stream.generate(
                () -> Objects.requireNonNull(supplier.get(), "supplier must not return null")));
  }

  // ===== Terminal Operations =====

  /**
   * Returns a fresh stream for consumption.
   *
   * @return a new stream from the supplier
   */
  public Stream<A> run() {
    return streamSupplier.get();
  }

  /**
   * Collects to a list.
   *
   * @return a list containing all elements
   */
  public List<A> toList() {
    return run().collect(Collectors.toList());
  }

  /**
   * Returns the first element, or empty if the stream is empty.
   *
   * @return an Optional containing the first element if present
   */
  public Optional<A> headOption() {
    return run().findFirst();
  }

  /**
   * Counts elements.
   *
   * @return the number of elements
   */
  public long count() {
    return run().count();
  }

  // ===== Composable implementation =====

  @Override
  public <B> StreamPath<B> map(Function<? super A, ? extends B> mapper) {
    Objects.requireNonNull(mapper, "mapper must not be null");
    return new StreamPath<>(
        () ->
            streamSupplier
                .get()
                .map(a -> Objects.requireNonNull(mapper.apply(a), "mapper must not return null")));
  }

  @Override
  public StreamPath<A> peek(Consumer<? super A> consumer) {
    Objects.requireNonNull(consumer, "consumer must not be null");
    return new StreamPath<>(() -> streamSupplier.get().peek(consumer));
  }

  // ===== Combinable implementation =====

  /**
   * Combines this path with another, pairing elements by position.
   *
   * <p>The result is as long as the shorter path. When it runs, it reads both paths one element at
   * a time and stops at the end of the shorter one, so the other can be infinite. For every
   * combination of the two paths' elements instead, use {@link #via} or {@link #toNonDetPath()}.
   *
   * @param other the path to pair with; must be a StreamPath
   * @param combiner the function to combine each pair; must not be null, and must not return null
   * @param <B> the type of the other path's elements
   * @param <C> the type of the combined result
   * @return a new path with one combined element for each pair
   * @throws NullPointerException if other or combiner is null
   * @throws IllegalArgumentException if other is not a StreamPath
   */
  @Override
  public <B, C> StreamPath<C> zipWith(
      Combinable<? extends StreamPath<?>, B> other,
      BiFunction<? super A, ? super B, ? extends C> combiner) {
    Objects.requireNonNull(other, "other must not be null");
    Objects.requireNonNull(combiner, "combiner must not be null");

    if (!(other instanceof StreamPath<?> otherStream)) {
      throw PathTypeMismatch.ZIP_WITH.exception(StreamPath.class, other);
    }

    @SuppressWarnings("unchecked")
    StreamPath<B> typedOther = (StreamPath<B>) otherStream;

    return new StreamPath<>(() -> zip(run().iterator(), typedOther.run().iterator(), combiner));
  }

  /**
   * Combines this path with two others using a ternary function, pairing elements by position.
   *
   * <p>The result is as long as the shortest path, and it reads the three paths one element at a
   * time, as {@link #zipWith} does.
   *
   * @param second the second path; must not be null
   * @param third the third path; must not be null
   * @param combiner the function to combine each triple; must not be null, and must not return null
   * @param <B> the type of the second path's elements
   * @param <C> the type of the third path's elements
   * @param <D> the type of the combined result
   * @return a new path with one combined element for each triple
   * @throws NullPointerException if any argument is null
   */
  public <B, C, D> StreamPath<D> zipWith3(
      StreamPath<B> second,
      StreamPath<C> third,
      Function3<? super A, ? super B, ? super C, ? extends D> combiner) {
    Objects.requireNonNull(second, "second must not be null");
    Objects.requireNonNull(third, "third must not be null");
    Objects.requireNonNull(combiner, "combiner must not be null");

    // Zip this with second, then zip the result with third
    return zipWith(second, Pair::new)
        .zipWith(third, (pair, c) -> combiner.apply(pair.first(), pair.second(), c));
  }

  /** Pairs two iterators' elements by position, stopping when either runs out. */
  private static <A, B, C> Stream<C> zip(
      Iterator<A> first,
      Iterator<B> second,
      BiFunction<? super A, ? super B, ? extends C> combiner) {
    Iterator<C> pairs =
        new Iterator<>() {
          @Override
          public boolean hasNext() {
            return first.hasNext() && second.hasNext();
          }

          @Override
          public C next() {
            return Objects.requireNonNull(
                combiner.apply(first.next(), second.next()), "combiner must not return null");
          }
        };
    return StreamSupport.stream(
        Spliterators.spliteratorUnknownSize(pairs, Spliterator.ORDERED), false);
  }

  // ===== Chainable implementation =====

  /**
   * {@inheritDoc}
   *
   * <p>The mapper must return a {@code StreamPath}; a step of another kind does not compile, so
   * convert it first.
   */
  @Override
  public <B> StreamPath<B> via(
      Function<? super A, ? extends Chainable<? extends StreamPath<?>, B>> mapper) {
    Objects.requireNonNull(mapper, "mapper must not be null");

    return new StreamPath<>(
        () ->
            streamSupplier
                .get()
                .flatMap(
                    a -> {
                      Chainable<? extends StreamPath<?>, B> result = mapper.apply(a);
                      Objects.requireNonNull(result, "mapper must not return null");

                      if (!(result instanceof StreamPath<?> streamPath)) {
                        throw PathTypeMismatch.VIA.exception(StreamPath.class, result);
                      }

                      @SuppressWarnings("unchecked")
                      StreamPath<B> typedResult = (StreamPath<B>) streamPath;
                      return typedResult.run();
                    }));
  }

  @Override
  public <B> StreamPath<B> then(
      Supplier<? extends Chainable<? extends StreamPath<?>, B>> supplier) {
    Objects.requireNonNull(supplier, "supplier must not be null");
    return via(
        ignored -> {
          Chainable<? extends StreamPath<?>, B> result = supplier.get();
          Objects.requireNonNull(result, "supplier must not return null");
          if (!(result instanceof StreamPath<?>)) {
            throw PathTypeMismatch.THEN.exception(StreamPath.class, result);
          }
          return result;
        });
  }

  // ===== Stream-Specific Operations =====

  /**
   * Filters elements based on a predicate.
   *
   * @param predicate the condition to test; must not be null
   * @return a new StreamPath with only matching elements
   * @throws NullPointerException if predicate is null
   */
  public StreamPath<A> filter(Predicate<? super A> predicate) {
    Objects.requireNonNull(predicate, "predicate must not be null");
    return new StreamPath<>(() -> streamSupplier.get().filter(predicate));
  }

  /**
   * Takes the first n elements.
   *
   * @param n the number of elements to take
   * @return a new StreamPath with at most n elements
   */
  public StreamPath<A> take(long n) {
    return new StreamPath<>(() -> streamSupplier.get().limit(n));
  }

  /**
   * Drops the first n elements.
   *
   * @param n the number of elements to skip
   * @return a new StreamPath without the first n elements
   */
  public StreamPath<A> drop(long n) {
    return new StreamPath<>(() -> streamSupplier.get().skip(n));
  }

  /**
   * Takes elements while predicate is true.
   *
   * @param predicate the condition; must not be null
   * @return a new StreamPath with elements taken while predicate holds
   * @throws NullPointerException if predicate is null
   */
  public StreamPath<A> takeWhile(Predicate<? super A> predicate) {
    Objects.requireNonNull(predicate, "predicate must not be null");
    return new StreamPath<>(() -> streamSupplier.get().takeWhile(predicate));
  }

  /**
   * Drops elements while predicate is true.
   *
   * @param predicate the condition; must not be null
   * @return a new StreamPath with elements after predicate stops holding
   * @throws NullPointerException if predicate is null
   */
  public StreamPath<A> dropWhile(Predicate<? super A> predicate) {
    Objects.requireNonNull(predicate, "predicate must not be null");
    return new StreamPath<>(() -> streamSupplier.get().dropWhile(predicate));
  }

  /**
   * Returns distinct elements.
   *
   * @return a new StreamPath with duplicates removed
   */
  public StreamPath<A> distinct() {
    return new StreamPath<>(() -> streamSupplier.get().distinct());
  }

  /**
   * Sorts elements (natural ordering).
   *
   * @return a new StreamPath with sorted elements
   */
  public StreamPath<A> sorted() {
    return new StreamPath<>(() -> streamSupplier.get().sorted());
  }

  /**
   * Sorts elements using a comparator.
   *
   * @param comparator the comparator to use; must not be null
   * @return a new StreamPath with sorted elements
   * @throws NullPointerException if comparator is null
   */
  public StreamPath<A> sorted(Comparator<? super A> comparator) {
    Objects.requireNonNull(comparator, "comparator must not be null");
    return new StreamPath<>(() -> streamSupplier.get().sorted(comparator));
  }

  /**
   * Concatenates with another StreamPath.
   *
   * @param other the other StreamPath; must not be null
   * @return a new StreamPath containing elements from both
   * @throws NullPointerException if other is null
   */
  public StreamPath<A> concat(StreamPath<A> other) {
    Objects.requireNonNull(other, "other must not be null");
    return new StreamPath<>(() -> Stream.concat(streamSupplier.get(), other.run()));
  }

  /**
   * Folds the stream from the left.
   *
   * @param initial the initial accumulator value
   * @param f the folding function; must not be null
   * @param <B> the accumulator and result type
   * @return the folded result
   * @throws NullPointerException if f is null
   */
  public <B> B foldLeft(B initial, BiFunction<B, A, B> f) {
    Objects.requireNonNull(f, "f must not be null");
    B result = initial;
    Iterator<A> iter = run().iterator();
    while (iter.hasNext()) {
      result = f.apply(result, iter.next());
    }
    return result;
  }

  /**
   * Folds the stream from the right.
   *
   * <p>This materialises the stream into a list, then folds from the last element towards the
   * first. Provided for parity with {@code ListPath.foldRight}.
   *
   * @param initial the initial accumulator value
   * @param f the folding function; must not be null
   * @param <B> the accumulator and result type
   * @return the folded result
   * @throws NullPointerException if f is null
   */
  public <B> B foldRight(B initial, BiFunction<A, B, B> f) {
    Objects.requireNonNull(f, "f must not be null");
    List<A> materialized = toList();
    B result = initial;
    for (int i = materialized.size() - 1; i >= 0; i--) {
      result = f.apply(materialized.get(i), result);
    }
    return result;
  }

  /**
   * Reduces the stream to a single value of the same type using an identity element and an
   * associative combining operator.
   *
   * <p>This is the monoid-style fold. It mirrors {@code VStreamPath.fold} and {@code
   * ListPath.fold}, so the same reduction reads identically across sequence-like paths.
   *
   * <pre>{@code
   * int sum = StreamPath.of(1, 2, 3).map(x -> x * 2).fold(0, Integer::sum); // 12
   * }</pre>
   *
   * @param identity the identity element returned for an empty stream
   * @param op the associative combining operator; must not be null
   * @return the reduced value
   * @throws NullPointerException if op is null
   */
  public A fold(A identity, BinaryOperator<A> op) {
    Objects.requireNonNull(op, "op must not be null");
    return run().reduce(identity, op);
  }

  /**
   * Maps each element to a monoidal value and combines them using the supplied {@link Monoid}.
   *
   * <p>Returns {@code monoid.empty()} for an empty stream. This is the {@link
   * org.higherkindedj.hkt.Foldable Foldable}-style fold and matches {@code VStreamPath.foldMap}.
   *
   * <p>The mapped elements are combined through {@link Monoid#combineMapped}, so a monoid with a
   * linear {@link Monoid#combineAll}, such as {@code Monoids.list()}, folds in linear time. {@code
   * combineAll} is handed a view that calls {@link #run()} each time it is read: a {@code
   * combineAll} that reads it twice runs the stream twice and applies {@code f} twice.
   *
   * <pre>{@code
   * String csv = StreamPath.of(1, 2, 3).foldMap(Monoids.string(), i -> i + ",");
   * }</pre>
   *
   * @param monoid the monoid used to combine mapped values; must not be null
   * @param f the mapping function; must not be null
   * @param <M> the monoidal result type
   * @return the combined result
   * @throws NullPointerException if monoid or f is null
   */
  public <M> M foldMap(Monoid<M> monoid, Function<? super A, ? extends M> f) {
    Objects.requireNonNull(monoid, "monoid must not be null");
    Objects.requireNonNull(f, "f must not be null");
    Iterable<A> elements = () -> run().iterator();
    return monoid.combineMapped(elements, f);
  }

  // ===== Conversions =====

  /**
   * Converts to NonDetPath (materialises the stream).
   *
   * @return a NonDetPath containing the same elements
   */
  public NonDetPath<A> toNonDetPath() {
    return NonDetPath.of(toList());
  }

  /**
   * Converts to ListPath (materialises the stream).
   *
   * @return a ListPath containing the same elements
   */
  public ListPath<A> toListPath() {
    return ListPath.of(toList());
  }

  /**
   * Converts to MaybePath with the first element.
   *
   * @return a MaybePath containing the first element if present
   */
  public MaybePath<A> toMaybePath() {
    return headOption()
        .map(a -> new MaybePath<>(Maybe.just(a)))
        .orElse(new MaybePath<>(Maybe.nothing()));
  }

  /**
   * Converts to an IOPath that returns this stream's list.
   *
   * @return an IOPath that produces this stream as a list
   */
  public IOPath<List<A>> toIOPath() {
    return new IOPath<>(this::toList);
  }

  // ===== Object methods =====

  @Override
  public String toString() {
    return "StreamPath(" + PathToString.STREAM + ")";
  }

  // Note: equals and hashCode not implemented because streams are not comparable
}
