// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.gradle;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import java.util.stream.StreamSupport;
import org.gradle.api.tasks.Input;
import org.gradle.api.tasks.Optional;
import org.gradle.api.tasks.compile.CompileOptions;
import org.gradle.process.CommandLineArgumentProvider;

/**
 * The argument that names the checker to javac, unless the compile task's own arguments already
 * name it. javac reports a second request for the checker with other options as a plugin not found,
 * so this adds none beside the build's own.
 *
 * <p>The configured severity options are marked as Gradle {@link Input}s rather than the computed
 * argument string, so changing a severity invalidates {@code compileJava} while {@link
 * #asArguments()} continues to inspect the task's actual compiler arguments and other providers at
 * execution time (including arguments added in {@code doFirst}).
 */
final class CheckerArgument implements CommandLineArgumentProvider {

  /** The argument that names the checker with no options. */
  static final String CHECKER = "-Xplugin:HKJChecker";

  /**
   * An argument naming the checker, with or without options: javac takes the first word after
   * {@code -Xplugin:} as the plugin's name and the rest as its options.
   */
  private static final Pattern CHECKER_ARG =
      Pattern.compile("-Xplugin:HKJChecker(\\s.*)?", Pattern.DOTALL);

  /**
   * The instances deciding in the current call. Deciding asks each of the task's argument providers
   * for its arguments, and so asks this instance again: directly, since it is one of them, or
   * through a provider that asks the others in turn. An instance asked while it decides gives no
   * arguments, which ends the questions. The binding lasts only for the call, on its own thread,
   * and the configuration cache never stores a static field.
   */
  private static final ScopedValue<Set<CheckerArgument>> DECIDING = ScopedValue.newInstance();

  private final CompileOptions options;
  private final String globalSeverity;
  private final Map<String, String> checkSeverities;

  /** Creates the argument for the task whose options are {@code options}, with default checks. */
  CheckerArgument(CompileOptions options) {
    this(options, null, Map.of());
  }

  /** Creates the argument for the task with the given configured severity options. */
  CheckerArgument(
      CompileOptions options, String globalSeverity, Map<String, String> checkSeverities) {
    this.options = Objects.requireNonNull(options, "options");
    this.globalSeverity = globalSeverity;
    this.checkSeverities =
        checkSeverities.isEmpty()
            ? Map.of()
            : Collections.unmodifiableMap(new TreeMap<>(checkSeverities));
  }

  /** The configured global severity option, tracked as a Gradle task input. */
  @Input
  @Optional
  public String getGlobalSeverity() {
    return globalSeverity;
  }

  /** The configured per-check severity options, tracked as a Gradle task input. */
  @Input
  public Map<String, String> getCheckSeverities() {
    return checkSeverities;
  }

  @Override
  public Iterable<String> asArguments() {
    Set<CheckerArgument> deciding = DECIDING.orElse(Set.of());
    if (deciding.contains(this)) {
      return List.of();
    }
    Set<CheckerArgument> withThis =
        Stream.concat(deciding.stream(), Stream.of(this)).collect(Collectors.toUnmodifiableSet());
    return ScopedValue.where(DECIDING, withThis)
        .call(
            () ->
                buildNamesChecker()
                    ? List.of()
                    : List.of(formatArgument(globalSeverity, checkSeverities)));
  }

  /** Formats the {@code -Xplugin:HKJChecker} argument for the given severity options. */
  static String formatArgument(String globalSeverity, Map<String, String> checkSeverities) {
    StringBuilder sb = new StringBuilder(CHECKER);
    if (globalSeverity != null) {
      sb.append(" severity=").append(globalSeverity);
    }
    if (!checkSeverities.isEmpty()) {
      Map<String, String> sorted = new TreeMap<>(checkSeverities);
      List<String> disabled = new ArrayList<>();
      List<String> overrides = new ArrayList<>();
      for (Map.Entry<String, String> entry : sorted.entrySet()) {
        if ("off".equals(entry.getValue())) {
          disabled.add(entry.getKey());
        } else {
          overrides.add("severity:" + entry.getKey() + "=" + entry.getValue());
        }
      }
      if (!disabled.isEmpty()) {
        sb.append(" disable=").append(String.join(",", disabled));
      }
      for (String override : overrides) {
        sb.append(" ").append(override);
      }
    }
    return sb.toString();
  }

  /**
   * Returns any manual {@code -Xplugin:HKJChecker} arguments supplied on {@code options} outside of
   * {@link CheckerArgument}.
   */
  static List<String> manualCheckerArgs(CompileOptions options) {
    List<String> found = new ArrayList<>();
    collectCheckerArgs(options.getCompilerArgs(), found);
    for (CommandLineArgumentProvider provider : options.getCompilerArgumentProviders()) {
      if (provider instanceof CheckerArgument) {
        continue;
      }
      collectCheckerArgs(provider.asArguments(), found);
    }
    return List.copyOf(found);
  }

  /** Whether the task's compiler arguments, or one of its argument providers, name the checker. */
  private boolean buildNamesChecker() {
    return namesChecker(options.getCompilerArgs())
        || options.getCompilerArgumentProviders().stream()
            .anyMatch(provider -> namesChecker(provider.asArguments()));
  }

  private static void collectCheckerArgs(Iterable<?> args, List<String> found) {
    for (Object arg : args) {
      String value = String.valueOf(arg);
      if (CHECKER_ARG.matcher(value).matches() && !found.contains(value)) {
        found.add(value);
      }
    }
  }

  /**
   * Whether one of {@code args} names the checker. Each is read through {@code toString}, as Gradle
   * reads them, since a Groovy build script can add a {@code GString}.
   */
  private static boolean namesChecker(Iterable<?> args) {
    return StreamSupport.stream(args.spliterator(), false)
        .map(String::valueOf)
        .anyMatch(arg -> CHECKER_ARG.matcher(arg).matches());
  }
}
