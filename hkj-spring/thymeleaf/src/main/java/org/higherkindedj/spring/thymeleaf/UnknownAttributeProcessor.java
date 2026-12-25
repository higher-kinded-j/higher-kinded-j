// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.thymeleaf;

import java.util.Arrays;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.thymeleaf.context.ITemplateContext;
import org.thymeleaf.engine.AttributeName;
import org.thymeleaf.exceptions.TemplateProcessingException;
import org.thymeleaf.model.IAttribute;
import org.thymeleaf.model.IProcessableElementTag;
import org.thymeleaf.processor.AbstractProcessor;
import org.thymeleaf.processor.element.IElementTagProcessor;
import org.thymeleaf.processor.element.IElementTagStructureHandler;
import org.thymeleaf.processor.element.MatchingAttributeName;
import org.thymeleaf.processor.element.MatchingElementName;
import org.thymeleaf.templatemode.TemplateMode;

/**
 * Refuses an attribute that has the dialect's prefix and that nothing processes, such as a misspelt
 * {@code hkj:rigth}. Thymeleaf passes over an attribute it does not know, so the element would
 * render for every value.
 *
 * <p>An attribute that another dialect's processor matches by its name, or by its prefix, is known,
 * and left alone on every element. A processor that matches every attribute makes none known, or
 * one such processor, for any prefix, would let every misspelling through.
 */
final class UnknownAttributeProcessor extends AbstractProcessor implements IElementTagProcessor {

  /**
   * Before Thymeleaf's own processors and this dialect's, so none fails first on the name the
   * attribute would have bound.
   */
  private static final int PRECEDENCE = 0;

  private final MatchingAttributeName prefixed;

  /**
   * Creates the processor.
   *
   * @param mode the template mode to check attributes in
   * @param dialectPrefix the prefix the dialect's attributes are written with
   */
  UnknownAttributeProcessor(TemplateMode mode, String dialectPrefix) {
    super(mode, PRECEDENCE);
    this.prefixed = MatchingAttributeName.forAllAttributesWithPrefix(mode, dialectPrefix);
  }

  @Override
  public @Nullable MatchingElementName getMatchingElementName() {
    return null;
  }

  @Override
  public MatchingAttributeName getMatchingAttributeName() {
    return prefixed;
  }

  @Override
  public void process(
      ITemplateContext context,
      IProcessableElementTag tag,
      IElementTagStructureHandler structureHandler) {
    for (IAttribute attribute : tag.getAllAttributes()) {
      AttributeName name = attribute.getAttributeDefinition().getAttributeName();
      if (prefixed.matches(name) && isUnclaimed(attribute)) {
        throw new TemplateProcessingException(
            attribute.getAttributeCompleteName()
                + " is not one of "
                + Arrays.stream(Branch.values())
                    .map(branch -> name.getPrefix() + ":" + branch.attribute())
                    .collect(Collectors.joining(", ")),
            tag.getTemplateName(),
            attribute.getLine(),
            attribute.getCol());
      }
    }
  }

  /**
   * Whether this check is the only processor that matches the attribute by its name or its prefix.
   * Thymeleaf lists a processor that matches every attribute with the element, not here.
   */
  private static boolean isUnclaimed(IAttribute attribute) {
    return attribute.getAttributeDefinition().getAssociatedProcessors().size() == 1;
  }
}
