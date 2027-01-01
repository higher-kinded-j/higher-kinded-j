// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.optics.processing.effect;

import com.google.auto.service.AutoService;
import com.palantir.javapoet.*;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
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
import javax.lang.model.type.WildcardType;
import javax.lang.model.util.Elements;
import javax.tools.Diagnostic;
import org.higherkindedj.hkt.effect.annotation.ComposeEffects;
import org.higherkindedj.hkt.effect.annotation.EffectAlgebra;
import org.higherkindedj.hkt.effect.annotation.Handles;
import org.higherkindedj.optics.processing.internal.Diagnostics;
import org.higherkindedj.optics.processing.internal.GeneratedNames;
import org.higherkindedj.optics.processing.internal.HiddenTypes;
import org.higherkindedj.optics.processing.internal.Reachability;
import org.higherkindedj.optics.processing.util.ProcessorUtils;

/**
 * Annotation processor for {@link ComposeEffects @ComposeEffects} and {@link Handles @Handles}.
 *
 * <p>For {@code @ComposeEffects}, generates a Support class with:
 *
 * <ul>
 *   <li>Static Inject factory methods for all effect combinations
 *   <li>A {@code BoundSet} record containing Bound instances for all effects
 *   <li>A {@code functor()} method returning the composed Functor
 * </ul>
 *
 * <p>For {@code @Handles}, validates that interpreter classes have handler methods for all
 * operations in the referenced effect algebra.
 *
 * @see ComposeEffects
 * @see Handles
 */
@AutoService(Processor.class)
@SupportedAnnotationTypes({
  "org.higherkindedj.hkt.effect.annotation.ComposeEffects",
  "org.higherkindedj.hkt.effect.annotation.Handles"
})
public class ComposeEffectsProcessor extends AbstractProcessor {

  @Override
  public SourceVersion getSupportedSourceVersion() {
    return SourceVersion.latestSupported();
  }

  /** Creates a new ComposeEffectsProcessor. */
  public ComposeEffectsProcessor() {}

  private static final ClassName EITHERF_KIND =
      ClassName.get("org.higherkindedj.hkt.eitherf", "EitherFKind");
  private static final ClassName EITHERF_FUNCTOR =
      ClassName.get("org.higherkindedj.hkt.eitherf", "EitherFFunctor");
  private static final ClassName INJECT = ClassName.get("org.higherkindedj.hkt.inject", "Inject");
  private static final ClassName INJECT_INSTANCES =
      ClassName.get("org.higherkindedj.hkt.inject", "InjectInstances");
  private static final ClassName FUNCTOR = ClassName.get("org.higherkindedj.hkt", "Functor");
  private static final ClassName GENERATED =
      ClassName.get("org.higherkindedj.optics.annotations", "Generated");
  private static final ClassName NULL_MARKED =
      ClassName.get("org.jspecify.annotations", "NullMarked");

  /** The type each component is declared as, naming the algebra it composes. */
  private static final String CLASS_FQN = "java.lang.Class";

  /** The compositions waiting for what a later round brings (see {@link WaitingEffects}). */
  private final WaitingEffects compositions = new WaitingEffects(ComposeEffects.class);

  /** The interpreters waiting for an algebra a later round brings (see {@link WaitingEffects}). */
  private final WaitingEffects interpreters = new WaitingEffects(Handles.class);

  /**
   * One composed effect, resolved from a {@code Class<XOp<?>>} record component.
   *
   * @param field the record component's name, which names the generated accessor
   * @param algebra the algebra's qualified name, for diagnostics
   * @param witness the algebra's {@code XKind.Witness}
   * @param ops the algebra's generated {@code XOps}, whose {@code Bound} types the BoundSet
   * @param functor the algebra's generated {@code XFunctor}
   */
  private record EffectBinding(
      String field, String algebra, ClassName witness, ClassName ops, ClassName functor) {}

  /**
   * Resolves every record component to the algebra it names, or null when any component does not
   * name one.
   *
   * <p>{@code @ComposeEffects} requires each field to be {@code Class<XOp<?>>} where {@code XOp}
   * carries {@code @EffectAlgebra}: reading that type is what lets the generated support spell the
   * composed witness.
   *
   * <p>A component naming what javac has not resolved yet is passed over, for the composition to
   * wait for (see {@link #unresolved(RecordComponentElement)}). Every other bad component is
   * reported before giving up, so one recompile shows the whole list.
   */
  private List<EffectBinding> resolveBindings(List<? extends RecordComponentElement> components) {
    List<EffectBinding> bindings = new ArrayList<>();
    boolean resolved = true;
    for (RecordComponentElement component : components) {
      if (unresolved(component)) {
        continue;
      }
      TypeElement algebra = effectAlgebraOf(component);
      if (algebra == null) {
        resolved = false;
        continue;
      }
      String algebraName = algebra.getSimpleName().toString();
      String packageName =
          EffectAlgebraProcessor.generatedPackage(processingEnv.getElementUtils(), algebra);
      bindings.add(
          new EffectBinding(
              component.getSimpleName().toString(),
              algebra.getQualifiedName().toString(),
              ClassName.get(packageName, algebraName + "Kind", "Witness"),
              ClassName.get(packageName, algebraName + "Ops"),
              ClassName.get(packageName, algebraName + "Functor")));
    }
    return resolved ? bindings : null;
  }

  /**
   * The effect algebra a component names, or null (having reported why) when it names none. A
   * component whose type, or the algebra its {@code Class} names, javac has not resolved is passed
   * over before this (see {@link #unresolved(RecordComponentElement)}); any other shape is refused.
   */
  private TypeElement effectAlgebraOf(RecordComponentElement component) {
    String expected =
        "@ComposeEffects fields must be declared Class<XOp<?>> where XOp is annotated"
            + " @EffectAlgebra; field '"
            + component.getSimpleName()
            + "' is ";
    if (!(component.asType() instanceof DeclaredType declared)
        || !((TypeElement) declared.asElement()).getQualifiedName().contentEquals(CLASS_FQN)
        || declared.getTypeArguments().size() != 1) {
      error(expected + ProcessorUtils.qualifiedTypeName(component.asType()), component);
      return null;
    }
    TypeMirror argument = declared.getTypeArguments().get(0);
    if (!(argument instanceof DeclaredType algebraType)) {
      error(expected + ProcessorUtils.qualifiedTypeName(component.asType()), component);
      return null;
    }
    TypeElement algebra = (TypeElement) algebraType.asElement();
    if (!isComposableAlgebra(algebra, component)) {
      return null;
    }
    if (!namesAlgebraOnly(algebraType, algebra)) {
      // A class literal cannot be written for a parameterised type, so the argument here is a
      // marker naming the algebra and nothing more. Spelling it Class<XOp<String>> reads as
      // though the composition were fixed to String, which it is not.
      error(
          expected
              + ProcessorUtils.qualifiedTypeName(component.asType())
              + "; write Class<"
              + algebra.getSimpleName()
              + "<?>>",
          component);
      return null;
    }
    return algebra;
  }

  /**
   * Reports whether the type argument names the algebra and fixes nothing: every one of its own
   * arguments an unbounded wildcard, as many as the algebra declares.
   */
  private static boolean namesAlgebraOnly(DeclaredType algebraType, TypeElement algebra) {
    if (algebraType.getTypeArguments().size() != algebra.getTypeParameters().size()) {
      return false;
    }
    for (TypeMirror argument : algebraType.getTypeArguments()) {
      if (!(argument instanceof WildcardType wildcard)
          || wildcard.getExtendsBound() != null
          || wildcard.getSuperBound() != null) {
        return false;
      }
    }
    return true;
  }

  /**
   * Reports whether an algebra can be composed, given what {@code @EffectAlgebra} generates.
   *
   * <p>Composition names {@code XKind.Witness} and {@code XOps.Bound}, so the algebra has to be one
   * {@code @EffectAlgebra} actually generates those for. Checking here keeps a rejected algebra to
   * a single pointed diagnostic; emitting a support class that names types the other processor
   * declined to write would bury it under a page of "package does not exist".
   */
  private boolean isComposableAlgebra(TypeElement algebra, RecordComponentElement component) {
    boolean stale = compositions.stale(algebra.asType());
    if (algebra.getAnnotation(EffectAlgebra.class) == null) {
      // An algebra with several type parameters can never carry @EffectAlgebra, so say that
      // rather than leaving the reader to wonder which annotation to add. ErrorOp and StateOp
      // are hand-written for exactly this reason and are the likeliest names to land here. A
      // stale algebra shows no type parameters, so its count says nothing.
      String reason =
          stale || algebra.getTypeParameters().size() == 1
              ? "."
              : ", and an algebra with "
                  + algebra.getTypeParameters().size()
                  + " type parameters cannot carry it, because its witness would itself be"
                  + " generic.";
      error(
          "@ComposeEffects field '"
              + component.getSimpleName()
              + "' names "
              + algebra.getQualifiedName()
              + ", which is not annotated @EffectAlgebra. Composition derives the witness and Ops"
              + " from that annotation"
              + reason,
          component);
      return false;
    }
    if (!algebra.getModifiers().contains(Modifier.SEALED)) {
      error(
          "@ComposeEffects field '"
              + component.getSimpleName()
              + "' names "
              + algebra.getQualifiedName()
              + ", which @EffectAlgebra rejects because it is not a sealed interface, so its Kind"
              + " and Ops are not generated.",
          component);
      return false;
    }
    if (WaitingEffects.inSource(processingEnv.getElementUtils(), algebra)
        && processingEnv.getSourceVersion().compareTo(SourceVersion.RELEASE_21) < 0) {
      error(
          "@ComposeEffects field '"
              + component.getSimpleName()
              + "' names "
              + algebra.getQualifiedName()
              + ", which @EffectAlgebra rejects because this compilation is below Java 21, where"
              + " its interpreter's pattern switch compiles, so its Kind and Ops are not"
              + " generated.",
          component);
      return false;
    }
    if (stale) {
      error(
          "@ComposeEffects field '"
              + component.getSimpleName()
              + "' names "
              + algebra.getQualifiedName()
              + ", which @EffectAlgebra rejects because javac shows annotation processors none of"
              + " its type parameters or methods in this compilation, so its Kind and Ops are not"
              + " generated.",
          component);
      return false;
    }
    if (algebra.getTypeParameters().size() != 1) {
      error(
          "@ComposeEffects field '"
              + component.getSimpleName()
              + "' names "
              + algebra.getQualifiedName()
              + ", which @EffectAlgebra rejects because it does not have exactly one type"
              + " parameter, so its Kind and Ops are not generated.",
          component);
      return false;
    }
    // Cast, not a pattern: a hidden type is an error type, whose element is a type.
    Optional<TypeElement> hiddenOperation =
        algebra.getPermittedSubclasses().stream()
            .filter(compositions::stale)
            .map(permit -> (TypeElement) ((DeclaredType) permit).asElement())
            .findFirst();
    if (hiddenOperation.isPresent()) {
      error(
          "@ComposeEffects field '"
              + component.getSimpleName()
              + "' names "
              + algebra.getQualifiedName()
              + ", which @EffectAlgebra rejects because javac shows annotation processors none of"
              + " the type parameters or supertypes of its operation '"
              + hiddenOperation.get().getQualifiedName()
              + "' in this compilation, so its Kind and Ops are not generated.",
          component);
      return false;
    }
    // Only in source: an algebra read from a class file had its classes generated by its own build,
    // which an older release may have done for a shape this one refuses.
    if (WaitingEffects.inSource(processingEnv.getElementUtils(), algebra)
        && EffectAlgebraProcessor.refuses(
            processingEnv.getTypeUtils(), processingEnv.getElementUtils(), compositions, algebra)) {
      error(
          "@ComposeEffects field '"
              + component.getSimpleName()
              + "' names "
              + algebra.getQualifiedName()
              + ", which @EffectAlgebra rejects for the reason its own error gives, so its Kind and"
              + " Ops are not generated.",
          component);
      return false;
    }
    String algebraPackage =
        EffectAlgebraProcessor.generatedPackage(processingEnv.getElementUtils(), algebra);
    Optional<TypeElement> hidden =
        Reachability.firstHidden(
            processingEnv.getElementUtils(),
            algebraPackage,
            EffectAlgebraProcessor.crossings(
                algebra,
                EffectAlgebraProcessor.operationsOf(processingEnv.getTypeUtils(), algebra)));
    if (hidden.isPresent()) {
      error(
          "@ComposeEffects field '"
              + component.getSimpleName()
              + "' names "
              + algebra.getQualifiedName()
              + ", which @EffectAlgebra rejects because '"
              + hidden.get().getSimpleName()
              + "' cannot be reached from '"
              + algebraPackage
              + "', where its generated classes are written, so its Kind and Ops are not"
              + " generated.",
          component);
      return false;
    }
    return true;
  }

  /**
   * The composed witness from position {@code from} onwards: the last effect's own witness, and
   * every earlier one an {@code EitherFKind.Witness} over it and the rest. Position 0 is the
   * composition itself.
   */
  private static TypeName composedWitness(List<EffectBinding> bindings, int from) {
    if (from == bindings.size() - 1) {
      return bindings.get(from).witness();
    }
    return ParameterizedTypeName.get(
        EITHERF_KIND.nestedClass("Witness"),
        bindings.get(from).witness(),
        composedWitness(bindings, from + 1));
  }

  @Override
  public boolean process(Set<? extends TypeElement> annotations, RoundEnvironment roundEnv) {
    processComposeEffects(roundEnv);
    processHandles(roundEnv);
    return true;
  }

  // =========================================================================
  // @ComposeEffects processing
  // =========================================================================

  /**
   * Whether the composition reads something javac could not resolve: a value its own {@code
   * ComposeEffects} sets, or what a component names (see {@link
   * #unresolved(RecordComponentElement)}).
   */
  private boolean unresolved(TypeElement composition) {
    return WaitingEffects.unresolved(composition, ComposeEffects.class)
        || composition.getRecordComponents().stream().anyMatch(this::unresolved);
  }

  /**
   * Whether a component names something javac could not resolve: its type, the algebra it names as
   * {@code Class<XOp<?>>}, a value that algebra's {@code EffectAlgebra} sets, whose targetPackage
   * names the types the support class composes, or an operation that algebra permits or a type one
   * of its operations holds, for which the algebra's own support classes wait. Another processor
   * may write any of them. A type javac hides though a round has brought it (see {@link
   * WaitingEffects#stale}) is not waited for: the component is checked as naming it, and a hidden
   * algebra, or one permitting a hidden operation, is refused.
   */
  private boolean unresolved(RecordComponentElement component) {
    TypeMirror type = component.asType();
    if (type.getKind() != TypeKind.DECLARED) {
      return compositions.waitsFor(type);
    }
    DeclaredType declared = (DeclaredType) type;
    return ((TypeElement) declared.asElement()).getQualifiedName().contentEquals(CLASS_FQN)
        && declared.getTypeArguments().stream()
            .anyMatch(
                argument ->
                    compositions.waitsFor(argument)
                        || (argument.getKind() == TypeKind.DECLARED
                            && algebraWaits((TypeElement) ((DeclaredType) argument).asElement())));
  }

  /**
   * Whether an algebra a component names waits for a later round: for a value its {@code
   * EffectAlgebra} sets, an operation it permits, or a type one of its operations holds. The
   * support class names the Kind and Ops its processor generates once none does. It waits for an
   * operation only where {@code @EffectAlgebra} does, for an algebra in source or one a round
   * brings (see {@link WaitingEffects#broughtByARound}): one read only from the classpath had its
   * classes generated by its own build, and an operation its class file names that the classpath
   * lacks is never brought. An algebra in source is asked about directly, since this processor may
   * be first called in a round after the one that brought it. An algebra without the annotation has
   * none generated, so it waits for nothing, and {@link #isComposableAlgebra} refuses it in this
   * round.
   */
  private boolean algebraWaits(TypeElement algebra) {
    return WaitingEffects.unresolved(algebra, EffectAlgebra.class)
        || (algebra.getAnnotation(EffectAlgebra.class) != null
            && (EffectAlgebraProcessor.componentsWait(
                    processingEnv.getElementUtils(),
                    compositions,
                    EffectAlgebraProcessor.operationsOf(processingEnv.getTypeUtils(), algebra))
                || ((WaitingEffects.inSource(processingEnv.getElementUtils(), algebra)
                        || compositions.broughtByARound(algebra))
                    && EffectAlgebraProcessor.permitsWait(compositions, algebra))));
  }

  private void processComposeEffects(RoundEnvironment roundEnv) {
    Elements elements = processingEnv.getElementUtils();
    for (Element element : compositions.round(elements, roundEnv)) {
      if (element.getKind() != ElementKind.RECORD) {
        error("@ComposeEffects can only annotate record types", element);
        continue;
      }

      TypeElement typeElement = (TypeElement) element;
      List<? extends RecordComponentElement> components = typeElement.getRecordComponents();

      if (components.size() < 2 || components.size() > 4) {
        error(
            "@ComposeEffects requires 2-4 effect algebra fields, got " + components.size(),
            element);
        continue;
      }
      // Resolve the algebras before looking for duplicates: a field's declared type may be
      // Class<X> for several X that share one algebra, and two malformed fields are the same
      // java.lang.Class as each other, which would otherwise be reported as a duplicate. Each
      // component that resolves is refused before the composition waits for one that does not, so
      // one compile reports every bad component.
      List<EffectBinding> bindings = resolveBindings(components);
      if (bindings == null) {
        continue; // fields do not name effect algebras; errors already reported
      }
      if (!compositions.ready(elements, typeElement, unresolved(typeElement))) {
        continue;
      }

      Set<String> seenWitnesses = new HashSet<>();
      boolean hasDuplicates = false;
      for (int i = 0; i < bindings.size(); i++) {
        if (!seenWitnesses.add(bindings.get(i).witness().toString())) {
          error(
              "Duplicate effect algebra: "
                  + bindings.get(i).algebra()
                  + " (field '"
                  + bindings.get(i).field()
                  + "'). Each effect algebra may only appear once.",
              components.get(i));
          hasDuplicates = true;
        }
      }
      if (hasDuplicates) continue;

      writeSupport(typeElement, bindings, element);
    }
  }

  private void writeSupport(
      TypeElement typeElement, List<EffectBinding> bindings, Element element) {
    ComposeEffects ann = typeElement.getAnnotation(ComposeEffects.class);
    String packageName = resolveTargetPackage(typeElement, ann);
    String baseName = typeElement.getSimpleName().toString();
    GeneratedNames.write(
        processingEnv,
        element,
        "@ComposeEffects",
        generateSupport(packageName, baseName, typeElement, bindings),
        "rename '"
            + baseName
            + "', whose Support class takes its name, or set @ComposeEffects(targetPackage) to"
            + " write the class into another package");
  }

  private JavaFile generateSupport(
      String packageName, String baseName, TypeElement source, List<EffectBinding> bindings) {
    String supportName = baseName + "Support";
    int arity = bindings.size();

    TypeSpec.Builder supportBuilder =
        TypeSpec.classBuilder(supportName)
            .addAnnotation(NULL_MARKED)
            .addAnnotation(GENERATED)
            .addModifiers(Modifier.PUBLIC, Modifier.FINAL)
            .addMethod(MethodSpec.constructorBuilder().addModifiers(Modifier.PRIVATE).build())
            .addOriginatingElement(source);

    // Generate inject factory methods for each effect
    // For 2 effects: injectLeft() and injectRight()
    // For 3: injectLeft(), injectRightThen(injectLeft()), injectRightThen(injectRight())
    // For 4: similar nesting
    for (int i = 0; i < arity; i++) {
      supportBuilder.addMethod(generateInjectMethod(bindings, i));
    }

    // Generate functor(...), and functor() over the generated Functors
    supportBuilder.addMethod(generateFunctorMethod(bindings));
    supportBuilder.addMethod(generateDefaultFunctorMethod(bindings));

    // Generate BoundSet record, and boundSet() to build it
    supportBuilder.addType(generateBoundSetRecord(bindings));
    supportBuilder.addMethod(
        generateBoundSetMethod(ClassName.get(packageName, supportName, "BoundSet"), bindings));

    supportBuilder.addJavadoc(
        "Support infrastructure for the {@link $L} effect composition.\n\n"
            + "<p>Provides Inject instances, a composed Functor, and a BoundSet to write\n"
            + "Free monad programs over the composed effects.\n\n"
            + "@see $L\n",
        baseName,
        baseName);

    return JavaFile.builder(packageName, supportBuilder.build())
        .addFileComment("Generated by hkj-processor. Do not edit.")
        .build();
  }

  /**
   * Generates a static inject factory method for one effect in the composition.
   *
   * <p>For right-nested EitherF composition {@code EitherF<F, EitherF<G, H>>}:
   *
   * <ul>
   *   <li>Position 0 (F): {@code InjectInstances.injectLeft()}
   *   <li>Position 1 (G): {@code InjectInstances.injectRightThen(InjectInstances.injectLeft())}
   *   <li>Position 2 (H): {@code InjectInstances.injectRightThen(InjectInstances.injectRight())}
   * </ul>
   *
   * @param bindings the resolved effects, in declaration order
   * @param position the effect this factory injects
   * @return the generated factory method
   */
  private MethodSpec generateInjectMethod(List<EffectBinding> bindings, int position) {
    EffectBinding binding = bindings.get(position);
    String effectName = binding.field();

    // Declaring the composed witness lets InjectInstances' type parameters infer from the
    // return type, so javac checks the nesting.
    MethodSpec.Builder builder =
        MethodSpec.methodBuilder(injectMethodName(binding))
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .returns(
                ParameterizedTypeName.get(INJECT, binding.witness(), composedWitness(bindings, 0)))
            .addJavadoc(
                "Creates an Inject instance for the {@code $L} effect.\n\n"
                    + "@return An Inject embedding {@code $T} into the composed effect type\n",
                effectName,
                binding.witness());

    // Build the inject expression using CodeBlock for safety
    CodeBlock injectExpr = buildInjectExpression(position, bindings.size());
    builder.addCode("return $L;\n", injectExpr);

    return builder.build();
  }

  /** The name of an effect's inject factory, such as {@code injectConsole}. */
  private static String injectMethodName(EffectBinding binding) {
    String field = binding.field();
    return "inject" + field.substring(0, 1).toUpperCase(Locale.ROOT) + field.substring(1);
  }

  /**
   * Builds the inject expression for a given position in the EitherF nesting.
   *
   * @param position zero-based position
   * @param arity total number of effects
   * @return the CodeBlock for the inject expression
   */
  private CodeBlock buildInjectExpression(int position, int arity) {
    if (position == 0) {
      return CodeBlock.of("$T.injectLeft()", INJECT_INSTANCES);
    }

    // For the last position, the innermost call is injectRight(); otherwise injectLeft().
    // injectRight() already descends the final level, so the last effect needs one fewer
    // injectRightThen than its position: at arity 2 the second effect is injectRight() alone.
    boolean isLast = (position == arity - 1);
    CodeBlock inner =
        isLast
            ? CodeBlock.of("$T.injectRight()", INJECT_INSTANCES)
            : CodeBlock.of("$T.injectLeft()", INJECT_INSTANCES);

    // Wrap with injectRightThen() for each nesting level
    CodeBlock result = inner;
    int wraps = isLast ? position - 1 : position;
    for (int i = 0; i < wraps; i++) {
      result = CodeBlock.of("$T.injectRightThen($L)", INJECT_INSTANCES, result);
    }
    return result;
  }

  private MethodSpec generateFunctorMethod(List<EffectBinding> bindings) {
    int arity = bindings.size();
    List<String> effectNames = bindings.stream().map(EffectBinding::field).toList();

    MethodSpec.Builder builder =
        MethodSpec.methodBuilder("functor")
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .returns(composedFunctor(bindings))
            .addJavadoc("Returns a composed Functor for the combined effect type.\n\n");
    for (EffectBinding binding : bindings) {
      builder.addJavadoc(
          "@param $LFunctor the Functor for {@code $T}\n", binding.field(), binding.witness());
    }
    builder.addJavadoc("@return The composed Functor over the full effect type\n");

    // Build nested EitherFFunctor construction
    // For 2: EitherFFunctor.of(functor1, functor2)
    // For 3: EitherFFunctor.of(functor1, EitherFFunctor.of(functor2, functor3))
    // We need the individual functors as parameters
    for (EffectBinding binding : bindings) {
      builder.addParameter(
          ParameterizedTypeName.get(FUNCTOR, binding.witness()), binding.field() + "Functor");
    }

    if (arity == 2) {
      builder.addStatement(
          "return $T.of($LFunctor, $LFunctor)",
          EITHERF_FUNCTOR,
          effectNames.get(0),
          effectNames.get(1));
    } else if (arity == 3) {
      builder.addStatement(
          "return $T.of($LFunctor, $T.of($LFunctor, $LFunctor))",
          EITHERF_FUNCTOR,
          effectNames.get(0),
          EITHERF_FUNCTOR,
          effectNames.get(1),
          effectNames.get(2));
    } else { // arity == 4
      builder.addStatement(
          "return $T.of($LFunctor, $T.of($LFunctor, $T.of($LFunctor, $LFunctor)))",
          EITHERF_FUNCTOR,
          effectNames.get(0),
          EITHERF_FUNCTOR,
          effectNames.get(1),
          EITHERF_FUNCTOR,
          effectNames.get(2),
          effectNames.get(3));
    }

    return builder.build();
  }

  /** The composed Functor's type, over the first effect and the nesting of the rest. */
  private TypeName composedFunctor(List<EffectBinding> bindings) {
    return ParameterizedTypeName.get(
        EITHERF_FUNCTOR, bindings.getFirst().witness(), composedWitness(bindings, 1));
  }

  /** Generates {@code functor()}, which composes the Functor generated for each algebra. */
  private MethodSpec generateDefaultFunctorMethod(List<EffectBinding> bindings) {
    CodeBlock functors =
        bindings.stream()
            .map(binding -> CodeBlock.of("$T.instance()", binding.functor()))
            .collect(CodeBlock.joining(", "));
    return MethodSpec.methodBuilder("functor")
        .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
        .returns(composedFunctor(bindings))
        .addJavadoc(
            "Returns the composed Functor over each algebra's generated Functor.\n\n"
                + "@return The composed Functor over the full effect type\n")
        .addStatement("return functor($L)", functors)
        .build();
  }

  /** Generates {@code boundSet()}, which wires every algebra's Bound to {@code functor()}. */
  private MethodSpec generateBoundSetMethod(ClassName boundSet, List<EffectBinding> bindings) {
    CodeBlock bounds =
        bindings.stream()
            .map(
                binding ->
                    CodeBlock.of(
                        "$T.boundTo($L(), functor)", binding.ops(), injectMethodName(binding)))
            .collect(CodeBlock.joining(", "));
    return MethodSpec.methodBuilder("boundSet")
        .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
        .returns(boundSet)
        .addJavadoc(
            "Returns a BoundSet whose every Bound is wired to {@link #functor()}.\n\n"
                + "@return The Bound of each composed effect\n")
        .addStatement("var functor = functor()")
        .addStatement("return new $T($L)", boundSet, bounds)
        .build();
  }

  private TypeSpec generateBoundSetRecord(List<EffectBinding> bindings) {
    TypeName composed = composedWitness(bindings, 0);

    // The composition fixes the witness, so BoundSet needs no type parameter of its own:
    // each component is that algebra's Bound at the composed type.
    MethodSpec.Builder ctorBuilder = MethodSpec.constructorBuilder();
    // A nested type is its own class file, and a coverage tool reads the marker there.
    TypeSpec.Builder record =
        TypeSpec.recordBuilder("BoundSet")
            .addAnnotation(GENERATED)
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .addJavadoc("Convenience record holding Bound instances for all composed effects.\n\n");

    for (EffectBinding binding : bindings) {
      ctorBuilder.addParameter(
          ParameterizedTypeName.get(binding.ops().nestedClass("Bound"), composed), binding.field());
      record.addJavadoc("@param $L bound {@code $T} operations\n", binding.field(), binding.ops());
    }

    return record.recordConstructor(ctorBuilder.build()).build();
  }

  // =========================================================================
  // @Handles processing
  // =========================================================================

  private void processHandles(RoundEnvironment roundEnv) {
    Elements elements = processingEnv.getElementUtils();
    for (Element element : interpreters.round(elements, roundEnv)) {
      if (element.getKind() != ElementKind.CLASS) {
        error("@Handles can only annotate classes", element);
        continue;
      }

      TypeElement interpreterType = (TypeElement) element;
      // An algebra another processor writes is checked in the round that brings it. One a class
      // file names reads as an error type until then, and for good where the classpath lacks it.
      // One javac hides though a round brought it keeps the permitted subtypes this check reads.
      if (!interpreters.ready(
          elements,
          interpreterType,
          WaitingEffects.unresolved(interpreterType, Handles.class)
              || algebraUnseen(interpreterType))) {
        continue;
      }
      if (interpreters.stale(interpreterType.asType())) {
        refuseHiddenInterpreter(interpreterType);
        continue;
      }

      // Get the referenced effect algebra class
      TypeElement algebraType = getHandlesAlgebraType(interpreterType);
      if (algebraType == null) continue;

      // Check that the algebra is sealed
      if (!algebraType.getModifiers().contains(Modifier.SEALED)) {
        error(
            "@Handles references non-sealed interface: " + algebraType.getQualifiedName(), element);
        continue;
      }

      // Keep each permitted operation's name alongside its handler name.
      List<? extends TypeMirror> permits = algebraType.getPermittedSubclasses();
      Map<String, String> expectedHandlers = new HashMap<>();
      for (TypeMirror permit : permits) {
        Element permitElement = processingEnv.getTypeUtils().asElement(permit);
        if (permitElement != null) {
          expectedHandlers.put(
              "handle" + permitElement.getSimpleName(), nameInPackage(permitElement));
        }
      }

      // Check which handlers exist on the interpreter
      Set<String> foundHandlers = new HashSet<>();
      for (Element enclosed : interpreterType.getEnclosedElements()) {
        if (enclosed.getKind() == ElementKind.METHOD) {
          String methodName = enclosed.getSimpleName().toString();
          if (methodName.startsWith("handle")) {
            foundHandlers.add(methodName);
          }
        }
      }

      // Report missing handlers
      for (Map.Entry<String, String> expected : expectedHandlers.entrySet()) {
        String handlerName = expected.getKey();
        if (!foundHandlers.contains(handlerName)) {
          String opName = handlerName.substring("handle".length());
          error(
              "No handler for operation: "
                  + opName
                  + ". Expected method: "
                  + handlerName
                  + "("
                  + expected.getValue()
                  + ")",
              element);
        }
      }

      // Report extra handlers
      for (String found : foundHandlers) {
        if (!expectedHandlers.containsKey(found)) {
          warning(
              "Handler " + found + " doesn't match any operation in " + algebraType.getSimpleName(),
              element);
        }
      }
    }
  }

  /**
   * Refuses an interpreter javac hides from the processors though a round brought it (see {@link
   * WaitingEffects#stale}): with none of its methods to read, every handler would be reported
   * missing. javac gives the hidden interpreter no position, so it is named in full.
   */
  private void refuseHiddenInterpreter(TypeElement interpreterType) {
    Diagnostics.error(
        processingEnv.getMessager(),
        interpreterType,
        "@Handles",
        "the handlers of '"
            + interpreterType.getQualifiedName()
            + "' cannot be checked in this compilation.",
        HiddenTypes.why("none of its methods"),
        HiddenTypes.fix("it", interpreterType));
  }

  /** Returns the type's name within its package, including any enclosing types. */
  private static String nameInPackage(Element type) {
    Element enclosing = type.getEnclosingElement();
    return enclosing.getKind().isDeclaredType()
        ? nameInPackage(enclosing) + "." + type.getSimpleName()
        : type.getSimpleName().toString();
  }

  /**
   * Whether the algebra an interpreter's {@code @Handles} names is an error type a later round may
   * still resolve: one javac hides though a round brought it is checked as it is.
   */
  private boolean algebraUnseen(TypeElement interpreterType) {
    return interpreters.waitsFor(handlesValue(interpreterType.getAnnotation(Handles.class)));
  }

  // Package-private for tests.
  TypeElement getHandlesAlgebraType(TypeElement interpreterType) {
    Handles annotation = interpreterType.getAnnotation(Handles.class);
    if (annotation == null) return null;

    TypeMirror mirror = handlesValue(annotation);
    Element element = processingEnv.getTypeUtils().asElement(mirror);
    if (element instanceof TypeElement typeElement) {
      return typeElement;
    }
    error("Cannot resolve @Handles value type", interpreterType);
    return null;
  }

  /** The type a {@code @Handles} names, read from the MirroredTypeException its proxy throws. */
  private static TypeMirror handlesValue(Handles annotation) {
    try {
      annotation.value();
      throw new AssertionError("Expected MirroredTypeException from annotation.value()");
    } catch (MirroredTypeException e) {
      return e.getTypeMirror();
    }
  }

  // =========================================================================
  // Helpers
  // =========================================================================

  private String resolveTargetPackage(TypeElement typeElement, ComposeEffects annotation) {
    String targetPackage = annotation.targetPackage();
    if (targetPackage.isEmpty()) {
      return processingEnv
          .getElementUtils()
          .getPackageOf(typeElement)
          .getQualifiedName()
          .toString();
    }
    return targetPackage;
  }

  private void error(String msg, Element element) {
    processingEnv.getMessager().printMessage(Diagnostic.Kind.ERROR, msg, element);
  }

  private void warning(String msg, Element element) {
    processingEnv.getMessager().printMessage(Diagnostic.Kind.WARNING, msg, element);
  }
}
