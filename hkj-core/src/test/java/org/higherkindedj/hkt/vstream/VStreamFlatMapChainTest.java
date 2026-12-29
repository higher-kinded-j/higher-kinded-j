// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.vstream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.higherkindedj.hkt.vstream.VStreamKindHelper.VSTREAM;
import static org.junit.jupiter.api.Named.named;
import static org.junit.jupiter.params.provider.Arguments.arguments;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.function.Function;
import java.util.function.UnaryOperator;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.higherkindedj.hkt.Kind;
import org.higherkindedj.hkt.Unit;
import org.higherkindedj.hkt.effect.Path;
import org.higherkindedj.hkt.effect.VStreamPath;
import org.higherkindedj.hkt.vstream.VStream.Step;
import org.higherkindedj.hkt.vtask.VTask;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Checks that a chain of {@code flatMap} calls keeps the rules one call keeps: what closing it
 * closes and in which order, what a failure leaves closed, and that a tail can be read again.
 */
@DisplayName("A chain of flatMap calls")
class VStreamFlatMapChainTest {

  private static final int DEEP = 50_000;

  @AfterEach
  void clearInterruptStatus() {
    Thread.interrupted();
  }

  /** One step of a hand-written stream, over the rest of it. */
  private interface Act extends Function<VStream<Integer>, VTask<Step<Integer>>> {}

  private static Act emit(int value) {
    return rest -> VTask.succeed(new Step.Emit<>(value, rest));
  }

  private static final Act SKIP = rest -> VTask.succeed(new Step.Skip<>(rest));

  private static final Act FAIL =
      rest -> VTask.succeed(new Step.Fail<>(new IllegalStateException("element"), rest));

  private static final Act THROW = _ -> VTask.fail(new IllegalStateException("pull"));

  /** Throws from {@code pull()} itself, before there is a task to run. */
  private static final Act THROW_BUILDING =
      _ -> {
        throw new IllegalStateException("building the pull");
      };

  /**
   * A hand-written stream that takes the given steps, then ends. It logs each pull and each close
   * with its name and how many steps came before, as in {@code close a@1}.
   */
  private record Scripted(String name, int at, List<Act> acts, List<String> log, boolean closeFails)
      implements VStream<Integer> {

    @Override
    public VTask<Step<Integer>> pull() {
      log.add("pull " + name + "@" + at);
      return at == acts.size()
          ? VTask.succeed(new Step.Done<>())
          : acts.get(at).apply(new Scripted(name, at + 1, acts, log, closeFails));
    }

    @Override
    public VTask<Unit> close() {
      return () -> {
        log.add("close " + name + "@" + at);
        if (closeFails) {
          throw new IllegalStateException("closing " + name);
        }
        return Unit.INSTANCE;
      };
    }
  }

  private static VStream<Integer> scripted(String name, List<String> log, Act... acts) {
    return new Scripted(name, 0, List.of(acts), log, false);
  }

  private static VStream<Integer> closeFailing(String name, List<String> log, Act... acts) {
    return new Scripted(name, 0, List.of(acts), log, true);
  }

  /** Three calls, over streams named for where they are in the chain: s, a, b and c. */
  private static VStream<Integer> threeCalls(List<String> log) {
    return scripted("s", log, emit(1), emit(2))
        .flatMap(_ -> scripted("a", log, emit(10), emit(20)))
        .flatMap(_ -> scripted("b", log, emit(100), emit(200)))
        .flatMap(_ -> scripted("c", log, emit(1000), emit(2000)));
  }

  private static VStream<Integer> rest(VStream<Integer> stream, int steps) {
    VStream<Integer> rest = stream;
    for (int i = 0; i < steps; i++) {
      rest =
          switch (rest.pull().run()) {
            case Step.Emit<Integer> e -> e.tail();
            case Step.Skip<Integer> s -> s.tail();
            case Step.Fail<Integer> failed -> failed.tail();
            case Step.Done<Integer> _ -> throw new AssertionError("the stream ended early");
          };
    }
    return rest;
  }

  private static List<String> closes(List<String> log) {
    return log.stream().filter(entry -> entry.startsWith("close")).toList();
  }

  @Nested
  @DisplayName("closes")
  class Closes {

    static Stream<Arguments> closedAfter() {
      return Stream.of(
          arguments(0, List.of("close s@0")),
          arguments(1, List.of("close s@1")),
          arguments(2, List.of("close a@1", "close s@1")),
          arguments(3, List.of("close b@1", "close a@1", "close s@1")),
          arguments(4, List.of("close c@1", "close b@1", "close a@1", "close s@1")),
          arguments(5, List.of("close c@2", "close b@1", "close a@1", "close s@1")),
          arguments(6, List.of("close b@1", "close a@1", "close s@1")),
          arguments(7, List.of("close b@2", "close a@1", "close s@1")));
    }

    @ParameterizedTest(name = "after {0} steps: {1}")
    @MethodSource("closedAfter")
    @DisplayName("each stream being read, the latest first, and leaves one it has not pulled")
    void closesWhatIsBeingRead(int steps, List<String> expected) {
      List<String> log = new ArrayList<>();

      rest(threeCalls(log), steps).close().run();

      assertThat(closes(log)).isEqualTo(expected);
    }

    @Test
    @DisplayName(
        "every stream though each close fails, and suppresses each failure onto the one before")
    void failuresToCloseNest() {
      List<String> log = new ArrayList<>();
      VStream<Integer> chain =
          closeFailing("s", log, emit(1))
              .flatMap(_ -> closeFailing("a", log, emit(1)))
              .flatMap(_ -> closeFailing("b", log, emit(1)))
              .flatMap(_ -> VStream.of(1));

      assertThatThrownBy(() -> rest(chain, 3).close().run())
          .hasMessage("closing b")
          .satisfies(
              b ->
                  assertThat(b.getSuppressed())
                      .singleElement()
                      .satisfies(
                          a -> {
                            assertThat(a).hasMessage("closing a");
                            assertThat(a.getSuppressed())
                                .singleElement()
                                .satisfies(s -> assertThat(s).hasMessage("closing s"));
                          }));
      assertThat(closes(log)).containsExactly("close b@1", "close a@1", "close s@1");
    }

    @Test
    @DisplayName("a sub-stream whose first pull fails, once, and the rest when the reader closes")
    void failedFirstPullClosesTheSubStream() {
      List<String> log = new ArrayList<>();
      VStream<Integer> chain =
          scripted("s", log, emit(1))
              .flatMap(_ -> scripted("a", log, emit(1)))
              .flatMap(_ -> scripted("b", log, THROW))
              .flatMap(_ -> VStream.of(1));

      assertThatThrownBy(() -> chain.toList().run()).hasMessage("pull");

      assertThat(closes(log)).containsExactly("close b@0", "close a@1", "close s@1");
    }

    @Test
    @DisplayName("the sub-streams parEvalFlatMap built, and leaves one a later call gave")
    void ownedSubStreamsAreClosedUnreached() {
      List<String> log = new ArrayList<>();
      VStream<Integer> chain =
          VStreamPar.parEvalFlatMap(VStream.of(1), 1, _ -> scripted("owned", log, emit(1)))
              .flatMap(_ -> scripted("a", log, emit(1)))
              .flatMap(_ -> scripted("b", log, emit(1)));

      rest(chain, 1).close().run();
      assertThat(log).as("built by the batch, and not pulled").containsExactly("close owned@0");

      log.clear();
      rest(chain, 2).close().run();
      assertThat(log).as("a not pulled").containsExactly("pull owned@0", "close owned@1");
    }

    @Test
    @DisplayName("a sub-stream not pulled yet when the call that owns it follows another")
    void ownerAfterAnotherCall() {
      List<String> log = new ArrayList<>();
      VStream<VStream<Integer>> built =
          VStream.of(1).flatMap(_ -> VStream.of(scripted("owned", log, emit(1))));
      VStream<Integer> owner = new FlatMapStream<>(built, Function.identity(), true);

      rest(owner, 2).close().run();

      assertThat(log).containsExactly("close owned@0");
    }
  }

  @Nested
  @DisplayName("whose function fails")
  class FailingFunctions {

    static Stream<Arguments> failures() {
      return IntStream.range(0, 3)
          .boxed()
          .flatMap(
              at ->
                  Stream.of(
                      arguments(
                          at,
                          named(
                              "throws",
                              (Function<Integer, VStream<Integer>>)
                                  _ -> {
                                    throw new NullPointerException("thrown");
                                  }),
                          "thrown"),
                      arguments(
                          at,
                          named("returns null", (Function<Integer, VStream<Integer>>) _ -> null),
                          "flatMap function returned null stream")));
    }

    @ParameterizedTest(name = "call {0} {1}")
    @MethodSource("failures")
    @DisplayName("closes what it was reading, and fails with the function's failure")
    void closesTheRest(int at, Function<Integer, VStream<Integer>> failing, String message) {
      List<String> log = new ArrayList<>();
      VStream<Integer> chain = scripted("s0", log, emit(1), emit(2));
      for (int i = 0; i < 3; i++) {
        String name = "s" + (i + 1);
        chain = chain.flatMap(i == at ? failing : _ -> scripted(name, log, emit(1), emit(2)));
      }
      VStream<Integer> reading = rest(chain, at);

      assertThatNullPointerException().isThrownBy(() -> reading.pull().run()).withMessage(message);

      assertThat(closes(log))
          .isEqualTo(
              IntStream.rangeClosed(0, at).mapToObj(i -> "close s" + (at - i) + "@1").toList());
    }

    @Test
    @DisplayName("suppresses a failure to close onto the function's")
    void suppressesFailuresToClose() {
      List<String> log = new ArrayList<>();
      VStream<Integer> chain =
          closeFailing("s", log, emit(1))
              .flatMap(_ -> closeFailing("a", log, emit(1)))
              .<Integer>flatMap(
                  _ -> {
                    throw new IllegalStateException("function");
                  })
              .flatMap(VStream::of);

      assertThatThrownBy(() -> rest(chain, 1).pull().run())
          .hasMessage("function")
          .satisfies(
              failure ->
                  assertThat(failure.getSuppressed())
                      .singleElement()
                      .satisfies(
                          a -> {
                            assertThat(a).hasMessage("closing a");
                            assertThat(a.getSuppressed())
                                .singleElement()
                                .satisfies(s -> assertThat(s).hasMessage("closing s"));
                          }));
    }

    @Test
    @DisplayName("refuses a null function when it is built, however long it is")
    void refusesNull() {
      VStream<Integer> two = VStream.of(1).flatMap(VStream::of).flatMap(VStream::of);

      assertThatNullPointerException()
          .isThrownBy(() -> two.flatMap(null))
          .withMessage("f must not be null");
      assertThatNullPointerException()
          .isThrownBy(() -> rest(two, 1).flatMap(null))
          .withMessage("f must not be null");
    }
  }

  @Nested
  @DisplayName("read again or shared")
  class Replay {

    @Test
    @DisplayName("gives the same steps from any tail")
    void tailsReplay() {
      List<Integer> all = threeCalls(new ArrayList<>()).toList().run();
      assertThat(all).hasSize(16).startsWith(1000, 2000, 1000, 2000);

      for (int steps = 1; steps < 12; steps++) {
        VStream<Integer> tail = rest(threeCalls(new ArrayList<>()), steps);
        List<Integer> first = tail.toList().run();

        assertThat(tail.toList().run()).as("after %d steps", steps).isEqualTo(first);
        assertThat(all).endsWith(first.toArray(Integer[]::new));
      }
    }

    @Test
    @DisplayName("leaves a chain that two longer ones share as it was")
    void branchesShareAPrefix() {
      VStream<Integer> shared =
          VStream.of(1, 2).flatMap(n -> VStream.of(n, n + 10)).flatMap(n -> VStream.of(n * 2));
      VStream<Integer> tens = shared.flatMap(n -> VStream.of(n * 10));
      VStream<Integer> twice = shared.flatMap(n -> VStream.of(n, n)).flatMap(VStream::of);

      assertThat(tens.toList().run()).containsExactly(20, 220, 40, 240);
      assertThat(twice.toList().run()).containsExactly(2, 2, 22, 22, 4, 4, 24, 24);
      assertThat(shared.toList().run()).containsExactly(2, 22, 4, 24);
    }

    @ParameterizedTest(name = "after {0} steps")
    @ValueSource(ints = {1, 2, 3, 4, 5, 6, 7})
    @DisplayName("takes another call part-way through")
    void anotherCallPartWay(int steps) {
      VStream<Integer> tail = rest(threeCalls(new ArrayList<>()), steps);
      List<Integer> expected =
          tail.toList().run().stream().flatMap(n -> Stream.of(n, n + 1, n, n + 1)).toList();

      assertThat(
              tail.flatMap(n -> VStream.of(n, n)).flatMap(n -> VStream.of(n, n + 1)).toList().run())
          .isEqualTo(expected);
    }
  }

  @Test
  @DisplayName("passes on a failed element from any stream, and a recover after it goes on")
  void failedElementsAreRecovered() {
    List<String> log = new ArrayList<>();
    VStream<Integer> chain =
        scripted("s", log, FAIL, emit(1))
            .flatMap(_ -> scripted("a", log, FAIL, emit(2)))
            .flatMap(_ -> scripted("b", log, emit(3), FAIL))
            .flatMap(n -> scripted("c", log, emit(n), FAIL, emit(n + 1)))
            .recover(_ -> -1);

    assertThat(chain.toList().run()).containsExactly(-1, -1, 3, -1, 4, -1);
    assertThat(closes(log)).isEmpty();
  }

  @Test
  @DisplayName("stops at an interrupt between pulls, and closes only the streams it has pulled")
  void stopsAtAnInterrupt() {
    List<String> log = new ArrayList<>();
    VStream<Integer> chain =
        scripted("s", log, emit(1), emit(2))
            .flatMap(_ -> scripted("a", log, emit(1)))
            .flatMap(
                _ -> {
                  Thread.currentThread().interrupt();
                  return scripted("b", log, emit(1));
                })
            .flatMap(_ -> scripted("c", log, emit(1)));

    assertThatThrownBy(() -> chain.toList().run()).hasCauseInstanceOf(InterruptedException.class);

    assertThat(Thread.currentThread().isInterrupted()).isTrue();
    assertThat(log).containsExactly("pull s@0", "pull a@0", "close a@1", "close s@1");
  }

  /**
   * Reads each chain step by step beside the same calls with a hand-written stage between them, so
   * each of those calls is on its own, and checks that a reader could not tell the two apart.
   */
  @Nested
  @DisplayName("takes the steps the same calls take one at a time")
  class AsSeparateCalls {

    /** Passes on a stream's steps, and its close, from a class the library does not know. */
    private record Apart(VStream<Integer> stream) implements VStream<Integer> {
      @Override
      public VTask<Step<Integer>> pull() {
        return () ->
            switch (stream.pull().execute()) {
              case Step.Emit<Integer> e -> new Step.Emit<>(e.value(), new Apart(e.tail()));
              case Step.Skip<Integer> s -> new Step.Skip<>(new Apart(s.tail()));
              case Step.Fail<Integer> f -> new Step.Fail<>(f.error(), new Apart(f.tail()));
              case Step.Done<Integer> done -> done;
            };
      }

      @Override
      public VTask<Unit> close() {
        return stream.close();
      }
    }

    static Stream<Arguments> chains() {
      Act[] ordinary = {emit(1), emit(2)};
      return Stream.of(2, 3, 5)
          .flatMap(
              calls ->
                  Stream.concat(
                      Stream.of(arguments(calls, -1, named("two elements", ordinary))),
                      IntStream.rangeClosed(0, calls)
                          .boxed()
                          .flatMap(
                              level ->
                                  Stream.of(
                                          named("nothing", new Act[0]),
                                          named("skips", new Act[] {SKIP, emit(1), SKIP, emit(2)}),
                                          named("failed elements", new Act[] {FAIL, emit(1), FAIL}),
                                          named("a first pull that fails", new Act[] {THROW}),
                                          named(
                                              "a later pull that fails",
                                              new Act[] {emit(1), THROW}),
                                          named(
                                              "a first pull() that throws",
                                              new Act[] {THROW_BUILDING}),
                                          named(
                                              "a later pull() that throws",
                                              new Act[] {emit(1), THROW_BUILDING}))
                                      .map(acts -> arguments(calls, level, acts)))));
    }

    @ParameterizedTest(name = "{0} calls, stream {1} giving {2}")
    @MethodSource("chains")
    @DisplayName("for every place to stop, whether or not closing fails")
    void readsAlike(int calls, int level, Act[] acts) {
      for (boolean closeFails : new boolean[] {false, true}) {
        assertThat(readings(calls, level, acts, closeFails, UnaryOperator.identity()))
            .isEqualTo(readings(calls, level, acts, closeFails, Apart::new));
      }
    }

    /** What reading the chain for no steps, one, two and so on, then closing it, does. */
    private static List<List<String>> readings(
        int calls,
        int level,
        Act[] acts,
        boolean closeFails,
        UnaryOperator<VStream<Integer>> join) {
      List<List<String>> readings = new ArrayList<>();
      boolean ended = false;
      for (int steps = 0; !ended; steps++) {
        List<String> log = new ArrayList<>();
        VStream<Integer> stream = stream(0, level, acts, log, closeFails);
        for (int call = 1; call <= calls; call++) {
          int next = call;
          stream =
              join.apply(stream)
                  .flatMap(
                      n -> {
                        log.add("call " + next + " with " + n);
                        return stream(next, level, acts, log, closeFails);
                      });
        }
        for (int step = 0; step < steps && !ended; step++) {
          try {
            switch (stream.pull().execute()) {
              case Step.Emit<Integer> e -> {
                log.add("gave " + e.value());
                stream = e.tail();
              }
              case Step.Skip<Integer> s -> {
                log.add("skipped");
                stream = s.tail();
              }
              case Step.Fail<Integer> failed -> {
                log.add("failed element " + described(failed.error()));
                stream = failed.tail();
              }
              case Step.Done<Integer> _ -> {
                log.add("ended");
                ended = true;
              }
            }
          } catch (Throwable failure) {
            log.add("threw " + described(failure));
            ended = true;
          }
        }
        try {
          stream.close().execute();
        } catch (Throwable failure) {
          log.add("closing threw " + described(failure));
        }
        readings.add(log);
      }
      return readings;
    }

    private static VStream<Integer> stream(
        int at, int level, Act[] acts, List<String> log, boolean closeFails) {
      List<Act> own = at == level ? List.of(acts) : List.of(emit(1), emit(2));
      return new Scripted("s" + at, 0, own, log, closeFails);
    }

    private static String described(Throwable failure) {
      return failure.getMessage()
          + Arrays.stream(failure.getSuppressed()).map(AsSeparateCalls::described).toList();
    }
  }

  @Nested
  @DisplayName("built in a loop, on a 1 MB stack,")
  class Deep {

    static Stream<Arguments> chains() {
      VStreamMonad monad = VStreamMonad.INSTANCE;
      return Stream.of(
          chain("VStream.flatMap", DEEP, () -> built(VStream.of(0), s -> s.flatMap(Deep::next))),
          chain("VStream.via", DEEP, () -> built(VStream.of(0), s -> s.via(Deep::next))),
          chain(
              "VStreamPath.via",
              DEEP,
              () -> built(Path.vstreamOf(0), p -> p.via(n -> Path.vstreamOf(n + 1))).run()),
          chain(
              "VStreamPath.then",
              7,
              () ->
                  Deep.<VStreamPath<Integer>>built(
                          Path.vstreamOf(0), p -> p.then(() -> Path.vstreamOf(7)))
                      .run()),
          chain(
              "VStreamMonad.flatMap",
              DEEP,
              () ->
                  VSTREAM.narrow(
                      Deep.<Kind<VStreamKind.Witness, Integer>>built(
                          VSTREAM.widen(VStream.of(0)),
                          s -> monad.flatMap(n -> VSTREAM.widen(next(n)), s)))));
    }

    private static Arguments chain(String name, int gives, Callable<VStream<Integer>> chain) {
      return arguments(named(name, chain), gives);
    }

    private static VStream<Integer> next(int n) {
      return VStream.of(n + 1);
    }

    private static <S> S built(S start, UnaryOperator<S> call) {
      S chain = start;
      for (int i = 0; i < DEEP; i++) {
        chain = call.apply(chain);
      }
      return chain;
    }

    private static <A> A onSmallStack(Callable<A> action)
        throws InterruptedException, ExecutionException {
      FutureTask<A> result = new FutureTask<>(action);
      Thread.ofPlatform().stackSize(1024 * 1024).start(result).join();
      return result.get();
    }

    @ParameterizedTest(name = "50,000 calls of {0}")
    @MethodSource("chains")
    @DisplayName("runs to the end")
    void runs(Callable<VStream<Integer>> chain, int gives) throws Exception {
      assertThat(onSmallStack(() -> chain.call().toList().run())).isEqualTo(List.of(gives));
    }

    @ParameterizedTest(name = "after {0} steps of 50,000 calls")
    @ValueSource(ints = {0, 1, 25_000, 50_000})
    @DisplayName("closes")
    void closes(int steps) throws Exception {
      List<String> log = new ArrayList<>();
      VStream<Integer> chain = built(scripted("s", log, emit(0)), s -> s.flatMap(Deep::next));

      onSmallStack(() -> rest(chain, steps).close().run());

      assertThat(VStreamFlatMapChainTest.closes(log)).hasSize(1);
    }

    @Test
    @DisplayName("closes its source when its last function throws")
    void closesAfterAFailure() throws Exception {
      List<String> log = new ArrayList<>();
      VStream<Integer> chain =
          built(scripted("s", log, emit(0)), s -> s.flatMap(Deep::next))
              .flatMap(
                  _ -> {
                    throw new IllegalStateException("function");
                  });

      assertThat(onSmallStack(() -> chain.toList().runSafe()).isFailure()).isTrue();

      // Once as the function throws, and again as toList closes the stream whose pull failed
      assertThat(log).containsExactly("pull s@0", "close s@1", "close s@1");
    }

    static Stream<Arguments> recursions() {
      return Stream.of(
          arguments(named("one call", (Function<Integer, VStream<Integer>>) Deep::oneCall)),
          arguments(named("two calls", (Function<Integer, VStream<Integer>>) Deep::twoCalls)),
          arguments(named("one and two", (Function<Integer, VStream<Integer>>) Deep::mixed)));
    }

    private static final int RECURSIONS = 5_000;

    private static VStream<Integer> oneCall(int n) {
      return n == RECURSIONS ? VStream.of(n) : VStream.of(n + 1).flatMap(Deep::oneCall);
    }

    private static VStream<Integer> twoCalls(int n) {
      return n == RECURSIONS
          ? VStream.of(n)
          : VStream.of(n).flatMap(Deep::next).flatMap(Deep::twoCalls);
    }

    private static VStream<Integer> mixed(int n) {
      if (n == RECURSIONS) {
        return VStream.of(n);
      }
      return n % 2 == 0
          ? VStream.of(n + 1).flatMap(Deep::mixed)
          : VStream.of(n).flatMap(Deep::next).flatMap(Deep::mixed);
    }

    @ParameterizedTest(name = "with {0} at each level")
    @MethodSource("recursions")
    @DisplayName("recurses through its last function")
    void recursesThroughTheLastFunction(Function<Integer, VStream<Integer>> recursion)
        throws Exception {
      assertThat(onSmallStack(() -> recursion.apply(0).toList().run()))
          .isEqualTo(List.of(RECURSIONS));
    }
  }
}
