// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.optics.processing;

import static com.google.testing.compile.CompilationSubject.assertThat;
import static com.google.testing.compile.Compiler.javac;
import static org.higherkindedj.hkt.assertions.ValidatedAssert.assertThatValidated;
import static org.higherkindedj.optics.processing.RuntimeCompilationHelper.invoke;
import static org.junit.jupiter.api.Named.named;

import com.google.testing.compile.Compilation;
import com.google.testing.compile.JavaFileObjects;
import java.io.IOException;
import java.lang.reflect.Constructor;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import javax.tools.JavaFileObject;
import javax.tools.StandardLocation;
import org.assertj.core.api.Assertions;
import org.higherkindedj.hkt.nonemptylist.NonEmptyList;
import org.higherkindedj.hkt.validated.FieldError;
import org.higherkindedj.hkt.validated.Validated;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Named;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

@DisplayName("MergeProcessor - @GenerateMerge, one target from N sources")
class MergeProcessorTest {

  private static final JavaFileObject RECORDS =
      JavaFileObjects.forSourceString(
          "com.example.Records",
          """
          package com.example;

          public final class Records {
            public record User(String name, String email) {}

            public record Account(String iban, int balance) {}

            public record Settings(boolean darkMode) {}

            public record EmailAddress(String value) {}

            public record Dashboard(String name, String iban, boolean darkMode) {}

            public record TypedDashboard(String name, EmailAddress email, int balance) {}
          }
          """);

  private static JavaFileObject spec(String name, String body) {
    return JavaFileObjects.forSourceString(
        "com.example." + name,
        """
        package com.example;

        import org.higherkindedj.hkt.nonemptylist.NonEmptyList;
        import org.higherkindedj.hkt.validated.FieldError;
        import org.higherkindedj.hkt.validated.Validated;
        import org.higherkindedj.optics.annotations.GenerateMerge;
        import org.higherkindedj.optics.validated.ValidatedPrism;

        @GenerateMerge
        """
            + body);
  }

  private Compilation compile(JavaFileObject... sources) {
    return javac().withProcessors(new MergeProcessor()).compile(sources);
  }

  /**
   * Compiles under the lints a user's own build may run with, so a generated fill that is merely
   * unchecked - not a hard error - is still caught.
   */
  private Compilation compileLinted(JavaFileObject... sources) {
    return javac()
        .withProcessors(new MergeProcessor())
        .withOptions("-Xlint:unchecked,rawtypes", "-Werror")
        .compile(sources);
  }

  private static String generatedSource(Compilation compilation, String qualifiedName) {
    Optional<JavaFileObject> file =
        compilation.generatedFile(
            StandardLocation.SOURCE_OUTPUT, qualifiedName.replace('.', '/') + ".java");
    Assertions.assertThat(file).isPresent();
    try {
      return file.get().getCharContent(true).toString();
    } catch (IOException e) {
      throw new AssertionError(e);
    }
  }

  @Nested
  @DisplayName("Happy paths")
  class HappyPaths {

    @Test
    @DisplayName("identity fills generate a plain constructor call, no Validated")
    void identityFillsGeneratePlainConstruction() {
      Compilation compilation =
          compile(
              RECORDS,
              spec(
                  "DashboardAssembly",
                  """
                  public interface DashboardAssembly {
                    Records.Dashboard assemble(
                        Records.User user, Records.Account account, Records.Settings settings);
                  }
                  """));
      assertThat(compilation).succeeded();
      String generated = generatedSource(compilation, "com.example.DashboardAssemblyImpl");
      Assertions.assertThat(generated)
          .contains("public final class DashboardAssemblyImpl implements DashboardAssembly")
          .contains("public static final DashboardAssemblyImpl INSTANCE")
          .contains("Objects.requireNonNull(user, \"user must not be null\")")
          .contains("Objects.requireNonNull(settings, \"settings must not be null\")")
          .contains(
              "return new Records.Dashboard(user.name(), account.iban(), settings.darkMode())")
          .doesNotContain("Validated")
          .doesNotContain("hkj$ifPresent");
    }

    @Test
    @DisplayName("a fallible leaf switches to the accumulating fields() assembly")
    void fallibleLeafAccumulates() {
      Compilation compilation =
          compile(
              RECORDS,
              spec(
                  "TypedAssembly",
                  """
                  public interface TypedAssembly {
                    Validated<NonEmptyList<FieldError>, Records.TypedDashboard> assemble(
                        Records.User user, Records.Account account);

                    default ValidatedPrism<String, Records.EmailAddress> email() {
                      return ValidatedPrism.of(
                          raw ->
                              raw.contains("@")
                                  ? Validated.validNel(new Records.EmailAddress(raw))
                                  : Validated.invalidNel(FieldError.of("not an email address")),
                          Records.EmailAddress::value);
                    }
                  }
                  """));
      assertThat(compilation).succeeded();
      String generated = generatedSource(compilation, "com.example.TypedAssemblyImpl");
      Assertions.assertThat(generated)
          .contains("return hkj$construct(")
          .contains("Validated.fields()")
          // reference reads are null-guarded; the primitive balance can never be null
          .contains(".field(\"name\", hkj$ifPresent(user.name(), Validated::validNel))")
          .contains(".field(\"email\", hkj$ifPresent(user.email(), email()::parse))")
          .contains(".field(\"balance\", Validated.validNel(account.balance()))")
          .contains("-> () -> new Records.TypedDashboard(")
          .contains("\"not a valid TypedDashboard\");")
          .contains("private static <S, A> Validated<NonEmptyList<FieldError>, A> hkj$ifPresent(")
          .contains("private static <T> Validated<NonEmptyList<FieldError>, T> hkj$construct(");
    }
  }

  @Nested
  @DisplayName("Nested fills through the mapping registry")
  class NestedFills {

    private static final JavaFileObject NESTED_RECORDS =
        JavaFileObjects.forSourceString(
            "com.example.Nested",
            """
            package com.example;

            public final class Nested {
              public record Customer(String name, Records.EmailAddress email) {}

              public record CustomerDto(String name, String email) {}

              public record CustomerSummaryDto(String name) {}

              public record Wrapper(CustomerDto customer) {}

              public record Profile(String name, Customer customer) {}
            }
            """);

    private static final JavaFileObject CUSTOMER_MAPPING =
        JavaFileObjects.forSourceString(
            "com.example.CustomerMapping",
            """
            package com.example;

            import org.higherkindedj.hkt.validated.FieldError;
            import org.higherkindedj.hkt.validated.Validated;
            import org.higherkindedj.optics.annotations.GenerateMapping;
            import org.higherkindedj.optics.annotations.MappingSpec;
            import org.higherkindedj.optics.validated.ValidatedPrism;

            @GenerateMapping
            public interface CustomerMapping
                extends MappingSpec<Nested.Customer, Nested.CustomerDto> {
              default ValidatedPrism<String, Records.EmailAddress> email() {
                return ValidatedPrism.of(
                    raw ->
                        raw.contains("@")
                            ? Validated.validNel(new Records.EmailAddress(raw))
                            : Validated.invalidNel(FieldError.of("not an email address")),
                    Records.EmailAddress::value);
              }
            }
            """);

    /** A projection spec for the same domain type: registered but not parse-capable. */
    private static final JavaFileObject PROJECTION_MAPPING =
        JavaFileObjects.forSourceString(
            "com.example.CustomerSummaryMapping",
            """
            package com.example;

            import org.higherkindedj.optics.annotations.GenerateMapping;
            import org.higherkindedj.optics.annotations.MappingSpec;

            @GenerateMapping
            public interface CustomerSummaryMapping
                extends MappingSpec<Nested.Customer, Nested.CustomerSummaryDto> {}
            """);

    /** Parse-capable decoys the nested filter must skip: wrong wire, then wrong domain. */
    private static final JavaFileObject DECOY_MAPPINGS =
        JavaFileObjects.forSourceString(
            "com.example.DecoyMappings",
            """
            package com.example;

            import org.higherkindedj.optics.annotations.GenerateMapping;
            import org.higherkindedj.optics.annotations.MappingSpec;

            public final class DecoyMappings {
              @GenerateMapping
              public interface WrongWire
                  extends MappingSpec<Records.EmailAddress, Records.EmailAddress> {}

              @GenerateMapping
              public interface WrongDomain extends MappingSpec<Records.User, Nested.CustomerDto> {}
            }
            """);

    private Compilation compileWithMapping(JavaFileObject... sources) {
      return javac().withProcessors(new MergeProcessor(), new MappingProcessor()).compile(sources);
    }

    @Test
    @DisplayName("a component pair mapped by a sibling spec fills through its Impl")
    void nestedComponentFillsThroughSiblingImpl() {
      Compilation compilation =
          compileWithMapping(
              RECORDS,
              NESTED_RECORDS,
              CUSTOMER_MAPPING,
              PROJECTION_MAPPING,
              DECOY_MAPPINGS,
              spec(
                  "ProfileAssembly",
                  """
                  public interface ProfileAssembly {
                    Validated<NonEmptyList<FieldError>, Nested.Profile> assemble(
                        Records.User user, Nested.Wrapper wrapper);
                  }
                  """));
      assertThat(compilation).succeeded();
      String generated = generatedSource(compilation, "com.example.ProfileAssemblyImpl");
      Assertions.assertThat(generated)
          .contains(
              ".field(\"customer\", hkj$ifPresent(wrapper.customer(),"
                  + " CustomerMappingImpl.INSTANCE.asValidatedPrism()::parse))")
          .contains(".field(\"name\", hkj$ifPresent(user.name(), Validated::validNel))");
    }

    @Test
    @DisplayName(
        "a null inside a nested source locates through the nesting from one assemble" + " call")
    void nestedNullsLocateThroughTheMergeSeam() {
      Compilation compilation =
          compileWithMapping(
              RECORDS,
              NESTED_RECORDS,
              CUSTOMER_MAPPING,
              PROJECTION_MAPPING,
              DECOY_MAPPINGS,
              spec(
                  "ProfileAssembly",
                  """
                  public interface ProfileAssembly {
                    Validated<NonEmptyList<FieldError>, Nested.Profile> assemble(
                        Records.User user, Nested.Wrapper wrapper);
                  }
                  """));
      assertThat(compilation).succeeded();
      var result = new RuntimeCompilationHelper.CompiledResult(compilation);
      try {
        Object assembly = result.instance("com.example.ProfileAssemblyImpl");
        Object customerDto =
            result
                .loadClass("com.example.Nested$CustomerDto")
                .getDeclaredConstructor(String.class, String.class)
                .newInstance("Bob", null);
        Object wrapper =
            result
                .loadClass("com.example.Nested$Wrapper")
                .getDeclaredConstructor(result.loadClass("com.example.Nested$CustomerDto"))
                .newInstance(customerDto);
        Object user =
            result
                .loadClass("com.example.Records$User")
                .getDeclaredConstructor(String.class, String.class)
                .newInstance(null, "ada@x.com");

        @SuppressWarnings("unchecked")
        Validated<NonEmptyList<FieldError>, Object> merged =
            (Validated<NonEmptyList<FieldError>, Object>)
                invoke(assembly, "assemble", user, wrapper);
        assertThatValidated(merged)
            .isInvalid()
            .hasFieldErrors("name: must not be null", "customer.email: must not be null");
      } catch (ReflectiveOperationException e) {
        throw new AssertionError(e);
      }
    }

    @Test
    @DisplayName("an explicit leaf beats the nested spec")
    void explicitLeafBeatsNestedSpec() {
      Compilation compilation =
          compileWithMapping(
              RECORDS,
              NESTED_RECORDS,
              CUSTOMER_MAPPING,
              spec(
                  "LeafFirstAssembly",
                  """
                  public interface LeafFirstAssembly {
                    Validated<NonEmptyList<FieldError>, Nested.Profile> assemble(
                        Records.User user, Nested.Wrapper wrapper);

                    default ValidatedPrism<Nested.CustomerDto, Nested.Customer> customer() {
                      return CustomerMappingImpl.INSTANCE.asValidatedPrism();
                    }
                  }
                  """));
      assertThat(compilation).succeeded();
      String generated = generatedSource(compilation, "com.example.LeafFirstAssemblyImpl");
      Assertions.assertThat(generated)
          .contains(".field(\"customer\", hkj$ifPresent(wrapper.customer(), customer()::parse))")
          .doesNotContain("asValidatedPrism()::parse");
    }

    @Test
    @DisplayName("a projection spec that cannot fill is named in the failure")
    void projectionSpecNamedInFillFailure() {
      JavaFileObject summaryWrapper =
          JavaFileObjects.forSourceString(
              "com.example.SummaryWrapper",
              """
              package com.example;

              public record SummaryWrapper(Nested.CustomerSummaryDto customer) {}
              """);
      JavaFileObject decoyProjections =
          JavaFileObjects.forSourceString(
              "com.example.DecoyProjections",
              """
              package com.example;

              import org.higherkindedj.optics.annotations.GenerateMapping;
              import org.higherkindedj.optics.annotations.MappingSpec;

              public final class DecoyProjections {
                public record UserSummaryDto(String name) {}

                @GenerateMapping
                public interface WrongWireProjection
                    extends MappingSpec<Records.User, UserSummaryDto> {}

                @GenerateMapping
                public interface WrongDomainProjection
                    extends MappingSpec<Records.User, Nested.CustomerSummaryDto> {}
              }
              """);
      Compilation compilation =
          compileWithMapping(
              RECORDS,
              NESTED_RECORDS,
              CUSTOMER_MAPPING,
              PROJECTION_MAPPING,
              decoyProjections,
              summaryWrapper,
              spec(
                  "SummaryAssembly",
                  """
                  public interface SummaryAssembly {
                    Validated<NonEmptyList<FieldError>, Nested.Profile> assemble(
                        Records.User user, SummaryWrapper wrapper);
                  }
                  """));
      assertThat(compilation).failed();
      assertThat(compilation)
          .hadErrorContaining(
              "'CustomerSummaryMapping' maps this pair but is a projection (no parse), so it"
                  + " cannot fill a merge");

      // Without the matching projection the hint stream exhausts the decoys and stays silent.
      Compilation noMatch =
          compileWithMapping(
              RECORDS,
              NESTED_RECORDS,
              decoyProjections,
              summaryWrapper,
              spec(
                  "SilentSummaryAssembly",
                  """
                  public interface SilentSummaryAssembly {
                    Validated<NonEmptyList<FieldError>, Nested.Profile> assemble(
                        Records.User user, SummaryWrapper wrapper);
                  }
                  """));
      assertThat(noMatch).failed();
      assertThat(noMatch)
          .hadErrorContaining("target component 'Profile.customer' has no usable fill");
    }

    @Test
    @DisplayName("two mapping specs for one pair make the nested fill ambiguous")
    void ambiguousNestedSpecsRejected() {
      JavaFileObject duplicate =
          JavaFileObjects.forSourceString(
              "com.example.OtherCustomerMapping",
              """
              package com.example;

              import org.higherkindedj.hkt.validated.Validated;
              import org.higherkindedj.optics.annotations.GenerateMapping;
              import org.higherkindedj.optics.annotations.MappingSpec;
              import org.higherkindedj.optics.validated.ValidatedPrism;

              @GenerateMapping
              public interface OtherCustomerMapping
                  extends MappingSpec<Nested.Customer, Nested.CustomerDto> {
                default ValidatedPrism<String, Records.EmailAddress> email() {
                  return ValidatedPrism.of(
                      raw -> Validated.validNel(new Records.EmailAddress(raw)),
                      Records.EmailAddress::value);
                }
              }
              """);
      Compilation compilation =
          compileWithMapping(
              RECORDS,
              NESTED_RECORDS,
              CUSTOMER_MAPPING,
              duplicate,
              spec(
                  "AmbiguousAssembly",
                  """
                  public interface AmbiguousAssembly {
                    Validated<NonEmptyList<FieldError>, Nested.Profile> assemble(
                        Records.User user, Nested.Wrapper wrapper);
                  }
                  """));
      assertThat(compilation).failed();
      assertThat(compilation)
          .hadErrorContaining("target component 'customer' matches more than one mapping spec");
      assertThat(compilation)
          .hadErrorContaining(
              "Add 'default ValidatedPrism<com.example.Nested.CustomerDto,"
                  + " com.example.Nested.Customer> customer()' to the spec (source first, target"
                  + " second), delegating to the spec you want, or remove the duplicate spec.");
    }

    @Test
    @DisplayName("a nested fill counts as fallible for the return-type discipline")
    void nestedFillDemandsValidatedReturn() {
      Compilation compilation =
          compileWithMapping(
              RECORDS,
              NESTED_RECORDS,
              CUSTOMER_MAPPING,
              spec(
                  "PlainNestedAssembly",
                  """
                  public interface PlainNestedAssembly {
                    Nested.Profile assemble(Records.User user, Nested.Wrapper wrapper);
                  }
                  """));
      assertThat(compilation).failed();
      assertThat(compilation)
          .hadErrorContaining("uses fallible fills but declares a plain 'Profile' return");
    }
  }

  @Nested
  @DisplayName("Nested fills through a generic mapping spec")
  class GenericFills {

    private static final String THREADED =
        """
        @GenerateMapping
        interface PageMapping<T> extends MappingSpec<Page<T>, PageDto<T>> {}
        """;

    private static final String ELEMENT_MAPPED =
        """
        @GenerateMapping
        interface CodecPageMapping<T, TDto> extends MappingSpec<Page<T>, PageDto<TDto>> {
          ValidatedPrism<TDto, T> items();
        }
        """;

    private static final String VIEW_MERGE =
        """
        @GenerateMerge
        interface ViewMerge {
          Validated<NonEmptyList<FieldError>, View> merge(Meta meta, Feed feed);
        }
        """;

    private static final String TEXT_VIEW_MERGE =
        """
        @GenerateMerge
        interface TextViewMerge {
          Validated<NonEmptyList<FieldError>, View> merge(Meta meta, TextFeed feed);
        }
        """;

    /** A feed's page merged into a view, beside the specs and merges {@code declarations} adds. */
    private static JavaFileObject feeds(String declarations) {
      return JavaFileObjects.forSourceString(
          "com.example.Feeds",
          """
          package com.example;

          import java.util.Arrays;
          import java.util.List;
          import org.higherkindedj.hkt.nonemptylist.NonEmptyList;
          import org.higherkindedj.hkt.validated.FieldError;
          import org.higherkindedj.hkt.validated.Validated;
          import org.higherkindedj.optics.annotations.GenerateMapping;
          import org.higherkindedj.optics.annotations.GenerateMerge;
          import org.higherkindedj.optics.annotations.MappingSpec;
          import org.higherkindedj.optics.validated.StandardCodecs;
          import org.higherkindedj.optics.validated.ValidatedPrism;

          record Page<T>(List<T> items, int total) {}

          record PageDto<T>(List<T> items, int total) {}

          record Meta(String id) {}

          record Feed(PageDto<Integer> results) {}

          record TextFeed(PageDto<String> results) {}

          record View(String id, Page<Integer> results) {}
          """
              + declarations);
    }

    private Compilation compileStrict(JavaFileObject source) {
      return javac()
          .withProcessors(new MergeProcessor(), new MappingProcessor())
          .withOptions("-Xlint:all,-processing,-auxiliaryclass", "-Werror")
          .compile(source);
    }

    @SuppressWarnings("unchecked") // reflective call into the generated Impl
    private static Validated<NonEmptyList<FieldError>, Object> probe(
        RuntimeCompilationHelper.CompiledResult result, String method)
        throws ReflectiveOperationException {
      return (Validated<NonEmptyList<FieldError>, Object>)
          result.invokeStatic("com.example.Probe", method);
    }

    @Test
    @DisplayName("a threaded spec fills through its instance(), a failure located through it")
    void threadedSpecFillsAMerge() throws ReflectiveOperationException {
      Compilation compilation =
          compileStrict(
              feeds(
                  THREADED
                      + VIEW_MERGE
                      + """
                      final class Probe {
                        static Object merged() {
                          return ViewMergeImpl.INSTANCE.merge(
                              new Meta("m1"), new Feed(new PageDto<>(List.of(4, 2), 2)));
                        }

                        static Object withNull() {
                          return ViewMergeImpl.INSTANCE.merge(
                              new Meta("m1"), new Feed(new PageDto<>(Arrays.asList(4, null), 2)));
                        }

                        static View expected() {
                          return new View("m1", new Page<>(List.of(4, 2), 2));
                        }
                      }
                      """));
      assertThat(compilation).succeededWithoutWarnings();
      Assertions.assertThat(generatedSource(compilation, "com.example.ViewMergeImpl"))
          .contains(
              ".field(\"results\", hkj$ifPresent(feed.results(),"
                  + " PageMappingImpl.<Integer>instance().asValidatedPrism()::parse))");
      var result = new RuntimeCompilationHelper.CompiledResult(compilation);
      assertThatValidated(probe(result, "merged"))
          .hasValue(result.invokeStatic("com.example.Probe", "expected"));
      assertThatValidated(probe(result, "withNull"))
          .hasFieldErrors("results.items.1: must not be null");
    }

    @Test
    @DisplayName("a spec for exactly the pair takes precedence over a threaded one")
    void concreteSpecTakesPrecedence() {
      Compilation compilation =
          compileStrict(
              feeds(
                  THREADED
                      + VIEW_MERGE
                      + """
                      @GenerateMapping
                      interface IntPageMapping extends MappingSpec<Page<Integer>, PageDto<Integer>> {}
                      """));
      assertThat(compilation).succeededWithoutWarnings();
      Assertions.assertThat(generatedSource(compilation, "com.example.ViewMergeImpl"))
          .contains("IntPageMappingImpl.INSTANCE.asValidatedPrism()::parse")
          .doesNotContain("PageMappingImpl.<Integer>instance()");
    }

    @Test
    @DisplayName("a spec whose type parameter its pair never names fills nothing, and says why")
    void aSpecWithAnUnboundTypeParameterFillsNothing() {
      String unbound =
          """
          @GenerateMapping
          interface OddPageMapping<T> extends MappingSpec<Page<Integer>, PageDto<Integer>> {}
          """;
      Compilation alone = compileStrict(feeds(unbound + VIEW_MERGE));
      assertThat(alone).failed();
      assertThat(alone).hadErrorCount(2);
      assertThat(alone)
          .hadErrorContaining("'OddPageMapping' is named by neither side of its pair.");
      assertThat(alone).hadErrorContaining("target component 'View.results' has no usable fill");
      assertThat(alone)
          .hadErrorContaining(
              "'OddPageMapping' has this pair's shape, but nothing in the pair binds its type"
                  + " parameter 'T', so it cannot be used here. Remove 'T' from 'OddPageMapping',"
                  + " rather than declaring a second spec for the pair.");
      Assertions.assertThat(alone.errors().toString())
          .doesNotContain("declare a @GenerateMapping spec");

      Compilation beside = compileStrict(feeds(unbound + THREADED + VIEW_MERGE));
      assertThat(beside).failed();
      assertThat(beside).hadErrorCount(1);
      assertThat(beside)
          .hadErrorContaining("'OddPageMapping' is named by neither side of its pair.");
    }

    @Test
    @DisplayName("two threaded specs for one pair are ambiguous, each call spelt with its witness")
    void twoThreadedSpecsAreAmbiguous() {
      Compilation compilation =
          compileStrict(
              feeds(
                  THREADED
                      + VIEW_MERGE
                      + """
                      @GenerateMapping
                      interface OtherPageMapping<T> extends MappingSpec<Page<T>, PageDto<T>> {}
                      """));
      assertThat(compilation).failed();
      assertThat(compilation)
          .hadErrorContaining(
              "target component 'results' matches more than one mapping spec: [PageMapping,"
                  + " OtherPageMapping].");
      assertThat(compilation)
          .hadErrorContaining(
              "delegating to the spec you want, returning"
                  + " 'com.example.PageMappingImpl.<java.lang.Integer>instance().asValidatedPrism()'"
                  + " or"
                  + " 'com.example.OtherPageMappingImpl.<java.lang.Integer>instance().asValidatedPrism()',"
                  + " or declare a @GenerateMapping spec for exactly the pair, which takes"
                  + " precedence over a generic one.");
    }

    @Test
    @DisplayName("a threaded spec whose bound refuses the pair is named as the reason")
    void boundedSpecIsNamed() {
      Compilation compilation =
          compileStrict(
              feeds(
                  VIEW_MERGE
                      + """
                      @GenerateMapping
                      interface TextPageMapping<T extends CharSequence>
                          extends MappingSpec<Page<T>, PageDto<T>> {}
                      """));
      assertThat(compilation).failed();
      assertThat(compilation)
          .hadErrorContaining("target component 'View.results' has no usable fill.");
      assertThat(compilation)
          .hadErrorContaining(
              "'TextPageMapping' would map this pair with 'T' as 'Integer', but declares"
                  + " 'T extends CharSequence', and 'Integer' does not conform to 'CharSequence'.");
    }

    @Test
    @DisplayName("a threaded projection is named as unable to fill a merge")
    void threadedProjectionIsNamed() {
      Compilation compilation =
          compileStrict(
              feeds(
                  """
                  record PageView<T>(List<T> items) {}

                  record ViewFeed(PageView<Integer> results) {}

                  @GenerateMapping
                  interface PageViewMapping<T> extends MappingSpec<Page<T>, PageView<T>> {}

                  @GenerateMerge
                  interface ViewMerge {
                    Validated<NonEmptyList<FieldError>, View> merge(Meta meta, ViewFeed feed);
                  }
                  """));
      assertThat(compilation).failed();
      assertThat(compilation)
          .hadErrorContaining(
              "'PageViewMapping' maps this pair but is a projection (no parse), so it cannot fill"
                  + " a merge.");
    }

    @Test
    @DisplayName("a threaded spec takes precedence over an element-mapped one on a same-typed pair")
    void threadedSpecTakesPrecedenceOverElementMapped() {
      Compilation compilation = compileStrict(feeds(THREADED + ELEMENT_MAPPED + VIEW_MERGE));
      assertThat(compilation).succeededWithoutWarnings();
      Assertions.assertThat(generatedSource(compilation, "com.example.ViewMergeImpl"))
          .contains("PageMappingImpl.<Integer>instance().asValidatedPrism()::parse")
          .doesNotContain("CodecPageMappingImpl");
    }

    @Test
    @DisplayName("a threaded and an element-mapped spec, neither more specific, are ambiguous")
    void threadedAndFixedWireSpecsAreAmbiguous() {
      Compilation compilation =
          compileStrict(
              feeds(
                  THREADED
                      + """
                      @GenerateMapping
                      interface TextPageMapping<T> extends MappingSpec<Page<T>, PageDto<String>> {
                        ValidatedPrism<String, T> items();
                      }

                      record TextView(String id, Page<String> results) {}

                      @GenerateMerge
                      interface TextViewMerge {
                        Validated<NonEmptyList<FieldError>, TextView> merge(Meta meta, TextFeed feed);
                      }
                      """));
      assertThat(compilation).failed();
      assertThat(compilation)
          .hadErrorContaining(
              "target component 'results' matches more than one mapping spec: [PageMapping,"
                  + " TextPageMapping].");
    }

    private static final String WHOLE_LEAF =
        "default ValidatedPrism<com.example.PageDto<java.lang.String>,"
            + " com.example.Page<java.lang.Integer>> results()";

    /** What the merge below reads where the element pair itself has a leaf. */
    private static final String TEXT_PROBE =
        """
        final class Probe {
          static Object merged() {
            return TextViewMergeImpl.INSTANCE.merge(
                new Meta("m1"), new TextFeed(new PageDto<>(List.of("4", "2"), 2)));
          }

          static Object malformed() {
            return TextViewMergeImpl.INSTANCE.merge(
                new Meta("m1"), new TextFeed(new PageDto<>(Arrays.asList("4", "x", null), 2)));
          }

          static View expected() {
            return new View("m1", new Page<>(List.of(4, 2), 2));
          }
        }
        """;

    @Test
    @DisplayName("an element pair nothing maps is refused, with the leaf that supplies its prism")
    void unmappedElementPairIsRefused() throws ReflectiveOperationException {
      Compilation refused = compileStrict(feeds(ELEMENT_MAPPED + TEXT_VIEW_MERGE));
      assertThat(refused).failed();
      assertThat(refused)
          .hadErrorContaining(
              "@GenerateMerge: target component 'results' nests the element-mapped"
                  + " 'CodecPageMapping', but the element pair (java.lang.Integer,"
                  + " java.lang.String) for its leaf 'items' has no mapping.");
      assertThat(refused)
          .hadErrorContaining(
              "Add 'default ValidatedPrism<java.lang.String, java.lang.Integer> results()' to the"
                  + " spec (source first, target second).");
      Assertions.assertThat(refused.errors()).hasSize(1);

      Compilation followed =
          compileStrict(
              feeds(
                  ELEMENT_MAPPED
                      + """
                      @GenerateMerge
                      interface TextViewMerge {
                        Validated<NonEmptyList<FieldError>, View> merge(Meta meta, TextFeed feed);

                        default ValidatedPrism<java.lang.String, java.lang.Integer> results() {
                          return StandardCodecs.intFromString();
                        }
                      }
                      """
                      + TEXT_PROBE));
      assertThat(followed).succeededWithoutWarnings();
      Assertions.assertThat(generatedSource(followed, "com.example.TextViewMergeImpl"))
          .contains(
              ".field(\"results\", hkj$ifPresent(feed.results(), CodecPageMappingImpl.<Integer,"
                  + " String>of(results()).asValidatedPrism()::parse))");
      var result = new RuntimeCompilationHelper.CompiledResult(followed);
      assertThatValidated(probe(result, "merged"))
          .hasValue(result.invokeStatic("com.example.Probe", "expected"));
      assertThatValidated(probe(result, "malformed"))
          .hasFieldErrors(
              "results.items.1: not a 32-bit integer (expected e.g. 42)",
              "results.items.2: must not be null");
    }

    @Test
    @DisplayName("a same-named leaf over another pair is replaced by the one the element needs")
    void nearMissLeafIsReplaced() {
      Compilation compilation =
          compileStrict(
              feeds(
                  ELEMENT_MAPPED
                      + """
                      @GenerateMerge
                      interface TextViewMerge {
                        Validated<NonEmptyList<FieldError>, View> merge(Meta meta, TextFeed feed);

                        default ValidatedPrism<String, Long> results() {
                          return StandardCodecs.longFromString();
                        }
                      }
                      """));
      assertThat(compilation).failed();
      assertThat(compilation)
          .hadErrorContaining(
              "Replace 'results()' with 'default ValidatedPrism<java.lang.String,"
                  + " java.lang.Integer> results()' (source first, target second).");
    }

    @Test
    @DisplayName("two element-mapped specs alone are ambiguous, each composition spelt")
    void twoElementMappedSpecsAreAmbiguous() {
      Compilation compilation =
          compileStrict(
              feeds(
                  ELEMENT_MAPPED
                      + TEXT_VIEW_MERGE
                      + """
                      @GenerateMapping
                      interface OtherCodecPageMapping<T, TDto> extends MappingSpec<Page<T>, PageDto<TDto>> {
                        ValidatedPrism<TDto, T> items();
                      }
                      """));
      assertThat(compilation).failed();
      assertThat(compilation)
          .hadErrorContaining(
              "target component 'results' matches more than one mapping spec: [CodecPageMapping,"
                  + " OtherCodecPageMapping].");
      assertThat(compilation)
          .hadErrorContaining(
              "returning 'com.example.CodecPageMappingImpl.<java.lang.Integer,"
                  + " java.lang.String>of(...).asValidatedPrism()' with one ValidatedPrism per"
                  + " leaf, in the order 'items' or");
    }

    private static final String ITEMS =
        """
        record Item(String sku, int quantity) {}

        record ItemDto(String sku, int quantity) {}

        @GenerateMapping
        interface ItemMapping extends MappingSpec<Item, ItemDto> {}
        """;

    /** An item whose bean has no setter, so that its spec is parse-only. */
    private static final String PARSED_ITEM =
        """
        record Item(String sku) {}

        class ItemBean {
          public String getSku() {
            return "pear";
          }
        }

        @GenerateMapping
        interface ItemBeanMapping extends MappingSpec<Item, ItemBean> {}
        """;

    /** A feed of {@code source} merged into a basket of {@code target}, beside {@code members}. */
    private static String basketMerge(String source, String target, String members) {
      return """
          record ItemFeed(%s results) {}

          record Basket(String id, %s results) {}

          @GenerateMerge
          interface BasketMerge {
            Validated<NonEmptyList<FieldError>, Basket> merge(Meta meta, ItemFeed feed);
            %s
          }
          """
          .formatted(source, target, members);
    }

    @Test
    @DisplayName(
        "an ambiguity's composition is spelt with the prisms the registry maps each pair to")
    void ambiguousCompositionSpellsKnownPrisms() {
      String other =
          """
          @GenerateMapping
          interface OtherCodecPageMapping<T, TDto> extends MappingSpec<Page<T>, PageDto<TDto>> {
            ValidatedPrism<TDto, T> items();
          }
          """;
      String specs = ELEMENT_MAPPED + other + ITEMS;
      String leaf =
          "default ValidatedPrism<com.example.PageDto<com.example.ItemDto>,"
              + " com.example.Page<com.example.Item>> results()";
      String call =
          "com.example.CodecPageMappingImpl.<com.example.Item, com.example.ItemDto>of("
              + "com.example.ItemMappingImpl.INSTANCE.asValidatedPrism()).asValidatedPrism()";
      Compilation refused =
          compileStrict(feeds(specs + basketMerge("PageDto<ItemDto>", "Page<Item>", "")));
      assertThat(refused).failed();
      assertThat(refused)
          .hadErrorContaining(
              "Add '"
                  + leaf
                  + "' to the spec (source first, target second), delegating to the spec you want,"
                  + " returning '"
                  + call
                  + "' or 'com.example.OtherCodecPageMappingImpl.<");

      Compilation followed =
          compileStrict(
              feeds(
                  specs
                      + basketMerge(
                          "PageDto<ItemDto>", "Page<Item>", leaf + " { return " + call + "; }")));
      assertThat(followed).succeededWithoutWarnings();

      // a pair only another composition maps is left to the author, one prism per leaf
      Compilation nested =
          compileStrict(
              feeds(specs + basketMerge("PageDto<PageDto<ItemDto>>", "Page<Page<Item>>", "")));
      assertThat(nested).failed();
      assertThat(nested)
          .hadErrorContaining(
              "com.example.PageDto<com.example.ItemDto>>of(...).asValidatedPrism()' with one"
                  + " ValidatedPrism per leaf, in the order 'items' or");

      // and so is one whose only spec parses alone, which of(...) takes no prism from
      Compilation parsed =
          compileStrict(
              feeds(
                  ELEMENT_MAPPED
                      + other
                      + PARSED_ITEM
                      + basketMerge("PageDto<ItemBean>", "Page<Item>", "")));
      assertThat(parsed).failed();
      assertThat(parsed)
          .hadErrorContaining(
              "com.example.ItemBean>of(...).asValidatedPrism()' with one ValidatedPrism per leaf,");
    }

    @Test
    @DisplayName("an element-mapped spec composes from the spec that maps its element pair")
    void elementMappedSpecComposes() throws ReflectiveOperationException {
      Compilation compilation =
          compileStrict(
              feeds(
                  ELEMENT_MAPPED
                      + ITEMS
                      + basketMerge("PageDto<ItemDto>", "Page<Item>", "")
                      + """
                      final class Probe {
                        static Object merged() {
                          return BasketMergeImpl.INSTANCE.merge(
                              new Meta("b1"),
                              new ItemFeed(new PageDto<>(List.of(new ItemDto("pear", 3)), 1)));
                        }

                        static Object withNull() {
                          return BasketMergeImpl.INSTANCE.merge(
                              new Meta(null),
                              new ItemFeed(
                                  new PageDto<>(
                                      List.of(new ItemDto("pear", 3), new ItemDto(null, 1)), 2)));
                        }

                        static Basket expected() {
                          return new Basket("b1", new Page<>(List.of(new Item("pear", 3)), 1));
                        }
                      }
                      """));
      assertThat(compilation).succeededWithoutWarnings();
      Assertions.assertThat(generatedSource(compilation, "com.example.BasketMergeImpl"))
          .contains(
              "hkj$ifPresent(feed.results(), CodecPageMappingImpl.<Item, ItemDto>of("
                  + "ItemMappingImpl.INSTANCE.asValidatedPrism()).asValidatedPrism()::parse)");
      var result = new RuntimeCompilationHelper.CompiledResult(compilation);
      assertThatValidated(probe(result, "merged"))
          .hasValue(result.invokeStatic("com.example.Probe", "expected"));
      assertThatValidated(probe(result, "withNull"))
          .hasFieldErrors("id: must not be null", "results.items.1.sku: must not be null");
    }

    @Test
    @DisplayName("an element pair that is itself a generic pair composes in turn")
    void compositionRecurses() {
      Compilation compilation =
          compileStrict(
              feeds(
                  ELEMENT_MAPPED
                      + ITEMS
                      + basketMerge("PageDto<PageDto<ItemDto>>", "Page<Page<Item>>", "")
                      + """
                      record GridFeed(PageDto<PageDto<String>> results) {}

                      record Grid(String id, Page<Page<Integer>> results) {}

                      @GenerateMerge
                      interface GridMerge {
                        Validated<NonEmptyList<FieldError>, Grid> merge(Meta meta, GridFeed feed);

                        default ValidatedPrism<String, Integer> results() {
                          return StandardCodecs.intFromString();
                        }
                      }
                      """));
      assertThat(compilation).succeededWithoutWarnings();
      Assertions.assertThat(generatedSource(compilation, "com.example.BasketMergeImpl"))
          .contains(
              "CodecPageMappingImpl.<Page<Item>, PageDto<ItemDto>>of("
                  + "CodecPageMappingImpl.<Item, ItemDto>of("
                  + "ItemMappingImpl.INSTANCE.asValidatedPrism()).asValidatedPrism())"
                  + ".asValidatedPrism()::parse");
      // the leaf serves the innermost element pair, the only one it converts
      Assertions.assertThat(generatedSource(compilation, "com.example.GridMergeImpl"))
          .contains(
              "CodecPageMappingImpl.<Page<Integer>, PageDto<String>>of("
                  + "CodecPageMappingImpl.<Integer, String>of(results()).asValidatedPrism())"
                  + ".asValidatedPrism()::parse");
    }

    @Test
    @DisplayName("the composition's witness names each side's elements as its record declares them")
    void witnessKeepsTheElementsNullness() {
      Compilation compilation =
          compileStrict(
              feeds(
                  ELEMENT_MAPPED
                      + ITEMS
                      + basketMerge(
                          "PageDto<@org.jspecify.annotations.Nullable ItemDto>",
                          "Page<@org.jspecify.annotations.Nullable Item>",
                          "")));
      assertThat(compilation).succeededWithoutWarnings();
      Assertions.assertThat(generatedSource(compilation, "com.example.BasketMergeImpl"))
          .contains("CodecPageMappingImpl.<@Nullable Item, @Nullable ItemDto>of(");
    }

    private static final String DUO =
        """
        record Duo<A, B>(A first, B second) {}

        record DuoDto<A, B>(A first, B second) {}

        @GenerateMapping
        interface DuoMapping<A, AD, B, BD> extends MappingSpec<Duo<A, B>, DuoDto<AD, BD>> {
          ValidatedPrism<AD, A> first();

          ValidatedPrism<BD, B> second();
        }
        """;

    @Test
    @DisplayName("each leaf of a spec with several takes its prism from the registry")
    void severalLeavesCompose() {
      Compilation compilation =
          compileStrict(
              feeds(
                  ELEMENT_MAPPED
                      + ITEMS
                      + DUO
                      + basketMerge(
                          "DuoDto<PageDto<ItemDto>, ItemDto>", "Duo<Page<Item>, Item>", "")));
      assertThat(compilation).succeededWithoutWarnings();
      Assertions.assertThat(generatedSource(compilation, "com.example.BasketMergeImpl"))
          .contains(
              "DuoMappingImpl.<Page<Item>, PageDto<ItemDto>, Item, ItemDto>of("
                  + "CodecPageMappingImpl.<Item, ItemDto>of("
                  + "ItemMappingImpl.INSTANCE.asValidatedPrism()).asValidatedPrism(),"
                  + " ItemMappingImpl.INSTANCE.asValidatedPrism()).asValidatedPrism()::parse");
    }

    @Test
    @DisplayName("an unmapped pair among several leaves is offered the leaf that builds the whole")
    void severalLeavesAreOfferedTheWholeLeaf() {
      String leaf =
          "default ValidatedPrism<com.example.DuoDto<com.example.ItemDto, java.lang.String>,"
              + " com.example.Duo<com.example.Item, java.lang.Integer>> results()";
      String source = "DuoDto<ItemDto, String>";
      String target = "Duo<Item, Integer>";
      Compilation refused = compileStrict(feeds(ITEMS + DUO + basketMerge(source, target, "")));
      assertThat(refused).failed();
      assertThat(refused)
          .hadErrorContaining(
              "the element pair (java.lang.Integer, java.lang.String) for its leaf 'second' has no"
                  + " mapping.");
      assertThat(refused)
          .hadErrorContaining(
              "Add '"
                  + leaf
                  + "' to the spec (source first, target second), returning"
                  + " 'com.example.DuoMappingImpl.<com.example.Item, com.example.ItemDto,"
                  + " java.lang.Integer, java.lang.String>of(...).asValidatedPrism()' with one"
                  + " ValidatedPrism per leaf, in the order 'first', 'second'.");

      Compilation followed =
          compileStrict(
              feeds(
                  ITEMS
                      + DUO
                      + basketMerge(
                          source,
                          target,
                          leaf
                              + """
                               {
                                return com.example.DuoMappingImpl.<com.example.Item,
                                        com.example.ItemDto, java.lang.Integer, java.lang.String>of(
                                        ItemMappingImpl.INSTANCE.asValidatedPrism(),
                                        StandardCodecs.intFromString())
                                    .asValidatedPrism();
                              }
                              """)));
      assertThat(followed).succeededWithoutWarnings();
    }

    @Test
    @DisplayName("an element pair two specs map is ambiguous, settled by a leaf over that pair")
    void ambiguousElementPair() {
      String duplicate =
          """
          @GenerateMapping
          interface OtherItemMapping extends MappingSpec<Item, ItemDto> {}
          """;
      String leaf = "default ValidatedPrism<com.example.ItemDto, com.example.Item> results()";
      Compilation refused =
          compileStrict(
              feeds(
                  ELEMENT_MAPPED
                      + ITEMS
                      + duplicate
                      + basketMerge("PageDto<ItemDto>", "Page<Item>", "")));
      assertThat(refused).failed();
      assertThat(refused)
          .hadErrorContaining(
              "target component 'results' matches more than one mapping spec: [ItemMapping,"
                  + " OtherItemMapping]. A nested fill resolves to the single spec mapping"
                  + " (com.example.Item, com.example.ItemDto);");
      assertThat(refused)
          .hadErrorContaining(
              "Add '"
                  + leaf
                  + "' to the spec (source first, target second), delegating to the spec you want,"
                  + " or remove the duplicate spec.");

      Compilation followed =
          compileStrict(
              feeds(
                  ELEMENT_MAPPED
                      + ITEMS
                      + duplicate
                      + basketMerge(
                          "PageDto<ItemDto>",
                          "Page<Item>",
                          leaf + " { return OtherItemMappingImpl.INSTANCE.asValidatedPrism(); }")));
      assertThat(followed).succeededWithoutWarnings();
    }

    @Test
    @DisplayName("a parse-only element spec is named as no of(...) argument, though a merge parses")
    void parseOnlyElementSpecIsNamed() {
      Compilation compilation =
          compileStrict(
              feeds(
                  ELEMENT_MAPPED
                      + PARSED_ITEM
                      + basketMerge("PageDto<ItemBean>", "Page<Item>", "")));
      assertThat(compilation).failed();
      assertThat(compilation)
          .hadErrorContaining(
              "'ItemBeanMapping' maps this pair but is parse-only (no build), so it cannot be an"
                  + " of(...) argument of an element-mapped spec, which takes a whole"
                  + " ValidatedPrism. Add 'default ValidatedPrism<com.example.ItemBean,"
                  + " com.example.Item> results()' to the spec (source first, target second).");
    }

    /** A type that names {@code leaf} twice for each level of {@code Duo} around it. */
    private static String duos(int levels, String leaf) {
      return Stream.iterate(leaf, wrapped -> "Duo<" + wrapped + ", " + wrapped + ">")
          .skip(levels)
          .findFirst()
          .orElseThrow();
    }

    static Stream<Named<String>> wrappers() {
      return Stream.of(
          named("one wrapper", "Box<%s>"),
          named("wrappers eight levels deep", "Box<".repeat(8) + "%s" + ">".repeat(8)),
          named("an inner class of a wrapper", "Outer<%s>.Inner"),
          named("wrappers that name the variable 32 times", duos(5, "%1$s")));
    }

    @ParameterizedTest
    @MethodSource("wrappers")
    @DisplayName("a spec whose leaf comes back to it ever larger is refused, not composed for ever")
    void growingRecursionIsRefused(String wrapped) {
      String specs =
          """
          record Box<T>(T value) {}

          class Outer<T> {
            class Inner {}
          }

          record Duo<A, B>(A left, B right) {}

          record Nest<T>(Nest<%1$s> next) {}

          record NestDto<T>(NestDto<%1$s> next) {}

          @GenerateMapping
          interface NestMapping<T, TDto> extends MappingSpec<Nest<T>, NestDto<TDto>> {
            ValidatedPrism<NestDto<%2$s>, Nest<%1$s>> next();
          }
          """
              .formatted(wrapped.formatted("T"), wrapped.formatted("TDto"));
      String leaf =
          "default ValidatedPrism<com.example.NestDto<java.lang.String>,"
              + " com.example.Nest<int[]>> results()";
      Compilation refused =
          compileStrict(feeds(specs + basketMerge("NestDto<String>", "Nest<int[]>", "")));
      assertThat(refused).failed();
      assertThat(refused)
          .hadErrorContaining(
              "target component 'results' nests the element-mapped 'NestMapping', which maps"
                  + " itself: resolving its leaf for the pair (com.example.Nest<int[]>,"
                  + " com.example.NestDto<java.lang.String>) comes back to it with a larger pair"
                  + " every time.");
      assertThat(refused)
          .hadErrorContaining(
              "Add '"
                  + leaf
                  + "' to the spec (source first, target second), which breaks the cycle");

      Compilation followed =
          compileStrict(
              feeds(
                  specs
                      + basketMerge(
                          "NestDto<String>",
                          "Nest<int[]>",
                          leaf + " { throw new UnsupportedOperationException(); }")));
      assertThat(followed).succeededWithoutWarnings();
    }

    @Test
    @DisplayName("a pair of over a hundred types is composed where it is the spec's first")
    void widePairIsComposed() {
      String wide = duos(6, "String");
      Compilation compilation =
          compileStrict(
              feeds(
                  ELEMENT_MAPPED
                      + "record Duo<A, B>(A left, B right) {}\n"
                      + basketMerge(
                          "PageDto<String>",
                          "Page<" + wide + ">",
                          "default ValidatedPrism<String, "
                              + wide
                              + "> results() { throw new UnsupportedOperationException(); }")));
      assertThat(compilation).succeededWithoutWarnings();
    }

    @Test
    @DisplayName("a finite nest that comes back larger only once, after six of one size, compiles")
    void growingOnceIsComposed() {
      String layers =
          IntStream.rangeClosed(1, 6)
              .mapToObj(
                  i -> {
                    String inner =
                        i < 6
                            ? "Page%1$s<Layer" + (i + 1) + "%1$s<%2$s>>"
                            : "Page%1$s<Page%1$s<Page%1$s<%2$s>>>";
                    return """
                        record Layer%1$d<T>(%2$s inner) {}

                        record Layer%1$dDto<T>(%3$s inner) {}

                        @GenerateMapping
                        interface Layer%1$dMapping<T, TDto>
                            extends MappingSpec<Layer%1$d<T>, Layer%1$dDto<TDto>> {
                          ValidatedPrism<%4$s, %2$s> inner();
                        }
                        """
                        .formatted(
                            i,
                            inner.formatted("", "T"),
                            inner.formatted("Dto", "T"),
                            inner.formatted("Dto", "TDto"));
                  })
              .collect(Collectors.joining());
      Compilation compilation =
          compileStrict(
              feeds(
                  ELEMENT_MAPPED
                      + ITEMS
                      + layers
                      + basketMerge("PageDto<Layer1Dto<ItemDto>>", "Page<Layer1<Item>>", "")));
      assertThat(compilation).succeededWithoutWarnings();
    }

    @Test
    @DisplayName("a spec that grows beside a leaf taking the pair apart is refused as promptly")
    void growingRecursionThatFansOutIsRefused() {
      String specs =
          """
          record Node<T>(T left, T right) {}

          record NodeDto<T>(T left, T right) {}

          @GenerateMapping
          interface NodeMapping<T, TDto> extends MappingSpec<Node<T>, NodeDto<TDto>> {
            ValidatedPrism<TDto, T> left();

            ValidatedPrism<TDto, T> right();
          }

          record Perfect<T>(T value, Perfect<Node<T>> next) {}

          record PerfectDto<T>(T value, PerfectDto<NodeDto<T>> next) {}

          @GenerateMapping
          interface PerfectMapping<T, TDto> extends MappingSpec<Perfect<T>, PerfectDto<TDto>> {
            ValidatedPrism<TDto, T> value();

            ValidatedPrism<PerfectDto<NodeDto<TDto>>, Perfect<Node<T>>> next();
          }
          """;
      Compilation compilation =
          compileStrict(
              feeds(ITEMS + specs + basketMerge("PerfectDto<ItemDto>", "Perfect<Item>", "")));
      assertThat(compilation).failed();
      assertThat(compilation)
          .hadErrorContaining(
              "target component 'results' nests the element-mapped 'PerfectMapping', which maps"
                  + " itself: resolving its leaf for the pair (com.example.Perfect<com.example.Item>,"
                  + " com.example.PerfectDto<com.example.ItemDto>) comes back to it with a larger"
                  + " pair every time.");
    }

    @Test
    @DisplayName("two element pairs that want a leaf each are offered one over them both")
    void oneLeafForTwoElementPairs() {
      String specs = ELEMENT_MAPPED + DUO;
      String source = "DuoDto<PageDto<String>, PageDto<String>>";
      String target = "Duo<Page<Integer>, Page<Long>>";
      Compilation refused = compileStrict(feeds(specs + basketMerge(source, target, "")));
      assertThat(refused).failed();
      String elementLeaf = "default ValidatedPrism<java.lang.String, java.lang.Integer> results()";
      assertThat(refused).hadErrorContaining("Add '" + elementLeaf + "' to the spec");

      // one leaf cannot supply the longs' pair too, so the next is over the whole of both
      Compilation followed =
          compileStrict(
              feeds(
                  specs
                      + basketMerge(
                          source,
                          target,
                          elementLeaf + " { return StandardCodecs.intFromString(); }")));
      assertThat(followed).failed();
      String wholeLeaf =
          "default ValidatedPrism<com.example.DuoDto<com.example.PageDto<java.lang.String>,"
              + " com.example.PageDto<java.lang.String>>,"
              + " com.example.Duo<com.example.Page<java.lang.Integer>,"
              + " com.example.Page<java.lang.Long>>> results()";
      assertThat(followed)
          .hadErrorContaining(
              "Replace 'results()' with '"
                  + wholeLeaf
                  + "' (source first, target second), returning 'com.example.DuoMappingImpl.<");

      Compilation followedAgain =
          compileStrict(
              feeds(
                  specs
                      + basketMerge(
                          source,
                          target,
                          wholeLeaf + " { throw new UnsupportedOperationException(); }")));
      assertThat(followedAgain).succeededWithoutWarnings();
    }

    @Test
    @DisplayName("a composed fill can fail, so a plain return is refused")
    void composedFillDemandsValidatedReturn() {
      Compilation compilation =
          compileStrict(
              feeds(
                  ELEMENT_MAPPED
                      + ITEMS
                      + """
                      record ItemFeed(PageDto<ItemDto> results) {}

                      record Basket(String id, Page<Item> results) {}

                      @GenerateMerge
                      interface BasketMerge {
                        Basket merge(Meta meta, ItemFeed feed);
                      }
                      """));
      assertThat(compilation).failed();
      assertThat(compilation)
          .hadErrorContaining("'merge' uses fallible fills but declares a plain 'Basket' return.");
    }

    @Test
    @DisplayName("a leaf over the whole pair wins over the composition")
    void wholePairLeafWins() throws ReflectiveOperationException {
      Compilation compilation =
          compileStrict(
              feeds(
                  ELEMENT_MAPPED
                      + """
                      @GenerateMerge
                      interface TextViewMerge {
                        Validated<NonEmptyList<FieldError>, View> merge(Meta meta, TextFeed feed);

                        %s {
                          return com.example.CodecPageMappingImpl.<java.lang.Integer,
                                  java.lang.String>of(StandardCodecs.intFromString())
                              .asValidatedPrism();
                        }
                      }

                      final class Probe {
                        static Object merged() {
                          return TextViewMergeImpl.INSTANCE.merge(
                              new Meta("m1"), new TextFeed(new PageDto<>(List.of("4", "x"), 2)));
                        }
                      }
                      """
                          .formatted(WHOLE_LEAF)));
      assertThat(compilation).succeededWithoutWarnings();
      assertThatValidated(probe(new RuntimeCompilationHelper.CompiledResult(compilation), "merged"))
          .hasFieldErrors("results.items.1: not a 32-bit integer (expected e.g. 42)");
    }
  }

  @Nested
  @DisplayName("What/why/fix diagnostics")
  class Diagnostics {

    /**
     * A 17-component fallible target: 16 identity components plus a leaf, exactly one leg past one
     * fields() ladder. Shared by both chunked-merge tests so they cross the ladder boundary
     * together — a width change here would silently stop either from exercising the chunked path.
     */
    private static final JavaFileObject WIDE = wideFixture();

    private static JavaFileObject wideFixture() {
      String comps =
          IntStream.rangeClosed(1, 16)
              .mapToObj(i -> "String f" + i)
              .collect(Collectors.joining(", "));
      return JavaFileObjects.forSourceString(
          "com.example.Wide",
          "package com.example;\n"
              + "public final class Wide {\n"
              + "  public record Source("
              + comps
              + ", String raw) {}\n"
              + "  public record Extra(String tail) {}\n"
              + "  public record Target("
              + comps
              + ", Records.EmailAddress raw) {}\n"
              + "}\n");
    }

    @Test
    @DisplayName("a same-typed component still routes through an explicit validating leaf")
    void sameTypeLeafWinsOverIdentity() {
      Compilation compilation =
          compile(
              RECORDS,
              spec(
                  "NormalisingAssembly",
                  """
                  public interface NormalisingAssembly {
                    Validated<NonEmptyList<FieldError>, Records.Dashboard> assemble(
                        Records.User user, Records.Account account, Records.Settings settings);

                    default ValidatedPrism<String, String> name() {
                      return ValidatedPrism.of(
                          raw ->
                              raw.isBlank()
                                  ? Validated.invalidNel(FieldError.of("blank name"))
                                  : Validated.validNel(raw.strip()),
                          v -> v);
                    }
                  }
                  """));
      assertThat(compilation).succeeded();
      String generated = generatedSource(compilation, "com.example.NormalisingAssemblyImpl");
      Assertions.assertThat(generated)
          .contains(".field(\"name\", hkj$ifPresent(user.name(), name()::parse))")
          .contains(".field(\"iban\", hkj$ifPresent(account.iban(), Validated::validNel))");
    }

    @Test
    @DisplayName("a merge spec extending another interface is rejected")
    void specInheritanceRejected() {
      JavaFileObject base =
          JavaFileObjects.forSourceString(
              "com.example.BaseLeaves",
              """
              package com.example;

              public interface BaseLeaves {}
              """);
      Compilation compilation =
          compile(
              RECORDS,
              base,
              spec(
                  "InheritingAssembly",
                  """
                  public interface InheritingAssembly extends BaseLeaves {
                    Records.Dashboard assemble(
                        Records.User user, Records.Account account, Records.Settings settings);
                  }
                  """));
      assertThat(compilation).failed();
      assertThat(compilation).hadErrorContaining("'InheritingAssembly' extends other interfaces");
      assertThat(compilation)
          .hadErrorContaining("Declare the merge method and every leaf directly on the spec");
    }

    @Test
    @DisplayName("a generic merge method is rejected")
    void genericMergeMethodRejected() {
      Compilation compilation =
          compile(
              RECORDS,
              spec(
                  "GenericMethodAssembly",
                  """
                  public interface GenericMethodAssembly {
                    <T> Records.Dashboard assemble(
                        Records.User user, Records.Account account, Records.Settings settings);
                  }
                  """));
      assertThat(compilation).failed();
      assertThat(compilation)
          .hadErrorContaining("merge method 'assemble' declares type parameters");
    }

    @Test
    @DisplayName("a generic source record is rejected")
    void genericSourceRejected() {
      JavaFileObject generic =
          JavaFileObjects.forSourceString(
              "com.example.GenSource",
              """
              package com.example;

              public final class GenSource {
                public record Box<T>(String name) {}
              }
              """);
      Compilation compilation =
          compile(
              RECORDS,
              generic,
              spec(
                  "GenericSourceAssembly",
                  """
                  public interface GenericSourceAssembly {
                    Records.Dashboard assemble(GenSource.Box<String> box, Records.Account account);
                  }
                  """));
      assertThat(compilation).failed();
      // an instantiation is refused too, so the fix asks for no type parameters at all
      assertThat(compilation)
          .hadErrorContaining(
              "'Box' is generic, which this merge does not support. The generated Impl names the"
                  + " merge interface and reads each record's components as declared, so a type"
                  + " parameter would reach it as an undeclared type variable, even under a"
                  + " concrete instantiation. Declare the merge interface and the records it"
                  + " merges without type parameters.");
    }

    @Test
    @DisplayName("a parameterised near-miss leaf is named, with the parameter problem")
    void parameterisedNearMissNamed() {
      Compilation compilation =
          compile(
              RECORDS,
              spec(
                  "ParamOnlyLeafAssembly",
                  """
                  public interface ParamOnlyLeafAssembly {
                    Records.TypedDashboard assemble(Records.User user, Records.Account account);

                    default ValidatedPrism<String, Records.EmailAddress> email(int variant) {
                      return null;
                    }
                  }
                  """));
      assertThat(compilation).failed();
      assertThat(compilation).hadErrorContaining("A default method 'email()' exists but returns");
      assertThat(compilation).hadErrorContaining("declares parameters");
      assertThat(compilation).hadErrorContaining("source first, target second");
    }

    @Test
    @DisplayName("a static same-named method is not a near-miss leaf")
    void staticSameNamedMethodIsNotANearMiss() {
      Compilation compilation =
          compile(
              RECORDS,
              spec(
                  "StaticOnlyLeafAssembly",
                  """
                  public interface StaticOnlyLeafAssembly {
                    Records.TypedDashboard assemble(Records.User user, Records.Account account);

                    static ValidatedPrism<String, Records.EmailAddress> email(String seed) {
                      return null;
                    }
                  }
                  """));
      assertThat(compilation).failed();
      assertThat(compilation)
          .hadErrorContaining("target component 'TypedDashboard.email' has no usable fill");
    }

    @Test
    @DisplayName("boxed-vs-primitive components get an achievable fix, not uncompilable code")
    void boxedPrimitiveFixIsAchievable() {
      JavaFileObject boxed =
          JavaFileObjects.forSourceString(
              "com.example.Boxed",
              """
              package com.example;

              public final class Boxed {
                public record Source(Integer balance, String name) {}

                public record Other(String iban) {}

                public record Target(int balance, String name, String iban) {}
              }
              """);
      Compilation compilation =
          compile(
              RECORDS,
              boxed,
              spec(
                  "BoxedAssembly",
                  """
                  public interface BoxedAssembly {
                    Boxed.Target assemble(Boxed.Source source, Boxed.Other other);
                  }
                  """));
      assertThat(compilation).failed();
      assertThat(compilation)
          .hadErrorContaining("target component 'Target.balance' has no usable fill");
      assertThat(compilation)
          .hadErrorContaining(
              "Declare 'Source.balance' and 'Target.balance' both int, or both java.lang.Integer,"
                  + " so that they copy.");

      JavaFileObject primitiveSource =
          JavaFileObjects.forSourceString(
              "com.example.PrimBoxed",
              """
              package com.example;

              public final class PrimBoxed {
                public record Source(int balance, String name) {}

                public record Other(String iban) {}

                public record Target(Integer balance, String name, String iban) {}
              }
              """);
      Compilation reversed =
          compile(
              RECORDS,
              primitiveSource,
              spec(
                  "PrimBoxedAssembly",
                  """
                  public interface PrimBoxedAssembly {
                    PrimBoxed.Target assemble(PrimBoxed.Source source, PrimBoxed.Other other);
                  }
                  """));
      assertThat(reversed).failed();
      assertThat(reversed)
          .hadErrorContaining(
              "Declare 'Source.balance' and 'Target.balance' both int, or both java.lang.Integer,"
                  + " so that they copy.");
    }

    @Test
    @DisplayName(
        "a primitive pair of different types is offered the wrappers and a leaf over them, and a"
            + " non-record pair no spec")
    void primitiveAndNonRecordFixesCanBeFollowed() {
      JavaFileObject shapes =
          JavaFileObjects.forSourceString(
              "com.example.Shapes",
              """
              package com.example;

              public final class Shapes {
                public record Other(String name) {}

                public record Span(int days) {}

                public record SpanTarget(long days, String name) {}

                public record Credit(Integer credit) {}

                public record CreditTarget(long credit, String name) {}

                public record Ident(String id) {}

                public record IdentTarget(java.util.UUID id, String name) {}

                public record Count(int count) {}

                public record CountTarget(Long count, String name) {}
              }
              """);
      Compilation compilation =
          compile(
              RECORDS,
              shapes,
              spec(
                  "SpanAssembly",
                  """
                  public interface SpanAssembly {
                    Validated<NonEmptyList<FieldError>, Shapes.SpanTarget> assemble(
                        Shapes.Span span, Shapes.Other other);
                  }
                  """),
              spec(
                  "NearSpanAssembly",
                  """
                  public interface NearSpanAssembly {
                    Validated<NonEmptyList<FieldError>, Shapes.SpanTarget> assemble(
                        Shapes.Span span, Shapes.Other other);

                    default ValidatedPrism<String, String> days() {
                      return ValidatedPrism.of(Validated::validNel, s -> s);
                    }
                  }
                  """),
              spec(
                  "CreditAssembly",
                  """
                  public interface CreditAssembly {
                    Validated<NonEmptyList<FieldError>, Shapes.CreditTarget> assemble(
                        Shapes.Credit credit, Shapes.Other other);

                    default ValidatedPrism<Integer, Long> credit() {
                      return ValidatedPrism.of(i -> Validated.validNel(i.longValue()), Long::intValue);
                    }
                  }
                  """),
              spec(
                  "IdentAssembly",
                  """
                  public interface IdentAssembly {
                    Validated<NonEmptyList<FieldError>, Shapes.IdentTarget> assemble(
                        Shapes.Ident ident, Shapes.Other other);
                  }
                  """),
              spec(
                  "CountAssembly",
                  """
                  public interface CountAssembly {
                    Validated<NonEmptyList<FieldError>, Shapes.CountTarget> assemble(
                        Shapes.Count count, Shapes.Other other);
                  }
                  """));
      assertThat(compilation).failed();
      assertThat(compilation)
          .hadErrorContaining(
              "Align the component types, or declare 'Span.days' as java.lang.Integer and"
                  + " 'SpanTarget.days' as java.lang.Long, and add 'default"
                  + " ValidatedPrism<java.lang.Integer, java.lang.Long> days()' to the spec"
                  + " (source first, target second).");
      // a near miss on a primitive pair is told why no leaf fits, and the leaf it could have
      // replaces it
      assertThat(compilation)
          .hadErrorContaining(
              "exists but returns"
                  + " 'org.higherkindedj.optics.validated.ValidatedPrism<java.lang.String,"
                  + " java.lang.String>'. A ValidatedPrism names reference types only");
      assertThat(compilation)
          .hadErrorContaining(
              "and replace 'days()' with 'default ValidatedPrism<java.lang.Integer,"
                  + " java.lang.Long> days()' (source first, target second).");
      // a leaf already over the wrappers is all the pair needs once they are declared
      assertThat(compilation)
          .hadErrorContaining(
              "Align the component types, or declare 'CreditTarget.credit' as java.lang.Long, which"
                  + " the leaf 'credit()' then converts.");
      // a String against a UUID is no pair a spec can map, so none is offered
      assertThat(compilation)
          .hadErrorContaining(
              "Add 'default ValidatedPrism<java.lang.String, java.util.UUID> id()' to the spec"
                  + " (source first, target second).");
      // only the primitive side changes
      assertThat(compilation)
          .hadErrorContaining(
              "Align the component types, or declare 'Count.count' as java.lang.Integer, and add"
                  + " 'default ValidatedPrism<java.lang.Integer, java.lang.Long> count()' to the spec"
                  + " (source first, target second).");
      Assertions.assertThat(compilation.errors()).hasSize(5);
    }

    @Test
    @DisplayName("a component carried by two or more sources is ambiguous, naming every source")
    void ambiguousComponentRejected() {
      JavaFileObject clashing =
          JavaFileObjects.forSourceString(
              "com.example.Clash",
              """
              package com.example;

              public final class Clash {
                public record A(String name) {}

                public record B(String name) {}

                public record C(String name) {}

                public record Target(String name, String other) {}
              }
              """);
      Compilation compilation =
          compile(
              clashing,
              spec(
                  "ClashAssembly",
                  """
                  public interface ClashAssembly {
                    Clash.Target assemble(Clash.A a, Clash.B b);
                  }
                  """),
              spec(
                  "TripleAssembly",
                  """
                  public interface TripleAssembly {
                    Clash.Target assemble(Clash.A a, Clash.B b, Clash.C c);
                  }
                  """));
      assertThat(compilation).failed();
      assertThat(compilation)
          .hadErrorContaining("target component 'name' is ambiguous: ['a', 'b'] both carry it.");
      assertThat(compilation)
          .hadErrorContaining(
              "target component 'name' is ambiguous: ['a', 'b', 'c'] all carry it.");
      assertThat(compilation)
          .hadErrorContaining(
              "Rename the component on all but one source (choosing a source is not supported"
                  + " yet).");
    }

    @Test
    @DisplayName("an unfilled target component is rejected")
    void unfilledComponentRejected() {
      Compilation compilation =
          compile(
              RECORDS,
              spec(
                  "GapAssembly",
                  """
                  public interface GapAssembly {
                    Records.Dashboard assemble(Records.User user, Records.Account account);
                  }
                  """));
      assertThat(compilation).failed();
      assertThat(compilation)
          .hadErrorContaining("target component 'Dashboard.darkMode' is not filled by any source");
    }

    @Test
    @DisplayName("fewer than two sources points at @GenerateMapping")
    void singleSourceRejected() {
      Compilation compilation =
          compile(
              RECORDS,
              spec(
                  "OneSourceAssembly",
                  """
                  public interface OneSourceAssembly {
                    Records.Dashboard assemble(Records.User user);
                  }
                  """));
      assertThat(compilation).failed();
      assertThat(compilation).hadErrorContaining("declares fewer than two sources");
      assertThat(compilation).hadErrorContaining("use @GenerateMapping for a single source");
    }

    @Test
    @DisplayName("the return type follows the fills: a fallible leaf demands a Validated return")
    void fallibleWithPlainReturnRejected() {
      Compilation compilation =
          compile(
              RECORDS,
              spec(
                  "LyingAssembly",
                  """
                  public interface LyingAssembly {
                    Records.TypedDashboard assemble(Records.User user, Records.Account account);

                    default ValidatedPrism<String, Records.EmailAddress> email() {
                      return ValidatedPrism.of(
                          raw -> Validated.validNel(new Records.EmailAddress(raw)),
                          Records.EmailAddress::value);
                    }
                  }
                  """));
      assertThat(compilation).failed();
      assertThat(compilation)
          .hadErrorContaining("uses fallible fills but declares a plain 'TypedDashboard' return");
      assertThat(compilation)
          .hadErrorContaining(
              "A fill through a leaf or a nested spec can fail, and a plain return type has no"
                  + " way to report the failure.");
    }

    @Test
    @DisplayName(
        "the return type follows the fills: an identity-only merge must not claim Validated")
    void losslessWithValidatedReturnRejected() {
      Compilation compilation =
          compile(
              RECORDS,
              spec(
                  "OverclaimAssembly",
                  """
                  public interface OverclaimAssembly {
                    Validated<NonEmptyList<FieldError>, Records.Dashboard> assemble(
                        Records.User user, Records.Account account, Records.Settings settings);
                  }
                  """));
      assertThat(compilation).failed();
      assertThat(compilation)
          .hadErrorContaining("declares a Validated return but every fill is an identity copy");
      assertThat(compilation)
          .hadErrorContaining(
              "A merge that cannot fail returns the plain target type, so its callers never"
                  + " handle an error that cannot happen.");
    }

    @Test
    @DisplayName("a Validated return with the wrong error channel is rejected")
    void wrongErrorChannelRejected() {
      Compilation compilation =
          compile(
              RECORDS,
              spec(
                  "WrongChannelAssembly",
                  """
                  public interface WrongChannelAssembly {
                    Validated<String, Records.Dashboard> assemble(
                        Records.User user, Records.Account account, Records.Settings settings);
                  }
                  """));
      assertThat(compilation).failed();
      assertThat(compilation).hadErrorContaining("wrong error channel");
      assertThat(compilation)
          .hadErrorContaining("Declare 'Validated<NonEmptyList<FieldError>, Target>'");
    }

    @Test
    @DisplayName("two abstract methods are rejected")
    void twoAbstractMethodsRejected() {
      Compilation compilation =
          compile(
              RECORDS,
              spec(
                  "TwoMethodsAssembly",
                  """
                  public interface TwoMethodsAssembly {
                    Records.Dashboard assemble(Records.User user, Records.Account account);

                    Records.Dashboard other(Records.User user, Records.Settings settings);
                  }
                  """));
      assertThat(compilation).failed();
      assertThat(compilation)
          .hadErrorContaining("declares 2 abstract methods; a merge spec declares exactly one");
    }

    @Test
    @DisplayName("non-record sources and targets are rejected")
    void nonRecordShapesRejected() {
      Compilation sourceCase =
          compile(
              RECORDS,
              spec(
                  "BadSourceAssembly",
                  """
                  public interface BadSourceAssembly {
                    Records.Dashboard assemble(String user, Records.Account account);
                  }
                  """));
      assertThat(sourceCase).failed();
      assertThat(sourceCase).hadErrorContaining("source parameter 'user' is not a record");

      Compilation targetCase =
          compile(
              RECORDS,
              spec(
                  "BadTargetAssembly",
                  """
                  public interface BadTargetAssembly {
                    String assemble(Records.User user, Records.Account account);
                  }
                  """));
      assertThat(targetCase).failed();
      assertThat(targetCase).hadErrorContaining("merge target 'java.lang.String' is not a record");
    }

    @Test
    @DisplayName("a component whose types differ with no leaf names the expected signature")
    void missingLeafNamesSignature() {
      Compilation compilation =
          compile(
              RECORDS,
              spec(
                  "NoLeafAssembly",
                  """
                  public interface NoLeafAssembly {
                    Records.TypedDashboard assemble(Records.User user, Records.Account account);
                  }
                  """));
      assertThat(compilation).failed();
      assertThat(compilation)
          .hadErrorContaining("target component 'TypedDashboard.email' has no usable fill");
      assertThat(compilation)
          .hadErrorContaining(
              "Add 'default ValidatedPrism<java.lang.String, com.example.Records.EmailAddress>"
                  + " email()'");
    }

    @Test
    @DisplayName("a 17-component fallible target merges through chunked fields() ladders")
    void fallibleArityBeyondLadderCompilesChunked() {
      Compilation compilation =
          compile(
              RECORDS,
              WIDE,
              spec(
                  "WideAssembly",
                  """
                  public interface WideAssembly {
                    Validated<NonEmptyList<FieldError>, Wide.Target> assemble(
                        Wide.Source source, Wide.Extra extra);

                    default ValidatedPrism<String, Records.EmailAddress> raw() {
                      return ValidatedPrism.of(
                          v -> Validated.validNel(new Records.EmailAddress(v)),
                          Records.EmailAddress::value);
                    }
                  }
                  """));
      // The chunked combine is the shared ChunkedAssembly emitter, pinned by the mapping tiers'
      // wide goldens and law-checked at runtime by WideMappingLawsTest in hkj-examples; this
      // test pins the merge-specific legs and shape.
      assertThat(compilation).succeeded();
      Assertions.assertThat(generatedSource(compilation, "com.example.WideAssemblyImpl"))
          .contains("Tuple16::new")
          .contains(".apply(v -> v)")
          .contains("NonEmptyList.semigroup()")
          .contains(".field(\"raw\"");
    }

    @Test
    @DisplayName(
        "chunk locals and lambda parameters take underscore suffixes when the merge method's own"
            + " parameter names collide")
    void chunkedIdentifiersDodgeParameterNames() {
      Compilation compilation =
          compile(
              RECORDS,
              WIDE,
              spec(
                  "CollidingAssembly",
                  """
                  public interface CollidingAssembly {
                    Validated<NonEmptyList<FieldError>, Wide.Target> assemble(
                        Wide.Source c1, Wide.Extra v);

                    default ValidatedPrism<String, Records.EmailAddress> raw() {
                      return ValidatedPrism.of(
                          v -> Validated.validNel(new Records.EmailAddress(v)),
                          Records.EmailAddress::value);
                    }
                  }
                  """));
      assertThat(compilation).succeeded();
      Assertions.assertThat(generatedSource(compilation, "com.example.CollidingAssemblyImpl"))
          .contains("var c1_ = ")
          .contains(".apply(v_ -> v_)")
          .contains("c1_.map(t1 -> t2 ->");
    }

    @org.junit.jupiter.params.ParameterizedTest(name = "{0}")
    @org.junit.jupiter.params.provider.CsvSource(
        delimiter = '|',
        value = {
          "RawValidated|Validated|wrong error channel",
          "WildcardChannel|Validated<?, Records.Dashboard>|wrong error channel",
          "RawNel|Validated<NonEmptyList, Records.Dashboard>|wrong error channel",
          "WildcardNel|Validated<NonEmptyList<?>, Records.Dashboard>|wrong error channel",
          "StringNel|Validated<NonEmptyList<String>, Records.Dashboard>|wrong error channel",
          "NonRecordInside|Validated<NonEmptyList<FieldError>, String>|merge target"
              + " 'java.lang.String' is not a record",
        })
    @DisplayName("malformed Validated returns are each rejected")
    void malformedValidatedReturnsRejected(String name, String returnType, String expected) {
      Compilation compilation =
          compile(
              RECORDS,
              spec(
                  name + "Assembly",
                  "@SuppressWarnings(\"rawtypes\")\n"
                      + "public interface "
                      + name
                      + "Assembly {\n  "
                      + returnType
                      + " assemble(Records.User user, Records.Account account,"
                      + " Records.Settings settings);\n}\n"));
      assertThat(compilation).failed();
      assertThat(compilation).hadErrorContaining(expected);
    }

    @Test
    @DisplayName("primitive returns and generic targets are rejected")
    void primitiveReturnAndGenericTargetRejected() {
      Compilation primitive =
          compile(
              RECORDS,
              spec(
                  "PrimitiveAssembly",
                  """
                  public interface PrimitiveAssembly {
                    int assemble(Records.User user, Records.Account account);
                  }
                  """));
      assertThat(primitive).failed();
      assertThat(primitive).hadErrorContaining("merge target 'int' is not a record");

      JavaFileObject generic =
          JavaFileObjects.forSourceString(
              "com.example.Gen",
              """
              package com.example;

              public final class Gen {
                public record Box<T>(String name) {}
              }
              """);
      Compilation genericTarget =
          compile(
              RECORDS,
              generic,
              spec(
                  "GenericTargetAssembly",
                  """
                  @SuppressWarnings("rawtypes")
                  public interface GenericTargetAssembly {
                    Gen.Box assemble(Records.User user, Records.Account account);
                  }
                  """));
      assertThat(genericTarget).failed();
      assertThat(genericTarget).hadErrorContaining("'Box' is generic");
    }

    @Test
    @DisplayName("decoy leaf shapes are skipped, and the fill error names the real signature")
    void decoyLeafShapesSkipped() {
      Compilation overloads =
          compile(
              RECORDS,
              spec(
                  "DecoyAssembly",
                  """
                  public interface DecoyAssembly {
                    Records.TypedDashboard assemble(Records.User user, Records.Account account);

                    default ValidatedPrism<String, String> email() {
                      return ValidatedPrism.of(Validated::validNel, v -> v);
                    }

                    default ValidatedPrism<String, Records.EmailAddress> email(int variant) {
                      return null;
                    }

                    static ValidatedPrism<String, Records.EmailAddress> email(String seed) {
                      return null;
                    }
                  }
                  """));
      assertThat(overloads).failed();
      assertThat(overloads)
          .hadErrorContaining("target component 'TypedDashboard.email' has no usable fill");

      Compilation primitiveReturn =
          compile(
              RECORDS,
              spec(
                  "PrimitiveLeafAssembly",
                  """
                  public interface PrimitiveLeafAssembly {
                    Records.TypedDashboard assemble(Records.User user, Records.Account account);

                    default int email() {
                      return 42;
                    }
                  }
                  """));
      assertThat(primitiveReturn).failed();
      assertThat(primitiveReturn).hadErrorContaining("has no usable fill");

      Compilation rawPrism =
          compile(
              RECORDS,
              spec(
                  "RawLeafAssembly",
                  """
                  @SuppressWarnings("rawtypes")
                  public interface RawLeafAssembly {
                    Records.TypedDashboard assemble(Records.User user, Records.Account account);

                    default ValidatedPrism email() {
                      return null;
                    }
                  }
                  """));
      assertThat(rawPrism).failed();
      assertThat(rawPrism).hadErrorContaining("has no usable fill");

      Compilation nonPrismReturn =
          compile(
              RECORDS,
              spec(
                  "StringLeafAssembly",
                  """
                  public interface StringLeafAssembly {
                    Records.TypedDashboard assemble(Records.User user, Records.Account account);

                    default String email() {
                      return "not a prism";
                    }
                  }
                  """));
      assertThat(nonPrismReturn).failed();
      assertThat(nonPrismReturn).hadErrorContaining("has no usable fill");

      Compilation wrongSourceArg =
          compile(
              RECORDS,
              spec(
                  "WrongSourceLeafAssembly",
                  """
                  public interface WrongSourceLeafAssembly {
                    Records.TypedDashboard assemble(Records.User user, Records.Account account);

                    default ValidatedPrism<Integer, Records.EmailAddress> email() {
                      return null;
                    }
                  }
                  """));
      assertThat(wrongSourceArg).failed();
      assertThat(wrongSourceArg).hadErrorContaining("has no usable fill");
    }

    @Test
    @DisplayName("primitive source parameters are rejected")
    void primitiveSourceRejected() {
      Compilation compilation =
          compile(
              RECORDS,
              spec(
                  "PrimitiveSourceAssembly",
                  """
                  public interface PrimitiveSourceAssembly {
                    Records.Dashboard assemble(int user, Records.Account account);
                  }
                  """));
      assertThat(compilation).failed();
      assertThat(compilation).hadErrorContaining("source parameter 'user' is not a record");
    }

    @Test
    @DisplayName("two specs colliding on one generated Impl name get a rename fix")
    void filerCollisionNamed() {
      JavaFileObject nested =
          JavaFileObjects.forSourceString(
              "com.example.Outer",
              """
              package com.example;

              import org.higherkindedj.optics.annotations.GenerateMerge;

              public final class Outer {
                public record D(String a) {}

                public record E(String b) {}

                public record T(String a, String b) {}

                @GenerateMerge
                public interface InnerAssembly {
                  T assemble(D d, E e);
                }
              }
              """);
      JavaFileObject topLevel =
          JavaFileObjects.forSourceString(
              "com.example.OuterInnerAssembly",
              """
              package com.example;

              import org.higherkindedj.optics.annotations.GenerateMerge;

              @GenerateMerge
              public interface OuterInnerAssembly {
                Outer.T assemble(Outer.D d, Outer.E e);
              }
              """);
      Compilation compilation = compile(nested, topLevel);
      assertThat(compilation).failed();
      assertThat(compilation)
          .hadErrorContaining(
              "a generated class of that name already exists. Nested specs join their enclosing"
                  + " simple names");
      assertThat(compilation).hadErrorContaining("whose Impl takes its name.");
    }

    @Test
    @DisplayName("a non-collision IOException reports the what/why/fix write failure")
    void ioExceptionReportsWriteFailure() {
      java.util.List<String> messages = new java.util.ArrayList<>();
      var messager =
          (javax.annotation.processing.Messager)
              java.lang.reflect.Proxy.newProxyInstance(
                  getClass().getClassLoader(),
                  new Class<?>[] {javax.annotation.processing.Messager.class},
                  (proxy, method, args) -> {
                    if ("printMessage".equals(method.getName())) {
                      messages.add(String.valueOf(args[1]));
                    }
                    return null;
                  });
      var filer =
          (javax.annotation.processing.Filer)
              java.lang.reflect.Proxy.newProxyInstance(
                  getClass().getClassLoader(),
                  new Class<?>[] {javax.annotation.processing.Filer.class},
                  (proxy, method, args) -> {
                    throw new IOException("disk full");
                  });
      var env =
          (javax.annotation.processing.ProcessingEnvironment)
              java.lang.reflect.Proxy.newProxyInstance(
                  getClass().getClassLoader(),
                  new Class<?>[] {javax.annotation.processing.ProcessingEnvironment.class},
                  (proxy, method, args) ->
                      switch (method.getName()) {
                        case "getFiler" -> filer;
                        case "getMessager" -> messager;
                        // An Elements that knows no type, so no class holds the generated name.
                        case "getElementUtils" ->
                            java.lang.reflect.Proxy.newProxyInstance(
                                getClass().getClassLoader(),
                                new Class<?>[] {javax.lang.model.util.Elements.class},
                                (_, _, _) -> null);
                        default -> null;
                      });
      var simpleName =
          (javax.lang.model.element.Name)
              java.lang.reflect.Proxy.newProxyInstance(
                  getClass().getClassLoader(),
                  new Class<?>[] {javax.lang.model.element.Name.class},
                  (proxy, method, args) ->
                      "toString".equals(method.getName()) ? "BrokenAssembly" : null);
      var specElement =
          (javax.lang.model.element.TypeElement)
              java.lang.reflect.Proxy.newProxyInstance(
                  getClass().getClassLoader(),
                  new Class<?>[] {javax.lang.model.element.TypeElement.class},
                  (proxy, method, args) ->
                      "getSimpleName".equals(method.getName()) ? simpleName : null);

      MergeProcessor processor = new MergeProcessor();
      processor.init(env);
      processor.writeFile(
          specElement,
          "com.example",
          com.palantir.javapoet.TypeSpec.classBuilder("Broken").build());

      Assertions.assertThat(messages)
          .singleElement()
          .asString()
          .contains("could not write the generated class 'com.example.Broken'")
          .contains("disk full")
          .contains("Check build-output permissions and free disk space");
    }

    @Test
    @DisplayName("non-interface targets and generic specs are rejected")
    void structuralShapesRejected() {
      JavaFileObject clazz =
          JavaFileObjects.forSourceString(
              "com.example.NotAnInterface",
              """
              package com.example;

              import org.higherkindedj.optics.annotations.GenerateMerge;

              @GenerateMerge
              public class NotAnInterface {}
              """);
      Compilation classCase = compile(RECORDS, clazz);
      assertThat(classCase).failed();
      assertThat(classCase).hadErrorContaining("can only be applied to interfaces");

      Compilation genericCase =
          compile(
              RECORDS,
              spec(
                  "GenericAssembly",
                  """
                  public interface GenericAssembly<T> {
                    Records.Dashboard assemble(Records.User user, Records.Account account);
                  }
                  """));
      assertThat(genericCase).failed();
      assertThat(genericCase).hadErrorContaining("'GenericAssembly' is generic");
    }
  }

  @Nested
  @DisplayName("Located nulls on fallible merges")
  class LocatedNullsOnFallibleMerges {

    @Test
    @DisplayName("identity container fills are scanned: null elements and values locate")
    void identityContainerFillsAreScanned() throws Exception {
      JavaFileObject records =
          JavaFileObjects.forSourceString(
              "com.example.Bags",
              """
              package com.example;

              import java.util.List;
              import java.util.Map;

              public final class Bags {
                public record Source(List<String> tags, Map<String, Integer> scores) {}

                public record Extra(String note) {}

                public record Target(List<String> tags, Map<String, Integer> scores, String note) {}
              }
              """);
      JavaFileObject spec =
          spec(
              "BagAssembly",
              """
              public interface BagAssembly {
                Validated<NonEmptyList<FieldError>, Bags.Target> assemble(
                    Bags.Source source, Bags.Extra extra);

                default ValidatedPrism<String, String> note() {
                  return ValidatedPrism.of(Validated::validNel, s -> s);
                }
              }
              """);
      Compilation compilation = compile(records, spec);
      assertThat(compilation).succeeded();
      Assertions.assertThat(generatedSource(compilation, "com.example.BagAssemblyImpl"))
          .contains("var hkj$tags = hkj$copyOf(source.tags());")
          .contains(".field(\"tags\", hkj$allPresent(hkj$tags))")
          .contains("var hkj$scores = hkj$copyOf(source.scores());")
          .contains(".field(\"scores\", hkj$valuesPresent(hkj$scores))");

      var result = new RuntimeCompilationHelper.CompiledResult(compilation);
      Object impl = result.instance("com.example.BagAssemblyImpl");
      java.util.Map<String, Integer> scores = new java.util.LinkedHashMap<>();
      scores.put("ada", null);
      Object source =
          result
              .loadClass("com.example.Bags$Source")
              .getDeclaredConstructor(List.class, java.util.Map.class)
              .newInstance(java.util.Arrays.asList("a", null), scores);
      Object extra =
          result
              .loadClass("com.example.Bags$Extra")
              .getDeclaredConstructor(String.class)
              .newInstance("n");
      @SuppressWarnings("unchecked")
      Validated<NonEmptyList<FieldError>, Object> merged =
          (Validated<NonEmptyList<FieldError>, Object>) invoke(impl, "assemble", source, extra);
      Assertions.assertThat(merged.isInvalid()).isTrue();
      Assertions.assertThat(merged.getError().toJavaList())
          .containsExactly(
              new FieldError(List.of("tags", "1"), "must not be null"),
              new FieldError(List.of("scores", "ada"), "must not be null"));
    }

    @Test
    @DisplayName("a Set and an array fill are scanned too, the same doctrine as a List")
    void identitySetAndArrayFillsAreScanned() throws Exception {
      JavaFileObject records =
          JavaFileObjects.forSourceString(
              "com.example.Crews",
              """
              package com.example;

              import java.util.Set;

              public final class Crews {
                public record Source(Set<String> tags, String[] codes, int[] ranks) {}

                public record Extra(String note) {}

                public record Target(
                    Set<String> tags, String[] codes, int[] ranks, String note) {}
              }
              """);
      JavaFileObject spec =
          spec(
              "CrewAssembly",
              """
              public interface CrewAssembly {
                Validated<NonEmptyList<FieldError>, Crews.Target> assemble(
                    Crews.Source source, Crews.Extra extra);

                default ValidatedPrism<String, String> note() {
                  return ValidatedPrism.of(Validated::validNel, s -> s);
                }
              }
              """);
      Compilation compilation = compile(records, spec);
      assertThat(compilation).succeeded();
      Assertions.assertThat(generatedSource(compilation, "com.example.CrewAssemblyImpl"))
          .contains("var hkj$tags = hkj$copyOf(source.tags());")
          .contains(".field(\"tags\", hkj$allPresent(hkj$tags))")
          .contains("var hkj$codes = hkj$copyOrNull(source.codes(), e -> e.clone());")
          .contains(".field(\"codes\", hkj$allPresent(hkj$codes))")
          // a primitive array has no element that could be null, but is copied like any array
          .contains("var hkj$ranks = hkj$copyOrNull(source.ranks(), e -> e.clone());")
          .contains(".field(\"ranks\", hkj$ifPresent(hkj$ranks, Validated::validNel))")
          .contains(
              "<C extends Collection<?>> Validated<NonEmptyList<FieldError>, C> hkj$allPresent(")
          .contains("E @Nullable [] values");

      var result = new RuntimeCompilationHelper.CompiledResult(compilation);
      Object impl = result.instance("com.example.CrewAssemblyImpl");
      java.util.Set<String> tags = new java.util.LinkedHashSet<>(List.of("keep"));
      tags.add(null);
      Object source =
          result
              .loadClass("com.example.Crews$Source")
              .getDeclaredConstructor(java.util.Set.class, String[].class, int[].class)
              .newInstance(tags, new String[] {"a", null}, new int[] {1});
      Object extra =
          result
              .loadClass("com.example.Crews$Extra")
              .getDeclaredConstructor(String.class)
              .newInstance("n");
      @SuppressWarnings("unchecked")
      Validated<NonEmptyList<FieldError>, Object> merged =
          (Validated<NonEmptyList<FieldError>, Object>) invoke(impl, "assemble", source, extra);
      Assertions.assertThat(merged.isInvalid()).isTrue();
      Assertions.assertThat(merged.getError().toJavaList())
          .containsExactly(
              new FieldError(List.of("tags"), "must not contain a null element"),
              new FieldError(List.of("codes", "1"), "must not be null"));
    }

    @Test
    @DisplayName(
        "a raw identity container fill is scanned like a parameterised one: the helper returns its"
            + " argument's own type, so a raw argument needs no unchecked conversion")
    void rawIdentityContainerFillsAreScanned() throws Exception {
      JavaFileObject records =
          JavaFileObjects.forSourceString(
              "com.example.RawBags",
              """
              package com.example;

              import java.util.List;
              import java.util.Map;
              import java.util.Set;

              @SuppressWarnings("rawtypes")
              public final class RawBags {
                public record Source(List tags, Set codes, Map scores) {}

                public record Extra(String note) {}

                public record Target(List tags, Set codes, Map scores, String note) {}
              }
              """);
      JavaFileObject spec =
          spec(
              "RawBagAssembly",
              """
              public interface RawBagAssembly {
                Validated<NonEmptyList<FieldError>, RawBags.Target> assemble(
                    RawBags.Source source, RawBags.Extra extra);

                default ValidatedPrism<String, String> note() {
                  return ValidatedPrism.of(Validated::validNel, s -> s);
                }
              }
              """);
      Compilation compilation = compileLinted(records, spec);
      assertThat(compilation).succeededWithoutWarnings();
      Assertions.assertThat(generatedSource(compilation, "com.example.RawBagAssemblyImpl"))
          .contains("var hkj$tags = hkj$copyOf((List<?>) source.tags());")
          .contains(".field(\"tags\", hkj$allPresent(hkj$tags))")
          .contains("var hkj$codes = hkj$copyOf((Set<?>) source.codes());")
          .contains(".field(\"codes\", hkj$allPresent(hkj$codes))")
          .contains("var hkj$scores = hkj$copyOf((Map<?, ?>) source.scores());")
          .contains(".field(\"scores\", hkj$valuesPresent(hkj$scores))");

      var result = new RuntimeCompilationHelper.CompiledResult(compilation);
      Object impl = result.instance("com.example.RawBagAssemblyImpl");
      Constructor<?> sourceOf =
          result
              .loadClass("com.example.RawBags$Source")
              .getDeclaredConstructor(List.class, Set.class, Map.class);
      Object extra =
          result
              .loadClass("com.example.RawBags$Extra")
              .getDeclaredConstructor(String.class)
              .newInstance("n");

      // A null container locates at the component.
      @SuppressWarnings("unchecked")
      Validated<NonEmptyList<FieldError>, Object> absent =
          (Validated<NonEmptyList<FieldError>, Object>)
              invoke(impl, "assemble", sourceOf.newInstance(null, null, null), extra);
      Assertions.assertThat(absent.getError().toJavaList())
          .containsExactly(
              new FieldError(List.of("tags"), "must not be null"),
              new FieldError(List.of("codes"), "must not be null"),
              new FieldError(List.of("scores"), "must not be null"));

      // And a null inside one locates too.
      Set<String> codes = new HashSet<>();
      codes.add(null);
      Map<String, String> scores = new HashMap<>();
      scores.put("k", null);
      @SuppressWarnings("unchecked")
      Validated<NonEmptyList<FieldError>, Object> holed =
          (Validated<NonEmptyList<FieldError>, Object>)
              invoke(
                  impl,
                  "assemble",
                  sourceOf.newInstance(Arrays.asList("a", null), codes, scores),
                  extra);
      Assertions.assertThat(holed.getError().toJavaList())
          .containsExactly(
              new FieldError(List.of("tags", "1"), "must not be null"),
              new FieldError(List.of("codes"), "must not contain a null element"),
              new FieldError(List.of("scores", "k"), "must not be null"));
    }

    @Test
    @DisplayName(
        "a fill wider than one ladder over a raw type compiles under -Xlint:rawtypes -Werror: the"
            + " chunk's tuple nests it in an inferred lambda parameter")
    void chunkedRawFillCompilesUnderWerror() {
      String comps =
          IntStream.rangeClosed(1, 16)
              .mapToObj(i -> "String f" + i)
              .collect(Collectors.joining(", "));
      JavaFileObject records =
          JavaFileObjects.forSourceString(
              "com.example.WideRaw",
              "package com.example;\n\nimport java.util.List;\nimport java.util.Optional;\n\n"
                  + "@SuppressWarnings(\"rawtypes\")\npublic final class WideRaw {\n"
                  + "  public record Source("
                  + comps
                  + ", Optional<List> contacts) {}\n"
                  + "  public record Extra(String email) {}\n"
                  + "  public record Target("
                  + comps
                  + ", Optional<List> contacts, Records.EmailAddress email) {}\n"
                  + "}\n");
      JavaFileObject spec =
          spec(
              "WideRawAssembly",
              """
              public interface WideRawAssembly {
                Validated<NonEmptyList<FieldError>, WideRaw.Target> assemble(
                    WideRaw.Source source, WideRaw.Extra extra);

                default ValidatedPrism<String, Records.EmailAddress> email() {
                  return ValidatedPrism.of(
                      v -> Validated.validNel(new Records.EmailAddress(v)),
                      Records.EmailAddress::value);
                }
              }
              """);
      Compilation compilation = compileLinted(RECORDS, records, spec);
      assertThat(compilation).succeededWithoutWarnings();
      Assertions.assertThat(generatedSource(compilation, "com.example.WideRawAssemblyImpl"))
          .contains("Tuple16::new");
    }

    private static final JavaFileObject TYPED_ASSEMBLY =
        spec(
            "TypedAssembly",
            """
            public interface TypedAssembly {
              Validated<NonEmptyList<FieldError>, Records.TypedDashboard> assemble(
                  Records.User user, Records.Account account);

              default ValidatedPrism<String, Records.EmailAddress> email() {
                return ValidatedPrism.of(
                    raw ->
                        raw.contains("@")
                            ? Validated.validNel(new Records.EmailAddress(raw))
                            : Validated.invalidNel(FieldError.of("not an email address")),
                    Records.EmailAddress::value);
              }
            }
            """);

    private Object user(RuntimeCompilationHelper.CompiledResult result, String name, String email)
        throws ReflectiveOperationException {
      return result
          .loadClass("com.example.Records$User")
          .getDeclaredConstructor(String.class, String.class)
          .newInstance(name, email);
    }

    private Object account(RuntimeCompilationHelper.CompiledResult result)
        throws ReflectiveOperationException {
      return result
          .loadClass("com.example.Records$Account")
          .getDeclaredConstructor(String.class, int.class)
          .newInstance("DE00", 5);
    }

    @Test
    @DisplayName(
        "null source components are located, accumulated invalids — the guard beats the" + " leaf")
    void nullSourceComponentsAccumulateLocated() {
      Compilation compilation = compile(RECORDS, TYPED_ASSEMBLY);
      assertThat(compilation).succeeded();
      var result = new RuntimeCompilationHelper.CompiledResult(compilation);
      try {
        Object assembly = result.instance("com.example.TypedAssemblyImpl");

        @SuppressWarnings("unchecked")
        Validated<NonEmptyList<FieldError>, Object> merged =
            (Validated<NonEmptyList<FieldError>, Object>)
                invoke(assembly, "assemble", user(result, null, "not-an-email"), account(result));
        assertThatValidated(merged)
            .isInvalid()
            .hasFieldErrors("name: must not be null", "email: not an email address");

        // A null leaf read never reaches the leaf's prism (which would throw): guard first.
        @SuppressWarnings("unchecked")
        Validated<NonEmptyList<FieldError>, Object> nullLeaf =
            (Validated<NonEmptyList<FieldError>, Object>)
                invoke(assembly, "assemble", user(result, "Ada", null), account(result));
        assertThatValidated(nullLeaf).isInvalid().hasFieldErrors("email: must not be null");
      } catch (ReflectiveOperationException e) {
        throw new AssertionError(e);
      }
    }

    @Test
    @DisplayName("a null source argument stays the caller's error, not a located field")
    void nullSourceArgumentStaysTheCallersError() {
      Compilation compilation = compile(RECORDS, TYPED_ASSEMBLY);
      assertThat(compilation).succeeded();
      var result = new RuntimeCompilationHelper.CompiledResult(compilation);
      try {
        Object assembly = result.instance("com.example.TypedAssemblyImpl");
        Object accountOnly = account(result);

        Throwable thrown =
            Assertions.catchThrowable(() -> invoke(assembly, "assemble", null, accountOnly));
        Assertions.assertThat(thrown)
            .rootCause()
            .isInstanceOf(NullPointerException.class)
            .hasMessage("user must not be null");
      } catch (ReflectiveOperationException e) {
        throw new AssertionError(e);
      }
    }

    @Test
    @DisplayName("a plain-return merge is total by declaration: nulls flow through unguarded")
    void plainReturnMergeStaysTotalByDeclaration() {
      Compilation compilation =
          compile(
              RECORDS,
              spec(
                  "DashboardAssembly",
                  """
                  public interface DashboardAssembly {
                    Records.Dashboard assemble(
                        Records.User user, Records.Account account, Records.Settings settings);
                  }
                  """));
      assertThat(compilation).succeeded();
      var result = new RuntimeCompilationHelper.CompiledResult(compilation);
      try {
        Object assembly = result.instance("com.example.DashboardAssemblyImpl");
        Object settings =
            result
                .loadClass("com.example.Records$Settings")
                .getDeclaredConstructor(boolean.class)
                .newInstance(true);

        Object dashboard =
            invoke(
                assembly, "assemble", user(result, null, "ada@x.com"), account(result), settings);
        Assertions.assertThat(invoke(dashboard, "name")).isNull();
        Assertions.assertThat(invoke(dashboard, "iban")).isEqualTo("DE00");
      } catch (ReflectiveOperationException e) {
        throw new AssertionError(e);
      }
    }
  }
}
