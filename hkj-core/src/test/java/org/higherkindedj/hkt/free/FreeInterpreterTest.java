// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.free;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.higherkindedj.hkt.assertions.EitherAssert.assertThatEither;
import static org.higherkindedj.hkt.assertions.EitherOrBothAssert.assertThatEitherOrBoth;
import static org.higherkindedj.hkt.assertions.TryAssert.assertThatTry;
import static org.higherkindedj.hkt.assertions.WriterAssert.assertThatWriter;
import static org.higherkindedj.hkt.context.ContextKindHelper.CONTEXT;
import static org.higherkindedj.hkt.either.EitherKindHelper.EITHER;
import static org.higherkindedj.hkt.either_t.EitherTKindHelper.EITHER_T;
import static org.higherkindedj.hkt.eitherorboth.EitherOrBothKindHelper.EITHER_OR_BOTH;
import static org.higherkindedj.hkt.future.CompletableFutureKindHelper.FUTURE;
import static org.higherkindedj.hkt.id.IdKindHelper.ID;
import static org.higherkindedj.hkt.instances.Witnesses.completableFuture;
import static org.higherkindedj.hkt.instances.Witnesses.context;
import static org.higherkindedj.hkt.instances.Witnesses.either;
import static org.higherkindedj.hkt.instances.Witnesses.id;
import static org.higherkindedj.hkt.instances.Witnesses.io;
import static org.higherkindedj.hkt.instances.Witnesses.lazy;
import static org.higherkindedj.hkt.instances.Witnesses.list;
import static org.higherkindedj.hkt.instances.Witnesses.nonEmptyList;
import static org.higherkindedj.hkt.instances.Witnesses.optional;
import static org.higherkindedj.hkt.instances.Witnesses.reader;
import static org.higherkindedj.hkt.instances.Witnesses.state;
import static org.higherkindedj.hkt.instances.Witnesses.stream;
import static org.higherkindedj.hkt.instances.Witnesses.trampoline;
import static org.higherkindedj.hkt.instances.Witnesses.try_;
import static org.higherkindedj.hkt.instances.Witnesses.vstream;
import static org.higherkindedj.hkt.instances.Witnesses.vtask;
import static org.higherkindedj.hkt.io.IOKindHelper.IO_OP;
import static org.higherkindedj.hkt.lazy.LazyKindHelper.LAZY;
import static org.higherkindedj.hkt.list.ListKindHelper.LIST;
import static org.higherkindedj.hkt.maybe_t.MaybeTKindHelper.MAYBE_T;
import static org.higherkindedj.hkt.nonemptylist.NonEmptyListKindHelper.NON_EMPTY_LIST;
import static org.higherkindedj.hkt.optional.OptionalKindHelper.OPTIONAL;
import static org.higherkindedj.hkt.optional_t.OptionalTKindHelper.OPTIONAL_T;
import static org.higherkindedj.hkt.reader.ReaderKindHelper.READER;
import static org.higherkindedj.hkt.reader_t.ReaderTKindHelper.READER_T;
import static org.higherkindedj.hkt.state.StateKindHelper.STATE;
import static org.higherkindedj.hkt.state_t.StateTKindHelper.STATE_T;
import static org.higherkindedj.hkt.stream.StreamKindHelper.STREAM;
import static org.higherkindedj.hkt.trampoline.TrampolineKindHelper.TRAMPOLINE;
import static org.higherkindedj.hkt.trymonad.TryKindHelper.TRY;
import static org.higherkindedj.hkt.validated.ValidatedKindHelper.VALIDATED;
import static org.higherkindedj.hkt.vstream.VStreamKindHelper.VSTREAM;
import static org.higherkindedj.hkt.vtask.VTaskKindHelper.VTASK;
import static org.higherkindedj.hkt.writer.WriterKindHelper.WRITER;
import static org.higherkindedj.hkt.writer_t.WriterTKindHelper.WRITER_T;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import java.util.stream.Stream;
import org.higherkindedj.hkt.Kind;
import org.higherkindedj.hkt.Monad;
import org.higherkindedj.hkt.MonadError;
import org.higherkindedj.hkt.Monoid;
import org.higherkindedj.hkt.Monoids;
import org.higherkindedj.hkt.Natural;
import org.higherkindedj.hkt.Pair;
import org.higherkindedj.hkt.Semigroups;
import org.higherkindedj.hkt.TypeArity;
import org.higherkindedj.hkt.WitnessArity;
import org.higherkindedj.hkt.context.Context;
import org.higherkindedj.hkt.context.ContextKind;
import org.higherkindedj.hkt.either.Either;
import org.higherkindedj.hkt.either.EitherKind;
import org.higherkindedj.hkt.either.EitherMonad;
import org.higherkindedj.hkt.either.EitherSelective;
import org.higherkindedj.hkt.either_t.EitherT;
import org.higherkindedj.hkt.either_t.EitherTKind;
import org.higherkindedj.hkt.either_t.EitherTMonad;
import org.higherkindedj.hkt.eitherorboth.EitherOrBoth;
import org.higherkindedj.hkt.eitherorboth.EitherOrBothKind;
import org.higherkindedj.hkt.eitherorboth.EitherOrBothMonad;
import org.higherkindedj.hkt.free_ap.FreeAp;
import org.higherkindedj.hkt.future.CompletableFutureKind;
import org.higherkindedj.hkt.future.CompletableFutureMonad;
import org.higherkindedj.hkt.id.Id;
import org.higherkindedj.hkt.id.IdKind;
import org.higherkindedj.hkt.id.IdMonad;
import org.higherkindedj.hkt.id.IdSelective;
import org.higherkindedj.hkt.instances.Instances;
import org.higherkindedj.hkt.io.IO;
import org.higherkindedj.hkt.io.IOKind;
import org.higherkindedj.hkt.lazy.Lazy;
import org.higherkindedj.hkt.lazy.LazyKind;
import org.higherkindedj.hkt.list.ListKind;
import org.higherkindedj.hkt.list.ListMonad;
import org.higherkindedj.hkt.maybe.Maybe;
import org.higherkindedj.hkt.maybe_t.MaybeT;
import org.higherkindedj.hkt.maybe_t.MaybeTKind;
import org.higherkindedj.hkt.maybe_t.MaybeTMonad;
import org.higherkindedj.hkt.nonemptylist.NonEmptyList;
import org.higherkindedj.hkt.nonemptylist.NonEmptyListKind;
import org.higherkindedj.hkt.nonemptylist.NonEmptyListMonad;
import org.higherkindedj.hkt.optional.OptionalKind;
import org.higherkindedj.hkt.optional_t.OptionalT;
import org.higherkindedj.hkt.optional_t.OptionalTKind;
import org.higherkindedj.hkt.reader.Reader;
import org.higherkindedj.hkt.reader.ReaderKind;
import org.higherkindedj.hkt.reader_t.ReaderT;
import org.higherkindedj.hkt.reader_t.ReaderTKind;
import org.higherkindedj.hkt.state.State;
import org.higherkindedj.hkt.state.StateKind;
import org.higherkindedj.hkt.state.StateTuple;
import org.higherkindedj.hkt.state_t.StateT;
import org.higherkindedj.hkt.state_t.StateTKind;
import org.higherkindedj.hkt.stream.StreamKind;
import org.higherkindedj.hkt.trampoline.Trampoline;
import org.higherkindedj.hkt.trampoline.TrampolineKind;
import org.higherkindedj.hkt.trymonad.Try;
import org.higherkindedj.hkt.trymonad.TryKind;
import org.higherkindedj.hkt.validated.Validated;
import org.higherkindedj.hkt.validated.ValidatedKind;
import org.higherkindedj.hkt.vstream.VStream;
import org.higherkindedj.hkt.vstream.VStreamKind;
import org.higherkindedj.hkt.vtask.VTask;
import org.higherkindedj.hkt.vtask.VTaskKind;
import org.higherkindedj.hkt.writer.Writer;
import org.higherkindedj.hkt.writer.WriterKind;
import org.higherkindedj.hkt.writer.WriterMonad;
import org.higherkindedj.hkt.writer_t.WriterT;
import org.higherkindedj.hkt.writer_t.WriterTKind;
import org.higherkindedj.hkt.writer_t.WriterTMonad;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * What {@code foldMap} keeps of each instruction's result, and how deep a program it runs, for each
 * kind of target monad.
 */
@DisplayName("Free.foldMap: every instruction's result reaches the target monad")
@SuppressWarnings("migration-nudge") // exercises the Free primitives directly
class FreeInterpreterTest {

  // Far deeper than the default thread stack holds when each step nests the one before
  private static final int DEPTH = 100_000;

  /** An instruction that gives its label, with Id as the instruction set. */
  private static Free<IdKind.Witness, String> step(String label) {
    return Free.liftF(ID.widen(Id.of(label)), Instances.functor(id()));
  }

  /** Two instructions: "a", then "b", giving "ab". */
  private static Free<IdKind.Witness, String> twoSteps() {
    return step("a").flatMap(a -> step("b").map(b -> a + b));
  }

  private static final Function<String, Free<IdKind.Witness, String>> TWO_STEPS_AFTER =
      _ -> twoSteps();

  private static Free<IdKind.Witness, String> rightNested(int n) {
    return n == 0 ? step("x") : step("x").flatMap(_ -> rightNested(n - 1));
  }

  private static Free<IdKind.Witness, Integer> countdown(int n) {
    return n == 0 ? Free.pure(0) : step("x").flatMap(_ -> countdown(n - 1)).map(r -> r + 1);
  }

  private static final Natural<IdKind.Witness, IdKind.Witness> TO_ID =
      new Natural<>() {
        @Override
        public <A> Kind<IdKind.Witness, A> apply(Kind<IdKind.Witness, A> fa) {
          return fa;
        }
      };

  /** Logs the label of each instruction it runs. */
  private static final Natural<IdKind.Witness, WriterKind.Witness<List<String>>> TO_WRITER =
      new Natural<>() {
        @Override
        public <A> Kind<WriterKind.Witness<List<String>>, A> apply(Kind<IdKind.Witness, A> fa) {
          A next = ID.narrow(fa).value();
          return WRITER.widen(Writer.of(List.of("ran " + label(next)), next));
        }
      };

  /** Gives each instruction's result twice. */
  private static final Natural<IdKind.Witness, ListKind.Witness> TO_TWO_RESULTS =
      new Natural<>() {
        @Override
        public <A> Kind<ListKind.Witness, A> apply(Kind<IdKind.Witness, A> fa) {
          A next = ID.narrow(fa).value();
          return LIST.widen(List.of(next, next));
        }
      };

  /** Gives each instruction's result once, in a list. */
  private static final Natural<IdKind.Witness, ListKind.Witness> TO_ONE_RESULT =
      new Natural<>() {
        @Override
        public <A> Kind<ListKind.Witness, A> apply(Kind<IdKind.Witness, A> fa) {
          return LIST.widen(List.of(ID.narrow(fa).value()));
        }
      };

  /** Warns about each instruction it runs, and still gives its result. */
  private static final Natural<IdKind.Witness, EitherOrBothKind.Witness<List<String>>> TO_WARNINGS =
      new Natural<>() {
        @Override
        public <A> Kind<EitherOrBothKind.Witness<List<String>>, A> apply(
            Kind<IdKind.Witness, A> fa) {
          A next = ID.narrow(fa).value();
          return label(next).equals("stop")
              ? EITHER_OR_BOTH.widen(EitherOrBoth.left(List.of("stopped")))
              : EITHER_OR_BOTH.widen(EitherOrBoth.both(List.of("checked " + label(next)), next));
        }
      };

  /** Counts the instructions it runs, in a Writer's log. */
  private static final Natural<IdKind.Witness, WriterKind.Witness<Integer>> TO_COUNTING_WRITER =
      new Natural<>() {
        @Override
        public <A> Kind<WriterKind.Witness<Integer>, A> apply(Kind<IdKind.Witness, A> fa) {
          return WRITER.widen(Writer.of(1, ID.narrow(fa).value()));
        }
      };

  /** Counts the instructions it runs, in a WriterT over Id. */
  private static final Natural<IdKind.Witness, WriterTKind.Witness<IdKind.Witness, Integer>>
      TO_COUNTING_WRITER_T =
          new Natural<>() {
            @Override
            public <A> Kind<WriterTKind.Witness<IdKind.Witness, Integer>, A> apply(
                Kind<IdKind.Witness, A> fa) {
              return WRITER_T.widen(
                  WriterT.writer(Instances.monad(id()), ID.narrow(fa).value(), 1));
            }
          };

  /** Counts the instructions it runs, in a State. */
  private static final Natural<IdKind.Witness, StateKind.Witness<Integer>> TO_COUNTING_STATE =
      new Natural<>() {
        @Override
        public <A> Kind<StateKind.Witness<Integer>, A> apply(Kind<IdKind.Witness, A> fa) {
          A value = ID.narrow(fa).value();
          return STATE.widen(State.of(count -> StateTuple.of(count + 1, value)));
        }
      };

  /** Counts the instructions it runs, in an EitherOrBoth's left side. */
  private static final Natural<IdKind.Witness, EitherOrBothKind.Witness<Integer>> TO_COUNTED =
      new Natural<>() {
        @Override
        public <A> Kind<EitherOrBothKind.Witness<Integer>, A> apply(Kind<IdKind.Witness, A> fa) {
          return EITHER_OR_BOTH.widen(EitherOrBoth.both(1, ID.narrow(fa).value()));
        }
      };

  private static final Natural<IdKind.Witness, EitherKind.Witness<String>> TO_RIGHT =
      new Natural<>() {
        @Override
        public <A> Kind<EitherKind.Witness<String>, A> apply(Kind<IdKind.Witness, A> fa) {
          return EITHER.widen(Either.right(ID.narrow(fa).value()));
        }
      };

  private static final Natural<IdKind.Witness, IOKind.Witness> TO_IO =
      new Natural<>() {
        @Override
        public <A> Kind<IOKind.Witness, A> apply(Kind<IdKind.Witness, A> fa) {
          A next = ID.narrow(fa).value();
          return IO_OP.widen(IO.delay(() -> next));
        }
      };

  /** Runs each instruction when the task runs; one labelled "boom" fails then. */
  private static final Natural<IdKind.Witness, VTaskKind.Witness> TO_VTASK =
      new Natural<>() {
        @Override
        public <A> Kind<VTaskKind.Witness, A> apply(Kind<IdKind.Witness, A> fa) {
          A next = ID.narrow(fa).value();
          return VTASK.widen(
              VTask.delay(
                  () -> {
                    if (label(next).equals("boom")) {
                      throw new IllegalStateException("boom");
                    }
                    return next;
                  }));
        }
      };

  /** Gives each instruction's result; the interpreter itself throws for one labelled "boom". */
  private static final Natural<IdKind.Witness, TryKind.Witness> TO_TRY =
      new Natural<>() {
        @Override
        public <A> Kind<TryKind.Witness, A> apply(Kind<IdKind.Witness, A> fa) {
          A next = ID.narrow(fa).value();
          if (label(next).equals("boom")) {
            throw new IllegalStateException("boom");
          }
          return TRY.widen(Try.success(next));
        }
      };

  /** Each step is wrapped in a handleError, as a retry loop builds it, nested n deep. */
  private static Free<IdKind.Witness, String> retried(int n) {
    Free<IdKind.Witness, String> program = step("x");
    for (int i = 0; i < n; i++) {
      program = program.flatMap(_ -> step("x")).handleError(String.class, _ -> step("again"));
    }
    return program;
  }

  /** An instruction's value is the next program: the label it was lifted with, held as a Pure. */
  private static String label(Object next) {
    return String.valueOf(((Free.Pure<?, ?>) next).value());
  }

  /** Counts how often the interpreter calls {@code map} on a target monad. */
  private static final class CountingMaps<M extends WitnessArity<TypeArity.Unary>>
      implements Monad<M> {
    private final Monad<M> delegate;
    private int maps;

    CountingMaps(Monad<M> delegate) {
      this.delegate = delegate;
    }

    @Override
    public <A> Kind<M, A> of(@Nullable A value) {
      return delegate.of(value);
    }

    @Override
    public <A, B> Kind<M, B> map(Function<? super A, ? extends B> f, Kind<M, A> fa) {
      maps++;
      return delegate.map(f, fa);
    }

    @Override
    public <A, B> Kind<M, B> ap(Kind<M, ? extends Function<A, B>> ff, Kind<M, A> fa) {
      return delegate.ap(ff, fa);
    }

    @Override
    public <A, B> Kind<M, B> flatMap(Function<? super A, ? extends Kind<M, B>> f, Kind<M, A> ma) {
      return delegate.flatMap(f, ma);
    }
  }

  @Nested
  @DisplayName("a value that holds more than the next program")
  class ValuesWithMore {

    @Test
    @DisplayName("a Writer keeps every instruction's log entry, in order")
    void writerKeepsTheLog() {
      assertThatWriter(twoSteps().foldMap(TO_WRITER, Instances.writer(Monoids.list())))
          .hasLog(List.of("ran a", "ran b"))
          .hasValue("ab");
    }

    @Test
    @DisplayName("a List keeps every branch: two instructions of two results each give four")
    void listKeepsEveryBranch() {
      List<String> results =
          LIST.narrow(twoSteps().foldMap(TO_TWO_RESULTS, Instances.monad(list())));

      assertThat(results).containsExactly("ab", "ab", "ab", "ab");
    }

    @Test
    @DisplayName("an EitherOrBoth keeps every instruction's warning")
    void eitherOrBothKeepsTheWarnings() {
      assertThatEitherOrBoth(
              twoSteps().foldMap(TO_WARNINGS, Instances.eitherOrBoth(Semigroups.list())))
          .hasBoth(List.of("checked a", "checked b"), "ab");
    }

    @Test
    @DisplayName("an EitherOrBoth's warnings so far reach a later value with no result")
    void warningsReachALaterLeft() {
      Free<IdKind.Witness, String> program =
          step("a").flatMap(_ -> step("stop")).flatMap(_ -> step("never"));

      assertThatEitherOrBoth(
              program.foldMap(TO_WARNINGS, Instances.eitherOrBoth(Semigroups.list())))
          .hasLeft(List.of("checked a", "stopped"));
    }

    @Test
    @DisplayName("a Writer keeps the log entries on both sides of a HandleError")
    void writerAcrossHandleError() {
      Free<IdKind.Witness, String> program =
          twoSteps()
              .handleError(IllegalStateException.class, _ -> step("recovered"))
              .flatMap(_ -> step("c"));

      assertThatWriter(program.foldMap(TO_WRITER, Instances.writer(Monoids.list())))
          .hasLog(List.of("ran a", "ran b", "ran c"))
          .hasValue("c");
    }
  }

  @Nested
  @DisplayName("stack safety")
  class StackSafety {

    @Test
    @DisplayName("a right-nested program of 100,000 instructions runs into Id")
    void rightNestedIntoId() {
      String result = ID.narrow(rightNested(DEPTH).foldMap(TO_ID, Instances.monad(id()))).value();

      assertThat(result).isEqualTo("x");
    }

    @Test
    @DisplayName("a recursive program that maps each result runs 100,000 deep into Id")
    void countdownIntoId() {
      Integer result = ID.narrow(countdown(DEPTH).foldMap(TO_ID, Instances.monad(id()))).value();

      assertThat(result).isEqualTo(DEPTH);
    }

    @Test
    @DisplayName("a right-nested program of 100,000 instructions runs into a Writer, logging each")
    void rightNestedIntoWriter() {
      assertThatWriter(
              rightNested(DEPTH)
                  .foldMap(TO_COUNTING_WRITER, Instances.writer(Monoids.integerAddition())))
          .hasLog(DEPTH + 1)
          .hasValue("x");
    }

    @Test
    @DisplayName("a recursive program that maps each result runs 100,000 deep into a Writer")
    void countdownIntoWriter() {
      assertThatWriter(
              countdown(DEPTH)
                  .foldMap(TO_COUNTING_WRITER, Instances.writer(Monoids.integerAddition())))
          .hasLog(DEPTH)
          .hasValue(DEPTH);
    }

    @Test
    @DisplayName("a right-nested program of 100,000 instructions runs into a WriterT over Id")
    void rightNestedIntoWriterT() {
      WriterT<IdKind.Witness, Integer, String> result =
          WRITER_T.narrow(
              rightNested(DEPTH)
                  .foldMap(
                      TO_COUNTING_WRITER_T,
                      Instances.writerT(Instances.monad(id()), Monoids.integerAddition())));
      Pair<String, Integer> run = ID.narrow(result.run()).value();

      assertThat(run.second()).isEqualTo(DEPTH + 1);
      assertThat(run.first()).isEqualTo("x");
    }

    @Test
    @DisplayName("a right-nested program of 100,000 instructions runs into State, counting each")
    void rightNestedIntoState() {
      StateTuple<Integer, String> run =
          STATE
              .narrow(rightNested(DEPTH).foldMap(TO_COUNTING_STATE, Instances.monad(state())))
              .run(0);

      assertThat(run).isEqualTo(StateTuple.of(DEPTH + 1, "x"));
    }

    @Test
    @DisplayName("a recursive program that maps each result runs 100,000 deep into State")
    void countdownIntoState() {
      StateTuple<Integer, Integer> run =
          STATE
              .narrow(countdown(DEPTH).foldMap(TO_COUNTING_STATE, Instances.monad(state())))
              .run(0);

      assertThat(run).isEqualTo(StateTuple.of(DEPTH, DEPTH));
    }

    @Test
    @DisplayName("a right-nested program of 100,000 instructions runs into an EitherOrBoth")
    void rightNestedIntoEitherOrBoth() {
      assertThatEitherOrBoth(
              rightNested(DEPTH)
                  .foldMap(TO_COUNTED, Instances.eitherOrBoth(Monoids.integerAddition())))
          .hasBoth(DEPTH + 1, "x");
    }

    @Test
    @DisplayName("a right-nested program of 100,000 instructions runs into Either")
    void rightNestedIntoEither() {
      assertThatEither(rightNested(DEPTH).foldMap(TO_RIGHT, Instances.monad(either())))
          .isRight()
          .hasRight("x");
    }

    @Test
    @DisplayName("a right-nested program of 100,000 instructions runs into a list of one result")
    void rightNestedIntoSingleResultList() {
      List<String> results =
          LIST.narrow(rightNested(DEPTH).foldMap(TO_ONE_RESULT, Instances.monad(list())));

      assertThat(results).containsExactly("x");
    }

    @Test
    @DisplayName("100,000 nested handleErrors run into Either, which uses each handler")
    void nestedHandleErrorsIntoEither() {
      assertThatEither(retried(DEPTH).foldMap(TO_RIGHT, Instances.monadError(either())))
          .hasRight("x");
    }

    @Test
    @DisplayName("100,000 nested handleErrors run into Id, which has no use for the handlers")
    void nestedHandleErrorsIntoId() {
      String result = ID.narrow(retried(DEPTH).foldMap(TO_ID, Instances.monad(id()))).value();

      assertThat(result).isEqualTo("x");
    }

    @Test
    @DisplayName("a right-nested program of 100,000 instructions runs into IO")
    void rightNestedIntoIo() {
      String result =
          IO_OP.narrow(rightNested(DEPTH).foldMap(TO_IO, Instances.monad(io()))).unsafeRunSync();

      assertThat(result).isEqualTo("x");
    }
  }

  @Nested
  @DisplayName("when the steps run")
  class WhenStepsRun {

    @Test
    @DisplayName("into IO, nothing in the program runs until the IO does")
    void ioStaysLazy() {
      List<String> ran = new ArrayList<>();
      Free<IdKind.Witness, String> program =
          Free.<IdKind.Witness, String>pure("a")
              .map(
                  a -> {
                    ran.add("mapped " + a);
                    return a;
                  })
              .flatMap(TWO_STEPS_AFTER);

      IO<String> io = IO_OP.narrow(program.foldMap(TO_IO, Instances.monad(io())));

      assertThat(ran).isEmpty();
      assertThat(io.unsafeRunSync()).isEqualTo("ab");
      assertThat(ran).containsExactly("mapped a");
    }

    @Test
    @DisplayName("into IO, a step's value is not mapped to look inside it")
    void ioStepIsNotMappedToProbe() {
      CountingMaps<IOKind.Witness> monad = new CountingMaps<>(Instances.monad(io()));

      IO<String> io = IO_OP.narrow(rightNested(1_000).foldMap(TO_IO, monad));

      assertThat(monad.maps).isEqualTo(1);
      assertThat(io.unsafeRunSync()).isEqualTo("x");
      assertThat(monad.maps).isEqualTo(1);
    }

    @Test
    @DisplayName("into Try, a step that throws gives a failed Try")
    void tryHoldsAThrow() {
      IllegalStateException boom = new IllegalStateException("boom");
      Free<IdKind.Witness, String> program =
          step("a")
              .flatMap(
                  _ -> {
                    throw boom;
                  });

      assertThatTry(program.foldMap(TO_TRY, Instances.monad(try_()))).hasException(boom);
    }

    @Test
    @DisplayName("into Try, an interpreter that throws after the first step gives a failed Try")
    void tryHoldsAnInterpreterThrow() {
      Free<IdKind.Witness, String> program = step("a").flatMap(_ -> step("boom"));

      assertThatTry(program.foldMap(TO_TRY, Instances.monad(try_())))
          .hasExceptionOfType(IllegalStateException.class);
    }

    @Test
    @DisplayName("an interpreter that throws at the first step ends foldMap with it, as before")
    void interpreterThrowAtTheFirstStep() {
      Monad<TryKind.Witness> tryMonad = Instances.monad(try_());

      assertThatThrownBy(() -> step("boom").foldMap(TO_TRY, tryMonad))
          .isInstanceOf(IllegalStateException.class)
          .hasMessage("boom");
    }

    @Test
    @DisplayName("into Try, a handleError recovers an interpreter that throws inside it")
    void handleErrorRecoversAnInterpreterThrow() {
      Free<IdKind.Witness, String> program =
          step("a")
              .flatMap(_ -> step("boom"))
              .handleError(IllegalStateException.class, _ -> step("recovered"));

      assertThatTry(program.foldMap(TO_TRY, Instances.monadError(try_()))).hasValue("recovered");
    }

    @Test
    @DisplayName("into VTask, a handleError recovers a step that fails when the task runs")
    void handleErrorRecoversInsideVTask() {
      Free<IdKind.Witness, String> program =
          step("a")
              .flatMap(_ -> step("boom"))
              .handleError(IllegalStateException.class, _ -> step("recovered"))
              .flatMap(r -> step(r + "!"));
      MonadError<VTaskKind.Witness, Throwable> vtask = Instances.monadError(vtask());

      assertThat(VTASK.narrow(program.foldMap(TO_VTASK, vtask)).run()).isEqualTo("recovered!");
    }

    @Test
    @DisplayName("into VTask, a handleError recovers a continuation that throws when the task runs")
    void handleErrorRecoversAContinuationInsideVTask() {
      Free<IdKind.Witness, String> program =
          Free.<IdKind.Witness, String>pure("a")
              .<String>flatMap(
                  _ -> {
                    throw new IllegalStateException("boom");
                  })
              .handleError(IllegalStateException.class, _ -> step("recovered"));
      MonadError<VTaskKind.Witness, Throwable> vtask = Instances.monadError(vtask());

      assertThat(VTASK.narrow(program.foldMap(TO_VTASK, vtask)).run()).isEqualTo("recovered");
    }

    @Test
    @DisplayName(
        "into Try, an interpreter that throws as a handleError's program starts fails the step"
            + " around it, as before")
    void interpreterThrowBeforeTheHandlerStarts() {
      Free<IdKind.Witness, String> program =
          Free.<IdKind.Witness, String>pure("a")
              .flatMap(
                  _ ->
                      step("boom")
                          .handleError(IllegalStateException.class, _ -> step("recovered")));

      assertThatTry(program.foldMap(TO_TRY, Instances.monadError(try_())))
          .hasExceptionOfType(IllegalStateException.class);
    }

    @Test
    @DisplayName("into a Writer, which holds no failure, a step that throws ends foldMap with it")
    void writerRethrows() {
      IllegalStateException boom = new IllegalStateException("boom");
      Free<IdKind.Witness, String> program =
          twoSteps()
              .flatMap(
                  _ -> {
                    throw boom;
                  });
      Monad<WriterKind.Witness<List<String>>> writer = Instances.writer(Monoids.list());

      assertThatThrownBy(() -> program.foldMap(TO_WRITER, writer)).isSameAs(boom);
    }
  }

  @Nested
  @DisplayName("HandleError and Ap nodes in the middle of a program")
  class NodesInTheMiddle {

    @Test
    @DisplayName("the steps after a HandleError run on its result")
    void afterHandleError() {
      Free<IdKind.Witness, String> recovered =
          Free.<IdKind.Witness, String>liftF(ID.widen(Id.of("ignored")), Instances.functor(id()))
              .<String>flatMap(
                  _ -> {
                    throw new IllegalStateException("boom");
                  })
              .handleError(IllegalStateException.class, _ -> step("recovered"));
      Free<IdKind.Witness, String> program = recovered.flatMap(r -> step(r + " then more"));

      assertThatTry(program.foldMap(TO_TRY, Instances.monadError(try_())))
          .hasValue("recovered then more");
    }

    @Test
    @DisplayName("an Ap whose result is null hands the null on, as before")
    void apWithNullResult() {
      Free<IdKind.Witness, String> program =
          new Free.Ap<>(FreeAp.<IdKind.Witness, String>lift(ID.widen(Id.of(null))))
              .flatMap(value -> Free.pure("after " + value));

      String result = ID.narrow(program.foldMap(TO_ID, Instances.monad(id()))).value();

      assertThat(result).isEqualTo("after null");
    }

    @Test
    @DisplayName("an Ap whose result is a list holding null gives that list as it is")
    void apWithAListHoldingNull() {
      Natural<IdKind.Witness, ListKind.Witness> toNullableList =
          new Natural<>() {
            @Override
            public <A> Kind<ListKind.Witness, A> apply(Kind<IdKind.Witness, A> fa) {
              return LIST.widen(Collections.singletonList(ID.narrow(fa).value()));
            }
          };
      Free<IdKind.Witness, String> program =
          new Free.Ap<>(FreeAp.<IdKind.Witness, String>lift(ID.widen(Id.of(null))));

      List<String> result = LIST.narrow(program.foldMap(toNullableList, Instances.monad(list())));

      assertThat(result).containsExactly((String) null);
    }

    @Test
    @DisplayName("the steps after an Ap run on its result")
    void afterAp() {
      FreeAp<IdKind.Witness, Integer> both =
          FreeAp.lift(ID.widen(Id.of(2))).map2(FreeAp.lift(ID.widen(Id.of(3))), Integer::sum);
      Free<IdKind.Witness, Integer> program = new Free.Ap<>(both).flatMap(n -> Free.pure(n * 10));

      Integer result = ID.narrow(program.foldMap(TO_ID, Instances.monad(id()))).value();

      assertThat(result).isEqualTo(50);
    }
  }

  @Nested
  @DisplayName("StepInspectors fast path, fallback, and edge cases")
  class StepInspectorsIntegration {

    private static @Nullable Object unwrapPure(Kind<IdKind.Witness, ?> fa) {
      Object value = ID.narrow(fa).value();
      return value instanceof Free.Pure<?, ?> pure ? pure.value() : value;
    }

    @Test
    @DisplayName("non-opting CountingMaps uses probe fallback and stays stack-safe at 100k steps")
    void nonOptingCountingMapsFallback() {
      CountingMaps<IdKind.Witness> counting = new CountingMaps<>(Instances.monad(id()));

      Kind<IdKind.Witness, Integer> result = countdown(DEPTH).foldMap(TO_ID, counting);

      assertThat(ID.narrow(result).value()).isEqualTo(DEPTH);
      assertThat(counting.maps).isEqualTo(1 + DEPTH);

      CountingMaps<WriterKind.Witness<Integer>> countingWriter =
          new CountingMaps<>(Instances.writer(Monoids.integerAddition()));
      Natural<IdKind.Witness, WriterKind.Witness<Integer>> toLoggedWriter =
          new Natural<>() {
            @Override
            public <A> Kind<WriterKind.Witness<Integer>, A> apply(Kind<IdKind.Witness, A> fa) {
              return WRITER.widen(Writer.of(1, ID.narrow(fa).value()));
            }
          };
      Writer<Integer, String> writerResult =
          WRITER.narrow(twoSteps().foldMap(toLoggedWriter, countingWriter));
      assertThatWriter(writerResult).hasLog(2).hasValue("ab");
      assertThat(countingWriter.maps).isEqualTo(1 + 2);
    }

    @Test
    @DisplayName("empty Writer log avoids Monoid.combine calls and Free.Ap preserves Writer log")
    void writerEmptyLogAndAp() {
      AtomicInteger combines = new AtomicInteger();
      Monoid<Integer> countingMonoid =
          new Monoid<>() {
            @Override
            public Integer empty() {
              return 0;
            }

            @Override
            public Integer combine(Integer a, Integer b) {
              combines.incrementAndGet();
              return a + b;
            }
          };
      Natural<IdKind.Witness, WriterKind.Witness<Integer>> zeroLogWriter =
          new Natural<>() {
            @Override
            public <A> Kind<WriterKind.Witness<Integer>, A> apply(Kind<IdKind.Witness, A> fa) {
              return WRITER.widen(Writer.of(0, ID.narrow(fa).value()));
            }
          };

      Writer<Integer, Integer> emptyResult =
          WRITER.narrow(countdown(100).foldMap(zeroLogWriter, Instances.writer(countingMonoid)));

      assertThat(emptyResult.value()).isEqualTo(100);
      assertThat(emptyResult.log()).isZero();
      assertThat(combines.get()).isZero();

      Natural<IdKind.Witness, WriterKind.Witness<List<String>>> listWriter =
          new Natural<>() {
            @Override
            public <A> Kind<WriterKind.Witness<List<String>>, A> apply(Kind<IdKind.Witness, A> fa) {
              return WRITER.widen(
                  Writer.of(List.of("step-" + unwrapPure(fa)), ID.narrow(fa).value()));
            }
          };
      FreeAp<IdKind.Witness, Integer> both =
          FreeAp.lift(ID.widen(Id.of(2))).map2(FreeAp.lift(ID.widen(Id.of(3))), Integer::sum);
      Free<IdKind.Witness, Integer> program =
          new Free.Ap<>(both).flatMap(sum -> step("x").map(_ -> sum));

      Writer<List<String>, Integer> apResult =
          WRITER.narrow(program.foldMap(listWriter, Instances.writer(Monoids.list())));

      assertThat(apResult.value()).isEqualTo(5);
      assertThat(apResult.log()).containsExactly("step-2", "step-3", "step-x");
    }

    @Test
    @DisplayName(
        "strict monads handle Optional, Validated, NonEmptyList, CompletableFuture, and Left")
    void strictMonadVariants() {
      Natural<IdKind.Witness, OptionalKind.Witness> toOptional =
          new Natural<>() {
            @Override
            public <A> Kind<OptionalKind.Witness, A> apply(Kind<IdKind.Witness, A> fa) {
              return OPTIONAL.widen(
                  "trigger".equals(unwrapPure(fa))
                      ? Optional.empty()
                      : Optional.ofNullable(ID.narrow(fa).value()));
            }
          };
      Optional<String> presentOpt =
          OPTIONAL.narrow(twoSteps().foldMap(toOptional, Instances.monad(optional())));
      Optional<String> emptyOpt =
          OPTIONAL.narrow(
              step("trigger").map(s -> s + "!").foldMap(toOptional, Instances.monad(optional())));
      assertThat(presentOpt).contains("ab");
      assertThat(emptyOpt).isEmpty();

      Natural<IdKind.Witness, ValidatedKind.Witness<String>> toValidated =
          new Natural<>() {
            @Override
            public <A> Kind<ValidatedKind.Witness<String>, A> apply(Kind<IdKind.Witness, A> fa) {
              return VALIDATED.widen(
                  "trigger".equals(unwrapPure(fa))
                      ? Validated.invalid("missing")
                      : Validated.valid(ID.narrow(fa).value()));
            }
          };
      Validated<String, String> valid =
          VALIDATED.narrow(
              twoSteps().foldMap(toValidated, Instances.validated(Semigroups.first())));
      Validated<String, String> invalid =
          VALIDATED.narrow(
              step("trigger")
                  .map(s -> s + "!")
                  .foldMap(toValidated, Instances.validated(Semigroups.first())));
      assertThat(valid).isEqualTo(Validated.valid("ab"));
      assertThat(invalid).isEqualTo(Validated.invalid("missing"));

      Natural<IdKind.Witness, NonEmptyListKind.Witness> toNel =
          new Natural<>() {
            @Override
            public <A> Kind<NonEmptyListKind.Witness, A> apply(Kind<IdKind.Witness, A> fa) {
              return NON_EMPTY_LIST.widen(NonEmptyList.single(ID.narrow(fa).value()));
            }
          };
      NonEmptyList<Integer> deepNel =
          NON_EMPTY_LIST.narrow(countdown(DEPTH).foldMap(toNel, Instances.monad(nonEmptyList())));
      assertThat(deepNel.head()).isEqualTo(DEPTH);
      assertThat(deepNel.tail()).isEmpty();

      AtomicInteger tailCalls = new AtomicInteger();
      Natural<IdKind.Witness, EitherKind.Witness<String>> toEither =
          new Natural<>() {
            @Override
            public <A> Kind<EitherKind.Witness<String>, A> apply(Kind<IdKind.Witness, A> fa) {
              return EITHER.widen(
                  "trigger".equals(unwrapPure(fa))
                      ? Either.left("stopped")
                      : Either.right(ID.narrow(fa).value()));
            }
          };
      Either<String, String> shortCircuited =
          EITHER.narrow(
              step("trigger")
                  .map(
                      s -> {
                        tailCalls.incrementAndGet();
                        return s;
                      })
                  .foldMap(toEither, Instances.monad(either())));
      assertThatEither(shortCircuited).isLeft().hasLeft("stopped");
      assertThat(tailCalls.get()).isZero();
    }

    @Test
    @DisplayName("CompletableFuture handles completed, null, failed, pending, and 100k chains")
    void completableFutureVariants() {
      Natural<IdKind.Witness, CompletableFutureKind.Witness> completed =
          new Natural<>() {
            @Override
            public <A> Kind<CompletableFutureKind.Witness, A> apply(Kind<IdKind.Witness, A> fa) {
              return FUTURE.widen(CompletableFuture.completedFuture(ID.narrow(fa).value()));
            }
          };
      CompletableFuture<Integer> deepFuture =
          FUTURE.narrow(countdown(DEPTH).foldMap(completed, Instances.monad(completableFuture())));
      assertThat(deepFuture.join()).isEqualTo(DEPTH);

      Free<IdKind.Witness, String> apNullProgram =
          new Free.Ap<>(FreeAp.<IdKind.Witness, String>lift(ID.widen(Id.of(null))));
      CompletableFuture<String> nullableFuture =
          FUTURE.narrow(apNullProgram.foldMap(completed, Instances.monad(completableFuture())));
      assertThat(nullableFuture.join()).isNull();

      CompletableFuture<String> pendingSource = new CompletableFuture<>();
      CompletableFuture<String> pendingOut =
          FUTURE.narrow(
              Free.liftF(FUTURE.widen(pendingSource), Instances.functor(completableFuture()))
                  .map(s -> s + "-done")
                  .foldMap(Natural.identity(), Instances.monad(completableFuture())));
      assertThat(pendingSource.isDone()).isFalse();
      assertThat(pendingOut.isDone()).isFalse();
      pendingSource.complete("ok");
      assertThat(pendingOut.join()).isEqualTo("ok-done");

      Natural<IdKind.Witness, CompletableFutureKind.Witness> failedNat =
          new Natural<>() {
            @Override
            public <A> Kind<CompletableFutureKind.Witness, A> apply(Kind<IdKind.Witness, A> fa) {
              return FUTURE.widen(
                  CompletableFuture.failedFuture(new IllegalStateException("failed-step")));
            }
          };
      CompletableFuture<String> failedOut =
          FUTURE.narrow(step("ignored").foldMap(failedNat, Instances.monad(completableFuture())));
      assertThat(failedOut).isCompletedExceptionally();
    }

    @Test
    @DisplayName("lazy monads and transformers remain deferred during foldMap")
    void lazyMonadsStayDeferred() throws Throwable {
      AtomicInteger executions = new AtomicInteger();

      Natural<IdKind.Witness, LazyKind.Witness> toLazy =
          new Natural<>() {
            @Override
            public <A> Kind<LazyKind.Witness, A> apply(Kind<IdKind.Witness, A> fa) {
              return LAZY.widen(
                  Lazy.defer(
                      () -> {
                        executions.incrementAndGet();
                        return ID.narrow(fa).value();
                      }));
            }
          };
      Lazy<String> lazy = LAZY.narrow(twoSteps().foldMap(toLazy, Instances.monad(lazy())));
      assertThat(executions.get()).isZero();
      assertThat(lazy.force()).isEqualTo("ab");
      assertThat(executions.get()).isEqualTo(2);

      executions.set(0);
      Natural<IdKind.Witness, ReaderKind.Witness<String>> toReader =
          new Natural<>() {
            @Override
            public <A> Kind<ReaderKind.Witness<String>, A> apply(Kind<IdKind.Witness, A> fa) {
              return READER.widen(
                  Reader.of(
                      env -> {
                        executions.incrementAndGet();
                        return ID.narrow(fa).value();
                      }));
            }
          };
      Reader<String, String> reader =
          READER.narrow(twoSteps().foldMap(toReader, Instances.monad(reader())));
      assertThat(executions.get()).isZero();
      assertThat(reader.run("env")).isEqualTo("ab");
      assertThat(executions.get()).isEqualTo(2);

      executions.set(0);
      Natural<IdKind.Witness, StreamKind.Witness> toStream =
          new Natural<>() {
            @Override
            public <A> Kind<StreamKind.Witness, A> apply(Kind<IdKind.Witness, A> fa) {
              return STREAM.widen(
                  Stream.generate(
                          () -> {
                            executions.incrementAndGet();
                            return ID.narrow(fa).value();
                          })
                      .limit(1));
            }
          };
      Stream<String> stream =
          STREAM.narrow(twoSteps().foldMap(toStream, Instances.monad(stream())));
      assertThat(executions.get()).isZero();
      assertThat(stream.toList()).containsExactly("ab");
      assertThat(executions.get()).isEqualTo(2);

      executions.set(0);
      Natural<IdKind.Witness, VStreamKind.Witness> toVStream =
          new Natural<>() {
            @Override
            public <A> Kind<VStreamKind.Witness, A> apply(Kind<IdKind.Witness, A> fa) {
              return VSTREAM.widen(
                  VStream.defer(
                      () -> {
                        executions.incrementAndGet();
                        return VStream.of(ID.narrow(fa).value());
                      }));
            }
          };
      VStream<String> vstream =
          VSTREAM.narrow(twoSteps().foldMap(toVStream, Instances.monad(vstream())));
      assertThat(executions.get()).isZero();
      assertThat(vstream.toList().run()).containsExactly("ab");
      assertThat(executions.get()).isEqualTo(2);

      executions.set(0);
      Natural<IdKind.Witness, ContextKind.Witness<String>> toContext =
          new Natural<>() {
            @Override
            public <A> Kind<ContextKind.Witness<String>, A> apply(Kind<IdKind.Witness, A> fa) {
              return CONTEXT.widen(
                  Context.<String, String>succeed("ignored")
                      .map(
                          _ -> {
                            executions.incrementAndGet();
                            return ID.narrow(fa).value();
                          }));
            }
          };
      Context<String, String> context =
          CONTEXT.narrow(twoSteps().foldMap(toContext, Instances.monad(context())));
      assertThat(executions.get()).isZero();
      assertThat(context.run()).isEqualTo("ab");
      assertThat(executions.get()).isEqualTo(2);

      executions.set(0);
      Natural<IdKind.Witness, TrampolineKind.Witness> toTrampoline =
          new Natural<>() {
            @Override
            public <A> Kind<TrampolineKind.Witness, A> apply(Kind<IdKind.Witness, A> fa) {
              return TRAMPOLINE.widen(
                  Trampoline.defer(
                      () -> {
                        executions.incrementAndGet();
                        return Trampoline.done(ID.narrow(fa).value());
                      }));
            }
          };
      Trampoline<String> trampoline =
          TRAMPOLINE.narrow(twoSteps().foldMap(toTrampoline, Instances.monad(trampoline())));
      assertThat(executions.get()).isZero();
      assertThat(trampoline.run()).isEqualTo("ab");
      assertThat(executions.get()).isEqualTo(2);

      executions.set(0);
      Natural<IdKind.Witness, ReaderTKind.Witness<IdKind.Witness, String>> toReaderT =
          new Natural<>() {
            @Override
            public <A> Kind<ReaderTKind.Witness<IdKind.Witness, String>, A> apply(
                Kind<IdKind.Witness, A> fa) {
              return READER_T.widen(
                  ReaderT.of(
                      _ -> {
                        executions.incrementAndGet();
                        return ID.widen(Id.of(ID.narrow(fa).value()));
                      }));
            }
          };
      ReaderT<IdKind.Witness, String, String> readerT =
          READER_T.narrow(twoSteps().foldMap(toReaderT, Instances.readerT(Instances.monad(id()))));
      assertThat(executions.get()).isZero();
      assertThat(ID.narrow(readerT.run().apply("env")).value()).isEqualTo("ab");
      assertThat(executions.get()).isEqualTo(2);

      executions.set(0);
      Natural<IdKind.Witness, StateTKind.Witness<Integer, IdKind.Witness>> toStateT =
          new Natural<>() {
            @Override
            public <A> Kind<StateTKind.Witness<Integer, IdKind.Witness>, A> apply(
                Kind<IdKind.Witness, A> fa) {
              return STATE_T.widen(
                  StateT.create(
                      s -> {
                        executions.incrementAndGet();
                        return ID.widen(Id.of(StateTuple.of(s + 1, ID.narrow(fa).value())));
                      }));
            }
          };
      StateT<Integer, IdKind.Witness, String> stateT =
          STATE_T.narrow(twoSteps().foldMap(toStateT, Instances.stateT(Instances.monad(id()))));
      assertThat(executions.get()).isZero();
      StateTuple<Integer, String> tuple = ID.narrow(stateT.runStateT(0)).value();
      assertThat(tuple.value()).isEqualTo("ab");
      assertThat(tuple.state()).isEqualTo(2);
      assertThat(executions.get()).isEqualTo(2);
    }

    @Test
    @DisplayName(
        "transformers preserve outer context across Left, absence, recovery, and 100k steps")
    void transformerContextPreservationAndStackSafety() {
      Monad<WriterKind.Witness<List<String>>> outerWriter = Instances.writer(Monoids.list());
      MonadError<EitherTKind.Witness<WriterKind.Witness<List<String>>, String>, String>
          eitherOverWriter = Instances.eitherT(outerWriter);

      Natural<IdKind.Witness, EitherTKind.Witness<WriterKind.Witness<List<String>>, String>>
          toEitherT =
              new Natural<>() {
                @Override
                public <A>
                    Kind<EitherTKind.Witness<WriterKind.Witness<List<String>>, String>, A> apply(
                        Kind<IdKind.Witness, A> fa) {
                  Object v = unwrapPure(fa);
                  if ("fail".equals(v)) {
                    return EITHER_T.widen(
                        EitherT.fromKind(
                            WRITER.widen(Writer.of(List.of("fail"), Either.left("e")))));
                  }
                  return EITHER_T.widen(
                      EitherT.fromKind(
                          WRITER.widen(
                              Writer.of(List.of("ok:" + v), Either.right(ID.narrow(fa).value())))));
                }
              };

      Free<IdKind.Witness, String> recoveredProgram =
          step("a")
              .flatMap(_ -> step("fail"))
              .flatMap(_ -> step("skipped"))
              .handleError(String.class, err -> step("recovered-" + err));

      EitherT<WriterKind.Witness<List<String>>, String, String> recovered =
          EITHER_T.narrow(recoveredProgram.foldMap(toEitherT, eitherOverWriter));
      assertThatWriter(WRITER.narrow(recovered.value()))
          .hasLog(List.of("ok:a", "fail", "ok:recovered-e"))
          .hasValue(Either.right("recovered-e"));

      Natural<IdKind.Witness, MaybeTKind.Witness<WriterKind.Witness<List<String>>>> toMaybeT =
          new Natural<>() {
            @Override
            public <A> Kind<MaybeTKind.Witness<WriterKind.Witness<List<String>>>, A> apply(
                Kind<IdKind.Witness, A> fa) {
              Object v = unwrapPure(fa);
              return MAYBE_T.widen(
                  MaybeT.fromKind(
                      WRITER.widen(
                          Writer.of(
                              List.of("fail".equals(v) ? "none" : "just:" + v),
                              "fail".equals(v)
                                  ? Maybe.nothing()
                                  : Maybe.just(ID.narrow(fa).value())))));
            }
          };
      MaybeT<WriterKind.Witness<List<String>>, String> maybeT =
          MAYBE_T.narrow(
              step("a")
                  .flatMap(_ -> step("fail"))
                  .flatMap(_ -> step("skipped"))
                  .foldMap(toMaybeT, Instances.maybeT(outerWriter)));
      assertThatWriter(WRITER.narrow(maybeT.value()))
          .hasLog(List.of("just:a", "none"))
          .hasValue(Maybe.nothing());

      Natural<IdKind.Witness, OptionalTKind.Witness<WriterKind.Witness<List<String>>>> toOptionalT =
          new Natural<>() {
            @Override
            public <A> Kind<OptionalTKind.Witness<WriterKind.Witness<List<String>>>, A> apply(
                Kind<IdKind.Witness, A> fa) {
              Object v = unwrapPure(fa);
              return OPTIONAL_T.widen(
                  OptionalT.fromKind(
                      WRITER.widen(
                          Writer.of(
                              List.of("fail".equals(v) ? "empty" : "some:" + v),
                              "fail".equals(v)
                                  ? Optional.empty()
                                  : Optional.ofNullable(ID.narrow(fa).value())))));
            }
          };
      OptionalT<WriterKind.Witness<List<String>>, String> optionalT =
          OPTIONAL_T.narrow(
              step("a")
                  .flatMap(_ -> step("fail"))
                  .flatMap(_ -> step("skipped"))
                  .foldMap(toOptionalT, Instances.optionalT(outerWriter)));
      assertThatWriter(WRITER.narrow(optionalT.value()))
          .hasLog(List.of("some:a", "empty"))
          .hasValue(Optional.empty());

      Natural<IdKind.Witness, WriterTKind.Witness<EitherKind.Witness<String>, String>>
          toWriterOverEither =
              new Natural<>() {
                @Override
                public <A> Kind<WriterTKind.Witness<EitherKind.Witness<String>, String>, A> apply(
                    Kind<IdKind.Witness, A> fa) {
                  Object v = unwrapPure(fa);
                  return WRITER_T.widen(
                      WriterT.fromKind(
                          EITHER.widen(
                              "fail".equals(v)
                                  ? Either.left("boom")
                                  : Either.right(new Pair<>(ID.narrow(fa).value(), v + ";")))));
                }
              };
      WriterT<EitherKind.Witness<String>, String, String> writerOverEither =
          WRITER_T.narrow(
              step("a")
                  .flatMap(_ -> step("fail"))
                  .foldMap(
                      toWriterOverEither,
                      Instances.writerT(Instances.monad(either()), Monoids.string())));
      assertThatEither(EITHER.narrow(writerOverEither.run())).isLeft().hasLeft("boom");

      CountingMaps<IdKind.Witness> countingOuter = new CountingMaps<>(Instances.monad(id()));
      Natural<IdKind.Witness, EitherTKind.Witness<IdKind.Witness, String>> toEitherOverId =
          new Natural<>() {
            @Override
            public <A> Kind<EitherTKind.Witness<IdKind.Witness, String>, A> apply(
                Kind<IdKind.Witness, A> fa) {
              return EITHER_T.widen(
                  EitherT.fromKind(ID.widen(Id.of(Either.right(ID.narrow(fa).value())))));
            }
          };
      EitherT<IdKind.Witness, String, Integer> deepEitherT =
          EITHER_T.narrow(
              countdown(DEPTH).foldMap(toEitherOverId, Instances.eitherT(countingOuter)));
      assertThatEither(ID.narrow(deepEitherT.value()).value()).isRight().hasRight(DEPTH);
      assertThat(countingOuter.maps).isEqualTo(1 + DEPTH);

      Monad<WriterKind.Witness<Integer>> intWriter = Instances.writer(Monoids.integerAddition());
      Natural<IdKind.Witness, EitherTKind.Witness<WriterKind.Witness<Integer>, String>>
          toDeepEitherOverWriter =
              new Natural<>() {
                @Override
                public <A> Kind<EitherTKind.Witness<WriterKind.Witness<Integer>, String>, A> apply(
                    Kind<IdKind.Witness, A> fa) {
                  return EITHER_T.widen(
                      EitherT.fromKind(
                          WRITER.widen(Writer.of(1, Either.right(ID.narrow(fa).value())))));
                }
              };
      EitherT<WriterKind.Witness<Integer>, String, Integer> deepEitherWriter =
          EITHER_T.narrow(
              countdown(DEPTH).foldMap(toDeepEitherOverWriter, Instances.eitherT(intWriter)));
      assertThatWriter(WRITER.narrow(deepEitherWriter.value()))
          .hasLog(DEPTH)
          .hasValue(Either.right(DEPTH));
    }

    @Test
    @DisplayName(
        "subclasses overriding of/map/flatMap are excluded from StepInspectors and fall back to"
            + " probe")
    void subclassOverridesFallbackSafely() {
      class SubMapIdMonad extends IdMonad {
        int maps;

        @Override
        public <A, B> Kind<IdKind.Witness, B> map(
            Function<? super A, ? extends B> f, Kind<IdKind.Witness, A> fa) {
          maps++;
          return super.map(f, fa);
        }
      }
      SubMapIdMonad subMapId = new SubMapIdMonad();
      assertThat(ID.narrow(countdown(50).foldMap(TO_ID, subMapId)).value()).isEqualTo(50);
      assertThat(subMapId.maps).isEqualTo(1 + 50);

      class SubOfIdMonad extends IdMonad {
        int ofs;

        @Override
        public <A> Kind<IdKind.Witness, A> of(@Nullable A a) {
          ofs++;
          return super.of(a);
        }
      }
      SubOfIdMonad subOfId = new SubOfIdMonad();
      assertThat(ID.narrow(countdown(10).foldMap(TO_ID, subOfId)).value()).isEqualTo(10);
      // 1 in isStrict + 10 in probe + 1 final Pure handing
      assertThat(subOfId.ofs).isEqualTo(12);

      class SubFlatMapWriterMonad extends WriterMonad<List<String>> {
        int flatMaps;

        SubFlatMapWriterMonad() {
          super(Monoids.list());
        }

        @Override
        public <A, B> Kind<WriterKind.Witness<List<String>>, B> flatMap(
            Function<? super A, ? extends Kind<WriterKind.Witness<List<String>>, B>> f,
            Kind<WriterKind.Witness<List<String>>, A> ma) {
          flatMaps++;
          return super.flatMap(f, ma);
        }
      }
      SubFlatMapWriterMonad subFlatMapWriter = new SubFlatMapWriterMonad();
      Writer<List<String>, String> writerResult =
          WRITER.narrow(twoSteps().foldMap(TO_WRITER, subFlatMapWriter));
      assertThatWriter(writerResult).hasLog(List.of("ran a", "ran b")).hasValue("ab");
      assertThat(subFlatMapWriter.flatMaps).isEqualTo(2);

      // Subclass overriding flatMap without inspectStep is also respected inside a transformer.
      class SubFlatMapIdMonad extends IdMonad {
        int flatMaps;

        @Override
        public <A, B> Kind<IdKind.Witness, B> flatMap(
            Function<? super A, ? extends Kind<IdKind.Witness, B>> f, Kind<IdKind.Witness, A> ma) {
          flatMaps++;
          return super.flatMap(f, ma);
        }
      }
      SubFlatMapIdMonad outerSubFlatMap = new SubFlatMapIdMonad();
      Natural<IdKind.Witness, WriterTKind.Witness<IdKind.Witness, String>> toWriterOverFlatMapId =
          new Natural<>() {
            @Override
            public <A> Kind<WriterTKind.Witness<IdKind.Witness, String>, A> apply(
                Kind<IdKind.Witness, A> fa) {
              return WRITER_T.widen(WriterT.writer(outerSubFlatMap, ID.narrow(fa).value(), "log;"));
            }
          };
      WriterT<IdKind.Witness, String, String> writerTFlatMapResult =
          WRITER_T.narrow(
              twoSteps()
                  .foldMap(
                      toWriterOverFlatMapId,
                      new WriterTMonad<>(outerSubFlatMap, Monoids.string())));
      Pair<String, String> flatMapPair = ID.narrow(writerTFlatMapResult.run()).value();
      assertThat(flatMapPair.first()).isEqualTo("ab");
      assertThat(flatMapPair.second()).isEqualTo("log;log;");
      assertThat(outerSubFlatMap.flatMaps).isPositive();

      // Transformer wrapping a map-overriding subclass delegates through flatMap/map instead of
      // bypassing it.
      SubMapIdMonad outerSubMap = new SubMapIdMonad();
      Natural<IdKind.Witness, EitherTKind.Witness<IdKind.Witness, String>> toEitherOverId =
          new Natural<>() {
            @Override
            public <A> Kind<EitherTKind.Witness<IdKind.Witness, String>, A> apply(
                Kind<IdKind.Witness, A> fa) {
              return EITHER_T.widen(EitherT.right(outerSubMap, ID.narrow(fa).value()));
            }
          };
      EitherT<IdKind.Witness, String, String> eitherTResult =
          EITHER_T.narrow(twoSteps().foldMap(toEitherOverId, new EitherTMonad<>(outerSubMap)));
      assertThatEither(ID.narrow(eitherTResult.value()).value()).isRight().hasRight("ab");
      assertThat(outerSubMap.maps).isGreaterThan(1);

      // Built-in Selective subclasses do not override of/map/flatMap and keep working directly.
      assertThat(ID.narrow(countdown(100).foldMap(TO_ID, IdSelective.instance())).value())
          .isEqualTo(100);
      assertThatEither(
              EITHER.narrow(twoSteps().foldMap(TO_RIGHT, EitherSelective.<String>instance())))
          .isRight()
          .hasRight("ab");
    }

    @Test
    @DisplayName("WriterT handles null output during Free.foldMap without NullPointerException")
    void writerTNullOutputInFoldMap() {
      Monoid<@Nullable String> nullSafeMonoid =
          new Monoid<>() {
            @Override
            public String empty() {
              return "";
            }

            @Override
            public String combine(@Nullable String a, @Nullable String b) {
              return (a == null ? "<null>" : a) + "|" + (b == null ? "<null>" : b);
            }
          };

      Natural<IdKind.Witness, WriterTKind.Witness<IdKind.Witness, String>> toNullableWriterT =
          new Natural<>() {
            @Override
            public <A> Kind<WriterTKind.Witness<IdKind.Witness, String>, A> apply(
                Kind<IdKind.Witness, A> fa) {
              Object v = unwrapPure(fa);
              String out = "a".equals(v) ? null : "non-null";
              return WRITER_T.widen(WriterT.writer(IdMonad.instance(), ID.narrow(fa).value(), out));
            }
          };

      WriterT<IdKind.Witness, String, String> result =
          WRITER_T.narrow(
              twoSteps()
                  .foldMap(
                      toNullableWriterT, new WriterTMonad<>(IdMonad.instance(), nullSafeMonoid)));
      Pair<String, String> pair = ID.narrow(result.run()).value();
      assertThat(pair.first()).isEqualTo("ab");
      assertThat(pair.second()).isEqualTo("<null>|non-null|");
    }

    @Test
    @DisplayName("reentrant foldMap calls isolate inspection state, fallback, and laziness")
    void reentrantFoldMapIsolation() {
      CountingMaps<IdKind.Witness> innerCounting = new CountingMaps<>(Instances.monad(id()));
      List<IO<String>> deferredInnerIos = new ArrayList<>();

      Natural<IdKind.Witness, WriterKind.Witness<List<String>>> outerTransform =
          new Natural<>() {
            @Override
            public <A> Kind<WriterKind.Witness<List<String>>, A> apply(Kind<IdKind.Witness, A> fa) {
              // Reentrant non-opting foldMap inside Natural.apply
              Integer innerCount = ID.narrow(countdown(5).foldMap(TO_ID, innerCounting)).value();
              // Reentrant lazy foldMap inside Natural.apply
              IO<String> innerIo = IO_OP.narrow(twoSteps().foldMap(TO_IO, Instances.monad(io())));
              deferredInnerIos.add(innerIo);
              return WRITER.widen(Writer.of(List.of("outer:" + innerCount), ID.narrow(fa).value()));
            }
          };

      Free<IdKind.Witness, String> outerProgram =
          step("x")
              .flatMap(
                  x -> {
                    // Reentrant strict built-in monad foldMap inside continuation
                    Either<String, String> innerEither =
                        EITHER.narrow(twoSteps().foldMap(TO_RIGHT, Instances.monad(either())));
                    return step(x + "-" + innerEither.getRight());
                  });

      Writer<List<String>, String> outerResult =
          WRITER.narrow(outerProgram.foldMap(outerTransform, Instances.writer(Monoids.list())));

      assertThatWriter(outerResult).hasLog(List.of("outer:5", "outer:5")).hasValue("x-ab");
      // Each of the 2 inner countdown(5) calls did 1 (isStrict) + 5 (probe) = 6 map calls
      assertThat(innerCounting.maps).isEqualTo(12);
      assertThat(deferredInnerIos).hasSize(2);
      assertThat(deferredInnerIos.get(0).unsafeRunSync()).isEqualTo("ab");
      assertThat(deferredInnerIos.get(1).unsafeRunSync()).isEqualTo("ab");
    }

    @Test
    @DisplayName(
        "three nested transformer layers sequence logs, recovery, and short-circuiting without"
            + " per-step map calls")
    void threeLayerNestedTransformerEndToEnd() {
      class OptedInCountingIdMonad extends IdMonad {
        int maps;

        @Override
        public <A, B> Kind<IdKind.Witness, B> map(
            Function<? super A, ? extends B> f, Kind<IdKind.Witness, A> fa) {
          maps++;
          return super.map(f, fa);
        }
      }

      OptedInCountingIdMonad baseId = new OptedInCountingIdMonad();
      WriterTMonad<IdKind.Witness, List<String>> writerLayer =
          new WriterTMonad<>(baseId, Monoids.list());
      MaybeTMonad<WriterTKind.Witness<IdKind.Witness, List<String>>> maybeLayer =
          new MaybeTMonad<>(writerLayer);
      EitherTMonad<MaybeTKind.Witness<WriterTKind.Witness<IdKind.Witness, List<String>>>, String>
          topMonad = new EitherTMonad<>(maybeLayer);

      Natural<
              IdKind.Witness,
              EitherTKind.Witness<
                  MaybeTKind.Witness<WriterTKind.Witness<IdKind.Witness, List<String>>>, String>>
          toThreeLayer =
              new Natural<>() {
                @Override
                public <A>
                    Kind<
                            EitherTKind.Witness<
                                MaybeTKind.Witness<
                                    WriterTKind.Witness<IdKind.Witness, List<String>>>,
                                String>,
                            A>
                        apply(Kind<IdKind.Witness, A> fa) {
                  Object v = unwrapPure(fa);
                  Maybe<Either<String, A>> payload;
                  List<String> log;
                  if ("left".equals(v)) {
                    payload = Maybe.just(Either.left("boom"));
                    log = List.of("left");
                  } else if ("none".equals(v)) {
                    payload = Maybe.nothing();
                    log = List.of("none");
                  } else if ("quiet".equals(v)) {
                    payload = Maybe.just(Either.right(ID.narrow(fa).value()));
                    log = List.of();
                  } else {
                    payload = Maybe.just(Either.right(ID.narrow(fa).value()));
                    log = List.of("ok:" + v);
                  }
                  return EITHER_T.widen(
                      EitherT.fromKind(
                          MAYBE_T.widen(
                              MaybeT.fromKind(
                                  WRITER_T.widen(WriterT.writer(baseId, payload, log))))));
                }
              };

      // 20-step empty-log chain preserves value and empty log via transformer fallback.
      Natural<
              IdKind.Witness,
              EitherTKind.Witness<
                  MaybeTKind.Witness<WriterTKind.Witness<IdKind.Witness, List<String>>>, String>>
          toThreeLayerOnly =
              new Natural<>() {
                @Override
                public <A>
                    Kind<
                            EitherTKind.Witness<
                                MaybeTKind.Witness<
                                    WriterTKind.Witness<IdKind.Witness, List<String>>>,
                                String>,
                            A>
                        apply(Kind<IdKind.Witness, A> fa) {
                  return EITHER_T.widen(
                      EitherT.fromKind(
                          MAYBE_T.widen(
                              MaybeT.fromKind(
                                  WRITER_T.widen(
                                      WriterT.writer(
                                          baseId,
                                          Maybe.just(Either.right(ID.narrow(fa).value())),
                                          List.of()))))));
                }
              };
      EitherT<
              MaybeTKind.Witness<WriterTKind.Witness<IdKind.Witness, List<String>>>,
              String,
              Integer>
          deepResult = EITHER_T.narrow(countdown(20).foldMap(toThreeLayerOnly, topMonad));
      WriterT<IdKind.Witness, List<String>, Maybe<Either<String, Integer>>> deepWriterT =
          WRITER_T.narrow(MAYBE_T.narrow(deepResult.value()).value());
      Pair<Maybe<Either<String, Integer>>, List<String>> deepPair =
          ID.narrow(deepWriterT.run()).value();

      assertThat(deepPair.first()).isEqualTo(Maybe.just(Either.right(20)));
      assertThat(deepPair.second()).isEmpty();
      assertThat(baseId.maps).isGreaterThanOrEqualTo(1);

      Free<IdKind.Witness, String> recoveredProgram =
          step("a")
              .flatMap(_ -> step("quiet"))
              .flatMap(_ -> step("left"))
              .flatMap(_ -> step("skipped"))
              .handleError(String.class, err -> step("fixed-" + err));

      EitherT<MaybeTKind.Witness<WriterTKind.Witness<IdKind.Witness, List<String>>>, String, String>
          recoveredResult = EITHER_T.narrow(recoveredProgram.foldMap(toThreeLayer, topMonad));
      WriterT<IdKind.Witness, List<String>, Maybe<Either<String, String>>> recoveredWriterT =
          WRITER_T.narrow(MAYBE_T.narrow(recoveredResult.value()).value());
      Pair<Maybe<Either<String, String>>, List<String>> recoveredPair =
          ID.narrow(recoveredWriterT.run()).value();

      assertThat(recoveredPair.first()).isEqualTo(Maybe.just(Either.right("fixed-boom")));
      assertThat(recoveredPair.second()).containsExactly("ok:a", "left", "ok:fixed-boom");

      Free<IdKind.Witness, String> absentProgram =
          step("a").flatMap(_ -> step("none")).flatMap(_ -> step("skipped"));
      EitherT<MaybeTKind.Witness<WriterTKind.Witness<IdKind.Witness, List<String>>>, String, String>
          absentResult = EITHER_T.narrow(absentProgram.foldMap(toThreeLayer, topMonad));
      WriterT<IdKind.Witness, List<String>, Maybe<Either<String, String>>> absentWriterT =
          WRITER_T.narrow(MAYBE_T.narrow(absentResult.value()).value());
      Pair<Maybe<Either<String, String>>, List<String>> absentPair =
          ID.narrow(absentWriterT.run()).value();

      assertThat(absentPair.first()).isEqualTo(Maybe.nothing());
      assertThat(absentPair.second()).containsExactly("ok:a", "none");
    }

    @Test
    @DisplayName("subclasses overriding ap or handleErrorWith fall back safely and keep overrides")
    void apAndHandleErrorWithSubclassOverridesRemainActive() {
      class SubApAndHandleErrorEitherMonad extends EitherMonad<String> {
        int aps;
        int handleErrors;
        int maps;

        @Override
        public <A, B> Kind<EitherKind.Witness<String>, B> ap(
            Kind<EitherKind.Witness<String>, ? extends Function<A, B>> ffKind,
            Kind<EitherKind.Witness<String>, A> faKind) {
          aps++;
          return super.ap(ffKind, faKind);
        }

        @Override
        public <A> Kind<EitherKind.Witness<String>, A> handleErrorWith(
            Kind<EitherKind.Witness<String>, A> ma,
            Function<? super String, ? extends Kind<EitherKind.Witness<String>, A>> handler) {
          handleErrors++;
          return super.handleErrorWith(ma, handler);
        }

        @Override
        public <A, B> Kind<EitherKind.Witness<String>, B> map(
            Function<? super A, ? extends B> f, Kind<EitherKind.Witness<String>, A> fa) {
          maps++;
          return super.map(f, fa);
        }
      }

      SubApAndHandleErrorEitherMonad customEither = new SubApAndHandleErrorEitherMonad();
      FreeAp<IdKind.Witness, Integer> apNode =
          FreeAp.lift(ID.widen(Id.of(2))).map2(FreeAp.lift(ID.widen(Id.of(3))), Integer::sum);
      Free<IdKind.Witness, Integer> apProgram =
          new Free.Ap<>(apNode).flatMap(sum -> step("x").map(_ -> sum * 10));

      assertThatEither(EITHER.narrow(apProgram.foldMap(TO_RIGHT, customEither)))
          .isRight()
          .hasRight(50);
      assertThat(customEither.aps).isEqualTo(2);
      // Subclass falls back to probe (1 isStrict + 2 FreeAp maps + 2 probe maps).
      assertThat(customEither.maps).isEqualTo(5);

      Natural<IdKind.Witness, EitherKind.Witness<String>> toFailingRight =
          new Natural<>() {
            @Override
            public <A> Kind<EitherKind.Witness<String>, A> apply(Kind<IdKind.Witness, A> fa) {
              return EITHER.widen(
                  "fail".equals(unwrapPure(fa))
                      ? Either.left("boom")
                      : Either.right(ID.narrow(fa).value()));
            }
          };

      Free<IdKind.Witness, String> recoveredProgram =
          step("a")
              .flatMap(_ -> step("fail"))
              .handleError(String.class, err -> step("recovered-" + err));
      Free<IdKind.Witness, String> allRightProgram =
          step("a")
              .flatMap(a -> step(a + "b"))
              .handleError(String.class, err -> step("unused-" + err));

      customEither.maps = 0;
      assertThatEither(EITHER.narrow(recoveredProgram.foldMap(toFailingRight, customEither)))
          .isRight()
          .hasRight("recovered-boom");
      assertThatEither(EITHER.narrow(allRightProgram.foldMap(toFailingRight, customEither)))
          .isRight()
          .hasRight("ab");
      assertThat(customEither.handleErrors).isEqualTo(2);
      assertThat(customEither.maps).isGreaterThanOrEqualTo(3);
    }

    @Test
    @DisplayName(
        "Cancelled CompletableFuture short-circuits via Defer without blocking or invoking"
            + " continuations")
    void cancelledCompletableFutureShortCircuitsCleanly() {
      CompletableFuture<Integer> cancelled = new CompletableFuture<>();
      cancelled.cancel(true);
      AtomicInteger continuations = new AtomicInteger();

      Natural<IdKind.Witness, CompletableFutureKind.Witness> toFuture =
          new Natural<>() {
            @Override
            public <A> Kind<CompletableFutureKind.Witness, A> apply(Kind<IdKind.Witness, A> fa) {
              Object raw = unwrapPure(fa);
              if ("cancel".equals(raw)) {
                @SuppressWarnings("unchecked")
                CompletableFuture<A> cancelledTyped = (CompletableFuture<A>) cancelled;
                return FUTURE.widen(cancelledTyped);
              }
              return FUTURE.widen(CompletableFuture.completedFuture(ID.narrow(fa).value()));
            }
          };

      Free<IdKind.Witness, String> program =
          step("ok")
              .flatMap(
                  first ->
                      step("cancel")
                          .flatMap(
                              second -> {
                                continuations.incrementAndGet();
                                return Free.pure(first + "-" + second);
                              }));

      CompletableFuture<String> result =
          FUTURE.narrow(program.foldMap(toFuture, CompletableFutureMonad.INSTANCE));
      assertThat(continuations.get()).isZero();
      assertThat(result.isCompletedExceptionally()).isTrue();
      assertThatThrownBy(result::join)
          .isInstanceOf(CompletionException.class)
          .hasCauseInstanceOf(CancellationException.class);

      // A terminal cancelled Ap step with no continuation returns the cancelled future directly.
      Free<IdKind.Witness, String> terminalCancel =
          new Free.Ap<>(FreeAp.lift(ID.widen(Id.of("cancel"))));
      CompletableFuture<String> terminalResult =
          FUTURE.narrow(terminalCancel.foldMap(toFuture, CompletableFutureMonad.INSTANCE));
      assertThat(terminalResult.isCancelled()).isTrue();
      assertThatThrownBy(terminalResult::join).isInstanceOf(CancellationException.class);
    }

    @Test
    @DisplayName(
        "Inherited intermediate of/map/flatMap overrides remain active directly and inside"
            + " transformers")
    void inheritedIntermediateSubclassOverridesRemainActiveEndToEnd() {
      class IntermediateOfIdMonad extends IdMonad {
        int ofs;

        @Override
        public <A> Kind<IdKind.Witness, A> of(@Nullable A value) {
          ofs++;
          return super.of(value);
        }
      }
      class LeafOfIdMonad extends IntermediateOfIdMonad {}

      class IntermediateMapIdMonad extends IdMonad {
        int maps;

        @Override
        public <A, B> Kind<IdKind.Witness, B> map(
            Function<? super A, ? extends B> f, Kind<IdKind.Witness, A> fa) {
          maps++;
          return super.map(f, fa);
        }
      }
      class LeafMapIdMonad extends IntermediateMapIdMonad {}

      class IntermediateFlatMapWriterMonad extends WriterMonad<String> {
        int flatMaps;

        IntermediateFlatMapWriterMonad() {
          super(Monoids.string());
        }

        @Override
        public <A, B> Kind<WriterKind.Witness<String>, B> flatMap(
            Function<? super A, ? extends Kind<WriterKind.Witness<String>, B>> f,
            Kind<WriterKind.Witness<String>, A> ma) {
          flatMaps++;
          return super.flatMap(f, ma);
        }
      }
      class LeafFlatMapWriterMonad extends IntermediateFlatMapWriterMonad {}

      LeafOfIdMonad leafOf = new LeafOfIdMonad();
      assertThat(ID.narrow(twoSteps().foldMap(TO_ID, leafOf)).value()).isEqualTo("ab");
      assertThat(leafOf.ofs).isGreaterThanOrEqualTo(2);

      LeafMapIdMonad leafMap = new LeafMapIdMonad();
      assertThat(ID.narrow(twoSteps().foldMap(TO_ID, leafMap)).value()).isEqualTo("ab");
      // isStrict(1) + 2 probe maps (intermediate map override was not bypassed).
      assertThat(leafMap.maps).isEqualTo(3);

      EitherTMonad<IdKind.Witness, String> wrappingLeafMap = new EitherTMonad<>(leafMap);
      Natural<IdKind.Witness, EitherTKind.Witness<IdKind.Witness, String>> liftEitherT =
          new Natural<>() {
            @Override
            public <A> Kind<EitherTKind.Witness<IdKind.Witness, String>, A> apply(
                Kind<IdKind.Witness, A> fa) {
              return EITHER_T.widen(EitherT.fromKind(leafMap.map(Either::right, fa)));
            }
          };
      leafMap.maps = 0;
      Either<String, String> wrappedResult =
          ID.narrow(EITHER_T.narrow(twoSteps().foldMap(liftEitherT, wrappingLeafMap)).value())
              .value();
      assertThatEither(wrappedResult).isRight().hasRight("ab");
      // 1 isStrict + 2 lift maps + 2 probe maps = 5 (outer map override stayed active).
      assertThat(leafMap.maps).isGreaterThanOrEqualTo(5);

      LeafFlatMapWriterMonad leafFlatMapWriter = new LeafFlatMapWriterMonad();
      Natural<IdKind.Witness, WriterKind.Witness<String>> toJoinedWriter =
          new Natural<>() {
            @Override
            public <A> Kind<WriterKind.Witness<String>, A> apply(Kind<IdKind.Witness, A> fa) {
              return WRITER.widen(Writer.of(unwrapPure(fa) + ",", ID.narrow(fa).value()));
            }
          };
      Writer<String, String> writerResult =
          WRITER.narrow(twoSteps().foldMap(toJoinedWriter, leafFlatMapWriter));
      assertThatWriter(writerResult).hasLog("a,b,").hasValue("ab");
      assertThat(leafFlatMapWriter.flatMaps).isGreaterThanOrEqualTo(2);
    }

    @Test
    @DisplayName(
        "WriterT over Writer preserves outer and inner logs across empty, logged, and Defer steps")
    void writerTOverWriterPreservesDoubleLayerLogsAcrossStepVariants() {
      WriterMonad<String> outerWriter = new WriterMonad<>(Monoids.string());
      WriterTMonad<WriterKind.Witness<String>, String> writerT =
          new WriterTMonad<>(outerWriter, Monoids.string());

      Natural<IdKind.Witness, WriterTKind.Witness<WriterKind.Witness<String>, String>> toDouble =
          new Natural<>() {
            @Override
            public <A> Kind<WriterTKind.Witness<WriterKind.Witness<String>, String>, A> apply(
                Kind<IdKind.Witness, A> fa) {
              String tag = String.valueOf(unwrapPure(fa));
              A val = ID.narrow(fa).value();
              String outerLog =
                  switch (tag) {
                    case "s1" -> "o1,";
                    case "s2" -> "defer-o2,";
                    default -> "";
                  };
              String innerLog =
                  switch (tag) {
                    case "s1" -> "i1,";
                    case "s2" -> "i2,";
                    default -> "";
                  };
              return WRITER_T.widen(
                  WriterT.fromKind(WRITER.widen(Writer.of(outerLog, Pair.of(val, innerLog)))));
            }
          };

      Free<IdKind.Witness, String> program =
          step("s0")
              .flatMap(
                  a ->
                      step("s1")
                          .flatMap(
                              b ->
                                  step("s2")
                                      .flatMap(
                                          c ->
                                              step("s3")
                                                  .map(d -> a + ":" + b + ":" + c + ":" + d))));

      Writer<String, Pair<String, String>> result =
          WRITER.narrow(WRITER_T.narrow(program.foldMap(toDouble, writerT)).run());
      assertThatWriter(result).hasLog("o1,defer-o2,").hasValue(Pair.of("s0:s1:s2:s3", "i1,i2,"));
    }

    @Test
    @DisplayName(
        "EitherOrBoth preserves warnings in order across deep steps, Left short-circuits, and"
            + " HandleError")
    void eitherOrBothPreservesWarningsAcrossDeepStepsAndRecovery() {
      EitherOrBothMonad<String> monad = EitherOrBothMonad.instance(Monoids.string());
      Free<IdKind.Witness, String> program = step("start");
      for (int i = 0; i < 300; i++) {
        String tag = i % 2 == 0 ? "both-" + i : "right-" + i;
        program = program.flatMap(_ -> step(tag));
      }
      Natural<IdKind.Witness, EitherOrBothKind.Witness<String>> toEob =
          new Natural<>() {
            @Override
            public <A> Kind<EitherOrBothKind.Witness<String>, A> apply(Kind<IdKind.Witness, A> fa) {
              String tag = String.valueOf(unwrapPure(fa));
              A val = ID.narrow(fa).value();
              return tag.startsWith("both-")
                  ? EITHER_OR_BOTH.widen(EitherOrBoth.both(tag + ",", val))
                  : EITHER_OR_BOTH.widen(EitherOrBoth.right(val));
            }
          };

      EitherOrBoth<String, String> deepResult =
          EITHER_OR_BOTH.narrow(program.foldMap(toEob, monad));
      assertThatEitherOrBoth(deepResult).isBoth();
      assertThat(deepResult.getRight().get()).isEqualTo("right-299");
      assertThat(deepResult.getLeft().get())
          .startsWith("both-0,both-2,")
          .endsWith("both-296,both-298,");

      EitherTMonad<EitherOrBothKind.Witness<String>, String> eitherTOverEob =
          new EitherTMonad<>(monad);
      Natural<IdKind.Witness, EitherTKind.Witness<EitherOrBothKind.Witness<String>, String>>
          toEitherTOverEob =
              new Natural<>() {
                @Override
                public <A>
                    Kind<EitherTKind.Witness<EitherOrBothKind.Witness<String>, String>, A> apply(
                        Kind<IdKind.Witness, A> fa) {
                  String tag = String.valueOf(unwrapPure(fa));
                  A val = ID.narrow(fa).value();
                  return switch (tag) {
                    case "warn-ok" ->
                        EITHER_T.widen(
                            EitherT.fromKind(
                                EITHER_OR_BOTH.widen(EitherOrBoth.both("wA,", Either.right(val)))));
                    case "warn-fail" ->
                        EITHER_T.widen(
                            EitherT.fromKind(
                                EITHER_OR_BOTH.widen(
                                    EitherOrBoth.both("wB,", Either.left("boom")))));
                    default ->
                        EITHER_T.widen(
                            EitherT.fromKind(
                                EITHER_OR_BOTH.widen(EitherOrBoth.both("wC,", Either.right(val)))));
                  };
                }
              };

      Free<IdKind.Witness, String> recoveredProgram =
          step("warn-ok")
              .flatMap(_ -> step("warn-fail"))
              .<String>handleError(String.class, _ -> step("recovered"));

      EitherOrBoth<String, Either<String, String>> recoveredEob =
          EITHER_OR_BOTH.narrow(
              EITHER_T.narrow(recoveredProgram.foldMap(toEitherTOverEob, eitherTOverEob)).value());
      assertThatEitherOrBoth(recoveredEob).isBoth();
      assertThat(recoveredEob.getLeft().get()).isEqualTo("wA,wB,wC,");
      assertThatEither(recoveredEob.getRight().get()).isRight().hasRight("recovered");
    }

    @Test
    @DisplayName(
        "Defer fallback handles NonEmptyList branching and singleton [null] vs List.of(null)")
    void deferFallbackHandlesCompliantOverridesMultiBranchNelAndListNullSemantics() {

      Natural<IdKind.Witness, NonEmptyListKind.Witness> toNel =
          new Natural<>() {
            @Override
            public <A> Kind<NonEmptyListKind.Witness, A> apply(Kind<IdKind.Witness, A> fa) {
              Object tag = unwrapPure(fa);
              A val = ID.narrow(fa).value();
              return "branch".equals(tag)
                  ? NON_EMPTY_LIST.widen(NonEmptyList.of(val, val))
                  : NON_EMPTY_LIST.widen(NonEmptyList.of(val));
            }
          };
      Free<IdKind.Witness, String> nelProgram =
          step("one").flatMap(a -> step("branch").map(b -> a + ":" + b));
      NonEmptyList<String> nelResult =
          NON_EMPTY_LIST.narrow(nelProgram.foldMap(toNel, NonEmptyListMonad.INSTANCE));
      assertThat(nelResult).containsExactly("one:branch", "one:branch");

      Free<ListKind.Witness, String> singletonNull =
          new Free.Ap<>(FreeAp.lift(LIST.widen(Collections.singletonList((String) null))))
              .flatMap(x -> Free.pure("saw-" + String.valueOf(x)));
      assertThat(LIST.narrow(singletonNull.foldMap(Natural.identity(), ListMonad.INSTANCE)))
          .containsExactly("saw-null");

      AtomicInteger emptyContinuations = new AtomicInteger();
      Free<ListKind.Witness, String> ofNull =
          new Free.Ap<>(FreeAp.lift(ListMonad.INSTANCE.<String>of(null)))
              .flatMap(
                  x -> {
                    emptyContinuations.incrementAndGet();
                    return Free.pure("unexpected-" + x);
                  });
      assertThat(LIST.narrow(ofNull.foldMap(Natural.identity(), ListMonad.INSTANCE))).isEmpty();
      assertThat(emptyContinuations.get()).isZero();
    }
  }
}
