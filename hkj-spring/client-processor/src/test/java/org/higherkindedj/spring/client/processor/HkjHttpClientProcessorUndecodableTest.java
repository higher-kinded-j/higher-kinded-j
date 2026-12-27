// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.client.processor;

import static com.google.testing.compile.CompilationSubject.assertThat;
import static com.google.testing.compile.Compiler.javac;
import static org.assertj.core.api.Assertions.assertThat;

import com.google.testing.compile.Compilation;
import com.google.testing.compile.JavaFileObjects;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;
import javax.annotation.processing.AbstractProcessor;
import javax.annotation.processing.RoundEnvironment;
import javax.annotation.processing.SupportedAnnotationTypes;
import javax.lang.model.SourceVersion;
import javax.lang.model.element.TypeElement;
import javax.tools.Diagnostic;
import javax.tools.JavaFileObject;
import javax.tools.StandardLocation;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * The method an error type marks {@code @OnUndecodable}, as {@link Fallback} reads it and the
 * generated client calls it.
 */
@DisplayName("HkjHttpClientProcessor - an error type's @OnUndecodable method")
class HkjHttpClientProcessorUndecodableTest {

  private static final String MAYBE = "org.higherkindedj.hkt.maybe.Maybe";
  private static final String MARKED = "@org.higherkindedj.spring.client.OnUndecodable ";
  private static final String RESPONSE =
      "(org.higherkindedj.spring.client.ClientErrorResponse response)";
  private static final String UNREAD = " { return new Unread(response.statusValue()); }";
  private static final String MAYBE_UNREAD = " { return " + MAYBE + ".just(new Unread(0)); }";

  private static final String FAILURE =
      "org.higherkindedj.spring.client.ResponseErrorDecodeException";

  /** What the processors say of a marked method that breaks the rules given. */
  private static String shape(String rules) {
    return "@OnUndecodable method AppError.unread must "
        + rules
        + ", as 'static Maybe<AppError> unread(ClientErrorResponse response)' does.";
  }

  private static final JavaFileObject USER_DTO =
      source("UserDto", "public record UserDto(String id) {}");

  @TempDir Path dir;

  private static JavaFileObject source(String name, String text) {
    return JavaFileObjects.forSourceString("com.example." + name, "package com.example;\n" + text);
  }

  /** An open error type with a subtype, and the members given. */
  private static JavaFileObject appError(String... members) {
    return source(
        "AppError",
        "public interface AppError {\n"
            + "  record NotFound(String message) implements AppError {}\n"
            + "  record Unread(int status) implements AppError {}\n"
            + String.join("\n", members)
            + "\n}");
  }

  private static JavaFileObject client(String members) {
    return source(
        "UserApi",
        """
        import org.higherkindedj.hkt.effect.*;
        import org.higherkindedj.hkt.either.Either;
        import org.higherkindedj.spring.client.*;
        import org.springframework.web.bind.annotation.PathVariable;
        import org.springframework.web.service.annotation.*;

        @HttpExchange("/users")
        @HkjHttpClient
        public interface UserApi {
        %s
        }
        """
            .formatted(members));
  }

  private static final JavaFileObject CLIENT =
      client(
          """
            @GetExchange("/{id}")
            EitherPath<AppError, UserDto> getUser(@PathVariable String id);
          """);

  private static Compilation compile(JavaFileObject... sources) {
    return javac()
        .withProcessors(new HkjHttpClientProcessor(), new CompanionAnnotationProcessor())
        .compile(sources);
  }

  /** The generated client with its line breaks and indentation read as single spaces. */
  private static String generatedClient(Compilation compilation) {
    assertThat(compilation).succeeded();
    try {
      return compilation
          .generatedFile(StandardLocation.SOURCE_OUTPUT, "com/example/UserApiClient.java")
          .orElseThrow()
          .getCharContent(true)
          .toString()
          .replaceAll("\\s+", " ");
    } catch (IOException e) {
      throw new AssertionError(e);
    }
  }

  /** The test's class path, and after it the classes of a source compiled with no processor. */
  private List<File> withJarOf(JavaFileObject source) throws IOException {
    Compilation jar = javac().withProcessors().compile(source);
    assertThat(jar).succeeded();
    for (JavaFileObject file : jar.generatedFiles()) {
      Path target = dir.resolve(file.getName().replaceFirst("^/CLASS_OUTPUT/", ""));
      Files.createDirectories(target.getParent());
      try (InputStream in = file.openInputStream()) {
        Files.copy(in, target);
      }
    }
    return Stream.concat(
            Arrays.stream(System.getProperty("java.class.path").split(File.pathSeparator))
                .map(File::new),
            Stream.of(dir.toFile()))
        .toList();
  }

  /** Writes a source in the first round, so that its type is first met in the second. */
  @SupportedAnnotationTypes("*")
  private static final class Writes extends AbstractProcessor {

    private final String name;
    private final String text;
    private boolean written;

    Writes(String name, String text) {
      this.name = name;
      this.text = text;
    }

    @Override
    public SourceVersion getSupportedSourceVersion() {
      return SourceVersion.latestSupported();
    }

    @Override
    public boolean process(Set<? extends TypeElement> annotations, RoundEnvironment roundEnv) {
      if (!written) {
        written = true;
        try (Writer writer = processingEnv.getFiler().createSourceFile(name).openWriter()) {
          writer.write(text);
        } catch (IOException e) {
          throw new UncheckedIOException(e);
        }
      }
      return false;
    }
  }

  private static String clientText() {
    try {
      return CLIENT.getCharContent(true).toString();
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  private static List<String> errors(Compilation compilation) {
    return compilation.errors().stream().map(error -> error.getMessage(null)).toList();
  }

  @Nested
  @DisplayName("is asked by the generated client")
  class Asked {

    @ParameterizedTest(name = "{0}")
    @ValueSource(
        strings = {
          MAYBE + "<AppError>",
          MAYBE + "<Unread>",
          MAYBE + "<? extends AppError>",
          "<T extends AppError> " + MAYBE + "<AppError>"
        })
    @DisplayName("as it is, where it returns a Maybe of the error type")
    void aMaybeIsPassedAsItIs(String returned) {
      Compilation compilation =
          compile(
              CLIENT,
              USER_DTO,
              appError(MARKED + "static " + returned + " unread" + RESPONSE + MAYBE_UNREAD));

      assertThat(generatedClient(compilation))
          .contains(
              "decoderFactory.create(AppError.class).onUndecodable(response -> AppError.unread(response));");
    }

    @Test
    @DisplayName("with the decoder's exception, where it takes one after the response")
    void theFailureIsPassed() {
      String taken = "(" + RESPONSE.substring(1, RESPONSE.length() - 1) + ", " + FAILURE + " why)";

      assertThat(
              generatedClient(
                  compile(
                      CLIENT,
                      USER_DTO,
                      appError(
                          MARKED
                              + "static "
                              + MAYBE
                              + "<AppError> unread"
                              + taken
                              + MAYBE_UNREAD))))
          .contains(
              "decoderFactory.create(AppError.class).onUndecodable((response, undecodable) ->"
                  + " AppError.unread(response, undecodable));");
      assertThat(
              generatedClient(
                  compile(
                      CLIENT,
                      USER_DTO,
                      appError(MARKED + "static AppError unread" + taken + UNREAD))))
          .contains(
              ".onUndecodable((response, undecodable) ->"
                  + " Maybe.just(AppError.unread(response, undecodable)));");
    }

    @Test
    @DisplayName("where the error type overloads its name")
    void anOverloadedName() {
      assertThat(
              generatedClient(
                  compile(
                      CLIENT,
                      USER_DTO,
                      appError(
                          MARKED
                              + "static "
                              + MAYBE
                              + "<AppError> unread"
                              + RESPONSE
                              + MAYBE_UNREAD,
                          "static AppError unread(int status) { return new Unread(status); }"))))
          .contains(".onUndecodable(response -> AppError.unread(response));");
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"AppError", "Unread"})
    @DisplayName("and what it returns is a Just, where it returns the error type or a subtype")
    void anErrorIsWrapped(String returned) {
      Compilation compilation =
          compile(
              CLIENT,
              USER_DTO,
              appError(MARKED + "static " + returned + " unread" + RESPONSE + UNREAD));

      assertThat(generatedClient(compilation))
          .contains("import " + MAYBE + ";")
          .contains(
              "decoderFactory.create(AppError.class)"
                  + ".onUndecodable(response -> Maybe.just(AppError.unread(response)));");
    }

    @Test
    @DisplayName("on every method that declares the type, over the whole of an @OnStatus chain")
    void onEveryMethod() {
      Compilation compilation =
          compile(
              client(
                  """
                    @GetExchange("/{id}")
                    @OnStatus(value = 404, error = AppError.NotFound.class)
                    EitherPath<AppError, UserDto> getUser(@PathVariable String id);
                    @GetExchange("/{id}/later")
                    VTaskPath<Either<AppError, UserDto>> getLater(@PathVariable String id);
                    @GetExchange("/{id}/other")
                    EitherPath<String, UserDto> getOther(@PathVariable String id);
                    @GetExchange("/{id}/opt")
                    MaybePath<UserDto> find(@PathVariable String id);
                  """),
              USER_DTO,
              appError(MARKED + "static " + MAYBE + "<AppError> unread" + RESPONSE + MAYBE_UNREAD));

      assertThat(generatedClient(compilation))
          .contains(
              "ResponseErrorDecoders.<AppError>forDefault(decoderFactory, AppError.class)"
                  + ".on(404, AppError.NotFound.class).build().onUndecodable(response -> AppError.unread(response));")
          .contains(
              "this.getLaterDecoder ="
                  + " decoderFactory.create(AppError.class).onUndecodable(response -> AppError.unread(response));")
          .contains("this.getOtherDecoder = decoderFactory.create(String.class);");
    }

    @Test
    @DisplayName("where the error type is read from a jar, as from source")
    void fromAJar() throws IOException {
      JavaFileObject error =
          appError(MARKED + "static " + MAYBE + "<AppError> unread" + RESPONSE + MAYBE_UNREAD);
      List<File> classpath = withJarOf(error);

      Compilation across =
          javac()
              .withProcessors(new HkjHttpClientProcessor())
              .withClasspath(classpath)
              .compile(CLIENT, USER_DTO);

      assertThat(generatedClient(across))
          .contains(".onUndecodable(response -> AppError.unread(response));")
          .isEqualTo(generatedClient(compile(CLIENT, USER_DTO, error)));
    }

    @ParameterizedTest(name = "@Deprecated{0}")
    @ValueSource(strings = {"", "(forRemoval = true)"})
    @DisplayName("without a warning of its own, where it is deprecated")
    void deprecated(String how) {
      Compilation compilation =
          javac()
              .withProcessors(new HkjHttpClientProcessor(), new CompanionAnnotationProcessor())
              .withOptions("-Xlint:deprecation,removal", "-Werror")
              .compile(
                  CLIENT,
                  USER_DTO,
                  appError(
                      "@Deprecated"
                          + how
                          + " "
                          + MARKED
                          + "static "
                          + MAYBE
                          + "<AppError> unread"
                          + RESPONSE
                          + MAYBE_UNREAD));

      assertThat(generatedClient(compilation))
          .contains(".onUndecodable(response -> AppError.unread(response));");
    }

    @Test
    @DisplayName("where it is package-private, by a client of its own package")
    void packagePrivate() {
      Compilation compilation =
          compile(
              CLIENT,
              USER_DTO,
              source(
                  "AppError",
                  "public record AppError(int status) { "
                      + MARKED
                      + "static AppError unread"
                      + RESPONSE
                      + " { return new AppError(0); } }"));

      assertThat(generatedClient(compilation)).contains("AppError.unread(response)");
    }

    @Test
    @DisplayName(
        "where it is an interface's, which is public unsaid, by a client of another package")
    void fromAnotherPackage() {
      Compilation compilation =
          compile(
              client(
                  """
                    @GetExchange("/{id}")
                    EitherPath<com.shared.SharedError, UserDto> getUser(@PathVariable String id);
                  """),
              USER_DTO,
              JavaFileObjects.forSourceString(
                  "com.shared.SharedError",
                  "package com.shared; public interface SharedError { "
                      + MARKED
                      + "static SharedError unread"
                      + RESPONSE
                      + " { return new SharedError() {}; } }"));

      assertThat(generatedClient(compilation)).contains("SharedError.unread(response)");
    }

    @Test
    @DisplayName("where it throws an unchecked exception")
    void uncheckedThrows() {
      Compilation compilation =
          compile(
              CLIENT,
              USER_DTO,
              appError(
                  MARKED
                      + "static AppError unread"
                      + RESPONSE
                      + " throws IllegalStateException, AssertionError"
                      + UNREAD));

      assertThat(generatedClient(compilation)).contains("AppError.unread(response)");
    }

    @ParameterizedTest(name = "<X extends {0}>")
    @ValueSource(strings = {"RuntimeException", "RuntimeException & java.io.Serializable"})
    @DisplayName("where it throws a type variable bounded by one")
    void uncheckedTypeVariable(String bound) {
      Compilation compilation =
          compile(
              CLIENT,
              USER_DTO,
              appError(
                  MARKED
                      + "static <X extends "
                      + bound
                      + "> AppError unread"
                      + RESPONSE
                      + " throws X"
                      + UNREAD));

      assertThat(generatedClient(compilation)).contains("AppError.unread(response)");
    }

    /** What the method returns, and how it returns one, where {@code Written} is not yet there. */
    /** What the method returns, and how it returns one, where {@code Written} is not yet there. */
    @ParameterizedTest(name = "{0}")
    @CsvSource(
        delimiter = '|',
        value = {
          "Written | new Written() | public record Written() implements AppError {}",
          MAYBE
              + "<Written> | "
              + MAYBE
              + ".just(new Written()) | public record Written() implements AppError {}",
          "Child | new Child() | public interface Written extends AppError {}"
        })
    @DisplayName("where it returns, or extends, a type another processor writes, in any build")
    void returnsATypeAnotherProcessorWrites(String returned, String value, String written)
        throws IOException {
      JavaFileObject error =
          appError(
              MARKED + "static " + returned + " unread" + RESPONSE + " { return " + value + "; }",
              returned.equals("Child") ? "record Child() implements Written {}" : "");

      Rebuilding.Builds builds =
          Rebuilding.both(
              dir,
              List.of(CLIENT, USER_DTO, error),
              List.of(CLIENT),
              List.of("com.example.AppError"),
              List.of(
                  new Rebuilding.Written(
                      "com.example.Written", "package com.example; " + written)));

      assertThat(builds.changed().succeeded()).as("%s", builds.changed().diagnostics()).isTrue();
      assertThat(builds.clean().generated().get("com/example/UserApiClient.java"))
          .contains(".onUndecodable(")
          .isEqualTo(builds.changed().generated().get("com/example/UserApiClient.java"));
    }
  }

  @Nested
  @DisplayName("is refused")
  class Refused {

    @ParameterizedTest(name = "{0}")
    @CsvSource(
        delimiter = '|',
        value = {
          "default AppError "
              + "unread(org.higherkindedj.spring.client.ClientErrorResponse response) "
              + "{ return this; }|be static",
          "static AppError unread() { return new Unread(0); }|take one "
              + "ClientErrorResponse, alone or before a ResponseErrorDecodeException",
          "static AppError unread(int status) { return new Unread(status); "
              + "}|take one ClientErrorResponse, alone or before a "
              + "ResponseErrorDecodeException",
          "static AppError unread(String body) { return new Unread(0); }|take "
              + "one ClientErrorResponse, alone or before a "
              + "ResponseErrorDecodeException",
          "static AppError "
              + "unread(org.higherkindedj.spring.client.ClientErrorResponse a, int b) "
              + "{ return new Unread(b); }|take one ClientErrorResponse, alone or "
              + "before a ResponseErrorDecodeException",
          "static AppError "
              + "unread(org.higherkindedj.spring.client.ClientErrorResponse a, "
              + "RuntimeException b) { return new Unread(0); }|take one "
              + "ClientErrorResponse, alone or before a ResponseErrorDecodeException",
          "static AppError "
              + "unread(org.higherkindedj.spring.client.ClientErrorResponse a, "
              + "org.higherkindedj.spring.client.ResponseErrorDecodeException b, int "
              + "c) { return new Unread(c); }|take one ClientErrorResponse, alone or "
              + "before a ResponseErrorDecodeException",
          "static AppError "
              + "unread(org.higherkindedj.spring.client.ClientErrorResponse... all) { "
              + "return new Unread(0); }|take one ClientErrorResponse, alone or before "
              + "a ResponseErrorDecodeException",
          "static String "
              + "unread(org.higherkindedj.spring.client.ClientErrorResponse response) "
              + "{ return null; }|return AppError or Maybe<AppError>",
          "static void "
              + "unread(org.higherkindedj.spring.client.ClientErrorResponse response) "
              + "{}|return AppError or Maybe<AppError>",
          "static int unread(org.higherkindedj.spring.client.ClientErrorResponse "
              + "response) { return 0; }|return AppError or Maybe<AppError>",
          "static org.higherkindedj.hkt.maybe.Maybe<String> "
              + "unread(org.higherkindedj.spring.client.ClientErrorResponse response) "
              + "{ return null; }|return AppError or Maybe<AppError>",
          "static org.higherkindedj.hkt.maybe.Maybe<? extends String> "
              + "unread(org.higherkindedj.spring.client.ClientErrorResponse response) "
              + "{ return null; }|return AppError or Maybe<AppError>",
          "static org.higherkindedj.hkt.maybe.Maybe<?> "
              + "unread(org.higherkindedj.spring.client.ClientErrorResponse response) "
              + "{ return null; }|return AppError or Maybe<AppError>",
          "static org.higherkindedj.hkt.maybe.Maybe "
              + "unread(org.higherkindedj.spring.client.ClientErrorResponse response) "
              + "{ return null; }|return AppError or Maybe<AppError>",
          "static AppError "
              + "unread(org.higherkindedj.spring.client.ClientErrorResponse response) "
              + "throws java.io.IOException { return null; }|throw no checked exception",
          "default String unread() { return null; }|be static, take one "
              + "ClientErrorResponse, alone or before a ResponseErrorDecodeException "
              + "and return AppError or Maybe<AppError>",
          "default AppError unread() throws java.io.IOException { return this; "
              + "}|be static, take one ClientErrorResponse, alone or before a "
              + "ResponseErrorDecodeException and throw no checked exception"
        })
    @DisplayName("where no client could call it, at the method, naming each rule it breaks")
    void ofAnotherShape(String method, String rules) {
      JavaFileObject error = appError(MARKED + method);
      Compilation compilation = compile(CLIENT, USER_DTO, error);

      assertThat(errors(compilation)).containsExactly(shape(rules));
      assertThat(compilation)
          .hadErrorContaining(shape(rules))
          .inFile(error)
          .onLineContaining("unread");
    }

    @Test
    @DisplayName("at the client's method, where the error type is read from a jar")
    void ofAnotherShapeFromAJar() throws IOException {
      List<File> classpath =
          withJarOf(appError(MARKED + "static AppError unread() { return new Unread(0); }"));

      Compilation compilation =
          javac()
              .withProcessors(new HkjHttpClientProcessor(), new CompanionAnnotationProcessor())
              .withClasspath(classpath)
              .compile(CLIENT, USER_DTO);

      String message =
          shape("take one ClientErrorResponse, alone or before a ResponseErrorDecodeException");
      assertThat(errors(compilation)).containsExactly(message);
      assertThat(compilation)
          .hadErrorContaining(message)
          .inFile(CLIENT)
          .onLineContaining("getUser");
    }

    /** The error ends the rounds, so a client first met after it is never read. */
    @Test
    @DisplayName("once, where another processor writes the client a round after the error type")
    void onceForAClientWrittenLater() {
      JavaFileObject error =
          appError(MARKED + "static AppError unread() { return new Unread(0); }");

      Compilation compilation =
          javac()
              .withProcessors(
                  new Writes("com.example.UserApi", clientText()),
                  new HkjHttpClientProcessor(),
                  new CompanionAnnotationProcessor())
              .compile(USER_DTO, error);

      String message =
          shape("take one ClientErrorResponse, alone or before a ResponseErrorDecodeException");
      assertThat(errors(compilation)).containsExactly(message);
      assertThat(compilation).hadErrorContaining(message).inFile(error).onLineContaining("unread");
    }

    @Test
    @DisplayName("by the client's processor alone, where a build names no other")
    void byTheClientsProcessorAlone() {
      JavaFileObject error =
          appError(MARKED + "static AppError unread() { return new Unread(0); }");
      String message =
          shape("take one ClientErrorResponse, alone or before a ResponseErrorDecodeException");

      for (JavaFileObject[] sources :
          List.of(new JavaFileObject[] {CLIENT, USER_DTO, error}, new JavaFileObject[] {error})) {
        Compilation compilation =
            javac().withProcessors(new HkjHttpClientProcessor()).compile(sources);

        assertThat(errors(compilation)).containsExactly(message);
        assertThat(compilation)
            .hadErrorContaining(message)
            .inFile(error)
            .onLineContaining("unread");
      }
    }

    @Test
    @DisplayName("in a compilation that holds no client, at the method")
    void withNoClient() {
      JavaFileObject error =
          appError(MARKED + "static AppError unread() { return new Unread(0); }");

      Compilation compilation = compile(error);

      assertThat(compilation)
          .hadErrorContaining(
              shape("take one ClientErrorResponse, alone or before a ResponseErrorDecodeException"))
          .inFile(error)
          .onLineContaining("unread");
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(
        strings = {
          "static AppError unread(Missing response) { return null; }",
          "static Missing unread(org.higherkindedj.spring.client.ClientErrorResponse response) {"
              + " return null; }",
          "static AppError unread(org.higherkindedj.spring.client.ClientErrorResponse response)"
              + " throws Missing { return null; }"
        })
    @DisplayName("by javac alone, where its signature names a type that does not exist")
    void ofAMissingType(String method) {
      Compilation compilation = compile(CLIENT, USER_DTO, appError(MARKED + method));

      assertThat(errors(compilation))
          .isNotEmpty()
          .allSatisfy(error -> assertThat(error).contains("cannot find symbol"));
    }

    @Test
    @DisplayName("once for a client, however many of its methods declare the type")
    void onceForAClient() {
      Compilation compilation =
          compile(
              client(
                  """
                    @GetExchange("/{id}")
                    EitherPath<AppError, UserDto> getUser(@PathVariable String id);
                    @GetExchange("/{id}/later")
                    VTaskPath<Either<AppError, UserDto>> getLater(@PathVariable String id);
                  """),
              USER_DTO,
              appError(MARKED + "static AppError unread() { return new Unread(0); }"));

      assertThat(errors(compilation))
          .containsExactly(
              shape(
                  "take one ClientErrorResponse, alone or before a"
                      + " ResponseErrorDecodeException"));
    }

    @Test
    @DisplayName("where the type marks two, naming both")
    void two() {
      Compilation compilation =
          compile(
              CLIENT,
              USER_DTO,
              appError(
                  MARKED + "static AppError unread" + RESPONSE + UNREAD,
                  MARKED + "static AppError other" + RESPONSE + UNREAD));

      assertThat(errors(compilation))
          .containsExactly(
              "AppError marks more than one method @OnUndecodable:"
                  + " 'unread(org.higherkindedj.spring.client.ClientErrorResponse)' and"
                  + " 'other(org.higherkindedj.spring.client.ClientErrorResponse)'. Keep one: it is"
                  + " asked about every response the decoder cannot decode.");
    }

    @ParameterizedTest(name = "\"{0}\"")
    @ValueSource(strings = {"", "protected "})
    @DisplayName("where the client's package cannot see it")
    void notVisible(String modifier) {
      Compilation compilation =
          compile(
              client(
                  """
                    @GetExchange("/{id}")
                    EitherPath<com.shared.SharedError, UserDto> getUser(@PathVariable String id);
                  """),
              USER_DTO,
              JavaFileObjects.forSourceString(
                  "com.shared.SharedError",
                  "package com.shared; public class SharedError { "
                      + MARKED
                      + modifier
                      + "static SharedError unread"
                      + RESPONSE
                      + " { return new SharedError(); } }"));

      assertThat(errors(compilation))
          .containsExactly(
              "@OnUndecodable method SharedError.unread is not visible to the generated client,"
                  + " which is in package com.example. Make it public.");
    }

    @Test
    @DisplayName("where a client in the unnamed package cannot see it, which the report names")
    void notVisibleFromTheUnnamedPackage() {
      Compilation compilation =
          compile(
              JavaFileObjects.forSourceString(
                  "RootApi",
                  """
                  import org.higherkindedj.hkt.effect.EitherPath;
                  import org.higherkindedj.spring.client.HkjHttpClient;
                  import org.springframework.web.service.annotation.GetExchange;

                  @HkjHttpClient
                  public interface RootApi {
                    @GetExchange("/a")
                    EitherPath<com.shared.SharedError, String> get();
                  }
                  """),
              JavaFileObjects.forSourceString(
                  "com.shared.SharedError",
                  "package com.shared; public class SharedError { "
                      + MARKED
                      + "static SharedError unread"
                      + RESPONSE
                      + " { return new SharedError(); } }"));

      assertThat(errors(compilation))
          .containsExactly(
              "@OnUndecodable method SharedError.unread is not visible to the generated client,"
                  + " which is in the unnamed package. Make it public.");
    }

    @Test
    @DisplayName("where it is private, at the method, whichever package the client is in")
    void privateOne() {
      JavaFileObject error =
          appError(MARKED + "private static AppError unread" + RESPONSE + UNREAD);

      Compilation compilation = compile(CLIENT, USER_DTO, error);

      assertThat(errors(compilation)).containsExactly(shape("not be private"));
      assertThat(compilation)
          .hadErrorContaining(shape("not be private"))
          .inFile(error)
          .onLineContaining("unread");
      assertThat(errors(compile(error))).containsExactly(shape("not be private"));
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(
        strings = {
          "static AppError unread(Later response) { return new Unread(0); }",
          "static Later unread(org.higherkindedj.spring.client.ClientErrorResponse response) {"
              + " return null; }",
          "static "
              + MAYBE
              + "<Later> unread("
              + "org.higherkindedj.spring.client.ClientErrorResponse response) { return null; }",
          "static AppError unread(org.higherkindedj.spring.client.ClientErrorResponse response)"
              + " throws Later { return new Unread(0); }"
        })
    @DisplayName("once a type its signature names is written, in a compilation with no client")
    void onceItsTypesAreWritten(String method) {
      JavaFileObject error = appError(MARKED + method);

      Compilation compilation =
          javac()
              .withProcessors(
                  new Writes(
                      "com.example.Later",
                      "package com.example; public class Later extends Exception {}"),
                  new HkjHttpClientProcessor(),
                  new CompanionAnnotationProcessor())
              .compile(error);

      assertThat(errors(compilation))
          .singleElement()
          .asString()
          .startsWith("@OnUndecodable method AppError.unread must ");
      assertThat(compilation)
          .hadErrorContaining("@OnUndecodable method AppError.unread must ")
          .inFile(error)
          .onLineContaining("unread");
    }
  }

  @Nested
  @DisplayName("is not looked for")
  class NotLookedFor {

    @Test
    @DisplayName("on a subtype, or on the class an @OnStatus names")
    void onAnotherType() {
      Compilation compilation =
          compile(
              client(
                  """
                    @GetExchange("/{id}")
                    @OnStatus(value = 404, error = AppError.Marked.class)
                    EitherPath<AppError, UserDto> getUser(@PathVariable String id);
                  """),
              USER_DTO,
              appError(
                  "record Marked() implements AppError { "
                      + MARKED
                      + "public static Marked unread"
                      + RESPONSE
                      + " { return new Marked(); } }"));

      assertThat(generatedClient(compilation)).doesNotContain("onUndecodable");
    }

    @Test
    @DisplayName("on a type javac hides, whose client is generated without it")
    void onAHiddenType() throws IOException {
      Rebuilding.Builds builds =
          Rebuilding.both(
              dir,
              List.of(
                  CLIENT, USER_DTO, source("Holder", "public record Holder(AppError error) {}")),
              List.of(CLIENT),
              List.of("com.example.Holder"),
              List.of(
                  new Rebuilding.Written(
                      "com.example.AppError",
                      "package com.example; public record AppError(int status) { "
                          + MARKED
                          + "public static AppError unread"
                          + RESPONSE
                          + " { return new AppError(0); } }")));

      String client = "com/example/UserApiClient.java";
      assertThat(builds.clean().generated().get(client)).contains(".onUndecodable(");
      assertThat(builds.changed().succeeded()).as("%s", builds.changed().diagnostics()).isTrue();
      assertThat(builds.changed().generated().get(client)).doesNotContain(".onUndecodable(");
      assertThat(builds.changed().reported(Diagnostic.Kind.ERROR)).isEmpty();
    }
  }
}
