// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.gradle;

import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.SequencedMap;
import java.util.UUID;
import java.util.function.BiFunction;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * The stamp that says which Higher-Kinded-J release the installed HKJ skills describe, and what a
 * build says when the skills it finds carry another release, or none.
 */
final class InstalledSkills {

  /** The stamp's file name, in the directory the skills are installed into. */
  static final String STAMP_FILE = ".hkj-skills-version";

  /**
   * The folder the skills go into unless the build names others, the one Claude Code reads, and the
   * only one an older plugin installed into.
   */
  static final String DEFAULT_FOLDER = ".claude/skills";

  /** What a build says when its {@code skillsDirs} names no folder. */
  static final String NO_FOLDER =
      "skillsDirs in the hkj block names no folder to install the HKJ skills into. Name one, such"
          + " as \""
          + DEFAULT_FOLDER
          + "\", or leave skillsDirs out to install into it.";

  private static final String STAMP_KEY = "version";

  /** A release: dotted numbers, then an optional qualifier. */
  private static final Pattern RELEASE = Pattern.compile("(\\d{1,18}(?:\\.\\d{1,18})*)(-.+)?");

  private InstalledSkills() {}

  /** What a build has to say about the HKJ skills it finds installed. */
  sealed interface Notice {

    /** The skills are stamped with another release than the plugin's. */
    record OtherRelease(String stamped) implements Notice {
      public OtherRelease {
        Objects.requireNonNull(stamped, "stamped");
      }
    }

    /** The skills carry no stamp, as skills installed by hand or by an older plugin do. */
    record Unstamped() implements Notice {}
  }

  /**
   * The exception {@code exception} makes for the installs that failed, each in {@code failed}'s
   * folder: its message names each folder and what went wrong there, its cause is the first
   * failure, and the others are suppressed in it.
   */
  static <X extends Exception> X installFailed(
      SequencedMap<Path, IOException> failed, BiFunction<String, Throwable, X> exception) {
    String message =
        failed.entrySet().stream()
            .map(failure -> failure.getKey() + " (" + describe(failure.getValue()) + ")")
            .collect(Collectors.joining("; ", "Failed to install HKJ skills into ", "."));
    X failure = exception.apply(message, failed.firstEntry().getValue());
    failed.sequencedValues().stream().skip(1).forEach(failure::addSuppressed);
    return failure;
  }

  private static String describe(IOException e) {
    String kind = e.getClass().getSimpleName();
    return e.getMessage() == null ? kind : kind + ": " + e.getMessage();
  }

  /** The stamp's text, naming {@code release}. */
  static String stamp(String release) {
    return """
        # The Higher-Kinded-J release the hkj-* skills in this directory describe.
        # The HKJ build plugin writes this file each time it installs them.
        %s=%s
        """
        .formatted(STAMP_KEY, release);
  }

  /** The release a stamp's text names, or empty when it names none. */
  static Optional<String> stampedRelease(String stamp) {
    return stamp
        .lines()
        .map(String::strip)
        .filter(line -> !line.startsWith("#"))
        .map(line -> line.split("=", 2))
        .filter(pair -> pair.length == 2 && pair[0].strip().equals(STAMP_KEY))
        .map(pair -> pair[1].strip())
        .filter(release -> !release.isEmpty())
        .findFirst();
  }

  /**
   * Writes {@code content} to {@code file} unless it holds exactly that already, and says whether
   * it wrote. An install that writes only what differs leaves an up-to-date copy untouched, so any
   * number of installs into one directory converge on the same files.
   */
  static boolean writeIfChanged(Path file, byte[] content) throws IOException {
    if (Files.isRegularFile(file) && Arrays.equals(Files.readAllBytes(file), content)) {
      return false;
    }
    Files.createDirectories(file.getParent());
    // Written beside the file and moved over it, so a reader such as Claude Code sees the old
    // file or the new one, never part of one
    // A name of its own, so another process installing at the same time writes another file
    Path partial =
        file.resolveSibling("." + file.getFileName() + "." + UUID.randomUUID() + ".partial");
    try {
      Files.write(partial, content);
      try {
        Files.move(
            partial, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
      } catch (AtomicMoveNotSupportedException _) {
        Files.move(partial, file, StandardCopyOption.REPLACE_EXISTING);
      }
    } finally {
      Files.deleteIfExists(partial);
    }
    return true;
  }

  /** Whether {@code dir} holds an HKJ skill: a directory named {@code hkj-*}. */
  static boolean holdsHkjSkills(Path dir) {
    if (!Files.isDirectory(dir)) {
      return false;
    }
    try (Stream<Path> entries = Files.list(dir)) {
      return entries.anyMatch(
          entry -> Files.isDirectory(entry) && entry.getFileName().toString().startsWith("hkj-"));
    } catch (IOException _) {
      return false; // unreadable: there is nothing to say about it
    }
  }

  /**
   * What to say about installed skills, given the stamp's text, or empty when there is no stamp:
   * nothing when they are {@code release}'s, or when there are none.
   */
  static Optional<Notice> check(Optional<String> stamp, boolean holdsHkjSkills, String release) {
    if (!holdsHkjSkills) {
      return Optional.empty();
    }
    Optional<String> stamped = stamp.flatMap(InstalledSkills::stampedRelease);
    if (stamped.isEmpty()) {
      return Optional.of(new Notice.Unstamped());
    }
    return stamped.filter(other -> !other.equals(release)).map(Notice.OtherRelease::new);
  }

  /** The notice's text, for skills in {@code dir} and a plugin of {@code release}. */
  static String message(Notice notice, String release, Path dir) {
    return switch (notice) {
      case Notice.OtherRelease(String stamped) ->
          ("The HKJ skills in %s describe Higher-Kinded-J %s, but this build's HKJ"
                  + " plugin is %s. Run the hkjInstallSkills task to install the %s skills%s. With"
                  + " skills = true in the hkj block, a build that runs classes installs them.")
              .formatted(dir, stamped, release, release, unlessMovingTo(stamped, release));
      case Notice.Unstamped() ->
          ("The HKJ skills in %s do not say which Higher-Kinded-J release they"
                  + " describe, so they may not match this build's HKJ plugin, %s. Run the"
                  + " hkjInstallSkills task to install the %s skills.")
              .formatted(dir, release, release);
    };
  }

  /**
   * The clause offering to move the build to {@code stamped} instead, when that is a later release
   * than {@code release}: skills newer than the plugin are usually a copy a team has moved on to.
   */
  private static String unlessMovingTo(String stamped, String release) {
    return isLater(stamped, release)
        ? ", unless the build should move to " + stamped + " instead"
        : "";
  }

  /**
   * Whether {@code a} is a later release than {@code b}. Each must be dotted numbers with an
   * optional qualifier, such as {@code 0.6.0-SNAPSHOT}, which comes before its plain release; any
   * other form is not later.
   */
  static boolean isLater(String a, String b) {
    Matcher first = RELEASE.matcher(a);
    Matcher second = RELEASE.matcher(b);
    if (!first.matches() || !second.matches()) {
      return false;
    }
    int order = Arrays.compare(numbers(first.group(1)), numbers(second.group(1)));
    return order != 0 ? order > 0 : first.group(2) == null && second.group(2) != null;
  }

  private static long[] numbers(String dotted) {
    return Arrays.stream(dotted.split("\\.")).mapToLong(Long::parseLong).toArray();
  }

  /**
   * The folders {@code named} names, each once: stripped, without a blank one, and in a normal
   * form, so that {@code ./.claude/skills} and {@code .claude/skills/} are {@code .claude/skills}.
   */
  static List<String> folders(List<String> named) {
    return named.stream()
        .map(String::strip)
        .filter(folder -> !folder.isEmpty())
        .map(folder -> Path.of(folder.replace('\\', '/')).normalize().toString().replace('\\', '/'))
        // "." and "a/.." name the root of the build itself, which holds no skills
        .filter(folder -> !folder.isEmpty())
        .distinct()
        .toList();
  }

  /**
   * The text telling a build that the HKJ skills in {@code dir}, the root's {@value
   * #DEFAULT_FOLDER}, stamped with another release or none, are a copy it no longer updates, since
   * its {@code skillsDirs} names other folders.
   */
  static String droppedCopy(Path dir) {
    return ("The HKJ skills in %s are a copy that a project of this build no longer updates, since"
            + " skillsDirs in its hkj block names other folders. Add \"%s\" to skillsDirs in that"
            + " hkj block to keep them up to date, or remove the hkj-* directories in %s.")
        .formatted(dir, DEFAULT_FOLDER, dir);
  }

  /**
   * The text telling a project that the HKJ skills in its own {@code dir}, a {@value
   * #DEFAULT_FOLDER} the build no longer installs into anywhere, stamped with another release or
   * none, are a copy nothing updates.
   */
  static String leftCopy(Path dir) {
    return ("The HKJ skills in %s are a copy this build no longer updates, since skillsDirs in the"
            + " hkj block names other folders. Remove the hkj-* directories in %s.")
        .formatted(dir, dir);
  }

  /**
   * The text telling a project that the HKJ skills in its own {@code dir}, stamped with another
   * release or none, are a copy the build no longer updates, since the plugin installs them at the
   * root of the build.
   */
  static String strayCopy(Path dir) {
    return ("The HKJ skills in %s are a copy this build no longer updates: the HKJ"
            + " plugin installs them at the root of the build. Run the hkjInstallSkills task to"
            + " install them there if it holds none, then remove the hkj-* directories in %s.")
        .formatted(dir, dir);
  }
}
