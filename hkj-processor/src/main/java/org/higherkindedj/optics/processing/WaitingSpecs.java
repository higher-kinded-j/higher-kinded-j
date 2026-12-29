// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.optics.processing;

import com.palantir.javapoet.ClassName;
import java.util.ArrayDeque;
import java.util.Collections;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import javax.annotation.processing.Messager;
import javax.annotation.processing.ProcessingEnvironment;
import javax.annotation.processing.RoundEnvironment;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.ArrayType;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.util.ElementFilter;
import javax.lang.model.util.Elements;
import org.higherkindedj.optics.annotations.MapField;
import org.higherkindedj.optics.annotations.MapKey;
import org.higherkindedj.optics.processing.internal.Diagnostics;
import org.higherkindedj.optics.processing.internal.HiddenTypes;
import org.higherkindedj.optics.processing.internal.TypeKey;
import org.higherkindedj.optics.processing.internal.WrittenType;
import org.higherkindedj.optics.processing.util.ProcessorUtils;

/**
 * The mapping and merge specs that wait for a later annotation-processing round.
 *
 * <p>A type another processor generates does not exist yet in the round that writes it. javac hands
 * the processor an error type in its place, and an error type passes every check classification
 * makes: {@code Types.isSameType} is true for it, and its element reads as a class. Classified in
 * that round, a valid spec is refused for a reason that is not true, or given an Impl built against
 * the placeholder, which stops compiling once the real type is written. So a spec whose
 * classification would read an unresolved type waits, and so does a spec naming the domain or wire
 * type of a mapping that waits for such a type, since resolving its nesting without that mapping
 * could name another spec or none. javac supplies a generated type in the round after the one that
 * writes it, and each round asks again. The Impl of another spec is waited for too, but holds no
 * other spec back, as what nests it is known (see {@link #among}).
 *
 * <p>A constant such a type declares is missing in that round too. Set as the value of a {@code
 * MapField} or {@code MapKey}, as {@code @MapField(to = Names.FULL)} does, it reaches the processor
 * as javac's mark for a value it could not resolve (see {@link ProcessorUtils#unresolvedMark}), and
 * reading the annotation's member through its proxy throws, which stops javac. So a mapping spec
 * also waits while one of the two, on a method of the spec or of an interface it extends, sets such
 * a mark; a merge spec's own methods carry neither, and a merge nesting such a mapping waits with
 * it. Every interface is read for this, whatever file the compiler says it came from: both take a
 * {@code String}, which a class file holds as a plain value, so a mark found is a source one, even
 * in an interface the compiler cannot place.
 *
 * <p>A spec is classified only once it holds no mark. Every member whose value the processor reads
 * through a proxy is declared on the spec or an interface it extends, each of which is read here,
 * and that is what keeps those reads safe: a read of another spec's member would need that spec
 * checked too.
 *
 * <p>Only a declaration in source makes a spec wait for a type. A type a later round can supply is
 * named from source; a dependency's class file naming a type missing from the classpath is a broken
 * dependency no round repairs. An interface declared in source is read even where the spec reaches
 * it only through a class file, as its clauses can bind the type variable of a mix-in whose methods
 * the spec inherits. In Gradle's incremental build a type of this compilation is read from a class
 * file too, the generated types it names deleted, so a domain, wire or parent interface that names
 * one no longer holds a spec back there. What a wire bean inherits, and its builder, are the
 * exception, as the accessors read there would be left out unsaid (see {@link Reach#bean}). A class
 * file still names the types a spec nests through, though, so its record components, its permitted
 * subtypes and a wire bean's properties count towards the specs a blocked mapping holds back (see
 * {@link Waits}). A spec still waiting when processing ends generates nothing. What it waits for is
 * a source reference, which javac reports as {@code cannot find symbol}, so it reports nothing
 * more, but for two it does report (see {@link #reportUnwritten}): a type a class file names, of
 * which javac may say nothing, and another spec's Impl, of which javac says only that it cannot be
 * found. Which file a type was read from is the compiler's to say (see {@link
 * ProcessorUtils#compiledFromSource}); a type it cannot place is read as a class file. A spec's own
 * declaration is read whatever the compiler says, the spec Gradle's incremental build hands over by
 * name as well as one met in source, so the spec still waits for a type it names itself, and for a
 * blocked spec it nests through a record component, a permitted subtype or a wire bean's property.
 *
 * <p>A type a round has brought is the exception, as javac may never resolve one that a class file
 * of this compilation named before a round wrote it, even where a declaration in source names it
 * (see {@link HiddenTypes}), so the spec would wait for ever. The spec stops waiting for another
 * spec's Impl once a round has brought it (see {@link #bring}), and is classified against the
 * placeholder instead, as a spec is against a generated type named only by a record, a bean's
 * property or a mix-in read from a class file. Any other type javac hides is one classification
 * cannot do without: read against the placeholder, the spec would be refused for a reason that is
 * not true. So the spec does not wait for it, and is refused, saying what javac hides and why (see
 * {@link #refusedHidden}), unless its processor was first called after the round that brought the
 * type, where it waits as for a missing class (see {@link HiddenTypes}).
 *
 * <p>The mapping and merge specs a compilation has met are kept here for both processors ({@link
 * #meetMappings}, {@link #meetMerges}), each recording both kinds every round: {@link
 * MergeProcessor} is first invoked only in a round carrying a {@code GenerateMerge}, and a merge
 * still has to see the mapping specs of every round before it, whether processed or waiting, as a
 * mapping spec has to tell a merge's Impl it names from a type another processor writes, whichever
 * processor runs first.
 */
final class WaitingSpecs {

  /**
   * The {@code @GenerateMapping} interfaces each compilation has met, in the order met. Keyed
   * weakly by the compilation's {@link Elements}, the one utility a build tool hands every
   * processor unwrapped, and holding keys only, so a finished compilation is never kept reachable.
   */
  private static final Map<Elements, Set<TypeKey>> MAPPING_SPECS = new WeakHashMap<>();

  /**
   * The {@code @GenerateMerge} interfaces each compilation has met, kept as the mapping ones are.
   */
  private static final Map<Elements, Set<TypeKey>> MERGE_SPECS = new WeakHashMap<>();

  /** The types each compilation's rounds have brought as root elements, kept as the specs are. */
  private static final Map<Elements, Set<ImplName>> BROUGHT = new WeakHashMap<>();

  /**
   * The annotations whose values the mapping processor reads through a proxy: each takes one {@code
   * String} and goes on a method. An annotation with members it comes to read that way belongs here
   * too, or a constant a later round writes stops javac there.
   */
  private static final Set<String> VALUED =
      Set.of(MapField.class.getCanonicalName(), MapKey.class.getCanonicalName());

  private WaitingSpecs() {}

  /**
   * A generated Impl, by the module and package it is written into and its simple name: the parts
   * an unresolved name has to agree with before it is taken for one. A root type a round brings is
   * kept by the same parts (see {@link #bring}).
   */
  private record ImplName(String module, String packageName, String simpleName) {

    static ImplName of(Elements elements, TypeElement spec) {
      var impl = MappingProcessor.implClassName(spec);
      return new ImplName(TypeKey.moduleOf(elements, spec), impl.packageName(), impl.simpleName());
    }

    /** This Impl by its module and simple name, as a name imported from another package is left. */
    Simple simple() {
      return new Simple(module, simpleName);
    }

    /** An Impl's module and simple name, without its package. */
    record Simple(String module, String simpleName) {}
  }

  /**
   * An unresolved name a spec waits for, read as the Impl it would be, and whether the source wrote
   * it qualified. One written simple may have been imported from another package, which javac does
   * not keep.
   */
  private record Awaited(ImplName name, boolean qualified) {

    /**
     * Whether it may stand for {@code impl}: by its whole name, or its simple one if unqualified.
     */
    boolean standsFor(ImplName impl) {
      return name.equals(impl) || (!qualified && name.simple().equals(impl.simple()));
    }
  }

  /**
   * The interfaces among a round's annotated elements, the only declarations a spec can be. One of
   * another kind is refused where it stands, having nothing to wait for. Nor is a spec javac hides
   * among them (see {@link #refuseHiddenSpecs}): javac finds such a type by name in no later round.
   */
  static List<TypeKey> interfaces(Elements elements, Set<? extends Element> annotated) {
    return annotated.stream()
        .filter(element -> element.getKind() == ElementKind.INTERFACE)
        .filter(element -> !HiddenTypes.hidden(element))
        .map(element -> TypeKey.of(elements, element))
        .toList();
  }

  /**
   * Refuses each spec among a round's annotated interfaces that javac hides from the processors
   * (see {@link HiddenTypes}): one another processor writes, which a class file names. A round
   * brought each, so one whose own type reads as an error type is such a one. javac shows none of
   * its methods or supertypes, which say what the Impl maps, and finds it by name in no later
   * round. It is named in full, as javac gives it no position.
   *
   * @param messager where the refusals go
   * @param tag the annotation the specs carry, as a refusal names it
   * @param annotated the round's elements carrying that annotation
   */
  static void refuseHiddenSpecs(Messager messager, String tag, Set<? extends Element> annotated) {
    ElementFilter.typesIn(annotated).stream()
        .filter(spec -> spec.getKind() == ElementKind.INTERFACE)
        .filter(HiddenTypes::hidden)
        .forEach(
            spec ->
                Diagnostics.error(
                    messager,
                    spec,
                    tag,
                    "the Impl of '"
                        + spec.getQualifiedName()
                        + "' cannot be generated in this compilation.",
                    HiddenTypes.why("none of its supertypes or methods"),
                    HiddenTypes.fix("the spec", spec)));
  }

  /**
   * Records the {@code @GenerateMapping} interfaces a round brings, and answers every one the
   * compilation has met, whichever processor met it first.
   */
  static List<TypeElement> meetMappings(Elements elements, Set<? extends Element> annotated) {
    return meet(MAPPING_SPECS, elements, annotated);
  }

  /**
   * Records the {@code @GenerateMerge} interfaces a round brings, and answers every one the
   * compilation has met.
   */
  static List<TypeElement> meetMerges(Elements elements, Set<? extends Element> annotated) {
    return meet(MERGE_SPECS, elements, annotated);
  }

  /**
   * Records the types a round brings as its root elements, each Impl written in the round before
   * among them. Each processor records them before it asks which specs wait. javac may not resolve
   * such an Impl even so, where a class file of this compilation named it before a round wrote it,
   * as in Gradle's incremental build, so no spec waits for an Impl a round has brought (see {@link
   * #writtenImpls}). Nor does one wait for any other type a round has brought that javac still
   * hides: classified against javac's placeholder for it, the spec would be refused for a reason
   * that is not true, so it is refused for the true one (see {@link #refusedHidden}).
   */
  static void bring(Elements elements, RoundEnvironment roundEnv) {
    List<ImplName> roots =
        ElementFilter.typesIn(roundEnv.getRootElements()).stream()
            .map(
                type ->
                    new ImplName(
                        TypeKey.moduleOf(elements, type),
                        elements.getPackageOf(type).getQualifiedName().toString(),
                        type.getSimpleName().toString()))
            .toList();
    synchronized (BROUGHT) {
      BROUGHT.computeIfAbsent(elements, compilation -> new HashSet<>()).addAll(roots);
    }
  }

  /** The Impls of every spec the compilation has met, mapping and merge. */
  private static Set<ImplName> metImpls(Elements elements) {
    return Stream.concat(met(MAPPING_SPECS, elements), met(MERGE_SPECS, elements))
        .map(spec -> ImplName.of(elements, spec))
        .collect(Collectors.toUnmodifiableSet());
  }

  /** The types the compilation's rounds have brought as roots (see {@link #bring}). */
  private static Set<ImplName> brought(Elements elements) {
    synchronized (BROUGHT) {
      return Set.copyOf(BROUGHT.getOrDefault(elements, Set.of()));
    }
  }

  /** Those of {@code impls} among {@code brought}, the types a round has brought. */
  private static Set<ImplName> writtenImpls(Set<ImplName> impls, Set<ImplName> brought) {
    return impls.stream().filter(brought::contains).collect(Collectors.toUnmodifiableSet());
  }

  private static List<TypeElement> meet(
      Map<Elements, Set<TypeKey>> specs, Elements elements, Set<? extends Element> annotated) {
    List<TypeKey> round = interfaces(elements, annotated);
    synchronized (specs) {
      specs.computeIfAbsent(elements, compilation -> new LinkedHashSet<>()).addAll(round);
    }
    return met(specs, elements).toList();
  }

  private static Stream<TypeElement> met(Map<Elements, Set<TypeKey>> specs, Elements elements) {
    List<TypeKey> met;
    synchronized (specs) {
      met = List.copyOf(specs.getOrDefault(elements, Set.of()));
    }
    return met.stream().map(key -> key.in(elements));
  }

  /**
   * The specs that wait this round, those of them blocked from the registry, and the hidden types
   * each spec reads (see {@link Waits}). A spec is blocked where its classification would read an
   * unresolved type declared in source, other than another spec's Impl, and then, until none joins,
   * where it names the domain or wire type of a mapping spec that is blocked. Specs and the types
   * they name are told apart by {@link TypeKey}, so a same-named type in another module neither
   * holds a spec back nor lets it through. A merge spec is never nested, so only a mapping spec
   * passes its blocking on.
   *
   * <p>A type javac hides though a round has brought it (see {@link HiddenTypes}) makes no spec
   * wait, as no round shows it. A spec whose classification would read one is refused in the round
   * that brings the type (see {@link #refusedHidden}), and no spec nests it. It neither waits nor
   * blocks, whatever else it reads: no later round would let it generate, and a spec waiting for
   * its Impl, which never comes, would keep it waiting, unrefused, until the rounds end.
   *
   * <p>A spec's static and private methods are not read, nor are those of an interface it extends:
   * the Impl does not inherit them, so classification never reads what they name.
   *
   * <p>The Impl a spec is generated as never counts as unresolved for that spec, since no round
   * writes it before the spec is generated: a spec naming its own would otherwise wait for itself.
   * The Impl of any other spec does, as classification would read it as any type at all: a
   * component of that type would be copied into a {@code String} one, and a leaf over it taken for
   * a leaf over another type, so the generated Impl would not compile where the processor would
   * otherwise refuse the spec. The spec waits for the round after the one that writes that Impl,
   * and no longer, even where javac still cannot resolve it then (see {@link #bring}). It is not
   * blocked, though, so a spec it shares a type with does not wait with it, nor does one nesting
   * it, which would otherwise wait for each other when it names theirs. An Impl is recognised by
   * the module and package the name resolves to where it is written, so a same-named type another
   * processor writes into another package still blocks; a name javac left unqualified, as it leaves
   * one imported from another package, is also matched by its simple name.
   */
  static Waits among(
      ProcessingEnvironment env, List<TypeElement> mappingSpecs, List<TypeElement> mergeSpecs) {
    Elements elements = env.getElementUtils();
    Set<ImplName> impls = metImpls(elements);
    Map<TypeKey, Reach> reaches =
        reachesOf(env, mappingSpecs, mergeSpecs, impls, brought(elements));
    Map<TypeKey, List<TypeElement>> hidden = new LinkedHashMap<>();
    reaches.forEach(
        (key, reach) -> {
          if (!reach.hidden.isEmpty()) {
            hidden.put(key, List.copyOf(reach.hidden));
          }
        });
    reaches.keySet().removeAll(hidden.keySet());
    Map<TypeKey, Set<TypeKey>> pairs = pairsOf(elements, mappingSpecs);
    Set<TypeKey> blocked =
        reaches.entrySet().stream()
            .filter(entry -> entry.getValue().blocked)
            .map(Map.Entry::getKey)
            .collect(Collectors.toCollection(LinkedHashSet::new));
    List<TypeKey> joining;
    do {
      Set<TypeKey> blockedPairs =
          blocked.stream()
              .flatMap(key -> pairs.getOrDefault(key, Set.of()).stream())
              .collect(Collectors.toSet());
      joining =
          reaches.entrySet().stream()
              .filter(entry -> !blocked.contains(entry.getKey()))
              .filter(entry -> !Collections.disjoint(entry.getValue().names, blockedPairs))
              .map(Map.Entry::getKey)
              .toList();
      blocked.addAll(joining);
    } while (!joining.isEmpty());
    Set<TypeKey> waiting = new LinkedHashSet<>(blocked);
    reaches.forEach(
        (key, reach) -> {
          if (reach.unresolved) {
            waiting.add(key);
          }
        });
    return new Waits(waiting, blocked, hidden);
  }

  /**
   * The specs that wait this round, and those of them that no spec may nest this round.
   *
   * @param waiting every spec that waits, which a later round classifies and generates
   * @param blocked those waiting for a type or a constant, or naming the domain or wire type of a
   *     mapping spec that does, which do not register for nesting, as what they nest may still
   *     change. A spec waiting only for other specs' Impls registers, its pair being known, so a
   *     spec nesting it is generated now, naming its Impl, which a later round writes. Its surface
   *     is read then against javac's placeholder for the Impl it waits for, as it was before it
   *     waited for one.
   * @param hidden the types javac hides (see {@link HiddenTypes}) that each spec's classification
   *     would read, in the order met, by spec, for each spec reading any. Such a spec neither waits
   *     nor blocks, and is refused (see {@link #refusedHidden}); no spec nests it, as it gets no
   *     Impl, and it registers only so that a spec whose nesting fails for want of it can name it.
   */
  record Waits(Set<TypeKey> waiting, Set<TypeKey> blocked, Map<TypeKey, List<TypeElement>> hidden) {

    Waits {
      waiting = Set.copyOf(waiting);
      blocked = Set.copyOf(blocked);
      hidden =
          hidden.entrySet().stream()
              .collect(
                  Collectors.toUnmodifiableMap(
                      Map.Entry::getKey, entry -> List.copyOf(entry.getValue())));
    }
  }

  /**
   * Refuses a spec whose classification would read a type javac hides from the processors though a
   * round brought it (see {@link HiddenTypes}): its domain, its wire, a merge's source or target,
   * an interface it extends, or a type one of those or the spec names in source. Classified against
   * javac's placeholder, which shows neither supertypes nor methods and passes for any type, the
   * spec would be refused for a reason that is not true, or given an Impl that does not compile.
   * Each hidden type is reported with the spec named in full, as one Gradle hands over by name is
   * read from its class file, which gives it no position.
   *
   * @param messager where the refusal goes
   * @param tag the annotation the spec carries, as the refusal names it
   * @param elements the compilation's element utilities
   * @param spec a spec that does not wait
   * @param waits the round's waits, as {@link #among} answered them
   * @return true where the spec is refused, and is not to be classified
   */
  static boolean refusedHidden(
      Messager messager, String tag, Elements elements, TypeElement spec, Waits waits) {
    List<TypeElement> hidden = waits.hidden().getOrDefault(TypeKey.of(elements, spec), List.of());
    for (TypeElement type : hidden) {
      Diagnostics.error(
          messager,
          spec,
          tag,
          "the Impl of '" + spec.getQualifiedName() + "' cannot be generated in this compilation.",
          "The spec names, or reads through a type it names, '"
              + type.getQualifiedName()
              + "', and javac shows annotation processors none of its supertypes or methods. "
              + HiddenTypes.BECAUSE,
          HiddenTypes.fix("the spec", type));
    }
    return !hidden.isEmpty();
  }

  /**
   * Reports each of {@code waiting}, still waiting in the last round, that javac's own errors leave
   * unexplained. One waits for a type a class file names, the spec's own or one its wire bean is
   * read through (see {@link Reach#bean}), which no round brought: where no source names that type
   * too, javac says nothing. The other names the Impl of another spec this compilation met and
   * never wrote, since that spec waited too: javac's error at the name says only that the Impl
   * cannot be found. Where that spec names this one's Impl in turn, at any remove, the specs wait
   * for each other, and the report says so.
   *
   * @param messager where the reports go
   * @param tag the annotation the waiting specs carry, as a report names it
   * @param env the processing environment
   * @param waiting the specs still waiting, each one of {@code mappingSpecs} or {@code mergeSpecs}
   * @param mappingSpecs every mapping spec the compilation has met
   * @param mergeSpecs every merge spec the compilation has met
   */
  static void reportUnwritten(
      Messager messager,
      String tag,
      ProcessingEnvironment env,
      List<TypeElement> waiting,
      List<TypeElement> mappingSpecs,
      List<TypeElement> mergeSpecs) {
    if (waiting.isEmpty()) {
      return;
    }
    Elements elements = env.getElementUtils();
    Set<ImplName> impls = metImpls(elements);
    Set<ImplName> brought = brought(elements);
    Set<ImplName> written = writtenImpls(impls, brought);
    Map<TypeKey, Reach> reaches = reachesOf(env, mappingSpecs, mergeSpecs, impls, brought);
    Map<TypeKey, List<TypeElement>> named =
        implsNamed(
            elements,
            reaches,
            Stream.concat(mappingSpecs.stream(), mergeSpecs.stream())
                .filter(spec -> !written.contains(ImplName.of(elements, spec)))
                .toList());
    Map<TypeKey, Set<TypeKey>> before = new LinkedHashMap<>();
    named.forEach(
        (key, specs) ->
            before.put(
                key,
                specs.stream()
                    .map(spec -> TypeKey.of(elements, spec))
                    .collect(Collectors.toCollection(LinkedHashSet::new))));
    for (TypeElement spec : waiting) {
      TypeKey key = TypeKey.of(elements, spec);
      reaches.get(key).missing.forEach(behind -> reportBehind(messager, tag, spec, behind));
      for (TypeElement from : named.getOrDefault(key, List.of())) {
        report(messager, tag, spec, from, waitsInTurn(before, TypeKey.of(elements, from), key));
      }
    }
  }

  /**
   * The unwritten specs whose Impl each spec waits for, by spec (see {@link #specOf}).
   *
   * @param unwritten the specs met whose Impl no round has brought
   */
  private static Map<TypeKey, List<TypeElement>> implsNamed(
      Elements elements, Map<TypeKey, Reach> reaches, List<TypeElement> unwritten) {
    Map<ImplName, List<TypeElement>> byImpl =
        unwritten.stream()
            .collect(
                Collectors.groupingBy(
                    spec -> ImplName.of(elements, spec), LinkedHashMap::new, Collectors.toList()));
    Map<ImplName.Simple, List<TypeElement>> bySimpleName =
        unwritten.stream()
            .collect(
                Collectors.groupingBy(
                    spec -> ImplName.of(elements, spec).simple(),
                    LinkedHashMap::new,
                    Collectors.toList()));
    Map<TypeKey, List<TypeElement>> named = new LinkedHashMap<>();
    reaches.forEach(
        (key, reach) ->
            named.put(
                key,
                reach.awaited.stream()
                    .flatMap(awaited -> specOf(awaited, byImpl, bySimpleName).stream())
                    .distinct()
                    .toList()));
    return named;
  }

  /**
   * The spec an awaited name stands for: the one spec whose Impl it names, or, for a name javac
   * left unqualified, as it leaves one imported from another package, the one whose Impl has that
   * simple name. A name two specs' Impls share stands for neither.
   */
  private static Optional<TypeElement> specOf(
      Awaited awaited,
      Map<ImplName, List<TypeElement>> byImpl,
      Map<ImplName.Simple, List<TypeElement>> bySimpleName) {
    return onlyOne(byImpl.getOrDefault(awaited.name(), List.of()))
        .or(
            () ->
                awaited.qualified()
                    ? Optional.empty()
                    : onlyOne(bySimpleName.getOrDefault(awaited.name().simple(), List.of())));
  }

  /** The one spec of {@code specs}, or empty where there are none or several. */
  private static Optional<TypeElement> onlyOne(List<TypeElement> specs) {
    return specs.size() == 1 ? Optional.of(specs.getFirst()) : Optional.empty();
  }

  /**
   * Reports that {@code spec} generated nothing, waiting for a type a class file names, which no
   * round brought.
   */
  private static void reportBehind(Messager messager, String tag, TypeElement spec, Behind behind) {
    Diagnostics.error(
        messager,
        spec,
        tag,
        "generated nothing for '" + spec.getQualifiedName() + "'.",
        "'"
            + behind.from().getQualifiedName()
            + "', read from a class file, names '"
            + behind.missing().getQualifiedName()
            + "', which no round this processor was called in wrote.",
        "Restore what writes it, or build from clean, where javac reports each source that names it"
            + " if nothing writes it.");
  }

  /**
   * Reports that {@code spec} generated nothing, as it names the Impl of {@code from}, which was
   * never written: {@code inTurn} where {@code from} waits for {@code spec} in turn.
   */
  private static void report(
      Messager messager, String tag, TypeElement spec, TypeElement from, boolean inTurn) {
    String name = String.join(".", ClassName.get(spec).simpleNames());
    String other = String.join(".", ClassName.get(from).simpleNames());
    String impl = MappingProcessor.implClassName(from).simpleName();
    String what =
        "generated nothing for '"
            + name
            + "', which names "
            + impl
            + ": no round wrote it, as "
            + other
            + ", the spec it is generated from, ";
    String why =
        "A spec waits for the round that writes another spec's Impl it names, since the processor"
            + " would read that Impl as any type at all before then";
    if (inTurn) {
      Diagnostics.error(
          messager,
          spec,
          tag,
          what + "cannot be generated before " + name + " is.",
          why + ", so specs naming each other's Impl wait for each other.",
          "Use the spec interface "
              + other
              + " as the type where "
              + name
              + " names "
              + impl
              + "; a method body may keep "
              + impl
              + ".");
    } else {
      Diagnostics.error(
          messager,
          spec,
          tag,
          what + "waits too, and was never generated.",
          why + ".",
          "Correct what "
              + other
              + " waits for, which javac or another of these errors names; "
              + name
              + " is then generated too.");
    }
  }

  /** Whether {@code from} names, at any remove through {@code before}, the Impl of {@code spec}. */
  private static boolean waitsInTurn(
      Map<TypeKey, Set<TypeKey>> before, TypeKey from, TypeKey spec) {
    Set<TypeKey> seen = new HashSet<>(Set.of(from));
    Deque<TypeKey> pending = new ArrayDeque<>(List.of(from));
    while (!pending.isEmpty()) {
      for (TypeKey next : before.get(pending.pop())) {
        if (next.equals(spec)) {
          return true;
        }
        if (seen.add(next)) {
          pending.add(next);
        }
      }
    }
    return false;
  }

  /** What each spec's classification reads, by spec, the mapping specs first. */
  private static Map<TypeKey, Reach> reachesOf(
      ProcessingEnvironment env,
      List<TypeElement> mappingSpecs,
      List<TypeElement> mergeSpecs,
      Set<ImplName> impls,
      Set<ImplName> brought) {
    Elements elements = env.getElementUtils();
    Map<TypeKey, Reach> reaches = new LinkedHashMap<>();
    for (TypeElement spec : mappingSpecs) {
      Reach reach = new Reach(env, ImplName.of(elements, spec), impls, brought);
      reach.declaration(spec);
      reach.values(spec);
      reach.sides(spec);
      reaches.put(TypeKey.of(elements, spec), reach);
    }
    for (TypeElement spec : mergeSpecs) {
      Reach reach = new Reach(env, ImplName.of(elements, spec), impls, brought);
      reach.declaration(spec);
      ElementFilter.methodsIn(spec.getEnclosedElements()).stream()
          .filter(WaitingSpecs::inherited)
          .forEach(
              method -> {
                reach.shape(method.getReturnType(), spec);
                method.getParameters().forEach(parameter -> reach.shape(parameter.asType(), spec));
              });
      reaches.put(TypeKey.of(elements, spec), reach);
    }
    return reaches;
  }

  /** The domain and wire types of each mapping spec, by spec: what a spec nesting it names. */
  private static Map<TypeKey, Set<TypeKey>> pairsOf(
      Elements elements, List<TypeElement> mappingSpecs) {
    Map<TypeKey, Set<TypeKey>> pairs = new LinkedHashMap<>();
    for (TypeElement spec : mappingSpecs) {
      pairs.put(
          TypeKey.of(elements, spec),
          sidesOf(spec)
              .flatMap(side -> declaredType(side).stream())
              .map(declared -> TypeKey.of(elements, declared.asElement()))
              .collect(Collectors.toCollection(LinkedHashSet::new)));
    }
    return pairs;
  }

  /** The domain and wire types a mapping spec's {@code MappingSpec} and {@code UpdateSpec} name. */
  private static Stream<TypeMirror> sidesOf(TypeElement spec) {
    return Stream.of(MappingProcessor.findMappingSpec(spec), MappingProcessor.findUpdateSpec(spec))
        .filter(Objects::nonNull)
        .flatMap(supertype -> supertype.getTypeArguments().stream());
  }

  /**
   * Whether the Impl inherits a spec's method, which is what classification reads of it: an
   * interface's static and private methods stay behind, so what they name holds no spec back.
   */
  private static boolean inherited(ExecutableElement method) {
    return Collections.disjoint(method.getModifiers(), Set.of(Modifier.STATIC, Modifier.PRIVATE));
  }

  /** A mirror as a declared type, or empty: an error type is not one, whatever it implements. */
  private static Optional<DeclaredType> declaredType(TypeMirror mirror) {
    return mirror.getKind() == TypeKind.DECLARED
        ? Optional.of((DeclaredType) mirror)
        : Optional.empty();
  }

  /**
   * A type a spec waits for that a class file names, which javac cannot find.
   *
   * @param from the type read from the class file: the spec itself where Gradle hands it over by
   *     name
   * @param missing the type javac cannot find
   */
  private record Behind(TypeElement from, TypeElement missing) {}

  /**
   * What one spec's classification reads, as far as a later round can still change it: whether any
   * of it is unresolved, the unresolved names it waits for, the types javac hides, which no round
   * can change, and every type it names, which is how a spec nesting a waiting one is found.
   */
  private static final class Reach {

    private final ProcessingEnvironment env;
    private final Elements elements;
    private final ImplName own;
    private final Set<ImplName> impls;
    private final Set<ImplName> brought;
    private final Set<ImplName> written;
    private final Set<TypeKey> names = new HashSet<>();
    private final Set<TypeKey> opened = new HashSet<>();
    private final Set<TypeKey> valued = new HashSet<>();

    /** The interfaces read from a class file that the walk over supertypes has crossed. */
    private final Set<TypeKey> crossed = new HashSet<>();

    /** The types the walk over a wire bean's supertypes, and its builder's, has read. */
    private final Set<TypeKey> climbed = new HashSet<>();

    /** Each unresolved type it waits for that a class file names, another spec's Impl aside. */
    private final Set<Behind> missing = new LinkedHashSet<>();

    /** Each unresolved type it names, read as the Impl it would be, its own Impl aside. */
    private final Set<Awaited> awaited = new LinkedHashSet<>();

    /**
     * Each type javac hides that it names (see {@link HiddenTypes}), by the top-level type a
     * processor writes, an Impl a round has brought aside.
     */
    private final Set<TypeElement> hidden = new LinkedHashSet<>();

    /**
     * Whether it names anything unresolved but its own Impl, those a round has brought and the
     * types javac hides.
     */
    private boolean unresolved;

    /**
     * Whether any of that is not another spec's Impl, or is one in the spec's own pair (see {@link
     * Waits#blocked}).
     */
    private boolean blocked;

    /** Whether the types read now are the spec's own domain and wire, as its clauses name them. */
    private boolean inSides;

    /**
     * @param env the processing environment
     * @param own the Impl the spec is generated as
     * @param impls the Impl of every spec the compilation has met
     * @param brought the types the compilation's rounds have brought as roots
     */
    Reach(ProcessingEnvironment env, ImplName own, Set<ImplName> impls, Set<ImplName> brought) {
      this.env = env;
      this.elements = env.getElementUtils();
      this.own = own;
      this.impls = impls;
      this.brought = brought;
      this.written = writtenImpls(impls, brought);
    }

    /**
     * A spec, or an interface it extends that is declared in source: its type parameters, the
     * signatures of the methods the Impl inherits (see {@link #inherited}) and every supertype
     * clause, the interfaces behind them included (see {@link #behind}).
     */
    void declaration(TypeElement type) {
      type.getTypeParameters()
          .forEach(parameter -> parameter.getBounds().forEach(bound -> type(bound, type)));
      ElementFilter.methodsIn(type.getEnclosedElements()).stream()
          .filter(WaitingSpecs::inherited)
          .forEach(this::signature);
      for (TypeMirror parent : type.getInterfaces()) {
        type(parent, type);
        behind(parent);
      }
    }

    /**
     * The interfaces behind a supertype clause, from the one it names. Declared in source, that one
     * is read as a declaration, once for this spec. Read from a class file, it holds nothing back
     * itself, as no class file's types do (see the class description), but is crossed, once, to the
     * interfaces it extends: one declared in source behind it can bind the type variable of a
     * mix-in whose methods the spec inherits. A class file crossed is kept apart from {@link
     * #opened}, so {@link #open} still names what a class-file type nests through.
     */
    private void behind(TypeMirror parent) {
      Optional<TypeElement> named =
          declaredType(parent).map(declared -> (TypeElement) declared.asElement());
      named
          .filter(this::fromSource)
          .filter(element -> opened.add(key(element)))
          .ifPresent(this::declaration);
      named
          .filter(element -> !fromSource(element))
          .filter(element -> crossed.add(key(element)))
          .ifPresent(element -> element.getInterfaces().forEach(this::behind));
    }

    /**
     * The {@code MapField} and {@code MapKey} on the methods of a mapping spec, or of an interface
     * it extends: unresolved where one sets a value javac could not resolve. Every interface the
     * type extends is read in turn, each once for this spec, from source or a class file alike.
     */
    void values(TypeElement type) {
      if (!valued.add(key(type))) {
        return;
      }
      boolean marked =
          ElementFilter.methodsIn(type.getEnclosedElements()).stream()
              .flatMap(method -> method.getAnnotationMirrors().stream())
              .filter(
                  mirror ->
                      VALUED.contains(
                          ((TypeElement) mirror.getAnnotationType().asElement())
                              .getQualifiedName()
                              .toString()))
              .flatMap(mirror -> mirror.getElementValues().values().stream())
              .anyMatch(ProcessorUtils::unresolvedMark);
      unresolved |= marked;
      blocked |= marked;
      type.getInterfaces().stream()
          .flatMap(parent -> declaredType(parent).stream())
          .forEach(parent -> values((TypeElement) parent.asElement()));
    }

    /**
     * The domain and wire types a mapping spec's clauses name, each read as {@link #shape} reads
     * it. Another spec's Impl unresolved in them blocks the spec: its pair is not known until the
     * Impl is, so it must not register for nesting, where a generic spec's use site could take it
     * for any instantiation.
     */
    void sides(TypeElement spec) {
      sidesOf(spec)
          .forEach(
              side -> {
                inSides = true;
                type(side, spec);
                inSides = false;
                open(side);
                declaredType(side)
                    .flatMap(declared -> Optional.ofNullable(MappingProcessor.asBean(declared)))
                    .ifPresent(this::bean);
              });
    }

    /**
     * A wire bean, for what its analysis reads through a class file (see {@link
     * BeanPropertyAnalyser}): the members of its supertypes, and of the builder its {@code
     * builder()} or {@code newBuilder()} returns, with that type's supertypes. A class file of this
     * source set naming a type javac cannot find there holds the spec back, as a declaration in
     * source does, since the analysis would leave out the accessors that type declares, or the
     * whole builder, and say nothing. Nothing else the bean's class file names does: a property of
     * such a type is copied, or converted, by the name it keeps, and another static method's type
     * is not read. Nor does a type argument of a supertype, which only such a property takes.
     */
    private void bean(TypeElement bean) {
      supertypes(bean);
      BeanPropertyAnalyser.builderFactories(bean)
          .forEach(
              factory -> {
                TypeMirror builder = factory.getReturnType();
                fromClassFile(builder, bean);
                declaredType(builder)
                    .ifPresent(declared -> supertypes((TypeElement) declared.asElement()));
              });
    }

    /**
     * The supertypes of a type a wire bean's analysis reads, at any remove, each once for this
     * spec. One declared in source is read as a declaration too (see {@link #open}), which reaches
     * it otherwise only where nothing between it and the bean comes from a class file. One read
     * from a class file counts the types its accessors name towards the specs a blocked mapping
     * holds back, as a record's components do (see {@link #name}).
     */
    private void supertypes(TypeElement type) {
      if (!climbed.add(key(type))) {
        return;
      }
      if (fromSource(type)) {
        open(type.asType());
      } else {
        ElementFilter.methodsIn(type.getEnclosedElements())
            .forEach(
                method -> {
                  name(method.getReturnType());
                  method.getParameters().forEach(parameter -> name(parameter.asType()));
                });
      }
      Stream.concat(Stream.of(type.getSuperclass()), type.getInterfaces().stream())
          .forEach(
              supertype -> {
                fromClassFile(supertype, type);
                declaredType(supertype)
                    .ifPresent(declared -> supertypes((TypeElement) declared.asElement()));
              });
    }

    /**
     * A type {@code from} names where a wire bean's analysis reads it: read as {@link #part} reads
     * one where javac cannot find it and {@code from} is a class file of this source set. A
     * dependency's names a type no round supplies, and one in source is read by {@link #open}.
     *
     * <p>The source set is asked for only once a type is missing: the Filer answers by looking the
     * file up in the class output, and an in-memory file manager keeps an empty one for each name
     * it is asked for.
     */
    private void fromClassFile(TypeMirror mirror, TypeElement from) {
      if (mirror.getKind() == TypeKind.ERROR
          && !fromSource(from)
          && ProcessorUtils.ofThisSourceSet(env, from)) {
        part(mirror, from);
      }
    }

    /**
     * A type classification reads, written in the declaration {@code site}: as written, then opened
     * (see {@link #open}).
     */
    void shape(TypeMirror mirror, Element site) {
      type(mirror, site);
      open(mirror);
    }

    /**
     * Opens a declared type, and its type arguments, once each. Declared in source, its record
     * components, permitted subtypes, superclass and interfaces open in turn, since nesting,
     * flattening, dispatch and bean analysis read them, and so do the types its static methods
     * return, which is where a builder comes from; the member signatures of the type and of the
     * types nested in it are read as written. Read from a class file, its record components and
     * permitted subtypes open for the types they name and nothing else, a wire bean aside (see
     * {@link #bean}). Each type opens once, so a recursive record ends.
     */
    private void open(TypeMirror mirror) {
      declaredType(mirror)
          .ifPresent(
              declared -> {
                declared.getTypeArguments().forEach(this::open);
                TypeElement element = (TypeElement) declared.asElement();
                if (!opened.add(key(element))) {
                  return;
                }
                if (fromSource(element)) {
                  element.getRecordComponents().forEach(c -> shape(c.asType(), element));
                  element.getPermittedSubclasses().forEach(subtype -> shape(subtype, element));
                  shape(element.getSuperclass(), element);
                  element.getInterfaces().forEach(parent -> shape(parent, element));
                  ElementFilter.methodsIn(element.getEnclosedElements()).stream()
                      .filter(method -> method.getModifiers().contains(Modifier.STATIC))
                      .forEach(method -> shape(method.getReturnType(), element));
                  members(element);
                } else {
                  element.getRecordComponents().forEach(component -> name(component.asType()));
                  element.getPermittedSubclasses().forEach(this::name);
                }
              });
    }

    /**
     * A class-file type's names, an array's component among them, which no unresolved part of it
     * turns into waiting.
     */
    private void name(TypeMirror mirror) {
      if (mirror instanceof ArrayType array) {
        name(array.getComponentType());
        return;
      }
      declaredType(mirror)
          .ifPresent(
              declared -> {
                names.add(key(declared.asElement()));
                declared.getTypeArguments().forEach(this::name);
                open(declared);
              });
    }

    private void members(TypeElement type) {
      ElementFilter.methodsIn(type.getEnclosedElements()).forEach(this::signature);
      ElementFilter.constructorsIn(type.getEnclosedElements()).forEach(this::signature);
      ElementFilter.typesIn(type.getEnclosedElements()).forEach(this::members);
    }

    private void signature(ExecutableElement method) {
      Element site = method.getEnclosingElement();
      method
          .getTypeParameters()
          .forEach(parameter -> parameter.getBounds().forEach(bound -> type(bound, site)));
      type(method.getReturnType(), site);
      method.getParameters().forEach(parameter -> type(parameter.asType(), site));
      method.getThrownTypes().forEach(thrown -> type(thrown, site));
    }

    /**
     * One type as written in the declaration {@code site}: unresolved if any part of it is, its
     * enclosing type included, naming every declared type in it. A part javac hides is not
     * unresolved, as no round resolves it, and is kept apart (see {@link #hidden}).
     *
     * <p>An unresolved part is not opened: what is written inside it is read once it resolves, as
     * classification would read it. Named sooner, a type written there would block the spec with a
     * blocked spec mapping that type, though the spec waits for that part alone, or, where the part
     * is its own Impl, for nothing.
     */
    private void type(TypeMirror mirror, Element site) {
      WrittenType.partsOf(mirror, part -> part.getKind() != TypeKind.ERROR)
          .forEach(part -> part(part, site));
    }

    /**
     * One part of a type written in {@code site} (see {@link WrittenType#partsOf}). One the spec
     * waits for is kept for the last round's report where a class file names it, as no source may
     * then name it for javac to report. Another spec's Impl has a report of its own.
     */
    private void part(TypeMirror part, Element site) {
      if (part.getKind() == TypeKind.ERROR) {
        Awaited name = awaitedAs(part, site);
        boolean exempt = exempt(name);
        Optional<TypeElement> hides =
            exempt ? Optional.empty() : HiddenTypes.hiding(part, this::broughtByARound);
        hides.ifPresent(hidden::add);
        if (!exempt && hides.isEmpty()) {
          unresolved = true;
          boolean impl = anImpl(name);
          blocked |= inSides || !impl;
          awaited.add(name);
          if (!impl && ProcessorUtils.readFromClassFile(elements, site)) {
            missing.add(
                new Behind((TypeElement) site, (TypeElement) ((DeclaredType) part).asElement()));
          }
        }
      } else if (part.getKind() == TypeKind.DECLARED) {
        names.add(key(((DeclaredType) part).asElement()));
      }
    }

    /**
     * Whether an unresolved name holds the spec back no more: its own Impl, which no round writes
     * first, by its simple name too where javac left it unqualified, as it leaves one imported from
     * another package; or an Impl a round has brought, which javac may then never resolve where a
     * class file named it first. An import javac reads again each round, so an Impl imported from
     * another package resolves once it is brought.
     */
    private boolean exempt(Awaited name) {
      return name.standsFor(own) || written.contains(name.name());
    }

    /** Whether a round has brought a top-level type as a root (see {@link #bring}). */
    private boolean broughtByARound(TypeElement type) {
      return brought.contains(
          new ImplName(
              TypeKey.moduleOf(elements, type),
              elements.getPackageOf(type).getQualifiedName().toString(),
              type.getSimpleName().toString()));
    }

    /** Whether an unresolved name is a spec's Impl, by its simple name where javac left it so. */
    private boolean anImpl(Awaited name) {
      return impls.stream().anyMatch(name::standsFor);
    }

    /**
     * The Impl an unresolved type would be, as its site names it. javac leaves an unresolved simple
     * name unqualified, so it is read in the site's own package, where a spec's Impl is written; a
     * qualified name is read as written. A simple name imported from another package is then read
     * in a package it is not in, which is why an unqualified name is also matched by its simple
     * name.
     */
    private Awaited awaitedAs(TypeMirror unresolved, Element site) {
      String name =
          ((TypeElement) ((DeclaredType) unresolved).asElement()).getQualifiedName().toString();
      int dot = name.lastIndexOf('.');
      return new Awaited(
          new ImplName(
              TypeKey.moduleOf(elements, site),
              dot < 0
                  ? elements.getPackageOf(site).getQualifiedName().toString()
                  : name.substring(0, dot),
              name.substring(dot + 1)),
          dot >= 0);
    }

    private TypeKey key(Element type) {
      return TypeKey.of(elements, type);
    }

    private boolean fromSource(TypeElement type) {
      return ProcessorUtils.compiledFromSource(elements, type);
    }
  }
}
