// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.client.processor;

import com.palantir.javapoet.AnnotationSpec;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Stream;
import javax.lang.model.element.AnnotationMirror;
import javax.lang.model.element.Element;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.util.Elements;
import javax.lang.model.util.Types;
import org.higherkindedj.spring.client.HkjHttpClient;
import org.higherkindedj.spring.client.Idempotent;
import org.higherkindedj.spring.client.OnStatus;
import org.higherkindedj.spring.client.OnStatuses;

/**
 * What the generated client does with each annotation a declaration it restates carries, decided
 * once for every place that asks: the copy onto the generated declaration, the refusal of a client
 * that cannot have one, the wait for a later round, and the comparison of two declarations of one
 * method, which counts what the copy writes. {@link Restating} decides the same for a type javac
 * could not resolve.
 *
 * <p>A type javac hides comes first: an annotation that is one, or names one, is left off on a type
 * the client restates and refuses the client anywhere else, whatever else is true of it, as {@link
 * HiddenTypes} says. Otherwise the decision is read from four things: whether the package the
 * client is generated in can write the annotation, as {@link AnnotationSpecs#writabilityIn} reads
 * it; whether the processor reads the annotation's type in place of copying it, or has no use for a
 * copy where it would go; whether Spring could read it; and whether the declaration carrying it,
 * its writer, was read from source or from a class file, as {@link ClassFiles#readFrom} says. A
 * later round can resolve only what source names, and javac reports in source a name it could not
 * resolve.
 *
 * @param targetPackage the package the client is generated in
 * @param elements the round's element utilities
 * @param types the round's type utilities
 * @param hidden the types javac hides though a round has brought them
 */
record Copying(String targetPackage, Elements elements, Types types, HiddenTypes hidden) {

  private static final LeaveOff LEAVE_OFF = new LeaveOff();

  /**
   * The HKJ client meta-annotations, which the generated client acts on in place of carrying: the
   * group it is wired into, the statuses its decoder reads as errors, and whether a retrying client
   * repeats a method.
   */
  private static final Set<String> READ_IN_PLACE =
      Set.of(
          HkjHttpClient.class.getCanonicalName(),
          OnStatus.class.getCanonicalName(),
          OnStatuses.class.getCanonicalName(),
          Idempotent.class.getCanonicalName());

  /** The compilation's class files, read through {@code elements}. */
  ClassFiles classFiles() {
    return new ClassFiles(elements);
  }

  /** What the generated client does with one annotation. */
  sealed interface Decision permits Copy, LeaveOff, Refuse, Await, Hidden {}

  /**
   * The annotation is written as it stands. Where a part of it is deprecated, the copy draws a
   * warning the author never wrote, and {@code warnings} holds what it draws, in name order, which
   * the generated declaration suppresses; it is empty for a clean copy.
   */
  record Copy(Set<Lint> warnings) implements Decision {

    Copy {
      warnings = warnings.stream().collect(Lint.inNameOrder());
    }
  }

  /**
   * The annotation is not written, and changes nothing Spring sends: the processor reads it in
   * place of copying it, or has no use for a copy, as for an {@code @Override}; or the package
   * cannot write it and leaving it off changes no request, as it is kept for the compiler alone or
   * is written on a type the client restates. One on a type is left off too where it is, or names,
   * a type javac hides, whether source or a class file carries it.
   */
  record LeaveOff() implements Decision {}

  /**
   * The client is refused: Spring could read the annotation, so leaving it off would change the
   * request, and the package cannot write it, for {@code reason}.
   */
  record Refuse(AnnotationSpecs.Refusable reason) implements Decision {}

  /**
   * The client waits for a later round to bring {@code name}, which the annotation names in source:
   * a type javac could not resolve this round, or another version of one, or a value javac could
   * not resolve. A copy read now would be left off, and an HKJ client meta-annotation, read in
   * place of being copied, would give a wrong value: a group of {@code "<error>"}, or a status or
   * an error class the processor cannot read.
   *
   * @param name what is waited for, as a report names it
   * @param classValue whether it is a class set as a value, which javac hands over with no name, so
   *     the name says only where it is set
   */
  record Await(String name, boolean classValue) implements Decision {}

  /**
   * The client is refused: {@code annotation}, as a refusal names it, stands on an interface, a
   * method or a parameter, where Spring could read it, and is, or names, {@code name}, which javac
   * hides though a round brought {@code written}, the top-level type a processor wrote that it
   * belongs to, as {@link HiddenTypes} says. No round shows what a copy has to be checked against:
   * the members, retention and target of an annotation type, or the supertypes of a class a value
   * names.
   *
   * @param written the top-level type a processor wrote
   * @param name the hidden type, as javac names it
   * @param annotation the annotation, as a refusal names it
   * @param where how the annotation reaches the type, as {@link AnnotationSpecs.Missing} says it,
   *     where it neither is the type nor names it in a value it sets
   */
  record Hidden(TypeElement written, String name, String annotation, Optional<String> where)
      implements Decision {}

  /** The refusal of an annotation that is, or names, a type javac hides, if it is one. */
  private Optional<Hidden> hides(AnnotationMirror annotation) {
    return hidden
        .hiddenIn(annotation)
        .map(
            found ->
                new Hidden(
                    found.written(),
                    found.type().asElement().toString(),
                    "@" + annotation.getAnnotationType(),
                    Optional.empty()));
  }

  /**
   * The refusal of an annotation Spring could read that the package cannot write, for {@code
   * reason}: where that is a type it reaches through a default, a bound or a supertype, and javac
   * hides the type, no dependency supplies it.
   */
  private Decision refusalOf(AnnotationMirror annotation, AnnotationSpecs.Refusable reason) {
    return reason instanceof AnnotationSpecs.Missing(TypeMirror type, Optional<String> where)
        ? hidden
            .hiding(type)
            .<Decision>map(
                written ->
                    new Hidden(
                        written,
                        ((DeclaredType) type).asElement().toString(),
                        "@" + annotation.getAnnotationType(),
                        where))
            .orElseGet(() -> new Refuse(reason))
        : new Refuse(reason);
  }

  /**
   * What the generated client does with {@code annotation}, which {@code writer} carries and whose
   * copy would be written at {@code place}. In order: one whose reading stops, in source, at
   * something javac could not resolve, or at another version of a type, waits, whatever else is
   * true of it; one the processor reads in place of copying is left off; one the package can write
   * is copied; and one it cannot is refused where Spring could read it, and otherwise left off. The
   * reading stops at the first part it cannot write, in the order {@link
   * AnnotationSpecs#writabilityIn} reads them. Before any of that, one that is a type javac hides,
   * or names one in a value it sets, is left off on a type the client restates and refused anywhere
   * else, whether source or a class file carries it. One a class file carries that reaches such a
   * type another way is decided in its turn: refused for it where Spring could read it, and left
   * off on a type the client restates.
   *
   * <p>A type missing from the classpath, or another version of one, is the processor's to refuse
   * only where a class file names it. So is a {@code @Target} constant this JDK lacks, which javac
   * refuses itself where source carries it, so that one is left off there.
   *
   * @param annotation the annotation as the writer carries it
   * @param place where its copy would be written
   * @param writer the declaration that carries it: a type, or a method for the method and its
   *     parameters
   * @return the decision
   */
  Decision decide(AnnotationMirror annotation, AnnotationSpecs.Place place, Element writer) {
    Optional<Hidden> hides = hides(annotation);
    if (hides.isPresent()) {
      // Of those on a type, Spring reads only jspecify's @Nullable, so no request changes.
      return place == AnnotationSpecs.Place.TYPE_USE ? LEAVE_OFF : hides.get();
    }
    AnnotationSpecs.Writability writability =
        AnnotationSpecs.writabilityIn(annotation, place, targetPackage, elements, types);
    boolean fromSource = !classFiles().readFrom(writer);
    return switch (writability) {
      // javac hands over a value it could not resolve as this mark only in source; a class file
      // holds what it names, resolved or not.
      case AnnotationSpecs.Unresolved(String annotationType, String member, boolean takesClass) ->
          new Await("a value of @" + annotationType + "'s " + member, takesClass);
      case AnnotationSpecs.Missing missing when fromSource -> new Await(missing.named(), false);
      case AnnotationSpecs.Skewed(String type, String _) when fromSource -> new Await(type, false);
      // javac refuses this one itself where the source carries it, and no round brings a constant.
      case AnnotationSpecs.UnknownTargetKind _ when fromSource -> LEAVE_OFF;
      case AnnotationSpecs.Writability _ when readInPlace(annotation, place) -> LEAVE_OFF;
      // Another processor meets a copy on the native interface as it met the client.
      case AnnotationSpecs.Writable _
          when place == AnnotationSpecs.Place.TYPE
              && !isSuppressWarnings(annotation)
              && !seenBySpring(annotation, writer) ->
          LEAVE_OFF;
      case AnnotationSpecs.Writable(Set<Lint> warnings) -> new Copy(warnings);
      // Of those on a type, Spring reads only jspecify's @Nullable, so no request changes.
      case AnnotationSpecs.Refusable _ when place == AnnotationSpecs.Place.TYPE_USE -> LEAVE_OFF;
      case AnnotationSpecs.Refusable reason ->
          seenBySpring(annotation, writer) ? refusalOf(annotation, reason) : LEAVE_OFF;
    };
  }

  /**
   * The annotations one generated declaration carries: each of {@code carried} that the client
   * copies, written by {@code copy}. The warnings their deprecated parts would draw there are
   * suppressed on the declaration, together with {@code drawn}, what the rest of it draws, such as
   * a deprecated method it overrides or a deprecated type it names.
   *
   * <p>The suppression covers the whole declaration, as {@code @SuppressWarnings} does. A
   * deprecation belongs where the annotation is written, as javac reports it there, so the copy
   * keeps the annotation, which Spring reads, and drops only the warning. The declaration's own
   * suppression, a {@code @SuppressWarnings} it already carries, takes the categories in, since a
   * declaration can carry only one.
   *
   * <p>One the client leaves off is not written. One it refuses or waits for, or one javac hides,
   * is never met here, since nothing is generated for that client this round; met, it stops the
   * client with an internal error in place of a copy that would change the request.
   */
  List<AnnotationSpec> copiesOf(
      List<Carried> carried,
      AnnotationSpecs.Place place,
      Function<AnnotationMirror, AnnotationSpec> copy,
      Set<Lint> drawn) {
    record Copied(AnnotationMirror annotation, Copy decision) {}
    List<Copied> copied =
        carried.stream()
            .flatMap(
                one ->
                    switch (decide(one.annotation(), place, one.writer())) {
                      case Copy decision -> Stream.of(new Copied(one.annotation(), decision));
                      case LeaveOff _ -> Stream.empty();
                      case Refuse _, Await _, Hidden _ ->
                          throw new IllegalStateException(
                              "@"
                                  + one.annotation().getAnnotationType()
                                  + " reached the copy of"
                                  + " a client that is refused or waits");
                    })
            .toList();
    // In name order, as the enum declares them, so the copy reads the same on every run.
    Set<Lint> warnings =
        Stream.concat(
                drawn.stream(), copied.stream().flatMap(one -> one.decision().warnings().stream()))
            .collect(Lint.inNameOrder());
    return AnnotationSpecs.suppressing(
        warnings, copied.stream().map(one -> copy.apply(one.annotation())).toList());
  }

  /** An annotation, with the declaration that carries it. */
  record Carried(AnnotationMirror annotation, Element writer) {

    /** Each of a declaration's annotations, with the declaration. */
    static List<Carried> by(Element writer, List<? extends AnnotationMirror> annotations) {
      return annotations.stream().map(annotation -> new Carried(annotation, writer)).toList();
    }
  }

  /**
   * Whether Spring could read {@code missing}, an annotation type javac could not resolve, that
   * {@code writer}'s annotations name: the writer's class file says, as {@link
   * ClassFiles#keepsForTheCompilerAlone} reads it. One retained for the compiler alone cannot be.
   */
  boolean springCouldRead(Element writer, DeclaredType missing) {
    return !classFiles().keepsForTheCompilerAlone(writer, missing);
  }

  /**
   * Whether the processor reads an annotation in place of copying it, or has no use for a copy at
   * {@code place}: an HKJ client meta-annotation, which it acts on instead; an {@code @Override},
   * which would not compile on the native interface, as that extends nothing; and, on a method or a
   * parameter, a {@code @SuppressWarnings}. Each generated method suppresses what it draws itself,
   * so a copy would only add categories it does not draw, and a base read from a jar has lost the
   * annotation, which has source retention; leaving it off makes the generated sources the same
   * whether the base is alongside or in a jar. The client's own type-level one is copied, and what
   * the native interface draws is merged into it.
   */
  private static boolean readInPlace(AnnotationMirror annotation, AnnotationSpecs.Place place) {
    String type =
        ((TypeElement) annotation.getAnnotationType().asElement()).getQualifiedName().toString();
    return READ_IN_PLACE.contains(type)
        || type.equals(Override.class.getCanonicalName())
        || (place != AnnotationSpecs.Place.TYPE && isSuppressWarnings(annotation));
  }

  /** Whether an annotation is {@code @SuppressWarnings}, which the native interface needs. */
  private static boolean isSuppressWarnings(AnnotationMirror annotation) {
    return ((TypeElement) annotation.getAnnotationType().asElement())
        .getQualifiedName()
        .contentEquals(SuppressWarnings.class.getCanonicalName());
  }

  /**
   * Whether Spring could read an annotation {@code writer} carries: one whose type is retained at
   * run time, which Spring reads by reflection, or, for a type javac could not resolve, one {@link
   * #springCouldRead} says it could.
   */
  private boolean seenBySpring(AnnotationMirror annotation, Element writer) {
    DeclaredType type = annotation.getAnnotationType();
    return type.getKind() == TypeKind.ERROR
        ? springCouldRead(writer, type)
        : HttpExchanges.retainedAtRunTime((TypeElement) type.asElement());
  }
}
