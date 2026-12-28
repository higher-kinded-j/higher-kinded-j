// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.optics.processing;

import com.palantir.javapoet.AnnotationSpec;
import com.palantir.javapoet.ArrayTypeName;
import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.ParameterizedTypeName;
import com.palantir.javapoet.TypeName;
import com.palantir.javapoet.TypeVariableName;
import com.palantir.javapoet.WildcardTypeName;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import javax.annotation.processing.ProcessingEnvironment;
import javax.lang.model.element.Element;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.RecordComponentElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.TypeParameterElement;
import javax.lang.model.type.ArrayType;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.type.TypeVariable;
import javax.lang.model.util.Elements;
import javax.lang.model.util.Types;
import org.higherkindedj.optics.processing.MappingProcessor.Candidates;
import org.higherkindedj.optics.processing.MappingProcessor.Need;
import org.higherkindedj.optics.processing.MappingProcessor.RegisteredSpec;
import org.higherkindedj.optics.processing.MappingProcessor.Surface;
import org.higherkindedj.optics.processing.internal.Diagnostics;
import org.higherkindedj.optics.processing.internal.WrittenType;
import org.higherkindedj.optics.processing.util.ProcessorUtils;

/**
 * Resolves the mapping spec a pair goes through where one is nested, and writes the call that nests
 * it. A mapping's component and a merge's fill both ask here, so the two choose a spec by one rule,
 * and compose an element-mapped one the same way. Where the pair is nested, and how a diagnostic
 * speaks of it, is the {@link Site}'s.
 *
 * @param env the processing environment, which diagnostics are reported to
 * @param user the spec doing the nesting: a mapping spec, or a merge interface
 * @param registry the specs a pair resolves among
 * @param site where in {@code user} the pair is nested
 */
record SpecNesting(
    ProcessingEnvironment env, TypeElement user, List<RegisteredSpec> registry, Site site) {

  /**
   * How many times a composition may come back to a spec with its largest pair yet before it counts
   * as endless. The first few are composed, since a leaf on the using spec or a spec for exactly
   * the pair can end a growing recursion some levels down. Each one more can double the work, where
   * another leaf of the spec takes the growing pair apart.
   */
  private static final int GROWTHS_ALLOWED = 5;

  /**
   * How many types a pair may be written with where it is larger than those its spec was composed
   * for already. A leaf that names its variable several times multiplies the pair on each return,
   * so a few of them write more than memory holds.
   */
  private static final int LARGEST_RETURN = 100;

  SpecNesting {
    registry = List.copyOf(registry);
  }

  /**
   * Where a pair is nested, a mapping's component or a merge's fill: how a diagnostic names the
   * place, and the leaf the using spec has there or could declare. The wire side of a merge's pair
   * is its source's component, and the domain side its target's.
   */
  interface Site {

    /** The element a diagnostic is reported at. */
    Element at();

    /** The annotation a diagnostic opens with. */
    String tag();

    /** The place as a diagnostic names it, quoted: {@code field 'x'}. */
    String subject();

    /** What the place is, for the reason a pair resolves to one spec: {@code component}. */
    String kind();

    /**
     * Where the components hold the pair's two sides, which a call's type witness is named from.
     */
    PairSites sides();

    /** The call to the leaf the using spec has here for exactly the pair, or empty. */
    Optional<CodeBlock> leafCall(TypeMirror wireType, TypeMirror domainType);

    /**
     * Whether the using spec has a leaf for the component already, over whatever pair. One offered
     * here takes its place, since the two share a name.
     */
    boolean hasLeaf();

    /**
     * Whether a leaf on the using spec can stand in here, so that a fix line may offer one. One can
     * wherever a generic spec covers the pair, so a refusal over a composition offers it unasked.
     */
    boolean takesLeaf();

    /**
     * The leaf over the pair, quoted, for a line that offers it in passing; abstract where {@code
     * open} says no body could convert the pair. Asked, as the two below are, only of a site that
     * {@link #takesLeaf}.
     */
    String leaf(TypeMirror wireType, TypeMirror domainType, boolean open);

    /** The instruction to add a leaf that delegates to a spec, up to "delegating to". */
    String addDelegatingLeaf(TypeMirror wireType, TypeMirror domainType);

    /**
     * The instruction to declare the leaf over the pair on the using spec, in place of the method
     * it has for the component where it has one.
     */
    String declareLeaf(TypeMirror wireType, TypeMirror domainType, boolean open);
  }

  /**
   * How a nested pair resolved: {@code accessor}, the prism a leg calls, null where no spec serves
   * the pair; {@code built}, the one a build leg calls, which differs only where a mapping that
   * builds and parses nests a spec with two halves, whose parse half {@code accessor} then is; and
   * {@code nested}, the spec nested where the mapping builds and parses, which decides whether that
   * mapping has two halves too, null at any other site. {@code witnessed} are the types the prism's
   * type witnesses write out, which a merge reads to suppress a deprecation they name, and to
   * refuse a type its Impl cannot name. {@code reported} says a refusal was reported instead: an
   * ambiguous pair, or an element-mapped spec that maps itself or has an element pair nothing maps.
   */
  record PrismResolution(
      CodeBlock accessor,
      CodeBlock built,
      RegisteredSpec nested,
      List<TypeMirror> witnessed,
      boolean reported) {
    static final PrismResolution NONE = new PrismResolution(null, null, null, List.of(), false);
    static final PrismResolution REPORTED = new PrismResolution(null, null, null, List.of(), true);

    PrismResolution {
      witnessed = List.copyOf(witnessed);
    }

    /** One prism for both directions, nesting no spec that decides the mapping's tier. */
    static PrismResolution of(CodeBlock prism, List<? extends TypeMirror> witnessed) {
      return new PrismResolution(prism, prism, null, List.copyOf(witnessed), false);
    }

    /**
     * The same resolution, recording {@code spec} as the one nested where the mapping builds and
     * parses.
     */
    PrismResolution nesting(RegisteredSpec spec) {
      return new PrismResolution(accessor, built, spec, witnessed, reported);
    }
  }

  /**
   * A generic spec instantiated for a pair, its variables bound as the pair binds them: composed
   * from a prism for each of its leaves where it is element-mapped, and with none where it is
   * threaded.
   */
  private record Composition(
      RegisteredSpec match,
      DeclaredType instantiated,
      List<ExecutableElement> leaves,
      TypeMirror wireType,
      TypeMirror domainType) {

    Composition {
      leaves = List.copyOf(leaves);
    }

    /**
     * Whether a leaf on the using spec named after the component may supply the element prism: with
     * several leaves, one name cannot say which of them it stands in for.
     */
    boolean takesElementLeaf() {
      return leaves.size() == 1;
    }

    /** The pair {@code leaf} converts, wire first, with the spec's variables bound. */
    List<? extends TypeMirror> elementPair(Types types, ExecutableElement leaf) {
      return ((DeclaredType) ProcessorUtils.returnTypeIn(types, instantiated, leaf))
          .getTypeArguments();
    }

    /**
     * Whether a leaf over the whole pair is abstract. Its body converts each element pair through
     * the composition it builds, so it has none only where an element pair names a type variable,
     * which no body could convert; a variable the elements leave alone passes through the
     * composition's witness.
     */
    boolean open(Types types) {
      return leaves.stream()
          .map(leaf -> elementPair(types, leaf))
          .anyMatch(pair -> MappingProcessor.opensAbstractLeaf(pair.getFirst(), pair.getLast()));
    }

    /** Whether this composes the same spec as {@code other}. */
    boolean sameSpec(Composition other) {
      return match.spec().equals(other.match().spec());
    }

    /** How many types the instantiated spec is written with. */
    long size() {
      return WrittenType.partsOf(instantiated)
          .filter(part -> part.getKind() != TypeKind.NONE)
          .count();
    }

    /** The spec's Impl with its type witness, as a fix line spells a call on it. */
    String impl() {
      return match.impl().canonicalName()
          + instantiated.getTypeArguments().stream()
              .map(ProcessorUtils::qualifiedTypeName)
              .collect(Collectors.joining(", ", ".<", ">"));
    }
  }

  /**
   * Resolves the prism carrying a (wireType -> domainType) correspondence through a single mapping
   * spec for the pair that serves the site's direction, {@code need}, through the surface its
   * generated Impl exposes: {@code asValidatedPrism()} for a full mapping, or the one half a
   * one-directional mapping has. More than one candidate spec is reported as an error.
   *
   * <p>A leaf the using spec has for the whole pair wins, and its caller has looked for one first,
   * so by the time a spec is consulted there is none.
   */
  PrismResolution resolve(TypeMirror wireType, TypeMirror domainType, Need need) {
    return resolve(wireType, domainType, need, List.of(), this::siteNames);
  }

  /**
   * {@link #resolve(TypeMirror, TypeMirror, Need)} for the whole pair, or for an element pair of
   * the last of {@code path}, the element-mapped specs being composed, outermost first. {@code
   * names} is the pair as the Impl names it, asked for only where a generic spec maps it.
   */
  private PrismResolution resolve(
      TypeMirror wireType,
      TypeMirror domainType,
      Need need,
      List<Composition> path,
      Supplier<PairNames> names) {
    Types types = env.getTypeUtils();
    Candidates candidates =
        MappingProcessor.servingCandidates(types, user, registry, wireType, domainType, need);
    if (candidates.chosen().isEmpty()) {
      return PrismResolution.NONE;
    }
    if (candidates.chosen().size() > 1) {
      reportAmbiguous(candidates, wireType, domainType, need, path);
      return PrismResolution.REPORTED;
    }
    noteDisplaced(candidates, wireType, domainType, need, path);
    RegisteredSpec match = candidates.chosen().getFirst();
    // Where the mapping builds and parses, the spec it nests decides whether it has two halves.
    RegisteredSpec decides = need == Need.BOTH ? match : null;
    if (!match.generic()) {
      return match.surface() == Surface.HALVES && need == Need.BOTH
          ? new PrismResolution(
              match.nestingPrism(Need.PARSE),
              match.nestingPrism(Need.BUILD),
              match,
              List.of(),
              false)
          : PrismResolution.of(match.nestingPrism(need), List.of()).nesting(decides);
    }
    Composition composition = composition(match, wireType, domainType);
    Map<String, TypeName> witnesses = witnesses(composition, names.get());
    PrismResolution resolved =
        composition.leaves().isEmpty()
            ? PrismResolution.of(
                CodeBlock.of(
                    "$T.<$L>instance().asValidatedPrism()", match.impl(), typeWitness(witnesses)),
                composition.instantiated().getTypeArguments())
            : compose(composition, witnesses, path);
    return resolved.reported() ? resolved : resolved.nesting(decides);
  }

  /** {@code match}, a generic spec that covers the pair, instantiated for it. */
  private Composition composition(
      RegisteredSpec match, TypeMirror wireType, TypeMirror domainType) {
    Types types = env.getTypeUtils();
    // The spec covers the pair, so its variables are bound to arguments their bounds admit.
    Map<Element, TypeMirror> bindings =
        MappingProcessor.threadedBindings(types, user, match, domainType, wireType).orElseThrow();
    return new Composition(
        match,
        types.getDeclaredType(
            match.spec(),
            match.spec().getTypeParameters().stream()
                .map(bindings::get)
                .toArray(TypeMirror[]::new)),
        MappingProcessor.abstractLeaves(env, match.spec()),
        wireType,
        domainType);
  }

  /**
   * How many of one spec's compositions, outermost first, are larger than all those before them.
   */
  private static long growths(List<Composition> returns) {
    List<Long> sizes = returns.stream().map(Composition::size).toList();
    return IntStream.range(1, sizes.size())
        .filter(i -> sizes.get(i) > Collections.max(sizes.subList(0, i)))
        .count();
  }

  /**
   * Composes an element-mapped nested call, {@code XImpl.<A, ...>of(prism, ...)}, then {@code
   * asValidatedPrism()}: the spec's type witness, written from {@code witnesses}, and one prism per
   * abstract leaf under the use site's bindings. A single-leaf spec's element pair may resolve
   * through a leaf on the using spec named after the component (the container-leaf convention
   * generalised); any pair may resolve through another registered mapping, itself composed where it
   * is element-mapped.
   */
  private PrismResolution compose(
      Composition composition, Map<String, TypeName> witnesses, List<Composition> path) {
    Types types = env.getTypeUtils();
    List<Composition> within = Stream.concat(path.stream(), Stream.of(composition)).toList();
    // A self-covering element mapping re-enters composition for the same instantiated spec; the
    // instantiated type carries both sides, so one isSameType catches the cycle before it
    // overflows the stack, while a legitimately shrinking recursion (Page<Page<T>>) never repeats.
    // The sizes are compared first, since javac's isSameType doubles its work with every level two
    // types share before they differ.
    if (path.stream()
        .anyMatch(
            seen ->
                seen.size() == composition.size()
                    && types.isSameType(seen.instantiated(), composition.instantiated()))) {
      reportSelfCovering(composition, within, "returns to the pair " + pair(composition) + ".");
      return PrismResolution.REPORTED;
    }
    // One whose leaf wraps its own variable (Nest<T> over Nest<Box<T>>) never repeats either, but
    // its pair keeps growing past every one before it.
    List<Composition> returns = within.stream().filter(composition::sameSpec).toList();
    long growths = growths(returns);
    if (growths > GROWTHS_ALLOWED || growths > 0 && composition.size() > LARGEST_RETURN) {
      Composition first = returns.getFirst();
      reportSelfCovering(
          first,
          within.subList(0, within.indexOf(first) + 1),
          "for the pair " + pair(first) + " comes back to it with a larger pair every time.");
      return PrismResolution.REPORTED;
    }
    List<CodeBlock> prisms = new ArrayList<>();
    List<TypeMirror> witnessed = new ArrayList<>(composition.instantiated().getTypeArguments());
    for (ExecutableElement leaf : composition.leaves()) {
      List<? extends TypeMirror> pair = composition.elementPair(types, leaf);
      TypeMirror elementWire = pair.getFirst();
      TypeMirror elementDomain = pair.getLast();
      Optional<CodeBlock> declared =
          composition.takesElementLeaf()
              ? site.leafCall(elementWire, elementDomain)
              : Optional.empty();
      if (declared.isPresent()) {
        prisms.add(declared.get());
        continue;
      }
      // The element prism goes into of(...), which takes a whole ValidatedPrism, so it needs both
      // directions whatever the site nesting the outer mapping does.
      PrismResolution element =
          resolve(
              elementWire,
              elementDomain,
              Need.ELEMENT,
              within,
              () -> elementNames(composition.match(), leaf, witnesses));
      if (element.reported()) {
        return element;
      }
      if (element.accessor() == null) {
        reportNoElementMapping(composition, leaf, elementWire, elementDomain, within);
        return PrismResolution.REPORTED;
      }
      prisms.add(element.accessor());
      witnessed.addAll(element.witnessed());
    }
    return PrismResolution.of(
        CodeBlock.of(
            "$T.<$L>of($L).asValidatedPrism()",
            composition.match().impl(),
            typeWitness(witnesses),
            CodeBlock.join(prisms, ", ")),
        witnessed);
  }

  /**
   * Whether a leaf the using spec declares for the component is read for the pair {@code path}
   * leads to: the whole pair, or the element pair of a spec that takes one there, unless a
   * composition around it is {@link #shared}. A fix line offers no other, since following it would
   * change nothing, or take another pair's prism away.
   */
  private boolean readsLeaf(List<Composition> path) {
    return site.takesLeaf()
        && (path.isEmpty() || path.getLast().takesElementLeaf() && shared(path).isEmpty());
  }

  /**
   * The outermost of {@code path} with several leaves, where the using spec has a leaf for the
   * component already. That one leaf cannot supply two of them, so another in its place, over a
   * pair further in, could take the first pair's prism away.
   */
  private Optional<Composition> shared(List<Composition> path) {
    return path.stream()
        .filter(composition -> !composition.takesElementLeaf())
        .findFirst()
        .filter(composition -> site.hasLeaf());
  }

  /**
   * The composition of {@code path} whose whole pair a fix line offers a leaf over: the {@link
   * #shared} one, and otherwise the innermost the using spec may declare one over, which the
   * outermost always is.
   */
  private Composition replaceable(List<Composition> path) {
    return shared(path).orElseGet(() -> innermostReplaceable(path));
  }

  private static Composition innermostReplaceable(List<Composition> path) {
    for (int index = path.size() - 1; index > 0; index--) {
      if (path.get(index - 1).takesElementLeaf()) {
        return path.get(index);
      }
    }
    return path.getFirst();
  }

  private void reportAmbiguous(
      Candidates candidates,
      TypeMirror wireType,
      TypeMirror domainType,
      Need need,
      List<Composition> path) {
    String settle = candidates.settle(domainType, wireType);
    Diagnostics.error(
        env.getMessager(),
        site.at(),
        site.tag(),
        site.subject() + " matches more than one mapping spec: " + candidates.names() + ".",
        "A nested "
            + site.kind()
            + " resolves to the single spec mapping ("
            + ProcessorUtils.qualifiedTypeName(domainType)
            + ", "
            + ProcessorUtils.qualifiedTypeName(wireType)
            + "); with several, the choice would be arbitrary.",
        readsLeaf(path)
            ? site.addDelegatingLeaf(wireType, domainType)
                + " delegating to the spec you want"
                // two duplicates are concrete, and the INSTANCE of either needs no spelling
                + (candidates.allGeneric()
                    ? ", returning " + delegations(candidates.chosen(), need, domainType, wireType)
                    : "")
                + ", or "
                + settle
            : ProcessorUtils.capitalise(settle));
  }

  /** Notes the classpath specs the chosen one displaced, being local or the more specific. */
  private void noteDisplaced(
      Candidates candidates,
      TypeMirror wireType,
      TypeMirror domainType,
      Need need,
      List<Composition> path) {
    // a leaf offered here delegates to a candidate, so it has a body
    Optional<String> delegate =
        readsLeaf(path)
            ? Optional.of(
                "Keep it, or delegate explicitly with the leaf "
                    + site.leaf(wireType, domainType, false))
            : Optional.empty();
    MappingProcessor.noteShadowed(
        env,
        site.at(),
        site.tag(),
        site.subject(),
        delegate
            .map(offer -> offer + " if the classpath spec is the one meant.")
            .orElse(
                "Keep it, or remove the spec in this compilation if the classpath spec is the one"
                    + " meant."),
        candidates);
    notePassedOver(
        delegate
            .map(
                offer ->
                    offer
                        + ", returning "
                        + delegations(candidates.passedOver(), need, domainType, wireType)
                        + ", if a less specific spec is the one meant.")
            .orElse("Keep it, or declare the spec you mean in this compilation."),
        candidates);
  }

  /**
   * Notes, once per use site, that a classpath spec was preferred to the less specific classpath
   * specs that also cover the pair ({@link Candidates#mostSpecific}). A dependency added to the
   * classpath can make the choice, so the note says which spec it displaced.
   */
  private void notePassedOver(String fix, Candidates candidates) {
    if (candidates.passedOver().isEmpty()) {
      return;
    }
    Diagnostics.note(
        env.getMessager(),
        site.at(),
        site.tag(),
        site.subject()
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

  /**
   * Refuses a composition with no end, whose spec {@code composition} is met again as {@code again}
   * says. The leaf that breaks the cycle is over the {@link #replaceable} pair of {@code within},
   * the compositions leading to it.
   */
  private void reportSelfCovering(Composition composition, List<Composition> within, String again) {
    Composition broken = replaceable(within);
    Diagnostics.error(
        env.getMessager(),
        site.at(),
        site.tag(),
        site.subject()
            + " nests the element-mapped '"
            + composition.match().describe()
            + "', which maps itself: resolving its leaf "
            + again,
        "An of(...) composition needs a prism for every leaf; a self-covering element mapping"
            + " would need its own prism as that input, so the composition never terminates.",
        site.declareLeaf(
                broken.wireType(),
                broken.domainType(),
                MappingProcessor.opensAbstractLeaf(broken.wireType(), broken.domainType()))
            + ", which breaks the cycle, or map the element with a non-recursive spec.");
  }

  /** A composition's pair as a message names it, the domain first. */
  private static String pair(Composition composition) {
    return "("
        + ProcessorUtils.qualifiedTypeName(composition.domainType())
        + ", "
        + ProcessorUtils.qualifiedTypeName(composition.wireType())
        + ")";
  }

  /**
   * Refuses a composition whose {@code leaf} nothing supplies, offering both ways to supply it.
   *
   * <p>A leaf on the using spec, named after the component, serves only a single-leaf mapping.
   * Where the mapping has several, the leaf offered is over the whole pair and builds the
   * composition itself, and no spec is offered, since the other leaves may want theirs too. It is
   * over a whole pair too where a composition around it is {@link #shared}. A spec is offered only
   * where one can serve ({@link MappingProcessor#offersSpec}) and no spec of this compilation maps
   * the pair already, since a second would make the pair ambiguous, where one declared here takes
   * precedence over a dependency's.
   */
  private void reportNoElementMapping(
      Composition composition,
      ExecutableElement leaf,
      TypeMirror elementWire,
      TypeMirror elementDomain,
      List<Composition> within) {
    Types types = env.getTypeUtils();
    boolean single = composition.takesElementLeaf();
    boolean specOffered =
        single
            && registry.stream()
                .noneMatch(
                    r ->
                        r.local()
                            && !r.serves(Need.ELEMENT)
                            && MappingProcessor.covers(types, user, r, elementDomain, elementWire))
            && MappingProcessor.offersSpec(env, user, registry, elementDomain, elementWire);
    Diagnostics.error(
        env.getMessager(),
        site.at(),
        site.tag(),
        site.subject()
            + " nests the element-mapped '"
            + composition.match().describe()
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
                    + composition.match().describe()
                    + "' has "
                    + composition.leaves().size()
                    + " leaves, and a leaf on this spec named after the component can stand in"
                    + " only for a single-leaf mapping, so each prism must come from another"
                    + " mapping,")
            + MappingProcessor.declarationSites(env, user)
            + "."
            + shared(within)
                .filter(outer -> single)
                .map(
                    outer ->
                        " One leaf named after the component cannot supply every leaf of '"
                            + outer.match().describe()
                            + "', so a leaf on this spec has to be over that mapping's whole pair.")
                .orElse("")
            + MappingProcessor.unusableSpecHint(
                env,
                user,
                registry,
                elementWire,
                elementDomain,
                Need.ELEMENT,
                Need.ELEMENT.wholePurpose()),
        (single && shared(within).isEmpty()
                ? site.declareLeaf(
                    elementWire,
                    elementDomain,
                    MappingProcessor.opensAbstractLeaf(elementWire, elementDomain))
                : declareComposing(replaceable(within)))
            + (specOffered
                ? ", or map "
                    + ProcessorUtils.qualifiedTypeName(elementWire)
                    + " to "
                    + ProcessorUtils.qualifiedTypeName(elementDomain)
                    + " with its own @GenerateMapping spec."
                : "."));
  }

  /** The instruction to declare the leaf over a composition's whole pair, which builds it. */
  private String declareComposing(Composition composition) {
    boolean open = composition.open(env.getTypeUtils());
    return site.declareLeaf(composition.wireType(), composition.domainType(), open)
        // an abstract leaf has no body to return from; the caller's of(...) takes it
        + (open ? "" : ", returning " + compositionCall(composition));
  }

  /** Whether a registered spec is element-mapped: generic, with abstract leaves. */
  private boolean elementMapped(RegisteredSpec spec) {
    return spec.generic() && !MappingProcessor.abstractLeaves(env, spec.spec()).isEmpty();
  }

  /**
   * What a leaf delegating to one of {@code specs}, which all cover the pair, returns, quoted and
   * joined by "or": a concrete or threaded spec's call ({@link #delegatingCall}), or an
   * element-mapped spec's composition ({@link #compositionCall}).
   */
  private String delegations(
      List<RegisteredSpec> specs, Need need, TypeMirror domainType, TypeMirror wireType) {
    return specs.stream()
        .map(
            spec ->
                elementMapped(spec)
                    ? compositionCall(composition(spec, wireType, domainType))
                    : "'" + delegatingCall(spec, need, domainType, wireType) + "'")
        .collect(Collectors.joining(" or "));
  }

  /**
   * How a leaf delegating to {@code spec} at a use site calls its Impl, as a fix line spells it:
   * the surface a concrete spec exposes to {@code need}, and on a threaded spec the type witness a
   * chained call needs. Asked of a spec that covers the pair, and never of an element-mapped one,
   * which {@link #compositionCall} spells.
   */
  private String delegatingCall(
      RegisteredSpec spec, Need need, TypeMirror domainType, TypeMirror wireType) {
    return spec.generic()
        ? composition(spec, wireType, domainType).impl() + "instance().asValidatedPrism()"
        : spec.nestingPrism(need).toString();
  }

  /**
   * An element-mapped spec's {@code of(...)}, quoted, with the type witness written: the prisms
   * spelt where the registry maps every element pair through a single spec, and otherwise one prism
   * per leaf in the order the leaves take.
   */
  private String compositionCall(Composition composition) {
    List<Optional<String>> prisms =
        composition.leaves().stream()
            .map(leaf -> composition.elementPair(env.getTypeUtils(), leaf))
            .map(pair -> elementCall(pair.getFirst(), pair.getLast()))
            .toList();
    String call = composition.impl() + "of(";
    return prisms.stream().allMatch(Optional::isPresent)
        ? "'"
            + call
            + prisms.stream().map(Optional::orElseThrow).collect(Collectors.joining(", "))
            + ").asValidatedPrism()'"
        : "'"
            + call
            + "...).asValidatedPrism()' with one ValidatedPrism per leaf, in the order "
            + composition.leaves().stream()
                .map(leaf -> "'" + leaf.getSimpleName() + "'")
                .collect(Collectors.joining(", "));
  }

  /**
   * The call a fix line spells for an element pair, or empty where no single concrete or threaded
   * spec maps it.
   */
  private Optional<String> elementCall(TypeMirror elementWire, TypeMirror elementDomain) {
    Types types = env.getTypeUtils();
    List<RegisteredSpec> mapping =
        Candidates.nearest(
                types,
                registry.stream()
                    .filter(r -> r.serves(Need.ELEMENT) && !elementMapped(r))
                    .filter(
                        r -> MappingProcessor.covers(types, user, r, elementDomain, elementWire))
                    .toList())
            .chosen();
    return mapping.size() == 1
        ? Optional.of(delegatingCall(mapping.getFirst(), Need.ELEMENT, elementDomain, elementWire))
        : Optional.empty();
  }

  /**
   * The type witness a nested call on a generic spec's Impl writes, its variables in declaration
   * order. Written for {@code of(...)} as for {@code instance()}, since a variable no leaf's types
   * name is one javac cannot infer from the prisms, and the chained call gives it no target type.
   */
  private static CodeBlock typeWitness(Map<String, TypeName> witnesses) {
    return witnesses.values().stream()
        .map(name -> CodeBlock.of("$T", name))
        .collect(CodeBlock.joining(", "));
  }

  /**
   * Where the record components of the using spec hold a nested pair's two sides: each component,
   * read under the record as the using spec instantiates it, and the place of the side within it. A
   * side lies in no component on a bean wire or in a sealed variant, and a merge's sides are its
   * target's and its source's components.
   */
  record PairSites(Optional<ComponentSite> domain, Optional<ComponentSite> wire) {

    /** A pair no component holds, whose binding is all there is to name it from. */
    static final PairSites NONE = new PairSites(Optional.empty(), Optional.empty());

    /**
     * The whole of {@code domainOwner}'s component named {@code domainName}, and of {@code
     * wireOwner}'s named {@code wireName}; either is absent where its owner is no record or has no
     * such component.
     */
    static PairSites of(
        DeclaredType domainOwner, String domainName, DeclaredType wireOwner, String wireName) {
      return new PairSites(
          ComponentSite.of(domainOwner, domainName), ComponentSite.of(wireOwner, wireName));
    }

    /**
     * The pair a container on both sides lifts, held as its type argument at {@code index}: a
     * {@code Map}'s value is its second.
     */
    PairSites lifted(int index) {
      return new PairSites(
          domain.map(site -> site.argument(index)), wire.map(site -> site.argument(index)));
    }

    /** The pair an Optional bridge converts: the value the domain's {@code Optional} holds. */
    PairSites bridged() {
      return new PairSites(domain.map(site -> site.argument(0)), wire);
    }
  }

  /**
   * One side of {@link PairSites}: a record component, read under its owner, and the type arguments
   * leading to the side from the component's type, outermost first, none where it is the whole
   * component. The place is kept rather than searched for, since two parts of one type may differ
   * only in their annotations, which no comparison of types reads: the key and the value of a
   * {@code Map<Box<X>, Box<@Nullable X>>}.
   */
  record ComponentSite(
      DeclaredType owner, RecordComponentElement component, List<Integer> arguments) {

    ComponentSite {
      arguments = List.copyOf(arguments);
    }

    static Optional<ComponentSite> of(DeclaredType owner, String name) {
      return Optional.ofNullable(MappingProcessor.asRecord(owner))
          .flatMap(record -> Optional.ofNullable(MappingProcessor.componentNamed(record, name)))
          .map(component -> new ComponentSite(owner, component, List.of()));
    }

    private ComponentSite argument(int index) {
      return new ComponentSite(
          owner, component, Stream.concat(arguments.stream(), Stream.of(index)).toList());
    }

    /**
     * The side's type as the Impl names it, part for part as the component's declaration wrote it.
     */
    private TypeName named(Types types, Elements elements, String implPackage) {
      TypeName name =
          ProcessorUtils.typeNameOf(
              types,
              elements,
              MappingProcessor.componentType(types, owner, component),
              component.asType(),
              owner,
              implPackage);
      for (int index : arguments) {
        // Each step is into a container that lifts or bridges, so the type is parameterised.
        TypeName argument = ((ParameterizedTypeName) name).typeArguments().get(index);
        // A bridge reads an Optional<? extends Box<X>> as holding a Box<X>.
        name =
            argument instanceof WildcardTypeName wildcard
                ? wildcard.upperBounds().getFirst()
                : argument;
      }
      return name;
    }
  }

  /**
   * A pair's two sides as the Impl names them, each annotated as its declaration wrote it, and
   * absent where nothing the Impl can read declares it.
   */
  private record PairNames(Optional<TypeName> domain, Optional<TypeName> wire) {}

  /** The whole pair's names, from the components holding it. */
  private PairNames siteNames() {
    Types types = env.getTypeUtils();
    Elements elements = env.getElementUtils();
    String implPackage = MappingProcessor.implPackage(user);
    PairSites sites = site.sides();
    return new PairNames(
        sites.domain().map(side -> side.named(types, elements, implPackage)),
        sites.wire().map(side -> side.named(types, elements, implPackage)));
  }

  /**
   * The names of the element pair {@code leaf} converts: its type as {@code spec} declares it, with
   * {@code witnesses} in place of the spec's variables.
   */
  private PairNames elementNames(
      RegisteredSpec spec, ExecutableElement leaf, Map<String, TypeName> witnesses) {
    Types types = env.getTypeUtils();
    DeclaredType declared = (DeclaredType) spec.spec().asType();
    // An abstract leaf returns a ValidatedPrism<Wire, Domain>.
    ParameterizedTypeName prism =
        (ParameterizedTypeName)
            ProcessorUtils.typeNameOf(
                types,
                env.getElementUtils(),
                ProcessorUtils.returnTypeIn(types, declared, leaf),
                leaf.getReturnType(),
                declared,
                MappingProcessor.implPackage(user));
    return new PairNames(
        Optional.of(substituted(prism.typeArguments().getLast(), witnesses)),
        Optional.of(substituted(prism.typeArguments().getFirst(), witnesses)));
  }

  /**
   * {@code name} with what each type variable stands for in its place, keeping what is written on
   * the variable's use. A variable of the leaf's own, on a spec refused for declaring one, stands
   * for nothing and is left as it is.
   */
  private static TypeName substituted(TypeName name, Map<String, TypeName> variables) {
    return switch (name) {
      case TypeVariableName variable ->
          asUsed(variables.getOrDefault(variable.name(), variable), variable.annotations());
      case ArrayTypeName array ->
          ArrayTypeName.of(substituted(array.componentType(), variables))
              .annotated(array.annotations());
      case ParameterizedTypeName generic -> {
        List<TypeName> arguments =
            generic.typeArguments().stream()
                .map(argument -> substituted(argument, variables))
                .toList();
        ParameterizedTypeName enclosing = generic.enclosingType();
        // The raw type carries what is written on the whole, and a nested class is named afresh.
        yield enclosing == null
            ? ParameterizedTypeName.get(generic.rawType(), arguments.toArray(new TypeName[0]))
            : ((ParameterizedTypeName) substituted(enclosing, variables))
                .nestedClass(generic.rawType().simpleName(), arguments)
                .annotated(generic.annotations());
      }
      // Only an enclosing type can hold one: a pair a generic spec covers has no wildcard argument.
      // Annotations on the wildcard itself are not kept, since javapoet writes none.
      case WildcardTypeName wildcard ->
          wildcard.lowerBounds().isEmpty()
              ? WildcardTypeName.subtypeOf(
                  substituted(wildcard.upperBounds().getFirst(), variables))
              : WildcardTypeName.supertypeOf(
                  substituted(wildcard.lowerBounds().getFirst(), variables));
      default -> name;
    };
  }

  /**
   * {@code name}, what a type variable stands for, as a use of the variable carrying {@code
   * written} reads: it takes those annotations too, in place of its own of the same type. One that
   * speaks of {@code null} decides, so a {@code @NonNull T} over a {@code @Nullable X} is a
   * {@code @NonNull X}, and one that says nothing leaves {@code name}'s own nullness to count.
   */
  private static TypeName asUsed(TypeName name, List<AnnotationSpec> written) {
    if (written.isEmpty()) {
      return name;
    }
    boolean decides = written.stream().anyMatch(NullableAnnotations::annotatesNullness);
    Set<TypeName> replaced = written.stream().map(AnnotationSpec::type).collect(Collectors.toSet());
    Stream<AnnotationSpec> kept =
        name.annotations().stream()
            .filter(annotation -> !replaced.contains(annotation.type()))
            .filter(annotation -> !decides || !NullableAnnotations.annotatesNullness(annotation));
    // Written whole: javapoet's type variable takes the annotations it is given in place of its
    // own, where its other names add them.
    return bare(name).annotated(Stream.concat(kept, written.stream()).toList());
  }

  /**
   * {@code name} without the annotations on it. What is written on a class it is nested in stays,
   * which javapoet's own {@code withoutAnnotations} takes from a {@link ClassName} too.
   */
  private static TypeName bare(TypeName name) {
    return switch (name) {
      case ClassName nested when nested.enclosingClassName() != null ->
          nested.enclosingClassName().nestedClass(nested.simpleName());
      case ParameterizedTypeName generic when generic.enclosingType() == null ->
          ParameterizedTypeName.get(
              (ClassName) bare(generic.rawType()),
              generic.typeArguments().toArray(new TypeName[0]));
      default -> name.withoutAnnotations();
    };
  }

  /**
   * What a generic spec's variables stand for in the type witness of a nested call, by name, in
   * declaration order.
   *
   * <p>Unification binds each variable from the use site's type, which was read under the using
   * spec's instantiation, and reading a record component that way drops what its declaration wrote
   * on a type variable's use: {@code Box<@Nullable T> box} under {@code Outer<String>} reads as
   * {@code Box<String>}, and the witness would claim a non-null element. So each variable takes the
   * name at its place in the pair's own names, from the registered spec's domain, or, for a
   * variable the domain does not name, as an element-mapped spec's wire element, from its wire. A
   * variable neither reaches, as where a bean's property is the pair's wire, keeps its binding's
   * name.
   */
  private Map<String, TypeName> witnesses(Composition composition, PairNames names) {
    RegisteredSpec match = composition.match();
    Map<Element, TypeName> named = new HashMap<>();
    names.domain().ifPresent(domain -> collectWitnesses(match.domain(), domain, named));
    names.wire().ifPresent(wire -> collectWitnesses(match.wire(), wire, named));
    List<? extends TypeParameterElement> variables = match.spec().getTypeParameters();
    List<? extends TypeMirror> bindings = composition.instantiated().getTypeArguments();
    Map<String, TypeName> witnesses = new LinkedHashMap<>();
    for (int index = 0; index < variables.size(); index++) {
      TypeMirror binding = bindings.get(index);
      witnesses.put(
          variables.get(index).getSimpleName().toString(),
          Optional.ofNullable(named.get(variables.get(index)))
              .orElseGet(
                  () ->
                      ProcessorUtils.typeNameOf(
                          env.getTypeUtils(),
                          env.getElementUtils(),
                          binding,
                          MappingProcessor.implPackage(user))));
    }
    return witnesses;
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
}
