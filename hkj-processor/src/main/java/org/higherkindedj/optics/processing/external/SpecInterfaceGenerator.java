// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.optics.processing.external;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.JavaFile;
import com.palantir.javapoet.MethodSpec;
import com.palantir.javapoet.ParameterizedTypeName;
import com.palantir.javapoet.TypeName;
import com.palantir.javapoet.TypeSpec;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Stream;
import javax.annotation.processing.Messager;
import javax.annotation.processing.ProcessingEnvironment;
import javax.lang.model.element.Element;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.TypeParameterElement;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.util.Elements;
import javax.lang.model.util.Types;
import org.higherkindedj.optics.Lens;
import org.higherkindedj.optics.Prism;
import org.higherkindedj.optics.Traversal;
import org.higherkindedj.optics.processing.external.SpecAnalysis.CopyStrategyInfo;
import org.higherkindedj.optics.processing.external.SpecAnalysis.OpticKind;
import org.higherkindedj.optics.processing.external.SpecAnalysis.OpticMethodInfo;
import org.higherkindedj.optics.processing.internal.GeneratedNames;
import org.higherkindedj.optics.processing.util.Lint;
import org.higherkindedj.optics.processing.util.ProcessorUtils;

/**
 * Generates concrete utility classes from spec interface analyses.
 *
 * <p>This generator creates a final utility class with static methods that implement the optics
 * defined in the spec interface. For each abstract method, the spec's own or one it inherits from a
 * mix-in, it generates the appropriate optic using the configured copy strategy, prism hint, or
 * traversal hint.
 *
 * <p>Every method in the analysis is an abstract optic declaration: the analyser rejects {@code
 * default} methods, whose bodies cannot be read during annotation processing.
 */
public class SpecInterfaceGenerator {

  private static final ClassName GENERATED_ANNOTATION =
      ClassName.get("org.higherkindedj.optics.annotations", "Generated");

  private final ProcessingEnvironment env;
  private final Messager messager;
  private final Types types;
  private final Elements elements;
  private final CopyStrategyCodeGenerator copyStrategyGenerator;
  private final PrismCodeGenerator prismGenerator;
  private final TraversalCodeGenerator traversalGenerator;

  /**
   * Creates a new SpecInterfaceGenerator.
   *
   * @param env the processing environment, whose filer writes the generated files, whose messager
   *     reports diagnostics, whose element utilities read whether a type-use annotation the optics
   *     restate is deprecated, and whose type utilities read a class value against its member's
   *     bound
   */
  public SpecInterfaceGenerator(ProcessingEnvironment env) {
    this.env = env;
    this.messager = env.getMessager();
    this.types = env.getTypeUtils();
    this.elements = env.getElementUtils();
    this.copyStrategyGenerator = new CopyStrategyCodeGenerator();
    this.prismGenerator = new PrismCodeGenerator();
    this.traversalGenerator = new TraversalCodeGenerator();
  }

  /**
   * Generates a utility class from a spec interface analysis.
   *
   * <p>The generated class name is determined as follows:
   *
   * <ul>
   *   <li>If the interface name ends with "Spec", the suffix is removed (e.g., PersonOpticsSpec →
   *       PersonOptics)
   *   <li>Otherwise, "Impl" is appended (e.g., PersonOptics → PersonOpticsImpl)
   * </ul>
   *
   * @param analysis the spec interface analysis
   * @param targetPackage the target package for the generated class
   * @param originatingElement the annotated element that triggered generation
   */
  public void generate(SpecAnalysis analysis, String targetPackage, Element originatingElement) {
    TypeElement specInterface = analysis.specInterface();
    String className = generatedClassName(specInterface.getSimpleName().toString());

    TypeSpec.Builder classBuilder =
        TypeSpec.classBuilder(className)
            .addAnnotation(GENERATED_ANNOTATION)
            .addJavadoc(
                "Generated optics for {@link $T}. Do not edit.\n\n"
                    + "<p>Generated from spec interface {@link $T}.",
                ClassName.get(analysis.sourceTypeElement()),
                ClassName.get(specInterface))
            .addModifiers(Modifier.PUBLIC, Modifier.FINAL)
            .addMethod(MethodSpec.constructorBuilder().addModifiers(Modifier.PRIVATE).build())
            .addOriginatingElement(originatingElement);

    // Generate optic methods for abstract methods
    for (OpticMethodInfo opticMethod : analysis.opticMethods()) {
      MethodSpec method =
          generateOpticMethod(
              opticMethod, analysis.sourceType(), specInterface, className, targetPackage);
      classBuilder.addMethod(method);
    }

    writeFile(
        originatingElement,
        targetPackage,
        classBuilder.build(),
        "rename '"
            + specInterface.getSimpleName()
            + "', whose generated class takes its name, or set @ImportOptics(targetPackage) to"
            + " write the class into another package");
  }

  /**
   * Generates a static method for an optic definition.
   *
   * @param opticMethod the optic method info
   * @param sourceType the source type S
   * @param specInterface the spec interface, whose type parameters the method's are drawn from
   * @param className the generated class name
   * @param targetPackage the package the generated class is written into
   * @return the generated method spec
   */
  private MethodSpec generateOpticMethod(
      OpticMethodInfo opticMethod,
      TypeMirror sourceType,
      TypeElement specInterface,
      String className,
      String targetPackage) {

    String methodName = opticMethod.methodName();
    TypeMirror focusType = opticMethod.focusType();
    OpticKind opticKind = opticMethod.opticKind();

    // Build return type
    TypeName returnType =
        ParameterizedTypeName.get(
            getOpticClass(opticKind),
            sourceTypeName(sourceType, specInterface, targetPackage),
            focusTypeName(
                    ProcessorUtils.returnTypeIn(
                        types, (DeclaredType) specInterface.asType(), opticMethod.method()),
                    opticMethod.method().getReturnType(),
                    specInterface,
                    targetPackage)
                .box());

    MethodSpec.Builder methodBuilder =
        MethodSpec.methodBuilder(methodName)
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .returns(returnType)
            .addJavadoc(
                "Creates $L {@link $T} for the {@code $L} property of {@link $T}.\n\n"
                    + "@return A non-null optic instance.",
                article(opticKind),
                getOpticClass(opticKind),
                methodName,
                TypeName.get(sourceType));

    // The method's type parameters are the spec's, not the source type's declaration: the source
    // type may instantiate that declaration under other names, or only in part, and only the
    // variables this signature actually names can be inferred at the call.
    var typeParameters = methodTypeParameters(specInterface, sourceType, focusType);
    for (TypeParameterElement typeParam : typeParameters) {
      methodBuilder.addTypeVariable(
          ProcessorUtils.typeVariableOf(types, elements, typeParam, targetPackage));
    }

    // A THROUGH_FIELD traversal composed through the raw cast (an explicit traversal string, or a
    // lens focus the checked body could not write) makes the andThen call unchecked in the
    // generated source. The checked composition needs neither the cast nor that suppression, but
    // it declares a local typed by the lens focus, which is a type of its own to answer for.
    TypeName checkedLens =
        checkedLensReturnType(opticMethod, specInterface, sourceType, focusType, targetPackage);
    boolean unchecked =
        opticKind == OpticKind.TRAVERSAL
            && opticMethod.traversalHint() == SpecAnalysis.TraversalHintKind.THROUGH_FIELD
            && checkedLens == null;
    // The optic type restates the focus the spec declared, a checked body restates the lens focus,
    // and the method redeclares the spec's type parameters with their bounds, so a raw type in any
    // of the three lands in this file. The source type is not asked about: the analyser refuses a
    // raw one before anything is generated.
    boolean rawTypes =
        ProcessorUtils.firstRawIn(focusType) != null
            || (checkedLens != null
                && ProcessorUtils.firstRawIn(opticMethod.traversalHintInfo().lensFocus()) != null)
            || typeParameters.stream()
                .flatMap(parameter -> parameter.getBounds().stream())
                .anyMatch(bound -> ProcessorUtils.firstRawIn(bound) != null);
    List<TypeMirror> written =
        Stream.concat(
                Stream.of(sourceType, focusType),
                Stream.concat(
                    Stream.ofNullable(checkedLens)
                        .map(_ -> opticMethod.traversalHintInfo().lensFocus()),
                    typeParameters.stream().flatMap(parameter -> parameter.getBounds().stream())))
            .toList();
    methodBuilder.addAnnotations(
        ProcessorUtils.suppression(
            Stream.of(
                    Stream.of(Lint.RAWTYPES).filter(_ -> rawTypes),
                    Stream.of(Lint.UNCHECKED).filter(_ -> unchecked),
                    ProcessorUtils.deprecationNamedBy(elements, written))
                .flatMap(Function.identity())
                .toList()));

    // Generate method body based on optic kind
    CodeBlock body =
        generateOpticBody(
            opticMethod, specInterface, sourceType, focusType, className, targetPackage);
    methodBuilder.addCode(body);

    return methodBuilder.build();
  }

  /**
   * The spec's type parameters that this method's signature names, in the order the spec declares
   * them.
   *
   * <p>A parameter earns its place by appearing in the source or focus type, or in the bound of a
   * parameter that does: {@code <T, V extends List<T>>} focused through {@code V} needs {@code T}
   * declared alongside it for {@code V}'s own bound to resolve.
   *
   * @param specInterface the spec interface declaring the parameters
   * @param sourceType the source type S
   * @param focusType the type the optic focuses on
   * @return the parameters to declare on the generated method (non-null, possibly empty)
   */
  private static List<TypeParameterElement> methodTypeParameters(
      TypeElement specInterface, TypeMirror sourceType, TypeMirror focusType) {

    // Copied, not the live view: this needs a List<TypeParameterElement> rather than the
    // wildcard-typed one getTypeParameters() returns, so the filtered result types cleanly.
    List<TypeParameterElement> declared = List.copyOf(specInterface.getTypeParameters());
    Set<TypeParameterElement> named = new LinkedHashSet<>();
    Deque<TypeParameterElement> pending = new ArrayDeque<>();
    for (TypeParameterElement candidate : declared) {
      if (ProcessorUtils.mentions(sourceType, candidate)
          || ProcessorUtils.mentions(focusType, candidate)) {
        named.add(candidate);
        pending.addLast(candidate);
      }
    }

    while (!pending.isEmpty()) {
      TypeParameterElement current = pending.removeFirst();
      for (TypeMirror bound : current.getBounds()) {
        for (TypeParameterElement candidate : declared) {
          if (!named.contains(candidate) && ProcessorUtils.mentions(bound, candidate)) {
            named.add(candidate);
            pending.addLast(candidate);
          }
        }
      }
    }

    return declared.stream().filter(named::contains).toList();
  }

  /**
   * Generates the method body for an optic method.
   *
   * @param opticMethod the optic method info
   * @param sourceType the source type
   * @param focusType the focus type
   * @param className the generated class name
   * @return the code block for the method body
   */
  private CodeBlock generateOpticBody(
      OpticMethodInfo opticMethod,
      TypeElement specInterface,
      TypeMirror sourceType,
      TypeMirror focusType,
      String className,
      String targetPackage) {

    return switch (opticMethod.opticKind()) {
      case LENS -> generateLensBody(opticMethod, sourceType, focusType);
      case PRISM -> generatePrismBody(opticMethod, sourceType, focusType);
      case TRAVERSAL ->
          generateTraversalBody(
              opticMethod, specInterface, sourceType, focusType, className, targetPackage);
      case AFFINE, ISO, GETTER, FOLD ->
          // These would need additional implementation
          CodeBlock.of(
              "throw new $T(\"$L optics are not yet supported in spec interfaces\");\n",
              UnsupportedOperationException.class,
              opticMethod.opticKind());
    };
  }

  /**
   * Generates the body for a lens method.
   *
   * @param opticMethod the optic method info
   * @param sourceType the source type
   * @param focusType the focus type
   * @return the code block
   */
  private CodeBlock generateLensBody(
      OpticMethodInfo opticMethod, TypeMirror sourceType, TypeMirror focusType) {

    String fieldName = opticMethod.methodName();
    CopyStrategyInfo copyStrategyInfo = opticMethod.copyStrategyInfo();

    CodeBlock getterLambda =
        copyStrategyGenerator.generateGetterLambda(fieldName, copyStrategyInfo, sourceType);
    CodeBlock setterLambda =
        copyStrategyGenerator.generateSetterLambda(
            opticMethod.copyStrategy(), copyStrategyInfo, fieldName, sourceType, focusType);

    return CodeBlock.builder()
        .add("return $T.of(\n", Lens.class)
        .indent()
        .add("$L,\n", getterLambda)
        .add("$L", setterLambda)
        .unindent()
        .add(");\n")
        .build();
  }

  /**
   * Generates the body for a prism method.
   *
   * @param opticMethod the optic method info
   * @param sourceType the source type
   * @param focusType the focus type
   * @return the code block
   */
  private CodeBlock generatePrismBody(
      OpticMethodInfo opticMethod, TypeMirror sourceType, TypeMirror focusType) {

    return prismGenerator.generatePrismReturnStatement(
        opticMethod.prismHint(), opticMethod.prismHintInfo(), sourceType, focusType);
  }

  /**
   * Generates the body for a traversal method.
   *
   * @param opticMethod the optic method info
   * @param sourceType the source type
   * @param focusType the focus type
   * @param className the generated class name
   * @param targetPackage the package the generated class is written into
   * @return the code block
   */
  private CodeBlock generateTraversalBody(
      OpticMethodInfo opticMethod,
      TypeElement specInterface,
      TypeMirror sourceType,
      TypeMirror focusType,
      String className,
      String targetPackage) {

    return traversalGenerator.generateTraversalReturnStatement(
        opticMethod.traversalHint(),
        opticMethod.traversalHintInfo(),
        className,
        checkedLensReturnType(opticMethod, specInterface, sourceType, focusType, targetPackage));
  }

  /**
   * The type of the local the checked composition declares, or null where the composition keeps the
   * raw cast.
   *
   * <p>Non-null only for an auto-detected traversal over a denotable lens focus whose every spec
   * variable this method's own signature declares: the local writes the focus out in full, so a
   * variable only the lens names, a {@code Map} key under a source that never mentions it, would
   * have nowhere to come from and keeps the cast instead. A getter reads only what the source
   * names, so such a focus is reached only by an unchecked read, which the spec's analysis refuses;
   * the cast is kept as a guard rather than for any lens that analysis admits. The
   * declared-parameter list is the one {@link #methodTypeParameters} chooses, so the two cannot
   * diverge. The focus is named by the same {@link #focusTypeName} the sibling lens method's
   * signature uses.
   *
   * @param opticMethod the traversal method under generation
   * @param specInterface the spec interface declaring the parameters
   * @param sourceType the source type
   * @param focusType the traversal method's declared focus
   * @param targetPackage the package the generated class is written into
   * @return the checked local's type, or null for the cast path
   */
  private TypeName checkedLensReturnType(
      OpticMethodInfo opticMethod,
      TypeElement specInterface,
      TypeMirror sourceType,
      TypeMirror focusType,
      String targetPackage) {
    SpecAnalysis.TraversalHintInfo info = opticMethod.traversalHintInfo();
    if (!info.checkedComposition()) {
      return null;
    }
    List<? extends TypeParameterElement> declared =
        methodTypeParameters(specInterface, sourceType, focusType);
    for (TypeParameterElement parameter : specInterface.getTypeParameters()) {
      if (ProcessorUtils.mentions(info.lensFocus(), parameter) && !declared.contains(parameter)) {
        return null;
      }
    }
    return ParameterizedTypeName.get(
        getOpticClass(OpticKind.LENS),
        sourceTypeName(sourceType, specInterface, targetPackage),
        focusTypeName(info.lens(), info.lensDeclared(), specInterface, targetPackage));
  }

  /**
   * The name of the source type, with what the clauses on the way to {@code OpticsSpec} wrote on a
   * type variable's use: reading the source type under the spec's type arguments drops it.
   */
  private TypeName sourceTypeName(
      TypeMirror sourceType, TypeElement specInterface, String targetPackage) {
    // OpticsSpec<S>, whose S each clause on the way binds. The analyser read the source type there.
    TypeElement opticsSpec =
        (TypeElement) SpecHierarchy.opticsSpecOf(types, specInterface).orElseThrow().asElement();
    return ProcessorUtils.typeNameOf(
        types,
        elements,
        sourceType,
        opticsSpec.getTypeParameters().getFirst().asType(),
        (DeclaredType) specInterface.asType(),
        targetPackage);
  }

  /**
   * The name of an optic's focus, read from the optic's type as the spec has it and as its method
   * declares it. The declaration keeps an annotation written on a type variable's use, which
   * reading the method under the spec's type arguments drops. The analyser has matched the type as
   * an optic with both its arguments, so its name is parameterised with the focus second.
   *
   * @param optic the optic's type as the spec has it
   * @param declared the optic's type as its method declares it
   * @param specInterface the spec interface, which declares the method or inherits it
   * @param targetPackage the package the generated class is written into
   * @return the focus's name
   */
  private TypeName focusTypeName(
      TypeMirror optic, TypeMirror declared, TypeElement specInterface, String targetPackage) {
    return ((ParameterizedTypeName)
            ProcessorUtils.typeNameOf(
                types,
                elements,
                optic,
                declared,
                (DeclaredType) specInterface.asType(),
                targetPackage))
        .typeArguments()
        .get(1);
  }

  /**
   * Gets the class name for an optic kind.
   *
   * @param opticKind the optic kind
   * @return the class name
   */
  private ClassName getOpticClass(OpticKind opticKind) {
    return switch (opticKind) {
      case LENS -> ClassName.get(Lens.class);
      case PRISM -> ClassName.get(Prism.class);
      case TRAVERSAL -> ClassName.get(Traversal.class);
      case AFFINE -> ClassName.get("org.higherkindedj.optics", "Affine");
      case ISO -> ClassName.get("org.higherkindedj.optics", "Iso");
      case GETTER -> ClassName.get("org.higherkindedj.optics", "Getter");
      case FOLD -> ClassName.get("org.higherkindedj.optics", "Fold");
    };
  }

  /**
   * The article an optic kind's class name takes: {@code "an"} for {@code AFFINE} and {@code ISO},
   * {@code "a"} for every other kind.
   *
   * <p>It stays in this generator, not on {@link OpticKind}, because {@link SpecAnalysis} is held
   * at full coverage.
   *
   * @param opticKind the optic kind
   * @return the article
   */
  private static String article(OpticKind opticKind) {
    return switch (opticKind) {
      case AFFINE, ISO -> "an";
      case LENS, PRISM, TRAVERSAL, GETTER, FOLD -> "a";
    };
  }

  /**
   * Gets the parameterised type name for a type mirror.
   *
   * @param typeMirror the type mirror
   * @param targetPackage the package the generated class is written into
   * @return the type name, parameterised if the type has type arguments
   */
  // Package-private for tests.
  TypeName getParameterisedTypeName(TypeMirror typeMirror, String targetPackage) {
    // The whole walk, not a rebuild of the parameterised case: naming the arguments through
    // typeNameOf but the head through ClassName.get(element) would keep an annotation on a type
    // argument and drop one on the type itself.
    return ProcessorUtils.typeNameOf(types, elements, typeMirror, targetPackage);
  }

  /**
   * Derives the generated class name from the spec interface name.
   *
   * <p>If the interface name ends with "Spec", that suffix is removed. Otherwise, "Impl" is
   * appended to avoid naming conflicts with the source interface.
   *
   * @param interfaceName the spec interface simple name
   * @return the generated class name
   */
  public static String generatedClassName(String interfaceName) {
    if (interfaceName.endsWith("Spec")) {
      return interfaceName.substring(0, interfaceName.length() - 4);
    }
    return interfaceName + "Impl";
  }

  private void writeFile(Element at, String packageName, TypeSpec typeSpec, String rename) {
    GeneratedNames.write(
        env,
        at,
        "@ImportOptics",
        JavaFile.builder(packageName, typeSpec)
            .addFileComment("Generated by hkj-optics-processor. Do not edit.")
            .build(),
        rename);
  }
}
