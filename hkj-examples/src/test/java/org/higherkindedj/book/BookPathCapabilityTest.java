// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.book;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.AccessFlag;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.higherkindedj.hkt.effect.CompletableFuturePath;
import org.higherkindedj.hkt.effect.EitherOrBothPath;
import org.higherkindedj.hkt.effect.EitherPath;
import org.higherkindedj.hkt.effect.FreeApPath;
import org.higherkindedj.hkt.effect.FreePath;
import org.higherkindedj.hkt.effect.GenericPath;
import org.higherkindedj.hkt.effect.IOPath;
import org.higherkindedj.hkt.effect.IdPath;
import org.higherkindedj.hkt.effect.LazyPath;
import org.higherkindedj.hkt.effect.ListPath;
import org.higherkindedj.hkt.effect.MaybePath;
import org.higherkindedj.hkt.effect.NonDetPath;
import org.higherkindedj.hkt.effect.OptionalPath;
import org.higherkindedj.hkt.effect.ReaderPath;
import org.higherkindedj.hkt.effect.StreamPath;
import org.higherkindedj.hkt.effect.TrampolinePath;
import org.higherkindedj.hkt.effect.TryPath;
import org.higherkindedj.hkt.effect.VResultPath;
import org.higherkindedj.hkt.effect.VStreamPath;
import org.higherkindedj.hkt.effect.VTaskPath;
import org.higherkindedj.hkt.effect.ValidationPath;
import org.higherkindedj.hkt.effect.WithStatePath;
import org.higherkindedj.hkt.effect.WriterPath;
import org.higherkindedj.hkt.effect.capability.Accumulating;
import org.higherkindedj.hkt.effect.capability.Chainable;
import org.higherkindedj.hkt.effect.capability.Combinable;
import org.higherkindedj.hkt.effect.capability.Composable;
import org.higherkindedj.hkt.effect.capability.Deferred;
import org.higherkindedj.hkt.effect.capability.Effectful;
import org.higherkindedj.hkt.effect.capability.Recoverable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Holds the Capability Interfaces page to {@code hkj-core}: the table of which capabilities each
 * Path type has, the hierarchy diagram, and the two tables that name what a Path lacks and how a
 * deferred one runs.
 *
 * <p>The table is a golden file this test writes, which the page includes. The diagram sits in a
 * mermaid fence of the page's own, so the book's mermaid check parses it, and this test fails when
 * the fence differs from the rendering. Both failures print the replacement. Every public type
 * beside {@link MaybePath} that implements a capability must have a row, and every public interface
 * beside {@link Composable} a box, so a new one fails here until it is placed.
 */
@DisplayName("the Path capabilities are read from hkj-core")
class BookPathCapabilityTest {

  /** Each Path type, in the table's order, with the page its row links to. */
  private static final Map<Class<?>, String> PATHS = paths();

  /** A capability's box in the diagram: the interface, and the idea it carries. */
  private record Box(Class<?> capability, String idea) {}

  /** The diagram's boxes, in the order mermaid lays them out. */
  private static final List<Box> BOXES =
      List.of(
          new Box(Composable.class, "Functor"),
          new Box(Combinable.class, "Applicative"),
          new Box(Chainable.class, "Monad"),
          new Box(Recoverable.class, "MonadError"),
          new Box(Effectful.class, "IO"),
          new Box(Accumulating.class, "Validated"),
          new Box(Deferred.class, "a marker,<br/>no methods"));

  /** The table's columns, each with the section of the page its heading links to. */
  private static final Map<Class<?>, String> COLUMNS = columns();

  private static final String PAGE = "effect/capabilities.md";

  /** The golden file, under the test resources. */
  private static final String GOLDEN = "effect-capabilities.md.golden";

  /** Every Path type, with the page its row links to. */
  static Map<Class<?>, String> paths() {
    Map<Class<?>, String> pages = new LinkedHashMap<>();
    pages.put(MaybePath.class, "path_maybe.md");
    pages.put(EitherPath.class, "path_either.md");
    pages.put(TryPath.class, "path_try.md");
    pages.put(ValidationPath.class, "path_validation.md");
    pages.put(EitherOrBothPath.class, "path_either_or_both.md");
    pages.put(IOPath.class, "path_io.md");
    pages.put(VTaskPath.class, "path_vtask.md");
    pages.put(VResultPath.class, "path_vresult.md");
    pages.put(CompletableFuturePath.class, "../monads/cf_monad.md#on-a-completablefuturepath");
    pages.put(IdPath.class, "../monads/identity.md");
    pages.put(OptionalPath.class, "path_maybe.md#optionalpath");
    pages.put(LazyPath.class, "../monads/lazy_monad.md#on-a-lazypath");
    pages.put(ReaderPath.class, "../monads/reader_monad.md#on-a-readerpath");
    pages.put(WithStatePath.class, "../monads/state_monad.md#on-a-withstatepath");
    pages.put(WriterPath.class, "../monads/writer_monad.md#on-a-writerpath");
    pages.put(ListPath.class, "../monads/list_monad.md#every-combination-or-position-by-position");
    pages.put(NonDetPath.class, "../monads/list_monad.md#every-way-to-ship-an-order");
    pages.put(StreamPath.class, "../monads/stream_monad.md#on-a-streampath");
    pages.put(VStreamPath.class, "path_vstream.md");
    pages.put(TrampolinePath.class, "../monads/trampoline_monad.md");
    pages.put(FreePath.class, "path_free.md");
    pages.put(FreeApPath.class, "path_freeap.md");
    pages.put(GenericPath.class, "path_source.md#genericpath");
    return pages;
  }

  private static Map<Class<?>, String> columns() {
    Map<Class<?>, String> sections = new LinkedHashMap<>();
    sections.put(Recoverable.class, "#recoverable-monaderror");
    sections.put(Effectful.class, "#effectful-io");
    sections.put(Accumulating.class, "#accumulating-validated");
    sections.put(Deferred.class, "#deferred");
    return sections;
  }

  @Test
  @DisplayName("the golden table is the one hkj-core's Path types give, and the page includes it")
  void goldenMatchesHkjCore() {
    String rendered = table();
    assertThat(BookFiles.golden(GOLDEN))
        .as(
            """
            The capability table no longer matches hkj-core's Path types. If the change is \
            intended, replace hkj-examples/src/test/resources/golden/%s with:

            %s""",
            GOLDEN, rendered)
        .isEqualTo(rendered);
    assertThat(page()).contains(BookFiles.include(GOLDEN, "paths"));
  }

  @Test
  @DisplayName(
      "every public type that implements a capability has a row, or implements one that has")
  void everyPathHasARow() {
    assertThat(
            LibraryClasses.publicTypesBeside(MaybePath.class).stream()
                .filter(Composable.class::isAssignableFrom)
                .filter(type -> !implementsARow(type)))
        .containsExactlyInAnyOrderElementsOf(PATHS.keySet());
  }

  @Test
  @DisplayName("the sentence beside the table says what every Path shares")
  void sharedCapabilitiesAreAsThePageSays() {
    assertThat(page())
        .contains(
            "Every Path is `Composable` and `Combinable`, and every Path but `FreeApPath` is"
                + " `Chainable`");
    assertThat(PATHS.keySet())
        .allSatisfy(path -> assertThat(path).isAssignableTo(Composable.class))
        .allSatisfy(path -> assertThat(path).isAssignableTo(Combinable.class));
    assertThat(PATHS.keySet().stream().filter(path -> !Chainable.class.isAssignableFrom(path)))
        .containsExactly(FreeApPath.class);
  }

  @Test
  @DisplayName("a capability with a box has a column, unless the page says that Paths share it")
  void everyCapabilityHasAColumn() {
    Set<Class<?>> shared = Set.of(Composable.class, Combinable.class, Chainable.class);
    assertThat(BOXES.stream().<Class<?>>map(Box::capability).filter(type -> !shared.contains(type)))
        .containsExactlyInAnyOrderElementsOf(COLUMNS.keySet());
  }

  @Test
  @DisplayName("each row of the table of missing capabilities names one its Path lacks")
  void missingCapabilitiesAreMissing() {
    List<List<String>> rows = rows("| Path | Lacks | Because | Instead |");
    assertThat(rows).as("rows of the table of missing capabilities").isNotEmpty();
    for (List<String> row : rows) {
      Class<?> capability = capability(codes(row.get(1)).getFirst());
      for (String path : codes(row.get(0))) {
        assertThat(capability.isAssignableFrom(path(path)))
            .as("%s has %s", path, capability.getSimpleName())
            .isFalse();
      }
      Matcher method = Pattern.compile("`([a-z]\\w*)`").matcher(row.get(3));
      while (method.find()) {
        assertThat(codes(row.get(0)))
            .as("the Paths in the row that sends a reader to %s", method.group(1))
            .anyMatch(path -> hasMethod(path, method.group(1)));
      }
    }
  }

  private static boolean hasMethod(String path, String name) {
    return Arrays.stream(path(path).getMethods()).anyMatch(m -> m.getName().equals(name));
  }

  @Test
  @DisplayName("the table of how a deferred Path runs has every one, with a method it declares")
  void everyDeferredPathSaysHowItRuns() {
    Map<String, String> runs = new LinkedHashMap<>();
    for (List<String> row : rows("| Path | Runs with |")) {
      codes(row.get(0)).forEach(path -> runs.put(path, codes(row.get(1)).getFirst()));
    }
    assertThat(runs.remove("VTask")).as("the row for a VTask, which is not a Path").isNotNull();
    assertThat(runs.keySet())
        .containsExactlyInAnyOrderElementsOf(
            PATHS.keySet().stream()
                .filter(Deferred.class::isAssignableFrom)
                .map(Class::getSimpleName)
                .toList());
    runs.forEach(
        (path, call) ->
            assertThat(path(path).getMethods())
                .as("%s runs with %s", path, call)
                .anyMatch(method -> method.getName().equals(call.substring(0, call.indexOf('(')))));
  }

  @Test
  @DisplayName("the hierarchy diagram is the one the extends clauses give")
  void diagramMatchesHkjCore() {
    String rendered = diagram();
    String page = page();
    int open = page.indexOf("```mermaid\n");
    assertThat(open).as("a mermaid fence on %s", PAGE).isNotNegative();
    int start = open + "```mermaid\n".length();
    assertThat(page.substring(start, page.indexOf("```", start)))
        .as(
            """
            The hierarchy on hkj-book/src/%s no longer matches hkj-core. If the change is \
            intended, replace the page's first mermaid fence with:

            %s""",
            PAGE, rendered)
        .isEqualTo(rendered);
  }

  @Test
  @DisplayName("every public interface beside Composable has a box, and all but two are sealed")
  void everyCapabilityHasABox() {
    List<Class<?>> capabilities =
        LibraryClasses.publicTypesBeside(Composable.class).stream()
            .filter(Class::isInterface)
            .toList();
    assertThat(capabilities)
        .containsExactlyInAnyOrderElementsOf(
            BOXES.stream().<Class<?>>map(Box::capability).toList());
    assertThat(page()).contains("Every capability except `Composable` and `Combinable` is sealed");
    assertThat(capabilities.stream().filter(capability -> !capability.isSealed()))
        .containsExactlyInAnyOrder(Composable.class, Combinable.class);
  }

  /** The golden file as this test would write it. */
  private static String table() {
    StringBuilder out = new StringBuilder();
    out.append(
        "<!-- Written by BookPathCapabilityTest from hkj-core's class files. Do not edit:"
            + " the test prints the replacement. -->\n");
    out.append("<!-- ANCHOR: paths -->\n| Path |");
    COLUMNS.forEach(
        (capability, section) ->
            out.append(" [%s](%s) |".formatted(capability.getSimpleName(), section)));
    out.append("\n|------|").append(":---:|".repeat(COLUMNS.size())).append('\n');
    PATHS.forEach(
        (path, page) -> {
          out.append("| [`%s`](%s) |".formatted(path.getSimpleName(), page));
          for (Class<?> capability : COLUMNS.keySet()) {
            out.append(capability.isAssignableFrom(path) ? " ✓ |" : " · |");
          }
          out.append('\n');
        });
    return out.append("<!-- ANCHOR_END: paths -->\n").toString();
  }

  /** The hierarchy as the page's mermaid fence holds it, fence lines excluded. */
  private static String diagram() {
    List<String> lines = new ArrayList<>();
    lines.add("flowchart TD");
    lines.add("    accTitle: The capability hierarchy");
    lines.add("    accDescr: " + description());
    for (Box box : BOXES) {
      String name = box.capability().getSimpleName();
      String methods = methods(box.capability());
      lines.add(
          "    %s[\"%s<br/>(%s)%s\"]"
              .formatted(name, name, box.idea(), methods.isEmpty() ? "" : "<br/>" + methods));
    }
    for (Box box : BOXES) {
      for (Class<?> parent : parents(box.capability())) {
        lines.add(
            "    %s --> %s".formatted(parent.getSimpleName(), box.capability().getSimpleName()));
      }
    }
    lines.add("    classDef capability fill:#8caaee,stroke:#1e66f5,color:#232634");
    lines.add(
        "    class "
            + BOXES.stream()
                .map(box -> box.capability().getSimpleName())
                .collect(Collectors.joining(","))
            + " capability");
    return String.join("\n", lines) + "\n";
  }

  /** What the diagram shows, in words, for a reader who cannot see it. */
  private static String description() {
    return BOXES.stream()
        .map(Box::capability)
        .map(
            capability -> {
              List<Class<?>> parents = parents(capability);
              return parents.isEmpty()
                  ? capability.getSimpleName() + " extends no other capability."
                  : "%s extends %s."
                      .formatted(
                          capability.getSimpleName(),
                          parents.stream()
                              .map(Class::getSimpleName)
                              .collect(Collectors.joining(" and ")));
            })
        .collect(
            Collectors.joining(" ", "", " Each box also lists the methods its capability adds."));
  }

  /** The methods a capability adds, two to a line, in the order its source declares them. */
  private static String methods(Class<?> capability) {
    List<String> names =
        LibraryClasses.declaredMethods(
            capability,
            method ->
                method.flags().has(AccessFlag.PUBLIC)
                    && !method.flags().has(AccessFlag.STATIC)
                    && !method.flags().has(AccessFlag.SYNTHETIC));
    return IntStream.range(0, (names.size() + 1) / 2)
        .mapToObj(i -> names.subList(2 * i, Math.min(2 * i + 2, names.size())))
        .map(line -> String.join(", ", line))
        .collect(Collectors.joining(",<br/>"));
  }

  /** The capabilities {@code capability} extends, each of which must have a box. */
  private static List<Class<?>> parents(Class<?> capability) {
    List<Class<?>> parents = Arrays.asList(capability.getInterfaces());
    assertThat(BOXES.stream().<Class<?>>map(Box::capability).toList())
        .as("%s extends an interface the diagram has no box for", capability.getSimpleName())
        .containsAll(parents);
    return parents;
  }

  /** The cells of each row under the table on the page with this header line. */
  private static List<List<String>> rows(String header) {
    List<String> lines = page().lines().toList();
    int at = lines.indexOf(header);
    assertThat(at).as("a table on %s headed %s", PAGE, header).isNotNegative();
    return lines.subList(at + 2, lines.size()).stream()
        .takeWhile(line -> line.startsWith("|"))
        .map(line -> Arrays.stream(line.substring(1).split("\\|")).map(String::strip).toList())
        .toList();
  }

  /** The code spans in a cell, without their backticks. */
  private static List<String> codes(String cell) {
    Matcher code = Pattern.compile("`([^`]+)`").matcher(cell);
    List<String> found = new ArrayList<>();
    while (code.find()) {
      found.add(code.group(1));
    }
    assertThat(found).as("code in the cell: %s", cell).isNotEmpty();
    return found;
  }

  /** Whether {@code type} is the class behind a Path that is an interface, as VStreamPath is. */
  private static boolean implementsARow(Class<?> type) {
    return PATHS.keySet().stream().anyMatch(row -> row != type && row.isAssignableFrom(type));
  }

  private static Class<?> path(String simpleName) {
    return named(PATHS.keySet().stream().toList(), simpleName);
  }

  private static Class<?> capability(String simpleName) {
    return named(BOXES.stream().<Class<?>>map(Box::capability).toList(), simpleName);
  }

  private static Class<?> named(List<Class<?>> types, String simpleName) {
    return types.stream()
        .filter(type -> type.getSimpleName().equals(simpleName))
        .findFirst()
        .orElseThrow(() -> new AssertionError("no " + simpleName + " in " + types));
  }

  private static String page() {
    return BookFiles.read(BookFiles.book().resolve(PAGE));
  }
}
