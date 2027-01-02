// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.optics.processing;

import static com.google.testing.compile.CompilationSubject.assertThat;
import static com.google.testing.compile.Compiler.javac;
import static org.higherkindedj.optics.processing.GeneratorTestHelper.assertGeneratedCodeContains;
import static org.junit.jupiter.params.provider.Arguments.arguments;

import com.google.testing.compile.Compilation;
import com.google.testing.compile.JavaFileObjects;
import com.sun.source.tree.ClassTree;
import com.sun.source.util.JavacTask;
import com.sun.source.util.TreePathScanner;
import com.sun.source.util.Trees;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.io.Writer;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Predicate;
import java.util.stream.Stream;
import javax.annotation.processing.AbstractProcessor;
import javax.annotation.processing.Processor;
import javax.annotation.processing.RoundEnvironment;
import javax.lang.model.SourceVersion;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.util.ElementFilter;
import javax.lang.model.util.Elements;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaFileObject;
import javax.tools.ToolProvider;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * {@code @ImportOptics} over types another annotation processor writes in the same build: an
 * importer naming one waits until it resolves, and is then processed as it would be had the type
 * been written by hand.
 */
@DisplayName("ImportOptics across rounds")
class ImportOpticsRoundsTest {

  /** A class with a wither, as Immutables writes one. */
  private static final String IMMUTABLE_FOO =
      """
      package com.gen;

      public final class ImmutableFoo {
          private final int x;

          public ImmutableFoo(int x) { this.x = x; }

          public int getX() { return x; }

          public ImmutableFoo withX(int x) { return new ImmutableFoo(x); }
      }
      """;

  private static final String WIDGET =
      """
      package com.gen;

      public record Widget(String name) {}
      """;

  /**
   * Writes the given sources in its first round, or once a type they are written from exists,
   * standing in for any processor whose output an importer names.
   */
  private static final class TypeWriter extends AbstractProcessor {

    private final Map<String, String> sources;
    private final Predicate<Elements> ready;
    private boolean written;

    TypeWriter(Map<String, String> sources) {
      this.sources = sources;
      this.ready = elements -> true;
    }

    TypeWriter(Map<String, String> sources, String writtenFrom) {
      this.sources = sources;
      this.ready = elements -> elements.getTypeElement(writtenFrom) != null;
    }

    @Override
    public Set<String> getSupportedAnnotationTypes() {
      return Set.of("*");
    }

    @Override
    public SourceVersion getSupportedSourceVersion() {
      return SourceVersion.latestSupported();
    }

    @Override
    public boolean process(Set<? extends TypeElement> annotations, RoundEnvironment roundEnv) {
      if (!written && ready.test(processingEnv.getElementUtils())) {
        written = true;
        new TreeMap<>(sources).forEach(this::write);
      }
      return false;
    }

    private void write(String type, String source) {
      try (Writer out = processingEnv.getFiler().createSourceFile(type).openWriter()) {
        out.write(source);
      } catch (IOException e) {
        throw new UncheckedIOException(e);
      }
    }
  }

  /**
   * The writer goes first: javac does not offer a round to a processor supporting every annotation
   * once an earlier processor has claimed that round's annotations.
   */
  private static Compilation compile(Map<String, String> written, JavaFileObject... sources) {
    return javac()
        .withProcessors(new TypeWriter(written), new ImportOpticsProcessor())
        .withOptions("-Xlint:unchecked,rawtypes", "-Werror")
        .compile(sources);
  }

  /**
   * {@link #compile}, with the given sources written once {@code writtenFrom} exists, as by a
   * processor that reads what an importer generates.
   */
  private static Compilation compileWritingFrom(
      String writtenFrom, Map<String, String> written, JavaFileObject... sources) {
    return javac()
        .withProcessors(new TypeWriter(written, writtenFrom), new ImportOpticsProcessor())
        .withOptions("-Xlint:unchecked,rawtypes", "-Werror")
        .compile(sources);
  }

  private static JavaFileObject source(String name, String body) {
    return JavaFileObjects.forSourceString(name, body);
  }

  @Nested
  @DisplayName("An importer waits for a type another processor writes")
  class Waits {

    @Test
    @DisplayName("an importer waits where the compilation has no modules")
    void importerWaitsWhereTheCompilationHasNoModules() {
      // Under -source 8 javac places a type in no module, and an importer is held by its name
      // alone. ImmutableFoo is a plain class, as Java 8 has no records.
      var importer =
          source(
              "com.myapp.FooImports",
              """
              package com.myapp;

              import org.higherkindedj.optics.annotations.ImportOptics;

              @ImportOptics({com.gen.ImmutableFoo.class})
              class FooImports {}
              """);

      var compilation =
          javac()
              .withProcessors(
                  new TypeWriter(Map.of("com.gen.ImmutableFoo", IMMUTABLE_FOO)),
                  new ImportOpticsProcessor())
              .withOptions("-source", "8", "-target", "8", "-Xlint:-options")
              .compile(importer);

      assertThat(compilation).succeeded();
      assertThat(compilation).generatedSourceFile("com.myapp.ImmutableFooLenses").isNotNull();
    }

    @Test
    @DisplayName("a package listing a written class imports it once it resolves")
    void packageListingAWrittenClassImportsIt() {
      var packageInfo =
          source(
              "com.myapp.optics.package-info",
              """
              @ImportOptics({com.gen.Widget.class})
              package com.myapp.optics;

              import org.higherkindedj.optics.annotations.ImportOptics;
              """);
      var use =
          source(
              "com.myapp.Use",
              """
              package com.myapp;

              import com.gen.Widget;
              import org.higherkindedj.optics.Lens;

              class Use {
                  Lens<Widget, String> name = com.myapp.optics.WidgetLenses.name();
              }
              """);

      var compilation = compile(Map.of("com.gen.Widget", WIDGET), packageInfo, use);

      assertThat(compilation).succeededWithoutWarnings();
      assertThat(compilation).generatedSourceFile("com.myapp.optics.WidgetLenses").isNotNull();
    }

    @Test
    @DisplayName("a listed class declaring a written type waits for it")
    void listedClassDeclaringAWrittenTypeWaits() {
      // The companion writes the component's type out, so it has to resolve first.
      var order =
          source(
              "com.myapp.Order",
              """
              package com.myapp;

              import com.gen.Widget;

              public record Order(Widget widget, int count) {}
              """);
      var importer =
          source(
              "com.myapp.OrderImports",
              """
              package com.myapp;

              import org.higherkindedj.optics.annotations.ImportOptics;

              @ImportOptics({Order.class})
              class OrderImports {}
              """);

      var compilation = compile(Map.of("com.gen.Widget", WIDGET), order, importer);

      assertThat(compilation).succeededWithoutWarnings();
      assertThat(compilation).generatedSourceFile("com.myapp.OrderLenses").isNotNull();
    }

    @Test
    @DisplayName("a spec over a written source type generates once it resolves")
    void specOverAWrittenSourceTypeGenerates() {
      var spec =
          source(
              "com.myapp.FooOpticsSpec",
              """
              package com.myapp;

              import com.gen.ImmutableFoo;
              import org.higherkindedj.optics.Lens;
              import org.higherkindedj.optics.annotations.ImportOptics;
              import org.higherkindedj.optics.annotations.OpticsSpec;
              import org.higherkindedj.optics.annotations.Wither;

              @ImportOptics
              interface FooOpticsSpec extends OpticsSpec<ImmutableFoo> {
                  @Wither(value = "withX", getter = "getX")
                  Lens<ImmutableFoo, Integer> x();
              }
              """);
      var use =
          source(
              "com.myapp.Use",
              """
              package com.myapp;

              import com.gen.ImmutableFoo;
              import org.higherkindedj.optics.Lens;

              class Use {
                  Lens<ImmutableFoo, Integer> x = FooOptics.x();
              }
              """);

      var compilation = compile(Map.of("com.gen.ImmutableFoo", IMMUTABLE_FOO), spec, use);

      assertThat(compilation).succeededWithoutWarnings();
      assertThat(compilation).generatedSourceFile("com.myapp.FooOptics").isNotNull();
    }

    @Test
    @DisplayName("a spec over a written source type is checked against it once it resolves")
    void specOverAWrittenSourceTypeIsChecked() {
      // Read in the first round, the wither could not be checked, and the generated class would
      // name a type it cannot see.
      var spec =
          source(
              "com.myapp.FooOpticsSpec",
              """
              package com.myapp;

              import com.gen.ImmutableFoo;
              import org.higherkindedj.optics.Lens;
              import org.higherkindedj.optics.annotations.ImportOptics;
              import org.higherkindedj.optics.annotations.OpticsSpec;
              import org.higherkindedj.optics.annotations.Wither;

              @ImportOptics
              interface FooOpticsSpec extends OpticsSpec<ImmutableFoo> {
                  @Wither(value = "withY", getter = "getX")
                  Lens<ImmutableFoo, Integer> x();
              }
              """);

      var compilation = compile(Map.of("com.gen.ImmutableFoo", IMMUTABLE_FOO), spec);

      assertThat(compilation).failed();
      assertThat(compilation)
          .hadErrorContaining("has no method 'withY' for the generated lens to call")
          .inFile(spec);
      assertThat(compilation).hadErrorCount(1);
    }

    @Test
    @DisplayName("an @InstanceOf naming a written subtype waits for it")
    void instanceOfNamingAWrittenSubtypeWaits() {
      var shapes =
          source(
              "com.myapp.Shape",
              """
              package com.myapp;

              public abstract class Shape {
                  public abstract static class Circle extends Shape {}
              }
              """);
      var spec =
          source(
              "com.myapp.ShapeOpticsSpec",
              """
              package com.myapp;

              import org.higherkindedj.optics.Prism;
              import org.higherkindedj.optics.annotations.ImportOptics;
              import org.higherkindedj.optics.annotations.InstanceOf;
              import org.higherkindedj.optics.annotations.OpticsSpec;

              @ImportOptics
              interface ShapeOpticsSpec extends OpticsSpec<Shape> {
                  @InstanceOf(com.gen.ImmutableCircle.class)
                  Prism<Shape, Shape.Circle> circle();
              }
              """);

      var compilation =
          compile(
              Map.of(
                  "com.gen.ImmutableCircle",
                  """
                  package com.gen;

                  public final class ImmutableCircle extends com.myapp.Shape.Circle {}
                  """),
              shapes,
              spec);

      assertThat(compilation).succeededWithoutWarnings();
      assertThat(compilation).generatedSourceFile("com.myapp.ShapeOptics").isNotNull();
    }

    @Test
    @DisplayName("a spec's source type implementing a written interface is read once it resolves")
    void sourceTypeImplementingAWrittenInterfaceIsRead() {
      // The wither comes from the written interface, as a generated 'With' interface supplies it;
      // read in the first round, the spec would be refused for lacking it.
      var person =
          source(
              "com.myapp.Person",
              """
              package com.myapp;

              public record Person(String name) implements com.gen.PersonWith {}
              """);
      var spec =
          source(
              "com.myapp.PersonOpticsSpec",
              """
              package com.myapp;

              import org.higherkindedj.optics.Lens;
              import org.higherkindedj.optics.annotations.ImportOptics;
              import org.higherkindedj.optics.annotations.OpticsSpec;
              import org.higherkindedj.optics.annotations.Wither;

              @ImportOptics
              interface PersonOpticsSpec extends OpticsSpec<Person> {
                  @Wither(value = "withName", getter = "name")
                  Lens<Person, String> name();
              }
              """);

      var compilation =
          compile(
              Map.of(
                  "com.gen.PersonWith",
                  """
                  package com.gen;

                  import com.myapp.Person;

                  public interface PersonWith {
                      default Person withName(String name) { return new Person(name); }
                  }
                  """),
              person,
              spec);

      assertThat(compilation).succeededWithoutWarnings();
      assertThat(compilation).generatedSourceFile("com.myapp.PersonOptics").isNotNull();
    }

    @Test
    @DisplayName("a spec's source type is read through its source superclass once that resolves")
    void sourceTypeIsReadThroughItsSourceSuperclass() {
      // The wither reaches the source type through a superclass declared in source, which
      // implements the written interface supplying it.
      var person =
          source(
              "com.myapp.Person",
              """
              package com.myapp;

              abstract class PersonBase implements com.gen.PersonWith {}

              public final class Person extends PersonBase {
                  private final String name;

                  public Person(String name) { this.name = name; }

                  public String name() { return name; }
              }
              """);
      var spec =
          source(
              "com.myapp.PersonOpticsSpec",
              """
              package com.myapp;

              import org.higherkindedj.optics.Lens;
              import org.higherkindedj.optics.annotations.ImportOptics;
              import org.higherkindedj.optics.annotations.OpticsSpec;
              import org.higherkindedj.optics.annotations.Wither;

              @ImportOptics
              interface PersonOpticsSpec extends OpticsSpec<Person> {
                  @Wither(value = "withName", getter = "name")
                  Lens<Person, String> name();
              }
              """);

      var compilation =
          compile(
              Map.of(
                  "com.gen.PersonWith",
                  """
                  package com.gen;

                  import com.myapp.Person;

                  public interface PersonWith {
                      default Person withName(String name) { return new Person(name); }
                  }
                  """),
              person,
              spec);

      assertThat(compilation).succeededWithoutWarnings();
      assertThat(compilation).generatedSourceFile("com.myapp.PersonOptics").isNotNull();
    }

    @Test
    @DisplayName("a spec over a source type with a written builder is checked against it")
    void specOverASourceTypeWithAWrittenBuilderIsChecked() {
      // Read in the first round, the builder would not resolve, the setter could not be checked,
      // and the misspelling would surface inside the generated file.
      var person =
          source(
              "com.myapp.Person",
              """
              package com.myapp;

              public final class Person {
                  private final String name;

                  public Person(String name) { this.name = name; }

                  public String name() { return name; }

                  public com.gen.PersonBuilder toBuilder() { return new com.gen.PersonBuilder(name); }
              }
              """);
      var spec =
          source(
              "com.myapp.PersonOpticsSpec",
              """
              package com.myapp;

              import org.higherkindedj.optics.Lens;
              import org.higherkindedj.optics.annotations.ImportOptics;
              import org.higherkindedj.optics.annotations.OpticsSpec;
              import org.higherkindedj.optics.annotations.ViaBuilder;

              @ImportOptics
              interface PersonOpticsSpec extends OpticsSpec<Person> {
                  @ViaBuilder(setter = "nmae")
                  Lens<Person, String> name();
              }
              """);

      var compilation =
          compile(
              Map.of(
                  "com.gen.PersonBuilder",
                  """
                  package com.gen;

                  import com.myapp.Person;

                  public final class PersonBuilder {
                      private String name;

                      public PersonBuilder(String name) { this.name = name; }

                      public PersonBuilder name(String name) { this.name = name; return this; }

                      public Person build() { return new Person(name); }
                  }
                  """),
              person,
              spec);

      assertThat(compilation).failed();
      assertThat(compilation).hadErrorContaining("'nmae'").inFile(spec);
      assertThat(compilation).hadErrorCount(1);
    }

    @Test
    @DisplayName("an inner class under an enclosing parameter bounded by a written type waits")
    void innerClassUnderABoundByAWrittenTypeWaits() {
      // The companion declares every type parameter in scope, the enclosing class's with its bound.
      var outer =
          source(
              "com.myapp.Outer",
              """
              package com.myapp;

              import com.gen.Widget;

              public class Outer<T extends Widget> {
                  public final class Inner {
                      private final int x;

                      public Inner(int x) { this.x = x; }

                      public int x() { return x; }

                      public Inner withX(int x) { return new Inner(x); }
                  }
              }
              """);
      var importer =
          source(
              "com.myapp.InnerImports",
              """
              package com.myapp;

              import org.higherkindedj.optics.annotations.ImportOptics;

              @ImportOptics({Outer.Inner.class})
              class InnerImports {}
              """);

      var compilation = compile(Map.of("com.gen.Widget", WIDGET), outer, importer);

      assertThat(compilation).succeededWithoutWarnings();
      assertThat(compilation).generatedSourceFile("com.myapp.InnerLenses").isNotNull();
    }

    @Test
    @DisplayName("a listed sealed interface permitting a written subtype waits for it")
    void sealedInterfacePermittingAWrittenSubtypeWaits() {
      // In one package the companion names the subtype correctly either way; across the packages
      // of a module it would not, which a single-module compilation cannot show. This holds the
      // read of the permits clause to generating once the subtype exists.
      var shape =
          source(
              "com.myapp.Shape",
              """
              package com.myapp;

              public sealed interface Shape permits Circle {}
              """);
      var importer =
          source(
              "com.myapp.ShapeImports",
              """
              package com.myapp;

              import org.higherkindedj.optics.annotations.ImportOptics;

              @ImportOptics({Shape.class})
              class ShapeImports {}
              """);

      var compilation =
          compile(
              Map.of(
                  "com.myapp.Circle",
                  """
                  package com.myapp;

                  public record Circle(double radius) implements Shape {}
                  """),
              shape,
              importer);

      assertThat(compilation).succeededWithoutWarnings();
      assertThat(compilation).generatedSourceFile("com.myapp.ShapePrisms").isNotNull();
    }

    @Test
    @DisplayName("a @MatchWhen focus extending a written interface waits for it")
    void matchWhenFocusExtendingAWrittenInterfaceWaits() {
      // Read in the first round, the focus would not be a source yet, so the prism would be
      // refused.
      var shapes =
          source(
              "com.myapp.Shape",
              """
              package com.myapp;

              public interface Shape {
                  boolean isCircle();
                  Circle asCircle();
              }

              final class Circle implements com.gen.Round {
                  public boolean isCircle() { return true; }
                  public Circle asCircle() { return this; }
              }
              """);
      var spec =
          source(
              "com.myapp.ShapeOpticsSpec",
              """
              package com.myapp;

              import org.higherkindedj.optics.Prism;
              import org.higherkindedj.optics.annotations.ImportOptics;
              import org.higherkindedj.optics.annotations.MatchWhen;
              import org.higherkindedj.optics.annotations.OpticsSpec;

              @ImportOptics
              interface ShapeOpticsSpec extends OpticsSpec<Shape> {
                  @MatchWhen(predicate = "isCircle", getter = "asCircle")
                  Prism<Shape, Circle> circle();
              }
              """);

      var compilation = compile(Map.of("com.gen.Round", ROUND), shapes, spec);

      assertThat(compilation).succeededWithoutWarnings();
      assertThat(compilation).generatedSourceFile("com.myapp.ShapeOptics").isNotNull();
    }

    @Test
    @DisplayName("a lens whose accessor reads a subtype of its focus waits for a written supertype")
    void lensReadingASubtypeOfItsFocusWaits() {
      var types =
          source(
              "com.myapp.Shape",
              """
              package com.myapp;

              public interface Shape {}

              final class Circle implements com.gen.Round {}

              final class Holder {
                  public Circle shape() { return new Circle(); }
                  public Holder withShape(Shape shape) { return this; }
              }
              """);
      var spec =
          source(
              "com.myapp.HolderOpticsSpec",
              """
              package com.myapp;

              import org.higherkindedj.optics.Lens;
              import org.higherkindedj.optics.annotations.ImportOptics;
              import org.higherkindedj.optics.annotations.OpticsSpec;
              import org.higherkindedj.optics.annotations.Wither;

              @ImportOptics
              interface HolderOpticsSpec extends OpticsSpec<Holder> {
                  @Wither("withShape")
                  Lens<Holder, Shape> shape();
              }
              """);

      var compilation = compile(Map.of("com.gen.Round", ROUND), types, spec);

      assertThat(compilation).succeededWithoutWarnings();
      assertThat(compilation).generatedSourceFile("com.myapp.HolderOptics").isNotNull();
    }

    @Test
    @DisplayName("a spec that reads as things stand is not held for a supertype it does not need")
    void specThatReadsIsNotHeld() {
      // Late's supertype is written from ShapeOptics, so waiting for it would never end.
      var types =
          source(
              "com.myapp.Shape",
              """
              package com.myapp;

              public interface Shape {
                  boolean isCircle();
                  Circle asCircle();
                  Late late();
              }

              final class Late implements com.gen.FromOptics {}

              final class Circle implements Shape {
                  public boolean isCircle() { return true; }
                  public Circle asCircle() { return this; }
                  public Late late() { return new Late(); }
              }
              """);
      var spec =
          source(
              "com.myapp.ShapeOpticsSpec",
              """
              package com.myapp;

              import org.higherkindedj.optics.Prism;
              import org.higherkindedj.optics.annotations.ImportOptics;
              import org.higherkindedj.optics.annotations.MatchWhen;
              import org.higherkindedj.optics.annotations.OpticsSpec;

              @ImportOptics
              interface ShapeOpticsSpec extends OpticsSpec<Shape> {
                  @MatchWhen(predicate = "isCircle", getter = "asCircle")
                  Prism<Shape, Circle> circle();
              }
              """);

      var compilation =
          compileWritingFrom(
              "com.myapp.ShapeOptics",
              Map.of(
                  "com.gen.FromOptics",
                  """
                  package com.gen;

                  public interface FromOptics {}
                  """),
              types,
              spec);

      assertThat(compilation).succeededWithoutWarnings();
      assertThat(compilation).generatedSourceFile("com.myapp.ShapeOptics").isNotNull();
    }

    @Test
    @DisplayName("a lens over a container of a subtype of its focus waits for a written supertype")
    void lensReadingAContainerOfASubtypeWaits() {
      var types =
          source(
              "com.myapp.Shape",
              """
              package com.myapp;

              import java.util.List;

              public interface Shape {}

              final class Circle implements com.gen.Round {}

              final class Holder {
                  public List<Circle> shapes() { return List.of(); }
                  public Holder withShapes(List<? extends Shape> shapes) { return this; }
              }
              """);
      var spec =
          source(
              "com.myapp.HolderOpticsSpec",
              """
              package com.myapp;

              import java.util.List;
              import org.higherkindedj.optics.Lens;
              import org.higherkindedj.optics.annotations.ImportOptics;
              import org.higherkindedj.optics.annotations.OpticsSpec;
              import org.higherkindedj.optics.annotations.Wither;

              @ImportOptics
              interface HolderOpticsSpec extends OpticsSpec<Holder> {
                  @Wither("withShapes")
                  Lens<Holder, List<? extends Shape>> shapes();
              }
              """);

      var compilation = compile(Map.of("com.gen.Round", ROUND), types, spec);

      assertThat(compilation).succeededWithoutWarnings();
      assertThat(compilation).generatedSourceFile("com.myapp.HolderOptics").isNotNull();
    }

    @Test
    @DisplayName("a @MatchWhen focus a mix-in's type argument gives waits for a written supertype")
    void matchWhenFocusFromAMixInWaits() {
      var shapes =
          source(
              "com.myapp.Shape",
              """
              package com.myapp;

              public interface Shape {
                  boolean isCircle();
                  Circle asCircle();
              }

              final class Circle implements com.gen.Round {
                  public boolean isCircle() { return true; }
                  public Circle asCircle() { return this; }
              }
              """);
      var spec =
          source(
              "com.myapp.ShapeOpticsSpec",
              """
              package com.myapp;

              import org.higherkindedj.optics.Prism;
              import org.higherkindedj.optics.annotations.ImportOptics;
              import org.higherkindedj.optics.annotations.MatchWhen;
              import org.higherkindedj.optics.annotations.OpticsSpec;

              interface HasCircle<S, C> {
                  @MatchWhen(predicate = "isCircle", getter = "asCircle")
                  Prism<S, C> circle();
              }

              @ImportOptics
              interface ShapeOpticsSpec extends OpticsSpec<Shape>, HasCircle<Shape, Circle> {}
              """);

      var compilation = compile(Map.of("com.gen.Round", ROUND), shapes, spec);

      assertThat(compilation).succeededWithoutWarnings();
      assertThat(compilation).generatedSourceFile("com.myapp.ShapeOptics").isNotNull();
    }

    @Test
    @DisplayName("a lens whose accessor a generic parent declares waits for a written supertype")
    void lensReadingAnInheritedAccessorWaits() {
      // The parent declares T, and only the source type makes a Circle of it.
      var types =
          source(
              "com.myapp.Shape",
              """
              package com.myapp;

              public interface Shape {}

              final class Circle implements com.gen.Round {}

              abstract class Parent<T> {
                  public T shape() { return null; }
              }

              final class Holder extends Parent<Circle> {
                  public Holder withShape(Shape shape) { return this; }
              }
              """);
      var spec =
          source(
              "com.myapp.HolderOpticsSpec",
              """
              package com.myapp;

              import org.higherkindedj.optics.Lens;
              import org.higherkindedj.optics.annotations.ImportOptics;
              import org.higherkindedj.optics.annotations.OpticsSpec;
              import org.higherkindedj.optics.annotations.Wither;

              @ImportOptics
              interface HolderOpticsSpec extends OpticsSpec<Holder> {
                  @Wither("withShape")
                  Lens<Holder, Shape> shape();
              }
              """);

      var compilation = compile(Map.of("com.gen.Round", ROUND), types, spec);

      assertThat(compilation).succeededWithoutWarnings();
      assertThat(compilation).generatedSourceFile("com.myapp.HolderOptics").isNotNull();
    }

    @Test
    @DisplayName("a wither handing back a subtype of the source type waits for a written supertype")
    void witherHandingBackASubtypeWaits() {
      var shapes =
          source(
              "com.myapp.Shape",
              """
              package com.myapp;

              public interface Shape {
                  double size();
                  Circle withSize(double size);
              }

              abstract class Circle implements com.gen.Round {}
              """);
      var spec =
          source(
              "com.myapp.ShapeOpticsSpec",
              """
              package com.myapp;

              import org.higherkindedj.optics.Lens;
              import org.higherkindedj.optics.annotations.ImportOptics;
              import org.higherkindedj.optics.annotations.OpticsSpec;
              import org.higherkindedj.optics.annotations.Wither;

              @ImportOptics
              interface ShapeOpticsSpec extends OpticsSpec<Shape> {
                  @Wither("withSize")
                  Lens<Shape, Double> size();
              }
              """);

      var compilation = compile(Map.of("com.gen.Round", ROUND), shapes, spec);

      assertThat(compilation).succeededWithoutWarnings();
      assertThat(compilation).generatedSourceFile("com.myapp.ShapeOptics").isNotNull();
    }

    @Test
    @DisplayName("a builder handing back subtypes waits for the supertypes written between them")
    void builderHandingBackSubtypesWaits() {
      // The setter hands back a builder that has build() only through Step, and build() hands back
      // a Shape only through Round.
      var shapes =
          source(
              "com.myapp.Shape",
              """
              package com.myapp;

              public interface Shape {
                  double size();
                  Builder toBuilder();
              }

              abstract class Circle implements com.gen.Round {}

              interface Builder {
                  Sized size(double size);
                  Circle build();
              }

              abstract class Sized implements com.gen.Step {}
              """);
      var spec =
          source(
              "com.myapp.ShapeOpticsSpec",
              """
              package com.myapp;

              import org.higherkindedj.optics.Lens;
              import org.higherkindedj.optics.annotations.ImportOptics;
              import org.higherkindedj.optics.annotations.OpticsSpec;
              import org.higherkindedj.optics.annotations.ViaBuilder;

              @ImportOptics
              interface ShapeOpticsSpec extends OpticsSpec<Shape> {
                  @ViaBuilder
                  Lens<Shape, Double> size();
              }
              """);
      var step =
          """
          package com.gen;

          public interface Step extends com.myapp.Steps {}
          """;
      var steps =
          source(
              "com.myapp.Steps",
              """
              package com.myapp;

              public interface Steps extends Builder {}
              """);

      var compilation =
          compile(Map.of("com.gen.Round", ROUND, "com.gen.Step", step), shapes, steps, spec);

      assertThat(compilation).succeededWithoutWarnings();
      assertThat(compilation).generatedSourceFile("com.myapp.ShapeOptics").isNotNull();
    }

    @Test
    @DisplayName("a @MatchWhen focus only the optic names waits for a written supertype")
    void matchWhenFocusOnlyTheOpticNamesWaits() {
      // The getter returns whatever it is asked for, so nothing of Shape's names Circle.
      var shapes =
          source(
              "com.myapp.Shape",
              """
              package com.myapp;

              public interface Shape {
                  boolean isCircle();
                  <T> T as();
              }

              abstract class Circle implements com.gen.Round {}
              """);
      var specs =
          source(
              "com.myapp.ShapeOpticsSpec",
              """
              package com.myapp;

              import org.higherkindedj.optics.Prism;
              import org.higherkindedj.optics.annotations.ImportOptics;
              import org.higherkindedj.optics.annotations.MatchWhen;
              import org.higherkindedj.optics.annotations.OpticsSpec;

              @ImportOptics
              interface ShapeOpticsSpec extends OpticsSpec<Shape> {
                  @MatchWhen(predicate = "isCircle", getter = "as")
                  Prism<Shape, Circle> circle();
              }

              interface HasCircle<S, C> {
                  @MatchWhen(predicate = "isCircle", getter = "as")
                  Prism<S, C> circle();
              }

              @ImportOptics
              interface MixedOpticsSpec extends OpticsSpec<Shape>, HasCircle<Shape, Circle> {}
              """);

      var compilation = compile(Map.of("com.gen.Round", ROUND), shapes, specs);

      assertThat(compilation).succeededWithoutWarnings();
      assertThat(compilation).generatedSourceFile("com.myapp.ShapeOptics").isNotNull();
      assertThat(compilation).generatedSourceFile("com.myapp.MixedOptics").isNotNull();
    }

    @Test
    @DisplayName(
        "a hint on a method returning no optic is refused once the types around it resolve")
    void hintOnAMethodReturningNoOpticIsRefused() {
      var shapes =
          source(
              "com.myapp.Shape",
              """
              package com.myapp;

              public interface Shape {
                  boolean isCircle();
                  Circle asCircle();
              }

              abstract class Circle implements com.gen.Round {}
              """);
      var spec =
          source(
              "com.myapp.ShapeOpticsSpec",
              """
              package com.myapp;

              import org.higherkindedj.optics.annotations.ImportOptics;
              import org.higherkindedj.optics.annotations.MatchWhen;
              import org.higherkindedj.optics.annotations.OpticsSpec;

              @ImportOptics
              interface ShapeOpticsSpec extends OpticsSpec<Shape> {
                  @MatchWhen(predicate = "isCircle", getter = "asCircle")
                  int circle();
              }
              """);

      var compilation = compile(Map.of("com.gen.Round", ROUND), shapes, spec);

      assertThat(compilation).failed();
      assertThat(compilation).hadErrorCount(1);
      assertThat(compilation).hadErrorContaining("'circle' must return an optic type");
    }

    @Test
    @DisplayName("a focus whose supertype nothing writes is javac's error alone")
    void focusWhoseSupertypeNeverResolvesIsJavacsError() {
      var shapes =
          source(
              "com.myapp.Shape",
              """
              package com.myapp;

              public interface Shape {
                  boolean isCircle();
                  Circle asCircle();
              }

              final class Circle implements Ghost {
                  public boolean isCircle() { return true; }
                  public Circle asCircle() { return this; }
              }
              """);
      var spec =
          source(
              "com.myapp.ShapeOpticsSpec",
              """
              package com.myapp;

              import org.higherkindedj.optics.Prism;
              import org.higherkindedj.optics.annotations.ImportOptics;
              import org.higherkindedj.optics.annotations.MatchWhen;
              import org.higherkindedj.optics.annotations.OpticsSpec;

              @ImportOptics
              interface ShapeOpticsSpec extends OpticsSpec<Shape> {
                  @MatchWhen(predicate = "isCircle", getter = "asCircle")
                  Prism<Shape, Circle> circle();
              }
              """);

      var compilation = compile(Map.of(), shapes, spec);

      assertThat(compilation).failed();
      assertThat(compilation).hadErrorCount(1);
      assertThat(compilation).hadErrorContaining("cannot find symbol").inFile(shapes);
      assertThat(compilation).hadWarningCount(0);
    }

    /** The interface another processor writes between a subtype and its supertype. */
    private static final String ROUND =
        """
        package com.gen;

        public interface Round extends com.myapp.Shape {}
        """;

    @Test
    @DisplayName("an @InstanceOf target extending a written class waits for it")
    void instanceOfTargetExtendingAWrittenClassWaits() {
      // Read in the first round, the target would not be a subtype of the source type yet.
      var shapes =
          source(
              "com.myapp.Figure",
              """
              package com.myapp;

              public abstract class Figure {}

              final class Round extends com.gen.GenRound {}
              """);
      var spec =
          source(
              "com.myapp.FigureOpticsSpec",
              """
              package com.myapp;

              import org.higherkindedj.optics.Prism;
              import org.higherkindedj.optics.annotations.ImportOptics;
              import org.higherkindedj.optics.annotations.InstanceOf;
              import org.higherkindedj.optics.annotations.OpticsSpec;

              @ImportOptics
              interface FigureOpticsSpec extends OpticsSpec<Figure> {
                  @InstanceOf(Round.class)
                  Prism<Figure, Figure> round();
              }
              """);

      var compilation =
          compile(
              Map.of(
                  "com.gen.GenRound",
                  """
                  package com.gen;

                  public abstract class GenRound extends com.myapp.Figure {}
                  """),
              shapes,
              spec);

      assertThat(compilation).succeededWithoutWarnings();
      assertThat(compilation).generatedSourceFile("com.myapp.FigureOptics").isNotNull();
    }

    @Test
    @DisplayName("an interface extending a written spec base is a spec once it resolves")
    void interfaceExtendingAWrittenSpecBaseIsReadAsASpec() {
      // Read in the first round, its supertype would not resolve, and it would be told that it
      // lists no classes.
      var importer =
          source(
              "com.myapp.BarOpticsSpec",
              """
              package com.myapp;

              import org.higherkindedj.optics.annotations.ImportOptics;

              @ImportOptics
              interface BarOpticsSpec extends com.gen.GeneratedBase {}
              """);

      var compilation =
          compile(
              Map.of(
                  "com.gen.ImmutableFoo",
                  IMMUTABLE_FOO,
                  "com.gen.GeneratedBase",
                  """
                  package com.gen;

                  import org.higherkindedj.optics.Lens;
                  import org.higherkindedj.optics.annotations.OpticsSpec;
                  import org.higherkindedj.optics.annotations.Wither;

                  public interface GeneratedBase extends OpticsSpec<ImmutableFoo> {
                      @Wither(value = "withX", getter = "getX")
                      Lens<ImmutableFoo, Integer> x();
                  }
                  """),
              importer);

      assertThat(compilation).succeededWithoutWarnings();
      assertGeneratedCodeContains(
          compilation, "com.myapp.BarOptics", "Lens<ImmutableFoo, Integer> x()");
    }

    @Test
    @DisplayName("a spec waits for a type its mix-in names in an optic, an annotation or a clause")
    void aSpecWaitsForWhatItsMixinNames() {
      // Each spec resolves in full; only the interface it extends, or one above that, does not.
      var mixins =
          source(
              "com.myapp.Mixins",
              """
              package com.myapp;

              import org.higherkindedj.optics.Lens;
              import org.higherkindedj.optics.Prism;
              import org.higherkindedj.optics.annotations.InstanceOf;
              import org.higherkindedj.optics.annotations.Wither;

              interface Foos<S> {
                  @Wither("withFoo")
                  Lens<S, com.gen.ImmutableFoo> foo();
              }

              interface Dots<S> {
                  @InstanceOf(com.gen.Dot.class)
                  Prism<S, Figure> dot();
              }

              interface Above<S> extends com.gen.GeneratedMixin<S> {}

              interface Below<S> extends Above<S> {}

              interface Figure {}

              record Holder(com.gen.ImmutableFoo foo) {
                  public Holder withFoo(com.gen.ImmutableFoo foo) { return new Holder(foo); }
              }
              """);
      var specs =
          source(
              "com.myapp.Specs",
              """
              package com.myapp;

              import org.higherkindedj.optics.annotations.ImportOptics;
              import org.higherkindedj.optics.annotations.OpticsSpec;

              @ImportOptics
              interface HolderOpticsSpec extends OpticsSpec<Holder>, Foos<Holder> {}

              @ImportOptics
              interface FigureOpticsSpec extends OpticsSpec<Figure>, Dots<Figure> {}

              @ImportOptics
              interface BelowOpticsSpec extends OpticsSpec<Holder>, Below<Holder> {}
              """);

      var compilation =
          compile(
              Map.of(
                  "com.gen.ImmutableFoo",
                  IMMUTABLE_FOO,
                  "com.gen.Dot",
                  "package com.gen;\n\npublic interface Dot extends com.myapp.Seen {}\n",
                  "com.myapp.Seen",
                  "package com.myapp;\n\npublic interface Seen extends Figure {}\n",
                  "com.gen.GeneratedMixin",
                  """
                  package com.gen;

                  import org.higherkindedj.optics.Lens;
                  import org.higherkindedj.optics.annotations.Wither;

                  public interface GeneratedMixin<S> {
                      @Wither(value = "withFoo", getter = "foo")
                      Lens<S, ImmutableFoo> renamed();
                  }
                  """),
              mixins,
              specs);

      assertThat(compilation).succeededWithoutWarnings();
      assertGeneratedCodeContains(
          compilation, "com.myapp.HolderOptics", "Lens<Holder, ImmutableFoo> foo()");
      assertGeneratedCodeContains(compilation, "com.myapp.FigureOptics", "source instanceof Dot");
      assertGeneratedCodeContains(
          compilation, "com.myapp.BelowOptics", "Lens<Holder, ImmutableFoo> renamed()");
    }

    @Test
    @DisplayName("a spec waits for a class a compiled mix-in's annotation names to resolve in full")
    void aSpecWaitsForTheStructureOfWhatACompiledMixinNames(@TempDir Path tmp) throws IOException {
      // Circle is compiled again and Circles is not. Asked before Round is written, javac would say
      // for the rest of the compilation that the Circle a class file names is no Figure.
      var circle =
          source(
              "com.myapp.Circle",
              "package com.myapp;\n\npublic record Circle(double r) implements Round {}\n");
      String round = "package com.myapp;\n\npublic interface Round extends Figure {}\n";
      Compilation upstream =
          javac()
              .compile(
                  circle,
                  source("com.myapp.Round", round),
                  source("com.myapp.Figure", "package com.myapp;\n\npublic interface Figure {}\n"),
                  source(
                      "com.myapp.Circles",
                      """
                      package com.myapp;

                      import org.higherkindedj.optics.Prism;
                      import org.higherkindedj.optics.annotations.InstanceOf;

                      public interface Circles<S> {
                          @InstanceOf(Circle.class)
                          Prism<S, Circle> circle();
                      }
                      """));
      assertThat(upstream).succeeded();

      var compilation =
          javac()
              .withProcessors(
                  new TypeWriter(Map.of("com.myapp.Round", round)), new ImportOpticsProcessor())
              .withClasspath(
                  GeneratorTestHelper.classpathWith(
                      GeneratorTestHelper.classDirectoryWithout(
                          upstream, tmp, "com.myapp.Circle", "com.myapp.Round")))
              .compile(
                  circle,
                  source(
                      "com.myapp.FigureOpticsSpec",
                      """
                      package com.myapp;

                      import org.higherkindedj.optics.annotations.ImportOptics;
                      import org.higherkindedj.optics.annotations.OpticsSpec;

                      @ImportOptics
                      interface FigureOpticsSpec extends OpticsSpec<Figure>, Circles<Figure> {}
                      """));

      assertThat(compilation).succeeded();
      assertGeneratedCodeContains(
          compilation, "com.myapp.FigureOptics", "source instanceof Circle");
    }

    @Test
    @DisplayName("a wither taking a written type with other type arguments is refused for them")
    void witherTakingOtherTypeArgumentsIsRefused(@TempDir Path tmp) throws IOException {
      // Order's class file names LaterLine, so javac hides it, and the two are compared as written.
      String line = "package com.myapp;\n\npublic record LaterLine<T>(T id) {}\n";
      Compilation upstream =
          javac()
              .compile(
                  source("com.myapp.LaterLine", line),
                  source(
                      "com.myapp.Order",
                      """
                      package com.myapp;

                      public class Order {
                          public LaterLine<String> line() { return null; }
                          public Order withLine(LaterLine<Integer> line) { return this; }
                      }
                      """));
      assertThat(upstream).succeeded();

      var compilation =
          javac()
              .withProcessors(
                  new TypeWriter(Map.of("com.myapp.LaterLine", line)), new ImportOpticsProcessor())
              .withClasspath(
                  GeneratorTestHelper.classpathWith(
                      GeneratorTestHelper.classDirectoryWithout(
                          upstream, tmp, "com.myapp.LaterLine")))
              .compile(
                  source(
                      "com.myapp.OrderOpticsSpec",
                      """
                      package com.myapp;

                      import org.higherkindedj.optics.Lens;
                      import org.higherkindedj.optics.annotations.ImportOptics;
                      import org.higherkindedj.optics.annotations.OpticsSpec;
                      import org.higherkindedj.optics.annotations.Wither;

                      @ImportOptics
                      interface OrderOpticsSpec extends OpticsSpec<Order> {
                          @Wither("withLine")
                          Lens<Order, LaterLine<String>> line();
                      }
                      """));

      assertThat(compilation).failed();
      assertThat(compilation)
          .hadErrorContaining(
              "No method 'withLine' of 'Order' takes the lens's focus type 'LaterLine<String>'");
    }

    @Test
    @DisplayName("an interface listing classes waits to know whether it is a spec")
    void anInterfaceListingClassesWaitsForWhatItExtends() {
      var importer =
          source(
              "com.myapp.Imports",
              """
              package com.myapp;

              import org.higherkindedj.optics.annotations.ImportOptics;

              interface Between<S> extends com.gen.SpecBase<S> {}

              record Point(int x) {}

              @ImportOptics({Point.class})
              interface Imports extends Between<Point> {}
              """);

      var compilation =
          compile(
              Map.of(
                  "com.gen.SpecBase",
                  """
                  package com.gen;

                  public interface SpecBase<S>
                      extends org.higherkindedj.optics.annotations.OpticsSpec<S> {}
                  """),
              importer);

      // Read a round early, it would import Point and say nothing of being a spec.
      assertThat(compilation).failed();
      assertThat(compilation)
          .hadErrorContaining(
              "'Imports' extends OpticsSpec<Point> and also lists classes to import.");
    }

    @Test
    @DisplayName("a type naming a spec's optics does not wait for the interface that makes it one")
    void aSpecIsNamedBeforeItsBaseIsWritten() {
      // Row waits for NoteOptics unless the spec is known to write it, and the spec's base, once
      // written, names RowLenses: each would wait for the other.
      var sources =
          source(
              "com.myapp.Note",
              """
              package com.myapp;

              import org.higherkindedj.optics.annotations.GenerateLenses;
              import org.higherkindedj.optics.annotations.ImportOptics;

              public record Note(RowLenses lenses) {
                  public Note withLenses(RowLenses lenses) { return new Note(lenses); }
              }

              @GenerateLenses
              record Row(NoteOptics optics) {}

              @ImportOptics
              interface NoteOpticsSpec extends com.gen.NoteBase {}
              """);

      var compilation =
          javac()
              .withProcessors(
                  new TypeWriter(
                      Map.of(
                          "com.gen.NoteBase",
                          """
                          package com.gen;

                          import com.myapp.Note;
                          import com.myapp.RowLenses;
                          import org.higherkindedj.optics.Lens;
                          import org.higherkindedj.optics.annotations.OpticsSpec;
                          import org.higherkindedj.optics.annotations.Wither;

                          public interface NoteBase extends OpticsSpec<Note> {
                              @Wither("withLenses")
                              Lens<Note, RowLenses> lenses();
                          }
                          """)),
                  new ImportOpticsProcessor(),
                  new LensProcessor())
              .compile(sources);

      assertThat(compilation).succeeded();
      assertThat(compilation).generatedSourceFile("com.myapp.RowLenses").isNotNull();
      assertThat(compilation).generatedSourceFile("com.myapp.NoteOptics").isNotNull();
    }

    @Test
    @DisplayName("a mix-in's @ViaBuilder lens waits for a base of the builder it rebuilds through")
    void aMixinsBuilderWaitsForAWrittenBase() {
      var note =
          source(
              "com.myapp.Note",
              """
              package com.myapp;

              public record Note(String text) {
                  public Builder toBuilder() { return new Builder(); }

                  public static final class Builder extends com.gen.NoteBase<Builder> {
                      public Note build() { return new Note(text); }
                  }
              }
              """);
      var spec =
          source(
              "com.myapp.NoteOpticsSpec",
              """
              package com.myapp;

              import org.higherkindedj.optics.Lens;
              import org.higherkindedj.optics.annotations.ImportOptics;
              import org.higherkindedj.optics.annotations.OpticsSpec;
              import org.higherkindedj.optics.annotations.ViaBuilder;

              interface Texts<S> {
                  @ViaBuilder(setter = "setTxet")
                  Lens<S, String> text();
              }

              @ImportOptics
              interface NoteOpticsSpec extends OpticsSpec<Note>, Texts<Note> {}
              """);

      var compilation =
          compile(
              Map.of(
                  "com.gen.NoteBase",
                  """
                  package com.gen;

                  public class NoteBase<B> {
                      protected String text;

                      @SuppressWarnings("unchecked")
                      public B setText(String text) { this.text = text; return (B) this; }
                  }
                  """),
              note,
              spec);

      // Read before the base arrived, the chain could not be checked, and the misspelling would be
      // javac's error in the generated class.
      assertThat(compilation).failed();
      assertThat(compilation)
          .hadErrorContaining("no method 'setTxet'")
          .inFile(spec)
          .onLineContaining("interface NoteOpticsSpec");
      assertThat(compilation).hadErrorContaining("Did you mean 'setText'?");
      assertThat(compilation).hadErrorCount(1);
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource(
        delimiter = '|',
        textBlock =
            """
            static int circle() { return 0; }  | overriding method is static
            private int circle() { return 0; } | attempting to assign weaker access privileges
            <T> T circle();                    | name clash
            """)
    @DisplayName("a mix-in's optic is waited for beside a namesake that overrides nothing")
    void aNamesakeThatOverridesNothingReplacesNothing(String namesake, String clash) {
      var compilation = compileCirclesBeside(namesake);

      // javac refuses the pair. Read before Circle arrived, the optic would be refused too, for
      // lacking the @InstanceOf it has.
      assertThat(compilation).failed();
      assertThat(compilation).hadErrorContaining(clash);
      Assertions.assertThat(compilation.errors())
          .noneMatch(error -> error.getMessage(null).contains("requires a prism hint annotation"));
    }

    @Test
    @DisplayName("a mix-in's optic is waited for beside an overload that takes an argument")
    void anOverloadReplacesNothing() {
      var compilation = compileCirclesBeside("int circle(String name);");

      assertThat(compilation).succeededWithoutWarnings();
      assertGeneratedCodeContains(
          compilation, "com.myapp.ShapeOptics", "Prism<Shape, Circle> circle()");
    }

    /**
     * Compiles a spec inheriting the optic {@code circle()} of a type written in the first round,
     * through an interface that declares {@code member} beside it.
     */
    private Compilation compileCirclesBeside(String member) {
      var spec =
          source(
              "com.myapp.ShapeOpticsSpec",
              """
              package com.myapp;

              import org.higherkindedj.optics.Prism;
              import org.higherkindedj.optics.annotations.ImportOptics;
              import org.higherkindedj.optics.annotations.InstanceOf;
              import org.higherkindedj.optics.annotations.OpticsSpec;

              interface Circles<S> {
                  @InstanceOf(com.gen.Circle.class)
                  Prism<S, com.gen.Circle> circle();
              }

              interface Nearer<S> extends Circles<S> {
                  %s
              }

              @ImportOptics
              interface ShapeOpticsSpec extends OpticsSpec<Shape>, Nearer<Shape> {}
              """
                  .formatted(member));
      return compile(
          Map.of(
              "com.gen.Circle",
              """
              package com.gen;

              public final class Circle implements com.myapp.Shape {}
              """),
          source("com.myapp.Shape", "package com.myapp;\n\npublic interface Shape {}\n"),
          spec);
    }

    @Test
    @DisplayName("a builder bounded by several types waits for a base one of them extends")
    void builderBoundedBySeveralTypesWaitsForAWrittenBase() {
      // toBuilder() hands back a type bounded by a class and an interface, and the class's base is
      // written in the first round. The importer waits a round for it, so the misspelt setter is
      // refused at the spec with the setter the base declares offered, rather than written out to
      // fail in the generated file.
      var memo =
          source(
              "com.myapp.Memo",
              """
              package com.myapp;

              public final class Memo {
                  private final String text;

                  public Memo(String text) { this.text = text; }

                  public String text() { return text; }

                  @SuppressWarnings("unchecked")
                  public <B extends Base & Finishes> B toBuilder() { return (B) new Impl(text); }

                  public interface Finishes { Memo build(); }

                  public abstract static class Base extends com.gen.MemoBase {}

                  static final class Impl extends Base implements Finishes {
                      private String text;

                      Impl(String text) { this.text = text; }

                      @Override
                      public Impl note(String note) {
                          this.text = note;
                          return this;
                      }

                      @Override
                      public Memo build() { return new Memo(text); }
                  }
              }
              """);
      var spec =
          source(
              "com.myapp.MemoOpticsSpec",
              """
              package com.myapp;

              import org.higherkindedj.optics.Lens;
              import org.higherkindedj.optics.annotations.ImportOptics;
              import org.higherkindedj.optics.annotations.OpticsSpec;
              import org.higherkindedj.optics.annotations.ViaBuilder;

              @ImportOptics
              interface MemoOpticsSpec extends OpticsSpec<Memo> {
                  @ViaBuilder(setter = "nott")
                  Lens<Memo, String> text();
              }
              """);

      var compilation =
          compile(
              Map.of(
                  "com.gen.MemoBase",
                  """
                  package com.gen;

                  public abstract class MemoBase {
                      public abstract MemoBase note(String note);
                  }
                  """),
              memo,
              spec);

      assertThat(compilation).failed();
      assertThat(compilation)
          .hadErrorContaining(
              "which have no method 'nott' the generated class in 'com.myapp' can call to set"
                  + " through.");
      assertThat(compilation).hadErrorContaining("Did you mean 'note'?");
      assertThat(compilation).hadErrorCount(1);
    }

    @Test
    @DisplayName("a builder an inherited generic toBuilder() hands back waits for its written base")
    void builderAnInheritedGenericToBuilderHandsBackWaitsForItsWrittenBase() {
      // Memo inherits B toBuilder() from Parent<B> and fills B with MemoBuilder, whose base is
      // written in the first round. Read as Parent declares it, toBuilder() hands back B, bounded
      // by Object; read on Memo, it hands back MemoBuilder, so the importer waits a round for its
      // base, and the misspelt setter is refused at the spec with the setter the base declares
      // offered, rather than written out to fail in the generated file.
      var parent =
          source(
              "com.myapp.Parent",
              """
              package com.myapp;

              public abstract class Parent<B> {
                  public B toBuilder() { return builder(); }

                  protected abstract B builder();
              }
              """);
      var builder =
          source(
              "com.myapp.MemoBuilder",
              """
              package com.myapp;

              public final class MemoBuilder extends com.gen.MemoBase {
                  private String text;

                  MemoBuilder(String text) { this.text = text; }

                  @Override
                  public MemoBuilder note(String note) {
                      this.text = note;
                      return this;
                  }

                  public Memo build() { return new Memo(text); }
              }
              """);
      var memo =
          source(
              "com.myapp.Memo",
              """
              package com.myapp;

              public final class Memo extends Parent<MemoBuilder> {
                  private final String text;

                  public Memo(String text) { this.text = text; }

                  public String text() { return text; }

                  @Override
                  protected MemoBuilder builder() { return new MemoBuilder(text); }
              }
              """);
      var spec =
          source(
              "com.myapp.MemoOpticsSpec",
              """
              package com.myapp;

              import org.higherkindedj.optics.Lens;
              import org.higherkindedj.optics.annotations.ImportOptics;
              import org.higherkindedj.optics.annotations.OpticsSpec;
              import org.higherkindedj.optics.annotations.ViaBuilder;

              @ImportOptics
              interface MemoOpticsSpec extends OpticsSpec<Memo> {
                  @ViaBuilder(setter = "nott")
                  Lens<Memo, String> text();
              }
              """);

      var compilation =
          compile(
              Map.of(
                  "com.gen.MemoBase",
                  """
                  package com.gen;

                  public abstract class MemoBase {
                      public abstract MemoBase note(String note);
                  }
                  """),
              parent,
              builder,
              memo,
              spec);

      assertThat(compilation).failed();
      assertThat(compilation).hadErrorContaining("'MemoBuilder' has no method 'nott'").inFile(spec);
      assertThat(compilation).hadErrorContaining("Did you mean 'note'?");
      assertThat(compilation).hadErrorCount(1);
    }
  }

  @Nested
  @DisplayName("A spec over a class another importer generates")
  class NamesAGeneratedClass {

    private static final String WITHER = "@Wither(value = \"withA\", getter = \"a\")";
    private static final String CONSTRUCTOR = "@ViaConstructor(parameterOrder = {\"a\", \"b\"})";
    private static final String SETTER = "@ViaCopyAndSet(setter = \"setA\")";

    /** Compiles a spec's one lens over a Person of these members, beside the importer. */
    private static Compilation compileSpec(
        String strategy, String focus, String members, String inherited) {
      return compile(
          Map.of(),
          source(
              "com.myapp.Imports",
              """
              package com.myapp;

              import org.higherkindedj.optics.annotations.ImportOptics;

              @ImportOptics({Imports.Address.class})
              interface Imports {
                record Address(String street) {}
              }
              """),
          source(
              "com.myapp.Person",
              """
              package com.myapp;

              public class Person extends Base {
                public Person() {}

                public Person(Person person) {}

                %s
              }

              class Base {
                %s
              }
              """
                  .formatted(members, inherited)),
          source(
              "com.myapp.PersonOpticsSpec",
              """
              package com.myapp;

              import org.higherkindedj.optics.Lens;
              import org.higherkindedj.optics.annotations.*;

              @ImportOptics
              public interface PersonOpticsSpec extends OpticsSpec<Person> {
                %s
                Lens<Person, %s> a();
              }
              """
                  .formatted(strategy, focus)));
    }

    /** A builder whose setter takes one type and whose build() returns another. */
    private static String builder(String taken, String built) {
      return """
             public Builder toBuilder() { return null; }

             public static class Builder {
               public Builder a(%s a) { return this; }
               public %s build() { return null; }
             }
             """
          .formatted(taken, built);
    }

    static Stream<Arguments> mismatches() {
      String readsIt = "public AddressLenses a() { return null; } ";
      String readsString = "public String a() { return null; } ";
      return Stream.of(
          arguments(
              WITHER,
              "String",
              readsIt + "public Person withA(String a) { return null; }",
              "'a()' reads 'AddressLenses', not the lens's focus 'String'"),
          arguments(
              WITHER,
              "AddressLenses",
              readsIt.replace("AddressLenses", "AddressLenses[]")
                  + "public Person withA(AddressLenses a) { return null; }",
              "'a()' reads 'AddressLenses[]', not the lens's focus 'AddressLenses'"),
          arguments(
              WITHER,
              "String",
              readsString + "public Person withA(AddressLenses a) { return null; }",
              "No method 'withA' of 'Person' takes the lens's focus type 'String'"),
          arguments(
              WITHER,
              "String",
              readsString + "public AddressLenses withA(String a) { return null; }",
              "'withA(String)' returns 'AddressLenses', not the source type 'Person'"),
          arguments(
              CONSTRUCTOR,
              "String",
              readsIt + "public int b() { return 0; } public Person(String a, int b) {}",
              "'a()' reads 'AddressLenses', not the lens's focus 'String'"),
          arguments(
              CONSTRUCTOR,
              "String",
              readsString
                  + "public AddressLenses b() { return null; } public Person(String a, int b) {}",
              "No constructor of 'Person' takes (String, AddressLenses)"),
          arguments(
              "@ViaBuilder",
              "String",
              readsString + builder("AddressLenses", "Person"),
              "No method 'a' of 'Person.Builder' takes the lens's focus type 'String'"),
          arguments(
              "@ViaBuilder",
              "String",
              readsString + builder("String", "AddressLenses"),
              "'build()' returns 'AddressLenses', not the source type 'Person'"),
          arguments(
              SETTER,
              "String",
              readsString + "public void setA(AddressLenses a) {}",
              "No method 'setA' of 'Person' takes the lens's focus type 'String'"),
          arguments(
              WITHER,
              "String",
              readsString
                  + "public Person withA(Integer a) { return null; }"
                  + "public Person withA(AddressLenses a) { return null; }",
              "No method 'withA' of 'Person' takes the lens's focus type 'String'"));
    }

    @ParameterizedTest(name = "{0}: {3}")
    @MethodSource("mismatches")
    @DisplayName("is refused at the lens method where the types do not match")
    void aMismatchIsRefusedAtTheLensMethod(
        String strategy, String focus, String members, String message) {
      Compilation compilation = compileSpec(strategy, focus, members, "");

      assertThat(compilation).hadErrorCount(1);
      assertThat(compilation).hadErrorContaining(message);
    }

    static Stream<Arguments> matches() {
      String readsIt = "public AddressLenses a() { return null; } ";
      String wither = readsIt + "public Person withA(AddressLenses a) { return null; }";
      return Stream.of(
          arguments(WITHER, "AddressLenses", wither),
          arguments(WITHER, "com.myapp.AddressLenses", wither),
          arguments(
              WITHER, "AddressLenses", wither.replace("AddressLenses", "com.myapp.AddressLenses")),
          arguments(WITHER, "Object", readsIt + "public Person withA(Object a) { return null; }"),
          arguments(
              CONSTRUCTOR,
              "AddressLenses",
              readsIt + "public int b() { return 0; } public Person(AddressLenses a, int b) {}"),
          arguments("@ViaBuilder", "AddressLenses", readsIt + builder("AddressLenses", "Person")),
          arguments(SETTER, "AddressLenses", readsIt + "public void setA(AddressLenses a) {}"));
    }

    @ParameterizedTest(name = "{0} focusing on {1}: {2}")
    @MethodSource("matches")
    @DisplayName("is generated where the types match")
    void aMatchIsGenerated(String strategy, String focus, String members) {
      Compilation compilation = compileSpec(strategy, focus, members, "");

      assertThat(compilation).succeededWithoutWarnings();
      assertThat(compilation).generatedSourceFile("com.myapp.PersonOptics").isNotNull();
    }

    static Stream<Arguments> overloads() {
      String readsIt = "public AddressLenses a() { return null; } ";
      String readsString = "public String a() { return null; } ";
      String takesIt = "public Person withA(AddressLenses a) { return null; } ";
      String takesString = "public Person withA(String a) { return null; } ";
      return Stream.of(
          arguments("both its own", WITHER, "String", readsString + takesString + takesIt, ""),
          arguments("both its own", WITHER, "AddressLenses", readsIt + takesString + takesIt, ""),
          arguments(
              "three its own, one taking two",
              WITHER,
              "String",
              readsString
                  + takesString
                  + takesIt
                  + "public Person withA(AddressLenses a, int b) { return null; }",
              ""),
          arguments("both inherited", WITHER, "String", readsString, takesString + takesIt),
          arguments("one inherited", WITHER, "String", readsString + takesIt, takesString),
          arguments("one inherited", WITHER, "AddressLenses", readsIt + takesString, takesIt),
          arguments(
              "one overridden, its type written in full",
              WITHER,
              "AddressLenses",
              readsIt + takesIt.replace("AddressLenses", "com.myapp.AddressLenses"),
              takesString + takesIt),
          arguments(
              "setters",
              SETTER,
              "String",
              readsString + "public void setA(String a) {} public void setA(AddressLenses a) {}",
              ""),
          arguments(
              "builder setters",
              "@ViaBuilder",
              "String",
              readsString
                  + builder("String", "Person")
                      .replace(
                          "public Person build()",
                          "public Builder a(AddressLenses a) { return this; } public Person build()"),
              ""),
          arguments(
              "constructors",
              CONSTRUCTOR,
              "String",
              readsString
                  + "public int b() { return 0; } public Person(String a, int b) {}"
                  + "public Person(AddressLenses a, int b) {}",
              ""));
    }

    @ParameterizedTest(name = "{0}: {1} focusing on {2}")
    @MethodSource("overloads")
    @DisplayName("calls the overload that takes the lens's focus")
    void anOverloadIsCalled(
        String shape, String strategy, String focus, String members, String inherited) {
      Compilation compilation = compileSpec(strategy, focus, members, inherited);

      assertThat(compilation).succeededWithoutWarnings();
      assertThat(compilation).generatedSourceFile("com.myapp.PersonOptics").isNotNull();
    }
  }

  @Nested
  @DisplayName("What an importer does not wait for")
  class DoesNotWait {

    @Test
    @DisplayName("a spec's static method naming the class generated from it does not hold it back")
    void staticMethodNamingTheGeneratedClassDoesNotHoldTheSpecBack() {
      // Waiting on it would wait for a class only this spec generates.
      var point =
          source(
              "com.external.Point",
              """
              package com.external;

              public final class Point {
                  private final int x;

                  public Point(int x) { this.x = x; }

                  public int getX() { return x; }

                  public Point withX(int x) { return new Point(x); }
              }
              """);
      var spec =
          source(
              "com.myapp.PointOpticsSpec",
              """
              package com.myapp;

              import com.external.Point;
              import org.higherkindedj.optics.Lens;
              import org.higherkindedj.optics.annotations.ImportOptics;
              import org.higherkindedj.optics.annotations.OpticsSpec;
              import org.higherkindedj.optics.annotations.Wither;

              @ImportOptics
              interface PointOpticsSpec extends OpticsSpec<Point> {
                  @Wither(value = "withX", getter = "getX")
                  Lens<Point, Integer> x();

                  static PointOptics generated() {
                      return null;
                  }
              }
              """);

      var compilation = compile(Map.of(), point, spec);

      assertThat(compilation).succeededWithoutWarnings();
      assertThat(compilation).generatedSourceFile("com.myapp.PointOptics").isNotNull();
    }

    @Test
    @DisplayName("a listed class's static method naming its companion does not hold it back")
    void listedClassStaticMethodNamingItsCompanionDoesNotHoldItBack() {
      var point =
          source(
              "com.myapp.Point",
              """
              package com.myapp;

              public record Point(int x) {
                  public static PointLenses lenses() {
                      return null;
                  }
              }
              """);
      var importer =
          source(
              "com.myapp.PointImports",
              """
              package com.myapp;

              import org.higherkindedj.optics.annotations.ImportOptics;

              @ImportOptics({Point.class})
              class PointImports {}
              """);

      var compilation = compile(Map.of(), point, importer);

      assertThat(compilation).succeededWithoutWarnings();
      assertThat(compilation).generatedSourceFile("com.myapp.PointLenses").isNotNull();
    }

    @Test
    @DisplayName("a listed class's instance method naming its companion does not hold it back")
    void listedClassInstanceMethodNamingItsCompanionDoesNotHoldItBack() {
      var point =
          source(
              "com.myapp.Point",
              """
              package com.myapp;

              public record Point(int x) {
                  public PointLenses lenses() {
                      return null;
                  }
              }
              """);
      var importer =
          source(
              "com.myapp.PointImports",
              """
              package com.myapp;

              import org.higherkindedj.optics.annotations.ImportOptics;

              @ImportOptics({Point.class})
              class PointImports {}
              """);

      var compilation = compile(Map.of(), point, importer);

      assertThat(compilation).succeededWithoutWarnings();
      assertThat(compilation).generatedSourceFile("com.myapp.PointLenses").isNotNull();
    }

    @Test
    @DisplayName("a class in the unnamed package naming its companion does not hold it back")
    void unnamedPackageClassNamingItsCompanionDoesNotHoldItBack() {
      // In the unnamed package a companion's qualified name is its simple name.
      var point =
          source(
              "Point",
              """
              public record Point(int x) {
                  public PointLenses lenses() {
                      return null;
                  }
              }
              """);
      var importer =
          source(
              "PointImports",
              """
              import org.higherkindedj.optics.annotations.ImportOptics;

              @ImportOptics({Point.class})
              class PointImports {}
              """);

      var compilation = compile(Map.of(), point, importer);

      assertThat(compilation).succeededWithoutWarnings();
      assertThat(compilation).generatedSourceFile("PointLenses").isNotNull();
    }

    @Test
    @DisplayName("a source type naming the class generated from its spec does not hold it back")
    void sourceTypeNamingItsSpecsClassDoesNotHoldItBack() {
      var point =
          source(
              "com.myapp.Point",
              """
              package com.myapp;

              public final class Point {
                  private final int x;

                  public Point(int x) { this.x = x; }

                  public int getX() { return x; }

                  public Point withX(int x) { return new Point(x); }

                  public com.myapp.optics.PointOptics optics() { return null; }
              }
              """);
      var spec =
          source(
              "com.myapp.PointOpticsSpec",
              """
              package com.myapp;

              import org.higherkindedj.optics.Lens;
              import org.higherkindedj.optics.annotations.ImportOptics;
              import org.higherkindedj.optics.annotations.OpticsSpec;
              import org.higherkindedj.optics.annotations.Wither;

              @ImportOptics(targetPackage = "com.myapp.optics")
              public interface PointOpticsSpec extends OpticsSpec<Point> {
                  @Wither(value = "withX", getter = "getX")
                  Lens<Point, Integer> x();
              }
              """);

      var compilation = compile(Map.of(), point, spec);

      assertThat(compilation).succeededWithoutWarnings();
      assertThat(compilation).generatedSourceFile("com.myapp.optics.PointOptics").isNotNull();
    }

    @Test
    @DisplayName("two importers whose classes name each other's companions do not hold each back")
    void importersNamingEachOthersCompanionsDoNotHoldEachOtherBack() {
      var records =
          source(
              "com.myapp.Pair",
              """
              package com.myapp;

              public record Pair(int a) {
                  public OtherLenses other() { return null; }
              }

              record Other(int b) {
                  public PairLenses pair() { return null; }
              }
              """);
      var importers =
          source(
              "com.myapp.Imports",
              """
              package com.myapp;

              import org.higherkindedj.optics.annotations.ImportOptics;

              @ImportOptics({Pair.class})
              class PairImports {}

              @ImportOptics({Other.class})
              class OtherImports {}
              """);

      var compilation = compile(Map.of(), records, importers);

      assertThat(compilation).succeededWithoutWarnings();
      assertThat(compilation).generatedSourceFile("com.myapp.PairLenses").isNotNull();
      assertThat(compilation).generatedSourceFile("com.myapp.OtherLenses").isNotNull();
    }

    @Test
    @DisplayName("a builder extending a written base is not refused for what it inherits")
    void builderExtendingAWrittenBaseIsNotRefused() {
      // The builder's base is written in the first round, so the importer waits a round for it,
      // and then reads the chain through the setter and build() the base declares.
      var person =
          source(
              "com.myapp.Person",
              """
              package com.myapp;

              public final class Person {
                  private final String name;

                  public Person(String name) { this.name = name; }

                  public String name() { return name; }

                  public Builder toBuilder() { return new Builder(name); }

                  public static final class Builder extends com.gen.PersonBuilderBase {
                      Builder(String name) { super(name); }
                  }
              }
              """);
      var spec =
          source(
              "com.myapp.PersonOpticsSpec",
              """
              package com.myapp;

              import org.higherkindedj.optics.Lens;
              import org.higherkindedj.optics.annotations.ImportOptics;
              import org.higherkindedj.optics.annotations.OpticsSpec;
              import org.higherkindedj.optics.annotations.ViaBuilder;

              @ImportOptics
              interface PersonOpticsSpec extends OpticsSpec<Person> {
                  @ViaBuilder
                  Lens<Person, String> name();
              }
              """);

      var compilation =
          compile(
              Map.of(
                  "com.gen.PersonBuilderBase",
                  """
                  package com.gen;

                  import com.myapp.Person;

                  public abstract class PersonBuilderBase {
                      private String name;

                      protected PersonBuilderBase(String name) { this.name = name; }

                      public Person.Builder name(String name) {
                          this.name = name;
                          return (Person.Builder) this;
                      }

                      public Person build() { return new Person(name); }
                  }
                  """),
              person,
              spec);

      assertThat(compilation).succeededWithoutWarnings();
      assertThat(compilation).generatedSourceFile("com.myapp.PersonOptics").isNotNull();
    }

    @Test
    @DisplayName("a mix-in's @ViaBuilder lens the spec replaces does not hold it back")
    void aReplacedBuilderLensDoesNotHoldItBack() {
      // The builder's base is written from the class the spec generates. No lens of the spec
      // rebuilds through that builder, so waiting for its base would wait for itself.
      var note =
          source(
              "com.myapp.Note",
              """
              package com.myapp;

              public record Note(String text) {
                  public Note withText(String text) { return new Note(text); }

                  public Builder toBuilder() { return new Builder(); }

                  public static final class Builder extends com.gen.NoteBase {}
              }
              """);
      var spec =
          source(
              "com.myapp.NoteOpticsSpec",
              """
              package com.myapp;

              import org.higherkindedj.optics.Lens;
              import org.higherkindedj.optics.annotations.ImportOptics;
              import org.higherkindedj.optics.annotations.OpticsSpec;
              import org.higherkindedj.optics.annotations.ViaBuilder;
              import org.higherkindedj.optics.annotations.Wither;

              interface Texts<S> {
                  @ViaBuilder
                  Lens<S, String> text();
              }

              @ImportOptics
              interface NoteOpticsSpec extends OpticsSpec<Note>, Texts<Note> {
                  @Wither("withText")
                  Lens<Note, String> text();
              }
              """);

      var compilation =
          compileWritingFrom(
              "com.myapp.NoteOptics",
              Map.of(
                  "com.gen.NoteBase",
                  """
                  package com.gen;

                  public abstract class NoteBase {}
                  """),
              note,
              spec);

      assertThat(compilation).succeededWithoutWarnings();
      assertGeneratedCodeContains(compilation, "com.myapp.NoteOptics", "source.withText(newValue)");
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource(
        delimiter = '|',
        textBlock =
            """
            an optic the spec replaces  | @InstanceOf(com.gen.Circle.class) Prism<S, A> part();
            a method returning no optic | com.gen.Circle circle();
            a method taking an argument | Prism<S, com.gen.Circle> at(String key);
            """)
    @DisplayName("a type a mix-in names where the spec has no optic of it does not hold it back")
    void aTypeNamedOutsideTheInheritedOpticsDoesNotHoldItBack(String shape, String member) {
      // Here too the type is written from the class the spec generates.
      var spec =
          source(
              "com.myapp.ShapeOpticsSpec",
              """
              package com.myapp;

              import org.higherkindedj.optics.Prism;
              import org.higherkindedj.optics.annotations.ImportOptics;
              import org.higherkindedj.optics.annotations.InstanceOf;
              import org.higherkindedj.optics.annotations.OpticsSpec;

              interface Shape {}

              final class Square implements Shape {}

              interface Parts<S, A> {
                  %s
              }

              @ImportOptics
              interface ShapeOpticsSpec extends OpticsSpec<Shape>, Parts<Shape, Square> {
                  @InstanceOf(Square.class)
                  Prism<Shape, Square> part();
              }
              """
                  .formatted(member));

      var compilation =
          compileWritingFrom(
              "com.myapp.ShapeOptics",
              Map.of(
                  "com.gen.Circle",
                  """
                  package com.gen;

                  public class Circle {}
                  """),
              spec);

      assertThat(compilation).succeededWithoutWarnings();
      assertGeneratedCodeContains(compilation, "com.myapp.ShapeOptics", "source instanceof Square");
    }

    @Test
    @DisplayName("a spec over a type that never resolves is javac's error, and generates nothing")
    void specOverATypeThatNeverResolvesIsJavacsError() {
      var spec =
          source(
              "com.myapp.GhostOpticsSpec",
              """
              package com.myapp;

              import org.higherkindedj.optics.Lens;
              import org.higherkindedj.optics.annotations.ImportOptics;
              import org.higherkindedj.optics.annotations.OpticsSpec;
              import org.higherkindedj.optics.annotations.Wither;

              @ImportOptics
              interface GhostOpticsSpec extends OpticsSpec<Ghost> {
                  @Wither(value = "withId", getter = "id")
                  Lens<Ghost, String> id();
              }
              """);

      var compilation = compile(Map.of(), spec);

      assertThat(compilation).failed();
      assertThat(compilation)
          .hadErrorContaining("cannot find symbol")
          .inFile(spec)
          .onLineContaining("OpticsSpec<Ghost>");
      // Waiting to the end generates nothing in the last round, which javac would warn about.
      assertThat(compilation).hadWarningCount(0);
    }
  }

  @Nested
  @DisplayName("An importer reaches source through a class file")
  class BinaryParents {
    @TempDir Path classes;
    private static final String IMPORTS =
        """
        package com.myapp;
        import org.higherkindedj.optics.annotations.*;
        import org.higherkindedj.optics.*;
        """;

    private Compilation build(List<JavaFileObject> inputs, TypeWriter writer) {
      return javac()
          .withClasspath(GeneratorTestHelper.classpathWith(classes))
          .withProcessors(writer, new ImportOpticsProcessor())
          .withOptions("-Xlint:unchecked,rawtypes", "-Werror")
          .compile(inputs);
    }

    private void sameCompanion(Compilation hand, Compilation written, String name)
        throws IOException {
      assertThat(hand).succeededWithoutWarnings();
      assertThat(written).succeededWithoutWarnings();
      Assertions.assertThat(
              written.generatedSourceFile(name).orElseThrow().getCharContent(true).toString())
          .isEqualTo(hand.generatedSourceFile(name).orElseThrow().getCharContent(true).toString());
    }

    @ParameterizedTest
    @CsvSource({
      "superclass,withName",
      "interface,withName",
      "two levels,withName",
      "source type,withName",
      "simple name,withName",
      "simple name,getName",
      "class list,withName",
      "static method,withName",
      "binary base,withName",
      "missing,withName",
      "diamond,withName"
    })
    @DisplayName("The importer waits for an inherited method only through a declaration in source")
    void inheritedMethod(String path, String method) throws IOException {
      boolean getter = method.equals("getName");
      boolean simple = path.equals("simple name");
      boolean binary = path.equals("binary base");
      boolean diamond = path.equals("diamond");
      boolean mixin = path.equals("interface") || diamond;
      String pkg = simple ? "com.myapp" : "com.gen";
      String name = pkg + ".PersonWith";
      String text =
          "package "
              + pkg
              + "; public interface PersonWith { default "
              + (getter
                  ? "String getName() { return null; }"
                  : "com.myapp.Person withName(String s) { return new com.myapp.Person(); }")
              + "}";
      var base =
          source(
              "com.myapp.PersonBase",
              "package com.myapp; public "
                  + (mixin ? "interface PersonBase extends " : "class PersonBase implements ")
                  + (simple ? "PersonWith" : name)
                  + " {}");
      var library = new ArrayList<>(List.of(base, source(name, text)));
      String parent = mixin ? "implements PersonBase" : "extends PersonBase";
      boolean sourceType = path.equals("source type");
      if (path.equals("two levels") || sourceType) {
        library.add(
            source("com.myapp.Mid", "package com.myapp; public class Mid extends PersonBase {}"));
        parent = "extends Mid";
      }
      if (diamond) {
        for (String side : List.of("Left", "Right")) {
          library.add(
              source(
                  "com.myapp." + side,
                  "package com.myapp; public interface " + side + "<T> extends PersonBase {}"));
        }
        parent = "implements Left<String>, Right<String>";
      }
      var person =
          source(
              "com.myapp.Person",
              "package com.myapp; public final class Person "
                  + parent
                  + " {"
                  + (getter
                      ? "public Person withName(String s) { return this; }"
                      : "public String getName() { return null; }")
                  + (path.equals("static method")
                      ? "public static com.gen.PersonWith other() { return null; }"
                      : "")
                  + "}");
      library.add(person);
      var upstream = javac().withOptions("-proc:none").compile(library);
      assertThat(upstream).succeeded();
      GeneratorTestHelper.classDirectoryWithout(
          upstream,
          classes,
          binary ? new String[] {name} : new String[] {name, "com.myapp.PersonBase"});
      var inputs = new ArrayList<JavaFileObject>();
      if (!binary) {
        inputs.add(base);
      }
      if (sourceType) {
        inputs.add(person);
      }
      inputs.add(
          source(
              "com.myapp.PersonOpticsSpec",
              IMPORTS
                  + (path.equals("class list")
                      ? "@ImportOptics({Person.class}) interface PersonOpticsSpec {}"
                      : """
                        @ImportOptics interface PersonOpticsSpec extends OpticsSpec<Person> {
                            @Wither(value="withName", getter="getName") Lens<Person, String> name();
                        }
                        """)));
      var written =
          build(inputs, new TypeWriter(path.equals("missing") ? Map.of() : Map.of(name, text)));
      inputs.add(source(name, text));
      var hand = build(inputs, new TypeWriter(Map.of()));
      if (path.equals("class list")) {
        sameError(
            hand, written, "not a record, sealed interface, enum, or class with wither methods");
      } else if (binary || path.equals("static method")) {
        assertThat(hand).succeeded();
        assertThat(written).failed();
        assertThat(written)
            .hadErrorContaining("javac shows annotation processors none of the members");
      } else if (path.equals("missing")) {
        assertThat(hand).succeeded();
        assertThat(written).failed();
        assertThat(written).hadErrorCount(1);
        assertThat(written).hadErrorContaining("package com.gen does not exist");
      } else {
        sameCompanion(hand, written, "com.myapp.PersonOptics");
      }
    }

    private void sameError(Compilation hand, Compilation written, String message) {
      assertThat(hand).failed();
      assertThat(hand).hadErrorCount(1);
      assertThat(hand).hadErrorContaining(message);
      assertThat(written).failed();
      assertThat(written).hadErrorCount(1);
      Assertions.assertThat(written.errors().getFirst().getMessage(null))
          .isEqualTo(hand.errors().getFirst().getMessage(null));
    }

    @ParameterizedTest
    @CsvSource({"name,true", "nmae,false"})
    @DisplayName("A builder inherits its setter through a class file before the spec is checked")
    void inheritedSetter(String setter, boolean valid) throws IOException {
      String name = "com.gen.GenBuilder";
      String text =
          """
          package com.gen;
          public class GenBuilder {
              public GenBuilder name(String s) { return this; }
              public com.myapp.Memo build() { return new com.myapp.Memo(); }
          }
          """;
      var base =
          source(
              "com.myapp.BuilderBase",
              "package com.myapp; public class BuilderBase extends com.gen.GenBuilder {}");
      var upstream =
          javac()
              .withOptions("-proc:none")
              .compile(
                  base,
                  source(name, text),
                  source(
                      "com.myapp.MemoBuilder",
                      "package com.myapp; public final class MemoBuilder extends BuilderBase {}"),
                  source(
                      "com.myapp.Memo",
                      """
                      package com.myapp;
                      public class Memo {
                          public String name() { return "x"; }
                          public MemoBuilder toBuilder() { return new MemoBuilder(); }
                      }
                      """));
      assertThat(upstream).succeeded();
      GeneratorTestHelper.classDirectoryWithout(upstream, classes, name, "com.myapp.BuilderBase");
      var spec =
          source(
              "com.myapp.MemoOpticsSpec",
              IMPORTS
                  + """
                    @ImportOptics interface MemoOpticsSpec extends OpticsSpec<Memo> {
                        @ViaBuilder(setter="%s") Lens<Memo, String> name();
                    }
                    """
                      .formatted(setter));
      var written = build(List.of(base, spec), new TypeWriter(Map.of(name, text)));
      var hand = build(List.of(base, spec, source(name, text)), new TypeWriter(Map.of()));
      if (valid) {
        sameCompanion(hand, written, "com.myapp.MemoOptics");
      } else {
        sameError(hand, written, "Did you mean 'name'?");
      }
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("A comparison waits in source but a readable prism can supply its writer")
    void comparedFocus(boolean fromSource) throws IOException {
      String name = "com.gen.Round";
      String text = "package com.gen; public interface Round extends com.myapp.Shape {}";
      var shape =
          source(
              "com.myapp.Shape",
              "package com.myapp; public interface Shape { boolean isCircle(); Circle asCircle(); }");
      var parent =
          source(
              "com.myapp.Parent",
              "package com.myapp; public abstract class Parent implements com.gen.Round {}");
      var circle =
          source(
              "com.myapp.Circle",
              """
              package com.myapp;
              public final class Circle extends Parent %s {
                  public boolean isCircle() { return true; }
                  public Circle asCircle() { return this; }
              }
              """
                  .formatted(fromSource ? "" : "implements Shape"));
      var spec =
          source(
              "com.myapp.ShapeOpticsSpec",
              IMPORTS
                  + """
                    @ImportOptics interface ShapeOpticsSpec extends OpticsSpec<Shape> {
                        @MatchWhen(predicate="isCircle", getter="asCircle") Prism<Shape, Circle> circle();
                    }
                    """);
      var inputs = new ArrayList<>(List.of(shape, parent, spec));
      if (fromSource) {
        inputs.add(circle);
      } else {
        var upstream =
            javac().withOptions("-proc:none").compile(shape, parent, circle, source(name, text));
        assertThat(upstream).succeeded();
        GeneratorTestHelper.classDirectoryWithout(
            upstream, classes, name, "com.myapp.Parent", "com.myapp.Shape");
      }
      var written =
          build(
              inputs,
              fromSource
                  ? new TypeWriter(Map.of(name, text))
                  : new TypeWriter(Map.of(name, text), "com.myapp.ShapeOptics"));
      inputs.add(source(name, text));
      sameCompanion(build(inputs, new TypeWriter(Map.of())), written, "com.myapp.ShapeOptics");
    }
  }

  @Nested
  @DisplayName("A spec compares a class file whose parent is in source")
  class ComparedTypes {
    private enum Row {
      C1_CLASS,
      C2_SOURCE_INTERFACE,
      C3_TWO_LEVELS,
      C4_SECOND_ROUND,
      C5_MISSING,
      C6_IN_SOURCE,
      C7_SOURCE_CIRCLE,
      C8_BINARY_PARENT,
      C9_DIAMOND,
      C10_READY_PRISM,
      C11_WRONG_FOCUS,
      C12_ACCESSOR,
      C13_WRONG_ACCESSOR,
      C14_SAME_PACKAGE,
      C15_STATIC_METHOD,
      C16_OTHER_CLASS,
      C17_MIX_IN,
      C18_WRITTEN_CIRCLE,
      C19_WILDCARD,
      C20_READY_WILDCARD,
      C21_SECOND_LENS,
      C22_SECOND_PRISM,
      C23_WITHER,
      C24_TWO_PRISMS,
      C25_UNUSED_RETURN,
      C26_FOLD,
      C27_EARLY_QUERY,
      C22_GENERIC,
      BRIDGE,
      GENERIC_BASE,
      RAW,
      BOUNDED,
      LOWER_BOUND
    }

    @TempDir Path classes;

    private static final String IMPORTS =
        """
        import org.higherkindedj.optics.*;
        import org.higherkindedj.optics.annotations.*;
        """;
    private static final String PRISM =
        """
        @MatchWhen(predicate="isCircle", getter="asCircle") Prism<Shape, Circle> circle();
        """;
    private static final String SHAPE = "com.myapp.Shape";
    private static final String CIRCLE = "com.myapp.Circle";
    private static final String ROUND = "com.gen.Round";

    // Except in C27, the observer only records roots. Asking javac about their supertypes changes
    // the answer.
    private final List<String> roots = new ArrayList<>();
    private final List<JavaFileObject> inputs = new ArrayList<>();
    private final List<String> recompiled = new ArrayList<>();
    private final List<JavaFileObject> library = new ArrayList<>();
    private final Map<String, String> written = new TreeMap<>();

    /**
     * Compile the library against the same declaration, then replace its class file with source.
     */
    private void both(String name, String body) {
      JavaFileObject file = app(name, body);
      inputs.add(file);
      library.add(file);
      recompiled.add("com.myapp." + name);
    }

    private JavaFileObject app(String name, String body) {
      return source("com.myapp." + name, "package com.myapp;\n" + body);
    }

    private void prepare(Row row) throws IOException {
      boolean samePackage = row == Row.C14_SAME_PACKAGE;
      String round = samePackage ? "com.myapp.Round" : ROUND;
      String declaration =
          switch (row) {
            case C11_WRONG_FOCUS, C13_WRONG_ACCESSOR -> "interface Round {}";
            case C23_WITHER -> "class Round extends com.myapp.Holder {}";
            default -> "interface Round extends com.myapp.Shape {}";
          };
      written.put(
          round, "package " + (samePackage ? "com.myapp" : "com.gen") + "; public " + declaration);
      library.add(source(round, written.get(round)));
      String extra =
          switch (row) {
            case C24_TWO_PRISMS -> "boolean isDot(); Dot asDot();";
            case C25_UNUSED_RETURN -> "Late unused();";
            default -> "";
          };
      both("Shape", "public interface Shape {boolean isCircle(); Circle asCircle();" + extra + "}");
      String parent =
          switch (row) {
            case C2_SOURCE_INTERFACE, C9_DIAMOND -> "interface Parent extends com.gen.Round";
            case C14_SAME_PACKAGE -> "abstract class Parent implements Round";
            case C16_OTHER_CLASS -> "abstract class Parent implements Shape";
            case C23_WITHER -> "abstract class Parent extends com.gen.Round";
            default -> "abstract class Parent implements com.gen.Round";
          };
      if (row == Row.C8_BINARY_PARENT) {
        library.add(app("Parent", "public " + parent + " {}"));
      } else {
        both("Parent", "public " + parent + " {}");
      }
      switch (row) {
        case C3_TWO_LEVELS ->
            library.add(app("Mid", "public abstract class Mid extends Parent {}"));
        case C9_DIAMOND -> {
          for (String side : List.of("Left", "Right")) {
            library.add(app(side, "public interface " + side + " extends Parent {}"));
          }
        }
        case C16_OTHER_CLASS ->
            library.add(
                app("Other", "public class Other { public com.gen.Round unused(){return null;} }"));
        case C24_TWO_PRISMS -> both("Dot", "public abstract class Dot implements Shape {}");
        case C25_UNUSED_RETURN ->
            library.add(app("Late", "public abstract class Late extends Parent {}"));
        default -> {}
      }
      circle(row);
      specs(row);
      if (row != Row.C7_SOURCE_CIRCLE && row != Row.C18_WRITTEN_CIRCLE) {
        var compiled = javac().withOptions("-proc:none").compile(library);
        assertThat(compiled).succeeded();
        recompiled.add(round);
        GeneratorTestHelper.classDirectoryWithout(
            compiled, classes, recompiled.toArray(String[]::new));
      }
    }

    private void circle(Row row) {
      String bases =
          switch (row) {
            case C2_SOURCE_INTERFACE -> "implements Parent";
            case C3_TWO_LEVELS -> "extends Mid";
            case C9_DIAMOND -> "implements Left, Right";
            case C10_READY_PRISM, C15_STATIC_METHOD, C20_READY_WILDCARD, LOWER_BOUND ->
                "extends Parent implements Shape";
            case C22_SECOND_PRISM, RAW -> "extends Parent implements Figure";
            case C22_GENERIC -> "extends Parent implements Figure<String>";
            case BRIDGE -> "extends Parent implements Bridge<String>";
            case GENERIC_BASE -> "extends Middle<String>";
            case C25_UNUSED_RETURN -> "implements Shape";
            default -> "extends Parent";
          };
      String members =
          switch (row) {
            case C15_STATIC_METHOD -> "public static com.gen.Round late(){return null;}";
            case C24_TWO_PRISMS ->
                "public boolean isDot(){return false;} public Dot asDot(){return null;}";
            case C25_UNUSED_RETURN -> "public Late unused(){return null;}";
            case C22_SECOND_PRISM, C22_GENERIC, BRIDGE, GENERIC_BASE, RAW ->
                "public boolean matches(){return true;} public Circle value(){return this;}";
            default -> "";
          };
      String circle =
          "public final class Circle "
              + bases
              + " { public boolean isCircle(){return true;} public Circle asCircle(){return this;} "
              + members
              + "}";
      if (row == Row.C18_WRITTEN_CIRCLE) {
        written.put(CIRCLE, "package com.myapp; " + circle);
      } else if (row == Row.C7_SOURCE_CIRCLE) {
        inputs.add(app("Circle", circle));
      } else {
        library.add(app("Circle", circle));
      }
    }

    private void specs(Row row) {
      switch (row) {
        case C12_ACCESSOR, C13_WRONG_ACCESSOR -> lens("Circle", "Shape", "Holder");
        case C19_WILDCARD, C20_READY_WILDCARD ->
            lens("java.util.List<Circle>", "java.util.List<? extends Shape>", "Holder");
        case C23_WITHER -> lens("String", "String", "Circle");
        case LOWER_BOUND ->
            lens("java.util.Map<Circle,Shape>", "java.util.Map<Circle,? super Circle>", "Holder");
        case BOUNDED ->
            lens(
                "<T extends CharSequence> java.util.Map<Circle,T>",
                "java.util.Map<Circle,? extends CharSequence>",
                "Holder");
        default -> {
          if (row == Row.C21_SECOND_LENS) {
            inputs.add(
                app(
                    "Box",
                    "public class Box {public Circle item(){return null;} public Box withItem(Circle v){return this;}}"));
            inputs.add(
                app(
                    "BoxOpticsSpec",
                    IMPORTS
                        + """
                        @ImportOptics interface BoxOpticsSpec extends OpticsSpec<Box> {
                          @Wither("withItem") Lens<Box,Circle> item();
                        }
                        """));
          }
          if (Set.of(Row.C22_SECOND_PRISM, Row.C22_GENERIC, Row.BRIDGE, Row.GENERIC_BASE, Row.RAW)
              .contains(row)) {
            String figure = row == Row.C22_SECOND_PRISM ? "Figure" : "Figure<String>";
            both(
                "Figure",
                "public interface "
                    + (row == Row.C22_SECOND_PRISM ? "Figure" : "Figure<T>")
                    + " {boolean matches(); Circle value();}");
            if (row == Row.GENERIC_BASE) {
              library.add(
                  app(
                      "Middle",
                      "public abstract class Middle<T> extends Parent implements Figure<T> {}"));
            }
            if (row == Row.BRIDGE) {
              library.add(app("Bridge", "public interface Bridge<T> extends Figure<T> {}"));
            }
            inputs.add(
                app(
                    "FigureOpticsSpec",
                    IMPORTS
                        + """
                        @ImportOptics interface FigureOpticsSpec extends OpticsSpec<%1$s> {
                          @MatchWhen(predicate="matches", getter="value") Prism<%1$s,Circle> circle();
                        }
                        """
                            .formatted(figure)));
            if (row == Row.RAW) {
              return;
            }
          }
          if (row == Row.C26_FOLD) {
            inputs.add(
                app("Basket", IMPORTS + "@GenerateFolds public record Basket(Circle value) {}"));
          }
          String optic =
              switch (row) {
                case C17_MIX_IN -> ", Part {} interface Part {" + PRISM + "}";
                case C24_TWO_PRISMS ->
                    "{"
                        + PRISM
                        + """
                        @MatchWhen(predicate="isDot", getter="asDot") Prism<Shape,Dot> dot();
                        }
                        """;
                default -> "{" + PRISM + "}";
              };
          inputs.add(
              app(
                  "ShapeOpticsSpec",
                  IMPORTS
                      + "@ImportOptics interface ShapeOpticsSpec extends OpticsSpec<Shape>"
                      + optic));
        }
      }
    }

    private void lens(String read, String focus, String copy) {
      both(
          "Holder",
          "public class Holder {public "
              + read
              + " shape(){return null;} public "
              + copy
              + " withShape("
              + focus
              + " v){return null;}}");
      inputs.add(
          app(
              "HolderOpticsSpec",
              IMPORTS
                  + """
                        @ImportOptics interface HolderOpticsSpec extends OpticsSpec<Holder> {
                          @Wither("withShape") Lens<Holder,%s> shape();
                        }
                        """
                      .formatted(focus)));
    }

    private Compilation build(Row row, boolean hand, String lint) {
      var files = new ArrayList<>(inputs);
      var processors = new ArrayList<Processor>();
      if (hand || row == Row.C6_IN_SOURCE) {
        written.forEach((name, text) -> files.add(source(name, text)));
      } else {
        processors.add(new RoundObserver(row == Row.C27_EARLY_QUERY));
        if (row == Row.C4_SECOND_ROUND) {
          processors.add(
              new TypeWriter(Map.of("com.gen.Tick", "package com.gen; public class Tick {}")));
        }
        if (row != Row.C5_MISSING) {
          processors.add(
              switch (row) {
                case C4_SECOND_ROUND -> new TypeWriter(written, "com.gen.Tick");
                case C10_READY_PRISM, C25_UNUSED_RETURN ->
                    new TypeWriter(written, "com.myapp.ShapeOptics");
                case C20_READY_WILDCARD, BOUNDED, LOWER_BOUND ->
                    new TypeWriter(written, "com.myapp.HolderOptics");
                case RAW, BRIDGE, GENERIC_BASE -> new TypeWriter(written, "com.myapp.FigureOptics");
                default -> new TypeWriter(written);
              });
        }
      }
      if (row == Row.C26_FOLD) {
        processors.add(new FoldProcessor());
      }
      processors.add(new ImportOpticsProcessor());
      return javac()
          .withClasspath(GeneratorTestHelper.classpathWith(classes))
          .withProcessors(processors)
          .withOptions(lint, "-Werror")
          .compile(files);
    }

    private Map<String, String> companions(Compilation compilation) throws IOException {
      var result = new TreeMap<String, String>();
      for (var file : compilation.generatedSourceFiles()) {
        if (file.getName().endsWith("Optics.java") || file.getName().endsWith("Folds.java")) {
          result.put(file.getName(), file.getCharContent(true).toString());
        }
      }
      return result;
    }

    @ParameterizedTest
    @EnumSource(Row.class)
    @DisplayName("Compared types across rounds (#2316)")
    void comparedTypes(Row row) throws IOException {
      prepare(row);
      // A raw Figure needs an unchecked conversion in the generated Prism.of call even by hand.
      // Check that lint separately, so it cannot mask a writer waiting on its own output.
      String lint = row == Row.RAW ? "-Xlint:rawtypes" : "-Xlint:unchecked,rawtypes";
      Compilation hand = build(row, true, lint);
      Compilation actual = build(row, false, lint);
      if (row == Row.C11_WRONG_FOCUS || row == Row.C13_WRONG_ACCESSOR) {
        assertThat(hand).hadErrorCount(1);
        assertThat(actual).hadErrorCount(1);
        Assertions.assertThat(actual.errors().getFirst().getMessage(null))
            .isEqualTo(hand.errors().getFirst().getMessage(null));
        return;
      }
      assertThat(hand).succeededWithoutWarnings();
      if (row == Row.C5_MISSING) {
        assertThat(actual).hadErrorCount(1);
        assertThat(actual).hadErrorContaining("package com.gen does not exist");
      } else if (row == Row.C8_BINARY_PARENT || row == Row.C27_EARLY_QUERY) {
        assertThat(actual).hadErrorCount(1);
        assertThat(actual)
            .hadErrorContaining(
                "none of the supertypes 'com.myapp.Circle' has through 'com.gen.Round'");
      } else {
        assertThat(actual).succeededWithoutWarnings();
        Assertions.assertThat(companions(actual)).isNotEmpty().isEqualTo(companions(hand));
        if (Set.of(Row.C22_GENERIC, Row.BRIDGE, Row.GENERIC_BASE, Row.RAW).contains(row)) {
          assertGeneratedCodeContains(
              actual, "com.myapp.FigureOptics", "Prism<Figure<String>, Circle>");
        }
        switch (row) {
          case BRIDGE, GENERIC_BASE ->
              Assertions.assertThat(roots)
                  .containsSubsequence("com.myapp.FigureOptics", ROUND, "com.myapp.ShapeOptics");
          case RAW ->
              Assertions.assertThat(roots).containsSubsequence("com.myapp.FigureOptics", ROUND);
          case BOUNDED, LOWER_BOUND ->
              Assertions.assertThat(roots).containsSubsequence("com.myapp.HolderOptics", ROUND);
          case C4_SECOND_ROUND ->
              Assertions.assertThat(roots)
                  .containsSubsequence("com.gen.Tick", ROUND, "com.myapp.ShapeOptics");
          default -> {}
        }
      }
    }

    @Test
    @DisplayName("Raw Figure draws the same unchecked warnings as the hand build")
    void rawConversion() throws IOException {
      prepare(Row.RAW);
      Compilation hand = build(Row.RAW, true, "-Xlint:unchecked,rawtypes");
      Compilation actual = build(Row.RAW, false, "-Xlint:unchecked,rawtypes");
      assertThat(hand).hadWarningContaining("unchecked conversion");
      assertThat(actual).hadErrorCount(1);
      Assertions.assertThat(actual.diagnostics().stream().map(d -> d.getMessage(null)).toList())
          .isEqualTo(hand.diagnostics().stream().map(d -> d.getMessage(null)).toList());
    }

    @Test
    @DisplayName("Only declaration answers shared by assignment and subtyping replace javac's")
    void leavesUncheckedConversionsToJavac() throws IOException {
      cyclicInterfaces();
      var probe = new DeclarationAnswers();
      var compilation =
          javac()
              .withClasspath(
                  GeneratorTestHelper.classpathWith(
                      classes.resolve("Left"), classes.resolve("Right")))
              .withProcessors(
                  probe,
                  new TypeWriter(Map.of(ROUND, "package com.gen; public interface Round {}")))
              .compile(
                  app(
                      "Example",
                      """
          import java.util.List;
          interface Pending extends com.gen.Round {}
          interface Parent<T> {}
          interface Arrays extends Parent<String[]>, Pending {}
          class Outer<T> { class Base<U> {} }
          class Nested extends Outer<String>.Base<Pending> implements Pending {
            Nested(Outer<String> owner) { owner.super(); }
          }
          class Example<T extends Pending> {
            List<Pending[]> array;
            List<? extends T> bounded;
            List<? super com.gen.Round> lower;
            com.gen.Round written;
            Nested nested;
            Arrays arrays;
            Parent<String[]> parent;
            Left<Pending> cycle;
            class Member implements Pending {}
            Pending pending;
            Member member;
            List<Pending> list;
            List<?> any;
            List<Object> objects;
            List<? extends Pending> captured;
            List<? extends Object> upper;

            @SuppressWarnings("rawtypes") List raw;
          }
          """));
      assertThat(compilation).succeededWithoutWarnings();
      Assertions.assertThat(probe.checked).isTrue();
    }

    // Local classes are absent from a round's roots. Read this one after javac attributes the
    // method.
    @Test
    @DisplayName("A local class keeps a method type variable distinct from its own parameter")
    void localClassBinding() throws IOException {
      var source =
          app(
              "LocalExample",
              """
          interface Parent<T> {}
          interface Pending extends Missing {}
          class LocalExample {
            static <T> void example() {
              class Local<U> implements Parent<T> {
                Local<Pending> source;
                Parent<T> target;
              }
            }
          }
          """);
      var compiler = ToolProvider.getSystemJavaCompiler();
      var diagnostics = new DiagnosticCollector<JavaFileObject>();
      try (var files = compiler.getStandardFileManager(diagnostics, null, null)) {
        var task =
            (JavacTask)
                compiler.getTask(
                    null, files, diagnostics, List.of("-proc:none"), null, List.of(source));
        var unit = task.parse().iterator().next();
        task.analyze();
        var trees = Trees.instance(task);
        var locals = new ArrayList<TypeElement>();
        new TreePathScanner<Void, Void>() {
          @Override
          public Void visitClass(ClassTree node, Void unused) {
            if (node.getSimpleName().contentEquals("Local")) {
              locals.add((TypeElement) trees.getElement(getCurrentPath()));
            }
            return super.visitClass(node, unused);
          }
        }.scan(unit, null);
        Assertions.assertThat(locals).hasSize(1);
        var fields = ElementFilter.fieldsIn(locals.getFirst().getEnclosedElements());
        Assertions.assertThat(fields).hasSize(2);
        var elements = task.getElements();
        var types = task.getTypes();
        var waiting = new WaitingImporters(elements, types, Set.of(), ignored -> false);
        var comparisons = new SpecComparisons(elements, types, waiting);
        Assertions.assertThat(
                comparisons.answer(fields.getFirst().asType(), fields.getLast().asType()))
            .contains(true);
        Assertions.assertThat(diagnostics.getDiagnostics())
            .singleElement()
            .satisfies(d -> Assertions.assertThat(d.getMessage(null)).contains("Missing"));
      }
    }

    // Each library is sound on its own. Linking different versions closes the cycle.
    private void cyclicInterfaces() throws IOException {
      for (String side : List.of("Left", "Right")) {
        String other = side.equals("Left") ? "Right" : "Left";
        var library =
            javac()
                .withOptions("-proc:none")
                .compile(
                    app(side, "interface " + side + "<T> extends " + other + "<T> {}"),
                    app(other, "interface " + other + "<T> {}"));
        assertThat(library).succeeded();
        GeneratorTestHelper.classDirectoryWithout(
            library, classes.resolve(side), "com.myapp." + other);
      }
    }

    // Keep these semantic queries out of the round fixtures. Even a test can spoil a later read.
    private static final class DeclarationAnswers extends AbstractProcessor {
      private boolean checked;

      @Override
      public Set<String> getSupportedAnnotationTypes() {
        return Set.of("*");
      }

      @Override
      public SourceVersion getSupportedSourceVersion() {
        return SourceVersion.latestSupported();
      }

      @Override
      public boolean process(Set<? extends TypeElement> annotations, RoundEnvironment round) {
        if (checked || round.processingOver()) {
          return false;
        }
        var elements = processingEnv.getElementUtils();
        var types = processingEnv.getTypeUtils();
        var waiting = new WaitingImporters(elements, types, Set.of(), ignored -> false);
        var comparisons = new SpecComparisons(elements, types, waiting);
        var fields = new TreeMap<String, TypeMirror>();
        ElementFilter.fieldsIn(elements.getTypeElement("com.myapp.Example").getEnclosedElements())
            .forEach(field -> fields.put(field.getSimpleName().toString(), field.asType()));
        var list = fields.get("list");
        var raw = fields.get("raw");
        var pending = fields.get("pending");
        var member = fields.get("member");
        Assertions.assertThat(
                comparisons.answer(pending, elements.getTypeElement("java.lang.Object").asType()))
            .contains(true);
        Assertions.assertThat(comparisons.answer(list, raw)).contains(true);
        Assertions.assertThat(comparisons.answer(list, fields.get("any"))).contains(true);
        Assertions.assertThat(comparisons.answer(list, fields.get("objects"))).isEmpty();
        Assertions.assertThat(comparisons.answer(fields.get("captured"), fields.get("upper")))
            .isEmpty();
        Assertions.assertThat(comparisons.answer(member, pending)).isEmpty();
        Assertions.assertThat(comparisons.answer(pending, member)).isEmpty();
        // The two sides of a wildcard comparison can be arrays, type variables or error types.
        Assertions.assertThat(comparisons.answer(fields.get("array"), fields.get("upper")))
            .isEmpty();
        Assertions.assertThat(comparisons.answer(list, fields.get("bounded"))).isEmpty();
        Assertions.assertThat(comparisons.answer(list, fields.get("lower"))).isEmpty();
        Assertions.assertThat(comparisons.answer(pending, fields.get("written"))).isEmpty();
        // A member superclass needs its owner. An array argument can be carried through unchanged.
        Assertions.assertThat(comparisons.answer(fields.get("nested"), list)).isEmpty();
        Assertions.assertThat(comparisons.answer(fields.get("arrays"), fields.get("parent")))
            .contains(true);
        // Re-entering Left through Right is inconclusive, not proof of an incompatible focus.
        Assertions.assertThat(comparisons.answer(fields.get("cycle"), list)).isEmpty();
        var aware = new CompanionAwareTypes(types, ignored -> false, comparisons::answer);
        Assertions.assertThat(aware.isAssignable(raw, list)).isTrue();
        Assertions.assertThat(aware.isSubtype(raw, list)).isFalse();
        checked = true;
        return false;
      }
    }

    private final class RoundObserver extends AbstractProcessor {
      private final boolean askEarly;

      RoundObserver(boolean askEarly) {
        this.askEarly = askEarly;
      }

      @Override
      public Set<String> getSupportedAnnotationTypes() {
        return Set.of("*");
      }

      @Override
      public SourceVersion getSupportedSourceVersion() {
        return SourceVersion.latestSupported();
      }

      @Override
      public boolean process(Set<? extends TypeElement> annotations, RoundEnvironment env) {
        boolean first = roots.isEmpty();
        env.getRootElements().forEach(root -> roots.add(root.toString()));
        if (first && askEarly) {
          Elements elements = processingEnv.getElementUtils();
          processingEnv
              .getTypeUtils()
              .isAssignable(
                  elements.getTypeElement(CIRCLE).asType(),
                  elements.getTypeElement(SHAPE).asType());
        }
        return false;
      }
    }
  }
}
