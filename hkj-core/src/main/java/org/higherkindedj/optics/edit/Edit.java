// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.optics.edit;

import java.util.List;
import java.util.Objects;
import java.util.function.BiFunction;
import java.util.function.Function;
import org.higherkindedj.hkt.Update;
import org.higherkindedj.hkt.nonemptylist.NonEmptyList;
import org.higherkindedj.hkt.validated.FieldError;
import org.higherkindedj.hkt.validated.Validated;
import org.higherkindedj.optics.Lens;
import org.higherkindedj.optics.Setter;
import org.higherkindedj.optics.focus.FocusPath;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/**
 * A single pure edit at one optic path: a write that always succeeds.
 *
 * <p>Edits are the leaves of a multi-edit operation. Each factory pairs an optic (a {@link
 * FocusPath}, a {@link Setter} or a {@link Lens}) with an incoming value or function:
 *
 * <ul>
 *   <li>{@link #set(FocusPath, Object) set} — write a value;
 *   <li>{@link #clear(FocusPath) clear} — write {@code null}, where the focus is nullable (a path
 *       or a lens);
 *   <li>{@link #modify(FocusPath, Function) modify} — transform the current value;
 *   <li>{@link #setIfPresent(FocusPath, Object) setIfPresent} — write, or do nothing when the
 *       incoming value is absent ({@code null});
 *   <li>{@link #modifyIfPresent(FocusPath, Object, BiFunction) modifyIfPresent} — combine an
 *       incoming value with the current one, or do nothing when absent;
 *   <li>{@link #parseIfPresent(FocusPath, Object, Function) parseIfPresent} — parse the incoming
 *       value first; this is the fallible factory and returns a {@link FallibleEdit}.
 * </ul>
 *
 * <p>The {@code …IfPresent} factories treat {@code null} as <em>absent</em>: the edit contributes
 * the identity update, so sparse request DTOs land one-to-one with no {@code if} ceremony. This
 * also means a sparse edit cannot <em>clear</em> a field — absent and "set to null" are
 * deliberately the same, in keeping with non-null domain models. The user functions given to {@code
 * modifyIfPresent} and {@code parseIfPresent} are never invoked with {@code null}. Where a field's
 * focus is nullable, {@link #clear(Lens) clear} is the edit that clears it.
 *
 * <p>A {@link Change} is the one pure edit that also says what it does: {@link Edits#diff(Object,
 * Object, FocusPath[]) Edits.diff} makes one for each field that differs between two values.
 *
 * <p>Combine pure edits with {@link Edits#combine} (compile-time purity: a {@link FallibleEdit}
 * does not fit), or mix them with fallible edits in {@link Edits#accumulate}.
 *
 * @param <S> the type of the value being edited
 * @see FallibleEdit
 * @see Change
 * @see Edits
 */
public sealed interface Edit<S> extends FallibleEdit<S> permits Edit.Infallible, Change {

  /**
   * The write this edit performs.
   *
   * <p>For {@code modify}-style edits the function reads the <em>current</em> value at application
   * time, so under {@link Edits#combine} or a valid {@link Edits#accumulate} the writes see each
   * other's results in left-to-right order.
   *
   * @return the update (non-null)
   */
  Update<S> toUpdate();

  @Override
  default Validated<NonEmptyList<FieldError>, Update<S>> toValidated() {
    return Validated.valid(toUpdate());
  }

  /**
   * {@inheritDoc}
   *
   * <p>A pure edit carries no errors, so this is a no-op returning {@code this}.
   */
  @Override
  default Edit<S> at(String label) {
    Objects.requireNonNull(label, "label must not be null");
    return this;
  }

  /**
   * The infallible leaf edit wrapping its write: a pure edit that always succeeds.
   *
   * <p>Created by the {@code Edit} factories; not usually named directly.
   *
   * @param update the write; never null
   * @param <S> the type of the value being edited
   */
  record Infallible<S>(Update<S> update) implements Edit<S> {

    /**
     * Canonical constructor; validates.
     *
     * @throws NullPointerException if {@code update} is null
     */
    public Infallible {
      Objects.requireNonNull(update, "update must not be null");
    }

    @Override
    public Update<S> toUpdate() {
      return update;
    }
  }

  /**
   * An edit that writes {@code value} at {@code path}.
   *
   * @param path the target path; must not be null
   * @param value the value to write; must not be null — absence is expressed with {@link
   *     #setIfPresent(FocusPath, Object)}
   * @param <S> the type of the value being edited
   * @param <A> the type at the path
   * @return the edit (non-null)
   * @throws NullPointerException if {@code path} or {@code value} is null
   */
  static <S, A extends @Nullable Object> Edit<S> set(FocusPath<S, A> path, @NonNull A value) {
    Objects.requireNonNull(path, "path must not be null");
    Objects.requireNonNull(value, "value must not be null; absence is expressed with setIfPresent");
    return writeEdit(path::set, value);
  }

  /**
   * An edit that writes {@code value} through {@code setter}.
   *
   * @param setter the target setter; must not be null
   * @param value the value to write; must not be null — absence is expressed with {@link
   *     #setIfPresent(Setter, Object)}
   * @param <S> the type of the value being edited
   * @param <A> the type the setter focuses
   * @return the edit (non-null)
   * @throws NullPointerException if {@code setter} or {@code value} is null
   */
  static <S, A extends @Nullable Object> Edit<S> set(Setter<S, A> setter, @NonNull A value) {
    Objects.requireNonNull(setter, "setter must not be null");
    Objects.requireNonNull(value, "value must not be null; absence is expressed with setIfPresent");
    return writeEdit(setter::set, value);
  }

  /**
   * An edit that writes {@code value} through {@code lens}.
   *
   * <p>A lens fits every component of a record, so this is the form for one whose generated Focus
   * path is an affine or a traversal path: a {@code @Nullable} component, an {@code Optional} or a
   * collection taken whole. {@code set(FocusPath.of(lens), …)} is the same edit.
   *
   * @param lens the target lens; must not be null
   * @param value the value to write; must not be null: {@link #clear(Lens)} writes {@code null},
   *     and {@link #setIfPresent(Lens, Object)} expresses absence
   * @param <S> the type of the value being edited
   * @param <A> the type the lens focuses
   * @return the edit (non-null)
   * @throws NullPointerException if {@code lens} or {@code value} is null
   */
  static <S, A extends @Nullable Object> Edit<S> set(Lens<S, A> lens, @NonNull A value) {
    return set(FocusPath.of(lens), value);
  }

  /**
   * An edit that writes {@code null} at {@code path}, clearing a nullable value.
   *
   * <p>There is no {@code …IfPresent} form: an incoming {@code null} there means "leave it alone",
   * so clearing is asked for by name.
   *
   * @param path the target path, whose focus is nullable; must not be null
   * @param <S> the type of the value being edited
   * @param <A> the type at the path
   * @return the edit (non-null)
   * @throws NullPointerException if {@code path} is null
   */
  static <S, A> Edit<S> clear(FocusPath<S, @Nullable A> path) {
    Objects.requireNonNull(path, "path must not be null");
    return writeEdit(path::set, null);
  }

  /**
   * An edit that writes {@code null} through {@code lens}, clearing a nullable component.
   *
   * @param lens the target lens, whose focus is nullable; must not be null
   * @param <S> the type of the value being edited
   * @param <A> the type the lens focuses
   * @return the edit (non-null)
   * @throws NullPointerException if {@code lens} is null
   */
  static <S, A> Edit<S> clear(Lens<S, @Nullable A> lens) {
    return clear(FocusPath.of(lens));
  }

  /**
   * An edit that transforms the current value at {@code path} with {@code fn}.
   *
   * @param path the target path; must not be null
   * @param fn the transformation; must not be null
   * @param <S> the type of the value being edited
   * @param <A> the type at the path
   * @return the edit (non-null)
   * @throws NullPointerException if {@code path} or {@code fn} is null
   */
  static <S, A extends @Nullable Object> Edit<S> modify(FocusPath<S, A> path, Function<A, A> fn) {
    Objects.requireNonNull(path, "path must not be null");
    Objects.requireNonNull(fn, "fn must not be null");
    return modifyEdit(path::modify, fn);
  }

  /**
   * An edit that transforms the focused value through {@code setter} with {@code fn}.
   *
   * @param setter the target setter; must not be null
   * @param fn the transformation; must not be null
   * @param <S> the type of the value being edited
   * @param <A> the type the setter focuses
   * @return the edit (non-null)
   * @throws NullPointerException if {@code setter} or {@code fn} is null
   */
  static <S, A extends @Nullable Object> Edit<S> modify(Setter<S, A> setter, Function<A, A> fn) {
    Objects.requireNonNull(setter, "setter must not be null");
    Objects.requireNonNull(fn, "fn must not be null");
    return modifyEdit(setter::modify, fn);
  }

  /**
   * An edit that transforms the value focused through {@code lens} with {@code fn}.
   *
   * @param lens the target lens; must not be null
   * @param fn the transformation; must not be null
   * @param <S> the type of the value being edited
   * @param <A> the type the lens focuses
   * @return the edit (non-null)
   * @throws NullPointerException if {@code lens} or {@code fn} is null
   */
  static <S, A extends @Nullable Object> Edit<S> modify(Lens<S, A> lens, Function<A, A> fn) {
    return modify(FocusPath.of(lens), fn);
  }

  /**
   * An edit that writes {@code value} at {@code path}, or does nothing when {@code value} is absent
   * ({@code null}).
   *
   * <p>The absent case contributes the identity update — the sparse-PATCH building block.
   *
   * @param path the target path; must not be null
   * @param value the value to write, or {@code null} for no-op
   * @param <S> the type of the value being edited
   * @param <A> the type at the path
   * @return the edit (non-null)
   * @throws NullPointerException if {@code path} is null
   */
  static <S, A extends @Nullable Object> Edit<S> setIfPresent(
      FocusPath<S, A> path, @Nullable A value) {
    Objects.requireNonNull(path, "path must not be null");
    return value == null ? noOp() : set(path, value);
  }

  /**
   * An edit that writes {@code value} through {@code setter}, or does nothing when {@code value} is
   * absent ({@code null}).
   *
   * @param setter the target setter; must not be null
   * @param value the value to write, or {@code null} for no-op
   * @param <S> the type of the value being edited
   * @param <A> the type the setter focuses
   * @return the edit (non-null)
   * @throws NullPointerException if {@code setter} is null
   */
  static <S, A extends @Nullable Object> Edit<S> setIfPresent(
      Setter<S, A> setter, @Nullable A value) {
    Objects.requireNonNull(setter, "setter must not be null");
    return value == null ? noOp() : set(setter, value);
  }

  /**
   * An edit that writes {@code value} through {@code lens}, or does nothing when {@code value} is
   * absent ({@code null}).
   *
   * @param lens the target lens; must not be null
   * @param value the value to write, or {@code null} for no-op
   * @param <S> the type of the value being edited
   * @param <A> the type the lens focuses
   * @return the edit (non-null)
   * @throws NullPointerException if {@code lens} is null
   */
  static <S, A extends @Nullable Object> Edit<S> setIfPresent(Lens<S, A> lens, @Nullable A value) {
    return setIfPresent(FocusPath.of(lens), value);
  }

  /**
   * An edit that combines an incoming {@code value} with the current value at {@code path}, or does
   * nothing when {@code value} is absent ({@code null}).
   *
   * <p>{@code fn} receives {@code (incoming, current)} and is never invoked with {@code null}. The
   * current value is read at <em>application</em> time.
   *
   * <pre>{@code
   * Edit.modifyIfPresent(QUANTITY, req.qtyDelta(), (delta, qty) -> qty + delta)
   * }</pre>
   *
   * @param path the target path; must not be null
   * @param value the incoming value, or {@code null} for no-op
   * @param fn combines (incoming, current) into the new value; must not be null
   * @param <S> the type of the value being edited
   * @param <A> the type at the path
   * @param <B> the incoming value's type
   * @return the edit (non-null)
   * @throws NullPointerException if {@code path} or {@code fn} is null
   */
  static <S, A extends @Nullable Object, B> Edit<S> modifyIfPresent(
      FocusPath<S, A> path, @Nullable B value, BiFunction<? super B, ? super A, ? extends A> fn) {
    Objects.requireNonNull(path, "path must not be null");
    Objects.requireNonNull(fn, "fn must not be null");
    return value == null ? noOp() : modifyEdit(path::modify, current -> fn.apply(value, current));
  }

  /**
   * An edit that combines an incoming {@code value} with the focused value through {@code setter},
   * or does nothing when {@code value} is absent ({@code null}).
   *
   * @param setter the target setter; must not be null
   * @param value the incoming value, or {@code null} for no-op
   * @param fn combines (incoming, current) into the new value; must not be null
   * @param <S> the type of the value being edited
   * @param <A> the type the setter focuses
   * @param <B> the incoming value's type
   * @return the edit (non-null)
   * @throws NullPointerException if {@code setter} or {@code fn} is null
   */
  static <S, A extends @Nullable Object, B> Edit<S> modifyIfPresent(
      Setter<S, A> setter, @Nullable B value, BiFunction<? super B, ? super A, ? extends A> fn) {
    Objects.requireNonNull(setter, "setter must not be null");
    Objects.requireNonNull(fn, "fn must not be null");
    return value == null ? noOp() : modifyEdit(setter::modify, current -> fn.apply(value, current));
  }

  /**
   * An edit that combines an incoming {@code value} with the value focused through {@code lens}, or
   * does nothing when {@code value} is absent ({@code null}).
   *
   * @param lens the target lens; must not be null
   * @param value the incoming value, or {@code null} for no-op
   * @param fn combines (incoming, current) into the new value; must not be null
   * @param <S> the type of the value being edited
   * @param <A> the type the lens focuses
   * @param <B> the incoming value's type
   * @return the edit (non-null)
   * @throws NullPointerException if {@code lens} or {@code fn} is null
   */
  static <S, A extends @Nullable Object, B> Edit<S> modifyIfPresent(
      Lens<S, A> lens, @Nullable B value, BiFunction<? super B, ? super A, ? extends A> fn) {
    return modifyIfPresent(FocusPath.of(lens), value, fn);
  }

  /**
   * A fallible edit that parses the incoming {@code raw} value and, if it parses, writes the result
   * at {@code path}; when {@code raw} is absent ({@code null}) the edit does nothing and the parser
   * is <em>not</em> invoked.
   *
   * <p>Parse failures are located with {@link FallibleEdit#at(String)}:
   *
   * <pre>{@code
   * Edit.parseIfPresent(EMAIL, req.email(), Email::parse).at("email")
   * }</pre>
   *
   * @param path the target path; must not be null
   * @param raw the incoming raw value, or {@code null} for no-op
   * @param parser parses the raw value; must not be null and must not return null
   * @param <S> the type of the value being edited
   * @param <A> the type at the path
   * @param <B> the raw incoming type
   * @return the fallible edit (non-null)
   * @throws NullPointerException if {@code path} or {@code parser} is null, or the parser returns
   *     null
   */
  static <S, A extends @Nullable Object, B> FallibleEdit<S> parseIfPresent(
      FocusPath<S, A> path,
      @Nullable B raw,
      Function<? super B, Validated<NonEmptyList<FieldError>, @NonNull A>> parser) {
    Objects.requireNonNull(path, "path must not be null");
    Objects.requireNonNull(parser, "parser must not be null");
    if (raw == null) {
      return noOp();
    }
    Validated<NonEmptyList<FieldError>, @NonNull A> parsed =
        Objects.requireNonNull(parser.apply(raw), "parser must not return null");
    return parsedEdit(path::set, locate(parsed, path.segments()));
  }

  /**
   * A fallible edit that parses the incoming {@code raw} value and, if it parses, writes the result
   * through {@code setter}; when {@code raw} is absent ({@code null}) the edit does nothing and the
   * parser is <em>not</em> invoked.
   *
   * @param setter the target setter; must not be null
   * @param raw the incoming raw value, or {@code null} for no-op
   * @param parser parses the raw value; must not be null and must not return null
   * @param <S> the type of the value being edited
   * @param <A> the type the setter focuses
   * @param <B> the raw incoming type
   * @return the fallible edit (non-null)
   * @throws NullPointerException if {@code setter} or {@code parser} is null, or the parser returns
   *     null
   */
  static <S, A extends @Nullable Object, B> FallibleEdit<S> parseIfPresent(
      Setter<S, A> setter,
      @Nullable B raw,
      Function<? super B, Validated<NonEmptyList<FieldError>, @NonNull A>> parser) {
    Objects.requireNonNull(setter, "setter must not be null");
    Objects.requireNonNull(parser, "parser must not be null");
    if (raw == null) {
      return noOp();
    }
    Validated<NonEmptyList<FieldError>, @NonNull A> parsed =
        Objects.requireNonNull(parser.apply(raw), "parser must not return null");
    return parsedEdit(setter::set, parsed);
  }

  /**
   * A fallible edit that parses the incoming {@code raw} value and, if it parses, writes the result
   * through {@code lens}; when {@code raw} is absent ({@code null}) the edit does nothing and the
   * parser is <em>not</em> invoked.
   *
   * <p>A lens does not know its component's name, so a parse failure has no location until the
   * caller adds one with {@link FallibleEdit#at(String)}:
   *
   * <pre>{@code
   * Edit.parseIfPresent(ProfileLenses.tags(), req.tags(), Tags::parse).at("tags")
   * }</pre>
   *
   * @param lens the target lens; must not be null
   * @param raw the incoming raw value, or {@code null} for no-op
   * @param parser parses the raw value; must not be null and must not return null
   * @param <S> the type of the value being edited
   * @param <A> the type the lens focuses
   * @param <B> the raw incoming type
   * @return the fallible edit (non-null)
   * @throws NullPointerException if {@code lens} or {@code parser} is null, or the parser returns
   *     null
   */
  static <S, A extends @Nullable Object, B> FallibleEdit<S> parseIfPresent(
      Lens<S, A> lens,
      @Nullable B raw,
      Function<? super B, Validated<NonEmptyList<FieldError>, @NonNull A>> parser) {
    return parseIfPresent(FocusPath.of(lens), raw, parser);
  }

  // Shared bodies: the FocusPath and Setter overloads differ only in the write target, and the
  // Lens overloads delegate to the FocusPath ones.

  /**
   * Locates parse failures with the path's own segments (generated paths carry their record
   * component name), folding outermost-first segments through {@link FieldError#at}. An explicit
   * {@link FallibleEdit#at} still prepends outer labels around these.
   */
  private static <A> Validated<NonEmptyList<FieldError>, A> locate(
      Validated<NonEmptyList<FieldError>, A> parsed, List<String> segments) {
    if (segments.isEmpty()) {
      return parsed;
    }
    return parsed.mapError(
        errors ->
            errors.map(
                error -> {
                  FieldError located = error;
                  for (int i = segments.size() - 1; i >= 0; i--) {
                    located = located.at(segments.get(i));
                  }
                  return located;
                }));
  }

  private static <S> Edit<S> noOp() {
    return new Infallible<>(Update.identity());
  }

  private static <S, A extends @Nullable Object> Edit<S> writeEdit(
      BiFunction<A, S, S> write, A value) {
    return new Infallible<>(s -> write.apply(value, s));
  }

  private static <S, A extends @Nullable Object> Edit<S> modifyEdit(
      BiFunction<Function<A, A>, S, S> modifier, Function<A, A> fn) {
    return new Infallible<>(s -> modifier.apply(fn, s));
  }

  private static <S, A> FallibleEdit<S> parsedEdit(
      BiFunction<A, S, S> write, Validated<NonEmptyList<FieldError>, A> parsed) {
    return new FallibleEdit.Parsed<>(parsed.map(a -> s -> write.apply(a, s)));
  }
}
