// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.optics.processing.internal;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.JavaFile;
import java.io.IOException;
import java.io.Writer;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import javax.annotation.processing.FilerException;
import javax.annotation.processing.ProcessingEnvironment;
import javax.lang.model.SourceVersion;
import javax.lang.model.element.AnnotationMirror;
import javax.lang.model.element.AnnotationValue;
import javax.lang.model.element.Element;
import javax.lang.model.element.TypeElement;
import javax.lang.model.util.Elements;
import javax.tools.Diagnostic;
import org.higherkindedj.optics.processing.util.ProcessorUtils;

/**
 * Where a generator writes a class: it checks that no class it did not generate already has the
 * name, writes the class, and reports a write that fails all the same.
 *
 * <p>javac's Filer refuses a name a source of the compilation declares, in words that name no
 * generator, and writes over a class it reads from a class file with no more than a lint warning.
 * Gradle's incremental build reads a hand-written class it did not recompile from that class file,
 * so a generated class would replace it there, where a clean build fails. Each {@code write} here
 * refuses both before anything is written, with one message, so that a clean build and an
 * incremental one report the same error. Every generator in hkj-processor writes through it, as
 * {@code ProcessorArchitectureRules} and {@code ClassFileReprocessingTest} hold each to.
 *
 * @since 0.6.0
 */
public final class GeneratedNames {

  private static final String GENERATED = "org.higherkindedj.optics.annotations.Generated";

  // HkjHttpClientProcessor.refusesTaken words its refusal the same way, so that one quoted fragment
  // finds both in the book.
  private static final String TAKEN_WHY =
      "That class is declared in this compilation, or read from a class file without HKJ's"
          + " @Generated, such as a dependency's, another processor's output from an earlier build,"
          + " or a hand-written class Gradle's incremental build did not recompile. A generated"
          + " class cannot take its name.";

  private static final String GENERATED_EARLIER =
      "It was generated earlier in this compilation, for another declaration or by another"
          + " processor, or it is an earlier build's output compiled again as a source.";

  private GeneratedNames() {}

  /**
   * A generated class a generator writes as text.
   *
   * @param name the class's name, a top-level class, as a source file declares
   * @param text its source
   */
  public record Source(ClassName name, String text) {

    /**
     * Rejects a missing name or text, and a nested class's name.
     *
     * @throws NullPointerException if either is null
     * @throws IllegalArgumentException if {@code name} is a nested class's
     */
    public Source {
      Objects.requireNonNull(name, "name must not be null");
      Objects.requireNonNull(text, "text must not be null");
      if (name.enclosingClassName() != null) {
        throw new IllegalArgumentException(
            "name must be a top-level class, not " + name.canonicalName());
      }
    }
  }

  /**
   * Refuses, at an annotation's attribute, a class name that a class no HKJ generator wrote already
   * has, and says whether it refused it, for a generator that names the attribute that made the
   * name. That class is declared in a source of this compilation, or read from a class file,
   * without HKJ's {@code org.higherkindedj.optics.annotations.Generated}. A class carrying the mark
   * is a generator's output: this build's from an earlier run, which Gradle deletes before the next
   * and javac's Filer writes over otherwise, a dependency's, which it writes over too, or one
   * written in an earlier round of this compilation, which the Filer refuses and {@code write}
   * reports as a generated class of that name. Where the compiler cannot say where it read the
   * class from, as only javac can (see {@link ProcessorUtils#compiledFromSource}), the class is
   * left to the Filer too. Each {@code write} makes the same check at the element, so a generator
   * needs this only to point at the attribute. Where {@code value} is null the error points at the
   * annotation, as an attribute left at its default has no value to point at.
   *
   * @param env the processing environment; must not be null
   * @param at the element the class is generated for; must not be null
   * @param annotation the annotation on {@code at} that names the class; must not be null
   * @param value the attribute that names it, or null where it is left at its default
   * @param tag the annotation the error is reported under; must not be null
   * @param name the class about to be written; must not be null
   * @param rename how else the generated class could take another name, as a clause; must not be
   *     null
   * @return whether the name was refused, and nothing should be written
   */
  public static boolean refusesTaken(
      ProcessingEnvironment env,
      Element at,
      AnnotationMirror annotation,
      AnnotationValue value,
      String tag,
      ClassName name,
      String rename) {
    Objects.requireNonNull(env, "env must not be null");
    Objects.requireNonNull(at, "at must not be null");
    Objects.requireNonNull(annotation, "annotation must not be null");
    Objects.requireNonNull(tag, "tag must not be null");
    Objects.requireNonNull(name, "name must not be null");
    Objects.requireNonNull(rename, "rename must not be null");
    Optional<Refusal> refusal = refusalOf(env, name.canonicalName(), rename);
    refusal.ifPresent(
        taken ->
            Diagnostics.reportAt(
                env.getMessager(),
                Diagnostic.Kind.ERROR,
                at,
                annotation,
                value,
                tag,
                taken.what(),
                taken.why(),
                taken.fix()));
    return refusal.isPresent();
  }

  /**
   * Writes {@code file} unless its name is refused, and says whether it wrote it, with each
   * originating element its {@code TypeSpec} names that the Filer can be handed (see {@link
   * #placeableOrigins}). A name is refused where its package is not a package name, or where a
   * class no HKJ generator wrote already has it (see {@link #refusesTaken(ProcessingEnvironment,
   * Element, AnnotationMirror, AnnotationValue, String, ClassName, String)}). A failed write is
   * reported at {@code at}: a name the Filer had already given out as a generated class of that
   * name, a package more than one module being compiled declares as {@link
   * Diagnostics#sharedPackage} says, and any other failure with what the Filer said.
   *
   * @param env the processing environment; must not be null
   * @param at the element the class is generated for; must not be null
   * @param tag the annotation an error is reported under; must not be null
   * @param file the generated class; must not be null
   * @param rename how else the generated class could take another name, as a clause; must not be
   *     null
   * @return whether the file was written
   */
  public static boolean write(
      ProcessingEnvironment env, Element at, String tag, JavaFile file, String rename) {
    return write(env, at, tag, file, rename, GENERATED_EARLIER);
  }

  /**
   * {@link #write(ProcessingEnvironment, Element, String, JavaFile, String)}, saying how a name a
   * generated class already has came to repeat, for a generator whose names can, such as one
   * joining a nested type's enclosing names.
   *
   * @param env the processing environment; must not be null
   * @param at the element the class is generated for; must not be null
   * @param tag the annotation an error is reported under; must not be null
   * @param file the generated class; must not be null
   * @param rename how else the generated class could take another name, as a clause; must not be
   *     null
   * @param repeats one or two sentences on how two declarations come to share the name; must not be
   *     null
   * @return whether the file was written
   */
  public static boolean write(
      ProcessingEnvironment env,
      Element at,
      String tag,
      JavaFile file,
      String rename,
      String repeats) {
    Objects.requireNonNull(file, "file must not be null");
    return writeEach(env, at, tag, List.of(pending(env, file)), rename, repeats);
  }

  /**
   * Writes each of {@code files}, as {@link #write(ProcessingEnvironment, Element, String,
   * JavaFile, String)} writes one, and says whether it wrote them all. Every name is checked before
   * the first file is written, so that a refusal leaves none of them written, and writing stops at
   * the first that fails.
   *
   * @param env the processing environment; must not be null
   * @param at the element the classes are generated for; must not be null
   * @param tag the annotation an error is reported under; must not be null
   * @param files the generated classes; must not be null
   * @param rename how else the generated classes could take other names, as a clause; must not be
   *     null
   * @return whether every file was written
   */
  public static boolean writeAll(
      ProcessingEnvironment env, Element at, String tag, List<JavaFile> files, String rename) {
    Objects.requireNonNull(files, "files must not be null");
    return writeEach(
        env,
        at,
        tag,
        files.stream().map(file -> pending(env, file)).toList(),
        rename,
        GENERATED_EARLIER);
  }

  /**
   * {@link #writeAll}, for classes a generator writes as text, with {@code at} as each one's
   * originating element where the Filer can be handed it (see {@link #placeableOrigins}).
   *
   * @param env the processing environment; must not be null
   * @param at the element the classes are generated for, and originate from; must not be null
   * @param tag the annotation an error is reported under; must not be null
   * @param sources the generated classes, in the order to write them; must not be null
   * @param rename how else the generated classes could take other names, as a clause; must not be
   *     null
   * @return whether every source was written
   */
  public static boolean writeSources(
      ProcessingEnvironment env, Element at, String tag, List<Source> sources, String rename) {
    Objects.requireNonNull(sources, "sources must not be null");
    return writeEach(
        env,
        at,
        tag,
        sources.stream()
            .map(source -> Objects.requireNonNull(source, "source must not be null"))
            .map(
                source ->
                    new Pending(
                        source.name(),
                        () -> {
                          try (Writer writer =
                              env.getFiler()
                                  .createSourceFile(
                                      source.name().canonicalName(), placeableOrigins(List.of(at)))
                                  .openWriter()) {
                            writer.write(source.text());
                          }
                        }))
            .toList(),
        rename,
        GENERATED_EARLIER);
  }

  /** A generated class not yet written, and how to write it. */
  private record Pending(ClassName name, Write write) {}

  @FunctionalInterface
  private interface Write {
    void run() throws IOException;
  }

  private static Pending pending(ProcessingEnvironment env, JavaFile file) {
    Objects.requireNonNull(file, "file must not be null");
    if (file.typeSpec().name() == null) {
      throw new IllegalArgumentException("file must declare a named class");
    }
    ClassName name = ClassName.get(file.packageName(), file.typeSpec().name());
    // The text JavaFile.writeTo(Filer) writes, naming only the origins the Filer can place.
    return new Pending(
        name,
        () -> {
          try (Writer writer =
              env.getFiler()
                  .createSourceFile(
                      name.canonicalName(), placeableOrigins(file.typeSpec().originatingElements()))
                  .openWriter()) {
            file.writeTo(writer);
          }
        });
  }

  /**
   * The originating elements javac's Filer can be handed: each it can place (see {@link
   * HiddenTypes#placeable}). The Filer asks which file each was read from, and javac throws for a
   * type it hides, as it hides one another processor writes where a class file names it in Gradle's
   * incremental build. Gradle reads no originating element of an aggregating processor's file, as
   * every generator in hkj-processor is, so leaving one out loses nothing.
   */
  private static Element[] placeableOrigins(List<? extends Element> originating) {
    return originating.stream().filter(HiddenTypes::placeable).toArray(Element[]::new);
  }

  private static boolean writeEach(
      ProcessingEnvironment env,
      Element at,
      String tag,
      List<Pending> pending,
      String rename,
      String repeats) {
    Objects.requireNonNull(env, "env must not be null");
    Objects.requireNonNull(at, "at must not be null");
    Objects.requireNonNull(tag, "tag must not be null");
    Objects.requireNonNull(rename, "rename must not be null");
    Objects.requireNonNull(repeats, "repeats must not be null");
    List<ClassName> names = pending.stream().map(Pending::name).toList();
    if (names.stream().distinct().count() != names.size()) {
      throw new IllegalArgumentException("each class is to be written once: " + names);
    }
    if (refusesInvalid(env, at, tag, names) || refusesTaken(env, at, tag, names, rename)) {
      return false;
    }
    for (Pending file : pending) {
      try {
        file.write().run();
      } catch (IOException failure) {
        reportWriteFailure(env, at, tag, file.name(), rename, repeats, failure);
        return false;
      }
    }
    return true;
  }

  /**
   * Refuses each package that is not a package name, as a {@code targetPackage} holding a keyword
   * or a part starting with a digit makes one, once, and says whether it refused any. The Filer
   * refuses such a name too, but in words that name no setting. A generated class's own simple name
   * is a type's name with a suffix, which javapoet has checked already.
   */
  private static boolean refusesInvalid(
      ProcessingEnvironment env, Element at, String tag, List<ClassName> names) {
    List<String> invalid =
        names.stream()
            .map(ClassName::packageName)
            .filter(pkg -> !pkg.isEmpty() && !SourceVersion.isName(pkg))
            .distinct()
            .toList();
    invalid.forEach(
        pkg ->
            Diagnostics.error(
                env.getMessager(),
                at,
                tag,
                "the generated class would be written into package '"
                    + pkg
                    + "', which is not a package name.",
                "Each part of a package's name is an identifier that is not a keyword.",
                "Give targetPackage a package name such as \"com.example.optics\", or remove it to"
                    + " write the class beside the annotated type."));
    return !invalid.isEmpty();
  }

  private static boolean refusesTaken(
      ProcessingEnvironment env, Element at, String tag, List<ClassName> names, String rename) {
    List<Refusal> refused =
        names.stream()
            .map(name -> refusalOf(env, name.canonicalName(), rename))
            .flatMap(Optional::stream)
            .toList();
    refused.forEach(
        taken ->
            Diagnostics.error(env.getMessager(), at, tag, taken.what(), taken.why(), taken.fix()));
    return !refused.isEmpty();
  }

  /** A refused name's error, in its three parts. */
  private record Refusal(String what, String why, String fix) {}

  /**
   * Why a class named {@code qualifiedName} is not a generator's to write, or empty where it is:
   * where a class without HKJ's {@code @Generated} is declared in source or read from a class file.
   * A class carrying the mark is a generator's to write over, a dependency's included, which only
   * javac's {@code -Xlint:processing} reports: a build compiling a type a second time, as a
   * multi-release overlay or a source set re-adding sources does, reads just as one would.
   */
  private static Optional<Refusal> refusalOf(
      ProcessingEnvironment env, String qualifiedName, String rename) {
    // ClassFiles.takenByUngeneratedClass in hkj-spring's client processor answers the same way.
    Elements elements = env.getElementUtils();
    TypeElement taken = elements.getTypeElement(qualifiedName);
    return taken != null
            && ProcessorUtils.findAnnotation(taken, GENERATED) == null
            && (ProcessorUtils.compiledFromSource(elements, taken)
                || ProcessorUtils.readFromClassFile(elements, taken))
        ? Optional.of(new Refusal(takenWhat(qualifiedName), TAKEN_WHY, takenFix(rename)))
        : Optional.empty();
  }

  /**
   * Reports a class the Filer would not write. javac says {@code Attempt to recreate} or {@code
   * Attempt to reopen} for a name it had already given out in this compilation, so only those are
   * reported as a generated class of that name.
   */
  private static void reportWriteFailure(
      ProcessingEnvironment env,
      Element at,
      String tag,
      ClassName name,
      String rename,
      String repeats,
      IOException failure) {
    String file = "the generated class '" + name.canonicalName() + "'";
    String said = filerSaid(failure);
    if (!(failure instanceof FilerException)) {
      Diagnostics.error(
          env.getMessager(),
          at,
          tag,
          "could not write " + file + ".",
          "The filer reported: " + said + ".",
          "Check build-output permissions and free disk space, then rebuild.");
      return;
    }
    List<String> modules =
        ProcessorUtils.compiledModulesDeclaring(env.getElementUtils(), name.packageName());
    if (modules.size() > 1) {
      Diagnostics.sharedPackage(
          env.getMessager(), at, tag, file, name.packageName(), modules, said);
      return;
    }
    if (said.startsWith("Attempt to recreate") || said.startsWith("Attempt to reopen")) {
      Diagnostics.error(
          env.getMessager(),
          at,
          tag,
          "could not write " + file + ": a generated class of that name already exists.",
          repeats + " The filer reported: " + said + ".",
          ProcessorUtils.capitalise(rename) + ".");
      return;
    }
    Diagnostics.error(
        env.getMessager(),
        at,
        tag,
        "could not write " + file + ".",
        "The Filer refused it: " + said + ".",
        // A compiler other than javac words a name it has given out its own way, so this covers
        // both.
        "Where another class has that name, "
            + rename
            + "; otherwise check the package the class is written into against the packages and"
            + " modules being compiled, then rebuild.");
  }

  /** What the Filer said, without the full stop javac sometimes ends it with. */
  private static String filerSaid(IOException failure) {
    String said = Objects.toString(failure.getMessage(), failure.getClass().getSimpleName()).trim();
    return said.endsWith(".") ? said.substring(0, said.length() - 1) : said;
  }

  private static String takenWhat(String name) {
    return "the generated class '" + name + "' has the name of a class no HKJ generator wrote.";
  }

  private static String takenFix(String rename) {
    return "Rename that class where it is yours, or rebuild from clean where it is an earlier"
        + " build's output. Otherwise "
        + rename
        + ".";
  }
}
