// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.client.processor;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import javax.annotation.processing.AbstractProcessor;
import javax.annotation.processing.Processor;
import javax.annotation.processing.RoundEnvironment;
import javax.lang.model.SourceVersion;
import javax.lang.model.element.TypeElement;
import javax.tools.Diagnostic;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.StandardJavaFileManager;
import javax.tools.ToolProvider;

/**
 * Compiles sources the two ways Gradle's incremental compiler does. A clean build compiles them
 * from source. The build after a change compiles only the changed files, having deleted every
 * generated class, and hands javac an unchanged type by name where an aggregating processor claims
 * an annotation it carries, so javac reads that type from the class file the earlier build wrote.
 * Both builds run {@link HkjHttpClientProcessor} behind a processor that writes the given sources,
 * standing in for another library's, each a fresh instance, with {@code -g} as Gradle passes by
 * default.
 *
 * <p>hkj-processor's {@code Reprocessing} compiles its own tests the same two ways; this module's
 * tests do not see that one.
 */
final class Rebuilding {

  private Rebuilding() {}

  /**
   * What one build generated and reported.
   *
   * @param succeeded whether javac succeeded
   * @param generated each generated source, by its path under the source output
   * @param diagnostics each diagnostic as its kind and message, sorted
   */
  record Run(boolean succeeded, Map<String, String> generated, List<String> diagnostics) {
    Run {
      generated = Collections.unmodifiableSortedMap(new TreeMap<>(generated));
      diagnostics = List.copyOf(diagnostics);
    }

    /** The diagnostics of {@code kind}. */
    List<String> reported(Diagnostic.Kind kind) {
      return diagnostics.stream().filter(line -> line.startsWith(kind + ": ")).toList();
    }
  }

  /**
   * A source another processor writes.
   *
   * @param round the round it is written in, the first being 1
   * @param qualifiedName the type it declares
   * @param text the source
   */
  record Written(int round, String qualifiedName, String text) {

    /** A source written in the first round. */
    Written(String qualifiedName, String text) {
      this(1, qualifiedName, text);
    }
  }

  /**
   * A clean build, and the build after a change that followed it.
   *
   * @param clean the clean build
   * @param changed the build after a change
   */
  record Builds(Run clean, Run changed) {}

  /** Compiles {@code sources} under {@code dir} as a clean build does. */
  static Run clean(Path dir, List<JavaFileObject> sources, List<Written> written)
      throws IOException {
    return compile(
        dir,
        dir.resolve("out"),
        List.of(),
        writeSources(dir.resolve("src"), sources),
        List.of(),
        List.of(),
        written);
  }

  /**
   * Compiles {@code sources} under {@code dir} as a clean build does, then as the next build does
   * after a change to each of {@code recompiled}, one of {@code sources} declaring one top-level
   * type, and returns what each build generated and reported. The second build is handed each of
   * {@code byName} as a class name; where nothing is recompiled it compiles one new, empty class.
   */
  static Builds both(
      Path dir,
      List<JavaFileObject> sources,
      List<JavaFileObject> recompiled,
      List<String> byName,
      List<Written> written)
      throws IOException {
    Path first = dir.resolve("first");
    Run clean = clean(first, sources, written);
    if (!clean.succeeded()) {
      throw new AssertionError("the clean build failed: " + clean.diagnostics());
    }
    Set<String> removed =
        Stream.concat(
                clean.generated().keySet().stream(),
                recompiled.stream().map(source -> source.getName().replaceFirst("^/", "")))
            .filter(file -> file.endsWith(".java"))
            .map(file -> file.substring(0, file.length() - ".java".length()))
            .collect(Collectors.toSet());
    Path classes = dir.resolve("classes");
    Path out = first.resolve("out");
    try (Stream<Path> walk = Files.walk(out)) {
      for (Path file : walk.filter(Files::isRegularFile).toList()) {
        String relative = out.relativize(file).toString().replace(File.separatorChar, '/');
        if (relative.endsWith(".class")
            && !ofAny(relative.substring(0, relative.length() - ".class".length()), removed)) {
          Files.createDirectories(classes.resolve(relative).getParent());
          Files.copy(file, classes.resolve(relative));
        }
      }
    }
    Path second = dir.resolve("second");
    List<Path> files = new ArrayList<>(writeSources(second.resolve("src"), recompiled));
    if (files.isEmpty()) {
      Path placeholder = second.resolve("src/com/example/Unrelated.java");
      Files.createDirectories(placeholder.getParent());
      files.add(Files.writeString(placeholder, "package com.example; class Unrelated {}"));
    }
    // Gradle compiles into the directory its last build wrote, first on the classpath.
    return new Builds(
        clean, compile(second, classes, List.of(), files, byName, List.of(classes), written));
  }

  /** What the second build of {@link #both} generated and reported. */
  static Run afterAChange(
      Path dir,
      List<JavaFileObject> sources,
      List<JavaFileObject> recompiled,
      List<String> byName,
      List<Written> written)
      throws IOException {
    return both(dir, sources, recompiled, byName, written).changed();
  }

  /**
   * Compiles {@code sources} beside a processor that writes {@code gone}, then compiles {@code
   * compiled} against the class files of {@code sources} alone, beside one that writes an empty
   * record named by each of {@code rounds}, one a round. Returns what the second build did, which
   * javac runs with {@code options} beside its usual ones.
   */
  static Run withoutTheWriter(
      Path dir,
      List<String> options,
      List<JavaFileObject> sources,
      List<JavaFileObject> compiled,
      List<Written> gone,
      String... rounds)
      throws IOException {
    Path first = dir.resolve("first");
    Run built = clean(first, sources, gone);
    if (!built.succeeded()) {
      throw new AssertionError("the first build failed: " + built.diagnostics());
    }
    for (Written written : gone) {
      Files.delete(
          first.resolve("out").resolve(written.qualifiedName().replace('.', '/') + ".class"));
    }
    Path second = dir.resolve("second");
    return compile(
        second,
        second.resolve("out"),
        options,
        writeSources(second.resolve("src"), compiled),
        List.of(),
        List.of(first.resolve("out")),
        IntStream.range(0, rounds.length)
            .mapToObj(
                index ->
                    new Written(
                        index + 1,
                        "com.example." + rounds[index],
                        "package com.example; public record " + rounds[index] + "() {}"))
            .toList());
  }

  /** Whether a class file's binary name is one of {@code types}, or that of a class nested in. */
  private static boolean ofAny(String binary, Set<String> types) {
    return IntStream.rangeClosed(0, binary.length())
        .filter(end -> end == binary.length() || binary.charAt(end) == '$')
        .mapToObj(end -> binary.substring(0, end))
        .anyMatch(types::contains);
  }

  private static List<Path> writeSources(Path src, List<JavaFileObject> sources)
      throws IOException {
    List<Path> files = new ArrayList<>();
    for (JavaFileObject source : sources) {
      Path file = src.resolve(source.getName().replaceFirst("^/", ""));
      Files.createDirectories(file.getParent());
      files.add(Files.writeString(file, source.getCharContent(true)));
    }
    return files;
  }

  private static Run compile(
      Path dir,
      Path classOutput,
      List<String> extraOptions,
      List<Path> files,
      List<String> classNames,
      List<Path> classDirs,
      List<Written> written)
      throws IOException {
    Path out = Files.createDirectories(classOutput);
    Path gen = Files.createDirectories(dir.resolve("gen"));
    List<String> options = new ArrayList<>(extraOptions);
    options.addAll(
        List.of(
            "-g",
            // So a base read from its class file keeps the names a bare binding takes.
            "-parameters",
            "-d",
            out.toString(),
            "-s",
            gen.toString(),
            "-sourcepath",
            "",
            "-classpath",
            Stream.concat(
                    classDirs.stream().map(Path::toString),
                    Stream.of(System.getProperty("java.class.path")))
                .collect(Collectors.joining(File.pathSeparator))));
    JavaCompiler javac = ToolProvider.getSystemJavaCompiler();
    DiagnosticCollector<JavaFileObject> diagnostics = new DiagnosticCollector<>();
    boolean succeeded;
    try (StandardJavaFileManager fileManager =
        javac.getStandardFileManager(diagnostics, null, null)) {
      JavaCompiler.CompilationTask task =
          javac.getTask(
              null,
              fileManager,
              diagnostics,
              options,
              classNames.isEmpty() ? null : classNames,
              fileManager.getJavaFileObjectsFromPaths(files));
      // The writer first, as another library's processor may run ahead of this one.
      task.setProcessors(List.<Processor>of(new TypeWriter(written), new HkjHttpClientProcessor()));
      succeeded = task.call();
    }
    Map<String, String> generated = new TreeMap<>();
    try (Stream<Path> walk = Files.walk(gen)) {
      for (Path file : walk.filter(Files::isRegularFile).toList()) {
        generated.put(
            gen.relativize(file).toString().replace(File.separatorChar, '/'),
            Files.readString(file));
      }
    }
    return new Run(
        succeeded,
        generated,
        diagnostics.getDiagnostics().stream()
            .map(diagnostic -> diagnostic.getKind() + ": " + diagnostic.getMessage(null))
            .sorted()
            .toList());
  }

  /** Writes each of its sources in its round, as another library's processor would. */
  private static final class TypeWriter extends AbstractProcessor {

    private final List<Written> sources;
    private int round;

    TypeWriter(List<Written> sources) {
      this.sources = List.copyOf(sources);
    }

    @Override
    public Set<String> getSupportedAnnotationTypes() {
      return Set.of("*");
    }

    @Override
    public SourceVersion getSupportedSourceVersion() {
      return SourceVersion.latestSupported();
    }

    @Override
    public boolean process(Set<? extends TypeElement> annotations, RoundEnvironment roundEnv) {
      round++;
      sources.stream().filter(source -> source.round() == round).forEach(this::write);
      return false;
    }

    private void write(Written source) {
      try (Writer out =
          processingEnv.getFiler().createSourceFile(source.qualifiedName()).openWriter()) {
        out.write(source.text());
      } catch (IOException e) {
        throw new UncheckedIOException(e);
      }
    }
  }
}
