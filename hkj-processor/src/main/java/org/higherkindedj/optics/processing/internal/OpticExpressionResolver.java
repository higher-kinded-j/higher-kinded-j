// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.optics.processing.internal;

import com.palantir.javapoet.ClassName;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Resolves optic expressions from SPI generators into JavaPoet-compatible format.
 *
 * <p>Replaces simple class names with {@code $T} placeholders and appends the corresponding {@link
 * ClassName} objects to an args list, so that JavaPoet generates proper import statements.
 *
 * <p>The replacement is word-boundary-aware: a simple name like {@code "List"} will not match
 * inside a longer identifier like {@code "ImmutableList"}.
 */
public final class OpticExpressionResolver {

  private OpticExpressionResolver() {}

  /**
   * Resolves an optic expression by replacing every occurrence of a simple class name from the
   * required imports with a {@code $T} placeholder, and appending the corresponding {@link
   * ClassName} objects to the args list.
   *
   * <p>The expression is scanned once, from left to right, so each {@code $T} placeholder gets its
   * own {@code ClassName} in the same position, and a class named twice is named by {@code $T}
   * twice. JavaPoet then writes every occurrence the same way, whether it imports the class or
   * qualifies it, and a bare second name cannot be read as another class of that name in the file.
   *
   * <p>Matching uses word boundaries to avoid incorrectly substituting substrings (e.g., {@code
   * "List"} inside {@code "ImmutableList"}). A required import whose simple name does not appear in
   * the expression adds nothing to {@code args}.
   *
   * @param opticExpr the optic expression string (e.g., {@code "Affines.eitherRight()"})
   * @param requiredImports the set of fully qualified class names referenced in the expression
   * @param args the mutable list to which {@link ClassName} objects are appended
   * @return the resolved expression with simple names replaced by {@code $T}
   */
  public static String resolve(String opticExpr, Set<String> requiredImports, List<Object> args) {
    if (requiredImports.isEmpty()) {
      return opticExpr;
    }
    Map<String, ClassName> classesBySimpleName = new TreeMap<>();
    // Sorted, so that two imports sharing a simple name resolve the same way on every run.
    requiredImports.stream()
        .sorted()
        .forEach(
            fqcn -> {
              int lastDot = fqcn.lastIndexOf('.');
              String simpleName = fqcn.substring(lastDot + 1);
              classesBySimpleName.put(
                  simpleName, ClassName.get(fqcn.substring(0, lastDot), simpleName));
            });

    // Word-boundary matching, so that e.g. "List" does not match inside "ImmutableList". The
    // trailing boundary also settles which of two names sharing a prefix is the one written.
    String names =
        classesBySimpleName.keySet().stream().map(Pattern::quote).collect(Collectors.joining("|"));
    Matcher matcher =
        Pattern.compile("(?<![A-Za-z0-9_])(?:" + names + ")(?![A-Za-z0-9_])").matcher(opticExpr);

    StringBuilder resolved = new StringBuilder();
    while (matcher.find()) {
      args.add(classesBySimpleName.get(matcher.group()));
      matcher.appendReplacement(resolved, "\\$T");
    }
    matcher.appendTail(resolved);
    return resolved.toString();
  }
}
