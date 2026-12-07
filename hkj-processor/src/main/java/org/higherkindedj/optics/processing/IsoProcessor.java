// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.optics.processing;

import static javax.lang.model.element.Modifier.FINAL;
import static javax.lang.model.element.Modifier.PUBLIC;
import static javax.lang.model.element.Modifier.STATIC;

import com.google.auto.service.AutoService;
import com.palantir.javapoet.*;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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
import javax.lang.model.util.ElementFilter;
import org.higherkindedj.optics.Iso;
import org.higherkindedj.optics.annotations.GenerateIsos;
import org.higherkindedj.optics.processing.internal.Diagnostics;
import org.higherkindedj.optics.processing.internal.GeneratedNames;
import org.higherkindedj.optics.processing.internal.Reachability;
import org.higherkindedj.optics.processing.util.ProcessorUtils;

/**
 * An annotation processor that generates, for each class declaring methods annotated with {@link
 * GenerateIsos}, a container class holding one static Iso field per method. Methods of one class
 * that name different target packages get a container in each.
 */
@AutoService(Processor.class)
@SupportedAnnotationTypes("org.higherkindedj.optics.annotations.GenerateIsos")
public final class IsoProcessor extends AbstractProcessor {

  private static final String TAG = "@GenerateIsos";

  @Override
  public SourceVersion getSupportedSourceVersion() {
    return SourceVersion.latestSupported();
  }

  /** Creates a new IsoProcessor. */
  public IsoProcessor() {}

  /** The methods waiting for a type a later round brings (see {@link WaitingOptics}). */
  private final WaitingOptics waiting = new WaitingOptics(GenerateIsos.class);

  @Override
  public boolean process(
      final Set<? extends TypeElement> annotations, final RoundEnvironment roundEnv) {
    WaitingOptics.Round round = waiting.round(processingEnv, roundEnv);
    final Map<TypeElement, List<ExecutableElement>> byClass =
        ElementFilter.methodsIn(round.elements()).stream()
            .collect(
                Collectors.groupingBy(
                    method -> (TypeElement) method.getEnclosingElement(),
                    LinkedHashMap::new,
                    Collectors.toList()));
    byClass.forEach(
        (owner, methods) -> {
          // A class's methods may share a container, and the package a waiting one targets may not
          // be readable yet, so each waits while any of them does.
          if (round.readyTogether(methods)) {
            writeIsoClasses(owner, methods);
          }
        });
    return true;
  }

  /**
   * Reports a method the generated field cannot be written for, and returns whether it did.
   *
   * <p>The iso is published as a {@code public static final} field initialised by calling the
   * method, so every question here is one about that field: can its type be written down, and can
   * its initialiser reach the method. Answering them at the declaration is the point — left
   * ungated, each of these emitted a field javac then refused, in a file the author never wrote.
   *
   * @param method the annotated method
   * @param targetPackage the package the generated class is written into
   * @return true when the method was rejected and an error reported
   */
  private boolean rejectsUnwritableMethod(
      final ExecutableElement method, final String targetPackage) {

    final String name = method.getSimpleName().toString();
    if (!(method.getReturnType() instanceof DeclaredType returned)
        || !isoElement(returned)
        || returned.getTypeArguments().size() != 2) {
      Diagnostics.error(
          processingEnv.getMessager(),
          method,
          TAG,
          "'" + name + "' does not return an Iso with both type arguments.",
          "The generated field is typed from the two arguments of the method's returned Iso, and"
              + " there is nothing to read them off.",
          "Return 'Iso<S, A>' naming both, as 'Iso<Point, Tuple2<Integer, Integer>>'.");
      return true;
    }
    // What matters is whether a variable reaches the field's own type, not whether the method
    // declares one: '<T> Iso<Box, String>' names none of its T and writes down perfectly well,
    // while an instance method of 'Holder<X>' returning 'Iso<Box<X>, X>' declares nothing and
    // names X twice.
    if (returned.getTypeArguments().stream().anyMatch(ProcessorUtils::namesTypeVariable)) {
      Diagnostics.error(
          processingEnv.getMessager(),
          method,
          TAG,
          "the iso returned by '" + name + "' names a type variable.",
          "It is published as a static final field, which has nowhere to declare one; the field"
              + " would name a variable nothing brings into scope.",
          "Give the iso concrete type arguments at the declaration (e.g. 'Iso<Box<String>,"
              + " String>' rather than '<T> Iso<Box<T>, T>'), or drop @GenerateIsos and call '"
              + name
              + "()' directly.");
      return true;
    }
    if (!method.getModifiers().contains(STATIC)) {
      Diagnostics.error(
          processingEnv.getMessager(),
          method,
          TAG,
          "'" + name + "' is not static.",
          "The generated field initialises itself by calling the method, and a static initialiser"
              + " has no instance to call it on.",
          "Make '" + name + "' static.");
      return true;
    }
    if (!method.getParameters().isEmpty()) {
      Diagnostics.error(
          processingEnv.getMessager(),
          method,
          TAG,
          "'" + name + "' takes parameters.",
          "The generated field initialises itself by calling the method with no arguments, and"
              + " there is nothing for it to pass.",
          "Take the arguments away, or drop @GenerateIsos and call '" + name + "(...)' directly.");
      return true;
    }
    String ownPackage =
        processingEnv.getElementUtils().getPackageOf(method).getQualifiedName().toString();
    if (!Reachability.check(
        processingEnv,
        TAG,
        method,
        new Reachability.Target(
            targetPackage,
            "The generated field writes its own type out in full, so every type named inside it"
                + " has to be visible where the field is declared.",
            Reachability.removingTargetPackage(targetPackage, ownPackage)),
        returned.getTypeArguments().stream()
            .map(
                argument ->
                    Reachability.Crossing.member(
                        "the iso returned by '" + name + "'", argument)))) {
      return true;
    }
    if (!ProcessorUtils.reachableFrom(processingEnv.getElementUtils(), method, targetPackage)) {
      Diagnostics.error(
          processingEnv.getMessager(),
          method,
          TAG,
          "'" + name + "' cannot be reached from '" + targetPackage + "'.",
          "The generated field calls the method from the class written into that package, and"
              + " neither the method nor a type enclosing it is visible there.",
          "Make '"
              + name
              + "' and the types enclosing it public, or generate into the package they are"
              + " already visible from.");
      return true;
    }
    return false;
  }

  /**
   * Whether a declared type is {@code org.higherkindedj.optics.Iso} itself.
   *
   * <p>Cast, not a pattern: a declared type's element is a {@link TypeElement}, an unresolvable one
   * included, so there is no other kind for a test to turn away.
   */
  private static boolean isoElement(final DeclaredType type) {
    return ((TypeElement) type.asElement())
        .getQualifiedName()
        .contentEquals(Iso.class.getCanonicalName());
  }

  /**
   * Writes a class's containers: one for each package its methods target, holding a field for each
   * method that can have one, in name order, which reads the same from source and from a class
   * file, where javac meets the methods in another order.
   */
  private void writeIsoClasses(
      final TypeElement classElement, final List<ExecutableElement> methods) {
    final String defaultPackage =
        processingEnv.getElementUtils().getPackageOf(classElement).getQualifiedName().toString();
    final Map<String, List<ExecutableElement>> byPackage =
        methods.stream()
            .sorted(Comparator.comparing(method -> method.getSimpleName().toString()))
            .collect(
                Collectors.groupingBy(
                    method -> targetPackageOf(method, defaultPackage),
                    LinkedHashMap::new,
                    Collectors.toList()));
    byPackage.forEach(
        (packageName, targeting) -> {
          final List<ExecutableElement> writable =
              targeting.stream()
                  .filter(method -> !rejectsUnwritableMethod(method, packageName))
                  .toList();
          if (!writable.isEmpty()) {
            writeIsoClass(classElement, packageName, writable);
          }
        });
  }

  /** The package a method's container is written into: its targetPackage, or its class's. */
  private static String targetPackageOf(
      final ExecutableElement method, final String defaultPackage) {
    final String targetPackage = method.getAnnotation(GenerateIsos.class).targetPackage();
    return targetPackage.isEmpty() ? defaultPackage : targetPackage;
  }

  /** The field a method's iso is published as, its initialiser calling the method. */
  private FieldSpec isoField(
      final TypeElement classElement, final ExecutableElement method, final String packageName) {
    final String methodName = method.getSimpleName().toString();
    // Checked by rejectsUnwritableMethod: a two-argument Iso, naming no type variable.
    final List<? extends TypeMirror> typeArguments =
        ((DeclaredType) method.getReturnType()).getTypeArguments();

    final TypeName sTypeName =
        ProcessorUtils.typeNameOf(
            processingEnv.getTypeUtils(),
            processingEnv.getElementUtils(),
            typeArguments.get(0),
            packageName);
    final TypeName aTypeName =
        ProcessorUtils.typeNameOf(
            processingEnv.getTypeUtils(),
            processingEnv.getElementUtils(),
            typeArguments.get(1),
            packageName);
    final TypeName isoTypeName =
        ParameterizedTypeName.get(ClassName.get(Iso.class), sTypeName, aTypeName);

    return FieldSpec.builder(isoTypeName, methodName, PUBLIC, STATIC, FINAL)
        // The field restates the Iso the annotated method declares, raw arguments and all, and
        // its initialiser calls that method on the class that declares it.
        .addAnnotations(
            ProcessorUtils.memberSuppression(
                processingEnv.getElementUtils(),
                Stream.concat(typeArguments.stream(), Stream.of(classElement.asType())).toList(),
                List.of(),
                Stream.of(method)))
        .initializer("$T.$L()", ClassName.get(classElement), methodName)
        .build();
  }

  /**
   * Writes one container, holding a field for each of {@code methods}, into {@code packageName}.
   */
  private void writeIsoClass(
      final TypeElement classElement,
      final String packageName,
      final List<ExecutableElement> methods) {
    final String className = classElement.getSimpleName().toString();
    final TypeSpec.Builder isoContainer =
        TypeSpec.classBuilder(className + "Isos")
            .addAnnotation(ClassName.get("org.higherkindedj.optics.annotations", "Generated"))
            .addModifiers(PUBLIC, FINAL)
            .addMethod(MethodSpec.constructorBuilder().addModifiers(Modifier.PRIVATE).build());
    for (final ExecutableElement method : methods) {
      isoContainer
          .addOriginatingElement(method)
          .addField(isoField(classElement, method, packageName));
    }

    GeneratedNames.write(
        processingEnv,
        methods.getFirst(),
        TAG,
        JavaFile.builder(packageName, isoContainer.build()).build(),
        "rename '"
            + className
            + "', whose iso class takes its name, or set @GenerateIsos(targetPackage) to write the"
            + " class into another package",
        "An iso class takes the simple name of the class declaring its methods, so two such"
            + " classes nested in two classes of one package, or sent to one package by"
            + " targetPackage, collide, and another processor may write a class of that name"
            + " too.");
  }
}
