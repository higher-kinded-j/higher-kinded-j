// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.optics.processing.external;

import com.palantir.javapoet.*;
import javax.annotation.processing.Messager;
import javax.annotation.processing.ProcessingEnvironment;
import javax.lang.model.element.Element;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.util.Elements;
import javax.lang.model.util.Types;
import org.higherkindedj.optics.Prism;
import org.higherkindedj.optics.processing.internal.GeneratedNames;
import org.higherkindedj.optics.processing.internal.SubtypePrismGenerator;

/**
 * Generates prism classes for external types (sealed interfaces and enums).
 *
 * <p>This generator creates a utility class with static methods that return {@link Prism} instances
 * for each permitted subtype of a sealed interface or each constant of an enum.
 */
public class ExternalPrismGenerator {

  private static final ClassName GENERATED_ANNOTATION =
      ClassName.get("org.higherkindedj.optics.annotations", "Generated");

  private final ProcessingEnvironment env;
  private final Messager messager;
  private final Types types;
  private final Elements elements;

  /**
   * Creates a new ExternalPrismGenerator.
   *
   * @param env the processing environment, whose filer writes the generated files, whose messager
   *     reports diagnostics, whose element utilities read whether a type-use annotation the prisms
   *     restate is deprecated, and whose type utilities read a class value against its member's
   *     bound
   */
  public ExternalPrismGenerator(ProcessingEnvironment env) {
    this.env = env;
    this.types = env.getTypeUtils();
    this.elements = env.getElementUtils();
    this.messager = env.getMessager();
  }

  /**
   * Generates a prisms class for an external sealed interface.
   *
   * @param analysis the type analysis for the sealed interface
   * @param targetPackage the target package for the generated class
   * @param originatingElement the annotated element that triggered generation
   */
  public void generateForSealedInterface(
      TypeAnalysis analysis, String targetPackage, Element originatingElement) {
    TypeElement sealedInterface = analysis.typeElement();
    String interfaceName = sealedInterface.getSimpleName().toString();
    String prismsClassName = interfaceName + "Prisms";

    TypeSpec.Builder prismsClassBuilder =
        TypeSpec.classBuilder(prismsClassName)
            .addAnnotation(GENERATED_ANNOTATION)
            .addJavadoc(
                "Generated optics for {@link $T}. Do not edit.", ClassName.get(sealedInterface))
            .addModifiers(Modifier.PUBLIC, Modifier.FINAL)
            .addMethod(MethodSpec.constructorBuilder().addModifiers(Modifier.PRIVATE).build())
            .addOriginatingElement(originatingElement);

    // Generate prism methods for each permitted subtype
    for (TypeElement subtype : analysis.permittedSubtypes()) {
      MethodSpec prism =
          SubtypePrismGenerator.prismMethodFor(
              types, elements, messager, "@ImportOptics", sealedInterface, subtype, targetPackage);
      if (prism != null) {
        prismsClassBuilder.addMethod(prism);
      }
    }

    writeFile(
        originatingElement,
        targetPackage,
        prismsClassBuilder.build(),
        "set @ImportOptics(targetPackage) to write the class into another package");
  }

  /**
   * Generates a prisms class for an external enum.
   *
   * @param analysis the type analysis for the enum
   * @param targetPackage the target package for the generated class
   * @param originatingElement the annotated element that triggered generation
   */
  public void generateForEnum(
      TypeAnalysis analysis, String targetPackage, Element originatingElement) {
    TypeElement enumElement = analysis.typeElement();
    String enumName = enumElement.getSimpleName().toString();
    String prismsClassName = enumName + "Prisms";

    TypeSpec.Builder prismsClassBuilder =
        TypeSpec.classBuilder(prismsClassName)
            .addAnnotation(GENERATED_ANNOTATION)
            .addJavadoc("Generated optics for {@link $T}. Do not edit.", ClassName.get(enumElement))
            .addModifiers(Modifier.PUBLIC, Modifier.FINAL)
            .addMethod(MethodSpec.constructorBuilder().addModifiers(Modifier.PRIVATE).build())
            .addOriginatingElement(originatingElement);

    // Generate prism methods for each enum constant
    for (VariableElement constant : analysis.enumConstants()) {
      prismsClassBuilder.addMethod(
          SubtypePrismGenerator.enumConstantPrismMethodFor(elements, enumElement, constant));
    }

    writeFile(
        originatingElement,
        targetPackage,
        prismsClassBuilder.build(),
        "set @ImportOptics(targetPackage) to write the class into another package");
  }

  private void writeFile(Element at, String packageName, TypeSpec typeSpec, String rename) {
    GeneratedNames.write(
        env,
        at,
        "@ImportOptics",
        JavaFile.builder(packageName, typeSpec)
            .addFileComment("Generated by hkj-optics-processor. Do not edit.")
            .build(),
        rename,
        "Two @ImportOptics that import one type into one package both write its class, and"
            + " another processor may write a class of that name too.");
  }
}
