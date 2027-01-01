// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.optics.processing;

import com.google.auto.service.AutoService;
import com.palantir.javapoet.*;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;
import javax.annotation.processing.AbstractProcessor;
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
import javax.lang.model.type.WildcardType;
import javax.lang.model.util.Elements;
import javax.lang.model.util.Types;
import javax.tools.Diagnostic;
import org.higherkindedj.optics.Fold;
import org.higherkindedj.optics.annotations.GenerateFolds;
import org.higherkindedj.optics.processing.internal.GeneratedNames;
import org.higherkindedj.optics.processing.internal.HiddenTypes;
import org.higherkindedj.optics.processing.internal.NestedOptic;
import org.higherkindedj.optics.processing.internal.NestedTypeNames;
import org.higherkindedj.optics.processing.internal.Reachability;
import org.higherkindedj.optics.processing.internal.WrittenType;
import org.higherkindedj.optics.processing.util.ProcessorUtils;

/** Annotation processor that generates Fold optics for record types. */
@AutoService(Processor.class)
@SupportedAnnotationTypes("org.higherkindedj.optics.annotations.GenerateFolds")
public class FoldProcessor extends AbstractProcessor {

  private static final ClassName GENERATED =
      ClassName.get("org.higherkindedj.optics.annotations", "Generated");
  private static final ClassName MONOID = ClassName.get("org.higherkindedj.hkt", "Monoid");
  private static final ClassName FUNCTION = ClassName.get("java.util.function", "Function");

  /**
   * The method a fold of a type javac hides passes its value through (see {@link #notIterable}).
   */
  private static final String NOT_ITERABLE = "notIterable";

  @Override
  public SourceVersion getSupportedSourceVersion() {
    return SourceVersion.latestSupported();
  }

  /** Creates a new FoldProcessor. */
  public FoldProcessor() {}

  /** The records waiting for a type a later round brings (see {@link WaitingOptics}). */
  private final WaitingOptics waiting =
      // Every component is asked whether it is an Iterable, and one that is, for its whole
      // hierarchy; one that is not has had it all read by then.
      new WaitingOptics(GenerateFolds.class, component -> true, Set.of());

  @Override
  public boolean process(Set<? extends TypeElement> annotations, RoundEnvironment roundEnv) {
    WaitingOptics.Round round = waiting.round(processingEnv, roundEnv);
    for (Element element : round.elements()) {
      if (element.getKind() != ElementKind.RECORD) {
        error("The @GenerateFolds annotation can only be applied to records.", element);
        continue;
      }
      if (round.ready(element)) {
        generateFoldsFile((TypeElement) element, round);
      }
    }
    return true;
  }

  private void generateFoldsFile(TypeElement recordElement, WaitingOptics.Round round) {
    String recordName = recordElement.getSimpleName().toString();
    String defaultPackage =
        processingEnv.getElementUtils().getPackageOf(recordElement).getQualifiedName().toString();

    // Check for custom target package in annotation
    GenerateFolds annotation = recordElement.getAnnotation(GenerateFolds.class);
    String targetPackage = annotation.targetPackage();
    String packageName = targetPackage.isEmpty() ? defaultPackage : targetPackage;
    if (!Reachability.check(
        processingEnv,
        "@GenerateFolds",
        recordElement,
        Reachability.companion(packageName, defaultPackage),
        Reachability.record(recordElement, recordElement.getRecordComponents()))) {
      return;
    }

    String foldsClassName = recordName + "Folds";

    TypeSpec.Builder foldsClassBuilder =
        TypeSpec.classBuilder(foldsClassName)
            .addOriginatingElement(recordElement)
            .addAnnotation(GENERATED)
            .addJavadoc(
                "Generated optics for $L. Do not edit.",
                Reachability.javadocName(
                    processingEnv.getElementUtils(), recordElement, packageName))
            .addModifiers(Modifier.PUBLIC, Modifier.FINAL)
            .addMethod(MethodSpec.constructorBuilder().addModifiers(Modifier.PRIVATE).build());

    List<? extends RecordComponentElement> components = recordElement.getRecordComponents();
    TypeName recordTypeName = getParameterizedTypeName(recordElement, packageName);

    final NestedTypeNames names = new NestedTypeNames(foldsClassName);
    for (RecordComponentElement component : components) {
      createFold(
              component,
              recordElement,
              recordTypeName,
              names,
              packageName,
              round.hiding(component.asType()))
          .addTo(foldsClassBuilder);
    }

    JavaFile javaFile =
        JavaFile.builder(packageName, foldsClassBuilder.build())
            .addFileComment("Generated by hkj-optics-processor. Do not edit.")
            .build();

    GeneratedNames.write(
        processingEnv,
        recordElement,
        "@GenerateFolds",
        javaFile,
        "rename '"
            + recordElement.getSimpleName()
            + "', whose Folds class takes its name, or set @GenerateFolds(targetPackage) to write"
            + " the class into another package");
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

  private NestedOptic createFold(
      RecordComponentElement component,
      TypeElement recordElement,
      TypeName recordTypeName,
      NestedTypeNames names,
      String packageName,
      Optional<TypeElement> hiding) {

    String componentName = component.getSimpleName().toString();
    TypeName componentTypeName =
        ProcessorUtils.typeNameOf(
            processingEnv.getTypeUtils(),
            processingEnv.getElementUtils(),
            component.asType(),
            packageName);

    // Check if this is an Iterable type (List, Set, etc.)
    boolean isIterable = isIterableType(component.asType());
    Optional<TypeMirror> element =
        isIterable ? nameableElementOf(component, packageName) : Optional.empty();
    TypeName targetType =
        isIterable ? getElementType(element, packageName) : componentTypeName.box();
    // The element is written out too, and the component's own type need not name it: a Names
    // extends ArrayList<List> says nothing of the raw List its fold is of.
    List<TypeMirror> written =
        Stream.concat(Stream.of(component.asType(), recordElement.asType()), element.stream())
            .toList();

    ParameterizedTypeName foldTypeName =
        ParameterizedTypeName.get(ClassName.get(Fold.class), recordTypeName, targetType);

    // The monoid's type variable is declared beside the record's own, so it takes a name the
    // record has not.
    TypeVariableName monoidType =
        TypeVariableName.get(ProcessorUtils.freeTypeVariableName("M", recordElement));
    MethodSpec.Builder foldMap =
        MethodSpec.methodBuilder("foldMap")
            .addAnnotation(Override.class)
            .addModifiers(Modifier.PUBLIC)
            .addTypeVariable(monoidType)
            .returns(monoidType)
            .addParameter(ParameterizedTypeName.get(MONOID, monoidType), "monoid")
            .addParameter(
                ParameterizedTypeName.get(
                    FUNCTION,
                    WildcardTypeName.supertypeOf(targetType),
                    WildcardTypeName.subtypeOf(monoidType)),
                "f")
            .addParameter(recordTypeName, "source");
    // A primitive holds no null whatever annotation javac lets onto it, and comparing one with
    // null does not compile.
    if (!component.asType().getKind().isPrimitive()
        && NullableAnnotations.hasNullableAnnotation(component)) {
      // A null the component is declared to hold has nothing in it to fold, as the Focus path
      // reads it, so the fold gives the monoid's empty value rather than a null to the function.
      foldMap
          .beginControlFlow("if (source.$L() == null)", componentName)
          .addStatement("return monoid.empty()")
          .endControlFlow();
    }
    if (isIterable) {
      // For Iterable types, combine through Monoid.combineMapped, so a monoid with a linear
      // combineAll folds in linear time, and a fix to how folds combine reaches this class when the
      // library is upgraded, without regenerating it. The element type is named as the fold's own:
      // inference would take whatever the container's class declares, which can be a type this
      // package cannot see (a Grid extends ArrayList<Sku> with Sku private beside it).
      foldMap.addStatement(
          "return monoid.<$T>combineMapped(source.$L(), f)", targetType, componentName);
    } else if (hiding.isPresent()) {
      // javac hides whether this type is an Iterable, and the fold must not take one as a single
      // value, so its own compile, which reads the type as written, is made to refuse one.
      foldMap
          .addComment(
              "javac does not show HKJ whether this type is an Iterable. Where it is one, this does"
                  + " not compile.")
          .addComment("$L", HiddenTypes.fix("the fold", hiding.get()))
          .addStatement("return f.apply($L(source.$L()))", NOT_ITERABLE, componentName);
    } else {
      // For non-Iterable types, just apply function to the single value
      foldMap.addStatement("return f.apply(source.$L())", componentName);
    }

    String implementationName = names.claim(componentName, "Fold");
    TypeSpec.Builder implementation =
        TypeSpec.classBuilder(implementationName)
            .addAnnotation(GENERATED)
            // The class declares the record's type parameters and names the fold type in its
            // superinterface clause, neither of which a member annotation reaches, and its body
            // calls the component's accessor.
            .addAnnotations(
                ProcessorUtils.memberSuppression(
                    processingEnv.getElementUtils(),
                    written,
                    recordElement.getTypeParameters(),
                    Stream.of(ProcessorUtils.accessorOf(component))))
            .addModifiers(Modifier.PRIVATE, Modifier.STATIC, Modifier.FINAL)
            .addSuperinterface(foldTypeName)
            .addMethod(foldMap.build());
    if (hiding.isPresent()) {
      notIterable().forEach(implementation::addMethod);
    }

    MethodSpec.Builder factory =
        MethodSpec.methodBuilder(componentName)
            .addJavadoc(
                "Creates a {@link $T} for the {@code $L} field of {@link $T}.\n\n"
                    + "@return A non-null {@code Fold<$T, $T>}.",
                Fold.class,
                component.getSimpleName(),
                recordTypeName,
                recordTypeName,
                targetType)
            // The fold type and the record's type-parameter bounds are written out here.
            .addAnnotations(
                ProcessorUtils.memberSuppression(
                    processingEnv.getElementUtils(),
                    written,
                    recordElement.getTypeParameters(),
                    Stream.empty()))
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .returns(foldTypeName);

    // The implementation is declared beside the factory, not inside it, so it declares the
    // record's type variables for itself.
    for (TypeParameterElement typeParameter : recordElement.getTypeParameters()) {
      TypeVariableName typeVariable =
          ProcessorUtils.typeVariableOf(
              processingEnv.getTypeUtils(),
              processingEnv.getElementUtils(),
              typeParameter,
              packageName);
      factory.addTypeVariable(typeVariable);
      implementation.addTypeVariable(typeVariable);
    }
    String typeArguments = recordElement.getTypeParameters().isEmpty() ? "" : "<>";

    return new NestedOptic(
        implementation.build(),
        factory.addStatement("return new $L$L()", implementationName, typeArguments).build());
  }

  /**
   * The two overloads a fold of a type javac hides passes its value through. One hands the value
   * back. The other takes an {@code Iterable}, which javac prefers for one, and returns nothing, so
   * the call does not compile there.
   */
  private static List<MethodSpec> notIterable() {
    TypeVariableName value = TypeVariableName.get("A");
    return List.of(
        MethodSpec.methodBuilder(NOT_ITERABLE)
            .addModifiers(Modifier.PRIVATE, Modifier.STATIC)
            .addTypeVariable(value)
            .returns(value)
            .addParameter(value, "value")
            .addStatement("return value")
            .build(),
        MethodSpec.methodBuilder(NOT_ITERABLE)
            .addModifiers(Modifier.PRIVATE, Modifier.STATIC)
            .addParameter(
                ParameterizedTypeName.get(
                    ClassName.get(Iterable.class), WildcardTypeName.subtypeOf(Object.class)),
                "value")
            .build());
  }

  private boolean isIterableType(TypeMirror type) {
    // A kind test, not instanceof: javac's error type for a class not written yet, as another
    // element's companion is, is a DeclaredType too, and passes for a subtype of anything.
    if (type.getKind() != TypeKind.DECLARED) {
      return false;
    }
    Types typeUtils = processingEnv.getTypeUtils();
    Elements elementUtils = processingEnv.getElementUtils();

    // Get the Iterable type element
    TypeElement iterableElement = elementUtils.getTypeElement("java.lang.Iterable");
    if (iterableElement == null) {
      return false;
    }

    // Erase both types to compare raw types (handles generic parameters)
    TypeMirror erasedType = typeUtils.erasure(type);
    TypeMirror erasedIterable = typeUtils.erasure(iterableElement.asType());

    // Check if the type is a subtype of Iterable
    return typeUtils.isSubtype(erasedType, erasedIterable);
  }

  /** The element an iterable component is folded as, or empty where the fold is of Object. */
  private Optional<TypeMirror> nameableElementOf(
      RecordComponentElement component, String packageName) {
    // Only called for iterable components, and isIterableType requires a declared type. An element
    // the generated class cannot name is folded as Object, which every element is.
    return elementOf((DeclaredType) component.asType())
        .filter(
            element ->
                Reachability.firstHidden(
                        processingEnv.getElementUtils(),
                        packageName,
                        Stream.of(Reachability.Crossing.member("the element", element)))
                    .isEmpty())
        .filter(element -> WrittenType.partsOf(element).allMatch(part -> writable(part, component)))
        .filter(element -> handsOut(component, element));
  }

  /**
   * Whether the component is an {@code Iterable} of the element once that is written out. Each part
   * of an element can be writable while the whole is not what the component hands out. A wildcard
   * can land where the element is not covariant in it, as {@code Grid<?>} gives {@code
   * List<List<?>>} where {@code Grid<T> implements Iterable<List<List<T>>>}. The bound a wildcard
   * stands for can name a type parameter the generated class does not have, as {@code Ranked<?>}
   * does where {@code Ranked<T extends Comparable<T>> implements Iterable<Class<? extends T>>}.
   */
  private boolean handsOut(RecordComponentElement component, TypeMirror element) {
    // A wildcard element is folded as the type it stands for, and cannot be wrapped in another.
    if (element.getKind() == TypeKind.WILDCARD) {
      return true;
    }
    Types typeUtils = processingEnv.getTypeUtils();
    TypeElement iterable = processingEnv.getElementUtils().getTypeElement("java.lang.Iterable");
    return typeUtils.isAssignable(
        component.asType(),
        typeUtils.getDeclaredType(iterable, typeUtils.getWildcardType(element, null)));
  }

  /**
   * Whether the generated class can write out one part of an element type the component need not
   * name itself. It cannot write a class its module does not see, as one missing from the classpath
   * or in a package a library does not export, nor an array of a wildcard, as {@code Rows<?>} hands
   * out where {@code Rows<T> implements Iterable<T[]>}, nor a wildcard bounded by a wildcard, as
   * {@code Handlers<?>} hands out where {@code Handlers<T> implements Iterable<Consumer<? super
   * T>>}. A name javac has not resolved is kept where the component writes it, as {@code
   * List<AddressFocus>} does for a companion this build has yet to write.
   */
  private boolean writable(TypeMirror part, RecordComponentElement component) {
    Elements elementUtils = processingEnv.getElementUtils();
    Types typeUtils = processingEnv.getTypeUtils();
    return switch (part.getKind()) {
      case ERROR ->
          WrittenType.partsOf(component.asType())
              .anyMatch(named -> typeUtils.asElement(part).equals(typeUtils.asElement(named)));
      case ARRAY -> ((ArrayType) part).getComponentType().getKind() != TypeKind.WILDCARD;
      case WILDCARD -> {
        WildcardType wildcard = (WildcardType) part;
        yield Stream.of(wildcard.getExtendsBound(), wildcard.getSuperBound())
            .filter(Objects::nonNull)
            .noneMatch(bound -> bound.getKind() == TypeKind.WILDCARD);
      }
      case DECLARED ->
          elementUtils.getTypeElement(
                  elementUtils.getModuleOf(component),
                  ((TypeElement) typeUtils.asElement(part)).getQualifiedName())
              != null;
      default -> true;
    };
  }

  private TypeName getElementType(Optional<TypeMirror> element, String packageName) {
    // A wildcard element is named as the type it stands for, since a wildcard cannot be written
    // into the fold's signature.
    return element
        .map(
            named ->
                ProcessorUtils.resolvedTypeNameOf(
                        processingEnv.getTypeUtils(),
                        processingEnv.getElementUtils(),
                        named,
                        packageName)
                    .box())
        .orElse(ClassName.get(Object.class));
  }

  /**
   * The type an {@code Iterable} hands out, as {@code container} has it: the argument its {@code
   * Iterable} supertype takes, however far above the container's class that is declared. Where that
   * argument is one of the class's own type parameters, the answer is the argument the container
   * writes for it, which keeps its wildcard and its type-use annotations. Empty for a raw type.
   */
  private Optional<TypeMirror> elementOf(DeclaredType container) {
    TypeElement declaration = (TypeElement) container.asElement();
    Optional<TypeMirror> declared = iterableArgument(declaration.asType());
    int own =
        declared
            .map(processingEnv.getTypeUtils()::asElement)
            .map(declaration.getTypeParameters()::indexOf)
            .orElse(-1);
    if (own < 0) {
      return declared.flatMap(ignored -> iterableArgument(container));
    }
    return container.getTypeArguments().isEmpty()
        ? Optional.empty()
        : Optional.of(container.getTypeArguments().get(own));
  }

  /** The argument {@code type} or a supertype of it gives {@code Iterable}, or empty for none. */
  private Optional<TypeMirror> iterableArgument(TypeMirror type) {
    Types typeUtils = processingEnv.getTypeUtils();
    TypeElement iterable = processingEnv.getElementUtils().getTypeElement("java.lang.Iterable");
    return HiddenTypes.hierarchyOf(typeUtils, type).stream()
        .filter(met -> iterable.equals(typeUtils.asElement(met)))
        .findFirst()
        .flatMap(met -> ((DeclaredType) met).getTypeArguments().stream().findFirst())
        .map(TypeMirror.class::cast);
  }

  private void error(String msg, Element e) {
    processingEnv.getMessager().printMessage(Diagnostic.Kind.ERROR, msg, e);
  }
}
