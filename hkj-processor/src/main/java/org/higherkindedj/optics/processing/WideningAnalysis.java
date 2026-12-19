// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.optics.processing;

import com.palantir.javapoet.AnnotationSpec;
import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.TypeName;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;
import javax.annotation.processing.ProcessingEnvironment;
import javax.lang.model.element.Element;
import javax.lang.model.element.RecordComponentElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.ArrayType;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.util.Elements;
import javax.lang.model.util.Types;
import org.higherkindedj.optics.Lens;
import org.higherkindedj.optics.processing.internal.AccessorFunction;
import org.higherkindedj.optics.processing.internal.OpticExpressionResolver;
import org.higherkindedj.optics.processing.kind.KindFieldAnalyser;
import org.higherkindedj.optics.processing.kind.KindFieldInfo;
import org.higherkindedj.optics.processing.spi.Cardinality;
import org.higherkindedj.optics.processing.spi.TraversableGenerator;
import org.higherkindedj.optics.processing.util.Lint;
import org.higherkindedj.optics.processing.util.ProcessorUtils;

/**
 * The one answer to what a record component's declared type widens to.
 *
 * <p>A container-typed component is reached two ways — the static {@code XFocus} method, and a
 * navigator method on a record that holds an {@code X} — and both must report the same path type
 * for the same declaration. They do because there is one analysis: this one. {@link FocusProcessor}
 * asks it what to emit, and {@link NavigatorClassGenerator} asks it what the emitted method returns
 * so that it can compose that method rather than re-derive the widening.
 *
 * <p>What is recognised, and what is not:
 *
 * <ul>
 *   <li>{@code Optional} and {@code Maybe} widen to an {@code AffinePath}, each through the {@code
 *       Affine} that reads and rebuilds it: {@code .some(FocusPaths.optionalSome())} and {@code
 *       .some(Affines.just())}.
 *   <li>{@code List}, {@code Set} and {@code Collection} widen to a {@code TraversalPath}, each
 *       through the {@code Each} that rebuilds its own shape: {@code
 *       .each(EachInstances.listEach())}, {@code .setEach()} and {@code .collectionEach()}. A
 *       <em>subtype</em> — {@code ArrayList}, {@code TreeSet} — does not widen here: none of those
 *       three rebuilds it. Concrete containers widen through a {@link TraversableGenerator}, which
 *       knows how to rebuild the one it supports.
 *   <li>These five are recognised by name, so a plugin-free annotation processor path widens them
 *       too, and the SPI is never asked about them: the expression each one widens through is
 *       written here and nowhere else, even where a generator on the path supports the same type.
 *   <li>A {@code Kind<F, A>} component widens through {@code .each(EachInstances.fromTraverse())},
 *       at the outermost layer only, because the analysis reads it from the component's own
 *       declaration.
 *   <li>Every other container arrives through the SPI, an array included. A {@code ZERO_OR_ONE}
 *       generator always widens; a {@code ZERO_OR_MORE} one waits for {@code widenCollections}. An
 *       array of a primitive type is left alone: {@code EachInstances.arrayEach()} is {@code
 *       Each<A[], A>}, and no primitive is an {@code A}. A generator that names no optic expression
 *       takes no part: its container stays in focus, as if no generator supported it.
 *   <li>A widening names an optic instance, whose type arguments come from the container's own.
 *       Where those are raw or a wildcard, one of the five recognised containers or a {@code Kind}
 *       casts its instance, typed for the element the arguments stand for, to the container as
 *       written. Reading through it gives that element, and writing builds a new container of it,
 *       which the component takes back. That cast is not supported yet for an SPI container, whose
 *       optic expression its generator writes: the walk turns such a container away and the
 *       widening {@linkplain Widening#declined() names it}, so that the declaration is rejected
 *       where it is written rather than inside generated source.
 *   <li>A {@code @Nullable} component widens through {@code .nullable()} before anything else. A
 *       container that is null then has no focus, rather than one the next step throws on, and a
 *       component the containers leave alone widens through {@code .nullable()} alone. A nullable
 *       container inside another, such as the inner list of {@code List<@Nullable List<A>>}, is
 *       ruled out the same way before the walk steps into it, through {@code
 *       .some(Affines.nullable())}.
 * </ul>
 *
 * <p>Containers nest to three layers, and the chain always composes to the leaf: {@code
 * List<Optional<String>>} is {@code
 * .each(EachInstances.listEach()).some(FocusPaths.optionalSome())} focusing {@code String}, not
 * {@code .each(EachInstances.listEach())} focusing {@code Optional<String>}.
 */
public final class WideningAnalysis {

  /** ClassName for FocusPath (in hkj-core, not available at processor compile time). */
  static final ClassName FOCUS_PATH_CLASS =
      ClassName.get("org.higherkindedj.optics.focus", "FocusPath");

  /** ClassName for AffinePath (for Optional field widening). */
  static final ClassName AFFINE_PATH_CLASS =
      ClassName.get("org.higherkindedj.optics.focus", "AffinePath");

  /** ClassName for TraversalPath (for collection field widening). */
  static final ClassName TRAVERSAL_PATH_CLASS =
      ClassName.get("org.higherkindedj.optics.focus", "TraversalPath");

  /** ClassName for Affines, which supplies the {@code Affine} a {@code Maybe} widens through. */
  static final ClassName AFFINES_CLASS = ClassName.get("org.higherkindedj.optics.util", "Affines");

  /** ClassName for EachInstances, which supplies the {@code Each} a collection widens through. */
  private static final ClassName EACH_INSTANCES_CLASS =
      ClassName.get("org.higherkindedj.optics.each", "EachInstances");

  /**
   * ClassName for FocusPaths, which supplies the {@code Affine} an {@code Optional} widens through.
   */
  private static final ClassName FOCUS_PATHS_CLASS =
      ClassName.get("org.higherkindedj.optics.focus", "FocusPaths");

  /** ClassName for Each, which a cast to a raw or wildcard container names. */
  private static final ClassName EACH_CLASS = ClassName.get("org.higherkindedj.optics", "Each");

  /** ClassName for Affine, which a cast to a raw or wildcard container names. */
  private static final ClassName AFFINE_CLASS = ClassName.get("org.higherkindedj.optics", "Affine");

  /**
   * The containers recognised by name, and the step each one widens through.
   *
   * <p>None of them shares an expression with another: each names the optic that reads and rebuilds
   * its own shape.
   */
  private static final Map<String, StepKind> RECOGNISED_CONTAINERS =
      Map.of(
          "java.util.Optional", StepKind.OPTIONAL,
          "org.higherkindedj.hkt.maybe.Maybe", StepKind.MAYBE,
          "java.util.List", StepKind.LIST,
          "java.util.Set", StepKind.SET,
          "java.util.Collection", StepKind.COLLECTION);

  /** How deep a chain of nested containers the analysis composes. */
  static final int MAX_NESTING_DEPTH = 3;

  /** The path type a widening arrives at. */
  public enum Tier {
    /** {@code FocusPath} - exactly one element, always present. */
    FOCUS("FocusForm"),
    /** {@code AffinePath} - zero or one element. */
    AFFINE("AffineForm"),
    /** {@code TraversalPath} - zero or more elements. */
    TRAVERSAL("TraversalForm");

    private final String formName;

    Tier(String formName) {
      this.formName = formName;
    }

    /**
     * Returns the tier reached by composing this one with another.
     *
     * @param other the tier to compose with
     * @return the wider of the two
     */
    public Tier widen(Tier other) {
      if (this == TRAVERSAL || other == TRAVERSAL) {
        return TRAVERSAL;
      }
      if (this == AFFINE || other == AFFINE) {
        return AFFINE;
      }
      return FOCUS;
    }

    /**
     * The tiers wider than this one, narrowest first: a navigator of this tier may have a form for
     * each.
     */
    List<Tier> wider() {
      return Arrays.stream(values()).filter(tier -> tier != this && widen(tier) == tier).toList();
    }

    /**
     * The simple name of a navigator's form of this tier, nested in a navigator of a narrower one:
     * {@code AffineForm} or {@code TraversalForm}. It is generated API, read back from a
     * dependency's companion by that name, so it is spelled out here rather than derived. It names
     * no optic type, so a compiler message naming the form cannot be read as one. A navigator's own
     * name ends in {@code Navigator}, and its companion's in {@code Focus}, so a form never takes
     * the name of a class it is nested in. No tier is narrower than {@code FOCUS}, so its name is
     * never generated.
     */
    String formName() {
      return formName;
    }

    /** The path class a method of this tier returns. */
    ClassName pathClass() {
      return switch (this) {
        case FOCUS -> FOCUS_PATH_CLASS;
        case AFFINE -> AFFINE_PATH_CLASS;
        case TRAVERSAL -> TRAVERSAL_PATH_CLASS;
      };
    }

    /** The abstract base in hkj-core a navigator of this tier extends. */
    ClassName navigatorBaseClass() {
      return ClassName.get(
          "org.higherkindedj.optics.focus", "Navigator" + pathClass().simpleName());
    }

    /** The path class's simple name, for Javadoc prose. */
    String description() {
      return pathClass().simpleName();
    }

    /** The path class's simple name with its article, for a message: "an AffinePath". */
    String withArticle() {
      return article() + " " + description();
    }

    /** The article the path class's name takes: "an" for {@code AffinePath}, else "a". */
    String article() {
      return this == AFFINE ? "an" : "a";
    }

    /** The reader this tier's path offers, for the Javadoc example. */
    String getMethod() {
      return switch (this) {
        case FOCUS -> "get";
        case AFFINE -> "getOptional";
        case TRAVERSAL -> "getAll";
      };
    }
  }

  /** How one peeled container layer widens the path. */
  public enum StepKind {
    /** Optional - AffinePath via {@code .some(FocusPaths.optionalSome())}. */
    OPTIONAL(Tier.AFFINE),
    /** Maybe - AffinePath via {@code .some(Affines.just())}. */
    MAYBE(Tier.AFFINE),
    /** List - TraversalPath via {@code .each(EachInstances.listEach())}. */
    LIST(Tier.TRAVERSAL),
    /** Set - TraversalPath via {@code .each(EachInstances.setEach())}. */
    SET(Tier.TRAVERSAL),
    /** Collection - TraversalPath via {@code .each(EachInstances.collectionEach())}. */
    COLLECTION(Tier.TRAVERSAL),
    /** A {@code @Nullable} component - AffinePath via {@code .nullable()}. */
    NULLABLE(Tier.AFFINE),
    /**
     * A {@code @Nullable} container inside another - AffinePath via {@code
     * .some(Affines.nullable())}.
     */
    NULLABLE_LAYER(Tier.AFFINE),
    /**
     * Kind with EXACTLY_ONE semantics - AffinePath via {@code
     * .each(EachInstances.fromTraverse()).headOption()}.
     */
    KIND_EXACTLY_ONE(Tier.AFFINE),
    /**
     * Kind with ZERO_OR_ONE semantics - AffinePath via {@code
     * .each(EachInstances.fromTraverse()).headOption()}.
     */
    KIND_ZERO_OR_ONE(Tier.AFFINE),
    /**
     * Kind with ZERO_OR_MORE semantics - TraversalPath via {@code
     * .each(EachInstances.fromTraverse())}.
     */
    KIND_ZERO_OR_MORE(Tier.TRAVERSAL),
    /** SPI-registered zero-or-one container - AffinePath via {@code .some(affine)}. */
    SPI_ZERO_OR_ONE(Tier.AFFINE),
    /** SPI-registered zero-or-more container - TraversalPath via {@code .each(each)}. */
    SPI_ZERO_OR_MORE(Tier.TRAVERSAL);

    private final Tier tier;

    StepKind(Tier tier) {
      this.tier = tier;
    }

    /** The tier this layer widens to on its own. */
    Tier tier() {
      return tier;
    }
  }

  /**
   * One layer of a widening chain.
   *
   * @param kind how this layer widens the path
   * @param kindInfo the Kind analysis for a {@code KIND_*} layer, otherwise null
   * @param generator the generator for an {@code SPI_*} layer, otherwise null
   * @param innerType the type this layer unwraps to, or null when it unwraps to nothing
   * @param undenotableContainer the container as written, for a recognised container or {@code
   *     Kind} layer whose own type arguments are raw or a wildcard, or a {@code Kind} with a
   *     wildcard anywhere in its witness, whose instance is cast to it; otherwise null
   */
  public record Step(
      StepKind kind,
      KindFieldInfo kindInfo,
      TraversableGenerator generator,
      TypeMirror innerType,
      TypeMirror undenotableContainer) {}

  /**
   * What a component's declared type widens to.
   *
   * <p>A walk that turns a container away stops there, so the steps still describe a method that
   * can be written: the widening as far as it goes, with the declined container left in focus. The
   * declaration is rejected from the same result, so what the method emits and what the diagnostic
   * names cannot disagree.
   *
   * @param tier the path type the widened method returns
   * @param focusType the type the widened path focuses on
   * @param steps the layers peeled to get there, empty when nothing widens
   * @param declined the container the walk would have widened but turned away, because the optic
   *     instance that widens it cannot be instantiated from the container's type arguments; null
   *     when every layer reached was widened or left alone
   */
  public record Widening(Tier tier, TypeName focusType, List<Step> steps, DeclaredType declined) {}

  private final KindFieldAnalyser kindAnalyser;
  private final GeneratorRegistry generatorRegistry;
  private final String targetPackage;
  private final Types types;
  private final Elements elements;

  /**
   * Creates the analysis over a set of SPI generators.
   *
   * @param processingEnv the processing environment
   * @param traversableGenerators the SPI generators, in registration order
   * @param targetPackage the package the generated Focus class is written into, which names the
   *     types a widening spells out
   */
  public WideningAnalysis(
      ProcessingEnvironment processingEnv,
      List<TraversableGenerator> traversableGenerators,
      String targetPackage) {
    this.kindAnalyser = new KindFieldAnalyser(processingEnv, targetPackage);
    this.generatorRegistry =
        GeneratorRegistry.of(traversableGenerators, processingEnv.getMessager());
    this.targetPackage = targetPackage;
    this.types = processingEnv.getTypeUtils();
    this.elements = processingEnv.getElementUtils();
  }

  /**
   * The package the generated Focus class is written into.
   *
   * @return the package every type a widening spells out is named from
   */
  public String targetPackage() {
    return targetPackage;
  }

  /**
   * Analyses a record component's declared type and annotations.
   *
   * <p>It reports nothing, so any route may ask it, as often as it needs. The equal-priority
   * generator conflicts a walk can meet are reported by {@link #analyseDeclaration}, which the
   * processor asks once for each component.
   *
   * @param component the component to analyse
   * @param widenCollections whether {@code ZERO_OR_MORE} SPI containers widen
   * @return the widening its generated method carries
   */
  public Widening analyse(RecordComponentElement component, boolean widenCollections) {
    return walk(component, widenCollections, false);
  }

  /**
   * {@link #analyse}, reporting against the component each equal-priority generator conflict the
   * walk meets.
   *
   * <p>This is for the declaration pass: the processor asks it once for each component of the
   * record it is generating, with the settings the component's method is generated under. A
   * navigator walks into the same component again, on that record or on one that navigates into it,
   * but asks {@link #analyse} with the declaring record's settings, under which this walk goes at
   * least as deep. So a conflict is reported once however many navigators reach the component.
   *
   * @param component the component to analyse
   * @param widenCollections whether {@code ZERO_OR_MORE} SPI containers widen
   * @return the widening its generated method carries
   */
  public Widening analyseDeclaration(RecordComponentElement component, boolean widenCollections) {
    return walk(component, widenCollections, true);
  }

  /**
   * Walks a component's declared type into the widening its method carries.
   *
   * @param component the component to walk
   * @param widenCollections whether {@code ZERO_OR_MORE} SPI containers widen
   * @param report whether an equal-priority conflict the walk meets is reported against the
   *     component
   * @return the widening the component's method carries
   */
  private Widening walk(
      RecordComponentElement component, boolean widenCollections, boolean report) {
    TypeMirror componentType = component.asType();
    List<Step> steps = new ArrayList<>();
    DeclaredType declined = collect(component, report, componentType, widenCollections, 0, steps);
    // A null container has nothing in it to step into, so .nullable() rules the null out before
    // the container's own step runs. A container turned away at the outermost layer leaves no step
    // behind, so a @Nullable one widens through .nullable() alone: the method that yields
    // compiles, and the declaration is rejected all the same.
    if (NullableAnnotations.hasNullableAnnotation(component)) {
      steps.addFirst(new Step(StepKind.NULLABLE, null, null, null, null));
    }
    return new Widening(
        tier(steps),
        focusType(types, elements, componentType, steps, targetPackage),
        List.copyOf(steps),
        declined);
  }

  /**
   * Says, once, what the Kind analysis passed over on the component without acting on it: a
   * {@code @TraverseField} it could not apply, or a library witness it does not know.
   *
   * <p>Reported from the processor's one pass over a record's components rather than from the walk,
   * which a navigator runs again ({@link #analyse}) for every route into the component and which
   * never reaches the Kind analyser for a recognised container or a primitive.
   *
   * @param component the record component to inspect
   */
  public void reportPassedOver(RecordComponentElement component) {
    kindAnalyser.reportPassedOver(component);
  }

  /**
   * Peels the container layers off a type, appending one step for each.
   *
   * <p>Two kinds of container end the walk short of the leaf. A layer the current settings do not
   * widen is left alone, and a layer whose widening cannot be written is turned away and handed
   * back, so that the declaration can be rejected from the result the method is built from. Nothing
   * beneath either is looked at, because nothing beneath either is ever asked for an optic.
   *
   * @return the container turned away, or null when every layer reached was widened or left alone
   */
  private DeclaredType collect(
      RecordComponentElement component,
      boolean report,
      TypeMirror type,
      boolean widenCollections,
      int depth,
      List<Step> steps) {

    int before = steps.size();
    DeclaredType declined = collectLayer(component, report, type, widenCollections, depth, steps);
    // A nullable container inside another is ruled out before the walk steps into it, as the
    // component's own nullness is at the outermost layer. Only a layer that widened needs it: one
    // left alone is focused as it is, null included.
    if (depth > 0 && steps.size() > before && NullableAnnotations.isNullable(type)) {
      steps.add(before, new Step(StepKind.NULLABLE_LAYER, null, null, type, null));
    }
    return declined;
  }

  /**
   * Peels one container layer off a type and carries on into what it unwraps to.
   *
   * @return the container turned away, or null when every layer reached was widened or left alone
   */
  private DeclaredType collectLayer(
      RecordComponentElement component,
      boolean report,
      TypeMirror type,
      boolean widenCollections,
      int depth,
      List<Step> steps) {

    if (depth >= MAX_NESTING_DEPTH) {
      return null;
    }
    if (type.getKind() == TypeKind.ARRAY) {
      return spiCandidate(type)
          ? collectSpi(component, report, type, widenCollections, depth, steps)
          : null;
    }
    if (type.getKind() != TypeKind.DECLARED) {
      return null;
    }
    DeclaredType declaredType = (DeclaredType) type;
    TypeElement typeElement = (TypeElement) declaredType.asElement();
    String qualifiedName = typeElement.getQualifiedName().toString();

    StepKind recognised = RECOGNISED_CONTAINERS.get(qualifiedName);
    if (recognised != null) {
      // A raw or wildcard-carrying container casts its instance to the container as written.
      return descend(
          component,
          report,
          recognised,
          null,
          typeArgumentAt(declaredType, 0),
          ProcessorUtils.hasUndenotableTypeArguments(type) ? declaredType : null,
          widenCollections,
          depth,
          steps);
    }

    // A Kind field is read from the component's own declaration, so only the outermost layer of a
    // component can be one; a Kind nested inside a container is left to the container's element.
    if (depth == 0) {
      Optional<KindFieldInfo> kindInfo = kindAnalyser.analyse(component);
      if (kindInfo.isPresent()) {
        steps.add(
            new Step(
                kindStep(kindInfo.get()),
                kindInfo.get(),
                null,
                typeArgumentAt(declaredType, 1),
                castsKind(declaredType) ? declaredType : null));
        return null;
      }
    }
    return collectSpi(component, report, declaredType, widenCollections, depth, steps);
  }

  /**
   * Widens a layer through the SPI generator that supports it, leaves it alone, or turns it away.
   *
   * <p>A container the walk never steps into is never asked for an optic, so it is left alone
   * whether or not its widening could be written; only a container the walk would have stepped into
   * is turned away. An array has no type arguments to leave the optic undenotable, so it is never
   * turned away.
   *
   * @return the container turned away, or null when it was widened or left alone
   */
  private DeclaredType collectSpi(
      RecordComponentElement component,
      boolean report,
      TypeMirror container,
      boolean widenCollections,
      int depth,
      List<Step> steps) {

    // The component rides along at every layer, so on the reporting walk an equal-priority conflict
    // on a type reached only inside a container is reported against the declaration that reaches
    // it.
    return switch (spiLookup(container, report ? component : null)) {
      case SpiLookup.None _ -> null;
      // Only a declared type has type arguments to refuse, so a refused container is no array.
      case SpiLookup.Refused refused ->
          stepsInto(refused.generator(), widenCollections) ? (DeclaredType) container : null;
      case SpiLookup.Admitted admitted ->
          stepsInto(admitted.generator(), widenCollections)
              ? descend(
                  component,
                  report,
                  spiStep(admitted.generator()),
                  admitted.generator(),
                  spiElement(container, admitted.generator()),
                  null,
                  widenCollections,
                  depth,
                  steps)
              : null;
    };
  }

  /**
   * Whether the walk steps into a container this generator widens.
   *
   * <p>A {@code ZERO_OR_ONE} container is always stepped into. A {@code ZERO_OR_MORE} one is left
   * un-widened by default, for backwards compatibility: the method keeps the container itself in
   * focus until {@code widenCollections} says otherwise.
   */
  private static boolean stepsInto(TraversableGenerator generator, boolean widenCollections) {
    return generator.getCardinality() == Cardinality.ZERO_OR_ONE || widenCollections;
  }

  /** The step a generator's cardinality calls for. */
  private static StepKind spiStep(TraversableGenerator generator) {
    return generator.getCardinality() == Cardinality.ZERO_OR_ONE
        ? StepKind.SPI_ZERO_OR_ONE
        : StepKind.SPI_ZERO_OR_MORE;
  }

  /**
   * Records one layer and continues into the type it unwraps to.
   *
   * @return what the walk beneath this layer turned away, or null
   */
  private DeclaredType descend(
      RecordComponentElement component,
      boolean report,
      StepKind kind,
      TraversableGenerator generator,
      TypeMirror innerType,
      TypeMirror undenotableContainer,
      boolean widenCollections,
      int depth,
      List<Step> steps) {

    steps.add(new Step(kind, null, generator, innerType, undenotableContainer));
    return innerType == null
        ? null
        : collect(component, report, innerType, widenCollections, depth + 1, steps);
  }

  /** The step a Kind field's cardinality semantics call for. */
  private static StepKind kindStep(KindFieldInfo kindInfo) {
    return switch (kindInfo.semantics()) {
      case EXACTLY_ONE -> StepKind.KIND_EXACTLY_ONE;
      case ZERO_OR_ONE -> StepKind.KIND_ZERO_OR_ONE;
      case ZERO_OR_MORE -> StepKind.KIND_ZERO_OR_MORE;
    };
  }

  /** The tier a chain arrives at, composing the lattice across its layers. */
  private static Tier tier(List<Step> steps) {
    Tier tier = Tier.FOCUS;
    for (Step step : steps) {
      tier = tier.widen(step.kind().tier());
    }
    return tier;
  }

  /** The type the widened path focuses on: what the last layer peeled unwraps to. */
  private static TypeName focusType(
      Types types,
      Elements elements,
      TypeMirror componentType,
      List<Step> steps,
      String targetPackage) {
    if (steps.isEmpty()) {
      return ProcessorUtils.typeNameOf(types, elements, componentType, targetPackage).box();
    }
    Step last = steps.getLast();
    return switch (last.kind()) {
      // .nullable() rules out the null rather than unwrapping, so the component stays in focus -
      // but without the annotation that put the step there. Affines.nullable() is
      // Affine<@Nullable A, A>: the widening is what makes the focus non-null, and repeating
      // @Nullable on it would describe a value the affine never yields.
      case NULLABLE ->
          nullRuledOut(
              ProcessorUtils.typeNameOf(types, elements, componentType, targetPackage).box());
      case KIND_EXACTLY_ONE, KIND_ZERO_OR_ONE, KIND_ZERO_OR_MORE -> last.kindInfo().elementType();
      case OPTIONAL,
          MAYBE,
          LIST,
          SET,
          COLLECTION,
          SPI_ZERO_OR_ONE,
          SPI_ZERO_OR_MORE,
          NULLABLE_LAYER ->
          elementOf(types, elements, last, targetPackage);
    };
  }

  /**
   * The component's name with a nullness annotation on the component itself dropped.
   *
   * <p>Only the outermost one goes: {@code @Nullable Map<String, @Nullable String>}, which the
   * default settings leave to {@code .nullable()} alone, focuses a present {@code
   * Map<String, @Nullable String>}, whose values are still as nullable as they were written.
   * Anything else the author wrote at that position stays, because it is only the nullness the
   * widening consumed.
   */
  private static TypeName nullRuledOut(TypeName name) {
    List<AnnotationSpec> kept =
        name.annotations().stream()
            .filter(
                annotation ->
                    !NullableAnnotations.NULLABLE_ANNOTATION_NAMES.contains(
                        annotation.type().toString()))
            .toList();
    return kept.size() == name.annotations().size()
        ? name
        : name.withoutAnnotations().annotated(kept);
  }

  /**
   * The Focus path a widening starts from, over the lens on one record component: {@code
   * FocusPath.of(Lens.of(Person::name, (source, newValue) -> new Person(newValue)), "name")}, read
   * through {@link AccessorFunction#of}. The component's name rides along as the path's field-name
   * segment, so a generated path self-locates.
   *
   * <p>A widened path is the receiver of its first step's call, such as {@code .some(...)} or
   * {@code .each(...)}, so the lens has no target type to take its type arguments from. Where
   * another method shares the accessor's name, the read is inexact, and javac would look it up on
   * {@code Object}, so the lens names its type arguments: {@code Lens.<Person,
   * Optional<String>>of(...)}. The component's type is named rather than taken from a lambda's
   * return, which javac captures: a {@code List<? extends Number>} would come back as a {@code
   * List<CAP#1>} that the step's cast does not take.
   *
   * <p>The lens names them as well where the component's own type arguments include a wildcard, as
   * in {@code List<? extends Number>}. JDK 27's javac keeps the capture in the lens's type, so the
   * path would be a {@code FocusPath<Person, List<CAP#1>>}, which neither a step's cast to the
   * container as written nor a return type that names the wildcard takes; earlier javac releases
   * took both.
   *
   * <p>The lens names them too where a nullable type variable sits inside the component's type, as
   * in {@code List<@Nullable T>} ({@link NullableAnnotations#hasNullableTypeVariableInside}). A
   * nullness checker that infers the lens from its read alone, as NullAway does, reads that
   * argument as {@code T}, and the step then does not take the lens.
   *
   * @param elements the round's element utilities
   * @param types the round's type utilities
   * @param record the record the lens reads and rebuilds
   * @param recordTypeName how the generated code writes {@code record}
   * @param component the component the lens focuses
   * @param steps the layers the path widens through, empty when nothing widens
   * @param targetPackage the package the path is written into
   * @return the path, with no widening applied
   */
  static CodeBlock componentPath(
      Elements elements,
      Types types,
      TypeElement record,
      TypeName recordTypeName,
      RecordComponentElement component,
      List<Step> steps,
      String targetPackage) {
    String name = component.getSimpleName().toString();
    CodeBlock lens =
        !steps.isEmpty()
                && (AccessorFunction.overloaded(elements, types, record, name, targetPackage)
                    || NullableAnnotations.hasNullableTypeVariableInside(component.asType())
                    || hasWildcardArgument(component.asType()))
            ? CodeBlock.of(
                "$T.<$T, $T>of",
                Lens.class,
                recordTypeName,
                ProcessorUtils.typeNameOf(types, elements, component.asType(), targetPackage).box())
            : CodeBlock.of("$T.of", Lens.class);
    return CodeBlock.of(
        "$T.of($L($L, (source, newValue) -> new $T($L)), $S)",
        FOCUS_PATH_CLASS,
        lens,
        AccessorFunction.of(elements, types, record, recordTypeName, name, targetPackage),
        recordTypeName,
        ProcessorUtils.rebuildArguments(record, name),
        name);
  }

  /** Whether a wildcard is one of a declared type's own type arguments. */
  private static boolean hasWildcardArgument(TypeMirror type) {
    return type.getKind() == TypeKind.DECLARED
        && ((DeclaredType) type)
            .getTypeArguments().stream()
                .anyMatch(argument -> argument.getKind() == TypeKind.WILDCARD);
  }

  /**
   * Builds the chained widening expression a {@link Widening} emits.
   *
   * <p>For example, {@code Optional<List<String>>} produces {@code
   * .some(FocusPaths.optionalSome()).each(EachInstances.listEach())}, and {@code Either<E, Map<K,
   * V>>} produces {@code .some(Affines.eitherRight()).each(EachInstances.mapValuesEach())}.
   *
   * @param types the round's type utilities, which read a class value against its member's bound
   * @param elements the round's element utilities, which read a deprecation
   * @param steps the layers to render
   * @param args the mutable list of JavaPoet arguments, appended to for SPI import resolution
   * @param targetPackage the package the expression is written into
   * @return the chained expression, empty when nothing widens
   */
  public static String expression(
      Types types, Elements elements, List<Step> steps, List<Object> args, String targetPackage) {
    StringBuilder expression = new StringBuilder();
    for (Step step : steps) {
      // Rendered as a value rather than appended arm by arm: the kinds are the whole enum,
      // and a switch expression says so without a default arm nothing can reach.
      expression.append(
          switch (step.kind()) {
            case OPTIONAL ->
                typedInstance(
                    types,
                    elements,
                    "some",
                    AFFINE_CLASS,
                    FOCUS_PATHS_CLASS,
                    "optionalSome",
                    step,
                    args,
                    targetPackage);
            case MAYBE ->
                typedInstance(
                    types,
                    elements,
                    "some",
                    AFFINE_CLASS,
                    AFFINES_CLASS,
                    "just",
                    step,
                    args,
                    targetPackage);
            case LIST ->
                typedInstance(
                    types,
                    elements,
                    "each",
                    EACH_CLASS,
                    EACH_INSTANCES_CLASS,
                    "listEach",
                    step,
                    args,
                    targetPackage);
            case SET ->
                typedInstance(
                    types,
                    elements,
                    "each",
                    EACH_CLASS,
                    EACH_INSTANCES_CLASS,
                    "setEach",
                    step,
                    args,
                    targetPackage);
            case COLLECTION ->
                typedInstance(
                    types,
                    elements,
                    "each",
                    EACH_CLASS,
                    EACH_INSTANCES_CLASS,
                    "collectionEach",
                    step,
                    args,
                    targetPackage);
            case NULLABLE -> ".nullable()";
            case NULLABLE_LAYER -> stockInstance("some", AFFINES_CLASS, "nullable", args);
            case SPI_ZERO_OR_ONE -> ".some(" + opticExpression(step, args) + ")";
            case SPI_ZERO_OR_MORE -> ".each(" + opticExpression(step, args) + ")";
            case KIND_EXACTLY_ONE, KIND_ZERO_OR_ONE ->
                traverseEach(types, elements, step, args, targetPackage) + ".headOption()";
            case KIND_ZERO_OR_MORE -> traverseEach(types, elements, step, args, targetPackage);
          });
    }
    return expression.toString();
  }

  /**
   * The warning suppression a method that widens a component carries: {@code rawtypes} where the
   * component's type or its record's type-parameter bounds name a raw type, {@code unchecked} where
   * a layer's instance is cast to a raw or wildcard container, and {@code deprecation} or {@code
   * removal} where a type it writes out or a member it calls is deprecated, as {@link
   * ProcessorUtils#rebuildLints} finds them.
   *
   * @param elements the round's element utilities, which read a deprecation
   * @param types the round's type utilities, which find the record's canonical constructor
   * @param component the component the method widens
   * @param record the record that declares it, which the method's body reads and rebuilds, and
   *     whose type parameters it redeclares
   * @param steps the layers its widening renders
   * @return the one suppression annotation the method needs, or none
   */
  public static List<AnnotationSpec> warningSuppression(
      Elements elements,
      Types types,
      RecordComponentElement component,
      TypeElement record,
      List<Step> steps) {
    return ProcessorUtils.suppression(
        Stream.concat(
                ProcessorUtils.rebuildLints(elements, types, component.asType(), record).stream(),
                steps.stream().anyMatch(step -> step.undenotableContainer() != null)
                    ? Stream.of(Lint.UNCHECKED)
                    : Stream.<Lint>empty())
            .toList());
  }

  /** A widening through one of the stock {@code Affines} or {@code EachInstances} factories. */
  private static String stockInstance(
      String method, ClassName factories, String factory, List<Object> args) {
    args.add(factories);
    return "." + method + "($T." + factory + "())";
  }

  /**
   * A widening through a stock instance typed for the layer's own container. Where the container's
   * own type arguments are raw or a wildcard, the instance, typed for the element they stand for,
   * is cast to the container as written.
   */
  private static String typedInstance(
      Types types,
      Elements elements,
      String method,
      ClassName opticType,
      ClassName factories,
      String factory,
      Step step,
      List<Object> args,
      String targetPackage) {
    if (step.undenotableContainer() == null) {
      return stockInstance(method, factories, factory, args);
    }
    TypeName element = elementOf(types, elements, step, targetPackage);
    String cast = castTo(types, elements, opticType, step, element, args, targetPackage);
    args.addAll(List.of(factories, element));
    return "." + method + "(" + cast + "$T.<$T>" + factory + "())";
  }

  /**
   * The cast a layer's instance takes to the container as written, with its arguments appended.
   *
   * <p>A nullness annotation on the container is left out: the step before has ruled the null out,
   * so the path this instance widens focuses on the container without it.
   */
  private static String castTo(
      Types types,
      Elements elements,
      ClassName opticType,
      Step step,
      TypeName element,
      List<Object> args,
      String targetPackage) {
    args.addAll(
        List.of(
            opticType,
            nullRuledOut(
                ProcessorUtils.typeNameOf(
                    types, elements, step.undenotableContainer(), targetPackage)),
            element,
            opticType));
    return "($T<$T, $T>) ($T<?, ?>) ";
  }

  /**
   * The {@code each(EachInstances.fromTraverse(...))} a Kind field widens through.
   *
   * <p>The type parameters are written out because javac has nothing else to infer the witness and
   * element from. A wildcard element casts the instance to the {@code Kind} as written.
   */
  private static String traverseEach(
      Types types, Elements elements, Step step, List<Object> args, String targetPackage) {
    KindFieldInfo kindInfo = step.kindInfo();
    String witnessType = kindInfo.witnessType();
    if (kindInfo.isParameterised() && !kindInfo.witnessTypeArgs().isEmpty()) {
      witnessType = witnessType + "<" + kindInfo.witnessTypeArgs() + ">";
    }
    String cast =
        step.undenotableContainer() == null
            ? ""
            : castTo(
                types, elements, EACH_CLASS, step, kindInfo.elementType(), args, targetPackage);
    // Passed as arguments, not spliced into the format, which would read a '$' in a name as one
    // of its own.
    args.addAll(
        List.of(
            EACH_INSTANCES_CLASS,
            witnessType,
            kindInfo.elementType(),
            kindInfo.traverseExpression()));
    return ".each(" + cast + "$T.<$L, $L>fromTraverse($L))";
  }

  /**
   * Whether a Kind field's instance is cast to the field as written: its own arguments are raw or a
   * wildcard, or a wildcard sits anywhere in its witness, which the analysis names concretely.
   */
  private static boolean castsKind(DeclaredType kind) {
    return ProcessorUtils.hasUndenotableTypeArguments(kind)
        || containsWildcard(kind.getTypeArguments().getFirst());
  }

  /** Whether a wildcard appears in a type, at any depth of its type arguments. */
  private static boolean containsWildcard(TypeMirror type) {
    return type.getKind() == TypeKind.WILDCARD
        || (type.getKind() == TypeKind.DECLARED
            && ((DeclaredType) type)
                .getTypeArguments().stream().anyMatch(WideningAnalysis::containsWildcard));
  }

  /**
   * The element a cast layer's instance is typed for: the bound its arguments stand for.
   *
   * <p>An {@code Optional} or a {@code Maybe} holds no null, so where its instance is cast, a
   * nullness annotation on that bound is left out: {@code Maybe<? extends @Nullable String>} holds
   * a {@code String}, and {@code Affines.just()} is typed for a non-null element.
   */
  private static TypeName elementOf(
      Types types, Elements elements, Step step, String targetPackage) {
    if (step.innerType() == null) {
      return ClassName.get(Object.class);
    }
    TypeName element =
        ProcessorUtils.typeNameOf(types, elements, step.innerType(), targetPackage).box();
    return step.undenotableContainer() != null
            && (step.kind() == StepKind.OPTIONAL || step.kind() == StepKind.MAYBE)
        ? nullRuledOut(element)
        : element;
  }

  /** Resolves a generator's optic expression, collecting the imports it names into {@code args}. */
  private static String opticExpression(Step step, List<Object> args) {
    TraversableGenerator generator = step.generator();
    return OpticExpressionResolver.resolve(
        generator.generateOpticExpression(), generator.getRequiredImports(), args);
  }

  /**
   * Whether the SPI is the one asked how this type widens: an array of a reference type, or a
   * declared type other than the Optional, Maybe, List, Set and Collection the analysis recognises
   * by name.
   *
   * <p>An array of a primitive type is not one, though {@code @GenerateTraversals} traverses it
   * through the same generator: {@code EachInstances.arrayEach()} is {@code Each<A[], A>}, and no
   * primitive is an {@code A}.
   *
   * @param type any type
   * @return true when a generator, if one supports the type, decides its widening
   */
  public static boolean spiCandidate(TypeMirror type) {
    return switch (type.getKind()) {
      case ARRAY -> !((ArrayType) type).getComponentType().getKind().isPrimitive();
      case DECLARED -> !RECOGNISED_CONTAINERS.containsKey(qualifiedNameOf(type));
      default -> false;
    };
  }

  /**
   * The element an SPI container focuses on under its generator: an array's component type, or the
   * type argument at the generator's focus index.
   *
   * @param container an array or a declared type the generator supports
   * @param generator the generator that supports it
   * @return the element, with a wildcard resolved to the type it stands for, or null when the
   *     container is raw or the wildcard resolves to no type at all
   */
  public static TypeMirror spiElement(TypeMirror container, TraversableGenerator generator) {
    return container instanceof ArrayType arrayType
        ? arrayType.getComponentType()
        : typeArgumentAt((DeclaredType) container, generator.getFocusTypeArgumentIndex());
  }

  /** The qualified name of a declared type's element. */
  private static String qualifiedNameOf(TypeMirror type) {
    return ((TypeElement) ((DeclaredType) type).asElement()).getQualifiedName().toString();
  }

  /**
   * The type argument at the index, with a wildcard resolved to the type it stands for.
   *
   * @param declaredType the container
   * @param index the argument to read
   * @return the resolved argument, or null when the container is raw or the wildcard resolves to no
   *     type at all
   */
  private static TypeMirror typeArgumentAt(DeclaredType declaredType, int index) {
    List<? extends TypeMirror> args = declaredType.getTypeArguments();
    if (index >= args.size()) {
      return null;
    }
    return ProcessorUtils.resolveWildcard(args.get(index));
  }

  /**
   * What the SPI has to say about a container.
   *
   * <p>Classified once, here, so that no site ever holds a bare generator for a container whose
   * widening cannot be written. Each site chooses what to do with a refused one: the walk turns it
   * away and {@linkplain Widening#declined() records it}, the navigator declines to step into it,
   * and the navigator's turned-away check asks what it would have reached.
   */
  public sealed interface SpiLookup {

    /**
     * Nothing on the annotation processor path widens the type: no generator supports it, or the
     * one that does names no optic expression.
     */
    record None() implements SpiLookup {}

    /**
     * A generator supports the type, but the widening it would emit cannot be written.
     *
     * <p>A generator that names an optic instance — {@code .some(Affines.eitherRight())}, {@code
     * .each(EachInstances.mapValuesEach())} — has that instance's type arguments inferred from the
     * field type, which a raw or wildcard-carrying container gives javac no way to do.
     *
     * <p>Such a container is left un-widened, and its declaration is rejected where it is written
     * rather than inside generated source.
     *
     * <p>What a refusal's diagnostic says of the generator is read here, when the lookup is made,
     * so that no site reaches into the refused arm for the generator to ask it.
     *
     * @param generator the generator that supports the type
     * @param element the resolved element, or null for a raw or unbounded container
     * @param orderedByWildcard whether the generator orders the container by a wildcard, which
     *     {@code @GenerateTraversals} cannot rebuild either: see {@link
     *     GeneratorRegistry#ordersByWildcard}
     */
    record Refused(TraversableGenerator generator, TypeMirror element, boolean orderedByWildcard)
        implements SpiLookup {}

    /**
     * A generator supports the type and its widening can be written.
     *
     * @param generator the generator to widen with
     */
    record Admitted(TraversableGenerator generator) implements SpiLookup {}
  }

  /**
   * Classifies what the SPI has to say about {@code type}, reading the highest-priority generator
   * from the {@link GeneratorRegistry} every generator-choosing site reads.
   *
   * <p>A generator that names no optic expression, an empty or blank one, classifies as {@link
   * SpiLookup.None}, so its container is left in focus at every site: the static method, the
   * navigator and the turned-away check all read this one answer.
   *
   * <p>It reports nothing: an equal-priority conflict on the type is reported by the declaration
   * pass's walk, {@link #analyseDeclaration}, against the component that reaches it.
   *
   * @param type the type to look up
   * @return none, a refused generator, or an admitted one
   */
  public SpiLookup spiLookup(TypeMirror type) {
    return spiLookup(type, null);
  }

  /**
   * {@link #spiLookup(TypeMirror)}, reporting an equal-priority conflict against {@code component}.
   *
   * @param type the type to look up
   * @param component the record component to report an equal-priority conflict against, or null to
   *     report nothing
   * @return none, a refused generator, or an admitted one
   */
  private SpiLookup spiLookup(TypeMirror type, Element component) {
    TraversableGenerator generator = generatorRegistry.generatorFor(type, component);
    if (generator == null || generator.generateOpticExpression().isBlank()) {
      return new SpiLookup.None();
    }
    return ProcessorUtils.hasUndenotableTypeArguments(type)
        ? new SpiLookup.Refused(
            generator,
            spiElement(type, generator),
            // A type with arguments to refuse is a declared one.
            GeneratorRegistry.ordersByWildcard((DeclaredType) type, generator))
        : new SpiLookup.Admitted(generator);
  }
}
