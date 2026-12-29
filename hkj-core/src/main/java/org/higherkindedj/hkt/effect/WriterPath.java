// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.effect;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import org.higherkindedj.hkt.Monoid;
import org.higherkindedj.hkt.Pair;
import org.higherkindedj.hkt.Unit;
import org.higherkindedj.hkt.effect.capability.Chainable;
import org.higherkindedj.hkt.effect.capability.Combinable;
import org.higherkindedj.hkt.either.Either;
import org.higherkindedj.hkt.function.Function3;
import org.higherkindedj.hkt.id.Id;
import org.higherkindedj.hkt.maybe.Maybe;
import org.higherkindedj.hkt.writer.Writer;
import org.jspecify.annotations.Nullable;

/**
 * A fluent path wrapper for {@link Writer} computations.
 *
 * <p>{@code WriterPath} represents computations that produce a value along with accumulated output.
 * The output type must have a {@link Monoid} instance for combining. This is useful for logging,
 * audit trails, or any scenario where you want to accumulate information alongside your
 * computation.
 *
 * <h2>Use Cases</h2>
 *
 * <ul>
 *   <li>Logging during computation
 *   <li>Audit trail generation
 *   <li>Collecting metrics
 *   <li>Building output alongside computation
 * </ul>
 *
 * <h2>Performance and Lazy Evaluation</h2>
 *
 * <p>{@code WriterPath} uses a persistent tree of log nodes ({@link LogNode}) to build the log
 * incrementally without copying. Each operation runs in O(1) time: {@link #via}, {@link #then}, and
 * {@link #tell(Object)} append a single entry using an {@link LogNode.Append} node that holds the
 * prior tree and the new raw value directly, without a wrapper leaf, while {@link #zipWith} and
 * {@link #zipWith3} join two full sub-trees using a {@link LogNode.Join} node. The combined log is
 * computed only when needed—on the first call to {@link #written()}, {@link #run()}, {@link
 * #listen()}, {@link #censor}, {@link #equals}, {@link #hashCode}, or {@link #toString}. After
 * evaluation the tree is released and replaced by the combined value. If the monoid's {@link
 * Monoid#combine combine} or {@link Monoid#combineAll combineAll} throws an exception, that
 * exception surfaces at the first read, not during path construction or chaining.
 *
 * <h2>Creating WriterPath instances</h2>
 *
 * <pre>{@code
 * // Using List<String> for log output
 * Monoid<List<String>> logMonoid = Monoids.list();
 *
 * // Pure value with empty log
 * WriterPath<List<String>, Integer> pure = WriterPath.pure(42, logMonoid);
 *
 * // Tell (log only, return Unit)
 * WriterPath<List<String>, Unit> log = WriterPath.tell(List.of("Starting..."), logMonoid);
 *
 * // Writer with both value and log
 * WriterPath<List<String>, Integer> result = WriterPath.writer(42, List.of("Got 42"), logMonoid);
 * }</pre>
 *
 * <h2>Composing operations</h2>
 *
 * <pre>{@code
 * Monoid<List<String>> logMonoid = Monoids.list();
 *
 * WriterPath<List<String>, Integer> computation =
 *     WriterPath.tell(List.of("Starting"), logMonoid)
 *         .then(() -> WriterPath.pure(42, logMonoid))
 *         .via(n -> WriterPath.tell(List.of("Got " + n), logMonoid)
 *             .map(_ -> n * 2));
 *
 * Writer<List<String>, Integer> result = computation.run();
 * // result.log() = ["Starting", "Got 42"]
 * // result.value() = 84
 * }</pre>
 *
 * @param <W> the output/log type (must have Monoid)
 * @param <A> the type of the computed value
 */
public final class WriterPath<W, A> implements Chainable<WriterPath<W, ?>, A> {

  // ---- Persistent log-node tree ----
  //
  // LogNode<W> is a persistent tree whose nodes are built in O(1) time and evaluated lazily.
  //
  // Leaf   – holds a single W value.
  // Append – holds a prior sub-tree and a single raw W part to append after it.
  //          Used by via(), then(), and tell() to avoid allocating a separate Leaf for the
  //          new entry; one Append node replaces what would otherwise be Join(prior, Leaf(w)).
  // Join   – holds two arbitrary sub-trees to be combined left-to-right.
  //          Used by zipWith() and zipWith3() where both sides may be compound trees.
  //
  // Sealed so the compiler can prove exhaustiveness in pattern matches and instanceof chains.

  /**
   * Persistent log-node tree. A {@link Leaf} holds a single {@code W}; an {@link Append} holds a
   * prior sub-tree and a single raw value to append after it in O(1) without allocating a wrapper
   * leaf; a {@link Join} defers the combination of two arbitrary sub-trees to evaluation time.
   */
  sealed interface LogNode<W> permits LogNode.Leaf, LogNode.Append, LogNode.Join {
    /** A single log entry. */
    record Leaf<W>(W value) implements LogNode<W> {}

    /**
     * Appends a single raw value after a prior sub-tree. Saves one object allocation compared with
     * {@code Join(left, Leaf(part))} when {@code part} is a fresh single-step entry.
     */
    record Append<W>(LogNode<W> left, W part) implements LogNode<W> {}

    /**
     * Deferred combination of two arbitrary sub-trees: {@code left} entries come before {@code
     * right} entries. Neither sub-tree is copied on construction.
     */
    record Join<W>(LogNode<W> left, LogNode<W> right) implements LogNode<W> {}
  }

  // ---- Single volatile state field ----
  //
  // logState holds one of two shapes:
  //   - A LogNode<W> (unevaluated): the pending tree of log entries.
  //   - An Evaluated<W> (evaluated): the already-combined W, computed on first read.
  //
  // On first read computeLog() flattens the tree iteratively (no recursion, no stack overflow),
  // calls monoid.combineAll(), and writes Evaluated back into logState, releasing the tree. A
  // tree the walk finds itself going over again and again has each sub-tree two parents hold
  // combined once, with a combineAll() of its own.
  // Subsequent reads return the cached W immediately.
  // No synchronisation block is needed: at worst two threads race to evaluate and both write the
  // same value.

  /** Sentinel wrapper stored in {@code logState} once evaluation is complete. */
  private static final class Evaluated<W> {
    final W value;

    Evaluated(W value) {
      this.value = value;
    }
  }

  /**
   * How many entries a tree that holds a {@link LogNode.Join} yields before {@link #flattened}
   * begins to check for a node met twice, so that a short log pays nothing for the check.
   */
  private static final int UNCHECKED_ENTRIES = 256;

  /**
   * How many nodes {@link #flattened} passes between the ones it remembers. Remembering a node
   * costs far more than walking over it, so this keeps the check to a small part of the walk.
   */
  private static final int CHECKED_EVERY = 64;

  /**
   * How many times over {@link #flattened} meets the nodes it remembers before it gives way.
   * Finding and combining each shared sub-tree once costs about as much as walking the tree ten
   * times, so a log held only a few times is cheaper to flatten.
   */
  private static final int REPEATS_ALLOWED = 8;

  /** One sub-tree being combined: its entries so far, and the nodes still to be read. */
  private static final class Combining<W> {
    final LogNode<W> owner;
    final List<W> parts = new ArrayList<>();
    final ArrayDeque<LogNode<W>> pending = new ArrayDeque<>();

    Combining(LogNode<W> owner) {
      this.owner = owner;
      pending.push(owner);
    }
  }

  /** The computed value; never null after construction. */
  private final A value;

  private final Monoid<W> monoid;

  /**
   * Either a {@link LogNode}{@code <W>} (unevaluated) or an {@link Evaluated}{@code <W>} (already
   * combined). Declared {@code volatile} so the write in {@link #computeLog()} is immediately
   * visible to all threads without a lock.
   */
  private volatile Object logState; // LogNode<W> | Evaluated<W>

  // ===== Internal constructors =====

  /** Constructs a path whose log is a single leaf and whose value is given. */
  private WriterPath(A value, W initialLog, Monoid<W> monoid) {
    this.value = Objects.requireNonNull(value, "value must not be null");
    this.monoid = Objects.requireNonNull(monoid, "monoid must not be null");
    this.logState = new LogNode.Leaf<>(Objects.requireNonNull(initialLog, "log must not be null"));
  }

  /**
   * Constructs a path with an arbitrary (possibly compound) log node and a given value. Used by
   * {@link #via}, {@link #then}, {@link #zipWith}, {@link #zipWith3}, {@link #map}, {@link #tell},
   * and {@link #censor} to share sub-trees across branches without copying.
   */
  private WriterPath(A value, LogNode<W> logNode, Monoid<W> monoid) {
    this.value = Objects.requireNonNull(value, "value must not be null");
    this.monoid = Objects.requireNonNull(monoid, "monoid must not be null");
    this.logState = Objects.requireNonNull(logNode, "logNode must not be null");
  }

  // ===== Factory Methods =====

  /**
   * Creates a WriterPath with a value and empty log.
   *
   * @param value the value to return; must not be null
   * @param monoid the Monoid for combining logs; must not be null
   * @param <W> the log type
   * @param <A> the value type
   * @return a WriterPath with the given value and empty log
   * @throws NullPointerException if value or monoid is null
   */
  public static <W, A> WriterPath<W, A> pure(A value, Monoid<W> monoid) {
    Objects.requireNonNull(value, "value must not be null");
    Objects.requireNonNull(monoid, "monoid must not be null");
    return new WriterPath<>(value, monoid.empty(), monoid);
  }

  /**
   * Creates a WriterPath that only produces output/log, with {@link Unit} as its value.
   *
   * <p>To append to a path you already have, call {@link #tell(Object) path.tell(log)}. Called
   * through a path, this static form ignores that path and starts a new one.
   *
   * @param log the log to produce; must not be null
   * @param monoid the Monoid for combining logs; must not be null
   * @param <W> the log type
   * @return a WriterPath that produces the given log
   * @throws NullPointerException if log or monoid is null
   */
  public static <W> WriterPath<W, Unit> tell(W log, Monoid<W> monoid) {
    Objects.requireNonNull(log, "log must not be null");
    Objects.requireNonNull(monoid, "monoid must not be null");
    return new WriterPath<>(Unit.INSTANCE, log, monoid);
  }

  /**
   * Creates a WriterPath from a value and output.
   *
   * @param value the value to return; must not be null
   * @param log the log to produce; must not be null
   * @param monoid the Monoid for combining logs; must not be null
   * @param <W> the log type
   * @param <A> the value type
   * @return a WriterPath with the given value and log
   * @throws NullPointerException if value, log or monoid is null
   */
  public static <W, A> WriterPath<W, A> writer(A value, W log, Monoid<W> monoid) {
    Objects.requireNonNull(value, "value must not be null");
    Objects.requireNonNull(log, "log must not be null");
    Objects.requireNonNull(monoid, "monoid must not be null");
    return new WriterPath<>(value, log, monoid);
  }

  // ===== Lazy Log Evaluation =====

  /**
   * Returns the log node currently stored in {@code logState} as a {@link LogNode}. If the state
   * has already been evaluated, wraps the cached {@link W} in a {@link LogNode.Leaf} so callers
   * always receive a {@code LogNode} regardless of evaluation state. Used by {@link #zipWith} and
   * {@link #zipWith3} when joining two full sub-trees.
   */
  @SuppressWarnings("unchecked")
  private LogNode<W> currentLogNode() {
    Object state = logState;
    if (state instanceof Evaluated<?> ev) {
      return new LogNode.Leaf<>((W) ev.value);
    }
    return (LogNode<W>) state;
  }

  /**
   * Returns an {@link LogNode.Append} when {@code rightState} holds a single raw entry—either a
   * {@link LogNode.Leaf} or an already-{@link Evaluated} sentinel—saving one object allocation
   * compared with {@code Join(left, Leaf(w))}. Returns a {@link LogNode.Join} for compound trees.
   *
   * <p>Called by {@link #via} and {@link #then} to append a single-step inner path's log to this
   * path's log without wrapping the new entry in a redundant Leaf node.
   */
  @SuppressWarnings("unchecked")
  private LogNode<W> appendOrJoin(LogNode<W> left, Object rightState) {
    if (rightState instanceof LogNode.Leaf<?> leaf) {
      return new LogNode.Append<>(left, (W) leaf.value());
    }
    if (rightState instanceof Evaluated<?> ev) {
      return new LogNode.Append<>(left, (W) ev.value);
    }
    // Compound tree: Join records both sub-trees without copying.
    return new LogNode.Join<>(left, (LogNode<W>) rightState);
  }

  /**
   * Flattens {@code logState} to a combined {@code W} on the first call; returns the cached result
   * on every subsequent call.
   *
   * <p>Traversal is fully iterative (explicit stack, zero recursion) so arbitrarily deep chains do
   * not overflow the call stack. The combined result is stored back into {@code logState} via a
   * plain volatile write, releasing the pending tree; at worst two threads race to evaluate and
   * both write the same value.
   *
   * <p>If the monoid's {@code combine} or {@code combineAll} throws, the exception surfaces here on
   * the first read, not during path construction or chaining. Logs are only combined when their
   * result is actually needed.
   *
   * @return the fully combined log value
   */
  @SuppressWarnings("unchecked")
  private W computeLog() {
    Object state = logState;
    if (state instanceof Evaluated<?> ev) {
      return (W) ev.value;
    }

    LogNode<W> root = (LogNode<W>) state;
    W combined = combined(root);
    // Publish the result and release the tree so it can be garbage-collected.
    // Benign race: both threads compute the same value.
    logState = new Evaluated<>(combined);
    return combined;
  }

  /**
   * Combines the tree's entries left to right.
   *
   * <p>A path zipped with itself, or with a path made from it, holds one sub-tree under both sides
   * of a {@link LogNode.Join}, and each further zip doubles the entries a walk of the tree meets.
   * So the tree is flattened and combined in one call unless the walk finds itself going over a
   * node again, and then each sub-tree two parents hold is combined once.
   */
  private W combined(LogNode<W> root) {
    List<W> parts = flattened(root);
    return parts == null ? combinedOnce(root, sharedIn(root)) : monoid.combineAll(parts);
  }

  /**
   * The tree's entries left to right, or null where the walk keeps meeting the same nodes.
   *
   * <p>Only a tree with a {@link LogNode.Join} can hold one sub-tree twice, so a tree with none is
   * walked with no check. In a tree with one, once it has yielded {@link #UNCHECKED_ENTRIES}
   * entries, every {@link #CHECKED_EVERY}th compound node is remembered, and the walk ends once it
   * has come to remembered nodes again {@link #REPEATS_ALLOWED} times for each one it remembers. So
   * the nodes it passes are at most a fixed multiple of the compound nodes the tree holds, beyond
   * the unchecked start, however the tree is shared.
   */
  private @Nullable List<W> flattened(LogNode<W> root) {
    // Iterative in-order traversal: collect all leaf/part values left-to-right.
    List<W> parts = new ArrayList<>();
    ArrayDeque<LogNode<W>> stack = new ArrayDeque<>();
    Set<LogNode<W>> remembered = null;
    boolean joins = false;
    int compound = 0;
    int repeats = 0;
    stack.push(root);
    while (!stack.isEmpty()) {
      LogNode<W> node = stack.pop();
      if (node instanceof LogNode.Leaf<W> leaf) {
        parts.add(leaf.value());
        continue;
      }
      if (node instanceof LogNode.Append<W> append) {
        // Append(left, part): process left sub-tree first, then the raw part.
        // Push part as a Leaf so it is collected after left is fully processed.
        stack.push(new LogNode.Leaf<>(append.part()));
        stack.push(append.left());
      } else {
        // Join: push right first so left is processed first (LIFO).
        LogNode.Join<W> join = (LogNode.Join<W>) node;
        stack.push(join.right());
        stack.push(join.left());
        joins = true;
      }
      if (joins && parts.size() > UNCHECKED_ENTRIES && ++compound % CHECKED_EVERY == 0) {
        if (remembered == null) {
          remembered = Collections.newSetFromMap(new IdentityHashMap<>());
        }
        if (!remembered.add(node) && ++repeats > REPEATS_ALLOWED * remembered.size()) {
          return null;
        }
      }
    }
    return parts;
  }

  /**
   * Combines the tree's entries left to right, combining each sub-tree in {@code shared} once and
   * using its result wherever it appears, so the work grows with the nodes the tree holds and not
   * with the entries it would flatten to. A shared sub-tree's entries are combined on their own
   * first. A monoid is associative, so the answer is the same; {@link #written()} says what a sum
   * of doubles, which only nearly is, may give instead.
   *
   * <p>Like {@link #flattened} it keeps its own stacks and never recurses, so a deep tree does not
   * overflow the call stack.
   */
  private W combinedOnce(LogNode<W> root, Set<LogNode<W>> shared) {
    Map<LogNode<W>, W> known = new IdentityHashMap<>();
    ArrayDeque<Combining<W>> inProgress = new ArrayDeque<>();
    inProgress.push(new Combining<>(root));
    while (true) {
      Combining<W> current = inProgress.getFirst();
      LogNode<W> unknown = readUntilUnknown(current, shared, known);
      if (unknown != null) {
        // Combine it first, then come back to it here
        current.pending.push(unknown);
        inProgress.push(new Combining<>(unknown));
        continue;
      }
      W combined = monoid.combineAll(current.parts);
      inProgress.pop();
      if (inProgress.isEmpty()) {
        return combined;
      }
      known.put(current.owner, combined);
    }
  }

  /**
   * Reads the nodes a sub-tree still has pending into its entries, and returns the first shared
   * sub-tree inside it whose result is not yet known, or null once it has read them all.
   */
  private @Nullable LogNode<W> readUntilUnknown(
      Combining<W> current, Set<LogNode<W>> shared, Map<LogNode<W>, W> known) {
    while (!current.pending.isEmpty()) {
      LogNode<W> node = current.pending.pop();
      if (node instanceof LogNode.Leaf<W> leaf) {
        current.parts.add(leaf.value());
      } else if (node != current.owner && shared.contains(node)) {
        if (!known.containsKey(node)) {
          return node;
        }
        current.parts.add(known.get(node));
      } else if (node instanceof LogNode.Append<W> append) {
        current.pending.push(new LogNode.Leaf<>(append.part()));
        current.pending.push(append.left());
      } else {
        LogNode.Join<W> join = (LogNode.Join<W>) node;
        current.pending.push(join.right());
        current.pending.push(join.left());
      }
    }
    return null;
  }

  /** The compound nodes of the tree that more than one parent holds, by identity. */
  private static <W> Set<LogNode<W>> sharedIn(LogNode<W> root) {
    Set<LogNode<W>> seen = Collections.newSetFromMap(new IdentityHashMap<>());
    Set<LogNode<W>> shared = Collections.newSetFromMap(new IdentityHashMap<>());
    ArrayDeque<LogNode<W>> stack = new ArrayDeque<>();
    stack.push(root);
    while (!stack.isEmpty()) {
      LogNode<W> node = stack.pop();
      if (node instanceof LogNode.Leaf<W>) {
        continue;
      }
      if (!seen.add(node)) {
        // Met before, so held by a second parent: its sub-tree has been walked already
        shared.add(node);
      } else if (node instanceof LogNode.Append<W> append) {
        stack.push(append.left());
      } else {
        LogNode.Join<W> join = (LogNode.Join<W>) node;
        stack.push(join.right());
        stack.push(join.left());
      }
    }
    return shared;
  }

  // ===== Terminal Operations =====

  /**
   * Returns a {@link Writer} containing both the fully-accumulated log and the computed value.
   *
   * <p>The log is the result of combining every entry appended since construction, evaluated lazily
   * and cached on the first call.
   *
   * @return a Writer whose {@code log()} is the full accumulated log
   */
  public Writer<W, A> run() {
    return new Writer<>(computeLog(), value);
  }

  /**
   * Returns only the computed value, discarding the log.
   *
   * @return the computed value
   */
  public A value() {
    return value;
  }

  /**
   * Returns only the accumulated log, discarding the value.
   *
   * <p>The entries are combined left to right, in groups the path's shape decides: a log that both
   * sides of a zip share may be combined on its own before the entries round it. An associative
   * monoid gives one answer however they are grouped. A sum of doubles is only nearly associative,
   * so two shapes of the same entries may round differently. Where large entries cancel out, one
   * shape may lose a small entry that the other keeps, and the answers may share no digits.
   *
   * @return the accumulated log
   */
  public W written() {
    return computeLog();
  }

  /**
   * Returns the Monoid used for combining logs.
   *
   * @return the log Monoid
   */
  public Monoid<W> monoid() {
    return monoid;
  }

  // ===== Composable implementation =====

  @Override
  public <B> WriterPath<W, B> map(Function<? super A, ? extends B> mapper) {
    Objects.requireNonNull(mapper, "mapper must not be null");
    B mapped = Objects.requireNonNull(mapper.apply(value), "mapper must not return null");
    // Share the same log node: map never touches the log.
    return new WriterPath<>(mapped, currentLogNode(), monoid);
  }

  @Override
  public WriterPath<W, A> peek(Consumer<? super A> consumer) {
    Objects.requireNonNull(consumer, "consumer must not be null");
    consumer.accept(value);
    return this;
  }

  // ===== Combinable implementation =====

  @Override
  public <B, C> WriterPath<W, C> zipWith(
      Combinable<? extends WriterPath<W, ?>, B> other,
      BiFunction<? super A, ? super B, ? extends C> combiner) {
    Objects.requireNonNull(other, "other must not be null");
    Objects.requireNonNull(combiner, "combiner must not be null");

    if (!(other instanceof WriterPath<?, ?> otherWriter)) {
      throw PathTypeMismatch.ZIP_WITH.exception(WriterPath.class, other);
    }

    @SuppressWarnings("unchecked")
    WriterPath<W, B> typedOther = (WriterPath<W, B>) otherWriter;

    C combinedValue =
        Objects.requireNonNull(
            combiner.apply(this.value, typedOther.value), "combiner must not return null");

    // Build a Join: left side before right side, O(1), no copying.
    LogNode<W> joined = new LogNode.Join<>(this.currentLogNode(), typedOther.currentLogNode());
    return new WriterPath<>(combinedValue, joined, monoid);
  }

  /**
   * Combines this path with two others using a ternary function.
   *
   * @param second the second path; must not be null
   * @param third the third path; must not be null
   * @param combiner the function to combine the values; must not be null, and must not return null
   * @param <B> the type of the second path's value
   * @param <C> the type of the third path's value
   * @param <D> the type of the combined result
   * @return a new path containing the combined result
   */
  public <B, C, D> WriterPath<W, D> zipWith3(
      WriterPath<W, B> second,
      WriterPath<W, C> third,
      Function3<? super A, ? super B, ? super C, ? extends D> combiner) {
    Objects.requireNonNull(second, "second must not be null");
    Objects.requireNonNull(third, "third must not be null");
    Objects.requireNonNull(combiner, "combiner must not be null");

    D combinedValue =
        Objects.requireNonNull(
            combiner.apply(this.value, second.value, third.value), "combiner must not return null");

    // Join all three in left-to-right order: Join(Join(first, second), third).
    LogNode<W> joined =
        new LogNode.Join<>(
            new LogNode.Join<>(this.currentLogNode(), second.currentLogNode()),
            third.currentLogNode());
    return new WriterPath<>(combinedValue, joined, monoid);
  }

  // ===== Chainable implementation =====

  /**
   * {@inheritDoc}
   *
   * <p>The mapper must return a {@code WriterPath} over the same log type {@code W}; another kind
   * of Path or log type does not compile.
   *
   * <p>Joins this path's log with the mapper result's log in O(1). When the result carries a single
   * log entry, an {@link LogNode.Append} node records the prior chain and the new raw value
   * directly, saving one object allocation. When the result carries a compound tree, a {@link
   * LogNode.Join} node records both sub-trees without copying either one.
   */
  @Override
  public <B> WriterPath<W, B> via(
      Function<? super A, ? extends Chainable<? extends WriterPath<W, ?>, B>> mapper) {
    Objects.requireNonNull(mapper, "mapper must not be null");

    Chainable<? extends WriterPath<W, ?>, B> result = mapper.apply(value);
    Objects.requireNonNull(result, "mapper must not return null");

    if (!(result instanceof WriterPath<?, ?> writerPath)) {
      throw PathTypeMismatch.VIA.exception(WriterPath.class, result);
    }

    @SuppressWarnings("unchecked")
    WriterPath<W, B> typedResult = (WriterPath<W, B>) writerPath;

    // When the inner path has a single entry, Append avoids allocating a wrapper Leaf.
    // For compound inner trees, Join records both sub-trees without copying.
    LogNode<W> joined = appendOrJoin(this.currentLogNode(), typedResult.logState);
    return new WriterPath<>(typedResult.value, joined, monoid);
  }

  @Override
  public <B> WriterPath<W, B> then(
      Supplier<? extends Chainable<? extends WriterPath<W, ?>, B>> supplier) {
    Objects.requireNonNull(supplier, "supplier must not be null");

    Chainable<? extends WriterPath<W, ?>, B> result = supplier.get();
    Objects.requireNonNull(result, "supplier must not return null");

    if (!(result instanceof WriterPath<?, ?> writerPath)) {
      throw PathTypeMismatch.THEN.exception(WriterPath.class, result);
    }

    @SuppressWarnings("unchecked")
    WriterPath<W, B> typedResult = (WriterPath<W, B>) writerPath;

    // Same structure as via(): Append for single-entry inner paths, Join otherwise.
    LogNode<W> joined = appendOrJoin(this.currentLogNode(), typedResult.logState);
    return new WriterPath<>(typedResult.value, joined, monoid);
  }

  // ===== Writer-Specific Operations =====

  /**
   * Transforms the log using the given function.
   *
   * <p>Note: The function must produce a value that is compatible with the existing Monoid. If you
   * need to change the Monoid, you should create a new WriterPath.
   *
   * @param f the function to transform the log; must not be null
   * @return a new WriterPath with the transformed log
   * @throws NullPointerException if f is null
   */
  public WriterPath<W, A> censor(Function<? super W, ? extends W> f) {
    Objects.requireNonNull(f, "f must not be null");
    W censored = f.apply(computeLog());
    Objects.requireNonNull(censored, "f must not return null");
    return new WriterPath<>(value, censored, monoid);
  }

  /**
   * Appends {@code log} to this path's log, and keeps its value.
   *
   * <p>The static {@link #tell(Object, Monoid)} starts a path with a log; this one adds to the log
   * of a path you have. It joins the logs with this path's {@link Monoid}, this path's log first,
   * so {@code path.tell(log)} gives the {@link Writer} that {@code path.via(a ->
   * WriterPath.tell(log, path.monoid()).map(_ -> a))} gives.
   *
   * <pre>{@code
   * WriterPath<List<String>, Integer> paid = WriterPath.writer(1, List.of("paid"), Monoids.list());
   *
   * paid.tell(List.of("shipped")).written(); // [paid, shipped]
   * paid.tell(List.of("shipped")).value();   // 1
   * }</pre>
   *
   * @param log the log to append; must not be null
   * @return a new WriterPath with the same value and the joined log
   * @throws NullPointerException if log is null
   * @since 0.6.0
   */
  public WriterPath<W, A> tell(W log) {
    Objects.requireNonNull(log, "log must not be null");
    // Append avoids allocating a separate Leaf for the new entry: one node instead of two.
    LogNode<W> appended = new LogNode.Append<>(this.currentLogNode(), log);
    return new WriterPath<>(value, appended, monoid);
  }

  /**
   * Pairs this path's value with its log, and leaves the log as it is.
   *
   * <p>This is {@link org.higherkindedj.hkt.MonadWriter#listen MonadWriter.listen} on a path: the
   * value becomes a {@link Pair} of the value and the log, and {@link #written()} gives the same
   * log as before. Steps chained after it go on adding to that log.
   *
   * <pre>{@code
   * WriterPath<List<String>, Integer> paid = WriterPath.writer(1, List.of("paid"), Monoids.list());
   *
   * paid.listen().value();   // Pair[first=1, second=[paid]]
   * paid.listen().written(); // [paid]
   *
   * // to read a part of the log, map the pair's second
   * paid.listen().map(p -> p.mapSecond(List::size)).value(); // Pair[first=1, second=1]
   * }</pre>
   *
   * @return a new WriterPath whose value pairs this path's value with its log
   * @since 0.6.0
   */
  public WriterPath<W, Pair<A, W>> listen() {
    W log = computeLog();
    // computeLog() has already evaluated and cached the log. currentLogNode() now returns a
    // fresh Leaf wrapping that cached value. The new path starts from that single Leaf so
    // subsequent operations append to it without re-evaluating the prior chain.
    return new WriterPath<>(Pair.of(value, log), currentLogNode(), monoid);
  }

  /**
   * Appends {@code additionalLog} to this path's log, as {@link #tell(Object) tell(log)} does.
   *
   * <p>Elsewhere, as in {@link org.higherkindedj.hkt.MonadWriter#listen MonadWriter.listen}, {@code
   * listen} reads the log and leaves it as it is, which {@link #listen()} does here.
   *
   * @param additionalLog the additional log to append; must not be null
   * @return a new WriterPath with the combined log
   * @throws NullPointerException if additionalLog is null
   * @deprecated since 0.6.0, scheduled for removal in 0.7.0. Use {@link #tell(Object) tell(log)},
   *     which appends the same log. The {@code MigrateDeprecationsTo0_7_0} recipe in {@code
   *     hkj-openrewrite} renames each call.
   */
  @Deprecated(since = "0.6.0", forRemoval = true)
  public WriterPath<W, A> listen(W additionalLog) {
    Objects.requireNonNull(additionalLog, "additionalLog must not be null");
    return tell(additionalLog);
  }

  // ===== Conversions =====

  /**
   * Converts to an IOPath, discarding the log.
   *
   * @return an IOPath that produces only the value
   */
  public IOPath<A> toIOPath() {
    return new IOPath<>(this::value);
  }

  /**
   * Converts to an IdPath, discarding the log.
   *
   * @return an IdPath containing only the value
   */
  public IdPath<A> toIdPath() {
    return new IdPath<>(Id.of(value()));
  }

  /**
   * Converts to a MaybePath, discarding the log.
   *
   * @return a MaybePath containing the value
   */
  public MaybePath<A> toMaybePath() {
    return new MaybePath<>(Maybe.just(value()));
  }

  /**
   * Converts to an EitherPath, discarding the log.
   *
   * @param <E> the error type
   * @return an EitherPath containing the value as Right
   */
  public <E> EitherPath<E, A> toEitherPath() {
    return new EitherPath<>(Either.right(value()));
  }

  // ===== Object methods =====

  @Override
  public boolean equals(@Nullable Object obj) {
    if (this == obj) return true;
    if (!(obj instanceof WriterPath<?, ?> other)) return false;
    return computeLog().equals(other.computeLog())
        && value.equals(other.value)
        && monoid.equals(other.monoid);
  }

  @Override
  public int hashCode() {
    return Objects.hash(computeLog(), value, monoid);
  }

  @Override
  public String toString() {
    W log = computeLog();
    String renderedLog =
        log instanceof Collection<?> c ? PathToString.elements(c) : String.valueOf(log);
    return "WriterPath(log=" + renderedLog + ", value=" + value + ")";
  }
}
