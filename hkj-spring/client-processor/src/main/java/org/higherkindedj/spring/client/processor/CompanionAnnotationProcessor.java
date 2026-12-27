// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.client.processor;

import com.google.auto.service.AutoService;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;
import javax.annotation.processing.AbstractProcessor;
import javax.annotation.processing.Processor;
import javax.annotation.processing.RoundEnvironment;
import javax.annotation.processing.SupportedAnnotationTypes;
import javax.lang.model.SourceVersion;
import javax.lang.model.element.TypeElement;
import javax.lang.model.util.ElementFilter;
import javax.lang.model.util.Types;
import javax.tools.Diagnostic;
import org.higherkindedj.spring.client.OnUndecodable;

/**
 * Claims the hkj annotations {@link HkjHttpClientProcessor} reads or writes without naming them:
 * {@code @OnStatus}, {@code @OnStatuses} and {@code @Idempotent} on a client interface's methods,
 * {@code @OnUndecodable} on an error type's, and the {@code @Generated} marker on every client it
 * generates.
 *
 * <p>javac reports an annotation no processor claims under {@code -Xlint:processing}. Claiming
 * these keeps hkj's names out of that report; the Spring annotations a client carries, such as
 * {@code @HttpExchange} or {@code @Configuration}, are reported as they are for hand-written Spring
 * code. A build that also runs {@code hkj-processor} has {@code @Generated} claimed there as well.
 * This one generates nothing, so it is registered with Gradle as isolating.
 *
 * <p>It also checks each {@code @OnUndecodable} method the compilation declares, where the method
 * is: a module that holds an error type and no client is told of a method no client could call. A
 * client's own processor reports such a method only where this one has not, as for an error type
 * read from a jar.
 */
@AutoService(Processor.class)
@SupportedAnnotationTypes({
  "org.higherkindedj.optics.annotations.Generated",
  "org.higherkindedj.spring.client.Idempotent",
  "org.higherkindedj.spring.client.OnStatus",
  "org.higherkindedj.spring.client.OnStatuses",
  "org.higherkindedj.spring.client.OnUndecodable"
})
public class CompanionAnnotationProcessor extends AbstractProcessor {

  /** Creates a new CompanionAnnotationProcessor. */
  public CompanionAnnotationProcessor() {}

  @Override
  public SourceVersion getSupportedSourceVersion() {
    return SourceVersion.latestSupported();
  }

  /**
   * Claims these annotations in the round, and reports each {@code @OnUndecodable} method that no
   * generated client could call; there is nothing to generate for them.
   */
  @Override
  public boolean process(Set<? extends TypeElement> annotations, RoundEnvironment roundEnv) {
    Types types = processingEnv.getTypeUtils();
    typesMarkingIn(roundEnv)
        .forEach(
            type ->
                problemOf(type, types)
                    .ifPresent(
                        problem ->
                            processingEnv
                                .getMessager()
                                .printMessage(
                                    Diagnostic.Kind.ERROR, problem.message(), problem.at())));
    return true;
  }

  /** The types that mark a method {@code @OnUndecodable} among those the round brings. */
  static Stream<TypeElement> typesMarkingIn(RoundEnvironment roundEnv) {
    return ElementFilter.methodsIn(roundEnv.getElementsAnnotatedWith(OnUndecodable.class)).stream()
        .map(method -> (TypeElement) method.getEnclosingElement())
        .distinct();
  }

  /**
   * The problem this processor reports for a type's marked methods. The method must give the type
   * that declares it, read without its type arguments, since no client is in hand to say them.
   */
  static Optional<Fallback.Problem> problemOf(TypeElement type, Types types) {
    return Fallback.problemOf(type, types.erasure(type.asType()), types);
  }
}
