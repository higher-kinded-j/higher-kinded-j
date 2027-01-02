// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.client.processor;

import static com.google.testing.compile.CompilationSubject.assertThat;
import static com.google.testing.compile.Compiler.javac;

import com.google.common.truth.Truth;
import com.google.testing.compile.Compilation;
import com.google.testing.compile.JavaFileObjects;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.io.Writer;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import javax.annotation.processing.AbstractProcessor;
import javax.annotation.processing.RoundEnvironment;
import javax.annotation.processing.SupportedAnnotationTypes;
import javax.lang.model.SourceVersion;
import javax.lang.model.element.TypeElement;
import javax.tools.Diagnostic;
import javax.tools.JavaFileObject;
import javax.tools.StandardLocation;
import org.assertj.core.api.Assertions;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.service.invoker.HttpExchangeAdapter;
import org.springframework.web.service.invoker.HttpRequestValues;
import org.springframework.web.service.invoker.HttpServiceProxyFactory;

@DisplayName("HkjHttpClientProcessor")
class HkjHttpClientProcessorTest {

  private static final JavaFileObject USER_DTO =
      JavaFileObjects.forSourceLines(
          "com.example.UserDto",
          "package com.example;",
          "public record UserDto(String id, String name) {}");

  private static final JavaFileObject USER_ERROR =
      JavaFileObjects.forSourceLines(
          "com.example.UserError",
          "package com.example;",
          "public record UserError(String code, String message) {}");

  private static Compilation compile(JavaFileObject... sources) {
    return javac().withProcessors(new HkjHttpClientProcessor()).compile(sources);
  }

  /** A generated file's contents, as written. */
  private static String contents(JavaFileObject file) {
    try {
      return file.getCharContent(true).toString();
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  private static JavaFileObject userApi(String... methodLines) {
    String[] header = {
      "package com.example;",
      "import org.higherkindedj.hkt.effect.EitherPath;",
      "import org.higherkindedj.hkt.effect.MaybePath;",
      "import org.higherkindedj.hkt.effect.VTaskPath;",
      "import org.higherkindedj.hkt.either.Either;",
      "import org.higherkindedj.spring.client.HkjHttpClient;",
      "import org.springframework.web.bind.annotation.PathVariable;",
      "import org.springframework.web.bind.annotation.RequestBody;",
      "import org.springframework.web.service.annotation.GetExchange;",
      "import org.springframework.web.service.annotation.HttpExchange;",
      "import org.springframework.web.service.annotation.PostExchange;",
      "@HttpExchange(\"/users\")",
      "@HkjHttpClient",
      "public interface UserApi {"
    };
    String[] lines = new String[header.length + methodLines.length + 1];
    System.arraycopy(header, 0, lines, 0, header.length);
    System.arraycopy(methodLines, 0, lines, header.length, methodLines.length);
    lines[lines.length - 1] = "}";
    return JavaFileObjects.forSourceLines("com.example.UserApi", lines);
  }

  @Nested
  @DisplayName("generates a compiling client for the three supported return types")
  class HappyPath {

    private final Compilation compilation =
        compile(
            userApi(
                "  @GetExchange(\"/{id}\")",
                "  EitherPath<UserError, UserDto> getUser(@PathVariable String id);",
                "  @PostExchange",
                "  VTaskPath<Either<UserError, UserDto>> create(@RequestBody UserDto body);",
                "  @GetExchange(\"/{id}/opt\")",
                "  MaybePath<UserDto> find(@PathVariable String id);"),
            USER_DTO,
            USER_ERROR);

    @Test
    @DisplayName("the generated sources compile against real Spring + HKJ types")
    void succeeds() {
      assertThat(compilation).succeeded();
      assertThat(compilation).generatedSourceFile("com.example.UserApiHttpExchange");
      assertThat(compilation).generatedSourceFile("com.example.UserApiClient");
      assertThat(compilation).generatedSourceFile("com.example.UserApiClientConfiguration");
    }

    @Test
    @DisplayName("the native interface unwraps to ResponseEntity and copies mapping annotations")
    void nativeInterface() {
      assertThat(compilation)
          .generatedSourceFile("com.example.UserApiHttpExchange")
          .contentsAsUtf8String()
          .containsMatch("ResponseEntity<UserDto> getUser");
      assertThat(compilation)
          .generatedSourceFile("com.example.UserApiHttpExchange")
          .contentsAsUtf8String()
          .contains("@GetExchange");
      assertThat(compilation)
          .generatedSourceFile("com.example.UserApiHttpExchange")
          .contentsAsUtf8String()
          .contains("@HttpExchange");
    }

    @Test
    @DisplayName("parameter binding annotations are preserved with explicit names injected")
    void parameterAnnotations() {
      // The explicit "id" name must be injected so the generated interface binds without the
      // consuming build needing -parameters.
      assertThat(compilation)
          .generatedSourceFile("com.example.UserApiHttpExchange")
          .contentsAsUtf8String()
          .contains("@PathVariable(\"id\")");
      assertThat(compilation)
          .generatedSourceFile("com.example.UserApiHttpExchange")
          .contentsAsUtf8String()
          .containsMatch("create\\(@RequestBody");
    }

    @Test
    @DisplayName("the facade dispatches each method to the right HkjClientExchange translator")
    void facadeDispatch() {
      assertThat(compilation)
          .generatedSourceFile("com.example.UserApiClient")
          .contentsAsUtf8String()
          .contains("HkjClientExchange.either(");
      assertThat(compilation)
          .generatedSourceFile("com.example.UserApiClient")
          .contentsAsUtf8String()
          .contains("HkjClientExchange.eitherVTask(");
      assertThat(compilation)
          .generatedSourceFile("com.example.UserApiClient")
          .contentsAsUtf8String()
          .contains("HkjClientExchange.maybe(");
      assertThat(compilation)
          .generatedSourceFile("com.example.UserApiClient")
          .contentsAsUtf8String()
          .contains("decoderFactory.create(UserError.class)");
    }

    @Test
    @DisplayName("the configuration registers an @ImportHttpServices group and a client bean")
    void configuration() {
      assertThat(compilation)
          .generatedSourceFile("com.example.UserApiClientConfiguration")
          .contentsAsUtf8String()
          .contains("@ImportHttpServices");
      assertThat(compilation)
          .generatedSourceFile("com.example.UserApiClientConfiguration")
          .contentsAsUtf8String()
          .contains("UserApiHttpExchange.class");
    }

    @Test
    @DisplayName("the configuration declares the constructor Spring instantiates it through")
    void configurationConstructor() {
      // A public class that declares no constructor exposes the default one, which
      // -Xlint:missing-explicit-ctor reports in a named module exporting its package.
      assertThat(compilation)
          .generatedSourceFile("com.example.UserApiClientConfiguration")
          .contentsAsUtf8String()
          .contains("public UserApiClientConfiguration()");
    }
  }

  @Nested
  @DisplayName("an endpoint that sends no body")
  class NoBody {

    @Test
    @DisplayName("Unit ignores the body: the native method returns ResponseEntity<Void>")
    void unitIgnoresTheBody() {
      Compilation compilation =
          compile(
              userApi(
                  "  @org.springframework.web.service.annotation.DeleteExchange(\"/{id}\")",
                  "  EitherPath<UserError, org.higherkindedj.hkt.Unit> delete(@PathVariable String id);",
                  "  @org.springframework.web.service.annotation.DeleteExchange(\"/{id}/later\")",
                  "  VTaskPath<Either<UserError, org.higherkindedj.hkt.Unit>> deleteLater(",
                  "      @PathVariable String id);",
                  "  @org.springframework.web.service.annotation.DeleteExchange(\"/{id}/maybe\")",
                  "  MaybePath<org.higherkindedj.hkt.Unit> deleteIfThere(@PathVariable String id);"),
              USER_ERROR);

      assertThat(compilation).succeeded();
      assertThat(compilation)
          .generatedSourceFile("com.example.UserApiHttpExchange")
          .contentsAsUtf8String()
          .containsMatch("ResponseEntity<Void> delete\\(");
      assertThat(compilation)
          .generatedSourceFile("com.example.UserApiClient")
          .contentsAsUtf8String()
          .contains("HkjClientExchange.eitherUnit(");
      assertThat(compilation)
          .generatedSourceFile("com.example.UserApiClient")
          .contentsAsUtf8String()
          .contains("HkjClientExchange.eitherVTaskUnit(");
      assertThat(compilation)
          .generatedSourceFile("com.example.UserApiClient")
          .contentsAsUtf8String()
          .contains("HkjClientExchange.maybeUnit(");
      assertThat(compilation)
          .generatedSourceFile("com.example.UserApiHttpExchange")
          .contentsAsUtf8String()
          .containsMatch("ResponseEntity<Void> deleteIfThere\\(");
    }

    @Test
    @DisplayName("Void is refused, with a fix line naming Unit")
    void voidIsRefused() {
      Compilation compilation =
          compile(
              userApi(
                  "  @org.springframework.web.service.annotation.DeleteExchange(\"/{id}\")",
                  "  EitherPath<UserError, Void> delete(@PathVariable String id);"),
              USER_ERROR);

      assertThat(compilation).failed();
      assertThat(compilation)
          .hadErrorContaining(
              "@HkjHttpClient success type Void cannot hold a value, but a success always holds"
                  + " one. Replace Void with org.higherkindedj.hkt.Unit");
    }

    @Test
    @DisplayName("Void is refused on a MaybePath too, where every 2xx would read as Nothing")
    void voidIsRefusedOnAMaybePath() {
      Compilation compilation =
          compile(
              userApi(
                  "  @org.springframework.web.service.annotation.DeleteExchange(\"/{id}\")",
                  "  MaybePath<Void> deleteIfThere(@PathVariable String id);"),
              USER_ERROR);

      assertThat(compilation).failed();
      assertThat(compilation).hadErrorContaining("Replace Void with org.higherkindedj.hkt.Unit");
    }

    @Test
    @DisplayName("a wildcard bounded by Void is refused, on each Path, since only Void fits it")
    void voidBehindAWildcardIsRefused() {
      Compilation compilation =
          compile(
              userApi(
                  "  @org.springframework.web.service.annotation.DeleteExchange(\"/{id}\")",
                  "  EitherPath<UserError, ? extends Void> delete(@PathVariable String id);",
                  "  @org.springframework.web.service.annotation.DeleteExchange(\"/{id}/later\")",
                  "  VTaskPath<Either<UserError, ? extends Void>> deleteLater(@PathVariable String id);",
                  "  @org.springframework.web.service.annotation.DeleteExchange(\"/{id}/maybe\")",
                  "  MaybePath<? extends Void> deleteIfThere(@PathVariable String id);"),
              USER_ERROR);

      assertThat(compilation).failed();
      assertThat(compilation).hadErrorCount(3);
      assertThat(compilation).hadErrorContaining("Replace Void with org.higherkindedj.hkt.Unit");
    }

    @Test
    @DisplayName("a type variable bounded by Void is refused on a generic client")
    void voidBoundingATypeVariableIsRefused() {
      Compilation compilation = compile(repo("T extends Void"), USER_ERROR);

      assertThat(compilation).failed();
      assertThat(compilation).hadErrorContaining("Replace Void with org.higherkindedj.hkt.Unit");
    }

    @Test
    @DisplayName("a type variable whose bounds include Void is refused")
    void voidInAnIntersectionBoundIsRefused() {
      Compilation compilation = compile(repo("T extends Void & java.io.Serializable"), USER_ERROR);

      assertThat(compilation).failed();
      assertThat(compilation).hadErrorContaining("Replace Void with org.higherkindedj.hkt.Unit");
    }

    @Test
    @DisplayName("a wildcard or type variable that other types fit is not read as Void")
    void otherBoundsAreNotVoid() {
      Compilation unbounded =
          compile(
              userApi("  @GetExchange(\"/{id}\")", "  MaybePath<?> find(@PathVariable String id);"),
              USER_ERROR);
      Compilation numeric = compile(repo("T extends Number"), USER_ERROR);

      assertThat(unbounded).succeeded();
      assertThat(numeric).succeeded();
    }

    private static JavaFileObject repo(String typeParameter) {
      return JavaFileObjects.forSourceLines(
          "com.example.Repo",
          "package com.example;",
          "import org.higherkindedj.hkt.effect.EitherPath;",
          "import org.higherkindedj.spring.client.HkjHttpClient;",
          "import org.springframework.web.bind.annotation.PathVariable;",
          "import org.springframework.web.service.annotation.DeleteExchange;",
          "import org.springframework.web.service.annotation.HttpExchange;",
          "@HttpExchange(\"/repo\")",
          "@HkjHttpClient",
          "public interface Repo<" + typeParameter + "> {",
          "  @DeleteExchange(\"/{id}\")",
          "  EitherPath<UserError, T> delete(@PathVariable String id);",
          "}");
    }
  }

  @Nested
  @DisplayName("a lookup that can also fail with a typed error")
  class MaybeInAnEither {

    private static final String MAYBE = "org.higherkindedj.hkt.maybe.Maybe";

    private String generated(String simpleName, JavaFileObject... sources) {
      Compilation compilation = compile(sources);
      assertThat(compilation).succeededWithoutWarnings();
      return contents(compilation.generatedSourceFile("com.example." + simpleName).orElseThrow())
          .replaceAll("\\s+", " ");
    }

    private JavaFileObject lookups(String success) {
      return userApi(
          "  @PostExchange(\"/now\") EitherPath<UserError, " + success + "> now();",
          "  @PostExchange(\"/later\") VTaskPath<Either<UserError, " + success + ">> later();");
    }

    @Test
    @DisplayName("asks Spring for what the Maybe holds, and reads a 404 as Nothing")
    void readsTheMaybe() {
      JavaFileObject[] sources = {lookups(MAYBE + "<UserDto>"), USER_DTO, USER_ERROR};

      Truth.assertThat(generated("UserApiHttpExchange", sources))
          .containsMatch(
              "ResponseEntity<UserDto> now\\(.*ResponseEntity<UserDto> later\\(|"
                  + "ResponseEntity<UserDto> later\\(.*ResponseEntity<UserDto> now\\(");
      String client = generated("UserApiClient", sources);
      Truth.assertThat(client)
          .contains(
              "HkjClientExchange.either(HkjClientExchange.nothingOn404("
                  + "HkjClientExchange.maybeBody(this.retry.repeatingUnsent("
                  + "() -> this.http.now()))), this.nowDecoder)");
      Truth.assertThat(client)
          .contains(
              "HkjClientExchange.eitherVTask(HkjClientExchange.nothingOn404("
                  + "HkjClientExchange.maybeBody(this.retry.repeatingUnsent("
                  + "() -> this.http.later()))), this.laterDecoder)");
    }

    @Test
    @DisplayName("ignores the body where the Maybe holds a Unit")
    void unitIgnoresTheBody() {
      JavaFileObject[] sources = {lookups(MAYBE + "<org.higherkindedj.hkt.Unit>"), USER_ERROR};

      Truth.assertThat(generated("UserApiHttpExchange", sources))
          .contains("ResponseEntity<Void> now(");
      Truth.assertThat(generated("UserApiClient", sources))
          .contains(
              "HkjClientExchange.either(HkjClientExchange.nothingOn404("
                  + "HkjClientExchange.maybeUnitBody(this.retry.repeatingUnsent("
                  + "() -> this.http.now()))), this.nowDecoder)");
    }

    @Test
    @DisplayName("leaves a 404 an error where the method's @OnStatus names it, and only there")
    void onStatus404Wins() {
      String client =
          generated(
              "UserApiClient",
              userApi(
                  "  @org.higherkindedj.spring.client.OnStatus(value = 404, error = UserError.class)",
                  "  @GetExchange(\"/a\") EitherPath<UserError, " + MAYBE + "<UserDto>> named();",
                  "  @org.higherkindedj.spring.client.OnStatus(value = 409, error = UserError.class)",
                  "  @GetExchange(\"/b\") EitherPath<UserError, " + MAYBE + "<UserDto>> other();"),
              USER_DTO,
              USER_ERROR);

      Truth.assertThat(client)
          .contains(
              "HkjClientExchange.either(HkjClientExchange.maybeBody(this.retry.repeating("
                  + "() -> this.http.named(), this.namedDecoder)), this.namedDecoder)");
      Truth.assertThat(client)
          .contains(
              "HkjClientExchange.either(HkjClientExchange.nothingOn404(HkjClientExchange.maybeBody("
                  + "this.retry.repeatingLookup(() -> this.http.other(), this.otherDecoder))),"
                  + " this.otherDecoder)");
    }

    @Test
    @DisplayName("reads a Maybe that an extends clause binds a base's type variable to")
    void boundByAnExtendsClause() {
      JavaFileObject base =
          JavaFileObjects.forSourceLines(
              "com.example.Base",
              "package com.example;",
              "public interface Base<R> {",
              "  @org.springframework.web.service.annotation.PostExchange(\"/find\")",
              "  org.higherkindedj.hkt.effect.EitherPath<UserError, R> find();",
              "}");
      JavaFileObject child =
          JavaFileObjects.forSourceLines(
              "com.example.UserApi",
              "package com.example;",
              "@org.higherkindedj.spring.client.HkjHttpClient",
              "public interface UserApi extends Base<" + MAYBE + "<UserDto>> {}");

      Truth.assertThat(generated("UserApiHttpExchange", base, child, USER_DTO, USER_ERROR))
          .contains("ResponseEntity<UserDto> find(");
      Truth.assertThat(generated("UserApiClient", base, child, USER_DTO, USER_ERROR))
          .contains("HkjClientExchange.nothingOn404(");
    }

    @ParameterizedTest
    @DisplayName("refuses, on each Path, a Maybe that does not name the type to read a body as")
    @ValueSource(
        strings = {
          MAYBE,
          MAYBE + "<?>",
          MAYBE + "<? extends UserDto>",
          "? extends " + MAYBE + "<UserDto>"
        })
    void unnamedTypeIsRefused(String success) {
      Compilation compilation = compile(lookups(success), USER_DTO, USER_ERROR);

      assertThat(compilation).failed();
      assertThat(compilation).hadErrorCount(2);
      assertThat(compilation)
          .hadErrorContaining(
              "from the success type "
                  + success.replace("UserDto", "com.example.UserDto")
                  + ". Write it as a Maybe that names the type, such as Maybe<UserDto>.");
    }

    @Test
    @DisplayName("refuses a Maybe of Void, on each Path, with a fix line naming Unit")
    void voidIsRefused() {
      Compilation compilation = compile(lookups(MAYBE + "<Void>"), USER_ERROR);

      assertThat(compilation).failed();
      assertThat(compilation).hadErrorCount(2);
      assertThat(compilation).hadErrorContaining("Replace Void with org.higherkindedj.hkt.Unit");
    }
  }

  @Nested
  @DisplayName("a ResponseEntity success type")
  class EntitySuccess {

    private static final String ENTITY = "org.springframework.http.ResponseEntity";
    private static final String UNIT = "org.higherkindedj.hkt.Unit";

    @Test
    @DisplayName("the native method returns the entity as declared, not an entity in an entity")
    void entityIsKept() {
      Compilation compilation =
          compile(
              userApi(
                  "  @GetExchange(\"/{id}\")",
                  "  EitherPath<UserError, " + ENTITY + "<UserDto>> get(@PathVariable String id);",
                  "  @GetExchange(\"/all\")",
                  "  VTaskPath<Either<UserError, " + ENTITY + "<java.util.List<UserDto>>>> all();",
                  "  @PostExchange(\"/{id}/ping\")",
                  "  EitherPath<UserError, " + ENTITY + "<" + UNIT + ">> ping(",
                  "      @PathVariable String id);",
                  "  @PostExchange(\"/ping\")",
                  "  VTaskPath<Either<UserError, " + ENTITY + "<" + UNIT + ">>> pingAll();"),
              USER_DTO,
              USER_ERROR);

      assertThat(compilation).succeededWithoutWarnings();
      var nativeInterface =
          assertThat(compilation)
              .generatedSourceFile("com.example.UserApiHttpExchange")
              .contentsAsUtf8String();
      nativeInterface.contains(" ResponseEntity<UserDto> get(");
      nativeInterface.contains(" ResponseEntity<List<UserDto>> all(");
      nativeInterface.contains(" ResponseEntity<Void> ping(");
      nativeInterface.contains(" ResponseEntity<Void> pingAll(");
      var facade =
          assertThat(compilation)
              .generatedSourceFile("com.example.UserApiClient")
              .contentsAsUtf8String();
      facade.contains("HkjClientExchange.eitherEntity(");
      facade.contains("HkjClientExchange.eitherVTaskEntity(");
      facade.contains("HkjClientExchange.eitherEntityUnit(");
      facade.contains("HkjClientExchange.eitherVTaskEntityUnit(");
    }

    @Test
    @DisplayName("a base's type variable the client binds to an entity is kept too")
    void entityBoundInAGenericBase() {
      Compilation compilation =
          compile(
              JavaFileObjects.forSourceLines(
                  "com.example.Repo",
                  "package com.example;",
                  "import org.higherkindedj.hkt.effect.EitherPath;",
                  "import org.springframework.web.service.annotation.GetExchange;",
                  "public interface Repo<T> {",
                  "  @GetExchange(\"/first\") EitherPath<UserError, T> first();",
                  "}"),
              JavaFileObjects.forSourceLines(
                  "com.example.Users",
                  "package com.example;",
                  "@org.higherkindedj.spring.client.HkjHttpClient",
                  "public interface Users extends Repo<" + ENTITY + "<UserDto>> {}"),
              USER_DTO,
              USER_ERROR);

      assertThat(compilation).succeeded();
      assertThat(compilation)
          .generatedSourceFile("com.example.UsersHttpExchange")
          .contentsAsUtf8String()
          .contains(" ResponseEntity<UserDto> first(");
    }

    @Test
    @DisplayName("a MaybePath of an entity is refused, naming the Paths that keep the headers")
    void maybePathIsRefused() {
      Compilation compilation =
          compile(
              userApi("  @GetExchange", "  MaybePath<" + ENTITY + "<UserDto>> find();"), USER_DTO);

      assertThat(compilation).failed();
      assertThat(compilation).hadErrorCount(1);
      assertThat(compilation)
          .hadErrorContaining("Return EitherPath<E, ResponseEntity<T>> or VTaskPath<Either<E,");
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(
        strings = {
          ENTITY,
          ENTITY + "<?>",
          ENTITY + "<? extends UserDto>",
          "? extends " + ENTITY + "<UserDto>",
          ENTITY + "<org.higherkindedj.hkt.maybe.Maybe<UserDto>>"
        })
    @DisplayName("an entity that does not write its body type is refused")
    void unwrittenBodyIsRefused(String success) {
      Compilation compilation =
          compile(
              userApi("  @GetExchange", "  EitherPath<UserError, " + success + "> get();"),
              USER_DTO,
              USER_ERROR);

      assertThat(compilation).failed();
      assertThat(compilation).hadErrorCount(1);
      assertThat(compilation).hadErrorContaining("does not say what the body is read as");
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"EitherPath<UserError, %s>", "VTaskPath<Either<UserError, %s>>"})
    @DisplayName("a Maybe of an entity is refused, as its Nothing has no headers either")
    void maybeInAnEitherIsRefused(String path) {
      Compilation compilation =
          compile(
              userApi(
                  "  @GetExchange",
                  "  "
                      + path.formatted("org.higherkindedj.hkt.maybe.Maybe<" + ENTITY + "<UserDto>>")
                      + " find();"),
              USER_DTO,
              USER_ERROR);

      assertThat(compilation).failed();
      assertThat(compilation).hadErrorCount(1);
      assertThat(compilation).hadErrorContaining("not supported on a MaybePath or in a Maybe");
    }

    @Test
    @DisplayName(
        "a type variable bounded by an entity is refused, as it does not write the body type")
    void variableBoundedByAnEntityIsRefused() {
      Compilation compilation =
          compile(
              userApi(
                  "  @GetExchange",
                  "  <T extends " + ENTITY + "<UserDto>> EitherPath<UserError, T> get();"),
              USER_DTO,
              USER_ERROR);

      assertThat(compilation).failed();
      assertThat(compilation).hadErrorCount(1);
      assertThat(compilation).hadErrorContaining("does not say what the body is read as");
    }

    @Test
    @DisplayName("an entity of Void is refused, naming Unit")
    void voidBodyIsRefused() {
      Compilation compilation =
          compile(
              userApi("  @GetExchange", "  EitherPath<UserError, " + ENTITY + "<Void>> get();"),
              USER_ERROR);

      assertThat(compilation).failed();
      assertThat(compilation).hadErrorCount(1);
      assertThat(compilation)
          .hadErrorContaining("Replace Void with org.higherkindedj.hkt.Unit: the client then");
    }
  }

  @Nested
  @DisplayName("an endpoint whose errors carry nothing")
  class NoErrorBody {

    private static final String VOID_ERROR =
        "@HkjHttpClient error type Void cannot hold a value, but a Left always holds one. Replace"
            + " Void with org.higherkindedj.hkt.Unit: the default decoder then reads no error body,"
            + " and every error response gives Left(Unit.INSTANCE).";

    @Test
    @DisplayName("Unit is decoded by its own class, declared or named by an @OnStatus")
    void unitErrorGenerates() {
      Compilation compilation =
          compile(
              userApi(
                  "  @GetExchange(\"/{id}\")",
                  "  EitherPath<org.higherkindedj.hkt.Unit, UserDto> get(@PathVariable String id);",
                  "  @GetExchange(\"/{id}/later\")",
                  "  VTaskPath<Either<org.higherkindedj.hkt.Unit, UserDto>> getLater(",
                  "      @PathVariable String id);",
                  "  @GetExchange(\"/{id}/any\")",
                  "  @org.higherkindedj.spring.client.OnStatus(",
                  "      value = 404, error = org.higherkindedj.hkt.Unit.class)",
                  "  EitherPath<Object, UserDto> getAny(@PathVariable String id);"),
              USER_DTO);

      assertThat(compilation).succeeded();
      assertThat(compilation)
          .generatedSourceFile("com.example.UserApiClient")
          .contentsAsUtf8String()
          .contains("this.getDecoder = decoderFactory.create(Unit.class)");
      assertThat(compilation)
          .generatedSourceFile("com.example.UserApiClient")
          .contentsAsUtf8String()
          .contains("this.getLaterDecoder = decoderFactory.create(Unit.class)");
      assertThat(compilation)
          .generatedSourceFile("com.example.UserApiClient")
          .contentsAsUtf8String()
          .contains(".on(404, Unit.class)");
    }

    @Test
    @DisplayName("a class of your own named Void is not java.lang.Void, and generates")
    void ownVoidGenerates() {
      Compilation compilation =
          compile(
              userApi(
                  "  @GetExchange(\"/{id}\")",
                  "  EitherPath<Void, UserDto> get(@PathVariable String id);"),
              USER_DTO,
              JavaFileObjects.forSourceLines(
                  "com.example.Void",
                  "package com.example;",
                  "public record Void(String code) {}"));

      assertThat(compilation).succeeded();
      assertThat(compilation)
          .generatedSourceFile("com.example.UserApiClient")
          .contentsAsUtf8String()
          .contains("decoderFactory.create(Void.class)");
    }

    @Test
    @DisplayName("a Void error is refused, with a fix line naming Unit")
    void voidErrorIsRefused() {
      JavaFileObject source =
          userApi(
              "  @GetExchange(\"/{id}\")",
              "  EitherPath<Void, UserDto> get(@PathVariable String id);");
      Compilation compilation = compile(source, USER_DTO);

      assertThat(compilation).hadErrorCount(1);
      assertThat(compilation)
          .hadErrorContaining(VOID_ERROR)
          .inFile(source)
          .onLineContaining("get(");
    }

    @Test
    @DisplayName("a VTaskPath with Void on both sides hears about each")
    void voidOnBothSidesOfAVTaskPath() {
      Compilation compilation =
          compile(
              userApi(
                  "  @GetExchange(\"/{id}\")",
                  "  VTaskPath<Either<Void, Void>> delete(@PathVariable String id);"));

      assertThat(compilation).hadErrorCount(2);
      assertThat(compilation).hadErrorContaining(VOID_ERROR);
      assertThat(compilation).hadErrorContaining("@HkjHttpClient success type Void");
    }

    @Test
    @DisplayName("a Void @OnStatus is refused, naming Unit only where a Unit would be assignable")
    void voidOnStatusIsRefused() {
      JavaFileObject source =
          userApi(
              "  @GetExchange(\"/{id}\")",
              "  @org.higherkindedj.spring.client.OnStatus(value = 404, error = Void.class)",
              "  EitherPath<Object, UserDto> anyError(@PathVariable String id);",
              "  @GetExchange(\"/{id}/typed\")",
              "  @org.higherkindedj.spring.client.OnStatus(value = 404, error = Void.class)",
              "  EitherPath<UserError, UserDto> typedError(@PathVariable String id);");
      Compilation compilation = compile(source, USER_DTO, USER_ERROR);

      assertThat(compilation).hadErrorCount(2);
      assertThat(compilation)
          .hadErrorContaining(
              "@OnStatus error type Void cannot hold a value, but a Left always holds one. Replace"
                  + " Void with org.higherkindedj.hkt.Unit: the default decoder then reads no error"
                  + " body, and every 404 response gives Left(Unit.INSTANCE).")
          .inFile(source)
          .onLineContaining("anyError(");
      assertThat(compilation)
          .hadErrorContaining("@OnStatus error type java.lang.Void is not assignable")
          .inFile(source)
          .onLineContaining("typedError(");
    }
  }

  @Nested
  @DisplayName("copies arbitrary mapping-annotation attributes through faithfully")
  class CopyThrough {

    @Test
    @DisplayName("multi-attribute exchange annotations are reproduced on the native interface")
    void multiAttribute() {
      Compilation compilation =
          compile(
              userApi(
                  "  @GetExchange(url = \"/{id}\", accept = \"application/json\")",
                  "  EitherPath<UserError, UserDto> getUser(@PathVariable String id);"),
              USER_DTO,
              USER_ERROR);

      assertThat(compilation).succeeded();
      assertThat(compilation)
          .generatedSourceFile("com.example.UserApiHttpExchange")
          .contentsAsUtf8String()
          .contains("accept = \"application/json\"");
    }

    @Test
    @DisplayName("an array written empty is copied as written, wherever the annotation is")
    void emptyArray() {
      // Neither Listed nor Typed has a default, so leaving out an array written empty would not
      // compile. They are on the client, a method, a parameter and a type, and nested in another
      // annotation.
      Compilation compilation =
          compile(
              JavaFileObjects.forSourceLines(
                  "com.example.Listed",
                  "package com.example;",
                  "import java.lang.annotation.ElementType;",
                  "import java.lang.annotation.Target;",
                  "@Target({ElementType.TYPE, ElementType.METHOD, ElementType.PARAMETER})",
                  "public @interface Listed { String[] value(); String[] tags(); }"),
              JavaFileObjects.forSourceLines(
                  "com.example.Typed",
                  "package com.example;",
                  "import java.lang.annotation.ElementType;",
                  "import java.lang.annotation.Target;",
                  "@Target(ElementType.TYPE_USE)",
                  "public @interface Typed { String[] value(); }"),
              JavaFileObjects.forSourceLines(
                  "com.example.Holder",
                  "package com.example;",
                  "import java.lang.annotation.ElementType;",
                  "import java.lang.annotation.Target;",
                  "@Target(ElementType.METHOD)",
                  "public @interface Holder { Listed value(); }"),
              JavaFileObjects.forSourceLines(
                  "com.example.UserApi",
                  "package com.example;",
                  "import org.higherkindedj.hkt.effect.EitherPath;",
                  "import org.higherkindedj.spring.client.HkjHttpClient;",
                  "import org.springframework.web.bind.annotation.PathVariable;",
                  "import org.springframework.web.service.annotation.GetExchange;",
                  "import org.springframework.web.service.annotation.HttpExchange;",
                  "@HttpExchange(\"/users\")",
                  "@Listed(value = {}, tags = \"client\")",
                  "@HkjHttpClient",
                  "public interface UserApi {",
                  "  @GetExchange(\"/{id}\")",
                  "  @Listed(value = \"method\", tags = {})",
                  "  @Holder(@Listed(value = {}, tags = {}))",
                  "  EitherPath<UserError, @Typed({}) UserDto> getUser(",
                  "      @PathVariable @Listed(value = {}, tags = \"parameter\") String id);",
                  "}"),
              USER_DTO,
              USER_ERROR);

      // Each generated file is compiled here too, so one missing an empty array fails the build.
      assertThat(compilation).succeeded();
      assertThat(compilation)
          .generatedSourceFile("com.example.UserApiHttpExchange")
          .contentsAsUtf8String()
          .containsMatch("@Listed\\(\\s*value = \\{},\\s*tags = \"client\"\\s*\\)");
      assertThat(compilation)
          .generatedSourceFile("com.example.UserApiHttpExchange")
          .contentsAsUtf8String()
          .contains("@Holder(@Listed(value = {}, tags = {}))");
    }

    @Test
    @DisplayName("a float or double with no literal is copied as the constant that holds it")
    void notFiniteNumber() {
      // NaN and Infinity are names in Java source, not literals, so a copy that wrote them as
      // javapoet does would not compile. One sits in an array, and one in a nested annotation.
      Compilation compilation =
          compile(
              JavaFileObjects.forSourceLines(
                  "com.example.Range",
                  "package com.example;",
                  "import java.lang.annotation.ElementType;",
                  "import java.lang.annotation.Target;",
                  "@Target({ElementType.METHOD, ElementType.PARAMETER})",
                  "public @interface Range { double min(); double max(); float[] steps(); }"),
              JavaFileObjects.forSourceLines(
                  "com.example.Ranged",
                  "package com.example;",
                  "import java.lang.annotation.ElementType;",
                  "import java.lang.annotation.Target;",
                  "@Target(ElementType.METHOD)",
                  "public @interface Ranged { Range value(); }"),
              JavaFileObjects.forSourceLines(
                  "com.example.UserApi",
                  "package com.example;",
                  "import org.higherkindedj.hkt.effect.EitherPath;",
                  "import org.higherkindedj.spring.client.HkjHttpClient;",
                  "import org.springframework.web.bind.annotation.PathVariable;",
                  "import org.springframework.web.service.annotation.GetExchange;",
                  "import org.springframework.web.service.annotation.HttpExchange;",
                  "@HttpExchange(\"/users\")",
                  "@HkjHttpClient",
                  "public interface UserApi {",
                  "  @GetExchange(\"/{id}\")",
                  "  @Ranged(@Range(min = Double.NaN, max = 1.5, steps = {}))",
                  "  EitherPath<UserError, UserDto> getUser(",
                  "      @PathVariable",
                  "      @Range(",
                  "          min = Double.NEGATIVE_INFINITY,",
                  "          max = Double.POSITIVE_INFINITY,",
                  "          steps = {0.5f, Float.NaN, Float.POSITIVE_INFINITY})",
                  "      String id);",
                  "}"),
              USER_DTO,
              USER_ERROR);

      // Each generated file is compiled here too, so a name javac cannot resolve fails the build.
      assertThat(compilation).succeeded();
      assertThat(compilation)
          .generatedSourceFile("com.example.UserApiHttpExchange")
          .contentsAsUtf8String()
          .contains("@Ranged(@Range(min = Double.NaN, max = 1.5, steps = {}))");
      assertThat(compilation)
          .generatedSourceFile("com.example.UserApiHttpExchange")
          .contentsAsUtf8String()
          .containsMatch(
              "@Range\\(\\s*min = Double\\.NEGATIVE_INFINITY,\\s*max = Double\\.POSITIVE_INFINITY,"
                  + "\\s*steps = \\{\\s*0\\.5f,\\s*Float\\.NaN,\\s*Float\\.POSITIVE_INFINITY\\s*}\\s*\\)");
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(
        strings = {
          "@Text(\"a\\u2028b\")",
          "@Text(mark = '\\u2029')",
          "@Text(\"\\udc00x\")",
          "@Text(mark = '\\ud800')",
          "@Text(\"caf\\u00e9\")"
        })
    @DisplayName("a character outside ASCII is copied as its escape")
    void characterOutsideAscii(String annotation) {
      Compilation compilation =
          compile(
              JavaFileObjects.forSourceLines(
                  "com.example.Text",
                  "package com.example;",
                  "import java.lang.annotation.ElementType;",
                  "import java.lang.annotation.Target;",
                  "@Target(ElementType.METHOD)",
                  "public @interface Text { String value() default \"\"; char mark() default ' '; }"),
              userApi(
                  "  @GetExchange(\"/{id}\")",
                  "  " + annotation,
                  "  EitherPath<UserError, UserDto> getUser(@PathVariable String id);"),
              USER_DTO,
              USER_ERROR);

      // Each generated file is compiled here too, so a literal cut in two fails the build.
      assertThat(compilation).succeeded();
      assertThat(compilation)
          .generatedSourceFile("com.example.UserApiHttpExchange")
          .contentsAsUtf8String()
          // javapoet gives a named member a line of its own
          .containsMatch(
              "@Text\\(\\s*"
                  + Pattern.quote(annotation.substring("@Text(".length(), annotation.length() - 1))
                  + "\\s*\\)");
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"\"a\\u2028b\"", "\"caf\\u00e9\""})
    @DisplayName("a group with a character outside ASCII is written with its escape")
    void groupOutsideAscii(String group) {
      Compilation compilation =
          compile(
              JavaFileObjects.forSourceLines(
                  "com.example.UserApi",
                  "package com.example;",
                  "import org.higherkindedj.hkt.effect.EitherPath;",
                  "import org.higherkindedj.spring.client.HkjHttpClient;",
                  "import org.springframework.web.service.annotation.GetExchange;",
                  "@HkjHttpClient(group = " + group + ")",
                  "public interface UserApi {",
                  "  @GetExchange(\"/users\")",
                  "  EitherPath<UserError, UserDto> get();",
                  "}"),
              USER_DTO,
              USER_ERROR);

      assertThat(compilation).succeeded();
      assertThat(compilation)
          .generatedSourceFile("com.example.UserApiClientConfiguration")
          .contentsAsUtf8String()
          .contains("group = " + group);
    }

    @Test
    @DisplayName("a binding named empty is given the parameter's name, as an unnamed one is")
    void emptyBindingName() {
      // Spring reads an empty name as none and binds by the parameter's, which a build without
      // -parameters does not keep. The empty name gives way, so the copy carries one name.
      Compilation compilation =
          compile(
              JavaFileObjects.forSourceLines(
                  "com.example.UserApi",
                  "package com.example;",
                  "import org.higherkindedj.hkt.effect.EitherPath;",
                  "import org.higherkindedj.spring.client.HkjHttpClient;",
                  "import org.springframework.web.bind.annotation.PathVariable;",
                  "import org.springframework.web.bind.annotation.RequestHeader;",
                  "import org.springframework.web.bind.annotation.RequestParam;",
                  "import org.springframework.web.service.annotation.GetExchange;",
                  "import org.springframework.web.service.annotation.HttpExchange;",
                  "@HttpExchange(\"/users\")",
                  "@HkjHttpClient",
                  "public interface UserApi {",
                  "  @GetExchange(\"/{id}\")",
                  "  EitherPath<UserError, UserDto> getUser(",
                  "      @PathVariable(\"\") String id,",
                  "      @RequestParam(name = \"\") String q,",
                  "      @RequestHeader(value = \"\", required = false) String trace);",
                  "}"),
              USER_DTO,
              USER_ERROR);

      // Each generated file is compiled here too, so a second value beside an empty one fails it.
      assertThat(compilation).succeeded();
      var nativeIface =
          assertThat(compilation)
              .generatedSourceFile("com.example.UserApiHttpExchange")
              .contentsAsUtf8String();
      nativeIface.contains("@PathVariable(\"id\") String id");
      nativeIface.contains("@RequestParam(\"q\") String q");
      nativeIface.containsMatch(
          "@RequestHeader\\(\\s*required = false,\\s*value = \"trace\"\\s*\\)\\s*String trace");
      nativeIface.doesNotContain("name = \"\"");
    }
  }

  @Nested
  @DisplayName("aggregate Map/MultiValueMap binders are left unnamed")
  class AggregateBinders {

    // A Map/MultiValueMap parameter on @RequestParam/@RequestHeader/@CookieValue, or a Map on
    // @PathVariable, is an aggregate binder: unnamed, it binds *every* name/value pair. Injecting a
    // name would turn it into a single-entry binder, so the processor must leave these unnamed
    // while still naming ordinary scalar parameters.
    private final Compilation compilation =
        compile(
            JavaFileObjects.forSourceLines(
                "com.example.AggApi",
                "package com.example;",
                "import java.util.Map;",
                "import org.higherkindedj.hkt.effect.EitherPath;",
                "import org.higherkindedj.spring.client.HkjHttpClient;",
                "import org.springframework.util.MultiValueMap;",
                "import org.springframework.web.bind.annotation.CookieValue;",
                "import org.springframework.web.bind.annotation.PathVariable;",
                "import org.springframework.web.bind.annotation.RequestHeader;",
                "import org.springframework.web.bind.annotation.RequestParam;",
                "import org.springframework.web.service.annotation.GetExchange;",
                "import org.springframework.web.service.annotation.HttpExchange;",
                "@HttpExchange(\"/agg\")",
                "@HkjHttpClient",
                "public interface AggApi {",
                "  @GetExchange(\"/search\")",
                "  EitherPath<UserError, UserDto> search(@RequestParam Map<String, String> params);",
                "  @GetExchange(\"/headers\")",
                "  EitherPath<UserError, UserDto> headers("
                    + "@RequestHeader MultiValueMap<String, String> headers);",
                "  @GetExchange(\"/cookies\")",
                "  EitherPath<UserError, UserDto> cookies(@CookieValue Map<String, String> cookies);",
                "  @GetExchange(\"/vars\")",
                "  EitherPath<UserError, UserDto> vars(@PathVariable Map<String, String> vars);",
                "  @GetExchange(\"/one\")",
                "  EitherPath<UserError, UserDto> one(@RequestParam String q);",
                "}"),
            USER_DTO,
            USER_ERROR);

    @Test
    @DisplayName("no explicit name is injected for aggregate Map/MultiValueMap parameters")
    void leavesAggregateBindersUnnamed() {
      assertThat(compilation).succeeded();
      var nativeIface =
          assertThat(compilation)
              .generatedSourceFile("com.example.AggApiHttpExchange")
              .contentsAsUtf8String();
      nativeIface.doesNotContain("@RequestParam(\"params\")");
      nativeIface.doesNotContain("@RequestHeader(\"headers\")");
      nativeIface.doesNotContain("@CookieValue(\"cookies\")");
      nativeIface.doesNotContain("@PathVariable(\"vars\")");
    }

    @Test
    @DisplayName("scalar parameters alongside aggregate binders still get an explicit name")
    void namesScalarParameters() {
      assertThat(compilation).succeeded();
      assertThat(compilation)
          .generatedSourceFile("com.example.AggApiHttpExchange")
          .contentsAsUtf8String()
          .contains("@RequestParam(\"q\")");
    }
  }

  @Nested
  @DisplayName("@OnStatus per-status error overrides")
  class OnStatusOverrides {

    private static final JavaFileObject API_ERR =
        JavaFileObjects.forSourceLines(
            "com.example.ApiErr",
            "package com.example;",
            "public sealed interface ApiErr permits NotFound, Conflict, Generic {}");
    private static final JavaFileObject NOT_FOUND =
        JavaFileObjects.forSourceLines(
            "com.example.NotFound",
            "package com.example;",
            "public record NotFound(String message) implements ApiErr {}");
    private static final JavaFileObject CONFLICT =
        JavaFileObjects.forSourceLines(
            "com.example.Conflict",
            "package com.example;",
            "public record Conflict(String message) implements ApiErr {}");
    private static final JavaFileObject GENERIC =
        JavaFileObjects.forSourceLines(
            "com.example.Generic",
            "package com.example;",
            "public record Generic(String code, String message) implements ApiErr {}");

    private JavaFileObject api(String... methodLines) {
      String[] header = {
        "package com.example;",
        "import org.higherkindedj.hkt.effect.EitherPath;",
        "import org.higherkindedj.spring.client.HkjHttpClient;",
        "import org.higherkindedj.spring.client.OnStatus;",
        "import org.springframework.web.bind.annotation.PathVariable;",
        "import org.springframework.web.service.annotation.GetExchange;",
        "import org.springframework.web.service.annotation.HttpExchange;",
        "@HttpExchange(\"/users\")",
        "@HkjHttpClient",
        "public interface OsApi {"
      };
      String[] lines = new String[header.length + methodLines.length + 1];
      System.arraycopy(header, 0, lines, 0, header.length);
      System.arraycopy(methodLines, 0, lines, header.length, methodLines.length);
      lines[lines.length - 1] = "}";
      return JavaFileObjects.forSourceLines("com.example.OsApi", lines);
    }

    @Test
    @DisplayName("generates a status-dispatching decoder for mapped statuses")
    void dispatchingDecoder() {
      Compilation compilation =
          compile(
              api(
                  "  @GetExchange(\"/{id}\")",
                  "  @OnStatus(value = 404, error = NotFound.class)",
                  "  @OnStatus(value = 409, error = Conflict.class)",
                  "  EitherPath<ApiErr, UserDto> getUser(@PathVariable String id);"),
              USER_DTO,
              API_ERR,
              NOT_FOUND,
              CONFLICT,
              GENERIC);

      assertThat(compilation).succeeded();
      assertThat(compilation)
          .generatedSourceFile("com.example.OsApiClient")
          .contentsAsUtf8String()
          .contains("ResponseErrorDecoders.<ApiErr>forDefault(decoderFactory, ApiErr.class)");
      assertThat(compilation)
          .generatedSourceFile("com.example.OsApiClient")
          .contentsAsUtf8String()
          .contains(".on(404, NotFound.class)");
      assertThat(compilation)
          .generatedSourceFile("com.example.OsApiClient")
          .contentsAsUtf8String()
          .contains(".on(409, Conflict.class)");
      // @OnStatus must not leak onto the native interface.
      assertThat(compilation)
          .generatedSourceFile("com.example.OsApiHttpExchange")
          .contentsAsUtf8String()
          .doesNotContain("@OnStatus");
    }

    @Test
    @DisplayName("errors when an override type is not assignable to the declared error type")
    void incompatibleOverride() {
      JavaFileObject source =
          api(
              "  @GetExchange(\"/{id}\")",
              "  @OnStatus(value = 404, error = UserDto.class)",
              "  EitherPath<ApiErr, UserDto> getUser(@PathVariable String id);");
      Compilation compilation = compile(source, USER_DTO, API_ERR, NOT_FOUND, CONFLICT, GENERIC);

      // A method the client declares itself is reported at its own declaration.
      assertThat(compilation)
          .hadErrorContaining("@OnStatus error type com.example.UserDto is not assignable")
          .inFile(source)
          .onLineContaining("getUser");
    }

    @Test
    @DisplayName("warns when @OnStatus is placed on a MaybePath method")
    void onStatusOnMaybeWarns() {
      Compilation compilation =
          compile(
              api(
                  "  @GetExchange(\"/{id}\")",
                  "  @OnStatus(value = 404, error = NotFound.class)",
                  "  org.higherkindedj.hkt.effect.MaybePath<UserDto> find(@PathVariable String id);"),
              USER_DTO,
              API_ERR,
              NOT_FOUND,
              CONFLICT,
              GENERIC);

      assertThat(compilation).succeeded();
      assertThat(compilation).hadWarningContaining("no effect on a MaybePath");
    }

    @Test
    @DisplayName("errors on an array @OnStatus error type instead of crashing")
    void arrayOverrideType() {
      Compilation compilation =
          compile(
              api(
                  "  @GetExchange(\"/{id}\")",
                  "  @OnStatus(value = 404, error = UserDto[].class)",
                  "  EitherPath<Object, UserDto> getUser(@PathVariable String id);"),
              USER_DTO,
              API_ERR,
              NOT_FOUND,
              CONFLICT,
              GENERIC);

      assertThat(compilation).hadErrorContaining("concrete, non-generic");
    }

    @Test
    @DisplayName("warns on a duplicate @OnStatus for the same status")
    void duplicateStatusWarns() {
      Compilation compilation =
          compile(
              api(
                  "  @GetExchange(\"/{id}\")",
                  "  @OnStatus(value = 404, error = NotFound.class)",
                  "  @OnStatus(value = 404, error = Conflict.class)",
                  "  EitherPath<ApiErr, UserDto> getUser(@PathVariable String id);"),
              USER_DTO,
              API_ERR,
              NOT_FOUND,
              CONFLICT,
              GENERIC);

      assertThat(compilation).hadWarningContaining("Duplicate @OnStatus");
    }

    /** A client whose one method, of the given return type, carries the annotations. */
    private Compilation compileOverrides(String annotations, String returnType) {
      return compile(
          api(
              "  @GetExchange(\"/{id}\")",
              "  " + annotations,
              "  " + returnType + " getUser(@PathVariable String id);"),
          USER_DTO,
          API_ERR,
          NOT_FOUND,
          CONFLICT,
          GENERIC);
    }

    private static List<String> messages(List<Diagnostic<? extends JavaFileObject>> diagnostics) {
      return diagnostics.stream().map(diagnostic -> diagnostic.getMessage(null)).toList();
    }

    private static String neverMatches(int status) {
      return "@OnStatus("
          + status
          + ") can never match: a status code is a three-digit number from 100 to 999.";
    }

    private static String noEffect(int status) {
      return "@OnStatus("
          + status
          + ") has no effect unless the application adds its own status handler: Spring's"
          + " RestClient treats only 400 to 599 as errors.";
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(ints = {-404, 0, 99, 1000, 4004})
    @DisplayName("refuses a status outside 100 to 999, on the method")
    void statusOutsideTheRangeIsRefused(int status) {
      Compilation compilation =
          compileOverrides(
              "@OnStatus(value = " + status + ", error = NotFound.class)",
              "EitherPath<ApiErr, UserDto>");

      Assertions.assertThat(messages(compilation.errors())).containsExactly(neverMatches(status));
      assertThat(compilation)
          .hadErrorContaining(neverMatches(status))
          .inFile(api("", "", ""))
          .onLine(13);
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(ints = {100, 200, 399, 600, 999})
    @DisplayName(
        "warns of a status RestClient does not treat as an error, and maps it all the same")
    void statusThatIsNoErrorWarns(int status) {
      Compilation compilation =
          compileOverrides(
              "@OnStatus(value = " + status + ", error = NotFound.class)",
              "EitherPath<ApiErr, UserDto>");

      assertThat(compilation).succeeded();
      Assertions.assertThat(messages(compilation.warnings())).contains(noEffect(status));
      assertThat(compilation)
          .generatedSourceFile("com.example.OsApiClient")
          .contentsAsUtf8String()
          .contains(".on(" + status + ", NotFound.class)");
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(ints = {400, 404, 599})
    @DisplayName("says nothing of a status from 400 to 599")
    void errorStatusIsNotReported(int status) {
      Compilation compilation =
          compileOverrides(
              "@OnStatus(value = " + status + ", error = NotFound.class)",
              "EitherPath<ApiErr, UserDto>");

      assertThat(compilation).succeeded();
      Assertions.assertThat(messages(compilation.warnings()))
          .noneMatch(message -> message.contains("@OnStatus"));
    }

    @Test
    @DisplayName(
        "reports a status once however often it is named, beside what is wrong with its type")
    void statusIsReportedOnceBesideItsType() {
      Compilation compilation =
          compileOverrides(
              "@OnStatus(value = 4004, error = NotFound.class)"
                  + " @OnStatus(value = 4004, error = UserDto.class)"
                  + " @OnStatus(value = 99, error = Conflict.class)",
              "EitherPath<ApiErr, UserDto>");

      Assertions.assertThat(messages(compilation.errors()))
          .containsExactlyInAnyOrder(
              neverMatches(4004),
              neverMatches(99),
              "@OnStatus error type com.example.UserDto is not assignable to the method's error"
                  + " type com.example.ApiErr.");
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(ints = {4004, 200})
    @DisplayName("a MaybePath's status draws only the warning that @OnStatus has no effect there")
    void maybePathStatusDrawsOneWarning(int status) {
      Compilation compilation =
          compileOverrides(
              "@OnStatus(value = " + status + ", error = NotFound.class)",
              "org.higherkindedj.hkt.effect.MaybePath<UserDto>");

      assertThat(compilation).succeeded();
      Assertions.assertThat(messages(compilation.warnings()))
          .filteredOn(message -> message.contains("@OnStatus"))
          .containsExactly(
              "@OnStatus has no effect on a MaybePath method (it has no error channel).");
    }

    @Test
    @DisplayName("reports an inherited method's status on the client, its base compiled beside it")
    void inheritedStatusIsReportedOnTheClient() {
      JavaFileObject base =
          JavaFileObjects.forSourceLines(
              "com.example.BaseApi",
              "package com.example;",
              "import org.higherkindedj.hkt.effect.EitherPath;",
              "import org.higherkindedj.spring.client.OnStatus;",
              "import org.springframework.web.bind.annotation.PathVariable;",
              "import org.springframework.web.service.annotation.GetExchange;",
              "public interface BaseApi {",
              "  @GetExchange(\"/{id}\")",
              "  @OnStatus(value = 4004, error = NotFound.class)",
              "  @OnStatus(value = 600, error = Conflict.class)",
              "  EitherPath<ApiErr, UserDto> getUser(@PathVariable String id);",
              "}");
      JavaFileObject child =
          JavaFileObjects.forSourceLines(
              "com.example.ChildApi",
              "package com.example;",
              "@org.higherkindedj.spring.client.HkjHttpClient",
              "public interface ChildApi extends BaseApi {}");

      Compilation compilation =
          compile(base, child, USER_DTO, API_ERR, NOT_FOUND, CONFLICT, GENERIC);

      String inherited = "'getUser', inherited from 'BaseApi': ";
      assertThat(compilation)
          .hadErrorContaining(inherited + neverMatches(4004))
          .inFile(child)
          .onLine(3);
      assertThat(compilation)
          .hadWarningContaining(inherited + noEffect(600))
          .inFile(child)
          .onLine(3);
    }

    @Test
    @DisplayName("an unresolvable override type in the client's own source is not called missing")
    void unresolvableLocalOverrideIsLeftToJavac() {
      Compilation compilation =
          compile(
              api(
                  "  @GetExchange(\"/{id}\")",
                  "  @OnStatus(value = 404, error = NotFund.class)",
                  "  EitherPath<ApiErr, UserDto> getUser(@PathVariable String id);"),
              USER_DTO,
              API_ERR,
              NOT_FOUND,
              CONFLICT,
              GENERIC);

      // javac names the unresolvable type itself. The missing-dependency advice belongs to a type
      // named in a class file, where javac says nothing, and would misdirect a typo.
      assertThat(compilation).hadErrorContaining("cannot find symbol");
      Assertions.assertThat(compilation.errors())
          .noneMatch(error -> error.getMessage(null).contains("classpath"));
    }
  }

  @Nested
  @DisplayName("generates inherited abstract @HttpExchange methods")
  class Inheritance {

    @Test
    @DisplayName("a client extending a base interface generates the inherited methods")
    void inheritedMethods() {
      Compilation compilation =
          compile(
              JavaFileObjects.forSourceLines(
                  "com.example.BaseApi",
                  "package com.example;",
                  "import org.higherkindedj.hkt.effect.EitherPath;",
                  "import org.springframework.web.bind.annotation.PathVariable;",
                  "import org.springframework.web.service.annotation.GetExchange;",
                  "public interface BaseApi {",
                  "  @GetExchange(\"/{id}\")",
                  "  EitherPath<UserError, UserDto> getUser(@PathVariable String id);",
                  "}"),
              JavaFileObjects.forSourceLines(
                  "com.example.ChildApi",
                  "package com.example;",
                  "import org.higherkindedj.spring.client.HkjHttpClient;",
                  "import org.springframework.web.service.annotation.HttpExchange;",
                  "@HttpExchange(\"/users\")",
                  "@HkjHttpClient",
                  "public interface ChildApi extends BaseApi {}"),
              USER_DTO,
              USER_ERROR);

      assertThat(compilation).succeeded();
      assertThat(compilation)
          .generatedSourceFile("com.example.ChildApiHttpExchange")
          .contentsAsUtf8String()
          .containsMatch("ResponseEntity<UserDto> getUser");
    }

    @Test
    @DisplayName("a method redeclared with @Override generates a compiling native interface")
    void redeclaredWithOverride() {
      Compilation compilation =
          compile(
              JavaFileObjects.forSourceLines(
                  "com.example.BaseApi",
                  "package com.example;",
                  "import org.higherkindedj.hkt.effect.EitherPath;",
                  "import org.springframework.web.bind.annotation.PathVariable;",
                  "import org.springframework.web.service.annotation.GetExchange;",
                  "public interface BaseApi {",
                  "  @GetExchange(\"/{id}\")",
                  "  EitherPath<UserError, UserDto> getUser(@PathVariable String id);",
                  "}"),
              JavaFileObjects.forSourceLines(
                  "com.example.ChildApi",
                  "package com.example;",
                  "import java.lang.Override;",
                  "import org.higherkindedj.hkt.effect.EitherPath;",
                  "import org.higherkindedj.spring.client.HkjHttpClient;",
                  "import org.springframework.web.bind.annotation.PathVariable;",
                  "import org.springframework.web.service.annotation.GetExchange;",
                  "import org.springframework.web.service.annotation.HttpExchange;",
                  "@HttpExchange(\"/users\")",
                  "@HkjHttpClient",
                  "public interface ChildApi extends BaseApi {",
                  "  @Override @GetExchange(\"/{id}\")",
                  "  EitherPath<UserError, UserDto> getUser(@PathVariable String id);",
                  "}"),
              USER_DTO,
              USER_ERROR);

      assertThat(compilation).succeeded();
      // @Override must not be copied onto the (super-interface-less) native interface.
      assertThat(compilation)
          .generatedSourceFile("com.example.ChildApiHttpExchange")
          .contentsAsUtf8String()
          .doesNotContain("@Override");
    }

    @Test
    @DisplayName("a diamond of two interfaces declaring the same method compiles (no duplicate)")
    void diamondInheritance() {
      JavaFileObject method =
          JavaFileObjects.forSourceLines(
              "com.example.AApi",
              "package com.example;",
              "import org.higherkindedj.hkt.effect.EitherPath;",
              "import org.springframework.web.bind.annotation.PathVariable;",
              "import org.springframework.web.service.annotation.GetExchange;",
              "public interface AApi {",
              "  @GetExchange(\"/{id}\")",
              "  EitherPath<UserError, UserDto> getUser(@PathVariable String id);",
              "}");
      JavaFileObject bApi =
          JavaFileObjects.forSourceLines(
              "com.example.BApi",
              "package com.example;",
              "import org.higherkindedj.hkt.effect.EitherPath;",
              "import org.springframework.web.bind.annotation.PathVariable;",
              "import org.springframework.web.service.annotation.GetExchange;",
              "public interface BApi {",
              "  @GetExchange(\"/{id}\")",
              "  EitherPath<UserError, UserDto> getUser(@PathVariable String id);",
              "}");

      Compilation compilation =
          compile(
              method,
              bApi,
              JavaFileObjects.forSourceLines(
                  "com.example.DiamondApi",
                  "package com.example;",
                  "import org.higherkindedj.spring.client.HkjHttpClient;",
                  "import org.springframework.web.service.annotation.HttpExchange;",
                  "@HttpExchange(\"/users\")",
                  "@HkjHttpClient",
                  "public interface DiamondApi extends AApi, BApi {}"),
              USER_DTO,
              USER_ERROR);

      assertThat(compilation).succeeded();
    }

    @Test
    @DisplayName("a method two interfaces map differently is refused, as it is implemented once")
    void diamondMappedDifferentlyIsRefused() {
      JavaFileObject diamond =
          JavaFileObjects.forSourceLines(
              "com.example.DiamondApi",
              "package com.example;",
              "import org.higherkindedj.spring.client.HkjHttpClient;",
              "import org.springframework.web.service.annotation.HttpExchange;",
              "@HttpExchange(\"/users\")",
              "@HkjHttpClient",
              "public interface DiamondApi extends AApi, BApi {}");
      Compilation compilation =
          compile(
              JavaFileObjects.forSourceLines(
                  "com.example.AApi",
                  "package com.example;",
                  "import org.higherkindedj.hkt.effect.EitherPath;",
                  "import org.springframework.web.bind.annotation.PathVariable;",
                  "import org.springframework.web.service.annotation.GetExchange;",
                  "public interface AApi {",
                  "  @GetExchange(\"/a/{id}\")",
                  "  EitherPath<UserError, UserDto> getUser(@PathVariable String id);",
                  "}"),
              JavaFileObjects.forSourceLines(
                  "com.example.BApi",
                  "package com.example;",
                  "import org.higherkindedj.hkt.effect.EitherPath;",
                  "import org.springframework.web.bind.annotation.PathVariable;",
                  "import org.springframework.web.service.annotation.GetExchange;",
                  "public interface BApi {",
                  "  @GetExchange(\"/b/{id}\")",
                  "  EitherPath<UserError, UserDto> getUser(@PathVariable String id);",
                  "}"),
              diamond,
              USER_DTO,
              USER_ERROR);

      // Generated once, the client would send every call to one of the two paths.
      assertThat(compilation)
          .hadErrorContaining("@HkjHttpClient implements 'getUser' once for two methods DiamondApi")
          .inFile(diamond);
      assertThat(compilation)
          .hadErrorContaining(
              "which the generated client would write differently: the method's @GetExchange"
                  + " differs. Redeclare 'getUser' on DiamondApi as the client should have it.");
      Assertions.assertThat(compilation.errors())
          .singleElement()
          .satisfies(
              error ->
                  Assertions.assertThat(error.getMessage(null))
                      .contains("AApi.getUser(java.lang.String)")
                      .contains("BApi.getUser(java.lang.String)"));
    }

    @Test
    @DisplayName("a method two interfaces spell differently but map alike is generated once")
    void diamondSpeltDifferentlyButAlikeCompiles() {
      // An attribute's order, a default written out, a parameter's name, the value-or-name alias
      // and a name the processor injects all leave the generated client as it was.
      Compilation compilation =
          compile(
              JavaFileObjects.forSourceLines(
                  "com.example.AApi",
                  "package com.example;",
                  "import org.higherkindedj.hkt.effect.EitherPath;",
                  "import org.higherkindedj.spring.client.OnStatus;",
                  "import org.springframework.web.bind.annotation.PathVariable;",
                  "import org.springframework.web.service.annotation.GetExchange;",
                  "public interface AApi {",
                  "  @GetExchange(value = \"/{id}\", accept = \"application/json\")",
                  "  @OnStatus(value = 404, error = UserError.class)",
                  "  @OnStatus(value = 410, error = UserError.class)",
                  "  <X> EitherPath<UserError, X> getUser(@PathVariable String id, X hint);",
                  "}"),
              JavaFileObjects.forSourceLines(
                  "com.example.BApi",
                  "package com.example;",
                  "import org.higherkindedj.hkt.effect.EitherPath;",
                  "import org.higherkindedj.spring.client.OnStatus;",
                  "import org.springframework.web.bind.annotation.PathVariable;",
                  "import org.springframework.web.service.annotation.GetExchange;",
                  "public interface BApi {",
                  "  @GetExchange(accept = \"application/json\", value = \"/{id}\")",
                  "  @OnStatus(value = 410, error = UserError.class)",
                  "  @OnStatus(value = 404, error = UserError.class)",
                  "  <Y> EitherPath<UserError, Y> getUser(",
                  "      @PathVariable(name = \"id\", required = true) String userId, Y hint);",
                  "}"),
              JavaFileObjects.forSourceLines(
                  "com.example.DiamondApi",
                  "package com.example;",
                  "import org.higherkindedj.spring.client.HkjHttpClient;",
                  "import org.springframework.web.service.annotation.HttpExchange;",
                  "@HttpExchange(\"/users\")",
                  "@HkjHttpClient",
                  "public interface DiamondApi extends AApi, BApi {}"),
              USER_DTO,
              USER_ERROR);

      assertThat(compilation).succeeded();
    }

    @Test
    @DisplayName("a method two interfaces type differently is refused, naming the part")
    void diamondTypedDifferentlyIsRefused() {
      // The facade would promise one of the two contracts, chosen by the order javac lists them.
      JavaFileObject diamond =
          JavaFileObjects.forSourceLines(
              "com.example.DiamondApi",
              "package com.example;",
              "import org.higherkindedj.spring.client.HkjHttpClient;",
              "import org.springframework.web.service.annotation.HttpExchange;",
              "@HttpExchange(\"/users\")",
              "@HkjHttpClient",
              "public interface DiamondApi extends AApi, BApi {}");
      Compilation compilation =
          compile(
              JavaFileObjects.forSourceLines(
                  "com.example.AApi",
                  "package com.example;",
                  "import org.higherkindedj.hkt.effect.EitherPath;",
                  "import org.springframework.web.bind.annotation.RequestParam;",
                  "import org.springframework.web.service.annotation.GetExchange;",
                  "public interface AApi {",
                  "  @GetExchange(\"/\")",
                  "  EitherPath<UserError, UserDto> find(@RequestParam String query);",
                  "}"),
              JavaFileObjects.forSourceLines(
                  "com.example.BApi",
                  "package com.example;",
                  "import org.higherkindedj.hkt.effect.EitherPath;",
                  "import org.jspecify.annotations.Nullable;",
                  "import org.springframework.web.bind.annotation.RequestParam;",
                  "import org.springframework.web.service.annotation.GetExchange;",
                  "public interface BApi {",
                  "  @GetExchange(\"/\")",
                  "  EitherPath<UserError, UserDto> find(@RequestParam @Nullable String query);",
                  "}"),
              diamond,
              USER_DTO,
              USER_ERROR);

      assertThat(compilation)
          .hadErrorContaining(
              "which the generated client would write differently: parameter 1's type differs.")
          .inFile(diamond);
      assertThat(compilation).hadErrorCount(1);
    }

    private static final JavaFileObject DIAMOND =
        JavaFileObjects.forSourceLines(
            "com.example.DiamondApi",
            "package com.example;",
            "import org.higherkindedj.spring.client.HkjHttpClient;",
            "import org.springframework.web.service.annotation.HttpExchange;",
            "@HttpExchange(\"/users\")",
            "@HkjHttpClient",
            "public interface DiamondApi extends AApi, BApi {}");

    /**
     * An interface of one method, {@code AApi} or {@code BApi}, for {@code DiamondApi} to extend.
     */
    private static JavaFileObject side(String name, String method) {
      return JavaFileObjects.forSourceLines(
          "com.example." + name,
          "package com.example;",
          "import org.higherkindedj.hkt.effect.MaybePath;",
          "import org.higherkindedj.spring.client.OnStatus;",
          "import org.springframework.web.bind.annotation.PathVariable;",
          "import org.springframework.web.service.annotation.GetExchange;",
          "public interface " + name + " {",
          "  " + method,
          "}");
    }

    private static Compilation compileDiamond(String a, String b, JavaFileObject... more) {
      JavaFileObject[] sources = new JavaFileObject[more.length + 5];
      sources[0] = side("AApi", a);
      sources[1] = side("BApi", b);
      sources[2] = DIAMOND;
      sources[3] = USER_DTO;
      sources[4] = USER_ERROR;
      System.arraycopy(more, 0, sources, 5, more.length);
      return compile(sources);
    }

    @Test
    @DisplayName("a parameter's name counts where it names the binding")
    void diamondImplicitBindingNamesDiffer() {
      // An unnamed @PathVariable binds the parameter's name, so the two bind id and key.
      Compilation compilation =
          compileDiamond(
              "@GetExchange(\"/{id}\") MaybePath<UserDto> getUser(@PathVariable String id);",
              "@GetExchange(\"/{id}\") MaybePath<UserDto> getUser(@PathVariable String key);");

      assertThat(compilation)
          .hadErrorContaining(
              "which the generated client would write differently: parameter 1's @PathVariable"
                  + " differs.")
          .inFile(DIAMOND);
      assertThat(compilation).hadErrorCount(1);
    }

    @Test
    @DisplayName("two annotations sharing a simple name are each compared, by qualified name")
    void diamondAnnotationsSharingASimpleNameAreCompared() {
      // Keyed by simple name, the second @GetExchange took the first's place, and the paths
      // compared equal.
      JavaFileObject marker =
          JavaFileObjects.forSourceLines(
              "com.example.demo.GetExchange",
              "package com.example.demo;",
              "public @interface GetExchange {}");
      Compilation compilation =
          compileDiamond(
              "@GetExchange(\"/a/{id}\") @com.example.demo.GetExchange"
                  + " MaybePath<UserDto> getUser(@PathVariable String id);",
              "@GetExchange(\"/b/{id}\") @com.example.demo.GetExchange"
                  + " MaybePath<UserDto> getUser(@PathVariable String id);",
              marker);

      assertThat(compilation)
          .hadErrorContaining(
              "which the generated client would write differently: the method's"
                  + " @org.springframework.web.service.annotation.GetExchange differs.")
          .inFile(DIAMOND);
      assertThat(compilation).hadErrorCount(1);
    }

    @Test
    @DisplayName("a MaybePath's @OnStatus does not count, and each declaration's is warned of")
    void diamondMaybePathOverridesDoNotCount() {
      // A MaybePath builds no decoder, so the client is the same whichever declaration it follows.
      // javac lists BApi's first, so AApi's is not the declaration the client follows.
      Compilation compilation =
          compileDiamond(
              "@GetExchange(\"/{id}\") @OnStatus(value = 404, error = UserError.class)"
                  + " MaybePath<UserDto> getUser(@PathVariable String id);",
              "@GetExchange(\"/{id}\") MaybePath<UserDto> getUser(@PathVariable String id);");

      assertThat(compilation).succeeded();
      assertThat(compilation)
          .hadWarningContaining(
              "'getUser', inherited from 'AApi': @OnStatus has no effect on a MaybePath method");
    }

    /** A type-use annotation whose members are named as the diamond's type variables are. */
    private static final JavaFileObject TAG =
        JavaFileObjects.forSourceLines(
            "com.example.Tag",
            "package com.example;",
            "import java.lang.annotation.ElementType;",
            "import java.lang.annotation.Target;",
            "@Target(ElementType.TYPE_USE)",
            "public @interface Tag {",
            "  String value() default \"\";",
            "  String X() default \"\";",
            "  String Y() default \"\";",
            "}");

    @ParameterizedTest(name = "{0}")
    @CsvSource(
        delimiter = '|',
        value = {
          "named as a package, a variable leaves a class's name as it is | <java> | MaybePath<String>",
          "named as a class, a variable leaves that class's name as it is | <String>"
              + " | MaybePath<java.lang.@Tag String>"
        })
    @DisplayName("a type variable is renumbered where it stands, never inside a class's name")
    void diamondClassNamesAreNotRenumbered(String description, String variable, String type) {
      // javapoet writes java.lang.String, so a variable named java or String matches part of the
      // written type. The parameter is a long, as String would name the variable.
      Compilation compilation =
          compileDiamond(
              "@GetExchange(\"/{id}\") "
                  + variable
                  + " "
                  + type
                  + " getUser(@PathVariable long id);",
              "@GetExchange(\"/{id}\") <Y> " + type + " getUser(@PathVariable long id);",
              TAG);

      assertThat(compilation).succeeded();
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource(
        delimiter = '|',
        value = {
          "renamed through a wildcard and an array is alike | ? super X | ? super Y | ",
          "a wildcard's kind still counts | ? super X | ? extends Y | the method's return type"
              + " differs."
        })
    @DisplayName("a type variable is renumbered inside a wildcard and an array")
    void diamondVariablesAreRenumberedThroughWildcardsAndArrays(
        String description, String aWildcard, String bWildcard, String differs) {
      Compilation compilation =
          compileDiamond(
              "@GetExchange(\"/{id}\") <X> MaybePath<java.util.List<"
                  + aWildcard
                  + ">[]> getUser(@PathVariable long id);",
              "@GetExchange(\"/{id}\") <Y> MaybePath<java.util.List<"
                  + bWildcard
                  + ">[]> getUser(@PathVariable long id);");

      if (differs == null) {
        assertThat(compilation).succeeded();
      } else {
        assertThat(compilation)
            .hadErrorContaining("which the generated client would write differently: " + differs)
            .inFile(DIAMOND);
      }
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource(
        delimiter = '|',
        value = {
          "the same value under renamed variables is alike | \"X\" | \"X\" | ",
          "different values are told apart | \"X\" | \"Y\" | the method's return type differs.",
          "the same member under renamed variables is alike | X = \"same\" | X = \"same\" | ",
          "different members are told apart | X = \"same\" | Y = \"same\" | the method's return"
              + " type differs."
        })
    @DisplayName("a type-use annotation is compared as written, its values and member names kept")
    void diamondAnnotationsAreComparedAsWritten(
        String description, String aArguments, String bArguments, String differs) {
      // The values and member names equal the method's own type variables' names, which are
      // renumbered elsewhere in the type.
      Compilation compilation =
          compileDiamond(
              "@GetExchange(\"/{id}\") <X> MaybePath<@Tag("
                  + aArguments
                  + ") String> getUser(@PathVariable String id);",
              "@GetExchange(\"/{id}\") <Y> MaybePath<@Tag("
                  + bArguments
                  + ") String> getUser(@PathVariable String id);",
              TAG);

      if (differs == null) {
        assertThat(compilation).succeeded();
      } else {
        assertThat(compilation)
            .hadErrorContaining("which the generated client would write differently: " + differs)
            .inFile(DIAMOND);
      }
    }
  }

  @Nested
  @DisplayName("gives the native interface the type-level @HttpExchange Spring would read")
  class TypeLevelExchange {

    /** Composed from {@code @HttpExchange}, as Spring's merged-annotation search reads it. */
    private static final JavaFileObject USERS_EXCHANGE =
        JavaFileObjects.forSourceLines(
            "com.example.UsersExchange",
            "package com.example;",
            "import java.lang.annotation.ElementType;",
            "import java.lang.annotation.Retention;",
            "import java.lang.annotation.RetentionPolicy;",
            "import java.lang.annotation.Target;",
            "import org.springframework.web.service.annotation.HttpExchange;",
            "@Retention(RetentionPolicy.RUNTIME)",
            "@Target(ElementType.TYPE)",
            "@HttpExchange(url = \"/composed\", accept = \"application/json\")",
            "public @interface UsersExchange {}");

    /** Composed from {@code @UsersExchange}, so {@code @HttpExchange} two levels down. */
    private static final JavaFileObject TEAM_EXCHANGE =
        JavaFileObjects.forSourceLines(
            "com.example.TeamExchange",
            "package com.example;",
            "import java.lang.annotation.ElementType;",
            "import java.lang.annotation.Retention;",
            "import java.lang.annotation.RetentionPolicy;",
            "import java.lang.annotation.Target;",
            "@Retention(RetentionPolicy.RUNTIME)",
            "@Target(ElementType.TYPE)",
            "@UsersExchange",
            "public @interface TeamExchange {}");

    /** Composed from {@code @HttpExchange}, with headers that default to one. */
    private static final JavaFileObject HEADED_EXCHANGE =
        JavaFileObjects.forSourceLines(
            "com.example.HeadedExchange",
            "package com.example;",
            "import java.lang.annotation.ElementType;",
            "import java.lang.annotation.Retention;",
            "import java.lang.annotation.RetentionPolicy;",
            "import java.lang.annotation.Target;",
            "import org.springframework.core.annotation.AliasFor;",
            "import org.springframework.web.service.annotation.HttpExchange;",
            "@Retention(RetentionPolicy.RUNTIME)",
            "@Target(ElementType.TYPE)",
            "@HttpExchange(\"/headed\")",
            "public @interface HeadedExchange {",
            "  @AliasFor(annotation = HttpExchange.class, attribute = \"headers\")",
            "  String[] headers() default \"X-Team=hkj\";",
            "}");

    /**
     * Composed from {@code @HttpExchange}, but with no {@code @Retention}, so Spring never sees it.
     */
    private static final JavaFileObject UNSEEN_EXCHANGE =
        JavaFileObjects.forSourceLines(
            "com.example.UnseenExchange",
            "package com.example;",
            "import java.lang.annotation.ElementType;",
            "import java.lang.annotation.Target;",
            "import org.springframework.web.service.annotation.HttpExchange;",
            "@Target(ElementType.TYPE)",
            "@HttpExchange(\"/unseen\")",
            "public @interface UnseenExchange {}");

    /** Composed from {@code @HttpExchange}, and deprecated. */
    private static final JavaFileObject OLD_EXCHANGE =
        JavaFileObjects.forSourceLines(
            "com.example.OldExchange",
            "package com.example;",
            "import java.lang.annotation.ElementType;",
            "import java.lang.annotation.Retention;",
            "import java.lang.annotation.RetentionPolicy;",
            "import java.lang.annotation.Target;",
            "import org.springframework.web.service.annotation.HttpExchange;",
            "@Deprecated",
            "@Retention(RetentionPolicy.RUNTIME)",
            "@Target(ElementType.TYPE)",
            "@HttpExchange(url = \"/old\", accept = \"application/json\")",
            "public @interface OldExchange {}");

    @Test
    @DisplayName("a client with none of its own takes its base's")
    void fromTheBase() {
      Compilation compilation =
          compile(Hierarchy.FROM_THE_BASE.sources().toArray(JavaFileObject[]::new));

      // Spring proxies ChildApiHttpExchange, which extends nothing, so without the base's
      // annotation every call would go to /me and send no Accept header.
      assertThat(compilation).succeeded();
      assertThat(compilation)
          .generatedSourceFile("com.example.ChildApiHttpExchange")
          .contentsAsUtf8String()
          .containsMatch(
              "@HttpExchange\\(\\s*url = \"/api/users\",\\s*accept = \"application/json\",");
    }

    /**
     * Interface hierarchies, each with the URI template Spring sends for it, or {@link
     * Sent#REFUSED}, and one declaration per interface. The last is the client, and {@code BaseApi}
     * declares the method.
     */
    enum Hierarchy {
      FROM_THE_BASE(
          "a base's, with every attribute",
          "/api/users/me",
          "@HttpExchange(url = \"/api/users\", accept = \"application/json\","
              + " contentType = \"application/json\", headers = \"X-Team=hkj\", version = \"2\")"
              + " interface BaseApi",
          "interface ChildApi extends BaseApi"),
      OWN_OVER_THE_BASE(
          "the client's own, not joined to its base's",
          "/users/me",
          "@HttpExchange(\"/api\") interface BaseApi",
          "@HttpExchange(\"/users\") interface ChildApi extends BaseApi"),
      NEARER_BASE(
          "the nearer of two bases in a line",
          "/near/me",
          "@HttpExchange(\"/far\") interface BaseApi",
          "@HttpExchange(\"/near\") interface MiddleApi extends BaseApi",
          "interface ChildApi extends MiddleApi"),
      DEPTH_FIRST(
          "the first base's own base before the second base",
          "/deep/me",
          "@HttpExchange(\"/deep\") interface BaseApi",
          "interface MiddleApi extends BaseApi",
          "@HttpExchange(\"/other\") interface OtherApi",
          "interface ChildApi extends MiddleApi, OtherApi"),
      DIAMOND(
          "past a base reached twice",
          "/right/me",
          "interface BaseApi",
          "interface LeftApi extends BaseApi",
          "@HttpExchange(\"/right\") interface RightApi extends BaseApi",
          "interface ChildApi extends LeftApi, RightApi"),
      COMPOSED_ON_THE_BASE(
          "one composed from it on a base",
          "/composed/me",
          "@UsersExchange interface BaseApi",
          "interface ChildApi extends BaseApi"),
      COMPOSED_TWO_DEEP(
          "one composed from it two levels down",
          "/composed/me",
          "@TeamExchange interface BaseApi",
          "interface ChildApi extends BaseApi"),
      COMPOSED_ON_THE_CLIENT(
          "the client's own composed one, not its base's",
          "/composed/me",
          "@HttpExchange(\"/api\") interface BaseApi",
          "@UsersExchange interface ChildApi extends BaseApi"),
      UNSEEN_ON_THE_CLIENT(
          "its base's, past one on the client not retained at run time",
          "/api/me",
          "@HttpExchange(\"/api\") interface BaseApi",
          "@UnseenExchange interface ChildApi extends BaseApi"),
      UNSEEN_ON_A_BASE(
          "a further base's, past one on a nearer base not retained at run time",
          "/api/me",
          "@HttpExchange(\"/api\") interface BaseApi",
          "@UnseenExchange interface MiddleApi extends BaseApi",
          "interface ChildApi extends MiddleApi"),
      EMPTY_ARRAY_ON_THE_BASE(
          "one composed from it with an array written empty, not its default",
          "/headed/me",
          "@HeadedExchange(headers = {}) interface BaseApi",
          "interface ChildApi extends BaseApi"),
      DEPRECATED_ON_THE_BASE(
          "one composed from it that is deprecated, copied with its warning suppressed",
          "/old/me",
          "@OldExchange interface BaseApi",
          "interface ChildApi extends BaseApi"),
      TWO_EQUAL_ON_ONE_BASE(
          "two that are equal on one base, which Spring takes as one",
          "/composed/me",
          "@HttpExchange(url = \"/composed\", accept = \"application/json\") @UsersExchange"
              + " interface BaseApi",
          "interface ChildApi extends BaseApi"),
      TWO_ON_ONE_BASE(
          "two that differ on one base, which Spring refuses",
          Sent.REFUSED,
          "@HttpExchange(\"/api\") @UsersExchange interface BaseApi",
          "interface ChildApi extends BaseApi"),
      NONE("none anywhere", "/me", "interface BaseApi", "interface ChildApi extends BaseApi");

      private final String description;
      private final String uriTemplate;
      private final List<String> declarations;

      Hierarchy(String description, String uriTemplate, String... declarations) {
        this.description = description;
        this.uriTemplate = uriTemplate;
        this.declarations = List.of(declarations);
      }

      /** The hierarchy's sources, with the types its method and annotations name. */
      List<JavaFileObject> sources() {
        return Stream.concat(
                Stream.of(
                    USER_DTO,
                    USER_ERROR,
                    USERS_EXCHANGE,
                    TEAM_EXCHANGE,
                    HEADED_EXCHANGE,
                    UNSEEN_EXCHANGE,
                    OLD_EXCHANGE),
                declarations.stream().map(this::source))
            .toList();
      }

      private JavaFileObject source(String declaration) {
        String name = declaration.replaceFirst(".*interface (\\w+).*", "$1");
        boolean client = declaration.equals(declarations.getLast());
        return JavaFileObjects.forSourceLines(
            "com.example." + name,
            "package com.example;",
            "import org.higherkindedj.hkt.effect.EitherPath;",
            "import org.higherkindedj.spring.client.HkjHttpClient;",
            "import org.springframework.web.service.annotation.GetExchange;",
            "import org.springframework.web.service.annotation.HttpExchange;",
            (client ? "@HkjHttpClient " : "") + "public " + declaration + " {",
            name.equals("BaseApi")
                ? "@GetExchange(\"/me\") EitherPath<UserError, UserDto> me();"
                : "",
            "}");
      }

      @Override
      public String toString() {
        return description;
      }
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(Hierarchy.class)
    @DisplayName("the generated client sends what Spring sends for the client as a plain interface")
    void asSpringReadsIt(Hierarchy hierarchy) throws ReflectiveOperationException {
      Compilation compilation = compile(hierarchy.sources().toArray(JavaFileObject[]::new));
      assertThat(compilation).succeeded();
      ClassLoader classes = classesOf(compilation);

      // Spring itself is the reference: proxied as a plain HTTP interface, ChildApi has its
      // type-level annotation read through its whole hierarchy. The generated interface extends
      // nothing, so it must carry what that search finds. The URI template pins what Spring found,
      // so the two cannot agree by failing alike.
      Sent plain = requestSentBy(classes.loadClass("com.example.ChildApi"));
      Assertions.assertThat(plain.uriTemplate()).isEqualTo(hierarchy.uriTemplate);
      Assertions.assertThat(requestSentBy(classes.loadClass("com.example.ChildApiHttpExchange")))
          .isEqualTo(plain);
    }

    /**
     * What Spring sends when {@code me()} is called on a proxy of an HTTP interface: the URI
     * template, and the method, the headers and the version. Or that Spring refused the interface,
     * and with what.
     */
    private record Sent(String uriTemplate, String rest) {
      static final String REFUSED = "refused";
    }

    private static Sent requestSentBy(Class<?> service) throws ReflectiveOperationException {
      Recorder recorder = new Recorder();
      Object proxy;
      try {
        proxy = HttpServiceProxyFactory.builderFor(recorder).build().createClient(service);
      } catch (IllegalStateException refused) {
        // Not the message, which names the interface: the two differ there by design.
        return new Sent(Sent.REFUSED, refused.getClass().getName());
      }
      service.getMethod("me").invoke(proxy);
      HttpRequestValues sent = recorder.sent.getFirst();
      return new Sent(
          String.valueOf(sent.getUriTemplate()),
          sent.getHttpMethod() + " " + sent.getHeaders() + " version " + sent.getApiVersion());
    }

    /** Records each request Spring would send, and answers it with an empty response. */
    private static final class Recorder implements HttpExchangeAdapter {

      private final List<HttpRequestValues> sent = new ArrayList<>();

      @Override
      public boolean supportsRequestAttributes() {
        return false;
      }

      @Override
      public void exchange(HttpRequestValues values) {
        sent.add(values);
      }

      @Override
      public HttpHeaders exchangeForHeaders(HttpRequestValues values) {
        sent.add(values);
        return new HttpHeaders();
      }

      @Override
      public <T> @Nullable T exchangeForBody(
          HttpRequestValues values, ParameterizedTypeReference<T> type) {
        sent.add(values);
        return null;
      }

      @Override
      public ResponseEntity<Void> exchangeForBodilessEntity(HttpRequestValues values) {
        sent.add(values);
        return ResponseEntity.ok().build();
      }

      @Override
      public <T> ResponseEntity<T> exchangeForEntity(
          HttpRequestValues values, ParameterizedTypeReference<T> type) {
        sent.add(values);
        return ResponseEntity.ok().build();
      }
    }

    /** Loads the classes a compilation wrote, so Spring can read them as it would at run time. */
    private static ClassLoader classesOf(Compilation compilation) {
      return new ClassLoader(HkjHttpClientProcessorTest.class.getClassLoader()) {
        @Override
        protected Class<?> findClass(String name) throws ClassNotFoundException {
          JavaFileObject file =
              compilation
                  .generatedFile(StandardLocation.CLASS_OUTPUT, name.replace('.', '/') + ".class")
                  .orElseThrow(() -> new ClassNotFoundException(name));
          try (InputStream in = file.openInputStream()) {
            byte[] bytes = in.readAllBytes();
            return defineClass(name, bytes, 0, bytes.length);
          } catch (IOException e) {
            throw new ClassNotFoundException(name, e);
          }
        }
      };
    }
  }

  @Nested
  @DisplayName(
      "copies the annotations a client carries and inherits where its package can write them")
  class CopiedAnnotations {

    /** A run-time annotation type in the given package, declared as given. */
    private static JavaFileObject annotationType(String qualifiedName, String declaration) {
      return JavaFileObjects.forSourceString(
          qualifiedName,
          """
          package %s;

          import java.lang.annotation.ElementType;
          import java.lang.annotation.Retention;
          import java.lang.annotation.RetentionPolicy;
          import java.lang.annotation.Target;
          import org.springframework.web.service.annotation.HttpExchange;

          @Retention(RetentionPolicy.RUNTIME)
          %s
          """
              .formatted(qualifiedName.substring(0, qualifiedName.lastIndexOf('.')), declaration));
    }

    /** {@code UsersApi} in the given package, a base the client inherits {@code getUser} from. */
    private static JavaFileObject usersApi(String packageName, String declaration) {
      return JavaFileObjects.forSourceString(
          packageName + ".UsersApi",
          """
          package %s;

          import com.example.UserDto;
          import com.example.UserError;
          import org.higherkindedj.hkt.effect.EitherPath;
          import org.springframework.web.bind.annotation.PathVariable;
          import org.springframework.web.service.annotation.GetExchange;
          import org.springframework.web.service.annotation.HttpExchange;

          %s
          """
              .formatted(packageName, declaration));
    }

    /** A client of the given package's {@code UsersApi}, with no type-level exchange of its own. */
    private static JavaFileObject childOf(String packageName) {
      return JavaFileObjects.forSourceString(
          "com.example.ChildApi",
          """
          package com.example;

          import org.higherkindedj.spring.client.HkjHttpClient;

          @HkjHttpClient
          public interface ChildApi extends %s.UsersApi {}
          """
              .formatted(packageName));
    }

    /** Annotations each package below declares that only that package can name. */
    private static List<JavaFileObject> localTo(String packageName) {
      return List.of(
          annotationType(
              packageName + ".LocalExchange",
              "@HttpExchange(\"/local\") @Target(ElementType.TYPE) @interface LocalExchange {}"),
          annotationType(
              packageName + ".Local",
              "@Target({ElementType.METHOD, ElementType.PARAMETER}) @interface Local {}"));
    }

    /**
     * Each place a client copies a base's annotations, with one there that only the base's package
     * can name, and the error the processor gives for it when that package is another.
     */
    enum Place {
      TYPE_LEVEL(
          "the type-level @HttpExchange",
          """
          @LocalExchange
          public interface UsersApi {
            @GetExchange("/{id}")
            EitherPath<UserError, UserDto> getUser(@PathVariable String id);
          }
          """,
          "@HkjHttpClient cannot copy @com.upstream.LocalExchange, the type-level @HttpExchange"
              + " ChildApi inherits from UsersApi, onto ChildApiHttpExchange, the interface Spring"
              + " proxies: it is not public, so ChildApiHttpExchange cannot name it; declare @HttpExchange"
              + " on ChildApi as the client should have it."),
      METHOD(
          "a method",
          """
          @HttpExchange("/users")
          public interface UsersApi {
            @GetExchange("/{id}")
            @Local
            EitherPath<UserError, UserDto> getUser(@PathVariable String id);
          }
          """,
          "'getUser', inherited from 'UsersApi': @HkjHttpClient cannot copy @com.upstream.Local"
              + " onto ChildApiHttpExchange, the interface Spring proxies: it is not public, so"
              + " ChildApiHttpExchange cannot name it; redeclare 'getUser' on ChildApi as the client should"
              + " have it."),
      PARAMETER(
          "a parameter",
          """
          @HttpExchange("/users")
          public interface UsersApi {
            @GetExchange("/{id}")
            EitherPath<UserError, UserDto> getUser(@PathVariable @Local String id);
          }
          """,
          "'getUser', inherited from 'UsersApi': @HkjHttpClient cannot copy @com.upstream.Local"
              + " on parameter 'id' onto ChildApiHttpExchange, the interface Spring proxies: it is"
              + " not public, so ChildApiHttpExchange cannot name it; redeclare 'getUser' on ChildApi as the"
              + " client should have it.");

      private final String description;
      private final String base;
      private final String message;

      Place(String description, String base, String message) {
        this.description = description;
        this.base = base;
        this.message = message;
      }

      @Override
      public String toString() {
        return description;
      }
    }

    @ParameterizedTest(name = "on {0}")
    @EnumSource(Place.class)
    @DisplayName("an annotation package-private to a base's other package is refused")
    void notPublicInAnotherPackageIsRefused(Place place) {
      // Compiled alongside, the base's package names the annotation as it may, and only the
      // processor can say that the client's cannot.
      JavaFileObject child = childOf("com.upstream");
      Compilation compilation =
          compile(
              Stream.concat(
                      localTo("com.upstream").stream(),
                      Stream.of(usersApi("com.upstream", place.base), child, USER_DTO, USER_ERROR))
                  .toArray(JavaFileObject[]::new));

      assertThat(compilation).failed();
      assertThat(compilation).hadErrorContaining(place.message).inFile(child);
      assertThat(compilation).hadErrorCount(1);
    }

    @Test
    @DisplayName("an annotation package-private to the client's own package is copied")
    void notPublicInTheClientsPackageIsCopied() {
      Compilation compilation =
          compile(
              Stream.concat(
                      localTo("com.example").stream(),
                      Stream.of(
                          usersApi(
                              "com.example",
                              """
                              @LocalExchange
                              public interface UsersApi {
                                @GetExchange("/{id}")
                                @Local
                                EitherPath<UserError, UserDto> getUser(@PathVariable @Local String id);
                              }
                              """),
                          childOf("com.example"),
                          USER_DTO,
                          USER_ERROR))
                  .toArray(JavaFileObject[]::new));

      assertThat(compilation).succeeded();
      assertThat(compilation)
          .generatedSourceFile("com.example.ChildApiHttpExchange")
          .contentsAsUtf8String()
          .containsMatch("@LocalExchange\\s+public interface ChildApiHttpExchange");
      assertThat(compilation)
          .generatedSourceFile("com.example.ChildApiHttpExchange")
          .contentsAsUtf8String()
          .containsMatch("@GetExchange\\(\"/\\{id}\"\\)\\s+@Local\\s+ResponseEntity");
      assertThat(compilation)
          .generatedSourceFile("com.example.ChildApiHttpExchange")
          .contentsAsUtf8String()
          .contains("getUser(@PathVariable(\"id\") @Local String id)");
    }

    @Test
    @DisplayName("an annotation a base's source cannot resolve is left to javac, with no client")
    void anUnresolvedAnnotationInSourceIsLeftToJavac() {
      Compilation compilation =
          compile(
              annotationType(
                  "com.upstream.Handled", "public @interface Handled { Class<?> value(); }"),
              usersApi(
                  "com.upstream",
                  """
                  @NoSuchExchange
                  public interface UsersApi {
                    @GetExchange("/{id}")
                    @NoSuchAnnotation
                    EitherPath<UserError, UserDto> getUser(
                        @PathVariable @Handled(NoSuchType.class) String id);
                  }
                  """),
              childOf("com.upstream"),
              USER_DTO,
              USER_ERROR);

      // The base's source wrote the names, so javac reports them there; the advice to add a
      // dependency is for a type a class file names, and would misdirect a typo. The client waits
      // for a round that never brings them, so nothing is written that names them again, and the
      // last round says why the client has none of its generated types.
      assertThat(compilation).failed();
      assertThat(compilation).hadErrorContaining("cannot find symbol");
      assertThat(compilation)
          .hadErrorContaining(
              "@HkjHttpClient generated nothing for ChildApi, as no round of this compilation"
                  + " resolved what it names:");
      assertThat(compilation).hadErrorContaining("a value of @com.upstream.Handled's value()");
      Assertions.assertThat(compilation.errors())
          .noneMatch(error -> error.getMessage(null).contains("@HkjHttpClient cannot"))
          .noneMatch(CopiedAnnotations::isInGeneratedSource);
    }

    private static boolean isInGeneratedSource(Diagnostic<? extends JavaFileObject> diagnostic) {
      return diagnostic.getSource() != null
          && diagnostic.getSource().getName().contains("SOURCE_OUTPUT");
    }

    @Test
    @DisplayName("an annotation the client cannot reach on its own method is left to javac")
    void theClientsOwnAnnotationIsLeftToJavac() {
      JavaFileObject client =
          JavaFileObjects.forSourceString(
              "com.example.UserApi",
              """
              package com.example;

              import org.higherkindedj.hkt.effect.EitherPath;
              import org.higherkindedj.spring.client.HkjHttpClient;
              import org.springframework.web.bind.annotation.PathVariable;
              import org.springframework.web.service.annotation.GetExchange;
              import org.springframework.web.service.annotation.HttpExchange;

              @HttpExchange("/users")
              @HkjHttpClient
              public interface UserApi {
                @GetExchange("/{id}")
                @com.upstream.Local
                EitherPath<UserError, UserDto> getUser(@PathVariable String id);
              }
              """);
      Compilation compilation =
          compile(
              Stream.concat(
                      localTo("com.upstream").stream(), Stream.of(client, USER_DTO, USER_ERROR))
                  .toArray(JavaFileObject[]::new));

      // The client wrote it in its own package, so javac reports it there, and hands the
      // processor the annotation unresolved, for which the client waits in vain.
      assertThat(compilation).failed();
      assertThat(compilation).hadErrorContaining("is not public in com.upstream").inFile(client);
      assertThat(compilation)
          .hadErrorContaining(
              "@HkjHttpClient generated nothing for UserApi, as no round of this compilation"
                  + " resolved what it names: com.upstream.Local. Correct each name or make it"
                  + " accessible, or add the dependency or the processor that writes it.")
          .inFile(client);
      Assertions.assertThat(compilation.errors())
          .noneMatch(error -> error.getMessage(null).contains("@HkjHttpClient cannot"))
          .noneMatch(CopiedAnnotations::isInGeneratedSource);
    }

    @Test
    @DisplayName(
        "an annotation protected to a class in another package the client is nested in is refused")
    void anAnnotationProtectedElsewhereIsRefusedNamingPublicAccess() {
      // Holder inherits Support's protected Prot, so the client nested in Holder can name it, and
      // the interfaces generated beside Holder cannot; package access in com.example would not do.
      JavaFileObject support =
          JavaFileObjects.forSourceString(
              "com.upstream.Support",
              """
              package com.upstream;

              import java.lang.annotation.Retention;
              import java.lang.annotation.RetentionPolicy;

              public class Support {
                @Retention(RetentionPolicy.RUNTIME)
                protected @interface Prot {}
              }
              """);
      JavaFileObject holder =
          JavaFileObjects.forSourceString(
              "com.example.Holder",
              """
              package com.example;

              import org.higherkindedj.hkt.effect.EitherPath;
              import org.higherkindedj.spring.client.HkjHttpClient;
              import org.springframework.web.bind.annotation.PathVariable;
              import org.springframework.web.service.annotation.GetExchange;
              import org.springframework.web.service.annotation.HttpExchange;

              public class Holder extends com.upstream.Support {
                @HttpExchange("/users")
                @HkjHttpClient
                public interface ChildApi {
                  @GetExchange("/{id}")
                  @Prot
                  EitherPath<UserError, UserDto> getUser(@PathVariable String id);
                }
              }
              """);
      Compilation compilation = compile(support, holder, USER_DTO, USER_ERROR);

      assertThat(compilation).failed();
      assertThat(compilation)
          .hadErrorContaining(
              "@HkjHttpClient cannot copy @com.upstream.Support.Prot onto ChildApiHttpExchange, the"
                  + " interface Spring proxies: it is not public, so ChildApiHttpExchange cannot name it;"
                  + " make it public.")
          .inFile(holder);
      assertThat(compilation).hadErrorCount(1);
    }

    @Test
    @DisplayName(
        "an annotation Spring never reads is left off where the client's package cannot name it")
    void anAnnotationSpringNeverReadsIsLeftOff() {
      // A SOURCE- or CLASS-retained annotation cannot change the request, so the processor leaves
      // off one the client's package cannot name, in place of refusing the client for it.
      Compilation compilation =
          compile(
              JavaFileObjects.forSourceString(
                  "com.upstream.Unread",
                  """
                  package com.upstream;

                  import java.lang.annotation.Retention;
                  import java.lang.annotation.RetentionPolicy;

                  @Retention(RetentionPolicy.SOURCE)
                  @interface Unread {}
                  """),
              usersApi(
                  "com.upstream",
                  """
                  @HttpExchange("/users")
                  public interface UsersApi {
                    @GetExchange("/{id}")
                    @Unread
                    EitherPath<UserError, UserDto> getUser(@PathVariable @Unread String id);
                  }
                  """),
              childOf("com.upstream"),
              USER_DTO,
              USER_ERROR);

      assertThat(compilation).succeeded();
      assertThat(compilation)
          .generatedSourceFile("com.example.ChildApiHttpExchange")
          .contentsAsUtf8String()
          .doesNotContain("Unread");
    }

    @Test
    @DisplayName("an annotation private to where the client is nested is refused")
    void anAnnotationPrivateToTheClientsEnclosingClassIsRefused() {
      // The client can name Secret, nested privately beside it, but the interfaces generated
      // beside Holder cannot, and javac reports nothing in the client's own source.
      JavaFileObject holder =
          JavaFileObjects.forSourceString(
              "com.example.Holder",
              """
              package com.example;

              import java.lang.annotation.Retention;
              import java.lang.annotation.RetentionPolicy;
              import org.higherkindedj.hkt.effect.EitherPath;
              import org.higherkindedj.spring.client.HkjHttpClient;
              import org.springframework.web.bind.annotation.PathVariable;
              import org.springframework.web.service.annotation.GetExchange;
              import org.springframework.web.service.annotation.HttpExchange;

              public class Holder {
                @Retention(RetentionPolicy.RUNTIME)
                private @interface Secret {}

                @Secret
                @HttpExchange("/users")
                @HkjHttpClient
                public interface ChildApi {
                  @GetExchange("/{id}")
                  @Secret
                  EitherPath<UserError, UserDto> getUser(@PathVariable @Secret String id);
                }
              }
              """);
      Compilation compilation = compile(holder, USER_DTO, USER_ERROR);

      String cannotCopy = "@HkjHttpClient cannot copy @com.example.Holder.Secret";
      String because =
          " onto ChildApiHttpExchange, the interface Spring proxies: it is not public, so"
              + " ChildApiHttpExchange cannot name it; make it package-private or public.";
      assertThat(compilation).failed();
      assertThat(compilation).hadErrorContaining(cannotCopy + because).inFile(holder);
      assertThat(compilation)
          .hadErrorContaining(cannotCopy + " on parameter 'id'" + because)
          .inFile(holder);
      assertThat(compilation).hadErrorCount(3);
    }

    @Test
    @DisplayName(
        "a deprecated annotation is copied with its warning suppressed beside the client's")
    void deprecatedIsCopiedWithItsWarningSuppressed() {
      JavaFileObject client =
          JavaFileObjects.forSourceString(
              "com.example.UserApi",
              """
              package com.example;

              import org.higherkindedj.hkt.effect.EitherPath;
              import org.higherkindedj.spring.client.HkjHttpClient;
              import org.springframework.web.bind.annotation.PathVariable;
              import org.springframework.web.service.annotation.GetExchange;

              @SuppressWarnings("unchecked")
              @OldExchange
              @HkjHttpClient
              public interface UserApi {
                @GetExchange("/{id}")
                @SuppressWarnings("deprecation")
                @Retired
                EitherPath<UserError, UserDto> getUser(
                    @PathVariable @SuppressWarnings({}) @Doomed String id);
              }
              """);
      Compilation compilation =
          javac()
              .withProcessors(new HkjHttpClientProcessor())
              .withOptions("-Xlint:deprecation", "-Xlint:removal")
              .compile(
                  annotationType(
                      "com.example.OldExchange",
                      "@Deprecated @HttpExchange(\"/old\") @Target(ElementType.TYPE)"
                          + " public @interface OldExchange {}"),
                  annotationType(
                      "com.example.Retired",
                      "@Deprecated @Target(ElementType.METHOD) public @interface Retired {}"),
                  annotationType(
                      "com.example.Doomed",
                      "@Deprecated(forRemoval = true) @Target(ElementType.PARAMETER)"
                          + " public @interface Doomed {}"),
                  client,
                  USER_DTO,
                  USER_ERROR);

      // Where the client's own suppressions leave a deprecation reported, it is reported where it
      // is written. A copy takes the categories into the suppression it carries, once each, so no
      // generated file reports one again.
      assertThat(compilation).succeeded();
      assertThat(compilation)
          .hadWarningContaining("OldExchange in com.example has been deprecated")
          .inFile(client);
      Assertions.assertThat(compilation.warnings())
          .noneMatch(CopiedAnnotations::isInGeneratedSource);
      assertThat(compilation)
          .generatedSourceFile("com.example.UserApiHttpExchange")
          .contentsAsUtf8String()
          .containsMatch(
              "@SuppressWarnings\\(\\{\\s*\"unchecked\",\\s*\"deprecation\"\\s*}\\)\\s+@OldExchange\\s+public");
      assertThat(compilation)
          .generatedSourceFile("com.example.UserApiHttpExchange")
          .contentsAsUtf8String()
          .containsMatch("@Retired\\s+@SuppressWarnings\\(\"deprecation\"\\)\\s+Response");
      assertThat(compilation)
          .generatedSourceFile("com.example.UserApiHttpExchange")
          .contentsAsUtf8String()
          .containsMatch("@Doomed\\s+@SuppressWarnings\\(\"removal\"\\)\\s+String id");
    }
  }

  @Nested
  @DisplayName("waits for the round that brings what a client names, and reports what never comes")
  class Waiting {

    @Test
    @DisplayName("a client whose annotations name a type a later round brings waits for it")
    void aClientWaitsForTheRoundThatBringsItsAnnotations() {
      // WritesTypes writes Tagged, Thing and GenExchange in the first round, so the client's
      // annotations name types javac cannot resolve until the second: on the type, a method and a
      // parameter. Read then, the client keeps each of them, and its own GenExchange, composed from
      // @HttpExchange, is the one Spring reads in place of the base's.
      JavaFileObject client =
          JavaFileObjects.forSourceString(
              "com.example.UserApi",
              """
              package com.example;

              import org.higherkindedj.hkt.effect.EitherPath;
              import org.higherkindedj.spring.client.HkjHttpClient;
              import org.springframework.web.bind.annotation.PathVariable;
              import org.springframework.web.service.annotation.GetExchange;

              @GenExchange
              @HkjHttpClient
              public interface UserApi extends UsersApi {
                @GetExchange("/{id}/profile")
                @Tagged
                EitherPath<UserError, UserDto> getProfile(
                    @PathVariable @Tagged @Handled(Thing.class) String id);
              }
              """);
      Compilation compilation =
          javac()
              .withProcessors(new WritesTypes(), new HkjHttpClientProcessor())
              .compile(
                  CopiedAnnotations.annotationType(
                      "com.example.Handled", "public @interface Handled { Class<?> value(); }"),
                  CopiedAnnotations.usersApi(
                      "com.example",
                      """
                      @HttpExchange("/base")
                      public interface UsersApi {
                        @GetExchange("/{id}")
                        EitherPath<UserError, UserDto> getUser(@PathVariable String id);
                      }
                      """),
                  client,
                  USER_DTO,
                  USER_ERROR);

      assertThat(compilation).succeeded();
      assertThat(compilation)
          .generatedSourceFile("com.example.UserApiHttpExchange")
          .contentsAsUtf8String()
          .containsMatch("@GenExchange\\s+public interface UserApiHttpExchange");
      assertThat(compilation)
          .generatedSourceFile("com.example.UserApiHttpExchange")
          .contentsAsUtf8String()
          .contains("@PathVariable(\"id\") @Tagged @Handled(Thing.class) String id");
      assertThat(compilation)
          .generatedSourceFile("com.example.UserApiHttpExchange")
          .contentsAsUtf8String()
          .doesNotContain("/base");
    }

    /**
     * One thing a client names that WritesTypes brings in the first round, alone on the client or
     * its base, so that it is what the client waits for, with what its generated sources then write
     * and what the last round reports where no round brings it.
     */
    enum LaterRound {
      TYPE_LEVEL(
          "an annotation on the client",
          laterRoundClient(
              "@Tagged", "@GetExchange(\"/search\") EitherPath<UserError, UserDto> search();"),
          "@Tagged",
          "Tagged"),
      METHOD(
          "an annotation on a method",
          laterRoundClient(
              "", "@GetExchange(\"/search\") @Tagged EitherPath<UserError, UserDto> search();"),
          "@Tagged",
          "Tagged"),
      PARAMETER(
          "an annotation on a parameter",
          laterRoundClient(
              "",
              "@GetExchange(\"/search\") EitherPath<UserError, UserDto> search(@RequestParam(\"q\")"
                  + " @Tagged String q);"),
          "@Tagged String q",
          "Tagged"),
      CONSTANT(
          "a constant a mapping annotation names",
          laterRoundClient(
              "",
              "@GetExchange(Paths.SEARCH) EitherPath<UserError, UserDto> search(@RequestParam(\"q\")"
                  + " String q);"),
          "@GetExchange(\"/search\")",
          "a value of @org.springframework.web.service.annotation.GetExchange's value()"),
      PARAMETER_CONSTANT(
          "a constant a parameter's annotation names",
          laterRoundClient(
              "",
              "@GetExchange(\"/search\") EitherPath<UserError, UserDto> search(@RequestParam(Paths.Q)"
                  + " String q);"),
          "@RequestParam(\"q\") String q",
          "a value of @org.springframework.web.bind.annotation.RequestParam's value()"),
      TYPE_USE(
          "a type-use annotation in a type argument",
          laterRoundClient(
              "",
              "@GetExchange(\"/search\") EitherPath<UserError, UserDto> search("
                  + "@RequestParam(\"ids\") List<@TypeTag String> ids);"),
          "List<@TypeTag String> ids",
          "TypeTag"),
      ENCLOSING_TYPE(
          "a type-use annotation on an enclosing type's argument",
          laterRoundClient(
              "",
              "class Outer<T> { class Inner {} } @GetExchange(\"/search\") EitherPath<UserError,"
                  + " Outer<@TypeTag String>.Inner> search();"),
          "Outer<@TypeTag String>.Inner",
          "TypeTag"),
      IMPORTED_TYPE(
          "a return type's argument, named through an import",
          laterRoundClient(
              "import com.gen.Profile;",
              "",
              "@HkjHttpClient",
              "@GetExchange(\"/search\") EitherPath<UserError, Profile> search();"),
          "ResponseEntity<Profile> search()",
          "Profile"),
      IMPORTED_BOUND(
          "a bound on a method's type parameter, named through an import",
          laterRoundClient(
              "import com.gen.Profile;",
              "",
              "@HkjHttpClient",
              "@GetExchange(\"/search\") <T extends Profile> EitherPath<UserError, List<T>>"
                  + " search();"),
          "<T extends Profile>",
          "Profile"),
      IMPORTED_ARRAY(
          "an array's component type, named through an import",
          laterRoundClient(
              "import com.gen.Profile;",
              "",
              "@HkjHttpClient",
              "@GetExchange(\"/search\") EitherPath<UserError, Profile[]> search();"),
          "ResponseEntity<Profile[]> search()",
          "Profile"),
      IMPORTED_WILDCARD(
          "a wildcard's bound, named through an import",
          laterRoundClient(
              "import com.gen.Profile;",
              "",
              "@HkjHttpClient",
              "@GetExchange(\"/search\") EitherPath<UserError, UserDto> search("
                  + "@RequestParam(\"p\") List<? extends Profile> p);"),
          "List<? extends Profile> p",
          "Profile"),
      IMPORTED_PARAMETER_TYPE(
          "a parameter type, named through an import",
          laterRoundClient(
              "import com.gen.Profile;",
              "",
              "@HkjHttpClient",
              "@GetExchange(\"/search\") EitherPath<UserError, UserDto> search("
                  + "@RequestParam(\"p\") Profile p);"),
          "@RequestParam(\"p\") Profile p",
          "Profile"),
      IMPORTED_ERROR_TYPE(
          "an error type, named through an import",
          laterRoundClient(
              "import com.gen.Gone;",
              "",
              "@HkjHttpClient",
              "@GetExchange(\"/search\") EitherPath<Gone, UserDto> search();"),
          "decoderFactory.create(Gone.class)",
          "Gone"),
      IMPORTED_INTERSECTION_BOUND(
          "an intersection bound on a method's type parameter, named through an import",
          laterRoundClient(
              "import com.gen.Named;",
              "",
              "@HkjHttpClient",
              "@GetExchange(\"/search\") <T extends Comparable<T> & Named> EitherPath<UserError,"
                  + " List<T>> search();"),
          "<T extends Comparable<T> & Named>",
          "Named"),
      IMPORTED_TYPE_ARGUMENT(
          "a type argument of a type, both named through an import",
          laterRoundClient(
              "import com.gen.Page; import com.gen.Profile;",
              "",
              "@HkjHttpClient",
              "@GetExchange(\"/search\") EitherPath<UserError, Page<Profile>> search();"),
          "ResponseEntity<Page<Profile>> search()",
          "Page, Profile"),
      CLIENT_BOUND(
          "a bound on the client's type parameter, named through an import",
          withBase(
              """
              @HttpExchange("/users")
              @HkjHttpClient
              public interface UserApi<T extends Profile> {
                @GetExchange("/search")
                EitherPath<UserError, T> search();
              }
              """),
          "public interface UserApiHttpExchange<T extends Profile>",
          "Profile"),
      EXTENDS_CLAUSE(
          "a type argument in the client's extends clause, named through an import",
          withBase(
              """
              @HttpExchange("/users")
              @HkjHttpClient
              public interface UserApi extends Repo<Profile> {}

              interface Repo<T> {
                @GetExchange("/search")
                EitherPath<UserError, T> search();
              }
              """),
          "ResponseEntity<Profile> search()",
          "Profile"),
      BASE_SIGNATURE(
          "a base's signature, named through an import",
          withBase(
              """
              @HttpExchange("/users")
              @HkjHttpClient
              public interface UserApi extends Base {}

              interface Base {
                @GetExchange("/search")
                EitherPath<UserError, Profile> search();
              }
              """),
          "ResponseEntity<Profile> search()",
          "Profile"),
      ON_STATUS_ERROR(
          "an @OnStatus error class",
          laterRoundClient(
              "",
              "@GetExchange(\"/search\") @OnStatus(value = 404, error = com.gen.Gone.class)"
                  + " EitherPath<Object, UserDto> search();"),
          ".on(404, Gone.class)",
          "a value of @org.higherkindedj.spring.client.OnStatus's error()"),
      ON_STATUS_VALUE(
          "an @OnStatus status constant",
          laterRoundClient(
              "",
              "@GetExchange(\"/search\") @OnStatus(value = com.gen.Codes.GONE, error ="
                  + " UserError.class) EitherPath<UserError, UserDto> search();"),
          ".on(410, UserError.class)",
          "a value of @org.higherkindedj.spring.client.OnStatus's value()"),
      REPEATED_ON_STATUS(
          "an error class in a repeated @OnStatus",
          laterRoundClient(
              "",
              "@GetExchange(\"/search\") @OnStatus(value = 404, error = UserError.class)"
                  + " @OnStatus(value = 410, error = com.gen.Gone.class)"
                  + " EitherPath<Object, UserDto> search();"),
          ".on(410, Gone.class)",
          "a value of @org.higherkindedj.spring.client.OnStatus's error()"),
      // javac itself refuses a repeated @OnStatus whose status is a constant a later round brings,
      // "expression not allowed as annotation value", so the container is written out for that.
      ON_STATUSES(
          "a status constant in @OnStatuses",
          laterRoundClient(
              "",
              "@GetExchange(\"/search\") @OnStatuses({@OnStatus(value = 404, error ="
                  + " UserError.class), @OnStatus(value = com.gen.Codes.GONE, error ="
                  + " UserError.class)}) EitherPath<UserError, UserDto> search();"),
          ".on(410, UserError.class)",
          "a value of @org.higherkindedj.spring.client.OnStatus's value()"),
      BASE_ON_STATUS(
          "a status constant on a base's @OnStatus, named through an import",
          withBase(
              """
              @HttpExchange("/users")
              @HkjHttpClient
              public interface UserApi extends Base {}

              interface Base {
                @GetExchange("/search")
                @OnStatus(value = Codes.GONE, error = UserError.class)
                EitherPath<UserError, UserDto> search();
              }
              """),
          ".on(410, UserError.class)",
          "a value of @org.higherkindedj.spring.client.OnStatus's value()"),
      BASE_EXCHANGE(
          "an annotation on a base through which Spring may read its @HttpExchange",
          withBase(
              """
              @HkjHttpClient
              public interface UserApi extends Base {}

              @GenExchange
              interface Base {
                @GetExchange("/search")
                EitherPath<UserError, UserDto> search();
              }
              """),
          "@GenExchange",
          "GenExchange"),
      GROUP(
          "a group constant",
          laterRoundClient(
              "",
              "",
              "@HkjHttpClient(group = com.gen.Codes.GROUP)",
              "@GetExchange(\"/search\") EitherPath<UserError, UserDto> search();"),
          "group = \"people\"",
          "a value of @org.higherkindedj.spring.client.HkjHttpClient's group()");

      private final String description;
      private final JavaFileObject client;
      private final String generated;
      private final String awaited;

      LaterRound(String description, JavaFileObject client, String generated, String awaited) {
        this.description = description;
        this.client = client;
        this.generated = generated;
        this.awaited = awaited;
      }

      @Override
      public String toString() {
        return description;
      }
    }

    /** A client with the given type-level annotations and one method, as written. */
    private static JavaFileObject laterRoundClient(String annotations, String method) {
      return laterRoundClient("", annotations, "@HkjHttpClient", method);
    }

    /**
     * A client with the given imports, type-level annotations, {@code @HkjHttpClient} and one
     * method, as written.
     */
    private static JavaFileObject laterRoundClient(
        String imports, String annotations, String marker, String method) {
      return JavaFileObjects.forSourceString(
          "com.example.UserApi",
          """
          package com.example;

          import java.util.List;
          import org.higherkindedj.hkt.effect.EitherPath;
          import org.higherkindedj.spring.client.HkjHttpClient;
          import org.higherkindedj.spring.client.OnStatus;
          import org.higherkindedj.spring.client.OnStatuses;
          import org.springframework.web.bind.annotation.RequestParam;
          import org.springframework.web.service.annotation.GetExchange;
          import org.springframework.web.service.annotation.HttpExchange;
          %s

          %s
          @HttpExchange("/users")
          %s
          public interface UserApi {
            %s
          }
          """
              .formatted(imports, annotations, marker, method));
    }

    /** A client written in full, with any base beside it, importing what WritesTypes brings. */
    private static JavaFileObject withBase(String declarations) {
      return JavaFileObjects.forSourceString(
          "com.example.UserApi",
          """
          package com.example;

          import com.gen.Codes;
          import com.gen.Profile;
          import org.higherkindedj.hkt.effect.EitherPath;
          import org.higherkindedj.spring.client.HkjHttpClient;
          import org.higherkindedj.spring.client.OnStatus;
          import org.springframework.web.service.annotation.GetExchange;
          import org.springframework.web.service.annotation.HttpExchange;

          """
              + declarations);
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(LaterRound.class)
    @DisplayName("a client waits for the round that brings what it names")
    void aClientWaitsForWhatALaterRoundBrings(LaterRound later) {
      Assertions.assertThat(generatedOnceBrought(later.client))
          .isNotEmpty()
          .anySatisfy((name, source) -> Assertions.assertThat(source).contains(later.generated));
    }

    /**
     * The sources generated for a client whose types WritesTypes brings in the first round, checked
     * to be the same as where the client's compilation has them by hand from the start.
     */
    private static Map<String, String> generatedOnceBrought(JavaFileObject client) {
      Compilation compilation =
          javac()
              .withProcessors(new WritesTypes(), new HkjHttpClientProcessor())
              .compile(client, USER_DTO, USER_ERROR);
      Compilation byHand =
          javac()
              .withProcessors(new HkjHttpClientProcessor())
              .compile(
                  Stream.concat(Stream.of(client, USER_DTO, USER_ERROR), WritesTypes.byHand())
                      .toList());

      assertThat(compilation).succeeded();
      assertThat(byHand).succeeded();
      Map<String, String> generated = clientSourcesOf(compilation);
      Assertions.assertThat(generated).isEqualTo(clientSourcesOf(byHand));
      return generated;
    }

    @Test
    @DisplayName(
        "a type deprecated for removal by a constant a later round brings is suppressed whichever"
            + " way it resolves")
    void aLaterForRemovalIsSuppressedBothWays() {
      // The client waits for nothing here, so it reads the type in the round its forRemoval is
      // still javac's mark.
      Compilation compilation =
          javac()
              .withProcessors(new WritesTypes(), new HkjHttpClientProcessor())
              .compile(
                  laterRoundClient(
                      "", "@GetExchange(\"/old\") EitherPath<UserError, OldDto> old();"),
                  JavaFileObjects.forSourceString(
                      "com.example.OldDto",
                      "package com.example; @Deprecated(forRemoval = com.gen.Codes.REMOVE) public"
                          + " record OldDto(String id) {}"),
                  USER_DTO,
                  USER_ERROR);

      assertThat(compilation).succeeded();
      Assertions.assertThat(clientSourcesOf(compilation))
          .isNotEmpty()
          .anySatisfy(
              (name, source) ->
                  Assertions.assertThat(source)
                      .containsPattern(
                          "@SuppressWarnings\\(\\{\\s*\"deprecation\",\\s*\"removal\""));
    }

    private static String withoutGenPackage(String message) {
      return message.replace("com.gen.", "");
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(LaterRound.class)
    @DisplayName("a client reports what it names that no round brings")
    void aClientReportsWhatNoRoundBrings(LaterRound later) {
      Compilation compilation =
          javac()
              .withProcessors(new HkjHttpClientProcessor())
              .compile(later.client, USER_DTO, USER_ERROR);

      String report =
          "@HkjHttpClient generated nothing for UserApi, as no round of this compilation"
              + " resolved what it names: "
              + later.awaited
              + ". Correct each name or make it accessible, or add the dependency or the"
              + " processor that writes it.";
      // JDK 27's javac gives an unresolved import its package, com.gen.Profile; earlier releases
      // give the name as written, and the report names whichever javac gave. Both are read here
      // without the package the later round would write them into.
      Assertions.assertThat(compilation.errors())
          .filteredOn(
              error ->
                  withoutGenPackage(error.getMessage(null)).contains(withoutGenPackage(report)))
          .singleElement()
          .satisfies(error -> Assertions.assertThat(error.getSource()).isEqualTo(later.client));
      Assertions.assertThat(compilation.errors())
          .noneMatch(error -> error.getMessage(null).contains("Failed to generate"))
          .noneMatch(CopiedAnnotations::isInGeneratedSource);
    }

    /** The sources generated for the client, by file name, each as written. */
    private static Map<String, String> clientSourcesOf(Compilation compilation) {
      return compilation.generatedSourceFiles().stream()
          .filter(file -> file.getName().contains("/com/example/UserApi"))
          .collect(Collectors.toMap(JavaFileObject::getName, HkjHttpClientProcessorTest::contents));
    }

    @Test
    @DisplayName("a client waits where the compilation has no modules")
    void aClientWaitsWhereTheCompilationHasNoModules() {
      // Under -source 8 javac has no modules, and names a waiting client by its name alone. Records
      // are not Java 8, so the client's types are plain classes here.
      Compilation compilation =
          javac()
              .withProcessors(new WritesTypes(), new HkjHttpClientProcessor())
              .withOptions("-source", "8", "-target", "8", "-Xlint:-options")
              .compile(
                  laterRoundClient(
                      "",
                      "@GetExchange(\"/search\") @Tagged EitherPath<UserError, UserDto> search();"),
                  JavaFileObjects.forSourceString(
                      "com.example.UserDto", "package com.example; public class UserDto {}"),
                  JavaFileObjects.forSourceString(
                      "com.example.UserError", "package com.example; public class UserError {}"));

      assertThat(compilation).succeeded();
      assertThat(compilation)
          .generatedSourceFile("com.example.UserApiHttpExchange")
          .contentsAsUtf8String()
          .contains("@Tagged");
    }

    @Test
    @DisplayName("a client waits for what a second declaration of a method names")
    void aClientWaitsForWhatASecondDeclarationNames() {
      // Both interfaces declare search(); the client implements it once, and waits for the constant
      // the second names before comparing the two.
      JavaFileObject client =
          JavaFileObjects.forSourceString(
              "com.example.UserApi",
              """
              package com.example;

              import org.higherkindedj.hkt.effect.EitherPath;
              import org.higherkindedj.spring.client.HkjHttpClient;
              import org.springframework.web.service.annotation.GetExchange;
              import org.springframework.web.service.annotation.HttpExchange;

              @HttpExchange("/users")
              @HkjHttpClient
              public interface UserApi extends Plain, Named {}

              interface Plain {
                @GetExchange("/search")
                EitherPath<UserError, UserDto> search();
              }

              interface Named {
                @GetExchange(Paths.SEARCH)
                EitherPath<UserError, UserDto> search();
              }
              """);
      Compilation compilation =
          javac()
              .withProcessors(new WritesTypes(), new HkjHttpClientProcessor())
              .compile(client, USER_DTO, USER_ERROR);

      assertThat(compilation).succeeded();
    }

    @Test
    @DisplayName("a client waits for a type-use annotation its extends clause names")
    void aClientWaitsForATypeUseAnnotationItsClauseNames() {
      JavaFileObject client =
          JavaFileObjects.forSourceString(
              "com.example.UserApi",
              """
              package com.example;

              import org.higherkindedj.hkt.effect.EitherPath;
              import org.higherkindedj.spring.client.HkjHttpClient;
              import org.springframework.web.service.annotation.GetExchange;
              import org.springframework.web.service.annotation.HttpExchange;

              @HttpExchange("/users")
              @HkjHttpClient
              public interface UserApi extends Repo<@TypeTag UserDto> {}

              interface Repo<T> {
                @GetExchange("/{id}")
                EitherPath<UserError, T> find();
              }
              """);
      Compilation compilation =
          javac()
              .withProcessors(new WritesTypes(), new HkjHttpClientProcessor())
              .compile(client, USER_DTO, USER_ERROR);

      assertThat(compilation).succeeded();
      assertThat(compilation)
          .generatedSourceFile("com.example.UserApiHttpExchange")
          .contentsAsUtf8String()
          .contains("ResponseEntity<@TypeTag UserDto> find()");
    }

    @Test
    @DisplayName("a client the rounds end early for is left to the error that ended them")
    void aClientTheRoundsEndEarlyForIsLeftToTheError() {
      // Wrong is refused in the first round, so javac makes the next round the last. The client is
      // not generated, for that error, and nothing more is said of it, though it also names
      // Nowhere,
      // which no round brings and javac reports.
      Compilation compilation =
          javac()
              .withProcessors(new WritesTypes(), new HkjHttpClientProcessor())
              .compile(
                  laterRoundClient(
                      "",
                      "@GetExchange(\"/search\") @Tagged @Nowhere EitherPath<UserError, UserDto>"
                          + " search();"),
                  JavaFileObjects.forSourceString(
                      "com.example.Wrong",
                      "package com.example; @org.higherkindedj.spring.client.HkjHttpClient"
                          + " public class Wrong {}"),
                  USER_DTO,
                  USER_ERROR);

      assertThat(compilation)
          .hadErrorContaining("@HkjHttpClient can only be applied to interfaces.");
      assertThat(compilation).hadErrorContaining("cannot find symbol");
      Assertions.assertThat(compilation.errors())
          .noneMatch(error -> error.getMessage(null).contains("generated nothing"));
    }

    @Test
    @DisplayName("a client whose base a later round brings waits for it")
    void aClientWaitsForTheRoundThatBringsItsBase() {
      // GenBase, written in the first round, carries the type-level @HttpExchange Spring reads on
      // Kid, and the method Kid's client implements.
      JavaFileObject kid =
          JavaFileObjects.forSourceString(
              "com.example.Kid",
              """
              package com.example;

              import org.higherkindedj.spring.client.HkjHttpClient;

              @HkjHttpClient
              public interface Kid extends GenBase {}
              """);
      Compilation compilation =
          javac()
              .withProcessors(new WritesTypes(), new HkjHttpClientProcessor())
              .compile(kid, USER_DTO, USER_ERROR);

      assertThat(compilation).succeeded();
      assertThat(compilation)
          .generatedSourceFile("com.example.KidHttpExchange")
          .contentsAsUtf8String()
          .containsMatch("@HttpExchange\\(\"/gb\"\\)\\s+public interface KidHttpExchange");
      assertThat(compilation)
          .generatedSourceFile("com.example.KidHttpExchange")
          .contentsAsUtf8String()
          .contains("ResponseEntity<UserDto> m()");
    }

    @Test
    @DisplayName(
        "a client with two overloads waits when another processor writes both parameter types")
    void aClientWithTwoOverloadsWaitsWhenBothParameterTypesAreWritten(@TempDir Path dir)
        throws IOException {
      Rebuilding.Run run =
          Rebuilding.clean(
              dir,
              List.of(overloadedUserClient(), USER_DTO, USER_ERROR),
              List.of(
                  new Rebuilding.Written(
                      "com.example.A", "package com.example; public record A() {}"),
                  new Rebuilding.Written(
                      "com.example.B", "package com.example; public record B() {}")));

      Assertions.assertThat(run.reported(Diagnostic.Kind.ERROR)).isEmpty();
      Assertions.assertThat(run.generated().get("com/example/UserClientClient.java"))
          .contains("make(A a)", "make(B b)");
    }

    @Test
    @DisplayName(
        "a client with two overloads waits when another processor writes one parameter type")
    void aClientWithTwoOverloadsWaitsWhenOneParameterTypeIsWritten(@TempDir Path dir)
        throws IOException {
      JavaFileObject a =
          JavaFileObjects.forSourceLines(
              "com.example.A", "package com.example;", "public record A() {}");
      Rebuilding.Run run =
          Rebuilding.clean(
              dir,
              List.of(overloadedUserClient(), a, USER_DTO, USER_ERROR),
              List.of(
                  new Rebuilding.Written(
                      "com.example.B", "package com.example; public record B() {}")));

      Assertions.assertThat(run.reported(Diagnostic.Kind.ERROR)).isEmpty();
      Assertions.assertThat(run.generated().get("com/example/UserClientClient.java"))
          .contains("make(A a)", "make(B b)");
    }

    @Test
    @DisplayName(
        "a client with two overloads reports a parameter type that never arrives and generates no"
            + " client")
    void aClientWithTwoOverloadsReportsParameterTypeThatNeverArrives(@TempDir Path dir)
        throws IOException {
      Rebuilding.Run run =
          Rebuilding.clean(
              dir,
              List.of(overloadedUserClient(), USER_DTO, USER_ERROR),
              List.of(
                  new Rebuilding.Written(
                      "com.example.A", "package com.example; public record A() {}")));

      Assertions.assertThat(run.reported(Diagnostic.Kind.ERROR))
          .anyMatch(
              error ->
                  error.contains(
                      "@HkjHttpClient generated nothing for UserClient, as no round of this"
                          + " compilation resolved what it names: B."));
      Assertions.assertThat(run.generated()).doesNotContainKey("com/example/UserClientClient.java");
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(
        strings = {
          "default EitherPath<UserError, UserDto> make(B b) { return make(new A()); }",
          "private EitherPath<UserError, UserDto> make(B b) { return make(new A()); }"
        })
    @DisplayName("a client waits for the parameter type of an overload it does not implement")
    void aClientWaitsForAnOverloadItDoesNotImplement(String overload, @TempDir Path dir)
        throws IOException {
      Rebuilding.Run run =
          Rebuilding.clean(
              dir,
              List.of(
                  userClient(
                      "UserClient",
                      """
                      @PostExchange("/a")
                      EitherPath<UserError, UserDto> make(@RequestBody A a);
                      """
                          + overload),
                  A,
                  USER_DTO,
                  USER_ERROR),
              List.of(B_WRITTEN));

      Assertions.assertThat(run.reported(Diagnostic.Kind.ERROR)).isEmpty();
      Assertions.assertThat(run.generated().get("com/example/UserClientClient.java"))
          .contains("make(A a)")
          .doesNotContain("make(B b)");
    }

    @Test
    @DisplayName("a client waits for the parameter type of a base's overload its own hides")
    void aClientWaitsForABasesOverload(@TempDir Path dir) throws IOException {
      JavaFileObject base =
          JavaFileObjects.forSourceString(
              "com.example.Base",
              """
              package com.example;

              import org.higherkindedj.hkt.effect.EitherPath;
              import org.springframework.web.bind.annotation.RequestBody;
              import org.springframework.web.service.annotation.PostExchange;

              public interface Base {
                @PostExchange("/b")
                EitherPath<UserError, UserDto> make(@RequestBody B b);
              }
              """);
      Rebuilding.Run run =
          Rebuilding.clean(
              dir,
              List.of(
                  userClient(
                      "UserClient extends Base",
                      """
                      @PostExchange("/a")
                      EitherPath<UserError, UserDto> make(@RequestBody A a);
                      """),
                  base,
                  A,
                  USER_DTO,
                  USER_ERROR),
              List.of(B_WRITTEN));

      Assertions.assertThat(run.reported(Diagnostic.Kind.ERROR)).isEmpty();
      Assertions.assertThat(run.generated().get("com/example/UserClientClient.java"))
          .contains("make(A a)", "make(B b)");
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(
        strings = {
          "static UserClientClient make(UserClientHttpExchange x) { return null; }",
          "default UserClientClient self() { return null; }",
          "default boolean make(UserClientClient client, int times) { return client == this; }",
          "default UserClientClient make(String name) { return null; }"
        })
    @DisplayName(
        "a client does not wait for its own class where a method hides nothing by naming it")
    void aClientDoesNotWaitForItsOwnClassInAMethodThatHidesNothing(String method, @TempDir Path dir)
        throws IOException {
      Rebuilding.Run run =
          Rebuilding.clean(
              dir,
              List.of(
                  userClient(
                      "UserClient",
                      """
                      @PostExchange("/a")
                      EitherPath<UserError, UserDto> make(@RequestBody A a);
                      """
                          + method),
                  A,
                  USER_DTO,
                  USER_ERROR),
              List.of());

      Assertions.assertThat(run.reported(Diagnostic.Kind.ERROR)).isEmpty();
      Assertions.assertThat(run.generated().get("com/example/UserClientClient.java"))
          .contains("make(A a)");
    }

    private static final JavaFileObject A =
        JavaFileObjects.forSourceString(
            "com.example.A", "package com.example; public record A() {}");

    private static final Rebuilding.Written B_WRITTEN =
        new Rebuilding.Written("com.example.B", "package com.example; public record B() {}");

    private static JavaFileObject userClient(String declared, String methods) {
      return JavaFileObjects.forSourceString(
          "com.example.UserClient",
          """
          package com.example;

          import org.higherkindedj.hkt.effect.EitherPath;
          import org.higherkindedj.spring.client.HkjHttpClient;
          import org.springframework.web.bind.annotation.RequestBody;
          import org.springframework.web.service.annotation.HttpExchange;
          import org.springframework.web.service.annotation.PostExchange;

          @HttpExchange("/users")
          @HkjHttpClient
          public interface %s {
          %s
          }
          """
              .formatted(declared, methods));
    }

    private static JavaFileObject overloadedUserClient() {
      return JavaFileObjects.forSourceString(
          "com.example.UserClient",
          """
          package com.example;

          import org.higherkindedj.hkt.effect.EitherPath;
          import org.higherkindedj.spring.client.HkjHttpClient;
          import org.springframework.web.bind.annotation.RequestBody;
          import org.springframework.web.service.annotation.HttpExchange;
          import org.springframework.web.service.annotation.PostExchange;

          @HttpExchange("/users")
          @HkjHttpClient
          public interface UserClient {
            @PostExchange("/a")
            EitherPath<UserError, UserDto> make(@RequestBody A a);

            @PostExchange("/b")
            EitherPath<UserError, UserDto> make(@RequestBody B b);
          }
          """);
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(
        strings = {
          "UserApiHttpExchange",
          "UserApiClient",
          "UserApiClientConfiguration",
          "com.example.UserApiClient"
        })
    @DisplayName("a client whose signature names a class generated from it is told none arrives")
    void aClientNamingItsOwnGeneratedClassIsToldWhy(String named) {
      // Only the client's own generation writes the class, so no round brings it while the client
      // waits; generated against javac's error type, the client would lose what the class says.
      JavaFileObject client =
          laterRoundClient(
              "", "@GetExchange(\"/self\") EitherPath<UserError, " + named + "> self();");
      Compilation compilation = compile(client, USER_DTO, USER_ERROR);

      assertThat(compilation)
          .hadErrorContaining(
              "@HkjHttpClient generated nothing for UserApi, as no round of this compilation"
                  + " resolved what it names: "
                  + named
                  + ". Correct each name or make it accessible, or add the dependency or the"
                  + " processor that writes it. If "
                  + named
                  + " is the class generated from UserApi itself, no round brings it while UserApi"
                  + " waits: name another type there.")
          .inFile(client);
      Assertions.assertThat(compilation.errors()).noneMatch(CopiedAnnotations::isInGeneratedSource);
    }

    @Test
    @DisplayName("two clients whose signatures name each other's generated classes are told why")
    void twoClientsNamingEachOthersGeneratedClassesAreToldWhy() {
      JavaFileObject userApi = namingAnother("UserApi", "OrderApiClient");
      JavaFileObject orderApi = namingAnother("OrderApi", "UserApiHttpExchange");
      Compilation compilation = compile(userApi, orderApi, USER_DTO, USER_ERROR);

      assertThat(compilation)
          .hadErrorContaining(
              "resolved what it names: OrderApiClient"
                  + ". Correct each name or make it accessible, or add the dependency or the"
                  + " processor that writes it. If OrderApiClient is the class generated from"
                  + " OrderApi, no round brings it: OrderApi waits, in turn, for a class generated"
                  + " from UserApi, so name another type in one of them.")
          .inFile(userApi);
      assertThat(compilation)
          .hadErrorContaining(
              "resolved what it names: UserApiHttpExchange"
                  + ". Correct each name or make it accessible, or add the dependency or the"
                  + " processor that writes it. If UserApiHttpExchange is the class generated"
                  + " from UserApi, no round brings it: UserApi waits, in turn, for a class"
                  + " generated from OrderApi, so name another type in one of them.")
          .inFile(orderApi);
      Assertions.assertThat(compilation.errors()).noneMatch(CopiedAnnotations::isInGeneratedSource);
    }

    /** A client in {@code com.example} whose one method returns {@code named}. */
    private static JavaFileObject namingAnother(String client, String named) {
      return JavaFileObjects.forSourceString(
          "com.example." + client,
          """
          package com.example;

          import org.higherkindedj.hkt.effect.EitherPath;
          import org.higherkindedj.spring.client.HkjHttpClient;
          import org.springframework.web.service.annotation.GetExchange;
          import org.springframework.web.service.annotation.HttpExchange;

          @HttpExchange("/%1$s")
          @HkjHttpClient
          public interface %1$s {
            @GetExchange("/other")
            EitherPath<UserError, %2$s> other();
          }
          """
              .formatted(client, named));
    }

    @Test
    @DisplayName("a client naming another client's generated class waits the round it takes")
    void aClientNamingAnotherClientsGeneratedClassWaitsForIt() {
      // OrderApi waits for nothing, so its classes come a round later; UserApi waits for them and
      // reads the real type, which is no Map, so the processor names the unnamed binding.
      Compilation compilation =
          compile(
              JavaFileObjects.forSourceString(
                  "com.example.UserApi",
                  """
                  package com.example;

                  import org.higherkindedj.hkt.effect.EitherPath;
                  import org.higherkindedj.spring.client.HkjHttpClient;
                  import org.springframework.web.bind.annotation.RequestParam;
                  import org.springframework.web.service.annotation.GetExchange;
                  import org.springframework.web.service.annotation.HttpExchange;

                  @HttpExchange("/users")
                  @HkjHttpClient
                  public interface UserApi {
                    @GetExchange("/by")
                    EitherPath<UserError, UserDto> by(@RequestParam OrderApiClient order);
                  }
                  """),
              namingAnother("OrderApi", "UserDto"),
              USER_DTO,
              USER_ERROR);

      assertThat(compilation).succeeded();
      assertThat(compilation)
          .generatedSourceFile("com.example.UserApiHttpExchange")
          .contentsAsUtf8String()
          .contains("@RequestParam(\"order\") OrderApiClient order");
    }

    @Test
    @DisplayName("a client whose extends clause binds a class generated from it is told why")
    void aClientWhoseClauseBindsItsOwnGeneratedClassIsToldWhy() {
      JavaFileObject client =
          JavaFileObjects.forSourceString(
              "com.example.UserApi",
              """
                  package com.example;

                  import org.higherkindedj.hkt.effect.EitherPath;
                  import org.higherkindedj.spring.client.HkjHttpClient;
                  import org.springframework.web.service.annotation.GetExchange;
                  import org.springframework.web.service.annotation.HttpExchange;

                  @HttpExchange("/users")
                  @HkjHttpClient
                  public interface UserApi extends Repo<UserApiClient> {}

                  interface Repo<T> {
                    @GetExchange("/find")
                    EitherPath<UserError, T> find();
                  }
                  """);
      Compilation compilation = compile(client, USER_DTO, USER_ERROR);

      assertThat(compilation)
          .hadErrorContaining(
              "resolved what it names: UserApiClient"
                  + ". Correct each name or make it accessible, or add the dependency or the"
                  + " processor that writes it. If UserApiClient is the class generated from"
                  + " UserApi itself, no round brings it while UserApi waits: name another type"
                  + " there.")
          .inFile(client);
    }

    @Test
    @DisplayName("a client extending an interface generated from it is told why")
    void aClientExtendingItsOwnGeneratedInterfaceIsToldWhy() {
      JavaFileObject client =
          JavaFileObjects.forSourceString(
              "com.example.UserApi",
              """
              package com.example;

              import org.higherkindedj.spring.client.HkjHttpClient;
              import org.springframework.web.service.annotation.HttpExchange;

              @HttpExchange("/users")
              @HkjHttpClient
              public interface UserApi extends UserApiHttpExchange {}
              """);
      Compilation compilation = compile(client, USER_DTO, USER_ERROR);

      assertThat(compilation)
          .hadErrorContaining(
              "resolved what it names: UserApiHttpExchange"
                  + ". Correct each name or make it accessible, or add the dependency or the"
                  + " processor that writes it. If UserApiHttpExchange is the class generated"
                  + " from UserApi itself, no round brings it while UserApi waits: name another"
                  + " type there.")
          .inFile(client);
      Assertions.assertThat(compilation.errors()).noneMatch(CopiedAnnotations::isInGeneratedSource);
    }

    @Test
    @DisplayName("a client naming the class of a client that never resolves is told it waits too")
    void aClientNamingAWaitingClientsClassIsToldItWaitsToo() {
      // No round brings com.gen.Profile, so OrderApi is never generated, nor is its OrderApiClient.
      JavaFileObject userApi = namingAnother("UserApi", "OrderApiClient");
      Compilation compilation =
          compile(userApi, namingAnother("OrderApi", "com.gen.Profile"), USER_DTO, USER_ERROR);

      assertThat(compilation)
          .hadErrorContaining(
              "resolved what it names: OrderApiClient"
                  + ". Correct each name or make it accessible, or add the dependency or the"
                  + " processor that writes it. If OrderApiClient is the class generated from"
                  + " OrderApi, it comes only once OrderApi is generated, and it waits too.")
          .inFile(userApi);
    }

    @Test
    @DisplayName("a client's report gives the class-value remedy only for a value that is a class")
    void aClientsReportGivesTheClassValueRemedyOnlyForAClass() {
      // com.gen.Codes.GROUP is a String constant no round brings: it can never name a class.
      JavaFileObject client =
          laterRoundClient(
              "",
              "",
              "@HkjHttpClient(group = com.gen.Codes.GROUP)",
              "@GetExchange(\"/search\") EitherPath<UserError, UserDto> search();");
      Compilation compilation = compile(client, USER_DTO, USER_ERROR);

      assertThat(compilation)
          .hadErrorContaining(
              "resolved what it names: a value of @org.higherkindedj.spring.client"
                  + ".HkjHttpClient's group().")
          .inFile(client);
      Assertions.assertThat(compilation.errors())
          .noneMatch(error -> error.getMessage(null).contains("If a class value"));
    }

    @Test
    @DisplayName("three clients each naming the next one's class are told none arrives")
    void threeClientsInARingAreToldNoneArrives() {
      JavaFileObject userApi = namingAnother("UserApi", "OrderApiClient");
      JavaFileObject orderApi = namingAnother("OrderApi", "StockApiClient");
      JavaFileObject stockApi = namingAnother("StockApi", "UserApiClient");
      Compilation compilation = compile(userApi, orderApi, stockApi, USER_DTO, USER_ERROR);

      assertThat(compilation)
          .hadErrorContaining(
              "If OrderApiClient is the class generated from OrderApi, no round brings it:"
                  + " OrderApi waits, in turn, for a class generated from UserApi, so name another"
                  + " type in one of them.")
          .inFile(userApi);
      assertThat(compilation)
          .hadErrorContaining(
              "If UserApiClient is the class generated from UserApi, no round brings it: UserApi"
                  + " waits, in turn, for a class generated from StockApi, so name another type in"
                  + " one of them.")
          .inFile(stockApi);
    }

    @Test
    @DisplayName("a client's report names its interfaces, then the types it restates")
    void aClientsReportNamesItsInterfacesThenItsTypes() {
      JavaFileObject client =
          JavaFileObjects.forSourceString(
              "com.example.UserApi",
              """
              package com.example;

              import org.higherkindedj.hkt.effect.EitherPath;
              import org.higherkindedj.spring.client.HkjHttpClient;
              import org.springframework.web.bind.annotation.RequestParam;
              import org.springframework.web.service.annotation.GetExchange;
              import org.springframework.web.service.annotation.HttpExchange;

              @HttpExchange("/users")
              @HkjHttpClient
              public interface UserApi<T extends MissingBound> extends Repo<MissingArg>, MissingIface {
                @GetExchange("/m")
                EitherPath<UserError, MissingReturn> m();
              }

              interface Repo<X> {}
              """);
      Compilation compilation = compile(client, USER_DTO, USER_ERROR);

      assertThat(compilation)
          .hadErrorContaining(
              "resolved what it names: MissingIface, MissingBound, MissingReturn, MissingArg.")
          .inFile(client);
    }

    @Test
    @DisplayName("a client still waits for a class of a generated name in another package")
    void aClientWaitsForAGeneratedNameInAnotherPackage() {
      // Only the client's own package holds what it is generated as, so com.other's UserApiClient
      // is a type some other processor would have to write.
      JavaFileObject client =
          laterRoundClient(
              "",
              "@GetExchange(\"/other\") EitherPath<UserError, com.other.UserApiClient> other();");
      Compilation compilation = compile(client, USER_DTO, USER_ERROR);

      assertThat(compilation)
          .hadErrorContaining(
              "@HkjHttpClient generated nothing for UserApi, as no round of this compilation"
                  + " resolved what it names: com.other.UserApiClient.")
          .inFile(client);
    }

    @Test
    @DisplayName("a generic client still waits for a configuration it is never generated with")
    void aGenericClientWaitsForTheConfigurationItIsNotGenerated() {
      // A generic client gets no configuration, as no bean can stand for every T, so the name is
      // not one this processor writes.
      JavaFileObject client =
          JavaFileObjects.forSourceString(
              "com.example.Repo",
              """
              package com.example;

              import org.higherkindedj.hkt.effect.EitherPath;
              import org.higherkindedj.spring.client.HkjHttpClient;
              import org.springframework.web.service.annotation.GetExchange;
              import org.springframework.web.service.annotation.HttpExchange;

              @HttpExchange("/repo")
              @HkjHttpClient
              public interface Repo<T> {
                @GetExchange("/config")
                EitherPath<UserError, RepoClientConfiguration> config();
              }
              """);
      Compilation compilation = compile(client, USER_DTO, USER_ERROR);

      assertThat(compilation)
          .hadErrorContaining(
              "@HkjHttpClient generated nothing for Repo, as no round of this compilation"
                  + " resolved what it names: RepoClientConfiguration.")
          .inFile(client);
    }

    @Test
    @DisplayName(
        "a client whose annotation names a class generated from it waits, as javac names no class")
    void aClientWhoseAnnotationNamesItsOwnGeneratedClassWaits() {
      // javac hands the processor a class literal it could not resolve as a mark with no name, so
      // the processor cannot tell the client's own class from any other, and could not write the
      // value into the copy if it could.
      JavaFileObject client =
          laterRoundClient(
              "@Handled(UserApiClientConfiguration.class)",
              "@GetExchange(\"/search\") EitherPath<UserError, UserDto> search();");
      Compilation compilation =
          compile(
              client,
              CopiedAnnotations.annotationType(
                  "com.example.Handled", "public @interface Handled { Class<?> value(); }"),
              USER_DTO,
              USER_ERROR);

      assertThat(compilation)
          .hadErrorContaining(
              "@HkjHttpClient generated nothing for UserApi, as no round of this compilation"
                  + " resolved what it names: a value of @com.example.Handled's value()."
                  + " Correct each name or make it accessible, or add the dependency or the"
                  + " processor that writes it. If a class value names UserApiHttpExchange,"
                  + " UserApiClient or UserApiClientConfiguration, generated from UserApi itself,"
                  + " it never resolves: name another class there.")
          .inFile(client);
    }

    /**
     * Writes, in the first round, the types a client names. It runs ahead of the client processor,
     * which claims {@code @HkjHttpClient}, so javac offers it the round even where that is the only
     * annotation.
     */
    @SupportedAnnotationTypes("*")
    private static final class WritesTypes extends AbstractProcessor {

      /** A type it writes: its name and its source. */
      private record Source(String name, String text) {}

      /**
       * Each type it writes, in the order written: some in the client's package and some in
       * another.
       */
      private static final List<Source> SOURCES =
          List.of(
              new Source(
                  "com.example.Tagged",
                  "package com.example; @java.lang.annotation.Retention(java.lang.annotation"
                      + ".RetentionPolicy.RUNTIME) public @interface Tagged {}"),
              new Source("com.example.Thing", "package com.example; public class Thing {}"),
              new Source(
                  "com.example.GenExchange",
                  "package com.example; @java.lang.annotation.Retention(java.lang.annotation"
                      + ".RetentionPolicy.RUNTIME) @org.springframework.web.service.annotation"
                      + ".HttpExchange(\"/gen\") public @interface GenExchange {}"),
              new Source(
                  "com.example.Paths",
                  "package com.example; public final class Paths { private Paths() {} public"
                      + " static final String SEARCH = \"/search\"; public static final String Q ="
                      + " \"q\"; }"),
              new Source(
                  "com.example.TypeTag",
                  "package com.example; @java.lang.annotation.Retention(java.lang.annotation"
                      + ".RetentionPolicy.RUNTIME) @java.lang.annotation.Target(java.lang"
                      + ".annotation.ElementType.TYPE_USE) public @interface TypeTag {}"),
              new Source(
                  "com.example.GenBase",
                  """
                  package com.example;

                  import org.higherkindedj.hkt.effect.EitherPath;
                  import org.springframework.web.service.annotation.GetExchange;
                  import org.springframework.web.service.annotation.HttpExchange;

                  @HttpExchange("/gb")
                  public interface GenBase {
                    @GetExchange("/m")
                    EitherPath<UserError, UserDto> m();
                  }
                  """),
              new Source("com.gen.Profile", "package com.gen; public final class Profile {}"),
              new Source("com.gen.Gone", "package com.gen; public class Gone {}"),
              new Source(
                  "com.gen.Codes",
                  "package com.gen; public final class Codes { private Codes() {} public static"
                      + " final int GONE = 410; public static final String GROUP = \"people\";"
                      + " public static final boolean REMOVE = true; }"),
              new Source("com.gen.Page", "package com.gen; public final class Page<T> {}"),
              new Source("com.gen.Named", "package com.gen; public interface Named {}"));

      private boolean written;

      /** The same types, written by hand, for a compilation to name from its first round. */
      static Stream<JavaFileObject> byHand() {
        return SOURCES.stream()
            .map(type -> JavaFileObjects.forSourceString(type.name(), type.text()));
      }

      @Override
      public SourceVersion getSupportedSourceVersion() {
        return SourceVersion.latestSupported();
      }

      @Override
      public boolean process(Set<? extends TypeElement> annotations, RoundEnvironment roundEnv) {
        if (written) {
          return false;
        }
        written = true;
        SOURCES.forEach(type -> write(type.name(), type.text()));
        return false;
      }

      private void write(String name, String source) {
        try (Writer writer = processingEnv.getFiler().createSourceFile(name).openWriter()) {
          writer.write(source);
        } catch (IOException e) {
          throw new UncheckedIOException(e);
        }
      }
    }
  }

  @Nested
  @DisplayName("reads the methods of a generic base as the client instantiates it")
  class GenericBase {

    private static final List<String> IMPORTS =
        List.of(
            "package com.example;",
            "import java.util.List;",
            "import java.util.Map;",
            "import org.higherkindedj.hkt.Unit;",
            "import org.higherkindedj.hkt.effect.EitherPath;",
            "import org.higherkindedj.hkt.effect.MaybePath;",
            "import org.higherkindedj.hkt.effect.VTaskPath;",
            "import org.higherkindedj.hkt.either.Either;",
            "import org.higherkindedj.spring.client.HkjHttpClient;",
            "import org.higherkindedj.spring.client.OnStatus;",
            "import org.jspecify.annotations.Nullable;",
            "import org.springframework.web.bind.annotation.PathVariable;",
            "import org.springframework.web.bind.annotation.RequestParam;",
            "import org.springframework.web.service.annotation.GetExchange;",
            "import org.springframework.web.service.annotation.HttpExchange;");

    /** An open error type and a subtype of it, for an override to narrow to. */
    private static final JavaFileObject API_ERR =
        JavaFileObjects.forSourceLines(
            "com.example.ApiErr", "package com.example;", "public interface ApiErr {}");

    private static final JavaFileObject NOT_FOUND =
        JavaFileObjects.forSourceLines(
            "com.example.NotFound",
            "package com.example;",
            "public record NotFound(String message) implements ApiErr {}");

    private static JavaFileObject source(String simpleName, String... body) {
      return JavaFileObjects.forSourceLines(
          "com.example." + simpleName, Stream.concat(IMPORTS.stream(), Stream.of(body)).toList());
    }

    private static JavaFileObject base(String declaration, String... members) {
      String[] body = new String[members.length + 2];
      body[0] = "public interface " + declaration + " {";
      for (int i = 0; i < members.length; i++) {
        body[i + 1] = "  @GetExchange(\"/{id}\") " + members[i];
      }
      body[body.length - 1] = "}";
      return source(declaration.replaceAll("<.*", ""), body);
    }

    private static JavaFileObject client(String declaration, String... redeclared) {
      String[] body = new String[redeclared.length + 4];
      body[0] = "@HttpExchange(\"/users\")";
      body[1] = "@HkjHttpClient";
      body[2] = "public interface " + declaration + " {";
      for (int i = 0; i < redeclared.length; i++) {
        body[i + 3] = "  @Override @GetExchange(\"/{id}\") " + redeclared[i];
      }
      body[body.length - 1] = "}";
      return source("ChildApi", body);
    }

    private static Compilation compileWith(JavaFileObject... sources) {
      JavaFileObject[] all = new JavaFileObject[sources.length + 4];
      System.arraycopy(sources, 0, all, 0, sources.length);
      all[sources.length] = USER_DTO;
      all[sources.length + 1] = USER_ERROR;
      all[sources.length + 2] = API_ERR;
      all[sources.length + 3] = NOT_FOUND;
      return compile(all);
    }

    private static Map<String, String> generatedSources(Compilation compilation) {
      return compilation.generatedSourceFiles().stream()
          .collect(Collectors.toMap(JavaFileObject::getName, HkjHttpClientProcessorTest::contents));
    }

    /**
     * Where a base's type variable can stand, with the method the client would otherwise redeclare
     * in its place, its type arguments substituted by hand.
     */
    enum Position {
      ERROR_TYPE(
          "the error type",
          "<E>",
          "EitherPath<E, UserDto> get(@PathVariable String id);",
          "ChildApi extends Repo<UserError>",
          "EitherPath<UserError, UserDto> get(@PathVariable String id);"),
      SUCCESS_TYPE(
          "the success type",
          "<T>",
          "EitherPath<UserError, T> get(@PathVariable String id);",
          "ChildApi extends Repo<UserDto>",
          "EitherPath<UserError, UserDto> get(@PathVariable String id);"),
      PARAMETER_TYPE(
          "a parameter type",
          "<ID>",
          "EitherPath<UserError, UserDto> get(@PathVariable ID id);",
          "ChildApi extends Repo<String>",
          "EitherPath<UserError, UserDto> get(@PathVariable String id);"),
      RETURN_TYPE(
          "the whole return type",
          "<R>",
          "R get(@PathVariable String id);",
          "ChildApi extends Repo<EitherPath<UserError, UserDto>>",
          "EitherPath<UserError, UserDto> get(@PathVariable String id);"),
      NESTED(
          "an argument of the success type",
          "<T>",
          "EitherPath<UserError, List<T>> list();",
          "ChildApi extends Repo<UserDto>",
          "EitherPath<UserError, List<UserDto>> list();"),
      VTASK(
          "both sides of a VTaskPath's Either",
          "<E, T>",
          "VTaskPath<Either<E, T>> load(@PathVariable String id);",
          "ChildApi extends Repo<UserError, UserDto>",
          "VTaskPath<Either<UserError, UserDto>> load(@PathVariable String id);"),
      MAYBE(
          "a MaybePath's value",
          "<T>",
          "MaybePath<T> find(@PathVariable String id);",
          "ChildApi extends Repo<UserDto>",
          "MaybePath<UserDto> find(@PathVariable String id);"),
      UNIT(
          "a success type bound to Unit, whose body is ignored",
          "<T>",
          "EitherPath<UserError, T> delete(@PathVariable String id);",
          "ChildApi extends Repo<Unit>",
          "EitherPath<UserError, Unit> delete(@PathVariable String id);"),
      ON_STATUS(
          "an error type an @OnStatus override narrows",
          "<E>",
          "@OnStatus(value = 404, error = NotFound.class)"
              + " EitherPath<E, UserDto> get(@PathVariable String id);",
          "ChildApi extends Repo<ApiErr>",
          "@OnStatus(value = 404, error = NotFound.class)"
              + " EitherPath<ApiErr, UserDto> get(@PathVariable String id);"),
      ANNOTATED_USE(
          "a use of the variable the base annotates",
          "<T>",
          "EitherPath<UserError, @Nullable T> get(@PathVariable String id, @Nullable T fallback);",
          "ChildApi extends Repo<UserDto>",
          "EitherPath<UserError, @Nullable UserDto> get("
              + "@PathVariable String id, @Nullable UserDto fallback);"),
      ANNOTATED_ARGUMENT(
          "a type argument the client annotates",
          "<T>",
          "EitherPath<UserError, T> get(@PathVariable String id);",
          "ChildApi extends Repo<@Nullable UserDto>",
          "EitherPath<UserError, @Nullable UserDto> get(@PathVariable String id);"),
      AGGREGATE_BINDER(
          "a parameter bound to a Map, which stays unnamed",
          "<P>",
          "EitherPath<UserError, UserDto> search(@RequestParam P filters);",
          "ChildApi extends Repo<Map<String, String>>",
          "EitherPath<UserError, UserDto> search(@RequestParam Map<String, String> filters);"),
      GENERIC_CLIENT(
          "a type variable of a generic client",
          "<T>",
          "EitherPath<UserError, T> get(@PathVariable String id);",
          "ChildApi<X> extends Repo<X>",
          "EitherPath<UserError, X> get(@PathVariable String id);"),
      METHOD_TYPE_VARIABLE(
          "beside a type variable of the method's own",
          "<T>",
          "<X> EitherPath<UserError, X> find(@RequestParam T example);",
          "ChildApi extends Repo<UserDto>",
          "<X> EitherPath<UserError, X> find(@RequestParam UserDto example);"),
      METHOD_TYPE_VARIABLE_BOUND(
          "inside the bound of a type variable of the method's own",
          "<T>",
          "<X extends T> EitherPath<UserError, X> find(@RequestParam X example);",
          "ChildApi extends Repo<UserDto>",
          "<X extends UserDto> EitherPath<UserError, X> find(@RequestParam X example);"),
      INTERFACE_BOUNDS(
          "inside a bound of interfaces alone, which javac rebuilds with Object in front",
          "<T>",
          "<X extends Comparable<@Nullable T> & java.io.Serializable>"
              + " EitherPath<UserError, X> find(@RequestParam X example);",
          "ChildApi extends Repo<UserDto>",
          "<X extends Comparable<@Nullable UserDto> & java.io.Serializable>"
              + " EitherPath<UserError, X> find(@RequestParam X example);"),
      INTERFACE_BOUND_MAP(
          "a parameter bounded by a Map and an interface, which stays unnamed",
          "<T>",
          "<P extends Map<String, T> & java.io.Serializable>"
              + " EitherPath<UserError, UserDto> search(@RequestParam P filters);",
          "ChildApi extends Repo<String>",
          "<P extends Map<String, String> & java.io.Serializable>"
              + " EitherPath<UserError, UserDto> search(@RequestParam P filters);"),
      UNUSED_HIDDEN_NAME(
          "beside a type variable of the method's own that hides a name the signature never uses",
          "<T>",
          "<X> EitherPath<UserError, X> find(@RequestParam String query);",
          "ChildApi<X> extends Repo<X>",
          "<X> EitherPath<UserError, X> find(@RequestParam String query);");

      private final String description;
      private final String typeParameters;
      private final String inherited;
      private final String client;
      private final String redeclared;

      Position(
          String description,
          String typeParameters,
          String inherited,
          String client,
          String redeclared) {
        this.description = description;
        this.typeParameters = typeParameters;
        this.inherited = inherited;
        this.client = client;
        this.redeclared = redeclared;
      }

      @Override
      public String toString() {
        return description;
      }
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(Position.class)
    @DisplayName("generates the client that redeclaring each method with the arguments would")
    void sameAsRedeclaring(Position position) {
      JavaFileObject repo = base("Repo" + position.typeParameters, position.inherited);
      Compilation inherited = compileWith(repo, client(position.client));
      Compilation redeclared = compileWith(repo, client(position.client, position.redeclared));

      // Each is compiled with its generated sources, so either failing to build fails here.
      assertThat(inherited).succeeded();
      assertThat(redeclared).succeeded();
      Assertions.assertThat(generatedSources(inherited))
          .isNotEmpty()
          .isEqualTo(generatedSources(redeclared));
    }

    @Test
    @DisplayName("an error type a generic client leaves a type variable is refused")
    void errorTypeLeftAVariableIsRefused() {
      JavaFileObject child = client("ChildApi<E> extends Repo<E>");
      Compilation compilation =
          compileWith(
              base("Repo<E>", "EitherPath<E, UserDto> get(@PathVariable String id);"), child);

      assertThat(compilation)
          .hadErrorContaining(
              "'get', inherited from 'Repo': @HkjHttpClient error type cannot be a type variable")
          .inFile(child);
      assertThat(compilation).hadErrorCount(1);
    }

    @Test
    @DisplayName("an error type the client binds to Void is refused, naming Unit")
    void errorTypeBoundToVoidIsRefused() {
      JavaFileObject child = client("ChildApi extends Repo<Void>");
      Compilation compilation =
          compileWith(
              base("Repo<E>", "EitherPath<E, UserDto> get(@PathVariable String id);"), child);

      assertThat(compilation)
          .hadErrorContaining(
              "'get', inherited from 'Repo': @HkjHttpClient error type Void cannot hold a value")
          .inFile(child);
      assertThat(compilation).hadErrorCount(1);
    }

    @Test
    @DisplayName("an @OnStatus override is checked against the error type the client binds")
    void overrideCheckedAgainstTheBoundErrorType() {
      JavaFileObject child = client("ChildApi extends Repo<UserError>");
      Compilation compilation =
          compileWith(
              base(
                  "Repo<E>",
                  "@OnStatus(value = 404, error = NotFound.class)"
                      + " EitherPath<E, UserDto> get(@PathVariable String id);"),
              child);

      assertThat(compilation)
          .hadErrorContaining(
              "'get', inherited from 'Repo': @OnStatus error type com.example.NotFound is not"
                  + " assignable to the method's error type com.example.UserError.")
          .inFile(child);
      assertThat(compilation).hadErrorCount(1);
    }

    @Test
    @DisplayName("a variable an interface in between binds keeps what that clause writes")
    void intermediateClauseKeepsItsAnnotation() {
      // Substitution drops the annotation Mid writes on its use of M; the walk follows Repo's T to
      // Mid's clause, and Mid's M to the client's, to put it back.
      Compilation compilation =
          compileWith(
              base("Repo<E, T>", "EitherPath<E, T> get(@PathVariable String id);"),
              source(
                  "Mid", "public interface Mid<M> extends Repo<UserError, List<@Nullable M>> {}"),
              client("ChildApi extends Mid<UserDto>"));

      assertThat(compilation).succeeded();
      Assertions.assertThat(
              contents(compilation.generatedSourceFile("com.example.ChildApiClient").get()))
          .contains("EitherPath<UserError, List<@Nullable UserDto>> get(String id)");
    }

    @ParameterizedTest(name = "Mid<M> extends Repo<UserError, {0}>")
    @CsvSource(
        delimiter = '|',
        textBlock =
            """
            M              | @Nullable UserDto
            List<M>        | List<@Nullable UserDto>
            Map<String, M> | Map<String, @Nullable UserDto>
            """)
    @DisplayName("an argument the client annotates is kept through an interface in between")
    void annotatedArgumentThroughAnIntermediateClause(String bound, String success) {
      Compilation compilation =
          compileWith(
              base("Repo<E, T>", "EitherPath<E, T> get(@PathVariable String id);"),
              source("Mid", "public interface Mid<M> extends Repo<UserError, " + bound + "> {}"),
              client("ChildApi extends Mid<@Nullable UserDto>"));

      assertThat(compilation).succeeded();
      Assertions.assertThat(
              contents(compilation.generatedSourceFile("com.example.ChildApiClient").get()))
          .contains("EitherPath<UserError, " + success + "> get(String id)");
    }

    @ParameterizedTest(name = "ChildApi extends {0}")
    @CsvSource(
        delimiter = '|',
        textBlock =
            """
            Mid<List<? extends Object>>, Repo<UserError, List<?>>
            Repo<UserError, List<? extends Object>>, Mid<List<?>>
            """)
    @DisplayName("two clauses may write one argument with and without its parameter's bound")
    void aWildcardWrittenTwoWaysIsOneArgument(String clauses) {
      Compilation compilation =
          compileWith(
              base("Repo<E, T>", "EitherPath<E, T> get(@PathVariable String id);"),
              source("Mid", "public interface Mid<M> extends Repo<UserError, M> {}"),
              client("ChildApi extends " + clauses));

      assertThat(compilation).succeeded();
    }

    @Test
    @DisplayName("a raw base's method that names none of its type variables is read as declared")
    void rawBaseMethodWithoutVariables() {
      // javac reads a member reached through a raw type erased, the types the declaration writes
      // out in full included; the declaration itself is what the client means.
      Compilation compilation =
          compileWith(
              base("Repo<T>", "EitherPath<UserError, UserDto> get(@PathVariable String id);"),
              client("ChildApi extends Repo"));

      assertThat(compilation).succeeded();
      Assertions.assertThat(
              contents(compilation.generatedSourceFile("com.example.ChildApiClient").get()))
          .contains("EitherPath<UserError, UserDto> get(String id)");
    }

    @Test
    @DisplayName("a raw base's method that names a type variable is refused, naming the raw type")
    void rawBaseMethodWithAVariableIsRefused() {
      JavaFileObject child = client("ChildApi extends Mid");
      Compilation compilation =
          compileWith(
              base("Repo<T>", "EitherPath<UserError, T> get(@PathVariable String id);"),
              source("Mid", "public interface Mid<M> extends Repo<M> {}"),
              child);

      // The client gave Repo nothing to bind because it named Mid raw, so Mid is the clause to fix.
      assertThat(compilation)
          .hadErrorContaining(
              "'get', inherited from 'Repo': @HkjHttpClient reads this method through the raw type"
                  + " Mid, named in ChildApi's extends clause, which leaves Repo's type variable T"
                  + " unbound. Give Mid its type arguments there, or redeclare 'get' on ChildApi.")
          .inFile(child);
      assertThat(compilation).hadErrorCount(1);
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(
        strings = {
          "EitherPath<UserError, UserDto> find(@RequestParam List<String> ids);",
          "<X> EitherPath<UserError, X> find(@RequestParam String query);"
        })
    @DisplayName("a raw base's method whose signature needs its erasure is refused")
    void rawBaseMethodErasedIsRefused(String method) {
      // javac reads the member as find(List) or find(String) returning a bare EitherPath, and the
      // declaration, restated, overrides neither.
      JavaFileObject child = client("ChildApi extends Repo");
      Compilation compilation = compileWith(base("Repo<T>", method), child);

      assertThat(compilation)
          .hadErrorContaining(
              "'find', inherited from 'Repo': @HkjHttpClient reads this method through the raw"
                  + " type Repo, named in ChildApi's extends clause, which erases its signature, so"
                  + " the generated client could not override it. Give Repo its type arguments"
                  + " there, or redeclare 'find' on ChildApi.")
          .inFile(child);
      assertThat(compilation).hadErrorCount(1);
    }

    @Test
    @DisplayName("a non-generic base reached through a raw interface keeps its types")
    void nonGenericBaseThroughARawInterfaceKeepsItsTypes() {
      // javac erases only the members of the interface named raw and those it declares generic.
      Compilation compilation =
          compileWith(
              base(
                  "Lookup", "EitherPath<UserError, UserDto> find(@RequestParam List<String> ids);"),
              source("Mid", "public interface Mid<M> extends Lookup {}"),
              client("ChildApi extends Mid"));

      assertThat(compilation).succeeded();
    }

    @Test
    @DisplayName("a raw interface erases a generic base past a non-generic one too, as javac does")
    void rawInterfaceErasesPastANonGenericOne() {
      // The JLS gives a raw type's supertypes as their erasures, which leaves Fixed as it is and
      // Repo<UserDto> bound. javac erases on through Fixed, and reads get() as returning a bare
      // MaybePath, so the client is refused as for any raw read.
      JavaFileObject child = client("ChildApi extends Mid");
      Compilation compilation =
          compileWith(
              base("Repo<T>", "MaybePath<T> get(@PathVariable String id);"),
              source("Fixed", "public interface Fixed extends Repo<UserDto> {}"),
              source("Mid", "public interface Mid<M> extends Fixed {}"),
              child);

      assertThat(compilation)
          .hadErrorContaining(
              "'get', inherited from 'Repo': @HkjHttpClient reads this method through the raw type"
                  + " Mid, named in ChildApi's extends clause, which leaves Repo's type variable T"
                  + " unbound.")
          .inFile(child);
      assertThat(compilation).hadErrorCount(1);
    }

    @Test
    @DisplayName("a base's Map bound reached through another of the method's variables is unnamed")
    void chainedMapBoundStaysAnAggregateBinder() {
      // Under substitution javac rebuilds P's bound with Object in front, which erases to Object;
      // read through Q, it once took Q for a single value and named it.
      Compilation compilation =
          compileWith(
              base(
                  "Repo<T>",
                  "<P extends Map<String, T> & java.io.Serializable, Q extends P>"
                      + " EitherPath<UserError, UserDto> find(@RequestParam Q filters);"),
              client("ChildApi extends Repo<String>"));

      assertThat(compilation).succeeded();
      Assertions.assertThat(
              contents(compilation.generatedSourceFile("com.example.ChildApiHttpExchange").get()))
          .contains("@RequestParam Q filters")
          .doesNotContain("\"filters\"");
    }

    @Test
    @DisplayName("an inner class of a parameterised type is not a concrete error type")
    void innerClassOfAParameterisedTypeIsRefused() {
      // Outer.Problem.class names the raw Outer's Problem, so the decoder could not be typed to it.
      JavaFileObject outer = source("Outer", "public class Outer<O> { public class Problem {} }");
      Compilation bound =
          compileWith(
              outer,
              base("Repo<E>", "EitherPath<E, UserDto> get(@PathVariable String id);"),
              client("ChildApi extends Repo<Outer<String>.Problem>"));
      Compilation written =
          compileWith(
              outer,
              source(
                  "ChildApi",
                  "@HttpExchange(\"/users\")",
                  "@HkjHttpClient",
                  "public interface ChildApi {",
                  "  @GetExchange(\"/{id}\")",
                  "  EitherPath<Outer<String>.Problem, UserDto> get(@PathVariable String id);",
                  "}"));

      for (Compilation compilation : List.of(bound, written)) {
        assertThat(compilation)
            .hadErrorContaining(
                "@HkjHttpClient error type must be a concrete, non-generic class (so the decoder"
                    + " can bind it with E.class); found: com.example.Outer<java.lang.String>.Problem");
        assertThat(compilation).hadErrorCount(1);
      }
    }

    @Test
    @DisplayName("an inner class of a type that is not parameterised is a concrete error type")
    void innerClassOfAPlainTypeGenerates() {
      Compilation compilation =
          compileWith(
              source("Plain", "public class Plain { public class Problem {} }"),
              base("Repo<E>", "EitherPath<E, UserDto> get(@PathVariable String id);"),
              client("ChildApi extends Repo<Plain.Problem>"));

      assertThat(compilation).succeeded();
    }

    @Test
    @DisplayName(
        "an annotation whose arguments the client cannot name is left off, and others kept")
    void annotationArgumentsTheClientCannotNameAreLeftOff() {
      // The client is written into com.example, where a class or an enum package-private to
      // com.example.base cannot be named, though the annotations naming them can.
      Compilation compilation =
          compileWith(
              inBase(
                  "Tag",
                  "@Target(ElementType.TYPE_USE)",
                  "public @interface Tag {",
                  "  Class<?> value();",
                  "  Level level() default Level.LOW;",
                  "}"),
              inBase(
                  "Mark",
                  "@Target(ElementType.TYPE_USE)",
                  "public @interface Mark { Kind value(); }"),
              inBase(
                  "Wrap",
                  "@Target(ElementType.TYPE_USE)",
                  "public @interface Wrap { Tag value(); }"),
              inBase("Level", "public enum Level { LOW, HIGH }"),
              inBase("Kind", "enum Kind { SECRET }"),
              inBase("Internal", "class Internal {}"),
              inBase("Shown", "public class Shown {}"),
              inBase(
                  "Repo",
                  "public interface Repo<T> {",
                  "  @GetExchange(\"/{id}\") MaybePath<T> get(@PathVariable String id);",
                  "}"),
              inBase(
                  "Lookup",
                  "public interface Lookup extends Repo<@Tag(Internal.class) String> {",
                  "  @GetExchange(\"/kinds/{id}\")",
                  "  MaybePath<@Mark(Kind.SECRET) String> kind(@PathVariable String id);",
                  "  @GetExchange(\"/arrays/{id}\")",
                  "  MaybePath<@Tag(Internal[].class) String> array(@PathVariable String id);",
                  "  @GetExchange(\"/wrapped/{id}\")",
                  "  MaybePath<@Wrap(@Tag(Internal.class)) String> wrapped(@PathVariable String id);",
                  "  @GetExchange(\"/shown/{id}\")",
                  "  MaybePath<@Tag(value = Shown.class, level = Level.HIGH) String> shown(",
                  "      @PathVariable String id);",
                  "}"),
              source(
                  "ChildApi",
                  "@HttpExchange(\"/users\")",
                  "@HkjHttpClient",
                  "public interface ChildApi extends com.example.base.Lookup {}"));

      assertThat(compilation).succeeded();
      Assertions.assertThat(
              contents(compilation.generatedSourceFile("com.example.ChildApiClient").get()))
          .contains("MaybePath<String> get(String id)")
          .contains("MaybePath<String> kind(String id)")
          .contains("MaybePath<String> array(String id)")
          .contains("MaybePath<String> wrapped(String id)")
          .contains("MaybePath<@Tag(value = Shown.class, level = Level.HIGH) String> shown(");
    }

    /** A source in {@code com.example.base}, a package the client is not written into. */
    private static JavaFileObject inBase(String simpleName, String... body) {
      return JavaFileObjects.forSourceLines(
          "com.example.base." + simpleName,
          Stream.concat(
                  Stream.of(
                      "package com.example.base;",
                      "import java.lang.annotation.ElementType;",
                      "import java.lang.annotation.Target;",
                      "import org.higherkindedj.hkt.effect.MaybePath;",
                      "import org.springframework.web.bind.annotation.PathVariable;",
                      "import org.springframework.web.service.annotation.GetExchange;"),
                  Stream.of(body))
              .toList());
    }

    @Test
    @DisplayName("a raw type argument is an unsupported return type, not a raw read")
    void rawTypeArgumentIsUnsupported() {
      JavaFileObject child = client("ChildApi extends Repo<EitherPath>");
      Compilation compilation =
          compileWith(base("Repo<R>", "R get(@PathVariable String id);"), child);

      assertThat(compilation)
          .hadErrorContaining(
              "'get', inherited from 'Repo': Unsupported @HkjHttpClient return type.")
          .inFile(child);
      assertThat(compilation).hadErrorCount(1);
    }

    @Test
    @DisplayName(
        "a type variable of the method's own that hides one the signature needs is refused")
    void hiddenClientVariableIsRefused() {
      // Restated, find(T) becomes <X> find(X), where X has come to mean the method's.
      JavaFileObject child = client("ChildApi<X> extends Repo<X>");
      Compilation compilation =
          compileWith(
              base("Repo<T>", "<X> EitherPath<UserError, X> find(@RequestParam T example);"),
              child);

      assertThat(compilation)
          .hadErrorContaining(
              "'find', inherited from 'Repo': @HkjHttpClient cannot restate this method: its type"
                  + " parameter X hides ChildApi's X, which the method's signature names once the"
                  + " type arguments ChildApi gives Repo are in place. Rename ChildApi's type"
                  + " parameter X, or the method's.")
          .inFile(child);
      assertThat(compilation).hadErrorCount(1);
    }

    @Test
    @DisplayName("a client that gives a generic client its type arguments gets a bean")
    void clientOfAGenericClientGetsABean() {
      Compilation compilation =
          compileWith(
              source(
                  "Repo",
                  "@HttpExchange(\"/items\")",
                  "@HkjHttpClient",
                  "public interface Repo<T> {",
                  "  @GetExchange(\"/{id}\") EitherPath<UserError, T> get(@PathVariable String id);",
                  "}"),
              client("ChildApi extends Repo<UserDto>"));

      assertThat(compilation).succeeded();
      // The generic client itself stays codegen-only.
      Assertions.assertThat(generatedSources(compilation).keySet())
          .anyMatch(name -> name.endsWith("/ChildApiClientConfiguration.java"))
          .noneMatch(name -> name.endsWith("/RepoClientConfiguration.java"));
    }

    @Test
    @DisplayName(
        "two methods the client's type arguments make one, mapped differently, are refused")
    void methodsMadeOneButMappedDifferentlyAreRefused() {
      // Erased, get(A) and get(B) are get(Number) and get(Comparable); as the client has them, both
      // are get(Integer), and the client implements that once.
      JavaFileObject child = client("ChildApi extends Repo<Integer, Integer>");
      Compilation compilation =
          compileWith(
              source(
                  "Repo",
                  "public interface Repo<A extends Number, B extends Comparable<B>> {",
                  "  @GetExchange(\"/a/{id}\")"
                      + " EitherPath<UserError, UserDto> get(@PathVariable A id);",
                  "  @GetExchange(\"/b/{id}\")"
                      + " EitherPath<UserError, UserDto> get(@PathVariable B id);",
                  "}"),
              child);

      assertThat(compilation)
          .hadErrorContaining("@HkjHttpClient implements 'get' once for two methods ChildApi")
          .inFile(child);
      Assertions.assertThat(compilation.errors())
          .singleElement()
          .satisfies(
              error ->
                  Assertions.assertThat(error.getMessage(null))
                      .contains("Repo.get(A)")
                      .contains("Repo.get(B)"));
    }

    @Test
    @DisplayName("a method bounded by interfaces alone, inherited twice alike, is generated once")
    void interfaceBoundDiamondOnceSubstituted() {
      // Substituted, X's bound is rebuilt with Object in front, which must not make the two
      // declarations erase apart.
      Compilation compilation =
          compileWith(
              base(
                  "Repo<T>",
                  "<X extends Comparable<T> & java.io.Serializable>"
                      + " EitherPath<UserError, X> find(@RequestParam X example);"),
              base(
                  "Lookup",
                  "<X extends Comparable<UserDto> & java.io.Serializable>"
                      + " EitherPath<UserError, X> find(@RequestParam X example);"),
              client("ChildApi extends Repo<UserDto>, Lookup"));

      assertThat(compilation).succeeded();
      Assertions.assertThat(
              contents(compilation.generatedSourceFile("com.example.ChildApiHttpExchange").get()))
          .containsOnlyOnce(" find(");
    }

    @Test
    @DisplayName("a method two bases declare alike once substituted is generated once")
    void diamondOnceSubstituted() {
      // Read as declared, the two erase to get(Object) and get(String), and would both be kept.
      Compilation compilation =
          compileWith(
              base("Repo<ID>", "EitherPath<UserError, UserDto> get(@PathVariable ID id);"),
              base("Lookup", "EitherPath<UserError, UserDto> get(@PathVariable String id);"),
              client("ChildApi extends Repo<String>, Lookup"));

      assertThat(compilation).succeeded();
      Assertions.assertThat(
              contents(compilation.generatedSourceFile("com.example.ChildApiHttpExchange").get()))
          .containsOnlyOnce(" get(");
    }
  }

  @Nested
  @DisplayName("handles parameter names that shadow generated fields")
  class ParameterNameShadowing {

    @Test
    @DisplayName("a parameter named http or decoderFactory does not shadow the facade fields")
    void shadowingParams() {
      Compilation compilation =
          compile(
              userApi(
                  "  @GetExchange(\"/{http}\")",
                  "  EitherPath<UserError, UserDto> a(@PathVariable String http);",
                  "  @GetExchange(\"/df/{decoderFactory}\")",
                  "  EitherPath<UserError, UserDto> b(@PathVariable String decoderFactory);"),
              USER_DTO,
              USER_ERROR);

      assertThat(compilation).succeeded();
      assertThat(compilation)
          .generatedSourceFile("com.example.UserApiClient")
          .contentsAsUtf8String()
          .contains("this.http.a(http)");
    }
  }

  @Nested
  @DisplayName("naming and determinism")
  class Conventions {

    @Test
    @DisplayName("derives the group name with JavaBeans rules (leading acronym unchanged)")
    void acronymGroupName() {
      Compilation compilation =
          compile(
              JavaFileObjects.forSourceLines(
                  "com.example.URLClientApi",
                  "package com.example;",
                  "import org.higherkindedj.hkt.effect.EitherPath;",
                  "import org.higherkindedj.spring.client.HkjHttpClient;",
                  "import org.springframework.web.bind.annotation.PathVariable;",
                  "import org.springframework.web.service.annotation.GetExchange;",
                  "import org.springframework.web.service.annotation.HttpExchange;",
                  "@HttpExchange(\"/x\")",
                  "@HkjHttpClient",
                  "public interface URLClientApi {",
                  "  @GetExchange(\"/{id}\")",
                  "  EitherPath<UserError, UserDto> get(@PathVariable String id);",
                  "}"),
              USER_DTO,
              USER_ERROR);

      assertThat(compilation).succeeded();
      assertThat(compilation)
          .generatedSourceFile("com.example.URLClientApiClientConfiguration")
          .contentsAsUtf8String()
          .contains("group = \"URLClientApi\"");
    }

    @Test
    @DisplayName("generates methods in a deterministic (sorted) order")
    void deterministicMethodOrder() {
      Compilation compilation =
          compile(
              userApi(
                  "  @GetExchange(\"/z/{id}\")",
                  "  EitherPath<UserError, UserDto> zulu(@PathVariable String id);",
                  "  @GetExchange(\"/a/{id}\")",
                  "  EitherPath<UserError, UserDto> alpha(@PathVariable String id);"),
              USER_DTO,
              USER_ERROR);

      assertThat(compilation).succeeded();
      // Sorted by erased signature: alpha(...) before zulu(...) regardless of declaration order.
      assertThat(compilation)
          .generatedSourceFile("com.example.UserApiHttpExchange")
          .contentsAsUtf8String()
          .containsMatch("(?s)\\balpha\\b.*\\bzulu\\b");
    }
  }

  @Nested
  @DisplayName("restates a deprecated method or type with its warning suppressed")
  class DeprecatedSignatureSuppression {

    @ParameterizedTest(name = "{0}")
    @EnumSource(DeprecatedSignatures.Shape.class)
    @DisplayName("each compiles under every lint and -Werror, the base alongside")
    void compilesCleanWithTheBaseAlongside(DeprecatedSignatures.Shape shape) {
      assertCompiledCleanWithTheBaseAlongside(shape);
    }
  }

  @Nested
  @DisplayName("restates a varargs parameter or a raw type in the client's shape, with no warning")
  class VarargsAndRawSignatureRestating {

    @ParameterizedTest(name = "{0}")
    @EnumSource(VarargsAndRawSignatures.Shape.class)
    @DisplayName("each compiles under every lint and -Werror, the base alongside")
    void compilesCleanWithTheBaseAlongside(VarargsAndRawSignatures.Shape shape) {
      assertCompiledCleanWithTheBaseAlongside(shape);
    }
  }

  /** Compiles the row's base module and the client together. */
  private static void assertCompiledCleanWithTheBaseAlongside(RestatedSignature row) {
    Compilation compilation =
        javac()
            .withProcessors(new HkjHttpClientProcessor())
            .withOptions(RestatedSignature.LINT)
            .compile(Stream.concat(row.baseSources().stream(), Stream.of(row.client())).toList());

    RestatedSignature.assertCompiledClean(row, compilation);
  }

  @Nested
  @DisplayName("keeps the type-use annotations the author wrote")
  class TypeUseAnnotations {

    /**
     * A client is generated into the annotated interface's own package, which the consumer is free
     * to mark {@code @NullMarked}. Inside one an unannotated type means non-null, so a dropped
     * {@code @Nullable} does not leave the facade's contract unstated - it states the opposite of
     * the interface the facade exists to mirror.
     */
    private final Compilation compilation =
        compile(
            JavaFileObjects.forSourceLines(
                "com.example.NullableApi",
                "package com.example;",
                "import org.higherkindedj.hkt.effect.EitherPath;",
                "import org.higherkindedj.spring.client.HkjHttpClient;",
                "import org.jspecify.annotations.Nullable;",
                "import org.springframework.web.bind.annotation.PathVariable;",
                "import org.springframework.web.service.annotation.GetExchange;",
                "import org.springframework.web.service.annotation.HttpExchange;",
                "@HttpExchange(\"/users\")",
                "@HkjHttpClient",
                "public interface NullableApi {",
                "  @GetExchange(\"/{id}\")",
                "  EitherPath<UserError, @Nullable UserDto> get(",
                "      @PathVariable String id, @Nullable String trace);",
                "}"),
            USER_DTO,
            USER_ERROR);

    @Test
    @DisplayName("the native interface keeps it in the success type it unwraps to")
    void nativeInterfaceKeepsIt() {
      assertThat(compilation).succeeded();
      assertThat(compilation)
          .generatedSourceFile("com.example.NullableApiHttpExchange")
          .contentsAsUtf8String()
          .contains("ResponseEntity<@Nullable UserDto> get(");
    }

    @Test
    @DisplayName("an annotation that fits a parameter and its type is written once")
    void parameterAndTypeAnnotationWrittenOnce() {
      Compilation both =
          compile(
              JavaFileObjects.forSourceLines(
                  "com.example.Both",
                  "package com.example;",
                  "import java.lang.annotation.ElementType;",
                  "import java.lang.annotation.Target;",
                  "@Target({ElementType.PARAMETER, ElementType.TYPE_USE})",
                  "public @interface Both {}"),
              JavaFileObjects.forSourceLines(
                  "com.example.BothApi",
                  "package com.example;",
                  "import org.higherkindedj.hkt.effect.EitherPath;",
                  "import org.higherkindedj.spring.client.HkjHttpClient;",
                  "import org.springframework.web.bind.annotation.PathVariable;",
                  "import org.springframework.web.bind.annotation.RequestParam;",
                  "import org.springframework.web.service.annotation.GetExchange;",
                  "import org.springframework.web.service.annotation.HttpExchange;",
                  "@HttpExchange(\"/users\")",
                  "@HkjHttpClient",
                  "public interface BothApi {",
                  "  @GetExchange(\"/{id}\")",
                  "  EitherPath<UserError, UserDto> get(",
                  "      @Both @PathVariable String id, @Both @RequestParam String[] tags);",
                  "}"),
              USER_DTO,
              USER_ERROR);

      // javac reads @Both on a parameter as an annotation of the parameter and of its type at
      // once, so copying it from both would repeat an annotation that is not repeatable.
      assertThat(both).succeeded();
      assertThat(both)
          .generatedSourceFile("com.example.BothApiHttpExchange")
          .contentsAsUtf8String()
          .contains("@Both @PathVariable(\"id\") String id");
      assertThat(both)
          .generatedSourceFile("com.example.BothApiHttpExchange")
          .contentsAsUtf8String()
          .contains("@Both @RequestParam(\"tags\") String[] tags");
    }

    @Test
    @DisplayName("a deprecated one, which the type's name leaves off, stays on the parameter")
    void deprecatedParameterAndTypeAnnotationStaysOnTheParameter() {
      Compilation oldBoth =
          javac()
              .withProcessors(new HkjHttpClientProcessor())
              .withOptions("-Xlint:deprecation")
              .compile(
                  JavaFileObjects.forSourceLines(
                      "com.example.OldBoth",
                      "package com.example;",
                      "import java.lang.annotation.ElementType;",
                      "import java.lang.annotation.Target;",
                      "@Deprecated",
                      "@Target({ElementType.PARAMETER, ElementType.TYPE_USE})",
                      "public @interface OldBoth {}"),
                  JavaFileObjects.forSourceLines(
                      "com.example.OldBothApi",
                      "package com.example;",
                      "import org.higherkindedj.hkt.effect.EitherPath;",
                      "import org.higherkindedj.spring.client.HkjHttpClient;",
                      "import org.springframework.web.bind.annotation.PathVariable;",
                      "import org.springframework.web.service.annotation.GetExchange;",
                      "import org.springframework.web.service.annotation.HttpExchange;",
                      "@HttpExchange(\"/users\")",
                      "@HkjHttpClient",
                      "@SuppressWarnings(\"deprecation\")",
                      "public interface OldBothApi {",
                      "  @GetExchange(\"/{id}\")",
                      "  EitherPath<UserError, UserDto> get(@OldBoth @PathVariable String id);",
                      "}"),
                  USER_DTO,
                  USER_ERROR);

      // TypeNames leaves a deprecated type-use annotation off the type, so the parameter's copy,
      // with its warning suppressed, is the only one, and must stay.
      assertThat(oldBoth).succeededWithoutWarnings();
      assertThat(oldBoth)
          .generatedSourceFile("com.example.OldBothApiHttpExchange")
          .contentsAsUtf8String()
          .contains("@OldBoth");
    }

    @Test
    @DisplayName("on a nested type, it is written once on the parameter")
    void parameterAndTypeAnnotationOnANestedTypeWrittenOnce() {
      Compilation nested =
          compile(
              JavaFileObjects.forSourceLines(
                  "com.example.Both",
                  "package com.example;",
                  "import java.lang.annotation.ElementType;",
                  "import java.lang.annotation.Target;",
                  "@Target({ElementType.PARAMETER, ElementType.TYPE_USE})",
                  "public @interface Both {}"),
              JavaFileObjects.forSourceLines(
                  "com.example.Outer",
                  "package com.example;",
                  "public final class Outer {",
                  "  public record Inner(String name) {}",
                  "}"),
              JavaFileObjects.forSourceLines(
                  "com.example.NestedApi",
                  "package com.example;",
                  "import com.example.Outer.Inner;",
                  "import org.higherkindedj.hkt.effect.EitherPath;",
                  "import org.higherkindedj.spring.client.HkjHttpClient;",
                  "import org.springframework.web.bind.annotation.RequestBody;",
                  "import org.springframework.web.service.annotation.HttpExchange;",
                  "import org.springframework.web.service.annotation.PostExchange;",
                  "@HttpExchange(\"/users\")",
                  "@HkjHttpClient",
                  "public interface NestedApi {",
                  "  @PostExchange",
                  "  EitherPath<UserError, UserDto> create(@Both @RequestBody Inner body);",
                  "  @PostExchange(\"/many\")",
                  "  EitherPath<UserError, UserDto> createMany(@Both @RequestBody Inner[] bodies);",
                  "}"),
              USER_DTO,
              USER_ERROR);

      // The parameter's copy already annotates Outer.Inner, so the type's name leaves it off.
      assertThat(nested).succeededWithoutWarnings();
      assertThat(nested)
          .generatedSourceFile("com.example.NestedApiHttpExchange")
          .contentsAsUtf8String()
          .contains("create(@Both @RequestBody Outer.Inner body)");
      assertThat(nested)
          .generatedSourceFile("com.example.NestedApiHttpExchange")
          .contentsAsUtf8String()
          .contains("createMany(@Both @RequestBody Outer.Inner[] bodies)");
    }

    @Test
    @DisplayName("on an inner class, whose name carries it in front, it is written once")
    void parameterAndTypeAnnotationOnAnInnerClassWrittenOnce() {
      Compilation inner =
          compile(
              JavaFileObjects.forSourceLines(
                  "com.example.Both",
                  "package com.example;",
                  "import java.lang.annotation.ElementType;",
                  "import java.lang.annotation.Target;",
                  "@Target({ElementType.PARAMETER, ElementType.TYPE_USE})",
                  "public @interface Both {}"),
              JavaFileObjects.forSourceLines(
                  "com.example.Order",
                  "package com.example;",
                  "public class Order {",
                  "  public class Line {",
                  "    public class Note {}",
                  "  }",
                  "  public static class Held {",
                  "    public class Part {}",
                  "  }",
                  "}"),
              JavaFileObjects.forSourceLines(
                  "com.example.InnerApi",
                  "package com.example;",
                  "import com.example.Order.Held;",
                  "import org.higherkindedj.hkt.effect.EitherPath;",
                  "import org.higherkindedj.spring.client.HkjHttpClient;",
                  "import org.springframework.web.bind.annotation.RequestBody;",
                  "import org.springframework.web.service.annotation.HttpExchange;",
                  "import org.springframework.web.service.annotation.PostExchange;",
                  "@HttpExchange(\"/orders\")",
                  "@HkjHttpClient",
                  "public interface InnerApi {",
                  "  @PostExchange",
                  "  EitherPath<UserError, UserDto> line(@Both @RequestBody Order.Line line);",
                  "  @PostExchange(\"/many\")",
                  "  EitherPath<UserError, UserDto> lines(@Both @RequestBody Order.Line[] lines);",
                  "  @PostExchange(\"/note\")",
                  "  EitherPath<UserError, UserDto> note(@Both @RequestBody Order.Line.Note note);",
                  "  @PostExchange(\"/part\")",
                  "  EitherPath<UserError, UserDto> part(@RequestBody Order.Held.@Both Part part);",
                  "  @PostExchange(\"/held\")",
                  "  EitherPath<UserError, UserDto> held(@Both @RequestBody Held.Part held);",
                  "}"),
              USER_DTO,
              USER_ERROR);

      // javac puts @Both on Order, the outermost type an inner class is written from, so the name
      // begins with it. Written before the name as well, it would be there twice, and @Both is not
      // repeatable. Each generated file is compiled here, so a second copy fails the build.
      assertThat(inner).succeededWithoutWarnings();
      assertThat(inner)
          .generatedSourceFile("com.example.InnerApiHttpExchange")
          .contentsAsUtf8String()
          .contains("line(@Both @RequestBody Order.Line line)");
      assertThat(inner)
          .generatedSourceFile("com.example.InnerApiHttpExchange")
          .contentsAsUtf8String()
          .contains("note(@Both @RequestBody Order.Line.Note note)");
      assertThat(inner)
          .generatedSourceFile("com.example.InnerApiHttpExchange")
          .contentsAsUtf8String()
          .contains("lines(@Both @RequestBody Order.Line[] lines)");
      // Held is a static nested class, so the parameter's copy already annotates Held and the
      // type's name omits the duplicate @Both on Held.
      assertThat(inner)
          .generatedSourceFile("com.example.InnerApiHttpExchange")
          .contentsAsUtf8String()
          .contains("held(@Both @RequestBody Order.Held.Part held)");
    }

    @Test
    @DisplayName("the facade keeps it in the parameters and the return it mirrors")
    void facadeKeepsIt() {
      assertThat(compilation).succeeded();
      assertThat(compilation)
          .generatedSourceFile("com.example.NullableApiClient")
          .contentsAsUtf8String()
          .contains("EitherPath<UserError, @Nullable UserDto> get(");
      // A facade that narrows a parameter below the interface's rejects a call the interface
      // accepts, so it is not usable everywhere the thing it fronts is.
      assertThat(compilation)
          .generatedSourceFile("com.example.NullableApiClient")
          .contentsAsUtf8String()
          .contains("@Nullable String trace");
    }

    @Test
    @DisplayName("a type-parameter annotation does not leak into a type-argument position")
    void typeParameterAnnotationDoesNotLeak() {
      // The same TypeVariableName declares the client's parameter and is written as the type
      // argument of `NullRepo<T>` in `implements`. `NullRepo<@Marked T>` does not compile, so a
      // declaration annotation has to stay behind.
      Compilation marked =
          compile(
              JavaFileObjects.forSourceLines(
                  "com.example.Marked",
                  "package com.example;",
                  "import java.lang.annotation.ElementType;",
                  "import java.lang.annotation.Target;",
                  "@Target(ElementType.TYPE_PARAMETER)",
                  "public @interface Marked {}"),
              JavaFileObjects.forSourceLines(
                  "com.example.MarkedRepo",
                  "package com.example;",
                  "import org.higherkindedj.hkt.effect.EitherPath;",
                  "import org.higherkindedj.spring.client.HkjHttpClient;",
                  "import org.springframework.web.bind.annotation.PathVariable;",
                  "import org.springframework.web.service.annotation.GetExchange;",
                  "import org.springframework.web.service.annotation.HttpExchange;",
                  "@HttpExchange(\"/items\")",
                  "@HkjHttpClient",
                  "public interface MarkedRepo<@Marked T> {",
                  "  @GetExchange(\"/{id}\")",
                  "  EitherPath<UserError, T> get(@PathVariable String id);",
                  "}"),
              USER_ERROR);

      // The generated sources are compiled in this same run, so a leaked annotation fails here.
      assertThat(marked).succeeded();
      assertThat(marked)
          .generatedSourceFile("com.example.MarkedRepoClient")
          .contentsAsUtf8String()
          .doesNotContain("@Marked");
    }

    @Test
    @DisplayName("a type parameter keeps the annotated Object bound javapoet would strip")
    void typeParameterBoundKeepsIt() {
      Compilation generic =
          compile(
              JavaFileObjects.forSourceLines(
                  "com.example.NullRepo",
                  "package com.example;",
                  "import org.higherkindedj.hkt.effect.EitherPath;",
                  "import org.higherkindedj.spring.client.HkjHttpClient;",
                  "import org.jspecify.annotations.Nullable;",
                  "import org.springframework.web.bind.annotation.PathVariable;",
                  "import org.springframework.web.service.annotation.GetExchange;",
                  "import org.springframework.web.service.annotation.HttpExchange;",
                  "@HttpExchange(\"/items\")",
                  "@HkjHttpClient",
                  "public interface NullRepo<T extends @Nullable Object> {",
                  "  @GetExchange(\"/{id}\")",
                  "  EitherPath<UserError, T> get(@PathVariable String id);",
                  "}"),
              USER_ERROR);

      assertThat(generic).succeeded();
      // Stripped to `<T>`, the client no longer admits the `NullRepo<@Nullable UserDto>` the
      // interface it implements permits.
      assertThat(generic)
          .generatedSourceFile("com.example.NullRepoHttpExchange")
          .contentsAsUtf8String()
          .contains("interface NullRepoHttpExchange<T extends @Nullable Object>");
      assertThat(generic)
          .generatedSourceFile("com.example.NullRepoClient")
          .contentsAsUtf8String()
          .containsMatch("class NullRepoClient<T extends @Nullable Object>");
    }

    @Test
    @DisplayName("a generic client's own method keeps it on a use of the client's type variable")
    void typeVariableUseKeepsIt() {
      // A method read as a member of the interface that declares it still has each type variable
      // substituted, by itself, and javac's substitution drops the annotation on the use.
      Compilation generic =
          compile(
              JavaFileObjects.forSourceLines(
                  "com.example.NullRepo",
                  "package com.example;",
                  "import org.higherkindedj.hkt.effect.EitherPath;",
                  "import org.higherkindedj.spring.client.HkjHttpClient;",
                  "import org.jspecify.annotations.Nullable;",
                  "import org.springframework.web.bind.annotation.PathVariable;",
                  "import org.springframework.web.service.annotation.GetExchange;",
                  "import org.springframework.web.service.annotation.HttpExchange;",
                  "@HttpExchange(\"/items\")",
                  "@HkjHttpClient",
                  "public interface NullRepo<T extends @Nullable Object> {",
                  "  @GetExchange(\"/{id}\")",
                  "  EitherPath<UserError, @Nullable T> get(@PathVariable String id, @Nullable T or);",
                  "}"),
              USER_ERROR);

      assertThat(generic).succeeded();
      assertThat(generic)
          .generatedSourceFile("com.example.NullRepoHttpExchange")
          .contentsAsUtf8String()
          .contains("ResponseEntity<@Nullable T> get(");
      assertThat(generic)
          .generatedSourceFile("com.example.NullRepoClient")
          .contentsAsUtf8String()
          .contains("EitherPath<UserError, @Nullable T> get(String id, @Nullable T or)");
    }
  }

  @Nested
  @DisplayName("supports generic interfaces (codegen-only)")
  class Generics {

    private final Compilation compilation =
        compile(
            JavaFileObjects.forSourceLines(
                "com.example.Repo",
                "package com.example;",
                "import org.higherkindedj.hkt.effect.EitherPath;",
                "import org.higherkindedj.spring.client.HkjHttpClient;",
                "import org.springframework.web.bind.annotation.PathVariable;",
                "import org.springframework.web.service.annotation.GetExchange;",
                "import org.springframework.web.service.annotation.HttpExchange;",
                "@HttpExchange(\"/items\")",
                "@HkjHttpClient",
                "public interface Repo<T> {",
                "  @GetExchange(\"/{id}\")",
                "  EitherPath<UserError, T> get(@PathVariable String id);",
                "}"),
            USER_ERROR);

    @Test
    @DisplayName("native interface and facade carry the type parameter and compile")
    void carriesTypeParameter() {
      assertThat(compilation).succeeded();
      assertThat(compilation)
          .generatedSourceFile("com.example.RepoHttpExchange")
          .contentsAsUtf8String()
          .contains("interface RepoHttpExchange<T>");
      assertThat(compilation)
          .generatedSourceFile("com.example.RepoClient")
          .contentsAsUtf8String()
          .containsMatch("class RepoClient<T> implements Repo<T>");
    }

    @Test
    @DisplayName("no @Configuration is generated for a generic interface")
    void noConfiguration() {
      boolean hasConfig =
          compilation.generatedSourceFiles().stream()
              .anyMatch(f -> f.getName().contains("RepoClientConfiguration"));
      org.assertj.core.api.Assertions.assertThat(hasConfig).isFalse();
    }

    @Test
    @DisplayName("errors when the error type is a type variable")
    void errorTypeAsTypeVariable() {
      Compilation badCompilation =
          compile(
              JavaFileObjects.forSourceLines(
                  "com.example.BadRepo",
                  "package com.example;",
                  "import org.higherkindedj.hkt.effect.EitherPath;",
                  "import org.higherkindedj.spring.client.HkjHttpClient;",
                  "import org.springframework.web.service.annotation.GetExchange;",
                  "import org.springframework.web.service.annotation.HttpExchange;",
                  "@HttpExchange(\"/x\")",
                  "@HkjHttpClient",
                  "public interface BadRepo<E> {",
                  "  @GetExchange(\"/x\")",
                  "  EitherPath<E, UserDto> get();",
                  "}"),
              USER_DTO);

      assertThat(badCompilation).hadErrorContaining("type variable");
    }
  }

  @Nested
  @DisplayName("rejects invalid usage")
  class Validation {

    @Test
    @DisplayName("errors when applied to a class")
    void notAnInterface() {
      Compilation compilation =
          compile(
              JavaFileObjects.forSourceLines(
                  "com.example.NotIface",
                  "package com.example;",
                  "import org.higherkindedj.spring.client.HkjHttpClient;",
                  "@HkjHttpClient public class NotIface {}"));

      assertThat(compilation).hadErrorContaining("interfaces");
    }

    @Test
    @DisplayName("errors on an unsupported return type")
    void unsupportedReturn() {
      Compilation compilation =
          compile(
              userApi("  @GetExchange(\"/x\")", "  String wrong(@PathVariable String id);"),
              USER_DTO,
              USER_ERROR);

      assertThat(compilation).hadErrorContaining("Unsupported");
    }

    @Test
    @DisplayName("points VStreamPath returns at the manual SSE translator")
    void vstreamPathHint() {
      Compilation compilation =
          compile(
              userApi(
                  "  @GetExchange(\"/stream\")",
                  "  org.higherkindedj.hkt.effect.VStreamPath<UserDto> stream();"),
              USER_DTO,
              USER_ERROR);

      assertThat(compilation).hadErrorContaining("HkjClientExchange.vstream");
    }

    @Test
    @DisplayName("errors on an array error type instead of crashing")
    void arrayErrorType() {
      Compilation compilation =
          compile(
              userApi(
                  "  @GetExchange(\"/{id}\")",
                  "  EitherPath<UserError[], UserDto> getUser(@PathVariable String id);"),
              USER_DTO,
              USER_ERROR);

      assertThat(compilation).hadErrorContaining("concrete, non-generic");
    }

    @Test
    @DisplayName("errors on a parameterised error type instead of generating uncompilable code")
    void parameterizedErrorType() {
      Compilation compilation =
          compile(
              userApi(
                  "  @GetExchange(\"/{id}\")",
                  "  EitherPath<java.util.List<UserError>, UserDto> getUser(@PathVariable String id);"),
              USER_DTO,
              USER_ERROR);

      assertThat(compilation).hadErrorContaining("concrete, non-generic");
    }

    @Test
    @DisplayName("errors when VTaskPath does not wrap an Either")
    void vtaskWithoutEither() {
      Compilation compilation =
          compile(
              userApi(
                  "  @GetExchange(\"/x\")", "  VTaskPath<UserDto> wrong(@PathVariable String id);"),
              USER_DTO,
              USER_ERROR);

      assertThat(compilation).hadErrorContaining("Unsupported");
    }
  }
}
