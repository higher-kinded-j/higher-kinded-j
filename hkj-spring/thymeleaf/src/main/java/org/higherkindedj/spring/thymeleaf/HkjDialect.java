// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.thymeleaf;

import java.util.Arrays;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.thymeleaf.context.IExpressionContext;
import org.thymeleaf.dialect.AbstractProcessorDialect;
import org.thymeleaf.dialect.IExpressionObjectDialect;
import org.thymeleaf.expression.IExpressionObjectFactory;
import org.thymeleaf.processor.IProcessor;
import org.thymeleaf.standard.StandardDialect;
import org.thymeleaf.standard.processor.StandardXmlNsTagProcessor;
import org.thymeleaf.templatemode.TemplateMode;

/**
 * The Thymeleaf dialect for Higher-Kinded-J types: it gives every template the attributes that
 * render an element for one branch of a value, and the expression objects that read one.
 *
 * <p>Each attribute takes the value to read, after a name to bind what the branch holds to:
 *
 * <ul>
 *   <li>{@code hkj:just="prev : ${page.previous}"} renders for a {@link
 *       org.higherkindedj.hkt.maybe.Maybe} that holds a value.
 *   <li>{@code hkj:nothing="${page.previous}"} renders for one that holds none, so it takes no
 *       name.
 *   <li>{@code hkj:right="user : ${result}"} renders for the {@code Right} of an {@link
 *       org.higherkindedj.hkt.either.Either}.
 *   <li>{@code hkj:left="error : ${result}"} renders for its {@code Left}.
 * </ul>
 *
 * <p>The name is bound for everything in the element, and for its other attributes but {@code
 * th:insert}, {@code th:replace} and {@code th:each}, which Thymeleaf runs first. Leave it out,
 * with its colon, to render the element without binding anything. An attribute with the prefix that
 * no dialect processes, such as a misspelt one, fails the template.
 *
 * <p>The expression objects are:
 *
 * <ul>
 *   <li>{@code #maybe}, a {@link MaybeExpressions}, reads a {@link
 *       org.higherkindedj.hkt.maybe.Maybe}.
 *   <li>{@code #try}, a {@link TryExpressions}, reads a {@link org.higherkindedj.hkt.trymonad.Try}.
 *   <li>{@code #validated}, a {@link ValidatedExpressions}, reads a {@link
 *       org.higherkindedj.hkt.validated.Validated}.
 * </ul>
 *
 * <p>In a Spring Boot application, {@link
 * org.higherkindedj.spring.thymeleaf.autoconfigure.HkjThymeleafAutoConfiguration} registers it, and
 * Spring Boot adds it to the template engine with every other dialect bean. An application that
 * builds its own template engine adds it by hand:
 *
 * <pre>{@code
 * SpringTemplateEngine engine = new SpringTemplateEngine();
 * engine.addDialect(new HkjDialect());
 * }</pre>
 */
public final class HkjDialect extends AbstractProcessorDialect implements IExpressionObjectDialect {

  /** The dialect's name, as Thymeleaf lists it among a template engine's dialects. */
  public static final String NAME = "Higher-Kinded-J";

  /** The prefix a template writes the dialect's attributes with, as in {@code hkj:just}. */
  public static final String PREFIX = "hkj";

  /** Each expression object, by the name a template writes after {@code #}. */
  private static final Map<String, Object> EXPRESSION_OBJECTS =
      Map.of(
          "maybe", new MaybeExpressions(),
          "try", new TryExpressions(),
          "validated", new ValidatedExpressions());

  /** Creates the dialect. */
  public HkjDialect() {
    // Thymeleaf compares the dialects' precedence before their processors', so only the Standard
    // Dialect's own lets hkj:just run between th:each and th:if.
    super(NAME, PREFIX, StandardDialect.PROCESSOR_PRECEDENCE);
  }

  /**
   * The processors of the dialect's attributes, for every template mode {@code th:if} works in.
   *
   * @param dialectPrefix the prefix the template engine gives the dialect, or null for none
   * @return the processors, new for each call, since each matches the prefix it is given
   */
  @Override
  public Set<IProcessor> getProcessors(@Nullable String dialectPrefix) {
    return Arrays.stream(TemplateMode.values())
        .filter(mode -> mode != TemplateMode.RAW)
        .flatMap(
            mode -> Stream.concat(branches(mode, dialectPrefix), prefixGuards(mode, dialectPrefix)))
        .collect(Collectors.toUnmodifiableSet());
  }

  private static Stream<IProcessor> branches(TemplateMode mode, @Nullable String dialectPrefix) {
    return Arrays.stream(Branch.values())
        .map(branch -> new BranchAttributeProcessor(mode, dialectPrefix, branch));
  }

  /** The processors that act on the prefix itself, so there are none without one. */
  private static Stream<IProcessor> prefixGuards(
      TemplateMode mode, @Nullable String dialectPrefix) {
    if (dialectPrefix == null || dialectPrefix.isBlank()) {
      return Stream.empty();
    }
    IProcessor unknown = new UnknownAttributeProcessor(mode, dialectPrefix);
    return mode.isMarkup()
        ? Stream.of(unknown, new StandardXmlNsTagProcessor(mode, dialectPrefix))
        : Stream.of(unknown);
  }

  @Override
  public IExpressionObjectFactory getExpressionObjectFactory() {
    return ExpressionObjects.INSTANCE;
  }

  /** Hands Thymeleaf the expression objects, which hold no state, so every template shares them. */
  private enum ExpressionObjects implements IExpressionObjectFactory {
    INSTANCE;

    @Override
    public Set<String> getAllExpressionObjectNames() {
      return EXPRESSION_OBJECTS.keySet();
    }

    @Override
    public @Nullable Object buildObject(IExpressionContext context, String expressionObjectName) {
      return EXPRESSION_OBJECTS.get(expressionObjectName);
    }

    @Override
    public boolean isCacheable(String expressionObjectName) {
      return true;
    }
  }
}
