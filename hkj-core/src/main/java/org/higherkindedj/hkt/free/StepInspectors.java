// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.free;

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

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Future;
import java.util.function.Function;
import org.higherkindedj.hkt.Kind;
import org.higherkindedj.hkt.Monad;
import org.higherkindedj.hkt.Unit;
import org.higherkindedj.hkt.either.Either;
import org.higherkindedj.hkt.either.EitherMonad;
import org.higherkindedj.hkt.eitherorboth.EitherOrBoth;
import org.higherkindedj.hkt.eitherorboth.EitherOrBothMonad;
import org.higherkindedj.hkt.future.CompletableFutureMonad;
import org.higherkindedj.hkt.id.IdMonad;
import org.higherkindedj.hkt.list.ListMonad;
import org.higherkindedj.hkt.maybe.Maybe;
import org.higherkindedj.hkt.maybe.MaybeMonad;
import org.higherkindedj.hkt.nonemptylist.NonEmptyList;
import org.higherkindedj.hkt.nonemptylist.NonEmptyListMonad;
import org.higherkindedj.hkt.optional.OptionalMonad;
import org.higherkindedj.hkt.trymonad.Try;
import org.higherkindedj.hkt.trymonad.TryMonad;
import org.higherkindedj.hkt.validated.Validated;
import org.higherkindedj.hkt.validated.ValidatedMonad;
import org.higherkindedj.hkt.writer.Writer;
import org.higherkindedj.hkt.writer.WriterMonad;
import org.jspecify.annotations.Nullable;

/**
 * Package-private lookup table mapping the 11 exact built-in strict {@link Monad} runtime classes
 * to direct step-inspection functions for {@link FreeInterpreter}.
 *
 * <p>Matching on exact runtime class identity ({@code monad.getClass()}) keeps custom monads and
 * subclasses out of the table so they automatically fall back to {@link FreeInterpreter}'s {@code
 * probe} path without reflection or {@code ClassValue} lookups. Monad transformers ({@code
 * EitherT}, {@code MaybeT}, {@code OptionalT}, {@code WriterT}) are intentionally excluded.
 */
final class StepInspectors {

  private StepInspectors() {}

  /** Classification result for a single monadic step. */
  sealed interface StepAnswer permits Only, WithMore, Defer {}

  /** The step holds a single result and no extra context. */
  record Only(@Nullable Object value) implements StepAnswer {}

  /** The step holds a single result plus context that must be sequenced in order. */
  record WithMore(@Nullable Object value, Kind<?, ?> context) implements StepAnswer {}

  /** Inspection declines direct extraction and falls through to {@code probe}. */
  static final class Defer implements StepAnswer {
    static final Defer INSTANCE = new Defer();

    private Defer() {}
  }

  /** Inspects a single already-constructed monadic step without invoking {@code map}. */
  @FunctionalInterface
  interface StepInspector {
    StepAnswer inspect(Kind<?, ?> step);
  }

  private static final StepInspector ID_INSPECTOR =
      step -> new Only(ID.narrow(uncheckedCast(step)).value());

  private static final StepInspector EITHER_INSPECTOR =
      step -> {
        Either<?, ?> either = EITHER.narrow(uncheckedCast(step));
        return either instanceof Either.Right<?, ?> right
            ? new Only(right.value())
            : Defer.INSTANCE;
      };

  private static final StepInspector MAYBE_INSPECTOR =
      step -> {
        Maybe<?> maybe = MAYBE.narrow(uncheckedCast(step));
        return maybe.isJust() ? new Only(maybe.get()) : Defer.INSTANCE;
      };

  private static final StepInspector OPTIONAL_INSPECTOR =
      step -> {
        Optional<?> opt = OPTIONAL.narrow(uncheckedCast(step));
        return opt.isPresent() ? new Only(opt.get()) : Defer.INSTANCE;
      };

  private static final StepInspector TRY_INSPECTOR =
      step -> {
        Try<?> result = TRY.narrow(uncheckedCast(step));
        return result instanceof Try.Success<?> success
            ? new Only(success.value())
            : Defer.INSTANCE;
      };

  private static final StepInspector VALIDATED_INSPECTOR =
      step -> {
        Validated<?, ?> validated = VALIDATED.narrow(uncheckedCast(step));
        return validated.isValid() ? new Only(validated.get()) : Defer.INSTANCE;
      };

  private static final StepInspector LIST_INSPECTOR =
      step -> {
        List<?> list = LIST.narrow(uncheckedCast(step));
        return list.size() == 1 ? new Only(list.getFirst()) : Defer.INSTANCE;
      };

  private static final StepInspector NON_EMPTY_LIST_INSPECTOR =
      step -> {
        NonEmptyList<?> nel = NON_EMPTY_LIST.narrow(uncheckedCast(step));
        return nel.tail().isEmpty() ? new Only(nel.head()) : Defer.INSTANCE;
      };

  private static final StepInspector EITHER_OR_BOTH_INSPECTOR =
      step -> {
        EitherOrBoth<?, ?> eob = EITHER_OR_BOTH.narrow(uncheckedCast(step));
        if (eob instanceof EitherOrBoth.Right<?, ?> right) {
          return new Only(right.value());
        }
        if (eob instanceof EitherOrBoth.Both<?, ?> both) {
          return new WithMore(both.right(), step);
        }
        return Defer.INSTANCE;
      };

  private static final StepInspector FUTURE_INSPECTOR =
      step -> {
        CompletableFuture<?> future = FUTURE.narrow(uncheckedCast(step));
        return future.state() == Future.State.SUCCESS
            ? new Only(future.resultNow())
            : Defer.INSTANCE;
      };

  private static final Map<Class<?>, Function<Monad<?>, StepInspector>> TABLE =
      Map.ofEntries(
          Map.entry(IdMonad.class, _ -> ID_INSPECTOR),
          Map.entry(EitherMonad.class, _ -> EITHER_INSPECTOR),
          Map.entry(MaybeMonad.class, _ -> MAYBE_INSPECTOR),
          Map.entry(OptionalMonad.class, _ -> OPTIONAL_INSPECTOR),
          Map.entry(TryMonad.class, _ -> TRY_INSPECTOR),
          Map.entry(ValidatedMonad.class, _ -> VALIDATED_INSPECTOR),
          Map.entry(ListMonad.class, _ -> LIST_INSPECTOR),
          Map.entry(NonEmptyListMonad.class, _ -> NON_EMPTY_LIST_INSPECTOR),
          Map.entry(EitherOrBothMonad.class, _ -> EITHER_OR_BOTH_INSPECTOR),
          Map.entry(WriterMonad.class, StepInspectors::writerInspector),
          Map.entry(CompletableFutureMonad.class, _ -> FUTURE_INSPECTOR));

  /**
   * Returns a {@link StepInspector} for an exact built-in strict monad class, or {@code null} for
   * subclasses, transformers, lazy monads, and custom monads.
   */
  static @Nullable StepInspector resolve(Monad<?> monad) {
    Function<Monad<?>, StepInspector> factory = TABLE.get(monad.getClass());
    return factory == null ? null : factory.apply(monad);
  }

  private static StepInspector writerInspector(Monad<?> monad) {
    Object emptyLog = WRITER.narrow(uncheckedCast(monad.of(Unit.INSTANCE))).log();
    return step -> {
      Writer<?, ?> writer = WRITER.narrow(uncheckedCast(step));
      return writer.log().equals(emptyLog)
          ? new Only(writer.value())
          : new WithMore(writer.value(), step);
    };
  }

  @SuppressWarnings("unchecked") // caller already matched monad's exact concrete class
  private static <K extends Kind<?, ?>> K uncheckedCast(Kind<?, ?> kind) {
    return (K) kind;
  }
}
