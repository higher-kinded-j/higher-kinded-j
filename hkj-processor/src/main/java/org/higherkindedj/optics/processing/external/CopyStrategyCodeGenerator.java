// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.optics.processing.external;

import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.TypeName;
import javax.lang.model.type.TypeMirror;
import org.higherkindedj.optics.processing.external.SpecAnalysis.CopyStrategyInfo;
import org.higherkindedj.optics.processing.external.SpecAnalysis.CopyStrategyKind;
import org.higherkindedj.optics.processing.util.ProcessorUtils;

/**
 * Generates code for lens setter lambdas based on copy strategy annotations.
 *
 * <p>This generator creates the setter function {@code (S, A) -> S} for lenses based on the
 * specified copy strategy:
 *
 * <ul>
 *   <li>{@code @ViaBuilder} - uses builder pattern: {@code s.toBuilder().field(a).build()}
 *   <li>{@code @Wither} - uses wither method: {@code s.withField(a)}
 *   <li>{@code @ViaConstructor} - uses constructor: {@code new S(s.f1(), a, s.f3())}
 *   <li>{@code @ViaCopyAndSet} - uses copy and set: {@code S copy = new S(s); copy.setField(a);
 *       return copy;}, or {@code new S(s).withField(a)} where the setter is a wither
 * </ul>
 */
public class CopyStrategyCodeGenerator {

  /** Creates a new CopyStrategyCodeGenerator. */
  public CopyStrategyCodeGenerator() {}

  /**
   * Generates the setter lambda code block for a lens.
   *
   * @param strategy the copy strategy kind
   * @param info the parsed annotation values
   * @param fieldName the field name (derived from optic method name)
   * @param sourceType the source type S
   * @param focusType the focus type A
   * @return the generated code block for the setter lambda
   */
  public CodeBlock generateSetterLambda(
      CopyStrategyKind strategy,
      CopyStrategyInfo info,
      String fieldName,
      TypeMirror sourceType,
      TypeMirror focusType) {

    return switch (strategy) {
      case VIA_BUILDER -> generateBuilderSetter(info, fieldName, sourceType);
      case WITHER -> generateWitherSetter(info, sourceType);
      case VIA_CONSTRUCTOR -> generateConstructorSetter(info, fieldName, sourceType);
      case VIA_COPY_AND_SET -> generateCopyAndSetSetter(info, sourceType);
      case NONE -> throw new IllegalArgumentException("No copy strategy specified for lens");
    };
  }

  /**
   * Generates a builder-pattern setter lambda.
   *
   * <p>Generated code: {@code (source, newValue) -> source.toBuilder().field(newValue).build()},
   * with the builder's clear method called before the setter where the strategy names one: {@code
   * source.toBuilder().clearTags().tags(newValue).build()}.
   *
   * @param info the @ViaBuilder annotation values
   * @param fieldName the field name
   * @param sourceType the source type
   * @return the code block
   */
  private CodeBlock generateBuilderSetter(
      CopyStrategyInfo info, String fieldName, TypeMirror sourceType) {

    String toBuilder = info.toBuilder().isEmpty() ? "toBuilder" : info.toBuilder();
    String setter = info.setter().isEmpty() ? fieldName : info.setter();
    String build = info.build().isEmpty() ? "build" : info.build();
    String clear = info.clear().isEmpty() ? "" : "." + info.clear() + "()";

    return CodeBlock.of(
        "(source, newValue) -> source.$L()$L.$L($L).$L()",
        toBuilder,
        clear,
        setter,
        focusArgument(info.unboxedFocusType()),
        build);
  }

  /**
   * Generates a wither-pattern setter lambda.
   *
   * <p>Generated code: {@code (source, newValue) -> source.withField(newValue)}
   *
   * @param info the @Wither annotation values
   * @param sourceType the source type
   * @return the code block
   */
  private CodeBlock generateWitherSetter(CopyStrategyInfo info, TypeMirror sourceType) {
    String witherMethod = info.witherMethod();
    return CodeBlock.of(
        "(source, newValue) -> source.$L($L)",
        witherMethod,
        focusArgument(info.unboxedFocusType()));
  }

  /**
   * Generates a constructor-pattern setter lambda.
   *
   * <p>Generated code: {@code (source, newValue) -> new Type(source.f1(), newValue, source.f3())}
   *
   * <p>An annotation that writes no order has it read from the constructor's parameter names, and
   * is refused where they give none, so the order is empty here only for a source type the
   * generated class cannot name, which is refused before anything is generated.
   *
   * @param info the @ViaConstructor annotation values
   * @param fieldName the field name being set
   * @param sourceType the source type
   * @return the code block
   */
  private CodeBlock generateConstructorSetter(
      CopyStrategyInfo info, String fieldName, TypeMirror sourceType) {

    TypeName sourceTypeName = TypeName.get(sourceType);
    String[] parameterOrder = info.parameterOrder();

    // Build constructor call with proper argument substitution
    CodeBlock.Builder constructorArgs = CodeBlock.builder();
    for (int i = 0; i < parameterOrder.length; i++) {
      if (i > 0) {
        constructorArgs.add(", ");
      }
      String param = parameterOrder[i];
      if (info.wholeArrayType() != null && i == parameterOrder.length - 1) {
        constructorArgs.add("($T) ", TypeName.get(info.wholeArrayType()));
      }
      if (param.equals(fieldName)) {
        constructorArgs.add(focusArgument(info.unboxedFocusType()));
      } else {
        // Every other name is an accessor, which the analyser has held the source type to.
        constructorArgs.add("source.$L()", param);
      }
    }

    return CodeBlock.of(
        "(source, newValue) -> new $T($L)", sourceTypeName, constructorArgs.build());
  }

  /**
   * The focus as the call passes it: {@code newValue}, or {@code (long) newValue} where the
   * analyser resolved the primitive type the constructor or method takes it as, so that an overload
   * taking the boxed value does not bind first. A null type passes it unchanged.
   *
   * @param unboxed the primitive type to unbox the focus to, or null
   * @return the argument
   */
  private static CodeBlock focusArgument(TypeMirror unboxed) {
    return unboxed == null
        ? CodeBlock.of("newValue")
        : CodeBlock.of("($T) newValue", TypeName.get(unboxed));
  }

  /**
   * Generates a copy-and-set setter lambda.
   *
   * <p>Generated code:
   *
   * <pre>{@code
   * (source, newValue) -> {
   *   Type copy = new Type(source);
   *   copy.setField(newValue);
   *   return copy;
   * }
   * }</pre>
   *
   * <p>Where the setter is spelt as a wither and the analyser found that it returns a {@code Type}
   * whichever method the call binds, the lens hands back what it returns: a wither's new value, or
   * the copy a fluent wither set.
   *
   * <pre>{@code
   * (source, newValue) -> new Type(source).withField(newValue)
   * }</pre>
   *
   * <p>{@code @ViaCopyAndSet(copyConstructor = ...)} names the copy constructor's parameter type,
   * which the analyser has resolved to a supertype of {@code S}. It is emitted as a cast on the
   * argument, {@code new Type((Base) source)}, so that an overloaded constructor resolves to the
   * intended one. The analyser leaves it null when there is no cast to make, so the rule here is
   * just that: a null parameter type passes the source unchanged.
   *
   * @param info the @ViaCopyAndSet annotation values
   * @param sourceType the source type
   * @return the code block
   */
  private CodeBlock generateCopyAndSetSetter(CopyStrategyInfo info, TypeMirror sourceType) {
    TypeName sourceTypeName = TypeName.get(sourceType);
    String setter = info.setter();

    TypeMirror parameterType = info.copyConstructorParameterType();
    CodeBlock argument =
        parameterType == null
            ? CodeBlock.of("source")
            : CodeBlock.of("($T) source", TypeName.get(parameterType));

    if (info.keepsSetterResult()) {
      return CodeBlock.of(
          "(source, newValue) -> new $T($L).$L($L)",
          sourceTypeName,
          argument,
          setter,
          focusArgument(info.unboxedFocusType()));
    }
    return CodeBlock.of(
        "(source, newValue) -> {\n"
            + "  $T copy = new $T($L);\n"
            + "  copy.$L($L);\n"
            + "  return copy;\n"
            + "}",
        sourceTypeName,
        sourceTypeName,
        argument,
        setter,
        focusArgument(info.unboxedFocusType()));
  }

  /**
   * Generates the getter lambda code block for a lens.
   *
   * @param fieldName the field name (used to derive getter method)
   * @param sourceType the source type S
   * @return the generated code block for the getter lambda
   */
  public CodeBlock generateGetterLambda(String fieldName, TypeMirror sourceType) {
    // Default to record-style accessor (fieldName)
    return CodeBlock.of("source -> source.$L()", fieldName);
  }

  /**
   * Generates the getter lambda code block for a lens with copy strategy info.
   *
   * <p>If the copy strategy specifies an explicit getter, use it. Otherwise, fall back to using the
   * field name (record-style accessor).
   *
   * @param fieldName the field name (used to derive getter method if not specified)
   * @param info the copy strategy info (may contain explicit getter)
   * @param sourceType the source type S
   * @return the generated code block for the getter lambda
   */
  public CodeBlock generateGetterLambda(
      String fieldName, CopyStrategyInfo info, TypeMirror sourceType) {
    String getter = info.getter().isEmpty() ? fieldName : info.getter();
    return CodeBlock.of("source -> source.$L()", getter);
  }

  /**
   * Determines the getter method name for a field.
   *
   * @param fieldName the field name
   * @return the most likely getter method name
   */
  public String getterMethodName(String fieldName) {
    // Default to record-style accessor
    return fieldName;
  }

  /**
   * Determines the JavaBean-style getter method name for a field.
   *
   * @param fieldName the field name
   * @return the JavaBean getter method name
   */
  public String javaBeanGetterMethodName(String fieldName) {
    return "get" + ProcessorUtils.capitalise(fieldName);
  }
}
