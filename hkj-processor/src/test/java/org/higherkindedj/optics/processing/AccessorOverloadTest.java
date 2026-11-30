// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.optics.processing;

import static com.google.testing.compile.CompilationSubject.assertThat;
import static com.google.testing.compile.Compiler.javac;
import static org.assertj.core.api.Assertions.assertThat;

import com.google.testing.compile.Compilation;
import com.google.testing.compile.JavaFileObjects;
import java.io.IOException;
import javax.tools.JavaFileObject;
import org.higherkindedj.optics.Lens;
import org.higherkindedj.optics.laws.LensLaws;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * A record or class with another method named after an accessor, read through by every generator
 * that writes a reference such as {@code Person::name}: {@code @GenerateLenses},
 * {@code @GenerateFocus} and its navigators, {@code @GenerateGetters}, {@code @GenerateSetters},
 * and {@code @ImportOptics}' record and wither routes.
 *
 * <p>A static method one argument of the type can be passed to, such as a null-safe {@code
 * name(Person)}, makes the reference ambiguous wherever it is written (JLS 15.13.1), and each
 * generator writes {@code (Person source) -> source.name()} in its place. Any other method of that
 * name, static or instance, makes the reference inexact, which only a call with a target type
 * resolves. A widened Focus path or navigator has none, since the path its lens builds is the
 * receiver of the widening's call, so there the lens names its type arguments, {@code Lens.<Person,
 * Optional<String>>of(...)}, a wildcard in the component's type included.
 *
 * <p>Every fixture compiles in one javac run, under {@code -Xlint:all -Werror}, so a read left
 * where it fails fails the whole run. Each probe reads and sets through one generated optic of the
 * compiled {@code Probes} class, where every other method of the accessor's name answers {@code
 * "static"}, so a read that reached one would show.
 */
@DisplayName("Every generated optic reads through its accessor beside another method of that name")
class AccessorOverloadTest {

  private static final String PKG = "com.example.overload";

  private static RuntimeCompilationHelper.CompiledResult compiled;

  private static JavaFileObject source(String qualifiedName, String text) {
    return JavaFileObjects.forSourceString(qualifiedName, text);
  }

  @BeforeAll
  static void compileFixtures() {
    JavaFileObject records =
        source(
            PKG + ".Records",
            """
            package com.example.overload;

            import java.util.List;
            import java.util.Optional;
            import org.higherkindedj.optics.annotations.GenerateFocus;
            import org.higherkindedj.optics.annotations.GenerateFolds;
            import org.higherkindedj.optics.annotations.GenerateGetters;
            import org.higherkindedj.optics.annotations.GenerateLenses;
            import org.higherkindedj.optics.annotations.GenerateSetters;
            import org.higherkindedj.optics.annotations.GenerateTraversals;
            import org.jspecify.annotations.Nullable;

            public final class Records {
              private Records() {}

              // A null-safe helper named after the accessor, read through by every generator.
              @GenerateLenses
              @GenerateFocus
              @GenerateGetters
              @GenerateSetters
              public record Person(String name) {
                public static String name(Person p) {
                  return "static";
                }
              }

              // Widened Focus paths, an Optional and a List, beside a static that takes the type.
              @GenerateFocus
              public record Tagged(Optional<String> tag, List<String> labels) {
                public static Optional<String> tag(Tagged t) {
                  return Optional.of("static");
                }

                public static List<String> labels(Tagged t) {
                  return List.of("static");
                }
              }

              // Widened Focus paths beside a method no Noted can be passed to: an instance one
              // and a static one.
              @GenerateFocus
              public record Noted(Optional<String> note, List<String> lines) {
                public String note(String other) {
                  return "static";
                }

                public static String lines(int index) {
                  return "static";
                }
              }

              @GenerateFocus
              public record Inner(String value) {}

              // Navigators, plain and widened, beside a static that takes the type.
              @GenerateFocus
              public record Outer(Inner inner, Optional<Inner> spare) {
                public static Inner inner(Outer o) {
                  return new Inner("static");
                }

                public static Optional<Inner> spare(Outer o) {
                  return Optional.of(new Inner("static"));
                }
              }

              // A widened navigator beside an instance method of its name, and a plain one, whose
              // lens has a target type, beside another.
              @GenerateFocus
              public record Shelf(Optional<Inner> top, Inner bottom) {
                public Inner top(String label) {
                  return new Inner("static");
                }

                public Inner bottom(String label) {
                  return new Inner("static");
                }
              }

              // Widened paths over a wildcard, which a lambda's return would capture: beside a static
              // that takes the type, and beside an instance method of the name.
              @GenerateFocus
              public record Ranged(List<? extends Number> values, Optional<? extends Number> best) {
                public static List<? extends Number> values(Ranged r) {
                  return List.of(-1);
                }

                public Optional<? extends Number> best(int index) {
                  return Optional.of(-1);
                }
              }

              // A nullable component, widened by .nullable(), over a wildcard.
              @GenerateFocus
              public record Typed(@Nullable Class<?> type) {
                public static @Nullable Class<?> type(Typed t) {
                  return Void.class;
                }
              }

              // Widened navigators over a wildcard, beside an instance method and a static.
              @GenerateFocus
              public record Crate(Optional<? extends Inner> item, List<? extends Inner> all) {
                public Inner item(int index) {
                  return new Inner("static");
                }

                public static List<? extends Inner> all(Crate c) {
                  return List.of(new Inner("static"));
                }
              }

              // Widened paths with no other method of the accessor's name are generated as they were.
              @GenerateFocus
              public record Unshared(Optional<String> note, List<String> lines) {}

              // Each static below takes one argument of its type.
              @GenerateLenses
              public record ByObject(String name) {
                public static String name(Object o) {
                  return "static";
                }
              }

              @GenerateLenses
              public record ByVarargs(String name) {
                public static String name(ByVarargs... all) {
                  return "static";
                }
              }

              @GenerateLenses
              public record ByLeadingParameter(String name) {
                public static String name(ByLeadingParameter first, String... rest) {
                  return "static";
                }
              }

              @GenerateLenses
              public record ByTypeVariable(String name) {
                public static <T> String name(T t) {
                  return "static";
                }
              }

              @GenerateLenses
              public record ByInterface(String name) implements Comparable<ByInterface> {
                @Override
                public int compareTo(ByInterface other) {
                  return name.compareTo(other.name);
                }

                public static String name(Comparable<?> c) {
                  return "static";
                }
              }

              @GenerateLenses
              public record ByEveryBound(String name) implements Comparable<ByEveryBound> {
                @Override
                public int compareTo(ByEveryBound other) {
                  return name.compareTo(other.name);
                }

                public static <T extends Object & Comparable<T>> String name(T t) {
                  return "static";
                }
              }

              @GenerateLenses
              public record ByPackage(String name) {
                static String name(ByPackage p) {
                  return "static";
                }
              }

              @GenerateLenses
              @GenerateFocus
              public record Count(int count) {
                public static int count(Count c) {
                  return -1;
                }
              }

              @GenerateLenses
              @GenerateFocus
              public record Box<T>(T value) {
                public static <T> T value(Box<T> box) {
                  return box.value();
                }
              }

              // None of these can take one argument of its type, or can be called from the
              // generated class, so the reference is kept.
              @GenerateLenses
              public record OtherType(String name) {
                public static String name(String other) {
                  return "static";
                }
              }

              @GenerateLenses
              public record TwoParameters(String name) {
                public static String name(TwoParameters p, int index) {
                  return "static";
                }
              }

              @GenerateLenses
              public record TwoBeforeVarargs(String name) {
                public static String name(TwoBeforeVarargs p, String label, int... rest) {
                  return "static";
                }
              }

              @GenerateLenses
              public record OtherBound(String name) {
                public static <T extends CharSequence> String name(T t) {
                  return "static";
                }
              }

              // Not Comparable, so the second bound turns it away.
              @GenerateLenses
              public record OtherSecondBound(String name) {
                public static <T extends Object & Comparable<T>> String name(T t) {
                  return "static";
                }
              }

              @GenerateLenses
              public record Private(String name) {
                private static String name(Private p) {
                  return "static";
                }
              }

              public interface Named {
                static String name(FromInterface f) {
                  return "static";
                }
              }

              @GenerateLenses
              public record FromInterface(String name) implements Named {}

              @GenerateLenses(targetPackage = "com.example.overload.elsewhere")
              public record ElsewherePackage(String name) {
                static String name(ElsewherePackage p) {
                  return "static";
                }
              }

              @GenerateLenses
              public record Instance(String name) {
                public String name(Instance other) {
                  return "static";
                }
              }

              // Already read through lambdas, and still compiled.
              @GenerateTraversals
              @GenerateFolds
              public record Roster(List<String> names) {
                public static List<String> names(Roster r) {
                  return List.of("static");
                }
              }
            }
            """);
    JavaFileObject externalPerson =
        source(
            PKG + ".ext.Person",
            """
            package com.example.overload.ext;

            public record Person(String name) {
              public static String name(Person p) {
                return "static";
              }
            }
            """);
    JavaFileObject contact =
        source(
            PKG + ".ext.Contact",
            """
            package com.example.overload.ext;

            public final class Contact {
              private final String name;

              public Contact(String name) {
                this.name = name;
              }

              public String getName() {
                return name;
              }

              public Contact withName(String name) {
                return new Contact(name);
              }

              public static String getName(Contact c) {
                return "static";
              }
            }
            """);
    // The static the getter's reference meets is inherited from a superclass.
    JavaFileObject base =
        source(
            PKG + ".ext.Base",
            """
            package com.example.overload.ext;

            public abstract class Base {
              public static String getTitle(Base b) {
                return "static";
              }
            }
            """);
    JavaFileObject titled =
        source(
            PKG + ".ext.Titled",
            """
            package com.example.overload.ext;

            public final class Titled extends Base {
              private final String title;

              public Titled(String title) {
                this.title = title;
              }

              public String getTitle() {
                return title;
              }

              public Titled withTitle(String title) {
                return new Titled(title);
              }
            }
            """);
    JavaFileObject imports =
        RuntimeCompilationHelper.packageInfo(
            PKG + ".app", PKG + ".ext.Person", PKG + ".ext.Contact", PKG + ".ext.Titled");
    JavaFileObject probes =
        source(
            PKG + ".Probes",
            """
            package com.example.overload;

            import com.example.overload.app.ContactLenses;
            import com.example.overload.app.TitledLenses;
            import com.example.overload.ext.Contact;
            import com.example.overload.ext.Person;
            import com.example.overload.ext.Titled;
            import java.util.List;
            import java.util.Optional;
            import org.higherkindedj.optics.Lens;

            public final class Probes {
              private Probes() {}

              private static final Records.Person ADA = new Records.Person("Ada");

              public static String lens() {
                return PersonLenses.name().get(ADA)
                    + "/"
                    + PersonLenses.name().set("Grace", ADA).name();
              }

              public static String focus() {
                return PersonFocus.name().get(ADA)
                    + "/"
                    + PersonFocus.name().set("Grace", ADA).name();
              }

              public static String getter() {
                return PersonGetters.name().get(ADA);
              }

              public static String setter() {
                return PersonSetters.name().set("Grace", ADA).name();
              }

              public static String focusOptional() {
                Records.Tagged tagged = new Records.Tagged(Optional.of("Ada"), List.of());
                return TaggedFocus.tag().getOptional(tagged).orElseThrow()
                    + "/"
                    + TaggedFocus.tag().set("Grace", tagged).tag().orElseThrow();
              }

              public static String focusList() {
                Records.Tagged tagged = new Records.Tagged(Optional.empty(), List.of("Ada"));
                return TaggedFocus.labels().getAll(tagged).getFirst()
                    + "/"
                    + TaggedFocus.labels().setAll("Grace", tagged).labels().getFirst();
              }

              public static String focusOptionalInstance() {
                Records.Noted noted = new Records.Noted(Optional.of("Ada"), List.of());
                return NotedFocus.note().getOptional(noted).orElseThrow()
                    + "/"
                    + NotedFocus.note().set("Grace", noted).note().orElseThrow();
              }

              public static String focusListStatic() {
                Records.Noted noted = new Records.Noted(Optional.empty(), List.of("Ada"));
                return NotedFocus.lines().getAll(noted).getFirst()
                    + "/"
                    + NotedFocus.lines().setAll("Grace", noted).lines().getFirst();
              }

              public static String focusWildcardList() {
                Records.Ranged ranged = new Records.Ranged(List.of(1, 2), Optional.empty());
                return RangedFocus.values().getAll(ranged)
                    + "/"
                    + RangedFocus.values().setAll(7, ranged).values();
              }

              public static String focusWildcardOptional() {
                Records.Ranged ranged = new Records.Ranged(List.of(), Optional.of(3));
                return RangedFocus.best().getOptional(ranged).orElseThrow()
                    + "/"
                    + RangedFocus.best().set(4, ranged).best().orElseThrow();
              }

              public static String focusNullableWildcard() {
                Records.Typed typed = new Records.Typed(String.class);
                return TypedFocus.type().getOptional(typed).orElseThrow().getSimpleName()
                    + "/"
                    + TypedFocus.type().set(Integer.class, typed).type().getSimpleName();
              }

              public static String navigatorWildcard() {
                Records.Crate crate =
                    new Records.Crate(
                        Optional.of(new Records.Inner("Ada")), List.of(new Records.Inner("Ada")));
                return CrateFocus.item().value().getOptional(crate).orElseThrow()
                    + "/"
                    + CrateFocus.item().value().set("Grace", crate).item().orElseThrow().value()
                    + "/"
                    + CrateFocus.all().value().getAll(crate)
                    + "/"
                    + CrateFocus.all().value().setAll("Grace", crate).all().getFirst().value();
              }

              public static String navigator() {
                Records.Outer outer =
                    new Records.Outer(new Records.Inner("Ada"), Optional.empty());
                return OuterFocus.inner().value().get(outer)
                    + "/"
                    + OuterFocus.inner().value().set("Grace", outer).inner().value();
              }

              public static String navigatorOptional() {
                Records.Outer outer =
                    new Records.Outer(new Records.Inner(""), Optional.of(new Records.Inner("Ada")));
                return OuterFocus.spare().value().getOptional(outer).orElseThrow()
                    + "/"
                    + OuterFocus.spare().value().set("Grace", outer).spare().orElseThrow().value();
              }

              public static String navigatorOptionalInstance() {
                Records.Shelf shelf =
                    new Records.Shelf(Optional.of(new Records.Inner("Ada")), new Records.Inner(""));
                return ShelfFocus.top().value().getOptional(shelf).orElseThrow()
                    + "/"
                    + ShelfFocus.top().value().set("Grace", shelf).top().orElseThrow().value();
              }

              public static String primitive() {
                Records.Count count = new Records.Count(3);
                return CountLenses.count().get(count)
                    + "/"
                    + CountFocus.count().set(4, count).count();
              }

              public static String generic() {
                Records.Box<String> box = new Records.Box<>("Ada");
                Lens<Records.Box<String>, String> lens = BoxLenses.value();
                return lens.get(box) + "/" + BoxFocus.<String>value().set("Grace", box).value();
              }

              public static String importedRecord() {
                // Qualified: this package's own PersonLenses is the one for Records.Person.
                Person ada = new Person("Ada");
                return com.example.overload.app.PersonLenses.name().get(ada)
                    + "/"
                    + com.example.overload.app.PersonLenses.name().set("Grace", ada).name();
              }

              public static String importedWither() {
                Contact ada = new Contact("Ada");
                return ContactLenses.name().get(ada)
                    + "/"
                    + ContactLenses.name().set("Grace", ada).getName();
              }

              public static String importedWitherInheritedStatic() {
                Titled ada = new Titled("Ada");
                return TitledLenses.title().get(ada)
                    + "/"
                    + TitledLenses.title().set("Grace", ada).getTitle();
              }

              public static Lens<Records.Person, String> personLens() {
                return PersonLenses.name();
              }

              public static Records.Person ada() {
                return ADA;
              }
            }
            """);
    Compilation compilation =
        javac()
            .withProcessors(
                new LensProcessor(),
                new FocusProcessor(),
                new GetterProcessor(),
                new SetterProcessor(),
                new TraversalProcessor(),
                new FoldProcessor(),
                new ImportOpticsProcessor(),
                new CompanionAnnotationProcessor())
            .withOptions("-Xlint:all", "-Werror")
            .compile(records, externalPerson, contact, base, titled, imports, probes);
    assertThat(compilation).succeeded();
    compiled = new RuntimeCompilationHelper.CompiledResult(compilation);
  }

  private static String generated(String className) throws IOException {
    return compiled
        .compilation()
        .generatedSourceFile(className)
        .orElseThrow()
        .getCharContent(true)
        .toString();
  }

  @ParameterizedTest(name = "{0}")
  @CsvSource({
    "lens, Ada/Grace",
    "focus, Ada/Grace",
    "getter, Ada",
    "setter, Grace",
    "focusOptional, Ada/Grace",
    "focusList, Ada/Grace",
    "focusOptionalInstance, Ada/Grace",
    "focusListStatic, Ada/Grace",
    "navigator, Ada/Grace",
    "navigatorOptional, Ada/Grace",
    "navigatorOptionalInstance, Ada/Grace",
    "focusWildcardList, '[1, 2]/[7, 7]'",
    "focusWildcardOptional, 3/4",
    "focusNullableWildcard, String/Integer",
    "navigatorWildcard, Ada/Grace/[Ada]/Grace",
    "primitive, 3/4",
    "generic, Ada/Grace",
    "importedRecord, Ada/Grace",
    "importedWither, Ada/Grace",
    "importedWitherInheritedStatic, Ada/Grace"
  })
  @DisplayName("each generated optic reads and sets through the accessor, never the other method")
  void everyGeneratorReadsThroughTheAccessor(String probe, String expected)
      throws ReflectiveOperationException {
    assertThat(compiled.invokeStatic(PKG + ".Probes", probe)).isEqualTo(expected);
  }

  @ParameterizedTest(name = "{0}")
  @CsvSource({
    "PersonLenses, Records.Person",
    "PersonGetters, Records.Person",
    "PersonSetters, Records.Person",
    "PersonFocus, Records.Person",
    "ByObjectLenses, Records.ByObject",
    "ByVarargsLenses, Records.ByVarargs",
    "ByLeadingParameterLenses, Records.ByLeadingParameter",
    "ByTypeVariableLenses, Records.ByTypeVariable",
    "ByInterfaceLenses, Records.ByInterface",
    "ByEveryBoundLenses, Records.ByEveryBound",
    "ByPackageLenses, Records.ByPackage",
    "CountLenses, Records.Count",
    "BoxLenses, Records.Box<T>",
    "app.PersonLenses, Person",
    "app.ContactLenses, Contact",
    "app.TitledLenses, Titled"
  })
  @DisplayName("a static method one argument of the type can be passed to is met with a lambda")
  void aStaticThatTakesTheTypeIsMetWithALambda(String className, String typeName)
      throws IOException {
    assertThat(generated(PKG + "." + className))
        .contains("(" + typeName + " source) -> source.")
        .doesNotContain(typeName + "::");
  }

  @ParameterizedTest(name = "{0}")
  @CsvSource({
    "OtherTypeLenses, Records.OtherType::name",
    "TwoParametersLenses, Records.TwoParameters::name",
    "TwoBeforeVarargsLenses, Records.TwoBeforeVarargs::name",
    "OtherBoundLenses, Records.OtherBound::name",
    "OtherSecondBoundLenses, Records.OtherSecondBound::name",
    "PrivateLenses, Records.Private::name",
    "FromInterfaceLenses, Records.FromInterface::name",
    "elsewhere.ElsewherePackageLenses, Records.ElsewherePackage::name",
    "InstanceLenses, Records.Instance::name"
  })
  @DisplayName(
      "a method no argument of the type can be passed to, or the generated class cannot call,"
          + " keeps the reference")
  void aMethodThatCannotTakeTheTypeKeepsTheReference(String className, String reference)
      throws IOException {
    assertThat(generated(PKG + "." + className))
        .contains("Lens.of(" + reference + ",")
        .doesNotContain("source) -> source.");
  }

  @Test
  @DisplayName(
      "a widened path names its lens's type arguments beside another method of the accessor's"
          + " name, and keeps the reference unless a static takes the type")
  void aWidenedPathNamesItsTypeArgumentsBesideAnOverload() throws IOException {
    assertThat(generated(PKG + ".NotedFocus"))
        .contains("Lens.<Records.Noted, Optional<String>>of(Records.Noted::note,")
        .contains("Lens.<Records.Noted, List<String>>of(Records.Noted::lines,");
    assertThat(generated(PKG + ".TaggedFocus"))
        .contains(
            "Lens.<Records.Tagged, Optional<String>>of((Records.Tagged source) -> source.tag(),");
    assertThat(generated(PKG + ".RangedFocus"))
        .contains(
            "Lens.<Records.Ranged, List<? extends Number>>of((Records.Ranged source) ->"
                + " source.values(),")
        .contains("Lens.<Records.Ranged, Optional<? extends Number>>of(Records.Ranged::best,");
    assertThat(generated(PKG + ".ShelfFocus"))
        .contains("Lens.<Records.Shelf, Optional<Records.Inner>>of(Records.Shelf::top,");
  }

  @Test
  @DisplayName(
      "a path with no other method of the accessor's name, widened or plain, keeps Lens.of and"
          + " the reference, and so does a plain one beside a method that cannot take the type")
  void aPathWithNoOverloadKeepsTheReference() throws IOException {
    assertThat(generated(PKG + ".InnerFocus")).contains("Lens.of(Records.Inner::value,");
    assertThat(generated(PKG + ".UnsharedFocus"))
        .contains("Lens.of(Records.Unshared::note,")
        .contains("Lens.of(Records.Unshared::lines,");
    assertThat(generated(PKG + ".ShelfFocus")).contains("Lens.of(Records.Shelf::bottom,");
  }

  @Test
  @DisplayName("the lens read through a lambda obeys the lens laws")
  @SuppressWarnings("unchecked") // the probe hands back the generated lens as Object
  void lensLawsHold() throws ReflectiveOperationException {
    LensLaws.assertLensLaws(
        (Lens<Object, Object>) compiled.invokeStatic(PKG + ".Probes", "personLens"),
        compiled.invokeStatic(PKG + ".Probes", "ada"),
        "Grace",
        "Hopper");
  }
}
