// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.optics.processing.internal;

import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import javax.annotation.processing.Messager;
import javax.annotation.processing.ProcessingEnvironment;
import javax.lang.model.SourceVersion;
import javax.lang.model.element.AnnotationMirror;
import javax.lang.model.element.AnnotationValue;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.util.Elements;
import javax.tools.Diagnostic;
import org.higherkindedj.optics.processing.util.ProcessorUtils;

/**
 * The shared what/why/fix diagnostic format for HKJ annotation processors.
 *
 * <p>Every processor-reported problem should tell the user three things: <b>what</b> is wrong
 * (naming the offending element), <b>why</b> it is a problem (what the processor found or needs),
 * and how to <b>fix</b> it (the exact remedy, as an imperative sentence). The reference shape:
 *
 * <pre>
 * &#64;GenerateMapping: target field 'UserDto.fullName' has no source. Found on User:
 * [name, email, age]. Add a &#64;MapField(to="fullName") method to the MappingSpec, supply a
 * leaf-optic default method, or drop the field.
 * </pre>
 *
 * <p>Callers pass the three parts as complete sentences; {@link #format} joins them after the
 * annotation tag. New processors should use this from their first diagnostic; existing ones are
 * migrated as they are touched.
 */
public final class Diagnostics {

  /** Where the Java-level diagnostics send the user: the release the library is built on. */
  private static final String AT_RELEASE_25 =
      "at release 25, the release Higher-Kinded-J is built on, with javac's --release 25, Gradle's"
          + " options.release or Maven's maven.compiler.release set to 25.";

  private Diagnostics() {}

  /**
   * Reports an error in the what/why/fix format, attached to {@code element}.
   *
   * @param messager the processing-round messager; must not be null
   * @param element the offending element; must not be null
   * @param annotation the annotation tag, for example {@code "@GenerateFocus"}; must not be null
   * @param what one sentence naming what is wrong; must not be null
   * @param why one sentence of context: what was found or needed; must not be null
   * @param fix one imperative sentence prescribing the remedy; must not be null
   */
  public static void error(
      Messager messager, Element element, String annotation, String what, String why, String fix) {
    Objects.requireNonNull(messager, "messager must not be null");
    Objects.requireNonNull(element, "element must not be null");
    messager.printMessage(Diagnostic.Kind.ERROR, format(annotation, what, why, fix), element);
  }

  /**
   * Reports a warning in the what/why/fix format, attached to {@code element}.
   *
   * @param messager the processing-round messager; must not be null
   * @param element the offending element; must not be null
   * @param annotation the annotation tag; must not be null
   * @param what one sentence naming what is wrong; must not be null
   * @param why one sentence of context; must not be null
   * @param fix one imperative sentence prescribing the remedy; must not be null
   */
  public static void warning(
      Messager messager, Element element, String annotation, String what, String why, String fix) {
    Objects.requireNonNull(messager, "messager must not be null");
    Objects.requireNonNull(element, "element must not be null");
    messager.printMessage(Diagnostic.Kind.WARNING, format(annotation, what, why, fix), element);
  }

  /**
   * Whether {@code @SuppressWarnings(id)} sits on {@code element} or on a declaration enclosing it,
   * so a warning its reporter checks first can be kept quiet where it is meant, as {@code
   * hkj-checker} honours its check ids. {@code "all"} is not honoured, since it is the compiler's
   * own lint switch.
   *
   * <p>The annotation is read from its mirror, never through a proxy. An id set to a constant javac
   * could not resolve yet, one another processor writes in a later round, counts as suppressing
   * {@code id}, since it may resolve to it (see {@link ProcessorUtils#unresolvedMark}). The warning
   * is decided in the round it is asked about, so one the id turns out not to name is not reported.
   *
   * <p>{@code @SuppressWarnings} is retained only in source, so this reads an element from a class
   * file as never suppressed. A processor deciding whether to warn about a declaration of a type it
   * is generating for asks {@link #mayWarn} instead, as Gradle's incremental build hands an
   * unchanged one over in its class file.
   *
   * @param element the element the warning is about; must not be null
   * @param id the warning's suppression id; must not be null
   * @return whether the warning is suppressed there
   */
  public static boolean suppressed(Element element, String id) {
    Objects.requireNonNull(element, "element must not be null");
    Objects.requireNonNull(id, "id must not be null");
    // Every declaration's enclosing chain ends at its package.
    for (Element at = element; at.getKind() != ElementKind.PACKAGE; at = at.getEnclosingElement()) {
      AnnotationMirror suppression =
          ProcessorUtils.findAnnotation(at, SuppressWarnings.class.getCanonicalName());
      if (suppression != null
          && ids(ProcessorUtils.getAnnotationValue(suppression, "value"))
              .anyMatch(
                  value -> ProcessorUtils.unresolvedMark(value) || id.equals(value.getValue()))) {
        return true;
      }
    }
    return false;
  }

  /**
   * The ids a {@code SuppressWarnings} value names. javac hands an array member's value over as a
   * list, an id written bare included; a value handed over bare is read as the one id it is.
   */
  private static Stream<AnnotationValue> ids(AnnotationValue value) {
    return value.getValue() instanceof List<?> ids
        ? ids.stream().map(AnnotationValue.class::cast)
        : Stream.of(value);
  }

  /**
   * Whether a processor may report a suppressible warning about a declaration of a type it is
   * generating for. It may unless {@code @SuppressWarnings(id)} sits on the declaration or on one
   * enclosing it, as {@link #suppressed(Element, String)} reads, or the compiler read the
   * declaration from a class file. Gradle's incremental build hands an unchanged annotated type to
   * an aggregating processor by name, and javac reads it from the class file the last build wrote,
   * where no {@code @SuppressWarnings} survives. That build checked the declaration and reported or
   * suppressed each warning about it, so the warning is not reported again, as javac repeats none
   * of its own lint warnings for a class it does not recompile. A declaration whose file the
   * compiler cannot place is read as source.
   *
   * <p>Never ask it about a dependency's declaration: that class file reads the same way, so a
   * warning about it would never be reported. Ask {@link #suppressed(Element, String)} there.
   *
   * @param elements the compilation's element utilities; must not be null
   * @param declaration a declaration of a type the processor is generating for; must not be null
   * @param id the warning's suppression id; must not be null
   * @return whether the warning may be reported
   * @since 0.6.0
   */
  public static boolean mayWarn(Elements elements, Element declaration, String id) {
    Objects.requireNonNull(elements, "elements must not be null");
    Objects.requireNonNull(declaration, "declaration must not be null");
    Objects.requireNonNull(id, "id must not be null");
    return !suppressed(declaration, id) && !ProcessorUtils.readFromClassFile(elements, declaration);
  }

  /**
   * Whether a processor may report a suppressible warning about a member of a type it is generating
   * for, one the type declares or one it inherits. {@link #mayWarn(Elements, Element, String)} is
   * to say so of the type, and nothing is to suppress the warning at the member, whose enclosing
   * declarations are another type's where it is inherited.
   *
   * <p>A supertype of this source set that Gradle's incremental build did not recompile has lost
   * any {@code @SuppressWarnings} it was written with. Its members draw no warning, as one the
   * author suppressed there would come back with each such build. So a type that begins to inherit
   * the member in one draws its warning in the next build that compiles the supertype too. A
   * dependency's supertype has lost the annotation as well, but this project compiles it in no
   * build, so its members draw the warning, which the type can suppress.
   *
   * @param env the processing environment; must not be null
   * @param type the type the processor is generating for; must not be null
   * @param member the member the warning is about; must not be null
   * @param id the warning's suppression id; must not be null
   * @return whether the warning may be reported
   * @since 0.7.0
   */
  public static boolean mayWarn(
      ProcessingEnvironment env, TypeElement type, ExecutableElement member, String id) {
    Objects.requireNonNull(env, "env must not be null");
    Objects.requireNonNull(member, "member must not be null");
    Elements elements = env.getElementUtils();
    // A method's enclosing element is the class or interface declaring it.
    TypeElement declaring = (TypeElement) member.getEnclosingElement();
    return mayWarn(elements, type, id)
        && !suppressed(member, id)
        && (ProcessorUtils.compiledFromSource(elements, declaring)
            || !ProcessorUtils.ofThisSourceSet(env, declaring));
  }

  /**
   * Reports a note in the what/why/fix format, attached to {@code element}.
   *
   * <p>A note is for a gap the author should know about but may be unable to close where it is
   * reported — a generated method that is missing from a class that is otherwise sound. Unlike a
   * warning, a note does not fail a {@code -Werror} build, which matters because javac does not
   * apply {@code @SuppressWarnings} to a {@link Messager} warning: one is suppressible only where
   * its reporter asks {@link #suppressed} first.
   *
   * @param messager the processing-round messager; must not be null
   * @param element the element the note is about; must not be null
   * @param annotation the annotation tag; must not be null
   * @param what one sentence naming the gap; must not be null
   * @param why one sentence of context; must not be null
   * @param fix one imperative sentence prescribing the remedy; must not be null
   */
  public static void note(
      Messager messager, Element element, String annotation, String what, String why, String fix) {
    Objects.requireNonNull(messager, "messager must not be null");
    Objects.requireNonNull(element, "element must not be null");
    messager.printMessage(Diagnostic.Kind.NOTE, format(annotation, what, why, fix), element);
  }

  /**
   * Reports a message in the what/why/fix format located at an annotation on {@code element}, or at
   * one of the annotation's values, so the compiler points at what was written rather than at the
   * declaration.
   *
   * @param messager the processing-round messager; must not be null
   * @param kind the severity; must not be null
   * @param element the annotated element; must not be null
   * @param annotationMirror the annotation the message is about; must not be null
   * @param value the value to point at, or null to point at the annotation
   * @param annotation the annotation tag; must not be null
   * @param what one sentence naming what is wrong; must not be null
   * @param why one sentence of context; must not be null
   * @param fix one imperative sentence prescribing the remedy; must not be null
   */
  public static void reportAt(
      Messager messager,
      Diagnostic.Kind kind,
      Element element,
      AnnotationMirror annotationMirror,
      AnnotationValue value,
      String annotation,
      String what,
      String why,
      String fix) {
    Objects.requireNonNull(messager, "messager must not be null");
    Objects.requireNonNull(kind, "kind must not be null");
    Objects.requireNonNull(element, "element must not be null");
    Objects.requireNonNull(annotationMirror, "annotationMirror must not be null");
    messager.printMessage(
        kind, format(annotation, what, why, fix), element, annotationMirror, value);
  }

  /**
   * Reports a generated file javac could not place in a module, since more than one module being
   * compiled declares its package (see {@link ProcessorUtils#compiledModulesDeclaring}).
   *
   * @param messager the processing-round messager; must not be null
   * @param element the element the file is generated for; must not be null
   * @param annotation the annotation tag; must not be null
   * @param file what could not be written, for example {@code "the generated class
   *     'com.example.MImpl'"}
   * @param packageName the file's package; must not be null
   * @param modules the modules declaring the package; must not be null
   * @param reason what the filer reported; must not be null
   */
  public static void sharedPackage(
      Messager messager,
      Element element,
      String annotation,
      String file,
      String packageName,
      List<String> modules,
      String reason) {
    error(
        messager,
        element,
        annotation,
        "could not write "
            + file
            + ": its package '"
            + packageName
            + "' is declared by more than one module being compiled ("
            + modules.stream().map(module -> "'" + module + "'").collect(Collectors.joining(", "))
            + ").",
        "javac writes a generated class into the module that declares its package, and cannot"
            + " choose between them. The filer reported: "
            + reason,
        "Declare the package in only one of those modules, or compile the modules separately.");
  }

  /**
   * Reports each annotated element where the compilation is below Java 16, and says whether it is.
   * Below Java 16, javac reads a record from a class file as a plain class, so a processor whose
   * inputs must be records can only misdescribe them; below Java 9 it also has no modules, where
   * {@code Elements.getModuleOf} returns null. It reports this on each element in place of reading
   * them.
   *
   * @param messager the processing-round messager; must not be null
   * @param source the compilation's source version, from {@code getSourceVersion()}; must not be
   *     null
   * @param annotated the elements this round annotated with {@code annotation}; must not be null
   * @param annotation the annotation tag, for example {@code "@GenerateMapping"}; must not be null
   * @return whether the compilation is below Java 16, where the caller generates nothing
   */
  public static boolean refusesBelowJava16(
      Messager messager,
      SourceVersion source,
      Set<? extends Element> annotated,
      String annotation) {
    Objects.requireNonNull(messager, "messager must not be null");
    Objects.requireNonNull(source, "source must not be null");
    Objects.requireNonNull(annotated, "annotated must not be null");
    Objects.requireNonNull(annotation, "annotation must not be null");
    if (source.compareTo(SourceVersion.RELEASE_16) >= 0) {
      return false;
    }
    annotated.forEach(
        element ->
            error(
                messager,
                element,
                annotation,
                "this compilation is at Java "
                    + javaLevel(source)
                    + ", where javac reads a record as a plain class.",
                "The processor reads records, and javac reads a compiled record as one only from"
                    + " Java 16.",
                "Compile " + AT_RELEASE_25));
    return true;
  }

  /**
   * A shape refusal's fix, followed below Java 17 by a sentence saying how javac reads records and
   * sealed interfaces there. Below Java 16 javac reads a record from a class file as a plain class,
   * and below Java 17 a sealed interface as an open one, so a type refused for its shape may be the
   * very shape the processor asked for.
   *
   * @param source the compilation's source version, from {@code getSourceVersion()}; must not be
   *     null
   * @param fix the refusal's fix; must not be null
   * @return {@code fix}, with the sentence below Java 17 (non-null)
   */
  public static String fixAtJavaLevel(SourceVersion source, String fix) {
    Objects.requireNonNull(source, "source must not be null");
    Objects.requireNonNull(fix, "fix must not be null");
    if (source.compareTo(SourceVersion.RELEASE_17) >= 0) {
      return fix;
    }
    boolean recordsToo = source.compareTo(SourceVersion.RELEASE_16) < 0;
    return fix
        + " This compilation is at Java "
        + javaLevel(source)
        + ", where javac reads "
        + (recordsToo
            ? "a record as a plain class and a sealed interface as an open one: if the type is a"
                + " record or a sealed interface, compile "
            : "a sealed interface as an open one: if the type is a sealed interface, compile ")
        + AT_RELEASE_25;
  }

  /**
   * Reports {@code element} where the compilation is below {@code needed}, the Java level of the
   * code the processor would write for it, and says whether it is. javac refuses that code inside
   * the generated file below that level, so the processor reports this on the declaration in place
   * of writing it.
   *
   * @param messager the processing-round messager; must not be null
   * @param source the compilation's source version, from {@code getSourceVersion()}; must not be
   *     null
   * @param needed the Java level the generated code needs; must not be null
   * @param element the declaration the code would be written for; must not be null
   * @param annotation the annotation tag, for example {@code "@GenerateMapping"}; must not be null
   * @param writes what the generated code does that needs {@code needed}, as a clause; must not be
   *     null
   * @return whether the compilation is below {@code needed}, where the caller writes nothing
   */
  public static boolean refusesBelow(
      Messager messager,
      SourceVersion source,
      SourceVersion needed,
      Element element,
      String annotation,
      String writes) {
    Objects.requireNonNull(messager, "messager must not be null");
    Objects.requireNonNull(source, "source must not be null");
    Objects.requireNonNull(needed, "needed must not be null");
    Objects.requireNonNull(element, "element must not be null");
    Objects.requireNonNull(annotation, "annotation must not be null");
    Objects.requireNonNull(writes, "writes must not be null");
    if (source.compareTo(needed) >= 0) {
      return false;
    }
    error(
        messager,
        element,
        annotation,
        "this compilation is at Java " + javaLevel(source) + ", and " + writes + ".",
        "javac accepts that code from Java " + javaLevel(needed) + ".",
        "Compile " + AT_RELEASE_25);
    return true;
  }

  /** The Java level a source version names: {@code "8"} for {@code RELEASE_8}. */
  private static String javaLevel(SourceVersion source) {
    return source.name().substring("RELEASE_".length());
  }

  /**
   * Lists names as a sentence does, for example {@code a}, {@code a and b}, or {@code a, b and c}.
   *
   * @param names the names to list, in order; must not be null or empty
   * @param conjunction the word before the last name, such as {@code and} or {@code or}; must not
   *     be null
   * @return the names as one phrase
   */
  public static String joinNames(List<String> names, String conjunction) {
    Objects.requireNonNull(names, "names must not be null");
    Objects.requireNonNull(conjunction, "conjunction must not be null");
    return names.size() == 1
        ? names.getFirst()
        : String.join(", ", names.subList(0, names.size() - 1))
            + " "
            + conjunction
            + " "
            + names.getLast();
  }

  /**
   * What a message calls each of several things: a short name, or the full one for all where two of
   * them share a short one. Each name is given once.
   *
   * @param named the things to name, in order; must not be null
   * @param briefly the short name; must not be null
   * @param inFull the name no two different things share; must not be null
   * @return the names, in order (non-null)
   * @param <T> what is named
   * @since 0.7.0
   */
  public static <T> List<String> tellApart(
      List<T> named, Function<? super T, String> briefly, Function<? super T, String> inFull) {
    Objects.requireNonNull(named, "named must not be null");
    Objects.requireNonNull(briefly, "briefly must not be null");
    Objects.requireNonNull(inFull, "inFull must not be null");
    List<String> brief = named.stream().map(briefly).distinct().toList();
    List<String> full = named.stream().map(inFull).distinct().toList();
    return brief.size() == full.size() ? brief : full;
  }

  /**
   * Types in quotes, listed as a sentence does and told apart as {@link #tellApart} says.
   *
   * @param types the types to name, in order; must not be null or empty
   * @return their names as one phrase (non-null)
   * @since 0.7.0
   */
  public static String joinTypes(List<TypeElement> types) {
    return joinNames(
        tellApart(
            types,
            type -> "'" + type.getSimpleName() + "'",
            type -> "'" + type.getQualifiedName() + "'"),
        "and");
  }

  /**
   * Joins the three parts after the annotation tag: {@code "@Tag: what why fix"}.
   *
   * @param annotation the annotation tag; must not be null
   * @param what one sentence naming what is wrong; must not be null
   * @param why one sentence of context; must not be null
   * @param fix one imperative sentence prescribing the remedy; must not be null
   * @return the formatted message (non-null)
   */
  public static String format(String annotation, String what, String why, String fix) {
    Objects.requireNonNull(annotation, "annotation must not be null");
    Objects.requireNonNull(what, "what must not be null");
    Objects.requireNonNull(why, "why must not be null");
    Objects.requireNonNull(fix, "fix must not be null");
    return annotation
        + ": "
        + ensureSentence(what)
        + " "
        + ensureSentence(why)
        + " "
        + ensureSentence(fix);
  }

  /** Trims and guarantees sentence-ending punctuation, so sloppy callers still format cleanly. */
  private static String ensureSentence(String part) {
    String trimmed = part.trim();
    if (trimmed.isEmpty()) {
      return trimmed;
    }
    char last = trimmed.charAt(trimmed.length() - 1);
    return (last == '.' || last == '?' || last == '!') ? trimmed : trimmed + ".";
  }
}
