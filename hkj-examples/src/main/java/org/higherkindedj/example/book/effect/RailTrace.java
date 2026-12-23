// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.example.book.effect;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Pattern;
import org.higherkindedj.hkt.effect.EitherPath;
import org.higherkindedj.hkt.effect.Path;
import org.higherkindedj.hkt.effect.VResultPath;
import org.higherkindedj.hkt.either.Either;
import org.higherkindedj.hkt.vtask.VTask;

/**
 * Draws the railway a chain of steps ran on: one line for each named step, saying which track the
 * value left the step on, or that the step was skipped because an earlier one had failed.
 *
 * <p>Name each step as the chain is built, then draw the trace once the chain has run:
 *
 * <pre>{@code
 * RailTrace trace = RailTrace.start();
 * trace.observe("find", find(id))
 *     .via(trace.step("charge", this::charge))
 *     .via(trace.step("save", this::save));
 * System.out.print(trace.text());
 * }</pre>
 *
 * <p>A step is named when the chain is built and marked when it runs, so a step the chain never
 * reaches is drawn as skipped. A chain that reaches its later steps only when it runs, as a {@code
 * ForPath} comprehension does, names them ahead with {@link #expecting(String...)}. A step that
 * throws, or that an interrupt stops, is drawn as having thrown, with the exception's type. On a
 * {@link VResultPath}, which runs later, draw the trace after the path has run. A trace draws one
 * run: a mark stays until its step is marked again, so start a new trace, and build the chain
 * again, for a second run. A trace may be marked from more than one thread.
 *
 * <p>A trace follows an {@link EitherPath} and a {@link VResultPath}; convert another Path to one
 * of them before observing it. A mark records what the observed path gave, so an operator added
 * after the observation is not seen: to draw a time limit's {@code Left}, observe the path that
 * {@code withTimeout} returns.
 */
public final class RailTrace {

  /** The widest line a trace draws: the width a railway may take on a page. */
  public static final int MAX_WIDTH = 44;

  private static final Pattern LINE_BREAK = Pattern.compile("\\R");

  private static final String SUCCESS_TRACK = "══●";
  private static final String FAILURE_TRACK = "──●";
  private static final String SKIPPED_TRACK = "── ";

  private enum Track {
    SUCCESS("hkj-rail-ok"),
    FAILURE("hkj-rail-err"),
    THREW("hkj-rail-err"),
    SKIPPED("hkj-rail-err");

    private final String cssClass;

    Track(String cssClass) {
      this.cssClass = cssClass;
    }
  }

  private record Mark(Track track, String drawing) {}

  private static final Mark SKIPPED = new Mark(Track.SKIPPED, SKIPPED_TRACK + " skipped");

  private final Map<String, Mark> marks = new LinkedHashMap<>();
  private final Set<String> expected = new HashSet<>();

  private RailTrace() {}

  /** A trace with no steps yet. */
  public static RailTrace start() {
    return new RailTrace();
  }

  /**
   * Names, in order, the steps a chain may take. A chain that names its own steps as it is built
   * needs no such list. One whose later steps are reached only when it runs does, since a step the
   * run never reaches would otherwise go unnamed, and so undrawn.
   *
   * <p>A name given here must be the one the step is later observed under. A name no step takes is
   * drawn as skipped, since the trace cannot tell a misspelt step from one the run never reached.
   */
  public synchronized RailTrace expecting(String... steps) {
    for (String step : steps) {
      if (expected.contains(step)) {
        throw new IllegalArgumentException("the trace already expects a step named " + step);
      }
      name(step);
      expected.add(step);
    }
    return this;
  }

  /** Names a path in the chain, and marks the track it is on. */
  public <E, A> EitherPath<E, A> observe(String step, EitherPath<E, A> path) {
    name(step);
    return path.peek(value -> succeeded(step, value)).peekLeft(error -> failed(step, error));
  }

  /** Names a path in the chain, and marks the track it is on when it runs. */
  public <E, A> VResultPath<E, A> observe(String step, VResultPath<E, A> path) {
    name(step);
    return marked(step, path);
  }

  /** Names a step for {@code via}, and marks the track the value leaves it on. */
  public <E, A, B> Function<A, EitherPath<E, B>> step(
      String step, Function<? super A, EitherPath<E, B>> next) {
    name(step);
    return value ->
        applied(step, next, value)
            .peek(given -> succeeded(step, given))
            .peekLeft(error -> failed(step, error));
  }

  /** Names a step for a {@link VResultPath}'s {@code via}, and marks it when the path runs. */
  public <E, A, B> Function<A, VResultPath<E, B>> stepWhenRun(
      String step, Function<? super A, VResultPath<E, B>> next) {
    name(step);
    return value -> marked(step, applied(step, next, value));
  }

  /** The path a step's function gives, marking the step if the function itself throws. */
  private <A, P> P applied(String step, Function<? super A, P> next, A value) {
    try {
      return next.apply(value);
    } catch (RuntimeException | Error thrown) {
      threw(step, thrown);
      throw thrown;
    }
  }

  /**
   * Marks a path when it runs. {@code VTask.recoverWith} never sees an interrupt, so the task is
   * run here, and whatever it throws is marked and thrown on as it is.
   */
  private <E, A> VResultPath<E, A> marked(String step, VResultPath<E, A> path) {
    VTask<Either<E, A>> task =
        path.peek(value -> succeeded(step, value)).peekLeft(error -> failed(step, error)).run();
    return Path.vresult(
        () -> {
          try {
            return task.execute();
          } catch (Throwable thrown) {
            threw(step, thrown);
            throw thrown;
          }
        });
  }

  /** The trace as a program prints it, one line for each step in the order the steps were named. */
  public synchronized String text() {
    StringBuilder text = new StringBuilder();
    for (String line : lines()) {
      text.append(line).append('\n');
    }
    return text.toString();
  }

  /**
   * The trace for a page: the same lines, each track in a {@code span} that takes the theme's
   * colour for it. It goes inside a {@code <pre class="hkj-railway-diagram" role="img">}.
   */
  public synchronized String html() {
    lines();
    StringBuilder html = new StringBuilder();
    int width = stepWidth();
    for (Map.Entry<String, Mark> entry : marks.entrySet()) {
      Mark mark = entry.getValue();
      html.append(escape(pad(entry.getKey(), width)))
          .append("<span class=\"")
          .append(mark.track().cssClass)
          .append("\">")
          .append(escape(mark.drawing()))
          .append("</span>\n");
    }
    return html.toString();
  }

  private List<String> lines() {
    int width = stepWidth();
    List<String> lines = new ArrayList<>();
    for (Map.Entry<String, Mark> entry : marks.entrySet()) {
      String line = pad(entry.getKey(), width) + entry.getValue().drawing();
      if (line.length() > MAX_WIDTH) {
        throw new IllegalStateException(
            "a railway line is at most "
                + MAX_WIDTH
                + " columns, and this one is "
                + line.length()
                + ": "
                + line);
      }
      lines.add(line);
    }
    return lines;
  }

  private int stepWidth() {
    return marks.keySet().stream().mapToInt(String::length).max().orElse(0) + 2;
  }

  private synchronized void name(String step) {
    if (step.isBlank()) {
      throw new IllegalArgumentException("a step needs a name");
    }
    if (LINE_BREAK.matcher(step).find()) {
      throw new IllegalArgumentException("a step's name is one line, as its drawing is");
    }
    if (expected.remove(step)) {
      return;
    }
    if (marks.putIfAbsent(step, SKIPPED) != null) {
      throw new IllegalArgumentException("the trace already has a step named " + step);
    }
  }

  private void succeeded(String step, Object value) {
    mark(step, new Mark(Track.SUCCESS, SUCCESS_TRACK + " Right(" + nameOf(value) + ")"));
  }

  private void failed(String step, Object error) {
    mark(step, new Mark(Track.FAILURE, FAILURE_TRACK + " Left(" + nameOf(error) + ")"));
  }

  private void threw(String step, Throwable thrown) {
    mark(step, new Mark(Track.THREW, FAILURE_TRACK + " threw " + nameOf(thrown)));
  }

  private synchronized void mark(String step, Mark mark) {
    marks.put(step, mark);
  }

  /**
   * A value is drawn as its type's name, so a line stays short and says the same on every run. A
   * collection is drawn as the interface a reader knows it by, and a type with no name of its own,
   * such as a lambda's, as {@code value}.
   */
  private static String nameOf(Object value) {
    return switch (value) {
      case List<?> _ -> "List";
      case Set<?> _ -> "Set";
      case Map<?, ?> _ -> "Map";
      default -> {
        String name = value.getClass().getSimpleName();
        yield name.isEmpty() || value.getClass().isHidden() ? "value" : name;
      }
    };
  }

  private static String pad(String step, int width) {
    return step + " ".repeat(width - step.length());
  }

  private static String escape(String text) {
    return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
  }
}
