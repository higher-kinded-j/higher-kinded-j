// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.book;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.higherkindedj.hkt.effect.MaybePath;
import org.higherkindedj.hkt.effect.Path;
import org.higherkindedj.hkt.effect.StreamPath;
import org.higherkindedj.hkt.effect.TrampolinePath;
import org.higherkindedj.hkt.effect.VStreamPath;
import org.higherkindedj.hkt.effect.WithStatePath;
import org.higherkindedj.hkt.effect.capability.Composable;
import org.higherkindedj.hkt.effect.capability.Deferred;
import org.higherkindedj.hkt.either.Either;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Holds the Type Conversions page's overview table to {@code hkj-core}: every conversion a Path
 * type has is a row, and every row is a conversion.
 *
 * <p>A conversion is a public method named {@code to...} or {@code lift...} that gives another kind
 * of Path. A row is matched by its two types, the method's name and the number of arguments its
 * call shows, so two overloads take two rows. A method under another name is listed here, so that a
 * new one is noticed. The notes are written by hand. A reader acts on the part that says when the
 * source runs, so its wording is checked against {@link Deferred}, and each conversion between two
 * deferred Paths is run.
 */
@DisplayName("the Path conversions table is hkj-core's conversions")
class BookPathConversionTest {

  private static final String PAGE = "effect/conversions.md";
  private static final String CONVERSION = "(to|lift)[A-Z].*";

  /** What else gives another Path. The page's text after the table says what each kind is for. */
  private static final Map<String, Set<String>> NOT_CONVERSIONS =
      Map.of(
          "MaybePath", Set.of("deferIO", "mapError"),
          "EitherPath", Set.of("deferIO"),
          "TryPath", Set.of("mapError"),
          "CompletableFuturePath", Set.of("mapError"),
          "IdPath", Set.of("focus"),
          "VStreamPath",
              Set.of(
                  "count",
                  "exists",
                  "find",
                  "first",
                  "fold",
                  "foldLeft",
                  "foldMap",
                  "forAll",
                  "forEach",
                  "headOption",
                  "last",
                  "lastOption",
                  "parCollect"),
          "FreePath", Set.of("foldMap", "foldMapWith"),
          "FreeApPath", Set.of("foldMap"));

  private static final String HEADER = "| To | Call | Note |";

  /** Opens the rows of one source: {@code | **From `MaybePath`** | | |}. */
  private static final Pattern GROUP = Pattern.compile("\\| \\*\\*From `(\\w+)`\\*\\* \\| \\| \\|");

  /** One row, such as {@code | `EitherPath` | `toEitherPath(error)` | |}, and its group's Path. */
  private record Row(String from, String to, String call, String note) {

    String conversion() {
      String name = call.substring(0, call.indexOf('('));
      return "%s -> %s: %s/%d".formatted(from, to, name, arguments());
    }

    /** The commas in a call separate its arguments: no argument in the table holds one. */
    private int arguments() {
      String inside = call.substring(call.indexOf('(') + 1, call.lastIndexOf(')'));
      return inside.isBlank() ? 0 : inside.split(",").length;
    }
  }

  @Test
  @DisplayName("each conversion has a row, and each row a conversion")
  void tableMatchesHkjCore() {
    assertThat(rows().stream().map(Row::conversion))
        .as("conversions on hkj-book/src/%s, against the Path types' own methods", PAGE)
        .containsExactlyInAnyOrderElementsOf(
            paths().stream().flatMap(BookPathConversionTest::conversions).toList());
  }

  @Test
  @DisplayName("a method that gives another Path under any other name is one listed here")
  void everyOtherMethodIsAccountedFor() {
    Map<String, Set<String>> others = new TreeMap<>();
    for (Class<?> path : paths()) {
      toAnotherPath(path)
          .map(Method::getName)
          .filter(name -> !name.matches(CONVERSION))
          .forEach(
              name -> others.computeIfAbsent(path.getSimpleName(), _ -> new TreeSet<>()).add(name));
    }
    assertThat(others)
        .as("a new one is a conversion, and takes a row on %s, or is added here", PAGE)
        .isEqualTo(NOT_CONVERSIONS);
  }

  @Test
  @DisplayName("a deferred Path converted to another runs at the call only where its note says so")
  void deferredPathsRunWhenTheirNotesSay() {
    Map<String, Function<Runnable, Composable<?>>> conversions = deferredConversions();
    List<Row> rows =
        rows().stream().filter(row -> isDeferred(row.from()) && isDeferred(row.to())).toList();
    assertThat(rows.stream().map(Row::conversion))
        .containsExactlyInAnyOrderElementsOf(conversions.keySet());
    for (Row row : rows) {
      AtomicBoolean ran = new AtomicBoolean();
      Composable<?> converted = conversions.get(row.conversion()).apply(() -> ran.set(true));
      assertThat(converted).isNotNull();
      assertThat(row.note())
          .as("the note on %s, which ran at the call: %s", row.conversion(), ran)
          .startsWith(ran.get() ? "Runs" : "Stays deferred");
    }
  }

  /** Each conversion from one deferred Path to another, of a source that reports when it runs. */
  private static Map<String, Function<Runnable, Composable<?>>> deferredConversions() {
    Map<String, Function<Runnable, Composable<?>>> conversions = new LinkedHashMap<>();
    conversions.put(
        "VTaskPath -> IOPath: toIOPath/0", ran -> Path.vtask(reporting(ran)).toIOPath());
    conversions.put(
        "VResultPath -> VTaskPath: toVTaskPath/1",
        ran ->
            Path.<String, Integer>vresultDefer(() -> Either.right(report(ran)))
                .toVTaskPath(IllegalStateException::new));
    conversions.put(
        "LazyPath -> IOPath: toIOPath/0", ran -> Path.lazyDefer(() -> report(ran)).toIOPath());
    conversions.put(
        "ReaderPath -> IOPath: toIOPath/1",
        ran -> Path.<String, Integer>asks(environment -> report(ran)).toIOPath("environment"));
    conversions.put(
        "WithStatePath -> IOPath: toIOPath/1",
        ran -> WithStatePath.<String, Integer>inspect(state -> report(ran)).toIOPath("state"));
    conversions.put("StreamPath -> IOPath: toIOPath/0", ran -> stream(ran).toIOPath());
    conversions.put("VStreamPath -> VTaskPath: toList/0", ran -> vstream(ran).toList());
    conversions.put(
        "VStreamPath -> StreamPath: toStreamPath/0", ran -> vstream(ran).toStreamPath());
    conversions.put("TrampolinePath -> IOPath: toIOPath/0", ran -> trampoline(ran).toIOPath());
    conversions.put(
        "TrampolinePath -> LazyPath: toLazyPath/0", ran -> trampoline(ran).toLazyPath());
    return conversions;
  }

  private static StreamPath<Integer> stream(Runnable ran) {
    return Path.stream(Stream.of(1)).map(n -> report(ran));
  }

  private static VStreamPath<Integer> vstream(Runnable ran) {
    return Path.vstreamOf(1).map(n -> report(ran));
  }

  private static TrampolinePath<Integer> trampoline(Runnable ran) {
    return Path.trampolineDefer(() -> Path.trampolineDone(report(ran)));
  }

  private static Callable<Integer> reporting(Runnable ran) {
    return () -> report(ran);
  }

  private static int report(Runnable ran) {
    ran.run();
    return 1;
  }

  @Test
  @DisplayName("a deferred Path's note says it is run at the call, or stays deferred if it can")
  void notesSayWhenADeferredPathRuns() {
    for (Row row : rows()) {
      if (isDeferred(row.from())) {
        String ran = "(Runs|Forces) .*at the call.*";
        assertThat(row.note())
            .as(row.conversion())
            .matches(isDeferred(row.to()) ? "Stays deferred.*|" + ran : ran);
      }
    }
  }

  /** The conversions one Path type has, each as a {@link Row#conversion()}. */
  private static Stream<String> conversions(Class<?> from) {
    return toAnotherPath(from)
        .filter(method -> method.getName().matches(CONVERSION))
        .map(
            method ->
                "%s -> %s: %s/%d"
                    .formatted(
                        from.getSimpleName(),
                        method.getReturnType().getSimpleName(),
                        method.getName(),
                        method.getParameterCount()));
  }

  /** The public methods of {@code from} that give another kind of Path. */
  private static Stream<Method> toAnotherPath(Class<?> from) {
    return Arrays.stream(from.getMethods())
        .filter(method -> !method.isBridge())
        .filter(method -> Composable.class.isAssignableFrom(method.getReturnType()))
        .filter(method -> !method.getReturnType().isAssignableFrom(from));
  }

  /** The Path types: a public type in the package that implements a capability itself. */
  private static List<Class<?>> paths() {
    List<Class<?>> all =
        LibraryClasses.publicTypesBeside(MaybePath.class).stream()
            .filter(Composable.class::isAssignableFrom)
            .toList();
    return all.stream()
        .filter(type -> all.stream().noneMatch(other -> other != type && isBehind(type, other)))
        .toList();
  }

  /** Whether {@code type} is the class behind the Path {@code path}, as VStreamPath has one. */
  private static boolean isBehind(Class<?> type, Class<?> path) {
    return path.isAssignableFrom(type);
  }

  private static boolean isDeferred(String path) {
    return paths().stream()
        .filter(type -> type.getSimpleName().equals(path))
        .findFirst()
        .map(Deferred.class::isAssignableFrom)
        .orElseThrow(() -> new AssertionError("no Path type " + path));
  }

  private static List<Row> rows() {
    List<String> lines = BookFiles.read(BookFiles.book().resolve(PAGE)).lines().toList();
    int at = lines.indexOf(HEADER);
    assertThat(at).as("a table on %s headed %s", PAGE, HEADER).isNotNegative();
    List<Row> rows = new ArrayList<>();
    String from = null;
    for (String line : lines.subList(at + 2, lines.size())) {
      if (!line.startsWith("|")) {
        break;
      }
      Matcher group = GROUP.matcher(line);
      if (group.matches()) {
        from = group.group(1);
      } else {
        rows.add(row(from, line));
      }
    }
    return rows;
  }

  private static Row row(String from, String line) {
    assertThat(from).as("the group %s is in", line).isNotNull();
    String[] cells = line.substring(1).split("\\|", -1);
    assertThat(cells).as("the cells of %s", line).hasSize(4);
    return new Row(from, code(cells[0]), code(cells[1]), cells[2].strip());
  }

  private static String code(String cell) {
    return cell.strip().replace("`", "");
  }
}
