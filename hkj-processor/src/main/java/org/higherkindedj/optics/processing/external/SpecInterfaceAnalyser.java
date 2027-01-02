// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.optics.processing.external;

import com.palantir.javapoet.ParameterizedTypeName;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import javax.annotation.processing.Messager;
import javax.annotation.processing.ProcessingEnvironment;
import javax.lang.model.element.AnnotationMirror;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.RecordComponentElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.ExecutableType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.type.TypeVariable;
import javax.lang.model.util.ElementFilter;
import javax.lang.model.util.Elements;
import javax.lang.model.util.Types;
import javax.tools.Diagnostic;
import org.higherkindedj.optics.processing.NullableAnnotations;
import org.higherkindedj.optics.processing.external.SpecAnalysis.CopyStrategyInfo;
import org.higherkindedj.optics.processing.external.SpecAnalysis.CopyStrategyKind;
import org.higherkindedj.optics.processing.external.SpecAnalysis.OpticKind;
import org.higherkindedj.optics.processing.external.SpecAnalysis.OpticMethodInfo;
import org.higherkindedj.optics.processing.external.SpecAnalysis.PrismHintInfo;
import org.higherkindedj.optics.processing.external.SpecAnalysis.PrismHintKind;
import org.higherkindedj.optics.processing.external.SpecAnalysis.TraversalHintInfo;
import org.higherkindedj.optics.processing.external.SpecAnalysis.TraversalHintKind;
import org.higherkindedj.optics.processing.internal.Diagnostics;
import org.higherkindedj.optics.processing.internal.InterfaceMembers;
import org.higherkindedj.optics.processing.internal.NamingConvention;
import org.higherkindedj.optics.processing.util.ProcessorUtils;

/**
 * Analyses spec interfaces extending {@code OpticsSpec<S>} to determine what optics to generate.
 *
 * <p>This analyser examines a spec interface and produces a {@link SpecAnalysis} that describes:
 *
 * <ul>
 *   <li>The source type {@code S} from {@code OpticsSpec<S>}
 *   <li>Abstract methods that need optic implementations generated
 *   <li>Annotations and their parsed values for each method
 * </ul>
 *
 * <p>A spec has the optic methods of every interface it extends, its mix-ins, as well as its own,
 * and may reach {@code OpticsSpec<S>} through one (see {@link SpecHierarchy}). An inherited method
 * is read as the spec has it, under the type arguments the spec extends its interface with, and
 * Java's own precedence decides which is read: one the spec redeclares is the spec's. What is wrong
 * with an inherited one is reported at the spec (see {@link InheritedOpticMessager}).
 *
 * <p>A {@code default} method is rejected: its body cannot be read during annotation processing, so
 * it has no home in the generated class. Composition belongs in a static method or an ordinary
 * utility class that calls the generated statics.
 */
public class SpecInterfaceAnalyser {

  /** The container interfaces auto-detection rebuilds, most specific first. */
  private static final List<String> CONTAINER_INTERFACE_FQNS =
      List.of("java.util.List", "java.util.Set", "java.util.Map", "java.util.Collection");

  private static final String OBJECT_FQN = "java.lang.Object";
  private static final String LENS_FQN = "org.higherkindedj.optics.Lens";
  private static final String PRISM_FQN = "org.higherkindedj.optics.Prism";
  private static final String TRAVERSAL_FQN = "org.higherkindedj.optics.Traversal";
  private static final String AFFINE_FQN = "org.higherkindedj.optics.Affine";
  private static final String ISO_FQN = "org.higherkindedj.optics.Iso";
  private static final String GETTER_FQN = "org.higherkindedj.optics.Getter";
  private static final String FOLD_FQN = "org.higherkindedj.optics.Fold";

  private static final String INSTANCE_OF_FQN = "org.higherkindedj.optics.annotations.InstanceOf";
  private static final String MATCH_WHEN_FQN = "org.higherkindedj.optics.annotations.MatchWhen";
  private static final String TRAVERSE_WITH_FQN =
      "org.higherkindedj.optics.annotations.TraverseWith";
  private static final String THROUGH_FIELD_FQN =
      "org.higherkindedj.optics.annotations.ThroughField";

  /** The annotations that say how an optic is generated, which two declarations of one share. */
  private static final Set<String> HINT_FQNS =
      Stream.concat(
              CopyStrategyChecks.STRATEGY_FQNS.stream(),
              Stream.of(INSTANCE_OF_FQN, MATCH_WHEN_FQN, TRAVERSE_WITH_FQN, THROUGH_FIELD_FQN))
          .collect(Collectors.toUnmodifiableSet());

  private final ProcessingEnvironment env;
  private final Types typeUtils;
  private final Elements elementUtils;
  private final Messager messager;
  private final InstanceOfNarrowing instanceOfNarrowing;
  private final CopyStrategyChecks copyStrategyChecks;

  /**
   * Creates a new SpecInterfaceAnalyser.
   *
   * @param env the processing environment, whose messager reports diagnostics
   */
  public SpecInterfaceAnalyser(ProcessingEnvironment env) {
    this(env, env.getMessager());
  }

  /** The analyser that reports to {@code messager} in place of the environment's own. */
  private SpecInterfaceAnalyser(ProcessingEnvironment env, Messager messager) {
    this.env = env;
    this.typeUtils = env.getTypeUtils();
    this.elementUtils = env.getElementUtils();
    this.messager = messager;
    this.instanceOfNarrowing = new InstanceOfNarrowing(typeUtils);
    this.copyStrategyChecks = new CopyStrategyChecks(env, messager);
  }

  /**
   * Analyses a spec interface to determine what optics to generate.
   *
   * @param specInterface the type carrying {@code @ImportOptics} that reaches {@code
   *     OpticsSpec<S>}; one that is not an interface is refused. Its clauses, supertypes and
   *     abstract methods resolve, those of the interfaces it extends included, and so does its
   *     source type's declaration where it is in source: the processor holds an importer back until
   *     they do
   * @param targetPackage the package the optics class is generated into, which decides what the
   *     generated code is allowed to name
   * @return the analysis result, or empty if the interface is invalid
   */
  public Optional<SpecAnalysis> analyse(TypeElement specInterface, String targetPackage) {
    Optional<DeclaredType> reached = SpecHierarchy.opticsSpecOf(typeUtils, specInterface);
    if (specInterface.getKind() != ElementKind.INTERFACE) {
      reportNotAnInterface(specInterface, reached);
      return Optional.empty();
    }
    if (reached.isEmpty()) {
      reportNoOpticsSpec(specInterface);
      return Optional.empty();
    }
    DeclaredType clause = reached.get();

    List<ExecutableElement> methods = InterfaceMembers.methodsOf(elementUtils, specInterface);
    List<ExecutableElement> inherited =
        methods.stream()
            .filter(method -> !declaredBy(specInterface, method))
            .filter(method -> inheritsAsOptic(specInterface, method))
            .toList();
    if (reportRawClause(specInterface, clause, inherited)) {
      return Optional.empty();
    }

    // Only a clause of the spec's own is raw here: one reached through a raw clause is refused
    // above, and it names no source type.
    TypeMirror sourceType =
        clause.getTypeArguments().isEmpty() ? null : clause.getTypeArguments().getFirst();
    if (sourceType == null) {
      Diagnostics.error(
          messager,
          specInterface,
          "@ImportOptics",
          "'" + specInterface.getSimpleName() + "' extends OpticsSpec with no type argument.",
          "The source type the optics are generated against is read from that argument, and a raw"
              + " OpticsSpec names none.",
          "Name the type the optics are for: 'OpticsSpec<Box>'.");
      return Optional.empty();
    }

    // A type variable and an array each fail here, in different ways: asElement returns a
    // TypeParameterElement for the first and null for the second. The pattern match covers both,
    // and keeps a source type that is not a declared type out of the analysis that follows.
    if (!(typeUtils.asElement(sourceType) instanceof TypeElement sourceTypeElement)) {
      reportUnusableSourceType(specInterface, clause, sourceType);
      return Optional.empty();
    }

    // A raw type anywhere in the source type passes the gate above - its element is still a
    // TypeElement - whether the source type itself is raw, an enclosing level is (JLS 4.8 makes
    // Outer.Holder raw in a generic Outer), or a type argument is. Every generated optic repeats
    // the source type as written, so each shape is refused here in its own right rather than
    // read for members javac would erase.
    TypeElement rawNamed = ProcessorUtils.firstRawIn(sourceType);
    if (rawNamed != null) {
      // The element gate above proves the source is a declared type: nothing else resolves to
      // a TypeElement.
      reportRawSourceType(specInterface, clause, rawNamed);
      return Optional.empty();
    }

    // A default method has no home in the generated class: a body cannot be read during
    // annotation processing, so reject it here rather than generating a stub that throws.
    boolean rejected = false;
    for (ExecutableElement method : inherited) {
      if (!returnsAnOptic(specInterface, method)) {
        reportHintOnNoOptic(specInterface, method);
        rejected = true;
      } else if (opticOn(specInterface, method).getTypeArguments().isEmpty()) {
        reportRawOptic(specInterface, method);
        rejected = true;
      }
    }
    if (rejected) {
      return Optional.empty();
    }
    for (ExecutableElement method : methods) {
      if (declaredBy(specInterface, method) && method.isDefault()) {
        reportDefaultMethod(specInterface, method);
        rejected = true;
      }
    }
    for (ExecutableElement method : inherited) {
      if (method.isDefault()) {
        reportInheritedDefault(specInterface, method);
        rejected = true;
      }
    }
    if (rejected
        || reportConflicts(specInterface, inherited, targetPackage)
        || reportOtherSources(specInterface, inherited, (DeclaredType) sourceType)) {
      return Optional.empty();
    }

    // Static methods are left alone: they stay on the interface and can call the generated
    // statics, so they are a home for composition rather than something to generate. Two mix-ins
    // declaring one optic alike declare it once, where the first of them does.
    Map<String, ExecutableElement> shared = new LinkedHashMap<>();
    inherited.forEach(method -> shared.putIfAbsent(method.getSimpleName().toString(), method));
    List<ExecutableElement> optics =
        Stream.concat(
                methods.stream()
                    .filter(method -> declaredBy(specInterface, method))
                    .filter(method -> method.getModifiers().contains(Modifier.ABSTRACT)),
                shared.values().stream())
            .toList();
    List<OpticMethodInfo> opticMethods = new ArrayList<>();
    for (ExecutableElement method : optics) {
      Optional<OpticMethodInfo> opticInfo =
          readerOf(specInterface, method)
              .analyseOpticMethod(
                  method, sourceType, sourceTypeElement, specInterface, targetPackage);
      if (opticInfo.isEmpty()) {
        // Error already reported in analyseOpticMethod
        return Optional.empty();
      }
      opticMethods.add(opticInfo.get());
    }

    return Optional.of(
        new SpecAnalysis(specInterface, sourceType, sourceTypeElement, opticMethods));
  }

  /** Whether a spec declares a method itself, rather than inheriting it from a mix-in. */
  private static boolean declaredBy(TypeElement specInterface, ExecutableElement method) {
    return method.getEnclosingElement().equals(specInterface);
  }

  /**
   * The analyser that reads one optic method of a spec: this one for a method the spec declares,
   * which is reported at the method, and one reporting at the spec for a method it inherits.
   */
  private SpecInterfaceAnalyser readerOf(TypeElement specInterface, ExecutableElement method) {
    return declaredBy(specInterface, method)
        ? this
        : new SpecInterfaceAnalyser(
            env,
            new InheritedOpticMessager(
                messager, specInterface, method, declarationOn(specInterface, method)));
  }

  /**
   * Whether an inherited method is an optic as the spec has it, or is annotated as one. Any other
   * declares no optic, and leaves the spec as it is.
   */
  private boolean inheritsAsOptic(TypeElement specInterface, ExecutableElement method) {
    return returnsAnOptic(specInterface, method) || hintsOn(method).findAny().isPresent();
  }

  /**
   * Whether a method is an optic as the spec has it: one taking no arguments and declaring no type
   * parameters, whose return type, under the spec's own type arguments, is an optic. One with
   * arguments or type parameters could not be an optic the spec declares either.
   */
  private boolean returnsAnOptic(TypeElement specInterface, ExecutableElement method) {
    return takesNothing(method) && isOptic(returnTypeOn(specInterface, method));
  }

  /**
   * Whether a method has the signature an optic method has: no parameters and no type parameters.
   *
   * @param method the method to ask about
   * @return true for one an optic could be declared by
   */
  public static boolean takesNothing(ExecutableElement method) {
    return method.getParameters().isEmpty() && method.getTypeParameters().isEmpty();
  }

  /**
   * Whether a method declares an optic by its declaration alone, read under no type arguments: it
   * returns one, or carries an annotation saying how to generate one, as a method returning a type
   * variable that stands for the optic does.
   *
   * @param method the method to ask about, such as a mix-in's
   * @return true for an optic method
   */
  public static boolean declaresOptic(ExecutableElement method) {
    return takesNothing(method) && isOptic(method.getReturnType())
        || hintsOn(method).findAny().isPresent();
  }

  /**
   * The annotations on a method that say how its optic is generated: a lens's copy strategy, or a
   * prism's or traversal's hint.
   *
   * @param method the method to read
   * @return its strategy and hint annotations (non-null)
   */
  public static Stream<? extends AnnotationMirror> hintsOn(ExecutableElement method) {
    return method.getAnnotationMirrors().stream()
        .filter(annotation -> HINT_FQNS.contains(nameOf(annotation)));
  }

  /** A method's return type as the spec has it, under the type arguments it is inherited with. */
  private TypeMirror returnTypeOn(TypeElement specInterface, ExecutableElement method) {
    return ProcessorUtils.returnTypeIn(typeUtils, (DeclaredType) specInterface.asType(), method);
  }

  /** An optic method's declaration as the spec has it, for a message to offer or compare. */
  private String declarationOn(TypeElement specInterface, ExecutableElement method) {
    return ProcessorUtils.simpleTypeName(returnTypeOn(specInterface, method))
        + " "
        + method.getSimpleName()
        + "()";
  }

  /** An optic method's declaration as {@link #declarationOn} gives it, in quotes. */
  private String quotedOn(TypeElement specInterface, ExecutableElement method) {
    return "'" + declarationOn(specInterface, method) + "'";
  }

  /**
   * Reports an inherited method that a strategy or hint annotation says is an optic and that is
   * none as the spec has it. Left alone, as any other method that is no optic is, it would be
   * missing from the generated class with nothing said.
   */
  private void reportHintOnNoOptic(TypeElement specInterface, ExecutableElement method) {
    String from = method.getEnclosingElement().getSimpleName().toString();
    String hint =
        Diagnostics.joinNames(
            hintsOn(method)
                .map(annotation -> "@" + annotation.getAnnotationType().asElement().getSimpleName())
                .toList(),
            "and");
    Diagnostics.error(
        messager,
        specInterface,
        "@ImportOptics",
        "'"
            + specInterface.getSimpleName()
            + "' inherits the optic method '"
            + method.getSimpleName()
            + "' from '"
            + from
            + "', which is no optic though it carries "
            + hint
            + ".",
        "An optic method returns a Lens, Prism, Traversal, Affine, Iso, Getter or Fold, and has no"
            + " parameters or type parameters of its own. "
            + (takesNothing(method)
                ? "This one returns '"
                    + ProcessorUtils.simpleTypeName(returnTypeOn(specInterface, method))
                    + "'."
                : "This one has some."),
        (takesNothing(method)
                ? returnTypeFrom(specInterface, method, "Name an optic")
                : "Remove them in '" + from + "'")
            + ", or remove "
            + hint
            + " from the method.");
  }

  /** Reports an inherited optic written raw, whose source and focus types nothing names. */
  private void reportRawOptic(TypeElement specInterface, ExecutableElement method) {
    String spec = specInterface.getSimpleName().toString();
    String name = method.getSimpleName().toString();
    String optic = ProcessorUtils.simpleTypeName(opticOn(specInterface, method));
    Diagnostics.error(
        messager,
        specInterface,
        "@ImportOptics",
        "'"
            + spec
            + "' inherits the optic method '"
            + name
            + "' from '"
            + method.getEnclosingElement().getSimpleName()
            + "', which returns a raw '"
            + optic
            + "'.",
        "An optic is generated from the source and focus types its method names, and a raw type"
            + " names neither.",
        returnTypeFrom(specInterface, method, "Write '" + optic + "' with both its type arguments")
            + ", or declare '"
            + name
            + "()' on '"
            + spec
            + "' with them, annotated as it should be generated, which replaces the one it"
            + " inherits.");
  }

  /**
   * A fix to what an inherited method returns, ending with where it is made: in the interface
   * declaring the method, or, where that returns a type variable, in the clauses that say what the
   * variable stands for.
   */
  private static String returnTypeFrom(
      TypeElement specInterface, ExecutableElement method, String fix) {
    TypeElement mixin = (TypeElement) method.getEnclosingElement();
    return method.getReturnType().getKind() == TypeKind.TYPEVAR
        ? "Its return type comes from " + argumentsOf(mixin, specInterface) + ". " + fix + " there"
        : fix + " in '" + mixin.getSimpleName() + "'";
  }

  /**
   * The clauses an inherited interface's type arguments come from, as they are written. Which of
   * several is wrong is for the reader, who knows what each interface is for: any of them can be.
   */
  private static String argumentsOf(TypeElement inherited, TypeElement specInterface) {
    return Diagnostics.joinNames(
        Diagnostics.tellApart(
            SpecHierarchy.clausesNamingArgumentsTo(specInterface, inherited),
            clause -> quoted(clause, ProcessorUtils::simpleTypeName),
            clause -> quoted(clause, ProcessorUtils::qualifiedTypeName)),
        "and");
  }

  private static String quoted(SpecHierarchy.Clause clause, Function<TypeMirror, String> name) {
    return "'"
        + name.apply(clause.extender().asType())
        + " extends "
        + name.apply(clause.written())
        + "'";
  }

  /**
   * How a fix offers leaving a mix-in off a spec, as the last of its choices: naming each interface
   * the spec would stop extending, or nothing where it would then be no spec.
   *
   * @param spec the spec interface
   * @param mixin an interface it inherits
   * @return the choice, from its comma on, or the empty string (non-null)
   */
  public static String orLeaveOff(TypeElement spec, TypeElement mixin) {
    List<TypeElement> removable = SpecHierarchy.removableToLose(spec, mixin);
    return removable.isEmpty()
        ? ""
        : ", or leave " + Diagnostics.joinTypes(removable) + " off '" + spec.getSimpleName() + "'";
  }

  /** An inherited method's return type as the spec has it, where that is an optic. */
  private DeclaredType opticOn(TypeElement specInterface, ExecutableElement method) {
    return (DeclaredType) returnTypeOn(specInterface, method);
  }

  /** Reports a class written as a spec, naming the clause to declare where its supertypes do. */
  private void reportNotAnInterface(TypeElement type, Optional<DeclaredType> reached) {
    Optional<String> clause = reached.flatMap(SpecInterfaceAnalyser::pinnedClause);
    Diagnostics.error(
        messager,
        type,
        "@ImportOptics",
        "'" + type.getSimpleName() + "' implements OpticsSpec but is not an interface.",
        "A spec is an interface: its abstract methods are the optics to generate, and the"
            + " generated class stands in for it rather than extending it.",
        "Declare it as an interface extending "
            + clause.orElse("OpticsSpec<S>, naming the type its optics are for")
            + ", in place of the class.");
  }

  /**
   * {@code OpticsSpec<X>} for the clause a type reaches, where it names a class or interface as the
   * source type, or empty where it names none: a raw clause, or a type variable.
   */
  private static Optional<String> pinnedClause(DeclaredType reached) {
    return reached.getTypeArguments().stream()
        .filter(source -> source.getKind() == TypeKind.DECLARED)
        .map(source -> ProcessorUtils.simpleTypeName(reached))
        .findFirst();
  }

  /**
   * Reports an interface that does not reach {@code OpticsSpec}. The processor sends an interface
   * here only when it does, so this answers a direct caller of the analyser.
   */
  private void reportNoOpticsSpec(TypeElement specInterface) {
    String name = specInterface.getSimpleName().toString();
    Diagnostics.error(
        messager,
        specInterface,
        "@ImportOptics",
        "'" + name + "' does not extend OpticsSpec.",
        "A spec interface is read from the OpticsSpec<S> it extends, whose argument names the"
            + " type its optics are for.",
        "Declare OpticsSpec<S> on '" + name + "', naming the type its optics are for.");
  }

  /**
   * Reports a raw {@code extends} clause that erases something the spec reads, and returns whether
   * there was one: the {@code OpticsSpec} its source type comes from, or an optic method a generic
   * mix-in declares. Everything read through such a clause is erased, a {@code Lens<S, String>} to
   * a bare {@code Lens} among it. A raw clause on the way to neither carries nothing in, and may
   * name an interface the author does not own, so it is left alone, as is one on the way to a
   * mix-in with no type parameters, whose members it does not erase.
   */
  private boolean reportRawClause(
      TypeElement specInterface, DeclaredType clause, List<ExecutableElement> inherited) {
    Stream<TypeElement> source =
        SpecHierarchy.declaresOpticsSpec(specInterface)
            ? Stream.empty()
            : Stream.of((TypeElement) clause.asElement());
    Stream<TypeElement> generic =
        inherited.stream()
            .map(method -> (TypeElement) method.getEnclosingElement())
            .filter(mixin -> !mixin.getTypeParameters().isEmpty());
    List<SpecHierarchy.ExtendsClause> raw =
        Stream.concat(source, generic)
            .flatMap(read -> SpecHierarchy.rawClauseTo(specInterface, read).stream())
            .distinct()
            .toList();
    for (SpecHierarchy.ExtendsClause written : raw) {
      String spec = specInterface.getSimpleName().toString();
      String extender = written.extender().getSimpleName().toString();
      String named = written.named().getSimpleName().toString();
      Diagnostics.error(
          messager,
          specInterface,
          "@ImportOptics",
          (specInterface.equals(written.extender())
                  ? "'" + spec + "' extends '"
                  : "'" + spec + "' inherits from '" + extender + "', which extends '")
              + named
              + "' raw.",
          "A spec reads its source type and the optics it inherits under the type arguments its"
              + " interfaces are extended with, and a raw clause erases them: a 'Lens<S, String>'"
              + " arrives as a bare 'Lens'.",
          "Name the type arguments where '"
              + extender
              + "' extends '"
              + named
              + "', as 'extends "
              + named
              + "<...>'.");
    }
    return !raw.isEmpty();
  }

  /**
   * Reports an optic a spec inherits as a {@code default} method, whose body the generated class
   * could not carry.
   */
  private void reportInheritedDefault(TypeElement specInterface, ExecutableElement method) {
    String spec = specInterface.getSimpleName().toString();
    String name = method.getSimpleName().toString();
    String from = method.getEnclosingElement().getSimpleName().toString();
    Diagnostics.error(
        messager,
        specInterface,
        "@ImportOptics",
        "'"
            + spec
            + "' inherits the optic method '"
            + name
            + "' from '"
            + from
            + "', where it is a default method.",
        "A method body cannot be read during annotation processing, so '"
            + name
            + "' would be missing from the generated class.",
        "Declare "
            + quotedOn(specInterface, method)
            + " on '"
            + spec
            + "' itself as an abstract method carrying a copy strategy or hint annotation, or"
            + " move the default out of '"
            + from
            + "' into a static method that calls the generated statics.");
  }

  /**
   * Reports each optic that two mix-ins, neither extending the other, declare differently, and
   * returns whether there was one. The generated class has one method for the name, and nothing
   * says which declaration it follows. Two that agree, in type and in annotations, declare one
   * optic.
   */
  private boolean reportConflicts(
      TypeElement specInterface, List<ExecutableElement> inherited, String targetPackage) {
    Map<String, List<ExecutableElement>> byName =
        inherited.stream()
            .collect(
                Collectors.groupingBy(
                    method -> method.getSimpleName().toString(),
                    LinkedHashMap::new,
                    Collectors.toList()));
    List<List<ExecutableElement>> conflicts =
        byName.values().stream()
            .filter(
                declarations ->
                    declarations.stream()
                            .map(method -> meaningOn(specInterface, method, targetPackage))
                            .distinct()
                            .count()
                        > 1)
            .toList();
    conflicts.forEach(declarations -> reportConflict(specInterface, declarations));
    return !conflicts.isEmpty();
  }

  /**
   * What an optic method declares of the optic generated for it.
   *
   * @param type its kind, and its focus with the annotations written on it, as the generated class
   *     writes them; the source type there is the spec's own, whatever the method writes on it
   * @param hints the values of each annotation saying how it is generated, defaults included, by
   *     the annotation's name
   */
  private record Meaning(String type, Map<String, Map<String, String>> hints) {}

  private Meaning meaningOn(
      TypeElement specInterface, ExecutableElement method, String targetPackage) {
    // Every inherited optic names its type arguments: one that does not is refused before this.
    ParameterizedTypeName optic =
        (ParameterizedTypeName)
            ProcessorUtils.typeNameOf(
                typeUtils,
                elementUtils,
                returnTypeOn(specInterface, method),
                method.getReturnType(),
                (DeclaredType) specInterface.asType(),
                targetPackage);
    return new Meaning(
        optic.rawType().withoutAnnotations() + " of " + optic.typeArguments().getLast(),
        hintsOn(method).collect(Collectors.toMap(SpecInterfaceAnalyser::nameOf, this::valuesOf)));
  }

  private static String nameOf(AnnotationMirror annotation) {
    return ((TypeElement) annotation.getAnnotationType().asElement()).getQualifiedName().toString();
  }

  private Map<String, String> valuesOf(AnnotationMirror annotation) {
    return elementUtils.getElementValuesWithDefaults(annotation).entrySet().stream()
        .collect(
            Collectors.toMap(
                value -> value.getKey().getSimpleName().toString(),
                value -> value.getValue().toString()));
  }

  private void reportConflict(TypeElement specInterface, List<ExecutableElement> declarations) {
    String spec = specInterface.getSimpleName().toString();
    ExecutableElement first = declarations.getFirst();
    String name = first.getSimpleName().toString();
    // A method that overrides them all returns the narrowest of their types, where one is.
    Optional<ExecutableElement> narrowest =
        declarations.stream()
            .filter(
                method ->
                    declarations.stream()
                        .allMatch(
                            other ->
                                typeUtils.isSubtype(
                                    returnTypeOn(specInterface, method),
                                    returnTypeOn(specInterface, other))))
            .findFirst();
    Diagnostics.error(
        messager,
        specInterface,
        "@ImportOptics",
        "'"
            + spec
            + "' inherits the optic method '"
            + name
            + "' from "
            + Diagnostics.joinTypes(
                declarations.stream()
                    .map(method -> (TypeElement) method.getEnclosingElement())
                    .toList())
            + ", which declare it differently.",
        "The generated class has one '"
            + name
            + "()', and nothing says which declaration it follows. Declarations of one optic agree"
            + " where their types, annotations such as @Nullable on the focus included, and their"
            + " copy strategy or hint annotations are the same.",
        narrowest
            .map(
                method ->
                    "Declare "
                        + quotedOn(specInterface, method)
                        + " on '"
                        + spec
                        + "' itself, annotated as it should be generated, which replaces them, or"
                        + " make the declarations the same.")
            .orElseGet(
                () ->
                    "Give each optic a name of its own: no one method returns both "
                        + Diagnostics.joinNames(
                            typesToldApart(
                                declarations.stream()
                                    .map(method -> returnTypeOn(specInterface, method))
                                    .toList()),
                            "and")
                        + "."));
  }

  private static List<String> typesToldApart(List<? extends TypeMirror> types) {
    return Diagnostics.tellApart(
        types,
        type -> "'" + ProcessorUtils.simpleTypeName(type) + "'",
        type -> "'" + ProcessorUtils.qualifiedTypeName(type) + "'");
  }

  /**
   * Reports each optic a spec inherits for a source type other than its own, and returns whether
   * there was one, such as the {@code Lens<Customer, Long>} of an {@code Identified<Customer>} on a
   * spec over {@code Order}. Every generated optic is over the spec's source type, so this one
   * would read an {@code Order} under a declaration that says it reads a {@code Customer}.
   */
  private boolean reportOtherSources(
      TypeElement specInterface, List<ExecutableElement> inherited, DeclaredType sourceType) {
    boolean reported = false;
    for (ExecutableElement method : inherited) {
      TypeMirror declaredSource = opticOn(specInterface, method).getTypeArguments().getFirst();
      if (!typeUtils.isSameType(declaredSource, sourceType)) {
        reportOtherSource(specInterface, method, declaredSource, sourceType);
        reported = true;
      }
    }
    return reported;
  }

  private void reportOtherSource(
      TypeElement specInterface,
      ExecutableElement method,
      TypeMirror declaredSource,
      DeclaredType sourceType) {
    String spec = specInterface.getSimpleName().toString();
    List<String> sources = typesToldApart(List.of(declaredSource, sourceType));
    String source = sources.getLast();
    TypeElement mixin = (TypeElement) method.getEnclosingElement();
    String from = mixin.getSimpleName().toString();
    Diagnostics.error(
        messager,
        specInterface,
        "@ImportOptics",
        "'"
            + spec
            + "' inherits the optic method '"
            + method.getSimpleName()
            + "' from '"
            + from
            + "' for "
            + sources.getFirst()
            + ", not for its source type "
            + source
            + ".",
        "Every optic a spec generates is over the source type its OpticsSpec<S> names, so this one"
            + " would read a value it was not declared for.",
        (takesItsSourceFromAClause(method, sourceType)
                ? "Its type arguments come from "
                    + argumentsOf(mixin, specInterface)
                    + ". Make its source type "
                    + source
                    + " there"
                : "Give '"
                    + from
                    + "' a type parameter for the source type, name it in each of its optics, and"
                    + " extend it for "
                    + source)
            + orLeaveOff(specInterface, mixin)
            + ".");
  }

  /**
   * Whether the type arguments an interface is extended with can make the source type of an optic
   * it declares the one wanted: it returns a type variable that stands for the whole optic, or
   * names as the source type a type variable, or the wanted class with one among its arguments.
   */
  private boolean takesItsSourceFromAClause(ExecutableElement method, DeclaredType sourceType) {
    // An optic as the spec has it, so it is declared as one or as a type variable.
    TypeMirror source =
        method.getReturnType() instanceof DeclaredType optic
            ? optic.getTypeArguments().getFirst()
            : method.getReturnType();
    return source.getKind() == TypeKind.TYPEVAR
        || sourceType.asElement().equals(typeUtils.asElement(source))
            && ProcessorUtils.namesTypeVariable(source);
  }

  /**
   * Reports a {@code default} method on a spec interface, naming the two places composition can
   * live instead.
   *
   * @param specInterface the spec interface declaring the method
   * @param method the offending default method
   */
  private void reportDefaultMethod(TypeElement specInterface, ExecutableElement method) {
    Diagnostics.error(
        messager,
        method,
        "@ImportOptics",
        "'"
            + specInterface.getSimpleName()
            + "."
            + method.getSimpleName()
            + "' is a default method.",
        "A spec interface declares the optics to generate, and a method body cannot be read during"
            + " annotation processing, so the generated class could only carry a stub that throws.",
        "Make it an abstract method carrying a copy strategy or hint annotation, or move the"
            + " composition to a static method on this interface or to an ordinary utility class"
            + " that calls the generated statics.");
  }

  /**
   * Reports a source type naming a raw type, which is a perfectly good source missing its
   * arguments; the remedy is to supply them, not to change the type.
   *
   * @param specInterface the spec interface whose source type it is
   * @param clause the {@code OpticsSpec} clause it reaches, whose argument is a declared type
   * @param rawNamed the element of the first raw type named in the source type
   */
  private void reportRawSourceType(
      TypeElement specInterface, DeclaredType clause, TypeElement rawNamed) {
    TypeMirror sourceType = clause.getTypeArguments().getFirst();
    String rawName = rawNamed.getSimpleName().toString();
    // The generic-spec example only answers the source type itself being raw; a raw enclosing
    // type or argument has its arguments named in place. Asked of the root type, not by element:
    // OpticsSpec<Box<Box>> names the raw inner Box, whose element is the outer's too.
    boolean sourceItself = ProcessorUtils.isRaw((DeclaredType) sourceType);
    boolean declared = SpecHierarchy.declaresOpticsSpec(specInterface);
    Diagnostics.error(
        messager,
        specInterface,
        "@ImportOptics",
        "'"
            + specInterface.getSimpleName()
            + "' "
            + reaches(specInterface)
            + " OpticsSpec<"
            + ProcessorUtils.simpleTypeName(sourceType)
            + ">, which names the raw type '"
            + rawName
            + "'.",
        "Every generated optic repeats the source type verbatim, and a raw type in generated"
            + " source is a [rawtypes] warning that the suppression on your own declaration does"
            + " not cover; a constructor read under a raw type erases its parameters besides.",
        (declared
                ? ""
                : "It comes from "
                    + argumentsOf((TypeElement) clause.asElement(), specInterface)
                    + ". ")
            + "Name '"
            + rawName
            + "'s type arguments "
            + (declared ? "in the OpticsSpec clause" : "there")
            + (sourceItself
                ? "; a spec whose optics should stay generic declares its own type parameters"
                    + " and passes them on (OpticsSpec<"
                    + rawName
                    + "<U>>)."
                : "."));
  }

  /** How a refusal of a spec's source type says the spec comes by its {@code OpticsSpec}. */
  private static String reaches(TypeElement specInterface) {
    return SpecHierarchy.declaresOpticsSpec(specInterface) ? "declares" : "inherits";
  }

  /**
   * Reports a source type that no optic can be generated against, naming the kind it turned out to
   * be so that a bare {@code S} does not read as a class name.
   *
   * @param specInterface the spec interface declaring the source type
   * @param clause the {@code OpticsSpec} clause it reaches
   * @param sourceType the offending type argument to {@code OpticsSpec}
   */
  private void reportUnusableSourceType(
      TypeElement specInterface, DeclaredType clause, TypeMirror sourceType) {
    // A type variable and an array are the only two kinds that reach here. OpticsSpec takes a
    // reference type, so a wildcard or primitive argument never compiles; an unresolvable one never
    // arrives, since the processor holds the spec back until it resolves; and an intersection
    // cannot be written as a type argument at all.
    String kind = sourceType.getKind() == TypeKind.TYPEVAR ? "a type variable" : "an array type";
    Diagnostics.error(
        messager,
        specInterface,
        "@ImportOptics",
        "'"
            + specInterface.getSimpleName()
            + "' "
            + reaches(specInterface)
            + " OpticsSpec<"
            + ProcessorUtils.simpleTypeName(sourceType)
            + ">, which is "
            + kind
            + ".",
        "An optic reads the members of its source type and rebuilds it through a constructor,"
            + " wither or setter, so that type has to be a class, record or interface named at the"
            + " declaration.",
        SpecHierarchy.declaresOpticsSpec(specInterface)
            ? "Name the type the optics are for as the type argument" + boundHint(sourceType) + "."
            : "It comes from "
                + argumentsOf((TypeElement) clause.asElement(), specInterface)
                + ". Name the type the optics are for there.");
  }

  /**
   * Names the type a variable is bounded by, so that {@code <S extends Box>} is answered with the
   * declaration that bound points at.
   *
   * <p>A bound only answers the question when it names one type that could stand in the variable's
   * place. Several cannot, and each is left unanswered rather than guessed at: {@code Object},
   * which every variable is bounded by and which says nothing; an intersection, {@code Box &
   * Serializable}, which names two; another type variable, which moves the question rather than
   * settling it; and a bound that names the variable it bounds, {@code Comparable<S>}, which is
   * circular.
   *
   * @param sourceType the offending type argument to {@code OpticsSpec}
   * @return the hint to append to the fix sentence, or the empty string when the bound has no one
   *     type to offer
   */
  private String boundHint(TypeMirror sourceType) {
    // getKind(), not instanceof: javac's intersection type implements DeclaredType, and asking it
    // for a simple name yields the empty string. That is the mistake #728 was, one bound along.
    if (sourceType instanceof TypeVariable typeVariable
        && typeVariable.getUpperBound() instanceof DeclaredType bound
        && bound.getKind() == TypeKind.DECLARED
        && !typeUtils.isSameType(bound, elementUtils.getTypeElement(OBJECT_FQN).asType())
        && !ProcessorUtils.mentions(bound, typeVariable.asElement())
        // A hint naming a raw bound would steer straight into the raw-source refusal.
        && ProcessorUtils.firstRawIn(bound) == null) {
      return ": 'OpticsSpec<" + ProcessorUtils.simpleTypeName(bound) + ">'";
    }
    return "";
  }

  /**
   * Analyses an abstract method to determine what optic it defines, read as the spec has it.
   *
   * @param method the abstract method, the spec's own or one it inherits
   * @param sourceType the source type S
   * @param sourceTypeElement the resolved element for the source type
   * @param specInterface the spec interface (for error reporting)
   * @param targetPackage the package the optics class is generated into
   * @return the optic method info, or empty if invalid
   */
  private Optional<OpticMethodInfo> analyseOpticMethod(
      ExecutableElement method,
      TypeMirror sourceType,
      TypeElement sourceTypeElement,
      TypeElement specInterface,
      String targetPackage) {

    // Validate method signature: no parameters allowed
    if (!method.getParameters().isEmpty()) {
      error(
          "Optic method '"
              + method.getSimpleName()
              + "' must have no parameters. "
              + "Found: "
              + method.getParameters().size()
              + " parameter(s)",
          method);
      return Optional.empty();
    }

    // A parameter of the method's own can only appear in the focus, and the focus is reached from
    // a source type the spec has already fixed, so nothing could ever bind it.
    if (!method.getTypeParameters().isEmpty()) {
      Diagnostics.error(
          messager,
          method,
          "@ImportOptics",
          "'"
              + specInterface.getSimpleName()
              + "."
              + method.getSimpleName()
              + "' declares its own type parameters.",
          "An optic is generated against the source type the spec names, so the only types in play"
              + " are that type's and the spec's own; a parameter declared here has nothing that"
              + " could infer it.",
          "Move the parameter to the spec interface, where the source type can name it, or drop"
              + " it.");
      return Optional.empty();
    }

    // Validate return type is an optic type
    TypeMirror returnType = returnTypeOn(specInterface, method);
    if (!(returnType instanceof DeclaredType declaredReturn)) {
      error(
          "Optic method '"
              + method.getSimpleName()
              + "' must return an optic type (Lens, Prism, Traversal, etc.)",
          method);
      return Optional.empty();
    }

    OpticKind opticKind = determineOpticKind(declaredReturn);
    if (opticKind == null) {
      error(
          "Method '"
              + method.getSimpleName()
              + "' must return Lens, Prism, Traversal, Affine, Iso, Getter, or Fold. "
              + "Found: "
              + ProcessorUtils.qualifiedTypeName(returnType),
          method);
      return Optional.empty();
    }

    // Extract focus type A from Optic<S, A>
    TypeMirror focusType = extractFocusType(declaredReturn);
    if (focusType == null) {
      error(
          "Cannot determine focus type for method '"
              + method.getSimpleName()
              + "'. "
              + "Expected Optic<S, A> with type arguments",
          method);
      return Optional.empty();
    }

    // Parse annotations based on optic kind
    CopyStrategyKind copyStrategy = CopyStrategyKind.NONE;
    CopyStrategyInfo copyStrategyInfo = CopyStrategyInfo.empty();
    PrismHintKind prismHint = PrismHintKind.NONE;
    PrismHintInfo prismHintInfo = PrismHintInfo.empty();
    TraversalHintKind traversalHint = TraversalHintKind.NONE;
    TraversalHintInfo traversalHintInfo = TraversalHintInfo.empty();

    switch (opticKind) {
      case LENS -> {
        var copyResult =
            copyStrategyChecks.parse(
                method, specInterface, sourceType, sourceTypeElement, focusType, targetPackage);
        if (copyResult.isEmpty()) {
          // The checks have reported why: either no strategy annotation at all, or one whose
          // values were rejected.
          return Optional.empty();
        }
        copyStrategy = copyResult.get().kind();
        copyStrategyInfo = copyResult.get().info();
      }
      case PRISM -> {
        var prismResult =
            parsePrismHint(method, sourceType, sourceTypeElement, focusType, specInterface);
        if (prismResult.isEmpty()) {
          // parsePrismHint has reported why.
          return Optional.empty();
        }
        // Both hints generate the same build side, so the focus is held to the same requirement
        // whichever one narrowed it. Asked after the hint, so a method carrying none is told that
        // first: it is the nearer problem.
        if (focusType.getKind() != TypeKind.ERROR
            && !typeUtils.isAssignable(focusType, sourceType)) {
          reportFocusThatCannotBuildTheSource(
              method,
              specInterface,
              sourceType,
              focusType,
              prismResult.get().kind() == PrismHintKind.INSTANCE_OF
                  ? Optional.of(prismResult.get().info().targetType())
                  : Optional.empty());
          return Optional.empty();
        }
        prismHint = prismResult.get().kind();
        prismHintInfo = prismResult.get().info();
      }
      case TRAVERSAL -> {
        var traversalResult = parseTraversalHint(method, sourceType, specInterface, focusType);
        if (traversalResult.isEmpty()) {
          // parseTraversalHint has reported why.
          return Optional.empty();
        }
        traversalHint = traversalResult.get().kind();
        traversalHintInfo = traversalResult.get().info();
      }
      case AFFINE, ISO, GETTER, FOLD -> {
        // These may have various annotations, handle later if needed
      }
    }

    return Optional.of(
        new OpticMethodInfo(
            method,
            opticKind,
            focusType,
            copyStrategy,
            copyStrategyInfo,
            prismHint,
            prismHintInfo,
            traversalHint,
            traversalHintInfo));
  }

  /**
   * Whether a type is one of the optics a spec's method may return.
   *
   * @param type the type to ask about, such as a method's return type
   * @return true for an optic
   */
  private static boolean isOptic(TypeMirror type) {
    return type instanceof DeclaredType declared && determineOpticKind(declared) != null;
  }

  /**
   * Determines the optic kind from a return type.
   *
   * @param declaredType the declared return type
   * @return the optic kind, or null if not an optic type
   */
  private static OpticKind determineOpticKind(DeclaredType declaredType) {
    TypeElement typeElement = (TypeElement) declaredType.asElement();
    String qualifiedName = typeElement.getQualifiedName().toString();

    return switch (qualifiedName) {
      case LENS_FQN -> OpticKind.LENS;
      case PRISM_FQN -> OpticKind.PRISM;
      case TRAVERSAL_FQN -> OpticKind.TRAVERSAL;
      case AFFINE_FQN -> OpticKind.AFFINE;
      case ISO_FQN -> OpticKind.ISO;
      case GETTER_FQN -> OpticKind.GETTER;
      case FOLD_FQN -> OpticKind.FOLD;
      default -> null;
    };
  }

  /**
   * Extracts the focus type A from Optic<S, A>.
   *
   * @param opticType the optic type
   * @return the focus type, or null if not found
   */
  private TypeMirror extractFocusType(DeclaredType opticType) {
    List<? extends TypeMirror> typeArgs = opticType.getTypeArguments();
    if (typeArgs.size() >= 2) {
      return typeArgs.get(1); // A in Optic<S, A>
    }
    return null;
  }

  // ----- Prism Hint Parsing -----

  private record PrismHintResult(PrismHintKind kind, PrismHintInfo info) {}

  private Optional<PrismHintResult> parsePrismHint(
      ExecutableElement method,
      TypeMirror sourceType,
      TypeElement sourceTypeElement,
      TypeMirror focusType,
      TypeElement specInterface) {
    // Check for @InstanceOf
    AnnotationMirror instanceOf = ProcessorUtils.findAnnotation(method, INSTANCE_OF_FQN);
    if (instanceOf != null) {
      // @InstanceOf.value() is mandatory, but an unresolvable class constant (a typo, or a
      // not-yet-generated type) is modelled as an erroneous attribute whose value is a String,
      // not a TypeMirror - so this CAN be null and must fall through to the hint diagnostic.
      TypeMirror targetType = ProcessorUtils.getAnnotationTypeMirror(instanceOf, "value");
      if (targetType == null) {
        reportMissingPrismHint(method);
        return Optional.empty();
      }
      // Erasures, because that is what the generated 'source instanceof Target' tests. The
      // annotation carries a class constant, which is always raw, so comparing it against an
      // instantiated source would reject every generic hierarchy.
      if (!typeUtils.isSubtype(typeUtils.erasure(targetType), typeUtils.erasure(sourceType))) {
        error(
            "@InstanceOf target '"
                + ProcessorUtils.qualifiedTypeName(targetType)
                + "' is not a subtype of source type '"
                + ProcessorUtils.qualifiedTypeName(sourceType)
                + "'. "
                + "Only subtypes of '"
                + ProcessorUtils.qualifiedTypeName(sourceType)
                + "' can be used with @InstanceOf.",
            method);
        return Optional.empty();
      }
      // The class constant is raw, so the arguments of the type handed back are only ever the
      // ones the source pins down. What the test earns is what the prism may promise.
      var narrowing = instanceOfNarrowing.narrow(targetType, sourceType, sourceTypeElement);
      if (narrowing.neverMatches().isPresent()) {
        reportNeverMatches(
            method, specInterface, sourceType, targetType, narrowing.neverMatches().orElseThrow());
        return Optional.empty();
      }
      if (!narrowing.unwritableBounds().isEmpty()) {
        reportUnwritableBound(
            method, specInterface, sourceType, targetType, narrowing.unwritableBounds().getFirst());
        return Optional.empty();
      }
      if (!narrowing.outOfBounds().isEmpty()) {
        reportOutOfBound(method, specInterface, sourceType, narrowing);
        return Optional.empty();
      }
      if (!typeUtils.isAssignable(narrowing.testedType(), focusType)) {
        reportUntestableInstanceOf(method, specInterface, sourceType, focusType, narrowing);
        return Optional.empty();
      }
      return Optional.of(
          new PrismHintResult(
              PrismHintKind.INSTANCE_OF, PrismHintInfo.forInstanceOf(narrowing.testedType())));
    }

    // Check for @MatchWhen
    AnnotationMirror matchWhen = ProcessorUtils.findAnnotation(method, MATCH_WHEN_FQN);
    if (matchWhen != null) {
      String predicate = ProcessorUtils.getAnnotationString(matchWhen, "predicate", "");
      String getter = ProcessorUtils.getAnnotationString(matchWhen, "getter", "");
      return Optional.of(
          new PrismHintResult(
              PrismHintKind.MATCH_WHEN, PrismHintInfo.forMatchWhen(predicate, getter)));
    }

    reportMissingPrismHint(method);
    return Optional.empty();
  }

  /**
   * Reports that a prism method carries no hint annotation.
   *
   * @param method the offending method
   */
  private void reportMissingPrismHint(ExecutableElement method) {
    error(
        "Prism method '"
            + method.getSimpleName()
            + "' requires a prism hint annotation: "
            + "@InstanceOf or @MatchWhen",
        method);
  }

  /**
   * Reports a prism whose focus type cannot rebuild the source it was narrowed from.
   *
   * <p>A generated prism is built with identity as its build side, so it hands back exactly the
   * value the getter read. That only stands up {@code Prism.build} when the focus is a type the
   * source accepts. A focus that is a value rather than a variant of the source - {@code
   * Prism<JsonNode, String>} - has no build side the processor could write, and reaches javac as an
   * error inside a file the author never wrote.
   *
   * <p>Where what an {@code @InstanceOf} test earns is no source either, no focus could take it and
   * still be one, and asking for one would send the reader to the message that refused the last.
   * The line offers {@link #noFocus}'s remedies instead.
   *
   * @param method the offending optic method
   * @param specInterface the spec declaring it, for the name the user reads
   * @param sourceType the source type {@code S}
   * @param focusType the focus type the prism promises
   * @param tested what an {@code @InstanceOf} test narrows to, or empty for {@code @MatchWhen}
   */
  private void reportFocusThatCannotBuildTheSource(
      ExecutableElement method,
      TypeElement specInterface,
      TypeMirror sourceType,
      TypeMirror focusType,
      Optional<TypeMirror> tested) {

    String source = ProcessorUtils.simpleTypeName(sourceType);
    Optional<NoFocus> noFocus =
        tested.flatMap(narrowed -> noFocus(narrowed, sourceType, Optional.empty()));
    Diagnostics.error(
        messager,
        method,
        "@ImportOptics",
        "'"
            + specInterface.getSimpleName()
            + "."
            + method.getSimpleName()
            + "' focuses '"
            + ProcessorUtils.simpleTypeName(focusType)
            + "', which is not a '"
            + source
            + "'.",
        "A prism runs both ways, and the generated one builds back with identity: it returns the"
            + " value it narrowed. That is only a '"
            + source
            + "' when the focus is one"
            + noFocus
                .map(
                    reason ->
                        ", and what the test earns, '"
                            + reason.earned()
                            + "', is no '"
                            + source
                            + "' either, so no focus could take it and still be one.")
                .orElse(", and nothing else here could rebuild one."),
        noFocus
            .map(NoFocus::fix)
            .orElse(
                "Focus a type that is a '"
                    + source
                    + "' - the variant, not the value it carries - or, where the value is the"
                    + " point, write the prism by hand with Prism.of and a build side that"
                    + " constructs a '"
                    + source
                    + "'."));
  }

  /**
   * Why no focus will do, and what will, where what an {@code @InstanceOf} test earns is no source.
   *
   * @param earned what the test earns, as the reader reads it
   * @param fix another class, or the prism on a spec of its own over the type the class declares
   */
  private record NoFocus(String earned, String fix) {}

  /**
   * What a message offers where what an {@code @InstanceOf} test earns is no source, so no focus
   * could take it and still be one, or empty where a focus could.
   *
   * <p>The remedy names the type to declare: the class as the source's class, which every value of
   * it is. A spec of its own over that type leaves the spec's other methods the source they were
   * written for. Where the focus the method declares is a source, its class is the other remedy.
   * Where either type holds a {@code ? super} argument javac reads otherwise than the model can,
   * the model's verdict that no focus will do is not javac's, and nothing is claimed.
   *
   * @param tested what the test earns
   * @param sourceType the source type {@code S}
   * @param focusType the focus the method declares, where naming its class is a remedy
   * @return the clause and the line, or empty where some focus could do
   */
  private Optional<NoFocus> noFocus(
      TypeMirror tested, TypeMirror sourceType, Optional<TypeMirror> focusType) {
    if (typeUtils.isAssignable(tested, sourceType)) {
      return Optional.empty();
    }
    // Only a declared type reaches here: an array is always an Object, Cloneable and Serializable,
    // the only sources an array target passes the subtype check for.
    DeclaredType target = (DeclaredType) typeUtils.asElement(tested).asType();
    TypeMirror declared =
        ProcessorUtils.supertypeOf(
            typeUtils, target, (TypeElement) typeUtils.asElement(sourceType));
    if (InstanceOfNarrowing.holdsAnArgumentJavacReadsOtherwise(sourceType)
        || InstanceOfNarrowing.holdsAnArgumentJavacReadsOtherwise(declared)) {
      return Optional.empty();
    }
    String other =
        focusType
            .filter(focus -> typeUtils.isAssignable(focus, sourceType))
            .map(focus -> "Name the class the focus declares in @InstanceOf")
            .orElse("Name another class in @InstanceOf");
    return Optional.of(
        new NoFocus(
            ProcessorUtils.simpleTypeName(tested),
            other + ", or " + specOfItsOwn(target, declared) + "."));
  }

  /** The prism on a spec of its own over the type a class declares, which every value of it is. */
  private static String specOfItsOwn(TypeMirror target, TypeMirror declared) {
    return "declare the prism on a spec of its own over '"
        + ProcessorUtils.simpleTypeName(declared)
        + "', which every '"
        + ProcessorUtils.simpleTypeName(target)
        + "' is";
  }

  /**
   * Reports an {@code @InstanceOf} target that no value of the source can be: its own declaration
   * makes it a type the source is not, whatever its arguments, so the test would never match.
   *
   * <p>No focus would do. The target's wildcard type is not a source the prism could build back,
   * and the source is not what the test narrows to, so the focus checks would only send the reader
   * from one to the other. One of the two declarations is the mistake, and the line offers both
   * remedies: a class the source can be, or a spec of its own over a source the class can be, which
   * leaves the spec's other methods as they are.
   *
   * @param method the offending optic method
   * @param specInterface the spec declaring it, for the name the user reads
   * @param sourceType the source type {@code S}
   * @param targetType the class the annotation names
   * @param neverMatches the target under its own parameters and as the source's class, and the
   *     first parameter a primitive stands against, where primitives alone rule the source out
   */
  private void reportNeverMatches(
      ExecutableElement method,
      TypeElement specInterface,
      TypeMirror sourceType,
      TypeMirror targetType,
      InstanceOfNarrowing.NeverMatches neverMatches) {

    String source = ProcessorUtils.simpleTypeName(sourceType);
    String target = ProcessorUtils.simpleTypeName(targetType);
    String declared = ProcessorUtils.simpleTypeName(neverMatches.declared());
    String every =
        "Every '"
            + ProcessorUtils.simpleTypeName(neverMatches.target())
            + "' is a '"
            + declared
            + "', ";
    String why =
        neverMatches
            .primitiveArgument()
            .map(
                argument ->
                    every
                        + "which is a '"
                        + source
                        + "' only with '"
                        + ProcessorUtils.simpleTypeName(argument.parameter())
                        + "' as '"
                        + ProcessorUtils.simpleTypeName(argument.primitive())
                        + "', and a type argument is never a primitive: the test would never"
                        + " match.")
            .orElse(
                every
                    + "and no '"
                    + declared
                    + "' is a '"
                    + source
                    + "': the test would never match.");
    Diagnostics.error(
        messager,
        method,
        "@InstanceOf",
        "'"
            + specInterface.getSimpleName()
            + "."
            + method.getSimpleName()
            + "' tests '"
            + target
            + "', which no '"
            + source
            + "' can be.",
        why,
        "Name a class in @InstanceOf that a '"
            + source
            + "' can be, or "
            + specOfItsOwn(neverMatches.target(), neverMatches.declared())
            + ".");
  }

  /**
   * Reports an {@code @InstanceOf} target the test cannot be written for: a parameter it pins is
   * bounded by one the source leaves free, and the wildcard written for that one leaves the bound
   * nothing to name.
   *
   * @param method the offending optic method
   * @param specInterface the spec declaring it, for the name the user reads
   * @param sourceType the source type {@code S}
   * @param targetType the class the annotation names
   * @param bound the first parameter whose bound names a free one
   */
  private void reportUnwritableBound(
      ExecutableElement method,
      TypeElement specInterface,
      TypeMirror sourceType,
      TypeMirror targetType,
      InstanceOfNarrowing.UnwritableBound bound) {

    String source = ProcessorUtils.simpleTypeName(sourceType);
    Diagnostics.error(
        messager,
        method,
        "@InstanceOf",
        "'"
            + specInterface.getSimpleName()
            + "."
            + method.getSimpleName()
            + "' tests '"
            + ProcessorUtils.simpleTypeName(targetType)
            + "', where "
            + bound.declaration()
            + " and '"
            + source
            + "' pins nothing to "
            + String.join(", ", bound.free())
            + ".",
        "The test writes a wildcard wherever the source pins nothing, so the bound has nothing to"
            + " name and no instanceof can be written for it.",
        "Narrow through a predicate and getter of '"
            + source
            + "' with @MatchWhen, or write the prism by hand.");
  }

  /**
   * Reports an {@code @InstanceOf} target the source pins an argument outside its bound: javac
   * refuses the test that would name it, in a file the author never wrote.
   *
   * <p>The message names every bound the argument has to meet. Where one bound on a spec parameter
   * would bring every argument within, the fix line gives that declaration; anywhere else it offers
   * another class or {@code @MatchWhen}, leaving the reader the bounds to work from. A {@code
   * List<U>} outside a {@code List<? extends Number>} is in that second case: whether a bound on
   * {@code U} helps depends on where the bound's wildcards stand, which the line does not guess at.
   *
   * @param method the offending optic method
   * @param specInterface the spec declaring it, for the name the user reads
   * @param sourceType the source type {@code S}
   * @param narrowing what the test earns, with at least one parameter pinned outside its bound
   */
  private void reportOutOfBound(
      ExecutableElement method,
      TypeElement specInterface,
      TypeMirror sourceType,
      InstanceOfNarrowing.Narrowing narrowing) {

    InstanceOfNarrowing.OutOfBound outOfBound = narrowing.outOfBounds().getFirst();
    TypeMirror argument = outOfBound.argument();
    String source = ProcessorUtils.simpleTypeName(sourceType);
    String named = ProcessorUtils.simpleTypeName(argument);
    String matchWhen = "narrow through a predicate and getter of '" + source + "' with @MatchWhen.";
    Optional<TypeMirror> declarable =
        argument instanceof TypeVariable variable
            ? boundToDeclare(variable, narrowing.outOfBounds())
            : Optional.empty();
    String fix =
        declarable
            .map(
                bound ->
                    "Declare "
                        + named
                        + " as '"
                        + named
                        + " extends "
                        + ProcessorUtils.simpleTypeName(bound)
                        + "' in '"
                        + specInterface.getSimpleName()
                        + "', or "
                        + matchWhen)
            .orElse("Name a class in @InstanceOf that a '" + source + "' can be, or " + matchWhen);
    Diagnostics.error(
        messager,
        method,
        "@InstanceOf",
        "'"
            + specInterface.getSimpleName()
            + "."
            + method.getSimpleName()
            + "' tests '"
            + ProcessorUtils.simpleTypeName(narrowing.testedType())
            + "', where "
            + outOfBound.declaration()
            + " and "
            + named
            + " is not a '"
            + ProcessorUtils.strongest(typeUtils, outOfBound.bounds()).stream()
                .map(ProcessorUtils::simpleTypeName)
                .collect(Collectors.joining(" & "))
            + "'.",
        "javac refuses a type argument outside its parameter's bound, so the generated test would"
            + " not compile.",
        fix);
  }

  /**
   * The one bound a spec's type parameter can be declared with to bring every argument outside its
   * bound within, or empty where one bound will not do.
   *
   * <p>It is offered only where every argument outside its bound is this variable, and each of
   * their bounds reads without naming the target. The bounds they need then come down to the one
   * {@link ProcessorUtils#boundToDeclare} would declare, or to none.
   */
  private Optional<TypeMirror> boundToDeclare(
      TypeVariable variable, List<InstanceOfNarrowing.OutOfBound> outOfBounds) {
    if (!outOfBounds.stream()
        .allMatch(
            outOfBound ->
                outOfBound.complete() && typeUtils.isSameType(outOfBound.argument(), variable))) {
      return Optional.empty();
    }
    return ProcessorUtils.boundToDeclare(
        typeUtils,
        variable,
        outOfBounds.stream().flatMap(outOfBound -> outOfBound.bounds().stream()).toList());
  }

  /**
   * Reports an {@code @InstanceOf} prism whose focus type the test cannot narrow to.
   *
   * <p>Two ways to get there, and they want different remedies. The class constant is raw, so a
   * target parameter the source type pins nothing to is checked by nothing: {@code Circle<X>
   * extends Shape} narrowed from {@code Shape} passes for every instantiation, and a focus of
   * {@code Circle<T>} would hand the wrong one back to fail on the first read. The other way is a
   * target that simply is not one the focus accepts, which is a naming mistake.
   *
   * <p>Either way, a focus is only worth offering where what the test earns is a source the prism
   * could build back. Where it is not, no focus could take it and still be one, and the line offers
   * {@link #noFocus}'s remedies instead, rather than a focus the next check would refuse.
   *
   * @param method the offending optic method
   * @param specInterface the spec declaring it, for the name the user reads
   * @param sourceType the source type {@code S}
   * @param focusType the focus type the prism promises
   * @param narrowing what the test earns, and what it left free
   */
  private void reportUntestableInstanceOf(
      ExecutableElement method,
      TypeElement specInterface,
      TypeMirror sourceType,
      TypeMirror focusType,
      InstanceOfNarrowing.Narrowing narrowing) {

    String declaration = specInterface.getSimpleName() + "." + method.getSimpleName();
    String tested = ProcessorUtils.simpleTypeName(narrowing.testedType());
    String focus = ProcessorUtils.simpleTypeName(focusType);
    String source = ProcessorUtils.simpleTypeName(sourceType);

    boolean free =
        !narrowing.freeParameters().isEmpty()
            && typeUtils.isAssignable(
                typeUtils.erasure(narrowing.testedType()), typeUtils.erasure(focusType));
    // Where the focus declares the test's own class, naming that class again is no remedy.
    Optional<NoFocus> noFocus =
        noFocus(
            narrowing.testedType(), sourceType, free ? Optional.empty() : Optional.of(focusType));

    if (free) {
      Diagnostics.error(
          messager,
          method,
          "@InstanceOf",
          "'"
              + declaration
              + "' declares its focus as '"
              + focus
              + "', which the test cannot"
              + " narrow to.",
          "@InstanceOf carries a class constant, which is raw, so the test runs after erasure and"
              + " '"
              + source
              + "' pins nothing to "
              + String.join(", ", narrowing.freeParameters())
              + ": every instantiation passes it, and would be handed back as '"
              + focus
              + "' to fail on the first read."
              + noFocus.map(reason -> noFocusClause(reason, source)).orElse(""),
          noFocus
              .map(NoFocus::fix)
              .orElse(
                  "Narrow through a predicate and getter of '"
                      + source
                      + "' with @MatchWhen, which reads the argument off the source rather than"
                      + " inventing it, or declare the focus as '"
                      + tested
                      + "', which is what the test earns."));
      return;
    }

    Diagnostics.error(
        messager,
        method,
        "@InstanceOf",
        "'" + declaration + "' narrows to '" + tested + "', which is not a '" + focus + "'.",
        "The prism hands back the value the test narrowed, so the class the annotation names has"
            + " to be one the focus type accepts."
            + noFocus.map(reason -> noFocusClause(reason, source)).orElse(""),
        noFocus
            .map(NoFocus::fix)
            .orElse(
                "Name the class the focus declares in @InstanceOf, or declare the focus as a"
                    + " supertype of '"
                    + tested
                    + "'."));
  }

  /** The sentence that says no focus could take what the test earns and still be a source. */
  private static String noFocusClause(NoFocus reason, String source) {
    return " What the test earns, '"
        + reason.earned()
        + "', is no '"
        + source
        + "', so no focus could take it and still be one.";
  }

  // ----- Traversal Hint Parsing -----

  private record TraversalHintResult(TraversalHintKind kind, TraversalHintInfo info) {}

  private Optional<TraversalHintResult> parseTraversalHint(
      ExecutableElement method,
      TypeMirror sourceType,
      TypeElement specInterface,
      TypeMirror focusType) {
    // Check for @TraverseWith
    AnnotationMirror traverseWith = ProcessorUtils.findAnnotation(method, TRAVERSE_WITH_FQN);
    if (traverseWith != null) {
      String traversalReference = ProcessorUtils.getAnnotationString(traverseWith, "value", "");
      return Optional.of(
          new TraversalHintResult(
              TraversalHintKind.TRAVERSE_WITH,
              TraversalHintInfo.forTraverseWith(traversalReference)));
    }

    // Check for @ThroughField
    AnnotationMirror throughField = ProcessorUtils.findAnnotation(method, THROUGH_FIELD_FQN);
    if (throughField != null) {
      String fieldName = ProcessorUtils.getAnnotationString(throughField, "field", "");
      String traversal = ProcessorUtils.getAnnotationString(throughField, "traversal", "");

      TraversalHintInfo info;
      // Auto-detect traversal if not specified
      if (traversal.isEmpty()) {
        Optional<AutoDetectedTraversal> autoDetected =
            autoDetectTraversalForField(fieldName, sourceType, method, specInterface, focusType);
        if (autoDetected.isEmpty()) {
          // Error already reported in autoDetectTraversalForField
          return Optional.empty();
        }
        info =
            autoDetected.get().checkedComposition()
                ? TraversalHintInfo.forCheckedThroughField(
                    fieldName,
                    autoDetected.get().reference(),
                    autoDetected.get().lens().type(),
                    autoDetected.get().lens().declared())
                : TraversalHintInfo.forThroughField(fieldName, autoDetected.get().reference());
      } else {
        info = TraversalHintInfo.forThroughField(fieldName, traversal);
      }
      return Optional.of(
          new TraversalHintResult(
              TraversalHintKind.THROUGH_FIELD,
              info.withNullableField(nullableField(sourceType, fieldName, specInterface))));
    }

    error(
        "Traversal method '"
            + method.getSimpleName()
            + "' requires a traversal hint annotation: "
            + "@TraverseWith or @ThroughField",
        method);
    return Optional.empty();
  }

  /**
   * Auto-detects the appropriate traversal for a field based on its type.
   *
   * <p>The type detected from is the one the generated composition is typed against: the focus of
   * the spec's own lens for the field, which the composition calls. A getter may return {@code
   * ArrayList} behind a {@code Lens<S, List<String>>}, and it is the lens the traversal composes
   * with; a spec declaring no such lens is refused, since the generated file could only fail.
   *
   * @param fieldName the name of the field to look up
   * @param sourceType the instantiated source type containing the field
   * @param method the method element (for error reporting)
   * @param specInterface the spec interface, whose lens for the field the traversal composes with
   * @param focusType the focus the traversal method declares, held to the container's element
   * @return the traversal and whether its composition is javac-checked, or empty if detection
   *     failed
   */
  private Optional<AutoDetectedTraversal> autoDetectTraversalForField(
      String fieldName,
      TypeMirror sourceType,
      ExecutableElement method,
      TypeElement specInterface,
      TypeMirror focusType) {

    // Look up the getter the spec's lens calls, or one spelt after the field where the spec
    // declares no lens for it
    LensMember named = declaredLens(specInterface, fieldName);
    TypeMirror fieldType =
        findFieldType(
            sourceType, named == null ? fieldName : CopyStrategyChecks.getterOf(named.method()));
    if (fieldType == null) {
      error(
          "Cannot auto-detect traversal: field '"
              + fieldName
              + "' not found on type '"
              + ProcessorUtils.simpleTypeName(sourceType)
              + "'. "
              + "Check that the field name matches an accessor method or record component.",
          method);
      return Optional.empty();
    }

    // The generated traversal composes through the spec's own lens for the field, so the lens
    // decides the type detected from: a getter may return ArrayList behind a Lens<S, List<String>>,
    // and it is the lens the traversal composes with.
    LensMember lens = declaredLens(specInterface, fieldName);
    // A raw lens is declared but has no focus, so there is nothing for the container traversal to
    // compose onto, and a lens with a body stays on the spec, so the generated class has no lens to
    // call; each is refused where a missing one is, and told apart.
    boolean hasBody = lens != null && !lens.method().getModifiers().contains(Modifier.ABSTRACT);
    boolean raw = lens != null && lens.type().getTypeArguments().size() != 2;
    if (lens == null || hasBody || raw) {
      String problem;
      String why =
          "The generated traversal calls the spec's own lens for the field and composes the"
              + " container traversal after it, so the lens has to say what it focuses on";
      String fix;
      if (hasBody) {
        // An interface method with a body is static, private or default (JLS 9.4), and the one it
        // is gets named, whichever reaches here.
        String declaredAs =
            Stream.of(Modifier.STATIC, Modifier.PRIVATE, Modifier.DEFAULT)
                .filter(lens.method().getModifiers()::contains)
                .findFirst()
                .orElseThrow()
                .toString();
        problem = "', which the spec declares " + declaredAs;
        why =
            "The generated traversal composes through the generated class's lens for the field,"
                + " and a "
                + declaredAs
                + " method stays on the spec, so the generated class has none to call";
        fix =
            "Declare '"
                + fieldName
                + "' as an abstract Lens method with its copy strategy, which the generated class"
                + " carries, or use @TraverseWith for a traversal that stands on its own";
      } else if (raw) {
        problem = "', which the spec declares raw";
        fix =
            "Declare '"
                + fieldName
                + "' with both its type arguments, as Lens<Source, Focus>, or use @TraverseWith for"
                + " a traversal that stands on its own";
      } else {
        problem = "', which the spec does not declare";
        fix =
            "Declare a Lens method named '"
                + fieldName
                + "' on the spec, with its copy strategy, or use @TraverseWith for a traversal that"
                + " stands on its own";
      }
      Diagnostics.error(
          messager,
          method,
          "@ThroughField",
          "'"
              + method.getEnclosingElement().getSimpleName()
              + "."
              + method.getSimpleName()
              + "' composes through a lens named '"
              + fieldName
              + problem,
          why,
          fix);
      return Optional.empty();
    }
    fieldType = extractFocusType(lens.type());

    // The match is exact: the standard traversal rebuilds the interface type, which a field
    // declared as a concrete container could not take back.
    TypeKindAnalyser typeAnalyser = new TypeKindAnalyser(typeUtils);
    Optional<ContainerType> containerType = typeAnalyser.detectContainerType(fieldType);

    if (containerType.isEmpty()) {
      String containerInterface = concreteContainerInterface(fieldType);
      if (containerInterface != null) {
        Diagnostics.error(
            messager,
            method,
            "@ThroughField",
            "'"
                + method.getEnclosingElement().getSimpleName()
                + "."
                + method.getSimpleName()
                + "' reaches field '"
                + fieldName
                + "', which is declared as '"
                + ProcessorUtils.simpleTypeName(fieldType)
                + "' rather than as the "
                + containerInterface
                + " interface",
            "The standard "
                + containerInterface
                + " traversal promises no more than a "
                + containerInterface
                + ", so what it rebuilds is not guaranteed to be "
                + withArticle(ProcessorUtils.simpleTypeName(typeUtils.erasure(fieldType)))
                + ", and a field it cannot be handed back to would throw ClassCastException on"
                + " its first write",
            "Name a traversal that rebuilds it, for example @ThroughField(field = \""
                + fieldName
                + "\", traversal = \"com.example.MyTraversals.for"
                // A declared type: concreteContainerInterface answered, so asElement is not null.
                + typeUtils.asElement(fieldType).getSimpleName()
                + "()\") built with Traversals.forIterableCollecting or"
                + " Traversals.forMapValuesCollecting, or, where the type is yours, declare the"
                + " field as "
                + containerInterface);
        return Optional.empty();
      }
      error(
          "Cannot auto-detect traversal for field '"
              + fieldName
              + "' of type '"
              + ProcessorUtils.simpleTypeName(fieldType)
              + "'. "
              + "Supported types: List, Set, Collection, Optional, Map, arrays. "
              + "Please specify traversal() explicitly, e.g.: "
              + "@ThroughField(field = \""
              + fieldName
              + "\", traversal = \"MyTraversals.custom()\")",
          method);
      return Optional.empty();
    }

    // Traversals.forArray() traverses an Object[]; a primitive array is not one, and would throw
    // on first use exactly as a narrower container would.
    if (containerType.get().kind() == ContainerType.Kind.ARRAY
        && containerType.get().elementType().getKind().isPrimitive()) {
      Diagnostics.error(
          messager,
          method,
          "@ThroughField",
          "'"
              + method.getEnclosingElement().getSimpleName()
              + "."
              + method.getSimpleName()
              + "' reaches field '"
              + fieldName
              + "', which is declared as '"
              + ProcessorUtils.simpleTypeName(fieldType)
              + "', an array of a primitive",
          "The standard array traversal traverses an Object array, which "
              + withArticle(ProcessorUtils.simpleTypeName(fieldType))
              + " is not, so the generated traversal would throw ClassCastException on first use",
          "Name a traversal that rebuilds "
              + withArticle(ProcessorUtils.simpleTypeName(fieldType))
              + " with @ThroughField(field = \""
              + fieldName
              + "\", traversal = \"...\"), or, where the type is yours, declare the field as an"
              + " array of the boxed type");
      return Optional.empty();
    }

    // What the standard traversal hands back is what the method's focus must contain: any other
    // declaration compiles only through the raw cast, throwing ClassCastException on first use
    // where it narrows and letting ill-typed writes through where it widens. The element is read
    // through an extends-wildcard, since that bound is what the traversal focuses; a super or
    // unbounded wildcard reads back as Object, and the focus is held to that. Containment rather
    // than sameness, so a focus declared as a wildcard over the element ('? extends
    // CharSequence' over CharSequence elements) stays accepted, as it always compiled.
    TypeMirror element = ProcessorUtils.resolveWildcard(containerType.get().elementType());
    TypeMirror handedBack =
        element != null ? element : elementUtils.getTypeElement("java.lang.Object").asType();
    if (!typeUtils.contains(focusType, handedBack)) {
      Diagnostics.error(
          messager,
          method,
          "@ThroughField",
          "'"
              + method.getEnclosingElement().getSimpleName()
              + "."
              + method.getSimpleName()
              + "' declares focus '"
              + ProcessorUtils.simpleTypeName(focusType)
              + "' over field '"
              + fieldName
              + "' of type '"
              + ProcessorUtils.simpleTypeName(fieldType)
              + "', whose "
              + handedBackNoun(containerType.get().kind())
              + " the standard traversal hands back as '"
              + ProcessorUtils.simpleTypeName(handedBack)
              + "'",
          "A focus that does not contain that type could only compile through a cast, throwing"
              + " ClassCastException on first use where it narrows and letting ill-typed writes"
              + " through where it widens",
          "Declare the focus as '"
              + ProcessorUtils.simpleTypeName(handedBack)
              + "', or name a traversal of your own with @ThroughField(field = \""
              + fieldName
              + "\", traversal = \"...\")");
      return Optional.empty();
    }

    // Get the standard traversal reference for this container type
    TraversalCodeGenerator traversalGenerator = new TraversalCodeGenerator();
    String traversalRef = traversalGenerator.getStandardTraversal(containerType.get().kind());

    // A denotable lens focus is a candidate for the uncast composition, so javac checks what
    // the cast used to hide; one whose own type arguments carry a wildcard cannot name its
    // instantiation and keeps the cast (a nested List<List<?>> is denotable and stays checked).
    // Whether the candidate is taken is the generator's decision, made against the type
    // parameters it declares on the method.
    boolean checked = !ProcessorUtils.hasUndenotableTypeArguments(fieldType);

    return Optional.of(new AutoDetectedTraversal(traversalRef, checked, lens));
  }

  /** The word the mismatch diagnostic uses for what a container's traversal hands back. */
  private static String handedBackNoun(ContainerType.Kind kind) {
    return switch (kind) {
      case MAP -> "values";
      case OPTIONAL -> "element";
      default -> "elements";
    };
  }

  /**
   * An auto-detected traversal and whether its composition may be emitted without the raw cast.
   *
   * @param reference the standard traversal for the field's container interface
   * @param checkedComposition true when the lens focus is denotable, making the method a candidate
   *     for the uncast composition
   * @param lens the spec's lens for the field, as the spec has it and as its method declares it,
   *     which is where its focus is read from
   */
  private record AutoDetectedTraversal(
      String reference, boolean checkedComposition, LensMember lens) {}

  /**
   * A lens method of the spec: its return type read under the spec's instantiation, and as the
   * method declares it, which keeps what reading under the instantiation drops.
   *
   * @param type the lens type under the spec's instantiation
   * @param declared the lens type as its method declares it
   * @param method the lens method, abstract when the generated class carries it
   */
  private record LensMember(DeclaredType type, TypeMirror declared, ExecutableElement method) {}

  /**
   * The spec's lens for {@code fieldName}, its own or one it inherits, or null when it has no lens
   * by that name. A raw one is answered as it is declared; it has no focus, and the caller says so.
   * An inherited lens is abstract, as an inherited {@code default} is refused before this is asked,
   * and two mix-ins that declare one agree on it, so the lens found is the one the generated class
   * carries: generated when abstract, and left on the spec when it has a body. A method taking
   * arguments or declaring type parameters is not a lens for a field, whatever it returns.
   */
  private LensMember declaredLens(TypeElement specInterface, String fieldName) {
    DeclaredType specType = (DeclaredType) specInterface.asType();
    for (ExecutableElement member :
        ElementFilter.methodsIn(elementUtils.getAllMembers(specInterface))) {
      if (!member.getSimpleName().contentEquals(fieldName)
          || !member.getParameters().isEmpty()
          || !member.getTypeParameters().isEmpty()) {
        continue;
      }
      TypeMirror returned =
          ((ExecutableType) typeUtils.asMemberOf(specType, member)).getReturnType();
      if (returned instanceof DeclaredType optic && determineOpticKind(optic) == OpticKind.LENS) {
        return new LensMember(optic, member.getReturnType(), member);
      }
    }
    return null;
  }

  /** A type name with its indefinite article, for a diagnostic that reads as a sentence. */
  private static String withArticle(String typeName) {
    return ("AEIOUaeiou".indexOf(typeName.charAt(0)) >= 0 ? "an " : "a ") + typeName;
  }

  /**
   * The container interface a field of a narrower container type implements, in the order the
   * standard traversals distinguish them, or null when the field is not a container at all or is
   * raw (a raw container is refused for a different reason). A field declared as one of the
   * interfaces itself never reaches here: auto-detection accepted it.
   *
   * <p>A {@code Deque} answers {@code Collection}: it is a container, and the reason it cannot be
   * auto-detected is the same one an {@code ArrayList} has. A non-generic implementation ({@code
   * class Tags extends ArrayList<String>}) is not raw and answers too. The candidates are the JDK's
   * own types, which resolve in every round, so the lookups are not guarded.
   */
  private String concreteContainerInterface(TypeMirror fieldType) {
    if (fieldType.getKind() != TypeKind.DECLARED) {
      return null;
    }
    DeclaredType declared = (DeclaredType) fieldType;
    if (declared.getTypeArguments().isEmpty()
        && !((TypeElement) declared.asElement()).getTypeParameters().isEmpty()) {
      // Raw: a raw ArrayList sent to "declare it as List" would only meet the raw-List refusal
      // next, so the generic message names the whole remedy.
      return null;
    }
    TypeMirror erased = typeUtils.erasure(fieldType);
    for (String candidate : CONTAINER_INTERFACE_FQNS) {
      TypeElement candidateElement = elementUtils.getTypeElement(candidate);
      if (typeUtils.isSubtype(erased, typeUtils.erasure(candidateElement.asType()))) {
        return candidateElement.getSimpleName().toString();
      }
    }
    return null;
  }

  /**
   * The type a named field has on the instantiated source type: its record component, or the getter
   * spelt after it, declared or inherited.
   *
   * @param sourceType the instantiated source type to search
   * @param fieldName the field, or the getter a spec's lens names, to find
   * @return the field's type under that instantiation, or null if not found
   */
  private TypeMirror findFieldType(TypeMirror sourceType, String fieldName) {
    // analyse() admits a source type only when asElement gives a TypeElement, and the processor
    // holds a spec back until its source type resolves, which leaves DECLARED alone. That is what
    // makes the cast total, the same reasoning parseCopyStrategy's spells out.
    DeclaredType declaredSource = (DeclaredType) sourceType;
    TypeElement typeElement = (TypeElement) declaredSource.asElement();

    // For records, check record components first
    if (typeElement.getKind() == ElementKind.RECORD) {
      for (var component : typeElement.getRecordComponents()) {
        if (component.getSimpleName().contentEquals(fieldName)) {
          return ProcessorUtils.memberTypeOf(
              typeUtils, declaredSource, ProcessorUtils.accessorOf(component));
        }
      }
    }

    // Look for an accessor under any of its spellings, players(), getPlayers() or isPlayers(), then
    // the JavaBeans geteMails() for eMails, declared or inherited, as the call binds it. Whether
    // the
    // generated class can call it is the lens's own check.
    List<ExecutableElement> methods =
        ElementFilter.methodsIn(elementUtils.getAllMembers(typeElement));
    for (String spelling :
        NamingConvention.ACCESSOR.of(fieldName, NamingConvention.accessorSuffix(fieldName))) {
      ExecutableElement accessor =
          CallableMembers.accessorNamed(typeUtils, declaredSource, methods, spelling);
      if (accessor != null) {
        return ProcessorUtils.memberTypeOf(typeUtils, declaredSource, accessor);
      }
    }
    return null;
  }

  /**
   * Whether the field a {@code @ThroughField} traversal composes through may hold null: the spec's
   * lens for it declares a nullable focus, or the getter that lens calls on the source is declared
   * nullable, each with a recognised {@code @Nullable}. The lens's focus is read as its generated
   * signature names it, through each clause between the spec and the lens. The composition then
   * steps past a null before the container's traversal, so a null container has no elements, as it
   * has for a record's traversal.
   *
   * <p>A lens declared non-null over a getter declared nullable already disagrees with it under a
   * nullness checker, which reports the lens. The step keeps a build without one from throwing.
   *
   * @param sourceType the instantiated source type
   * @param fieldName the field the traversal composes through
   * @param specInterface the spec interface, whose lens for the field the traversal composes with
   * @return whether the field is declared nullable
   */
  private boolean nullableField(
      TypeMirror sourceType, String fieldName, TypeElement specInterface) {
    LensMember lens = declaredLens(specInterface, fieldName);
    if (lens == null) {
      // A named traversal through a lens the spec does not declare calls a method the generated
      // class lacks, which javac reports; there is no getter to read.
      return false;
    }
    // A lens names its focus second; a raw one names none, and says nothing.
    return ProcessorUtils.argumentCarries(
            lens.type(),
            lens.declared(),
            (DeclaredType) specInterface.asType(),
            1,
            NullableAnnotations::isNullable)
        || getterReadsNullable(
            (DeclaredType) sourceType, CopyStrategyChecks.getterOf(lens.method()));
  }

  /**
   * Whether the getter named {@code getter} is declared nullable on the source: a record's accessor
   * through its component, where every recognised annotation lands, and any other getter, declared
   * or inherited, on itself or on the type it returns. The getter read is the one the generated
   * lens's call binds, as {@link CallableMembers#accessorNamed} chooses it, so a nullable
   * declaration that call does not bind adds no step.
   */
  private boolean getterReadsNullable(DeclaredType source, String getter) {
    TypeElement type = (TypeElement) source.asElement();
    for (RecordComponentElement component : type.getRecordComponents()) {
      if (component.getSimpleName().contentEquals(getter)) {
        return NullableAnnotations.hasNullableAnnotation(component);
      }
    }
    ExecutableElement read =
        CallableMembers.accessorNamed(
            typeUtils, source, ElementFilter.methodsIn(elementUtils.getAllMembers(type)), getter);
    return read != null && NullableAnnotations.getterHasNullableAnnotation(read);
  }

  private void error(String msg, Element element) {
    messager.printMessage(Diagnostic.Kind.ERROR, msg, element);
  }
}
