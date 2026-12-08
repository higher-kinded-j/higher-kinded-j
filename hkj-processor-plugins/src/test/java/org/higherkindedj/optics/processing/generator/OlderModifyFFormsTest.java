// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.optics.processing.generator;

import static com.google.testing.compile.CompilationSubject.assertThat;
import static com.google.testing.compile.Compiler.javac;
import static org.assertj.core.api.Assertions.assertThat;

import com.google.testing.compile.JavaFileObjects;
import com.palantir.javapoet.ClassName;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.ServiceLoader;
import java.util.Set;
import javax.annotation.processing.AbstractProcessor;
import javax.annotation.processing.RoundEnvironment;
import javax.lang.model.SourceVersion;
import javax.lang.model.element.RecordComponentElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.util.ElementFilter;
import javax.tools.JavaFileObject;
import org.higherkindedj.optics.processing.generator.apache.ApacheBaseSingleIterableTraversableGenerator;
import org.higherkindedj.optics.processing.generator.basejdk.ArrayGenerator;
import org.higherkindedj.optics.processing.generator.basejdk.CollectionGenerator;
import org.higherkindedj.optics.processing.generator.basejdk.ListGenerator;
import org.higherkindedj.optics.processing.generator.basejdk.MapValueGenerator;
import org.higherkindedj.optics.processing.generator.basejdk.OptionalGenerator;
import org.higherkindedj.optics.processing.generator.basejdk.SetGenerator;
import org.higherkindedj.optics.processing.generator.eclipse.EclipseBaseSingleIterableTraversableGenerator;
import org.higherkindedj.optics.processing.generator.guava.GuavaBaseSingleIterableTraversableGenerator;
import org.higherkindedj.optics.processing.generator.hkj.EitherGenerator;
import org.higherkindedj.optics.processing.generator.hkj.MaybeGenerator;
import org.higherkindedj.optics.processing.generator.hkj.TryGenerator;
import org.higherkindedj.optics.processing.generator.hkj.ValidatedGenerator;
import org.higherkindedj.optics.processing.generator.pcollections.PCollectionsBaseMapValueTraversableGenerator;
import org.higherkindedj.optics.processing.generator.pcollections.PCollectionsBaseSingleIterableTraversableGenerator;
import org.higherkindedj.optics.processing.generator.vavr.VavrBaseSingleIterableTraversableGenerator;
import org.higherkindedj.optics.processing.spi.GenerationContext;
import org.higherkindedj.optics.processing.spi.TraversableGenerator;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Every built-in generator writes its body in the {@link GenerationContext} form, the one hkj's
 * processors call, and keeps its older forms, deprecated, for a caller of its own. Each older form
 * must write the body the context form writes, for a file in the record's own package.
 */
@DisplayName("A built-in's older forms of generateModifyF write the body its context form writes")
class OlderModifyFFormsTest {

  /** A record with a component of a type each built-in generator, or each shared base, claims. */
  private static final JavaFileObject HOLDER =
      JavaFileObjects.forSourceString(
          "com.example.Holder",
          """
          package com.example;

          import com.google.common.collect.ImmutableList;
          import java.util.Collection;
          import java.util.List;
          import java.util.Map;
          import java.util.Optional;
          import java.util.Set;
          import org.apache.commons.collections4.bag.HashBag;
          import org.eclipse.collections.api.list.MutableList;
          import org.higherkindedj.hkt.either.Either;
          import org.higherkindedj.hkt.maybe.Maybe;
          import org.higherkindedj.hkt.trymonad.Try;
          import org.higherkindedj.hkt.validated.Validated;
          import org.pcollections.PMap;
          import org.pcollections.PVector;

          public record Holder(
              List<String> list,
              Set<String> set,
              Collection<String> collection,
              Map<String, String> map,
              String[] array,
              Optional<String> optional,
              Maybe<String> maybe,
              Try<String> attempt,
              Either<String, String> either,
              Validated<String, String> checked,
              ImmutableList<String> guava,
              MutableList<String> eclipse,
              io.vavr.collection.List<String> vavr,
              HashBag<String> apache,
              PVector<String> pvector,
              PMap<String, String> pmap) {}
          """);

  @Test
  @DisplayName("for every built-in that claims one of the record's components")
  void everyOlderFormWritesTheContextFormsBody() {
    final List<TraversableGenerator> builtIns =
        ServiceLoader.load(TraversableGenerator.class).stream()
            .map(ServiceLoader.Provider::get)
            .toList();
    final List<String> mismatches = new ArrayList<>();
    final Set<Class<?>> compared = new HashSet<>();

    final class Reader extends AbstractProcessor {
      @Override
      public Set<String> getSupportedAnnotationTypes() {
        return Set.of("*");
      }

      @Override
      public SourceVersion getSupportedSourceVersion() {
        return SourceVersion.latestSupported();
      }

      @Override
      @SuppressWarnings("removal") // exercises the deprecated methods until their removal
      public boolean process(
          final Set<? extends TypeElement> annotations, final RoundEnvironment round) {
        for (TypeElement type : ElementFilter.typesIn(round.getRootElements())) {
          final ClassName holder = ClassName.get(type);
          final List<? extends RecordComponentElement> components = type.getRecordComponents();
          for (RecordComponentElement component : components) {
            for (TraversableGenerator generator : builtIns) {
              if (!generator.supports(component.asType())) {
                continue;
              }
              final String context =
                  generator
                      .generateModifyF(
                          component,
                          holder,
                          components,
                          new GenerationContext(
                              "com.example",
                              processingEnv.getElementUtils(),
                              processingEnv.getTypeUtils()))
                      .toString();
              final String noPackage =
                  generator.generateModifyF(component, holder, components).toString();
              final String inPackage =
                  generator
                      .generateModifyF(component, holder, components, "com.example")
                      .toString();
              if (!noPackage.equals(context) || !inPackage.equals(context)) {
                mismatches.add(generator.getClass().getSimpleName() + " for " + component);
              }
              compared.add(generator.getClass());
            }
          }
        }
        return false;
      }
    }

    assertThat(javac().withProcessors(new Reader()).compile(HOLDER)).succeeded();
    assertThat(mismatches).isEmpty();
    assertThat(compared)
        .contains(
            ListGenerator.class,
            SetGenerator.class,
            CollectionGenerator.class,
            MapValueGenerator.class,
            ArrayGenerator.class,
            OptionalGenerator.class,
            MaybeGenerator.class,
            TryGenerator.class,
            EitherGenerator.class,
            ValidatedGenerator.class);
    for (Class<?> base :
        List.of(
            GuavaBaseSingleIterableTraversableGenerator.class,
            EclipseBaseSingleIterableTraversableGenerator.class,
            VavrBaseSingleIterableTraversableGenerator.class,
            ApacheBaseSingleIterableTraversableGenerator.class,
            PCollectionsBaseSingleIterableTraversableGenerator.class,
            PCollectionsBaseMapValueTraversableGenerator.class)) {
      assertThat(compared).as(base.getSimpleName()).anyMatch(base::isAssignableFrom);
    }
  }
}
