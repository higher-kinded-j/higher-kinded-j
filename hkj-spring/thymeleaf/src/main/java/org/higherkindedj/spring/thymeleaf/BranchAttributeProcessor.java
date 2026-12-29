// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.thymeleaf;

import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.higherkindedj.hkt.maybe.Maybe;
import org.jspecify.annotations.Nullable;
import org.thymeleaf.context.ITemplateContext;
import org.thymeleaf.engine.AttributeName;
import org.thymeleaf.exceptions.TemplateProcessingException;
import org.thymeleaf.model.IProcessableElementTag;
import org.thymeleaf.processor.element.AbstractAttributeTagProcessor;
import org.thymeleaf.processor.element.IElementTagStructureHandler;
import org.thymeleaf.standard.expression.StandardExpressions;
import org.thymeleaf.templatemode.TemplateMode;

/**
 * Renders an element for one {@link Branch} of a value and removes it otherwise, as {@code
 * hkj:just="prev : ${page.previous}"} does. The name before the colon, if there is one, is bound to
 * what the branch holds, for the element and everything in it.
 */
final class BranchAttributeProcessor extends AbstractAttributeTagProcessor {

  /**
   * The name and the colon that open a binding. No expression opens with a name and a colon, so one
   * with a colon of its own, such as a conditional, is never taken for a binding.
   */
  private static final Pattern BINDING =
      Pattern.compile("\\s*(\\p{javaJavaIdentifierStart}\\p{javaJavaIdentifierPart}*)\\s*:");

  private final Branch branch;

  /**
   * Creates the processor of one branch's attribute.
   *
   * @param mode the template mode to process the attribute in
   * @param dialectPrefix the prefix the attribute is written with, or null for none
   * @param branch the branch to render the element for
   */
  BranchAttributeProcessor(TemplateMode mode, @Nullable String dialectPrefix, Branch branch) {
    super(mode, dialectPrefix, null, false, branch.attribute(), true, branch.precedence(), true);
    this.branch = branch;
  }

  @Override
  protected void doProcess(
      ITemplateContext context,
      IProcessableElementTag tag,
      AttributeName attributeName,
      @Nullable String attributeValue,
      IElementTagStructureHandler structureHandler) {
    String value = attributeValue == null ? "" : attributeValue;
    String written =
        tag.getAttribute(attributeName).getAttributeCompleteName() + "=\"" + value + "\"";
    Matcher binding = BINDING.matcher(value);

    if (binding.lookingAt()) {
      String name = binding.group(1);
      if (!branch.holdsAValue()) {
        throw new TemplateProcessingException(
            written + " has no value to bind to '" + name + "': write the expression alone");
      }
      Maybe<?> held = read(context, written, value.substring(binding.end()));
      if (held.isJust()) {
        structureHandler.setLocalVariable(name, held.get());
      } else {
        structureHandler.removeElement();
      }
    } else if (read(context, written, value).isNothing()) {
      structureHandler.removeElement();
    }
  }

  private Maybe<?> read(ITemplateContext context, String written, String expression) {
    return branch.read(
        written,
        StandardExpressions.getExpressionParser(context.getConfiguration())
            .parseExpression(context, expression)
            .execute(context));
  }
}
