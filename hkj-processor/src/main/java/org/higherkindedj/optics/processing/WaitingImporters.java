// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.optics.processing;

import java.util.ArrayDeque;
import java.util.Collections;
import java.util.Deque;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import javax.lang.model.element.AnnotationValue;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.Name;
import javax.lang.model.element.QualifiedNameable;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.util.ElementFilter;
import javax.lang.model.util.Elements;
import javax.lang.model.util.Types;
import org.higherkindedj.optics.processing.external.SpecHierarchy;
import org.higherkindedj.optics.processing.external.SpecInterfaceAnalyser;
import org.higherkindedj.optics.processing.internal.HiddenTypes;
import org.higherkindedj.optics.processing.internal.TypeKey;
import org.higherkindedj.optics.processing.internal.WrittenType;
import org.higherkindedj.optics.processing.util.ProcessorUtils;

/**
 * Which {@code @ImportOptics} importers wait for a later round.
 *
 * <p>Another annotation processor may write, in the round an importer first appears, a type the
 * importer's generated code would name or the processor would read. Such a type does not resolve
 * until the next round. Read now, the importer would import nothing for it, refuse a copy strategy
 * the type does support, or generate a class naming a type that class cannot see. So an importer
 * waits while any of these, as declared in source, names a type that does not resolve, and is
 * looked at again in the next round:
 *
 * <ul>
 *   <li>a class literal it lists;
 *   <li>a listed class, a spec's source type and an {@code @InstanceOf} target: their supertypes,
 *       permitted subclasses, the bounds of every type parameter in scope, and the members neither
 *       static nor private, with the class literals the annotations on those members carry; their
 *       supertypes declared in source are read the same way;
 *   <li>the builder each {@code @ViaBuilder} lens rebuilds through, as the source type's {@code
 *       toBuilder} method hands it back, read the same way;
 *   <li>the importer itself: its supertypes, permitted subclasses, the bounds of every type
 *       parameter in scope, and its abstract methods with the class literals their annotations
 *       carry;
 *   <li>the supertypes of each interface an importing interface extends, itself or through another,
 *       as one of them may be what makes it a spec;
 *   <li>each interface a spec extends, itself or through another, read as the importer itself is,
 *       but of its methods only the optics the spec has from it: one declared again nearer to the
 *       spec is not, and nothing is generated from a method that is no optic.
 * </ul>
 *
 * <p>A missing type named like a class this processor generates for an importer not yet processed
 * does not count: it is written once that importer is read, so waiting for it would never end.
 * Static members are not read. To check the structure of a type the importer reads, the wait
 * follows superclass and interface links through class files to declarations in source. A class
 * file's own members do not hold the importer back. Types a spec only compares are not followed
 * through class files. A source declaration that never resolves is javac's own error.
 *
 * <p>A class literal is the exception: one an importer read from a class file lists, or sets on a
 * member, that javac could not find waits for the round that brings it, as Gradle's incremental
 * build hands over an importer whose literal another processor writes. javac then hides the type
 * (see {@link HiddenTypes}), and it is read as javac shows it. One the classpath lacks waits to the
 * end, and nothing is imported for it, as javac reports nothing for a class file. A supertype a
 * class file names is another, of a type a spec reads, but only a spec that cannot be read without
 * it waits for it, which {@link ImportOpticsProcessor} asks, as it reads specs. A supertype of a
 * type a spec only compares, what its optics are declared over or a method of its source type or of
 * a builder it rebuilds through returns, is waited for on the same terms, declared in source too
 * (see {@link #comparesUnresolved}): most specs read without it, and one may be written from a
 * spec's own generated class. And so is a type a spec's mix-in names, where the mix-in is read from
 * a class file: the spec is held for it, and refused at the end where it never came (see {@link
 * #missingFrom}).
 */
final class WaitingImporters {

  private static final String CLASS_FQN = "java.lang.Class";
  private static final String VIA_BUILDER_FQN = "org.higherkindedj.optics.annotations.ViaBuilder";
  private static final Set<Modifier> NOT_INHERITED = Set.of(Modifier.STATIC, Modifier.PRIVATE);

  private final Elements elements;
  private final Types types;
  private final Set<String> companions;
  private final Predicate<TypeMirror> hidden;

  /**
   * Creates the waiting rule for one round.
   *
   * @param elements the element utilities of the compilation
   * @param types the type utilities of the compilation
   * @param companions the classes the importers not yet processed generate, by qualified and by
   *     simple name, as a type that does not resolve yet may be written either way
   * @param hidden whether javac hides a type from the processors though a round brought it, which
   *     no later round resolves
   */
  WaitingImporters(
      Elements elements, Types types, Set<String> companions, Predicate<TypeMirror> hidden) {
    this.elements = elements;
    this.types = types;
    this.companions = Set.copyOf(companions);
    this.hidden = hidden;
  }

  /**
   * An importer as the rounds hold it: looked up afresh each round by its name, as javac attributes
   * its annotations again each round, or held as itself where javac hides it, as javac finds such a
   * type by name in no later round (see {@link HiddenTypes#hidden}).
   */
  sealed interface Key permits Named, Held {

    static Key of(Elements elements, Element importer) {
      return importer instanceof TypeElement type && HiddenTypes.hidden(type)
          ? new Held(type)
          : new Named(
              importer.getKind() == ElementKind.PACKAGE,
              TypeKey.moduleOf(elements, importer),
              // An @ImportOptics element is a package or a type, and both are qualified names.
              ((QualifiedNameable) importer).getQualifiedName().toString());
    }

    /** The importer, as the current round presents it. */
    Element in(Elements elements);
  }

  /**
   * A package or a type, by module and qualified name, since two modules compiled together may
   * declare the same name, the module's empty where the compilation has none (see {@link
   * TypeKey#moduleOf}).
   */
  record Named(boolean isPackage, String module, String name) implements Key {

    @Override
    public Element in(Elements elements) {
      Set<? extends Element> named =
          isPackage ? elements.getAllPackageElements(name) : elements.getAllTypeElements(name);
      return named.stream()
          .filter(element -> TypeKey.moduleOf(elements, element).equals(module))
          .findFirst()
          .orElseThrow();
    }
  }

  /** An importer javac hides, held as itself. */
  record Held(TypeElement importer) implements Key {

    @Override
    public Element in(Elements elements) {
      return importer;
    }
  }

  /**
   * Whether an importer names a type that does not resolve yet.
   *
   * <p>Ask {@link #missingFrom} first, and this only where that is empty. A mix-in read from a
   * class file is asked there for the types it names, and once they all resolve this may ask
   * javac's type utilities what binds the source type: they answer once for a class file, so an
   * earlier question would leave the answer short for the rest of the compilation.
   *
   * @param importer the element carrying {@code @ImportOptics}
   * @param listed the class literals its annotation lists
   * @return true where the importer should wait for a later round
   */
  boolean waits(Element importer, List<AnnotationValue> listed) {
    return listed.stream().anyMatch(this::listsUnresolved)
        || importer instanceof TypeElement type
            // The interfaces first, so that every clause on the way to the source type resolves.
            && (declaresUnresolved(type, WaitingImporters::isAbstract)
                || hierarchyUnresolved(type)
                || mixinsOf(type).anyMatch(mixin -> mixinUnresolved(type, mixin))
                || sourceTypeUnresolved(type)
                || builderUnresolved(type));
  }

  /**
   * Whether an interface may yet turn out to be a spec, or to inherit more optics: one it extends,
   * itself or through another, and declared in source, extends a type that does not resolve. A
   * class is no spec, whatever it implements.
   */
  private boolean hierarchyUnresolved(TypeElement type) {
    return type.getKind() == ElementKind.INTERFACE
        && SpecHierarchy.superInterfaces(type).stream()
            .filter(extended -> ProcessorUtils.compiledFromSource(elements, extended))
            .flatMap(WaitingImporters::lostSupertypesOf)
            .anyMatch(this::unresolved);
  }

  /**
   * Whether a type a spec compares, declared in source, or a supertype of it declared in source,
   * has a supertype that does not resolve. The type may turn out to be a subtype of another only
   * through that one, as a {@code @MatchWhen} focus has to be of the source type.
   *
   * <p>Not part of {@link #waits}: a spec that reads as things stand is not to be held for this, as
   * the supertype may be written from the class the spec generates. Ask it after both {@link
   * #missingFrom} and {@link #waits}, as it asks javac's type utilities what binds the types.
   *
   * @param importer the element carrying {@code @ImportOptics}
   * @return true where the importer is a spec that may not read before a later round
   */
  boolean comparesUnresolved(Element importer) {
    return importer instanceof TypeElement type
        && SpecHierarchy.isSpecInterface(type)
        && comparedTypes(elements, types, type)
            .flatMap(compared -> declaredInSource(compared).stream())
            .flatMap(WaitingImporters::lostSupertypesOf)
            .anyMatch(this::unresolved);
  }

  /**
   * The types a spec compares with one another, and with each type they are written from: those its
   * optics are declared over, its own and the ones it inherits, and what each method of its source
   * type returns, or of a builder a {@code @ViaBuilder} lens rebuilds through: an accessor has to
   * return the focus, and a wither or a builder's last call the source type. Each is read as the
   * spec, or the type the method is called on, binds it.
   *
   * @param elements the element utilities of the compilation
   * @param types the type utilities of the compilation
   * @param spec a spec interface, whose every super-interface resolves
   * @return the class and interface types that resolve themselves (non-null)
   */
  static Stream<TypeMirror> comparedTypes(Elements elements, Types types, TypeElement spec) {
    DeclaredType self = (DeclaredType) spec.asType();
    Stream<TypeMirror> declaredOver =
        Stream.concat(
                ElementFilter.methodsIn(spec.getEnclosedElements()).stream()
                    .filter(WaitingImporters::isAbstract)
                    .filter(SpecInterfaceAnalyser::declaresOptic),
                mixinsOf(spec).flatMap(mixin -> opticsFrom(spec, mixin)))
            .map(optic -> ProcessorUtils.returnTypeIn(types, self, optic))
            // A method may carry a hint and return no optic, which its reading refuses.
            .filter(DeclaredType.class::isInstance)
            .map(DeclaredType.class::cast)
            .flatMap(optic -> optic.getTypeArguments().stream());
    Stream<TypeMirror> returned =
        SpecHierarchy.opticsSpecOf(types, spec).stream()
            .flatMap(clause -> clause.getTypeArguments().stream())
            .filter(source -> source.getKind() == TypeKind.DECLARED)
            .map(DeclaredType.class::cast)
            .flatMap(
                source ->
                    Stream.concat(
                        returnedBy(elements, types, source),
                        buildersOf(elements, types, source, toBuildersOf(spec))
                            .flatMap(builder -> returnedBy(elements, types, builder))));
    return Stream.concat(declaredOver, returned)
        .flatMap(WrittenType::partsOf)
        .filter(part -> part.getKind() == TypeKind.DECLARED);
  }

  /** What each method of a type returns, as the type binds it. */
  private static Stream<TypeMirror> returnedBy(Elements elements, Types types, DeclaredType type) {
    return ElementFilter.methodsIn(elements.getAllMembers((TypeElement) type.asElement())).stream()
        .map(method -> ProcessorUtils.returnTypeIn(types, type, method));
  }

  /** The supertypes of a type that do not resolve themselves, whatever their arguments do. */
  private static Stream<DeclaredType> lostSupertypesOf(TypeElement type) {
    return supertypesOf(type).filter(supertype -> supertype.getKind() == TypeKind.ERROR);
  }

  /**
   * Whether a mix-in names a type that does not resolve, or, where it is read from a class file,
   * whether a class its optics' annotations name has a declaration that does not. What a class file
   * names itself is asked by {@link #missingFrom}.
   */
  private boolean mixinUnresolved(TypeElement spec, TypeElement mixin) {
    return ProcessorUtils.compiledFromSource(elements, mixin)
        ? declaresUnresolved(mixin, opticsFrom(spec, mixin).toList()::contains)
        : opticsFrom(spec, mixin)
            .flatMap(WaitingImporters::classesHinted)
            .anyMatch(this::structureUnresolved);
  }

  private static boolean isAbstract(Element member) {
    return member.getModifiers().contains(Modifier.ABSTRACT);
  }

  /**
   * The interfaces a spec extends, itself or through another, and none for any other importer,
   * which reads nothing off them.
   */
  private static Stream<TypeElement> mixinsOf(TypeElement type) {
    return SpecHierarchy.isSpecInterface(type)
        ? SpecHierarchy.superInterfaces(type).stream()
        : Stream.empty();
  }

  /**
   * A type a mix-in read from a class file names that this compilation has not found.
   *
   * @param mixin the interface naming it
   * @param type the type's name
   */
  record Missing(TypeElement mixin, String type) {}

  /**
   * The first type a spec's mix-ins name that javac could not find, where the mix-in is read from a
   * class file: in its supertypes, or in the return type, or an annotation saying how to generate
   * it, of an optic the spec inherits from it. An interface that lists nothing and is no spec so
   * far may be one through a supertype javac could not find, and is asked for those alone.
   *
   * <p>A later round may bring one, as in Gradle's incremental build, where the mix-in is not
   * recompiled and the type is written again. Or it may be missing from the classpath, where javac
   * reports nothing, as the class file is a dependency's. Only the end of the compilation tells the
   * two apart, so the spec is held until then, and refused with this if it is still missing.
   *
   * @param importer the element carrying {@code @ImportOptics}
   * @param listed the class literals its annotation lists
   * @return the type and the mix-in naming it, or empty (non-null)
   */
  Optional<Missing> missingFrom(Element importer, List<AnnotationValue> listed) {
    if (!(importer instanceof TypeElement type) || type.getKind() != ElementKind.INTERFACE) {
      return Optional.empty();
    }
    boolean spec = SpecHierarchy.isSpecInterface(type);
    if (!spec && !listed.isEmpty()) {
      return Optional.empty();
    }
    return SpecHierarchy.superInterfaces(type).stream()
        .filter(mixin -> !ProcessorUtils.compiledFromSource(elements, mixin))
        .flatMap(
            mixin ->
                (spec
                        ? Stream.concat(supertypesOf(mixin), opticTypes(type, mixin))
                        : lostSupertypesOf(mixin))
                    .flatMap(this::unresolvedIn)
                    .map(name -> new Missing(mixin, name)))
        .findFirst();
  }

  /** What the generated class needs of each optic a spec inherits from a mix-in: see above. */
  private static Stream<TypeMirror> opticTypes(TypeElement spec, TypeElement mixin) {
    return opticsFrom(spec, mixin)
        .flatMap(method -> Stream.concat(Stream.of(method.getReturnType()), classesHinted(method)));
  }

  /**
   * The optic methods a spec inherits from a mix-in, and does not find declared again nearer to it:
   * by the spec itself, or by an interface it extends that extends the mix-in in turn. No other
   * method of a mix-in is generated from, so no type that only such a one names is waited for: it
   * may be written from the spec's own generated class, and would never come.
   *
   * <p>Read off the declarations. javac's own answer to what a type inherits is one it keeps, so it
   * is not to be asked while a type is still missing (see {@link SpecHierarchy}).
   */
  private static Stream<ExecutableElement> opticsFrom(TypeElement spec, TypeElement mixin) {
    Set<Name> replaced =
        Stream.concat(
                Stream.of(spec),
                SpecHierarchy.superInterfaces(spec).stream()
                    .filter(nearer -> SpecHierarchy.superInterfaces(nearer).contains(mixin)))
            .flatMap(nearer -> ElementFilter.methodsIn(nearer.getEnclosedElements()).stream())
            .filter(WaitingImporters::overridesAnOptic)
            .map(ExecutableElement::getSimpleName)
            .collect(Collectors.toUnmodifiableSet());
    return ElementFilter.methodsIn(mixin.getEnclosedElements()).stream()
        .filter(WaitingImporters::isAbstract)
        .filter(SpecInterfaceAnalyser::declaresOptic)
        .filter(method -> !replaced.contains(method.getSimpleName()));
  }

  /**
   * Whether a method overrides an optic of its name in an interface its own extends: one with an
   * optic's signature that is itself inherited. A static or private one leaves the optic inherited
   * beside it, for javac to refuse the pair.
   */
  private static boolean overridesAnOptic(ExecutableElement method) {
    return SpecInterfaceAnalyser.takesNothing(method)
        && Collections.disjoint(method.getModifiers(), NOT_INHERITED);
  }

  /** The classes named by the annotations on a method that say how to generate its optic. */
  private static Stream<TypeMirror> classesHinted(ExecutableElement method) {
    return SpecInterfaceAnalyser.hintsOn(method)
        .flatMap(annotation -> annotation.getElementValues().values().stream())
        .map(AnnotationValue::getValue)
        .filter(TypeMirror.class::isInstance)
        .map(TypeMirror.class::cast);
  }

  /**
   * Whether a class-list entry does not resolve, or names a class whose declaration does not. javac
   * hands over a literal written in source that it cannot resolve as something other than a type,
   * and one a class file names as an error type, which a later round may bring: javac hides such a
   * type from then on, and it is read as javac shows it.
   */
  private boolean listsUnresolved(AnnotationValue entry) {
    return !(entry.getValue() instanceof TypeMirror type)
        || waitsFor(type)
        || structureUnresolved(type);
  }

  /**
   * Whether a spec's source type, as its {@code OpticsSpec} clause names it, has a declaration that
   * does not resolve. The copy strategies read its members, and inherited ones with them.
   */
  private boolean sourceTypeUnresolved(TypeElement type) {
    return sourceTypes(type).stream().anyMatch(this::structureUnresolved);
  }

  /**
   * What the {@code OpticsSpec} clause a spec reaches names its source type as, or nothing for a
   * raw one or for an importer that is no spec.
   */
  private List<? extends TypeMirror> sourceTypes(TypeElement type) {
    // A raw clause names no source type, and so none to read.
    return Optional.of(type)
        .filter(SpecHierarchy::isSpecInterface)
        .flatMap(spec -> SpecHierarchy.opticsSpecOf(types, spec))
        .<List<? extends TypeMirror>>map(DeclaredType::getTypeArguments)
        .orElse(List.of());
  }

  /**
   * Whether a builder a spec's {@code @ViaBuilder} lens, its own or an inherited one, rebuilds
   * through, as the source type's {@code toBuilder} method hands it back, has a declaration that
   * does not resolve yet. The chain is read on the builder's members, inherited ones with them, and
   * the clear method called before a setter that adds to a collection with them: a builder
   * extending a base another processor writes, or the builder Lombok writes for a
   * {@code @SuperBuilder} subclass, whose parent's builder a round can meet before it exists.
   */
  private boolean builderUnresolved(TypeElement importer) {
    List<String> toBuilders = toBuildersOf(importer);
    // Most specs have no @ViaBuilder lens, and so no source members to read for one.
    return !toBuilders.isEmpty()
        && sourceTypes(importer).stream()
            .filter(DeclaredType.class::isInstance)
            .map(DeclaredType.class::cast)
            .anyMatch(source -> buildsThroughUnresolved(source, toBuilders));
  }

  /**
   * Whether a {@code toBuilder} method of {@code source} named in {@code toBuilders} hands back a
   * builder whose structure does not resolve. The method is read as the chain reads it, called on
   * the source type the spec names: one a generic parent declares, {@code B toBuilder()} on a
   * {@code Parent<B>}, hands back the builder the source type fills {@code B} with, not {@code B}'s
   * bound.
   */
  private boolean buildsThroughUnresolved(DeclaredType source, List<String> toBuilders) {
    return buildersOf(elements, types, source, toBuilders).anyMatch(this::structureUnresolved);
  }

  /** The builders the {@code toBuilder} methods of a source type hand back, by the names given. */
  private static Stream<DeclaredType> buildersOf(
      Elements elements, Types types, DeclaredType source, List<String> toBuilders) {
    return ElementFilter.methodsIn(elements.getAllMembers((TypeElement) source.asElement()))
        .stream()
        .filter(method -> toBuilders.contains(method.getSimpleName().toString()))
        .flatMap(
            method ->
                ProcessorUtils.typesReached(
                    ProcessorUtils.returnTypeCalledOn(types, source, method))
                    .stream())
        // A return that does not resolve itself is the source type's own signature, which
        // sourceTypeUnresolved reads where it is declared in source.
        .filter(builder -> builder.getKind() == TypeKind.DECLARED)
        .map(DeclaredType.class::cast);
  }

  /** The names the {@code @ViaBuilder} lenses of a spec, inherited too, give {@code toBuilder}. */
  private static List<String> toBuildersOf(TypeElement importer) {
    return Stream.concat(
            ElementFilter.methodsIn(importer.getEnclosedElements()).stream(),
            mixinsOf(importer).flatMap(mixin -> opticsFrom(importer, mixin)))
        .map(method -> ProcessorUtils.findAnnotation(method, VIA_BUILDER_FQN))
        .filter(Objects::nonNull)
        .map(viaBuilder -> ProcessorUtils.getAnnotationString(viaBuilder, "toBuilder", "toBuilder"))
        .toList();
  }

  /**
   * Whether the class or interface a type names, where declared in source, or one of its supertypes
   * declared in source, names a type that does not resolve.
   */
  private boolean structureUnresolved(TypeMirror type) {
    return structuralDeclarations(type).stream()
        .anyMatch(
            declaration -> declaresUnresolved(declaration, WaitingImporters::readByGeneratedCode));
  }

  /**
   * Only the structural wait crosses class files. A comparison still uses {@link
   * #declaredInSource}.
   */
  private Set<TypeElement> structuralDeclarations(TypeMirror type) {
    Set<TypeElement> seen = new LinkedHashSet<>();
    Deque<TypeElement> pending = new ArrayDeque<>();
    if (types.asElement(type) instanceof TypeElement start) {
      pending.add(start);
    }
    var binary = new BinarySupertypes(elements);
    while (!pending.isEmpty()) {
      TypeElement declaration = pending.remove();
      if (ProcessorUtils.compiledFromSource(elements, declaration)) {
        if (seen.add(declaration)) {
          supertypesOf(declaration)
              .forEach(parent -> pending.add((TypeElement) parent.asElement()));
        }
      } else if (ProcessorUtils.readFromClassFile(elements, declaration)) {
        binary.follow(declaration, pending::add);
      }
    }
    return seen;
  }

  /**
   * The class or interface a type names, where declared in source, and its supertypes declared in
   * source, as far as source declares them, each once. Read off the declarations, as {@link Types}
   * leaves an interface that does not resolve out of the supertypes of a class.
   */
  private Set<TypeElement> declaredInSource(TypeMirror type) {
    // comparedTypes supplies only declared types.
    TypeElement start = (TypeElement) types.asElement(type);
    if (!ProcessorUtils.compiledFromSource(elements, start)) {
      return Set.of();
    }
    Deque<TypeElement> pending = new ArrayDeque<>(List.of(start));
    Set<TypeElement> seen = new LinkedHashSet<>(pending);
    while (!pending.isEmpty()) {
      supertypesOf(pending.pop())
          // A declared type's element is a class or interface.
          .map(supertype -> (TypeElement) supertype.asElement())
          .filter(supertype -> ProcessorUtils.compiledFromSource(elements, supertype))
          .filter(seen::add)
          .forEach(pending::add);
    }
    return seen;
  }

  /** A member generated code or a copy strategy may read: one neither static nor private. */
  private static boolean readByGeneratedCode(Element member) {
    Set<Modifier> modifiers = member.getModifiers();
    return !modifiers.contains(Modifier.STATIC) && !modifiers.contains(Modifier.PRIVATE);
  }

  /**
   * A type's direct superclass and super-interfaces, as the declared types they are, a supertype
   * that does not resolve included.
   */
  private static Stream<DeclaredType> supertypesOf(TypeElement type) {
    return Stream.concat(Stream.of(type.getSuperclass()), type.getInterfaces().stream())
        .filter(DeclaredType.class::isInstance)
        .map(DeclaredType.class::cast);
  }

  /**
   * Whether a declaration names a type that does not resolve: in its supertypes, permitted
   * subclasses, the bounds of every type parameter in scope, or the signatures of the members
   * {@code read} selects, together with the class literals their annotations carry.
   */
  private boolean declaresUnresolved(TypeElement type, Predicate<Element> read) {
    List<? extends Element> members = type.getEnclosedElements().stream().filter(read).toList();
    return Stream.of(
                supertypesOf(type),
                type.getPermittedSubclasses().stream(),
                ProcessorUtils.typeParametersInScope(type).stream()
                    .flatMap(parameter -> parameter.getBounds().stream()),
                ElementFilter.fieldsIn(members).stream().map(Element::asType),
                Stream.concat(
                        ElementFilter.methodsIn(members).stream(),
                        ElementFilter.constructorsIn(members).stream())
                    .flatMap(WaitingImporters::signature))
            .<TypeMirror>flatMap(Function.identity())
            .anyMatch(this::unresolved)
        || members.stream().anyMatch(this::carriesUnresolvedClass);
  }

  /** The types a method or constructor names: its return, parameters and type-parameter bounds. */
  private static Stream<TypeMirror> signature(ExecutableElement executable) {
    return Stream.of(
            Stream.of(executable.getReturnType()),
            executable.getParameters().stream().map(Element::asType),
            executable.getTypeParameters().stream()
                .flatMap(parameter -> parameter.getBounds().stream()))
        .<TypeMirror>flatMap(Function.identity());
  }

  /**
   * Whether an annotation on a member carries a class literal that does not resolve, or names a
   * class whose declaration does not, such as an {@code @InstanceOf} naming a subtype another
   * processor writes, or one extending such a type.
   */
  private boolean carriesUnresolvedClass(Element member) {
    return member.getAnnotationMirrors().stream()
        .flatMap(annotation -> annotation.getElementValues().entrySet().stream())
        .filter(value -> namesAClass(value.getKey().getReturnType()))
        .anyMatch(
            value ->
                !(value.getValue().getValue() instanceof TypeMirror named)
                    || waitsFor(named)
                    || structureUnresolved(named));
  }

  /**
   * Whether a class literal is one javac could not find that a later round may bring: one it does
   * not hide, as it hides one a round has brought, which no later round resolves.
   */
  private boolean waitsFor(TypeMirror literal) {
    return literal.getKind() == TypeKind.ERROR && !hidden.test(literal);
  }

  /** Whether an annotation element is declared as a {@code Class}. */
  private static boolean namesAClass(TypeMirror elementType) {
    return elementType instanceof DeclaredType declared
        && ((TypeElement) declared.asElement()).getQualifiedName().contentEquals(CLASS_FQN);
  }

  /**
   * Whether a type, or a type it is written from (see {@link WrittenType#partsOf}), does not
   * resolve, other than a class this processor generates or one javac hides, which no later round
   * resolves. Nothing written inside an unresolved type is read: the processor can read nothing
   * more of that type before it resolves, so the importer waits for nothing inside a class it
   * generates itself.
   */
  private boolean unresolved(TypeMirror type) {
    return unresolvedIn(type).findAny().isPresent();
  }

  /** The names of what does not resolve in a type, as {@link #unresolved} says. */
  private Stream<String> unresolvedIn(TypeMirror type) {
    return WrittenType.partsOf(type, part -> part.getKind() != TypeKind.ERROR)
        .filter(this::waitsFor)
        // An unresolved type keeps the name it was written with, simple or qualified.
        .map(part -> ((TypeElement) ((DeclaredType) part).asElement()).getQualifiedName())
        .map(Object::toString)
        .filter(name -> !companions.contains(name));
  }
}
