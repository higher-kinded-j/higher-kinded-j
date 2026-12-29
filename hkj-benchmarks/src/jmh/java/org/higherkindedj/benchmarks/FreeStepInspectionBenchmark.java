// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.benchmarks;

import static org.higherkindedj.hkt.either.EitherKindHelper.EITHER;
import static org.higherkindedj.hkt.eitherorboth.EitherOrBothKindHelper.EITHER_OR_BOTH;
import static org.higherkindedj.hkt.id.IdKindHelper.ID;
import static org.higherkindedj.hkt.io.IOKindHelper.IO_OP;
import static org.higherkindedj.hkt.list.ListKindHelper.LIST;
import static org.higherkindedj.hkt.maybe.MaybeKindHelper.MAYBE;
import static org.higherkindedj.hkt.nonemptylist.NonEmptyListKindHelper.NON_EMPTY_LIST;
import static org.higherkindedj.hkt.optional.OptionalKindHelper.OPTIONAL;
import static org.higherkindedj.hkt.trymonad.TryKindHelper.TRY;
import static org.higherkindedj.hkt.validated.ValidatedKindHelper.VALIDATED;
import static org.higherkindedj.hkt.writer.WriterKindHelper.WRITER;

import java.util.Collections;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import org.higherkindedj.hkt.Functor;
import org.higherkindedj.hkt.Kind;
import org.higherkindedj.hkt.Monad;
import org.higherkindedj.hkt.MonadError;
import org.higherkindedj.hkt.Monoids;
import org.higherkindedj.hkt.Natural;
import org.higherkindedj.hkt.Semigroups;
import org.higherkindedj.hkt.TypeArity;
import org.higherkindedj.hkt.WitnessArity;
import org.higherkindedj.hkt.either.Either;
import org.higherkindedj.hkt.either.EitherKind;
import org.higherkindedj.hkt.either.EitherMonad;
import org.higherkindedj.hkt.eitherorboth.EitherOrBoth;
import org.higherkindedj.hkt.eitherorboth.EitherOrBothKind;
import org.higherkindedj.hkt.eitherorboth.EitherOrBothMonad;
import org.higherkindedj.hkt.free.Free;
import org.higherkindedj.hkt.id.Id;
import org.higherkindedj.hkt.id.IdKind;
import org.higherkindedj.hkt.id.IdMonad;
import org.higherkindedj.hkt.io.IO;
import org.higherkindedj.hkt.io.IOKind;
import org.higherkindedj.hkt.io.IOMonad;
import org.higherkindedj.hkt.list.ListKind;
import org.higherkindedj.hkt.list.ListMonad;
import org.higherkindedj.hkt.maybe.Maybe;
import org.higherkindedj.hkt.maybe.MaybeKind;
import org.higherkindedj.hkt.maybe.MaybeMonad;
import org.higherkindedj.hkt.nonemptylist.NonEmptyList;
import org.higherkindedj.hkt.nonemptylist.NonEmptyListKind;
import org.higherkindedj.hkt.nonemptylist.NonEmptyListMonad;
import org.higherkindedj.hkt.optional.OptionalKind;
import org.higherkindedj.hkt.optional.OptionalMonad;
import org.higherkindedj.hkt.trymonad.Try;
import org.higherkindedj.hkt.trymonad.TryKind;
import org.higherkindedj.hkt.trymonad.TryMonad;
import org.higherkindedj.hkt.validated.Validated;
import org.higherkindedj.hkt.validated.ValidatedKind;
import org.higherkindedj.hkt.validated.ValidatedMonad;
import org.higherkindedj.hkt.writer.Writer;
import org.higherkindedj.hkt.writer.WriterKind;
import org.higherkindedj.hkt.writer.WriterMonad;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Level;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Param;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;
import org.openjdk.jmh.infra.Blackhole;

/**
 * JMH benchmarks for Issue #1746: {@code Free.foldMap} step inspection across strict monads ({@code
 * Id}, {@code Either}, {@code Maybe}, {@code List}, {@code Writer}) and lazy {@code IO} under
 * monomorphic ({@code MONO}), bimorphic ({@code BI}), and megamorphic ({@code MEGA}) JIT call-site
 * profiles.
 *
 * <p>Run with: {@code ./gradlew :hkj-benchmarks:jmh -Pincludes=".*FreeStepInspectionBenchmark.*"
 * -Pjmh.profilers=gc}
 */
@BenchmarkMode(Mode.Throughput)
@OutputTimeUnit(TimeUnit.MICROSECONDS)
@State(Scope.Thread)
public class FreeStepInspectionBenchmark {

  private static final int WARMUP_ITERATIONS = 15_000;
  private static final int WARMUP_CHAIN_DEPTH = 10;

  @Param({"MONO", "BI", "MEGA"})
  private String profile;

  @Param({"50"})
  private int chainDepth;

  private IdMonad idMonad;
  private MonadError<EitherKind.Witness<String>, String> eitherMonad;
  private MaybeMonad maybeMonad;
  private ListMonad listMonad;
  private WriterMonad<Integer> writerMonad;
  private IOMonad ioMonad;

  private Natural<IdKind.Witness, IdKind.Witness> toId;
  private Natural<IdKind.Witness, EitherKind.Witness<String>> toEither;
  private Natural<IdKind.Witness, MaybeKind.Witness> toMaybe;
  private Natural<IdKind.Witness, ListKind.Witness> toList;
  private Natural<IdKind.Witness, WriterKind.Witness<Integer>> toWriterLogged;
  private Natural<IdKind.Witness, IOKind.Witness> toIo;

  private Free<IdKind.Witness, Integer> suspendProgram;
  private Free<IdKind.Witness, Integer> handleErrorProgram;
  private Free<IdKind.Witness, Integer> pureProgram;

  /** Volatile sink preventing JIT dead-code elimination during trial-level warmup. */
  @SuppressWarnings("unused")
  private volatile Object warmupSink;

  @Setup(Level.Trial)
  @SuppressWarnings("migration-nudge") // benchmarks the Free.foldMap interpreter directly
  public void setup() {
    idMonad = IdMonad.instance();
    eitherMonad = EitherMonad.instance();
    maybeMonad = MaybeMonad.INSTANCE;
    listMonad = ListMonad.INSTANCE;
    writerMonad = new WriterMonad<>(Monoids.integerAddition());
    ioMonad = IOMonad.INSTANCE;

    Functor<IdKind.Witness> idFunctor =
        new Functor<>() {
          @Override
          public <A, B> Kind<IdKind.Witness, B> map(
              Function<? super A, ? extends B> f, Kind<IdKind.Witness, A> fa) {
            return idMonad.map(f, fa);
          }
        };

    toId = Natural.identity();
    toEither =
        new Natural<>() {
          @Override
          public <A> Kind<EitherKind.Witness<String>, A> apply(Kind<IdKind.Witness, A> fa) {
            return EITHER.widen(Either.right(ID.narrow(fa).value()));
          }
        };
    toMaybe =
        new Natural<>() {
          @Override
          public <A> Kind<MaybeKind.Witness, A> apply(Kind<IdKind.Witness, A> fa) {
            return MAYBE.widen(Maybe.just(ID.narrow(fa).value()));
          }
        };
    toList =
        new Natural<>() {
          @Override
          public <A> Kind<ListKind.Witness, A> apply(Kind<IdKind.Witness, A> fa) {
            return LIST.widen(Collections.singletonList(ID.narrow(fa).value()));
          }
        };
    toWriterLogged =
        new Natural<>() {
          @Override
          public <A> Kind<WriterKind.Witness<Integer>, A> apply(Kind<IdKind.Witness, A> fa) {
            return WRITER.widen(Writer.of(1, ID.narrow(fa).value()));
          }
        };
    toIo =
        new Natural<>() {
          @Override
          public <A> Kind<IOKind.Witness, A> apply(Kind<IdKind.Witness, A> fa) {
            return IO_OP.widen(IO.delay(() -> ID.narrow(fa).value()));
          }
        };

    suspendProgram = buildSuspendChain(chainDepth, idFunctor);
    handleErrorProgram = suspendProgram.handleError(String.class, _ -> Free.pure(-1));
    pureProgram = buildPureChain(chainDepth);

    if ("BI".equals(profile) || "MEGA".equals(profile)) {
      Free<IdKind.Witness, Integer> warmupChain = buildSuspendChain(WARMUP_CHAIN_DEPTH, idFunctor);
      warmTarget(warmupChain, toValidated(), ValidatedMonad.instance(Semigroups.first()));
    }
    if ("MEGA".equals(profile)) {
      Free<IdKind.Witness, Integer> warmupChain = buildSuspendChain(WARMUP_CHAIN_DEPTH, idFunctor);
      warmTarget(warmupChain, toTry(), TryMonad.INSTANCE);
      warmTarget(warmupChain, toOptional(), OptionalMonad.INSTANCE);
      warmTarget(warmupChain, toNonEmptyList(), NonEmptyListMonad.INSTANCE);
      warmTarget(warmupChain, toEitherOrBoth(), EitherOrBothMonad.instance(Semigroups.first()));
    }
  }

  @SuppressWarnings("migration-nudge") // constructs Suspend steps for FreeInterpreter benchmarking
  private static Free<IdKind.Witness, Integer> buildSuspendChain(
      int depth, Functor<IdKind.Witness> idFunctor) {
    Free<IdKind.Witness, Integer> program = Free.liftF(Id.of(0), idFunctor);
    for (int i = 0; i < depth; i++) {
      program = program.flatMap(n -> Free.liftF(Id.of(n + 1), idFunctor));
    }
    return program;
  }

  private static Free<IdKind.Witness, Integer> buildPureChain(int depth) {
    Free<IdKind.Witness, Integer> program = Free.pure(0);
    for (int i = 0; i < depth; i++) {
      program = program.flatMap(n -> Free.pure(n + 1));
    }
    return program;
  }

  private <M extends WitnessArity<TypeArity.Unary>> void warmTarget(
      Free<IdKind.Witness, Integer> warmupChain,
      Natural<IdKind.Witness, M> transform,
      Monad<M> monad) {
    Object last = null;
    for (int i = 0; i < WARMUP_ITERATIONS; i++) {
      last = warmupChain.foldMap(transform, monad);
    }
    warmupSink = last;
  }

  private static Natural<IdKind.Witness, ValidatedKind.Witness<String>> toValidated() {
    return new Natural<>() {
      @Override
      public <A> Kind<ValidatedKind.Witness<String>, A> apply(Kind<IdKind.Witness, A> fa) {
        return VALIDATED.widen(Validated.valid(ID.narrow(fa).value()));
      }
    };
  }

  private static Natural<IdKind.Witness, TryKind.Witness> toTry() {
    return new Natural<>() {
      @Override
      public <A> Kind<TryKind.Witness, A> apply(Kind<IdKind.Witness, A> fa) {
        return TRY.widen(Try.success(ID.narrow(fa).value()));
      }
    };
  }

  private static Natural<IdKind.Witness, OptionalKind.Witness> toOptional() {
    return new Natural<>() {
      @Override
      public <A> Kind<OptionalKind.Witness, A> apply(Kind<IdKind.Witness, A> fa) {
        return OPTIONAL.widen(Optional.ofNullable(ID.narrow(fa).value()));
      }
    };
  }

  private static Natural<IdKind.Witness, NonEmptyListKind.Witness> toNonEmptyList() {
    return new Natural<>() {
      @Override
      public <A> Kind<NonEmptyListKind.Witness, A> apply(Kind<IdKind.Witness, A> fa) {
        return NON_EMPTY_LIST.widen(NonEmptyList.single(ID.narrow(fa).value()));
      }
    };
  }

  private static Natural<IdKind.Witness, EitherOrBothKind.Witness<String>> toEitherOrBoth() {
    return new Natural<>() {
      @Override
      public <A> Kind<EitherOrBothKind.Witness<String>, A> apply(Kind<IdKind.Witness, A> fa) {
        return EITHER_OR_BOTH.widen(EitherOrBoth.right(ID.narrow(fa).value()));
      }
    };
  }

  /** Strict {@code Id} target over a pre-built {@code Suspend} chain. */
  @Benchmark
  public Integer interpretId() {
    return ID.narrow(suspendProgram.foldMap(toId, idMonad)).value();
  }

  /** Strict {@code Either.Right} target over a pre-built {@code Suspend} chain. */
  @Benchmark
  public Integer interpretEither() {
    return EITHER.narrow(suspendProgram.foldMap(toEither, eitherMonad)).getRight();
  }

  /** Strict {@code Maybe.Just} target over a pre-built {@code Suspend} chain. */
  @Benchmark
  public Integer interpretMaybe() {
    return MAYBE.narrow(suspendProgram.foldMap(toMaybe, maybeMonad)).get();
  }

  /** Strict singleton {@code List} target over a pre-built {@code Suspend} chain. */
  @Benchmark
  public Integer interpretListSingleton() {
    return LIST.narrow(suspendProgram.foldMap(toList, listMonad)).getFirst();
  }

  /** Strict logged {@code Writer} target exercising {@code Step.WithMore} context sequencing. */
  @Benchmark
  public void interpretWriterLogged(Blackhole bh) {
    Writer<Integer, Integer> result =
        WRITER.narrow(suspendProgram.foldMap(toWriterLogged, writerMonad));
    bh.consume(result.value());
    bh.consume(result.log());
  }

  /** {@code Either.Right} target wrapped in {@code HandleError} over a {@code Suspend} chain. */
  @Benchmark
  public Integer interpretEitherHandleError() {
    return EITHER.narrow(handleErrorProgram.foldMap(toEither, eitherMonad)).getRight();
  }

  /**
   * Lazy {@code IO} target: constructs the {@code IO} computation via {@code foldMap} without
   * running it, confirming {@code IO} remains unexecuted during interpretation.
   */
  @Benchmark
  public IO<Integer> interpretIoLazyFoldOnly() {
    return IO_OP.narrow(suspendProgram.foldMap(toIo, ioMonad));
  }

  /**
   * Lazy {@code IO} target executed end-to-end ({@code foldMap} followed by {@code
   * unsafeRunSync()}).
   */
  @Benchmark
  public Integer interpretIoAndRun() {
    return IO_OP.narrow(suspendProgram.foldMap(toIo, ioMonad)).unsafeRunSync();
  }

  /** Pre-built {@code Pure} + {@code FlatMapped} chain into {@code Id} (zero {@code Suspend}s). */
  @Benchmark
  public Integer interpretPureChain() {
    return ID.narrow(pureProgram.foldMap(toId, idMonad)).value();
  }
}
