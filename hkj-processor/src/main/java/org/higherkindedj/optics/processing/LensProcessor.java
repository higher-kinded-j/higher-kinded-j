// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.optics.processing;

import com.google.auto.service.AutoService;
import com.palantir.javapoet.*;
import java.util.List;
import java.util.Locale;
import java.util.Set;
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
import org.higherkindedj.optics.Lens;
import org.higherkindedj.optics.annotations.GenerateLenses;
import org.higherkindedj.optics.processing.internal.AccessorFunction;
import org.higherkindedj.optics.processing.internal.Diagnostics;
import org.higherkindedj.optics.processing.internal.GeneratedNames;
import org.higherkindedj.optics.processing.internal.Reachability;
import org.higherkindedj.optics.processing.util.ProcessorUtils;

/** Annotation processor that generates Lens optics for record types. */
@AutoService(Processor.class)
@SupportedAnnotationTypes("org.higherkindedj.optics.annotations.GenerateLenses")
public class LensProcessor extends AbstractProcessor {

  @Override
  public SourceVersion getSupportedSourceVersion() {
    return SourceVersion.latestSupported();
  }

  /** Creates a new LensProcessor. */
  public LensProcessor() {}

  /** The records waiting for a type a later round brings (see {@link WaitingOptics}). */
  private final WaitingOptics waiting = new WaitingOptics(GenerateLenses.class);

  @Override
  public boolean process(Set<? extends TypeElement> annotations, RoundEnvironment roundEnv) {
    WaitingOptics.Round round = waiting.round(processingEnv, roundEnv);
    for (Element element : round.elements()) {
      if (element.getKind() != ElementKind.RECORD) {
        Diagnostics.error(
            processingEnv.getMessager(),
            element,
            "@GenerateLenses",
            "can only be applied to records, but '"
                + element.getSimpleName()
                + "' is a "
                + element.getKind().toString().toLowerCase(Locale.ROOT)
                + ".",
            "The processor derives one Lens per record component.",
            "Move the annotation to a record, or use @ImportOptics with an OpticsSpec"
                + " interface for types you cannot change.");
        continue;
      }
      if (round.ready(element)) {
        generateLensesFile((TypeElement) element);
      }
    }
    return true;
  }

  private void generateLensesFile(TypeElement recordElement) {
    String recordName = recordElement.getSimpleName().toString();
    String defaultPackage =
        processingEnv.getElementUtils().getPackageOf(recordElement).getQualifiedName().toString();

    // Check for custom target package in annotation
    GenerateLenses annotation = recordElement.getAnnotation(GenerateLenses.class);
    String targetPackage = annotation.targetPackage();
    String packageName = targetPackage.isEmpty() ? defaultPackage : targetPackage;
    if (!Reachability.check(
        processingEnv,
        "@GenerateLenses",
        recordElement,
        Reachability.companion(packageName, defaultPackage),
        Reachability.record(recordElement, recordElement.getRecordComponents()))) {
      return;
    }

    String lensesClassName = recordName + "Lenses";

    final ClassName generatedAnnotation =
        ClassName.get("org.higherkindedj.optics.annotations", "Generated");

    TypeSpec.Builder lensesClassBuilder =
        TypeSpec.classBuilder(lensesClassName)
            .addOriginatingElement(recordElement)
            .addAnnotation(generatedAnnotation)
            .addJavadoc(
                "Generated optics for $L. Do not edit.",
                Reachability.javadocName(
                    processingEnv.getElementUtils(), recordElement, packageName))
            .addModifiers(Modifier.PUBLIC, Modifier.FINAL)
            .addMethod(MethodSpec.constructorBuilder().addModifiers(Modifier.PRIVATE).build());

    List<? extends RecordComponentElement> components = recordElement.getRecordComponents();
    TypeName recordTypeName = getParameterizedTypeName(recordElement, packageName);

    for (RecordComponentElement component : components) {
      lensesClassBuilder.addMethod(
          createLensMethod(component, recordElement, recordTypeName, packageName));
    }

    for (RecordComponentElement component : components) {
      lensesClassBuilder.addMethod(
          createWithMethod(component, recordElement, recordTypeName, packageName));
    }

    JavaFile javaFile =
        JavaFile.builder(packageName, lensesClassBuilder.build())
            .addFileComment("Generated by hkj-optics-processor. Do not edit.")
            .build();

    GeneratedNames.write(
        processingEnv,
        recordElement,
        "@GenerateLenses",
        javaFile,
        "rename '"
            + recordElement.getSimpleName()
            + "', whose Lenses class takes its name, or set @GenerateLenses(targetPackage) to write"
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

  private MethodSpec createLensMethod(
      RecordComponentElement component,
      TypeElement recordElement,
      TypeName recordTypeName,
      String packageName) {

    String componentName = component.getSimpleName().toString();
    TypeName componentTypeName =
        ProcessorUtils.typeNameOf(
            processingEnv.getTypeUtils(),
            processingEnv.getElementUtils(),
            component.asType(),
            packageName);

    ParameterizedTypeName lensTypeName =
        ParameterizedTypeName.get(
            ClassName.get(Lens.class), recordTypeName, componentTypeName.box());

    MethodSpec.Builder methodBuilder =
        MethodSpec.methodBuilder(componentName)
            .addJavadoc(
                "Creates a {@link $T} for the {@code $L} field of {@link $T}.\n\n"
                    + "@return A non-null {@code Lens<$T, $T>}.",
                Lens.class,
                component.getSimpleName(),
                recordTypeName,
                recordTypeName,
                componentTypeName.box())
            // The lens type and the record's type-parameter bounds are written out here, and the
            // body calls the record's accessors and constructor.
            .addAnnotations(
                ProcessorUtils.rebuildSuppression(
                    processingEnv.getElementUtils(),
                    processingEnv.getTypeUtils(),
                    component.asType(),
                    recordElement))
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .returns(lensTypeName);

    for (TypeParameterElement typeParam : recordElement.getTypeParameters()) {
      methodBuilder.addTypeVariable(
          ProcessorUtils.typeVariableOf(
              processingEnv.getTypeUtils(),
              processingEnv.getElementUtils(),
              typeParam,
              packageName));
    }

    String constructorArgs = ProcessorUtils.rebuildArguments(recordElement, componentName);

    methodBuilder.addStatement(
        "return $T.of($L, (source, newValue) -> new $T($L))",
        Lens.class,
        AccessorFunction.of(
            processingEnv.getElementUtils(),
            processingEnv.getTypeUtils(),
            recordElement,
            recordTypeName,
            componentName,
            packageName),
        recordTypeName,
        constructorArgs);

    return methodBuilder.build();
  }

  private MethodSpec createWithMethod(
      RecordComponentElement component,
      TypeElement recordElement,
      TypeName recordTypeName,
      String packageName) {

    String componentName = component.getSimpleName().toString();
    TypeName componentTypeName =
        ProcessorUtils.typeNameOf(
            processingEnv.getTypeUtils(),
            processingEnv.getElementUtils(),
            component.asType(),
            packageName);
    String methodName = "with" + ProcessorUtils.capitalise(componentName);
    String parameterName = "new" + ProcessorUtils.capitalise(componentName);
    String lensesClassName = recordElement.getSimpleName().toString() + "Lenses";

    MethodSpec.Builder methodBuilder =
        MethodSpec.methodBuilder(methodName)
            .addJavadoc(
                "Creates a new {@link $T} instance with an updated {@code $L} field.\n"
                    + "<p>This is a convenience method that uses the {@link #$L()} lens.\n\n"
                    + "@param source The original {@code $T} instance.\n"
                    + "@param $L The new value for the {@code $L} field.\n"
                    + "@return A new, updated {@code $T} instance.",
                recordTypeName,
                componentName,
                componentName,
                recordTypeName,
                parameterName,
                componentName,
                recordTypeName)
            .addAnnotations(
                ProcessorUtils.writtenTypesSuppression(
                    processingEnv.getElementUtils(), component.asType(), recordElement))
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .returns(recordTypeName)
            .addParameter(recordTypeName, "source")
            .addParameter(componentTypeName, parameterName);

    List<? extends TypeParameterElement> typeParameters = recordElement.getTypeParameters();
    for (TypeParameterElement typeParam : typeParameters) {
      methodBuilder.addTypeVariable(
          ProcessorUtils.typeVariableOf(
              processingEnv.getTypeUtils(),
              processingEnv.getElementUtils(),
              typeParam,
              packageName));
    }

    methodBuilder.addStatement(
        "return $L.set($L, source)",
        ProcessorUtils.ownCall(
            ClassName.get(packageName, lensesClassName), typeParameters, componentName),
        parameterName);

    return methodBuilder.build();
  }
}
