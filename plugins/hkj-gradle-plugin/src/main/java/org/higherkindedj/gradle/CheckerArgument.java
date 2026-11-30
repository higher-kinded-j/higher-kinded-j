// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.gradle;

import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import java.util.stream.StreamSupport;
import org.gradle.api.tasks.compile.CompileOptions;
import org.gradle.process.CommandLineArgumentProvider;

/**
 * The argument that names the checker to javac, unless the compile task's own arguments already
 * name it. javac reports a second request for the checker with other options as a plugin not found,
 * so this adds none beside the build's own.
 *
 * <p>It decides as the task runs, when Gradle reads the arguments for javac, so it sees an argument
 * the build adds at any point: in the build script, in an {@code afterEvaluate} or a {@code
 * doFirst}, or through another argument provider. The configuration cache stores it with the task,
 * still holding the task's own options, so a build that reuses an entry decides afresh over the
 * arguments the task holds as it runs.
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

  /** Creates the argument for the task whose options are {@code options}. */
  CheckerArgument(CompileOptions options) {
    this.options = Objects.requireNonNull(options, "options");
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
        .call(() -> buildNamesChecker() ? List.of() : List.of(CHECKER));
  }

  /** Whether the task's compiler arguments, or one of its argument providers, name the checker. */
  private boolean buildNamesChecker() {
    return namesChecker(options.getCompilerArgs())
        || options.getCompilerArgumentProviders().stream()
            .anyMatch(provider -> namesChecker(provider.asArguments()));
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
