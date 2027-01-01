// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.thymeleaf;

import org.thymeleaf.context.Context;
import org.thymeleaf.spring6.SpringTemplateEngine;
import org.thymeleaf.templateresolver.StringTemplateResolver;

/**
 * Renders a template written as a string through a Spring template engine, so each expression is
 * evaluated by SpEL as an application's template is.
 */
final class Templates {

  /**
   * Matches an exception's message that names line 1 of a template. Thymeleaf writes it as {@code
   * line 1} or as {@code Line = 1}, by version.
   */
  static final String NAMES_LINE_1 = "(?s).*\\b[Ll]ine(?: =)? 1\\b.*";

  private Templates() {}

  /**
   * A template engine with {@link HkjDialect}, as an application with the module has.
   *
   * @return the engine
   */
  static SpringTemplateEngine withDialect() {
    SpringTemplateEngine engine = withoutDialect();
    engine.addDialect(new HkjDialect());
    return engine;
  }

  /**
   * A template engine with Thymeleaf's own dialects only, as an application without the module has.
   *
   * @return the engine
   */
  static SpringTemplateEngine withoutDialect() {
    SpringTemplateEngine engine = new SpringTemplateEngine();
    engine.setTemplateResolver(new StringTemplateResolver());
    return engine;
  }

  /**
   * Renders a template with one variable in its context.
   *
   * @param engine the engine to render with
   * @param template the template itself
   * @param name the variable's name
   * @param value the variable's value
   * @return the rendered text, trimmed
   */
  static String render(SpringTemplateEngine engine, String template, String name, Object value) {
    Context context = new Context();
    context.setVariable(name, value);
    return engine.process(template, context).trim();
  }
}
