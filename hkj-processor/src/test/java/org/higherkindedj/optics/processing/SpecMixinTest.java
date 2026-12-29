// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.optics.processing;

import static com.google.testing.compile.CompilationSubject.assertThat;
import static com.google.testing.compile.Compiler.javac;
import static org.assertj.core.api.Assertions.assertThat;
import static org.higherkindedj.optics.processing.GeneratorTestHelper.assertGeneratedCodeContains;
import static org.higherkindedj.optics.processing.GeneratorTestHelper.assertGeneratedCodeDoesNotContain;
import static org.higherkindedj.optics.processing.GeneratorTestHelper.classpathWith;

import com.google.testing.compile.Compilation;
import com.google.testing.compile.JavaFileObjects;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;
import javax.tools.JavaFileObject;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * An {@code @ImportOptics} spec whose optics, or whose {@code OpticsSpec<S>}, come from an
 * interface it extends: what is generated for it, and what is refused at the spec.
 */
@DisplayName("A spec interface that extends mix-ins")
class SpecMixinTest {

  private static final JavaFileObject ORDER =
      external(
          "Order",
          """
          public record Order(long id, java.math.BigDecimal total) {
              public Order withId(long id) { return new Order(id, total); }

              public Order withTotal(java.math.BigDecimal total) { return new Order(id, total); }
          }
          """);

  private static final JavaFileObject CUSTOMER =
      external(
          "Customer",
          """
          public record Customer(long id, String name) {
              public Customer withId(long id) { return new Customer(id, name); }

              public Customer withName(String name) { return new Customer(id, name); }
          }
          """);

  private static final JavaFileObject SACK =
      external(
          "Sack",
          """
          public record Sack(java.util.List<String> items) {
              public Sack withItems(java.util.List<String> items) { return new Sack(items); }
          }
          """);

  /** The shared declaration most specs here extend. */
  private static final String IDENTIFIED =
      """
      interface Identified<S> {
          @Wither("withId")
          Lens<S, Long> id();
      }
      """;

  private static JavaFileObject external(String name, String body) {
    return JavaFileObjects.forSourceString(
        "com.external." + name, "package com.external;\n\n" + body);
  }

  /** A file of {@code com.myapp} with the imports a spec needs, its types package-private. */
  private static JavaFileObject app(String name, String body) {
    return JavaFileObjects.forSourceString(
        "com.myapp." + name,
        """
        package com.myapp;

        import com.external.*;
        import java.math.BigDecimal;
        import java.util.List;
        import org.higherkindedj.optics.*;
        import org.higherkindedj.optics.annotations.*;

        """
            + body);
  }

  /** Compiles with every raw or unchecked use in a generated file failing the build. */
  private static Compilation compile(JavaFileObject... sources) {
    return javac()
        .withProcessors(new ImportOpticsProcessor())
        .withOptions("-Xlint:unchecked,rawtypes", "-Werror")
        .compile(sources);
  }

  private static String generated(Compilation compilation, String name) throws IOException {
    return compilation
        .generatedSourceFile("com.myapp." + name)
        .orElseThrow()
        .getCharContent(true)
        .toString();
  }

  /** Asserts the one error a compilation reports, and the declaration it points at. */
  private static void assertRefused(
      Compilation compilation, JavaFileObject file, String declaration, String message) {
    assertThat(compilation).failed();
    assertThat(compilation).hadErrorContaining(message).inFile(file).onLineContaining(declaration);
    assertThat(compilation).hadErrorCount(1);
  }

  @Nested
  @DisplayName("Generates the optics it inherits")
  class Generates {

    @Test
    @DisplayName("each spec gets the shared lens for its own source type, and it works")
    void eachSpecGetsTheSharedLensForItsOwnSource() throws Exception {
      var result =
          RuntimeCompilationHelper.compile(
              ORDER,
              CUSTOMER,
              app(
                  "Specs",
                  IDENTIFIED
                      + """

                      @ImportOptics
                      interface OrderOpticsSpec extends OpticsSpec<Order>, Identified<Order> {
                          @Wither("withTotal")
                          Lens<Order, BigDecimal> total();
                      }

                      @ImportOptics
                      interface CustomerOpticsSpec extends OpticsSpec<Customer>, Identified<Customer> {}
                      """));

      assertThat(result.compilation()).succeededWithoutWarnings();
      Object order = result.newInstance("com.external.Order", 1L, new BigDecimal("9.99"));
      Object orderId = result.invokeStatic("com.myapp.OrderOptics", "id");
      assertThat(result.invokeLensGet(orderId, order)).isEqualTo(1L);
      assertThat(result.invokeLensSet(orderId, 2L, order))
          .isEqualTo(result.newInstance("com.external.Order", 2L, new BigDecimal("9.99")));

      Object customer = result.newInstance("com.external.Customer", 7L, "Ada");
      Object customerId = result.invokeStatic("com.myapp.CustomerOptics", "id");
      assertThat(result.invokeLensSet(customerId, 8L, customer))
          .isEqualTo(result.newInstance("com.external.Customer", 8L, "Ada"));
    }

    @Test
    @DisplayName("its own optics come first, then each mix-in's as the clauses name them")
    void ownOpticsThenEachMixinsInClauseOrder() throws Exception {
      // Zebra is named first and sorts last, so neither order by name could give this one.
      var compilation =
          compile(
              external(
                  "Row",
                  """
                  public record Row(int a, int b, int c, int d) {
                      public Row withA(int a) { return new Row(a, b, c, d); }
                      public Row withB(int b) { return new Row(a, b, c, d); }
                      public Row withC(int c) { return new Row(a, b, c, d); }
                      public Row withD(int d) { return new Row(a, b, c, d); }
                  }
                  """),
              app(
                  "Specs",
                  """
                  interface Base<S> {
                      @Wither("withC") Lens<S, Integer> c();
                  }

                  interface Zebra<S> extends Base<S> {
                      @Wither("withB") Lens<S, Integer> b();
                  }

                  interface Ant<S> {
                      @Wither("withA") Lens<S, Integer> a();
                  }

                  @ImportOptics
                  interface RowOpticsSpec extends Zebra<Row>, Ant<Row>, OpticsSpec<Row> {
                      @Wither("withD") Lens<Row, Integer> d();
                  }
                  """));

      assertThat(compilation).succeededWithoutWarnings();
      String row = generated(compilation, "RowOptics");
      assertThat(Stream.of("> d()", "> b()", "> c()", "> a()").map(row::indexOf).toList())
          .doesNotContain(-1)
          .isSorted();
    }

    @Test
    @DisplayName(
        "a mix-in may carry every copy strategy and hint, and a @ThroughField its own lens")
    void everyStrategyAndHintIsReadFromAMixin() {
      var compilation =
          compile(
              external(
                  "Bean",
                  """
                  public class Bean {
                      private String title;

                      public Bean() {}

                      public Bean(Bean other) { this.title = other.title; }

                      public String getTitle() { return title; }

                      public void setTitle(String title) { this.title = title; }
                  }
                  """),
              external(
                  "Built",
                  """
                  public record Built(String name) {
                      public Builder toBuilder() { return new Builder(); }

                      public static final class Builder {
                          private String name;

                          public Builder name(String name) { this.name = name; return this; }

                          public Built build() { return new Built(name); }
                      }
                  }
                  """),
              external(
                  "Shape",
                  """
                  public interface Shape {
                      record Circle(double r) implements Shape {}

                      record Square(double side) implements Shape {}

                      default boolean isSquare() { return this instanceof Square; }

                      default Square asSquare() { return (Square) this; }
                  }
                  """),
              SACK,
              app(
                  "Specs",
                  """
                  interface Titled<S> {
                      @ViaCopyAndSet(setter = "setTitle")
                      Lens<S, String> getTitle();
                  }

                  interface Named<S> {
                      @ViaBuilder
                      Lens<S, String> name();
                  }

                  interface Renamed<S> {
                      @ViaConstructor(parameterOrder = {"name"})
                      Lens<S, String> name();
                  }

                  interface Shapes<S> {
                      @InstanceOf(Shape.Circle.class)
                      Prism<S, Shape.Circle> circle();

                      @MatchWhen(predicate = "isSquare", getter = "asSquare")
                      Prism<S, Shape.Square> square();
                  }

                  interface Sacks<S> {
                      @Wither("withItems")
                      Lens<S, List<String>> items();

                      @ThroughField(field = "items")
                      Traversal<S, String> eachItem();
                  }

                  interface Listed<E> {
                      @TraverseWith("org.higherkindedj.optics.util.Traversals.forList()")
                      Traversal<List<E>, E> each();
                  }

                  @ImportOptics
                  interface BeanOpticsSpec extends OpticsSpec<Bean>, Titled<Bean> {}

                  @ImportOptics
                  interface BuiltOpticsSpec extends OpticsSpec<Built>, Named<Built> {}

                  @ImportOptics
                  interface RebuiltOpticsSpec extends OpticsSpec<Built>, Renamed<Built> {}

                  @ImportOptics
                  interface ShapeOpticsSpec extends OpticsSpec<Shape>, Shapes<Shape> {}

                  @ImportOptics
                  interface SackOpticsSpec extends OpticsSpec<Sack>, Sacks<Sack> {}

                  @ImportOptics
                  interface ListOpticsSpec<T> extends OpticsSpec<List<T>>, Listed<T> {}
                  """));

      assertThat(compilation).succeededWithoutWarnings();
      assertGeneratedCodeContains(
          compilation, "com.myapp.BeanOptics", "Lens<Bean, String> getTitle()");
      assertGeneratedCodeContains(
          compilation, "com.myapp.BuiltOptics", "Lens<Built, String> name()");
      assertGeneratedCodeContains(compilation, "com.myapp.RebuiltOptics", "new Built(newValue)");
      assertGeneratedCodeContains(
          compilation, "com.myapp.ShapeOptics", "source instanceof Shape.Circle");
      assertGeneratedCodeContains(compilation, "com.myapp.ShapeOptics", "source.asSquare()");
      assertGeneratedCodeContains(
          compilation, "com.myapp.SackOptics", "Traversal<Sack, String> eachItem()");
      // The mix-in's own parameter becomes the spec's, which the method declares.
      assertGeneratedCodeContains(
          compilation, "com.myapp.ListOptics", "static <T> Traversal<List<T>, T> each()");
    }

    @Test
    @DisplayName("a @ThroughField on either side composes through a lens the other declares")
    void throughFieldComposesAcrossTheMixin() {
      var compilation =
          compile(
              SACK,
              app(
                  "Specs",
                  """
                  interface Items<S> {
                      @Wither("withItems")
                      Lens<S, List<String>> items();
                  }

                  interface EachItem<S> {
                      @ThroughField(field = "items")
                      Traversal<S, String> eachItem();
                  }

                  @ImportOptics
                  interface InheritedLensOpticsSpec extends OpticsSpec<Sack>, Items<Sack> {
                      @ThroughField(field = "items")
                      Traversal<Sack, String> eachItem();
                  }

                  @ImportOptics
                  interface InheritedTraversalOpticsSpec extends OpticsSpec<Sack>, EachItem<Sack> {
                      @Wither("withItems")
                      Lens<Sack, List<String>> items();
                  }

                  @ImportOptics
                  interface BothInheritedOpticsSpec
                      extends OpticsSpec<Sack>, EachItem<Sack>, Items<Sack> {}
                  """));

      assertThat(compilation).succeededWithoutWarnings();
      for (String generated : List.of("InheritedLens", "InheritedTraversal", "BothInherited")) {
        assertGeneratedCodeContains(
            compilation, "com.myapp." + generated + "Optics", "Lens<Sack, List<String>> items()");
        assertGeneratedCodeContains(
            compilation,
            "com.myapp." + generated + "Optics",
            "Lens<Sack, List<String>> lens = " + generated + "Optics.items();");
      }
    }

    @Test
    @DisplayName("a mix-in's type variable may stand for the optic itself, or for its focus")
    void typeVariablesAreReadAsTheSpecBindsThem() {
      var compilation =
          compile(
              ORDER,
              app(
                  "Specs",
                  """
                  interface HasId<L> {
                      @Wither("withId")
                      L id();
                  }

                  interface Keyed<S, K> {
                      @Wither("withId")
                      Lens<S, K> id();
                  }

                  interface LongKeyed<T> extends Keyed<T, Long> {}

                  @ImportOptics
                  interface WholeOpticOpticsSpec extends OpticsSpec<Order>, HasId<Lens<Order, Long>> {}

                  @ImportOptics
                  interface FocusOpticsSpec extends OpticsSpec<Order>, LongKeyed<Order> {}
                  """));

      assertThat(compilation).succeededWithoutWarnings();
      assertGeneratedCodeContains(
          compilation, "com.myapp.WholeOpticOptics", "Lens<Order, Long> id()");
      assertGeneratedCodeContains(compilation, "com.myapp.FocusOptics", "Lens<Order, Long> id()");
    }

    @Test
    @DisplayName("a @Nullable a mix-in writes on its focus, or a clause on its argument, is kept")
    void nullableFocusIsKept() {
      var compilation =
          compile(
              external(
                  "Memo",
                  """
                  import java.util.List;

                  public record Memo(
                      @org.jspecify.annotations.Nullable String note,
                      @org.jspecify.annotations.Nullable List<String> tags) {
                      public Memo withNote(@org.jspecify.annotations.Nullable String note) {
                          return new Memo(note, tags);
                      }

                      public Memo withTags(@org.jspecify.annotations.Nullable List<String> tags) {
                          return new Memo(note, tags);
                      }
                  }
                  """),
              external(
                  "Quiet",
                  """
                  public record Quiet(java.util.List<String> tags) {
                      public Quiet withTags(java.util.List<String> tags) { return new Quiet(tags); }
                  }
                  """),
              app(
                  "Specs",
                  """
                  interface Noted<S, N> {
                      @Wither("withNote")
                      Lens<S, @org.jspecify.annotations.Nullable N> note();
                  }

                  interface Tagged<S, T> {
                      @Wither("withTags")
                      Lens<S, T> tags();

                      @ThroughField(field = "tags")
                      Traversal<S, String> eachTag();
                  }

                  @ImportOptics
                  interface MemoOpticsSpec extends OpticsSpec<Memo>, Noted<Memo, String> {}

                  @ImportOptics
                  interface NullableTagsOpticsSpec
                      extends OpticsSpec<Quiet>,
                          Tagged<Quiet, @org.jspecify.annotations.Nullable List<String>> {}

                  interface MaybeTagged<S, E>
                      extends Tagged<S, @org.jspecify.annotations.Nullable E> {}

                  @ImportOptics
                  interface BetweenTagsOpticsSpec
                      extends OpticsSpec<Quiet>, MaybeTagged<Quiet, List<String>> {}

                  interface UseTagged<S, T> {
                      @Wither("withTags")
                      Lens<S, @org.jspecify.annotations.Nullable T> tags();

                      @ThroughField(field = "tags")
                      Traversal<S, String> eachTag();
                  }

                  @ImportOptics
                  interface UseTagsOpticsSpec
                      extends OpticsSpec<Quiet>, UseTagged<Quiet, List<String>> {}

                  @ImportOptics
                  interface TagsOpticsSpec extends OpticsSpec<Quiet>, Tagged<Quiet, List<String>> {}
                  """));

      assertThat(compilation).succeededWithoutWarnings();
      assertGeneratedCodeContains(
          compilation, "com.myapp.MemoOptics", "Lens<Memo, @Nullable String> note()");
      assertGeneratedCodeContains(
          compilation,
          "com.myapp.NullableTagsOptics",
          "Lens<Quiet, @Nullable List<String>> tags()");
      // The traversal steps past a null container only where the lens says it may be one, whether
      // the spec, a clause between the two or the lens itself writes it.
      assertGeneratedCodeContains(compilation, "com.myapp.NullableTagsOptics", "nullable()");
      for (String optics : List.of("com.myapp.BetweenTagsOptics", "com.myapp.UseTagsOptics")) {
        assertGeneratedCodeContains(
            compilation, optics, "Lens<Quiet, @Nullable List<String>> tags()");
        assertGeneratedCodeContains(compilation, optics, "nullable()");
      }
      assertGeneratedCodeDoesNotContain(compilation, "com.myapp.TagsOptics", "nullable");
    }

    @Test
    @DisplayName("a @Nullable a spec writes on an argument that ends up in its source type is kept")
    void nullableArgumentInTheSourceType() {
      var compilation =
          compile(
              external(
                  "Slot",
                  """
                  import org.jspecify.annotations.Nullable;

                  public record Slot<T extends @Nullable Object>(T held) {
                      public Slot<T> withHeld(T held) { return new Slot<>(held); }
                  }
                  """),
              app(
                  "SlotSpecs",
                  """
                  import org.jspecify.annotations.Nullable;

                  interface OfSource<S, N extends @Nullable Object> extends OpticsSpec<S> {
                      @Wither("withHeld")
                      Lens<S, N> held();
                  }

                  interface OfHeld<T extends @Nullable Object> extends OfSource<Slot<T>, T> {}

                  @ImportOptics
                  interface WholeOpticsSpec extends OfSource<Slot<@Nullable String>, @Nullable String> {}

                  @ImportOptics
                  interface PartOpticsSpec extends OfHeld<@Nullable String> {}
                  """));

      assertThat(compilation).succeeded();
      for (String optics : List.of("com.myapp.WholeOptics", "com.myapp.PartOptics")) {
        assertGeneratedCodeContains(
            compilation, optics, "Lens<Slot<@Nullable String>, @Nullable String> held()");
      }
    }

    @Test
    @DisplayName("a @Nullable a clause writes inside the source type is kept")
    void nullableInTheSourceTypeIsKept() {
      var compilation =
          compile(
              external(
                  "Slot",
                  """
                  import org.jspecify.annotations.Nullable;

                  public record Slot<T extends @Nullable Object>(T held) {
                      public Slot<T> withHeld(T held) { return new Slot<>(held); }
                  }
                  """),
              app(
                  "Specs",
                  """
                  interface Slotted<T>
                      extends OpticsSpec<Slot<@org.jspecify.annotations.Nullable T>> {}

                  @ImportOptics
                  interface TextSlotOpticsSpec extends Slotted<String> {
                      @Wither("withHeld")
                      Lens<Slot<@org.jspecify.annotations.Nullable String>,
                          @org.jspecify.annotations.Nullable String> held();
                  }
                  """));

      assertThat(compilation).succeededWithoutWarnings();
      assertGeneratedCodeContains(
          compilation,
          "com.myapp.TextSlotOptics",
          "Lens<Slot<@Nullable String>, @Nullable String> held()");
    }

    @ParameterizedTest(name = "extends {0}")
    @CsvSource(
        delimiter = '|',
        textBlock =
            """
            Ranged<Num<?>>, OpticsSpec<Num<? extends Number>> | Num<? extends Number>
            Ranged<Num<? extends Number>>, OpticsSpec<Num<?>> | Num<?>
            """)
    @DisplayName("two clauses may write one source type with and without its parameter's bound")
    void aWildcardWrittenTwoWaysIsOneSourceType(String clauses, String source) {
      // To javac both name one type, so it lets a spec extend OpticsSpec under each.
      var compilation =
          compile(
              external(
                  "Num",
                  """
                  public interface Num<T extends Number> {
                      String name();

                      Num<T> withName(String name);
                  }
                  """),
              app(
                  "Specs",
                  """
                  interface Ranged<S> extends OpticsSpec<S> {}

                  @ImportOptics
                  interface NumOpticsSpec extends %s {
                      @Wither("withName")
                      Lens<%s, String> name();
                  }
                  """
                      .formatted(clauses, source)));

      assertThat(compilation).succeededWithoutWarnings();
      assertGeneratedCodeContains(
          compilation, "com.myapp.NumOptics", "Lens<" + source + ", String> name()");
    }

    @Test
    @DisplayName("two clauses that write two source types are left for javac to refuse")
    void twoSourceTypesAreJavacsError() {
      // javac compares the clauses once the processors are done, so they meet the pair first.
      var compilation =
          compile(
              external(
                  "Slot",
                  """
                  public record Slot<T>(String label) {
                      public Slot<T> withLabel(String label) { return new Slot<>(label); }
                  }
                  """),
              app(
                  "Specs",
                  """
                  interface Ranged<S> extends OpticsSpec<S> {}

                  @ImportOptics
                  interface SlotOpticsSpec
                      extends Ranged<Slot<?>>, OpticsSpec<Slot<? super String>> {
                      @Wither("withLabel")
                      Lens<Slot<? super String>, String> label();
                  }
                  """));

      assertThat(compilation).failed();
      assertThat(compilation).hadErrorContaining("cannot be inherited with different arguments");
    }

    @Test
    @DisplayName("an inherited method that is not an optic leaves the spec as it is")
    void inheritedNonOpticIsLeftAlone() {
      var compilation =
          compile(
              ORDER,
              app(
                  "Specs",
                  """
                  interface Counted {
                      int count();

                      String label();

                      default int twice() { return count() * 2; }

                      // Neither could be an optic the spec declares: one takes an argument, and one
                      // declares a type parameter of its own.
                      Lens<Order, Integer> at(String key);

                      <T> Lens<Order, T> any();

                      // Not a member of what extends the interface.
                      static Lens<Order, Long> composed() { return null; }
                  }

                  @ImportOptics
                  interface OrderOpticsSpec extends OpticsSpec<Order>, Counted {
                      @Wither("withId")
                      Lens<Order, Long> id();
                  }
                  """));

      assertThat(compilation).succeededWithoutWarnings();
      assertGeneratedCodeContains(compilation, "com.myapp.OrderOptics", "Lens<Order, Long> id()");
      assertGeneratedCodeDoesNotContain(compilation, "com.myapp.OrderOptics", "any()");
      assertGeneratedCodeDoesNotContain(compilation, "com.myapp.OrderOptics", "composed()");
    }

    @Test
    @DisplayName("an interface that lists classes and is no spec reads nothing off what it extends")
    void anInterfaceListingClassesReadsNothingInherited() {
      var compilation =
          compile(
              ORDER,
              CUSTOMER,
              app(
                  "Imports",
                  """
                  interface Broken {
                      Lens<Order, Long> id();
                  }

                  @ImportOptics({Customer.class})
                  interface Imports extends Broken {}
                  """));

      assertThat(compilation).succeededWithoutWarnings();
      assertThat(compilation).generatedSourceFile("com.myapp.CustomerLenses").isNotNull();
    }

    @Test
    @DisplayName("a mix-in compiled into a dependency is read as one in source is")
    void mixinFromADependencyIsRead(@TempDir Path tmp) throws IOException {
      Compilation upstream =
          javac()
              .compile(
                  ORDER,
                  app(
                      "Mixins",
                      IDENTIFIED
                          .replace("interface", "public interface")
                          .replace("Identified", "Mixins")));
      assertThat(upstream).succeeded();

      var compilation =
          javac()
              .withProcessors(new ImportOpticsProcessor())
              .withOptions("-Xlint:unchecked,rawtypes", "-Werror")
              .withClasspath(classpathWith(GeneratorTestHelper.classDirectory(upstream, tmp)))
              .compile(
                  app(
                      "OrderOpticsSpec",
                      """
                      @ImportOptics
                      interface OrderOpticsSpec extends OpticsSpec<Order>, Mixins<Order> {}
                      """));

      assertThat(compilation).succeededWithoutWarnings();
      assertGeneratedCodeContains(compilation, "com.myapp.OrderOptics", "source.withId(newValue)");
    }
  }

  @Nested
  @DisplayName("Reads of a dependency's mix-in only the optics it inherits")
  class ReadsOnlyWhatItInherits {

    /** A type each mix-in here names, and which the classpath of the spec lacks. */
    private static final JavaFileObject GONE =
        external("Gone", "public record Gone(long id) implements Shape {}\n");

    private static final JavaFileObject SHAPES =
        external(
            "Shape",
            """
            public interface Shape {
                record Dot(long id) implements Shape {}
            }
            """);

    /** Compiles a spec against mix-ins compiled with {@code Gone}, which is then taken away. */
    private static Compilation compileWithoutGone(Path tmp, String mixins, JavaFileObject spec)
        throws IOException {
      Compilation upstream = javac().compile(ORDER, CUSTOMER, GONE, SHAPES, app("Mixins", mixins));
      assertThat(upstream).succeeded();
      return javac()
          .withProcessors(new ImportOpticsProcessor())
          .withClasspath(
              classpathWith(
                  GeneratorTestHelper.classDirectoryWithout(upstream, tmp, "com.external.Gone")))
          .compile(spec);
    }

    @Test
    @DisplayName("one the spec, or a nearer mix-in, declares again may name a missing type")
    void aReplacedDeclarationIsNotRead(@TempDir Path tmp) throws IOException {
      var compilation =
          compileWithoutGone(
              tmp,
              """
              interface Dots<S> {
                  @InstanceOf(Gone.class)
                  Prism<S, Shape> dot();
              }

              interface NearerDots<S> extends Dots<S> {
                  @Override
                  @InstanceOf(Shape.Dot.class)
                  Prism<S, Shape> dot();
              }
              """,
              app(
                  "Specs",
                  """
                  @ImportOptics
                  interface OwnOpticsSpec extends OpticsSpec<Shape>, Dots<Shape> {
                      @Override
                      @InstanceOf(Shape.Dot.class)
                      Prism<Shape, Shape> dot();
                  }

                  @ImportOptics
                  interface NearerOpticsSpec extends OpticsSpec<Shape>, NearerDots<Shape> {}
                  """));

      assertThat(compilation).succeeded();
      assertGeneratedCodeContains(compilation, "com.myapp.OwnOptics", "instanceof Shape.Dot");
      assertGeneratedCodeContains(compilation, "com.myapp.NearerOptics", "instanceof Shape.Dot");
    }

    @Test
    @DisplayName("a method that is no optic, or an annotation of another library, may name one")
    void whatSaysNothingOfAnOpticIsNotRead(@TempDir Path tmp) throws IOException {
      var compilation =
          compileWithoutGone(
              tmp,
              """
              @interface Documented {
                  Class<?> as();
              }

              interface Identified<S> {
                  @Documented(as = Gone.class)
                  @Wither("withId")
                  Lens<S, Long> id();

                  Gone other(Gone gone);
              }
              """,
              app(
                  "OrderOpticsSpec",
                  """
                  @ImportOptics
                  interface OrderOpticsSpec extends OpticsSpec<Order>, Identified<Order> {}
                  """));

      assertThat(compilation).succeeded();
      assertGeneratedCodeContains(compilation, "com.myapp.OrderOptics", "Lens<Order, Long> id()");
    }

    @Test
    @DisplayName("an interface that is no spec may extend one naming a missing type")
    void anInterfaceThatIsNoSpecReadsNothing(@TempDir Path tmp) throws IOException {
      var compilation =
          compileWithoutGone(
              tmp,
              """
              interface Named<S> {
                  @Wither("withGone")
                  Lens<S, Gone> gone();
              }
              """,
              app(
                  "Imports",
                  """
                  @ImportOptics({Customer.class})
                  interface Imports extends Named<Order> {}

                  @ImportOptics
                  interface Idle extends Named<Order> {}
                  """));

      assertThat(compilation).succeeded();
      assertThat(compilation).generatedSourceFile("com.myapp.CustomerLenses").isNotNull();
      assertThat(compilation).hadWarningContaining("'Idle' lists no classes to import");
    }

    @Test
    @DisplayName("a missing class an annotation names is asked for, whatever stands for the optic")
    void aHintedClassIsAskedFor(@TempDir Path tmp) throws IOException {
      var spec =
          app(
              "ShapeOpticsSpec",
              """
              @ImportOptics
              interface ShapeOpticsSpec extends OpticsSpec<Shape>, Dots<Prism<Shape, Shape>> {}
              """);

      var compilation =
          compileWithoutGone(
              tmp,
              """
              interface Dots<O> {
                  @InstanceOf(Gone.class)
                  O dot();
              }
              """,
              spec);

      assertRefused(
          compilation,
          spec,
          "interface ShapeOpticsSpec",
          "'ShapeOpticsSpec' extends 'Dots', which names 'com.external.Gone', a type this compilation"
              + " cannot find.");
    }

    @Test
    @DisplayName("a missing type names the interface the spec extends to reach the mix-in")
    void aMissingTypeNamesTheClauseToRemove(@TempDir Path tmp) throws IOException {
      var spec =
          app(
              "OrderOpticsSpec",
              """
              @ImportOptics
              interface OrderOpticsSpec extends OpticsSpec<Order>, Between<Order> {}
              """);

      var compilation =
          compileWithoutGone(
              tmp,
              """
              interface Named<S> {
                  @Wither("withGone")
                  Lens<S, Gone> gone();
              }

              interface Between<S> extends Named<S> {}
              """,
              spec);

      assertRefused(
          compilation,
          spec,
          "interface OrderOpticsSpec",
          "@ImportOptics: 'OrderOpticsSpec' inherits through 'Between' from 'Named', which names"
              + " 'com.external.Gone', a type this compilation cannot find. A spec has the optics of"
              + " each interface it extends, and 'Named' is read from a class file, so the types it"
              + " names have to be on the compile classpath too. Add the dependency that has"
              + " 'com.external.Gone' to the compile classpath, or leave 'Between' off"
              + " 'OrderOpticsSpec'.");
    }

    @Test
    @DisplayName("a default optic naming a missing type is refused for its body")
    void aDefaultIsNotAskedForItsTypes(@TempDir Path tmp) throws IOException {
      var spec =
          app(
              "OrderOpticsSpec",
              """
              @ImportOptics
              interface OrderOpticsSpec extends OpticsSpec<Order>, Named<Order> {}
              """);

      var compilation =
          compileWithoutGone(
              tmp,
              """
              interface Named<S> {
                  default Lens<S, Gone> gone() { return null; }
              }
              """,
              spec);

      assertRefused(
          compilation,
          spec,
          "interface OrderOpticsSpec",
          "'OrderOpticsSpec' inherits the optic method 'gone' from 'Named', where it is a default"
              + " method.");
    }

    @Test
    @DisplayName("an optic with a namesake that takes an argument, or in an unrelated one, is read")
    void aNamesakeReplacesNothing(@TempDir Path tmp) throws IOException {
      var specs =
          app(
              "Specs",
              """
              @ImportOptics
              interface OverloadOpticsSpec extends OpticsSpec<Shape>, Dots<Shape> {
                  static String dot(String name) { return name; }
              }

              @ImportOptics
              interface UnrelatedOpticsSpec
                  extends OpticsSpec<Shape>, OtherDots<Shape>, Dots<Shape> {}
              """);

      var compilation =
          compileWithoutGone(
              tmp,
              """
              interface Dots<S> {
                  @InstanceOf(Gone.class)
                  Prism<S, Shape> dot();
              }

              interface OtherDots<S> {
                  @InstanceOf(Shape.Dot.class)
                  Prism<S, Shape> dot();
              }
              """,
              specs);

      assertThat(compilation).failed();
      assertThat(compilation)
          .hadErrorContaining("'OverloadOpticsSpec' extends 'Dots', which names");
      assertThat(compilation)
          .hadErrorContaining("'UnrelatedOpticsSpec' extends 'Dots', which names");
      assertThat(compilation).hadErrorCount(2);
    }
  }

  @Nested
  @DisplayName("Reaches OpticsSpec through an interface")
  class ReachesOpticsSpec {

    @Test
    @DisplayName("the source type is the one the clauses on the way bind")
    void sourceTypeIsReadThroughTheClauses() {
      var compilation =
          compile(
              ORDER,
              app(
                  "Specs",
                  """
                  interface OrderBase extends OpticsSpec<Order> {}

                  interface Base<S> extends OpticsSpec<S> {
                      @Wither("withId")
                      Lens<S, Long> id();
                  }

                  interface Deeper<T> extends Base<T> {}

                  interface Elements<E> extends OpticsSpec<List<E>> {
                      @TraverseWith("org.higherkindedj.optics.util.Traversals.forList()")
                      Traversal<List<E>, E> each();
                  }

                  @ImportOptics
                  interface DirectOpticsSpec extends java.io.Serializable, OrderBase {
                      @Wither("withId")
                      Lens<Order, Long> id();
                  }

                  @ImportOptics
                  interface GenericOpticsSpec extends Base<Order> {}

                  @ImportOptics
                  interface DeeperOpticsSpec extends Deeper<Order> {}

                  @ImportOptics
                  interface StringsOpticsSpec extends Elements<String> {}

                  @ImportOptics
                  interface ListOpticsSpec<T> extends Elements<T> {}
                  """));

      assertThat(compilation).succeededWithoutWarnings();
      for (String generated : List.of("Direct", "Generic", "Deeper")) {
        assertGeneratedCodeContains(
            compilation,
            "com.myapp." + generated + "Optics",
            "public static Lens<Order, Long> id()");
      }
      assertGeneratedCodeContains(
          compilation,
          "com.myapp.StringsOptics",
          "public static Traversal<List<String>, String> each()");
      assertGeneratedCodeContains(
          compilation, "com.myapp.ListOptics", "public static <T> Traversal<List<T>, T> each()");
    }

    @Test
    @DisplayName("a spec may extend a spec, and each generates a class of its own")
    void aSpecMayExtendASpec() {
      var compilation =
          compile(
              ORDER,
              app(
                  "Specs",
                  """
                  @ImportOptics
                  interface IdOpticsSpec extends OpticsSpec<Order> {
                      @Wither("withId")
                      Lens<Order, Long> id();
                  }

                  @ImportOptics
                  interface OrderOpticsSpec extends IdOpticsSpec {
                      @Wither("withTotal")
                      Lens<Order, BigDecimal> total();
                  }

                  @ImportOptics
                  interface BesideOpticsSpec extends OpticsSpec<Order>, IdOpticsSpec {}
                  """));

      assertThat(compilation).succeededWithoutWarnings();
      assertGeneratedCodeDoesNotContain(compilation, "com.myapp.IdOptics", "total()");
      for (String generated : List.of("Id", "Order", "Beside")) {
        assertGeneratedCodeContains(
            compilation, "com.myapp." + generated + "Optics", "Lens<Order, Long> id()");
      }
    }

    @Test
    @DisplayName("a class list beside it is refused, as it is beside a clause of its own")
    void classListIsRefused() {
      // The spec's optics would be generated and the listed class left out, or the reverse, and
      // neither is what the declaration says.
      var specs =
          app(
              "Specs",
              """
              interface OrderBase extends OpticsSpec<Order> {}

              @ImportOptics({Customer.class})
              interface OrderOpticsSpec extends OrderBase {}
              """);

      assertRefused(
          compile(ORDER, CUSTOMER, specs),
          specs,
          "Customer.class",
          "@ImportOptics: 'OrderOpticsSpec' extends OpticsSpec<Order> and also lists classes to import.");
    }

    @Test
    @DisplayName("a type variable reached through a mix-in is no source type")
    void typeVariableSourceIsRefused() {
      var specs =
          app(
              "Specs",
              """
              interface Base<S> extends OpticsSpec<S> {}

              @ImportOptics
              interface OpenOpticsSpec<T extends Order> extends Base<T> {}
              """);
      var arrays =
          app(
              "ArrayOpticsSpec",
              """
              interface Arrays<S> extends OpticsSpec<S[]> {}

              @ImportOptics
              interface ArrayOpticsSpec extends Arrays<Order> {}
              """);
      var compilation = compile(ORDER, specs);

      assertRefused(
          compilation,
          specs,
          "interface OpenOpticsSpec",
          "@ImportOptics: 'OpenOpticsSpec' inherits OpticsSpec<T>, which is a type variable.");
      assertThat(compilation)
          .hadErrorContaining(
              "It comes from 'OpenOpticsSpec<T> extends Base<T>' and 'Base<S> extends OpticsSpec<S>'. Name"
                  + " the type the optics are for there.");
      assertRefused(
          compile(ORDER, arrays),
          arrays,
          "interface ArrayOpticsSpec",
          "It comes from 'ArrayOpticsSpec extends Arrays<Order>' and 'Arrays<S> extends"
              + " OpticsSpec<S[]>'. Name the type the optics are for there.");
    }

    @Test
    @DisplayName("a raw source type is asked for where the clause that names it is")
    void rawSourceTypeIsRefused() {
      var specs =
          app(
              "Specs",
              """
              interface Base<S> extends OpticsSpec<S> {}

              @ImportOptics
              @SuppressWarnings("rawtypes")
              interface RawListOpticsSpec extends Base<List> {}

              @SuppressWarnings("rawtypes")
              interface Lists extends Base<List> {}

              @ImportOptics
              interface ListsOpticsSpec extends Lists {}

              @SuppressWarnings("rawtypes")
              interface Fixed<T> extends OpticsSpec<List> {}

              @ImportOptics
              @SuppressWarnings("rawtypes")
              interface FixedOpticsSpec extends Fixed<java.util.Set> {}
              """);

      var compilation = compile(ORDER, specs);

      assertThat(compilation).failed();
      assertThat(compilation)
          .hadErrorContaining(
              "@ImportOptics: 'RawListOpticsSpec' inherits OpticsSpec<List>, which names the raw type"
                  + " 'List'.")
          .inFile(specs)
          .onLineContaining("interface RawListOpticsSpec");
      assertThat(compilation)
          .hadErrorContaining(
              "It comes from 'RawListOpticsSpec extends Base<List>' and 'Base<S> extends"
                  + " OpticsSpec<S>'. Name 'List's type arguments there;");
      assertThat(compilation)
          .hadErrorContaining(
              "It comes from 'Lists extends Base<List>' and 'Base<S> extends OpticsSpec<S>'.")
          .inFile(specs)
          .onLineContaining("interface ListsOpticsSpec");
      assertThat(compilation)
          .hadErrorContaining(
              "It comes from 'FixedOpticsSpec extends Fixed<Set>' and 'Fixed<T> extends"
                  + " OpticsSpec<List>'. Name 'List's type arguments there;")
          .inFile(specs)
          .onLineContaining("interface FixedOpticsSpec");
      assertThat(compilation).hadErrorCount(3);
    }
  }

  @Nested
  @DisplayName("Reads one declaration of each optic")
  class OneDeclaration {

    @Test
    @DisplayName("one the spec declares itself replaces the one it inherits")
    void ownDeclarationReplacesTheInherited() {
      // The mix-in's strategy could not serve Order: it has no withKey.
      var compilation =
          compile(
              ORDER,
              app(
                  "Specs",
                  """
                  interface Keyed<S> {
                      @Wither("withKey")
                      Lens<S, Long> id();
                  }

                  interface Fallback<S> {
                      default Lens<S, Long> id() { return null; }
                  }

                  @ImportOptics
                  interface OrderOpticsSpec extends OpticsSpec<Order>, Keyed<Order> {
                      @Override
                      @Wither("withId")
                      Lens<Order, Long> id();
                  }

                  @ImportOptics
                  interface OverDefaultOpticsSpec extends OpticsSpec<Order>, Fallback<Order> {
                      @Override
                      @Wither("withId")
                      Lens<Order, Long> id();
                  }
                  """));

      assertThat(compilation).succeededWithoutWarnings();
      assertGeneratedCodeContains(compilation, "com.myapp.OrderOptics", "source.withId(newValue)");
      assertGeneratedCodeContains(
          compilation, "com.myapp.OverDefaultOptics", "source.withId(newValue)");
    }

    @ParameterizedTest(name = "extends {0}")
    @ValueSource(
        strings = {
          "Aaa<Order>, Mmm<Order>",
          "Mmm<Order>, Aaa<Order>",
          "Zzz<Order>, Mmm<Order>",
          "Mmm<Order>, Zzz<Order>"
        })
    @DisplayName("a mix-in's override hides the declaration it overrides, in either order")
    void aMixinsOverrideHidesItsParents(String clauses) {
      // javac lists supertypes of one rank by name, so the overridden one is named both sides.
      var compilation =
          compile(
              ORDER,
              app(
                  "Specs",
                  """
                  interface Aaa<S> {
                      @Wither("withKey")
                      Lens<S, Long> id();
                  }

                  interface Zzz<S> {
                      @Wither("withKey")
                      Lens<S, Long> id();
                  }

                  interface Mmm<S> extends Aaa<S>, Zzz<S> {
                      @Override
                      @Wither("withId")
                      Lens<S, Long> id();
                  }

                  @ImportOptics
                  interface OrderOpticsSpec extends OpticsSpec<Order>, CLAUSES {}
                  """
                      .replace("CLAUSES", clauses)));

      assertThat(compilation).succeededWithoutWarnings();
      assertGeneratedCodeContains(compilation, "com.myapp.OrderOptics", "source.withId(newValue)");
    }

    @Test
    @DisplayName("two mix-ins that declare it alike declare it once")
    void agreeingDeclarationsAreOne() throws IOException {
      // A default written out is the default, and an annotation that is no hint does not count.
      var compilation =
          compile(
              ORDER,
              app(
                  "Specs",
                  IDENTIFIED
                      + """

                      interface Keyed<S, K> {
                          @SuppressWarnings("unused")
                          @Wither(value = "withId", getter = "")
                          Lens<S, K> id();

                          @Wither("withTotal")
                          Lens<S, BigDecimal> total();
                      }

                      @ImportOptics
                      interface OrderOpticsSpec
                          extends OpticsSpec<Order>, Identified<Order>, Keyed<Order, Long> {}
                      """));

      assertThat(compilation).succeededWithoutWarnings();
      String order = generated(compilation, "OrderOptics");
      assertThat(order).containsOnlyOnce("> id()");
      assertThat(order.indexOf("> id()")).isLessThan(order.indexOf("> total()"));
    }

    @Test
    @DisplayName("two mix-ins that annotate it differently are refused, with one fix for both")
    void conflictingHintsAreRefused() {
      var specs =
          app(
              "Specs",
              IDENTIFIED
                  + """

                  interface Rebuilt<S> {
                      @ViaConstructor(parameterOrder = {"id", "total"})
                      Lens<S, Long> id();
                  }

                  @ImportOptics
                  interface OrderOpticsSpec extends OpticsSpec<Order>, Identified<Order>, Rebuilt<Order> {}
                  """);

      assertRefused(
          compile(ORDER, specs),
          specs,
          "interface OrderOpticsSpec",
          "@ImportOptics: 'OrderOpticsSpec' inherits the optic method 'id' from 'Identified' and"
              + " 'Rebuilt', which declare it differently. The generated class has one 'id()', and"
              + " nothing says which declaration it follows. Declarations of one optic agree where"
              + " their types, annotations such as @Nullable on the focus included, and their copy"
              + " strategy or hint annotations are the same. Declare"
              + " 'Lens<Order, Long> id()' on 'OrderOpticsSpec' itself, annotated as it should be"
              + " generated, which replaces them, or make the declarations the same.");
    }

    @Test
    @DisplayName("two mix-ins that set one annotation differently are refused, for each optic")
    void conflictingHintValuesAreRefused() {
      var specs =
          app(
              "Specs",
              """
              interface First<S> {
                  @Wither("withId")
                  Lens<S, Long> id();

                  @Wither("withTotal")
                  Lens<S, BigDecimal> total();
              }

              interface Second<S> {
                  @Wither("withKey")
                  Lens<S, Long> id();

                  @Wither(value = "withTotal", getter = "sum")
                  Lens<S, BigDecimal> total();
              }

              @ImportOptics
              interface OrderOpticsSpec extends OpticsSpec<Order>, First<Order>, Second<Order> {}
              """);

      var compilation = compile(ORDER, specs);

      assertThat(compilation).failed();
      assertThat(compilation).hadErrorContaining("the optic method 'id' from 'First' and 'Second'");
      assertThat(compilation)
          .hadErrorContaining("the optic method 'total' from 'First' and 'Second'");
      assertThat(compilation).hadErrorCount(2);
    }

    @Test
    @DisplayName("an annotation on the optic's own type, which is not generated, is no difference")
    void anAnnotationOnTheOpticIsNoDifference() {
      var compilation =
          compile(
              ORDER,
              app(
                  "Specs",
                  IDENTIFIED
                      + """

                      interface Certain<S> {
                          @Wither("withId")
                          @org.jspecify.annotations.NonNull Lens<S, Long> id();
                      }

                      @ImportOptics
                      interface OrderOpticsSpec
                          extends OpticsSpec<Order>, Identified<Order>, Certain<Order> {}
                      """));

      assertThat(compilation).succeededWithoutWarnings();
      assertGeneratedCodeContains(compilation, "com.myapp.OrderOptics", "Lens<Order, Long> id()");
    }

    @Test
    @DisplayName("two mix-ins whose optics one declaration can override are told of that one")
    void aNarrowerTypeIsTheOneToDeclare() {
      var specs =
          app(
              "Specs",
              """
              interface Wide<S> {
                  @Wither("withId")
                  Lens<S, ? extends Number> id();
              }
              """
                  + IDENTIFIED
                  + """

                  @ImportOptics
                  interface OrderOpticsSpec extends OpticsSpec<Order>, Wide<Order>, Identified<Order> {}
                  """);

      assertRefused(
          compile(ORDER, specs),
          specs,
          "interface OrderOpticsSpec",
          "Declare 'Lens<Order, Long> id()' on 'OrderOpticsSpec' itself, annotated as it should be"
              + " generated, which replaces them");
    }

    @Test
    @DisplayName("two mix-ins that differ only in a @Nullable focus are refused")
    void conflictingNullnessIsRefused() {
      var specs =
          app(
              "Specs",
              IDENTIFIED
                  + """

                  interface MaybeIdentified<S> {
                      @Wither("withId")
                      Lens<S, @org.jspecify.annotations.Nullable Long> id();
                  }

                  @ImportOptics
                  interface OrderOpticsSpec
                      extends OpticsSpec<Order>, Identified<Order>, MaybeIdentified<Order> {}
                  """);

      assertRefused(
          compile(ORDER, specs),
          specs,
          "interface OrderOpticsSpec",
          "'OrderOpticsSpec' inherits the optic method 'id' from 'Identified' and 'MaybeIdentified',"
              + " which declare it differently. The generated class has one 'id()', and nothing says"
              + " which declaration it follows. Declarations of one optic agree where their types,"
              + " annotations such as @Nullable on the focus included, and their copy strategy or"
              + " hint annotations are the same.");
    }

    @Test
    @DisplayName("two mix-ins whose optics differ in type are told to name them apart")
    void conflictingTypesAreRefused() {
      // javac refuses the interface too, for return types no one method could have.
      var specs =
          app(
              "Specs",
              IDENTIFIED
                  + """

                  interface TextIdentified<S> {
                      @Wither("withId")
                      Lens<S, String> id();
                  }

                  @ImportOptics
                  interface OrderOpticsSpec
                      extends OpticsSpec<Order>, Identified<Order>, TextIdentified<Order> {}
                  """);

      var compilation = compile(ORDER, specs);

      assertThat(compilation).failed();
      assertThat(compilation)
          .hadErrorContaining(
              "Give each optic a name of its own: no one method returns both 'Lens<Order, Long>' and"
                  + " 'Lens<Order, String>'.")
          .inFile(specs)
          .onLineContaining("interface OrderOpticsSpec");
    }

    @Test
    @DisplayName("two types of one simple name are told apart by their packages")
    void conflictingTypesOfOneNameAreWrittenInFull() {
      var specs =
          app(
              "Specs",
              """
              interface First<S> {
                  @Wither("withDay")
                  Lens<S, java.util.Date> day();
              }

              interface Second<S> {
                  @Wither("withDay")
                  Lens<S, java.sql.Date> day();
              }

              @ImportOptics
              interface OrderOpticsSpec extends OpticsSpec<Order>, First<Order>, Second<Order> {}
              """);

      assertThat(compile(ORDER, specs))
          .hadErrorContaining(
              "no one method returns both"
                  + " 'org.higherkindedj.optics.Lens<com.external.Order, java.util.Date>' and"
                  + " 'org.higherkindedj.optics.Lens<com.external.Order, java.sql.Date>'.");
    }

    @Test
    @DisplayName("two mix-ins of one simple name are told apart by what holds them")
    void conflictingMixinsOfOneNameAreWrittenInFull() {
      var specs =
          app(
              "Specs",
              IDENTIFIED
                  + """

                  interface Other {
                      interface Identified<S> {
                          @Wither("withKey")
                          Lens<S, Long> id();
                      }
                  }

                  @ImportOptics
                  interface OrderOpticsSpec
                      extends OpticsSpec<Order>, Identified<Order>, Other.Identified<Order> {}
                  """);

      assertThat(compile(ORDER, specs))
          .hadErrorContaining(
              "from 'com.myapp.Identified' and 'com.myapp.Other.Identified', which declare it"
                  + " differently.");
    }
  }

  @Nested
  @DisplayName("Says at the spec what is wrong with an optic it inherits")
  class RefusedAtTheSpec {

    /** What is said of {@code id()} from a mix-in whose wither {@code Memo} does not have. */
    private static final String NO_WITHER =
        "@ImportOptics: 'MemoOpticsSpec' inherits the optic method 'id' from 'Identified'. @Wither";

    private static final JavaFileObject MEMO = external("Memo", "public record Memo(long id) {}\n");

    private static final JavaFileObject IDENTIFIED_MIXIN =
        app("Identified", "public " + IDENTIFIED);

    private static final JavaFileObject MEMO_SPEC =
        app(
            "MemoOpticsSpec",
            """
            @ImportOptics
            interface MemoOpticsSpec extends OpticsSpec<Memo>, Identified<Memo> {}
            """);

    @Test
    @DisplayName("a wither the source type lacks, for a mix-in in source")
    void missingWitherOfASourceMixin() {
      var compilation = compile(MEMO, IDENTIFIED_MIXIN, MEMO_SPEC);

      assertRefused(compilation, MEMO_SPEC, "interface MemoOpticsSpec", NO_WITHER);
      assertThat(compilation)
          .hadErrorContaining(
              "Where another annotation suits it, declare 'Lens<Memo, Long> id()' on"
                  + " 'MemoOpticsSpec' with that one, which replaces the one it inherits.");
    }

    @Test
    @DisplayName("a wither the source type lacks, for a mix-in in a dependency, in the same words")
    void missingWitherOfADependencysMixin(@TempDir Path tmp) throws IOException {
      // The mix-in's method has no file to report at, so an error there would have no position.
      Compilation upstream = javac().compile(MEMO, IDENTIFIED_MIXIN);
      assertThat(upstream).succeeded();

      var compilation =
          javac()
              .withProcessors(new ImportOpticsProcessor())
              .withClasspath(classpathWith(GeneratorTestHelper.classDirectory(upstream, tmp)))
              .compile(MEMO_SPEC);

      assertRefused(compilation, MEMO_SPEC, "interface MemoOpticsSpec", NO_WITHER);
      assertThat(compilation.errors().getFirst().getMessage(null))
          .isEqualTo(
              compile(MEMO, IDENTIFIED_MIXIN, MEMO_SPEC).errors().getFirst().getMessage(null));
    }

    @Test
    @DisplayName("a type a dependency's mix-in names that the classpath lacks")
    void missingFocusOfADependencysMixin(@TempDir Path tmp) throws IOException {
      // javac reports nothing for a type only a class file names, so nothing else would say why the
      // spec generated nothing.
      Compilation upstream =
          javac()
              .compile(
                  external("Gone", "public record Gone() {}\n"),
                  external(
                      "Kept",
                      """
                      public record Kept(Gone gone) {
                          public Kept withGone(Gone gone) { return new Kept(gone); }
                      }
                      """),
                  app(
                      "Mixin",
                      """
                      public interface Mixin<S> {
                          @Wither("withGone")
                          Lens<S, Gone> gone();
                      }
                      """));
      assertThat(upstream).succeeded();
      var spec =
          app(
              "KeptOpticsSpec",
              """
              @ImportOptics
              interface KeptOpticsSpec extends OpticsSpec<Kept>, Mixin<Kept> {}
              """);

      var compilation =
          javac()
              .withProcessors(new ImportOpticsProcessor())
              .withClasspath(
                  classpathWith(
                      GeneratorTestHelper.classDirectoryWithout(
                          upstream, tmp, "com.external.Gone")))
              .compile(spec);

      assertRefused(
          compilation,
          spec,
          "interface KeptOpticsSpec",
          "@ImportOptics: 'KeptOpticsSpec' extends 'Mixin', which names 'com.external.Gone', a type"
              + " this compilation cannot find. A spec has the optics of each interface it extends,"
              + " and 'Mixin' is read from a class file, so the types it names have to be on the"
              + " compile classpath too. Add the dependency that has 'com.external.Gone' to the"
              + " compile classpath, or leave 'Mixin' off 'KeptOpticsSpec'.");
    }

    @Test
    @DisplayName("a missing annotation, with the processor's tag written once")
    void missingAnnotation() {
      var specs =
          app(
              "Specs",
              """
              interface Bare<S> {
                  Lens<S, Long> id();
              }

              @ImportOptics
              interface OrderOpticsSpec extends OpticsSpec<Order>, Bare<Order> {}
              """);

      assertRefused(
          compile(ORDER, specs),
          specs,
          "interface OrderOpticsSpec",
          "@ImportOptics: 'OrderOpticsSpec' inherits the optic method 'id' from 'Bare'. Lens method 'id'"
              + " carries no copy strategy annotation.");
    }

    @Test
    @DisplayName("a refusal written without a full stop ends its sentence before the next")
    void anUnendedRefusalIsEnded() {
      var specs =
          app(
              "Specs",
              """
              interface Bare<S, A> {
                  Prism<S, A> each();
              }

              @ImportOptics
              interface OrderOpticsSpec extends OpticsSpec<Order>, Bare<Order, Order> {}
              """);

      assertRefused(
          compile(ORDER, specs),
          specs,
          "interface OrderOpticsSpec",
          "requires a prism hint annotation: @InstanceOf or @MatchWhen. Where another");
    }

    @Test
    @DisplayName("a class an annotation names that is no variant of this spec's source type")
    void aHintForAnotherSource() {
      var specs =
          app(
              "Specs",
              """
              interface Orders<S> {
                  @InstanceOf(Order.class)
                  Prism<S, Order> order();
              }

              @ImportOptics
              interface CustomerOpticsSpec extends OpticsSpec<Customer>, Orders<Customer> {}
              """);

      assertRefused(
          compile(ORDER, CUSTOMER, specs),
          specs,
          "interface CustomerOpticsSpec",
          "@ImportOptics: 'CustomerOpticsSpec' inherits the optic method 'order' from 'Orders'."
              + " @InstanceOf target 'com.external.Order' is not a subtype of source type"
              + " 'com.external.Customer'.");
    }

    @Test
    @DisplayName("a default method, whose body cannot be read")
    void inheritedDefault() {
      var specs =
          app(
              "Specs",
              """
              interface Composed {
                  default Lens<Order, Long> id() { return null; }
              }

              @ImportOptics
              interface OrderOpticsSpec extends OpticsSpec<Order>, Composed {}
              """);

      assertRefused(
          compile(ORDER, specs),
          specs,
          "interface OrderOpticsSpec",
          "@ImportOptics: 'OrderOpticsSpec' inherits the optic method 'id' from 'Composed', where it is a"
              + " default method. A method body cannot be read during annotation processing, so"
              + " 'id' would be missing from the generated class. Declare 'Lens<Order, Long> id()'"
              + " on 'OrderOpticsSpec' itself as an abstract method carrying a copy strategy or hint"
              + " annotation, or move the default out of 'Composed' into a static method that calls"
              + " the generated statics.");
    }

    @Test
    @DisplayName("an annotation that says a method is an optic, where the method is none")
    void aHintOnNoOptic() {
      var specs =
          app(
              "Specs",
              """
              interface HasId<L> {
                  @Wither("withId")
                  L id();
              }

              interface Settable<S> {
                  @Wither("withId")
                  Setter<S, Long> id();
              }

              interface Keyed<S> {
                  @Wither("withId")
                  Lens<S, Long> at(String key);
              }

              interface Typed<S> {
                  @Wither("withId")
                  <T> Lens<S, T> any();
              }

              @ImportOptics
              interface PlainOpticsSpec extends OpticsSpec<Order>, HasId<Long> {}

              @ImportOptics
              @SuppressWarnings("rawtypes")
              interface RawOpticsSpec extends OpticsSpec<Order>, HasId {}

              @ImportOptics
              interface SetterOpticsSpec extends OpticsSpec<Order>, Settable<Order> {}

              @ImportOptics
              interface KeyedOpticsSpec extends OpticsSpec<Order>, Keyed<Order> {}

              @ImportOptics
              interface TypedOpticsSpec extends OpticsSpec<Order>, Typed<Order> {}

              interface TwiceHinted<S> {
                  @Wither("withId")
                  @InstanceOf(Order.class)
                  Setter<S, Long> id();
              }

              @ImportOptics
              interface TwiceOpticsSpec extends OpticsSpec<Order>, TwiceHinted<Order> {}

              @ImportOptics
              interface LensOpticsSpec extends OpticsSpec<Order>, HasId<Lens<Order, Long>> {}
              """);

      var compilation = compile(ORDER, specs);

      assertThat(compilation).failed();
      assertThat(compilation)
          .hadErrorContaining(
              "@ImportOptics: 'PlainOpticsSpec' inherits the optic method 'id' from 'HasId', which"
                  + " is no optic though it carries @Wither. An optic method returns a Lens, Prism,"
                  + " Traversal, Affine, Iso, Getter or Fold, and has no parameters or type"
                  + " parameters of its own. This one returns 'Long'. Its return type comes from"
                  + " 'PlainOpticsSpec extends HasId<Long>'. Name an optic there, or remove @Wither"
                  + " from the method.")
          .inFile(specs)
          .onLineContaining("interface PlainOpticsSpec");
      assertThat(compilation).hadErrorContaining("'RawOpticsSpec' extends 'HasId' raw.");
      assertThat(compilation)
          .hadErrorContaining(
              "This one returns 'Setter<Order, Long>'. Name an optic in 'Settable', or remove @Wither"
                  + " from the method.");
      assertThat(compilation)
          .hadErrorContaining("'KeyedOpticsSpec' inherits the optic method 'at' from 'Keyed'");
      assertThat(compilation)
          .hadErrorContaining(
              "This one has some. Remove them in 'Keyed', or remove @Wither from the method.");
      assertThat(compilation)
          .hadErrorContaining("'TypedOpticsSpec' inherits the optic method 'any' from 'Typed'");
      assertThat(compilation)
          .hadErrorContaining(
              "This one has some. Remove them in 'Typed', or remove @Wither from the method.");
      assertThat(compilation)
          .hadErrorContaining("which is no optic though it carries @Wither and @InstanceOf.");
      assertThat(compilation).hadErrorCount(6);
    }

    @Test
    @DisplayName("a type the generated class cannot reach, naming the mix-in it comes from")
    void anUnreachableType() {
      var spec =
          app(
              "Specs",
              """
              interface Keyed<S, K> {
                  @Wither("withKey")
                  Lens<S, K> key();
              }

              record Key(long id) {}
              """);
      var elsewhere =
          app(
              "Elsewhere",
              """
              public interface Elsewhere {
                  record Holder(Key key) {
                      public Holder withKey(Key key) { return new Holder(key); }
                  }

                  @ImportOptics(targetPackage = "com.other")
                  interface HolderOpticsSpec extends OpticsSpec<Holder>, Keyed<Holder, Key> {}
              }
              """);
      var open =
          JavaFileObjects.forSourceString(
              "com.open.Open",
              """
              package com.open;

              import org.higherkindedj.optics.Prism;
              import org.higherkindedj.optics.annotations.ImportOptics;
              import org.higherkindedj.optics.annotations.InstanceOf;
              import org.higherkindedj.optics.annotations.OpticsSpec;

              public interface Open {
                  interface Figure {}

                  interface Figures<S> {
                      @InstanceOf(Hidden.class)
                      Prism<S, Figure> hidden();
                  }

                  @ImportOptics(targetPackage = "com.other")
                  interface OwnOpticsSpec extends OpticsSpec<Figure> {
                      @InstanceOf(Hidden.class)
                      Prism<Figure, Figure> own();
                  }
              }

              record Hidden(long id) implements Open.Figure {}
              """);
      var figures =
          app(
              "FigureOpticsSpec",
              """
              @ImportOptics
              interface FigureOpticsSpec
                  extends OpticsSpec<com.open.Open.Figure>,
                      com.open.Open.Figures<com.open.Open.Figure> {}
              """);

      var compilation = compile(ORDER, spec, elsewhere, open, figures);

      assertThat(compilation).failed();
      assertThat(compilation)
          .hadErrorContaining(
              "optic 'key', inherited from 'Keyed', names 'Key', which cannot be reached from"
                  + " 'com.other'.")
          .inFile(elsewhere)
          .onLineContaining("interface HolderOpticsSpec");
      assertThat(compilation)
          .hadErrorContaining(
              "optic 'hidden', inherited from 'Figures', names 'Hidden', which cannot be reached from"
                  + " 'com.myapp'.")
          .inFile(figures)
          .onLineContaining("interface FigureOpticsSpec");
      assertThat(compilation)
          .hadErrorContaining(
              "optic 'own' names 'Hidden', which cannot be reached from 'com.other'.")
          .inFile(open)
          .onLineContaining("interface OwnOpticsSpec");
      assertThat(compilation).hadErrorCount(3);
    }

    @Test
    @DisplayName("a mix-in extended for another source type")
    void anotherSourceThroughAGenericMixin() {
      var specs =
          app(
              "Specs",
              IDENTIFIED
                  + """

                  @ImportOptics
                  interface OrderOpticsSpec extends OpticsSpec<Order>, Identified<Customer> {}
                  """);

      assertRefused(
          compile(ORDER, CUSTOMER, specs),
          specs,
          "interface OrderOpticsSpec",
          "@ImportOptics: 'OrderOpticsSpec' inherits the optic method 'id' from 'Identified' for"
              + " 'Customer', not for its source type 'Order'. Every optic a spec generates is over"
              + " the source type its OpticsSpec<S> names, so this one would read a value it was not"
              + " declared for. Its type arguments come from 'OrderOpticsSpec extends"
              + " Identified<Customer>'. Make its source type 'Order' there, or leave 'Identified'"
              + " off 'OrderOpticsSpec'.");
    }

    @Test
    @DisplayName("a mix-in written for one other source type")
    void anotherSourceThroughAFixedMixin() {
      var specs =
          app(
              "Specs",
              """
              interface CustomerId {
                  @Wither("withId")
                  Lens<Customer, Long> id();
              }

              @ImportOptics
              interface OrderOpticsSpec extends OpticsSpec<Order>, CustomerId {}
              """);

      assertRefused(
          compile(ORDER, CUSTOMER, specs),
          specs,
          "interface OrderOpticsSpec",
          "Give 'CustomerId' a type parameter for the source type, name it in each of its optics,"
              + " and extend it for 'Order', or leave 'CustomerId' off 'OrderOpticsSpec'.");
    }

    @Test
    @DisplayName("another source type reached through an interface, naming what would change it")
    void anotherSourceThroughAnInterfaceBetween() {
      var specs =
          app(
              "Specs",
              IDENTIFIED
                  + """

                  interface Customers extends Identified<Customer> {}

                  interface MoreCustomers extends Customers {}

                  interface Passing<S> extends Identified<S> {}

                  interface Focused<A> {
                      @Wither("withId")
                      Lens<Customer, A> first();

                      @Wither("withId")
                      Lens<Customer, A> second();
                  }

                  interface Any<S> {
                      @Wither("withId")
                      Lens<? extends S, Long> id();
                  }

                  interface HasId<L> {
                      @Wither("withId")
                      L id();
                  }

                  @ImportOptics
                  interface BetweenOpticsSpec extends OpticsSpec<Order>, Customers {}

                  @ImportOptics
                  interface BeyondOpticsSpec extends OpticsSpec<Order>, MoreCustomers {}

                  @ImportOptics
                  interface PassingOpticsSpec extends OpticsSpec<Order>, Passing<Customer> {}

                  @ImportOptics
                  interface TwoWaysOpticsSpec
                      extends OpticsSpec<Order>, Passing<Customer>, Customers {}

                  @ImportOptics
                  interface FocusedOpticsSpec extends OpticsSpec<Order>, Focused<Long> {}

                  @ImportOptics
                  interface AnyOpticsSpec extends OpticsSpec<Order>, Any<Order> {}

                  @ImportOptics
                  interface WholeOpticsSpec extends OpticsSpec<Order>, HasId<Lens<Customer, Long>> {}
                  """);

      var compilation = compile(ORDER, CUSTOMER, specs);

      assertThat(compilation).failed();
      assertThat(compilation)
          .hadErrorContaining(
              "Its type arguments come from 'Customers extends Identified<Customer>'. Make its"
                  + " source type 'Order' there, or leave 'Customers' off 'BetweenOpticsSpec'.");
      assertThat(compilation)
          .hadErrorContaining(
              "Its type arguments come from 'Customers extends Identified<Customer>'. Make its"
                  + " source type 'Order' there, or leave 'MoreCustomers' off 'BeyondOpticsSpec'.");
      assertThat(compilation)
          .hadErrorContaining(
              "Its type arguments come from 'PassingOpticsSpec extends Passing<Customer>' and"
                  + " 'Passing<S> extends Identified<S>'.");
      // Leaving off one of two interfaces that bring the optic in would leave it inherited.
      assertThat(compilation)
          .hadErrorContaining(
              "Its type arguments come from 'TwoWaysOpticsSpec extends Passing<Customer>', 'Passing<S>"
                  + " extends Identified<S>' and 'Customers extends Identified<Customer>'. Make its"
                  + " source type 'Order' there, or leave 'Passing' and 'Customers' off"
                  + " 'TwoWaysOpticsSpec'.");
      // No type argument changes a source type the mix-in fixes, or a wildcard into a type.
      assertThat(compilation)
          .hadErrorContaining("the optic method 'first' from 'Focused' for 'Customer'");
      assertThat(compilation)
          .hadErrorContaining("the optic method 'second' from 'Focused' for 'Customer'");
      assertThat(compilation)
          .hadErrorContaining("Give 'Focused' a type parameter for the source type");
      assertThat(compilation).hadErrorContaining("Give 'Any' a type parameter for the source type");
      assertThat(compilation)
          .hadErrorContaining("come from 'WholeOpticsSpec extends HasId<Lens<Customer, Long>>'.");
      assertThat(compilation).hadErrorCount(8);
    }

    @ParameterizedTest
    @DisplayName(
        "another source type quotes the clauses, whichever is wrong and whatever they name")
    @CsvSource(
        delimiter = '|',
        quoteCharacter = '"',
        textBlock =
            """
            OpticsSpec<Order>, CustomerId<Long> | 'SubjectOpticsSpec extends CustomerId<Long>' and 'CustomerId<A> extends HasId<Lens<Customer, A>>'. Make its source type 'Order' there, or leave 'CustomerId' off
            OpticsSpec<Order>, Lists<Order> | 'SubjectOpticsSpec extends Lists<Order>' and 'Lists<S> extends Identified<List<S>>'.
            OpticsSpec<Order>, CustomerId<Long>, Strings | 'CustomerId<A> extends HasId<Lens<Customer, A>>' and 'Strings extends HasId<String>'.
            OpticsSpec<Order>, CustomerId<Long>, Longs | 'CustomerId<A> extends HasId<Lens<Customer, A>>' and 'Longs extends HasId<long[]>'.
            OpticsSpec<Order>, CustomerId<Long>, RawLens | 'CustomerId<A> extends HasId<Lens<Customer, A>>' and 'RawLens extends HasId<Lens>'.
            OpticsSpec<List<Order>>, Wrapped<Customer> | 'SubjectOpticsSpec extends Wrapped<Customer>'. Make its source type 'List<Order>' there,
            # No argument for Wrapped makes a List an Order, and Fixed has none to change.
            OpticsSpec<Order>, Wrapped<Order> | Give 'Wrapped' a type parameter for the source type
            OpticsSpec<List<Order>>, Fixed | Give 'Fixed' a type parameter for the source type
            # Leaving off the interface that makes it a spec is no way out.
            OrderBase | 'OrderBase extends Identified<Customer>'. Make its source type 'Order' there.
            OrderBase, Comparable<Order> | 'OrderBase extends Identified<Customer>'. Make its source type 'Order' there.
            Base<Order>, Identified<Customer> | there, or leave 'Identified' off 'SubjectOpticsSpec'.
            """)
    void anotherSourceQuotesTheClauses(String clauses, String fix) {
      var specs =
          app(
              "Specs",
              IDENTIFIED
                  + """

                  interface HasId<L> {
                      @Wither("withId")
                      L id();
                  }

                  interface CustomerId<A> extends HasId<Lens<Customer, A>> {}

                  interface Strings extends HasId<String> {}

                  interface Longs extends HasId<long[]> {}

                  @SuppressWarnings("rawtypes")
                  interface RawLens extends HasId<Lens> {}

                  interface Lists<S> extends Identified<List<S>> {}

                  interface Wrapped<S> {
                      @Wither("withId")
                      Lens<List<S>, Long> id();
                  }

                  interface Fixed {
                      @Wither("withId")
                      Lens<List<Customer>, Long> id();
                  }

                  interface Base<S> extends OpticsSpec<S> {}

                  interface OrderBase extends OpticsSpec<Order>, Identified<Customer> {}

                  @ImportOptics
                  interface SubjectOpticsSpec extends %s {}
                  """
                      .formatted(clauses));

      assertRefused(compile(ORDER, CUSTOMER, specs), specs, "interface SubjectOpticsSpec", fix);
    }

    @Test
    @DisplayName("two interfaces of one simple name to leave off, written in full")
    void interfacesOfOneNameToLeaveOff() {
      var specs =
          app(
              "Specs",
              IDENTIFIED
                  + """

                  interface Other {
                      interface Identified<S> extends com.myapp.Identified<S> {}
                  }

                  @ImportOptics
                  interface OrderOpticsSpec
                      extends OpticsSpec<Order>, Identified<Customer>, Other.Identified<Customer> {}
                  """);

      assertRefused(
          compile(ORDER, CUSTOMER, specs),
          specs,
          "interface OrderOpticsSpec",
          "Make its source type 'Order' there, or leave 'com.myapp.Identified' and"
              + " 'com.myapp.Other.Identified' off 'OrderOpticsSpec'.");
    }

    @Test
    @DisplayName("another source type of the same simple name, written in full")
    void anotherSourceOfTheSameName() {
      var elsewhere =
          JavaFileObjects.forSourceString(
              "com.elsewhere.Order", "package com.elsewhere;\n\npublic record Order(long id) {}\n");
      var specs =
          app(
              "Specs",
              IDENTIFIED
                  + """

                  @ImportOptics
                  interface OrderOpticsSpec
                      extends OpticsSpec<Order>, Identified<com.elsewhere.Order> {}
                  """);

      assertRefused(
          compile(ORDER, elsewhere, specs),
          specs,
          "interface OrderOpticsSpec",
          "for 'com.elsewhere.Order', not for its source type 'com.external.Order'.");
    }

    @Test
    @DisplayName("a raw clause that erases the source type or an optic, wherever it is written")
    void rawClauses() {
      var specs =
          app(
              "Specs",
              IDENTIFIED
                  + """

                  interface Base<S> extends OpticsSpec<S> {}

                  @SuppressWarnings("rawtypes")
                  interface RawMid extends Identified {}

                  interface Beyond<S> extends Identified<S> {}

                  @ImportOptics
                  @SuppressWarnings("rawtypes")
                  interface RawBaseOpticsSpec extends Base {}

                  @ImportOptics
                  @SuppressWarnings("rawtypes")
                  interface RawMixinOpticsSpec extends OpticsSpec<Order>, Identified {}

                  @ImportOptics
                  interface RawMidOpticsSpec extends OpticsSpec<Order>, RawMid {}

                  @ImportOptics
                  @SuppressWarnings("rawtypes")
                  interface RawBeyondOpticsSpec extends OpticsSpec<Order>, Beyond {}

                  @SuppressWarnings("rawtypes")
                  interface RawTwice<S> extends Identified {}

                  @ImportOptics
                  @SuppressWarnings("rawtypes")
                  interface RawTwiceOpticsSpec extends OpticsSpec<Order>, RawTwice {}

                  interface BeyondRaw extends RawMid {}

                  @ImportOptics
                  interface RawBesideOpticsSpec
                      extends OpticsSpec<Order>, Identified<Order>, BeyondRaw {}

                  interface TwoOptics<S> extends Identified<S> {
                      @Wither("withTotal")
                      Lens<S, BigDecimal> total();
                  }

                  @ImportOptics
                  @SuppressWarnings("rawtypes")
                  interface RawTwoOpticsSpec extends OpticsSpec<Order>, TwoOptics {}
                  """);

      var compilation = compile(ORDER, specs);

      assertThat(compilation).failed();
      assertThat(compilation)
          .hadErrorContaining(
              "@ImportOptics: 'RawBaseOpticsSpec' extends 'Base' raw. A spec reads its source type and"
                  + " the optics it inherits under the type arguments its interfaces are extended"
                  + " with, and a raw clause erases them: a 'Lens<S, String>' arrives as a bare"
                  + " 'Lens'. Name the type arguments where 'RawBaseOpticsSpec' extends 'Base', as"
                  + " 'extends Base<...>'.")
          .inFile(specs)
          .onLineContaining("interface RawBaseOpticsSpec");
      assertThat(compilation).hadErrorContaining("'RawMixinOpticsSpec' extends 'Identified' raw.");
      assertThat(compilation)
          .hadErrorContaining(
              "'RawMidOpticsSpec' inherits from 'RawMid', which extends 'Identified' raw.");
      // The first raw clause is the one to correct: it erases what lies beyond it.
      assertThat(compilation).hadErrorContaining("'RawBeyondOpticsSpec' extends 'Beyond' raw.");
      assertThat(compilation).hadErrorContaining("'RawTwiceOpticsSpec' extends 'RawTwice' raw.");
      // One clause is reported once, however many optics it erases.
      assertThat(compilation).hadErrorContaining("'RawTwoOpticsSpec' extends 'TwoOptics' raw.");
      // A nearer clause that names its arguments does not hide a raw one further off.
      assertThat(compilation)
          .hadErrorContaining(
              "'RawBesideOpticsSpec' inherits from 'RawMid', which extends 'Identified' raw.");
      assertThat(compilation).hadErrorCount(7);
    }

    @Test
    @DisplayName("a raw clause that erases nothing the spec reads is left alone")
    void harmlessRawClauses() {
      // Comparable brings in no optic, and OrderId has no type parameters for a clause to erase,
      // whether the spec extends it or a raw interface does.
      var compilation =
          compile(
              ORDER,
              app(
                  "Specs",
                  """
                  interface OrderId {
                      @Wither("withId")
                      Lens<Order, Long> id();
                  }

                  @ImportOptics
                  @SuppressWarnings("rawtypes")
                  interface OrderOpticsSpec extends OpticsSpec<Order>, OrderId, Comparable {}

                  interface Between<T> extends OrderId {}

                  @ImportOptics
                  @SuppressWarnings("rawtypes")
                  interface BetweenOpticsSpec extends OpticsSpec<Order>, Between {}
                  """));

      assertThat(compilation).succeededWithoutWarnings();
      assertGeneratedCodeContains(compilation, "com.myapp.OrderOptics", "Lens<Order, Long> id()");
      assertGeneratedCodeContains(compilation, "com.myapp.BetweenOptics", "Lens<Order, Long> id()");
    }

    @Test
    @DisplayName("an optic its mix-in writes raw, which names no focus")
    void rawOptic() {
      var specs =
          app(
              "Specs",
              """
              @SuppressWarnings("rawtypes")
              interface RawId {
                  Lens id();
              }

              interface HasId<L> {
                  @Wither("withId")
                  L id();
              }

              @ImportOptics
              interface OrderOpticsSpec extends OpticsSpec<Order>, RawId {}

              @ImportOptics
              @SuppressWarnings("rawtypes")
              interface WholeOpticsSpec extends OpticsSpec<Order>, HasId<Lens> {}
              """);

      var compilation = compile(ORDER, specs);

      assertThat(compilation).failed();
      assertThat(compilation)
          .hadErrorContaining(
              "@ImportOptics: 'OrderOpticsSpec' inherits the optic method 'id' from 'RawId', which"
                  + " returns a raw 'Lens'. An optic is generated from the source and focus types"
                  + " its method names, and a raw type names neither. Write 'Lens' with both its"
                  + " type arguments in 'RawId', or declare 'id()' on 'OrderOpticsSpec' with them,"
                  + " annotated as it should be generated, which replaces the one it inherits.")
          .inFile(specs)
          .onLineContaining("interface OrderOpticsSpec");
      assertThat(compilation)
          .hadErrorContaining(
              "Its return type comes from 'WholeOpticsSpec extends HasId<Lens>'. Write 'Lens' with"
                  + " both its type arguments there, or declare 'id()' on 'WholeOpticsSpec' with"
                  + " them,");
      assertThat(compilation).hadErrorCount(2);
    }
  }

  @Nested
  @DisplayName("Warns at the spec, unless it is kept quiet")
  class Warns {

    private static final JavaFileObject BEAN =
        external(
            "Bean",
            """
            public class Bean {
                private String title;

                public Bean() {}

                public Bean(Bean other) { this.title = other.title; }

                public String getTitle() { return title; }

                public Object withTitle(String title) { this.title = title; return this; }
            }
            """);

    private static final JavaFileObject FEE =
        external(
            "Fee",
            """
            public final class Fee {
                private final long amount;
                private final String currency;

                public Fee(long amount, String currency) {
                    this.amount = amount;
                    this.currency = currency;
                }

                public Fee(long amount) { this(amount, "GBP"); }

                public long amount() { return amount; }

                public String currency() { return currency; }
            }
            """);

    /** Specs over {@code Bean} and {@code Fee}, each inheriting a lens that draws a warning. */
    private static JavaFileObject specs(String onMethod, String onMixin, String onSpec) {
      return app(
          "Specs",
          """
          ON_MIXIN
          interface Titled<S> {
              ON_METHOD
              @ViaCopyAndSet(setter = "withTitle")
              Lens<S, String> getTitle();
          }

          ON_MIXIN
          interface Charged<S> {
              ON_METHOD
              @ViaConstructor(parameterOrder = {"amount"})
              Lens<S, Long> amount();
          }

          @ImportOptics
          ON_SPEC
          interface BeanOpticsSpec extends OpticsSpec<Bean>, Titled<Bean> {}

          @ImportOptics
          ON_SPEC
          interface FeeOpticsSpec extends OpticsSpec<Fee>, Charged<Fee> {}
          """
              .replace("ON_METHOD", onMethod)
              .replace("ON_MIXIN", onMixin)
              .replace("ON_SPEC", onSpec));
    }

    private static final String QUIET =
        "@SuppressWarnings({\"dropped-result\", \"shorter-constructor\"})";

    private static Compilation compileLoudly(JavaFileObject specs) {
      return javac().withProcessors(new ImportOpticsProcessor()).compile(BEAN, FEE, specs);
    }

    @Test
    @DisplayName("each warning is reported at the spec and names the mix-in")
    void warningsAreReportedAtTheSpec() {
      var specs = specs("", "", "");
      var compilation = compileLoudly(specs);

      assertThat(compilation).succeeded();
      assertThat(compilation)
          .hadWarningContaining(
              "@ImportOptics: 'BeanOpticsSpec' inherits the optic method 'getTitle' from 'Titled'."
                  + " @ViaCopyAndSet: The generated lens returns the copy")
          .inFile(specs)
          .onLineContaining("interface BeanOpticsSpec");
      assertThat(compilation)
          .hadWarningContaining(
              "@ImportOptics: 'FeeOpticsSpec' inherits the optic method 'amount' from 'Charged'.")
          .inFile(specs)
          .onLineContaining("interface FeeOpticsSpec");
      assertThat(compilation).hadWarningCount(2);
    }

    @Test
    @DisplayName("a dependency's mix-in draws the warning, which the spec can keep quiet")
    void aDependencysMixinDrawsTheWarning(@TempDir Path tmp) throws IOException {
      // Its class file keeps no @SuppressWarnings, and no build has read it for this spec.
      Compilation upstream =
          javac()
              .compile(
                  BEAN,
                  app(
                      "Titled",
                      """
                      public interface Titled<S> {
                          @SuppressWarnings("dropped-result")
                          @ViaCopyAndSet(setter = "withTitle")
                          Lens<S, String> getTitle();
                      }
                      """));
      assertThat(upstream).succeeded();
      var compiler =
          javac().withClasspath(classpathWith(GeneratorTestHelper.classDirectory(upstream, tmp)));
      String spec =
          """
          @ImportOptics
          interface BeanOpticsSpec extends OpticsSpec<Bean>, Titled<Bean> {}
          """;

      var loud =
          compiler.withProcessors(new ImportOpticsProcessor()).compile(app("BeanOpticsSpec", spec));

      assertThat(loud).succeeded();
      assertThat(loud)
          .hadWarningContaining(
              "On 'BeanOpticsSpec', @SuppressWarnings keeps it quiet for that spec alone.");
      assertThat(loud).hadWarningCount(1);
      var quiet =
          compiler
              .withProcessors(new ImportOpticsProcessor())
              .compile(app("BeanOpticsSpec", QUIET + "\n" + spec));
      assertThat(quiet).succeededWithoutWarnings();
    }

    @Test
    @DisplayName("a @SuppressWarnings on the method, its mix-in or the spec keeps it quiet")
    void suppressedAtAnyOfTheThree() {
      assertThat(compileLoudly(specs(QUIET, "", ""))).succeededWithoutWarnings();
      assertThat(compileLoudly(specs("", QUIET, ""))).succeededWithoutWarnings();
      assertThat(compileLoudly(specs("", "", QUIET))).succeededWithoutWarnings();
    }
  }
}
