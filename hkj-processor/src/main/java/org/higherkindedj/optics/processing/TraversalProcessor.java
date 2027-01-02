// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.optics.processing;

import com.google.auto.service.AutoService;
import com.palantir.javapoet.*;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import javax.annotation.processing.AbstractProcessor;
import javax.annotation.processing.ProcessingEnvironment;
import javax.annotation.processing.Processor;
import javax.annotation.processing.RoundEnvironment;
import javax.annotation.processing.SupportedAnnotationTypes;
import javax.lang.model.SourceVersion;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.RecordComponentElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.TypeParameterElement;
import javax.lang.model.type.ArrayType;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.util.Types;
import javax.tools.Diagnostic;
import org.higherkindedj.hkt.Applicative;
import org.higherkindedj.hkt.Kind;
import org.higherkindedj.hkt.TypeArity;
import org.higherkindedj.hkt.WitnessArity;
import org.higherkindedj.optics.Lens;
import org.higherkindedj.optics.Traversal;
import org.higherkindedj.optics.annotations.GenerateTraversals;
import org.higherkindedj.optics.processing.internal.Diagnostics;
import org.higherkindedj.optics.processing.internal.GeneratedNames;
import org.higherkindedj.optics.processing.internal.NestedOptic;
import org.higherkindedj.optics.processing.internal.NestedTypeNames;
import org.higherkindedj.optics.processing.internal.Reachability;
import org.higherkindedj.optics.processing.spi.GenerationContext;
import org.higherkindedj.optics.processing.spi.TraversableGenerator;
import org.higherkindedj.optics.processing.util.ProcessorUtils;

/**
 * Annotation processor that generates Traversal optics for record types.
 *
 * <p>Each record component is offered to the {@link TraversableGenerator} SPI, and a method is
 * generated for every component a generator claims. A component that holds elements but reaches no
 * method — a {@link java.util.Collection} or {@link java.util.Map} subtype no generator on the
 * annotation processor path supports, a claimed container whose element type cannot be read, or a
 * sorted one ordered by a wildcard, which it cannot rebuild — is reported as a note where it is
 * declared, because the generated class compiles perfectly well without it and the missing method
 * would otherwise be found at the call site. A note rather than a warning: the annotation has no
 * per-component opt-out and javac's {@code @SuppressWarnings} does not reach a processor's warning,
 * so a warning would fail a {@code -Werror} build with no remedy short of changing the record. A
 * component that is not a container at all, a {@code String} or an {@code int}, is passed over
 * silently: not generating for it is the expected outcome, not a gap.
 */
@AutoService(Processor.class)
@SupportedAnnotationTypes("org.higherkindedj.optics.annotations.GenerateTraversals")
public class TraversalProcessor extends AbstractProcessor {

  @Override
  public SourceVersion getSupportedSourceVersion() {
    return SourceVersion.latestSupported();
  }

  /** Creates a new TraversalProcessor. */
  public TraversalProcessor() {}

  private static final String TAG = "@GenerateTraversals";

  private static final ClassName GENERATED =
      ClassName.get("org.higherkindedj.optics.annotations", "Generated");

  private final List<TraversableGenerator> generators = new ArrayList<>();

  /** The records waiting for a type a later round brings (see {@link WaitingOptics}). */
  private final WaitingOptics waiting =
      // A component no generator supports is asked whether it holds elements (see holdsElements).
      new WaitingOptics(
          GenerateTraversals.class,
          component ->
              !GeneratorRegistry.of(generators, processingEnv.getMessager()).supports(component),
          Set.of("java.util.Collection"));

  @Override
  public synchronized void init(ProcessingEnvironment processingEnv) {
    super.init(processingEnv);
    generators.addAll(
        GeneratorRegistry.load(
            processingEnv.getElementUtils(),
            getClass().getClassLoader(),
            processingEnv.getMessager()));
  }

  @Override
  public boolean process(Set<? extends TypeElement> annotations, RoundEnvironment roundEnv) {
    WaitingOptics.Round round = waiting.round(processingEnv, roundEnv);
    for (Element element : round.elements()) {
      if (element.getKind() != ElementKind.RECORD) {
        error("The @GenerateTraversals annotation can only be applied to records.", element);
        continue;
      }
      if (round.ready(element)) {
        generateTraversalsFile((TypeElement) element);
      }
    }
    return true;
  }

  private void generateTraversalsFile(TypeElement recordElement) {
    String recordName = recordElement.getSimpleName().toString();
    String defaultPackage =
        processingEnv.getElementUtils().getPackageOf(recordElement).getQualifiedName().toString();

    // Check for custom target package in annotation
    GenerateTraversals annotation = recordElement.getAnnotation(GenerateTraversals.class);
    String targetPackage = annotation.targetPackage();
    String packageName = targetPackage.isEmpty() ? defaultPackage : targetPackage;

    String traversalsClassName = recordName + "Traversals";

    TypeSpec.Builder classBuilder =
        TypeSpec.classBuilder(traversalsClassName)
            .addOriginatingElement(recordElement)
            .addAnnotation(GENERATED)
            .addJavadoc(
                "Generated optics for $L. Do not edit.",
                Reachability.javadocName(
                    processingEnv.getElementUtils(), recordElement, packageName))
            .addModifiers(Modifier.PUBLIC, Modifier.FINAL)
            .addMethod(MethodSpec.constructorBuilder().addModifiers(Modifier.PRIVATE).build());

    final GeneratorRegistry registry =
        GeneratorRegistry.of(generators, processingEnv.getMessager());
    final NestedTypeNames names = new NestedTypeNames(traversalsClassName);
    // Only a traversed component is read into a lambda; the rest pass through their accessors,
    // unnamed, when a traversal rebuilds the record.
    final List<RecordComponentElement> traversed = new ArrayList<>();
    for (RecordComponentElement component : recordElement.getRecordComponents()) {
      TraversableGenerator generator = registry.generatorFor(component.asType(), component);
      if (generator == null) {
        if (holdsElements(component.asType())) {
          noteNoTraversal(
              component,
              "No TraversableGenerator on the annotation processor path supports "
                  + ProcessorUtils.simpleTypeName(
                      processingEnv.getTypeUtils().erasure(component.asType())),
              "Declare the component as a supported container (List, Set, Collection, Map,"
                  + " Optional or an array), or put a TraversableGenerator for its type on the"
                  + " annotation processor path");
        }
        continue;
      }
      NestedOptic traversal =
          createTraversal(component, recordElement, generator, names, packageName);
      if (traversal != null) {
        traversal.addTo(classBuilder);
        traversed.add(component);
      }
    }
    if (!Reachability.check(
        processingEnv,
        TAG,
        recordElement,
        Reachability.companion(packageName, defaultPackage),
        Reachability.record(recordElement, traversed))) {
      return;
    }

    addTreeTraversals(recordElement, classBuilder, packageName);
    GeneratedNames.write(
        processingEnv,
        recordElement,
        TAG,
        JavaFile.builder(packageName, classBuilder.build())
            .addFileComment("Generated by hkj-optics-processor. Do not edit.")
            .build(),
        "rename '"
            + recordElement.getSimpleName()
            + "', whose Traversals class takes its name, or set @GenerateTraversals(targetPackage)"
            + " to write the class into another package");
  }

  private static final ClassName TREE_TRAVERSALS =
      ClassName.get("org.higherkindedj.optics.util", "TreeTraversals");

  /** Reserve every immediate factory before considering extra names, regardless of field order. */
  private void addTreeTraversals(TypeElement record, TypeSpec.Builder holder, String packageName) {
    var elements = processingEnv.getElementUtils();
    List<? extends RecordComponentElement> edges =
        record.getRecordComponents().stream()
            .filter(component -> listsItself(component, record))
            .toList();
    if (edges.isEmpty()) {
      return;
    }
    Set<String> taken =
        holder.build().methodSpecs().stream().map(MethodSpec::name).collect(Collectors.toSet());
    // Look on the consumer's compilation path, not the processor's own class loader.
    boolean available = elements.getTypeElement(TREE_TRAVERSALS.canonicalName()) != null;
    for (RecordComponentElement edge : edges) {
      String field = edge.getSimpleName().toString();
      String name = field + "Nested";
      String what =
          "no whole-tree traversal was generated for component '"
              + record.getSimpleName()
              + "."
              + field
              + "'";
      if (declaresNullableList(edge)) {
        Diagnostics.note(
            processingEnv.getMessager(),
            edge,
            TAG,
            what,
            "The list may be null",
            "Use a non-null List and represent leaves with an empty list");
      } else if (declaresNullableNodes(edge)) {
        Diagnostics.note(
            processingEnv.getMessager(),
            edge,
            TAG,
            what,
            "The list may hold a null node",
            "Use a List of non-null nodes");
      } else if (!available) {
        Diagnostics.note(
            processingEnv.getMessager(),
            edge,
            TAG,
            what,
            "TreeTraversals is missing from the compilation classpath",
            "Use a version of hkj-core that includes TreeTraversals");
      } else if (taken.contains(name)) {
        Diagnostics.note(
            processingEnv.getMessager(),
            edge,
            TAG,
            what,
            "The method " + name + "() is already generated",
            "Call TreeTraversals.nested with a lens for " + field);
      } else {
        holder.addMethod(treeTraversal(record, edge, name, packageName));
      }
    }
  }

  /**
   * Whether a component is a {@code List} of its record's own type. The elements are compared as
   * well as the types: a record javac hides reads as an error type, which {@code isSameType} takes
   * for any other.
   */
  private boolean listsItself(RecordComponentElement component, TypeElement record) {
    Types types = processingEnv.getTypeUtils();
    TypeElement list = processingEnv.getElementUtils().getTypeElement("java.util.List");
    return component.asType() instanceof DeclaredType held
        && list.equals(held.asElement())
        && held.getTypeArguments().stream()
            .anyMatch(argument -> record.equals(types.asElement(argument)))
        && types.isSameType(held, types.getDeclaredType(list, record.asType()));
  }

  /**
   * Whether a component declares the list itself nullable, on the component or on its accessor, by
   * any annotation that reads so: a check that withholds a factory gives the benefit of the doubt.
   */
  private static boolean declaresNullableList(RecordComponentElement component) {
    return NullableAnnotations.declaresNullable(component)
        || NullableAnnotations.declaresNullable(ProcessorUtils.accessorOf(component));
  }

  /**
   * Whether a {@code List} component declares its nodes nullable, which no tree walk takes, on the
   * component or on its accessor. The accessor may return another type, with no nodes to read:
   * javac checks an explicit one after processing.
   */
  private static boolean declaresNullableNodes(RecordComponentElement component) {
    return Stream.of(component.asType(), ProcessorUtils.accessorOf(component).getReturnType())
        .flatMap(NullableAnnotations::inside)
        .anyMatch(NullableAnnotations::declaresNullable);
  }

  private MethodSpec treeTraversal(
      TypeElement record, RecordComponentElement edge, String name, String packageName) {
    TypeName self = recordTypeName(record, ClassName.get(record), packageName);
    MethodSpec.Builder method =
        MethodSpec.methodBuilder(name)
            .addAnnotations(
                ProcessorUtils.rebuildSuppression(
                    processingEnv.getElementUtils(),
                    processingEnv.getTypeUtils(),
                    edge.asType(),
                    record))
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .addJavadoc(
                "Visits the root and every descendant through {@code $L}, parents first.\n",
                edge.getSimpleName())
            .returns(ParameterizedTypeName.get(ClassName.get(Traversal.class), self, self));
    for (TypeParameterElement parameter : record.getTypeParameters()) {
      method.addTypeVariable(
          ProcessorUtils.typeVariableOf(
              processingEnv.getTypeUtils(),
              processingEnv.getElementUtils(),
              parameter,
              packageName));
    }
    String arguments =
        record.getRecordComponents().stream()
            .map(
                component ->
                    component.equals(edge)
                        ? "children"
                        : "source." + component.getSimpleName() + "()")
            .collect(Collectors.joining(", "));
    return method
        .addStatement(
            "return $T.nested($T.of(source -> source.$L(), (source, children) -> new $T($L)))",
            TREE_TRAVERSALS,
            Lens.class,
            edge.getSimpleName(),
            self,
            arguments)
        .build();
  }

  private NestedOptic createTraversal(
      RecordComponentElement component,
      TypeElement recordElement,
      TraversableGenerator generator,
      NestedTypeNames names,
      String packageName) {

    final String componentName = component.getSimpleName().toString();
    final ClassName recordClassName = ClassName.get(recordElement);
    final TypeName recordTypeName = recordTypeName(recordElement, recordClassName, packageName);

    final TypeName focusType;
    final TypeMirror componentType = component.asType();

    if (componentType instanceof ArrayType arrayType) {
      focusType =
          ProcessorUtils.typeNameOf(
                  processingEnv.getTypeUtils(),
                  processingEnv.getElementUtils(),
                  arrayType.getComponentType(),
                  packageName)
              .box();
    } else if (componentType instanceof DeclaredType declaredType) {
      if (declaredType.getTypeArguments().isEmpty()) {
        // A raw List, or a type the generator claims that declares no type parameter at all: the
        // remedy differs, the gap is the same.
        TypeElement container = (TypeElement) declaredType.asElement();
        String parameters =
            container.getTypeParameters().stream()
                .map(parameter -> parameter.getSimpleName().toString())
                .collect(Collectors.joining(", "));
        noteNoTraversal(
            component,
            ProcessorUtils.simpleTypeName(componentType)
                + " is written without a type argument, so there is no element type to focus",
            parameters.isEmpty()
                ? "The generator "
                    + generator.getClass().getCanonicalName()
                    + " claims a type that declares no type parameter; narrow its supports()"
                : "Give the component its type arguments, as in "
                    + container.getSimpleName()
                    + "<"
                    + parameters
                    + ">");
        return null;
      }

      // Use the SPI's getFocusTypeArgumentIndex() so any generator can declare which type
      // argument it traverses (V for Map/PMap, R for Either, A for Validated, the default
      // index 0 for collection-like types).
      int typeArgumentIndex = generator.getFocusTypeArgumentIndex();

      if (declaredType.getTypeArguments().size() <= typeArgumentIndex) {
        noteNoTraversal(
            component,
            "The generator "
                + generator.getClass().getCanonicalName()
                + " focuses type argument "
                + typeArgumentIndex
                + ", and "
                + ProcessorUtils.simpleTypeName(componentType)
                + " has only "
                + declaredType.getTypeArguments().size(),
            "Declare the component with a type that generator can focus, or correct the"
                + " generator's getFocusTypeArgumentIndex()");
        return null;
      }
      if (GeneratorRegistry.ordersByWildcard(declaredType, generator)) {
        noteNoTraversal(
            component,
            ProcessorUtils.simpleTypeName(componentType)
                + " is rebuilt with the source's comparator, and the wildcard it is ordered by"
                + " leaves that comparator typed for an unknown type, so the generated rebuild"
                + " would not compile",
            "Declare the component with concrete type arguments"
                + ProcessorUtils.concreteAlternative(declaredType)
                    .map(alternative -> ", such as " + alternative)
                    .orElse(""));
        return null;
      }
      focusType =
          ProcessorUtils.resolvedTypeNameOf(
              processingEnv.getTypeUtils(),
              processingEnv.getElementUtils(),
              declaredType.getTypeArguments().get(typeArgumentIndex),
              packageName);

    } else {
      noteNoTraversal(
          component,
          "The generator "
              + generator.getClass().getCanonicalName()
              + " claims the component, but a traversal can only be generated for a declared type"
              + " or an array, and "
              + ProcessorUtils.simpleTypeName(componentType)
              + " is neither",
          "Declare the component as a declared container type or an array, or narrow the"
              + " generator's supports()");
      return null;
    }

    final ParameterizedTypeName traversalTypeName =
        ParameterizedTypeName.get(ClassName.get(Traversal.class), recordTypeName, focusType);

    final CodeBlock modifyFBody =
        TraversalBodies.modifyF(
            generator,
            component,
            recordClassName,
            recordElement.getRecordComponents(),
            new GenerationContext(
                packageName, processingEnv.getElementUtils(), processingEnv.getTypeUtils()));

    // Create F extends WitnessArity<TypeArity.Unary>
    final ParameterizedTypeName witnessArityBound =
        ParameterizedTypeName.get(
            ClassName.get(WitnessArity.class), ClassName.get(TypeArity.class).nestedClass("Unary"));
    final TypeVariableName effect =
        TypeVariableName.get(ProcessorUtils.effectVariableName(recordElement), witnessArityBound);

    final String implementationName = names.claim(componentName, "Traversal");
    final TypeSpec.Builder implementation =
        TypeSpec.classBuilder(implementationName)
            .addAnnotation(GENERATED)
            // The class names the traversal type in its superinterface clause and redeclares the
            // record's type parameters, neither of which a member annotation reaches, and its
            // body calls the record's accessors and constructor.
            .addAnnotations(
                ProcessorUtils.rebuildSuppression(
                    processingEnv.getElementUtils(),
                    processingEnv.getTypeUtils(),
                    component.asType(),
                    recordElement))
            .addModifiers(Modifier.PRIVATE, Modifier.STATIC, Modifier.FINAL)
            .addSuperinterface(traversalTypeName)
            .addMethod(
                MethodSpec.methodBuilder("modifyF")
                    .addAnnotation(Override.class)
                    .addModifiers(Modifier.PUBLIC)
                    .addTypeVariable(effect)
                    .addParameter(
                        ParameterizedTypeName.get(
                            ClassName.get(Function.class),
                            focusType,
                            ParameterizedTypeName.get(
                                ClassName.get(Kind.class), effect, focusType)),
                        "f")
                    .addParameter(recordTypeName, "source")
                    .addParameter(
                        ParameterizedTypeName.get(ClassName.get(Applicative.class), effect),
                        "applicative")
                    .returns(
                        ParameterizedTypeName.get(
                            ClassName.get(Kind.class), effect, recordTypeName))
                    .addCode(modifyFBody)
                    .build());

    // The implementation is declared beside the factory, not inside it, so it declares the
    // record's type variables for itself.
    final MethodSpec.Builder methodBuilder = MethodSpec.methodBuilder(componentName);
    for (TypeParameterElement typeParameter : recordElement.getTypeParameters()) {
      TypeVariableName typeVariable =
          ProcessorUtils.typeVariableOf(
              processingEnv.getTypeUtils(),
              processingEnv.getElementUtils(),
              typeParameter,
              packageName);
      methodBuilder.addTypeVariable(typeVariable);
      implementation.addTypeVariable(typeVariable);
    }
    final String typeArguments = recordElement.getTypeParameters().isEmpty() ? "" : "<>";

    final MethodSpec factory =
        methodBuilder
            .addAnnotations(
                ProcessorUtils.writtenTypesSuppression(
                    processingEnv.getElementUtils(), component.asType(), recordElement))
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .addJavadoc(
                "Creates a {@link $T} for the {@code $L} field of {@link $T}.\n"
                    + "<p>This traversal focuses on all items within the {@code $L} collection,"
                    + " allowing an effectful function\n"
                    + "to be applied to each one.\n\n"
                    + "@return A non-null {@code Traversal<$T, $T>}.",
                ClassName.get(Traversal.class),
                component.getSimpleName(),
                recordClassName,
                component.getSimpleName(),
                recordTypeName,
                focusType.box())
            .returns(traversalTypeName)
            .addStatement("return new $L$L()", implementationName, typeArguments)
            .build();
    return new NestedOptic(implementation.build(), factory);
  }

  /**
   * The record's type as the generated method must write it: {@code Holder<T>} for a generic
   * record, and the class name itself for every other record.
   *
   * @param recordElement the annotated record
   * @param recordClassName the record's class name
   * @return the record's type name, carrying its type variables where it declares any
   */
  private TypeName recordTypeName(
      TypeElement recordElement, ClassName recordClassName, String packageName) {
    List<? extends TypeParameterElement> typeParameters = recordElement.getTypeParameters();
    if (typeParameters.isEmpty()) {
      return recordClassName;
    }
    return ParameterizedTypeName.get(
        recordClassName,
        typeParameters.stream()
            .map(
                parameter ->
                    ProcessorUtils.typeVariableOf(
                        processingEnv.getTypeUtils(),
                        processingEnv.getElementUtils(),
                        parameter,
                        packageName))
            .toArray(TypeName[]::new));
  }

  /**
   * Whether {@code type} unmistakably holds elements: a declared type that is a {@link
   * java.util.Collection} or a {@link java.util.Map} by erasure. A bare {@link Iterable} is not
   * counted — {@code java.nio.file.Path} implements it — so a component of such a type is passed
   * over as any other non-container is, and so is a type variable, even one bounded by a
   * collection. An unresolved type is kept out on purpose, as {@code isSubtype} answers true for an
   * error type.
   */
  private boolean holdsElements(TypeMirror type) {
    if (type.getKind() != TypeKind.DECLARED) {
      return false;
    }
    Types types = processingEnv.getTypeUtils();
    TypeMirror erased = types.erasure(type);
    return isSubtypeOf(erased, "java.util.Collection") || isSubtypeOf(erased, "java.util.Map");
  }

  /** Only ever asked about the JDK's own types, which resolve in every round, so unguarded. */
  private boolean isSubtypeOf(TypeMirror erased, String qualifiedName) {
    Types types = processingEnv.getTypeUtils();
    TypeMirror supertype =
        types.erasure(processingEnv.getElementUtils().getTypeElement(qualifiedName).asType());
    return types.isSubtype(erased, supertype);
  }

  /**
   * Reports that no traversal is generated for {@code component}, in the what/why/fix format. A
   * note rather than a warning or an error: the record and its generated class are sound without
   * the method, the author may have wanted traversals for the other components alone, and there is
   * no per-component opt-out that would let a warning be answered under {@code -Werror}.
   */
  private void noteNoTraversal(RecordComponentElement component, String why, String fix) {
    Diagnostics.note(
        processingEnv.getMessager(),
        component,
        TAG,
        "no traversal was generated for component '"
            + component.getEnclosingElement().getSimpleName()
            + "."
            + component.getSimpleName()
            + "' of type "
            + ProcessorUtils.simpleTypeName(component.asType()),
        why,
        fix);
  }

  private void error(String msg, Element e) {
    processingEnv.getMessager().printMessage(Diagnostic.Kind.ERROR, msg, e);
  }
}
