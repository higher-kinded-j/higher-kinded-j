// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.vstream;

import static org.assertj.core.api.Assertions.*;
import static org.higherkindedj.hkt.assertions.VStreamAssert.assertThatVStream;

import java.io.IOException;
import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;
import org.higherkindedj.hkt.nonemptylist.NonEmptyList;
import org.higherkindedj.hkt.trymonad.Try;
import org.higherkindedj.hkt.vstream.VStream.Step;
import org.higherkindedj.hkt.vstream.Windowed.Late;
import org.higherkindedj.hkt.vstream.Windowed.Window;
import org.higherkindedj.hkt.vtask.VTask;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/** Every time here comes from the elements, so no test sleeps or reads a clock. */
@DisplayName("VStream.windowByTime")
class VStreamWindowByTimeTest {

  private static final Duration FIVE_SECONDS = Duration.ofSeconds(5);
  private static final Watermark HALF_A_SECOND = Watermark.boundedLateness(Duration.ofMillis(500));
  private static final Watermark IN_ORDER = Watermark.boundedLateness(Duration.ZERO);
  // The longest a Duration can be, so no window closes before the stream ends
  private static final Watermark NEVER_LATE =
      Watermark.boundedLateness(Duration.ofSeconds(Long.MAX_VALUE));

  /** An element that happened a number of milliseconds after 1970 began. */
  private record Reading(Instant at) {
    @Override
    public String toString() {
      return "@" + at.toEpochMilli();
    }
  }

  private static Reading at(long millis) {
    return new Reading(Instant.ofEpochMilli(millis));
  }

  private static VStream<Reading> readings(long... millis) {
    return VStream.fromList(
        IntStream.range(0, millis.length).mapToObj(i -> at(millis[i])).toList());
  }

  private static Window<Reading> window(long start, long end, long... millis) {
    List<Reading> elements = readings(millis).toList().run();
    return new Window<>(
        Instant.ofEpochMilli(start),
        Instant.ofEpochMilli(end),
        NonEmptyList.of(elements.getFirst(), elements.subList(1, elements.size())));
  }

  private static Late<Reading> late(long start, long end, long millis) {
    return new Late<>(Instant.ofEpochMilli(start), Instant.ofEpochMilli(end), at(millis));
  }

  private static VStream<Windowed<Reading>> fiveSeconds(
      VStream<Reading> source, Watermark watermark) {
    return source.windowByTime(FIVE_SECONDS, Reading::at, watermark);
  }

  /** What a stream gave before it failed, and what it failed with. */
  private record Outcome<A>(List<A> given, Throwable failure) {}

  private static <A> Outcome<A> failing(VStream<A> stream) {
    List<A> given = new ArrayList<>();
    Try<?> result = stream.forEach(given::add).runSafe();
    assertThat(result).isInstanceOf(Try.Failure.class);
    return new Outcome<>(given, ((Try.Failure<?>) result).cause());
  }

  @AfterEach
  void clearInterruptStatus() {
    Thread.interrupted();
  }

  @Nested
  @DisplayName("Which window an element is in")
  class Membership {

    @Test
    @DisplayName("is decided by its own time, not by when it arrives")
    void byItsOwnTime() {
      // 4950 arrives after 5200, which is in the next window
      assertThatVStream(fiveSeconds(readings(100, 4900, 5200, 4950, 5600, 11000), HALF_A_SECOND))
          .producesElements(
              window(0, 5000, 100, 4900, 4950),
              window(5000, 10000, 5200, 5600),
              window(10000, 15000, 11000));
    }

    @Test
    @DisplayName("includes the window's start and not its end")
    void boundaries() {
      assertThatVStream(fiveSeconds(readings(0, 4999, 5000, 9999, 10000), HALF_A_SECOND))
          .producesElements(
              window(0, 5000, 0, 4999),
              window(5000, 10000, 5000, 9999),
              window(10000, 15000, 10000));
    }

    @Test
    @DisplayName("is exact to the nanosecond")
    void nanoseconds() {
      Reading last = new Reading(Instant.ofEpochSecond(4, 999_999_999));
      Reading first = new Reading(Instant.ofEpochSecond(5));

      assertThatVStream(fiveSeconds(VStream.of(last, first), IN_ORDER))
          .producesElements(
              new Window<>(Instant.EPOCH, Instant.ofEpochSecond(5), NonEmptyList.of(last)),
              new Window<>(
                  Instant.ofEpochSecond(5), Instant.ofEpochSecond(10), NonEmptyList.of(first)));
    }

    @Test
    @DisplayName("before 1970 starts at or before it, as after 1970")
    void before1970() {
      assertThatVStream(fiveSeconds(readings(-5001, -5000, -1, 0), HALF_A_SECOND))
          .producesElements(
              window(-10000, -5000, -5001), window(-5000, 0, -5000, -1), window(0, 5000, 0));
    }

    @Test
    @DisplayName("counts from 1970 for a size that does not divide a second, a minute or a day")
    void unevenSize() {
      assertThatVStream(
              readings(-1, 0, 1499, 1500, 4600)
                  .windowByTime(Duration.ofMillis(1500), Reading::at, HALF_A_SECOND))
          .producesElements(
              window(-1500, 0, -1),
              window(0, 1500, 0, 1499),
              window(1500, 3000, 1500),
              window(4500, 6000, 4600));
    }

    @Test
    @DisplayName("of one day starts at midnight UTC")
    void days() {
      Reading reading = new Reading(Instant.parse("2026-03-29T23:59:59.999Z"));

      assertThatVStream(
              VStream.of(reading).windowByTime(Duration.ofDays(1), Reading::at, HALF_A_SECOND))
          .producesElements(
              new Window<>(
                  Instant.parse("2026-03-29T00:00:00Z"),
                  Instant.parse("2026-03-30T00:00:00Z"),
                  NonEmptyList.of(reading)));
    }

    @Test
    @DisplayName("is right for a time too far from 1970 to count in nanoseconds")
    void farFrom1970() {
      Reading past = new Reading(Instant.parse("0001-01-01T00:00:07Z"));
      Reading future = new Reading(Instant.parse("9999-12-31T23:59:59Z"));

      assertThatVStream(fiveSeconds(VStream.of(past, future), HALF_A_SECOND))
          .producesElements(
              new Window<>(
                  Instant.parse("0001-01-01T00:00:05Z"),
                  Instant.parse("0001-01-01T00:00:10Z"),
                  NonEmptyList.of(past)),
              new Window<>(
                  Instant.parse("9999-12-31T23:59:55Z"),
                  Instant.parse("+10000-01-01T00:00:00Z"),
                  NonEmptyList.of(future)));
    }

    @Test
    @DisplayName("is right when a long cannot count the windows between it and 1970")
    void moreWindowsThanALongCounts() {
      Duration threeNanos = Duration.ofNanos(3);
      Instant past = Instant.ofEpochSecond(-40_000_000_000L);
      Instant future = Instant.ofEpochSecond(40_000_000_000L);

      // 4 * 10^19 nanoseconds is one more than a multiple of three
      assertThatVStream(
              VStream.of(new Reading(past), new Reading(future))
                  .windowByTime(threeNanos, Reading::at, IN_ORDER))
          .producesElements(
              new Window<>(
                  past.minusNanos(2), past.plusNanos(1), NonEmptyList.of(new Reading(past))),
              new Window<>(
                  future.minusNanos(1), future.plusNanos(2), NonEmptyList.of(new Reading(future))));
    }

    @Test
    @DisplayName("holds its elements in the order they arrived")
    void arrivalOrder() {
      assertThatVStream(fiveSeconds(readings(300, 100, 200), HALF_A_SECOND))
          .producesElements(window(0, 5000, 300, 100, 200));
    }
  }

  @Nested
  @DisplayName("A window is given")
  class Closing {

    @Test
    @DisplayName("when the watermark reaches its end, and not before")
    void atTheWatermark() {
      AtomicInteger read = new AtomicInteger();

      Windowed<Reading> first =
          fiveSeconds(
                  readings(100, 5499, 5500, 5600).peek(_ -> read.incrementAndGet()), HALF_A_SECOND)
              .headOption()
              .run()
              .orElseThrow();

      assertThat(first).isEqualTo(window(0, 5000, 100));
      assertThat(read).as("elements read to close it").hasValue(3);
    }

    @Test
    @DisplayName("at the first element from its end on, with no lateness")
    void withNoLateness() {
      assertThatVStream(fiveSeconds(readings(100, 4999, 5000, 4998), IN_ORDER))
          .producesElements(
              window(0, 5000, 100, 4999), late(0, 5000, 4998), window(5000, 10000, 5000));
    }

    @Test
    @DisplayName("oldest first, when one element closes several")
    void severalAtOnce() {
      assertThatVStream(
              fiveSeconds(
                  readings(11000, 1000, 6000, 2000, 40000),
                  Watermark.boundedLateness(Duration.ofSeconds(20))))
          .producesElements(
              window(0, 5000, 1000, 2000),
              window(5000, 10000, 6000),
              window(10000, 15000, 11000),
              window(40000, 45000, 40000));
    }

    @Test
    @DisplayName("while a later one stays open, whose elements it still takes")
    void laterOnesStayOpen() {
      assertThatVStream(
              fiveSeconds(
                  readings(1000, 6000, 11000, 15000, 7000, 12000),
                  Watermark.boundedLateness(Duration.ofSeconds(10))))
          .producesElements(
              window(0, 5000, 1000),
              window(5000, 10000, 6000, 7000),
              window(10000, 15000, 11000, 12000),
              window(15000, 20000, 15000));
    }

    @Test
    @DisplayName("only if it holds an element")
    void emptyWindowsAreNotGiven() {
      assertThatVStream(fiveSeconds(readings(1000, 61000), HALF_A_SECOND))
          .producesElements(window(0, 5000, 1000), window(60000, 65000, 61000));
      assertThatVStream(fiveSeconds(VStream.empty(), HALF_A_SECOND)).isEmpty();
    }

    @Test
    @DisplayName("in time order at the end of the stream, however long the lateness")
    void atTheEnd() {
      assertThatVStream(fiveSeconds(readings(11000, 1000, 6000), NEVER_LATE))
          .producesElements(
              window(0, 5000, 1000), window(5000, 10000, 6000), window(10000, 15000, 11000));
    }

    @Test
    @DisplayName("after the elements before it only, so an endless stream gives windows")
    void endlessStream() {
      assertThatVStream(
              VStream.iterate(0L, millis -> millis + 2500)
                  .map(VStreamWindowByTimeTest::at)
                  .windowByTime(FIVE_SECONDS, Reading::at, HALF_A_SECOND)
                  .take(2))
          .producesElements(window(0, 5000, 0, 2500), window(5000, 10000, 5000, 7500));
    }

    @Test
    @DisplayName("however many are open, in order or out of it")
    void manyOpenWindows() {
      int windows = 5_000;
      VStream<Reading> newestFirst =
          VStream.range(0, windows).map(n -> at((windows - 1L - n) * 5000));

      assertThat(fiveSeconds(newestFirst, NEVER_LATE).map(Windowed::start).toList().run())
          .hasSize(windows)
          .isSorted();
      assertThat(
              fiveSeconds(VStream.range(0, 100_000).map(n -> at(n * 5000L)), NEVER_LATE)
                  .count()
                  .run())
          .isEqualTo(100_000);
    }
  }

  @Nested
  @DisplayName("An element after its window has closed")
  class LateElements {

    @Test
    @DisplayName("is given as late, in its place, with the window it belongs to")
    void inItsPlace() {
      assertThatVStream(fiveSeconds(readings(100, 5600, 4990, 11000, 5900), HALF_A_SECOND))
          .producesElements(
              window(0, 5000, 100),
              late(0, 5000, 4990),
              window(5000, 10000, 5600),
              late(5000, 10000, 5900),
              window(10000, 15000, 11000));
    }

    @Test
    @DisplayName("is late too when no element arrived for that window in time")
    void forAWindowNeverGiven() {
      assertThatVStream(fiveSeconds(readings(11000, 1000), HALF_A_SECOND))
          .producesElements(late(0, 5000, 1000), window(10000, 15000, 11000));
    }

    @Test
    @DisplayName("is not late while its window is open, however far behind the watermark")
    void behindTheWatermarkInAnOpenWindow() {
      // The watermark is at 9900, and the window from 5000 closes at 10000
      assertThatVStream(fiveSeconds(readings(10400, 5000), HALF_A_SECOND))
          .producesElements(window(5000, 10000, 5000), window(10000, 15000, 10400));
    }

    @Test
    @DisplayName("comes after one far ahead of the rest, which moves the watermark there")
    void afterOneFarAhead() {
      assertThatVStream(fiveSeconds(readings(1000, 3_600_000, 2000, 6000), HALF_A_SECOND))
          .producesElements(
              window(0, 5000, 1000),
              late(0, 5000, 2000),
              late(5000, 10000, 6000),
              window(3_600_000, 3_605_000, 3_600_000));
    }

    @Test
    @DisplayName("is late still after one out of order, which does not move the watermark back")
    void afterOneOutOfOrder() {
      // 5600 closes the first window, and 5000 comes after it, 600 earlier
      assertThatVStream(fiveSeconds(readings(100, 5600, 5000, 4990), HALF_A_SECOND))
          .producesElements(
              window(0, 5000, 100), late(0, 5000, 4990), window(5000, 10000, 5600, 5000));
    }
  }

  @Nested
  @DisplayName("A held tail")
  class HeldTails {

    /** A run of a stream: its tails, from the head on, and what the step from each one gave. */
    private record Run<A>(List<VStream<A>> tails, List<String> steps) {}

    private static <A> Run<A> run(VStream<A> stream) {
      List<VStream<A>> tails = new ArrayList<>();
      List<String> steps = new ArrayList<>();
      VStream<A> current = stream;
      while (true) {
        tails.add(current);
        Step<A> step = current.pull().run();
        steps.add(given(step));
        switch (step) {
          case Step.Emit<A> e -> current = e.tail();
          case Step.Skip<A> s -> current = s.tail();
          case Step.Fail<A> failed -> current = failed.tail();
          case Step.Done<A> _ -> {
            return new Run<>(tails, steps);
          }
        }
      }
    }

    /** What a step gives, without its tail, which is a new stream at each pull. */
    private static String given(Step<?> step) {
      return switch (step) {
        case Step.Emit<?> e -> "Emit " + e.value();
        case Step.Skip<?> _ -> "Skip";
        case Step.Fail<?> failed -> "Fail " + failed.error();
        case Step.Done<?> _ -> "Done";
      };
    }

    @Test
    @DisplayName("gives the steps of the run it came from, each time it is read on from")
    void sameStepEachTime() {
      VStream<Windowed<Reading>> windows =
          fiveSeconds(
              readings(100, 5200, 4950, 6000, 4990, 21000, 5900, 21001)
                  .filter(reading -> reading.at().toEpochMilli() != 6000)
                  .mapTask(
                      reading ->
                          reading.equals(at(5900))
                              ? VTask.fail(new IllegalStateException("lost"))
                              : VTask.succeed(reading)),
              HALF_A_SECOND);

      Run<Windowed<Reading>> first = run(windows);

      assertThat(first.tails()).hasSizeGreaterThan(8);
      for (int i = 0; i < first.tails().size(); i++) {
        // Later runs would agree with each other on state the first had changed, so not with those
        List<String> rest = first.steps().subList(i, first.steps().size());
        assertThat(run(first.tails().get(i)).steps()).isEqualTo(rest);
        assertThat(run(first.tails().get(i)).steps()).isEqualTo(rest);
      }
    }

    @Test
    @DisplayName("can be read on from by two runs in turn, each with its own windows")
    void interleavedRuns() {
      VStream<Windowed<Reading>> tail =
          ((Step.Skip<Windowed<Reading>>)
                  fiveSeconds(readings(100, 200, 300), HALF_A_SECOND).pull().run())
              .tail();
      VStream<Windowed<Reading>> one = ((Step.Skip<Windowed<Reading>>) tail.pull().run()).tail();
      VStream<Windowed<Reading>> other = ((Step.Skip<Windowed<Reading>>) tail.pull().run()).tail();

      assertThatVStream(one).producesElements(window(0, 5000, 100, 200, 300));
      assertThatVStream(other).producesElements(window(0, 5000, 100, 200, 300));
    }
  }

  @Nested
  @DisplayName("A failure")
  class Failures {

    private static VStream<Reading> lostAt(long millis, VStream<Reading> source) {
      return source.mapTask(
          reading ->
              reading.equals(at(millis))
                  ? VTask.fail(new IOException("lost " + reading))
                  : VTask.succeed(reading));
    }

    @Test
    @DisplayName("of an element passes on in its place, and keeps the windows open")
    void ofAnElement() {
      Late<Reading> standIn = late(0, 5000, -1);

      assertThatVStream(
              fiveSeconds(lostAt(200, readings(100, 200, 300, 6000)), HALF_A_SECOND)
                  .recover(_ -> standIn))
          .producesElements(standIn, window(0, 5000, 100, 300), window(5000, 10000, 6000));
    }

    @Test
    @DisplayName("of an element can be recovered from with every open window kept")
    void ofAnElementRecovered() {
      VStream<Reading> source = lostAt(200, readings(100, 200, 300, 6000));

      assertThatVStream(
              fiveSeconds(source, HALF_A_SECOND)
                  .map(windowed -> windowed.start().toString())
                  .recover(Throwable::getMessage))
          .producesElements("lost @200", "1970-01-01T00:00:00Z", "1970-01-01T00:00:05Z");
      assertThatVStream(fiveSeconds(source.recoverWith(_ -> readings(400, 7000)), HALF_A_SECOND))
          .producesElements(window(0, 5000, 100, 400), window(5000, 10000, 7000));
    }

    @Test
    @DisplayName("of an element loses the open windows to a recoverWith after them")
    void ofAnElementReplaced() {
      assertThatVStream(
              fiveSeconds(lostAt(200, readings(100, 200, 300)), HALF_A_SECOND)
                  .recoverWith(_ -> VStream.empty()))
          .producesElements();
    }

    @Test
    @DisplayName("of an element, not recovered, ends the run without the open windows")
    void ofAnElementNotRecovered() {
      Outcome<Windowed<Reading>> outcome =
          failing(fiveSeconds(lostAt(200, readings(100, 200, 300)), HALF_A_SECOND));

      assertThat(outcome.given()).isEmpty();
      assertThat(outcome.failure()).isInstanceOf(IOException.class);
    }

    @Test
    @DisplayName("of an element does not move the watermark, since it has no time")
    void ofAnElementFarAhead() {
      assertThatVStream(
              fiveSeconds(lostAt(60000, readings(100, 60000, 300)), HALF_A_SECOND)
                  .recover(_ -> late(0, 5000, -1))
                  .filter(Window.class::isInstance))
          .producesElements(window(0, 5000, 100, 300));
    }

    @Test
    @DisplayName("of the source comes after the windows still open, and closes it once")
    void ofTheSource() {
      AtomicInteger finalised = new AtomicInteger();
      VStream<Reading> source =
          readings(6000, 4900)
              .concat(VStream.fail(new IOException("feed down")))
              .onFinalize(VTask.exec(finalised::incrementAndGet));

      Outcome<Windowed<Reading>> outcome =
          failing(fiveSeconds(source, Watermark.boundedLateness(Duration.ofSeconds(2))));

      assertThat(outcome.given()).containsExactly(window(0, 5000, 4900), window(5000, 10000, 6000));
      assertThat(outcome.failure()).isInstanceOf(IOException.class).hasMessage("feed down");
      assertThat(finalised).hasValue(1);
    }

    @Test
    @DisplayName("of the source with no window open is the failure alone")
    void ofTheSourceAtOnce() {
      Outcome<Windowed<Reading>> outcome =
          failing(fiveSeconds(VStream.fail(new IOException("feed down")), HALF_A_SECOND));

      assertThat(outcome.given()).isEmpty();
      assertThat(outcome.failure()).hasMessage("feed down");
    }

    @Test
    @DisplayName("of timeOf comes after the windows still open, ends the stream and closes it once")
    void ofTimeOf() {
      AtomicInteger finalised = new AtomicInteger();
      VStream<Windowed<Reading>> windows =
          readings(100, 200, 300)
              .onFinalize(VTask.exec(finalised::incrementAndGet))
              .windowByTime(
                  FIVE_SECONDS,
                  reading -> {
                    if (reading.equals(at(200))) {
                      throw new IllegalStateException("no time");
                    }
                    return reading.at();
                  },
                  HALF_A_SECOND);

      Outcome<Windowed<Reading>> outcome = failing(windows);

      assertThat(outcome.given()).containsExactly(window(0, 5000, 100));
      assertThat(outcome.failure()).isInstanceOf(IllegalStateException.class).hasMessage("no time");
      assertThat(finalised).hasValue(1);
    }

    @Test
    @DisplayName("of a null time names timeOf")
    @SuppressWarnings("NullAway") // a null time is the case under test
    void ofANullTime() {
      Outcome<Windowed<Reading>> outcome =
          failing(readings(100).windowByTime(FIVE_SECONDS, _ -> null, HALF_A_SECOND));

      assertThat(outcome.given()).isEmpty();
      assertThat(outcome.failure())
          .isInstanceOf(NullPointerException.class)
          .hasMessage("timeOf must not return null");
    }

    @Test
    @DisplayName("follows a time whose window an Instant cannot hold")
    void ofATimeAtTheEndOfTime() {
      Outcome<Windowed<Reading>> outcome =
          failing(
              fiveSeconds(VStream.of(at(100), new Reading(Instant.MAX), at(200)), HALF_A_SECOND));

      assertThat(outcome.given()).containsExactly(window(0, 5000, 100));
      assertThat(outcome.failure()).isInstanceOf(DateTimeException.class);
    }

    @Test
    @DisplayName("that is an interrupt stops the stream at once, giving no open window")
    void interrupt() {
      Outcome<Windowed<Reading>> outcome =
          failing(
              fiveSeconds(
                  readings(100).concat(VStream.fail(new InterruptedException("stop"))),
                  HALF_A_SECOND));

      assertThat(outcome.given()).isEmpty();
      assertThat(outcome.failure()).isInstanceOf(InterruptedException.class);
    }
  }

  @Nested
  @DisplayName("Beside other operators")
  class Composition {

    private static final Watermark TEN_SECONDS = Watermark.boundedLateness(Duration.ofSeconds(10));

    @Test
    @DisplayName("reads nothing until it is run, and closes the source when stopped early")
    void lazyAndClosed() {
      AtomicInteger read = new AtomicInteger();
      AtomicInteger finalised = new AtomicInteger();
      // The third element closes both windows, so the second is held when take stops
      VStream<Windowed<Reading>> windows =
          fiveSeconds(
              readings(100, 5100, 20000, 20001)
                  .peek(_ -> read.incrementAndGet())
                  .onFinalize(VTask.exec(finalised::incrementAndGet)),
              TEN_SECONDS);
      assertThat(read).hasValue(0);

      assertThatVStream(windows.take(1)).producesElements(window(0, 5000, 100));
      assertThat(read).hasValue(3);
      assertThat(finalised).hasValue(1);
    }

    @Test
    @DisplayName("after parEvalMap, needs only the source's lateness")
    void afterParEvalMap() {
      assertThatVStream(
              fiveSeconds(
                  VStreamPar.parEvalMap(readings(100, 5200, 4950, 11000), 4, VTask::succeed),
                  HALF_A_SECOND))
          .producesElements(
              window(0, 5000, 100, 4950), window(5000, 10000, 5200), window(10000, 15000, 11000));
    }

    @Test
    @DisplayName("after parEvalMapUnordered, puts each element in its window whatever the order")
    void afterParEvalMapUnordered() {
      List<Windowed<Reading>> windows =
          fiveSeconds(
                  VStreamPar.parEvalMapUnordered(
                      readings(100, 5200, 200, 5300, 300), 4, VTask::succeed),
                  TEN_SECONDS)
              .toList()
              .run();

      assertThat(windows)
          .extracting(Windowed::start)
          .containsExactly(Instant.EPOCH, Instant.ofEpochSecond(5));
      assertThat(((Window<Reading>) windows.getFirst()).elements())
          .containsExactlyInAnyOrder(at(100), at(200), at(300));
    }

    @Test
    @DisplayName(
        "after flatMap, needs the lateness by which one element's stream passes the next's")
    void afterFlatMap() {
      // Each page starts 2000 before the last one ended
      VStream<Reading> pages =
          VStream.of(0L, 4000L, 8000L).flatMap(from -> readings(from, from + 3000, from + 6000));

      assertThatVStream(fiveSeconds(pages, Watermark.boundedLateness(Duration.ofSeconds(2))))
          .producesElements(
              window(0, 5000, 0, 3000, 4000),
              window(5000, 10000, 6000, 7000, 8000),
              window(10000, 15000, 10000, 11000, 14000));
      assertThat(fiveSeconds(pages, IN_ORDER).filter(Late.class::isInstance).toList().run())
          .containsExactly(late(0, 5000, 4000), late(5000, 10000, 8000));
    }

    @Test
    @DisplayName(
        "after flatMap, needs the lateness by which any one element's stream is out of order")
    void afterFlatMapOfStreamsOutOfOrder() {
      // No page reaches past the start of the next, but each gives its later reading first
      VStream<Reading> pages =
          VStream.of(0L, 20_000L).flatMap(from -> readings(from + 9000, from + 1000));

      assertThatVStream(fiveSeconds(pages, Watermark.boundedLateness(Duration.ofSeconds(8))))
          .producesElements(
              window(0, 5000, 1000),
              window(5000, 10000, 9000),
              window(20000, 25000, 21000),
              window(25000, 30000, 29000));
      assertThat(fiveSeconds(pages, IN_ORDER).filter(Late.class::isInstance).toList().run())
          .containsExactly(late(0, 5000, 1000), late(20000, 25000, 21000));
    }

    @Test
    @DisplayName("before parEvalMap and flatMap, gives them the windows in time order")
    void beforeParEvalMapAndFlatMap() {
      VStream<Windowed<Reading>> windows =
          fiveSeconds(readings(100, 200, 6000, 300, 12000), HALF_A_SECOND);

      assertThatVStream(
              VStreamPar.parEvalMap(windows, 4, windowed -> VTask.succeed(windowed.start())))
          .producesElements(
              Instant.EPOCH, Instant.EPOCH, Instant.ofEpochSecond(5), Instant.ofEpochSecond(10));
      assertThatVStream(
              windows.flatMap(
                  windowed ->
                      switch (windowed) {
                        case Window<Reading>(_, _, var elements) -> VStream.of(elements.size());
                        case Late<Reading> _ -> VStream.empty();
                      }))
          .producesElements(2, 1, 1);
    }

    @Test
    @DisplayName("after merge, takes in what every source gives")
    void afterMerge() {
      List<Windowed<Reading>> windows =
          fiveSeconds(
                  VStreamPar.merge(readings(100, 5100), readings(200, 5200)),
                  Watermark.boundedLateness(Duration.ofSeconds(6)))
              .toList()
              .run();

      assertThat(windows)
          .hasSize(2)
          .allSatisfy(
              windowed ->
                  assertThat(((Window<Reading>) windowed).elements().toJavaList()).hasSize(2));
    }
  }

  @Nested
  @DisplayName("The arguments")
  @SuppressWarnings("NullAway") // null arguments are the cases under test
  class Arguments {

    @Test
    @DisplayName("of windowByTime are checked at the call")
    void windowByTime() {
      VStream<Reading> source = readings(1);

      assertThatNullPointerException()
          .isThrownBy(() -> source.windowByTime(null, Reading::at, HALF_A_SECOND))
          .withMessage("size must not be null");
      assertThatNullPointerException()
          .isThrownBy(() -> source.windowByTime(FIVE_SECONDS, null, HALF_A_SECOND))
          .withMessage("timeOf must not be null");
      assertThatNullPointerException()
          .isThrownBy(() -> source.windowByTime(FIVE_SECONDS, Reading::at, null))
          .withMessage("watermark must not be null");
      for (Duration size : List.of(Duration.ZERO, Duration.ofNanos(-1))) {
        assertThatIllegalArgumentException()
            .isThrownBy(() -> source.windowByTime(size, Reading::at, HALF_A_SECOND))
            .withMessage("window size must be positive, got: " + size);
      }
    }

    @Test
    @DisplayName("of boundedLateness are checked at the call")
    void boundedLateness() {
      assertThatNullPointerException()
          .isThrownBy(() -> Watermark.boundedLateness(null))
          .withMessage("lateness must not be null");
      assertThatIllegalArgumentException()
          .isThrownBy(() -> Watermark.boundedLateness(Duration.ofNanos(-1)))
          .withMessage("lateness must not be negative, got: PT-0.000000001S");
      assertThat(HALF_A_SECOND)
          .isEqualTo(Watermark.boundedLateness(Duration.ofMillis(500)))
          .hasToString("BoundedLateness[lateness=PT0.5S]");
    }

    @Test
    @DisplayName("of boundedLateness can be read back from the watermark")
    void latenessIsReadBack() {
      assertThat(HALF_A_SECOND.lateness()).isEqualTo(Duration.ofMillis(500));
      assertThat(IN_ORDER.lateness()).isEqualTo(Duration.ZERO);
    }

    @Test
    @DisplayName("of a window or a late element cannot be null")
    void components() {
      Instant start = Instant.EPOCH;
      Instant end = Instant.ofEpochSecond(5);

      assertThatNullPointerException()
          .isThrownBy(() -> new Window<>(null, end, NonEmptyList.of(1)))
          .withMessage("start must not be null");
      assertThatNullPointerException()
          .isThrownBy(() -> new Window<>(start, null, NonEmptyList.of(1)))
          .withMessage("end must not be null");
      assertThatNullPointerException()
          .isThrownBy(() -> new Window<>(start, end, null))
          .withMessage("elements must not be null");
      assertThatNullPointerException()
          .isThrownBy(() -> new Late<>(null, end, 1))
          .withMessage("start must not be null");
      assertThatNullPointerException()
          .isThrownBy(() -> new Late<>(start, null, 1))
          .withMessage("end must not be null");
      assertThatNullPointerException()
          .isThrownBy(() -> new Late<>(start, end, null))
          .withMessage("element must not be null");
    }

    @Test
    @DisplayName("of a window or a late element have the start before the end")
    void startBeforeEnd() {
      Instant start = Instant.EPOCH;
      Instant end = Instant.ofEpochSecond(5);

      assertThatIllegalArgumentException()
          .isThrownBy(() -> new Window<>(end, start, NonEmptyList.of(1)))
          .withMessage("start must be before end, got: 1970-01-01T00:00:05Z, 1970-01-01T00:00:00Z");
      assertThatIllegalArgumentException()
          .isThrownBy(() -> new Late<>(start, start, 1))
          .withMessage("start must be before end, got: 1970-01-01T00:00:00Z, 1970-01-01T00:00:00Z");
    }
  }
}
