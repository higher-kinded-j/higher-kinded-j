// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.optics.processing.effect;

import com.google.auto.service.AutoService;
import com.palantir.javapoet.*;
import java.util.*;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import javax.annotation.processing.AbstractProcessor;
import javax.annotation.processing.Processor;
import javax.annotation.processing.RoundEnvironment;
import javax.annotation.processing.SupportedAnnotationTypes;
import javax.lang.model.SourceVersion;
import javax.lang.model.element.*;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.MirroredTypeException;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.type.TypeVariable;
import javax.lang.model.util.Elements;
import javax.lang.model.util.Types;
import javax.tools.Diagnostic;
import org.higherkindedj.hkt.effect.annotation.PathSource;
import org.higherkindedj.optics.processing.internal.Diagnostics;
import org.higherkindedj.optics.processing.internal.GeneratedNames;
import org.higherkindedj.optics.processing.internal.Reachability;
import org.higherkindedj.optics.processing.internal.Reachability.Crossing;
import org.higherkindedj.optics.processing.util.ProcessorUtils;

/**
 * Annotation processor that generates Path wrapper classes for custom effect types.
 *
 * <p>This processor handles {@link PathSource} annotations on types and generates corresponding
 * Path classes with fluent composition methods.
 *
 * <h2>Generated Code Structure</h2>
 *
 * <p>For a type {@code ApiResult} annotated with {@code @PathSource}, the processor generates
 * {@code ApiResultPath} with:
 *
 * <ul>
 *   <li>Factory methods (of, pure)
 *   <li>Composition methods for its capability: map and peek, then zipWith, then via, then and
 *       flatMap
 *   <li>Error recovery methods where the capability is RECOVERABLE and an errorType is given
 * </ul>
 *
 * <p>An errorType with a capability that generates no recovery methods, and RECOVERABLE without an
 * errorType, each draw a note: the Path is generated, without recovery methods. So does a witness
 * that {@code @EffectAlgebra} generates, in place of those: the Path is generated, and its of and
 * pure take a Monad the algebra does not come with.
 *
 * @see PathSource
 */
@AutoService(Processor.class)
@SupportedAnnotationTypes(PathSourceProcessor.PATH_SOURCE)
public class PathSourceProcessor extends AbstractProcessor {

  @Override
  public SourceVersion getSupportedSourceVersion() {
    return SourceVersion.latestSupported();
  }

  /** Creates a new PathSourceProcessor. */
  public PathSourceProcessor() {}

  private static final ClassName OBJECTS = ClassName.get("java.util", "Objects");
  private static final ClassName FUNCTION = ClassName.get("java.util.function", "Function");
  private static final ClassName CONSUMER = ClassName.get("java.util.function", "Consumer");
  private static final ClassName SUPPLIER = ClassName.get("java.util.function", "Supplier");
  private static final ClassName BI_FUNCTION = ClassName.get("java.util.function", "BiFunction");

  static final String PATH_SOURCE = "org.higherkindedj.hkt.effect.annotation.PathSource";

  /** Names Java permits as identifiers but not as the name of a class. */
  private static final Set<String> RESTRICTED_TYPE_NAMES =
      Set.of("permits", "record", "sealed", "var", "yield");

  private static final ClassName GENERATED =
      ClassName.get("org.higherkindedj.optics.annotations", "Generated");

  // Capability interfaces
  private static final ClassName COMPOSABLE =
      ClassName.get("org.higherkindedj.hkt.effect.capability", "Composable");
  private static final ClassName COMBINABLE =
      ClassName.get("org.higherkindedj.hkt.effect.capability", "Combinable");
  private static final ClassName CHAINABLE =
      ClassName.get("org.higherkindedj.hkt.effect.capability", "Chainable");
  private static final ClassName RECOVERABLE =
      ClassName.get("org.higherkindedj.hkt.effect.capability", "Recoverable");

  // Public interfaces to name in place of a virtual Path's implementation class
  private static final ClassName VTASK_PATH =
      ClassName.get("org.higherkindedj.hkt.effect", "VTaskPath");
  private static final ClassName VSTREAM_PATH =
      ClassName.get("org.higherkindedj.hkt.effect", "VStreamPath");

  // HKT types
  private static final ClassName KIND = ClassName.get("org.higherkindedj.hkt", "Kind");
  private static final ClassName MONAD = ClassName.get("org.higherkindedj.hkt", "Monad");
  private static final ClassName MONAD_ERROR = ClassName.get("org.higherkindedj.hkt", "MonadError");

  /**
   * The mark on the RECOVERABLE of and pure that take a Monad beside the MonadError. It names no
   * since, as the Path belongs to the user's API, whose versions are not Higher-Kinded-J's; the
   * javadoc names the releases.
   */
  private static final AnnotationSpec DEPRECATED_FOR_REMOVAL =
      AnnotationSpec.builder(Deprecated.class).addMember("forRemoval", "true").build();

  /** The types waiting for a value a later round brings (see {@link WaitingEffects}). */
  private final WaitingEffects waiting = new WaitingEffects(PathSource.class);

  /**
   * Generates a Path for each type annotated this round, and for each one waiting on an earlier
   * round whose attributes now resolve. A type still waiting when processing ends generates nothing
   * and reports nothing (see {@link WaitingEffects}).
   */
  @Override
  public boolean process(Set<? extends TypeElement> annotations, RoundEnvironment roundEnv) {
    Elements elements = processingEnv.getElementUtils();
    for (Element element : waiting.round(elements, roundEnv)) {
      if (!acceptedKind(element)) {
        continue;
      }
      TypeElement type = (TypeElement) element;
      if (waiting.ready(elements, type, unresolved(type))) {
        generatePathClass(type);
      }
    }
    return true;
  }

  /** Whether {@code @PathSource} applies to the element's kind, having refused it where not. */
  private boolean acceptedKind(Element element) {
    if (element.getKind() == ElementKind.ENUM || element.getKind() == ElementKind.ANNOTATION_TYPE) {
      refuseKind(element);
      return false;
    }
    return true;
  }

  /**
   * Refuses an enum or an annotation interface, at the annotation: neither is an effect type a Path
   * could wrap. A class, an interface and a record all are.
   */
  private void refuseKind(Element element) {
    processingEnv
        .getMessager()
        .printMessage(
            Diagnostic.Kind.ERROR,
            Diagnostics.format(
                "@PathSource",
                "'"
                    + element.getSimpleName()
                    + "' is "
                    + (element.getKind() == ElementKind.ENUM
                        ? "an enum"
                        : "an annotation interface"),
                "A Path wraps the values of an effect type, and "
                    + (element.getKind() == ElementKind.ENUM
                        ? "an enum is a fixed set of constants."
                        : "an annotation interface holds annotation elements."),
                "Put @PathSource on the class, interface or record whose Kind the witness indexes,"
                    + " or remove it."),
            element,
            ProcessorUtils.findAnnotation(element, PATH_SOURCE));
  }

  /**
   * Whether an attribute names a type or a constant javac has not resolved: a value that is javac's
   * mark for one, which a later round's generated sources may supply, or a class literal whose type
   * reads as an error type, as one a class file names does where the classpath lacks it, or a type
   * a declaration in source among the witness's supertypes writes (see {@link
   * WaitingEffects#inSource}), which leaves the check that it is a witness of one type parameter
   * nothing to read. A witness or error type javac hides though a round has brought it (see {@link
   * WaitingEffects#stale}) is not waited for: the Path names it as the class literal does. The
   * checks that read its declaration, whether it is generic, reachable or of one type parameter,
   * find nothing to read, so javac's compile of the Path makes them, and a declaration a clean
   * build refuses fails there instead, or, for a generic error type, draws javac's raw-type
   * warnings. A supertype of the witness that does not resolve and is not waited for, one a class
   * file names or one javac hides, leaves javac's compile the same check.
   */
  private boolean unresolved(TypeElement type) {
    if (WaitingEffects.unresolved(type, PathSource.class)) {
      return true;
    }
    PathSource annotation = type.getAnnotation(PathSource.class);
    TypeMirror witness = getWitnessType(annotation);
    return Stream.of(witness, getErrorType(annotation)).anyMatch(waiting::waitsFor)
        || supertypesOf(witness).stream()
            .filter(
                supertype ->
                    WaitingEffects.inSource(
                        processingEnv.getElementUtils(), supertype.declaration()))
            .flatMap(supertype -> WaitingEffects.partsOf(supertype.type()))
            .anyMatch(waiting::waitsFor);
  }

  /**
   * The supertypes of a witness a class literal names, and theirs in turn (see {@link
   * WaitingEffects#supertypesOf}); none for one that reads as no declared type.
   */
  private static List<WaitingEffects.Supertype> supertypesOf(TypeMirror witness) {
    return witness.getKind() == TypeKind.DECLARED
        ? WaitingEffects.supertypesOf((TypeElement) ((DeclaredType) witness).asElement())
        : List.of();
  }

  private void generatePathClass(TypeElement sourceElement) {
    String sourceName = sourceElement.getSimpleName().toString();
    String defaultPackage =
        processingEnv.getElementUtils().getPackageOf(sourceElement).getQualifiedName().toString();

    PathSource annotation = sourceElement.getAnnotation(PathSource.class);
    AnnotationMirror mirror = ProcessorUtils.findAnnotation(sourceElement, PATH_SOURCE);

    // Get annotation values
    String targetPackage = annotation.targetPackage();
    String packageName = targetPackage.isEmpty() ? defaultPackage : targetPackage;
    String suffix = annotation.suffix();
    String pathClassName = sourceName + suffix;
    PathSource.Capability capability = annotation.capability();

    // Get witness type (using MirroredTypeException pattern)
    TypeMirror witnessTypeMirror = getWitnessType(annotation);
    TypeName witnessType = TypeName.get(witnessTypeMirror);

    // Get error type if specified
    TypeMirror errorTypeMirror = getErrorType(annotation);
    TypeName errorType = TypeName.get(errorTypeMirror);
    boolean hasErrorType = !errorType.toString().equals("java.lang.Void");
    boolean recovers = hasErrorType && isRecoverable(capability);

    // Every check runs, so each refused attribute is reported in the one compilation.
    boolean targetPackageValid = checkTargetPackage(sourceElement, mirror, targetPackage);
    boolean suffixValid = checkSuffix(sourceElement, mirror, suffix, pathClassName);
    boolean witnessValid = checkWitness(sourceElement, mirror, witnessTypeMirror);
    boolean errorTypeValid = !recovers || checkErrorType(sourceElement, mirror, errorTypeMirror);
    if (!(targetPackageValid && suffixValid && witnessValid && errorTypeValid)
        || !checkNameIsFree(sourceElement, mirror, suffix, packageName, pathClassName)) {
      return;
    }
    // The Kind the path wraps names the witness; the error type is named only where the
    // capability recovers. The source type is named only in the Javadoc, which links it only
    // where this package can see it, so it is not checked here.
    if (!Reachability.check(
        processingEnv,
        "@PathSource",
        sourceElement,
        Reachability.companion(packageName, defaultPackage),
        Stream.concat(
            Stream.of(
                Crossing.over(
                    "witness '" + ProcessorUtils.simpleTypeName(witnessTypeMirror) + "'",
                    witnessTypeMirror)),
            recovers
                ? Stream.of(
                    Crossing.over(
                        "error type '" + ProcessorUtils.simpleTypeName(errorTypeMirror) + "'",
                        errorTypeMirror))
                : Stream.empty()))) {
      return;
    }
    // checkWitness has refused a witness that is no class. Over an effect algebra's witness the
    // Path
    // has no Monad to compose with, which makes recovery beside the point.
    EffectAlgebraProcessor.algebraOf(
            processingEnv.getElementUtils(),
            processingEnv.getTypeUtils().asElement(witnessTypeMirror))
        .ifPresentOrElse(
            algebra ->
                noteEffectAlgebra(sourceElement, mirror, witnessTypeMirror, algebra, pathClassName),
            () ->
                noteRecoveryMismatch(
                    sourceElement,
                    mirror,
                    capability,
                    hasErrorType,
                    witnessTypeMirror,
                    errorTypeMirror,
                    pathClassName));

    ClassName sourceClassName = ClassName.get(sourceElement);

    // Type variable for the value type
    TypeVariableName typeA = TypeVariableName.get("A");

    // Build the path class
    TypeSpec.Builder classBuilder =
        TypeSpec.classBuilder(pathClassName)
            .addAnnotation(GENERATED)
            // Nearly every member names the witness, and a recovering Path's the error type, so the
            // class answers for a deprecated one.
            .addAnnotations(
                ProcessorUtils.suppression(
                    ProcessorUtils.deprecationNamedBy(
                            processingEnv.getElementUtils(),
                            recovers
                                ? List.of(witnessTypeMirror, errorTypeMirror)
                                : List.of(witnessTypeMirror))
                        .toList()))
            .addJavadoc(
                "Generated Path wrapper for $L.\n\n"
                    + "<p>Provides fluent composition methods for working with $L values.\n\n"
                    + "<p>Do not edit - generated by PathSourceProcessor.\n",
                ProcessorUtils.reachableFrom(
                        processingEnv.getElementUtils(), sourceElement, packageName)
                    ? CodeBlock.of("{@link $T}", sourceClassName)
                    : CodeBlock.of("{@code $L}", sourceName),
                sourceName)
            .addModifiers(Modifier.PUBLIC, Modifier.FINAL)
            .addTypeVariable(typeA)
            .addOriginatingElement(sourceElement);

    // Add the interface implementation for the capability
    classBuilder.addSuperinterface(capabilityInterface(capability, typeA, pathClassName));

    // Add the wrapped value field
    ParameterizedTypeName kindType = ParameterizedTypeName.get(KIND, witnessType, typeA);
    classBuilder.addField(
        FieldSpec.builder(kindType, "kind", Modifier.PRIVATE, Modifier.FINAL).build());

    // Add monad field
    ParameterizedTypeName monadType = ParameterizedTypeName.get(MONAD, witnessType);
    classBuilder.addField(
        FieldSpec.builder(monadType, "monad", Modifier.PRIVATE, Modifier.FINAL).build());

    // Add monadError field if recoverable. Only then is the error type one a MonadError can take:
    // a primitive one draws a note, and generates no recovery.
    Optional<ParameterizedTypeName> monadErrorType =
        recovers
            ? Optional.of(ParameterizedTypeName.get(MONAD_ERROR, witnessType, errorType))
            : Optional.empty();
    monadErrorType.ifPresent(
        type ->
            classBuilder.addField(
                FieldSpec.builder(type, "monadError", Modifier.PRIVATE, Modifier.FINAL).build()));

    // Add constructor
    classBuilder.addMethod(buildConstructor(kindType, monadType, monadErrorType));

    // Add factory methods. A MonadError is a Monad, so at RECOVERABLE of and pure take it alone,
    // and the forms that take a Monad beside it are deprecated.
    monadErrorType.ifPresentOrElse(
        type -> {
          classBuilder.addMethod(buildRecoverableOfFactory(pathClassName, kindType, type, typeA));
          classBuilder.addMethod(
              buildDeprecatedOfFactory(pathClassName, kindType, monadType, type, typeA));
          classBuilder.addMethod(buildRecoverablePureFactory(pathClassName, type, typeA));
          classBuilder.addMethod(buildDeprecatedPureFactory(pathClassName, monadType, type, typeA));
        },
        () -> {
          classBuilder.addMethod(buildOfFactory(pathClassName, kindType, monadType, typeA));
          classBuilder.addMethod(buildPureFactory(pathClassName, monadType, typeA));
        });

    // Add run() method
    classBuilder.addMethod(buildRunMethod(kindType));

    // Add runKind() method
    classBuilder.addMethod(buildRunKindMethod(kindType));

    // Determine if monadError should be passed to constructor
    boolean includeMonadError = recovers;

    // Add Composable methods: map, peek
    classBuilder.addMethod(buildMapMethod(pathClassName, witnessType, typeA, includeMonadError));
    classBuilder.addMethod(buildPeekMethod(pathClassName, typeA));

    // Add Chainable methods if applicable: via, then, flatMap
    if (isChainable(capability)) {
      classBuilder.addMethod(buildViaMethod(pathClassName, witnessType, typeA, includeMonadError));
      classBuilder.addMethod(buildThenMethod(pathClassName, typeA));
      classBuilder.addMethod(buildFlatMapMethod(pathClassName, typeA));
    }

    // Add Combinable methods if applicable: zipWith
    if (isCombinable(capability)) {
      classBuilder.addMethod(
          buildZipWithMethod(pathClassName, witnessType, typeA, includeMonadError));
      classBuilder.addMethod(buildZipWithMismatchMethod(pathClassName));
      classBuilder.addMethod(buildPathTypeNameMethod());
    }

    // Add Recoverable methods if applicable: recover, recoverWith, mapError
    if (recovers) {
      classBuilder.addMethod(buildRecoverMethod(pathClassName, errorType, typeA));
      classBuilder.addMethod(buildRecoverWithMethod(pathClassName, errorType, typeA));
      classBuilder.addMethod(buildMapErrorMethod(pathClassName, errorType, typeA));
    }

    // Add equals, hashCode, toString
    classBuilder.addMethod(buildEqualsMethod(pathClassName, typeA));
    classBuilder.addMethod(buildHashCodeMethod());
    classBuilder.addMethod(buildToStringMethod(pathClassName));

    // Write the file
    JavaFile javaFile =
        JavaFile.builder(packageName, classBuilder.build())
            .addFileComment("Generated by PathSourceProcessor. Do not edit.")
            .build();

    GeneratedNames.write(
        processingEnv,
        sourceElement,
        "@PathSource",
        javaFile,
        renamePath(processingEnv.getElementUtils(), suffix));
  }

  /**
   * Refuses a suffix that cannot name a class: one that does not continue a Java identifier, and
   * one that makes a name Java reserves.
   */
  private boolean checkSuffix(
      TypeElement source, AnnotationMirror mirror, String suffix, String pathClassName) {
    String problem;
    String fix;
    if (!SourceVersion.isIdentifier(pathClassName)
        || pathClassName.codePoints().anyMatch(Character::isIdentifierIgnorable)) {
      problem = "which is not a Java identifier";
      fix =
          "Remove suffix to use the default \"Path\", or give a suffix of letters, digits, '_' or"
              + " '$'.";
    } else if (SourceVersion.isKeyword(pathClassName)
        || RESTRICTED_TYPE_NAMES.contains(pathClassName)) {
      problem = "which Java does not allow as the name of a class";
      fix = "Remove suffix to use the default \"Path\", or give a suffix that makes another name.";
    } else {
      return true;
    }
    report(
        Diagnostic.Kind.ERROR,
        source,
        mirror,
        "suffix",
        "suffix "
            + processingEnv.getElementUtils().getConstantExpression(suffix)
            + " would name the generated Path '"
            + pathClassName
            + "', "
            + problem,
        "The Path class is named with the annotated type's name followed by the suffix.",
        fix);
    return false;
  }

  /**
   * Refuses a Path class name another type already has: the annotated type's own, where an empty
   * suffix leaves it in its package, or a class no HKJ generator wrote, whether declared in source
   * or read from a class file, which {@link GeneratedNames} refuses as every generator does. A
   * class carrying {@code @Generated}, such as the Path a previous build wrote, is not in the way.
   */
  private boolean checkNameIsFree(
      TypeElement source,
      AnnotationMirror mirror,
      String suffix,
      String packageName,
      String pathClassName) {
    Elements elements = processingEnv.getElementUtils();
    ClassName name = ClassName.get(packageName, pathClassName);
    if (source.equals(elements.getTypeElement(name.canonicalName()))) {
      // Only an empty suffix names the type itself, and the default is "Path", so it is written.
      report(
          Diagnostic.Kind.ERROR,
          source,
          mirror,
          "suffix",
          "suffix "
              + elements.getConstantExpression(suffix)
              + " would name the generated Path '"
              + name.canonicalName()
              + "'",
          "That is the type it is generated for.",
          "Give a non-empty suffix, remove suffix to use the default \"Path\", or set a"
              + " targetPackage to write the Path elsewhere.");
      return false;
    }
    return !GeneratedNames.refusesTaken(
        processingEnv,
        source,
        mirror,
        ProcessorUtils.getAnnotationValue(mirror, "suffix"),
        "@PathSource",
        name,
        renamePath(elements, suffix));
  }

  /** How else the Path could take another name, as a clause. */
  private static String renamePath(Elements elements, String suffix) {
    return "set a suffix other than "
        + elements.getConstantExpression(suffix)
        + ", or a targetPackage to write the Path into another package";
  }

  /** Refuses a targetPackage that is not a package name. */
  private boolean checkTargetPackage(
      TypeElement source, AnnotationMirror mirror, String targetPackage) {
    if (targetPackage.isEmpty() || SourceVersion.isName(targetPackage)) {
      return true;
    }
    report(
        Diagnostic.Kind.ERROR,
        source,
        mirror,
        "targetPackage",
        "targetPackage "
            + processingEnv.getElementUtils().getConstantExpression(targetPackage)
            + " is not a package name",
        "The generated Path is written into that package.",
        "Remove targetPackage to write it beside '"
            + source.getSimpleName()
            + "', or give a package name such as \"com.example.paths\".");
    return false;
  }

  /**
   * Refuses a witness no generated Path can wrap a Kind of: one that is not a class, such as {@code
   * int.class}; one a class literal names only raw; and one that is not a witness of one type
   * parameter, since the Path takes a {@code Monad} over it.
   */
  private boolean checkWitness(TypeElement source, AnnotationMirror mirror, TypeMirror witness) {
    String name = ProcessorUtils.simpleTypeName(witness);
    String what;
    String why;
    String fix = "Name the effect's witness marker, such as BoxKind.Witness.class.";
    if (notAClass(witness)) {
      what = "witness '" + name + "' is not a class";
      why =
          "The witness is the marker class the effect's Kind is indexed by, and the generated Path"
              + " wraps a Kind of it.";
    } else if (ProcessorUtils.firstRawIn(witness) != null) {
      what = "witness " + rawProblem(witness);
      why =
          "The generated Path would wrap a Kind of the raw witness, which no Kind of a"
              + " parameterised one could be passed as.";
      fix =
          "Name a witness without type parameters, or use GenericPath, which takes a Kind of the"
              + " witness with its type arguments.";
    } else if (!unaryWitness(witness)) {
      what = "witness '" + name + "' is not a witness of one type parameter";
      why =
          "The generated Path wraps a Kind of it and takes a Monad over it, which both need it to"
              + " implement WitnessArity<TypeArity.Unary>.";
    } else {
      return true;
    }
    report(Diagnostic.Kind.ERROR, source, mirror, "witness", what, why, fix);
    return false;
  }

  /**
   * Whether the witness implements {@code WitnessArity<TypeArity.Unary>}. Without hkj-api on the
   * classpath there is nothing to check it against, and the generated file reports the Kind it
   * cannot find. A witness javac hides (see {@link WaitingEffects#stale}) shows no supertypes, so
   * javac's compile of the Path checks it instead.
   *
   * <p>Nor is javac asked about a witness with a supertype that reads as an error type, a hidden
   * one or one a class file names that the classpath lacks: asking whether such a witness is a
   * subtype leaves javac's own compile reading it without that supertype, so the generated Path
   * then fails to compile. Its arity is read from the supertypes that resolve instead (see {@link
   * #arityGiven}). One naming {@code WitnessArity} gives it, as a type implements that interface
   * once; where none does, the arity may come through the one that does not resolve, and javac's
   * compile of the Path checks it.
   */
  private boolean unaryWitness(TypeMirror witness) {
    Elements elements = processingEnv.getElementUtils();
    TypeElement arity = elements.getTypeElement("org.higherkindedj.hkt.WitnessArity");
    if (arity == null || waiting.stale(witness)) {
      return true;
    }
    // TypeArity ships beside WitnessArity, so its Unary is present wherever WitnessArity is.
    TypeElement unary = elements.getTypeElement("org.higherkindedj.hkt.TypeArity.Unary");
    Types types = processingEnv.getTypeUtils();
    List<WaitingEffects.Supertype> supertypes = supertypesOf(witness);
    if (supertypes.stream().noneMatch(supertype -> supertype.type().getKind() == TypeKind.ERROR)) {
      return types.isSubtype(witness, types.getDeclaredType(arity, unary.asType()));
    }
    return arityGiven(supertypes, arity)
        // A raw WitnessArity names no arity, so it gives none.
        .map(
            given ->
                given.stream().anyMatch(argument -> types.isSameType(argument, unary.asType())))
        .orElse(true);
  }

  /**
   * The type arguments the first clause naming {@code WitnessArity} passes it, among supertypes
   * read nearest first (see {@link WaitingEffects#supertypesOf}), or none where no clause that
   * resolves names it. A clause names its declaration's type parameters, such as {@code A} in
   * {@code Arity<A> extends WitnessArity<A>}, so each is read as what the clause naming that
   * declaration passes it, and a raw clause passes none. That reads the supertypes alone, as javac
   * is not asked (see {@link #unaryWitness}).
   */
  private static Optional<List<TypeMirror>> arityGiven(
      List<WaitingEffects.Supertype> supertypes, TypeElement arity) {
    // Read nearest first, a declaration's clauses come after the clause naming it, so what that
    // clause passes is known by then. The witness, being no generic type, is passed nothing.
    Map<Element, Map<Element, TypeMirror>> passed = new HashMap<>();
    for (WaitingEffects.Supertype supertype : supertypes) {
      if (supertype.type().getKind() != TypeKind.DECLARED) {
        continue;
      }
      DeclaredType clause = (DeclaredType) supertype.type();
      Map<Element, TypeMirror> given = passed.getOrDefault(supertype.declaration(), Map.of());
      List<TypeMirror> arguments =
          clause.getTypeArguments().stream()
              .map(
                  argument ->
                      argument.getKind() == TypeKind.TYPEVAR
                          ? given.getOrDefault(((TypeVariable) argument).asElement(), argument)
                          : argument)
              .toList();
      TypeElement declaration = (TypeElement) clause.asElement();
      if (declaration.equals(arity)) {
        return Optional.of(arguments);
      }
      List<? extends TypeParameterElement> parameters = declaration.getTypeParameters();
      passed.putIfAbsent(
          declaration,
          IntStream.range(0, arguments.size())
              .boxed()
              .collect(Collectors.toUnmodifiableMap(parameters::get, arguments::get)));
    }
    return Optional.empty();
  }

  /**
   * How a type a class literal names only raw is raw: generic itself, or naming a generic type as
   * an array's component or an inner class's enclosing type.
   */
  private String rawProblem(TypeMirror type) {
    TypeElement raw = ProcessorUtils.firstRawIn(type);
    String name = ProcessorUtils.simpleTypeName(type);
    return type instanceof DeclaredType declared && declared.asElement().equals(raw)
        ? "'" + name + "' is generic, and a class literal can name only its raw type"
        : "'"
            + name
            + "' names the generic '"
            + ProcessorUtils.simpleTypeName(processingEnv.getTypeUtils().erasure(raw.asType()))
            + "', and a class literal can name only its raw type";
  }

  /**
   * Refuses an errorType a capability that recovers cannot take: the Path takes a MonadError over
   * it, whose error type must be a reference type, and a class literal can name a generic type only
   * raw, so no MonadError over a parameterised one could be passed.
   */
  private boolean checkErrorType(
      TypeElement source, AnnotationMirror mirror, TypeMirror errorType) {
    if (usableErrorType(errorType)) {
      return true;
    }
    boolean primitive = ProcessorUtils.firstRawIn(errorType) == null;
    report(
        Diagnostic.Kind.ERROR,
        source,
        mirror,
        "errorType",
        "errorType " + errorTypeProblem(errorType),
        primitive
            ? "Recovery takes a MonadError over the error type, and a type argument must be a"
                + " reference type."
            : "The generated of and pure would take a MonadError over the raw type, so a"
                + " MonadError over a parameterised one could not be passed to them.",
        primitive
            ? "Use a reference type for the error, such as a record describing it, or remove"
                + " errorType."
            : "Use a non-generic error type, such as a record with a '"
                + ProcessorUtils.simpleTypeName(errorType)
                + "' component, or remove errorType.");
    return false;
  }

  /** Why an errorType no recovering Path can take is unusable. */
  private String errorTypeProblem(TypeMirror errorType) {
    return ProcessorUtils.firstRawIn(errorType) == null
        ? "'" + ProcessorUtils.simpleTypeName(errorType) + "' is not a reference type"
        : rawProblem(errorType);
  }

  private static boolean notAClass(TypeMirror type) {
    return type.getKind().isPrimitive()
        || type.getKind() == TypeKind.VOID
        || type.getKind() == TypeKind.ARRAY;
  }

  private static boolean usableErrorType(TypeMirror type) {
    return !type.getKind().isPrimitive()
        && type.getKind() != TypeKind.VOID
        && ProcessorUtils.firstRawIn(type) == null;
  }

  /**
   * Notes an errorType and a capability that do not generate recovery methods together: an
   * errorType with a capability below RECOVERABLE is not used, and RECOVERABLE without one has no
   * error type to recover from. A note rather than a warning, since the Path generated either way
   * is sound, and javac's {@code @SuppressWarnings} does not reach a processor's warning, so a
   * warning would fail a {@code -Werror} build.
   */
  private void noteRecoveryMismatch(
      TypeElement source,
      AnnotationMirror mirror,
      PathSource.Capability capability,
      boolean hasErrorType,
      TypeMirror witness,
      TypeMirror errorType,
      String pathClassName) {
    boolean recoverable = isRecoverable(capability);
    if (hasErrorType && !recoverable) {
      String errorName = ProcessorUtils.simpleTypeName(errorType);
      report(
          Diagnostic.Kind.NOTE,
          source,
          mirror,
          "errorType",
          "errorType '" + errorName + "' has no effect on the generated '" + pathClassName + "'",
          (ProcessorUtils.getAnnotationValue(mirror, "capability") == null
                  ? "The default capability, " + capability + ","
                  : "Capability " + capability)
              + " generates no recovery methods; recover, recoverWith and mapError are generated"
              + " only for RECOVERABLE.",
          usableErrorType(errorType)
              ? "For them, set capability = PathSource.Capability.RECOVERABLE: of and pure then"
                  + " take a MonadError<"
                  + ProcessorUtils.simpleTypeName(witness)
                  + ", "
                  + errorName
                  + "> in place of the Monad, so a call passing a Monad that is not also a"
                  + " MonadError must change. Otherwise remove errorType."
              : "Remove errorType; RECOVERABLE would refuse it, since "
                  + errorTypeProblem(errorType)
                  + ".");
    } else if (!hasErrorType && recoverable) {
      report(
          Diagnostic.Kind.NOTE,
          source,
          mirror,
          "capability",
          "capability "
              + capability
              + " generates no recovery methods on '"
              + pathClassName
              + "' without an errorType",
          "The methods recover, recoverWith and mapError are typed by the error type, so the Path"
              + " gets CHAINABLE's methods only.",
          "Set errorType to the effect's error type, or use capability ="
              + " PathSource.Capability.CHAINABLE, which generates the same class.");
    }
  }

  /**
   * Notes a witness that {@code @EffectAlgebra} generates: the algebra comes with a Functor and no
   * Monad to pass to the Path's of and pure. A note rather than an error, since the Path is sound,
   * and a Monad written by hand is not ruled out.
   */
  private void noteEffectAlgebra(
      TypeElement source,
      AnnotationMirror mirror,
      TypeMirror witness,
      TypeElement algebra,
      String pathClassName) {
    String name = algebra.getSimpleName().toString();
    report(
        Diagnostic.Kind.NOTE,
        source,
        mirror,
        "witness",
        "'"
            + pathClassName
            + "' needs a Monad<"
            + ProcessorUtils.simpleTypeName(witness)
            + ">, and the effect algebra '"
            + name
            + "' has a Functor only",
        "The Path's of and pure take that Monad, and @EffectAlgebra generates none, since an"
            + " algebra's operations are instructions: Free chains them, and an interpreter runs"
            + " them.",
        "Build programs from "
            + name
            + "Ops and wrap each in a FreePath with Path.free(program, "
            + name
            + "Functor.instance()), then remove @PathSource.");
  }

  /** Reports in the what/why/fix format, at the value the attribute is written with. */
  private void report(
      Diagnostic.Kind kind,
      TypeElement source,
      AnnotationMirror mirror,
      String attribute,
      String what,
      String why,
      String fix) {
    processingEnv
        .getMessager()
        .printMessage(
            kind,
            Diagnostics.format("@PathSource", what, why, fix),
            source,
            mirror,
            ProcessorUtils.getAnnotationValue(mirror, attribute));
  }

  // Package-private for tests.
  static TypeMirror getWitnessType(PathSource annotation) {
    try {
      annotation.witness();
      throw new AssertionError("Should have thrown MirroredTypeException");
    } catch (MirroredTypeException e) {
      return e.getTypeMirror();
    }
  }

  // Package-private for tests.
  static TypeMirror getErrorType(PathSource annotation) {
    try {
      annotation.errorType();
      throw new AssertionError("Should have thrown MirroredTypeException");
    } catch (MirroredTypeException e) {
      return e.getTypeMirror();
    }
  }

  /**
   * The capability interface a generated Path implements. Chainable and Recoverable are sealed, so
   * above COMPOSABLE it implements Combinable, and declares via/flatMap/then (and
   * recover/recoverWith/mapError) itself.
   */
  private static TypeName capabilityInterface(
      PathSource.Capability capability, TypeVariableName typeA, String pathClassName) {
    if (capability == PathSource.Capability.COMPOSABLE) {
      return ParameterizedTypeName.get(COMPOSABLE, typeA);
    }
    return ParameterizedTypeName.get(COMBINABLE, family(pathClassName), typeA);
  }

  /** The Path family a generated class names in Combinable: itself, with its value unknown. */
  private static TypeName family(String pathClassName) {
    return ParameterizedTypeName.get(
        ClassName.get("", pathClassName), WildcardTypeName.subtypeOf(Object.class));
  }

  private boolean isChainable(PathSource.Capability capability) {
    return capability == PathSource.Capability.CHAINABLE
        || capability == PathSource.Capability.RECOVERABLE;
  }

  private boolean isCombinable(PathSource.Capability capability) {
    return capability != PathSource.Capability.COMPOSABLE;
  }

  private boolean isRecoverable(PathSource.Capability capability) {
    return capability == PathSource.Capability.RECOVERABLE;
  }

  private MethodSpec buildConstructor(
      ParameterizedTypeName kindType,
      ParameterizedTypeName monadType,
      Optional<ParameterizedTypeName> monadErrorType) {
    MethodSpec.Builder builder =
        MethodSpec.constructorBuilder()
            .addModifiers(Modifier.PRIVATE)
            .addParameter(kindType, "kind")
            .addParameter(monadType, "monad")
            .addStatement(
                "this.kind = $T.requireNonNull(kind, $S)", OBJECTS, "kind must not be null")
            .addStatement(
                "this.monad = $T.requireNonNull(monad, $S)", OBJECTS, "monad must not be null");
    monadErrorType.ifPresent(
        type ->
            builder
                .addParameter(type, "monadError")
                .addStatement(
                    "this.monadError = $T.requireNonNull(monadError, $S)",
                    OBJECTS,
                    "monadError must not be null"));
    return builder.build();
  }

  private static MethodSpec.Builder factory(
      String name, String pathClassName, TypeVariableName typeA) {
    return MethodSpec.methodBuilder(name)
        .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
        .addTypeVariable(typeA)
        .returns(ParameterizedTypeName.get(ClassName.get("", pathClassName), typeA));
  }

  private MethodSpec buildOfFactory(
      String pathClassName,
      ParameterizedTypeName kindType,
      ParameterizedTypeName monadType,
      TypeVariableName typeA) {
    return factory("of", pathClassName, typeA)
        .addParameter(kindType, "kind")
        .addParameter(monadType, "monad")
        .addJavadoc(
            "Creates a new $L wrapping the given Kind value.\n\n"
                + "@param kind the Kind value to wrap; must not be null\n"
                + "@param monad the Monad instance; must not be null\n"
                + "@param <A> the value type\n"
                + "@return a new $L\n",
            pathClassName,
            pathClassName)
        .addStatement("return new $L<>(kind, monad)", pathClassName)
        .build();
  }

  private MethodSpec buildPureFactory(
      String pathClassName, ParameterizedTypeName monadType, TypeVariableName typeA) {
    return factory("pure", pathClassName, typeA)
        .addParameter(typeA, "value")
        .addParameter(monadType, "monad")
        .addJavadoc(
            "Creates a new $L containing the given value.\n\n"
                + "@param value the value to wrap\n"
                + "@param monad the Monad instance; must not be null\n"
                + "@param <A> the value type\n"
                + "@return a new $L\n",
            pathClassName,
            pathClassName)
        .addStatement("$T.requireNonNull(monad, $S)", OBJECTS, "monad must not be null")
        .addStatement("return new $L<>(monad.of(value), monad)", pathClassName)
        .build();
  }

  /** At RECOVERABLE, of takes the MonadError alone, which composes the Path as its Monad too. */
  private MethodSpec buildRecoverableOfFactory(
      String pathClassName,
      ParameterizedTypeName kindType,
      ParameterizedTypeName monadErrorType,
      TypeVariableName typeA) {
    return factory("of", pathClassName, typeA)
        .addParameter(kindType, "kind")
        .addParameter(monadErrorType, "monadError")
        .addJavadoc(
            "Creates a new $L wrapping the given Kind value.\n\n"
                + "@param kind the Kind value to wrap; must not be null\n"
                + "@param monadError the MonadError instance, which composes the Path as its Monad"
                + " and recovers from its errors; must not be null\n"
                + "@param <A> the value type\n"
                + "@return a new $L\n",
            pathClassName,
            pathClassName)
        .addStatement("$T.requireNonNull(kind, $S)", OBJECTS, "kind must not be null")
        .addStatement("$T.requireNonNull(monadError, $S)", OBJECTS, "monadError must not be null")
        .addStatement("return new $L<>(kind, monadError, monadError)", pathClassName)
        .build();
  }

  /** At RECOVERABLE, pure takes the MonadError alone, which composes the Path as its Monad too. */
  private MethodSpec buildRecoverablePureFactory(
      String pathClassName, ParameterizedTypeName monadErrorType, TypeVariableName typeA) {
    return factory("pure", pathClassName, typeA)
        .addParameter(typeA, "value")
        .addParameter(monadErrorType, "monadError")
        .addJavadoc(
            "Creates a new $L containing the given value.\n\n"
                + "@param value the value to wrap\n"
                + "@param monadError the MonadError instance, which composes the Path as its Monad"
                + " and recovers from its errors; must not be null\n"
                + "@param <A> the value type\n"
                + "@return a new $L\n",
            pathClassName,
            pathClassName)
        .addStatement("$T.requireNonNull(monadError, $S)", OBJECTS, "monadError must not be null")
        .addStatement(
            "return new $L<>(monadError.of(value), monadError, monadError)", pathClassName)
        .build();
  }

  /**
   * The form of of that RECOVERABLE generated before 0.6.0, deprecated for removal. It keeps its
   * body, so a caller that passes two instances still composes with the one and recovers with the
   * other until it moves to the one-instance form.
   */
  private MethodSpec buildDeprecatedOfFactory(
      String pathClassName,
      ParameterizedTypeName kindType,
      ParameterizedTypeName monadType,
      ParameterizedTypeName monadErrorType,
      TypeVariableName typeA) {
    return factory("of", pathClassName, typeA)
        .addAnnotation(DEPRECATED_FOR_REMOVAL)
        .addParameter(kindType, "kind")
        .addParameter(monadType, "monad")
        .addParameter(monadErrorType, "monadError")
        .addJavadoc(
            "Creates a new $L wrapping the given Kind value.\n\n"
                + "@param kind the Kind value to wrap; must not be null\n"
                + "@param monad the Monad instance; must not be null\n"
                + "@param monadError the MonadError instance; must not be null\n"
                + "@param <A> the value type\n"
                + "@return a new $L\n"
                + "@deprecated Higher-Kinded-J generates this form deprecated from 0.6.0, and no"
                + " longer from 0.7.0. A {@code MonadError} is a {@code Monad}, so pass it alone to"
                + " {@link #of($T, $T)}, which composes the Path with it as well.\n",
            pathClassName,
            pathClassName,
            KIND,
            MONAD_ERROR)
        .addStatement("return new $L<>(kind, monad, monadError)", pathClassName)
        .build();
  }

  /**
   * The form of pure that RECOVERABLE generated before 0.6.0, deprecated for removal. It keeps its
   * body, as {@link #buildDeprecatedOfFactory} does.
   */
  private MethodSpec buildDeprecatedPureFactory(
      String pathClassName,
      ParameterizedTypeName monadType,
      ParameterizedTypeName monadErrorType,
      TypeVariableName typeA) {
    return factory("pure", pathClassName, typeA)
        .addAnnotation(DEPRECATED_FOR_REMOVAL)
        .addParameter(typeA, "value")
        .addParameter(monadType, "monad")
        .addParameter(monadErrorType, "monadError")
        .addJavadoc(
            "Creates a new $L containing the given value.\n\n"
                + "@param value the value to wrap\n"
                + "@param monad the Monad instance; must not be null\n"
                + "@param monadError the MonadError instance; must not be null\n"
                + "@param <A> the value type\n"
                + "@return a new $L\n"
                + "@deprecated Higher-Kinded-J generates this form deprecated from 0.6.0, and no"
                + " longer from 0.7.0. A {@code MonadError} is a {@code Monad}, so pass it alone to"
                + " {@link #pure(Object, $T)}, which composes the Path with it as well.\n",
            pathClassName,
            pathClassName,
            MONAD_ERROR)
        .addStatement("$T.requireNonNull(monad, $S)", OBJECTS, "monad must not be null")
        .addStatement("return new $L<>(monad.of(value), monad, monadError)", pathClassName)
        .build();
  }

  private MethodSpec buildRunMethod(ParameterizedTypeName kindType) {
    return MethodSpec.methodBuilder("run")
        .addModifiers(Modifier.PUBLIC)
        .returns(kindType)
        .addJavadoc("Returns the underlying Kind value.\n\n@return the wrapped Kind\n")
        .addStatement("return kind")
        .build();
  }

  private MethodSpec buildRunKindMethod(ParameterizedTypeName kindType) {
    return MethodSpec.methodBuilder("runKind")
        .addModifiers(Modifier.PUBLIC)
        .returns(kindType)
        .addJavadoc(
            "Returns the underlying Kind value (alias for run).\n\n@return the wrapped Kind\n")
        .addStatement("return kind")
        .build();
  }

  private MethodSpec buildMapMethod(
      String pathClassName,
      TypeName witnessType,
      TypeVariableName typeA,
      boolean includeMonadError) {
    TypeVariableName typeB = TypeVariableName.get("B");
    ClassName pathClass = ClassName.get("", pathClassName);

    String constructorArgs =
        includeMonadError
            ? "return new $L<>(monad.map(mapper, kind), monad, monadError)"
            : "return new $L<>(monad.map(mapper, kind), monad)";

    return MethodSpec.methodBuilder("map")
        .addAnnotation(Override.class)
        .addModifiers(Modifier.PUBLIC)
        .addTypeVariable(typeB)
        .returns(ParameterizedTypeName.get(pathClass, typeB))
        .addParameter(
            ParameterizedTypeName.get(
                FUNCTION, WildcardTypeName.supertypeOf(typeA), WildcardTypeName.subtypeOf(typeB)),
            "mapper")
        .addJavadoc(
            "Transforms the value using the given function.\n\n"
                + "@param mapper the transformation function; must not be null\n"
                + "@param <B> the result type\n"
                + "@return a new $L with the transformed value\n",
            pathClassName)
        .addStatement("$T.requireNonNull(mapper, $S)", OBJECTS, "mapper must not be null")
        .addStatement(constructorArgs, pathClassName)
        .build();
  }

  /**
   * The generated {@code peek} maps the action over the wrapped Kind, so it runs when the effect
   * does, as {@code GenericPath}'s does: discarding the mapped Kind would lose the action on a lazy
   * witness.
   */
  private MethodSpec buildPeekMethod(String pathClassName, TypeVariableName typeA) {
    ClassName pathClass = ClassName.get("", pathClassName);

    return MethodSpec.methodBuilder("peek")
        .addAnnotation(Override.class)
        .addModifiers(Modifier.PUBLIC)
        .returns(ParameterizedTypeName.get(pathClass, typeA))
        .addParameter(
            ParameterizedTypeName.get(CONSUMER, WildcardTypeName.supertypeOf(typeA)), "consumer")
        .addJavadoc(
            "Performs an action on the value, when the effect produces it, without transforming"
                + " it.\n\n"
                + "@param consumer the action to perform; must not be null\n"
                + "@return a new $L over the same value that performs the action\n",
            pathClassName)
        .addStatement("$T.requireNonNull(consumer, $S)", OBJECTS, "consumer must not be null")
        .addStatement("return map(a -> { consumer.accept(a); return a; })")
        .build();
  }

  private MethodSpec buildViaMethod(
      String pathClassName,
      TypeName witnessType,
      TypeVariableName typeA,
      boolean includeMonadError) {
    TypeVariableName typeB = TypeVariableName.get("B");
    ClassName pathClass = ClassName.get("", pathClassName);

    String constructorArgs =
        includeMonadError
            ? "return new $L<>(result, monad, monadError)"
            : "return new $L<>(result, monad)";

    return MethodSpec.methodBuilder("via")
        .addModifiers(Modifier.PUBLIC)
        .addTypeVariable(typeB)
        .returns(ParameterizedTypeName.get(pathClass, typeB))
        .addParameter(
            ParameterizedTypeName.get(
                FUNCTION,
                WildcardTypeName.supertypeOf(typeA),
                WildcardTypeName.subtypeOf(ParameterizedTypeName.get(pathClass, typeB))),
            "mapper")
        .addJavadoc(
            "Chains a dependent computation.\n\n"
                + "@param mapper the function producing the next path; must not be null\n"
                + "@param <B> the result type\n"
                + "@return a new $L with the chained result\n",
            pathClassName)
        .addStatement("$T.requireNonNull(mapper, $S)", OBJECTS, "mapper must not be null")
        .addCode(
            CodeBlock.builder()
                .add("@SuppressWarnings(\"unchecked\")\n")
                .addStatement(
                    "$T<$T, $T> result = monad.flatMap(a -> {\n"
                        + "  $L<$T> next = mapper.apply(a);\n"
                        + "  if (next == null) {\n"
                        + "    throw new $T($S);\n"
                        + "  }\n"
                        + "  return next.kind;\n"
                        + "}, kind)",
                    KIND,
                    witnessType,
                    typeB,
                    pathClassName,
                    typeB,
                    NullPointerException.class,
                    "mapper must not return null")
                .build())
        .addStatement(constructorArgs, pathClassName)
        .build();
  }

  private MethodSpec buildThenMethod(String pathClassName, TypeVariableName typeA) {
    TypeVariableName typeB = TypeVariableName.get("B");
    ClassName pathClass = ClassName.get("", pathClassName);

    return MethodSpec.methodBuilder("then")
        .addModifiers(Modifier.PUBLIC)
        .addTypeVariable(typeB)
        .returns(ParameterizedTypeName.get(pathClass, typeB))
        .addParameter(
            ParameterizedTypeName.get(
                SUPPLIER, WildcardTypeName.subtypeOf(ParameterizedTypeName.get(pathClass, typeB))),
            "supplier")
        .addJavadoc(
            "Sequences a computation, discarding this path's value.\n\n"
                + "@param supplier the supplier of the next path; must not be null\n"
                + "@param <B> the result type\n"
                + "@return a new $L with the sequenced result\n",
            pathClassName)
        .addStatement("$T.requireNonNull(supplier, $S)", OBJECTS, "supplier must not be null")
        .addStatement("return via(ignored -> supplier.get())")
        .build();
  }

  private MethodSpec buildFlatMapMethod(String pathClassName, TypeVariableName typeA) {
    TypeVariableName typeB = TypeVariableName.get("B");
    ClassName pathClass = ClassName.get("", pathClassName);

    return MethodSpec.methodBuilder("flatMap")
        .addModifiers(Modifier.PUBLIC)
        .addTypeVariable(typeB)
        .returns(ParameterizedTypeName.get(pathClass, typeB))
        .addParameter(
            ParameterizedTypeName.get(
                FUNCTION,
                WildcardTypeName.supertypeOf(typeA),
                WildcardTypeName.subtypeOf(ParameterizedTypeName.get(pathClass, typeB))),
            "mapper")
        .addJavadoc(
            "Alias for {@link #via}.\n\n"
                + "@param mapper the function producing the next path; must not be null\n"
                + "@param <B> the result type\n"
                + "@return a new $L with the chained result\n",
            pathClassName)
        .addStatement("return via(mapper)")
        .build();
  }

  private MethodSpec buildZipWithMethod(
      String pathClassName,
      TypeName witnessType,
      TypeVariableName typeA,
      boolean includeMonadError) {
    TypeVariableName typeB = TypeVariableName.get("B");
    TypeVariableName typeC = TypeVariableName.get("C");
    ClassName pathClass = ClassName.get("", pathClassName);

    String constructorArgs =
        includeMonadError
            ? "return new $L<>(result, monad, monadError)"
            : "return new $L<>(result, monad)";

    return MethodSpec.methodBuilder("zipWith")
        .addAnnotation(Override.class)
        .addModifiers(Modifier.PUBLIC)
        .addTypeVariable(typeB)
        .addTypeVariable(typeC)
        .returns(ParameterizedTypeName.get(pathClass, typeC))
        .addParameter(
            ParameterizedTypeName.get(
                COMBINABLE, WildcardTypeName.subtypeOf(family(pathClassName)), typeB),
            "other")
        .addParameter(
            ParameterizedTypeName.get(
                BI_FUNCTION,
                WildcardTypeName.supertypeOf(typeA),
                WildcardTypeName.supertypeOf(typeB),
                WildcardTypeName.subtypeOf(typeC)),
            "combiner")
        .addJavadoc(
            "Combines this path with another $L using a binary function.\n\n"
                + "@param other the other path, which must be an instance of $L; must not be null\n"
                + "@param combiner the combining function; must not be null\n"
                + "@param <B> the other path's value type\n"
                + "@param <C> the result type\n"
                + "@return a new $L with the combined result\n"
                + "@throws IllegalArgumentException if {@code other} is not an instance of $L\n",
            pathClassName,
            pathClassName,
            pathClassName,
            pathClassName)
        .addStatement("$T.requireNonNull(other, $S)", OBJECTS, "other must not be null")
        .addStatement("$T.requireNonNull(combiner, $S)", OBJECTS, "combiner must not be null")
        .addCode(
            CodeBlock.builder()
                .beginControlFlow("if (!(other instanceof $L<?> otherPath))", pathClassName)
                .addStatement("throw zipWithMismatch(other)")
                .endControlFlow()
                .add("@SuppressWarnings(\"unchecked\")\n")
                .addStatement(
                    "$L<$T> typedOther = ($L<$T>) otherPath",
                    pathClassName,
                    typeB,
                    pathClassName,
                    typeB)
                .build())
        .addStatement(
            "$T<$T, $T> result = monad.flatMap(a -> monad.map(b -> combiner.apply(a, b), typedOther.kind), kind)",
            KIND,
            witnessType,
            typeC)
        .addStatement(constructorArgs, pathClassName)
        .build();
  }

  /**
   * Generates the same diagnostic as the built-in Paths' package-private PathTypeMismatch helper
   * for use in the generated Path's package.
   */
  private MethodSpec buildZipWithMismatchMethod(String pathClassName) {
    return MethodSpec.methodBuilder("zipWithMismatch")
        .addModifiers(Modifier.PRIVATE, Modifier.STATIC)
        .returns(IllegalArgumentException.class)
        .addParameter(Object.class, "other")
        .addStatement("$T<?> expectedType = $L.class", Class.class, pathClassName)
        .addStatement("$T<?> actualType = other.getClass()", Class.class)
        .addStatement("$T expectedName = pathTypeName(expectedType)", String.class)
        .addStatement("$T actualName = pathTypeName(actualType)", String.class)
        .beginControlFlow("if (expectedName.equals(actualName))")
        .addStatement("expectedName = expectedType.getName()")
        .addStatement("actualName = actualType.getName()")
        .endControlFlow()
        .addStatement(
            "return new $T($S + expectedName + $S + actualName + $S)",
            IllegalArgumentException.class,
            "Type mismatch in zipWith(): expected ",
            " but other was ",
            ". Each Path type can only combine with the same type. Use conversion methods"
                + " (toEitherPath, toMaybePath, etc.) or a Path factory to change types.")
        .build();
  }

  /** Generates the built-in Paths' naming rules for a type-mismatch message. */
  private MethodSpec buildPathTypeNameMethod() {
    return MethodSpec.methodBuilder("pathTypeName")
        .addModifiers(Modifier.PRIVATE, Modifier.STATIC)
        .returns(String.class)
        .addParameter(
            ParameterizedTypeName.get(
                ClassName.get(Class.class), WildcardTypeName.subtypeOf(Object.class)),
            "type")
        .beginControlFlow("if ($T.class.isAssignableFrom(type))", VTASK_PATH)
        .addStatement("return $T.class.getSimpleName()", VTASK_PATH)
        .endControlFlow()
        .beginControlFlow("if ($T.class.isAssignableFrom(type))", VSTREAM_PATH)
        .addStatement("return $T.class.getSimpleName()", VSTREAM_PATH)
        .endControlFlow()
        .addStatement("$T simpleName = type.getSimpleName()", String.class)
        .addStatement("return simpleName.isEmpty() ? type.getName() : simpleName")
        .build();
  }

  private MethodSpec buildRecoverMethod(
      String pathClassName, TypeName errorType, TypeVariableName typeA) {
    ClassName pathClass = ClassName.get("", pathClassName);

    return MethodSpec.methodBuilder("recover")
        .addModifiers(Modifier.PUBLIC)
        .returns(ParameterizedTypeName.get(pathClass, typeA))
        .addParameter(
            ParameterizedTypeName.get(
                FUNCTION,
                WildcardTypeName.supertypeOf(errorType),
                WildcardTypeName.subtypeOf(typeA)),
            "recovery")
        .addJavadoc(
            "Recovers from an error by providing an alternative value.\n\n"
                + "@param recovery the function to produce a recovery value; must not be null\n"
                + "@return a new $L with the recovered value\n",
            pathClassName)
        .addStatement("$T.requireNonNull(recovery, $S)", OBJECTS, "recovery must not be null")
        .addStatement(
            "return new $L<>(monadError.handleErrorWith(kind, e -> monad.of(recovery.apply(e))), monad, monadError)",
            pathClassName)
        .build();
  }

  private MethodSpec buildRecoverWithMethod(
      String pathClassName, TypeName errorType, TypeVariableName typeA) {
    ClassName pathClass = ClassName.get("", pathClassName);

    return MethodSpec.methodBuilder("recoverWith")
        .addModifiers(Modifier.PUBLIC)
        .returns(ParameterizedTypeName.get(pathClass, typeA))
        .addParameter(
            ParameterizedTypeName.get(
                FUNCTION,
                WildcardTypeName.supertypeOf(errorType),
                WildcardTypeName.subtypeOf(ParameterizedTypeName.get(pathClass, typeA))),
            "recovery")
        .addJavadoc(
            "Recovers from an error by providing an alternative path.\n\n"
                + "@param recovery the function to produce a recovery path; must not be null\n"
                + "@return a new $L with the recovered result\n",
            pathClassName)
        .addStatement("$T.requireNonNull(recovery, $S)", OBJECTS, "recovery must not be null")
        .addCode(
            CodeBlock.builder()
                .add("@SuppressWarnings(\"unchecked\")\n")
                .addStatement(
                    "var result = monadError.handleErrorWith(kind, e -> {\n"
                        + "  $L<$T> recovered = recovery.apply(e);\n"
                        + "  if (recovered == null) {\n"
                        + "    throw new $T($S);\n"
                        + "  }\n"
                        + "  return recovered.kind;\n"
                        + "})",
                    pathClassName,
                    typeA,
                    NullPointerException.class,
                    "recovery must not return null")
                .build())
        .addStatement("return new $L<>(result, monad, monadError)", pathClassName)
        .build();
  }

  private MethodSpec buildMapErrorMethod(
      String pathClassName, TypeName errorType, TypeVariableName typeA) {
    ClassName pathClass = ClassName.get("", pathClassName);

    return MethodSpec.methodBuilder("mapError")
        .addModifiers(Modifier.PUBLIC)
        .returns(ParameterizedTypeName.get(pathClass, typeA))
        .addParameter(
            ParameterizedTypeName.get(
                FUNCTION,
                WildcardTypeName.supertypeOf(errorType),
                WildcardTypeName.subtypeOf(errorType)),
            "mapper")
        .addJavadoc(
            "Transforms an error using the given function.\n\n"
                + "@param mapper the error transformation function; must not be null, and must not"
                + " return null\n"
                + "@return a new $L with the transformed error\n",
            pathClassName)
        .addStatement("$T.requireNonNull(mapper, $S)", OBJECTS, "mapper must not be null")
        .addStatement(
            "return new $L<>(monadError.handleErrorWith(kind, e -> monadError.raiseError($T.requireNonNull(mapper.apply(e), $S))), monad, monadError)",
            pathClassName,
            OBJECTS,
            "mapper must not return null")
        .build();
  }

  private MethodSpec buildEqualsMethod(String pathClassName, TypeVariableName typeA) {
    return MethodSpec.methodBuilder("equals")
        .addAnnotation(Override.class)
        .addModifiers(Modifier.PUBLIC)
        .returns(boolean.class)
        .addParameter(Object.class, "obj")
        .addStatement("if (this == obj) return true")
        .addStatement("if (!(obj instanceof $L<?> other)) return false", pathClassName)
        .addStatement("return kind.equals(other.kind)")
        .build();
  }

  private MethodSpec buildHashCodeMethod() {
    return MethodSpec.methodBuilder("hashCode")
        .addAnnotation(Override.class)
        .addModifiers(Modifier.PUBLIC)
        .returns(int.class)
        .addStatement("return kind.hashCode()")
        .build();
  }

  private MethodSpec buildToStringMethod(String pathClassName) {
    return MethodSpec.methodBuilder("toString")
        .addAnnotation(Override.class)
        .addModifiers(Modifier.PUBLIC)
        .returns(String.class)
        .addStatement("return $S + kind + $S", pathClassName + "(", ")")
        .build();
  }
}
