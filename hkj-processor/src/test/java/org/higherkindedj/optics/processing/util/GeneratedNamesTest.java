// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.optics.processing.util;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.JavaFile;
import com.palantir.javapoet.TypeSpec;
import java.io.IOException;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import javax.annotation.processing.Filer;
import javax.annotation.processing.FilerException;
import javax.annotation.processing.Messager;
import javax.annotation.processing.ProcessingEnvironment;
import javax.lang.model.element.Element;
import javax.lang.model.element.TypeElement;
import javax.lang.model.util.Elements;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The write failures {@link GeneratedNames} reports past the names it lets through. A name the
 * Filer had already given out, and a package more than one module declares, are compiled in the
 * processors' own tests; a failing file system, and a Filer refusing a file for any other reason,
 * are not, so these stub the environment.
 */
@DisplayName("GeneratedNames reports a write the Filer would not make")
class GeneratedNamesTest {

  private final List<String> messages = new ArrayList<>();

  /** An environment whose Filer throws {@code failure} and whose Elements knows no type. */
  private ProcessingEnvironment failingWith(IOException failure) {
    return failingWith(
        failure, (name, args) -> "getAllPackageElements".equals(name) ? Set.of() : null);
  }

  /** An environment whose Filer throws {@code failure} and whose Elements answers as given. */
  private ProcessingEnvironment failingWith(IOException failure, Answer elementsAnswer) {
    Messager messager =
        stub(
            Messager.class,
            (name, args) -> {
              if ("printMessage".equals(name)) {
                messages.add(String.valueOf(args[1]));
              }
              return null;
            });
    Filer filer =
        stub(
            Filer.class,
            (name, args) -> {
              throw failure;
            });
    Elements elements = stub(Elements.class, elementsAnswer);
    return stub(
        ProcessingEnvironment.class,
        (name, args) ->
            switch (name) {
              case "getFiler" -> filer;
              case "getMessager" -> messager;
              case "getElementUtils" -> elements;
              default -> null;
            });
  }

  /** How a stub answers a call, which may throw what the stubbed method declares. */
  @FunctionalInterface
  interface Answer {
    Object answer(String method, Object[] args) throws Throwable;
  }

  /** A stub of {@code type} answering as {@code answer} does, with identity equality. */
  static <T> T stub(Class<T> type, Answer answer) {
    return type.cast(
        Proxy.newProxyInstance(
            GeneratedNamesTest.class.getClassLoader(),
            new Class<?>[] {type},
            (proxy, method, args) ->
                switch (method.getName()) {
                  case "equals" -> proxy == args[0];
                  case "hashCode" -> System.identityHashCode(proxy);
                  default -> answer.answer(method.getName(), args);
                }));
  }

  private static final Element AT = stub(Element.class, (name, args) -> null);

  private static final JavaFile POINT_LENSES =
      JavaFile.builder("com.example", TypeSpec.classBuilder("PointLenses").build()).build();

  private static final String DISK_FULL =
      "@GenerateLenses: could not write the generated class 'com.example.PointLenses'. The filer"
          + " reported: disk full. Check build-output permissions and free disk space, then"
          + " rebuild.";

  @Test
  @DisplayName("a javapoet file the file system cannot write sends the reader to the file system")
  void aJavaFileThatCannotBeWritten() {
    boolean written =
        GeneratedNames.write(
            failingWith(new IOException("disk full")),
            AT,
            "@GenerateLenses",
            POINT_LENSES,
            "rename 'Point'");

    assertThat(written).isFalse();
    assertThat(messages).containsExactly(DISK_FULL);
  }

  @Test
  @DisplayName("a class of the name the compiler cannot say it read from source or a class file")
  void aClassOfUnknownOrigin() {
    // Only javac says which file it read a type from, so another compiler's is left to the Filer.
    TypeElement taken =
        stub(
            TypeElement.class,
            (name, args) -> "getAnnotationMirrors".equals(name) ? List.of() : null);
    ProcessingEnvironment env =
        failingWith(
            new IOException("disk full"),
            (name, args) ->
                switch (name) {
                  case "getAllPackageElements" -> Set.of();
                  case "getTypeElement" -> taken;
                  // getFileObjectOf among them: no file to tell where the type was read from.
                  default -> null;
                });

    boolean written =
        GeneratedNames.write(env, AT, "@GenerateLenses", POINT_LENSES, "rename 'Point'");

    assertThat(written).isFalse();
    assertThat(messages).containsExactly(DISK_FULL);
  }

  @Test
  @DisplayName("a source written as text that cannot be written stops the writing there")
  void aSourceThatCannotBeWritten() {
    boolean written =
        GeneratedNames.writeSources(
            failingWith(new IOException("disk full")),
            AT,
            "@GenerateLenses",
            List.of(
                new GeneratedNames.Source(
                    ClassName.get("com.example", "PointLenses"),
                    "package com.example; class PointLenses {}"),
                new GeneratedNames.Source(
                    ClassName.get("com.example", "PointFocus"),
                    "package com.example; class PointFocus {}")),
            "rename 'Point'");

    assertThat(written).isFalse();
    assertThat(messages).containsExactly(DISK_FULL);
  }

  @Test
  @DisplayName("a Filer refusal that is no name already given out is quoted, not called a clash")
  void aFilerRefusalThatIsNoClash() {
    boolean written =
        GeneratedNames.write(
            failingWith(new FilerException("Cannot determine target module.")),
            AT,
            "@GenerateLenses",
            POINT_LENSES,
            "rename 'Point'");

    assertThat(written).isFalse();
    assertThat(messages)
        .containsExactly(
            "@GenerateLenses: could not write the generated class 'com.example.PointLenses'. The"
                + " Filer refused it: Cannot determine target module. Where another class has that"
                + " name, rename 'Point'; otherwise check the package the class is written into"
                + " against the packages and modules being compiled, then rebuild.");
  }

  @Test
  @DisplayName("a path the Filer had already opened is a generated class of that name")
  void aPathAlreadyOpened() {
    boolean written =
        GeneratedNames.write(
            failingWith(new FilerException("Attempt to reopen a file for path /gen/PointLenses")),
            AT,
            "@GenerateLenses",
            POINT_LENSES,
            "rename 'Point'");

    assertThat(written).isFalse();
    assertThat(messages)
        .containsExactly(
            "@GenerateLenses: could not write the generated class 'com.example.PointLenses': a"
                + " generated class of that name already exists. It was generated earlier in this"
                + " compilation, for another declaration or by another processor, or it is an"
                + " earlier build's output compiled again as a source. The filer reported: Attempt"
                + " to reopen a file for path /gen/PointLenses. Rename 'Point'.");
  }

  @Test
  @DisplayName("a class written twice in one call is the caller's mistake, and nothing is written")
  void aClassWrittenTwice() {
    assertThatThrownBy(
            () ->
                GeneratedNames.writeAll(
                    failingWith(new IOException("never asked")),
                    AT,
                    "@GenerateLenses",
                    List.of(POINT_LENSES, POINT_LENSES),
                    "rename 'Point'"))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("each class is to be written once");
    assertThat(messages).isEmpty();
  }

  @Test
  @DisplayName("a file without a named class is the caller's mistake")
  void aFileWithoutANamedClass() {
    assertThatThrownBy(
            () ->
                GeneratedNames.write(
                    failingWith(new IOException("never asked")),
                    AT,
                    "@GenerateLenses",
                    JavaFile.builder("com.example", TypeSpec.anonymousClassBuilder("").build())
                        .build(),
                    "rename 'Point'"))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage("file must declare a named class");
  }

  @Test
  @DisplayName("a source is a top-level class, named, with text")
  void aSourceIsATopLevelClass() {
    assertThatThrownBy(
            () -> new GeneratedNames.Source(ClassName.get("com.example", "Outer", "Inner"), ""))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage("name must be a top-level class, not com.example.Outer.Inner");
    assertThatThrownBy(
            () ->
                GeneratedNames.writeSources(
                    failingWith(new IOException("never asked")),
                    AT,
                    "@GenerateLenses",
                    Arrays.asList((GeneratedNames.Source) null),
                    "rename 'Point'"))
        .isInstanceOf(NullPointerException.class)
        .hasMessage("source must not be null");
  }

  @Test
  @DisplayName("a package that is not a package name is refused once, before the Filer is asked")
  void aPackageThatIsNoPackageName() {
    boolean written =
        GeneratedNames.writeAll(
            failingWith(new IOException("never asked")),
            AT,
            "@GenerateLenses",
            List.of(
                JavaFile.builder("com.enum.x", TypeSpec.classBuilder("PointLenses").build())
                    .build(),
                JavaFile.builder("com.enum.x", TypeSpec.classBuilder("PointFocus").build())
                    .build()),
            "rename 'Point'");

    assertThat(written).isFalse();
    assertThat(messages)
        .containsExactly(
            "@GenerateLenses: the generated class would be written into package 'com.enum.x',"
                + " which is not a package name. Each part of a package's name is an identifier"
                + " that is not a keyword. Give targetPackage a package name such as"
                + " \"com.example.optics\", or remove it to write the class beside the annotated"
                + " type.");
  }
}
