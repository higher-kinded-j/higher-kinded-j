// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.example.book.effect.production;

import static org.assertj.core.api.Assertions.as;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.higherkindedj.example.book.effect.production.ProductionBook.EMPTY;
import static org.higherkindedj.example.book.effect.production.ProductionBook.PAGE_SIZE;
import static org.higherkindedj.example.book.effect.production.ProductionBook.PLACED;
import static org.higherkindedj.example.book.effect.production.ProductionBook.countFrom;
import static org.higherkindedj.example.book.effect.production.ProductionBook.countLater;
import static org.higherkindedj.example.book.effect.production.ProductionBook.label;
import static org.higherkindedj.example.book.effect.production.ProductionBook.labelLater;
import static org.higherkindedj.example.book.effect.production.ProductionBook.labelTraced;
import static org.higherkindedj.example.book.effect.production.ProductionBook.order;
import static org.higherkindedj.example.book.effect.production.ProductionBook.orders;
import static org.higherkindedj.example.book.effect.production.ProductionBook.print;
import static org.higherkindedj.example.book.effect.production.ProductionBook.printQuote;
import static org.higherkindedj.example.book.effect.production.ProductionBook.quoteLater;
import static org.higherkindedj.hkt.assertions.EitherAssert.assertThatEither;

import java.io.IOException;
import java.io.InputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.UnaryOperator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.assertj.core.api.InstanceOfAssertFactories;
import org.higherkindedj.example.book.optics.cast.Order;
import org.higherkindedj.hkt.effect.CompletableFuturePath;
import org.higherkindedj.hkt.effect.IOPath;
import org.higherkindedj.hkt.effect.Path;
import org.higherkindedj.hkt.effect.TryPath;
import org.higherkindedj.hkt.effect.VStreamPath;
import org.higherkindedj.hkt.effect.VTaskPath;
import org.higherkindedj.hkt.either.Either;
import org.higherkindedj.hkt.vtask.VTaskExecutionException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Holds the traces the Production Readiness page prints, and what it says of deep chains. */
@DisplayName("Production readiness: traces, and chains that do and do not overflow")
class ProductionBookTest {

  private static final String LIBRARY = "org.higherkindedj.hkt.";
  private static final Pattern FRAME = Pattern.compile("\\tat (.*)");
  private static final Pattern MORE = Pattern.compile("\\t\\.\\.\\. (\\d+) more");
  private static final int DEEP = 100_000;

  @Test
  @DisplayName(
      "an eager Path's trace holds the step that threw and the method that built the chain")
  void eagerTraceIsThePages() throws IOException {
    Throwable thrown = catchThrowable(() -> label(orders(), EMPTY));

    assertThat(thrown).isInstanceOf(NoSuchElementException.class);
    assertGolden("effect-trace-eager.txt.golden", trace(thrown));
  }

  @Test
  @DisplayName("an IOPath's trace holds the step that threw and the run, and not the building")
  void deferredTraceIsThePages() throws IOException {
    IOPath<String> later = labelLater(orders(), EMPTY);

    Throwable thrown = catchThrowable(() -> print(later));

    assertThat(thrown).isInstanceOf(NoSuchElementException.class);
    assertThat(thrown.getStackTrace())
        .extracting(StackTraceElement::getMethodName)
        .contains("print")
        .noneMatch(method -> method.contains("labelLater"));
    assertGolden("effect-trace-deferred.txt.golden", trace(thrown));
  }

  @Test
  @DisplayName("a VTaskPath wraps a checked exception, and the step that threw is under Caused by")
  void wrappedTraceIsThePages() throws IOException {
    VTaskPath<BigDecimal> later = quoteLater(order(PLACED, List.of()));

    Throwable thrown = catchThrowable(() -> printQuote(later));

    assertThat(thrown)
        .isInstanceOf(VTaskExecutionException.class)
        .hasCauseInstanceOf(IOException.class);
    assertGolden("effect-trace-wrapped.txt.golden", trace(thrown));
  }

  @Test
  @DisplayName("a CompletableFuturePath wraps any exception, and the step is under Caused by")
  void aFuturePathWrapsAnyException() {
    CompletableFuturePath<String> label =
        Path.future(CompletableFuture.completedFuture(order(EMPTY, List.of())))
            .map(ProductionBook::firstItem);

    assertThatThrownBy(() -> label.run().join())
        .isInstanceOf(CompletionException.class)
        .cause()
        .isInstanceOf(NoSuchElementException.class)
        .extracting(Throwable::getStackTrace, as(InstanceOfAssertFactories.ARRAY))
        .anyMatch(frame -> frame.toString().contains("ProductionBook.firstItem"));
  }

  @Test
  @DisplayName("a timeout's trace names no step, and a clean-up's failure is under Suppressed")
  void tracesThatNameNoStep() {
    VTaskPath<BigDecimal> stalled =
        Path.<BigDecimal>vtask(
                () -> {
                  Thread.sleep(Duration.ofSeconds(30));
                  return BigDecimal.ZERO;
                })
            .withTimeout(Duration.ofMillis(20));
    assertThat(trace(catchThrowable(stalled::unsafeRun)))
        .contains("java.util.concurrent.TimeoutException")
        .doesNotContain("Thread.sleep");

    IOPath<String> cleanUpFails =
        labelLater(orders(), EMPTY)
            .guarantee(
                () -> {
                  throw new IllegalStateException("clean-up");
                });
    assertThat(catchThrowable(cleanUpFails::unsafeRun))
        .isInstanceOf(NoSuchElementException.class)
        .hasSuppressedException(new IllegalStateException("clean-up"));
  }

  @Test
  @DisplayName("a step on a future still running has the frame of whoever completed it")
  void aPendingFutureNamesItsCompleter() {
    CompletableFuture<Order> pending = new CompletableFuture<>();
    CompletableFuturePath<String> label = Path.future(pending).map(ProductionBook::firstItem);
    ProductionBookTest.complete(pending);

    assertThatThrownBy(label::join)
        .cause()
        .extracting(Throwable::getStackTrace, as(InstanceOfAssertFactories.ARRAY))
        .anyMatch(frame -> frame.toString().contains("ProductionBookTest.complete"));
  }

  private static void complete(CompletableFuture<Order> pending) {
    pending.complete(order(EMPTY, List.of()));
  }

  @Test
  @DisplayName("a step run on another thread has no frame of the caller's under it")
  void aParallelStepHasNoCallerFrame() {
    IOPath<String> both =
        labelLater(orders(), EMPTY).parZipWith(labelLater(orders(), PLACED), String::concat);

    Throwable thrown = catchThrowable(() -> print(both));

    assertThat(thrown).isInstanceOf(NoSuchElementException.class);
    assertThat(thrown.getStackTrace())
        .extracting(StackTraceElement::getMethodName)
        .contains("firstItem")
        .doesNotContain("print");

    Thread caller = Thread.currentThread();
    VTaskPath<Boolean> onCaller = Path.vtask(() -> Thread.currentThread() == caller);
    assertThat(onCaller.unsafeRun()).isTrue();
    assertThat(onCaller.zipWith(onCaller, Boolean::logicalOr).unsafeRun()).isFalse();
    assertThat(onCaller.runAsync().join()).isFalse();
  }

  @Test
  @DisplayName("peek reports the value that the next step throws on")
  void peekReportsTheValueBeforeTheFailure() {
    List<String> debug = new ArrayList<>();

    assertThatThrownBy(() -> labelTraced(orders(), EMPTY, debug::add))
        .isInstanceOf(NoSuchElementException.class);
    assertThat(debug).containsExactly("found " + EMPTY + ", lines: 0");
    assertThatEither(labelTraced(orders(), PLACED, debug::add).run()).hasRight("LAMP");
  }

  @Test
  @DisplayName("a long chain runs on the service's Paths, whichever of these steps it is made of")
  void aLongChainDoesNotOverflow() {
    assertThat(chain(Path.<String, Integer>right(0), p -> p.via(n -> Path.right(n + 1))).run())
        .isEqualTo(Either.right(DEEP));
    assertThat(chain(Path.<String, Integer>right(0), p -> p.map(n -> n + 1).recover(e -> 0)).run())
        .isEqualTo(Either.right(DEEP));
    assertThat(chain(Path.ioPure(0), p -> p.via(n -> Path.ioPure(n + 1))).unsafeRun())
        .isEqualTo(DEEP);
    assertThat(chain(Path.ioPure(0), p -> p.map(n -> n + 1).handleError(e -> 0)).unsafeRun())
        .isEqualTo(DEEP);
    assertThat(chain(Path.vtaskPure(0), p -> p.via(n -> Path.vtaskPure(n + 1))).unsafeRun())
        .isEqualTo(DEEP);
    assertThat(chain(Path.vtaskPure(0), p -> p.map(n -> n + 1).handleError(e -> 0)).unsafeRun())
        .isEqualTo(DEEP);
    assertThatEither(
            chain(Path.<String, Integer>vresultRight(0), p -> p.via(n -> Path.vresultRight(n + 1)))
                .toEitherPath()
                .run())
        .hasRight(DEEP);
    assertThatEither(
            chain(Path.<String, Integer>vresultRight(0), p -> p.map(n -> n + 1).recover(e -> 0))
                .toEitherPath()
                .run())
        .hasRight(DEEP);
    assertThat(
            chain(Path.vstreamOf(0), p -> p.via(n -> Path.vstreamOf(n + 1))).toList().unsafeRun())
        .containsExactly(DEEP);
    assertThat(chain(Path.vstreamOf(0), p -> p.map(n -> n + 1)).toList().unsafeRun())
        .containsExactly(DEEP);
  }

  @Test
  @DisplayName("the chains the page says do overflow still do")
  void theseLongChainsOverflow() {
    IOPath<Integer> guarded = chain(Path.ioPure(0), p -> p.guarantee(() -> {}));
    VTaskPath<Integer> guardedTask = chain(Path.vtaskPure(0), p -> p.guarantee(() -> {}));
    VStreamPath<Integer> pulled =
        chain(Path.vstreamOf(0), p -> p.via(n -> Path.vstreamOf(n + 1)).map(n -> n));

    assertThatThrownBy(guarded::unsafeRun).isInstanceOf(StackOverflowError.class);
    assertThatThrownBy(guardedTask::unsafeRun).isInstanceOf(StackOverflowError.class);
    assertThatThrownBy(() -> pulled.toList().unsafeRun()).isInstanceOf(StackOverflowError.class);
    assertThatThrownBy(
            () ->
                chain(Path.stream(Stream.of(0)), p -> p.via(n -> Path.stream(Stream.of(n + 1))))
                    .run()
                    .toList())
        .isInstanceOf(StackOverflowError.class);
    assertThatThrownBy(
            () -> chain(Path.stream(Stream.of(0)), p -> p.map(n -> n + 1)).run().toList())
        .isInstanceOf(StackOverflowError.class);
  }

  @Test
  @DisplayName("a method that calls itself inside via overflows when eager, and not when deferred")
  void onlyTheDeferredCountSurvives() {
    assertThatEither(countFrom(3).run()).hasRight(3 * PAGE_SIZE);
    assertThatEither(countLater(3).toEitherPath().run()).hasRight(3 * PAGE_SIZE);

    // ANCHOR: overflow
    assertThatThrownBy(() -> countFrom(100_000)).isInstanceOf(StackOverflowError.class);

    assertThatEither(countLater(100_000).toEitherPath().run()).hasRight(5_000_000);
    // ANCHOR_END: overflow
  }

  @Test
  @DisplayName(
      "the same recursion on a TryPath overflows, and on an IOPath or a VTaskPath does not")
  void recursionOnTheOtherServicePaths() {
    assertThatThrownBy(() -> countTry(DEEP)).isInstanceOf(StackOverflowError.class);
    assertThat(countIo(DEEP).unsafeRun()).isEqualTo(DEEP);
    assertThat(countTask(DEEP).unsafeRun()).isEqualTo(DEEP);
  }

  private static TryPath<Integer> countTry(int left) {
    return left == 0
        ? Path.success(0)
        : Path.success(1).via(n -> countTry(left - 1).map(rest -> n + rest));
  }

  private static IOPath<Integer> countIo(int left) {
    return left == 0
        ? Path.ioPure(0)
        : Path.io(() -> 1).via(n -> countIo(left - 1).map(rest -> n + rest));
  }

  private static VTaskPath<Integer> countTask(int left) {
    return left == 0
        ? Path.vtaskPure(0)
        : Path.vtask(() -> 1).via(n -> countTask(left - 1).map(rest -> n + rest));
  }

  /** {@code step} added to {@code path} {@value #DEEP} times. */
  private static <P> P chain(P path, UnaryOperator<P> step) {
    P chained = path;
    for (int i = 0; i < DEEP; i++) {
      chained = step.apply(chained);
    }
    return chained;
  }

  /**
   * What {@code printStackTrace} prints, as the page shows it: down to the example's last frame,
   * without line numbers, with the example's frames marked and its package shown as {@code
   * com.example.orders}, and with a run of more than two library frames cut to its last, which is
   * the method the example called. Java's own {@code ... n more} loses the test's frames.
   */
  private static String trace(Throwable thrown) {
    StringWriter printed = new StringWriter();
    thrown.printStackTrace(new PrintWriter(printed, true));
    StringBuilder out = new StringBuilder();
    List<String> library = new ArrayList<>();
    int below = 0; // the frames of the test and what runs it
    boolean cut = false;
    for (String line : printed.toString().lines().toList()) {
      Matcher frame = FRAME.matcher(line);
      Matcher more = MORE.matcher(line);
      if (frame.matches()) {
        String called = frame.group(1).replaceFirst(":\\d+\\)$", ")");
        cut |= line.contains(ProductionBookTest.class.getName());
        if (cut) {
          below++;
        } else if (line.contains(LIBRARY)) {
          library.add(called);
        } else {
          flush(library, out);
          out.append(ours(called)).append('\n');
        }
        continue;
      }
      flush(library, out);
      cut = false;
      out.append(
              more.matches()
                  ? "    ... %d more".formatted(Integer.parseInt(more.group(1)) - below)
                  : line)
          .append('\n');
    }
    flush(library, out);
    return out.toString();
  }

  private static String ours(String frame) {
    String example = ProductionBook.class.getName();
    return frame.startsWith(example)
        ? "  > at com.example.orders.ProductionBook" + frame.substring(example.length())
        : "    at " + frame;
  }

  private static void flush(List<String> library, StringBuilder out) {
    if (library.size() > 2) {
      out.append("    (library frames)\n");
      library.subList(0, library.size() - 1).clear();
    }
    library.forEach(frame -> out.append("    at ").append(frame).append('\n'));
    library.clear();
  }

  private static void assertGolden(String name, String actual) throws IOException {
    try (InputStream in = ProductionBookTest.class.getResourceAsStream("/golden/" + name)) {
      assertThat(in).as("the golden file %s", name).isNotNull();
      String golden = new String(in.readAllBytes(), StandardCharsets.UTF_8).replace("\r\n", "\n");
      assertThat(actual).as("replace golden/%s with:%n%s", name, actual).isEqualTo(golden);
    }
  }
}
