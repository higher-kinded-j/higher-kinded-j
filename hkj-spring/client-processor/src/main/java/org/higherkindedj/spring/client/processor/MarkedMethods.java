// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.client.processor;

import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Stream;
import javax.annotation.processing.ProcessingEnvironment;
import javax.annotation.processing.RoundEnvironment;
import javax.lang.model.element.TypeElement;
import javax.lang.model.util.ElementFilter;
import javax.lang.model.util.Elements;
import javax.lang.model.util.Types;
import javax.tools.Diagnostic;
import org.higherkindedj.spring.client.OnUndecodable;

/**
 * The check of each {@code @OnUndecodable} method where it is declared, which reports one that no
 * generated client could call, as {@link Fallback#problemOf} finds it.
 *
 * <p>{@link HkjHttpClientProcessor} runs it, and names the annotation so that javac hands it each
 * marked method, whether the compilation holds a client or only the error type.
 *
 * <p>A method whose signature names a type javac has not resolved is not judged yet, since another
 * processor may write that type. Its type is looked at again in each later round, the last one
 * included, by which time the signature says what it means.
 */
final class MarkedMethods {

  /** The types whose marked methods name a type not yet resolved, by name. */
  private final Set<String> awaited = new LinkedHashSet<>();

  /** The types whose marked methods this has reported, by name. */
  private final Set<String> reported = new HashSet<>();

  /** Checks the types this round brings, and those that waited for it. */
  void check(RoundEnvironment roundEnv, ProcessingEnvironment env) {
    Elements elements = env.getElementUtils();
    Types types = env.getTypeUtils();
    List<TypeElement> met =
        Stream.concat(
                awaited.stream().map(elements::getTypeElement).filter(Objects::nonNull),
                ElementFilter.methodsIn(roundEnv.getElementsAnnotatedWith(OnUndecodable.class))
                    .stream()
                    .map(method -> (TypeElement) method.getEnclosingElement()))
            .distinct()
            .toList();
    awaited.clear();
    for (TypeElement type : met) {
      String name = type.getQualifiedName().toString();
      // The method must give the type that declares it, read without its type arguments, since no
      // client is in hand to say them
      Fallback.problemOf(type, types.erasure(type.asType()), types)
          .ifPresentOrElse(
              problem -> {
                if (reported.add(name)) {
                  env.getMessager()
                      .printMessage(Diagnostic.Kind.ERROR, problem.message(), problem.at());
                }
              },
              () -> {
                if (Fallback.awaits(type)) {
                  awaited.add(name);
                }
              });
    }
  }

  /** Whether this has reported a type's marked methods where they are declared. */
  boolean reported(TypeElement type) {
    return reported.contains(type.getQualifiedName().toString());
  }
}
