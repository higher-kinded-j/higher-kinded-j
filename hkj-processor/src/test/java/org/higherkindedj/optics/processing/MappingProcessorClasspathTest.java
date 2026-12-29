// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.optics.processing;

import static com.google.testing.compile.CompilationSubject.assertThat;
import static com.google.testing.compile.Compiler.javac;
import static org.higherkindedj.optics.processing.GeneratorTestHelper.classpathWith;
import static org.higherkindedj.optics.processing.GeneratorTestHelper.withoutFileObjectLookup;
import static org.higherkindedj.optics.processing.RuntimeCompilationHelper.invoke;

import com.google.testing.compile.Compilation;
import com.google.testing.compile.Compiler;
import com.google.testing.compile.JavaFileObjects;
import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.io.Writer;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import javax.annotation.processing.AbstractProcessor;
import javax.annotation.processing.Processor;
import javax.annotation.processing.RoundEnvironment;
import javax.lang.model.SourceVersion;
import javax.lang.model.element.TypeElement;
import javax.tools.Diagnostic;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.StandardJavaFileManager;
import javax.tools.StandardLocation;
import javax.tools.ToolProvider;
import org.assertj.core.api.Assertions;
import org.higherkindedj.hkt.validated.Validated;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Nesting, sealed dispatch and merge fills across compilations: an upstream module is compiled with
 * the processor and laid out as class files on a directory, then a downstream compilation finds its
 * specs through the classpath index, exactly as a jar dependency would be found.
 */
@DisplayName("MappingProcessor - specs compiled into dependencies")
class MappingProcessorClasspathTest {

  private static final String INDEX_PACKAGE_DIR = "org/higherkindedj/mapping/index/";

  /** The upstream module's types: records, generic records and a sealed pair, in one holder. */
  private static final JavaFileObject UPSTREAM_TYPES =
      JavaFileObjects.forSourceString(
          "com.upstream.Upstream",
          """
          package com.upstream;

          import java.util.List;

          public final class Upstream {
            public record EmailAddress(String value) {}

            public record Customer(String name, EmailAddress email) {}

            public record CustomerDto(String name, String email) {}

            public record CustomerCard(String name) {}

            public record Page<T>(List<T> items, int number) {}

            public record PageDto<T>(List<T> items, int number) {}

            public record Batch<T>(List<T> items) {}

            public record BatchDto<T>(List<T> items) {}

            public sealed interface Shape permits Circle {}

            public record Circle(int radius) implements Shape {}

            public sealed interface ShapeDto permits CircleDto {}

            public record CircleDto(int radius) implements ShapeDto {}

            public record Address(String street, String city) {}

            public record Vendor(String name, Address address) {}

            public record VendorDto(String name, String street, String city) {}
          }
          """);

  private static final JavaFileObject CUSTOMER_MAPPING =
      customerMapping("com.upstream", "CustomerMapping");

  /** A projection of the same domain type: registered, but not parse-capable. */
  private static final JavaFileObject CARD_PROJECTION =
      JavaFileObjects.forSourceString(
          "com.upstream.CustomerCardMapping",
          """
          package com.upstream;

          import org.higherkindedj.optics.annotations.GenerateMapping;
          import org.higherkindedj.optics.annotations.MappingSpec;

          @GenerateMapping
          public interface CustomerCardMapping
              extends MappingSpec<Upstream.Customer, Upstream.CustomerCard> {}
          """);

  private static final JavaFileObject PAGE_MAPPING =
      JavaFileObjects.forSourceString(
          "com.upstream.PageMapping",
          """
          package com.upstream;

          import org.higherkindedj.optics.annotations.GenerateMapping;
          import org.higherkindedj.optics.annotations.MappingSpec;

          @GenerateMapping
          public interface PageMapping<T> extends MappingSpec<Upstream.Page<T>, Upstream.PageDto<T>> {}
          """);

  private static final JavaFileObject BATCH_MAPPING =
      JavaFileObjects.forSourceString(
          "com.upstream.BatchMapping",
          """
          package com.upstream;

          import org.higherkindedj.optics.annotations.GenerateMapping;
          import org.higherkindedj.optics.annotations.MappingSpec;
          import org.higherkindedj.optics.validated.ValidatedPrism;

          @GenerateMapping
          public interface BatchMapping<T, TDto>
              extends MappingSpec<Upstream.Batch<T>, Upstream.BatchDto<TDto>> {
            ValidatedPrism<TDto, T> items();
          }
          """);

  private static final JavaFileObject CIRCLE_MAPPING =
      JavaFileObjects.forSourceString(
          "com.upstream.CircleMapping",
          """
          package com.upstream;

          import org.higherkindedj.optics.annotations.GenerateMapping;
          import org.higherkindedj.optics.annotations.MappingSpec;

          @GenerateMapping
          public interface CircleMapping
              extends MappingSpec<Upstream.Circle, Upstream.CircleDto> {}
          """);

  /** A spec spreading a nested component across a flat wire: parse-capable, so nestable. */
  private static final JavaFileObject VENDOR_MAPPING =
      JavaFileObjects.forSourceString(
          "com.upstream.VendorMapping",
          """
          package com.upstream;

          import org.higherkindedj.optics.annotations.Flatten;
          import org.higherkindedj.optics.annotations.GenerateMapping;
          import org.higherkindedj.optics.annotations.MappingSpec;

          @GenerateMapping
          public interface VendorMapping extends MappingSpec<Upstream.Vendor, Upstream.VendorDto> {
            @Flatten
            Upstream.Address address();
          }
          """);

  private static final List<JavaFileObject> UPSTREAM =
      List.of(
          UPSTREAM_TYPES,
          CUSTOMER_MAPPING,
          CARD_PROJECTION,
          PAGE_MAPPING,
          BATCH_MAPPING,
          CIRCLE_MAPPING,
          VENDOR_MAPPING);

  /** The downstream module's records, each nesting one of the upstream pairs. */
  private static final JavaFileObject DOWNSTREAM_TYPES =
      JavaFileObjects.forSourceString(
          "com.downstream.Downstream",
          """
          package com.downstream;

          import com.upstream.Upstream;

          public final class Downstream {
            public record Invoice(String id, Upstream.Customer customer) {}

            public record InvoiceDto(String id, Upstream.CustomerDto customer) {}

            public record Tagged(Upstream.Page<String> tags) {}

            public record TaggedDto(Upstream.PageDto<String> tags) {}

            public record Roster(Upstream.Batch<Upstream.Customer> people) {}

            public record RosterDto(Upstream.BatchDto<Upstream.CustomerDto> people) {}

            public record Card(String id, Upstream.Customer customer) {}

            public record CardDto(String id, Upstream.CustomerCard customer) {}

            public record Profile(String name, Upstream.Customer customer) {}

            public record Named(String name) {}

            public record Wrapper(Upstream.CustomerDto customer) {}

            public record Purchase(String id, Upstream.Vendor vendor) {}

            public record PurchaseDto(String id, Upstream.VendorDto vendor) {}
          }
          """);

  /**
   * A dependency as a release before the one-tier rule left it: a spec extending both {@code
   * MappingSpec} and {@code UpdateSpec}, an Impl carrying the sparse tier alone, and an index entry
   * naming the spec. The shape compiled then, so a published jar can hold it; it is written by hand
   * because the processor now refuses it, and the spec carries no {@code @GenerateMapping} for the
   * same reason. What matters downstream is that the Impl exists (so the entry is not the
   * missing-Impl case) and has no {@code asValidatedPrism}.
   */
  private static final List<JavaFileObject> LEGACY_JAR =
      List.of(
          JavaFileObjects.forSourceString(
              "com.legacy.Legacy",
              """
              package com.legacy;

              public final class Legacy {
                public record Role(String name) {}

                public record RoleDto(String name) {}

                public static class RolePatchDto {
                  private String name;

                  public String getName() {
                    return name;
                  }

                  public void setName(String name) {
                    this.name = name;
                  }
                }
              }
              """),
          JavaFileObjects.forSourceString(
              "com.legacy.RoleMapping",
              """
              package com.legacy;

              import org.higherkindedj.optics.annotations.MappingSpec;
              import org.higherkindedj.optics.annotations.UpdateSpec;

              public interface RoleMapping
                  extends MappingSpec<Legacy.Role, Legacy.RoleDto>,
                      UpdateSpec<Legacy.Role, Legacy.RolePatchDto> {}
              """),
          JavaFileObjects.forSourceString(
              "com.legacy.RoleMappingImpl",
              """
              package com.legacy;

              public final class RoleMappingImpl implements RoleMapping {
                public static final RoleMappingImpl INSTANCE = new RoleMappingImpl();

                private RoleMappingImpl() {}
              }
              """),
          JavaFileObjects.forSourceString(
              "org.higherkindedj.mapping.index.com$legacy$RoleMapping",
              """
              package org.higherkindedj.mapping.index;

              import org.higherkindedj.optics.annotations.MappingIndexEntry;

              @MappingIndexEntry(spec = "com.legacy.RoleMapping")
              public final class com$legacy$RoleMapping {
                private com$legacy$RoleMapping() {}
              }
              """));

  /**
   * A dependency as a release before the pair had to name every type parameter left it: a spec
   * whose {@code T} nothing binds, over the circle pair of {@link #UPSTREAM}, beside the Impl and
   * the index entry that release wrote. Written by hand for the reason {@link #LEGACY_JAR} is.
   */
  private static final List<JavaFileObject> UNBOUND_JAR =
      List.of(
          JavaFileObjects.forSourceString(
              "com.unbound.RoundMapping",
              """
              package com.unbound;

              import com.upstream.Upstream;
              import org.higherkindedj.optics.annotations.MappingSpec;

              public interface RoundMapping<T>
                  extends MappingSpec<Upstream.Circle, Upstream.CircleDto> {}
              """),
          JavaFileObjects.forSourceString(
              "com.unbound.RoundMappingImpl",
              """
              package com.unbound;

              public final class RoundMappingImpl<T> implements RoundMapping<T> {
                private static final RoundMappingImpl<?> INSTANCE = new RoundMappingImpl<>();

                private RoundMappingImpl() {}
              }
              """),
          JavaFileObjects.forSourceString(
              "org.higherkindedj.mapping.index.com$unbound$RoundMapping",
              """
              package org.higherkindedj.mapping.index;

              import org.higherkindedj.optics.annotations.MappingIndexEntry;

              @MappingIndexEntry(spec = "com.unbound.RoundMapping")
              public final class com$unbound$RoundMapping {
                private com$unbound$RoundMapping() {}
              }
              """));

  /** A downstream spec nesting the pair the legacy jar's both-tiers spec claims. */
  private static final JavaFileObject LEGACY_NESTER =
      JavaFileObjects.forSourceString(
          "com.downstream.AccountMapping",
          """
          package com.downstream;

          import com.legacy.Legacy;
          import org.higherkindedj.optics.annotations.GenerateMapping;
          import org.higherkindedj.optics.annotations.MappingSpec;

          public final class AccountMapping {
            public record Account(Legacy.Role role) {}

            public record AccountDto(Legacy.RoleDto role) {}

            @GenerateMapping
            public interface Spec extends MappingSpec<Account, AccountDto> {}
          }
          """);

  private static final JavaFileObject INVOICE_MAPPING =
      downstreamSpec("InvoiceMapping", "Downstream.Invoice", "Downstream.InvoiceDto");

  private static final JavaFileObject TAGGED_MAPPING =
      downstreamSpec("TaggedMapping", "Downstream.Tagged", "Downstream.TaggedDto");

  private static final JavaFileObject ROSTER_MAPPING =
      downstreamSpec("RosterMapping", "Downstream.Roster", "Downstream.RosterDto");

  private static final JavaFileObject CARD_MAPPING =
      downstreamSpec("CardMapping", "Downstream.Card", "Downstream.CardDto");

  private static final JavaFileObject SHAPE_MAPPING =
      downstreamSpec("ShapeMapping", "Upstream.Shape", "Upstream.ShapeDto");

  private static final JavaFileObject PURCHASE_MAPPING =
      downstreamSpec("PurchaseMapping", "Downstream.Purchase", "Downstream.PurchaseDto");

  private static final JavaFileObject PROFILE_ASSEMBLY =
      JavaFileObjects.forSourceString(
          "com.downstream.ProfileAssembly",
          """
          package com.downstream;

          import org.higherkindedj.hkt.nonemptylist.NonEmptyList;
          import org.higherkindedj.hkt.validated.FieldError;
          import org.higherkindedj.hkt.validated.Validated;
          import org.higherkindedj.optics.annotations.GenerateMerge;

          @GenerateMerge
          public interface ProfileAssembly {
            Validated<NonEmptyList<FieldError>, Downstream.Profile> assemble(
                Downstream.Named named, Downstream.Wrapper wrapper);
          }
          """);

  @TempDir Path tmp;

  /** A concrete spec for the customer pair, in any package and under any name. */
  private static JavaFileObject customerMapping(String packageName, String name) {
    return JavaFileObjects.forSourceString(
        packageName + "." + name,
        "package "
            + packageName
            + ";\n\n"
            + """
            import com.upstream.Upstream;
            import org.higherkindedj.hkt.validated.FieldError;
            import org.higherkindedj.hkt.validated.Validated;
            import org.higherkindedj.optics.annotations.GenerateMapping;
            import org.higherkindedj.optics.annotations.MappingSpec;
            import org.higherkindedj.optics.validated.ValidatedPrism;

            @GenerateMapping
            public interface %s extends MappingSpec<Upstream.Customer, Upstream.CustomerDto> {
              default ValidatedPrism<String, Upstream.EmailAddress> email() {
                return ValidatedPrism.of(
                    raw ->
                        raw.contains("@")
                            ? Validated.validNel(new Upstream.EmailAddress(raw))
                            : Validated.invalidNel(FieldError.of("not an email address")),
                    Upstream.EmailAddress::value);
              }
            }
            """
                .formatted(name));
  }

  private static JavaFileObject downstreamSpec(String name, String domain, String wire) {
    return JavaFileObjects.forSourceString(
        "com.downstream." + name,
        """
        package com.downstream;

        import com.upstream.Upstream;
        import org.higherkindedj.optics.annotations.GenerateMapping;
        import org.higherkindedj.optics.annotations.MappingSpec;

        @GenerateMapping
        public interface %s extends MappingSpec<%s, %s> {}
        """
            .formatted(name, domain, wire));
  }

  /** Both processors, over the test classpath plus the given class directories. */
  private static Compiler compiler(Path... classDirs) {
    return javac()
        .withProcessors(new MappingProcessor(), new MergeProcessor())
        .withClasspath(classpathWith(classDirs));
  }

  /**
   * Compiles one module's sources and lays its class files out under {@code dir}, the shape a jar
   * dependency has on a downstream classpath. {@code deps} are the directories it compiles against.
   */
  private Path module(String name, List<Path> deps, List<JavaFileObject> sources)
      throws IOException {
    Compilation compilation = compiler(deps.toArray(Path[]::new)).compile(sources);
    assertThat(compilation).succeeded();
    return classDirectory(name, compilation);
  }

  private Path classDirectory(String name, Compilation compilation) throws IOException {
    return GeneratorTestHelper.classDirectory(compilation, tmp.resolve(name));
  }

  private Path upstream() throws IOException {
    return module("upstream", List.of(), UPSTREAM);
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

  private static List<String> indexEntries(Compilation compilation) {
    return compilation.generatedFiles().stream()
        .map(JavaFileObject::getName)
        .filter(name -> name.contains(INDEX_PACKAGE_DIR))
        .toList();
  }

  @Nested
  @DisplayName("Resolution through the classpath index")
  class Resolution {

    @Test
    @DisplayName(
        "a one-directional spec registers from its class file with its direction, and nests there")
    void oneDirectionalSpecNestsFromTheClasspath() throws IOException {
      JavaFileObject upstreamTypes =
          JavaFileObjects.forSourceString(
              "com.oneway.up.Types",
              """
              package com.oneway.up;

              public final class Types {
                public record Item(String sku) {}

                public static class ItemView {
                  private final String sku;
                  public ItemView(String sku) { this.sku = sku; }
                  public String getSku() { return sku; }
                }

                public static class ItemRequest {
                  public void setSku(String sku) {}
                }
              }
              """);
      JavaFileObject viewMapping =
          JavaFileObjects.forSourceString(
              "com.oneway.up.ItemViewMapping",
              """
              package com.oneway.up;

              import org.higherkindedj.optics.annotations.GenerateMapping;
              import org.higherkindedj.optics.annotations.MappingSpec;

              @GenerateMapping
              public interface ItemViewMapping extends MappingSpec<Types.Item, Types.ItemView> {}
              """);
      JavaFileObject requestMapping =
          JavaFileObjects.forSourceString(
              "com.oneway.up.ItemRequestMapping",
              """
              package com.oneway.up;

              import org.higherkindedj.optics.annotations.GenerateMapping;
              import org.higherkindedj.optics.annotations.MappingSpec;

              @GenerateMapping
              public interface ItemRequestMapping
                  extends MappingSpec<Types.Item, Types.ItemRequest> {}
              """);
      Path upstream =
          module("oneway-upstream", List.of(), List.of(upstreamTypes, viewMapping, requestMapping));

      JavaFileObject downstream =
          JavaFileObjects.forSourceString(
              "com.oneway.down.Down",
              """
              package com.oneway.down;

              import com.oneway.up.Types;
              import java.util.List;
              import org.higherkindedj.optics.annotations.GenerateMapping;
              import org.higherkindedj.optics.annotations.MappingSpec;

              public final class Down {
                public record Basket(List<Types.Item> items) {}

                public static class BasketView {
                  private final List<Types.ItemView> items;
                  public BasketView(List<Types.ItemView> items) { this.items = items; }
                  public List<Types.ItemView> getItems() { return items; }
                }

                public static class BasketRequest {
                  public void setItems(List<Types.ItemRequest> items) {}
                }

                @GenerateMapping
                public interface BasketViewMapping extends MappingSpec<Basket, BasketView> {}

                @GenerateMapping
                public interface BasketRequestMapping extends MappingSpec<Basket, BasketRequest> {}
              }
              """);
      Compilation compilation = compiler(upstream).compile(downstream);
      assertThat(compilation).succeeded();
      Assertions.assertThat(
              generatedSource(compilation, "com.oneway.down.DownBasketViewMappingImpl"))
          .contains("ItemViewMappingImpl.INSTANCE.asValidatedParse()::parseAll");
      Assertions.assertThat(
              generatedSource(compilation, "com.oneway.down.DownBasketRequestMappingImpl"))
          .contains("ItemRequestMappingImpl.INSTANCE.asValidatedBuild().buildAll(domain.items())");
    }

    @Test
    @DisplayName(
        "a spec with a read-only property registers from its class file with both halves: a"
            + " one-way site nests its half, a two-way one takes both, and a projection is told why"
            + " it cannot")
    void readOnlySpecNestsFromTheClasspath() throws IOException {
      JavaFileObject upstreamTypes =
          JavaFileObjects.forSourceString(
              "com.readonly.up.Types",
              """
              package com.readonly.up;

              public final class Types {
                public record Pet(Long id, String name) {}

                public static class PetModel {
                  private Long id;
                  private String name;
                  public PetModel() {}
                  public Long getId() { return id; }
                  public String getName() { return name; }
                  public void setName(String name) { this.name = name; }
                }
              }
              """);
      JavaFileObject petMapping =
          JavaFileObjects.forSourceString(
              "com.readonly.up.PetMapping",
              """
              package com.readonly.up;

              import org.higherkindedj.optics.annotations.GenerateMapping;
              import org.higherkindedj.optics.annotations.MappingSpec;
              import org.higherkindedj.optics.annotations.ReadOnly;

              @GenerateMapping
              public interface PetMapping extends MappingSpec<Types.Pet, Types.PetModel> {
                @ReadOnly
                Long id();
              }
              """);
      Path upstream = module("readonly-upstream", List.of(), List.of(upstreamTypes, petMapping));

      JavaFileObject oneWay =
          JavaFileObjects.forSourceString(
              "com.readonly.down.Down",
              """
              package com.readonly.down;

              import com.readonly.up.Types;
              import java.util.List;
              import org.higherkindedj.optics.annotations.GenerateMapping;
              import org.higherkindedj.optics.annotations.MappingSpec;

              public final class Down {
                public record Litter(List<Types.Pet> pets) {}

                public static class LitterView {
                  private final List<Types.PetModel> pets;
                  public LitterView(List<Types.PetModel> pets) { this.pets = pets; }
                  public List<Types.PetModel> getPets() { return pets; }
                }

                public static class LitterRequest {
                  public void setPets(List<Types.PetModel> pets) {}
                }

                @GenerateMapping
                public interface LitterViewMapping extends MappingSpec<Litter, LitterView> {}

                @GenerateMapping
                public interface LitterRequestMapping extends MappingSpec<Litter, LitterRequest> {}
              }
              """);
      Compilation compilation = compiler(upstream).compile(oneWay);
      assertThat(compilation).succeeded();
      Assertions.assertThat(
              generatedSource(compilation, "com.readonly.down.DownLitterViewMappingImpl"))
          .contains("PetMappingImpl.INSTANCE.asValidatedParse()::parseAll");
      Assertions.assertThat(
              generatedSource(compilation, "com.readonly.down.DownLitterRequestMappingImpl"))
          .contains("PetMappingImpl.INSTANCE.asValidatedBuild().buildAll(domain.pets())");

      JavaFileObject twoWay =
          JavaFileObjects.forSourceString(
              "com.readonly.down.Both",
              """
              package com.readonly.down;

              import com.readonly.up.Types;
              import org.higherkindedj.optics.annotations.GenerateMapping;
              import org.higherkindedj.optics.annotations.MappingSpec;

              public final class Both {
                public record Owner(Types.Pet pet) {}
                public record OwnerDto(Types.PetModel pet) {}

                @GenerateMapping
                public interface OwnerMapping extends MappingSpec<Owner, OwnerDto> {}
              }
              """);
      Compilation nested = compiler(upstream).compile(twoWay);
      assertThat(nested).succeeded();
      Assertions.assertThat(generatedSource(nested, "com.readonly.down.BothOwnerMappingImpl"))
          .contains("PetMappingImpl.INSTANCE.asValidatedBuild().build(domain.pet())")
          .contains("PetMappingImpl.INSTANCE.asValidatedParse()::parse")
          .doesNotContain("asValidatedPrism");

      JavaFileObject projection =
          JavaFileObjects.forSourceString(
              "com.readonly.down.Seen",
              """
              package com.readonly.down;

              import com.readonly.up.Types;
              import org.higherkindedj.optics.annotations.GenerateMapping;
              import org.higherkindedj.optics.annotations.MappingSpec;

              public final class Seen {
                public record Owner(Types.Pet pet, String note) {}
                public record OwnerView(Types.PetModel pet) {}

                @GenerateMapping
                public interface OwnerViewMapping extends MappingSpec<Owner, OwnerView> {}
              }
              """);
      Compilation refused = compiler(upstream).compile(projection);
      assertThat(refused).failed();
      assertThat(refused)
          .hadErrorContaining(
              "'com.readonly.up.PetMapping (classpath)' maps this pair but has a read-only"
                  + " property 'id' (no asValidatedPrism), so it cannot be nested in a projection,"
                  + " which needs a whole prism for its write-back");
      assertThat(refused)
          .hadErrorContaining(
              "return ValidatedPrism.of(com.readonly.up.PetMappingImpl.INSTANCE::parse,"
                  + " com.readonly.up.PetMappingImpl.INSTANCE::build); }' to the spec");
    }

    @Test
    @DisplayName("a concrete pair nests through the dependency's Impl, and locates its failures")
    void concreteSpecNestsFromTheClasspath() throws Exception {
      Path upstream = upstream();
      Compilation compilation = compiler(upstream).compile(DOWNSTREAM_TYPES, INVOICE_MAPPING);
      assertThat(compilation).succeeded();
      Assertions.assertThat(generatedSource(compilation, "com.downstream.InvoiceMappingImpl"))
          .contains("CustomerMappingImpl.INSTANCE.asValidatedPrism()");

      Path downstream = classDirectory("downstream", compilation);
      try (URLClassLoader loader =
          new URLClassLoader(
              new URL[] {upstream.toUri().toURL(), downstream.toUri().toURL()},
              getClass().getClassLoader())) {
        Object impl =
            loader.loadClass("com.downstream.InvoiceMappingImpl").getField("INSTANCE").get(null);
        Class<?> customerDto = loader.loadClass("com.upstream.Upstream$CustomerDto");
        Object customer =
            customerDto.getConstructor(String.class, String.class).newInstance("Ann", "nope");
        Object wire =
            loader
                .loadClass("com.downstream.Downstream$InvoiceDto")
                .getConstructor(String.class, customerDto)
                .newInstance("inv-1", customer);
        Validated<?, ?> parsed = (Validated<?, ?>) invoke(impl, "parse", wire);
        Assertions.assertThat(parsed.isInvalid()).isTrue();
        Assertions.assertThat(String.valueOf(parsed.getError()))
            .contains("customer.email: not an email address");
      }
    }

    @Test
    @DisplayName("a spec spreading a flattened component is read as parse-capable, and nests")
    void flatteningSpecNestsFromTheClasspath() throws Exception {
      Path upstream = upstream();
      Compilation compilation = compiler(upstream).compile(DOWNSTREAM_TYPES, PURCHASE_MAPPING);
      assertThat(compilation).succeeded();
      Assertions.assertThat(generatedSource(compilation, "com.downstream.PurchaseMappingImpl"))
          .contains("VendorMappingImpl.INSTANCE.asValidatedPrism()");

      Path downstream = classDirectory("downstream", compilation);
      try (URLClassLoader loader =
          new URLClassLoader(
              new URL[] {upstream.toUri().toURL(), downstream.toUri().toURL()},
              getClass().getClassLoader())) {
        Object impl =
            loader.loadClass("com.downstream.PurchaseMappingImpl").getField("INSTANCE").get(null);
        Class<?> vendorDto = loader.loadClass("com.upstream.Upstream$VendorDto");
        Object vendor =
            vendorDto
                .getConstructor(String.class, String.class, String.class)
                .newInstance("Acme", null, "Leeds");
        Object wire =
            loader
                .loadClass("com.downstream.Downstream$PurchaseDto")
                .getConstructor(String.class, vendorDto)
                .newInstance("po-1", vendor);
        Validated<?, ?> parsed = (Validated<?, ?>) invoke(impl, "parse", wire);
        Assertions.assertThat(parsed.isInvalid()).isTrue();
        Assertions.assertThat(String.valueOf(parsed.getError()))
            .contains("vendor.address.street: must not be null");
      }
    }

    @Test
    @DisplayName("a threaded generic spec instantiates from the dependency")
    void threadedSpecInstantiatesFromTheClasspath() throws Exception {
      Compilation compilation = compiler(upstream()).compile(DOWNSTREAM_TYPES, TAGGED_MAPPING);
      assertThat(compilation).succeeded();
      Assertions.assertThat(generatedSource(compilation, "com.downstream.TaggedMappingImpl"))
          .contains("PageMappingImpl.<String>instance().asValidatedPrism()");
    }

    @Test
    @DisplayName("an element-mapped spec composes with another dependency spec as its leaf")
    void elementMappedSpecComposesFromTheClasspath() throws Exception {
      Compilation compilation = compiler(upstream()).compile(DOWNSTREAM_TYPES, ROSTER_MAPPING);
      assertThat(compilation).succeeded();
      Assertions.assertThat(generatedSource(compilation, "com.downstream.RosterMappingImpl"))
          .contains(
              "BatchMappingImpl.<Upstream.Customer, Upstream.CustomerDto>of("
                  + "CustomerMappingImpl.INSTANCE.asValidatedPrism()).asValidatedPrism()");
    }

    @Test
    @DisplayName("an element-mapped spec inheriting a leaf composes in the order its Impl takes")
    void inheritedLeafComposesInTheDependencysOrder() throws Exception {
      JavaFileObject pairs =
          JavaFileObjects.forSourceString(
              "com.upstream.Pairs",
              """
              package com.upstream;

              import org.higherkindedj.optics.validated.ValidatedPrism;

              public final class Pairs {
                public record Pair<L, R>(L left, R right) {}

                public record PairDto<LD, RD>(LD left, RD right) {}

                public interface LeftLeaf<L, LD> {
                  ValidatedPrism<LD, L> left();
                }
              }
              """);
      JavaFileObject pairMapping =
          JavaFileObjects.forSourceString(
              "com.upstream.PairMapping",
              """
              package com.upstream;

              import org.higherkindedj.optics.annotations.GenerateMapping;
              import org.higherkindedj.optics.annotations.MappingSpec;
              import org.higherkindedj.optics.validated.ValidatedPrism;

              @GenerateMapping
              public interface PairMapping<L, LD, R, RD>
                  extends Pairs.LeftLeaf<L, LD>,
                      MappingSpec<Pairs.Pair<L, R>, Pairs.PairDto<LD, RD>> {
                ValidatedPrism<RD, R> right();
              }
              """);
      JavaFileObject holders =
          JavaFileObjects.forSourceString(
              "com.downstream.Holders",
              """
              package com.downstream;

              import com.upstream.Pairs;
              import com.upstream.Upstream;

              public final class Holders {
                public record Holder(Pairs.Pair<Upstream.Customer, Upstream.Circle> pair) {}

                public record HolderDto(Pairs.PairDto<Upstream.CustomerDto, Upstream.CircleDto> pair) {}
              }
              """);
      Path upstream =
          module(
              "pair-upstream",
              List.of(),
              List.of(UPSTREAM_TYPES, CUSTOMER_MAPPING, CIRCLE_MAPPING, pairs, pairMapping));
      // The downstream reads the spec back from its class file and works out the leaf order
      // afresh; the two element pairs differ in type, so an order disagreeing with the Impl's
      // would not compile.
      Compilation compilation =
          compiler(upstream)
              .compile(
                  holders, downstreamSpec("HolderMapping", "Holders.Holder", "Holders.HolderDto"));
      assertThat(compilation).succeeded();
      Assertions.assertThat(generatedSource(compilation, "com.downstream.HolderMappingImpl"))
          .contains(
              "PairMappingImpl.<Upstream.Customer, Upstream.CustomerDto, Upstream.Circle,"
                  + " Upstream.CircleDto>of(CircleMappingImpl.INSTANCE.asValidatedPrism(),"
                  + " CustomerMappingImpl.INSTANCE.asValidatedPrism()).asValidatedPrism()");
    }

    @Test
    @DisplayName("sealed dispatch delegates to subtype specs in the dependency")
    void sealedDispatchDelegatesToClasspathSubtypeSpecs() throws Exception {
      Compilation compilation = compiler(upstream()).compile(SHAPE_MAPPING);
      assertThat(compilation).succeeded();
      Assertions.assertThat(generatedSource(compilation, "com.downstream.ShapeMappingImpl"))
          .contains("CircleMappingImpl.INSTANCE");
    }

    @Test
    @DisplayName("a merge fill resolves through the dependency's spec")
    void mergeFillResolvesThroughTheClasspath() throws Exception {
      Compilation compilation = compiler(upstream()).compile(DOWNSTREAM_TYPES, PROFILE_ASSEMBLY);
      assertThat(compilation).succeeded();
      Assertions.assertThat(generatedSource(compilation, "com.downstream.ProfileAssemblyImpl"))
          .contains("CustomerMappingImpl.INSTANCE.asValidatedPrism()");
    }

    @Test
    @DisplayName("a projection in the dependency is named in the no-usable-source hint")
    void projectionOnTheClasspathIsNamedInTheHint() throws Exception {
      Compilation compilation = compiler(upstream()).compile(DOWNSTREAM_TYPES, CARD_MAPPING);
      assertThat(compilation).failed();
      assertThat(compilation)
          .hadErrorContaining(
              "'com.upstream.CustomerCardMapping (classpath)' maps this pair but is a projection"
                  + " (no parse), so it cannot be nested in a mapping that builds and parses");
      assertThat(compilation)
          .hadErrorContaining(
              "here or in a dependency compiled with hkj-processor on its processor path");
    }
  }

  @Nested
  @DisplayName("Precedence and provenance")
  class Precedence {

    @Test
    @DisplayName("two dependencies mapping one pair are ambiguous, named with their provenance")
    void twoClasspathSpecsForOnePairAreAmbiguous() throws Exception {
      Path upstream = upstream();
      Path other =
          module(
              "other", List.of(upstream), List.of(customerMapping("com.other", "CustomerMapping")));
      Compilation compilation =
          compiler(upstream, other).compile(DOWNSTREAM_TYPES, INVOICE_MAPPING);
      assertThat(compilation).failed();
      assertThat(compilation)
          .hadErrorContaining(
              "field 'customer' matches more than one mapping spec: [com.other.CustomerMapping"
                  + " (classpath), com.upstream.CustomerMapping (classpath)]");
      assertThat(compilation)
          .hadErrorContaining(
              "customer()' delegating to the spec you want, or declare a @GenerateMapping spec"
                  + " for the pair in this compilation, which takes precedence over a"
                  + " dependency's.");
      assertThat(compilation).hadErrorContaining("Add the leaf 'default ValidatedPrism<");
    }

    @Test
    @DisplayName(
        "two dependencies mapping one sealed subtype pair offer the spec-of-your-own remedy")
    void twoClasspathSubtypeSpecsAreAmbiguous() throws Exception {
      Path upstream = upstream();
      JavaFileObject otherCircle =
          JavaFileObjects.forSourceString(
              "com.other.CircleMapping",
              """
              package com.other;

              import com.upstream.Upstream;
              import org.higherkindedj.optics.annotations.GenerateMapping;
              import org.higherkindedj.optics.annotations.MappingSpec;

              @GenerateMapping
              public interface CircleMapping
                  extends MappingSpec<Upstream.Circle, Upstream.CircleDto> {}
              """);
      Path other = module("other", List.of(upstream), List.of(otherCircle));
      Compilation compilation = compiler(upstream, other).compile(SHAPE_MAPPING);
      assertThat(compilation).failed();
      assertThat(compilation)
          .hadErrorContaining(
              "permitted subtype 'com.upstream.Upstream.Circle' of 'Shape' matches more than one"
                  + " mapping spec: [com.other.CircleMapping (classpath), com.upstream.CircleMapping"
                  + " (classpath)]");
      assertThat(compilation)
          .hadErrorContaining(
              "Declare a @GenerateMapping spec for this subtype pair in this compilation, which"
                  + " takes precedence over a dependency's, or drop one of the two dependencies.");
    }

    @Test
    @DisplayName("two dependencies mapping one pair make a merge fill ambiguous the same way")
    void twoClasspathSpecsMakeAMergeFillAmbiguous() throws Exception {
      Path upstream = upstream();
      Path other =
          module(
              "other", List.of(upstream), List.of(customerMapping("com.other", "CustomerMapping")));
      Compilation compilation =
          compiler(upstream, other).compile(DOWNSTREAM_TYPES, PROFILE_ASSEMBLY);
      assertThat(compilation).failed();
      assertThat(compilation)
          .hadErrorContaining(
              "target component 'customer' matches more than one mapping spec:"
                  + " [com.other.CustomerMapping (classpath), com.upstream.CustomerMapping"
                  + " (classpath)]");
      assertThat(compilation)
          .hadErrorContaining(
              "declare a @GenerateMapping spec for the pair in this compilation, which takes"
                  + " precedence over a dependency's.");
    }

    @Test
    @DisplayName("a spec in this compilation shadows the dependency's, with a note")
    void localSpecShadowsTheClasspath() throws Exception {
      Compilation compilation =
          compiler(upstream())
              .compile(
                  DOWNSTREAM_TYPES,
                  customerMapping("com.downstream", "CustomerMapping"),
                  INVOICE_MAPPING);
      assertThat(compilation).succeeded();
      Assertions.assertThat(generatedSource(compilation, "com.downstream.InvoiceMappingImpl"))
          .contains("CustomerMappingImpl.INSTANCE.asValidatedPrism()")
          .doesNotContain("com.upstream.CustomerMappingImpl");
      assertThat(compilation)
          .hadNoteContaining(
              "field 'customer' resolves through 'CustomerMapping' in this compilation, not"
                  + " through [com.upstream.CustomerMapping (classpath)]");
      assertThat(compilation)
          .hadNoteContaining(
              "Keep it, or delegate explicitly with the leaf 'default ValidatedPrism<");
      assertThat(compilation)
          .hadNoteContaining("customer()' if the classpath spec is the one meant");
    }

    /** A search nesting a {@code Page<String>}, declared downstream of {@link #tagPages}. */
    private static final JavaFileObject TAG_SEARCH =
        JavaFileObjects.forSourceString(
            "com.downstream.TagSearch",
            """
            package com.downstream;

            import com.pages.Page;
            import com.pages.PageDto;
            import org.higherkindedj.optics.annotations.GenerateMapping;
            import org.higherkindedj.optics.annotations.MappingSpec;

            public record TagSearch(Page<String> results) {}

            record TagSearchDto(PageDto<String> results) {}

            @GenerateMapping
            interface TagSearchMapping extends MappingSpec<TagSearch, TagSearchDto> {}
            """);

    /**
     * A dependency declaring {@code Page}, {@code PageDto} and a concrete spec for strings, with
     * any further specs it declares beside them.
     */
    private Path tagPages(JavaFileObject... beside) throws Exception {
      return module(
          "pages",
          List.of(),
          Stream.concat(
                  Stream.of(
                      JavaFileObjects.forSourceString(
                          "com.pages.Page",
                          """
                  package com.pages;

                  import java.util.List;

                  public record Page<T>(List<T> items, int total) {}
                  """),
                      JavaFileObjects.forSourceString(
                          "com.pages.PageDto",
                          """
                  package com.pages;

                  import java.util.List;

                  public record PageDto<T>(List<T> items, int total) {}
                  """),
                      JavaFileObjects.forSourceString(
                          "com.pages.TagPageMapping",
                          """
                  package com.pages;

                  import org.higherkindedj.optics.annotations.GenerateMapping;
                  import org.higherkindedj.optics.annotations.MappingSpec;

                  @GenerateMapping
                  public interface TagPageMapping
                      extends MappingSpec<Page<String>, PageDto<String>> {}
                  """)),
                  Stream.of(beside))
              .toList());
    }

    @Test
    @DisplayName(
        "a spec in this compilation whose bound refuses the pair leaves it to the dependency's")
    void localSpecOutsideItsBoundLeavesThePairToTheClasspath() throws Exception {
      Path pages = tagPages();
      Compilation compilation =
          compiler(pages)
              .compile(
                  JavaFileObjects.forSourceString(
                      "com.downstream.NumberPageMapping",
                      """
                      package com.downstream;

                      import com.pages.Page;
                      import com.pages.PageDto;
                      import org.higherkindedj.optics.annotations.GenerateMapping;
                      import org.higherkindedj.optics.annotations.MappingSpec;

                      @GenerateMapping
                      public interface NumberPageMapping<T extends Number>
                          extends MappingSpec<Page<T>, PageDto<T>> {}
                      """),
                  TAG_SEARCH);
      assertThat(compilation).succeeded();
      Assertions.assertThat(generatedSource(compilation, "com.downstream.TagSearchMappingImpl"))
          .contains("TagPageMappingImpl.INSTANCE.asValidatedPrism()")
          .doesNotContain("NumberPageMappingImpl");
      Assertions.assertThat(compilation.notes())
          .noneMatch(note -> note.getMessage(null).contains("resolves through"));
    }

    @Test
    @DisplayName("a threaded spec in this compilation still shadows a dependency's concrete one")
    void localThreadedSpecShadowsTheDependencysConcreteOne() throws Exception {
      // the nearer origin is chosen first, and a spec for exactly the pair wins only within it
      Compilation compilation =
          compiler(tagPages())
              .compile(
                  JavaFileObjects.forSourceString(
                      "com.downstream.AnyPageMapping",
                      """
                      package com.downstream;

                      import com.pages.Page;
                      import com.pages.PageDto;
                      import org.higherkindedj.optics.annotations.GenerateMapping;
                      import org.higherkindedj.optics.annotations.MappingSpec;

                      @GenerateMapping
                      public interface AnyPageMapping<T> extends MappingSpec<Page<T>, PageDto<T>> {}
                      """),
                  TAG_SEARCH);
      assertThat(compilation).succeeded();
      Assertions.assertThat(generatedSource(compilation, "com.downstream.TagSearchMappingImpl"))
          .contains("AnyPageMappingImpl.<String>instance().asValidatedPrism()")
          .doesNotContain("TagPageMappingImpl");
      assertThat(compilation)
          .hadNoteContaining(
              "field 'results' resolves through 'AnyPageMapping' in this compilation, not through"
                  + " [com.pages.TagPageMapping (classpath)]");
    }

    @Test
    @DisplayName(
        "a dependency's spec for exactly the pair takes precedence over its generic one, with a"
            + " note")
    void classpathConcreteSpecTakesPrecedenceOverClasspathGeneric() throws Exception {
      Path pages =
          tagPages(
              JavaFileObjects.forSourceString(
                  "com.pages.PageMapping",
                  """
              package com.pages;

              import org.higherkindedj.optics.annotations.GenerateMapping;
              import org.higherkindedj.optics.annotations.MappingSpec;

              @GenerateMapping
              public interface PageMapping<T> extends MappingSpec<Page<T>, PageDto<T>> {}
              """));
      Compilation compilation = compiler(pages).compile(TAG_SEARCH);
      assertThat(compilation).succeeded();
      Assertions.assertThat(generatedSource(compilation, "com.downstream.TagSearchMappingImpl"))
          .contains("TagPageMappingImpl.INSTANCE.asValidatedPrism()")
          .doesNotContain("PageMappingImpl.<String>instance()");
      assertThat(compilation)
          .hadNoteContaining(
              "field 'results' resolves through 'com.pages.TagPageMapping (classpath)', the most"
                  + " specific of the specs that cover the pair, not through"
                  + " [com.pages.PageMapping (classpath)].");
    }

    @Test
    @DisplayName("sealed dispatch prefers a subtype spec in this compilation, with a note")
    void localSubtypeSpecShadowsTheClasspath() throws Exception {
      JavaFileObject localCircle =
          JavaFileObjects.forSourceString(
              "com.downstream.CircleMapping",
              """
              package com.downstream;

              import com.upstream.Upstream;
              import org.higherkindedj.optics.annotations.GenerateMapping;
              import org.higherkindedj.optics.annotations.MappingSpec;

              @GenerateMapping
              public interface CircleMapping
                  extends MappingSpec<Upstream.Circle, Upstream.CircleDto> {}
              """);
      Compilation compilation = compiler(upstream()).compile(localCircle, SHAPE_MAPPING);
      assertThat(compilation).succeeded();
      Assertions.assertThat(generatedSource(compilation, "com.downstream.ShapeMappingImpl"))
          .doesNotContain("com.upstream.CircleMappingImpl");
      assertThat(compilation)
          .hadNoteContaining(
              "permitted subtype 'com.upstream.Upstream.Circle' resolves through 'CircleMapping'"
                  + " in this compilation, not through [com.upstream.CircleMapping (classpath)]");
      assertThat(compilation)
          .hadNoteContaining(
              "Keep it, or remove the spec in this compilation if the classpath spec is the one"
                  + " meant");
    }

    @Test
    @DisplayName("a merge fill prefers a spec in this compilation, with a note")
    void localSpecShadowsTheClasspathForMergeFills() throws Exception {
      Compilation compilation =
          compiler(upstream())
              .compile(
                  DOWNSTREAM_TYPES,
                  customerMapping("com.downstream", "CustomerMapping"),
                  PROFILE_ASSEMBLY);
      assertThat(compilation).succeeded();
      assertThat(compilation)
          .hadNoteContaining(
              "target component 'customer' resolves through 'CustomerMapping' in this"
                  + " compilation, not through [com.upstream.CustomerMapping (classpath)]");
    }

    @Test
    @DisplayName("a merge fill prefers a dependency's spec for exactly the pair, with a note")
    void classpathConcreteSpecTakesPrecedenceForMergeFills() throws Exception {
      Path pages =
          tagPages(
              JavaFileObjects.forSourceString(
                  "com.pages.PageMapping",
                  """
                  package com.pages;

                  import org.higherkindedj.optics.annotations.GenerateMapping;
                  import org.higherkindedj.optics.annotations.MappingSpec;

                  @GenerateMapping
                  public interface PageMapping<T> extends MappingSpec<Page<T>, PageDto<T>> {}
                  """));
      Compilation compilation =
          compiler(pages)
              .compile(
                  JavaFileObjects.forSourceString(
                      "com.downstream.TagView",
                      """
                      package com.downstream;

                      import com.pages.Page;
                      import com.pages.PageDto;
                      import org.higherkindedj.hkt.nonemptylist.NonEmptyList;
                      import org.higherkindedj.hkt.validated.FieldError;
                      import org.higherkindedj.hkt.validated.Validated;
                      import org.higherkindedj.optics.annotations.GenerateMerge;

                      public record TagView(String id, Page<String> results) {}

                      record TagMeta(String id) {}

                      record TagFeed(PageDto<String> results) {}

                      @GenerateMerge
                      interface TagViewMerge {
                        Validated<NonEmptyList<FieldError>, TagView> merge(TagMeta meta, TagFeed feed);
                      }
                      """));
      assertThat(compilation).succeeded();
      Assertions.assertThat(generatedSource(compilation, "com.downstream.TagViewMergeImpl"))
          .contains("TagPageMappingImpl.INSTANCE.asValidatedPrism()::parse");
      assertThat(compilation)
          .hadNoteContaining(
              "target component 'results' resolves through 'com.pages.TagPageMapping (classpath)',"
                  + " the most specific of the specs that cover the pair, not through"
                  + " [com.pages.PageMapping (classpath)].");
      assertThat(compilation)
          .hadNoteContaining(
              "returning 'com.pages.PageMappingImpl.<java.lang.String>instance().asValidatedPrism()',"
                  + " if a less specific spec is the one meant.");
    }

    @Test
    @DisplayName("a merge composes an element-mapped spec here before a dependency's exact one")
    void localElementMappedSpecShadowsTheClasspathForMergeFills() throws Exception {
      Compilation compilation =
          compiler(tagPages())
              .compile(
                  JavaFileObjects.forSourceString(
                      "com.downstream.TagView",
                      """
                      package com.downstream;

                      import com.pages.Page;
                      import com.pages.PageDto;
                      import org.higherkindedj.hkt.nonemptylist.NonEmptyList;
                      import org.higherkindedj.hkt.validated.FieldError;
                      import org.higherkindedj.hkt.validated.Validated;
                      import org.higherkindedj.optics.annotations.GenerateMapping;
                      import org.higherkindedj.optics.annotations.GenerateMerge;
                      import org.higherkindedj.optics.annotations.MappingSpec;
                      import org.higherkindedj.optics.validated.ValidatedPrism;

                      public record TagView(String id, Page<String> results) {}

                      record TagMeta(String id) {}

                      record TagFeed(PageDto<String> results) {}

                      @GenerateMapping
                      interface CodecPageMapping<T, TDto> extends MappingSpec<Page<T>, PageDto<TDto>> {
                        ValidatedPrism<TDto, T> items();
                      }

                      @GenerateMerge
                      interface TagViewMerge {
                        Validated<NonEmptyList<FieldError>, TagView> merge(TagMeta meta, TagFeed feed);

                        default ValidatedPrism<String, String> results() {
                          return ValidatedPrism.of(Validated::validNel, tag -> tag);
                        }
                      }
                      """));
      assertThat(compilation).succeeded();
      Assertions.assertThat(generatedSource(compilation, "com.downstream.TagViewMergeImpl"))
          .contains("CodecPageMappingImpl.<String, String>of(results()).asValidatedPrism()::parse");
      assertThat(compilation)
          .hadNoteContaining(
              "target component 'results' resolves through 'CodecPageMapping' in this compilation,"
                  + " not through [com.pages.TagPageMapping (classpath)].");
      assertThat(compilation)
          .hadNoteContaining(
              "Keep it, or delegate explicitly with the leaf 'default ValidatedPrism<"
                  + "com.pages.PageDto<java.lang.String>, com.pages.Page<java.lang.String>>"
                  + " results()' if the classpath spec is the one meant.");
    }

    @Test
    @DisplayName("a shadowing note offers no leaf for an element pair among several leaves")
    void shadowingAmongSeveralLeavesOffersNoLeaf() throws Exception {
      Compilation compilation =
          compiler(upstream())
              .compile(
                  customerMapping("com.downstream", "CustomerMapping"),
                  JavaFileObjects.forSourceString(
                      "com.downstream.Holder",
                      """
                      package com.downstream;

                      import com.upstream.Upstream;
                      import org.higherkindedj.optics.annotations.GenerateMapping;
                      import org.higherkindedj.optics.annotations.MappingSpec;
                      import org.higherkindedj.optics.validated.ValidatedPrism;

                      public record Holder(Duo<Upstream.Customer, Upstream.Circle> duo) {}

                      record HolderDto(DuoDto<Upstream.CustomerDto, Upstream.CircleDto> duo) {}

                      record Duo<A, B>(A first, B second) {}

                      record DuoDto<A, B>(A first, B second) {}

                      @GenerateMapping
                      interface DuoMapping<A, AD, B, BD> extends MappingSpec<Duo<A, B>, DuoDto<AD, BD>> {
                        ValidatedPrism<AD, A> first();

                        ValidatedPrism<BD, B> second();
                      }

                      @GenerateMapping
                      interface HolderMapping extends MappingSpec<Holder, HolderDto> {}
                      """));
      assertThat(compilation).succeeded();
      assertThat(compilation)
          .hadNoteContaining(
              "field 'duo' resolves through 'CustomerMapping' in this compilation, not through"
                  + " [com.upstream.CustomerMapping (classpath)].");
      assertThat(compilation)
          .hadNoteContaining(
              "Keep it, or remove the spec in this compilation if the classpath spec is the one"
                  + " meant.");
    }

    @Test
    @DisplayName("an index entry for a spec this compilation recompiles is the previous build's")
    void recompiledSpecIsRegisteredOnce() throws Exception {
      Compilation compilation =
          compiler(upstream()).compile(DOWNSTREAM_TYPES, CUSTOMER_MAPPING, INVOICE_MAPPING);
      assertThat(compilation).succeeded();
      Assertions.assertThat(generatedSource(compilation, "com.downstream.InvoiceMappingImpl"))
          .contains("CustomerMappingImpl.INSTANCE.asValidatedPrism()");
      Assertions.assertThat(compilation.notes())
          .noneMatch(note -> note.getMessage(null).contains("resolves through"));
    }
  }

  @Nested
  @DisplayName("Index entries")
  class Entries {

    @Test
    @DisplayName("every spec with an Impl writes one entry naming it, a nested spec included")
    void everyMappableSpecWritesAnEntry() {
      JavaFileObject nested =
          JavaFileObjects.forSourceString(
              "com.upstream.Holder",
              """
              package com.upstream;

              import org.higherkindedj.optics.annotations.GenerateMapping;
              import org.higherkindedj.optics.annotations.MappingSpec;

              public final class Holder {
                public record Tag(String value) {}

                public record TagDto(String value) {}

                @GenerateMapping
                public interface TagMapping extends MappingSpec<Tag, TagDto> {}
              }
              """);
      Compilation compilation = compiler().compile(UPSTREAM_TYPES, CUSTOMER_MAPPING, nested);
      assertThat(compilation).succeeded();
      Assertions.assertThat(
              generatedSource(
                  compilation, "org.higherkindedj.mapping.index.com$upstream$CustomerMapping"))
          .contains("package org.higherkindedj.mapping.index;")
          .contains("@Generated")
          .contains("@MappingIndexEntry(")
          .contains("spec = \"com.upstream.CustomerMapping\"")
          .contains("public final class com$upstream$CustomerMapping {")
          .contains("private com$upstream$CustomerMapping() {")
          .contains("Index entry for {@code com.upstream.CustomerMapping}");
      Assertions.assertThat(
              generatedSource(
                  compilation, "org.higherkindedj.mapping.index.com$upstream$Holder$TagMapping"))
          .contains("spec = \"com.upstream.Holder.TagMapping\"");
    }

    @Test
    @DisplayName("a projection, a generic spec and a sealed spec write entries too")
    void everyTierWritesAnEntry() {
      Compilation compilation = compiler().compile(UPSTREAM);
      assertThat(compilation).succeeded();
      Assertions.assertThat(indexEntries(compilation))
          .anyMatch(
              name -> name.endsWith(INDEX_PACKAGE_DIR + "com$upstream$CustomerCardMapping.java"))
          .anyMatch(name -> name.endsWith(INDEX_PACKAGE_DIR + "com$upstream$PageMapping.java"))
          .anyMatch(name -> name.endsWith(INDEX_PACKAGE_DIR + "com$upstream$BatchMapping.java"))
          .anyMatch(name -> name.endsWith(INDEX_PACKAGE_DIR + "com$upstream$CircleMapping.java"));
    }

    @Test
    @DisplayName("an UpdateSpec, which nothing can nest, writes no entry")
    void anUpdateSpecWritesNoEntry() {
      JavaFileObject patchDto =
          JavaFileObjects.forSourceString(
              "com.upstream.NamePatchDto",
              """
              package com.upstream;

              public class NamePatchDto {
                private String name;

                public String getName() { return name; }
                public void setName(String name) { this.name = name; }
              }
              """);
      JavaFileObject patch =
          JavaFileObjects.forSourceString(
              "com.upstream.CardPatchMapping",
              """
              package com.upstream;

              import org.higherkindedj.optics.annotations.GenerateMapping;
              import org.higherkindedj.optics.annotations.UpdateSpec;

              @GenerateMapping
              public interface CardPatchMapping extends UpdateSpec<Upstream.CustomerCard, NamePatchDto> {}
              """);
      Compilation compilation = compiler().compile(UPSTREAM_TYPES, patchDto, patch);
      assertThat(compilation).succeeded();
      assertThat(compilation).generatedSourceFile("com.upstream.CardPatchMappingImpl");
      Assertions.assertThat(indexEntries(compilation)).isEmpty();
    }

    @Test
    @DisplayName("a class in the index package without the marker is passed over")
    void aClassWithoutTheMarkerIsIgnored() throws Exception {
      JavaFileObject stray =
          JavaFileObjects.forSourceString(
              "org.higherkindedj.mapping.index.Stray",
              """
              package org.higherkindedj.mapping.index;

              public final class Stray {}
              """);
      Path upstream =
          module("upstream", List.of(), List.of(UPSTREAM_TYPES, CUSTOMER_MAPPING, stray));
      Compilation compilation = compiler(upstream).compile(DOWNSTREAM_TYPES, INVOICE_MAPPING);
      assertThat(compilation).succeeded();
    }

    @Test
    @DisplayName("an entry naming a class rather than an interface is passed over")
    void anEntryNamingAClassIsIgnored() throws Exception {
      // The processor indexes only interfaces and refuses a class as a spec in source, but an entry
      // is read by the name it carries. Registered, the class would be named below as a spec whose
      // Impl is missing.
      JavaFileObject classSpec =
          JavaFileObjects.forSourceString(
              "com.upstream.CircleSpecClass",
              """
              package com.upstream;

              import org.higherkindedj.optics.annotations.MappingSpec;

              public abstract class CircleSpecClass
                  implements MappingSpec<Upstream.Circle, Upstream.CircleDto> {}
              """);
      JavaFileObject entry =
          JavaFileObjects.forSourceString(
              "org.higherkindedj.mapping.index.com$upstream$CircleSpecClass",
              """
              package org.higherkindedj.mapping.index;

              import org.higherkindedj.optics.annotations.MappingIndexEntry;

              @MappingIndexEntry(spec = "com.upstream.CircleSpecClass")
              public final class com$upstream$CircleSpecClass {
                private com$upstream$CircleSpecClass() {}
              }
              """);
      Path upstream = module("class-entry", List.of(), List.of(UPSTREAM_TYPES, classSpec, entry));
      Compilation compilation = compiler(upstream).compile(SHAPE_MAPPING);
      assertThat(compilation).failed();
      assertThat(compilation).hadErrorContaining("'com.upstream.Upstream.Circle'");
      Assertions.assertThat(compilation.errors())
          .noneMatch(error -> error.getMessage(null).contains("CircleSpecClass"));
    }

    @Test
    @DisplayName("an entry whose spec is no longer on the classpath is passed over")
    void anEntryWhoseSpecIsGoneIsIgnored() throws Exception {
      Path upstream = upstream();
      Files.delete(upstream.resolve("com/upstream/CustomerMapping.class"));
      Files.delete(upstream.resolve("com/upstream/CustomerMappingImpl.class"));
      Compilation compilation = compiler(upstream).compile(DOWNSTREAM_TYPES, INVOICE_MAPPING);
      assertThat(compilation).failed();
      assertThat(compilation)
          .hadErrorContaining("target field 'InvoiceDto.customer' has no usable source");
      assertThat(compilation).hadWarningCount(0);
    }

    @Test
    @DisplayName("an entry whose spec has lost its Impl is never chosen; a use site is told why")
    void anEntryWhoseImplIsGoneIsExplainedAtTheUseSite() throws Exception {
      Path upstream = upstream();
      Files.delete(upstream.resolve("com/upstream/CustomerMappingImpl.class"));
      Compilation compilation = compiler(upstream).compile(DOWNSTREAM_TYPES, INVOICE_MAPPING);
      assertThat(compilation).failed();
      assertThat(compilation).hadWarningCount(0);
      assertThat(compilation)
          .hadErrorContaining("target field 'InvoiceDto.customer' has no usable source");
      assertThat(compilation)
          .hadErrorContaining(
              "'com.upstream.CustomerMapping (classpath)' maps this pair, but its generated"
                  + " 'com.upstream.CustomerMappingImpl' is missing from the classpath");
      assertThat(compilation).hadErrorContaining("rebuild that dependency from clean");
    }

    @Test
    @DisplayName("a merge fill needing a spec whose Impl is gone is told the same")
    void aMergeFillNeedingAnImplLessSpecIsExplained() throws Exception {
      Path upstream = upstream();
      Files.delete(upstream.resolve("com/upstream/CustomerMappingImpl.class"));
      Compilation compilation = compiler(upstream).compile(DOWNSTREAM_TYPES, PROFILE_ASSEMBLY);
      assertThat(compilation).failed();
      assertThat(compilation)
          .hadErrorContaining("target component 'Profile.customer' has no usable fill");
      assertThat(compilation)
          .hadErrorContaining(
              "'com.upstream.CustomerMapping (classpath)' maps this pair, but its generated"
                  + " 'com.upstream.CustomerMappingImpl' is missing from the classpath");
    }

    @Test
    @DisplayName("sealed dispatch needing a subtype spec whose Impl is gone is told the same")
    void sealedDispatchNeedingAnImplLessSpecIsExplained() throws Exception {
      Path upstream = upstream();
      Files.delete(upstream.resolve("com/upstream/CircleMappingImpl.class"));
      Compilation compilation = compiler(upstream).compile(SHAPE_MAPPING);
      assertThat(compilation).failed();
      assertThat(compilation)
          .hadErrorContaining("permitted subtype 'com.upstream.Upstream.Circle' of 'Shape'");
      assertThat(compilation)
          .hadErrorContaining(
              "'com.upstream.CircleMapping (classpath)' maps it, but its generated"
                  + " 'com.upstream.CircleMappingImpl' is missing from the classpath");
    }

    @Test
    @DisplayName("a dependency's spec with a type parameter nothing binds is named, never called")
    void aSpecNothingCanBindFromADependencyIsExplained() throws Exception {
      Path upstream = upstream();
      Path unbound = module("unbound", List.of(upstream), UNBOUND_JAR);
      // Beside the dependency's own circle spec, it makes the dispatch neither ambiguous nor wrong.
      Compilation beside = compiler(upstream, unbound).compile(SHAPE_MAPPING);
      assertThat(beside).succeeded();
      Assertions.assertThat(generatedSource(beside, "com.downstream.ShapeMappingImpl"))
          .contains("CircleMappingImpl.INSTANCE")
          .doesNotContain("RoundMappingImpl");

      // Where that one's Impl is gone, it is still the one that maps the pair.
      Files.delete(upstream.resolve("com/upstream/CircleMappingImpl.class"));
      assertThat(compiler(upstream, unbound).compile(SHAPE_MAPPING))
          .hadErrorContaining(
              "'com.upstream.CircleMapping (classpath)' maps it, but its generated");

      Files.delete(
          upstream.resolve("org/higherkindedj/mapping/index/com$upstream$CircleMapping.class"));
      Compilation alone = compiler(upstream, unbound).compile(SHAPE_MAPPING);
      assertThat(alone).failed();
      assertThat(alone).hadErrorCount(1);
      assertThat(alone)
          .hadErrorContaining(
              "'com.unbound.RoundMapping (classpath)' has this pair's shape, but nothing in the pair"
                  + " binds its type parameter 'T', so it cannot be used here. Declare a"
                  + " @GenerateMapping spec for 'com.upstream.Upstream.Circle'");
    }

    @Test
    @DisplayName("a type parameter to remove here is the answer, not a dependency's unusable spec")
    void aTypeParameterToRemoveIsNamedBeforeADependencysUnusableSpec() throws Exception {
      Path upstream = upstream();
      Files.delete(upstream.resolve("com/upstream/CircleMappingImpl.class"));
      Compilation compilation =
          compiler(upstream)
              .compile(
                  SHAPE_MAPPING,
                  JavaFileObjects.forSourceString(
                      "com.downstream.OddCircleMapping",
                      """
                      package com.downstream;

                      import com.upstream.Upstream;
                      import org.higherkindedj.optics.annotations.GenerateMapping;
                      import org.higherkindedj.optics.annotations.MappingSpec;

                      @GenerateMapping
                      public interface OddCircleMapping<T>
                          extends MappingSpec<Upstream.Circle, Upstream.CircleDto> {
                        record Badge(Upstream.Circle circle) {}

                        record BadgeDto(Upstream.CircleDto circle) {}

                        @GenerateMapping
                        interface BadgeMapping extends MappingSpec<Badge, BadgeDto> {}
                      }
                      """));
      assertThat(compilation).failed();
      // The dispatch and the nest both name it, beside its own refusal.
      assertThat(compilation).hadErrorCount(3);
      Assertions.assertThat(compilation.errors().toString())
          .doesNotContain("com.upstream.CircleMapping (classpath)");
      assertThat(compilation)
          .hadErrorContaining(
              "so it cannot be used here. Remove 'T' from 'OddCircleMapping', rather than"
                  + " declaring a second spec for the pair.");
    }

    @Test
    @DisplayName("a dependency's spec declaring both tiers is named, not silently passed over")
    void aBothTiersSpecFromADependencyIsExplainedAtTheUseSite() throws Exception {
      Path legacy = module("legacy", List.of(), LEGACY_JAR);
      Compilation compilation = compiler(legacy).compile(LEGACY_NESTER);
      assertThat(compilation).failed();
      assertThat(compilation).hadWarningCount(0);
      assertThat(compilation)
          .hadErrorContaining("target field 'AccountDto.role' has no usable source");
      assertThat(compilation)
          .hadErrorContaining(
              "'com.legacy.RoleMapping (classpath)' maps this pair but extends both MappingSpec"
                  + " and UpdateSpec, so it belongs to the sparse tier and has no parse to nest");
      // The point of the registry guard: this is the one route where no refusal fires to stop
      // javac first, so an unguarded registry reaches the generated file (#837).
      Assertions.assertThat(compilation.diagnostics())
          .filteredOn(diagnostic -> diagnostic.getKind() == Diagnostic.Kind.ERROR)
          .allSatisfy(
              diagnostic ->
                  Assertions.assertThat(diagnostic.getMessage(null))
                      .doesNotContain("cannot find symbol"));
    }
  }

  @Nested
  @DisplayName("Boundaries of the index")
  class Boundaries {

    /**
     * Generates a nesting spec in the first round, so that the mapping processor meets it in the
     * second, when the index entries written in the first are already in the package listing.
     */
    private static final class LateSpecGenerator extends AbstractProcessor {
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
        boolean firstRound =
            roundEnv.getRootElements().stream()
                .anyMatch(root -> root.getSimpleName().contentEquals("Downstream"));
        if (firstRound) {
          try (Writer out =
              processingEnv
                  .getFiler()
                  .createSourceFile("com.downstream.LateInvoiceMapping")
                  .openWriter()) {
            out.write(
                """
                package com.downstream;

                import org.higherkindedj.optics.annotations.GenerateMapping;
                import org.higherkindedj.optics.annotations.MappingSpec;

                @GenerateMapping
                public interface LateInvoiceMapping
                    extends MappingSpec<Downstream.Invoice, Downstream.InvoiceDto> {}
                """);
          } catch (IOException e) {
            throw new UncheckedIOException(e);
          }
        }
        return false;
      }
    }

    /** Packs a class directory into a jar, the shape a dependency has on a module path. */
    private Path jar(String name, Path classes) throws IOException {
      Path file = tmp.resolve(name + ".jar");
      try (JarOutputStream out = new JarOutputStream(Files.newOutputStream(file));
          Stream<Path> paths = Files.walk(classes)) {
        for (Path path : paths.filter(Files::isRegularFile).toList()) {
          out.putNextEntry(new JarEntry(classes.relativize(path).toString().replace('\\', '/')));
          Files.copy(path, out);
          out.closeEntry();
        }
      }
      return file;
    }

    /**
     * Compiles a local customer spec beside the upstream one, with a spec nesting the pair that the
     * generator writes in the first round, and asserts the nesting resolves to the local spec. The
     * generator goes first: javac skips a wildcard processor in a round whose annotations an
     * earlier processor has already claimed, and the mapping processor claims its own.
     */
    private void assertAnEarlierRoundEntryNamesALocalSpec(List<Processor> mapping)
        throws IOException {
      Compilation compilation =
          compiler(upstream())
              .withProcessors(
                  Stream.<Processor>concat(Stream.of(new LateSpecGenerator()), mapping.stream())
                      .toList())
              .compile(DOWNSTREAM_TYPES, customerMapping("com.downstream", "CustomerMapping"));
      assertThat(compilation).succeeded();
      Assertions.assertThat(generatedSource(compilation, "com.downstream.LateInvoiceMappingImpl"))
          .contains("CustomerMappingImpl.INSTANCE.asValidatedPrism()")
          .doesNotContain("com.upstream.CustomerMappingImpl");
      assertThat(compilation)
          .hadNoteContaining(
              "field 'customer' resolves through 'CustomerMapping' in this compilation, not"
                  + " through [com.upstream.CustomerMapping (classpath)]");
    }

    @Test
    @DisplayName("a spec of this compilation met through a first-round entry is still local")
    void anEntryWrittenInAnEarlierRoundNamesALocalSpec() throws Exception {
      assertAnEarlierRoundEntryNamesALocalSpec(
          List.of(new MappingProcessor(), new MergeProcessor()));
    }

    @Test
    @DisplayName(
        "where the compiler cannot say which file a type came from, a spec met through a"
            + " first-round entry is still local")
    void anEntryWrittenInAnEarlierRoundNamesALocalSpecWithoutAFileObjectLookup() throws Exception {
      // The compiler cannot say the entry's spec is compiled here, but the processor met it.
      assertAnEarlierRoundEntryNamesALocalSpec(
          withoutFileObjectLookup(new MappingProcessor(), new MergeProcessor()));
    }

    @Test
    @DisplayName(
        "where the compiler cannot say which file a type came from, a dependency's spec still nests"
            + " through its Impl")
    void aDependencysSpecNestsWithoutAFileObjectLookup() throws Exception {
      Compilation compilation =
          compiler(upstream())
              .withProcessors(withoutFileObjectLookup(new MappingProcessor(), new MergeProcessor()))
              .compile(DOWNSTREAM_TYPES, INVOICE_MAPPING);
      assertThat(compilation).succeeded();
      Assertions.assertThat(generatedSource(compilation, "com.downstream.InvoiceMappingImpl"))
          .contains("com.upstream.CustomerMappingImpl")
          .contains("CustomerMappingImpl.INSTANCE.asValidatedPrism()");
    }

    @Test
    @DisplayName("an entry naming a type compiled here without @GenerateMapping is passed over")
    void anEntryNamingAnUnannotatedLocalTypeIsPassedOver() throws Exception {
      // A previous build's entry and Impl, still on the classpath, name a spec the sources no
      // longer generate. The declaration compiled here is the type the entry names, and it is not
      // a spec, so nothing nests through the stale Impl.
      JavaFileObject unannotated =
          JavaFileObjects.forSourceString(
              "com.upstream.CustomerMapping",
              """
              package com.upstream;

              import org.higherkindedj.optics.annotations.MappingSpec;

              public interface CustomerMapping
                  extends MappingSpec<Upstream.Customer, Upstream.CustomerDto> {}
              """);
      Compilation compilation =
          compiler(upstream()).compile(DOWNSTREAM_TYPES, unannotated, INVOICE_MAPPING);
      assertThat(compilation).failed();
      assertThat(compilation)
          .hadErrorContaining("target field 'InvoiceDto.customer' has no usable source");
      Assertions.assertThat(compilation.errors()).hasSize(1);
    }

    @Test
    @DisplayName(
        "a dependency on the module path owns the index package; nothing is written or read")
    void aDependencyOnTheModulePathTakesTheIndexOutOfUse() throws Exception {
      Path jar = jar("upstream", upstream());
      Compilation compilation =
          compiler()
              .withOptions("--module-path", jar.toString(), "--add-modules", "ALL-MODULE-PATH")
              .compile(DOWNSTREAM_TYPES, INVOICE_MAPPING);
      assertThat(compilation).failed();
      assertThat(compilation)
          .hadErrorContaining("target field 'InvoiceDto.customer' has no usable source");
      assertThat(compilation)
          .hadErrorContaining(
              "here (the index package belongs to module 'upstream' on the module path, so no"
                  + " dependency's spec is consulted; put spec-carrying dependencies on the"
                  + " classpath)");
      // An entry written into the module's package would have drawn javac's own refusal.
      Assertions.assertThat(compilation.errors())
          .noneMatch(error -> error.getMessage(null).contains("exists in another module"));
    }

    @Test
    @DisplayName("the option turns the index off: no entry is written and none is read")
    void theOptionTurnsTheIndexOff() throws Exception {
      Compilation upstream = compiler().withOptions("-Ahkj.mapping.index=false").compile(UPSTREAM);
      assertThat(upstream).succeeded();
      assertThat(upstream).generatedSourceFile("com.upstream.CustomerMappingImpl");
      Assertions.assertThat(indexEntries(upstream)).isEmpty();

      Compilation downstream =
          compiler(upstream())
              .withOptions("-Ahkj.mapping.index=false")
              .compile(DOWNSTREAM_TYPES, INVOICE_MAPPING);
      assertThat(downstream).failed();
      assertThat(downstream)
          .hadErrorContaining("target field 'InvoiceDto.customer' has no usable source");
      assertThat(downstream)
          .hadErrorContaining(
              "here (the classpath index is off for this compilation: hkj.mapping.index=false)");
    }

    @Test
    @DisplayName("a spec named with a '$' can share an entry name; the entry write says so")
    void aDollarNamedSpecCollidingOnAnEntryIsReported() {
      Compilation compilation =
          compiler()
              .compile(
                  UPSTREAM_TYPES, customerMapping("com", "z$M"), customerMapping("com.z", "M"));
      assertThat(compilation).failed();
      assertThat(compilation)
          .hadErrorContaining(
              "could not write the generated class 'org.higherkindedj.mapping.index.com$z$M': a"
                  + " generated class of that name already exists. An index entry is named after"
                  + " the spec's canonical name with '$' for each dot");
      assertThat(compilation).hadErrorContaining("Rename the spec whose name contains '$'.");
    }
  }

  @Nested
  @DisplayName("Named modules")
  class NamedModules {

    /** What a file-based javac run reports: whether it succeeded, its diagnostics, its output. */
    private record ModuleCompilation(
        boolean succeeded, List<Diagnostic<? extends JavaFileObject>> diagnostics, Path out) {

      List<String> messages(Diagnostic.Kind kind) {
        return diagnostics.stream()
            .filter(d -> d.getKind() == kind)
            .map(d -> d.getMessage(null))
            .toList();
      }
    }

    /**
     * Compiles the sources as the named module {@code module}, over real files: compile-testing's
     * in-memory file manager cannot place a {@code module-info}. The module reads the classpath
     * (the test's, plus {@code classDirs}) through {@code --add-reads}, as its {@code requires}
     * would read a module path.
     */
    private ModuleCompilation namedModule(
        String module, List<Path> classDirs, JavaFileObject... sources) throws IOException {
      Path src = tmp.resolve(module + "-src");
      Path out = Files.createDirectories(tmp.resolve(module + "-out"));
      List<Path> files = new ArrayList<>();
      files.add(write(src, "module-info.java", "module " + module + " {}\n"));
      for (JavaFileObject source : sources) {
        // JavaFileObjects.forSourceString names the file /com/upstream/Upstream.java.
        files.add(
            write(src, source.getName().substring(1), source.getCharContent(true).toString()));
      }
      List<File> classpath = new ArrayList<>(classpathWith());
      classDirs.forEach(dir -> classpath.add(dir.toFile()));
      List<String> options =
          List.of(
              "-d",
              out.toString(),
              "--add-reads",
              module + "=ALL-UNNAMED",
              "-classpath",
              classpath.stream()
                  .map(File::toString)
                  .collect(Collectors.joining(File.pathSeparator)));
      JavaCompiler javac = ToolProvider.getSystemJavaCompiler();
      DiagnosticCollector<JavaFileObject> diagnostics = new DiagnosticCollector<>();
      try (StandardJavaFileManager fileManager =
          javac.getStandardFileManager(diagnostics, null, null)) {
        JavaCompiler.CompilationTask task =
            javac.getTask(
                null,
                fileManager,
                diagnostics,
                options,
                null,
                fileManager.getJavaFileObjectsFromPaths(files));
        task.setProcessors(List.of(new MappingProcessor(), new MergeProcessor()));
        boolean succeeded = task.call();
        return new ModuleCompilation(succeeded, diagnostics.getDiagnostics(), out);
      }
    }

    private static Path write(Path root, String relative, String content) throws IOException {
      Path file = root.resolve(relative);
      Files.createDirectories(file.getParent());
      return Files.writeString(file, content);
    }

    @Test
    @DisplayName("a spec in a named module writes no entry, and its build stays quiet")
    void aSpecInANamedModuleWritesNoEntry() throws Exception {
      ModuleCompilation compilation =
          namedModule("com.upstream", List.of(), UPSTREAM_TYPES, CUSTOMER_MAPPING, CIRCLE_MAPPING);
      Assertions.assertThat(compilation.messages(Diagnostic.Kind.ERROR)).isEmpty();
      Assertions.assertThat(compilation.succeeded()).isTrue();
      Assertions.assertThat(compilation.out().resolve("com/upstream/CustomerMappingImpl.class"))
          .exists();
      Assertions.assertThat(compilation.out().resolve(INDEX_PACKAGE_DIR)).doesNotExist();
      Assertions.assertThat(compilation.messages(Diagnostic.Kind.NOTE)).isEmpty();
      Assertions.assertThat(compilation.messages(Diagnostic.Kind.WARNING)).isEmpty();
    }

    @Test
    @DisplayName("a named module reads no index; the failing use site says so")
    void aNamedModuleReadsNoIndex() throws Exception {
      ModuleCompilation compilation =
          namedModule("com.downstream", List.of(upstream()), DOWNSTREAM_TYPES, INVOICE_MAPPING);
      Assertions.assertThat(compilation.succeeded()).isFalse();
      Assertions.assertThat(compilation.messages(Diagnostic.Kind.ERROR))
          .anySatisfy(
              error ->
                  Assertions.assertThat(error)
                      .contains("target field 'InvoiceDto.customer' has no usable source")
                      .contains(
                          "declare a @GenerateMapping spec mapping those records, in this module"
                              + " (a named module reads no classpath index, so a spec in a"
                              + " dependency is not consulted; not supported yet)"));
      Assertions.assertThat(compilation.messages(Diagnostic.Kind.NOTE)).isEmpty();
    }

    @Test
    @DisplayName("sealed dispatch and merge fills inside a named module say the same")
    void sealedAndMergeInsideANamedModuleSayTheSame() throws Exception {
      ModuleCompilation compilation =
          namedModule(
              "com.downstream",
              List.of(upstream()),
              DOWNSTREAM_TYPES,
              SHAPE_MAPPING,
              PROFILE_ASSEMBLY);
      Assertions.assertThat(compilation.succeeded()).isFalse();
      Assertions.assertThat(compilation.messages(Diagnostic.Kind.ERROR))
          .anySatisfy(
              error ->
                  Assertions.assertThat(error)
                      .contains("permitted subtype 'com.upstream.Upstream.Circle' of 'Shape'")
                      .contains("in this module (a named module reads no classpath index"))
          .anySatisfy(
              error ->
                  Assertions.assertThat(error)
                      .contains("target component 'Profile.customer' has no usable fill")
                      .contains("in this module (a named module reads no classpath index"));
    }
  }

  @Nested
  @DisplayName("A dependency whose own dependency is off the classpath")
  class MissingTransitiveDependency {

    /** A type the dependency compiles against, left off the consumer's classpath. */
    private static final JavaFileObject BASE =
        JavaFileObjects.forSourceString(
            "com.base.Missing",
            """
            package com.base;

            public record Missing(String value) {}
            """);

    /** A superinterface the dependency's vocabulary extends, left off the classpath too. */
    private static final JavaFileObject MISSING_BASE =
        JavaFileObjects.forSourceString(
            "com.base.MissingBase",
            """
            package com.base;

            public interface MissingBase {}
            """);

    /** Records and a vocabulary naming the missing type where the classification reads it. */
    private static final JavaFileObject PARTIAL =
        JavaFileObjects.forSourceString(
            "com.partial.Types",
            """
            package com.partial;

            import com.base.Missing;
            import com.base.MissingBase;
            import java.util.List;

            public final class Types {
              private Types() {}

              public interface PartialVocabulary extends MissingBase {}

              public record User(String name) {}

              public record UserDto(String name) {}

              public interface BuildVocabulary {
                default UserDto build(Missing missing) {
                  return null;
                }
              }

              public record Holder(Missing[] items) {}

              public record HolderDto(String[] items) {}

              public record Page<T>(List<T> items) {}

              public record PageDto<T>(List<T> items) {}

              public record Report(Page<List<Missing>> results, Page<Missing> direct) {}

              public record ReportDto(PageDto<List<Missing>> results, PageDto<String> direct) {}
            }
            """);

    @Test
    @DisplayName(
        "a class file naming a type missing from the classpath is never read as a defect of the"
            + " spec")
    void aTypeMissingFromTheClasspathIsNoGateError() throws IOException {
      Path base = module("base", List.of(), List.of(BASE, MISSING_BASE));
      Path partial = module("partial", List.of(base), List.of(PARTIAL));
      JavaFileObject specs =
          JavaFileObjects.forSourceString(
              "com.consumer.Specs",
              """
              package com.consumer;

              import com.partial.Types;
              import org.higherkindedj.optics.annotations.GenerateMapping;
              import org.higherkindedj.optics.annotations.MappingSpec;

              public final class Specs {
                private Specs() {}

                @GenerateMapping
                public interface UserMapping
                    extends Types.BuildVocabulary, MappingSpec<Types.User, Types.UserDto> {}

                @GenerateMapping
                public interface HolderMapping extends MappingSpec<Types.Holder, Types.HolderDto> {}

                @GenerateMapping
                public interface PageMapping<T>
                    extends MappingSpec<Types.Page<T>, Types.PageDto<T>> {}

                @GenerateMapping
                public interface ReportMapping extends MappingSpec<Types.Report, Types.ReportDto> {}
              }
              """);

      // The consumer compiles against the dependency alone, as against a jar whose own dependency
      // the build left out. A later round cannot supply a class-file type, so nothing waits: the
      // unresolved types reach the classification, and none of its gates reads them as a defect.
      Compilation compilation = compiler(partial).compile(specs);
      assertThat(compilation).failed();
      Assertions.assertThat(compilation.errors())
          .extracting(error -> error.getMessage(null))
          // an inherited build(Missing) collides with nothing the Impl emits
          .noneMatch(message -> message.contains("collides"))
          // a Missing[] component is not an array whose constructor cannot be named
          .noneMatch(message -> message.contains("cannot name an array constructor"))
          // Page<List<Missing>> and Page<Missing> do not bind a spec at an unsupported argument
          .noneMatch(message -> message.contains("is not a supported instantiation"));

      // A superinterface missing from the classpath stops javac before any processor runs, so no
      // walk of a spec in source ever meets one unresolved. A spec read from a dependency is
      // completed only as the processor reads it, which aSpecExtendingAMissingTypeIsNamedNotCalled
      // covers.
      Compilation mixin =
          compiler(partial)
              .compile(
                  JavaFileObjects.forSourceString(
                      "com.consumer.AccountMapping",
                      """
                      package com.consumer;

                      import com.partial.Types;
                      import org.higherkindedj.optics.annotations.GenerateMapping;
                      import org.higherkindedj.optics.annotations.MappingSpec;

                      @GenerateMapping
                      public interface AccountMapping
                          extends Types.PartialVocabulary, MappingSpec<Types.User, Types.UserDto> {}
                      """));
      assertThat(mixin).failed();
      assertThat(mixin).hadErrorContaining("cannot access");
      Assertions.assertThat(mixin.errors())
          .noneMatch(error -> error.getMessage(null).contains("@GenerateMapping"));
    }

    @Test
    @DisplayName(
        "a dependency's spec extending a type missing from the classpath is named, not called")
    void aSpecExtendingAMissingTypeIsNamedNotCalled() throws IOException {
      JavaFileObject nameLeaf =
          JavaFileObjects.forSourceString(
              "com.base.NameLeaf",
              """
              package com.base;

              import org.higherkindedj.optics.validated.ValidatedPrism;

              public interface NameLeaf<N, ND> {
                ValidatedPrism<ND, N> name();
              }
              """);
      JavaFileObject specs =
          JavaFileObjects.forSourceString(
              "com.partial.Specs",
              """
              package com.partial;

              import com.base.NameLeaf;
              import com.base.MissingBase;
              import org.higherkindedj.optics.annotations.GenerateMapping;
              import org.higherkindedj.optics.annotations.MapField;
              import org.higherkindedj.optics.annotations.MappingSpec;
              import org.higherkindedj.optics.validated.ValidatedPrism;

              public final class Specs {
                private Specs() {}

                public record Tagged<N, V>(N name, V value) {}

                public record TaggedDto<ND, VD>(ND name, VD value) {}

                public record User(String name) {}

                public record UserDto(String fullName) {}

                @GenerateMapping
                public interface TaggedMapping<N, ND, V, VD>
                    extends NameLeaf<N, ND>, MappingSpec<Tagged<N, V>, TaggedDto<ND, VD>> {
                  ValidatedPrism<VD, V> value();
                }

                public interface UserVocabulary extends MissingBase {
                  @MapField(to = "fullName")
                  String name();
                }

                @GenerateMapping
                public interface UserMapping extends UserVocabulary, MappingSpec<User, UserDto> {}
              }
              """);
      Path base = module("leaves", List.of(), List.of(nameLeaf, MISSING_BASE));
      Path partial = module("leaf-specs", List.of(base), List.of(specs));
      JavaFileObject holders =
          JavaFileObjects.forSourceString(
              "com.consumer.Holders",
              """
              package com.consumer;

              import com.partial.Specs;
              import org.higherkindedj.optics.annotations.GenerateMapping;
              import org.higherkindedj.optics.annotations.MappingSpec;

              public final class Holders {
                private Holders() {}

                public record TagHolder(Specs.Tagged<String, Integer> tag) {}

                public record TagHolderDto(Specs.TaggedDto<String, String> tag) {}

                public record UserHolder(Specs.User user) {}

                public record UserHolderDto(Specs.UserDto user) {}

                @GenerateMapping
                public interface TagHolderMapping extends MappingSpec<TagHolder, TagHolderDto> {}

                @GenerateMapping
                public interface UserHolderMapping extends MappingSpec<UserHolder, UserHolderDto> {}
              }
              """);

      // Read without the dependency's own dependency, the element-mapped spec shows one leaf where
      // its of(...) takes two, and a call into either Impl is one javac cannot compile. Each is
      // named with the type it lacks, the mix-in's own supertype included, and never called.
      Compilation compilation = compiler(partial).compile(holders);
      assertThat(compilation).failed();
      assertThat(compilation)
          .hadErrorContaining(
              "'com.partial.Specs.TaggedMapping (classpath)' maps this pair, but it extends"
                  + " 'com.base.NameLeaf', which is not on this module's compile classpath, so its"
                  + " members cannot all be read and nothing can call its Impl: put the module"
                  + " declaring 'com.base.NameLeaf' on this module's compile classpath.");
      // Reached through a mix-in, the clause named is the mix-in's own.
      assertThat(compilation)
          .hadErrorContaining(
              "'com.partial.Specs.UserMapping (classpath)' maps this pair, but"
                  + " 'com.partial.Specs.UserVocabulary' extends 'com.base.MissingBase', which is"
                  + " not on this module's compile classpath");
      Assertions.assertThat(compilation.errors())
          .noneMatch(error -> error.getMessage(null).contains("cannot access"));
    }

    @Test
    @DisplayName(
        "a dependency's spec with a read-only property, extending a missing type, is told of the"
            + " missing type where it would otherwise nest")
    void aReadOnlySpecExtendingAMissingTypeNamesTheType() throws IOException {
      JavaFileObject specs =
          JavaFileObjects.forSourceString(
              "com.partialro.Specs",
              """
              package com.partialro;

              import com.base.MissingBase;
              import org.higherkindedj.optics.annotations.GenerateMapping;
              import org.higherkindedj.optics.annotations.MappingSpec;
              import org.higherkindedj.optics.annotations.ReadOnly;

              public final class Specs {
                private Specs() {}

                public record Pet(Long id, String name) {}

                public static class PetModel {
                  private Long id;
                  private String name;
                  public PetModel() {}
                  public Long getId() { return id; }
                  public String getName() { return name; }
                  public void setName(String name) { this.name = name; }
                }

                public interface PetVocabulary extends MissingBase {
                  @ReadOnly
                  Long id();
                }

                @GenerateMapping
                public interface PetMapping extends PetVocabulary, MappingSpec<Pet, PetModel> {}
              }
              """);
      Path base = module("ro-base", List.of(), List.of(MISSING_BASE));
      Path partial = module("ro-specs", List.of(base), List.of(specs));
      JavaFileObject holders =
          JavaFileObjects.forSourceString(
              "com.roconsumer.Holders",
              """
              package com.roconsumer;

              import com.partialro.Specs;
              import org.higherkindedj.optics.annotations.GenerateMapping;
              import org.higherkindedj.optics.annotations.MappingSpec;

              public final class Holders {
                private Holders() {}

                public record Holder(Specs.Pet pet) {}

                public static class HolderView {
                  private final Specs.PetModel pet;
                  public HolderView(Specs.PetModel pet) { this.pet = pet; }
                  public Specs.PetModel getPet() { return pet; }
                }

                @GenerateMapping
                public interface HolderMapping extends MappingSpec<Holder, HolderView> {}
              }
              """);

      // A read-only spec serves a mapping that only parses, so a refusal there is the missing
      // supertype's, never the read-only property's.
      Compilation compilation = compiler(partial).compile(holders);
      assertThat(compilation).failed();
      assertThat(compilation)
          .hadErrorContaining(
              "'com.partialro.Specs.PetMapping (classpath)' maps this pair, but"
                  + " 'com.partialro.Specs.PetVocabulary' extends 'com.base.MissingBase', which is"
                  + " not on this module's compile classpath");
      Assertions.assertThat(compilation.errors().toString()).doesNotContain("read-only");
    }

    @Test
    @DisplayName("an annotation a published mix-in wrote, off this classpath, is left off the Impl")
    void anAnnotationOffTheClasspathIsLeftOffTheImpl() throws IOException {
      // An annotation library the dependency compiled against without passing it on, as Gradle's
      // compileOnly does. Its annotations on the mix-in's leaf, on a type variable and on a type
      // written out, are read back from the class file unresolved, and the Impl restating the leaf
      // has no way to name them.
      JavaFileObject marker =
          JavaFileObjects.forSourceString(
              "com.base.Marked",
              """
              package com.base;

              import java.lang.annotation.ElementType;
              import java.lang.annotation.Target;

              @Target(ElementType.TYPE_USE)
              public @interface Marked {}
              """);
      JavaFileObject leaves =
          JavaFileObjects.forSourceString(
              "com.partial.Leaves",
              """
              package com.partial;

              import com.base.Marked;
              import org.higherkindedj.optics.validated.ValidatedPrism;

              public final class Leaves {
                private Leaves() {}

                public record Tagged<N, V>(N name, V value) {}

                public record TaggedDto<VD>(String name, VD value) {}

                public interface NameLeaf<N> {
                  ValidatedPrism<@Marked String, @Marked N> name();
                }
              }
              """);
      Path base = module("marker", List.of(), List.of(marker));
      Path partial = module("marked-leaves", List.of(base), List.of(leaves));
      JavaFileObject spec =
          JavaFileObjects.forSourceString(
              "com.consumer.TaggedMapping",
              """
              package com.consumer;

              import com.partial.Leaves;
              import org.higherkindedj.optics.annotations.GenerateMapping;
              import org.higherkindedj.optics.annotations.MappingSpec;
              import org.higherkindedj.optics.validated.ValidatedPrism;

              @GenerateMapping
              public interface TaggedMapping<N, V, VD>
                  extends Leaves.NameLeaf<N>,
                      MappingSpec<Leaves.Tagged<N, V>, Leaves.TaggedDto<VD>> {
                ValidatedPrism<VD, V> value();
              }
              """);

      Compilation compilation = compiler(partial).compile(spec);
      assertThat(compilation).succeeded();
      Assertions.assertThat(generatedSource(compilation, "com.consumer.TaggedMappingImpl"))
          .contains("public ValidatedPrism<String, N> name()")
          .doesNotContain("Marked");
    }
  }

  /**
   * A shared mix-in vocabulary is an ordinary interface, so it may be published by one module and
   * extended by specs in another. Its annotated members only survive that boundary because
   * {@code @MapField}, {@code @OptionalBridge} and {@code @MapKey} are retained in the class file;
   * under source retention a downstream spec saw bare methods, and the key leaf lost its validation
   * silently.
   */
  @Nested
  @DisplayName("A vocabulary published as class files")
  class PublishedVocabulary {

    private static final JavaFileObject VOCABULARY =
        JavaFileObjects.forSourceString(
            "com.upstream.AccountVocabulary",
            """
            package com.upstream;

            import java.util.Optional;
            import org.higherkindedj.hkt.validated.FieldError;
            import org.higherkindedj.hkt.validated.Validated;
            import org.higherkindedj.optics.annotations.MapField;
            import org.higherkindedj.optics.annotations.MapKey;
            import org.higherkindedj.optics.annotations.OptionalBridge;
            import org.higherkindedj.optics.validated.ValidatedPrism;

            public interface AccountVocabulary {
              @MapField(to = "fullName")
              String name();

              @OptionalBridge
              Optional<String> nickname();

              // Both key types are String, so this leaf normalises rather than converts: losing it
              // cannot surface as a key-type mismatch.
              @MapKey("tallies")
              default ValidatedPrism<String, String> tallyKey() {
                return ValidatedPrism.of(
                    raw ->
                        raw.equals(raw.toUpperCase())
                            ? Validated.validNel(raw)
                            : Validated.invalidNel(FieldError.of("key must be upper case")),
                    key -> key);
              }
            }
            """);

    private static final JavaFileObject ACCOUNT_TYPES =
        JavaFileObjects.forSourceString(
            "com.downstream.Accounts",
            """
            package com.downstream;

            import java.util.Map;
            import java.util.Optional;

            public final class Accounts {
              public record Account(
                  String name, Optional<String> nickname, Map<String, Integer> tallies) {}

              public record AccountDto(
                  String fullName, String nickname, Map<String, Integer> tallies) {}
            }
            """);

    private static final JavaFileObject ACCOUNT_SPEC =
        JavaFileObjects.forSourceString(
            "com.downstream.AccountMapping",
            """
            package com.downstream;

            import com.upstream.AccountVocabulary;
            import org.higherkindedj.optics.annotations.GenerateMapping;
            import org.higherkindedj.optics.annotations.MappingSpec;

            @GenerateMapping
            public interface AccountMapping
                extends AccountVocabulary,
                    MappingSpec<Accounts.Account, Accounts.AccountDto> {}
            """);

    @Test
    @DisplayName("its renames, bridges and key leaves bind downstream exactly as they do at home")
    void annotatedVocabularyCrossesTheBoundary() throws IOException {
      Path upstream = module("upstream", List.of(), List.of(VOCABULARY));
      Compilation compilation = compiler(upstream).compile(ACCOUNT_TYPES, ACCOUNT_SPEC);
      assertThat(compilation).succeeded();

      String impl = generatedSource(compilation, "com.downstream.AccountMappingImpl");
      // The rename binds: the wire component is 'fullName', sourced from the domain's 'name'.
      Assertions.assertThat(impl).contains(".field(\"name\", hkj$ifPresent(wire.fullName()");
      // The bridge binds: an empty Optional builds to a null wire value.
      Assertions.assertThat(impl).contains("domain.nickname().orElse(null)");
      // The key leaf binds, so the keys are still validated rather than passed through.
      Assertions.assertThat(impl)
          .contains("tallyKey()::parseKeys")
          .contains("tallyKey().buildKeys(domain.tallies())");
      // The rename still owes its marker stub.
      Assertions.assertThat(impl).contains("public String name()");
    }

    @Test
    @DisplayName("the same vocabulary compiled alongside the spec generates the same Impl")
    void oneCompilationAgrees() throws IOException {
      Path upstream = module("upstream", List.of(), List.of(VOCABULARY));
      Compilation across = compiler(upstream).compile(ACCOUNT_TYPES, ACCOUNT_SPEC);
      assertThat(across).succeeded();
      Compilation together = compiler().compile(VOCABULARY, ACCOUNT_TYPES, ACCOUNT_SPEC);
      assertThat(together).succeeded();

      // Named first, so a regression reads as the thing that went wrong rather than as a diff of
      // two whole generated files: under source retention the key leaf vanished from both legs of
      // the boundary compilation while it still compiled.
      Assertions.assertThat(generatedSource(across, "com.downstream.AccountMappingImpl"))
          .contains("tallyKey()::parseKeys")
          .contains("tallyKey().buildKeys(domain.tallies())");

      // Then the whole-file equality: the boundary must not change what the spec means at all, not
      // merely on the members this fixture happens to assert. The Impl lists the spec's members in
      // declaration order, which a class file keeps, so both legs read the mix-in the same way.
      Assertions.assertThat(generatedSource(across, "com.downstream.AccountMappingImpl"))
          .isEqualTo(generatedSource(together, "com.downstream.AccountMappingImpl"));
    }

    @Test
    @DisplayName("the publishing module needs no annotation processor of its own")
    void publishingModuleNeedsNoProcessor() throws IOException {
      // A mix-in is a plain interface, not a spec, so nothing in it is generated from: a module can
      // export the house vocabulary without putting hkj-processor on its processor path. This is
      // what the book promises multi-module users, so it is pinned rather than assumed.
      Compilation upstream =
          javac().withProcessors().withClasspath(classpathWith()).compile(VOCABULARY);
      assertThat(upstream).succeeded();
      Assertions.assertThat(upstream.generatedSourceFiles()).isEmpty();

      Compilation downstream =
          compiler(classDirectory("plain-upstream", upstream)).compile(ACCOUNT_TYPES, ACCOUNT_SPEC);
      assertThat(downstream).succeeded();
      Assertions.assertThat(generatedSource(downstream, "com.downstream.AccountMappingImpl"))
          .contains(".field(\"name\", hkj$ifPresent(wire.fullName()")
          .contains("domain.nickname().orElse(null)")
          .contains("tallyKey()::parseKeys");
    }
  }
}
