// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.book;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.File;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Predicate;
import java.util.regex.MatchResult;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.higherkindedj.hkt.effect.Path;
import org.higherkindedj.hkt.effect.capability.Deferred;
import org.higherkindedj.hkt.eitherorboth.EitherOrBoth;
import org.higherkindedj.optics.focus.AffinePath;
import org.higherkindedj.optics.focus.FocusPath;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Holds the Path, operator and conversion tables of the {@code hkj-guide} skill to {@code
 * hkj-core}.
 *
 * <p>The skill is installed into users' projects, and an assistant takes what it says about a Path
 * as fact. A table cell is prose to the snippet gate, so nothing else notices a Path the "Available
 * On" column leaves out, or a call no Path has. A call is matched by its name and the number of
 * arguments it shows, and by the type it gives where a table names one. What a cell says in words
 * is not checked, apart from whether a Path waits to be run.
 */
@DisplayName("the hkj-guide skill's Path, operator and conversion tables are hkj-core's")
class GuideSkillTablesTest {

  private static final Pattern CODE = Pattern.compile("`([^`]+)`");

  /** The start of one call, such as {@code .toEitherPath(} or {@code .<E, A>right(}. */
  private static final Pattern CALL = Pattern.compile("\\.(?:<[^(]*>)?(\\w+)\\(");

  private static final Pattern RULE = Pattern.compile("\\|(?:\\s*:?-+:?\\s*\\|)+");

  private static final String ALL_BUT = "All paths except ";

  /**
   * Paths whose method of that shape does another job, so the row leaves them out: a fold over the
   * elements of a sequence, and a {@code mapError} that throws for want of a semigroup.
   */
  private static final Map<String, Set<String>> ANOTHER_JOB =
      Map.of(
          "fold", Set.of("VStreamPath", "ListPath", "NonDetPath", "StreamPath"),
          "mapError", Set.of("ValidationPath", "EitherOrBothPath"));

  /** Paths a row names although theirs takes another argument, as the text after the table says. */
  private static final Map<String, Set<String>> TAKES_ANOTHER_ARGUMENT =
      Map.of(
          "fold", Set.of("EitherOrBothPath"),
          "run", Set.of("ReaderPath", "WithStatePath"));

  /** A method call as a cell shows it. */
  private record Call(String name, int arguments) {

    /** The current method of this name and number of arguments on {@code type}, if it has one. */
    Optional<Method> on(Class<?> type) {
      return Arrays.stream(type.getMethods())
          .filter(method -> method.getName().equals(name) && !method.isBridge())
          .filter(method -> method.getParameterCount() == arguments)
          .filter(method -> !method.isAnnotationPresent(Deprecated.class))
          .findFirst();
    }

    @Override
    public String toString() {
      return name + "/" + arguments;
    }
  }

  /** A markdown table, as the first cell of its header and the cells of its rows. */
  private record Table(String firstHeading, List<List<String>> rows) {}

  @Test
  @DisplayName("each operator's Available On column names the Paths that have it")
  void availableOnMatchesTheClasses() {
    List<String> wrong = new ArrayList<>();
    for (List<String> row : rows("## Operators Quick Reference", "Operator")) {
      Call operator = chain(onlyCode(row.get(0))).getFirst();
      Set<String> expected = pathsWhere(path -> operator.on(path).isPresent());
      Set<String> others = ANOTHER_JOB.getOrDefault(operator.name(), Set.of());
      assertThat(expected).as("Paths with another %s", operator).containsAll(others);
      expected.removeAll(others);
      expected.addAll(TAKES_ANOTHER_ARGUMENT.getOrDefault(operator.name(), Set.of()));
      Set<String> claimed = named(row.get(2));
      if (!claimed.equals(expected)) {
        wrong.add("%s: skill %s, classes %s".formatted(operator, claimed, expected));
      }
    }
    assertThat(wrong).as("Available On columns the Path classes contradict").isEmpty();
  }

  @Test
  @DisplayName("every Path has a row, whose factories make it and whose extraction exists")
  void pathTableMatchesTheClasses() {
    List<List<String>> rows = rows("## Path Types Quick Reference", "Path Type");
    List<String> wrong = new ArrayList<>();
    for (List<String> row : rows) {
      String path = rawType(onlyCode(row.get(0)));
      for (String factory : calls(row.get(2))) {
        if (factory.startsWith("Path.")
            ? !gives(Path.class, chain(factory), path)
            : !factory.startsWith("Semigroups.")) {
          wrong.add("%s from %s".formatted(path, factory));
        }
      }
      List<String> extract = calls(row.get(3));
      assertThat(extract)
          .as("the call, and the type after an arrow, in %s", row.get(3))
          .hasSize(row.get(3).contains("->") ? 2 : 1);
      String result = extract.size() > 1 ? extract.get(1) : "";
      if (!gives(typeNamed(path), chain(extract.getFirst()), rawType(result))) {
        wrong.add("%s by %s to %s".formatted(path, extract.getFirst(), result));
      }
    }
    assertThat(rows.stream().map(row -> rawType(onlyCode(row.get(0)))))
        .as("Paths with a row in the skill's table")
        .containsExactlyInAnyOrderElementsOf(allPaths());
    assertThat(wrong).as("cells of the skill's path table that hkj-core contradicts").isEmpty();
  }

  @Test
  @DisplayName("the table of when a step runs has every Path, and says which of them wait")
  void deferredPathsAreTheOnesThatWait() {
    List<String> listed = new ArrayList<>();
    for (List<String> row : rows("## Path Types Quick Reference", "Path")) {
      List<String> paths = code(row.get(0));
      listed.addAll(paths);
      if (!paths.equals(List.of("GenericPath"))) {
        assertThat(row.get(1)).matches("(Once, |Not until ).*");
        boolean waits = row.get(1).startsWith("Not until ");
        assertThat(paths)
            .as("Paths that %s", waits ? "wait to be run" : "run a step as it is added")
            .allMatch(path -> Deferred.class.isAssignableFrom(typeNamed(path)) == waits);
      }
    }
    assertThat(listed).containsExactlyInAnyOrderElementsOf(allPaths());
  }

  @Test
  @DisplayName("each conversion exists on the type it starts from, and gives the type it says")
  void conversionsExist() {
    List<String> wrong = new ArrayList<>();
    for (List<String> row : rows("## Type Conversions", "From")) {
      String from = rawType(onlyCode(row.get(0)));
      String to = rawType(onlyCode(row.get(1)));
      for (String conversion : calls(row.get(2))) {
        if (!gives(typeNamed(from), chain(conversion), to)) {
          wrong.add("%s to %s by %s".formatted(from, to, conversion));
        }
      }
    }
    assertThat(wrong).as("conversions of the skill that hkj-core does not have").isEmpty();
  }

  /**
   * Whether the calls exist, one on what the last gives, and end in the type named {@code result}.
   * A result erased to {@code Object}, or not named as a type, has nothing to compare.
   */
  private static boolean gives(Class<?> start, List<Call> calls, String result) {
    Class<?> type = start;
    for (Call call : calls) {
      Optional<Method> method = call.on(type);
      if (method.isEmpty()) {
        return false;
      }
      type = method.get().getReturnType();
    }
    return type == Object.class || result.isEmpty() || type.getSimpleName().equals(result);
  }

  /** The Paths a cell names: all of them, all but some, or the ones it lists. */
  private static Set<String> named(String cell) {
    if (cell.equals("All paths")) {
      return allPaths();
    }
    boolean exclusion = cell.startsWith(ALL_BUT);
    Set<String> listed =
        Stream.of((exclusion ? cell.substring(ALL_BUT.length()) : cell).split(", "))
            .collect(Collectors.toCollection(TreeSet::new));
    return exclusion ? pathsWhere(path -> !listed.contains(path.getSimpleName())) : listed;
  }

  private static Set<String> allPaths() {
    return pathsWhere(_ -> true);
  }

  private static Set<String> pathsWhere(Predicate<Class<?>> test) {
    return BookPathCapabilityTest.paths().keySet().stream()
        .filter(test)
        .map(Class::getSimpleName)
        .collect(Collectors.toCollection(TreeSet::new));
  }

  private static Class<?> typeNamed(String name) {
    return Stream.concat(
            BookPathCapabilityTest.paths().keySet().stream(),
            Stream.of(EitherOrBoth.class, FocusPath.class, AffinePath.class))
        .filter(type -> type.getSimpleName().equals(name))
        .findFirst()
        .orElseThrow(() -> new AssertionError("the skill's tables name no such type: " + name));
  }

  /** {@code MaybePath} from {@code MaybePath<A>}, and nothing from {@code A} or {@code (S, A)}. */
  private static String rawType(String type) {
    return type.contains("<") ? type.substring(0, type.indexOf('<')) : "";
  }

  private static List<String> code(String cell) {
    return CODE.matcher(cell).results().map((MatchResult span) -> span.group(1)).toList();
  }

  /**
   * The code in a cell that shows calls. A call that lost its backticks would be left unchecked, so
   * a cell with one, or with no code at all, fails.
   */
  private static List<String> calls(String cell) {
    assertThat(code(cell)).as("the code in the cell %s", cell).isNotEmpty();
    assertThat(CODE.matcher(cell).replaceAll(""))
        .as("the words around the code in the cell %s", cell)
        .doesNotContainPattern(CALL);
    return code(cell);
  }

  private static String onlyCode(String cell) {
    assertThat(code(cell)).as("the code in the cell %s", cell).hasSize(1);
    return code(cell).getFirst();
  }

  /** The calls of {@code .toList().unsafeRun()}, in order. */
  private static List<Call> chain(String code) {
    List<Call> calls = new ArrayList<>();
    Matcher call = CALL.matcher(code);
    for (int at = 0; call.find(at); ) {
      int close = closing(code, call.end());
      calls.add(new Call(call.group(1), arguments(code.substring(call.end(), close))));
      at = close;
    }
    assertThat(calls).as("the calls in %s", code).isNotEmpty();
    return calls;
  }

  /** Where the bracket opened just before {@code from} closes. */
  private static int closing(String code, int from) {
    int depth = 1;
    int at = from;
    while (depth > 0) {
      assertThat(at).as("a closing bracket in %s", code).isLessThan(code.length());
      char next = code.charAt(at++);
      depth += next == '(' ? 1 : next == ')' ? -1 : 0;
    }
    return at - 1;
  }

  /** The commas in a call separate its arguments: no argument in the tables holds one. */
  private static int arguments(String inside) {
    return inside.isBlank() ? 0 : inside.split(",").length;
  }

  /** The rows of every table under {@code heading} whose first column is {@code firstHeading}. */
  private static List<List<String>> rows(String heading, String firstHeading) {
    List<List<String>> rows =
        tables(heading).stream()
            .filter(table -> table.firstHeading().equals(firstHeading))
            .flatMap(table -> table.rows().stream())
            .toList();
    assertThat(rows).as("rows headed %s under %s", firstHeading, heading).isNotEmpty();
    return rows;
  }

  /** Every table between {@code heading} and the next heading of its level. */
  private static List<Table> tables(String heading) {
    List<String> lines = BookFiles.read(skill()).lines().toList();
    int start = lines.indexOf(heading);
    assertThat(start).as("the skill has the heading %s", heading).isNotNegative();
    List<Table> tables = new ArrayList<>();
    for (int at = start + 1; at < lines.size() && !lines.get(at).startsWith("## "); at++) {
      if (lines.get(at).startsWith("|")) {
        List<String> header = cells(lines.get(at));
        assertThat(lines.get(at + 1)).as("the line under %s", lines.get(at)).matches(RULE);
        List<List<String>> rows = new ArrayList<>();
        for (at += 2; lines.get(at).startsWith("|"); at++) {
          assertThat(cells(lines.get(at))).as(lines.get(at)).hasSameSizeAs(header);
          rows.add(cells(lines.get(at)));
        }
        tables.add(new Table(header.getFirst(), rows));
      }
    }
    return tables;
  }

  private static List<String> cells(String line) {
    return Stream.of(line.substring(1).split("\\|")).map(String::strip).toList();
  }

  private static java.nio.file.Path skill() {
    String skills = System.getProperty("hkj.skills.dir");
    assertThat(skills)
        .as("hkj.skills.dir, which `gradle :hkj-examples:bookVerify` sets")
        .isNotNull();
    return new File(skills, "hkj-guide/SKILL.md").toPath();
  }
}
