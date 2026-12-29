// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.optics.processing;

import static com.google.testing.compile.CompilationSubject.assertThat;
import static com.google.testing.compile.Compiler.javac;
import static org.higherkindedj.hkt.assertions.ValidatedAssert.assertThatValidated;

import com.google.testing.compile.Compilation;
import com.google.testing.compile.JavaFileObjects;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import javax.tools.Diagnostic;
import javax.tools.JavaFileObject;
import org.assertj.core.api.Assertions;
import org.higherkindedj.hkt.nonemptylist.NonEmptyList;
import org.higherkindedj.hkt.validated.FieldError;
import org.higherkindedj.hkt.validated.Validated;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * A refusal's fix line is code the author can write and have work. Each group compiles the refused
 * shapes and asserts the line each refusal offers, then compiles every one of those lines pasted
 * into its spec, under {@code -Xlint:all -Werror} and with nothing else to say, and runs the result
 * where the line promises a behaviour. A fix line that does not compile, leads to another refusal,
 * or compiles and maps something else fails here.
 */
@DisplayName("MappingProcessor - fix lines that can be followed")
class MappingFixLineTest {

  private static final String IMPORTS =
      """
      package com.example;

      import java.util.*;
      import org.higherkindedj.hkt.validated.*;
      import org.higherkindedj.optics.annotations.*;
      import org.higherkindedj.optics.validated.*;

      """;

  private static final String UUID_ERROR =
      "not a UUID (expected e.g. 123e4567-e89b-12d3-a456-426614174000)";

  private static final String LOCALE_ERROR = "not a BCP 47 language tag (expected e.g. en-GB)";

  private static JavaFileObject source(String body) {
    return JavaFileObjects.forSourceString("com.example.Model", IMPORTS + body);
  }

  private static Compilation compile(String body) {
    return javac().withProcessors(new MappingProcessor()).compile(source(body));
  }

  /** Compiles followed fix lines, asserting they succeed with nothing to say. */
  private static RuntimeCompilationHelper.CompiledResult compileFollowed(String body) {
    Compilation compilation =
        javac()
            .withProcessors(new MappingProcessor())
            // every type sits in one file, which the generated Impls then name from their own
            .withOptions("-Xlint:all,-processing,-auxiliaryclass", "-Werror")
            .compile(source(body));
    assertThat(compilation).succeededWithoutWarnings();
    Assertions.assertThat(compilation.diagnostics())
        .as("notes on the followed fix lines")
        .noneMatch(d -> d.getKind() == Diagnostic.Kind.NOTE);
    return new RuntimeCompilationHelper.CompiledResult(compilation);
  }

  /** Runs a static method of the {@code Probe} class a followed body declares. */
  @SuppressWarnings("unchecked") // reflective call into the generated Impl
  private static Validated<NonEmptyList<FieldError>, Object> probe(
      RuntimeCompilationHelper.CompiledResult result, String method)
      throws ReflectiveOperationException {
    return (Validated<NonEmptyList<FieldError>, Object>)
        result.invokeStatic("com.example.Probe", method);
  }

  @Test
  @DisplayName("a misspelt @MapKey value suggests a component name that compiles")
  void misspeltMapKeySuggestsComponentName() {
    String body =
        """
        record Basket(Map<String, Integer> byOwner) {}
        record BasketDto(Map<String, Integer> byOwner) {}
        @GenerateMapping
        interface BasketMapping extends MappingSpec<Basket, BasketDto> {
          @MapKey("%s")
          default ValidatedPrism<String, String> byOwnerKey() {
            return ValidatedPrism.of(Validated::validNel, s -> s);
          }
        }
        """;
    Compilation refused = compile(body.formatted("byOwnr"));
    assertThat(refused).failed();
    assertThat(refused).hadErrorCount(1);
    assertThat(refused).hadErrorContaining("@MapKey(\"byOwnr\") names no component of Basket");
    Assertions.assertThat(refused.errors().getFirst().getMessage(null))
        .contains("Did you mean 'byOwner'?")
        .doesNotContain("byOwner()");

    compileFollowed(body.formatted("byOwner"));
  }

  @Nested
  @DisplayName("a whole-component leaf beside a @MapKey leaf")
  class ShadowedKeyLeaf {

    @Test
    @DisplayName("is refused on either tier, offering only what works once followed")
    void refused() {
      Compilation compilation =
          compile(
              """
              record Ids(Map<Locale, UUID> ids, Map<Locale, String> notes) {}
              record IdsDto(Map<String, String> ids, Map<String, String> notes) {}
              @GenerateMapping
              interface IdsMapping extends MappingSpec<Ids, IdsDto> {
                @MapKey("notes")
                default ValidatedPrism<String, Locale> notesKey() { return StandardCodecs.locale(); }
                @MapKey("ids")
                default ValidatedPrism<String, Locale> idsKey() { return StandardCodecs.locale(); }
                default ValidatedPrism<Map<String, String>, Map<Locale, UUID>> ids() {
                  throw new UnsupportedOperationException();
                }
              }

              record Notes(Map<Locale, String> notes) {}
              record NotesDto(Map<String, String> notes) {}
              @GenerateMapping
              interface NotesMapping extends MappingSpec<Notes, NotesDto> {
                @MapKey("notes")
                default ValidatedPrism<String, Locale> notesKey() { return StandardCodecs.locale(); }
                default ValidatedPrism<Map<String, String>, Map<Locale, String>> notes() {
                  throw new UnsupportedOperationException();
                }
              }

              record Encoded(Map<Locale, String> tags) {}
              record EncodedDto(String tags) {}
              @GenerateMapping
              interface EncodedMapping extends MappingSpec<Encoded, EncodedDto> {
                @MapKey("tags")
                default ValidatedPrism<String, Locale> tagsKey() { return StandardCodecs.locale(); }
                default ValidatedPrism<String, Map<Locale, String>> tags() {
                  throw new UnsupportedOperationException();
                }
              }

              record Counted(Map<Locale, String> counts) {}
              record CountedDto(Map<String, String> counts) {}
              @GenerateMapping
              interface CountedMapping extends MappingSpec<Counted, CountedDto> {
                @MapKey("counts")
                default ValidatedPrism<Integer, Locale> countsKey() {
                  throw new UnsupportedOperationException();
                }
                default ValidatedPrism<Map<String, String>, Map<Locale, String>> counts() {
                  throw new UnsupportedOperationException();
                }
              }

              interface WholeIds {
                default ValidatedPrism<Map<String, String>, Map<Locale, UUID>> ids() {
                  throw new UnsupportedOperationException();
                }
              }
              record Shared(Map<Locale, UUID> ids) {}
              record SharedDto(Map<String, String> ids) {}
              @GenerateMapping
              interface SharedMapping extends MappingSpec<Shared, SharedDto>, WholeIds {
                @MapKey("ids")
                default ValidatedPrism<String, Locale> idsKey() { return StandardCodecs.locale(); }
              }

              record Boxed(Optional<Map<Locale, UUID>> ids) {}
              class BoxedBean {
                private Map<String, String> ids;
                public Map<String, String> getIds() { return ids; }
                public void setIds(Map<String, String> ids) { this.ids = ids; }
              }
              @GenerateMapping
              interface BoxedMapping extends MappingSpec<Boxed, BoxedBean> {
                @MapKey("ids")
                default ValidatedPrism<String, Locale> idsKey() { return StandardCodecs.locale(); }
                default ValidatedPrism<Map<String, String>, Optional<Map<Locale, UUID>>> ids() {
                  throw new UnsupportedOperationException();
                }
              }

              record Bridged(Optional<Map<Locale, UUID>> ids) {}
              record BridgedDto(Map<String, String> ids) {}
              @GenerateMapping
              interface BridgedMapping extends MappingSpec<Bridged, BridgedDto> {
                @MapKey("ids")
                default ValidatedPrism<String, Locale> idsKey() { return StandardCodecs.locale(); }
                @OptionalBridge
                default ValidatedPrism<Map<String, String>, Map<Locale, UUID>> ids() {
                  throw new UnsupportedOperationException();
                }
              }

              record Labelled(Optional<Map<Locale, String>> labels) {}
              record LabelledDto(Map<String, String> labels) {}
              @GenerateMapping
              interface LabelledMapping extends MappingSpec<Labelled, LabelledDto> {
                @MapKey("labels")
                default ValidatedPrism<String, Locale> labelsKey() { return StandardCodecs.locale(); }
                @OptionalBridge
                default ValidatedPrism<Map<String, String>, Map<Locale, String>> labels() {
                  throw new UnsupportedOperationException();
                }
              }

              record Tags(Map<Locale, String> tags) {}
              class TagsPatch {
                private Map<String, String> tags;
                public Map<String, String> getTags() { return tags; }
                public void setTags(Map<String, String> tags) { this.tags = tags; }
              }
              @GenerateMapping
              interface TagsUpdate extends UpdateSpec<Tags, TagsPatch> {
                @MapKey("tags")
                default ValidatedPrism<String, Locale> tagsKey() { return StandardCodecs.locale(); }
                default ValidatedPrism<Map<String, String>, Map<Locale, String>> tags() {
                  throw new UnsupportedOperationException();
                }
              }
              """);
      assertThat(compilation).failed();
      assertThat(compilation)
          .hadErrorContaining(
              "@MapKey(\"ids\") leaf 'idsKey()' never runs: 'ids()' is a leaf over the whole"
                  + " component 'ids'. A whole-component leaf is tried before a Map's key and value"
                  + " leaves.");
      assertThat(compilation)
          .hadErrorContaining(
              "Replace 'ids()' with the value leaf 'default ValidatedPrism<java.lang.String,"
                  + " java.util.UUID> ids()', which converts the values while 'idsKey()' converts"
                  + " the keys, or remove 'idsKey()' to keep converting 'ids' whole.");
      assertThat(compilation)
          .hadErrorContaining(
              "Remove 'notes()', so the keys convert through 'notesKey()' and the values copy, or"
                  + " remove 'notesKey()' to keep converting 'notes' whole.");
      // a wire that is no Map, and a key leaf over another wire key, leave the key leaf nothing
      // to convert, so only removing it is offered
      assertThat(compilation)
          .hadErrorContaining("Remove 'tagsKey()' to keep converting 'tags' whole.");
      assertThat(compilation)
          .hadErrorContaining("Remove 'countsKey()' to keep converting 'counts' whole.");
      // an inherited whole leaf cannot be replaced on this spec
      assertThat(compilation)
          .hadErrorContaining(
              "'ids()' (inherited from 'WholeIds') is a leaf over the whole component 'ids'.");
      assertThat(compilation)
          .hadErrorContaining("Remove 'idsKey()' to keep converting 'ids' whole.");
      // on a bean the whole Optional gives way to the bridge, and on a record the leaf keeps the
      // annotation the bridge needs there
      assertThat(compilation)
          .hadErrorContaining(
              "Replace 'ids()' with the value leaf '@OptionalBridge default"
                  + " ValidatedPrism<java.lang.String, java.util.UUID> ids()'");
      assertThat(compilation)
          .hadErrorContaining(
              "Replace 'labels()' with the marker '@OptionalBridge"
                  + " java.util.Optional<java.util.Map<java.util.Locale, java.lang.String>>"
                  + " labels();', so the keys convert through 'labelsKey()' and the values copy");
      assertThat(compilation)
          .hadErrorContaining(
              "Remove 'tags()', so the keys convert through 'tagsKey()' and the values copy");
      Assertions.assertThat(compilation.errors()).hasSize(9);
    }

    @Test
    @DisplayName("each line it offers compiles, and the value leaf leaves the keys validated")
    void followed() throws ReflectiveOperationException {
      RuntimeCompilationHelper.CompiledResult result =
          compileFollowed(
              """
              record Ids(Map<Locale, UUID> ids, Map<Locale, String> notes) {}
              record IdsDto(Map<String, String> ids, Map<String, String> notes) {}
              @GenerateMapping
              interface IdsMapping extends MappingSpec<Ids, IdsDto> {
                @MapKey("notes")
                default ValidatedPrism<String, Locale> notesKey() { return StandardCodecs.locale(); }
                @MapKey("ids")
                default ValidatedPrism<String, Locale> idsKey() { return StandardCodecs.locale(); }
                default ValidatedPrism<java.lang.String, java.util.UUID> ids() {
                  return StandardCodecs.uuid();
                }
              }

              record Notes(Map<Locale, String> notes) {}
              record NotesDto(Map<String, String> notes) {}
              @GenerateMapping
              interface NotesMapping extends MappingSpec<Notes, NotesDto> {
                @MapKey("notes")
                default ValidatedPrism<String, Locale> notesKey() { return StandardCodecs.locale(); }
              }

              record Encoded(Map<Locale, String> tags) {}
              record EncodedDto(String tags) {}
              @GenerateMapping
              interface EncodedMapping extends MappingSpec<Encoded, EncodedDto> {
                default ValidatedPrism<String, Map<Locale, String>> tags() {
                  return ValidatedPrism.of(raw -> Validated.validNel(Map.of()), tags -> "");
                }
              }

              record Counted(Map<Locale, String> counts) {}
              record CountedDto(Map<String, String> counts) {}
              @GenerateMapping
              interface CountedMapping extends MappingSpec<Counted, CountedDto> {
                default ValidatedPrism<Map<String, String>, Map<Locale, String>> counts() {
                  return ValidatedPrism.of(raw -> Validated.validNel(Map.of()), counts -> Map.of());
                }
              }

              interface WholeIds {
                default ValidatedPrism<Map<String, String>, Map<Locale, UUID>> ids() {
                  return ValidatedPrism.of(raw -> Validated.validNel(Map.of()), ids -> Map.of());
                }
              }
              record Shared(Map<Locale, UUID> ids) {}
              record SharedDto(Map<String, String> ids) {}
              @GenerateMapping
              interface SharedMapping extends MappingSpec<Shared, SharedDto>, WholeIds {}

              record Boxed(Optional<Map<Locale, UUID>> ids) {}
              class BoxedBean {
                private Map<String, String> ids;
                public Map<String, String> getIds() { return ids; }
                public void setIds(Map<String, String> ids) { this.ids = ids; }
              }
              @GenerateMapping
              interface BoxedMapping extends MappingSpec<Boxed, BoxedBean> {
                @MapKey("ids")
                default ValidatedPrism<String, Locale> idsKey() { return StandardCodecs.locale(); }
                default ValidatedPrism<java.lang.String, java.util.UUID> ids() {
                  return StandardCodecs.uuid();
                }
              }

              record Bridged(Optional<Map<Locale, UUID>> ids) {}
              record BridgedDto(Map<String, String> ids) {}
              @GenerateMapping
              interface BridgedMapping extends MappingSpec<Bridged, BridgedDto> {
                @MapKey("ids")
                default ValidatedPrism<String, Locale> idsKey() { return StandardCodecs.locale(); }
                @OptionalBridge
                default ValidatedPrism<java.lang.String, java.util.UUID> ids() {
                  return StandardCodecs.uuid();
                }
              }

              record Labelled(Optional<Map<Locale, String>> labels) {}
              record LabelledDto(Map<String, String> labels) {}
              @GenerateMapping
              interface LabelledMapping extends MappingSpec<Labelled, LabelledDto> {
                @MapKey("labels")
                default ValidatedPrism<String, Locale> labelsKey() { return StandardCodecs.locale(); }
                @OptionalBridge
                java.util.Optional<java.util.Map<java.util.Locale, java.lang.String>> labels();
              }

              record Tags(Map<Locale, String> tags) {}
              class TagsPatch {
                private Map<String, String> tags;
                public Map<String, String> getTags() { return tags; }
                public void setTags(Map<String, String> tags) { this.tags = tags; }
              }
              @GenerateMapping
              interface TagsUpdate extends UpdateSpec<Tags, TagsPatch> {
                @MapKey("tags")
                default ValidatedPrism<String, Locale> tagsKey() { return StandardCodecs.locale(); }
              }

              // An inherited key leaf is shared vocabulary: a spec mapping the component whole
              // leaves it inert rather than refused.
              interface LocaleKeys {
                @MapKey("ids")
                default ValidatedPrism<String, Locale> idsKey() { return StandardCodecs.locale(); }
              }
              @GenerateMapping
              interface WholeIdsMapping extends MappingSpec<Shared, SharedDto>, LocaleKeys {
                default ValidatedPrism<Map<String, String>, Map<Locale, UUID>> ids() {
                  return ValidatedPrism.of(raw -> Validated.validNel(Map.of()), ids -> Map.of());
                }
              }

              final class Probe {
                static Object ids() {
                  return IdsMappingImpl.INSTANCE.parse(
                      new IdsDto(
                          Map.of("not a locale!", "0f8fad5b-d9cb-469f-a165-70867728950e"),
                          Map.of()));
                }

                static Object bridged() {
                  return BridgedMappingImpl.INSTANCE.parse(new BridgedDto(Map.of("en", "nope")));
                }
              }
              """);
      assertThatValidated(probe(result, "ids"))
          .hasFieldErrors("ids.not a locale!: " + LOCALE_ERROR);
      assertThatValidated(probe(result, "bridged")).hasFieldErrors("ids.en: " + UUID_ERROR);
    }
  }

  @Nested
  @DisplayName("an element leaf or spec on a container that cannot lift")
  class ContainerThatCannotLift {

    private static final String RULE =
        "Element lifting, through a leaf or a spec, reaches one level into a component both sides"
            + " declare as the same container, named exactly: List, Set, Optional, an array of a"
            + " reference type, or a Map, whose values lift, each over an element type named rather"
            + " than a wildcard.";

    @Test
    @DisplayName("names the lifting rule and the declaration that would lift")
    void refused() {
      Compilation compilation =
          compile(
              """
              record Tagged(SortedSet<UUID> ids) {}
              record TaggedDto(SortedSet<String> ids) {}
              @GenerateMapping
              interface TaggedMapping extends MappingSpec<Tagged, TaggedDto> {
                default ValidatedPrism<String, UUID> ids() { return StandardCodecs.uuid(); }
              }

              record Customer(String name) {}
              record CustomerDto(String name) {}
              @GenerateMapping
              interface CustomerMapping extends MappingSpec<Customer, CustomerDto> {}
              record Order(ArrayList<Customer> customers) {}
              record OrderDto(ArrayList<CustomerDto> customers) {}
              @GenerateMapping
              interface OrderMapping extends MappingSpec<Order, OrderDto> {}

              record Names(List<? extends CharSequence> names) {}
              record NamesDto(ArrayList<CharSequence> names) {}
              @GenerateMapping
              interface NamesMapping extends MappingSpec<Names, NamesDto> {}

              record Maybe(Optional<List<UUID>> ids) {}
              record MaybeDto(Optional<List<String>> ids) {}
              @GenerateMapping
              interface MaybeMapping extends MappingSpec<Maybe, MaybeDto> {
                default ValidatedPrism<String, UUID> ids() { return StandardCodecs.uuid(); }
              }

              record Pool(Collection<UUID> ids) {}
              record PoolDto(Collection<String> ids) {}
              @GenerateMapping
              interface PoolMapping extends MappingSpec<Pool, PoolDto> {}

              record Batch(ArrayList<UUID> ids) {}
              record BatchDto(ArrayList<String> ids) {}
              @GenerateMapping
              interface BatchMapping extends MappingSpec<Batch, BatchDto> {}

              record Loose(List<?> ids) {}
              record LooseDto(ArrayList<String> ids) {}
              @GenerateMapping
              interface LooseMapping extends MappingSpec<Loose, LooseDto> {}

              record Pack<T>(ArrayList<T> ids) {}
              record PackDto<T>(ArrayList<T> ids) {}
              @GenerateMapping
              interface PackMapping extends MappingSpec<Pack<UUID>, PackDto<String>> {
                default ValidatedPrism<String, UUID> ids() { return StandardCodecs.uuid(); }
              }

              record Wrap<T>(T value) {}
              record WrapDto<TD>(TD value) {}
              @GenerateMapping
              interface WrapMapping<T, TD> extends MappingSpec<Wrap<T>, WrapDto<TD>> {
                ValidatedPrism<TD, T> value();
              }
              record Crate(ArrayList<Wrap<UUID>> items) {}
              record CrateDto(ArrayList<WrapDto<String>> items) {}
              @GenerateMapping
              interface CrateMapping extends MappingSpec<Crate, CrateDto> {}

              record Stamped(SortedSet<UUID> ids) {}
              class StampedPatch {
                private SortedSet<String> ids;
                public SortedSet<String> getIds() { return ids; }
                public void setIds(SortedSet<String> ids) { this.ids = ids; }
              }
              @GenerateMapping
              interface StampedUpdate extends UpdateSpec<Stamped, StampedPatch> {
                default ValidatedPrism<String, UUID> ids() { return StandardCodecs.uuid(); }
              }
              """);
      assertThat(compilation).failed();
      assertThat(compilation).hadErrorContaining(RULE);
      // the near miss spells the leaves that would do, and the fix replaces it
      assertThat(compilation)
          .hadErrorContaining(
              "returning exactly ValidatedPrism<java.util.SortedSet<java.lang.String>,"
                  + " java.util.SortedSet<java.util.UUID>> (wire first, domain second).");
      assertThat(compilation)
          .hadErrorContaining(
              "Replace 'ids()' with 'default ValidatedPrism<java.util.SortedSet<java.lang.String>,"
                  + " java.util.SortedSet<java.util.UUID>> ids()', or declare the component as"
                  + " java.util.Set<java.util.UUID> on 'Tagged' and as java.util.Set<java.lang.String>"
                  + " on 'TaggedDto', which then lifts through the leaf 'ids()'.");
      assertThat(compilation)
          .hadErrorContaining(
              "or declare the component as java.util.List<com.example.Customer> on 'Order' and as"
                  + " java.util.List<com.example.CustomerDto> on 'OrderDto', which then lifts"
                  + " through 'CustomerMapping'.");
      assertThat(compilation)
          .hadErrorContaining(
              "or declare the component as java.util.List<java.lang.CharSequence> on 'Names' and"
                  + " as java.util.List<java.lang.CharSequence> on 'NamesDto', which then copies.");
      // a container one level deeper names the elements the leaf would lift over
      assertThat(compilation)
          .hadErrorContaining(
              "or ValidatedPrism<java.util.List<java.lang.String>, java.util.List<java.util.UUID>>"
                  + " over the element types.");
      assertThat(compilation)
          .hadErrorContaining(
              "Replace 'ids()' with 'default ValidatedPrism<java.util.List<java.lang.String>,"
                  + " java.util.List<java.util.UUID>> ids()', a leaf over the element types.");
      // no declaration is offered where nothing would then map the elements: a Collection, no
      // source, a wildcard with no bound, a generic record, or an element-mapped spec whose own
      // leaf has no source
      for (String member : new String[] {"'PoolDto.ids'", "'BatchDto.ids'", "'LooseDto.ids'"}) {
        Assertions.assertThat(compilation.errors())
            .filteredOn(error -> error.getMessage(null).contains(member))
            .singleElement()
            .satisfies(
                error -> Assertions.assertThat(error.getMessage(null)).contains(RULE),
                error ->
                    Assertions.assertThat(error.getMessage(null)).doesNotContain("which then"));
      }
      for (String member : new String[] {"'PackDto.ids'", "'CrateDto.items'"}) {
        Assertions.assertThat(compilation.errors())
            .filteredOn(error -> error.getMessage(null).contains(member))
            .singleElement()
            .satisfies(
                error ->
                    Assertions.assertThat(error.getMessage(null)).doesNotContain("which then"));
      }
      // the sparse tier replaces the near miss too
      assertThat(compilation)
          .hadErrorContaining(
              "Replace 'ids()' with a leaf 'default"
                  + " ValidatedPrism<java.util.SortedSet<java.lang.String>,"
                  + " java.util.SortedSet<java.util.UUID>> ids()', or align the types.");
      Assertions.assertThat(compilation.errors()).hasSize(10);
    }

    @Test
    @DisplayName("the declarations and leaves it offers lift, copy and convert")
    void followed() throws ReflectiveOperationException {
      RuntimeCompilationHelper.CompiledResult result =
          compileFollowed(
              """
              record Tagged(java.util.Set<java.util.UUID> ids) {}
              record TaggedDto(java.util.Set<java.lang.String> ids) {}
              @GenerateMapping
              interface TaggedMapping extends MappingSpec<Tagged, TaggedDto> {
                default ValidatedPrism<String, UUID> ids() { return StandardCodecs.uuid(); }
              }

              record Customer(String name) {}
              record CustomerDto(String name) {}
              @GenerateMapping
              interface CustomerMapping extends MappingSpec<Customer, CustomerDto> {}
              record Order(java.util.List<com.example.Customer> customers) {}
              record OrderDto(java.util.List<com.example.CustomerDto> customers) {}
              @GenerateMapping
              interface OrderMapping extends MappingSpec<Order, OrderDto> {}

              record Names(java.util.List<java.lang.CharSequence> names) {}
              record NamesDto(java.util.List<java.lang.CharSequence> names) {}
              @GenerateMapping
              interface NamesMapping extends MappingSpec<Names, NamesDto> {}

              record Maybe(Optional<List<UUID>> ids) {}
              record MaybeDto(Optional<List<String>> ids) {}
              @GenerateMapping
              interface MaybeMapping extends MappingSpec<Maybe, MaybeDto> {
                default ValidatedPrism<java.util.List<java.lang.String>, java.util.List<java.util.UUID>>
                    ids() {
                  return ValidatedPrism.of(
                      raw -> Validated.validNel(raw.stream().map(UUID::fromString).toList()),
                      ids -> ids.stream().map(UUID::toString).toList());
                }
              }

              record Stamped(SortedSet<UUID> ids) {}
              class StampedPatch {
                private SortedSet<String> ids;
                public SortedSet<String> getIds() { return ids; }
                public void setIds(SortedSet<String> ids) { this.ids = ids; }
              }
              @GenerateMapping
              interface StampedUpdate extends UpdateSpec<Stamped, StampedPatch> {
                default ValidatedPrism<java.util.SortedSet<java.lang.String>,
                        java.util.SortedSet<java.util.UUID>>
                    ids() {
                  return ValidatedPrism.of(
                      raw -> Validated.validNel(new TreeSet<>(raw.stream().map(UUID::fromString).toList())),
                      ids -> new TreeSet<>(ids.stream().map(UUID::toString).toList()));
                }
              }

              final class Probe {
                static Object tagged() {
                  return TaggedMappingImpl.INSTANCE.parse(new TaggedDto(Set.of("nope")));
                }

                static Object order() {
                  return OrderMappingImpl.INSTANCE.parse(
                      new OrderDto(List.of(new CustomerDto("Ada"))));
                }
              }
              """);
      assertThatValidated(probe(result, "tagged")).hasFieldErrors("ids.nope: " + UUID_ERROR);
      assertThatValidated(probe(result, "order"))
          .hasValueSatisfying(
              order -> order.toString().equals("Order[customers=[Customer[name=Ada]]]"),
              "the lifted order");
    }
  }

  @Nested
  @DisplayName("a primitive component")
  class PrimitiveComponent {

    @Test
    @DisplayName("is never offered a leaf over a primitive")
    void refused() {
      Compilation compilation =
          compile(
              """
              record Age(Integer years) {}
              record AgeDto(int years) {}
              @GenerateMapping
              interface AgeMapping extends MappingSpec<Age, AgeDto> {}

              record Span(long days) {}
              record SpanDto(int days) {}
              @GenerateMapping
              interface SpanMapping extends MappingSpec<Span, SpanDto> {}

              record Wide(long days) {}
              record WideDto(Integer days) {}
              @GenerateMapping
              interface WideMapping extends MappingSpec<Wide, WideDto> {
                default ValidatedPrism<Integer, Long> days() {
                  return ValidatedPrism.of(i -> Validated.validNel(i.longValue()), Long::intValue);
                }
              }

              record Stock(Optional<Integer> count) {}
              record StockDto(int count) {}
              @GenerateMapping
              interface StockMapping extends MappingSpec<Stock, StockDto> {}

              record Tally(int count) {}
              class TallyPatch {
                private String count;
                public String getCount() { return count; }
                public void setCount(String count) { this.count = count; }
              }
              @GenerateMapping
              interface TallyUpdate extends UpdateSpec<Tally, TallyPatch> {
                default ValidatedPrism<String, Integer> count() {
                  return StandardCodecs.intFromString();
                }
              }
              """);
      assertThat(compilation).failed();
      assertThat(compilation)
          .hadErrorContaining(
              "A ValidatedPrism names reference types only, so no leaf converts a primitive"
                  + " component.");
      assertThat(compilation)
          .hadErrorContaining(
              "Declare 'AgeDto.years' and 'Age.years' both int, or both java.lang.Integer, so that"
                  + " they copy.");
      assertThat(compilation)
          .hadErrorContaining(
              "Align the component types, or declare the record component 'SpanDto.days' as"
                  + " java.lang.Integer and 'Span.days' as java.lang.Long, and add 'default"
                  + " ValidatedPrism<java.lang.Integer, java.lang.Long> days()' to the spec.");
      // the near miss is the leaf the wrappers need, so declaring them is all that is left
      assertThat(compilation)
          .hadErrorContaining(
              "A default method 'days()' exists but returns"
                  + " 'org.higherkindedj.optics.validated.ValidatedPrism<java.lang.Integer,"
                  + " java.lang.Long>'. A ValidatedPrism names reference types only");
      assertThat(compilation)
          .hadErrorContaining(
              "Align the component types, or declare 'Wide.days' as java.lang.Long, which the leaf"
                  + " 'days()' then converts.");
      assertThat(compilation)
          .hadErrorContaining(
              "Align the component types, or declare the record component 'StockDto.count' as"
                  + " java.lang.Integer, which can hold the null an empty Optional bridges to, and"
                  + " add '@OptionalBridge java.util.Optional<java.lang.Integer> count();' to the"
                  + " spec, so an absent value reads as a null wire component and back.");
      // on the sparse tier the property's wrapper writes straight in
      assertThat(compilation)
          .hadErrorContaining(
              "Declare 'count' on 'TallyPatch' as java.lang.Integer, which a sparse update writes"
                  + " straight into the int component, or declare 'Tally.count' as"
                  + " java.lang.Integer, which the leaf 'count()' then converts.");
      Assertions.assertThat(compilation.errors().toString())
          .doesNotContain("ValidatedPrism<int")
          .doesNotContain(", long>")
          .doesNotContain(", int>");
    }

    @Test
    @DisplayName("the types and leaves it offers map the pair")
    void followed() throws ReflectiveOperationException {
      RuntimeCompilationHelper.CompiledResult result =
          compileFollowed(
              """
              record Age(int years) {}
              record AgeDto(int years) {}
              @GenerateMapping
              interface AgeMapping extends MappingSpec<Age, AgeDto> {}

              record Span(java.lang.Long days) {}
              record SpanDto(java.lang.Integer days) {}
              @GenerateMapping
              interface SpanMapping extends MappingSpec<Span, SpanDto> {
                default ValidatedPrism<java.lang.Integer, java.lang.Long> days() {
                  return ValidatedPrism.of(i -> Validated.validNel(i.longValue()), Long::intValue);
                }
              }

              record Wide(java.lang.Long days) {}
              record WideDto(Integer days) {}
              @GenerateMapping
              interface WideMapping extends MappingSpec<Wide, WideDto> {
                default ValidatedPrism<Integer, Long> days() {
                  return ValidatedPrism.of(i -> Validated.validNel(i.longValue()), Long::intValue);
                }
              }

              record Stock(Optional<Integer> count) {}
              record StockDto(java.lang.Integer count) {}
              @GenerateMapping
              interface StockMapping extends MappingSpec<Stock, StockDto> {
                @OptionalBridge java.util.Optional<java.lang.Integer> count();
              }

              record Tally(java.lang.Integer count) {}
              class TallyPatch {
                private String count;
                public String getCount() { return count; }
                public void setCount(String count) { this.count = count; }
              }
              @GenerateMapping
              interface TallyUpdate extends UpdateSpec<Tally, TallyPatch> {
                default ValidatedPrism<String, Integer> count() {
                  return StandardCodecs.intFromString();
                }
              }

              final class Probe {
                static Object span() {
                  return SpanMappingImpl.INSTANCE.parse(new SpanDto(7));
                }

                static Object stock() {
                  return StockMappingImpl.INSTANCE.parse(new StockDto(null));
                }
              }
              """);
      assertThatValidated(probe(result, "span"))
          .hasValueSatisfying(span -> span.toString().equals("Span[days=7]"), "the widened span");
      assertThatValidated(probe(result, "stock"))
          .hasValueSatisfying(
              stock -> stock.toString().equals("Stock[count=Optional.empty]"), "an absent count");
    }
  }

  @Nested
  @DisplayName("a JsonNullable PATCH property")
  class JsonNullableProperty {

    private static final String REFUSED =
        """
        import org.openapitools.jackson.nullable.JsonNullable;

        record EmailAddress(String value) {}

        record Mail(EmailAddress email) {}
        class MailPatch {
          private JsonNullable<String> email = JsonNullable.undefined();
          public JsonNullable<String> getEmail() { return email; }
          public void setEmail(JsonNullable<String> email) { this.email = email; }
        }
        @GenerateMapping
        interface MailUpdate extends UpdateSpec<Mail, MailPatch> {}

        record MaybeMail(Optional<EmailAddress> email) {}
        @GenerateMapping
        interface MaybeMailUpdate extends UpdateSpec<MaybeMail, MailPatch> {}

        record Tally(int count) {}
        class TallyPatch {
          private JsonNullable<String> count = JsonNullable.undefined();
          public JsonNullable<String> getCount() { return count; }
          public void setCount(JsonNullable<String> count) { this.count = count; }
        }
        @GenerateMapping
        interface TallyUpdate extends UpdateSpec<Tally, TallyPatch> {}

        record Coded(String code) {}
        @SuppressWarnings("rawtypes")
        class CodedPatch {
          private JsonNullable code = JsonNullable.undefined();
          public JsonNullable getCode() { return code; }
          public void setCode(JsonNullable code) { this.code = code; }
        }
        @GenerateMapping
        interface CodedUpdate extends UpdateSpec<Coded, CodedPatch> {}
        """;

    @Test
    @DisplayName("is offered a leaf over the type it holds, or a holder naming one")
    void refused() {
      Compilation compilation =
          javac()
              .withProcessors(new MappingProcessor())
              .compile(JsonNullableStub.SOURCE, source(REFUSED));
      assertThat(compilation).failed();
      Assertions.assertThat(compilation.errors()).hasSize(4);
      assertThat(compilation)
          .hadErrorContaining(
              "Declare a leaf 'default ValidatedPrism<java.lang.String, com.example.EmailAddress>"
                  + " email()', or align the types.");
      assertThat(compilation)
          .hadErrorContaining(
              "Declare 'count' on 'TallyPatch' as"
                  + " org.openapitools.jackson.nullable.JsonNullable<java.lang.Integer>, which a"
                  + " sparse update writes straight into the int component, or declare"
                  + " 'Tally.count' as java.lang.Integer and add a leaf 'default"
                  + " ValidatedPrism<java.lang.String, java.lang.Integer> count()'.");
      assertThat(compilation)
          .hadErrorContaining(
              "Declare 'code' on 'CodedPatch' as"
                  + " org.openapitools.jackson.nullable.JsonNullable<java.lang.String>, holding what"
                  + " Coded.code takes.");
    }

    @Test
    @DisplayName("each line it offers maps the pair, a sent null clearing only an Optional")
    void followed() throws ReflectiveOperationException {
      Compilation compilation =
          javac()
              .withProcessors(new MappingProcessor())
              .withOptions("-Xlint:all,-processing,-auxiliaryclass", "-Werror")
              .compile(
                  JsonNullableStub.SOURCE,
                  source(
                      """
                      import org.openapitools.jackson.nullable.JsonNullable;

                      record EmailAddress(String value) {}

                      final class EmailCodec {
                        static final ValidatedPrism<String, EmailAddress> EMAIL =
                            ValidatedPrism.of(
                                raw ->
                                    raw.contains("@")
                                        ? Validated.validNel(new EmailAddress(raw))
                                        : Validated.invalidNel(FieldError.of("not an email address")),
                                EmailAddress::value);

                        private EmailCodec() {}
                      }

                      record Mail(EmailAddress email) {}
                      class MailPatch {
                        private JsonNullable<String> email = JsonNullable.undefined();
                        public JsonNullable<String> getEmail() { return email; }
                        public void setEmail(JsonNullable<String> email) { this.email = email; }
                      }
                      @GenerateMapping
                      interface MailUpdate extends UpdateSpec<Mail, MailPatch> {
                        default ValidatedPrism<java.lang.String, com.example.EmailAddress> email() {
                          return EmailCodec.EMAIL;
                        }
                      }

                      record MaybeMail(Optional<EmailAddress> email) {}
                      @GenerateMapping
                      interface MaybeMailUpdate extends UpdateSpec<MaybeMail, MailPatch> {
                        default ValidatedPrism<java.lang.String, com.example.EmailAddress> email() {
                          return EmailCodec.EMAIL;
                        }
                      }

                      record Tally(int count) {}
                      class TallyPatch {
                        private org.openapitools.jackson.nullable.JsonNullable<java.lang.Integer>
                            count = JsonNullable.undefined();
                        public JsonNullable<Integer> getCount() { return count; }
                        public void setCount(JsonNullable<Integer> count) { this.count = count; }
                      }
                      @GenerateMapping
                      interface TallyUpdate extends UpdateSpec<Tally, TallyPatch> {}

                      record Stock(java.lang.Integer count) {}
                      class StockPatch {
                        private JsonNullable<String> count = JsonNullable.undefined();
                        public JsonNullable<String> getCount() { return count; }
                        public void setCount(JsonNullable<String> count) { this.count = count; }
                      }
                      @GenerateMapping
                      interface StockUpdate extends UpdateSpec<Stock, StockPatch> {
                        default ValidatedPrism<java.lang.String, java.lang.Integer> count() {
                          return StandardCodecs.intFromString();
                        }
                      }

                      record Coded(String code) {}
                      class CodedPatch {
                        private org.openapitools.jackson.nullable.JsonNullable<java.lang.String>
                            code = JsonNullable.undefined();
                        public JsonNullable<String> getCode() { return code; }
                        public void setCode(JsonNullable<String> code) { this.code = code; }
                      }
                      @GenerateMapping
                      interface CodedUpdate extends UpdateSpec<Coded, CodedPatch> {}

                      final class Probe {
                        static Object mail() {
                          MailPatch patch = new MailPatch();
                          patch.setEmail(JsonNullable.of("ada@example.org"));
                          return MailUpdateImpl.INSTANCE
                              .updateFrom(patch)
                              .apply(new Mail(new EmailAddress("old@example.org")));
                        }

                        static Object maybeMail() {
                          MailPatch patch = new MailPatch();
                          patch.setEmail(JsonNullable.of(null));
                          return MaybeMailUpdateImpl.INSTANCE
                              .updateFrom(patch)
                              .apply(new MaybeMail(Optional.of(new EmailAddress("old@example.org"))));
                        }

                        static Object tally() {
                          TallyPatch patch = new TallyPatch();
                          patch.setCount(JsonNullable.of(null));
                          return TallyUpdateImpl.INSTANCE.updateFrom(patch).apply(new Tally(1));
                        }

                        static Object stock() {
                          StockPatch patch = new StockPatch();
                          patch.setCount(JsonNullable.of("7"));
                          return StockUpdateImpl.INSTANCE.updateFrom(patch).apply(new Stock(1));
                        }

                        static Object coded() {
                          CodedPatch patch = new CodedPatch();
                          patch.setCode(JsonNullable.of("c2"));
                          return CodedUpdateImpl.INSTANCE.updateFrom(patch).apply(new Coded("c1"));
                        }
                      }
                      """));
      assertThat(compilation).succeededWithoutWarnings();
      var result = new RuntimeCompilationHelper.CompiledResult(compilation);
      assertThatValidated(probe(result, "mail"))
          .hasValueSatisfying(
              mail -> mail.toString().equals("Mail[email=EmailAddress[value=ada@example.org]]"),
              "the sent address");
      assertThatValidated(probe(result, "maybeMail"))
          .hasValueSatisfying(
              mail -> mail.toString().equals("MaybeMail[email=Optional.empty]"),
              "a cleared address");
      assertThatValidated(probe(result, "tally")).hasFieldErrors("count: must not be null");
      assertThatValidated(probe(result, "stock"))
          .hasValueSatisfying(
              stock -> stock.toString().equals("Stock[count=7]"), "the parsed count");
      assertThatValidated(probe(result, "coded"))
          .hasValueSatisfying(coded -> coded.toString().equals("Coded[code=c2]"), "the sent code");
    }
  }

  @Nested
  @DisplayName("a primitive wire member the Optional bridge reaches")
  class PrimitiveBridge {

    @Test
    @DisplayName("says it can never hold the bridge's null, and offers only what can be followed")
    void refused() {
      Compilation compilation =
          compile(
              """
              class PersonBean {
                private int age;
                public int getAge() { return age; }
                public void setAge(int age) { this.age = age; }
              }
              record Person(Optional<Integer> age) {}
              @GenerateMapping
              interface PersonMapping extends MappingSpec<Person, PersonBean> {}

              record Wide(Optional<Long> age) {}
              @GenerateMapping
              interface WideMapping extends MappingSpec<Wide, PersonBean> {}

              @GenerateMapping
              interface WideLeafMapping extends MappingSpec<Wide, PersonBean> {
                default ValidatedPrism<Integer, Long> age() {
                  return ValidatedPrism.of(i -> Validated.validNel(i.longValue()), Long::intValue);
                }
              }

              @GenerateMapping
              interface MarkedMapping extends MappingSpec<Person, PersonBean> {
                @OptionalBridge Optional<Integer> age();
              }

              @GenerateMapping
              interface MarkedWideMapping extends MappingSpec<Wide, PersonBean> {
                @OptionalBridge Optional<Long> age();
              }

              record AgeDto(int age) {}
              @GenerateMapping
              interface MarkedRecordMapping extends MappingSpec<Person, AgeDto> {
                @OptionalBridge Optional<Integer> age();
              }

              @GenerateMapping
              interface WholeOptionalMapping extends MappingSpec<Person, AgeDto> {
                @OptionalBridge
                default ValidatedPrism<Integer, Optional<Integer>> age() {
                  throw new UnsupportedOperationException();
                }
              }

              interface AgeBridge {
                @OptionalBridge Optional<Integer> age();
              }
              @GenerateMapping
              interface InheritedMarkerMapping extends MappingSpec<Person, PersonBean>, AgeBridge {}
              """);
      assertThat(compilation).failed();
      assertThat(compilation)
          .hadErrorContaining(
              "domain field 'Person.age' is java.util.Optional<java.lang.Integer>, bridged to the"
                  + " bean property 'age', which is the primitive int.");
      assertThat(compilation)
          .hadErrorContaining(
              "Declare 'age' on 'PersonBean' as java.lang.Integer, or declare 'Person.age' as"
                  + " int.");
      assertThat(compilation)
          .hadErrorContaining(
              "Declare 'age' on 'PersonBean' as java.lang.Integer and add 'default"
                  + " ValidatedPrism<java.lang.Integer, java.lang.Long> age()' to the spec.");
      assertThat(compilation)
          .hadErrorContaining(
              "Declare 'age' on 'PersonBean' as java.lang.Integer, which the leaf 'age()' then"
                  + " converts.");
      // a marker on a bean wire is redundant once the wrapper bridges without it
      assertThat(compilation)
          .hadErrorContaining(
              "Declare 'age' on 'PersonBean' as java.lang.Integer, and remove the annotation,"
                  + " which a bean wire does not need.");
      assertThat(compilation)
          .hadErrorContaining(
              "Declare 'age' on 'PersonBean' as java.lang.Integer and add 'default"
                  + " ValidatedPrism<java.lang.Integer, java.lang.Long> age()', as the component's"
                  + " only spec method, to the spec.");
      // a record wire keeps the marker it needs, and a mix-in's marker is not this spec's to drop
      assertThat(compilation).hadErrorContaining("Declare 'age' on 'AgeDto' as java.lang.Integer.");
      assertThat(compilation)
          .hadErrorContaining(
              "@OptionalBridge on 'age' (inherited from 'AgeBridge') bridges to the primitive bean"
                  + " property 'age'.");
      assertThat(compilation)
          .hadErrorContaining("Declare 'age' on 'PersonBean' as java.lang.Integer.");
      // a leaf over the whole Optional is named with the wrapper, never the primitive
      assertThat(compilation)
          .hadErrorContaining(
              "Declare the leaf as 'ValidatedPrism<java.lang.Integer, java.lang.Integer>'");
      Assertions.assertThat(compilation.errors().toString())
          .doesNotContain("nullable bean property 'age'")
          .doesNotContain("ValidatedPrism<int");
      Assertions.assertThat(compilation.errors()).hasSize(8);
    }

    @Test
    @DisplayName("the wrappers and leaves it offers bridge the pair")
    void followed() throws ReflectiveOperationException {
      RuntimeCompilationHelper.CompiledResult result =
          compileFollowed(
              """
              class PersonBean {
                private java.lang.Integer age;
                public java.lang.Integer getAge() { return age; }
                public void setAge(java.lang.Integer age) { this.age = age; }
              }
              record Person(Optional<Integer> age) {}
              @GenerateMapping
              interface PersonMapping extends MappingSpec<Person, PersonBean> {}

              class AgeBean {
                private int age;
                public int getAge() { return age; }
                public void setAge(int age) { this.age = age; }
              }
              record Plain(int age) {}
              @GenerateMapping
              interface PlainMapping extends MappingSpec<Plain, AgeBean> {}

              record Wide(Optional<Long> age) {}
              @GenerateMapping
              interface WideMapping extends MappingSpec<Wide, PersonBean> {
                default ValidatedPrism<java.lang.Integer, java.lang.Long> age() {
                  return ValidatedPrism.of(i -> Validated.validNel(i.longValue()), Long::intValue);
                }
              }

              @GenerateMapping
              interface MarkedMapping extends MappingSpec<Person, PersonBean> {}

              record AgeDto(java.lang.Integer age) {}
              @GenerateMapping
              interface MarkedRecordMapping extends MappingSpec<Person, AgeDto> {
                @OptionalBridge Optional<Integer> age();
              }

              final class Probe {
                static Object wide() {
                  PersonBean bean = WideMappingImpl.INSTANCE.build(new Wide(Optional.empty()));
                  return Validated.validNel(bean.getAge() == null ? "absent" : "present");
                }
              }
              """);
      assertThatValidated(probe(result, "wide")).hasValue("absent");
    }

    @Test
    @DisplayName("a bean's element leaf is offered bare, and replaces a marker only where one is")
    void beanLeafIsBare() {
      Compilation compilation =
          compile(
              """
              record Email(String value) {}
              class ContactBean {
                private String email;
                public String getEmail() { return email; }
                public void setEmail(String email) { this.email = email; }
              }
              record Contact(Optional<Email> email) {}
              @GenerateMapping
              interface ContactMapping extends MappingSpec<Contact, ContactBean> {}

              @GenerateMapping
              interface MarkedContactMapping extends MappingSpec<Contact, ContactBean> {
                @OptionalBridge Optional<Email> email();
              }
              """);
      assertThat(compilation).failed();
      assertThat(compilation)
          .hadErrorContaining(
              "Declare 'default ValidatedPrism<java.lang.String, com.example.Email> email()' on the"
                  + " spec, or align the element types.");
      assertThat(compilation)
          .hadErrorContaining(
              "Declare 'default ValidatedPrism<java.lang.String, com.example.Email> email()' as"
                  + " the component's only spec method, replacing any marker for it, or align the"
                  + " element types.");
      Assertions.assertThat(compilation.errors().toString())
          .doesNotContain("@OptionalBridge default");

      compileFollowed(
          """
          record Email(String value) {}
          class ContactBean {
            private String email;
            public String getEmail() { return email; }
            public void setEmail(String email) { this.email = email; }
          }
          record Contact(Optional<Email> email) {}
          @GenerateMapping
          interface ContactMapping extends MappingSpec<Contact, ContactBean> {
            default ValidatedPrism<java.lang.String, com.example.Email> email() {
              return ValidatedPrism.of(raw -> Validated.validNel(new Email(raw)), Email::value);
            }
          }
          """);
    }
  }

  @Nested
  @DisplayName("a word that starts like an accessor, named after a component")
  class WordAccessor {

    @Test
    @DisplayName("each line it offers maps the pair: the accessor's name, or an @Unmapped marker")
    void followed() throws ReflectiveOperationException {
      RuntimeCompilationHelper.CompiledResult result =
          compileFollowed(
              """
              record Trip(String away, String up) {}
              class TripModel {
                private String away;
                private String up;
                public String getAway() { return away; }
                public void setAway(String away) { this.away = away; }
                public String getUp() { return up; }
                public void setUp(String up) { this.up = up; }
              }
              @GenerateMapping
              interface TripMapping extends MappingSpec<Trip, TripModel> {}

              class HolidayModel {
                private String up;
                public String getaway() { return "a holiday"; }
                public void setaway(String plan) {}
                public String getUp() { return up; }
                public void setUp(String up) { this.up = up; }
              }
              @GenerateMapping
              interface HolidayMapping extends MappingSpec<Trip, HolidayModel> {
                @Unmapped String away();
              }

              class Probe {
                static Object trip() {
                  TripModel model = new TripModel();
                  model.setAway("Lisbon");
                  model.setUp("north");
                  return TripMappingImpl.INSTANCE.parse(model);
                }
              }
              """);
      assertThatValidated(probe(result, "trip"))
          .hasValueSatisfying(
              trip -> trip.toString().equals("Trip[away=Lisbon, up=north]"),
              "parsed through the renamed getter");
    }
  }

  @Nested
  @DisplayName("a getter with no setter, named after a component")
  class GetterWithoutSetter {

    @Test
    @DisplayName(
        "is offered @ReadOnly, and then a converting leaf in the marker's place, on the spec or"
            + " the mix-in declaring it")
    void refused() {
      Compilation compilation =
          compile(
              """
              record Pet(Long id, String name) {}
              class PetModel {
                private Long id;
                private String name;
                public Long getId() { return id; }
                public String getName() { return name; }
                public void setName(String name) { this.name = name; }
              }
              @GenerateMapping
              interface PetMapping extends MappingSpec<Pet, PetModel> {}

              record TagId(String value) {}
              record Tag(TagId id, String label) {}
              class TagModel {
                private String id;
                private String label;
                public String getId() { return id; }
                public String getLabel() { return label; }
                public void setLabel(String label) { this.label = label; }
              }
              @GenerateMapping
              interface TagMapping extends MappingSpec<Tag, TagModel> {
                @ReadOnly String id();
              }

              interface TagVocabulary {
                @ReadOnly String id();
              }
              @GenerateMapping
              interface InheritedTagMapping extends MappingSpec<Tag, TagModel>, TagVocabulary {}

              record BadgeId(String value) {}
              record Badge(BadgeId id, String label) {}
              class BadgeModel {
                private String id;
                private String label;
                public String getId() { return id; }
                public String getLabel() { return label; }
                public void setLabel(String label) { this.label = label; }
              }
              @GenerateMapping
              interface BadgeMapping extends MappingSpec<Badge, BadgeModel> {
                default ValidatedPrism<String, BadgeId> id() {
                  return ValidatedPrism.of(raw -> Validated.validNel(new BadgeId(raw)), BadgeId::value);
                }
              }

              @GenerateMapping
              interface ReadOnlyPetMapping extends MappingSpec<Pet, ReadOnlyPetModel> {
                @ReadOnly Long id();
              }
              class ReadOnlyPetModel {
                private Long id;
                private String name;
                public Long getId() { return id; }
                public String getName() { return name; }
                public void setName(String name) { this.name = name; }
              }
              record Keeper(String name, Pet pet, int visits) {}
              class KeeperModel {
                private String name;
                private ReadOnlyPetModel pet;
                public String getName() { return name; }
                public void setName(String name) { this.name = name; }
                public ReadOnlyPetModel getPet() { return pet; }
                public void setPet(ReadOnlyPetModel pet) { this.pet = pet; }
              }
              @GenerateMapping
              interface KeeperMapping extends MappingSpec<Keeper, KeeperModel> {}

              record CardId(String value) {}
              record Card(CardId id, String label) {}
              class CardModel {
                private String id;
                private String label;
                public String getId() { return id; }
                public String getLabel() { return label; }
                public void setLabel(String label) { this.label = label; }
              }
              interface CardVocabulary {
                @ReadOnly
                default ValidatedPrism<String, CardId> id() {
                  return ValidatedPrism.of(raw -> Validated.validNel(new CardId(raw)), CardId::value);
                }
              }
              @GenerateMapping
              interface CardMapping extends MappingSpec<Card, CardModel>, CardVocabulary {}
              @GenerateMapping
              interface CardPatchMapping extends UpdateSpec<Card, CardModel>, CardVocabulary {}
              """);
      assertThat(compilation).failed();
      assertThat(compilation).hadErrorCount(6);
      assertThat(compilation)
          .hadErrorContaining(
              "Or, if clients must not change 'Card.id', move 'id()' in 'CardVocabulary' onto the"
                  + " specs that use it, and declare '@Unmapped String id();' on this spec.");
      assertThat(compilation)
          .hadErrorContaining(
              "Add setId(String) to 'BadgeModel'. Or, if 'id' is read-only, annotate 'id()' with"
                  + " @ReadOnly: parse reads getId(), and build leaves 'id' unwritten. Or, if"
                  + " getId() is not meant to carry 'Badge.id', replace 'id()' with '@Unmapped"
                  + " String id();'.");
      assertThat(compilation)
          .hadErrorContaining(
              "To nest it here anyway, add 'default ValidatedPrism<com.example.ReadOnlyPetModel,"
                  + " com.example.Pet> pet() { return"
                  + " ValidatedPrism.of(ReadOnlyPetMappingImpl.INSTANCE::parse,"
                  + " ReadOnlyPetMappingImpl.INSTANCE::build); }' to the spec: this mapping's patch"
                  + " then cannot restore what the nested build leaves out.");
      assertThat(compilation)
          .hadErrorContaining(
              "Add setId(Long) to 'PetModel'. Or, if 'id' is read-only, declare '@ReadOnly Long"
                  + " id();' on the spec: parse reads getId(), and build leaves 'id' unwritten.");
      assertThat(compilation)
          .hadErrorContaining(
              "Replace 'id()' with '@ReadOnly default ValidatedPrism<java.lang.String,"
                  + " com.example.TagId> id()'.");
      assertThat(compilation)
          .hadErrorContaining(
              "Replace 'id()' in 'TagVocabulary' with '@ReadOnly default"
                  + " ValidatedPrism<java.lang.String, com.example.TagId> id()'.");
    }

    @Test
    @DisplayName("each line it offers maps the pair, reading the property and never writing it")
    void followed() throws ReflectiveOperationException {
      RuntimeCompilationHelper.CompiledResult result =
          compileFollowed(
              """
              record Pet(Long id, String name) {}
              class PetModel {
                private Long id;
                private String name;
                PetModel() {}
                PetModel(Long id) { this.id = id; }
                public Long getId() { return id; }
                public String getName() { return name; }
                public void setName(String name) { this.name = name; }
              }
              @GenerateMapping
              interface PetMapping extends MappingSpec<Pet, PetModel> {
                @ReadOnly Long id();
              }

              record TagId(String value) {}
              record Tag(TagId id, String label) {}
              class TagModel {
                private String id;
                private String label;
                TagModel() {}
                TagModel(String id) { this.id = id; }
                public String getId() { return id; }
                public String getLabel() { return label; }
                public void setLabel(String label) { this.label = label; }
              }
              @GenerateMapping
              interface TagMapping extends MappingSpec<Tag, TagModel> {
                @ReadOnly
                default ValidatedPrism<java.lang.String, com.example.TagId> id() {
                  return ValidatedPrism.of(raw -> Validated.validNel(new TagId(raw)), TagId::value);
                }
              }

              interface TagVocabulary {
                @ReadOnly
                default ValidatedPrism<java.lang.String, com.example.TagId> id() {
                  return ValidatedPrism.of(raw -> Validated.validNel(new TagId(raw)), TagId::value);
                }
              }
              @GenerateMapping
              interface InheritedTagMapping extends MappingSpec<Tag, TagModel>, TagVocabulary {}

              record BadgeId(String value) {}
              record Badge(BadgeId id, String label) {}
              class BadgeModel {
                private String id;
                private String label;
                BadgeModel() {}
                BadgeModel(String id) { this.id = id; }
                public String getId() { return id; }
                public String getLabel() { return label; }
                public void setLabel(String label) { this.label = label; }
              }
              @GenerateMapping
              interface BadgeMapping extends MappingSpec<Badge, BadgeModel> {
                @ReadOnly
                default ValidatedPrism<String, BadgeId> id() {
                  return ValidatedPrism.of(raw -> Validated.validNel(new BadgeId(raw)), BadgeId::value);
                }
              }

              record Stamp(StampId id, String label) {}
              record StampId(String value) {}
              class StampModel {
                private String id;
                private String label;
                public String getId() { return id; }
                public String getLabel() { return label; }
                public void setLabel(String label) { this.label = label; }
              }
              @GenerateMapping
              interface StampMapping extends MappingSpec<Stamp, StampModel> {
                @Unmapped String id();
              }

              @GenerateMapping
              interface ReadOnlyPetMapping extends MappingSpec<Pet, ReadOnlyPetModel> {
                @ReadOnly Long id();
              }
              class ReadOnlyPetModel {
                private Long id;
                private String name;
                ReadOnlyPetModel() {}
                ReadOnlyPetModel(Long id) { this.id = id; }
                public Long getId() { return id; }
                public String getName() { return name; }
                public void setName(String name) { this.name = name; }
              }
              record Keeper(String name, Pet pet, int visits) {}
              class KeeperModel {
                private String name;
                private ReadOnlyPetModel pet;
                public String getName() { return name; }
                public void setName(String name) { this.name = name; }
                public ReadOnlyPetModel getPet() { return pet; }
                public void setPet(ReadOnlyPetModel pet) { this.pet = pet; }
              }
              record CardId(String value) {}
              record Card(CardId id, String label) {}
              class CardModel {
                private String id;
                private String label;
                CardModel() {}
                CardModel(String id) { this.id = id; }
                public String getId() { return id; }
                public String getLabel() { return label; }
                public void setLabel(String label) { this.label = label; }
              }
              @GenerateMapping
              interface CardMapping extends MappingSpec<Card, CardModel> {
                @ReadOnly
                default ValidatedPrism<String, CardId> id() {
                  return ValidatedPrism.of(raw -> Validated.validNel(new CardId(raw)), CardId::value);
                }
              }
              @GenerateMapping
              interface CardPatchMapping extends UpdateSpec<Card, CardModel> {
                @Unmapped String id();
              }

              @GenerateMapping
              interface KeeperMapping extends MappingSpec<Keeper, KeeperModel> {
                default ValidatedPrism<com.example.ReadOnlyPetModel, com.example.Pet> pet() {
                  return ValidatedPrism.of(
                      ReadOnlyPetMappingImpl.INSTANCE::parse, ReadOnlyPetMappingImpl.INSTANCE::build);
                }
              }

              final class Probe {
                static Object pet() {
                  PetModel wire = new PetModel(7L);
                  wire.setName("Rex");
                  return PetMappingImpl.INSTANCE.parse(wire);
                }

                static Object petBuilt() {
                  return Validated.validNel(
                      PetMappingImpl.INSTANCE.build(new Pet(7L, "Rex")).getId() == null);
                }

                static Object tag() {
                  TagModel wire = new TagModel("t-1");
                  wire.setLabel("new");
                  return TagMappingImpl.INSTANCE.parse(wire).map(Tag::id);
                }

                static Object inheritedTag() {
                  TagModel wire = new TagModel("t-1");
                  wire.setLabel("new");
                  return InheritedTagMappingImpl.INSTANCE.parse(wire).map(Tag::id);
                }

                static Object badge() {
                  BadgeModel wire = new BadgeModel("b-1");
                  wire.setLabel("new");
                  return BadgeMappingImpl.INSTANCE.parse(wire).map(Badge::id);
                }

                static Object stamp() {
                  return Validated.validNel(
                      StampMappingImpl.INSTANCE.build(new Stamp(new StampId("s-1"), "x")).getLabel());
                }

                static Object card() {
                  CardModel wire = new CardModel("c-9");
                  wire.setLabel("new");
                  return CardPatchMappingImpl.INSTANCE
                      .updateFrom(wire)
                      .apply(new Card(new CardId("c-1"), "old"));
                }

                static Object keeper() {
                  ReadOnlyPetModel pet = new ReadOnlyPetModel(7L);
                  pet.setName("Rex");
                  KeeperModel wire = new KeeperModel();
                  wire.setName("Ada");
                  wire.setPet(pet);
                  return KeeperMappingImpl.INSTANCE
                      .patch(new Keeper("Ada", null, 3), wire)
                      .map(Keeper::pet);
                }
              }
              """);
      assertThatValidated(probe(result, "pet"))
          .hasValueSatisfying(pet -> pet.toString().equals("Pet[id=7, name=Rex]"), "the pet");
      assertThatValidated(probe(result, "petBuilt")).hasValue(true);
      assertThatValidated(probe(result, "tag"))
          .hasValueSatisfying(id -> id.toString().equals("TagId[value=t-1]"), "the tag id");
      assertThatValidated(probe(result, "inheritedTag"))
          .hasValueSatisfying(id -> id.toString().equals("TagId[value=t-1]"), "the tag id");
      assertThatValidated(probe(result, "badge"))
          .hasValueSatisfying(id -> id.toString().equals("BadgeId[value=b-1]"), "the badge id");
      assertThatValidated(probe(result, "stamp")).hasValue("x");
      assertThatValidated(probe(result, "card"))
          .hasValueSatisfying(
              card -> card.toString().equals("Card[id=CardId[value=c-1], label=new]"),
              "the card, its id unchanged");
      assertThatValidated(probe(result, "keeper"))
          .hasValueSatisfying(pet -> pet.toString().equals("Pet[id=7, name=Rex]"), "the pet");
    }
  }

  /**
   * A line that spells a bean accessor or a marker spells the one the mapping then reads: the
   * setter of a property whose second letter is a capital, no marker a keyword or a taken name
   * would name, a marker that replaces the rename it would otherwise strand, and the near miss that
   * was meant to pair, or the word, at the wrapper a PATCH property takes. A getter-only {@code
   * List} of a wildcard is followed both ways, each against the domain it fits: its setter where
   * the domain declares the wildcard too, and the element type where the domain names it.
   */
  @Nested
  @DisplayName("an accessor or marker a refusal spells for a bean property")
  class SpeltForTheProperty {

    @Test
    @DisplayName("is spelt as the mapping reads it, and names the method it passed over")
    void refused() {
      Compilation compilation =
          compile(
              """
              import org.jspecify.annotations.Nullable;

              record Contact(String name, List<String> eMails) {}
              class ContactPatch {
                private @Nullable String name;
                private @Nullable List<String> eMails;
                public @Nullable String getName() { return name; }
                public void setName(@Nullable String name) { this.name = name; }
                public List<String> geteMails() {
                  if (eMails == null) { eMails = new ArrayList<>(); }
                  return eMails;
                }
              }
              @GenerateMapping
              interface ContactPatchMapping extends UpdateSpec<Contact, ContactPatch> {}

              class ContactModel {
                private String name;
                private List<? extends String> eMails = new ArrayList<>();
                public String getName() { return name; }
                public void setName(String name) { this.name = name; }
                public List<? extends String> geteMails() { return eMails; }
              }
              @GenerateMapping
              interface ContactMapping extends MappingSpec<Contact, ContactModel> {}

              record Config(String name, String defaultValue) {}
              class ConfigPatch {
                private @Nullable String name;
                private @Nullable String dflt;
                public @Nullable String getName() { return name; }
                public void setName(@Nullable String name) { this.name = name; }
                public void setDefault(@Nullable String dflt) { this.dflt = dflt; }
              }
              @GenerateMapping
              interface ConfigPatchMapping extends UpdateSpec<Config, ConfigPatch> {
                @MapField(to = "default")
                String defaultValue();
              }

              class ConfigModel {
                private String name;
                public String getName() { return name; }
                public void setName(String name) { this.name = name; }
                public String getDefault() { return "on"; }
              }
              @GenerateMapping
              interface ConfigMapping extends MappingSpec<Config, ConfigModel> {
                @MapField(to = "default")
                String defaultValue();
              }

              record Trip(String away, String up) {}
              class TripModel {
                private String holiday;
                private String up;
                public void setHoliday(String holiday) { this.holiday = holiday; }
                public String getUp() { return up; }
                public void setUp(String up) { this.up = up; }
              }
              @GenerateMapping
              interface TripMapping extends MappingSpec<Trip, TripModel> {
                @MapField(to = "holiday")
                String away();
              }

              record Tour(String away, String up) {}
              final class TourModel {
                private final String away;
                private final String up;
                private TourModel(Builder builder) {
                  this.away = builder.away;
                  this.up = builder.up;
                }
                public String getAway() { return away; }
                public String getUp() { return up; }
                public static Builder builder() { return new Builder(); }
                public static final class Builder {
                  private String away;
                  private String up;
                  public Builder setaway(String away) { this.away = away; return this; }
                  public Builder up(String up) { this.up = up; return this; }
                  public Builder settings(String settings) { return this; }
                  public TourModel build() { return new TourModel(this); }
                }
              }
              @GenerateMapping
              interface TourMapping extends MappingSpec<Tour, TourModel> {}

              record Point(Integer x, Integer y) {}
              class PointPatch {
                private Integer x;
                private Integer y;
                public Integer getX() { return x; }
                public void setx(int x) { this.x = x; }
                public Integer getY() { return y; }
                public void setY(Integer y) { this.y = y; }
              }
              @GenerateMapping
              interface PointPatchMapping extends UpdateSpec<Point, PointPatch> {}

              record Roster(String name, List<? extends String> eMails) {}
              class RosterModel {
                private String name;
                private List<? extends String> eMails = new ArrayList<>();
                public String getName() { return name; }
                public void setName(String name) { this.name = name; }
                public List<? extends String> geteMails() { return eMails; }
              }
              @GenerateMapping
              interface RosterMapping extends MappingSpec<Roster, RosterModel> {}

              record Spot(Integer x, Integer y) {}
              class SpotPatch {
                private @Nullable Integer y;
                public int getX() { return 0; }
                public void setx(@Nullable Integer x) {}
                public @Nullable Integer getY() { return y; }
                public void setY(@Nullable Integer y) { this.y = y; }
              }
              @GenerateMapping
              interface SpotPatchMapping extends UpdateSpec<Spot, SpotPatch> {}

              record Tally(Integer count, Integer y) {}
              class TallyPatch {
                private @Nullable Integer y;
                public int getCount() { return 0; }
                public void setCont(int count) {}
                public @Nullable Integer getY() { return y; }
                public void setY(@Nullable Integer y) { this.y = y; }
              }
              @GenerateMapping
              interface TallyPatchMapping extends UpdateSpec<Tally, TallyPatch> {}

              record Mark(int x, int y) {}
              class MarkModel {
                private int x;
                private int y;
                public void setX(int x) { this.x = x; }
                public Integer getx() { return x; }
                public int getY() { return y; }
                public void setY(int y) { this.y = y; }
              }
              @GenerateMapping
              interface MarkMapping extends MappingSpec<Mark, MarkModel> {}

              record Badge(String id, String name) {}
              class BadgeModel {
                private String name;
                public String getId() { return "b-1"; }
                public void setup(String hook) {}
                public String getName() { return name; }
                public void setName(String name) { this.name = name; }
              }
              @GenerateMapping
              interface BadgeMapping extends MappingSpec<Badge, BadgeModel> {}

              record Setting(String name, String defaultValue) {}
              final class SettingModel {
                private final String name;
                private final String dflt;
                private SettingModel(Builder builder) {
                  this.name = builder.name;
                  this.dflt = builder.dflt;
                }
                public String getName() { return name; }
                public String getDefault() { return dflt; }
                public static Builder builder() { return new Builder(); }
                public static final class Builder {
                  private String name;
                  private String dflt;
                  public Builder name(String name) { this.name = name; return this; }
                  public Builder setdefault(String dflt) { this.dflt = dflt; return this; }
                  public SettingModel build() { return new SettingModel(this); }
                }
              }
              @GenerateMapping
              interface SettingMapping extends MappingSpec<Setting, SettingModel> {
                @MapField(to = "default")
                String defaultValue();
              }

              record Shift(String early, String late) {}
              class ShiftModel {
                private String late;
                private String night;
                public void setLate(String late) { this.late = late; }
                public String getNight() { return night; }
                public void setNight(String night) { this.night = night; }
              }
              @GenerateMapping
              interface ShiftMapping extends MappingSpec<Shift, ShiftModel> {
                @MapField(to = "late")
                String early();
                @MapField(to = "night")
                String late();
              }

              record Option(String name, String defaultValue) {}
              class OptionModel {
                private String name;
                public String getName() { return name; }
                public void setName(String name) { this.name = name; }
                public String getdefault() { return null; }
                public void setdefault(String dflt) {}
              }
              @GenerateMapping
              interface OptionMapping extends MappingSpec<Option, OptionModel> {
                @MapField(to = "default")
                String defaultValue();
              }

              record Timer(String name, Integer timeout) {}
              class TimerPatch {
                private @Nullable String name;
                private @Nullable Integer timeoutMs;
                public @Nullable String getName() { return name; }
                public void setName(@Nullable String name) { this.name = name; }
                public @Nullable Integer getTimeoutMs() { return timeoutMs; }
                public void setTimeoutMs(@Nullable Integer timeoutMs) { this.timeoutMs = timeoutMs; }
                public void setTimeout(@Nullable Integer seconds) {
                  this.timeoutMs = seconds == null ? null : seconds * 1000;
                }
              }
              @GenerateMapping
              interface TimerPatchMapping extends UpdateSpec<Timer, TimerPatch> {
                @MapField(to = "timeoutMs")
                Integer timeout();
              }

              record Pixel(Integer x, Integer y) {}
              class PixelPatch {
                private int x;
                private @Nullable Integer y;
                public int getx() { return x; }
                public void setx(int x) { this.x = x; }
                public @Nullable Integer getY() { return y; }
                public void setY(@Nullable Integer y) { this.y = y; }
              }
              @GenerateMapping
              interface PixelPatchMapping extends UpdateSpec<Pixel, PixelPatch> {}

              record Grid(Integer x, Integer y) {}
              class GridPatch {
                private int x;
                private @Nullable Integer y;
                public int getx() { return x; }
                public void setX(int x) { this.x = x; }
                public @Nullable Integer getY() { return y; }
                public void setY(@Nullable Integer y) { this.y = y; }
              }
              @GenerateMapping
              interface GridPatchMapping extends UpdateSpec<Grid, GridPatch> {}
              """);
      assertThat(compilation).failed();
      assertThat(compilation).hadErrorCount(18);
      assertThat(compilation).hadErrorContaining("Give 'eMails' a seteMails setter, and let");
      assertThat(compilation)
          .hadErrorContaining(
              "Give 'eMails' a seteMails setter, which takes the property as declared, since"
                  + " 'eMails' on 'Roster' declares the same type.");
      assertThat(compilation)
          .hadErrorContaining(
              "Replace the wildcard on 'geteMails()' so it returns List<String>, the type of"
                  + " 'eMails' on 'Contact'.");
      assertThat(compilation)
          .hadErrorContaining(
              "would never reach 'Config.defaultValue' (renamed to 'default'), and nothing would"
                  + " say so. Add String getDefault() to 'ConfigPatch'.");
      assertThat(compilation)
          .hadErrorContaining(
              "build would never write it. Add setDefault(String) to 'ConfigModel'.");
      assertThat(compilation)
          .hadErrorContaining(
              "Add String getHoliday() to 'TripModel'. Or, if setHoliday(String) is not meant to"
                  + " carry 'Trip.away', replace 'away()' with '@Unmapped String holiday();'.");
      assertThat(compilation)
          .hadErrorContaining(
              "Add a setter for 'away' taking String to the builder of 'TourModel'. Or, if"
                  + " setaway(String) is meant to write 'away', rename it away(String).");
      assertThat(compilation)
          .hadErrorContaining(
              "Add setX(Integer) to 'PointPatch'. Or, if setx(int) is meant to write 'x', change"
                  + " it to setX(Integer).");
      assertThat(compilation)
          .hadErrorContaining(
              "Add setX(Integer) to 'SpotPatch', and declare getX() with Integer too, since a PATCH"
                  + " property must be able to be absent. Or, if setx(Integer) is meant to write"
                  + " 'x', rename it setX(Integer), and declare getX() with Integer too, since a"
                  + " PATCH property must be able to be absent.");
      assertThat(compilation)
          .hadErrorContaining(
              "Or, if setCont(int) is meant to write 'count', change it to setCount(Integer), and"
                  + " declare getCount() with Integer too, since a PATCH property must be able to"
                  + " be absent.");
      assertThat(compilation)
          .hadErrorContaining(
              "Add int getX() to 'MarkModel'. Or, if getx() is meant to read 'x', change it to int"
                  + " getX().");
      assertThat(compilation)
          .hadErrorContaining(
              "Add setId(String) to 'BadgeModel'. Or, if 'id' is read-only, declare '@ReadOnly"
                  + " String id();' on the spec");
      assertThat(compilation)
          .hadErrorContaining(
              "Or, if setdefault(String) is meant to write 'default', rename it"
                  + " setDefault(String).");
      assertThat(compilation)
          .hadErrorContaining("build would never write it. Add String getLate() to 'ShiftModel'.");
      assertThat(compilation)
          .hadErrorContaining(
              "Rename getdefault() to getDefault() and setdefault(String) to setDefault(String).");
      assertThat(compilation)
          .hadErrorContaining(
              "the update reads it under that name. Remove setTimeout(Integer) from 'TimerPatch'.");
      assertThat(compilation)
          .hadErrorContaining(
              "Change getx() to Integer getX() and setx(int) to setX(Integer), since a PATCH"
                  + " property must be able to be absent. Or, if getx() and setx(int) are not"
                  + " meant to carry 'Pixel.x', declare '@Unmapped int x();' on the spec.");
      assertThat(compilation)
          .hadErrorContaining(
              "Change getx() to Integer getX(), and declare setX(int) with Integer too, since a"
                  + " PATCH property must be able to be absent.");
      Assertions.assertThat(compilation.errors().toString())
          .doesNotContain("setEMails")
          .doesNotContain("default();")
          .doesNotContain("setup(String) is meant")
          .doesNotContain("String late();")
          .doesNotContain("tings")
          .doesNotContain("Integer timeout();");
    }

    @Test
    @DisplayName("each line it offers maps the property once followed")
    void followed() throws ReflectiveOperationException {
      RuntimeCompilationHelper.CompiledResult result =
          compileFollowed(
              """
              import org.jspecify.annotations.Nullable;

              record Contact(String name, List<String> eMails) {}
              class ContactPatch {
                private @Nullable String name;
                private @Nullable List<String> eMails;
                public @Nullable String getName() { return name; }
                public void setName(@Nullable String name) { this.name = name; }
                public @Nullable List<String> geteMails() { return eMails; }
                public void seteMails(@Nullable List<String> eMails) { this.eMails = eMails; }
              }
              @GenerateMapping
              interface ContactPatchMapping extends UpdateSpec<Contact, ContactPatch> {}

              record Config(String name, String defaultValue) {}
              class ConfigPatch {
                private @Nullable String name;
                private @Nullable String dflt;
                public @Nullable String getName() { return name; }
                public void setName(@Nullable String name) { this.name = name; }
                public @Nullable String getDefault() { return dflt; }
                public void setDefault(@Nullable String dflt) { this.dflt = dflt; }
              }
              @GenerateMapping
              interface ConfigPatchMapping extends UpdateSpec<Config, ConfigPatch> {
                @MapField(to = "default")
                String defaultValue();
              }

              class ConfigModel {
                private String name;
                private String dflt;
                public String getName() { return name; }
                public void setName(String name) { this.name = name; }
                public String getDefault() { return dflt; }
                public void setDefault(String dflt) { this.dflt = dflt; }
              }
              @GenerateMapping
              interface ConfigMapping extends MappingSpec<Config, ConfigModel> {
                @MapField(to = "default")
                String defaultValue();
              }

              record Trip(String away, String up) {}
              class TripModel {
                private String holiday;
                private String up;
                public void setHoliday(String holiday) { this.holiday = holiday; }
                public String getUp() { return up; }
                public void setUp(String up) { this.up = up; }
              }
              @GenerateMapping
              interface TripMapping extends MappingSpec<Trip, TripModel> {
                @Unmapped String holiday();
              }

              record Tour(String away, String up) {}
              final class TourModel {
                private final String away;
                private final String up;
                private TourModel(Builder builder) {
                  this.away = builder.away;
                  this.up = builder.up;
                }
                public String getAway() { return away; }
                public String getUp() { return up; }
                public static Builder builder() { return new Builder(); }
                public static final class Builder {
                  private String away;
                  private String up;
                  public Builder away(String away) { this.away = away; return this; }
                  public Builder up(String up) { this.up = up; return this; }
                  public Builder settings(String settings) { return this; }
                  public TourModel build() { return new TourModel(this); }
                }
              }
              @GenerateMapping
              interface TourMapping extends MappingSpec<Tour, TourModel> {}

              record Point(Integer x, Integer y) {}
              class PointPatch {
                private Integer x;
                private Integer y;
                public Integer getX() { return x; }
                public void setX(Integer x) { this.x = x; }
                public Integer getY() { return y; }
                public void setY(Integer y) { this.y = y; }
              }
              @GenerateMapping
              interface PointPatchMapping extends UpdateSpec<Point, PointPatch> {}

              class ContactModel {
                private String name;
                private List<String> eMails = new ArrayList<>();
                public String getName() { return name; }
                public void setName(String name) { this.name = name; }
                public List<String> geteMails() { return eMails; }
              }
              @GenerateMapping
              interface ContactMapping extends MappingSpec<Contact, ContactModel> {}

              record Roster(String name, List<? extends String> eMails) {}
              class RosterModel {
                private String name;
                private List<? extends String> eMails = new ArrayList<>();
                public String getName() { return name; }
                public void setName(String name) { this.name = name; }
                public List<? extends String> geteMails() { return eMails; }
                public void seteMails(List<? extends String> eMails) { this.eMails = eMails; }
              }
              @GenerateMapping
              interface RosterMapping extends MappingSpec<Roster, RosterModel> {}

              record Spot(Integer x, Integer y) {}
              class SpotPatch {
                private @Nullable Integer x;
                private @Nullable Integer y;
                public @Nullable Integer getX() { return x; }
                public void setX(@Nullable Integer x) { this.x = x; }
                public @Nullable Integer getY() { return y; }
                public void setY(@Nullable Integer y) { this.y = y; }
              }
              @GenerateMapping
              interface SpotPatchMapping extends UpdateSpec<Spot, SpotPatch> {}

              record Tally(Integer count, Integer y) {}
              class TallyPatch {
                private @Nullable Integer count;
                private @Nullable Integer y;
                public @Nullable Integer getCount() { return count; }
                public void setCount(@Nullable Integer count) { this.count = count; }
                public @Nullable Integer getY() { return y; }
                public void setY(@Nullable Integer y) { this.y = y; }
              }
              @GenerateMapping
              interface TallyPatchMapping extends UpdateSpec<Tally, TallyPatch> {}

              record Mark(int x, int y) {}
              class MarkModel {
                private int x;
                private int y;
                public void setX(int x) { this.x = x; }
                public int getX() { return x; }
                public int getY() { return y; }
                public void setY(int y) { this.y = y; }
              }
              @GenerateMapping
              interface MarkMapping extends MappingSpec<Mark, MarkModel> {}

              record Badge(String id, String name) {}
              class BadgeModel {
                private String name;
                public String getId() { return "b-1"; }
                public void setup(String hook) {}
                public String getName() { return name; }
                public void setName(String name) { this.name = name; }
              }
              @GenerateMapping
              interface BadgeMapping extends MappingSpec<Badge, BadgeModel> {
                @ReadOnly String id();
              }

              record Setting(String name, String defaultValue) {}
              final class SettingModel {
                private final String name;
                private final String dflt;
                private SettingModel(Builder builder) {
                  this.name = builder.name;
                  this.dflt = builder.dflt;
                }
                public String getName() { return name; }
                public String getDefault() { return dflt; }
                public static Builder builder() { return new Builder(); }
                public static final class Builder {
                  private String name;
                  private String dflt;
                  public Builder name(String name) { this.name = name; return this; }
                  public Builder setDefault(String dflt) { this.dflt = dflt; return this; }
                  public SettingModel build() { return new SettingModel(this); }
                }
              }
              @GenerateMapping
              interface SettingMapping extends MappingSpec<Setting, SettingModel> {
                @MapField(to = "default")
                String defaultValue();
              }

              record Shift(String early, String late) {}
              class ShiftModel {
                private String late;
                private String night;
                public String getLate() { return late; }
                public void setLate(String late) { this.late = late; }
                public String getNight() { return night; }
                public void setNight(String night) { this.night = night; }
              }
              @GenerateMapping
              interface ShiftMapping extends MappingSpec<Shift, ShiftModel> {
                @MapField(to = "late")
                String early();
                @MapField(to = "night")
                String late();
              }

              record Option(String name, String defaultValue) {}
              class OptionModel {
                private String name;
                private String dflt;
                public String getName() { return name; }
                public void setName(String name) { this.name = name; }
                public String getDefault() { return dflt; }
                public void setDefault(String dflt) { this.dflt = dflt; }
              }
              @GenerateMapping
              interface OptionMapping extends MappingSpec<Option, OptionModel> {
                @MapField(to = "default")
                String defaultValue();
              }

              record Timer(String name, Integer timeout) {}
              class TimerPatch {
                private @Nullable String name;
                private @Nullable Integer timeoutMs;
                public @Nullable String getName() { return name; }
                public void setName(@Nullable String name) { this.name = name; }
                public @Nullable Integer getTimeoutMs() { return timeoutMs; }
                public void setTimeoutMs(@Nullable Integer timeoutMs) { this.timeoutMs = timeoutMs; }
              }
              @GenerateMapping
              interface TimerPatchMapping extends UpdateSpec<Timer, TimerPatch> {
                @MapField(to = "timeoutMs")
                Integer timeout();
              }

              record Pixel(Integer x, Integer y) {}
              class PixelPatch {
                private @Nullable Integer x;
                private @Nullable Integer y;
                public @Nullable Integer getX() { return x; }
                public void setX(@Nullable Integer x) { this.x = x; }
                public @Nullable Integer getY() { return y; }
                public void setY(@Nullable Integer y) { this.y = y; }
              }
              @GenerateMapping
              interface PixelPatchMapping extends UpdateSpec<Pixel, PixelPatch> {}

              record Grid(Integer x, Integer y) {}
              class GridPatch {
                private @Nullable Integer x;
                private @Nullable Integer y;
                public @Nullable Integer getX() { return x; }
                public void setX(@Nullable Integer x) { this.x = x; }
                public @Nullable Integer getY() { return y; }
                public void setY(@Nullable Integer y) { this.y = y; }
              }
              @GenerateMapping
              interface GridPatchMapping extends UpdateSpec<Grid, GridPatch> {}

              final class Probe {
                static Object contact() {
                  ContactPatch patch = new ContactPatch();
                  patch.setName("Ada");
                  return ContactPatchMappingImpl.INSTANCE
                      .updateFrom(patch)
                      .apply(new Contact("Bo", List.of("bo@example.com")));
                }

                static Object config() {
                  ConfigPatch patch = new ConfigPatch();
                  patch.setDefault("off");
                  return ConfigPatchMappingImpl.INSTANCE
                      .updateFrom(patch)
                      .apply(new Config("flags", "on"));
                }

                static Object configBuilt() {
                  return Validated.validNel(
                      ConfigMappingImpl.INSTANCE.build(new Config("flags", "on")).getDefault());
                }

                static Object trip() {
                  return Validated.validNel(
                      TripMappingImpl.INSTANCE.build(new Trip("Lisbon", "north")).getUp());
                }

                static Object tour() {
                  return TourMappingImpl.INSTANCE.parse(
                      TourMappingImpl.INSTANCE.build(new Tour("Lisbon", "north")));
                }

                static Object point() {
                  PointPatch patch = new PointPatch();
                  patch.setX(3);
                  return PointPatchMappingImpl.INSTANCE.updateFrom(patch).apply(new Point(1, 2));
                }

                static Object contactBuilt() {
                  return Validated.validNel(
                      ContactMappingImpl.INSTANCE
                          .build(new Contact("Bo", List.of("bo@example.com")))
                          .geteMails());
                }

                static Object roster() {
                  return RosterMappingImpl.INSTANCE.parse(
                      RosterMappingImpl.INSTANCE.build(new Roster("Bo", List.of("bo@example.com"))));
                }

                static Object spot() {
                  SpotPatch patch = new SpotPatch();
                  patch.setX(3);
                  return SpotPatchMappingImpl.INSTANCE.updateFrom(patch).apply(new Spot(1, 2));
                }

                static Object tally() {
                  TallyPatch patch = new TallyPatch();
                  patch.setCount(3);
                  return TallyPatchMappingImpl.INSTANCE.updateFrom(patch).apply(new Tally(1, 2));
                }

                static Object mark() {
                  return MarkMappingImpl.INSTANCE.parse(MarkMappingImpl.INSTANCE.build(new Mark(3, 4)));
                }

                static Object badge() {
                  BadgeModel model = new BadgeModel();
                  model.setName("Rex");
                  return BadgeMappingImpl.INSTANCE.parse(model);
                }

                static Object setting() {
                  return SettingMappingImpl.INSTANCE.parse(
                      SettingMappingImpl.INSTANCE.build(new Setting("flags", "on")));
                }

                static Object shift() {
                  return ShiftMappingImpl.INSTANCE.parse(
                      ShiftMappingImpl.INSTANCE.build(new Shift("six", "ten")));
                }

                static Object option() {
                  return Validated.validNel(
                      OptionMappingImpl.INSTANCE.build(new Option("flags", "on")).getDefault());
                }

                static Object timer() {
                  TimerPatch patch = new TimerPatch();
                  patch.setTimeoutMs(5000);
                  return TimerPatchMappingImpl.INSTANCE
                      .updateFrom(patch)
                      .apply(new Timer("poll", 1000));
                }

                static Object pixel() {
                  PixelPatch patch = new PixelPatch();
                  patch.setX(3);
                  return PixelPatchMappingImpl.INSTANCE.updateFrom(patch).apply(new Pixel(1, 2));
                }

                static Object grid() {
                  GridPatch patch = new GridPatch();
                  patch.setX(3);
                  return GridPatchMappingImpl.INSTANCE.updateFrom(patch).apply(new Grid(1, 2));
                }
              }
              """);
      assertThatValidated(probe(result, "contact"))
          .hasValueSatisfying(
              contact -> contact.toString().equals("Contact[name=Ada, eMails=[bo@example.com]]"),
              "the contact, its e-mails unchanged");
      assertThatValidated(probe(result, "config"))
          .hasValueSatisfying(
              config -> config.toString().equals("Config[name=flags, defaultValue=off]"),
              "the config, its default updated");
      assertThatValidated(probe(result, "configBuilt")).hasValue("on");
      assertThatValidated(probe(result, "trip")).hasValue("north");
      assertThatValidated(probe(result, "tour"))
          .hasValueSatisfying(
              tour -> tour.toString().equals("Tour[away=Lisbon, up=north]"),
              "the tour, through the renamed builder setter");
      assertThatValidated(probe(result, "point"))
          .hasValueSatisfying(
              point -> point.toString().equals("Point[x=3, y=2]"), "the point, its x updated");
      assertThatValidated(probe(result, "contactBuilt")).hasValue(List.of("bo@example.com"));
      assertThatValidated(probe(result, "roster"))
          .hasValueSatisfying(
              roster -> roster.toString().equals("Roster[name=Bo, eMails=[bo@example.com]]"),
              "the roster, through the setter of its wildcard list");
      assertThatValidated(probe(result, "spot"))
          .hasValueSatisfying(
              spot -> spot.toString().equals("Spot[x=3, y=2]"), "the spot, its x updated");
      assertThatValidated(probe(result, "tally"))
          .hasValueSatisfying(
              tally -> tally.toString().equals("Tally[count=3, y=2]"),
              "the tally, its count updated");
      assertThatValidated(probe(result, "mark"))
          .hasValueSatisfying(
              mark -> mark.toString().equals("Mark[x=3, y=4]"), "the mark, through the getter");
      assertThatValidated(probe(result, "badge"))
          .hasValueSatisfying(
              badge -> badge.toString().equals("Badge[id=b-1, name=Rex]"),
              "the badge, its id read");
      assertThatValidated(probe(result, "setting"))
          .hasValueSatisfying(
              setting -> setting.toString().equals("Setting[name=flags, defaultValue=on]"),
              "the setting, through the builder's setDefault");
      assertThatValidated(probe(result, "shift"))
          .hasValueSatisfying(
              shift -> shift.toString().equals("Shift[early=six, late=ten]"),
              "the shift, through both renames");
      assertThatValidated(probe(result, "option")).hasValue("on");
      assertThatValidated(probe(result, "timer"))
          .hasValueSatisfying(
              timer -> timer.toString().equals("Timer[name=poll, timeout=5000]"),
              "the timer, through the rename alone");
      assertThatValidated(probe(result, "pixel"))
          .hasValueSatisfying(
              pixel -> pixel.toString().equals("Pixel[x=3, y=2]"), "the pixel, its x updated");
      assertThatValidated(probe(result, "grid"))
          .hasValueSatisfying(
              grid -> grid.toString().equals("Grid[x=3, y=2]"), "the grid, its x updated");
    }
  }

  @Nested
  @DisplayName("a domain Optional against a plain wire component")
  class OptionalAgainstPlain {

    @Test
    @DisplayName("is refused, offering the bridge, or else a leaf over the whole Optional")
    void refused() {
      Compilation compilation =
          compile(
              """
              record Reader(String name, Optional<String> nickname) {}
              record ReaderDto(String name, String nickname) {}
              @GenerateMapping
              interface ReaderMapping extends MappingSpec<Reader, ReaderDto> {}
              """);
      assertThat(compilation).failed();
      assertThat(compilation)
          .hadErrorContaining("target field 'ReaderDto.nickname' has no usable source.");
      assertThat(compilation)
          .hadErrorContaining(
              "Add '@OptionalBridge java.util.Optional<java.lang.String> nickname();' to the spec,"
                  + " so an absent value reads as a null wire component and back. Or add 'default"
                  + " ValidatedPrism<java.lang.String, java.util.Optional<java.lang.String>>"
                  + " nickname()' to the spec.");
    }

    @Test
    @DisplayName("either offer maps the pair on its own, and only the bridge reads null as absent")
    void followed() throws ReflectiveOperationException {
      RuntimeCompilationHelper.CompiledResult result =
          compileFollowed(
              """
              record Reader(String name, Optional<String> nickname) {}
              record ReaderDto(String name, String nickname) {}
              @GenerateMapping
              interface ReaderMapping extends MappingSpec<Reader, ReaderDto> {
                @OptionalBridge java.util.Optional<java.lang.String> nickname();
              }

              @GenerateMapping
              interface ReaderLeafMapping extends MappingSpec<Reader, ReaderDto> {
                default ValidatedPrism<java.lang.String, java.util.Optional<java.lang.String>>
                    nickname() {
                  return ValidatedPrism.of(
                      raw -> Validated.validNel(Optional.of(raw)), nickname -> nickname.orElse(""));
                }
              }

              final class Probe {
                static Object bridged() {
                  return ReaderMappingImpl.INSTANCE
                      .parse(new ReaderDto("Ada", null))
                      .map(Reader::nickname);
                }

                static Object leaf() {
                  return ReaderLeafMappingImpl.INSTANCE
                      .parse(new ReaderDto("Ada", null))
                      .map(Reader::nickname);
                }
              }
              """);
      assertThatValidated(probe(result, "bridged")).hasValue(Optional.empty());
      assertThatValidated(probe(result, "leaf")).hasFieldErrors("nickname: must not be null");
    }
  }

  @Nested
  @DisplayName("the Optional bridge offered beside a same-named method")
  class BridgeBesideAMethod {

    @Test
    @DisplayName("annotates an element leaf the spec has, and replaces any other method")
    void refused() {
      Compilation compilation =
          compile(
              """
              record Email(String value) {}
              record Contact(Optional<Email> email) {}
              record ContactDto(String email) {}
              @GenerateMapping
              interface ContactMapping extends MappingSpec<Contact, ContactDto> {
                default ValidatedPrism<String, Email> email() {
                  return ValidatedPrism.of(raw -> Validated.validNel(new Email(raw)), Email::value);
                }
              }

              record Card(Optional<Email> email) {}
              record CardDto(String email) {}
              @GenerateMapping
              interface CardMapping extends MappingSpec<Card, CardDto> {
                default String email() { return ""; }
              }

              record Reader(Optional<String> nickname) {}
              record ReaderDto(String nickname) {}
              @GenerateMapping
              interface ReaderMapping extends MappingSpec<Reader, ReaderDto> {
                default String nickname() { return ""; }
              }
              """);
      assertThat(compilation).failed();
      assertThat(compilation)
          .hadErrorContaining(
              "Annotate 'email()' with @OptionalBridge, so an absent value reads as a null wire"
                  + " component and a present one converts. Or replace 'email()' with 'default"
                  + " ValidatedPrism<java.lang.String, java.util.Optional<com.example.Email>>"
                  + " email()'.");
      assertThat(compilation)
          .hadErrorContaining(
              "Replace 'email()' with '@OptionalBridge default ValidatedPrism<java.lang.String,"
                  + " com.example.Email> email()', a leaf over the ELEMENT types, so an absent"
                  + " value reads as a null wire component and a present one converts.");
      assertThat(compilation)
          .hadErrorContaining(
              "Replace 'nickname()' with '@OptionalBridge java.util.Optional<java.lang.String>"
                  + " nickname();', so an absent value reads as a null wire component and back.");
      Assertions.assertThat(compilation.errors().toString()).doesNotContain("Add '@OptionalBridge");
    }

    @Test
    @DisplayName("each bridge it offers maps the pair once followed")
    void followed() throws ReflectiveOperationException {
      RuntimeCompilationHelper.CompiledResult result =
          compileFollowed(
              """
              record Email(String value) {}
              record Contact(Optional<Email> email) {}
              record ContactDto(String email) {}
              @GenerateMapping
              interface ContactMapping extends MappingSpec<Contact, ContactDto> {
                @OptionalBridge
                default ValidatedPrism<String, Email> email() {
                  return ValidatedPrism.of(raw -> Validated.validNel(new Email(raw)), Email::value);
                }
              }

              record Reader(Optional<String> nickname) {}
              record ReaderDto(String nickname) {}
              @GenerateMapping
              interface ReaderMapping extends MappingSpec<Reader, ReaderDto> {
                @OptionalBridge java.util.Optional<java.lang.String> nickname();
              }

              final class Probe {
                static Object contact() {
                  return ContactMappingImpl.INSTANCE
                      .parse(new ContactDto("ada@example.com"))
                      .map(contact -> contact.email().map(Email::value));
                }

                static Object reader() {
                  return ReaderMappingImpl.INSTANCE
                      .parse(new ReaderDto(null))
                      .map(Reader::nickname);
                }
              }
              """);
      assertThatValidated(probe(result, "contact")).hasValue(Optional.of("ada@example.com"));
      assertThatValidated(probe(result, "reader")).hasValue(Optional.empty());
    }
  }

  /**
   * A {@code @NullMarked} wire declares a component {@code @Nullable} where it may be absent, as a
   * bridged one must be, since the bridge writes an empty value as null, so a refusal about that
   * component meets a type-use annotation. The lines spell the type without it: a leaf is matched
   * with annotations ignored, and never receives the null: parse locates it first, or the bridge
   * reads it as absent.
   */
  @Nested
  @DisplayName("a @Nullable component of a @NullMarked wire")
  class NullableWireComponent {

    private static final String MARKED =
        """
        import java.time.LocalDate;
        import org.jspecify.annotations.NullMarked;
        import org.jspecify.annotations.Nullable;

        """;

    @Test
    @DisplayName("is named without the annotation in every refusal and every leaf offered")
    void refused() {
      Compilation compilation =
          compile(
              MARKED
                  + """
                  @NullMarked record Patron(Optional<LocalDate> birthday) {}
                  @NullMarked record PatronDto(@Nullable String birthday) {}
                  @GenerateMapping
                  interface PatronMapping extends MappingSpec<Patron, PatronDto> {
                    @OptionalBridge
                    Optional<LocalDate> birthday();
                  }

                  @NullMarked record Loan(Optional<LocalDate> due) {}
                  @NullMarked record LoanDto(@Nullable String due) {}
                  @GenerateMapping
                  interface LoanMapping extends MappingSpec<Loan, LoanDto> {
                    @OptionalBridge
                    default ValidatedPrism<String, Optional<LocalDate>> due() {
                      throw new UnsupportedOperationException();
                    }
                  }

                  @NullMarked record Event(LocalDate on) {}
                  @NullMarked record EventDto(@Nullable String on) {}
                  @GenerateMapping
                  interface EventMapping extends MappingSpec<Event, EventDto> {}

                  @NullMarked record Visit(Optional<LocalDate> next) {}
                  @NullMarked record VisitDto(@Nullable String next) {}
                  @GenerateMapping
                  interface VisitMapping extends MappingSpec<Visit, VisitDto> {}
                  """);
      assertThat(compilation).failed();
      assertThat(compilation)
          .hadErrorContaining(
              "bridged to the nullable record component 'birthday' of type java.lang.String,");
      assertThat(compilation)
          .hadErrorContaining(
              "Declare '@OptionalBridge default ValidatedPrism<java.lang.String,"
                  + " java.time.LocalDate> birthday()' as the component's only spec method");
      assertThat(compilation)
          .hadErrorContaining(
              "Declare the leaf as 'ValidatedPrism<java.lang.String, java.time.LocalDate>', or"
                  + " drop the annotation to keep the whole-Optional leaf.");
      assertThat(compilation)
          .hadErrorContaining(
              "The types differ (java.lang.String vs java.time.LocalDate) and no matching leaf"
                  + " method was found. Found on Event: [on]. Add 'default"
                  + " ValidatedPrism<java.lang.String, java.time.LocalDate> on()' to the spec.");
      assertThat(compilation)
          .hadErrorContaining(
              "Add '@OptionalBridge default ValidatedPrism<java.lang.String, java.time.LocalDate>"
                  + " next()' to the spec, a leaf over the ELEMENT types, so an absent value"
                  + " reads as a null wire component and a present one converts. Or add 'default"
                  + " ValidatedPrism<java.lang.String, java.util.Optional<java.time.LocalDate>>"
                  + " next()' to the spec.");
      Assertions.assertThat(compilation.errors())
          .hasSize(4)
          .extracting(error -> error.getMessage(null))
          .noneMatch(message -> message.contains("jspecify"));
    }

    @Test
    @DisplayName("each leaf it offers maps the pair, and none of them is handed the null")
    void followed() throws ReflectiveOperationException {
      RuntimeCompilationHelper.CompiledResult result =
          compileFollowed(
              MARKED
                  + """
                  @NullMarked record Patron(Optional<LocalDate> birthday) {}
                  @NullMarked record PatronDto(@Nullable String birthday) {}
                  @GenerateMapping
                  interface PatronMapping extends MappingSpec<Patron, PatronDto> {
                    @OptionalBridge
                    default ValidatedPrism<java.lang.String, java.time.LocalDate> birthday() {
                      return StandardCodecs.localDate();
                    }
                  }

                  @NullMarked record Loan(Optional<LocalDate> due) {}
                  @NullMarked record LoanDto(@Nullable String due) {}
                  @GenerateMapping
                  interface LoanMapping extends MappingSpec<Loan, LoanDto> {
                    @OptionalBridge
                    default ValidatedPrism<java.lang.String, java.time.LocalDate> due() {
                      return StandardCodecs.localDate();
                    }
                  }

                  @NullMarked record Event(LocalDate on) {}
                  @NullMarked record EventDto(@Nullable String on) {}
                  @GenerateMapping
                  interface EventMapping extends MappingSpec<Event, EventDto> {
                    default ValidatedPrism<java.lang.String, java.time.LocalDate> on() {
                      return StandardCodecs.localDate();
                    }
                  }

                  @NullMarked record Visit(Optional<LocalDate> next) {}
                  @NullMarked record VisitDto(@Nullable String next) {}
                  @GenerateMapping
                  interface VisitMapping extends MappingSpec<Visit, VisitDto> {
                    @OptionalBridge
                    default ValidatedPrism<java.lang.String, java.time.LocalDate> next() {
                      return StandardCodecs.localDate();
                    }
                  }

                  @GenerateMapping
                  interface VisitLeafMapping extends MappingSpec<Visit, VisitDto> {
                    default ValidatedPrism<java.lang.String, java.util.Optional<java.time.LocalDate>>
                        next() {
                      return ValidatedPrism.of(
                          raw -> Validated.validNel(Optional.of(LocalDate.parse(raw))),
                          next -> next.map(LocalDate::toString).orElse(""));
                    }
                  }

                  final class Probe {
                    static Object patron() {
                      return PatronMappingImpl.INSTANCE
                          .parse(new PatronDto(null))
                          .map(Patron::birthday);
                    }

                    static Object loan() {
                      return LoanMappingImpl.INSTANCE
                          .parse(new LoanDto("2024-02-29"))
                          .map(Loan::due);
                    }

                    static Object event() {
                      return EventMappingImpl.INSTANCE.parse(new EventDto(null));
                    }

                    static Object visit() {
                      return VisitMappingImpl.INSTANCE.parse(new VisitDto(null)).map(Visit::next);
                    }

                    static Object visitLeaf() {
                      return VisitLeafMappingImpl.INSTANCE
                          .parse(new VisitDto("2024-02-29"))
                          .map(Visit::next);
                    }
                  }
                  """);
      assertThatValidated(probe(result, "patron")).hasValue(Optional.empty());
      assertThatValidated(probe(result, "loan")).hasValue(Optional.of(LocalDate.of(2024, 2, 29)));
      assertThatValidated(probe(result, "event")).hasFieldErrors("on: must not be null");
      assertThatValidated(probe(result, "visit")).hasValue(Optional.empty());
      assertThatValidated(probe(result, "visitLeaf"))
          .hasValue(Optional.of(LocalDate.of(2024, 2, 29)));
    }
  }

  @Nested
  @DisplayName("an @OptionalBridge the wire does not need")
  class RedundantBridge {

    private static final String GUEST_BEAN =
        """
        class GuestBean {
          private String name;
          private String nickname;
          public String getName() { return name; }
          public void setName(String name) { this.name = name; }
          public String getNickname() { return nickname; }
          public void setNickname(String nickname) { this.nickname = nickname; }
        }
        """;

    @Test
    @DisplayName("is noted where the spec declares it, and the fix moves it to a shared mix-in")
    void noted() {
      Compilation compilation =
          compile(
              GUEST_BEAN
                  + """
                  record Guest(String name, Optional<String> nickname) {}
                  @GenerateMapping
                  interface GuestBeanMapping extends MappingSpec<Guest, GuestBean> {
                    @OptionalBridge Optional<String> nickname();
                  }

                  record GuestView(String name, Optional<String> nickname) {}
                  @GenerateMapping
                  interface GuestViewMapping extends MappingSpec<Guest, GuestView> {
                    @OptionalBridge Optional<String> nickname();
                  }
                  """);
      assertThat(compilation).succeeded();
      assertThat(compilation)
          .hadNoteContaining(
              "Remove the annotation. If a record-wire spec needs it too, declare the annotated"
                  + " method on a mix-in both specs extend; an inherited one draws no note.");
      assertThat(compilation)
          .hadNoteContaining(
              "Remove the annotation. If a spec whose wire component is a plain nullable one needs"
                  + " it too, declare the annotated method on a mix-in both specs extend; an"
                  + " inherited one draws no note.");
    }

    @Test
    @DisplayName("on a shared mix-in, serves the wire that needs it and is silent on the others")
    void followed() throws ReflectiveOperationException {
      RuntimeCompilationHelper.CompiledResult result =
          compileFollowed(
              GUEST_BEAN
                  + """
                  record Guest(String name, Optional<String> nickname) {}
                  interface NicknameBridge {
                    @OptionalBridge Optional<String> nickname();
                  }
                  @GenerateMapping
                  interface GuestBeanMapping extends MappingSpec<Guest, GuestBean>, NicknameBridge {}

                  record GuestView(String name, Optional<String> nickname) {}
                  @GenerateMapping
                  interface GuestViewMapping extends MappingSpec<Guest, GuestView>, NicknameBridge {}

                  record GuestDto(String name, String nickname) {}
                  @GenerateMapping
                  interface GuestDtoMapping extends MappingSpec<Guest, GuestDto>, NicknameBridge {}

                  final class Probe {
                    static Object record() {
                      return GuestDtoMappingImpl.INSTANCE
                          .parse(new GuestDto("Ada", null))
                          .map(Guest::nickname);
                    }
                  }
                  """);
      assertThatValidated(probe(result, "record")).hasValue(Optional.empty());
    }
  }

  @Nested
  @DisplayName("two flattened groups that share a component name")
  class SharedFlattenedName {

    @Test
    @DisplayName("of one record type are offered one group, and of two are offered a rename")
    void refused() {
      Compilation compilation =
          compile(
              """
              record Address(String street, String city) {}
              record Moves(String name, Address home, Address work) {}
              record MovesDto(String name, String street, String city) {}
              @GenerateMapping
              interface MovesMapping extends MappingSpec<Moves, MovesDto> {
                @Flatten Address home();
                @Flatten Address work();
              }

              record Office(String street, String floor) {}
              record Places(String name, Address home, Office work) {}
              record PlacesDto(String name, String street, String city, String floor) {}
              @GenerateMapping
              interface PlacesMapping extends MappingSpec<Places, PlacesDto> {
                @Flatten Address home();
                @Flatten Office work();
              }
              """);
      assertThat(compilation).failed();
      assertThat(compilation)
          .hadErrorContaining(
              "Flatten only one of 'home' and 'work'; the other maps through a nested wire"
                  + " component, as an unflattened record component does.");
      assertThat(compilation)
          .hadErrorContaining(
              "would claim one wire component twice. Rename one of the two record components.");
      Assertions.assertThat(compilation.errors()).hasSize(2);
    }

    @Test
    @DisplayName("of one record type map with one group spread and the other nested")
    void followed() throws ReflectiveOperationException {
      RuntimeCompilationHelper.CompiledResult result =
          compileFollowed(
              """
              record Address(String street, String city) {}
              record AddressDto(String street, String city) {}
              @GenerateMapping
              interface AddressMapping extends MappingSpec<Address, AddressDto> {}

              record Moves(String name, Address home, Address work) {}
              record MovesDto(String name, String street, String city, AddressDto work) {}
              @GenerateMapping
              interface MovesMapping extends MappingSpec<Moves, MovesDto> {
                @Flatten Address home();
              }

              final class Probe {
                static Object moves() {
                  MovesDto dto =
                      new MovesDto("Ada", "1 Road", "Leeds", new AddressDto("2 Street", "York"));
                  return MovesMappingImpl.INSTANCE
                      .parse(dto)
                      .map(moves -> moves.home().street() + "/" + moves.work().street());
                }
              }
              """);
      assertThatValidated(probe(result, "moves")).hasValue("1 Road/2 Street");
    }
  }

  @Nested
  @DisplayName("a PATCH bean whose constructor the Impl cannot call")
  class UnreachablePatchConstructor {

    @Test
    @DisplayName("is accepted, since the sparse tier only reads it, and a builder stays its writer")
    void accepted() throws ReflectiveOperationException {
      RuntimeCompilationHelper.CompiledResult result =
          compileFollowed(
              """
              record Contact(String name, String email) {}
              class ContactPatch {
                private String name;
                private String email;
                private ContactPatch() {}
                static ContactPatch named(String name) {
                  ContactPatch patch = new ContactPatch();
                  patch.setName(name);
                  return patch;
                }
                public String getName() { return name; }
                public void setName(String name) { this.name = name; }
                public String getEmail() { return email; }
                public void setEmail(String email) { this.email = email; }
              }
              @GenerateMapping
              interface ContactUpdate extends UpdateSpec<Contact, ContactPatch> {}

              // A builder writes every property, whatever setters the bean also carries.
              final class BuiltPatch {
                private final String name;
                private final String email;
                private BuiltPatch(String name, String email) {
                  this.name = name;
                  this.email = email;
                }
                public static Builder builder() { return new Builder(); }
                public String getName() { return name; }
                public String getEmail() { return email; }
                public void setName(String ignored) {}
                public static final class Builder {
                  private String name;
                  private String email;
                  public Builder name(String name) { this.name = name; return this; }
                  public Builder email(String email) { this.email = email; return this; }
                  public BuiltPatch build() { return new BuiltPatch(name, email); }
                }
              }
              @GenerateMapping
              interface BuiltUpdate extends UpdateSpec<Contact, BuiltPatch> {}

              final class ListsPatch {
                private final List<String> tags;
                private ListsPatch(List<String> tags) { this.tags = tags; }
                public static Builder builder() { return new Builder(); }
                public List<String> getTags() { return tags; }
                public static final class Builder {
                  private List<String> tags;
                  public Builder tags(List<String> tags) { this.tags = tags; return this; }
                  public ListsPatch build() { return new ListsPatch(tags); }
                }
              }
              record Tagged(List<String> tags) {}
              @GenerateMapping
              interface ListsUpdate extends UpdateSpec<Tagged, ListsPatch> {}

              final class Probe {
                static Object named() {
                  return ContactUpdateImpl.INSTANCE
                      .updateFrom(ContactPatch.named("Grace"))
                      .apply(new Contact("Ada", "ada@example.com"));
                }

                static Object built() {
                  return BuiltUpdateImpl.INSTANCE
                      .updateFrom(BuiltPatch.builder().email("grace@example.com").build())
                      .apply(new Contact("Ada", "ada@example.com"));
                }
              }
              """);
      // the sent property lands, and the omitted one keeps its value
      assertThatValidated(probe(result, "named"))
          .hasValueSatisfying(
              contact -> contact.toString().equals("Contact[name=Grace, email=ada@example.com]"),
              "the patched contact");
      assertThatValidated(probe(result, "built"))
          .hasValueSatisfying(
              contact -> contact.toString().equals("Contact[name=Ada, email=grace@example.com]"),
              "the patched contact");
    }
  }

  @Nested
  @DisplayName("a sparse lookup only a one-directional spec could serve")
  class SparseOneDirectional {

    @Test
    @DisplayName("names the spec and what it lacks, for a property and for a container's elements")
    void refused() {
      Compilation compilation =
          compile(
              """
              record Address(String street) {}
              class AddressBean {
                private String street;
                public void setStreet(String street) { this.street = street; }
              }
              @GenerateMapping
              interface AddressMapping extends MappingSpec<Address, AddressBean> {}

              record User(Address address) {}
              class UserPatch {
                private AddressBean address;
                public AddressBean getAddress() { return address; }
                public void setAddress(AddressBean address) { this.address = address; }
              }
              @GenerateMapping
              interface UserUpdate extends UpdateSpec<User, UserPatch> {}

              record Household(List<Address> addresses) {}
              class HouseholdPatch {
                private List<AddressBean> addresses;
                public List<AddressBean> getAddresses() { return addresses; }
                public void setAddresses(List<AddressBean> addresses) { this.addresses = addresses; }
              }
              @GenerateMapping
              interface HouseholdUpdate extends UpdateSpec<Household, HouseholdPatch> {}
              """);
      assertThat(compilation).failed();
      assertThat(compilation)
          .hadErrorContaining(
              "'AddressMapping' maps this pair but is build-only (no parse), so it cannot be nested"
                  + " in a sparse update, which parses what it reads.");
      // No spec is nested for a container's elements, whatever it lacks: a leaf calls its Impl.
      assertThat(compilation)
          .hadErrorContaining(
              "No spec is nested for a container's elements here, but an element leaf may delegate"
                  + " to one's Impl. 'AddressMapping' maps this pair but is build-only (no parse),"
                  + " so it cannot back that leaf, which parses what it reads.");
    }
  }

  @Nested
  @DisplayName("an element-mapped spec nested where its leaves have no source")
  class ElementMappedNesting {

    private static final String BOX =
        """
        record Box<T, U, X>(T first, U second, X tag) {}
        record BoxDto<TD, UD, X>(TD first, UD second, X tag) {}
        @GenerateMapping
        interface CodecBox<T, TD, U, UD, X> extends MappingSpec<Box<T, U, X>, BoxDto<TD, UD, X>> {
          ValidatedPrism<TD, T> first();
          ValidatedPrism<UD, U> second();
        }
        record Holder(Box<UUID, Integer, Long> box) {}
        record HolderDto(BoxDto<String, String, Long> box) {}
        record GenericHolder<A>(Box<A, Integer, Long> box) {}
        record GenericHolderDto<Q>(BoxDto<Q, String, Long> box) {}
        record TaggedHolder<Y>(Box<UUID, Integer, Y> box) {}
        record TaggedHolderDto<Y>(BoxDto<String, String, Y> box) {}

        record Wrap<T>(T value) {}
        record WrapDto<TD>(TD value) {}
        @GenerateMapping
        interface WrapMapping<T, TD> extends MappingSpec<Wrap<T>, WrapDto<TD>> {
          ValidatedPrism<TD, T> value();
        }
        record Customer(String name) {}
        record CustomerDto(String name) {}
        record Account(Wrap<Customer> owner) {}
        record AccountDto(WrapDto<CustomerDto> owner) {}
        record Ticket(Wrap<UUID> id) {}
        record TicketDto(WrapDto<String> id) {}
        """;

    private static final String WHOLE_LEAF =
        "default ValidatedPrism<com.example.BoxDto<java.lang.String, java.lang.String,"
            + " java.lang.Long>, com.example.Box<java.util.UUID, java.lang.Integer, java.lang.Long>>"
            + " box()";

    private static final String TAGGED_LEAF =
        "default ValidatedPrism<com.example.BoxDto<java.lang.String, java.lang.String, Y>,"
            + " com.example.Box<java.util.UUID, java.lang.Integer, Y>> box()";

    private static final String ABSTRACT_LEAF =
        "ValidatedPrism<com.example.BoxDto<Q, java.lang.String, java.lang.Long>,"
            + " com.example.Box<A, java.lang.Integer, java.lang.Long>> box();";

    @Test
    @DisplayName("offers the leaf that element-mapped spec can take, and a spec only for records")
    void refused() {
      Compilation compilation =
          compile(
              BOX
                  + """
                  @GenerateMapping
                  interface HolderMapping extends MappingSpec<Holder, HolderDto> {}

                  @GenerateMapping
                  interface NearHolderMapping extends MappingSpec<Holder, HolderDto> {
                    default ValidatedPrism<String, UUID> box() { return StandardCodecs.uuid(); }
                  }

                  @GenerateMapping
                  interface AccountMapping extends MappingSpec<Account, AccountDto> {}

                  @GenerateMapping
                  interface TicketMapping extends MappingSpec<Ticket, TicketDto> {}

                  @GenerateMapping
                  interface GenericHolderMapping<A, Q>
                      extends MappingSpec<GenericHolder<A>, GenericHolderDto<Q>> {}

                  @GenerateMapping
                  interface TaggedHolderMapping<Y>
                      extends MappingSpec<TaggedHolder<Y>, TaggedHolderDto<Y>> {}
                  """);
      assertThat(compilation).failed();
      assertThat(compilation)
          .hadErrorContaining(
              "'CodecBox' has 2 leaves, and a leaf on this spec named after the component can"
                  + " stand in only for a single-leaf mapping, so each prism must come from another"
                  + " mapping, here or in a dependency compiled with hkj-processor on its processor"
                  + " path.");
      // no leaf names the tag, so javac could not infer it from the prisms: the line writes it
      assertThat(compilation)
          .hadErrorContaining(
              "Declare '"
                  + WHOLE_LEAF
                  + "' on this spec, returning 'com.example.CodecBoxImpl.<java.util.UUID,"
                  + " java.lang.String, java.lang.Integer, java.lang.String,"
                  + " java.lang.Long>of(...).asValidatedPrism()' with one ValidatedPrism per leaf,"
                  + " in the order 'first', 'second'.");
      // over the using spec's own variables the leaf is abstract, which no body returns from
      assertThat(compilation).hadErrorContaining("Declare '" + ABSTRACT_LEAF + "' on this spec.");
      // a variable the elements leave alone passes through the composition, so the leaf has a body
      assertThat(compilation)
          .hadErrorContaining(
              "Declare '"
                  + TAGGED_LEAF
                  + "' on this spec, returning 'com.example.CodecBoxImpl.<java.util.UUID,"
                  + " java.lang.String, java.lang.Integer, java.lang.String,"
                  + " Y>of(...).asValidatedPrism()' with one ValidatedPrism per leaf, in the order"
                  + " 'first', 'second'.");
      // a leaf already named after the component is replaced, since the spec cannot hold both
      assertThat(compilation)
          .hadErrorContaining("Replace 'box()' with '" + WHOLE_LEAF + "' on this spec");
      // the box itself has the several leaves, which the reason has said already
      Assertions.assertThat(compilation.errors().toString())
          .doesNotContain("One leaf named after the component");
      // a single leaf takes the leaf named after the component, and a record pair a spec
      assertThat(compilation)
          .hadErrorContaining(
              "Declare 'default ValidatedPrism<com.example.CustomerDto, com.example.Customer>"
                  + " owner()' on this spec, or map com.example.CustomerDto to com.example.Customer"
                  + " with its own @GenerateMapping spec.");
      assertThat(compilation)
          .hadErrorContaining(
              "Declare 'default ValidatedPrism<java.lang.String, java.util.UUID> id()' on this"
                  + " spec.");
      Assertions.assertThat(compilation.errors()).hasSize(6);
    }

    @Test
    @DisplayName(
        "an element pair whose wildcard bound names a variable is offered an abstract leaf")
    void wildcardElementPairIsOpen() {
      Compilation compilation =
          compile(
              """
              record Box<T, U, X>(List<? extends T> first, U second, X tag) {}
              record BoxDto<TD, UD, X>(List<? extends TD> first, UD second, X tag) {}
              @GenerateMapping
              interface CodecBox<T, TD, U, UD, X> extends MappingSpec<Box<T, U, X>, BoxDto<TD, UD, X>> {
                ValidatedPrism<List<? extends TD>, List<? extends T>> first();
                ValidatedPrism<UD, U> second();
              }
              record Holder<Y>(Box<Y, Integer, Long> box) {}
              record HolderDto<Y>(BoxDto<String, String, Long> box) {}
              @GenerateMapping
              interface HolderMapping<Y> extends MappingSpec<Holder<Y>, HolderDto<Y>> {}
              """);
      assertThat(compilation).failed();
      // no body can convert List<? extends String> into List<? extends Y> for every Y
      assertThat(compilation)
          .hadErrorContaining(
              "Declare 'ValidatedPrism<com.example.BoxDto<java.lang.String, java.lang.String,"
                  + " java.lang.Long>, com.example.Box<Y, java.lang.Integer, java.lang.Long>>"
                  + " box();' on this spec.");
    }

    @Test
    @DisplayName("each line it offers composes the Impl")
    void followed() throws ReflectiveOperationException {
      RuntimeCompilationHelper.CompiledResult result =
          compileFollowed(
              BOX
                  + """
                  @GenerateMapping
                  interface HolderMapping extends MappingSpec<Holder, HolderDto> {
                    %s {
                      return CodecBoxImpl
                          .<java.util.UUID, java.lang.String, java.lang.Integer, java.lang.String,
                              java.lang.Long>of(
                              StandardCodecs.uuid(), StandardCodecs.intFromString())
                          .asValidatedPrism();
                    }
                  }

                  @GenerateMapping
                  interface CustomerMapping extends MappingSpec<Customer, CustomerDto> {}
                  @GenerateMapping
                  interface AccountMapping extends MappingSpec<Account, AccountDto> {}

                  @GenerateMapping
                  interface TicketMapping extends MappingSpec<Ticket, TicketDto> {
                    default ValidatedPrism<java.lang.String, java.util.UUID> id() {
                      return StandardCodecs.uuid();
                    }
                  }

                  @GenerateMapping
                  interface GenericHolderMapping<A, Q>
                      extends MappingSpec<GenericHolder<A>, GenericHolderDto<Q>> {
                    %s
                  }

                  @GenerateMapping
                  interface TaggedHolderMapping<Y>
                      extends MappingSpec<TaggedHolder<Y>, TaggedHolderDto<Y>> {
                    %s {
                      return CodecBoxImpl.<UUID, String, Integer, String, Y>of(
                              StandardCodecs.uuid(), StandardCodecs.intFromString())
                          .asValidatedPrism();
                    }
                  }

                  final class Probe {
                    static Object holder() {
                      return HolderMappingImpl.INSTANCE.parse(
                          new HolderDto(new BoxDto<>("nope", "4", 7L)));
                    }

                    static Object genericHolder() {
                      return GenericHolderMappingImpl.<UUID, String>of(
                              CodecBoxImpl.<UUID, String, Integer, String, Long>of(
                                      StandardCodecs.uuid(), StandardCodecs.intFromString())
                                  .asValidatedPrism())
                          .parse(new GenericHolderDto<>(new BoxDto<>("nope", "4", 7L)));
                    }

                    static Object taggedHolder() {
                      return TaggedHolderMappingImpl.<Long>instance()
                          .parse(new TaggedHolderDto<>(new BoxDto<>("nope", "4", 7L)));
                    }
                  }
                  """
                      .formatted(WHOLE_LEAF, ABSTRACT_LEAF, TAGGED_LEAF));
      assertThatValidated(probe(result, "holder")).hasFieldErrors("box.first: " + UUID_ERROR);
      assertThatValidated(probe(result, "genericHolder"))
          .hasFieldErrors("box.first: " + UUID_ERROR);
      assertThatValidated(probe(result, "taggedHolder")).hasFieldErrors("box.first: " + UUID_ERROR);
    }

    private static final String DUPLICATED =
        """
        @GenerateMapping
        interface CustomerMapping extends MappingSpec<Customer, CustomerDto> {}
        @GenerateMapping
        interface OtherCustomerMapping extends MappingSpec<Customer, CustomerDto> {}
        """;

    @Test
    @DisplayName(
        "an ambiguous element pair is offered a leaf only where the spec's one leaf reads it")
    void ambiguousElementPair() {
      Compilation single =
          compile(
              BOX
                  + DUPLICATED
                  + """
                  @GenerateMapping
                  interface AccountMapping extends MappingSpec<Account, AccountDto> {}
                  record Kit(Box<Wrap<Customer>, Wrap<Customer>, Long> kit) {}
                  record KitDto(BoxDto<WrapDto<CustomerDto>, WrapDto<CustomerDto>, Long> kit) {}
                  @GenerateMapping
                  interface KitMapping extends MappingSpec<Kit, KitDto> {}
                  """);
      assertThat(single).failed();
      // the wrap inside the kit's box has one leaf too, whatever the box has
      for (String component : List.of("owner", "kit")) {
        assertThat(single)
            .hadErrorContaining(
                "Add the leaf 'default ValidatedPrism<com.example.CustomerDto,"
                    + " com.example.Customer> "
                    + component
                    + "()' delegating to the spec you want, or remove the duplicate spec.");
      }

      // one leaf named 'box' cannot say which of the two it stands in for, so it is not read
      Compilation several =
          compile(
              BOX
                  + DUPLICATED
                  + """
                  record Pair(Box<Customer, Customer, Long> box) {}
                  record PairDto(BoxDto<CustomerDto, CustomerDto, Long> box) {}
                  @GenerateMapping
                  interface PairMapping extends MappingSpec<Pair, PairDto> {}
                  record Bale(Wrap<Box<Customer, Customer, Long>> bale) {}
                  record BaleDto(WrapDto<BoxDto<CustomerDto, CustomerDto, Long>> bale) {}
                  @GenerateMapping
                  interface BaleMapping extends MappingSpec<Bale, BaleDto> {}
                  record Kit(Box<Wrap<UUID>, Wrap<Customer>, Long> kit) {}
                  record KitDto(BoxDto<WrapDto<String>, WrapDto<CustomerDto>, Long> kit) {}
                  @GenerateMapping
                  interface KitMapping extends MappingSpec<Kit, KitDto> {
                    default ValidatedPrism<String, UUID> kit() { return StandardCodecs.uuid(); }
                  }
                  """);
      assertThat(several).failed();
      // and the kit's leaf supplies its first pair already
      Assertions.assertThat(several.errors()).hasSize(3);
      assertThat(several)
          .hadErrorContaining(
              "field 'box' matches more than one mapping spec: [CustomerMapping,"
                  + " OtherCustomerMapping].");
      assertThat(several)
          .hadErrorContaining("the choice would be arbitrary. Remove the duplicate spec.");
      Assertions.assertThat(several.errors().toString()).doesNotContain("Add the leaf");
    }

    private static final String NESTED_BOXES =
        """
        record Crate(Box<Box<UUID, Integer, Long>, Customer, Long> box) {}
        record CrateDto(BoxDto<BoxDto<String, String, Long>, CustomerDto, Long> box) {}
        record Parcel(Wrap<Box<UUID, Integer, Long>> box) {}
        record ParcelDto(WrapDto<BoxDto<String, String, Long>> box) {}
        @GenerateMapping
        interface CustomerMapping extends MappingSpec<Customer, CustomerDto> {}
        """;

    private static final String CRATE_LEAF =
        "default ValidatedPrism<com.example.BoxDto<com.example.BoxDto<java.lang.String,"
            + " java.lang.String, java.lang.Long>, com.example.CustomerDto, java.lang.Long>,"
            + " com.example.Box<com.example.Box<java.util.UUID, java.lang.Integer,"
            + " java.lang.Long>, com.example.Customer, java.lang.Long>> box()";

    @Test
    @DisplayName(
        "a composition within another is offered the leaf over the nearest pair read for it")
    void refusedWithinAnother() {
      Compilation compilation =
          compile(
              BOX
                  + NESTED_BOXES
                  + """
                  @GenerateMapping
                  interface CrateMapping extends MappingSpec<Crate, CrateDto> {}
                  @GenerateMapping
                  interface ParcelMapping extends MappingSpec<Parcel, ParcelDto> {}
                  """);
      assertThat(compilation).failed();
      // the outer box has two leaves, so only a leaf over the whole of it is read
      assertThat(compilation)
          .hadErrorContaining(
              "Declare '"
                  + CRATE_LEAF
                  + "' on this spec, returning 'com.example.CodecBoxImpl.<com.example.Box<"
                  + "java.util.UUID, java.lang.Integer, java.lang.Long>, com.example.BoxDto<"
                  + "java.lang.String, java.lang.String, java.lang.Long>, com.example.Customer,"
                  + " com.example.CustomerDto, java.lang.Long>of(...).asValidatedPrism()' with one"
                  + " ValidatedPrism per leaf, in the order 'first', 'second'.");
      // the wrap has one leaf, so a leaf over the box it holds is
      assertThat(compilation)
          .hadErrorContaining(
              "Declare '"
                  + WHOLE_LEAF
                  + "' on this spec, returning 'com.example.CodecBoxImpl.<java.util.UUID,");
      Assertions.assertThat(compilation.errors()).hasSize(2);

      String box =
          """
          CodecBoxImpl.<UUID, String, Integer, String, Long>of(
                  StandardCodecs.uuid(), StandardCodecs.intFromString())
              .asValidatedPrism()
          """;
      compileFollowed(
          BOX
              + NESTED_BOXES
              + """
                      @GenerateMapping
                      interface CrateMapping extends MappingSpec<Crate, CrateDto> {
                        %s {
                          return CodecBoxImpl
                              .<Box<UUID, Integer, Long>, BoxDto<String, String, Long>, Customer,
                                  CustomerDto, Long>of(
                                  %s, CustomerMappingImpl.INSTANCE.asValidatedPrism())
                              .asValidatedPrism();
                        }
                      }
                      @GenerateMapping
                      interface ParcelMapping extends MappingSpec<Parcel, ParcelDto> {
                        %s {
                          return %s;
                        }
                      }
                      """
                  .formatted(CRATE_LEAF, box, WHOLE_LEAF, box));
    }

    @Test
    @DisplayName("a spec that maps itself is offered the leaf over the nearest pair read for it")
    void selfCovering() {
      Compilation compilation =
          compile(
              BOX
                  + """
                  record Chain<T>(T value, Chain<T> next) {}
                  record ChainDto<TD>(TD value, ChainDto<TD> next) {}
                  @GenerateMapping
                  interface ChainMapping<T, TD> extends MappingSpec<Chain<T>, ChainDto<TD>> {
                    ValidatedPrism<TD, T> value();
                    ValidatedPrism<ChainDto<TD>, Chain<T>> next();
                  }
                  @GenerateMapping
                  interface CustomerMapping extends MappingSpec<Customer, CustomerDto> {}
                  record Queue(Chain<Customer> head) {}
                  record QueueDto(ChainDto<CustomerDto> head) {}
                  @GenerateMapping
                  interface QueueMapping extends MappingSpec<Queue, QueueDto> {}
                  record Rack(Box<Chain<Customer>, Customer, Long> box) {}
                  record RackDto(BoxDto<ChainDto<CustomerDto>, CustomerDto, Long> box) {}
                  @GenerateMapping
                  interface RackMapping extends MappingSpec<Rack, RackDto> {}
                  """);
      assertThat(compilation).failed();
      assertThat(compilation)
          .hadErrorContaining(
              "field 'head' nests the element-mapped 'ChainMapping', which maps itself: resolving"
                  + " its leaf returns to the pair (com.example.Chain<com.example.Customer>,"
                  + " com.example.ChainDto<com.example.CustomerDto>).");
      assertThat(compilation)
          .hadErrorContaining(
              "Declare 'default ValidatedPrism<com.example.ChainDto<com.example.CustomerDto>,"
                  + " com.example.Chain<com.example.Customer>> head()' on this spec, which breaks the"
                  + " cycle, or map the element with a non-recursive spec.");
      // a leaf over the chain is not read inside the box, which has two leaves
      assertThat(compilation)
          .hadErrorContaining(
              "Declare 'default ValidatedPrism<com.example.BoxDto<"
                  + "com.example.ChainDto<com.example.CustomerDto>, com.example.CustomerDto,"
                  + " java.lang.Long>, com.example.Box<com.example.Chain<com.example.Customer>,"
                  + " com.example.Customer, java.lang.Long>> box()' on this spec,");
      Assertions.assertThat(compilation.errors()).hasSize(2);
    }

    private static final String GROWING =
        """
        record Turn<T>(Turn<T[]> next) {}
        record TurnDto<TD>(TurnDto<TD[]> next) {}
        @GenerateMapping
        interface TurnMapping<T, TD> extends MappingSpec<Turn<T>, TurnDto<TD>> {
          ValidatedPrism<TurnDto<TD[]>, Turn<T[]>> next();
        }
        record Rack(Box<Turn<UUID>, UUID, Long> box) {}
        record RackDto(BoxDto<TurnDto<String>, String, Long> box) {}
        record Spool(Turn<UUID> turn) {}
        record SpoolDto(TurnDto<String> turn) {}
        """;

    @Test
    @DisplayName("a spec that maps itself at a larger pair every time is offered the same leaf")
    void growing() {
      Compilation compilation =
          compile(
              BOX
                  + GROWING
                  + """
                  @GenerateMapping
                  interface SpoolMapping extends MappingSpec<Spool, SpoolDto> {}
                  @GenerateMapping
                  interface RackMapping extends MappingSpec<Rack, RackDto> {}
                  record Reel(Wrap<Turn<UUID>> reel) {}
                  record ReelDto(WrapDto<TurnDto<String>> reel) {}
                  @GenerateMapping
                  interface ReelMapping extends MappingSpec<Reel, ReelDto> {}
                  record Coil<A>(Turn<A> coil) {}
                  record CoilDto<Q>(TurnDto<Q> coil) {}
                  @GenerateMapping
                  interface CoilMapping<A, Q> extends MappingSpec<Coil<A>, CoilDto<Q>> {}
                  record Kit(Box<Wrap<UUID>, Wrap<Turn<UUID>>, Long> kit) {}
                  record KitDto(BoxDto<WrapDto<String>, WrapDto<TurnDto<String>>, Long> kit) {}
                  @GenerateMapping
                  interface KitMapping extends MappingSpec<Kit, KitDto> {
                    default ValidatedPrism<String, UUID> kit() { return StandardCodecs.uuid(); }
                  }
                  """);
      assertThat(compilation).failed();
      // the wrap around the turn is smaller too, but it is the turn that comes back
      assertThat(compilation)
          .hadErrorContaining(
              "field 'reel' nests the element-mapped 'TurnMapping', which maps itself");
      assertThat(compilation)
          .hadErrorContaining(
              "field 'turn' nests the element-mapped 'TurnMapping', which maps itself: resolving"
                  + " its leaf for the pair (com.example.Turn<java.util.UUID>,"
                  + " com.example.TurnDto<java.lang.String>) comes back to it with a larger pair"
                  + " every time.");
      String leaf =
          "default ValidatedPrism<com.example.TurnDto<java.lang.String>,"
              + " com.example.Turn<java.util.UUID>> turn()";
      assertThat(compilation)
          .hadErrorContaining(
              "Declare '" + leaf + "' on this spec, which breaks the cycle, or map the element");
      // a leaf over the turn is not read inside the box, which has two leaves
      assertThat(compilation)
          .hadErrorContaining(
              "Declare 'default ValidatedPrism<com.example.BoxDto<"
                  + "com.example.TurnDto<java.lang.String>, java.lang.String, java.lang.Long>,"
                  + " com.example.Box<com.example.Turn<java.util.UUID>, java.util.UUID,"
                  + " java.lang.Long>> box()' on this spec,");
      // over the using spec's own variables the leaf is abstract
      assertThat(compilation)
          .hadErrorContaining(
              "Declare 'ValidatedPrism<com.example.TurnDto<Q>, com.example.Turn<A>> coil();' on"
                  + " this spec, which breaks the cycle,");
      // the kit's leaf supplies its first pair, so one over the turn cannot take its place
      assertThat(compilation)
          .hadErrorContaining(
              "Replace 'kit()' with 'default ValidatedPrism<com.example.BoxDto<com.example.WrapDto<"
                  + "java.lang.String>, com.example.WrapDto<com.example.TurnDto<java.lang.String>>,"
                  + " java.lang.Long>,");
      Assertions.assertThat(compilation.errors()).hasSize(5);

      compileFollowed(BOX + GROWING + spool(leaf));
    }

    @Test
    @DisplayName("a leaf some levels down ends a growing recursion, which is then composed")
    void growingEndsAtALeaf() {
      compileFollowed(
          BOX
              + GROWING
              + spool(
                  "default ValidatedPrism<TurnDto<String%1$s>, Turn<UUID%1$s>> turn()"
                      .formatted("[]".repeat(6))));
    }

    @Test
    @DisplayName("a leaf that supplies another element pair is replaced by one over them all")
    void oneLeafForSeveralPairs() {
      Compilation compilation =
          compile(
              BOX
                  + """
                  record Pack(Box<Wrap<Box<Wrap<UUID>, Wrap<Integer>, Long>>, Wrap<UUID>, Long> box) {}
                  record PackDto(
                      BoxDto<WrapDto<BoxDto<WrapDto<String>, WrapDto<String>, Long>>,
                          WrapDto<String>, Long> box) {}
                  @GenerateMapping
                  interface PackMapping extends MappingSpec<Pack, PackDto> {
                    default String box(String prefix) { return prefix; }
                    default ValidatedPrism<String, UUID> box() { return StandardCodecs.uuid(); }
                  }
                  record Bundle<A>(Box<Wrap<A>, Wrap<Integer>, Long> bundle) {}
                  record BundleDto<Q>(BoxDto<WrapDto<Q>, WrapDto<String>, Long> bundle) {}
                  @GenerateMapping
                  interface BundleMapping<A, Q> extends MappingSpec<Bundle<A>, BundleDto<Q>> {
                    ValidatedPrism<Q, A> bundle();
                  }
                  record Tin(Box<Wrap<Customer>, Wrap<Integer>, Long> tin) {}
                  record TinDto(BoxDto<WrapDto<CustomerDto>, WrapDto<String>, Long> old) {}
                  @GenerateMapping
                  interface TinMapping extends MappingSpec<Tin, TinDto> {
                    @MapField(to = "old") Box<Wrap<Customer>, Wrap<Integer>, Long> tin();
                  }
                  @GenerateMapping
                  interface CustomerMapping extends MappingSpec<Customer, CustomerDto> {}
                  """);
      assertThat(compilation).failed();
      // the inner box's leaf would leave the outer one's second pair without its prism
      String inner =
          "com.example.%s<com.example.%s<java.lang.String>, com.example.%s<java.lang.%s>,"
              + " java.lang.Long>";
      assertThat(compilation)
          .hadErrorContaining(
              "the element pair (java.lang.Integer, java.lang.String) for its leaf 'value' has no"
                  + " mapping.");
      assertThat(compilation)
          .hadErrorContaining(
              "One leaf named after the component cannot supply every leaf of 'CodecBox', so a leaf"
                  + " on this spec has to be over that mapping's whole pair.");
      assertThat(compilation)
          .hadErrorContaining(
              "Replace 'box()' with 'default ValidatedPrism<com.example.BoxDto<com.example.WrapDto<"
                  + inner.formatted("BoxDto", "WrapDto", "WrapDto", "String")
                  + ">, com.example.WrapDto<java.lang.String>, java.lang.Long>,");
      assertThat(compilation)
          .hadErrorContaining(
              "Replace 'bundle()' with 'ValidatedPrism<com.example.BoxDto<com.example.WrapDto<Q>,");
      // a rename supplies no pair, so the leaf that carries it on needs only the one
      assertThat(compilation)
          .hadErrorContaining(
              "Replace 'tin()' with '@MapField(to = \"old\") default"
                  + " ValidatedPrism<java.lang.String, java.lang.Integer> tin()'");
      Assertions.assertThat(compilation.errors()).hasSize(3);
    }

    private static String spool(String leaf) {
      return """
          @GenerateMapping
          interface SpoolMapping extends MappingSpec<Spool, SpoolDto> {
            %s {
              throw new UnsupportedOperationException();
            }
          }
          """
          .formatted(leaf);
    }
  }

  @Nested
  @DisplayName("a sealed pair with a subtype dispatch cannot delegate")
  class UndispatchableSubtype {

    @Test
    @DisplayName("names every such subtype as not supported yet, never asking for a spec")
    void refused() {
      Compilation compilation =
          compile(
              """
              sealed interface Node permits Leaf, Fixed, Branch {}
              record Leaf<T>(T value) implements Node {}
              enum Fixed implements Node { ONE }
              record Branch(String label) implements Node {}
              sealed interface NodeDto permits LeafDto, BranchDto {}
              record LeafDto<T>(T value) implements NodeDto {}
              record BranchDto(String label) implements NodeDto {}
              @GenerateMapping
              interface LeafMapping<T> extends MappingSpec<Leaf<T>, LeafDto<T>> {}
              @GenerateMapping
              interface NodeMapping extends MappingSpec<Node, NodeDto> {}

              sealed interface Shape permits Open, Poly, Solid {}
              non-sealed interface Open extends Shape {}
              abstract non-sealed class Poly implements Shape {}
              final class Solid implements Shape {}
              sealed interface ShapeDto permits OpenDto {}
              record OpenDto(String name) implements ShapeDto {}
              @GenerateMapping
              interface ShapeMapping extends MappingSpec<Shape, ShapeDto> {}

              sealed interface Tone permits Warm {}
              record Warm(String name) implements Tone {}
              sealed interface ToneDto permits WarmDto {}
              enum WarmDto implements ToneDto { RED }
              @GenerateMapping
              interface ToneMapping extends MappingSpec<Tone, ToneDto> {}
              """);
      assertThat(compilation).failed();
      assertThat(compilation)
          .hadErrorContaining(
              "permitted subtype 'com.example.Leaf<T>' of 'Node' is generic, which sealed"
                  + " dispatch does not support yet.");
      assertThat(compilation)
          .hadErrorContaining(
              "Declare 'Leaf' without type parameters, or drop this spec and map the pair with a"
                  + " hand-written ValidatedPrism<NodeDto, Node> leaf wherever it nests.");
      // every such subtype of a pair is named in the one compilation, on both sides
      assertThat(compilation)
          .hadErrorContaining(
              "permitted subtype 'com.example.Fixed' of 'Node' is an enum, which sealed dispatch"
                  + " does not support yet.");
      assertThat(compilation)
          .hadErrorContaining("permitted subtype 'com.example.LeafDto<T>' of 'NodeDto' is generic");
      assertThat(compilation)
          .hadErrorContaining(
              "permitted subtype 'com.example.Open' of 'Shape' is an interface that is not"
                  + " sealed");
      assertThat(compilation)
          .hadErrorContaining(
              "Declare 'Open' as a sealed interface, mapped by a sealed spec of its own, or as a"
                  + " record");
      assertThat(compilation)
          .hadErrorContaining(
              "permitted subtype 'com.example.Poly' of 'Shape' is an abstract class");
      assertThat(compilation)
          .hadErrorContaining("permitted subtype 'com.example.Solid' of 'Shape' is a class");
      assertThat(compilation).hadErrorContaining("Declare 'Solid' as a record");
      assertThat(compilation)
          .hadErrorContaining(
              "a spec maps only a record or a sealed interface, or on the wire side a bean.");
      Assertions.assertThat(compilation.errors().toString()).doesNotContain("has no mapping spec");
      Assertions.assertThat(compilation.errors()).hasSize(7);
    }

    @Test
    @DisplayName(
        "declared as it offers, and beside a sealed interface or a bean, a subtype dispatches")
    void followed() throws ReflectiveOperationException {
      RuntimeCompilationHelper.CompiledResult result =
          compileFollowed(
              """
              sealed interface Node permits Leaf, Branch {}
              record Leaf(String value) implements Node {}
              record Branch(String label) implements Node {}
              sealed interface NodeDto permits LeafDto, BranchDto {}
              record LeafDto(String value) implements NodeDto {}
              record BranchDto(String label) implements NodeDto {}
              @GenerateMapping
              interface LeafMapping extends MappingSpec<Leaf, LeafDto> {}
              @GenerateMapping
              interface BranchMapping extends MappingSpec<Branch, BranchDto> {}
              @GenerateMapping
              interface NodeMapping extends MappingSpec<Node, NodeDto> {}

              sealed interface Animal permits Pet, Wild {}
              sealed interface Pet extends Animal permits Dog {}
              record Dog(String name) implements Pet {}
              record Wild(String name) implements Animal {}
              sealed interface AnimalDto permits PetDto, WildDto {}
              sealed interface PetDto extends AnimalDto permits DogDto {}
              record DogDto(String name) implements PetDto {}
              final class WildDto implements AnimalDto {
                private String name;
                public String getName() { return name; }
                public void setName(String name) { this.name = name; }
              }
              @GenerateMapping
              interface DogMapping extends MappingSpec<Dog, DogDto> {}
              @GenerateMapping
              interface PetMapping extends MappingSpec<Pet, PetDto> {}
              @GenerateMapping
              interface WildMapping extends MappingSpec<Wild, WildDto> {}
              @GenerateMapping
              interface AnimalMapping extends MappingSpec<Animal, AnimalDto> {}

              final class Probe {
                static Object wild() {
                  WildDto wild = new WildDto();
                  wild.setName("Wolf");
                  return AnimalMappingImpl.INSTANCE.parse(wild);
                }
              }
              """);
      assertThatValidated(probe(result, "wild"))
          .hasValueSatisfying(
              animal -> animal.toString().equals("Wild[name=Wolf]"), "the parsed wild animal");
    }
  }

  /**
   * A renamed component already has a method named after it, the one declaring the rename, so a
   * leaf offered for it replaces that method and carries the rename itself. Every line that spells
   * a declaration named after a component spells it so, and a component whose leaf exists is
   * renamed on the leaf.
   */
  @Nested
  @DisplayName("a renamed component")
  class RenamedComponent {

    @Test
    @DisplayName("is offered the leaf that keeps its rename, on every line that declares one")
    void refused() {
      Compilation compilation =
          compile(
              """
              import org.jspecify.annotations.NullMarked;

              record Email(String value) {}

              record Customer(String name, Email email) {}
              record CustomerDto(String name, String emailAddress) {}
              @GenerateMapping
              interface CustomerMapping extends MappingSpec<Customer, CustomerDto> {
                @MapField(to = "emailAddress")
                Email email();
              }

              interface GuestRenames {
                @MapField(to = "emailAddress")
                Email email();
              }
              record Guest(String name, Email email) {}
              record GuestDto(String name, String emailAddress) {}
              @GenerateMapping
              interface GuestMapping extends MappingSpec<Guest, GuestDto>, GuestRenames {}

              interface ClientRenames {
                @MapField(to = "mailbox")
                Email email();
              }
              record Client(String name, Email email) {}
              record ClientDto(String name, String email) {}
              @GenerateMapping
              interface ClientMapping extends MappingSpec<Client, ClientDto>, ClientRenames {}

              record Reader(Optional<String> nickname) {}
              record ReaderDto(String alias) {}
              @GenerateMapping
              interface ReaderMapping extends MappingSpec<Reader, ReaderDto> {
                @MapField(to = "alias")
                Optional<String> nickname();
              }

              record Subscriber(Optional<Email> email) {}
              record SubscriberDto(String emailAddress) {}
              @GenerateMapping
              interface SubscriberMapping extends MappingSpec<Subscriber, SubscriberDto> {
                @MapField(to = "emailAddress")
                Optional<Email> email();
              }

              record Tally(int count) {}
              record TallyDto(String total) {}
              @GenerateMapping
              interface TallyMapping extends MappingSpec<Tally, TallyDto> {
                @MapField(to = "total")
                int count();
              }

              record Account(String name, Email email) {}
              class AccountPatch {
                private String emailAddress;
                public String getEmailAddress() { return emailAddress; }
                public void setEmailAddress(String emailAddress) { this.emailAddress = emailAddress; }
              }
              @GenerateMapping
              interface AccountUpdate extends UpdateSpec<Account, AccountPatch> {
                @MapField(to = "emailAddress")
                Email email();
              }

              record Score(int points) {}
              class ScorePatch {
                private String tally;
                public String getTally() { return tally; }
                public void setTally(String tally) { this.tally = tally; }
              }
              @GenerateMapping
              interface ScoreUpdate extends UpdateSpec<Score, ScorePatch> {
                @MapField(to = "tally")
                int points();
              }

              record Mailing(List<Email> emails) {}
              record MailingDto(List<String> addresses) {}
              @GenerateMapping
              interface MailingMapping extends MappingSpec<Mailing, MailingDto> {
                @MapField(to = "addresses")
                List<Email> emails();
              }

              record Contact(String phone, Email inbox) {}
              record Member(String name, Contact contact) {}
              record MemberDto(String name, String phone, String inboxAddress) {}
              @GenerateMapping
              interface MemberMapping extends MappingSpec<Member, MemberDto> {
                @Flatten
                Contact contact();
                @MapField(to = "inboxAddress")
                Email inbox();
              }

              record Ids(Map<Locale, UUID> ids) {}
              record IdsDto(Map<String, String> identifiers) {}
              @GenerateMapping
              interface IdsMapping extends MappingSpec<Ids, IdsDto> {
                @MapKey("ids")
                default ValidatedPrism<String, Locale> idsKey() { return StandardCodecs.locale(); }
                @MapField(to = "identifiers")
                default ValidatedPrism<Map<String, String>, Map<Locale, UUID>> ids() {
                  throw new UnsupportedOperationException();
                }
              }

              record Notes(Map<Locale, String> notes) {}
              record NotesDto(Map<String, String> remarks) {}
              @GenerateMapping
              interface NotesMapping extends MappingSpec<Notes, NotesDto> {
                @MapKey("notes")
                default ValidatedPrism<String, Locale> notesKey() { return StandardCodecs.locale(); }
                @MapField(to = "remarks")
                default ValidatedPrism<Map<String, String>, Map<Locale, String>> notes() {
                  throw new UnsupportedOperationException();
                }
              }

              record Fan(Optional<Email> email) {}
              record FanDto(String emailAddress) {}
              @GenerateMapping
              interface FanMapping extends MappingSpec<Fan, FanDto> {
                @OptionalBridge
                @MapField(to = "emailAddress")
                Optional<Email> email();
              }

              record Years(Integer value) {}
              record Pupil(Optional<Years> age) {}
              record PupilDto(int years) {}
              @GenerateMapping
              interface PupilMapping extends MappingSpec<Pupil, PupilDto> {
                @OptionalBridge
                @MapField(to = "years")
                Optional<Years> age();
              }

              record Person(Optional<Years> age) {}
              class PersonBean {
                private int years;
                public int getYears() { return years; }
                public void setYears(int years) { this.years = years; }
              }
              @GenerateMapping
              interface PersonMapping extends MappingSpec<Person, PersonBean> {
                @MapField(to = "years")
                Optional<Years> age();
              }

              record Address(String street) {}
              record AddressDto(String street) {}
              @GenerateMapping
              interface AddressMapping extends MappingSpec<Address, AddressDto> {}
              @GenerateMapping
              interface PostalAddressMapping extends MappingSpec<Address, AddressDto> {}
              record Shipment(Address address) {}
              record ShipmentDto(AddressDto destination) {}
              @GenerateMapping
              interface ShipmentMapping extends MappingSpec<Shipment, ShipmentDto> {
                @MapField(to = "destination")
                Address address();
              }

              @NullMarked record Patron(Optional<String> nickname) {}
              @NullMarked record PatronDto(String alias) {}
              @GenerateMapping
              interface PatronMapping extends MappingSpec<Patron, PatronDto> {
                @OptionalBridge
                @MapField(to = "alias")
                Optional<String> nickname();
              }
              """);
      assertThat(compilation).failed();
      assertThat(compilation)
          .hadErrorContaining(
              "Found on Customer: [name, email]. Replace 'email()' with '@MapField(to ="
                  + " \"emailAddress\") default ValidatedPrism<java.lang.String,"
                  + " com.example.Email> email()'.");
      // an inherited rename is replaced where it is declared, since the spec cannot override
      // the marker with a leaf of another return type
      assertThat(compilation)
          .hadErrorContaining(
              "Replace 'email()' in 'GuestRenames' with '@MapField(to ="
                  + " \"emailAddress\") default ValidatedPrism<java.lang.String,"
                  + " com.example.Email> email()'.");
      // a wire calling the component by its own name leaves an inherited rename inert, and the
      // leaf replacing it in its mix-in keeps it for the specs whose wire it names
      assertThat(compilation)
          .hadErrorContaining(
              "Replace 'email()' in 'ClientRenames' with '@MapField(to ="
                  + " \"mailbox\") default ValidatedPrism<java.lang.String, com.example.Email>"
                  + " email()'.");
      assertThat(compilation)
          .hadErrorContaining(
              "Replace 'nickname()' with '@OptionalBridge @MapField(to = \"alias\")"
                  + " java.util.Optional<java.lang.String> nickname();', so an absent value reads"
                  + " as a null wire component and back. Or replace 'nickname()' with"
                  + " '@MapField(to = \"alias\") default ValidatedPrism<java.lang.String,"
                  + " java.util.Optional<java.lang.String>> nickname()'.");
      assertThat(compilation)
          .hadErrorContaining(
              "Replace 'email()' with '@OptionalBridge @MapField(to = \"emailAddress\")"
                  + " default ValidatedPrism<java.lang.String, com.example.Email> email()', a"
                  + " leaf over the ELEMENT types");
      assertThat(compilation)
          .hadErrorContaining(
              "declare 'Tally.count' as java.lang.Integer, and replace 'count()' with"
                  + " '@MapField(to = \"total\") default ValidatedPrism<java.lang.String,"
                  + " java.lang.Integer> count()'.");
      assertThat(compilation)
          .hadErrorContaining(
              "Replace 'email()' with a leaf '@MapField(to = \"emailAddress\") default"
                  + " ValidatedPrism<java.lang.String, com.example.Email> email()', or align the"
                  + " types.");
      assertThat(compilation)
          .hadErrorContaining(
              "declare 'Score.points' as java.lang.Integer and replace 'points()' with a leaf"
                  + " '@MapField(to = \"tally\") default ValidatedPrism<java.lang.String,"
                  + " java.lang.Integer> points()'.");
      assertThat(compilation)
          .hadErrorContaining(
              "Replace 'emails()' with '@MapField(to = \"addresses\") default"
                  + " ValidatedPrism<java.lang.String, com.example.Email> emails()', a leaf over"
                  + " the element types.");
      assertThat(compilation)
          .hadErrorContaining(
              "Replace 'inbox()' with '@MapField(to = \"inboxAddress\") default"
                  + " ValidatedPrism<java.lang.String, com.example.Email> inbox()'.");
      assertThat(compilation)
          .hadErrorContaining(
              "Replace 'ids()' with the value leaf '@MapField(to = \"identifiers\") default"
                  + " ValidatedPrism<java.lang.String, java.util.UUID> ids()'");
      // values that copy leave the rename a marker to stand on, restating the component
      assertThat(compilation)
          .hadErrorContaining(
              "Replace 'notes()' with the marker '@MapField(to = \"remarks\")"
                  + " java.util.Map<java.util.Locale, java.lang.String> notes();', so the keys"
                  + " convert through 'notesKey()' and the values copy");
      assertThat(compilation)
          .hadErrorContaining(
              "Declare '@OptionalBridge @MapField(to = \"emailAddress\") default"
                  + " ValidatedPrism<java.lang.String, com.example.Email> email()' as the"
                  + " component's only spec method, replacing any marker for it");
      assertThat(compilation)
          .hadErrorContaining(
              "Declare 'years' on 'PupilDto' as java.lang.Integer and add '@OptionalBridge"
                  + " @MapField(to = \"years\") default ValidatedPrism<java.lang.Integer,"
                  + " com.example.Years> age()', as the component's only spec method, to the"
                  + " spec.");
      assertThat(compilation)
          .hadErrorContaining(
              "Declare 'years' on 'PersonBean' as java.lang.Integer and add '@MapField(to ="
                  + " \"years\") default ValidatedPrism<java.lang.Integer, com.example.Years>"
                  + " age()', as the component's only spec method, to the spec.");
      assertThat(compilation)
          .hadErrorContaining(
              "Add the leaf '@MapField(to = \"destination\") default"
                  + " ValidatedPrism<com.example.AddressDto, com.example.Address> address()', as"
                  + " the component's only spec method, delegating to the spec you want");
      // the bridge leaves a marker that also renames, which stays as the rename's
      assertThat(compilation)
          .hadErrorContaining(
              "declare 'Patron.nickname' as String, dropping the Optional and the"
                  + " @OptionalBridge on its marker; or add '@MapField(to = \"alias\") default"
                  + " ValidatedPrism<java.lang.String, java.util.Optional<java.lang.String>>"
                  + " nickname()' to the spec in place of the marker");
      Assertions.assertThat(compilation.errors()).hasSize(17);
    }

    @Test
    @DisplayName("each line it offers renames and converts once followed")
    void followed() throws ReflectiveOperationException {
      RuntimeCompilationHelper.CompiledResult result =
          compileFollowed(
              """
              import org.jspecify.annotations.NullMarked;

              record Email(String value) {}
              final class Emails {
                static final ValidatedPrism<String, Email> EMAIL =
                    ValidatedPrism.of(
                        raw ->
                            raw.contains("@")
                                ? Validated.validNel(new Email(raw))
                                : Validated.invalidNel(FieldError.of("not an email address")),
                        Email::value);
                private Emails() {}
              }

              record Customer(String name, Email email) {}
              record CustomerDto(String name, String emailAddress) {}
              @GenerateMapping
              interface CustomerMapping extends MappingSpec<Customer, CustomerDto> {
                @MapField(to = "emailAddress") default ValidatedPrism<java.lang.String,
                    com.example.Email> email() { return Emails.EMAIL; }
              }

              interface GuestRenames {
                @MapField(to = "emailAddress") default ValidatedPrism<java.lang.String,
                    com.example.Email> email() { return Emails.EMAIL; }
              }
              record Guest(String name, Email email) {}
              record GuestDto(String name, String emailAddress) {}
              @GenerateMapping
              interface GuestMapping extends MappingSpec<Guest, GuestDto>, GuestRenames {}

              interface ClientRenames {
                @MapField(to = "mailbox") default ValidatedPrism<java.lang.String,
                    com.example.Email> email() { return Emails.EMAIL; }
              }
              record Client(String name, Email email) {}
              record ClientDto(String name, String email) {}
              @GenerateMapping
              interface ClientMapping extends MappingSpec<Client, ClientDto>, ClientRenames {}
              record MailboxClientDto(String name, String mailbox) {}
              @GenerateMapping
              interface MailboxClientMapping
                  extends MappingSpec<Client, MailboxClientDto>, ClientRenames {}

              record Reader(Optional<String> nickname) {}
              record ReaderDto(String alias) {}
              @GenerateMapping
              interface ReaderMapping extends MappingSpec<Reader, ReaderDto> {
                @OptionalBridge @MapField(to = "alias")
                java.util.Optional<java.lang.String> nickname();
              }
              @GenerateMapping
              interface ReaderLeafMapping extends MappingSpec<Reader, ReaderDto> {
                @MapField(to = "alias") default ValidatedPrism<java.lang.String,
                    java.util.Optional<java.lang.String>> nickname() {
                  return ValidatedPrism.of(
                      raw -> Validated.validNel(Optional.of(raw)), nickname -> nickname.orElse(""));
                }
              }

              record Subscriber(Optional<Email> email) {}
              record SubscriberDto(String emailAddress) {}
              @GenerateMapping
              interface SubscriberMapping extends MappingSpec<Subscriber, SubscriberDto> {
                @OptionalBridge @MapField(to = "emailAddress") default
                    ValidatedPrism<java.lang.String, com.example.Email> email() {
                  return Emails.EMAIL;
                }
              }

              record Tally(Integer count) {}
              record TallyDto(String total) {}
              @GenerateMapping
              interface TallyMapping extends MappingSpec<Tally, TallyDto> {
                @MapField(to = "total") default ValidatedPrism<java.lang.String,
                    java.lang.Integer> count() { return StandardCodecs.intFromString(); }
              }

              record Account(String name, Email email) {}
              class AccountPatch {
                private String emailAddress;
                public String getEmailAddress() { return emailAddress; }
                public void setEmailAddress(String emailAddress) { this.emailAddress = emailAddress; }
              }
              @GenerateMapping
              interface AccountUpdate extends UpdateSpec<Account, AccountPatch> {
                @MapField(to = "emailAddress") default ValidatedPrism<java.lang.String,
                    com.example.Email> email() { return Emails.EMAIL; }
              }

              record Score(Integer points) {}
              class ScorePatch {
                private String tally;
                public String getTally() { return tally; }
                public void setTally(String tally) { this.tally = tally; }
              }
              @GenerateMapping
              interface ScoreUpdate extends UpdateSpec<Score, ScorePatch> {
                @MapField(to = "tally") default ValidatedPrism<java.lang.String,
                    java.lang.Integer> points() { return StandardCodecs.intFromString(); }
              }

              record Mailing(List<Email> emails) {}
              record MailingDto(List<String> addresses) {}
              @GenerateMapping
              interface MailingMapping extends MappingSpec<Mailing, MailingDto> {
                @MapField(to = "addresses") default ValidatedPrism<java.lang.String,
                    com.example.Email> emails() { return Emails.EMAIL; }
              }

              record Contact(String phone, Email inbox) {}
              record Member(String name, Contact contact) {}
              record MemberDto(String name, String phone, String inboxAddress) {}
              @GenerateMapping
              interface MemberMapping extends MappingSpec<Member, MemberDto> {
                @Flatten
                Contact contact();
                @MapField(to = "inboxAddress") default ValidatedPrism<java.lang.String,
                    com.example.Email> inbox() { return Emails.EMAIL; }
              }

              record Ids(Map<Locale, UUID> ids) {}
              record IdsDto(Map<String, String> identifiers) {}
              @GenerateMapping
              interface IdsMapping extends MappingSpec<Ids, IdsDto> {
                @MapKey("ids")
                default ValidatedPrism<String, Locale> idsKey() { return StandardCodecs.locale(); }
                @MapField(to = "identifiers") default ValidatedPrism<java.lang.String,
                    java.util.UUID> ids() { return StandardCodecs.uuid(); }
              }

              record Notes(Map<Locale, String> notes) {}
              record NotesDto(Map<String, String> remarks) {}
              @GenerateMapping
              interface NotesMapping extends MappingSpec<Notes, NotesDto> {
                @MapKey("notes")
                default ValidatedPrism<String, Locale> notesKey() { return StandardCodecs.locale(); }
                @MapField(to = "remarks")
                java.util.Map<java.util.Locale, java.lang.String> notes();
              }

              record Fan(Optional<Email> email) {}
              record FanDto(String emailAddress) {}
              @GenerateMapping
              interface FanMapping extends MappingSpec<Fan, FanDto> {
                @OptionalBridge @MapField(to = "emailAddress") default
                    ValidatedPrism<java.lang.String, com.example.Email> email() {
                  return Emails.EMAIL;
                }
              }

              record Years(Integer value) {}
              record Pupil(Optional<Years> age) {}
              record PupilDto(Integer years) {}
              @GenerateMapping
              interface PupilMapping extends MappingSpec<Pupil, PupilDto> {
                @OptionalBridge @MapField(to = "years") default
                    ValidatedPrism<java.lang.Integer, com.example.Years> age() {
                  return ValidatedPrism.of(value -> Validated.validNel(new Years(value)), Years::value);
                }
              }

              record Person(Optional<Years> age) {}
              class PersonBean {
                private Integer years;
                public Integer getYears() { return years; }
                public void setYears(Integer years) { this.years = years; }
              }
              @GenerateMapping
              interface PersonMapping extends MappingSpec<Person, PersonBean> {
                @MapField(to = "years") default
                    ValidatedPrism<java.lang.Integer, com.example.Years> age() {
                  return ValidatedPrism.of(value -> Validated.validNel(new Years(value)), Years::value);
                }
              }

              record Address(String street) {}
              record AddressDto(String street) {}
              @GenerateMapping
              interface AddressMapping extends MappingSpec<Address, AddressDto> {}
              @GenerateMapping
              interface PostalAddressMapping extends MappingSpec<Address, AddressDto> {}
              record Shipment(Address address) {}
              record ShipmentDto(AddressDto destination) {}
              @GenerateMapping
              interface ShipmentMapping extends MappingSpec<Shipment, ShipmentDto> {
                @MapField(to = "destination") default ValidatedPrism<com.example.AddressDto,
                    com.example.Address> address() {
                  return AddressMappingImpl.INSTANCE.asValidatedPrism();
                }
              }

              @NullMarked record Patron(String nickname) {}
              @NullMarked record PatronDto(String alias) {}
              @GenerateMapping
              interface PatronMapping extends MappingSpec<Patron, PatronDto> {
                @MapField(to = "alias")
                Optional<String> nickname();
              }
              @NullMarked record Visitor(Optional<String> nickname) {}
              @NullMarked record VisitorDto(String alias) {}
              @GenerateMapping
              interface VisitorMapping extends MappingSpec<Visitor, VisitorDto> {
                @MapField(to = "alias") default ValidatedPrism<java.lang.String,
                    java.util.Optional<java.lang.String>> nickname() {
                  return ValidatedPrism.of(
                      raw -> Validated.validNel(Optional.of(raw).filter(s -> !s.isEmpty())),
                      nickname -> nickname.orElse(""));
                }
              }

              final class Probe {
                static Object customer() {
                  return CustomerMappingImpl.INSTANCE.parse(new CustomerDto("Ada", "nope"));
                }

                static Object guest() {
                  return GuestMappingImpl.INSTANCE.parse(new GuestDto("Ada", "nope"));
                }

                static Object client() {
                  return ClientMappingImpl.INSTANCE.parse(new ClientDto("Ada", "nope"));
                }

                static Object mailboxClient() {
                  return MailboxClientMappingImpl.INSTANCE.parse(new MailboxClientDto("Ada", "nope"));
                }

                static Object reader() {
                  return ReaderMappingImpl.INSTANCE.parse(new ReaderDto(null)).map(Reader::nickname);
                }

                static Object readerLeaf() {
                  return ReaderLeafMappingImpl.INSTANCE
                      .parse(new ReaderDto("Ada"))
                      .map(Reader::nickname);
                }

                static Object subscriber() {
                  return SubscriberMappingImpl.INSTANCE.parse(new SubscriberDto("nope"));
                }

                static Object tally() {
                  return TallyMappingImpl.INSTANCE.parse(new TallyDto("42")).map(Tally::count);
                }

                static Object account() {
                  AccountPatch patch = new AccountPatch();
                  patch.setEmailAddress("nope");
                  return AccountUpdateImpl.INSTANCE
                      .updateFrom(patch)
                      .apply(new Account("Ada", new Email("ada@example.org")));
                }

                static Object score() {
                  ScorePatch patch = new ScorePatch();
                  patch.setTally("7");
                  return ScoreUpdateImpl.INSTANCE.updateFrom(patch).apply(new Score(1)).map(Score::points);
                }

                static Object mailing() {
                  return MailingMappingImpl.INSTANCE.parse(
                      new MailingDto(List.of("ada@example.org", "nope")));
                }

                static Object member() {
                  return MemberMappingImpl.INSTANCE.parse(new MemberDto("Ada", "0113", "nope"));
                }

                static Object ids() {
                  return IdsMappingImpl.INSTANCE.parse(new IdsDto(Map.of("en", "nope")));
                }

                static Object notes() {
                  return NotesMappingImpl.INSTANCE
                      .parse(new NotesDto(Map.of("en", "hello")))
                      .map(notes -> notes.notes().get(Locale.ENGLISH));
                }

                static Object fan() {
                  return FanMappingImpl.INSTANCE.parse(new FanDto("nope"));
                }

                static Object pupil() {
                  return PupilMappingImpl.INSTANCE.parse(new PupilDto(null)).map(Pupil::age);
                }

                static Object person() {
                  PersonBean bean = new PersonBean();
                  bean.setYears(9);
                  return PersonMappingImpl.INSTANCE.parse(bean).map(person -> person.age().map(Years::value));
                }

                static Object shipment() {
                  return ShipmentMappingImpl.INSTANCE
                      .parse(new ShipmentDto(new AddressDto("High Street")))
                      .map(shipment -> shipment.address().street());
                }

                static Object patron() {
                  return PatronMappingImpl.INSTANCE.parse(new PatronDto("Ada")).map(Patron::nickname);
                }

                static Object visitor() {
                  return Validated.validNel(
                      VisitorMappingImpl.INSTANCE.build(new Visitor(Optional.empty())).alias());
                }
              }
              """);
      String emailError = "not an email address";
      assertThatValidated(probe(result, "customer")).hasFieldErrors("email: " + emailError);
      assertThatValidated(probe(result, "guest")).hasFieldErrors("email: " + emailError);
      assertThatValidated(probe(result, "client")).hasFieldErrors("email: " + emailError);
      assertThatValidated(probe(result, "mailboxClient")).hasFieldErrors("email: " + emailError);
      assertThatValidated(probe(result, "reader")).hasValue(Optional.empty());
      assertThatValidated(probe(result, "readerLeaf")).hasValue(Optional.of("Ada"));
      assertThatValidated(probe(result, "subscriber")).hasFieldErrors("email: " + emailError);
      assertThatValidated(probe(result, "tally")).hasValue(42);
      assertThatValidated(probe(result, "account")).hasFieldErrors("email: " + emailError);
      assertThatValidated(probe(result, "score")).hasValue(7);
      assertThatValidated(probe(result, "mailing")).hasFieldErrors("emails.1: " + emailError);
      assertThatValidated(probe(result, "member")).hasFieldErrors("contact.inbox: " + emailError);
      assertThatValidated(probe(result, "ids")).hasFieldErrors("ids.en: " + UUID_ERROR);
      assertThatValidated(probe(result, "notes")).hasValue("hello");
      assertThatValidated(probe(result, "fan")).hasFieldErrors("email: " + emailError);
      assertThatValidated(probe(result, "pupil")).hasValue(Optional.empty());
      assertThatValidated(probe(result, "person")).hasValue(Optional.of(9));
      assertThatValidated(probe(result, "shipment")).hasValue("High Street");
      assertThatValidated(probe(result, "patron")).hasValue("Ada");
      assertThatValidated(probe(result, "visitor")).hasValue("");
    }

    @Test
    @DisplayName("with no counterpart, is told to rename on its leaf where it has one")
    void noCounterpart() {
      Compilation compilation =
          compile(
              """
              record Email(String value) {}

              record Buyer(String name, Email email) {}
              record BuyerDto(String name, String emailAddress) {}
              @GenerateMapping
              interface BuyerMapping extends MappingSpec<Buyer, BuyerDto> {
                default ValidatedPrism<String, Email> email() {
                  throw new UnsupportedOperationException();
                }
              }

              interface EmailLeaf {
                default ValidatedPrism<String, Email> email() {
                  throw new UnsupportedOperationException();
                }
              }
              record Seller(String name, Email email) {}
              record SellerDto(String name, String emailAddress) {}
              @GenerateMapping
              interface SellerMapping extends MappingSpec<Seller, SellerDto>, EmailLeaf {}

              interface PatronRenames {
                @MapField(to = "fullName")
                String name();
                @MapField(to = "emailAddress")
                ValidatedPrism<String, Email> email();
              }
              record Patron(String name, Email email) {}
              record PatronDto(String fullName, String emailAddress) {}
              @GenerateMapping
              interface PatronMapping extends MappingSpec<Patron, PatronDto>, PatronRenames {
                @Override
                default ValidatedPrism<String, Email> email() {
                  throw new UnsupportedOperationException();
                }
              }

              interface MailVocabulary {
                @MapField(to = "emailAddress")
                default ValidatedPrism<String, Email> email() {
                  throw new UnsupportedOperationException();
                }
              }
              record Clerk(String name, Email email) {}
              record ClerkDto(String name, String mail) {}
              @GenerateMapping
              interface ClerkMapping extends MappingSpec<Clerk, ClerkDto>, MailVocabulary {}

              record Page<T>(List<T> items) {}
              record PageDto<T>(List<T> entries) {}
              @GenerateMapping
              interface ItemsMapping<T, TDto> extends MappingSpec<Page<T>, PageDto<TDto>> {
                ValidatedPrism<TDto, T> items();
              }

              interface RoleRenames {
                @MapField(to = "position")
                String role();
              }
              record Staff(String name, String role) {}
              record StaffDto(String name, String title) {}
              @GenerateMapping
              interface StaffMapping extends MappingSpec<Staff, StaffDto>, RoleRenames {}
              """);
      assertThat(compilation).failed();
      assertThat(compilation)
          .hadErrorContaining(
              "Found on BuyerDto: [name, emailAddress]. Align the component names, or annotate"
                  + " 'email()' with '@MapField(to = ...)'.");
      assertThat(compilation)
          .hadErrorContaining(
              "Align the component names, or annotate 'email()' in 'EmailLeaf' with"
                  + " '@MapField(to = ...)'.");
      assertThat(compilation)
          .hadErrorContaining(
              "Found on PatronDto: [fullName, emailAddress]. 'email()' overrides the @MapField"
                  + " rename in 'PatronRenames', and an override does not carry the annotation"
                  + " over. Align the component names, or annotate 'email()' with '@MapField(to ="
                  + " \"emailAddress\")'.");
      assertThat(compilation)
          .hadErrorContaining(
              "Align the component names, or override 'email()' in 'MailVocabulary' on the spec,"
                  + " with a '@MapField(to = ...)' of its own.");
      assertThat(compilation)
          .hadErrorContaining(
              "Found on PageDto: [entries]. Align the component names, or annotate 'items()'"
                  + " with '@MapField(to = ...)'.");
      // an inherited rename this wire leaves inert is overridden by one of the spec's own
      assertThat(compilation)
          .hadErrorContaining(
              "Found on StaffDto: [name, title]. Align the component names, or override 'role()'"
                  + " in 'RoleRenames' on the spec, with a '@MapField(to = ...)' of its own.");
      // a leaf converts the component whole, so spreading it is never offered beside one
      Assertions.assertThat(compilation.errors())
          .hasSize(6)
          .extracting(error -> error.getMessage(null))
          .noneMatch(message -> message.contains("@Flatten"));
    }

    @Test
    @DisplayName("each rename it offers, on a leaf, an override or a marker, maps the component")
    void noCounterpartFollowed() throws ReflectiveOperationException {
      RuntimeCompilationHelper.CompiledResult result =
          compileFollowed(
              """
              record Email(String value) {}
              final class Emails {
                static final ValidatedPrism<String, Email> EMAIL =
                    ValidatedPrism.of(
                        raw ->
                            raw.contains("@")
                                ? Validated.validNel(new Email(raw))
                                : Validated.invalidNel(FieldError.of("not an email address")),
                        Email::value);
                private Emails() {}
              }

              interface PatronRenames {
                @MapField(to = "fullName")
                String name();
              }
              record Patron(String name, Email email) {}
              record PatronDto(String fullName, String emailAddress) {}
              @GenerateMapping
              interface PatronMapping extends MappingSpec<Patron, PatronDto>, PatronRenames {
                @MapField(to = "emailAddress")
                default ValidatedPrism<String, Email> email() { return Emails.EMAIL; }
              }

              interface MailVocabulary {
                @MapField(to = "emailAddress")
                default ValidatedPrism<String, Email> email() { return Emails.EMAIL; }
              }
              record Clerk(String name, Email email) {}
              record ClerkDto(String name, String mail) {}
              @GenerateMapping
              interface ClerkMapping extends MappingSpec<Clerk, ClerkDto>, MailVocabulary {
                @Override
                @MapField(to = "mail")
                default ValidatedPrism<String, Email> email() { return MailVocabulary.super.email(); }
              }

              record Page<T>(List<T> items) {}
              record PageDto<T>(List<T> entries) {}
              @GenerateMapping
              interface ItemsMapping<T, TDto> extends MappingSpec<Page<T>, PageDto<TDto>> {
                @MapField(to = "entries")
                ValidatedPrism<TDto, T> items();
              }

              interface RoleRenames {
                @MapField(to = "position")
                String role();
              }
              record Staff(String name, String role) {}
              record StaffDto(String name, String title) {}
              @GenerateMapping
              interface StaffMapping extends MappingSpec<Staff, StaffDto>, RoleRenames {
                @MapField(to = "title")
                String role();
              }

              final class Probe {
                static Object patron() {
                  return PatronMappingImpl.INSTANCE.parse(new PatronDto("Ada", "nope"));
                }

                static Object clerk() {
                  return ClerkMappingImpl.INSTANCE.parse(new ClerkDto("Ada", "nope"));
                }

                static Object page() {
                  return ItemsMappingImpl.of(Emails.EMAIL).parse(new PageDto<>(List.of("nope")));
                }

                static Object staff() {
                  return Validated.validNel(
                      StaffMappingImpl.INSTANCE.build(new Staff("Ada", "Lead")).title());
                }
              }
              """);
      assertThatValidated(probe(result, "patron")).hasFieldErrors("email: not an email address");
      assertThatValidated(probe(result, "clerk")).hasFieldErrors("email: not an email address");
      assertThatValidated(probe(result, "page")).hasFieldErrors("items.0: not an email address");
      assertThatValidated(probe(result, "staff")).hasValue("Lead");
    }

    @Test
    @DisplayName("replaces the method in the way where it is, and a mix-in's in the mix-in")
    void methodInTheWay() {
      Compilation compilation =
          compile(
              """
              import org.jspecify.annotations.NullMarked;

              record Email(String value) {}

              record Address(String street) {}
              record AddressDto(String street) {}
              @GenerateMapping
              interface AddressMapping extends MappingSpec<Address, AddressDto> {}
              @GenerateMapping
              interface PostalAddressMapping extends MappingSpec<Address, AddressDto> {}
              interface ShipmentRenames {
                @MapField(to = "destination")
                Address address();
              }
              record Shipment(Address address) {}
              record ShipmentDto(AddressDto destination) {}
              @GenerateMapping
              interface ShipmentMapping extends MappingSpec<Shipment, ShipmentDto>, ShipmentRenames {}

              record Page<T>(List<T> items) {}
              record PageDto<W>(List<W> items) {}
              @GenerateMapping
              interface PageMapping<T, W> extends MappingSpec<Page<T>, PageDto<W>> {
                ValidatedPrism<W, T> items();
              }
              record Product(String sku) {}
              record ProductDto(Integer sku) {}
              interface CatalogueRenames {
                @MapField(to = "listing")
                Page<Product> products();
              }
              record Catalogue(Page<Product> products) {}
              record CatalogueDto(PageDto<ProductDto> listing) {}
              @GenerateMapping
              interface CatalogueMapping
                  extends MappingSpec<Catalogue, CatalogueDto>, CatalogueRenames {}
              record Shelf(Page<Product> page) {}
              record ShelfDto(PageDto<ProductDto> stock) {}
              @GenerateMapping
              interface ShelfMapping extends MappingSpec<Shelf, ShelfDto> {
                @MapField(to = "stock")
                Page<Product> page();
              }

              interface FanVocabulary {
                @OptionalBridge
                @MapField(to = "emailAddress")
                Optional<Email> email();
              }
              record Fan(Optional<Email> email) {}
              record FanDto(String emailAddress) {}
              @GenerateMapping
              interface FanMapping extends MappingSpec<Fan, FanDto>, FanVocabulary {}

              record Years(Integer value) {}
              interface PupilVocabulary {
                @OptionalBridge
                @MapField(to = "years")
                Optional<Years> age();
              }
              record Pupil(Optional<Years> age) {}
              record PupilDto(int years) {}
              @GenerateMapping
              interface PupilMapping extends MappingSpec<Pupil, PupilDto>, PupilVocabulary {}

              record Roll<T>(List<T> items) {}
              record RollDto<T>(List<T> entries) {}
              interface RollVocabulary<A, B> {
                @MapField(to = "entries")
                List<A> items();
              }
              @GenerateMapping
              interface RollMapping<T, TDto>
                  extends MappingSpec<Roll<T>, RollDto<TDto>>, RollVocabulary<T, TDto> {}

              record Box<T>(List<T> items) {}
              record BoxDto<T>(List<T> entries) {}
              @GenerateMapping
              interface BoxMapping<T, TDto> extends MappingSpec<Box<T>, BoxDto<TDto>> {
                @MapField(to = "entries")
                ValidatedPrism<T, TDto> items();
              }

              interface GuestVocabulary {
                @MapField(to = "emailAddress")
                default ValidatedPrism<String, Email> email() {
                  throw new UnsupportedOperationException();
                }
              }
              record Guest(Email email) {}
              record GuestDto(Integer email) {}
              @GenerateMapping
              interface GuestMapping extends MappingSpec<Guest, GuestDto>, GuestVocabulary {}

              @NullMarked record Patron(Optional<String> nickname) {}
              @NullMarked class PatronBean {
                private String alias = "";
                public String getAlias() { return alias; }
                public void setAlias(String alias) { this.alias = alias; }
              }
              @GenerateMapping
              interface PatronMapping extends MappingSpec<Patron, PatronBean> {
                @MapField(to = "alias")
                Optional<String> nickname();
              }

              record Member(Optional<String> nickname) {}
              record MemberDto(String alias) {}
              @GenerateMapping
              interface MemberMapping extends MappingSpec<Member, MemberDto> {
                @OptionalBridge
                Optional<String> nickname();
              }

              record Account(String name, Email email, int tier) {}
              record AccountView(String name, String emailAddress) {}
              @GenerateMapping
              interface AccountViewMapping extends MappingSpec<Account, AccountView> {
                default ValidatedPrism<String, Email> email() {
                  throw new UnsupportedOperationException();
                }
              }

              record Buyer(String name, Email email) {}
              class BuyerPatch {
                private String emailAddress;
                public String getEmailAddress() { return emailAddress; }
                public void setEmailAddress(String emailAddress) { this.emailAddress = emailAddress; }
              }
              @GenerateMapping
              interface BuyerUpdate extends UpdateSpec<Buyer, BuyerPatch> {
                default ValidatedPrism<String, Email> email() {
                  throw new UnsupportedOperationException();
                }
              }
              """);
      assertThat(compilation).failed();
      assertThat(compilation)
          .hadErrorContaining(
              "Add the leaf '@MapField(to = \"destination\") default"
                  + " ValidatedPrism<com.example.AddressDto, com.example.Address> address()', in"
                  + " place of 'address()' in 'ShipmentRenames', delegating to the spec you want");
      assertThat(compilation)
          .hadErrorContaining(
              "Replace 'products()' in 'CatalogueRenames' with '@MapField(to = \"listing\")"
                  + " default ValidatedPrism<com.example.ProductDto, com.example.Product>"
                  + " products()', or map com.example.ProductDto to com.example.Product");
      assertThat(compilation)
          .hadErrorContaining(
              "Replace 'page()' with '@MapField(to = \"stock\") default"
                  + " ValidatedPrism<com.example.ProductDto, com.example.Product> page()' on this"
                  + " spec, or map");
      assertThat(compilation)
          .hadErrorContaining(
              "Declare '@OptionalBridge @MapField(to = \"emailAddress\") default"
                  + " ValidatedPrism<java.lang.String, com.example.Email> email()' in place of"
                  + " 'email()' in 'FanVocabulary', or align the element types.");
      assertThat(compilation)
          .hadErrorContaining(
              "Declare 'years' on 'PupilDto' as java.lang.Integer and replace 'age()' in"
                  + " 'PupilVocabulary' with '@OptionalBridge @MapField(to = \"years\") default"
                  + " ValidatedPrism<java.lang.Integer, com.example.Years> age()'.");
      // a generic mix-in is edited in its own type parameters, and a generic spec's leaf is
      // abstract, given to its of(...) factory
      assertThat(compilation)
          .hadErrorContaining(
              "Replace 'items()' in 'RollVocabulary' (in its own type parameters) with"
                  + " '@MapField(to = \"entries\") ValidatedPrism<TDto, T> items();', a leaf over"
                  + " the element types.");
      assertThat(compilation)
          .hadErrorContaining(
              "Replace 'items()' with '@MapField(to = \"entries\") ValidatedPrism<TDto, T>"
                  + " items();', a leaf over the element types.");
      assertThat(compilation)
          .hadErrorContaining(
              "Replace 'email()' in 'GuestVocabulary' with '@MapField(to = \"emailAddress\")"
                  + " default ValidatedPrism<java.lang.Integer, com.example.Email> email()'.");
      assertThat(compilation)
          .hadErrorContaining(
              "or add '@MapField(to = \"alias\") default ValidatedPrism<java.lang.String,"
                  + " java.util.Optional<java.lang.String>> nickname()' to the spec in place of"
                  + " 'nickname()', a leaf over the whole Optional");
      assertThat(compilation)
          .hadErrorContaining(
              "Found on MemberDto: [alias]. Align the component names, or annotate 'nickname()'"
                  + " with '@MapField(to = ...)'.");
      assertThat(compilation)
          .hadErrorContaining(
              "Align the component names, or add a @MapField rename, on the component's leaf"
                  + " where it has one.");
      assertThat(compilation)
          .hadErrorContaining(
              "Add a @MapField rename to a domain component, on its leaf where it has one, or"
                  + " remove the property.");
      Assertions.assertThat(compilation.errors()).hasSize(12);
    }

    @Test
    @DisplayName("each method it replaces, in place or in its mix-in, then maps the component")
    void methodInTheWayFollowed() throws ReflectiveOperationException {
      RuntimeCompilationHelper.CompiledResult result =
          compileFollowed(
              """
              import org.jspecify.annotations.NullMarked;

              record Email(String value) {}
              final class Emails {
                static final ValidatedPrism<String, Email> EMAIL =
                    ValidatedPrism.of(
                        raw ->
                            raw.contains("@")
                                ? Validated.validNel(new Email(raw))
                                : Validated.invalidNel(FieldError.of("not an email address")),
                        Email::value);
                static final ValidatedPrism<ProductDto, Product> PRODUCT =
                    ValidatedPrism.of(
                        dto -> Validated.validNel(new Product(String.valueOf(dto.sku()))),
                        product -> new ProductDto(Integer.valueOf(product.sku())));
                private Emails() {}
              }

              record Address(String street) {}
              record AddressDto(String street) {}
              @GenerateMapping
              interface AddressMapping extends MappingSpec<Address, AddressDto> {}
              @GenerateMapping
              interface PostalAddressMapping extends MappingSpec<Address, AddressDto> {}
              interface ShipmentRenames {
                @MapField(to = "destination") default ValidatedPrism<com.example.AddressDto,
                    com.example.Address> address() {
                  return AddressMappingImpl.INSTANCE.asValidatedPrism();
                }
              }
              record Shipment(Address address) {}
              record ShipmentDto(AddressDto destination) {}
              @GenerateMapping
              interface ShipmentMapping extends MappingSpec<Shipment, ShipmentDto>, ShipmentRenames {}

              record Page<T>(List<T> items) {}
              record PageDto<W>(List<W> items) {}
              @GenerateMapping
              interface PageMapping<T, W> extends MappingSpec<Page<T>, PageDto<W>> {
                ValidatedPrism<W, T> items();
              }
              record Product(String sku) {}
              record ProductDto(Integer sku) {}
              interface CatalogueRenames {
                @MapField(to = "listing") default ValidatedPrism<com.example.ProductDto,
                    com.example.Product> products() { return Emails.PRODUCT; }
              }
              record Catalogue(Page<Product> products) {}
              record CatalogueDto(PageDto<ProductDto> listing) {}
              @GenerateMapping
              interface CatalogueMapping
                  extends MappingSpec<Catalogue, CatalogueDto>, CatalogueRenames {}
              record Shelf(Page<Product> page) {}
              record ShelfDto(PageDto<ProductDto> stock) {}
              @GenerateMapping
              interface ShelfMapping extends MappingSpec<Shelf, ShelfDto> {
                @MapField(to = "stock") default ValidatedPrism<com.example.ProductDto,
                    com.example.Product> page() { return Emails.PRODUCT; }
              }

              interface FanVocabulary {
                @OptionalBridge @MapField(to = "emailAddress") default
                    ValidatedPrism<java.lang.String, com.example.Email> email() {
                  return Emails.EMAIL;
                }
              }
              record Fan(Optional<Email> email) {}
              record FanDto(String emailAddress) {}
              @GenerateMapping
              interface FanMapping extends MappingSpec<Fan, FanDto>, FanVocabulary {}

              record Years(Integer value) {}
              interface PupilVocabulary {
                @OptionalBridge @MapField(to = "years") default
                    ValidatedPrism<java.lang.Integer, com.example.Years> age() {
                  return ValidatedPrism.of(value -> Validated.validNel(new Years(value)), Years::value);
                }
              }
              record Pupil(Optional<Years> age) {}
              record PupilDto(Integer years) {}
              @GenerateMapping
              interface PupilMapping extends MappingSpec<Pupil, PupilDto>, PupilVocabulary {}

              record Roll<T>(List<T> items) {}
              record RollDto<T>(List<T> entries) {}
              interface RollVocabulary<A, B> {
                @MapField(to = "entries") ValidatedPrism<B, A> items();
              }
              @GenerateMapping
              interface RollMapping<T, TDto>
                  extends MappingSpec<Roll<T>, RollDto<TDto>>, RollVocabulary<T, TDto> {}

              record Box<T>(List<T> items) {}
              record BoxDto<T>(List<T> entries) {}
              @GenerateMapping
              interface BoxMapping<T, TDto> extends MappingSpec<Box<T>, BoxDto<TDto>> {
                @MapField(to = "entries") ValidatedPrism<TDto, T> items();
              }

              interface GuestVocabulary {
                @MapField(to = "emailAddress") default ValidatedPrism<java.lang.Integer,
                    com.example.Email> email() {
                  return ValidatedPrism.of(
                      number -> Validated.validNel(new Email(number + "@example.org")),
                      email -> email.value().length());
                }
              }
              record Guest(Email email) {}
              record GuestDto(Integer email) {}
              @GenerateMapping
              interface GuestMapping extends MappingSpec<Guest, GuestDto>, GuestVocabulary {}

              @NullMarked record Patron(Optional<String> nickname) {}
              @NullMarked class PatronBean {
                private String alias = "";
                public String getAlias() { return alias; }
                public void setAlias(String alias) { this.alias = alias; }
              }
              @GenerateMapping
              interface PatronMapping extends MappingSpec<Patron, PatronBean> {
                @MapField(to = "alias") default ValidatedPrism<java.lang.String,
                    java.util.Optional<java.lang.String>> nickname() {
                  return ValidatedPrism.of(
                      raw -> Validated.validNel(Optional.of(raw).filter(s -> !s.isEmpty())),
                      nickname -> nickname.orElse(""));
                }
              }

              record Member(Optional<String> nickname) {}
              record MemberDto(String alias) {}
              @GenerateMapping
              interface MemberMapping extends MappingSpec<Member, MemberDto> {
                @OptionalBridge
                @MapField(to = "alias")
                Optional<String> nickname();
              }

              record Account(String name, Email email, int tier) {}
              record AccountView(String name, String emailAddress) {}
              @GenerateMapping
              interface AccountViewMapping extends MappingSpec<Account, AccountView> {
                @MapField(to = "emailAddress")
                default ValidatedPrism<String, Email> email() { return Emails.EMAIL; }
              }

              record Buyer(String name, Email email) {}
              class BuyerPatch {
                private String emailAddress;
                public String getEmailAddress() { return emailAddress; }
                public void setEmailAddress(String emailAddress) { this.emailAddress = emailAddress; }
              }
              @GenerateMapping
              interface BuyerUpdate extends UpdateSpec<Buyer, BuyerPatch> {
                @MapField(to = "emailAddress")
                default ValidatedPrism<String, Email> email() { return Emails.EMAIL; }
              }

              final class Probe {
                static Object shipment() {
                  return ShipmentMappingImpl.INSTANCE
                      .parse(new ShipmentDto(new AddressDto("High Street")))
                      .map(shipment -> shipment.address().street());
                }

                static Object catalogue() {
                  return CatalogueMappingImpl.INSTANCE
                      .parse(new CatalogueDto(new PageDto<>(List.of(new ProductDto(7)))))
                      .map(catalogue -> catalogue.products().items().getFirst().sku());
                }

                static Object shelf() {
                  return ShelfMappingImpl.INSTANCE
                      .parse(new ShelfDto(new PageDto<>(List.of(new ProductDto(8)))))
                      .map(shelf -> shelf.page().items().getFirst().sku());
                }

                static Object fan() {
                  return FanMappingImpl.INSTANCE.parse(new FanDto("nope"));
                }

                static Object pupil() {
                  return PupilMappingImpl.INSTANCE.parse(new PupilDto(null)).map(Pupil::age);
                }

                static Object roll() {
                  return RollMappingImpl.<Email, String>of(Emails.EMAIL)
                      .parse(new RollDto<>(List.of("nope")));
                }

                static Object box() {
                  return BoxMappingImpl.<Email, String>of(Emails.EMAIL)
                      .parse(new BoxDto<>(List.of("ada@example.org", "nope")));
                }

                static Object guest() {
                  return GuestMappingImpl.INSTANCE
                      .parse(new GuestDto(42))
                      .map(guest -> guest.email().value());
                }

                static Object patron() {
                  PatronBean bean = new PatronBean();
                  bean.setAlias("Ada");
                  return PatronMappingImpl.INSTANCE.parse(bean).map(Patron::nickname);
                }

                static Object member() {
                  return MemberMappingImpl.INSTANCE.parse(new MemberDto(null)).map(Member::nickname);
                }

                static Object account() {
                  return AccountViewMappingImpl.INSTANCE.patch(
                      new Account("Ada", new Email("ada@example.org"), 2),
                      new AccountView("Ada", "nope"));
                }

                static Object buyer() {
                  BuyerPatch patch = new BuyerPatch();
                  patch.setEmailAddress("nope");
                  return BuyerUpdateImpl.INSTANCE
                      .updateFrom(patch)
                      .apply(new Buyer("Ada", new Email("ada@example.org")));
                }
              }
              """);
      String emailError = "not an email address";
      assertThatValidated(probe(result, "shipment")).hasValue("High Street");
      assertThatValidated(probe(result, "catalogue")).hasValue("7");
      assertThatValidated(probe(result, "shelf")).hasValue("8");
      assertThatValidated(probe(result, "fan")).hasFieldErrors("email: " + emailError);
      assertThatValidated(probe(result, "pupil")).hasValue(Optional.empty());
      assertThatValidated(probe(result, "roll")).hasFieldErrors("items.0: " + emailError);
      assertThatValidated(probe(result, "box")).hasFieldErrors("items.1: " + emailError);
      assertThatValidated(probe(result, "guest")).hasValue("42@example.org");
      assertThatValidated(probe(result, "patron")).hasValue(Optional.of("Ada"));
      assertThatValidated(probe(result, "member")).hasValue(Optional.empty());
      assertThatValidated(probe(result, "account")).hasFieldErrors("email: " + emailError);
      assertThatValidated(probe(result, "buyer")).hasFieldErrors("email: " + emailError);
    }
  }

  /**
   * A leaf or marker a line offers is declared as written: over a pair that names a type variable
   * the leaf is the abstract one a generic spec's {@code of(...)} factory is given, since no body
   * can convert a type it does not know, and a marker restates the component as the domain declares
   * it, a wildcard included.
   */
  @Nested
  @DisplayName("a leaf over type variables, or a marker for a wildcard component")
  class DeclaredAsWritten {

    @Test
    @DisplayName("is offered in the form the spec can declare")
    void refused() {
      Compilation compilation =
          compile(
              """
              import org.jspecify.annotations.Nullable;

              record Page<T>(List<T> items) {}
              record PageDto<W>(List<W> items) {}
              @GenerateMapping
              interface PageMapping<T, W> extends MappingSpec<Page<T>, PageDto<W>> {
                ValidatedPrism<W, T> items();
              }
              record Shelf<T>(Page<T> page) {}
              record ShelfDto<W>(PageDto<W> page) {}
              @GenerateMapping
              interface ShelfMapping<T, W> extends MappingSpec<Shelf<T>, ShelfDto<W>> {}

              record Sku(String code) {}
              record Stock(Optional<? extends Map<Sku, Integer>> stock) {}
              record StockDto(@Nullable Map<String, Integer> levels) {}
              @GenerateMapping
              interface StockMapping extends MappingSpec<Stock, StockDto> {
                @OptionalBridge
                @MapField(to = "levels")
                default ValidatedPrism<Map<String, Integer>, Map<Sku, Integer>> stock() {
                  throw new UnsupportedOperationException();
                }
                @MapKey("stock")
                default ValidatedPrism<String, Sku> skuKey() {
                  return ValidatedPrism.of(code -> Validated.validNel(new Sku(code)), Sku::code);
                }
              }
              """);
      assertThat(compilation).failed();
      assertThat(compilation)
          .hadErrorContaining("Declare 'ValidatedPrism<W, T> page();' on this spec.");
      assertThat(compilation)
          .hadErrorContaining(
              "Replace 'stock()' with the marker '@OptionalBridge @MapField(to = \"levels\")"
                  + " java.util.Optional<? extends java.util.Map<com.example.Sku,"
                  + " java.lang.Integer>> stock();', so the keys convert through 'skuKey()' and"
                  + " the values copy");
      Assertions.assertThat(compilation.errors()).hasSize(2);
    }

    @Test
    @DisplayName("each one offered maps the pair once declared")
    void followed() throws ReflectiveOperationException {
      RuntimeCompilationHelper.CompiledResult result =
          compileFollowed(
              """
              import org.jspecify.annotations.Nullable;

              record Page<T>(List<T> items) {}
              record PageDto<W>(List<W> items) {}
              @GenerateMapping
              interface PageMapping<T, W> extends MappingSpec<Page<T>, PageDto<W>> {
                ValidatedPrism<W, T> items();
              }
              record Shelf<T>(Page<T> page) {}
              record ShelfDto<W>(PageDto<W> page) {}
              @GenerateMapping
              interface ShelfMapping<T, W> extends MappingSpec<Shelf<T>, ShelfDto<W>> {
                ValidatedPrism<W, T> page();
              }

              record Sku(String code) {}
              record Stock(Optional<? extends Map<Sku, Integer>> stock) {}
              record StockDto(@Nullable Map<String, Integer> levels) {}
              @GenerateMapping
              interface StockMapping extends MappingSpec<Stock, StockDto> {
                @OptionalBridge @MapField(to = "levels") java.util.Optional<? extends
                    java.util.Map<com.example.Sku, java.lang.Integer>> stock();
                @MapKey("stock")
                default ValidatedPrism<String, Sku> skuKey() {
                  return ValidatedPrism.of(code -> Validated.validNel(new Sku(code)), Sku::code);
                }
              }

              final class Probe {
                static Object shelf() {
                  return ShelfMappingImpl.<Integer, String>of(StandardCodecs.intFromString())
                      .parse(new ShelfDto<>(new PageDto<>(List.of("7", "x"))));
                }

                static Object stock() {
                  return StockMappingImpl.INSTANCE
                      .parse(new StockDto(Map.of("sku-1", 3)))
                      .map(stock -> stock.stock().map(levels -> levels.get(new Sku("sku-1"))));
                }

                static Object absent() {
                  return StockMappingImpl.INSTANCE.parse(new StockDto(null)).map(Stock::stock);
                }
              }
              """);
      assertThatValidated(probe(result, "shelf"))
          .hasFieldErrors("page.items.1: not a 32-bit integer (expected e.g. 42)");
      assertThatValidated(probe(result, "stock")).hasValue(Optional.of(3));
      assertThatValidated(probe(result, "absent")).hasValue(Optional.empty());
    }
  }
}
