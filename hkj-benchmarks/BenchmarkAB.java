// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.

// Compares JMH benchmarks between a base commit and the working tree: an A/B run. See USAGE
// below, or "Compare Two Commits" in hkj-benchmarks/README.md.
//
// A compact source file, so it runs with the JDK alone: java hkj-benchmarks/BenchmarkAB.java.
// Like every compact source file it imports the java.base module whole; the one import below
// is the only class it needs from another module.

import java.lang.management.ManagementFactory;

static final String USAGE =
    """
    Usage: java hkj-benchmarks/BenchmarkAB.java <base> <benchmarks> [options] [-- <JMH options>]

      <base>        the commit to compare the working tree against, such as main or HEAD~1
      <benchmarks>  a JMH regular expression, found anywhere in a benchmark's full name, such
                    as 'EitherBenchmark|MaybeBenchmark' or '\\.VTaskBenchmark\\.'

    Options:
      --rounds N         how many times each side runs, taking turns (default 4, at least 3);
                         a change counts only when every round of one side beats every round
                         of the other, which more rounds make less likely by chance
      --base-benchmarks  build the base with its own benchmark sources rather than the
                         working tree's
      -- <JMH options>   replace the default JMH options, -f 1 -wi 3 -i 5 -w 300ms -r 300ms;
                         the script adds -prof gc, -foe true, the forks' JVM arguments and
                         the results file itself

    The working tree is the head. Both sides' JMH jars are built, the base's in a temporary
    worktree, and by default from the working tree's benchmark sources, so the two sides run
    the same benchmarks against different library code. The jars then run in turns, base first
    in odd rounds and head first in even ones, with the gc profiler, and the script prints a
    Markdown table: each benchmark's score and bytes per operation on both sides, the change,
    and whether the change is beyond the run-to-run noise. The results stay in
    hkj-benchmarks/build/ab/<time>/.

    Run it on a quiet machine: it prints the load average before it starts. Give HEAD as the
    base, with no uncommitted changes, to see the noise alone. GRADLE, if set, is the command
    that builds both sides; otherwise each tree builds with its own Gradle wrapper.
    """;

static final String DEFAULT_JMH_OPTIONS = "-f 1 -wi 3 -i 5 -w 300ms -r 300ms";

// A change smaller than this counts as noise even when the rounds separate: a different build
// can move code layout, and with it a benchmark, by a percent or so
static final double MIN_CHANGE = 0.02;

// The heap the jmh task gives its forks, in hkj-benchmarks/build.gradle.kts, with the preview flag
// a base revision from before hkj-core dropped preview features still needs
static final String FORK_JVM_ARGS = "-Xms512M -Xmx512M --enable-preview";

static final String PACKAGE_PREFIX = "org.higherkindedj.benchmarks.";

static final boolean WINDOWS = System.getProperty("os.name").toLowerCase().contains("windows");

record Options(
    String base, String benchmarks, int rounds, boolean baseBenchmarks, List<String> jmhOptions) {

  static Options parse(String[] args) {
    var positional = new ArrayList<String>();
    int rounds = 4;
    boolean baseBenchmarks = false;
    List<String> jmhOptions = List.of(DEFAULT_JMH_OPTIONS.split(" "));
    for (int i = 0; i < args.length; i++) {
      String arg = args[i];
      if (arg.equals("--")) {
        jmhOptions = List.of(args).subList(i + 1, args.length);
        break;
      } else if (arg.equals("--rounds")) {
        if (i + 1 == args.length) {
          throw new IllegalArgumentException("--rounds needs a number");
        }
        rounds = wholeNumber(args[++i]);
      } else if (arg.equals("--base-benchmarks")) {
        baseBenchmarks = true;
      } else if (arg.startsWith("--")) {
        throw new IllegalArgumentException("Unknown option: " + arg);
      } else {
        positional.add(arg);
      }
    }
    if (positional.size() != 2) {
      throw new IllegalArgumentException("Give a base commit and a benchmark pattern");
    }
    if (rounds < 3) {
      throw new IllegalArgumentException(
          "--rounds must be at least 3: with 2, the rounds of a change that does nothing"
              + " separate by chance 1 time in 3");
    }
    return new Options(
        positional.get(0), positional.get(1), rounds, baseBenchmarks, List.copyOf(jmhOptions));
  }

  private static int wholeNumber(String text) {
    try {
      return Integer.parseInt(text);
    } catch (NumberFormatException e) {
      throw new IllegalArgumentException("--rounds needs a whole number, got: " + text);
    }
  }
}

/** One benchmark: its name without the package, its @Param values, and its JMH mode. */
record Key(String benchmark, String params, String mode) {
  static final Comparator<Key> ORDER =
      Comparator.comparing(Key::benchmark).thenComparing(Key::params).thenComparing(Key::mode);

  String label() {
    return params.isEmpty() ? benchmark : benchmark + " " + params;
  }
}

/** One measure of a benchmark, a score or bytes per operation, round by round on each side. */
record Rounds(String unit, List<Double> base, List<Double> head) {
  Rounds(String unit) {
    this(unit, new ArrayList<>(), new ArrayList<>());
  }

  void add(String side, double value) {
    (side.equals("base") ? base : head).add(value);
  }

  boolean complete(int rounds) {
    return base.size() == rounds && head.size() == rounds;
  }

  double baseMean() {
    return mean(base);
  }

  double headMean() {
    return mean(head);
  }

  /**
   * Whether every round of one side is above every round of the other. With no change between the
   * sides every order of the rounds is as likely, so this happens by chance with {@link #chance}.
   */
  boolean separated() {
    double baseLow = Collections.min(base);
    double baseHigh = Collections.max(base);
    double headLow = Collections.min(head);
    double headHigh = Collections.max(head);
    return baseHigh < headLow || headHigh < baseLow;
  }

  /** How often the rounds of two sides that do not differ separate by chance: 2 in C(2n, n). */
  static double chance(int rounds) {
    double orders = 1;
    for (int i = 1; i <= rounds; i++) {
      orders = orders * (rounds + i) / i;
    }
    return 2 / orders;
  }

  /** The larger of the two sides' spreads between their own rounds, as a fraction. */
  double noise() {
    return Math.max(spread(base), spread(head));
  }

  private static double mean(List<Double> values) {
    return values.stream().mapToDouble(Double::doubleValue).average().orElse(Double.NaN);
  }

  private static double spread(List<Double> values) {
    var stats = values.stream().mapToDouble(Double::doubleValue).summaryStatistics();
    return stats.getMin() > 0 ? stats.getMax() / stats.getMin() - 1 : 0;
  }
}

void main(String[] args) throws Exception {
  if (List.of(args).contains("-h") || List.of(args).contains("--help")) {
    IO.println(USAGE);
    return;
  }
  Options options;
  try {
    options = Options.parse(args);
  } catch (IllegalArgumentException e) {
    System.err.println(e.getMessage() + "\n\n" + USAGE);
    System.exit(2);
    return;
  }
  try {
    compare(options);
  } catch (IllegalStateException e) {
    System.err.println(e.getMessage());
    System.exit(1);
  }
}

static void compare(Options options) throws IOException, InterruptedException {
  Path root = Path.of(capture(null, "git", "rev-parse", "--show-toplevel"));
  String base = capture(root, "git", "rev-parse", "--verify", options.base() + "^{commit}");
  String head = capture(root, "git", "rev-parse", "--short", "HEAD");
  boolean uncommitted = !capture(root, "git", "status", "--porcelain").isEmpty();
  String time = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"));
  Path out = root.resolve("hkj-benchmarks/build/ab/" + time);
  Files.createDirectories(out);
  String baseLabel =
      base.startsWith(options.base())
          ? base.substring(0, 9)
          : "%s (%s)".formatted(options.base(), base.substring(0, 9));
  String headLabel = head + (uncommitted ? " with uncommitted changes" : "");
  // Read once, before the builds: afterwards the builds and runs themselves raise it
  double load = ManagementFactory.getOperatingSystemMXBean().getSystemLoadAverage();

  IO.println(
      "Base: %s. Head: the working tree at %s. Load average %s."
          .formatted(baseLabel, headLabel, loadText(load)));

  long started = System.nanoTime();
  IO.print("Building the head's JMH jar... ");
  Path headJar = Files.copy(buildJar(root, out.resolve("build-head.log")), out.resolve("head.jar"));
  IO.println(since(started));

  String java = ProcessHandle.current().info().command().orElse("java");
  int matching = matchingBenchmarks(java, headJar, options.benchmarks());
  if (matching == 0) {
    throw new IllegalStateException("No benchmark matches " + options.benchmarks());
  }

  Path tree = out.resolve("base");
  capture(root, "git", "worktree", "add", "--detach", tree.toString(), base);
  Runtime.getRuntime().addShutdownHook(new Thread(() -> removeWorktree(root, tree)));
  if (!options.baseBenchmarks()) {
    replaceDirectory(
        root.resolve("hkj-benchmarks/src/jmh"), tree.resolve("hkj-benchmarks/src/jmh"));
  }
  started = System.nanoTime();
  IO.print("Building the base's JMH jar in a temporary worktree... ");
  Path baseJar = Files.copy(buildJar(tree, out.resolve("build-base.log")), out.resolve("base.jar"));
  IO.println(since(started));

  IO.println(
      "%d benchmark%s match %s; %d rounds of each side, with %s."
          .formatted(
              matching,
              matching == 1 ? "" : "s",
              options.benchmarks(),
              options.rounds(),
              String.join(" ", options.jmhOptions())));
  for (int round = 1; round <= options.rounds(); round++) {
    for (String side : round % 2 == 1 ? List.of("base", "head") : List.of("head", "base")) {
      IO.print("Round %d of %d, %s... ".formatted(round, options.rounds(), side));
      started = System.nanoTime();
      var command =
          new ArrayList<>(
              List.of(
                  java,
                  "--enable-preview",
                  "-jar",
                  (side.equals("base") ? baseJar : headJar).toString(),
                  options.benchmarks()));
      command.addAll(options.jmhOptions());
      command.addAll(
          List.of(
              "-prof", "gc",
              "-foe", "true",
              "-jvmArgs", FORK_JVM_ARGS,
              "-rf", "csv",
              "-rff", out.resolve(side + "-" + round + ".csv").toString()));
      runLogged(out, out.resolve(side + "-" + round + ".txt"), command);
      IO.println(since(started));
    }
  }

  var scores = new TreeMap<Key, Rounds>(Key.ORDER);
  var bytes = new TreeMap<Key, Rounds>(Key.ORDER);
  for (int round = 1; round <= options.rounds(); round++) {
    for (String side : List.of("base", "head")) {
      read(out.resolve(side + "-" + round + ".csv"), side, scores, bytes);
    }
  }
  String summary =
      report(options, baseLabel, headLabel, load, scores, bytes) + "\nResults: " + out + "\n";
  Files.writeString(out.resolve("summary.md"), summary);
  IO.println("\n" + summary);
}

/** Builds a tree's JMH jar and returns it. */
static Path buildJar(Path tree, Path log) throws IOException, InterruptedException {
  var command = new ArrayList<String>();
  String gradle = System.getenv("GRADLE");
  if (gradle != null && !gradle.isBlank()) {
    command.add(gradle);
  } else {
    command.add(tree.resolve(WINDOWS ? "gradlew.bat" : "gradlew").toString());
  }
  command.addAll(List.of(":hkj-benchmarks:jmhJar", "--console=plain"));
  runLogged(tree, log, command);
  try (var jars = Files.list(tree.resolve("hkj-benchmarks/build/libs"))) {
    return jars.filter(jar -> jar.getFileName().toString().endsWith("-jmh.jar"))
        .max(Comparator.comparing(jar -> jar.toFile().lastModified()))
        .orElseThrow(() -> new IllegalStateException("The build left no JMH jar; see " + log));
  }
}

static int matchingBenchmarks(String java, Path jar, String benchmarks)
    throws IOException, InterruptedException {
  // -l lists the matching benchmarks under a header line
  String listing =
      capture(null, java, "--enable-preview", "-jar", jar.toString(), "-l", benchmarks);
  return (int) listing.lines().skip(1).filter(line -> !line.isBlank()).count();
}

/** Reads one JMH CSV file: the primary scores, and the gc profiler's bytes per operation. */
static void read(Path csv, String side, Map<Key, Rounds> scores, Map<Key, Rounds> bytes)
    throws IOException {
  var lines = Files.readAllLines(csv);
  var header = fields(lines.getFirst());
  int mode = header.indexOf("Mode");
  int score = header.indexOf("Score");
  int unit = header.indexOf("Unit");
  for (String line : lines.subList(1, lines.size())) {
    if (line.isBlank()) {
      continue;
    }
    var row = fields(line);
    String name = row.getFirst().replace(PACKAGE_PREFIX, "");
    int colon = name.indexOf(':');
    String metric = colon < 0 ? null : name.substring(colon + 1);
    if (metric != null && !metric.equals("gc.alloc.rate.norm")) {
      continue;
    }
    var params = new ArrayList<String>();
    for (int i = 0; i < header.size(); i++) {
      if (header.get(i).startsWith("Param: ") && i < row.size() && !row.get(i).isEmpty()) {
        params.add(header.get(i).substring("Param: ".length()) + "=" + row.get(i));
      }
    }
    var key =
        new Key(
            colon < 0 ? name : name.substring(0, colon), String.join(", ", params), row.get(mode));
    (metric == null ? scores : bytes)
        .computeIfAbsent(key, k -> new Rounds(row.get(unit)))
        .add(side, Double.parseDouble(row.get(score)));
  }
}

/** Splits a CSV line, with quoted fields that may hold commas or doubled quotes. */
static List<String> fields(String line) {
  var fields = new ArrayList<String>();
  var field = new StringBuilder();
  boolean quoted = false;
  for (int i = 0; i < line.length(); i++) {
    char c = line.charAt(i);
    if (quoted && c == '"' && i + 1 < line.length() && line.charAt(i + 1) == '"') {
      field.append('"');
      i++;
    } else if (c == '"') {
      quoted = !quoted;
    } else if (c == ',' && !quoted) {
      fields.add(field.toString());
      field.setLength(0);
    } else {
      field.append(c);
    }
  }
  fields.add(field.toString());
  return fields;
}

static String report(
    Options options,
    String baseLabel,
    String headLabel,
    double load,
    Map<Key, Rounds> scores,
    Map<Key, Rounds> bytes) {
  var table = new StringBuilder();
  table.append("| Benchmark | Base | Head | Unit | Change | Noise | Verdict | Bytes per op |\n");
  table.append("|---|---:|---:|---|---:|---:|---|---|\n");
  var changes = new ArrayList<Double>();
  var beyondNoise = new ArrayList<String>();
  int bytesChanged = 0;
  var oneSided = new ArrayList<String>();
  for (var entry : scores.entrySet()) {
    Key key = entry.getKey();
    Rounds score = entry.getValue();
    if (!score.complete(options.rounds())) {
      oneSided.add(key.label());
      continue;
    }
    double change = score.headMean() / score.baseMean() - 1;
    double noise = score.noise();
    // Throughput is better higher; every other mode measures a time, better lower
    boolean higherIsBetter = key.mode().equals("thrpt");
    String verdict;
    if (!score.separated() || Math.abs(change) < MIN_CHANGE) {
      verdict = "within noise";
    } else {
      verdict = (change > 0) == higherIsBetter ? "**faster**" : "**slower**";
      beyondNoise.add(key.label() + " " + verdict.replace("*", ""));
    }
    changes.add(change);
    Rounds allocated = bytes.get(key);
    String bytesCell = "";
    if (allocated != null && allocated.complete(options.rounds())) {
      double before = allocated.baseMean();
      double after = allocated.headMean();
      bytesCell = "%,.0f → %,.0f".formatted(before, after);
      // Under a byte is the profiler's own rounding, however large the ratio
      if (allocated.separated() && Math.abs(after - before) >= 1) {
        bytesCell = "**" + bytesCell + "**";
        bytesChanged++;
      }
    }
    table.append(
        "| %s | %s | %s | %s | %+.1f%% | %.1f%% | %s | %s |\n"
            .formatted(
                key.label(),
                number(score.baseMean()),
                number(score.headMean()),
                score.unit(),
                change * 100,
                noise * 100,
                verdict,
                bytesCell));
  }

  var text = new StringBuilder();
  text.append(
      "## Benchmark A/B: %s against the working tree at %s\n\n".formatted(baseLabel, headLabel));
  text.append(
      "%d benchmarks, %d rounds of each side, taking turns, with %s. Load average %s before the"
              .formatted(
                  changes.size(),
                  options.rounds(),
                  String.join(" ", options.jmhOptions()),
                  loadText(load))
          + " builds.\n\n");
  if (!changes.isEmpty()) {
    var sorted = changes.stream().sorted().toList();
    text.append(
        "Median change %+.1f%%. %d of %d beyond the noise%s\n\n"
            .formatted(
                sorted.get(sorted.size() / 2) * 100,
                beyondNoise.size(),
                changes.size(),
                beyondNoise.isEmpty() ? "." : ": " + String.join("; ", beyondNoise) + "."));
  }
  text.append(
      "Bytes per operation changed by a byte or more, beyond the noise, on %d.\n\n"
          .formatted(bytesChanged));
  if (!oneSided.isEmpty()) {
    text.append("Only on one side, so not compared: ")
        .append(String.join("; ", oneSided))
        .append(".\n\n");
  }
  double chance = Rounds.chance(options.rounds());
  text.append(
      ("A change is beyond the noise when every round of one side beats every round of the other,"
           + " and the means differ by %.0f%% or more (bytes: a byte or more). With %d rounds a"
           + " side, a benchmark the change does not affect does that by chance %.1f times in 100,"
           + " so among %d expect about %.1f. Noise is the larger of the two sides' spreads between"
           + " their own rounds. ")
              .formatted(
                  MIN_CHANGE * 100,
                  options.rounds(),
                  chance * 100,
                  changes.size(),
                  chance * changes.size())
          + (options.baseBenchmarks()
              ? "Each side ran its own benchmark sources."
              : "Both sides ran the working tree's benchmark sources.")
          + "\n\n");
  return text.append(table).toString();
}

static String number(double value) {
  double size = Math.abs(value);
  if (Double.isNaN(value)) {
    return "NaN";
  } else if (size >= 1000) {
    return "%,.0f".formatted(value);
  } else if (size >= 100) {
    return "%.1f".formatted(value);
  } else if (size >= 1) {
    return "%.2f".formatted(value);
  }
  return "%.3g".formatted(value);
}

static String loadText(double load) {
  return load < 0
      ? "unknown"
      : "%.2f on %d cores".formatted(load, Runtime.getRuntime().availableProcessors());
}

static String since(long started) {
  long seconds = (System.nanoTime() - started) / 1_000_000_000;
  return seconds < 60 ? seconds + " s" : "%d min %d s".formatted(seconds / 60, seconds % 60);
}

/** Replaces one directory with a copy of another. */
static void replaceDirectory(Path from, Path to) throws IOException {
  if (Files.exists(to)) {
    try (var paths = Files.walk(to)) {
      for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
        Files.delete(path);
      }
    }
  }
  try (var paths = Files.walk(from)) {
    for (Path path : paths.toList()) {
      Path target = to.resolve(from.relativize(path).toString());
      if (Files.isDirectory(path)) {
        Files.createDirectories(target);
      } else {
        Files.copy(path, target);
      }
    }
  }
}

static void removeWorktree(Path root, Path tree) {
  try {
    capture(root, "git", "worktree", "remove", "--force", tree.toString());
  } catch (IOException | InterruptedException | IllegalStateException e) {
    System.err.println("Could not remove the worktree " + tree + ": " + e.getMessage());
  }
}

/** Runs a command and returns its output, stripped; a failure throws with that output. */
static String capture(Path directory, String... command) throws IOException, InterruptedException {
  var process =
      new ProcessBuilder(command)
          .directory(directory == null ? null : directory.toFile())
          .redirectErrorStream(true)
          .start();
  String output = new String(process.getInputStream().readAllBytes()).strip();
  if (process.waitFor() != 0) {
    throw new IllegalStateException(String.join(" ", command) + " failed:\n" + output);
  }
  return output;
}

/** Runs a command with its output in a log; a failure throws with the log's last lines. */
static void runLogged(Path directory, Path log, List<String> command)
    throws IOException, InterruptedException {
  int exit =
      new ProcessBuilder(command)
          .directory(directory.toFile())
          .redirectErrorStream(true)
          .redirectOutput(log.toFile())
          .start()
          .waitFor();
  if (exit != 0) {
    var lines = Files.readAllLines(log);
    throw new IllegalStateException(
        "%s failed with exit %d. The end of %s:%n%s"
            .formatted(
                String.join(" ", command),
                exit,
                log,
                String.join("\n", lines.subList(Math.max(0, lines.size() - 30), lines.size()))));
  }
}
