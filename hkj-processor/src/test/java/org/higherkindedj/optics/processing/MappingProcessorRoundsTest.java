// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.optics.processing;

import static com.google.testing.compile.CompilationSubject.assertThat;
import static com.google.testing.compile.Compiler.javac;

import com.google.testing.compile.Compilation;
import com.google.testing.compile.JavaFileObjects;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import javax.annotation.processing.AbstractProcessor;
import javax.annotation.processing.Processor;
import javax.annotation.processing.RoundEnvironment;
import javax.lang.model.SourceVersion;
import javax.lang.model.element.TypeElement;
import javax.lang.model.util.ElementFilter;
import javax.tools.Diagnostic;
import javax.tools.JavaFileObject;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Specs naming types another annotation processor writes. javac has no such type in the round that
 * writes it, so a spec whose classification reads one waits for the round that brings it, and so
 * does a spec nesting a spec that waits. Each case compiles beside a processor that writes the
 * types in its first round, and maps exactly as it would were the types written by hand; a type
 * that never appears leaves the spec ungenerated and the error to javac.
 */
@DisplayName("MappingProcessor - types another processor generates")
class MappingProcessorRoundsTest {

  private static final String PKG = "com.example.rounds";

  /** {@link #PKG} as a path, where a reprocessed build keys the sources it generated. */
  private static final String PKG_PATH = PKG.replace('.', '/');

  private static final String IMPORTS =
      """
      import java.util.List;
      import java.util.Map;
      import org.higherkindedj.hkt.nonemptylist.NonEmptyList;
      import org.higherkindedj.hkt.validated.FieldError;
      import org.higherkindedj.hkt.validated.Validated;
      import org.higherkindedj.optics.annotations.GenerateMapping;
      import org.higherkindedj.optics.annotations.GenerateMerge;
      import org.higherkindedj.optics.annotations.MapField;
      import org.higherkindedj.optics.annotations.MapKey;
      import org.higherkindedj.optics.annotations.MappingSpec;
      import org.higherkindedj.optics.validated.StandardCodecs;
      import org.higherkindedj.optics.validated.ValidatedPrism;

      """;

  /** A mix-in with nothing in it, so a spec extending it waits for it and for nothing else. */
  private static final String CONTACT_VOCABULARY = "public interface ContactVocabulary {}";

  private static final JavaFileObject CONTACT =
      source("Contact", "public record Contact(String name) {}");

  private static final JavaFileObject CONTACT_DTO =
      source("ContactDto", "public record ContactDto(String name) {}");

  /** Maps the contact pair, extending a mix-in another processor writes. */
  private static final JavaFileObject WAITING_CONTACT_MAPPING =
      source(
          "ContactMapping",
          """
          @GenerateMapping
          public interface ContactMapping
              extends ContactVocabulary, MappingSpec<Contact, ContactDto> {}
          """);

  private static final JavaFileObject NAMED = source("Named", "public record Named(String id) {}");

  private static final JavaFileObject REACHED =
      source("Reached", "public record Reached(ContactDto contact) {}");

  private static final JavaFileObject CARD =
      source("Card", "public record Card(String id, Contact contact) {}");

  /** Merges into a card, whose contact nests through the contact mapping. */
  private static final String CARD_ASSEMBLY =
      """
      @GenerateMerge
      public interface CardAssembly {
        Validated<NonEmptyList<FieldError>, Card> assemble(Named named, Reached reached);
      }
      """;

  private static final JavaFileObject PAGE =
      source("Page", "public record Page<T>(List<T> items) {}");

  private static final JavaFileObject PAGE_DTO =
      source("PageDto", "public record PageDto<T>(List<T> items) {}");

  /** A generic class with an inner class, whose type {@code Outer<X>.Inner} carries an argument. */
  private static final JavaFileObject OUTER =
      source(
          "Outer",
          """
          public class Outer<T> {
            public class Inner {}
          }
          """);

  @TempDir Path tmp;

  /**
   * Writes the given sources in its first round, or in a later one, standing in for any processor
   * whose output a mapping names.
   */
  private static final class TypeWriter extends AbstractProcessor {

    private final Map<String, String> sources;
    private final int writes;
    private final Set<String> roots = new LinkedHashSet<>();
    private int round;

    TypeWriter(Map<String, String> sources) {
      this(sources, 1);
    }

    /** Writes the sources in round {@code writes}, and an unrelated type in each before it. */
    TypeWriter(Map<String, String> sources, int writes) {
      this.sources = sources;
      this.writes = writes;
    }

    /**
     * Every type the compilation's rounds were handed as a root: a file any processor writes in one
     * round is a root of the next, so this tells what was written even when the compilation fails.
     */
    Set<String> roots() {
      return roots;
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
      ElementFilter.typesIn(roundEnv.getRootElements())
          .forEach(root -> roots.add(root.getQualifiedName().toString()));
      round++;
      if (round < writes) {
        write("Step" + round, "final class Step" + round + " {}");
      }
      if (round == writes) {
        // In name order, so the next round's roots come in the same order on every run.
        new TreeMap<>(sources).forEach(this::write);
      }
      return false;
    }

    /** Writes one type; a name with a module prefix, {@code billing/Vocabulary}, goes there. */
    private void write(String simpleName, String body) {
      int slash = simpleName.indexOf('/');
      String type =
          simpleName.substring(0, slash + 1) + PKG + "." + simpleName.substring(slash + 1);
      try (Writer out = processingEnv.getFiler().createSourceFile(type).openWriter()) {
        out.write("package " + PKG + ";\n\n" + IMPORTS + body);
      } catch (IOException e) {
        throw new UncheckedIOException(e);
      }
    }
  }

  /** A source of {@link #PKG}; type parameters {@code simpleName} declares are not in its file. */
  private static JavaFileObject source(String simpleName, String body) {
    return JavaFileObjects.forSourceString(
        PKG + "." + simpleName.replaceAll("<.*", ""), "package " + PKG + ";\n\n" + IMPORTS + body);
  }

  /** An empty spec mapping one pair. */
  private static JavaFileObject spec(String name, String domain, String wire) {
    return source(
        name,
        "@GenerateMapping\npublic interface %s extends MappingSpec<%s, %s> {}\n"
            .formatted(name, domain, wire));
  }

  /**
   * A spec mapping one pair, with a default helper whose return type is {@code named}: the Impl
   * inherits it, so classification reads what it names.
   */
  private static JavaFileObject naming(String name, String domain, String wire, String named) {
    return source(name, namingBody(name, domain, wire, named));
  }

  /** {@link #naming}'s declaration, for a source of its own imports. */
  private static String namingBody(String name, String domain, String wire, String named) {
    return """
        @GenerateMapping
        public interface %1$s extends MappingSpec<%2$s, %3$s> {
          default %4$s helper() {
            return null;
          }
        }
        """
        .formatted(name, domain, wire, named);
  }

  private static Compilation compile(Map<String, String> generated, JavaFileObject... sources) {
    return compile(new TypeWriter(generated), List.of(), List.of(), sources);
  }

  private static Compilation compile(
      List<String> options, Map<String, String> generated, JavaFileObject... sources) {
    return compile(new TypeWriter(generated), options, List.of(), sources);
  }

  private static Compilation compile(
      TypeWriter writer, List<String> options, List<Path> classDirs, JavaFileObject... sources) {
    return compile(
        writer, List.of(new MappingProcessor(), new MergeProcessor()), options, classDirs, sources);
  }

  /**
   * The writer goes first, then the {@code mapping} processors: javac does not offer a round to a
   * processor supporting every annotation once an earlier processor has claimed that round's
   * annotations.
   */
  private static Compilation compile(
      TypeWriter writer,
      List<Processor> mapping,
      List<String> options,
      List<Path> classDirs,
      JavaFileObject... sources) {
    return javac()
        .withProcessors(Stream.<Processor>concat(Stream.of(writer), mapping.stream()).toList())
        .withOptions(
            Stream.concat(Stream.of("-Xlint:unchecked,rawtypes", "-Werror"), options.stream())
                .toList())
        .withClasspath(GeneratorTestHelper.classpathWith(classDirs.toArray(Path[]::new)))
        .compile(sources);
  }

  private static String generatedSource(Compilation compilation, String simpleName) {
    Optional<JavaFileObject> file = compilation.generatedSourceFile(PKG + "." + simpleName);
    Assertions.assertThat(file).as("generated %s", simpleName).isPresent();
    try {
      return file.get().getCharContent(true).toString();
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  /** Each error's message, in the order reported. */
  private static List<String> errorsOf(Compilation compilation) {
    return compilation.errors().stream().map(error -> error.getMessage(Locale.ROOT)).toList();
  }

  /**
   * Every error is the processor's own refusal: none is javac's, reached through generated code.
   */
  private static void assertOnlyRefusals(Compilation compilation) {
    Assertions.assertThat(compilation.errors())
        .isNotEmpty()
        .allSatisfy(
            error -> Assertions.assertThat(error.getMessage(null)).contains("@GenerateMapping"));
  }

  @Test
  @DisplayName("a generated pair nests through the spec mapping it, which waits for the pair too")
  void aGeneratedPairNestsThroughItsSpec() {
    Compilation compilation =
        compile(
            Map.of(
                "Tag", "public record Tag(String value) {}",
                "TagDto", "public record TagDto(String value) {}"),
            spec("TagMapping", "Tag", "TagDto"),
            source("Label", "public record Label(String id, Tag tag) {}"),
            source("LabelDto", "public record LabelDto(String id, TagDto tag) {}"),
            spec("LabelMapping", "Label", "LabelDto"));
    assertThat(compilation).succeededWithoutWarnings();
    Assertions.assertThat(generatedSource(compilation, "LabelMappingImpl"))
        .contains("TagMappingImpl.INSTANCE.asValidatedPrism()");
  }

  @Test
  @DisplayName(
      "a generated type is refused wherever a hand-written one would be, never copied or matched")
  void aGeneratedTypeIsRefusedLikeAHandWrittenOne() {
    Compilation compilation =
        compile(
            Map.of(
                "Tag", "public record Tag(String value) {}",
                "TagDto", "public record TagDto(String value) {}"),
            PAGE,
            PAGE_DTO,
            OUTER,
            // a component pair no spec maps
            source("Label", "public record Label(String id, Tag tag) {}"),
            source("LabelDto", "public record LabelDto(String id, TagDto tag) {}"),
            spec("LabelMapping", "Label", "LabelDto"),
            // a type argument, against a spec for a different one
            spec("StringPageMapping", "Page<String>", "PageDto<String>"),
            source("Report", "public record Report(String id, Page<Tag> results) {}"),
            source("ReportDto", "public record ReportDto(String id, PageDto<String> results) {}"),
            spec("ReportMapping", "Report", "ReportDto"),
            // the argument of an enclosing type
            source("Wrapped", "public record Wrapped(String id, Outer<Tag>.Inner value) {}"),
            source(
                "WrappedDto", "public record WrappedDto(String id, Outer<String>.Inner value) {}"),
            spec("WrappedMapping", "Wrapped", "WrappedDto"),
            // a bean property inherited from an interface
            source(
                "HasTag",
                """
                public interface HasTag {
                  default TagDto getTag() {
                    return null;
                  }

                  default void setTag(TagDto tag) {}
                }
                """),
            source(
                "BadgeBean",
                """
                public class BadgeBean implements HasTag {
                  private String id;

                  public String getId() {
                    return id;
                  }

                  public void setId(String id) {
                    this.id = id;
                  }
                }
                """),
            source("Badge", "public record Badge(String id, String tag) {}"),
            spec("BadgeMapping", "Badge", "BadgeBean"),
            // a setter of the top-level builder a bean's static factory returns
            source(
                "TicketRequestBuilder",
                """
                public class TicketRequestBuilder {
                  public TicketRequestBuilder id(String id) {
                    return this;
                  }

                  public TicketRequestBuilder tag(TagDto tag) {
                    return this;
                  }

                  public TicketRequest build() {
                    return new TicketRequest();
                  }
                }
                """),
            source(
                "TicketRequest",
                """
                public class TicketRequest {
                  public static TicketRequestBuilder builder() {
                    return new TicketRequestBuilder();
                  }
                }
                """),
            source("Ticket", "public record Ticket(String id, String tag) {}"),
            spec("TicketMapping", "Ticket", "TicketRequest"));
    assertThat(compilation).failed();
    assertThat(compilation).hadErrorContaining("target field 'LabelDto.tag' has no usable source");
    assertThat(compilation)
        .hadErrorContaining("target field 'ReportDto.results' has no usable source");
    assertThat(compilation)
        .hadErrorContaining("target field 'WrappedDto.value' has no usable source");
    assertThat(compilation).hadErrorContaining("target field 'BadgeBean.tag' has no usable source");
    assertThat(compilation)
        .hadErrorContaining("target field 'TicketRequest.tag' has no usable source");
    assertOnlyRefusals(compilation);
  }

  @Test
  @DisplayName("a spec nesting a waiting spec waits with it, and nests once both resolve")
  void aSpecNestingAWaitingSpecWaitsWithIt() {
    Compilation compilation =
        compile(
            Map.of("ContactVocabulary", CONTACT_VOCABULARY),
            CONTACT,
            CONTACT_DTO,
            WAITING_CONTACT_MAPPING,
            source("Order", "public record Order(String id, Contact contact) {}"),
            source("OrderDto", "public record OrderDto(String id, ContactDto contact) {}"),
            spec("OrderMapping", "Order", "OrderDto"));
    assertThat(compilation).succeededWithoutWarnings();
    Assertions.assertThat(generatedSource(compilation, "OrderMappingImpl"))
        .contains("ContactMappingImpl.INSTANCE.asValidatedPrism()");
  }

  @Test
  @DisplayName(
      "where the compiler cannot say which file a type came from, a spec waits for what its"
          + " declaration names, and so do the specs nesting it")
  void specsWaitWithoutAFileObjectLookup() {
    // A compiler that cannot say where a type was read from has the records read as class files,
    // which name the types they nest through and make nothing wait. A spec's own declaration is
    // read as ever, since the processor met the spec in source.
    Compilation compilation =
        compile(
            new TypeWriter(Map.of("ContactVocabulary", CONTACT_VOCABULARY)),
            GeneratorTestHelper.withoutFileObjectLookup(
                new MappingProcessor(), new MergeProcessor()),
            List.of(),
            List.of(),
            CONTACT,
            CONTACT_DTO,
            WAITING_CONTACT_MAPPING,
            source("Order", "public record Order(String id, Contact contact) {}"),
            source("OrderDto", "public record OrderDto(String id, ContactDto contact) {}"),
            spec("OrderMapping", "Order", "OrderDto"),
            NAMED,
            REACHED,
            CARD,
            source("CardAssembly", CARD_ASSEMBLY));
    assertThat(compilation).succeededWithoutWarnings();
    Assertions.assertThat(generatedSource(compilation, "OrderMappingImpl"))
        .contains("ContactMappingImpl.INSTANCE.asValidatedPrism()");
    Assertions.assertThat(generatedSource(compilation, "CardAssemblyImpl"))
        .contains("ContactMappingImpl.INSTANCE");
  }

  @Test
  @DisplayName(
      "a spec Gradle's incremental build hands over by name is generated as from source, naming in"
          + " a static helper a type another processor writes")
  void aHandedOverSpecNamingAWrittenTypeInAStaticHelperIsGenerated() throws IOException {
    // javac never resolves again a type a class file names, though a round writes it; a static
    // helper is not read, so the spec read from its class file does not wait for ever.
    Supplier<List<Processor>> writer =
        () -> List.of(new TypeWriter(Map.of("Helper", "public final class Helper {}")));
    List<JavaFileObject> sources =
        List.of(
            source("Badge", "public record Badge(String id) {}"),
            source("BadgeDto", "public record BadgeDto(String id) {}"),
            source(
                "BadgeMapping",
                """
                @GenerateMapping
                public interface BadgeMapping extends MappingSpec<Badge, BadgeDto> {
                  static Helper helper() {
                    return null;
                  }
                }
                """));

    Reprocessing.Run fromSource =
        Reprocessing.fromSource(tmp.resolve("source"), sources, List.of(), writer);
    Reprocessing.Run fromClassNames =
        Reprocessing.fromClassNames(tmp.resolve("class-names"), sources, List.of(), writer);

    Assertions.assertThat(fromSource.generated()).containsKey(PKG_PATH + "/BadgeMappingImpl.java");
    Assertions.assertThat(fromClassNames).isEqualTo(fromSource);
  }

  @Test
  @DisplayName("a merge naming a generated type, or nesting a mapping that waits, waits too")
  void aMergeWaits() {
    Compilation compilation =
        compile(
            Map.of(
                "ContactVocabulary",
                CONTACT_VOCABULARY,
                "Audit",
                "public record Audit(String by) {}"),
            CONTACT,
            CONTACT_DTO,
            WAITING_CONTACT_MAPPING,
            NAMED,
            source("Audited", "public record Audited(Audit audit) {}"),
            source("Stamped", "public record Stamped(String id, Audit audit) {}"),
            source(
                "StampAssembly",
                """
                @GenerateMerge
                public interface StampAssembly {
                  Stamped assemble(Named named, Audited audited);
                }
                """),
            REACHED,
            CARD,
            source("CardAssembly", CARD_ASSEMBLY));
    assertThat(compilation).succeededWithoutWarnings();
    Assertions.assertThat(generatedSource(compilation, "StampAssemblyImpl")).contains("audit");
    Assertions.assertThat(generatedSource(compilation, "CardAssemblyImpl"))
        .contains("ContactMappingImpl.INSTANCE");
  }

  @Test
  @DisplayName("a merge composing a mapping that waits, as an element, waits too")
  void aMergeComposingAWaitingElementWaits() {
    Compilation compilation =
        compile(
            Map.of("ContactVocabulary", CONTACT_VOCABULARY),
            CONTACT,
            CONTACT_DTO,
            WAITING_CONTACT_MAPPING,
            PAGE,
            PAGE_DTO,
            NAMED,
            source(
                "PageMapping",
                """
                @GenerateMapping
                public interface PageMapping<T, D> extends MappingSpec<Page<T>, PageDto<D>> {
                  ValidatedPrism<D, T> items();
                }
                """),
            source("Listed", "public record Listed(PageDto<ContactDto> contacts) {}"),
            source("Roster", "public record Roster(String id, Page<Contact> contacts) {}"),
            source(
                "RosterAssembly",
                """
                @GenerateMerge
                public interface RosterAssembly {
                  Validated<NonEmptyList<FieldError>, Roster> assemble(Named named, Listed listed);
                }
                """));
    assertThat(compilation).succeededWithoutWarnings();
    Assertions.assertThat(generatedSource(compilation, "RosterAssemblyImpl"))
        .contains(
            "PageMappingImpl.<Contact, ContactDto>of("
                + "ContactMappingImpl.INSTANCE.asValidatedPrism()).asValidatedPrism()::parse");
  }

  @Test
  @DisplayName("a merge another processor writes nests through a mapping that waited before it")
  void aWrittenMergeNestsThroughAWaitingMapping() {
    Compilation compilation =
        compile(
            // The merge processor first runs in the round the merge is written into, a round after
            // the contact mapping began waiting; with no index to read, only the record of the
            // mappings the compilation has met carries the mapping to it.
            List.of("-Ahkj.mapping.index=false"),
            Map.of("ContactVocabulary", CONTACT_VOCABULARY, "CardAssembly", CARD_ASSEMBLY),
            CONTACT,
            CONTACT_DTO,
            WAITING_CONTACT_MAPPING,
            NAMED,
            REACHED,
            CARD);
    assertThat(compilation).succeededWithoutWarnings();
    Assertions.assertThat(generatedSource(compilation, "CardAssemblyImpl"))
        .contains("ContactMappingImpl.INSTANCE");
  }

  @Test
  @DisplayName("a spec arriving in a later round nests through a spec processed in an earlier one")
  void aLaterSpecNestsThroughAnEarlierOne() {
    Compilation compilation =
        compile(
            // Without the index, only the record of the specs the compilation has met carries the
            // customer mapping into the round the invoice mapping arrives in.
            List.of("-Ahkj.mapping.index=false"),
            Map.of(
                "InvoiceMapping",
                """
                @GenerateMapping
                public interface InvoiceMapping extends MappingSpec<Invoice, InvoiceDto> {}
                """),
            source("Customer", "public record Customer(String name) {}"),
            source("CustomerDto", "public record CustomerDto(String name) {}"),
            spec("CustomerMapping", "Customer", "CustomerDto"),
            source("Invoice", "public record Invoice(String id, Customer customer) {}"),
            source("InvoiceDto", "public record InvoiceDto(String id, CustomerDto customer) {}"));
    assertThat(compilation).succeededWithoutWarnings();
    Assertions.assertThat(generatedSource(compilation, "InvoiceMappingImpl"))
        .contains("CustomerMappingImpl.INSTANCE.asValidatedPrism()");
  }

  @Test
  @DisplayName("a spec naming the Impl it is generated as does not wait for it")
  void aSpecNamingItsOwnImplDoesNotWait() {
    Compilation compilation =
        compile(
            Map.of(),
            CONTACT,
            CONTACT_DTO,
            source(
                "ContactMapping",
                """
                @GenerateMapping
                public interface ContactMapping extends MappingSpec<Contact, ContactDto> {
                  // by its simple name, which resolves in the spec's own package
                  static ContactMappingImpl instance() {
                    return ContactMappingImpl.INSTANCE;
                  }

                  // and in default methods, which the Impl inherits, so the processor reads them,
                  // by its simple name and by its qualified name
                  default ContactMappingImpl same() {
                    return ContactMappingImpl.INSTANCE;
                  }

                  default com.example.rounds.ContactMappingImpl qualified() {
                    return ContactMappingImpl.INSTANCE;
                  }
                }
                """));
    assertThat(compilation).succeededWithoutWarnings();
    Assertions.assertThat(generatedSource(compilation, "ContactMappingImpl")).contains("INSTANCE");
  }

  @Test
  @DisplayName("a generated type is not taken for a same-named Impl another package's spec writes")
  void aGeneratedTypeIsNotTakenForAnotherPackagesImpl() {
    Compilation compilation =
        compile(
            // another processor writes a wire that happens to be named like an Impl
            Map.of("WidgetMappingImpl", "public record WidgetMappingImpl(String id) {}"),
            source("Badge", "public record Badge(String id) {}"),
            spec("BadgeMapping", "Badge", "WidgetMappingImpl"),
            // and a spec in another package is generated as a WidgetMappingImpl of its own
            JavaFileObjects.forSourceString(
                "com.example.elsewhere.Widget",
                "package com.example.elsewhere;\n\npublic record Widget(String id) {}"),
            JavaFileObjects.forSourceString(
                "com.example.elsewhere.WidgetDto",
                "package com.example.elsewhere;\n\npublic record WidgetDto(String id) {}"),
            JavaFileObjects.forSourceString(
                "com.example.elsewhere.WidgetMapping",
                """
                package com.example.elsewhere;

                import org.higherkindedj.optics.annotations.GenerateMapping;
                import org.higherkindedj.optics.annotations.MappingSpec;

                @GenerateMapping
                public interface WidgetMapping extends MappingSpec<Widget, WidgetDto> {}
                """));
    assertThat(compilation).succeededWithoutWarnings();
    Assertions.assertThat(generatedSource(compilation, "BadgeMappingImpl"))
        .contains("public WidgetMappingImpl build(Badge domain)");
  }

  @Test
  @DisplayName(
      "a spec still waiting when a refusal ends processing writes nothing in the last round")
  void nothingIsWrittenInTheLastRound() {
    Compilation compilation =
        compile(
            Map.of("ContactVocabulary", CONTACT_VOCABULARY),
            CONTACT,
            CONTACT_DTO,
            WAITING_CONTACT_MAPPING,
            // a merge nesting the waiting mapping, which waits with it
            NAMED,
            REACHED,
            CARD,
            source("CardAssembly", CARD_ASSEMBLY),
            source("Broken", "public record Broken(String id, Integer count) {}"),
            source("BrokenDto", "public record BrokenDto(String id, String count) {}"),
            spec("BrokenMapping", "Broken", "BrokenDto"));
    assertThat(compilation).failed();
    assertThat(compilation)
        .hadErrorContaining("target field 'BrokenDto.count' has no usable source");
    // javac makes the round after an error the last, and a file written in it gets no round of its
    // own, which javac warns about.
    Assertions.assertThat(compilation.diagnostics())
        .noneMatch(diagnostic -> diagnostic.getMessage(null).contains("created in the last round"));
  }

  @Test
  @DisplayName("a spec naming a type that never appears generates nothing, wherever it names it")
  void aTypeThatNeverAppearsIsJavacsError() {
    TypeWriter writer = new TypeWriter(Map.of());
    Compilation compilation =
        compile(
            writer,
            List.of(),
            List.of(),
            PAGE,
            PAGE_DTO,
            OUTER,
            // a spec naming nothing unresolved, and nothing a waiting spec names, so it is written
            CONTACT,
            CONTACT_DTO,
            spec("ContactMapping", "Contact", "ContactDto"),
            // a component
            source("Report", "public record Report(String id, Missing missing) {}"),
            source("ReportDto", "public record ReportDto(String id, String missing) {}"),
            spec("ReportMapping", "Report", "ReportDto"),
            // an array element
            source("Holder", "public record Holder(Missing[] items) {}"),
            source("HolderDto", "public record HolderDto(String[] items) {}"),
            spec("HolderMapping", "Holder", "HolderDto"),
            // a use site's type argument, against a generic spec
            source(
                "PageMapping",
                """
                @GenerateMapping
                public interface PageMapping<T> extends MappingSpec<Page<T>, PageDto<T>> {}
                """),
            source("Paged", "public record Paged(Page<Missing> results) {}"),
            source("PagedDto", "public record PagedDto(PageDto<Missing> results) {}"),
            spec("PagedMapping", "Paged", "PagedDto"),
            // the spec's own type argument
            spec("MissingArgMapping", "Page<Missing>", "PageDto<Missing>"),
            // an enclosing type's argument
            source("Wrapped", "public record Wrapped(Outer<Missing>.Inner value) {}"),
            source("WrappedDto", "public record WrappedDto(Outer<String>.Inner value) {}"),
            spec("WrappedMapping", "Wrapped", "WrappedDto"),
            // a spec method's parameter
            source("User", "public record User(String name) {}"),
            source("UserDto", "public record UserDto(String name) {}"),
            source(
                "UserMapping",
                """
                @GenerateMapping
                public interface UserMapping extends MappingSpec<User, UserDto> {
                  default UserDto build(Missing missing) {
                    return null;
                  }
                }
                """),
            // a spec method's thrown type
            source("Invoice", "public record Invoice(String id) {}"),
            source("InvoiceDto", "public record InvoiceDto(String id) {}"),
            source(
                "InvoiceMapping",
                """
                @GenerateMapping
                public interface InvoiceMapping extends MappingSpec<Invoice, InvoiceDto> {
                  default InvoiceDto draft() throws MissingException {
                    return null;
                  }
                }
                """),
            // a mix-in, and a mix-in's superinterface
            source("Account", "public record Account(String name) {}"),
            source("AccountDto", "public record AccountDto(String name) {}"),
            source(
                "AccountMapping",
                """
                @GenerateMapping
                public interface AccountMapping
                    extends MissingVocabulary, MappingSpec<Account, AccountDto> {}
                """),
            source(
                "PartialVocabulary", "public interface PartialVocabulary extends MissingBase {}"),
            source(
                "MemberMapping",
                """
                @GenerateMapping
                public interface MemberMapping
                    extends PartialVocabulary, MappingSpec<Account, AccountDto> {}
                """));
    assertThat(compilation).failed();
    Assertions.assertThat(compilation.errors())
        .isNotEmpty()
        .allSatisfy(
            error -> Assertions.assertThat(error.getMessage(null)).contains("cannot find symbol"));
    // compile-testing lists no generated files for a failed compilation, so the rounds' roots say
    // what was written: the contact mapping, which names nothing unresolved, and none of the specs
    // that wait.
    Assertions.assertThat(writer.roots())
        .contains(PKG + ".ContactMappingImpl")
        .doesNotContain(
            PKG + ".ReportMappingImpl",
            PKG + ".HolderMappingImpl",
            PKG + ".PagedMappingImpl",
            PKG + ".MissingArgMappingImpl",
            PKG + ".WrappedMappingImpl",
            PKG + ".UserMappingImpl",
            PKG + ".InvoiceMappingImpl",
            PKG + ".AccountMappingImpl",
            PKG + ".MemberMappingImpl");
  }

  @Nested
  @DisplayName("The interfaces a spec extends through a class file")
  class ThroughAClassFile {

    private static final String LATER = "public record Later(String v) {}";

    /** Binds the mix-in {@code Gen}'s variable to {@code Later}. */
    private static final JavaFileObject MID =
        JavaFileObjects.forSourceString(
            "com.library.Mid",
            "package com.library;\n\npublic interface Mid extends Gen<" + PKG + ".Later> {}\n");

    /**
     * A spec extending {@code Api}, whose mix-in methods it inherits at the type {@code Mid} binds.
     */
    private static final JavaFileObject ORDER_MAPPING =
        source(
            "OrderMapping",
            """
            @GenerateMapping
            public interface OrderMapping extends com.library.Api, MappingSpec<Order, OrderDto> {}
            """);

    private static final JavaFileObject ORDER =
        source("Order", "public record Order(String id) {}");

    private static final JavaFileObject ORDER_DTO =
        source("OrderDto", "public record OrderDto(String id) {}");

    /**
     * A library whose {@code Api} extends {@code Base}, which extends {@code Mid}, which extends
     * the mix-in {@code Gen<X>} carrying {@code leaf}, laid out without {@code Mid} and {@code
     * Later}: the compilation declares {@code Mid} in source, two class files behind the spec's
     * clause.
     */
    private Path library(String leaf) throws IOException {
      Compilation library =
          javac()
              .compile(
                  JavaFileObjects.forSourceString(
                      PKG + ".Later", "package " + PKG + ";\n\n" + LATER),
                  JavaFileObjects.forSourceString(
                      "com.library.Gen",
                      """
                      package com.library;

                      import org.higherkindedj.optics.validated.ValidatedPrism;

                      public interface Gen<X> {
                        %s
                      }
                      """
                          .formatted(leaf)),
                  MID,
                  JavaFileObjects.forSourceString(
                      "com.library.Base",
                      "package com.library;\n\npublic interface Base extends Mid {}\n"),
                  JavaFileObjects.forSourceString(
                      "com.library.Api",
                      "package com.library;\n\npublic interface Api extends Base {}\n"));
      assertThat(library).succeeded();
      return GeneratorTestHelper.classDirectoryWithout(
          library, tmp.resolve("library"), "com.library.Mid", PKG + ".Later");
    }

    /**
     * {@code sources} beside {@code Mid}, over the library, with another processor writing {@code
     * Later}.
     */
    private static Compilation laterWritten(Path library, JavaFileObject... sources) {
      return compile(
          new TypeWriter(Map.of("Later", LATER)),
          List.of(),
          List.of(library),
          Stream.concat(Stream.of(MID), Stream.of(sources)).toArray(JavaFileObject[]::new));
    }

    /** {@code sources} beside {@code Mid}, over the library, with {@code Later} written by hand. */
    private static Compilation laterByHand(Path library, JavaFileObject... sources) {
      return compile(
          new TypeWriter(Map.of()),
          List.of(),
          List.of(library),
          Stream.concat(Stream.of(MID, source("Later", LATER)), Stream.of(sources))
              .toArray(JavaFileObject[]::new));
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"ValidatedPrism<String, X>", "ValidatedPrism<X, String>"})
    @DisplayName(
        "a spec waits for a type an interface in source behind them binds its mix-in to, then maps"
            + " as it would were the type written by hand")
    void aSpecWaitsForATypeBoundBehindThem(String leaf) throws IOException {
      Path library = library("default " + leaf + " id() { return null; }");
      Compilation compilation = laterWritten(library, ORDER, ORDER_DTO, ORDER_MAPPING);
      Compilation byHand = laterByHand(library, ORDER, ORDER_DTO, ORDER_MAPPING);

      assertThat(compilation).succeededWithoutWarnings();
      assertThat(byHand).succeededWithoutWarnings();
      // Read against javac's placeholder, the leaf over Later would be taken for the id field.
      Assertions.assertThat(generatedSource(compilation, "OrderMappingImpl"))
          .isEqualTo(generatedSource(byHand, "OrderMappingImpl"))
          .doesNotContain("id()::parse");
    }

    @Test
    @DisplayName(
        "a field a leaf over that type does not fit is refused as it would be were the type written"
            + " by hand, with no javac error in the Impl")
    void aFieldTheLeafDoesNotFitIsRefused() throws IOException {
      Path library = library("default ValidatedPrism<String, X> total() { return null; }");
      JavaFileObject[] sources = {
        source("Money", "public record Money(String amount, String currency) {}"),
        source("Order", "public record Order(String id, Money total) {}"),
        source("OrderDto", "public record OrderDto(String id, String total) {}"),
        ORDER_MAPPING
      };
      Compilation compilation = laterWritten(library, sources);

      assertThat(compilation).failed();
      assertOnlyRefusals(compilation);
      assertThat(compilation)
          .hadErrorContaining("target field 'OrderDto.total' has no usable source");
      Assertions.assertThat(errorsOf(compilation))
          .isEqualTo(errorsOf(laterByHand(library, sources)));
    }

    @Test
    @DisplayName("a spec generates nothing where no round writes that type, leaving javac's error")
    void aSpecGeneratesNothingWhereTheTypeNeverComes() throws IOException {
      TypeWriter writer = new TypeWriter(Map.of());
      Compilation compilation =
          compile(
              writer,
              List.of(),
              List.of(library("default ValidatedPrism<String, X> id() { return null; }")),
              MID,
              ORDER,
              ORDER_DTO,
              ORDER_MAPPING);

      assertThat(compilation).failed();
      Assertions.assertThat(compilation.errors())
          .isNotEmpty()
          .allSatisfy(
              error ->
                  Assertions.assertThat(error.getMessage(null)).contains("cannot find symbol"));
      Assertions.assertThat(writer.roots()).doesNotContain(PKG + ".OrderMappingImpl");
    }

    @Test
    @DisplayName(
        "a mix-in Gradle's incremental build reads from its class file holds nothing back for a type"
            + " its own method names")
    void aClassFileMixInHoldsNothingBack() throws IOException {
      // javac never resolves again a type a class file names, though a round writes it, so a spec
      // waiting for one there would wait for ever.
      Supplier<List<Processor>> writer =
          () -> List.of(new TypeWriter(Map.of("Helper", "public final class Helper {}")));
      List<JavaFileObject> sources =
          List.of(
              source("Badge", "public record Badge(String id) {}"),
              source("BadgeDto", "public record BadgeDto(String id) {}"),
              source(
                  "BadgeHelpers",
                  """
                  public interface BadgeHelpers {
                    default Helper helper() {
                      return null;
                    }
                  }
                  """),
              source(
                  "BadgeMapping",
                  """
                  @GenerateMapping
                  public interface BadgeMapping extends BadgeHelpers, MappingSpec<Badge, BadgeDto> {}
                  """));

      Reprocessing.Run fromSource =
          Reprocessing.fromSource(tmp.resolve("source"), sources, List.of(), writer);
      Reprocessing.Run fromClassNames =
          Reprocessing.fromClassNames(tmp.resolve("class-names"), sources, List.of(), writer);

      Assertions.assertThat(fromSource.generated())
          .containsKey(PKG_PATH + "/BadgeMappingImpl.java");
      Assertions.assertThat(fromClassNames).isEqualTo(fromSource);
    }
  }

  @ParameterizedTest(name = "{0} from {1}")
  @CsvSource({
    "Money, MoneyDto",
    "java.util.List<Money>, java.util.List<MoneyDto>",
    "Money[], MoneyDto[]"
  })
  @DisplayName("a spec over a dependency's records waits with the waiting spec it nests through")
  void aSpecOverClassFileRecordsWaitsWithTheSpecItNests(String total, String totalDto)
      throws IOException {
    Compilation library =
        javac()
            .compile(
                JavaFileObjects.forSourceString(
                    "com.library.Types",
                    """
                    package com.library;

                    public final class Types {
                      private Types() {}

                      public record Money(String amount) {}

                      public record MoneyDto(String amount) {}

                      public record Order(String id, %s total) {}

                      public record OrderDto(String id, %s total) {}
                    }
                    """
                        .formatted(total, totalDto)));
    assertThat(library).succeeded();
    Path libraryClasses = GeneratorTestHelper.classDirectory(library, tmp.resolve("library"));
    Compilation compilation =
        compile(
            new TypeWriter(Map.of("MoneyVocabulary", "public interface MoneyVocabulary {}")),
            List.of(),
            List.of(libraryClasses),
            source(
                "MoneyMapping",
                """
                import com.library.Types;

                @GenerateMapping
                public interface MoneyMapping
                    extends MoneyVocabulary, MappingSpec<Types.Money, Types.MoneyDto> {}
                """),
            source(
                "OrderMapping",
                """
                import com.library.Types;

                @GenerateMapping
                public interface OrderMapping extends MappingSpec<Types.Order, Types.OrderDto> {}
                """));
    assertThat(compilation).succeededWithoutWarnings();
    Assertions.assertThat(generatedSource(compilation, "OrderMappingImpl"))
        .contains("MoneyMappingImpl.INSTANCE.asValidatedPrism()");
  }

  @Test
  @DisplayName("a spec waits in its own module, apart from a same-named spec in another module")
  void aSpecWaitsInItsOwnModule() throws IOException {
    List<Diagnostic<? extends JavaFileObject>> diagnostics =
        GeneratorTestHelper.compileModules(
            tmp,
            List.of(
                new TypeWriter(Map.of("billing/ContactVocabulary", CONTACT_VOCABULARY)),
                new MappingProcessor(),
                new MergeProcessor()),
            Map.of(
                "billing",
                List.of(CONTACT, CONTACT_DTO, WAITING_CONTACT_MAPPING),
                "shipping",
                List.of(CONTACT, CONTACT_DTO, spec("ContactMapping", "Contact", "ContactDto"))));
    // javac cannot write a type into a package two modules share, so each spec processed reports
    // the shared package, and those reports say which specs were processed: shipping's, while
    // billing's waits for its mix-in until the reports end processing.
    Assertions.assertThat(diagnostics)
        .filteredOn(diagnostic -> diagnostic.getKind() == Diagnostic.Kind.ERROR)
        .isNotEmpty()
        .allSatisfy(
            error ->
                Assertions.assertThat(error.getSource().toUri().getPath()).contains("/shipping/"));
  }

  /** The constants the annotation values of {@link LaterValue}'s rows name. */
  private static final String NAMES =
      """
      public final class Names {
        private Names() {}

        public static final String FULL = "fullName";
        public static final String COUNTS = "counts";
        public static final String HELD = "impl-constant";
        public static final boolean REMOVE = true;
      }
      """;

  private static final JavaFileObject CUSTOMER =
      source("Customer", "public record Customer(String name) {}");

  private static final JavaFileObject CUSTOMER_DTO =
      source("CustomerDto", "public record CustomerDto(String fullName) {}");

  /** Renames the customer's name to a constant another processor writes. */
  private static final JavaFileObject RENAMING_CUSTOMER_MAPPING =
      source(
          "CustomerMapping",
          """
          @GenerateMapping
          public interface CustomerMapping extends MappingSpec<Customer, CustomerDto> {
            @MapField(to = Names.FULL)
            String name();
          }
          """);

  /**
   * One shape a spec can read an HKJ annotation value through, set to a constant another processor
   * writes in its first round, with the Impls it generates.
   */
  enum LaterValue {
    RENAME(
        "a @MapField rename on the spec",
        List.of("CustomerMappingImpl"),
        CUSTOMER,
        CUSTOMER_DTO,
        RENAMING_CUSTOMER_MAPPING),
    QUALIFIED_RENAME(
        "a @MapField rename naming the constant by its qualified name",
        List.of("CustomerMappingImpl"),
        CUSTOMER,
        CUSTOMER_DTO,
        source(
            "CustomerMapping",
            """
            @GenerateMapping
            public interface CustomerMapping extends MappingSpec<Customer, CustomerDto> {
              @MapField(to = com.example.rounds.Names.FULL)
              String name();
            }
            """)),
    MIX_IN_RENAME(
        "a @MapField rename on a mix-in the spec extends",
        List.of("CustomerMappingImpl"),
        CUSTOMER,
        CUSTOMER_DTO,
        source(
            "CustomerVocabulary",
            """
            public interface CustomerVocabulary {
              @MapField(to = Names.FULL)
              String name();
            }
            """),
        source(
            "CustomerMapping",
            """
            @GenerateMapping
            public interface CustomerMapping
                extends CustomerVocabulary, MappingSpec<Customer, CustomerDto> {}
            """)),
    KEY_LEAF(
        "a @MapKey key leaf",
        List.of("TallyMappingImpl"),
        source("Tally", "public record Tally(Map<Integer, String> counts) {}"),
        source("TallyDto", "public record TallyDto(Map<String, String> counts) {}"),
        source(
            "TallyMapping",
            """
            @GenerateMapping
            public interface TallyMapping extends MappingSpec<Tally, TallyDto> {
              @MapKey(Names.COUNTS)
              default ValidatedPrism<String, Integer> countKey() {
                return StandardCodecs.intFromString();
              }
            }
            """)),
    NESTED(
        "a spec nesting a spec with a @MapField rename",
        List.of("CustomerMappingImpl", "OrderMappingImpl"),
        CUSTOMER,
        CUSTOMER_DTO,
        RENAMING_CUSTOMER_MAPPING,
        source("Order", "public record Order(String id, Customer customer) {}"),
        source("OrderDto", "public record OrderDto(String id, CustomerDto customer) {}"),
        spec("OrderMapping", "Order", "OrderDto")),
    MERGED(
        "a merge nesting a spec with a @MapField rename",
        List.of("CustomerMappingImpl", "AccountAssemblyImpl"),
        CUSTOMER,
        CUSTOMER_DTO,
        RENAMING_CUSTOMER_MAPPING,
        NAMED,
        source("Holder", "public record Holder(CustomerDto customer) {}"),
        source("Account", "public record Account(String id, Customer customer) {}"),
        source(
            "AccountAssembly",
            """
            @GenerateMerge
            public interface AccountAssembly {
              Validated<NonEmptyList<FieldError>, Account> assemble(Named named, Holder holder);
            }
            """));

    private final String description;
    private final List<String> impls;
    private final List<JavaFileObject> sources;

    LaterValue(String description, List<String> impls, JavaFileObject... sources) {
      this.description = description;
      this.impls = impls;
      this.sources = List.of(sources);
    }

    @Override
    public String toString() {
      return description;
    }
  }

  @Nested
  @DisplayName("Each HKJ annotation value a spec reads, set to a constant a later round brings")
  class LaterValues {

    @ParameterizedTest(name = "{0}")
    @EnumSource(LaterValue.class)
    @DisplayName("a spec waits for the constant, and maps as it would were it written by hand")
    void aSpecWaitsForTheConstant(LaterValue later) {
      Compilation compilation =
          compile(Map.of("Names", NAMES), later.sources.toArray(JavaFileObject[]::new));
      Compilation byHand =
          compile(
              Map.of(),
              Stream.concat(later.sources.stream(), Stream.of(source("Names", NAMES)))
                  .toArray(JavaFileObject[]::new));

      assertThat(compilation).succeededWithoutWarnings();
      assertThat(byHand).succeededWithoutWarnings();
      Assertions.assertThat(later.impls)
          .allSatisfy(
              impl ->
                  Assertions.assertThat(generatedSource(compilation, impl))
                      .isEqualTo(generatedSource(byHand, impl)));
    }

    @Test
    @DisplayName(
        "where the compiler cannot say which file a mix-in came from, a spec still waits for the"
            + " constant the mix-in's rename names")
    void aMixInsConstantWaitsWithoutAFileObjectLookup() {
      // Read without a file lookup, the mix-in counts as a class file, whose types make nothing
      // wait; its annotation values are read all the same, as a class file holds no mark.
      JavaFileObject[] sources = LaterValue.MIX_IN_RENAME.sources.toArray(JavaFileObject[]::new);
      Compilation compilation =
          compile(
              new TypeWriter(Map.of("Names", NAMES)),
              GeneratorTestHelper.withoutFileObjectLookup(
                  new MappingProcessor(), new MergeProcessor()),
              List.of(),
              List.of(),
              sources);
      Compilation byHand =
          compile(
              Map.of(),
              Stream.concat(Stream.of(sources), Stream.of(source("Names", NAMES)))
                  .toArray(JavaFileObject[]::new));

      assertThat(compilation).succeededWithoutWarnings();
      Assertions.assertThat(generatedSource(compilation, "CustomerMappingImpl"))
          .isEqualTo(generatedSource(byHand, "CustomerMappingImpl"));
    }

    @Test
    @DisplayName(
        "a value of an annotation the mapping processor does not read does not hold a spec back")
    void anotherAnnotationsValueDoesNotWait() {
      TypeWriter writer = new TypeWriter(Map.of());
      Compilation compilation =
          compile(
              writer,
              List.of(),
              List.of(),
              CUSTOMER,
              source("CustomerDto", "public record CustomerDto(String name) {}"),
              source(
                  "CustomerMapping",
                  """
                  @GenerateMapping
                  public interface CustomerMapping extends MappingSpec<Customer, CustomerDto> {
                    // another library's annotation
                    @Deprecated(since = Names.FULL)
                    default String note() {
                      return "";
                    }

                    // an HKJ annotation the optics generators read
                    @org.higherkindedj.optics.annotations.InstanceOf(Missing.class)
                    default String other() {
                      return "";
                    }
                  }
                  """));

      assertThat(compilation).failed();
      Assertions.assertThat(compilation.errors())
          .isNotEmpty()
          .allSatisfy(
              error ->
                  Assertions.assertThat(error.getMessage(null)).contains("cannot find symbol"));
      Assertions.assertThat(writer.roots()).contains(PKG + ".CustomerMappingImpl");
    }

    @Test
    @DisplayName(
        "a @SuppressWarnings id a later round brings keeps a spec's held Impl quiet, as written by"
            + " hand")
    void aLaterSuppressionKeepsAHeldImplQuiet() {
      JavaFileObject spec =
          source(
              "CustomerMapping",
              """
              @GenerateMapping
              public interface CustomerMapping extends MappingSpec<Customer, CustomerDto> {
                @SuppressWarnings(Names.HELD)
                CustomerMappingImpl HELD = CustomerMappingImpl.INSTANCE;

                @MapField(to = "fullName")
                String name();
              }
              """);
      Compilation compilation = compile(Map.of("Names", NAMES), CUSTOMER, CUSTOMER_DTO, spec);
      Compilation byHand = compile(Map.of(), CUSTOMER, CUSTOMER_DTO, spec, source("Names", NAMES));

      assertThat(compilation).succeededWithoutWarnings();
      assertThat(byHand).succeededWithoutWarnings();
      Assertions.assertThat(generatedSource(compilation, "CustomerMappingImpl"))
          .isEqualTo(generatedSource(byHand, "CustomerMappingImpl"));
    }

    @Test
    @DisplayName(
        "a component deprecated for removal by a constant a later round brings is suppressed, in a"
            + " mapping and a merge")
    void aLaterForRemovalIsSuppressedBothWays() {
      Compilation compilation =
          compile(
              Map.of("Names", NAMES),
              source(
                  "Customer",
                  """
                  public record Customer(@Deprecated(forRemoval = Names.REMOVE) String name) {}
                  """),
              CUSTOMER_DTO,
              RENAMING_CUSTOMER_MAPPING,
              source(
                  "Badge",
                  "public record Badge(@Deprecated(forRemoval = Names.REMOVE) String id) {}"),
              source("Aged", "public record Aged(int age) {}"),
              source("Person", "public record Person(String id, int age) {}"),
              source(
                  "PersonAssembly",
                  """
                  @GenerateMerge
                  public interface PersonAssembly {
                    Person assemble(Badge badge, Aged aged);
                  }
                  """));

      assertThat(compilation).succeededWithoutWarnings();
      // The mapping waits for its rename's constant, so it reads the resolved one.
      Assertions.assertThat(generatedSource(compilation, "CustomerMappingImpl"))
          .contains("@SuppressWarnings(\"removal\")");
      // The merge reads the component in the round the constant is missing, so it suppresses the
      // use whichever way the constant resolves.
      Assertions.assertThat(generatedSource(compilation, "PersonAssemblyImpl"))
          .contains("@SuppressWarnings({\"deprecation\", \"removal\"})");
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(LaterValue.class)
    @DisplayName("a constant no round brings generates nothing, and is javac's error on the spec")
    void aConstantThatNeverAppearsIsJavacsError(LaterValue later) {
      TypeWriter writer = new TypeWriter(Map.of());
      Compilation compilation =
          compile(writer, List.of(), List.of(), later.sources.toArray(JavaFileObject[]::new));

      assertThat(compilation).failed();
      Assertions.assertThat(compilation.errors())
          .isNotEmpty()
          .allSatisfy(
              error -> {
                Assertions.assertThat(error.getMessage(null)).contains("cannot find symbol");
                Assertions.assertThat(error.getSource()).isNotNull();
                Assertions.assertThat(error.getSource().getName()).doesNotContain("Impl");
              });
      Assertions.assertThat(writer.roots())
          .doesNotContainAnyElementsOf(later.impls.stream().map(impl -> PKG + "." + impl).toList());
    }
  }

  /**
   * A place a spec's classification reads the type written there, set to the Impl another spec is
   * generated as. Read before that Impl is written, javac's placeholder for it passes for any type,
   * and an Impl generated against it would not compile.
   */
  enum ImplPlace {
    DOMAIN_COMPONENT(
        "a domain component, beside a String wire component",
        Optional.empty(),
        source("Holder", "public record Holder(String id, ContactMappingImpl m) {}"),
        source("HolderDto", "public record HolderDto(String id, String m) {}"),
        spec("HolderMapping", "Holder", "HolderDto")),
    WIRE_COMPONENT(
        "a wire component, beside a String domain component",
        Optional.empty(),
        source("Holder", "public record Holder(String id, String m) {}"),
        source("HolderDto", "public record HolderDto(String id, ContactMappingImpl m) {}"),
        spec("HolderMapping", "Holder", "HolderDto")),
    LIST_ELEMENT(
        "a domain list's element, beside a list of String",
        Optional.empty(),
        source("Holder", "public record Holder(String id, List<ContactMappingImpl> m) {}"),
        source("HolderDto", "public record HolderDto(String id, List<String> m) {}"),
        spec("HolderMapping", "Holder", "HolderDto")),
    BEAN_PROPERTY(
        "a wire bean's property, beside a String domain component",
        Optional.empty(),
        source("Holder", "public record Holder(String id, String m) {}"),
        source(
            "HolderDto",
            """
            public class HolderDto {
              private String id;
              private ContactMappingImpl m;

              public String getId() {
                return id;
              }

              public void setId(String id) {
                this.id = id;
              }

              public ContactMappingImpl getM() {
                return m;
              }

              public void setM(ContactMappingImpl m) {
                this.m = m;
              }
            }
            """),
        spec("HolderMapping", "Holder", "HolderDto")),
    LEAF_DOMAIN_SIDE(
        "the domain side of a default leaf named after a String component",
        Optional.of("BadgeMappingImpl"),
        source("Badge", "public record Badge(String id) {}"),
        source("BadgeDto", "public record BadgeDto(String id) {}"),
        source(
            "BadgeMapping",
            """
            @GenerateMapping
            public interface BadgeMapping extends MappingSpec<Badge, BadgeDto> {
              default ValidatedPrism<String, ContactMappingImpl> id() {
                return null;
              }
            }
            """)),
    LEAF_WIRE_SIDE(
        "the wire side of a default leaf named after a String component",
        Optional.of("BadgeMappingImpl"),
        source("Badge", "public record Badge(String id) {}"),
        source("BadgeDto", "public record BadgeDto(String id) {}"),
        source(
            "BadgeMapping",
            """
            @GenerateMapping
            public interface BadgeMapping extends MappingSpec<Badge, BadgeDto> {
              default ValidatedPrism<ContactMappingImpl, String> id() {
                return null;
              }
            }
            """)),
    PAIR_TYPE_ARGUMENT(
        "a type argument of the spec's own pair, beside a spec over another instantiation",
        Optional.empty(),
        PAGE,
        PAGE_DTO,
        source(
            "ImplPageMapping",
            """
            @GenerateMapping
            public interface ImplPageMapping
                extends MappingSpec<Page<ContactMappingImpl>, PageDto<ContactMappingImpl>> {}
            """),
        source("Catalog", "public record Catalog(String id, Page<String> page) {}"),
        source("CatalogDto", "public record CatalogDto(String id, PageDto<String> page) {}"),
        spec("CatalogMapping", "Catalog", "CatalogDto")),
    MERGE_SOURCE_COMPONENT(
        "a merge source's component, beside a String target component",
        Optional.empty(),
        NAMED,
        source("Extra", "public record Extra(ContactMappingImpl m) {}"),
        source("Label", "public record Label(String id, String m) {}"),
        source(
            "LabelAssembly",
            """
            @GenerateMerge
            public interface LabelAssembly {
              Validated<NonEmptyList<FieldError>, Label> assemble(Named named, Extra extra);
            }
            """));

    private final String description;
    private final Optional<String> generated;
    private final List<JavaFileObject> sources;

    /**
     * @param generated the Impl the naming spec is generated as, where it is generated; where it is
     *     not, the processor refuses the spec
     */
    ImplPlace(String description, Optional<String> generated, JavaFileObject... sources) {
      this.description = description;
      this.generated = generated;
      this.sources = List.of(sources);
    }

    @Override
    public String toString() {
      return description;
    }
  }

  @Nested
  @DisplayName("A spec naming the Impl another spec is generated as")
  class AnotherSpecsImpl {

    /** The contact pair and its spec, generated as the {@code ContactMappingImpl} named here. */
    private static final List<JavaFileObject> CONTACT_SPEC =
        List.of(CONTACT, CONTACT_DTO, spec("ContactMapping", "Contact", "ContactDto"));

    private static final JavaFileObject BADGE =
        source("Badge", "public record Badge(String id) {}");

    private static final JavaFileObject BADGE_DTO =
        source("BadgeDto", "public record BadgeDto(String id) {}");

    private static final JavaFileObject NOTE = source("Note", "public record Note(String note) {}");

    private static final JavaFileObject LABEL =
        source("Label", "public record Label(String id, String note) {}");

    private static final JavaFileObject NAMED_DTO =
        source("NamedDto", "public record NamedDto(String id) {}");

    @ParameterizedTest(name = "{0}")
    @EnumSource(ImplPlace.class)
    @DisplayName(
        "a spec waits for the Impl, and is classified as it is with that Impl on the classpath")
    void aSpecIsClassifiedAgainstTheWrittenImpl(ImplPlace place) throws IOException {
      Compilation beside =
          compile(
              Map.of(),
              Stream.concat(CONTACT_SPEC.stream(), place.sources.stream())
                  .toArray(JavaFileObject[]::new));
      Compilation library = compile(Map.of(), CONTACT_SPEC.toArray(JavaFileObject[]::new));
      assertThat(library).succeededWithoutWarnings();
      Compilation onClasspath =
          compile(
              new TypeWriter(Map.of()),
              List.of(),
              List.of(GeneratorTestHelper.classDirectory(library, tmp.resolve("library"))),
              place.sources.toArray(JavaFileObject[]::new));

      place.generated.ifPresentOrElse(
          impl -> {
            assertThat(beside).succeededWithoutWarnings();
            assertThat(onClasspath).succeededWithoutWarnings();
            Assertions.assertThat(generatedSource(beside, impl))
                .isEqualTo(generatedSource(onClasspath, impl));
          },
          () ->
              // the processor's own refusal, in place of javac's errors in an Impl generated
              // against the placeholder
              Assertions.assertThat(errorsOf(beside))
                  .isNotEmpty()
                  .allSatisfy(error -> Assertions.assertThat(error).startsWith("@Generate"))
                  .isEqualTo(errorsOf(onClasspath)));
    }

    @Nested
    @DisplayName("The specs generated, in the round after the Impl they wait for")
    class Generated {
      @Test
      @DisplayName("a spec naming it in a helper waits a round, and is generated")
      void aSpecNamingItInAHelperIsGenerated() {
        Compilation compilation =
            compile(
                Map.of(),
                CONTACT,
                CONTACT_DTO,
                spec("ContactMapping", "Contact", "ContactDto"),
                BADGE,
                BADGE_DTO,
                source(
                    "BadgeMapping",
                    """
                    @GenerateMapping
                    public interface BadgeMapping extends MappingSpec<Badge, BadgeDto> {
                      static ContactMappingImpl contacts() {
                        return ContactMappingImpl.INSTANCE;
                      }

                      default ContactMappingImpl sameContacts() {
                        return ContactMappingImpl.INSTANCE;
                      }
                    }
                    """));

        assertThat(compilation).succeededWithoutWarnings();
        Assertions.assertThat(generatedSource(compilation, "BadgeMappingImpl"))
            .contains("new BadgeDto(domain.id())");
      }

      @ParameterizedTest(name = "{0}")
      @ValueSource(strings = {"static", "private"})
      @DisplayName(
          "a spec naming in a static or private helper the Impl of one naming its own is generated")
      void aSpecNamingInAStaticOrPrivateHelperTheImplOfOneNamingItsOwnIsGenerated(String modifier) {
        // The Impl inherits neither, so classification never reads what the helper names; read,
        // the two specs would wait for each other.
        Compilation compilation =
            compile(
                Map.of(),
                CONTACT,
                CONTACT_DTO,
                source(
                    "ContactMapping",
                    """
                    @GenerateMapping
                    public interface ContactMapping extends MappingSpec<Contact, ContactDto> {
                      default BadgeMappingImpl badges() {
                        return BadgeMappingImpl.INSTANCE;
                      }
                    }
                    """),
                BADGE,
                BADGE_DTO,
                source(
                    "BadgeMapping",
                    """
                    @GenerateMapping
                    public interface BadgeMapping extends MappingSpec<Badge, BadgeDto> {
                      %s ContactMappingImpl contacts() {
                        return ContactMappingImpl.INSTANCE;
                      }
                    }
                    """
                        .formatted(modifier)));

        assertThat(compilation).succeededWithoutWarnings();
        Assertions.assertThat(generatedSource(compilation, "ContactMappingImpl"))
            .contains("INSTANCE");
        Assertions.assertThat(generatedSource(compilation, "BadgeMappingImpl"))
            .contains("INSTANCE");
      }

      @Test
      @DisplayName("a merge's static helper naming a mapping's Impl does not hold the merge back")
      void aMergesStaticHelperDoesNotHoldItBack() {
        // The mapping waits for the merge's Impl, which its default helper names, and the merge,
        // whose static helper the Impl does not inherit, is generated first.
        Compilation compilation =
            compile(
                Map.of(),
                CONTACT,
                CONTACT_DTO,
                naming("ContactMapping", "Contact", "ContactDto", "LabelAssemblyImpl"),
                NAMED,
                NOTE,
                LABEL,
                source(
                    "LabelAssembly",
                    """
                    @GenerateMerge
                    public interface LabelAssembly {
                      Label assemble(Named named, Note note);

                      static ContactMappingImpl contacts() {
                        return ContactMappingImpl.INSTANCE;
                      }
                    }
                    """));

        assertThat(compilation).succeededWithoutWarnings();
        Assertions.assertThat(generatedSource(compilation, "ContactMappingImpl"))
            .contains("INSTANCE");
        Assertions.assertThat(generatedSource(compilation, "LabelAssemblyImpl"))
            .contains("assemble");
      }

      @Test
      @DisplayName("a spec naming the Impl of a spec nesting it is generated after that spec")
      void aSpecNamingTheImplOfASpecNestingItIsGenerated() {
        // The line mapping waits only for the order mapping's Impl, so it registers, and the order
        // mapping nests it in the first round.
        Compilation compilation =
            compile(
                Map.of(),
                source("Line", "public record Line(String sku) {}"),
                source("LineDto", "public record LineDto(String sku) {}"),
                naming("LineMapping", "Line", "LineDto", "OrderMappingImpl"),
                source("Order", "public record Order(String id, Line line) {}"),
                source("OrderDto", "public record OrderDto(String id, LineDto line) {}"),
                spec("OrderMapping", "Order", "OrderDto"));

        assertThat(compilation).succeededWithoutWarnings();
        Assertions.assertThat(generatedSource(compilation, "OrderMappingImpl"))
            .contains("LineMappingImpl.INSTANCE.asValidatedPrism()");
        Assertions.assertThat(generatedSource(compilation, "LineMappingImpl")).contains("INSTANCE");
      }

      @Test
      @DisplayName("a mapping naming the Impl of a merge nesting it is generated after that merge")
      void aMappingNamingTheImplOfAMergeNestingItIsGenerated() {
        Compilation compilation =
            compile(
                Map.of(),
                CONTACT,
                CONTACT_DTO,
                naming("ContactMapping", "Contact", "ContactDto", "CardAssemblyImpl"),
                NAMED,
                REACHED,
                CARD,
                source("CardAssembly", CARD_ASSEMBLY));

        assertThat(compilation).succeededWithoutWarnings();
        Assertions.assertThat(generatedSource(compilation, "CardAssemblyImpl"))
            .contains("ContactMappingImpl.INSTANCE");
        Assertions.assertThat(generatedSource(compilation, "ContactMappingImpl"))
            .contains("INSTANCE");
      }

      @Test
      @DisplayName(
          "specs sharing a domain type do not wait for each other, one naming the other's Impl")
      void specsSharingADomainTypeDoNotWaitForEachOther() {
        // Each names its own domain, which the other maps too; neither nests the other.
        Compilation compilation =
            compile(
                Map.of(),
                source("Order", "public record Order(String id) {}"),
                source("OrderSummary", "public record OrderSummary(String id) {}"),
                source("OrderDetail", "public record OrderDetail(String id) {}"),
                spec("OrderSummaryMapping", "Order", "OrderSummary"),
                naming("OrderDetailMapping", "Order", "OrderDetail", "OrderSummaryMappingImpl"));

        assertThat(compilation).succeededWithoutWarnings();
        Assertions.assertThat(generatedSource(compilation, "OrderDetailMappingImpl"))
            .contains("INSTANCE");
      }

      @Test
      @DisplayName(
          "specs chained through one type do not wait for each other, one naming the other's Impl")
      void specsChainedThroughATypeDoNotWaitForEachOther() {
        // One maps to the wire the other maps from; neither nests the other.
        Compilation compilation =
            compile(
                Map.of(),
                source("Order", "public record Order(String id) {}"),
                source("OrderDto", "public record OrderDto(String id) {}"),
                source("OrderView", "public record OrderView(String id) {}"),
                naming("OrderMapping", "Order", "OrderDto", "OrderViewMappingImpl"),
                spec("OrderViewMapping", "OrderDto", "OrderView"));

        assertThat(compilation).succeededWithoutWarnings();
        Assertions.assertThat(generatedSource(compilation, "OrderMappingImpl"))
            .contains("INSTANCE");
      }

      @Test
      @DisplayName(
          "specs sharing a domain type do not wait for each other, one importing the other's Impl")
      void specsSharingADomainTypeDoNotWaitForEachOtherAcrossPackages() {
        // javac leaves the imported name unqualified, so it is taken for the other spec's Impl by
        // its simple name, and the spec importing it holds no spec sharing its domain back.
        Compilation compilation =
            compile(
                Map.of(),
                inPackage("a", "Order", "public record Order(String id) {}"),
                inPackage("a", "OrderSummary", "public record OrderSummary(String id) {}"),
                inPackage(
                    "a",
                    "OrderSummaryMapping",
                    """
                    import org.higherkindedj.optics.annotations.GenerateMapping;
                    import org.higherkindedj.optics.annotations.MappingSpec;

                    @GenerateMapping
                    public interface OrderSummaryMapping extends MappingSpec<Order, OrderSummary> {}
                    """),
                inPackage("b", "OrderDetail", "public record OrderDetail(String id) {}"),
                inPackage(
                    "b",
                    "OrderDetailMapping",
                    "import com.example.a.Order;\nimport com.example.a.OrderSummaryMappingImpl;\n"
                        + namingSpec(
                            "OrderDetailMapping",
                            "Order",
                            "OrderDetail",
                            "OrderSummaryMappingImpl")));

        assertThat(compilation).succeededWithoutWarnings();
      }

      @Test
      @DisplayName(
          "a spec importing its own Impl through a mix-in of another package does not wait")
      void aSpecImportingItsOwnImplThroughAMixInDoesNotWait() {
        Compilation compilation =
            compile(
                Map.of(),
                inPackage("a", "Contact", "public record Contact(String name) {}"),
                inPackage("a", "ContactDto", "public record ContactDto(String name) {}"),
                inPackage(
                    "c",
                    "Contacts",
                    """
                    import com.example.a.ContactMappingImpl;

                    public interface Contacts {
                      default ContactMappingImpl same() {
                        return null;
                      }
                    }
                    """),
                inPackage(
                    "a",
                    "ContactMapping",
                    """
                    import com.example.c.Contacts;
                    import org.higherkindedj.optics.annotations.GenerateMapping;
                    import org.higherkindedj.optics.annotations.MappingSpec;

                    @GenerateMapping
                    public interface ContactMapping extends Contacts, MappingSpec<Contact, ContactDto> {}
                    """));

        assertThat(compilation).succeededWithoutWarnings();
      }

      @Test
      @DisplayName(
          "a mapping naming a merge's Impl, met in the same round, blocks no spec nesting it")
      void aMappingNamingAMergesImplBlocksNoSpecNestingIt() {
        // The mapping processor runs first in a round, so it records the round's merges itself, to
        // take the merge's Impl for one rather than a type another processor writes.
        Compilation compilation =
            compile(
                Map.of(),
                CONTACT,
                CONTACT_DTO,
                naming("ContactMapping", "Contact", "ContactDto", "LabelAssemblyImpl"),
                NAMED,
                NOTE,
                LABEL,
                source(
                    "LabelAssembly",
                    """
                    @GenerateMerge
                    public interface LabelAssembly {
                      Label assemble(Named named, Note note);

                      default CardMappingImpl cards() {
                        return null;
                      }
                    }
                    """),
                CARD,
                source("CardDto", "public record CardDto(String id, ContactDto contact) {}"),
                spec("CardMapping", "Card", "CardDto"));

        assertThat(compilation).succeededWithoutWarnings();
        Assertions.assertThat(generatedSource(compilation, "CardMappingImpl"))
            .contains("ContactMappingImpl.INSTANCE.asValidatedPrism()");
      }

      @Test
      @DisplayName(
          "a spec waiting for another spec's Impl is nested with the halves it is generated with")
      void aWaitingSpecIsNestedWithItsHalves() {
        // The line mapping registers while it waits, with the two halves the pet mapping's
        // read-only id gives it, and the order mapping nests it so in the first round.
        Compilation compilation =
            compile(
                Map.of(),
                source("Pet", "public record Pet(Long id, String name) {}"),
                source(
                    "PetModel",
                    """
                    public class PetModel {
                      private Long id;
                      private String name;

                      public Long getId() {
                        return id;
                      }

                      public String getName() {
                        return name;
                      }

                      public void setName(String name) {
                        this.name = name;
                      }
                    }
                    """),
                source(
                    "PetMapping",
                    """
                    import org.higherkindedj.optics.annotations.ReadOnly;

                    @GenerateMapping
                    public interface PetMapping extends MappingSpec<Pet, PetModel> {
                      @ReadOnly
                      Long id();
                    }
                    """),
                source("Line", "public record Line(String sku, Pet pet) {}"),
                source("LineDto", "public record LineDto(String sku, PetModel pet) {}"),
                naming("LineMapping", "Line", "LineDto", "OrderMappingImpl"),
                source("Order", "public record Order(String id, Line line) {}"),
                source("OrderDto", "public record OrderDto(String id, LineDto line) {}"),
                spec("OrderMapping", "Order", "OrderDto"));

        assertThat(compilation).succeeded();
        Assertions.assertThat(generatedSource(compilation, "OrderMappingImpl"))
            .contains("LineMappingImpl.INSTANCE.asValidatedBuild()")
            .contains("LineMappingImpl.INSTANCE.asValidatedParse()");
        Assertions.assertThat(generatedSource(compilation, "LineMappingImpl"))
            .contains("asValidatedBuild()")
            .doesNotContain("asValidatedPrism()");
      }

      @Test
      @DisplayName(
          "a spec naming its own Impl over a type a blocked spec maps is not held back with it")
      void aSpecNamingItsOwnImplOverABlockedSpecsTypeIsGenerated() {
        // The box mapping reads its own Impl as written and nothing inside it, so the stamp DTO
        // there names no pair of the stamp mapping, blocked on that Impl in its domain. The box
        // mapping is generated in the first round, and the stamp mapping in the next.
        Compilation compilation =
            compile(
                Map.of(),
                source("Box", "public record Box<T>(String id) {}"),
                source("BoxWire", "public record BoxWire<T>(String id) {}"),
                source(
                    "BoxMapping",
                    """
                    @GenerateMapping
                    public interface BoxMapping<T> extends MappingSpec<Box<T>, BoxWire<T>> {
                      default BoxMappingImpl<StampDto> helper() {
                        return null;
                      }
                    }
                    """),
                source("Stamp", "public record Stamp<T>(String id) {}"),
                source("StampDto", "public record StampDto(String id) {}"),
                spec("StampMapping", "Stamp<BoxMappingImpl<StampDto>>", "StampDto"));

        assertThat(compilation).succeededWithoutWarnings();
        Assertions.assertThat(generatedSource(compilation, "BoxMappingImpl"))
            .contains("class BoxMappingImpl<T>");
        Assertions.assertThat(generatedSource(compilation, "StampMappingImpl"))
            .contains("new StampDto(domain.id())");
      }

      @Test
      @DisplayName(
          "a spec waiting for an Impl over a type a blocked spec maps blocks no spec nesting it")
      void aSpecWaitingForAnImplOverABlockedSpecsTypeBlocksNoSpecNestingIt() {
        // The crate mapping waits for the slip mapping's Impl, and reads nothing inside it until
        // that is written, so the ticket there names no pair of the slip mapping, blocked on the
        // parcel mapping's Impl in its domain. The parcel mapping nests the crate mapping in the
        // first round, the slip mapping is generated in the next, and the crate mapping last.
        Compilation compilation =
            compile(
                Map.of(),
                source("Slip", "public record Slip<A, B>(String id) {}"),
                source("Ticket", "public record Ticket(String id) {}"),
                source(
                    "SlipMapping",
                    """
                    @GenerateMapping
                    public interface SlipMapping<T>
                        extends MappingSpec<Slip<ParcelMappingImpl, T>, Ticket> {}
                    """),
                source("Crate", "public record Crate(String id) {}"),
                source("CrateDto", "public record CrateDto(String id) {}"),
                naming("CrateMapping", "Crate", "CrateDto", "SlipMappingImpl<Ticket>"),
                source("Parcel", "public record Parcel(String id, Crate crate) {}"),
                source("ParcelDto", "public record ParcelDto(String id, CrateDto crate) {}"),
                spec("ParcelMapping", "Parcel", "ParcelDto"));

        assertThat(compilation).succeededWithoutWarnings();
        Assertions.assertThat(generatedSource(compilation, "ParcelMappingImpl"))
            .contains("CrateMappingImpl.INSTANCE.asValidatedPrism()");
        Assertions.assertThat(generatedSource(compilation, "SlipMappingImpl"))
            .contains("class SlipMappingImpl<T>");
        Assertions.assertThat(generatedSource(compilation, "CrateMappingImpl"))
            .contains("INSTANCE");
      }
    }

    @Nested
    @DisplayName("The specs that wait for each other, or for one never generated")
    class Reported {
      @Test
      @DisplayName(
          "specs naming each other's Impl generate nothing and say so, as does a spec naming theirs")
      void specsNamingEachOthersImplSaySo() {
        TypeWriter writer = new TypeWriter(Map.of());
        Compilation compilation =
            compile(
                writer,
                List.of(),
                List.of(),
                CONTACT,
                CONTACT_DTO,
                naming("ContactMapping", "Contact", "ContactDto", "BadgeMappingImpl"),
                BADGE,
                BADGE_DTO,
                naming("BadgeMapping", "Badge", "BadgeDto", PKG + ".ContactMappingImpl"),
                NAMED,
                NAMED_DTO,
                naming("NamedMapping", "Named", "NamedDto", "ContactMappingImpl"),
                // a qualified name no spec's Impl has is javac's error alone
                source("Gone", "public record Gone(String id) {}"),
                source("GoneDto", "public record GoneDto(String id) {}"),
                naming("GoneMapping", "Gone", "GoneDto", "com.example.gone.GoneMappingImpl"));

        assertThat(compilation).failed();
        assertThat(compilation)
            .hadErrorContaining(
                "@GenerateMapping: generated nothing for 'ContactMapping', which names"
                    + " BadgeMappingImpl: no round wrote it, as BadgeMapping, the spec it is"
                    + " generated from, cannot be generated before ContactMapping is.");
        assertThat(compilation)
            .hadErrorContaining(
                "@GenerateMapping: generated nothing for 'BadgeMapping', which names"
                    + " ContactMappingImpl: no round wrote it, as ContactMapping, the spec it is"
                    + " generated from, cannot be generated before BadgeMapping is.");
        assertThat(compilation)
            .hadErrorContaining(
                "@GenerateMapping: generated nothing for 'NamedMapping', which names"
                    + " ContactMappingImpl: no round wrote it, as ContactMapping, the spec it is"
                    + " generated from, waits too, and was never generated.");
        Assertions.assertThat(errorsOf(compilation))
            .noneMatch(error -> error.contains("generated nothing for 'GoneMapping'"));
        Assertions.assertThat(writer.roots())
            .doesNotContain(
                PKG + ".ContactMappingImpl", PKG + ".BadgeMappingImpl", PKG + ".NamedMappingImpl");
      }

      @Test
      @DisplayName("specs importing each other's Impl from another package say why they wait")
      void specsImportingEachOthersImplSayWhy() {
        Compilation compilation =
            compile(
                Map.of(),
                inPackage("a", "Contact", "public record Contact(String name) {}"),
                inPackage("a", "ContactDto", "public record ContactDto(String name) {}"),
                inPackage(
                    "a",
                    "ContactMapping",
                    "import com.example.b.BadgeMappingImpl;\n"
                        + namingSpec(
                            "ContactMapping", "Contact", "ContactDto", "BadgeMappingImpl")),
                inPackage("b", "Badge", "public record Badge(String id) {}"),
                inPackage("b", "BadgeDto", "public record BadgeDto(String id) {}"),
                inPackage(
                    "b",
                    "BadgeMapping",
                    "import com.example.a.ContactMappingImpl;\n"
                        + namingSpec("BadgeMapping", "Badge", "BadgeDto", "ContactMappingImpl")));

        assertThat(compilation).failed();
        assertThat(compilation)
            .hadErrorContaining(
                "generated nothing for 'ContactMapping', which names BadgeMappingImpl: no round wrote"
                    + " it, as BadgeMapping, the spec it is generated from, cannot be generated before"
                    + " ContactMapping is.");
        assertThat(compilation)
            .hadErrorContaining(
                "generated nothing for 'BadgeMapping', which names ContactMappingImpl: no round wrote"
                    + " it, as ContactMapping, the spec it is generated from, cannot be generated"
                    + " before BadgeMapping is.");
      }

      @Test
      @DisplayName("a simple name two unwritten specs' Impls share is not taken for either")
      void aSharedSimpleNameIsNotAttributed() {
        Compilation compilation =
            compile(
                Map.of(),
                inPackage("x", "Contact", "public record Contact(String name) {}"),
                inPackage("x", "ContactDto", "public record ContactDto(String name) {}"),
                inPackage(
                    "x",
                    "ContactMapping",
                    namingSpec(
                        "ContactMapping",
                        "Contact",
                        "ContactDto",
                        "com.example.z.BadgeMappingImpl")),
                inPackage("y", "Contact", "public record Contact(String name) {}"),
                inPackage("y", "ContactDto", "public record ContactDto(String name) {}"),
                inPackage(
                    "y",
                    "ContactMapping",
                    namingSpec(
                        "ContactMapping",
                        "Contact",
                        "ContactDto",
                        "com.example.z.BadgeMappingImpl")),
                inPackage("z", "Badge", "public record Badge(String id) {}"),
                inPackage("z", "BadgeDto", "public record BadgeDto(String id) {}"),
                inPackage(
                    "z",
                    "BadgeMapping",
                    namingSpec("BadgeMapping", "Badge", "BadgeDto", "ContactMappingImpl")));

        // BadgeMapping names the Impl by its simple name, with no import: JDK 27's javac gives an
        // imported name the package it was imported from, which no longer leaves it shared.
        assertThat(compilation).failed();
        Assertions.assertThat(errorsOf(compilation))
            .filteredOn(error -> error.contains("generated nothing for 'ContactMapping'"))
            .hasSize(2)
            .allSatisfy(error -> Assertions.assertThat(error).contains("waits too"));
        Assertions.assertThat(errorsOf(compilation))
            .noneMatch(error -> error.contains("generated nothing for 'BadgeMapping'"));
      }

      @Test
      @DisplayName(
          "a merge and a mapping naming each other's Impl generate nothing, and each says so")
      void aMergeAndAMappingNamingEachOthersImplSaySo() {
        Compilation compilation =
            compile(
                Map.of(),
                CONTACT,
                CONTACT_DTO,
                naming("ContactMapping", "Contact", "ContactDto", "LabelAssemblyImpl"),
                NAMED,
                NOTE,
                LABEL,
                source(
                    "LabelAssembly",
                    """
                    @GenerateMerge
                    public interface LabelAssembly {
                      Label assemble(Named named, Note note);

                      default ContactMappingImpl contacts() {
                        return null;
                      }
                    }
                    """));

        assertThat(compilation).failed();
        assertThat(compilation)
            .hadErrorContaining(
                "@GenerateMerge: generated nothing for 'LabelAssembly', which names"
                    + " ContactMappingImpl: no round wrote it, as ContactMapping, the spec it is"
                    + " generated from, cannot be generated before LabelAssembly is.");
        assertThat(compilation)
            .hadErrorContaining(
                "@GenerateMapping: generated nothing for 'ContactMapping', which names"
                    + " LabelAssemblyImpl: no round wrote it, as LabelAssembly, the spec it is"
                    + " generated from, cannot be generated before ContactMapping is.");
      }

      @Test
      @DisplayName("a refusal ending the rounds early is reported, and not the specs waiting on it")
      void aRefusalEndingTheRoundsEarlyIsTheReport() {
        Compilation compilation =
            compile(
                Map.of(),
                CONTACT,
                CONTACT_DTO,
                naming("ContactMapping", "Contact", "ContactDto", "BadgeMappingImpl"),
                BADGE,
                BADGE_DTO,
                naming("BadgeMapping", "Badge", "BadgeDto", "ContactMappingImpl"),
                NAMED,
                NOTE,
                LABEL,
                source(
                    "LabelAssembly",
                    """
                    @GenerateMerge
                    public interface LabelAssembly {
                      Label assemble(Named named, Note note);

                      default ContactMappingImpl contacts() {
                        return null;
                      }
                    }
                    """),
                source("Broken", "public record Broken(String id, Integer count) {}"),
                source("BrokenDto", "public record BrokenDto(String id, String count) {}"),
                spec("BrokenMapping", "Broken", "BrokenDto"));

        assertThat(compilation).failed();
        assertThat(compilation)
            .hadErrorContaining("target field 'BrokenDto.count' has no usable source");
        Assertions.assertThat(errorsOf(compilation))
            .noneMatch(error -> error.contains("generated nothing"));
      }
    }

    @Nested
    @DisplayName("Gradle's incremental build")
    class IncrementalBuild {
      @Test
      @DisplayName(
          "a spec Gradle's incremental build hands over by name is generated as from source, naming"
              + " another spec's Impl")
      void aHandedOverSpecNamingAnotherSpecsImplIsGenerated() throws IOException {
        List<JavaFileObject> sources =
            List.of(
                CONTACT,
                CONTACT_DTO,
                spec("ContactMapping", "Contact", "ContactDto"),
                BADGE,
                BADGE_DTO,
                naming("BadgeMapping", "Badge", "BadgeDto", "ContactMappingImpl"));

        Reprocessing.Run fromSource =
            Reprocessing.fromSource(tmp.resolve("source"), sources, List.of());
        Reprocessing.Run fromClassNames =
            Reprocessing.fromClassNames(tmp.resolve("class-names"), sources, List.of());

        Assertions.assertThat(fromSource.generated())
            .containsKey(PKG_PATH + "/BadgeMappingImpl.java");
        Assertions.assertThat(fromClassNames).isEqualTo(fromSource);
      }

      @Test
      @DisplayName(
          "a spec recompiled beside one Gradle hands over by name is generated as from source, both"
              + " naming another spec's Impl")
      void aRecompiledSpecNamingAnImplAHandedOverSpecNamesIsGenerated() throws IOException {
        // The handed-over spec's class file names the Impl before a round writes it, and javac
        // never resolves it afterwards, in the recompiled spec either, though the round brings it.
        JavaFileObject recompiled =
            naming("NamedMapping", "Named", "NamedDto", "ContactMappingImpl");
        List<JavaFileObject> sources =
            List.of(
                CONTACT,
                CONTACT_DTO,
                spec("ContactMapping", "Contact", "ContactDto"),
                BADGE,
                BADGE_DTO,
                naming("BadgeMapping", "Badge", "BadgeDto", "ContactMappingImpl"),
                NAMED,
                NAMED_DTO,
                recompiled);

        Reprocessing.Run fromSource =
            Reprocessing.fromSource(tmp.resolve("source"), sources, List.of());
        Reprocessing.Run fromClassNames =
            Reprocessing.fromClassNames(
                tmp.resolve("class-names"), sources, List.of(recompiled), List.of(), List::of);

        Assertions.assertThat(fromSource.generated())
            .containsKey(PKG_PATH + "/NamedMappingImpl.java");
        Assertions.assertThat(fromClassNames).isEqualTo(fromSource);
      }

      @Test
      @DisplayName(
          "a spec recompiled beside one Gradle hands over by name is generated as from source, both"
              + " naming a merge's Impl")
      void aRecompiledSpecNamingAMergesImplIsGenerated() throws IOException {
        JavaFileObject recompiled =
            naming("NamedMapping", "Named", "NamedDto", "LabelAssemblyImpl");
        List<JavaFileObject> sources =
            List.of(
                BADGE,
                BADGE_DTO,
                naming("BadgeMapping", "Badge", "BadgeDto", "LabelAssemblyImpl"),
                NAMED,
                NAMED_DTO,
                recompiled,
                NOTE,
                LABEL,
                source(
                    "LabelAssembly",
                    """
                    @GenerateMerge
                    public interface LabelAssembly {
                      Label assemble(Named named, Note note);
                    }
                    """));

        Reprocessing.Run fromSource =
            Reprocessing.fromSource(tmp.resolve("source"), sources, List.of("-parameters"));
        Reprocessing.Run fromClassNames =
            Reprocessing.fromClassNames(
                tmp.resolve("class-names"),
                sources,
                List.of(recompiled),
                List.of("-parameters"),
                List::of);

        Assertions.assertThat(fromSource.generated())
            .containsKeys(PKG_PATH + "/BadgeMappingImpl.java", PKG_PATH + "/NamedMappingImpl.java");
        Assertions.assertThat(fromClassNames).isEqualTo(fromSource);
      }

      @Test
      @DisplayName(
          "a spec recompiled beside one Gradle hands over by name is generated as from source, both"
              + " importing another package's Impl")
      void aRecompiledSpecImportingAnImplIsGenerated() throws IOException {
        JavaFileObject recompiled =
            inPackage(
                "b",
                "NamedMapping",
                "import com.example.a.ContactMappingImpl;\n"
                    + namingSpec("NamedMapping", "Named", "NamedDto", "ContactMappingImpl"));
        List<JavaFileObject> sources =
            List.of(
                inPackage("a", "Contact", "public record Contact(String name) {}"),
                inPackage("a", "ContactDto", "public record ContactDto(String name) {}"),
                inPackage(
                    "a",
                    "ContactMapping",
                    """
                    import org.higherkindedj.optics.annotations.GenerateMapping;
                    import org.higherkindedj.optics.annotations.MappingSpec;

                    @GenerateMapping
                    public interface ContactMapping extends MappingSpec<Contact, ContactDto> {}
                    """),
                inPackage("b", "Badge", "public record Badge(String id) {}"),
                inPackage("b", "BadgeDto", "public record BadgeDto(String id) {}"),
                inPackage(
                    "b",
                    "BadgeMapping",
                    "import com.example.a.ContactMappingImpl;\n"
                        + namingSpec("BadgeMapping", "Badge", "BadgeDto", "ContactMappingImpl")),
                inPackage("b", "Named", "public record Named(String id) {}"),
                inPackage("b", "NamedDto", "public record NamedDto(String id) {}"),
                recompiled);

        Reprocessing.Run fromSource =
            Reprocessing.fromSource(tmp.resolve("source"), sources, List.of());
        Reprocessing.Run fromClassNames =
            Reprocessing.fromClassNames(
                tmp.resolve("class-names"), sources, List.of(recompiled), List.of(), List::of);

        Assertions.assertThat(fromSource.generated())
            .containsKey("com/example/b/NamedMappingImpl.java");
        Assertions.assertThat(fromClassNames).isEqualTo(fromSource);
      }
    }

    /** A spec over one pair, with a default helper naming {@code named}, in its own package. */
    private static String namingSpec(String name, String domain, String wire, String named) {
      return """
          import org.higherkindedj.optics.annotations.GenerateMapping;
          import org.higherkindedj.optics.annotations.MappingSpec;

          """
          + namingBody(name, domain, wire, named);
    }

    /** A source in {@code com.example.<pkg>}. */
    private static JavaFileObject inPackage(String pkg, String simpleName, String body) {
      return JavaFileObjects.forSourceString(
          "com.example." + pkg + "." + simpleName, "package com.example." + pkg + ";\n\n" + body);
    }
  }

  @Nested
  @DisplayName("A type javac hides in Gradle's incremental build")
  class HiddenByJavac {

    private static final String TAG = "public record Tag(String id) {}";

    private static final JavaFileObject TAG_DTO =
        source("TagDto", "public record TagDto(String id) {}");

    private static final JavaFileObject TAG_MAPPING = spec("TagMapping", "Tag", "TagDto");

    private static final JavaFileObject ORDER =
        source("Order", "public record Order(String id, Tag tag) {}");

    /** A spec, or a merge, naming one type another processor writes in each build. */
    enum Naming {
      DOMAIN("@GenerateMapping", "Tag", TAG, "TagMapping", List.of(TAG_DTO, TAG_MAPPING)),
      WIRE(
          "@GenerateMapping",
          "TagDto",
          "public record TagDto(String id) {}",
          "TagMapping",
          List.of(source("Tag", TAG), TAG_MAPPING)),
      MERGE_SOURCE(
          "@GenerateMerge",
          "Extra",
          "public record Extra(String note) {}",
          "TagAssembly",
          List.of(
              source("Tag", TAG),
              source("Full", "public record Full(String id, String note) {}"),
              source(
                  "TagAssembly",
                  """
                  @GenerateMerge
                  public interface TagAssembly {
                    Full assemble(Tag tag, Extra extra);
                  }
                  """))),
      MERGE_TARGET(
          "@GenerateMerge",
          "Full",
          "public record Full(String id, String note) {}",
          "TagAssembly",
          List.of(
              source("Tag", TAG),
              source("Extra", "public record Extra(String note) {}"),
              source(
                  "TagAssembly",
                  """
                  @GenerateMerge
                  public interface TagAssembly {
                    Full assemble(Tag tag, Extra extra);
                  }
                  """))),
      INHERITED_HELPER(
          "@GenerateMapping",
          "Tag",
          TAG,
          "BadgeMapping",
          List.of(
              source("Badge", "public record Badge(String id) {}"),
              source("BadgeDto", "public record BadgeDto(String id) {}"),
              naming("BadgeMapping", "Badge", "BadgeDto", "Tag")));

      private final String annotation;
      private final String written;
      private final String body;
      private final String spec;
      private final List<JavaFileObject> sources;

      Naming(
          String annotation,
          String written,
          String body,
          String spec,
          List<JavaFileObject> sources) {
        this.annotation = annotation;
        this.written = written;
        this.body = body;
        this.spec = spec;
        this.sources = sources;
      }

      Supplier<List<Processor>> writer() {
        return () -> List.of(new TypeWriter(Map.of(written, body)));
      }
    }

    /** The refusal of {@code spec}, reading the hidden {@code type}, as a build reports it. */
    private static String refusal(String annotation, String spec, String type) {
      return "ERROR: %s: the Impl of '%s.%s' cannot be generated in this compilation. The spec"
              .formatted(annotation, PKG, spec)
          + " names, or reads through a type it names, '%s.%s', and javac shows annotation"
              .formatted(PKG, type)
          + " processors none of its supertypes or methods. A class file this compilation read,"
          + " such as one Gradle did not recompile, names it, and another processor writes it."
          + " javac looked the name up as the file was written, found nothing, and keeps that"
          + " answer for every processor until the compilation ends. Build from clean, which"
          + " compiles every type from source; each incremental build after a change refuses the"
          + " spec again. To build incrementally, declare '%s' in source rather than have a"
              .formatted(type)
          + " processor write it.";
    }

    /** The refusal of {@code spec}, nesting through {@code refused}, as a build reports it. */
    private static String nestingRefusal(String annotation, String spec, String refused) {
      return "ERROR: %s: the Impl of '%s.%s' cannot be generated in this compilation. It nests"
              .formatted(annotation, PKG, spec)
          + " through '%s.%s', which is refused in this compilation.".formatted(PKG, refused)
          + " Correct what the error on that spec says, and this Impl is generated too.";
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(Naming.class)
    @DisplayName(
        "a spec Gradle's incremental build hands over by name is refused, saying what javac hides,"
            + " where it names a type another processor writes")
    void aHandedOverSpecNamingAWrittenTypeIsRefused(Naming naming) throws IOException {
      Reprocessing.Run fromSource =
          Reprocessing.fromSource(
              tmp.resolve("source"), naming.sources, List.of(), naming.writer());
      Reprocessing.Run fromClassNames =
          Reprocessing.fromClassNames(
              tmp.resolve("class-names"), naming.sources, List.of(), naming.writer());

      String impl = PKG_PATH + "/" + naming.spec + "Impl.java";
      Assertions.assertThat(fromSource.succeeded()).isTrue();
      Assertions.assertThat(fromSource.generated()).containsKey(impl);
      Assertions.assertThat(fromClassNames.succeeded()).isFalse();
      Assertions.assertThat(fromClassNames.generated()).doesNotContainKey(impl);
      Assertions.assertThat(fromClassNames.diagnostics())
          .containsExactly(refusal(naming.annotation, naming.spec, naming.written));
    }

    @Test
    @DisplayName(
        "a spec recompiled beside one Gradle hands over by name is refused as that one is, both"
            + " naming a type another processor writes")
    void aRecompiledSpecNamingAHiddenTypeIsRefused() throws IOException {
      // The handed-over spec's class file names the type before a round writes it, and javac
      // never resolves it afterwards, in the recompiled spec either, though its source names it.
      JavaFileObject recompiled = spec("OtherMapping", "Tag", "OtherDto");
      List<JavaFileObject> sources =
          List.of(
              TAG_DTO,
              TAG_MAPPING,
              source("OtherDto", "public record OtherDto(String id) {}"),
              recompiled);
      Supplier<List<Processor>> writer = () -> List.of(new TypeWriter(Map.of("Tag", TAG)));

      Reprocessing.Run fromClassNames =
          Reprocessing.fromClassNames(
              tmp.resolve("class-names"), sources, List.of(recompiled), List.of(), writer);

      Assertions.assertThat(fromClassNames.succeeded()).isFalse();
      Assertions.assertThat(fromClassNames.diagnostics())
          .containsExactly(
              refusal("@GenerateMapping", "OtherMapping", "Tag"),
              refusal("@GenerateMapping", "TagMapping", "Tag"));
    }

    @Test
    @DisplayName(
        "a spec is refused where a record it maps, recompiled from source, has a component of a"
            + " type javac hides")
    void aSpecReadingAHiddenTypeThroughARecompiledRecordIsRefused() throws IOException {
      // The wire's class file names the type; the domain names it from source, where the spec
      // would otherwise wait for it for ever.
      List<JavaFileObject> sources =
          List.of(
              ORDER,
              source("OrderDto", "public record OrderDto(String id, Tag tag) {}"),
              spec("OrderMapping", "Order", "OrderDto"));
      Supplier<List<Processor>> writer = () -> List.of(new TypeWriter(Map.of("Tag", TAG)));

      Reprocessing.Run fromClassNames =
          Reprocessing.fromClassNames(
              tmp.resolve("class-names"), sources, List.of(ORDER), List.of(), writer);

      Assertions.assertThat(fromClassNames.succeeded()).isFalse();
      Assertions.assertThat(fromClassNames.diagnostics())
          .containsExactly(refusal("@GenerateMapping", "OrderMapping", "Tag"));
    }

    @Test
    @DisplayName(
        "a spec is generated as from source where only records read from class files have a"
            + " component of a type javac hides, copied as it is")
    void aSpecCopyingAHiddenTypeBetweenClassFileRecordsIsGenerated() throws IOException {
      List<JavaFileObject> sources =
          List.of(
              ORDER,
              source("OrderDto", "public record OrderDto(String id, Tag tag) {}"),
              spec("OrderMapping", "Order", "OrderDto"));
      Supplier<List<Processor>> writer = () -> List.of(new TypeWriter(Map.of("Tag", TAG)));

      Reprocessing.Run fromSource =
          Reprocessing.fromSource(tmp.resolve("source"), sources, List.of(), writer);
      Reprocessing.Run fromClassNames =
          Reprocessing.fromClassNames(tmp.resolve("class-names"), sources, List.of(), writer);

      Assertions.assertThat(fromSource.generated())
          .containsKey(PKG_PATH + "/OrderMappingImpl.java");
      Assertions.assertThat(fromClassNames).isEqualTo(fromSource);
    }

    @Test
    @DisplayName(
        "a spec is generated as from source where a mix-in read from a class file extends an"
            + " interface javac hides")
    void aSpecBehindAClassFileMixInExtendingAHiddenInterfaceIsGenerated() throws IOException {
      // A class file holds no spec back, so the spec is classified before a round brings the
      // interface; javac names no file for it, and the processor asks for none.
      List<JavaFileObject> sources =
          List.of(
              source("Badge", "public record Badge(String id) {}"),
              source("BadgeDto", "public record BadgeDto(String id) {}"),
              source("Mixin", "public interface Mixin extends Marker {}"),
              source(
                  "BadgeMapping",
                  """
                  @GenerateMapping
                  public interface BadgeMapping extends Mixin, MappingSpec<Badge, BadgeDto> {}
                  """));
      Supplier<List<Processor>> writer =
          () -> List.of(new TypeWriter(Map.of("Marker", "public interface Marker {}")));

      Reprocessing.Run fromSource =
          Reprocessing.fromSource(tmp.resolve("source"), sources, List.of(), writer);
      Reprocessing.Run fromClassNames =
          Reprocessing.fromClassNames(tmp.resolve("class-names"), sources, List.of(), writer);

      Assertions.assertThat(fromSource.generated())
          .containsKey(PKG_PATH + "/BadgeMappingImpl.java");
      Assertions.assertThat(fromClassNames).isEqualTo(fromSource);
    }

    @Test
    @DisplayName(
        "a refused spec is not nested, so no Impl names the one it never gets, and the spec"
            + " nesting its pair is refused, naming it")
    void aRefusedSpecIsNotNested() throws IOException {
      // javac's placeholder for the hidden domain passes for any type, so the refused spec would
      // otherwise register as mapping the pair the order nests.
      List<JavaFileObject> sources =
          List.of(
              TAG_DTO,
              TAG_MAPPING,
              ORDER,
              source("OrderDto", "public record OrderDto(String id, TagDto tag) {}"),
              spec("OrderMapping", "Order", "OrderDto"));
      Supplier<List<Processor>> writer = () -> List.of(new TypeWriter(Map.of("Tag", TAG)));

      Reprocessing.Run fromSource =
          Reprocessing.fromSource(tmp.resolve("source"), sources, List.of(), writer);
      Reprocessing.Run fromClassNames =
          Reprocessing.fromClassNames(tmp.resolve("class-names"), sources, List.of(), writer);

      Assertions.assertThat(fromSource.generated().get(PKG_PATH + "/OrderMappingImpl.java"))
          .contains("TagMappingImpl.INSTANCE");
      Assertions.assertThat(fromClassNames.succeeded()).isFalse();
      Assertions.assertThat(fromClassNames.generated())
          .doesNotContainKey(PKG_PATH + "/OrderMappingImpl.java");
      Assertions.assertThat(fromClassNames.diagnostics())
          .containsExactlyInAnyOrder(
              refusal("@GenerateMapping", "TagMapping", "Tag"),
              nestingRefusal("@GenerateMapping", "OrderMapping", "TagMapping"));
    }

    @Test
    @DisplayName(
        "a spec reading a type javac hides is refused in the round that brings it, though it also"
            + " waits for another spec's Impl")
    void aSpecReadingAHiddenTypeIsRefusedWhileWaitingForAnImpl() throws IOException {
      // The order's Impl is never written, as the tag's spec it nests is refused; waiting for it
      // would leave the tag's spec unrefused, and the build failing without the cause.
      List<JavaFileObject> sources =
          List.of(
              TAG_DTO,
              naming("TagMapping", "Tag", "TagDto", "OrderMappingImpl"),
              ORDER,
              source("OrderDto", "public record OrderDto(String id, TagDto tag) {}"),
              spec("OrderMapping", "Order", "OrderDto"));
      Supplier<List<Processor>> writer = () -> List.of(new TypeWriter(Map.of("Tag", TAG)));

      Reprocessing.Run fromSource =
          Reprocessing.fromSource(tmp.resolve("source"), sources, List.of(), writer);
      Reprocessing.Run fromClassNames =
          Reprocessing.fromClassNames(tmp.resolve("class-names"), sources, List.of(), writer);

      Assertions.assertThat(fromSource.generated())
          .containsKeys(PKG_PATH + "/TagMappingImpl.java", PKG_PATH + "/OrderMappingImpl.java");
      Assertions.assertThat(fromClassNames.succeeded()).isFalse();
      Assertions.assertThat(fromClassNames.diagnostics())
          .containsExactlyInAnyOrder(
              refusal("@GenerateMapping", "TagMapping", "Tag"),
              nestingRefusal("@GenerateMapping", "OrderMapping", "TagMapping"));
    }

    /**
     * A wire bean read from its class file, beside a type another processor writes that the bean
     * analysis reads: one the bean inherits from, or one its builder is or inherits from.
     */
    enum BeanReading {
      SUPERCLASS("Base", BASE, List.of(ORDER_NOTE, BEAN_EXTENDING_BASE)),
      SUPERCLASS_WITH_EVERY_PROPERTY(
          "Base",
          BASE,
          List.of(
              source("Order", "public record Order(String id) {}"),
              source("OrderDto", "public class OrderDto extends Base {}"))),
      SUPERCLASS_BEHIND_A_CLASS_FILE(
          "Base",
          BASE,
          List.of(ORDER_NOTE, MID, source("OrderDto", noteBean("OrderDto extends Mid")))),
      INTERFACE_WITH_ACCESSORS(
          "HasId",
          """
          public interface HasId {
            default String getId() { return "x"; }
            default void setId(String id) {}
          }
          """,
          List.of(ORDER_NOTE, source("OrderDto", noteBean("OrderDto implements HasId")))),
      EMPTY_INTERFACE(
          "Marker",
          "public interface Marker {}",
          List.of(
              source("Order", "public record Order(String note) {}"),
              source("OrderDto", noteBean("OrderDto implements Marker")))),
      BUILDER(
          "OrderDtoBuilder",
          """
          public class OrderDtoBuilder {
            private String id;
            public OrderDtoBuilder id(String id) { this.id = id; return this; }
            public OrderDto build() { return new OrderDto(id); }
          }
          """,
          List.of(source("Order", "public record Order(String id) {}"), BUILT_BEAN)),
      BUILDER_SUPERCLASS(
          "BuilderBase",
          """
          public class BuilderBase {
            protected String id;
            public OrderDtoBuilder id(String id) { this.id = id; return (OrderDtoBuilder) this; }
          }
          """,
          List.of(
              source("Order", "public record Order(String id) {}"),
              BUILT_BEAN,
              source(
                  "OrderDtoBuilder",
                  """
                  public class OrderDtoBuilder extends BuilderBase {
                    public OrderDto build() { return new OrderDto(id); }
                  }
                  """)));

      private final String written;
      private final String body;
      private final List<JavaFileObject> sources;

      BeanReading(String written, String body, List<JavaFileObject> sources) {
        this.written = written;
        this.body = body;
        this.sources = Stream.concat(sources.stream(), Stream.of(ORDER_MAPPING)).toList();
      }
    }

    /** A bean's {@code id}, as a superclass another processor writes declares it. */
    private static final String BASE =
        """
        public class Base {
          private String id;
          public String getId() { return id; }
          public void setId(String id) { this.id = id; }
        }
        """;

    /** The source of a bean with a {@code note} of its own, declared as {@code declaration}. */
    private static String noteBean(String declaration) {
      return """
          public class %s {
            private String note;
            public String getNote() { return note; }
            public void setNote(String note) { this.note = note; }
          }
          """
          .formatted(declaration);
    }

    private static final JavaFileObject ORDER_NOTE =
        source("Order", "public record Order(String id, String note) {}");

    private static final JavaFileObject BEAN_EXTENDING_BASE =
        source("OrderDto", noteBean("OrderDto extends Base"));

    private static final JavaFileObject MID = source("Mid", "public class Mid extends Base {}");

    private static final JavaFileObject BUILT_BEAN =
        source(
            "OrderDto",
            """
            public class OrderDto {
              private final String id;
              OrderDto(String id) { this.id = id; }
              public String getId() { return id; }
              public static OrderDtoBuilder builder() { return new OrderDtoBuilder(); }
            }
            """);

    private static final JavaFileObject ORDER_MAPPING = spec("OrderMapping", "Order", "OrderDto");

    /** Builds {@code sources} from clean, then again after a change to {@code recompiled}. */
    private Reprocessing.Run afterAChange(
        List<JavaFileObject> sources,
        List<JavaFileObject> recompiled,
        Supplier<List<Processor>> writer)
        throws IOException {
      return Reprocessing.fromClassNames(
          tmp.resolve("class-names"), sources, recompiled, List.of("-parameters"), writer);
    }

    private static Supplier<List<Processor>> writing(String type, String body) {
      return () -> List.of(new TypeWriter(Map.of(type, body)));
    }

    /** Asserts that a build refused the order's spec over {@code type}, and nothing else. */
    private static void assertOrderRefused(Reprocessing.Run run, String type) {
      Assertions.assertThat(run.succeeded()).isFalse();
      Assertions.assertThat(run.generated()).doesNotContainKey(PKG_PATH + "/OrderMappingImpl.java");
      Assertions.assertThat(run.diagnostics())
          .containsExactly(refusal("@GenerateMapping", "OrderMapping", type));
    }

    /** The last round's report that {@code from}'s class file names a type no round wrote. */
    private static String neverWritten(String spec, String from, String type) {
      return "ERROR: @GenerateMapping: generated nothing for '%s.%s'.".formatted(PKG, spec)
          + " '%s.%s', read from a class file, names '%s.%s',".formatted(PKG, from, PKG, type)
          + " which no round this processor was called in wrote. Restore what writes it, or build"
          + " from clean, where javac reports each source that names it if nothing writes it.";
    }

    /** A bean wire for {@link #ORDER}, nesting its tag. */
    private static final JavaFileObject ORDER_DTO_BEAN =
        source(
            "OrderDto",
            """
            public class OrderDto {
              private String id;
              private TagDto tag;
              public String getId() { return id; }
              public void setId(String id) { this.id = id; }
              public TagDto getTag() { return tag; }
              public void setTag(TagDto tag) { this.tag = tag; }
            }
            """);

    @ParameterizedTest(name = "{0}")
    @EnumSource(BeanReading.class)
    @DisplayName(
        "a spec is refused, not generated without the accessors, where its wire bean's class file"
            + " takes them from a type javac hides")
    void aSpecReadingABeansAccessorsFromAHiddenTypeIsRefused(BeanReading reading)
        throws IOException {
      assertOrderRefused(
          afterAChange(reading.sources, List.of(), writing(reading.written, reading.body)),
          reading.written);
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(
        value = BeanReading.class,
        names = {"SUPERCLASS", "BUILDER"})
    @DisplayName("a spec waits past the first round for a type its wire bean's class file reads")
    void aSpecWaitsForATypeWrittenInALaterRound(BeanReading reading) throws IOException {
      assertOrderRefused(
          afterAChange(
              reading.sources,
              List.of(),
              () -> List.of(new TypeWriter(Map.of(reading.written, reading.body), 2))),
          reading.written);
    }

    @Test
    @DisplayName(
        "a recompiled spec is refused over a hidden type its wire bean inherits from through a"
            + " class file")
    void aRecompiledSpecReadingAHiddenSuperclassIsRefused() throws IOException {
      assertOrderRefused(
          afterAChange(
              BeanReading.SUPERCLASS.sources, List.of(ORDER_MAPPING), writing("Base", BASE)),
          "Base");
    }

    @Test
    @DisplayName(
        "a spec waits for a type a recompiled class names, where its wire bean reaches that class"
            + " through a class file")
    void aSpecWaitsForWhatARecompiledSuperclassNames() throws IOException {
      // Only the recompiled class names the type, so javac resolves it once a round writes it.
      List<JavaFileObject> sources = BeanReading.SUPERCLASS_BEHIND_A_CLASS_FILE.sources;
      Reprocessing.Run fromSource =
          Reprocessing.fromSource(
              tmp.resolve("source"), sources, List.of("-parameters"), writing("Base", BASE));

      Assertions.assertThat(fromSource.generated().get(PKG_PATH + "/OrderMappingImpl.java"))
          .contains("setId(");
      Assertions.assertThat(afterAChange(sources, List.of(MID), writing("Base", BASE)))
          .isEqualTo(fromSource);
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(
        value = BeanReading.class,
        names = {"SUPERCLASS", "BUILDER"})
    @DisplayName(
        "a spec whose wire bean's class file reads a type nothing writes again says so, where the"
            + " build would otherwise succeed without the Impl")
    void aTypeNotWrittenAgainIsReported(BeanReading reading) throws IOException {
      Iterator<Map<String, String>> builds =
          List.of(Map.of(reading.written, reading.body), Map.<String, String>of()).iterator();

      Reprocessing.Run run =
          afterAChange(reading.sources, List.of(), () -> List.of(new TypeWriter(builds.next())));

      Assertions.assertThat(run.succeeded()).isFalse();
      Assertions.assertThat(run.generated()).doesNotContainKey(PKG_PATH + "/OrderMappingImpl.java");
      Assertions.assertThat(run.diagnostics())
          .containsExactly(neverWritten("OrderMapping", "OrderDto", reading.written));
    }

    @Test
    @DisplayName(
        "a spec whose own class file names a type nothing writes again says so, and one nesting it"
            + " generates nothing either")
    void aHandedOverSpecsTypeNotWrittenAgainIsReported() throws IOException {
      Iterator<Map<String, String>> builds =
          List.of(Map.of("Tag", TAG), Map.<String, String>of()).iterator();

      Reprocessing.Run run =
          afterAChange(
              List.of(TAG_DTO, TAG_MAPPING, ORDER, ORDER_DTO_BEAN, ORDER_MAPPING),
              List.of(),
              () -> List.of(new TypeWriter(builds.next())));

      Assertions.assertThat(run.succeeded()).isFalse();
      Assertions.assertThat(run.generated()).isEmpty();
      Assertions.assertThat(run.diagnostics())
          .containsExactly(neverWritten("TagMapping", "TagMapping", "Tag"));
    }

    @Test
    @DisplayName("a type a handed-over spec's method names, not written again, is reported too")
    void aHandedOverSpecsMethodTypeNotWrittenAgainIsReported() throws IOException {
      Iterator<Map<String, String>> builds =
          List.of(Map.of("Tag", TAG), Map.<String, String>of()).iterator();

      Reprocessing.Run run =
          afterAChange(
              List.of(
                  source("Order", "public record Order(String id) {}"),
                  source("OrderDto", "public record OrderDto(String id) {}"),
                  source(
                      "OrderMapping",
                      """
                      @GenerateMapping
                      public interface OrderMapping extends MappingSpec<Order, OrderDto> {
                        default Tag helper() {
                          return null;
                        }
                      }
                      """)),
              List.of(),
              () -> List.of(new TypeWriter(builds.next())));

      Assertions.assertThat(run.succeeded()).isFalse();
      Assertions.assertThat(run.generated()).isEmpty();
      Assertions.assertThat(run.diagnostics())
          .containsExactly(neverWritten("OrderMapping", "OrderMapping", "Tag"));
    }

    @Test
    @DisplayName(
        "a record component's type nothing writes again stays javac's error, as it holds no spec"
            + " back")
    void aComponentsTypeNotWrittenAgainIsJavacsError() throws IOException {
      Iterator<Map<String, String>> builds =
          List.of(Map.of("Tag", TAG), Map.<String, String>of()).iterator();

      Reprocessing.Run run =
          afterAChange(
              List.of(
                  ORDER,
                  source("OrderDto", "public record OrderDto(String id, Tag tag) {}"),
                  ORDER_MAPPING),
              List.of(),
              () -> List.of(new TypeWriter(builds.next())));

      Assertions.assertThat(run.succeeded()).isFalse();
      Assertions.assertThat(run.generated()).containsKey(PKG_PATH + "/OrderMappingImpl.java");
      Assertions.assertThat(run.diagnostics())
          .isNotEmpty()
          .allSatisfy(error -> Assertions.assertThat(error).contains("class file for"));
    }

    @Test
    @DisplayName("a dependency's bean whose superclass is missing holds no spec back")
    void aDependencysBeanHoldsNoSpecBack() throws IOException {
      Path library =
          Reprocessing.unprocessed(
              tmp.resolve("library"), List.of(source("Base", BASE), BEAN_EXTENDING_BASE));
      Files.delete(library.resolve(PKG_PATH + "/Base.class"));

      Reprocessing.Run run =
          Reprocessing.fromSource(
              tmp.resolve("source"),
              List.of(library),
              List.of(source("Order", "public record Order(String note) {}"), ORDER_MAPPING),
              List.of(),
              List::of);

      Assertions.assertThat(run.generated()).containsKey(PKG_PATH + "/OrderMappingImpl.java");
      Assertions.assertThat(run.diagnostics())
          .noneSatisfy(error -> Assertions.assertThat(error).contains("@GenerateMapping"));
    }

    /**
     * An order's pair whose class files name the tag another processor writes only where the
     * mapping does not read what javac hides of it.
     */
    enum Unread {
      RECORDS_INTERFACE(
          "public record Order(String id) implements Tag {}",
          "public record OrderDto(String id) {}",
          "public interface Tag {}"),
      BEAN_PROPERTY(
          "public record Order(Tag tag) {}",
          """
          public class OrderDto {
            private Tag tag;
            public Tag getTag() { return tag; }
            public void setTag(Tag tag) { this.tag = tag; }
          }
          """,
          TAG),
      SUPERCLASS_ARGUMENT(
          "public record Order(Tag tag) {}", "public class OrderDto extends Tagged<Tag> {}", TAG),
      COPIED_CLASS(
          "public record Order(Label label) {}",
          "public record OrderDto(Label label) {}",
          TAG_CLASS),
      UNRELATED_STATIC_METHOD(
          "public record Order(String id) {}",
          """
          public record OrderDto(String id) {
            public static Tag sample() { return new Tag("x"); }
          }
          """,
          TAG),
      BEANS_UNRELATED_STATIC_METHODS(
          "public record Order(String note) {}",
          """
          public class OrderDto {
            private String note;
            public String getNote() { return note; }
            public void setNote(String note) { this.note = note; }
            public static Tag sample() { return new Tag("x"); }
            public static Tag builder(String id) { return new Tag(id); }
            static Tag newBuilder() { return new Tag("x"); }
          }
          """,
          TAG);

      private final List<JavaFileObject> sources;
      private final String tag;

      Unread(String order, String dto, String tag) {
        this.sources =
            List.of(
                source("Order", order),
                source("OrderDto", dto),
                source(
                    "Label",
                    tag.equals(TAG_CLASS) ? "public class Label extends Tag {}" : "class Label {}"),
                source(
                    "Tagged",
                    """
                    public class Tagged<T> {
                      private T tag;
                      public T getTag() { return tag; }
                      public void setTag(T tag) { this.tag = tag; }
                    }
                    """),
                ORDER_MAPPING);
        this.tag = tag;
      }
    }

    private static final String TAG_CLASS = "public class Tag {}";

    @ParameterizedTest(name = "{0}")
    @EnumSource(Unread.class)
    @DisplayName(
        "a spec is generated as from source where its class files name a type javac hides only"
            + " where the mapping does not read it")
    void aHiddenTypeTheMappingDoesNotReadHoldsNothingBack(Unread unread) throws IOException {
      Reprocessing.Run fromSource =
          Reprocessing.fromSource(
              tmp.resolve("source"),
              unread.sources,
              List.of("-parameters"),
              writing("Tag", unread.tag));

      Assertions.assertThat(fromSource.generated())
          .containsKey(PKG_PATH + "/OrderMappingImpl.java");
      Assertions.assertThat(afterAChange(unread.sources, List.of(), writing("Tag", unread.tag)))
          .isEqualTo(fromSource);
    }

    @ParameterizedTest(name = "in {0}")
    @ValueSource(
        strings = {
          "public record BoxDto(OrderDto order) {}",
          """
          public class BoxDto {
            private OrderDto order;
            public OrderDto getOrder() { return order; }
            public void setOrder(OrderDto order) { this.order = order; }
          }
          """
        })
    @DisplayName("a spec nesting a bean whose spec is refused names that spec")
    void aSpecNestingARefusedBeanNamesItsSpec(String box) throws IOException {
      Reprocessing.Run run =
          afterAChange(
              List.of(
                  ORDER_NOTE,
                  BEAN_EXTENDING_BASE,
                  ORDER_MAPPING,
                  source("Box", "public record Box(Order order) {}"),
                  source("BoxDto", box),
                  spec("BoxMapping", "Box", "BoxDto")),
              List.of(),
              writing("Base", BASE));

      Assertions.assertThat(run.succeeded()).isFalse();
      Assertions.assertThat(run.diagnostics())
          .containsExactlyInAnyOrder(
              refusal("@GenerateMapping", "OrderMapping", "Base"),
              nestingRefusal("@GenerateMapping", "BoxMapping", "OrderMapping"));
    }

    @Test
    @DisplayName(
        "a spec nesting a refused spec through a property of its wire bean waits for the refusal,"
            + " and names that spec")
    void aSpecNestingARefusedSpecInItsBeanNamesIt() throws IOException {
      Reprocessing.Run run =
          afterAChange(
              List.of(TAG_DTO, TAG_MAPPING, ORDER, ORDER_DTO_BEAN, ORDER_MAPPING),
              List.of(),
              writing("Tag", TAG));

      Assertions.assertThat(run.succeeded()).isFalse();
      Assertions.assertThat(run.diagnostics())
          .containsExactlyInAnyOrder(
              refusal("@GenerateMapping", "TagMapping", "Tag"),
              nestingRefusal("@GenerateMapping", "OrderMapping", "TagMapping"));
    }

    @ParameterizedTest(name = "in {0}")
    @ValueSource(
        strings = {
          "public record OrderDto(TagDto[] tags) {}",
          """
          public class OrderDto {
            private TagDto[] tags;
            public TagDto[] getTags() { return tags; }
            public void setTags(TagDto[] tags) { this.tags = tags; }
          }
          """
        })
    @DisplayName("a spec nesting a refused spec through an array names that spec")
    void aSpecNestingARefusedSpecThroughAnArrayNamesIt(String orderDto) throws IOException {
      Reprocessing.Run run =
          afterAChange(
              List.of(
                  TAG_DTO,
                  TAG_MAPPING,
                  source("Order", "public record Order(Tag[] tags) {}"),
                  source("OrderDto", orderDto),
                  ORDER_MAPPING),
              List.of(),
              writing("Tag", TAG));

      Assertions.assertThat(run.succeeded()).isFalse();
      Assertions.assertThat(run.diagnostics())
          .containsExactlyInAnyOrder(
              refusal("@GenerateMapping", "TagMapping", "Tag"),
              nestingRefusal("@GenerateMapping", "OrderMapping", "TagMapping"));
    }

    @Test
    @DisplayName("a merge filled through a refused spec names that spec")
    void aMergeFilledThroughARefusedSpecNamesIt() throws IOException {
      Reprocessing.Run run =
          afterAChange(
              List.of(
                  CONTACT_DTO,
                  NAMED,
                  REACHED,
                  CARD,
                  spec("ContactMapping", "Contact", "ContactDto"),
                  source("CardAssembly", CARD_ASSEMBLY)),
              List.of(),
              writing("Contact", "public record Contact(String name) {}"));

      Assertions.assertThat(run.succeeded()).isFalse();
      Assertions.assertThat(run.diagnostics())
          .containsExactlyInAnyOrder(
              refusal("@GenerateMapping", "ContactMapping", "Contact"),
              nestingRefusal("@GenerateMerge", "CardAssembly", "ContactMapping"));
    }

    /**
     * A sealed pair whose circle another processor writes, by what dispatch would say of it: javac
     * gives the circle as an error type, which it calls the same as each other subtype.
     */
    enum Dispatch {
      NEVER_PRODUCED("Circle", List.of("Circle", "Square"), List.of("CircleDto", "SquareDto")),
      TARGETED_TWICE("Circle", List.of("Circle", "Square"), List.of("SquareDto", "CircleDto")),
      MORE_THAN_ONE_SPEC(
          "Circle",
          List.of("Circle", "Square", "Line"),
          List.of("CircleDto", "SquareDto", "LineDto")),
      NO_SPEC("CircleDto", List.of("Circle", "Square"), List.of("CircleDto", "SquareDto"));

      private final String written;
      private final List<String> domain;
      private final List<String> wire;

      Dispatch(String written, List<String> domain, List<String> wire) {
        this.written = written;
        this.domain = domain;
        this.wire = wire;
      }

      List<JavaFileObject> sources() {
        return Stream.of(
                Stream.of(sealed("Shape", domain), sealed("ShapeDto", wire)),
                domain.stream()
                    .filter(type -> !type.equals(written))
                    .map(type -> source(type, subtype(type, "Shape"))),
                wire.stream()
                    .filter(type -> !type.equals(written))
                    .map(type -> source(type, subtype(type, "ShapeDto"))),
                domain.stream().map(type -> spec(type + "Mapping", type, type + "Dto")),
                Stream.of(spec("ShapeMapping", "Shape", "ShapeDto")))
            .flatMap(sources -> sources)
            .toList();
      }

      private static JavaFileObject sealed(String name, List<String> permitted) {
        return source(
            name,
            "public sealed interface %s permits %s {}"
                .formatted(name, String.join(", ", permitted)));
      }

      private static String subtype(String name, String sealed) {
        return "public record %s(int size) implements %s {}".formatted(name, sealed);
      }
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(Dispatch.class)
    @DisplayName("a sealed spec dispatching to a refused spec names that spec")
    void aSealedSpecDispatchingToARefusedSpecNamesIt(Dispatch dispatch) throws IOException {
      Reprocessing.Run run =
          afterAChange(
              dispatch.sources(),
              List.of(),
              writing(
                  dispatch.written,
                  Dispatch.subtype(
                      dispatch.written, dispatch.written.equals("Circle") ? "Shape" : "ShapeDto")));

      Assertions.assertThat(run.succeeded()).isFalse();
      Assertions.assertThat(run.diagnostics())
          .containsExactlyInAnyOrder(
              refusal("@GenerateMapping", "CircleMapping", dispatch.written),
              nestingRefusal("@GenerateMapping", "ShapeMapping", "CircleMapping"));
    }

    @Test
    @DisplayName(
        "a spec copying both types of a refused spec's pair is generated as from source, and told"
            + " nothing")
    void aSpecCopyingBothTypesOfARefusedPairIsGenerated() throws IOException {
      List<JavaFileObject> sources =
          List.of(
              TAG_DTO,
              TAG_MAPPING,
              source("Order", "public record Order(Tag tag, TagDto raw) {}"),
              source("OrderDto", "public record OrderDto(Tag tag, TagDto raw) {}"),
              ORDER_MAPPING);
      Reprocessing.Run fromSource =
          Reprocessing.fromSource(
              tmp.resolve("source"), sources, List.of("-parameters"), writing("Tag", TAG));

      Reprocessing.Run run = afterAChange(sources, List.of(), writing("Tag", TAG));

      String impl = PKG_PATH + "/OrderMappingImpl.java";
      Assertions.assertThat(run.generated()).containsEntry(impl, fromSource.generated().get(impl));
      Assertions.assertThat(run.diagnostics())
          .containsExactly(refusal("@GenerateMapping", "TagMapping", "Tag"));
    }

    @ParameterizedTest(name = "{0} to {1}, beside a hidden {2}")
    @CsvSource({"Other, TagDto, Tag", "Tag, OtherDto, TagDto", "int, TagDto, Tag"})
    @DisplayName("a pair a refused spec does not map fails as it would without that spec")
    void aPairNoRefusedSpecMapsIsNotBlamedOnOne(String domain, String wire, String hidden)
        throws IOException {
      // The clean build maps an order without the pair, which the change then brings.
      JavaFileObject order = source("Order", "public record Order(%s part) {}".formatted(domain));
      JavaFileObject dto = source("OrderDto", "public record OrderDto(%s part) {}".formatted(wire));
      List<JavaFileObject> sources =
          Stream.of("Tag", "TagDto", "Other", "OtherDto")
              .filter(type -> !type.equals(hidden))
              .map(type -> source(type, "public record %s(String id) {}".formatted(type)))
              .collect(Collectors.toCollection(ArrayList::new));
      sources.addAll(List.of(TAG_MAPPING, spec("OrderMapping", "Other", "OtherDto")));

      Reprocessing.Run run =
          afterAChange(
              sources,
              List.of(order, dto, ORDER_MAPPING),
              writing(hidden, "public record %s(String id) {}".formatted(hidden)));

      Assertions.assertThat(run.diagnostics())
          .hasSize(2)
          .contains(refusal("@GenerateMapping", "TagMapping", hidden))
          .anySatisfy(
              error ->
                  Assertions.assertThat(error)
                      .contains("'OrderDto.part' has no usable source")
                      .doesNotContain("TagMapping"));
    }

    @Test
    @DisplayName("a spec nesting another hidden type is not told of a refused spec for its wire")
    void aSpecNestingAnotherHiddenTypeIsNotBlamedOnOne() throws IOException {
      Reprocessing.Run run =
          afterAChange(
              List.of(
                  TAG_DTO,
                  TAG_MAPPING,
                  source("Order", "public record Order(Other part) {}"),
                  source("OrderDto", "public record OrderDto(TagDto part) {}")),
              List.of(ORDER_MAPPING),
              () ->
                  List.of(
                      new TypeWriter(
                          Map.of("Tag", TAG, "Other", "public record Other(String id) {}"))));

      Assertions.assertThat(run.diagnostics())
          .hasSize(2)
          .contains(refusal("@GenerateMapping", "TagMapping", "Tag"))
          .anySatisfy(
              error ->
                  Assertions.assertThat(error)
                      .contains("'OrderDto.part' has no usable source")
                      .doesNotContain("TagMapping"));
    }

    @Test
    @DisplayName(
        "a sealed spec over another hidden subtype is not told of a refused spec beside it")
    void aSealedSpecOverAnotherHiddenSubtypeIsNotBlamedOnOne() throws IOException {
      Reprocessing.Run run =
          afterAChange(
              List.of(
                  Dispatch.sealed("Shape", List.of("Circle")),
                  Dispatch.sealed("ShapeDto", List.of("CircleDto")),
                  source("CircleDto", "public record CircleDto(String id) implements ShapeDto {}"),
                  spec("TagMapping", "Tag", "CircleDto")),
              List.of(spec("ShapeMapping", "Shape", "ShapeDto")),
              () ->
                  List.of(
                      new TypeWriter(
                          Map.of(
                              "Tag",
                              TAG,
                              "Circle",
                              "public record Circle(String id) implements Shape {}"))));

      Assertions.assertThat(run.diagnostics())
          .hasSize(2)
          .contains(refusal("@GenerateMapping", "TagMapping", "Tag"))
          .anySatisfy(
              error ->
                  Assertions.assertThat(error)
                      .contains("has no mapping spec")
                      .doesNotContain("TagMapping"));
    }

    @ParameterizedTest(name = "over {0}")
    @ValueSource(strings = {"Tag", "Other"})
    @DisplayName(
        "a sealed spec over a hidden subtype is not told of a spec for another type whose pair never"
            + " names its type parameter")
    void aSealedSpecOverAHiddenSubtypeIsNotToldOfAnUnrelatedSpec(String domain) throws IOException {
      Reprocessing.Run run =
          afterAChange(
              List.of(
                  Dispatch.sealed("Shape", List.of("Circle")),
                  Dispatch.sealed("ShapeDto", List.of("CircleDto")),
                  source("CircleDto", "public record CircleDto(String id) implements ShapeDto {}"),
                  source("Other", "public record Other(String id) {}"),
                  spec("TagMapping", "Tag", "CircleDto")),
              List.of(
                  spec("LooseMapping<T>", domain, "CircleDto"),
                  spec("ShapeMapping", "Shape", "ShapeDto")),
              () ->
                  List.of(
                      new TypeWriter(
                          Map.of(
                              "Tag",
                              TAG,
                              "Circle",
                              "public record Circle(String id) implements Shape {}"))));

      Assertions.assertThat(run.diagnostics())
          .hasSize(3)
          .contains(refusal("@GenerateMapping", "TagMapping", "Tag"))
          .anySatisfy(
              error ->
                  Assertions.assertThat(error)
                      .contains("'%s.Circle' of 'Shape' has no mapping spec".formatted(PKG))
                      .doesNotContain("LooseMapping"));
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"String", "String[]"})
    @DisplayName("a refused spec over other type arguments is not named")
    void aRefusedSpecOverOtherTypeArgumentsIsNotNamed(String argument) throws IOException {
      assertNotBlamed(
          "MappingSpec<Page<Tag>, PageDto<Tag>>",
          "PageMapping",
          source("Order", "public record Order(Page<%s> part) {}".formatted(argument)),
          source("OrderDto", "public record OrderDto(PageDto<%s> part) {}".formatted(argument)));
    }

    @Test
    @DisplayName("a refused generic spec is not named for a pair outside its bounds")
    void aRefusedGenericSpecWhoseBoundsThePairMissesIsNotNamed() throws IOException {
      assertNotBlamed(
          "MappingSpec<Page<T>, PageDto<T>>",
          "PageMapping<T extends Number>",
          source("Order", "public record Order(Page<String> part) {}"),
          source("OrderDto", "public record OrderDto(PageDto<String> part) {}"));
    }

    /**
     * Asserts that an order the change brings fails for want of a spec for its part, and that the
     * page spec, refused for naming a hidden type, is not given as the reason.
     */
    private void assertNotBlamed(
        String pair, String spec, JavaFileObject order, JavaFileObject orderDto)
        throws IOException {
      Reprocessing.Run run =
          afterAChange(
              List.of(
                  PAGE,
                  PAGE_DTO,
                  source(
                      "PageMapping",
                      """
                      @GenerateMapping
                      public interface %s extends %s {
                        default Tag helper() {
                          return null;
                        }
                      }
                      """
                          .formatted(spec, pair))),
              List.of(order, orderDto, ORDER_MAPPING),
              writing("Tag", TAG));

      Assertions.assertThat(run.diagnostics())
          .hasSize(2)
          .contains(refusal("@GenerateMapping", "PageMapping", "Tag"))
          .anySatisfy(
              error ->
                  Assertions.assertThat(error)
                      .contains("'OrderDto.part' has no usable source")
                      .doesNotContain("PageMapping"));
    }

    @Test
    @DisplayName("a sealed spec wanting a subtype's spec is not told of a refused spec beside it")
    void aSealedSpecWantingASpecIsNotToldOfARefusedOne() throws IOException {
      Reprocessing.Run run =
          afterAChange(
              List.of(
                  TAG_DTO,
                  TAG_MAPPING,
                  Dispatch.sealed("Shape", List.of("Circle")),
                  Dispatch.sealed("ShapeDto", List.of("CircleDto")),
                  source("Circle", "public record Circle(Tag tag) implements Shape {}"),
                  source(
                      "CircleDto", "public record CircleDto(TagDto tag) implements ShapeDto {}")),
              List.of(spec("ShapeMapping", "Shape", "ShapeDto")),
              writing("Tag", TAG));

      Assertions.assertThat(run.diagnostics())
          .hasSize(2)
          .contains(refusal("@GenerateMapping", "TagMapping", "Tag"))
          .anySatisfy(
              error ->
                  Assertions.assertThat(error)
                      .contains("has no mapping spec")
                      .doesNotContain("TagMapping"));
    }

    @Test
    @DisplayName("a refused generic spec is named where its pair stands for the one nested")
    void aRefusedGenericSpecIsNamed() throws IOException {
      Reprocessing.Run run =
          afterAChange(
              List.of(
                  PAGE,
                  PAGE_DTO,
                  source(
                      "PageMapping",
                      """
                      @GenerateMapping
                      public interface PageMapping<T> extends MappingSpec<Page<T>, PageDto<T>> {
                        default Tag helper() {
                          return null;
                        }
                      }
                      """),
                  source("Order", "public record Order(Page<String> page) {}"),
                  source("OrderDto", "public record OrderDto(PageDto<String> page) {}"),
                  ORDER_MAPPING),
              List.of(),
              writing("Tag", TAG));

      Assertions.assertThat(run.diagnostics())
          .containsExactlyInAnyOrder(
              refusal("@GenerateMapping", "PageMapping", "Tag"),
              nestingRefusal("@GenerateMapping", "OrderMapping", "PageMapping"));
    }

    @Test
    @DisplayName("another refusal for want of a refused spec's pair names that spec in its reason")
    void anotherRefusalForWantOfARefusedSpecNamesIt() throws IOException {
      Reprocessing.Run run =
          afterAChange(
              List.of(
                  TAG_DTO,
                  TAG_MAPPING,
                  source("Order", "public record Order(java.util.Optional<Tag> tag) {}"),
                  source(
                      "OrderDto",
                      """
                      public class OrderDto {
                        private TagDto tag;
                        public TagDto getTag() { return tag; }
                        public void setTag(TagDto tag) { this.tag = tag; }
                      }
                      """),
                  ORDER_MAPPING),
              List.of(),
              writing("Tag", TAG));

      Assertions.assertThat(run.diagnostics())
          .hasSize(2)
          .contains(refusal("@GenerateMapping", "TagMapping", "Tag"))
          .anySatisfy(
              error ->
                  Assertions.assertThat(error)
                      .contains(
                          "'TagMapping' maps this pair, but is refused in this compilation: correct"
                              + " what the error on that spec says."));
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"Hidden", "Tag", "TagDto"})
    @DisplayName(
        "a refused spec whose pair never names its type parameter is named with both faults, and"
            + " no second spec is asked for, whether javac hides a type beside its pair or in it")
    void aRefusedSpecWithAnUnnamedParameterIsNamed(String hidden) throws IOException {
      List<JavaFileObject> sources =
          Stream.of("Tag", "TagDto", "Badge", "BadgeDto")
              .filter(type -> !type.equals(hidden))
              .map(type -> source(type, "public record %s(String id) {}".formatted(type)))
              .collect(Collectors.toCollection(ArrayList::new));
      sources.addAll(
          List.of(
              naming("BadgeMapping", "Badge", "BadgeDto", hidden),
              ORDER,
              source("OrderDto", "public record OrderDto(String id, TagDto tag) {}")));

      Reprocessing.Run run =
          afterAChange(
              sources,
              List.of(naming("TagMapping<T>", "Tag", "TagDto", hidden), ORDER_MAPPING),
              writing(hidden, "public record %s(String id) {}".formatted(hidden)));

      Assertions.assertThat(run.diagnostics())
          .hasSize(3)
          .contains(
              refusal("@GenerateMapping", "BadgeMapping", hidden),
              refusal("@GenerateMapping", "TagMapping", hidden))
          .anySatisfy(
              error ->
                  Assertions.assertThat(error)
                      .contains(
                          "nothing in the pair binds its type parameter 'T'",
                          "but is refused in this compilation",
                          "Remove 'T' from 'TagMapping', rather than declaring a second spec")
                      .doesNotContain("or declare a @GenerateMapping spec"));
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(Dispatch.class)
    @DisplayName(
        "a sealed spec dispatching to a refused spec whose pair never names its type parameter is"
            + " told of both faults")
    void aSealedSpecIsToldOfBothFaultsOfARefusedSpec(Dispatch dispatch) throws IOException {
      Reprocessing.Run run =
          dispatchingTo(dispatch, spec("CircleMapping<T>", "Circle", "CircleDto"));

      Assertions.assertThat(run.diagnostics())
          .containsExactlyInAnyOrder(
              refusal("@GenerateMapping", "BadgeMapping", dispatch.written),
              refusal("@GenerateMapping", "CircleMapping", dispatch.written),
              "ERROR: @GenerateMapping: the Impl of '%s.ShapeMapping' cannot be generated in this"
                      .formatted(PKG)
                  + " compilation. It nests through '%s.CircleMapping', which is refused in this"
                      .formatted(PKG)
                  + " compilation, and nothing in that spec's pair binds its type parameter 'T'."
                  + " Correct what the error on that spec says, remove 'T' from it, and this Impl is"
                  + " generated too.");
    }

    @Test
    @DisplayName(
        "a sealed spec dispatching to a refused spec that takes its prism from the caller is told to"
            + " declare another")
    void aSealedSpecIsToldToDeclareAnotherBesideASpecForItsLeaves() throws IOException {
      Reprocessing.Run run =
          dispatchingTo(
              Dispatch.NO_SPEC,
              source(
                  "CircleMapping",
                  """
                  @GenerateMapping
                  public interface CircleMapping<T, U> extends MappingSpec<Circle, CircleDto> {
                    ValidatedPrism<Integer, Integer> size();
                  }
                  """));

      Assertions.assertThat(run.diagnostics())
          .hasSize(3)
          .anySatisfy(
              error ->
                  Assertions.assertThat(error)
                      .contains(
                          "nothing in that spec's pair binds its type parameters 'T' and 'U'",
                          "and declare another @GenerateMapping spec for its pair, here or in")
                      .doesNotContain("remove 'T'", "this Impl is generated too"));
    }

    /**
     * Builds a sealed pair's types, then adds its specs, {@code circle} among them. A handed-over
     * spec names the type javac hides.
     */
    private Reprocessing.Run dispatchingTo(Dispatch dispatch, JavaFileObject circle)
        throws IOException {
      List<JavaFileObject> types =
          Stream.concat(
                  dispatch.sources().stream()
                      .filter(source -> !source.getName().endsWith("Mapping.java")),
                  Stream.of(
                      source("Badge", "public record Badge(String id) {}"),
                      source("BadgeDto", "public record BadgeDto(String id) {}"),
                      naming("BadgeMapping", "Badge", "BadgeDto", dispatch.written)))
              .toList();
      List<JavaFileObject> specs =
          Stream.concat(
                  dispatch.sources().stream()
                      .filter(source -> source.getName().endsWith("Mapping.java"))
                      .filter(source -> !source.getName().endsWith("CircleMapping.java")),
                  Stream.of(circle))
              .toList();
      return afterAChange(
          types,
          specs,
          writing(
              dispatch.written,
              Dispatch.subtype(
                  dispatch.written, dispatch.written.equals("Circle") ? "Shape" : "ShapeDto")));
    }

    @Test
    @DisplayName(
        "a refused spec whose abstract leaf may be in a mix-in javac hides is not told to drop its"
            + " type parameter")
    void aRefusedSpecThatMayTakeItsPrismKeepsItsParameter() throws IOException {
      Reprocessing.Run run =
          afterAChange(
              List.of(
                  source("Tag", TAG),
                  TAG_DTO,
                  source("Badge", "public record Badge(String id) {}"),
                  source("BadgeDto", "public record BadgeDto(String id) {}"),
                  naming("BadgeMapping", "Badge", "BadgeDto", "Leaves"),
                  ORDER,
                  source("OrderDto", "public record OrderDto(String id, TagDto tag) {}")),
              List.of(
                  source(
                      "TagMapping",
                      """
                      @GenerateMapping
                      public interface TagMapping<T> extends MappingSpec<Tag, TagDto>, Leaves {}
                      """),
                  ORDER_MAPPING),
              writing(
                  "Leaves", "public interface Leaves { ValidatedPrism<String, String> id(); }"));

      Assertions.assertThat(run.diagnostics())
          .hasSize(3)
          .contains(refusal("@GenerateMapping", "TagMapping", "Leaves"))
          .anySatisfy(
              error ->
                  Assertions.assertThat(error)
                      .contains(
                          "nothing in the pair binds its type parameter 'T'",
                          "or declare a @GenerateMapping spec")
                      .doesNotContain("Remove 'T'"));
    }

    @Test
    @DisplayName(
        "a refused spec that maps a pair is named before one whose pair leaves a type parameter"
            + " unnamed")
    void aRefusedSpecIsNamedBeforeOneWithAnUnnamedParameter() throws IOException {
      Reprocessing.Run run =
          afterAChange(
              List.of(
                  source("Tag", TAG),
                  TAG_DTO,
                  naming("TagMapping", "Tag", "TagDto", "Hidden"),
                  source("Order", "public record Order(java.util.Optional<Tag> tag) {}"),
                  source(
                      "OrderDto",
                      """
                      public class OrderDto {
                        private TagDto tag;
                        public TagDto getTag() { return tag; }
                        public void setTag(TagDto tag) { this.tag = tag; }
                      }
                      """)),
              List.of(spec("LooseMapping<T>", "Tag", "TagDto"), ORDER_MAPPING),
              writing("Hidden", "public record Hidden(String id) {}"));

      Assertions.assertThat(run.diagnostics())
          .hasSize(3)
          .contains(refusal("@GenerateMapping", "TagMapping", "Hidden"))
          .anySatisfy(
              error ->
                  Assertions.assertThat(error)
                      .contains("type parameter 'T' of 'LooseMapping' is named by neither side"))
          .anySatisfy(
              error ->
                  Assertions.assertThat(error)
                      .contains("'TagMapping' maps this pair, but is refused in this compilation")
                      .doesNotContain("LooseMapping"));
    }
  }
}
