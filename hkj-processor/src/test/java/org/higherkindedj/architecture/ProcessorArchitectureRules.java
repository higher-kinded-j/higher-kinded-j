// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static org.assertj.core.api.Assertions.assertThat;
import static org.higherkindedj.optics.processing.GeneratorTestHelper.processorModule;

import com.google.auto.service.AutoService;
import com.palantir.javapoet.JavaFile;
import com.tngtech.archunit.core.domain.JavaAccess;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.domain.JavaCodeUnit;
import com.tngtech.archunit.core.domain.JavaField;
import com.tngtech.archunit.core.domain.JavaMember;
import com.tngtech.archunit.core.domain.JavaModifier;
import com.tngtech.archunit.core.domain.JavaType;
import com.tngtech.archunit.core.domain.Source;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;
import java.io.IOException;
import java.io.InputStream;
import java.io.PrintStream;
import java.io.UncheckedIOException;
import java.lang.classfile.ClassFile;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeModel;
import java.lang.classfile.Instruction;
import java.lang.classfile.Label;
import java.lang.classfile.MethodModel;
import java.lang.classfile.Opcode;
import java.lang.classfile.TypeKind;
import java.lang.classfile.instruction.ArrayLoadInstruction;
import java.lang.classfile.instruction.FieldInstruction;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.classfile.instruction.LabelTarget;
import java.lang.classfile.instruction.LoadInstruction;
import java.lang.classfile.instruction.LocalVariable;
import java.lang.classfile.instruction.TypeCheckInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.module.ModuleDescriptor;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import java.util.stream.StreamSupport;
import javax.annotation.processing.AbstractProcessor;
import javax.annotation.processing.Filer;
import javax.lang.model.element.Element;
import javax.lang.model.element.RecordComponentElement;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.util.Elements;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Architecture rules enforcing annotation processor patterns.
 *
 * <p>These rules ensure processors follow consistent patterns:
 *
 * <ul>
 *   <li>Processor classes must extend AbstractProcessor
 *   <li>Processor classes must be annotated with @AutoService
 *   <li>Processor naming conventions are followed
 *   <li>SPI interfaces are properly structured
 * </ul>
 */
@DisplayName("Processor Architecture Rules")
class ProcessorArchitectureRules {

  private static final String BASE_PACKAGE = "org.higherkindedj";

  /** The lookup arm that carries a generator whose widening cannot be written. */
  private static final String REFUSED_LOOKUP =
      "org.higherkindedj.optics.processing.WideningAnalysis$SpiLookup$Refused";

  /**
   * The methods that may read a refused generator, to ask what it would have done rather than to
   * widen with it: the analysis's walk reads its cardinality, to tell a container it would have
   * stepped into from one it leaves alone.
   */
  private static final Set<String> REFUSED_GENERATOR_READERS = Set.of("collectSpi");

  private static JavaClasses classes;

  @BeforeAll
  static void setup() {
    classes =
        new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
            .importPackages(BASE_PACKAGE);
  }

  @Test
  @DisplayName("production code must use an explicit locale")
  void productionCodeMustUseAnExplicitLocale() {
    noClasses()
        .should()
        .callMethod(String.class, "format", String.class, Object[].class)
        .orShould()
        .callMethod(String.class, "formatted", Object[].class)
        .orShould()
        .callMethod(String.class, "toLowerCase")
        .orShould()
        .callMethod(String.class, "toUpperCase")
        .orShould()
        .callMethod(PrintStream.class, "printf", String.class, Object[].class)
        .orShould()
        .callMethod(PrintStream.class, "format", String.class, Object[].class)
        .because("library code must pass Locale.ROOT rather than use the default locale")
        .check(classes);
  }

  /**
   * Processor classes must extend AbstractProcessor.
   *
   * <p>All annotation processors should extend the standard AbstractProcessor class.
   */
  @Test
  @DisplayName("Processor classes should extend AbstractProcessor")
  void processor_classes_should_extend_abstract_processor() {
    classes()
        .that()
        .haveSimpleNameEndingWith("Processor")
        .and()
        .resideInAPackage("..processing..")
        .and()
        .areNotInterfaces()
        .should()
        .beAssignableTo(AbstractProcessor.class)
        .allowEmptyShould(true)
        .check(classes);
  }

  /**
   * Processor classes should follow naming convention.
   *
   * <p>Processors should be named {Feature}Processor (e.g., LensProcessor, PrismProcessor).
   */
  @Test
  @DisplayName("Classes extending AbstractProcessor should end with 'Processor'")
  void abstract_processor_subclasses_should_end_with_processor() {
    classes()
        .that()
        .areAssignableTo(AbstractProcessor.class)
        .and()
        .areNotInterfaces()
        .and()
        .doNotHaveSimpleName("AbstractProcessor")
        .should()
        .haveSimpleNameEndingWith("Processor")
        .allowEmptyShould(true)
        .check(classes);
  }

  /**
   * Processors should be in the processing package.
   *
   * <p>All annotation processors should reside in the optics.processing package.
   */
  @Test
  @DisplayName("Processors should reside in processing package")
  void processors_should_be_in_processing_package() {
    classes()
        .that()
        .areAssignableTo(AbstractProcessor.class)
        .and()
        .areNotInterfaces()
        .and()
        .doNotHaveSimpleName("AbstractProcessor")
        .should()
        .resideInAPackage("..optics.processing..")
        .allowEmptyShould(true)
        .check(classes);
  }

  /**
   * SPI interfaces should be in the spi sub-package.
   *
   * <p>Service Provider Interfaces should be isolated in their own package.
   */
  @Test
  @DisplayName("SPI interfaces should be in spi package")
  void spi_interfaces_should_be_in_spi_package() {
    classes()
        .that()
        .haveSimpleNameEndingWith("Generator")
        .and()
        .areInterfaces()
        .should()
        .resideInAPackage("..spi..")
        .allowEmptyShould(true)
        .check(classes);
  }

  /**
   * The module exports only what a generator plugin compiles against.
   *
   * <p>A public type in an exported package is released API: a plugin may name it, so every change
   * to it is a question for the upgrade notes. The module exports the SPI a plugin implements, the
   * base class it may extend, and the helpers that name a type the way the built-in generators do.
   * A helper only hkj's own processors call belongs in {@code internal}, which the module does not
   * export, and the service loader reaches a processor through {@code provides}, which needs no
   * export. Every type an exported package declares is listed, a package-private one too, so that
   * none can carry a member a plugin reaches by inheritance. Comparing the exports and their types
   * with these lists, rather than forbidding the rest, also fails the rule if one it names is
   * renamed.
   */
  @Test
  @DisplayName("The module should export only what a generator plugin compiles against")
  void the_module_should_export_only_what_a_generator_plugin_compiles_against() {
    Map<String, Set<String>> declared =
        StreamSupport.stream(classes.spliterator(), false)
            .filter(javaClass -> PLUGIN_API.containsKey(javaClass.getPackageName()))
            .filter(JavaClass::isTopLevelClass)
            .collect(
                Collectors.groupingBy(
                    JavaClass::getPackageName,
                    Collectors.mapping(JavaClass::getSimpleName, Collectors.toSet())));

    assertThat(exportedPackages(processorModule()))
        .as(
            "export a package only for what a generator plugin compiles against, and list it in"
                + " PLUGIN_API")
        .isEqualTo(PLUGIN_API.keySet());
    assertThat(declared)
        .as(
            "declare a type only hkj's own processors use in "
                + PROCESSING
                + "internal, which the module does not export; list a type a generator plugin"
                + " compiles against in PLUGIN_API")
        .isEqualTo(PLUGIN_API);
  }

  /**
   * What the module exports names only types it exports.
   *
   * <p>A plugin can call a method whose signature names a type from a package the module does not
   * export, but cannot write that type: the method is half usable, and the type half released.
   * javac's {@code -Xlint:exports} reports such a type, but under the same key it reports each
   * javapoet type the SPI names, since javapoet is an automatic module the module cannot require
   * transitively. Collecting the module's own types the exports name, rather than forbidding the
   * rest, also fails the rule if it stops seeing the ones a member names.
   */
  @Test
  @DisplayName("What the module exports should name only types it exports")
  void what_the_module_exports_should_name_only_types_it_exports() {
    ModuleDescriptor module = processorModule();
    Set<String> exported = exportedPackages(module);
    List<Named> named =
        StreamSupport.stream(classes.spliterator(), false)
            .filter(javaClass -> exported.contains(javaClass.getPackageName()))
            .filter(ProcessorArchitectureRules::isVisibleOutsideItsPackage)
            .flatMap(ProcessorArchitectureRules::typesNamedBySignaturesOf)
            .filter(name -> module.packages().contains(name.type().getPackageName()))
            .toList();

    assertThat(named)
        .as("the rule reads members' signatures: ProcessorUtils' suppression methods take Lint")
        .anyMatch(
            name ->
                name.where().startsWith(PROCESSING + "util.ProcessorUtils.")
                    && name.type().getName().equals(PROCESSING + "util.Lint"));
    assertThat(
            named.stream()
                .filter(name -> !exported.contains(name.type().getPackageName()))
                .map(name -> name.where() + " names " + name.type().getName())
                .distinct()
                .sorted())
        .as(
            "a plugin cannot write a type from a package the module does not export; make the"
                + " member non-public, or move the type to an exported package and list it in"
                + " PLUGIN_API")
        .isEmpty();
  }

  /**
   * Processors should not have mutable instance fields.
   *
   * <p>Annotation processors should be stateless to ensure thread safety.
   */
  @Test
  @DisplayName("Processors should not have mutable instance fields")
  void processors_should_not_have_mutable_instance_fields() {
    classes()
        .that()
        .areAssignableTo(AbstractProcessor.class)
        .and()
        .areNotInterfaces()
        .and()
        .doNotHaveSimpleName("AbstractProcessor")
        .should(haveOnlyFinalOrStaticFields())
        .allowEmptyShould(true)
        .check(classes);
  }

  /**
   * Processors should be public.
   *
   * <p>Annotation processors need to be public to be discovered by the service loader.
   */
  @Test
  @DisplayName("Processors should be public classes")
  void processors_should_be_public() {
    classes()
        .that()
        .areAssignableTo(AbstractProcessor.class)
        .and()
        .areNotInterfaces()
        .and()
        .doNotHaveSimpleName("AbstractProcessor")
        .should()
        .bePublic()
        .allowEmptyShould(true)
        .check(classes);
  }

  /**
   * Processors must be annotated with @AutoService.
   *
   * <p>{@code @AutoService} writes the {@code META-INF/services} entry javac's processor path
   * reads, and the tests that hold {@code module-info} and Gradle's incremental registration to
   * that file start from it, so a processor without it is registered nowhere and generates nothing.
   */
  @Test
  @DisplayName("Processors should be annotated with @AutoService")
  void processors_should_be_annotated_with_auto_service() {
    classes()
        .that()
        .areAssignableTo(AbstractProcessor.class)
        .and()
        .areNotInterfaces()
        .and()
        .doNotHaveModifier(JavaModifier.ABSTRACT)
        .should()
        .beAnnotatedWith(AutoService.class)
        .check(classes);
  }

  /**
   * Processors should not depend on runtime HKT implementations.
   *
   * <p>Processors should only depend on the API module, not specific implementations.
   */
  @Test
  @DisplayName("Processors should not depend on HKT runtime implementations")
  void processors_should_not_depend_on_hkt_implementations() {
    noClasses()
        .that()
        .areAssignableTo(AbstractProcessor.class)
        .should()
        .dependOnClassesThat()
        .resideInAnyPackage("..hkt.maybe..", "..hkt.either..", "..hkt.trymonad..")
        .allowEmptyShould(true)
        .check(classes);
  }

  /**
   * Generator interfaces should define required methods.
   *
   * <p>SPI generators should have supports() and generate*() methods.
   */
  @Test
  @DisplayName("Generator interfaces should have supports method")
  void generator_interfaces_should_have_supports_method() {
    classes()
        .that()
        .haveSimpleNameEndingWith("Generator")
        .and()
        .areInterfaces()
        .should(haveMethodNamed("supports"))
        .allowEmptyShould(true)
        .check(classes);
  }

  /**
   * A refused generator widens nothing.
   *
   * <p>A generator widens by handing the path an optic instance whose type arguments javac infers
   * from the field type, which a raw or wildcard-carrying container gives it no way to do (#718).
   * The SPI lookup classifies such a container as refused instead of handing out the bare
   * generator, so no site widens it by accident; what is left to guard is a site reaching into the
   * refused arm for the generator anyway. The two that may read it ask what the generator would
   * have done, never what it would emit.
   */
  @Test
  @DisplayName("A refused generator should widen nothing")
  void a_refused_generator_should_widen_nothing() {
    classes()
        .that()
        .resideInAPackage("..processing..")
        .should(readRefusedGeneratorsOnlyFrom(REFUSED_GENERATOR_READERS))
        .allowEmptyShould(true)
        .check(classes);
  }

  /**
   * The refused-generator rule sees the readers it exempts.
   *
   * <p>That rule is keyed on a nested type's name and an accessor's, so renaming either would let
   * it pass with nothing to check. The two readers it allows are known, and it must find exactly
   * them.
   */
  @Test
  @DisplayName("The refused-generator rule should see its readers")
  void the_refused_generator_rule_should_see_its_readers() {
    Set<String> readers =
        StreamSupport.stream(classes.spliterator(), false)
            .flatMap(ProcessorArchitectureRules::callsAndReferencesFrom)
            .filter(access -> access.getTarget().getOwner().getName().equals(REFUSED_LOOKUP))
            .filter(access -> access.getTarget().getName().equals("generator"))
            .map(access -> access.getOrigin().getName())
            .collect(Collectors.toSet());

    assertThat(readers).isEqualTo(REFUSED_GENERATOR_READERS);
  }

  /**
   * Every generator choice must come from the registry.
   *
   * <p>{@code GeneratorRegistry} is the one place that reads {@code supports()} and {@code
   * priority()}, which is what makes priority mean the same thing on every route
   * ({@code @GenerateFocus}, {@code @GenerateTraversals}, {@code @ImportOptics}). A site looping
   * over generators itself would reintroduce first-match resolution, where a {@code
   * PRIORITY_OVERRIDE} provider wins or loses by where its {@code META-INF/services} entry lands
   * (#774).
   */
  @Test
  @DisplayName("Generator selection should go through the registry")
  void generator_selection_should_go_through_the_registry() {
    classes()
        .that()
        .resideInAPackage("..processing..")
        .should(chooseSpiGeneratorsOnlyFromTheRegistry())
        .allowEmptyShould(true)
        .check(classes);
  }

  /**
   * The registry answers only the route lookups.
   *
   * <p>The Focus route's lookup classifies what it finds (#718), so a site reading a generator
   * straight from {@code GeneratorRegistry.generatorFor} would hold a bare one for a raw or
   * wildcard-carrying container and could widen it into source that cannot compile. That lookup and
   * the two non-widening route sites are the only permitted readers.
   */
  @Test
  @DisplayName("Registry reads should stay behind the route lookups")
  void registry_reads_should_stay_behind_the_route_lookups() {
    classes()
        .that()
        .resideInAPackage("..processing..")
        .should(readTheRegistryOnlyFrom(REGISTRY_READERS))
        .allowEmptyShould(true)
        .check(classes);
  }

  /**
   * The analysis reports a generator conflict from the declaration pass only.
   *
   * <p>{@code WideningAnalysis.analyseDeclaration} reports each equal-priority generator conflict
   * its walk meets against the component, so each further caller would report the same conflict
   * again. The processor's one pass over a record's components asks it once for each component:
   * {@code FocusProcessor.generateFocusFile} for a static Focus method, and through {@code
   * NavigatorClassGenerator.createNavigatorMethod} for a component a navigator method takes. Every
   * other walk asks {@code analyse}, which reports nothing. Collecting the callers of each step
   * rather than forbidding the rest also fails the rule if it stops seeing the ones it allows.
   */
  @Test
  @DisplayName("The reporting analysis should run only from the declaration pass")
  void the_reporting_analysis_should_run_only_from_the_declaration_pass() {
    assertThat(callersOf(WIDENING_ANALYSIS, "analyseDeclaration"))
        .as(
            "ask WideningAnalysis.analyse, which reports nothing, so that a generator conflict is"
                + " reported once for each component")
        .isEqualTo(
            Set.of("FocusProcessor.generateFocusFile", "NavigatorClassGenerator.declaredWidening"));
    assertThat(callersOf(NAVIGATOR_CLASS_GENERATOR, "declaredWidening"))
        .as("declaredWidening reports, so only the navigator method the declaration pass asks for")
        .isEqualTo(Set.of("NavigatorClassGenerator.createNavigatorMethod"));
    assertThat(callersOf(NAVIGATOR_CLASS_GENERATOR, "createNavigatorMethod"))
        .as("createNavigatorMethod reports, so only the declaration pass may ask for it")
        .isEqualTo(Set.of("FocusProcessor.generateFocusFile"));
  }

  /**
   * Every route reads one answer to whether a container is ordered by a wildcard.
   *
   * <p>A sorted container is rebuilt with the source's comparator, and a wildcard where it is
   * ordered leaves that rebuild untypeable, so {@code GeneratorRegistry.ordersByWildcard} decides
   * which components are refused a traversal. {@code @GenerateTraversals} asks it from {@code
   * createTraversal}, {@code @ImportOptics} from {@code getFocusType}, and the Focus route from
   * {@code spiLookup}, which records the answer on a refused lookup for the fix line to read. A
   * route asking the generator's ordered index itself could disagree with the others; collecting
   * the callers also fails the rule if it stops seeing the ones it allows.
   */
  @Test
  @DisplayName("Every route should read the ordered-by-wildcard answer from the registry")
  void every_route_should_read_the_ordered_by_wildcard_answer_from_the_registry() {
    assertThat(callersOf(GENERATOR_REGISTRY, "ordersByWildcard"))
        .isEqualTo(
            Set.of(
                "TraversalProcessor.createTraversal",
                "ExternalLensGenerator.getFocusType",
                "WideningAnalysis.spiLookup"));
    assertThat(callersOf(TRAVERSABLE_GENERATOR, "getOrderedTypeArgumentIndex"))
        .as("ask GeneratorRegistry.ordersByWildcard, which every route reads")
        .isEqualTo(Set.of("GeneratorRegistry.ordersByWildcard"));
    assertThat(callersOf(TRAVERSABLE_GENERATOR, "supportsWildcardOrderedTypeArgument"))
        .as("ask GeneratorRegistry.ordersByWildcard, which every route reads")
        .isEqualTo(Set.of("GeneratorRegistry.ordersByWildcard"));
  }

  /**
   * Every route writes a traversal body through {@code TraversalBodies}.
   *
   * <p>{@code TraversalBodies.modifyF} writes a null check before a generator's body for a
   * component declared nullable, and the SPI promises each generator that such a component reaches
   * its body non-null. A route calling {@code generateModifyF} itself would hand a generator the
   * null it was promised it would not see. {@code @GenerateTraversals} and {@code @ImportOptics}
   * each reach it from their {@code createTraversal}. A generator calling another form of its own,
   * as the SPI's defaults do, is not a route. Collecting the callers also fails the rule if it
   * stops seeing the ones it allows.
   */
  @Test
  @DisplayName("Every route should write a traversal body through TraversalBodies")
  void every_route_should_write_a_traversal_body_through_traversal_bodies() {
    assertThat(
            StreamSupport.stream(classes.spliterator(), false)
                .flatMap(ProcessorArchitectureRules::callsAndReferencesFrom)
                .filter(
                    access -> access.getTarget().getOwner().isAssignableTo(TRAVERSABLE_GENERATOR))
                .filter(access -> access.getTarget().getName().equals("generateModifyF"))
                .filter(access -> !access.getOriginOwner().isAssignableTo(TRAVERSABLE_GENERATOR))
                .map(
                    access ->
                        access.getOriginOwner().getSimpleName()
                            + "."
                            + access.getOrigin().getName())
                .collect(Collectors.toSet()))
        .as("write the body through TraversalBodies.modifyF, which checks a nullable component")
        .isEqualTo(Set.of("TraversalBodies.modifyF"));
    assertThat(callersOf(TRAVERSAL_BODIES, "modifyF"))
        .isEqualTo(
            Set.of("TraversalProcessor.createTraversal", "ExternalLensGenerator.createTraversal"));
  }

  /**
   * Every processor loads the generators through the registry.
   *
   * <p>{@code GeneratorRegistry.load} loads the generators once per compilation, through its {@code
   * discover}, which reports a plugin that cannot be loaded and loads the rest. A site loading them
   * through {@code ServiceLoader} itself would let one broken plugin on the processor path stop
   * every compilation with an uncaught exception, as a plugin built against an earlier release that
   * overrides a built-in's final form would. Collecting the callers also fails the rule if it stops
   * seeing the ones it allows.
   */
  @Test
  @DisplayName("Every processor should load the generators through the registry")
  void every_processor_should_load_the_generators_through_the_registry() {
    assertThat(callersOf(GENERATOR_REGISTRY, "load"))
        .isEqualTo(
            Set.of("FocusProcessor.init", "ImportOpticsProcessor.init", "TraversalProcessor.init"));
    // The optics processors' own ServiceLoader calls; the effect-path registry in hkj-core loads a
    // service of its own.
    assertThat(
            StreamSupport.stream(classes.spliterator(), false)
                .filter(
                    javaClass ->
                        javaClass
                            .getPackageName()
                            .startsWith("org.higherkindedj.optics.processing"))
                .flatMap(ProcessorArchitectureRules::callsAndReferencesFrom)
                .filter(access -> access.getTarget().getOwner().getName().equals(SERVICE_LOADER))
                .filter(access -> access.getTarget().getName().equals("load"))
                .map(
                    access ->
                        access.getOriginOwner().getSimpleName()
                            + "."
                            + access.getOrigin().getName())
                .collect(Collectors.toSet()))
        .as("load the generators through GeneratorRegistry.load, which reports a broken plugin")
        .isEqualTo(Set.of("GeneratorRegistry.discover"));
  }

  /**
   * Only the guarded lookup asks which file an element was read from.
   *
   * <p>{@code Elements.getFileObjectOf} is a default method that throws unless the compiler
   * overrides it, as javac does, so a processor calling it directly aborts the compilation wherever
   * it is left unsupported. {@code ProcessorUtils.fileOf} is the one caller, answering with no file
   * where the compiler cannot place one, and every question about an element's file goes through
   * the guarded questions built on it: {@code compiledFromSource}, {@code readFromClassFile},
   * {@code ofThisSourceSet} and {@code keepsParameterNames}. Collecting the callers rather than
   * forbidding the rest also fails the rule if it stops seeing the one caller it allows.
   */
  @Test
  @DisplayName("Only the guarded lookup should ask which file an element was read from")
  void only_the_guarded_lookup_should_ask_which_file_an_element_was_read_from() {
    Set<String> askers =
        StreamSupport.stream(classes.spliterator(), false)
            .flatMap(ProcessorArchitectureRules::callsAndReferencesFrom)
            .filter(access -> access.getTarget().getOwner().isAssignableTo(Elements.class))
            .filter(access -> access.getTarget().getName().equals("getFileObjectOf"))
            .map(
                access ->
                    access.getOriginOwner().getSimpleName() + "." + access.getOrigin().getName())
            .collect(Collectors.toSet());

    assertThat(askers)
        .as(
            "call ProcessorUtils.compiledFromSource, readFromClassFile, ofThisSourceSet or"
                + " keepsParameterNames instead, which answer for an element the compiler cannot"
                + " place")
        .isEqualTo(Set.of("ProcessorUtils.fileOf"));
  }

  /**
   * Only the shared lookup reads a record component's accessor.
   *
   * <p>For a record read from its class file, {@code RecordComponentElement.getAccessor()} can
   * return a bridge method when the accessor implements an interface method with another erased
   * return type, losing whatever an explicit accessor declares inside its own return type. {@code
   * ProcessorUtils.accessorOf} reads the accessor from the record's enclosed elements, which omit
   * bridges, and falls back to {@code getAccessor()} only where javac hides the record's members.
   * Collecting the callers rather than forbidding the rest also fails the rule if it stops seeing
   * the one caller it allows.
   */
  @Test
  @DisplayName("Only ProcessorUtils.accessorOf should read a record component's accessor")
  void only_processor_utils_should_read_a_record_components_accessor() {
    Set<String> askers =
        StreamSupport.stream(classes.spliterator(), false)
            .flatMap(ProcessorArchitectureRules::callsAndReferencesFrom)
            .filter(
                access ->
                    access.getTarget().getOwner().isAssignableTo(RecordComponentElement.class))
            .filter(access -> access.getTarget().getName().equals("getAccessor"))
            .map(
                access ->
                    access.getOriginOwner().getSimpleName() + "." + access.getOrigin().getName())
            .collect(Collectors.toSet());

    assertThat(askers)
        .as(
            "call ProcessorUtils.accessorOf instead, which skips bridge methods on records read"
                + " from class files")
        .isEqualTo(Set.of("ProcessorUtils.accessorOf"));
  }

  /**
   * Only the shared writer writes a generated file.
   *
   * <p>javac's Filer refuses a name a source of the compilation declares, in words that name no
   * generator, and writes over a class it reads from a class file, as Gradle's incremental build
   * reads a hand-written class it did not recompile. {@code GeneratedNames} refuses both before
   * writing, with one message in both builds, and words a failed write as what it is; a processor
   * writing through the Filer itself would skip both. Collecting the callers rather than forbidding
   * the rest also fails the rule if it stops seeing the one caller it allows.
   */
  @Test
  @DisplayName("Only GeneratedNames should write a generated file")
  void only_generated_names_should_write_a_generated_file() {
    Set<String> filerMethods = Set.of("createSourceFile", "createClassFile", "createResource");
    Set<String> writers =
        StreamSupport.stream(classes.spliterator(), false)
            .flatMap(ProcessorArchitectureRules::callsAndReferencesFrom)
            .filter(
                access ->
                    (access.getTarget().getOwner().isAssignableTo(Filer.class)
                            && filerMethods.contains(access.getTarget().getName()))
                        || (access.getTarget().getOwner().isAssignableTo(JavaFile.class)
                            && access.getTarget().getName().startsWith("writeTo")
                            // writeTo(Appendable) renders the source into a string.
                            && !access.getTarget().getFullName().contains("Appendable")))
            .map(access -> access.getOriginOwner().getSimpleName())
            .collect(Collectors.toSet());

    assertThat(writers)
        .as(
            "write through GeneratedNames.write, writeAll or writeSources, which refuse a name a"
                + " class no HKJ generator wrote already has")
        .isEqualTo(Set.of("GeneratedNames"));
  }

  /**
   * Only the shared check asks whether generated code can name a type.
   *
   * <p>A processor that asks {@code ProcessorUtils.firstUnreachableIn} itself writes its own
   * refusal, and the refusals drift apart: one names the type where a class enclosing it is what
   * hides it, another offers a move no package can make. {@code Reachability} asks for every
   * processor, with one message and one fix line naming the class to change. Collecting the callers
   * rather than forbidding the rest also fails the rule if it stops seeing the ones it allows.
   */
  @Test
  @DisplayName(
      "Only the shared reachability check should ask whether generated code can name a type")
  void only_the_shared_reachability_check_should_ask_whether_generated_code_can_name_a_type() {
    Set<String> askers =
        StreamSupport.stream(classes.spliterator(), false)
            .flatMap(ProcessorArchitectureRules::callsAndReferencesFrom)
            .filter(
                access -> access.getTarget().getOwner().getSimpleName().equals("ProcessorUtils"))
            .filter(access -> access.getTarget().getName().equals("firstUnreachableIn"))
            .map(access -> access.getOriginOwner().getSimpleName())
            .filter(owner -> !owner.equals("ProcessorUtils"))
            .collect(Collectors.toSet());

    assertThat(askers)
        .as(
            "refuse through Reachability.check, or ask Reachability.firstHidden, so every processor"
                + " gives the same message and fix line")
        .isEqualTo(Set.of("Reachability"));
  }

  /**
   * The copy-strategy checks depend on one another one way.
   *
   * <p>{@code CopyStrategyChecks} builds the checks it asks, {@code SetterChecks}, {@code
   * BuilderChainChecks} and {@code ConstructorOrderChecks}, and {@code BuilderChainChecks} asks
   * {@code SetterChecks} for a setter's call. What they share they read from classes that ask none
   * of them: {@code CallableMembers}, {@code LensFocus}, {@code RefusalWording}, {@code
   * CallBinding} and {@code CollectionClear}. A check that called back into one that asks it, for a
   * helper, would tie the classes into a cycle, and the only class outside them that may ask {@code
   * CopyStrategyChecks} is the analyser that does. Comparing each class's dependencies with the
   * ones it is allowed, rather than forbidding the rest, also fails the rule if a class it names is
   * renamed or stops depending on what it allows.
   */
  @Test
  @DisplayName("The copy-strategy checks should depend on one another one way")
  void the_copy_strategy_checks_should_depend_on_one_another_one_way() {
    assertThat(dependentsOf(EXTERNAL + "CopyStrategyChecks"))
        .as(
            "ask CopyStrategyChecks only from SpecInterfaceAnalyser, and move a helper another"
                + " class needs into a class the checks share")
        .isEqualTo(Set.of("SpecInterfaceAnalyser"));
    CHECKS_EACH_MAY_ASK.forEach(
        (owner, allowed) -> {
          assertThat(classes.contain(EXTERNAL + owner))
              .as("%s is not among the classes imported, so rename it here too", owner)
              .isTrue();
          assertThat(checksAskedBy(owner))
              .as("move what %s needs from another check into a class the checks share", owner)
              .isEqualTo(allowed);
        });
  }

  /**
   * The null reading asks neither processor that reads through it.
   *
   * <p>{@code NullnessReading} reads what each side of a copy says about {@code null}, for {@code
   * MappingProcessor}'s checks on {@code parse} and {@code build} and for {@code MergeProcessor}'s,
   * as {@code NullScan} and {@code ContainerCopy} emit for them. A reading that called back into a
   * processor for a helper would tie them into a cycle, so it reads only the classes the processors
   * share with it. Comparing both its dependents and its own dependencies with the ones allowed,
   * rather than forbidding the rest, also fails the rule if a class it names is renamed or stops
   * depending on what it allows.
   */
  @Test
  @DisplayName("The null reading should ask neither processor that reads through it")
  void the_null_reading_should_ask_neither_processor_that_reads_through_it() {
    assertThat(dependentsOf(PROCESSING + "NullnessReading"))
        .as("read a copy's nullness through NullnessReading from the processors that check it")
        .isEqualTo(Set.of("MappingProcessor", "MergeProcessor"));
    Set<String> asked =
        StreamSupport.stream(classes.spliterator(), false)
            .filter(javaClass -> topLevelName(javaClass).equals(PROCESSING + "NullnessReading"))
            .flatMap(javaClass -> javaClass.getDirectDependenciesFromSelf().stream())
            .map(dependency -> topLevelName(dependency.getTargetClass()))
            .filter(target -> target.startsWith(PROCESSING))
            .map(target -> target.substring(PROCESSING.length()))
            .filter(target -> !target.equals("NullnessReading"))
            .collect(Collectors.toSet());
    assertThat(asked)
        .as(
            "move what NullnessReading needs from a processor into NullnessReading, or into a"
                + " class they share")
        .isEqualTo(Set.of("NullableAnnotations", "NullScan", "util.ProcessorUtils"));
  }

  /**
   * Only the methods that need a type's string form render a type through it.
   *
   * <p>A {@code TypeMirror}'s string form keeps type-use annotations and qualifies them, so a
   * component declared {@code @Nullable String} reads as {@code
   * java.lang.@org.jspecify.annotations.Nullable String}, and a fix line built from it offers that
   * spelling as the leaf to write. {@code ProcessorUtils.simpleTypeName} and {@code
   * qualifiedTypeName} render a type for a message without it. The methods allowed here use the
   * string form as a lookup key, as the name of a type javac could not resolve, or as the fallback
   * for the kinds a structural walk does not render. Collecting the renderers rather than
   * forbidding the rest also fails the rule if it stops seeing the ones it allows.
   */
  @Test
  @DisplayName("Only the methods that need a type's string form should render a type through it")
  void only_the_methods_that_need_a_types_string_form_should_render_a_type_through_it() {
    Set<String> renderers =
        StreamSupport.stream(classes.spliterator(), false)
            .filter(JavaClass.Predicates.resideInAPackage("..processing.."))
            .flatMap(ProcessorArchitectureRules::typeRenderingsIn)
            .collect(Collectors.toSet());

    assertThat(renderers)
        .as(
            "render a type for a message through ProcessorUtils.simpleTypeName, or"
                + " qualifiedTypeName where the message names it in full, as a line the reader"
                + " pastes must, so no type-use annotation enters the text")
        .isEqualTo(STRING_FORM_READERS);
  }

  /**
   * The rendering rule sees every way a message has concatenated a type.
   *
   * <p>javac compiles a concatenated object to {@code String.valueOf(Object)}, so the rule reads
   * the type of the value from the instruction that put it on the stack. Each shape a message has
   * used is kept here, and an element or its {@code Name} written into text is not flagged.
   */
  @Test
  @DisplayName("The rendering rule should see a type however a message concatenates it")
  void the_rendering_rule_should_see_a_type_however_a_message_concatenates_it() {
    Set<String> renderers =
        typeRenderingsIn(new ClassFileImporter().importClass(RendersTypes.class))
            .collect(Collectors.toSet());

    assertThat(renderers)
        .containsExactlyInAnyOrder(
            "RendersTypes.parameter",
            "RendersTypes.returned",
            "RendersTypes.arrayElement",
            "RendersTypes.field",
            "RendersTypes.cast",
            "RendersTypes.lambda",
            "RendersTypes.explicit");
  }

  /** Each shape by which a message has written a type into text, and two that write no type. */
  @SuppressWarnings("unused") // read as bytecode by the rule's own test
  private static final class RendersTypes {
    private final TypeMirror held;

    RendersTypes(TypeMirror held) {
      this.held = held;
    }

    String parameter(DeclaredType type) {
      return "a " + type;
    }

    String returned(Element element) {
      return "a " + element.asType();
    }

    String arrayElement(TypeMirror[] pair) {
      return "a " + pair[1];
    }

    String field() {
      return "a " + held;
    }

    String cast(Object type) {
      return "a " + (TypeMirror) type;
    }

    List<String> lambda(List<TypeMirror> types) {
      return types.stream().map(type -> "a " + type).toList();
    }

    String explicit(TypeMirror type) {
      return type.toString();
    }

    String described(Element element) {
      return "a " + element;
    }

    String named(Element element) {
      return "a " + element.getSimpleName();
    }
  }

  /**
   * Custom condition checking for final or static fields only.
   *
   * @return the arch condition
   */
  private static ArchCondition<JavaClass> haveOnlyFinalOrStaticFields() {
    return new ArchCondition<>("have only final or static fields") {
      @Override
      public void check(JavaClass javaClass, ConditionEvents events) {
        javaClass.getFields().stream()
            .filter(field -> !field.getModifiers().contains(JavaModifier.STATIC))
            .filter(field -> !field.getModifiers().contains(JavaModifier.FINAL))
            .filter(field -> !field.getName().startsWith("$")) // Exclude synthetic
            .forEach(
                field ->
                    events.add(
                        SimpleConditionEvent.violated(
                            javaClass,
                            String.format(
                                "Processor %s has mutable instance field '%s'",
                                javaClass.getName(), field.getName()))));
      }
    };
  }

  /**
   * Custom condition that no method outside {@code allowed} looks an SPI generator up directly.
   *
   * @param allowed the names of the methods that may call the lookup
   * @return the arch condition
   */
  private static ArchCondition<JavaClass> readRefusedGeneratorsOnlyFrom(Set<String> allowed) {
    return new ArchCondition<>("read a refused generator only from " + allowed) {
      @Override
      public void check(JavaClass javaClass, ConditionEvents events) {
        callsAndReferencesFrom(javaClass)
            .filter(access -> access.getTarget().getOwner().getName().equals(REFUSED_LOOKUP))
            .filter(access -> access.getTarget().getName().equals("generator"))
            .filter(access -> !allowed.contains(access.getOrigin().getName()))
            .forEach(
                access ->
                    events.add(
                        SimpleConditionEvent.violated(
                            javaClass,
                            String.format(
                                "%s.%s reads the generator of a refused SPI lookup. Its widening"
                                    + " cannot be written, so match the admitted arm instead;"
                                    + " a refused generator is read only to say what it would"
                                    + " have done, never to widen with.",
                                javaClass.getSimpleName(), access.getOrigin().getName()))));
      }
    };
  }

  /**
   * The methods that may render a type through its string form: the structural renderer's own
   * fallback, which strips the annotations; a visited-set key and two erased-signature keys; a
   * witness javac could not resolve, named in generated code as written; and an annotation's type
   * name compared against the recognised nullness annotations.
   */
  private static final Set<String> STRING_FORM_READERS =
      Set.of(
          "ProcessorUtils.diagnosticName",
          "ProcessorUtils.supertypeOf",
          "PathProcessor.erasedSignature",
          "PathProcessor.bridgeSignature",
          "KindFieldAnalyser.witnessNameOf",
          "NullableAnnotations.hasNullable");

  /**
   * The methods of {@code javaClass} that render a type mirror through its string form: an explicit
   * {@code toString()}, or a concatenation, which javac compiles to {@code String.valueOf(Object)}
   * on the mirror. A lambda counts as the method it is written in.
   */
  private static Stream<String> typeRenderingsIn(JavaClass javaClass) {
    return ClassFile.of().parse(bytesOf(javaClass)).methods().stream()
        .filter(
            method ->
                method.code().map(MethodCode::of).filter(MethodCode::rendersAType).isPresent())
        .map(method -> javaClass.getSimpleName() + "." + writtenIn(method));
  }

  /** The method a compiled method was written in: a lambda's body is compiled into its own. */
  private static String writtenIn(MethodModel method) {
    return method.methodName().stringValue().replaceFirst("^lambda\\$(.+)\\$\\d+$", "$1");
  }

  private static byte[] bytesOf(JavaClass javaClass) {
    Source source = javaClass.getSource().orElseThrow();
    try (InputStream in = source.getUri().toURL().openStream()) {
      return in.readAllBytes();
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  /**
   * One method's instructions, with its local variables placed against them.
   *
   * <p>The type of a value on the stack is read from the instruction that pushed it: a call's
   * return type, a field's, a cast's target, a local's declared type, or an array local's element
   * type where a constant index loads from it. A value computed any other way is not traced: a
   * generic call reads as its erased return type, and a conditional, an assignment or a computed
   * index is not read at all. Nor does the rule see an append, a format or a method reference, none
   * of which a message uses.
   */
  private record MethodCode(
      List<Instruction> instructions, List<LocalVariable> locals, Map<Label, Integer> positions) {

    static MethodCode of(CodeModel code) {
      List<Instruction> instructions = new ArrayList<>();
      List<LocalVariable> locals = new ArrayList<>();
      Map<Label, Integer> positions = new HashMap<>();
      for (CodeElement element : code) {
        switch (element) {
          case Instruction instruction -> instructions.add(instruction);
          case LocalVariable local -> locals.add(local);
          case LabelTarget target -> positions.put(target.label(), instructions.size());
          default -> {}
        }
      }
      return new MethodCode(List.copyOf(instructions), List.copyOf(locals), Map.copyOf(positions));
    }

    boolean rendersAType() {
      return IntStream.range(0, instructions.size()).anyMatch(this::rendersATypeAt);
    }

    private boolean rendersATypeAt(int at) {
      if (!(instructions.get(at) instanceof InvokeInstruction call)) {
        return false;
      }
      String name = call.name().stringValue();
      String descriptor = call.typeSymbol().descriptorString();
      if (name.equals("toString") && descriptor.equals("()Ljava/lang/String;")) {
        return isTypeMirror(call.owner().asSymbol());
      }
      return call.owner().asInternalName().equals("java/lang/String")
          && name.equals("valueOf")
          && descriptor.equals("(Ljava/lang/Object;)Ljava/lang/String;")
          && isTypeMirror(pushedAt(at - 1));
    }

    private ClassDesc pushedAt(int at) {
      return switch (instructions.get(at)) {
        case InvokeInstruction call -> call.typeSymbol().returnType();
        case FieldInstruction field -> field.typeSymbol();
        case TypeCheckInstruction check when check.opcode() == Opcode.CHECKCAST ->
            check.type().asSymbol();
        case LoadInstruction load when load.typeKind() == TypeKind.REFERENCE -> localAt(load, at);
        case ArrayLoadInstruction load when load.typeKind() == TypeKind.REFERENCE -> {
          ClassDesc array = pushedAt(at - 2);
          yield array.isArray() ? array.componentType() : ConstantDescs.CD_Object;
        }
        default -> ConstantDescs.CD_Object;
      };
    }

    private ClassDesc localAt(LoadInstruction load, int at) {
      return locals.stream()
          .filter(local -> local.slot() == load.slot())
          .filter(local -> positions.getOrDefault(local.startScope(), 0) <= at)
          .filter(local -> at < positions.getOrDefault(local.endScope(), instructions.size()))
          .map(LocalVariable::typeSymbol)
          .findFirst()
          .orElse(ConstantDescs.CD_Object);
    }

    private static boolean isTypeMirror(ClassDesc type) {
      if (!type.isClassOrInterface() || !type.packageName().equals("javax.lang.model.type")) {
        return false;
      }
      try {
        return TypeMirror.class.isAssignableFrom(
            Class.forName(type.packageName() + "." + type.displayName()));
      } catch (ClassNotFoundException e) {
        return false;
      }
    }
  }

  /** The interface whose choosing methods only the registry may consult. */
  private static final String TRAVERSABLE_GENERATOR =
      "org.higherkindedj.optics.processing.spi.TraversableGenerator";

  /** The one writer of a traversal body, which checks a nullable component first. */
  private static final String TRAVERSAL_BODIES =
      "org.higherkindedj.optics.processing.TraversalBodies";

  /** The single home for generator selection. */
  private static final String SERVICE_LOADER = "java.util.ServiceLoader";

  private static final String GENERATOR_REGISTRY =
      "org.higherkindedj.optics.processing.GeneratorRegistry";

  /** The methods that may read a choice from the registry: the delegate and the two route sites. */
  private static final Set<String> REGISTRY_READERS =
      Set.of("spiLookup", "generateTraversalsFile", "createTraversal");

  /** The analysis whose {@code analyseDeclaration} reports a generator conflict. */
  private static final String WIDENING_ANALYSIS =
      "org.higherkindedj.optics.processing.WideningAnalysis";

  /** The navigator generator, whose navigator method runs the reporting analysis. */
  private static final String NAVIGATOR_CLASS_GENERATOR =
      "org.higherkindedj.optics.processing.NavigatorClassGenerator";

  /** The package the copy-strategy checks are declared in. */
  private static final String EXTERNAL = "org.higherkindedj.optics.processing.external.";

  /** The package the processors and the classes they share live in. */
  private static final String PROCESSING = "org.higherkindedj.optics.processing.";

  /** Each package the module exports, with the types it declares for generator plugins. */
  private static final Map<String, Set<String>> PLUGIN_API =
      Map.of(
          PROCESSING + "spi",
          Set.of("Cardinality", "GenerationContext", "TraversableGenerator"),
          PROCESSING + "generator",
          Set.of("BaseTraversableGenerator"),
          PROCESSING + "util",
          Set.of("Lint", "ProcessorUtils"));

  /** The copy-strategy checks, which a class they share may not ask. */
  private static final Set<String> COPY_STRATEGY_CHECKS =
      Set.of("CopyStrategyChecks", "SetterChecks", "BuilderChainChecks", "ConstructorOrderChecks");

  /** Each copy-strategy check and each class they share, with the checks it may ask. */
  private static final Map<String, Set<String>> CHECKS_EACH_MAY_ASK =
      Map.of(
          "CopyStrategyChecks",
          Set.of("SetterChecks", "BuilderChainChecks", "ConstructorOrderChecks"),
          "BuilderChainChecks",
          Set.of("SetterChecks"),
          "SetterChecks",
          Set.of(),
          "ConstructorOrderChecks",
          Set.of(),
          "CallableMembers",
          Set.of(),
          "LensFocus",
          Set.of(),
          "RefusalWording",
          Set.of(),
          "CallBinding",
          Set.of(),
          "CollectionClear",
          Set.of());

  /**
   * The methods that call or reference {@code owner}'s {@code method}, each as {@code
   * Class.method}.
   */
  private static Set<String> callersOf(String owner, String method) {
    return StreamSupport.stream(classes.spliterator(), false)
        .flatMap(ProcessorArchitectureRules::callsAndReferencesFrom)
        .filter(access -> access.getTarget().getOwner().getName().equals(owner))
        .filter(access -> access.getTarget().getName().equals(method))
        .map(access -> access.getOriginOwner().getSimpleName() + "." + access.getOrigin().getName())
        .collect(Collectors.toSet());
  }

  /**
   * The simple names of the top-level classes that depend on {@code owner} or a class nested in it,
   * other than {@code owner} itself.
   */
  private static Set<String> dependentsOf(String owner) {
    return StreamSupport.stream(classes.spliterator(), false)
        .filter(javaClass -> topLevelName(javaClass).equals(owner))
        .flatMap(javaClass -> javaClass.getDirectDependenciesToSelf().stream())
        .map(dependency -> topLevelName(dependency.getOriginClass()))
        .filter(origin -> !origin.equals(owner))
        .map(origin -> origin.substring(origin.lastIndexOf('.') + 1))
        .collect(Collectors.toSet());
  }

  /**
   * The copy-strategy checks that {@code owner}, a class in their package, or one nested in it
   * asks.
   */
  private static Set<String> checksAskedBy(String owner) {
    return StreamSupport.stream(classes.spliterator(), false)
        .filter(javaClass -> topLevelName(javaClass).equals(EXTERNAL + owner))
        .flatMap(javaClass -> javaClass.getDirectDependenciesFromSelf().stream())
        .map(dependency -> topLevelName(dependency.getTargetClass()))
        .filter(target -> target.startsWith(EXTERNAL))
        .map(target -> target.substring(EXTERNAL.length()))
        .filter(target -> !target.equals(owner) && COPY_STRATEGY_CHECKS.contains(target))
        .collect(Collectors.toSet());
  }

  /** The name of the top-level class {@code javaClass} is, or is nested in. */
  private static String topLevelName(JavaClass javaClass) {
    String name = javaClass.getName();
    int nested = name.indexOf('$');
    return nested < 0 ? name : name.substring(0, nested);
  }

  /** The packages {@code module} exports. */
  private static Set<String> exportedPackages(ModuleDescriptor module) {
    return module.exports().stream()
        .map(ModuleDescriptor.Exports::source)
        .collect(Collectors.toSet());
  }

  /** Whether code in another package may name {@code javaClass}, as a plugin's may. */
  private static boolean isVisibleOutsideItsPackage(JavaClass javaClass) {
    Set<JavaModifier> modifiers = javaClass.getModifiers();
    boolean visible =
        modifiers.contains(JavaModifier.PUBLIC) || modifiers.contains(JavaModifier.PROTECTED);
    return visible
        && javaClass
            .getEnclosingClass()
            .map(ProcessorArchitectureRules::isVisibleOutsideItsPackage)
            .orElse(true);
  }

  /** A type a declaration's signature names, and the declaration that names it. */
  private record Named(String where, JavaClass type) {}

  /**
   * The types the signatures of {@code javaClass} and of its members a plugin may use name: the
   * class's supertypes, type parameters' bounds and permitted subclasses, and each public or
   * protected member's type, parameters, type parameters' bounds and thrown exceptions, type
   * arguments included.
   */
  private static Stream<Named> typesNamedBySignaturesOf(JavaClass javaClass) {
    Stream<Named> header =
        Stream.<Stream<? extends JavaType>>of(
                javaClass.getSuperclass().stream(),
                javaClass.getInterfaces().stream(),
                javaClass.getTypeParameters().stream(),
                javaClass.getPermittedSubclasses().stream().flatMap(Set::stream))
            .<JavaType>flatMap(types -> types)
            .flatMap(type -> type.getAllInvolvedRawTypes().stream())
            .map(type -> new Named(javaClass.getName(), type));
    Stream<Named> members =
        javaClass.getMembers().stream()
            .filter(
                member ->
                    member.getModifiers().contains(JavaModifier.PUBLIC)
                        || member.getModifiers().contains(JavaModifier.PROTECTED))
            .flatMap(
                member ->
                    typesInSignatureOf(member)
                        .flatMap(type -> type.getAllInvolvedRawTypes().stream())
                        .map(type -> new Named(member.getFullName(), type)));
    return Stream.concat(header, members);
  }

  /** The types a member's signature writes, as declared, generics included. */
  private static Stream<JavaType> typesInSignatureOf(JavaMember member) {
    return switch (member) {
      case JavaField field -> Stream.of(field.getType());
      case JavaCodeUnit codeUnit ->
          Stream.<Stream<? extends JavaType>>of(
                  Stream.of(codeUnit.getReturnType()),
                  codeUnit.getParameterTypes().stream(),
                  codeUnit.getTypeParameters().stream(),
                  codeUnit.getThrowsClause().getTypes().stream())
              .flatMap(types -> types);
      default -> throw new IllegalStateException("a member of no kind the rule reads: " + member);
    };
  }

  /** Method calls and method references from {@code javaClass}, which decide targets alike. */
  private static Stream<JavaAccess<?>> callsAndReferencesFrom(JavaClass javaClass) {
    return Stream.concat(
        javaClass.getMethodCallsFromSelf().stream(),
        javaClass.getMethodReferencesFromSelf().stream());
  }

  private static ArchCondition<JavaClass> chooseSpiGeneratorsOnlyFromTheRegistry() {
    return new ArchCondition<>(
        "consult TraversableGenerator.supports/priority only from GeneratorRegistry") {
      @Override
      public void check(JavaClass javaClass, ConditionEvents events) {
        if (javaClass.getName().equals(GENERATOR_REGISTRY)) {
          return;
        }
        // Method references count (the deleted pre-sort was TraversableGenerator::priority), and
        // the owner is matched by assignability: a call through a concrete generator's own type
        // resolves to the subtype in bytecode.
        callsAndReferencesFrom(javaClass)
            .filter(access -> access.getTarget().getOwner().isAssignableTo(TRAVERSABLE_GENERATOR))
            .filter(access -> Set.of("supports", "priority").contains(access.getTarget().getName()))
            .forEach(
                access ->
                    events.add(
                        SimpleConditionEvent.violated(
                            javaClass,
                            String.format(
                                "%s.%s picks a generator itself. Read the choice from"
                                    + " GeneratorRegistry.generatorFor, so that priority() keeps"
                                    + " meaning the same thing on every route.",
                                javaClass.getSimpleName(), access.getOrigin().getName()))));
      }
    };
  }

  private static ArchCondition<JavaClass> readTheRegistryOnlyFrom(Set<String> allowed) {
    return new ArchCondition<>("read GeneratorRegistry.generatorFor only from " + allowed) {
      @Override
      public void check(JavaClass javaClass, ConditionEvents events) {
        callsAndReferencesFrom(javaClass)
            .filter(access -> access.getTarget().getOwner().isAssignableTo(GENERATOR_REGISTRY))
            .filter(access -> access.getTarget().getName().equals("generatorFor"))
            .filter(access -> !allowed.contains(access.getOrigin().getName()))
            .forEach(
                access ->
                    events.add(
                        SimpleConditionEvent.violated(
                            javaClass,
                            String.format(
                                "%s.%s reads a generator straight from the registry. Go through"
                                    + " the route's one lookup, so that a raw or"
                                    + " wildcard-carrying container is turned away rather than"
                                    + " widened into source that cannot compile.",
                                javaClass.getSimpleName(), access.getOrigin().getName()))));
      }
    };
  }

  /**
   * Custom condition that checks if a class has a method with the given name.
   *
   * @param methodName the name of the method to check for
   * @return the arch condition
   */
  private static ArchCondition<JavaClass> haveMethodNamed(String methodName) {
    return new ArchCondition<>("have method named '" + methodName + "'") {
      @Override
      public void check(JavaClass javaClass, ConditionEvents events) {
        boolean hasMethod =
            javaClass.getMethods().stream().anyMatch(method -> method.getName().equals(methodName));

        if (!hasMethod) {
          events.add(
              SimpleConditionEvent.violated(
                  javaClass,
                  String.format(
                      "Interface %s does not have required method '%s'",
                      javaClass.getName(), methodName)));
        }
      }
    };
  }
}
