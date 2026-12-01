// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.optics.processing;

import static com.google.testing.compile.CompilationSubject.assertThat;
import static com.google.testing.compile.Compiler.javac;

import com.google.testing.compile.Compilation;
import com.google.testing.compile.JavaFileObjects;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import javax.tools.JavaFileObject;
import org.assertj.core.api.Assertions;
import org.higherkindedj.optics.Traversal;
import org.higherkindedj.optics.util.Traversals;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * Mutation-killing tests for @ThroughField auto-detection.
 *
 * <p>These tests verify that the SpecInterfaceAnalyser correctly auto-detects traversal types for
 * various container fields and reports appropriate errors for unsupported cases.
 */
@DisplayName("@ThroughField Auto-Detection")
class ThroughFieldAutoDetectTest {

  private Compilation compile(JavaFileObject... sources) {
    return javac().withProcessors(new ImportOpticsProcessor()).compile(sources);
  }

  @Nested
  @DisplayName("List Field Auto-Detection")
  class ListFieldAutoDetection {

    @Test
    @DisplayName("should auto-detect List<String> field")
    void shouldAutoDetectListField() {
      var team =
          JavaFileObjects.forSourceString(
              "com.external.Team",
              """
              package com.external;
              import java.util.List;
              public record Team(String name, List<String> members) {
                  public Team.Builder toBuilder() { return new Builder(); }
                  public static class Builder {
                      private String name;
                      private List<String> members;
                      public Builder name(String n) { this.name = n; return this; }
                      public Builder members(List<String> m) { this.members = m; return this; }
                      public Team build() { return new Team(name, members); }
                  }
              }
              """);

      var spec =
          JavaFileObjects.forSourceString(
              "com.test.TeamSpec",
              """
              package com.test;
              import org.higherkindedj.optics.Lens;
              import org.higherkindedj.optics.Traversal;
              import org.higherkindedj.optics.annotations.ImportOptics;
              import org.higherkindedj.optics.annotations.OpticsSpec;
              import org.higherkindedj.optics.annotations.ThroughField;
              import org.higherkindedj.optics.annotations.ViaBuilder;
              import com.external.Team;

              @ImportOptics
              public interface TeamSpec extends OpticsSpec<Team> {
                  @ViaBuilder
                  Lens<Team, java.util.List<String>> members();

                  @ThroughField(field = "members")
                  Traversal<Team, String> eachMember();
              }
              """);

      Compilation compilation = compile(team, spec);
      assertThat(compilation).succeeded();
      assertThat(compilation)
          .generatedSourceFile("com.test.Team")
          .contentsAsUtf8String()
          .contains("Traversals.forList()");
    }

    @Test
    @DisplayName("should traverse a List<String> field at runtime, read and write")
    void shouldTraverseListFieldAtRuntime() throws Exception {
      // The composed optic writes the rebuilt List back into the field, uncast since #779 (see
      // the CheckedComposition tests). With the field declared as the interface, the
      // unmodifiable List the traversal hands back is accepted on the write side; a field
      // declared as ArrayList would throw here, which is why auto-detection is exact.
      var container =
          JavaFileObjects.forSourceString(
              "com.external.Bag",
              """
              package com.external;
              import java.util.List;
              public record Bag(List<String> items) {
                  public Bag.Builder toBuilder() { return new Builder().items(items); }
                  public static class Builder {
                      private List<String> items;
                      public Builder items(List<String> i) { this.items = i; return this; }
                      public Bag build() { return new Bag(items); }
                  }
              }
              """);
      var spec =
          JavaFileObjects.forSourceString(
              "com.test.BagSpec",
              """
              package com.test;
              import org.higherkindedj.optics.Lens;
              import org.higherkindedj.optics.Traversal;
              import org.higherkindedj.optics.annotations.ImportOptics;
              import org.higherkindedj.optics.annotations.OpticsSpec;
              import org.higherkindedj.optics.annotations.ThroughField;
              import org.higherkindedj.optics.annotations.ViaBuilder;
              import com.external.Bag;
              import java.util.List;

              @ImportOptics
              public interface BagSpec extends OpticsSpec<Bag> {
                  @ViaBuilder
                  Lens<Bag, List<String>> items();

                  @ThroughField(field = "items")
                  Traversal<Bag, String> eachItem();
              }
              """);

      var compiled = RuntimeCompilationHelper.compile(container, spec);
      Object bag =
          compiled
              .loadClass("com.external.Bag")
              .getConstructor(List.class)
              .newInstance(List.of("a", "b"));
      @SuppressWarnings("unchecked") // the generated optic is over types this test cannot name
      Traversal<Object, Object> eachItem =
          (Traversal<Object, Object>) compiled.invokeStatic("com.test.Bag", "eachItem");

      Assertions.assertThat(Traversals.getAll(eachItem, bag)).containsExactly("a", "b");
      Object shouted =
          Traversals.modify(eachItem, item -> item.toString().toUpperCase(Locale.ROOT), bag);

      Assertions.assertThat(Traversals.getAll(eachItem, shouted)).containsExactly("A", "B");
      Assertions.assertThat(shouted).isNotSameAs(bag);
      Assertions.assertThat(Traversals.getAll(eachItem, bag)).containsExactly("a", "b");
      Object rebuilt = RuntimeCompilationHelper.invoke(shouted, "items");
      Assertions.assertThat(rebuilt).isNotSameAs(RuntimeCompilationHelper.invoke(bag, "items"));
      Assertions.assertThatThrownBy(() -> ((List<?>) rebuilt).remove(0))
          .as("the traversal hands back an unmodifiable List, and the field took it")
          .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    @DisplayName("should detect from the spec's lens focus, not the accessor's return type")
    void shouldDetectFromTheDeclaredLensFocus() {
      // The composition is typed against the lens the spec declares. An accessor that returns an
      // ArrayList behind a Lens<WideBag, List<String>> is sound: the builder takes a List, and
      // the rebuilt List is what it receives.
      var bag =
          JavaFileObjects.forSourceString(
              "com.external.WideBag",
              """
              package com.external;
              import java.util.ArrayList;
              import java.util.List;
              public record WideBag(ArrayList<String> items) {
                  public WideBag.Builder toBuilder() { return new Builder().items(items); }
                  public static class Builder {
                      private List<String> items;
                      public Builder items(List<String> i) { this.items = i; return this; }
                      public WideBag build() { return new WideBag(new ArrayList<>(items)); }
                  }
              }
              """);
      var spec =
          JavaFileObjects.forSourceString(
              "com.test.WideBagSpec",
              """
              package com.test;
              import org.higherkindedj.optics.Lens;
              import org.higherkindedj.optics.Traversal;
              import org.higherkindedj.optics.annotations.ImportOptics;
              import org.higherkindedj.optics.annotations.OpticsSpec;
              import org.higherkindedj.optics.annotations.ThroughField;
              import org.higherkindedj.optics.annotations.ViaBuilder;
              import com.external.WideBag;
              import java.util.List;

              @ImportOptics
              public interface WideBagSpec extends OpticsSpec<WideBag> {
                  @ViaBuilder
                  Lens<WideBag, List<String>> items();

                  @ThroughField(field = "items")
                  Traversal<WideBag, String> eachItem();
              }
              """);

      Compilation compilation = compile(bag, spec);
      assertThat(compilation).succeeded();
      assertThat(compilation)
          .generatedSourceFile("com.test.WideBag")
          .contentsAsUtf8String()
          .contains("Traversals.forList()");
    }

    @Test
    @DisplayName("should refuse a spec that declares no lens for the field it traverses through")
    void shouldRefuseWhenTheSpecDeclaresNoLensForTheField() {
      // The generated traversal calls Sack.items(), the lens; without one the generated file
      // could only fail with "cannot find symbol". Same-named members that are not a lens (static
      // helpers here) do not count as one.
      var container =
          JavaFileObjects.forSourceString(
              "com.external.Sack",
              """
              package com.external;
              import java.util.List;
              public record Sack(List<String> items) {
                  public Sack.Builder toBuilder() { return new Builder().items(items); }
                  public static class Builder {
                      private List<String> items;
                      public Builder items(List<String> i) { this.items = i; return this; }
                      public Sack build() { return new Sack(items); }
                  }
              }
              """);
      var spec =
          JavaFileObjects.forSourceString(
              "com.test.SackSpec",
              """
              package com.test;
              import org.higherkindedj.optics.Traversal;
              import org.higherkindedj.optics.annotations.ImportOptics;
              import org.higherkindedj.optics.annotations.OpticsSpec;
              import org.higherkindedj.optics.annotations.ThroughField;
              import com.external.Sack;

              @ImportOptics
              public interface SackSpec extends OpticsSpec<Sack> {
                  static int items(int scale) { return scale; }
                  static String items(String label) { return label; }

                  @ThroughField(field = "items")
                  Traversal<Sack, String> eachItem();
              }
              """);

      Compilation compilation = compile(container, spec);
      assertThat(compilation).failed();
      assertThat(compilation)
          .hadErrorContaining(
              "@ThroughField: 'SackSpec.eachItem' composes through a lens named 'items', which the"
                  + " spec does not declare. The generated traversal calls the spec's own lens for"
                  + " the field and composes the container traversal after it, so the lens has to"
                  + " say what it focuses on. Declare a Lens method named 'items' on the spec, with"
                  + " its copy strategy, or use @TraverseWith for a traversal that stands on its"
                  + " own.");
      assertThat(compilation).hadErrorCount(1);
    }

    @Test
    @DisplayName("should refuse a raw lens for the field, and say that is what it is")
    void shouldRefuseWhenTheLensForTheFieldIsRaw() {
      // A raw lens has no focus for the container traversal to compose onto. Read as a missing
      // lens it would send the author looking for a method that is right there, so it is named
      // for what it is. The spec's own raw clause is beside the point: what is raw is the
      // declaration, which is where the author has to make the change.
      var container =
          JavaFileObjects.forSourceString(
              "com.external.Sack",
              """
              package com.external;
              import java.util.List;
              public record Sack(List<String> items) {
                  public Sack withItems(List<String> items) { return new Sack(items); }
              }
              """);
      var spec =
          JavaFileObjects.forSourceString(
              "com.test.SackSpec",
              """
              package com.test;
              import org.higherkindedj.optics.Lens;
              import org.higherkindedj.optics.Traversal;
              import org.higherkindedj.optics.annotations.ImportOptics;
              import org.higherkindedj.optics.annotations.OpticsSpec;
              import org.higherkindedj.optics.annotations.ThroughField;
              import org.higherkindedj.optics.annotations.Wither;
              import com.external.Sack;

              @ImportOptics
              @SuppressWarnings("rawtypes")
              public interface SackSpec extends OpticsSpec<Sack>, Tagged {
                  @ThroughField(field = "items")
                  Traversal<Sack, String> eachItem();

                  @Wither("withItems")
                  Lens items();
              }

              interface Tagged<T> {}
              """);

      Compilation compilation = compile(container, spec);
      assertThat(compilation).failed();
      assertThat(compilation)
          .hadErrorContaining(
              "@ThroughField: 'SackSpec.eachItem' composes through a lens named 'items', which the"
                  + " spec declares raw. The generated traversal calls the spec's own lens for the"
                  + " field and composes the container traversal after it, so the lens has to say"
                  + " what it focuses on. Declare 'items' with both its type arguments, as"
                  + " Lens<Source, Focus>, or use @TraverseWith for a traversal that stands on its"
                  + " own.");
    }

    @Test
    @DisplayName("should refuse a private lens for the field, since the generated class lacks it")
    void shouldRefuseAPrivateLensForTheField() {
      var container =
          JavaFileObjects.forSourceString(
              "com.external.Sack",
              """
              package com.external;
              import java.util.List;
              public record Sack(List<String> items) {
                  public Sack withItems(List<String> items) { return new Sack(items); }
              }
              """);
      var spec =
          JavaFileObjects.forSourceString(
              "com.test.SackSpec",
              """
              package com.test;
              import com.external.Sack;
              import java.util.List;
              import org.higherkindedj.optics.Lens;
              import org.higherkindedj.optics.Traversal;
              import org.higherkindedj.optics.annotations.ImportOptics;
              import org.higherkindedj.optics.annotations.OpticsSpec;
              import org.higherkindedj.optics.annotations.ThroughField;

              @ImportOptics
              public interface SackSpec extends OpticsSpec<Sack> {
                  @ThroughField(field = "items")
                  Traversal<Sack, String> eachItem();

                  private Lens<Sack, List<String>> items() {
                      return Lens.of(Sack::items, (sack, items) -> sack.withItems(items));
                  }
              }
              """);

      Compilation compilation = compile(container, spec);
      assertThat(compilation).failed();
      assertThat(compilation)
          .hadErrorContaining(
              "@ThroughField: 'SackSpec.eachItem' composes through a lens named 'items', which the"
                  + " spec declares private. The generated traversal composes through the generated"
                  + " class's lens for the field, and a private method stays on the spec, so the"
                  + " generated class has none to call.");
      assertThat(compilation).hadErrorCount(1);
    }

    @Test
    @DisplayName("should not take a traversal named like the field for the field's lens")
    void shouldNotTakeATraversalNamedLikeTheFieldForItsLens() {
      var container =
          JavaFileObjects.forSourceString(
              "com.external.Sack",
              """
              package com.external;
              import java.util.List;
              public record Sack(List<String> items) {}
              """);
      var spec =
          JavaFileObjects.forSourceString(
              "com.test.SackSpec",
              """
              package com.test;
              import com.external.Sack;
              import org.higherkindedj.optics.Traversal;
              import org.higherkindedj.optics.annotations.ImportOptics;
              import org.higherkindedj.optics.annotations.OpticsSpec;
              import org.higherkindedj.optics.annotations.ThroughField;

              @ImportOptics
              public interface SackSpec extends OpticsSpec<Sack> {
                  @ThroughField(field = "items")
                  Traversal<Sack, String> items();
              }

              @ImportOptics
              interface SackCountSpec extends OpticsSpec<Sack> {
                  @ThroughField(field = "items")
                  Traversal<Sack, String> eachItem();

                  static int items() {
                      return 0;
                  }
              }
              """);

      Compilation compilation = compile(container, spec);
      assertThat(compilation).failed();
      assertThat(compilation)
          .hadErrorContaining(
              "'SackSpec.items' composes through a lens named 'items', which the spec does not"
                  + " declare.");
      assertThat(compilation)
          .hadErrorContaining(
              "'SackCountSpec.eachItem' composes through a lens named 'items', which the spec"
                  + " does not declare.");
      assertThat(compilation).hadErrorCount(2);
    }

    @Test
    @DisplayName("should not take a method with an argument for the field's lens")
    void shouldNotTakeAMethodWithAnArgumentForTheFieldsLens() {
      // A lens for a field takes no arguments, so an inherited one that does is neither the
      // field's lens nor an optic the spec could declare.
      var container =
          JavaFileObjects.forSourceString(
              "com.external.Sack",
              """
              package com.external;
              import java.util.List;
              public record Sack(List<String> items) {}
              """);
      var spec =
          JavaFileObjects.forSourceString(
              "com.test.SackSpec",
              """
              package com.test;
              import com.external.Sack;
              import java.util.List;
              import org.higherkindedj.optics.Lens;
              import org.higherkindedj.optics.Traversal;
              import org.higherkindedj.optics.annotations.ImportOptics;
              import org.higherkindedj.optics.annotations.OpticsSpec;
              import org.higherkindedj.optics.annotations.ThroughField;

              interface Keyed {
                  Lens<Sack, List<String>> items(String key);

                  <T> Lens<Sack, T> items();
              }

              @ImportOptics
              public interface SackSpec extends OpticsSpec<Sack>, Keyed {
                  @ThroughField(field = "items")
                  Traversal<Sack, String> eachItem();
              }
              """);

      Compilation compilation = compile(container, spec);
      assertThat(compilation).failed();
      assertThat(compilation)
          .hadErrorContaining(
              "composes through a lens named 'items', which the spec does not declare.");
      assertThat(compilation).hadErrorCount(1);
    }

    @Test
    @DisplayName("should refuse a static lens for the field, since the generated class lacks it")
    void shouldRefuseAStaticLensForTheField() {
      // A static method stays on the spec, and the generated traversal composes through the
      // generated class's lens, which a static one never becomes.
      var container =
          JavaFileObjects.forSourceString(
              "com.external.Sack",
              """
              package com.external;
              import java.util.List;
              public record Sack(List<String> items) {
                  public Sack withItems(List<String> items) { return new Sack(items); }
              }
              """);
      var spec =
          JavaFileObjects.forSourceString(
              "com.test.SackSpec",
              """
              package com.test;
              import com.external.Sack;
              import java.util.List;
              import org.higherkindedj.optics.Lens;
              import org.higherkindedj.optics.Traversal;
              import org.higherkindedj.optics.annotations.ImportOptics;
              import org.higherkindedj.optics.annotations.OpticsSpec;
              import org.higherkindedj.optics.annotations.ThroughField;

              @ImportOptics
              public interface SackSpec extends OpticsSpec<Sack> {
                  @ThroughField(field = "items")
                  Traversal<Sack, String> eachItem();

                  static Lens<Sack, List<String>> items() {
                      return Lens.of(Sack::items, (sack, items) -> sack.withItems(items));
                  }
              }
              """);

      Compilation compilation = compile(container, spec);
      assertThat(compilation).failed();
      assertThat(compilation)
          .hadErrorContaining(
              "@ThroughField: 'SackSpec.eachItem' composes through a lens named 'items', which the"
                  + " spec declares static.");
      assertThat(compilation)
          .hadErrorContaining(
              "Declare 'items' as an abstract Lens method with its copy strategy, which the"
                  + " generated class carries, or use @TraverseWith for a traversal that stands on"
                  + " its own.");
      assertThat(compilation).hadErrorCount(1);
    }

    @Test
    @DisplayName("should refuse an ArrayList<String> field, naming the List interface")
    void shouldRefuseArrayListField() {
      var container =
          JavaFileObjects.forSourceString(
              "com.external.Container",
              """
              package com.external;
              import java.util.ArrayList;
              public record Container(ArrayList<String> items) {
                  public Container.Builder toBuilder() { return new Builder(); }
                  public static class Builder {
                      private ArrayList<String> items;
                      public Builder items(ArrayList<String> i) { this.items = i; return this; }
                      public Container build() { return new Container(items); }
                  }
              }
              """);

      var spec =
          JavaFileObjects.forSourceString(
              "com.test.ContainerSpec",
              """
              package com.test;
              import org.higherkindedj.optics.Lens;
              import org.higherkindedj.optics.Traversal;
              import org.higherkindedj.optics.annotations.ImportOptics;
              import org.higherkindedj.optics.annotations.OpticsSpec;
              import org.higherkindedj.optics.annotations.ThroughField;
              import org.higherkindedj.optics.annotations.ViaBuilder;
              import com.external.Container;
              import java.util.ArrayList;

              @ImportOptics
              public interface ContainerSpec extends OpticsSpec<Container> {
                  @ViaBuilder
                  Lens<Container, ArrayList<String>> items();

                  @ThroughField(field = "items")
                  Traversal<Container, String> eachItem();
              }
              """);

      Compilation compilation = compile(container, spec);
      assertThat(compilation).failed();
      assertThat(compilation)
          .hadErrorContaining(
              "@ThroughField: 'ContainerSpec.eachItem' reaches field 'items', which is declared as"
                  + " 'ArrayList<String>' rather than as the List interface. The standard List"
                  + " traversal promises no more than a List, so what it rebuilds is not"
                  + " guaranteed to be an ArrayList, and a field it cannot be handed back to would"
                  + " throw ClassCastException on its first write. Name a traversal that rebuilds"
                  + " it, for example @ThroughField(field = \"items\", traversal ="
                  + " \"com.example.MyTraversals.forArrayList()\") built with"
                  + " Traversals.forIterableCollecting or Traversals.forMapValuesCollecting, or,"
                  + " where the type is yours, declare the field as List.");
      assertThat(compilation).hadErrorCount(1);
    }

    /** The ArrayList container and its builder the explicit-traversal tests share. */
    private static final JavaFileObject ARRAY_LIST_CONTAINER =
        JavaFileObjects.forSourceString(
            "com.external.Crate",
            """
            package com.external;
            import java.util.ArrayList;
            public record Crate(ArrayList<String> items) {
                public Crate.Builder toBuilder() { return new Builder().items(items); }
                public static class Builder {
                    private ArrayList<String> items;
                    public Builder items(ArrayList<String> i) { this.items = i; return this; }
                    public Crate build() { return new Crate(items); }
                }
            }
            """);

    private static JavaFileObject crateSpec(String traversal) {
      return JavaFileObjects.forSourceString(
          "com.test.CrateSpec",
          """
          package com.test;
          import org.higherkindedj.optics.Lens;
          import org.higherkindedj.optics.Traversal;
          import org.higherkindedj.optics.annotations.ImportOptics;
          import org.higherkindedj.optics.annotations.OpticsSpec;
          import org.higherkindedj.optics.annotations.ThroughField;
          import org.higherkindedj.optics.annotations.ViaBuilder;
          import com.external.Crate;
          import java.util.ArrayList;

          @ImportOptics
          public interface CrateSpec extends OpticsSpec<Crate> {
              @ViaBuilder
              Lens<Crate, ArrayList<String>> items();

              @ThroughField(field = "items", traversal = "%s")
              Traversal<Crate, String> eachItem();
          }
          """
              .formatted(traversal));
    }

    @Test
    @DisplayName("the interface traversal over an ArrayList field throws on its first write")
    void interfaceTraversalOverArrayListFieldThrowsAtRuntime() throws Exception {
      // The premise of the refusal, pinned through the explicit route that bypasses it: the
      // unmodifiable List forList() hands back cannot be handed to an ArrayList field. A read
      // never reaches the setter, so it is the first write that throws.
      var compiled =
          RuntimeCompilationHelper.compile(
              ARRAY_LIST_CONTAINER,
              crateSpec("org.higherkindedj.optics.util.Traversals.forList()"));
      Object crate =
          compiled
              .loadClass("com.external.Crate")
              .getConstructor(ArrayList.class)
              .newInstance(new ArrayList<>(List.of("a")));
      @SuppressWarnings("unchecked") // the generated optic is over types this test cannot name
      Traversal<Object, Object> eachItem =
          (Traversal<Object, Object>) compiled.invokeStatic("com.test.Crate", "eachItem");

      Assertions.assertThat(Traversals.getAll(eachItem, crate)).containsExactly("a");
      Assertions.assertThatThrownBy(() -> Traversals.modify(eachItem, item -> item, crate))
          .isInstanceOf(ClassCastException.class);
    }

    @Test
    @DisplayName("a traversal that rebuilds the ArrayList, named explicitly, round-trips")
    void explicitTraversalRebuildingArrayListRoundTrips() throws Exception {
      // The remedy the refusal prescribes: forIterableCollecting rebuilds the declared type.
      var helper =
          JavaFileObjects.forSourceString(
              "com.test.CrateTraversals",
              """
              package com.test;
              import java.util.ArrayList;
              import org.higherkindedj.optics.Traversal;
              import org.higherkindedj.optics.util.Traversals;
              public final class CrateTraversals {
                  private CrateTraversals() {}
                  public static Traversal<ArrayList<String>, String> forArrayList() {
                      return Traversals.forIterableCollecting(ArrayList::new);
                  }
              }
              """);
      var compiled =
          RuntimeCompilationHelper.compile(
              ARRAY_LIST_CONTAINER, helper, crateSpec("com.test.CrateTraversals.forArrayList()"));
      Object crate =
          compiled
              .loadClass("com.external.Crate")
              .getConstructor(ArrayList.class)
              .newInstance(new ArrayList<>(List.of("a", "b")));
      @SuppressWarnings("unchecked") // the generated optic is over types this test cannot name
      Traversal<Object, Object> eachItem =
          (Traversal<Object, Object>) compiled.invokeStatic("com.test.Crate", "eachItem");

      Assertions.assertThat(Traversals.getAll(eachItem, crate)).containsExactly("a", "b");
      Object shouted =
          Traversals.modify(eachItem, item -> item.toString().toUpperCase(Locale.ROOT), crate);
      Assertions.assertThat(RuntimeCompilationHelper.invoke(shouted, "items"))
          .isInstanceOf(ArrayList.class)
          .isEqualTo(new ArrayList<>(List.of("A", "B")));
    }
  }

  @Nested
  @DisplayName("Set Field Auto-Detection")
  class SetFieldAutoDetection {

    @Test
    @DisplayName("should auto-detect Set<String> field")
    void shouldAutoDetectSetField() {
      var tags =
          JavaFileObjects.forSourceString(
              "com.external.Tags",
              """
              package com.external;
              import java.util.Set;
              public record Tags(Set<String> values) {
                  public Tags.Builder toBuilder() { return new Builder(); }
                  public static class Builder {
                      private Set<String> values;
                      public Builder values(Set<String> v) { this.values = v; return this; }
                      public Tags build() { return new Tags(values); }
                  }
              }
              """);

      var spec =
          JavaFileObjects.forSourceString(
              "com.test.TagsSpec",
              """
              package com.test;
              import org.higherkindedj.optics.Lens;
              import org.higherkindedj.optics.Traversal;
              import org.higherkindedj.optics.annotations.ImportOptics;
              import org.higherkindedj.optics.annotations.OpticsSpec;
              import org.higherkindedj.optics.annotations.ThroughField;
              import org.higherkindedj.optics.annotations.ViaBuilder;
              import com.external.Tags;
              import java.util.Set;

              @ImportOptics
              public interface TagsSpec extends OpticsSpec<Tags> {
                  @ViaBuilder
                  Lens<Tags, Set<String>> values();

                  @ThroughField(field = "values")
                  Traversal<Tags, String> eachValue();
              }
              """);

      Compilation compilation = compile(tags, spec);
      assertThat(compilation).succeeded();
      assertThat(compilation)
          .generatedSourceFile("com.test.Tags")
          .contentsAsUtf8String()
          .contains("Traversals.forSet()");
    }

    @Test
    @DisplayName("should refuse a HashSet<String> field, naming the Set interface")
    void shouldRefuseHashSetField() {
      var container =
          JavaFileObjects.forSourceString(
              "com.external.HashContainer",
              """
              package com.external;
              import java.util.HashSet;
              public record HashContainer(HashSet<String> items) {
                  public HashContainer.Builder toBuilder() { return new Builder(); }
                  public static class Builder {
                      private HashSet<String> items;
                      public Builder items(HashSet<String> i) { this.items = i; return this; }
                      public HashContainer build() { return new HashContainer(items); }
                  }
              }
              """);

      var spec =
          JavaFileObjects.forSourceString(
              "com.test.HashContainerSpec",
              """
              package com.test;
              import org.higherkindedj.optics.Lens;
              import org.higherkindedj.optics.Traversal;
              import org.higherkindedj.optics.annotations.ImportOptics;
              import org.higherkindedj.optics.annotations.OpticsSpec;
              import org.higherkindedj.optics.annotations.ThroughField;
              import org.higherkindedj.optics.annotations.ViaBuilder;
              import com.external.HashContainer;
              import java.util.HashSet;

              @ImportOptics
              public interface HashContainerSpec extends OpticsSpec<HashContainer> {
                  @ViaBuilder
                  Lens<HashContainer, HashSet<String>> items();

                  @ThroughField(field = "items")
                  Traversal<HashContainer, String> eachItem();
              }
              """);

      Compilation compilation = compile(container, spec);
      assertThat(compilation).failed();
      assertThat(compilation)
          .hadErrorContaining(
              "@ThroughField: 'HashContainerSpec.eachItem' reaches field 'items', which is declared as"
                  + " 'HashSet<String>' rather than as the Set interface. The standard Set"
                  + " traversal promises no more than a Set, so what it rebuilds is not"
                  + " guaranteed to be a HashSet, and a field it cannot be handed back to would"
                  + " throw ClassCastException on its first write. Name a traversal that rebuilds"
                  + " it, for example @ThroughField(field = \"items\", traversal ="
                  + " \"com.example.MyTraversals.forHashSet()\") built with"
                  + " Traversals.forIterableCollecting or Traversals.forMapValuesCollecting, or,"
                  + " where the type is yours, declare the field as Set.");
      assertThat(compilation).hadErrorCount(1);
    }
  }

  @Nested
  @DisplayName("Collection Field Auto-Detection")
  class CollectionFieldAutoDetection {

    @Test
    @DisplayName("should auto-detect Collection<String> field")
    void shouldAutoDetectCollectionField() {
      var tags =
          JavaFileObjects.forSourceString(
              "com.external.Tags",
              """
              package com.external;
              import java.util.Collection;
              public record Tags(Collection<String> values) {
                  public Tags.Builder toBuilder() { return new Builder(); }
                  public static class Builder {
                      private Collection<String> values;
                      public Builder values(Collection<String> v) { this.values = v; return this; }
                      public Tags build() { return new Tags(values); }
                  }
              }
              """);

      var spec =
          JavaFileObjects.forSourceString(
              "com.test.TagsSpec",
              """
              package com.test;
              import org.higherkindedj.optics.Lens;
              import org.higherkindedj.optics.Traversal;
              import org.higherkindedj.optics.annotations.ImportOptics;
              import org.higherkindedj.optics.annotations.OpticsSpec;
              import org.higherkindedj.optics.annotations.ThroughField;
              import org.higherkindedj.optics.annotations.ViaBuilder;
              import com.external.Tags;
              import java.util.Collection;

              @ImportOptics
              public interface TagsSpec extends OpticsSpec<Tags> {
                  @ViaBuilder
                  Lens<Tags, Collection<String>> values();

                  @ThroughField(field = "values")
                  Traversal<Tags, String> eachValue();
              }
              """);

      Compilation compilation = compile(tags, spec);
      assertThat(compilation).succeeded();
      assertThat(compilation)
          .generatedSourceFile("com.test.Tags")
          .contentsAsUtf8String()
          .contains("Traversals.forCollection()");
    }

    @Test
    @DisplayName("should not auto-detect a Deque as a Collection")
    void shouldNotAutoDetectDequeAsCollection() {
      // forCollection() would hand a Deque field back a List, so the field is not matched: the
      // author is asked for an explicit traversal instead.
      var queue =
          JavaFileObjects.forSourceString(
              "com.external.Queue",
              """
              package com.external;
              import java.util.Deque;
              public record Queue(Deque<String> values) {
                  public Queue.Builder toBuilder() { return new Builder(); }
                  public static class Builder {
                      private Deque<String> values;
                      public Builder values(Deque<String> v) { this.values = v; return this; }
                      public Queue build() { return new Queue(values); }
                  }
              }
              """);

      var spec =
          JavaFileObjects.forSourceString(
              "com.test.QueueSpec",
              """
              package com.test;
              import org.higherkindedj.optics.Lens;
              import org.higherkindedj.optics.Traversal;
              import org.higherkindedj.optics.annotations.ImportOptics;
              import org.higherkindedj.optics.annotations.OpticsSpec;
              import org.higherkindedj.optics.annotations.ThroughField;
              import org.higherkindedj.optics.annotations.ViaBuilder;
              import com.external.Queue;
              import java.util.Deque;

              @ImportOptics
              public interface QueueSpec extends OpticsSpec<Queue> {
                  @ViaBuilder
                  Lens<Queue, Deque<String>> values();

                  @ThroughField(field = "values")
                  Traversal<Queue, String> eachValue();
              }
              """);

      Compilation compilation = compile(queue, spec);
      assertThat(compilation).failed();
      assertThat(compilation)
          .hadErrorContaining(
              "@ThroughField: 'QueueSpec.eachValue' reaches field 'values', which is declared as"
                  + " 'Deque<String>' rather than as the Collection interface. The standard"
                  + " Collection traversal promises no more than a Collection, so what it rebuilds"
                  + " is not guaranteed to be a Deque, and a field it cannot be handed back to"
                  + " would throw ClassCastException on its first write. Name a traversal that"
                  + " rebuilds it, for example @ThroughField(field = \"values\", traversal ="
                  + " \"com.example.MyTraversals.forDeque()\") built with"
                  + " Traversals.forIterableCollecting or Traversals.forMapValuesCollecting, or,"
                  + " where the type is yours, declare the field as Collection.");
      assertThat(compilation).hadErrorCount(1);
    }
  }

  @Nested
  @DisplayName("Optional Field Auto-Detection")
  class OptionalFieldAutoDetection {

    @Test
    @DisplayName("should auto-detect Optional<String> field")
    void shouldAutoDetectOptionalField() {
      var maybe =
          JavaFileObjects.forSourceString(
              "com.external.Maybe",
              """
              package com.external;
              import java.util.Optional;
              public record Maybe(Optional<String> value) {
                  public Maybe.Builder toBuilder() { return new Builder(); }
                  public static class Builder {
                      private Optional<String> value;
                      public Builder value(Optional<String> v) { this.value = v; return this; }
                      public Maybe build() { return new Maybe(value); }
                  }
              }
              """);

      var spec =
          JavaFileObjects.forSourceString(
              "com.test.MaybeSpec",
              """
              package com.test;
              import org.higherkindedj.optics.Lens;
              import org.higherkindedj.optics.Traversal;
              import org.higherkindedj.optics.annotations.ImportOptics;
              import org.higherkindedj.optics.annotations.OpticsSpec;
              import org.higherkindedj.optics.annotations.ThroughField;
              import org.higherkindedj.optics.annotations.ViaBuilder;
              import com.external.Maybe;
              import java.util.Optional;

              @ImportOptics
              public interface MaybeSpec extends OpticsSpec<Maybe> {
                  @ViaBuilder
                  Lens<Maybe, Optional<String>> value();

                  @ThroughField(field = "value")
                  Traversal<Maybe, String> maybeValue();
              }
              """);

      Compilation compilation = compile(maybe, spec);
      assertThat(compilation).succeeded();
      assertThat(compilation)
          .generatedSourceFile("com.test.Maybe")
          .contentsAsUtf8String()
          .contains("Traversals.forOptional()");
    }
  }

  @Nested
  @DisplayName("Map Field Auto-Detection")
  class MapFieldAutoDetection {

    @Test
    @DisplayName("should auto-detect Map<String, Integer> field")
    void shouldAutoDetectMapField() {
      var scores =
          JavaFileObjects.forSourceString(
              "com.external.Scores",
              """
              package com.external;
              import java.util.Map;
              public record Scores(Map<String, Integer> values) {
                  public Scores.Builder toBuilder() { return new Builder(); }
                  public static class Builder {
                      private Map<String, Integer> values;
                      public Builder values(Map<String, Integer> v) { this.values = v; return this; }
                      public Scores build() { return new Scores(values); }
                  }
              }
              """);

      var spec =
          JavaFileObjects.forSourceString(
              "com.test.ScoresSpec",
              """
              package com.test;
              import org.higherkindedj.optics.Lens;
              import org.higherkindedj.optics.Traversal;
              import org.higherkindedj.optics.annotations.ImportOptics;
              import org.higherkindedj.optics.annotations.OpticsSpec;
              import org.higherkindedj.optics.annotations.ThroughField;
              import org.higherkindedj.optics.annotations.ViaBuilder;
              import com.external.Scores;
              import java.util.Map;

              @ImportOptics
              public interface ScoresSpec extends OpticsSpec<Scores> {
                  @ViaBuilder
                  Lens<Scores, Map<String, Integer>> values();

                  @ThroughField(field = "values")
                  Traversal<Scores, Integer> eachScore();
              }
              """);

      Compilation compilation = compile(scores, spec);
      assertThat(compilation).succeeded();
      assertThat(compilation)
          .generatedSourceFile("com.test.Scores")
          .contentsAsUtf8String()
          .contains("Traversals.forMapValues()");
    }

    @Test
    @DisplayName("should refuse a HashMap<String, Integer> field, naming the Map interface")
    void shouldRefuseHashMapField() {
      var hashScores =
          JavaFileObjects.forSourceString(
              "com.external.HashScores",
              """
              package com.external;
              import java.util.HashMap;
              public record HashScores(HashMap<String, Integer> values) {
                  public HashScores.Builder toBuilder() { return new Builder(); }
                  public static class Builder {
                      private HashMap<String, Integer> values;
                      public Builder values(HashMap<String, Integer> v) { this.values = v; return this; }
                      public HashScores build() { return new HashScores(values); }
                  }
              }
              """);

      var spec =
          JavaFileObjects.forSourceString(
              "com.test.HashScoresSpec",
              """
              package com.test;
              import org.higherkindedj.optics.Lens;
              import org.higherkindedj.optics.Traversal;
              import org.higherkindedj.optics.annotations.ImportOptics;
              import org.higherkindedj.optics.annotations.OpticsSpec;
              import org.higherkindedj.optics.annotations.ThroughField;
              import org.higherkindedj.optics.annotations.ViaBuilder;
              import com.external.HashScores;
              import java.util.HashMap;

              @ImportOptics
              public interface HashScoresSpec extends OpticsSpec<HashScores> {
                  @ViaBuilder
                  Lens<HashScores, HashMap<String, Integer>> values();

                  @ThroughField(field = "values")
                  Traversal<HashScores, Integer> eachScore();
              }
              """);

      Compilation compilation = compile(hashScores, spec);
      assertThat(compilation).failed();
      assertThat(compilation)
          .hadErrorContaining(
              "@ThroughField: 'HashScoresSpec.eachScore' reaches field 'values', which is declared as"
                  + " 'HashMap<String, Integer>' rather than as the Map interface. The standard Map"
                  + " traversal promises no more than a Map, so what it rebuilds is not"
                  + " guaranteed to be a HashMap, and a field it cannot be handed back to would"
                  + " throw ClassCastException on its first write. Name a traversal that rebuilds"
                  + " it, for example @ThroughField(field = \"values\", traversal ="
                  + " \"com.example.MyTraversals.forHashMap()\") built with"
                  + " Traversals.forIterableCollecting or Traversals.forMapValuesCollecting, or,"
                  + " where the type is yours, declare the field as Map.");
      assertThat(compilation).hadErrorCount(1);
    }
  }

  @Nested
  @DisplayName("Array Field Auto-Detection")
  class ArrayFieldAutoDetection {

    @Test
    @DisplayName("should auto-detect String[] field")
    void shouldAutoDetectArrayField() {
      var names =
          JavaFileObjects.forSourceString(
              "com.external.Names",
              """
              package com.external;
              public record Names(String[] values) {
                  public Names.Builder toBuilder() { return new Builder(); }
                  public static class Builder {
                      private String[] values;
                      public Builder values(String[] v) { this.values = v; return this; }
                      public Names build() { return new Names(values); }
                  }
              }
              """);

      var spec =
          JavaFileObjects.forSourceString(
              "com.test.NamesSpec",
              """
              package com.test;
              import org.higherkindedj.optics.Lens;
              import org.higherkindedj.optics.Traversal;
              import org.higherkindedj.optics.annotations.ImportOptics;
              import org.higherkindedj.optics.annotations.OpticsSpec;
              import org.higherkindedj.optics.annotations.ThroughField;
              import org.higherkindedj.optics.annotations.ViaBuilder;
              import com.external.Names;

              @ImportOptics
              public interface NamesSpec extends OpticsSpec<Names> {
                  @ViaBuilder
                  Lens<Names, String[]> values();

                  @ThroughField(field = "values")
                  Traversal<Names, String> eachName();
              }
              """);

      Compilation compilation = compile(names, spec);
      assertThat(compilation).succeeded();
      assertThat(compilation)
          .generatedSourceFile("com.test.Names")
          .contentsAsUtf8String()
          .contains("Traversals.forArray()");
    }
  }

  @Nested
  @DisplayName("Error Cases")
  class ErrorCases {

    @Test
    @DisplayName("should report error for field not found")
    void shouldReportErrorForFieldNotFound() {
      var team =
          JavaFileObjects.forSourceString(
              "com.external.TeamNoField",
              """
              package com.external;
              import java.util.List;
              public record TeamNoField(String name) {
                  public TeamNoField.Builder toBuilder() { return new Builder(); }
                  public static class Builder {
                      private String name;
                      public Builder name(String n) { this.name = n; return this; }
                      public TeamNoField build() { return new TeamNoField(name); }
                  }
              }
              """);

      var spec =
          JavaFileObjects.forSourceString(
              "com.test.TeamNoFieldSpec",
              """
              package com.test;
              import org.higherkindedj.optics.Traversal;
              import org.higherkindedj.optics.annotations.ImportOptics;
              import org.higherkindedj.optics.annotations.OpticsSpec;
              import org.higherkindedj.optics.annotations.ThroughField;
              import com.external.TeamNoField;

              @ImportOptics
              public interface TeamNoFieldSpec extends OpticsSpec<TeamNoField> {
                  @ThroughField(field = "nonexistent")
                  Traversal<TeamNoField, String> eachMember();
              }
              """);

      Compilation compilation = compile(team, spec);
      assertThat(compilation).failed();
      assertThat(compilation).hadErrorContaining("field 'nonexistent' not found");
    }

    @Test
    @DisplayName("should report error for unrecognised container type")
    void shouldReportErrorForUnrecognisedContainerType() {
      var custom =
          JavaFileObjects.forSourceString(
              "com.external.CustomContainer",
              """
              package com.external;
              public record CustomContainer(String value) {
                  public CustomContainer.Builder toBuilder() { return new Builder(); }
                  public static class Builder {
                      private String value;
                      public Builder value(String v) { this.value = v; return this; }
                      public CustomContainer build() { return new CustomContainer(value); }
                  }
              }
              """);

      var spec =
          JavaFileObjects.forSourceString(
              "com.test.CustomContainerSpec",
              """
              package com.test;
              import org.higherkindedj.optics.Lens;
              import org.higherkindedj.optics.Traversal;
              import org.higherkindedj.optics.annotations.ImportOptics;
              import org.higherkindedj.optics.annotations.OpticsSpec;
              import org.higherkindedj.optics.annotations.ThroughField;
              import org.higherkindedj.optics.annotations.ViaBuilder;
              import com.external.CustomContainer;

              @ImportOptics
              public interface CustomContainerSpec extends OpticsSpec<CustomContainer> {
                  @ViaBuilder
                  Lens<CustomContainer, String> value();

                  @ThroughField(field = "value")
                  Traversal<CustomContainer, Character> eachChar();
              }
              """);

      Compilation compilation = compile(custom, spec);
      assertThat(compilation).failed();
      assertThat(compilation).hadErrorContaining("Cannot auto-detect traversal");
      assertThat(compilation)
          .hadErrorContaining("Supported types: List, Set, Collection, Optional, Map");
      // One problem, one error: a rejected hint must not also draw the missing-hint error.
      assertThat(compilation).hadErrorCount(1);
    }

    @Test
    @DisplayName("should report the raw-container error for a raw ArrayList, not the subtype one")
    void shouldReportRawErrorForRawArrayList() {
      // "Declare the field as List" would only lead to the raw-List refusal next, so the generic
      // message, which asks for an explicit traversal, is the one that names the whole remedy.
      var raw =
          JavaFileObjects.forSourceString(
              "com.external.RawBag",
              """
              package com.external;
              import java.util.ArrayList;
              @SuppressWarnings("rawtypes")
              public record RawBag(ArrayList items) {
                  public RawBag.Builder toBuilder() { return new Builder(); }
                  public static class Builder {
                      private ArrayList items;
                      public Builder items(ArrayList i) { this.items = i; return this; }
                      public RawBag build() { return new RawBag(items); }
                  }
              }
              """);

      var spec =
          JavaFileObjects.forSourceString(
              "com.test.RawBagSpec",
              """
              package com.test;
              import org.higherkindedj.optics.Lens;
              import org.higherkindedj.optics.Traversal;
              import org.higherkindedj.optics.annotations.ImportOptics;
              import org.higherkindedj.optics.annotations.OpticsSpec;
              import org.higherkindedj.optics.annotations.ThroughField;
              import org.higherkindedj.optics.annotations.ViaBuilder;
              import com.external.RawBag;
              import java.util.ArrayList;

              @ImportOptics
              @SuppressWarnings("rawtypes")
              public interface RawBagSpec extends OpticsSpec<RawBag> {
                  @ViaBuilder
                  Lens<RawBag, ArrayList> items();

                  @ThroughField(field = "items")
                  Traversal<RawBag, Object> eachItem();
              }
              """);

      Compilation compilation = compile(raw, spec);
      assertThat(compilation).failed();
      assertThat(compilation).hadErrorContaining("Cannot auto-detect traversal for field 'items'");
      assertThat(compilation).hadErrorCount(1);
    }

    @Test
    @DisplayName("should refuse an int[] field, which the Object-array traversal cannot rebuild")
    void shouldRefusePrimitiveArrayField() {
      var counts =
          JavaFileObjects.forSourceString(
              "com.external.Counts",
              """
              package com.external;
              public record Counts(int[] values) {
                  public Counts.Builder toBuilder() { return new Builder(); }
                  public static class Builder {
                      private int[] values;
                      public Builder values(int[] v) { this.values = v; return this; }
                      public Counts build() { return new Counts(values); }
                  }
              }
              """);

      var spec =
          JavaFileObjects.forSourceString(
              "com.test.CountsSpec",
              """
              package com.test;
              import org.higherkindedj.optics.Lens;
              import org.higherkindedj.optics.Traversal;
              import org.higherkindedj.optics.annotations.ImportOptics;
              import org.higherkindedj.optics.annotations.OpticsSpec;
              import org.higherkindedj.optics.annotations.ThroughField;
              import org.higherkindedj.optics.annotations.ViaBuilder;
              import com.external.Counts;

              @ImportOptics
              public interface CountsSpec extends OpticsSpec<Counts> {
                  @ViaBuilder
                  Lens<Counts, int[]> values();

                  @ThroughField(field = "values")
                  Traversal<Counts, Integer> eachValue();
              }
              """);

      Compilation compilation = compile(counts, spec);
      assertThat(compilation).failed();
      assertThat(compilation)
          .hadErrorContaining(
              "@ThroughField: 'CountsSpec.eachValue' reaches field 'values', which is declared as"
                  + " 'int[]', an array of a primitive. The standard array traversal traverses an"
                  + " Object array, which an int[] is not, so the generated traversal would throw"
                  + " ClassCastException on first use. Name a traversal that rebuilds an int[] with"
                  + " @ThroughField(field = \"values\", traversal = \"...\"), or, where the type"
                  + " is yours, declare the field as an array of the boxed type.");
      assertThat(compilation).hadErrorCount(1);
    }

    @Test
    @DisplayName("should name the interface for a non-generic implementation, which is not raw")
    void shouldRefuseNonGenericImplementationNamingTheInterface() {
      var tags =
          JavaFileObjects.forSourceString(
              "com.external.Tags",
              """
              package com.external;
              import java.util.ArrayList;
              public class Tags extends ArrayList<String> {}
              """);
      var holder =
          JavaFileObjects.forSourceString(
              "com.external.Tagged",
              """
              package com.external;
              public record Tagged(Tags tags) {
                  public Tagged.Builder toBuilder() { return new Builder(); }
                  public static class Builder {
                      private Tags tags;
                      public Builder tags(Tags t) { this.tags = t; return this; }
                      public Tagged build() { return new Tagged(tags); }
                  }
              }
              """);

      var spec =
          JavaFileObjects.forSourceString(
              "com.test.TaggedSpec",
              """
              package com.test;
              import org.higherkindedj.optics.Lens;
              import org.higherkindedj.optics.Traversal;
              import org.higherkindedj.optics.annotations.ImportOptics;
              import org.higherkindedj.optics.annotations.OpticsSpec;
              import org.higherkindedj.optics.annotations.ThroughField;
              import org.higherkindedj.optics.annotations.ViaBuilder;
              import com.external.Tagged;
              import com.external.Tags;

              @ImportOptics
              public interface TaggedSpec extends OpticsSpec<Tagged> {
                  @ViaBuilder
                  Lens<Tagged, Tags> tags();

                  @ThroughField(field = "tags")
                  Traversal<Tagged, String> eachTag();
              }
              """);

      Compilation compilation = compile(tags, holder, spec);
      assertThat(compilation).failed();
      assertThat(compilation)
          .hadErrorContaining(
              "'TaggedSpec.eachTag' reaches field 'tags', which is declared as 'Tags' rather than"
                  + " as the List interface.");
      assertThat(compilation).hadErrorCount(1);
    }

    @Test
    @DisplayName("should report error for a lens whose focus is a type variable")
    void shouldReportErrorForTypeVariableFocus() {
      // Detection reads the lens focus; a type variable names no container to detect.
      var box =
          JavaFileObjects.forSourceString(
              "com.external.Box",
              """
              package com.external;
              public final class Box<U> {
                  private final U value;
                  public Box(U value) { this.value = value; }
                  public U value() { return value; }
                  public Box<U> withValue(U value) { return new Box<>(value); }
              }
              """);
      var spec =
          JavaFileObjects.forSourceString(
              "com.test.BoxSpec",
              """
              package com.test;
              import org.higherkindedj.optics.Lens;
              import org.higherkindedj.optics.Traversal;
              import org.higherkindedj.optics.annotations.ImportOptics;
              import org.higherkindedj.optics.annotations.OpticsSpec;
              import org.higherkindedj.optics.annotations.ThroughField;
              import org.higherkindedj.optics.annotations.Wither;
              import com.external.Box;

              @ImportOptics
              public interface BoxSpec<U> extends OpticsSpec<Box<U>> {
                  @Wither("withValue")
                  Lens<Box<U>, U> value();

                  @ThroughField(field = "value")
                  Traversal<Box<U>, Object> eachValue();
              }
              """);

      Compilation compilation = compile(box, spec);
      assertThat(compilation).failed();
      assertThat(compilation).hadErrorContaining("Cannot auto-detect traversal for field 'value'");
      assertThat(compilation).hadErrorCount(1);
    }

    @Test
    @DisplayName("should report error for a primitive field, which is no container at all")
    void shouldReportErrorForPrimitiveField() {
      var counter =
          JavaFileObjects.forSourceString(
              "com.external.Counter",
              """
              package com.external;
              public record Counter(int count) {
                  public Counter.Builder toBuilder() { return new Builder(); }
                  public static class Builder {
                      private int count;
                      public Builder count(int c) { this.count = c; return this; }
                      public Counter build() { return new Counter(count); }
                  }
              }
              """);

      var spec =
          JavaFileObjects.forSourceString(
              "com.test.CounterSpec",
              """
              package com.test;
              import org.higherkindedj.optics.Lens;
              import org.higherkindedj.optics.Traversal;
              import org.higherkindedj.optics.annotations.ImportOptics;
              import org.higherkindedj.optics.annotations.OpticsSpec;
              import org.higherkindedj.optics.annotations.ThroughField;
              import org.higherkindedj.optics.annotations.ViaBuilder;
              import com.external.Counter;

              @ImportOptics
              public interface CounterSpec extends OpticsSpec<Counter> {
                  @ViaBuilder
                  Lens<Counter, Integer> count();

                  @ThroughField(field = "count")
                  Traversal<Counter, Integer> eachCount();
              }
              """);

      Compilation compilation = compile(counter, spec);
      assertThat(compilation).failed();
      assertThat(compilation).hadErrorContaining("Cannot auto-detect traversal for field 'count'");
      assertThat(compilation).hadErrorCount(1);
    }

    @Test
    @DisplayName("should report error for raw List type")
    void shouldReportErrorForRawListType() {
      var raw =
          JavaFileObjects.forSourceString(
              "com.external.RawContainer",
              """
              package com.external;
              import java.util.List;
              @SuppressWarnings("rawtypes")
              public record RawContainer(List items) {
                  public RawContainer.Builder toBuilder() { return new Builder(); }
                  @SuppressWarnings("rawtypes")
                  public static class Builder {
                      private List items;
                      public Builder items(List i) { this.items = i; return this; }
                      public RawContainer build() { return new RawContainer(items); }
                  }
              }
              """);

      var spec =
          JavaFileObjects.forSourceString(
              "com.test.RawContainerSpec",
              """
              package com.test;
              import org.higherkindedj.optics.Lens;
              import org.higherkindedj.optics.Traversal;
              import org.higherkindedj.optics.annotations.ImportOptics;
              import org.higherkindedj.optics.annotations.OpticsSpec;
              import org.higherkindedj.optics.annotations.ThroughField;
              import org.higherkindedj.optics.annotations.ViaBuilder;
              import com.external.RawContainer;
              import java.util.List;

              @SuppressWarnings("rawtypes")
              @ImportOptics
              public interface RawContainerSpec extends OpticsSpec<RawContainer> {
                  @ViaBuilder
                  Lens<RawContainer, List> items();

                  @ThroughField(field = "items")
                  Traversal<RawContainer, Object> eachItem();
              }
              """);

      Compilation compilation = compile(raw, spec);
      assertThat(compilation).failed();
      assertThat(compilation).hadErrorContaining("Cannot auto-detect traversal");
      // One problem, one error: a rejected hint must not also draw the missing-hint error.
      assertThat(compilation).hadErrorCount(1);
    }
  }

  @Nested
  @DisplayName("Explicit Traversal Override")
  class ExplicitTraversalOverride {

    @Test
    @DisplayName("should use explicit traversal when provided")
    void shouldUseExplicitTraversalWhenProvided() {
      var team =
          JavaFileObjects.forSourceString(
              "com.external.TeamExplicit",
              """
              package com.external;
              import java.util.List;
              public record TeamExplicit(String name, List<String> members) {
                  public TeamExplicit.Builder toBuilder() { return new Builder(); }
                  public static class Builder {
                      private String name;
                      private List<String> members;
                      public Builder name(String n) { this.name = n; return this; }
                      public Builder members(List<String> m) { this.members = m; return this; }
                      public TeamExplicit build() { return new TeamExplicit(name, members); }
                  }
              }
              """);

      var spec =
          JavaFileObjects.forSourceString(
              "com.test.TeamExplicitSpec",
              """
              package com.test;
              import org.higherkindedj.optics.Lens;
              import org.higherkindedj.optics.Traversal;
              import org.higherkindedj.optics.annotations.ImportOptics;
              import org.higherkindedj.optics.annotations.OpticsSpec;
              import org.higherkindedj.optics.annotations.ThroughField;
              import org.higherkindedj.optics.annotations.ViaBuilder;
              import com.external.TeamExplicit;
              import java.util.List;

              @ImportOptics
              public interface TeamExplicitSpec extends OpticsSpec<TeamExplicit> {
                  @ViaBuilder
                  Lens<TeamExplicit, List<String>> members();

                  @ThroughField(field = "members",
                               traversal = "org.higherkindedj.optics.util.Traversals.forList()")
                  Traversal<TeamExplicit, String> eachMember();
              }
              """);

      Compilation compilation = compile(team, spec);
      assertThat(compilation).succeeded();
      assertThat(compilation)
          .generatedSourceFile("com.test.TeamExplicit")
          .contentsAsUtf8String()
          .contains("Traversals.forList()");
    }
  }

  @Nested
  @DisplayName("Field Lookup Edge Cases")
  class FieldLookupEdgeCases {

    @Test
    @DisplayName("should skip methods with parameters")
    void shouldSkipMethodsWithParameters() {
      var withMethod =
          JavaFileObjects.forSourceString(
              "com.external.WithMethod",
              """
              package com.external;
              import java.util.List;
              public class WithMethod {
                  private List<String> items;

                  // This is not a getter - it has a parameter
                  public List<String> items(int index) { return items; }

                  // This IS a valid getter
                  public List<String> getItems() { return items; }

                  public WithMethod withItems(List<String> items) {
                      WithMethod copy = new WithMethod();
                      copy.items = items;
                      return copy;
                  }
              }
              """);

      var spec =
          JavaFileObjects.forSourceString(
              "com.test.WithMethodSpec",
              """
              package com.test;
              import org.higherkindedj.optics.Lens;
              import org.higherkindedj.optics.Traversal;
              import org.higherkindedj.optics.annotations.ImportOptics;
              import org.higherkindedj.optics.annotations.OpticsSpec;
              import org.higherkindedj.optics.annotations.ThroughField;
              import org.higherkindedj.optics.annotations.Wither;
              import com.external.WithMethod;
              import java.util.List;

              @ImportOptics
              public interface WithMethodSpec extends OpticsSpec<WithMethod> {
                  @Wither(value = "withItems", getter = "getItems")
                  Lens<WithMethod, List<String>> items();

                  @ThroughField(field = "items")
                  Traversal<WithMethod, String> eachItem();
              }
              """);

      Compilation compilation = compile(withMethod, spec);
      assertThat(compilation).succeeded();
    }

    @Test
    @DisplayName("should skip private methods")
    void shouldSkipPrivateMethods() {
      var withPrivate =
          JavaFileObjects.forSourceString(
              "com.external.WithPrivate",
              """
              package com.external;
              import java.util.List;
              public class WithPrivate {
                  private List<String> items;

                  // This is not accessible - it's private
                  private List<String> items() { return items; }

                  // This IS a valid getter
                  public List<String> getItems() { return items; }

                  public WithPrivate withItems(List<String> items) {
                      WithPrivate copy = new WithPrivate();
                      copy.items = items;
                      return copy;
                  }
              }
              """);

      var spec =
          JavaFileObjects.forSourceString(
              "com.test.WithPrivateSpec",
              """
              package com.test;
              import org.higherkindedj.optics.Lens;
              import org.higherkindedj.optics.Traversal;
              import org.higherkindedj.optics.annotations.ImportOptics;
              import org.higherkindedj.optics.annotations.OpticsSpec;
              import org.higherkindedj.optics.annotations.ThroughField;
              import org.higherkindedj.optics.annotations.Wither;
              import com.external.WithPrivate;
              import java.util.List;

              @ImportOptics
              public interface WithPrivateSpec extends OpticsSpec<WithPrivate> {
                  @Wither(value = "withItems", getter = "getItems")
                  Lens<WithPrivate, List<String>> items();

                  @ThroughField(field = "items")
                  Traversal<WithPrivate, String> eachItem();
              }
              """);

      Compilation compilation = compile(withPrivate, spec);
      assertThat(compilation).succeeded();
    }

    @Test
    @DisplayName("should skip static methods")
    void shouldSkipStaticMethods() {
      var withStatic =
          JavaFileObjects.forSourceString(
              "com.external.WithStatic",
              """
              package com.external;
              import java.util.List;
              public class WithStatic {
                  private List<String> items;

                  // This is not a getter - it's static
                  public static List<String> items() { return null; }

                  // This IS a valid getter
                  public List<String> getItems() { return items; }

                  public WithStatic withItems(List<String> items) {
                      WithStatic copy = new WithStatic();
                      copy.items = items;
                      return copy;
                  }
              }
              """);

      var spec =
          JavaFileObjects.forSourceString(
              "com.test.WithStaticSpec",
              """
              package com.test;
              import org.higherkindedj.optics.Lens;
              import org.higherkindedj.optics.Traversal;
              import org.higherkindedj.optics.annotations.ImportOptics;
              import org.higherkindedj.optics.annotations.OpticsSpec;
              import org.higherkindedj.optics.annotations.ThroughField;
              import org.higherkindedj.optics.annotations.Wither;
              import com.external.WithStatic;
              import java.util.List;

              @ImportOptics
              public interface WithStaticSpec extends OpticsSpec<WithStatic> {
                  @Wither(value = "withItems", getter = "getItems")
                  Lens<WithStatic, List<String>> items();

                  @ThroughField(field = "items")
                  Traversal<WithStatic, String> eachItem();
              }
              """);

      Compilation compilation = compile(withStatic, spec);
      assertThat(compilation).succeeded();
    }

    @Test
    @DisplayName("should find a field through the getter its lens names, beside a public field")
    void shouldFindFieldViaPublicField() {
      var withPublicField =
          JavaFileObjects.forSourceString(
              "com.external.WithPublicField",
              """
              package com.external;
              import java.util.List;
              public class WithPublicField {
                  public List<String> items;

                  public List<String> getItems() { return items; }

                  public WithPublicField withItems(List<String> items) {
                      WithPublicField copy = new WithPublicField();
                      copy.items = items;
                      return copy;
                  }
              }
              """);

      var spec =
          JavaFileObjects.forSourceString(
              "com.test.WithPublicFieldSpec",
              """
              package com.test;
              import org.higherkindedj.optics.Lens;
              import org.higherkindedj.optics.Traversal;
              import org.higherkindedj.optics.annotations.ImportOptics;
              import org.higherkindedj.optics.annotations.OpticsSpec;
              import org.higherkindedj.optics.annotations.ThroughField;
              import org.higherkindedj.optics.annotations.Wither;
              import com.external.WithPublicField;
              import java.util.List;

              @ImportOptics
              public interface WithPublicFieldSpec extends OpticsSpec<WithPublicField> {
                  @Wither(value = "withItems", getter = "getItems")
                  Lens<WithPublicField, List<String>> items();

                  @ThroughField(field = "items")
                  Traversal<WithPublicField, String> eachItem();
              }
              """);

      Compilation compilation = compile(withPublicField, spec);
      assertThat(compilation).succeeded();
    }

    @Test
    @DisplayName("should not find field via private field only")
    void shouldNotFindFieldViaPrivateFieldOnly() {
      var withPrivateFieldOnly =
          JavaFileObjects.forSourceString(
              "com.external.WithPrivateFieldOnly",
              """
              package com.external;
              import java.util.List;
              public class WithPrivateFieldOnly {
                  private List<String> items;

                  public WithPrivateFieldOnly withItems(List<String> items) {
                      WithPrivateFieldOnly copy = new WithPrivateFieldOnly();
                      copy.items = items;
                      return copy;
                  }
              }
              """);

      var spec =
          JavaFileObjects.forSourceString(
              "com.test.WithPrivateFieldOnlySpec",
              """
              package com.test;
              import org.higherkindedj.optics.Traversal;
              import org.higherkindedj.optics.annotations.ImportOptics;
              import org.higherkindedj.optics.annotations.OpticsSpec;
              import org.higherkindedj.optics.annotations.ThroughField;
              import com.external.WithPrivateFieldOnly;

              @ImportOptics
              public interface WithPrivateFieldOnlySpec extends OpticsSpec<WithPrivateFieldOnly> {
                  @ThroughField(field = "items")
                  Traversal<WithPrivateFieldOnly, String> eachItem();
              }
              """);

      Compilation compilation = compile(withPrivateFieldOnly, spec);
      assertThat(compilation).failed();
      assertThat(compilation).hadErrorContaining("field 'items' not found");
    }
  }

  @Nested
  @DisplayName("Field Lookup via Different Accessors")
  class FieldLookupViaAccessors {

    @Test
    @DisplayName("should find field via JavaBean getter")
    void shouldFindFieldViaJavaBeanGetter() {
      var bean =
          JavaFileObjects.forSourceString(
              "com.external.JavaBean",
              """
              package com.external;
              import java.util.List;
              public class JavaBean {
                  private List<String> items;

                  public List<String> getItems() { return items; }
                  public void setItems(List<String> items) { this.items = items; }

                  public JavaBean withItems(List<String> items) {
                      JavaBean copy = new JavaBean();
                      copy.items = items;
                      return copy;
                  }
              }
              """);

      var spec =
          JavaFileObjects.forSourceString(
              "com.test.JavaBeanSpec",
              """
              package com.test;
              import org.higherkindedj.optics.Lens;
              import org.higherkindedj.optics.Traversal;
              import org.higherkindedj.optics.annotations.ImportOptics;
              import org.higherkindedj.optics.annotations.OpticsSpec;
              import org.higherkindedj.optics.annotations.ThroughField;
              import org.higherkindedj.optics.annotations.Wither;
              import com.external.JavaBean;
              import java.util.List;

              @ImportOptics
              public interface JavaBeanSpec extends OpticsSpec<JavaBean> {
                  @Wither(value = "withItems", getter = "getItems")
                  Lens<JavaBean, List<String>> items();

                  @ThroughField(field = "items")
                  Traversal<JavaBean, String> eachItem();
              }
              """);

      Compilation compilation = compile(bean, spec);
      assertThat(compilation).succeeded();
      assertThat(compilation)
          .generatedSourceFile("com.test.JavaBean")
          .contentsAsUtf8String()
          .contains("Traversals.forList()");
    }

    @Test
    @DisplayName("should find field via record-style accessor")
    void shouldFindFieldViaRecordStyleAccessor() {
      var record =
          JavaFileObjects.forSourceString(
              "com.external.SimpleRecord",
              """
              package com.external;
              import java.util.List;
              public record SimpleRecord(List<String> items) {
                  public SimpleRecord.Builder toBuilder() { return new Builder(); }
                  public static class Builder {
                      private List<String> items;
                      public Builder items(List<String> i) { this.items = i; return this; }
                      public SimpleRecord build() { return new SimpleRecord(items); }
                  }
              }
              """);

      var spec =
          JavaFileObjects.forSourceString(
              "com.test.SimpleRecordSpec",
              """
              package com.test;
              import org.higherkindedj.optics.Lens;
              import org.higherkindedj.optics.Traversal;
              import org.higherkindedj.optics.annotations.ImportOptics;
              import org.higherkindedj.optics.annotations.OpticsSpec;
              import org.higherkindedj.optics.annotations.ThroughField;
              import org.higherkindedj.optics.annotations.ViaBuilder;
              import com.external.SimpleRecord;
              import java.util.List;

              @ImportOptics
              public interface SimpleRecordSpec extends OpticsSpec<SimpleRecord> {
                  @ViaBuilder
                  Lens<SimpleRecord, List<String>> items();

                  @ThroughField(field = "items")
                  Traversal<SimpleRecord, String> eachItem();
              }
              """);

      Compilation compilation = compile(record, spec);
      assertThat(compilation).succeeded();
      assertThat(compilation)
          .generatedSourceFile("com.test.SimpleRecord")
          .contentsAsUtf8String()
          .contains("Traversals.forList()");
    }

    @Test
    @DisplayName("should find field via boolean is-getter")
    void shouldFindFieldViaBooleanIsGetter() {
      var config =
          JavaFileObjects.forSourceString(
              "com.external.Config",
              """
              package com.external;
              import java.util.Optional;
              public class Config {
                  private Optional<Boolean> enabled;

                  public Optional<Boolean> isEnabled() { return enabled; }

                  public Config withEnabled(Optional<Boolean> enabled) {
                      Config copy = new Config();
                      copy.enabled = enabled;
                      return copy;
                  }
              }
              """);

      var spec =
          JavaFileObjects.forSourceString(
              "com.test.ConfigSpec",
              """
              package com.test;
              import org.higherkindedj.optics.Lens;
              import org.higherkindedj.optics.Traversal;
              import org.higherkindedj.optics.annotations.ImportOptics;
              import org.higherkindedj.optics.annotations.OpticsSpec;
              import org.higherkindedj.optics.annotations.ThroughField;
              import org.higherkindedj.optics.annotations.Wither;
              import com.external.Config;
              import java.util.Optional;

              @ImportOptics
              public interface ConfigSpec extends OpticsSpec<Config> {
                  @Wither(value = "withEnabled", getter = "isEnabled")
                  Lens<Config, Optional<Boolean>> enabled();

                  @ThroughField(field = "enabled")
                  Traversal<Config, Boolean> maybeEnabled();
              }
              """);

      Compilation compilation = compile(config, spec);
      assertThat(compilation).succeeded();
      assertThat(compilation)
          .generatedSourceFile("com.test.Config")
          .contentsAsUtf8String()
          .contains("Traversals.forOptional()");
    }
  }

  @Test
  @DisplayName("auto-detects through a field whose type the spec instantiates")
  void autoDetectsThroughAnInstantiatedFieldType() {
    final var holder =
        JavaFileObjects.forSourceString(
            "com.external.Holder",
            """
            package com.external;

            public class Holder<T> {
                private T items;
                public T items() { return items; }
                public Holder<T> withItems(T items) {
                    Holder<T> copy = new Holder<>();
                    copy.items = items;
                    return copy;
                }
            }
            """);

    final var specInterface =
        JavaFileObjects.forSourceString(
            "com.myapp.HolderOpticsSpec",
            """
            package com.myapp;

            import com.external.Holder;
            import java.util.List;
            import org.higherkindedj.optics.Lens;
            import org.higherkindedj.optics.Traversal;
            import org.higherkindedj.optics.annotations.ImportOptics;
            import org.higherkindedj.optics.annotations.OpticsSpec;
            import org.higherkindedj.optics.annotations.ThroughField;
            import org.higherkindedj.optics.annotations.Wither;

            @ImportOptics
            public interface HolderOpticsSpec extends OpticsSpec<Holder<List<String>>> {
                @Wither("withItems")
                Lens<Holder<List<String>>, List<String>> items();

                @ThroughField(field = "items")
                Traversal<Holder<List<String>>, String> eachItem();
            }
            """);

    // The accessor is declared 'T items()'. Read off the element that is a type variable, which
    // no container detection can match; under Holder<List<String>> it is List<String>.
    Compilation compilation = compile(holder, specInterface);

    assertThat(compilation).succeeded();
  }

  @Test
  @DisplayName("a raw source type is refused before auto-detection runs")
  void rawSourceTypeIsRefusedBeforeAutoDetection() {
    final var holder =
        JavaFileObjects.forSourceString(
            "com.external.RawHolder",
            """
            package com.external;

            import java.util.List;

            public class RawHolder<T> {
                private List<String> items;
                public List<String> items() { return items; }
                public RawHolder<T> withItems(List<String> items) {
                    RawHolder<T> copy = new RawHolder<>();
                    copy.items = items;
                    return copy;
                }
            }
            """);

    final var specInterface =
        JavaFileObjects.forSourceString(
            "com.myapp.RawOpticsSpec",
            """
            package com.myapp;

            import com.external.RawHolder;
            import java.util.List;
            import org.higherkindedj.optics.Lens;
            import org.higherkindedj.optics.Traversal;
            import org.higherkindedj.optics.annotations.ImportOptics;
            import org.higherkindedj.optics.annotations.OpticsSpec;
            import org.higherkindedj.optics.annotations.ThroughField;
            import org.higherkindedj.optics.annotations.Wither;

            @ImportOptics
            @SuppressWarnings("rawtypes")
            public interface RawOpticsSpec extends OpticsSpec<RawHolder> {
                @Wither("withItems")
                Lens<RawHolder, List<String>> items();

                @ThroughField(field = "items")
                Traversal<RawHolder, String> eachItem();
            }
            """);

    // Every optic generated from a raw source names it raw, so the spec is refused at its own
    // declaration (#771) rather than auto-detection reading members javac would erase.
    Compilation compilation = compile(holder, specInterface);

    assertThat(compilation).failed();
    assertThat(compilation)
        .hadErrorContaining(
            "'RawOpticsSpec' declares OpticsSpec<RawHolder>, which names the raw type"
                + " 'RawHolder'.");
    assertThat(compilation).hadErrorCount(1);
  }

  @Nested
  @DisplayName("Checked composition: the auto-detected path composes without the raw cast")
  class CheckedComposition {

    private JavaFileObject bag() {
      return JavaFileObjects.forSourceString(
          "com.external.Bag",
          """
          package com.external;
          import java.util.List;
          public record Bag(List<String> items) {
              public Bag.Builder toBuilder() { return new Builder().items(items); }
              public static class Builder {
                  private List<String> items;
                  public Builder items(List<String> i) { this.items = i; return this; }
                  public Bag build() { return new Bag(items); }
              }
          }
          """);
    }

    private JavaFileObject bagSpec(String traversalMethod) {
      return JavaFileObjects.forSourceString(
          "com.test.BagSpec",
          """
          package com.test;
          import java.util.List;
          import org.higherkindedj.optics.Lens;
          import org.higherkindedj.optics.Traversal;
          import org.higherkindedj.optics.annotations.ImportOptics;
          import org.higherkindedj.optics.annotations.OpticsSpec;
          import org.higherkindedj.optics.annotations.ThroughField;
          import org.higherkindedj.optics.annotations.ViaBuilder;
          import com.external.Bag;

          @ImportOptics
          public interface BagSpec extends OpticsSpec<Bag> {
              @ViaBuilder
              Lens<Bag, List<String>> items();

          %s
          }
          """
              .formatted(traversalMethod));
    }

    @Test
    @DisplayName("emits no cast and no suppression; the flags run as the ratchet that keeps it so")
    void uncastCompositionHoldsUnderConsumerFlags() {
      Compilation compilation =
          javac()
              .withProcessors(new ImportOpticsProcessor())
              .withOptions("-Xlint:unchecked,rawtypes", "-Werror")
              .compile(
                  bag(),
                  bagSpec(
                      """
                          @ThroughField(field = "items")
                          Traversal<Bag, String> eachItem();
                      """));

      assertThat(compilation).succeeded();
      assertThat(compilation)
          .generatedSourceFile("com.test.Bag")
          .contentsAsUtf8String()
          .contains("lens.andThen(org.higherkindedj.optics.util.Traversals.forList())");
      assertThat(compilation)
          .generatedSourceFile("com.test.Bag")
          .contentsAsUtf8String()
          .doesNotContain("(Traversal)");
      assertThat(compilation)
          .generatedSourceFile("com.test.Bag")
          .contentsAsUtf8String()
          .doesNotContain("@SuppressWarnings");
    }

    @Test
    @DisplayName("an explicit traversal keeps the cast and the suppression")
    void explicitTraversalKeepsTheCast() {
      Compilation compilation =
          compile(
              bag(),
              bagSpec(
                  """
                      @ThroughField(
                          field = "items",
                          traversal = "org.higherkindedj.optics.util.Traversals.forList()")
                      Traversal<Bag, String> eachItem();
                  """));

      assertThat(compilation).succeeded();
      assertThat(compilation)
          .generatedSourceFile("com.test.Bag")
          .contentsAsUtf8String()
          .contains("andThen((Traversal)");
      assertThat(compilation)
          .generatedSourceFile("com.test.Bag")
          .contentsAsUtf8String()
          .contains("@SuppressWarnings(\"unchecked\")");
    }

    @Test
    @DisplayName("a focus that is not the container's element is refused at the declaration")
    void focusMismatchIsRefusedAtTheDeclaration() {
      Compilation compilation =
          compile(
              bag(),
              bagSpec(
                  """
                      @ThroughField(field = "items")
                      Traversal<Bag, Integer> eachItem();
                  """));

      assertThat(compilation).failed();
      assertThat(compilation)
          .hadErrorContaining(
              "@ThroughField: 'BagSpec.eachItem' declares focus 'Integer' over field 'items' of"
                  + " type 'List<String>', whose elements the standard traversal hands back as"
                  + " 'String'. A focus that does not contain that type could only compile"
                  + " through a cast, throwing ClassCastException on first use where it narrows"
                  + " and letting ill-typed writes through where it widens. Declare the focus as"
                  + " 'String', or name a traversal of your own with @ThroughField(field ="
                  + " \"items\", traversal = \"...\").");
      assertThat(compilation).hadErrorCount(1);
    }

    @Test
    @DisplayName("a Map focus is held to the value type")
    void mapFocusHeldToTheValueType() {
      var box =
          JavaFileObjects.forSourceString(
              "com.external.Box",
              """
              package com.external;
              import java.util.Map;
              public record Box(Map<String, Integer> scores) {
                  public Box.Builder toBuilder() { return new Builder().scores(scores); }
                  public static class Builder {
                      private Map<String, Integer> scores;
                      public Builder scores(Map<String, Integer> s) { this.scores = s; return this; }
                      public Box build() { return new Box(scores); }
                  }
              }
              """);
      var spec =
          JavaFileObjects.forSourceString(
              "com.test.BoxSpec",
              """
              package com.test;
              import java.util.Map;
              import org.higherkindedj.optics.Lens;
              import org.higherkindedj.optics.Traversal;
              import org.higherkindedj.optics.annotations.ImportOptics;
              import org.higherkindedj.optics.annotations.OpticsSpec;
              import org.higherkindedj.optics.annotations.ThroughField;
              import org.higherkindedj.optics.annotations.ViaBuilder;
              import com.external.Box;

              @ImportOptics
              public interface BoxSpec extends OpticsSpec<Box> {
                  @ViaBuilder
                  Lens<Box, Map<String, Integer>> scores();

                  @ThroughField(field = "scores")
                  Traversal<Box, String> eachScore();
              }
              """);

      Compilation compilation = compile(box, spec);

      assertThat(compilation).failed();
      assertThat(compilation)
          .hadErrorContaining("whose values the standard traversal hands back as 'Integer'");
      assertThat(compilation).hadErrorCount(1);
    }

    @Test
    @DisplayName("an extends-wildcard focus keeps the cast, held to the bound")
    void extendsWildcardKeepsTheCastAndTheBound() {
      var crate =
          JavaFileObjects.forSourceString(
              "com.external.Crate",
              """
              package com.external;
              import java.util.List;
              public record Crate(List<? extends CharSequence> items) {
                  public Crate.Builder toBuilder() { return new Builder().items(items); }
                  public static class Builder {
                      private List<? extends CharSequence> items;
                      public Builder items(List<? extends CharSequence> i) { this.items = i; return this; }
                      public Crate build() { return new Crate(items); }
                  }
              }
              """);
      var accepted =
          JavaFileObjects.forSourceString(
              "com.test.CrateSpec",
              """
              package com.test;
              import java.util.List;
              import org.higherkindedj.optics.Lens;
              import org.higherkindedj.optics.Traversal;
              import org.higherkindedj.optics.annotations.ImportOptics;
              import org.higherkindedj.optics.annotations.OpticsSpec;
              import org.higherkindedj.optics.annotations.ThroughField;
              import org.higherkindedj.optics.annotations.ViaBuilder;
              import com.external.Crate;

              @ImportOptics
              public interface CrateSpec extends OpticsSpec<Crate> {
                  @ViaBuilder
                  Lens<Crate, List<? extends CharSequence>> items();

                  @ThroughField(field = "items")
                  Traversal<Crate, CharSequence> eachItem();
              }
              """);

      Compilation compilation = compile(crate, accepted);

      assertThat(compilation).succeeded();
      assertThat(compilation)
          .generatedSourceFile("com.test.Crate")
          .contentsAsUtf8String()
          .contains("andThen((Traversal)");

      var mismatched =
          JavaFileObjects.forSourceString(
              "com.test.CrateSpec",
              """
              package com.test;
              import java.util.List;
              import org.higherkindedj.optics.Lens;
              import org.higherkindedj.optics.Traversal;
              import org.higherkindedj.optics.annotations.ImportOptics;
              import org.higherkindedj.optics.annotations.OpticsSpec;
              import org.higherkindedj.optics.annotations.ThroughField;
              import org.higherkindedj.optics.annotations.ViaBuilder;
              import com.external.Crate;

              @ImportOptics
              public interface CrateSpec extends OpticsSpec<Crate> {
                  @ViaBuilder
                  Lens<Crate, List<? extends CharSequence>> items();

                  @ThroughField(field = "items")
                  Traversal<Crate, String> eachItem();
              }
              """);

      Compilation rejected = compile(crate, mismatched);

      assertThat(rejected).failed();
      assertThat(rejected)
          .hadErrorContaining("whose elements the standard traversal hands back as 'CharSequence'");
      assertThat(rejected).hadErrorCount(1);
    }

    @Test
    @DisplayName("a wildcard focus containing the element stays accepted, uncast")
    void wildcardFocusContainingTheElementStaysAccepted() {
      // '? extends CharSequence' contains String, and the uncast composition's
      // Traversal<Bag, String> is a subtype of the declared return by the same containment, so
      // the shape that always compiled keeps compiling, now without the cast.
      Compilation compilation =
          compile(
              bag(),
              bagSpec(
                  """
                      @ThroughField(field = "items")
                      Traversal<Bag, ? extends CharSequence> eachItem();
                  """));

      assertThat(compilation).succeeded();
      assertThat(compilation)
          .generatedSourceFile("com.test.Bag")
          .contentsAsUtf8String()
          .doesNotContain("(Traversal)");
    }

    @Test
    @DisplayName("a wildcard focus that does not contain the element is refused")
    void wildcardFocusMismatchRefused() {
      Compilation compilation =
          compile(
              bag(),
              bagSpec(
                  """
                      @ThroughField(field = "items")
                      Traversal<Bag, ? extends Number> eachItem();
                  """));

      assertThat(compilation).failed();
      assertThat(compilation).hadErrorContaining("declares focus '? extends Number'");
      assertThat(compilation).hadErrorCount(1);
    }

    @Test
    @DisplayName("a widening focus is refused: containment, not assignability")
    void wideningFocusRefused() {
      // Traversal<Bag, CharSequence> over List<String> compiled in 0.4.10; its modify could then
      // write any CharSequence into a List<String>. Containment refuses it where a supertype
      // check would not.
      Compilation compilation =
          compile(
              bag(),
              bagSpec(
                  """
                      @ThroughField(field = "items")
                      Traversal<Bag, CharSequence> eachItem();
                  """));

      assertThat(compilation).failed();
      assertThat(compilation).hadErrorContaining("declares focus 'CharSequence'");
      assertThat(compilation)
          .hadErrorContaining("whose elements the standard traversal hands back as 'String'");
      assertThat(compilation).hadErrorCount(1);
    }

    @Test
    @DisplayName("an explicit traversal is the escape hatch: the focus is the author's to choose")
    void explicitTraversalIsTheEscapeHatch() {
      // The diagnostic's own remedy: the same mismatched focus the auto-detected path refuses is
      // accepted with an explicit traversal, which is the author's undertaking.
      Compilation compilation =
          compile(
              bag(),
              bagSpec(
                  """
                      @ThroughField(
                          field = "items",
                          traversal = "org.higherkindedj.optics.util.Traversals.forList()")
                      Traversal<Bag, Integer> eachItem();
                  """));

      assertThat(compilation).succeeded();
    }

    @Test
    @DisplayName("a super-wildcard element hands back Object, and the focus is held to that")
    void superWildcardElementHoldsTheFocusToObject() {
      var crate =
          JavaFileObjects.forSourceString(
              "com.external.SCrate",
              """
              package com.external;
              import java.util.List;
              public record SCrate(List<? super String> items) {
                  public SCrate.Builder toBuilder() { return new Builder().items(items); }
                  public static class Builder {
                      private List<? super String> items;
                      public Builder items(List<? super String> i) { this.items = i; return this; }
                      public SCrate build() { return new SCrate(items); }
                  }
              }
              """);
      var spec =
          JavaFileObjects.forSourceString(
              "com.test.SCrateSpec",
              """
              package com.test;
              import java.util.List;
              import org.higherkindedj.optics.Lens;
              import org.higherkindedj.optics.Traversal;
              import org.higherkindedj.optics.annotations.ImportOptics;
              import org.higherkindedj.optics.annotations.OpticsSpec;
              import org.higherkindedj.optics.annotations.ThroughField;
              import org.higherkindedj.optics.annotations.ViaBuilder;
              import com.external.SCrate;

              @ImportOptics
              public interface SCrateSpec extends OpticsSpec<SCrate> {
                  @ViaBuilder
                  Lens<SCrate, List<? super String>> items();

                  @ThroughField(field = "items")
                  Traversal<SCrate, Integer> eachItem();
              }
              """);

      Compilation compilation = compile(crate, spec);

      assertThat(compilation).failed();
      assertThat(compilation)
          .hadErrorContaining("whose elements the standard traversal hands back as 'Object'");
      assertThat(compilation).hadErrorCount(1);
    }

    @Test
    @DisplayName("an Optional focus is held to its element")
    void optionalFocusHeldToItsElement() {
      var holder =
          JavaFileObjects.forSourceString(
              "com.external.NameHolder",
              """
              package com.external;
              import java.util.Optional;
              public record NameHolder(Optional<String> name) {
                  public NameHolder.Builder toBuilder() { return new Builder().name(name); }
                  public static class Builder {
                      private Optional<String> name;
                      public Builder name(Optional<String> n) { this.name = n; return this; }
                      public NameHolder build() { return new NameHolder(name); }
                  }
              }
              """);
      var spec =
          JavaFileObjects.forSourceString(
              "com.test.NameHolderSpec",
              """
              package com.test;
              import java.util.Optional;
              import org.higherkindedj.optics.Lens;
              import org.higherkindedj.optics.Traversal;
              import org.higherkindedj.optics.annotations.ImportOptics;
              import org.higherkindedj.optics.annotations.OpticsSpec;
              import org.higherkindedj.optics.annotations.ThroughField;
              import org.higherkindedj.optics.annotations.ViaBuilder;
              import com.external.NameHolder;

              @ImportOptics
              public interface NameHolderSpec extends OpticsSpec<NameHolder> {
                  @ViaBuilder
                  Lens<NameHolder, Optional<String>> name();

                  @ThroughField(field = "name")
                  Traversal<NameHolder, Integer> theName();
              }
              """);

      Compilation compilation = compile(holder, spec);

      assertThat(compilation).failed();
      assertThat(compilation)
          .hadErrorContaining("whose element the standard traversal hands back as 'String'");
      assertThat(compilation).hadErrorCount(1);
    }

    @Test
    @DisplayName("a Map focus of the value type composes uncast")
    void mapValueFocusComposesUncast() {
      var box =
          JavaFileObjects.forSourceString(
              "com.external.ScoreBox",
              """
              package com.external;
              import java.util.Map;
              public record ScoreBox(Map<String, Integer> scores) {
                  public ScoreBox.Builder toBuilder() { return new Builder().scores(scores); }
                  public static class Builder {
                      private Map<String, Integer> scores;
                      public Builder scores(Map<String, Integer> s) { this.scores = s; return this; }
                      public ScoreBox build() { return new ScoreBox(scores); }
                  }
              }
              """);
      var spec =
          JavaFileObjects.forSourceString(
              "com.test.ScoreBoxSpec",
              """
              package com.test;
              import java.util.Map;
              import org.higherkindedj.optics.Lens;
              import org.higherkindedj.optics.Traversal;
              import org.higherkindedj.optics.annotations.ImportOptics;
              import org.higherkindedj.optics.annotations.OpticsSpec;
              import org.higherkindedj.optics.annotations.ThroughField;
              import org.higherkindedj.optics.annotations.ViaBuilder;
              import com.external.ScoreBox;

              @ImportOptics
              public interface ScoreBoxSpec extends OpticsSpec<ScoreBox> {
                  @ViaBuilder
                  Lens<ScoreBox, Map<String, Integer>> scores();

                  @ThroughField(field = "scores")
                  Traversal<ScoreBox, Integer> eachScore();
              }
              """);

      Compilation compilation = compile(box, spec);

      assertThat(compilation).succeeded();
      assertThat(compilation)
          .generatedSourceFile("com.test.ScoreBox")
          .contentsAsUtf8String()
          .doesNotContain("(Traversal)");
    }

    @Test
    @DisplayName("a super-wildcard focus stays on the cast path, with nothing to hold it to")
    void superWildcardStaysOnTheCastPath() {
      var crate =
          JavaFileObjects.forSourceString(
              "com.external.Crate",
              """
              package com.external;
              import java.util.List;
              public record Crate(List<? super String> items) {
                  public Crate.Builder toBuilder() { return new Builder().items(items); }
                  public static class Builder {
                      private List<? super String> items;
                      public Builder items(List<? super String> i) { this.items = i; return this; }
                      public Crate build() { return new Crate(items); }
                  }
              }
              """);
      var spec =
          JavaFileObjects.forSourceString(
              "com.test.CrateSpec",
              """
              package com.test;
              import java.util.List;
              import org.higherkindedj.optics.Lens;
              import org.higherkindedj.optics.Traversal;
              import org.higherkindedj.optics.annotations.ImportOptics;
              import org.higherkindedj.optics.annotations.OpticsSpec;
              import org.higherkindedj.optics.annotations.ThroughField;
              import org.higherkindedj.optics.annotations.ViaBuilder;
              import com.external.Crate;

              @ImportOptics
              public interface CrateSpec extends OpticsSpec<Crate> {
                  @ViaBuilder
                  Lens<Crate, List<? super String>> items();

                  @ThroughField(field = "items")
                  Traversal<Crate, Object> eachItem();
              }
              """);

      Compilation compilation = compile(crate, spec);

      assertThat(compilation).succeeded();
      assertThat(compilation)
          .generatedSourceFile("com.test.Crate")
          .contentsAsUtf8String()
          .contains("andThen((Traversal)");
    }

    @Test
    @DisplayName("a spec variable outside the lens focus leaves the composition checked")
    void unrelatedSpecVariableLeavesTheCompositionChecked() {
      var pair =
          JavaFileObjects.forSourceString(
              "com.external.Pair",
              """
              package com.external;
              import java.util.List;
              public record Pair<U, W>(List<U> items, W tag) {
                  public Pair.Builder<U, W> toBuilder() {
                      return new Builder<U, W>().items(items).tag(tag);
                  }
                  public static class Builder<U, W> {
                      private List<U> items;
                      private W tag;
                      public Builder<U, W> items(List<U> i) { this.items = i; return this; }
                      public Builder<U, W> tag(W t) { this.tag = t; return this; }
                      public Pair<U, W> build() { return new Pair<>(items, tag); }
                  }
              }
              """);
      var spec =
          JavaFileObjects.forSourceString(
              "com.test.PairSpec",
              """
              package com.test;
              import java.util.List;
              import org.higherkindedj.optics.Lens;
              import org.higherkindedj.optics.Traversal;
              import org.higherkindedj.optics.annotations.ImportOptics;
              import org.higherkindedj.optics.annotations.OpticsSpec;
              import org.higherkindedj.optics.annotations.ThroughField;
              import org.higherkindedj.optics.annotations.ViaBuilder;
              import com.external.Pair;

              @ImportOptics
              public interface PairSpec<U, W> extends OpticsSpec<Pair<U, W>> {
                  @ViaBuilder
                  Lens<Pair<U, W>, List<U>> items();

                  @ThroughField(field = "items")
                  Traversal<Pair<U, W>, U> eachItem();
              }
              """);

      Compilation compilation =
          javac()
              .withProcessors(new ImportOpticsProcessor())
              .withOptions("-Xlint:unchecked,rawtypes", "-Werror")
              .compile(pair, spec);

      assertThat(compilation).succeeded();
      assertThat(compilation)
          .generatedSourceFile("com.test.Pair")
          .contentsAsUtf8String()
          .doesNotContain("(Traversal)");
    }

    @Test
    @DisplayName("a lens focus naming a variable the source never mentions is refused at the lens")
    void aLensFocusNamingAVariableOutsideTheSourceIsRefused() {
      // A getter reads only what the source type names, so a lens focus naming one of the spec's
      // own variables that the source never mentions, the Map key K here, is reached only by an
      // unchecked read of a raw accessor. That lens is refused at the spec, so the traversal
      // through
      // it is never generated, and the cast it would have kept is never needed.
      var tagged =
          JavaFileObjects.forSourceString(
              "com.external.Tagged",
              """
              package com.external;
              import java.util.Map;
              @SuppressWarnings({"rawtypes", "unchecked"})
              public class Tagged<V> {
                  private final Map tags;
                  public Tagged(Map tags) { this.tags = tags; }
                  public Map tags() { return tags; }
                  public Builder<V> toBuilder() { return new Builder<V>().tags(tags); }
                  public static class Builder<V> {
                      private Map tags;
                      public Builder<V> tags(Map t) { this.tags = t; return this; }
                      public Tagged<V> build() { return new Tagged<>(tags); }
                  }
              }
              """);
      var spec =
          JavaFileObjects.forSourceString(
              "com.test.TaggedSpec",
              """
              package com.test;
              import java.util.Map;
              import org.higherkindedj.optics.Lens;
              import org.higherkindedj.optics.Traversal;
              import org.higherkindedj.optics.annotations.ImportOptics;
              import org.higherkindedj.optics.annotations.OpticsSpec;
              import org.higherkindedj.optics.annotations.ThroughField;
              import org.higherkindedj.optics.annotations.ViaBuilder;
              import com.external.Tagged;

              @ImportOptics
              public interface TaggedSpec<K, V> extends OpticsSpec<Tagged<V>> {
                  @ViaBuilder
                  Lens<Tagged<V>, Map<K, V>> tags();

                  @ThroughField(field = "tags")
                  Traversal<Tagged<V>, V> eachTag();
              }
              """);

      Compilation compilation = compile(tagged, spec);

      assertThat(compilation).failed();
      assertThat(compilation)
          .hadErrorContaining(
              "'tags()' reads the raw type 'Map', which reaches the lens's focus 'Map<K, V>' only"
                  + " through an unchecked conversion.");
    }
  }

  @Nested
  @DisplayName("A getter the source inherits, or one the lens names")
  class InheritedAndNamedGetters {

    /** A base class that declares the getters, which the source inherits. */
    private static final JavaFileObject BASE =
        JavaFileObjects.forSourceString(
            "com.external.Base",
            """
            package com.external;
            import java.util.List;
            public class Base {
                protected final List<String> members;
                protected Base(List<String> members) { this.members = members; }
                public List<String> members() { return members; }
                public List<String> getRoster() { return members; }
            }
            """);

    /** The source, which declares no getter of its own. */
    private static final JavaFileObject TEAM =
        JavaFileObjects.forSourceString(
            "com.external.Team",
            """
            package com.external;
            import java.util.List;
            public final class Team extends Base {
                public Team(List<String> members) { super(members); }
                public Team withMembers(List<String> members) { return new Team(members); }
            }
            """);

    private static JavaFileObject spec(String wither) {
      return JavaFileObjects.forSourceString(
          "com.test.TeamSpec",
          """
          package com.test;
          import com.external.Team;
          import java.util.List;
          import org.higherkindedj.optics.Lens;
          import org.higherkindedj.optics.Traversal;
          import org.higherkindedj.optics.annotations.ImportOptics;
          import org.higherkindedj.optics.annotations.OpticsSpec;
          import org.higherkindedj.optics.annotations.ThroughField;
          import org.higherkindedj.optics.annotations.Wither;

          @ImportOptics
          public interface TeamSpec extends OpticsSpec<Team> {
              %s
              Lens<Team, List<String>> members();

              @ThroughField(field = "members")
              Traversal<Team, String> eachMember();
          }
          """
              .formatted(wither));
    }

    @Test
    @DisplayName("should auto-detect a field whose getter the source inherits")
    void shouldAutoDetectAnInheritedGetter() throws Exception {
      var compiled = RuntimeCompilationHelper.compile(BASE, TEAM, spec("@Wither(\"withMembers\")"));

      Object team =
          compiled
              .loadClass("com.external.Team")
              .getConstructor(List.class)
              .newInstance(List.of("ada"));
      @SuppressWarnings("unchecked") // the generated method's type arguments erase to these
      Traversal<Object, String> eachMember =
          (Traversal<Object, String>) compiled.invokeStatic("com.test.Team", "eachMember");

      Assertions.assertThat(Traversals.getAll(eachMember, team)).containsExactly("ada");
    }

    @Test
    @DisplayName("should auto-detect through an inherited getter the lens names")
    void shouldAutoDetectAnInheritedGetterTheLensNames() {
      Compilation compilation =
          compile(BASE, TEAM, spec("@Wither(value = \"withMembers\", getter = \"getRoster\")"));

      assertThat(compilation).succeeded();
      assertThat(compilation)
          .generatedSourceFile("com.test.Team")
          .contentsAsUtf8String()
          .contains("return lens.andThen(org.higherkindedj.optics.util.Traversals.forList());");
    }

    @Test
    @DisplayName(
        "should auto-detect through a getter the lens names, spelt otherwise than the field")
    void shouldAutoDetectAGetterTheLensNames() {
      var roster =
          JavaFileObjects.forSourceString(
              "com.external.Roster",
              """
              package com.external;
              import java.util.List;
              public final class Roster {
                  private final List<String> people;
                  public Roster(List<String> people) { this.people = people; }
                  public List<String> readPeople() { return people; }
                  public Roster withPeople(List<String> people) { return new Roster(people); }
              }
              """);
      var rosterSpec =
          JavaFileObjects.forSourceString(
              "com.test.RosterSpec",
              """
              package com.test;
              import com.external.Roster;
              import java.util.List;
              import org.higherkindedj.optics.Lens;
              import org.higherkindedj.optics.Traversal;
              import org.higherkindedj.optics.annotations.ImportOptics;
              import org.higherkindedj.optics.annotations.OpticsSpec;
              import org.higherkindedj.optics.annotations.ThroughField;
              import org.higherkindedj.optics.annotations.Wither;

              @ImportOptics
              public interface RosterSpec extends OpticsSpec<Roster> {
                  @Wither(value = "withPeople", getter = "readPeople")
                  Lens<Roster, List<String>> people();

                  @ThroughField(field = "people")
                  Traversal<Roster, String> eachPerson();
              }
              """);

      assertThat(compile(roster, rosterSpec)).succeeded();
    }

    @Test
    @DisplayName("should auto-detect a field whose getter is an interface's default method")
    void shouldAutoDetectADefaultGetter() {
      var hasMembers =
          JavaFileObjects.forSourceString(
              "com.external.HasMembers",
              """
              package com.external;
              import java.util.List;
              public interface HasMembers {
                  List<String> raw();
                  default List<String> members() { return raw(); }
              }
              """);
      var club =
          JavaFileObjects.forSourceString(
              "com.external.Team",
              """
              package com.external;
              import java.util.List;
              public final class Team implements HasMembers {
                  private final List<String> members;
                  public Team(List<String> members) { this.members = members; }
                  @Override public List<String> raw() { return members; }
                  public Team withMembers(List<String> members) { return new Team(members); }
              }
              """);

      assertThat(compile(hasMembers, club, spec("@Wither(\"withMembers\")"))).succeeded();
    }
  }
}
