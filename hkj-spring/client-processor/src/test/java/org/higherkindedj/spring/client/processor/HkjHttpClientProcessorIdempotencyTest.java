// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.client.processor;

import static com.google.testing.compile.CompilationSubject.assertThat;
import static com.google.testing.compile.Compiler.javac;

import com.google.testing.compile.Compilation;
import com.google.testing.compile.JavaFileObjects;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.stream.Stream;
import javax.tools.JavaFileObject;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * Which methods of a generated client a retrying copy repeats: each whose HTTP method RFC 9110
 * defines as idempotent, unless {@code @Idempotent} says otherwise, and none the processor cannot
 * read the HTTP method of. Any other is repeated only when its request never left, unless
 * {@code @Idempotent(false)} keeps it out of that too.
 */
@DisplayName("HkjHttpClientProcessor - which methods a retrying client repeats")
class HkjHttpClientProcessorIdempotencyTest {

  private static final List<String> IMPORTS =
      List.of(
          "package com.example;",
          "import java.lang.annotation.Retention;",
          "import java.lang.annotation.RetentionPolicy;",
          "import org.higherkindedj.hkt.Unit;",
          "import org.higherkindedj.hkt.effect.EitherPath;",
          "import org.higherkindedj.hkt.effect.MaybePath;",
          "import org.higherkindedj.hkt.effect.VTaskPath;",
          "import org.higherkindedj.hkt.either.Either;",
          "import org.higherkindedj.spring.client.HkjHttpClient;",
          "import org.higherkindedj.spring.client.Idempotent;",
          "import org.springframework.core.annotation.AliasFor;",
          "import org.springframework.http.HttpMethod;",
          "import org.springframework.web.bind.annotation.PathVariable;",
          "import org.springframework.web.service.annotation.DeleteExchange;",
          "import org.springframework.web.service.annotation.GetExchange;",
          "import org.springframework.web.service.annotation.HttpExchange;",
          "import org.springframework.web.service.annotation.PatchExchange;",
          "import org.springframework.web.service.annotation.PostExchange;",
          "import org.springframework.web.service.annotation.PutExchange;");

  private static final JavaFileObject USER_DTO =
      JavaFileObjects.forSourceLines(
          "com.example.UserDto", "package com.example;", "public record UserDto(String id) {}");

  private static final JavaFileObject USER_ERROR =
      JavaFileObjects.forSourceLines(
          "com.example.UserError",
          "package com.example;",
          "public record UserError(String message) {}");

  private static JavaFileObject source(String simpleName, String... body) {
    return JavaFileObjects.forSourceLines(
        "com.example." + simpleName, Stream.concat(IMPORTS.stream(), Stream.of(body)).toList());
  }

  /** A client {@code UserApi} with the given type-level annotation and methods. */
  private static JavaFileObject userApi(String typeLevel, String... methods) {
    return source(
        "UserApi",
        Stream.of(
                Stream.of(typeLevel, "@HkjHttpClient", "public interface UserApi {"),
                Stream.of(methods),
                Stream.of("}"))
            .flatMap(lines -> lines)
            .toArray(String[]::new));
  }

  private static Compilation compile(JavaFileObject... sources) {
    JavaFileObject[] all =
        Stream.concat(Stream.of(sources), Stream.of(USER_DTO, USER_ERROR))
            .toArray(JavaFileObject[]::new);
    return javac().withProcessors(new HkjHttpClientProcessor()).compile(all);
  }

  private static String facade(Compilation compilation) {
    assertThat(compilation).succeeded();
    try {
      return compilation
          .generatedSourceFile("com.example.UserApiClient")
          .orElseThrow()
          .getCharContent(true)
          .toString();
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  /** Whether the facade sends {@code method}'s exchange through the client's retry. */
  private static boolean repeats(String facade, String method) {
    Assertions.assertThat(facade).contains("() -> this.http." + method + "(");
    return facade.contains("this.retry.repeating(() -> this.http." + method + "(");
  }

  /** Whether the facade has {@code method}'s exchange repeated only when its request never left. */
  private static boolean repeatsUnsent(String facade, String method) {
    return facade.contains("this.retry.repeatingUnsent(() -> this.http." + method + "(");
  }

  @Nested
  @DisplayName("By the HTTP method")
  class ByHttpMethod {

    @ParameterizedTest(name = "{0} is repeated: {1}")
    @CsvSource({
      "GET, true",
      "HEAD, true",
      "OPTIONS, true",
      "TRACE, true",
      "PUT, true",
      "DELETE, true",
      "POST, false",
      "PATCH, false",
      "CONNECT, false",
      // RFC 9110 names methods case-sensitively, and Spring sends this one as written
      "get, false"
    })
    @DisplayName("as RFC 9110 defines idempotency, for a method written on @HttpExchange")
    void asRfc9110Defines(String httpMethod, boolean repeated) {
      String facade =
          facade(
              compile(
                  userApi(
                      "@HttpExchange(\"/users\")",
                      "  @HttpExchange(url = \"/{id}\", method = \"" + httpMethod + "\")",
                      "  EitherPath<UserError, UserDto> call(@PathVariable String id);")));

      Assertions.assertThat(repeats(facade, "call")).isEqualTo(repeated);
      Assertions.assertThat(repeatsUnsent(facade, "call")).isEqualTo(!repeated);
    }

    @Test
    @DisplayName("as Spring's own composed annotations write it")
    void composedBySpring() {
      String facade =
          facade(
              compile(
                  userApi(
                      "@HttpExchange(\"/users\")",
                      "  @GetExchange(\"/{id}\")",
                      "  EitherPath<UserError, UserDto> get(@PathVariable String id);",
                      "  @PutExchange(\"/{id}\")",
                      "  EitherPath<UserError, UserDto> put(@PathVariable String id);",
                      "  @DeleteExchange(\"/{id}\")",
                      "  EitherPath<UserError, Unit> delete(@PathVariable String id);",
                      "  @PostExchange",
                      "  EitherPath<UserError, UserDto> post();",
                      "  @PatchExchange(\"/{id}\")",
                      "  EitherPath<UserError, UserDto> patch(@PathVariable String id);")));

      Assertions.assertThat(repeats(facade, "get")).isTrue();
      Assertions.assertThat(repeats(facade, "put")).isTrue();
      Assertions.assertThat(repeats(facade, "delete")).isTrue();
      Assertions.assertThat(repeats(facade, "post")).isFalse();
      Assertions.assertThat(repeats(facade, "patch")).isFalse();
    }

    @Test
    @DisplayName("for every kind of path a method returns, with its decoder where it has one")
    void everyPathKind() {
      String facade =
          facade(
              compile(
                  userApi(
                      "@HttpExchange(\"/users\")",
                      "  @GetExchange(\"/{id}\")",
                      "  EitherPath<UserError, UserDto> either(@PathVariable String id);",
                      "  @GetExchange(\"/{id}\")",
                      "  VTaskPath<Either<UserError, UserDto>> task(@PathVariable String id);",
                      "  @GetExchange(\"/{id}\")",
                      "  MaybePath<UserDto> maybe(@PathVariable String id);",
                      "  @DeleteExchange(\"/{id}\")",
                      "  VTaskPath<Either<UserError, Unit>> remove(@PathVariable String id);")));

      Assertions.assertThat(facade)
          .contains(
              "HkjClientExchange.either(this.retry.repeating(() -> this.http.either(id), this.eitherDecoder)")
          .contains(
              "HkjClientExchange.eitherVTask(this.retry.repeating(() -> this.http.task(id), this.taskDecoder)")
          .contains("HkjClientExchange.maybe(this.retry.repeating(() -> this.http.maybe(id))")
          .contains(
              "HkjClientExchange.eitherVTaskUnit(this.retry.repeating(() -> this.http.remove(id), this.removeDecoder)");
    }

    @Test
    @DisplayName("from the type-level @HttpExchange where the method's sets none")
    void fromTheTypeLevel() {
      String facade =
          facade(
              compile(
                  userApi(
                      "@HttpExchange(url = \"/users\", method = \"GET\")",
                      "  @HttpExchange(\"/{id}\")",
                      "  EitherPath<UserError, UserDto> inherits(@PathVariable String id);",
                      "  @PostExchange",
                      "  EitherPath<UserError, UserDto> overrides();")));

      Assertions.assertThat(repeats(facade, "inherits")).isTrue();
      Assertions.assertThat(repeats(facade, "overrides")).isFalse();
    }

    @Test
    @DisplayName("from a base's type-level @HttpExchange, which the client takes as Spring would")
    void fromABaseTypeLevel() {
      String facade =
          facade(
              compile(
                  source(
                      "Base",
                      "@HttpExchange(url = \"/users\", method = \"DELETE\")",
                      "public interface Base {}"),
                  source(
                      "UserApi",
                      "@HkjHttpClient",
                      "public interface UserApi extends Base {",
                      "  @HttpExchange(\"/{id}\")",
                      "  EitherPath<UserError, Unit> remove(@PathVariable String id);",
                      "}")));

      Assertions.assertThat(repeats(facade, "remove")).isTrue();
    }

    @Test
    @DisplayName("only when it was never sent where none is written, at either level")
    void noneWritten() {
      String facade =
          facade(
              compile(
                  userApi(
                      "@HttpExchange(\"/users\")",
                      "  @HttpExchange(\"/{id}\")",
                      "  EitherPath<UserError, UserDto> unset(@PathVariable String id);")));

      Assertions.assertThat(repeats(facade, "unset")).isFalse();
      Assertions.assertThat(repeatsUnsent(facade, "unset")).isTrue();
    }

    @Test
    @DisplayName(
        "only when it was never sent for one that takes its HTTP method, as Spring reads a parameter")
    void chosenAtRunTime() {
      String facade =
          facade(
              compile(
                  userApi(
                      "@HttpExchange(\"/users\")",
                      "  @GetExchange(\"/{id}\")",
                      "  EitherPath<UserError, UserDto> bare(HttpMethod method,"
                          + " @PathVariable String id);",
                      "  @GetExchange(\"/{id}\")",
                      "  EitherPath<UserError, UserDto> optional(java.util.Optional<HttpMethod>"
                          + " method, @PathVariable String id);",
                      "  @GetExchange(\"/{id}\")",
                      "  EitherPath<UserError, UserDto> bounded(java.util.Optional<? extends"
                          + " HttpMethod> method, @PathVariable String id);",
                      "  @GetExchange(\"/{id}\")",
                      "  <M extends HttpMethod> EitherPath<UserError, UserDto> variable(M method,"
                          + " @PathVariable String id);",
                      "  @GetExchange(\"/{id}\")",
                      "  EitherPath<UserError, UserDto> unrelated(java.util.Optional<String> tag,"
                          + " @PathVariable String id);")));

      Assertions.assertThat(repeats(facade, "bare")).isFalse();
      Assertions.assertThat(repeats(facade, "optional")).isFalse();
      Assertions.assertThat(repeats(facade, "bounded")).isFalse();
      Assertions.assertThat(repeats(facade, "variable")).isFalse();
      Assertions.assertThat(repeatsUnsent(facade, "bare")).isTrue();
      Assertions.assertThat(repeats(facade, "unrelated")).isTrue();
    }

    @Test
    @DisplayName("from the type level where the method's is blank, as Spring reads it")
    void blankAsUnset() {
      String facade =
          facade(
              compile(
                  userApi(
                      "@HttpExchange(url = \"/users\", method = \"GET\")",
                      "  @HttpExchange(url = \"/{id}\", method = \" \")",
                      "  EitherPath<UserError, UserDto> blank(@PathVariable String id);")));

      Assertions.assertThat(repeats(facade, "blank")).isTrue();
    }
  }

  @Nested
  @DisplayName("Through an annotation of the client's own")
  class ThroughAComposedAnnotation {

    @Test
    @DisplayName("composed from @HttpExchange, as Spring reads it")
    void composedFromHttpExchange() {
      String facade =
          facade(
              compile(
                  source(
                      "Fetch",
                      "@Retention(RetentionPolicy.RUNTIME)",
                      "@HttpExchange(method = \"GET\")",
                      "public @interface Fetch {",
                      "  @AliasFor(annotation = HttpExchange.class)",
                      "  String value() default \"\";",
                      "}"),
                  userApi(
                      "@HttpExchange(\"/users\")",
                      "  @Fetch(\"/{id}\")",
                      "  EitherPath<UserError, UserDto> fetch(@PathVariable String id);")));

      Assertions.assertThat(repeats(facade, "fetch")).isTrue();
    }

    @Test
    @DisplayName("not at all where the annotation declares its own attribute for the HTTP method")
    void redefinedHttpMethod() {
      String facade =
          facade(
              compile(
                  source(
                      "Call",
                      "@Retention(RetentionPolicy.RUNTIME)",
                      "@HttpExchange(method = \"GET\")",
                      "public @interface Call {",
                      "  @AliasFor(annotation = HttpExchange.class, attribute = \"method\")",
                      "  String verb() default \"GET\";",
                      "}"),
                  source(
                      "Send",
                      "@Retention(RetentionPolicy.RUNTIME)",
                      "@HttpExchange(method = \"GET\")",
                      "public @interface Send {",
                      "  String method() default \"GET\";",
                      "}"),
                  userApi(
                      "@HttpExchange(\"/users\")",
                      "  @Call(verb = \"POST\")",
                      "  EitherPath<UserError, UserDto> call();",
                      "  @Send(method = \"POST\")",
                      "  EitherPath<UserError, UserDto> send();")));

      Assertions.assertThat(repeats(facade, "call")).isFalse();
      Assertions.assertThat(repeats(facade, "send")).isFalse();
    }

    @Test
    @DisplayName("not at all where Spring cannot see the annotation at run time")
    void notRetainedAtRunTime() {
      String facade =
          facade(
              compile(
                  source(
                      "Hidden",
                      "@Retention(RetentionPolicy.CLASS)",
                      "@HttpExchange(method = \"GET\")",
                      "public @interface Hidden {}"),
                  userApi(
                      "@HttpExchange(\"/users\")",
                      "  @Hidden",
                      "  EitherPath<UserError, UserDto> hidden();")));

      Assertions.assertThat(repeats(facade, "hidden")).isFalse();
    }
  }

  @Nested
  @DisplayName("As @Idempotent says")
  class AsIdempotentSays {

    @Test
    @DisplayName("over what the HTTP method says, both ways")
    void overridesTheHttpMethod() {
      String facade =
          facade(
              compile(
                  userApi(
                      "@HttpExchange(\"/users\")",
                      "  @PostExchange(\"/search\")",
                      "  @Idempotent",
                      "  EitherPath<UserError, UserDto> search();",
                      "  @PutExchange(\"/ledger\")",
                      "  @Idempotent(false)",
                      "  EitherPath<UserError, Unit> append();",
                      "  @GetExchange(\"/dynamic\")",
                      "  @Idempotent",
                      "  EitherPath<UserError, UserDto> dynamic(HttpMethod method);")));

      Assertions.assertThat(repeats(facade, "search")).isTrue();
      Assertions.assertThat(repeats(facade, "append")).isFalse();
      Assertions.assertThat(repeatsUnsent(facade, "append")).isFalse();
      Assertions.assertThat(repeats(facade, "dynamic")).isTrue();
    }

    @Test
    @DisplayName("which is not copied onto the native interface")
    void notCopied() {
      Compilation compilation =
          compile(
              userApi(
                  "@HttpExchange(\"/users\")",
                  "  @PostExchange(\"/search\")",
                  "  @Idempotent",
                  "  EitherPath<UserError, UserDto> search();"));

      assertThat(compilation)
          .generatedSourceFile("com.example.UserApiHttpExchange")
          .contentsAsUtf8String()
          .doesNotContain("Idempotent");
    }

    @Test
    @DisplayName("on two declarations of one method that differ by it, is refused")
    void divergentDeclarationsAreRefused() {
      JavaFileObject client =
          source(
              "UserApi",
              "@HttpExchange(\"/users\")",
              "@HkjHttpClient",
              "public interface UserApi extends AApi, BApi {}");
      Compilation compilation =
          compile(
              source(
                  "AApi",
                  "public interface AApi {",
                  "  @GetExchange(\"/{id}\")",
                  "  EitherPath<UserError, UserDto> get(@PathVariable String id);",
                  "}"),
              source(
                  "BApi",
                  "public interface BApi {",
                  "  @GetExchange(\"/{id}\")",
                  "  @Idempotent(false)",
                  "  EitherPath<UserError, UserDto> get(@PathVariable String id);",
                  "}"),
              client);

      assertThat(compilation)
          .hadErrorContaining(
              "which the generated client would write differently: whether a retrying client"
                  + " repeats the method differs.")
          .inFile(client);
    }

    @Test
    @DisplayName("on one of two POSTs, ruling out a repeat when it was never sent, is refused")
    void divergentUnsafeDeclarationsAreRefused() {
      JavaFileObject client =
          source(
              "UserApi",
              "@HttpExchange(\"/users\")",
              "@HkjHttpClient",
              "public interface UserApi extends AApi, BApi {}");
      Compilation compilation =
          compile(
              source(
                  "AApi",
                  "public interface AApi {",
                  "  @PostExchange",
                  "  EitherPath<UserError, UserDto> add();",
                  "}"),
              source(
                  "BApi",
                  "public interface BApi {",
                  "  @PostExchange",
                  "  @Idempotent(false)",
                  "  EitherPath<UserError, UserDto> add();",
                  "}"),
              client);

      assertThat(compilation)
          .hadErrorContaining("whether a retrying client repeats the method differs.")
          .inFile(client);
    }

    @Test
    @DisplayName("on one of two declarations, saying what the HTTP method does, is no difference")
    void agreeingDeclarationsAreGeneratedOnce() {
      String facade =
          facade(
              compile(
                  source(
                      "AApi",
                      "public interface AApi {",
                      "  @GetExchange(\"/{id}\")",
                      "  EitherPath<UserError, UserDto> get(@PathVariable String id);",
                      "}"),
                  source(
                      "BApi",
                      "public interface BApi {",
                      "  @GetExchange(\"/{id}\")",
                      "  @Idempotent",
                      "  EitherPath<UserError, UserDto> get(@PathVariable String id);",
                      "}"),
                  source(
                      "UserApi",
                      "@HttpExchange(\"/users\")",
                      "@HkjHttpClient",
                      "public interface UserApi extends AApi, BApi {}")));

      Assertions.assertThat(repeats(facade, "get")).isTrue();
    }
  }

  @Nested
  @DisplayName("The copy a retry is given")
  class TheCopy {

    @Test
    @DisplayName("compiles where the client nests a type named as one the facade imports")
    void nestedNamesDoNotHideImports() {
      String facade =
          facade(
              compile(
                  userApi(
                      "@HttpExchange(\"/users\")",
                      "  record Objects(String id) {}",
                      "  record ExchangeRetry(String id) {}",
                      "  record HkjClientExchange(String id) {}",
                      "  @GetExchange(\"/{id}\")",
                      "  EitherPath<UserError, Objects> get(@PathVariable String id);")));

      Assertions.assertThat(facade)
          .contains("java.util.Objects.requireNonNull")
          .contains("org.higherkindedj.spring.client.ExchangeRetry retry");
    }

    @ParameterizedTest(name = "{0}")
    @DisplayName("writes a name in full where a member type of the client hides its first part")
    @CsvSource(
        delimiter = '|',
        textBlock =
            """
            the class around a parameter's type | '' | record Map(String id) {} \
              | one(java.util.Map.Entry<String, String> entry)
            a class of the same package | '' | record Item(int other) {} \
              | EitherPath<UserError, com.example.Item> item()
            a class a type of the base hides | record Item(int other) {} \
              | @GetExchange("/own") EitherPath<UserError, com.example.Item> own(); \
              | EitherPath<UserError, com.example.Item> own()
            a class nested in one of the same package | '' | record Shop(int other) {} \
              | EitherPath<UserError, com.example.Shop.Order> order()
            an inner class of one of the same package | '' | record Shop(int other) {} \
              | shelf(com.example.Shop.Shelf shelf)
            an inner class of a generic one | '' | record Crate(int other) {} \
              | slot(com.example.Crate<String>.Slot slot)
            a class with @Nullable on it | '' | record Item(int other) {} \
              | EitherPath<UserError, com.example. @Nullable Item> nullable()
            an annotation on a type | '' | record Checked(int other) {} \
              | EitherPath<UserError, @com.example.Checked("id") UserDto> checked()
            a method's error class | '' | record ItemError(int other) {} \
              | decoderFactory.create(com.example.ItemError.class)
            the error class of an @OnStatus | '' | record ItemError(int other) {} \
              | on(404, com.example.ItemError.class)
            the class that declares an @OnUndecodable method | '' | record ItemError(int other) {} \
              | com.example.ItemError.unread(response)
            the bound of a method's type parameter | '' | record Item(int other) {} \
              | <T extends com.example.Item>
            the bound of the client's type parameter | '' | record Shop(int other) {} \
              | UserApiClient<S extends com.example.Shop>
            a class that nothing hides | '' | record Other(int other) {} \
              | EitherPath<UserError, Item> item()
            """)
    void hiddenNamesAreWrittenInFull(String what, String inBase, String inClient, String expected) {
      String facade =
          facade(
              compile(
                  source(
                      "Base",
                      "public interface Base {",
                      inBase,
                      "  @PostExchange(\"/one\")",
                      "  EitherPath<UserError, Unit> one(java.util.Map.Entry<String, String> entry);",
                      "  @GetExchange(\"/item\") EitherPath<UserError, com.example.Item> item();",
                      "  @GetExchange(\"/order\") EitherPath<UserError, Shop.Order> order();",
                      "  @PostExchange(\"/shelf\") EitherPath<UserError, Unit> shelf(Shop.Shelf shelf);",
                      "  @PostExchange(\"/slot\")",
                      "  EitherPath<UserError, Unit> slot(Crate<String>.Slot slot);",
                      "  @GetExchange(\"/nullable\")",
                      "  EitherPath<UserError, com.example.@org.jspecify.annotations.Nullable Item>",
                      "      nullable();",
                      "  @GetExchange(\"/checked\")",
                      "  EitherPath<UserError, @Checked(\"id\") UserDto> checked();",
                      "  @GetExchange(\"/failing\") EitherPath<ItemError, UserDto> failing();",
                      "  @GetExchange(\"/status\")",
                      "  @org.higherkindedj.spring.client.OnStatus(value = 404, error = ItemError.class)",
                      "  EitherPath<Problem, UserDto> status();",
                      "  @GetExchange(\"/bound\")",
                      "  <T extends com.example.Item> EitherPath<UserError, Unit> bound(T item);",
                      "}"),
                  source(
                      "UserApi",
                      "@HkjHttpClient",
                      "public interface UserApi<S extends Shop> extends Base {",
                      inClient,
                      "}"),
                  source("Item", "public class Item {}"),
                  source("Problem", "public interface Problem {}"),
                  source(
                      "ItemError",
                      "public record ItemError(String message) implements Problem {",
                      "  @org.higherkindedj.spring.client.OnUndecodable",
                      "  static ItemError unread(",
                      "      org.higherkindedj.spring.client.ClientErrorResponse response) {",
                      "    return new ItemError(\"unread\");",
                      "  }",
                      "}"),
                  source(
                      "Shop",
                      "public class Shop {",
                      "  public record Order(String id) {}",
                      "  public class Shelf {}",
                      "}"),
                  source("Crate", "public class Crate<T> {", "  public class Slot {}", "}"),
                  source(
                      "Checked",
                      "@java.lang.annotation.Target(java.lang.annotation.ElementType.TYPE_USE)",
                      "public @interface Checked {",
                      "  String value();",
                      "}")));

      Assertions.assertThat(facade.replaceAll("\\s+", " ")).contains(expected);
    }

    @Test
    @DisplayName("shares the client's decoders and holds the retry, for a generic client too")
    void sharesTheDecoders() {
      String facade =
          facade(
              compile(
                  source(
                      "UserApi",
                      "@HttpExchange(\"/users\")",
                      "@HkjHttpClient",
                      "public interface UserApi<T> {",
                      "  @GetExchange(\"/{id}\")",
                      "  EitherPath<UserError, T> get(@PathVariable String id);",
                      "  @GetExchange(\"/{id}/maybe\")",
                      "  MaybePath<T> find(@PathVariable String id);",
                      "}")));

      Assertions.assertThat(facade)
          .contains("implements UserApi<T>, GeneratedHttpClient<UserApiClient<T>>")
          .contains("this.retry = ExchangeRetry.none();")
          .contains("private UserApiClient(UserApiClient<T> client, ExchangeRetry retry)")
          .contains("this.getDecoder = client.getDecoder;")
          .contains("public UserApiClient<T> withExchangeRetry(ExchangeRetry retry)")
          .contains("return new UserApiClient<T>(this,");
    }
  }
}
