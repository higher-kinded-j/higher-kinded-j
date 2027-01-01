// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.optics.processing.effect;

import com.google.auto.service.AutoService;
import com.palantir.javapoet.*;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import javax.annotation.processing.AbstractProcessor;
import javax.annotation.processing.Processor;
import javax.annotation.processing.RoundEnvironment;
import javax.annotation.processing.SupportedAnnotationTypes;
import javax.lang.model.SourceVersion;
import javax.lang.model.element.*;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.type.TypeVariable;
import javax.lang.model.util.ElementFilter;
import javax.lang.model.util.Elements;
import javax.lang.model.util.Types;
import javax.tools.Diagnostic;
import org.higherkindedj.hkt.effect.annotation.EffectAlgebra;
import org.higherkindedj.optics.processing.internal.Diagnostics;
import org.higherkindedj.optics.processing.internal.GeneratedNames;
import org.higherkindedj.optics.processing.internal.HiddenTypes;
import org.higherkindedj.optics.processing.internal.Reachability;
import org.higherkindedj.optics.processing.internal.Reachability.Crossing;
import org.higherkindedj.optics.processing.util.ProcessorUtils;

/**
 * Annotation processor for {@link EffectAlgebra @EffectAlgebra} that generates HKT boilerplate for
 * sealed effect algebra interfaces.
 *
 * <p>For each annotated sealed interface {@code FooOp<A>}, generates:
 *
 * <ol>
 *   <li>{@code FooOpKind} — Kind marker interface with inner {@code Witness} class
 *   <li>{@code FooOpKindHelper} — Enum singleton with {@code widen()}/{@code narrow()} methods
 *   <li>{@code FooOpFunctor} — {@code Functor<Witness>} implementation
 *   <li>{@code FooOpOps} — Smart constructors plus {@code Bound} inner class
 *   <li>{@code FooOpInterpreter} — Abstract interpreter skeleton
 * </ol>
 *
 * @see EffectAlgebra
 */
@AutoService(Processor.class)
@SupportedAnnotationTypes("org.higherkindedj.hkt.effect.annotation.EffectAlgebra")
public class EffectAlgebraProcessor extends AbstractProcessor {

  @Override
  public SourceVersion getSupportedSourceVersion() {
    return SourceVersion.latestSupported();
  }

  /** Creates a new EffectAlgebraProcessor. */
  public EffectAlgebraProcessor() {}

  // -------------------------------------------------------------------------
  // Common type references
  // -------------------------------------------------------------------------

  private static final ClassName KIND = ClassName.get("org.higherkindedj.hkt", "Kind");
  private static final ClassName FUNCTOR = ClassName.get("org.higherkindedj.hkt", "Functor");
  private static final ClassName NATURAL = ClassName.get("org.higherkindedj.hkt", "Natural");
  private static final ClassName TYPE_ARITY = ClassName.get("org.higherkindedj.hkt", "TypeArity");
  private static final ClassName WITNESS_ARITY =
      ClassName.get("org.higherkindedj.hkt", "WitnessArity");
  private static final ClassName FREE = ClassName.get("org.higherkindedj.hkt.free", "Free");
  private static final ClassName INJECT = ClassName.get("org.higherkindedj.hkt.inject", "Inject");
  private static final ClassName VALIDATION =
      ClassName.get("org.higherkindedj.hkt.util.validation", "Validation");
  private static final ClassName OPERATION =
      ClassName.get("org.higherkindedj.hkt.util.validation", "Operation");
  private static final ClassName GENERATED =
      ClassName.get("org.higherkindedj.optics.annotations", "Generated");
  private static final ClassName NULL_MARKED =
      ClassName.get("org.jspecify.annotations", "NullMarked");
  private static final ClassName FUNCTION = ClassName.get("java.util.function", "Function");
  private static final ClassName OBJECTS = ClassName.get("java.util", "Objects");

  /**
   * The algebras waiting for a value or a type a later round brings (see {@link WaitingEffects}).
   */
  private final WaitingEffects waiting = new WaitingEffects(EffectAlgebra.class);

  @Override
  public boolean process(Set<? extends TypeElement> annotations, RoundEnvironment roundEnv) {
    Elements elements = processingEnv.getElementUtils();
    for (Element element : waiting.round(elements, roundEnv)) {
      if (element.getKind() != ElementKind.INTERFACE) {
        error(
            "@EffectAlgebra can only annotate sealed interfaces, but found "
                + element.getKind().toString().toLowerCase(Locale.ROOT),
            element);
        continue;
      }
      TypeElement typeElement = (TypeElement) element;
      if (!typeElement.getModifiers().contains(Modifier.SEALED)) {
        error(
            "@EffectAlgebra can only annotate sealed interfaces. "
                + "Add the 'sealed' modifier to "
                + typeElement.getSimpleName(),
            element);
        continue;
      }
      if (Diagnostics.refusesBelow(
          processingEnv.getMessager(),
          processingEnv.getSourceVersion(),
          SourceVersion.RELEASE_21,
          typeElement,
          "@EffectAlgebra",
          "the interpreter of an effect algebra dispatches over its operations with a pattern"
              + " switch")) {
        continue;
      }
      if (waiting.stale(typeElement.asType())) {
        refuseStale(typeElement);
        continue;
      }
      if (typeElement.getTypeParameters().size() != 1) {
        error(
            "Effect algebra must have exactly one type parameter <A> (the result type), "
                + "found "
                + typeElement.getTypeParameters().size(),
            element);
        continue;
      }
      if (!isUnbounded(
          processingEnv.getTypeUtils(),
          processingEnv.getElementUtils(),
          typeElement.getTypeParameters().getFirst())) {
        error(
            "Effect algebra's result type parameter must be unbounded: the generated Kind and"
                + " Functor range over every type, so there is nowhere to carry a bound",
            element);
        continue;
      }

      // Validate all permits are records with no extra type params
      List<TypeElement> permits = getPermittedRecords(typeElement);
      if (permits == null) continue; // errors already reported
      // Every refusal above reads no value and no component, and passes over a permit a later
      // round may bring, so an algebra waits only once none of them refuses it.
      if (!waiting.ready(
          elements,
          typeElement,
          WaitingEffects.unresolved(typeElement, EffectAlgebra.class)
              || permitsWait(waiting, typeElement)
              || componentsWait(elements, waiting, permits))) {
        continue;
      }
      if (!Reachability.check(
          processingEnv,
          "@EffectAlgebra",
          element,
          Reachability.companion(
              generatedPackage(elements, typeElement),
              elements.getPackageOf(typeElement).getQualifiedName().toString()),
          crossings(typeElement, permits))) {
        continue;
      }

      if (!hasMapKMethod(typeElement) && refuseUnmappable(typeElement, permits)) {
        continue;
      }

      writeAlgebraClasses(typeElement, permits, element);
    }
    return true;
  }

  /**
   * The types the generated Kind, helper, Functor, Ops and interpreter name: the algebra, each
   * operation record, and the components each operation's factory takes. Shared with {@code
   * ComposeEffectsProcessor}, which declines an algebra this refuses.
   */
  static Stream<Crossing> crossings(TypeElement algebra, List<TypeElement> operations) {
    return Stream.concat(
        Stream.of(Reachability.declared(algebra)),
        operations.stream()
            .flatMap(
                operation ->
                    Stream.concat(
                        Stream.of(
                            Crossing.over(
                                "operation '"
                                    + Reachability.name(operation)
                                    + "' of '"
                                    + algebra.getSimpleName()
                                    + "'",
                                operation.asType())),
                        operation.getRecordComponents().stream()
                            .map(component -> Reachability.component(operation, component)))));
  }

  /**
   * The operations an algebra permits, as declarations: each type among its permitted subtypes. A
   * permitted type variable, which javac refuses only after the processors have run, is none.
   * Shared with {@code ComposeEffectsProcessor}, which reads an algebra this processor may not have
   * accepted.
   */
  static List<TypeElement> operationsOf(Types types, TypeElement algebra) {
    return ElementFilter.typesIn(
        algebra.getPermittedSubclasses().stream().map(types::asElement).toList());
  }

  /**
   * Whether the type of a component of one of an algebra's operations names one {@code waiting}
   * waits for (see {@link WaitingEffects#waitsFor}), at any depth or as a type-use annotation on
   * it, the component's own annotations included (see {@link WaitingEffects#annotationTypesOf}).
   * The Ops class names each such type, in its factories and its {@code Bound} methods, so a type
   * another processor writes there must exist before it is generated. Only an operation declared in
   * source counts (see {@link WaitingEffects#inSource}): one read from a class file names its types
   * in full. Shared with {@code ComposeEffectsProcessor}, whose support class names what this
   * processor generates for the algebra.
   */
  static boolean componentsWait(
      Elements elements, WaitingEffects waiting, List<TypeElement> operations) {
    return operations.stream()
        .filter(operation -> WaitingEffects.inSource(elements, operation))
        .flatMap(operation -> operation.getRecordComponents().stream())
        .flatMap(
            component ->
                Stream.concat(
                    WaitingEffects.annotationTypesOf(component),
                    WaitingEffects.partsOf(component.asType())))
        .anyMatch(waiting::waitsFor);
  }

  /**
   * Whether an algebra permits a type {@code waiting} waits for (see {@link
   * WaitingEffects#waitsFor}), such as an operation record another processor writes. Every algebra
   * this processor reads is one a round brings, so it waits for such a permit wherever the algebra
   * was read from. Shared with {@code ComposeEffectsProcessor}, whose support class names what this
   * processor generates for the algebra, and which asks it only of an algebra in source or one a
   * round brings.
   */
  static boolean permitsWait(WaitingEffects waiting, TypeElement algebra) {
    return algebra.getPermittedSubclasses().stream().anyMatch(waiting::waitsFor);
  }

  /**
   * The algebra a witness belongs to, where this processor generated it. It writes {@code
   * XKind.Witness} beside an {@code XKindHelper} whose {@code narrow} returns the algebra {@code
   * X}, so the helper names it wherever targetPackage put them; the witness's Kind must then be the
   * one this processor writes for {@code X}. An algebra whose targetPackage javac could not resolve
   * has nothing written for it yet, so no witness is its. Shared with {@code PathSourceProcessor},
   * which notes a Path over such a witness.
   */
  static Optional<TypeElement> algebraOf(Elements elements, Element witness) {
    return witness.getEnclosingElement() instanceof TypeElement kind
        ? Optional.ofNullable(elements.getTypeElement(kind.getQualifiedName() + "Helper")).stream()
            .flatMap(helper -> ElementFilter.methodsIn(helper.getEnclosedElements()).stream())
            .filter(method -> method.getSimpleName().contentEquals("narrow"))
            .map(ExecutableElement::getReturnType)
            .filter(DeclaredType.class::isInstance)
            .map(type -> (TypeElement) ((DeclaredType) type).asElement())
            .filter(algebra -> algebra.getAnnotation(EffectAlgebra.class) != null)
            .filter(algebra -> !WaitingEffects.unresolved(algebra, EffectAlgebra.class))
            .filter(
                algebra ->
                    kind.getQualifiedName()
                        .contentEquals(
                            ClassName.get(
                                    generatedPackage(elements, algebra),
                                    algebra.getSimpleName() + "Kind")
                                .canonicalName()))
            .findFirst()
        : Optional.empty();
  }

  private void writeAlgebraClasses(
      TypeElement typeElement, List<TypeElement> permits, Element element) {
    String packageName = generatedPackage(processingEnv.getElementUtils(), typeElement);
    String baseName = typeElement.getSimpleName().toString();
    ClassName sourceClass = ClassName.get(typeElement);

    GeneratedNames.writeAll(
        processingEnv,
        element,
        "@EffectAlgebra",
        List.of(
            generateKind(packageName, baseName, sourceClass, typeElement),
            generateKindHelper(packageName, baseName, sourceClass, typeElement),
            generateFunctor(packageName, baseName, sourceClass, typeElement, permits),
            generateOps(packageName, baseName, sourceClass, typeElement, permits),
            generateInterpreter(packageName, baseName, sourceClass, typeElement, permits)),
        "rename '"
            + baseName
            + "', whose generated classes take their names from it, or set"
            + " @EffectAlgebra(targetPackage) to write them into another package");
  }

  // =========================================================================
  // Validation
  // =========================================================================

  /**
   * The operation records of an algebra, or the fault that refuses it.
   *
   * @param records the operations read, leaving out any a later round may bring
   * @param hidden a permit javac shows no processor the shape of, or {@code null}
   * @param fault why the algebra is refused, or {@code null}
   * @param faultOn where {@code fault} is reported
   */
  private record Permits(
      List<TypeElement> records, TypeMirror hidden, String fault, Element faultOn) {

    static Permits refused(String fault, Element faultOn) {
      return new Permits(List.of(), null, fault, faultOn);
    }
  }

  /**
   * Whether this processor refuses an algebra for its shape: a bound on its type parameter, an
   * operation it cannot write a factory for, or a component its Functor cannot map. Shared with
   * {@code ComposeEffectsProcessor}, which asks it of an algebra with one type parameter, and then
   * leaves the reason to this processor's own error. A hidden permit is not asked about here: the
   * caller refuses it first, with a message of its own.
   */
  static boolean refuses(
      Types types, Elements elements, WaitingEffects waiting, TypeElement algebra) {
    if (!isUnbounded(types, elements, algebra.getTypeParameters().getFirst())) {
      return true;
    }
    Permits permits = readPermits(types, elements, waiting, algebra);
    return permits.fault() != null
        || (!hasMapKMethod(algebra) && !unmappable(permits.records()).isEmpty());
  }

  private List<TypeElement> getPermittedRecords(TypeElement sealedInterface) {
    Permits permits =
        readPermits(
            processingEnv.getTypeUtils(),
            processingEnv.getElementUtils(),
            waiting,
            sealedInterface);
    if (permits.hidden() != null) {
      refuseHiddenPermit(sealedInterface, permits.hidden());
      return null;
    }
    if (permits.fault() != null) {
      error(permits.fault(), permits.faultOn());
      return null;
    }
    return permits.records();
  }

  private static Permits readPermits(
      Types types, Elements elements, WaitingEffects waiting, TypeElement sealedInterface) {
    List<? extends TypeMirror> permitted = sealedInterface.getPermittedSubclasses();
    if (permitted.isEmpty()) {
      return Permits.refused("Sealed interface has no permitted subtypes", sealedInterface);
    }

    List<TypeElement> permits = new ArrayList<>();
    for (TypeMirror mirror : permitted) {
      if (waiting.stale(mirror)) {
        return new Permits(List.of(), mirror, null, null);
      }
      if (waiting.waitsFor(mirror)) {
        continue; // a later round may bring it, and the algebra waits for it (see process)
      }
      Element permitElement = types.asElement(mirror);
      if (permitElement.getKind() != ElementKind.RECORD) {
        return Permits.refused(
            "Permit must be a record type: " + ProcessorUtils.qualifiedTypeName(mirror),
            sealedInterface);
      }
      TypeElement permitType = (TypeElement) permitElement;
      // Check for extra type params beyond the parent's <A>
      int parentParamCount = sealedInterface.getTypeParameters().size();
      if (permitType.getTypeParameters().size() > parentParamCount) {
        return Permits.refused(
            "Permit " + permitType.getSimpleName() + " has extra type parameters beyond <A>",
            permitType);
      }
      // The generated smart constructors and interpreter both write Permit<A> and assign it to
      // Algebra<A>, so a permit that drops the parameter, or that pins the algebra to a concrete
      // result, yields code that cannot compile. Say so at the declaration.
      if (permitType.getTypeParameters().size() < parentParamCount) {
        return Permits.refused(
            "Permit "
                + permitType.getSimpleName()
                + " must declare the algebra's result type parameter",
            permitType);
      }
      if (!isUnbounded(types, elements, permitType.getTypeParameters().getFirst())) {
        return Permits.refused(
            "Permit "
                + permitType.getSimpleName()
                + " must declare its result type parameter unbounded, for the same reason the"
                + " algebra must: the generated methods declare a plain <A>",
            permitType);
      }
      if (!carriesResultType(types, permitType, sealedInterface)) {
        return Permits.refused(
            "Permit "
                + permitType.getSimpleName()
                + " must pass its own type parameter to "
                + sealedInterface.getSimpleName()
                + ", so that a program's result type stays open",
            permitType);
      }
      permits.add(permitType);
    }
    return new Permits(permits, null, null, null);
  }

  /** Reports whether a type parameter declares no bound beyond the implicit {@code Object}. */
  private static boolean isUnbounded(
      Types types, Elements elements, TypeParameterElement parameter) {
    List<? extends TypeMirror> bounds = parameter.getBounds();
    return bounds.size() == 1
        && types.isSameType(
            bounds.getFirst(), elements.getTypeElement("java.lang.Object").asType());
  }

  /**
   * Reports whether a permit hands its own type parameter to the algebra, as {@code Only<A>
   * implements ConsoleOp<A>} does.
   *
   * <p>Pinning it instead — {@code Fixed<A> implements ConsoleOp<String>} — leaves the arity check
   * satisfied while making the generated {@code Algebra<A> op = new Permit<>(…)} unassignable, so
   * the failure would land in generated source rather than on the declaration that caused it.
   *
   * <p>Any type variable found here is necessarily the permit's own: it declares exactly one, and a
   * record is implicitly static wherever it is nested, so no enclosing parameter is in scope. That
   * is the same fact {@link #substituted} relies on.
   */
  private static boolean carriesResultType(
      Types types, TypeElement permitType, TypeElement sealedInterface) {
    TypeMirror algebra = types.erasure(sealedInterface.asType());
    return permitType.getInterfaces().stream()
        .filter(DeclaredType.class::isInstance)
        .map(DeclaredType.class::cast)
        .filter(implemented -> types.isSameType(types.erasure(implemented), algebra))
        .anyMatch(
            implemented ->
                implemented.getTypeArguments().size() == 1
                    && implemented.getTypeArguments().getFirst() instanceof TypeVariable);
  }

  // =========================================================================
  // 1. Generate *Kind.java
  // =========================================================================

  private JavaFile generateKind(
      String packageName, String baseName, ClassName sourceClass, TypeElement sourceElement) {
    String kindName = baseName + "Kind";
    ClassName witnessClass = ClassName.get(packageName, kindName, "Witness");

    // Kind<*Kind.Witness, A> interface
    TypeVariableName typeA = TypeVariableName.get("A");
    ParameterizedTypeName kindSuper = ParameterizedTypeName.get(KIND, witnessClass, typeA);

    // A nested type is its own class file, and a coverage tool reads the marker there.
    TypeSpec witnessType =
        TypeSpec.classBuilder("Witness")
            .addAnnotation(GENERATED)
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC, Modifier.FINAL)
            .addSuperinterface(
                ParameterizedTypeName.get(
                    WITNESS_ARITY, ClassName.get("org.higherkindedj.hkt", "TypeArity", "Unary")))
            .addMethod(
                MethodSpec.constructorBuilder()
                    .addModifiers(Modifier.PRIVATE)
                    .addStatement(
                        "throw new $T($S)", UnsupportedOperationException.class, "Witness class")
                    .build())
            .addJavadoc(
                "Phantom type marker (witness type) for the {@code $L<?>} type constructor.\n",
                baseName)
            .build();

    TypeSpec kindType =
        TypeSpec.interfaceBuilder(kindName)
            .addAnnotation(NULL_MARKED)
            .addAnnotation(GENERATED)
            .addModifiers(Modifier.PUBLIC)
            .addTypeVariable(typeA)
            .addSuperinterface(kindSuper)
            .addType(witnessType)
            .addJavadoc(
                "Kind interface marker for {@link $L $L<A>} in Higher-Kinded-J.\n\n"
                    + "@param <A> The result type (the varying parameter)\n",
                baseName,
                baseName)
            .addOriginatingElement(sourceElement)
            .build();

    return JavaFile.builder(packageName, kindType)
        .addFileComment("Generated by hkj-processor. Do not edit.")
        .build();
  }

  // =========================================================================
  // 2. Generate *KindHelper.java
  // =========================================================================

  private JavaFile generateKindHelper(
      String packageName, String baseName, ClassName sourceClass, TypeElement sourceElement) {
    String kindName = baseName + "Kind";
    String helperName = baseName + "KindHelper";
    String holderName = baseName + "Holder";
    String singletonName = toUpperSnakeCase(baseName);
    ClassName kindClass = ClassName.get(packageName, kindName);
    ClassName witnessClass = ClassName.get(packageName, kindName, "Witness");

    TypeVariableName typeA = TypeVariableName.get("A");

    // Holder record: record FooHolder<A>(Foo<A> value) implements FooKind<A> {}
    TypeSpec holderType =
        TypeSpec.recordBuilder(holderName)
            .addAnnotation(GENERATED)
            .recordConstructor(
                MethodSpec.constructorBuilder()
                    .addParameter(ParameterizedTypeName.get(sourceClass, typeA), "value")
                    .build())
            .addTypeVariable(typeA)
            .addSuperinterface(ParameterizedTypeName.get(kindClass, typeA))
            .build();

    // widen method
    MethodSpec widenMethod =
        MethodSpec.methodBuilder("widen")
            .addModifiers(Modifier.PUBLIC)
            .addTypeVariable(typeA)
            .addParameter(ParameterizedTypeName.get(sourceClass, typeA), "value")
            .returns(ParameterizedTypeName.get(KIND, witnessClass, typeA))
            .addStatement("$T.kind().requireForWiden(value, $T.class)", VALIDATION, sourceClass)
            .addStatement("return new $L<>(value)", holderName)
            .addJavadoc(
                "Widens a concrete {@code $L<A>} into its Kind representation.\n\n"
                    + "@param value The concrete instance. Must not be null.\n"
                    + "@param <A> The result type\n"
                    + "@return The widened Kind representation\n",
                baseName)
            .build();

    // narrow method, whose return type algebraOf reads to find the algebra from its witness
    MethodSpec narrowMethod =
        MethodSpec.methodBuilder("narrow")
            .addAnnotation(
                AnnotationSpec.builder(SuppressWarnings.class)
                    .addMember("value", "$S", "unchecked")
                    .build())
            .addModifiers(Modifier.PUBLIC)
            .addTypeVariable(typeA)
            .addParameter(ParameterizedTypeName.get(KIND, witnessClass, typeA), "kind")
            .returns(ParameterizedTypeName.get(sourceClass, typeA))
            .addStatement("$T.kind().requireNonNull(kind, $T.FROM_KIND)", VALIDATION, OPERATION)
            .addStatement("return (($L<A>) kind).value()", holderName)
            .addJavadoc(
                "Narrows a Kind representation back to concrete {@code $L<A>}.\n\n"
                    + "@param kind The Kind representation. Must not be null.\n"
                    + "@param <A> The result type\n"
                    + "@return The concrete $L\n",
                baseName,
                baseName)
            .build();

    TypeSpec helperType =
        TypeSpec.enumBuilder(helperName)
            .addAnnotation(NULL_MARKED)
            .addAnnotation(GENERATED)
            .addAnnotations(classSuppression(sourceElement, List.of()))
            .addModifiers(Modifier.PUBLIC)
            .addEnumConstant(singletonName)
            .addType(holderType)
            .addMethod(widenMethod)
            .addMethod(narrowMethod)
            .addJavadoc(
                "Helper for converting between concrete {@link $L} and its HKT representation "
                    + "{@link $L}.\n\n@see $L\n@see $LKind\n",
                baseName,
                kindName,
                baseName,
                baseName)
            .addOriginatingElement(sourceElement)
            .build();

    return JavaFile.builder(packageName, helperType)
        .addFileComment("Generated by hkj-processor. Do not edit.")
        .build();
  }

  // =========================================================================
  // 3. Generate *Functor.java
  // =========================================================================

  private JavaFile generateFunctor(
      String packageName,
      String baseName,
      ClassName sourceClass,
      TypeElement sourceElement,
      List<TypeElement> permits) {
    String kindName = baseName + "Kind";
    String helperName = baseName + "KindHelper";
    String functorName = baseName + "Functor";
    String singletonName = toUpperSnakeCase(baseName);
    ClassName witnessClass = ClassName.get(packageName, kindName, "Witness");
    ClassName helperClass = ClassName.get(packageName, helperName);

    TypeVariableName typeA = TypeVariableName.get("A");
    TypeVariableName typeB = TypeVariableName.get("B");

    // Check if the sealed interface has a mapK method
    boolean hasMapK = hasMapKMethod(sourceElement);

    // Build map method body
    MethodSpec.Builder mapBuilder =
        MethodSpec.methodBuilder("map")
            .addAnnotation(Override.class)
            .addModifiers(Modifier.PUBLIC)
            .addTypeVariable(typeA)
            .addTypeVariable(typeB)
            .addParameter(
                ParameterizedTypeName.get(
                    FUNCTION,
                    WildcardTypeName.supertypeOf(typeA),
                    WildcardTypeName.subtypeOf(typeB)),
                "f")
            .addParameter(ParameterizedTypeName.get(KIND, witnessClass, typeA), "fa")
            .returns(ParameterizedTypeName.get(KIND, witnessClass, typeB))
            .addStatement("$T.function().require(f, $S, $T.MAP)", VALIDATION, "f", OPERATION)
            .addStatement("$T.kind().requireNonNull(fa, $T.MAP)", VALIDATION, OPERATION)
            .addStatement("$T<A> op = $T.$L.narrow(fa)", sourceClass, helperClass, singletonName);

    if (hasMapK) {
      mapBuilder.addStatement("return $T.$L.widen(op.mapK(f))", helperClass, singletonName);
    } else {
      mapBuilder.addCode("$T<B> mapped =\n    switch (op) {\n", sourceClass);
      for (TypeElement permit : permits) {
        ClassName permitClass = ClassName.get(permit);
        List<CodeBlock> args =
            permit.getRecordComponents().stream()
                .map(component -> mappedComponent(component).orElseThrow())
                .toList();
        mapBuilder.addCode(
            "      case $T<A> v -> new $T<B>($L);\n",
            permitClass,
            permitClass,
            CodeBlock.join(args, ", "));
      }
      mapBuilder.addCode("    };\n");
      mapBuilder.addStatement("return $T.$L.widen(mapped)", helperClass, singletonName);
    }

    MethodSpec mapMethod = mapBuilder.build();

    // Instance field + factory
    TypeSpec.Builder functorBuilder =
        TypeSpec.classBuilder(functorName)
            .addAnnotation(NULL_MARKED)
            .addAnnotation(GENERATED)
            .addAnnotations(classSuppression(sourceElement, hasMapK ? List.of() : permits))
            .addModifiers(Modifier.PUBLIC, Modifier.FINAL)
            .addSuperinterface(ParameterizedTypeName.get(FUNCTOR, witnessClass))
            .addField(
                FieldSpec.builder(
                        ClassName.get(packageName, functorName),
                        "INSTANCE",
                        Modifier.PRIVATE,
                        Modifier.STATIC,
                        Modifier.FINAL)
                    .initializer("new $L()", functorName)
                    .build())
            .addMethod(MethodSpec.constructorBuilder().addModifiers(Modifier.PRIVATE).build())
            .addMethod(
                MethodSpec.methodBuilder("instance")
                    .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
                    .returns(ClassName.get(packageName, functorName))
                    .addStatement("return INSTANCE")
                    .addJavadoc("Returns the singleton Functor instance.\n")
                    .build())
            .addMethod(mapMethod)
            .addJavadoc(
                "Functor instance for {@link $L}.\n\n@see $L\n@see $LKind\n",
                baseName,
                baseName,
                baseName)
            .addOriginatingElement(sourceElement);

    return JavaFile.builder(packageName, functorBuilder.build())
        .addFileComment("Generated by hkj-processor. Do not edit.")
        .build();
  }

  // =========================================================================
  // 4. Generate *Ops.java
  // =========================================================================

  private JavaFile generateOps(
      String packageName,
      String baseName,
      ClassName sourceClass,
      TypeElement sourceElement,
      List<TypeElement> permits) {
    String kindName = baseName + "Kind";
    String helperName = baseName + "KindHelper";
    String functorName = baseName + "Functor";
    String opsName = baseName + "Ops";
    String singletonName = toUpperSnakeCase(baseName);
    ClassName witnessClass = ClassName.get(packageName, kindName, "Witness");
    ClassName helperClass = ClassName.get(packageName, helperName);
    ClassName functorClass = ClassName.get(packageName, functorName);

    TypeSpec.Builder opsBuilder =
        TypeSpec.classBuilder(opsName)
            .addAnnotation(NULL_MARKED)
            .addAnnotation(GENERATED)
            .addAnnotations(classSuppression(sourceElement, permits))
            .addModifiers(Modifier.PUBLIC, Modifier.FINAL)
            .addMethod(MethodSpec.constructorBuilder().addModifiers(Modifier.PRIVATE).build())
            .addField(
                FieldSpec.builder(
                        functorClass, "FUNCTOR", Modifier.PRIVATE, Modifier.STATIC, Modifier.FINAL)
                    .initializer("$T.instance()", functorClass)
                    .build())
            .addMethod(
                MethodSpec.methodBuilder("functor")
                    .addModifiers(Modifier.PRIVATE, Modifier.STATIC)
                    .returns(functorClass)
                    .addStatement("return FUNCTOR")
                    .build());

    // Static factory method per permit
    for (TypeElement permit : permits) {
      opsBuilder.addMethod(
          generateOpsMethod(
              permit,
              baseName,
              packageName,
              sourceClass,
              helperClass,
              singletonName,
              witnessClass));
    }

    // Bound inner class
    opsBuilder.addType(
        generateBoundClass(
            permits,
            baseName,
            packageName,
            sourceClass,
            helperClass,
            singletonName,
            witnessClass,
            functorClass));

    // boundTo factory method
    TypeVariableName typeG =
        TypeVariableName.get(
            "G",
            ParameterizedTypeName.get(
                WITNESS_ARITY, ClassName.get("org.higherkindedj.hkt", "TypeArity", "Unary")));
    opsBuilder.addMethod(
        MethodSpec.methodBuilder("boundTo")
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .addTypeVariable(typeG)
            .addParameter(ParameterizedTypeName.get(INJECT, witnessClass, typeG), "inject")
            .addParameter(ParameterizedTypeName.get(FUNCTOR, typeG), "functorG")
            .returns(ParameterizedTypeName.get(ClassName.get(packageName, opsName, "Bound"), typeG))
            .addStatement("return new Bound<>(inject, functorG)")
            .addJavadoc(
                "Creates a Bound instance for combined-effect programs.\n\n"
                    + "@param inject The Inject instance for embedding into the combined effect type\n"
                    + "@param functorG The Functor for the combined effect type\n"
                    + "@param <G> The combined effect type\n"
                    + "@return A Bound instance\n")
            .build());

    opsBuilder.addJavadoc(
        "Smart constructors for {@link $L} operations, lifting them into the Free monad.\n\n"
            + "@see $L\n@see $LKind\n",
        baseName,
        baseName,
        baseName);
    opsBuilder.addOriginatingElement(sourceElement);

    return JavaFile.builder(packageName, opsBuilder.build())
        .addFileComment("Generated by hkj-processor. Do not edit.")
        .build();
  }

  private MethodSpec generateOpsMethod(
      TypeElement permit,
      String baseName,
      String packageName,
      ClassName sourceClass,
      ClassName helperClass,
      String singletonName,
      ClassName witnessClass) {
    String methodName = permitToMethodName(permit);
    List<? extends RecordComponentElement> components = permit.getRecordComponents();
    TypeVariableName typeA = TypeVariableName.get("A");

    MethodSpec.Builder builder =
        MethodSpec.methodBuilder(methodName)
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .addTypeVariable(typeA);

    // Add parameters for all record components
    for (RecordComponentElement component : components) {
      builder.addParameter(
          componentTypeIn(
              processingEnv.getTypeUtils(),
              processingEnv.getElementUtils(),
              component,
              typeA,
              packageName),
          component.getSimpleName().toString());
    }

    // Return type: Free<Witness, A>
    builder.returns(ParameterizedTypeName.get(FREE, witnessClass, typeA));

    // Build constructor call
    StringBuilder constructorArgs = new StringBuilder();
    for (int i = 0; i < components.size(); i++) {
      if (i > 0) constructorArgs.append(", ");
      constructorArgs.append(components.get(i).getSimpleName());
    }

    ClassName permitClass = ClassName.get(permit);

    String op = localName("op", components);
    builder.addStatement(
        "$T<A> $L = new $T<>($L)", sourceClass, op, permitClass, constructorArgs.toString());
    builder.addStatement(
        "return $T.liftF($T.$L.widen($L), functor())", FREE, helperClass, singletonName, op);

    builder.addJavadoc(
        "Lifts the {@code $L} operation into a Free program.\n\n"
            + "@param <A> The result type\n"
            + "@return A Free program wrapping the operation\n",
        permit.getSimpleName());

    return builder.build();
  }

  /** A name for a local that none of the method's parameters, one for each component, takes. */
  private static String localName(
      String preferred, List<? extends RecordComponentElement> components) {
    return ProcessorUtils.freeName(
        preferred,
        components.stream()
            .map(component -> component.getSimpleName().toString())
            .collect(Collectors.toCollection(HashSet::new)));
  }

  private TypeSpec generateBoundClass(
      List<TypeElement> permits,
      String baseName,
      String packageName,
      ClassName sourceClass,
      ClassName helperClass,
      String singletonName,
      ClassName witnessClass,
      ClassName functorClass) {

    TypeVariableName typeG =
        TypeVariableName.get(
            "G",
            ParameterizedTypeName.get(
                WITNESS_ARITY, ClassName.get("org.higherkindedj.hkt", "TypeArity", "Unary")));

    TypeSpec.Builder boundBuilder =
        TypeSpec.classBuilder("Bound")
            .addAnnotation(GENERATED)
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC, Modifier.FINAL)
            .addTypeVariable(typeG)
            .addField(
                ParameterizedTypeName.get(INJECT, witnessClass, typeG),
                "inject",
                Modifier.PRIVATE,
                Modifier.FINAL)
            .addField(
                ParameterizedTypeName.get(FUNCTOR, typeG),
                "functorG",
                Modifier.PRIVATE,
                Modifier.FINAL);

    // Constructor
    boundBuilder.addMethod(
        MethodSpec.constructorBuilder()
            .addParameter(ParameterizedTypeName.get(INJECT, witnessClass, typeG), "inject")
            .addParameter(ParameterizedTypeName.get(FUNCTOR, typeG), "functorG")
            .addStatement(
                "this.inject = $T.requireNonNull(inject, $S)", OBJECTS, "inject must not be null")
            .addStatement(
                "this.functorG = $T.requireNonNull(functorG, $S)",
                OBJECTS,
                "functorG must not be null")
            .build());

    // Bound method per permit
    for (TypeElement permit : permits) {
      boundBuilder.addMethod(
          generateBoundMethod(permit, baseName, packageName, witnessClass, typeG));
    }

    boundBuilder.addJavadoc(
        "Bound instance for using $L in combined-effect programs.\n\n"
            + "@param <G> The combined effect type\n",
        baseName);

    return boundBuilder.build();
  }

  /**
   * The type of a record component as the generated code must spell it.
   *
   * <p>A generated method declares its own result type variable, always {@code A}, while a
   * component's declared type mentions whatever the permitted record called its parameter. Copying
   * that type verbatim leaves a name with no declaration in scope, so the record's type variable is
   * rewritten to the generated one.
   *
   * @param types the round's type utilities, which read a class value against its member's bound
   * @param elements the round's element utilities, which read a deprecation
   * @param component the record component whose type is being copied
   * @param resultType the type variable the generated method declares
   * @param packageName the package the generated file is written into
   * @return the component's type, expressed in the generated method's scope
   */
  private static TypeName componentTypeIn(
      Types types,
      Elements elements,
      RecordComponentElement component,
      TypeVariableName resultType,
      String packageName) {
    return substituted(
        ProcessorUtils.typeNameOf(types, elements, component.asType(), packageName), resultType);
  }

  /**
   * Rewrites every type variable in {@code type} to {@code resultType}.
   *
   * <p>A permitted record declares the algebra's result type parameter and may declare no other,
   * and a record is implicitly static wherever it is nested, so no enclosing class's parameter is
   * in scope either. Every type variable a component can mention is therefore that one.
   *
   * <p>Each rebuilt layer is re-annotated. The smart constructors this feeds are emitted into a
   * {@code @NullMarked} class, where dropping a component's {@code @Nullable} would not merely lose
   * it but assert the opposite: {@code write(null)} would be rejected for a component the record it
   * wraps accepts null for. A parameterised type carries its annotations on its raw type, so
   * rebuilding from that keeps them without help.
   */
  private static TypeName substituted(TypeName type, TypeVariableName resultType) {
    if (type instanceof TypeVariableName) {
      return resultType.annotated(type.annotations());
    }
    if (type instanceof ParameterizedTypeName parameterized) {
      return substitutedParameterized(parameterized, resultType);
    }
    if (type instanceof ArrayTypeName array) {
      return ArrayTypeName.of(substituted(array.componentType(), resultType))
          .annotated(type.annotations());
    }
    if (type instanceof WildcardTypeName wildcard) {
      if (!wildcard.lowerBounds().isEmpty()) {
        return WildcardTypeName.supertypeOf(
                substituted(wildcard.lowerBounds().getFirst(), resultType))
            .annotated(type.annotations());
      }
      return WildcardTypeName.subtypeOf(substituted(wildcard.upperBounds().getFirst(), resultType))
          .annotated(type.annotations());
    }
    return type;
  }

  /**
   * {@link #substituted} for a parameterised type. An inner class of a generic class, such as
   * {@code Outer<A>.Inner}, carries its enclosing class's arguments on its enclosing type, and may
   * have none of its own, so it is rebuilt inside its rebuilt enclosing type.
   */
  private static ParameterizedTypeName substitutedParameterized(
      ParameterizedTypeName parameterized, TypeVariableName resultType) {
    List<TypeName> arguments =
        parameterized.typeArguments().stream()
            .map(argument -> substituted(argument, resultType))
            .toList();
    ParameterizedTypeName enclosing = parameterized.enclosingType();
    return enclosing == null
        ? ParameterizedTypeName.get(parameterized.rawType(), arguments.toArray(TypeName[]::new))
        : substitutedParameterized(enclosing, resultType)
            .nestedClass(parameterized.rawType().simpleName(), arguments)
            .annotated(parameterized.rawType().annotations());
  }

  private MethodSpec generateBoundMethod(
      TypeElement permit,
      String baseName,
      String packageName,
      ClassName witnessClass,
      TypeVariableName typeG) {
    String methodName = permitToMethodName(permit);
    String opsName = baseName + "Ops";
    List<? extends RecordComponentElement> components = permit.getRecordComponents();
    TypeVariableName typeA = TypeVariableName.get("A");

    MethodSpec.Builder builder =
        MethodSpec.methodBuilder(methodName).addModifiers(Modifier.PUBLIC).addTypeVariable(typeA);

    // Add parameters for record components
    for (RecordComponentElement component : components) {
      builder.addParameter(
          componentTypeIn(
              processingEnv.getTypeUtils(),
              processingEnv.getElementUtils(),
              component,
              typeA,
              packageName),
          component.getSimpleName().toString());
    }

    builder.returns(ParameterizedTypeName.get(FREE, typeG, typeA));

    // Build args for standalone call
    StringBuilder args = new StringBuilder();
    for (int i = 0; i < components.size(); i++) {
      if (i > 0) args.append(", ");
      args.append(components.get(i).getSimpleName());
    }

    String standalone = localName("standalone", components);
    builder.addStatement(
        "$T<$T, A> $L = $L.$L($L)",
        FREE,
        witnessClass,
        standalone,
        opsName,
        methodName,
        args.toString());
    // this: a component may be called inject or functorG, and its parameter would hide the field.
    builder.addStatement(
        "return $T.translate($L, this.inject::inject, this.functorG)", FREE, standalone);

    builder.addJavadoc(
        "Lifts the {@code $L} operation into the combined effect type.\n\n"
            + "@param <A> The result type\n"
            + "@return A Free program in the combined effect type\n",
        permit.getSimpleName());

    return builder.build();
  }

  // =========================================================================
  // 5. Generate *Interpreter.java
  // =========================================================================

  private JavaFile generateInterpreter(
      String packageName,
      String baseName,
      ClassName sourceClass,
      TypeElement sourceElement,
      List<TypeElement> permits) {
    String kindName = baseName + "Kind";
    String helperName = baseName + "KindHelper";
    String interpreterName = baseName + "Interpreter";
    String singletonName = toUpperSnakeCase(baseName);
    ClassName witnessClass = ClassName.get(packageName, kindName, "Witness");
    ClassName helperClass = ClassName.get(packageName, helperName);

    TypeVariableName typeM =
        TypeVariableName.get(
            "M",
            ParameterizedTypeName.get(
                WITNESS_ARITY, ClassName.get("org.higherkindedj.hkt", "TypeArity", "Unary")));
    TypeVariableName typeA = TypeVariableName.get("A");

    TypeSpec.Builder interpreterBuilder =
        TypeSpec.classBuilder(interpreterName)
            .addAnnotation(NULL_MARKED)
            .addAnnotation(GENERATED)
            .addAnnotations(classSuppression(sourceElement, permits))
            .addModifiers(Modifier.PUBLIC, Modifier.ABSTRACT)
            .addTypeVariable(typeM)
            .addSuperinterface(ParameterizedTypeName.get(NATURAL, witnessClass, typeM))
            // A class in an exported package that declares no constructor exposes the default one,
            // which -Xlint:missing-explicit-ctor reports in a named module.
            .addMethod(
                MethodSpec.constructorBuilder()
                    .addModifiers(Modifier.PROTECTED)
                    .addJavadoc(
                        "Creates an interpreter, for a subclass to handle each operation.\n")
                    .build());

    // Abstract handle method per permit
    for (TypeElement permit : permits) {
      String handleName = "handle" + permit.getSimpleName();
      ClassName permitClass = ClassName.get(permit);

      interpreterBuilder.addMethod(
          MethodSpec.methodBuilder(handleName)
              .addModifiers(Modifier.PROTECTED, Modifier.ABSTRACT)
              .addTypeVariable(typeA)
              .addParameter(ParameterizedTypeName.get(permitClass, typeA), "op")
              .returns(ParameterizedTypeName.get(KIND, typeM, typeA))
              .addJavadoc(
                  "Handles the {@code $L} operation.\n\n"
                      + "@param op The operation to handle\n"
                      + "@param <A> The result type\n"
                      + "@return The interpreted result in the target monad\n",
                  permit.getSimpleName())
              .build());
    }

    // apply() method with switch dispatch
    MethodSpec.Builder applyBuilder =
        MethodSpec.methodBuilder("apply")
            .addAnnotation(Override.class)
            .addModifiers(Modifier.PUBLIC)
            .addTypeVariable(typeA)
            .addParameter(ParameterizedTypeName.get(KIND, witnessClass, typeA), "fa")
            .returns(ParameterizedTypeName.get(KIND, typeM, typeA))
            .addStatement("$T.kind().requireNonNull(fa, $T.FROM_KIND)", VALIDATION, OPERATION)
            .addStatement("$T<A> op = $T.$L.narrow(fa)", sourceClass, helperClass, singletonName);

    // Build switch expression using addCode
    applyBuilder.addCode("return switch (op) {\n");
    for (TypeElement permit : permits) {
      String handleName = "handle" + permit.getSimpleName();
      ClassName permitClass = ClassName.get(permit);
      applyBuilder.addCode("  case $T<A> p -> $L(p);\n", permitClass, handleName);
    }
    applyBuilder.addCode("};\n");

    interpreterBuilder.addMethod(applyBuilder.build());

    interpreterBuilder.addJavadoc(
        "Abstract interpreter skeleton for {@link $L}.\n\n"
            + "<p>Subclasses must implement a handler for each sealed permit. The {@link #apply}\n"
            + "method dispatches via pattern matching.\n\n"
            + "@param <M> The target monad type\n"
            + "@see $L\n@see $LKind\n",
        baseName,
        baseName,
        baseName);
    interpreterBuilder.addOriginatingElement(sourceElement);

    return JavaFile.builder(packageName, interpreterBuilder.build())
        .addFileComment("Generated by hkj-processor. Do not edit.")
        .build();
  }

  // =========================================================================
  // Helpers
  // =========================================================================

  /**
   * The package this processor writes an algebra's types into: its targetPackage, or the algebra's
   * own. Shared with {@code ComposeEffectsProcessor}, which names those types. Read only of an
   * algebra whose targetPackage javac has resolved (see {@link WaitingEffects}), since the
   * annotation's proxy throws on one it has not.
   */
  static String generatedPackage(Elements elements, TypeElement algebra) {
    String targetPackage = algebra.getAnnotation(EffectAlgebra.class).targetPackage();
    return targetPackage.isEmpty()
        ? elements.getPackageOf(algebra).getQualifiedName().toString()
        : targetPackage;
  }

  /**
   * The suppression a generated class carries for what it names or calls: a deprecated algebra,
   * {@code mapK}, operation, operation's constructor or type an operation's component names, and a
   * raw type a component names. Nearly every member names the algebra or an operation, so the class
   * answers for them, in a file the author's own {@code @SuppressWarnings} does not reach.
   *
   * @param algebra the algebra
   * @param operations the operations the class names, or none
   */
  private List<AnnotationSpec> classSuppression(TypeElement algebra, List<TypeElement> operations) {
    return ProcessorUtils.memberSuppression(
        processingEnv.getElementUtils(),
        Stream.concat(
                Stream.of(algebra),
                operations.stream()
                    .flatMap(
                        operation ->
                            Stream.concat(
                                Stream.of(operation), operation.getRecordComponents().stream())))
            .map(Element::asType)
            .toList(),
        List.of(),
        Stream.concat(
            ElementFilter.methodsIn(algebra.getEnclosedElements()).stream()
                .filter(method -> method.getSimpleName().contentEquals("mapK")),
            operations.stream()
                .flatMap(
                    operation ->
                        ProcessorUtils.canonicalConstructorOf(
                            processingEnv.getTypeUtils(), operation))));
  }

  /** A component of an operation that the algebra's Functor cannot map. */
  private record Unmappable(TypeElement permit, RecordComponentElement component) {}

  private static List<Unmappable> unmappable(List<TypeElement> permits) {
    return permits.stream()
        .flatMap(
            permit ->
                permit.getRecordComponents().stream()
                    .filter(component -> mappedComponent(component).isEmpty())
                    .map(component -> new Unmappable(permit, component)))
        .toList();
  }

  private boolean refuseUnmappable(TypeElement algebra, List<TypeElement> permits) {
    List<Unmappable> refused = unmappable(permits);
    for (Unmappable found : refused) {
      TypeElement permit = found.permit();
      RecordComponentElement component = found.component();
      Diagnostics.error(
          processingEnv.getMessager(),
          permit,
          "@EffectAlgebra",
          "the Functor of '"
              + algebra.getSimpleName()
              + "' cannot map operation '"
              + permit.getSimpleName()
              + "'",
          "Its component '"
              + component.getSimpleName()
              + "' is a '"
              + ProcessorUtils.simpleTypeName(component.asType())
              + "', and the processor maps the result type only where it stands alone or is"
              + " what a Function returns",
          "Declare '<B> "
              + algebra.getSimpleName()
              + "<B> mapK(Function<? super A, ? extends B> f)' on '"
              + algebra.getSimpleName()
              + "' and implement it in each operation; the Functor then calls it.");
    }
    return !refused.isEmpty();
  }

  private static Optional<CodeBlock> mappedComponent(RecordComponentElement component) {
    TypeMirror type = component.asType();
    String name = component.getSimpleName().toString();
    if (!ProcessorUtils.namesTypeVariable(type)) {
      return Optional.of(CodeBlock.of("v.$L()", name));
    }
    if (type instanceof TypeVariable) {
      return Optional.of(CodeBlock.of("f.apply(v.$L())", name));
    }
    if (type instanceof DeclaredType declared
        && ((TypeElement) declared.asElement())
            .getQualifiedName()
            .contentEquals(FUNCTION.canonicalName())
        && !ProcessorUtils.namesTypeVariable(declared.getTypeArguments().getFirst())
        && declared.getTypeArguments().getLast() instanceof TypeVariable) {
      return Optional.of(CodeBlock.of("v.$L().andThen(f)", name));
    }
    return Optional.empty();
  }

  private static boolean hasMapKMethod(TypeElement sealedInterface) {
    for (Element enclosed : sealedInterface.getEnclosedElements()) {
      if (enclosed.getKind() == ElementKind.METHOD
          && enclosed.getSimpleName().toString().equals("mapK")) {
        return true;
      }
    }
    return false;
  }

  /**
   * Converts a permit record name to a method name (lowercase first letter), escaping a keyword so
   * a permit named {@code Throw} names {@code throw_}.
   */
  private String permitToMethodName(TypeElement permit) {
    String name = permit.getSimpleName().toString();
    return ProcessorUtils.escapeKeyword(
        name.substring(0, 1).toLowerCase(Locale.ROOT) + name.substring(1));
  }

  /** Converts a class name like "FooOp" to "FOO_OP" for enum singleton naming. */
  private static String toUpperSnakeCase(String name) {
    StringBuilder sb = new StringBuilder();
    for (int i = 0; i < name.length(); i++) {
      char c = name.charAt(i);
      if (Character.isUpperCase(c) && i > 0) {
        // Only add underscore if previous char is lowercase
        if (Character.isLowerCase(name.charAt(i - 1))) {
          sb.append('_');
        }
      }
      sb.append(Character.toUpperCase(c));
    }
    return sb.toString();
  }

  /**
   * Refuses an algebra javac hides from the processors though a round brought it (see {@link
   * WaitingEffects#stale}): with neither its type parameter nor its {@code mapK} to read, the
   * Functor cannot be derived or delegated to {@code mapK}. javac gives the hidden algebra no
   * position, so it is named in full.
   */
  private void refuseStale(TypeElement algebra) {
    Diagnostics.error(
        processingEnv.getMessager(),
        algebra,
        "@EffectAlgebra",
        "the support classes of '"
            + algebra.getQualifiedName()
            + "' cannot be generated in this compilation",
        HiddenTypes.why("none of its type parameters or methods"),
        HiddenTypes.fix("it", algebra));
  }

  /**
   * Refuses an algebra permitting an operation javac hides from the processors though a round
   * brought it (see {@link WaitingEffects#stale}): with neither the operation's type parameter nor
   * its supertypes to read, this processor cannot check that it carries the algebra's result type,
   * as its factory in the Ops and its case in the interpreter assume. javac gives the hidden
   * operation no position, so it is named in full.
   */
  private void refuseHiddenPermit(TypeElement algebra, TypeMirror permit) {
    TypeElement operation = (TypeElement) processingEnv.getTypeUtils().asElement(permit);
    Diagnostics.error(
        processingEnv.getMessager(),
        algebra,
        "@EffectAlgebra",
        "the support classes of '"
            + algebra.getQualifiedName()
            + "' cannot be generated in this compilation",
        HiddenTypes.why(
            "none of the type parameters or supertypes of its operation '"
                + operation.getQualifiedName()
                + "'"),
        HiddenTypes.fix("the algebra", operation));
  }

  private void error(String msg, Element element) {
    processingEnv.getMessager().printMessage(Diagnostic.Kind.ERROR, msg, element);
  }
}
