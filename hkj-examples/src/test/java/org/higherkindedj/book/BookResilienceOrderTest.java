// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.book;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * Keeps every resilience chain the documentation shows in one order.
 *
 * <p>Each {@code with*} combinator on a Path wraps everything chained before it, so fluent order is
 * nesting order. The book teaches one order, innermost first: {@code withCircuitBreaker}, {@code
 * withRetry}, {@code withBulkhead}, {@code withTimeout}. That is the order {@code
 * ResilienceBuilder} applies, and the book writes a builder's calls in that order too. A misordered
 * chain compiles, runs and passes its tests, so only a check like this one catches it.
 *
 * <p>The test reads the Java in every fence tagged {@code java} in the book and the skills, every
 * main example source and every tutorial. A fence inside another fence is text, not a fence, but
 * for one inside an {@code admonish} fence, whose body mdbook renders as Markdown. In each fluent
 * chain the layers must come in that order. A breaker or a bulkhead given the same guard again
 * later in a chain is that guard on both sides of a call, which the Bulkhead and Circuit Breaker
 * pages teach, and adds no layer, so only its first call counts; a different guard is a layer of
 * its own. A second retry or timeout is a layer of its own too: a per-attempt timeout inside the
 * retry is the breaker's {@code callTimeout}, not a second {@code withTimeout}. A static combinator
 * such as {@code EitherPath.withRetry(step, policy)} nests by argument rather than by chaining, so
 * it is not read, and nor is code in a comment, a javadoc example included.
 *
 * <p>One deviation is allowed: the breaker straight after the retry, when a comment in the chain,
 * on its last line or in the comment lines just above it says {@value #DEVIATION}, followed by why.
 * Combined Patterns names that deviation and its cost, and the comment is where the code says why
 * it pays it. Only comments count: a string that holds the words does not.
 */
@DisplayName("resilience chains keep one order")
class BookResilienceOrderTest {

  /** The words a comment uses to name the one allowed deviation. */
  static final String DEVIATION = "breaker outside the retry";

  /**
   * Chains the documentation must keep showing, so that losing the sources this test reads cannot
   * pass for compliance. Raise it as chains are added; never lower it.
   */
  private static final int MINIMUM_CHAINS = 27;

  private static final Map<String, Integer> RANK =
      Map.of(
          "withCircuitBreaker", 0,
          "withRetry", 1,
          "retry", 1,
          "withBulkhead", 2,
          "withTimeout", 3,
          "timeout", 3);

  private static final List<String> LAYERS =
      List.of("withCircuitBreaker", "withRetry", "withBulkhead", "withTimeout");

  private static final Pattern CALL =
      Pattern.compile(
          "\\.\\s*(withCircuitBreaker|withRetry|retry|withBulkhead|withTimeout|timeout)\\s*\\(");

  private static final Pattern FENCE = Pattern.compile("^\\s*(`{3,}|~{3,})(.*)");

  private static final Pattern JAVA_INFO = Pattern.compile("\\s*java\\b.*");

  /** The info string of a fence whose body mdbook-admonish renders as Markdown. */
  private static final Pattern ADMONISH_INFO = Pattern.compile("\\s*admonish\\b.*");

  /** One chain whose layers are out of order. */
  record Misordered(String where, int line, List<String> layers) {
    @Override
    public String toString() {
      return where + ":" + line + "  " + String.join(" > ", layers);
    }
  }

  /** What one source holds: how many chains of two or more layers, and which are out of order. */
  record Reading(int chains, List<Misordered> misordered) {}

  @Test
  @DisplayName("every fluent chain runs breaker, retry, bulkhead, timeout, innermost first")
  void chainsKeepTheOrder() {
    int chains = 0;
    List<Misordered> misordered = new ArrayList<>();
    Path repository = Path.of(required("hkj.book.dir")).getParent().getParent();
    for (Path root : roots()) {
      for (Path file : files(root)) {
        String where = repository.relativize(file).toString();
        Reading reading =
            file.toString().endsWith(".md")
                ? readPage(read(file), where)
                : readSource(read(file), where, 1);
        chains += reading.chains();
        misordered.addAll(reading.misordered());
      }
    }

    assertThat(chains)
        .as("resilience chains read: a gate that reads none checks nothing")
        .isGreaterThanOrEqualTo(MINIMUM_CHAINS);
    assertThat(misordered)
        .as(
            "Chain the layers innermost first: %s (hkj-book/src/resilience/combined.md, The Correct"
                + " Order). The breaker may follow the retry only with a comment that says \"%s\""
                + " followed by why (combined.md#breaker-outside-the-retry).",
            String.join(", ", LAYERS), DEVIATION)
        .isEmpty();
  }

  @Nested
  @DisplayName("the check itself")
  class TheCheck {

    @Test
    @DisplayName("finds a chain whose breaker sits outside its retry")
    void findsAReversedChain() {
      Reading reading =
          readSource(
              "var p = Path.io(() -> call())\n"
                  + "    .withRetry(policy)\n"
                  + "    .withCircuitBreaker(breaker);\n",
              "probe",
              1);

      assertThat(reading.chains()).isEqualTo(1);
      assertThat(reading.misordered())
          .singleElement()
          .satisfies(
              m -> {
                assertThat(m.line()).isEqualTo(1);
                assertThat(m.layers()).containsExactly("withRetry", "withCircuitBreaker");
              });
    }

    @Test
    @DisplayName("passes the order, and the breaker after the retry once a comment names it")
    void passesTheOrderAndTheNamedDeviation() {
      String canonical =
          "var p = Path.io(() -> call())\n"
              + "    .withCircuitBreaker(breaker).withRetry(policy)\n"
              + "    .withBulkhead(bulkhead).withTimeout(Duration.ofSeconds(2));\n";
      String above =
          "// Breaker outside the retry: the open-circuit Left is one the retry selects.\n"
              + "return race.withRetry(retryOn, policy).withCircuitBreaker(breaker, onOpen);\n";
      String trailing =
          "return race.withRetry(retryOn, policy).withCircuitBreaker(b); // breaker outside the"
              + " retry: two short attempts\n";

      String wrappedDeclaration =
          "// The breaker sits outside: breaker outside the retry, as the open-circuit Left is\n"
              + "// one the retry selects.\n"
              + "VResultPath<OrderError, Reservation> reserved =\n"
              + "    race.withRetry(retryOn, policy).withCircuitBreaker(breaker, onOpen);\n";
      String wrappedWords =
          "// breaker outside\n// the retry: two short attempts\n"
              + "var p = path.withRetry(r).withCircuitBreaker(c);\n";
      String afterTheEnclosingCall =
          "return Path.vresult(\n"
              + "    Path.vtask(() -> call())\n"
              + "        .withRetry(r)\n"
              + "        .withCircuitBreaker(c)\n"
              + "        .run()); // breaker outside the retry: two short attempts\n";

      for (String source :
          List.of(
              canonical,
              above,
              trailing,
              wrappedDeclaration,
              wrappedWords,
              afterTheEnclosingCall)) {
        Reading reading = readSource(source, "probe", 1);
        assertThat(reading.chains()).as(source).isEqualTo(1);
        assertThat(reading.misordered()).as(source).isEmpty();
      }
    }

    @Test
    @DisplayName("excuses only the breaker straight after the retry, and only by its own comment")
    void theCommentExcusesOnlyTheBreakerAfterTheRetry() {
      String why = "// breaker outside the retry: two short attempts\n";
      String timeoutInside =
          why + "var p = path.withTimeout(d).withRetry(policy).withCircuitBreaker(breaker);\n";
      String noRetry = why + "var p = path.withBulkhead(b).withCircuitBreaker(cb);\n";
      String outsideTheTimeout =
          why + "var p = path.withRetry(r).withTimeout(d).withCircuitBreaker(cb);\n";
      String outsideTwoRetries =
          why + "var p = path.withRetry(r).withRetry(s).withCircuitBreaker(cb);\n";
      String commentInALambda =
          "var p = Path.vtask(() -> {\n"
              + "      // breaker outside the retry: two short attempts\n"
              + "      return inner.run();\n"
              + "    }).withRetry(r).withCircuitBreaker(c);\n";

      assertThat(readSource(timeoutInside, "probe", 1).misordered()).hasSize(1);
      assertThat(readSource(noRetry, "probe", 1).misordered()).hasSize(1);
      assertThat(readSource(outsideTheTimeout, "probe", 1).misordered()).hasSize(1);
      assertThat(readSource(outsideTwoRetries, "probe", 1).misordered()).hasSize(1);
      assertThat(readSource(commentInALambda, "probe", 1).misordered()).hasSize(1);
    }

    @Test
    @DisplayName("takes the deviation only from a comment that says why, not from a string")
    void takesTheDeviationOnlyFromACommentThatSaysWhy() {
      String noReason =
          "// breaker outside the retry\nvar p = path.withRetry(r).withCircuitBreaker(c);\n";
      String noReasonTrailing =
          "var p = path.withRetry(r).withCircuitBreaker(c); // Breaker outside the retry.\n";
      String aString =
          "return tag(io.withRetry(r).withCircuitBreaker(b), \"breaker outside the retry: two\");\n";
      String aStringAndAComment =
          "return tag(io.withRetry(r).withCircuitBreaker(b), \"x\"); // breaker outside the retry:"
              + " two short attempts\n";

      assertThat(readSource(noReason, "probe", 1).misordered()).hasSize(1);
      assertThat(readSource(noReasonTrailing, "probe", 1).misordered()).hasSize(1);
      assertThat(readSource(aString, "probe", 1).misordered()).hasSize(1);
      assertThat(readSource(aStringAndAComment, "probe", 1).misordered()).isEmpty();
    }

    @Test
    @DisplayName("reads a builder chain, and counts a second retry or timeout as a layer")
    void readsBuildersAndRepeatedLayers() {
      String builder = "var c = Resilience.<R>builder(task).withTimeout(d).withRetry(p).build();\n";
      String secondRetry = "var p = path.withRetry(r).withBulkhead(b).withRetry(r2);\n";
      String inlinePolicyBuilder =
          "var p = Path.io(() -> call()).withTimeout(d)"
              + ".withRetry(RetryPolicy.builder().maxAttempts(3).build());\n";

      assertThat(readSource(builder, "probe", 1).misordered()).hasSize(1);
      assertThat(readSource(secondRetry, "probe", 1).misordered()).hasSize(1);
      assertThat(readSource(inlinePolicyBuilder, "probe", 1).misordered()).hasSize(1);
    }

    @Test
    @DisplayName("reads neither static combinators, a repeated guard nor a comment")
    void skipsWhatIsNotAFluentLayer() {
      String source =
          "var a = EitherPath.withRetry(() -> EitherPath.withCircuitBreaker(step, b), policy);\n"
              + "var g = EitherPath.withTimeout(step, d, f).withRetry(policy);\n"
              + "var e = io.withBulkhead(b).withTimeout(d).withBulkhead(b);\n"
              + "var f = io.withCircuitBreaker(b).withRetry(p).withCircuitBreaker(b);\n"
              + "// io.withTimeout(d).withCircuitBreaker(b);\n"
              + "String s = \"x.withTimeout(d).withCircuitBreaker(b)\";\n";

      assertThat(readSource(source, "probe", 1).misordered()).isEmpty();
    }

    @Test
    @DisplayName("reads the Java fences of a page, with the page's line numbers")
    void readsJavaFences() {
      String page =
          "# Page\n\n```java\nvar p = io.withTimeout(d)\n    .withRetry(policy);\n```\n\n"
              + "~~~java\nio.withTimeout(d).retry(3, d);\n~~~\n\n"
              + "```text\nio.withTimeout(d).withRetry(policy)\n```\n";

      assertThat(readPage(page, "probe.md").misordered())
          .extracting(Misordered::line)
          .containsExactly(4, 9);
    }

    @Test
    @DisplayName("reads no fence written inside another, but reads the fences in an admonition")
    void readsNoFenceInsideAnother() {
      String page =
          "````text\n```java\nio.withTimeout(d).withRetry(p);\n```\n````\n\n"
              + "~~~admonish tip\n```java\nio.withTimeout(d).withRetry(p);\n```\n~~~\n\n"
              + "```java\nio.withTimeout(d).withRetry(p);\n```\n";

      assertThat(readPage(page, "probe.md").misordered())
          .extracting(Misordered::line)
          .containsExactly(9, 14);
    }

    @Test
    @DisplayName("closes a fence only on a line that holds its marker alone, as Markdown does")
    void closesAFenceOnlyOnItsMarker() {
      String page =
          "```java\n"
              + "String doc = \"\"\"\n"
              + "    ```example\n"
              + "    \"\"\";\n"
              + "var p = io.withTimeout(d).withRetry(policy);\n"
              + "````\n"
              + "\n"
              + "````java\n"
              + "io.withTimeout(d).withRetry(policy);\n"
              + "```\n"
              + "io.withTimeout(d).withRetry(policy);\n"
              + "````\n";

      assertThat(readPage(page, "probe.md").misordered())
          .extracting(Misordered::line)
          .containsExactly(5, 9, 11);
    }

    @Test
    @DisplayName("counts a breaker or a bulkhead given a different guard as a layer of its own")
    void countsADifferentGuardAsALayer() {
      String breakers =
          "var p = io.withCircuitBreaker(inner).withTimeout(d).withCircuitBreaker(outer);\n";
      String bulkheads = "var p = io.withBulkhead(inner).withTimeout(d).withBulkhead(outer);\n";
      String sameGuardWithAHandler =
          "var p = vr.withCircuitBreaker(b, onOpen).withRetry(r).withCircuitBreaker(b, onOpen);\n";

      assertThat(readSource(breakers, "probe", 1).misordered())
          .singleElement()
          .satisfies(
              m ->
                  assertThat(m.layers())
                      .containsExactly("withCircuitBreaker", "withTimeout", "withCircuitBreaker"));
      assertThat(readSource(bulkheads, "probe", 1).misordered()).hasSize(1);
      assertThat(readSource(sameGuardWithAHandler, "probe", 1).misordered()).isEmpty();
    }

    @Test
    @DisplayName("reads one chain through grouping parentheses, and keeps a call's arguments apart")
    void readsThroughGroupingParentheses() {
      String grouped = "var p = (io.withTimeout(d)).withRetry(policy);\n";
      String argument = "var p = wrap(io.withTimeout(d)).withRetry(policy);\n";
      String groupedDeviation =
          "var p = (path.withRetry(r)).withCircuitBreaker(c); // breaker outside the retry: why\n";
      String commentInTheCall =
          "var p = (path.withRetry(r)).withCircuitBreaker(/* breaker outside the retry: why */ c);\n";

      assertThat(readSource(grouped, "probe", 1).misordered())
          .singleElement()
          .satisfies(m -> assertThat(m.layers()).containsExactly("withTimeout", "withRetry"));
      Reading separate = readSource(argument, "probe", 1);
      assertThat(separate.chains()).as("two chains of one layer each").isZero();
      assertThat(separate.misordered()).isEmpty();
      assertThat(readSource(groupedDeviation, "probe", 1).misordered()).isEmpty();
      assertThat(readSource(commentInTheCall, "probe", 1).misordered()).hasSize(1);
    }

    @Test
    @DisplayName("reads past a text block whose text holds an escaped delimiter")
    void readsPastAnEscapedTextBlockDelimiter() {
      String source =
          "String s = \"\"\"\n"
              + "    \\\"\"\"\n"
              + "    io.withTimeout(d).withRetry(p)\n"
              + "    \"\"\";\n"
              + "var p = io.withTimeout(d).withRetry(policy);\n";

      assertThat(readSource(source, "probe", 1).misordered())
          .extracting(Misordered::line)
          .containsExactly(5);
    }
  }

  // ---------------------------------------------------------------------------------------------

  /** Reads the Java fences of a Markdown page. */
  static Reading readPage(String page, String where) {
    List<String> lines = page.lines().toList();
    int chains = 0;
    List<Misordered> misordered = new ArrayList<>();
    // The marker of the admonish fence these lines are in, whose body is Markdown; empty outside
    // one
    String admonition = "";
    for (int i = 0; i < lines.size(); i++) {
      String line = lines.get(i);
      if (!admonition.isEmpty() && closesFence(line, admonition)) {
        admonition = "";
        continue;
      }
      Matcher fence = FENCE.matcher(line);
      if (!fence.matches()) {
        continue;
      }
      String marker = fence.group(1);
      if (admonition.isEmpty() && ADMONISH_INFO.matcher(fence.group(2)).matches()) {
        admonition = marker;
        continue;
      }
      // Every other fence is read to its end, so a fence written inside it is only its text
      int first = i + 1;
      StringBuilder body = new StringBuilder();
      int j = first;
      while (j < lines.size() && !closesFence(lines.get(j), marker)) {
        body.append(lines.get(j)).append('\n');
        j++;
      }
      if (JAVA_INFO.matcher(fence.group(2)).matches()) {
        Reading reading = readSource(body.toString(), where, first + 1);
        chains += reading.chains();
        misordered.addAll(reading.misordered());
      }
      i = j;
    }
    return new Reading(chains, misordered);
  }

  /**
   * Whether {@code line} closes the fence {@code marker} opened: a run of the same character, at
   * least as long as the opening run, with nothing but space around it.
   */
  private static boolean closesFence(String line, String marker) {
    String stripped = line.strip();
    int run = 0;
    while (run < stripped.length() && stripped.charAt(run) == marker.charAt(0)) {
      run++;
    }
    return run == stripped.length() && run >= marker.length();
  }

  /** A resilience call in a chain, with its first argument, the guard for a breaker or bulkhead. */
  private record Call(String name, String guard) {}

  /** Reads Java source, whose first line is line {@code firstLine} of {@code where}. */
  static Reading readSource(String source, String where, int firstLine) {
    String code = blankCommentsAndLiterals(source);
    String notes = commentsOnly(source);
    Map<Integer, List<Call>> chainsByStart = new LinkedHashMap<>();
    Map<Integer, Integer> lastCallEnd = new HashMap<>();
    Matcher call = CALL.matcher(code);
    while (call.find()) {
      int dot = call.start();
      int start = chainStart(code, dot);
      if (isStatic(code, dot, start)) {
        continue;
      }
      int open = call.end() - 1;
      chainsByStart
          .computeIfAbsent(start, s -> new ArrayList<>())
          .add(new Call(call.group(1), firstArgument(code, open)));
      lastCallEnd.put(start, closing(code, open) + 1);
    }

    int chains = 0;
    List<Misordered> misordered = new ArrayList<>();
    for (Map.Entry<Integer, List<Call>> chain : chainsByStart.entrySet()) {
      int start = chain.getKey();
      int end = chainEnd(code, lastCallEnd.get(start));
      List<String> layers = layersOf(chain.getValue());
      if (layers.size() < 2) {
        continue;
      }
      chains++;
      if (inOrder(layers) || namedDeviation(layers, source, code, notes, start, end)) {
        continue;
      }
      int line = firstLine + (int) code.substring(0, start).chars().filter(c -> c == '\n').count();
      misordered.add(new Misordered(where, line, layers));
    }
    return new Reading(chains, misordered);
  }

  /**
   * The chain's layers: every call, bar a breaker or a bulkhead given the same guard again later in
   * the chain.
   */
  private static List<String> layersOf(List<Call> calls) {
    List<String> layers = new ArrayList<>();
    Set<String> guards = new HashSet<>();
    for (Call call : calls) {
      int rank = RANK.get(call.name());
      boolean guard = rank == 0 || rank == 2;
      if (!guard || guards.add(rank + " " + call.guard())) {
        layers.add(call.name());
      }
    }
    return layers;
  }

  /** The first argument of the call whose list opens at {@code open}, without its spaces. */
  private static String firstArgument(String code, int open) {
    int depth = 0;
    int end = open + 1;
    for (; end < code.length(); end++) {
      char c = code.charAt(end);
      if (c == '(' || c == '[' || c == '{') {
        depth++;
      } else if (depth > 0 && (c == ')' || c == ']' || c == '}')) {
        depth--;
      } else if (depth == 0 && (c == ',' || c == ')')) {
        break;
      }
    }
    return code.substring(open + 1, end).replaceAll("\\s+", "");
  }

  private static boolean inOrder(List<String> layers) {
    for (int i = 1; i < layers.size(); i++) {
      if (RANK.get(layers.get(i - 1)) > RANK.get(layers.get(i))) {
        return false;
      }
    }
    return true;
  }

  /**
   * Whether the only inversion is the breaker straight after the retry, one layer out of its place,
   * and a comment names it and says why: a comment in the chain itself, not inside one of its
   * calls, on the line the chain ends on, or in the comment lines just above the statement it
   * belongs to. The words may wrap across lines; {@code notes} is the source with all but its
   * comments blanked.
   */
  private static boolean namedDeviation(
      List<String> layers, String source, String code, String notes, int start, int end) {
    int breaker = layers.indexOf("withCircuitBreaker");
    if (breaker < 1 || RANK.get(layers.get(breaker - 1)) != 1) {
      return false;
    }
    List<String> inPlace = new ArrayList<>(layers);
    Collections.swap(inPlace, breaker - 1, breaker);
    if (!inOrder(inPlace)) {
      return false;
    }
    StringBuilder comments = new StringBuilder();
    int statement =
        Math.max(
            code.lastIndexOf(';', start - 1),
            Math.max(code.lastIndexOf('{', start - 1), code.lastIndexOf('}', start - 1)));
    int from = source.lastIndexOf('\n', skipSpace(code, statement + 1) - 1) + 1;
    while (from > 0) {
      int previous = source.lastIndexOf('\n', from - 2) + 1;
      String line = source.substring(previous, from - 1).strip();
      if (!(line.startsWith("//") || line.startsWith("*") || line.startsWith("/*"))) {
        break;
      }
      comments.insert(0, line + '\n');
      from = previous;
    }
    int lineEnd = source.indexOf('\n', end);
    lineEnd = lineEnd < 0 ? source.length() : lineEnd;
    // A chain may start inside parentheses that group it, or inside a call it is an argument of,
    // so the chain's own level is the lowest depth reached so far.
    int depth = 0;
    int level = 0;
    for (int i = start; i < lineEnd; i++) {
      char c = code.charAt(i);
      if (c == '(') {
        depth++;
      } else if (c == ')') {
        level = Math.min(level, --depth);
      } else if (depth == level) {
        comments.append(notes.charAt(i));
      }
    }
    String words = comments.toString().toLowerCase(Locale.ROOT).replaceAll("[\\s/*]+", " ");
    int named = words.indexOf(DEVIATION);
    return named >= 0
        && words.substring(named + DEVIATION.length()).chars().anyMatch(Character::isLetter);
  }

  /** Whether the call at {@code dot} is made on a type name, as a static combinator is. */
  private static boolean isStatic(String code, int dot, int start) {
    int before = skipSpaceBack(code, dot - 1);
    if (before < 0 || !Character.isJavaIdentifierPart(code.charAt(before))) {
      return false;
    }
    int from = identifierStart(code, before);
    String receiver = code.substring(from, before + 1);
    return from == start
        && Character.isUpperCase(receiver.charAt(0))
        && !receiver.equals(receiver.toUpperCase(Locale.ROOT));
  }

  /**
   * Where the chain that the call at {@code dot} belongs to starts: walk back over calls, type
   * arguments and names joined by dots, and into parentheses that only group, so that {@code
   * (io.withTimeout(d)).withRetry(p)} is one chain, as it is without them.
   */
  private static int chainStart(String code, int dot) {
    int i = dot;
    while (true) {
      int j = skipSpaceBack(code, i - 1);
      if (j < 0) {
        return i;
      }
      if (code.charAt(j) == ')') {
        int open = opening(code, j);
        int k = skipSpaceBack(code, open - 1);
        if (k < 0 || !Character.isJavaIdentifierPart(code.charAt(k))) {
          return chainStart(code, j);
        }
        j = k;
      }
      if (!Character.isJavaIdentifierPart(code.charAt(j))) {
        return j + 1;
      }
      int name = identifierStart(code, j);
      int k = skipSpaceBack(code, name - 1);
      if (k > 0 && code.charAt(k) == '>' && code.charAt(k - 1) != '-') {
        k = skipSpaceBack(code, openingAngle(code, k) - 1);
      }
      if (k < 0 || code.charAt(k) != '.') {
        return name;
      }
      i = k;
    }
  }

  /** Where the chain whose last resilience call ends at {@code from} ends. */
  private static int chainEnd(String code, int from) {
    int i = from;
    while (true) {
      int j = skipSpace(code, i);
      if (j >= code.length() || code.charAt(j) != '.') {
        return i;
      }
      int k = skipSpace(code, j + 1);
      while (k < code.length() && Character.isJavaIdentifierPart(code.charAt(k))) {
        k++;
      }
      k = skipSpace(code, k);
      if (k >= code.length() || code.charAt(k) != '(') {
        return k;
      }
      i = closing(code, k) + 1;
    }
  }

  private static int identifierStart(String code, int last) {
    int i = last;
    while (i > 0 && Character.isJavaIdentifierPart(code.charAt(i - 1))) {
      i--;
    }
    return i;
  }

  private static int skipSpaceBack(String code, int i) {
    while (i >= 0 && Character.isWhitespace(code.charAt(i))) {
      i--;
    }
    return i;
  }

  private static int skipSpace(String code, int i) {
    while (i < code.length() && Character.isWhitespace(code.charAt(i))) {
      i++;
    }
    return i;
  }

  private static int opening(String code, int close) {
    int depth = 0;
    for (int i = close; i >= 0; i--) {
      char c = code.charAt(i);
      if (c == ')') {
        depth++;
      } else if (c == '(' && --depth == 0) {
        return i;
      }
    }
    return 0;
  }

  private static int openingAngle(String code, int close) {
    int depth = 0;
    for (int i = close; i >= 0; i--) {
      char c = code.charAt(i);
      if (c == '>') {
        depth++;
      } else if (c == '<' && --depth == 0) {
        return i;
      }
    }
    return 0;
  }

  private static int closing(String code, int open) {
    int depth = 0;
    for (int i = open; i < code.length(); i++) {
      char c = code.charAt(i);
      if (c == '(') {
        depth++;
      } else if (c == ')' && --depth == 0) {
        return i;
      }
    }
    return code.length() - 1;
  }

  /**
   * The source with every comment, string, text block and character literal replaced by spaces,
   * line breaks kept, so positions and line numbers still match the source.
   */
  /** The source with its comments and literals blanked: the code alone. */
  private static String blankCommentsAndLiterals(String source) {
    return blank(source, false);
  }

  /** The source with all but its comments blanked. */
  private static String commentsOnly(String source) {
    return blank(source, true);
  }

  /**
   * The source with its literals blanked, and its comments or else its code. A blanked character
   * other than a line break becomes a space, so every offset and line number stays.
   */
  private static String blank(String source, boolean keepComments) {
    char[] out = source.toCharArray();
    int i = 0;
    int n = out.length;
    while (i < n) {
      char c = source.charAt(i);
      char next = i + 1 < n ? source.charAt(i + 1) : '\0';
      int end;
      boolean comment = c == '/' && (next == '/' || next == '*');
      if (c == '/' && next == '/') {
        end = source.indexOf('\n', i);
        end = end < 0 ? n : end;
      } else if (c == '/' && next == '*') {
        end = source.indexOf("*/", i + 2);
        end = end < 0 ? n : end + 2;
      } else if (source.startsWith("\"\"\"", i)) {
        end = i + 3;
        while (end < n && !source.startsWith("\"\"\"", end)) {
          end += source.charAt(end) == '\\' ? 2 : 1;
        }
        end = Math.min(n, end + 3);
      } else if (c == '"' || c == '\'') {
        end = i + 1;
        while (end < n && source.charAt(end) != c && source.charAt(end) != '\n') {
          end += source.charAt(end) == '\\' ? 2 : 1;
        }
        end = Math.min(n, end + 1);
      } else {
        if (keepComments && out[i] != '\n') {
          out[i] = ' ';
        }
        i++;
        continue;
      }
      if (!(comment && keepComments)) {
        for (int k = i; k < end; k++) {
          if (out[k] != '\n') {
            out[k] = ' ';
          }
        }
      }
      i = end;
    }
    return new String(out);
  }

  private static List<Path> roots() {
    return List.of(
        Path.of(required("hkj.book.dir")),
        Path.of(required("hkj.skills.dir")),
        Path.of(required("hkj.tutorials.dir")),
        Path.of(required("hkj.example.root.dir")));
  }

  private static List<Path> files(Path root) {
    try (Stream<Path> files = Files.walk(root)) {
      return files
          .filter(p -> p.toString().endsWith(".md") || p.toString().endsWith(".java"))
          .sorted()
          .toList();
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  private static String read(Path file) {
    try {
      return Files.readString(file);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  private static String required(String property) {
    String value = System.getProperty(property);
    if (value == null) {
      throw new IllegalStateException(
          "System property '%s' is not set. Run this via Gradle: `gradle :hkj-examples:bookVerify`."
              .formatted(property));
    }
    return value;
  }
}
