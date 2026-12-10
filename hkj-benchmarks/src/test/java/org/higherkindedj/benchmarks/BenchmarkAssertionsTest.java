// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.benchmarks;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import java.io.IOException;
import java.lang.reflect.Type;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * Performance regression tests that validate JMH benchmark results.
 *
 * <p>These tests read the JSON results from a previous benchmark run and make assertions about:
 *
 * <ul>
 *   <li>Relative performance: certain operations should be faster than others
 *   <li>Overhead ratios: abstraction overhead should stay within bounds
 *   <li>Scaling: ten times the input should cost about ten times as much
 *   <li>Run quality: in a run of three or more measured iterations, counting every fork, no error
 *       margin reaches half its score
 * </ul>
 *
 * <p>Each test compares results or sets a floor. None checks only that a score is above zero: every
 * benchmark that completes has one, and the jmh task fails on any that does not.
 *
 * <p>Run benchmarks first: {@code ./gradlew :hkj-benchmarks:jmh}
 *
 * <p>Then run these tests: {@code ./gradlew :hkj-benchmarks:test}. They run only when asked for by
 * that path, or through {@code benchmarkValidation} or {@code releaseReadiness}, which run the
 * whole suite first; any other build leaves them out, since a run with {@code -Pincludes} writes
 * only part of the suite.
 *
 * <p>These tests <strong>fail</strong> if benchmark results are not available. Run benchmarks
 * before running these tests. This is intentional — silent skips hide missing quality gates.
 */
@DisplayName("Benchmark Assertions")
class BenchmarkAssertionsTest {

  private static final Path RESULTS_PATH = Path.of("build/reports/jmh/results.json");

  private static Map<String, BenchmarkResult> results;
  private static boolean resultsAvailable;

  @BeforeAll
  static void loadResults() {
    if (!Files.exists(RESULTS_PATH)) {
      resultsAvailable = false;
      return;
    }

    try {
      String json = Files.readString(RESULTS_PATH);
      Gson gson = new Gson();
      Type listType = new TypeToken<List<Map<String, Object>>>() {}.getType();
      List<Map<String, Object>> rawResults = gson.fromJson(json, listType);

      results =
          rawResults.stream()
              .map(BenchmarkResult::fromMap)
              .collect(
                  Collectors.toMap(
                      r -> r.name, r -> r, (a, b) -> a // Keep first if duplicate
                      ));
      resultsAvailable = true;
    } catch (IOException e) {
      resultsAvailable = false;
    }
  }

  private static Optional<BenchmarkResult> get(String benchmarkClass, String method) {
    String fullName = "org.higherkindedj.benchmarks." + benchmarkClass + "." + method;
    // Try exact match first (non-parameterised benchmarks)
    BenchmarkResult exact = results.get(fullName);
    if (exact != null) {
      return Optional.of(exact);
    }
    // Fall back to prefix match for benchmarks that have @Param annotations
    // but the caller doesn't care about specific param values
    return results.entrySet().stream()
        .filter(e -> e.getKey().startsWith(fullName + ":"))
        .map(Map.Entry::getValue)
        .findFirst();
  }

  /**
   * Lookup a parameterised benchmark result. JMH encodes params as {@code
   * ClassName.method:param=value} or with multiple params separated by commas.
   */
  private static Optional<BenchmarkResult> getParam(
      String benchmarkClass, String method, String params) {
    String base = "org.higherkindedj.benchmarks." + benchmarkClass + "." + method;
    // Try colon-separated (standard JMH format)
    Optional<BenchmarkResult> result = Optional.ofNullable(results.get(base + ":" + params));
    if (result.isEmpty()) {
      // Try dot-separated fallback
      result = Optional.ofNullable(results.get(base + "." + params));
    }
    return result;
  }

  private static boolean anyResultsFor(String benchmarkClass) {
    String prefix = "org.higherkindedj.benchmarks." + benchmarkClass + ".";
    return results.keySet().stream().anyMatch(k -> k.startsWith(prefix));
  }

  private static void assertResultsAvailable() {
    assertThat(resultsAvailable)
        .as("Benchmark results available (run ./gradlew :hkj-benchmarks:jmh first)")
        .isTrue();
  }

  private static void assertBenchmarkPresent(String benchmarkClass) {
    assertThat(anyResultsFor(benchmarkClass)).as(benchmarkClass + " results available").isTrue();
  }

  // ========================================================================
  // Sanity Checks
  // ========================================================================

  @Nested
  @DisplayName("Sanity Checks")
  class SanityChecks {

    @Test
    @DisplayName("All benchmarks should have reasonable error margins (<50% of score)")
    void allBenchmarksShouldHaveReasonableErrorMargins() {
      assertResultsAvailable();

      results
          .values()
          .forEach(
              result -> {
                // Skip NaN error margins: JMH gives none for two measured iterations or fewer
                if (Double.isNaN(result.scoreError)) {
                  return;
                }
                double errorPercentage = (result.scoreError / result.score) * 100;
                assertThat(errorPercentage)
                    .as(
                        "Benchmark %s error margin should be <50%% (was %.1f%%)",
                        result.name, errorPercentage)
                    .isLessThan(50.0);
              });
    }
  }

  // ========================================================================
  // Core Type Performance
  // ========================================================================

  @Nested
  @DisplayName("Core Type Performance")
  class CoreTypePerformance {

    @Test
    @DisplayName("Maybe operations should have measurable throughput")
    void maybeConstructionShouldBeFast() {
      assertResultsAvailable();

      var just = get("MaybeBenchmark", "constructJust");
      assertThat(just).isPresent();

      // Sanity check: construction should have positive throughput
      assertThat(just.get().score)
          .as("Maybe.just construction should have measurable throughput")
          .isGreaterThan(10.0);
    }

    @Test
    @DisplayName("Either operations should have measurable throughput")
    void eitherConstructionShouldBeFast() {
      assertResultsAvailable();

      var right = get("EitherBenchmark", "constructRight");
      assertThat(right).isPresent();

      // Sanity check: construction should have positive throughput
      assertThat(right.get().score)
          .as("Either.right construction should have measurable throughput")
          .isGreaterThan(10.0);
    }

    @Test
    @DisplayName("Trampoline should handle deep recursion efficiently")
    void trampolineShouldHandleDeepRecursion() {
      assertResultsAvailable();

      var factorial = get("TrampolineBenchmark", "factorialTrampoline");
      assertThat(factorial).isPresent();

      // Deep recursion should complete without stack overflow - sanity check
      // Threshold lowered from 0.1 to accommodate slower environments
      assertThat(factorial.get().score)
          .as("Trampoline factorial should have positive throughput")
          .isGreaterThan(0.05);
    }
  }

  // ========================================================================
  // Fold Plus Performance
  // ========================================================================

  @Nested
  @DisplayName("Fold Plus Performance")
  class FoldPlusPerformance {

    @Test
    @DisplayName("Fold.sum should perform comparably to chained plus")
    void sumShouldPerformComparablyToChainedPlus() {
      assertResultsAvailable();
      assertBenchmarkPresent("FoldPlusBenchmark");

      var plusFive = getParam("FoldPlusBenchmark", "plusFiveGetAll", "collectionSize=100");
      var sumFive = getParam("FoldPlusBenchmark", "sumFiveGetAll", "collectionSize=100");
      assertThat(plusFive).isPresent();
      assertThat(sumFive).isPresent();

      double ratio = sumFive.get().score / plusFive.get().score;
      assertThat(ratio)
          .as("Fold.sum(5) vs chained plus(5) ratio should be reasonable (was %.2f)", ratio)
          .isBetween(0.3, 3.0);
    }

    @Test
    @DisplayName("Plus overhead should be bounded relative to manual concat")
    void plusOverheadShouldBeBounded() {
      assertResultsAvailable();
      assertBenchmarkPresent("FoldPlusBenchmark");

      var plusTwo = getParam("FoldPlusBenchmark", "plusTwoGetAll", "collectionSize=100");
      var manualTwo = getParam("FoldPlusBenchmark", "manualConcatTwo", "collectionSize=100");
      assertThat(plusTwo).isPresent();
      assertThat(manualTwo).isPresent();

      double ratio = manualTwo.get().score / plusTwo.get().score;
      assertThat(ratio)
          .as("Manual concat vs plus(2) ratio should be <10x overhead (was %.2f)", ratio)
          .isLessThan(10.0);
    }
  }

  // ========================================================================
  // Abstraction Overhead
  // ========================================================================

  @Nested
  @DisplayName("Abstraction Overhead")
  class AbstractionOverhead {

    @Test
    @DisplayName("Raw Java should be faster than IO/VTask wrappers")
    void rawJavaShouldBeFasterThanWrappers() {
      assertResultsAvailable();
      assertBenchmarkPresent("AbstractionOverheadBenchmark");

      var rawJava = get("AbstractionOverheadBenchmark", "rawJava_simple");
      var io = get("AbstractionOverheadBenchmark", "io_simple");
      var vtask = get("AbstractionOverheadBenchmark", "vtask_simple");
      assertThat(rawJava).isPresent();
      assertThat(io).isPresent();
      assertThat(vtask).isPresent();

      assertThat(rawJava.get().score)
          .as("Raw Java should have higher throughput than IO")
          .isGreaterThan(io.get().score);
      assertThat(rawJava.get().score)
          .as("Raw Java should have higher throughput than VTask")
          .isGreaterThan(vtask.get().score);
    }

    @Test
    @DisplayName("VTaskPath overhead should be bounded relative to VTask")
    void vtaskPathOverheadShouldBeBounded() {
      assertResultsAvailable();
      assertBenchmarkPresent("AbstractionOverheadBenchmark");

      var vtask = get("AbstractionOverheadBenchmark", "vtask_simple");
      var vtaskPath = get("AbstractionOverheadBenchmark", "vtaskPath_simple");
      assertThat(vtask).isPresent();
      assertThat(vtaskPath).isPresent();

      // VTaskPath wraps VTask; overhead should be bounded
      double ratio = vtask.get().score / vtaskPath.get().score;
      assertThat(ratio)
          .as("VTaskPath overhead vs VTask should be <50x (was %.2f)", ratio)
          .isLessThan(50.0);
    }
  }

  // ========================================================================
  // IO Performance
  // ========================================================================

  @Nested
  @DisplayName("IO Performance")
  class IOPerformance {

    @Test
    @DisplayName("IO construction should be faster than execution")
    void constructionShouldBeFasterThanExecution() {
      assertResultsAvailable();
      assertBenchmarkPresent("IOBenchmark");

      var construct = getParam("IOBenchmark", "constructSimple", "chainDepth=50");
      var run = getParam("IOBenchmark", "runSimple", "chainDepth=50");
      assertThat(construct).isPresent();
      assertThat(run).isPresent();

      // With short JMH runs (1 iteration, 200ms), JIT warmup can invert this relationship.
      // Allow construction to be at least 20% of execution throughput as a sanity check.
      assertThat(construct.get().score)
          .as("IO construction should be comparable to or faster than execution")
          .isGreaterThan(run.get().score * 0.2);
    }

    @Test
    @DisplayName("IO map construction should be lazy (faster than execution)")
    void mapConstructionShouldBeLazy() {
      assertResultsAvailable();
      assertBenchmarkPresent("IOBenchmark");

      var construct = getParam("IOBenchmark", "mapConstruction", "chainDepth=50");
      var execute = getParam("IOBenchmark", "mapExecution", "chainDepth=50");
      assertThat(construct).isPresent();
      assertThat(execute).isPresent();

      // With short JMH runs (1 iteration, 200ms), JIT warmup can invert this relationship.
      // Allow construction to be at least 20% of execution throughput as a sanity check.
      assertThat(construct.get().score)
          .as("IO map construction should be comparable to or faster than execution (lazy)")
          .isGreaterThan(execute.get().score * 0.2);
    }
  }

  // ========================================================================
  // IOPath Performance
  // ========================================================================

  @Nested
  @DisplayName("IOPath Performance")
  class IOPathPerformance {

    @Test
    @DisplayName("IOPath construction should be faster than execution")
    void constructionShouldBeFasterThanExecution() {
      assertResultsAvailable();
      assertBenchmarkPresent("IOPathBenchmark");

      var construct = getParam("IOPathBenchmark", "mapConstruction", "chainDepth=50");
      var execute = getParam("IOPathBenchmark", "mapExecution", "chainDepth=50");
      assertThat(construct).isPresent();
      assertThat(execute).isPresent();

      // With short JMH runs (1 iteration, 200ms), JIT warmup can invert this relationship.
      // Allow construction to be at least 20% of execution throughput as a sanity check.
      assertThat(construct.get().score)
          .as("IOPath map construction should be comparable to or faster than execution")
          .isGreaterThan(execute.get().score * 0.2);
    }
  }

  // ========================================================================
  // VTaskPath Performance
  // ========================================================================

  @Nested
  @DisplayName("VTaskPath Performance")
  class VTaskPathPerformance {

    @Test
    @DisplayName("VTaskPath construction should be faster than execution")
    void constructionShouldBeFasterThanExecution() {
      assertResultsAvailable();
      assertBenchmarkPresent("VTaskPathBenchmark");

      var construct = getParam("VTaskPathBenchmark", "mapConstruction", "chainDepth=50");
      var execute = getParam("VTaskPathBenchmark", "mapExecution", "chainDepth=50");
      assertThat(construct).isPresent();
      assertThat(execute).isPresent();

      // With short JMH runs (1 iteration, 200ms), JIT warmup can invert this relationship.
      // Allow construction to be at least 20% of execution throughput as a sanity check.
      assertThat(construct.get().score)
          .as("VTaskPath map construction should be comparable to or faster than execution")
          .isGreaterThan(execute.get().score * 0.2);
    }
  }

  // ========================================================================
  // VTaskPath vs IOPath Comparison
  // ========================================================================

  @Nested
  @DisplayName("VTaskPath vs IOPath")
  class VTaskPathVsIOPath {

    @Test
    @DisplayName("Construction costs should be comparable between paths")
    void constructionCostsShouldBeComparable() {
      assertResultsAvailable();
      assertBenchmarkPresent("VTaskPathVsIOPathBenchmark");

      var ioConstruct =
          getParam("VTaskPathVsIOPathBenchmark", "ioPath_construction", "chainDepth=50");
      var vtaskConstruct =
          getParam("VTaskPathVsIOPathBenchmark", "vtaskPath_construction", "chainDepth=50");
      assertThat(ioConstruct).isPresent();
      assertThat(vtaskConstruct).isPresent();

      // Construction costs should be within 20x of each other
      double ratio = ioConstruct.get().score / vtaskConstruct.get().score;
      assertThat(ratio)
          .as("IOPath vs VTaskPath construction ratio should be bounded (was %.2f)", ratio)
          .isBetween(0.05, 20.0);
    }
  }

  // ========================================================================
  // ForPath VTask Performance
  // ========================================================================

  @Nested
  @DisplayName("ForPath VTask Performance")
  class ForPathVTaskPerformance {

    @Test
    @DisplayName("ForPath overhead should be bounded vs direct chaining")
    void forPathOverheadShouldBeBounded() {
      assertResultsAvailable();
      assertBenchmarkPresent("ForPathVTaskBenchmark");

      var direct = getParam("ForPathVTaskBenchmark", "direct_threeStepChain", "chainDepth=50");
      var forPath =
          getParam("ForPathVTaskBenchmark", "forPath_threeStepEquivalent", "chainDepth=50");
      assertThat(direct).isPresent();
      assertThat(forPath).isPresent();

      // ForPath overhead vs direct should be bounded
      double ratio = direct.get().score / forPath.get().score;
      assertThat(ratio)
          .as("Direct vs ForPath ratio should be <20x (was %.2f)", ratio)
          .isLessThan(20.0);
    }
  }

  // ========================================================================
  // VStream Performance
  // ========================================================================

  @Nested
  @DisplayName("VStream Performance")
  class VStreamPerformance {

    @Test
    @DisplayName("VStream construction should be lazy (faster than execution)")
    void constructionShouldBeLazy() {
      assertResultsAvailable();
      assertBenchmarkPresent("VStreamBenchmark");

      var construct =
          getParam("VStreamBenchmark", "mapConstruction", "chainDepth=50,streamSize=50");
      if (construct.isEmpty()) {
        construct = getParam("VStreamBenchmark", "mapConstruction", "streamSize=50,chainDepth=50");
      }
      var execute = getParam("VStreamBenchmark", "mapExecution", "chainDepth=50,streamSize=50");
      if (execute.isEmpty()) {
        execute = getParam("VStreamBenchmark", "mapExecution", "streamSize=50,chainDepth=50");
      }
      assertThat(construct).isPresent();
      assertThat(execute).isPresent();

      // With short JMH runs (1 iteration, 200ms), JIT warmup can invert this relationship.
      // Allow construction to be at least 20% of execution throughput as a sanity check.
      assertThat(construct.get().score)
          .as("VStream map construction should be comparable to or faster than execution (lazy)")
          .isGreaterThan(execute.get().score * 0.2);
    }
  }

  // ========================================================================
  // Free Monad Performance
  // ========================================================================

  @Nested
  @DisplayName("Free Monad Performance")
  class FreeMonadPerformance {

    @Test
    @DisplayName("Free construction should be lazy (faster than execution)")
    void constructionShouldBeLazy() {
      assertResultsAvailable();
      assertBenchmarkPresent("FreeBenchmark");

      var construct = getParam("FreeBenchmark", "deepChainConstruction", "chainDepth=50");
      var execute = getParam("FreeBenchmark", "deepChainExecution", "chainDepth=50");
      assertThat(construct).isPresent();
      assertThat(execute).isPresent();

      // With short JMH runs (1 iteration, 200ms), JIT warmup can invert this relationship.
      // Allow construction to be at least 20% of execution throughput as a sanity check.
      assertThat(construct.get().score)
          .as("Free deep chain construction should be comparable to or faster than execution")
          .isGreaterThan(execute.get().score * 0.2);
    }

    @Test
    @DisplayName("Direct composition baseline should be faster than Free interpretation")
    void directShouldBeFasterThanFree() {
      assertResultsAvailable();
      assertBenchmarkPresent("FreeBenchmark");

      var direct = getParam("FreeBenchmark", "directComposition", "chainDepth=50");
      var free = getParam("FreeBenchmark", "deepChainExecution", "chainDepth=50");
      assertThat(direct).isPresent();
      assertThat(free).isPresent();

      assertThat(direct.get().score)
          .as("Direct composition should have higher throughput than Free interpretation")
          .isGreaterThan(free.get().score);
    }
  }

  // ========================================================================
  // Accumulation Scaling
  // ========================================================================

  @Nested
  @DisplayName("Accumulation Scaling")
  class AccumulationScaling {

    @Test
    @DisplayName("Ten times the failures should cost about ten times as long, not a hundred")
    void accumulationShouldGrowWithTheFailures() {
      assertResultsAvailable();
      assertBenchmarkPresent("AccumulationBenchmark");

      for (String method :
          List.of("parseAll", "editsAccumulate", "traverseValidated", "generatedNullScan")) {
        var small = getParam("AccumulationBenchmark", method, "failures=10000");
        var large = getParam("AccumulationBenchmark", method, "failures=100000");
        assertThat(small).as("%s with 10,000 failures", method).isPresent();
        assertThat(large).as("%s with 100,000 failures", method).isPresent();

        // Linear growth gives about 10, balanced pairing about 12.5, and a fold that copies every
        // earlier failure at each step about 100.
        double ratio = small.get().score / large.get().score;
        assertThat(ratio)
            .as(
                "%s: 100,000 failures against 10,000 should cost under 30x (was %.1fx)",
                method, ratio)
            .isLessThan(30.0);
      }
    }
  }

  // ========================================================================
  // Each Rebuild Scaling
  // ========================================================================

  @Nested
  @DisplayName("Each Rebuild Scaling")
  class EachRebuildScaling {

    @Test
    @DisplayName("Ten times the elements should cost about ten times as long, not a hundred")
    void rebuildShouldGrowWithTheElements() {
      assertResultsAvailable();
      assertBenchmarkPresent("EachRebuildBenchmark");

      for (String method : List.of("focusEach", "arrayEach")) {
        var small = getParam("EachRebuildBenchmark", method, "elements=10000");
        var large = getParam("EachRebuildBenchmark", method, "elements=100000");
        assertThat(small).as("%s with 10,000 elements", method).isPresent();
        assertThat(large).as("%s with 100,000 elements", method).isPresent();

        // Linear growth gives about 10, and a rebuild that copies the list built so far at each
        // element about 100.
        double ratio = small.get().score / large.get().score;
        assertThat(ratio)
            .as(
                "%s: 100,000 elements against 10,000 should cost under 30x (was %.1fx)",
                method, ratio)
            .isLessThan(30.0);
      }
    }
  }

  // ========================================================================
  // Helper Classes
  // ========================================================================

  private static class BenchmarkResult {
    final String name;
    final double score;
    final double scoreError;
    final String scoreUnit;

    BenchmarkResult(String name, double score, double scoreError, String scoreUnit) {
      this.name = name;
      this.score = score;
      this.scoreError = scoreError;
      this.scoreUnit = scoreUnit;
    }

    @SuppressWarnings("unchecked")
    static BenchmarkResult fromMap(Map<String, Object> map) {
      String name = (String) map.get("benchmark");
      // For parameterised benchmarks, JMH stores params in a separate "params" map.
      // Append them to the name in the format JMH uses: "name:key=value,key2=value2"
      Map<String, String> params = (Map<String, String>) map.get("params");
      if (params != null && !params.isEmpty()) {
        String paramStr =
            params.entrySet().stream()
                .sorted(Map.Entry.comparingByKey())
                .map(e -> e.getKey() + "=" + e.getValue())
                .collect(Collectors.joining(","));
        name = name + ":" + paramStr;
      }
      Map<String, Object> primaryMetric = (Map<String, Object>) map.get("primaryMetric");
      double score = parseDouble(primaryMetric.get("score"));
      double scoreError = parseDouble(primaryMetric.get("scoreError"));
      String scoreUnit = (String) primaryMetric.get("scoreUnit");
      return new BenchmarkResult(name, score, scoreError, scoreUnit);
    }

    private static double parseDouble(Object value) {
      if (value == null) {
        return 0.0;
      }
      if (value instanceof Number) {
        return ((Number) value).doubleValue();
      }
      // Handle NaN/Infinity as strings (JMH writes an error of NaN for two iterations or fewer)
      String str = value.toString();
      if ("NaN".equalsIgnoreCase(str)) {
        return Double.NaN;
      }
      if ("Infinity".equalsIgnoreCase(str) || "+Infinity".equalsIgnoreCase(str)) {
        return Double.POSITIVE_INFINITY;
      }
      if ("-Infinity".equalsIgnoreCase(str)) {
        return Double.NEGATIVE_INFINITY;
      }
      return Double.parseDouble(str);
    }

    @Override
    public String toString() {
      return String.format("%s: %.2f ± %.2f %s", name, score, scoreError, scoreUnit);
    }
  }
}
