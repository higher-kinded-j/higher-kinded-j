// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.optics.processing;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Proxy;
import java.util.Locale;
import java.util.Map;
import javax.annotation.processing.Filer;
import javax.annotation.processing.Messager;
import javax.annotation.processing.ProcessingEnvironment;
import javax.lang.model.SourceVersion;
import javax.lang.model.util.Elements;
import javax.lang.model.util.Types;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName(
    "CompanionAwareEnvironment - the compiler's environment, with its type utilities replaced")
class CompanionAwareEnvironmentTest {

  private final Messager messager = proxy(Messager.class, Map.of());
  private final Filer filer = proxy(Filer.class, Map.of());
  private final Elements elements = proxy(Elements.class, Map.of());

  private final ProcessingEnvironment compiler =
      proxy(
          ProcessingEnvironment.class,
          Map.of(
              "getOptions",
              Map.of("hkj.mapping.index", "false"),
              "getMessager",
              messager,
              "getFiler",
              filer,
              "getElementUtils",
              elements,
              "getSourceVersion",
              SourceVersion.RELEASE_25,
              "getLocale",
              Locale.UK,
              "isPreviewEnabled",
              true));

  /** An implementation of an interface that gives these answers, by method name, and no other. */
  private static <T> T proxy(Class<T> type, Map<String, Object> answers) {
    return type.cast(
        Proxy.newProxyInstance(
            type.getClassLoader(),
            new Class<?>[] {type},
            (target, method, arguments) -> {
              if (!answers.containsKey(method.getName())) {
                throw new AssertionError(method.getName());
              }
              return answers.get(method.getName());
            }));
  }

  @Test
  @DisplayName("gives its own type utilities, and the compiler's answer to everything else")
  void replacesTheTypeUtilities() {
    CompanionAwareTypes types = new CompanionAwareTypes(proxy(Types.class, Map.of()), _ -> false);

    CompanionAwareEnvironment environment = new CompanionAwareEnvironment(compiler, types);

    assertThat(environment.getTypeUtils()).isSameAs(types);
    assertThat(environment.getOptions()).containsEntry("hkj.mapping.index", "false");
    assertThat(environment.getMessager()).isSameAs(messager);
    assertThat(environment.getFiler()).isSameAs(filer);
    assertThat(environment.getElementUtils()).isSameAs(elements);
    assertThat(environment.getSourceVersion()).isEqualTo(SourceVersion.RELEASE_25);
    assertThat(environment.getLocale()).isEqualTo(Locale.UK);
    assertThat(environment.isPreviewEnabled()).isTrue();
  }
}
