// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.free;

import static org.assertj.core.api.Assertions.assertThat;
import static org.higherkindedj.hkt.either.EitherKindHelper.EITHER;
import static org.higherkindedj.hkt.eitherorboth.EitherOrBothKindHelper.EITHER_OR_BOTH;
import static org.higherkindedj.hkt.future.CompletableFutureKindHelper.FUTURE;
import static org.higherkindedj.hkt.id.IdKindHelper.ID;
import static org.higherkindedj.hkt.list.ListKindHelper.LIST;
import static org.higherkindedj.hkt.maybe.MaybeKindHelper.MAYBE;
import static org.higherkindedj.hkt.nonemptylist.NonEmptyListKindHelper.NON_EMPTY_LIST;
import static org.higherkindedj.hkt.optional.OptionalKindHelper.OPTIONAL;
import static org.higherkindedj.hkt.trymonad.TryKindHelper.TRY;
import static org.higherkindedj.hkt.validated.ValidatedKindHelper.VALIDATED;
import static org.higherkindedj.hkt.writer.WriterKindHelper.WRITER;

import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import org.higherkindedj.hkt.Kind;
import org.higherkindedj.hkt.Monoids;
import org.higherkindedj.hkt.context.ContextMonad;
import org.higherkindedj.hkt.either.Either;
import org.higherkindedj.hkt.either.EitherMonad;
import org.higherkindedj.hkt.either.EitherSelective;
import org.higherkindedj.hkt.either_t.EitherTMonad;
import org.higherkindedj.hkt.eitherorboth.EitherOrBoth;
import org.higherkindedj.hkt.eitherorboth.EitherOrBothMonad;
import org.higherkindedj.hkt.free.StepInspectors.Defer;
import org.higherkindedj.hkt.free.StepInspectors.Only;
import org.higherkindedj.hkt.free.StepInspectors.StepAnswer;
import org.higherkindedj.hkt.free.StepInspectors.StepInspector;
import org.higherkindedj.hkt.free.StepInspectors.WithMore;
import org.higherkindedj.hkt.future.CompletableFutureMonad;
import org.higherkindedj.hkt.id.Id;
import org.higherkindedj.hkt.id.IdKind;
import org.higherkindedj.hkt.id.IdMonad;
import org.higherkindedj.hkt.id.IdSelective;
import org.higherkindedj.hkt.io.IOMonad;
import org.higherkindedj.hkt.lazy.LazyMonad;
import org.higherkindedj.hkt.list.ListMonad;
import org.higherkindedj.hkt.maybe.Maybe;
import org.higherkindedj.hkt.maybe.MaybeMonad;
import org.higherkindedj.hkt.maybe_t.MaybeTMonad;
import org.higherkindedj.hkt.nonemptylist.NonEmptyList;
import org.higherkindedj.hkt.nonemptylist.NonEmptyListMonad;
import org.higherkindedj.hkt.optional.OptionalMonad;
import org.higherkindedj.hkt.optional_t.OptionalTMonad;
import org.higherkindedj.hkt.reader.ReaderMonad;
import org.higherkindedj.hkt.reader_t.ReaderTMonad;
import org.higherkindedj.hkt.state.StateMonad;
import org.higherkindedj.hkt.state_t.StateTMonad;
import org.higherkindedj.hkt.stream.StreamMonad;
import org.higherkindedj.hkt.trampoline.TrampolineMonad;
import org.higherkindedj.hkt.trymonad.Try;
import org.higherkindedj.hkt.trymonad.TryMonad;
import org.higherkindedj.hkt.validated.Validated;
import org.higherkindedj.hkt.validated.ValidatedMonad;
import org.higherkindedj.hkt.vstream.VStreamMonad;
import org.higherkindedj.hkt.vtask.VTaskMonad;
import org.higherkindedj.hkt.writer.Writer;
import org.higherkindedj.hkt.writer.WriterKind;
import org.higherkindedj.hkt.writer.WriterMonad;
import org.higherkindedj.hkt.writer_t.WriterTMonad;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("StepInspectors")
class StepInspectorsTest {

  @Test
  @DisplayName("resolves all 11 exact built-in strict monad classes")
  void resolvesExactBuiltInStrictMonads() {
    assertThat(StepInspectors.resolve(IdMonad.instance())).isNotNull();
    assertThat(StepInspectors.resolve(EitherMonad.instance())).isNotNull();
    assertThat(StepInspectors.resolve(MaybeMonad.INSTANCE)).isNotNull();
    assertThat(StepInspectors.resolve(OptionalMonad.INSTANCE)).isNotNull();
    assertThat(StepInspectors.resolve(TryMonad.INSTANCE)).isNotNull();
    assertThat(StepInspectors.resolve(ValidatedMonad.instance(Monoids.string()))).isNotNull();
    assertThat(StepInspectors.resolve(ListMonad.INSTANCE)).isNotNull();
    assertThat(StepInspectors.resolve(NonEmptyListMonad.INSTANCE)).isNotNull();
    assertThat(StepInspectors.resolve(EitherOrBothMonad.instance(Monoids.string()))).isNotNull();
    assertThat(StepInspectors.resolve(new WriterMonad<>(Monoids.string()))).isNotNull();
    assertThat(StepInspectors.resolve(CompletableFutureMonad.INSTANCE)).isNotNull();
  }

  @Test
  @DisplayName("excludes transformers, lazy monads, Selective subclasses, and user subclasses")
  void excludesTransformersLazyAndSubclasses() {
    assertThat(StepInspectors.resolve(new EitherTMonad<>(IdMonad.instance()))).isNull();
    assertThat(StepInspectors.resolve(new MaybeTMonad<>(IdMonad.instance()))).isNull();
    assertThat(StepInspectors.resolve(new OptionalTMonad<>(IdMonad.instance()))).isNull();
    assertThat(StepInspectors.resolve(new WriterTMonad<>(IdMonad.instance(), Monoids.string())))
        .isNull();

    assertThat(StepInspectors.resolve(IOMonad.INSTANCE)).isNull();
    assertThat(StepInspectors.resolve(VTaskMonad.INSTANCE)).isNull();
    assertThat(StepInspectors.resolve(LazyMonad.INSTANCE)).isNull();
    assertThat(StepInspectors.resolve(new StateMonad<Integer>())).isNull();
    assertThat(StepInspectors.resolve(ReaderMonad.<String>instance())).isNull();
    assertThat(StepInspectors.resolve(TrampolineMonad.INSTANCE)).isNull();
    assertThat(StepInspectors.resolve(StreamMonad.INSTANCE)).isNull();
    assertThat(StepInspectors.resolve(VStreamMonad.INSTANCE)).isNull();
    assertThat(StepInspectors.resolve(ContextMonad.instance())).isNull();
    assertThat(StepInspectors.resolve(new ReaderTMonad<>(IdMonad.instance()))).isNull();
    assertThat(
            StepInspectors.resolve(
                StateTMonad.<Integer, IdKind.Witness>instance(IdMonad.instance())))
        .isNull();

    assertThat(StepInspectors.resolve(IdSelective.instance())).isNull();
    assertThat(StepInspectors.resolve(EitherSelective.instance())).isNull();
    assertThat(StepInspectors.resolve(new IdMonad() {})).isNull();
    assertThat(StepInspectors.resolve(new WriterMonad<>(Monoids.string()) {})).isNull();
  }

  @Test
  @DisplayName("inspects Id, Either, Maybe, Optional, Try, and Validated accurately")
  void inspectsScalarAndSumMonads() {
    StepInspector id = StepInspectors.resolve(IdMonad.instance());
    assertThat(id.inspect(ID.widen(Id.of("ok")))).isEqualTo(new Only("ok"));
    assertThat(id.inspect(ID.widen(Id.of(null)))).isEqualTo(new Only(null));

    StepInspector either = StepInspectors.resolve(EitherMonad.instance());
    assertThat(either.inspect(EITHER.widen(Either.right("ok")))).isEqualTo(new Only("ok"));
    assertThat(either.inspect(EITHER.widen(Either.left("err")))).isSameAs(Defer.INSTANCE);

    StepInspector maybe = StepInspectors.resolve(MaybeMonad.INSTANCE);
    assertThat(maybe.inspect(MAYBE.widen(Maybe.just("ok")))).isEqualTo(new Only("ok"));
    assertThat(maybe.inspect(MAYBE.widen(Maybe.nothing()))).isSameAs(Defer.INSTANCE);

    StepInspector optional = StepInspectors.resolve(OptionalMonad.INSTANCE);
    assertThat(optional.inspect(OPTIONAL.widen(Optional.of("ok")))).isEqualTo(new Only("ok"));
    assertThat(optional.inspect(OPTIONAL.widen(Optional.empty()))).isSameAs(Defer.INSTANCE);

    StepInspector tryInspector = StepInspectors.resolve(TryMonad.INSTANCE);
    assertThat(tryInspector.inspect(TRY.widen(Try.success("ok")))).isEqualTo(new Only("ok"));
    assertThat(tryInspector.inspect(TRY.widen(Try.failure(new RuntimeException("boom")))))
        .isSameAs(Defer.INSTANCE);

    StepInspector validated = StepInspectors.resolve(ValidatedMonad.instance(Monoids.string()));
    assertThat(validated.inspect(VALIDATED.widen(Validated.valid("ok")))).isEqualTo(new Only("ok"));
    assertThat(validated.inspect(VALIDATED.widen(Validated.invalid("bad"))))
        .isSameAs(Defer.INSTANCE);
  }

  @Test
  @DisplayName(
      "inspects List, NonEmptyList, EitherOrBoth, Writer, and CompletableFuture accurately")
  void inspectsCollectionContextAndAsyncMonads() {
    StepInspector list = StepInspectors.resolve(ListMonad.INSTANCE);
    assertThat(list.inspect(LIST.widen(List.of("only")))).isEqualTo(new Only("only"));
    assertThat(list.inspect(LIST.widen(Collections.singletonList(null)))).isEqualTo(new Only(null));
    assertThat(list.inspect(LIST.widen(List.of()))).isSameAs(Defer.INSTANCE);
    assertThat(list.inspect(LIST.widen(List.of("a", "b")))).isSameAs(Defer.INSTANCE);
    assertThat(list.inspect(ListMonad.INSTANCE.of(null))).isSameAs(Defer.INSTANCE);

    StepInspector nel = StepInspectors.resolve(NonEmptyListMonad.INSTANCE);
    assertThat(nel.inspect(NON_EMPTY_LIST.widen(NonEmptyList.single("only"))))
        .isEqualTo(new Only("only"));
    assertThat(nel.inspect(NON_EMPTY_LIST.widen(NonEmptyList.of("a", "b"))))
        .isSameAs(Defer.INSTANCE);

    StepInspector eob = StepInspectors.resolve(EitherOrBothMonad.instance(Monoids.string()));
    assertThat(eob.inspect(EITHER_OR_BOTH.widen(EitherOrBoth.right("ok"))))
        .isEqualTo(new Only("ok"));
    Kind<?, ?> bothKind = EITHER_OR_BOTH.widen(EitherOrBoth.both("warn", "ok"));
    StepAnswer bothAnswer = eob.inspect(bothKind);
    assertThat(bothAnswer).isEqualTo(new WithMore("ok", bothKind));
    assertThat(eob.inspect(EITHER_OR_BOTH.widen(EitherOrBoth.left("err"))))
        .isSameAs(Defer.INSTANCE);

    StepInspector writer = StepInspectors.resolve(new WriterMonad<>(Monoids.string()));
    assertThat(writer.inspect(WRITER.widen(Writer.of("", "ok")))).isEqualTo(new Only("ok"));
    Kind<WriterKind.Witness<String>, String> logged = WRITER.widen(Writer.of("log", "ok"));
    assertThat(writer.inspect(logged)).isEqualTo(new WithMore("ok", logged));

    StepInspector future = StepInspectors.resolve(CompletableFutureMonad.INSTANCE);
    assertThat(future.inspect(FUTURE.widen(CompletableFuture.completedFuture("ok"))))
        .isEqualTo(new Only("ok"));
    assertThat(future.inspect(FUTURE.widen(CompletableFuture.completedFuture(null))))
        .isEqualTo(new Only(null));
    assertThat(future.inspect(FUTURE.widen(new CompletableFuture<>()))).isSameAs(Defer.INSTANCE);
    assertThat(
            future.inspect(
                FUTURE.widen(CompletableFuture.failedFuture(new RuntimeException("boom")))))
        .isSameAs(Defer.INSTANCE);
    CompletableFuture<String> cancelled = new CompletableFuture<>();
    cancelled.cancel(true);
    assertThat(future.inspect(FUTURE.widen(cancelled))).isSameAs(Defer.INSTANCE);
  }
}
