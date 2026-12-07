// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.optics.processing;

import static org.assertj.core.api.Assertions.assertThat;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import javax.lang.model.util.Elements;
import javax.lang.model.util.Types;
import org.higherkindedj.optics.annotations.KindSemantics;
import org.higherkindedj.optics.processing.WideningAnalysis.Step;
import org.higherkindedj.optics.processing.WideningAnalysis.StepKind;
import org.higherkindedj.optics.processing.kind.KindFieldInfo;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Direct unit tests for {@link WideningAnalysis#expression}.
 *
 * <p>The analysis reads a Kind from the component's own declaration, so a {@code KIND_*} layer only
 * ever arrives outermost and never after another layer. The fold that renders a chain does not know
 * that, and the mixed chains below pin what it would emit if it ever did. Rendering needs no
 * processing environment, so they are fabricated rather than compiled.
 */
@DisplayName("Widening expression")
class WideningExpressionTest {

  /**
   * The class the stock {@code Each} factories are read from, which a step collects as an import.
   */
  private static final ClassName EACH_INSTANCES =
      ClassName.get("org.higherkindedj.optics.each", "EachInstances");

  /**
   * The class the stock {@code Affine} factories are read from, which a step collects as an import.
   */
  private static final ClassName AFFINES =
      ClassName.get("org.higherkindedj.optics.util", "Affines");

  private static Step step(StepKind kind) {
    return new Step(kind, null, null, null, null);
  }

  private static Step kindStep(StepKind kind, KindSemantics semantics) {
    KindFieldInfo kindInfo =
        KindFieldInfo.of("W", ClassName.get(String.class), "T.INSTANCE", semantics);
    return new Step(kind, kindInfo, null, null, null);
  }

  /**
   * Element utilities no step here reads: a step names a type only where it holds one, and none of
   * these does.
   */
  private static final Elements UNREAD = unread(Elements.class);

  /** Type utilities no step here reads, for the same reason. */
  private static final Types UNREAD_TYPES = unread(Types.class);

  private static <T> T unread(Class<T> utilities) {
    return utilities.cast(
        Proxy.newProxyInstance(
            utilities.getClassLoader(),
            new Class<?>[] {utilities},
            (proxy, method, args) -> {
              throw new AssertionError("no step here names a type: " + method.getName());
            }));
  }

  private static String build(Step... steps) {
    return WideningAnalysis.expression(
        UNREAD_TYPES, UNREAD, List.of(steps), new ArrayList<>(), "com.example");
  }

  @Test
  @DisplayName("should render .nullable() for a NULLABLE step, before the container's own step")
  void shouldAppendNullableForNullableStep() {
    String expression = build(step(StepKind.NULLABLE), step(StepKind.OPTIONAL));

    assertThat(expression).isEqualTo(".nullable().some($T.optionalSome())");
  }

  @Test
  @DisplayName("should append each(fromTraverse()).headOption() for a KIND_ZERO_OR_ONE step")
  void shouldAppendHeadOptionForKindZeroOrOne() {
    String expression =
        build(
            step(StepKind.OPTIONAL),
            kindStep(StepKind.KIND_ZERO_OR_ONE, KindSemantics.ZERO_OR_ONE));

    assertThat(expression)
        .isEqualTo(".some($T.optionalSome()).each($T.<$L, $L>fromTraverse($L)).headOption()");
  }

  @Test
  @DisplayName("should append each(fromTraverse()).headOption() for a KIND_EXACTLY_ONE step")
  void shouldAppendHeadOptionForKindExactlyOne() {
    String expression =
        build(
            step(StepKind.OPTIONAL),
            kindStep(StepKind.KIND_EXACTLY_ONE, KindSemantics.EXACTLY_ONE));

    assertThat(expression)
        .isEqualTo(".some($T.optionalSome()).each($T.<$L, $L>fromTraverse($L)).headOption()");
  }

  @Test
  @DisplayName("should append each(fromTraverse()) for a KIND_ZERO_OR_MORE step")
  void shouldAppendTraverseOverForKindZeroOrMore() {
    String expression =
        build(
            step(StepKind.LIST), kindStep(StepKind.KIND_ZERO_OR_MORE, KindSemantics.ZERO_OR_MORE));

    assertThat(expression).isEqualTo(".each($T.listEach()).each($T.<$L, $L>fromTraverse($L))");
  }

  @Test
  @DisplayName(
      "a Kind step passes its witness, element and traverse expression as arguments, so a '$' in"
          + " a name is written as it is")
  void kindStepPassesItsNamesAsArguments() {
    KindFieldInfo kindInfo =
        KindFieldInfo.of(
            "Coin$Witness",
            ClassName.get("com.example", "Mon$ey"),
            "Coin$Traverse.INSTANCE",
            KindSemantics.ZERO_OR_MORE);
    List<Object> args = new ArrayList<>();
    String expression =
        WideningAnalysis.expression(
            UNREAD_TYPES,
            UNREAD,
            List.of(new Step(StepKind.KIND_ZERO_OR_MORE, kindInfo, null, null, null)),
            args,
            "com.example");

    assertThat(CodeBlock.of(expression, args.toArray()).toString())
        .endsWith(
            "EachInstances.<Coin$Witness, com.example.Mon$ey>fromTraverse(Coin$Traverse.INSTANCE))");
  }

  @Test
  @DisplayName("should append the Affine that reads a Maybe for a MAYBE step")
  void shouldAppendJustForMaybeStep() {
    List<Object> args = new ArrayList<>();

    String expression =
        WideningAnalysis.expression(
            UNREAD_TYPES, UNREAD, List.of(step(StepKind.MAYBE)), args, "com.example");

    assertThat(expression).isEqualTo(".some($T.just())");
    assertThat(args).containsExactly(AFFINES);
  }

  @Test
  @DisplayName("should append the Each that rebuilds a set for a SET step")
  void shouldAppendSetEachForSetStep() {
    List<Object> args = new ArrayList<>();

    String expression =
        WideningAnalysis.expression(
            UNREAD_TYPES, UNREAD, List.of(step(StepKind.SET)), args, "com.example");

    assertThat(expression).isEqualTo(".each($T.setEach())");
    assertThat(args).containsExactly(EACH_INSTANCES);
  }

  @Test
  @DisplayName("should append the Each that rebuilds a collection for a COLLECTION step")
  void shouldAppendCollectionEachForCollectionStep() {
    List<Object> args = new ArrayList<>();

    String expression =
        WideningAnalysis.expression(
            UNREAD_TYPES, UNREAD, List.of(step(StepKind.COLLECTION)), args, "com.example");

    assertThat(expression).isEqualTo(".each($T.collectionEach())");
    assertThat(args).containsExactly(EACH_INSTANCES);
  }

  @Test
  @DisplayName("should render nothing for a component nothing widens")
  void shouldRenderNothingWhenNothingWidens() {
    assertThat(build()).isEmpty();
  }
}
