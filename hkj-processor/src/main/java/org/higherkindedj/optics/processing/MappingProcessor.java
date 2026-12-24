// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.optics.processing;

import com.google.auto.service.AutoService;
import com.palantir.javapoet.AnnotationSpec;
import com.palantir.javapoet.ArrayTypeName;
import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.FieldSpec;
import com.palantir.javapoet.JavaFile;
import com.palantir.javapoet.MethodSpec;
import com.palantir.javapoet.ParameterizedTypeName;
import com.palantir.javapoet.TypeName;
import com.palantir.javapoet.TypeSpec;
import com.palantir.javapoet.TypeVariableName;
import com.palantir.javapoet.WildcardTypeName;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.StringJoiner;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import javax.annotation.processing.AbstractProcessor;
import javax.annotation.processing.ProcessingEnvironment;
import javax.annotation.processing.Processor;
import javax.annotation.processing.RoundEnvironment;
import javax.annotation.processing.SupportedAnnotationTypes;
import javax.annotation.processing.SupportedOptions;
import javax.lang.model.SourceVersion;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.Name;
import javax.lang.model.element.RecordComponentElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.TypeParameterElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.ArrayType;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.ExecutableType;
import javax.lang.model.type.IntersectionType;
import javax.lang.model.type.PrimitiveType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.type.TypeVariable;
import javax.lang.model.type.WildcardType;
import javax.lang.model.util.ElementFilter;
import javax.lang.model.util.Elements;
import javax.lang.model.util.Types;
import org.higherkindedj.optics.annotations.ArityCeilings;
import org.higherkindedj.optics.annotations.Flatten;
import org.higherkindedj.optics.annotations.GenerateMapping;
import org.higherkindedj.optics.annotations.GenerateMerge;
import org.higherkindedj.optics.annotations.MapField;
import org.higherkindedj.optics.annotations.MapKey;
import org.higherkindedj.optics.annotations.OptionalBridge;
import org.higherkindedj.optics.annotations.ReadOnly;
import org.higherkindedj.optics.annotations.Unmapped;
import org.higherkindedj.optics.processing.NullnessReading.NonNullSite;
import org.higherkindedj.optics.processing.NullnessReading.NullableLevel;
import org.higherkindedj.optics.processing.NullnessReading.Written;
import org.higherkindedj.optics.processing.internal.Diagnostics;
import org.higherkindedj.optics.processing.internal.GeneratedNames;
import org.higherkindedj.optics.processing.internal.NamingConvention;
import org.higherkindedj.optics.processing.internal.Reachability;
import org.higherkindedj.optics.processing.internal.Reachability.Crossing;
import org.higherkindedj.optics.processing.internal.TypeKey;
import org.higherkindedj.optics.processing.util.Lint;
import org.higherkindedj.optics.processing.util.ProcessorUtils;

/**
 * Annotation processor for {@code @GenerateMapping}: the bidirectional record↔DTO mapper.
 *
 * <p>For an interface {@code UserMapping extends MappingSpec<User, UserDto>} it generates a
 * same-package {@code UserMappingImpl} with a total {@code build(User) : UserDto} and an
 * accumulating {@code parse(UserDto) : Validated<NonEmptyList<FieldError>, User>} assembled with
 * {@code Validated.fields()}, so every parse failure is located by component name. Components match
 * by identical name and type — unless an explicit leaf overrides the copy (so a {@code
 * ValidatedPrism<X, X>} can validate or normalise a same-typed component); differing components
 * resolve through a validated leaf (a spec {@code default} method named after the component
 * returning {@code ValidatedPrism<Wire, Domain>}), through another spec in this compilation or, via
 * the classpath index ({@code MappingIndexes}), in a dependency (nesting — a full mapping's impl
 * exposes {@code asValidatedPrism()}, and a one-directional bean mapping's impl the half it has, so
 * a whole mapping plugs in wherever its direction is used), or lift through {@code List}/{@code
 * Optional} containers of either. {@code Map} components lift their values the same way; keys are
 * identity-only and must match exactly on both sides, and each entry's parse failures are located
 * by its key. {@code @MapField} declares renames. A wire component with no domain counterpart can
 * be a derived field: a spec {@code default} method named after the wire component returning {@code
 * Getter<Domain, WireComponentType>}. {@code build} fills it with the getter applied to the whole
 * domain value; {@code parse} ignores it (the data is derivable), and a spec with any derived field
 * never emits {@code asIso()}. A wire with fewer components maps as a lossy projection: {@code
 * build} plus a lawful {@code asLens()} write-back when every projected read is total, or a
 * validated {@code patch(domain, wire)} write-back when any component maps through a leaf, a nested
 * spec, a container lifting either of those, or a bridge, or reads a bean's reference property; an
 * identity container copies element for element, so on a record wire it keeps the lens; no {@code
 * parse} either way (truthful types). Sealed interface pairs dispatch {@code build}/{@code parse}
 * over their permitted subtype pairs, each delegating to its own spec.
 *
 * <p>One null doctrine covers both wire shapes: every reference-typed {@code parse} read is
 * null-guarded into a located {@code FieldError} — an unset bean property is null, and a JSON
 * binder leaves a missing record component null just the same — so a component-level null is a
 * located, accumulated invalid, never an exception. The doctrine reaches inside containers too,
 * identity-copied ones included: a null <em>element</em> or map <em>value</em> locates by its index
 * or key ({@code emails.1: must not be null}), a null map <em>key</em>, which has nothing to locate
 * by, is the unlocated {@code must not contain a null key}, and a null inside a key that is itself
 * a container locates under the key's rendering. What stays the caller-contract {@code
 * requireNonNull}: a null wire itself. What stays bean-only is the <em>absence</em> contract: only
 * a bean property is legitimately unset, so only bean guards cost the Iso tier — {@code asIso()} is
 * truthful for an all-primitive bean, while a lossless record mapping keeps it with the parse-iso
 * coherence law scoped to wires whose reference components are non-null and whose values the domain
 * accepts. A record wire whose declaration says a component, or an element or map key its copy
 * scans, may be null, where the domain's says it may not, is the exception: {@code parse} refuses
 * that null, so the mapping offers no total optic that would hand it over ({@link
 * #readsNullableIntoNonNull}).
 *
 * <p>Once every component has parsed, the domain's canonical constructor runs inside a {@link
 * GuardedConstruction guard}: a {@code RuntimeException} it throws (the record's own invariant)
 * becomes a {@code FieldError} at the record's path, in {@code parse}, the validated {@code patch}
 * and a flattened group alike. The total optics, {@code asIso().reverseGet} and {@code
 * asLens().set}, cannot return an error, so there it propagates.
 *
 * <p>The wire may be a bean-shaped class instead of a record ({@link WireShape}): {@code build}
 * fills it through setters or a builder and {@code parse} reads it through getters; a domain {@code
 * Optional<T>} bridges to a nullable bean property {@code T}. A bean projection with a reference
 * property maps as the validated {@code patch}, since that property can read null; an all-primitive
 * one keeps the {@code asLens()} projection.
 *
 * <p>A bean crossed one way only maps that way. A bean with getters and no way to be written emits
 * {@code parse} and {@code asValidatedParse()} and no {@code build}; one that can be written but
 * declares no getter emits {@code build} and {@code asValidatedBuild()} and no {@code parse}. The
 * bean's shape decides, and a note says which way it maps and why. Such a mapping nests wherever
 * only its direction is used: a parse-only spec in a parse-only mapping, an {@code UpdateSpec} or a
 * merge fill, and a build-only spec in a build-only mapping.
 *
 * <p>A two-way bean may also carry a read-only property, a getter with no setter that a {@link
 * ReadOnly} marker names: {@code parse} reads it and {@code build} leaves it out. {@code parse}
 * then cannot read back what {@code build} wrote, so the Impl carries both directions as halves,
 * {@code asValidatedParse()} and {@code asValidatedBuild()}, and no {@code asValidatedPrism()} or
 * {@code asIso()}. It nests wherever one direction is used alone, and in a mapping that builds and
 * parses, which then takes the two halves too, each direction through its own half, as does a
 * sealed dispatch over it. The registry infers that tier before any spec is processed, by
 * classifying each spec silently (see {@link #scanRegistry}), and a note says so.
 *
 * <p>The same bridge reaches a <em>record</em> wire by opt-in ({@link OptionalBridge}), never
 * implicitly: a record component is null-is-an-error by default and that stays the default, so a
 * domain {@code Optional<T>} against a nullable record component {@code T} bridges only where the
 * spec marks the component — on a bare abstract marker when the element copies or nests through the
 * element pair's own spec, or on the component's {@code default} leaf when a leaf converts it.
 * Either way the correspondence is the bean bridge's, so the two wire shapes share one emission and
 * one law.
 *
 * <p>A spec extending {@code UpdateSpec<Domain, Wire>} ({@link
 * org.higherkindedj.optics.annotations.UpdateSpec}) opts into the opposite null contract: a null
 * bean property means <em>absent — leave unchanged</em> rather than invalid. Such a spec emits only
 * {@code updateFrom(Wire) : Edits.Accumulated<Domain>}, folding the present (non-null) properties
 * into an {@code Update} via {@code Edits.accumulate} — no {@code build}, {@code parse}, or {@code
 * as*} tier. A primitive wire property (which can never be absent) is rejected with a diagnostic,
 * and an {@code UpdateSpec} never registers for nesting (it has no {@code parse}). The two clauses
 * are exclusive: a spec declaring both is refused at the declaration, since one Impl carries one
 * tier and the sparse one would win.
 *
 * <p>A spec method that collides with a member the Impl emits for the classified tier is rejected
 * with a diagnostic at the spec: a colliding {@code default} would otherwise be silently overridden
 * by the generated method, or — with a different return type — fail javac inside the generated
 * file. Overloads with a different erased signature, and static or private spec methods (never
 * inherited by the Impl), stay legal. The private static {@code hkj$ifPresent} guard sits in the
 * {@code $} namespace JLS 3.8 reserves for generated code, so no ordinary spec method can collide
 * with it or capture its call sites, and the sweep never reserves it.
 *
 * <p>The Impl is a top-level class in the spec's package, so every type the mapping crosses has to
 * be visible from there: the spec, its domain and wire, each component the wire carries on both
 * sides, and the members the Impl stubs or stores. A private type nested beside the spec, or a
 * package-private one from another package, is refused at the spec rather than left to fail inside
 * the generated file. A domain component the wire does not carry is carried over unnamed, so it is
 * exempt.
 */
@AutoService(Processor.class)
@SupportedAnnotationTypes("org.higherkindedj.optics.annotations.GenerateMapping")
@SupportedOptions(MappingIndexes.OPTION)
public class MappingProcessor extends AbstractProcessor {

  static final String TAG = "@GenerateMapping";
  private static final String MAPPING_SPEC = "org.higherkindedj.optics.annotations.MappingSpec";
  private static final String UPDATE_SPEC = "org.higherkindedj.optics.annotations.UpdateSpec";
  private static final String VALIDATED_PRISM = "org.higherkindedj.optics.validated.ValidatedPrism";
  private static final String GETTER = "org.higherkindedj.optics.Getter";

  /**
   * The containers whose ELEMENTS lift, in the order they are probed. Both emit the same text —
   * {@code ValidatedPrism}'s bulk forms are overloaded on the container — so the pair's own type
   * chooses, and the one {@code Kind.ELEMENTS} covers them both.
   */
  private static final List<String> ELEMENT_CONTAINERS = List.of("java.util.List", "java.util.Set");

  /** The containers lifting takes, each of which a pair must declare exactly to lift. */
  private static final List<String> LIFTABLE_CONTAINERS =
      List.of("java.util.List", "java.util.Set", "java.util.Optional", "java.util.Map");

  /**
   * The field holding an Impl's {@code asValidatedPrism()}, {@code asValidatedParse()} or {@code
   * asValidatedBuild()}, whichever its tier has, when it has only one of the three.
   */
  private static final String ADAPTER_FIELD = "hkj$adapter";

  /**
   * The fields holding the two halves of an Impl reading a read-only property, which has both
   * {@code asValidatedParse()} and {@code asValidatedBuild()} and no {@code asValidatedPrism()}.
   */
  private static final String PARSE_ADAPTER_FIELD = "hkj$parseAdapter";

  private static final String BUILD_ADAPTER_FIELD = "hkj$buildAdapter";

  private static final ClassName VALIDATED_PRISM_TYPE =
      ClassName.get("org.higherkindedj.optics.validated", "ValidatedPrism");
  private static final ClassName VALIDATED_PARSE_TYPE =
      ClassName.get("org.higherkindedj.optics.validated", "ValidatedParse");
  private static final ClassName VALIDATED_BUILD_TYPE =
      ClassName.get("org.higherkindedj.optics.validated", "ValidatedBuild");
  private static final ClassName EDITS = ClassName.get("org.higherkindedj.optics.edit", "Edits");
  private static final ClassName EDIT = ClassName.get("org.higherkindedj.optics.edit", "Edit");
  private static final ClassName FALLIBLE_EDIT =
      ClassName.get("org.higherkindedj.optics.edit", "FallibleEdit");
  private static final String FIELD_MASK = "com.google.protobuf.FieldMask";
  private static final ClassName ACCUMULATED =
      ClassName.get("org.higherkindedj.optics.edit", "Edits", "Accumulated");
  private static final ClassName SETTER = ClassName.get("org.higherkindedj.optics", "Setter");
  private static final ClassName LENS = ClassName.get("org.higherkindedj.optics", "Lens");
  private static final ClassName VALIDATED =
      ClassName.get("org.higherkindedj.hkt.validated", "Validated");
  private static final ClassName FIELD_ERROR =
      ClassName.get("org.higherkindedj.hkt.validated", "FieldError");
  private static final ClassName NEL =
      ClassName.get("org.higherkindedj.hkt.nonemptylist", "NonEmptyList");
  private static final ClassName GENERATED =
      ClassName.get("org.higherkindedj.optics.annotations", "Generated");
  private static final ClassName OBJECTS = ClassName.get("java.util", "Objects");

  /**
   * The names a leg's expression can see, which the element lambdas of a {@link NullScan} or a
   * {@link ContainerCopy} must not shadow: the reading methods' parameters, and the {@code v} a
   * lifted or bridged leg's own lambda binds.
   */
  private static final Set<String> SCAN_SCOPE = Set.of("wire", "domain", "v");

  /**
   * The names a sparse update's setter can see, which the element lambdas of the copy it makes on
   * each apply must not shadow: {@code updateFrom}'s parameter, and the record and value the
   * setter's own lambda binds.
   */
  private static final Set<String> SETTER_SCOPE = Set.of("wire", "c", "v");

  /** The interfaces met but not processed yet: arriving this round, or waiting for a later one. */
  private final Set<TypeKey> unprocessed = new LinkedHashSet<>();

  /** The leaves each spec's Impl calls, so the Impl reads each one once. */
  private final LeafCache leafCache = new LeafCache();

  /**
   * Whether this processor classifies for the registry (see {@link #withInferredHalves}): a spec
   * that builds and parses then returns what it nests as soon as it is classified, before any Impl
   * is emitted or the checks on emitting one run. Its environment, a {@link SilentEnvironment}, is
   * what keeps it quiet.
   */
  private final boolean silent;

  /** Creates a new MappingProcessor. */
  public MappingProcessor() {
    this(false);
  }

  private MappingProcessor(boolean silent) {
    this.silent = silent;
  }

  @Override
  public SourceVersion getSupportedSourceVersion() {
    return SourceVersion.latestSupported();
  }

  /**
   * Processes the specs that can be classified this round. A spec naming a type another processor
   * has not written yet, or another spec's Impl, waits for the round that brings it, and so does a
   * spec nesting one waiting for such a type (see {@link WaitingSpecs}). A spec reading a type
   * javac hides is refused (see {@link WaitingSpecs#refusedHidden}). A declaration refused for its
   * kind is refused where it stands.
   */
  @Override
  public boolean process(Set<? extends TypeElement> annotations, RoundEnvironment roundEnv) {
    Elements elements = processingEnv.getElementUtils();
    Set<? extends Element> annotated = roundEnv.getElementsAnnotatedWith(GenerateMapping.class);
    if (Diagnostics.refusesBelowJava16(
        processingEnv.getMessager(),
        processingEnv.getSourceVersion(),
        annotated,
        "@GenerateMapping")) {
      return true;
    }
    annotated.stream()
        .filter(element -> element.getKind() != ElementKind.INTERFACE)
        .forEach(element -> processSpec(element, List.of()));
    WaitingSpecs.bring(elements, roundEnv);
    WaitingSpecs.refuseHiddenSpecs(processingEnv.getMessager(), TAG, annotated);
    unprocessed.addAll(WaitingSpecs.interfaces(elements, annotated));
    List<TypeElement> specs = WaitingSpecs.meetMappings(elements, annotated);
    // Every merge spec the compilation has met, recorded here too, as this processor runs first in
    // a round and has to tell a merge's Impl a spec names from a type another processor writes.
    List<TypeElement> merges =
        WaitingSpecs.meetMerges(elements, roundEnv.getElementsAnnotatedWith(GenerateMerge.class));
    // Nothing is written in the last round, which javac also makes of the round after an error: a
    // spec still waiting then generates nothing, and one waiting for another spec's Impl says why,
    // unless an error, or a warning under -Werror, ended the rounds early, as that is the one to
    // correct.
    if (roundEnv.processingOver()) {
      if (!roundEnv.errorRaised()) {
        WaitingSpecs.reportUnwritten(
            processingEnv.getMessager(),
            TAG,
            elements,
            unprocessed.stream().map(spec -> spec.in(elements)).toList(),
            specs,
            merges);
      }
      return true;
    }
    if (unprocessed.isEmpty()) {
      return true;
    }
    WaitingSpecs.Waits waits = WaitingSpecs.among(elements, specs, List.of());
    List<RegisteredSpec> registry =
        scanRegistry(
            processingEnv, specs, unprocessed.iterator().next().in(elements), waits.unregistered());
    for (TypeKey spec : List.copyOf(unprocessed)) {
      if (!waits.waiting().contains(spec)) {
        unprocessed.remove(spec);
        if (!WaitingSpecs.refusedHidden(
            processingEnv.getMessager(), TAG, elements, spec.in(elements), waits)) {
          ImplConstants.check(processingEnv, spec.in(elements), TAG);
          processSpec(spec.in(elements), registry);
        }
      }
    }
    return true;
  }

  /**
   * Registers the compilation's specs that may register (see {@link WaitingSpecs.Waits}), then the
   * classpath index's specs compiled into dependencies. Shared with {@link MergeProcessor}, whose
   * nested fills resolve against the same specs, as sites that only parse. A record domain may pair
   * with a record wire or a bean-shaped wire; each spec registers with the {@link Surface} its Impl
   * carries.
   *
   * <p>A classpath spec is read from its class file by the same rules as a spec in source; the
   * index only names it (see {@code MappingIndexes}). An entry naming a spec this compilation has
   * met is an earlier round's or the previous build's, and passed over, since the spec registers
   * from source or waits; telling so takes no file lookup. An entry naming any other type the
   * compiler reports compiled here is passed over too: the previous build's, for a type that is no
   * longer a spec. Where the compiler cannot say which file a type was read from (see {@link
   * ProcessorUtils#compiledFromSource}), only the first holds, and the second registers as a
   * classpath spec. A named module reads no index, having written none. An entry whose spec has
   * lost its Impl registers as unusable, so that a use site needing the pair is told why (a
   * diagnostic at scan time would fire whether or not anything needs the pair, twice when both
   * processors scan, and as an unsuppressable warning). The registry returned has the two-halves
   * tier inferred ({@link #withInferredHalves}).
   *
   * @param specs every {@code @GenerateMapping} interface this compilation has met
   * @param compiled any spec of this compilation, whose module is the one being compiled
   * @param unregistered the specs that do not register: those blocked for a later round, and those
   *     reading a type javac hides; one waiting only for another spec's Impl registers (see {@link
   *     WaitingSpecs.Waits})
   */
  static List<RegisteredSpec> scanRegistry(
      ProcessingEnvironment env,
      List<TypeElement> specs,
      Element compiled,
      Set<TypeKey> unregistered) {
    List<RegisteredSpec> registry = new ArrayList<>();
    BeanPropertyAnalyser beanAnalyser = new BeanPropertyAnalyser(env);
    Elements elements = env.getElementUtils();
    for (TypeElement spec : specs) {
      if (!unregistered.contains(TypeKey.of(elements, spec))) {
        register(env, beanAnalyser, spec, Origin.THIS_COMPILATION, registry);
      }
    }
    if (!(MappingIndexes.indexUse(env, compiled) instanceof MappingIndexes.IndexUse.Usable)) {
      return withInferredHalves(env, registry);
    }
    Set<TypeKey> met =
        specs.stream().map(spec -> TypeKey.of(elements, spec)).collect(Collectors.toSet());
    for (TypeElement spec : MappingIndexes.classpathSpecs(elements)) {
      if (met.contains(TypeKey.of(elements, spec))
          || ProcessorUtils.compiledFromSource(elements, spec)) {
        continue;
      }
      Origin origin =
          elements.getTypeElement(implClassName(spec).canonicalName()) == null
              ? Origin.CLASSPATH_MISSING_IMPL
              : unreadableSupertype(spec) != null
                  ? Origin.CLASSPATH_MISSING_SUPERTYPE
                  : Origin.CLASSPATH;
      register(env, beanAnalyser, spec, origin, registry);
    }
    return withInferredHalves(env, registry);
  }

  /**
   * The registry with the two-halves tier inferred. A spec of this compilation that builds and
   * parses takes two halves where it nests or dispatches to a spec with two halves (see {@link
   * Need#BOTH}), and so, in turn, does a spec nesting it. What each spec nests is found by
   * classifying it silently against the registry, as it is classified when processed, so the tier
   * registered is the one its Impl carries. Nothing takes two halves in a registry that has none to
   * give, and a generic spec never does, so neither is classified here.
   *
   * <p>A spec taking two halves changes no other spec's resolution where that spec builds and
   * parses, so a classification that got through need not be repeated for what it nests. It can
   * refuse one where a whole prism is needed, such as an element-mapped spec's {@code of(...)}
   * argument, which the spec's real classification then reports, generating nothing, so the tier it
   * registered never reaches an Impl. One refused says nothing of what the spec nests, and a spec
   * taking two halves can let it through (a site needing a whole prism no longer finds two specs
   * for its pair where one of them has two halves), so each refused one is classified again while
   * the registry changes.
   *
   * <p>A dependency's spec whose Impl says it has two halves is classified first, by the same rules
   * and against the same specs as it was compiled with, the dependencies' own, only to say why: it
   * takes its reason from a spec it nests that has one, and keeps none where its classification
   * does not get through here, as where a spec it nests is missing from this module's classpath.
   */
  private static List<RegisteredSpec> withInferredHalves(
      ProcessingEnvironment env, List<RegisteredSpec> scanned) {
    List<RegisteredSpec> registry = List.copyOf(scanned);
    if (registry.stream().noneMatch(r -> r.surface() == Surface.HALVES)) {
      return registry;
    }
    MappingProcessor probe = new MappingProcessor(true);
    probe.init(new SilentEnvironment(env));
    Map<TypeElement, List<Nest>> nests = new HashMap<>();
    List<RegisteredSpec> dependencies = registry.stream().filter(r -> !r.local()).toList();
    for (RegisteredSpec compiled : dependencies) {
      if (compiled.surface() == Surface.HALVES && !compiled.saysWhy()) {
        probe
            .processSpec(compiled.spec(), dependencies)
            .ifPresent(nested -> nests.put(compiled.spec(), nested));
      }
    }
    registry =
        spreadHalves(
            registry,
            nests,
            r -> r.surface() == Surface.HALVES && !r.saysWhy(),
            RegisteredSpec::saysWhy);
    List<RegisteredSpec> pending = inferable(registry, nests);
    while (!pending.isEmpty()) {
      for (RegisteredSpec candidate : pending) {
        probe
            .processSpec(candidate.spec(), registry)
            .ifPresent(nested -> nests.put(candidate.spec(), nested));
      }
      List<RegisteredSpec> spread =
          spreadHalves(
              registry,
              nests,
              r -> r.surface() == Surface.FULL,
              r -> r.surface() == Surface.HALVES);
      if (spread == registry) {
        return registry;
      }
      registry = spread;
      pending = inferable(registry, nests);
    }
    return registry;
  }

  /**
   * The specs whose tier is still to be inferred: this compilation's non-generic specs that build
   * and parse as registered, and whose classification has not got through.
   */
  private static List<RegisteredSpec> inferable(
      List<RegisteredSpec> registry, Map<TypeElement, List<Nest>> nests) {
    return registry.stream()
        .filter(RegisteredSpec::local)
        .filter(r -> r.surface() == Surface.FULL)
        .filter(r -> r.spec().getTypeParameters().isEmpty())
        .filter(r -> !nests.containsKey(r.spec()))
        .toList();
  }

  /**
   * The registry with two halves spread outwards along what each classified spec nests: each spec
   * that {@code takes} them takes them, with the reason they carry, from the first spec it nests
   * that {@code gives} them, until none is left to take them. The same list when nothing takes
   * them. A spec takes them once, and only from one that has them already, so a reason is never
   * taken from a registration that changes afterwards.
   */
  private static List<RegisteredSpec> spreadHalves(
      List<RegisteredSpec> registry,
      Map<TypeElement, List<Nest>> nests,
      Predicate<RegisteredSpec> takes,
      Predicate<RegisteredSpec> gives) {
    List<RegisteredSpec> spread = new ArrayList<>(registry);
    boolean taken = true;
    while (taken) {
      taken = false;
      for (int i = 0; i < spread.size(); i++) {
        RegisteredSpec entry = spread.get(i);
        Optional<Nest> halves =
            !takes.test(entry)
                ? Optional.empty()
                : nests.getOrDefault(entry.spec(), List.of()).stream()
                    .map(nest -> nest.to(registered(spread, nest.spec())))
                    .filter(nest -> gives.test(nest.spec()))
                    .findFirst();
        if (halves.isPresent()) {
          spread.set(i, entry.withHalves(halves.get()));
          taken = true;
        }
      }
    }
    return spread.equals(registry) ? registry : List.copyOf(spread);
  }

  /** The registration {@code registry} holds now for the spec {@code earlier} registered. */
  private static RegisteredSpec registered(List<RegisteredSpec> registry, RegisteredSpec earlier) {
    return registry.stream().filter(r -> r.spec().equals(earlier.spec())).findFirst().orElseThrow();
  }

  /** Registers one spec if it is a mappable pair; a malformed one is left for the diagnostics. */
  private static void register(
      ProcessingEnvironment env,
      BeanPropertyAnalyser beanAnalyser,
      TypeElement spec,
      Origin origin,
      List<RegisteredSpec> registry) {
    // A generic spec registers with its declared mirrors (Page<T>, PageDto<TDto>); use sites
    // resolve it by unification, an element-mapped one composing its of(...) factory from the
    // element prisms resolved at the use site.
    DeclaredType specSuper = findMappingSpec(spec);
    if (specSuper == null || specSuper.getTypeArguments().size() != 2) {
      return;
    }
    // The registry offers the tier the Impl actually carries. A spec declaring an UpdateSpec
    // supertype too belongs to the sparse tier, which emits no parse, so it registers unusable
    // however sound its MappingSpec clause looks: offering it for nesting would generate a call
    // into an Impl that carries only updateFrom. It registers rather than vanishing so that a
    // failed lookup can name it, which is the whole of the diagnostic across modules — a spec in
    // a dependency is never dispatched here, so nothing else reports it.
    boolean bothTiers = findUpdateSpec(spec) != null;
    TypeMirror domainArg = specSuper.getTypeArguments().get(0);
    TypeMirror wireArg = specSuper.getTypeArguments().get(1);
    TypeElement domainRecord = asRecord(domainArg);
    TypeElement wireRecord = asRecord(wireArg);
    TypeElement wireBean = wireRecord == null ? asBean(wireArg) : null;
    boolean recordPair = domainRecord != null && wireRecord != null;
    boolean beanPair = domainRecord != null && wireBean != null;
    boolean sealedPair = asSealed(domainArg) != null && asSealed(wireArg) != null;
    if (!recordPair && !beanPair && !sealedPair) {
      return;
    }
    // Every mappable pair registers with the surface its Impl carries, projections included, so a
    // failed lookup can name them; which sites a surface serves is the registration's to say. A
    // classpath spec whose Impl is missing registers for the hint only: nothing can delegate to it.
    PairSurface surface =
        bothTiers
            ? new PairSurface(Surface.BOTH_TIERS)
            : sealedPair
                ? new PairSurface(Surface.FULL)
                : pairSurface(
                    env,
                    beanAnalyser,
                    spec,
                    domainRecord,
                    (DeclaredType) domainArg,
                    wireRecord,
                    wireBean);
    // A dependency's spec that builds and parses took two halves when it was compiled if a spec it
    // nests or dispatches to had them, which its Impl records: no whole prism, and both halves.
    // This compilation's specs have theirs inferred once every spec is registered.
    if (origin == Origin.CLASSPATH
        && surface.surface() == Surface.FULL
        && compiledWithHalves(env.getElementUtils(), spec)) {
      surface = new PairSurface(Surface.HALVES);
    }
    registry.add(
        new RegisteredSpec(
            domainArg,
            wireArg,
            implClassName(spec),
            spec,
            surface.surface(),
            origin,
            surface.readOnly(),
            null));
  }

  /**
   * Whether the Impl of a dependency's spec that builds and parses carries the two halves in place
   * of a whole prism. This processor gives such a spec one or the other, but an Impl compiled under
   * other rules may carry neither, and is then read as the whole mapping its registration says.
   */
  private static boolean compiledWithHalves(Elements elements, TypeElement spec) {
    Set<String> methods =
        ElementFilter.methodsIn(
                elements.getTypeElement(implClassName(spec).canonicalName()).getEnclosedElements())
            .stream()
            .map(method -> method.getSimpleName().toString())
            .collect(Collectors.toSet());
    return !methods.contains("asValidatedPrism")
        && methods.containsAll(List.of("asValidatedParse", "asValidatedBuild"));
  }

  /** A pair's surface, with the properties its wire reads read-only, which only a bean has. */
  private record PairSurface(Surface surface, List<String> readOnly) {

    PairSurface {
      readOnly = List.copyOf(readOnly);
    }

    PairSurface(Surface surface) {
      this(surface, List.of());
    }
  }

  /**
   * The surface a record-domain spec's Impl carries, as the registry needs it before validation has
   * run. A one-directional bean carries its one direction whatever its width, since a mapping with
   * no reverse has nothing to lose by dropping a component. Any other pair maps whole when the wire
   * has a component for every domain slot (derived wire fields do not count against the wire, since
   * parse ignores them, and a bean's read-only properties do, since parse reads them) and is a
   * projection otherwise; mapped whole, it is full unless a property is read-only. A bean the
   * analysis refuses reads as having no property, so it registers as a projection, which nothing
   * nests, and its own spec says why.
   */
  private static PairSurface pairSurface(
      ProcessingEnvironment env,
      BeanPropertyAnalyser beanAnalyser,
      TypeElement spec,
      TypeElement domain,
      DeclaredType domainDeclared,
      TypeElement wireRecord,
      TypeElement wireBean) {
    Set<String> wireNames;
    List<String> readOnly = List.of();
    int oneofSlots = 0;
    if (wireRecord != null) {
      wireNames =
          wireRecord.getRecordComponents().stream()
              .map(c -> c.getSimpleName().toString())
              .collect(Collectors.toCollection(LinkedHashSet::new));
    } else {
      // The bean as the mapping reads it: its read-only properties are properties, and a bean left
      // with nothing to write reads parse-only.
      Optional<WireShape.BeanShape> bean =
          beanAnalyser
              .surface(spec, wireBean)
              .map(
                  shape ->
                      shape.readingAlso(
                          readOnlyGetters(env.getElementUtils(), spec, domain, shape)));
      WireShape.Direction direction =
          bean.map(WireShape::direction).orElse(WireShape.Direction.BIDIRECTIONAL);
      if (direction != WireShape.Direction.BIDIRECTIONAL) {
        return new PairSurface(
            direction == WireShape.Direction.PARSE_ONLY ? Surface.PARSE_ONLY : Surface.BUILD_ONLY);
      }
      wireNames = new LinkedHashSet<>(bean.map(WireShape::componentNames).orElse(List.of()));
      // In the order of the domain components they are read into.
      List<String> order =
          wireNamesOf(env.getElementUtils(), spec, domain).values().stream()
              .flatMap(List::stream)
              .toList();
      readOnly =
          bean.map(WireShape.BeanShape::readOnlyNames)
              .map(names -> order.stream().filter(names::contains).distinct().toList())
              .orElse(List.of());
      Map<String, List<String>> named = wireNamesOf(env.getElementUtils(), spec, domain);
      oneofSlots = bean.map(shape -> oneofSlots(shape, named)).orElse(0);
    }
    if (domainSlots(env, spec, domain, domainDeclared) + oneofSlots
        != wireNames.size() - derivedCandidateCount(env, spec, wireNames)) {
      return new PairSurface(Surface.PROJECTION);
    }
    return readOnly.isEmpty()
        ? new PairSurface(Surface.FULL)
        : new PairSurface(Surface.HALVES, readOnly);
  }

  /**
   * The wire components beyond one each that the domain's components mapping a protobuf-java oneof
   * whole call for, as the registry counts slots: every member but one, for each component named
   * after a oneof, by the wire names each component reads ({@code named}), so a component renamed
   * away from a oneof's name maps no oneof. Tolerant as {@link #domainSlots} is: the component's
   * type is checked when its own spec is validated.
   */
  private static int oneofSlots(WireShape wire, Map<String, List<String>> named) {
    Map<String, Long> members =
        wire.components().stream()
            .flatMap(component -> component.field().flatMap(WireShape.MessageField::oneof).stream())
            .collect(Collectors.groupingBy(WireShape.OneofMember::oneof, Collectors.counting()));
    return named.values().stream()
        .flatMap(List::stream)
        .filter(members::containsKey)
        .mapToInt(name -> members.get(name).intValue() - 1)
        .sum();
  }

  /**
   * How many wire components the domain calls for, as the registry's parse-capability arithmetic
   * needs it before validation has run: one per component, except that a component a
   * {@code @Flatten} marker names calls for one per component of its record. Tolerant by design,
   * since a spec this round has not been validated yet: a marker on a non-record component counts
   * one, and validation reports it. Read from the class file for a classpath spec, which is why the
   * marker is retained there.
   */
  private static int domainSlots(
      ProcessingEnvironment env,
      TypeElement spec,
      TypeElement domain,
      DeclaredType domainDeclared) {
    Set<String> flattenedNames =
        specMembers(env.getElementUtils(), spec).stream()
            .filter(method -> method.getAnnotation(Flatten.class) != null)
            .map(method -> method.getSimpleName().toString())
            .collect(Collectors.toSet());
    boolean generic = !domain.getTypeParameters().isEmpty();
    int slots = 0;
    for (RecordComponentElement component : domain.getRecordComponents()) {
      TypeElement record = null;
      if (flattenedNames.contains(component.getSimpleName().toString())) {
        record =
            asRecord(
                generic
                    ? env.getTypeUtils().asMemberOf(domainDeclared, component)
                    : component.asType());
      }
      slots += record == null ? 1 : record.getRecordComponents().size();
    }
    return slots;
  }

  /**
   * Where a registered spec came from. A spec in this compilation shadows a classpath spec for the
   * same pair, so adding a dependency never changes a resolution that already worked here; among
   * classpath specs for one pair the most specific is chosen, with a note naming any it displaced,
   * and two neither of which is more specific stay ambiguous. A classpath spec whose Impl is
   * missing, or one extending a type missing from the classpath, is never a candidate, only a hint.
   */
  enum Origin {
    THIS_COMPILATION,
    CLASSPATH,
    CLASSPATH_MISSING_IMPL,
    CLASSPATH_MISSING_SUPERTYPE;

    /** Whether a spec of this origin has an Impl a use site can call. */
    private boolean callable() {
      return switch (this) {
        case THIS_COMPILATION, CLASSPATH -> true;
        case CLASSPATH_MISSING_IMPL, CLASSPATH_MISSING_SUPERTYPE -> false;
      };
    }
  }

  /**
   * The first type in a classpath spec's superinterface hierarchy that its class files name but the
   * compile classpath lacks, with the interface whose clause names it, or null when the whole
   * hierarchy resolves. Such a spec cannot be read in full: the members the missing type declares
   * are simply absent, so an element-mapped spec shows fewer leaves than its {@code of(...)} takes,
   * and javac cannot compile a call into its Impl at all. A spec in source never has one, since
   * javac stops at the missing type before any processor runs.
   */
  private static MissingSupertype unreadableSupertype(TypeElement type) {
    for (TypeMirror parent : type.getInterfaces()) {
      TypeElement element = (TypeElement) ((DeclaredType) parent).asElement();
      MissingSupertype missing =
          parent.getKind() == TypeKind.ERROR
              ? new MissingSupertype(type, element)
              : unreadableSupertype(element);
      if (missing != null) {
        return missing;
      }
    }
    return null;
  }

  /**
   * A supertype missing from the compile classpath, and the interface whose clause names it.
   *
   * @param extender the spec, or the mix-in on the way to the missing type, that extends it
   * @param missing the type javac could not find
   */
  private record MissingSupertype(TypeElement extender, TypeElement missing) {

    /** The clause as a hint names it: the spec as "it", anything else by its qualified name. */
    String describe(TypeElement spec) {
      return (extender.equals(spec) ? "it" : "'" + extender.getQualifiedName() + "'")
          + " extends '"
          + missing.getQualifiedName()
          + "'";
    }
  }

  /**
   * The surface a registered spec's Impl carries, which decides the use sites it can serve. A full
   * mapping serves every site. A one-directional bean mapping serves the sites that use only its
   * direction, exposing itself as the half it has. A mapping with two halves and no whole prism
   * (one reading a read-only property, or nesting or dispatching to such a mapping where it builds
   * and parses) serves every site but one needing a whole prism, each direction through its own
   * half. A projection serves none, its write-back being no whole mapping to nest. Nor does a spec
   * extending both {@code MappingSpec} and {@code UpdateSpec}: it belongs to the sparse tier, so
   * its Impl carries {@code updateFrom} alone, whatever its wire, and {@link
   * RegisteredSpec#unusable} explains it in its own words.
   */
  enum Surface {
    FULL("asValidatedPrism", ""),
    PARSE_ONLY("asValidatedParse", "is parse-only (no build)"),
    BUILD_ONLY("asValidatedBuild", "is build-only (no parse)"),
    HALVES("", ""),
    PROJECTION("", "is a projection (no parse)"),
    BOTH_TIERS("", "");

    private final String accessor;
    private final String shortfall;

    Surface(String accessor, String shortfall) {
      this.accessor = accessor;
      this.shortfall = shortfall;
    }

    /** Whether a site using {@code need} can call a mapping with this surface. */
    private boolean serves(Need need) {
      return switch (this) {
        case FULL -> true;
        case PARSE_ONLY -> need == Need.PARSE;
        case BUILD_ONLY -> need == Need.BUILD;
        case HALVES -> !need.whole();
        case PROJECTION, BOTH_TIERS -> false;
      };
    }

    /**
     * The method a site using {@code need} calls for this surface: its one accessor, or, where the
     * surface has two halves, the half that site uses. Asked only of a surface that serves the site
     * through one accessor, so a site that builds and parses asks a two-halves surface for each
     * half in turn.
     */
    private String accessor(Need need) {
      if (this != HALVES) {
        return accessor;
      }
      return need == Need.PARSE ? "asValidatedParse" : "asValidatedBuild";
    }

    /**
     * What this surface lacks for a site using {@code need}, for the hint that names it. A
     * projection has a {@code build}, so where only a build is needed it lacks the whole-mapping
     * surface a nesting site calls, not a parse.
     */
    private String shortfall(Need need) {
      return this == PROJECTION && need == Need.BUILD
          ? "is a projection, whose build is not offered for nesting"
          : shortfall;
    }
  }

  /**
   * What a nesting site uses of the spec it nests, which decides the surfaces that serve it. A
   * mapping that builds and parses calls each direction on its own ({@link #BOTH}), so a spec with
   * two halves and no whole prism serves it through each half, and the mapping doing the nesting
   * takes that tier too. The sites needing one whole prism take no such spec: a projection, whose
   * write-back reads back what its build wrote; a generic mapping, which does not take that tier
   * (not supported yet); and an element-mapped spec's {@code of(...)}, which takes a {@code
   * ValidatedPrism} for each leaf. A one-directional site uses its one direction.
   */
  enum Need {
    BOTH("builds and parses", ""),
    PARSE("only parses", ""),
    BUILD("only builds", ""),
    PROJECTION(
        "builds and parses",
        "be nested in a projection, which needs a whole prism for its write-back"),
    GENERIC(
        "builds and parses",
        "be nested in a generic mapping, which cannot take two halves from a spec it nests (not"
            + " supported yet)"),
    ELEMENT(
        "builds and parses",
        "be an of(...) argument of an element-mapped spec, which takes a whole ValidatedPrism");

    private final String site;
    private final String wholePurpose;

    Need(String site, String wholePurpose) {
      this.site = site;
      this.wholePurpose = wholePurpose;
    }

    /** Whether the site needs one whole prism, which a spec with two halves does not have. */
    boolean whole() {
      return switch (this) {
        case BOTH, PARSE, BUILD -> false;
        case PROJECTION, GENERIC, ELEMENT -> true;
      };
    }

    /** How the site reads in a hint: what the mapping doing the nesting does. */
    String site() {
      return site;
    }

    /**
     * What a spec with two halves cannot do at a site needing a whole prism, completing "so it
     * cannot ...".
     */
    String wholePurpose() {
      return wholePurpose;
    }
  }

  /**
   * A valid spec of this compilation or named by the classpath index; nested components resolve
   * against the ones serving their site ({@link #serves}). Compare registrations by {@code spec()}:
   * the record's own equality also covers the two mirrors, whose {@code equals} is identity and
   * says nothing about the types.
   *
   * <p>A spec with two halves says why: {@code readOnly} names the read-only properties its own
   * wire reads, and {@code via} the spec with two halves it nests or dispatches to where it builds
   * and parses, which says why in turn. A dependency's spec whose Impl alone says it has two halves
   * has neither. A spec takes its {@code via} once, from a registration that has two halves
   * already, so the chain always ends and never loops.
   */
  record RegisteredSpec(
      TypeMirror domain,
      TypeMirror wire,
      ClassName impl,
      TypeElement spec,
      Surface surface,
      Origin origin,
      List<String> readOnly,
      Nest via) {

    RegisteredSpec {
      readOnly = List.copyOf(readOnly);
    }

    /** Whether the spec declares type parameters: threaded, or element-mapped. */
    boolean generic() {
      return !spec.getTypeParameters().isEmpty();
    }

    boolean local() {
      return origin == Origin.THIS_COMPILATION;
    }

    /**
     * The same spec with two halves, taken from {@code through}, a spec with two halves it nests or
     * dispatches to.
     */
    RegisteredSpec withHalves(Nest through) {
      return new RegisteredSpec(
          domain, wire, impl, spec, Surface.HALVES, origin, readOnly, through);
    }

    /**
     * Whether this spec can serve a site using {@code need}: its surface carries what the site
     * uses, and its Impl is there to call.
     */
    boolean serves(Need need) {
      return origin.callable() && surface.serves(need);
    }

    /**
     * The expression a site using {@code need} calls on this spec's non-generic Impl: the surface
     * it exposes to that site. Asked only of a spec that {@link #serves} the site through one
     * accessor, so the surface has one for it.
     */
    CodeBlock nestingPrism(Need need) {
      return CodeBlock.of("$T.INSTANCE.$L()", impl, surface.accessor(need));
    }

    /**
     * The spec as a diagnostic names it: a spec in this compilation by its simple name, a classpath
     * spec by its qualified name and provenance, so that two same-named specs from two dependencies
     * read apart.
     */
    String describe() {
      return local() ? spec.getSimpleName().toString() : spec.getQualifiedName() + " (classpath)";
    }

    /**
     * Why this spec has two halves, as a clause after "but": the read-only properties it reads, or
     * the spec it nests or dispatches to followed by why that one has them.
     */
    String halvesReason() {
      if (via != null) {
        return via.how() + ", which " + via.spec().halvesReason();
      }
      if (readOnly.isEmpty()) {
        return "nests or dispatches to a mapping with a read-only property";
      }
      return readOnly.size() == 1
          ? "has a read-only property '" + readOnly.getFirst() + "'"
          : "has read-only properties " + readOnly;
    }

    /**
     * Whether this spec takes its two halves, at some remove, from {@code other}: the spec it takes
     * them from is {@code other}, or takes them from it in turn. A mapping that nests such a spec
     * gives it the halves rather than takes them from it.
     */
    boolean takesHalvesFrom(TypeElement other) {
      return via != null && (via.spec().spec().equals(other) || via.spec().takesHalvesFrom(other));
    }

    /**
     * Whether this spec can say why it has two halves: it has a reason of its own, or one taken.
     */
    boolean saysWhy() {
      return !readOnly.isEmpty() || via != null;
    }

    /** Whether the read-only properties {@link #halvesReason} ends on are several. */
    private boolean severalReadOnly() {
      return via == null ? readOnly.size() > 1 : via.spec().severalReadOnly();
    }

    /**
     * Why a registered spec cannot serve a use site, for the hint a failed lookup carries: {@code
     * maps} and {@code purpose} frame the sentence ("'X' maps this pair but is parse-only (no
     * build), so it cannot be nested in a mapping that builds and parses"), and the surface says
     * what it lacks for a site using {@code need}. A classpath spec whose Impl is missing, one
     * extending a type missing from the classpath, and one declaring both tiers each explain
     * themselves whatever the site. A callable spec with two halves, which serves every site but
     * one needing a whole prism, says why it has them and what that site needs one for, in the
     * site's own words ({@link Need#wholePurpose}) rather than {@code purpose}'s. Asked only of a
     * spec that does not serve the site, so a full surface reaches the sentence only when the spec
     * is not callable.
     */
    String unusable(String maps, String purpose, Need need) {
      if (surface == Surface.BOTH_TIERS) {
        return " '"
            + describe()
            + "' "
            + maps
            + " but extends both MappingSpec and UpdateSpec, so it belongs to the sparse tier and"
            + " has no parse to nest: split it into one spec per tier, sharing what they have in"
            + " common through a mix-in both extend.";
      }
      if (origin == Origin.CLASSPATH_MISSING_IMPL) {
        return " '"
            + describe()
            + "' "
            + maps
            + ", but its generated '"
            + impl.canonicalName()
            + "' is missing from the classpath: the index entry was written by hkj-processor, so"
            + " the Impl was generated and then lost (a partial build output, or a jar that dropped"
            + " it); rebuild that dependency from clean.";
      }
      if (origin == Origin.CLASSPATH_MISSING_SUPERTYPE) {
        MissingSupertype missing = unreadableSupertype(spec);
        return " '"
            + describe()
            + "' "
            + maps
            + ", but "
            + missing.describe(spec)
            + ", which is not on this module's compile classpath, so its members cannot all be"
            + " read and nothing can call its Impl: put the module declaring '"
            + missing.missing().getQualifiedName()
            + "' on this module's compile classpath.";
      }
      if (surface == Surface.HALVES) {
        return " '"
            + describe()
            + "' "
            + maps
            + " but "
            + halvesReason()
            + " (no asValidatedPrism), so it cannot "
            + need.wholePurpose()
            + ": its build leaves "
            + (severalReadOnly() ? "those properties" : "that property")
            + " out, so its parse cannot read back what its build wrote.";
      }
      return " '"
          + describe()
          + "' "
          + maps
          + " but "
          + surface.shortfall(need)
          + ", so it cannot "
          + purpose
          + ".";
    }
  }

  /**
   * A spec a mapping nests or dispatches to where it builds and parses. One with two halves gives
   * that mapping two halves too, and {@link #how} then says where, as a clause after "but".
   */
  sealed interface Nest {

    RegisteredSpec spec();

    /** Where the mapping reaches the spec, as a clause after "but" ("nests 'X' at 'pet'"). */
    String how();

    /** The spec as a list of such places names it ("'X' at 'pet'"). */
    String source();

    /** The same place, reaching the registration {@code current} holds for the spec now. */
    Nest to(RegisteredSpec current);

    /**
     * A component nesting the spec: {@code path} names it from the mapping's domain, through a
     * flattened group where there is one ({@code stay.pet}), and {@code leaf} is the name a leaf
     * standing in for the spec there takes.
     */
    record At(RegisteredSpec spec, String path, String leaf) implements Nest {
      @Override
      public String how() {
        return "nests " + source();
      }

      @Override
      public String source() {
        return "'" + spec.describe() + "' at '" + path + "'";
      }

      @Override
      public Nest to(RegisteredSpec current) {
        return new At(current, path, leaf);
      }
    }

    /** A sealed mapping dispatching its domain subtype {@code subtype} to the spec. */
    record Dispatch(RegisteredSpec spec, String subtype) implements Nest {
      @Override
      public String how() {
        return "dispatches '" + subtype + "' to '" + spec.describe() + "'";
      }

      @Override
      public String source() {
        return "'" + spec.describe() + "' for '" + subtype + "'";
      }

      @Override
      public Nest to(RegisteredSpec current) {
        return new Dispatch(current, subtype);
      }
    }
  }

  /**
   * The candidates a use site resolves among: the matching specs in this compilation when there are
   * any, else the matching classpath specs, and of those the most specific ({@link #mostSpecific}).
   * {@code shadowed} holds the classpath specs a local one displaced, and {@code passedOver} the
   * classpath specs a more specific classpath spec displaced, for the notes that name them; each is
   * non-empty only when {@code chosen} is.
   */
  record Candidates(
      List<RegisteredSpec> chosen, List<RegisteredSpec> shadowed, List<RegisteredSpec> passedOver) {

    Candidates {
      chosen = List.copyOf(chosen);
      shadowed = List.copyOf(shadowed);
      passedOver = List.copyOf(passedOver);
    }

    static Candidates nearest(Types types, List<RegisteredSpec> matching) {
      List<RegisteredSpec> local = matching.stream().filter(RegisteredSpec::local).toList();
      if (local.isEmpty()) {
        List<RegisteredSpec> chosen = mostSpecific(types, matching);
        return new Candidates(
            chosen, List.of(), matching.stream().filter(r -> !chosen.contains(r)).toList());
      }
      return new Candidates(
          mostSpecific(types, local),
          matching.stream().filter(r -> !r.local()).toList(),
          List.of());
    }

    /**
     * The specs among {@code matching} that no other is more specific than. One spec is more
     * specific than another when its declared pair is an instance of the other's and not the other
     * way round: a spec for exactly the pair is more specific than any generic spec covering it,
     * and {@code PageMapping<T>}, over {@code Page<T>} and {@code PageDto<T>}, more specific than
     * {@code CodecPageMapping<T, TDto>}. Two for exactly the pair, or two generic specs whose pairs
     * differ only in their bounds, are each as specific as the other, so both stay.
     */
    private static List<RegisteredSpec> mostSpecific(Types types, List<RegisteredSpec> matching) {
      return matching.stream()
          .filter(
              spec ->
                  matching.stream()
                      .noneMatch(
                          other ->
                              instanceOf(types, other, spec) && !instanceOf(types, spec, other)))
          .toList();
    }

    /**
     * Whether {@code spec}'s declared pair is an instance of {@code of}'s, binding its variables.
     */
    private static boolean instanceOf(Types types, RegisteredSpec spec, RegisteredSpec of) {
      Map<Element, TypeMirror> bindings = new HashMap<>();
      return unify(types, of.domain(), spec.domain(), bindings)
          && unify(types, of.wire(), spec.wire(), bindings);
    }

    /**
     * The second half of an ambiguity's fix line, after its leaf: declaring a spec of this
     * compilation where every candidate is a dependency's, one for exactly the pair where every one
     * is generic and the pair names no type variable a spec could not, and otherwise removing the
     * duplicate.
     */
    String settle(TypeMirror domainType, TypeMirror wireType) {
      if (allClasspath()) {
        return "declare a @GenerateMapping spec for the pair in this compilation, which takes"
            + " precedence over a dependency's.";
      }
      return allGeneric() && !opensAbstractLeaf(wireType, domainType)
          ? "declare a @GenerateMapping spec for exactly the pair, which takes precedence over a"
              + " generic one."
          : "remove the duplicate spec.";
    }

    /** Whether every candidate is generic, so a leaf delegating to one writes a type witness. */
    boolean allGeneric() {
      return chosen.stream().allMatch(RegisteredSpec::generic);
    }

    /** The chosen specs as an ambiguity diagnostic lists them. */
    List<String> names() {
      return chosen.stream().map(RegisteredSpec::describe).toList();
    }

    /**
     * Whether every candidate is a dependency's, so that "remove the duplicate" is no remedy and a
     * spec declared in this compilation, which shadows them all, is.
     */
    boolean allClasspath() {
      return chosen.stream().noneMatch(RegisteredSpec::local);
    }
  }

  /**
   * Where a use site may declare the spec it lacks, completing a fix sentence: in this compilation
   * or in a dependency compiled with the processor, unless the index is out of use here, in which
   * case the sentence says why. Shared with {@link MergeProcessor}.
   */
  static String declarationSites(ProcessingEnvironment env, Element inRound) {
    return switch (MappingIndexes.indexUse(env, inRound)) {
      case MappingIndexes.IndexUse.Usable _ ->
          " here or in a dependency compiled with hkj-processor on its processor path";
      case MappingIndexes.IndexUse.NamedModule _ ->
          " in this module (a named module reads no classpath index, so a spec in a dependency is"
              + " not consulted; not supported yet)";
      case MappingIndexes.IndexUse.Off _ ->
          " here (the classpath index is off for this compilation: "
              + MappingIndexes.OPTION
              + "=false)";
      case MappingIndexes.IndexUse.OwnedBy owned ->
          " here (the index package belongs to module '"
              + owned.module().getQualifiedName()
              + "' on the module path, so no dependency's spec is consulted; put spec-carrying"
              + " dependencies on the classpath)";
    };
  }

  /**
   * Notes, once per use site, that a spec in this compilation was preferred to classpath specs for
   * the same pair. Shared with {@link MergeProcessor}. A note, not a warning: the choice is the
   * rule, and the author may well intend it.
   */
  static void noteShadowed(
      ProcessingEnvironment env,
      Element at,
      String tag,
      String site,
      String fix,
      Candidates candidates) {
    if (candidates.shadowed().isEmpty()) {
      return;
    }
    Diagnostics.note(
        env.getMessager(),
        at,
        tag,
        site
            + " resolves through '"
            + candidates.chosen().getFirst().describe()
            + "' in this compilation, not through "
            + candidates.shadowed().stream().map(RegisteredSpec::describe).toList()
            + ".",
        "A spec in the compilation takes precedence over a classpath spec mapping the same pair, so"
            + " a dependency never changes a resolution that already worked.",
        fix);
  }

  /**
   * Notes, once per use site, that a classpath spec was preferred to the less specific classpath
   * specs that also cover the pair ({@link Candidates#mostSpecific}). Shared with {@link
   * MergeProcessor}. A dependency added to the classpath can make the choice, so the note says
   * which spec it displaced. Sealed dispatch asks for none: its candidates match the pair exactly,
   * so none is more specific than another.
   */
  static void notePassedOver(
      ProcessingEnvironment env,
      Element at,
      String tag,
      String site,
      String fix,
      Candidates candidates) {
    if (candidates.passedOver().isEmpty()) {
      return;
    }
    Diagnostics.note(
        env.getMessager(),
        at,
        tag,
        site
            + " resolves through '"
            + candidates.chosen().getFirst().describe()
            + "', the most specific of the specs that cover the pair, not through "
            + candidates.passedOver().stream().map(RegisteredSpec::describe).toList()
            + ".",
        "Of the specs that cover a pair, the processor uses the one whose declared pair is an"
            + " instance of the others': a spec for exactly the pair is an instance of a generic"
            + " spec's.",
        fix);
  }

  /** The package the spec's generated Impl is written into, which names every type it holds. */
  private static String implPackage(TypeElement spec) {
    return implClassName(spec).packageName();
  }

  static ClassName implClassName(TypeElement spec) {
    ClassName specName = ClassName.get(spec);
    // Nested specs join their enclosing simple names (the OuterInnerAssembly convention),
    // so the generated class is always top-level and self-references resolve.
    return ClassName.get(specName.packageName(), String.join("", specName.simpleNames()) + "Impl");
  }

  /**
   * The spec's vocabulary members: its own declared methods plus everything inherited from mix-in
   * interfaces, with Java's own precedence — an override hides its parents, and javac itself
   * rejects genuinely conflicting parents before the processor runs. Interface statics and privates
   * are not inherited, and {@code Object}'s members are filtered by kind.
   *
   * <p>In declaration order: the spec's own members as it declares them, then each superinterface's
   * in the order the {@code extends} clause names them, depth first, so everything one clause
   * brings in comes before the next clause's, and an interface reached twice is read where it is
   * first reached. The order reaches the generated Impl, most visibly as the parameter order of the
   * {@code of(...)} factory, and {@code getAllMembers} does not specify one, so it is imposed
   * rather than relied upon.
   */
  private static List<ExecutableElement> specMembers(Elements elements, TypeElement spec) {
    Map<ExecutableElement, Integer> positions = new HashMap<>();
    numberDeclarations(spec, new HashSet<>(), positions);
    return ElementFilter.methodsIn(elements.getAllMembers(spec)).stream()
        .filter(method -> method.getEnclosingElement().getKind() == ElementKind.INTERFACE)
        .sorted(Comparator.comparing(positions::get))
        .toList();
  }

  private List<ExecutableElement> specMembers(TypeElement spec) {
    return specMembers(processingEnv.getElementUtils(), spec);
  }

  /**
   * Numbers the methods {@code type} declares, then those of each superinterface in turn, in the
   * order {@link #specMembers} lists them. Every member {@code getAllMembers} returns is declared
   * somewhere on this walk: a spec is an interface, whichever route it arrives by, and an interface
   * acquires members only from its superinterfaces.
   */
  private static void numberDeclarations(
      TypeElement type, Set<TypeElement> visited, Map<ExecutableElement, Integer> positions) {
    if (!visited.add(type)) {
      return;
    }
    for (ExecutableElement method : ElementFilter.methodsIn(type.getEnclosedElements())) {
      positions.put(method, positions.size());
    }
    for (TypeMirror parent : type.getInterfaces()) {
      numberDeclarations((TypeElement) ((DeclaredType) parent).asElement(), visited, positions);
    }
  }

  /**
   * A bare {@code @OptionalBridge} marker: the abstract placement, named after the domain component
   * whose {@code Optional} bridges without a leaf (its element copies, or nests through the spec
   * mapping the element pair), and the one placement the Impl owes a stub. The other is the
   * component's own leaf, which stays leaf-shaped and is matched as one — the two can never
   * coexist, since a marker and a same-named leaf declare one method with incompatible return
   * types. Asked only after {@link #validateSpecMethods}, which has already refused a parameterised
   * bridge, so the zero-parameter half of the shape is a precondition rather than a test.
   */
  private boolean isBridgeMarker(TypeElement owner, ExecutableElement method) {
    return method.getAnnotation(OptionalBridge.class) != null
        && method.getModifiers().contains(Modifier.ABSTRACT)
        && !isAbstractLeaf(owner, method);
  }

  /**
   * A bare {@code @MapField} marker: the abstract placement, named after a domain component that is
   * renamed and copies (or nests), and one the Impl owes a stub. A component that is renamed and
   * converted carries the annotation on its own leaf instead, which is matched as a leaf, as {@link
   * #isBridgeMarker}'s two placements are. Asked only after {@link #validateSpecMethods}.
   */
  private boolean isRenameMarker(TypeElement owner, ExecutableElement method) {
    return method.getAnnotation(MapField.class) != null
        && method.getModifiers().contains(Modifier.ABSTRACT)
        && !isAbstractLeaf(owner, method);
  }

  /**
   * The element a bridged {@code Optional}'s type argument stands for: the argument itself, or the
   * bound of an {@code ? extends} wildcard. A wildcard argument can never be matched by a leaf (no
   * method may declare one as a type argument) and can never be {@code isSameType} with the wire
   * component, so reading it as written would refuse every wildcard-carrying component with a fix
   * the author cannot apply. The bridge resolves it instead, as the container generators do, and
   * the generated code types: {@code orElse(null)} widens to the bound, and an {@code
   * Optional<Bound>} is assignable back to the component's declared type.
   */
  private TypeMirror bridgeElement(TypeMirror domainElement) {
    TypeMirror resolved = ProcessorUtils.resolveWildcard(domainElement);
    return resolved != null
        ? resolved
        : processingEnv.getElementUtils().getTypeElement("java.lang.Object").asType();
  }

  /**
   * Whether the spec declares the {@link Kind#OPTIONAL_BRIDGE} correspondence on this domain
   * component, under either placement. Read on demand from the spec's members, like {@link
   * #findLeaf}, so classification needs no separate vocabulary to thread. Every surviving member
   * carrying the annotation is zero-parameter by then, so the name and the annotation identify it.
   */
  private boolean declaresBridge(TypeElement spec, String name) {
    return bridgeDeclaration(spec, name).isPresent();
  }

  /**
   * The spec member declaring the {@link OptionalBridge} on this domain component, under either
   * placement, if any: a marker, or the component's own leaf.
   */
  private Optional<ExecutableElement> bridgeDeclaration(TypeElement spec, String name) {
    return specMembers(spec).stream()
        .filter(
            method ->
                method.getSimpleName().contentEquals(name)
                    && method.getAnnotation(OptionalBridge.class) != null)
        .findFirst();
  }

  /**
   * A bridged correspondence around the one its present value takes, carrying the element type when
   * — and only when — the leg has to name it. The bridged leg wraps the read back into the domain's
   * {@code Optional}, and {@code Optional} is invariant, so an element whose own type arguments
   * include a wildcard must be named: inference would capture it, and {@code Optional<List<CAP>>}
   * is not the declared {@code Optional<List<? extends X>>}. A raw element that copies is named for
   * the same reason: its copy is made through the wildcard view, and {@code Optional<List<CAP>>} is
   * not {@code Optional<List>} either. A wildcard deeper than the element's own arguments never
   * captures, and neither does anything else, so every other pair keeps the shorter inferred leg.
   */
  private static Correspondence bridgedCorrespondence(
      Types types,
      Elements elements,
      Correspondence present,
      TypeMirror element,
      String targetPackage) {
    return new Correspondence(
        present.name(),
        present.wireName(),
        Kind.OPTIONAL_BRIDGE,
        null,
        null,
        present.copy() != null && present.copy().raw()
            ? ProcessorUtils.typeNameOf(types, elements, element, targetPackage)
            : wildcardWitness(types, elements, element, targetPackage),
        null,
        present,
        null,
        null,
        null,
        null,
        null,
        null,
        false,
        null,
        null);
  }

  /**
   * The name a leg writes for a type it has to spell out rather than let javac infer: a type whose
   * own arguments carry a wildcard, which inference would capture, so that the result is not the
   * type the component declares. Null for any other type, which inference gets right. A wildcard
   * deeper than the type's own arguments is never captured, so only they decide.
   */
  private static TypeName wildcardWitness(
      Types types, Elements elements, TypeMirror type, String targetPackage) {
    return type.getKind() == TypeKind.DECLARED && hasWildcardArgument((DeclaredType) type)
        ? ProcessorUtils.typeNameOf(types, elements, type, targetPackage)
        : null;
  }

  /**
   * The key type a lifted map's {@code parseValues} is given where it is called outright, rather
   * than let a nullness checker infer it: the wire's key, where a type inside it is declared
   * nullable, which inference would drop, leaving a key type the wire's map then does not fit. The
   * key's own nullness is left off, since the bulk form's key variable is non-null; a {@code null}
   * key is reported, never handed on. Null for any other key, and for one naming a type variable,
   * which the generated class may not have in scope. The key is never a wildcard itself, since the
   * keys pass through only where both sides declare the same type, which a wildcard is not; a key
   * holding one, as {@code List<? extends @Nullable String>}, is named as it stands.
   */
  private static TypeName keyArgument(
      Types types, Elements elements, TypeMirror wireKey, String targetPackage) {
    return NullableAnnotations.hasNullableTypeArgument(wireKey)
            && !ProcessorUtils.namesTypeVariable(wireKey)
        ? ProcessorUtils.typeNameOf(types, elements, wireKey, targetPackage).withoutAnnotations()
        : null;
  }

  /**
   * The type a lifted map's parse is cast to once its keys are scanned, where the domain declares
   * the key narrower than the wire, as {@code List<String>} against the wire's {@code
   * List<@Nullable String>}: the domain's map, its key marked {@code @NonNull}, in the {@code
   * Validated} the scan hands back. The keys pass through as the wire holds them, so the parse
   * holds the wire's key, which a nullness checker would then hold to the domain's; the scan has
   * reported every {@code null} the domain's key rules out, so the cast is sound for the keys it
   * read, which both sides go on holding, as every key passed through is. The mark is true, since
   * no key is {@code null}, and it makes the cast one javac does not report as redundant. Null
   * where the key does not narrow, narrows where the scan does not check, or widens somewhere
   * ({@link NullScan#narrowsOnlyWhereScanned}), where the wire's key is not named ({@link
   * #keyArgument}), where the domain's value names a type variable, which the generated class may
   * not have in scope, and where the class cannot write the mark.
   */
  private static TypeName keysNarrowed(
      Types types,
      Elements elements,
      TypeMirror wireKey,
      TypeMirror domainKey,
      TypeMirror domainValue,
      NullnessMarks marks,
      String targetPackage) {
    // The keys pass through only where both sides declare the same type, so a domain key names a
    // type variable only where the wire's does, which keyArgument leaves unnamed.
    if (!marks.present()
        || keyArgument(types, elements, wireKey, targetPackage) == null
        || ProcessorUtils.namesTypeVariable(domainValue)
        || !NullScan.narrowsOnlyWhereScanned(wireKey, domainKey)) {
      return null;
    }
    return ParameterizedTypeName.get(
        VALIDATED,
        ParameterizedTypeName.get(NEL, FIELD_ERROR),
        ParameterizedTypeName.get(
            ClassName.get(Map.class),
            marks.nonNull(ProcessorUtils.typeNameOf(types, elements, domainKey, targetPackage)),
            ProcessorUtils.typeNameOf(types, elements, domainValue, targetPackage)));
  }

  /**
   * Refuses a getter-only {@code List} on a sparse update, whose whole contract is that a {@code
   * null} read means "leave unchanged". The JAXB convention creates the list on first call, so the
   * property has no unset state to read as {@code null}: an omitted field arrives as a present
   * empty list, and the edit faithfully writes it, replacing whatever the domain held. Nothing
   * fails, at compile time or at run time — the value is simply gone, which is why this is refused
   * rather than documented.
   *
   * <p>The dense tier keeps the same property, filling it through {@code addAll} (see {@link
   * #checkCollectionGettersFillable}); there absence has no meaning and every component is written.
   * The two tiers refuse and accept the same shape for opposite reasons, so each asks at its own
   * entry point rather than in the bean model they share.
   *
   * <p>The write site is the only signal available: whether a getter creates on first call cannot
   * be read from its signature, so a getter-only {@code List} that would in fact answer {@code
   * null} is refused with the rest. That over-refusal buys a diagnostic in place of silent data
   * loss, and the setter it asks for is a line.
   *
   * <p>The setter alone is not the remedy. A field initialiser ({@code tags = new ArrayList<>()})
   * defeats it the same way, as does a getter that still creates its list on first call, and
   * neither shows in a signature, so a setter-backed property is accepted whatever its field holds.
   * The fix line therefore names both halves of a property that reads {@code null} when omitted:
   * the setter, and a getter that answers {@code null} until it is set.
   *
   * <p>A Lombok {@code @Singular} collection is refused on the same ground, by {@link
   * #reportSingularPatchProperty}: its builder builds an empty collection when nothing is added.
   */
  private boolean checkCollectionsCarryAbsence(TypeElement spec, WireShape.BeanShape bean) {
    for (WireShape.BeanProperty property : bean.properties()) {
      if (property.write().orElse(null) instanceof WireShape.WriteSite.SingularCollection) {
        reportSingularPatchProperty(spec, bean, property);
        return false;
      }
      if (property.write().orElse(null) instanceof WireShape.WriteSite.CollectionAdd write) {
        Diagnostics.error(
            processingEnv.getMessager(),
            spec,
            TAG,
            "bean property '"
                + property.name()
                + "' on '"
                + bean.element().getSimpleName()
                + "' is a getter-only "
                + ProcessorUtils.simpleTypeName(property.type())
                + ", which cannot carry a sparse update's absence (not supported yet).",
            "A sparse update reads null as 'not provided, leave unchanged', and "
                + write.getter()
                + "() creates its list on first call, so it never answers null: a request that"
                + " omits '"
                + property.name()
                + "' would read as a present empty list and clear the domain value.",
            "Give '"
                + property.name()
                + "' a "
                + BeanPropertyAnalyser.setterName(property.name())
                + " setter, and let "
                + write.getter()
                + "() answer null until it is set, with no initialiser on the field and no list"
                + " created on first call, so an omitted field reads as absent; a generated class"
                + " whose getter cannot change needs a hand-written PATCH bean instead.");
        return false;
      }
    }
    return true;
  }

  /**
   * Refuses a Lombok {@code @Singular} collection on a PATCH bean, for the getter-only {@code
   * List}'s reason: the builder builds an empty collection when nothing is added, so the getter
   * never answers {@code null}, and a request that omits the property reads as a present empty
   * collection. Without {@code @Singular}, the builder stores the collection it is given and leaves
   * the field {@code null} until set.
   */
  private void reportSingularPatchProperty(
      TypeElement spec, WireShape.BeanShape bean, WireShape.BeanProperty property) {
    Diagnostics.error(
        processingEnv.getMessager(),
        spec,
        TAG,
        "bean property '"
            + property.name()
            + "' on '"
            + bean.element().getSimpleName()
            + "' is a @Singular collection, which cannot carry a sparse update's absence (not"
            + " supported yet).",
        "A sparse update reads null as 'not provided, leave unchanged', and a @Singular builder"
            + " builds an empty collection when nothing is added, so '"
            + property.name()
            + "' never reads null: a request that omits it would read as a present empty"
            + " collection and clear the domain value.",
        "Drop @Singular from '"
            + property.name()
            + "', so the builder stores the collection it is given and leaves it null until set;"
            + " a generated class that cannot change needs a hand-written PATCH bean instead.");
  }

  /**
   * Refuses an accessor a two-way bean leaves out where leaving it out loses a value, on a mapping
   * that builds and parses. A bean maps the properties it both reads and writes, so a getter
   * nothing writes, or a writer nothing reads, is not mapped. That is harmless for a computed
   * getter or a builder's adder, and silent loss for an accessor named after a domain component the
   * bean carries under no name: build would never write the component.
   */
  private boolean checkAccessorsPair(
      TypeElement spec,
      TypeElement domain,
      WireShape.BeanShape bean,
      Set<String> unmapped,
      BooleanSupplier readable) {
    List<UnpairedRefusal> refusals = uncarriedAccessors(spec, domain, bean, unmapped);
    refusals.forEach(
        refusal -> reportUncarriedAccessor(spec, domain, bean, refusal, false, readable));
    return refusals.isEmpty();
  }

  /**
   * Whether parse could read the whole domain were every getter the bean leaves unpaired under a
   * name a component maps to, and no {@code @Unmapped} marker leaves out, read-only: {@link
   * #pairSurface}'s arithmetic, so a refusal offers {@code @ReadOnly} only where following it maps,
   * not where it meets the projection's refusal.
   */
  private boolean readsDomain(
      TypeElement spec,
      TypeElement domain,
      DeclaredType domainDeclared,
      WireShape.BeanShape bean,
      Set<String> unmapped) {
    Set<String> uncarried =
        uncarriedNames(processingEnv.getElementUtils(), spec, domain, bean).keySet();
    Set<String> wireNames = new LinkedHashSet<>(bean.componentNames());
    bean.unpaired().stream()
        .filter(WireShape.UnpairedAccessor::reads)
        .map(WireShape.UnpairedAccessor::name)
        .filter(uncarried::contains)
        .filter(name -> !unmapped.contains(name))
        .forEach(wireNames::add);
    return domainSlots(processingEnv, spec, domain, domainDeclared)
        == wireNames.size() - derivedCandidateCount(processingEnv, spec, wireNames);
  }

  /**
   * The {@link WireShape.BeanShape#words words} a bean declares that would be refused were no
   * {@code @Unmapped} marker to name them, by the property each is named after. A word is a method
   * in an accessor's shape, such as {@code getaway()}, that runs on in lower case after its prefix,
   * and is no accessor. One is refused where it is named after a domain component and nothing else
   * on the bean does its part for that component: no accessor of its kind under any name the
   * component maps under. A word is passed over where it names nothing the mapping needs, sits
   * beside such an accessor, as {@code getaway()} beside {@code getAway()}, or cannot be the
   * component's accessor, since one of the other kind reads or writes the name at another type, as
   * a {@code setup(Context)} hook beside {@code String getUp()} does. On a mapping that builds, a
   * {@code @ReadOnly} marker that binds ({@code readOnly}) says the property has no setter, so it
   * answers a setter-shaped word; one that binds nothing, as a mix-in's may not, answers nothing.
   */
  private Map<String, List<WireShape.UnpairedAccessor>> refusableWords(
      TypeElement spec, TypeElement domain, WireShape wire, Set<String> readOnly) {
    if (!(wire instanceof WireShape.BeanShape bean)) {
      return Map.of();
    }
    Map<String, List<String>> wireNames =
        wireNamesOf(processingEnv.getElementUtils(), spec, domain);
    Map<String, String> components = componentByWireName(wireNames);
    return bean.words().stream()
        .filter(word -> components.containsKey(word.name()))
        .filter(word -> word.reads() || !readOnly.contains(word.name()))
        .filter(
            word ->
                wireNames.get(components.get(word.name())).stream()
                    .noneMatch(name -> accessorOfItsKind(bean, name, word.reads())))
        .filter(word -> !partnerOfAnotherType(bean, word))
        .collect(
            Collectors.groupingBy(
                WireShape.UnpairedAccessor::name, LinkedHashMap::new, Collectors.toList()));
  }

  /** Refuses the {@link #refusableWords refusable words} no {@code @Unmapped} marker names. */
  private boolean checkWords(
      TypeElement spec,
      TypeElement domain,
      WireShape.BeanShape bean,
      Map<String, List<WireShape.UnpairedAccessor>> refusable,
      Set<String> unmapped,
      boolean sparse) {
    Map<String, String> components =
        componentByWireName(wireNamesOf(processingEnv.getElementUtils(), spec, domain));
    Map<String, List<WireShape.UnpairedAccessor>> refused = new LinkedHashMap<>(refusable);
    refused.keySet().removeAll(unmapped);
    refused.forEach(
        (name, words) -> reportWords(spec, domain, bean, components.get(name), words, sparse));
    return refused.isEmpty();
  }

  /**
   * Whether a bean has an accessor of the given kind for {@code name}, paired or not: a getter, for
   * a word in a getter's shape, or a setter or builder setter, for one in a setter's. Filling a
   * getter-only {@code List} through its getter is no setter, so a word beside it is the only one.
   */
  private static boolean accessorOfItsKind(WireShape.BeanShape bean, String name, boolean reads) {
    return bean.properties().stream()
            .filter(property -> property.name().equals(name))
            .anyMatch(
                property ->
                    reads
                        ? property.getter().isPresent()
                        : property
                            .write()
                            .filter(site -> !(site instanceof WireShape.WriteSite.CollectionAdd))
                            .isPresent())
        || bean.unpaired().stream()
            .anyMatch(other -> other.name().equals(name) && other.reads() == reads);
  }

  /**
   * Whether every accessor the bean has for a word's name takes it at another type: a word that
   * could not pair with them is no accessor of that property. Each is of the other kind, since a
   * word reaching here has none of its own ({@link #accessorOfItsKind}). A name the bean has no
   * accessor for says nothing.
   */
  private boolean partnerOfAnotherType(WireShape.BeanShape bean, WireShape.UnpairedAccessor word) {
    Types types = processingEnv.getTypeUtils();
    List<TypeMirror> partners =
        Stream.concat(
                bean.properties().stream()
                    .filter(property -> property.name().equals(word.name()))
                    .map(WireShape.BeanProperty::type),
                bean.unpaired().stream()
                    .filter(other -> other.name().equals(word.name()))
                    .map(WireShape.UnpairedAccessor::type))
            .toList();
    return !partners.isEmpty()
        && partners.stream().noneMatch(type -> types.isSameType(type, word.type()));
  }

  /**
   * Reports the words that would carry {@code component}, offering each its accessor's name ({@link
   * #renamedWord}), and the {@code @Unmapped} marker that reads them as no accessors, where one can
   * be followed: not beside a {@code @ReadOnly} marker of the name, which it would contradict, nor
   * for a getter on a bean only read, whose parse must fill every component, nor for a setter
   * beside a getter-only {@code List}, whose fill through a getter that hands back a copy would
   * lose the value, nor where no marker can be declared ({@link #unmappedOffer}). On the sparse
   * tier a primitive word is offered its wrapper, and so is the accessor of the other kind beside a
   * single word, or the two would still not pair.
   */
  private void reportWords(
      TypeElement spec,
      TypeElement domain,
      WireShape.BeanShape bean,
      String component,
      List<WireShape.UnpairedAccessor> words,
      boolean sparse) {
    WireShape.UnpairedAccessor first = words.getFirst();
    String name = first.name();
    String owner = "'" + bean.element().getSimpleName() + "'";
    String target =
        "'"
            + domain.getSimpleName()
            + "."
            + component
            + "'"
            + (component.equals(name) ? "" : " (renamed to '" + name + "')");
    String methods = joined(words.stream().map(WireShape.UnpairedAccessor::spelling).toList());
    boolean one = words.size() == 1;
    boolean reads = words.stream().anyMatch(WireShape.UnpairedAccessor::reads);
    boolean writes = words.stream().anyMatch(word -> !word.reads());
    Optional<String> filled =
        bean.properties().stream()
            .filter(property -> property.name().equals(name))
            .filter(
                property ->
                    property.write().orElse(null) instanceof WireShape.WriteSite.CollectionAdd)
            .findFirst()
            .flatMap(WireShape.BeanProperty::getter);
    Optional<String> unmapped =
        sameNamedMember(spec, name)
                    .filter(member -> member.getAnnotation(ReadOnly.class) != null)
                    .isEmpty()
                && !(reads && bean.direction() == WireShape.Direction.PARSE_ONLY)
                && filled.isEmpty()
            ? unmappedOffer(spec, component, first)
            : Optional.empty();
    Types types = processingEnv.getTypeUtils();
    boolean boxed =
        words.stream().anyMatch(word -> !types.isSameType(partnerType(word, sparse), word.type()));
    // A word is refused only beside no accessor of its own kind (accessorOfItsKind), so one of its
    // name is the accessor it would pair once renamed.
    Optional<WireShape.UnpairedAccessor> partner =
        bean.unpaired().stream().filter(other -> other.name().equals(name)).findFirst();
    Diagnostics.error(
        processingEnv.getMessager(),
        spec,
        TAG,
        owner
            + " declares "
            + joined(words.stream().map(WireShape.UnpairedAccessor::signature).toList())
            + ", which "
            + (one ? "is" : "are")
            + " not read as the "
            + joined(words.stream().map(word -> word.role().label()).distinct().toList())
            + " of '"
            + name
            + "'.",
        "A name that runs on in lower case after its get, is or set prefix is a word rather than"
            + " an accessor, which would be spelt "
            + retyped(first, partnerType(first, sparse)).renamedFor(name)
            + ". "
            + (sparse
                ? "updateFrom folds in only what a PATCH bean both reads and writes, so a value the"
                    + " client sends for '"
                    + name
                    + "' would never reach "
                    + target
                : filled.isPresent()
                    ? "Nothing else on "
                        + owner
                        + " sets "
                        + target
                        + ", so build would fill it through "
                        + filled.get()
                        + "().addAll(...) instead"
                    : "With nothing else on "
                        + owner
                        + (reads && writes
                            ? " to read or write it, the mapping would leave " + target + " out"
                            : reads
                                ? " to read it, parse could not fill " + target
                                : " to write it, build would leave " + target + " out"))
            + ", and nothing would say so.",
        (boxed ? "Change " : "Rename ")
            + joined(words.stream().map(word -> renamedWord(word, name, sparse)).toList())
            + partner
                .map(other -> boxedToo(other, partnerType(other, sparse)))
                .orElse(boxed ? ", since a PATCH property must be able to be absent." : ".")
            + unmapped
                .map(
                    offer ->
                        " Or, if "
                            + methods
                            + (one ? " is" : " are")
                            + " not meant to carry "
                            + target
                            + offer)
                .orElse(""));
  }

  /**
   * A word's rename to the accessor it would be, at the {@link #partnerType} a PATCH bean declares
   * a primitive at: {@code setx(int)} to {@code setX(Integer)}, and {@code getx()} to {@code
   * Integer getX()}, since a getter's name alone does not show its type.
   */
  private String renamedWord(WireShape.UnpairedAccessor word, String name, boolean sparse) {
    TypeMirror type = partnerType(word, sparse);
    return word.spelling()
        + " to "
        + (word.reads() && !processingEnv.getTypeUtils().isSameType(type, word.type())
            ? ProcessorUtils.simpleTypeName(type) + " "
            : "")
        + retyped(word, type).renamedFor(name);
  }

  /**
   * Refuses the accessors a PATCH bean leaves out where leaving them out ignores what a client
   * sends. An accessor named after a domain component the bean carries under no name is refused as
   * on a mapping that builds ({@link #checkAccessorsPair}), and so is a {@code setX} setter with no
   * getter, whatever it names: a setter is how the client's value arrives, so one the fold never
   * reads is a field the client can send and the update ignores. A builder's one-argument method is
   * no such signal, being only a candidate writer until a getter pairs it, so it is refused only
   * where it names a component. A method that merely starts with {@code set} ({@code setup}) is no
   * setter at all.
   */
  private boolean checkPatchAccessorsPair(
      TypeElement spec, TypeElement domain, WireShape.BeanShape bean, Set<String> unmapped) {
    List<UnpairedRefusal> refusals = uncarriedAccessors(spec, domain, bean, unmapped);
    refusals.forEach(
        refusal -> reportUncarriedAccessor(spec, domain, bean, refusal, true, () -> false));
    // A setter already refused, or offered as a refusal's likely misspelling, is answered there.
    Set<String> answered =
        refusals.stream()
            .flatMap(
                refusal -> Stream.concat(Stream.of(refusal.accessor()), refusal.partner().stream()))
            .map(WireShape.UnpairedAccessor::name)
            .collect(Collectors.toSet());
    List<WireShape.UnpairedAccessor> unread =
        bean.unpaired().stream()
            .filter(accessor -> !unmapped.contains(accessor.name()))
            .filter(accessor -> accessor.role() == WireShape.UnpairedAccessor.Role.SETTER)
            // set2D(...) spells no name, so no component or marker can be named after it.
            .filter(setter -> SourceVersion.isIdentifier(setter.name()))
            .filter(setter -> !answered.contains(setter.name()))
            .toList();
    unread.forEach(setter -> reportUnreadSetter(spec, domain, bean, setter));
    return refusals.isEmpty() && unread.isEmpty();
  }

  /**
   * An unpaired accessor named after a domain component the bean carries under no name: the
   * component, and the method of the other role that is most likely its misspelling.
   */
  private record UnpairedRefusal(
      WireShape.UnpairedAccessor accessor,
      String component,
      Optional<WireShape.UnpairedAccessor> partner) {}

  /**
   * The unpaired accessors named after a domain component the bean carries under no name, in the
   * bean's order. Each is offered its likely misspelling ({@link #nearestPartner}): an unpaired
   * accessor or a word of the other role. A misspelling is offered once, and never one named after
   * another component the mapping needs, which is a refusal of its own.
   */
  private List<UnpairedRefusal> uncarriedAccessors(
      TypeElement spec, TypeElement domain, WireShape.BeanShape bean, Set<String> unmapped) {
    Map<String, String> uncarried =
        uncarriedNames(processingEnv.getElementUtils(), spec, domain, bean);
    Set<String> offered = new HashSet<>();
    List<UnpairedRefusal> refusals = new ArrayList<>();
    for (WireShape.UnpairedAccessor accessor : bean.unpaired()) {
      String component = unmapped.contains(accessor.name()) ? null : uncarried.get(accessor.name());
      if (component != null) {
        Optional<WireShape.UnpairedAccessor> partner =
            nearestPartner(accessor, bean, uncarried, offered);
        partner.ifPresent(other -> offered.add(other.name()));
        refusals.add(new UnpairedRefusal(accessor, component, partner));
      }
    }
    return List.copyOf(refusals);
  }

  /**
   * The names a mapping needs from a bean that the bean has no property for, each with the domain
   * component it would carry. Every name of a component none of whose names ({@link #wireNamesOf})
   * is a property is needed.
   */
  private static Map<String, String> uncarriedNames(
      Elements elements, TypeElement spec, TypeElement domain, WireShape.BeanShape bean) {
    return uncarriedNames(wireNamesOf(elements, spec, domain), bean);
  }

  /** {@link #uncarriedNames}, over the wire names each component maps under, already read. */
  private static Map<String, String> uncarriedNames(
      Map<String, List<String>> wireNames, WireShape.BeanShape bean) {
    Map<String, List<String>> uncarried = new LinkedHashMap<>(wireNames);
    uncarried
        .values()
        .removeIf(names -> names.stream().anyMatch(name -> bean.componentNamed(name).isPresent()));
    return componentByWireName(uncarried);
  }

  /** Each wire name a component maps under, with that component, the first to claim it winning. */
  private static Map<String, String> componentByWireName(Map<String, List<String>> wireNames) {
    Map<String, String> components = new LinkedHashMap<>();
    wireNames.forEach(
        (component, names) -> names.forEach(name -> components.putIfAbsent(name, component)));
    return components;
  }

  /**
   * The wire names each domain component maps under, by component. A component maps under the
   * targets of the {@code @MapField} renames declared for it, and under its own name unless one of
   * those renames is declared on the spec itself: a local rename binds or is refused, while an
   * inherited one that finds nothing on this wire is inert, and the component then maps by its own
   * name.
   */
  private static Map<String, List<String>> wireNamesOf(
      Elements elements, TypeElement spec, TypeElement domain) {
    List<ExecutableElement> renames =
        specMembers(elements, spec).stream()
            .filter(method -> method.getAnnotation(MapField.class) != null)
            .toList();
    Map<String, List<String>> wireNames = new LinkedHashMap<>();
    for (RecordComponentElement component : domain.getRecordComponents()) {
      String name = component.getSimpleName().toString();
      List<ExecutableElement> renamedBy =
          renames.stream().filter(method -> method.getSimpleName().contentEquals(name)).toList();
      Stream<String> own =
          renamedBy.stream().anyMatch(method -> declaredLocally(method, spec))
              ? Stream.empty()
              : Stream.of(name);
      wireNames.put(
          name,
          Stream.concat(
                  own, renamedBy.stream().map(method -> method.getAnnotation(MapField.class).to()))
              .toList());
    }
    return wireNames;
  }

  /**
   * The getters of a two-way bean that {@code @ReadOnly} markers read as read-only properties: each
   * one a marker names, declared on the spec or inherited, that a domain component maps under, so
   * that parse has a component to read it into. That is an unpaired getter the bean carries no
   * component under ({@link #uncarriedNames}), or a getter-only {@code List}, which is a getter
   * with no setter too, although build would otherwise fill it through {@code getX().addAll(...)}.
   * Shared by the registry, which reads a spec's surface before validating it, and the spec's own
   * processing, so the two cannot disagree on which properties the mapping reads. A marker binding
   * nothing is left to {@link #readOnlyNames}, which refuses a declared one and leaves an inherited
   * one inert.
   */
  private static Set<String> readOnlyGetters(
      Elements elements, TypeElement spec, TypeElement domain, WireShape.BeanShape bean) {
    if (bean.direction() != WireShape.Direction.BIDIRECTIONAL) {
      return Set.of();
    }
    Map<String, List<String>> wireNames = wireNamesOf(elements, spec, domain);
    Set<String> uncarried = uncarriedNames(wireNames, bean).keySet();
    Set<String> mapped =
        wireNames.values().stream().flatMap(List::stream).collect(Collectors.toSet());
    Set<String> getters =
        Stream.concat(
                bean.unpaired().stream()
                    .filter(WireShape.UnpairedAccessor::reads)
                    .map(WireShape.UnpairedAccessor::name)
                    .filter(uncarried::contains),
                bean.properties().stream()
                    .filter(
                        property ->
                            property.write().orElse(null)
                                instanceof WireShape.WriteSite.CollectionAdd)
                    .map(WireShape.BeanProperty::name)
                    .filter(mapped::contains))
            .collect(Collectors.toSet());
    return Collections.unmodifiableSet(
        specMembers(elements, spec).stream()
            .filter(method -> method.getAnnotation(ReadOnly.class) != null)
            .map(method -> method.getSimpleName().toString())
            .filter(getters::contains)
            .collect(Collectors.<String, Set<String>>toCollection(LinkedHashSet::new)));
  }

  /**
   * The accessors an {@code @Unmapped} marker reads as deliberately left out, or null once a marker
   * is reported. A marker the spec declares itself must name an accessor the bean leaves unpaired,
   * or one of the {@code words} the mapping would otherwise refuse ({@link #refusableWords}), on a
   * bean of either direction, which is the typo guard; one inherited from a mix-in binds where it
   * can and is otherwise inert, like every other inherited vocabulary member, so one mix-in serves
   * wires that differ.
   */
  private Set<String> unmappedNames(TypeElement spec, WireShape wire, Set<String> words) {
    Set<String> unpaired =
        wire.unpaired().stream()
            .map(WireShape.UnpairedAccessor::name)
            .collect(Collectors.toCollection(LinkedHashSet::new));
    Set<String> marked = new LinkedHashSet<>();
    for (ExecutableElement method : specMembers(spec)) {
      if (method.getAnnotation(Unmapped.class) == null) {
        continue;
      }
      String name = method.getSimpleName().toString();
      if (unpaired.contains(name) || words.contains(name)) {
        marked.add(name);
        continue;
      }
      if (!declaredLocally(method, spec)) {
        continue;
      }
      if (wire.direction() != WireShape.Direction.BIDIRECTIONAL) {
        reportOneWayMarker(method, name, wire);
        return null;
      }
      boolean carried = wire.componentNamed(name).isPresent();
      Diagnostics.error(
          processingEnv.getMessager(),
          method,
          TAG,
          "@Unmapped method '"
              + name
              + "' names "
              + (carried
                  ? "a property '" + wire.element().getSimpleName() + "' maps."
                  : "no accessor '" + wire.element().getSimpleName() + "' leaves out."),
          carried
              ? "The marker reads an accessor with no partner as deliberate, and '"
                  + name
                  + "' is read and written, so the mapping carries it like any other property."
              : "The marker reads an accessor with no partner as deliberate. "
                  + (unpaired.isEmpty()
                      ? "'" + wire.element().getSimpleName() + "' leaves no accessor unpaired."
                      : "Left unpaired on '"
                          + wire.element().getSimpleName()
                          + "': "
                          + unpaired
                          + "."),
          carried
              ? messageField(wire, name).isPresent()
                  ? "Remove the marker: every field of a protobuf-java message maps, so fill '"
                      + name
                      + "' from a domain component or a derived field."
                  : "Remove the marker; to leave the property out of the mapping, remove one of its"
                      + " accessors from '"
                      + wire.element().getSimpleName()
                      + "'."
              : unpaired.isEmpty()
                  ? "Remove the marker."
                  : "Name the marker after the accessor's property, or remove it."
                      + didYouMean(name, List.copyOf(unpaired)));
      return null;
    }
    return Set.copyOf(marked);
  }

  /**
   * The getters {@code @ReadOnly} markers read as properties, {@code bound} ({@link
   * #readOnlyGetters}) on a mapping that builds, or null once a marker is reported. A marker the
   * spec declares itself must bind, which is the typo guard: it must name an unpaired getter of a
   * two-way bean that a domain component maps under, on a mapping that builds, and a sparse update
   * builds nothing. It must not be marked {@code @Unmapped} as well. One inherited from a mix-in
   * binds where it can and is otherwise inert, and wins over an inherited {@code @Unmapped} naming
   * the same getter, so one mix-in can serve a {@code MappingSpec} and an {@code UpdateSpec} over
   * one bean.
   */
  private Set<String> readOnlyNames(
      TypeElement spec, TypeElement domain, WireShape wire, Set<String> bound, boolean sparse) {
    for (ExecutableElement method : specMembers(spec)) {
      if (method.getAnnotation(ReadOnly.class) == null || !declaredLocally(method, spec)) {
        continue;
      }
      String name = method.getSimpleName().toString();
      if (!bound.contains(name)) {
        reportUnboundReadOnly(spec, domain, method, name, wire, sparse);
        return null;
      }
      if (method.getAnnotation(Unmapped.class) != null) {
        Diagnostics.error(
            processingEnv.getMessager(),
            method,
            TAG,
            "@ReadOnly method '" + name + "' is marked @Unmapped too.",
            "@ReadOnly reads the getter on parse, and @Unmapped leaves it out of the mapping, so"
                + " the two contradict each other on a MappingSpec.",
            "Keep one: @ReadOnly to read '"
                + name
                + "' on parse, or @Unmapped to leave it out. A mix-in that a MappingSpec and an"
                + " UpdateSpec both extend may carry both, since @ReadOnly stays inert on the"
                + " update.");
        return null;
      }
    }
    return bound;
  }

  /** Refuses a {@code @ReadOnly} marker the spec declares that names no getter it can read. */
  private void reportUnboundReadOnly(
      TypeElement spec,
      TypeElement domain,
      ExecutableElement method,
      String name,
      WireShape wire,
      boolean sparse) {
    String bean = wire.element().getSimpleName().toString();
    String what = "@ReadOnly method '" + name + "' ";
    String reads = "The marker reads a getter with no setter as a read-only property";
    if (sparse) {
      Diagnostics.error(
          processingEnv.getMessager(),
          method,
          TAG,
          what + "has no meaning on a sparse update.",
          reads
              + ", which parse reads and build leaves unwritten, and an UpdateSpec has neither:"
              + " it folds what a client sends into an update.",
          messageField(wire, name).isPresent()
              ? "Remove the marker: every field of a protobuf-java message maps, and the update"
                  + " edits '"
                  + name
                  + "' when its FieldMask names it."
              : "Replace @ReadOnly with @Unmapped to leave the accessor out of the update, or"
                  + " remove the marker. A @ReadOnly marker a mix-in declares for a MappingSpec"
                  + " stays inert here.");
      return;
    }
    if (wire.direction() != WireShape.Direction.BIDIRECTIONAL) {
      boolean read = wire.direction() == WireShape.Direction.PARSE_ONLY;
      Diagnostics.error(
          processingEnv.getMessager(),
          method,
          TAG,
          what
              + "has nothing to mark read-only: '"
              + bean
              + "' is only "
              + (read ? "read." : "written."),
          reads
              + (read
                  ? ", and each getter of a bean that is only read is a property already: parse"
                      + " reads those the domain needs."
                  : ", and a bean that is only written has no getter, and its mapping no parse."),
          "Remove the marker.");
      return;
    }
    if (!(wire instanceof WireShape.BeanShape shape)) {
      Diagnostics.error(
          processingEnv.getMessager(),
          method,
          TAG,
          what + "has nothing to mark read-only: '" + bean + "' is a record.",
          reads + ", and a record's components are all read and written.",
          "Remove the marker.");
      return;
    }
    List<WireShape.UnpairedAccessor> unpaired = shape.unpaired();
    Optional<WireShape.UnpairedAccessor> accessor =
        unpaired.stream().filter(named -> named.name().equals(name)).findFirst();
    Map<String, String> uncarried =
        uncarriedNames(processingEnv.getElementUtils(), spec, domain, shape);
    List<String> readable =
        unpaired.stream()
            .filter(WireShape.UnpairedAccessor::reads)
            .map(WireShape.UnpairedAccessor::name)
            .filter(uncarried::containsKey)
            .toList();
    if (wire.componentNamed(name).isPresent()) {
      Diagnostics.error(
          processingEnv.getMessager(),
          method,
          TAG,
          what + "names a property '" + bean + "' maps.",
          reads + ", and '" + name + "' is read and written, so the mapping carries it both ways.",
          messageField(wire, name).isPresent()
              ? "Remove the marker: build writes every field of a protobuf-java message it maps."
              : "Remove the marker; to leave the property unwritten, remove its writer from '"
                  + bean
                  + "'.");
    } else if (accessor.filter(found -> !found.reads()).isPresent()) {
      Diagnostics.error(
          processingEnv.getMessager(),
          method,
          TAG,
          what
              + "names a "
              + accessor.get().role().label()
              + ", "
              + accessor.get().signature()
              + ", with no getter.",
          reads + ", and '" + bean + "' has no getter for '" + name + "' for parse to read.",
          "Name the marker after an unpaired getter, or remove it." + didYouMean(name, readable));
    } else if (accessor.isPresent()) {
      Diagnostics.error(
          processingEnv.getMessager(),
          method,
          TAG,
          what
              + "names a getter, "
              + accessor.get().signature()
              + ", that no domain component maps to.",
          reads
              + ", and parse reads it into the domain component that maps under its name. No"
              + " component of '"
              + domain.getSimpleName()
              + "' needs '"
              + name
              + "': none maps under it, or the one that does is carried by another property of '"
              + bean
              + "'. A getter no component needs is left out without a marker.",
          "Remove the marker, or map the component it should fill to it with '@MapField(to = \""
              + name
              + "\")'.");
    } else {
      Diagnostics.error(
          processingEnv.getMessager(),
          method,
          TAG,
          what + "names no getter '" + bean + "' leaves unpaired.",
          reads
              + ". "
              + (readable.isEmpty()
                  ? "'" + bean + "' leaves no getter unpaired that a domain component maps to."
                  : "Getters '"
                      + bean
                      + "' leaves unpaired that a domain component maps to: "
                      + readable
                      + "."),
          readable.isEmpty()
              ? "Remove the marker."
              : "Name the marker after the getter's property, or remove it."
                  + didYouMean(name, readable));
    }
  }

  /**
   * Refuses a read-only property on a bean still narrower than the domain. A read-only property is
   * one parse reads, and a projection has no parse: its write-back reads the wire into a domain it
   * is given, which would take the value build never wrote.
   */
  private void reportReadOnlyOnProjection(
      TypeElement spec,
      TypeElement domain,
      WireShape wire,
      Map<String, String> renames,
      List<String> readOnly) {
    String bean = wire.element().getSimpleName().toString();
    List<String> missing =
        componentNames(domain).stream()
            .filter(name -> wire.componentNamed(renames.getOrDefault(name, name)).isEmpty())
            .toList();
    String properties =
        readOnly.size() == 1
            ? "the read-only property '" + readOnly.getFirst() + "'"
            : "the read-only properties " + readOnly;
    Diagnostics.error(
        processingEnv.getMessager(),
        spec,
        TAG,
        "'" + bean + "' maps as a projection, which has no parse to read " + properties + ".",
        "'"
            + bean
            + "' has no property for "
            + missing
            + " of '"
            + domain.getSimpleName()
            + "'. A read-only property is one parse reads and build leaves out, and a projection"
            + " has no parse: it builds, and writes a wire back onto a domain value it is given.",
        "Give '"
            + bean
            + "' a property for "
            + missing
            + ", so that parse can read the whole domain; or, to map the projection, replace"
            + " @ReadOnly with @Unmapped on "
            + (readOnly.size() == 1 ? "'" + readOnly.getFirst() + "()'" : readOnly)
            + ".");
  }

  /**
   * Refuses a marker the spec declares on a bean crossed one way. Such a bean pairs nothing, so
   * each of its accessors is a property of its own and none is left unpaired for a marker to name.
   */
  private void reportOneWayMarker(ExecutableElement method, String name, WireShape wire) {
    String bean = wire.element().getSimpleName().toString();
    boolean read = wire.direction() == WireShape.Direction.PARSE_ONLY;
    String way = read ? "read" : "written";
    String accessor = read ? "getter" : "writer";
    String because =
        read
            ? "parse reads those the domain needs and never calls the rest."
            : "build fills each one.";
    String fix =
        read
            ? "Remove the marker."
            : "Remove the marker, and fill a writer no domain component names with a derived field,"
                + " or remove that writer from '"
                + bean
                + "'.";
    Diagnostics.error(
        processingEnv.getMessager(),
        method,
        TAG,
        "@Unmapped method '"
            + name
            + "' has nothing to leave out: '"
            + bean
            + "' is only "
            + way
            + ".",
        "The marker reads an accessor with no partner as deliberate, and each "
            + accessor
            + " of a bean that is only "
            + way
            + " is a property of its own, so none is left unpaired: "
            + because,
        fix);
  }

  /**
   * The likely misspelling of an unpaired accessor: the nearest unpaired accessor of the other role
   * at the same type, or a method of that role that spells the accessor's own name. A {@link
   * WireShape.BeanShape#words word} such as {@code setx(int)}, and a builder's {@code
   * setaway(String)}, which spells {@code away} after its {@code set}, make looser candidates,
   * since {@code setup}, {@code settle} and {@code settings} are words too, so they are taken only
   * where they spell it exactly. A word may differ by boxing alone, as {@code setx(int)} beside
   * {@code Integer getX()} does, since that is what passed it over.
   */
  private Optional<WireShape.UnpairedAccessor> nearestPartner(
      WireShape.UnpairedAccessor accessor,
      WireShape.BeanShape bean,
      Map<String, String> uncarried,
      Set<String> offered) {
    Types types = processingEnv.getTypeUtils();
    Stream<WireShape.UnpairedAccessor> unpaired =
        bean.unpaired().stream()
            .filter(other -> types.isSameType(other.type(), accessor.type()))
            .filter(
                other ->
                    spelledAfterSet(other)
                        .map(accessor.name()::equals)
                        .orElseGet(() -> !uncarried.containsKey(other.name())));
    Stream<WireShape.UnpairedAccessor> words =
        bean.words().stream()
            .filter(word -> word.name().equals(accessor.name()))
            .filter(word -> types.isSameType(boxed(word.type()), boxed(accessor.type())));
    return Stream.concat(unpaired, words)
        .filter(other -> other.reads() != accessor.reads())
        .filter(other -> !offered.contains(other.name()))
        .map(
            other ->
                Map.entry(
                    other,
                    ProcessorUtils.editDistance(
                        accessor.name(), spelledAfterSet(other).orElse(other.name()))))
        .filter(near -> near.getValue() < ProcessorUtils.NEAR_MISS)
        .min(Map.Entry.comparingByValue())
        .map(Map.Entry::getKey);
  }

  /** The name a builder's {@code setaway(String)} spells after its {@code set}: {@code away}. */
  private static Optional<String> spelledAfterSet(WireShape.UnpairedAccessor accessor) {
    return accessor.role() == WireShape.UnpairedAccessor.Role.BUILDER_SETTER
        ? BeanPropertyAnalyser.spelledAfterSet(accessor.method())
        : Optional.empty();
  }

  /**
   * Reports an accessor {@link #uncarriedAccessors} names, offering its partner, then its likely
   * misspelling, or else the markers that read it as deliberate: {@code @ReadOnly} for a getter
   * where parse could then read the whole domain ({@code readable}), and {@code @Unmapped}.
   */
  private void reportUncarriedAccessor(
      TypeElement spec,
      TypeElement domain,
      WireShape.BeanShape bean,
      UnpairedRefusal refusal,
      boolean sparse,
      BooleanSupplier readable) {
    WireShape.UnpairedAccessor accessor = refusal.accessor();
    String name = accessor.name();
    String component = "'" + domain.getSimpleName() + "." + refusal.component() + "'";
    String target =
        component + (refusal.component().equals(name) ? "" : " (renamed to '" + name + "')");
    Diagnostics.error(
        processingEnv.getMessager(),
        spec,
        TAG,
        unpairedWhat(bean, accessor),
        sparse
            ? "updateFrom folds in only the properties a PATCH bean both reads and writes, so a"
                + " value the client sends for '"
                + name
                + "' would never reach "
                + target
                + ", and nothing would say so."
            : "A mapping carries only the properties a bean both reads and writes, so "
                + target
                + " would go unmapped without a word: build would never write it.",
        addPartner(bean, accessor, sparse)
            + refusal
                .partner()
                .map(other -> partnerRename(accessor, other, sparse))
                .orElse(
                    // A keyword, as a rename to 'default' gives, can name no marker.
                    (accessor.reads() && readable.getAsBoolean() && SourceVersion.isName(name)
                            ? readOnlyOffer(spec, accessor)
                            : "")
                        + unmappedOffer(spec, refusal.component(), accessor)
                            .map(
                                offer ->
                                    (sparse
                                            ? " Or, if clients must not change " + component
                                            : " Or, if "
                                                + accessor.signature()
                                                + " is not meant to carry "
                                                + component)
                                        + offer)
                            .orElse("")));
  }

  /**
   * The rename that pairs an unpaired accessor with its likely misspelling: after the accessor's
   * property, and at the {@link #partnerType} where the misspelling declares another, as a word
   * that differs by boxing alone does.
   */
  private String partnerRename(
      WireShape.UnpairedAccessor accessor, WireShape.UnpairedAccessor other, boolean sparse) {
    String name = accessor.name();
    TypeMirror type = partnerType(accessor, sparse);
    return " Or, if "
        + other.signature()
        + " is meant to "
        + (accessor.reads() ? "write" : "read")
        + " '"
        + name
        + "', "
        + (processingEnv.getTypeUtils().isSameType(other.type(), type)
            ? "rename it "
            : "change it to " + (other.reads() ? ProcessorUtils.simpleTypeName(type) + " " : ""))
        + retyped(other, type).renamedFor(name)
        + boxedToo(accessor, type);
  }

  /**
   * The type the accessor pairing {@code accessor} is offered at: its own, or on the sparse tier a
   * primitive's wrapper, since a PATCH property must be able to be absent.
   */
  private TypeMirror partnerType(WireShape.UnpairedAccessor accessor, boolean sparse) {
    return sparse ? boxed(accessor.type()) : accessor.type();
  }

  /** {@code accessor} declared at {@code type}, as a fix line that retypes it spells it. */
  private static WireShape.UnpairedAccessor retyped(
      WireShape.UnpairedAccessor accessor, TypeMirror type) {
    return new WireShape.UnpairedAccessor(
        accessor.name(), accessor.method(), type, accessor.role(), accessor.inheritedFrom());
  }

  /**
   * The end of a line offering a partner at {@code type}: where that is a primitive's wrapper, the
   * accessor is to be declared with it too, or the two would still not pair.
   */
  private String boxedToo(WireShape.UnpairedAccessor accessor, TypeMirror type) {
    return processingEnv.getTypeUtils().isSameType(type, accessor.type())
        ? "."
        : ", and declare "
            + accessor.signature()
            + " with "
            + ProcessorUtils.simpleTypeName(type)
            + " too, since a PATCH property must be able to be absent.";
  }

  /**
   * The {@code @ReadOnly} marker offered to a getter a two-way bean leaves unpaired, where it is
   * the one declaration that keeps {@code parse}. A method the spec already has under the getter's
   * name, which it cannot declare a marker beside, takes the annotation where it is a marker or the
   * leaf converting the component, and is replaced by the marker where it is neither.
   */
  private String readOnlyOffer(TypeElement spec, WireShape.UnpairedAccessor accessor) {
    String name = accessor.name();
    String marker =
        "'@ReadOnly " + ProcessorUtils.simpleTypeName(accessor.type()) + " " + name + "();'";
    return " Or, if '"
        + name
        + "' is read-only, "
        + sameNamedMember(spec, name)
            .map(
                existing ->
                    existing.isDefault() && !isLeafShaped(spec, existing)
                        ? "replace " + memberIn(existing, spec) + " with " + marker
                        : "annotate " + memberIn(existing, spec) + " with @ReadOnly")
            .orElse("declare " + marker + " on the spec")
        + ": parse reads "
        + accessor.signature()
        + ", and build leaves '"
        + name
        + "' unwritten.";
  }

  /**
   * How the {@code @Unmapped} marker is offered, after the sentence naming the accessor it leaves
   * out: declared on the spec, or on a method the spec already has under the accessor's name,
   * annotated where it is a marker, and replaced where it has a body, which a marker cannot have. A
   * method with a body that a mix-in declares may serve another spec, such as the leaf a mapping
   * sharing the mix-in converts the component through, so it moves to the specs that use it rather
   * than being replaced in the mix-in. A {@code @MapField} rename the spec declares onto the
   * accessor's name binds or is refused, so the marker that takes its target off the wire replaces
   * it: beside it, the rename would name nothing on the wire. Empty where no marker can be
   * declared: for a keyword, such as a rename to {@code default} gives, and in place of such a
   * rename where the spec already has a member under the accessor's name ({@link #markerFits}).
   */
  private Optional<String> unmappedOffer(
      TypeElement spec, String component, WireShape.UnpairedAccessor accessor) {
    if (!SourceVersion.isName(accessor.name())) {
      return Optional.empty();
    }
    // A rename the spec declares is the one name the component maps under (wireNamesOf), so it is
    // the accessor's.
    Optional<ExecutableElement> rename =
        sameNamedMember(spec, component)
            .filter(member -> declaredLocally(member, spec))
            .filter(member -> member.getAnnotation(MapField.class) != null);
    if (rename.isPresent()) {
      return markerFits(spec, accessor.name())
          ? Optional.of(
              ", replace "
                  + memberIn(rename.get(), spec)
                  + " with "
                  + unmappedMarker(accessor)
                  + ".")
          : Optional.empty();
    }
    return Optional.of(
        sameNamedMember(spec, accessor.name())
                .map(
                    member ->
                        !member.isDefault()
                            ? ", annotate " + memberIn(member, spec) + " with @Unmapped"
                            : declaredLocally(member, spec)
                                ? ", replace "
                                    + memberIn(member, spec)
                                    + " with "
                                    + unmappedMarker(accessor)
                                : ", move "
                                    + memberIn(member, spec)
                                    + " onto the specs that use it, and declare "
                                    + unmappedMarker(accessor)
                                    + " on this spec")
                .orElse(", declare " + unmappedMarker(accessor) + " on the spec")
            + ".");
  }

  private void reportUnreadSetter(
      TypeElement spec,
      TypeElement domain,
      WireShape.BeanShape bean,
      WireShape.UnpairedAccessor setter) {
    String name = setter.name();
    String removal =
        "Remove " + setter.signature() + " from '" + bean.element().getSimpleName() + "'";
    // A component of that name is carried under a rename, or its setter would have been refused as
    // one the mapping needs.
    boolean renamed = componentNames(domain).contains(name);
    Diagnostics.error(
        processingEnv.getMessager(),
        spec,
        TAG,
        unpairedWhat(bean, setter),
        "updateFrom folds in only the properties a PATCH bean both reads and writes, and a setter is"
            + " how a client's value arrives, so a value the client sends for '"
            + name
            + "' would be ignored without a word"
            + (renamed
                ? ": '"
                    + domain.getSimpleName()
                    + "."
                    + name
                    + "' is renamed by @MapField, and the update reads it under that name."
                : ", and '"
                    + domain.getSimpleName()
                    + "' has no component named '"
                    + name
                    + "' for a getter alone to map it to."),
        (renamed
                ? removal + "."
                : removal
                    + ", or rename it after the component it should update and give it a getter.")
            // A keyword, as setDefault(...) gives, can name no marker, and nor can the name of a
            // component the spec renames, whose rename is already declared under it.
            + (markerFits(spec, name)
                ? " Or declare "
                    + unmappedMarker(setter)
                    + " on the spec, to leave it out deliberately."
                : ""));
  }

  /**
   * Whether a marker named {@code name} can be declared on the spec: no method can be named after a
   * keyword, and none beside a member the spec already has under the name, such as the rename of
   * the component it is named after.
   */
  private boolean markerFits(TypeElement spec, String name) {
    return SourceVersion.isName(name) && sameNamedMember(spec, name).isEmpty();
  }

  /**
   * The marker declaration that reads an accessor's omission as deliberate. Its return type is
   * never read, so it is written as one the spec can declare: a type variable of the accessor's own
   * by its erasure, and a raw type with a wildcard for each parameter.
   */
  private String unmappedMarker(WireShape.UnpairedAccessor accessor) {
    TypeMirror type = accessor.type();
    String written =
        type.getKind() == TypeKind.TYPEVAR
            ? ProcessorUtils.simpleTypeName(processingEnv.getTypeUtils().erasure(type))
            : type instanceof DeclaredType declared
                    && declared.getTypeArguments().isEmpty()
                    && !((TypeElement) declared.asElement()).getTypeParameters().isEmpty()
                ? ProcessorUtils.simpleTypeName(type)
                    + Collections.nCopies(
                            ((TypeElement) declared.asElement()).getTypeParameters().size(), "?")
                        .stream()
                        .collect(Collectors.joining(", ", "<", ">"))
                : ProcessorUtils.simpleTypeName(type);
    return "'@Unmapped " + written + " " + accessor.name() + "();'";
  }

  /** The what-line of an unpaired accessor's refusal: which accessor it has, and which it lacks. */
  private static String unpairedWhat(
      WireShape.BeanShape bean, WireShape.UnpairedAccessor accessor) {
    return "bean property '"
        + accessor.name()
        + "' on '"
        + bean.element().getSimpleName()
        + "' has a "
        + accessor.role().label()
        + ", "
        + accessor.signature()
        + ", but no "
        + partnerRole(bean, accessor).label()
        + ", so the mapping leaves it out.";
  }

  /**
   * The role of the accessor that would pair {@code accessor}: a getter, or the bean's kind of
   * writer. A two-way bean always has a construction strategy, which names that writer.
   */
  private static WireShape.UnpairedAccessor.Role partnerRole(
      WireShape.BeanShape bean, WireShape.UnpairedAccessor accessor) {
    if (!accessor.reads()) {
      return WireShape.UnpairedAccessor.Role.GETTER;
    }
    return bean.strategy().orElseThrow() instanceof WireShape.ConstructionStrategy.Builder
        ? WireShape.UnpairedAccessor.Role.BUILDER_SETTER
        : WireShape.UnpairedAccessor.Role.SETTER;
  }

  /**
   * The fix that pairs {@code accessor}: the accessor it lacks, spelt out. A PATCH property must be
   * able to be absent, so on the sparse tier a primitive is offered its wrapper, on both accessors.
   */
  private String addPartner(
      WireShape.BeanShape bean, WireShape.UnpairedAccessor accessor, boolean sparse) {
    String owner = "'" + bean.element().getSimpleName() + "'";
    String suffix = BeanPropertyAnalyser.accessorSuffix(accessor.name());
    TypeMirror partnerType = partnerType(accessor, sparse);
    String type = ProcessorUtils.simpleTypeName(partnerType);
    String add =
        switch (partnerRole(bean, accessor)) {
          case GETTER -> "Add " + type + " get" + suffix + "() to " + owner;
          case SETTER -> "Add set" + suffix + "(" + type + ") to " + owner;
          case BUILDER_SETTER ->
              "Add a setter for '"
                  + accessor.name()
                  + "' taking "
                  + type
                  + " to the builder of "
                  + owner;
        };
    return add + boxedToo(accessor, partnerType);
  }

  /**
   * Refuses a PATCH bean that is not both read and written. A sparse update only reads its wire,
   * but it reads {@code null} as "not provided", and only a bean that is written can leave a
   * property unset: a read-only bean's getter may answer from its constructor or create its value
   * on first call, and either reads as present and overwrites the domain value, with nothing in the
   * signatures to say which. A bean that cannot be read has nothing to fold at all.
   *
   * <p>Being written is necessary, not sufficient: a written bean whose field carries an
   * initialiser reads that default as present just the same, and no signature shows it either, so
   * the fix line asks for the getter's half as well as the writer.
   */
  private boolean checkPatchBeanTwoWay(TypeElement spec, WireShape.BeanShape bean) {
    WireShape.Direction direction = bean.direction();
    if (direction == WireShape.Direction.BIDIRECTIONAL) {
      return true;
    }
    String name = bean.element().getSimpleName().toString();
    if (direction == WireShape.Direction.PARSE_ONLY) {
      Diagnostics.error(
          processingEnv.getMessager(),
          spec,
          TAG,
          "'"
              + name
              + "' has getters but no way to be written, so it cannot serve as a sparse update's"
              + " PATCH bean.",
          "A sparse update reads null as 'not provided, leave unchanged', and only a bean that is"
              + " written can leave a property unset: a read-only bean's getter may answer from its"
              + " constructor or create its value on first call, and either reads as present and"
              + " overwrites the domain value.",
          "Give '"
              + name
              + "' setters or a builder for its properties, and getters that answer null until"
              + " a value is set, so an omitted field stays null, or extend MappingSpec instead,"
              + " whose dense parse needs no absence.");
    } else {
      Diagnostics.error(
          processingEnv.getMessager(),
          spec,
          TAG,
          "'" + name + "' declares no getters, so a sparse update has nothing to read from it.",
          "updateFrom reads each property of the PATCH bean and folds in the present ones, and '"
              + name
              + "' can be written but not read.",
          "Give '" + name + "' getX getters for the properties it carries.");
    }
    return false;
  }

  /**
   * Says which way a one-directional bean maps, once per spec. The bean's shape decides rather than
   * a declaration, so this note is what keeps an unintended reading in view: a bean meant to be
   * built whose constructor the Impl cannot call would otherwise lose its {@code build} unremarked.
   */
  private void noteOneDirectional(
      TypeElement spec, WireShape.BeanShape bean, BeanPropertyAnalyser analyser) {
    String name = bean.element().getSimpleName().toString();
    if (bean.direction() == WireShape.Direction.PARSE_ONLY) {
      boolean unreachable = analyser.declaresSetters(bean.element());
      Diagnostics.note(
          processingEnv.getMessager(),
          spec,
          TAG,
          "'"
              + name
              + "' maps parse-only: the generated Impl carries parse and asValidatedParse(), and no"
              + " build.",
          unreachable
              ? "'"
                  + name
                  + "' has setters, but no no-args constructor the generated Impl can call from"
                  + " package '"
                  + processingEnv.getElementUtils().getPackageOf(spec).getQualifiedName()
                  + "', so nothing can write it."
              : "'"
                  + name
                  + "' has getters but no setX setters and no builder that fills it, so nothing"
                  + " can write it.",
          unreachable
              ? "If '"
                  + name
                  + "' should be built too, give it a no-args constructor the generated Impl can"
                  + " call: public, or package-private beside the spec."
              : "If '"
                  + name
                  + "' should be built too, give it a no-args constructor with setX setters"
                  + " matching its getters, or a builder.");
      return;
    }
    Diagnostics.note(
        processingEnv.getMessager(),
        spec,
        TAG,
        "'"
            + name
            + "' maps build-only: the generated Impl carries build and asValidatedBuild(), and no"
            + " parse.",
        "'" + name + "' can be written but declares no getX or isX getter, so nothing can read it.",
        "If '" + name + "' should be parsed too, give it getters matching its setters.");
  }

  /**
   * Says that a mapping takes two halves from what it nests or dispatches to where it builds and
   * parses ({@code halves}, in classification order): a note, as for a one-directional bean, since
   * the tier is inferred and its Impl carries no {@code asValidatedPrism()}. The reason is the one
   * its registration took, which a refusal elsewhere names too, and every other place it takes two
   * halves from is listed, so that one compilation names them all. A component offers the leaves
   * that would keep the whole prism, at the cost the note names; dispatch has no leaf to offer.
   */
  private void noteHalves(TypeElement spec, List<RegisteredSpec> registry, List<Nest> halves) {
    Nest reason =
        registry.stream()
            .filter(r -> r.spec().equals(spec))
            .findFirst()
            .map(RegisteredSpec::via)
            .orElse(halves.getFirst());
    List<String> others =
        halves.stream()
            .filter(nest -> !nest.how().equals(reason.how()))
            .map(Nest::source)
            .distinct()
            .toList();
    List<String> leaves =
        halves.stream()
            .flatMap(nest -> nest instanceof Nest.At at ? Stream.of(at.leaf()) : Stream.empty())
            .map(leaf -> "'" + leaf + "'")
            .distinct()
            .toList();
    Diagnostics.note(
        processingEnv.getMessager(),
        spec,
        TAG,
        "'"
            + spec.getSimpleName()
            + "' maps as two halves: the generated Impl carries parse, build, asValidatedParse()"
            + " and asValidatedBuild(), and no asValidatedPrism().",
        "It "
            + reason.how()
            + ", which "
            + reason.spec().halvesReason()
            + ": build leaves "
            + (reason.spec().severalReadOnly() ? "those properties" : "that property")
            + " out, so parse cannot read back what build wrote."
            + (others.isEmpty() ? "" : " Two halves come from " + joined(others) + " too."),
        "Law-check each direction with the MappingLaws overloads for one direction."
            + (leaves.isEmpty()
                ? ""
                : " To keep asValidatedPrism() anyway, declare a leaf joining the nested halves"
                    + (leaves.size() == 1 ? " for " : " for each of ")
                    + joined(leaves)
                    + ", at the cost of a round trip that loses what the nested build leaves"
                    + " out."));
  }

  /**
   * The places {@code spec} takes two halves from, among what it nests or dispatches to: each spec
   * with two halves, but for one that takes them from {@code spec} itself, which it nests, as a
   * recursive mapping does, or which nests it back. A mapping taking two halves at all takes them
   * from somewhere else too, or from a read-only property of its own, so leaving those out never
   * changes its tier.
   */
  private static List<Nest> halvesGiven(TypeElement spec, List<Nest> nests) {
    return nests.stream()
        .filter(nest -> nest.spec().surface() == Surface.HALVES)
        .filter(nest -> !nest.spec().spec().equals(spec) && !nest.spec().takesHalvesFrom(spec))
        .toList();
  }

  /** Names as a sentence lists them: "a", "a and b", "a, b and c". */
  private static String joined(List<String> names) {
    return Diagnostics.joinNames(names, "and");
  }

  /**
   * Says that a bean whose every property a {@code @ReadOnly} marker reads maps parse-only, since
   * its markers leave build nothing to write: a note, as for a bean whose own shape decides.
   */
  private void noteEveryPropertyReadOnly(TypeElement spec, WireShape wire) {
    String name = wire.element().getSimpleName().toString();
    Diagnostics.note(
        processingEnv.getMessager(),
        spec,
        TAG,
        "'"
            + name
            + "' maps parse-only: the generated Impl carries parse and asValidatedParse(), and no"
            + " build.",
        "Every property of '" + name + "' is read-only, so build would write nothing.",
        "If '" + name + "' should be built too, remove @ReadOnly from a property build writes.");
  }

  /**
   * Refuses a getter-only {@code List} the build could not fill. Such a property is written by the
   * JAXB convention, {@code getX().addAll(...)}, and {@code addAll(Collection<? extends E>)} needs
   * the element type the declaration withholds: over a raw receiver the call is unchecked, which
   * fails any build running {@code -Werror}, and over a wildcard one the receiver and the argument
   * capture separately, so no argument can satisfy it. The generated Impl is what breaks, and the
   * author cannot edit it, so the refusal lands on the declaration that can be changed.
   *
   * <p>Asked only where a {@code build} is emitted, of the bean as the mapping reads it, so a list
   * a {@code @ReadOnly} marker reads, which build never fills, is not asked about. The sparse tier
   * shares the bean model but reads the property and never writes it, so the same bean maps there
   * untouched.
   */
  private boolean checkCollectionGettersFillable(
      TypeElement spec, TypeElement domain, WireShape.BeanShape bean) {
    for (WireShape.BeanProperty property : bean.properties()) {
      if (property.write().orElse(null) instanceof WireShape.WriteSite.CollectionAdd write
          && !hasProperArguments(property.type())) {
        reportUnfillableCollectionGetter(spec, domain, bean.element(), property, write);
        return false;
      }
    }
    return true;
  }

  /**
   * The two causes read differently to the author who hit them, so they say different things: a raw
   * property names no element type at all, and a wildcard one names a bound that is a fresh type at
   * every mention. Only the raw author is told to add type arguments; the wildcard author already
   * has one.
   *
   * <p>The fix offered is the one the domain component the property pairs with can take. A
   * component that declares the property's own type, a raw or wildcard {@code List}, is met by a
   * setter, which takes the property as declared; the element type would differ from it. A {@code
   * List} component naming its element type, such as {@code List<String>}, is met by the getter
   * returning that type, which the line names, since a wildcard's bound need not be the element the
   * component holds; a setter taking the raw or wildcard type would differ from it. Where the
   * component is neither, or no component has the property's name, both fixes are offered.
   */
  private void reportUnfillableCollectionGetter(
      TypeElement spec,
      TypeElement domain,
      TypeElement bean,
      WireShape.BeanProperty property,
      WireShape.WriteSite.CollectionAdd write) {
    boolean raw = ProcessorUtils.isRaw((DeclaredType) property.type());
    String setter = BeanPropertyAnalyser.setterName(property.name());
    TypeMirror component = componentTypeNamed(domain, property.name());
    boolean setterOnly =
        component != null && processingEnv.getTypeUtils().isSameType(component, property.type());
    // The same type as the property is raw or a wildcard too, so it never names its element.
    boolean elementOnly =
        component instanceof DeclaredType declared
            && isExactly(declared, "java.util.List")
            && hasProperArguments(declared);
    String declareFix =
        raw
            ? "Declare the type arguments on '" + write.getter() + "()'"
            : "Replace the wildcard on '" + write.getter() + "()'";
    String setterFix =
        "give '"
            + property.name()
            + "' a "
            + setter
            + " setter, which takes the property as declared";
    String fix =
        setterOnly
            ? "Give '"
                + property.name()
                + "' a "
                + setter
                + " setter, which takes the property as declared, since '"
                + property.name()
                + "' on '"
                + domain.getSimpleName()
                + "' declares the same type."
            : elementOnly
                ? declareFix
                    + " so it returns "
                    + ProcessorUtils.simpleTypeName(component)
                    + ", the type of '"
                    + property.name()
                    + "' on '"
                    + domain.getSimpleName()
                    + "'."
                : declareFix
                    + (raw ? ", for example List<T>" : " with the element type it stands for")
                    + ", or "
                    + setterFix
                    + ".";
    Diagnostics.error(
        processingEnv.getMessager(),
        spec,
        TAG,
        "bean property '"
            + property.name()
            + "' on '"
            + bean.getSimpleName()
            + "' is a getter-only "
            + ProcessorUtils.simpleTypeName(property.type())
            + ", which a build cannot fill (not supported yet).",
        "A getter-only List is filled by the JAXB convention, "
            + write.getter()
            + "().addAll(...), and addAll needs an element type it can name: "
            + (raw
                ? "a raw List names none, so the call is unchecked"
                : "a wildcard argument is a fresh type at each mention, so the receiver and the"
                    + " argument never meet")
            + ".",
        fix);
  }

  /** The declared type of the record component of {@code domain} named {@code name}, or null. */
  private static TypeMirror componentTypeNamed(TypeElement domain, String name) {
    return domain.getRecordComponents().stream()
        .filter(component -> component.getSimpleName().contentEquals(name))
        .map(component -> component.asType())
        .findFirst()
        .orElse(null);
  }

  /**
   * The write site of a wire property, or null when the wire is a record or names no such property.
   * Read where a correspondence turns on how the property is <em>written</em>, not just on its
   * type.
   */
  private static WireShape.WriteSite writeSite(WireShape wire, String wireName) {
    if (!(wire instanceof WireShape.BeanShape bean)) {
      return null;
    }
    return bean.properties().stream()
        .filter(property -> property.name().equals(wireName))
        .findFirst()
        .flatMap(WireShape.BeanProperty::write)
        .orElse(null);
  }

  /**
   * What a protobuf-java message says of its field named {@code wireName}: empty on any other wire.
   */
  private static Optional<WireShape.MessageField> messageField(WireShape wire, String wireName) {
    return wire.componentNamed(wireName).flatMap(WireShape.WireComponent::field);
  }

  /**
   * Refuses each member of a protobuf-java oneof that a correspondence fills with anything but a
   * domain {@code Optional}, and answers whether none was. Setting one member of a oneof clears the
   * others, so {@code build}, which writes every field it fills, would keep only the last member it
   * wrote. A bridged {@code Optional} reads a member that is not set as empty, and leaves an empty
   * one unwritten, so the member the message holds is the one present.
   */
  private boolean checkOneofsBridged(
      TypeElement spec, TypeElement domain, WireShape wire, List<Correspondence> comps) {
    List<Correspondence> unbridged =
        comps.stream()
            .filter(
                c ->
                    c.kind() != Kind.OPTIONAL_BRIDGE
                        && c.kind() != Kind.ONEOF
                        && messageField(wire, c.wireName())
                            .flatMap(WireShape.MessageField::oneof)
                            .isPresent())
            .toList();
    for (Correspondence c : unbridged) {
      String oneof =
          messageField(wire, c.wireName())
              .flatMap(WireShape.MessageField::oneof)
              .orElseThrow()
              .oneof();
      String member =
          "'"
              + c.wireName()
              + "', a member of the oneof '"
              + oneof
              + "' of the protobuf-java message '"
              + wire.element().getSimpleName()
              + "'";
      String why =
          "Setting one member of a oneof clears the others, so build, which writes every field it"
              + " fills, would keep only the last member of '"
              + oneof
              + "' it wrote. A domain Optional reads a member that is not set as empty, and leaves"
              + " an empty one unwritten.";
      if (c.kind() == Kind.DERIVED) {
        Diagnostics.error(
            processingEnv.getMessager(),
            spec,
            TAG,
            "the derived field '" + c.name() + "' fills " + member + ".",
            why,
            "Remove the derived field '"
                + c.name()
                + "', and fill the member from an Optional domain component instead.");
        continue;
      }
      TypeMirror type = componentNamed(domain, c.name()).asType();
      Diagnostics.error(
          processingEnv.getMessager(),
          spec,
          TAG,
          "domain field '"
              + domain.getSimpleName()
              + "."
              + c.name()
              + "' is "
              + ProcessorUtils.simpleTypeName(type)
              + ", and fills "
              + member
              + ".",
          why,
          "Declare '"
              + c.name()
              + "' as Optional<"
              + ProcessorUtils.simpleTypeName(boxed(type))
              + ">, as every domain component filling a member of '"
              + oneof
              + "' must be; or map the whole oneof to one component named '"
              + oneof
              + "', a sealed interface with a record named after each member.");
    }
    return unbridged.isEmpty();
  }

  /**
   * Refuses an {@code Optional} bridge onto a field of a protobuf-java message that does not track
   * its presence: a proto3 scalar declared without {@code optional}, a repeated field or a map
   * field. Unset, such a field reads its default, an empty collection for the last two, so an empty
   * {@code Optional} that {@code build} leaves unset would read back as present. The fixes are the
   * domain component's own type, whose default or empty collection then stands for nothing; for a
   * scalar, the {@code optional} that makes protoc generate {@code hasX()}; and a leaf over the
   * whole {@code Optional}, which reads the default as empty, for a message whose {@code .proto}
   * file is not the author's to change.
   */
  private void reportPresencelessBridge(
      TypeElement spec,
      TypeElement domain,
      WireShape wire,
      String name,
      String wireName,
      TypeMirror wireType,
      TypeMirror domainType,
      TypeMirror element) {
    boolean collection = ContainerCopy.of(wireType) != null;
    String has = "has" + ProcessorUtils.capitalise(wireName) + "()";
    // The element of an Optional over a primitive field is its boxed type, which pairs with the
    // field only as the primitive.
    TypeMirror declared =
        wireType.getKind().isPrimitive()
                && processingEnv.getTypeUtils().isSameType(boxed(wireType), element)
            ? wireType
            : element;
    Diagnostics.error(
        processingEnv.getMessager(),
        spec,
        TAG,
        "domain field '"
            + domain.getSimpleName()
            + "."
            + name
            + "' is "
            + ProcessorUtils.simpleTypeName(domainType)
            + ", bridged to the field '"
            + wireName
            + "' of the protobuf-java message '"
            + wire.element().getSimpleName()
            + "', which does not track whether it is set.",
        "The bridge needs "
            + has
            + " to tell an unset field from a set one, and protobuf generates none for "
            + (collection
                ? "a repeated or map field, which reads as an empty collection when unset"
                : "a proto3 scalar declared without optional, which reads its default when unset")
            + ", so an empty Optional would read back as present.",
        "Declare '"
            + name
            + "' as "
            + ProcessorUtils.simpleTypeName(declared)
            + ", dropping the Optional, so the field's "
            + (collection
                ? "empty collection encodes nothing"
                : "default encodes nothing; declare the field optional in its .proto file, so"
                    + " protoc generates "
                    + has)
            + "; or give '"
            + name
            + "' a leaf over the whole Optional, a ValidatedPrism<"
            + ProcessorUtils.simpleTypeName(boxed(wireType))
            + ", "
            + ProcessorUtils.simpleTypeName(domainType)
            + "> that reads the "
            + (collection ? "empty collection" : "default")
            + " as empty.");
  }

  /**
   * Refuses an {@code Optional} bridge onto a property written through its own getter — the JAXB
   * collection convention, {@code getX().addAll(...)}, which a getter-only {@code List} property
   * takes. The bridge exists to carry absence across a wire that has no {@code Optional}, and this
   * property cannot hold it: absence is written as {@code null}, which {@code addAll} cannot take,
   * and the getter answers with a freshly created empty list, so the round trip would silently
   * return a present empty value. The two fixes each give the pair an honest encoding: a domain
   * {@code List}, where empty <em>is</em> nothing, or a property that can hold a {@code null},
   * which needs both a setter to write it and a getter that returns it rather than creating a list.
   */
  private void reportGetterOnlyBridge(
      TypeElement spec,
      TypeElement domain,
      String name,
      String wireName,
      TypeMirror domainType,
      TypeMirror element,
      WireShape.WriteSite.CollectionAdd write) {
    Diagnostics.error(
        processingEnv.getMessager(),
        spec,
        TAG,
        "domain field '"
            + domain.getSimpleName()
            + "."
            + name
            + "' is "
            + ProcessorUtils.simpleTypeName(domainType)
            + ", bridged to the getter-only bean property '"
            + wireName
            + "' (not supported yet).",
        "The bridge writes an empty Optional as null, and '"
            + wireName
            + "' is written through its own getter (the JAXB convention, "
            + write.getter()
            + "().addAll(...)), whose list is created on first call, so the property cannot hold a"
            + " null and absence would read back as a present empty list.",
        "Declare '"
            + name
            + "' as "
            + ProcessorUtils.simpleTypeName(element)
            + ", dropping the Optional, so the property's own empty list encodes nothing, or give '"
            + wireName
            + "' a setter and a getter that returns what the setter stored, so absence can be"
            + " written as null and read back.");
  }

  /**
   * Refuses an {@code Optional} bridge onto a Lombok {@code @Singular} collection. The bridge
   * writes an empty {@code Optional} as {@code null}, which the collection setter refuses by
   * default, and the builder builds an empty collection when nothing is added, so absence can be
   * neither written nor read back. The fixes mirror {@link #reportGetterOnlyBridge}'s: a domain
   * collection, where empty is nothing, or a builder setter that stores what it is given. Where the
   * collection setter is declared non-null, as in a {@code @NullMarked} scope, the setter Lombok
   * writes without {@code @Singular} is too, so that fix also asks for {@code @Nullable}.
   */
  private void reportSingularBridge(
      TypeElement spec,
      TypeElement domain,
      String name,
      String wireName,
      TypeMirror domainType,
      TypeMirror element,
      WireShape.WriteSite.SingularCollection write) {
    boolean nonNull =
        NullableAnnotations.nonNullReason(write.method().getParameters().getFirst()).isPresent();
    Diagnostics.error(
        processingEnv.getMessager(),
        spec,
        TAG,
        "domain field '"
            + domain.getSimpleName()
            + "."
            + name
            + "' is "
            + ProcessorUtils.simpleTypeName(domainType)
            + ", bridged to the @Singular bean property '"
            + wireName
            + "' (not supported yet).",
        "The bridge writes an empty Optional as null, and '"
            + wireName
            + "' is written through "
            + BeanPropertyAnalyser.writerSignature(write.method())
            + ", which throws on a null (or skips it, under @Singular(ignoreNullCollections ="
            + " true)), and the builder builds an empty collection when nothing is added, so an"
            + " empty Optional can be neither written nor read back.",
        "Declare '"
            + name
            + "' as "
            + ProcessorUtils.simpleTypeName(element)
            + ", dropping the Optional, so the empty collection encodes nothing, or drop"
            + " @Singular from '"
            + wireName
            + "', so the builder stores the collection it is given, null included"
            + (nonNull
                ? ", and mark the field @Nullable, which Lombok copies to the setter."
                : "."));
  }

  /**
   * A {@code @Flatten} marker: the abstract method named after the domain record component that is
   * spread across the wire's flat components. Asked only after {@link #validateSpecMethods}, which
   * has refused a bodied, parameterised or otherwise-annotated one, so the annotation alone
   * identifies it.
   */
  private static boolean isFlattenMarker(ExecutableElement method) {
    return method.getAnnotation(Flatten.class) != null;
  }

  /**
   * A bare {@code @ReadOnly} marker: the abstract placement, which the Impl owes a stub. The other
   * placement is the leaf of the component the property fills, which is matched as a leaf, as
   * {@link #isRenameMarker}'s two placements are. Asked only after {@link #validateSpecMethods}.
   */
  private boolean isReadOnlyMarker(TypeElement owner, ExecutableElement method) {
    return method.getAnnotation(ReadOnly.class) != null
        && method.getModifiers().contains(Modifier.ABSTRACT)
        && !isAbstractLeaf(owner, method);
  }

  /** Zero-parameter, {@code ValidatedPrism}-returning and bodiless: an element-mapped leaf. */
  private boolean isAbstractLeaf(TypeElement owner, ExecutableElement method) {
    return isAbstractLeaf(processingEnv.getTypeUtils(), owner, method);
  }

  /** {@link #isAbstractLeaf(TypeElement, ExecutableElement)}, for a static caller. */
  private static boolean isAbstractLeaf(Types types, TypeElement owner, ExecutableElement method) {
    return method.getModifiers().contains(Modifier.ABSTRACT)
        && method.getAnnotation(Flatten.class) == null
        && method.getParameters().isEmpty()
        && ProcessorUtils.returnTypeIn(types, (DeclaredType) owner.asType(), method)
            instanceof DeclaredType returnType
        && ((TypeElement) returnType.asElement()).getQualifiedName().contentEquals(VALIDATED_PRISM)
        && returnType.getTypeArguments().size() == 2;
  }

  /**
   * The spec's abstract leaves in {@link #specMembers}' declaration order, which is the parameter
   * order of the {@code of(...)} factory, one per name: unrelated mix-ins agreeing on a leaf
   * declare one fact, placed where its first declaration is. Most disagreements are javac's error
   * (two parameterisations of {@code ValidatedPrism} are never return-type-substitutable), but
   * wildcard-differing declarations may legally coexist, so the member kept is the
   * subtype-narrowest of its group, the same fold {@link #addMarkerStubs} applies and {@link
   * #checkGroupsHaveNarrowestReturns} has guarded. Each becomes a constructor-supplied field of the
   * generated Impl, surfaced through the {@code of(...)} factory.
   */
  private List<ExecutableElement> abstractLeaves(TypeElement spec) {
    return abstractLeaves(processingEnv, spec);
  }

  /** {@link #abstractLeaves(TypeElement)} for a static caller, read through {@code env}. */
  private static List<ExecutableElement> abstractLeaves(
      ProcessingEnvironment env, TypeElement spec) {
    return leafGroups(env, spec).stream()
        .map(group -> narrowestMember(env.getTypeUtils(), spec, group))
        .toList();
  }

  /**
   * The declarations behind each of {@link #abstractLeaves}, grouped by name: the groups in the
   * order of their first declaration, and each group's declarations in declaration order, so its
   * first member is the one that places the leaf.
   */
  private List<List<ExecutableElement>> leafGroups(TypeElement spec) {
    return leafGroups(processingEnv, spec);
  }

  /** {@link #leafGroups(TypeElement)}, for a static caller. */
  private static List<List<ExecutableElement>> leafGroups(
      ProcessingEnvironment env, TypeElement spec) {
    Map<String, List<ExecutableElement>> leaves = new LinkedHashMap<>();
    for (ExecutableElement method : specMembers(env.getElementUtils(), spec)) {
      if (isAbstractLeaf(env.getTypeUtils(), spec, method)) {
        leaves
            .computeIfAbsent(method.getSimpleName().toString(), name -> new ArrayList<>())
            .add(method);
      }
    }
    return List.copyOf(leaves.values());
  }

  /**
   * A member's whole signature as its owner has it, not as its declaring interface wrote it.
   *
   * <p>A member inherited from a generic mix-in is declared in that mix-in's own vocabulary: {@code
   * Emails<T>} carrying {@code ValidatedPrism<String, T>} says {@code T}, and the spec saying
   * {@code extends Emails<EmailAddress>} is what makes it {@code EmailAddress}. Read as declared it
   * is then compared with, and emitted beside, types derived from the spec's instantiation - the
   * two vocabularies agreeing only by name coincidence, which is the whole of this defect family.
   *
   * <p>Total for any member of the owner: {@code owner.asType()} is the prototypical type, never a
   * wildcard instantiation, so a member declared on the spec itself substitutes to itself and a
   * generic spec's own parameters survive as themselves - which is right, because the generated
   * Impl declares them. A <em>raw</em> supertype is the one shape this cannot answer for: one
   * carrying vocabulary is refused before reaching here, and one carrying none arrives with its
   * members erased, which is what the language says they are.
   *
   * @param owner the type the member is read under: the annotated spec, or a mix-in being
   *     classified in its own right; must not be null
   * @param member one of its members, own or inherited; must not be null
   * @return the member's signature - parameters and return type - under {@code owner}'s
   *     instantiation
   */
  private ExecutableType memberSignatureIn(TypeElement owner, ExecutableElement member) {
    return ProcessorUtils.memberOf(
        processingEnv.getTypeUtils(), (DeclaredType) owner.asType(), member);
  }

  /**
   * The return half of {@link #memberSignatureIn}, which is what most readers want: the member's
   * return type as the owner has it.
   *
   * @param owner the type the member is read under; must not be null
   * @param member one of its members, own or inherited; must not be null
   * @return the member's return type under {@code owner}'s instantiation
   */
  private TypeMirror memberTypeIn(TypeElement owner, ExecutableElement member) {
    return memberSignatureIn(owner, member).getReturnType();
  }

  /**
   * An abstract leaf as the generated Impl carries it: its name, its prism type under the spec, and
   * the mix-in it comes from, if any.
   *
   * <p>Resolved once, here, rather than at the emission site: the skeleton builders take these
   * instead of the elements, so there is no {@code getReturnType()} left down there to read as
   * declared by mistake. The prism type stays a model type beside its name, so the builders can ask
   * whether it names a raw type.
   *
   * @param name the leaf's name, which the Impl gives its field, accessor and parameter
   * @param prismType the leaf's prism type under the spec's instantiation
   * @param prismTypeName the prism type as the Impl writes it out, annotated as the leaf's
   *     declaration annotated it, since reading a member under the spec drops what was written on a
   *     type variable's use ({@link ProcessorUtils#typeNameOf(Types, Elements, TypeMirror,
   *     TypeMirror, DeclaredType, String)})
   * @param inheritedFrom the simple name of the mix-in whose declaration places the leaf, or null
   *     when the spec declares it
   */
  private record LeafField(
      String name, TypeMirror prismType, TypeName prismTypeName, String inheritedFrom) {

    /** The leaf as the {@code of(...)} javadoc describes its parameter. */
    String parameterJavadoc() {
      return "the {@code "
          + name
          + "()} leaf"
          + (inheritedFrom == null ? "" : ", inherited from {@code " + inheritedFrom + "}");
    }
  }

  /**
   * The spec's abstract leaves, each with its prism type under the spec's instantiation. A leaf
   * several mix-ins declare takes its type from the narrowest declaration, as {@link
   * #abstractLeaves} keeps it, and is named after the first, which is the one that places it.
   */
  private List<LeafField> leafFields(TypeElement spec) {
    return leafGroups(spec).stream()
        .map(
            group -> {
              ExecutableElement first = group.getFirst();
              ExecutableElement narrowest = narrowestMember(spec, group);
              TypeMirror prismType = memberTypeIn(spec, narrowest);
              return new LeafField(
                  first.getSimpleName().toString(),
                  prismType,
                  ProcessorUtils.typeNameOf(
                      processingEnv.getTypeUtils(),
                      processingEnv.getElementUtils(),
                      prismType,
                      narrowest.getReturnType(),
                      (DeclaredType) spec.asType(),
                      implPackage(spec)),
                  declaredLocally(first, spec)
                      ? null
                      : first.getEnclosingElement().getSimpleName().toString());
            })
        .toList();
  }

  /**
   * Whether the spec declares this member itself rather than inheriting it from a mix-in. The
   * distinction is load-bearing rather than incidental: every rule that refuses vocabulary it
   * cannot use refuses only a local declaration, so one shared vocabulary serves specs the rule
   * does not reach alike, and a member the spec re-declares counts as its own ({@link #specMembers}
   * applies Java's override precedence before this is asked).
   */
  private static boolean declaredLocally(ExecutableElement method, TypeElement spec) {
    return method.getEnclosingElement().equals(spec);
  }

  /** Names a member for diagnostics, noting its declaring mix-in when inherited. */
  private static String inheritedNote(ExecutableElement method, TypeElement spec) {
    return declaredLocally(method, spec)
        ? ""
        : " (inherited from '" + method.getEnclosingElement().getSimpleName() + "')";
  }

  /**
   * Tier gate: a spec names one tier, so it extends {@code MappingSpec} or {@code UpdateSpec}, not
   * both. One spec generates one Impl, and the two tiers emit disjoint members — a full mapping
   * emits {@code build}/{@code parse}/{@code as*}, a sparse update {@code updateFrom} alone — so
   * nothing an Impl could emit satisfies both clauses.
   *
   * <p>Asked of the sparse arm, since that is where a spec declaring both is dispatched. The shape
   * is refused rather than silently sparse because the {@code MappingSpec} clause is then written
   * for nothing; {@link #register} enters such a spec unusable in step, so a parent nesting the
   * pair reports the missing mapping instead of generating a call to a {@code parse} the Impl never
   * emitted.
   *
   * <p>Reaches a spec of this compilation only. A spec in a dependency is never dispatched, so the
   * registry's side of the rule is what answers for it, and the hint its registration carries is
   * the only diagnostic the shape gets from across a module boundary.
   *
   * <p>Only the two direct clauses: a spec reaching either supertype through another interface is
   * already refused by {@link #checkMixins}, which lets no mapping spec be a mix-in.
   */
  private boolean checkOneTier(TypeElement spec, DeclaredType updateSuper) {
    DeclaredType mappingSuper = findMappingSpec(spec);
    if (mappingSuper == null) {
      return true;
    }
    Diagnostics.error(
        processingEnv.getMessager(),
        spec,
        TAG,
        "'"
            + spec.getSimpleName()
            + "' extends both '"
            + ProcessorUtils.simpleTypeName(mappingSuper)
            + "' and '"
            + ProcessorUtils.simpleTypeName(updateSuper)
            + "'.",
        "A spec generates one Impl on one tier, and the tiers emit disjoint members: a full"
            + " MappingSpec emits build/parse/as*, a sparse UpdateSpec emits updateFrom alone, so"
            + " no Impl can answer both clauses.",
        "Keep 'interface "
            + spec.getSimpleName()
            + " extends "
            + ProcessorUtils.simpleTypeName(mappingSuper)
            + "' and declare a second spec extending '"
            + ProcessorUtils.simpleTypeName(updateSuper)
            + "'; shared renames and leaves can live on a plain mix-in interface both extend.");
    return false;
  }

  /**
   * Mix-in gate: a spec may extend shared vocabulary interfaces besides its {@code
   * MappingSpec}/{@code UpdateSpec} supertype — plain interfaces carrying {@code @MapField} renames
   * and leaf/derived {@code default} methods. A mix-in must not itself be (or extend) a mapping
   * spec, and must not be reached through a raw supertype, which erases its members.
   */
  private boolean checkMixins(TypeElement spec) {
    // Every ancestor, not just the direct parents: members are collected with getAllMembers, which
    // walks the whole ancestry, so a gate that reads one level lets a non-generic mix-in carry in
    // a generic one's members and the free variable reaches the diagnostics.
    // The arguments the spec itself writes are checked as its MappingSpec clause is: a member is
    // emitted into the Impl at the argument given here, and a raw or wildcard one leaves a type
    // the Impl cannot name. Only the spec's own clauses: an argument further up belongs to the
    // interface that wrote it, whose own parameters asMemberOf substitutes for.
    // Every clause has resolved by now: a spec naming an unresolved type waits for a later round
    // (see WaitingSpecs), so each superinterface mirror is a declared type here.
    for (TypeMirror parent : spec.getInterfaces()) {
      DeclaredType declared = (DeclaredType) parent;
      TypeElement element = (TypeElement) declared.asElement();
      String name = element.getQualifiedName().toString();
      if (name.equals(MAPPING_SPEC) || name.equals(UPDATE_SPEC)) {
        continue;
      }
      if (!declared.getTypeArguments().stream()
          .allMatch(argument -> supportedArgument(spec, argument))) {
        Diagnostics.error(
            processingEnv.getMessager(),
            spec,
            TAG,
            "mix-in '"
                + element.getSimpleName()
                + "' is used at an unsupported instantiation: '"
                + ProcessorUtils.qualifiedTypeName(declared)
                + "'.",
            "Its members are written into the generated Impl at the arguments given here, and a raw"
                + " or wildcard argument leaves a type the Impl cannot name.",
            "Give '"
                + element.getSimpleName()
                + "' concrete arguments, or the spec's own type parameters.");
        return false;
      }
    }
    for (Inherited inherited : allSuperInterfaces(spec)) {
      DeclaredType parentType = (DeclaredType) inherited.type();
      TypeElement parentElement = (TypeElement) parentType.asElement();
      String parentName = parentElement.getQualifiedName().toString();
      if (parentName.equals(MAPPING_SPEC) || parentName.equals(UPDATE_SPEC)) {
        continue;
      }
      if (extendsMappingFamily(parentElement)) {
        Diagnostics.error(
            processingEnv.getMessager(),
            spec,
            TAG,
            "mix-in '" + parentElement.getSimpleName() + "' is itself a mapping spec.",
            "A mix-in shares vocabulary (renames, leaves, derived fields); a mapping spec"
                + " generates an Impl of its own, and inheriting one spec from another would"
                + " conflate the two.",
            "Move the shared renames and leaves onto a plain interface and extend that instead.");
        return false;
      }
      // A generic mix-in resolves: its members are read under the spec's instantiation, so
      // 'Emails<T>' extended as 'Emails<EmailAddress>' carries ValidatedPrism<String,
      // EmailAddress> in. A raw route is the one thing substitution cannot answer for, and only
      // where the ancestor contributes something to read - a marker extending a raw JDK type
      // carries nothing in, and refusing it would tell the author to fix a type they do not own.
      // Erasure through a raw supertype only reaches members whose own declaring interface is
      // generic: javac substitutes nothing for a non-generic one, so nothing of its is lost, and
      // refusing it would name a clause the author may not own. Asking this also makes the verdict
      // independent of extends-clause order, because a generic ancestor reached both raw and
      // instantiated is rejected by javac itself.
      TypeElement rawLink = inherited.rawLink();
      if (rawLink != null
          && !parentElement.getTypeParameters().isEmpty()
          && carriesVocabulary(parentElement)) {
        TypeElement extender = inherited.rawExtender();
        String where = extender.equals(spec) ? "the spec" : "'" + extender.getSimpleName() + "'";
        Diagnostics.error(
            processingEnv.getMessager(),
            spec,
            TAG,
            rawLink.equals(parentElement)
                ? "mix-in '" + parentElement.getSimpleName() + "' is extended raw by " + where + "."
                : "mix-in '"
                    + parentElement.getSimpleName()
                    + "' is reached through '"
                    + rawLink.getSimpleName()
                    + "', which "
                    + where
                    + " extends raw.",
            "Its members are read under the spec's instantiation, and a raw supertype erases every"
                + " one of them whatever they declare: a 'ValidatedPrism<String, Email>' arrives"
                + " bare, and a 'T' arrives as Object.",
            "Name the type arguments where "
                + where
                + " extends '"
                + rawLink.getSimpleName()
                + "', as 'extends "
                + rawLink.getSimpleName()
                + "<...>'.");
        return false;
      }
    }
    return true;
  }

  /**
   * Every interface {@code spec} inherits, directly or through another, each once.
   *
   * <p>Breadth-first from the direct parents, so a diamond yields the shared ancestor once however
   * many paths reach it. Every ancestor has resolved by the time it is walked: a spec naming an
   * unresolved type waits for a later round, and javac stops before processing when a class file's
   * superinterface is missing from the classpath.
   *
   * @param spec the spec interface to walk
   * @return its transitive super-interfaces (non-null, possibly empty)
   */
  private List<Inherited> allSuperInterfaces(TypeElement spec) {
    List<Inherited> found = new ArrayList<>();
    Deque<Inherited> pending = new ArrayDeque<>();
    spec.getInterfaces()
        .forEach(parent -> pending.addLast(inheritedFrom(spec, parent, null, null)));
    Set<Name> seen = new HashSet<>();
    while (!pending.isEmpty()) {
      Inherited current = pending.removeFirst();
      TypeElement element = (TypeElement) ((DeclaredType) current.type()).asElement();
      // The qualified name, not toString(): two same-named types from different packages are not
      // the same ancestor, and toString()'s form is the implementation's to choose.
      if (!seen.add(element.getQualifiedName())) {
        continue;
      }
      found.add(current);
      element
          .getInterfaces()
          .forEach(
              parent ->
                  pending.addLast(
                      inheritedFrom(element, parent, current.rawLink(), current.rawExtender())));
    }
    return found;
  }

  /**
   * One entry of the ancestry walk, recording who wrote its clause raw.
   *
   * <p>The first raw clause on the route is the one to name: correcting it restores every member
   * below it, and correcting anything further down cannot. The interface that wrote it is carried
   * alongside because that is the file the author has to open, and it is not always the spec.
   *
   * @param writer the interface whose extends clause names {@code parent}; must not be null
   * @param parent the clause as written; must not be null
   * @param routeLink the raw link already on this route, or null
   * @param routeExtender the interface that wrote {@code routeLink} raw, or null
   * @return the entry, carrying whichever raw clause comes first
   */
  private static Inherited inheritedFrom(
      TypeElement writer, TypeMirror parent, TypeElement routeLink, TypeElement routeExtender) {
    if (routeLink != null) {
      return new Inherited(parent, routeLink, routeExtender);
    }
    DeclaredType declared = (DeclaredType) parent;
    return ProcessorUtils.isRaw(declared)
        ? new Inherited(parent, (TypeElement) declared.asElement(), writer)
        : new Inherited(parent, null, null);
  }

  /**
   * An inherited interface, and the raw clause on the way to it, if there was one.
   *
   * <p>Rawness is carried rather than asked at the end because it erases <em>downwards</em>: a spec
   * extending a raw {@code Mid} gets erased members from {@code Emails<T>} above it, even though
   * {@code Mid implements Emails<T>} is written with its argument intact. The link is carried
   * rather than a flag because it is the clause the author has to correct, and it is not
   * necessarily the interface whose members went missing.
   *
   * @param type the inherited interface
   * @param rawLink the generic interface written raw on the way here, or null when none was
   * @param rawExtender the interface whose own clause wrote it raw, or null with {@code rawLink}
   */
  private record Inherited(TypeMirror type, TypeElement rawLink, TypeElement rawExtender) {}

  /**
   * Whether a mix-in contributes anything the spec would read off it.
   *
   * <p>Asked of every ancestor on a raw route, direct parents included, because a raw supertype
   * erases only what is read off it: an ancestor contributing nothing carries nothing in, and
   * refusing it would tell the author to correct a clause on a type they may not own. A plain
   * marker extending a raw JDK interface is accepted for exactly that reason.
   *
   * @param mixin the inherited interface
   * @return true when it declares a default method, a {@code @MapField} rename, an
   *     {@code @OptionalBridge} marker, or an abstract leaf
   */
  private boolean carriesVocabulary(TypeElement mixin) {
    return ElementFilter.methodsIn(mixin.getEnclosedElements()).stream()
        .anyMatch(
            method ->
                method.isDefault()
                    || method.getAnnotation(MapField.class) != null
                    || method.getAnnotation(OptionalBridge.class) != null
                    || isAbstractLeaf(mixin, method));
  }

  /** Whether an interface is, or transitively extends, {@code MappingSpec}/{@code UpdateSpec}. */
  private boolean extendsMappingFamily(TypeElement iface) {
    String name = iface.getQualifiedName().toString();
    if (name.equals(MAPPING_SPEC) || name.equals(UPDATE_SPEC)) {
      return true;
    }
    for (TypeMirror parent : iface.getInterfaces()) {
      if (extendsMappingFamily((TypeElement) ((DeclaredType) parent).asElement())) {
        return true;
      }
    }
    return false;
  }

  /**
   * A one-parameter abstract method over exactly the spec's declared pair, in either direction: the
   * hand-written-mapper reflex ({@code UserDto toDto(User)}), deserving a targeted answer rather
   * than the generic neither-rename-nor-leaf diagnostic.
   */
  private boolean isHandMapperShaped(
      TypeElement spec, ExecutableElement method, TypeMirror domainArg, TypeMirror wireArg) {
    if (method.getParameters().size() != 1) {
      return false;
    }
    Types types = processingEnv.getTypeUtils();
    // Both halves under the spec: the pair it is compared against is instantiated, so a member
    // read as declared would match only where the two vocabularies happen to share a name.
    ExecutableType asMember = memberSignatureIn(spec, method);
    TypeMirror parameter = asMember.getParameterTypes().getFirst();
    TypeMirror returned = asMember.getReturnType();
    return (types.isSameType(parameter, domainArg) && types.isSameType(returned, wireArg))
        || (types.isSameType(parameter, wireArg) && types.isSameType(returned, domainArg));
  }

  /**
   * Zero-parameter {@code default} returning a two-argument {@code ValidatedPrism}: leaf-shaped.
   */
  private boolean isLeafShaped(TypeElement owner, ExecutableElement method) {
    return method.isDefault()
        && method.getParameters().isEmpty()
        && memberTypeIn(owner, method) instanceof DeclaredType returnType
        && ((TypeElement) returnType.asElement()).getQualifiedName().contentEquals(VALIDATED_PRISM)
        && returnType.getTypeArguments().size() == 2;
  }

  /**
   * A locally declared leaf must name a domain component: an unmatched local leaf would silently
   * validate nothing - the typo'd-leaf hazard. Inherited leaves stay inert instead, so a shared
   * mix-in vocabulary may carry leaves for components only some extending specs have; helpers
   * belong in {@code private} or {@code static} methods, which are not leaf-shaped.
   */
  private boolean checkLocalLeavesBind(
      TypeElement spec, TypeElement domain, Set<String> flattenedInner) {
    List<String> components =
        domain.getRecordComponents().stream().map(c -> c.getSimpleName().toString()).toList();
    for (ExecutableElement method : specMembers(spec)) {
      if (!declaredLocally(method, spec) || !isLeafShaped(spec, method)) {
        continue;
      }
      // A key leaf binds by its @MapKey, not by its name, so its name is free; checkMapKeysApply
      // is what holds it to naming a real Map component.
      if (method.getAnnotation(MapKey.class) != null) {
        continue;
      }
      String name = method.getSimpleName().toString();
      // A flattened group's inner components take leaves by their own names, like any other.
      if (components.contains(name) || flattenedInner.contains(name)) {
        continue;
      }
      // The one leaf-shaped name a generated member also carries: the collision sweep owns it
      // and reports the collision, which is the better diagnostic for that mistake.
      if (name.equals("asValidatedPrism")) {
        continue;
      }
      // A flattened group's inner components are as nameable as the domain's own, so they join
      // the suggestion and the listing.
      List<String> nameable =
          Stream.concat(components.stream(), flattenedInner.stream().sorted()).toList();
      Diagnostics.error(
          processingEnv.getMessager(),
          method,
          TAG,
          "leaf '" + name + "' names no component of " + domain.getSimpleName() + ".",
          "A leaf is a zero-parameter 'default' named after the DOMAIN component it parses (or an"
              + " inner component of a flattened one); an unmatched leaf would silently validate"
              + " nothing."
              + didYouMean(name, nameable)
              + " Found on "
              + domain.getSimpleName()
              + ": "
              + nameable
              + ".",
          "Rename the method to the component it parses, or make it 'private' or 'static' if it"
              + " is a helper.");
      return false;
    }
    return true;
  }

  /**
   * Validates every {@code @OptionalBridge} the spec carries, under either placement, before
   * classification consults it.
   *
   * <p>An unmatched <em>local</em> bridge is refused for the typo'd-leaf reason: it would silently
   * leave the component null-is-an-error, which is the whole thing the annotation was written to
   * change. An unmatched <em>inherited</em> one stays inert, so a shared mix-in vocabulary may
   * carry bridges for components only some extending specs have. A bound bridge is checked either
   * way: inheriting one does not make it mean something else.
   *
   * <p>On a bean wire the bridge is automatic, so a locally declared annotation is redundant rather
   * than wrong: a note, not an error, and silence for an inherited one — a mix-in serving a record
   * spec and a bean spec is exactly the shared vocabulary the book recommends.
   */
  private boolean checkBridgesApply(
      TypeElement spec,
      TypeElement domain,
      DeclaredType domainDeclared,
      WireShape wire,
      Map<String, String> renames,
      List<Flattened> flattened) {
    List<String> components =
        Stream.concat(
                domain.getRecordComponents().stream().map(c -> c.getSimpleName().toString()),
                flattened.stream().flatMap(group -> group.inner().stream()))
            .toList();
    for (ExecutableElement method : specMembers(spec)) {
      if (method.getAnnotation(OptionalBridge.class) == null) {
        continue;
      }
      String name = method.getSimpleName().toString();
      boolean local = declaredLocally(method, spec);
      // An inner component of a flattened group bridges exactly as a top-level one: build reads
      // through the group and parse assembles it, so only the lookup knows the difference.
      Owned owned = ownedComponent(domain, domainDeclared, flattened, name);
      if (owned == null) {
        if (!local) {
          continue;
        }
        Diagnostics.error(
            processingEnv.getMessager(),
            method,
            TAG,
            "@OptionalBridge on '" + name + "' names no component of " + domain.getSimpleName(),
            "A bridge is named after the DOMAIN component whose Optional bridges to a nullable"
                + " wire component; an unmatched one would leave that component null-is-an-error,"
                + " which is what the annotation exists to change."
                + didYouMean(name, components)
                + " Found on "
                + domain.getSimpleName()
                + ": "
                + components
                + ".",
            "Rename the method to the component it bridges, or remove the annotation.");
        return false;
      }
      TypeMirror domainType = componentType(owned.ownerDeclared(), owned.component());
      if (containerElement(domainType, "java.util.Optional") == null) {
        boolean raw = isExactly(domainType, "java.util.Optional");
        Diagnostics.error(
            processingEnv.getMessager(),
            method,
            TAG,
            "@OptionalBridge on '"
                + name
                + "'"
                + inheritedNote(method, spec)
                + (raw
                    ? " names a raw Optional component."
                    : " names a component that is not Optional."),
            raw
                ? "The bridge carries the element of the Optional across, and a raw Optional"
                    + " declares no element type for it to carry."
                : "The bridge maps an empty Optional to a null wire component and back; '"
                    + owned.owner().getSimpleName()
                    + "."
                    + name
                    + "' is "
                    + ProcessorUtils.qualifiedTypeName(domainType)
                    + ", which has no absent state to bridge.",
            raw
                ? "Declare the type argument, for example Optional<String>."
                : "Declare the domain component as Optional<"
                    + ProcessorUtils.qualifiedTypeName(domainType)
                    + ">, or remove the annotation.");
        return false;
      }
      // A leaf placement maps the ELEMENT the bridge found, so one declared over the whole
      // Optional is not a bridged leaf at all: it wins as a plain whole-component leaf and leaves
      // the component null-is-an-error, silently defeating the annotation beside it. Both leaf
      // placements are checked - a concrete spec's 'default' body and a generic spec's abstract,
      // of()-supplied declaration - since findLeaf matches either. Both shapes have already
      // established a two-argument ValidatedPrism return, so the declared domain side is the
      // second argument.
      TypeMirror leafDomain =
          isLeafShaped(spec, method) || isAbstractLeaf(spec, method)
              ? ((DeclaredType) memberTypeIn(spec, method)).getTypeArguments().get(1)
              : null;
      if (leafDomain != null && containerElement(leafDomain, "java.util.Optional") != null) {
        Diagnostics.error(
            processingEnv.getMessager(),
            method,
            TAG,
            "@OptionalBridge leaf '"
                + name
                + "'"
                + inheritedNote(method, spec)
                + " is declared over the whole Optional.",
            "A bridged leaf converts the element the bridge found, so it is declared over the"
                + " element types; declared over "
                + ProcessorUtils.qualifiedTypeName(leafDomain)
                + " it is an ordinary whole-component leaf, which parses a null wire value to a"
                + " located 'must not be null' rather than to an empty Optional.",
            // A primitive wire member is named by its wrapper, the one type a leaf can name.
            "Declare the leaf as 'ValidatedPrism<"
                + wire.componentNamed(renames.getOrDefault(name, name))
                    .map(c -> ProcessorUtils.qualifiedTypeName(boxed(c.type())))
                    .orElse("WireComponent")
                + ", "
                + ProcessorUtils.qualifiedTypeName(
                    containerElement(domainType, "java.util.Optional"))
                + ">', or drop the annotation to keep the whole-Optional leaf.");
        return false;
      }
      // The marker's return type is the component's own type, so a spec that drifts from its
      // domain says so here rather than bridging whatever the component has become. A leaf
      // placement declares the ELEMENT mapping instead, and is checked as a leaf.
      TypeMirror declared = memberTypeIn(spec, method);
      if (isBridgeMarker(spec, method)
          && !processingEnv.getTypeUtils().isSameType(declared, domainType)) {
        Diagnostics.error(
            processingEnv.getMessager(),
            method,
            TAG,
            "@OptionalBridge marker '"
                + name
                + "'"
                + inheritedNote(method, spec)
                + " returns "
                + ProcessorUtils.qualifiedTypeName(declared)
                + ", not the component's own type.",
            "A marker restates the domain component it bridges, so the spec fails to compile"
                + " rather than bridging a component that has since changed shape; '"
                + owned.owner().getSimpleName()
                + "."
                + name
                + "' is "
                + ProcessorUtils.qualifiedTypeName(domainType)
                + ".",
            "Declare the marker as '"
                + ProcessorUtils.qualifiedTypeName(domainType)
                + " "
                + name
                + "()'.");
        return false;
      }
      // A projection leaves some domain components unmapped; a bridge on one of those has no wire
      // side to check, and classification reports the shapes that are genuinely wrong.
      WireShape.WireComponent wireComponent =
          wire.componentNamed(renames.getOrDefault(name, name)).orElse(null);
      if (wireComponent == null) {
        continue;
      }
      if (!checkBridgeWireSide(
          spec,
          method,
          name,
          domainType,
          bridgeElement(containerElement(domainType, "java.util.Optional")),
          wire,
          wireComponent,
          local)) {
        return false;
      }
    }
    return true;
  }

  /**
   * Validates every {@code @MapKey}: it must name a {@code Map} component of the domain (or of a
   * flattened group), or an {@code Optional<Map>} one the wire bridges ({@code bridged}), be
   * leaf-shaped over that {@code Map}'s KEY types, and be the only key leaf for it. An inherited
   * annotation naming nothing stays inert, as {@code @OptionalBridge}'s does — a mix-in may carry a
   * key leaf for components a given spec does not have.
   */
  private boolean checkMapKeysApply(
      TypeElement spec,
      TypeElement domain,
      DeclaredType domainDeclared,
      List<Flattened> flattened,
      Predicate<String> bridged) {
    List<String> components =
        Stream.concat(
                domain.getRecordComponents().stream().map(c -> c.getSimpleName().toString()),
                flattened.stream().flatMap(group -> group.inner().stream()))
            .toList();
    Set<String> claimed = new LinkedHashSet<>();
    for (ExecutableElement method : specMembers(spec)) {
      MapKey declared = method.getAnnotation(MapKey.class);
      if (declared == null) {
        continue;
      }
      String name = declared.value();
      boolean local = declaredLocally(method, spec);
      Owned owned = ownedComponent(domain, domainDeclared, flattened, name);
      if (owned == null) {
        if (!local) {
          continue;
        }
        Diagnostics.error(
            processingEnv.getMessager(),
            method,
            TAG,
            "@MapKey(\"" + name + "\") names no component of " + domain.getSimpleName(),
            "A key leaf names the DOMAIN Map component whose keys it converts; an unmatched one"
                + " converts nothing."
                + didYouMeanComponent(name, components)
                + " Found on "
                + domain.getSimpleName()
                + ": "
                + components
                + ".",
            "Point the annotation at the component it converts, or remove it.");
        return false;
      }
      TypeMirror componentType = componentType(owned.ownerDeclared(), owned.component());
      // A bridged Optional's present value lifts as its unbridged pair would, so a key leaf on one
      // converts the keys of the Map the Optional carries.
      TypeMirror optionalElement = containerElement(componentType, "java.util.Optional");
      TypeMirror domainType =
          optionalElement != null && bridged.test(name)
              ? bridgeElement(optionalElement)
              : componentType;
      DeclaredType asMap = asMapType(domainType);
      if (asMap == null || asMap.getTypeArguments().size() != 2) {
        Diagnostics.error(
            processingEnv.getMessager(),
            method,
            TAG,
            "@MapKey(\""
                + name
                + "\")"
                + inheritedNote(method, spec)
                + (asMap == null
                    ? " names a component that is not a Map."
                    : " names a raw Map component."),
            asMap == null
                ? "A key leaf converts the keys of a Map component; '"
                    + owned.owner().getSimpleName()
                    + "."
                    + name
                    + "' is "
                    + ProcessorUtils.qualifiedTypeName(domainType)
                    + ", which has no keys."
                : "A key leaf converts the key type, and a raw Map declares none.",
            asMap == null
                ? "Point the annotation at a Map component, or remove it."
                    + (optionalElement != null && asMapType(bridgeElement(optionalElement)) != null
                        ? " On a MappingSpec whose wire member is a plain nullable Map, a key leaf"
                            + " reaches the Map the Optional carries once it is bridged: declare"
                            + " '@OptionalBridge "
                            + ProcessorUtils.qualifiedTypeName(componentType)
                            + " "
                            + name
                            + "();'."
                        : "")
                : "Declare both type arguments, for example Map<Locale, String>.");
        return false;
      }
      if (!claimed.add(name)) {
        Diagnostics.error(
            processingEnv.getMessager(),
            method,
            TAG,
            "'" + name + "' has more than one @MapKey leaf.",
            "A Map component's keys convert through exactly one leaf; a second would leave the"
                + " choice between them arbitrary.",
            "Keep one @MapKey(\"" + name + "\") method and remove the others.");
        return false;
      }
      // The shape and the KEY types, checked here rather than left to findKeyLeaf: a key leaf
      // that does not convert this component's keys would simply not be found, and the keys
      // would copy by identity - the typo'd-leaf hazard, silent whenever the key types already
      // match. The wire side is unknown at this point (a spec may map several wires through
      // mix-ins), so the DOMAIN key is what is pinned.
      TypeMirror domainKey = asMap.getTypeArguments().getFirst();
      if (!leafShapedOverDomainKey(spec, method, domainKey)) {
        Diagnostics.error(
            processingEnv.getMessager(),
            method,
            TAG,
            "@MapKey(\""
                + name
                + "\")"
                + inheritedNote(method, spec)
                + " does not declare a leaf over that component's key type.",
            "A key leaf is a zero-parameter 'default' method returning exactly"
                + " ValidatedPrism<WireKey, "
                + ProcessorUtils.qualifiedTypeName(domainKey)
                + "> (wire first, domain second); '"
                + method.getSimpleName()
                + "' returns "
                + ProcessorUtils.qualifiedTypeName(memberTypeIn(spec, method))
                + ", so it would convert nothing and the keys would copy unvalidated.",
            "Return ValidatedPrism<WireKey, "
                + ProcessorUtils.qualifiedTypeName(domainKey)
                + "> from '"
                + method.getSimpleName()
                + "', or point the annotation at the component it does convert.");
        return false;
      }
    }
    return true;
  }

  /**
   * Whether a {@code @MapKey} method is leaf-shaped and produces the domain key type. The wire key
   * is deliberately not pinned: one mix-in may carry a key leaf used against several wires, and
   * {@link #findKeyLeaf} matches the full pair at the use site.
   */
  private boolean leafShapedOverDomainKey(
      TypeElement spec, ExecutableElement method, TypeMirror domainKey) {
    boolean leafShaped = method.isDefault() || method.getModifiers().contains(Modifier.ABSTRACT);
    if (!leafShaped
        || !method.getParameters().isEmpty()
        || !(memberTypeIn(spec, method) instanceof DeclaredType returnType)
        || !((TypeElement) returnType.asElement()).getQualifiedName().contentEquals(VALIDATED_PRISM)
        || returnType.getTypeArguments().size() != 2) {
      return false;
    }
    return processingEnv.getTypeUtils().isSameType(returnType.getTypeArguments().get(1), domainKey);
  }

  /**
   * Whether the domain component named {@code name} is read through the Optional bridge on this
   * wire, as {@link #bridges} decides it for its wire member. A component the wire leaves out
   * counts too, since it has no wire side to contradict the vocabulary a spec carries for it, which
   * stays as inert as it would on any other unprojected component.
   */
  private boolean bridgesOnWire(
      TypeElement spec, WireShape wire, Map<String, String> renames, String name) {
    return wire.componentNamed(renames.getOrDefault(name, name))
        .map(member -> bridges(spec, wire, name, member.type()))
        .orElse(true);
  }

  /**
   * Whether the domain component named {@code name} is read through the Optional bridge on a sparse
   * update: its property is a {@code JsonNullable} whose held type bridges, as {@link
   * #bridgesOnWire} decides it for a bean's plain member. Any other PATCH property meets the bridge
   * refusal instead.
   */
  private boolean bridgesThroughHolder(
      TypeElement spec, WireShape wire, Map<String, String> renames, String name) {
    return wire.componentNamed(renames.getOrDefault(name, name))
        .map(WireShape.WireComponent::type)
        .filter(BeanPropertyAnalyser::isJsonNullable)
        .map(MappingProcessor::heldType)
        .filter(held -> bridges(spec, wire, name, held))
        .isPresent();
  }

  /**
   * The type argument of the domain {@code Optional} component a wire member of this type bridges
   * into, or null where the pair takes no bridge: the component is an {@code Optional}, the member
   * bridges ({@link #bridges}), and no leaf covers the whole {@code Optional}, which wins as the
   * more specific declaration. The one rule resolution and a sparse update's {@code JsonNullable}
   * value share.
   */
  private TypeMirror bridgedArgument(
      TypeElement spec,
      WireShape wire,
      String name,
      TypeMirror wireMemberType,
      TypeMirror domainType) {
    TypeMirror argument = containerElement(domainType, "java.util.Optional");
    return argument != null
            && bridges(spec, wire, name, wireMemberType)
            && findLeaf(spec, name, wireMemberType, domainType) == null
        ? argument
        : null;
  }

  /**
   * Whether a domain {@code Optional} component takes the bridge against a wire member of this
   * type: the member is not itself {@code Optional}, and the wire is a bean, which bridges
   * automatically, or the spec declares the bridge. The one rule resolution and the key-leaf check
   * share.
   */
  private boolean bridges(
      TypeElement spec, WireShape wire, String name, TypeMirror wireMemberType) {
    return containerElement(wireMemberType, "java.util.Optional") == null
        && (wire instanceof WireShape.BeanShape || declaresBridge(spec, name));
  }

  /**
   * A record component and the record it belongs to: the domain's own, read under the domain's
   * instantiation, or an inner component of a flattened group, read under the group's.
   */
  private record Owned(
      TypeElement owner, DeclaredType ownerDeclared, RecordComponentElement component) {}

  private static Owned ownedComponent(
      TypeElement domain, DeclaredType domainDeclared, List<Flattened> flattened, String name) {
    RecordComponentElement own = componentNamed(domain, name);
    if (own != null) {
      return new Owned(domain, domainDeclared, own);
    }
    for (Flattened group : flattened) {
      RecordComponentElement inner = componentNamed(group.record(), name);
      if (inner != null) {
        return new Owned(group.record(), group.type(), inner);
      }
    }
    return null;
  }

  private static RecordComponentElement componentNamed(TypeElement record, String name) {
    return record.getRecordComponents().stream()
        .filter(c -> c.getSimpleName().contentEquals(name))
        .findFirst()
        .orElse(null);
  }

  private static List<String> componentNames(TypeElement record) {
    return record.getRecordComponents().stream().map(c -> c.getSimpleName().toString()).toList();
  }

  /**
   * The wire half of {@link #checkBridgesApply}: the component the bridge writes must be able to
   * hold the {@code null} that encodes absence. A component that cannot is an error; one that needs
   * no bridge at all is merely redundant, and says so as a note. A primitive is refused here, where
   * the marker is declared; a reference member declared non-null is refused when the bridge is
   * resolved ({@link #reportNonNullBridge}), since a bean's is a setter parameter and a bean needs
   * no marker. {@code component} is the domain's Optional as declared, and {@code element} what it
   * carries.
   */
  private boolean checkBridgeWireSide(
      TypeElement spec,
      ExecutableElement method,
      String name,
      TypeMirror component,
      TypeMirror element,
      WireShape wire,
      WireShape.WireComponent wireComponent,
      boolean local) {
    // A message field is left to the bridge itself, which reads one that tracks its presence as
    // null when unset, and refuses one that does not for the reason that applies to it.
    if (wireComponent.type().getKind().isPrimitive() && wireComponent.field().isEmpty()) {
      // Removing the annotation is no way out: the domain Optional still has nothing to map to,
      // and a bean wire bridges without the annotation anyway. On a bean the wrapper leaves a
      // marker declared here redundant, so the fix drops it with the primitive.
      Diagnostics.error(
          processingEnv.getMessager(),
          method,
          TAG,
          "@OptionalBridge on '"
              + name
              + "'"
              + inheritedNote(method, spec)
              + " bridges to the primitive "
              + wireMemberTerm(wire)
              + " '"
              + wireComponent.name()
              + "'.",
          "The bridge encodes an empty Optional as null, and the "
              + wireMemberTerm(wire)
              + " is declared "
              + ProcessorUtils.qualifiedTypeName(wireComponent.type())
              + ", which can never be null.",
          primitiveBridgeFix(
                  spec,
                  wire,
                  name,
                  wireComponent.name(),
                  wireComponent.type(),
                  element,
                  leafSite(
                      LeafSite.bridged(true, wire), spec, name, wireComponent.name(), component),
                  local && wire instanceof WireShape.BeanShape)
              + ".");
      return false;
    }
    // The two shapes that need no bridge are redundant rather than wrong: the mapping is generated
    // exactly as it would be without the annotation. A locally declared one is worth saying so
    // about; an inherited one is not, because a shared mix-in legitimately carries a bridge for
    // components whose wire side differs from spec to spec - which is what a wire being a bean, or
    // declaring its own Optional, is.
    if (!local) {
      return true;
    }
    if (containerElement(wireComponent.type(), "java.util.Optional") != null) {
      Diagnostics.note(
          processingEnv.getMessager(),
          method,
          TAG,
          "@OptionalBridge on '"
              + name
              + "' is redundant: '"
              + wireComponent.name()
              + "' is already Optional.",
          "The bridge gives a plain nullable member an absent state; this one declares its own,"
              + " and maps by identity or through its element leaf either way.",
          "Remove the annotation. If a spec whose wire component is a plain nullable one needs it"
              + " too, declare the annotated method on a mix-in both specs extend; an inherited one"
              + " draws no note.");
      return true;
    }
    if (wire instanceof WireShape.BeanShape) {
      Diagnostics.note(
          processingEnv.getMessager(),
          method,
          TAG,
          "@OptionalBridge on '" + name + "' is redundant on a bean wire.",
          "A bean wire bridges a domain Optional to its nullable property automatically, because"
              + " bean conventions leave Optional off property types; the annotation opts a RECORD"
              + " wire into the same correspondence.",
          "Remove the annotation. If a record-wire spec needs it too, declare the annotated"
              + " method on a mix-in both specs extend; an inherited one draws no note.");
    }
    return true;
  }

  /**
   * A sealed dispatch has no components, so locally declared leaves, derived fields and
   * {@code @OptionalBridge} markers have nothing to bind to; inherited ones stay inert, so a shared
   * mix-in vocabulary still fits.
   */
  private boolean checkNoSealedVocabulary(TypeElement spec) {
    for (ExecutableElement method : specMembers(spec)) {
      if (!declaredLocally(method, spec)) {
        continue;
      }
      boolean leaf = isLeafShaped(spec, method);
      boolean bridge = method.getAnnotation(OptionalBridge.class) != null;
      // A key leaf is checked by its annotation, not its shape: a malformed one would otherwise
      // slip past every test here and sit inert on a spec that has no components to key.
      boolean key = method.getAnnotation(MapKey.class) != null;
      boolean unmapped = method.getAnnotation(Unmapped.class) != null;
      boolean readOnly = method.getAnnotation(ReadOnly.class) != null;
      if (!leaf
          && !bridge
          && !key
          && !unmapped
          && !readOnly
          && !isDerivedCandidate(processingEnv.getTypeUtils(), spec, method)) {
        continue;
      }
      Diagnostics.error(
          processingEnv.getMessager(),
          method,
          TAG,
          (key
                  ? "@MapKey on '"
                  : bridge
                      ? "@OptionalBridge on '"
                      : unmapped
                          ? "@Unmapped on '"
                          : readOnly ? "@ReadOnly on '" : leaf ? "leaf '" : "derived field '")
              + method.getSimpleName()
              + "' has no meaning on a sealed mapping.",
          "Leaves, derived fields, bridges, key leaves, unmapped accessors and read-only"
              + " properties bind to the components and accessors of one pair; a sealed mapping"
              + " dispatches over its permitted subtypes and has neither.",
          "Move the method onto the subtype pair's own spec.");
      return false;
    }
    return true;
  }

  /**
   * A hint naming what a spec member named after nothing meant, when one is close enough to help:
   * the same name spelt as another accessor would spell it, or a near miss.
   */
  private static String didYouMean(String name, List<String> candidates) {
    return didYouMean(name, candidates, "()");
  }

  /**
   * Offers a component's bare name for an annotation value, where {@link #didYouMean(String, List)}
   * offers a method call such as {@code name()}.
   */
  private static String didYouMeanComponent(String name, List<String> candidates) {
    return didYouMean(name, candidates, "");
  }

  private static String didYouMean(String name, List<String> candidates, String suffix) {
    return NamingConvention.ACCESSOR
        .nearest(name, candidates)
        .map(best -> " Did you mean '" + best + suffix + "'?")
        .orElse("");
  }

  /**
   * A spec's abstract methods must be zero-parameter {@code @MapField} renames or
   * {@code @OptionalBridge} markers, or, on a generic pair, element-mapped leaves; anything else
   * would leave the generated Impl with an unimplemented member. Each surviving member must also be
   * one the Impl can hold: no type parameters of its own (a field and a stub have nowhere to
   * declare them), a type reachable from the spec's package (the Impl writes it out in full), and,
   * for a same-named group, a subtype-narrowest return for the one member the Impl emits.
   */
  private boolean validateSpecMethods(
      TypeElement spec, boolean sealedPair, TypeMirror domainArg, TypeMirror wireArg) {
    for (ExecutableElement method : specMembers(spec)) {
      MapField mapField = method.getAnnotation(MapField.class);
      OptionalBridge bridge = method.getAnnotation(OptionalBridge.class);
      Flatten flatten = method.getAnnotation(Flatten.class);
      Unmapped unmapped = method.getAnnotation(Unmapped.class);
      ReadOnly readOnly = method.getAnnotation(ReadOnly.class);
      MapKey mapKey = method.getAnnotation(MapKey.class);
      // A key leaf is named freely and keys the component its @MapKey names, while a rename renames
      // the component its method is named after, so on one method the two have to agree.
      if (mapField != null
          && mapKey != null
          && !mapKey.value().contentEquals(method.getSimpleName())) {
        Diagnostics.error(
            processingEnv.getMessager(),
            method,
            TAG,
            "@MapField method '"
                + method.getSimpleName()
                + "'"
                + inheritedNote(method, spec)
                + " is a key leaf for '"
                + mapKey.value()
                + "'.",
            "A key leaf's name is free, and it converts the keys of the component its @MapKey"
                + " names, while a rename renames the component its method is named after; here"
                + " those are two components.",
            "Name the key leaf '"
                + mapKey.value()
                + "()' to rename that component, or move @MapField to a marker or leaf named"
                + " after the component it renames.");
        return false;
      }
      if (!method.getModifiers().contains(Modifier.ABSTRACT)) {
        if (readOnly != null && !isLeafShaped(spec, method)) {
          Diagnostics.error(
              processingEnv.getMessager(),
              method,
              TAG,
              "@ReadOnly method '"
                  + method.getSimpleName()
                  + "'"
                  + inheritedNote(method, spec)
                  + " is neither a marker nor a leaf.",
              "A read-only property is declared on an abstract marker method named after it, or,"
                  + " where the component it fills has that name and converts, on the component's"
                  + " 'default' leaf returning ValidatedPrism<WireComponent, DomainComponent>; a"
                  + " body of any other shape is neither.",
              "Remove the body to make it a marker, or give the method the leaf's return type.");
          return false;
        }
        if (bridge != null && !isLeafShaped(spec, method)) {
          Diagnostics.error(
              processingEnv.getMessager(),
              method,
              TAG,
              "@OptionalBridge method '"
                  + method.getSimpleName()
                  + "'"
                  + inheritedNote(method, spec)
                  + " is neither a marker nor a leaf.",
              "A bridge is declared on an abstract marker method named after the domain component,"
                  + " or on that component's 'default' leaf returning ValidatedPrism<WireComponent,"
                  + " OptionalElement>; a body of any other shape is neither.",
              "Remove the body to make it a marker, or give the method the leaf's return type.");
          return false;
        }
        // A component renamed and converted carries the rename on its own leaf, the placement
        // @OptionalBridge has too: the leaf is the one method named after the component.
        if (mapField != null && !isLeafShaped(spec, method)) {
          Diagnostics.error(
              processingEnv.getMessager(),
              method,
              TAG,
              "@MapField method '"
                  + method.getSimpleName()
                  + "'"
                  + inheritedNote(method, spec)
                  + " is neither a marker nor a leaf.",
              "A rename is declared on an abstract marker named after the domain component, or,"
                  + " where the component also converts, on its zero-parameter 'default' leaf"
                  + " returning ValidatedPrism<WireComponent, DomainComponent>; a body of any other"
                  + " shape is neither.",
              renameShapeFix(spec, method));
          return false;
        }
        if (unmapped != null) {
          Diagnostics.error(
              processingEnv.getMessager(),
              method,
              TAG,
              "@Unmapped method '"
                  + method.getSimpleName()
                  + "'"
                  + inheritedNote(method, spec)
                  + " must be abstract.",
              "An unmapped accessor is declared on a marker method the generated Impl stubs out; a"
                  + " method with a body (default, static or private) would double as callable"
                  + " code.",
              "Remove the body, or remove the @Unmapped annotation.");
          return false;
        }
        if (flatten != null) {
          Diagnostics.error(
              processingEnv.getMessager(),
              method,
              TAG,
              "@Flatten method '"
                  + method.getSimpleName()
                  + "'"
                  + inheritedNote(method, spec)
                  + " must be abstract.",
              "A flattened component is declared on a marker method the generated Impl stubs out;"
                  + " a method with a body (default, static or private) would double as callable"
                  + " code.",
              "Remove the body, or remove the @Flatten annotation.");
          return false;
        }
        continue;
      }
      if (!method.getTypeParameters().isEmpty()) {
        Diagnostics.error(
            processingEnv.getMessager(),
            method,
            TAG,
            "abstract method '"
                + method.getSimpleName()
                + "'"
                + inheritedNote(method, spec)
                + " declares type parameters of its own.",
            "The generated Impl carries a leaf as a constructor-supplied field and a rename as a"
                + " stub, and neither has anywhere to declare the method's own type parameters, so"
                + " the generated file would name a variable nothing brings into scope.",
            (mapField != null || bridge != null) && !isAbstractLeaf(spec, method)
                ? "Give '"
                    + method.getSimpleName()
                    + "' a concrete return type; a marker method declares a correspondence and the"
                    + " generated stub only has to name one."
                : "Declare the element types among the type parameters of '"
                    + method.getEnclosingElement().getSimpleName()
                    + "', where the spec can thread them, or give the method a body.");
        return false;
      }
      // A marker returning ValidatedPrism reads as an abstract leaf, which the leaf rule answers.
      if (mapField == null
          && (unmapped != null || readOnly != null)
          && !isAbstractLeaf(spec, method)) {
        String marker = unmapped != null ? "@Unmapped" : "@ReadOnly";
        if (!method.getParameters().isEmpty()) {
          Diagnostics.error(
              processingEnv.getMessager(),
              method,
              TAG,
              marker
                  + " method '"
                  + method.getSimpleName()
                  + "'"
                  + inheritedNote(method, spec)
                  + " must not declare parameters.",
              "The marker is named after the accessor "
                  + (unmapped != null
                      ? "the mapping leaves out"
                      : "the mapping reads and never writes")
                  + "; the generated stub implements it without parameters.",
              "Remove the parameters.");
          return false;
        }
        if (!checkMemberTypeReachable(spec, method, marker + " marker")) {
          return false;
        }
        continue;
      }
      if (mapField == null && flatten != null) {
        if (sealedPair) {
          Diagnostics.error(
              processingEnv.getMessager(),
              method,
              TAG,
              "@Flatten on '"
                  + method.getSimpleName()
                  + "'"
                  + inheritedNote(method, spec)
                  + " has no meaning on a sealed mapping.",
              "A flattened component is a record component spread across the wire; a sealed"
                  + " mapping dispatches over its permitted subtypes and has no components.",
              "Remove the @Flatten method; moving it to a mix-in does not help here, since a"
                  + " sealed mapping refuses an inherited marker too.");
          return false;
        }
        if (bridge != null) {
          Diagnostics.error(
              processingEnv.getMessager(),
              method,
              TAG,
              "@Flatten method '"
                  + method.getSimpleName()
                  + "'"
                  + inheritedNote(method, spec)
                  + " also carries @OptionalBridge.",
              "A flattened component is a record spread across the wire, and a bridged one is an"
                  + " Optional matched to a nullable wire component; one component cannot be both.",
              "Keep one of the two annotations.");
          return false;
        }
        if (!method.getParameters().isEmpty()) {
          Diagnostics.error(
              processingEnv.getMessager(),
              method,
              TAG,
              "@Flatten method '"
                  + method.getSimpleName()
                  + "'"
                  + inheritedNote(method, spec)
                  + " must not declare parameters.",
              "A flatten marker is named after the domain component it spreads; the generated stub"
                  + " implements it without parameters.",
              "Remove the parameters.");
          return false;
        }
        // A leaf-shaped marker would be neither: the leaf accessor is emitted only for a generic
        // spec's abstract leaves, and the stub only for markers, so the Impl would implement
        // nothing for the name.
        if (isExactly(memberTypeIn(spec, method), VALIDATED_PRISM)) {
          Diagnostics.error(
              processingEnv.getMessager(),
              method,
              TAG,
              "@Flatten method '"
                  + method.getSimpleName()
                  + "'"
                  + inheritedNote(method, spec)
                  + " returns a ValidatedPrism.",
              "A flatten marker restates the record type of the component it spreads; a leaf"
                  + " converts one component and is named after it, and one method cannot be"
                  + " both.",
              "Declare the marker as '<ComponentRecord> "
                  + method.getSimpleName()
                  + "()', and put any conversion in a leaf named after the inner component.");
          return false;
        }
        if (!checkMemberTypeReachable(spec, method, "@Flatten marker")) {
          return false;
        }
        continue;
      }
      if (mapField == null) {
        if (bridge != null && !method.getParameters().isEmpty()) {
          Diagnostics.error(
              processingEnv.getMessager(),
              method,
              TAG,
              "@OptionalBridge method '"
                  + method.getSimpleName()
                  + "'"
                  + inheritedNote(method, spec)
                  + " must not declare parameters.",
              "A bridge marker is named after the domain component whose Optional bridges; the"
                  + " generated stub implements it without parameters.",
              "Remove the parameters.");
          return false;
        }
        if (isHandMapperShaped(spec, method, domainArg, wireArg)) {
          Diagnostics.error(
              processingEnv.getMessager(),
              method,
              TAG,
              "abstract method '"
                  + method.getSimpleName()
                  + "'"
                  + inheritedNote(method, spec)
                  + " redeclares the mapping itself.",
              "The spec declares vocabulary (renames, leaves, derived fields); the mapping"
                  + " methods are generated. This signature is what the generated Impl already"
                  + " exposes.",
              "Delete the method and call the generated Impl: 'build(Domain) : Wire' for the"
                  + " outbound direction, 'parse(Wire)' for the accumulating inbound one.");
          return false;
        }
        if (isAbstractLeaf(spec, method)) {
          if (!checkAbstractLeafPlacement(spec, method, sealedPair)) {
            return false;
          }
          continue;
        }
        // A bare @OptionalBridge marker: implementable as a stub, exactly like a rename, so the
        // Impl can hold it and the neither-rename-nor-leaf refusal below does not apply.
        if (bridge != null) {
          if (!checkMemberTypeReachable(spec, method, "@OptionalBridge marker")) {
            return false;
          }
          continue;
        }
        Diagnostics.error(
            processingEnv.getMessager(),
            method,
            TAG,
            "abstract method '"
                + method.getSimpleName()
                + "'"
                + inheritedNote(method, spec)
                + " is neither a rename, a leaf, nor a bridge.",
            "A spec declares zero-parameter @MapField renames, @OptionalBridge markers and"
                + " 'default' leaf methods; the generated Impl cannot implement anything else.",
            "Make it a 'default' method, turn it into a '@MapField(to = ...)' rename, or annotate"
                + " it '@OptionalBridge' if it names an Optional component that bridges to a"
                + " nullable wire one.");
        return false;
      }
      if (flatten != null) {
        Diagnostics.error(
            processingEnv.getMessager(),
            method,
            TAG,
            "@MapField method '"
                + method.getSimpleName()
                + "'"
                + inheritedNote(method, spec)
                + " also carries @Flatten.",
            "A rename points one domain component at one wire component, and a flattened"
                + " component spreads across several; one component cannot be both.",
            "Keep one of the two annotations; rename the group's inner components individually.");
        return false;
      }
      // A rename on a generic spec's abstract leaf renames the component the leaf converts; where
      // it sits is the leaf's question, so the leaf's rule answers it.
      if (isAbstractLeaf(spec, method)) {
        if (!checkAbstractLeafPlacement(spec, method, sealedPair)) {
          return false;
        }
        continue;
      }
      if (sealedPair) {
        // A dispatch has no components, so an inherited rename binds to nothing here and stays
        // inert, as an inherited leaf or bridge on the same spec already does: a sealed spec and
        // the subtype specs it dispatches to routinely share one vocabulary, and the marker it
        // still owes is emitted as a stub. Only a rename this spec wrote itself is refused.
        if (!declaredLocally(method, spec)) {
          continue;
        }
        Diagnostics.error(
            processingEnv.getMessager(),
            method,
            TAG,
            "@MapField has no meaning on a sealed mapping.",
            "Renames apply to record components; a sealed mapping dispatches over its permitted"
                + " subtypes and has no components.",
            "Remove the @MapField method.");
        return false;
      }
      if (!method.getParameters().isEmpty()) {
        Diagnostics.error(
            processingEnv.getMessager(),
            method,
            TAG,
            "@MapField method '" + method.getSimpleName() + "' must not declare parameters.",
            "A rename is a marker method named after the domain component; the generated stub"
                + " implements it without parameters.",
            "Remove the parameters.");
        return false;
      }
      if (!checkMemberTypeReachable(spec, method, "@MapField method")) {
        return false;
      }
    }
    return checkGroupsHaveNarrowestReturns(spec);
  }

  /**
   * An abstract leaf is supplied through the generated {@code of(...)} factory, which only a
   * generic spec over a record pair has, so it is refused anywhere else; the one rule holds whether
   * or not the leaf also carries a rename. One that does may have been meant as a rename marker, so
   * its fix says how a marker is written.
   */
  private boolean checkAbstractLeafPlacement(
      TypeElement spec, ExecutableElement method, boolean sealedPair) {
    if (!sealedPair && !spec.getTypeParameters().isEmpty()) {
      return checkMemberTypeReachable(spec, method, "abstract leaf");
    }
    String leaf = "abstract leaf '" + method.getSimpleName() + "'" + inheritedNote(method, spec);
    if (sealedPair) {
      Diagnostics.error(
          processingEnv.getMessager(),
          method,
          TAG,
          leaf + " has no meaning on a sealed mapping.",
          "A leaf converts a component of one pair; a sealed mapping dispatches over its permitted"
              + " subtypes and has no components.",
          "Move the method onto the subtype pair's own spec.");
      return false;
    }
    boolean renames = method.getAnnotation(MapField.class) != null;
    boolean unmapped = !renames && method.getAnnotation(Unmapped.class) != null;
    Diagnostics.error(
        processingEnv.getMessager(),
        method,
        TAG,
        leaf + " needs a generic spec.",
        "A concrete pair's leaf carries its own parser as a 'default' body; only a generic spec"
            + " defers the element mapping to the generated 'of(...)' factory."
            + (renames
                ? " A @MapField method returning ValidatedPrism is the component's leaf, not a"
                    + " rename marker."
                : unmapped
                    ? " An @Unmapped method returning ValidatedPrism reads as a leaf, not a"
                        + " marker."
                    : ""),
        "Give the method a body ('default'), or make the spec generic in the element types"
            + (renames
                ? "; if it only renames, give it a return type other than ValidatedPrism, such as"
                    + " the component's own."
                : unmapped
                    ? "; to leave the accessor out, give it a return type other than"
                        + " ValidatedPrism, such as the accessor's own."
                    : "."));
    return false;
  }

  /**
   * The fix for a {@code @MapField} method whose body makes it no leaf, by the shape it has: a
   * derived field, which fills the wire component it is named after and needs no rename; a static
   * or private helper, which only {@code default} makes a leaf; one taking the raw value as a
   * parameter, as a hand-written conversion would; or one returning anything else.
   */
  private String renameShapeFix(TypeElement spec, ExecutableElement method) {
    String prism = "ValidatedPrism<WireComponent, DomainComponent>";
    if (isExactly(memberTypeIn(spec, method), GETTER)) {
      return "A derived field fills the wire component it is named after and needs no rename:"
          + " remove @MapField, and name the method after that component.";
    }
    if (!method.isDefault()) {
      return "Make it a 'default' method returning "
          + prism
          + " to convert the component, or remove the body and the modifier to leave a rename"
          + " marker.";
    }
    return (method.getParameters().isEmpty() ? "Return " : "Remove the parameters and return ")
        + prism
        + " to make it the component's leaf, or remove the body to leave a rename marker.";
  }

  /**
   * Unrelated mix-ins may declare a same-named rename or leaf with covariantly differing returns
   * (override-equivalent abstracts may coexist, JLS 9.4.1.3), and the Impl emits one member for the
   * group, which must be return-type-substitutable for every declaration (JLS 8.4.8.3). For the
   * non-generic, identically-signatured members that survive validation, substitutability is
   * subtyping, with one exception the language admits through unchecked conversion: a raw return
   * beside incomparable parameterised ones has no subtype-narrowest, and is refused here rather
   * than emitting a member javac rejects inside the generated file. A group holding an abstract
   * leaf is implemented by the leaf's accessor, typed as the leaf, so its narrowest member has to
   * be a leaf, not a marker asking for more.
   */
  private boolean checkGroupsHaveNarrowestReturns(TypeElement spec) {
    Map<String, List<ExecutableElement>> groups = new LinkedHashMap<>();
    for (ExecutableElement method : specMembers(spec)) {
      if (isRenameMarker(spec, method)
          || method.getAnnotation(Unmapped.class) != null
          || isReadOnlyMarker(spec, method)
          || isBridgeMarker(spec, method)
          || isFlattenMarker(method)
          || isAbstractLeaf(spec, method)) {
        groups
            .computeIfAbsent(method.getSimpleName().toString(), name -> new ArrayList<>())
            .add(method);
      }
    }
    Types types = processingEnv.getTypeUtils();
    for (Map.Entry<String, List<ExecutableElement>> group : groups.entrySet()) {
      ExecutableElement narrowestMember = narrowestMember(spec, group.getValue());
      TypeMirror narrowest = memberTypeIn(spec, narrowestMember);
      for (ExecutableElement method : group.getValue()) {
        if (!types.isSubtype(narrowest, memberTypeIn(spec, method))) {
          Diagnostics.error(
              processingEnv.getMessager(),
              spec,
              TAG,
              "same-named members '"
                  + group.getKey()
                  + "' declare returns none of which satisfies the rest ("
                  + describeGroup(spec, group.getValue())
                  + ").",
              "The generated Impl emits one member for the group, and its return type has to be a"
                  + " subtype of every declaration.",
              "Align the returns, or give the methods different names.");
          return false;
        }
      }
      if (group.getValue().stream().anyMatch(method -> isAbstractLeaf(spec, method))
          && !isAbstractLeaf(spec, narrowestMember)) {
        Diagnostics.error(
            processingEnv.getMessager(),
            spec,
            TAG,
            "same-named members '"
                + group.getKey()
                + "' pair an abstract leaf with a marker whose return is narrower ("
                + describeGroup(spec, group.getValue())
                + ").",
            "The generated Impl implements an abstract leaf with the prism its of(...) factory is"
                + " given, typed as the leaf, so a marker of the same name cannot ask for a"
                + " narrower type.",
            "Declare the marker's return as the leaf's, or give the methods different names.");
        return false;
      }
    }
    return true;
  }

  /** The group's declarations for a diagnostic, sorted by interface name for a stable message. */
  private String describeGroup(TypeElement spec, List<ExecutableElement> group) {
    return group.stream()
        .map(
            method ->
                "'"
                    + ProcessorUtils.simpleTypeName(memberTypeIn(spec, method))
                    + "' from '"
                    + method.getEnclosingElement().getSimpleName()
                    + "'")
        .sorted()
        .collect(Collectors.joining(", "));
  }

  /**
   * The member of a same-named group whose return under the spec is a subtype of every other's: a
   * running minimum over the subtype order, whose result {@link #checkGroupsHaveNarrowestReturns}
   * has verified exists before anything emits.
   */
  private ExecutableElement narrowestMember(TypeElement spec, List<ExecutableElement> group) {
    return narrowestMember(processingEnv.getTypeUtils(), spec, group);
  }

  /** {@link #narrowestMember(TypeElement, List)}, for a static caller. */
  private static ExecutableElement narrowestMember(
      Types types, TypeElement spec, List<ExecutableElement> group) {
    DeclaredType owner = (DeclaredType) spec.asType();
    ExecutableElement narrowest = null;
    for (ExecutableElement method : group) {
      if (narrowest == null
          || types.isSubtype(
              ProcessorUtils.returnTypeIn(types, owner, method),
              ProcessorUtils.returnTypeIn(types, owner, narrowest))) {
        narrowest = method;
      }
    }
    return narrowest;
  }

  /**
   * A rename, leaf or marker the Impl stubs or stores names its type in full, so the type is one
   * more crossing ({@link Reachability#check}). Two routes get one past the spec's own compile: a
   * mix-in in another package hands over a package-private type the spec never names itself, and a
   * nested spec's member names a private type of its enclosing class.
   */
  private boolean checkMemberTypeReachable(
      TypeElement spec, ExecutableElement method, String kind) {
    return Reachability.check(
        processingEnv,
        TAG,
        method,
        implTarget(spec),
        Stream.of(
            Crossing.member(
                kind + " '" + method.getSimpleName() + "'" + inheritedNote(method, spec),
                memberTypeIn(spec, method))));
  }

  /**
   * Where a mapping's Impl is declared, as a refusal of a type it cannot name describes it: a
   * top-level class in the spec's package, which a spec in the hidden type's package reaches.
   * Shared with {@link MergeProcessor}, whose Impl is declared the same way.
   */
  static Reachability.Target implTarget(TypeElement spec) {
    return new Reachability.Target(
        implPackage(spec),
        "The generated Impl is a top-level class in the spec's package, where it names every type"
            + " the mapping crosses, so each has to be visible from there.",
        home -> Optional.of("declare the spec in '" + home + "'"));
  }

  /**
   * The types every mapping's Impl names before any component: the spec it implements, the bounds
   * of the type parameters it redeclares, and the domain and wire in its signatures.
   */
  private static Stream<Crossing> specCrossings(
      TypeElement spec, TypeMirror domain, TypeMirror wire) {
    return Stream.of(
            Stream.of(Crossing.over("spec '" + spec.getSimpleName() + "'", spec.asType())),
            Reachability.bounds(spec),
            Stream.of(
                Crossing.over(
                    "domain type '" + ProcessorUtils.simpleTypeName(domain) + "'", domain),
                Crossing.over("wire type '" + ProcessorUtils.simpleTypeName(wire) + "'", wire)))
        .flatMap(Function.identity());
  }

  /**
   * The builder a bean wire is written through, which the Impl calls from its own package. Only a
   * dense mapping builds its wire; a sparse update reads its bean and never builds one.
   */
  private static Stream<Crossing> builderCrossing(WireShape wire) {
    return wire instanceof WireShape.BeanShape bean
            && bean.strategy().orElse(null)
                instanceof WireShape.ConstructionStrategy.Builder builder
        ? Stream.of(
            Crossing.over(
                "builder '"
                    + ProcessorUtils.simpleTypeName(builder.builderType())
                    + "' of '"
                    + bean.element().getSimpleName()
                    + "'",
                builder.builderType()))
        : Stream.empty();
  }

  /**
   * Whether a dense mapping's Impl can name every component it maps, as {@link Reachability#check}
   * asks: both sides of each pair, and, on a tier whose reads are guarded ({@code scanned}), the
   * element types its null scans infer. Only the mapped ones: a domain component the wire does not
   * carry (one a projection drops) is carried over from the domain, never named, so its type may be
   * one the spec's package cannot see.
   */
  private boolean mapsReachably(
      TypeElement spec,
      DeclaredType domain,
      WireShape wire,
      List<Correspondence> mapped,
      boolean scanned) {
    TypeElement domainRecord = (TypeElement) domain.asElement();
    return Reachability.check(
        processingEnv,
        TAG,
        spec,
        implTarget(spec),
        mapped.stream()
            .flatMap(
                c -> {
                  if (c.kind() == Kind.DERIVED) {
                    return Stream.of(wireCrossing(wire, c.wireName()));
                  }
                  // A flattened member is read under the group's instantiation, as the domain
                  // declares the group component.
                  DeclaredType owner =
                      c.group() == null
                          ? domain
                          : (DeclaredType)
                              componentType(domain, componentNamed(domainRecord, c.group().name()));
                  Crossing domainSide = domainCrossing(owner, c.name());
                  // A oneof's arm names its variant, to build it and to write from it.
                  Stream<Crossing> named =
                      c.kind() == Kind.ONEOF
                          ? Stream.of(
                              domainSide,
                              wireCrossing(wire, c.wireName()),
                              Reachability.declared(c.arm().variant()))
                          : Stream.of(domainSide, wireCrossing(wire, c.wireName()));
                  return Stream.concat(
                      named,
                      scanned ? inferredCrossings(domainSide, c.valueScan()) : Stream.empty());
                }));
  }

  /** The domain component {@code name} of {@code owner}'s record, read as {@code owner} has it. */
  private Crossing domainCrossing(DeclaredType owner, String name) {
    TypeElement record = (TypeElement) owner.asElement();
    RecordComponentElement component =
        Objects.requireNonNull(componentNamed(record, name), "a mapped component of the record");
    return Crossing.member(
        "record component '" + name + "' of '" + record.getSimpleName() + "'",
        componentType(owner, component));
  }

  /** The wire member {@code wireName}, a record component or a bean property. */
  private static Crossing wireCrossing(WireShape wire, String wireName) {
    return Crossing.member(
        wireMemberTerm(wire) + " '" + wireName + "' of '" + wire.element().getSimpleName() + "'",
        wire.componentNamed(wireName).orElseThrow().type());
  }

  /**
   * The element types the lambdas of a pair's null scan infer, reported against the pair's {@code
   * side}. The scan follows a container's own declaration, so it can name a type the component's
   * type never shows ({@code class Grid extends ArrayList<List<Sku>>}); a copy only follows the
   * component's type, which its own crossing covers. Asked only where the reads are guarded, since
   * nothing else runs the scan.
   */
  static Stream<Crossing> inferredCrossings(Crossing side, NullScan scan) {
    return Stream.ofNullable(scan)
        .flatMap(NullScan::inferred)
        .map(type -> Crossing.member(side.subject(), type));
  }

  /**
   * Every domain component, and every member of each flattened group under its instantiation: the
   * components a tier that parses builds the domain from.
   */
  private Stream<Crossing> wholeDomainCrossings(DeclaredType domain, List<Flattened> flattened) {
    return Stream.concat(Stream.of(domain), flattened.stream().map(Flattened::type))
        .flatMap(
            owner ->
                ((TypeElement) owner.asElement())
                    .getRecordComponents().stream()
                        .map(
                            component ->
                                domainCrossing(owner, component.getSimpleName().toString())));
  }

  /**
   * The mappings that take no type parameters, as a refusal names them, and whether the author can
   * map a generic type record to record instead: a sparse update maps onto a bean only.
   */
  private enum NonGenericMapping {
    SEALED("a sealed mapping", true),
    BEAN_WIRE("a bean-wire mapping", true),
    SPARSE("a sparse UpdateSpec", false);

    private final String term;
    private final boolean recordAlternative;

    NonGenericMapping(String term, boolean recordAlternative) {
      this.term = term;
      this.recordAlternative = recordAlternative;
    }
  }

  /** Generic specs or mapped types would leave the Impl naming undeclared type variables. */
  private boolean checkNotGeneric(
      TypeElement spec, TypeElement domain, TypeElement wire, NonGenericMapping mapping) {
    TypeElement offender =
        !spec.getTypeParameters().isEmpty()
            ? spec
            : !domain.getTypeParameters().isEmpty()
                ? domain
                : !wire.getTypeParameters().isEmpty() ? wire : null;
    if (offender == null) {
      return true;
    }
    Diagnostics.error(
        processingEnv.getMessager(),
        spec,
        TAG,
        "'"
            + offender.getSimpleName()
            + "' is generic, which "
            + mapping.term
            + " does not support yet.",
        "The generated Impl names the spec and reads the mapped types' members as declared, so"
            + " a type parameter would reach it as an undeclared type variable, even under a"
            + " concrete instantiation.",
        "Declare the spec and the types it maps without type parameters"
            + (mapping.recordAlternative
                ? "; a record-to-record mapping may use generic types, either concretely"
                    + " instantiated or threaded through the spec's type parameters."
                : "."));
    return false;
  }

  /**
   * Record pairs may use generic records two ways: concretely instantiated ({@code
   * MappingSpec<Page<User>, PageDto<UserDto>>}) or threaded through the spec's own type parameters
   * ({@code PageMapping<T> extends MappingSpec<Page<T>, PageDto<T>>}); the two compose recursively
   * per argument. Raw uses, wildcards and foreign type variables stay diagnosed (the
   * foreign-variable check is defensive — a direct extends clause can only name the spec's own
   * variables).
   */
  private boolean checkGenericsSupported(
      TypeElement spec,
      TypeElement domain,
      DeclaredType domainDeclared,
      TypeElement wire,
      DeclaredType wireDeclared) {
    return supportedUse(spec, domain, domainDeclared, "domain")
        && supportedUse(spec, wire, wireDeclared, "wire");
  }

  /**
   * A record use is supported when every type argument is either a concrete type or one of the
   * spec's own type parameters (identity-threaded generics): {@code PageMapping<T> extends
   * MappingSpec<Page<T>, PageDto<T>>} threads {@code T} through {@code build}/{@code parse} and the
   * emitted optics. Raw uses and wildcards stay diagnosed; an argument mixing a spec variable
   * inside a concrete shape ({@code Page<List<T>>}) is threaded fine because the check is recursive
   * on both sides.
   */
  private boolean supportedUse(
      TypeElement spec, TypeElement record, DeclaredType used, String side) {
    if (record.getTypeParameters().isEmpty()) {
      return true;
    }
    if (used.getTypeArguments().size() != record.getTypeParameters().size()) {
      Diagnostics.error(
          processingEnv.getMessager(),
          spec,
          TAG,
          "'" + record.getSimpleName() + "' is used raw.",
          "A generic record maps only through named type arguments; a raw use leaves every"
              + " parameterised component unresolvable.",
          "Declare the type arguments: '" + record.getSimpleName() + "<...>'.");
      return false;
    }
    for (TypeMirror argument : used.getTypeArguments()) {
      if (!supportedArgument(spec, argument)) {
        Diagnostics.error(
            processingEnv.getMessager(),
            spec,
            TAG,
            "'" + ProcessorUtils.qualifiedTypeName(used) + "' is not a supported instantiation.",
            "A type argument must be a concrete type or one of the spec's own type parameters;"
                + " wildcards and raw nested uses leave component types unresolvable.",
            "Use concrete arguments on the "
                + side
                + " (e.g. '"
                + record.getSimpleName()
                + "<User>'), or thread the spec's own type parameters (e.g. 'interface"
                + " PageMapping<T> extends MappingSpec<Page<T>, PageDto<T>>').");
        return false;
      }
    }
    return true;
  }

  /**
   * A spec's own type variable threads through; anything else must be concrete. The two compose
   * recursively, so {@code Page<List<T>>} is a supported threaded use.
   */
  private static boolean supportedArgument(TypeElement spec, TypeMirror argument) {
    // An unresolved argument steps aside rather than reading as unsupported. Only a class file can
    // still carry one here, naming a type missing from the classpath: a spec naming one from source
    // waits for a later round. ErrorType extends DeclaredType, so this check runs before the
    // pattern switch.
    if (argument.getKind() == TypeKind.ERROR) {
      return true;
    }
    if (argument instanceof TypeVariable variable) {
      return spec.getTypeParameters().contains(variable.asElement());
    }
    return switch (argument) {
      case javax.lang.model.type.ArrayType array ->
          supportedArgument(spec, array.getComponentType());
      case DeclaredType declared ->
          ((TypeElement) declared.asElement()).getTypeParameters().size()
                  == declared.getTypeArguments().size()
              && declared.getTypeArguments().stream().allMatch(a -> supportedArgument(spec, a));
      default -> argument.getKind().isPrimitive();
    };
  }

  /**
   * A component's type as seen under the spec's instantiation of its record, on either side of the
   * spec or a merge's. The substitution runs only for generic records, so concrete pairs stay on
   * the exact pre-instantiation path (and never rely on {@code asMemberOf} accepting record
   * components).
   *
   * <p>Reading the declaration's parameters rather than the site's arguments is what makes that
   * true, and it is safe only because a raw record never gets here: {@code @GenerateMapping}
   * refuses one at the declaration, and a merge's records are never generic. See {@link
   * ProcessorUtils#memberOf} for why this reader and the two in {@code SpecInterfaceAnalyser}
   * answer a raw site differently on purpose.
   */
  private TypeMirror componentType(DeclaredType owner, RecordComponentElement component) {
    return componentType(processingEnv.getTypeUtils(), owner, component);
  }

  /** {@link #componentType(DeclaredType, RecordComponentElement)}, for a static caller. */
  private static TypeMirror componentType(
      Types types, DeclaredType owner, RecordComponentElement component) {
    return ((TypeElement) owner.asElement()).getTypeParameters().isEmpty()
        ? component.asType()
        : types.asMemberOf(owner, component);
  }

  /**
   * Classifies a spec against {@code registry}, reports what it refuses, and generates its Impl.
   * The result is what a spec that builds and parses nests where it does so, whole or through two
   * halves, as {@link #withInferredHalves} reads it; it is empty for a spec refused, and for one of
   * any other tier (parse-only, build-only, a projection, an {@code UpdateSpec}), which nothing
   * asks it of.
   */
  private Optional<List<Nest>> processSpec(Element element, List<RegisteredSpec> registry) {
    if (element.getKind() != ElementKind.INTERFACE) {
      Diagnostics.error(
          processingEnv.getMessager(),
          element,
          TAG,
          "can only be applied to interfaces, but '"
              + element.getSimpleName()
              + "' is a "
              + element.getKind().toString().toLowerCase(Locale.ROOT)
              + ".",
          "The mapping is specified as an interface extending MappingSpec<Domain, Wire>.",
          "Declare 'interface " + element.getSimpleName() + " extends MappingSpec<Domain, Wire>'.");
      return Optional.empty();
    }
    TypeElement spec = (TypeElement) element;

    // A spec extending UpdateSpec<Domain, Wire> opts into sparse null-as-absent PATCH: it
    // emits updateFrom() and nothing else, and register() never offers it for nesting, so an
    // UpdateSpec has no parse to nest. A spec declaring both supertypes is refused before either
    // tier runs: register() would otherwise have to guess which one the Impl carries.
    DeclaredType updateSuper = findUpdateSpec(spec);
    if (updateSuper != null) {
      if (!checkOneTier(spec, updateSuper)) {
        return Optional.empty();
      }
      processUpdateSpec(spec, updateSuper, registry);
      return Optional.empty();
    }

    DeclaredType specSuper = findMappingSpec(spec);
    if (specSuper == null || specSuper.getTypeArguments().size() != 2) {
      Diagnostics.error(
          processingEnv.getMessager(),
          element,
          TAG,
          "'" + spec.getSimpleName() + "' does not directly extend MappingSpec<Domain, Wire>.",
          "The two type arguments name the domain and wire records being mapped.",
          "Add 'extends MappingSpec<Domain, Wire>' with both type arguments.");
      return Optional.empty();
    }

    if (!checkMixins(spec)) {
      return Optional.empty();
    }

    TypeElement sealedDomain = asSealed(specSuper.getTypeArguments().get(0));
    TypeElement sealedWire = asSealed(specSuper.getTypeArguments().get(1));
    if (!validateSpecMethods(
        spec,
        sealedDomain != null && sealedWire != null,
        specSuper.getTypeArguments().get(0),
        specSuper.getTypeArguments().get(1))) {
      return Optional.empty();
    }
    if (sealedDomain != null && sealedWire != null) {
      if (!checkNotGeneric(spec, sealedDomain, sealedWire, NonGenericMapping.SEALED)) {
        return Optional.empty();
      }
      if (!checkNoSealedVocabulary(spec)) {
        return Optional.empty();
      }
      return processSealedSpec(spec, registry, sealedDomain, sealedWire);
    }

    TypeMirror domainArg = specSuper.getTypeArguments().get(0);
    TypeMirror wireArg = specSuper.getTypeArguments().get(1);
    TypeElement domain = asRecord(domainArg);
    if (domain == null) {
      reportUnsupportedDomain(spec, domainArg);
      return Optional.empty();
    }
    DeclaredType domainDeclared = (DeclaredType) domainArg;

    // The wire may be a record (component-wise) or a bean-shaped class (getters/setters).
    // The getters @ReadOnly markers read, which only a bean has.
    Set<String> readOnlyBound = Set.of();
    TypeElement wireRecord = asRecord(wireArg);
    WireShape wireShape;
    TypeMirror wireUsed;
    if (wireRecord != null) {
      DeclaredType wireDeclared = (DeclaredType) wireArg;
      if (!checkGenericsSupported(spec, domain, domainDeclared, wireRecord, wireDeclared)) {
        return Optional.empty();
      }
      wireShape = recordWireShape(wireRecord, wireDeclared);
      wireUsed = wireDeclared;
    } else {
      TypeElement wireBean = asBean(wireArg);
      if (wireBean == null) {
        reportUnsupportedWire(spec, wireArg);
        return Optional.empty();
      }
      if (!checkNotGeneric(spec, domain, wireBean, NonGenericMapping.BEAN_WIRE)) {
        return Optional.empty();
      }
      BeanPropertyAnalyser analyser = new BeanPropertyAnalyser(processingEnv);
      WireShape.BeanShape bean = analyser.analyse(spec, wireBean, TAG);
      if (bean == null) {
        return Optional.empty();
      }
      readOnlyBound = readOnlyGetters(processingEnv.getElementUtils(), spec, domain, bean);
      if (!checkCollectionGettersFillable(spec, domain, bean.readingAlso(readOnlyBound))) {
        return Optional.empty();
      }
      if (bean.direction() != WireShape.Direction.BIDIRECTIONAL) {
        noteOneDirectional(spec, bean, analyser);
      }
      wireShape = bean;
      wireUsed = wireBean.asType();
    }

    // Flattened components come first: their inner components join the names leaves and renames
    // may bind to.
    List<Flattened> flattened = collectFlattened(spec, domain, domainDeclared, wireShape);
    if (flattened == null
        || !Reachability.check(
            processingEnv,
            TAG,
            spec,
            implTarget(spec),
            Stream.concat(specCrossings(spec, domainArg, wireUsed), builderCrossing(wireShape)))) {
      return Optional.empty();
    }
    // Asked after flattening, which refuses a group spread across a bean, so a flattened component
    // is never told to take an accessor of its record's type.
    Map<String, List<WireShape.UnpairedAccessor>> refusable =
        refusableWords(spec, domain, wireShape, readOnlyBound);
    Set<String> unmapped = unmappedNames(spec, wireShape, refusable.keySet());
    if (unmapped == null
        || (wireShape instanceof WireShape.BeanShape bean
            && !checkWords(spec, domain, bean, refusable, unmapped, false))) {
      return Optional.empty();
    }
    Set<String> readOnly = readOnlyNames(spec, domain, wireShape, readOnlyBound, false);
    if (readOnly == null) {
      return Optional.empty();
    }
    if (wireShape instanceof WireShape.BeanShape bean
        && !checkAccessorsPair(
            spec,
            domain,
            bean,
            Stream.concat(unmapped.stream(), readOnly.stream()).collect(Collectors.toSet()),
            () -> readsDomain(spec, domain, domainDeclared, bean, unmapped))) {
      return Optional.empty();
    }
    // A read-only property is read like any other, and build writes around it.
    WireShape wire =
        wireShape instanceof WireShape.BeanShape bean && !readOnly.isEmpty()
            ? bean.readingAlso(readOnly)
            : wireShape;
    if (wire.direction() != wireShape.direction()) {
      noteEveryPropertyReadOnly(spec, wire);
    }
    Set<String> flattenedInner =
        flattened.stream().flatMap(group -> group.inner().stream()).collect(Collectors.toSet());

    if (!checkLocalLeavesBind(spec, domain, flattenedInner)) {
      return Optional.empty();
    }

    Map<String, String> renames = collectRenames(spec, domain, wire, flattened);
    if (renames == null) {
      return Optional.empty();
    }

    if (!checkFlattenedNamesFree(spec, wire, renames, flattened)) {
      return Optional.empty();
    }

    // A component named after a protobuf-java oneof maps its members whole, as a sealed type.
    List<OneofGroup> oneofs = collectOneofs(spec, domain, domainDeclared, wire, renames);
    if (oneofs == null) {
      return Optional.empty();
    }

    if (!checkBridgesApply(spec, domain, domainDeclared, wire, renames, flattened)) {
      return Optional.empty();
    }

    if (!checkMapKeysApply(
        spec,
        domain,
        domainDeclared,
        flattened,
        name -> bridgesOnWire(spec, wire, renames, name))) {
      return Optional.empty();
    }

    List<DerivedField> derived =
        collectDerived(spec, domain, domainDeclared, wire, renames, flattened);
    if (derived == null) {
      return Optional.empty();
    }

    boolean projects =
        wire.componentCount() - derived.size() < wireSlots(domain, flattened, oneofs);
    // A tier that parses builds the whole domain, so every domain component is crossed. Asked
    // before classification, so a leaf or spec it offers for a hidden type does not lead here next.
    boolean parsesDomain =
        wire.direction() == WireShape.Direction.PARSE_ONLY
            || (wire.direction() == WireShape.Direction.BIDIRECTIONAL && !projects);
    if (parsesDomain
        && !Reachability.check(
            processingEnv,
            TAG,
            spec,
            implTarget(spec),
            wholeDomainCrossings(domainDeclared, flattened))) {
      return Optional.empty();
    }

    // A one-way bean has no lossiness to speak of: nothing is read back after a build, and nothing
    // is written after a parse, so it maps its one direction whatever its width.
    if (wire.direction() == WireShape.Direction.PARSE_ONLY) {
      List<Correspondence> parsed =
          classifyDomain(
              spec,
              registry,
              domain,
              domainDeclared,
              wire,
              renames,
              flattened,
              List.of(),
              Need.PARSE);
      if (parsed == null || !mapsReachably(spec, domainDeclared, wire, parsed, true)) {
        return Optional.empty();
      }
      writeParseOnlyImpl(spec, domainDeclared, wire, wireUsed, parsed);
      return Optional.empty();
    }
    if (wire.direction() == WireShape.Direction.BUILD_ONLY) {
      List<Correspondence> built =
          classifyWire(
              spec,
              registry,
              domain,
              domainDeclared,
              wire,
              renames,
              derived,
              List.of(),
              Need.BUILD,
              false);
      if (built == null || !mapsReachably(spec, domainDeclared, wire, built, false)) {
        return Optional.empty();
      }
      writeBuildOnlyImpl(spec, domainDeclared, wire, wireUsed, built);
      return Optional.empty();
    }

    if (projects) {
      // A projection has no parse to read a property read-only: a marker the spec declares is
      // refused, and an inherited one is inert, leaving the getter it names unpaired again.
      List<String> declared =
          specMembers(spec).stream()
              .filter(method -> method.getAnnotation(ReadOnly.class) != null)
              .filter(method -> declaredLocally(method, spec))
              .map(method -> method.getSimpleName().toString())
              .filter(readOnly::contains)
              .toList();
      if (!declared.isEmpty()) {
        reportReadOnlyOnProjection(spec, domain, wire, renames, declared);
        return Optional.empty();
      }
      WireShape projected = wire;
      if (!readOnly.isEmpty()) {
        // The bean as analysed writes a getter-only List a marker would have left alone, so it is
        // asked about the lists the read-only view never showed the fillability check.
        WireShape.BeanShape bean = (WireShape.BeanShape) wireShape;
        if (!checkAccessorsPair(spec, domain, bean, unmapped, () -> false)
            || !checkCollectionGettersFillable(spec, domain, bean)) {
          return Optional.empty();
        }
        projected = wireShape;
      }
      if (!flattened.isEmpty()) {
        reportProjectionWithFlattened(spec, domain, projected, flattened);
        return Optional.empty();
      }
      if (!derived.isEmpty()) {
        reportProjectionWithDerived(spec, domain, projected, derived);
        return Optional.empty();
      }
      List<Correspondence> projection =
          classifyWire(
              spec,
              registry,
              domain,
              domainDeclared,
              projected,
              renames,
              List.of(),
              oneofs,
              Need.PROJECTION,
              true);
      if (projection == null || !checkOneofsBridged(spec, domain, projected, projection)) {
        return Optional.empty();
      }
      // A write-back that can fail is no lens: it maps as the validated patch tier instead, whose
      // guarded reads scan what they copy.
      boolean lens = totalReads(projection, projected);
      if (!mapsReachably(spec, domainDeclared, projected, projection, !lens)) {
        return Optional.empty();
      }
      if (lens) {
        writeLensImpl(spec, domain, domainDeclared, projected, wireUsed, projection);
        return Optional.empty();
      }
      writePatchImpl(spec, domain, domainDeclared, projected, wireUsed, projection);
      return Optional.empty();
    }

    List<Correspondence> correspondences =
        classify(spec, registry, domain, domainDeclared, wire, renames, derived, flattened, oneofs);
    if (correspondences == null
        || !checkOneofsBridged(spec, domain, wire, correspondences)
        || !mapsReachably(spec, domainDeclared, wire, correspondences, true)) {
      return Optional.empty();
    }
    List<Nest> nests =
        correspondences.stream()
            .filter(c -> c.nests() != null)
            .<Nest>map(
                c ->
                    new Nest.At(
                        c.nests(),
                        (c.group() == null ? "" : c.group().name() + ".") + c.name(),
                        c.name()))
            .toList();
    if (silent) {
      return Optional.of(nests);
    }
    List<Nest> halves = halvesGiven(spec, nests);
    // A read-only property of its own gives the mapping two halves whatever it nests, so only a
    // tier it takes from what it nests is inferred, and noted.
    if (readOnly.isEmpty() && !halves.isEmpty()) {
      noteHalves(spec, registry, halves);
    }
    if (!readOnly.isEmpty() || !halves.isEmpty()) {
      writeHalvesImpl(spec, domain, domainDeclared, wire, wireUsed, correspondences, halves);
    } else {
      writeImpl(spec, domain, domainDeclared, wire, wireUsed, correspondences);
    }
    return Optional.of(nests);
  }

  /**
   * Processes a sparse-update spec ({@code extends UpdateSpec<Domain, Wire>}). The wire must be a
   * bean-shaped class (a record cannot signal absence) and the domain a record; sealed pairs are
   * rejected (dispatch has no sparse meaning). Every present (non-null) wire property folds into an
   * {@code Update} via {@code Edits.accumulate}; absent properties leave the domain unchanged. Only
   * {@code updateFrom} is emitted — no {@code build}, {@code parse}, or {@code as*} tier.
   */
  private void processUpdateSpec(
      TypeElement spec, DeclaredType updateSuper, List<RegisteredSpec> registry) {
    if (updateSuper.getTypeArguments().size() != 2) {
      Diagnostics.error(
          processingEnv.getMessager(),
          spec,
          TAG,
          "'" + spec.getSimpleName() + "' does not extend UpdateSpec<Domain, Wire>.",
          "The two type arguments name the domain record and the bean-shaped PATCH wire.",
          "Add 'extends UpdateSpec<Domain, Wire>' with both type arguments.");
      return;
    }
    if (!checkMixins(spec)) {
      return;
    }

    TypeMirror domainArg = updateSuper.getTypeArguments().get(0);
    TypeMirror wireArg = updateSuper.getTypeArguments().get(1);

    if (asSealed(domainArg) != null || asSealed(wireArg) != null) {
      Diagnostics.error(
          processingEnv.getMessager(),
          spec,
          TAG,
          "a sparse UpdateSpec cannot map a sealed hierarchy.",
          "A sparse update edits the fields of one record; a sealed mapping dispatches over whole"
              + " values, and a wire subtype cannot choose the domain variant to patch at fold"
              + " time.",
          "Declare one UpdateSpec per concrete record pair.");
      return;
    }

    if (!validateSpecMethods(spec, false, domainArg, wireArg)) {
      return;
    }
    if (!checkNoDerivedFields(spec)) {
      return;
    }
    if (!checkNoBridges(spec)) {
      return;
    }

    TypeElement domain = asRecord(domainArg);
    if (domain == null) {
      reportUpdateDomainNotRecord(spec, domainArg);
      return;
    }
    if (!checkLocalLeavesBind(spec, domain, Set.of())) {
      return;
    }

    // A record wire cannot express "absent" (every component is always present), so sparse PATCH is
    // a bean-only shape; a non-bean, non-record wire is rejected with a sparse-specific message.
    if (asRecord(wireArg) != null) {
      reportRecordWireOnUpdate(spec, domain, asRecord(wireArg));
      return;
    }
    TypeElement wireBean = asBean(wireArg);
    if (wireBean == null) {
      reportUpdateWireNotBean(spec, wireArg);
      return;
    }
    if (!checkNotGeneric(spec, domain, wireBean, NonGenericMapping.SPARSE)) {
      return;
    }
    WireShape.BeanShape wireShape =
        new BeanPropertyAnalyser(processingEnv).analysePatch(spec, wireBean, TAG);
    if (wireShape == null
        || !checkPatchBeanTwoWay(spec, wireShape)
        || !Reachability.check(
            processingEnv,
            TAG,
            spec,
            implTarget(spec),
            specCrossings(spec, domainArg, wireBean.asType()))) {
      return;
    }
    Map<String, List<WireShape.UnpairedAccessor>> refusable =
        refusableWords(spec, domain, wireShape, Set.of());
    Set<String> unmapped = unmappedNames(spec, wireShape, refusable.keySet());
    if (unmapped == null
        || !checkWords(spec, domain, wireShape, refusable, unmapped, true)
        || readOnlyNames(spec, domain, wireShape, Set.of(), true) == null
        || !checkPatchAccessorsPair(spec, domain, wireShape, unmapped)
        || !checkCollectionsCarryAbsence(spec, wireShape)) {
      return;
    }
    Map<String, String> renames = collectRenames(spec, domain, wireShape, List.of());
    if (renames == null) {
      return;
    }
    // Only a JsonNullable property's value takes the bridge on a sparse update, so only there does
    // a key leaf reach the Map a domain Optional carries.
    if (!checkMapKeysApply(
        spec,
        domain,
        (DeclaredType) domainArg,
        List.of(),
        name -> bridgesThroughHolder(spec, wireShape, renames, name))) {
      return;
    }
    // Asked once the wire and the sources it already has are both known: whether an inherited
    // @Flatten marker is inert or refused turns on which of the group's inner properties this
    // PATCH bean carries with nothing else to fill them.
    if (!checkNoFlattened(spec, domain, (DeclaredType) domainArg, wireShape, renames)) {
      return;
    }
    // A protobuf-java message reads a value for most fields it has not set, so its update names the
    // fields it changes in a FieldMask instead.
    if (BeanPropertyAnalyser.isMessage(processingEnv, wireBean)) {
      processMaskedUpdate(spec, registry, domain, (DeclaredType) domainArg, wireShape, renames);
      return;
    }

    List<UpdateEdit> edits = classifyUpdate(spec, domain, wireShape, renames, registry);
    if (edits == null
        || !Reachability.check(
            processingEnv,
            TAG,
            spec,
            implTarget(spec),
            edits.stream()
                .flatMap(
                    edit -> {
                      Crossing domainSide =
                          domainCrossing((DeclaredType) domainArg, edit.domainName());
                      return Stream.concat(
                          Stream.of(domainSide, wireCrossing(wireShape, edit.wireName())),
                          inferredCrossings(domainSide, edit.valueScan()));
                    }))) {
      return;
    }
    writeUpdateImpl(spec, domain, (DeclaredType) domainArg, wireShape, edits);
  }

  /**
   * One folded edit of a sparse update: the domain component it writes, the wire property it reads,
   * the {@link Kind} selecting the parse method for the emission (exactly as {@link Correspondence}
   * does for the dense tiers), and — when the present value parses through a prism — the {@code
   * ValidatedPrism} expression (a whole-component leaf, an element leaf lifted over its container,
   * or a nested spec's {@code asValidatedPrism()}). A plain identity edit folds as {@code
   * Edit.setIfPresent}; every other edit folds as {@code Edit.parseIfPresent(...).at(name)}, the
   * parser chosen by kind ({@code parse}, {@code parseAll}, {@code parseValues}, the
   * element-of-Optional lambda, or — for an identity edit whose type names containers, which
   * carries no prism yet still parses — its {@link NullScan}). {@code scan} is the null scan the
   * edit's identity-copied part carries, {@code copy} the copy it reads the wire through, and
   * {@code keysNarrowed} the type a map's scanned parse is cast to, as {@link
   * Correspondence#scan()}, {@link Correspondence#copy()} and {@link Correspondence#keysNarrowed()}
   * describe.
   *
   * <p>{@code holder} says the property is a {@code JsonNullable}, whose presence the holder
   * carries: the edit reads it through {@code hkj$sent}, which answers {@code null} for an {@code
   * undefined()} holder, so the edit leaves the component unchanged. {@code held}, when set, is how
   * a sent value parses, as the dense tiers parse a bean's plain property of the type the holder
   * carries, and its kind is the edit's; the edit's own parse parts are then unused.
   */
  private record UpdateEdit(
      String domainName,
      String wireName,
      Kind kind,
      CodeBlock prism,
      TypeName domainElement,
      CodeBlock valuePrism,
      NullScan scan,
      ContainerCopy copy,
      TypeName keysNarrowed,
      boolean holder,
      Correspondence held) {

    static UpdateEdit identity(String domainName, String wireName, TypeMirror type, NullScan scan) {
      return new UpdateEdit(
          domainName,
          wireName,
          Kind.IDENTITY,
          null,
          null,
          null,
          scan,
          ContainerCopy.of(type),
          null,
          false,
          null);
    }

    static UpdateEdit validated(String domainName, String wireName, Kind kind, CodeBlock prism) {
      return new UpdateEdit(
          domainName, wireName, kind, prism, null, null, null, null, null, false, null);
    }

    /** A {@code JsonNullable} property's edit, whose sent value parses as {@code held} does. */
    static UpdateEdit sent(String domainName, String wireName, Correspondence held) {
      return new UpdateEdit(
          domainName, wireName, held.kind(), null, null, null, null, null, null, true, held);
    }

    /**
     * A container-lifted edit, taking the dense tiers' correspondence whole: the sparse tier
     * borrows their vocabulary, so it must borrow everything the emission reads from it.
     */
    static UpdateEdit lifted(String domainName, Correspondence c) {
      return new UpdateEdit(
          domainName,
          c.wireName(),
          c.kind(),
          c.prism(),
          c.domainElement(),
          c.valuePrism(),
          c.scan(),
          c.copy(),
          c.keysNarrowed(),
          false,
          null);
    }

    /** The same edit, reading its property's presence from a {@code JsonNullable} holder or not. */
    UpdateEdit withHolder(boolean holder) {
      return new UpdateEdit(
          domainName,
          wireName,
          kind,
          prism,
          domainElement,
          valuePrism,
          scan,
          copy,
          keysNarrowed,
          holder,
          held);
    }

    boolean parsed() {
      return prism != null || scan != null;
    }

    /**
     * Whether the edit parses through the {@code hkj$parsePresent} guard: an {@code Optional} edit,
     * which always carries its element's leaf and takes the element parser the dense legs do, or a
     * sent value whose held correspondence parses through it.
     */
    boolean parsesPresent() {
      return held == null ? kind == Kind.OPTIONAL : usesParsePresent(held);
    }

    /** The null scan the edit's value carries: its own, or its sent value's. */
    NullScan valueScan() {
      return held == null ? scan : held.valueScan();
    }

    /** Whether the edit parses a map whose keys are scanned around the bulk form. */
    boolean scansLiftedKeys() {
      return held == null
          ? kind == Kind.MAP && scan != null
          : MappingProcessor.scansLiftedKeys(held);
    }

    /** The copy the edit's value is written through: its own, or its sent value's. */
    ContainerCopy valueCopy() {
      return held == null ? copy : held.valueCopy();
    }
  }

  /**
   * Classifies each wire property against the domain for a sparse update. Coverage is one-sided:
   * every wire property must map to a domain component (a dangling wire property is an error), but
   * a domain component with no wire property is simply never edited. Each property matches by an
   * explicit leaf (named after the domain component) — whole-component first, then an element leaf
   * lifted over a {@code List}, {@code Optional} or {@code Map} value, exactly the dense tiers'
   * vocabulary — or by identity: the same type, or a wrapper of a primitive domain component (so an
   * {@code Integer} property can patch an {@code int} field). A primitive wire property can never
   * be absent and is rejected. A {@code JsonNullable} property is read through its holder instead
   * ({@link #classifySent}), after a whole-component leaf. Returns null after reporting.
   *
   * <p><b>Tie-break.</b> A whole-container leaf ({@code ValidatedPrism<List<S>, List<A>>}) wins
   * over the element interpretation, as the more specific declaration — the same order the dense
   * tiers check. Genuine ambiguity cannot arise: a leaf is one zero-parameter method with one
   * return type, and no {@code ValidatedPrism}'s type arguments can match a container pair and its
   * own element pair at once.
   *
   * <p>Identity containers keep wholesale replacement but gain the dense tiers' {@link NullScan}
   * and {@link ContainerCopy}: a present same-typed container is written as a copy, and only when
   * nothing inside it is null, at any depth; a null inside is a located, accumulating invalid at
   * its full path, so the located-null doctrine holds on the sparse tier too.
   */
  private List<UpdateEdit> classifyUpdate(
      TypeElement spec,
      TypeElement domain,
      WireShape wire,
      Map<String, String> renames,
      List<RegisteredSpec> registry) {
    Map<String, String> wireToDomain = new LinkedHashMap<>();
    renames.forEach((domainName, wireName) -> wireToDomain.put(wireName, domainName));

    List<UpdateEdit> edits = new ArrayList<>();
    Map<String, String> claimedBy = new LinkedHashMap<>();
    for (WireShape.WireComponent property : wire.components()) {
      String domainName = wireToDomain.getOrDefault(property.name(), property.name());
      RecordComponentElement domainComp =
          domain.getRecordComponents().stream()
              .filter(c -> c.getSimpleName().contentEquals(domainName))
              .findFirst()
              .orElse(null);
      if (domainComp == null) {
        reportDanglingWireProperty(spec, domain, property);
        return null;
      }
      // One wire property per domain component: a same-named property and a rename can otherwise
      // both land on one component, silently emitting two writes to the same slot.
      if (claimedBy.containsKey(domainName)) {
        reportDuplicateDomainTarget(
            spec, domain, domainName, claimedBy.get(domainName), property.name());
        return null;
      }
      claimedBy.put(domainName, property.name());
      if (property.type().getKind().isPrimitive()) {
        reportPrimitiveProperty(spec, property);
        return null;
      }
      TypeMirror wireType = property.type();
      TypeMirror domainType = domainComp.asType();
      LeafSite site = leafSite(LeafSite.PLAIN, spec, domainName, property.name(), domainType);

      // An explicit whole-component leaf wins even over a same-typed match, so it can validate or
      // normalise a copied field; on a container pair it also beats the element interpretation,
      // as the more specific declaration.
      // A leaf over a whole JsonNullable is called only for a sent value, as the holder says.
      ExecutableElement leaf = findLeaf(spec, domainName, wireType, domainType);
      boolean holder = BeanPropertyAnalyser.isJsonNullable(wireType);
      if (leaf != null) {
        if (!checkKeyLeafReached(spec, domainName, leaf, wireType, domainType, site)) {
          return null;
        }
        edits.add(
            UpdateEdit.validated(
                    domainName, property.name(), Kind.LEAF, leafCall(spec, leaf.getSimpleName()))
                .withHolder(holder));
        continue;
      }

      // A JsonNullable property tells a field the client left out, undefined(), from one it sent
      // as null, so it carries the third state a plain property lacks: the holder says whether the
      // field was sent, and a sent value, null included, parses as a plain property of the type the
      // holder carries would.
      if (holder) {
        UpdateEdit sent = classifySent(spec, registry, domain, wire, property, domainComp, site);
        if (sent == null) {
          return null;
        }
        edits.add(sent);
        continue;
      }

      // An element leaf lifted over a List, Optional or Map value — the same vocabulary the dense
      // tiers accept, so one mix-in serves a full spec and an update spec alike. Checked before
      // identity so a normalising element ValidatedPrism<X, X> still runs on a same-typed
      // container; replacement stays wholesale, only element validation and location improve.
      Correspondence containerLeaf =
          containerLeafCorrespondence(
              spec, domainName, property.name(), wireType, domainType, site);
      if (containerLeaf != null) {
        edits.add(UpdateEdit.lifted(domainName, containerLeaf));
        continue;
      }

      // Same type, or a wrapper of a primitive component, including a same-typed List, Map or
      // nested record: writes the present value in (wholesale replacement), a container as a copy,
      // and scans an identity container for null elements/values, as in the dense tiers.
      if (identityMatch(wireType, domainType)) {
        edits.add(
            UpdateEdit.identity(domainName, property.name(), domainType, nullScan(domainType)));
        continue;
      }

      // A domain Optional<T> component under a non-Optional wire property is the null-as-absent
      // bridge shape (a same-typed Optional wire was matched by identity, a differently-typed one
      // by an element leaf above), which sparseness cannot express: null already means "leave
      // unchanged", so "set to empty" has no encoding. An Optional-typed wire property CAN express
      // emptiness (a present empty Optional), so a leafless Optional pair falls through to the
      // no-update-source diagnostic, whose fix names the element leaf.
      if (containerElement(domainType, "java.util.Optional") != null
          && containerElement(wireType, "java.util.Optional") == null) {
        reportOptionalBridge(spec, domain, property, domainComp);
        return null;
      }

      // A nested record patched wholesale through its own full mapping spec's asValidatedPrism().
      PrismResolution nested =
          resolveNestedSpec(
              spec,
              registry,
              domainName,
              property.name(),
              wireType,
              domainType,
              Need.PARSE,
              site,
              List.of());
      if (nested.reported()) {
        return null;
      }
      if (nested.accessor() != null) {
        edits.add(UpdateEdit.validated(domainName, property.name(), Kind.LEAF, nested.accessor()));
        continue;
      }

      reportNoUpdateSource(spec, registry, domain, wire, property, domainComp);
      return null;
    }
    return edits;
  }

  /**
   * Classifies a {@code JsonNullable} property against its domain component. A component of the
   * holder's own type takes the holder as sent, {@code null} included. Otherwise a sent value
   * parses as the dense tiers parse a bean's plain property of the type the holder carries ({@link
   * #heldType}): a leaf over that type and the component first, then, for an {@code Optional}
   * component, the bridge ({@link #bridgedArgument}), which reads a sent {@code null} as {@code
   * Optional.empty()} and parses a value as the pair inside the {@code Optional} would, and
   * otherwise the pair's own resolution, which guards a sent {@code null} as a located {@code must
   * not be null}. The holder's wrapper type writes straight into a primitive component, as a plain
   * property's does. Returns null after reporting.
   */
  private UpdateEdit classifySent(
      TypeElement spec,
      List<RegisteredSpec> registry,
      TypeElement domain,
      WireShape wire,
      WireShape.WireComponent property,
      RecordComponentElement domainComp,
      LeafSite site) {
    String name = domainComp.getSimpleName().toString();
    TypeMirror domainType = domainComp.asType();
    if (identityMatch(property.type(), domainType)) {
      return UpdateEdit.identity(name, property.name(), domainType, nullScan(domainType))
          .withHolder(true);
    }
    TypeMirror held = heldType(property.type());
    if (held == null) {
      reportUnheldJsonNullable(spec, domain, wire, property, domainComp);
      return null;
    }
    if (domainType.getKind().isPrimitive() && identityMatch(held, domainType)) {
      return UpdateEdit.sent(
          name, property.name(), new Correspondence(name, property.name(), Kind.IDENTITY, null));
    }
    TypeMirror argument = bridgedArgument(spec, wire, name, held, domainType);
    TypeMirror target = argument == null ? domainType : bridgeElement(argument);
    PairResolution resolved =
        resolvePair(spec, registry, name, property.name(), held, target, Need.PARSE, site);
    if (resolved.reported()) {
      return null;
    }
    if (resolved.correspondence() == null) {
      reportNoSentSource(spec, registry, domain, wire, property, domainComp, held, target);
      return null;
    }
    return UpdateEdit.sent(
        name,
        property.name(),
        argument == null
            ? resolved.correspondence()
            : bridgedCorrespondence(
                processingEnv.getTypeUtils(),
                processingEnv.getElementUtils(),
                resolved.correspondence(),
                target,
                implPackage(spec)));
  }

  /**
   * The parameter a {@code JsonNullable} holder's edit takes its holder as: declared with the
   * holder's type where the sent value is a map whose keys pass through holding a nullable type
   * argument, since a nullness checker types an implicit one without that nullness, which the key
   * that {@code parseValues} is given ({@link #keyArgument}) would then not fit; implicit
   * everywhere else.
   */
  private static CodeBlock heldParameter(
      Types types, Elements elements, UpdateEdit edit, WireShape wire, String targetPackage) {
    Correspondence held = edit.held();
    Correspondence parsed = held.kind() == Kind.OPTIONAL_BRIDGE ? held.present() : held;
    return parsed.kind() == Kind.MAP && parsed.domainElement() != null
        ? CodeBlock.of(
            "($T hkj$$held)",
            ProcessorUtils.typeNameOf(types, elements, wireType(wire, held), targetPackage)
                .withoutAnnotations())
        : CodeBlock.of("hkj$$held");
  }

  /**
   * The type a {@code JsonNullable} holds, which its sent value parses as: its type argument, or
   * the bound of an {@code ? extends} wildcard, as the bridge reads an {@code Optional}'s. Null for
   * a raw holder, and for one holding an unbounded or a {@code super} wildcard, which name no such
   * type.
   */
  private static TypeMirror heldType(TypeMirror holder) {
    List<? extends TypeMirror> arguments = ((DeclaredType) holder).getTypeArguments();
    return arguments.isEmpty() ? null : ProcessorUtils.resolveWildcard(arguments.getFirst());
  }

  /**
   * A {@code JsonNullable} property that names no type its sent value could parse as: a raw holder,
   * or one holding {@code ?} or {@code ? super X}. The fix names the holder of what the component
   * takes: its wrapper, the value inside its {@code Optional}, or the component's own type.
   */
  private void reportUnheldJsonNullable(
      TypeElement spec,
      TypeElement domain,
      WireShape wire,
      WireShape.WireComponent property,
      RecordComponentElement domainComp) {
    TypeMirror domainType = domainComp.asType();
    TypeMirror argument = containerElement(domainType, "java.util.Optional");
    TypeMirror takes =
        domainType.getKind().isPrimitive()
            ? boxed(domainType)
            : argument == null ? domainType : bridgeElement(argument);
    Diagnostics.error(
        processingEnv.getMessager(),
        spec,
        TAG,
        "the wire property '"
            + property.name()
            + "' ("
            + ProcessorUtils.qualifiedTypeName(property.type())
            + ") does not name the type its value parses as.",
        "A sparse update parses a sent JsonNullable's value as a property of the type it holds, and"
            + " a raw JsonNullable, or one holding an unbounded or a super wildcard, names none.",
        "Declare '"
            + property.name()
            + "' on '"
            + wire.element().getSimpleName()
            + "' as "
            + BeanPropertyAnalyser.JSON_NULLABLE
            + "<"
            + ProcessorUtils.qualifiedTypeName(takes)
            + ">, holding what "
            + domain.getSimpleName()
            + "."
            + domainComp.getSimpleName()
            + " takes.");
  }

  /**
   * A {@code JsonNullable} property whose sent value nothing writes into its domain component. The
   * value parses as a plain property of the type the holder carries, so the fix names that type,
   * and for a bridged {@code Optional} component the type inside it, never the holder.
   */
  private void reportNoSentSource(
      TypeElement spec,
      List<RegisteredSpec> registry,
      TypeElement domain,
      WireShape wire,
      WireShape.WireComponent property,
      RecordComponentElement domainComp,
      TypeMirror held,
      TypeMirror target) {
    String name = domainComp.getSimpleName().toString();
    LeafOffer offer = leafOffer(spec, name, held, target);
    boolean primitive = target.getKind().isPrimitive();
    boolean bridged = !processingEnv.getTypeUtils().isSameType(target, domainComp.asType());
    Diagnostics.error(
        processingEnv.getMessager(),
        spec,
        TAG,
        "the wire property '"
            + property.name()
            + "' ("
            + ProcessorUtils.qualifiedTypeName(property.type())
            + ") holds a "
            + ProcessorUtils.qualifiedTypeName(held)
            + ", which cannot be written into "
            + domain.getSimpleName()
            + "."
            + name
            + " ("
            + ProcessorUtils.qualifiedTypeName(domainComp.asType())
            + ").",
        "A sparse update parses a sent JsonNullable's value as a plain "
            + ProcessorUtils.qualifiedTypeName(held)
            + " property: by identity, through a leaf named after the domain component, through an"
            + " element leaf lifted over a List, Set, array, Optional or Map, or through a nested"
            + " spec."
            + (bridged
                ? " The Optional component takes the value inside it: a sent null clears it, and a"
                    + " value converts into "
                    + ProcessorUtils.qualifiedTypeName(target)
                    + "."
                : " A sent null is reported as 'must not be null'.")
            + leafNearMissHint(spec, name, held, target)
            + (primitive ? PRIMITIVE_REASON : "")
            + unusableSpecHint(
                spec,
                registry,
                offer.wire(),
                offer.domain(),
                Need.PARSE,
                "be nested in a sparse update, which parses what it reads"),
        primitive
            ? primitiveUpdateFix(spec, domain, wire, property, domainComp, held)
            : updateLeafSuggestion(spec, name, property.name(), held, target));
  }

  /**
   * A locally declared {@code default} method returning {@code Getter} (a derived field) has no
   * sparse meaning: a derived field feeds {@code build()}, which the sparse tier does not emit.
   *
   * <p>An <em>inherited</em> one stays inert, like every other inherited vocabulary member that
   * binds to nothing here: one mix-in serves a full spec and its PATCH sibling, which is the whole
   * point of a shared vocabulary, and the sparse tier simply never consults the method. Refusing it
   * would report at the mix-in, where both prescribed fixes break the full spec that needs it.
   */
  private boolean checkNoDerivedFields(TypeElement spec) {
    for (ExecutableElement method : specMembers(spec)) {
      if (!declaredLocally(method, spec)
          || !isDerivedCandidate(processingEnv.getTypeUtils(), spec, method)) {
        continue;
      }
      Diagnostics.error(
          processingEnv.getMessager(),
          method,
          TAG,
          "the derived-field method '"
              + method.getSimpleName()
              + "' has no meaning on a sparse UpdateSpec.",
          "A derived field feeds build(); a sparse update only writes present wire properties into"
              + " the domain, so there is nothing to derive.",
          "Remove the method, move it to a mix-in a full MappingSpec also extends, or use a full"
              + " MappingSpec here if you need a total build().");
      return false;
    }
    return true;
  }

  /**
   * A locally declared {@code @OptionalBridge} has no sparse meaning: the bridge maps a {@code
   * null} to {@code Optional.empty()}, and a sparse update has already given {@code null} the
   * opposite reading - absent, leave unchanged. The two contracts cannot both hold on one property,
   * and the sparse one is what the spec opted into by extending {@code UpdateSpec}.
   *
   * <p>An <em>inherited</em> one stays inert, like every other inherited vocabulary member that
   * binds to nothing here: one mix-in serves a full spec and its PATCH sibling, which is the whole
   * point of a shared vocabulary, and the sparse tier simply never consults the annotation.
   */
  private boolean checkNoBridges(TypeElement spec) {
    for (ExecutableElement method : specMembers(spec)) {
      if (method.getAnnotation(OptionalBridge.class) == null || !declaredLocally(method, spec)) {
        continue;
      }
      Diagnostics.error(
          processingEnv.getMessager(),
          method,
          TAG,
          "@OptionalBridge on '"
              + method.getSimpleName()
              + "' has no meaning on a sparse UpdateSpec.",
          "The bridge reads a null wire value as Optional.empty(); a sparse update already reads"
              + " it as absent - leave unchanged - so 'set to empty' has no encoding through a"
              + " plain property.",
          "Remove the annotation, or move the marker to a mix-in a full MappingSpec also extends,"
              + " and declare the PATCH property as Optional<T>, with the field defaulting to null"
              + " rather than Optional.empty(), if the client needs to set the field empty.");
      return false;
    }
    return true;
  }

  /**
   * Whether a present wire value can be written straight into the domain component: the same type,
   * or a wrapper of a primitive domain component (unboxing identity). The wire property is never a
   * primitive here — a primitive property is rejected before this by {@link #classifyUpdate}.
   */
  private boolean identityMatch(TypeMirror wireType, TypeMirror domainType) {
    if (processingEnv.getTypeUtils().isSameType(wireType, domainType)) {
      return true;
    }
    if (domainType.getKind().isPrimitive()) {
      TypeMirror boxed =
          processingEnv.getTypeUtils().boxedClass((PrimitiveType) domainType).asType();
      return processingEnv.getTypeUtils().isSameType(wireType, boxed);
    }
    return false;
  }

  /**
   * The domain of a sparse UpdateSpec is not a record (a sealed one was rejected earlier). Unlike
   * the full mapper's domain diagnostic, this references the positional record rebuild (there is no
   * {@code parse}), and does not offer a sealed hierarchy (the sparse tier rejects those).
   */
  private void reportUpdateDomainNotRecord(TypeElement spec, TypeMirror domainArg) {
    Diagnostics.error(
        processingEnv.getMessager(),
        spec,
        TAG,
        "the UpdateSpec domain type argument '"
            + ProcessorUtils.qualifiedTypeName(domainArg)
            + "' is not a record.",
        "A sparse update rebuilds the domain positionally through its canonical constructor, so the"
            + " domain must be a record; only the wire may be bean-shaped.",
        "Use a record for the domain, mapping the bean as the wire.");
  }

  /**
   * The wire of a sparse UpdateSpec is neither a record (rejected earlier) nor a bean. Unlike the
   * full mapper's wire diagnostic, the fix names only the bean-shaped PATCH DTO — a record wire is
   * rejected here, so offering one (as the full mapper does) would send the user in a circle.
   */
  private void reportUpdateWireNotBean(TypeElement spec, TypeMirror wireArg) {
    Diagnostics.error(
        processingEnv.getMessager(),
        spec,
        TAG,
        "the UpdateSpec wire type argument '"
            + ProcessorUtils.qualifiedTypeName(wireArg)
            + "' is not a bean-shaped class.",
        "A sparse update reads the present properties through the wire's getters, so the wire must"
            + " be a bean (a class with getters and setters or a builder); a record component is"
            + " always present, so a record cannot express an absent field.",
        "Use a bean-shaped PATCH DTO (wrapper-typed getters/setters).");
  }

  /**
   * Processes a sparse-update spec over a protobuf-java message, whose update names the fields it
   * changes in a {@code FieldMask}, as an update request built with protobuf does. The message is
   * read as {@code MappingSpec} reads it, one-sided like the sparse tier: every field must name a
   * domain component, and a component no field names is never edited. Each field the mask names
   * then parses exactly as {@code parse} would parse it, so a field it names and the message leaves
   * unset clears an {@code Optional}, empties a collection, and fails a component that must be set.
   * A field an inherited derived field fills is the domain's to compute, not to edit, so it needs
   * no component, and a mask naming it edits nothing: one vocabulary serves the spec and its {@code
   * MappingSpec} sibling. Only {@code updateFrom(Wire, FieldMask)} is emitted.
   */
  private void processMaskedUpdate(
      TypeElement spec,
      List<RegisteredSpec> registry,
      TypeElement domain,
      DeclaredType domainDeclared,
      WireShape.BeanShape wire,
      Map<String, String> renames) {
    List<OneofGroup> oneofs = collectOneofs(spec, domain, domainDeclared, wire, renames);
    if (oneofs == null) {
      return;
    }
    // Declared locally, a derived field is refused already; inherited, it fills a field the domain
    // lacks.
    List<DerivedField> derived =
        specMembers(spec).stream()
            .filter(method -> isDerivedCandidate(processingEnv.getTypeUtils(), spec, method))
            .map(method -> method.getSimpleName().toString())
            .filter(name -> wire.componentNamed(name).isPresent())
            .filter(name -> componentNamed(domain, name) == null)
            .map(DerivedField::new)
            .toList();
    List<String> unnamed = unfilled(domain, wire, renames, derived, List.of(), oneofs);
    if (!unnamed.isEmpty()) {
      reportUnmaskableFields(spec, domain, wire, unnamed);
      return;
    }
    List<Correspondence> comps =
        classifyWire(
            spec,
            registry,
            domain,
            domainDeclared,
            wire,
            renames,
            derived,
            oneofs,
            Need.PARSE,
            false);
    if (comps == null
        || !checkOneofsBridged(spec, domain, wire, comps)
        || !mapsReachably(spec, domainDeclared, wire, comps, true)) {
      return;
    }
    writeMaskedUpdateImpl(spec, domain, domainDeclared, wire, comps);
  }

  /**
   * Refuses the message fields no domain component takes, all at once: a {@code FieldMask} may name
   * any field of the message, and the update writes each one it names into the component named
   * after it. A oneof's members take one component named after the oneof.
   */
  private void reportUnmaskableFields(
      TypeElement spec, TypeElement domain, WireShape wire, List<String> unnamed) {
    Optional<String> oneof =
        unnamed.stream()
            .map(name -> messageField(wire, name).flatMap(WireShape.MessageField::oneof))
            .flatMap(Optional::stream)
            .map(WireShape.OneofMember::oneof)
            .findFirst();
    Diagnostics.error(
        processingEnv.getMessager(),
        spec,
        TAG,
        "the fields "
            + unnamed
            + " of the protobuf-java message '"
            + wire.element().getSimpleName()
            + "' name no component of "
            + domain.getSimpleName()
            + ".",
        "updateFrom writes each field its FieldMask names into the domain component named after"
            + " it, and a mask may name any field of the message. Found on "
            + domain.getSimpleName()
            + ": "
            + wireNames(domain.getRecordComponents())
            + ".",
        "Add to "
            + domain.getSimpleName()
            + " a component named after each, or a @MapField rename to it from one, on its leaf"
            + " where it has one"
            + oneof
                .map(
                    name ->
                        "; the members of the oneof '"
                            + name
                            + "' take one component named '"
                            + name
                            + "', a sealed interface with a record named after each member")
                .orElse("")
            + ".");
  }

  /**
   * Emits the update a {@code FieldMask} drives: {@code updateFrom(Wire, FieldMask) :
   * Edits.Accumulated<Domain>}. Each component a field maps is edited when the mask names that
   * field, or {@code *}, which names them all, and parses as its dense leg does ({@link
   * #legValue}); a component mapping a oneof is edited when the mask names any member. A path that
   * names no field is a located failure, and so is a nested path, which reaches into a field. The
   * edits fold over the same {@code Components} record the sparse tier writes, so the domain is
   * constructed once, from the values the update ends on.
   */
  private void writeMaskedUpdateImpl(
      TypeElement spec,
      TypeElement domain,
      DeclaredType domainDeclared,
      WireShape wire,
      List<Correspondence> comps) {
    ClassName specName = ClassName.get(spec);
    ClassName implName = implClassName(spec);
    TypeElement fieldMask = processingEnv.getElementUtils().getTypeElement(FIELD_MASK);
    if (!checkNoEmittedCollisions(
        spec,
        "a FieldMask update",
        List.of(EmittedMember.of("updateFrom", wire.element().asType(), fieldMask.asType())))) {
      return;
    }
    TypeName domainName = TypeName.get(domain.asType());
    ClassName componentsClass = implName.nestedClass("Components");
    // One edit per component: a oneof's arms read their component once, as its first arm, and a
    // derived field fills a field the domain computes, which the update leaves alone.
    List<Correspondence> edited =
        comps.stream()
            .filter(MappingProcessor::leads)
            .filter(c -> c.kind() != Kind.DERIVED)
            .toList();
    List<String> written =
        domain.getRecordComponents().stream()
            .map(component -> component.getSimpleName().toString())
            .filter(name -> edited.stream().anyMatch(c -> c.name().equals(name)))
            .toList();
    CodeBlock.Builder body =
        CodeBlock.builder()
            .addStatement("$T.requireNonNull(wire, $S)", OBJECTS, "wire must not be null")
            .addStatement("$T.requireNonNull(mask, $S)", OBJECTS, "mask must not be null")
            .addStatement("$T<$T> paths = mask.getPathsList()", List.class, String.class)
            .addStatement("boolean all = paths.contains($S)", "*")
            .addStatement(
                "$T<$T<$T>> edits = new $T<>()",
                List.class,
                FALLIBLE_EDIT,
                componentsClass,
                ArrayList.class)
            // A path named twice fails once.
            .beginControlFlow("for ($T path : paths.stream().distinct().toList())", String.class)
            .beginControlFlow("if (!path.equals($S) && !hkj$$FIELDS.contains(path))", "*")
            .addStatement(
                "edits.add(new $T.Parsed<$T>($T.invalidNel($T.of(path.contains($S) ? $S :"
                    + " hkj$$ONEOFS.getOrDefault(path, $S)))).at(path))",
                FALLIBLE_EDIT,
                componentsClass,
                VALIDATED,
                FIELD_ERROR,
                ".",
                "nested paths are not supported yet",
                "names no field of " + wire.element().getSimpleName())
            .endControlFlow()
            .endControlFlow();
    for (Correspondence c : edited) {
      // The parser reads the wire by name, so its parameter goes unused. It is named, not '_',
      // which javac accepts from Java 22, so the Impl compiles from Java 16 as the others do.
      body.addStatement(
          "edits.add($T.parseIfPresent($L, $L ? wire : null, hkj$$ignored -> $L).at($S))",
          EDIT,
          // A message holds no array and no IdentityHashMap, so no copy a leg makes from one can
          // be written into, and every source the update is applied to can share it.
          setterExpr(componentsClass, written, c.name(), null, CodeBlock.of("v")),
          masked(c),
          asComponent(
              legValue(
                  processingEnv.getTypeUtils(),
                  processingEnv.getElementUtils(),
                  c,
                  wireRead(
                      processingEnv.getTypeUtils(),
                      processingEnv.getElementUtils(),
                      wire,
                      c.wireName()),
                  wireType(wire, c),
                  guardedRead(c, wire),
                  implName.packageName()),
              c,
              domainDeclared,
              domain,
              implName.packageName()),
          c.name());
    }
    body.addStatement(
        "return $T.<$T, $T>accumulate($L, edits)",
        EDITS,
        domainName,
        componentsClass,
        componentsLens(domainName, componentsClass, domain, written));
    MethodSpec updateFrom =
        MethodSpec.methodBuilder("updateFrom")
            .addAnnotations(pairSuppression(domainDeclared, wire, comps))
            .addModifiers(Modifier.PUBLIC)
            .returns(ParameterizedTypeName.get(ACCUMULATED, domainName))
            .addParameter(TypeName.get(wire.element().asType()), "wire")
            .addParameter(ClassName.get(fieldMask), "mask")
            .addJavadoc(
                "Applies the fields of {@code wire} that {@code mask} names, or every field for"
                    + " {@code *}: each parses as {@code parse} would parse it, so a named field"
                    + " left unset clears or fails its component, and a component no named field"
                    + " maps is left unchanged. An empty mask names no field. A path naming no"
                    + " field, a oneof or a nested field is a located failure. The domain is"
                    + " constructed once, from the values the update ends on.\n")
            .addCode(body.build())
            .build();
    // Each field's path, read from the message's descriptor where it carries one, so the name is
    // exactly the one its .proto file declares; a lite message's is read from its Java names.
    ClassName message = ClassName.get(wire.element());
    boolean described = described(wire.element());
    List<FieldSpec> pathFields =
        wire.components().stream()
            .map(
                component -> {
                  WireShape.MessageField field = component.field().orElseThrow();
                  return FieldSpec.builder(
                          String.class,
                          pathOf(component.name()),
                          Modifier.PRIVATE,
                          Modifier.STATIC,
                          Modifier.FINAL)
                      .initializer(
                          field
                              .number()
                              .filter(_ -> described)
                              .map(
                                  number ->
                                      CodeBlock.of(
                                          "$T.getDescriptor().findFieldByNumber($T.$L).getName()",
                                          message,
                                          message,
                                          number))
                              .orElseGet(() -> CodeBlock.of("$S", field.protoName())))
                      .build();
                })
            .toList();
    FieldSpec fields =
        FieldSpec.builder(
                ParameterizedTypeName.get(Set.class, String.class),
                "hkj$FIELDS",
                Modifier.PRIVATE,
                Modifier.STATIC,
                Modifier.FINAL)
            .initializer(
                "$T.of($L)",
                Set.class,
                wire.components().stream()
                    .map(component -> CodeBlock.of("$L", pathOf(component.name())))
                    .collect(CodeBlock.joining(", ")))
            .build();
    // A oneof's name is no path, as protobuf's FieldMask rules have it: its members are.
    Map<String, List<WireShape.WireComponent>> oneofMembers = new LinkedHashMap<>();
    wire.components()
        .forEach(
            component ->
                component
                    .field()
                    .flatMap(WireShape.MessageField::oneof)
                    .ifPresent(
                        membership ->
                            oneofMembers
                                .computeIfAbsent(membership.oneof(), _ -> new ArrayList<>())
                                .add(component)));
    FieldSpec oneofPaths =
        FieldSpec.builder(
                ParameterizedTypeName.get(Map.class, String.class, String.class),
                "hkj$ONEOFS",
                Modifier.PRIVATE,
                Modifier.STATIC,
                Modifier.FINAL)
            .initializer(
                "$T.ofEntries($L)",
                Map.class,
                oneofMembers.values().stream()
                    .map(
                        members -> {
                          WireShape.MessageField first = members.getFirst().field().orElseThrow();
                          CodeBlock name =
                              first
                                  .number()
                                  .filter(_ -> described)
                                  .map(
                                      number ->
                                          CodeBlock.of(
                                              "$T.getDescriptor().findFieldByNumber($T.$L)"
                                                  + ".getContainingOneof().getName()",
                                              message,
                                              message,
                                              number))
                                  .orElseGet(
                                      () ->
                                          CodeBlock.of(
                                              "$S", oneofPath(first.oneof().orElseThrow())));
                          return CodeBlock.of(
                              "$T.entry($L, $S + $T.of($L))",
                              Map.class,
                              name,
                              "names a oneof, not a field: name one of its members ",
                              List.class,
                              members.stream()
                                  .map(member -> CodeBlock.of("$L", pathOf(member.name())))
                                  .collect(CodeBlock.joining(", ")));
                        })
                    .collect(CodeBlock.joining(", ")))
            .build();
    TypeSpec.Builder implBuilder =
        implSkeleton(
                spec,
                implName,
                specName,
                "Generated FieldMask update for {@link $T}: applies the fields a mask names into an"
                    + " {@code Edits.Accumulated<Domain>}.\n",
                List.of(),
                pairUses(domainDeclared, wire.element().asType(), wire, comps))
            .addFields(pathFields)
            .addField(fields)
            .addField(oneofPaths)
            .addMethod(updateFrom)
            .addType(componentsRecord(domainDeclared, written, implName.packageName()));
    addMarkerStubs(implBuilder, spec);
    leafCache.addOverrides(processingEnv, implBuilder, spec, specName, specMembers(spec));
    addReadHelpers(implBuilder, comps, wire, marks(spec));
    writeFile(spec, specName.packageName(), implBuilder.build());
  }

  /**
   * When a {@code FieldMask} update edits {@code c}'s component: when the mask names its field, or
   * every field. A component mapping a oneof takes the member the message holds, so the mask must
   * name that member; a message holding none clears the component when the mask names any member.
   */
  private static CodeBlock masked(Correspondence c) {
    if (c.kind() != Kind.ONEOF) {
      return CodeBlock.of("all || paths.contains($L)", pathOf(c.wireName()));
    }
    CodeBlock.Builder held =
        CodeBlock.builder().add("all || switch (wire.$L()) {\n$>", c.oneof().caseGetter());
    for (OneofArm arm : c.oneof().arms()) {
      held.add("case $L -> paths.contains($L);\n", arm.constant(), pathOf(arm.member()));
    }
    return held.add(
            "default -> $L;\n$<}",
            c.oneof().arms().stream()
                .map(arm -> CodeBlock.of("paths.contains($L)", pathOf(arm.member())))
                .collect(CodeBlock.joining(" || ")))
        .build();
  }

  /** The constant of a {@code FieldMask} update's Impl holding the path naming {@code field}. */
  private static String pathOf(String field) {
    return "hkj$path$" + field;
  }

  /**
   * Whether a message carries its descriptor, which names each field exactly as its {@code .proto}
   * file does: a full runtime's message declares a static {@code getDescriptor()}, and a lite one,
   * which keeps no names, declares none.
   */
  private static boolean described(TypeElement message) {
    return ElementFilter.methodsIn(message.getEnclosedElements()).stream()
        .anyMatch(
            method ->
                method.getModifiers().contains(Modifier.STATIC)
                    && method.getSimpleName().contentEquals("getDescriptor"));
  }

  /**
   * A oneof's name in its {@code .proto} file, as a path would give it: from its constant naming no
   * member, which protoc writes as the name in upper case followed by {@code _NOT_SET}, and its
   * Java name.
   */
  private static String oneofPath(WireShape.OneofMember membership) {
    return BeanPropertyAnalyser.protoName(
        membership.unset().replaceFirst("_?NOT_?SET$", ""), membership.oneof());
  }

  /**
   * A record wire on an UpdateSpec: records cannot express an absent (null-as-not-provided) field.
   */
  private void reportRecordWireOnUpdate(TypeElement spec, TypeElement domain, TypeElement wire) {
    Diagnostics.error(
        processingEnv.getMessager(),
        spec,
        TAG,
        "the wire '"
            + wire.getSimpleName()
            + "' is a record, which a sparse UpdateSpec cannot map.",
        "Sparse PATCH reads null as 'not provided, leave unchanged', but a record component is"
            + " always present, so absence is inexpressible.",
        "Use a bean-shaped PATCH DTO (wrapper-typed getters/setters), or a full MappingSpec<"
            + domain.getSimpleName()
            + ", "
            + wire.getSimpleName()
            + "> if you meant a total mapping.");
  }

  /**
   * A primitive wire property is always present, so it can never carry the null-as-absent signal.
   */
  private void reportPrimitiveProperty(TypeElement spec, WireShape.WireComponent property) {
    Diagnostics.error(
        processingEnv.getMessager(),
        spec,
        TAG,
        "the wire property '" + property.name() + "' is primitive and can never be absent.",
        "An all-absent PATCH body must fold to the identity update, but a primitive property always"
            + " carries a value (its default), so its 'absent' state cannot be distinguished.",
        "Declare '"
            + property.name()
            + "' on the PATCH DTO as "
            + ProcessorUtils.qualifiedTypeName(boxed(property.type()))
            + ".");
  }

  /**
   * A wire property with no domain component to write into (one-sided coverage still requires one).
   */
  private void reportDanglingWireProperty(
      TypeElement spec, TypeElement domain, WireShape.WireComponent property) {
    Diagnostics.error(
        processingEnv.getMessager(),
        spec,
        TAG,
        "the wire property '"
            + property.name()
            + "' names no component of "
            + domain.getSimpleName()
            + ".",
        "A sparse update writes each present wire property into a domain component; there is no"
            + " build step for a derived field to feed. Found on "
            + domain.getSimpleName()
            + ": "
            + wireNames(domain.getRecordComponents())
            + ".",
        "Add a @MapField rename to a domain component, on its leaf where it has one, or remove"
            + " the property.");
  }

  /**
   * A domain {@code Optional<T>} component bridged from a non-Optional wire property under
   * sparseness: null already means absent, so "set to empty" is inexpressible (a plain property has
   * only null and a value, one state short of JSON Merge Patch's three). The remedy names the wire
   * property's own type, so an element leaf the author already has lifts over the Optional instead
   * of being bypassed by an identity match. An Optional-typed wire property never lands here — it
   * patches by identity or elementwise through an element leaf, and leafless it reaches the
   * no-update-source diagnostic instead.
   */
  private void reportOptionalBridge(
      TypeElement spec,
      TypeElement domain,
      WireShape.WireComponent property,
      RecordComponentElement domainComp) {
    Diagnostics.error(
        processingEnv.getMessager(),
        spec,
        TAG,
        "the wire property '"
            + property.name()
            + "' bridges the domain Optional component "
            + domain.getSimpleName()
            + "."
            + domainComp.getSimpleName()
            + " ("
            + ProcessorUtils.qualifiedTypeName(domainComp.asType())
            + "), which a sparse update cannot express.",
        "Under null-as-absent a null property means 'leave unchanged', so a plain property has no"
            + " state left to set the component to an empty Optional.",
        "Declare '"
            + property.name()
            + "' as Optional<"
            + ProcessorUtils.qualifiedTypeName(property.type())
            + "> with the field defaulting to null, not Optional.empty(), which would read every"
            + " omitted property as a clear: null then leaves the component unchanged, and a present"
            + " empty Optional sets it empty.");
  }

  /** Two wire properties resolve to the same domain component (a same-named one and a rename). */
  private void reportDuplicateDomainTarget(
      TypeElement spec, TypeElement domain, String domainName, String first, String second) {
    Diagnostics.error(
        processingEnv.getMessager(),
        spec,
        TAG,
        "the wire properties '"
            + first
            + "' and '"
            + second
            + "' both write "
            + domain.getSimpleName()
            + "."
            + domainName
            + ".",
        "Each domain component takes at most one wire source, or the update would write the slot"
            + " twice (last write wins).",
        "Point the @MapField rename at a distinct component, or drop one of the properties.");
  }

  /**
   * A wire property matches a domain component by name but neither by type, through a leaf, nor
   * through a spec serving a parse; a spec that maps the pair without one is named, as a dense
   * lookup names it.
   */
  private void reportNoUpdateSource(
      TypeElement spec,
      List<RegisteredSpec> registry,
      TypeElement domain,
      WireShape wire,
      WireShape.WireComponent property,
      RecordComponentElement domainComp) {
    // An element leaf may delegate to a nested Impl, so a one-directional one is named over the
    // pair such a leaf is offered over.
    LeafOffer offer =
        leafOffer(
            spec, domainComp.getSimpleName().toString(), property.type(), domainComp.asType());
    Diagnostics.error(
        processingEnv.getMessager(),
        spec,
        TAG,
        "the wire property '"
            + property.name()
            + "' ("
            + ProcessorUtils.qualifiedTypeName(property.type())
            + ") cannot be written into "
            + domain.getSimpleName()
            + "."
            + domainComp.getSimpleName()
            + " ("
            + ProcessorUtils.qualifiedTypeName(domainComp.asType())
            + ").",
        "A sparse update writes a present property by identity (same type, or a wrapper of a"
            + " primitive component), through a leaf named after the domain component, or — for a"
            + " pair declared as exactly List, Set, an array, Optional or Map — through an"
            + " element leaf lifted"
            + " over the container."
            + leafNearMissHint(
                spec, domainComp.getSimpleName().toString(), property.type(), domainComp.asType())
            + (domainComp.asType().getKind().isPrimitive() ? PRIMITIVE_REASON : "")
            + unusableSpecHint(
                spec,
                registry,
                offer.wire(),
                offer.domain(),
                Need.PARSE,
                "be nested in a sparse update, which parses what it reads"),
        domainComp.asType().getKind().isPrimitive()
            ? primitiveUpdateFix(spec, domain, wire, property, domainComp, property.type())
            : updateLeafSuggestion(
                spec,
                domainComp.getSimpleName().toString(),
                property.name(),
                property.type(),
                domainComp.asType()));
  }

  /**
   * The sparse fix for a primitive domain component, which no leaf can target ({@link
   * #PRIMITIVE_REASON}). The property cannot be primitive either, since a PATCH property must be
   * able to be absent; its wrapper, though, writes straight into the component, and a {@code
   * JsonNullable} property holding the wrapper does too. Otherwise the component becomes the
   * wrapper and a leaf converts {@code value}, the property's own type or the type its holder
   * carries, into that.
   */
  private String primitiveUpdateFix(
      TypeElement spec,
      TypeElement domain,
      WireShape wire,
      WireShape.WireComponent property,
      RecordComponentElement domainComp,
      TypeMirror value) {
    String name = domainComp.getSimpleName().toString();
    TypeMirror wrapper = boxed(domainComp.asType());
    ExecutableElement leaf = findLeaf(spec, name, value, wrapper);
    String leafDeclaration =
        "a leaf '"
            + keptAnnotations(spec, name, property.name())
            + "default ValidatedPrism<"
            + ProcessorUtils.qualifiedTypeName(value)
            + ", "
            + ProcessorUtils.qualifiedTypeName(wrapper)
            + "> "
            + name
            + "()'";
    return "Declare '"
        + property.name()
        + "' on '"
        + wire.element().getSimpleName()
        + "' as "
        + (BeanPropertyAnalyser.isJsonNullable(property.type())
            ? BeanPropertyAnalyser.JSON_NULLABLE
                + "<"
                + ProcessorUtils.qualifiedTypeName(wrapper)
                + ">"
            : ProcessorUtils.qualifiedTypeName(wrapper))
        + ", which a sparse update writes straight into the "
        + ProcessorUtils.qualifiedTypeName(domainComp.asType())
        + " component, or declare '"
        + domain.getSimpleName()
        + "."
        + name
        + "' as "
        + ProcessorUtils.qualifiedTypeName(wrapper)
        + (leaf != null
            ? ", which the leaf '" + leaf.getSimpleName() + "()' then converts."
            : sameNamedMember(spec, name)
                    .map(existing -> " and replace " + placeOf(existing, spec) + " with ")
                    .orElse(" and add ")
                + leafDeclaration
                + ".");
  }

  /**
   * The fix line for {@link #reportNoUpdateSource} and {@link #reportNoSentSource}, over the pair
   * the property's value and the component make: for a container pair the element leaf comes first
   * (the shared-vocabulary form, lifted over the container), with the whole-container leaf as the
   * more specific alternative; scalar pairs keep the whole-component suggestion. The element pair
   * is {@link #liftedPair}'s, so the sparse tier offers the leaf the dense tiers offer.
   */
  private String updateLeafSuggestion(
      TypeElement spec, String name, String wireName, TypeMirror wireType, TypeMirror domainType) {
    TypeMirror[] lifted = liftedPair(spec, name, wireType, domainType);
    // A same-named default method is the near miss the why names, which a leaf replaces; so is a
    // rename marker, whose rename the leaf then carries.
    String declare =
        sameNamedMember(spec, name)
            .map(existing -> "Replace " + placeOf(existing, spec) + " with ")
            .orElse("Declare ");
    String rename = keptAnnotations(spec, name, wireName);
    if (lifted != null) {
      return declare
          + "an element leaf '"
          + rename
          + "default ValidatedPrism<"
          + ProcessorUtils.qualifiedTypeName(lifted[0])
          + ", "
          + ProcessorUtils.qualifiedTypeName(lifted[1])
          + "> "
          + name
          + "()' (lifted over the container; it may delegate to a nested Impl's"
          + " asValidatedPrism()), a whole-container leaf '"
          + rename
          + "default ValidatedPrism<"
          + ProcessorUtils.qualifiedTypeName(wireType)
          + ", "
          + ProcessorUtils.qualifiedTypeName(domainType)
          + "> "
          + name
          + "()', or align the types.";
    }
    return declare
        + "a leaf '"
        + rename
        + "default ValidatedPrism<"
        + ProcessorUtils.qualifiedTypeName(wireType)
        + ", "
        + ProcessorUtils.qualifiedTypeName(domainType)
        + "> "
        + name
        + "()', or align the types.";
  }

  /**
   * Emits the sparse-update Impl: a single {@code updateFrom(Wire) : Edits.Accumulated<Domain>}
   * that folds each present wire property into an {@code Update}. Identity edits use {@code
   * Edit.setIfPresent} against an inline {@code Setter}; validated edits use {@code
   * Edit.parseIfPresent(...).at(name)} with the parse method their {@link Kind} selects ({@code
   * parse}, element-lifted {@code parseAll}/{@code parseValues}, the element-of-Optional lambda, or
   * the identity-container null scan), so a present-but-invalid value accumulates a located {@code
   * FieldError} — {@code phones.1: ...} for a bad second element. No {@code build}/{@code
   * parse}/{@code as*} tier is emitted. A {@code JsonNullable} property's edit reads the holder
   * through {@code hkj$sent}, which answers {@code null} while it is {@code undefined()}, and
   * parses a sent value in a lambda over the holder with the leg the dense tiers give a plain
   * property of the type it holds ({@link #legValue}).
   *
   * <p>The setters write onto a private {@link #componentsRecord Components} record carrying the
   * domain components the PATCH can write, with no check of its own, and {@code
   * Edits.accumulate(focus, ...)} constructs the domain once from the final values. A domain
   * constructor checking its fields against each other then sees only the values the PATCH ends on,
   * never one field set before the next, and a refusal of those is an {@code Invalid} from {@code
   * apply} rather than an exception.
   */
  private void writeUpdateImpl(
      TypeElement spec,
      TypeElement domain,
      DeclaredType domainDeclared,
      WireShape wire,
      List<UpdateEdit> edits) {
    ClassName specName = ClassName.get(spec);
    ClassName implName = implClassName(spec);
    TypeName wireName = TypeName.get(wire.element().asType());

    if (!checkNoEmittedCollisions(
        spec,
        "a sparse update",
        List.of(EmittedMember.of("updateFrom", wire.element().asType())))) {
      return;
    }

    TypeName domainName = TypeName.get(domain.asType());
    TypeName accumulatedReturn = ParameterizedTypeName.get(ACCUMULATED, domainName);
    ClassName componentsClass = implName.nestedClass("Components");
    // The components the PATCH can write, in the domain's declaration order.
    List<String> written =
        domain.getRecordComponents().stream()
            .map(component -> component.getSimpleName().toString())
            .filter(name -> edits.stream().anyMatch(edit -> edit.domainName().equals(name)))
            .toList();
    boolean holders = edits.stream().anyMatch(UpdateEdit::holder);

    // The explicit type arguments give every edit its target type up front. Left to inference,
    // javac solves the edits together with the call, at a cost that grows much faster than their
    // number: a sixty-four-field PATCH took fifteen seconds to compile, and under a second with
    // them.
    CodeBlock.Builder call =
        CodeBlock.builder()
            .add(
                "return $T.<$T, $T>accumulate(\n    $L",
                EDITS,
                domainName,
                componentsClass,
                componentsLens(domainName, componentsClass, domain, written));
    // The copies the setters make on each apply, so that two sources one update is applied to
    // never share a container either result could write into.
    List<ContainerCopy> copiesOnApply = new ArrayList<>();
    for (UpdateEdit edit : edits) {
      call.add(",\n");
      TypeMirror componentType =
          componentType(domainDeclared, componentNamed(domain, edit.domainName()));
      TypeName focus =
          typedFocus(
              processingEnv.getTypeUtils(),
              processingEnv.getElementUtils(),
              edit,
              componentType,
              implName.packageName());
      ContainerCopy onApply = perApply(edit, componentType);
      if (onApply != null) {
        copiesOnApply.add(onApply);
      }
      CodeBlock setter =
          setterExpr(
              componentsClass,
              written,
              edit.domainName(),
              focus,
              appliedValue(
                  processingEnv.getTypeUtils(),
                  processingEnv.getElementUtils(),
                  onApply,
                  componentType,
                  implName));
      // A present value is written as a copy, so the patched domain shares nothing with the wire;
      // a JsonNullable holder is present once sent, which hkj$sent says, and its value is copied as
      // it parses.
      CodeBlock read =
          edit.holder()
              ? CodeBlock.of(
                  "hkj$$sent($L)",
                  wireRead(
                      processingEnv.getTypeUtils(),
                      processingEnv.getElementUtils(),
                      wire,
                      edit.wireName()))
              : ContainerCopy.through(
                  processingEnv.getTypeUtils(),
                  processingEnv.getElementUtils(),
                  edit.copy(),
                  wireType(wire, edit.wireName()),
                  implName.packageName(),
                  wireRead(
                      processingEnv.getTypeUtils(),
                      processingEnv.getElementUtils(),
                      wire,
                      edit.wireName()),
                  SCAN_SCOPE);
      if (edit.held() != null) {
        call.add(
            "    $T.parseIfPresent($L, $L, $L -> $L).at($S)",
            EDIT,
            setter,
            read,
            heldParameter(
                processingEnv.getTypeUtils(),
                processingEnv.getElementUtils(),
                edit,
                wire,
                implName.packageName()),
            asComponent(
                legValue(
                    processingEnv.getTypeUtils(),
                    processingEnv.getElementUtils(),
                    edit.held(),
                    CodeBlock.of("hkj$$held.get()"),
                    heldType(wireType(wire, edit.held())),
                    guardedRead(edit.held(), wire),
                    implName.packageName()),
                edit.held(),
                domainDeclared,
                domain,
                implName.packageName()),
            edit.domainName());
      } else if (edit.parsed()) {
        CodeBlock parser =
            switch (edit.kind()) {
              case OPTIONAL -> elementOfOptionalParser(edit.prism());
              // An identity edit parses only through its null scan, in a lambda where its setter
              // is given the focus, which the lambda then takes as its result.
              case IDENTITY ->
                  focus == null
                      ? edit.scan().asFunction(implName, SCAN_SCOPE)
                      : edit.scan().asLambda(SCAN_SCOPE);
              // LEAF and the container kinds, through the call the dense leg makes; OPTIONAL_BRIDGE
              // reaches a sparse edit only as a JsonNullable's sent value, which parses above,
              // DERIVED never does, ONEOF is found only on a message, whose update is a
              // FieldMask's, and the Kind-canary test forces a deliberate arm here before any new
              // Kind can reach this switch.
              default ->
                  parseCall(
                          edit.kind(),
                          edit.prism(),
                          edit.domainElement(),
                          edit.valuePrism(),
                          edit.scan(),
                          edit.keysNarrowed())
                      .asFunction();
            };
        call.add(
            "    $T.parseIfPresent($L, $L, $L).at($S)",
            EDIT,
            setter,
            read,
            parser,
            edit.domainName());
      } else {
        call.add("    $T.setIfPresent($L, $L)", EDIT, setter, read);
      }
    }
    call.add(")");

    // The element types the edits' lambdas infer, which both the method's raw types and the class's
    // deprecation are asked of.
    List<TypeMirror> inferredTypes =
        Stream.concat(
                edits.stream().flatMap(edit -> inferred(edit.valueScan(), edit.valueCopy())),
                copiesOnApply.stream().flatMap(ContainerCopy::inferred))
            .toList();
    MethodSpec updateFrom =
        MethodSpec.methodBuilder("updateFrom")
            // A sparse spec never flattens a group (checkNoFlattened).
            .addAnnotations(
                pairSuppression(domainDeclared, wire, List.of(), inferredTypes.stream()))
            .addModifiers(Modifier.PUBLIC)
            .returns(accumulatedReturn)
            .addParameter(wireName, "wire")
            .addJavadoc(
                "Folds the present (non-null) properties of {@code wire} into an update: an absent"
                    + " property leaves the domain unchanged, a present one is set (or parsed"
                    + " through its leaf) and located on failure. The domain is constructed once,"
                    + " from the values the update ends on.$L$L\n",
                holders
                    ? " A {@code JsonNullable} property is the exception: it is present once sent,"
                        + " even as null, and absent while it is null or {@code undefined()}."
                    : "",
                copiesOnApply.isEmpty()
                    ? ""
                    : " Each apply copies again an array or {@code IdentityHashMap} the update's"
                        + " own copies made, so no two results of one update share it.")
            .addStatement("$T.requireNonNull(wire, $S)", OBJECTS, "wire must not be null")
            .addStatement("$L", call.build())
            .build();

    TypeSpec.Builder implBuilder =
        implSkeleton(
                spec,
                implName,
                specName,
                "Generated sparse PATCH write-back for {@link $T}: folds the present wire fields into"
                    + " an {@code Edits.Accumulated<Domain>}.\n",
                List.of(),
                pairUses(
                    domainDeclared,
                    wire.element().asType(),
                    wire,
                    List.of(),
                    inferredTypes.stream()))
            .addMethod(updateFrom)
            .addType(componentsRecord(domainDeclared, written, implName.packageName()));
    addMarkerStubs(implBuilder, spec);
    leafCache.addOverrides(processingEnv, implBuilder, spec, specName, specMembers(spec));
    NullnessMarks marks = marks(spec);
    if (holders) {
      implBuilder.addMethod(
          sentHelper(
              ClassName.get(
                  processingEnv
                      .getElementUtils()
                      .getTypeElement(BeanPropertyAnalyser.JSON_NULLABLE)),
              marks));
    }
    if (edits.stream().anyMatch(edit -> edit.held() != null && usesIfPresent(edit.held(), wire))) {
      implBuilder.addMethod(ifPresentHelper(marks));
    }
    if (edits.stream().anyMatch(UpdateEdit::parsesPresent)) {
      implBuilder.addMethod(parsePresentHelper(marks));
    }
    implBuilder.addMethods(
        NullScan.helpers(
            edits.stream().map(UpdateEdit::valueScan).filter(Objects::nonNull), marks));
    if (edits.stream().anyMatch(UpdateEdit::scansLiftedKeys)) {
      implBuilder.addMethod(NullScan.keysScannedHelper(marks));
    }
    implBuilder.addMethods(
        ContainerCopy.helpers(
            Stream.concat(
                edits.stream().map(UpdateEdit::valueCopy).filter(Objects::nonNull),
                copiesOnApply.stream()),
            marks));
    writeFile(spec, specName.packageName(), implBuilder.build());
  }

  /**
   * The {@code hkj$sent} read a {@code JsonNullable} property's edit takes: the holder when the
   * client sent the field, as {@code null} or a value, and {@code null} when it left the field out,
   * which binds {@code undefined()}, or the bean holds no holder at all. {@code parseIfPresent}
   * reads that {@code null} as absent and leaves the component unchanged. It is generic in the
   * holder's own type, so a raw or wildcard holder passes without an unchecked conversion. Where
   * the marks are written, it takes the holder declared {@code @Nullable}, for a bean that holds
   * none, and answers {@code @Nullable}, for a field the client left out.
   */
  private static MethodSpec sentHelper(ClassName jsonNullable, NullnessMarks marks) {
    TypeVariableName holder =
        TypeVariableName.get(
            "H", ParameterizedTypeName.get(jsonNullable, WildcardTypeName.subtypeOf(Object.class)));
    return MethodSpec.methodBuilder("hkj$sent")
        .addModifiers(Modifier.PRIVATE, Modifier.STATIC)
        .addTypeVariable(holder)
        .returns(marks.nullable(holder))
        .addParameter(marks.nullable(holder), "holder")
        .addJavadoc(
            "The holder when its field was sent, as null or a value; null when it was left out.\n")
        .addStatement("return holder != null && holder.isPresent() ? holder : null")
        .build();
  }

  /**
   * An inline {@code Setter.fromGetSet(Components::comp, (c, v) -> new Components(...))} focusing
   * one component of the sparse update's {@link #componentsRecord Components} record: the getter is
   * the component accessor, and the writer rebuilds the record positionally with the focused slot
   * taken as {@code value}: {@code v}, or the copy each apply makes of it ({@link #appliedValue}).
   * Type inference fixes the focus type, so no explicit generics are needed (a wrapper {@code v}
   * auto-unboxes into a primitive slot), except where {@code focus} names it ({@link #typedFocus}).
   */
  private static CodeBlock setterExpr(
      ClassName componentsClass,
      List<String> written,
      String focusedName,
      TypeName focus,
      CodeBlock value) {
    CodeBlock writer = newComponents(componentsClass, written, "c", focusedName, value);
    return focus == null
        ? CodeBlock.of(
            "$T.fromGetSet($T::$L, (c, v) -> $L)", SETTER, componentsClass, focusedName, writer)
        : CodeBlock.of(
            "$T.<$T, $T>fromGetSet($T::$L, (c, v) -> $L)",
            SETTER,
            componentsClass,
            focus,
            componentsClass,
            focusedName,
            writer);
  }

  /**
   * The focus type a sparse identity edit's setter is given, where the edit scans an array whose
   * elements may be null: the array's helper takes its element type from the array it is handed,
   * and a nullness checker infers the setter's focus without that element's nullness, so the two
   * would disagree. Given the focus, the scan rides in a lambda, which takes the focus as its
   * result; a {@code JsonNullable} holder's sent value parses in one already. Null for every other
   * edit. A sparse update takes no generic domain, so the focus names no type variable.
   *
   * @param types the round's type utilities, which read a class value against its member's bound
   * @param elements the round's element utilities, which read a deprecation
   * @param edit the edit
   * @param type the focus as the {@link #componentsRecord Components} record declares it
   * @param targetPackage the package the generated class is written into
   * @return the focus to name, or null
   */
  private static TypeName typedFocus(
      Types types, Elements elements, UpdateEdit edit, TypeMirror type, String targetPackage) {
    NullScan scan = edit.valueScan();
    return edit.kind() == Kind.IDENTITY
            && scan != null
            && scan.shape() == NullScan.Shape.ARRAY
            && NullableAnnotations.hasNullableTypeArgument(type)
        ? ProcessorUtils.typeNameOf(types, elements, type, targetPackage)
        : null;
  }

  /**
   * {@code v} as a sparse edit's setter writes it on each apply: as it is, or through {@code
   * onApply}, the copy {@link #perApply} answers. Where a type inside the component is declared
   * nullable, the copy writes that type out ({@link NullableArgumentCast#named}), since a nullness
   * checker reads the setter's own parameter without it.
   */
  private static CodeBlock appliedValue(
      Types types, Elements elements, ContainerCopy onApply, TypeMirror type, ClassName implName) {
    return onApply == null
        ? CodeBlock.of("v")
        : ContainerCopy.again(
            types,
            elements,
            onApply,
            CodeBlock.of("v"),
            SETTER_SCOPE,
            implName,
            NullableArgumentCast.named(types, elements, type, implName.packageName()));
  }

  /**
   * The copy a sparse edit's setter makes on each apply of the value the edit holds, so that two
   * sources one update is applied to never share a container either result could write into: an
   * array, at any depth, an {@code IdentityHashMap}, and any container holding one ({@link
   * ContainerCopy#perApply}). The edit parsed its value once, when {@code updateFrom} read the
   * wire, and every apply writes that one value, so each copies what the edit's own leg made: an
   * identity copy, an element-lifted array or map, which {@code parse} builds around the leaf's
   * values, the copied values of a {@code @MapKey} map, and a bridge's present value inside its
   * {@code Optional}, a wildcard's included ({@link ContainerCopy#optional}). Null where the value
   * holds nothing writable that the leg made: what a leaf returns is the leaf's own, a lifted list,
   * set or {@code Optional} is unmodifiable, and so is the map {@code parseEntries} builds.
   *
   * @param edit the edit
   * @param type the domain component the edit writes
   * @return the copy each apply makes, or null
   */
  private static ContainerCopy perApply(UpdateEdit edit, TypeMirror type) {
    return edit.held() == null
        ? perApply(edit.kind(), edit.copy(), null, type)
        : perApply(edit.held().kind(), edit.held().copy(), edit.held().present(), type);
  }

  private static ContainerCopy perApply(
      Kind kind, ContainerCopy copy, Correspondence present, TypeMirror type) {
    return switch (kind) {
      case IDENTITY -> copy == null ? null : copy.perApply();
      case ARRAY, MAP -> ContainerCopy.level(type).perApply();
      case MAP_KEYS -> copy == null ? null : copy.perApplyAroundValues();
      case OPTIONAL_BRIDGE -> {
        // A bridged Optional always names what it holds (bridgedArgument), and its present value
        // resolves against a wildcard's bound, which is the type that value's copy is made at.
        TypeMirror element = ((DeclaredType) type).getTypeArguments().getFirst();
        ContainerCopy inside =
            perApply(
                present.kind(),
                present.copy(),
                present.present(),
                ProcessorUtils.resolveWildcard(element));
        yield inside == null ? null : ContainerCopy.optional(inside, element);
      }
      // A leaf's own value, a lifted list, set or Optional and parseEntries' map are the leaf's
      // or unmodifiable; DERIVED and ONEOF reach no sparse edit.
      case LEAF, ELEMENTS, OPTIONAL, MAP_ENTRIES, DERIVED, ONEOF -> null;
    };
  }

  /**
   * The {@code Lens} from the domain to the sparse update's {@link #componentsRecord Components}
   * record, {@code Lens.of(d -> new Components(d.lo(), d.hi()), (d, c) -> new Range(c.lo(), c.hi(),
   * d.note()))}. Its setter is the update's one call to the domain's canonical constructor, and
   * reads a component the PATCH cannot write from the domain as it stands.
   */
  private static CodeBlock componentsLens(
      TypeName domainName, ClassName componentsClass, TypeElement domain, List<String> written) {
    CodeBlock args =
        domain.getRecordComponents().stream()
            .map(component -> component.getSimpleName().toString())
            .map(name -> CodeBlock.of("$L.$L()", written.contains(name) ? "c" : "d", name))
            .collect(CodeBlock.joining(", "));
    return CodeBlock.of(
        "$T.of(\n        d -> $L,\n        (d, c) -> new $T($L))",
        LENS,
        newComponents(componentsClass, written, "d", null, null),
        domainName,
        args);
  }

  /**
   * {@code new Components(d.lo(), d.hi())} over the {@code written} components read from {@code
   * source}, with the {@code focused} one (when not null) taken as {@code value}.
   */
  private static CodeBlock newComponents(
      ClassName componentsClass,
      List<String> written,
      String source,
      String focused,
      CodeBlock value) {
    return CodeBlock.of(
        "new $T($L)",
        componentsClass,
        written.stream()
            .map(name -> name.equals(focused) ? value : CodeBlock.of("$L.$L()", source, name))
            .collect(CodeBlock.joining(", ")));
  }

  /**
   * The sparse update's {@code Components} record: the domain components the PATCH can write, under
   * their own names and types and in declaration order, with no check of their own. The update's
   * setters write it, so they can pass through values the domain's constructor would refuse, and
   * the domain is constructed once, from the final ones.
   *
   * <p>A component the PATCH cannot write is left out, and the lens's setter reads it from the
   * domain as the per-field setters did, so its type is never written out: a deprecated type would
   * draw a warning there, and a package-private type in another package would not compile. A type
   * the record does write is one the update's setters already inferred, and it is answered for a
   * raw type as the update method is. Its type-use annotations are new names, though, so only those
   * the Impl's package can write cleanly are kept ({@link ProcessorUtils#typeNameOf(Types,
   * Elements, TypeMirror, String)}): a {@code @Nullable} survives, while one missing from the
   * classpath, out of reach or deprecated is left off.
   */
  private TypeSpec componentsRecord(
      DeclaredType domainDeclared, List<String> written, String implPackage) {
    TypeElement domain = (TypeElement) domainDeclared.asElement();
    List<TypeMirror> types = new ArrayList<>();
    MethodSpec.Builder canonical = MethodSpec.constructorBuilder();
    for (RecordComponentElement component : domain.getRecordComponents()) {
      String name = component.getSimpleName().toString();
      if (written.contains(name)) {
        TypeMirror type = componentType(domainDeclared, component);
        types.add(type);
        canonical.addParameter(
            ProcessorUtils.typeNameOf(
                processingEnv.getTypeUtils(), processingEnv.getElementUtils(), type, implPackage),
            name);
      }
    }
    // A nested type is its own class file, and a coverage tool reads the marker there.
    return TypeSpec.recordBuilder("Components")
        .addAnnotation(GENERATED)
        .addAnnotations(ProcessorUtils.rawTypesSuppression(types))
        .addModifiers(Modifier.PRIVATE)
        .addJavadoc(
            "The components of {@link $T} a PATCH can write, which {@code updateFrom}'s setters"
                + " write before the domain is constructed once.\n",
            ClassName.get(domain))
        .recordConstructor(canonical.build())
        .build();
  }

  /**
   * Wraps a record wire in a {@link WireShape}: accessor is the component name, positional build.
   */
  private WireShape recordWireShape(TypeElement wire, DeclaredType declared) {
    List<WireShape.WireComponent> components =
        wire.getRecordComponents().stream()
            .map(
                c ->
                    new WireShape.WireComponent(
                        c.getSimpleName().toString(),
                        componentType(declared, c),
                        Optional.of(c.getSimpleName().toString())))
            .toList();
    return new WireShape.RecordShape(wire, components);
  }

  // Package-visible for the Kind-canary test, which pins the constant list so a new kind must
  // choose its emission before it can land: writeUpdateImpl's parser switch and the default arms of
  // buildCall and parseCall, which bridgeValue routes every kind but IDENTITY through, would
  // otherwise give it a leaf's build and parse. So must it choose what build may hand it: the
  // default arms of reportedNullIntoBuild and reportNullableIntoLeg would read it as a leaf, and
  // reportedNullableElements's would check no element of it.
  enum Kind {
    // Same-typed components, copied by identity. One whose type names containers carries a
    // NullScan, so the located-null doctrine holds inside identity containers too, at every depth,
    // and is read and written through its ContainerCopy, so the two sides never share one.
    IDENTITY,
    LEAF,
    // An element-lifted List or Set. Both emit the same text: ValidatedPrism's parseAll and
    // buildAll are overloaded on the container, so the container's own type picks the form.
    ELEMENTS,
    // An element-lifted array. Its own kind, not ELEMENTS, because only it needs the array
    // constructor passed alongside: a generic array cannot be created without one.
    ARRAY,
    OPTIONAL,
    // A domain Optional<T> bridged to a nullable wire member T: empty <-> null/absent.
    OPTIONAL_BRIDGE,
    MAP,
    // A Map whose KEYS lift, values copied by identity (null-scanned and copied, like an identity
    // component's); and one where both sides lift. The receiver of both bulk forms is the key
    // prism, with the value prism riding as an argument.
    MAP_KEYS,
    MAP_ENTRIES,
    DERIVED,
    // A member of a protobuf-java oneof a sealed domain component maps: one correspondence per
    // member, each written when the component holds its variant, and read, all members at once,
    // by the one leg of the first.
    ONEOF
  }

  /**
   * The flattened domain component an inner correspondence belongs to: its name, its record type as
   * the domain instantiates it, and that record's element, whose constructors the group's own
   * constructor call resolves among. Membership is the one emission axis beside {@link Kind}; the
   * sparse tier never forms a group ({@code checkNoFlattened}) as the Kind canary makes it choose
   * an emission for each kind.
   *
   * <p>Every member of a group carries the one instance {@link Flattened#group()} made for it, and
   * the runs the parse ladder folds are found by comparing them. A mirror's {@code equals} is
   * identity, so a group built afresh for each member would leave every one of them a run of its
   * own.
   */
  private record Group(String name, TypeName type, TypeElement record) {}

  /**
   * A domain component that maps a protobuf-java message's oneof as a whole: its name, its type as
   * the domain declares it, a sealed interface or an {@code Optional} of one, that sealed
   * interface, whether the component is the {@code Optional}, the oneof's case getter, and an arm
   * for each member. Each member's {@code ONEOF} correspondence carries it, so the one leg that
   * parses the component switches over them all.
   */
  private record SealedOneof(
      String name,
      TypeMirror type,
      TypeMirror sealed,
      boolean optional,
      String caseGetter,
      List<OneofArm> arms) {

    SealedOneof {
      arms = List.copyOf(arms);
    }

    /** The private method of the Impl that parses the component, switching on the case getter. */
    String parser() {
      return "hkj$oneof$" + name;
    }
  }

  /**
   * One arm of a {@link SealedOneof}: the member, the case constant naming it and its getter, the
   * variant record it pairs with, and how the member's value becomes the variant, through the
   * variant's own spec ({@code resolution}), or else into the variant's one component ({@code
   * component}). The variant element is valid only in the round that classified it.
   */
  private record OneofArm(
      String member,
      String constant,
      String getter,
      TypeElement variant,
      PrismResolution resolution,
      String component) {

    /** The prism the arm's parse calls, or null where the member fills the one component. */
    CodeBlock prism() {
      return resolution.accessor();
    }
  }

  /**
   * A domain component named after a oneof of a protobuf-java message, before its arms are
   * resolved: its name and type, the sealed interface it holds, whether that is in an {@code
   * Optional}, and each member paired with the variant named after it.
   */
  private record OneofGroup(
      String name, TypeMirror type, TypeMirror sealed, boolean optional, List<OneofPair> pairs) {

    OneofGroup {
      pairs = List.copyOf(pairs);
    }
  }

  /** A oneof member, what the message says of its membership, and the variant it pairs with. */
  private record OneofPair(
      WireShape.WireComponent member, WireShape.OneofMember membership, TypeElement variant) {}

  /**
   * The domain components that map a oneof of a protobuf-java message whole, or null once one is
   * reported. A component maps a oneof when it is named after it; its type is then a sealed
   * interface, or an {@code Optional} of one, whose records each pair with the member named after
   * them, its Java name capitalised: {@code Locker} with {@code locker}, {@code PickupPoint} with
   * {@code pickup_point}, {@code XRay} with {@code x_ray}. The pairing is exact both ways, since
   * {@code build} writes each variant and {@code parse} reads each member, and a member the
   * component holds is filled by no other component. A wire that is no message has no oneofs, so it
   * has none.
   */
  private List<OneofGroup> collectOneofs(
      TypeElement spec,
      TypeElement domain,
      DeclaredType domainDeclared,
      WireShape wire,
      Map<String, String> renames) {
    Map<String, List<WireShape.WireComponent>> members = new LinkedHashMap<>();
    wire.components()
        .forEach(
            component ->
                component
                    .field()
                    .flatMap(WireShape.MessageField::oneof)
                    .ifPresent(
                        membership ->
                            members
                                .computeIfAbsent(membership.oneof(), _ -> new ArrayList<>())
                                .add(component)));
    List<OneofGroup> groups = new ArrayList<>();
    for (RecordComponentElement component : domain.getRecordComponents()) {
      String name = component.getSimpleName().toString();
      // A rename binds to a field, which is never a oneof, so a renamed component maps no oneof.
      List<WireShape.WireComponent> oneof = members.get(renames.getOrDefault(name, name));
      if (oneof == null) {
        continue;
      }
      TypeMirror type = componentType(domainDeclared, component);
      TypeMirror optionalElement = containerElement(type, "java.util.Optional");
      // An Optional may hold any subtype of the sealed type, which its wildcard's bound names.
      TypeMirror held =
          optionalElement instanceof WildcardType wildcard && wildcard.getExtendsBound() != null
              ? wildcard.getExtendsBound()
              : optionalElement;
      TypeElement sealed = asSealed(held == null ? type : held);
      if (sealed == null) {
        reportUnsealedOneof(spec, domain, wire, name, type, oneof);
        return null;
      }
      List<TypeElement> variants =
          sealed.getPermittedSubclasses().stream()
              .map(permitted -> (TypeElement) ((DeclaredType) permitted).asElement())
              .toList();
      Optional<TypeElement> generic =
          Stream.concat(Stream.of(sealed), variants.stream())
              .filter(declared -> !declared.getTypeParameters().isEmpty())
              .findFirst();
      if (generic.isPresent()) {
        reportGenericOneof(spec, domain, name, sealed, generic.get());
        return null;
      }
      Optional<TypeElement> notRecord =
          variants.stream().filter(variant -> variant.getKind() != ElementKind.RECORD).findFirst();
      if (notRecord.isPresent()) {
        reportOneofVariantNotRecord(spec, domain, name, sealed, notRecord.get());
        return null;
      }
      Optional<ExecutableElement> named = sameNamedMember(spec, name);
      if (named.isPresent()) {
        reportOneofMethod(spec, domain, name, named.get());
        return null;
      }
      Map<String, List<TypeElement>> byName =
          variants.stream()
              .collect(
                  Collectors.groupingBy(
                      variant -> variant.getSimpleName().toString(),
                      LinkedHashMap::new,
                      Collectors.toList()));
      Optional<List<TypeElement>> twins =
          byName.values().stream().filter(same -> same.size() > 1).findFirst();
      if (twins.isPresent()) {
        reportOneofVariantsShareName(spec, domain, name, sealed, twins.get());
        return null;
      }
      List<String> memberNames = oneof.stream().map(WireShape.WireComponent::name).toList();
      List<String> unpairedMembers =
          memberNames.stream()
              .filter(member -> !byName.containsKey(ProcessorUtils.capitalise(member)))
              .toList();
      Set<String> variantNames =
          memberNames.stream().map(ProcessorUtils::capitalise).collect(Collectors.toSet());
      List<TypeElement> unpairedVariants =
          variants.stream()
              .filter(variant -> !variantNames.contains(variant.getSimpleName().toString()))
              .toList();
      if (!unpairedMembers.isEmpty() || !unpairedVariants.isEmpty()) {
        reportOneofUnpaired(
            spec,
            domain,
            wire,
            name,
            sealed,
            memberNames.getFirst(),
            unpairedMembers,
            unpairedVariants);
        return null;
      }
      groups.add(
          new OneofGroup(
              name,
              type,
              sealed.asType(),
              optionalElement != null,
              oneof.stream()
                  .map(
                      member ->
                          new OneofPair(
                              member,
                              member.field().flatMap(WireShape.MessageField::oneof).orElseThrow(),
                              byName.get(ProcessorUtils.capitalise(member.name())).getFirst()))
                  .toList()));
    }
    Map<String, OneofGroup> holders = new LinkedHashMap<>();
    groups.forEach(
        group -> group.pairs().forEach(pair -> holders.put(pair.member().name(), group)));
    for (RecordComponentElement component : domain.getRecordComponents()) {
      String name = component.getSimpleName().toString();
      OneofGroup holder = holders.get(renames.getOrDefault(name, name));
      // A component named after a oneof is none of its members, which protoc names apart.
      if (holder != null) {
        reportOneofMemberHeldTwice(
            spec, domain, name, renames.getOrDefault(name, name), holder.name());
        return null;
      }
    }
    return groups;
  }

  /** The oneof group named {@code name}, or null. */
  private static OneofGroup oneofNamed(List<OneofGroup> oneofs, String name) {
    return oneofs.stream().filter(group -> group.name().equals(name)).findFirst().orElse(null);
  }

  /**
   * The {@code ONEOF} correspondences of a oneof group, one per member in the wire's order, or null
   * once one is reported. A member's value becomes its variant through a spec for the pair, which a
   * message member takes, or else into the variant's one component, when that component has the
   * member's type, give or take boxing.
   */
  private List<Correspondence> oneofCorrespondences(
      TypeElement spec, List<RegisteredSpec> registry, OneofGroup group, Need need) {
    List<OneofArm> arms = new ArrayList<>();
    for (OneofPair pair : group.pairs()) {
      TypeMirror memberType = pair.member().type();
      TypeMirror variantType = pair.variant().asType();
      PrismResolution nested =
          resolveNestedSpec(
              spec,
              registry,
              group.name(),
              // a oneof's wire is a message, which has no record component to name a witness from
              group.name(),
              memberType,
              variantType,
              need,
              // No leaf stands in for a variant's spec.
              null,
              List.of());
      if (nested.reported()) {
        return null;
      }
      List<? extends RecordComponentElement> held = pair.variant().getRecordComponents();
      Optional<RecordComponentElement> component =
          Optional.of(held)
              .filter(components -> components.size() == 1)
              .<RecordComponentElement>map(List::getFirst)
              .filter(
                  one ->
                      processingEnv
                          .getTypeUtils()
                          .isSameType(boxed(one.asType()), boxed(memberType)));
      if (nested.accessor() == null && component.isEmpty()) {
        reportOneofVariantUnfilled(spec, group, pair);
        return null;
      }
      arms.add(
          new OneofArm(
              pair.member().name(),
              pair.membership().constant(),
              pair.member().accessor().orElseThrow(),
              pair.variant(),
              nested,
              component.map(one -> one.getSimpleName().toString()).orElse(null)));
    }
    WireShape.OneofMember membership = group.pairs().getFirst().membership();
    SealedOneof sealed =
        new SealedOneof(
            group.name(),
            group.type(),
            group.sealed(),
            group.optional(),
            membership.caseGetter(),
            arms);
    return arms.stream()
        .map(
            arm ->
                Correspondence.nesting(group.name(), arm.member(), Kind.ONEOF, arm.resolution())
                    .armOf(sealed))
        .toList();
  }

  /**
   * Refuses a domain component named after a oneof whose type is no sealed interface, nor an {@code
   * Optional} of one: only a sealed type holds the oneof's one member at a time.
   */
  private void reportUnsealedOneof(
      TypeElement spec,
      TypeElement domain,
      WireShape wire,
      String name,
      TypeMirror type,
      List<WireShape.WireComponent> members) {
    List<String> memberNames = members.stream().map(WireShape.WireComponent::name).toList();
    Diagnostics.error(
        processingEnv.getMessager(),
        spec,
        TAG,
        "domain field '"
            + domain.getSimpleName()
            + "."
            + name
            + "' is "
            + ProcessorUtils.simpleTypeName(type)
            + ", and names the oneof '"
            + name
            + "' of the protobuf-java message '"
            + wire.element().getSimpleName()
            + "', which maps to a sealed interface or an Optional of one.",
        "The oneof holds at most one of its members, "
            + memberNames
            + ", and a sealed interface with a record for each is the domain type that holds the"
            + " same choice.",
        Diagnostics.fixAtJavaLevel(
            processingEnv.getSourceVersion(),
            "Declare '"
                + name
                + "' as a sealed interface permitting records named after the members, "
                + memberNames.stream().map(ProcessorUtils::capitalise).toList()
                + ", or as an Optional of one; or rename '"
                + name
                + "', and map each member to an Optional component named after it."));
  }

  /**
   * Refuses a oneof's sealed type, or a variant of it, that declares type parameters: {@code parse}
   * builds each variant, and {@code build} tests the component against each, which a type parameter
   * would leave unbound.
   */
  private void reportGenericOneof(
      TypeElement spec, TypeElement domain, String name, TypeElement sealed, TypeElement generic) {
    Diagnostics.error(
        processingEnv.getMessager(),
        spec,
        TAG,
        "'"
            + generic.getSimpleName()
            + "', "
            + (generic.equals(sealed)
                ? "the sealed type"
                : "a variant of '" + sealed.getSimpleName() + "',")
            + " which domain field '"
            + domain.getSimpleName()
            + "."
            + name
            + "' maps a oneof to, declares type parameters (not supported yet).",
        "parse builds each variant, and build tests the component against each, which a type"
            + " parameter would leave unbound.",
        "Declare '" + generic.getSimpleName() + "' without type parameters.");
  }

  /**
   * Refuses a method named after a component that maps a oneof: the component is read and written
   * through its variants, so nothing calls the method, and a leaf there would validate nothing.
   */
  private void reportOneofMethod(
      TypeElement spec, TypeElement domain, String name, ExecutableElement method) {
    Diagnostics.error(
        processingEnv.getMessager(),
        spec,
        TAG,
        memberIn(method, spec)
            + " is named after domain field '"
            + domain.getSimpleName()
            + "."
            + name
            + "', which maps the oneof '"
            + name
            + "' through its variants, so nothing calls it.",
        "A member's value becomes its variant through a spec for the pair, or fills the variant's"
            + " one component, and no leaf stands in for either.",
        "Remove " + memberIn(method, spec) + ".");
  }

  /**
   * Refuses two variants of a oneof's sealed type with one simple name: each pairs with the member
   * named after it, so one of them would pair with nothing.
   */
  private void reportOneofVariantsShareName(
      TypeElement spec,
      TypeElement domain,
      String name,
      TypeElement sealed,
      List<TypeElement> twins) {
    Diagnostics.error(
        processingEnv.getMessager(),
        spec,
        TAG,
        "the variants "
            + twins.stream().map(twin -> ProcessorUtils.qualifiedTypeName(twin.asType())).toList()
            + " of '"
            + sealed.getSimpleName()
            + "', which domain field '"
            + domain.getSimpleName()
            + "."
            + name
            + "' maps a oneof to, share the name '"
            + twins.getFirst().getSimpleName()
            + "'.",
        "Each variant pairs with the member named after it, so one name pairs with one member.",
        "Keep one record of '"
            + sealed.getSimpleName()
            + "' named '"
            + twins.getFirst().getSimpleName()
            + "'.");
  }

  /**
   * Refuses a domain component filling a oneof member that another component maps whole, as its
   * variant: {@code build} would write the member twice, and {@code parse} read it into both.
   */
  private void reportOneofMemberHeldTwice(
      TypeElement spec, TypeElement domain, String name, String member, String holder) {
    Diagnostics.error(
        processingEnv.getMessager(),
        spec,
        TAG,
        "domain field '"
            + domain.getSimpleName()
            + "."
            + name
            + "' fills '"
            + member
            + "', a member of the oneof that domain field '"
            + domain.getSimpleName()
            + "."
            + holder
            + "' maps whole.",
        "A oneof maps whole, through the component named after it, or member by member, never both:"
            + " '"
            + holder
            + "' holds '"
            + member
            + "' as its variant "
            + ProcessorUtils.capitalise(member)
            + ".",
        "Remove '"
            + name
            + "', or map each member to an Optional component of its own in place of '"
            + holder
            + "'.");
  }

  /** Refuses a variant of a oneof's sealed type that is no record, which parse could not build. */
  private void reportOneofVariantNotRecord(
      TypeElement spec, TypeElement domain, String name, TypeElement sealed, TypeElement variant) {
    Diagnostics.error(
        processingEnv.getMessager(),
        spec,
        TAG,
        "the variant '"
            + variant.getSimpleName()
            + "' of '"
            + sealed.getSimpleName()
            + "', which domain field '"
            + domain.getSimpleName()
            + "."
            + name
            + "' maps a oneof to, is not a record.",
        "parse builds the variant a member's value becomes through a record's canonical"
            + " constructor.",
        "Make '" + variant.getSimpleName() + "' a record.");
  }

  /**
   * Refuses a oneof whose members and sealed variants do not pair by name both ways: build writes
   * each variant as the member named after it, and parse reads each member as its variant.
   */
  private void reportOneofUnpaired(
      TypeElement spec,
      TypeElement domain,
      WireShape wire,
      String name,
      TypeElement sealed,
      String example,
      List<String> members,
      List<TypeElement> variants) {
    List<String> variantNames =
        variants.stream().map(variant -> variant.getSimpleName().toString()).toList();
    Diagnostics.error(
        processingEnv.getMessager(),
        spec,
        TAG,
        "the variants of '"
            + sealed.getSimpleName()
            + "' do not pair with the members of the oneof '"
            + name
            + "' of '"
            + wire.element().getSimpleName()
            + "', which domain field '"
            + domain.getSimpleName()
            + "."
            + name
            + "' maps: "
            + (members.isEmpty() ? "" : "members " + members + " have no variant")
            + (members.isEmpty() || variants.isEmpty() ? "" : ", and ")
            + (variants.isEmpty() ? "" : "variants " + variantNames + " name no member")
            + ".",
        "Each member pairs with the variant named after it, capitalised, "
            + ProcessorUtils.capitalise(example)
            + " with "
            + example
            + ", since build writes every variant and parse reads every member.",
        "Name a record of '"
            + sealed.getSimpleName()
            + "' after each member"
            + (members.isEmpty()
                ? ""
                : ", adding " + members.stream().map(ProcessorUtils::capitalise).toList())
            + (variants.isEmpty() ? "" : ", and rename or remove " + variantNames)
            + ".");
  }

  /**
   * Refuses a variant nothing fills from its member: no spec maps the pair, and the variant does
   * not hold one component of the member's type.
   */
  private void reportOneofVariantUnfilled(TypeElement spec, OneofGroup group, OneofPair pair) {
    String variant = pair.variant().getSimpleName().toString();
    TypeMirror memberType = pair.member().type();
    // Qualified, since a message member is often named as its variant is.
    String typeName = ProcessorUtils.qualifiedTypeName(memberType);
    Diagnostics.error(
        processingEnv.getMessager(),
        spec,
        TAG,
        "the variant '"
            + variant
            + "' of '"
            + ProcessorUtils.simpleTypeName(group.sealed())
            + "' pairs with the oneof member '"
            + pair.member().name()
            + "', of type "
            + ProcessorUtils.simpleTypeName(memberType)
            + ", and nothing fills it from one.",
        "A member's value becomes its variant through a spec for the pair, or fills the variant's"
            + " one component when that component has the member's type.",
        "Give '"
            + variant
            + "' one component of type "
            + typeName
            // A message member can take a spec of its own, and a primitive one has no element.
            + (Optional.ofNullable(processingEnv.getTypeUtils().asElement(memberType))
                    .filter(
                        element ->
                            BeanPropertyAnalyser.isMessage(processingEnv, (TypeElement) element))
                    .isPresent()
                ? ", or declare '@GenerateMapping interface "
                    + variant
                    + "Mapping extends MappingSpec<"
                    + ProcessorUtils.qualifiedTypeName(pair.variant().asType())
                    + ", "
                    + typeName
                    + "> {}'."
                : "."));
  }

  /**
   * {@code prism} is an expression yielding the ValidatedPrism for every non-identity kind, except
   * {@code DERIVED}, where it yields the spec's Getter accessor instead. {@code group} is the
   * flattened domain component this correspondence is an inner component of, or null for a
   * component of the domain record itself; a group's members are contiguous in classification
   * order, and read from and assemble into the group's record rather than the domain. {@code
   * present} is the correspondence an {@code OPTIONAL_BRIDGE}'s present value takes, resolved as
   * the same pair unbridged would be; null for every other kind. {@code scan} is the {@link
   * NullScan} the leg's identity-copied part carries: the whole value for {@code IDENTITY}, the
   * values for {@code MAP_KEYS}, the keys for {@code MAP}; null where that part holds no container.
   * {@code copy} is the {@link ContainerCopy} the leg reads and writes its value through: the whole
   * value's for {@code IDENTITY}, and for {@code MAP_KEYS} the map's, when its values copy; null
   * where there is none. {@code oneof} is the sealed component a {@code ONEOF} correspondence is an
   * arm of; null for every other kind. {@code domainElement} is a type the leg names rather than
   * let javac infer ({@link #withDomainElement}): the domain's, except on a {@code MAP}, where it
   * is the wire's key, which the domain may declare otherwise.
   *
   * <p>{@code built} and {@code builtValues} are what {@code build} calls in place of {@code prism}
   * and {@code valuePrism}: the same prisms, except where a mapping that builds and parses nests a
   * spec with two halves, whose parse half {@code prism} or {@code valuePrism} then is and whose
   * build half these are. {@code nested} is the spec such a mapping nests, which decides whether it
   * has two halves too; null where the correspondence nests no spec, or not where its mapping
   * builds and parses.
   *
   * <p>{@code nullableIntoNonNull} says an identity copy from a record wire may hand the domain a
   * {@code null} that the domain's declaration rules out ({@link #readsNullableIntoNonNull}), so
   * the copy is no total read; false for every other correspondence.
   *
   * <p>{@code builtType} is the container a lifted leg's bulk form builds, its parts typed as the
   * leaf or spec that builds them declares them, so that {@code build} can type it as the site it
   * is handed to ({@link NullableArgumentCast}); null for every other leg, and where a part is
   * built by a generic spec, whose wire is bound at each use.
   *
   * <p>{@code keysNarrowed} is the type a {@code MAP} leg's parse is cast to once its keys are
   * scanned, where the domain declares a key narrower than the wire's ({@link #withKeysNarrowed});
   * null for every other leg.
   */
  private record Correspondence(
      String name,
      String wireName,
      Kind kind,
      CodeBlock prism,
      Group group,
      TypeName domainElement,
      CodeBlock valuePrism,
      Correspondence present,
      NullScan scan,
      ContainerCopy copy,
      SealedOneof oneof,
      CodeBlock built,
      CodeBlock builtValues,
      RegisteredSpec nested,
      boolean nullableIntoNonNull,
      TypeMirror builtType,
      TypeName keysNarrowed) {

    Correspondence {
      built = built == null ? prism : built;
      builtValues = builtValues == null ? valuePrism : builtValues;
    }

    Correspondence(String name, String wireName, Kind kind, CodeBlock prism) {
      this(
          name, wireName, kind, prism, null, null, null, null, null, null, null, null, null, null,
          false, null, null);
    }

    /**
     * A correspondence nesting the spec {@code resolved} names, its build calling its build side.
     */
    static Correspondence nesting(
        String name, String wireName, Kind kind, PrismResolution resolved) {
      return new Correspondence(
          name,
          wireName,
          kind,
          resolved.accessor(),
          null,
          null,
          null,
          null,
          null,
          null,
          null,
          resolved.built(),
          null,
          resolved.nested(),
          false,
          null,
          null);
    }

    /** The same correspondence as a member of {@code group}. */
    Correspondence in(Group group) {
      return new Correspondence(
          name,
          wireName,
          kind,
          prism,
          group,
          domainElement,
          valuePrism,
          present,
          scan,
          copy,
          oneof,
          built,
          builtValues,
          nested,
          nullableIntoNonNull,
          builtType,
          keysNarrowed);
    }

    /** The same correspondence as an arm of the sealed component mapping {@code sealed}. */
    Correspondence armOf(SealedOneof sealed) {
      return new Correspondence(
          name,
          wireName,
          kind,
          prism,
          group,
          domainElement,
          valuePrism,
          present,
          scan,
          copy,
          sealed,
          built,
          builtValues,
          nested,
          nullableIntoNonNull,
          builtType,
          keysNarrowed);
    }

    /** The arm of the sealed component this {@code ONEOF} correspondence writes. */
    OneofArm arm() {
      return oneof.arms().stream()
          .filter(arm -> arm.member().equals(wireName))
          .findFirst()
          .orElseThrow();
    }

    /**
     * The same correspondence carrying its domain element type, for the legs that have to name it
     * rather than let it be inferred: {@code ARRAY}, because a generic array cannot be created
     * without its constructor ({@code Domain[]::new}); a wildcard-carrying {@code OPTIONAL_BRIDGE},
     * whose {@code Optional} would otherwise close over a capture (see {@link
     * MappingProcessor#bridgeValue}); for the same reason, a scanned {@code MAP_KEYS} whose value
     * type carries a wildcard, where the element is the value type (see {@link
     * MappingProcessor#parseCall}); and a {@code MAP} whose keys pass through holding a nullable
     * type argument, where the element is the key type its {@code parseValues} is given ({@link
     * MappingProcessor#keyArgument}). Null wherever inference suffices.
     */
    Correspondence withDomainElement(TypeName element) {
      return new Correspondence(
          name,
          wireName,
          kind,
          prism,
          group,
          element,
          valuePrism,
          present,
          scan,
          copy,
          oneof,
          built,
          builtValues,
          nested,
          nullableIntoNonNull,
          builtType,
          keysNarrowed);
    }

    /**
     * This correspondence with the type its {@code MAP} leg's parse is cast to once the keys are
     * scanned ({@link MappingProcessor#keysNarrowed}), or null where no key narrows.
     */
    Correspondence withKeysNarrowed(TypeName narrowed) {
      return new Correspondence(
          name,
          wireName,
          kind,
          prism,
          group,
          domainElement,
          valuePrism,
          present,
          scan,
          copy,
          oneof,
          built,
          builtValues,
          nested,
          nullableIntoNonNull,
          builtType,
          narrowed);
    }

    /**
     * The same correspondence carrying the value prism {@code MAP_ENTRIES} passes to the key
     * prism's bulk forms, as {@code values} resolved it; null for every other kind.
     */
    Correspondence withValues(PrismResolution values) {
      return new Correspondence(
          name,
          wireName,
          kind,
          prism,
          group,
          domainElement,
          values.accessor(),
          present,
          scan,
          copy,
          oneof,
          built,
          values.built(),
          values.nested(),
          nullableIntoNonNull,
          builtType,
          keysNarrowed);
    }

    /**
     * The same correspondence carrying the null scan its identity-copied part takes, and the copy
     * its value is read and written through.
     */
    Correspondence withIdentity(NullScan nullScan, ContainerCopy containerCopy) {
      return new Correspondence(
          name,
          wireName,
          kind,
          prism,
          group,
          domainElement,
          valuePrism,
          present,
          nullScan,
          containerCopy,
          oneof,
          built,
          builtValues,
          nested,
          nullableIntoNonNull,
          builtType,
          keysNarrowed);
    }

    /**
     * The same identity copy, read from a record wire that may hand the domain a {@code null} the
     * domain's declaration rules out.
     */
    Correspondence readingNullableIntoNonNull() {
      return new Correspondence(
          name,
          wireName,
          kind,
          prism,
          group,
          domainElement,
          valuePrism,
          present,
          scan,
          copy,
          oneof,
          built,
          builtValues,
          nested,
          true,
          builtType,
          keysNarrowed);
    }

    /**
     * The same correspondence carrying the container its lifted leg's bulk form builds ({@link
     * MappingProcessor#builtType}).
     */
    Correspondence withBuiltType(TypeMirror type) {
      return new Correspondence(
          name,
          wireName,
          kind,
          prism,
          group,
          domainElement,
          valuePrism,
          present,
          scan,
          copy,
          oneof,
          built,
          builtValues,
          nested,
          nullableIntoNonNull,
          type,
          keysNarrowed);
    }

    /**
     * The spec this correspondence nests where its mapping builds and parses: its own, or, for a
     * bridge, the one its present value nests.
     */
    RegisteredSpec nests() {
      return kind == Kind.OPTIONAL_BRIDGE ? present.nests() : nested;
    }

    /**
     * The scan the leg's value carries: this correspondence's own, or, for a bridge, the one its
     * present value takes, since the bridge excuses only absence.
     */
    NullScan valueScan() {
      return kind == Kind.OPTIONAL_BRIDGE ? present.scan() : scan;
    }

    /** The copy the leg's value is read and written through: its own, or a bridge's present one. */
    ContainerCopy valueCopy() {
      return kind == Kind.OPTIONAL_BRIDGE ? present.copy() : copy;
    }

    boolean fallible() {
      return switch (kind) {
        // An identity container's null scan guards hostile bindings, like every identity guard;
        // it does not make the mapping fallible for tier selection.
        case IDENTITY -> false;
        default -> true;
      };
    }
  }

  /**
   * The null scan a same-typed component of this type carries: see {@link NullScan}, which every
   * tier and the fallible merge share. Null where the type holds no container.
   */
  private NullScan nullScan(TypeMirror type) {
    return NullScan.of(type, processingEnv.getTypeUtils(), processingEnv.getElementUtils());
  }

  /**
   * Whether a container names its element type outright, so a generic call can be written
   * <em>over</em> that element rather than merely inferred at the call: neither raw, which names no
   * element at all, nor carrying a wildcard argument, which is captured afresh at each mention, so
   * two mentions of one declaration are two different types. Asked where the emitted code has to
   * relate the element to something else: the {@code getX().addAll(...)} write, whose receiver and
   * argument must meet.
   *
   * <p>Shallow on purpose, like {@link #hasWildcardArgument}: only the container's own arguments
   * decide, because only they are captured. Asked of a bean property already matched to a declared
   * {@code List}, so the cast holds.
   */
  private static boolean hasProperArguments(TypeMirror type) {
    DeclaredType declared = (DeclaredType) type;
    return !ProcessorUtils.isRaw(declared) && !hasWildcardArgument(declared);
  }

  /** Whether a mirror is exactly the given container type (not a subtype). */
  private static boolean isExactly(TypeMirror type, String qualifiedName) {
    return type instanceof DeclaredType declared
        && ((TypeElement) declared.asElement()).getQualifiedName().contentEquals(qualifiedName);
  }

  /**
   * How a nested pair resolved: {@code accessor}, the prism a leg calls, null where no spec serves
   * the pair; {@code built}, the one a build leg calls, which differs only where a mapping that
   * builds and parses nests a spec with two halves, whose parse half {@code accessor} then is; and
   * {@code nested}, the spec nested where the mapping builds and parses, which decides whether that
   * mapping has two halves too, null at any other site. {@code reported} says a refusal was
   * reported instead: an ambiguous pair, or an element-mapped spec that maps itself.
   */
  private record PrismResolution(
      CodeBlock accessor, CodeBlock built, RegisteredSpec nested, boolean reported) {
    static final PrismResolution NONE = new PrismResolution(null, null, null, false);
    static final PrismResolution REPORTED = new PrismResolution(null, null, null, true);

    /** One prism for both directions, nesting no spec that decides the mapping's tier. */
    static PrismResolution of(CodeBlock prism) {
      return new PrismResolution(prism, prism, null, false);
    }

    /**
     * The same resolution, recording {@code spec} as the one nested where the mapping builds and
     * parses.
     */
    PrismResolution nesting(RegisteredSpec spec) {
      return new PrismResolution(accessor, built, spec, reported);
    }
  }

  /**
   * How a use site's fix lines declare the leaf that would stand in for a nested spec: named after
   * the component, over the pair being resolved. A component carrying an {@code @OptionalBridge}
   * marker needs the leaf to be its only spec method, since a marker and a same-named leaf are one
   * method with incompatible return types; on a record wire the leaf carries the annotation too, as
   * the bridge needs it there, and on a bean wire, which bridges without it, the leaf is bare. A
   * renamed component's leaf carries the rename, in place of the method that declares it ({@link
   * #leafSite}). Every other site declares a bare leaf. {@code marked} says the leaf replaces a
   * method the spec has for the component, and {@code inherited} names that method with its mix-in
   * where it is inherited ({@link #placeOf}), empty where the spec declares it. {@code component}
   * is the component's type as the domain declares it, which a marker standing for the component
   * restates: on a bridged site it is the Optional whose present value the pair is. The constants
   * are the kinds of site, each made a component's by {@link #leafSite}.
   */
  private record LeafSite(
      String annotation, boolean marked, String inherited, TypeMirror component) {
    static final LeafSite PLAIN = new LeafSite("", false, "", null);
    static final LeafSite BRIDGE_MARKER = new LeafSite("@OptionalBridge ", true, "", null);
    static final LeafSite BEAN_MARKER = new LeafSite("", true, "", null);
    static final LeafSite READ_ONLY_MARKER = new LeafSite("@ReadOnly ", true, "", null);

    /** The site for a bridged component: where it carries the marker, and on which wire. */
    static LeafSite bridged(boolean marked, WireShape wire) {
      return !marked ? PLAIN : wire instanceof WireShape.BeanShape ? BEAN_MARKER : BRIDGE_MARKER;
    }

    /** Where the leaf goes: beside nothing, in the place of the spec's method, or of a mix-in's. */
    String placement() {
      return !marked
          ? ""
          : inherited.isEmpty()
              ? ", as the component's only spec method,"
              : ", in place of " + inherited + ",";
    }

    String declaration(String name, TypeMirror wireType, TypeMirror domainType) {
      return leaf(name, wireType, domainType) + placement();
    }

    /**
     * The declaration of a leaf that delegates to a spec's Impl, which always has a body: over the
     * using spec's own variables too, since the call it returns names them in its witness.
     */
    String delegatingDeclaration(String name, TypeMirror wireType, TypeMirror domainType) {
      return leaf(name, wireType, domainType, false) + placement();
    }

    /** The leaf alone, quoted, for a line that says itself where it goes. */
    String leaf(String name, TypeMirror wireType, TypeMirror domainType) {
      return leaf(name, wireType, domainType, opensAbstractLeaf(wireType, domainType));
    }

    /** The leaf alone, abstract where {@code open} says no body could convert the pair. */
    String leaf(String name, TypeMirror wireType, TypeMirror domainType, boolean open) {
      return leafSpelling(annotation, wireType, domainType, name, open);
    }
  }

  /**
   * The specs a use site resolves a pair among: those serving the site's direction whose declared
   * pair covers it, this compilation's first, and of those the most specific ({@link
   * Candidates#nearest}). Shared by {@link #resolveNestedSpec} and {@link #bridgeOffer}, so the
   * bridge is offered as a bare marker exactly when resolution would find a single spec.
   */
  private Candidates servingCandidates(
      TypeElement spec,
      List<RegisteredSpec> registry,
      TypeMirror wireType,
      TypeMirror domainType,
      Need need) {
    return Candidates.nearest(
        processingEnv.getTypeUtils(),
        registry.stream()
            .filter(r -> r.serves(need))
            .filter(r -> covers(spec, r, domainType, wireType))
            .toList());
  }

  /**
   * Resolves the prism carrying a (wireType -> domainType) correspondence through a single mapping
   * spec for the pair that serves the site's direction, {@code need}, through the surface its
   * generated Impl exposes: {@code asValidatedPrism()} for a full mapping, or the one half a
   * one-directional mapping has. Explicit leaves are matched by {@link #classify} and {@link
   * #classifyUpdate} before identity classification ever runs — whole-component leaves directly,
   * container ELEMENT/VALUE leaves through {@link #containerLeafCorrespondence} — so by the time a
   * nested spec is consulted no leaf exists for the pair. More than one candidate spec is reported
   * as an error.
   *
   * <p>{@code name} and {@code wireName} are the component's names on the domain and on the wire:
   * the leaf a fix line offers is named after the first, and a nested call's type witness reads the
   * components both name ({@link #pairSites}). {@code site} is how a fix line declares the leaf
   * that would stand in for the spec, or null where no leaf can, as for a oneof's variant, and
   * {@code active} carries the (domain, wire) pairs already being composed on the current
   * element-mapped recursion, so a spec whose leaf pair covers itself is caught instead of
   * overflowing the stack.
   */
  private PrismResolution resolveNestedSpec(
      TypeElement spec,
      List<RegisteredSpec> registry,
      String name,
      String wireName,
      TypeMirror wireType,
      TypeMirror domainType,
      Need need,
      LeafSite site,
      List<DeclaredType> active) {
    Candidates candidates = servingCandidates(spec, registry, wireType, domainType, need);
    List<RegisteredSpec> nested = candidates.chosen();
    // every leaf a message offers here delegates to a candidate, so it has a body
    Optional<String> leaf =
        Optional.ofNullable(site)
            .map(offer -> offer.delegatingDeclaration(name, wireType, domainType));
    if (nested.size() > 1) {
      String settle = candidates.settle(domainType, wireType);
      String calls =
          delegatingCalls(processingEnv, spec, registry, candidates, need, domainType, wireType)
              .map(each -> ", returning " + each)
              .orElse("");
      Diagnostics.error(
          processingEnv.getMessager(),
          spec,
          TAG,
          "field '" + name + "' matches more than one mapping spec: " + candidates.names() + ".",
          "A nested component resolves to the single spec mapping ("
              + ProcessorUtils.qualifiedTypeName(domainType)
              + ", "
              + ProcessorUtils.qualifiedTypeName(wireType)
              + "); with several, the choice would be arbitrary.",
          leaf.map(
                  declaration ->
                      "Add the leaf "
                          + declaration
                          + " delegating to the spec you want"
                          + calls
                          + ", or ")
              .map(offer -> offer + settle)
              .orElseGet(() -> ProcessorUtils.capitalise(settle)));
      return PrismResolution.REPORTED;
    }
    if (nested.size() == 1) {
      noteShadowed(
          processingEnv,
          spec,
          TAG,
          "field '" + name + "'",
          leaf.map(
                  declaration ->
                      "Keep it, or delegate explicitly with the leaf "
                          + declaration
                          + " if the classpath spec is the one meant.")
              .orElse(
                  "Keep it, or remove the spec in this compilation if the classpath spec is the one"
                      + " meant."),
          candidates);
      notePassedOver(
          processingEnv,
          spec,
          TAG,
          "field '" + name + "'",
          leaf.map(
                  declaration ->
                      "Keep it, or delegate explicitly with the leaf "
                          + declaration
                          + ", returning "
                          + delegations(
                              processingEnv,
                              spec,
                              registry,
                              candidates.passedOver(),
                              need,
                              domainType,
                              wireType)
                          + ", if a less specific spec is the one meant.")
              .orElse("Keep it, or declare the spec you mean in this compilation."),
          candidates);
      RegisteredSpec match = nested.getFirst();
      // Where the mapping builds and parses, the spec it nests decides whether it has two halves.
      RegisteredSpec decides = need == Need.BOTH ? match : null;
      if (match.spec().getTypeParameters().isEmpty()) {
        if (match.surface() == Surface.HALVES && need == Need.BOTH) {
          return new PrismResolution(
              match.nestingPrism(Need.PARSE), match.nestingPrism(Need.BUILD), match, false);
        }
        return PrismResolution.of(match.nestingPrism(need)).nesting(decides);
      }
      List<ExecutableElement> leaves = abstractLeaves(match.spec());
      if (leaves.isEmpty()) {
        return PrismResolution.of(
                threadedNestingPrism(
                    processingEnv.getTypeUtils(),
                    processingEnv.getElementUtils(),
                    spec,
                    match,
                    domainType,
                    wireType,
                    pairSites(spec, name, wireName, domainType, wireType)))
            .nesting(decides);
      }
      // The spec passed covers, so its variables are bound to arguments their bounds admit.
      Map<Element, TypeMirror> bindings =
          threadedBindings(spec, match, domainType, wireType).orElseThrow();
      PrismResolution composed =
          elementMappedComposition(
              spec,
              registry,
              name,
              wireName,
              match,
              bindings,
              leaves,
              domainType,
              wireType,
              site,
              active);
      return composed.accessor() == null ? composed : composed.nesting(decides);
    }
    return PrismResolution.NONE;
  }

  /**
   * Whether a registered spec is element-mapped: generic, with abstract leaves its {@code of(...)}
   * takes. A merge, which composes none, asks this to leave such a spec out; a fix line asks it to
   * spell the spec's composition rather than a call.
   */
  static boolean elementMapped(ProcessingEnvironment env, RegisteredSpec spec) {
    return spec.generic() && !abstractLeaves(env, spec.spec()).isEmpty();
  }

  /**
   * How a leaf delegating to {@code spec} at a use site calls its Impl, as a fix line spells it:
   * the surface a concrete spec exposes to {@code need}, and on a threaded spec the type witness a
   * chained call needs. Asked of a spec that covers the pair, and never of an element-mapped one,
   * which {@link #compositionCall} spells.
   */
  private static String delegatingCall(
      Types types,
      TypeElement user,
      RegisteredSpec spec,
      Need need,
      TypeMirror domainType,
      TypeMirror wireType) {
    if (!spec.generic()) {
      return spec.nestingPrism(need).toString();
    }
    Map<Element, TypeMirror> bindings =
        threadedBindings(types, user, spec, domainType, wireType).orElseThrow();
    return spec.impl().canonicalName()
        + ".<"
        + spec.spec().getTypeParameters().stream()
            .map(variable -> ProcessorUtils.qualifiedTypeName(bindings.get(variable)))
            .collect(Collectors.joining(", "))
        + ">instance().asValidatedPrism()";
  }

  /**
   * What a leaf delegating to one of {@code specs} returns, quoted and joined by "or": a concrete
   * or threaded spec's call ({@link #delegatingCall}), or an element-mapped spec's composition
   * ({@link #compositionCall}). Shared with {@link MergeProcessor}.
   */
  static String delegations(
      ProcessingEnvironment env,
      TypeElement user,
      List<RegisteredSpec> registry,
      List<RegisteredSpec> specs,
      Need need,
      TypeMirror domainType,
      TypeMirror wireType) {
    return specs.stream()
        .map(
            spec ->
                elementMapped(env, spec)
                    ? compositionCall(env, user, registry, spec, domainType, wireType)
                    : "'"
                        + delegatingCall(env.getTypeUtils(), user, spec, need, domainType, wireType)
                        + "'")
        .collect(Collectors.joining(" or "));
  }

  /**
   * What an ambiguity's leaf could return ({@link #delegations}), where every candidate is generic
   * and so a delegating leaf must write a type witness; empty where they are concrete, as two
   * duplicates are, whose {@code INSTANCE} needs none.
   */
  static Optional<String> delegatingCalls(
      ProcessingEnvironment env,
      TypeElement user,
      List<RegisteredSpec> registry,
      Candidates candidates,
      Need need,
      TypeMirror domainType,
      TypeMirror wireType) {
    return candidates.allGeneric()
        ? Optional.of(
            delegations(env, user, registry, candidates.chosen(), need, domainType, wireType))
        : Optional.empty();
  }

  /**
   * How a fix line says a leaf over the whole pair builds an element-mapped spec's Impl ({@link
   * #compositionCall}), after "returning". Shared with {@link MergeProcessor}.
   */
  static String compositionClause(
      ProcessingEnvironment env,
      TypeElement user,
      List<RegisteredSpec> registry,
      RegisteredSpec match,
      TypeMirror domainType,
      TypeMirror wireType) {
    return "returning " + compositionCall(env, user, registry, match, domainType, wireType);
  }

  /**
   * An element-mapped spec's {@code of(...)}, quoted, with the type witness written: the prisms
   * spelt where the registry maps every element pair through a single spec, and otherwise one prism
   * per leaf in the order the leaves take. Asked of a spec that covers the pair.
   */
  private static String compositionCall(
      ProcessingEnvironment env,
      TypeElement user,
      List<RegisteredSpec> registry,
      RegisteredSpec match,
      TypeMirror domainType,
      TypeMirror wireType) {
    Types types = env.getTypeUtils();
    Map<Element, TypeMirror> bindings =
        threadedBindings(types, user, match, domainType, wireType).orElseThrow();
    DeclaredType instantiated =
        types.getDeclaredType(
            match.spec(),
            match.spec().getTypeParameters().stream()
                .map(bindings::get)
                .toArray(TypeMirror[]::new));
    List<ExecutableElement> leaves = abstractLeaves(env, match.spec());
    List<Optional<String>> prisms =
        leaves.stream()
            .map(
                leaf -> {
                  DeclaredType pair =
                      (DeclaredType) ProcessorUtils.returnTypeIn(types, instantiated, leaf);
                  TypeMirror elementWire = pair.getTypeArguments().get(0);
                  TypeMirror elementDomain = pair.getTypeArguments().get(1);
                  List<RegisteredSpec> mapping =
                      Candidates.nearest(
                              types,
                              registry.stream()
                                  .filter(r -> r.serves(Need.ELEMENT) && !elementMapped(env, r))
                                  .filter(r -> covers(types, user, r, elementDomain, elementWire))
                                  .toList())
                          .chosen();
                  return mapping.size() == 1
                      ? Optional.of(
                          delegatingCall(
                              types,
                              user,
                              mapping.getFirst(),
                              Need.ELEMENT,
                              elementDomain,
                              elementWire))
                      : Optional.<String>empty();
                })
            .toList();
    String call =
        match.impl().canonicalName()
            + ".<"
            + instantiated.getTypeArguments().stream()
                .map(ProcessorUtils::qualifiedTypeName)
                .collect(Collectors.joining(", "))
            + ">of(";
    return prisms.stream().allMatch(Optional::isPresent)
        ? "'"
            + call
            + prisms.stream().map(Optional::orElseThrow).collect(Collectors.joining(", "))
            + ").asValidatedPrism()'"
        : "'"
            + call
            + "...).asValidatedPrism()' with one ValidatedPrism per leaf, in the order "
            + leaves.stream()
                .map(leaf -> "'" + leaf.getSimpleName() + "'")
                .collect(Collectors.joining(", "));
  }

  /**
   * The call a site makes on a threaded spec's Impl to nest it, {@code XImpl.<A, ...>instance()},
   * then {@code asValidatedPrism()}: the one shape a mapping and a merge both write. Asked only of
   * a spec that {@link #covers} the pair, so its variables are bound.
   */
  static CodeBlock threadedNestingPrism(
      Types types,
      Elements elements,
      TypeElement user,
      RegisteredSpec match,
      TypeMirror domainType,
      TypeMirror wireType,
      PairSites sites) {
    return CodeBlock.of(
        "$T.<$L>instance().asValidatedPrism()",
        match.impl(),
        typeWitness(
            types,
            elements,
            implPackage(user),
            match,
            threadedBindings(types, user, match, domainType, wireType).orElseThrow(),
            sites));
  }

  /**
   * The type witness a nested call on a generic spec's Impl writes, its variables in declaration
   * order: each named as the using records name it ({@link #witnessNames}), or else as its binding.
   * Written for {@code of(...)} as for {@code instance()}, since a variable no leaf's types name is
   * one javac cannot infer from the prisms, and the chained call gives it no target type.
   */
  private static CodeBlock typeWitness(
      Types types,
      Elements elements,
      String implPackage,
      RegisteredSpec match,
      Map<Element, TypeMirror> bindings,
      PairSites sites) {
    Map<Element, TypeName> witnesses = witnessNames(types, elements, implPackage, match, sites);
    return match.spec().getTypeParameters().stream()
        .map(
            variable ->
                CodeBlock.of(
                    "$T",
                    witnesses.getOrDefault(
                        variable,
                        ProcessorUtils.typeNameOf(
                            types, elements, bindings.get(variable), implPackage))))
        .collect(CodeBlock.joining(", "));
  }

  /**
   * The record components holding a nested pair's two sides, each read under the record as the
   * using spec instantiates it, with the side's type at the use site: the whole component, or an
   * element a container lifts. A side lies in no component on a bean wire or in a sealed variant,
   * and a merge's sides are its target's and its source's components.
   */
  record PairSites(Optional<ComponentSite> domain, Optional<ComponentSite> wire) {

    /**
     * The component of {@code domainOwner} named {@code domainName} holding {@code domainUse}, and
     * the component of {@code wireOwner} named {@code wireName} holding {@code wireUse}; either is
     * absent where its owner is no record or has no such component.
     */
    static PairSites of(
        DeclaredType domainOwner,
        String domainName,
        TypeMirror domainUse,
        DeclaredType wireOwner,
        String wireName,
        TypeMirror wireUse) {
      return new PairSites(
          ComponentSite.of(domainOwner, domainName, domainUse),
          ComponentSite.of(wireOwner, wireName, wireUse));
    }
  }

  /**
   * One side of {@link PairSites}: a record component, read under its owner, and the use within it.
   */
  record ComponentSite(DeclaredType owner, RecordComponentElement component, TypeMirror use) {

    static Optional<ComponentSite> of(DeclaredType owner, String name, TypeMirror use) {
      return Optional.ofNullable(asRecord(owner))
          .flatMap(record -> Optional.ofNullable(componentNamed(record, name)))
          .map(component -> new ComponentSite(owner, component, use));
    }

    /**
     * The use site's type as the Impl names it, part for part as the component's declaration wrote
     * it, or empty where the use site is no part of the component.
     */
    Optional<TypeName> named(Types types, Elements elements, String implPackage) {
      TypeMirror read = componentType(types, owner, component);
      return nameAt(
          types,
          read,
          ProcessorUtils.typeNameOf(types, elements, read, component.asType(), owner, implPackage),
          use);
    }
  }

  /**
   * The sites of a use site's pair in the records the spec maps: its domain's component {@code
   * name} and its wire's component {@code wireName} ({@link PairSites#of}).
   */
  private static PairSites pairSites(
      TypeElement spec, String name, String wireName, TypeMirror domainType, TypeMirror wireType) {
    DeclaredType clause = findMappingSpec(spec);
    List<? extends TypeMirror> pair =
        (clause != null ? clause : findUpdateSpec(spec)).getTypeArguments();
    return PairSites.of(
        (DeclaredType) pair.getFirst(),
        name,
        domainType,
        (DeclaredType) pair.get(1),
        wireName,
        wireType);
  }

  /**
   * The names a generic spec's variables take in the type witness of a nested call, where the using
   * records' components can supply them.
   *
   * <p>Unification binds each variable from the use site's type, which was read under the using
   * spec's instantiation, and reading a record component that way drops what its declaration wrote
   * on a type variable's use: {@code Box<@Nullable T> box} under {@code Outer<String>} reads as
   * {@code Box<String>}, and the witness would claim a non-null element. So each side's component
   * is named as the Impl would name it, from its declaration; the use site is found inside it, the
   * whole component or the element a container lifts; and each variable takes the name at its place
   * in the registered spec's domain, or, for a variable only the spec's wire names, as an
   * element-mapped spec's wire element is, at its place in the wire. A variable not reached that
   * way keeps its binding's name: one whose use site is no component of the using spec's records,
   * as for a flattened group's inner component, or not a part of one, as for an element pair built
   * from a leaf's own types.
   */
  private static Map<Element, TypeName> witnessNames(
      Types types, Elements elements, String implPackage, RegisteredSpec match, PairSites sites) {
    Map<Element, TypeName> witnesses = new HashMap<>();
    sites
        .domain()
        .flatMap(site -> site.named(types, elements, implPackage))
        .ifPresent(named -> collectWitnesses(match.domain(), named, witnesses));
    Set<Element> domainVariables = variablesIn(match.domain());
    Map<Element, TypeName> wireWitnesses = new HashMap<>();
    sites
        .wire()
        .flatMap(site -> site.named(types, elements, implPackage))
        .ifPresent(named -> collectWitnesses(match.wire(), named, wireWitnesses));
    wireWitnesses.forEach(
        (variable, named) -> {
          if (!domainVariables.contains(variable)) {
            witnesses.putIfAbsent(variable, named);
          }
        });
    return witnesses;
  }

  /** The type variables {@code type} names, through arrays and type arguments. */
  private static Set<Element> variablesIn(TypeMirror type) {
    return switch (type.getKind()) {
      case TYPEVAR -> Set.of(((TypeVariable) type).asElement());
      case ARRAY -> variablesIn(((ArrayType) type).getComponentType());
      case DECLARED ->
          ((DeclaredType) type)
              .getTypeArguments().stream()
                  .flatMap(argument -> variablesIn(argument).stream())
                  .collect(Collectors.toUnmodifiableSet());
      default -> Set.of();
    };
  }

  /**
   * The name of the part of {@code read} that is {@code useSite}, found through type arguments, or
   * empty when it is no part of it. {@code named} is {@code read} as the Impl names it, part for
   * part. An array is not searched: a generic element cannot be lifted through one.
   */
  private static Optional<TypeName> nameAt(
      Types types, TypeMirror read, TypeName named, TypeMirror useSite) {
    if (types.isSameType(read, useSite)) {
      return Optional.of(named);
    }
    if (read.getKind() != TypeKind.DECLARED) {
      return Optional.empty();
    }
    List<? extends TypeMirror> arguments = ((DeclaredType) read).getTypeArguments();
    for (int index = 0; index < arguments.size(); index++) {
      Optional<TypeName> found =
          nameAt(
              types,
              arguments.get(index),
              ((ParameterizedTypeName) named).typeArguments().get(index),
              useSite);
      if (found.isPresent()) {
        return found;
      }
    }
    return Optional.empty();
  }

  /**
   * Records, for each variable of one side of the registered spec, its domain or its wire, the name
   * at its place in {@code named}, which unification has already matched against that side part for
   * part.
   *
   * <p>A variable the side names twice takes its first place: unification reads past the
   * annotations, so {@code Pair<T, T>} matched against {@code Pair<@Nullable String, String>} is a
   * match either way round, and the first is the one written.
   */
  private static void collectWitnesses(
      TypeMirror declared, TypeName named, Map<Element, TypeName> witnesses) {
    switch (declared.getKind()) {
      case TYPEVAR -> witnesses.putIfAbsent(((TypeVariable) declared).asElement(), named);
      case ARRAY ->
          collectWitnesses(
              ((ArrayType) declared).getComponentType(),
              ((ArrayTypeName) named).componentType(),
              witnesses);
      case DECLARED -> {
        List<? extends TypeMirror> arguments = ((DeclaredType) declared).getTypeArguments();
        for (int index = 0; index < arguments.size(); index++) {
          collectWitnesses(
              arguments.get(index),
              ((ParameterizedTypeName) named).typeArguments().get(index),
              witnesses);
        }
      }
      default -> {}
    }
  }

  /**
   * Composes an element-mapped nested call, {@code XImpl.<A, ...>of(prism, ...)}, then {@code
   * asValidatedPrism()}: the spec's type witness ({@link #typeWitness}), and one prism per abstract
   * leaf under the use site's bindings. A single-leaf spec's element pair may resolve through a
   * leaf on the using spec named after the component (the container-leaf convention generalised);
   * any pair may resolve through another registered mapping. An unresolvable pair is diagnosed with
   * both levers.
   */
  private PrismResolution elementMappedComposition(
      TypeElement spec,
      List<RegisteredSpec> registry,
      String name,
      String wireName,
      RegisteredSpec match,
      Map<Element, TypeMirror> bindings,
      List<ExecutableElement> leaves,
      TypeMirror domainType,
      TypeMirror wireType,
      LeafSite site,
      List<DeclaredType> active) {
    Types types = processingEnv.getTypeUtils();
    DeclaredType instantiated =
        types.getDeclaredType(
            match.spec(),
            match.spec().getTypeParameters().stream()
                .map(bindings::get)
                .toArray(TypeMirror[]::new));
    // A self-covering element mapping re-enters composition for the same instantiated spec; the
    // instantiated type carries both sides, so one isSameType catches the cycle before it
    // overflows the stack, while a legitimately shrinking recursion (Page<Page<T>>) never repeats.
    if (active.stream().anyMatch(seen -> types.isSameType(seen, instantiated))) {
      Diagnostics.error(
          processingEnv.getMessager(),
          spec,
          TAG,
          "field '"
              + name
              + "' nests the element-mapped '"
              + match.describe()
              + "', which maps itself: resolving its leaf returns to the pair ("
              + ProcessorUtils.qualifiedTypeName(domainType)
              + ", "
              + ProcessorUtils.qualifiedTypeName(wireType)
              + ").",
          "An of(...) composition needs a prism for every leaf; a self-covering element mapping"
              + " would need its own prism as that input, so the composition never terminates.",
          "Break the cycle with the leaf "
              + site.declaration(name, wireType, domainType)
              + " on this spec, or map the element with a non-recursive spec.");
      return PrismResolution.REPORTED;
    }
    List<DeclaredType> nestedActive = new ArrayList<>(active);
    nestedActive.add(instantiated);
    List<CodeBlock> prisms = new ArrayList<>();
    for (ExecutableElement leaf : leaves) {
      DeclaredType substituted =
          (DeclaredType) ProcessorUtils.returnTypeIn(types, instantiated, leaf);
      TypeMirror elementWire = substituted.getTypeArguments().get(0);
      TypeMirror elementDomain = substituted.getTypeArguments().get(1);
      ExecutableElement outerLeaf =
          leaves.size() == 1 ? findLeaf(spec, name, elementWire, elementDomain) : null;
      if (outerLeaf != null) {
        prisms.add(leafCall(spec, outerLeaf.getSimpleName()));
        continue;
      }
      // The element prism goes into of(...), which takes a whole ValidatedPrism, so it needs both
      // directions whatever the site nesting the outer mapping does.
      PrismResolution nested =
          resolveNestedSpec(
              spec,
              registry,
              name,
              wireName,
              elementWire,
              elementDomain,
              Need.ELEMENT,
              site,
              nestedActive);
      if (nested.reported()) {
        return nested;
      }
      if (nested.accessor() != null) {
        prisms.add(nested.accessor());
        continue;
      }
      // A leaf on this spec, named after the component, serves only a single-leaf mapping: with
      // several, one name cannot say which leaf it stands in for. There the leaf offered is over
      // the whole pair and builds the composition itself, and no spec is offered, since the other
      // leaves may want theirs too. A leaf already named after the component is replaced, as the
      // spec cannot declare both; a spec is offered only for a record pair, the one it can map,
      // and only where no spec of this compilation maps it already, since a second would make the
      // pair ambiguous, where one declared here takes precedence over a dependency's.
      boolean single = leaves.size() == 1;
      boolean records =
          single
              && registry.stream()
                  .noneMatch(
                      r ->
                          r.local()
                              && !r.serves(Need.ELEMENT)
                              && covers(spec, r, elementDomain, elementWire))
              && Stream.of(elementWire, elementDomain).allMatch(type -> asRecord(type) != null);
      // The leaf replaces any method the spec has for the component, a marker included, and one
      // taking the place of an inherited method goes in that method's mix-in, not on this spec.
      Optional<ExecutableElement> replaced = sameNamedMember(spec, name);
      String declare =
          replaced
              .map(existing -> "Replace " + placeOf(existing, spec) + " with ")
              .orElse("Declare ");
      String onThisSpec =
          replaced.filter(existing -> !declaredLocally(existing, spec)).isPresent()
              ? ""
              : " on this spec";
      // A leaf over the whole pair converts each element pair through the composition it builds,
      // so it is abstract only where an element pair names a type variable, which no body could
      // convert; a variable the elements leave alone passes through the composition's witness.
      boolean opensElement =
          !single
              && leaves.stream()
                  .map(
                      each -> (DeclaredType) ProcessorUtils.returnTypeIn(types, instantiated, each))
                  .anyMatch(
                      pair ->
                          opensAbstractLeaf(
                              pair.getTypeArguments().get(0), pair.getTypeArguments().get(1)));
      Diagnostics.error(
          processingEnv.getMessager(),
          spec,
          TAG,
          "field '"
              + name
              + "' nests the element-mapped '"
              + match.describe()
              + "', but the element pair ("
              + ProcessorUtils.qualifiedTypeName(elementDomain)
              + ", "
              + ProcessorUtils.qualifiedTypeName(elementWire)
              + ") for its leaf '"
              + leaf.getSimpleName()
              + "' has no mapping.",
          "An element-mapped Impl is built by of(...), one ValidatedPrism per abstract leaf. "
              + (single
                  ? "The prism must come from a leaf on this spec or another mapping,"
                  : "'"
                      + match.describe()
                      + "' has "
                      + leaves.size()
                      + " leaves, and a leaf on this spec named after the component can stand in"
                      + " only for a single-leaf mapping, so each prism must come from another"
                      + " mapping,")
              + declarationSites(processingEnv, spec)
              + "."
              + unusableSpecHint(spec, registry, elementWire, elementDomain, Need.ELEMENT),
          (single
                  ? declare + site.leaf(name, elementWire, elementDomain) + onThisSpec
                  : declare
                      + site.leaf(name, wireType, domainType, opensElement)
                      + onThisSpec
                      // an abstract leaf has no body to return from; the caller's of(...) takes it
                      + (opensElement
                          ? ""
                          : ", "
                              + compositionClause(
                                  processingEnv, spec, registry, match, domainType, wireType)))
              + (records
                  ? ", or map "
                      + ProcessorUtils.qualifiedTypeName(elementWire)
                      + " to "
                      + ProcessorUtils.qualifiedTypeName(elementDomain)
                      + " with its own @GenerateMapping spec."
                  : "."));
      return PrismResolution.REPORTED;
    }
    return PrismResolution.of(
        CodeBlock.of(
            "$T.<$L>of($L).asValidatedPrism()",
            match.impl(),
            typeWitness(
                types,
                processingEnv.getElementUtils(),
                implPackage(spec),
                match,
                bindings,
                pairSites(spec, name, wireName, domainType, wireType)),
            CodeBlock.join(prisms, ", ")));
  }

  private boolean covers(
      TypeElement user, RegisteredSpec candidate, TypeMirror domainType, TypeMirror wireType) {
    return covers(processingEnv.getTypeUtils(), user, candidate, domainType, wireType);
  }

  private Optional<Map<Element, TypeMirror>> threadedBindings(
      TypeElement user, RegisteredSpec candidate, TypeMirror domainType, TypeMirror wireType) {
    return threadedBindings(processingEnv.getTypeUtils(), user, candidate, domainType, wireType);
  }

  /**
   * Whether a registered spec's declared pair covers a use site: a concrete registration must match
   * exactly, a threaded one by unification — every spec variable bound consistently across both
   * sides to an argument the using spec supports (concrete, or its own variables) and that the
   * variable's bounds admit, since the Impl call hands each one over as the variable's type
   * argument, written or inferred. So {@code NumPageMapping<T extends Number>} covers no {@code
   * Page<String>}, just as a type variable never stands for a primitive. Shared with {@link
   * MergeProcessor}, whose spec, the merge interface, declares no variables of its own.
   */
  static boolean covers(
      Types types,
      TypeElement user,
      RegisteredSpec candidate,
      TypeMirror domainType,
      TypeMirror wireType) {
    if (candidate.spec().getTypeParameters().isEmpty()) {
      return types.isSameType(candidate.domain(), domainType)
          && types.isSameType(candidate.wire(), wireType);
    }
    return threadedBindings(types, user, candidate, domainType, wireType)
        .filter(bindings -> outOfBounds(types, candidate, bindings).isEmpty())
        .isPresent();
  }

  /**
   * What a threaded spec's variables stand for at a use site, before their bounds are read: every
   * variable bound by unification to an argument the using spec supports, or empty where the pair
   * does not unify so.
   */
  private static Optional<Map<Element, TypeMirror>> threadedBindings(
      Types types,
      TypeElement user,
      RegisteredSpec candidate,
      TypeMirror domainType,
      TypeMirror wireType) {
    Map<Element, TypeMirror> bindings = new LinkedHashMap<>();
    boolean bound =
        unify(types, candidate.domain(), domainType, bindings)
            && unify(types, candidate.wire(), wireType, bindings)
            && bindings.size() == candidate.spec().getTypeParameters().size()
            // unify binds only the candidate's own variables, so a full-size binding map is a
            // total one; each bound argument must be usable by the spec at the use site, which
            // also keeps wildcards away from the bound check.
            && bindings.values().stream().allMatch(binding -> supportedArgument(user, binding));
    return bound ? Optional.of(Collections.unmodifiableMap(bindings)) : Optional.empty();
  }

  /**
   * A variable of a threaded spec whose bounds refuse what it would stand for at a use site: the
   * variable, its binding, and the bounds that refuse it, each read with every binding in place.
   */
  private record OutOfBound(
      TypeParameterElement variable, TypeMirror binding, List<TypeMirror> refusing) {

    OutOfBound {
      refusing = List.copyOf(refusing);
    }
  }

  /**
   * The variables of a threaded spec, in declaration order, whose bounds refuse what {@code
   * bindings} binds them to, as javac reads the type arguments the Impl call hands over ({@link
   * ProcessorUtils#boundsRefusing}).
   */
  private static List<OutOfBound> outOfBounds(
      Types types, RegisteredSpec candidate, Map<Element, TypeMirror> bindings) {
    return candidate.spec().getTypeParameters().stream()
        .map(
            variable ->
                new OutOfBound(
                    variable,
                    bindings.get(variable),
                    ProcessorUtils.boundsRefusing(
                        types, (TypeVariable) variable.asType(), bindings)))
        .filter(outOfBound -> !outOfBound.refusing().isEmpty())
        .toList();
  }

  /** A threaded spec whose pair unifies with a use site, and what its variables stand for there. */
  private record Unified(RegisteredSpec candidate, Map<Element, TypeMirror> bindings) {}

  /**
   * Names a threaded spec whose pair has the use site's shape, but whose variables would stand
   * there for arguments outside their bounds, which is why {@link #covers} passed it by; empty when
   * no registered spec is passed by so. Asked only where no registered spec covers the pair, so
   * every threaded spec whose pair unifies with it is one its bounds refuse.
   *
   * <p>One that serves the site is named in preference to one that does not, which also says what
   * else it lacks, in {@code purpose}'s words, so that widening its bound does not read as the
   * whole remedy. A bound to declare is offered only where the spec named serves the site and is
   * the only one whose pair unifies, so that declaring it makes that spec, and only that one, cover
   * the pair.
   */
  private static String outOfBoundsHint(
      Types types,
      TypeElement spec,
      List<RegisteredSpec> registry,
      TypeMirror wireType,
      TypeMirror domainType,
      Need need,
      String purpose) {
    List<Unified> passedBy =
        registry.stream()
            .filter(candidate -> !candidate.spec().getTypeParameters().isEmpty())
            .flatMap(
                candidate ->
                    threadedBindings(types, spec, candidate, domainType, wireType)
                        .map(bindings -> new Unified(candidate, bindings))
                        .stream())
            .toList();
    return passedBy.stream()
        .filter(unified -> unified.candidate().serves(need))
        .findFirst()
        .map(unified -> outOfBoundsClause(types, spec, unified, passedBy.size() == 1))
        .or(
            () ->
                passedBy.stream()
                    .findFirst()
                    .map(
                        unified ->
                            outOfBoundsClause(types, spec, unified, false)
                                + unified
                                    .candidate()
                                    .unusable("maps pairs within its bounds", purpose, need)))
        .orElse("");
  }

  /**
   * What a threaded spec's variables would stand for, the bounds it declares for those its bounds
   * refuse, and the bounds that refuse each, as a sentence for a refusal's why. Every binding is
   * named, since a bound may name another variable, as {@code B extends A} does. A binding that is
   * a variable is one the using spec declares, as {@link #supportedArgument} requires, and is named
   * as that spec's, since the two specs may share a variable's name. Where {@code offer} allows it
   * and declaring one bound on that variable would admit it ({@link #boundToDeclare}), the sentence
   * says so.
   */
  private static String outOfBoundsClause(
      Types types, TypeElement spec, Unified unified, boolean offer) {
    Map<Element, TypeMirror> bindings = unified.bindings();
    List<OutOfBound> refused = outOfBounds(types, unified.candidate(), bindings);
    String standsFor =
        unified.candidate().spec().getTypeParameters().stream()
            .map(
                variable ->
                    "'"
                        + variable.getSimpleName()
                        + "' as "
                        + (bindings.get(variable) instanceof TypeVariable own
                            ? spec.getSimpleName() + "'s '" + own.asElement().getSimpleName() + "'"
                            : "'" + ProcessorUtils.simpleTypeName(bindings.get(variable)) + "'"))
            .collect(Collectors.joining(" and "));
    String declares =
        refused.stream()
            .map(
                outOfBound ->
                    "'"
                        + outOfBound.variable().getSimpleName()
                        + " extends "
                        + joinedTypeNames(outOfBound.variable().getBounds())
                        + "'")
            .collect(Collectors.joining(" and "));
    String conforms =
        refused.stream()
            .map(
                outOfBound ->
                    "'"
                        + ProcessorUtils.simpleTypeName(outOfBound.binding())
                        + "' does not conform to '"
                        + joinedTypeNames(outOfBound.refusing())
                        + "'")
            .distinct()
            .collect(Collectors.joining(" and "));
    String unless =
        (offer ? boundToDeclare(types, refused) : Optional.<TypeMirror>empty())
            .map(
                bound ->
                    " unless '"
                        + spec.getSimpleName()
                        + "' declares '"
                        + ProcessorUtils.simpleTypeName(refused.getFirst().binding())
                        + " extends "
                        + ProcessorUtils.simpleTypeName(bound)
                        + "'")
            .orElse("");
    return " '"
        + unified.candidate().describe()
        + "' would map this pair with "
        + standsFor
        + ", but declares "
        + declares
        + ", and "
        + conforms
        + unless
        + ".";
  }

  /** Types as a bound list names them, {@code Number & Comparable<T>}. */
  private static String joinedTypeNames(List<? extends TypeMirror> types) {
    return types.stream().map(ProcessorUtils::simpleTypeName).collect(Collectors.joining(" & "));
  }

  /**
   * The one bound that, declared on the using spec's variable, would admit what a threaded spec's
   * refused variables stand for, or empty where none plainly does. It is offered only where every
   * refused variable stands for the same variable of the using spec, and the bounds refusing them
   * come down to the one {@link ProcessorUtils#boundToDeclare} would declare.
   */
  private static Optional<TypeMirror> boundToDeclare(Types types, List<OutOfBound> refused) {
    if (!(refused.getFirst().binding() instanceof TypeVariable variable)
        || !refused.stream()
            .allMatch(outOfBound -> types.isSameType(outOfBound.binding(), variable))) {
      return Optional.empty();
    }
    return ProcessorUtils.boundToDeclare(
        types,
        variable,
        refused.stream().flatMap(outOfBound -> outOfBound.refusing().stream()).toList());
  }

  /**
   * Structural first-order unification of a declared mirror against a use-site mirror, binding the
   * declared side's type variables; {@link Candidates#mostSpecific} also unifies one spec's
   * declared pair against another's, whose variables then stand as types of their own. ERROR kinds
   * step aside (never a spurious match); bindings must stay consistent across repeated occurrences.
   * A type variable stands for a reference type, so it never unifies with a primitive: {@code
   * Page<T[]>} does not cover a {@code Page<int[]>}.
   */
  private static boolean unify(
      Types types, TypeMirror declared, TypeMirror actual, Map<Element, TypeMirror> bindings) {
    // The declared side comes from a registered spec, whose mirrors resolved (an unresolved pair
    // never registers); only the use site can carry an ERROR, where a record read from a class file
    // names a type missing from the classpath, and it steps aside.
    if (actual.getKind() == TypeKind.ERROR) {
      return false;
    }
    if (declared instanceof TypeVariable variable) {
      if (actual.getKind().isPrimitive()) {
        return false;
      }
      TypeMirror existing = bindings.get(variable.asElement());
      if (existing != null) {
        return types.isSameType(existing, actual);
      }
      bindings.put(variable.asElement(), actual);
      return true;
    }
    if (declared instanceof DeclaredType declaredType
        && actual instanceof DeclaredType actualType) {
      List<? extends TypeMirror> declaredArguments = declaredType.getTypeArguments();
      List<? extends TypeMirror> actualArguments = actualType.getTypeArguments();
      if (!types.isSameType(types.erasure(declaredType), types.erasure(actualType))
          || declaredArguments.size() != actualArguments.size()) {
        return false;
      }
      for (int i = 0; i < declaredArguments.size(); i++) {
        if (!unify(types, declaredArguments.get(i), actualArguments.get(i), bindings)) {
          return false;
        }
      }
      return true;
    }
    if (declared instanceof ArrayType declaredArray && actual instanceof ArrayType actualArray) {
      return unify(
          types, declaredArray.getComponentType(), actualArray.getComponentType(), bindings);
    }
    return types.isSameType(declared, actual);
  }

  /**
   * The spec's renames as domain name to wire name, collected from every {@code @MapField} member.
   *
   * <p>A rename binds on both sides at once: its method names a domain component and its {@code to}
   * names a wire component. A <em>locally declared</em> rename that misses either end is refused,
   * which is the typo'd-rename guard. An <em>inherited</em> one that misses either end is inert and
   * simply not collected, like every other inherited vocabulary member that binds to nothing here:
   * one mix-in serves specs whose domains differ and whose wires differ, a projection and a PATCH
   * bean included, and neither has to carry a component only its siblings have. Nothing is silently
   * mismapped by the omission, because every wire component still has to name a source, so a wire
   * that does carry the rename's target and has no other source for it is reported against that
   * component instead.
   */
  private Map<String, String> collectRenames(
      TypeElement spec, TypeElement domain, WireShape wire, List<Flattened> flattened) {
    Set<String> flattenedInner =
        flattened.stream().flatMap(group -> group.inner().stream()).collect(Collectors.toSet());
    Map<String, String> renames = new LinkedHashMap<>();
    Map<String, ExecutableElement> renameSources = new LinkedHashMap<>();
    for (ExecutableElement method : specMembers(spec)) {
      MapField mapField = method.getAnnotation(MapField.class);
      if (mapField == null) {
        continue;
      }
      String name = method.getSimpleName().toString();
      // A rename and a flatten marker on one method are refused where they meet; split across a
      // mix-in and the spec they are two legal declarations of one name, so the rename is refused
      // here rather than silently outranked by the group.
      if (flattenedNamed(flattened, name) != null) {
        Diagnostics.error(
            processingEnv.getMessager(),
            method,
            TAG,
            "@MapField method '"
                + name
                + "'"
                + inheritedNote(method, spec)
                + " names a flattened component.",
            "A rename points one domain component at one wire component, and a flattened"
                + " component spreads across several; one component cannot be both.",
            "Remove the rename; rename the group's inner components individually.");
        return null;
      }
      // A flattened group's inner components are renamed by their own names, like any other.
      boolean onDomain =
          flattenedInner.contains(name)
              || domain.getRecordComponents().stream()
                  .anyMatch(c -> c.getSimpleName().contentEquals(name));
      if (!onDomain) {
        // An inherited rename for a component this domain does not have is inert, exactly as an
        // inherited leaf for one is: a shared vocabulary may speak about components only some
        // extending specs declare.
        if (!declaredLocally(method, spec)) {
          continue;
        }
        Diagnostics.error(
            processingEnv.getMessager(),
            method,
            TAG,
            "@MapField method '"
                + name
                + "' does not name a component of "
                + domain.getSimpleName()
                + ".",
            "Renames are declared on a method named after the DOMAIN component (or an inner"
                + " component of a flattened one): a marker, or its leaf. Found on "
                + domain.getSimpleName()
                + ": "
                + Stream.concat(
                        wireNames(domain.getRecordComponents()).stream(),
                        flattenedInner.stream().sorted())
                    .toList()
                + ".",
            "Rename the method to a domain component, or remove @MapField.");
        return null;
      }
      boolean onWire = wire.componentNamed(mapField.to()).isPresent();
      if (!onWire) {
        // The wire side is where a shared vocabulary most often cannot bind, since a projection or
        // a PATCH bean deliberately carries a subset: an inherited rename whose target this wire
        // omits is inert, and the component it renamed is simply not mapped here.
        if (!declaredLocally(method, spec)) {
          continue;
        }
        Diagnostics.error(
            processingEnv.getMessager(),
            method,
            TAG,
            "@MapField(to = \""
                + mapField.to()
                + "\") on '"
                + name
                + "' names no component of "
                + wire.element().getSimpleName()
                + ".",
            "Found on " + wire.element().getSimpleName() + ": " + wire.componentNames() + ".",
            "Point 'to' at an existing wire component.");
        return null;
      }
      String existing = renames.get(name);
      if (existing != null) {
        // Unrelated mix-ins may both declare the abstract rename (JLS 9.4.1 lets
        // override-equivalent abstracts coexist); two declarations of the same fact are one
        // rename, but two different targets have no most-specific winner.
        if (existing.equals(mapField.to())) {
          continue;
        }
        ExecutableElement first = renameSources.get(name);
        Diagnostics.error(
            processingEnv.getMessager(),
            method,
            TAG,
            "component '" + name + "' has conflicting renames.",
            "'"
                + name
                + "' is renamed to '"
                + existing
                + "'"
                + inheritedNote(first, spec)
                + " and to '"
                + mapField.to()
                + "'"
                + inheritedNote(method, spec)
                + "; neither declaration overrides the other, so there is no winner.",
            "Override the rename on the spec itself, or align the mix-ins on one target.");
        return null;
      }
      if (renames.containsValue(mapField.to())) {
        Diagnostics.error(
            processingEnv.getMessager(),
            method,
            TAG,
            "@MapField(to = \""
                + mapField.to()
                + "\") on '"
                + name
                + "' targets a wire component"
                + " another rename already claims.",
            "Each wire component takes exactly one domain source.",
            "Point each rename at a distinct wire component.");
        return null;
      }
      renames.put(name, mapField.to());
      renameSources.put(name, method);
    }
    return renames;
  }

  /**
   * A flattened component: its name, its record type under the domain's instantiation, that type as
   * the Impl names it, the record, and the record's own components. Looked up by {@code name()}
   * only: the record's own equality covers a mirror, whose {@code equals} is identity and says
   * nothing about the type.
   */
  private record Flattened(
      String name, DeclaredType type, TypeName typeName, TypeElement record, List<String> inner) {

    Flattened {
      inner = List.copyOf(inner);
    }

    Group group() {
      return new Group(name, typeName, record);
    }
  }

  /**
   * Collects the spec's {@code @Flatten} markers, each naming a domain record component whose own
   * components map to the wire's flat components. Runs before renames and leaves are collected,
   * since a group's inner components join the names those may bind to. A local marker naming no
   * component is refused (the typo'd-marker hazard); an inherited one stays inert, so a shared
   * mix-in may carry markers for components only some extending specs have. Bean wires, generic
   * specs and groups wider than one {@code fields()} ladder are not supported yet. Returns null
   * after reporting.
   */
  private List<Flattened> collectFlattened(
      TypeElement spec, TypeElement domain, DeclaredType domainDeclared, WireShape wire) {
    List<String> components =
        domain.getRecordComponents().stream().map(c -> c.getSimpleName().toString()).toList();
    // Every name a wire component may be sourced from, and who owns it, so a group's inner
    // component can be refused for colliding with the domain or with another group.
    Map<String, String> owners = new LinkedHashMap<>();
    components.forEach(name -> owners.put(name, domain.getSimpleName().toString()));
    List<Flattened> groups = new ArrayList<>();
    List<ExecutableElement> unmatched = new ArrayList<>();
    for (ExecutableElement method : specMembers(spec)) {
      if (!isFlattenMarker(method)) {
        continue;
      }
      String name = method.getSimpleName().toString();
      // Unrelated mix-ins agreeing on a marker declare one fact (JLS 9.4.1).
      if (flattenedNamed(groups, name) != null) {
        continue;
      }
      RecordComponentElement component = componentNamed(domain, name);
      if (component == null) {
        // Judged once every group is known, since the name may be a group's inner component.
        if (declaredLocally(method, spec)) {
          unmatched.add(method);
        }
        continue;
      }
      if (!spec.getTypeParameters().isEmpty()) {
        Diagnostics.error(
            processingEnv.getMessager(),
            method,
            TAG,
            "@Flatten on '" + name + "' is declared on a generic spec (not supported yet).",
            "A flattened group is classified under the domain's instantiation, which a spec's own"
                + " type variables leave open.",
            "Map the pair with a non-generic spec over the concrete instantiation.");
        return null;
      }
      if (wire instanceof WireShape.BeanShape) {
        Diagnostics.error(
            processingEnv.getMessager(),
            method,
            TAG,
            "@Flatten on '" + name + "' spreads across a bean-shaped wire (not supported yet).",
            "A flattened group is read from and written to record components; a bean's getters"
                + " and setters are not wired through it.",
            "Map the pair with a record wire.");
        return null;
      }
      TypeMirror type = componentType(domainDeclared, component);
      TypeElement record = asRecord(type);
      if (record == null) {
        Diagnostics.error(
            processingEnv.getMessager(),
            method,
            TAG,
            "@Flatten on '"
                + name
                + "' names a component of type "
                + ProcessorUtils.simpleTypeName(type)
                + ", which is not a record.",
            "A flattened component is spread by its record's components; only a record has them.",
            "Make the component a record, or map it through a leaf.");
        return null;
      }
      DeclaredType declaredType = (DeclaredType) type;
      if (hasWildcardArgument(declaredType) || ProcessorUtils.firstRawIn(type) != null) {
        Diagnostics.error(
            processingEnv.getMessager(),
            method,
            TAG,
            "@Flatten on '"
                + name
                + "' spreads "
                + ProcessorUtils.simpleTypeName(type)
                + ", a raw or wildcard-carrying type (not supported yet).",
            "The group's record is reassembled by name in the generated code ('new "
                + record.getSimpleName()
                + "(...)'), which a raw or wildcard type argument cannot be written into.",
            "Declare the component with exact type arguments, or nest it through its own spec.");
        return null;
      }
      // The marker restates the record it spreads, so a spec that drifts from its domain fails
      // to compile rather than spreading whatever the component has become (the bridge marker's
      // rule).
      TypeMirror declared = memberTypeIn(spec, method);
      if (!processingEnv.getTypeUtils().isSameType(declared, type)) {
        Diagnostics.error(
            processingEnv.getMessager(),
            method,
            TAG,
            "@Flatten marker '"
                + name
                + "'"
                + inheritedNote(method, spec)
                + " returns "
                + ProcessorUtils.simpleTypeName(declared)
                + ", not the component's own type.",
            "A marker restates the domain component it spreads, so the spec fails to compile"
                + " rather than spreading a component that has since changed shape; '"
                + domain.getSimpleName()
                + "."
                + name
                + "' is "
                + ProcessorUtils.simpleTypeName(type)
                + ".",
            "Declare the marker as '" + ProcessorUtils.simpleTypeName(type) + " " + name + "()'.");
        return null;
      }
      if (record.getRecordComponents().isEmpty()) {
        Diagnostics.error(
            processingEnv.getMessager(),
            method,
            TAG,
            "@Flatten on '"
                + name
                + "' spreads "
                + record.getSimpleName()
                + ", which has no components.",
            "A flattened component is spread over its record's components, and a record with none"
                + " has nothing to spread onto the wire.",
            "Give the record a component, or map the component through a leaf.");
        return null;
      }
      // One ladder, not a chunked one: a group's ladder is an expression inside the outer
      // ladder's field(...), while ChunkedAssembly emits locals and a return statement. A wider
      // group needs a per-group parse helper method whose body can chunk, which is not written
      // yet.
      if (record.getRecordComponents().size() > ArityCeilings.ASSEMBLY) {
        Diagnostics.error(
            processingEnv.getMessager(),
            method,
            TAG,
            "@Flatten on '"
                + name
                + "' spreads "
                + record.getSimpleName()
                + ", which has more than "
                + ArityCeilings.ASSEMBLY
                + " components (not supported yet).",
            "A flattened group assembles through one fields() ladder, which takes at most "
                + ArityCeilings.ASSEMBLY
                + " legs.",
            "Split the record into two, each spread by its own marker.");
        return null;
      }
      List<String> inner = new ArrayList<>();
      for (RecordComponentElement innerComponent : record.getRecordComponents()) {
        String innerName = innerComponent.getSimpleName().toString();
        String owner = owners.putIfAbsent(innerName, name);
        if (owner != null) {
          // Two groups of one record type share every name, so no rename can part them.
          boolean sameRecord =
              groups.stream()
                  .filter(group -> group.name().equals(owner))
                  .map(Flattened::record)
                  .anyMatch(record::equals);
          Diagnostics.error(
              processingEnv.getMessager(),
              method,
              TAG,
              "@Flatten on '"
                  + name
                  + "' spreads a component '"
                  + innerName
                  + "' that '"
                  + owner
                  + "' also has.",
              "Every wire component takes exactly one source, and a flattened group's components"
                  + " are sourced by name, so a name shared with the domain or with another group"
                  + " would claim one wire component twice.",
              sameRecord
                  ? "Flatten only one of '"
                      + owner
                      + "' and '"
                      + name
                      + "'; the other maps through a nested wire component, as an unflattened"
                      + " record component does."
                  : "Rename one of the two record components.");
          return null;
        }
        inner.add(innerName);
      }
      // Named under the domain's instantiation with what the component's declaration wrote on a
      // type variable's use kept, which reading it under the instantiation drops.
      TypeName typeName =
          ProcessorUtils.typeNameOf(
              processingEnv.getTypeUtils(),
              processingEnv.getElementUtils(),
              declaredType,
              component.asType(),
              domainDeclared,
              implPackage(spec));
      groups.add(new Flattened(name, declaredType, typeName, record, inner));
    }
    // A local marker naming nothing on the domain: a group's inner component, which would be a
    // second level of spreading, or a plain typo. An inherited one stayed inert above.
    for (ExecutableElement method : unmatched) {
      String name = method.getSimpleName().toString();
      Flattened enclosing =
          groups.stream().filter(group -> group.inner().contains(name)).findFirst().orElse(null);
      if (enclosing != null) {
        Diagnostics.error(
            processingEnv.getMessager(),
            method,
            TAG,
            "@Flatten on '"
                + name
                + "' names a component of the flattened group '"
                + enclosing.name()
                + "' (not supported yet).",
            "Spreading is one level deep: a record inside a flattened group maps through its own"
                + " @GenerateMapping spec against a nested wire component.",
            "Give the inner pair its own spec, or flatten '"
                + name
                + "' into "
                + enclosing.record().getSimpleName()
                + " itself.");
        return null;
      }
      Diagnostics.error(
          processingEnv.getMessager(),
          method,
          TAG,
          "@Flatten on '" + name + "' names no component of " + domain.getSimpleName() + ".",
          "A flatten marker is named after the DOMAIN record component whose own components"
              + " spread across the wire; an unmatched one would flatten nothing."
              + didYouMean(name, components)
              + " Found on "
              + domain.getSimpleName()
              + ": "
              + components
              + ".",
          "Rename the method to the component it spreads, or remove the annotation.");
      return null;
    }
    return List.copyOf(groups);
  }

  /**
   * A flattened component has no wire counterpart of its own, so a wire component of its name is
   * either a mistake (the component was meant to map whole) or another component's rename target.
   * Decided after renames are collected, so the second reading is not refused.
   */
  private boolean checkFlattenedNamesFree(
      TypeElement spec, WireShape wire, Map<String, String> renames, List<Flattened> flattened) {
    for (Flattened group : flattened) {
      if (wire.componentNamed(group.name()).isEmpty() || renames.containsValue(group.name())) {
        continue;
      }
      Diagnostics.error(
          processingEnv.getMessager(),
          spec,
          TAG,
          "@Flatten on '"
              + group.name()
              + "' spreads a component while the wire also carries a component named '"
              + group.name()
              + "'.",
          "A flattened component has no wire counterpart of its own (its record's components are"
              + " the wire's), so nothing sources that wire component.",
          "Remove the annotation to map the component as a whole, remove the wire component, or"
              + " point a @MapField rename at it from the domain component that feeds it.");
      return false;
    }
    return true;
  }

  /** A wire with fewer components than the domain's sources cannot carry a flattened group yet. */
  private void reportProjectionWithFlattened(
      TypeElement spec, TypeElement domain, WireShape wire, List<Flattened> flattened) {
    Diagnostics.error(
        processingEnv.getMessager(),
        spec,
        TAG,
        "'"
            + wire.element().getSimpleName()
            + "' has fewer components than '"
            + domain.getSimpleName()
            + "' spreads (not supported yet).",
        "A flattened group belongs to the full tier, where every source has a wire counterpart;"
            + " a wire with fewer components is a projection, whose write-back has no shape for a"
            + " group. Flattened: "
            + flattened.stream().map(Flattened::name).toList()
            + ".",
        "Add the missing wire components, or map the projection without the flattened"
            + " component.");
  }

  /**
   * A sparse update folds present wire properties into single-component edits; a flattened group
   * has no edit shape yet, so an {@code UpdateSpec} never forms one. Whether its marker is refused
   * or left inert depends on where the marker was written and on what this PATCH wire carries.
   *
   * <p>A <em>locally declared</em> marker is refused whatever this wire looks like: it is
   * vocabulary written for a spec that cannot use it, exactly as a local derived field or
   * {@code @OptionalBridge} is. An <em>inherited</em> one is judged against the wire rather than
   * waved through, which is where this rule parts company with those two. Refusing it outright
   * would report at a mix-in whose full spec needs the marker, and both remedies would break that
   * spec; staying silent whatever the wire looks like would trade one pointed refusal for a
   * dangling-property error per spread property, naming neither the marker nor the reason.
   *
   * <p>What separates the two is whether this bean carries any of the group's inner names with
   * nothing else to fill them. A bean declaring the group's own component instead, or omitting the
   * group altogether, carries none, so the marker is unused: inert, and the component patches whole
   * by identity wherever the bean has it. A bean carrying one is asking for the spread, and keeps
   * the refusal - including a bean that declares the component and an inner name both, which asks
   * for two readings of one component. What counts as filled is read under the renames in force, so
   * a property an unrelated rename points at is no evidence of a spread even where the group
   * happens to have a component of that name.
   */
  private boolean checkNoFlattened(
      TypeElement spec,
      TypeElement domain,
      DeclaredType domainDeclared,
      WireShape wire,
      Map<String, String> renames) {
    Set<String> sourced =
        componentNames(domain).stream()
            .map(name -> renames.getOrDefault(name, name))
            .collect(Collectors.toUnmodifiableSet());
    for (ExecutableElement method : specMembers(spec)) {
      if (!isFlattenMarker(method)) {
        continue;
      }
      MarkerGroup group = markerGroup(domain, domainDeclared, method);
      List<String> spread =
          group == null
              ? List.of()
              : componentNames(group.record()).stream()
                  .filter(inner -> !sourced.contains(inner))
                  .filter(inner -> wire.componentNamed(inner).isPresent())
                  .toList();
      if (!declaredLocally(method, spec) && spread.isEmpty()) {
        continue;
      }
      Diagnostics.error(
          processingEnv.getMessager(),
          method,
          TAG,
          "@Flatten on '"
              + method.getSimpleName()
              + "'"
              + inheritedNote(method, spec)
              + " has no meaning on a sparse UpdateSpec (not supported yet).",
          "A sparse update folds each present wire property into an edit of one domain component;"
              + " a flattened group would have to fold several properties into one nested"
              + " record, which no edit expresses."
              + (spread.isEmpty()
                  ? ""
                  : " '"
                      + wire.element().getSimpleName()
                      + "' carries "
                      + spread
                      + " with nothing else to source them, so the group is spread here rather"
                      + " than merely unused."),
          !spread.isEmpty()
              ? "Replace "
                  + spread
                  + " on '"
                  + wire.element().getSimpleName()
                  + "' with one '"
                  + method.getSimpleName()
                  + "' property, a getter and a setter over "
                  + ProcessorUtils.simpleTypeName(group.type())
                  + ", which patches the component whole; or map the pair with a full MappingSpec"
                  + " against a record wire, where the group can spread."
              : group == null
                  // Offering the mix-in placement here would bury a typo: an unmatched marker is
                  // inert on every tier, so the move would silence the mistake rather than fix it.
                  ? "Remove the @Flatten method: '"
                      + domain.getSimpleName()
                      + "' has no record component named '"
                      + method.getSimpleName()
                      + "' for it to spread."
                  : "Remove the @Flatten method, or move it to a mix-in a full MappingSpec also"
                      + " extends: an inherited marker this PATCH wire does not spread is inert.");
      return false;
    }
    return true;
  }

  /** The record a {@code @Flatten} marker would spread: the domain component's type and element. */
  private record MarkerGroup(TypeMirror type, TypeElement record) {}

  /**
   * The record a {@code @Flatten} marker would spread here, or null when it names no record
   * component of this domain - a marker speaking about a component only its sibling specs declare,
   * or one whose component is not a record. Either way there is nothing for this wire to spread;
   * {@link #collectFlattened} judges the same two shapes on the tiers that flatten, where a group
   * really is formed.
   *
   * <p>{@code domainDeclared} carries no substitution on the sparse path, where a generic domain is
   * already refused; it is threaded so the lookup reads the component's type the one way the rest
   * of the processor does.
   */
  private MarkerGroup markerGroup(
      TypeElement domain, DeclaredType domainDeclared, ExecutableElement marker) {
    RecordComponentElement component = componentNamed(domain, marker.getSimpleName().toString());
    if (component == null) {
      return null;
    }
    TypeMirror type = componentType(domainDeclared, component);
    TypeElement record = asRecord(type);
    return record == null ? null : new MarkerGroup(type, record);
  }

  /** A derived wire field: a spec default method named after a wire-only component. */
  private record DerivedField(String wireName) {}

  /** True for a zero-parameter {@code default} method returning {@code Getter} (any type args). */
  private static boolean isDerivedCandidate(
      Types types, TypeElement owner, ExecutableElement method) {
    return method.isDefault()
        && method.getParameters().isEmpty()
        && ProcessorUtils.returnTypeIn(types, (DeclaredType) owner.asType(), method)
            instanceof DeclaredType returnType
        && ((TypeElement) returnType.asElement()).getQualifiedName().contentEquals(GETTER);
  }

  /**
   * Counts the derived fields that bind here, for the registry's parse-capability arithmetic. A
   * derived field fills the wire component named after it, so a candidate whose name this wire does
   * not carry is inert and costs the wire nothing; counting it would make an ordinary full mapping
   * register as a projection and refuse to be nested. The mirror of {@link #domainSlots}'s rule for
   * a {@code @Flatten} marker, which likewise counts only where the domain has the component.
   */
  private static long derivedCandidateCount(
      ProcessingEnvironment env, TypeElement spec, Set<String> wireNames) {
    return specMembers(env.getElementUtils(), spec).stream()
        .filter(method -> isDerivedCandidate(env.getTypeUtils(), spec, method))
        .filter(method -> wireNames.contains(method.getSimpleName().toString()))
        .count();
  }

  /**
   * Collects the spec's derived wire fields: zero-parameter {@code default} methods returning
   * {@code Getter<Domain, WireComponentType>}, each named after a wire component with no domain
   * counterpart (the mirror of leaf methods, which are named after domain components). {@code
   * build} fills the component with the getter applied to the whole domain value; {@code parse}
   * ignores it. Returns null after reporting a malformed declaration.
   */
  private List<DerivedField> collectDerived(
      TypeElement spec,
      TypeElement domain,
      DeclaredType domainDeclared,
      WireShape wire,
      Map<String, String> renames,
      List<Flattened> flattened) {
    List<DerivedField> derived = new ArrayList<>();
    for (ExecutableElement method : specMembers(spec)) {
      if (!isDerivedCandidate(processingEnv.getTypeUtils(), spec, method)) {
        continue;
      }
      String name = method.getSimpleName().toString();
      // Every wire component takes exactly one source, and a flattened group sources its record's
      // components by name; a derived field of one of those names would be a second source.
      Flattened spreading =
          flattened.stream().filter(group -> group.inner().contains(name)).findFirst().orElse(null);
      if (spreading != null) {
        Diagnostics.error(
            processingEnv.getMessager(),
            method,
            TAG,
            "derived field '"
                + name
                + "' fills a wire component the flattened component '"
                + spreading.name()
                + "' already spreads into.",
            "Every wire component takes exactly one source, and '"
                + name
                + "' is a component of "
                + spreading.record().getSimpleName()
                + ", which '"
                + spreading.name()
                + "' spreads by name.",
            "Rename the derived field after a wire component no group fills, or remove the @Flatten"
                + " marker.");
        return null;
      }
      if (domain.getRecordComponents().stream()
          .anyMatch(c -> c.getSimpleName().contentEquals(name))) {
        // Reading as a leaf is an authoring hazard for the spec that wrote the method, not for one
        // that merely inherits it: a sibling whose domain happens to carry a component of that
        // name maps it as usual and never derives anything.
        if (!declaredLocally(method, spec)) {
          continue;
        }
        Diagnostics.error(
            processingEnv.getMessager(),
            method,
            TAG,
            "default method '" + name + "' returns a Getter but is named after a domain component.",
            "The name decides what a default method declares: a leaf is named after a DOMAIN"
                + " component and returns ValidatedPrism<WireComponent, DomainComponent>; a"
                + " derived wire field is named after a wire component with NO domain counterpart"
                + " and returns Getter<"
                + domain.getSimpleName()
                + ", WireComponentType>. Named '"
                + name
                + "', this method reads as a leaf, but a leaf never returns Getter.",
            "Return a ValidatedPrism to make it a leaf, or rename the method after the wire-only"
                + " component it derives.");
        return null;
      }
      if (wire.direction() == WireShape.Direction.PARSE_ONLY) {
        // A derived field fills a wire component on build, and a parse-only mapping builds
        // nothing, so it has nothing to do. An inherited one stays inert, as everywhere else.
        if (!declaredLocally(method, spec)) {
          continue;
        }
        reportDerivedOnParseOnly(method, wire);
        return null;
      }
      WireShape.WireComponent wireComponent = wire.componentNamed(name).orElse(null);
      if (wireComponent == null) {
        // A derived field is named for the wire, as a rename's 'to' is, so a shared vocabulary
        // binds it only where that wire carries the component: an inherited one this wire omits is
        // inert, and nothing derives it here. A projection stays refused for the derived fields it
        // does carry, which are the ones this spec can actually fill.
        if (!declaredLocally(method, spec)) {
          continue;
        }
        Diagnostics.error(
            processingEnv.getMessager(),
            method,
            TAG,
            "derived field method '"
                + name
                + "' names no component of "
                + wire.element().getSimpleName()
                + ".",
            "A default method returning Getter declares a derived wire field, so its name must be"
                + " the wire component build fills. Found on "
                + wire.element().getSimpleName()
                + ": "
                + wire.componentNames()
                + ".",
            "Rename the method after the wire component it derives, or remove it.");
        return null;
      }
      DeclaredType returnType = (DeclaredType) memberTypeIn(spec, method);
      // A type argument is never primitive, so a primitive component takes its wrapper, which
      // build unboxes into it.
      TypeMirror derivedType = boxed(wireComponent.type());
      boolean shapeMatches =
          returnType.getTypeArguments().size() == 2
              && processingEnv
                  .getTypeUtils()
                  .isSameType(returnType.getTypeArguments().getFirst(), domainDeclared)
              && processingEnv
                  .getTypeUtils()
                  .isSameType(returnType.getTypeArguments().get(1), derivedType);
      if (!shapeMatches) {
        Diagnostics.error(
            processingEnv.getMessager(),
            method,
            TAG,
            "derived field '"
                + name
                + "' must return Getter<"
                + domain.getSimpleName()
                + ", "
                + ProcessorUtils.qualifiedTypeName(derivedType)
                + "> but returns '"
                + ProcessorUtils.qualifiedTypeName(memberTypeIn(spec, method))
                + "'.",
            "build fills the wire component by applying the getter to the whole domain value, so"
                + " the first type argument must be the domain record and the second the wire"
                + " component's type.",
            "Declare 'default Getter<"
                + domain.getSimpleName()
                + ", "
                + ProcessorUtils.qualifiedTypeName(derivedType)
                + "> "
                + name
                + "()'.");
        return null;
      }
      if (renames.containsValue(name)) {
        String renameSource =
            renames.entrySet().stream()
                .filter(e -> e.getValue().equals(name))
                .findFirst()
                .orElseThrow()
                .getKey();
        Diagnostics.error(
            processingEnv.getMessager(),
            method,
            TAG,
            "derived field '"
                + name
                + "' fills a wire component the @MapField rename on '"
                + renameSource
                + "' also targets.",
            "Each wire component takes exactly one source; the rename routes a domain component to"
                + " it while the derived getter computes it from the whole domain value.",
            "Point the rename at a distinct wire component, or remove the derived method.");
        return null;
      }
      derived.add(new DerivedField(name));
    }
    return derived;
  }

  /**
   * A derived field on a parse-only mapping has nothing to fill: it computes a wire component for
   * {@code build}, which the mapping does not have, and {@code parse} ignores it.
   */
  private void reportDerivedOnParseOnly(ExecutableElement method, WireShape wire) {
    String wireName = wire.element().getSimpleName().toString();
    Diagnostics.error(
        processingEnv.getMessager(),
        method,
        TAG,
        "derived field '"
            + method.getSimpleName()
            + "' has nothing to fill: '"
            + wireName
            + "' maps parse-only.",
        "A default method returning Getter computes a wire component for build, and '"
            + wireName
            + "' is never built, having getters and no way to be written; parse ignores a derived"
            + " field, so this one would never run.",
        "Remove the method, or give '"
            + wireName
            + "' setters or a builder, so the mapping builds it too.");
  }

  /**
   * A projection cannot carry derived fields: its {@code asLens()} writes wire values straight back
   * into the domain, but {@code build} recomputes a derived component, so the write-back could
   * never honour the value being set (an unlawful lens).
   */
  private void reportProjectionWithDerived(
      TypeElement spec, TypeElement domain, WireShape wire, List<DerivedField> derived) {
    Diagnostics.error(
        processingEnv.getMessager(),
        spec,
        TAG,
        "'" + wire.element().getSimpleName() + "' combines a projection with derived fields.",
        "Setting the derived fields "
            + derived.stream().map(DerivedField::wireName).toList()
            + " aside, '"
            + wire.element().getSimpleName()
            + "' has fewer components than '"
            + domain.getSimpleName()
            + "', which is the projection shape. The projection write-back (asLens or patch)"
            + " writes wire values back into the domain, but build recomputes a derived"
            + " component, so the write-back could never honour the value being set.",
        "Remove the derived methods and map the smaller wire as a plain projection, or add wire"
            + " components until every domain component keeps a counterpart.");
  }

  private List<Correspondence> classify(
      TypeElement spec,
      List<RegisteredSpec> registry,
      TypeElement domain,
      DeclaredType domainDeclared,
      WireShape wire,
      Map<String, String> renames,
      List<DerivedField> derived,
      List<Flattened> flattened,
      List<OneofGroup> oneofs) {
    List<WireShape.WireComponent> wireComponents = wire.components();

    if (wireComponents.size() - derived.size() != wireSlots(domain, flattened, oneofs)) {
      Diagnostics.error(
          processingEnv.getMessager(),
          spec,
          TAG,
          "'"
              + wire.element().getSimpleName()
              + "' has more components than '"
              + domain.getSimpleName()
              + (flattened.isEmpty()
                  ? "'"
                  : "' fills, flattened "
                      + flattened.stream().map(Flattened::name).toList()
                      + " included")
              + ", leaving "
              + unfilled(domain, wire, renames, derived, flattened, oneofs)
              + " unfilled.",
          "build must fill every wire component from a domain source or a derived field, and the"
              + " extras have neither. A wire with fewer components maps as a projection (Lens"
              + " tier).",
          // A message's fields are protoc's to declare, and a flattened group never spreads
          // across a bean.
          wire.components().stream().anyMatch(component -> component.field().isPresent())
              ? "Add matching domain components (for a oneof, one named after it, a sealed interface"
                  + " with a record named after each member, or an Optional one for each member),"
                  + " a @MapField rename where a name differs, or derived fields ('default"
                  + " Getter<"
                  + domain.getSimpleName()
                  + ", ComponentType>' methods named after the extras that are members of no"
                  + " oneof)."
              : "Remove the extra wire components, add matching domain components (or a"
                  + " @MapField rename where a name differs), declare derived fields ('default"
                  + " Getter<"
                  + domain.getSimpleName()
                  + ", ComponentType>' methods named after the extras), or spread a nested"
                  + " domain component across the extras with an '@Flatten' marker named after"
                  + " it.");
      return null;
    }

    List<Correspondence> result =
        classifyDomain(
            spec,
            registry,
            domain,
            domainDeclared,
            wire,
            renames,
            flattened,
            oneofs,
            spec.getTypeParameters().isEmpty() ? Need.BOTH : Need.GENERIC);
    if (result == null) {
      return null;
    }
    for (DerivedField field : derived) {
      // Diagnostics in collectDerived guarantee the derived names are disjoint from the
      // domain-sourced claims, and the count check above that together they cover the wire.
      result.add(derivedCorrespondence(spec, field));
    }
    return result;
  }

  /**
   * The wire components nothing names as its source, in the wire's order: no domain component,
   * under its own name or its rename, no component of a flattened group, no member of a oneof a
   * sealed component maps, and no derived field. A wire wider than its sources has at least one, so
   * the refusal can name what to fill or remove.
   */
  private static List<String> unfilled(
      TypeElement domain,
      WireShape wire,
      Map<String, String> renames,
      List<DerivedField> derived,
      List<Flattened> flattened,
      List<OneofGroup> oneofs) {
    Set<String> sourced =
        Stream.of(
                componentNames(domain).stream()
                    .flatMap(
                        name ->
                            Optional.ofNullable(flattenedNamed(flattened, name))
                                .map(group -> group.inner().stream())
                                .orElseGet(() -> Stream.of(name)))
                    .map(name -> renames.getOrDefault(name, name)),
                oneofs.stream()
                    .flatMap(group -> group.pairs().stream())
                    .map(pair -> pair.member().name()),
                derived.stream().map(DerivedField::wireName))
            .flatMap(names -> names)
            .collect(Collectors.toSet());
    return wire.componentNames().stream().filter(name -> !sourced.contains(name)).toList();
  }

  /**
   * Classifies every domain component against the wire: its counterpart by name or rename, claimed
   * once, and a flattened component through each component of its record. Shared by the full tier,
   * which has already checked that no wire component is left over, and the parse-only tier, which
   * reads the components the domain needs and ignores any other getter, having nothing to fill. A
   * component mapping a protobuf-java oneof whole ({@code oneofs}) contributes an arm per member.
   * Nested specs resolve against those serving {@code need}.
   */
  private List<Correspondence> classifyDomain(
      TypeElement spec,
      List<RegisteredSpec> registry,
      TypeElement domain,
      DeclaredType domainDeclared,
      WireShape wire,
      Map<String, String> renames,
      List<Flattened> flattened,
      List<OneofGroup> oneofs,
      Need need) {
    List<Correspondence> result = new ArrayList<>();
    Map<String, String> claimedWire = new LinkedHashMap<>();
    List<String> domainNames = componentNames(domain);
    for (RecordComponentElement domainComponent : domain.getRecordComponents()) {
      String name = domainComponent.getSimpleName().toString();
      OneofGroup oneof = oneofNamed(oneofs, name);
      if (oneof != null) {
        // The oneof's members are claimed by the component, so no other component can take one.
        oneof.pairs().forEach(pair -> claimedWire.put(pair.member().name(), name));
        if (reportedNullableOneof(spec, registry, domain, wire, oneof, need)) {
          return null;
        }
        List<Correspondence> arms = oneofCorrespondences(spec, registry, oneof, need);
        if (arms == null) {
          return null;
        }
        result.addAll(arms);
        continue;
      }
      Flattened group = flattenedNamed(flattened, name);
      if (group == null) {
        Correspondence resolved =
            classifyComponent(
                spec,
                registry,
                domain,
                domainDeclared,
                spec,
                domainNames,
                null,
                wire,
                renames,
                claimedWire,
                domainComponent,
                need);
        if (resolved == null) {
          return null;
        }
        result.add(resolved);
        continue;
      }
      // A flattened component contributes one correspondence per component of its record, each
      // resolved against the wire exactly as a top-level component would be, and tagged with the
      // group so build reads through it and parse assembles it. The members are contiguous and in
      // the record's declaration order, which is what the group's ladder and constructor need.
      if (reportedNullableFlattened(spec, domain, group)) {
        return null;
      }
      Group tag = group.group();
      List<String> innerNames = componentNames(group.record());
      for (RecordComponentElement inner : group.record().getRecordComponents()) {
        Correspondence resolved =
            classifyComponent(
                spec,
                registry,
                group.record(),
                group.type(),
                domain,
                innerNames,
                tag,
                wire,
                renames,
                claimedWire,
                inner,
                need);
        if (resolved == null) {
          return null;
        }
        result.add(resolved.in(tag));
      }
    }
    return result;
  }

  /** A derived wire field's correspondence: build fills it through the spec's getter. */
  private Correspondence derivedCorrespondence(TypeElement spec, DerivedField field) {
    return new Correspondence(
        field.wireName(), field.wireName(), Kind.DERIVED, leafCall(spec, field.wireName()));
  }

  /**
   * Classifies one record component of {@code owner} (the domain, or a flattened component's
   * record) against the wire: its wire counterpart by name or rename, claimed once, then resolved
   * by {@link #resolveCorrespondence}. Reports and returns null when the component has no
   * counterpart or the counterpart is already taken. {@code arguments} is where the owner's type
   * arguments are written: the spec for the domain, or the domain for a flattened component's
   * record.
   */
  private Correspondence classifyComponent(
      TypeElement spec,
      List<RegisteredSpec> registry,
      TypeElement owner,
      DeclaredType ownerDeclared,
      Element arguments,
      List<String> ownerNames,
      Group group,
      WireShape wire,
      Map<String, String> renames,
      Map<String, String> claimedWire,
      RecordComponentElement component,
      Need need) {
    String name = component.getSimpleName().toString();
    // The component as an error names it: the domain path, which for a group member runs
    // through the flattened component (address.street), as its located failures will.
    String source = group == null ? name : group.name() + "." + name;
    String wireName = renames.getOrDefault(name, name);
    TypeMirror domainType = componentType(ownerDeclared, component);
    WireShape.WireComponent wireComponent = wire.componentNamed(wireName).orElse(null);
    if (wireComponent == null) {
      // A component with a method of its own, such as a leaf or a bridge marker, cannot take a
      // rename marker beside it, so the rename goes on that method. One overriding a rename
      // declared on a supertype has dropped it, since an override does not carry its annotations.
      ExecutableElement existing = sameNamedMember(spec, name).orElse(null);
      ExecutableElement dropped = existing == null ? null : overriddenRename(spec, existing);
      // A record component with no counterpart may be a nested record the wire carries flat:
      // the shape @Flatten exists for, so the fix names it where it could apply, which is not
      // where a method of the component's, such as a leaf converting it whole, is in the way.
      String flattenOffer =
          group == null && existing == null && asRecord(domainType) != null
              ? " Or, if the wire carries the components of "
                  + ProcessorUtils.simpleTypeName(domainType)
                  + " as flat fields, spread it with '@Flatten "
                  + ProcessorUtils.simpleTypeName(domainType)
                  + " "
                  + name
                  + "();'."
              : "";
      Diagnostics.error(
          processingEnv.getMessager(),
          spec,
          TAG,
          "domain field '"
              + owner.getSimpleName()
              + "."
              + name
              + "'"
              + (group == null ? "" : " (spread from '" + group.name() + "')")
              + " has no wire counterpart named '"
              + wireName
              + "'.",
          "Found on "
              + wire.element().getSimpleName()
              + ": "
              + wire.componentNames()
              + "."
              + (dropped == null
                  ? ""
                  : " '"
                      + name
                      + "()' overrides the @MapField rename in '"
                      + dropped.getEnclosingElement().getSimpleName()
                      + "', and an override does not carry the annotation over."),
          "Align the component names, or " + renameFix(spec, existing, dropped) + flattenOffer);
      return null;
    }
    String previousSource = claimedWire.putIfAbsent(wireName, source);
    if (previousSource != null) {
      Diagnostics.error(
          processingEnv.getMessager(),
          spec,
          TAG,
          "domain components '"
              + previousSource
              + "' and '"
              + source
              + "' both map to wire component '"
              + wireName
              + "'.",
          "Each wire component takes exactly one domain source; a @MapField rename may not"
              + " collide with another component's mapping.",
          "Point the rename at a distinct wire component.");
      return null;
    }
    // A read-only property is only ever parsed, so whatever nests there need only parse.
    return resolveCorrespondence(
        spec,
        registry,
        owner,
        wire,
        name,
        wireName,
        wireComponent.type(),
        domainType,
        arguments,
        ownerNames,
        wire.readOnly(wireName) ? Need.PARSE : need,
        false);
  }

  /**
   * How a component with no wire counterpart is renamed: by a marker, or, where it has a method of
   * its own ({@link #sameNamedMember}), on that method, with the target of a rename the method
   * dropped by overriding it where there is one. A method that already renames to a component this
   * wire lacks is inherited, since a declared one would have been refused, so the spec overrides it
   * with a rename of its own, leaving the mix-in to the specs whose wire it names.
   */
  private static String renameFix(
      TypeElement spec, ExecutableElement existing, ExecutableElement dropped) {
    if (existing == null) {
      return "add a '@MapField(to = ...)' rename on the spec.";
    }
    return existing.getAnnotation(MapField.class) == null
        ? "annotate "
            + memberIn(existing, spec)
            + " with '@MapField(to = "
            + (dropped == null ? "..." : "\"" + dropped.getAnnotation(MapField.class).to() + "\"")
            + ")'."
        : "override "
            + memberIn(existing, spec)
            + " on the spec, with a '@MapField(to = ...)' of its own.";
  }

  /**
   * A {@code @MapField} declaration on one of the spec's supertypes that {@code method} overrides,
   * or null. The spec reads its members as they stand after overriding, so a rename declared on a
   * marker the leaf overrides is never seen, and the diagnostic that follows names why.
   */
  private ExecutableElement overriddenRename(TypeElement spec, ExecutableElement method) {
    Deque<TypeMirror> pending = new ArrayDeque<>(spec.getInterfaces());
    while (!pending.isEmpty()) {
      TypeElement type = (TypeElement) ((DeclaredType) pending.pop()).asElement();
      for (ExecutableElement candidate : ElementFilter.methodsIn(type.getEnclosedElements())) {
        if (candidate.getAnnotation(MapField.class) != null
            && processingEnv.getElementUtils().overrides(method, candidate, spec)) {
          return candidate;
        }
      }
      pending.addAll(type.getInterfaces());
    }
    return null;
  }

  /**
   * How many wire components the domain's sources call for: one per component, except that a
   * flattened component calls for one per component of its record, and a component mapping a
   * protobuf-java oneof for one per member.
   */
  private static int wireSlots(
      TypeElement domain, List<Flattened> flattened, List<OneofGroup> oneofs) {
    int slots = domain.getRecordComponents().size() - flattened.size() - oneofs.size();
    for (OneofGroup group : oneofs) {
      slots += group.pairs().size();
    }
    for (Flattened group : flattened) {
      slots += group.inner().size();
    }
    return slots;
  }

  private static Flattened flattenedNamed(List<Flattened> flattened, String name) {
    return flattened.stream().filter(group -> group.name().equals(name)).findFirst().orElse(null);
  }

  /**
   * Resolves one domain-component/wire-component pair to its correspondence by {@link
   * #resolvePair}, or, for a domain {@code Optional} against a nullable wire member, through the
   * Optional bridge, whose present value resolves by that same rule — reporting and returning null
   * when nothing usable exists. Shared by the full tier ({@link #classify}) and the wire-driven
   * tiers ({@link #classifyWire}), so a projection resolves exactly like a full-tier component.
   * {@code arguments} is where the type arguments {@code domainType} is instantiated with are
   * written.
   */
  private Correspondence resolveCorrespondence(
      TypeElement spec,
      List<RegisteredSpec> registry,
      TypeElement domain,
      WireShape wire,
      String name,
      String wireName,
      TypeMirror declared,
      TypeMirror domainType,
      Element arguments,
      List<String> domainNames,
      Need need,
      boolean projection) {
    // A protobuf-java message field reads as its wrapper type where the domain holds a reference:
    // its getter's value boxes and its setter's argument unboxes, so a leaf over the wrapper
    // converts it, as the class protoc wrote cannot be changed to declare the wrapper.
    TypeMirror wireType =
        messageField(wire, wireName).isPresent() && !domainType.getKind().isPrimitive()
            ? boxed(declared)
            : declared;
    // Optional bridge: a domain Optional<DE> maps to a nullable wire component PE. Empty <->
    // null/absent; the present value maps as the pair (PE, DE) would unbridged.
    //
    // A bean wire takes it automatically, since bean conventions leave Optional off property
    // types. A record wire takes it only where the spec asked, by @OptionalBridge: on a record,
    // null is a defect by default and that stays the default. A leaf over the whole Optional still
    // wins, as the more specific declaration. The bridge's shape is one no rung of resolvePair
    // takes, so asking it first changes no other pair's resolution.
    TypeMirror optionalElement = bridgedArgument(spec, wire, name, wireType, domainType);
    MemberSite member = new MemberSite(spec, registry, domain, wire, name, wireName, need);
    if (optionalElement != null) {
      Correspondence bridged =
          resolveBridge(
              spec,
              registry,
              domain,
              wire,
              name,
              wireName,
              declared,
              domainType,
              optionalElement,
              need);
      return bridged == null
              || reportedNullIntoBuild(member, arguments, wireType, domainType, bridged)
          ? null
          : bridged;
    }
    PairResolution resolved =
        resolvePair(
            spec,
            registry,
            name,
            wireName,
            wireType,
            domainType,
            need,
            // A read-only property under the component's own name has its marker there already.
            leafSite(
                wire.readOnly(wireName) && name.equals(wireName)
                    ? LeafSite.READ_ONLY_MARKER
                    : LeafSite.PLAIN,
                spec,
                name,
                wireName,
                domainType));
    if (resolved.reported()) {
      return null;
    }
    if (resolved.correspondence() == null) {
      // A container lifts its elements one by one, so the leaf and the spec that would give it a
      // source are over its elements, exactly as for a bridged one.
      LeafOffer offer = leafOffer(spec, name, wireType, domainType);
      Diagnostics.error(
          processingEnv.getMessager(),
          spec,
          TAG,
          "target field '"
              + wire.element().getSimpleName()
              + "."
              + wireName
              + "' has no usable source.",
          "The types differ ("
              + ProcessorUtils.qualifiedTypeName(wireType)
              + " vs "
              + ProcessorUtils.qualifiedTypeName(domainType)
              + ") and no matching leaf method was found."
              + leafNearMissHint(spec, name, wireType, domainType)
              + (hasPrimitive(wireType, domainType) ? PRIMITIVE_REASON : "")
              + liftingRuleHint(spec, name, wireType, domainType)
              + unusableSpecHint(spec, registry, offer.wire(), offer.domain(), need)
              + " Found on "
              + domain.getSimpleName()
              + ": "
              + domainNames
              + ".",
          (hasPrimitive(wireType, domainType)
                  ? primitiveFix(member, wireType, domainType)
                  : referenceFix(member, wireType, domainType))
              + (projection
                  ? " On a projection, a leaf's write-back can fail, so the projection"
                      + " maps through the validated patch(domain, wire), never asLens()."
                  : ""));
      return null;
    }
    Correspondence correspondence =
        resolved
            .correspondence()
            .withBuiltType(
                builtType(
                    spec, registry, name, need, wireType, domainType, resolved.correspondence()));
    if (reportedNullIntoBuild(member, arguments, wireType, domainType, correspondence)) {
      return null;
    }
    if (correspondence.kind() == Kind.IDENTITY
        && wire instanceof WireShape.RecordShape record
        && readsNullableIntoNonNull(
            spec,
            arguments,
            domain,
            record,
            name,
            wireName,
            declared,
            domainType,
            correspondence.scan())) {
      return correspondence.readingNullableIntoNonNull();
    }
    return correspondence;
  }

  /**
   * Refuses a leg whose {@code build} would hand on a {@code null} it cannot take, and answers
   * whether it did. The domain's component may be null ({@link #nullableSource}) where the leg
   * converts it through a leaf, a nested spec or a lifted container ({@link
   * #reportNullableIntoLeg}), maps an {@code Optional} ({@link #reportNullableOptional}), or copies
   * it into a site that takes no null ({@link #reportedNullableCopy}). Or an element inside it, or
   * a lifted map's key, declared nullable, may reach a lifted leg's leaf or spec, or be copied into
   * a site whose element rules a null out ({@link #reportedNullableElements}).
   *
   * <p>Absence in a mapping is an {@code Optional}, which the bridge carries to the wire's {@code
   * null} and back, and {@code parse} refuses every null read no bridge excuses. So such a null can
   * only come from the caller, and {@code build} would throw on it or hand the wire a value its
   * type says it cannot hold. Only build writes the wire: a mapping that only parses, such as a
   * FieldMask update, is never refused.
   *
   * <p>The switches here, like {@link #reportNullableIntoLeg}'s and {@link
   * #reportedNullableElements}'s, route the kinds they do not list through a {@code default} arm,
   * as the Kind canary records: {@code DERIVED} and {@code ONEOF} never reach {@link
   * #resolveCorrespondence}.
   */
  private boolean reportedNullIntoBuild(
      MemberSite member,
      Element arguments,
      TypeMirror wireType,
      TypeMirror domainType,
      Correspondence c) {
    if (member.need() == Need.PARSE) {
      return false;
    }
    Optional<NullableSource> source =
        nullableSource(member.spec(), arguments, member.domain(), member.name(), domainType);
    if (source.isEmpty()) {
      return reportedNullableElements(member, arguments, wireType, domainType, c)
          || reportedNullableArguments(member, arguments, wireType, domainType, c);
    }
    return switch (c.kind()) {
      case IDENTITY -> {
        if (reportedNullableCopy(member, source.get(), wireType, domainType)) {
          yield true;
        }
        yield reportedNullableElements(member, arguments, wireType, domainType, c);
      }
      case OPTIONAL, OPTIONAL_BRIDGE -> {
        reportNullableOptional(member, source.get());
        yield true;
      }
      default -> {
        reportNullableIntoLeg(member, source.get(), wireType, domainType, c);
        yield true;
      }
    };
  }

  /**
   * Refuses a type argument that crosses a nested spec where one side may hold a {@code null} the
   * other rules out, and answers whether it did. The spec takes the value it is handed as it
   * declares its domain, so a type argument the domain declares nullable may not stand where the
   * spec's domain rules a null out: an argument it declares non-null, a type variable whose own
   * bound does ({@link NullableAnnotations#nonNullReason}), or a type variable an element-mapped
   * spec's leaf converts, whose build takes no null ({@link #leafConverted}). And it builds its
   * wire as it declares it, its type variables bound to the domain's arguments, so a type argument
   * it builds nullable may not land where the wire's site rules a null out. A leg a leaf converts,
   * a copy and a {@code Map}'s keys cross no spec.
   */
  private boolean reportedNullableArguments(
      MemberSite member,
      Element arguments,
      TypeMirror wireType,
      TypeMirror domainType,
      Correspondence c) {
    Types types = processingEnv.getTypeUtils();
    Elements elements = processingEnv.getElementUtils();
    RecordComponentElement component = componentNamed(member.domain(), member.name());
    Written value =
        new Written(
            component.getAccessor().getReturnType(),
            domainType,
            List.of(component),
            writtenScopes(member.spec(), arguments));
    Optional<CopySite> site = copySite(member, wireType);
    Correspondence leg = c;
    if (c.kind() == Kind.OPTIONAL_BRIDGE) {
      // The present value as the bridge resolved it: an Optional<? extends List<Code>> holds a
      // list.
      value = value.typeArguments().getFirst().throughWildcard();
      leg = c.present();
    }
    Kind kind = leg.kind();
    if (kind == Kind.IDENTITY || kind == Kind.MAP_KEYS) {
      return false;
    }
    TypeMirror[] pair =
        kind == Kind.LEAF
            ? new TypeMirror[] {wireType, value.instantiated()}
            : liftedParts(member, wireType, value.instantiated());
    if (findLeaf(member.spec(), member.name(), pair[0], pair[1]) != null) {
      return false;
    }
    Written part = crossing(value, kind, types, elements);
    return servingCandidates(member.spec(), member.registry(), pair[0], pair[1], member.need())
        .chosen()
        .stream()
        .findFirst()
        .map(
            nested ->
                reportedNullableArgumentsThrough(member, arguments, kind, part, site, pair, nested))
        .orElse(false);
  }

  /**
   * {@link #reportedNullableArguments} through {@code nested}, the spec the leg nests: what it is
   * handed ({@code part}), and what it builds into the wire's {@code site}, or into the canonical
   * constructor's parameter that writes it.
   */
  private boolean reportedNullableArgumentsThrough(
      MemberSite member,
      Element arguments,
      Kind kind,
      Written part,
      Optional<CopySite> site,
      TypeMirror[] pair,
      RegisteredSpec nested) {
    Types types = processingEnv.getTypeUtils();
    Elements elements = processingEnv.getElementUtils();
    Optional<NullnessReading.HandedArgument> handed =
        NullnessReading.handedArgument(
            part,
            nested.domain(),
            "",
            writtenScopes(nested.spec(), nested.spec()),
            leafConverted(nested.spec()));
    if (handed.isPresent()) {
      reportNullableHandedArgument(member, arguments, kind, nested, handed.get());
      return true;
    }
    Map<Element, TypeMirror> bindings =
        nested.generic()
            ? threadedBindings(member.spec(), nested, pair[1], pair[0]).orElseThrow()
            : Map.of();
    Optional<NullnessReading.BuiltArgument> built =
        site.flatMap(
            copy ->
                NullnessReading.builtArgument(
                    nested.wire(),
                    bindings,
                    crossing(copy.type(), kind, types, elements),
                    copy.parameter()
                        .map(parameter -> crossing(parameter.type(), kind, types, elements)),
                    types,
                    elements));
    built.ifPresent(
        argument ->
            reportNullableBuiltArgument(
                member,
                kind,
                nested,
                argument.toParameter() ? site.get().parameter().orElseThrow() : site.get(),
                argument));
    return built.isPresent();
  }

  /**
   * The part of a domain or wire value a nested spec crosses: the value itself for a leaf leg, or
   * the element, value or present value a lifted container hands it one by one.
   */
  private static Written crossing(Written value, Kind kind, Types types, Elements elements) {
    return switch (kind) {
      case ARRAY ->
          value.element(NullScan.of(value.instantiated(), types, elements), types, elements);
      case MAP, MAP_ENTRIES -> value.typeArguments().get(1);
      case ELEMENTS, OPTIONAL -> value.typeArguments().getFirst();
      default -> value;
    };
  }

  /**
   * The type variables an element-mapped spec's leaves convert to, each with the first leaf that
   * does: the {@code A} each abstract {@code ValidatedPrism<B, A>} leaf returns, whose build takes
   * no {@code null}. Each leaf is read under the spec, so a mix-in's leaf names the spec's own
   * variable, as the spec's domain does, and not the mix-in's, which a {@code P items()} leaf
   * declares no {@code A} for at all.
   */
  private Map<Element, ExecutableElement> leafConverted(TypeElement spec) {
    // Keyed by the element of what each leaf converts to: a type variable's is the variable.
    Map<Element, ExecutableElement> converted = new LinkedHashMap<>();
    for (ExecutableElement leaf : abstractLeaves(spec)) {
      // abstractLeaves keeps a leaf whose return under the spec is a ValidatedPrism<B, A> alone.
      DeclaredType prism = (DeclaredType) memberTypeIn(spec, leaf);
      converted.putIfAbsent(
          processingEnv.getTypeUtils().asElement(prism.getTypeArguments().get(1)), leaf);
    }
    return converted;
  }

  /** What a leg hands a nested spec, as a refusal names it: its value, or its parts. */
  private static String crossed(Kind kind) {
    return switch (kind) {
      case LEAF -> "it";
      case MAP, MAP_ENTRIES -> "its values";
      case OPTIONAL -> "the value it holds";
      default -> "its elements";
    };
  }

  /**
   * Refuses a nullable type argument handed to a nested spec that rules a null out there ({@link
   * NullnessReading.Ruling}): as the spec declares it, by a type variable's non-null bound, or as a
   * type variable its leaf converts. Where the domain's own type argument wrote the {@code
   * Nullable}, the fix is made there. A fix on the spec lets the null in, so the spec's own types
   * must then take it.
   */
  private void reportNullableHandedArgument(
      MemberSite member,
      Element arguments,
      Kind kind,
      RegisteredSpec nested,
      NullnessReading.HandedArgument argument) {
    String spelt = "'" + member.domain().getSimpleName() + "." + member.name() + "'";
    String type = ProcessorUtils.simpleTypeName(argument.nullable().counted());
    String spec = "the spec '" + nested.describe() + "'";
    boolean fromArgument = argument.nullable().fromArgument();
    String rules;
    String fix;
    switch (argument.ruling()) {
      case NullnessReading.Ruling.Converted converted -> {
        rules =
            "its leaf '"
                + converted.leaf().getSimpleName()
                + "()' converts its type variable "
                + converted.variable().asElement().getSimpleName()
                + ", whose build takes no null";
        fix = "";
      }
      case NullnessReading.Ruling.Bounded bounded -> {
        String name = bounded.variable().asElement().getSimpleName().toString();
        rules =
            "the bound of its type variable "
                + name
                + " "
                + NullnessReading.nonNullBecause(processingEnv, bounded.reason());
        fix =
            "; or declare "
                + name
                + " extends "
                + nullableBound(bounded.variable().getUpperBound())
                + " on "
                + spec
                + ", whose own types must then take it";
      }
      case NullnessReading.Ruling.Declared declared -> {
        NonNullSite site =
            new NonNullSite(
                spec,
                declared.named() + " on " + spec,
                declared.type(),
                nested.spec(),
                declared.reason());
        rules = site.declaration() + " " + NullnessReading.nonNullBecause(processingEnv, site);
        fix = "; or " + nullableFix(site) + ", whose own types must then take it";
      }
    }
    Diagnostics.error(
        processingEnv.getMessager(),
        member.spec(),
        TAG,
        "domain field "
            + spelt
            + " declares the type argument "
            + type
            + " @Nullable"
            + (fromArgument ? " through its type argument" : "")
            + ", and build passes "
            + crossed(kind)
            + " to "
            + spec
            + ", which maps "
            + ProcessorUtils.simpleTypeName(nested.domain())
            + ".",
        "The spec's build takes the value as it declares it, and "
            + rules
            + ", so it would hand on a null its own types rule out.",
        (fromArgument
                ? "Declare it non-null in the type argument "
                    + argumentsWhere(member.spec(), arguments)
                    + " gives "
                    + spelt
                : "Declare that type argument non-null in " + spelt)
            + ", if build never meets a null there"
            + fix
            + ".");
  }

  /**
   * A type variable's bound as a fix rewrites it to take a {@code null}: each bound of an
   * intersection marked, since one non-null bound keeps the whole non-null.
   */
  private static String nullableBound(TypeMirror bound) {
    return (bound instanceof IntersectionType intersection
            ? intersection.getBounds().stream()
            : Stream.of(bound))
        .map(each -> "@Nullable " + ProcessorUtils.simpleTypeName(each))
        .collect(Collectors.joining(" & "));
  }

  /**
   * Refuses a nullable type argument a nested spec builds into a wire site that rules a null out
   * there: the site's own type argument, the one the spec gives it, or the bound of a type variable
   * it sits inside ({@link NullnessReading#rulingSites}).
   */
  private void reportNullableBuiltArgument(
      MemberSite member,
      Kind kind,
      RegisteredSpec nested,
      CopySite site,
      NullnessReading.BuiltArgument argument) {
    String spelt = "'" + member.domain().getSimpleName() + "." + member.name() + "'";
    Written to = argument.ruling();
    Optional<NullableAnnotations.NonNullReason> reason = to.nonNullReason();
    NonNullSite asWritten =
        to.fromArgument()
            ? new NonNullSite(
                site.member(),
                "the type argument "
                    + ProcessorUtils.simpleTypeName(to.counted())
                    + " the spec gives "
                    + site.declaration(),
                to.counted(),
                member.spec(),
                reason.orElseThrow())
            : new NonNullSite(
                site.member(),
                argument.named() + " in " + site.declaration(),
                to.declared(),
                site.declaredBy(),
                reason.orElseThrow());
    List<NonNullSite> ruling =
        NullnessReading.withBound(
            to, argument.what(), site.member(), site.declaration(), site.declaredBy(), asWritten);
    Diagnostics.error(
        processingEnv.getMessager(),
        member.spec(),
        TAG,
        "the spec '"
            + nested.describe()
            + "' builds "
            + ProcessorUtils.simpleTypeName(nested.wire())
            + " with the "
            + argument.what()
            + " "
            + ProcessorUtils.simpleTypeName(argument.nullable())
            + " @Nullable from "
            + spelt
            + ", and build copies "
            + crossed(kind)
            + " to "
            + site.member()
            + ".",
        "The spec builds the wire as it declares it, its type variables standing for the domain's"
            + " arguments, and "
            + ruling.getFirst().declaration()
            + " "
            + NullnessReading.nonNullBecause(processingEnv, ruling.getFirst())
            + ", so build would hand the wire a null its type says it cannot hold.",
        "Give the two one nullness: "
            + ruling.stream().map(this::nullableFix).collect(Collectors.joining(", and "))
            + "; or declare the type argument of "
            + spelt
            + " non-null, if build never meets a null there.");
  }

  /**
   * A domain component {@code build} may meet as {@code null}, as a refusal names it: {@code
   * spelt}, its {@code 'Record.name'}; {@code declared}, how it says so; {@code nonNull}, the fix
   * that rules the null out; and {@code bridgeable}, whether holding it as an {@code Optional} is a
   * fix, which it is for a component declared so, and not for one whose type argument says so.
   */
  private record NullableSource(
      String spelt, String declared, String nonNull, boolean bridgeable) {}

  /**
   * How a domain component may be {@code null} for {@code build}, or empty where it says it may
   * not, or says nothing either way: declared nullable where {@code build} reads it ({@link
   * NullnessReading#readsNullable}), or typed by a type variable with no nullness of its own whose
   * argument, written where {@code arguments} is, is declared nullable ({@link Written}), as {@code
   * One<@Nullable String>} gives {@code record One<T extends @Nullable Object>(T value)}. A
   * primitive is never null.
   */
  private Optional<NullableSource> nullableSource(
      TypeElement spec, Element arguments, TypeElement owner, String name, TypeMirror domainType) {
    if (domainType.getKind().isPrimitive()) {
      return Optional.empty();
    }
    RecordComponentElement component = componentNamed(owner, name);
    String spelt = "'" + owner.getSimpleName() + "." + name + "'";
    if (NullnessReading.readsNullable(component)) {
      return Optional.of(
          new NullableSource(
              spelt,
              NullnessReading.declaredNullable(component, spelt),
              NullnessReading.declareNonNull(component, spelt),
              true));
    }
    Written written =
        new Written(
            component.getAccessor().getReturnType(),
            domainType,
            List.of(component),
            List.of(arguments));
    return written.deferred() && written.nullable()
        ? Optional.of(
            new NullableSource(
                spelt,
                spelt
                    + " is "
                    + ProcessorUtils.simpleTypeName(component.asType())
                    + ", whose type argument "
                    + argumentsWhere(spec, arguments)
                    + " declares @Nullable",
                "declare that type argument non-null",
                false))
        : Optional.empty();
  }

  /**
   * Where a type argument a refusal names is written: on the spec, or on the domain that holds it.
   */
  private static String argumentsWhere(TypeElement spec, Element arguments) {
    return arguments.equals(spec) ? "the spec" : "'" + arguments.getSimpleName() + "'";
  }

  /**
   * Refuses a nullable domain component that a leaf, a nested spec, or a container lifted through
   * either converts. A leaf's {@code build} takes no {@code null} ({@code value must not be null}),
   * nor does a nested spec's, and a lifted container is converted element by element, so its own
   * {@code null} has none to convert ({@code values must not be null}). The fixes give absence an
   * encoding the wire carries ({@link #bridgeFix}), or rule the null out.
   */
  private void reportNullableIntoLeg(
      MemberSite member,
      NullableSource source,
      TypeMirror wireType,
      TypeMirror domainType,
      Correspondence c) {
    String converts =
        switch (c.kind()) {
          case LEAF -> "it through " + converter(member, new TypeMirror[] {wireType, domainType});
          case MAP_KEYS -> "its keys through " + keyConverter(member, wireType, domainType);
          case MAP_ENTRIES ->
              "its keys through "
                  + keyConverter(member, wireType, domainType)
                  + " and its values through "
                  + converter(member, liftedParts(member, wireType, domainType));
          case MAP ->
              "its values through " + converter(member, liftedParts(member, wireType, domainType));
          default ->
              "its elements through "
                  + converter(member, liftedParts(member, wireType, domainType));
        };
    Diagnostics.error(
        processingEnv.getMessager(),
        member.spec(),
        TAG,
        "domain field " + source.declared() + ", and build converts " + converts + ".",
        (c.kind() == Kind.LEAF
                ? "A leaf's or a nested spec's build takes no null"
                : "A lifted container is built element by element, so a null one has none to build")
            + ", and build would throw on it."
            + neverParsed(member, NULL_NEVER_PARSED),
        absenceFix(member, source, bridgeFix(member, source, wireType, domainType, c)));
  }

  /**
   * Why a refusal of a nullable domain component does not have {@code build} carry the null
   * through: {@code parse}, the other direction, never produces one.
   */
  private static final String NULL_NEVER_PARSED =
      " parse never reads a null into it either, since it refuses any null that no Optional"
          + " bridges.";

  /** {@link #NULL_NEVER_PARSED}, for an element: {@code parse} refuses a null one. */
  private static final String NULL_ELEMENT_NEVER_PARSED =
      " parse never reads one either, since it refuses a null element.";

  /** {@link #NULL_NEVER_PARSED}, for a map's value: {@code parse} refuses a null one. */
  private static final String NULL_VALUE_NEVER_PARSED =
      " parse never reads one either, since it refuses a null value.";

  /** {@link #NULL_NEVER_PARSED}, for a map's key: {@code parse} refuses a null one. */
  private static final String NULL_KEY_NEVER_PARSED =
      " parse never reads one either, since it refuses a null key.";

  /** Why a lifted container's leaf or nested spec cannot take a null part. */
  private static final String LIFTED_TAKES_NO_NULL =
      "A leaf's or a nested spec's build takes no null, so build would throw on a null one.";

  /**
   * {@code clause}, which says what {@code parse} makes of the null, where the mapping parses: a
   * mapping that only builds has nothing to say it.
   */
  private static String neverParsed(MemberSite member, String clause) {
    return member.need() == Need.BUILD ? "" : clause;
  }

  /** The (wire, domain) parts a lifted container converts one by one: its elements or values. */
  private TypeMirror[] liftedParts(MemberSite member, TypeMirror wireType, TypeMirror domainType) {
    return containerElementPair(member.spec(), member.name(), wireType, domainType);
  }

  /**
   * What converts a pair, as a refusal names it: the leaf named after the component, or else the
   * spec nested for the pair.
   */
  private String converter(MemberSite member, TypeMirror[] pair) {
    ExecutableElement leaf = findLeaf(member.spec(), member.name(), pair[0], pair[1]);
    return leaf != null
        ? "the leaf '" + leaf.getSimpleName() + "()'"
        : "the spec '"
            + servingCandidates(member.spec(), member.registry(), pair[0], pair[1], member.need())
                .chosen()
                .getFirst()
                .describe()
            + "'";
  }

  /** The key leaf a lifted {@code Map}'s keys convert through, as a refusal names it. */
  private String keyConverter(MemberSite member, TypeMirror wireType, TypeMirror domainType) {
    DeclaredType[] maps = mapPair(wireType, domainType);
    return "the leaf '"
        + findKeyLeaf(
                member.spec(),
                member.name(),
                maps[0].getTypeArguments().getFirst(),
                maps[1].getTypeArguments().getFirst())
            .getSimpleName()
        + "()'";
  }

  /**
   * Refuses a nullable domain {@code Optional}: lifted through a leaf, or bridged to a nullable
   * wire member, {@code build} maps the value it holds, so a {@code null} one throws. An empty
   * {@code Optional} already says the value is absent, so the one fix rules the null out.
   */
  private void reportNullableOptional(MemberSite member, NullableSource source) {
    Diagnostics.error(
        processingEnv.getMessager(),
        member.spec(),
        TAG,
        "domain field " + source.declared() + ", and build maps the value it holds.",
        "An empty Optional is how a mapping says a value is absent, and build maps a present one,"
            + " so it would throw on a null Optional."
            + neverParsed(member, NULL_NEVER_PARSED),
        ProcessorUtils.capitalise(source.nonNull())
            + ", since an empty Optional already says the value is absent.");
  }

  /**
   * Refuses a domain component mapping a protobuf-java oneof whole, or a variant's one component a
   * member is filled from, that may be {@code null}, and answers whether it did. {@code build} sets
   * the member the component's variant names, so a null sealed component names none and throws, a
   * null {@code Optional} of one has nothing to read ({@link #reportNullableOptional}), and a null
   * member value throws in protoc's setter. An {@code Optional} of the sealed interface gives
   * absence the encoding a oneof has: no member set.
   */
  private boolean reportedNullableOneof(
      TypeElement spec,
      List<RegisteredSpec> registry,
      TypeElement domain,
      WireShape wire,
      OneofGroup group,
      Need need) {
    if (need == Need.PARSE) {
      return false;
    }
    MemberSite member =
        new MemberSite(spec, registry, domain, wire, group.name(), group.name(), need);
    Optional<NullableSource> source =
        nullableSource(spec, spec, domain, group.name(), group.type());
    if (source.isEmpty()) {
      return reportedNullableVariant(member, group);
    }
    if (group.optional()) {
      reportNullableOptional(member, source.get());
      return true;
    }
    Diagnostics.error(
        processingEnv.getMessager(),
        spec,
        TAG,
        "domain field "
            + source.get().declared()
            + ", and build writes it to the oneof '"
            + group.name()
            + "' of the protobuf-java message '"
            + wire.element().getSimpleName()
            + "'.",
        "build sets the member its variant names, so it would throw on a null, which names none."
            + neverParsed(member, NULL_NEVER_PARSED),
        // A oneof's component is a sealed interface, never a type variable, so it is declared.
        "As "
            + source.get().spelt()
            + " may be absent, declare it Optional<"
            + ProcessorUtils.simpleTypeName(group.type())
            + ">, which sets no member when empty; or "
            + source.get().nonNull()
            + ", if build never meets it null.");
    return true;
  }

  /**
   * Refuses a variant whose one component fills its oneof member as it is, its type being the
   * member's, where that component may be {@code null}, and answers whether it did: protoc's setter
   * throws on one.
   */
  private boolean reportedNullableVariant(MemberSite member, OneofGroup group) {
    for (OneofPair pair : group.pairs()) {
      List<? extends RecordComponentElement> held = pair.variant().getRecordComponents();
      if (held.size() == 1
          && processingEnv
              .getTypeUtils()
              .isSameType(boxed(held.getFirst().asType()), boxed(pair.member().type()))
          && NullnessReading.readsNullable(held.getFirst())) {
        String spelt =
            "'" + pair.variant().getSimpleName() + "." + held.getFirst().getSimpleName() + "'";
        Diagnostics.error(
            processingEnv.getMessager(),
            member.spec(),
            TAG,
            "variant component "
                + spelt
                + " is declared @Nullable, and build copies it to the field '"
                + pair.member().name()
                + "' of the protobuf-java message '"
                + member.wire().element().getSimpleName()
                + "'.",
            "A protobuf-java builder's setter throws on a null, so build would throw on it.",
            "Declare "
                + spelt
                + " non-null: a set member always holds a value, and an empty Optional<"
                + ProcessorUtils.simpleTypeName(group.sealed())
                + "> is how a oneof says no member is set.");
        return true;
      }
    }
    return false;
  }

  /**
   * Refuses a flattened domain component that may be {@code null} ({@link #nullableSource}), and
   * answers whether it did. {@code build} reads each of its record's components into the wire, so
   * it would throw on a null, which has none, and {@code parse} builds the record from those
   * components, so it never reads one back. A flattened record has no absent state of its own on
   * the wire, so the one fix rules the null out.
   */
  private boolean reportedNullableFlattened(TypeElement spec, TypeElement domain, Flattened group) {
    // Only a record wire takes a flattened group, and a record wire is always built.
    Optional<NullableSource> source =
        nullableSource(spec, spec, domain, group.name(), group.type());
    if (source.isEmpty()) {
      return false;
    }
    Diagnostics.error(
        processingEnv.getMessager(),
        spec,
        TAG,
        "domain field "
            + source.get().declared()
            + ", and build spreads it across the wire, reading its components "
            + group.inner().stream().map(name -> "'" + name + "'").collect(Collectors.joining(", "))
            + ".",
        "build reads each of them from it, so it would throw on a null, and parse never reads one"
            + " back, since it builds the record from those components.",
        ProcessorUtils.capitalise(source.get().nonNull())
            + ", if build never meets it null; a flattened record has no absent state of its own on"
            + " the wire.");
    return true;
  }

  /**
   * The fixes for a nullable domain component a leg cannot take: hold it as an {@code Optional} the
   * bridge carries to the wire's {@code null} and back ({@code bridge}), where the wire can carry
   * one, and rule the null out.
   */
  private static String absenceFix(
      MemberSite member, NullableSource source, Optional<String> bridge) {
    String nonNull = source.nonNull() + ", if build never meets it null.";
    return bridge
        .map(
            fix ->
                "As "
                    + source.spelt()
                    + " may be absent, "
                    + fix
                    + (member.need() == Need.BUILD ? "" : " and parse reads it back as empty")
                    + "; or "
                    + nonNull)
        .orElseGet(() -> ProcessorUtils.capitalise(nonNull));
  }

  /**
   * How to hold a nullable domain component as an {@code Optional} the bridge carries, so absence
   * has an encoding the wire carries both ways, or empty where the wire cannot carry one: a
   * getter-only list or a {@code @Singular} collection, which has no absent state, a protobuf-java
   * repeated or map field ({@link #messageBridge}), and a component whose type argument is what
   * says it may be null. A record wire bridges where the spec asks, by an {@code @OptionalBridge}
   * on the component's leaf or on a marker ({@link #bridgeMarking}), and a bean bridges as it is. A
   * site declared non-null needs a {@code @Nullable} too ({@link NullnessReading#nullableFix}).
   */
  private Optional<String> bridgeFix(
      MemberSite member,
      NullableSource source,
      TypeMirror wireType,
      TypeMirror domainType,
      Correspondence c) {
    WireShape wire = member.wire();
    String wireName = member.wireName();
    if (messageField(wire, wireName).isPresent()) {
      return messageBridge(member, source, wireType, domainType);
    }
    if (!source.bridgeable()
        || writeSite(wire, wireName) instanceof WireShape.WriteSite.CollectionAdd
        || writeSite(wire, wireName) instanceof WireShape.WriteSite.SingularCollection) {
      return Optional.empty();
    }
    String marked =
        wire instanceof WireShape.RecordShape
            ? bridgeMarking(member, wireType, domainType, c)
            : ", which a bean wire bridges as it is";
    NonNullSite site = nonNullSite(member.spec(), wire, wireName, wireType);
    return Optional.of(
        "declare it Optional<"
            + ProcessorUtils.simpleTypeName(domainType)
            + ">"
            + marked
            + (site == null ? "" : ", and " + nullableFix(site))
            + ", so build writes an absent value as null");
  }

  /**
   * How to hold a nullable domain component as an {@code Optional} over a protobuf-java message's
   * field: one with {@code hasX()}, which {@code build} leaves unset for an empty one, or a scalar
   * declared {@code optional} in its {@code .proto} file to give it one. A repeated or map field
   * has none to give, as it reads as empty when unset.
   */
  private Optional<String> messageBridge(
      MemberSite member, NullableSource source, TypeMirror wireType, TypeMirror domainType) {
    // A bean wire maps no generic domain, so the component itself is declared nullable.
    WireShape.MessageField field = messageField(member.wire(), member.wireName()).orElseThrow();
    if (field.presence().isEmpty() && ContainerCopy.of(wireType) != null) {
      return Optional.empty();
    }
    return Optional.of(
        "declare it Optional<"
            + ProcessorUtils.simpleTypeName(domainType)
            + ">"
            + (field.presence().isPresent()
                ? ""
                : ", and the field optional in its .proto file, which gives it has"
                    + ProcessorUtils.capitalise(member.wireName())
                    + "()")
            + ", so build leaves the field unset for an empty one");
  }

  /**
   * How a record wire's spec asks for the bridge on a component a leaf converts, or one a nested
   * spec does: an {@code @OptionalBridge} on the leaf named after the component, overriding it
   * where a mix-in declares it, since a mix-in's leaf serves specs whose component is no {@code
   * Optional}; or on a marker in its place, carrying any rename.
   */
  private String bridgeMarking(
      MemberSite member, TypeMirror wireType, TypeMirror domainType, Correspondence c) {
    TypeMirror[] pair =
        c.kind() == Kind.LEAF
            ? new TypeMirror[] {wireType, domainType}
            : liftedParts(member, wireType, domainType);
    ExecutableElement leaf = findLeaf(member.spec(), member.name(), pair[0], pair[1]);
    if (leaf != null) {
      return declaredLocally(leaf, member.spec())
          ? " and annotate '" + member.name() + "()' with @OptionalBridge"
          : " and override '"
              + member.name()
              + "()' on the spec with @OptionalBridge, returning '"
              + leaf.getEnclosingElement().getSimpleName()
              + ".super."
              + member.name()
              + "()'";
    }
    return " and "
        + lowerFirst(
            leafLine(
                member.spec(),
                member.name(),
                "'@OptionalBridge "
                    + keptAnnotations(member.spec(), member.name(), member.wireName())
                    + "Optional<"
                    + ProcessorUtils.qualifiedTypeName(domainType)
                    + "> "
                    + member.name()
                    + "();'"));
  }

  /**
   * Refuses a nullable domain component that {@code build} copies into a site that takes no {@code
   * null}, and answers whether it did: a protobuf-java message's field, whose builder's setter
   * throws on one whatever it declares ({@link #reportNullableIntoMessage}); a getter-only list,
   * filled through {@code addAll} ({@link #reportNullableIntoGetterOnly}); a Lombok
   * {@code @Singular} collection that throws on one ({@link #reportNullableIntoSingular}); or a
   * site declared non-null ({@link #nonNullSite}). The fixes for the last give the pair one
   * nullness, the site's or the domain's; a domain {@code Optional}'s own emptiness already says
   * the value is absent. No leaf is offered, since a leaf's domain side cannot be a nullable type.
   * A bean that never writes the property has no site, and a site that says nothing either way
   * copies as before.
   */
  private boolean reportedNullableCopy(
      MemberSite member, NullableSource source, TypeMirror wireType, TypeMirror domainType) {
    WireShape wire = member.wire();
    if (messageField(wire, member.wireName()).isPresent()) {
      reportNullableIntoMessage(member, source, wireType, domainType);
      return true;
    }
    WireShape.WriteSite write = writeSite(wire, member.wireName());
    if (write instanceof WireShape.WriteSite.CollectionAdd add) {
      reportNullableIntoGetterOnly(member, source, add);
      return true;
    }
    NonNullSite site;
    if (write instanceof WireShape.WriteSite.SingularCollection singular) {
      WireShape.BeanShape bean = (WireShape.BeanShape) wire;
      BeanPropertyAnalyser.SingularNulls nulls =
          BeanPropertyAnalyser.singularNulls(
              processingEnv.getElementUtils(),
              processingEnv.getTypeUtils(),
              singular.method(),
              bean.element(),
              member.wireName());
      if (nulls == BeanPropertyAnalyser.SingularNulls.THROWS) {
        reportNullableIntoSingular(member, source, singular);
        return true;
      }
      // One that skips a null takes it, and one read from a class file is copied as before.
      if (nulls != BeanPropertyAnalyser.SingularNulls.WRITTEN_BY_HAND) {
        return false;
      }
      // One written by hand says what it takes as a builder setter does.
      site = nonNullWriter(bean, member.wireName(), singular.method());
    } else {
      site = nonNullSite(member.spec(), wire, member.wireName(), wireType);
    }
    if (site == null) {
      return false;
    }
    String nullable = nullableFix(site);
    Diagnostics.error(
        processingEnv.getMessager(),
        member.spec(),
        TAG,
        "domain field " + source.declared() + ", and build copies it to " + site.member() + ".",
        "A same-typed component is copied as it is, a null included, and "
            + site.declaration()
            + " "
            + NullnessReading.nonNullBecause(processingEnv, site)
            + ", so build would write a null its declaration rules out, and either throw or leave"
            + " a null its type says it cannot hold.",
        containerElement(domainType, "java.util.Optional") != null
            ? ProcessorUtils.capitalise(source.nonNull())
                + ", since an empty Optional already says the value is absent; or "
                + nullable
                + "."
            : "As "
                + source.spelt()
                + " may be absent, "
                + nullable
                + "; or "
                + source.nonNull()
                + ", if build never meets it null.");
    return true;
  }

  /**
   * The site {@code build} writes a wire member into, when it is declared non-null: as {@link
   * #nonNullWriteSite} reads its declaration, or a record component typed by a type variable with
   * no nullness of its own, such as {@code T} in {@code record Page<T extends @Nullable Object>(T
   * item)}, whose argument the spec writes non-null ({@link Written}). Its argument is then what
   * the fix marks, on the spec. Null when the site may take a {@code null}, or says nothing either
   * way.
   */
  private NonNullSite nonNullSite(
      TypeElement spec, WireShape wire, String wireName, TypeMirror wireType) {
    Types types = processingEnv.getTypeUtils();
    NonNullSite declared = nonNullWriteSite(types, wire, wireName);
    if (declared != null || !(wire instanceof WireShape.RecordShape record)) {
      return declared;
    }
    RecordComponentElement to = componentNamed(record.element(), wireName);
    Written written = new Written(to.asType(), wireType, List.of(to), writtenScopes(spec, spec));
    String spelt = "'" + record.element().getSimpleName() + "." + wireName + "'";
    return NullnessReading.deferredNonNull(types, record.element(), to, written)
        .map(
            reason ->
                new NonNullSite(
                    "the record component "
                        + spelt
                        + ", whose type "
                        + ProcessorUtils.simpleTypeName(to.asType())
                        + " the spec gives a non-null argument",
                    "the type argument "
                        + ProcessorUtils.simpleTypeName(wireType)
                        + " the spec gives "
                        + spelt,
                    wireType,
                    spec,
                    reason))
        .orElse(null);
  }

  /**
   * Where a type argument the spec writes is read: where it is written, {@code arguments}, and
   * where the Impl, which spells it again, is declared, the spec's package.
   */
  private List<Element> writtenScopes(TypeElement spec, Element arguments) {
    return List.of(arguments, processingEnv.getElementUtils().getPackageOf(spec));
  }

  /**
   * Refuses a nullable domain component copied into a Lombok {@code @Singular} collection whose
   * builder method throws on a {@code null}, as Lombok writes it unless the {@code @Singular} says
   * {@code ignoreNullCollections = true}; with it, the method skips the null, and the builder
   * builds an empty collection. The collection has no absent state, so no {@code Optional} is
   * offered.
   */
  private void reportNullableIntoSingular(
      MemberSite member, NullableSource source, WireShape.WriteSite.SingularCollection write) {
    Diagnostics.error(
        processingEnv.getMessager(),
        member.spec(),
        TAG,
        "domain field "
            + source.declared()
            + ", and build hands it to the @Singular bean property '"
            + member.wireName()
            + "'.",
        "Lombok writes "
            + BeanPropertyAnalyser.writerSignature(write.method())
            + " to throw on a null collection, so build would throw on it."
            + neverParsed(member, NULL_NEVER_PARSED),
        ProcessorUtils.capitalise(source.nonNull())
            + ", if build never meets it null; or add ignoreNullCollections = true to the"
            + " @Singular on '"
            + member.wireName()
            + "', so the builder skips a null and builds an empty collection.");
  }

  /**
   * Refuses a nullable domain component copied into a getter-only list, the JAXB convention {@code
   * getX().addAll(...)}, which throws on a {@code null}. The list has no absent state, so no {@code
   * Optional} is offered.
   */
  private void reportNullableIntoGetterOnly(
      MemberSite member, NullableSource source, WireShape.WriteSite.CollectionAdd write) {
    Diagnostics.error(
        processingEnv.getMessager(),
        member.spec(),
        TAG,
        "domain field "
            + source.declared()
            + ", and build hands it to the getter-only bean property '"
            + member.wireName()
            + "'.",
        "'"
            + member.wireName()
            + "' is filled through its own getter (the JAXB convention, "
            + write.getter()
            + "().addAll(...)), and addAll throws on a null, so build would throw on it."
            + neverParsed(member, NULL_NEVER_PARSED),
        ProcessorUtils.capitalise(source.nonNull())
            + ", if build never meets it null, and hold an absent list as an empty one.");
  }

  /**
   * Refuses a nullable domain component copied into a protobuf-java message's field, whose
   * builder's setter throws on a {@code null} whatever it declares.
   */
  private void reportNullableIntoMessage(
      MemberSite member, NullableSource source, TypeMirror wireType, TypeMirror domainType) {
    Diagnostics.error(
        processingEnv.getMessager(),
        member.spec(),
        TAG,
        "domain field "
            + source.declared()
            + ", and build hands it to the field '"
            + member.wireName()
            + "' of the protobuf-java message '"
            + member.wire().element().getSimpleName()
            + "'.",
        "A protobuf-java builder's setter throws on a null, so build would throw on it."
            + neverParsed(member, NULL_NEVER_PARSED),
        absenceFix(member, source, messageBridge(member, source, wireType, domainType)));
  }

  /**
   * Refuses an element a domain component declares nullable where {@code build} hands it on to
   * something that takes no {@code null}, and answers whether it did. A lifted container converts
   * its elements, or a {@code Map}'s values, one by one through its leaf or spec, whose build takes
   * no null ({@code values[1] must not be null}), and a lifted {@code Map}'s keys through its key
   * leaf: their first level counts. A copy hands the wire the domain's container as it is, so every
   * level the copy reaches ({@link NullScan}) counts, where the wire's element rules a null out
   * ({@link NullnessReading#copiedInto}), and, on a protobuf-java message, whose builder throws on
   * a null element, wherever the domain's may be null. A bridged component is read through its
   * {@code Optional}, its present value as the leg its pair takes unbridged. A copied {@code Map}'s
   * keys count at its own level as its values do. An {@code Optional}'s own level cannot hold a
   * null. The domain is read at its accessor, which {@code build} calls, as {@link
   * NullnessReading#readsNullable} reads the component's own level.
   */
  private boolean reportedNullableElements(
      MemberSite member,
      Element arguments,
      TypeMirror wireType,
      TypeMirror domainType,
      Correspondence c) {
    Types types = processingEnv.getTypeUtils();
    Elements elements = processingEnv.getElementUtils();
    RecordComponentElement component = componentNamed(member.domain(), member.name());
    Written domainSide =
        new Written(
            component.getAccessor().getReturnType(),
            domainType,
            List.of(component),
            writtenScopes(member.spec(), arguments));
    NullScan levels = NullScan.of(domainType, types, elements);
    List<NullScan.Shape> through = List.of();
    Correspondence leg = c;
    if (c.kind() == Kind.OPTIONAL_BRIDGE) {
      // An Optional of no container has no element to hold a null.
      if (levels == null) {
        return false;
      }
      domainSide = domainSide.element(levels, types, elements);
      through = List.of(levels.shape());
      levels = levels.inner();
      leg = c.present();
    }
    Lifted lifted = new Lifted(member, arguments, wireType, domainSide.instantiated(), through);
    return switch (leg.kind()) {
      case IDENTITY ->
          reportedNullableCopiedElements(member, arguments, domainSide, wireType, levels, through);
      // The key leaf converts the keys, so only the values are handed on as they are.
      case MAP_KEYS ->
          reportedNullableKeys(lifted, domainSide, levels)
              || reportedNullablePassedThrough(
                  lifted, domainSide.element(levels, types, elements), levels, false)
              || reportedNullableCopiedElements(
                  member, arguments, domainSide, wireType, levels.valuesAlone(), through);
      case MAP_ENTRIES ->
          reportedNullableKeys(lifted, domainSide, levels)
              || reportedNullableLifted(
                  lifted, domainSide.element(levels, types, elements), levels);
      // A lifted map is named exactly, with its arguments, so it always names its key. A key that
      // holds containers is handed on as it is, so what it holds is read as a copy's would be. A
      // protobuf-java map's key is a scalar, which holds none, so no message reaches that check.
      case MAP ->
          reportedNullablePassedThrough(
                  lifted, domainSide.key(levels, types, elements), levels, true)
              || (levels.keys() != null
                  && reportedNullableCopiedLevel(
                      member, arguments, domainSide, wireType, levels.keysAlone(), through, true))
              || reportedNullableLifted(
                  lifted, domainSide.element(levels, types, elements), levels);
      case ELEMENTS, ARRAY ->
          reportedNullableLifted(lifted, domainSide.element(levels, types, elements), levels);
      default -> false;
    };
  }

  /**
   * A lifted leg whose parts a refusal names: its member, where the domain's type arguments are
   * written, its wire and domain types (the bridge's present value's, for a bridged one), and the
   * levels walked to reach it.
   */
  private record Lifted(
      MemberSite member,
      Element arguments,
      TypeMirror wireType,
      TypeMirror domainType,
      List<NullScan.Shape> through) {

    Lifted {
      through = List.copyOf(through);
    }
  }

  /**
   * Refuses the elements or values a lifted container converts one by one through its leaf or spec,
   * where the domain declares them nullable ({@code element}, read at {@code level}), and answers
   * whether it did.
   */
  private boolean reportedNullableLifted(Lifted lifted, Written element, NullScan level) {
    if (!element.nullable()) {
      return false;
    }
    reportNullableLiftedParts(
        lifted,
        NullnessReading.parts(NullnessReading.append(lifted.through(), level.shape()), false),
        "converts them through "
            + converter(
                lifted.member(),
                liftedParts(lifted.member(), lifted.wireType(), lifted.domainType())),
        LIFTED_TAKES_NO_NULL,
        element.fromArgument(),
        level.shape() == NullScan.Shape.MAP ? NULL_VALUE_NEVER_PARSED : NULL_ELEMENT_NEVER_PARSED);
    return true;
  }

  /**
   * Refuses the keys, where {@code key}, or else the values, that a lifted {@code Map} passes
   * through as they are beside the part it converts, where the domain declares them nullable
   * ({@code part}, read at {@code level}), and answers whether it did. The bulk build that converts
   * the other part takes no null key or value either, whatever the wire declares.
   */
  private boolean reportedNullablePassedThrough(
      Lifted lifted, Written part, NullScan level, boolean key) {
    if (!part.nullable()) {
      return false;
    }
    MemberSite member = lifted.member();
    reportNullableLiftedParts(
        lifted,
        NullnessReading.parts(NullnessReading.append(lifted.through(), level.shape()), key),
        "passes them through as it converts the "
            + (key ? "values" : "keys")
            + " through "
            + (key
                ? converter(member, liftedParts(member, lifted.wireType(), lifted.domainType()))
                : keyConverter(member, lifted.wireType(), lifted.domainType())),
        "A lifted map is built entry by entry, and that build takes no null "
            + (key ? "key" : "value")
            + " either, so build would throw on a null one.",
        part.fromArgument(),
        key ? NULL_KEY_NEVER_PARSED : NULL_VALUE_NEVER_PARSED);
    return true;
  }

  /**
   * Refuses the keys a lifted {@code Map} converts one by one through its key leaf, where the
   * domain declares them nullable, read at the map's {@code level} as a copy reads them ({@link
   * Written#key}), and answers whether it did.
   */
  private boolean reportedNullableKeys(Lifted lifted, Written map, NullScan level) {
    // A lifted map is named exactly, with its arguments, so it always names its key.
    Written key = map.key(level, processingEnv.getTypeUtils(), processingEnv.getElementUtils());
    if (!key.nullable()) {
      return false;
    }
    reportNullableLiftedParts(
        lifted,
        NullnessReading.parts(NullnessReading.append(lifted.through(), level.shape()), true),
        "converts them through "
            + keyConverter(lifted.member(), lifted.wireType(), lifted.domainType()),
        LIFTED_TAKES_NO_NULL,
        key.fromArgument(),
        NULL_KEY_NEVER_PARSED);
    return true;
  }

  /**
   * Refuses the {@code parts} of a lifted container that the domain declares nullable, where {@code
   * build} hands them on as {@code how} says, which takes no null, as {@code why} says. Where the
   * domain's {@code argument} declares them so, the fix is made there.
   */
  private void reportNullableLiftedParts(
      Lifted lifted, String parts, String how, String why, boolean argument, String neverParsed) {
    MemberSite member = lifted.member();
    RecordComponentElement component = componentNamed(member.domain(), member.name());
    String spelt = "'" + member.domain().getSimpleName() + "." + member.name() + "'";
    Diagnostics.error(
        processingEnv.getMessager(),
        member.spec(),
        TAG,
        "domain field "
            + declaredNullableParts(component, spelt, parts, argument)
            + ", and build "
            + how
            + ".",
        why + neverParsed(member, neverParsed),
        ProcessorUtils.capitalise(
                nonNullParts(member.spec(), lifted.arguments(), component, parts, spelt, argument))
            + ", if build never meets a null one.");
  }

  /**
   * How a refusal says that the domain {@code component} declares its {@code parts} nullable: on
   * the component or its own accessor ({@link NullnessReading#declaredNullableParts}), or, where
   * its {@code argument} declares them so, through that type argument.
   */
  private static String declaredNullableParts(
      RecordComponentElement component, String spelt, String parts, boolean argument) {
    return argument
        ? spelt + " declares its " + parts + " @Nullable through its type argument"
        : NullnessReading.declaredNullableParts(component, spelt, parts);
  }

  /**
   * The fix that rules null {@code parts} out: on the domain component or its own accessor ({@link
   * NullnessReading#declarePartsNonNull}), or, where its {@code argument} declares them nullable,
   * in that type argument.
   */
  private static String nonNullParts(
      TypeElement spec,
      Element arguments,
      RecordComponentElement component,
      String parts,
      String spelt,
      boolean argument) {
    return argument
        ? "declare them non-null in the type argument "
            + argumentsWhere(spec, arguments)
            + " gives "
            + spelt
        : NullnessReading.declarePartsNonNull(component, spelt, parts);
  }

  /**
   * Refuses a copy that hands the wire an element the domain declares nullable at a level where the
   * wire's site rules a null out ({@link NullnessReading#copiedInto}), or, on a protobuf-java
   * message, whose builder throws on a null element, at any level. Answers whether it did. A bean
   * that never writes the property has no site, and a record's canonical constructor that takes the
   * null where its component does not decides, since {@code build} calls it.
   */
  private boolean reportedNullableCopiedElements(
      MemberSite member,
      Element arguments,
      Written domainSide,
      TypeMirror wireType,
      NullScan levels,
      List<NullScan.Shape> through) {
    Types types = processingEnv.getTypeUtils();
    Elements elements = processingEnv.getElementUtils();
    String spelt = "'" + member.domain().getSimpleName() + "." + member.name() + "'";
    // A message's repeated and map fields hold no container, so their own level is the one. A
    // bean wire maps no generic domain, so no type argument says the element is nullable.
    if (messageField(member.wire(), member.wireName()).isPresent()) {
      if (levels == null) {
        return false;
      }
      Written key = domainSide.key(levels, types, elements);
      boolean keys = key != null && key.nullable();
      if (!keys && !domainSide.element(levels, types, elements).nullable()) {
        return false;
      }
      String parts = NullnessReading.parts(NullnessReading.append(through, levels.shape()), keys);
      RecordComponentElement component = componentNamed(member.domain(), member.name());
      Diagnostics.error(
          processingEnv.getMessager(),
          member.spec(),
          TAG,
          "domain field "
              + NullnessReading.declaredNullableParts(component, spelt, parts)
              + ", and build copies them to the field '"
              + member.wireName()
              + "' of the protobuf-java message '"
              + member.wire().element().getSimpleName()
              + "'.",
          "A protobuf-java builder throws on a null "
              + (keys ? "key" : "element")
              + ", so build would throw on one."
              + neverParsed(member, keys ? NULL_KEY_NEVER_PARSED : NULL_ELEMENT_NEVER_PARSED),
          ProcessorUtils.capitalise(NullnessReading.declarePartsNonNull(component, spelt, parts))
              + ", if build never meets a null one.");
      return true;
    }
    return reportedNullableCopiedLevel(
        member, arguments, domainSide, wireType, levels, through, false);
  }

  /**
   * Refuses a copy into a site of the wire's that rules out a {@code null} the domain declares at a
   * level {@code levels} reaches, as {@link #reportedNullableCopiedElements} does on a wire that is
   * no protobuf-java message, and answers whether it did. Where {@code passedKeys}, the copy is the
   * keys a lifted map passes through beside the values it converts, which {@code levels} reaches
   * alone ({@link NullScan#keysAlone}).
   */
  private boolean reportedNullableCopiedLevel(
      MemberSite member,
      Element arguments,
      Written domainSide,
      TypeMirror wireType,
      NullScan levels,
      List<NullScan.Shape> through,
      boolean passedKeys) {
    Types types = processingEnv.getTypeUtils();
    Elements elements = processingEnv.getElementUtils();
    String spelt = "'" + member.domain().getSimpleName() + "." + member.name() + "'";
    Optional<CopySite> written = copySite(member, wireType);
    Optional<NullnessReading.Copied> copied =
        written.flatMap(
            copy ->
                NullnessReading.copiedInto(
                    domainSide,
                    copy.type(),
                    copy.parameter().map(CopySite::type),
                    levels,
                    types,
                    elements));
    if (copied.isEmpty()) {
      return false;
    }
    NullableLevel level = copied.get().level();
    CopySite site =
        copied.get().toParameter() ? written.get().parameter().orElseThrow() : written.get();
    List<NullnessReading.Step> path =
        Stream.concat(NullnessReading.Step.of(through, false).stream(), level.path().stream())
            .toList();
    String parts = NullnessReading.parts(path);
    List<NonNullSite> ruling =
        NullnessReading.rulingSites(
            level, site.member(), site.declaration(), site.declaredBy(), member.spec());
    NonNullSite element = ruling.getFirst();
    boolean argument = level.from().fromArgument();
    RecordComponentElement component = componentNamed(member.domain(), member.name());
    Diagnostics.error(
        processingEnv.getMessager(),
        member.spec(),
        TAG,
        "domain field "
            + declaredNullableParts(component, spelt, parts, argument)
            + ", and build copies them to "
            + site.member()
            + ".",
        (passedKeys
                ? "A map whose values convert hands its keys on as they are, null "
                : "A same-typed component is copied as it is, null ")
            + NullnessReading.parts(List.of(path.getLast()))
            + " included, and "
            + element.declaration()
            + " "
            + NullnessReading.nonNullBecause(processingEnv, element)
            + ", so build would hand the wire a null its type says it cannot hold.",
        "Give the two one nullness: "
            + ruling.stream().map(this::nullableFix).collect(Collectors.joining(", and "))
            + "; or "
            + nonNullParts(member.spec(), arguments, component, parts, spelt, argument)
            + ", if build never meets a null one.");
    return true;
  }

  /**
   * A site a copy writes the domain's container into, as a refusal of its element names it: how the
   * member reads, the declaration a fix marks, its type as declared and as instantiated, the type
   * declaring it, and, for a record, its canonical constructor's {@code parameter}, which is what
   * {@code build} hands the value to ({@link NullnessReading#copiedInto}). A record's component; a
   * bean's setter or builder setter, or a {@code @Singular} collection's, by its parameter, or the
   * field Lombok writes it from; and a getter-only list by its getter's type. A bean's writer is
   * read as it is declared, since what its class instantiates a superclass's type variables with
   * cannot be read there, so such a variable says nothing beyond its own bound.
   */
  private record CopySite(
      String member,
      String declaration,
      Written type,
      TypeElement declaredBy,
      Optional<CopySite> parameter) {}

  /**
   * The site a copy writes the property {@code member} names, or empty for a bean never written.
   */
  private Optional<CopySite> copySite(MemberSite member, TypeMirror wireType) {
    String wireName = member.wireName();
    return switch (member.wire()) {
      case WireShape.RecordShape record -> {
        RecordComponentElement to = componentNamed(record.element(), wireName);
        String spelt = "'" + record.element().getSimpleName() + "." + wireName + "'";
        List<Element> arguments = writtenScopes(member.spec(), member.spec());
        yield Optional.of(
            new CopySite(
                "the record component " + spelt,
                spelt,
                new Written(to.asType(), wireType, List.of(to), arguments),
                record.element(),
                NullnessReading.canonicalParameter(
                        processingEnv.getTypeUtils(), record.element(), to)
                    .map(
                        parameter ->
                            new CopySite(
                                "the record component " + spelt,
                                NullnessReading.parameterNamed(record.element(), parameter),
                                new Written(
                                    parameter.asType(), wireType, List.of(parameter), arguments),
                                record.element(),
                                Optional.empty()))));
      }
      case WireShape.BeanShape bean ->
          Optional.ofNullable(writeSite(bean, wireName))
              .map(
                  write ->
                      switch (write) {
                        case WireShape.WriteSite.Setter setter ->
                            writerSite(bean, wireName, setter.method());
                        case WireShape.WriteSite.SingularCollection singular ->
                            writerSite(bean, wireName, singular.method());
                        case WireShape.WriteSite.CollectionAdd add -> {
                          ExecutableElement getter =
                              add.calls(processingEnv.getElementUtils(), bean.element())
                                  .findFirst()
                                  .orElseThrow();
                          yield new CopySite(
                              "the getter-only bean property '" + wireName + "'",
                              "the return type of " + add.getter() + "()",
                              new Written(
                                  getter.getReturnType(),
                                  getter.getReturnType(),
                                  List.of(getter),
                                  List.of()),
                              (TypeElement) getter.getEnclosingElement(),
                              Optional.empty());
                        }
                      });
    };
  }

  /** The copy site a bean's writer is, by its parameter, or the field Lombok writes it from. */
  private static CopySite writerSite(
      WireShape.BeanShape bean, String wireName, ExecutableElement writer) {
    VariableElement parameter = writer.getParameters().getFirst();
    String method = writerName(bean, writer);
    return lombokField(bean, wireName, writer)
        .map(
            field ->
                new CopySite(
                    "the bean property '"
                        + wireName
                        + "', through "
                        + method
                        + ", which Lombok writes from "
                        + fieldNamed(field),
                    fieldNamed(field),
                    new Written(field.asType(), field.asType(), List.of(field), List.of()),
                    (TypeElement) field.getEnclosingElement(),
                    Optional.<CopySite>empty()))
        .orElseGet(
            () ->
                new CopySite(
                    "the bean property '" + wireName + "', through " + method,
                    "the parameter of " + method,
                    new Written(
                        parameter.asType(), parameter.asType(), List.of(parameter), List.of()),
                    (TypeElement) writer.getEnclosingElement(),
                    Optional.empty()));
  }

  /**
   * One member a no-usable-source refusal is about: the spec, the specs it resolves nested pairs
   * among, the domain record and wire the member belongs to, its domain and wire names, and the
   * direction the site uses. Gathered once, so the fix lines computed for it read the same site.
   */
  private record MemberSite(
      TypeElement spec,
      List<RegisteredSpec> registry,
      TypeElement domain,
      WireShape wire,
      String name,
      String wireName,
      Need need) {

    MemberSite {
      registry = List.copyOf(registry);
    }
  }

  /** Why a pair with a primitive side is offered no leaf of its own. Shared with the merge. */
  static final String PRIMITIVE_REASON =
      " A ValidatedPrism names reference types only, so no leaf converts a primitive component.";

  private static boolean hasPrimitive(TypeMirror wireType, TypeMirror domainType) {
    return wireType.getKind().isPrimitive() || domainType.getKind().isPrimitive();
  }

  /**
   * The fix for a pair of reference types nothing maps: the Optional bridge where the pair has its
   * shape, or else the leaf over the pair (over its elements where a container lifts them), a spec
   * where both sides are records, and the declaration that would let a container lift where it does
   * not as declared.
   */
  private String referenceFix(MemberSite member, TypeMirror wireType, TypeMirror domainType) {
    LeafOffer offer = leafOffer(member.spec(), member.name(), wireType, domainType);
    if (member.need().whole()) {
      Optional<RegisteredSpec> halves =
          member.registry().stream()
              .filter(r -> r.surface() == Surface.HALVES)
              .filter(r -> covers(member.spec(), r, offer.domain(), offer.wire()))
              .findFirst();
      if (halves.isPresent()) {
        return readOnlyNestingFix(member, offer, halves.get());
      }
    }
    String bridge =
        bridgeOffer(
            member.spec(),
            member.registry(),
            member.name(),
            member.wireName(),
            wireType,
            domainType,
            member.need(),
            nonNullSite(member.spec(), member.wire(), member.wireName(), wireType));
    String leaf =
        leafLine(
            member.spec(),
            member.name(),
            leafSpelling(
                keptAnnotations(member.spec(), member.name(), member.wireName()),
                offer.wire(),
                offer.domain(),
                member.name()));
    return bridge
        + (bridge.isEmpty() ? leaf : "Or " + lowerFirst(leaf))
        + (offer.lifts() ? ", a leaf over the " + offer.parts() + " types" : "")
        // A spec is offered only for a record pair, as the bridged refusal offers it.
        + (offer.records()
            ? ", or declare a @GenerateMapping spec mapping those records,"
                + declarationSites(processingEnv, member.spec())
            : "")
        + liftableOffer(member, wireType, domainType)
        + ".";
  }

  /**
   * The fix for a pair whose spec has two halves, at a site needing a whole prism: a projection, or
   * a generic mapping. Such a spec has no whole prism to nest, so the fix says where it does nest;
   * never at a read-only property, which neither a projection nor a record wire has. A leaf joining
   * its two halves would compile, and is spelt out for an author who accepts the cost, but it would
   * make this mapping's own round trip lose what the spec's build leaves out, so the line says so
   * rather than offering it as the fix.
   */
  private String readOnlyNestingFix(MemberSite member, LeafOffer offer, RegisteredSpec halves) {
    String impl =
        halves.impl().packageName().equals(implPackage(member.spec()))
            ? halves.impl().simpleName()
            : halves.impl().canonicalName();
    String leaf =
        "'"
            + keptAnnotations(member.spec(), member.name(), member.wireName())
            + "default ValidatedPrism<"
            + ProcessorUtils.qualifiedTypeName(offer.wire())
            + ", "
            + ProcessorUtils.qualifiedTypeName(offer.domain())
            + "> "
            + member.name()
            + "() { return ValidatedPrism.of("
            + impl
            + ".INSTANCE::parse, "
            + impl
            + ".INSTANCE::build); }'";
    boolean projection = member.need() == Need.PROJECTION;
    return "Nest '"
        + halves.describe()
        + (projection
            ? "' in a mapping that builds and parses its whole domain"
            : "' in a mapping without type parameters")
        + ", or in one that only parses or only builds. To nest it here anyway, "
        + lowerFirst(leafLine(member.spec(), member.name(), leaf))
        + (offer.lifts() ? ", a leaf over the " + offer.parts() + " types" : "")
        + (projection
            ? ": this mapping's patch then cannot restore what the nested build leaves out."
            : ": this mapping's parse then cannot read back what its build wrote either.");
  }

  /**
   * How a fix line introduces a leaf named after the component: added to the spec, or, where the
   * spec already has a method of that name it cannot declare beside the leaf ({@link
   * #sameNamedMember}), in that method's place ({@link #placeOf}).
   */
  private String leafLine(TypeElement spec, String name, String declaration) {
    return sameNamedMember(spec, name)
        .map(existing -> "Replace " + placeOf(existing, spec) + " with " + declaration)
        .orElseGet(() -> "Add " + declaration + " to the spec");
  }

  /**
   * The spec method a declaration named after the component would collide with: a same-named
   * default or abstract member, whether a leaf over another pair, a rename or bridge marker, or any
   * other marker. A static or private one is a helper the declaration can sit beside.
   */
  private Optional<ExecutableElement> sameNamedMember(TypeElement spec, String name) {
    return specMembers(spec).stream()
        .filter(
            method ->
                method.getSimpleName().contentEquals(name)
                    && (method.isDefault() || method.getModifiers().contains(Modifier.ABSTRACT)))
        .findFirst();
  }

  /**
   * Where a declaration replacing {@code existing} goes: in its place on the spec, or in the mix-in
   * that declares it, since the spec cannot override a method with a leaf of another type. A
   * generic mix-in is written in its own type parameters, which a line spelling the spec's pair
   * cannot know.
   */
  private static String placeOf(ExecutableElement existing, TypeElement spec) {
    return memberIn(existing, spec)
        + (!declaredLocally(existing, spec)
                && !((TypeElement) existing.getEnclosingElement()).getTypeParameters().isEmpty()
            ? " (in its own type parameters)"
            : "");
  }

  /** A spec method as a fix line names it: {@code 'x()'}, and its mix-in where it is inherited. */
  private static String memberIn(ExecutableElement method, TypeElement spec) {
    return "'"
        + method.getSimpleName()
        + "()'"
        + (declaredLocally(method, spec)
            ? ""
            : " in '" + method.getEnclosingElement().getSimpleName() + "'");
  }

  /** The place of the inherited method a leaf for the component replaces, or empty. */
  private String inheritedPlace(TypeElement spec, String name) {
    return sameNamedMember(spec, name)
        .filter(existing -> !declaredLocally(existing, spec))
        .map(existing -> placeOf(existing, spec))
        .orElse("");
  }

  /**
   * The site a leaf for the component is offered at, of the kind {@code base} is, for the component
   * the domain declares as {@code component}. A component the wire renames already has a method
   * named after it that declares the rename, and a marked site a bridge marker: the leaf carries
   * the rename and takes that method's place, named with its mix-in where it is inherited. A
   * component the wire calls by its own name, on an unmarked site, is placed without a look at the
   * spec's members, since every component that maps asks for its site.
   */
  private LeafSite leafSite(
      LeafSite base, TypeElement spec, String name, String wireName, TypeMirror component) {
    boolean renamed = !name.equals(wireName);
    boolean marked = renamed || base.marked();
    return new LeafSite(
        base.annotation() + (renamed ? renameTo(wireName) : ""),
        marked,
        marked ? inheritedPlace(spec, name) : "",
        component);
  }

  /**
   * The annotations a declaration named after a component carries, so a leaf offered in place of
   * the method of that name keeps what it declares: its {@code @ReadOnly} ({@link
   * #readOnlyAnnotation}), and the {@code @MapField} rename, to the wire's name where it differs,
   * or else the target of a rename inherited for the component that this wire leaves inert, which
   * the leaf keeps for the specs whose wire it names.
   */
  private String keptAnnotations(TypeElement spec, String name, String wireName) {
    return readOnlyAnnotation(spec, name)
        + (!name.equals(wireName)
            ? renameTo(wireName)
            : sameNamedMember(spec, name)
                .map(method -> method.getAnnotation(MapField.class))
                .map(mapField -> renameTo(mapField.to()))
                .orElse(""));
  }

  /**
   * The {@code @ReadOnly} a declaration named after a component carries where the method of that
   * name reads the component's property read-only: the leaf offered in its place keeps it, or
   * following the offer would drop the read-only property the spec declared.
   */
  private String readOnlyAnnotation(TypeElement spec, String name) {
    return sameNamedMember(spec, name)
        .filter(method -> method.getAnnotation(ReadOnly.class) != null)
        .map(method -> "@ReadOnly ")
        .orElse("");
  }

  /**
   * A leaf as a fix line spells it, after its annotations: a {@code default} method, or, over a
   * pair that names a type variable, the abstract leaf a generic spec's {@code of(...)} factory is
   * given, since no body can convert a type it does not know.
   */
  private static String leafSpelling(
      String annotations, TypeMirror wireType, TypeMirror domainType, String name) {
    return leafSpelling(
        annotations, wireType, domainType, name, opensAbstractLeaf(wireType, domainType));
  }

  /** {@link #leafSpelling}, abstract where {@code open} says no body could convert the pair. */
  private static String leafSpelling(
      String annotations, TypeMirror wireType, TypeMirror domainType, String name, boolean open) {
    return "'"
        + annotations
        + (open ? "" : "default ")
        + "ValidatedPrism<"
        + ProcessorUtils.qualifiedTypeName(wireType)
        + ", "
        + ProcessorUtils.qualifiedTypeName(domainType)
        + "> "
        + name
        + (open ? "();'" : "()'");
  }

  /**
   * Whether the leaf a fix line offers for a pair is abstract, as {@link #leafSpelling} spells it:
   * the pair names a type variable, which no body could convert.
   */
  private static boolean opensAbstractLeaf(TypeMirror wireType, TypeMirror domainType) {
    return mentionsTypeVariable(wireType) || mentionsTypeVariable(domainType);
  }

  /** Whether a type is, or is built from, a type variable: an element, component or argument. */
  private static boolean mentionsTypeVariable(TypeMirror type) {
    if (type instanceof TypeVariable) {
      return true;
    }
    if (type instanceof ArrayType array) {
      return mentionsTypeVariable(array.getComponentType());
    }
    if (type instanceof WildcardType wildcard) {
      return Stream.of(wildcard.getExtendsBound(), wildcard.getSuperBound())
          .filter(Objects::nonNull)
          .anyMatch(MappingProcessor::mentionsTypeVariable);
    }
    return type instanceof DeclaredType declared
        && declared.getTypeArguments().stream().anyMatch(MappingProcessor::mentionsTypeVariable);
  }

  private static String renameTo(String wireName) {
    return "@MapField(to = \"" + wireName + "\") ";
  }

  /** A default method named after the component, which a leaf for it would have to replace. */
  private ExecutableElement sameNamedDefault(TypeElement spec, String name) {
    return specMembers(spec).stream()
        .filter(method -> method.getSimpleName().contentEquals(name) && method.isDefault())
        .findFirst()
        .orElse(null);
  }

  /**
   * The fix for a pair with a primitive side, which no leaf can map ({@link #PRIMITIVE_REASON}). A
   * primitive and its own wrapper need only agree; any other pair is aligned, or its primitive
   * sides declared as their wrappers and the pair then mapped as any reference pair is: through a
   * leaf the spec already has over the wrappers, the Optional bridge, or a new leaf.
   */
  private String primitiveFix(MemberSite member, TypeMirror wireType, TypeMirror domainType) {
    Types types = processingEnv.getTypeUtils();
    TypeMirror wireBoxed = boxed(wireType);
    TypeMirror domainBoxed = boxed(domainType);
    String wireMember =
        "'" + member.wire().element().getSimpleName() + "." + member.wireName() + "'";
    String domainMember = "'" + member.domain().getSimpleName() + "." + member.name() + "'";
    if (types.isSameType(wireBoxed, domainBoxed)) {
      return "Declare "
          + wireMember
          + " and "
          + domainMember
          + " both "
          + ProcessorUtils.qualifiedTypeName(types.unboxedType(wireBoxed))
          + ", or both "
          + ProcessorUtils.qualifiedTypeName(wireBoxed)
          + ", so that they copy.";
    }
    List<String> wrappers = new ArrayList<>();
    if (wireType.getKind().isPrimitive()) {
      wrappers.add(
          "the "
              + wireMemberTerm(member.wire())
              + " "
              + wireMember
              + " as "
              + ProcessorUtils.qualifiedTypeName(wireBoxed));
    }
    if (domainType.getKind().isPrimitive()) {
      wrappers.add(domainMember + " as " + ProcessorUtils.qualifiedTypeName(domainBoxed));
    }
    ExecutableElement leaf = findLeaf(member.spec(), member.name(), wireBoxed, domainBoxed);
    // Only a primitive wire member meets a domain Optional here, so a bridge offer is about the
    // null the wrapper can then hold.
    String bridge =
        leaf != null
            ? ""
            : bridgeOffer(
                    member.spec(),
                    member.registry(),
                    member.name(),
                    member.wireName(),
                    wireBoxed,
                    domainBoxed,
                    member.need(),
                    nonNullSite(member.spec(), member.wire(), member.wireName(), wireBoxed))
                .strip();
    return "Align the component types, or declare "
        + String.join(" and ", wrappers)
        + (leaf != null
            ? ", which the leaf '" + leaf.getSimpleName() + "()' then converts."
            : bridge.isEmpty()
                ? ", and " + lowerFirst(referenceFix(member, wireBoxed, domainBoxed))
                : ", which can hold the null an empty Optional bridges to, and "
                    + lowerFirst(bridge));
  }

  private TypeMirror boxed(TypeMirror type) {
    return boxed(processingEnv.getTypeUtils(), type);
  }

  /** The wrapper type of a primitive, or the type itself. Shared with the merge processor. */
  static TypeMirror boxed(Types types, TypeMirror type) {
    return type instanceof PrimitiveType primitive ? types.boxedClass(primitive).asType() : type;
  }

  private static String lowerFirst(String sentence) {
    return Character.toLowerCase(sentence.charAt(0)) + sentence.substring(1);
  }

  /**
   * The outcome of resolving a pair: its correspondence, a refusal already reported, or neither,
   * which each caller refuses in its own terms.
   */
  private record PairResolution(Correspondence correspondence, boolean reported) {
    static final PairResolution NONE = new PairResolution(null, false);
    static final PairResolution REPORTED = new PairResolution(null, true);

    static PairResolution of(Correspondence correspondence) {
      return new PairResolution(correspondence, false);
    }
  }

  /**
   * Resolves a (wire, domain) pair by the one rule a component takes, and an Optional bridge's
   * present value with it: an explicit leaf first (beating even a same-typed identity match),
   * container element/value leaves, identity, nested-spec lifting through {@code List}/{@code
   * Set}/array/{@code Optional}/{@code Map}, then a direct nested spec. The container rungs report
   * the shapes that can never lift (an unnameable array, a raw or wildcard {@code Map}, key types
   * that differ with no key leaf); a pair no rung takes is {@link PairResolution#NONE}, for the
   * caller to refuse. {@code site} is how a fix line declares a leaf in a spec's place.
   */
  private PairResolution resolvePair(
      TypeElement spec,
      List<RegisteredSpec> registry,
      String name,
      String wireName,
      TypeMirror wireType,
      TypeMirror domainType,
      Need need,
      LeafSite site) {
    // An explicit leaf always wins — even over a same-typed identity match, so a
    // ValidatedPrism<X, X> can validate or normalise a component the types alone would copy.
    ExecutableElement directLeaf = findLeaf(spec, name, wireType, domainType);
    if (directLeaf != null) {
      if (!checkKeyLeafReached(spec, name, directLeaf, wireType, domainType, site)) {
        return PairResolution.REPORTED;
      }
      return PairResolution.of(
          new Correspondence(
              name, wireName, Kind.LEAF, leafCall(spec, directLeaf.getSimpleName())));
    }
    // The same rule lifted through containers: an ELEMENT/VALUE-typed leaf on a List, Optional
    // or Map component beats the identity copy the container types alone would take. Only
    // explicit leaves pre-empt identity; nested-spec resolution never does (the scalar
    // precedent).
    Correspondence containerLeaf =
        containerLeafCorrespondence(spec, name, wireName, wireType, domainType, site);
    if (containerLeaf != null) {
      return PairResolution.of(containerLeaf);
    }
    if (processingEnv.getTypeUtils().isSameType(domainType, wireType)) {
      return PairResolution.of(
          new Correspondence(name, wireName, Kind.IDENTITY, null)
              .withIdentity(nullScan(domainType), ContainerCopy.of(domainType)));
    }
    TypeMirror[] elements = elementPair(wireType, domainType);
    if (elements != null) {
      PrismResolution lifted =
          resolveNestedSpec(
              spec, registry, name, wireName, elements[0], elements[1], need, site, List.of());
      if (lifted.reported()) {
        return PairResolution.REPORTED;
      }
      if (lifted.accessor() != null) {
        return PairResolution.of(Correspondence.nesting(name, wireName, Kind.ELEMENTS, lifted));
      }
    }
    TypeMirror[] arrayElements = arrayPair(wireType, domainType);
    if (arrayElements != null && !nameableArrayPair(arrayElements)) {
      // The sides differ (identity has already been ruled out), so this array would have to
      // lift - and it cannot. Saying why beats the no-usable-source fall-through, which would
      // offer an element leaf the emission could never carry. A pair that HAS such a leaf was
      // already reported by the leaf route, so only the leafless case reports here.
      if (findLeaf(spec, name, arrayElements[0], arrayElements[1]) == null) {
        reportUnnameableArray(spec, name, arrayElements, site);
      }
      return PairResolution.REPORTED;
    }
    if (arrayElements != null) {
      PrismResolution lifted =
          resolveNestedSpec(
              spec,
              registry,
              name,
              wireName,
              arrayElements[0],
              arrayElements[1],
              need,
              site,
              List.of());
      if (lifted.reported()) {
        return PairResolution.REPORTED;
      }
      if (lifted.accessor() != null) {
        return PairResolution.of(
            Correspondence.nesting(name, wireName, Kind.ARRAY, lifted)
                .withDomainElement(
                    ProcessorUtils.typeNameOf(
                        processingEnv.getTypeUtils(),
                        processingEnv.getElementUtils(),
                        arrayElements[1],
                        implPackage(spec))));
      }
    }
    TypeMirror wireElement = containerElement(wireType, "java.util.Optional");
    TypeMirror domainElement = containerElement(domainType, "java.util.Optional");
    if (wireElement != null && domainElement != null) {
      PrismResolution lifted =
          resolveNestedSpec(
              spec, registry, name, wireName, wireElement, domainElement, need, site, List.of());
      if (lifted.reported()) {
        return PairResolution.REPORTED;
      }
      if (lifted.accessor() != null) {
        return PairResolution.of(Correspondence.nesting(name, wireName, Kind.OPTIONAL, lifted));
      }
    }
    DeclaredType wireMapType = asMapType(wireType);
    DeclaredType domainMapType = asMapType(domainType);
    if (wireMapType != null && domainMapType != null) {
      if (wireMapType.getTypeArguments().isEmpty() || domainMapType.getTypeArguments().isEmpty()) {
        Diagnostics.error(
            processingEnv.getMessager(),
            spec,
            TAG,
            "field '" + name + "' uses a raw Map, which cannot lift.",
            "Value lifting resolves a ValidatedPrism for the value type, and a raw Map declares"
                + " neither key nor value type.",
            "Declare both type arguments on each side, for example Map<String, EmailAddress>.");
        return PairResolution.REPORTED;
      }
      if (hasWildcardArgument(wireMapType) || hasWildcardArgument(domainMapType)) {
        Diagnostics.error(
            processingEnv.getMessager(),
            spec,
            TAG,
            "field '" + name + "' uses wildcard Map type arguments, which cannot lift.",
            "Value lifting resolves a ValidatedPrism for the exact key and value types; a"
                + " wildcard leaves them unknown.",
            "Declare exact type arguments on both sides, for example Map<String,"
                + " EmailAddress>.");
        return PairResolution.REPORTED;
      }
      TypeMirror wireKey = wireMapType.getTypeArguments().getFirst();
      TypeMirror domainKey = domainMapType.getTypeArguments().getFirst();
      // A @MapKey leaf converts the keys; without one they can only pass through, so they must
      // already match. (A key leaf that matched has been classified before identity, so reaching
      // here with one means only the VALUES still need a source.)
      ExecutableElement keyLeaf = findKeyLeaf(spec, name, wireKey, domainKey);
      if (keyLeaf == null && !processingEnv.getTypeUtils().isSameType(wireKey, domainKey)) {
        Diagnostics.error(
            processingEnv.getMessager(),
            spec,
            TAG,
            "field '"
                + name
                + "' maps between Maps whose key types differ ("
                + ProcessorUtils.qualifiedTypeName(wireKey)
                + " vs "
                + ProcessorUtils.qualifiedTypeName(domainKey)
                + ").",
            "Keys pass through as identity unless a @MapKey leaf converts them.",
            "Declare '@MapKey(\""
                + name
                + "\") default ValidatedPrism<"
                + ProcessorUtils.qualifiedTypeName(wireKey)
                + ", "
                + ProcessorUtils.qualifiedTypeName(domainKey)
                + "> "
                + name
                + "Key()' on the spec, or align the key types.");
        return PairResolution.REPORTED;
      }
      PrismResolution lifted =
          resolveNestedSpec(
              spec,
              registry,
              name,
              wireName,
              wireMapType.getTypeArguments().get(1),
              domainMapType.getTypeArguments().get(1),
              need,
              site,
              List.of());
      if (lifted.reported()) {
        return PairResolution.REPORTED;
      }
      if (lifted.accessor() != null) {
        return PairResolution.of(
            keyLeaf == null
                ? Correspondence.nesting(name, wireName, Kind.MAP, lifted)
                    .withIdentity(nullScan(domainKey), null)
                    .withDomainElement(
                        keyArgument(
                            processingEnv.getTypeUtils(),
                            processingEnv.getElementUtils(),
                            wireKey,
                            implPackage(spec)))
                    .withKeysNarrowed(
                        keysNarrowed(
                            processingEnv.getTypeUtils(),
                            processingEnv.getElementUtils(),
                            wireKey,
                            domainKey,
                            domainMapType.getTypeArguments().get(1),
                            NullnessMarks.of(processingEnv.getElementUtils(), spec),
                            implPackage(spec)))
                : new Correspondence(
                        name, wireName, Kind.MAP_ENTRIES, leafCall(spec, keyLeaf.getSimpleName()))
                    .withValues(lifted));
      }
      // Values resolving to nothing fall through to the direct nested spec, and then to the
      // caller's refusal, like List elements.
    }
    PrismResolution direct =
        resolveNestedSpec(
            spec, registry, name, wireName, wireType, domainType, need, site, List.of());
    if (direct.reported()) {
      return PairResolution.REPORTED;
    }
    return direct.accessor() == null
        ? PairResolution.NONE
        : PairResolution.of(Correspondence.nesting(name, wireName, Kind.LEAF, direct));
  }

  /**
   * The container a lifted leg's bulk form builds for {@code c} from {@code wireType} and {@code
   * domainType}, as a nullness checker reads it ({@link Correspondence#builtType}): a new {@code
   * List}, {@code Set} or {@code Map} of the domain's, holding each part a leaf or a nested spec
   * converts as that leaf or spec declares it builds it ({@link #builds}), and a {@code Map}'s keys
   * or values passed through as the domain declares them. Null for a leg that lifts nothing, an
   * array included, and where a generic spec builds a part. The pairs are read as {@link
   * #resolvePair} read them to lift the leg.
   */
  private TypeMirror builtType(
      TypeElement spec,
      List<RegisteredSpec> registry,
      String name,
      Need need,
      TypeMirror wireType,
      TypeMirror domainType,
      Correspondence c) {
    Types types = processingEnv.getTypeUtils();
    return switch (c.kind()) {
      case ELEMENTS -> {
        TypeMirror[] pair = elementPair(wireType, domainType);
        yield container(types, domainType, builds(spec, registry, name, need, pair[0], pair[1]));
      }
      case MAP, MAP_KEYS, MAP_ENTRIES -> {
        DeclaredType[] maps = mapPair(wireType, domainType);
        List<? extends TypeMirror> wire = maps[0].getTypeArguments();
        List<? extends TypeMirror> domain = maps[1].getTypeArguments();
        TypeMirror key =
            c.kind() == Kind.MAP
                ? domain.getFirst()
                : leafBuilds(findKeyLeaf(spec, name, wire.getFirst(), domain.getFirst()));
        TypeMirror value =
            c.kind() == Kind.MAP_KEYS
                ? domain.get(1)
                : builds(spec, registry, name, need, wire.get(1), domain.get(1));
        yield container(types, maps[1], key, value);
      }
      default -> null;
    };
  }

  /**
   * The type the leaf or nested spec that converts {@code wirePart} and {@code domainPart} declares
   * it builds: the leaf's wire type, or the spec's wire, found as {@link #converter} finds it. Null
   * for a generic spec, whose wire is bound at each use. Both read again what resolution chose, by
   * the precedence {@link #resolvePair} applies, a leaf before a spec, so a change to that
   * precedence changes them too.
   */
  private TypeMirror builds(
      TypeElement spec,
      List<RegisteredSpec> registry,
      String name,
      Need need,
      TypeMirror wirePart,
      TypeMirror domainPart) {
    ExecutableElement leaf = findLeaf(spec, name, wirePart, domainPart);
    if (leaf != null) {
      return leafBuilds(leaf);
    }
    RegisteredSpec nested =
        servingCandidates(spec, registry, wirePart, domainPart, need).chosen().getFirst();
    return nested.generic() ? null : nested.wire();
  }

  /**
   * The wire type a leaf declares it builds, its {@code ValidatedPrism}'s first argument, read as
   * the leaf writes it; null where that names a type variable, as a generic mix-in's leaf {@code
   * ValidatedPrism<Box<@Nullable T>, Code>} does, or where the leaf is declared to return one, as a
   * mix-in's {@code P codes()} is. Read under the spec, such a type loses an annotation on the
   * variable's use, {@code Box<@Nullable T>} becoming {@code Box<String>}, while the Impl's own
   * leaf writes it back ({@link ProcessorUtils#typeNameOf(Types, Elements, TypeMirror, TypeMirror,
   * DeclaredType, String)}), so the two would disagree inside the part.
   */
  private static TypeMirror leafBuilds(ExecutableElement leaf) {
    TypeMirror returned = leaf.getReturnType();
    if (returned.getKind() != TypeKind.DECLARED) {
      return null;
    }
    TypeMirror declared = ((DeclaredType) returned).getTypeArguments().getFirst();
    return ProcessorUtils.namesTypeVariable(declared) ? null : declared;
  }

  /**
   * A new container of {@code domainType}'s kind holding {@code parts}, or null where one of them
   * is not known.
   */
  private static TypeMirror container(Types types, TypeMirror domainType, TypeMirror... parts) {
    return Arrays.stream(parts).anyMatch(Objects::isNull)
        ? null
        : types.getDeclaredType((TypeElement) types.asElement(domainType), parts);
  }

  /**
   * The Optional bridge: a domain {@code Optional<DE>} against a nullable wire member {@code PE},
   * an empty {@code Optional} mapping to {@code null}. The present value resolves as the pair
   * ({@code PE}, {@code DE}) would unbridged, by {@link #resolvePair}: copied, through a leaf,
   * lifted element by element through a container's element leaf or spec, or nested through the
   * spec for the pair. Absence is the only thing the bridge excuses, so a present container keeps
   * the null scan or located element failures its unbridged pair carries.
   */
  private Correspondence resolveBridge(
      TypeElement spec,
      List<RegisteredSpec> registry,
      TypeElement domain,
      WireShape wire,
      String name,
      String wireName,
      TypeMirror wireType,
      TypeMirror domainType,
      TypeMirror optionalElement,
      Need need) {
    // The element a wildcard argument stands for, so a component declared Optional<? extends
    // Number> bridges on Number rather than dead-ending: no leaf can ever be declared over a
    // wildcard, so refusing here would leave the author a diagnostic with no reachable fix.
    TypeMirror bridged = bridgeElement(optionalElement);
    // A component carrying the marker needs any leaf a fix line offers in a spec's place to
    // replace it, carrying the annotation on a record wire, and the rename where there is one.
    LeafSite site =
        leafSite(
            LeafSite.bridged(declaresBridge(spec, name), wire), spec, name, wireName, domainType);
    // A message field that does not track its presence reads a value when it is unset, so no
    // conversion of the present value could carry the bridge's empty either.
    Optional<WireShape.MessageField> field = messageField(wire, wireName);
    if (field.filter(message -> message.presence().isEmpty()).isPresent()) {
      reportPresencelessBridge(spec, domain, wire, name, wireName, wireType, domainType, bridged);
      return null;
    }
    // An empty Optional is a null on the wire, which a primitive can never hold, so no conversion
    // of the present value could make the pair map. Only a bean without a marker reaches here with
    // one: a marker on a primitive member is refused where the marker is checked. A message field
    // left is one that tracks its presence, whose read is null when it is unset, of the boxed type.
    if (!wire.componentNamed(wireName).orElseThrow().readsNull()) {
      reportPrimitiveBridge(spec, domain, wire, name, wireName, wireType, domainType, bridged);
      return null;
    }
    TypeMirror read = wireType.getKind().isPrimitive() ? boxed(wireType) : wireType;
    // Nor can a @Singular collection, which is never null to begin with, so no conversion of the
    // present value could carry the bridge's empty either. Asked before the present value is
    // resolved, unlike the getter-only List below: on a bean that is only written, the setter's
    // type is not the domain's container, so the present pair would be misreported first.
    if (writeSite(wire, wireName) instanceof WireShape.WriteSite.SingularCollection write) {
      reportSingularBridge(spec, domain, name, wireName, domainType, bridged, write);
      return null;
    }
    PairResolution present = resolvePair(spec, registry, name, wireName, read, bridged, need, site);
    if (present.reported()) {
      return null;
    }
    // A message field's builder is never handed the empty Optional's null: build leaves the field
    // unset instead, so what its setter declares about null does not matter.
    NonNullSite nonNull = field.isPresent() ? null : nonNullSite(spec, wire, wireName, wireType);
    if (present.correspondence() == null) {
      reportUnbridged(
          spec, registry, domain, wire, name, wireName, read, bridged, need, site, nonNull);
      return null;
    }
    // A property written through its own getter has no absent state to carry the bridge's empty.
    // Asked only of a pair the bridge would otherwise take, so a component whose present value
    // nothing converts keeps the diagnostic that names what would.
    if (writeSite(wire, wireName) instanceof WireShape.WriteSite.CollectionAdd write) {
      reportGetterOnlyBridge(spec, domain, name, wireName, domainType, bridged, write);
      return null;
    }
    // Nor can a site declared non-null, which build would hand the empty Optional's null.
    if (nonNull != null) {
      reportNonNullBridge(spec, domain, name, wireName, wireType, domainType, bridged, nonNull);
      return null;
    }
    Correspondence presentLeg = present.correspondence();
    return bridgedCorrespondence(
        processingEnv.getTypeUtils(),
        processingEnv.getElementUtils(),
        presentLeg.withBuiltType(builtType(spec, registry, name, need, read, bridged, presentLeg)),
        bridged,
        implPackage(spec));
  }

  /**
   * The site a bridged component is written into, when it is declared non-null ({@link
   * NullableAnnotations#nonNullReason}): a record's component, which its canonical constructor
   * takes, or the parameter of a bean's setter or builder setter. Null when the site may take a
   * {@code null} or says nothing either way, and for a bean that is never written.
   */
  private static NonNullSite nonNullWriteSite(Types types, WireShape wire, String wireName) {
    return switch (wire) {
      case WireShape.RecordShape record ->
          NullnessReading.nonNullComponent(
              types, record.element(), componentNamed(record.element(), wireName));
      // A bean that is never written (parse-only) has no setter to hand the null to.
      case WireShape.BeanShape bean ->
          writeSite(bean, wireName) instanceof WireShape.WriteSite.Setter setter
              ? nonNullWriter(bean, wireName, setter.method())
              : null;
    };
  }

  /**
   * The parameter of a bean's setter or builder setter, {@code writer}, as the site of the property
   * {@code wireName} it writes, when it is declared non-null ({@link
   * NullableAnnotations#nonNullReason}), or null.
   */
  private static NonNullSite nonNullWriter(
      WireShape.BeanShape bean, String wireName, ExecutableElement writer) {
    VariableElement parameter = writer.getParameters().getFirst();
    TypeElement declaredBy = (TypeElement) writer.getEnclosingElement();
    WireShape.UnpairedAccessor.Role role = writerRole(bean);
    String method = writerName(bean, writer);
    // A writer Lombok generates takes its annotations from the field it writes, the one place
    // they can be changed, so a fix names the field.
    Optional<String> lombokField =
        lombokField(bean, wireName, writer).map(MappingProcessor::fieldNamed);
    return NullableAnnotations.nonNullReason(parameter)
        .map(
            reason ->
                new NonNullSite(
                    "the bean property '"
                        + wireName
                        + "', whose "
                        + role.label()
                        + " "
                        + method
                        + lombokField
                            .map(field -> ", which Lombok writes from " + field + ",")
                            .orElse("")
                        + " is declared non-null",
                    lombokField.orElse("the parameter of " + method),
                    parameter.asType(),
                    declaredBy,
                    reason))
        .orElse(null);
  }

  /** The field Lombok writes a bean's writer from, or empty for a writer the bean declares. */
  private static Optional<VariableElement> lombokField(
      WireShape.BeanShape bean, String wireName, ExecutableElement writer) {
    return BeanPropertyAnalyser.lombokSourceField(writer, writerOwner(bean, writer), wireName);
  }

  /** A field as a refusal names it: {@code the field 'Profile.tags'}. */
  private static String fieldNamed(VariableElement field) {
    return "the field '"
        + field.getEnclosingElement().getSimpleName()
        + "."
        + field.getSimpleName()
        + "'";
  }

  /**
   * A bean's writer as a diagnostic names it, with its parameter's type, and where a setter the
   * bean inherits is declared, as the analyser says: {@code setTags(List<String>) (declared on
   * 'Base')}.
   */
  private static String writerName(WireShape.BeanShape bean, ExecutableElement writer) {
    TypeElement declaredBy = (TypeElement) writer.getEnclosingElement();
    Optional<TypeElement> inherited =
        Optional.of(declaredBy)
            .filter(
                type ->
                    writerRole(bean) == WireShape.UnpairedAccessor.Role.SETTER
                        && !type.equals(bean.element()));
    return writer.getSimpleName()
        + "("
        + ProcessorUtils.simpleTypeName(writer.getParameters().getFirst().asType())
        + ")"
        + BeanPropertyAnalyser.declaredOn(inherited);
  }

  /** Whether a bean's writers are setters on the bean or setters on its builder. */
  private static WireShape.UnpairedAccessor.Role writerRole(WireShape.BeanShape bean) {
    return bean.strategy().orElseThrow() instanceof WireShape.ConstructionStrategy.Builder
        ? WireShape.UnpairedAccessor.Role.BUILDER_SETTER
        : WireShape.UnpairedAccessor.Role.SETTER;
  }

  /**
   * Where the field Lombok writes {@code writer} from is looked for: the class a builder builds, or
   * the class declaring a setter, which may be a superclass of the bean.
   */
  private static TypeElement writerOwner(WireShape.BeanShape bean, ExecutableElement writer) {
    return writerRole(bean) == WireShape.UnpairedAccessor.Role.BUILDER_SETTER
        ? bean.element()
        : (TypeElement) writer.getEnclosingElement();
  }

  /** {@link NullnessReading#nullableFix}, in this round's environment. */
  private String nullableFix(NonNullSite site) {
    return NullnessReading.nullableFix(processingEnv, site);
  }

  /**
   * Refuses an {@code Optional} bridge whose write site is declared non-null. {@code build} writes
   * an empty {@code Optional} as {@code null}, into the record component or through the setter, so
   * a declaration that rules {@code null} out is contradicted on every empty value: a checking
   * setter or constructor throws, and any other keeps a {@code null} its type says it cannot hold.
   * The fixes each give the pair an honest encoding: a nullable site ({@link
   * NullnessReading#nullableFix}), a domain component without the {@code Optional}, or a leaf over
   * the whole {@code Optional} that encodes absence the way the wire does. A marker or bridged leaf
   * the spec declares is named in the last two, since each replaces it, and the leaf carries the
   * component's rename ({@link #renameAnnotation}). The primitive half of the same contract is
   * refused where a marker is declared ({@link #checkBridgeWireSide}); this half needs the bean's
   * write sites, which only classification knows.
   */
  private void reportNonNullBridge(
      TypeElement spec,
      TypeElement domain,
      String name,
      String wireName,
      TypeMirror wireType,
      TypeMirror domainType,
      TypeMirror element,
      NonNullSite site) {
    String because = NullnessReading.nonNullBecause(processingEnv, site);
    Optional<ExecutableElement> bridge = bridgeDeclaration(spec, name);
    // A marker that also renames stays, as the rename's marker, once the bridge leaves it.
    String dropped =
        bridge
            .map(
                method ->
                    (!isBridgeMarker(spec, method)
                            ? " and the @OptionalBridge on its leaf"
                            : method.getAnnotation(MapField.class) != null
                                ? " and the @OptionalBridge on its marker"
                                : " and its @OptionalBridge marker")
                        + inheritedNote(method, spec))
            .orElse("");
    // A bean bridges without an annotation, so the method in the way may be a rename marker.
    String replaced =
        bridge
            .map(
                method ->
                    (isBridgeMarker(spec, method)
                            ? " in place of the marker"
                            : " in place of that leaf")
                        + inheritedNote(method, spec))
            .or(
                () ->
                    sameNamedMember(spec, name)
                        .map(method -> " in place of " + placeOf(method, spec)))
            .orElse("");
    String nullable = nullableFix(site);
    Diagnostics.error(
        processingEnv.getMessager(),
        spec,
        TAG,
        "domain field '"
            + domain.getSimpleName()
            + "."
            + name
            + "' is "
            + ProcessorUtils.simpleTypeName(domainType)
            + ", bridged to "
            + site.member()
            + ".",
        "The bridge writes an empty Optional as null, and "
            + site.declaration()
            + " "
            + because
            + ", so build would write the null its declaration rules out, and either throw or"
            + " leave a null its type says it cannot hold.",
        Character.toUpperCase(nullable.charAt(0))
            + nullable.substring(1)
            + ", since it carries absence; or declare '"
            + domain.getSimpleName()
            + "."
            + name
            + "' as "
            + ProcessorUtils.simpleTypeName(element)
            + ", dropping the Optional"
            + dropped
            + "; or add "
            + leafSpelling(keptAnnotations(spec, name, wireName), wireType, domainType, name)
            + " to the spec"
            + replaced
            + ", a leaf over the whole Optional that encodes absence the way the wire does.");
  }

  /**
   * Refuses a bridge whose present value nothing converts. The bridge is the only way to map a
   * domain {@code Optional} to a plain nullable member, so the refusal names what would convert the
   * present value, never the whole {@code Optional}: a leaf over {@code Optional<DE>} is matched as
   * a plain leaf and bypasses the bridge. For a container that is its elements (a {@code Map}'s
   * values), which lift one by one as they would unbridged, so the fix offered is an element leaf
   * or a spec; a leaf over the whole container stays a valid override. A member declared non-null
   * ({@code nonNull}) is not called nullable, and whichever fix is taken it needs a {@code
   * Nullable} too, or the bridge that fix completes is refused next ({@link #reportNonNullBridge}).
   */
  private void reportUnbridged(
      TypeElement spec,
      List<RegisteredSpec> registry,
      TypeElement domain,
      WireShape wire,
      String name,
      String wireName,
      TypeMirror wireType,
      TypeMirror bridged,
      Need need,
      LeafSite site,
      NonNullSite nonNull) {
    LeafOffer offer = leafOffer(spec, name, wireType, bridged);
    Diagnostics.error(
        processingEnv.getMessager(),
        spec,
        TAG,
        "domain field '"
            + domain.getSimpleName()
            + "."
            + name
            + "' is Optional<"
            + ProcessorUtils.qualifiedTypeName(bridged)
            + ">, bridged to the "
            + (nonNull == null ? "nullable " : "")
            + wireMemberTerm(wire)
            + " '"
            + wireName
            + "' of type "
            + ProcessorUtils.qualifiedTypeName(wireType)
            + ", but "
            + (offer.lifts()
                ? "its "
                    + offer.parts()
                    + " types differ ("
                    + ProcessorUtils.qualifiedTypeName(offer.wire())
                    + " vs "
                    + ProcessorUtils.qualifiedTypeName(offer.domain())
                    + ")"
                : "the element types differ")
            + " and neither a leaf nor a mapping spec converts them.",
        "A domain Optional bridges to a nullable "
            + wireMemberTerm(wire)
            + " (empty maps to absent); the present "
            + (offer.lifts()
                ? "container lifts its "
                    + offer.parts()
                    + "s one by one, as it would unbridged, each copied when the types match,"
                    + " nested through a @GenerateMapping spec for their pair, or mapped through a"
                    + " leaf"
                : "element is copied when the types match, nested through a @GenerateMapping spec"
                    + " for the element pair, or mapped through a leaf")
            + " named after the domain component returning ValidatedPrism<"
            + ProcessorUtils.qualifiedTypeName(offer.wire())
            + ", "
            + ProcessorUtils.qualifiedTypeName(offer.domain())
            + "> (the "
            + (offer.lifts()
                ? offer.parts() + " types, not the container"
                : "element types, not the Optional")
            + ")."
            + unusableSpecHint(spec, registry, offer.wire(), offer.domain(), need),
        // A bean bridges without the annotation, so its leaf is bare, and replaces the marker
        // only where the spec carries one.
        "Declare "
            + site.leaf(name, offer.wire(), offer.domain())
            + (!site.marked()
                ? " on the spec"
                : site.inherited().isEmpty()
                    ? " as the component's only spec method, replacing any marker for it"
                    : " in place of " + site.inherited())
            // A spec is offered only for a record pair: the commonest refusal is a value type
            // against a String, which no spec can map, and every pair reads the spec in the why.
            + (offer.records()
                ? ", declare a @GenerateMapping spec mapping those records,"
                    + declarationSites(processingEnv, spec)
                : "")
            + ", or align the "
            + (offer.lifts() ? offer.parts() : "element")
            + " types."
            + (nonNull == null
                ? ""
                : " The bridge writes null for an absent value, so also "
                    + nullableFix(nonNull)
                    + "."));
  }

  /**
   * Refuses a bean's bridge onto a primitive property, which can never hold the {@code null} that
   * stands for an empty {@code Optional}. No leaf rescues it, since a leaf converts only a present
   * value and cannot name a primitive either, so the fix declares the property as its wrapper, or,
   * where the element is that wrapper already, drops the {@code Optional} from the domain so the
   * two primitives copy. Only a bean without a marker reaches here: a marker on a primitive member
   * is refused where the marker is checked.
   */
  private void reportPrimitiveBridge(
      TypeElement spec,
      TypeElement domain,
      WireShape wire,
      String name,
      String wireName,
      TypeMirror wireType,
      TypeMirror domainType,
      TypeMirror bridged) {
    Diagnostics.error(
        processingEnv.getMessager(),
        spec,
        TAG,
        "domain field '"
            + domain.getSimpleName()
            + "."
            + name
            + "' is "
            + ProcessorUtils.qualifiedTypeName(domainType)
            + ", bridged to the "
            + wireMemberTerm(wire)
            + " '"
            + wireName
            + "', which is the primitive "
            + ProcessorUtils.qualifiedTypeName(wireType)
            + ".",
        "An empty Optional is a null on the wire, and "
            + ProcessorUtils.qualifiedTypeName(wireType)
            + " can never hold one, so the "
            + wireMemberTerm(wire)
            + " cannot carry an absent value either way; no leaf can change that, since a leaf"
            + " converts only a present value and a ValidatedPrism cannot name a primitive.",
        primitiveBridgeFix(
                spec,
                wire,
                name,
                wireName,
                wireType,
                bridged,
                leafSite(LeafSite.PLAIN, spec, name, wireName, domainType),
                false)
            + (processingEnv.getTypeUtils().isSameType(boxed(wireType), bridged)
                ? ", or declare '"
                    + domain.getSimpleName()
                    + "."
                    + name
                    + "' as "
                    + ProcessorUtils.qualifiedTypeName(wireType)
                : "")
            + ".");
  }

  /**
   * The fix for a bridge onto a primitive wire member: declare the member as its wrapper, which
   * then bridges like any nullable member, with a leaf from the wrapper to the element where the
   * two differ. {@code site} is how that leaf is declared, in place of any marker, and {@code
   * dropMarker} whether the wrapper leaves a marker the spec declares redundant, as on a bean wire,
   * which bridges without one. A member declared non-null, as a primitive inside {@code NullMarked}
   * is, needs its wrapper marked {@code Nullable} too, or the bridge the wrapper allows is refused
   * next ({@link #reportNonNullBridge}). The caller ends the sentence.
   */
  private String primitiveBridgeFix(
      TypeElement spec,
      WireShape wire,
      String name,
      String wireName,
      TypeMirror wireType,
      TypeMirror element,
      LeafSite site,
      boolean dropMarker) {
    TypeMirror wrapper = boxed(wireType);
    ExecutableElement leaf = findLeaf(spec, name, wrapper, element);
    boolean converted = leaf != null || processingEnv.getTypeUtils().isSameType(wrapper, element);
    NonNullSite nonNull = nonNullSite(spec, wire, wireName, wireType);
    return "Declare '"
        + wireName
        + "' on '"
        + wire.element().getSimpleName()
        + "' as "
        + ProcessorUtils.qualifiedTypeName(wrapper)
        + (leaf != null ? ", which the leaf '" + leaf.getSimpleName() + "()' then converts" : "")
        + (converted
            ? dropMarker ? ", and remove the annotation, which a bean wire does not need" : ""
            : site.inherited().isEmpty()
                ? " and add " + site.declaration(name, wrapper, element) + " to the spec"
                : " and replace " + site.inherited() + " with " + site.leaf(name, wrapper, element))
        + (nonNull == null ? "" : ", and " + nullableFix(nonNull));
  }

  /**
   * The (wire, domain) types a container pair lifts one by one: the elements of a {@code List},
   * {@code Set}, {@code Optional} or array, or the values of a {@code Map}; null for a pair that
   * converts whole. It is the pair every fix line names when it offers the leaf, or the spec, that
   * a lifting would take up, on every tier, so it names only what the lifting accepts: an array
   * whose element can name its constructor, a {@code Map} whose keys pass through or convert
   * through a key leaf, and no wildcard, over which no leaf can be declared. Any other container is
   * offered the leaf over the whole container, the one it can declare.
   */
  private TypeMirror[] liftedPair(
      TypeElement spec, String name, TypeMirror wireType, TypeMirror domainType) {
    TypeMirror[] lifted = containerElementPair(spec, name, wireType, domainType);
    return lifted == null
            || Arrays.stream(lifted).anyMatch(type -> type.getKind() == TypeKind.WILDCARD)
        ? null
        : lifted;
  }

  private TypeMirror[] containerElementPair(
      TypeElement spec, String name, TypeMirror wireType, TypeMirror domainType) {
    TypeMirror[] elements = elementPair(wireType, domainType);
    if (elements != null) {
      return elements;
    }
    TypeMirror[] arrays = arrayPair(wireType, domainType);
    if (arrays != null) {
      return nameableArrayPair(arrays) ? arrays : null;
    }
    TypeMirror wireElement = containerElement(wireType, "java.util.Optional");
    TypeMirror domainElement = containerElement(domainType, "java.util.Optional");
    if (wireElement != null && domainElement != null) {
      return new TypeMirror[] {wireElement, domainElement};
    }
    DeclaredType[] maps = mapPair(wireType, domainType);
    if (maps == null) {
      return null;
    }
    // Keys that neither match nor convert are refused before any value leaf is consulted, so a
    // value leaf offered there would lead straight back to the same refusal.
    TypeMirror wireKey = maps[0].getTypeArguments().getFirst();
    TypeMirror domainKey = maps[1].getTypeArguments().getFirst();
    return processingEnv.getTypeUtils().isSameType(wireKey, domainKey)
            || findKeyLeaf(spec, name, wireKey, domainKey) != null
        ? new TypeMirror[] {maps[0].getTypeArguments().get(1), maps[1].getTypeArguments().get(1)}
        : null;
  }

  /**
   * The pair a fix line offers a leaf, or a spec, over: a container's elements when it lifts them
   * one by one ({@link #liftedPair}), else the pair itself. {@code parts} names what the container
   * lifts, a map value or an element, and is null for a whole pair; {@code records} is whether both
   * sides are records, the only pair a spec can map.
   */
  private record LeafOffer(TypeMirror wire, TypeMirror domain, String parts, boolean records) {

    boolean lifts() {
      return parts != null;
    }
  }

  private LeafOffer leafOffer(
      TypeElement spec, String name, TypeMirror wireType, TypeMirror domainType) {
    TypeMirror[] lifted = liftedPair(spec, name, wireType, domainType);
    TypeMirror wire = lifted == null ? wireType : lifted[0];
    TypeMirror domain = lifted == null ? domainType : lifted[1];
    return new LeafOffer(
        wire,
        domain,
        lifted == null ? null : isExactly(wireType, "java.util.Map") ? "map value" : "element",
        asRecord(domain) != null && asRecord(wire) != null);
  }

  /**
   * Classifies a mapping driven by its wire, where every wire component must name its source: a
   * projection, whose wire is smaller, so it maps lossily; or a build-only bean, which build fills
   * whatever its width, a derived field sourcing any component no domain component names ({@code
   * derived}, empty for a projection, which refuses them). Each pair resolves exactly like a
   * full-tier component (explicit leaf first, identity, nested specs, container lifting) via {@link
   * #resolveCorrespondence}, against the specs serving {@code need}, and a member of a oneof a
   * sealed component maps ({@code oneofs}) through that component's arm. A projection whose reads
   * are all total keeps the lawful {@code asLens()} write-back; otherwise it maps as the validated
   * {@code patch} tier (see {@link #totalReads}). {@code projection} says the mapping is one, for
   * the fix line a pair nothing converts is offered.
   */
  private List<Correspondence> classifyWire(
      TypeElement spec,
      List<RegisteredSpec> registry,
      TypeElement domain,
      DeclaredType domainDeclared,
      WireShape wire,
      Map<String, String> renames,
      List<DerivedField> derived,
      List<OneofGroup> oneofs,
      Need need,
      boolean projection) {
    boolean built = wire.direction() == WireShape.Direction.BUILD_ONLY;
    Map<String, String> domainByWire = new LinkedHashMap<>();
    renames.forEach((domainName, wireName) -> domainByWire.put(wireName, domainName));
    List<String> domainNames =
        domain.getRecordComponents().stream().map(c -> c.getSimpleName().toString()).toList();
    // A oneof a sealed component maps sources each of its members through that component's arm.
    Map<String, Correspondence> arms = new LinkedHashMap<>();
    for (OneofGroup group : oneofs) {
      if (reportedNullableOneof(spec, registry, domain, wire, group, need)) {
        return null;
      }
      List<Correspondence> resolved = oneofCorrespondences(spec, registry, group, need);
      if (resolved == null) {
        return null;
      }
      resolved.forEach(arm -> arms.put(arm.wireName(), arm));
    }
    Set<String> usedDomain = new LinkedHashSet<>();
    List<Correspondence> result = new ArrayList<>();
    for (WireShape.WireComponent wireComponent : wire.components()) {
      String wireName = wireComponent.name();
      if (derived.stream().anyMatch(field -> field.wireName().equals(wireName))) {
        continue;
      }
      Correspondence arm = arms.get(wireName);
      if (arm != null) {
        result.add(arm);
        continue;
      }
      String name = domainByWire.getOrDefault(wireName, wireName);
      RecordComponentElement domainComponent =
          domain.getRecordComponents().stream()
              .filter(c -> c.getSimpleName().contentEquals(name))
              .findFirst()
              .orElse(null);
      if (domainComponent == null) {
        Diagnostics.error(
            processingEnv.getMessager(),
            spec,
            TAG,
            (built ? "build-only field '" : "projection field '")
                + wire.element().getSimpleName()
                + "."
                + wireName
                + "' has no domain source.",
            "'"
                + wire.element().getSimpleName()
                + (built
                    ? "' maps build-only, so build fills each of its components from a domain"
                        + " component or a derived field."
                    : "' is smaller than '"
                        + domain.getSimpleName()
                        + "', so it maps as a projection: every wire component must name a domain"
                        + " component.")
                + " Found on "
                + domain.getSimpleName()
                + ": "
                + wireNames(domain.getRecordComponents())
                + ".",
            // A derived field's Getter names a primitive component by its wrapper.
            built
                ? "Align the component names, add a @MapField rename (on the component's leaf"
                    + " where it has one), or declare a derived field 'default Getter<"
                    + domain.getSimpleName()
                    + ", "
                    + ProcessorUtils.simpleTypeName(boxed(wireComponent.type()))
                    + "> "
                    + wireName
                    + "()' that computes it."
                : "Align the component names, or add a @MapField rename, on the component's"
                    + " leaf where it has one.");
        return null;
      }
      if (!usedDomain.add(name)) {
        Diagnostics.error(
            processingEnv.getMessager(),
            spec,
            TAG,
            "domain component '" + name + "' sources more than one wire component.",
            built
                ? "Each wire component takes its own source, and a @MapField rename moves its domain"
                    + " component to the wire component it names, so the same-named one is left"
                    + " without one."
                : "The projection write-back (asLens or patch) writes each wire component back to"
                    + " its own domain component; a shared source would discard one wire value on"
                    + " write-back.",
            built
                ? "Declare a derived field for one of the two wire components, or drop one of them."
                : "Point the @MapField rename at a different domain component, or drop one wire"
                    + " component.");
        return null;
      }
      TypeMirror domainType = componentType(domainDeclared, domainComponent);
      Correspondence resolved =
          resolveCorrespondence(
              spec,
              registry,
              domain,
              wire,
              name,
              wireName,
              writtenAs(wire, wireName, wireComponent.type(), domainType),
              domainType,
              spec,
              domainNames,
              need,
              projection);
      if (resolved == null) {
        return null;
      }
      result.add(resolved);
    }
    // A derived field sources the wire component the loop above left to it.
    derived.stream().map(field -> derivedCorrespondence(spec, field)).forEach(result::add);
    return result;
  }

  /**
   * The type {@code build} hands the wire component named {@code wireName}, which is {@code
   * wireType} bar one write site. A {@code @Singular} collection setter on a bean that is never
   * read takes any collection of its element type, such as {@code Collection<? extends String>},
   * and nothing reads a container of the setter's own back. So it takes the domain component's own
   * type when that fits, and otherwise the domain's {@code List}, {@code Set} or {@code Map}
   * holding the elements the setter takes, {@code List<TagDto>} for a {@code List<Tag>}, whose
   * elements then convert as a lifted container's do. A bean that is read has a getter, whose type
   * the property already carries.
   */
  private TypeMirror writtenAs(
      WireShape wire, String wireName, TypeMirror wireType, TypeMirror domainType) {
    if (!(writeSite(wire, wireName) instanceof WireShape.WriteSite.SingularCollection)
        || wire.direction() != WireShape.Direction.BUILD_ONLY) {
      return wireType;
    }
    Types types = processingEnv.getTypeUtils();
    // Only a container the copy rule copies is taken as the domain declares it: a subtype such as
    // an ArrayList is handed over as it is, and a builder may keep what it is handed.
    if (ContainerCopy.of(domainType) != null && types.isSubtype(domainType, wireType)) {
      return domainType;
    }
    // An unbounded wildcard resolves to nothing; what it stands for is held as an Object.
    TypeMirror object = processingEnv.getElementUtils().getTypeElement("java.lang.Object").asType();
    TypeMirror[] elements =
        ((DeclaredType) wireType)
            .getTypeArguments().stream()
                .map(
                    argument ->
                        Objects.requireNonNullElse(
                            ProcessorUtils.resolveWildcard(argument), object))
                .toArray(TypeMirror[]::new);
    return LIFTABLE_CONTAINERS.stream()
        .filter(container -> isExactly(domainType, container))
        .map(processingEnv.getElementUtils()::getTypeElement)
        .filter(container -> container.getTypeParameters().size() == elements.length)
        .<TypeMirror>map(container -> types.getDeclaredType(container, elements))
        .filter(holding -> types.isSubtype(holding, wireType))
        .findFirst()
        .orElse(wireType);
  }

  /**
   * The container analogue of the whole-component leaf check, applied BEFORE the identity
   * short-circuit (by the dense tiers and {@link #classifyUpdate} alike): an explicit
   * ELEMENT/VALUE-typed leaf on a {@code List}, {@code Set}, {@code Optional} or {@code Map}
   * component wins even when both sides declare the same container type, so a normalising {@code
   * ValidatedPrism<X, X>} still runs. For {@code Map} the key types must already match (keys are
   * identity-only); mismatches fall through to the post-identity diagnostics. Returns null when no
   * such leaf exists. {@code site} is how the unnameable-array refusal declares the whole-array
   * leaf.
   */
  private Correspondence containerLeafCorrespondence(
      TypeElement spec,
      String name,
      String wireName,
      TypeMirror wireType,
      TypeMirror domainType,
      LeafSite site) {
    TypeMirror[] elements = elementPair(wireType, domainType);
    if (elements != null) {
      return elementLeafCorrespondence(
          spec, name, wireName, Kind.ELEMENTS, elements[0], elements[1]);
    }
    TypeMirror[] arrayElements = arrayPair(wireType, domainType);
    if (arrayElements != null) {
      ExecutableElement leaf = findLeaf(spec, name, arrayElements[0], arrayElements[1]);
      if (!nameableArrayPair(arrayElements)) {
        // A leafless pair falls through: same-typed, it copies by identity, which needs no array
        // creation and so stays legal. A leaf CANNOT be honoured, and dropping it silently would
        // leave the component copied unvalidated - the typo'd-leaf hazard, so it is reported.
        if (leaf != null) {
          reportUnnameableArray(spec, name, arrayElements, site);
        }
        return null;
      }
      return leaf == null
          ? null
          : new Correspondence(name, wireName, Kind.ARRAY, leafCall(spec, leaf.getSimpleName()))
              .withDomainElement(
                  ProcessorUtils.typeNameOf(
                      processingEnv.getTypeUtils(),
                      processingEnv.getElementUtils(),
                      arrayElements[1],
                      implPackage(spec)));
    }
    TypeMirror wireElement = containerElement(wireType, "java.util.Optional");
    TypeMirror domainElement = containerElement(domainType, "java.util.Optional");
    if (wireElement != null && domainElement != null) {
      return elementLeafCorrespondence(
          spec, name, wireName, Kind.OPTIONAL, wireElement, domainElement);
    }
    return mapLeafCorrespondence(spec, name, wireName, wireType, domainType);
  }

  /**
   * The {@code Map} half of {@link #containerLeafCorrespondence}: a value leaf named after the
   * component, a key leaf a {@code @MapKey} names, or both.
   *
   * <p>Without a key leaf the key types must already match — keys pass through by identity, and a
   * mismatch falls through to the post-identity diagnostic that offers {@code @MapKey} as the fix.
   * With one, the keys convert and the values are copied, lifted through their own leaf, or (back
   * in {@link #resolvePair}) through a nested spec.
   */
  private Correspondence mapLeafCorrespondence(
      TypeElement spec, String name, String wireName, TypeMirror wireType, TypeMirror domainType) {
    DeclaredType[] pair = mapPair(wireType, domainType);
    if (pair == null) {
      return null;
    }
    TypeMirror wireKey = pair[0].getTypeArguments().getFirst();
    TypeMirror domainKey = pair[1].getTypeArguments().getFirst();
    TypeMirror wireValue = pair[0].getTypeArguments().get(1);
    TypeMirror domainValue = pair[1].getTypeArguments().get(1);
    ExecutableElement keyLeaf = findKeyLeaf(spec, name, wireKey, domainKey);
    ExecutableElement valueLeaf = findLeaf(spec, name, wireValue, domainValue);
    if (keyLeaf == null) {
      // The keys pass through as they are, so they carry the null scan an identity component of
      // their type would, which the leg runs around the bulk form.
      return valueLeaf != null && processingEnv.getTypeUtils().isSameType(wireKey, domainKey)
          ? new Correspondence(name, wireName, Kind.MAP, leafCall(spec, valueLeaf.getSimpleName()))
              .withIdentity(nullScan(domainKey), null)
              .withDomainElement(
                  keyArgument(
                      processingEnv.getTypeUtils(),
                      processingEnv.getElementUtils(),
                      wireKey,
                      implPackage(spec)))
              .withKeysNarrowed(
                  keysNarrowed(
                      processingEnv.getTypeUtils(),
                      processingEnv.getElementUtils(),
                      wireKey,
                      domainKey,
                      domainValue,
                      NullnessMarks.of(processingEnv.getElementUtils(), spec),
                      implPackage(spec)))
          : null;
    }
    if (valueLeaf != null) {
      return new Correspondence(
              name, wireName, Kind.MAP_ENTRIES, leafCall(spec, keyLeaf.getSimpleName()))
          .withValues(PrismResolution.of(leafCall(spec, valueLeaf.getSimpleName())));
    }
    if (!processingEnv.getTypeUtils().isSameType(wireValue, domainValue)) {
      return null;
    }
    // The values copy, so they carry the null scan an identity component of their type would,
    // and a scan passes through parseEntries, which infers the value type unless it is named.
    // The map is read and written through a copy of its own when its values have one, so no value
    // is shared either: the rebuild around the keys would otherwise carry each one across as it is.
    NullScan values = nullScan(domainValue);
    ContainerCopy map = ContainerCopy.of(domainType);
    return new Correspondence(
            name, wireName, Kind.MAP_KEYS, leafCall(spec, keyLeaf.getSimpleName()))
        .withIdentity(values, map.nested() ? map : null)
        .withDomainElement(
            values == null
                ? null
                : wildcardWitness(
                    processingEnv.getTypeUtils(),
                    processingEnv.getElementUtils(),
                    domainValue,
                    implPackage(spec)));
  }

  /**
   * The key leaf a {@code @MapKey} declares for {@code name}, or null. Its shape is a value leaf's,
   * over the KEY types; {@link #checkMapKeysApply} has already reported an annotation that names no
   * {@code Map} component, so a null here means only that the leaf does not convert this pair.
   */
  private ExecutableElement findKeyLeaf(
      TypeElement spec, String name, TypeMirror wireKey, TypeMirror domainKey) {
    for (ExecutableElement method : specMembers(spec)) {
      MapKey declared = method.getAnnotation(MapKey.class);
      if (declared != null
          && declared.value().equals(name)
          && leafConverts(spec, method, wireKey, domainKey)) {
        return method;
      }
    }
    return null;
  }

  /**
   * Whether a key leaf declared on this spec is reached, refusing one that a leaf over the whole
   * component pre-empts. The whole-component leaf is tried before a {@code Map}'s key and value
   * leaves, so the keys never reach the key leaf, and a key leaf that silently never runs is the
   * typo'd-leaf hazard again. An inherited key leaf stays inert, as one naming nothing does: a
   * mix-in may carry it for specs that map the component by its parts, while this one maps it
   * whole. {@code site} is how a leaf is declared in the whole leaf's place, carrying the
   * annotation where a record wire's bridge needs it.
   */
  private boolean checkKeyLeafReached(
      TypeElement spec,
      String name,
      ExecutableElement wholeLeaf,
      TypeMirror wireType,
      TypeMirror domainType,
      LeafSite site) {
    ExecutableElement keyLeaf =
        specMembers(spec).stream()
            .filter(method -> declaredLocally(method, spec))
            .filter(
                method ->
                    method.getAnnotation(MapKey.class) instanceof MapKey declared
                        && declared.value().equals(name))
            .findFirst()
            .orElse(null);
    if (keyLeaf == null) {
      return true;
    }
    String whole = "'" + wholeLeaf.getSimpleName() + "()'";
    String key = "'" + keyLeaf.getSimpleName() + "()'";
    String keepWhole = "remove " + key + " to keep converting '" + name + "' whole";
    // Mapping by parts is offered only where it works once the whole leaf goes: the spec declares
    // that leaf, so it can replace it, and the key leaf converts the keys of the Map left, which
    // on a bean is the one its Optional bridges. The value leaf beside it is offered only where
    // the values can be named (liftedPair).
    TypeMirror domainMap =
        containerElement(domainType, "java.util.Optional") instanceof TypeMirror element
            ? bridgeElement(element)
            : domainType;
    DeclaredType[] maps = declaredLocally(wholeLeaf, spec) ? mapPair(wireType, domainMap) : null;
    TypeMirror[] values =
        maps != null
                && findKeyLeaf(
                        spec,
                        name,
                        maps[0].getTypeArguments().getFirst(),
                        maps[1].getTypeArguments().getFirst())
                    != null
            ? liftedPair(spec, name, wireType, domainMap)
            : null;
    String fix;
    if (values == null) {
      fix = ProcessorUtils.capitalise(keepWhole) + ".";
    } else if (processingEnv.getTypeUtils().isSameType(values[0], values[1])) {
      // A record wire's bridge and a rename are declared by annotation, so the whole leaf gives
      // way to the bare marker carrying them rather than to nothing, restating the component as
      // the domain declares it, which a bridge marker is held to.
      fix =
          (site.annotation().isEmpty()
                  ? "Remove " + whole
                  : "Replace "
                      + whole
                      + " with the marker '"
                      + site.annotation()
                      + ProcessorUtils.qualifiedTypeName(site.component())
                      + " "
                      + name
                      + "();'")
              + ", so the keys convert through "
              + key
              + " and the values copy, or "
              + keepWhole
              + ".";
    } else {
      fix =
          "Replace "
              + whole
              + " with the value leaf "
              + site.leaf(name, values[0], values[1])
              + ", which converts the values while "
              + key
              + " converts the keys, or "
              + keepWhole
              + ".";
    }
    Diagnostics.error(
        processingEnv.getMessager(),
        keyLeaf,
        TAG,
        "@MapKey(\""
            + name
            + "\") leaf "
            + key
            + " never runs: "
            + whole
            + inheritedNote(wholeLeaf, spec)
            + " is a leaf over the whole component '"
            + name
            + "'.",
        "A whole-component leaf is tried before a Map's key and value leaves.",
        fix);
    return false;
  }

  /**
   * The (wire, domain) element types when both sides declare the <em>same</em> element container —
   * exactly {@code List} or exactly {@code Set}, each parameterised — else null.
   *
   * <p>Lifting needs the same container on both sides, so a {@code List} against a {@code Set} is
   * not a pair: it falls through to the no-usable-source diagnostic like any other mismatch, rather
   * than silently changing the collection's contract. A subtype ({@code ArrayList}) is not a pair
   * either, matching {@code Map}'s exactness rule.
   */
  private TypeMirror[] elementPair(TypeMirror wireType, TypeMirror domainType) {
    for (String container : ELEMENT_CONTAINERS) {
      TypeMirror wireElement = containerElement(wireType, container);
      TypeMirror domainElement = containerElement(domainType, container);
      if (wireElement != null && domainElement != null) {
        return new TypeMirror[] {wireElement, domainElement};
      }
    }
    return null;
  }

  /**
   * The (wire, domain) component types when both sides are arrays of <em>reference</em> elements,
   * else null.
   *
   * <p>A primitive array has no element mapping to do — a {@code ValidatedPrism} cannot focus a
   * primitive, and a primitive element cannot be null either — so it stays a plain identity copy
   * rather than reaching a lifting route it could never satisfy.
   */
  private static TypeMirror[] arrayPair(TypeMirror wireType, TypeMirror domainType) {
    return wireType instanceof ArrayType wireArray
            && domainType instanceof ArrayType domainArray
            && !wireArray.getComponentType().getKind().isPrimitive()
            && !domainArray.getComponentType().getKind().isPrimitive()
        ? new TypeMirror[] {wireArray.getComponentType(), domainArray.getComponentType()}
        : null;
  }

  /**
   * Whether an array of this element type can name its own constructor, which a lifted array's
   * emission needs on both sides ({@code Domain[]::new} to parse into, {@code Wire[]::new} to build
   * into).
   *
   * <p>Java forbids <em>generic array creation</em>, so a type variable ({@code T[]::new}) and a
   * parameterised type ({@code List<String>[]::new}) are both rejected by javac — inside the
   * generated Impl, where the author cannot fix them. Raw and unbounded-wildcard element types are
   * reifiable and compile, as does an array of anything nameable (or of a primitive).
   */
  private static boolean canNameArrayConstructor(TypeMirror element) {
    return switch (element.getKind()) {
      // An unresolved element, which only a class file naming a type missing from the classpath can
      // still carry here, steps aside rather than reading as unnameable.
      case ERROR -> true;
      case DECLARED ->
          ((DeclaredType) element)
              .getTypeArguments().stream()
                  .allMatch(
                      argument ->
                          argument instanceof WildcardType wildcard
                              && wildcard.getExtendsBound() == null
                              && wildcard.getSuperBound() == null);
      case ARRAY -> {
        TypeMirror component = ((ArrayType) element).getComponentType();
        yield component.getKind().isPrimitive() || canNameArrayConstructor(component);
      }
      default -> false;
    };
  }

  /** Whether both sides of an array pair can name their constructors, as lifting needs. */
  private static boolean nameableArrayPair(TypeMirror[] elements) {
    return canNameArrayConstructor(elements[0]) && canNameArrayConstructor(elements[1]);
  }

  /**
   * The one shape a lifted array cannot emit: an element type no {@code new} can name. Reported
   * rather than left to the no-usable-source fall-through, which would offer an element leaf the
   * emission could never carry. The whole-array leaf it offers instead is declared as {@code site}
   * declares one, so on a component carrying the {@code @OptionalBridge} marker it carries the
   * annotation and replaces the marker.
   */
  private void reportUnnameableArray(
      TypeElement spec, String name, TypeMirror[] elements, LeafSite site) {
    TypeMirror offending = canNameArrayConstructor(elements[1]) ? elements[0] : elements[1];
    Diagnostics.error(
        processingEnv.getMessager(),
        spec,
        TAG,
        "field '"
            + name
            + "' is an array whose element type "
            + ProcessorUtils.qualifiedTypeName(offending)
            + " cannot name an array constructor.",
        "Lifting an array builds a new array of the element type, and Java forbids creating an"
            + " array of a type variable or of a parameterised type, so the generated '"
            + ProcessorUtils.qualifiedTypeName(offending)
            + "[]::new' would not compile.",
        "Declare the component as a List on both sides, which lifts the same way and needs no"
            + " array creation, or map the arrays whole with the leaf "
            + site.declaration(
                name,
                processingEnv.getTypeUtils().getArrayType(elements[0]),
                processingEnv.getTypeUtils().getArrayType(elements[1]))
            + " over the array types.");
  }

  /**
   * The (wire, domain) pair as parameterised {@code Map} types, else null — key sameness NOT
   * required, because a {@code @MapKey} leaf may convert them. {@link #liftedPair} adds the key
   * gate where a fix line must offer only a value leaf the resolver would consult.
   */
  private DeclaredType[] mapPair(TypeMirror wireType, TypeMirror domainType) {
    DeclaredType wireMap = asMapType(wireType);
    DeclaredType domainMap = asMapType(domainType);
    return wireMap != null
            && domainMap != null
            && wireMap.getTypeArguments().size() == 2
            && domainMap.getTypeArguments().size() == 2
        ? new DeclaredType[] {wireMap, domainMap}
        : null;
  }

  private Correspondence elementLeafCorrespondence(
      TypeElement spec,
      String name,
      String wireName,
      Kind kind,
      TypeMirror wireElement,
      TypeMirror domainElement) {
    ExecutableElement leaf = findLeaf(spec, name, wireElement, domainElement);
    return leaf == null
        ? null
        : new Correspondence(name, wireName, kind, leafCall(spec, leaf.getSimpleName()));
  }

  private ExecutableElement findLeaf(
      TypeElement spec, String name, TypeMirror wireType, TypeMirror domainType) {
    for (ExecutableElement method : specMembers(spec)) {
      // A @MapKey leaf converts the KEY side of the component its annotation names, never the
      // component its own name would suggest, so it is never a value leaf. A @MapField leaf is
      // one: the rename it also carries only moves the wire component it reads.
      if (!method.getSimpleName().contentEquals(name)
          || method.getAnnotation(MapKey.class) != null) {
        continue;
      }
      if (leafConverts(spec, method, wireType, domainType)) {
        return method;
      }
    }
    return null;
  }

  /**
   * Whether {@code method} is leaf-shaped and converts exactly this pair: a zero-parameter {@code
   * default} or abstract method returning {@code ValidatedPrism<wireType, domainType>}. Shared by
   * the value leaves ({@link #findLeaf}, matched by name) and the key leaves ({@link #findKeyLeaf},
   * matched by {@code @MapKey}), so the two can never drift on what counts as a leaf.
   */
  private boolean leafConverts(
      TypeElement spec, ExecutableElement method, TypeMirror wireType, TypeMirror domainType) {
    boolean leafShaped = method.isDefault() || method.getModifiers().contains(Modifier.ABSTRACT);
    if (!leafShaped || !method.getParameters().isEmpty()) {
      return false;
    }
    if (!(memberTypeIn(spec, method) instanceof DeclaredType returnType)) {
      return false;
    }
    TypeElement raw = (TypeElement) returnType.asElement();
    if (!raw.getQualifiedName().contentEquals(VALIDATED_PRISM)
        || returnType.getTypeArguments().size() != 2) {
      return false;
    }
    return processingEnv.getTypeUtils().isSameType(returnType.getTypeArguments().get(0), wireType)
        && processingEnv
            .getTypeUtils()
            .isSameType(returnType.getTypeArguments().get(1), domainType);
  }

  /**
   * Says why a same-named default method is not the pair's leaf, spelling out the leaves that would
   * be: the one over the whole pair, and the one over its elements where a container lifts them.
   * Neither exists for a primitive side, which no {@code ValidatedPrism} can name, and which the
   * caller explains.
   */
  private String leafNearMissHint(
      TypeElement spec, String name, TypeMirror wireType, TypeMirror domainType) {
    ExecutableElement method = sameNamedDefault(spec, name);
    if (method == null) {
      return "";
    }
    LeafOffer offer = leafOffer(spec, name, wireType, domainType);
    return " A default method '"
        + name
        + "()' exists but returns '"
        + ProcessorUtils.qualifiedTypeName(memberTypeIn(spec, method))
        + "'"
        + (method.getParameters().isEmpty() ? "" : " and declares parameters")
        + (hasPrimitive(wireType, domainType)
            ? "."
            : " — a leaf must be a zero-parameter default method returning exactly"
                + " ValidatedPrism<"
                + ProcessorUtils.qualifiedTypeName(wireType)
                + ", "
                + ProcessorUtils.qualifiedTypeName(domainType)
                + "> (wire first, domain second)"
                + (offer.lifts()
                    ? ", or ValidatedPrism<"
                        + ProcessorUtils.qualifiedTypeName(offer.wire())
                        + ", "
                        + ProcessorUtils.qualifiedTypeName(offer.domain())
                        + "> over the "
                        + offer.parts()
                        + " types"
                    : "")
                + ".");
  }

  /**
   * The lifting rule, said where two containers meet that do not lift as declared: element lifting,
   * through a leaf or a spec, reaches one level into a component both sides declare as the same one
   * of the containers {@link #liftedPair} accepts. Said for containers that are not those, and for
   * lifted elements that are containers again, where a leaf over the inner elements is the likely
   * mistake. Empty for any other pair.
   */
  private String liftingRuleHint(
      TypeElement spec, String name, TypeMirror wireType, TypeMirror domainType) {
    LeafOffer offer = leafOffer(spec, name, wireType, domainType);
    return containerLike(offer.wire()) && containerLike(offer.domain())
        ? " Element lifting, through a leaf or a spec, reaches one level into a component both"
            + " sides declare as the same container, named exactly: List, Set, Optional, an array"
            + " of a reference type, or a Map, whose values lift, each over an element type named"
            + " rather than a wildcard."
        : "";
  }

  /** Whether a type is a container of any kind: an array, an Optional, a Collection or a Map. */
  private boolean containerLike(TypeMirror type) {
    Types types = processingEnv.getTypeUtils();
    Elements elements = processingEnv.getElementUtils();
    return type.getKind() == TypeKind.ARRAY
        || isExactly(type, "java.util.Optional")
        || Stream.of("java.util.Collection", "java.util.Map")
            .anyMatch(
                container ->
                    types.isSubtype(
                        types.erasure(type),
                        types.erasure(elements.getTypeElement(container).asType())));
  }

  /**
   * For a container pair that does not lift as declared, the declaration that would: each side as
   * the exact container it already is ({@code ArrayList<E>} is a {@code List<E>}), its elements
   * named rather than bounded by an {@code extends} wildcard. Offered only when that pair has a
   * source, so that following it maps the component: the elements copy, a leaf named after the
   * component converts them, or the one plain spec serving the site maps them (an element-mapped
   * one resolves only once its own leaves do). Empty otherwise, for a pair that lifts as declared,
   * whose elements would have resolved already if they had a source, and for a generic record,
   * whose declaration names type variables where these types are instantiated.
   */
  private String liftableOffer(MemberSite member, TypeMirror wireType, TypeMirror domainType) {
    TypeMirror wireView = liftableView(wireType);
    TypeMirror domainView = liftableView(domainType);
    TypeMirror[] elements =
        Stream.of(member.domain(), member.wire().element())
                .anyMatch(owner -> !owner.getTypeParameters().isEmpty())
            ? null
            : liftedPair(member.spec(), member.name(), wireView, domainView);
    if (elements == null) {
      return "";
    }
    ExecutableElement leaf = findLeaf(member.spec(), member.name(), elements[0], elements[1]);
    List<RegisteredSpec> serving =
        servingCandidates(member.spec(), member.registry(), elements[0], elements[1], member.need())
            .chosen();
    String through =
        processingEnv.getTypeUtils().isSameType(elements[0], elements[1])
            ? "copies"
            : leaf != null
                ? "lifts through the leaf '" + leaf.getSimpleName() + "()'"
                : serving.size() == 1 && abstractLeaves(serving.getFirst().spec()).isEmpty()
                    ? "lifts through '" + serving.getFirst().describe() + "'"
                    : null;
    return through == null
        ? ""
        : ", or declare the component as "
            + ProcessorUtils.qualifiedTypeName(domainView)
            + " on '"
            + member.domain().getSimpleName()
            + "' and as "
            + ProcessorUtils.qualifiedTypeName(wireView)
            + " on '"
            + member.wire().element().getSimpleName()
            + "', which then "
            + through;
  }

  /**
   * The exact container a type already is, as lifting names it: its {@code List}, {@code Set},
   * {@code Optional} or {@code Map} supertype, an {@code extends} wildcard argument read as its
   * bound. The type itself when it is none of those, or when an argument is unbounded or bounded
   * below, which names no element type to declare.
   */
  private TypeMirror liftableView(TypeMirror type) {
    if (!(type instanceof DeclaredType)) {
      return type;
    }
    Types types = processingEnv.getTypeUtils();
    for (String container : LIFTABLE_CONTAINERS) {
      if (ProcessorUtils.supertypeOf(
              types, type, processingEnv.getElementUtils().getTypeElement(container))
          instanceof DeclaredType view) {
        List<TypeMirror> arguments =
            view.getTypeArguments().stream().map(ProcessorUtils::resolveWildcard).toList();
        return arguments.stream().anyMatch(argument -> argument == null)
            ? type
            : types.getDeclaredType(
                (TypeElement) view.asElement(), arguments.toArray(TypeMirror[]::new));
      }
    }
    return type;
  }

  /** How a diagnostic names one wire member: a bean has properties, a record has components. */
  private static String wireMemberTerm(WireShape wire) {
    return switch (wire) {
      case WireShape.BeanShape _ -> "bean property";
      case WireShape.RecordShape _ -> "record component";
    };
  }

  /**
   * The {@link OptionalBridge} half of the no-usable-source fix, offered first when the pair has
   * the bridge's shape: a domain {@code Optional<E>} against a wire component that can hold the
   * {@code null} encoding absence. The alternative the generic fix goes on to offer is a leaf over
   * the whole {@code Optional}, which maps the pair without giving it an absent state, so the
   * declaration that does is named first, and in full: both offers are pasteable, and the author
   * chooses by what the field means. The bare marker is offered wherever the present element needs
   * no leaf: it copies, or a single mapping serving the site covers the element pair, which the
   * bridge nests through. With two, the element leaf that chooses between them is offered instead.
   * A leaf the spec already has over the elements is offered the annotation alone, and any other
   * same-named default, or the rename marker, is offered for replacement, since the spec cannot
   * declare both ({@link #leafLine}); the offer carries the component's rename ({@link
   * #renameAnnotation}). Empty when the shape cannot bridge. Never asked of a primitive wire
   * member, which cannot hold the {@code null} and is offered its wrapper first ({@link
   * #primitiveFix}). A component declared non-null ({@code nonNull}) is told to take a
   * {@code @Nullable} as well, so the offer does not lead to the refusal a bridge onto it would
   * draw ({@link #reportNonNullBridge}).
   */
  private String bridgeOffer(
      TypeElement spec,
      List<RegisteredSpec> registry,
      String name,
      String wireName,
      TypeMirror wireType,
      TypeMirror domainType,
      Need need,
      NonNullSite nonNull) {
    TypeMirror declaredElement = containerElement(domainType, "java.util.Optional");
    if (declaredElement == null || containerElement(wireType, "java.util.Optional") != null) {
      return "";
    }
    TypeMirror element = bridgeElement(declaredElement);
    // A container's elements lift one by one, as they would unbridged, so the spec the bridge
    // nests them through, and the leaf that would stand in for it, are over the elements.
    LeafOffer offer = leafOffer(spec, name, wireType, element);
    boolean needsNoLeaf =
        processingEnv.getTypeUtils().isSameType(wireType, element)
            || servingCandidates(spec, registry, offer.wire(), offer.domain(), need).chosen().size()
                == 1;
    String nullable = nonNull == null ? "" : ", and " + nullableFix(nonNull);
    if (findLeaf(spec, name, offer.wire(), offer.domain()) != null) {
      return "Annotate '"
          + name
          + "()' with @OptionalBridge"
          + nullable
          + ", so an absent value reads as a null wire component and a present one converts. ";
    }
    String rename = keptAnnotations(spec, name, wireName);
    return needsNoLeaf
        ? leafLine(
                spec,
                name,
                "'@OptionalBridge "
                    + rename
                    + ProcessorUtils.qualifiedTypeName(domainType)
                    + " "
                    + name
                    + "();'")
            + nullable
            + ", so an absent value reads as a null wire component and back. "
        : leafLine(
                spec,
                name,
                leafSpelling("@OptionalBridge " + rename, offer.wire(), offer.domain(), name))
            + ", a leaf over the ELEMENT types"
            + nullable
            + ", so an absent value reads as a null wire component and a present one converts. ";
  }

  private String unusableSpecHint(
      TypeElement spec,
      List<RegisteredSpec> registry,
      TypeMirror wireType,
      TypeMirror domainType,
      Need need) {
    return unusableSpecHint(
        spec, registry, wireType, domainType, need, "be nested in a mapping that " + need.site());
  }

  private String unusableSpecHint(
      TypeElement spec,
      List<RegisteredSpec> registry,
      TypeMirror wireType,
      TypeMirror domainType,
      Need need,
      String purpose) {
    return unusableSpecHint(
        processingEnv.getTypeUtils(), spec, registry, wireType, domainType, need, purpose);
  }

  /**
   * Names a spec that maps the pair but does not serve the site, and what it lacks; {@code purpose}
   * is what the site would have used it for. A generic spec maps it where it {@link #covers} it, as
   * it would have been matched had it served. Where no spec maps the pair, it names instead a
   * generic spec whose bounds refuse it ({@link #outOfBoundsHint}). Empty when there is neither.
   * Shared with a merge's fills, whose spec is the merge interface.
   */
  static String unusableSpecHint(
      Types types,
      TypeElement spec,
      List<RegisteredSpec> registry,
      TypeMirror wireType,
      TypeMirror domainType,
      Need need,
      String purpose) {
    List<RegisteredSpec> covering =
        registry.stream().filter(r -> covers(types, spec, r, domainType, wireType)).toList();
    if (covering.isEmpty()) {
      return outOfBoundsHint(types, spec, registry, wireType, domainType, need, purpose);
    }
    return covering.stream()
        .filter(r -> !r.serves(need))
        .findFirst()
        .map(r -> r.unusable("maps this pair", purpose, need))
        .orElse("");
  }

  /**
   * The expression {@code build} fills a wire component with, from its correspondence. The value is
   * the same on either wire shape; only the write around it differs. A copy, and the container an
   * element-lifted leg builds, is typed as its site where the site declares its type arguments more
   * nullable ({@link NullableArgumentCast}).
   */
  private static CodeBlock buildValue(
      Types types,
      Elements elements,
      WireShape wire,
      TypeElement domain,
      WireShape.WireComponent wc,
      List<Correspondence> comps,
      String targetPackage) {
    Correspondence c = correspondenceFor(wc, comps);
    CodeBlock value =
        switch (c.kind()) {
          case LEAF, ELEMENTS, ARRAY, MAP, MAP_KEYS, MAP_ENTRIES ->
              buildCall(types, elements, c, wc, targetPackage).on(domainRead(c));
          case OPTIONAL ->
              CodeBlock.of(
                  "$L.map($L)",
                  domainRead(c),
                  buildCall(types, elements, c, wc, targetPackage).asFunction());
          // The domain Optional is carried as-is, or its present value built as the unbridged
          // pair's.
          case OPTIONAL_BRIDGE -> bridgeBuildValue(types, elements, wc, c, targetPackage);
          case IDENTITY -> domainRead(c);
          case DERIVED -> CodeBlock.of("$L.get(domain)", c.prism());
          // The variant the write's guard bound, into its member through the pair's spec, or
          // from its one component.
          case ONEOF ->
              c.arm().prism() == null
                  ? CodeBlock.of("hkj$$v.$L()", c.arm().component())
                  : buildCall(types, elements, c, wc, targetPackage).on(CodeBlock.of("hkj$$v"));
        };
    // What the domain holds reaches the wire as a copy, never as the domain's own container.
    CodeBlock copied =
        c.valueCopy() == null
            ? value
            : ContainerCopy.through(
                types,
                elements,
                c.valueCopy(),
                builtType(c, domain),
                targetPackage,
                value,
                SCAN_SCOPE);
    TypeMirror to = siteType(types, wire, wc);
    // Only a container build makes can be typed wider; a derived field has no component to read.
    Fresh fresh =
        to == null || c.kind() == Kind.DERIVED ? null : fresh(c, componentType(c, domain));
    return fresh == null
        ? copied
        : NullableArgumentCast.on(
            types, elements, fresh.copy(), fresh.type(), to, targetPackage, copied);
  }

  /**
   * A container {@code build} makes, typed as a nullness checker reads it, and the {@code copy}
   * that says which levels of it are fresh.
   */
  private record Fresh(ContainerCopy copy, TypeMirror type) {}

  /**
   * What {@code build} makes for {@code c}, from {@code type}, its component's on the domain side:
   * the levels a copy makes ({@link #held}), or the one level an element-lifted {@code List},
   * {@code Set} or {@code Map} builds ({@link Correspondence#builtType}), bridged or not. Null
   * where it hands on a container it did not make. A lifted array needs neither, since a checker
   * takes a {@code String[]} where a {@code @Nullable String[]} is asked for.
   */
  private static Fresh fresh(Correspondence c, TypeMirror type) {
    TypeMirror copied = c.valueCopy() == null ? null : held(c, type);
    if (copied != null) {
      return new Fresh(c.valueCopy(), copied);
    }
    Correspondence leg = c.kind() == Kind.OPTIONAL_BRIDGE ? c.present() : c;
    TypeMirror built = leg.builtType();
    // A @MapKey map whose values hold containers copies them as well, and its copy says which
    // levels inside them are fresh; any other bulk form makes its own level alone.
    return built == null
        ? null
        : new Fresh(
            Objects.requireNonNullElseGet(leg.valueCopy(), () -> ContainerCopy.level(built)),
            built);
  }

  /**
   * The type of the parameter {@code build} hands {@code wc}'s value to: a record's canonical
   * constructor's, or a setter's or builder setter's, either of which may take less than the
   * component or the getter declares. Null for a property written any other way: a getter-only
   * list's {@code addAll} takes a {@code Collection<? extends E>}, which a copy holding no {@code
   * null} already is.
   */
  private static TypeMirror siteType(Types types, WireShape wire, WireShape.WireComponent wc) {
    return switch (wire) {
      case WireShape.RecordShape record ->
          GuardedConstruction.takenAs(types, record.element(), wc.name());
      case WireShape.BeanShape bean ->
          writeSite(bean, wc.name()) instanceof WireShape.WriteSite.Setter setter
              ? setter.parameter().asType()
              : null;
    };
  }

  /**
   * The type of the value {@code c} copies, from {@code type}, its component's on the domain side:
   * that type, or, bridged as it is, the type its {@code Optional} holds. Null where {@code c}
   * converts the value instead, through a leaf or a nested spec, or where the component names its
   * {@code Optional} through a type variable. {@code build} reads it from the component's own type,
   * and {@code parse} hands it on as its canonical constructor's.
   */
  private static TypeMirror held(Correspondence c, TypeMirror type) {
    return switch (c.kind()) {
      case IDENTITY -> type;
      case OPTIONAL_BRIDGE -> c.present().prism() == null ? optionalArgument(type) : null;
      default -> null;
    };
  }

  /**
   * The type a domain {@code Optional} holds, or null where {@code type} names it through a type
   * variable ({@code O extends Optional<List<String>>}), which declares no argument to read.
   */
  private static TypeMirror optionalArgument(TypeMirror type) {
    return type.getKind() == TypeKind.DECLARED
        ? ((DeclaredType) type).getTypeArguments().getFirst()
        : null;
  }

  /** The type the domain declares {@code c}'s component with, in its record or its group's. */
  private static TypeMirror componentType(Correspondence c, TypeElement domain) {
    return componentNamed(owner(c, domain), c.name()).asType();
  }

  /**
   * The type of the value {@code build} hands through {@code c}'s copy: the domain's component, or,
   * for a bridge, the value its {@code Optional} holds.
   */
  private static TypeMirror builtType(Correspondence c, TypeElement domain) {
    TypeMirror type = componentType(c, domain);
    return c.kind() == Kind.OPTIONAL_BRIDGE ? optionalArgument(type) : type;
  }

  /**
   * The type the canonical constructor of {@code c}'s record, the domain or its group, takes the
   * component as: what {@code parse} hands it.
   */
  private static TypeMirror takenType(Types types, Correspondence c, TypeElement domain) {
    return GuardedConstruction.takenAs(types, owner(c, domain), c.name());
  }

  /** The record {@code c}'s component belongs to: the domain, or its flattened group's. */
  private static TypeElement owner(Correspondence c, TypeElement domain) {
    return c.group() == null ? domain : c.group().record();
  }

  /**
   * One {@code ValidatedPrism} call a converting correspondence makes: the prism, the method, and
   * the argument that follows the value in the two-argument bulk forms (an array constructor, or a
   * {@code Map}'s value prism), null in the one-argument forms. {@code keys} is the scan a map's
   * passed-through keys take around its {@code parseValues}, a one-argument form, where they hold
   * containers ({@link NullScan#aroundParse}); null for every other call. {@code key} is the key
   * type that {@code parseValues} is given where it is called outright and the keys pass through
   * holding a nullable type argument ({@link #keyArgument}); null for every other call. {@code
   * narrowed} is the type the scanned parse is cast to where the domain narrows the keys ({@link
   * #keysNarrowed}); null for every other call. A leg applies the call to a value it holds ({@link
   * #on}) or hands it on as a function ({@link #asFunction}), and both render from here, so a
   * bridged leg makes exactly the call its unbridged pair makes, on either tier.
   */
  private record PrismCall(
      CodeBlock prism,
      String method,
      CodeBlock trailing,
      NullScan keys,
      TypeName key,
      TypeName narrowed) {

    PrismCall(CodeBlock prism, String method, CodeBlock trailing) {
      this(prism, method, trailing, null, null, null);
    }

    CodeBlock on(CodeBlock value) {
      CodeBlock call =
          trailing != null
              ? CodeBlock.of("$L.$L($L, $L)", prism, method, value, trailing)
              : key != null
                  ? CodeBlock.of("$L.<$T>$L($L)", prism, key, method, value)
                  : CodeBlock.of("$L.$L($L)", prism, method, value);
      if (keys == null) {
        return call;
      }
      // The helper takes the bulk form's result as its first argument, so the parse runs first.
      // The cast is bracketed, since a bridge maps the result on.
      CodeBlock scanned = keys.aroundParse(value, call, SCAN_SCOPE);
      return narrowed == null ? scanned : CodeBlock.of("(($T) $L)", narrowed, scanned);
    }

    /**
     * A two-argument form, or one whose keys are scanned around it, cannot be a bare method
     * reference, so it rides in a lambda. A method reference needs no key type: a nullness checker
     * infers it from the map the reference is applied to.
     */
    CodeBlock asFunction() {
      return trailing == null && keys == null
          ? CodeBlock.of("$L::$L", prism, method)
          : CodeBlock.of("v -> $L", on(CodeBlock.of("v")));
    }
  }

  /**
   * The call {@code build} makes for a converting correspondence: a leaf's {@code build}, or the
   * bulk form its container lifts through. The wire element type names the array a lifted array
   * renders into.
   */
  private static PrismCall buildCall(
      Types types,
      Elements elements,
      Correspondence c,
      WireShape.WireComponent wc,
      String targetPackage) {
    return switch (c.kind()) {
      case ELEMENTS -> new PrismCall(c.built(), "buildAll", null);
      case ARRAY ->
          new PrismCall(
              c.built(),
              "buildAll",
              arrayConstructor(
                  ProcessorUtils.typeNameOf(
                      types, elements, ((ArrayType) wc.type()).getComponentType(), targetPackage)));
      case MAP -> new PrismCall(c.built(), "buildValues", null);
      case MAP_KEYS -> new PrismCall(c.built(), "buildKeys", null);
      // The key prism is the receiver, and the value prism rides as the argument.
      case MAP_ENTRIES -> new PrismCall(c.built(), "buildEntries", c.builtValues());
      // A oneof's arm builds its member through the pair's spec.
      case ONEOF -> new PrismCall(c.built(), "build", null);
      default -> new PrismCall(c.built(), "build", null);
    };
  }

  /**
   * The constructor of an array of {@code element}, {@code String[]::new}, with no type annotation
   * in it: the array it creates is the same without one, and a nullness checker cannot read one
   * there, since NullAway throws at {@code @Nullable String[]::new}. The element type is one an
   * array can name ({@link #nameableArrayPair}), so it holds no type argument to look inside.
   */
  private static CodeBlock arrayConstructor(TypeName element) {
    return CodeBlock.of("$T[]::new", unannotated(element));
  }

  /** {@code type} with no type annotation on it, or on any array component inside it. */
  private static TypeName unannotated(TypeName type) {
    return type instanceof ArrayTypeName array
        ? ArrayTypeName.of(unannotated(array.componentType()))
        : type.withoutAnnotations();
  }

  /**
   * The call {@code parse} makes for a converting kind: a leaf's {@code parse}, or the bulk form
   * its container lifts through. The domain element type names the array a lifted array parses
   * into. Taken apart rather than as a correspondence because the sparse tier's edits carry the
   * same four parts.
   */
  private static PrismCall parseCall(
      Kind kind,
      CodeBlock prism,
      TypeName domainElement,
      CodeBlock valuePrism,
      NullScan scan,
      TypeName keysNarrowed) {
    return switch (kind) {
      case ELEMENTS -> new PrismCall(prism, "parseAll", null);
      case ARRAY -> new PrismCall(prism, "parseAll", arrayConstructor(domainElement));
      case MAP -> new PrismCall(prism, "parseValues", null, scan, domainElement, keysNarrowed);
      case MAP_KEYS ->
          scan == null
              ? new PrismCall(prism, "parseKeys", null)
              : new PrismCall(prism, "parseEntries", scannedValues(scan, domainElement));
      case MAP_ENTRIES -> new PrismCall(prism, "parseEntries", valuePrism);
      default -> new PrismCall(prism, "parse", null);
    };
  }

  private static PrismCall parseCall(Correspondence c) {
    return parseCall(
        c.kind(), c.prism(), c.domainElement(), c.valuePrism(), c.scan(), c.keysNarrowed());
  }

  /**
   * A {@code MAP_KEYS} map's copied values as the value parse {@code parseEntries} takes, when they
   * hold containers: the keys convert as {@code parseKeys} would, and each value passes its {@link
   * NullScan} unchanged, its failures located under the source key. A value type carrying a
   * wildcard argument is named, as the bridge names its element: {@code parseEntries} infers its
   * value type from the scan, and a captured argument is not the type the component declares.
   */
  private static CodeBlock scannedValues(NullScan scan, TypeName valueType) {
    return valueType == null
        ? CodeBlock.of("$T.of($L)", VALIDATED_PARSE_TYPE, scan.asLambda(SCAN_SCOPE))
        : CodeBlock.of(
            "$T.<$T, $T>of($L)",
            VALIDATED_PARSE_TYPE,
            valueType,
            valueType,
            scan.asLambda(SCAN_SCOPE));
  }

  /**
   * The domain-side read {@code build} takes a correspondence's value from: the component itself,
   * or, for a member of a flattened group, the component of the group's record.
   */
  private static CodeBlock domainRead(Correspondence c) {
    return c.group() == null
        ? CodeBlock.of("domain.$L()", c.name())
        : CodeBlock.of("domain.$L().$L()", c.group().name(), c.name());
  }

  /**
   * The bridged build value: the domain {@code Optional}, carried as-is when its present value
   * copies, or mapped through the call its unbridged pair's build makes, then unwrapped to the
   * {@code null} that encodes absence. A property that tracks its presence is written only when the
   * {@code Optional} holds a value ({@link #presentWhen}), so it takes that value instead, through
   * the same call, and no {@code null} reaches its setter, a primitive one included.
   *
   * <p>The {@code null} is written on a bean wire too, never skipped. A bean may initialise the
   * field behind a property ({@code status = "ACTIVE"}), and a skipped write would leave that
   * default in place for {@code parse} to read back as present, breaking the round trip with
   * nothing to say so. Writing it makes {@code build} independent of how the bean was constructed.
   * Only a property that tracks its presence, a protobuf-java message's field with a {@code
   * hasX()}, is left unwritten instead ({@link #wireBuildBody}): its builder starts it unset, which
   * {@code parse} reads back as empty.
   */
  private static CodeBlock bridgeBuildValue(
      Types types,
      Elements elements,
      WireShape.WireComponent wc,
      Correspondence c,
      String targetPackage) {
    if (wc.presence().isPresent()) {
      CodeBlock value = CodeBlock.of("$L.orElseThrow()", domainRead(c));
      return c.present().prism() == null
          ? value
          : buildCall(types, elements, c.present(), wc, targetPackage).on(value);
    }
    CodeBlock present =
        c.present().prism() == null
            ? domainRead(c)
            : CodeBlock.of(
                "$L.map($L)",
                domainRead(c),
                buildCall(types, elements, c.present(), wc, targetPackage).asFunction());
    return CodeBlock.of("$L.orElse(null)", present);
  }

  /**
   * The total {@code build} body on either wire shape: the record constructor or the bean strategy.
   * A bridged value is {@code null} when the domain's {@code Optional} is empty, and a oneof's arm
   * has no value when the component holds another variant; each says when it is there ({@link
   * #presentWhen}), so a property that tracks its presence is written only then ({@link
   * WireShape.WireValue}).
   */
  private static CodeBlock wireBuildBody(
      Types types,
      Elements elements,
      WireShape wire,
      TypeName wireName,
      TypeElement domain,
      List<Correspondence> comps,
      String targetPackage) {
    return wire.buildStatements(
        wireName,
        wc -> {
          Correspondence c = correspondenceFor(wc, comps);
          return new WireShape.WireValue(
              buildValue(types, elements, wire, domain, wc, comps, targetPackage),
              presentWhen(c, wc));
        });
  }

  /**
   * When the value {@code build} writes through {@code c} into {@code wc} is there to write: a
   * bridged {@code Optional} when it holds a value, on a property that tracks its presence, which a
   * {@code null} would not leave unset; and a oneof's arm when the component holds its variant,
   * which the condition binds as {@code hkj$v} for the write. A plain sealed component is checked
   * for a {@code null} by its first arm, as a protobuf setter checks any other value. Empty for a
   * value that is always written.
   */
  private static Optional<CodeBlock> presentWhen(Correspondence c, WireShape.WireComponent wc) {
    return switch (c.kind()) {
      case OPTIONAL_BRIDGE -> wc.presence().map(_ -> CodeBlock.of("$L.isPresent()", domainRead(c)));
      case ONEOF ->
          Optional.of(
              CodeBlock.of(
                  "$L instanceof $T hkj$$v",
                  c.oneof().optional()
                      ? CodeBlock.of("$L.orElse(null)", domainRead(c))
                      : leads(c)
                          ? CodeBlock.of(
                              "$T.requireNonNull($L, $S)",
                              ClassName.get(Objects.class),
                              domainRead(c),
                              c.name())
                          : domainRead(c),
                  ClassName.get(c.arm().variant())));
      case IDENTITY, LEAF, ELEMENTS, ARRAY, OPTIONAL, MAP, MAP_KEYS, MAP_ENTRIES, DERIVED ->
          Optional.empty();
    };
  }

  /** The correspondence that fills the wire component {@code wc}. */
  private static Correspondence correspondenceFor(
      WireShape.WireComponent wc, List<Correspondence> comps) {
    // Classification claims every wire component exactly once before emission, so the lookup
    // cannot miss; there is deliberately no fallback to cover.
    return comps.stream().filter(x -> x.wireName().equals(wc.name())).findFirst().orElseThrow();
  }

  /**
   * The read expression for the wire component named {@code wireName}, from the {@code wire} var.
   */
  private static CodeBlock wireRead(
      Types types, Elements elements, WireShape wire, String wireName) {
    return wire.componentNamed(wireName).orElseThrow().readFrom(types, elements, "wire");
  }

  /**
   * One leg of the parse ladder: the name its value takes as a lambda parameter of the ladder's
   * terminal, which is the domain component's own, its {@code .field(...)} code, the lambda
   * parameters that code declares itself (a flattened group's own terminal), which a chunked
   * ladder's locals must stay clear of, and the component's type as the terminal may declare it
   * ({@link #legType}).
   */
  private record Leg(
      String name, CodeBlock code, List<String> declares, GuardedConstruction.LegType type) {

    Leg {
      declares = List.copyOf(declares);
    }
  }

  /**
   * The parse ladder's legs, one per domain component. A flattened component's members (contiguous
   * in classification order) fold into one leg carrying their own {@code fields()} ladder, which
   * assembles the group's record and locates every failure under the component's name ({@code
   * address.street}): the located-null doctrine, the leaf vocabulary and the constructor guard
   * apply inside the group exactly as at the top level. A derived field contributes no leg.
   */
  private List<Leg> parseLegs(
      WireShape wire,
      TypeElement domain,
      List<Correspondence> comps,
      LegLocals locals,
      String targetPackage) {
    List<Leg> legs = new ArrayList<>();
    for (List<Correspondence> run : runs(comps)) {
      Correspondence first = run.getFirst();
      if (first.group() == null) {
        // An unset bean property and a Jackson-bound missing record component both read null, so
        // every reference read is guarded before it reaches a leaf (whose parse rejects null) or
        // the identity copy; the guard locates the null under the field label.
        CodeBlock leg =
            parseLeg(
                wire,
                domain,
                first,
                wireRead(
                    processingEnv.getTypeUtils(),
                    processingEnv.getElementUtils(),
                    wire,
                    first.wireName()),
                guardedRead(first, wire),
                locals,
                targetPackage);
        if (!leg.isEmpty()) {
          legs.add(
              new Leg(
                  first.name(),
                  leg,
                  List.of(),
                  legType(processingEnv.getTypeUtils(), wire, domain, first)));
        }
        continue;
      }
      List<String> members = run.stream().map(Correspondence::name).toList();
      List<String> params = GuardedConstruction.parameterNames(members, Set.of("wire"));
      CodeBlock inner =
          GuardedConstruction.assembly(
              run.stream()
                  .map(
                      member ->
                          parseLeg(
                              wire,
                              domain,
                              member,
                              wireRead(
                                  processingEnv.getTypeUtils(),
                                  processingEnv.getElementUtils(),
                                  wire,
                                  member.wireName()),
                              guardedRead(member, wire),
                              locals,
                              targetPackage))
                  .toList(),
              params,
              GuardedConstruction.parameterTypes(
                  processingEnv.getTypeUtils(),
                  processingEnv.getElementUtils(),
                  run.stream()
                      .map(member -> legType(processingEnv.getTypeUtils(), wire, domain, member))
                      .toList(),
                  targetPackage),
              first.group().record(),
              first.group().type());
      // The group's guarded call is an argument of the outer ladder's field, which offers it no
      // target type, so the explicit type argument is what types the group's constructor thunk.
      legs.add(
          new Leg(
              first.group().name(),
              CodeBlock.of(
                  "\n.<$T>field($S, $L)",
                  first.group().type(),
                  first.group().name(),
                  GuardedConstruction.call(inner, first.group().type())),
              params,
              // The group's own call builds its record exactly, its members typed in its ladder.
              new GuardedConstruction.LegType(
                  GuardedConstruction.takenAs(
                      processingEnv.getTypeUtils(), domain, first.group().name()),
                  true)));
    }
    return legs;
  }

  /**
   * The constructor arguments of {@code asIso()}'s reverse direction, in domain component order,
   * each read straight from the wire: a lossless mapping copies every component by identity, and a
   * flattened group's members reassemble its record in place.
   *
   * <p>Each read already has its component's own type, since a pair whose sides differ in boxing is
   * refused ({@link #primitiveFix}), so the canonical constructor is the most specific one
   * applicable with nothing to unbox, unlike the assemblies that carry their values through a
   * {@code Validated} ladder.
   */
  private static CodeBlock reverseArgs(
      Types types,
      Elements elements,
      WireShape wire,
      List<Correspondence> comps,
      String targetPackage) {
    return runs(comps).stream()
        .map(
            run ->
                run.getFirst().group() == null
                    ? copiedRead(types, elements, wire, run.getFirst(), targetPackage)
                    : CodeBlock.of(
                        "new $T($L)",
                        run.getFirst().group().type(),
                        run.stream()
                            .map(member -> copiedRead(types, elements, wire, member, targetPackage))
                            .collect(CodeBlock.joining(", "))))
        .collect(CodeBlock.joining(", "));
  }

  /**
   * A correspondence's wire read as a total optic hands it to the domain, through its copy: the
   * optic's {@code set} or {@code reverseGet} shares no container with the wire, as {@code parse}
   * does not.
   */
  private static CodeBlock copiedRead(
      Types types, Elements elements, WireShape wire, Correspondence c, String targetPackage) {
    return ContainerCopy.through(
        types,
        elements,
        c.valueCopy(),
        wireType(wire, c),
        targetPackage,
        wireRead(types, elements, wire, c.wireName()),
        SCAN_SCOPE);
  }

  /**
   * The one place a group's contiguity is relied on: consecutive members of the same group fold
   * into one run, in the group record's component order (which {@link #classify} produces and the
   * group's ladder and constructor need); every other correspondence is a run of its own.
   */
  private static List<List<Correspondence>> runs(List<Correspondence> comps) {
    List<List<Correspondence>> runs = new ArrayList<>();
    for (Correspondence c : comps) {
      if (!runs.isEmpty()
          && c.group() != null
          && c.group().equals(runs.getLast().getFirst().group())) {
        runs.getLast().add(c);
      } else {
        runs.add(new ArrayList<>(List.of(c)));
      }
    }
    return runs;
  }

  /**
   * Whether a component's parse read must be null-guarded: every reference read, on both wire
   * shapes. An unset bean property is null, and Jackson binds a missing JSON property on a record
   * component to null just the same — "a record can never read null" is false at every JSON
   * boundary, so the guard policy is shape-independent. Only a primitive identity read (which
   * cannot be null) goes unguarded, unless its property tracks its presence, whose read is {@code
   * null} when it is unset ({@link WireShape.WireComponent#readFrom}).
   */
  private static boolean guardedRead(Correspondence c, WireShape wire) {
    // Derived fields are not read; an Optional bridge maps null to Optional.empty, and a oneof's
    // arms read only the member its case names, which is set, so none of them is guarded.
    if (c.kind() == Kind.DERIVED || c.kind() == Kind.OPTIONAL_BRIDGE || c.kind() == Kind.ONEOF) {
      return false;
    }
    if (c.kind() == Kind.IDENTITY) {
      return wire.componentNamed(c.wireName()).orElseThrow().readsNull();
    }
    return true;
  }

  /**
   * Whether a leg's guard is the {@code hkj$ifPresent} wrapper. Identity containers guard through
   * their own scanning helpers instead, so they need those emitted, not this one.
   */
  private static boolean usesIfPresent(Correspondence c, WireShape wire) {
    return guardedRead(c, wire) && (c.kind() != Kind.IDENTITY || c.scan() == null);
  }

  /**
   * Whether a leg parses a map whose keys pass through as they are and hold containers, so it scans
   * them around the bulk form ({@link NullScan#aroundParse}): its own value, or a bridge's present
   * one.
   */
  private static boolean scansLiftedKeys(Correspondence c) {
    Correspondence parsed = c.kind() == Kind.OPTIONAL_BRIDGE ? c.present() : c;
    return parsed.kind() == Kind.MAP && parsed.scan() != null;
  }

  /**
   * Whether a leg parses an absent value as an empty {@code Optional} through the {@code
   * hkj$parsePresent} guard: a lifted {@code Optional}, and a bridge whose present value parses.
   */
  private static boolean usesParsePresent(Correspondence c) {
    return c.kind() == Kind.OPTIONAL || (c.kind() == Kind.OPTIONAL_BRIDGE && presentParses(c));
  }

  /**
   * Whether every correspondence reads totally, so the mapping can be an optic: {@code asIso()} on
   * a full mapping, {@code asLens()} on a projection. A fallible correspondence, or a read that can
   * fail ({@link #lossyRead}), makes a read partial: the full tier then withholds {@code asIso()},
   * and a projection maps as the validated {@code patch}. An all-primitive bean can never read
   * null, so it keeps both optics.
   */
  private static boolean totalReads(List<Correspondence> comps, WireShape wire) {
    return comps.stream().noneMatch(c -> c.fallible() || lossyRead(c, wire));
  }

  /**
   * Whether a read that is not fallible can still fail, so {@link #totalReads} counts it partial.
   * On a bean wire every guarded read can: a bean's reference property is legitimately unset in
   * normal use. A record wire's guard exists for hostile input, such as a JSON binding that leaves
   * a component null, so its read can fail only where the wire's declaration says the null is a
   * value it holds and the domain's says it is not ({@link #readsNullableIntoNonNull}). Elsewhere a
   * lossless record mapping keeps {@code asIso()}, and the parse-iso coherence law is scoped to
   * wires whose reference components are non-null.
   */
  private static boolean lossyRead(Correspondence c, WireShape wire) {
    return wire instanceof WireShape.BeanShape ? guardedRead(c, wire) : c.nullableIntoNonNull();
  }

  /**
   * Whether a record wire's identity copy may hand the domain a {@code null} the domain's
   * declaration rules out, which {@code parse} refuses with a located error, so no total optic can
   * hand it over. The wire's component may be declared nullable, at the component or at the
   * accessor the optic calls ({@link NullnessReading#copiesNullable}), where the domain's is
   * declared non-null, read as the check on {@code build} reads its write site ({@link
   * NullnessReading#nonNullComponent}). That reads the component as well as the accessor {@link
   * #nullableSource} reads the domain's at for {@code build}: a check that withholds an optic gives
   * a declared {@code null} the benefit of the doubt. Or an element, at a level the copy's null
   * scan reaches ({@link NullScan}), may be declared nullable, in the component's type or in the
   * accessor's, where the domain's element at that level rules a null out, and so may a map's key
   * at its level, or an element inside a key that is itself a container, which {@code parse}
   * reports too ({@link NullnessReading#copiedInto}).
   *
   * <p>Each type is read as the record declares it and as it is instantiated ({@link Written}):
   * {@code wireType} and {@code domainType} are the instantiated components, {@code scan} is the
   * copy's scan over {@code domainType}, and {@code arguments} is where the domain's type arguments
   * are written. The check on {@code build} reads its two sides the same way, roles swapped ({@link
   * #reportedNullIntoBuild}).
   */
  private boolean readsNullableIntoNonNull(
      TypeElement spec,
      Element arguments,
      TypeElement domain,
      WireShape.RecordShape wire,
      String name,
      String wireName,
      TypeMirror wireType,
      TypeMirror domainType,
      NullScan scan) {
    // A primitive read is never null, whatever its declaration says.
    if (domainType.getKind().isPrimitive()) {
      return false;
    }
    Types types = processingEnv.getTypeUtils();
    Elements elements = processingEnv.getElementUtils();
    RecordComponentElement from = componentNamed(wire.element(), wireName);
    RecordComponentElement to = componentNamed(domain, name);
    // The component says what the wire holds, and the accessor the optic calls what it answers,
    // so a null either declares counts. They differ only by their type-use annotations.
    Written wireSide =
        new Written(from.asType(), wireType, List.of(from), writtenScopes(spec, spec));
    Written readSide =
        new Written(
            from.getAccessor().getReturnType(), wireType, List.of(from), writtenScopes(spec, spec));
    Written domainSide =
        new Written(to.asType(), domainType, List.of(to), writtenScopes(spec, arguments));
    // The domain's component is read where its canonical constructor takes it, unless its
    // declaration leaves the nullness to its type argument.
    boolean domainNonNull =
        NullnessReading.nonNullComponent(types, domain, to) != null
            || NullnessReading.deferredNonNull(types, domain, to, domainSide).isPresent();
    if ((NullnessReading.copiesNullable(from) || wireSide.nullable() || readSide.nullable())
        && domainNonNull) {
      return true;
    }
    // A null the component or the canonical constructor's parameter rules out is one parse
    // refuses, or one a total optic would hand the constructor.
    Optional<Written> parameterSide =
        NullnessReading.canonicalParameter(types, domain, to)
            .map(
                parameter ->
                    new Written(
                        parameter.asType(),
                        domainType,
                        List.of(parameter),
                        writtenScopes(spec, arguments)));
    return NullnessReading.ruledOutIn(wireSide, domainSide, parameterSide, scan, types, elements)
        || NullnessReading.ruledOutIn(readSide, domainSide, parameterSide, scan, types, elements);
  }

  /**
   * The {@code hkj$ifPresent} guard emitted into impls with guarded reads (both wire shapes): a
   * null read becomes a located {@code FieldError} (the {@code fields()} ladder attaches the
   * component label), so a null never reaches a leaf's {@code parse}, which rejects it. The name
   * lives in the {@code $} namespace, which JLS 3.8 reserves for mechanically generated code, so no
   * ordinary spec method can collide with the declaration or capture its call sites through
   * overload resolution — which is why the collision sweep needs no reservation for it. Shared with
   * {@link MergeProcessor}, whose fallible merge legs carry the same guard, like {@link
   * #scanRegistry}. It takes the read declared {@code @Nullable}, where the marks are written,
   * since a null is what it guards against, and hands {@code parse} only a present value, which the
   * function takes declared {@code @NonNull}: a checker then reads it as present even where it
   * infers the read's own type as nullable, as from a {@code JsonNullable<@Nullable Map<...>>}.
   */
  static MethodSpec ifPresentHelper(NullnessMarks marks) {
    TypeVariableName s = TypeVariableName.get("S");
    TypeVariableName a = TypeVariableName.get("A");
    TypeName validatedOfA =
        ParameterizedTypeName.get(VALIDATED, ParameterizedTypeName.get(NEL, FIELD_ERROR), a);
    TypeName parseFn =
        ParameterizedTypeName.get(
            ClassName.get("java.util.function", "Function"),
            WildcardTypeName.supertypeOf(marks.nonNull(s)),
            validatedOfA);
    return MethodSpec.methodBuilder("hkj$ifPresent")
        .addModifiers(Modifier.PRIVATE, Modifier.STATIC)
        .addTypeVariable(s)
        .addTypeVariable(a)
        .returns(validatedOfA)
        .addParameter(marks.nullable(s), "value")
        .addParameter(parseFn, "parse")
        .addJavadoc(
            "Guards a nullable read: a null becomes a located {@code FieldError}, otherwise the"
                + " value is parsed.\n")
        .addStatement(
            "return value == null ? $T.invalidNel($T.of($S)) : parse.apply(value)",
            VALIDATED,
            FIELD_ERROR,
            "must not be null")
        .build();
  }

  /**
   * The {@code hkj$parsePresent} guard the {@code Optional} legs take ({@link #usesParsePresent}):
   * a null read is valid emptiness, and a present one goes to {@code parse}, which wraps what it
   * parses in the {@code Optional} itself, so a leg that names the {@code Optional}'s argument
   * names it there. Unlike a chain over {@code Optional}, whose {@code orElseGet} a nullness
   * checker given the JDK's JSpecify models reads as nullable, it says what it does with a {@code
   * null}: it takes the read declared {@code @Nullable}, where the marks are written, and hands
   * {@code parse} a present value declared {@code @NonNull}, as {@link #ifPresentHelper} does.
   */
  private static MethodSpec parsePresentHelper(NullnessMarks marks) {
    TypeVariableName s = TypeVariableName.get("S");
    TypeVariableName a = TypeVariableName.get("A");
    ClassName optional = ClassName.get("java.util", "Optional");
    TypeName validatedOfOptional =
        ParameterizedTypeName.get(
            VALIDATED,
            ParameterizedTypeName.get(NEL, FIELD_ERROR),
            ParameterizedTypeName.get(optional, a));
    TypeName parseFn =
        ParameterizedTypeName.get(
            ClassName.get("java.util.function", "Function"),
            WildcardTypeName.supertypeOf(marks.nonNull(s)),
            validatedOfOptional);
    return MethodSpec.methodBuilder("hkj$parsePresent")
        .addModifiers(Modifier.PRIVATE, Modifier.STATIC)
        .addTypeVariable(s)
        .addTypeVariable(a)
        .returns(validatedOfOptional)
        .addParameter(marks.nullable(s), "value")
        .addParameter(parseFn, "parse")
        .addJavadoc(
            "Parses a nullable read to an {@code Optional}: a null is valid emptiness, otherwise"
                + " the value is parsed.\n")
        .addStatement(
            "return value == null ? $T.validNel($T.empty()) : parse.apply(value)",
            VALIDATED,
            optional)
        .build();
  }

  private void writeImpl(
      TypeElement spec,
      TypeElement domain,
      DeclaredType domainDeclared,
      WireShape wire,
      TypeMirror wireUsed,
      List<Correspondence> comps) {
    ClassName specName = ClassName.get(spec);
    ClassName implName = implClassName(spec);
    TypeName domainName =
        ProcessorUtils.typeNameOf(
            processingEnv.getTypeUtils(),
            processingEnv.getElementUtils(),
            domainDeclared,
            implPackage(spec));
    TypeName wireName =
        ProcessorUtils.typeNameOf(
            processingEnv.getTypeUtils(),
            processingEnv.getElementUtils(),
            wireUsed,
            implPackage(spec));
    // Derived fields are non-identity, so they exclude the Iso tier too: wire -> domain -> wire
    // recomputes the derived component, an identity only for wire values already consistent.
    boolean lossless = totalReads(comps, wire);

    List<EmittedMember> emitted = new ArrayList<>();
    emitted.add(EmittedMember.of("build", domainDeclared));
    emitted.add(EmittedMember.of("parse", wireUsed));
    emitted.add(EmittedMember.of("asValidatedPrism"));
    if (lossless) {
      emitted.add(EmittedMember.of("asIso"));
    }
    if (!checkNoEmittedCollisions(spec, "a full mapping", reserveFactoryIfGeneric(spec, emitted))) {
      return;
    }

    CodeBlock buildBody =
        wireBuildBody(
            processingEnv.getTypeUtils(),
            processingEnv.getElementUtils(),
            wire,
            wireName,
            (TypeElement) domainDeclared.asElement(),
            comps,
            implPackage(spec));

    CodeBlock reverseArgs =
        reverseArgs(
            processingEnv.getTypeUtils(),
            processingEnv.getElementUtils(),
            wire,
            comps,
            implPackage(spec));
    List<AnnotationSpec> suppression = pairSuppression(domainDeclared, wire, comps);

    TypeSpec.Builder implBuilder =
        implSkeleton(
                spec,
                implName,
                specName,
                "Generated bidirectional mapping for {@link $T}: total {@code build} and"
                    + " accumulating, located {@code parse}.\n",
                leafFields(spec),
                pairUses(domainDeclared, wireUsed, wire, comps))
            .addMethod(buildMethod(domainName, wireName, suppression, buildBody))
            .addMethod(
                parseMethod(
                    domainName,
                    wireName,
                    suppression,
                    parseBody(wire, comps, domain, domainName, implPackage(spec))))
            .addField(asValidatedPrismField(wireName, domainName))
            .addMethod(asValidatedPrismMethod(wireName, domainName));

    addMarkerStubs(implBuilder, spec);
    leafCache.addOverrides(processingEnv, implBuilder, spec, specName, specMembers(spec));
    addReadHelpers(implBuilder, comps, wire, marks(spec));

    if (lossless) {
      ClassName iso = ClassName.get("org.higherkindedj.optics", "Iso");
      implBuilder.addMethod(
          MethodSpec.methodBuilder("asIso")
              // Its reverse direction reads through the copies, whose lambdas infer element types.
              .addAnnotations(suppression)
              .addModifiers(Modifier.PUBLIC)
              .returns(ParameterizedTypeName.get(iso, domainName, wireName))
              .addJavadoc(
                  "The lossless mapping as an {@link $T}; emitted only when no fallible leaf and"
                      + " no derived field exists, so the round trip is total (truthful types).\n",
                  iso)
              .addStatement(
                  "return $T.of(this::build, wire -> new $T($L))", iso, domainName, reverseArgs)
              .build());
    }
    writeFile(spec, specName.packageName(), implBuilder.build());
  }

  /**
   * Emits the two-halves tier: the full tier's {@code parse}, reading every domain component, and
   * its {@code build}, of a mapping whose {@code parse} cannot read a built wire back whole. Its
   * wire has a read-only property, which {@code parse} reads and {@code build} writes around, or it
   * nests a spec with two halves, each direction through that spec's half ({@code halves}, in
   * classification order). The two are no prism, and there is no {@code asValidatedPrism()} or
   * {@code asIso()}: each direction is exposed as its own half, for a mapping that uses that
   * direction alone, or both each on its own, to nest.
   */
  private void writeHalvesImpl(
      TypeElement spec,
      TypeElement domain,
      DeclaredType domainDeclared,
      WireShape wire,
      TypeMirror wireUsed,
      List<Correspondence> comps,
      List<Nest> halves) {
    ClassName specName = ClassName.get(spec);
    TypeName domainName =
        ProcessorUtils.typeNameOf(
            processingEnv.getTypeUtils(),
            processingEnv.getElementUtils(),
            domainDeclared,
            implPackage(spec));
    TypeName wireName =
        ProcessorUtils.typeNameOf(
            processingEnv.getTypeUtils(),
            processingEnv.getElementUtils(),
            wireUsed,
            implPackage(spec));
    if (!checkNoEmittedCollisions(
        spec,
        halves.isEmpty() ? "a mapping with a read-only property" : "a mapping with two halves",
        List.of(
            EmittedMember.of("build", domainDeclared),
            EmittedMember.of("parse", wireUsed),
            EmittedMember.of("asValidatedParse"),
            EmittedMember.of("asValidatedBuild")))) {
      return;
    }
    List<AnnotationSpec> suppression = pairSuppression(domainDeclared, wire, comps);
    // In the domain's order, into a javadoc format string, where a '$' in a name is doubled.
    List<String> readOnly =
        comps.stream()
            .map(Correspondence::wireName)
            .filter(wire::readOnly)
            .map(name -> "{@code " + name.replace("$", "$$") + "}")
            .toList();
    TypeSpec.Builder implBuilder =
        implSkeleton(
                spec,
                implClassName(spec),
                specName,
                "Generated mapping for {@link $T}"
                    + halvesJavadoc(readOnly, halves)
                    + ". {@code parse} cannot read a built wire back whole, so each is exposed as"
                    + " its own half (truthful types).\n",
                leafFields(spec),
                pairUses(domainDeclared, wireUsed, wire, comps))
            .addMethod(
                buildMethod(
                    domainName,
                    wireName,
                    suppression,
                    wireBuildBody(
                        processingEnv.getTypeUtils(),
                        processingEnv.getElementUtils(),
                        wire,
                        wireName,
                        (TypeElement) domainDeclared.asElement(),
                        comps,
                        implPackage(spec))))
            .addMethod(
                parseMethod(
                    domainName,
                    wireName,
                    suppression,
                    parseBody(wire, comps, domain, domainName, implPackage(spec))))
            .addField(asValidatedParseField(wireName, domainName, PARSE_ADAPTER_FIELD))
            .addMethod(
                asValidatedParseMethod(
                    wireName,
                    domainName,
                    PARSE_ADAPTER_FIELD,
                    "This mapping's {@code parse}",
                    "another mapping's {@code parse}"))
            .addField(asValidatedBuildField(wireName, domainName, BUILD_ADAPTER_FIELD))
            .addMethod(
                asValidatedBuildMethod(
                    wireName,
                    domainName,
                    BUILD_ADAPTER_FIELD,
                    "This mapping's {@code build}",
                    "another mapping's {@code build}"));
    addMarkerStubs(implBuilder, spec);
    leafCache.addOverrides(processingEnv, implBuilder, spec, specName, specMembers(spec));
    addReadHelpers(implBuilder, comps, wire, marks(spec));
    writeFile(spec, specName.packageName(), implBuilder.build());
  }

  /**
   * The middle of a two-halves Impl's javadoc, into a format string where a '$' in a name is
   * doubled: the read-only properties its wire reads ({@code readOnly}, javadoc-quoted), then the
   * specs with two halves it nests.
   */
  private static String halvesJavadoc(List<String> readOnly, List<Nest> halves) {
    List<String> parts = new ArrayList<>();
    if (!readOnly.isEmpty()) {
      String properties =
          readOnly.size() == 1
              ? "property " + readOnly.getFirst()
              : "properties " + String.join(", ", readOnly);
      String them = readOnly.size() == 1 ? "it" : "them";
      parts.add(
          " over a wire with the read-only "
              + properties
              + ": total {@code build}, which leaves "
              + them
              + " unwritten, and accumulating, located {@code parse}, which reads "
              + them);
    }
    if (!halves.isEmpty()) {
      List<String> specs =
          halves.stream()
              .map(
                  nest ->
                      "{@code "
                          + (nest.spec().local()
                                  ? nest.spec().spec().getSimpleName().toString()
                                  : nest.spec().spec().getQualifiedName().toString())
                              .replace("$", "$$")
                          + "}")
              .distinct()
              .toList();
      parts.add(
          (readOnly.isEmpty() ? ", which nests " : "; it nests ")
              + (specs.size() == 1 ? "a mapping" : "mappings")
              + " with two halves, "
              + String.join(", ", specs)
              + (readOnly.isEmpty()
                  ? ": total {@code build} and accumulating, located {@code parse}, each through"
                      + " the half it nests"
                  : ", each direction through the half it nests"));
    }
    return String.join("", parts);
  }

  /**
   * Emits the parse-only tier: a bean with getters and no way to be written. {@code parse} is the
   * full tier's, reading each domain component through its getter; there is no {@code build}, so no
   * {@code asValidatedPrism()} and no {@code asIso()}, and the mapping is exposed for nesting as
   * the {@code ValidatedParse} it is.
   */
  private void writeParseOnlyImpl(
      TypeElement spec,
      DeclaredType domainDeclared,
      WireShape wire,
      TypeMirror wireUsed,
      List<Correspondence> comps) {
    ClassName specName = ClassName.get(spec);
    TypeName domainName =
        ProcessorUtils.typeNameOf(
            processingEnv.getTypeUtils(),
            processingEnv.getElementUtils(),
            domainDeclared,
            implPackage(spec));
    TypeName wireName =
        ProcessorUtils.typeNameOf(
            processingEnv.getTypeUtils(),
            processingEnv.getElementUtils(),
            wireUsed,
            implPackage(spec));
    if (!checkNoEmittedCollisions(
        spec,
        "a parse-only mapping",
        List.of(EmittedMember.of("parse", wireUsed), EmittedMember.of("asValidatedParse")))) {
      return;
    }
    TypeSpec.Builder implBuilder =
        implSkeleton(
                spec,
                implClassName(spec),
                specName,
                "Generated parse-only mapping for {@link $T}: accumulating, located {@code parse}"
                    + " and no {@code build}, since the wire offers nothing to write it through"
                    + " (truthful types).\n",
                leafFields(spec),
                pairUses(domainDeclared, wireUsed, wire, comps))
            .addMethod(
                parseMethod(
                    domainName,
                    wireName,
                    pairSuppression(domainDeclared, wire, comps),
                    parseBody(
                        wire,
                        comps,
                        (TypeElement) domainDeclared.asElement(),
                        domainName,
                        implPackage(spec))))
            .addField(asValidatedParseField(wireName, domainName, ADAPTER_FIELD))
            .addMethod(
                asValidatedParseMethod(
                    wireName,
                    domainName,
                    ADAPTER_FIELD,
                    "This parse-only mapping",
                    "a mapping that only parses"));
    addMarkerStubs(implBuilder, spec);
    leafCache.addOverrides(processingEnv, implBuilder, spec, specName, specMembers(spec));
    addReadHelpers(implBuilder, comps, wire, marks(spec));
    writeFile(spec, specName.packageName(), implBuilder.build());
  }

  /**
   * Emits the build-only tier: a bean that can be written but declares no getter. {@code build} is
   * the full tier's, filling each property from its domain component or a derived field; there is
   * no {@code parse}, so no {@code asValidatedPrism()} and no optic, and the mapping is exposed for
   * nesting as the {@code ValidatedBuild} it is.
   */
  private void writeBuildOnlyImpl(
      TypeElement spec,
      DeclaredType domainDeclared,
      WireShape wire,
      TypeMirror wireUsed,
      List<Correspondence> comps) {
    ClassName specName = ClassName.get(spec);
    TypeName domainName =
        ProcessorUtils.typeNameOf(
            processingEnv.getTypeUtils(),
            processingEnv.getElementUtils(),
            domainDeclared,
            implPackage(spec));
    TypeName wireName =
        ProcessorUtils.typeNameOf(
            processingEnv.getTypeUtils(),
            processingEnv.getElementUtils(),
            wireUsed,
            implPackage(spec));
    if (!checkNoEmittedCollisions(
        spec,
        "a build-only mapping",
        List.of(EmittedMember.of("build", domainDeclared), EmittedMember.of("asValidatedBuild")))) {
      return;
    }
    TypeSpec.Builder implBuilder =
        implSkeleton(
                spec,
                implClassName(spec),
                specName,
                "Generated build-only mapping for {@link $T}: total {@code build} and no {@code"
                    + " parse}, since the wire offers nothing to read it back through (truthful"
                    + " types).\n",
                leafFields(spec),
                pairUses(domainDeclared, wireUsed, wire, comps))
            .addMethod(
                buildMethod(
                    domainName,
                    wireName,
                    pairSuppression(domainDeclared, wire, comps),
                    wireBuildBody(
                        processingEnv.getTypeUtils(),
                        processingEnv.getElementUtils(),
                        wire,
                        wireName,
                        (TypeElement) domainDeclared.asElement(),
                        comps,
                        implPackage(spec))))
            .addField(asValidatedBuildField(wireName, domainName, ADAPTER_FIELD))
            .addMethod(
                asValidatedBuildMethod(
                    wireName,
                    domainName,
                    ADAPTER_FIELD,
                    "This build-only mapping",
                    "a mapping that only builds"));
    addMarkerStubs(implBuilder, spec);
    leafCache.addOverrides(processingEnv, implBuilder, spec, specName, specMembers(spec));
    implBuilder.addMethods(copyHelpers(comps, marks(spec)));
    writeFile(spec, specName.packageName(), implBuilder.build());
  }

  /**
   * The accumulating {@code parse} body over the correspondences' legs: one {@code
   * Validated.fields()} ladder, or chunked ladders past the arity ceiling with identical error
   * semantics, or, for a domain with no components, no ladder at all. Each ends in the {@link
   * GuardedConstruction guarded} call of {@code domain}'s canonical constructor, so an invariant it
   * enforces refuses at the root instead of throwing. Shared by the full and parse-only tiers,
   * which parse alike.
   */
  private CodeBlock parseBody(
      WireShape wire,
      List<Correspondence> comps,
      TypeElement domain,
      TypeName domainName,
      String targetPackage) {
    Set<String> inScope = new HashSet<>(Set.of("wire"));
    comps.forEach(c -> inScope.add(c.name()));
    LegLocals locals = new LegLocals(inScope);
    List<Leg> legs = parseLegs(wire, domain, comps, locals, targetPackage);
    List<CodeBlock> code = legs.stream().map(Leg::code).toList();
    List<TypeName> types =
        GuardedConstruction.parameterTypes(
            processingEnv.getTypeUtils(),
            processingEnv.getElementUtils(),
            legs.stream().map(Leg::type).toList(),
            targetPackage);
    if (legs.size() <= ArityCeilings.ASSEMBLY) {
      return CodeBlock.builder()
          .add(locals.statements())
          .add(
              GuardedConstruction.returning(
                  GuardedConstruction.assembly(
                      code,
                      GuardedConstruction.parameterNames(
                          legs.stream().map(Leg::name).toList(), Set.of("wire")),
                      types,
                      domain,
                      domainName),
                  domainName))
          .build();
    }
    // Wider than one fields() ladder: chunked ladders, identical error semantics. A flattened
    // group's terminal declares its lambda parameters inside a chunk local's initialiser, where
    // that local and every earlier one are in scope (JLS 6.3), so the locals keep clear of them.
    Set<String> reserved = new LinkedHashSet<>(List.of("wire"));
    legs.forEach(leg -> reserved.addAll(leg.declares()));
    reserved.addAll(locals.names());
    return CodeBlock.builder()
        .add(locals.statements())
        .add(
            ChunkedAssembly.emit(
                code,
                VALIDATED,
                NEL,
                reserved,
                domainName,
                types,
                values ->
                    GuardedConstruction.thunk(
                        domainName, GuardedConstruction.canonicalArguments(domain, values))))
        .build();
  }

  /**
   * The {@code parse} method over a body from {@link #parseBody}, carrying the pair's {@link
   * #pairSuppression}.
   */
  private static MethodSpec parseMethod(
      TypeName domainName, TypeName wireName, List<AnnotationSpec> suppression, CodeBlock body) {
    return MethodSpec.methodBuilder("parse")
        .addAnnotations(suppression)
        .addModifiers(Modifier.PUBLIC)
        .returns(
            ParameterizedTypeName.get(
                VALIDATED, ParameterizedTypeName.get(NEL, FIELD_ERROR), domainName))
        .addParameter(wireName, "wire")
        .addStatement("$T.requireNonNull(wire, $S)", OBJECTS, "wire must not be null")
        .addCode(body)
        .build();
  }

  /**
   * Adds the guard and null-scan helpers the legs call, each only where some leg calls it, in the
   * one order every reading tier emits them, then the {@code hkj$construct} helper every reading
   * tier's constructor call goes through, then the copy helpers, which every tier ends on.
   */
  private void addReadHelpers(
      TypeSpec.Builder implBuilder,
      List<Correspondence> comps,
      WireShape wire,
      NullnessMarks marks) {
    if (comps.stream().anyMatch(c -> usesIfPresent(c, wire))) {
      implBuilder.addMethod(ifPresentHelper(marks));
    }
    if (comps.stream().anyMatch(MappingProcessor::usesParsePresent)) {
      implBuilder.addMethod(parsePresentHelper(marks));
    }
    implBuilder.addMethods(
        NullScan.helpers(
            comps.stream().map(Correspondence::valueScan).filter(Objects::nonNull), marks));
    if (comps.stream().anyMatch(MappingProcessor::scansLiftedKeys)) {
      implBuilder.addMethod(NullScan.keysScannedHelper(marks));
    }
    implBuilder.addMethod(GuardedConstruction.helper());
    implBuilder.addMethods(oneofParsers(comps, wire));
    implBuilder.addMethods(copyHelpers(comps, marks));
  }

  /** The parser of each component mapping a protobuf-java oneof, once each. */
  private static List<MethodSpec> oneofParsers(List<Correspondence> comps, WireShape wire) {
    return comps.stream()
        .filter(c -> c.kind() == Kind.ONEOF)
        .map(Correspondence::oneof)
        .distinct()
        .map(oneof -> oneofParser(oneof, wire))
        .toList();
  }

  /**
   * The parser of a component mapping a oneof: a switch on the oneof's case getter, each member's
   * arm building its variant from the member's value, through the pair's spec or the variant's
   * canonical constructor, whose refusal is located under the component as any record's is. Every
   * other case, the one naming no member among them, is an empty {@code Optional}, or a missing
   * component.
   */
  private static MethodSpec oneofParser(SealedOneof oneof, WireShape wire) {
    TypeName component = TypeName.get(oneof.type());
    ClassName optional = ClassName.get("java.util", "Optional");
    CodeBlock wrap =
        oneof.optional()
            ? CodeBlock.of("v -> $T.<$T>of(v)", optional, TypeName.get(oneof.sealed()))
            : CodeBlock.of("v -> v");
    CodeBlock.Builder body =
        CodeBlock.builder().add("return switch (wire.$L()) {\n$>", oneof.caseGetter());
    for (OneofArm arm : oneof.arms()) {
      ClassName variant = ClassName.get(arm.variant());
      CodeBlock read = CodeBlock.of("wire.$L()", arm.getter());
      CodeBlock parsed =
          arm.prism() == null
              ? CodeBlock.of(
                  "hkj$$construct($T.validNel(($T<$T>) () -> new $T($L)), $S)",
                  VALIDATED,
                  ClassName.get("java.util.function", "Supplier"),
                  variant,
                  variant,
                  read,
                  "not a valid " + variant.simpleName())
              : parseCall(Kind.LEAF, arm.prism(), null, null, null, null).on(read);
      body.add("case $L -> $L.<$T>map($L);\n", arm.constant(), parsed, component, wrap);
    }
    body.add(
        "default -> $L;\n",
        oneof.optional()
            ? CodeBlock.of("$T.validNel($T.empty())", VALIDATED, optional)
            : CodeBlock.of("$T.invalidNel($T.of($S))", VALIDATED, FIELD_ERROR, "must not be null"));
    body.add("$<};\n");
    return MethodSpec.methodBuilder(oneof.parser())
        .addModifiers(Modifier.PRIVATE, Modifier.STATIC)
        .returns(
            ParameterizedTypeName.get(
                VALIDATED, ParameterizedTypeName.get(NEL, FIELD_ERROR), component))
        .addParameter(ClassName.get(wire.element()), "wire")
        .addJavadoc(
            "Parses the oneof '$L' into the component of that name: the variant its set member"
                + " holds.\n",
            oneof.name())
        .addCode(body.build())
        .build();
  }

  /** The copy helpers the legs read or write their values through, each once, in one order. */
  private static List<MethodSpec> copyHelpers(List<Correspondence> comps, NullnessMarks marks) {
    return ContainerCopy.helpers(
        comps.stream().map(Correspondence::valueCopy).filter(Objects::nonNull), marks);
  }

  /**
   * The nullness annotations the helpers generated for {@code spec} are written with: JSpecify's,
   * where the spec's module can read them.
   */
  private NullnessMarks marks(TypeElement spec) {
    return NullnessMarks.of(processingEnv.getElementUtils(), spec);
  }

  /**
   * The element-of-Optional parser lambda, shared by the dense {@code OPTIONAL} leg and the sparse
   * {@code OPTIONAL} edit so the two tiers cannot drift: a present element parses through its leaf
   * or nested spec, an empty Optional is valid emptiness, through the {@code hkj$parsePresent}
   * guard.
   */
  private static CodeBlock elementOfOptionalParser(CodeBlock prism) {
    return CodeBlock.of(
        "o -> hkj$$parsePresent(o.orElse(null), v -> $L.map($T::of))",
        parseCall(Kind.LEAF, prism, null, null, null, null).on(CodeBlock.of("v")),
        ClassName.get("java.util", "Optional"));
  }

  /**
   * One {@code Validated.fields()} leg for a correspondence — shared by the full tier's {@code
   * parse} and the projection tier's {@code patch}: the component's {@link #legValue} under its
   * name, or nothing for a correspondence that reads no value of its own. A copy of the wire's
   * container is bound to a local among {@code locals}, ahead of the ladder, and the leg reads it.
   */
  private CodeBlock parseLeg(
      WireShape wire,
      TypeElement domain,
      Correspondence c,
      CodeBlock wireRead,
      boolean guard,
      LegLocals locals,
      String targetPackage) {
    CodeBlock read =
        c.valueCopy() == null
            ? wireRead
            : locals.bind(
                c.name(),
                widenedCopy(
                    processingEnv.getTypeUtils(),
                    processingEnv.getElementUtils(),
                    wire,
                    domain,
                    c,
                    wireRead,
                    targetPackage));
    CodeBlock value = copiedLegValue(c, read, guard);
    return value.isEmpty() ? value : CodeBlock.of("\n.field($S, $L)", c.name(), value);
  }

  /**
   * The copy {@code c}'s leg reads, typed as the domain's canonical constructor takes it where that
   * declares a type argument more nullable than the wire's ({@link NullableArgumentCast}), so the
   * ladder hands it on as the type its terminal's parameter declares.
   */
  private static CodeBlock widenedCopy(
      Types types,
      Elements elements,
      WireShape wire,
      TypeElement domain,
      Correspondence c,
      CodeBlock wireRead,
      String targetPackage) {
    CodeBlock copied =
        ContainerCopy.through(
            types, elements, c.valueCopy(), wireType(wire, c), targetPackage, wireRead, SCAN_SCOPE);
    TypeMirror to = held(c, takenType(types, c, domain));
    return to == null
        ? copied
        : NullableArgumentCast.on(
            types, elements, c.valueCopy(), wireType(wire, c), to, targetPackage, copied);
  }

  /**
   * The type a terminal's parameter would declare {@code c}'s component with, and whether its leg's
   * value holds it truthfully: a copy unless it can be typed as the component neither as it stands
   * nor by a cast, and a converted value only where the type carries no nullable type argument, or,
   * for a map whose keys pass through, also where the values carry no nullable type argument and
   * the keys declare the wire's nullness, or are cast to the domain's once scanned ({@link
   * #keysNarrowed}).
   */
  private static GuardedConstruction.LegType legType(
      Types types, WireShape wire, TypeElement domain, Correspondence c) {
    TypeMirror type = takenType(types, c, domain);
    TypeMirror copied = held(c, type);
    if (copied != null) {
      return GuardedConstruction.LegType.copied(type, c.valueCopy(), wireType(wire, c), copied);
    }
    DeclaredType[] keyed = passedThroughMaps(c, type, wireType(wire, c));
    return keyed == null
        ? GuardedConstruction.LegType.converted(type)
        : GuardedConstruction.LegType.keysPassedThrough(
            type,
            keyed[0],
            keyed[1],
            (c.kind() == Kind.OPTIONAL_BRIDGE ? c.present() : c).keysNarrowed() != null);
  }

  /**
   * The (wire, domain) maps of a leg whose keys pass through as they are while a leaf or a nested
   * spec converts its values: a {@code MAP} leg, or a bridge whose present value is one, over an
   * {@code Optional} that names the map outright, rather than through a wildcard or a type
   * variable. Null for every other leg.
   */
  private static DeclaredType[] passedThroughMaps(
      Correspondence c, TypeMirror type, TypeMirror wireType) {
    boolean bridged = c.kind() == Kind.OPTIONAL_BRIDGE;
    if ((bridged ? c.present() : c).kind() != Kind.MAP) {
      return null;
    }
    DeclaredType domainMap = asMapType(bridged ? optionalArgument(type) : type);
    return domainMap == null ? null : new DeclaredType[] {asMapType(wireType), domainMap};
  }

  /** The type the wire declares {@code c}'s component with. */
  private static TypeMirror wireType(WireShape wire, Correspondence c) {
    return wireType(wire, c.wireName());
  }

  /** The type the wire declares its component {@code wireName} with. */
  private static TypeMirror wireType(WireShape wire, String wireName) {
    return wire.componentNamed(wireName).orElseThrow().type();
  }

  /**
   * The {@code Validated} a correspondence parses its component to, from the wire read {@code
   * wireRead}: shared by the dense legs, the update a {@code FieldMask} drives, which parses each
   * field it names exactly as {@code parse} would, and a sparse update's {@code JsonNullable}
   * property, whose sent value parses as a plain property of the type it holds. Every reference
   * read is guarded (see {@link #guardedRead}), so the leaf and container legs always wrap their
   * read in the {@code hkj$ifPresent} helper — a null becomes a located {@code FieldError} instead
   * of reaching a leaf (whose parse rejects null). {@code guard} only varies the identity leg,
   * whose primitive reads can never be null. Empty for a derived component, which carries no domain
   * data, and for every arm of a oneof but its first, which reads the whole component.
   */
  private static CodeBlock legValue(
      Types types,
      Elements elements,
      Correspondence c,
      CodeBlock wireRead,
      TypeMirror wireType,
      boolean guard,
      String targetPackage) {
    // The domain takes a copy of what the wire holds, never the wire's own container; the scan and
    // the guard then run over the copy, which carries exactly what the wire did.
    return copiedLegValue(
        c,
        ContainerCopy.through(
            types, elements, c.valueCopy(), wireType, targetPackage, wireRead, SCAN_SCOPE),
        guard);
  }

  /** {@link #legValue} over {@code read}, the wire read already passed through its copy. */
  private static CodeBlock copiedLegValue(Correspondence c, CodeBlock read, boolean guard) {
    return switch (c.kind()) {
      case LEAF, ELEMENTS, ARRAY, MAP, MAP_KEYS, MAP_ENTRIES ->
          CodeBlock.of("hkj$$ifPresent($L, $L)", read, parseCall(c).asFunction());
      case OPTIONAL ->
          CodeBlock.of("hkj$$ifPresent($L, $L)", read, elementOfOptionalParser(c.prism()));
      // An identity container is read as a copy, and a null anywhere inside it is a located
      // invalid at its full path - the doctrine the lifted legs enforce via parseAll/parseValues.
      // Its scan guards the container itself too; a primitive read, never guarded, has no scan.
      case IDENTITY ->
          c.scan() != null
              ? c.scan().on(read, SCAN_SCOPE)
              : guard
                  ? CodeBlock.of("hkj$$ifPresent($L, $T::validNel)", read, VALIDATED)
                  : CodeBlock.of("$T.validNel($L)", VALIDATED, read);
      // A nullable read bridges to the domain Optional: null becomes Optional.empty, so it is
      // never guarded and never fails on absence. A present value still goes through whatever the
      // unbridged component would have used - its leaf, its container's lifting, its nested spec,
      // or an identity container's null scan.
      case OPTIONAL_BRIDGE -> bridgeValue(c, read);
      // A derived component carries no domain data; parse reconstructs without it.
      case DERIVED -> CodeBlock.of("");
      // A oneof's component is read once, by its first arm, through the helper switching over
      // every member.
      case ONEOF -> leads(c) ? CodeBlock.of("$L(wire)", c.oneof().parser()) : CodeBlock.of("");
    };
  }

  /**
   * Whether a correspondence reads its component in a leg of its own: every one but the arms of a
   * oneof after its first, which reads the component for them all.
   */
  private static boolean leads(Correspondence c) {
    return c.kind() != Kind.ONEOF || c.wireName().equals(c.oneof().arms().getFirst().member());
  }

  /**
   * A value as an update's setter takes it, which the setter types by the domain component. The
   * bridge builds an {@code Optional<X>} for a component declared {@code Optional<? extends X>},
   * and {@code Validated} is invariant, so where its present value parses ({@link #presentParses})
   * the value is widened to the component's own type; a bridge that copies its value is typed from
   * the setter already, and every other value passes as it is. {@code parse} needs none of this,
   * since its value is a constructor argument, which the {@code Optional<X>} is assignable to.
   */
  private CodeBlock asComponent(
      CodeBlock value,
      Correspondence c,
      DeclaredType domainDeclared,
      TypeElement domain,
      String targetPackage) {
    if (c.kind() != Kind.OPTIONAL_BRIDGE || !presentParses(c)) {
      return value;
    }
    TypeMirror component = componentType(domainDeclared, componentNamed(domain, c.name()));
    return ((DeclaredType) component).getTypeArguments().getFirst().getKind() == TypeKind.WILDCARD
        ? CodeBlock.of(
            "$L.<$T>map(v -> v)",
            value,
            ProcessorUtils.typeNameOf(
                processingEnv.getTypeUtils(),
                processingEnv.getElementUtils(),
                component,
                targetPackage))
        : value;
  }

  /**
   * Whether a bridged correspondence's present value parses, rather than copying as it is: through
   * the call its unbridged pair makes, or through an identity container's null scan.
   */
  private static boolean presentParses(Correspondence c) {
    return c.present().kind() != Kind.IDENTITY || c.present().scan() != null;
  }

  /**
   * The bridged value: an absent (null) read is valid emptiness, and a present one parses exactly
   * as its unbridged pair would, through the call that pair's leg makes or the identity container's
   * null scan, behind the {@code hkj$parsePresent} guard, or straight through. They share one shape
   * so the bridge cannot drift from the legs it stands in for.
   *
   * <p>Absence is the only thing the bridge excuses. A wire {@code List} that is present but holds
   * a null element is not absent, and the located-null doctrine applies to it exactly as it does to
   * the same component declared without the {@code Optional}; without this the bridge would be a
   * hole in the one rule the annotation is documented as the single carve-out from. So a copied
   * container carries the {@link NullScan} the unbridged leg takes, at every depth. A
   * wildcard-argument container keeps its scan, because the leg names the {@code Optional}'s
   * argument outright rather than letting the scan's result be inferred into it.
   */
  private static CodeBlock bridgeValue(Correspondence c, CodeBlock read) {
    ClassName optional = ClassName.get("java.util", "Optional");
    CodeBlock present =
        !presentParses(c)
            ? null
            : c.present().kind() != Kind.IDENTITY
                ? parseCall(c.present()).on(CodeBlock.of("v"))
                : c.present().scan().on(CodeBlock.of("v"), SCAN_SCOPE);
    // A wildcard-carrying element is named rather than inferred, on whichever shape carries it:
    // Optional is invariant, so a captured argument would not be the type the component declares.
    CodeBlock witness =
        c.domainElement() == null ? CodeBlock.of("") : CodeBlock.of("<$T>", c.domainElement());
    return present == null
        ? CodeBlock.of("$T.validNel($T.$LofNullable($L))", VALIDATED, optional, witness, read)
        : CodeBlock.of(
            "hkj$$parsePresent($L, v -> $L.map($T::$Lof))", read, present, optional, witness);
  }

  /**
   * Emits the validated patch tier: a projection whose wire carries fallible correspondences, or,
   * on a bean wire, a guarded reference read. {@code build} stays total; the write-back is {@code
   * patch(domain, wire)} returning {@code Validated<NonEmptyList<FieldError>, Domain>} — every
   * projected component validates (a null reference read becomes a located {@code FieldError}, or
   * an empty {@code Optional} on a bridged component), unprojected components are read from the
   * domain argument, and all failures accumulate. Dense semantics: every projected component
   * applies; contrast {@code UpdateSpec}'s sparse null-as-absent {@code updateFrom}.
   *
   * <p>{@code patch} only reads the wire, through record accessors or bean getters, and rebuilds
   * the domain through its canonical constructor, so the two shapes differ only in {@code build},
   * which writes the wire through the record constructor or the bean's construction strategy.
   */
  private void writePatchImpl(
      TypeElement spec,
      TypeElement domain,
      DeclaredType domainDeclared,
      WireShape wire,
      TypeMirror wireUsed,
      List<Correspondence> comps) {
    ClassName specName = ClassName.get(spec);
    ClassName implName = implClassName(spec);
    TypeName domainName =
        ProcessorUtils.typeNameOf(
            processingEnv.getTypeUtils(),
            processingEnv.getElementUtils(),
            domainDeclared,
            implPackage(spec));
    TypeName wireName =
        ProcessorUtils.typeNameOf(
            processingEnv.getTypeUtils(),
            processingEnv.getElementUtils(),
            wireUsed,
            implPackage(spec));
    TypeName patchReturn =
        ParameterizedTypeName.get(
            VALIDATED, ParameterizedTypeName.get(NEL, FIELD_ERROR), domainName);

    if (!checkNoEmittedCollisions(
        spec,
        "a validating projection",
        reserveFactoryIfGeneric(
            spec,
            List.of(
                EmittedMember.of("build", domainDeclared),
                EmittedMember.of("patch", domainDeclared, wireUsed))))) {
      return;
    }

    CodeBlock buildBody =
        wireBuildBody(
            processingEnv.getTypeUtils(),
            processingEnv.getElementUtils(),
            wire,
            wireName,
            (TypeElement) domainDeclared.asElement(),
            comps,
            implPackage(spec));
    List<AnnotationSpec> suppression = pairSuppression(domainDeclared, wire, comps);

    // A oneof's first arm reads the component for its other arms, which read nothing of their own.
    List<Correspondence> legs = comps.stream().filter(MappingProcessor::leads).toList();
    List<CodeBlock> patchLegs = new ArrayList<>();
    Set<String> inScope = new HashSet<>(Set.of("domain", "wire"));
    domain.getRecordComponents().forEach(c -> inScope.add(c.getSimpleName().toString()));
    LegLocals locals = new LegLocals(inScope);
    for (Correspondence c : legs) {
      // A JSON-bound record leaves an absent component null, exactly like an unset bean
      // property, so every reference read is guarded into a located FieldError (the locked
      // null policy, the same guardedRead the full tier uses); a primitive
      // read can never be null and copies directly.
      patchLegs.add(
          parseLeg(
              wire,
              domain,
              c,
              wireRead(
                  processingEnv.getTypeUtils(),
                  processingEnv.getElementUtils(),
                  wire,
                  c.wireName()),
              guardedRead(c, wire),
              locals,
              implPackage(spec)));
    }

    // The write-back ends in the guarded constructor call either way: an invariant the domain's
    // constructor enforces refuses the patched combination at the root instead of throwing. Every
    // domain component takes a name clear of the method's 'domain' and 'wire': a projected one's
    // is its lambda parameter, an unprojected one's the local its read binds to, outside the
    // guard, so an exception from the domain's own accessor is not taken for the invariant.
    List<String> componentNames =
        domain.getRecordComponents().stream()
            .map(component -> component.getSimpleName().toString())
            .toList();
    List<String> names =
        GuardedConstruction.parameterNames(componentNames, Set.of("domain", "wire"));
    Map<String, CodeBlock> nameFor = new LinkedHashMap<>();
    for (int i = 0; i < componentNames.size(); i++) {
      nameFor.put(componentNames.get(i), CodeBlock.of("$L", names.get(i)));
    }
    Set<String> projected =
        comps.stream().map(Correspondence::name).collect(Collectors.toUnmodifiableSet());
    List<String> unprojected =
        componentNames.stream().filter(name -> !projected.contains(name)).toList();
    List<CodeBlock> unprojectedReads =
        unprojected.stream()
            .map(name -> CodeBlock.of("var $L = domain.$L()", nameFor.get(name), name))
            .toList();
    List<TypeName> types =
        GuardedConstruction.parameterTypes(
            processingEnv.getTypeUtils(),
            processingEnv.getElementUtils(),
            legs.stream().map(c -> legType(processingEnv.getTypeUtils(), wire, domain, c)).toList(),
            implPackage(spec));
    CodeBlock patchBody;
    // Never empty: a projection carrying no component reads nothing that can fail, so it maps as
    // a lens.
    if (patchLegs.size() <= ArityCeilings.ASSEMBLY) {
      patchBody =
          GuardedConstruction.returning(
              GuardedConstruction.ladder(
                  patchLegs,
                  GuardedConstruction.apply(
                      legs.stream().map(c -> nameFor.get(c.name()).toString()).toList(),
                      types,
                      GuardedConstruction.boundThunk(
                          unprojectedReads,
                          domainName,
                          patchCtorArgs(domain, projected, nameFor::get)))),
              domainName);
    } else {
      // Wider than one fields() ladder: chunked ladders; projected components read from the
      // tuples, unprojected components from the locals their reads bind, exactly as the lambda
      // form. Those locals sit inside the chunk combination, where every chunk local is in scope,
      // so the chunk locals keep clear of them.
      Set<String> reserved = new LinkedHashSet<>(List.of("domain", "wire"));
      unprojected.forEach(name -> reserved.add(nameFor.get(name).toString()));
      reserved.addAll(locals.names());
      patchBody =
          ChunkedAssembly.emit(
              patchLegs,
              VALIDATED,
              NEL,
              reserved,
              domainName,
              types,
              values -> {
                // values align 1:1 with the legs: every leading correspondence emits exactly one
                // .field (a projection can never carry a DERIVED correspondence, and a oneof's
                // later arms are no legs), so index i pairs legs.get(i) with its parsed value.
                Map<String, CodeBlock> valueFor = new LinkedHashMap<>(nameFor);
                for (int i = 0; i < legs.size(); i++) {
                  valueFor.put(legs.get(i).name(), values.get(i));
                }
                return GuardedConstruction.boundThunk(
                    unprojectedReads, domainName, patchCtorArgs(domain, projected, valueFor::get));
              });
    }

    TypeSpec.Builder implBuilder =
        implSkeleton(
                spec,
                implName,
                specName,
                "Generated projection mapping for {@link $T}: total {@code build} and a validated"
                    + " {@code patch} write-back. No {@code parse} is emitted, since the dropped"
                    + " components cannot be reconstructed, and no {@code asLens()}, since a"
                    + " write-back that can fail has no lawful total {@code set} (truthful types).\n",
                leafFields(spec),
                pairUses(domainDeclared, wireUsed, wire, comps))
            .addMethod(buildMethod(domainName, wireName, suppression, buildBody))
            .addMethod(
                MethodSpec.methodBuilder("patch")
                    .addAnnotations(suppression)
                    .addModifiers(Modifier.PUBLIC)
                    .returns(patchReturn)
                    .addParameter(domainName, "domain")
                    .addParameter(wireName, "wire")
                    .addJavadoc(
                        "Writes the wire's projected components onto {@code domain}, validating"
                            + " each one; every bad field is reported at once, located under its"
                            + " component name, and unprojected components stay untouched. Dense:"
                            + " every projected component is written, never skipped, so a {@code"
                            + " null} reference read is a located error (a bridged {@code Optional}"
                            + " component reads it as empty) — contrast {@code UpdateSpec}'s sparse"
                            + " {@code updateFrom}. Nulls locate through"
                            + " nesting too: a nested wire value delegates to the nested spec's"
                            + " parse, whose reference legs carry the same guard.\n")
                    .addStatement(
                        "$T.requireNonNull(domain, $S)", OBJECTS, "domain must not be null")
                    .addStatement("$T.requireNonNull(wire, $S)", OBJECTS, "wire must not be null")
                    .addCode(locals.statements())
                    .addCode(patchBody)
                    .build());
    addMarkerStubs(implBuilder, spec);
    leafCache.addOverrides(processingEnv, implBuilder, spec, specName, specMembers(spec));
    // A patch tier need not carry a guarded read: a bridged component makes the write-back
    // partial yet reads its own null as empty, so a projection whose only partial reads are
    // bridges needs no guard emitted.
    addReadHelpers(implBuilder, comps, wire, marks(spec));
    writeFile(spec, specName.packageName(), implBuilder.build());
  }

  /**
   * The patch constructor arguments, in domain component order, each the expression {@code valueOf}
   * gives for the component's name: a {@code projected} component's parsed value, which the ladder
   * hands on boxed and {@link ProcessorUtils#canonicalArgument} unboxes where an overload competes,
   * or an unprojected one's bound read, which already has the component's own type.
   */
  private static CodeBlock patchCtorArgs(
      TypeElement domain, Set<String> projected, Function<String, CodeBlock> valueOf) {
    return domain.getRecordComponents().stream()
        .map(
            component -> {
              String name = component.getSimpleName().toString();
              CodeBlock value = valueOf.apply(name);
              return projected.contains(name)
                  ? ProcessorUtils.canonicalArgument(domain, component.asType(), value)
                  : value;
            })
        .collect(CodeBlock.joining(", "));
  }

  private void writeLensImpl(
      TypeElement spec,
      TypeElement domain,
      DeclaredType domainDeclared,
      WireShape wire,
      TypeMirror wireUsed,
      List<Correspondence> comps) {
    ClassName specName = ClassName.get(spec);
    TypeName domainName =
        ProcessorUtils.typeNameOf(
            processingEnv.getTypeUtils(),
            processingEnv.getElementUtils(),
            domainDeclared,
            implPackage(spec));
    TypeName wireName =
        ProcessorUtils.typeNameOf(
            processingEnv.getTypeUtils(),
            processingEnv.getElementUtils(),
            wireUsed,
            implPackage(spec));

    if (!checkNoEmittedCollisions(
        spec,
        "a lossy projection",
        reserveFactoryIfGeneric(
            spec,
            List.of(EmittedMember.of("build", domainDeclared), EmittedMember.of("asLens"))))) {
      return;
    }

    CodeBlock buildBody =
        wireBuildBody(
            processingEnv.getTypeUtils(),
            processingEnv.getElementUtils(),
            wire,
            wireName,
            (TypeElement) domainDeclared.asElement(),
            comps,
            implPackage(spec));
    // The lens's set reads through the copies, whose lambdas infer element types, as build does.
    List<AnnotationSpec> suppression = pairSuppression(domainDeclared, wire, comps);

    CodeBlock.Builder setArgs = CodeBlock.builder();
    boolean first = true;
    for (RecordComponentElement domainComponent : domain.getRecordComponents()) {
      String name = domainComponent.getSimpleName().toString();
      Correspondence c = comps.stream().filter(x -> x.name().equals(name)).findFirst().orElse(null);
      if (!first) {
        setArgs.add(", ");
      }
      first = false;
      if (c == null) {
        setArgs.add("domain.$L()", name);
      } else {
        setArgs.add(
            copiedRead(
                processingEnv.getTypeUtils(),
                processingEnv.getElementUtils(),
                wire,
                c,
                implPackage(spec)));
      }
    }

    ClassName lens = ClassName.get("org.higherkindedj.optics", "Lens");
    TypeSpec.Builder implBuilder =
        implSkeleton(
                spec,
                implClassName(spec),
                specName,
                "Generated projection mapping for {@link $T}: total {@code build} and a lawful"
                    + " {@code asLens()} write-back. No {@code parse} is emitted — the dropped"
                    + " components cannot be reconstructed (truthful types).\n",
                leafFields(spec),
                pairUses(domainDeclared, wireUsed, wire, comps))
            .addMethod(buildMethod(domainName, wireName, suppression, buildBody))
            .addMethod(
                MethodSpec.methodBuilder("asLens")
                    .addAnnotations(suppression)
                    .addModifiers(Modifier.PUBLIC)
                    .returns(ParameterizedTypeName.get(lens, domainName, wireName))
                    .addJavadoc(
                        "The projection as a {@link $T}: {@code get} is {@code build}; {@code"
                            + " set} writes the wire components back and keeps the rest of the"
                            + " domain.\n",
                        lens)
                    .addStatement(
                        "return $T.of(this::build, (domain, wire) -> new $T($L))",
                        lens,
                        domainName,
                        setArgs.build())
                    .build());
    addMarkerStubs(implBuilder, spec);
    implBuilder.addMethods(copyHelpers(comps, marks(spec)));
    writeFile(spec, specName.packageName(), implBuilder.build());
  }

  /** A permitted subtype of a sealed pair, and whether it is on the wire side. */
  private record Permitted(TypeMirror subtype, boolean wireSide) {}

  /**
   * Whether every permitted subtype on both sides is one sealed dispatch can delegate, reporting
   * each that is not, so that one compilation names them all. For any such subtype the missing-spec
   * refusal would offer a spec that could never serve the dispatch.
   */
  private boolean checkDispatchable(TypeElement spec, TypeElement domain, TypeElement wire) {
    List<Permitted> refused =
        Stream.concat(
                domain.getPermittedSubclasses().stream()
                    .map(subtype -> new Permitted(subtype, false)),
                wire.getPermittedSubclasses().stream().map(subtype -> new Permitted(subtype, true)))
            .filter(permitted -> !dispatchable(permitted))
            .toList();
    refused.forEach(permitted -> reportUndispatchable(spec, domain, wire, permitted));
    return refused.isEmpty();
  }

  /**
   * Whether dispatch can hand a subtype to the one spec mapping it, which needs a type a spec can
   * name: a record or a sealed interface, or on the wire side a bean as well, and not generic,
   * since dispatch leaves a generic subtype's type arguments free and no spec's pair matches that.
   */
  private static boolean dispatchable(Permitted permitted) {
    TypeMirror subtype = permitted.subtype();
    return ((TypeElement) ((DeclaredType) subtype).asElement()).getTypeParameters().isEmpty()
        && (asRecord(subtype) != null
            || asSealed(subtype) != null
            || (permitted.wireSide() && asBean(subtype) != null));
  }

  private void reportUndispatchable(
      TypeElement spec, TypeElement domain, TypeElement wire, Permitted permitted) {
    TypeMirror subtype = permitted.subtype();
    TypeElement type = (TypeElement) ((DeclaredType) subtype).asElement();
    boolean generic = !type.getTypeParameters().isEmpty();
    // An interface or an abstract class stands for subtypes of its own, so a sealed interface with
    // its own sealed spec is the nearer shape; anything else is nearest a record.
    boolean abstractType = type.getModifiers().contains(Modifier.ABSTRACT);
    String shape =
        generic
            ? "generic"
            : switch (type.getKind()) {
              case ENUM -> "an enum";
              case INTERFACE -> "an interface that is not sealed";
              default -> abstractType ? "an abstract class" : "a class";
            };
    Diagnostics.error(
        processingEnv.getMessager(),
        spec,
        TAG,
        "permitted subtype '"
            + ProcessorUtils.qualifiedTypeName(subtype)
            + "' of '"
            + (permitted.wireSide() ? wire : domain).getSimpleName()
            + "' is "
            + shape
            + ", which sealed dispatch does not support yet.",
        "Dispatch delegates each subtype to the one spec mapping it, and "
            + (generic
                ? "no spec matches '"
                    + ProcessorUtils.qualifiedTypeName(subtype)
                    + "' for every type argument dispatch can meet: a spec over one instantiation"
                    + " covers only that one."
                : "a spec maps only a record or a sealed interface"
                    + (permitted.wireSide() ? ", or on the wire side a bean" : "")
                    + "."),
        "Declare '"
            + type.getSimpleName()
            + (generic
                ? "' without type parameters"
                : abstractType
                    ? "' as a sealed interface, mapped by a sealed spec of its own, or as a record"
                    : "' as a record")
            + ", or drop this spec and map the pair with a hand-written ValidatedPrism<"
            + wire.getSimpleName()
            + ", "
            + domain.getSimpleName()
            + "> leaf wherever it nests.");
  }

  /** One dispatch arm of a sealed mapping: a domain subtype, and the spec mapping it. */
  private record SealedPair(TypeMirror domain, RegisteredSpec spec) {

    TypeMirror wire() {
      return spec.wire();
    }

    ClassName impl() {
      return spec.impl();
    }
  }

  /**
   * The types a sealed mapping's Impl names: those of {@link #specCrossings}, then each permitted
   * subtype on both sides, which its dispatch matches by type.
   */
  private static Stream<Crossing> sealedCrossings(
      TypeElement spec, TypeElement domain, TypeElement wire) {
    return Stream.concat(
        specCrossings(spec, domain.asType(), wire.asType()),
        Stream.of(domain, wire)
            .flatMap(
                hierarchy ->
                    hierarchy.getPermittedSubclasses().stream()
                        .map(
                            subtype ->
                                Crossing.over(
                                    "permitted subtype '"
                                        + ProcessorUtils.simpleTypeName(subtype)
                                        + "' of '"
                                        + hierarchy.getSimpleName()
                                        + "'",
                                    subtype))));
  }

  private Optional<List<Nest>> processSealedSpec(
      TypeElement spec, List<RegisteredSpec> registry, TypeElement domain, TypeElement wire) {
    if (Diagnostics.refusesBelow(
        processingEnv.getMessager(),
        processingEnv.getSourceVersion(),
        SourceVersion.RELEASE_21,
        spec,
        TAG,
        "the Impl of a sealed pair dispatches over its subtypes with a pattern switch")) {
      return Optional.empty();
    }
    List<? extends TypeMirror> wirePermitted = wire.getPermittedSubclasses();
    if (!checkDispatchable(spec, domain, wire)
        || !Reachability.check(
            processingEnv, TAG, spec, implTarget(spec), sealedCrossings(spec, domain, wire))) {
      return Optional.empty();
    }
    List<SealedPair> pairs = new ArrayList<>();
    for (TypeMirror domainSubtype : domain.getPermittedSubclasses()) {
      Candidates nearest =
          Candidates.nearest(
              processingEnv.getTypeUtils(),
              registry.stream()
                  .filter(r -> r.serves(Need.BOTH))
                  .filter(r -> processingEnv.getTypeUtils().isSameType(r.domain(), domainSubtype))
                  .filter(
                      r ->
                          wirePermitted.stream()
                              .anyMatch(w -> processingEnv.getTypeUtils().isSameType(r.wire(), w)))
                  .toList());
      List<RegisteredSpec> candidates = nearest.chosen();
      if (candidates.isEmpty()) {
        // A spec that maps the pair but cannot serve dispatch is the one to change: a second spec
        // for the pair would only make it ambiguous.
        Optional<RegisteredSpec> unusable =
            registry.stream()
                .filter(r -> !r.serves(Need.BOTH))
                .filter(r -> processingEnv.getTypeUtils().isSameType(r.domain(), domainSubtype))
                .filter(
                    r ->
                        wirePermitted.stream()
                            .anyMatch(w -> processingEnv.getTypeUtils().isSameType(r.wire(), w)))
                .findFirst();
        Diagnostics.error(
            processingEnv.getMessager(),
            spec,
            TAG,
            "permitted subtype '"
                + ProcessorUtils.qualifiedTypeName(domainSubtype)
                + "' of '"
                + domain.getSimpleName()
                + "' has no mapping spec.",
            "Sealed dispatch delegates each domain subtype to the one spec mapping it to a"
                + " permitted subtype of "
                + wire.getSimpleName()
                + "."
                + unusable
                    .map(r -> r.unusable("maps it", "take part in dispatch", Need.BOTH))
                    .orElse(""),
            unusable
                .map(
                    r ->
                        (r.local()
                                ? "Make '"
                                    + r.describe()
                                    + "' build and parse the whole pair, rather than declaring a"
                                    + " second spec for '"
                                    + ProcessorUtils.qualifiedTypeName(domainSubtype)
                                    + "', which would make the pair ambiguous"
                                : "Declare a @GenerateMapping spec for '"
                                    + ProcessorUtils.qualifiedTypeName(domainSubtype)
                                    + "' in this compilation that builds and parses the whole"
                                    + " pair, which takes precedence over the dependency's")
                            + "; or drop '"
                            + spec.getSimpleName()
                            + "' and map the pair with a hand-written ValidatedPrism<"
                            + wire.getSimpleName()
                            + ", "
                            + domain.getSimpleName()
                            + "> leaf wherever it nests.")
                .orElseGet(
                    () ->
                        "Declare a @GenerateMapping spec for '"
                            + ProcessorUtils.qualifiedTypeName(domainSubtype)
                            + "',"
                            + declarationSites(processingEnv, spec)
                            + "."));
        return Optional.empty();
      }
      if (candidates.size() > 1) {
        // Sealed dispatch has no leaf to delegate through, so when every candidate is a
        // dependency's the one remedy is a spec of this compilation's own, which shadows them.
        Diagnostics.error(
            processingEnv.getMessager(),
            spec,
            TAG,
            "permitted subtype '"
                + ProcessorUtils.qualifiedTypeName(domainSubtype)
                + "' of '"
                + domain.getSimpleName()
                + "' matches more than one mapping spec: "
                + nearest.names()
                + ".",
            "With several specs for one subtype, the dispatch choice would be arbitrary.",
            nearest.allClasspath()
                ? "Declare a @GenerateMapping spec for this subtype pair in this compilation, which"
                    + " takes precedence over a dependency's, or drop one of the two dependencies."
                : "Keep exactly one spec per subtype pair.");
        return Optional.empty();
      }
      noteShadowed(
          processingEnv,
          spec,
          TAG,
          "permitted subtype '" + ProcessorUtils.qualifiedTypeName(domainSubtype) + "'",
          "Keep it, or remove the spec in this compilation if the classpath spec is the one meant.",
          nearest);
      pairs.add(new SealedPair(domainSubtype, candidates.getFirst()));
    }
    for (TypeMirror wireSubtype : wirePermitted) {
      long targets =
          pairs.stream()
              .filter(pair -> processingEnv.getTypeUtils().isSameType(pair.wire(), wireSubtype))
              .count();
      if (targets == 0) {
        Diagnostics.error(
            processingEnv.getMessager(),
            spec,
            TAG,
            "permitted subtype '"
                + ProcessorUtils.qualifiedTypeName(wireSubtype)
                + "' of '"
                + wire.getSimpleName()
                + "' is never produced.",
            "parse must dispatch every wire subtype back to a domain subtype; this one has no"
                + " mapping spec from any.",
            "Add a domain subtype and spec for it, or remove it from the sealed wire interface.");
        return Optional.empty();
      }
      if (targets > 1) {
        Diagnostics.error(
            processingEnv.getMessager(),
            spec,
            TAG,
            "permitted subtype '"
                + ProcessorUtils.qualifiedTypeName(wireSubtype)
                + "' of '"
                + wire.getSimpleName()
                + "' is targeted by more than one domain subtype.",
            "parse dispatches on the wire subtype; two sources would make the reverse direction"
                + " ambiguous.",
            "Give each domain subtype its own wire subtype.");
        return Optional.empty();
      }
    }
    List<Nest> nests =
        pairs.stream()
            .<Nest>map(
                pair ->
                    new Nest.Dispatch(pair.spec(), ProcessorUtils.qualifiedTypeName(pair.domain())))
            .toList();
    if (silent) {
      return Optional.of(nests);
    }
    List<Nest> halves = halvesGiven(spec, nests);
    if (!halves.isEmpty()) {
      noteHalves(spec, registry, halves);
    }
    writeSealedImpl(spec, domain, wire, pairs, !halves.isEmpty());
    return Optional.of(nests);
  }

  /**
   * Emits a sealed dispatch: {@code build} and {@code parse} switch over the subtype pairs, each
   * calling its spec's Impl. Where a subtype's spec has two halves ({@code halves}), so does the
   * dispatch, exposing each direction as its own half and no {@code asValidatedPrism()}.
   */
  private void writeSealedImpl(
      TypeElement spec,
      TypeElement domain,
      TypeElement wire,
      List<SealedPair> pairs,
      boolean halves) {
    ClassName specName = ClassName.get(spec);
    TypeName domainName = TypeName.get(domain.asType());
    TypeName wireName = TypeName.get(wire.asType());

    List<EmittedMember> emitted = new ArrayList<>();
    emitted.add(EmittedMember.of("build", domain.asType()));
    emitted.add(EmittedMember.of("parse", wire.asType()));
    if (halves) {
      emitted.add(EmittedMember.of("asValidatedParse"));
      emitted.add(EmittedMember.of("asValidatedBuild"));
    } else {
      emitted.add(EmittedMember.of("asValidatedPrism"));
    }
    if (!checkNoEmittedCollisions(spec, "a sealed dispatch mapping", emitted)) {
      return;
    }

    TypeName parseReturn =
        ParameterizedTypeName.get(
            VALIDATED, ParameterizedTypeName.get(NEL, FIELD_ERROR), domainName);

    CodeBlock.Builder buildSwitch = CodeBlock.builder().add("return switch (domain) {$>");
    CodeBlock.Builder parseSwitch = CodeBlock.builder().add("return switch (wire) {$>");
    for (SealedPair pair : pairs) {
      buildSwitch.add("\ncase $T v -> $T.INSTANCE.build(v);", pair.domain(), pair.impl());
      parseSwitch.add(
          "\ncase $T v -> $T.INSTANCE.parse(v).map(d -> ($T) d);",
          pair.wire(),
          pair.impl(),
          domainName);
    }
    buildSwitch.add("$<\n}");
    parseSwitch.add("$<\n}");

    TypeSpec.Builder implBuilder =
        implSkeleton(
                spec,
                implClassName(spec),
                specName,
                "Generated sealed-dispatch mapping for {@link $T}: {@code build} and {@code"
                    + " parse} switch over the permitted subtype pairs, each delegating to its"
                    + " own mapping."
                    + (halves
                        ? " A subtype's mapping has two halves, so {@code parse} cannot read a"
                            + " built wire back whole, and each is exposed as its own half"
                            + " (truthful types)."
                        : "")
                    + "\n",
                List.of(),
                sealedUses(domain, wire, pairs))
            .addMethod(
                buildMethod(
                    domainName,
                    wireName,
                    List.of(),
                    CodeBlock.builder().addStatement("$L", buildSwitch.build()).build()))
            .addMethod(
                MethodSpec.methodBuilder("parse")
                    .addModifiers(Modifier.PUBLIC)
                    .returns(parseReturn)
                    .addParameter(wireName, "wire")
                    .addStatement("$T.requireNonNull(wire, $S)", OBJECTS, "wire must not be null")
                    .addStatement("$L", parseSwitch.build())
                    .build());
    if (halves) {
      implBuilder
          .addField(asValidatedParseField(wireName, domainName, PARSE_ADAPTER_FIELD))
          .addMethod(
              asValidatedParseMethod(
                  wireName,
                  domainName,
                  PARSE_ADAPTER_FIELD,
                  "This dispatch's {@code parse}",
                  "another mapping's {@code parse}"))
          .addField(asValidatedBuildField(wireName, domainName, BUILD_ADAPTER_FIELD))
          .addMethod(
              asValidatedBuildMethod(
                  wireName,
                  domainName,
                  BUILD_ADAPTER_FIELD,
                  "This dispatch's {@code build}",
                  "another mapping's {@code build}"));
    } else {
      implBuilder
          .addField(asValidatedPrismField(wireName, domainName))
          .addMethod(asValidatedPrismMethod(wireName, domainName));
    }
    // A sealed dispatch declares no vocabulary of its own, but it may inherit an abstract marker
    // from a mix-in it shares with the subtype specs, which stays inert here and still has to be
    // implemented: the Impl declares the interface. Locally declared vocabulary is refused before
    // this point, so only the inert inherited kind reaches the stub.
    addMarkerStubs(implBuilder, spec);
    writeFile(spec, specName.packageName(), implBuilder.build());
  }

  /**
   * The Impl class with what every tier shares: its declaration, its constructor and its instance.
   * {@code uses} are the elements the tier's members name or call ({@link #pairUses}); with those
   * the class names through its spec ({@link ProcessorUtils#namedByImplementing}), they decide the
   * deprecation the class answers for.
   */
  private TypeSpec.Builder implSkeleton(
      TypeElement spec,
      ClassName implName,
      ClassName specName,
      String javadoc,
      List<LeafField> abstractLeaves,
      Stream<? extends Element> uses) {
    List<TypeVariableName> variables =
        spec.getTypeParameters().stream()
            .map(
                parameter ->
                    ProcessorUtils.typeVariableOf(
                        processingEnv.getTypeUtils(),
                        processingEnv.getElementUtils(),
                        parameter,
                        implName.packageName()))
            .toList();
    List<? extends TypeMirror> bounds =
        spec.getTypeParameters().stream()
            .flatMap(parameter -> parameter.getBounds().stream())
            .toList();
    TypeSpec.Builder builder =
        TypeSpec.classBuilder(implName)
            .addOriginatingElement(spec)
            // The Impl inherits the spec's member types, which would shadow an imported type of
            // the same simple name (a nested 'Supplier' or 'Objects'); javapoet qualifies those.
            .avoidClashesWithNestedClasses(spec)
            .addModifiers(Modifier.PUBLIC, Modifier.FINAL)
            .addAnnotation(GENERATED)
            // Each type parameter is restated with its bounds in the class's own type-parameter
            // clause, which no member annotation reaches, so a raw bound is answered on the class.
            // So is a deprecation: the implements clause names the spec, and once the domain or
            // the wire is deprecated nearly every member names it, so one answer covers them all.
            .addAnnotations(
                ProcessorUtils.suppression(
                    Stream.concat(
                            ProcessorUtils.rawTypesOf(bounds).stream(),
                            ProcessorUtils.deprecationOf(
                                processingEnv.getElementUtils(),
                                Stream.concat(
                                    ProcessorUtils.namedByImplementing(spec, specMembers(spec)),
                                    uses))
                                .stream())
                        .toList()))
            .addJavadoc(javadoc, specName);
    if (variables.isEmpty()) {
      return builder
          .addSuperinterface(specName)
          .addMethod(MethodSpec.constructorBuilder().addModifiers(Modifier.PRIVATE).build())
          .addField(
              FieldSpec.builder(
                      implName, "INSTANCE", Modifier.PUBLIC, Modifier.STATIC, Modifier.FINAL)
                  .initializer("new $T()", implName)
                  .build());
    }
    if (!abstractLeaves.isEmpty()) {
      return elementMappedSkeleton(builder, implName, specName, variables, abstractLeaves);
    }
    builder.addMethod(MethodSpec.constructorBuilder().addModifiers(Modifier.PRIVATE).build());
    // A generic Impl (threaded type parameters) cannot carry a typed static
    // INSTANCE, so it follows hkj-core's generic-singleton convention (EitherMonad.instance()):
    // one cached instance behind an unchecked-but-sound cast.
    TypeName[] wildcards = new TypeName[variables.size()];
    Arrays.fill(wildcards, WildcardTypeName.subtypeOf(Object.class));
    TypeName rawInstanceType = ParameterizedTypeName.get(implName, wildcards);
    TypeName typedInstanceType =
        ParameterizedTypeName.get(implName, variables.toArray(new TypeName[0]));
    return builder
        .addTypeVariables(variables)
        .addSuperinterface(ParameterizedTypeName.get(specName, variables.toArray(new TypeName[0])))
        .addField(
            FieldSpec.builder(
                    rawInstanceType, "INSTANCE", Modifier.PRIVATE, Modifier.STATIC, Modifier.FINAL)
                .initializer("new $T<>()", implName)
                .build())
        .addMethod(
            MethodSpec.methodBuilder("instance")
                .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
                .addTypeVariables(variables)
                .returns(typedInstanceType)
                .addAnnotations(ProcessorUtils.suppression(List.of(Lint.UNCHECKED)))
                .addJavadoc(
                    "The singleton, shared across instantiations — the cast is sound because the"
                        + " Impl holds only what its default leaves answer, which cannot depend on"
                        + " its type arguments (the {@code EitherMonad.instance()} convention).\n")
                .addStatement("return ($T) INSTANCE", typedInstanceType)
                .build());
  }

  /**
   * The element-mapped skeleton: the spec's abstract leaves become constructor-supplied fields
   * behind a public {@code of(...)} factory taking one {@code ValidatedPrism} per leaf, in
   * declaration order ({@link #abstractLeaves}). The Impl carries the leaves it is given, so unlike
   * the threaded form there is no shared singleton: every {@code of(...)} call is a fresh instance.
   */
  private static TypeSpec.Builder elementMappedSkeleton(
      TypeSpec.Builder builder,
      ClassName implName,
      ClassName specName,
      List<TypeVariableName> variables,
      List<LeafField> abstractLeaves) {
    TypeName typed = ParameterizedTypeName.get(implName, variables.toArray(new TypeName[0]));
    // Each prism type is written out verbatim, on the leaf's field and accessor and as a parameter
    // of the constructor and the factory, so a raw type in one leaf lands in all four.
    List<AnnotationSpec> anyLeafRaw =
        ProcessorUtils.rawTypesSuppression(
            abstractLeaves.stream().map(LeafField::prismType).toList());
    MethodSpec.Builder constructor =
        MethodSpec.constructorBuilder().addAnnotations(anyLeafRaw).addModifiers(Modifier.PRIVATE);
    // Each parameter says which leaf it is and where that leaf is declared, so a caller can read
    // the order off the Impl rather than reconstruct it from the spec's hierarchy.
    MethodSpec.Builder factory =
        MethodSpec.methodBuilder("of")
            .addAnnotations(anyLeafRaw)
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .addTypeVariables(variables)
            .returns(typed)
            .addJavadoc(
                "Creates the element-mapped mapping from one {@code ValidatedPrism} per abstract"
                    + " leaf, in declaration order: the spec's own leaves before any it"
                    + " inherits.\n\n");
    StringJoiner arguments = new StringJoiner(", ");
    for (LeafField leaf : abstractLeaves) {
      String name = leaf.name();
      TypeName prismType = leaf.prismTypeName();
      List<AnnotationSpec> leafRaw = ProcessorUtils.rawTypesSuppression(List.of(leaf.prismType()));
      builder.addField(
          FieldSpec.builder(prismType, name, Modifier.PRIVATE, Modifier.FINAL)
              .addAnnotations(leafRaw)
              .build());
      constructor
          .addParameter(prismType, name)
          .addStatement(
              "this.$1L = $2T.requireNonNull($1L, $3S)", name, OBJECTS, name + " must not be null");
      factory
          .addParameter(prismType, name)
          .addJavadoc("@param $L $L\n", name, leaf.parameterJavadoc());
      arguments.add(name);
      builder.addMethod(
          MethodSpec.methodBuilder(name)
              .addAnnotation(Override.class)
              .addAnnotations(leafRaw)
              .addModifiers(Modifier.PUBLIC)
              .returns(prismType)
              .addStatement("return $L", name)
              .build());
    }
    factory
        .addJavadoc("@return a new mapping over these leaves\n")
        .addStatement("return new $T<>($L)", implName, arguments.toString());
    return builder
        .addTypeVariables(variables)
        .addSuperinterface(ParameterizedTypeName.get(specName, variables.toArray(new TypeName[0])))
        .addMethod(constructor.build())
        .addMethod(factory.build());
  }

  /**
   * The suppression a method mapping between the domain and the wire carries: {@code build}, {@code
   * parse}, {@code patch} and {@code updateFrom}. Some of them hold lambdas whose parameters javac
   * types from either side's components: an element or bridged leg, a patch's assembly, a chunk's
   * tuple. Which ones do is the emitter's detail, so each method asks of the whole pair, and one
   * holding no such lambda carries it too: a {@code build} on either wire shape, or a projection's
   * when the raw type is on a component it drops. A flattened group's inner components are asked
   * too: their wire side is a wire component already, and their domain side types the lambda
   * parameters of the group's own constructor thunk.
   */
  private List<AnnotationSpec> pairSuppression(
      DeclaredType domainDeclared, WireShape wire, List<Correspondence> comps) {
    return pairSuppression(
        domainDeclared,
        wire,
        comps,
        comps.stream().flatMap(c -> inferred(c.valueScan(), c.valueCopy())));
  }

  /**
   * The element types the lambdas of a leg's identity-copied part infer: its null scan's and its
   * copy's.
   */
  private static Stream<TypeMirror> inferred(NullScan scan, ContainerCopy copy) {
    return Stream.concat(
        Stream.ofNullable(scan).flatMap(NullScan::inferred),
        Stream.ofNullable(copy).flatMap(ContainerCopy::inferred));
  }

  /**
   * The suppression a pair's members take, over the types they write out or infer: every domain and
   * wire component, a flattened group's members, and the element types the lambdas of the null
   * scans and copies infer, which a container's own declaration can name without the component's
   * type showing them ({@code class Grid extends ArrayList<List<List>>}).
   */
  private List<AnnotationSpec> pairSuppression(
      DeclaredType domainDeclared,
      WireShape wire,
      List<Correspondence> comps,
      Stream<TypeMirror> inferred) {
    return ProcessorUtils.rawTypesSuppression(pairTypes(domainDeclared, wire, comps, inferred));
  }

  /**
   * The types a pair's members write out or infer, which {@link #pairSuppression} reads: every
   * domain and wire component, a flattened group's members, and the inferred element types.
   */
  private List<TypeMirror> pairTypes(
      DeclaredType domainDeclared,
      WireShape wire,
      List<Correspondence> comps,
      Stream<TypeMirror> inferred) {
    TypeElement domain = (TypeElement) domainDeclared.asElement();
    Set<String> groups =
        comps.stream()
            .map(Correspondence::group)
            .filter(Objects::nonNull)
            .map(Group::name)
            .collect(Collectors.toSet());
    return Stream.of(
            domain.getRecordComponents().stream()
                .flatMap(component -> withGroupMembers(domainDeclared, component, groups)),
            wire.components().stream().map(WireShape.WireComponent::type),
            inferred)
        .flatMap(Function.identity())
        .toList();
  }

  /**
   * The elements a pair's Impl names or calls, with the element types its comps' lambdas infer,
   * which {@link #implSkeleton} reads to decide the deprecation its class suppresses.
   */
  private Stream<Element> pairUses(
      DeclaredType domainDeclared,
      TypeMirror wireType,
      WireShape wire,
      List<Correspondence> comps) {
    return pairUses(
        domainDeclared,
        wireType,
        wire,
        comps,
        comps.stream().flatMap(c -> inferred(c.valueScan(), c.valueCopy())));
  }

  /**
   * The elements a pair's Impl names or calls: the classes the domain, the wire and every type
   * {@link #pairTypes} gives name; the accessors and canonical constructor of the domain, of each
   * flattened group and of each record a oneof's arms switch on; and the members of the wire its
   * reads and writes call ({@link WireShape#calledMembers}).
   *
   * <p>The set is the pair's, not the tier's: every component, a projection's dropped ones
   * included, and every accessor and canonical constructor, whichever direction the tier crosses. A
   * wider set only widens where the suppression lands, so an Impl may carry one that a tier
   * crossing fewer of them would not need.
   */
  private Stream<Element> pairUses(
      DeclaredType domainDeclared,
      TypeMirror wireType,
      WireShape wire,
      List<Correspondence> comps,
      Stream<TypeMirror> inferred) {
    Elements elements = processingEnv.getElementUtils();
    Types types = processingEnv.getTypeUtils();
    List<TypeElement> records =
        Stream.of(
                Stream.of((TypeElement) domainDeclared.asElement()),
                comps.stream()
                    .map(Correspondence::group)
                    .filter(Objects::nonNull)
                    .map(Group::record),
                comps.stream()
                    .map(Correspondence::oneof)
                    .filter(Objects::nonNull)
                    .flatMap(oneof -> oneof.arms().stream())
                    .map(OneofArm::variant))
            .flatMap(Function.identity())
            .toList();
    return Stream.of(
            Stream.concat(
                    Stream.of(domainDeclared, wireType),
                    pairTypes(domainDeclared, wire, comps, inferred).stream())
                .flatMap(ProcessorUtils::typesNamedBy),
            records.stream().map(Element::asType).flatMap(ProcessorUtils::typesNamedBy),
            records.stream().flatMap(record -> ProcessorUtils.rebuildCalls(types, record)),
            wire.calledMembers(elements, types))
        .flatMap(Function.identity());
  }

  /**
   * The elements a sealed dispatch names: the classes its domain and wire name, and those of each
   * subtype pair, which its switches match on. It calls nothing of theirs, only each pair's Impl.
   */
  private static Stream<Element> sealedUses(
      TypeElement domain, TypeElement wire, List<SealedPair> pairs) {
    return Stream.concat(
            Stream.of(domain.asType(), wire.asType()),
            pairs.stream().flatMap(pair -> Stream.of(pair.domain(), pair.wire())))
        .flatMap(ProcessorUtils::typesNamedBy);
  }

  /**
   * A domain component's type, followed, when the component is a flattened group, by its record's
   * own component types under the component's instantiation.
   */
  private Stream<TypeMirror> withGroupMembers(
      DeclaredType domainDeclared, RecordComponentElement component, Set<String> groups) {
    TypeMirror type = componentType(domainDeclared, component);
    if (!groups.contains(component.getSimpleName().toString())) {
      return Stream.of(type);
    }
    DeclaredType group = (DeclaredType) type;
    return Stream.concat(
        Stream.of(type),
        ((TypeElement) group.asElement())
            .getRecordComponents().stream().map(member -> componentType(group, member)));
  }

  /**
   * The {@code build} method. {@code body} is the complete, terminated build statement(s): a record
   * or bean wire supplies them via {@link #wireBuildBody}, and the sealed path via a terminated
   * {@code return switch}, so both are emitted verbatim with {@code addCode}. {@code suppression}
   * is the pair's {@link #pairSuppression}; a sealed dispatch only delegates to each subtype pair's
   * Impl, holds no lambda over a component, and passes none.
   */
  private static MethodSpec buildMethod(
      TypeName domainName, TypeName wireName, List<AnnotationSpec> suppression, CodeBlock body) {
    return MethodSpec.methodBuilder("build")
        .addAnnotations(suppression)
        .addModifiers(Modifier.PUBLIC)
        .returns(wireName)
        .addParameter(domainName, "domain")
        .addStatement("$T.requireNonNull(domain, $S)", OBJECTS, "domain must not be null")
        .addCode(body)
        .build();
  }

  /**
   * The field behind {@code asValidatedPrism()}: built once with the Impl, since every nested use
   * reaches it on every {@code build} and {@code parse}. A field initialiser is safe even for a
   * self-recursive spec, as it only binds {@code this::parse} and {@code this::build}; nested uses
   * still reach it through {@code INSTANCE} at call time.
   */
  private static FieldSpec asValidatedPrismField(TypeName wireName, TypeName domainName) {
    return FieldSpec.builder(
            ParameterizedTypeName.get(VALIDATED_PRISM_TYPE, wireName, domainName),
            ADAPTER_FIELD,
            Modifier.PRIVATE,
            Modifier.FINAL)
        .initializer("$T.of(this::parse, this::build)", VALIDATED_PRISM_TYPE)
        .build();
  }

  private static MethodSpec asValidatedPrismMethod(TypeName wireName, TypeName domainName) {
    return MethodSpec.methodBuilder("asValidatedPrism")
        .addModifiers(Modifier.PUBLIC)
        .returns(ParameterizedTypeName.get(VALIDATED_PRISM_TYPE, wireName, domainName))
        .addJavadoc(
            "This mapping as a {@link $T} leaf, so other mappings can nest it directly or lift"
                + " it through containers.\n",
            VALIDATED_PRISM_TYPE)
        .addStatement("return $N", ADAPTER_FIELD)
        .build();
  }

  /**
   * The field behind {@code asValidatedParse()}, named {@code field}, built once as {@link
   * #asValidatedPrismField}.
   */
  private static FieldSpec asValidatedParseField(
      TypeName wireName, TypeName domainName, String field) {
    return FieldSpec.builder(
            ParameterizedTypeName.get(VALIDATED_PARSE_TYPE, wireName, domainName),
            field,
            Modifier.PRIVATE,
            Modifier.FINAL)
        .initializer("$T.of(this::parse)", VALIDATED_PARSE_TYPE)
        .build();
  }

  /**
   * The field behind {@code asValidatedBuild()}, named {@code field}, built once as {@link
   * #asValidatedPrismField}.
   */
  private static FieldSpec asValidatedBuildField(
      TypeName wireName, TypeName domainName, String field) {
    return FieldSpec.builder(
            ParameterizedTypeName.get(VALIDATED_BUILD_TYPE, wireName, domainName),
            field,
            Modifier.PRIVATE,
            Modifier.FINAL)
        .initializer("$T.of(this::build)", VALIDATED_BUILD_TYPE)
        .build();
  }

  /**
   * {@code asValidatedParse()}, returning {@code field}; {@code subject} and {@code nester} are
   * what its javadoc says the half is and what nests it: the whole of a parse-only mapping, which a
   * mapping that only parses nests, or one half of a mapping that has both, which any mapping's
   * {@code parse} nests.
   */
  private static MethodSpec asValidatedParseMethod(
      TypeName wireName, TypeName domainName, String field, String subject, String nester) {
    return MethodSpec.methodBuilder("asValidatedParse")
        .addModifiers(Modifier.PUBLIC)
        .returns(ParameterizedTypeName.get(VALIDATED_PARSE_TYPE, wireName, domainName))
        .addJavadoc(
            subject
                + " as a {@link $T}, so "
                + nester
                + " can nest it directly or lift it through containers.\n",
            VALIDATED_PARSE_TYPE)
        .addStatement("return $N", field)
        .build();
  }

  /**
   * {@code asValidatedBuild()}, as {@link #asValidatedParseMethod} is {@code asValidatedParse()}.
   */
  private static MethodSpec asValidatedBuildMethod(
      TypeName wireName, TypeName domainName, String field, String subject, String nester) {
    return MethodSpec.methodBuilder("asValidatedBuild")
        .addModifiers(Modifier.PUBLIC)
        .returns(ParameterizedTypeName.get(VALIDATED_BUILD_TYPE, wireName, domainName))
        .addJavadoc(
            subject
                + " as a {@link $T}, so "
                + nester
                + " can nest it directly or lift it through containers.\n",
            VALIDATED_BUILD_TYPE)
        .addStatement("return $N", field)
        .build();
  }

  /** A call to the spec's leaf, as the Impl emits it, recorded for {@link LeafCache}. */
  private CodeBlock leafCall(TypeElement spec, CharSequence leaf) {
    return leafCache.call(processingEnv.getElementUtils(), spec, leaf);
  }

  private void addMarkerStubs(TypeSpec.Builder implBuilder, TypeElement spec) {
    // The markers are the abstract zero-parameter @MapField, @OptionalBridge and @Flatten methods
    // validateSpecMethods lets through; the same annotation on a leaf belongs to the leaf, which
    // a default body or the of(...) factory implements. Unrelated mix-ins agreeing on a marker
    // contribute one stub, whose return has to be return-type-substitutable for every declaration
    // (JLS 8.4.8.3): the subtype-narrowest of the group, which checkGroupsHaveNarrowestReturns
    // has verified exists. A name an abstract leaf shares gets no stub at all: the leaf accessor
    // elementMappedSkeleton emits already implements the member, and the group guard has proven
    // its return satisfies the marker declaration too; the rename's to-mapping is read from
    // collectRenames and the bridge from bridgeRequested either way. One method carrying both
    // annotations is one stub, named for the rename it also declares.
    Set<String> leafNames =
        abstractLeaves(spec).stream()
            .map(leaf -> leaf.getSimpleName().toString())
            .collect(Collectors.toSet());
    Map<String, List<ExecutableElement>> markers = new LinkedHashMap<>();
    for (ExecutableElement method : specMembers(spec)) {
      boolean marker =
          isRenameMarker(spec, method)
              || isBridgeMarker(spec, method)
              || isFlattenMarker(method)
              || method.getAnnotation(Unmapped.class) != null
              || isReadOnlyMarker(spec, method);
      if (marker && !leafNames.contains(method.getSimpleName().toString())) {
        markers
            .computeIfAbsent(method.getSimpleName().toString(), name -> new ArrayList<>())
            .add(method);
      }
    }
    for (Map.Entry<String, List<ExecutableElement>> marker : markers.entrySet()) {
      List<ExecutableElement> group = marker.getValue();
      ExecutableElement narrowestMember = narrowestMember(spec, group);
      TypeMirror narrowest = memberTypeIn(spec, narrowestMember);
      StubWording wording = stubWording(spec, group);
      // The stub restates the declared return, so a raw type the author wrote lands here verbatim.
      implBuilder.addMethod(
          MethodSpec.methodBuilder(marker.getKey())
              .addAnnotation(Override.class)
              .addAnnotations(ProcessorUtils.rawTypesSuppression(List.of(narrowest)))
              .addModifiers(Modifier.PUBLIC)
              .returns(
                  ProcessorUtils.typeNameOf(
                      processingEnv.getTypeUtils(),
                      processingEnv.getElementUtils(),
                      narrowest,
                      narrowestMember.getReturnType(),
                      (DeclaredType) spec.asType(),
                      implPackage(spec)))
              .addJavadoc(wording.vocabulary() + " declaration only; not invocable.\n")
              .addStatement(
                  "throw new $T($S)", UnsupportedOperationException.class, wording.message())
              .build());
    }
  }

  /** What a marker stub says it declares: in its javadoc, and in the exception a call throws. */
  private record StubWording(String vocabulary, String message) {}

  /**
   * The wording of the stub for a group of same-named markers, by what they declare. A flatten
   * marker never shares a method with a rename or a bridge ({@link #validateSpecMethods} refuses
   * the combination), so its vocabulary stands alone; a rename and a bridge on one method, and an
   * {@code @Unmapped} and a {@code @ReadOnly} a mix-in shares between tiers, are one stub each.
   */
  private StubWording stubWording(TypeElement spec, List<ExecutableElement> group) {
    boolean rename = group.stream().anyMatch(m -> m.getAnnotation(MapField.class) != null);
    boolean bridge = group.stream().anyMatch(m -> m.getAnnotation(OptionalBridge.class) != null);
    boolean unmapped = group.stream().anyMatch(m -> m.getAnnotation(Unmapped.class) != null);
    boolean readOnly = group.stream().anyMatch(m -> isReadOnlyMarker(spec, m));
    if (group.stream().anyMatch(MappingProcessor::isFlattenMarker)) {
      return new StubWording(
          "Flatten", "@Flatten markers declare flattened components and are not invocable");
    }
    if (unmapped && readOnly) {
      return new StubWording(
          "Unmapped and ReadOnly",
          "@Unmapped and @ReadOnly markers declare accessors the mapping leaves out or only"
              + " reads, and are not invocable");
    }
    if (unmapped) {
      return new StubWording(
          "Unmapped",
          "@Unmapped markers declare accessors the mapping leaves out and are not invocable");
    }
    if (readOnly) {
      return new StubWording(
          "ReadOnly",
          "@ReadOnly markers declare properties the mapping only reads and are not invocable");
    }
    if (rename && bridge) {
      return new StubWording(
          "Rename and bridge",
          "@MapField and @OptionalBridge methods declare correspondences and are not invocable");
    }
    return rename
        ? new StubWording("Rename", "@MapField methods declare renames and are not invocable")
        : new StubWording(
            "Bridge", "@OptionalBridge markers declare bridges and are not invocable");
  }

  /**
   * One member the generated Impl will declare, described for the collision sweep: its name and
   * parameter types, compared against spec methods by erased signature.
   */
  private record EmittedMember(String name, List<TypeMirror> params) {
    static EmittedMember of(String name, TypeMirror... params) {
      return new EmittedMember(name, List.of(params));
    }
  }

  /**
   * A generic Impl also declares its static factory — the {@code instance()} singleton accessor
   * when it has no abstract leaves, the {@code of(...)} constructor when element-mapped; a spec
   * method with that erased signature would clash with or shadow it in the generated file, so every
   * record tier reserves it alongside its own members.
   */
  private List<EmittedMember> reserveFactoryIfGeneric(TypeElement spec, List<EmittedMember> base) {
    if (spec.getTypeParameters().isEmpty()) {
      return base;
    }
    List<EmittedMember> all = new ArrayList<>(base);
    List<ExecutableElement> leaves = abstractLeaves(spec);
    if (leaves.isEmpty()) {
      all.add(EmittedMember.of("instance"));
    } else {
      all.add(
          EmittedMember.of(
              "of",
              leaves.stream().map(leaf -> memberTypeIn(spec, leaf)).toArray(TypeMirror[]::new)));
    }
    return all;
  }

  /**
   * Rejects spec methods that are override-equivalent (JLS 8.4.2: name plus erased parameter types)
   * to a member the Impl emits for this tier. Without the check, a colliding {@code default} is
   * silently overridden by the generated method — the user's logic never runs on {@code INSTANCE} —
   * or, with a different return type, the generated file fails javac with no diagnostic pointing at
   * the spec. Static and private spec methods are not inherited by the Impl, so they can never
   * collide; overloads with a different erased signature stay legal, and each tier reserves only
   * the members it emits, so a helper named after another tier's member (say {@code patch} on a
   * full mapping) stays legal too. The {@code hkj$ifPresent} guard needs no reservation: its {@code
   * $} name is out of reach of ordinary spec methods.
   */
  private boolean checkNoEmittedCollisions(
      TypeElement spec, String tier, List<EmittedMember> emitted) {
    for (ExecutableElement method : specMembers(spec)) {
      if (method.getModifiers().contains(Modifier.STATIC)
          || method.getModifiers().contains(Modifier.PRIVATE)) {
        continue;
      }
      for (EmittedMember member : emitted) {
        if (!overrideEquivalent(spec, method, member)) {
          continue;
        }
        Diagnostics.error(
            processingEnv.getMessager(),
            method,
            TAG,
            "'"
                + methodSignature(spec, method)
                + "'"
                + inheritedNote(method, spec)
                + " collides with the '"
                + member.name()
                + "' member the generated "
                + implClassName(spec).simpleName()
                + " emits for this tier ("
                + tier
                + ").",
            "The generated Impl declares an override-equivalent '"
                + member.name()
                + "', so this method is either silently overridden (its logic never runs on"
                + " INSTANCE) or fails the generated file's compile with a raw javac error.",
            "Rename the method, or remove it and rely on the generated '"
                + member.name()
                + "'; to customise how a component maps, declare a ValidatedPrism leaf default"
                + " named after it.");
        return false;
      }
    }
    return true;
  }

  /**
   * Override-equivalence (JLS 8.4.2) against a member that does not exist yet: same name and same
   * erased parameter types.
   */
  private boolean overrideEquivalent(
      TypeElement spec, ExecutableElement method, EmittedMember member) {
    if (!method.getSimpleName().contentEquals(member.name())
        || method.getParameters().size() != member.params().size()) {
      return false;
    }
    Types types = processingEnv.getTypeUtils();
    // Under the spec, as the members it is compared against are: an inherited 'build(D)' erases
    // to 'build(Object)' where it is declared, which collides with nothing, and the generated
    // Impl then declares a second 'build' the author never sees until javac rejects their file.
    List<? extends TypeMirror> specParams = memberSignatureIn(spec, method).getParameterTypes();
    for (int i = 0; i < member.params().size(); i++) {
      TypeMirror specParam = specParams.get(i);
      // An unresolved parameter type, inherited from a class file naming a type missing from the
      // classpath, matches everything under javac's isSameType; treat it as no collision rather
      // than report a spurious one.
      if (specParam.getKind() == TypeKind.ERROR
          || !types.isSameType(types.erasure(specParam), types.erasure(member.params().get(i)))) {
        return false;
      }
    }
    return true;
  }

  /**
   * Renders a spec method as {@code name(SimpleParamType, ...)} for the collision diagnostic, under
   * the spec: an inherited member named as declared would print a type variable the author's own
   * file never mentions.
   */
  private String methodSignature(TypeElement spec, ExecutableElement method) {
    StringJoiner params = new StringJoiner(", ", "(", ")");
    for (TypeMirror parameter : memberSignatureIn(spec, method).getParameterTypes()) {
      params.add(parameterTypeName(parameter));
    }
    return method.getSimpleName() + params.toString();
  }

  /**
   * The compact display name of a parameter type: the element's simple name for declared types, so
   * packages, type arguments and type-use annotations never clutter the diagnostic; any other shape
   * renders as the shared diagnostic name, which keeps annotations out the same way.
   */
  private static String parameterTypeName(TypeMirror type) {
    return type instanceof DeclaredType declared
        ? declared.asElement().getSimpleName().toString()
        : ProcessorUtils.simpleTypeName(type);
  }

  void writeFile(TypeElement spec, String packageName, TypeSpec impl) {
    if (GeneratedNames.write(
        processingEnv,
        spec,
        TAG,
        JavaFile.builder(packageName, impl)
            .addFileComment("Generated by hkj-processor. Do not edit.")
            .build(),
        "rename the spec '" + spec.getSimpleName() + "', whose Impl takes its name",
        "Nested specs join their enclosing simple names, so two specs can collide on one Impl"
            + " name, for example Outer.Inner and OuterInner, and another processor may write a"
            + " class of that name too.")) {
      writeIndexEntry(spec);
    }
  }

  /**
   * Indexes a spec for the compilations that will depend on this one: every {@code MappingSpec}
   * pair (an {@code UpdateSpec} has no parse, so nothing nests it), when the index is in use here
   * (see {@code MappingIndexes.IndexUse}). Written after the Impl, so an entry never describes an
   * Impl that failed to write.
   *
   * <p>A spec declaring both supertypes never reaches this, having been refused before either tier
   * emitted anything, so the {@code MappingSpec} test alone settles it. An entry written for one by
   * an earlier release is registered unusable downstream rather than offered for nesting; see
   * {@link #register}.
   */
  private void writeIndexEntry(TypeElement spec) {
    if (findMappingSpec(spec) == null
        || !(MappingIndexes.indexUse(processingEnv, spec)
            instanceof MappingIndexes.IndexUse.Usable)) {
      return;
    }
    GeneratedNames.write(
        processingEnv,
        spec,
        TAG,
        JavaFile.builder(MappingIndexes.INDEX_PACKAGE, MappingIndexes.entry(spec, GENERATED))
            .addFileComment("Generated by hkj-processor. Do not edit.")
            .build(),
        "rename the spec whose name contains '$'",
        "An index entry is named after the spec's canonical name with '$' for each dot, so a spec"
            + " whose own name carries a '$', which the language reserves for generated code, can"
            + " share an entry with another spec.");
  }

  /** The direct {@code MappingSpec<Domain, Wire>} supertype, or null if none. */
  static DeclaredType findMappingSpec(TypeElement spec) {
    for (TypeMirror iface : spec.getInterfaces()) {
      // Superinterface mirrors are always declared (or error) types, both DeclaredType.
      DeclaredType declared = (DeclaredType) iface;
      if (((TypeElement) declared.asElement()).getQualifiedName().contentEquals(MAPPING_SPEC)) {
        return declared;
      }
    }
    return null;
  }

  /** The direct {@code UpdateSpec<Domain, Wire>} supertype, or null if none. */
  static DeclaredType findUpdateSpec(TypeElement spec) {
    for (TypeMirror iface : spec.getInterfaces()) {
      DeclaredType declared = (DeclaredType) iface;
      if (((TypeElement) declared.asElement()).getQualifiedName().contentEquals(UPDATE_SPEC)) {
        return declared;
      }
    }
    return null;
  }

  private static TypeElement asRecord(TypeMirror mirror) {
    // A DeclaredType's element is always a TypeElement.
    if (mirror instanceof DeclaredType declared) {
      TypeElement type = (TypeElement) declared.asElement();
      if (type.getKind() == ElementKind.RECORD) {
        return type;
      }
    }
    return null;
  }

  private static TypeElement asSealed(TypeMirror mirror) {
    if (mirror instanceof DeclaredType declared) {
      TypeElement type = (TypeElement) declared.asElement();
      if (type.getKind() == ElementKind.INTERFACE
          && type.getModifiers().contains(Modifier.SEALED)) {
        return type;
      }
    }
    return null;
  }

  /** A concrete (non-abstract, non-record, non-enum) class: a candidate bean-shaped wire. */
  private static TypeElement asBean(TypeMirror mirror) {
    if (mirror instanceof DeclaredType declared) {
      TypeElement type = (TypeElement) declared.asElement();
      if (type.getKind() == ElementKind.CLASS && !type.getModifiers().contains(Modifier.ABSTRACT)) {
        return type;
      }
    }
    return null;
  }

  /** The domain must be a record (or a sealed interface, handled earlier); a bean domain is not. */
  private void reportUnsupportedDomain(TypeElement spec, TypeMirror domainArg) {
    if (asBean(domainArg) != null) {
      Diagnostics.error(
          processingEnv.getMessager(),
          spec,
          TAG,
          "the domain type argument '"
              + ProcessorUtils.qualifiedTypeName(domainArg)
              + "' is a bean-shaped class, which this mapper does not support on the domain side.",
          "parse assembles the domain through its canonical constructor, so the domain must be a"
              + " record (or a sealed interface of records); only the wire may be bean-shaped.",
          "Use a record or sealed interface for the domain, mapping the bean as the wire instead.");
      return;
    }
    Diagnostics.error(
        processingEnv.getMessager(),
        spec,
        TAG,
        "the MappingSpec type arguments of '"
            + spec.getSimpleName()
            + "' must both be records, or both sealed interfaces.",
        "Records map component-wise; sealed hierarchies map by dispatching over their permitted"
            + " subtype pairs; a record domain may also map to a bean-shaped wire.",
        Diagnostics.fixAtJavaLevel(
            processingEnv.getSourceVersion(),
            "Use two record types, two sealed interface types, or a record domain with a bean"
                + " wire."));
  }

  /** The wire (against a record domain) must be a record or a bean-shaped class. */
  private void reportUnsupportedWire(TypeElement spec, TypeMirror wireArg) {
    Diagnostics.error(
        processingEnv.getMessager(),
        spec,
        TAG,
        "the wire type argument '"
            + ProcessorUtils.qualifiedTypeName(wireArg)
            + "' is neither a record nor a bean-shaped class.",
        "A record domain maps to a record wire (component-wise) or to a bean-shaped wire read"
            + " through getters and written through setters or a builder.",
        "Use a record, or a concrete bean class, for the wire.");
  }

  private TypeMirror containerElement(TypeMirror mirror, String rawName) {
    if (mirror instanceof DeclaredType declared
        && ((TypeElement) declared.asElement()).getQualifiedName().contentEquals(rawName)
        && declared.getTypeArguments().size() == 1) {
      return declared.getTypeArguments().getFirst();
    }
    return null;
  }

  /** The mirror as a {@code java.util.Map} declared type (raw or parameterised), else null. */
  private static DeclaredType asMapType(TypeMirror mirror) {
    if (mirror instanceof DeclaredType declared
        && ((TypeElement) declared.asElement()).getQualifiedName().contentEquals("java.util.Map")) {
      return declared;
    }
    return null;
  }

  /**
   * Whether a declared type carries a wildcard argument that capture conversion would replace with
   * a fresh variable. The enclosing link counts: {@code Outer<? extends Number>.Inner<String>}
   * captures on the {@code Outer} half even though {@code Inner} writes no wildcard of its own, so
   * the walk follows {@code getEnclosingType} as {@code ProcessorUtils.firstRawIn} does for raw. An
   * absent or static enclosing type is a {@code NoType}, which ends the walk. Only the type's own
   * arguments are read, not theirs: a wildcard nested inside one is never captured.
   */
  private static boolean hasWildcardArgument(DeclaredType declared) {
    if (declared.getTypeArguments().stream().anyMatch(t -> t.getKind() == TypeKind.WILDCARD)) {
      return true;
    }
    return declared.getEnclosingType() instanceof DeclaredType enclosing
        && hasWildcardArgument(enclosing);
  }

  private static List<String> wireNames(List<? extends RecordComponentElement> comps) {
    return comps.stream().map(c -> c.getSimpleName().toString()).toList();
  }
}
