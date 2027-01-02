// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.client.processor;

import static com.google.testing.compile.CompilationSubject.assertThat;
import static com.google.testing.compile.Compiler.javac;

import com.google.testing.compile.Compilation;
import com.google.testing.compile.Compiler;
import com.google.testing.compile.JavaFileObjects;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.lang.classfile.Annotation;
import java.lang.classfile.AnnotationElement;
import java.lang.classfile.AnnotationValue;
import java.lang.classfile.ClassFile;
import java.lang.classfile.attribute.RuntimeVisibleAnnotationsAttribute;
import java.lang.constant.ClassDesc;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import javax.annotation.processing.AbstractProcessor;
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
import javax.tools.JavaFileObject;
import javax.tools.StandardLocation;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * A client interface extending a base interface compiled into a dependency. The base module is
 * compiled on its own, without the processor, and laid out as class files on a directory, the shape
 * a jar has on a downstream classpath. What the base declares must mean the same to the client as
 * it does when the base is compiled alongside it.
 */
@DisplayName("HkjHttpClientProcessor - a base interface compiled into a dependency")
class HkjHttpClientProcessorClasspathTest {

  private static final List<File> TEST_CLASSPATH =
      Arrays.stream(System.getProperty("java.class.path").split(File.pathSeparator))
          .map(File::new)
          .toList();

  /** The base module's types. The error type is open, so a subtype's class file can go missing. */
  private static final List<JavaFileObject> BASE_TYPES =
      List.of(
          JavaFileObjects.forSourceString(
              "com.upstream.ApiErr", "package com.upstream; public interface ApiErr {}"),
          JavaFileObjects.forSourceString(
              "com.upstream.NotFound",
              "package com.upstream; public record NotFound(String message) implements ApiErr {}"),
          JavaFileObjects.forSourceString(
              "com.upstream.Conflict",
              "package com.upstream; public record Conflict(String message) implements ApiErr {}"),
          JavaFileObjects.forSourceString(
              "com.upstream.Unrelated",
              "package com.upstream; public record Unrelated(String message) {}"),
          JavaFileObjects.forSourceString(
              "com.upstream.UserDto", "package com.upstream; public record UserDto(String id) {}"),
          JavaFileObjects.forSourceString(
              "com.upstream.Marked",
              "package com.upstream; @java.lang.annotation.Target(java.lang.annotation.ElementType"
                  + ".TYPE_USE) public @interface Marked {}"),
          JavaFileObjects.forSourceString(
              "com.upstream.Old",
              "package com.upstream; @Deprecated @java.lang.annotation.Target("
                  + "java.lang.annotation.ElementType.TYPE_USE) public @interface Old {}"),
          JavaFileObjects.forSourceString(
              "com.upstream.Dated",
              "package com.upstream; @java.lang.annotation.Target(java.lang.annotation.ElementType"
                  + ".TYPE_USE) public @interface Dated { @Deprecated String since() default \"\"; }"),
          JavaFileObjects.forSourceString(
              "com.upstream.Local",
              "package com.upstream; @java.lang.annotation.Target(java.lang.annotation.ElementType"
                  + ".TYPE_USE) @interface Local {}"),
          JavaFileObjects.forSourceString(
              "com.upstream.errors.Gone",
              "package com.upstream.errors;"
                  + " public record Gone(String message) implements com.upstream.ApiErr {}"));

  private static final JavaFileObject CHILD =
      JavaFileObjects.forSourceString(
          "com.downstream.ChildApi",
          """
          package com.downstream;

          import com.upstream.BaseApi;
          import org.higherkindedj.spring.client.HkjHttpClient;
          import org.springframework.web.service.annotation.HttpExchange;

          @HttpExchange("/users")
          @HkjHttpClient
          public interface ChildApi extends BaseApi {}
          """);

  /** Two overrides on one method, stored as the container, and a single one, stored bare. */
  private static final String OVERRIDES =
      """
        @GetExchange("/{id}")
        @OnStatus(value = 404, error = NotFound.class)
        @OnStatus(value = 409, error = Conflict.class)
        EitherPath<ApiErr, UserDto> getUser(@PathVariable String id);

        @GetExchange("/{id}/profile")
        @OnStatus(value = 404, error = NotFound.class)
        EitherPath<ApiErr, UserDto> getProfile(@PathVariable String id);
      """;

  @TempDir Path tmp;

  /** The base module's sources: its types and a base interface with the given members. */
  private static List<JavaFileObject> baseSources(String members) {
    return baseSources("", members);
  }

  /**
   * The base module's sources: its types and a base interface with the given type parameters and
   * members.
   */
  private static List<JavaFileObject> baseSources(String typeParameters, String members) {
    JavaFileObject baseApi =
        JavaFileObjects.forSourceString(
            "com.upstream.BaseApi",
            """
            package com.upstream;

            import org.higherkindedj.hkt.effect.EitherPath;
            import org.higherkindedj.hkt.effect.MaybePath;
            import org.higherkindedj.spring.client.OnStatus;
            import org.springframework.web.bind.annotation.PathVariable;
            import org.springframework.web.service.annotation.GetExchange;

            public interface BaseApi%s {
            %s
            }
            """
                .formatted(typeParameters, members));
    return Stream.concat(BASE_TYPES.stream(), Stream.of(baseApi)).toList();
  }

  /** The processor, over the test classpath plus the given class directories. */
  private static Compiler compiler(Path... classDirs) {
    List<File> classpath = new ArrayList<>(TEST_CLASSPATH);
    for (Path dir : classDirs) {
      classpath.add(dir.toFile());
    }
    return javac().withProcessors(new HkjHttpClientProcessor()).withClasspath(classpath);
  }

  /**
   * Compiles the base module and lays its class files out on a fresh directory. It runs no
   * processor, as a shared base interface carries no {@code @HkjHttpClient} of its own, and it
   * passes {@code -parameters}, which the book requires of a base in a jar.
   */
  private Path baseModule(String members) throws IOException {
    return baseModule("", members);
  }

  /**
   * {@link #baseModule(String)} for a base interface with the given type parameters, and any other
   * interfaces the module declares beside it.
   */
  private Path baseModule(String typeParameters, String members, JavaFileObject... others)
      throws IOException {
    Compilation compilation =
        javac()
            .withProcessors()
            .withOptions("-parameters")
            .withClasspath(TEST_CLASSPATH)
            .compile(
                Stream.concat(baseSources(typeParameters, members).stream(), Stream.of(others))
                    .toList());
    assertThat(compilation).succeeded();
    Path dir = Files.createTempDirectory(tmp, "base");
    layOut(compilation, dir);
    return dir;
  }

  /**
   * {@link #baseModule(String)} compiled without {@code -parameters}, so its class files record no
   * parameter names: a jar built that way, or, in Gradle's incremental build of a source set
   * compiled that way, a base Gradle did not recompile alongside its client.
   */
  private Path baseModuleWithoutParameterNames(String members) throws IOException {
    Compilation compilation =
        javac().withProcessors().withClasspath(TEST_CLASSPATH).compile(baseSources(members));
    assertThat(compilation).succeeded();
    Path dir = Files.createTempDirectory(tmp, "base");
    layOut(compilation, dir);
    return dir;
  }

  /**
   * Compiles a type on its own against the test classpath, as another version of one the base
   * module declares, for {@link #layOut} to put in its place.
   */
  private static Compilation compileAlone(JavaFileObject source) {
    Compilation compilation =
        javac().withProcessors().withClasspath(TEST_CLASSPATH).compile(source);
    assertThat(compilation).succeeded();
    return compilation;
  }

  /** Lays a compilation's class files out on a directory, over any already there. */
  private static void layOut(Compilation compilation, Path dir) throws IOException {
    for (JavaFileObject file : compilation.generatedFiles()) {
      if (file.getKind() != JavaFileObject.Kind.CLASS) {
        continue;
      }
      // /CLASS_OUTPUT/com/upstream/BaseApi.class -> com/upstream/BaseApi.class
      String path = file.getName();
      String marker = StandardLocation.CLASS_OUTPUT.getName() + "/";
      Path target = dir.resolve(path.substring(path.indexOf(marker) + marker.length()));
      Files.createDirectories(target.getParent());
      try (InputStream in = file.openInputStream()) {
        Files.copy(in, target, StandardCopyOption.REPLACE_EXISTING);
      }
    }
  }

  /**
   * Rewrites an annotation type's class file so that its {@code @Target} names these kinds, as a
   * later JDK may write one naming a constant this JDK's {@code ElementType} lacks.
   */
  private static void retarget(Path classFile, String... kinds) throws IOException {
    ClassDesc elementType = ClassDesc.of("java.lang.annotation.ElementType");
    rewriteMeta(
        classFile,
        "java.lang.annotation.Target",
        AnnotationValue.ofArray(
            Stream.of(kinds)
                .<AnnotationValue>map(kind -> AnnotationValue.ofEnum(elementType, kind))
                .toList()));
  }

  /**
   * Rewrites an annotation type's class file so that its {@code @Retention} names this policy, as a
   * later JDK may write one naming a constant this JDK's {@code RetentionPolicy} lacks.
   */
  private static void retain(Path classFile, String policy) throws IOException {
    rewriteMeta(
        classFile,
        "java.lang.annotation.Retention",
        AnnotationValue.ofEnum(ClassDesc.of("java.lang.annotation.RetentionPolicy"), policy));
  }

  /** Rewrites the value of a meta-annotation an annotation type's class file carries. */
  private static void rewriteMeta(Path classFile, String meta, AnnotationValue value)
      throws IOException {
    ClassDesc type = ClassDesc.of(meta);
    AnnotationElement written = AnnotationElement.of("value", value);
    ClassFile files = ClassFile.of();
    byte[] rewritten =
        files.transformClass(
            files.parse(Files.readAllBytes(classFile)),
            (builder, element) ->
                builder.with(
                    element instanceof RuntimeVisibleAnnotationsAttribute annotations
                        ? RuntimeVisibleAnnotationsAttribute.of(
                            annotations.annotations().stream()
                                .map(
                                    annotation ->
                                        annotation.classSymbol().equals(type)
                                            ? Annotation.of(type, written)
                                            : annotation)
                                .toList())
                        : element));
    Files.write(classFile, rewritten);
  }

  private static String generatedSource(Compilation compilation, String qualifiedName) {
    Optional<JavaFileObject> file =
        compilation.generatedFile(
            StandardLocation.SOURCE_OUTPUT, qualifiedName.replace('.', '/') + ".java");
    Assertions.assertThat(file).isPresent();
    try {
      return file.get().getCharContent(true).toString();
    } catch (IOException e) {
      throw new AssertionError(e);
    }
  }

  @Test
  @DisplayName("its @OnStatus overrides generate the same client as a base compiled alongside")
  void overridesCrossTheBoundary() throws IOException {
    Compilation across = compiler(baseModule(OVERRIDES)).compile(CHILD);
    assertThat(across).succeeded();
    Compilation together =
        compiler()
            .compile(Stream.concat(baseSources(OVERRIDES).stream(), Stream.of(CHILD)).toList());
    assertThat(together).succeeded();

    // Named first, so a regression reads as the override that went missing rather than as a diff
    // of two generated files. getUser keeps its overrides only if the container survives the class
    // file, getProfile only if the bare annotation does.
    Assertions.assertThat(generatedSource(across, "com.downstream.ChildApiClient"))
        .contains(
            "forDefault(decoderFactory, ApiErr.class).on(404, NotFound.class)"
                + ".on(409, Conflict.class).build()")
        .contains("forDefault(decoderFactory, ApiErr.class).on(404, NotFound.class).build()")
        .doesNotContain("decoderFactory.create(");

    // Then the whole files: the boundary must not change the client at all. The native interface
    // is compared too, since an override read from a class file must still not be copied onto it.
    for (String generated :
        List.of("com.downstream.ChildApiClient", "com.downstream.ChildApiHttpExchange")) {
      Assertions.assertThat(generatedSource(across, generated))
          .isEqualTo(generatedSource(together, generated));
    }
  }

  @Test
  @DisplayName("its @Idempotent decides what a retrying client repeats, as from a base alongside")
  void idempotentCrossesTheBoundary() throws IOException {
    String members =
        """
          @org.springframework.web.service.annotation.PostExchange("/search")
          @org.higherkindedj.spring.client.Idempotent
          EitherPath<ApiErr, UserDto> search();

          @GetExchange("/{id}")
          @org.higherkindedj.spring.client.Idempotent(false)
          EitherPath<ApiErr, UserDto> getUser(@PathVariable String id);
        """;
    Compilation across = compiler(baseModule(members)).compile(CHILD);
    assertThat(across).succeeded();
    Compilation together =
        compiler().compile(Stream.concat(baseSources(members).stream(), Stream.of(CHILD)).toList());
    assertThat(together).succeeded();

    // The POST is repeated and the GET is not only if each @Idempotent survives the class file
    Assertions.assertThat(generatedSource(across, "com.downstream.ChildApiClient"))
        .contains("this.retry.repeating(() -> this.http.search(), this.searchDecoder)")
        .contains("HkjClientExchange.either(() -> this.http.getUser(id)");
    for (String generated :
        List.of("com.downstream.ChildApiClient", "com.downstream.ChildApiHttpExchange")) {
      Assertions.assertThat(generatedSource(across, generated))
          .isEqualTo(generatedSource(together, generated));
    }
  }

  @Test
  @DisplayName("a generic base's methods are read as the client instantiates it")
  void genericBaseCrossesTheBoundary() throws IOException {
    String typeParameters = "<E, T, ID>";
    // Each type variable in its own position, one use of it annotated, and an override that is
    // assignable only to the error type the client binds.
    String members =
        """
          @GetExchange("/{id}")
          @OnStatus(value = 404, error = NotFound.class)
          EitherPath<E, @Marked T> getUser(@PathVariable ID id);
        """;
    JavaFileObject child =
        JavaFileObjects.forSourceString(
            "com.downstream.ChildApi",
            """
            package com.downstream;

            import com.upstream.ApiErr;
            import com.upstream.BaseApi;
            import com.upstream.UserDto;
            import org.higherkindedj.spring.client.HkjHttpClient;
            import org.springframework.web.service.annotation.HttpExchange;

            @HttpExchange("/users")
            @HkjHttpClient
            public interface ChildApi extends BaseApi<ApiErr, UserDto, String> {}
            """);

    Compilation across = compiler(baseModule(typeParameters, members)).compile(child);
    assertThat(across).succeeded();
    Compilation together =
        compiler()
            .compile(
                Stream.concat(baseSources(typeParameters, members).stream(), Stream.of(child))
                    .toList());
    assertThat(together).succeeded();

    Assertions.assertThat(generatedSource(across, "com.downstream.ChildApiClient"))
        .contains("forDefault(decoderFactory, ApiErr.class).on(404, NotFound.class).build()")
        .contains("EitherPath<ApiErr, @Marked UserDto> getUser(String id)");
    Assertions.assertThat(generatedSource(across, "com.downstream.ChildApiHttpExchange"))
        .contains("ResponseEntity<@Marked UserDto> getUser(@PathVariable(\"id\") String id)");
    for (String generated :
        List.of("com.downstream.ChildApiClient", "com.downstream.ChildApiHttpExchange")) {
      Assertions.assertThat(generatedSource(across, generated))
          .isEqualTo(generatedSource(together, generated));
    }
  }

  @Test
  @DisplayName("its type-level @HttpExchange reaches a client with none, as from a base alongside")
  void typeLevelExchangeCrossesTheBoundary() throws IOException {
    String members =
        """
          @GetExchange("/{id}")
          EitherPath<ApiErr, UserDto> getUser(@PathVariable String id);
        """;
    JavaFileObject usersApi =
        JavaFileObjects.forSourceString(
            "com.upstream.UsersApi",
            """
            package com.upstream;

            import org.springframework.web.service.annotation.HttpExchange;

            @HttpExchange(url = "/api/users", accept = "application/json")
            public interface UsersApi extends BaseApi {}
            """);
    JavaFileObject child =
        JavaFileObjects.forSourceString(
            "com.downstream.ChildApi",
            """
            package com.downstream;

            import com.upstream.UsersApi;
            import org.higherkindedj.spring.client.HkjHttpClient;

            @HkjHttpClient
            public interface ChildApi extends UsersApi {}
            """);

    Compilation across = compiler(baseModule("", members, usersApi)).compile(child);
    assertThat(across).succeeded();
    Compilation together =
        compiler()
            .compile(
                Stream.concat(baseSources(members).stream(), Stream.of(usersApi, child)).toList());
    assertThat(together).succeeded();

    // Read from the class file, the annotation is written onto the interface Spring proxies.
    Assertions.assertThat(generatedSource(across, "com.downstream.ChildApiHttpExchange"))
        .containsPattern(
            "@HttpExchange\\(\\s*url = \"/api/users\",\\s*accept = \"application/json\"\\s*\\)")
        .isEqualTo(generatedSource(together, "com.downstream.ChildApiHttpExchange"));
  }

  @Test
  @DisplayName("a client that writes its own @HttpExchange has no other annotation looked into")
  void ownTypeLevelExchangeLooksNoFurther() throws IOException {
    // Two levels under Tagged, an annotation names a type the client's classpath lacks. javac reads
    // that far only when something looks into Tagged's own annotations, and then warns of the
    // unknown enum constant, which -Werror makes fatal. A client that already says what Spring
    // reads must not have Tagged looked into. One that does not has it looked into, as Spring
    // would, and that warning is the cost. Tagged comes first, so the client's own is not met
    // before it. getAll leaves its HTTP method to the client's own, so reading whether it is safe
    // to repeat reads the client's annotations too.
    Path base =
        baseModule(
            "",
            """
              @GetExchange("/{id}")
              EitherPath<ApiErr, UserDto> getUser(@PathVariable String id);

              @org.springframework.web.service.annotation.HttpExchange("/all")
              EitherPath<ApiErr, UserDto> getAll();
            """,
            JavaFileObjects.forSourceString(
                "com.upstream.Level", "package com.upstream; public enum Level { LOW, HIGH }"),
            JavaFileObjects.forSourceString(
                "com.upstream.Graded",
                """
                package com.upstream;

                import java.lang.annotation.Retention;
                import java.lang.annotation.RetentionPolicy;

                @Retention(RetentionPolicy.RUNTIME)
                public @interface Graded {
                  Level value();
                }
                """),
            JavaFileObjects.forSourceString(
                "com.upstream.Grouped",
                """
                package com.upstream;

                import java.lang.annotation.Retention;
                import java.lang.annotation.RetentionPolicy;

                @Retention(RetentionPolicy.RUNTIME)
                @Graded(Level.HIGH)
                public @interface Grouped {}
                """),
            JavaFileObjects.forSourceString(
                "com.upstream.Tagged",
                """
                package com.upstream;

                import java.lang.annotation.Retention;
                import java.lang.annotation.RetentionPolicy;

                @Retention(RetentionPolicy.RUNTIME)
                @Grouped
                public @interface Tagged {}
                """));
    Files.delete(base.resolve("com/upstream/Level.class"));
    Files.delete(base.resolve("com/upstream/Graded.class"));
    String child =
        """
        package com.downstream;

        import com.upstream.BaseApi;
        import com.upstream.Tagged;
        import org.higherkindedj.spring.client.HkjHttpClient;
        import org.springframework.web.service.annotation.HttpExchange;

        @Tagged
        %s
        @HkjHttpClient
        public interface ChildApi extends BaseApi {}
        """;

    Compilation own =
        compiler(base)
            .compile(
                JavaFileObjects.forSourceString(
                    "com.downstream.ChildApi",
                    child.formatted("@HttpExchange(url = \"/users\", method = \"GET\")")));
    Compilation none =
        compiler(base)
            .compile(
                JavaFileObjects.forSourceString("com.downstream.ChildApi", child.formatted("")));

    assertThat(own).succeeded();
    assertThat(own).hadWarningCount(0);
    Assertions.assertThat(generatedSource(own, "com.downstream.ChildApiClient"))
        .contains("this.retry.repeating(() -> this.http.getAll(), this.getAllDecoder)");
    // The control: the same classpath warns once Tagged is looked into, so the count above means
    // something. JDK 27's javac no longer warns of an unknown enum constant, so there the count
    // shows nothing, and the control is left out.
    assertThat(none).succeeded();
    if (Runtime.version().feature() < 27 || warnsOfUnknownEnumConstants(base)) {
      assertThat(none).hadWarningContaining("unknown enum constant com.upstream.Level.HIGH");
    }
  }

  /**
   * Whether this javac warns of an unknown enum constant where a processor reads the annotations of
   * an annotation that names one, which {@code base} holds.
   */
  private static boolean warnsOfUnknownEnumConstants(Path base) {
    Compilation probe =
        compiler(base)
            .withProcessors(new LooksTwoLevelsIntoTagged())
            .compile(
                JavaFileObjects.forSourceString(
                    "com.downstream.Probe",
                    "package com.downstream; @com.upstream.Tagged public interface Probe {}"));
    return probe.warnings().stream()
        .anyMatch(warning -> warning.getMessage(null).contains("unknown enum constant"));
  }

  /** Reads the annotations of each annotation on {@code Tagged}, as a processor can. */
  private static final class LooksTwoLevelsIntoTagged extends AbstractProcessor {
    @Override
    public Set<String> getSupportedAnnotationTypes() {
      return Set.of("*");
    }

    @Override
    public SourceVersion getSupportedSourceVersion() {
      return SourceVersion.latestSupported();
    }

    @Override
    public boolean process(Set<? extends TypeElement> annotations, RoundEnvironment round) {
      TypeElement tagged = processingEnv.getElementUtils().getTypeElement("com.upstream.Tagged");
      tagged.getAnnotationMirrors().stream()
          .flatMap(mirror -> mirror.getAnnotationType().asElement().getAnnotationMirrors().stream())
          .forEach(mirror -> mirror.getElementValues().toString());
      return false;
    }
  }

  @Test
  @DisplayName("an error type the client misspells is left to javac, though the base is a jar's")
  void misspeltBoundErrorTypeIsLeftToJavac() throws IOException {
    Path base =
        baseModule(
            "<E, T>",
            """
              @GetExchange("/{id}")
              EitherPath<E, T> getUser(@PathVariable String id);
            """);
    Compilation compilation =
        compiler(base)
            .compile(
                JavaFileObjects.forSourceString(
                    "com.downstream.ChildApi",
                    """
                    package com.downstream;

                    import com.upstream.BaseApi;
                    import com.upstream.UserDto;
                    import org.higherkindedj.spring.client.HkjHttpClient;
                    import org.springframework.web.service.annotation.HttpExchange;

                    @HttpExchange("/users")
                    @HkjHttpClient
                    public interface ChildApi extends BaseApi<ApiEr, UserDto> {}
                    """));

    // The client wrote the name, in source, so javac reports it there; the advice to add a
    // dependency is for a type a class file names, and would misdirect a typo.
    assertThat(compilation).hadErrorContaining("cannot find symbol");
    Assertions.assertThat(compilation.errors())
        .noneMatch(error -> error.getMessage(null).contains("classpath"));
  }

  @Test
  @DisplayName("an error type a jar's interface binds and the classpath lacks says so")
  void errorTypeBoundInAJarAndMissingSaysSo() throws IOException {
    // The jar's own UserBaseApi binds BaseApi's E: the class file names the type, as a method's
    // declaration would, and javac reports nothing about it.
    Path base =
        baseModule(
            "<E, T>",
            """
              @GetExchange("/{id}")
              EitherPath<E, T> getUser(@PathVariable String id);
            """,
            JavaFileObjects.forSourceString(
                "com.upstream.UserBaseApi",
                """
                package com.upstream;

                public interface UserBaseApi
                    extends BaseApi<com.upstream.errors.Gone, UserDto> {}
                """));
    Files.delete(base.resolve("com/upstream/errors/Gone.class"));
    JavaFileObject child =
        JavaFileObjects.forSourceString(
            "com.downstream.ChildApi",
            """
            package com.downstream;

            import com.upstream.UserBaseApi;
            import org.higherkindedj.spring.client.HkjHttpClient;
            import org.springframework.web.service.annotation.HttpExchange;

            @HttpExchange("/users")
            @HkjHttpClient
            public interface ChildApi extends UserBaseApi {}
            """);
    Compilation compilation = compiler(base).compile(child);

    assertThat(compilation).failed();
    assertThat(compilation)
        .hadErrorContaining(
            "'getUser', inherited from 'BaseApi': @HkjHttpClient error type"
                + " com.upstream.errors.Gone is not on this compilation's classpath; add the"
                + " dependency that declares it.")
        .inFile(child);
    assertThat(compilation).hadErrorCount(1);
  }

  @Test
  @DisplayName("a problem with an inherited override is reported on the client, naming the method")
  void inheritedOverrideProblemsAreReportedOnTheClient() throws IOException {
    Compilation compilation =
        compiler(
                baseModule(
                    """
                      @GetExchange("/{id}")
                      @OnStatus(value = 404, error = Unrelated.class)
                      EitherPath<ApiErr, UserDto> getUser(@PathVariable String id);

                      @GetExchange("/{id}/profile")
                      @OnStatus(value = 404, error = NotFound.class)
                      @OnStatus(value = 404, error = Conflict.class)
                      EitherPath<ApiErr, UserDto> getProfile(@PathVariable String id);

                      @GetExchange("/{id}/nickname")
                      @OnStatus(value = 404, error = NotFound.class)
                      MaybePath<String> findNickname(@PathVariable String id);
                    """))
            .compile(CHILD);

    // A method read from a class file has no file and no line of its own, so each diagnostic lands
    // on the interface the author wrote and says which method it means.
    assertThat(compilation).failed();
    assertThat(compilation)
        .hadErrorContaining(
            "'getUser', inherited from 'BaseApi': @OnStatus error type com.upstream.Unrelated is"
                + " not assignable to the method's error type com.upstream.ApiErr.")
        .inFile(CHILD);
    assertThat(compilation)
        .hadWarningContaining(
            "'getProfile', inherited from 'BaseApi': Duplicate @OnStatus for status 404")
        .inFile(CHILD);
    assertThat(compilation)
        .hadWarningContaining(
            "'findNickname', inherited from 'BaseApi': @OnStatus has no effect on a MaybePath")
        .inFile(CHILD);
  }

  @Test
  @DisplayName("an inherited override naming a type missing from the classpath says so")
  void inheritedOverrideNamingAMissingTypeSaysSo() throws IOException {
    Path base =
        baseModule(
            """
              @GetExchange("/{id}")
              @OnStatus(value = 404, error = com.upstream.errors.Gone.class)
              EitherPath<ApiErr, UserDto> getUser(@PathVariable String id);
            """);
    // The base module could see the type; the client's classpath does not carry it.
    Files.delete(base.resolve("com/upstream/errors/Gone.class"));
    Compilation compilation = compiler(base).compile(CHILD);

    assertThat(compilation).failed();
    assertThat(compilation)
        .hadErrorContaining(
            "'getUser', inherited from 'BaseApi': @OnStatus error type com.upstream.errors.Gone is"
                + " not on this compilation's classpath; add the dependency that declares it.")
        .inFile(CHILD);
    assertThat(compilation).hadErrorCount(1);
  }

  @Test
  @DisplayName("an inherited method whose error type is missing from the classpath says so")
  void inheritedMethodWithAMissingErrorTypeSaysSo() throws IOException {
    Path base =
        baseModule(
            """
              @GetExchange("/{id}")
              @OnStatus(value = 404, error = NotFound.class)
              EitherPath<com.upstream.errors.Gone, UserDto> getUser(@PathVariable String id);
            """);
    Files.delete(base.resolve("com/upstream/errors/Gone.class"));
    Compilation compilation = compiler(base).compile(CHILD);

    // Not the override's "not assignable", and not a failure inside generated code naming a class
    // the author never wrote: the declared type itself is what the classpath lacks.
    assertThat(compilation).failed();
    assertThat(compilation)
        .hadErrorContaining(
            "'getUser', inherited from 'BaseApi': @HkjHttpClient error type"
                + " com.upstream.errors.Gone is not on this compilation's classpath; add the"
                + " dependency that declares it.")
        .inFile(CHILD);
    assertThat(compilation).hadErrorCount(1);
  }

  /**
   * A type a jar's base method restates that the client's classpath lacks, at each place the client
   * restates one, at the top and nested. The base module could see {@code
   * com.upstream.errors.Gone}; each row deletes its class file. The error type is its own test
   * above.
   */
  enum MissingType {
    SUCCESS(
        "the success type",
        "EitherPath<ApiErr, com.upstream.errors.Gone> getUser(@PathVariable String id);",
        "the success type"),
    NESTED_SUCCESS(
        "a type argument of the success type",
        "EitherPath<ApiErr, java.util.List<com.upstream.errors.Gone>> getUser(@PathVariable String"
            + " id);",
        "the success type"),
    WILDCARD_SUCCESS(
        "a wildcard's bound in the success type",
        "EitherPath<ApiErr, java.util.List<? extends com.upstream.errors.Gone>> getUser("
            + "@PathVariable String id);",
        "the success type"),
    MAYBE_SUCCESS(
        "a MaybePath's success type",
        "MaybePath<com.upstream.errors.Gone> getUser(@PathVariable String id);",
        "the success type"),
    VTASK_SUCCESS(
        "a VTaskPath's success type",
        "org.higherkindedj.hkt.effect.VTaskPath<org.higherkindedj.hkt.either.Either<ApiErr,"
            + " com.upstream.errors.Gone>> getUser(@PathVariable String id);",
        "the success type"),
    PARAMETER(
        "a parameter's type",
        "EitherPath<ApiErr, UserDto> getUser(@PathVariable com.upstream.errors.Gone id);",
        "the type of parameter 'id'"),
    NESTED_PARAMETER(
        "a type argument of a parameter's type",
        "EitherPath<ApiErr, UserDto> getUser("
            + "@org.springframework.web.bind.annotation.RequestParam"
            + " java.util.List<com.upstream.errors.Gone> id);",
        "the type of parameter 'id'"),
    ARRAY_PARAMETER(
        "an array parameter's component",
        "EitherPath<ApiErr, UserDto> getUser("
            + "@org.springframework.web.bind.annotation.RequestParam com.upstream.errors.Gone[] id);",
        "the type of parameter 'id'"),
    BOUND(
        "a bound of the method's type parameter",
        "<X extends com.upstream.errors.Gone> EitherPath<ApiErr, UserDto> getUser(@PathVariable"
            + " String id);",
        "a bound of type parameter X"),
    NESTED_BOUND(
        "a type argument of a bound",
        "<X extends java.util.List<com.upstream.errors.Gone>> EitherPath<ApiErr, UserDto> getUser("
            + "@PathVariable String id);",
        "a bound of type parameter X");

    private final String description;
    private final String method;
    private final String place;

    MissingType(String description, String method, String place) {
      this.description = description;
      this.method = method;
      this.place = place;
    }

    @Override
    public String toString() {
      return description;
    }
  }

  @ParameterizedTest(name = "{0}")
  @EnumSource(MissingType.class)
  @DisplayName("an inherited method restating a type missing from the classpath is refused")
  void anInheritedMethodRestatingAMissingTypeIsRefused(MissingType missing) throws IOException {
    Path base = baseModule("  @GetExchange(\"/{id}\")\n  " + missing.method + "\n");
    Files.delete(base.resolve("com/upstream/errors/Gone.class"));
    Compilation compilation = compiler(base).compile(CHILD);

    // One error, on the client, in place of errors inside generated code that name a class the
    // author never wrote.
    assertThat(compilation).failed();
    assertThat(compilation)
        .hadErrorContaining(
            "'getUser', inherited from 'BaseApi': @HkjHttpClient cannot restate "
                + missing.place
                + ": com.upstream.errors.Gone is not on this compilation's classpath; add the"
                + " dependency that declares it.")
        .inFile(CHILD);
    assertThat(compilation).hadErrorCount(1);
  }

  @Test
  @DisplayName("a success type a jar's interface binds and the classpath lacks is refused")
  void successTypeBoundInAJarAndMissingIsRefused() throws IOException {
    // The jar's own UserBaseApi binds BaseApi's T: the class file names the type where the client
    // restates T, though BaseApi's declaration writes only the variable.
    Path base =
        baseModule(
            "<E, T>",
            """
              @GetExchange("/{id}")
              EitherPath<E, T> getUser(@PathVariable String id);
            """,
            JavaFileObjects.forSourceString(
                "com.upstream.UserBaseApi",
                """
                package com.upstream;

                public interface UserBaseApi extends BaseApi<ApiErr, com.upstream.errors.Gone> {}
                """));
    Files.delete(base.resolve("com/upstream/errors/Gone.class"));
    JavaFileObject child =
        JavaFileObjects.forSourceString(
            "com.downstream.ChildApi",
            """
            package com.downstream;

            import com.upstream.UserBaseApi;
            import org.higherkindedj.spring.client.HkjHttpClient;
            import org.springframework.web.service.annotation.HttpExchange;

            @HttpExchange("/users")
            @HkjHttpClient
            public interface ChildApi extends UserBaseApi {}
            """);
    Compilation compilation = compiler(base).compile(child);

    assertThat(compilation).failed();
    assertThat(compilation)
        .hadErrorContaining(
            "'getUser', inherited from 'BaseApi': @HkjHttpClient cannot restate the success type:"
                + " com.upstream.errors.Gone is not on this compilation's classpath; add the"
                + " dependency that declares it.")
        .inFile(child);
    assertThat(compilation).hadErrorCount(1);
  }

  @Test
  @DisplayName("a type a jar's clauses bind, nested or in a parameter, is refused where it stands")
  void aTypeAJarsClausesBindIsRefusedWhereItStands() throws IOException {
    // UserBaseApi binds Middle's T to List<Gone>, and Middle hands it on to BaseApi's T, which
    // stands inside the success type of one method and as the parameter of another. Each place is
    // reached only by following both clauses into what the outer one writes.
    Path base =
        baseModule(
            "<E, T>",
            """
              @GetExchange("/{id}")
              EitherPath<E, java.util.List<T>> getUser(@PathVariable String id);

              @org.springframework.web.service.annotation.PostExchange("/users")
              EitherPath<E, UserDto> create(@org.springframework.web.bind.annotation.RequestBody T body);
            """,
            JavaFileObjects.forSourceString(
                "com.upstream.Middle",
                "package com.upstream; public interface Middle<T> extends BaseApi<ApiErr, T> {}"),
            JavaFileObjects.forSourceString(
                "com.upstream.UserBaseApi",
                """
                package com.upstream;

                public interface UserBaseApi
                    extends Middle<java.util.List<com.upstream.errors.Gone>> {}
                """));
    Files.delete(base.resolve("com/upstream/errors/Gone.class"));
    JavaFileObject child =
        JavaFileObjects.forSourceString(
            "com.downstream.ChildApi",
            """
            package com.downstream;

            import com.upstream.UserBaseApi;
            import org.higherkindedj.spring.client.HkjHttpClient;
            import org.springframework.web.service.annotation.HttpExchange;

            @HttpExchange("/users")
            @HkjHttpClient
            public interface ChildApi extends UserBaseApi {}
            """);
    Compilation compilation = compiler(base).compile(child);

    assertThat(compilation).failed();
    assertThat(compilation)
        .hadErrorContaining(
            "'getUser', inherited from 'BaseApi': @HkjHttpClient cannot restate the success type:"
                + " com.upstream.errors.Gone is not on this compilation's classpath")
        .inFile(child);
    assertThat(compilation)
        .hadErrorContaining(
            "'create', inherited from 'BaseApi': @HkjHttpClient cannot restate the type of"
                + " parameter 'body': com.upstream.errors.Gone is not on this compilation's"
                + " classpath")
        .inFile(child);
    assertThat(compilation).hadErrorCount(2);
  }

  @Test
  @DisplayName("an error type a jar binds on a base in source is refused, as the jar writes it")
  void anErrorTypeAJarBindsOnABaseInSourceIsRefused() throws IOException {
    // BaseApi is in source here, but the jar's UserBaseApi binds its E: the class file writes the
    // type, so no round can bring it, though the declaration naming E is source.
    Path base =
        baseModule(
            "<E, T>",
            """
              @GetExchange("/{id}")
              EitherPath<E, T> getUser(@PathVariable String id);
            """,
            JavaFileObjects.forSourceString(
                "com.upstream.UserBaseApi",
                """
                package com.upstream;

                public interface UserBaseApi extends BaseApi<com.upstream.errors.Gone, UserDto> {}
                """));
    Files.delete(base.resolve("com/upstream/errors/Gone.class"));
    Files.delete(base.resolve("com/upstream/BaseApi.class"));
    JavaFileObject baseApi =
        baseSources(
                "<E, T>",
                """
                  @GetExchange("/{id}")
                  EitherPath<E, T> getUser(@PathVariable String id);
                """)
            .getLast();
    JavaFileObject child =
        JavaFileObjects.forSourceString(
            "com.downstream.ChildApi",
            """
            package com.downstream;

            import com.upstream.UserBaseApi;
            import org.higherkindedj.spring.client.HkjHttpClient;
            import org.springframework.web.service.annotation.HttpExchange;

            @HttpExchange("/users")
            @HkjHttpClient
            public interface ChildApi extends UserBaseApi {}
            """);
    Compilation compilation = compiler(base).compile(baseApi, child);

    assertThat(compilation).failed();
    assertThat(compilation)
        .hadErrorContaining(
            "'getUser', inherited from 'BaseApi': @HkjHttpClient error type"
                + " com.upstream.errors.Gone is not on this compilation's classpath; add the"
                + " dependency that declares it.")
        .inFile(child);
    assertThat(compilation).hadErrorCount(1);
  }

  @Test
  @DisplayName("an interface a source interface behind a jar's interface extends is waited for")
  void anInterfaceASourceInterfaceBehindAJarExtendsIsWaitedFor() throws IOException {
    // The jar's UserBaseApi extends Middle, which this compilation has in source, and Middle
    // extends an interface no round brings. The client would inherit its methods, so it waits for
    // it, as for any name source writes.
    JavaFileObject middle =
        JavaFileObjects.forSourceString(
            "com.upstream.Middle",
            "package com.upstream; public interface Middle extends com.upstream.Later {}");
    Path base =
        baseModule(
            "",
            """
              @GetExchange("/{id}")
              EitherPath<ApiErr, UserDto> getUser(@PathVariable String id);
            """,
            JavaFileObjects.forSourceString(
                "com.upstream.Later", "package com.upstream; public interface Later {}"),
            middle,
            JavaFileObjects.forSourceString(
                "com.upstream.UserBaseApi",
                "package com.upstream; public interface UserBaseApi extends BaseApi, Middle {}"));
    Files.delete(base.resolve("com/upstream/Later.class"));
    Files.delete(base.resolve("com/upstream/Middle.class"));
    JavaFileObject child =
        JavaFileObjects.forSourceString(
            "com.downstream.ChildApi",
            """
            package com.downstream;

            import com.upstream.UserBaseApi;
            import org.higherkindedj.spring.client.HkjHttpClient;
            import org.springframework.web.service.annotation.HttpExchange;

            @HttpExchange("/users")
            @HkjHttpClient
            public interface ChildApi extends UserBaseApi {}
            """);
    Compilation compilation = compiler(base).compile(middle, child);

    assertThat(compilation).failed();
    assertThat(compilation)
        .hadErrorContaining(
            "@HkjHttpClient generated nothing for ChildApi, as no round of this compilation"
                + " resolved what it names: com.upstream.Later.")
        .inFile(child);
    assertThat(compilation).hadErrorContaining("cannot find symbol").inFile(middle);
    assertThat(compilation).hadErrorCount(2);
  }

  @Test
  @DisplayName("a type a source interface behind a jar's interface binds is waited for")
  void aTypeASourceInterfaceBehindAJarBindsIsWaitedFor() throws IOException {
    // The jar's UserBaseApi extends Middle, which this compilation has in source, and Middle binds
    // BaseApi's E to a name no round resolves. The client restates it as its error type, so it
    // waits for a round to bring it, as for any name source writes; the last round says none did,
    // beside javac's own error on Middle.
    JavaFileObject middle =
        JavaFileObjects.forSourceString(
            "com.upstream.Middle",
            """
            package com.upstream;

            public interface Middle extends BaseApi<com.upstream.errors.Later, UserDto> {}
            """);
    Path base =
        baseModule(
            "<E, T>",
            """
              @GetExchange("/{id}")
              EitherPath<E, T> getUser(@PathVariable String id);
            """,
            JavaFileObjects.forSourceString(
                "com.upstream.errors.Later",
                "package com.upstream.errors; public record Later(String m) implements"
                    + " com.upstream.ApiErr {}"),
            middle,
            JavaFileObjects.forSourceString(
                "com.upstream.UserBaseApi",
                "package com.upstream; public interface UserBaseApi extends Middle {}"));
    Files.delete(base.resolve("com/upstream/errors/Later.class"));
    Files.delete(base.resolve("com/upstream/Middle.class"));
    JavaFileObject child =
        JavaFileObjects.forSourceString(
            "com.downstream.ChildApi",
            """
            package com.downstream;

            import com.upstream.UserBaseApi;
            import org.higherkindedj.spring.client.HkjHttpClient;
            import org.springframework.web.service.annotation.HttpExchange;

            @HttpExchange("/users")
            @HkjHttpClient
            public interface ChildApi extends UserBaseApi {}
            """);
    Compilation compilation = compiler(base).compile(middle, child);

    assertThat(compilation).failed();
    assertThat(compilation)
        .hadErrorContaining(
            "@HkjHttpClient generated nothing for ChildApi, as no round of this compilation"
                + " resolved what it names: com.upstream.errors.Later.")
        .inFile(child);
    assertThat(compilation).hadErrorContaining("cannot find symbol").inFile(middle);
    assertThat(compilation).hadErrorCount(2);
  }

  @Test
  @DisplayName(
      "an annotation the client could not write cleanly is left off the method it restates")
  void anAnnotationTheClientCannotWriteIsLeftOff() throws IOException {
    // A type-use annotation the base module compiled against but did not pass on, as Gradle's
    // compileOnly does: read back from the class file unresolved, it cannot be written into the
    // client, which restates the inherited method's parameter and return types. A deprecated one,
    // or one setting a deprecated member, can, but would draw a warning there, and one
    // package-private to the base's own package cannot be named from the client's package at all.
    Path base =
        baseModule(
            """
              @GetExchange("/{id}")
              EitherPath<ApiErr, @Marked UserDto> getUser(
                  @PathVariable @Marked @Old @Dated(since = "1") @Local String id);
            """);
    Files.delete(base.resolve("com/upstream/Marked.class"));
    Compilation compilation = compiler(base).compile(CHILD);

    assertThat(compilation).succeeded();
    Assertions.assertThat(generatedSource(compilation, "com.downstream.ChildApiClient"))
        .contains("getUser(String id)")
        .doesNotContain("Marked")
        .doesNotContain("Old")
        .doesNotContain("Dated")
        .doesNotContain("Local");
  }

  @Test
  @DisplayName(
      "a type-use annotation written against another version is left off the types it restates")
  void aTypeUseAnnotationFromAnotherVersionIsLeftOff() throws IOException {
    // Each was written against a version of its types the classpath here lacks. One leaves to its
    // default a member whose type is gone, one names a class its member's bound no longer takes,
    // and two have a @Target here that leaves out type uses, one naming FIELD alone and one naming
    // nothing. Written into the client, each would fail its build. @KeptUse is the control.
    Path base =
        baseModule(
            "",
            """
              @GetExchange("/{id}")
              EitherPath<ApiErr, UserDto> getUser(
                  @PathVariable @DefaultedUse @HandledUse(Plain.class) @MovedUse @UntargetedUse
                      @KeptUse String id);
            """,
            JavaFileObjects.forSourceString(
                "com.upstream.Plain", "package com.upstream; public class Plain {}"),
            JavaFileObjects.forSourceString(
                "com.upstream.Inner", "package com.upstream; public @interface Inner {}"),
            typeUseAnnotation("DefaultedUse", "Inner inner() default @Inner;"),
            typeUseAnnotation("HandledUse", "Class<?> value();"),
            typeUseAnnotation("MovedUse", ""),
            typeUseAnnotation("UntargetedUse", ""),
            typeUseAnnotation("KeptUse", ""));
    layOut(
        compileAlone(
            JavaFileObjects.forSourceString(
                "com.upstream.HandledUse",
                "package com.upstream; @java.lang.annotation.Target(java.lang.annotation.ElementType"
                    + ".TYPE_USE) public @interface HandledUse { Class<? extends Handler> value(); }"
                    + " interface Handler {}")),
        base);
    layOut(
        compileAlone(
            JavaFileObjects.forSourceString(
                "com.upstream.MovedUse",
                "package com.upstream; @java.lang.annotation.Target(java.lang.annotation.ElementType"
                    + ".FIELD) public @interface MovedUse {}")),
        base);
    layOut(
        compileAlone(
            JavaFileObjects.forSourceString(
                "com.upstream.UntargetedUse",
                "package com.upstream; public @interface UntargetedUse {}")),
        base);
    Files.delete(base.resolve("com/upstream/Inner.class"));
    Compilation compilation = compiler(base).compile(CHILD);

    assertThat(compilation).succeeded();
    for (String generated :
        List.of("com.downstream.ChildApiClient", "com.downstream.ChildApiHttpExchange")) {
      Assertions.assertThat(generatedSource(compilation, generated))
          .contains("@KeptUse String id")
          .doesNotContain("DefaultedUse")
          .doesNotContain("HandledUse")
          .doesNotContain("MovedUse")
          .doesNotContain("UntargetedUse");
    }
  }

  @Test
  @DisplayName("a type-use annotation whose target names a constant this JDK lacks is left off")
  void aTypeUseAnnotationTargetingAConstantThisJdkLacksIsLeftOff() throws IOException {
    // As a later JDK may write it: @LaterUse names TYPE_USE beside a constant this JDK's
    // ElementType lacks. javac refuses it where it checks the restated parameter, so written into
    // the client it would fail its build. @KeptUse is the control.
    Path base =
        baseModule(
            "",
            """
              @GetExchange("/{id}")
              EitherPath<ApiErr, UserDto> getUser(@PathVariable @LaterUse @KeptUse String id);
            """,
            typeUseAnnotation("LaterUse", ""),
            typeUseAnnotation("KeptUse", ""));
    retarget(base.resolve("com/upstream/LaterUse.class"), "FUTURE_KIND", "TYPE_USE");
    Compilation compilation = compiler(base).compile(CHILD);

    assertThat(compilation).succeeded();
    for (String generated :
        List.of("com.downstream.ChildApiClient", "com.downstream.ChildApiHttpExchange")) {
      Assertions.assertThat(generatedSource(compilation, generated))
          .contains("@KeptUse String id")
          .doesNotContain("LaterUse");
    }
  }

  /** A type-use annotation type in the base's package, with the given members. */
  private static JavaFileObject typeUseAnnotation(String name, String members) {
    return JavaFileObjects.forSourceString(
        "com.upstream." + name,
        "package com.upstream; @java.lang.annotation.Target(java.lang.annotation.ElementType"
            + ".TYPE_USE) public @interface %s { %s }".formatted(name, members));
  }

  @Nested
  @DisplayName("a base whose class file records no parameter names")
  class WithoutParameterNames {

    @Test
    @DisplayName("a binding it leaves unnamed is refused on the client, not bound to 'arg0'")
    void anUnnamedBindingIsRefused() throws IOException {
      Compilation compilation = compiler(baseModuleWithoutParameterNames(OVERRIDES)).compile(CHILD);

      assertThat(compilation).failed();
      assertThat(compilation)
          .hadErrorContaining(
              "'getUser', inherited from 'BaseApi': @HkjHttpClient cannot name the binding of"
                  + " parameter 'arg0': BaseApi is read from a class file that records no"
                  + " parameter names, as one compiled without -parameters does, whether it is a"
                  + " jar's or a base Gradle's incremental build did not recompile. javac reads the"
                  + " names as 'arg0', 'arg1', and Spring would bind those. Compile BaseApi with"
                  + " -parameters, write each binding's name, as in @PathVariable(\"id\"), or"
                  + " redeclare 'getUser' on the client.")
          .inFile(CHILD);
      assertThat(compilation).hadErrorContaining("'getProfile', inherited from 'BaseApi'");
      assertThat(compilation).hadErrorCount(2);
    }

    @Test
    @DisplayName("a base nested in another class is read from its own class file")
    void aNestedBaseIsReadFromItsOwnClassFile() throws IOException {
      Compilation base =
          javac()
              .withProcessors()
              .withClasspath(TEST_CLASSPATH)
              .compile(
                  Stream.concat(
                          BASE_TYPES.stream(),
                          Stream.of(
                              JavaFileObjects.forSourceString(
                                  "com.upstream.Apis",
                                  """
                                  package com.upstream;

                                  import org.higherkindedj.hkt.effect.EitherPath;
                                  import org.springframework.web.bind.annotation.PathVariable;
                                  import org.springframework.web.service.annotation.GetExchange;

                                  public final class Apis {
                                    public interface NestedApi {
                                      @GetExchange("/{id}")
                                      EitherPath<ApiErr, UserDto> getUser(@PathVariable String id);
                                    }
                                  }
                                  """)))
                      .toList());
      assertThat(base).succeeded();
      Path dir = Files.createTempDirectory(tmp, "base");
      layOut(base, dir);
      JavaFileObject child =
          JavaFileObjects.forSourceString(
              "com.downstream.NestedChildApi",
              """
              package com.downstream;

              import com.upstream.Apis;
              import org.higherkindedj.spring.client.HkjHttpClient;
              import org.springframework.web.service.annotation.HttpExchange;

              @HttpExchange("/users")
              @HkjHttpClient
              public interface NestedChildApi extends Apis.NestedApi {}
              """);

      Compilation compilation = compiler(dir).compile(child);

      assertThat(compilation).failed();
      assertThat(compilation)
          .hadErrorContaining(
              "'getUser', inherited from 'NestedApi': @HkjHttpClient cannot name the binding of"
                  + " parameter 'arg0': NestedApi is read from a class file that records no"
                  + " parameter names")
          .inFile(child);
    }

    @ParameterizedTest(name = "beside {0}.OtherApi")
    @ValueSource(strings = {"com.downstream", "com.vendor"})
    @DisplayName("one of two bases declaring a method is refused, not taken for a second shape")
    void oneOfTwoBasesIsRefused(String otherPackage) throws IOException {
      // Inherited twice, getUser is refused where the class file's names were lost, rather than
      // reported as two declarations the client would write differently. javac lists the base
      // whose qualified name sorts later first, so the two packages put com.upstream.BaseApi's
      // declaration first and second.
      JavaFileObject other =
          JavaFileObjects.forSourceString(
              otherPackage + ".OtherApi",
              """
              package %s;

              import com.upstream.ApiErr;
              import com.upstream.UserDto;
              import org.higherkindedj.hkt.effect.EitherPath;
              import org.springframework.web.bind.annotation.PathVariable;
              import org.springframework.web.service.annotation.GetExchange;

              public interface OtherApi {
                @GetExchange("/{id}")
                EitherPath<ApiErr, UserDto> getUser(@PathVariable String id);
              }
              """
                  .formatted(otherPackage));
      JavaFileObject child =
          JavaFileObjects.forSourceString(
              "com.downstream.BothApi",
              """
              package com.downstream;

              import com.upstream.BaseApi;
              import org.higherkindedj.spring.client.HkjHttpClient;
              import org.springframework.web.service.annotation.HttpExchange;

              @HttpExchange("/users")
              @HkjHttpClient
              public interface BothApi extends %s.OtherApi, BaseApi {}
              """
                  .formatted(otherPackage));
      Path base =
          baseModuleWithoutParameterNames(
              """
                @GetExchange("/{id}")
                EitherPath<ApiErr, UserDto> getUser(@PathVariable String id);
              """);

      Compilation compilation = compiler(base).compile(other, child);

      assertThat(compilation).failed();
      assertThat(compilation)
          .hadErrorContaining(
              "'getUser', inherited from 'BaseApi': @HkjHttpClient cannot name the binding of"
                  + " parameter 'arg0'")
          .inFile(child);
      assertThat(compilation).hadErrorCount(1);
    }

    @Test
    @DisplayName("a binding it names is bound by that name, whatever javac calls the parameter")
    void aNamedBindingIsBoundByItsName() throws IOException {
      Compilation compilation =
          compiler(
                  baseModuleWithoutParameterNames(
                      """
                        @GetExchange("/{id}")
                        EitherPath<ApiErr, UserDto> getUser(@PathVariable("id") String id);
                      """))
              .compile(CHILD);

      assertThat(compilation).succeeded();
      Assertions.assertThat(generatedSource(compilation, "com.downstream.ChildApiHttpExchange"))
          .contains("@PathVariable(\"id\") String arg0");
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"@PathVariable(\"\")", "@PathVariable(name = \"\")"})
    @DisplayName(
        "a binding named empty is refused as an unnamed one is, since Spring reads no name")
    void aBindingNamedEmptyIsRefused(String binding) throws IOException {
      Compilation compilation =
          compiler(
                  baseModuleWithoutParameterNames(
                      """
                        @GetExchange("/{id}")
                        EitherPath<ApiErr, UserDto> getUser(%s String id);
                      """
                          .formatted(binding)))
              .compile(CHILD);

      assertThat(compilation).failed();
      assertThat(compilation)
          .hadErrorContaining(
              "'getUser', inherited from 'BaseApi': @HkjHttpClient cannot name the binding of"
                  + " parameter 'arg0'")
          .inFile(CHILD);
      assertThat(compilation).hadErrorCount(1);
    }
  }

  /**
   * The annotations a client copies from a base in a jar: kept as written where the client's
   * package can write them, refused where it cannot, and copied with their warnings suppressed
   * where they are deprecated.
   */
  @Nested
  @DisplayName("an annotation a jar's base carries, copied onto the generated interface")
  class CopiedAnnotations {

    /**
     * Annotations the base module declares for the cases below: some its own package alone can
     * name, some the client's classpath will lack once their class files are deleted, and some
     * deprecated.
     */
    private static final List<JavaFileObject> ANNOTATION_TYPES =
        List.of(
            annotationType(
                "LocalExchange",
                "@HttpExchange(\"/local\") @Target(ElementType.TYPE) @interface LocalExchange {}"),
            annotationType(
                "LocalGet",
                "@HttpExchange(method = \"GET\") @Target(ElementType.METHOD) @interface LocalGet {"
                    + " @AliasFor(annotation = HttpExchange.class) String value() default \"\"; }"),
            annotationType(
                "LocalBinding", "@Target(ElementType.PARAMETER) @interface LocalBinding {}"),
            annotationType(
                "AbsentExchange",
                "@HttpExchange(\"/absent\") @Target({ElementType.TYPE, ElementType.ANNOTATION_TYPE})"
                    + " public @interface AbsentExchange {}"),
            annotationType("Wrapped", "@AbsentExchange public @interface Wrapped {}"),
            annotationType("Absent", "public @interface Absent {}"),
            JavaFileObjects.forSourceString(
                "com.upstream.ClassOnly",
                "package com.upstream; @java.lang.annotation.Retention("
                    + "java.lang.annotation.RetentionPolicy.CLASS) public @interface ClassOnly {}"),
            JavaFileObjects.forSourceString(
                "com.upstream.Tier", "package com.upstream; public enum Tier { LOW, HIGH }"),
            annotationType("Tiered", "public @interface Tiered { Tier value(); }"),
            annotationType("Revised", "public @interface Revised { int revision() default 0; }"),
            annotationType("Named", "public @interface Named { String value(); }"),
            annotationType(
                "Widened",
                "public @interface Widened { int n(); String text(); int small(); char letter(); }"),
            JavaFileObjects.forSourceString(
                "com.upstream.Hidden", "package com.upstream; class Hidden {}"),
            annotationType("Handled", "public @interface Handled { Class<?> value(); }"),
            JavaFileObjects.forSourceString(
                "com.upstream.Plain", "package com.upstream; public class Plain {}"),
            annotationType("Inner", "public @interface Inner {}"),
            annotationType(
                "Tagged",
                "public @interface Tagged { String value(); Inner inner() default @Inner; }"),
            annotationType(
                "Listed",
                "public @interface Listed { String value(); Tier[] tiers() default {}; }"),
            annotationType("Marker", "@Target(ElementType.METHOD) public @interface Marker {}"),
            annotationType("Bound", "@Target(ElementType.PARAMETER) public @interface Bound {}"),
            annotationType(
                "TargetedExchange",
                "@HttpExchange(\"/targeted\") @Target(ElementType.TYPE)"
                    + " public @interface TargetedExchange {}"),
            annotationType(
                "Counted", "public @interface Counted { Class<?> value(); Class<?> unit(); }"),
            JavaFileObjects.forSourceString(
                "com.upstream.Handler", "package com.upstream; public interface Handler {}"),
            JavaFileObjects.forSourceString(
                "com.upstream.Middle",
                "package com.upstream; public class Middle implements Handler {}"),
            JavaFileObjects.forSourceString(
                "com.upstream.Strong",
                "package com.upstream; public class Strong extends Middle {}"),
            annotationType(
                "Bounded", "public @interface Bounded { Class<? extends Handler> value(); }"),
            annotationType(
                "Graded",
                "public @interface Graded { String value(); Tier tier() default Tier.LOW; }"),
            annotationType(
                "Arrayed", "public @interface Arrayed { Class<? extends Handler[]> value(); }"),
            annotationType("Kept", "@Target(ElementType.TYPE_USE) public @interface Kept {}"),
            annotationType(
                "Ranked",
                "public @interface Ranked { String value(); Tier[] tiers() default {Tier.LOW}; }"),
            JavaFileObjects.forSourceString(
                "com.upstream.Extra", "package com.upstream; public interface Extra {}"),
            JavaFileObjects.forSourceString(
                "com.upstream.GoneBase", "package com.upstream; public class GoneBase {}"),
            JavaFileObjects.forSourceString(
                "com.upstream.Sub",
                "package com.upstream; public class Sub extends GoneBase implements Handler {}"),
            annotationType("ClassBounded", "public @interface ClassBounded { Class<?> value(); }"),
            JavaFileObjects.forSourceString(
                "com.upstream.Base3", "package com.upstream; public class Base3 {}"),
            JavaFileObjects.forSourceString(
                "com.upstream.Gone3", "package com.upstream; public class Gone3 extends Base3 {}"),
            JavaFileObjects.forSourceString(
                "com.upstream.Sub3", "package com.upstream; public class Sub3 extends Gone3 {}"),
            annotationType("Supered", "public @interface Supered { Class<? super Sub3> value(); }"),
            JavaFileObjects.forSourceString(
                "com.upstream.Holder2", "package com.upstream; public interface Holder2<T> {}"),
            JavaFileObjects.forSourceString(
                "com.upstream.Gone2",
                "package com.upstream; public interface Gone2 extends CharSequence {}"),
            JavaFileObjects.forSourceString(
                "com.upstream.Foo2",
                "package com.upstream; public class Foo2 implements Holder2<Gone2> {}"),
            annotationType(
                "Generic2",
                "public @interface Generic2 {"
                    + " Class<? extends Holder2<? extends CharSequence>> value(); }"),
            JavaFileObjects.forSourceString(
                "com.upstream.Ordered",
                "package com.upstream; public class Ordered implements Handler, Extra {}"),
            JavaFileObjects.forSourceString(
                "com.upstream.Reversed",
                "package com.upstream; public class Reversed implements Extra, Handler {}"),
            annotationType(
                "OldExchange",
                "@Deprecated @HttpExchange(\"/old\") @Target(ElementType.TYPE)"
                    + " public @interface OldExchange {}"),
            annotationType(
                "Retired",
                "@Deprecated @Target({ElementType.METHOD, ElementType.PARAMETER})"
                    + " public @interface Retired {}"),
            annotationType(
                "Doomed",
                "@Deprecated(forRemoval = true) @Target(ElementType.PARAMETER)"
                    + " public @interface Doomed {}"),
            annotationType(
                "Versioned",
                "public @interface Versioned { @Deprecated String since() default \"\"; }"),
            JavaFileObjects.forSourceString(
                "com.upstream.Legacy",
                """
                package com.upstream;

                /**
                 * Deprecated by its javadoc alone.
                 *
                 * @deprecated use {@link Retired}
                 */
                @java.lang.annotation.Retention(java.lang.annotation.RetentionPolicy.RUNTIME)
                public @interface Legacy {}
                """),
            JavaFileObjects.forSourceString(
                "com.upstream.ExchangeApi",
                "package com.upstream; @org.springframework.web.service.annotation.HttpExchange("
                    + "\"/users\") public interface ExchangeApi {}"));

    /** A run-time annotation type in the base's package, declared as given. */
    private static JavaFileObject annotationType(String name, String declaration) {
      return JavaFileObjects.forSourceString(
          "com.upstream." + name,
          """
          package com.upstream;

          import java.lang.annotation.ElementType;
          import java.lang.annotation.Retention;
          import java.lang.annotation.RetentionPolicy;
          import java.lang.annotation.Target;
          import org.springframework.core.annotation.AliasFor;
          import org.springframework.web.service.annotation.HttpExchange;

          @Retention(RetentionPolicy.RUNTIME)
          %s
          """
              .formatted(declaration));
    }

    /** {@code UsersApi}, a base of the base interface carrying the given type-level annotations. */
    private static JavaFileObject usersApi(String annotations) {
      return JavaFileObjects.forSourceString(
          "com.upstream.UsersApi",
          """
          package com.upstream;

          import org.springframework.web.service.annotation.HttpExchange;

          %s
          public interface UsersApi extends BaseApi {}
          """
              .formatted(annotations));
    }

    /**
     * A client of {@code UsersApi}, and of any other interfaces given, with the given type-level
     * annotations and no {@code @HttpExchange} of its own.
     */
    private static JavaFileObject usersChild(String annotations, String... alsoExtends) {
      return JavaFileObjects.forSourceString(
          "com.downstream.ChildApi",
          """
          package com.downstream;

          import com.upstream.UsersApi;
          import org.higherkindedj.spring.client.HkjHttpClient;

          %s
          @HkjHttpClient
          public interface ChildApi extends UsersApi%s {}
          """
              .formatted(
                  annotations,
                  Stream.of(alsoExtends).map(type -> ", " + type).collect(Collectors.joining())));
    }

    /** The base module with these annotation types, and any other interfaces given. */
    private Path baseWith(String members, JavaFileObject... others) throws IOException {
      return baseModule(
          "",
          members,
          Stream.concat(ANNOTATION_TYPES.stream(), Stream.of(others))
              .toArray(JavaFileObject[]::new));
    }

    private static final String GET_USER =
        """
          @GetExchange("/{id}")
          EitherPath<ApiErr, UserDto> getUser(@PathVariable String id);
        """;

    /**
     * A type-level {@code @HttpExchange} a jar's base gives the client that its native interface
     * cannot carry, or that the processor cannot see. The base's annotations are on {@code
     * UsersApi}, which the client extends; each row names the class files the client's classpath
     * lacks, and the message the processor reports.
     */
    enum TypeLevelRefusal {
      NOT_PUBLIC(
          "composed through a package-private annotation",
          "@LocalExchange",
          List.of(),
          "@HkjHttpClient cannot copy @com.upstream.LocalExchange, the type-level @HttpExchange"
              + " ChildApi inherits from UsersApi, onto ChildApiHttpExchange, the interface Spring"
              + " proxies: it is not public, so ChildApiHttpExchange cannot name it; declare"
              + " @HttpExchange on ChildApi as the client should have it."),
      MISSING(
          "carried by an annotation the classpath lacks, which may be Spring's @HttpExchange",
          "@AbsentExchange",
          List.of("AbsentExchange"),
          "@HkjHttpClient cannot tell whether ChildApi inherits a type-level @HttpExchange from"
              + " UsersApi: UsersApi carries @com.upstream.AbsentExchange, which is not on this"
              + " compilation's classpath; add the dependency that declares it, or declare"
              + " @HttpExchange on ChildApi as the client should have it."),
      MISSING_UNDERNEATH(
          "carried by an annotation composed from one the classpath lacks",
          "@Wrapped",
          List.of("AbsentExchange"),
          "@HkjHttpClient cannot tell whether ChildApi inherits a type-level @HttpExchange from"
              + " UsersApi: UsersApi carries @com.upstream.Wrapped, composed from"
              + " @com.upstream.AbsentExchange, which is not on this compilation's classpath; add"
              + " the dependency that declares it, or declare @HttpExchange on ChildApi as the"
              + " client should have it."),
      TARGET_NARROWED(
          "composed through an annotation the classpath's version no longer admits on a type",
          "@TargetedExchange",
          List.of(),
          List.of(
              annotationType(
                  "TargetedExchange",
                  "@HttpExchange(\"/targeted\") @Target(ElementType.METHOD)"
                      + " public @interface TargetedExchange {}")),
          "@HkjHttpClient cannot copy @com.upstream.TargetedExchange, the type-level @HttpExchange"
              + " ChildApi inherits from UsersApi, onto ChildApiHttpExchange, the interface Spring"
              + " proxies: com.upstream.TargetedExchange on this compilation's classpath no longer"
              + " applies to a type; build against the version of it UsersApi was compiled with, or"
              + " declare @HttpExchange on ChildApi as the client should have it.");

      private final String description;
      private final String annotations;
      private final List<String> deleted;
      private final List<JavaFileObject> replaced;
      private final String message;

      TypeLevelRefusal(
          String description, String annotations, List<String> deleted, String message) {
        this(description, annotations, deleted, List.of(), message);
      }

      TypeLevelRefusal(
          String description,
          String annotations,
          List<String> deleted,
          List<JavaFileObject> replaced,
          String message) {
        this.description = description;
        this.annotations = annotations;
        this.deleted = deleted;
        this.replaced = replaced;
        this.message = message;
      }

      @Override
      public String toString() {
        return description;
      }
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(TypeLevelRefusal.class)
    @DisplayName("a type-level @HttpExchange the client cannot carry, or see, is refused")
    void aTypeLevelExchangeTheClientCannotCarryIsRefused(TypeLevelRefusal refusal)
        throws IOException {
      Path base = baseWith(GET_USER, usersApi(refusal.annotations));
      for (JavaFileObject version : refusal.replaced) {
        layOut(compileAlone(version), base);
      }
      for (String type : refusal.deleted) {
        Files.delete(base.resolve("com/upstream/" + type + ".class"));
      }
      JavaFileObject child = usersChild("");
      Compilation compilation = compiler(base).compile(child);

      // One error, on the client, in place of errors inside generated code or a client that sends
      // its requests somewhere else.
      assertThat(compilation).failed();
      assertThat(compilation).hadErrorContaining(refusal.message).inFile(child);
      assertThat(compilation).hadErrorCount(1);
    }

    /**
     * An annotation a jar's base method carries, on itself or a parameter, that the client's
     * package cannot write and Spring reads. Each row gives the base's methods, the class files the
     * client's classpath lacks or has in another version, and the message the processor reports.
     * The rows that are not public read the modifiers from class files; {@code
     * HkjHttpClientProcessorTest} reads the same shapes from source.
     */
    enum MethodRefusal {
      NOT_PUBLIC(
          "a method's package-private mapping annotation",
          """
            @LocalGet("/{id}")
            EitherPath<ApiErr, UserDto> getUser(@PathVariable String id);
          """,
          List.of(),
          List.of(),
          "'getUser', inherited from 'BaseApi': @HkjHttpClient cannot copy @com.upstream.LocalGet"
              + " onto ChildApiHttpExchange, the interface Spring proxies: it is not public, so"
              + " ChildApiHttpExchange cannot name it; redeclare 'getUser' on ChildApi as the client"
              + " should have it."),
      MISSING(
          "a method's annotation the classpath lacks",
          """
            @GetExchange("/{id}")
            @Absent
            EitherPath<ApiErr, UserDto> getUser(@PathVariable String id);
          """,
          List.of("Absent"),
          List.of(),
          "'getUser', inherited from 'BaseApi': @HkjHttpClient cannot copy @com.upstream.Absent"
              + " onto ChildApiHttpExchange, the interface Spring proxies: it is not on this"
              + " compilation's classpath; add the dependency that declares it, or redeclare"
              + " 'getUser' on ChildApi as the client should have it."),
      VALUE_MISSING(
          "a method's annotation naming an enum the classpath lacks",
          """
            @GetExchange("/{id}")
            @Tiered(Tier.HIGH)
            EitherPath<ApiErr, UserDto> getUser(@PathVariable String id);
          """,
          List.of("Tier"),
          List.of(),
          "'getUser', inherited from 'BaseApi': @HkjHttpClient cannot copy @com.upstream.Tiered"
              + " onto ChildApiHttpExchange, the interface Spring proxies: com.upstream.Tier is not"
              + " on this compilation's classpath; add the dependency that declares it, or redeclare"
              + " 'getUser' on ChildApi as the client should have it."),
      CONSTANT_GONE(
          "a method's annotation naming a constant the classpath's version of its enum lacks",
          """
            @GetExchange("/{id}")
            @Tiered(Tier.HIGH)
            EitherPath<ApiErr, UserDto> getUser(@PathVariable String id);
          """,
          List.of(),
          List.of(
              JavaFileObjects.forSourceString(
                  "com.upstream.Tier", "package com.upstream; public enum Tier { LOW }")),
          "'getUser', inherited from 'BaseApi': @HkjHttpClient cannot copy @com.upstream.Tiered"
              + " onto ChildApiHttpExchange, the interface Spring proxies: com.upstream.Tier on this"
              + " compilation's classpath has no constant HIGH; build against the version of it"
              + " BaseApi was compiled with, or redeclare 'getUser' on ChildApi as the client"
              + " should have it."),
      MEMBER_GONE(
          "a method's annotation setting a member the classpath's version of it lacks",
          """
            @GetExchange("/{id}")
            @Revised(revision = 2)
            EitherPath<ApiErr, UserDto> getUser(@PathVariable String id);
          """,
          List.of(),
          List.of(annotationType("Revised", "public @interface Revised {}")),
          "'getUser', inherited from 'BaseApi': @HkjHttpClient cannot copy @com.upstream.Revised"
              + " onto ChildApiHttpExchange, the interface Spring proxies: com.upstream.Revised on"
              + " this compilation's classpath has no member revision(); build against the version"
              + " of it BaseApi was compiled with, or redeclare 'getUser' on ChildApi as the client"
              + " should have it."),
      MEMBER_RETYPED(
          "a method's annotation setting a member the classpath's version of it declares otherwise",
          """
            @GetExchange("/{id}")
            @Revised(revision = 2)
            EitherPath<ApiErr, UserDto> getUser(@PathVariable String id);
          """,
          List.of(),
          List.of(annotationType("Revised", "public @interface Revised { String revision(); }")),
          "'getUser', inherited from 'BaseApi': @HkjHttpClient cannot copy @com.upstream.Revised"
              + " onto ChildApiHttpExchange, the interface Spring proxies: com.upstream.Revised on"
              + " this compilation's classpath declares revision() as another type; build against"
              + " the version of it BaseApi was compiled with, or redeclare 'getUser' on ChildApi"
              + " as the client should have it."),
      MEMBER_NARROWED(
          "a method's annotation setting a value too large for the type the classpath's version"
              + " declares",
          """
            @GetExchange("/{id}")
            @Revised(revision = 300)
            EitherPath<ApiErr, UserDto> getUser(@PathVariable String id);
          """,
          List.of(),
          List.of(annotationType("Revised", "public @interface Revised { byte revision(); }")),
          "'getUser', inherited from 'BaseApi': @HkjHttpClient cannot copy @com.upstream.Revised"
              + " onto ChildApiHttpExchange, the interface Spring proxies: com.upstream.Revised on"
              + " this compilation's classpath declares revision() as another type; build against"
              + " the version of it BaseApi was compiled with, or redeclare 'getUser' on ChildApi"
              + " as the client should have it."),
      MEMBER_TYPE_MISSING(
          "a method's annotation setting a member the classpath's version of it declares with a"
              + " type the classpath lacks",
          """
            @GetExchange("/{id}")
            @Revised(revision = 2)
            EitherPath<ApiErr, UserDto> getUser(@PathVariable String id);
          """,
          List.of("Grade"),
          List.of(
              annotationType(
                  "Revised", "public @interface Revised { Grade revision(); } enum Grade { LOW }")),
          "'getUser', inherited from 'BaseApi': @HkjHttpClient cannot copy @com.upstream.Revised"
              + " onto ChildApiHttpExchange, the interface Spring proxies: com.upstream.Grade is not"
              + " on this compilation's classpath; add the dependency that declares it, or redeclare"
              + " 'getUser' on ChildApi as the client should have it."),
      DEFAULT_ADDED(
          "a method's annotation whose classpath version adds a member with no default",
          """
            @GetExchange("/{id}")
            @Revised(revision = 2)
            EitherPath<ApiErr, UserDto> getUser(@PathVariable String id);
          """,
          List.of(),
          List.of(
              annotationType(
                  "Revised",
                  "public @interface Revised { int revision() default 0; String since(); }")),
          "'getUser', inherited from 'BaseApi': @HkjHttpClient cannot copy @com.upstream.Revised"
              + " onto ChildApiHttpExchange, the interface Spring proxies: com.upstream.Revised on"
              + " this compilation's classpath declares since() with no default; build against the"
              + " version of it BaseApi was compiled with, or redeclare 'getUser' on ChildApi as the"
              + " client should have it."),
      STRING_TO_CLASS(
          "a method's annotation setting a string where the classpath's version takes a class",
          """
            @GetExchange("/{id}")
            @Named("n")
            EitherPath<ApiErr, UserDto> getUser(@PathVariable String id);
          """,
          List.of(),
          List.of(annotationType("Named", "public @interface Named { Class<?> value(); }")),
          "'getUser', inherited from 'BaseApi': @HkjHttpClient cannot copy @com.upstream.Named"
              + " onto ChildApiHttpExchange, the interface Spring proxies: com.upstream.Named on"
              + " this compilation's classpath declares value() as another type; build against the"
              + " version of it BaseApi was compiled with, or redeclare 'getUser' on ChildApi as the"
              + " client should have it."),
      UNSET_MEMBER_MISSING(
          "a method's annotation leaving to its default a member whose type the classpath lacks",
          """
            @GetExchange("/{id}")
            @Tagged("t")
            EitherPath<ApiErr, UserDto> getUser(@PathVariable String id);
          """,
          List.of("Inner"),
          List.of(),
          "'getUser', inherited from 'BaseApi': @HkjHttpClient cannot copy @com.upstream.Tagged"
              + " onto ChildApiHttpExchange, the interface Spring proxies: com.upstream.Inner, in the"
              + " type of inner(), which @com.upstream.Tagged leaves to its default, is not on this"
              + " compilation's classpath; add the dependency that declares it, or redeclare"
              + " 'getUser' on ChildApi as the client should have it."),
      UNSET_ARRAY_MEMBER_MISSING(
          "a method's annotation leaving to its default an array member whose component type the"
              + " classpath lacks",
          """
            @GetExchange("/{id}")
            @Listed("l")
            EitherPath<ApiErr, UserDto> getUser(@PathVariable String id);
          """,
          List.of("Tier"),
          List.of(),
          "'getUser', inherited from 'BaseApi': @HkjHttpClient cannot copy @com.upstream.Listed"
              + " onto ChildApiHttpExchange, the interface Spring proxies: com.upstream.Tier, in the"
              + " type of tiers(), which @com.upstream.Listed leaves to its default, is not on this"
              + " compilation's classpath; add the dependency that declares it, or redeclare"
              + " 'getUser' on ChildApi as the client should have it."),
      CLASS_BOUND_NARROWED(
          "a method's annotation naming a class the bound of the classpath's version does not"
              + " take",
          """
            @GetExchange("/{id}")
            @Handled(Plain.class)
            EitherPath<ApiErr, UserDto> getUser(@PathVariable String id);
          """,
          List.of(),
          List.of(
              annotationType(
                  "Handled",
                  "public @interface Handled { Class<? extends Handler> value(); }"
                      + " interface Handler {}")),
          "'getUser', inherited from 'BaseApi': @HkjHttpClient cannot copy @com.upstream.Handled"
              + " onto ChildApiHttpExchange, the interface Spring proxies: com.upstream.Handled on"
              + " this compilation's classpath declares value() as java.lang.Class<? extends"
              + " com.upstream.Handler>, which does not take com.upstream.Plain.class; build against"
              + " the version of it BaseApi was compiled with, or redeclare 'getUser' on ChildApi as"
              + " the client should have it."),
      SUPERTYPE_MISSING(
          "a method's annotation naming a class whose supertype the classpath lacks, so its bound"
              + " cannot be read",
          """
            @GetExchange("/{id}")
            @Bounded(Strong.class)
            EitherPath<ApiErr, UserDto> getUser(@PathVariable String id);
          """,
          List.of("Middle"),
          List.of(),
          "'getUser', inherited from 'BaseApi': @HkjHttpClient cannot copy @com.upstream.Bounded"
              + " onto ChildApiHttpExchange, the interface Spring proxies: com.upstream.Middle, a"
              + " supertype of com.upstream.Strong, is not on this compilation's classpath; add the"
              + " dependency that declares it, or redeclare 'getUser' on ChildApi as the client"
              + " should have it."),
      INTERFACE_MISSING_FIRST(
          "a method's annotation naming a class that implements an interface the classpath lacks"
              + " before the one its member's bound names",
          """
            @GetExchange("/{id}")
            @Bounded(Reversed.class)
            EitherPath<ApiErr, UserDto> getUser(@PathVariable String id);
          """,
          List.of("Extra"),
          List.of(),
          "'getUser', inherited from 'BaseApi': @HkjHttpClient cannot copy @com.upstream.Bounded"
              + " onto ChildApiHttpExchange, the interface Spring proxies: com.upstream.Extra, a"
              + " supertype of com.upstream.Reversed, is not on this compilation's classpath; add the"
              + " dependency that declares it, or redeclare 'getUser' on ChildApi as the client"
              + " should have it."),
      SUPERCLASS_MISSING_FIRST(
          "a method's annotation naming a class whose missing superclass javac meets before the"
              + " interface its member's bound names",
          """
            @GetExchange("/{id}")
            @Bounded(Sub.class)
            EitherPath<ApiErr, UserDto> getUser(@PathVariable String id);
          """,
          List.of("GoneBase"),
          List.of(),
          "'getUser', inherited from 'BaseApi': @HkjHttpClient cannot copy @com.upstream.Bounded"
              + " onto ChildApiHttpExchange, the interface Spring proxies: com.upstream.GoneBase, a"
              + " supertype of com.upstream.Sub, is not on this compilation's classpath; add the"
              + " dependency that declares it, or redeclare 'getUser' on ChildApi as the client"
              + " should have it."),
      CLASS_BOUND_IGNORES_INTERFACES(
          "a method's annotation naming a class its member's class bound does not take, whose"
              + " missing interface javac never reads",
          """
            @GetExchange("/{id}")
            @ClassBounded(Ordered.class)
            EitherPath<ApiErr, UserDto> getUser(@PathVariable String id);
          """,
          List.of("Extra"),
          List.of(
              annotationType(
                  "ClassBounded",
                  "public @interface ClassBounded { Class<? extends Number> value(); }")),
          "'getUser', inherited from 'BaseApi': @HkjHttpClient cannot copy"
              + " @com.upstream.ClassBounded onto ChildApiHttpExchange, the interface Spring"
              + " proxies: com.upstream.ClassBounded on this compilation's classpath declares"
              + " value() as java.lang.Class<? extends java.lang.Number>, which does not take"
              + " com.upstream.Ordered.class; build against the version of it BaseApi was compiled"
              + " with, or redeclare 'getUser' on ChildApi as the client should have it."),
      SUPER_BOUND_SUPERTYPE_MISSING(
          "a method's annotation naming a class javac looks for among the supertypes of a super"
              + " bound, one of which the classpath lacks",
          """
            @GetExchange("/{id}")
            @Supered(Base3.class)
            EitherPath<ApiErr, UserDto> getUser(@PathVariable String id);
          """,
          List.of("Gone3"),
          List.of(),
          "'getUser', inherited from 'BaseApi': @HkjHttpClient cannot copy @com.upstream.Supered"
              + " onto ChildApiHttpExchange, the interface Spring proxies: com.upstream.Gone3, a"
              + " supertype of com.upstream.Sub3, is not on this compilation's classpath; add the"
              + " dependency that declares it, or redeclare 'getUser' on ChildApi as the client"
              + " should have it."),
      TYPE_ARGUMENT_MISSING(
          "a method's annotation naming a class whose supertype's type argument the bound needs"
              + " and the classpath lacks",
          """
            @GetExchange("/{id}")
            @Generic2(Foo2.class)
            EitherPath<ApiErr, UserDto> getUser(@PathVariable String id);
          """,
          List.of("Gone2"),
          List.of(),
          "'getUser', inherited from 'BaseApi': @HkjHttpClient cannot copy @com.upstream.Generic2"
              + " onto ChildApiHttpExchange, the interface Spring proxies: com.upstream.Gone2, in a"
              + " supertype of com.upstream.Foo2, is not on this compilation's classpath; add the"
              + " dependency that declares it, or redeclare 'getUser' on ChildApi as the client"
              + " should have it."),
      ARRAY_SUPERTYPE_MISSING(
          "a method's annotation naming an array of a class whose supertype the classpath lacks",
          """
            @GetExchange("/{id}")
            @Arrayed(Strong[].class)
            EitherPath<ApiErr, UserDto> getUser(@PathVariable String id);
          """,
          List.of("Middle"),
          List.of(),
          "'getUser', inherited from 'BaseApi': @HkjHttpClient cannot copy @com.upstream.Arrayed"
              + " onto ChildApiHttpExchange, the interface Spring proxies: com.upstream.Middle, a"
              + " supertype of com.upstream.Strong, is not on this compilation's classpath; add the"
              + " dependency that declares it, or redeclare 'getUser' on ChildApi as the client"
              + " should have it."),
      BOUND_TYPE_MISSING(
          "a method's annotation whose member the classpath's version bounds by a type it lacks",
          """
            @GetExchange("/{id}")
            @Bounded(Strong.class)
            EitherPath<ApiErr, UserDto> getUser(@PathVariable String id);
          """,
          List.of("Gone"),
          List.of(
              annotationType(
                  "Bounded",
                  "public @interface Bounded { Class<? extends Gone> value(); } interface Gone {}")),
          "'getUser', inherited from 'BaseApi': @HkjHttpClient cannot copy @com.upstream.Bounded"
              + " onto ChildApiHttpExchange, the interface Spring proxies: com.upstream.Gone, in the"
              + " bound of value(), which @com.upstream.Bounded declares, is not on this"
              + " compilation's classpath; add the dependency that declares it, or redeclare"
              + " 'getUser' on ChildApi as the client should have it."),
      TARGET_NARROWED(
          "a method's annotation the classpath's version no longer admits on a method",
          """
            @GetExchange("/{id}")
            @Marker
            EitherPath<ApiErr, UserDto> getUser(@PathVariable String id);
          """,
          List.of(),
          List.of(
              annotationType("Marker", "@Target(ElementType.FIELD) public @interface Marker {}")),
          "'getUser', inherited from 'BaseApi': @HkjHttpClient cannot copy @com.upstream.Marker"
              + " onto ChildApiHttpExchange, the interface Spring proxies: com.upstream.Marker on"
              + " this compilation's classpath no longer applies to a method; build against the"
              + " version of it BaseApi was compiled with, or redeclare 'getUser' on ChildApi as the"
              + " client should have it."),
      PARAMETER_TARGET_NARROWED(
          "a parameter's annotation the classpath's version no longer admits on a parameter",
          """
            @GetExchange("/{id}")
            EitherPath<ApiErr, UserDto> getUser(@PathVariable @Bound String id);
          """,
          List.of(),
          List.of(
              annotationType("Bound", "@Target(ElementType.METHOD) public @interface Bound {}")),
          "'getUser', inherited from 'BaseApi': @HkjHttpClient cannot copy @com.upstream.Bound on"
              + " parameter 'id' onto ChildApiHttpExchange, the interface Spring proxies:"
              + " com.upstream.Bound on this compilation's classpath no longer applies to a"
              + " parameter; build against the version of it BaseApi was compiled with, or"
              + " redeclare 'getUser' on ChildApi as the client should have it."),
      PARAMETER_NOT_PUBLIC(
          "a parameter's package-private annotation",
          """
            @GetExchange("/{id}")
            EitherPath<ApiErr, UserDto> getUser(@PathVariable @LocalBinding String id);
          """,
          List.of(),
          List.of(),
          "'getUser', inherited from 'BaseApi': @HkjHttpClient cannot copy"
              + " @com.upstream.LocalBinding on parameter 'id' onto ChildApiHttpExchange, the"
              + " interface Spring proxies: it is not public, so ChildApiHttpExchange cannot name it;"
              + " redeclare 'getUser' on ChildApi as the client should have it."),
      PARAMETER_VALUE_NOT_PUBLIC(
          "a parameter's annotation naming a package-private class",
          """
            @GetExchange("/{id}")
            EitherPath<ApiErr, UserDto> getUser(@PathVariable @Handled(Hidden.class) String id);
          """,
          List.of(),
          List.of(),
          "'getUser', inherited from 'BaseApi': @HkjHttpClient cannot copy @com.upstream.Handled"
              + " on parameter 'id' onto ChildApiHttpExchange, the interface Spring proxies:"
              + " com.upstream.Hidden is not public, so ChildApiHttpExchange cannot name it; redeclare"
              + " 'getUser' on ChildApi as the client should have it."),
      PARAMETER_MISSING(
          "a parameter's annotation the classpath lacks",
          """
            @GetExchange("/{id}")
            EitherPath<ApiErr, UserDto> getUser(@PathVariable @Absent String id);
          """,
          List.of("Absent"),
          List.of(),
          "'getUser', inherited from 'BaseApi': @HkjHttpClient cannot copy @com.upstream.Absent"
              + " on parameter 'id' onto ChildApiHttpExchange, the interface Spring proxies: it is"
              + " not on this compilation's classpath; add the dependency that declares it, or"
              + " redeclare 'getUser' on ChildApi as the client should have it.");

      private final String description;
      private final String members;
      private final List<String> deleted;
      private final List<JavaFileObject> replaced;
      private final String message;

      MethodRefusal(
          String description,
          String members,
          List<String> deleted,
          List<JavaFileObject> replaced,
          String message) {
        this.description = description;
        this.members = members;
        this.deleted = deleted;
        this.replaced = replaced;
        this.message = message;
      }

      @Override
      public String toString() {
        return description;
      }
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(MethodRefusal.class)
    @DisplayName("a method's or parameter's annotation the client cannot write is refused")
    void aMethodAnnotationTheClientCannotWriteIsRefused(MethodRefusal refusal) throws IOException {
      Path base = baseWith(refusal.members);
      for (JavaFileObject version : refusal.replaced) {
        layOut(compileAlone(version), base);
      }
      for (String type : refusal.deleted) {
        Files.delete(base.resolve("com/upstream/" + type + ".class"));
      }
      Compilation compilation = compiler(base).compile(CHILD);

      // One error, on the client, in place of errors inside generated code.
      assertThat(compilation).failed();
      assertThat(compilation).hadErrorContaining(refusal.message).inFile(CHILD);
      assertThat(compilation).hadErrorCount(1);
    }

    @Test
    @DisplayName("a method's annotation whose target names a constant this JDK lacks is refused")
    void aMethodAnnotationTargetingAConstantThisJdkLacksIsRefused() throws IOException {
      // As a later JDK may write it: Marker names METHOD beside a constant this JDK's ElementType
      // lacks. javac refuses it wherever it checks a declaration that carries it, so a copy on the
      // generated interface's method would fail there.
      Path base =
          baseWith(
              """
                @GetExchange("/{id}")
                @Marker
                EitherPath<ApiErr, UserDto> getUser(@PathVariable String id);
              """);
      retarget(base.resolve("com/upstream/Marker.class"), "FUTURE_KIND", "METHOD");
      Compilation compilation = compiler(base).compile(CHILD);

      assertThat(compilation).failed();
      assertThat(compilation)
          .hadErrorContaining(
              "'getUser', inherited from 'BaseApi': @HkjHttpClient cannot copy @com.upstream.Marker"
                  + " onto ChildApiHttpExchange, the interface Spring proxies: com.upstream.Marker"
                  + " names FUTURE_KIND in its @Target, an ElementType constant this JDK lacks;"
                  + " build against a version of it made for this JDK, or redeclare 'getUser' on"
                  + " ChildApi as the client should have it.")
          .inFile(CHILD);
      assertThat(compilation).hadErrorCount(1);
    }

    @Test
    @DisplayName("one a base in source carries is javac's to refuse, and the client waits for none")
    void aTargetConstantThisJdkLacksOnASourceBaseIsJavacsToRefuse() throws IOException {
      // BaseApi is compiled beside the client this time, so javac checks @Marker where BaseApi
      // carries it and refuses it there. The client adds no refusal of its own, leaves @Marker off
      // its copy, and waits for no later round, since none can bring the constant.
      String members =
          """
            @GetExchange("/{id}")
            @Marker
            EitherPath<ApiErr, UserDto> getUser(@PathVariable String id);
          """;
      Path base = baseWith(members);
      retarget(base.resolve("com/upstream/Marker.class"), "FUTURE_KIND", "METHOD");
      List<JavaFileObject> sources = baseSources(members);
      JavaFileObject baseApi = sources.getLast();
      Compilation compilation = compiler(base).compile(baseApi, CHILD);

      assertThat(compilation).failed();
      assertThat(compilation)
          .hadErrorContaining("annotation @com.upstream.Marker has an unknown attribute named")
          .inFile(baseApi);
      assertThat(compilation).hadErrorCount(1);
    }

    @Test
    @DisplayName("a retention policy this JDK lacks reads as CLASS, which Spring never reads")
    void aRetentionPolicyThisJdkLacksReadsAsClass() throws IOException {
      // As a later JDK may write it: Tiered's @Retention names a policy this JDK's RetentionPolicy
      // lacks, which javac takes as CLASS. The client cannot write @Tiered, whose enum the
      // classpath lacks, so it leaves it off, as for any annotation retained for the compiler
      // alone, where it refuses one retained at run time.
      Path base =
          baseWith(
              """
                @GetExchange("/{id}")
                @Tiered(Tier.HIGH)
                EitherPath<ApiErr, UserDto> getUser(@PathVariable String id);
              """);
      retain(base.resolve("com/upstream/Tiered.class"), "FUTURE_POLICY");
      Files.delete(base.resolve("com/upstream/Tier.class"));
      Compilation compilation = compiler(base).compile(CHILD);

      assertThat(compilation).succeeded();
      Assertions.assertThat(generatedSource(compilation, "com.downstream.ChildApiHttpExchange"))
          .doesNotContain("Tiered");
    }

    @Test
    @DisplayName("without a file-object lookup, one from another version waits as in source")
    void withoutAFileObjectLookupAnotherVersionWaits() throws IOException {
      MethodRefusal skewed = MethodRefusal.TARGET_NARROWED;
      Path base = baseWith(skewed.members);
      for (JavaFileObject version : skewed.replaced) {
        layOut(compileAlone(version), base);
      }
      Compilation compilation =
          compiler(base)
              .withProcessors(withoutFileObjectLookup(new HkjHttpClientProcessor()))
              .compile(CHILD);

      // Unable to confirm that BaseApi came from a class file, the processor reads it as source,
      // where another version of a type is javac's to report: the client waits, as for a missing
      // type, and the last round names the type, in place of a refusal that tells the author to
      // build against the version a class file was compiled with.
      assertThat(compilation).failed();
      assertThat(compilation)
          .hadErrorContaining(
              "@HkjHttpClient generated nothing for ChildApi, as no round of this compilation"
                  + " resolved what it names: com.upstream.Marker.")
          .inFile(CHILD);
      Assertions.assertThat(compilation.errors())
          .noneMatch(error -> error.getMessage(null).contains("build against the version"));
    }

    @Test
    @DisplayName("one written against another version that javac takes as written is copied")
    void aValueJavacTakesAsWrittenIsCopied() throws IOException {
      // An int where the classpath's member is now a long, an int and a char that fit where it is
      // now a byte or a short, and a single string where it now takes an array of them, are
      // written as javac takes them in source, so the copy compiles against the version here, and
      // means what it meant.
      Path base =
          baseWith(
              """
                @GetExchange("/{id}")
                @Widened(n = 2, text = "t", small = 3, letter = 'c')
                EitherPath<ApiErr, UserDto> getUser(@PathVariable String id);
              """);
      layOut(
          compileAlone(
              annotationType(
                  "Widened",
                  "public @interface Widened { long n(); String[] text(); byte small();"
                      + " short letter(); }")),
          base);
      Compilation compilation = compiler(base).compile(CHILD);

      assertThat(compilation).succeeded();
      Assertions.assertThat(generatedSource(compilation, "com.downstream.ChildApiHttpExchange"))
          .containsPattern(
              "@Widened\\(\\s*n = 2,\\s*text = \"t\",\\s*small = 3,\\s*letter = 'c'\\s*\\)");
    }

    @Test
    @DisplayName("one whose class values the classpath's version still takes is copied")
    void aClassValueTheBoundStillTakesIsCopied() throws IOException {
      // int.class is a Class<Integer>, which a member bounded by Number takes, and void.class a
      // Class<Void>. A version that narrows a bound the values still meet changes nothing, and
      // neither does one that keeps a type for each member left to its default.
      Path base =
          baseWith(
              """
                @GetExchange("/{id}")
                @Counted(value = int.class, unit = void.class)
                @Tagged("t")
                EitherPath<ApiErr, UserDto> getUser(@PathVariable String id);
              """);
      layOut(
          compileAlone(
              annotationType(
                  "Counted",
                  "public @interface Counted { Class<? extends Number> value();"
                      + " Class<? super Void> unit(); }")),
          base);
      Compilation compilation = compiler(base).compile(CHILD);

      assertThat(compilation).succeeded();
      Assertions.assertThat(generatedSource(compilation, "com.downstream.ChildApiHttpExchange"))
          .containsPattern("@Counted\\(\\s*value = int.class,\\s*unit = void.class\\s*\\)")
          .contains("@Tagged(\"t\")");
    }

    @Test
    @DisplayName("a type-use annotation the client writes at type level is copied")
    void aTypeUseAnnotationAtTypeLevelIsCopied() throws IOException {
      // A TYPE_USE target admits a type declaration too, so the native interface carries it.
      Path base = baseWith(GET_USER, usersApi("@HttpExchange(\"/users\")"));
      Compilation compilation = compiler(base).compile(usersChild("@com.upstream.Kept"));

      assertThat(compilation).succeeded();
      Assertions.assertThat(generatedSource(compilation, "com.downstream.ChildApiHttpExchange"))
          .contains("@Kept");
    }

    @Test
    @DisplayName("one leaving to its default constants of an enum the classpath lacks is copied")
    void aDefaultConstantOfAMissingEnumIsCopied() throws IOException {
      // javac warns of each unknown constant where it reads Graded and Ranked, copied or not, and
      // compiles the copy, so the client is not refused for them. An annotation, or an empty array,
      // left to its default is refused instead, as javac cannot compile a copy whose member type it
      // lacks.
      Path base =
          baseWith(
              """
                @GetExchange("/{id}")
                @Graded("g")
                @Ranked("r")
                EitherPath<ApiErr, UserDto> getUser(@PathVariable String id);
              """);
      Files.delete(base.resolve("com/upstream/Tier.class"));
      Compilation compilation = compiler(base).compile(CHILD);

      assertThat(compilation).succeeded();
      Assertions.assertThat(generatedSource(compilation, "com.downstream.ChildApiHttpExchange"))
          .contains("@Graded(\"g\")")
          .contains("@Ranked(\"r\")");
    }

    @Test
    @DisplayName("one naming a class javac reaches its bound through before a missing interface")
    void aClassThatMeetsItsBoundBeforeAMissingInterfaceIsCopied() throws IOException {
      // javac looks for Handler among Ordered's interfaces in the order declared, and finds it
      // before Extra, which the classpath lacks and which it then never reads.
      Path base =
          baseWith(
              """
                @GetExchange("/{id}")
                @Bounded(Ordered.class)
                EitherPath<ApiErr, UserDto> getUser(@PathVariable String id);
              """);
      Files.delete(base.resolve("com/upstream/Extra.class"));
      Compilation compilation = compiler(base).compile(CHILD);

      assertThat(compilation).succeeded();
      Assertions.assertThat(generatedSource(compilation, "com.downstream.ChildApiHttpExchange"))
          .contains("@Bounded(Ordered.class)");
    }

    @Test
    @DisplayName("one whose type the classpath has as a class, not an annotation, is left off")
    void anAnnotationWhoseTypeIsNoLongerOneIsLeftOff() throws IOException {
      // javac keeps a marker annotation whose type is now a class, and Spring cannot read a class
      // as an annotation, so the copy leaves it off in place of writing what would not compile.
      Path base =
          baseWith(
              """
                @GetExchange("/{id}")
                @Absent
                EitherPath<ApiErr, UserDto> getUser(@PathVariable String id);
              """);
      layOut(
          compileAlone(
              JavaFileObjects.forSourceString(
                  "com.upstream.Absent", "package com.upstream; public class Absent {}")),
          base);
      Compilation compilation = compiler(base).compile(CHILD);

      assertThat(compilation).succeeded();
      Assertions.assertThat(generatedSource(compilation, "com.downstream.ChildApiHttpExchange"))
          .doesNotContain("Absent");
    }

    @Test
    @DisplayName("one left off plays no part in whether two declarations of a method agree")
    void aLeftOffAnnotationDoesNotSplitTwoDeclarations() throws IOException {
      // The client implements getUser once for BaseApi's and LeftApi's, which differ only in a
      // CLASS-retained annotation the classpath lacks, which the generated client leaves off.
      Path base =
          baseWith(
              GET_USER,
              JavaFileObjects.forSourceString(
                  "com.upstream.LeftApi",
                  """
                  package com.upstream;

                  import org.higherkindedj.hkt.effect.EitherPath;
                  import org.springframework.web.bind.annotation.PathVariable;
                  import org.springframework.web.service.annotation.GetExchange;

                  public interface LeftApi {
                    @GetExchange("/{id}")
                    @ClassOnly
                    EitherPath<ApiErr, UserDto> getUser(@PathVariable String id);
                  }
                  """));
      Files.delete(base.resolve("com/upstream/ClassOnly.class"));
      Compilation compilation =
          compiler(base)
              .compile(
                  JavaFileObjects.forSourceString(
                      "com.downstream.ChildApi",
                      """
                      package com.downstream;

                      import com.upstream.BaseApi;
                      import com.upstream.LeftApi;
                      import org.higherkindedj.spring.client.HkjHttpClient;
                      import org.springframework.web.service.annotation.HttpExchange;

                      @HttpExchange("/users")
                      @HkjHttpClient
                      public interface ChildApi extends BaseApi, LeftApi {}
                      """));

      assertThat(compilation).succeeded();
    }

    @Test
    @DisplayName("one a later declaration carries that the client cannot copy splits the two")
    void aRefusedAnnotationOnALaterDeclarationSplitsTwoDeclarations() throws IOException {
      // The client implements getUser once, following BaseApi's. LeftApi's carries a run-time
      // annotation the classpath lacks, which Spring would read and the client cannot write, so it
      // counts as one the client writes: the two are refused as different, not the annotation left
      // off as one Spring never reads would be.
      Path base =
          baseWith(
              GET_USER,
              JavaFileObjects.forSourceString(
                  "com.upstream.LeftApi",
                  """
                  package com.upstream;

                  import org.higherkindedj.hkt.effect.EitherPath;
                  import org.springframework.web.bind.annotation.PathVariable;
                  import org.springframework.web.service.annotation.GetExchange;

                  public interface LeftApi {
                    @GetExchange("/{id}")
                    @Absent
                    EitherPath<ApiErr, UserDto> getUser(@PathVariable String id);
                  }
                  """));
      Files.delete(base.resolve("com/upstream/Absent.class"));
      JavaFileObject child =
          JavaFileObjects.forSourceString(
              "com.downstream.ChildApi",
              """
              package com.downstream;

              import com.upstream.BaseApi;
              import com.upstream.LeftApi;
              import org.higherkindedj.spring.client.HkjHttpClient;
              import org.springframework.web.service.annotation.HttpExchange;

              @HttpExchange("/users")
              @HkjHttpClient
              public interface ChildApi extends BaseApi, LeftApi {}
              """);
      Compilation compilation = compiler(base).compile(child);

      assertThat(compilation).failed();
      assertThat(compilation)
          .hadErrorContaining(
              "which the generated client would write differently: the method's @Absent differs.")
          .inFile(child);
    }

    @Test
    @DisplayName("one left off that shares a simple name with one copied plays no part either")
    void aLeftOffAnnotationSharingASimpleNameDoesNotSplitTwoDeclarations() throws IOException {
      // LeftApi's getUser also carries a CLASS-retained com.upstream.GetExchange, and its parameter
      // a com.upstream.PathVariable, both missing and left off. Only what the client copies names
      // a part, so Spring's two are named alike on both declarations.
      Path base =
          baseWith(
              GET_USER,
              classOnly("GetExchange"),
              classOnly("PathVariable"),
              JavaFileObjects.forSourceString(
                  "com.upstream.LeftApi",
                  """
                  package com.upstream;

                  import org.higherkindedj.hkt.effect.EitherPath;
                  import org.springframework.web.bind.annotation.PathVariable;
                  import org.springframework.web.service.annotation.GetExchange;

                  public interface LeftApi {
                    @GetExchange("/{id}")
                    @com.upstream.GetExchange
                    EitherPath<ApiErr, UserDto> getUser(
                        @PathVariable @com.upstream.PathVariable String id);
                  }
                  """));
      Files.delete(base.resolve("com/upstream/GetExchange.class"));
      Files.delete(base.resolve("com/upstream/PathVariable.class"));
      Compilation compilation =
          compiler(base)
              .compile(
                  JavaFileObjects.forSourceString(
                      "com.downstream.ChildApi",
                      """
                      package com.downstream;

                      import com.upstream.BaseApi;
                      import com.upstream.LeftApi;
                      import org.higherkindedj.spring.client.HkjHttpClient;
                      import org.springframework.web.service.annotation.HttpExchange;

                      @HttpExchange("/users")
                      @HkjHttpClient
                      public interface ChildApi extends BaseApi, LeftApi {}
                      """));

      assertThat(compilation).succeeded();
    }

    /** A CLASS-retained annotation type in the base's package, as a tooling jar provides. */
    private static JavaFileObject classOnly(String name) {
      return JavaFileObjects.forSourceString(
          "com.upstream." + name,
          "package com.upstream; @java.lang.annotation.Retention("
              + "java.lang.annotation.RetentionPolicy.CLASS) public @interface "
              + name
              + " {}");
    }

    @Test
    @DisplayName("one the client carries itself that it cannot look into is copied as it stands")
    void theClientsOwnUnreadableAnnotationIsCopiedBesideABasesExchange() throws IOException {
      // The client's own annotations are all copied, so whatever Spring reads through @Wrapped it
      // reads on the generated interface too. Should that be an @HttpExchange, Spring refuses the
      // two at startup, as it refuses any two that differ; the processor need not.
      Path base = baseWith(GET_USER, usersApi("@HttpExchange(\"/users\")"));
      Files.delete(base.resolve("com/upstream/AbsentExchange.class"));
      Compilation compilation = compiler(base).compile(usersChild("@com.upstream.Wrapped"));

      assertThat(compilation).succeeded();
      Assertions.assertThat(generatedSource(compilation, "com.downstream.ChildApiHttpExchange"))
          .containsPattern("@Wrapped\\s+@HttpExchange\\(\"/users\"\\)");
    }

    @Test
    @DisplayName("a missing one its class file keeps for the compiler alone is left off a method")
    void aMissingClassRetainedAnnotationIsLeftOffAMethod() throws IOException {
      // Spring never reads a CLASS-retained annotation, as a compileOnly tooling jar provides on a
      // method or a parameter, so leaving it off changes nothing the client sends.
      Path base =
          baseWith(
              """
                @GetExchange("/{id}")
                @ClassOnly
                EitherPath<ApiErr, UserDto> getUser(@PathVariable @ClassOnly String id);
              """);
      Files.delete(base.resolve("com/upstream/ClassOnly.class"));
      Compilation compilation = compiler(base).compile(CHILD);

      assertThat(compilation).succeeded();
      Assertions.assertThat(generatedSource(compilation, "com.downstream.ChildApiHttpExchange"))
          .contains("ResponseEntity<UserDto> getUser(@PathVariable(\"id\") String id)")
          .doesNotContain("ClassOnly");
    }

    @Test
    @DisplayName("a deprecated one is copied with its warning suppressed")
    void aDeprecatedAnnotationIsCopiedWithItsWarningSuppressed() throws IOException {
      // Spring 7 deprecates its own @Nullable, so a base written against Spring 6 carries one on
      // each optional parameter. A deprecated member counts too, as javac reports one where it is
      // set, and so does a deprecation written as a javadoc tag, which javac keeps in the class
      // file.
      Path base =
          baseWith(
              """
                @GetExchange("/{id}")
                @Retired
                EitherPath<ApiErr, UserDto> getUser(
                    @PathVariable @org.springframework.lang.Nullable @Doomed String id);

                @GetExchange("/{id}/profile")
                @Versioned(since = "1")
                EitherPath<ApiErr, UserDto> getProfile(@PathVariable String id);

                @GetExchange("/{id}/settings")
                @Legacy
                EitherPath<ApiErr, UserDto> getSettings(@PathVariable String id);
              """,
              usersApi("@OldExchange"));
      List<String> lint = List.of("-Xlint:deprecation", "-Xlint:removal");
      Compilation compilation = compiler(base).withOptions(lint).compile(usersChild(""));

      assertThat(compilation).succeeded();
      assertThat(compilation).hadWarningCount(0);
      Assertions.assertThat(generatedSource(compilation, "com.downstream.ChildApiHttpExchange"))
          .containsPattern("@OldExchange\\s+@SuppressWarnings\\(\"deprecation\"\\)\\s+public")
          .containsPattern(
              "@GetExchange\\(\"/\\{id}\"\\)\\s+@Retired\\s+@SuppressWarnings\\(\"deprecation\"\\)")
          .containsPattern(
              "@Versioned\\(\\s*since = \"1\"\\s*\\)\\s+@SuppressWarnings\\(\"deprecation\"\\)")
          .containsPattern("@Legacy\\s+@SuppressWarnings\\(\"deprecation\"\\)")
          .containsPattern(
              "@PathVariable\\(\"id\"\\) @Nullable @Doomed"
                  + " @SuppressWarnings\\(\\{\\s*\"deprecation\",\\s*\"removal\"\\s*}\\) String id");

      // The control: the same annotations, written in the client's own package, draw the warnings
      // the generated interface must not.
      Compilation written =
          compiler(base)
              .withOptions(lint)
              .compile(
                  JavaFileObjects.forSourceString(
                      "com.downstream.Written",
                      """
                      package com.downstream;

                      @com.upstream.OldExchange
                      interface Written {
                        @com.upstream.Retired
                        void get(@com.upstream.Doomed String id);

                        @com.upstream.Versioned(since = "1")
                        void getProfile();

                        @com.upstream.Legacy
                        void getSettings();
                      }
                      """));
      assertThat(written).hadWarningContaining("OldExchange in com.upstream has been deprecated");
      assertThat(written).hadWarningContaining("Retired in com.upstream has been deprecated");
      assertThat(written)
          .hadWarningContaining(
              "Doomed in com.upstream has been deprecated and marked for removal");
      assertThat(written)
          .hadWarningContaining("since() in com.upstream.Versioned has been deprecated");
      assertThat(written).hadWarningContaining("Legacy in com.upstream has been deprecated");
    }

    @Test
    @DisplayName("a base's @HttpExchange is copied past another annotation the classpath lacks")
    void aMissingAnnotationBesideAnHttpExchangeIsPassedOver() throws IOException {
      Path base = baseWith(GET_USER, usersApi("@Absent @HttpExchange(\"/users\")"));
      Files.delete(base.resolve("com/upstream/Absent.class"));
      Compilation compilation = compiler(base).compile(usersChild(""));

      // Spring reads UsersApi's @HttpExchange whatever else UsersApi carries, so the search ends
      // there, and the missing annotation, which is not copied, does not matter.
      assertThat(compilation).succeeded();
      Assertions.assertThat(generatedSource(compilation, "com.downstream.ChildApiHttpExchange"))
          .contains("@HttpExchange(\"/users\")")
          .doesNotContain("Absent");
    }

    @Test
    @DisplayName("a missing annotation its class file keeps for the compiler alone is passed over")
    void aMissingClassRetainedAnnotationIsPassedOver() throws IOException {
      // A CLASS-retained annotation, as a compileOnly tooling jar provides, is in UsersApi's class
      // file for the compiler alone, so Spring never reads it, and the search goes on to the next
      // base, as Spring's does.
      Path base = baseWith(GET_USER, usersApi("@ClassOnly"));
      Files.delete(base.resolve("com/upstream/ClassOnly.class"));
      Compilation compilation = compiler(base).compile(usersChild("", "com.upstream.ExchangeApi"));

      assertThat(compilation).succeeded();
      Assertions.assertThat(generatedSource(compilation, "com.downstream.ChildApiHttpExchange"))
          .contains("@HttpExchange(\"/users\")")
          .doesNotContain("ClassOnly");
    }
  }

  @Nested
  @DisplayName(
      "a deprecated method or type a jar's base declares, restated with its warning"
          + " suppressed")
  class DeprecatedSignatureSuppression {

    @ParameterizedTest(name = "{0}")
    @EnumSource(DeprecatedSignatures.Shape.class)
    @DisplayName("each compiles under every lint and -Werror")
    void compilesClean(DeprecatedSignatures.Shape shape) throws IOException {
      // javac reads the base's deprecations from its class files, a javadoc tag's included.
      assertCompiledCleanFromAJar(shape);
    }
  }

  @Nested
  @DisplayName(
      "a varargs parameter or a raw type a jar's base declares, restated in the client's shape"
          + " with no warning")
  class VarargsAndRawSignatureRestating {

    @ParameterizedTest(name = "{0}")
    @EnumSource(VarargsAndRawSignatures.Shape.class)
    @DisplayName("each compiles under every lint and -Werror")
    void compilesClean(VarargsAndRawSignatures.Shape shape) throws IOException {
      // A suppression the base writes is gone from its class files.
      assertCompiledCleanFromAJar(shape);
    }
  }

  /** Compiles the row's base module on its own, then the client against its class files. */
  private void assertCompiledCleanFromAJar(RestatedSignature row) throws IOException {
    Compilation base =
        javac()
            .withProcessors()
            .withOptions("-parameters")
            .withClasspath(TEST_CLASSPATH)
            .compile(row.baseSources());
    assertThat(base).succeeded();
    Path dir = Files.createTempDirectory(tmp, "base");
    layOut(base, dir);
    Compilation compilation =
        compiler(dir).withOptions(RestatedSignature.LINT).compile(row.client());

    RestatedSignature.assertCompiledClean(row, compilation);
  }

  @Test
  @DisplayName("an inherited method with an unsupported return type is reported on the client")
  void inheritedUnsupportedReturnIsReportedOnTheClient() throws IOException {
    Compilation compilation =
        compiler(
                baseModule(
                    """
                      @GetExchange("/{id}")
                      UserDto getUser(@PathVariable String id);
                    """))
            .compile(CHILD);

    assertThat(compilation).failed();
    assertThat(compilation)
        .hadErrorContaining(
            "'getUser', inherited from 'BaseApi': Unsupported @HkjHttpClient return type.")
        .inFile(CHILD);
  }

  @Test
  @DisplayName("without a file-object lookup, a missing inherited type is reported as unresolved")
  void unsupportedFileObjectLookupReportsTheMissingTypeAsUnresolved() throws IOException {
    Path base =
        baseModule(
            """
              @GetExchange("/{id}")
              @OnStatus(value = 404, error = com.upstream.errors.Gone.class)
              EitherPath<ApiErr, UserDto> getUser(@PathVariable String id);
            """);
    Files.delete(base.resolve("com/upstream/errors/Gone.class"));
    Compilation compilation =
        compiler(base)
            .withProcessors(withoutFileObjectLookup(new HkjHttpClientProcessor()))
            .compile(CHILD);

    // Elements.getFileObjectOf is a default method javac overrides and another compiler may not.
    // Without it the processor cannot confirm the method came from a class file, so it reads the
    // method as source: the client waits for a round to bring the type, and the last round says
    // none did, rather than abandoning the client on the unsupported operation.
    assertThat(compilation).failed();
    assertThat(compilation)
        .hadErrorContaining(
            "@HkjHttpClient generated nothing for ChildApi, as no round of this compilation"
                + " resolved what it names: com.upstream.errors.Gone.")
        .inFile(CHILD);
    Assertions.assertThat(compilation.errors())
        .noneMatch(error -> error.getMessage(null).contains("Failed to generate"));
  }

  @ParameterizedTest(name = "T = {0}")
  @CsvSource(
      delimiter = '|',
      quoteCharacter = '`',
      textBlock =
          """
          Order.Line  | `@Both @PathVariable("id") Order.@Both Line id`  | `@Both @PathVariable("ids") Order.@Both Line[] ids`
          Order.Fixed | `@Both @PathVariable("id") Order.Fixed id`       | `@Both @PathVariable("ids") Order.Fixed[] ids`
          String[]    | `@Both @PathVariable("id") String @Both [] id`   | `@Both @PathVariable("ids") String[] @Both [] ids`
          Order       | `@Both @PathVariable("id") Order id`             | `@Both @PathVariable("ids") Order[] ids`
          String      | `@Both @PathVariable("id") String id`            | `@Both @PathVariable("ids") String[] ids`
          """)
  @DisplayName(
      "a parameter-and-type annotation on a compiled base's type variable stays on the parameter")
  void parameterAndTypeAnnotationOnCompiledBaseTypeVariable(
      String binding, String expectedOne, String expectedMany) throws IOException {
    Path base =
        baseModule(
            "<T>",
            """
              @GetExchange("/one/{id}")
              EitherPath<ApiErr, UserDto> one(@PathVariable @Both T id);

              @GetExchange("/many/{ids}")
              EitherPath<ApiErr, UserDto> many(@PathVariable @Both T[] ids);
            """,
            JavaFileObjects.forSourceString(
                "com.upstream.Both",
                """
                package com.upstream;

                import java.lang.annotation.ElementType;
                import java.lang.annotation.Target;

                @Target({ElementType.PARAMETER, ElementType.TYPE_USE})
                public @interface Both {}
                """),
            JavaFileObjects.forSourceString(
                "com.upstream.Order",
                """
                package com.upstream;

                public class Order {
                  public class Line {}
                  public static class Fixed {}
                }
                """));

    Compilation compilation =
        compiler(base)
            .compile(
                JavaFileObjects.forSourceString(
                    "com.downstream.BoundApi",
                    """
                    package com.downstream;

                    import com.upstream.BaseApi;
                    import com.upstream.Order;
                    import org.higherkindedj.spring.client.HkjHttpClient;
                    import org.springframework.web.service.annotation.HttpExchange;

                    @HttpExchange("/orders")
                    @HkjHttpClient
                    public interface BoundApi extends BaseApi<%s> {}
                    """
                        .formatted(binding)));

    assertThat(compilation).succeeded();
    String generated =
        compilation
            .generatedSourceFile("com.downstream.BoundApiHttpExchange")
            .orElseThrow()
            .getCharContent(true)
            .toString()
            .replaceAll("\\.\\s+", ".");
    Assertions.assertThat(generated).contains(expectedOne);
    Assertions.assertThat(generated).contains(expectedMany);
  }

  /**
   * The processor, handed an {@code Elements} whose {@code getFileObjectOf} is unsupported, as the
   * default method is in a compiler that does not implement it. Everything else is javac's own.
   */
  private static Processor withoutFileObjectLookup(Processor delegate) {
    return new Processor() {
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
      public void init(ProcessingEnvironment env) {
        Elements elements = env.getElementUtils();
        Elements limited =
            proxy(
                Elements.class,
                (proxy, method, args) -> {
                  if (method.getName().equals("getFileObjectOf")) {
                    throw new UnsupportedOperationException();
                  }
                  return invoke(method, elements, args);
                });
        delegate.init(
            proxy(
                ProcessingEnvironment.class,
                (proxy, method, args) ->
                    method.getName().equals("getElementUtils")
                        ? limited
                        : invoke(method, env, args)));
      }

      @Override
      public boolean process(Set<? extends TypeElement> annotations, RoundEnvironment roundEnv) {
        return delegate.process(annotations, roundEnv);
      }

      @Override
      public Iterable<? extends Completion> getCompletions(
          Element element, AnnotationMirror annotation, ExecutableElement member, String userText) {
        return delegate.getCompletions(element, annotation, member, userText);
      }
    };
  }

  private static <T> T proxy(Class<T> type, InvocationHandler handler) {
    return type.cast(
        Proxy.newProxyInstance(
            HkjHttpClientProcessorClasspathTest.class.getClassLoader(),
            new Class<?>[] {type},
            handler));
  }

  private static Object invoke(Method method, Object target, Object[] args) throws Throwable {
    try {
      return method.invoke(target, args);
    } catch (InvocationTargetException e) {
      throw e.getCause();
    }
  }
}
