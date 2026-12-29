// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.optics.processing;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import com.google.testing.compile.Compilation;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.StringWriter;
import java.lang.module.ModuleDescriptor;
import java.lang.module.ModuleFinder;
import java.lang.module.ModuleReference;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.ServiceLoader;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import javax.annotation.processing.Completion;
import javax.annotation.processing.ProcessingEnvironment;
import javax.annotation.processing.Processor;
import javax.annotation.processing.RoundEnvironment;
import javax.lang.model.SourceVersion;
import javax.lang.model.element.AnnotationMirror;
import javax.lang.model.element.Element;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.util.Elements;
import javax.tools.Diagnostic;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.StandardJavaFileManager;
import javax.tools.StandardLocation;
import javax.tools.ToolProvider;

public final class GeneratorTestHelper {

  /**
   * Lays a compilation's class files out under {@code dir}, the shape a jar dependency has on a
   * downstream classpath, and returns it. Pair with {@link #classpathWith} to compile a second
   * module against the first, which is how a processor is held to reading a type it did not
   * compile.
   *
   * @param compilation the upstream compilation, already asserted to have succeeded
   * @param dir the directory to lay the class files out under
   * @return {@code dir}, for chaining into {@link #classpathWith}
   * @throws IOException if a class file cannot be read or written
   */
  public static Path classDirectory(final Compilation compilation, final Path dir)
      throws IOException {
    for (final JavaFileObject file : compilation.generatedFiles()) {
      if (file.getKind() != JavaFileObject.Kind.CLASS) {
        continue;
      }
      // /CLASS_OUTPUT/com/upstream/Upstream.class -> com/upstream/Upstream.class
      final String path = file.getName();
      final String marker = StandardLocation.CLASS_OUTPUT.getName() + "/";
      final Path target = dir.resolve(path.substring(path.indexOf(marker) + marker.length()));
      Files.createDirectories(target.getParent());
      try (InputStream in = file.openInputStream()) {
        Files.copy(in, target);
      }
    }
    return dir;
  }

  /**
   * Lays a compilation's class files out under {@code dir}, as {@link #classDirectory} does, then
   * deletes the named classes: the shape of a dependency whose own dependency is missing from the
   * classpath, so its class files name types that do not resolve.
   *
   * @param compilation the upstream compilation, already asserted to have succeeded
   * @param dir the directory to lay the class files out under
   * @param removed the binary names of the classes to delete, such as {@code com.external.Gone}
   * @return {@code dir}, for chaining into {@link #classpathWith}
   * @throws IOException if a class file cannot be read, written or deleted
   */
  public static Path classDirectoryWithout(
      final Compilation compilation, final Path dir, final String... removed) throws IOException {
    classDirectory(compilation, dir);
    for (final String name : removed) {
      Files.delete(dir.resolve(name.replace('.', '/') + ".class"));
    }
    return dir;
  }

  /**
   * The test classpath without JSpecify, for compiling code that cannot read its annotations, as a
   * module that does not read {@code org.jspecify} cannot.
   *
   * @return the classpath to hand to {@code Compiler.withClasspath}
   */
  public static List<File> classpathWithoutJSpecify() {
    return Arrays.stream(System.getProperty("java.class.path").split(File.pathSeparator))
        .filter(entry -> !entry.contains("jspecify"))
        .map(File::new)
        .toList();
  }

  /**
   * The test classpath plus the given class directories, for compiling against a laid-out module.
   *
   * @param classDirs directories holding a module's class files
   * @return the classpath to hand to {@code Compiler.withClasspath}
   */
  public static List<File> classpathWith(final Path... classDirs) {
    final List<File> classpath =
        new ArrayList<>(
            Arrays.stream(System.getProperty("java.class.path").split(File.pathSeparator))
                .map(File::new)
                .toList());
    for (final Path dir : classDirs) {
      classpath.add(dir.toFile());
    }
    return classpath;
  }

  /**
   * The processors, each handed an {@code Elements} whose {@code getFileObjectOf} is unsupported,
   * as the JDK's default method is in a compiler that does not override it. Everything else is
   * javac's own, and the processors of one compilation share one such {@code Elements}, as they
   * share javac's.
   *
   * @param processors the processors to wrap, in the order javac offers them each round
   * @return the wrapped processors, in the same order
   */
  public static List<Processor> withoutFileObjectLookup(final Processor... processors) {
    final Map<Elements, Elements> limited = new IdentityHashMap<>();
    return Stream.of(processors)
        .<Processor>map(processor -> new WithoutFileObjectLookup(processor, limited))
        .toList();
  }

  private static final class WithoutFileObjectLookup implements Processor {

    private final Processor delegate;

    /** javac's {@code Elements} for each compilation, to the limited one its processors share. */
    private final Map<Elements, Elements> limited;

    WithoutFileObjectLookup(final Processor delegate, final Map<Elements, Elements> limited) {
      this.delegate = delegate;
      this.limited = limited;
    }

    @Override
    public Set<String> getSupportedOptions() {
      return delegate.getSupportedOptions();
    }

    @Override
    public Set<String> getSupportedAnnotationTypes() {
      return delegate.getSupportedAnnotationTypes();
    }

    @Override
    public SourceVersion getSupportedSourceVersion() {
      return delegate.getSupportedSourceVersion();
    }

    @Override
    public void init(final ProcessingEnvironment env) {
      final Elements elements =
          limited.computeIfAbsent(
              env.getElementUtils(),
              javacs ->
                  proxy(
                      Elements.class,
                      javacs,
                      method -> {
                        throw new UnsupportedOperationException(method.getName());
                      },
                      "getFileObjectOf"));
      delegate.init(proxy(ProcessingEnvironment.class, env, method -> elements, "getElementUtils"));
    }

    @Override
    public boolean process(
        final Set<? extends TypeElement> annotations, final RoundEnvironment roundEnv) {
      return delegate.process(annotations, roundEnv);
    }

    @Override
    public Iterable<? extends Completion> getCompletions(
        final Element element,
        final AnnotationMirror annotation,
        final ExecutableElement member,
        final String userText) {
      return delegate.getCompletions(element, annotation, member, userText);
    }

    /**
     * {@code target} seen through {@code type}, with the method named {@code replaced} answered by
     * {@code replacement} and every other method passed through. Identity is the proxy's own.
     */
    private static <T> T proxy(
        final Class<T> type,
        final T target,
        final Function<Method, Object> replacement,
        final String replaced) {
      return type.cast(
          Proxy.newProxyInstance(
              type.getClassLoader(),
              new Class<?>[] {type},
              (proxy, method, args) ->
                  switch (method.getName()) {
                    case "equals" -> proxy == args[0];
                    case "hashCode" -> System.identityHashCode(proxy);
                    case String name when name.equals(replaced) -> replacement.apply(method);
                    default -> {
                      try {
                        yield method.invoke(target, args);
                      } catch (InvocationTargetException e) {
                        throw e.getCause();
                      }
                    }
                  }));
    }
  }

  /** How a {@link #stub} answers a call, which may throw what the stubbed method declares. */
  @FunctionalInterface
  public interface Answer {
    Object answer(String method, Object[] args) throws Throwable;
  }

  /**
   * A stub of {@code type} that fails a test where anything reads it, for an argument a call must
   * not touch.
   *
   * @param type the interface to stub
   * @param <T> the interface
   * @return the stub
   */
  public static <T> T unread(final Class<T> type) {
    return stub(
        type,
        (method, args) -> {
          throw new AssertionError("nothing here reads it: " + method);
        });
  }

  /**
   * A stub of {@code type} answering as {@code answer} does, with identity equality.
   *
   * @param type the interface to stub
   * @param answer how the stub answers every call but {@code equals} and {@code hashCode}
   * @param <T> the stubbed type
   * @return the stub
   */
  public static <T> T stub(final Class<T> type, final Answer answer) {
    return type.cast(
        Proxy.newProxyInstance(
            GeneratorTestHelper.class.getClassLoader(),
            new Class<?>[] {type},
            (proxy, method, args) ->
                switch (method.getName()) {
                  case "equals" -> proxy == args[0];
                  case "hashCode" -> System.identityHashCode(proxy);
                  default -> answer.answer(method.getName(), args);
                }));
  }

  /**
   * The directory or jar a class was loaded from.
   *
   * @param type the class
   * @return where its class file was found
   */
  public static Path locationOf(final Class<?> type) {
    try {
      return Path.of(type.getProtectionDomain().getCodeSource().getLocation().toURI());
    } catch (URISyntaxException e) {
      throw new IllegalStateException(e);
    }
  }

  /**
   * This module's descriptor, read from the {@code module-info} its build compiled, as javac reads
   * it from a module path. The tests run on the class path, where the module is unnamed.
   *
   * @return hkj-processor's module descriptor
   */
  public static ModuleDescriptor processorModule() {
    return ModuleFinder.of(locationOf(LensProcessor.class))
        .find("org.higherkindedj.processor")
        .map(ModuleReference::descriptor)
        .orElseThrow();
  }

  /**
   * Every processor this module registers in {@code META-INF/services}, loaded as javac's processor
   * path loads them, in that file's order.
   *
   * @return the processors, one instance each
   */
  public static Stream<Processor> registeredProcessors() {
    final Path module = locationOf(LensProcessor.class);
    return ServiceLoader.load(Processor.class, LensProcessor.class.getClassLoader()).stream()
        .filter(provider -> locationOf(provider.type()).equals(module))
        .map(ServiceLoader.Provider::get);
  }

  /**
   * The processors named in Gradle's incremental registration, with their categories.
   *
   * @return each processor's category, by its fully qualified name
   * @throws IOException if a registration cannot be read
   */
  public static Map<String, String> gradleRegistrations() throws IOException {
    final List<URL> registrations =
        Collections.list(
            LensProcessor.class
                .getClassLoader()
                .getResources("META-INF/gradle/incremental.annotation.processors"));
    assertFalse(registrations.isEmpty(), "no Gradle incremental registration on the classpath");
    final StringBuilder lines = new StringBuilder();
    for (URL registration : registrations) {
      try (InputStream in = registration.openStream()) {
        lines.append(new String(in.readAllBytes(), StandardCharsets.UTF_8)).append('\n');
      }
    }
    return lines
        .toString()
        .lines()
        .map(String::strip)
        .filter(line -> !line.isEmpty() && !line.startsWith("#"))
        // The registration can sit on the classpath more than once; a processor named twice with
        // different categories still fails to collect.
        .distinct()
        .map(line -> line.split(","))
        .collect(
            Collectors.toUnmodifiableMap(entry -> entry[0].strip(), entry -> entry[1].strip()));
  }

  /**
   * Compiles each module's sources together in one javac run, over real files: compile-testing's
   * in-memory file manager cannot lay out a module source path. Each module reads the test
   * classpath through {@code --add-reads}, as its {@code requires} would read a module path.
   *
   * <p>Where javac fails and reports no error, as when it crashes, the test fails with what javac
   * printed. A crash after a reported error goes unseen, since javac prints nothing for one.
   *
   * @param dir an existing directory to lay the sources and class files out under
   * @param processors the processors to run, in the order javac offers them each round
   * @param modules each module's sources, by module name
   * @return every diagnostic the compilation reported
   * @throws IOException if {@code dir} does not exist, or a source cannot be written
   */
  public static List<Diagnostic<? extends JavaFileObject>> compileModules(
      final Path dir,
      final List<? extends Processor> processors,
      final Map<String, List<JavaFileObject>> modules)
      throws IOException {
    return compileModules(dir, processors, modules, Map.of(), List.of());
  }

  /**
   * Compiles each module as {@link #compileModules(Path, List, Map)} does, with each module
   * exporting the packages {@code exports} names for it, and javac given {@code options} as well. A
   * lint that reads a module's API, such as {@code missing-explicit-ctor}, reports only on an
   * exported package.
   *
   * @param dir an existing directory to lay the sources and class files out under; each module's
   *     class files land in {@code out/<module>}
   * @param processors the processors to run, in the order javac offers them each round
   * @param modules each module's sources, by module name
   * @param exports the packages each module exports, by module name
   * @param options further javac options, such as a lint category
   * @return every diagnostic the compilation reported
   * @throws IOException if {@code dir} does not exist, or a source cannot be written
   */
  public static List<Diagnostic<? extends JavaFileObject>> compileModules(
      final Path dir,
      final List<? extends Processor> processors,
      final Map<String, List<JavaFileObject>> modules,
      final Map<String, List<String>> exports,
      final List<String> options)
      throws IOException {
    // Given --module-source-path and an output directory reached through a symbolic link, as the
    // temporary directory is on macOS, javac crashes once a processor writes a source.
    final Path real = dir.toRealPath();
    final Path src = real.resolve("src");
    final List<String> javacOptions =
        new ArrayList<>(
            List.of(
                "--module-source-path",
                src.toString(),
                "-d",
                Files.createDirectories(real.resolve("out")).toString(),
                "-classpath",
                classpathWith().stream()
                    .map(File::toString)
                    .collect(Collectors.joining(File.pathSeparator))));
    javacOptions.addAll(options);
    final List<Path> files = new ArrayList<>();
    for (final Map.Entry<String, List<JavaFileObject>> module : new TreeMap<>(modules).entrySet()) {
      final Path root = src.resolve(module.getKey());
      javacOptions.addAll(List.of("--add-reads", module.getKey() + "=ALL-UNNAMED"));
      final String exported =
          exports.getOrDefault(module.getKey(), List.of()).stream()
              .map(pkg -> "  exports " + pkg + ";\n")
              .collect(Collectors.joining());
      files.add(
          write(
              root,
              "module-info.java",
              "module "
                  + module.getKey()
                  + (exported.isEmpty() ? " {}\n" : " {\n" + exported + "}\n")));
      for (final JavaFileObject source : module.getValue()) {
        // JavaFileObjects.forSourceString names the file /com/example/Contact.java.
        files.add(
            write(root, source.getName().substring(1), source.getCharContent(true).toString()));
      }
    }
    final JavaCompiler javac = ToolProvider.getSystemJavaCompiler();
    final DiagnosticCollector<JavaFileObject> diagnostics = new DiagnosticCollector<>();
    final StringWriter output = new StringWriter();
    final boolean succeeded;
    try (StandardJavaFileManager fileManager =
        javac.getStandardFileManager(diagnostics, null, null)) {
      final JavaCompiler.CompilationTask task =
          javac.getTask(
              output,
              fileManager,
              diagnostics,
              javacOptions,
              null,
              fileManager.getJavaFileObjectsFromPaths(files));
      task.setProcessors(processors);
      succeeded = task.call();
    }
    if (!succeeded
        && diagnostics.getDiagnostics().stream()
            .noneMatch(diagnostic -> diagnostic.getKind() == Diagnostic.Kind.ERROR)) {
      fail("javac failed and reported no error. It printed:\n" + output);
    }
    return diagnostics.getDiagnostics();
  }

  private static Path write(final Path root, final String relative, final String content)
      throws IOException {
    final Path file = root.resolve(relative);
    Files.createDirectories(file.getParent());
    return Files.writeString(file, content);
  }

  /**
   * Asserts that the generated file contains the expected raw text (without normalisation). This is
   * useful for checking Javadoc content and other documentation that would be stripped by the
   * normaliser.
   *
   * @param compilation The result from the compiler.
   * @param generatedFileName The fully qualified name of the generated file.
   * @param expectedText The expected text to find.
   */
  public static void assertGeneratedCodeContainsRaw(
      final Compilation compilation, final String generatedFileName, final String expectedText) {

    Optional<JavaFileObject> generatedSourceFile =
        compilation.generatedSourceFile(generatedFileName);

    if (generatedSourceFile.isEmpty()) {
      fail("Generated source file not found: " + generatedFileName);
      return;
    }

    try {
      final String actualGeneratedCode = generatedSourceFile.get().getCharContent(true).toString();

      assertTrue(
          actualGeneratedCode.contains(expectedText),
          String.format(
              "Expected generated code to contain (raw):%n---%n%s%n---%nBut was:%n---%n%s%n---",
              expectedText, actualGeneratedCode));
    } catch (IOException e) {
      fail("Could not read content from generated file: " + generatedFileName, e);
    }
  }

  /**
   * Asserts that the generated file contains the expected code snippet, after normalising both for
   * whitespace and class name qualifications.
   *
   * @param compilation The result from the compiler.
   * @param generatedFileName The fully qualified name of the generated file.
   * @param expectedCode The expected code snippet.
   */
  /** Asserts the generated file exists but does NOT contain the given (normalised) snippet. */
  public static void assertGeneratedCodeDoesNotContain(
      final Compilation compilation, final String generatedFileName, final String unexpectedCode) {

    Optional<JavaFileObject> generatedSourceFile =
        compilation.generatedSourceFile(generatedFileName);

    if (generatedSourceFile.isEmpty()) {
      fail("Generated source file not found: " + generatedFileName);
      return;
    }

    try {
      final String actualGeneratedCode = generatedSourceFile.get().getCharContent(true).toString();
      final String normalisedActual = normaliseCode(actualGeneratedCode);
      final String normalisedUnexpected = normaliseCode(unexpectedCode);

      assertTrue(
          !normalisedActual.contains(normalisedUnexpected),
          String.format(
              "Expected generated code NOT to contain:%n---%n%s%n---%nBut was:%n---%n%s%n---",
              unexpectedCode, actualGeneratedCode));
    } catch (Exception e) {
      fail("Could not read generated source file: " + e.getMessage());
    }
  }

  public static void assertGeneratedCodeContains(
      final Compilation compilation, final String generatedFileName, final String expectedCode) {

    Optional<JavaFileObject> generatedSourceFile =
        compilation.generatedSourceFile(generatedFileName);

    if (generatedSourceFile.isEmpty()) {
      fail("Generated source file not found: " + generatedFileName);
      return;
    }

    try {
      final String actualGeneratedCode = generatedSourceFile.get().getCharContent(true).toString();
      final String normalisedActual = normaliseCode(actualGeneratedCode);
      final String normalisedExpected = normaliseCode(expectedCode);

      assertTrue(
          normalisedActual.contains(normalisedExpected),
          String.format(
              "Expected generated code to contain:%n---%n%s%n---%nBut was:%n---%n%s%n---",
              normalisedExpected, normalisedActual));
    } catch (IOException e) {
      fail("Could not read content from generated file: " + generatedFileName, e);
    }
  }

  /**
   * Normalises a Java code string by: 1. Removing package and import statements. 2. Removing
   * comments. 3. Replacing fully qualified names with simple names for common types. 4. Removing
   * ALL whitespace.
   *
   * @param code The code string to normalise.
   * @return A normalised version of the code with no whitespace.
   */
  private static String normaliseCode(final String code) {
    String normalised =
        code
            // Remove package and import statements
            .replaceAll("package [\\w.]+;\\s*", "")
            .replaceAll("import [\\w.]+;\\s*", "")
            // Remove all block and line comments
            .replaceAll("/\\*([^*]|[\\r\\n]|(\\*+([^*/]|[\\r\\n])))*\\*+/", "")
            .replaceAll("//.*", "");

    // Normalise fully qualified class names to simple names
    normalised =
        normalised
            .replaceAll("java\\.util\\.Optional", "Optional")
            .replaceAll("java\\.util\\.function\\.Function", "Function")
            .replaceAll("org\\.higherkindedj\\.optics\\.Prism", "Prism")
            .replaceAll("org\\.higherkindedj\\.optics\\.Lens", "Lens")
            .replaceAll("org\\.higherkindedj\\.optics\\.Traversal", "Traversal")
            .replaceAll("org\\.higherkindedj\\.optics\\.util\\.Traversals", "Traversals")
            .replaceAll("org\\.higherkindedj\\.optics\\.focus\\.FocusPath", "FocusPath")
            .replaceAll("org\\.higherkindedj\\.optics\\.focus\\.AffinePath", "AffinePath")
            .replaceAll("org\\.higherkindedj\\.optics\\.focus\\.TraversalPath", "TraversalPath")
            .replaceAll("org\\.higherkindedj\\.optics\\.util\\.Affines", "Affines")
            .replaceAll("org\\.higherkindedj\\.optics\\.each\\.EachInstances", "EachInstances")
            .replaceAll("org\\.higherkindedj\\.hkt\\.Applicative", "Applicative")
            // Test-specific types
            .replaceAll("com\\.example\\.Shape", "Shape")
            .replaceAll("com\\.example\\.User", "User")
            .replaceAll("com\\.example\\.Address", "Address")
            .replaceAll("com\\.example\\.Company", "Company")
            .replaceAll("com\\.example\\.Department", "Department")
            .replaceAll("com\\.example\\.Team", "Team")
            .replaceAll("com\\.example\\.Level1", "Level1")
            .replaceAll("com\\.example\\.Level2", "Level2")
            .replaceAll("com\\.example\\.Level3", "Level3")
            .replaceAll("com\\.example\\.Playlist", "Playlist")
            .replaceAll("com\\.example\\.model\\.Person", "Person")
            .replaceAll("com\\.example\\.Wrapper", "Wrapper")
            .replaceAll("com\\.example\\.Order", "Order")
            .replaceAll("com\\.example\\.Config", "Config")
            .replaceAll("com\\.example\\.Form", "Form")
            .replaceAll("com\\.example\\.Registry", "Registry")
            .replaceAll("com\\.example\\.BadRecord", "BadRecord")
            .replaceAll("com\\.example\\.Inner", "Inner")
            .replaceAll("com\\.example\\.Outer", "Outer")
            .replaceAll("com\\.example\\.Detail", "Detail")
            .replaceAll("com\\.example\\.Container", "Container")
            .replaceAll("com\\.example\\.Member", "Member")
            .replaceAll("com\\.example\\.Profile", "Profile")
            .replaceAll("com\\.example\\.Account", "Account")
            .replaceAll("com\\.example\\.Leaf", "Leaf")
            .replaceAll("com\\.example\\.Branch", "Branch")
            .replaceAll("com\\.example\\.Root", "Root")
            .replaceAll("com\\.example\\.Mid", "Mid")
            .replaceAll("com\\.example\\.Org", "Org")
            .replaceAll("com\\.example\\.Person", "Person")
            .replaceAll("com\\.example\\.Matrix", "Matrix")
            // External types for ImportOptics tests
            .replaceAll("com\\.external\\.Customer", "Customer")
            .replaceAll("com\\.external\\.Pair", "Pair")
            .replaceAll("com\\.external\\.Point", "Point")
            .replaceAll("com\\.external\\.Order", "Order")
            .replaceAll("com\\.external\\.Item", "Item")
            .replaceAll("com\\.external\\.Product", "Product")
            .replaceAll("com\\.external\\.Shape", "Shape")
            .replaceAll("com\\.external\\.Circle", "Circle")
            .replaceAll("com\\.external\\.Rectangle", "Rectangle")
            .replaceAll("com\\.external\\.Status", "Status")
            .replaceAll("com\\.external\\.HttpStatus", "HttpStatus")
            .replaceAll("com\\.external\\.ImmutableDate", "ImmutableDate")
            .replaceAll("com\\.external\\.MutablePerson", "MutablePerson")
            .replaceAll("com\\.external\\.PlainClass", "PlainClass")
            // Spec interface test types
            .replaceAll("com\\.external\\.Person", "Person")
            .replaceAll("com\\.external\\.Config", "Config")
            .replaceAll("com\\.external\\.Request", "Request")
            .replaceAll("com\\.external\\.LocalDate", "LocalDate")
            .replaceAll("com\\.external\\.PaymentMethod", "PaymentMethod")
            .replaceAll("com\\.external\\.CreditCard", "CreditCard")
            .replaceAll("com\\.external\\.BankTransfer", "BankTransfer")
            .replaceAll("com\\.external\\.JsonNode", "JsonNode")
            .replaceAll("com\\.external\\.ArrayNode", "ArrayNode")
            .replaceAll("com\\.external\\.ObjectNode", "ObjectNode")
            .replaceAll("com\\.external\\.Team", "Team")
            .replaceAll("com\\.external\\.Simple", "Simple")
            .replaceAll("com\\.external\\.Base", "Base")
            .replaceAll("com\\.external\\.Sub", "Sub")
            .replaceAll("com\\.external\\.Data", "Data")
            .replaceAll("com\\.external\\.Animal", "Animal")
            .replaceAll("com\\.external\\.Plant", "Plant");

    // Remove ALL whitespace to make the comparison robust.
    return normalised.replaceAll("\\s+", "").trim();
  }
}
