// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.book;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * Holds every tutorial's hint ladder to the tutorial style guide's Tiered Hints rule: the Strategy
 * never completes the expression, the Spoiler is the expression itself, and a TODO does not hold
 * the answer.
 *
 * <p>A ladder is a {@code <pre>} block in an exercise's Javadoc with a Nudge, a Strategy and a
 * Spoiler. Tracks written before the rule have a ceiling in {@link #CEILINGS}, and every other
 * track is held to none.
 */
@DisplayName("a tutorial's hints give the answer away one rung at a time")
class TutorialHintLadderTest {

  /** A ladder whose layout changed would otherwise drop out of the check unnoticed. */
  private static final int MINIMUM_LADDERS = 240;

  private static final Ceiling NONE = new Ceiling(0, 0, 0);

  /** Lower a track's figures when you mend its ladders, and never raise one. */
  private static final Map<String, Ceiling> CEILINGS =
      Map.of(
          "coretypes", new Ceiling(26, 5, 6),
          "expression", new Ceiling(16, 0, 1),
          "optics", new Ceiling(49, 0, 20));

  private static final Pattern RUNGS = Pattern.compile("(?s)Nudge:(.*?)Strategy:(.*?)Spoiler:(.*)");

  /** A Spoiler that sends the reader somewhere else, such as "exactly that." */
  private static final Pattern POINTER =
      Pattern.compile("(?i)^(exactly th|see |as above|same |already )|\\bsolution file\\b");

  private static final Pattern LINE_COMMENTS = Pattern.compile("(?m)(?:^[ \\t]*//.*\\R)+");

  private static final Pattern BARE_NAME = Pattern.compile("[\\w.]*");

  /** How many of a track's ladders may still break each part of the rule. */
  record Ceiling(int pointers, int completed, int told) {}

  /** One exercise's hints, with the TODO comments of its file. */
  record Ladder(String where, String strategy, String spoiler, List<String> todos) {

    boolean spoilerIsPointer() {
      return POINTER.matcher(spoiler.strip()).find();
    }

    boolean strategyCompletesTheExpression() {
      return !spoilerIsPointer() && expressions(spoiler).anyMatch(squash(strategy)::contains);
    }

    /** The answer is the Spoiler, or the Strategy when the Spoiler only points back at it. */
    boolean todoHoldsTheAnswer() {
      return expressions(spoilerIsPointer() ? strategy : spoiler)
          .filter(TutorialHintLadderTest::isTelling)
          .anyMatch(answer -> todos.stream().anyMatch(todo -> todo.contains(answer)));
    }
  }

  static Stream<String> tracks() throws IOException {
    try (Stream<Path> entries = Files.list(tutorials())) {
      return entries
          .filter(Files::isDirectory)
          .map(track -> track.getFileName().toString())
          .filter(track -> !track.equals("solutions"))
          .sorted()
          .toList()
          .stream();
    }
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("tracks")
  @DisplayName("a Spoiler is the expression, not a pointer back to the Strategy")
  void spoilerIsTheExpression(String track) throws IOException {
    assertThat(breaking(track, Ladder::spoilerIsPointer))
        .as("%s: ladders whose Spoiler only points somewhere else", track)
        .hasSizeLessThanOrEqualTo(CEILINGS.getOrDefault(track, NONE).pointers());
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("tracks")
  @DisplayName("a Strategy names the method and does not complete the expression")
  void strategyStopsShort(String track) throws IOException {
    assertThat(breaking(track, Ladder::strategyCompletesTheExpression))
        .as("%s: ladders whose Strategy already holds the Spoiler", track)
        .hasSizeLessThanOrEqualTo(CEILINGS.getOrDefault(track, NONE).completed());
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("tracks")
  @DisplayName("a TODO says what to build, not the code that builds it")
  void todoDoesNotHoldTheAnswer(String track) throws IOException {
    assertThat(breaking(track, Ladder::todoHoldsTheAnswer))
        .as("%s: ladders whose answer is already in a TODO comment", track)
        .hasSizeLessThanOrEqualTo(CEILINGS.getOrDefault(track, NONE).told());
  }

  @Test
  @DisplayName("the check still finds the ladders, and every one has its three rungs")
  void everyLadderIsRead() throws IOException {
    List<Ladder> found = new ArrayList<>();
    for (String track : tracks().toList()) {
      found.addAll(ladders(track));
    }
    assertThat(found)
        .as("hint ladders in the tutorials; lower the minimum when one is taken away on purpose")
        .hasSizeGreaterThanOrEqualTo(MINIMUM_LADDERS);
  }

  private static List<String> breaking(String track, Predicate<Ladder> rule) throws IOException {
    return ladders(track).stream().filter(rule).map(Ladder::where).toList();
  }

  private static List<Ladder> ladders(String track) throws IOException {
    List<Ladder> found = new ArrayList<>();
    try (Stream<Path> files = Files.walk(tutorials().resolve(track))) {
      for (Path file : files.filter(f -> f.toString().endsWith(".java")).sorted().toList()) {
        String source = Files.readString(file);
        List<String> todos = todos(source);
        int open = source.indexOf("<pre>");
        while (open >= 0) {
          int close = source.indexOf("</pre>", open);
          String block = source.substring(open, close);
          if (block.contains("Spoiler:")) {
            String where = file.getFileName() + ":" + source.substring(0, open).lines().count();
            Matcher rungs = RUNGS.matcher(hints(block));
            assertThat(rungs.find()).as("%s has a Nudge, a Strategy, a Spoiler", where).isTrue();
            assertThat(List.of(rungs.group(1), rungs.group(2), rungs.group(3)))
                .as("%s says something on every rung", where)
                .noneMatch(String::isBlank);
            found.add(new Ladder(where, rungs.group(2), rungs.group(3), todos));
          }
          open = source.indexOf("<pre>", close);
        }
      }
    }
    return found;
  }

  /** A ladder's text as the reader sees it, without the Javadoc and comment margins. */
  private static String hints(String block) {
    return block
        .replaceAll("(?m)^[ \\t]*\\*[ \\t]*(?://)?", "")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&amp;", "&");
  }

  private static List<String> todos(String source) {
    return LINE_COMMENTS
        .matcher(source)
        .results()
        .map(comment -> comment.group().replaceAll("(?m)^\\s*//", ""))
        .filter(comment -> comment.contains("TODO"))
        .map(TutorialHintLadderTest::squash)
        .toList();
  }

  /**
   * The expressions in a rung, without their white space, a part's label, such as "2a:", or the
   * variable that a declaration names. A line continues the expression before it while a bracket is
   * open, or when it opens with a dot or a closing bracket. A slash between spaces parts two
   * expressions on one line.
   */
  private static Stream<String> expressions(String rung) {
    List<String> found = new ArrayList<>();
    for (String line : rung.split("\\R| / (?=[A-Z])")) {
      String part =
          squash(line).replaceFirst("^\\d[a-z]:", "").replaceFirst("^[\\w<>.,?]+=(?![=>])", "");
      if (!part.isEmpty()) {
        boolean continues =
            !found.isEmpty() && (isOpen(found.getLast()) || ".)}".indexOf(part.charAt(0)) >= 0);
        found.add(continues ? found.removeLast() + part : part);
      }
    }
    return found.stream().map(expression -> expression.replaceAll(";$", ""));
  }

  private static boolean isOpen(String expression) {
    long opened = expression.chars().filter(c -> c == '(' || c == '{').count();
    long closed = expression.chars().filter(c -> c == ')' || c == '}').count();
    return opened > closed;
  }

  /** A TODO may hold a bare name or number by chance, so only a fuller expression counts. */
  private static boolean isTelling(String expression) {
    return !BARE_NAME.matcher(expression).matches();
  }

  private static String squash(String text) {
    return text.replaceAll("\\s+", "");
  }

  private static Path tutorials() {
    String value = System.getProperty("hkj.tutorials.dir");
    if (value == null) {
      throw new IllegalStateException(
          "System property 'hkj.tutorials.dir' is not set. Run this via Gradle: "
              + "`gradle :hkj-examples:bookVerify`.");
    }
    return Path.of(value);
  }
}
