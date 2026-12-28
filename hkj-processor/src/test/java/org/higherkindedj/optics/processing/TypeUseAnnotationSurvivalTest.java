// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.optics.processing;

import static com.google.testing.compile.CompilationSubject.assertThat;
import static com.google.testing.compile.Compiler.javac;
import static org.higherkindedj.optics.processing.GeneratorTestHelper.assertGeneratedCodeContains;
import static org.higherkindedj.optics.processing.GeneratorTestHelper.assertGeneratedCodeContainsRaw;
import static org.higherkindedj.optics.processing.GeneratorTestHelper.assertGeneratedCodeDoesNotContain;
import static org.higherkindedj.optics.processing.GeneratorTestHelper.classDirectory;
import static org.higherkindedj.optics.processing.GeneratorTestHelper.classpathWith;

import com.google.testing.compile.Compilation;
import com.google.testing.compile.JavaFileObjects;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.io.Writer;
import java.lang.classfile.Annotation;
import java.lang.classfile.AnnotationElement;
import java.lang.classfile.AnnotationValue;
import java.lang.classfile.ClassFile;
import java.lang.classfile.attribute.RuntimeVisibleAnnotationsAttribute;
import java.lang.constant.ClassDesc;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;
import javax.annotation.processing.AbstractProcessor;
import javax.annotation.processing.RoundEnvironment;
import javax.annotation.processing.SupportedAnnotationTypes;
import javax.lang.model.SourceVersion;
import javax.lang.model.element.TypeElement;
import javax.tools.JavaFileObject;
import org.higherkindedj.optics.processing.effect.EffectAlgebraProcessor;
import org.higherkindedj.optics.processing.effect.PathProcessor;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * A case per generator: a {@code @Nullable} the author wrote survives into what the generator
 * emits.
 *
 * <p>Dropping it is not merely a loss of information. Generated source lands in the annotated
 * type's own package, so it inherits whatever {@code @NullMarked} scope the consumer set there -
 * and inside one, an unannotated type <em>means</em> non-null. A dropped {@code @Nullable} does not
 * leave the contract unstated; it states the opposite of what the author wrote.
 *
 * <p>{@code @EffectAlgebra} is the one generator that stamps {@code @NullMarked} on its own output,
 * so it carries the extra check that the emitted file actually compiles as the author's own call
 * would.
 */
@DisplayName("Type-use annotations survive into generated code")
class TypeUseAnnotationSurvivalTest {

  private static JavaFileObject source(String qualifiedName, String body) {
    return JavaFileObjects.forSourceString(qualifiedName, body);
  }

  @Nested
  @DisplayName("record component optics")
  class RecordComponentOptics {

    private static final String BOX =
        """
        package com.example;

        import java.util.List;
        import org.jspecify.annotations.Nullable;
        import org.higherkindedj.optics.annotations.%s;

        @%s
        public record Box<T extends @Nullable Object>(
            T value, @Nullable String label, List<@Nullable String> tags) {}
        """;

    private static Compilation compile(String annotation, Object processor) {
      return javac()
          .withProcessors((javax.annotation.processing.Processor) processor)
          .compile(source("com.example.Box", BOX.formatted(annotation, annotation)));
    }

    @Test
    @DisplayName("@GenerateLenses keeps it in the focus, the wither's parameter and the bound")
    void generateLensesKeepsIt() {
      Compilation compilation = compile("GenerateLenses", new LensProcessor());

      assertThat(compilation).succeeded();
      assertGeneratedCodeContains(
          compilation,
          "com.example.BoxLenses",
          "public static <T extends @Nullable Object> Lens<Box<T>, @Nullable String> label()");
      // The bound is the half that decides what the generated type admits: stripped to `<T>`, the
      // lens no longer accepts the `Box<@Nullable String>` the record itself permits.
      assertGeneratedCodeContains(
          compilation,
          "com.example.BoxLenses",
          "public static <T extends @Nullable Object> Box<T> withLabel(Box<T> source,"
              + " @Nullable String newLabel)");
    }

    @Test
    @DisplayName("@GenerateSetters keeps it in the setter's focus")
    void generateSettersKeepsIt() {
      Compilation compilation = compile("GenerateSetters", new SetterProcessor());

      assertThat(compilation).succeeded();
      assertGeneratedCodeContains(
          compilation,
          "com.example.BoxSetters",
          "public static <T extends @Nullable Object> Setter<Box<T>, @Nullable String> label()");
    }

    @Test
    @DisplayName("@GenerateGetters keeps it in the getter's focus and its convenience return")
    void generateGettersKeepsIt() {
      Compilation compilation = compile("GenerateGetters", new GetterProcessor());

      assertThat(compilation).succeeded();
      assertGeneratedCodeContains(
          compilation,
          "com.example.BoxGetters",
          "public static <T extends @Nullable Object> Getter<Box<T>, @Nullable String> label()");
      assertGeneratedCodeContains(
          compilation,
          "com.example.BoxGetters",
          "public static <T extends @Nullable Object> @Nullable String getLabel(Box<T> source)");
    }

    @Test
    @DisplayName("@GenerateFolds keeps it in the fold's focus")
    void generateFoldsKeepsIt() {
      Compilation compilation = compile("GenerateFolds", new FoldProcessor());

      assertThat(compilation).succeeded();
      assertGeneratedCodeContains(
          compilation,
          "com.example.BoxFolds",
          "public static <T extends @Nullable Object> Fold<Box<T>, @Nullable String> label()");
      // A fold over a container focuses its elements, so the element annotation is the one that
      // describes what the fold arrives at.
      assertGeneratedCodeContains(
          compilation,
          "com.example.BoxFolds",
          "public static <T extends @Nullable Object> Fold<Box<T>, @Nullable String> tags()");
    }

    @Test
    @DisplayName("@GenerateFocus keeps the bound, and keeps only what the widening did not consume")
    void generateFocusKeepsWhatTheWideningDidNotConsume() {
      Compilation compilation = compile("GenerateFocus", new FocusProcessor());

      assertThat(compilation).succeeded();
      // A nullable component widens through .nullable(), which is Affine<@Nullable A, A>: the
      // widening is what rules the null out, so the focus it arrives at is non-null again.
      // Repeating @Nullable here would describe a value the affine never yields.
      assertGeneratedCodeContains(
          compilation,
          "com.example.BoxFocus",
          "public static <T extends @Nullable Object> AffinePath<Box<T>, String> label()");
      // A nullable *element* is not consumed by anything: .each() arrives at exactly it.
      assertGeneratedCodeContains(
          compilation,
          "com.example.BoxFocus",
          "public static <T extends @Nullable Object> TraversalPath<Box<T>, @Nullable String>"
              + " tags()");
    }

    @Test
    @DisplayName("@GenerateTraversals keeps it in the traversal's focus")
    void generateTraversalsKeepsIt() {
      Compilation compilation = compile("GenerateTraversals", new TraversalProcessor());

      assertThat(compilation).succeeded();
      assertGeneratedCodeContains(
          compilation, "com.example.BoxTraversals", "Traversal<Box<T>, @Nullable String> tags()");
    }
  }

  @Nested
  @DisplayName("generators over a declared signature")
  class DeclaredSignatures {

    @Test
    @DisplayName("@GenerateIsos keeps it in either side of the isomorphism")
    void generateIsosKeepsIt() {
      Compilation compilation =
          javac()
              .withProcessors(new IsoProcessor())
              .compile(
                  source(
                      "com.example.Converters",
                      """
                      package com.example;

                      import org.jspecify.annotations.Nullable;
                      import org.higherkindedj.optics.Iso;
                      import org.higherkindedj.optics.annotations.GenerateIsos;

                      public class Converters {
                        @GenerateIsos
                        public static Iso<@Nullable String, @Nullable CharSequence> widen() {
                          return Iso.of(s -> s, c -> (String) c);
                        }
                      }
                      """));

      assertThat(compilation).succeeded();
      assertGeneratedCodeContains(
          compilation,
          "com.example.ConvertersIsos",
          "public static final Iso<@Nullable String, @Nullable CharSequence> widen");
    }

    @Test
    @DisplayName("@GenerateMerge keeps it in the parameters it repeats")
    void generateMergeKeepsIt() {
      Compilation compilation =
          javac()
              .withProcessors(new MergeProcessor())
              .compile(
                  source(
                      "com.example.Parts",
                      """
                      package com.example;

                      public final class Parts {
                        public record Head(String title) {}

                        public record Tail(String body) {}

                        public record Page(String title, String body) {}
                      }
                      """),
                  source(
                      "com.example.PageAssembly",
                      """
                      package com.example;

                      import org.jspecify.annotations.Nullable;
                      import org.higherkindedj.optics.annotations.GenerateMerge;

                      @GenerateMerge
                      public interface PageAssembly {
                        Parts.Page assemble(Parts.@Nullable Head head, Parts.Tail tail);
                      }
                      """));

      assertThat(compilation).succeeded();
      assertGeneratedCodeContains(
          compilation,
          "com.example.PageAssemblyImpl",
          "public Parts.Page assemble(Parts.@Nullable Head head, Parts.Tail tail)");
    }

    @Test
    @DisplayName("@GeneratePathBridge keeps it in the bridge's parameters, focus and bound")
    void generatePathBridgeKeepsIt() {
      Compilation compilation =
          javac()
              .withProcessors(new PathProcessor())
              .compile(
                  source(
                      "com.example.Lookup",
                      """
                      package com.example;

                      import java.util.Optional;
                      import org.jspecify.annotations.Nullable;
                      import org.higherkindedj.hkt.effect.annotation.GeneratePathBridge;
                      import org.higherkindedj.hkt.effect.annotation.PathVia;

                      @GeneratePathBridge
                      public interface Lookup<T extends @Nullable Object> {
                        @PathVia
                        Optional<@Nullable String> find(@Nullable String key);

                        @PathVia
                        Optional<@Nullable T> get(@Nullable T key);

                        @PathVia
                        <R extends @Nullable T> Optional<R> pick(R candidate);
                      }
                      """),
                  source(
                      "com.example.Names",
                      """
                      package com.example;

                      import java.util.Optional;
                      import org.jspecify.annotations.Nullable;
                      import org.higherkindedj.hkt.effect.annotation.GeneratePathBridge;
                      import org.higherkindedj.hkt.effect.annotation.PathVia;

                      public interface Names {
                        interface Base<E> {
                          @PathVia
                          Optional<@Nullable E> get(@Nullable E key);
                        }

                        @GeneratePathBridge
                        interface Strings extends Base<String> {}
                      }
                      """));

      assertThat(compilation).succeeded();
      assertGeneratedCodeContains(
          compilation,
          "com.example.LookupPaths",
          "public final class LookupPaths<T extends @Nullable Object>");
      // A bridge that narrows its own parameter below the delegate's rejects a call the delegate
      // accepts, so the wrapper is not usable everywhere the thing it wraps is.
      assertGeneratedCodeContains(
          compilation,
          "com.example.LookupPaths",
          "public OptionalPath<@Nullable String> find(@Nullable String key)");
      // Written on a type variable's use, it is lost to reading the method under the interface,
      // the declaring one included, and has to be put back from the declaration.
      assertGeneratedCodeContains(
          compilation,
          "com.example.LookupPaths",
          "public OptionalPath<@Nullable T> get(@Nullable T key)");
      assertGeneratedCodeContains(
          compilation,
          "com.example.LookupPaths",
          "public <R extends @Nullable T> OptionalPath<R> pick(R candidate)");
      // Inherited under an instantiation, it lands on the type that replaced the variable.
      assertGeneratedCodeContains(
          compilation,
          "com.example.StringsPaths",
          "public OptionalPath<@Nullable String> get(@Nullable String key)");
    }

    @Test
    @DisplayName("@GenerateMapping keeps it where the Impl restates a leaf, a marker or a group")
    void generateMappingKeepsIt() {
      Compilation compilation =
          javac()
              .withProcessors(new MappingProcessor())
              .compile(
                  source(
                      "com.example.Types",
                      """
                      package com.example;

                      import org.jspecify.annotations.Nullable;

                      public final class Types {
                        private Types() {}

                        public record Tagged<N, V>(N name, V value) {}

                        public record TaggedDto<ND, VD>(ND name, VD value) {}

                        public record Person<T>(T name) {}

                        public record PersonDto<T>(T fullName) {}

                        public record Inner<T extends @Nullable Object>(T a, String b) {}

                        public record Outer<T extends @Nullable Object>(
                            Inner<@Nullable T> inner, String id) {}

                        public record OuterDto(@Nullable String a, String b, String id) {}
                      }
                      """),
                  source(
                      "com.example.Vocabulary",
                      """
                      package com.example;

                      import org.higherkindedj.optics.annotations.MapField;
                      import org.higherkindedj.optics.validated.ValidatedPrism;
                      import org.jspecify.annotations.Nullable;

                      public interface Vocabulary {
                        interface NameLeaf<N, ND> {
                          ValidatedPrism<@Nullable ND, @Nullable N> name();
                        }

                        interface Renames<T> {
                          @MapField(to = "fullName")
                          @Nullable T name();
                        }
                      }
                      """),
                  source(
                      "com.example.Specs",
                      """
                      package com.example;

                      import org.higherkindedj.optics.annotations.Flatten;
                      import org.higherkindedj.optics.annotations.GenerateMapping;
                      import org.higherkindedj.optics.annotations.MappingSpec;
                      import org.higherkindedj.optics.validated.ValidatedPrism;
                      import org.jspecify.annotations.Nullable;

                      public interface Specs {
                        @GenerateMapping
                        interface TaggedMapping<N, ND, V, VD>
                            extends Vocabulary.NameLeaf<N, ND>,
                                MappingSpec<Types.Tagged<N, V>, Types.TaggedDto<ND, VD>> {
                          ValidatedPrism<VD, @Nullable V> value();
                        }

                        @GenerateMapping
                        interface BoundMapping<V, VD>
                            extends Vocabulary.NameLeaf<String, String>,
                                MappingSpec<Types.Tagged<String, V>, Types.TaggedDto<String, VD>> {
                          ValidatedPrism<VD, V> value();
                        }

                        @GenerateMapping
                        interface PersonMapping<T>
                            extends Vocabulary.Renames<T>,
                                MappingSpec<Types.Person<T>, Types.PersonDto<T>> {}

                        @GenerateMapping
                        interface OuterMapping extends MappingSpec<Types.Outer<String>, Types.OuterDto> {
                          @Flatten
                          Types.Inner<@Nullable String> inner();
                        }
                      }
                      """));

      assertThat(compilation).succeeded();
      // The Impl restates each leaf as its field, accessor and of(...) parameter, own and
      // inherited alike: reading a member under the spec loses what was written on a type
      // variable's use.
      assertGeneratedCodeContains(
          compilation,
          "com.example.SpecsTaggedMappingImpl",
          "public ValidatedPrism<VD, @Nullable V> value()");
      assertGeneratedCodeContains(
          compilation,
          "com.example.SpecsTaggedMappingImpl",
          "public ValidatedPrism<@Nullable ND, @Nullable N> name()");
      // Bound to String by the spec, the variable's use is still the nullable one the mix-in wrote.
      assertGeneratedCodeContains(
          compilation,
          "com.example.SpecsBoundMappingImpl",
          "public ValidatedPrism<@Nullable String, @Nullable String> name()");
      assertGeneratedCodeContains(
          compilation, "com.example.SpecsPersonMappingImpl", "public @Nullable T name()");
      // A flattened group is rebuilt under the domain's instantiation of the component.
      assertGeneratedCodeContains(
          compilation,
          "com.example.SpecsOuterMappingImpl",
          "new Types.Inner<@Nullable String>(a, b)");
    }

    @Test
    @DisplayName("@GenerateMapping keeps it where a mix-in's own extends clause wrote it")
    void generateMappingKeepsItThroughAMixinsOwnClause() {
      Compilation compilation =
          javac()
              .withProcessors(new MappingProcessor())
              .compile(
                  source(
                      "com.example.Chain",
                      """
                      package com.example;

                      import org.higherkindedj.optics.annotations.GenerateMapping;
                      import org.higherkindedj.optics.annotations.MapField;
                      import org.higherkindedj.optics.annotations.MappingSpec;
                      import org.higherkindedj.optics.validated.ValidatedPrism;
                      import org.jspecify.annotations.Nullable;

                      public interface Chain {
                        record Tagged<N, V>(N name, V value) {}

                        record TaggedDto<ND, VD>(ND name, VD value) {}

                        record Person<T>(T name) {}

                        record PersonDto<T>(T fullName) {}

                        interface NameLeaf<N, ND> {
                          ValidatedPrism<ND, N> name();
                        }

                        interface NullableName<M, MD> extends NameLeaf<@Nullable M, MD> {}

                        interface Renames<R> {
                          @MapField(to = "fullName")
                          R name();
                        }

                        interface NullableRenames<Q> extends Renames<@Nullable Q> {}

                        @GenerateMapping
                        interface TaggedMapping<A, AD, V, VD>
                            extends NullableName<A, AD>,
                                MappingSpec<Tagged<A, V>, TaggedDto<AD, VD>> {
                          ValidatedPrism<VD, V> value();
                        }

                        @GenerateMapping
                        interface PersonMapping<T>
                            extends NullableRenames<T>, MappingSpec<Person<T>, PersonDto<T>> {}
                      }
                      """));

      assertThat(compilation).succeeded();
      // The member names its own variable bare; the clause binding it to the spec's said nullable.
      assertGeneratedCodeContains(
          compilation,
          "com.example.ChainTaggedMappingImpl",
          "public ValidatedPrism<AD, @Nullable A> name()");
      assertGeneratedCodeContains(
          compilation, "com.example.ChainPersonMappingImpl", "public @Nullable T name()");
    }

    @Test
    @DisplayName("@GenerateMapping keeps it in the type witness a nested generic spec is called by")
    void generateMappingKeepsItInANestedSpecsTypeWitness() {
      Compilation compilation =
          javac()
              .withProcessors(new MappingProcessor())
              .compile(
                  JsonNullableStub.SOURCE,
                  source(
                      "com.example.Nest",
                      """
                      package com.example;

                      import java.util.List;
                      import java.util.Map;
                      import java.util.Optional;
                      import org.higherkindedj.optics.annotations.GenerateMapping;
                      import org.higherkindedj.optics.annotations.MappingSpec;
                      import org.higherkindedj.optics.annotations.Flatten;
                      import org.higherkindedj.optics.annotations.UpdateSpec;
                      import org.higherkindedj.optics.validated.ValidatedPrism;
                      import org.jspecify.annotations.Nullable;
                      import org.openapitools.jackson.nullable.JsonNullable;

                      public interface Nest {
                        record Box<T>(T value) {}

                        record BoxDto<T>(T value) {}

                        @GenerateMapping
                        interface BoxMapping<T> extends MappingSpec<Box<T>, BoxDto<T>> {}

                        record Bin<T>(T items) {}

                        record BinDto<T>(T items) {}

                        @GenerateMapping
                        interface BinMapping<T> extends MappingSpec<Bin<T[]>, BinDto<T[]>> {}

                        record Pair<A, B>(A first, B second) {}

                        record PairDto<A, B>(A first, B second) {}

                        @GenerateMapping
                        interface PairMapping<T> extends MappingSpec<Pair<T, int[]>, PairDto<T, int[]>> {}

                        record Outer<X>(
                            Box<@Nullable X> box,
                            List<Box<@Nullable X>> boxes,
                            Optional<Box<@Nullable X>> held,
                            Bin<@Nullable X[]> bin,
                            Pair<@Nullable X, int[]> pair) {}

                        record OuterDto<X>(
                            BoxDto<X> box,
                            List<BoxDto<X>> boxes,
                            Optional<BoxDto<X>> held,
                            BinDto<X[]> bin,
                            PairDto<X, int[]> pair) {}

                        @GenerateMapping
                        interface OuterMapping extends MappingSpec<Outer<String>, OuterDto<String>> {}

                        record Keyed<X>(Map<X, Box<@Nullable X>> byKey, Map<String, Box<@Nullable X>> byName) {}

                        record KeyedDto<X>(Map<X, BoxDto<X>> byKey, Map<String, BoxDto<X>> byName) {}

                        @GenerateMapping
                        interface KeyedMapping<X> extends MappingSpec<Keyed<X>, KeyedDto<X>> {}

                        record Cycle<X>(Box<@Nullable X> box) implements CycleMapping<X> {}

                        record CycleDto<X>(BoxDto<X> box) {}

                        @GenerateMapping
                        interface CycleMapping<T> extends MappingSpec<Cycle<T>, CycleDto<T>> {}

                        record Patched(Box<@Nullable String> box) {}

                        class PatchedPatch {
                          private BoxDto<String> box;

                          public BoxDto<String> getBox() {
                            return box;
                          }

                          public void setBox(BoxDto<String> box) {
                            this.box = box;
                          }
                        }

                        @GenerateMapping
                        interface PatchedUpdate extends UpdateSpec<Patched, PatchedPatch> {}

                        record Sent(Optional<Box<@Nullable String>> held) {}

                        class SentPatch {
                          private JsonNullable<BoxDto<@Nullable String>> held =
                              JsonNullable.undefined();

                          public JsonNullable<BoxDto<@Nullable String>> getHeld() {
                            return held;
                          }

                          public void setHeld(JsonNullable<BoxDto<@Nullable String>> held) {
                            this.held = held;
                          }
                        }

                        @GenerateMapping
                        interface SentUpdate extends UpdateSpec<Sent, SentPatch> {}

                        record Plain(Box<@Nullable String> held) {}

                        @GenerateMapping
                        interface PlainUpdate extends UpdateSpec<Plain, SentPatch> {}

                        record Page<T>(List<T> items) {}

                        record PageDto<TDto>(List<TDto> items) {}

                        @GenerateMapping
                        interface CodecPageMapping<T, TDto> extends MappingSpec<Page<T>, PageDto<TDto>> {
                          ValidatedPrism<TDto, T> items();
                        }

                        record Catalogue<X>(Page<Box<@Nullable X>> entries) {}

                        record CatalogueDto<X>(PageDto<BoxDto<@Nullable X>> entries) {}

                        @GenerateMapping
                        interface CatalogueMapping
                            extends MappingSpec<Catalogue<String>, CatalogueDto<String>> {}

                        record Shelves<X>(Page<Page<Box<@Nullable X>>> shelves) {}

                        record ShelvesDto<X>(PageDto<PageDto<BoxDto<@Nullable X>>> shelves) {}

                        @GenerateMapping
                        interface ShelvesMapping
                            extends MappingSpec<Shelves<String>, ShelvesDto<String>> {}

                        record Inner(Box<@Nullable String> box) {}

                        record Flat(String id, Inner inner) {}

                        record FlatDto(String id, BoxDto<String> box) {}

                        @GenerateMapping
                        interface FlatMapping extends MappingSpec<Flat, FlatDto> {
                          @Flatten
                          Inner inner();
                        }
                      }
                      """));

      assertThat(compilation).succeeded();
      // Read under Outer<String>, each component lost its @Nullable, and so did the binding; the
      // witness is named from the component's declaration instead: the whole component, the
      // element of a List and of an Optional, and an array element of a spec whose domain names
      // T[].
      assertGeneratedCodeContains(
          compilation,
          "com.example.NestOuterMappingImpl",
          "NestBoxMappingImpl.<@Nullable String>instance().asValidatedPrism().build(domain.box())");
      assertGeneratedCodeContains(
          compilation,
          "com.example.NestOuterMappingImpl",
          "NestBoxMappingImpl.<@Nullable String>instance().asValidatedPrism().buildAll(domain.boxes())");
      assertGeneratedCodeContains(
          compilation,
          "com.example.NestOuterMappingImpl",
          "NestBinMappingImpl.<@Nullable String>instance()");
      // A part of the spec's domain that is no variable, the int[] beside T, takes no witness.
      assertGeneratedCodeContains(
          compilation,
          "com.example.NestOuterMappingImpl",
          "NestPairMappingImpl.<@Nullable String>instance()");
      assertGeneratedCodeDoesNotContain(
          compilation, "com.example.NestOuterMappingImpl", "<String>instance()");
      // A Map's value, found past a key typed by the spec's own variable, and past one that is a
      // type of its own.
      assertGeneratedCodeContains(
          compilation,
          "com.example.NestKeyedMappingImpl",
          "NestBoxMappingImpl.<@Nullable X>instance()");
      // A domain that implements its own spec binds its variable to the spec's and back again,
      // so the walk from the use site closes rather than going round.
      assertGeneratedCodeContains(
          compilation,
          "com.example.NestCycleMappingImpl",
          "NestBoxMappingImpl.<@Nullable T>instance()");
      // A sparse update's domain is never generic, so there is nothing to recover, and nothing
      // lost.
      assertGeneratedCodeContains(
          compilation,
          "com.example.NestPatchedUpdateImpl",
          "NestBoxMappingImpl.<@Nullable String>instance()");
      // And a value sent through a JsonNullable is the component, or what its Optional holds.
      for (String impl : List.of("Sent", "Plain")) {
        assertGeneratedCodeContains(
            compilation,
            "com.example.Nest" + impl + "UpdateImpl",
            "NestBoxMappingImpl.<@Nullable String>instance()");
      }
      // A variable only the wire names, an element-mapped spec's wire element, is named from the
      // wire record's component, as the domain's are from the domain's.
      assertGeneratedCodeContains(
          compilation,
          "com.example.NestCatalogueMappingImpl",
          "NestCodecPageMappingImpl.<Nest.Box<@Nullable String>, Nest.BoxDto<@Nullable String>>of(");
      // So is what a composition nests in turn, at each depth.
      assertGeneratedCodeContains(
          compilation,
          "com.example.NestShelvesMappingImpl",
          "NestCodecPageMappingImpl.<Nest.Page<Nest.Box<@Nullable String>>,"
              + " Nest.PageDto<Nest.BoxDto<@Nullable String>>>of("
              + "NestCodecPageMappingImpl.<Nest.Box<@Nullable String>,"
              + " Nest.BoxDto<@Nullable String>>of(");
      // A flattened group's inner component is named from the inner record's declaration.
      assertGeneratedCodeContains(
          compilation,
          "com.example.NestFlatMappingImpl",
          "NestBoxMappingImpl.<@Nullable String>instance()");
    }

    @Test
    @DisplayName(
        "@GenerateMapping names a type witness from the pair's place, not from a like type")
    void generateMappingNamesAWitnessFromThePairsPlace() {
      Compilation compilation =
          javac()
              .withProcessors(new MappingProcessor())
              .compile(
                  source(
                      "com.example.Place",
                      """
                      package com.example;

                      import java.util.List;
                      import java.util.Map;
                      import java.util.Optional;
                      import org.higherkindedj.optics.annotations.Flatten;
                      import org.higherkindedj.optics.annotations.GenerateMapping;
                      import org.higherkindedj.optics.annotations.MappingSpec;
                      import org.higherkindedj.optics.annotations.OptionalBridge;
                      import org.higherkindedj.optics.validated.ValidatedPrism;
                      import org.jspecify.annotations.NonNull;
                      import org.jspecify.annotations.Nullable;

                      public interface Place {
                        @java.lang.annotation.Target(java.lang.annotation.ElementType.TYPE_USE)
                        @interface Mark {}

                        record Box<T>(T value) {}

                        record BoxDto<T>(T value) {}

                        @GenerateMapping
                        interface BoxMapping<T> extends MappingSpec<Box<T>, BoxDto<T>> {}

                        record Slots<X>(Map<Box<X>, Box<@Nullable X>> slots) {}

                        record SlotsDto<X>(Map<Box<X>, BoxDto<@Nullable X>> slots) {}

                        @GenerateMapping
                        interface SlotsMapping<X> extends MappingSpec<Slots<X>, SlotsDto<X>> {}

                        record Bridged<X>(
                            Optional<Map<Box<X>, Box<@Nullable X>>> slots,
                            Optional<? extends Map<Box<X>, Box<@Nullable X>>> wild) {}

                        record BridgedDto<X>(
                            @Nullable Map<Box<X>, BoxDto<@Nullable X>> slots,
                            @Nullable Map<Box<X>, BoxDto<@Nullable X>> wild) {}

                        @GenerateMapping
                        interface BridgedMapping<X> extends MappingSpec<Bridged<X>, BridgedDto<X>> {
                          @OptionalBridge
                          Optional<Map<Box<X>, Box<@Nullable X>>> slots();

                          @OptionalBridge
                          Optional<? extends Map<Box<X>, Box<@Nullable X>>> wild();
                        }

                        record Group<X>(Map<Box<X>, Box<@Nullable X>> slots) {}

                        record Flat(String id, Group<String> group) {}

                        record FlatDto(String id, Map<Box<String>, BoxDto<@Nullable String>> slots) {}

                        @GenerateMapping
                        interface FlatMapping extends MappingSpec<Flat, FlatDto> {
                          @Flatten
                          Group<String> group();
                        }

                        record Pair<A, B>(A first, B second) {}

                        record PairDto<A, B>(A first, B second) {}

                        @GenerateMapping
                        interface PairMapping<A, B, C, D>
                            extends MappingSpec<Pair<A, B>, PairDto<C, D>> {
                          ValidatedPrism<C, A> first();

                          ValidatedPrism<D, B> second();
                        }

                        record Two<X>(Pair<Box<X>, Box<@Nullable X>> pair) {}

                        record TwoDto<X>(PairDto<BoxDto<X>, BoxDto<@Nullable X>> pair) {}

                        @GenerateMapping
                        interface TwoMapping<X> extends MappingSpec<Two<X>, TwoDto<X>> {}

                        record Held(Pair<Box<String>, Box<@Nullable String>> pair) {}

                        class HeldBean {
                          private PairDto<BoxDto<String>, BoxDto<@Nullable String>> pair;

                          public PairDto<BoxDto<String>, BoxDto<@Nullable String>> getPair() {
                            return pair;
                          }

                          public void setPair(PairDto<BoxDto<String>, BoxDto<@Nullable String>> pair) {
                            this.pair = pair;
                          }
                        }

                        @GenerateMapping
                        interface HeldMapping extends MappingSpec<Held, HeldBean> {}

                        class Outer<O> {
                          class In<I> {}

                          class Plain {}
                        }

                        record Bag<A>(
                            Box<@Nullable A> item,
                            Box<@Nullable A[]> row,
                            Box<Outer<@Nullable A>.In<A>> in,
                            Box<Outer<@Nullable A>.Plain> plain,
                            Box<@NonNull A> solid,
                            Box<@Mark A> marked,
                            Box<@Nullable List<A>> list,
                            Box<Outer<? extends A>.Plain> below,
                            Box<Outer<? super A>.Plain> above,
                            Box<A @Nullable []> cells,
                            Box<Outer<A>.@Nullable In<A>> inner) {}

                        record BagDto<A>(
                            BoxDto<@Nullable A> item,
                            BoxDto<@Nullable A[]> row,
                            BoxDto<Outer<@Nullable A>.In<A>> in,
                            BoxDto<Outer<@Nullable A>.Plain> plain,
                            BoxDto<@NonNull A> solid,
                            BoxDto<@Mark A> marked,
                            BoxDto<@Nullable List<A>> list,
                            BoxDto<Outer<? extends A>.Plain> below,
                            BoxDto<Outer<? super A>.Plain> above,
                            BoxDto<A @Nullable []> cells,
                            BoxDto<Outer<A>.@Nullable In<A>> inner) {}

                        @GenerateMapping
                        interface BagMapping<A> extends MappingSpec<Bag<A>, BagDto<A>> {
                          ValidatedPrism<BoxDto<@Nullable A>, Box<@Nullable A>> item();

                          ValidatedPrism<BoxDto<@Nullable A[]>, Box<@Nullable A[]>> row();

                          ValidatedPrism<BoxDto<Outer<@Nullable A>.In<A>>, Box<Outer<@Nullable A>.In<A>>> in();

                          ValidatedPrism<BoxDto<Outer<@Nullable A>.Plain>, Box<Outer<@Nullable A>.Plain>>
                              plain();

                          ValidatedPrism<BoxDto<@NonNull A>, Box<@NonNull A>> solid();

                          ValidatedPrism<BoxDto<@Mark A>, Box<@Mark A>> marked();

                          ValidatedPrism<BoxDto<@Nullable List<A>>, Box<@Nullable List<A>>> list();

                          ValidatedPrism<
                                  BoxDto<Outer<? extends A>.Plain>,
                                  Box<Outer<? extends A>.Plain>>
                              below();

                          ValidatedPrism<BoxDto<Outer<? super A>.Plain>, Box<Outer<? super A>.Plain>>
                              above();

                          ValidatedPrism<BoxDto<A @Nullable []>, Box<A @Nullable []>> cells();

                          ValidatedPrism<
                                  BoxDto<Outer<A>.@Nullable In<A>>, Box<Outer<A>.@Nullable In<A>>>
                              inner();
                        }

                        class Plate {
                          class Rim {}

                          class Dish<D> {}
                        }

                        record Bags<X>(
                            Bag<X> bag,
                            Bag<@Nullable X> holed,
                            Bag<@Mark X> marks,
                            Bag<@Mark Plate.Rim> rims,
                            Bag<@Mark Plate.Dish<X>> dishes,
                            Bag<@Mark String> texts,
                            Bag<Outer<X>.Plain> plains) {}

                        record BagsDto<X>(
                            BagDto<X> bag,
                            BagDto<@Nullable X> holed,
                            BagDto<@Mark X> marks,
                            BagDto<@Mark Plate.Rim> rims,
                            BagDto<@Mark Plate.Dish<X>> dishes,
                            BagDto<@Mark String> texts,
                            BagDto<Outer<X>.Plain> plains) {}

                        @GenerateMapping
                        interface BagsMapping<X> extends MappingSpec<Bags<X>, BagsDto<X>> {}
                      }
                      """));

      assertThat(compilation).succeeded();
      // A Map's value, where the key is the same type but for its annotations: lifted, inside a
      // bridged Optional, a wildcard's too, and in a flattened group.
      for (String impl : List.of("Slots", "Bridged")) {
        assertGeneratedCodeContains(
            compilation,
            "com.example.Place" + impl + "MappingImpl",
            "PlaceBoxMappingImpl.<@Nullable X>instance()");
        assertGeneratedCodeDoesNotContain(
            compilation, "com.example.Place" + impl + "MappingImpl", "PlaceBoxMappingImpl.<X>");
      }
      assertGeneratedCodeContains(
          compilation,
          "com.example.PlaceFlatMappingImpl",
          "PlaceBoxMappingImpl.<@Nullable String>instance()");
      assertGeneratedCodeDoesNotContain(
          compilation, "com.example.PlaceFlatMappingImpl", "PlaceBoxMappingImpl.<String>");
      // Two element pairs of one type but for their annotations, each named from its own leaf.
      assertGeneratedCodeContains(
          compilation,
          "com.example.PlaceTwoMappingImpl",
          "of(PlaceBoxMappingImpl.<X>instance().asValidatedPrism(),"
              + " PlaceBoxMappingImpl.<@Nullable X>instance().asValidatedPrism())");
      // A bean's property is no record component, so what only the wire names keeps its binding.
      assertGeneratedCodeContains(
          compilation,
          "com.example.PlaceHeldMappingImpl",
          "PlacePairMappingImpl.<Place.Box<String>, Place.Box<@Nullable String>,"
              + " Place.BoxDto<String>, Place.BoxDto<@Nullable String>>of("
              + "PlaceBoxMappingImpl.<String>instance().asValidatedPrism(),"
              + " PlaceBoxMappingImpl.<@Nullable String>instance().asValidatedPrism())");
      // What a leaf writes on its spec's variable is kept beside what the variable stands for, in
      // an array and an enclosing type too, and is written once where both write it.
      assertGeneratedCodeContains(
          compilation,
          "com.example.PlaceBagsMappingImpl",
          "PlaceBagMappingImpl.<X>of(PlaceBoxMappingImpl.<@Nullable X>instance().asValidatedPrism(),"
              + " PlaceBoxMappingImpl.<@Nullable X[]>instance().asValidatedPrism(),"
              + " PlaceBoxMappingImpl.<Place.Outer<@Nullable X>.In<X>>instance().asValidatedPrism(),"
              + " PlaceBoxMappingImpl.<Place.Outer<@Nullable X>.Plain>instance().asValidatedPrism(),"
              + " PlaceBoxMappingImpl.<@NonNull X>instance().asValidatedPrism(),"
              + " PlaceBoxMappingImpl.<@Place.Mark X>instance().asValidatedPrism(),"
              + " PlaceBoxMappingImpl.<@Nullable List<X>>instance().asValidatedPrism(),"
              + " PlaceBoxMappingImpl.<Place.Outer<? extends X>.Plain>instance().asValidatedPrism(),"
              + " PlaceBoxMappingImpl.<Place.Outer<? super X>.Plain>instance().asValidatedPrism(),"
              + " PlaceBoxMappingImpl.<X @Nullable []>instance().asValidatedPrism(),"
              + " PlaceBoxMappingImpl.<Place.Outer<X>.@Nullable In<X>>instance().asValidatedPrism())");
      assertGeneratedCodeContains(
          compilation,
          "com.example.PlaceBagsMappingImpl",
          "PlaceBagMappingImpl.<@Nullable X>of(PlaceBoxMappingImpl.<@Nullable X>instance()");
      // The leaf's own word on null decides over the argument's, and any other annotation joins it.
      assertGeneratedCodeContains(
          compilation,
          "com.example.PlaceBagsMappingImpl",
          "PlaceBoxMappingImpl.<@NonNull X>instance().asValidatedPrism(),"
              + " PlaceBoxMappingImpl.<@Nullable @Place.Mark X>instance().asValidatedPrism(),"
              + " PlaceBoxMappingImpl.<@Nullable List<@Nullable X>>instance().asValidatedPrism()");
      // What is written on a class the argument is nested in is no annotation of the argument's.
      for (String argument :
          List.of(
              "Place.@Place.Mark Plate.@Nullable Rim",
              "Place.@Place.Mark Plate.@Nullable Dish<X>",
              "@Place.Mark @Nullable String",
              "Place.Outer<X>.@Nullable Plain")) {
        assertGeneratedCodeContains(
            compilation,
            "com.example.PlaceBagsMappingImpl",
            "PlaceBoxMappingImpl.<" + argument + ">instance()");
      }
    }

    @Test
    @DisplayName("@ImportOptics keeps it in the lens a checked traversal composes through")
    void importOpticsKeepsItInTheLensATraversalComposesThrough() {
      Compilation compilation =
          javac()
              .withProcessors(new ImportOpticsProcessor())
              .compile(
                  source(
                      "com.external.Bag",
                      """
                      package com.external;

                      import java.util.List;
                      import org.jspecify.annotations.Nullable;

                      public final class Bag<U extends @Nullable Object> {
                        private final List<U> items;

                        public Bag(List<U> items) {
                          this.items = items;
                        }

                        public List<U> items() {
                          return items;
                        }

                        public Bag<U> withItems(List<U> items) {
                          return new Bag<>(items);
                        }
                      }
                      """),
                  source(
                      "com.test.BagSpec",
                      """
                      package com.test;

                      import com.external.Bag;
                      import java.util.List;
                      import org.higherkindedj.optics.Lens;
                      import org.higherkindedj.optics.Traversal;
                      import org.higherkindedj.optics.annotations.ImportOptics;
                      import org.higherkindedj.optics.annotations.OpticsSpec;
                      import org.higherkindedj.optics.annotations.ThroughField;
                      import org.higherkindedj.optics.annotations.Wither;
                      import org.jspecify.annotations.Nullable;

                      @ImportOptics
                      public interface BagSpec<U extends @Nullable Object> extends OpticsSpec<Bag<U>> {
                        @Wither("withItems")
                        Lens<Bag<U>, List<@Nullable U>> items();

                        @ThroughField(field = "items")
                        Traversal<Bag<U>, @Nullable U> eachItem();
                      }
                      """));

      assertThat(compilation).succeeded();
      assertGeneratedCodeContains(
          compilation,
          "com.test.Bag",
          "Lens<com.external.Bag<U>, List<@Nullable U>> lens = Bag.items()");
    }

    @Test
    @DisplayName("@ImportOptics keeps it in an optic generated for a type it does not own")
    void importOpticsKeepsIt() {
      Compilation compilation =
          javac()
              .withProcessors(new ImportOpticsProcessor())
              .compile(
                  source(
                      "com.external.Customer",
                      """
                      package com.external;

                      import org.jspecify.annotations.Nullable;

                      public record Customer(String name, @Nullable String nickname) {}
                      """),
                  source(
                      "com.myapp.optics.package-info",
                      """
                      @ImportOptics({com.external.Customer.class})
                      package com.myapp.optics;

                      import org.higherkindedj.optics.annotations.ImportOptics;
                      """));

      assertThat(compilation).succeeded();
      assertGeneratedCodeContains(
          compilation,
          "com.myapp.optics.CustomerLenses",
          "public static Lens<Customer, @Nullable String> nickname()");
    }

    @Test
    @DisplayName("@GeneratePrisms keeps it in the sum type as the subtype's own clause names it")
    void generatePrismsKeepsIt() {
      Compilation compilation =
          javac()
              .withProcessors(new PrismProcessor())
              .compile(
                  source(
                      "com.example.Shape",
                      """
                      package com.example;

                      import org.jspecify.annotations.Nullable;
                      import org.higherkindedj.optics.annotations.GeneratePrisms;

                      @GeneratePrisms
                      public sealed interface Shape<T> {
                        record Tagged(String label) implements Shape<@Nullable String> {}
                      }
                      """));

      assertThat(compilation).succeeded();
      // A prism is written against the sum type the *subtype* names, and an implements clause is
      // a use: what is written there is part of the type the prism focuses from.
      assertGeneratedCodeContains(
          compilation,
          "com.example.ShapePrisms",
          "Prism<Shape<@Nullable String>, Shape.Tagged> tagged()");
    }

    @Test
    @DisplayName("@GenerateErrorEnvelope keeps it in the context builder it emits")
    void generateErrorEnvelopeKeepsIt() {
      Compilation compilation =
          javac()
              .withProcessors(new ErrorEnvelopeProcessor())
              .compile(
                  source(
                      "com.example.FooErrorContext",
                      """
                      package com.example;

                      import org.jspecify.annotations.Nullable;

                      public record FooErrorContext(String traceId, @Nullable String orderId) {}
                      """),
                  source(
                      "com.example.FooError",
                      """
                      package com.example;

                      import org.higherkindedj.hkt.error.ErrorEnvelope;
                      import org.higherkindedj.optics.annotations.GenerateErrorEnvelope;

                      @GenerateErrorEnvelope
                      public sealed interface FooError {
                        ErrorEnvelope<FooErrorContext> envelope();

                        record OutOfStock(String product, ErrorEnvelope<FooErrorContext> envelope)
                            implements FooError {}
                      }
                      """));

      assertThat(compilation).succeeded();
      assertGeneratedCodeContains(
          compilation, "com.example.FooErrors", "public ContextBuilder orderId(@Nullable String");
    }
  }

  @Nested
  @DisplayName("what must not be copied")
  class NotCopied {

    @Test
    @DisplayName("a type-parameter annotation does not leak into a type-argument position")
    void typeParameterAnnotationDoesNotLeak() {
      // One TypeVariableName both declares the record's parameter and is written as the type
      // argument of `Box<T>` in every generated signature. `Box<@Marked T>` does not compile -
      // "annotation @Marked not applicable in this type context" - so the declaration annotation
      // has to stay behind. The bound, where JSpecify states nullability, is kept.
      Compilation compilation =
          javac()
              .withProcessors(new LensProcessor())
              .compile(
                  source(
                      "com.example.Marked",
                      """
                      package com.example;

                      import java.lang.annotation.ElementType;
                      import java.lang.annotation.Target;

                      @Target(ElementType.TYPE_PARAMETER)
                      public @interface Marked {}
                      """),
                  source(
                      "com.example.Box",
                      """
                      package com.example;

                      import org.jspecify.annotations.Nullable;
                      import org.higherkindedj.optics.annotations.GenerateLenses;

                      @GenerateLenses
                      public record Box<@Marked T extends @Nullable Object>(T value) {}
                      """));

      // succeeded(), not just "generated": the generated file is compiled in this same run, so a
      // leaked annotation would fail here rather than in a consumer's build.
      assertThat(compilation).succeeded();
      assertGeneratedCodeContains(
          compilation,
          "com.example.BoxLenses",
          "public static <T extends @Nullable Object> Lens<Box<T>, T> value()");
      assertGeneratedCodeDoesNotContain(compilation, "com.example.BoxLenses", "Box<@Marked T>");
    }
  }

  /**
   * The other half of the contract: an annotation the generated file cannot write is left off
   * rather than written, since the file lands where its generator puts it and writing one it cannot
   * name fails the build compiling it.
   */
  @Nested
  @DisplayName("an annotation the generated file cannot name is left off")
  class UnnameableAnnotations {

    @Test
    @DisplayName("an annotation whose value would end the generated Javadoc is left off")
    void anAnnotationWhoseValueWouldEndTheJavadocIsLeftOff() {
      // Generated Javadoc names the type a method returns, so the value of 'closes' would end the
      // comment there. The one beside it only looks alike, and stays.
      Compilation compilation =
          javac()
              .withProcessors(new LensProcessor(), new FocusProcessor())
              .compile(
                  source(
                      "com.example.Matches",
                      """
                         package com.example;

                         import java.lang.annotation.ElementType;
                         import java.lang.annotation.Target;

                         @Target(ElementType.TYPE_USE)
                         public @interface Matches {
                           String[] value();
                         }
                         """),
                  source(
                      "com.example.Route",
                      """
                         package com.example;

                         import org.higherkindedj.optics.annotations.GenerateFocus;
                         import org.higherkindedj.optics.annotations.GenerateLenses;

                         @GenerateLenses
                         @GenerateFocus
                         public record Route(
                             @Matches({"a", "/api/*/items"}) String closes,
                             @Matches("/api/*") String stays) {}
                         """));

      assertThat(compilation).succeeded();
      assertGeneratedCodeContains(
          compilation, "com.example.RouteLenses", "public static Lens<Route, String> closes()");
      // Read raw: the other assertion strips comments, and "/api/*" looks like the start of one.
      assertGeneratedCodeContainsRaw(
          compilation,
          "com.example.RouteLenses",
          "public static Lens<Route, @Matches(\"/api/*\") String> stays()");
    }

    @Test
    @DisplayName("a package-private annotation is kept at home and left off elsewhere")
    void aPackagePrivateAnnotationIsKeptAtHomeAndLeftOffElsewhere() {
      Compilation compilation =
          javac()
              .withProcessors(
                  new LensProcessor(),
                  new TraversalProcessor(),
                  new FoldProcessor(),
                  new FocusProcessor(),
                  new MappingProcessor())
              .compile(
                  source(
                      "com.home.Tag",
                      """
                      package com.home;

                      import java.lang.annotation.ElementType;
                      import java.lang.annotation.Target;

                      @Target(ElementType.TYPE_USE)
                      @interface Tag {}
                      """),
                  source(
                      "com.home.Old",
                      """
                      package com.home;

                      import java.lang.annotation.ElementType;
                      import java.lang.annotation.Target;

                      @Deprecated
                      @Target(ElementType.TYPE_USE)
                      public @interface Old {}
                      """),
                  source(
                      "com.home.Dated",
                      """
                      package com.home;

                      import java.lang.annotation.ElementType;
                      import java.lang.annotation.Target;

                      @Target(ElementType.TYPE_USE)
                      public @interface Dated {
                        @Deprecated
                        String since() default "";
                      }
                      """),
                  source(
                      "com.home.Named",
                      """
                      package com.home;

                      import java.util.List;
                      import org.higherkindedj.hkt.Kind;
                      import org.higherkindedj.hkt.list.ListKind;
                      import org.higherkindedj.optics.annotations.GenerateFocus;
                      import org.higherkindedj.optics.annotations.GenerateFolds;
                      import org.higherkindedj.optics.annotations.GenerateLenses;
                      import org.higherkindedj.optics.annotations.GenerateTraversals;

                      @GenerateLenses
                      @GenerateTraversals
                      @GenerateFolds
                      @GenerateFocus
                      public record Named(
                          @Tag @Old @Dated(since = "1") String name,
                          List<@Tag String> tags,
                          Kind<ListKind.Witness, @Tag String> members) {}
                      """),
                  source(
                      "com.home.Moved",
                      """
                      package com.home;

                      import java.util.List;
                      import org.higherkindedj.hkt.Kind;
                      import org.higherkindedj.hkt.list.ListKind;
                      import org.higherkindedj.optics.annotations.GenerateFocus;
                      import org.higherkindedj.optics.annotations.GenerateFolds;
                      import org.higherkindedj.optics.annotations.GenerateLenses;
                      import org.higherkindedj.optics.annotations.GenerateTraversals;

                      @GenerateLenses(targetPackage = "com.away")
                      @GenerateTraversals(targetPackage = "com.away")
                      @GenerateFolds(targetPackage = "com.away")
                      @GenerateFocus(targetPackage = "com.away")
                      public record Moved(
                          @Tag String name,
                          List<@Tag String> tags,
                          Kind<ListKind.Witness, @Tag String> members) {}
                      """),
                  source(
                      "com.home.NameLeaf",
                      """
                      package com.home;

                      import org.higherkindedj.optics.validated.ValidatedPrism;

                      public interface NameLeaf<N> {
                        ValidatedPrism<@Tag String, N> name();
                      }
                      """),
                  source(
                      "com.away.Specs",
                      """
                      package com.away;

                      import org.higherkindedj.optics.annotations.GenerateMapping;
                      import org.higherkindedj.optics.annotations.MappingSpec;
                      import org.higherkindedj.optics.validated.ValidatedPrism;

                      public interface Specs {
                        record Tagged<N, V>(N name, V value) {}

                        record TaggedDto<VD>(String name, VD value) {}

                        @GenerateMapping
                        interface TaggedMapping<N, V, VD>
                            extends com.home.NameLeaf<N>, MappingSpec<Tagged<N, V>, TaggedDto<VD>> {
                          ValidatedPrism<VD, V> value();
                        }
                      }
                      """));

      assertThat(compilation).succeeded();
      // The deprecated one, and one setting a deprecated member, are left off even at home, where
      // they could be named: writing either would draw a warning in a file no one can put a
      // @SuppressWarnings on.
      assertGeneratedCodeContains(
          compilation, "com.home.NamedLenses", "public static Lens<Named, @Tag String> name()");
      assertGeneratedCodeContains(
          compilation, "com.away.MovedLenses", "public static Lens<Moved, String> name()");
      // A container's element and a Kind's element are named as the type they stand for, which is
      // the same decision made from the same package or from another one.
      assertGeneratedCodeContains(
          compilation, "com.home.NamedTraversals", "Traversal<Named, @Tag String> tags()");
      assertGeneratedCodeContains(
          compilation, "com.away.MovedTraversals", "Traversal<Moved, String> tags()");
      assertGeneratedCodeContains(compilation, "com.away.MovedFolds", "Fold<Moved, String> tags()");
      assertGeneratedCodeContains(
          compilation, "com.away.MovedFocus", "TraversalPath<Moved, String> members()");
      // The mix-in's package-private annotation, restated by an Impl in the spec's package.
      assertGeneratedCodeContains(
          compilation,
          "com.away.SpecsTaggedMappingImpl",
          "public ValidatedPrism<String, N> name()");
    }

    /**
     * {@code Old}, a type-use annotation deprecated by its javadoc alone, as an older library
     * writes one, and {@code Customer}, whose components carry it.
     */
    private static List<JavaFileObject> deprecatedByItsJavadoc(String packageName) {
      return List.of(
          source(
              packageName + ".Old",
              """
              package %s;

              import java.lang.annotation.ElementType;
              import java.lang.annotation.Retention;
              import java.lang.annotation.RetentionPolicy;
              import java.lang.annotation.Target;

              /**
               * A mark.
               *
               * @deprecated mark nothing
               */
              @SuppressWarnings("dep-ann")
              @Retention(RetentionPolicy.RUNTIME)
              @Target(ElementType.TYPE_USE)
              public @interface Old {}
              """
                  .formatted(packageName)),
          source(
              packageName + ".Customer",
              """
              package %s;

              import java.util.List;
              import java.util.Optional;
              import org.higherkindedj.optics.annotations.GenerateFocus;
              import org.higherkindedj.optics.annotations.GenerateFolds;
              import org.higherkindedj.optics.annotations.GenerateGetters;
              import org.higherkindedj.optics.annotations.GenerateLenses;
              import org.higherkindedj.optics.annotations.GenerateSetters;
              import org.higherkindedj.optics.annotations.GenerateTraversals;

              @GenerateLenses
              @GenerateGetters
              @GenerateSetters
              @GenerateFolds
              @GenerateTraversals
              @GenerateFocus
              @SuppressWarnings("deprecation")
              public record Customer(
                  @Old String name, List<@Old String> tags, Optional<@Old String> note) {}
              """
                  .formatted(packageName)));
    }

    @Test
    @DisplayName("an annotation deprecated by its javadoc tag alone is left off")
    void anAnnotationDeprecatedByItsJavadocTagIsLeftOff() {
      // javac reads a deprecation from the javadoc tag in source, as it does from @Deprecated, and
      // would report it in each file the optics restate the component's type in.
      Compilation compilation =
          javac()
              .withProcessors(
                  new LensProcessor(),
                  new GetterProcessor(),
                  new SetterProcessor(),
                  new FoldProcessor(),
                  new TraversalProcessor(),
                  new FocusProcessor())
              .withOptions("-Xlint:all,-processing", "-Werror")
              .compile(deprecatedByItsJavadoc("com.home"));

      assertThat(compilation).succeeded();
      assertGeneratedCodeContains(
          compilation, "com.home.CustomerLenses", "public static Lens<Customer, String> name()");
      assertGeneratedCodeContains(
          compilation, "com.home.CustomerGetters", "public static Getter<Customer, String> name()");
      assertGeneratedCodeContains(
          compilation, "com.home.CustomerSetters", "public static Setter<Customer, String> name()");
      assertGeneratedCodeContains(
          compilation, "com.home.CustomerFolds", "public static Fold<Customer, String> tags()");
      assertGeneratedCodeContains(
          compilation, "com.home.CustomerTraversals", "Traversal<Customer, String> tags()");
      assertGeneratedCodeContains(
          compilation, "com.home.CustomerTraversals", "final Optional<String> optional =");
      assertGeneratedCodeContains(
          compilation, "com.home.CustomerFocus", "FocusPath<Customer, String> name()");
      for (String generated :
          List.of(
              "com.home.CustomerLenses",
              "com.home.CustomerGetters",
              "com.home.CustomerSetters",
              "com.home.CustomerFolds",
              "com.home.CustomerTraversals",
              "com.home.CustomerFocus")) {
        assertGeneratedCodeDoesNotContain(compilation, generated, "Old");
      }
    }

    @Test
    @DisplayName("an annotation a jar deprecated by its javadoc tag alone is left off")
    void anAnnotationAJarDeprecatedByItsJavadocTagIsLeftOff(@TempDir Path tmp) throws IOException {
      // The class file keeps the tag as a mark @Deprecated does not read, and the optics of an
      // imported type restate it in the importing package.
      Compilation library = javac().compile(deprecatedByItsJavadoc("com.external"));
      assertThat(library).succeeded();
      Compilation compilation =
          javac()
              .withClasspath(
                  classpathWith(
                      classDirectory(library, Files.createDirectory(tmp.resolve("library")))))
              .withProcessors(new ImportOpticsProcessor())
              .withOptions("-Xlint:all,-processing", "-Werror")
              .compile(
                  source(
                      "com.myapp.optics.package-info",
                      """
                      @ImportOptics({com.external.Customer.class})
                      package com.myapp.optics;

                      import org.higherkindedj.optics.annotations.ImportOptics;
                      """));

      assertThat(compilation).succeeded();
      assertGeneratedCodeContains(
          compilation,
          "com.myapp.optics.CustomerLenses",
          "public static Lens<Customer, String> name()");
      // The local a generator plugged in through the SPI declares in the body it writes.
      assertGeneratedCodeContains(
          compilation, "com.myapp.optics.CustomerLenses", "final Optional<String> optional =");
      assertGeneratedCodeDoesNotContain(compilation, "com.myapp.optics.CustomerLenses", "Old");
    }

    @Test
    @DisplayName(
        "an annotation a jar set to a class its member's bound here does not take is left off")
    void aClassValueTheBoundNoLongerTakesIsLeftOff(@TempDir Path tmp) throws IOException {
      // Customer's class file was compiled against versions of these annotation types whose Class
      // members took any class, and the classpath here has versions that bound them. javac reads a
      // class literal against the bound where it compiles the lens. Plain is no Handler. Box is
      // raw, so it is no Holder<?>, which no reading by erasure alone would tell. Strong is no
      // array.
      //
      // Some types are missing, and javac fails where it reads the bound or searches between the
      // value and the bound, superclass line first: Gated's bound; Weak's and Sub's superclasses,
      // so Weak[] too; Extra before Handler among Reversed's interfaces; Gone3 among the supertypes
      // of Sub3, the super bound Base3 is read against; and Gone2, the type argument of the
      // Holder2 that Foo2 implements. Those are left off rather than asked about, which would
      // throw. CycleA, whose line loops through two versions, is read once and left off, as it
      // is no Handler.
      //
      // Kept: Ordered, as javac finds Handler before Extra; Strong, a Handler; int.class, a
      // Class<Integer>; void.class, a Class<Void>; int[].class against its own bound; Strong.class
      // against Class<Strong>; any class against a raw Class; and, as javac reads no supertype for
      // them, Weak[].class against Serializable and Weak.class against Object.
      List<JavaFileObject> shared =
          List.of(
              source("com.external.Handler", "package com.external; public interface Handler {}"),
              source("com.external.Holder", "package com.external; public interface Holder<T> {}"),
              source(
                  "com.external.Strong",
                  "package com.external; public class Strong implements Handler {}"));
      Compilation library =
          javac()
              .compile(
                  Stream.concat(
                          shared.stream(),
                          Stream.of(
                              typeUse("Handled", "Class<?> value();"),
                              typeUse("Listed", "Class<?>[] value();"),
                              typeUse("Held", "Class<?> value();"),
                              typeUse("Bounded", "Class<?> value();"),
                              typeUse("Gated", "Class<?> value();"),
                              typeUse("Weakly", "Class<? extends Handler> value();"),
                              typeUse("Arrayed", "Class<?> value();"),
                              typeUse("ArrayOnly", "Class<?> value();"),
                              typeUse("Supered", "Class<? super Sub3> value();"),
                              typeUse(
                                  "Generic2",
                                  "Class<? extends Holder2<? extends CharSequence>> value();"),
                              source(
                                  "com.external.Holder2",
                                  "package com.external; public interface Holder2<T> {}"),
                              source(
                                  "com.external.Gone2",
                                  "package com.external; public interface Gone2 extends CharSequence {}"),
                              source(
                                  "com.external.Foo2",
                                  "package com.external; public class Foo2 implements Holder2<Gone2> {}"),
                              source(
                                  "com.external.Base3",
                                  "package com.external; public class Base3 {}"),
                              source(
                                  "com.external.Gone3",
                                  "package com.external; public class Gone3 extends Base3 {}"),
                              source(
                                  "com.external.Sub3",
                                  "package com.external; public class Sub3 extends Gone3 {}"),
                              typeUse(
                                  "Counted",
                                  "Class<?> value(); Class<?> unit(); Class<?> arrays();"
                                      + " Class raw(); Class<?> exact(); Class<?> serial();"
                                      + " Class<?> anything();"),
                              source(
                                  "com.external.GoneBase",
                                  "package com.external; public class GoneBase {}"),
                              source(
                                  "com.external.Sub",
                                  "package com.external; public class Sub extends GoneBase implements Handler {}"),
                              source(
                                  "com.external.Middle",
                                  "package com.external; public class Middle implements Handler {}"),
                              source(
                                  "com.external.Weak",
                                  "package com.external; public class Weak extends Middle {}"),
                              source(
                                  "com.external.Extra",
                                  "package com.external; public interface Extra {}"),
                              source(
                                  "com.external.Ordered",
                                  "package com.external; public class Ordered implements Handler, Extra {}"),
                              source(
                                  "com.external.Reversed",
                                  "package com.external; public class Reversed implements Extra, Handler {}"),
                              source(
                                  "com.external.CycleA",
                                  "package com.external; public class CycleA extends CycleB {}"),
                              source(
                                  "com.external.CycleB",
                                  "package com.external; public class CycleB {}"),
                              source(
                                  "com.external.Plain",
                                  "package com.external; public class Plain {}"),
                              source(
                                  "com.external.Box",
                                  "package com.external; public class Box<T> implements Holder<T> {}"),
                              source(
                                  "com.external.Customer",
                                  """
                                  package com.external;

                                  public record Customer(
                                      @Handled(Plain.class) String handled,
                                      @Listed({Strong.class, Plain.class}) String listed,
                                      @Held(Box.class) String held,
                                      @Bounded(Strong.class) String bounded,
                                      @Gated(Strong.class) String gated,
                                      @Weakly(Weak.class) String weakly,
                                      @Arrayed(Weak[].class) String arrayed,
                                      @Weakly(Ordered.class) String ordered,
                                      @Weakly(Reversed.class) String reversed,
                                      @Bounded(CycleA.class) String cyclic,
                                      @Weakly(Sub.class) String sub,
                                      @ArrayOnly(Strong.class) String arrayOnly,
                                      @Supered(Base3.class) String supered,
                                      @Generic2(Foo2.class) String generic,
                                      @Counted(
                                              value = int.class,
                                              unit = void.class,
                                              arrays = int[].class,
                                              raw = Plain.class,
                                              exact = Strong.class,
                                              serial = Weak[].class,
                                              anything = Weak.class)
                                          String counted) {}
                                  """)))
                      .toList());
      assertThat(library).succeeded();
      Compilation versions =
          javac()
              .compile(
                  Stream.concat(
                          shared.stream(),
                          Stream.of(
                              typeUse("Handled", "Class<? extends Handler> value();"),
                              typeUse("Listed", "Class<? extends Handler>[] value();"),
                              typeUse("Held", "Class<? extends Holder<?>> value();"),
                              typeUse("Bounded", "Class<? extends Handler> value();"),
                              typeUse("Gated", "Class<? extends Gone> value();"),
                              typeUse("Arrayed", "Class<? extends Handler[]> value();"),
                              typeUse("ArrayOnly", "Class<? extends Object[]> value();"),
                              source(
                                  "com.external.Gone",
                                  "package com.external; public interface Gone {}"),
                              source(
                                  "com.external.CycleB",
                                  "package com.external; public class CycleB extends CycleA {}"),
                              source(
                                  "com.external.CycleA",
                                  "package com.external; public class CycleA {}"),
                              typeUse(
                                  "Counted",
                                  "Class<? extends Number> value(); Class<? super Void> unit();"
                                      + " Class<? extends int[]> arrays(); Class raw();"
                                      + " Class<Strong> exact();"
                                      + " Class<? extends java.io.Serializable> serial();"
                                      + " Class<? extends Object> anything();")))
                      .toList());
      assertThat(versions).succeeded();

      // The other versions come first on the classpath, so javac reads them in place of the
      // library's.
      Path versionClasses =
          classDirectory(versions, Files.createDirectory(tmp.resolve("versions")));
      Path libraryClasses = classDirectory(library, Files.createDirectory(tmp.resolve("library")));
      Files.delete(versionClasses.resolve("com/external/Gone.class"));
      Files.delete(libraryClasses.resolve("com/external/Middle.class"));
      Files.delete(libraryClasses.resolve("com/external/Extra.class"));
      Files.delete(libraryClasses.resolve("com/external/GoneBase.class"));
      Files.delete(libraryClasses.resolve("com/external/Gone3.class"));
      Files.delete(libraryClasses.resolve("com/external/Gone2.class"));
      // The library's CycleA extends CycleB, and the version of CycleB here extends CycleA: a cycle
      // javac reports only after the processors run, which the walk must not follow for ever.
      Files.delete(versionClasses.resolve("com/external/CycleA.class"));
      Compilation compilation =
          javac()
              .withClasspath(classpathWith(versionClasses, libraryClasses))
              .withProcessors(new ImportOpticsProcessor())
              .compile(
                  source(
                      "com.external.package-info",
                      """
                      @ImportOptics({com.external.Customer.class})
                      package com.external;

                      import org.higherkindedj.optics.annotations.ImportOptics;
                      """));

      assertThat(compilation).succeeded();
      for (String skewed :
          List.of(
              "handled",
              "listed",
              "held",
              "gated",
              "weakly",
              "arrayed",
              "reversed",
              "cyclic",
              "sub",
              "arrayOnly",
              "supered",
              "generic")) {
        assertGeneratedCodeContains(
            compilation,
            "com.external.CustomerLenses",
            "public static Lens<Customer, String> " + skewed + "()");
      }
      assertGeneratedCodeContains(
          compilation,
          "com.external.CustomerLenses",
          "public static Lens<Customer, @Bounded(Strong.class) String> bounded()");
      assertGeneratedCodeContains(
          compilation,
          "com.external.CustomerLenses",
          "public static Lens<Customer, @Weakly(Ordered.class) String> ordered()");
      assertGeneratedCodeContains(
          compilation,
          "com.external.CustomerLenses",
          "@Counted(value = int.class, unit = void.class, arrays = int[].class, raw = Plain.class,"
              + " exact = Strong.class, serial = Weak[].class, anything = Weak.class)");
    }

    @Test
    @DisplayName("an annotation a jar wrote against another version of its types is left off")
    void anAnnotationWrittenAgainstAnotherVersionIsLeftOff(@TempDir Path tmp) throws IOException {
      // Customer's class file was compiled against one version of each annotation type below, and
      // the classpath the optics are generated against has another: a member gone, a member of
      // another type, or an enum without the constant. javac makes up what the class file names
      // and the version lacks, and a lens written with it would not compile. Kinds, the same in
      // both, sets a member of every kind a value can take, and is kept.
      Compilation library =
          javac()
              .compile(
                  typeUse("Revised", "int revision() default 0;"),
                  typeUse("Coded", "int code() default 0;"),
                  typeUse("Leveled", "Level value();"),
                  typeUse("Named", "String value();"),
                  typeUse("Typed", "Class<?> value();"),
                  typeUse("Ranked", "Level value();"),
                  typeUse("Graded", "Level value();"),
                  typeUse("Nesting", "Inner value();"),
                  typeUse("Holding", "Inner value();"),
                  typeUse("Listing", "int[] value();"),
                  typeUse(
                      "Widened",
                      "byte b(); short s(); char c(); int i(); long j(); float f(); String text();"),
                  typeUse("Flagged", "boolean value();"),
                  typeUse("Dflt", ""),
                  typeUse("FromByte", "byte value();"),
                  typeUse("FromShort", "short value();"),
                  typeUse("FromLong", "long value();"),
                  typeUse("FromFloat", "float value();"),
                  typeUse("IntFits", "int value();"),
                  typeUse("IntOver", "int value();"),
                  typeUse("ByteUnder", "byte value();"),
                  typeUse("ShortOver", "short value();"),
                  typeUse("CharFits", "char value();"),
                  typeUse("CharOver", "char value();"),
                  typeUse("Classed", ""),
                  typeUse(
                      "Kinds",
                      "boolean z(); byte b(); char c(); short s(); int i(); long j(); float f();"
                          + " double d(); String text(); Class<?> type(); Level level();"
                          + " Inner inner(); int[] ints();"),
                  source("com.external.Inner", "package com.external; public @interface Inner {}"),
                  source(
                      "com.external.Level",
                      "package com.external; public enum Level { LOW, HIGH }"),
                  source(
                      "com.external.Customer",
                      """
                      package com.external;

                      public record Customer(
                          @Revised(revision = 2) String name,
                          @Coded(code = 5) String code,
                          @Leveled(Level.HIGH) String level,
                          @Named("n") String named,
                          @Typed(String.class) String typed,
                          @Ranked(Level.LOW) String ranked,
                          @Graded(Level.LOW) String graded,
                          @Nesting(@Inner) String nesting,
                          @Holding(@Inner) String holding,
                          @Listing({1, 2}) String listing,
                          @Widened(b = 1, s = 2, c = 'c', i = 3, j = 4L, f = 5f, text = "t")
                              String widened,
                          @Flagged(true) String flagged,
                          @Dflt String dflt,
                          @FromByte(1) String fromByte,
                          @FromShort(1) String fromShort,
                          @FromLong(1L) String fromLong,
                          @FromFloat(1f) String fromFloat,
                          @IntFits(1) String intFits,
                          @IntOver(300) String intOver,
                          @ByteUnder(-1) String byteUnder,
                          @ShortOver(300) String shortOver,
                          @CharFits('c') String charFits,
                          @CharOver((char) 40000) String charOver,
                          @Classed String classed,
                          @Kinds(
                                  z = true,
                                  b = 1,
                                  c = 'c',
                                  s = 2,
                                  i = 3,
                                  j = 4L,
                                  f = 5f,
                                  d = 6d,
                                  text = "t",
                                  type = String.class,
                                  level = Level.LOW,
                                  inner = @Inner,
                                  ints = {7})
                              String kinds) {}
                      """));
      assertThat(library).succeeded();
      Compilation versions =
          javac()
              .compile(
                  typeUse("Revised", ""),
                  typeUse("Coded", "String code() default \"\";"),
                  typeUse("Leveled", "Level value();"),
                  typeUse("Named", "int value();"),
                  typeUse("Typed", "String value();"),
                  typeUse("Ranked", "int value();"),
                  typeUse("Graded", "Grade value();"),
                  typeUse("Nesting", "int value();"),
                  typeUse("Holding", "Other value();"),
                  typeUse("Listing", "int value();"),
                  typeUse(
                      "Widened",
                      "short b(); int s(); int c(); long i(); float j(); double f();"
                          + " String[] text();"),
                  typeUse("Flagged", "int value();"),
                  typeUse("Dflt", "String since();"),
                  typeUse("FromByte", "char value();"),
                  typeUse("FromShort", "byte value();"),
                  typeUse("FromLong", "int value();"),
                  typeUse("FromFloat", "long value();"),
                  typeUse("IntFits", "short value();"),
                  typeUse("IntOver", "byte value();"),
                  typeUse("ByteUnder", "char value();"),
                  typeUse("ShortOver", "byte value();"),
                  typeUse("CharFits", "byte value();"),
                  typeUse("CharOver", "short value();"),
                  source("com.external.Classed", "package com.external; public class Classed {}"),
                  source("com.external.Other", "package com.external; public @interface Other {}"),
                  source("com.external.Grade", "package com.external; public enum Grade { LOW }"),
                  source("com.external.Level", "package com.external; public enum Level { LOW }"));
      assertThat(versions).succeeded();

      // The other versions come first on the classpath, so javac reads them in place of the
      // library's. The lenses are written into the record's own package, where a made-up constant
      // would be visible.
      Compilation compilation =
          javac()
              .withClasspath(
                  classpathWith(
                      classDirectory(versions, Files.createDirectory(tmp.resolve("versions"))),
                      classDirectory(library, Files.createDirectory(tmp.resolve("library")))))
              .withProcessors(new ImportOpticsProcessor())
              .compile(
                  source(
                      "com.external.package-info",
                      """
                      @ImportOptics({com.external.Customer.class})
                      package com.external;

                      import org.higherkindedj.optics.annotations.ImportOptics;
                      """));

      assertThat(compilation).succeeded();
      for (String skewed :
          List.of(
              "name",
              "code",
              "level",
              "named",
              "typed",
              "ranked",
              "graded",
              "nesting",
              "holding",
              "listing",
              "flagged",
              "dflt",
              "fromLong",
              "fromFloat",
              "intOver",
              "byteUnder",
              "shortOver",
              "charOver",
              "classed")) {
        assertGeneratedCodeContains(
            compilation,
            "com.external.CustomerLenses",
            "public static Lens<Customer, String> " + skewed + "()");
      }
      assertGeneratedCodeContains(compilation, "com.external.CustomerLenses", "@Kinds(");
      // Each widening javac applies to a constant, each integral constant that fits where the
      // member is now a byte, a short or a char, and a single value where the member is now an
      // array, is written as javac takes it, so the annotation is kept.
      for (String kept :
          List.of("@Widened(", "@FromByte(", "@FromShort(", "@IntFits(", "@CharFits(")) {
        assertGeneratedCodeContains(compilation, "com.external.CustomerLenses", kept);
      }
    }

    @Test
    @DisplayName("an annotation whose unset member's type this classpath lacks is left off")
    void anUnsetMemberOfAMissingTypeLeavesItOff(@TempDir Path tmp) throws IOException {
      // The record's class file stores only the values it sets. javac reads every member's type
      // when it compiles the generated lens. The classpath still has Level, so @Present is kept.
      Compilation library =
          javac()
              .compile(
                  typeUse("Tagged", "String value(); Inner inner() default @Inner;"),
                  typeUse("Listed", "String value(); Inner[] inners() default {};"),
                  typeUse("Ranked", "String value(); Grade grade() default Grade.LOW;"),
                  typeUse("Present", "String value(); Level level() default Level.LOW;"),
                  source("com.external.Inner", "package com.external; public @interface Inner {}"),
                  source("com.external.Grade", "package com.external; public enum Grade { LOW }"),
                  source("com.external.Level", "package com.external; public enum Level { LOW }"),
                  source(
                      "com.external.Customer",
                      """
                      package com.external;

                      public record Customer(
                          @Tagged("t") String tagged,
                          @Listed("l") String listed,
                          @Ranked("r") String ranked,
                          @Present("p") String present) {}
                      """));
      assertThat(library).succeeded();
      Path classes = classDirectory(library, Files.createDirectory(tmp.resolve("library")));
      Files.delete(classes.resolve("com/external/Inner.class"));
      Files.delete(classes.resolve("com/external/Grade.class"));

      Compilation compilation =
          javac()
              .withClasspath(classpathWith(classes))
              .withProcessors(new ImportOpticsProcessor())
              .compile(
                  source(
                      "com.external.package-info",
                      """
                      @ImportOptics({com.external.Customer.class})
                      package com.external;

                      import org.higherkindedj.optics.annotations.ImportOptics;
                      """));

      assertThat(compilation).succeeded();
      for (String omitted : List.of("tagged", "listed", "ranked")) {
        assertGeneratedCodeContains(
            compilation,
            "com.external.CustomerLenses",
            "public static Lens<Customer, String> " + omitted + "()");
      }
      assertGeneratedCodeContains(
          compilation,
          "com.external.CustomerLenses",
          "public static Lens<Customer, @Present(\"p\") String> present()");
    }

    @Test
    @DisplayName("an annotation whose target on this classpath leaves out type uses is left off")
    void anAnnotationNoLongerForTypeUsesIsLeftOff(@TempDir Path tmp) throws IOException {
      Compilation library =
          javac()
              .compile(
                  typeUse("Moved", ""),
                  typeUse("Untargeted", ""),
                  typeUse("Both", ""),
                  source(
                      "com.external.Customer",
                      """
                      package com.external;

                      public record Customer(
                          @Moved String moved, @Untargeted String untargeted, @Both String both) {}
                      """));
      assertThat(library).succeeded();
      Compilation versions =
          javac()
              .compile(
                  source(
                      "com.external.Moved",
                      """
                      package com.external;

                      import java.lang.annotation.ElementType;
                      import java.lang.annotation.Retention;
                      import java.lang.annotation.RetentionPolicy;
                      import java.lang.annotation.Target;

                      @Retention(RetentionPolicy.RUNTIME)
                      @Target(ElementType.FIELD)
                      public @interface Moved {}
                      """),
                  source(
                      "com.external.Untargeted",
                      """
                      package com.external;

                      import java.lang.annotation.Retention;
                      import java.lang.annotation.RetentionPolicy;

                      @Retention(RetentionPolicy.RUNTIME)
                      public @interface Untargeted {}
                      """),
                  source(
                      "com.external.Both",
                      """
                      package com.external;

                      import java.lang.annotation.ElementType;
                      import java.lang.annotation.Retention;
                      import java.lang.annotation.RetentionPolicy;
                      import java.lang.annotation.Target;

                      @Retention(RetentionPolicy.RUNTIME)
                      @Target({ElementType.FIELD, ElementType.TYPE_USE})
                      public @interface Both {}
                      """));
      assertThat(versions).succeeded();

      // javac reads these definitions first. Only @Both still applies to type uses.
      Compilation compilation =
          javac()
              .withClasspath(
                  classpathWith(
                      classDirectory(versions, Files.createDirectory(tmp.resolve("versions"))),
                      classDirectory(library, Files.createDirectory(tmp.resolve("library")))))
              .withProcessors(new ImportOpticsProcessor())
              .compile(
                  source(
                      "com.external.package-info",
                      """
                      @ImportOptics({com.external.Customer.class})
                      package com.external;

                      import org.higherkindedj.optics.annotations.ImportOptics;
                      """));

      assertThat(compilation).succeeded();
      for (String omitted : List.of("moved", "untargeted")) {
        assertGeneratedCodeContains(
            compilation,
            "com.external.CustomerLenses",
            "public static Lens<Customer, String> " + omitted + "()");
      }
      assertGeneratedCodeContains(
          compilation,
          "com.external.CustomerLenses",
          "public static Lens<Customer, @Both String> both()");
    }

    @Test
    @DisplayName("an annotation whose target names a kind this JDK lacks is left off")
    void anAnnotationTargetingAKindThisJdkLacksIsLeftOff(@TempDir Path tmp) throws IOException {
      Compilation library =
          javac()
              .compile(
                  typeUse("Later", ""),
                  typeUse("Elsewhere", ""),
                  source(
                      "com.external.Customer",
                      """
                      package com.external;

                      public record Customer(@Later String later, @Elsewhere String elsewhere) {}
                      """));
      assertThat(library).succeeded();
      Path classes = classDirectory(library, Files.createDirectory(tmp.resolve("library")));
      // As a later JDK may write them: @Later names TYPE_USE beside a kind this JDK's ElementType
      // lacks, and @Elsewhere names that kind alone. javac refuses @Later where it checks a
      // declaration, such as the wither's parameter, and reading either as an enum would throw.
      retarget(classes.resolve("com/external/Later.class"), "FUTURE_KIND", "TYPE_USE");
      retarget(classes.resolve("com/external/Elsewhere.class"), "FUTURE_KIND");

      Compilation compilation =
          javac()
              .withClasspath(classpathWith(classes))
              .withProcessors(new ImportOpticsProcessor())
              .compile(
                  source(
                      "com.external.package-info",
                      """
                      @ImportOptics({com.external.Customer.class})
                      package com.external;

                      import org.higherkindedj.optics.annotations.ImportOptics;
                      """));

      assertThat(compilation).succeeded();
      for (String omitted : List.of("later", "elsewhere")) {
        assertGeneratedCodeContains(
            compilation,
            "com.external.CustomerLenses",
            "public static Lens<Customer, String> " + omitted + "()");
      }
    }

    /** Rewrites an annotation type's class file so that its {@code @Target} names these kinds. */
    private static void retarget(Path classFile, String... kinds) throws IOException {
      ClassDesc target = ClassDesc.of("java.lang.annotation.Target");
      ClassDesc elementType = ClassDesc.of("java.lang.annotation.ElementType");
      AnnotationElement named =
          AnnotationElement.of(
              "value",
              AnnotationValue.ofArray(
                  Stream.of(kinds)
                      .<AnnotationValue>map(kind -> AnnotationValue.ofEnum(elementType, kind))
                      .toList()));
      ClassFile files = ClassFile.of();
      byte[] rewritten =
          files.transformClass(
              files.parse(Files.readAllBytes(classFile)),
              (builder, element) ->
                  builder.with(
                      element instanceof RuntimeVisibleAnnotationsAttribute annotations
                          ? RuntimeVisibleAnnotationsAttribute.of(
                              annotations.annotations().stream()
                                  .map(
                                      annotation ->
                                          annotation.classSymbol().equals(target)
                                              ? Annotation.of(target, named)
                                              : annotation)
                                  .toList())
                          : element));
      Files.write(classFile, rewritten);
    }

    @Test
    @DisplayName("an annotation naming a constant a later round brings keeps its value")
    void anAnnotationNamingALaterRoundConstantKeepsItsValue() {
      // Paths is written in the first round, where javac hands the lens processor the value as a
      // mark, not a string, which written out would be the wrong value. The record waits for the
      // round that brings Paths, and the annotation is written with the value it resolves to.
      Compilation compilation =
          javac()
              .withProcessors(new WritesPaths(), new LensProcessor())
              .compile(
                  source(
                      "com.home.Pathed",
                      """
                      package com.home;

                      import java.lang.annotation.ElementType;
                      import java.lang.annotation.Target;

                      @Target(ElementType.TYPE_USE)
                      public @interface Pathed {
                        String value();
                      }
                      """),
                  source(
                      "com.home.Route",
                      """
                      package com.home;

                      import org.higherkindedj.optics.annotations.GenerateLenses;

                      @GenerateLenses
                      public record Route(@Pathed(Paths.HOME) String path) {}
                      """));

      assertThat(compilation).succeeded();
      assertGeneratedCodeContains(
          compilation,
          "com.home.RouteLenses",
          "public static Lens<Route, @Pathed(\"/home\") String> path()");
    }

    @Test
    @DisplayName("an annotation an importer reads before its constant resolves is left off")
    void anImporterLeavesOffAnAnnotationNamingALaterRoundConstant() {
      // An importer waits for a type a later round brings, not for a constant a type-use
      // annotation sets, so it reads the value as javac's mark in the first round, and the
      // annotation is left off rather than written with the wrong value.
      Compilation compilation =
          javac()
              .withProcessors(new WritesPaths(), new ImportOpticsProcessor())
              .compile(
                  source(
                      "com.home.Pathed",
                      """
                      package com.home;

                      import java.lang.annotation.ElementType;
                      import java.lang.annotation.Target;

                      @Target(ElementType.TYPE_USE)
                      public @interface Pathed {
                        String value();
                      }
                      """),
                  source(
                      "com.home.Route",
                      """
                      package com.home;

                      public record Route(@Pathed(Paths.HOME) String path) {}
                      """),
                  source(
                      "com.home.RouteImports",
                      """
                      package com.home;

                      import org.higherkindedj.optics.annotations.ImportOptics;

                      @ImportOptics({Route.class})
                      final class RouteImports {}
                      """));

      assertThat(compilation).succeeded();
      assertGeneratedCodeContains(
          compilation, "com.home.RouteLenses", "public static Lens<Route, String> path()");
    }

    /** Writes {@code com.home.Paths} in the first round, before the lens processor can see it. */
    @SupportedAnnotationTypes("*")
    private static final class WritesPaths extends AbstractProcessor {

      private boolean written;

      @Override
      public SourceVersion getSupportedSourceVersion() {
        return SourceVersion.latestSupported();
      }

      @Override
      public boolean process(Set<? extends TypeElement> annotations, RoundEnvironment roundEnv) {
        if (!written) {
          written = true;
          try (Writer writer =
              processingEnv.getFiler().createSourceFile("com.home.Paths").openWriter()) {
            writer.write(
                "package com.home; public final class Paths { private Paths() {} public static"
                    + " final String HOME = \"/home\"; }");
          } catch (IOException e) {
            throw new UncheckedIOException(e);
          }
        }
        return false;
      }
    }

    /** A type-use annotation in {@code com.external}, retained at run time, with these members. */
    private static JavaFileObject typeUse(String name, String members) {
      return source(
          "com.external." + name,
          """
          package com.external;

          import java.lang.annotation.ElementType;
          import java.lang.annotation.Retention;
          import java.lang.annotation.RetentionPolicy;
          import java.lang.annotation.Target;

          @Retention(RetentionPolicy.RUNTIME)
          @Target(ElementType.TYPE_USE)
          public @interface %s { %s }
          """
              .formatted(name, members));
    }

    @Test
    @DisplayName("an annotation is left off elsewhere where an argument names what it cannot see")
    void anAnnotationArgumentTheFileCannotNameIsLeftOffElsewhere() {
      // Ref is public, but a file in com.away cannot name Hidden or Secret, however an argument
      // reaches them: a class, an array of one, an element of an array, an enum constant or a
      // nested annotation's argument.
      Compilation compilation =
          javac()
              .withProcessors(new LensProcessor())
              .compile(
                  source(
                      "com.home.Ref",
                      """
                      package com.home;

                      import java.lang.annotation.ElementType;
                      import java.lang.annotation.Target;

                      @Target(ElementType.TYPE_USE)
                      public @interface Ref {
                        Class<?> value() default Object.class;

                        Class<?>[] more() default {};

                        Shade shade() default Shade.LIGHT;

                        Secret secret() default Secret.ON;

                        Note note() default @Note;

                        String text() default "";
                      }
                      """),
                  source(
                      "com.home.Note",
                      "package com.home; public @interface Note { Class<?> value() default"
                          + " Object.class; }"),
                  source("com.home.Shade", "package com.home; public enum Shade { LIGHT, DARK }"),
                  source("com.home.Secret", "package com.home; enum Secret { ON, OFF }"),
                  source("com.home.Hidden", "package com.home; class Hidden {}"),
                  source("com.home.Shown", "package com.home; public class Shown {}"),
                  source(
                      "com.home.Named",
                      """
                      package com.home;

                      import org.higherkindedj.optics.annotations.GenerateLenses;

                      @GenerateLenses
                      public record Named(@Ref(Hidden.class) String name) {}
                      """),
                  source(
                      "com.home.Moved",
                      """
                      package com.home;

                      import org.higherkindedj.optics.annotations.GenerateLenses;

                      @GenerateLenses(targetPackage = "com.away")
                      public record Moved(
                          @Ref(Hidden.class) String hidden,
                          @Ref(Hidden[].class) String hiddenArray,
                          @Ref(more = {Shown.class, Hidden.class}) String hiddenElement,
                          @Ref(secret = Secret.OFF) String secret,
                          @Ref(note = @Note(Hidden.class)) String hiddenNote,
                          @Ref(Shown.class) String shown,
                          @Ref(int.class) String primitive,
                          @Ref(shade = Shade.DARK, text = "x") String plain) {}
                      """));

      assertThat(compilation).succeeded();
      // At home, Hidden can be named.
      assertGeneratedCodeContains(
          compilation,
          "com.home.NamedLenses",
          "public static Lens<Named, @Ref(Hidden.class) String> name()");
      for (String leftOff :
          new String[] {"hidden", "hiddenArray", "hiddenElement", "secret", "hiddenNote"}) {
        assertGeneratedCodeContains(
            compilation,
            "com.away.MovedLenses",
            "public static Lens<Moved, String> " + leftOff + "()");
      }
      assertGeneratedCodeContains(
          compilation,
          "com.away.MovedLenses",
          "public static Lens<Moved, @Ref(Shown.class) String> shown()");
      assertGeneratedCodeContains(
          compilation,
          "com.away.MovedLenses",
          "public static Lens<Moved, @Ref(int.class) String> primitive()");
      assertGeneratedCodeContains(
          compilation,
          "com.away.MovedLenses",
          "public static Lens<Moved, @Ref(shade = Shade.DARK, text = \"x\") String> plain()");
    }

    @Test
    @DisplayName(
        "@ImportOptics leaves off one private to the type it imports, and one it cannot see")
    void importOpticsLeavesOffAPrivateAnnotation() {
      Compilation compilation =
          javac()
              .withProcessors(new ImportOpticsProcessor())
              .compile(
                  source(
                      "com.external.Tag",
                      """
                      package com.external;

                      import java.lang.annotation.ElementType;
                      import java.lang.annotation.Target;

                      @Target(ElementType.TYPE_USE)
                      @interface Tag {}
                      """),
                  source(
                      "com.external.Customer",
                      """
                      package com.external;

                      import java.lang.annotation.ElementType;
                      import java.lang.annotation.Target;
                      import java.util.List;
                      import java.util.Optional;

                      public record Customer(
                          @Customer.Internal String name,
                          List<@Tag String> tags,
                          Optional<@Tag String> note) {
                        @Target(ElementType.TYPE_USE)
                        private @interface Internal {}
                      }
                      """),
                  source(
                      "com.myapp.optics.package-info",
                      """
                      @ImportOptics({com.external.Customer.class})
                      package com.myapp.optics;

                      import org.higherkindedj.optics.annotations.ImportOptics;
                      """));

      assertThat(compilation).succeeded();
      assertGeneratedCodeContains(
          compilation,
          "com.myapp.optics.CustomerLenses",
          "public static Lens<Customer, String> name()");
      // The optics land in the importing package, which the imported type's own package-private
      // annotation cannot reach, elements included: in the traversal's focus, and in the local a
      // generator plugged in through the SPI declares in the body it writes.
      assertGeneratedCodeContains(
          compilation,
          "com.myapp.optics.CustomerLenses",
          "public static Traversal<Customer, String> tagsTraversal()");
      assertGeneratedCodeContains(
          compilation, "com.myapp.optics.CustomerLenses", "final Optional<String> optional =");
    }
  }

  @Nested
  @DisplayName("@EffectAlgebra, whose own output is @NullMarked")
  class NullMarkedOutput {

    private static final JavaFileObject NOTE_OP =
        JavaFileObjects.forSourceString(
            "com.example.NoteOp",
            """
            package com.example;

            import org.jspecify.annotations.Nullable;
            import org.higherkindedj.hkt.effect.annotation.EffectAlgebra;

            @EffectAlgebra
            public sealed interface NoteOp<A> permits NoteOp.Write {
              record Write<A>(@Nullable String note) implements NoteOp<A> {}
            }
            """);

    @Test
    @DisplayName("the smart constructor keeps it, so it accepts what the record it wraps accepts")
    void smartConstructorKeepsIt() {
      Compilation compilation =
          javac().withProcessors(new EffectAlgebraProcessor()).compile(NOTE_OP);

      assertThat(compilation).succeeded();
      // Without it, `write(null)` is rejected under the file's own @NullMarked while
      // `new NoteOp.Write<>(null)` - the call the smart constructor exists to wrap - is not.
      assertGeneratedCodeContains(
          compilation,
          "com.example.NoteOpOps",
          "public static <A> Free<NoteOpKind.Witness, A> write(@Nullable String note)");
      // The Bound inner class repeats the signature, and would repeat the loss with it.
      assertGeneratedCodeContains(
          compilation,
          "com.example.NoteOpOps",
          "public <A> Free<G, A> write(@Nullable String note)");
    }

    @Test
    @DisplayName("the emitted file compiles, annotation and its import included")
    void theEmittedFileCompiles() {
      // The annotation has to be written into a file that names it: an emitted @Nullable with no
      // import is a generated file the consuming build cannot compile.
      Compilation compilation =
          javac().withProcessors(new EffectAlgebraProcessor()).compile(NOTE_OP);

      assertThat(compilation).succeededWithoutWarnings();
      assertGeneratedCodeContains(
          compilation,
          "com.example.NoteOpOps",
          "public static <A> Free<NoteOpKind.Witness, A> write");
      GeneratorTestHelper.assertGeneratedCodeContainsRaw(
          compilation, "com.example.NoteOpOps", "import org.jspecify.annotations.Nullable;");
      GeneratorTestHelper.assertGeneratedCodeContainsRaw(
          compilation, "com.example.NoteOpOps", "@NullMarked");
    }
  }
}
