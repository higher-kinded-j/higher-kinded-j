// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.optics.processing;

import com.google.auto.service.AutoService;
import com.palantir.javapoet.*;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import javax.annotation.processing.*;
import javax.lang.model.SourceVersion;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.RecordComponentElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.TypeParameterElement;
import javax.lang.model.type.DeclaredType;
import org.higherkindedj.optics.annotations.GenerateFocus;
import org.higherkindedj.optics.processing.internal.Diagnostics;
import org.higherkindedj.optics.processing.internal.GeneratedNames;
import org.higherkindedj.optics.processing.internal.Reachability;
import org.higherkindedj.optics.processing.spi.TraversableGenerator;
import org.higherkindedj.optics.processing.util.ProcessorUtils;

/**
 * Annotation processor for {@link GenerateFocus} that generates Focus DSL utility classes.
 *
 * <p>For each annotated record, this processor generates a companion class with the suffix "Focus"
 * containing static methods that return {@code FocusPath} instances for each record component.
 *
 * <h2>Supported Field Types</h2>
 *
 * <p>The processor automatically handles various field types with appropriate path widening:
 *
 * <ul>
 *   <li><b>Standard fields</b> - Generate {@code FocusPath}
 *   <li><b>Optional/Maybe fields</b> - Generate {@code AffinePath}, an {@code Optional} via {@code
 *       .some(FocusPaths.optionalSome())} and a {@code Maybe} via {@code .some(Affines.just())}
 *   <li><b>Collection fields</b> (List, Set, Collection) - Generate {@code TraversalPath}, each
 *       through the {@code Each} that rebuilds it
 *   <li><b>Kind&lt;F, A&gt; fields</b> - Generate appropriate path via {@code
 *       .each(EachInstances.fromTraverse())}
 * </ul>
 *
 * <h2>Kind Field Support</h2>
 *
 * <p>The processor recognises {@code Kind<F, A>} fields from the Higher-Kinded-J library and
 * automatically generates traversal code. For custom Kind types, use the {@link
 * org.higherkindedj.optics.annotations.TraverseField} annotation.
 *
 * <h2>Generated Code Structure</h2>
 *
 * <p>For a record like:
 *
 * <pre>{@code
 * @GenerateFocus
 * record Team(String name, Kind<ListKind.Witness, Member> members) {}
 * }</pre>
 *
 * <p>The processor generates:
 *
 * <pre>{@code
 * @Generated
 * public final class TeamFocus {
 *     private TeamFocus() {}
 *
 *     public static FocusPath<Team, String> name() {
 *         return FocusPath.of(Lens.of(...));
 *     }
 *
 *     public static TraversalPath<Team, Member> members() {
 *         return FocusPath.of(Lens.of(...))
 *             .each(EachInstances.<ListKind.Witness, Member>fromTraverse(ListTraverse.INSTANCE));
 *     }
 * }
 * }</pre>
 *
 * @see org.higherkindedj.optics.annotations.TraverseField
 * @see org.higherkindedj.optics.annotations.KindSemantics
 */
@AutoService(Processor.class)
@SupportedAnnotationTypes("org.higherkindedj.optics.annotations.GenerateFocus")
public class FocusProcessor extends AbstractProcessor {

  @Override
  public SourceVersion getSupportedSourceVersion() {
    return SourceVersion.latestSupported();
  }

  /** Creates a new FocusProcessor. */
  public FocusProcessor() {}

  private final List<TraversableGenerator> traversableGenerators = new ArrayList<>();

  @Override
  public synchronized void init(ProcessingEnvironment processingEnv) {
    super.init(processingEnv);
    traversableGenerators.addAll(
        GeneratorRegistry.load(
            processingEnv.getElementUtils(),
            getClass().getClassLoader(),
            processingEnv.getMessager()));
  }

  /** The records waiting for a type a later round brings (see {@link WaitingOptics}). */
  private final WaitingOptics waiting = new WaitingOptics(GenerateFocus.class);

  /**
   * The records earlier rounds generated for, by qualified name, each with the components its Focus
   * class gave a navigator. Once a round has brought a type javac hides, a navigator into one of
   * them restates it from its components, as into a record this round generates for: its Focus
   * class exists, but where the record reaches a hidden type, its methods name that type as an
   * error type, which would leave a navigator reading them nothing to step to. Which components
   * have a navigator is remembered rather than worked out again, since a companion a dependency
   * lacked in that round may have been written since.
   */
  private final Map<String, Set<String>> navigatedEarlier = new HashMap<>();

  @Override
  public boolean process(Set<? extends TypeElement> annotations, RoundEnvironment roundEnv) {
    // First pass: the records this round generates for, which a navigator steps into by the
    // analysis their own companions are generated from, since none of those is written yet. A
    // record waiting for a later round has none either, but it is not stepped into from here: a
    // record whose navigator would step into it reads what it waits for, and waits with it.
    List<TypeElement> ready = new ArrayList<>();
    WaitingOptics.Round round = waiting.round(processingEnv, roundEnv);
    for (Element element : round.elements()) {
      if (element.getKind() != ElementKind.RECORD) {
        Diagnostics.error(
            processingEnv.getMessager(),
            element,
            "@GenerateFocus",
            "can only be applied to records, but '"
                + element.getSimpleName()
                + "' is a "
                + element.getKind().toString().toLowerCase(Locale.ROOT)
                + ".",
            "The processor derives FocusPath methods from record components.",
            "Move the annotation to a record, or use @ImportOptics with an OpticsSpec"
                + " interface for types you cannot change.");
        continue;
      }
      // A record read from its class file, written against another version of the annotation,
      // has settings that cannot be read, so it is passed over, and nothing navigates into it.
      if (round.ready(element)
          && !NavigatorClassGenerator.unreadable(element.getAnnotation(GenerateFocus.class))) {
        ready.add((TypeElement) element);
      }
    }
    NavigableRecords navigable =
        new NavigableRecords(
            ready.stream()
                .map(record -> record.getQualifiedName().toString())
                .collect(Collectors.toUnmodifiableSet()),
            waiting.broughtHidden() ? navigatedEarlier : Map.of());

    // Second pass: generate Focus classes
    for (TypeElement record : ready) {
      navigatedEarlier.put(
          record.getQualifiedName().toString(), generateFocusFile(record, navigable));
    }
    return true;
  }

  /**
   * Writes a record's Focus class, and returns the components it gave a navigator, or none where
   * the record was refused.
   */
  private Set<String> generateFocusFile(TypeElement recordElement, NavigableRecords navigable) {
    String recordName = recordElement.getSimpleName().toString();
    String defaultPackage =
        processingEnv.getElementUtils().getPackageOf(recordElement).getQualifiedName().toString();

    // Its settings name nothing unresolved, or it would still be waiting, and are readable, so each
    // reads as written.
    GenerateFocus annotation = recordElement.getAnnotation(GenerateFocus.class);
    String targetPackage = annotation.targetPackage();
    String packageName = targetPackage.isEmpty() ? defaultPackage : targetPackage;
    if (!Reachability.check(
        processingEnv,
        "@GenerateFocus",
        recordElement,
        Reachability.companion(packageName, defaultPackage),
        Reachability.record(recordElement, recordElement.getRecordComponents()))) {
      return Set.of();
    }
    boolean generateNavigators = annotation.generateNavigators();
    int maxNavigatorDepth = annotation.maxNavigatorDepth();

    String focusClassName = recordName + "Focus";

    final ClassName generatedAnnotation =
        ClassName.get("org.higherkindedj.optics.annotations", "Generated");

    String navigatorNote =
        generateNavigators
            ? "\n\n<p>This class includes navigator classes for fluent cross-type navigation."
            : "";

    TypeSpec.Builder focusClassBuilder =
        TypeSpec.classBuilder(focusClassName)
            .addOriginatingElement(recordElement)
            .addAnnotation(generatedAnnotation)
            .addJavadoc(
                "Generated Focus DSL paths for $L.\n\n"
                    + "<p>This class provides type-safe navigation paths for accessing and modifying\n"
                    + "fields within {@code $L} instances using the Focus DSL.$L\n\n"
                    + "<p>Do not edit this file; it is automatically generated.",
                Reachability.javadocName(
                    processingEnv.getElementUtils(), recordElement, packageName),
                recordName,
                navigatorNote)
            .addModifiers(Modifier.PUBLIC, Modifier.FINAL)
            .addMethod(MethodSpec.constructorBuilder().addModifiers(Modifier.PRIVATE).build());

    List<? extends RecordComponentElement> components = recordElement.getRecordComponents();
    TypeName recordTypeName = getParameterizedTypeName(recordElement, packageName);

    // One analysis answers what each component widens to, for the static methods here and for the
    // navigator methods that compose them.
    WideningAnalysis analysis =
        new WideningAnalysis(processingEnv, traversableGenerators, packageName);

    // The field-list checks ask the generator which components a navigator can be given, on a
    // record that turns navigators off too, so it is made either way.
    NavigatorClassGenerator navigatorGenerator =
        new NavigatorClassGenerator(processingEnv, navigable, maxNavigatorDepth, analysis);

    // A name in a field list that matches no component is an error, but the companion is still
    // written, as it is for a container refused at a component, so that code using its paths does
    // not fail on a missing class as well.
    FocusFieldListChecks.Offers offers =
        new FocusFieldListChecks(processingEnv.getMessager(), analysis, navigatorGenerator)
            .check(recordElement);

    // Generate FocusPath methods for each component
    Set<String> navigated = new HashSet<>();
    for (RecordComponentElement component : components) {
      // What the Kind analysis passes over, a @TraverseField it cannot apply or a library witness
      // it does not know, is reported here, where each component is seen once, rather than from
      // the analysis, which a navigator may run more than once.
      analysis.reportPassedOver(component);
      MethodSpec method = null;

      // Try to create a navigator method if navigators are enabled
      if (generateNavigators) {
        method =
            navigatorGenerator.createNavigatorMethod(
                component, recordElement, recordTypeName, offers);
      }

      // Fall back to the static FocusPath method when no navigator took the field. The one
      // analysis says what that method widens to, and a container it turned away is rejected from
      // the same result, so the method's shape and the diagnostic cannot disagree. A field a
      // navigator did take has an instantiable record in focus, which a walk that turned a
      // container away never leaves, so no container is turned away for it. This walk reports any
      // generator conflict on a static field; the navigator method reports for a field it takes.
      if (method == null) {
        WideningAnalysis.Widening widening =
            analysis.analyseDeclaration(
                component, NavigatorClassGenerator.widensCollections(recordElement, component));
        if (widening.declined() != null) {
          reportUndenotableContainer(component, widening.declined(), analysis);
        }
        method =
            createFocusPathMethod(component, recordElement, recordTypeName, widening, packageName);
      } else {
        navigated.add(component.getSimpleName().toString());
      }

      focusClassBuilder.addMethod(method);
    }

    // Generate navigator inner classes if enabled
    if (generateNavigators) {
      navigatorGenerator.generateNavigators(focusClassBuilder, recordElement, 0, offers);
    }

    JavaFile javaFile =
        JavaFile.builder(packageName, focusClassBuilder.build())
            .addFileComment("Generated by hkj-optics-processor. Do not edit.")
            .build();

    GeneratedNames.write(
        processingEnv,
        recordElement,
        "@GenerateFocus",
        javaFile,
        "rename '"
            + recordName
            + "', whose Focus class takes its name, or set @GenerateFocus(targetPackage) to write"
            + " the class into another package");
    return Set.copyOf(navigated);
  }

  private TypeName getParameterizedTypeName(TypeElement typeElement, String packageName) {
    List<? extends TypeParameterElement> typeParameters = typeElement.getTypeParameters();
    if (typeParameters.isEmpty()) {
      return ClassName.get(typeElement);
    } else {
      List<TypeVariableName> typeVars =
          typeParameters.stream()
              .map(
                  parameter ->
                      ProcessorUtils.typeVariableOf(
                          processingEnv.getTypeUtils(),
                          processingEnv.getElementUtils(),
                          parameter,
                          packageName))
              .toList();
      return ParameterizedTypeName.get(
          ClassName.get(typeElement), typeVars.toArray(new TypeName[0]));
    }
  }

  private MethodSpec createFocusPathMethod(
      RecordComponentElement component,
      TypeElement recordElement,
      TypeName recordTypeName,
      WideningAnalysis.Widening widening,
      String packageName) {

    String componentName = component.getSimpleName().toString();

    ClassName pathClass = widening.tier().pathClass();
    TypeName innerTypeName = widening.focusType();
    ParameterizedTypeName returnTypeName =
        ParameterizedTypeName.get(pathClass, recordTypeName, innerTypeName);

    String pathDescription = widening.tier().description();
    String getMethodName = widening.tier().getMethod();

    MethodSpec.Builder methodBuilder =
        MethodSpec.methodBuilder(componentName)
            .addJavadoc(
                "Creates $L {@link $T} for the {@code $L} field of {@link $T}.\n\n"
                    + "<p>The returned path can be composed with other optics for deep navigation:\n"
                    + "<pre>{@code\n"
                    + "$L.$L().$L(instance);  // Get the $L value\n"
                    + "$L.$L().set(newValue, instance);  // Set the $L value\n"
                    + "$L.$L().modify(fn, instance);  // Transform the $L value\n"
                    + "}</pre>\n\n"
                    + "@return A non-null {@code $L<$T, $T>}.",
                widening.tier().article(),
                pathClass,
                componentName,
                recordTypeName,
                recordElement.getSimpleName() + "Focus",
                componentName,
                getMethodName,
                componentName,
                recordElement.getSimpleName() + "Focus",
                componentName,
                componentName,
                recordElement.getSimpleName() + "Focus",
                componentName,
                componentName,
                pathDescription,
                recordTypeName,
                innerTypeName)
            // The path type, the setter lambda's inferred value and the record's type-parameter
            // bounds all land in this method, and so may a cast to a raw or wildcard container.
            // The body calls the record's accessors and constructor.
            .addAnnotations(
                WideningAnalysis.warningSuppression(
                    processingEnv.getElementUtils(),
                    processingEnv.getTypeUtils(),
                    component,
                    recordElement,
                    widening.steps()))
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .returns(returnTypeName);

    // Add type parameters if the record is generic
    for (TypeParameterElement typeParam : recordElement.getTypeParameters()) {
      methodBuilder.addTypeVariable(
          ProcessorUtils.typeVariableOf(
              processingEnv.getTypeUtils(),
              processingEnv.getElementUtils(),
              typeParam,
              packageName));
    }

    // One expression per widening, built by the same analysis the return type came from, so the
    // method's shape and its body cannot disagree.
    List<Object> args =
        new ArrayList<>(
            List.of(
                WideningAnalysis.componentPath(
                    processingEnv.getElementUtils(),
                    processingEnv.getTypeUtils(),
                    recordElement,
                    recordTypeName,
                    component,
                    widening.steps(),
                    packageName)));
    String wideningExpression =
        WideningAnalysis.expression(
            processingEnv.getTypeUtils(),
            processingEnv.getElementUtils(),
            widening.steps(),
            args,
            packageName);
    methodBuilder.addStatement("return $L" + wideningExpression, args.toArray());

    return methodBuilder.build();
  }

  /**
   * Reports the container the widening cannot be written for, in the terms it went wrong in: a raw
   * container has no type arguments to infer from, a parameterised one has a wildcard among them.
   *
   * <p>The fix line offers {@code @GenerateTraversals} only where it would take the component: a
   * raw container has no element for it to focus, and a component its generator orders by a
   * wildcard is one it cannot rebuild, so either is offered the lens alone.
   */
  private void reportUndenotableContainer(
      RecordComponentElement component, DeclaredType declaredType, WideningAnalysis analysis) {
    boolean raw = ProcessorUtils.isRaw(declaredType);
    boolean lensOnly =
        raw
            || (analysis.spiLookup(component.asType())
                    instanceof WideningAnalysis.SpiLookup.Refused refused
                && refused.orderedByWildcard());
    String qualifiedComponent =
        component.getEnclosingElement().getSimpleName() + "." + component.getSimpleName();
    Diagnostics.error(
        processingEnv.getMessager(),
        component,
        "@GenerateFocus",
        raw
            ? "record component '"
                + qualifiedComponent
                + "' has a raw "
                + declaredType.asElement().getSimpleName()
                + "."
            : "record component '"
                + qualifiedComponent
                + "' has a wildcard type argument in "
                + ProcessorUtils.simpleTypeName(declaredType)
                + ".",
        "The optic instance that widens that container is inferred from the field type, and "
            + (raw
                ? "a raw type offers no type arguments to infer it from."
                : "a wildcard has no ground instantiation to infer it from."),
        "Declare the component with concrete type arguments"
            + ProcessorUtils.concreteAlternative(declaredType)
                .map(alternative -> ", such as " + alternative)
                .orElse("")
            + (lensOnly
                // @GenerateTraversals draws a note and generates no traversal for the component, so
                // only the lens takes it as written.
                ? ", or drop @GenerateFocus from the record: @GenerateLenses composes no optic"
                    + " instance and takes the component as written."
                : ", or drop @GenerateFocus from the record: @GenerateLenses and"
                    + " @GenerateTraversals compose no optic instance and take the component as"
                    + " written."));
  }
}
