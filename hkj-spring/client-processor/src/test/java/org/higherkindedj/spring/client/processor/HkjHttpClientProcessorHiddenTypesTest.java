// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.client.processor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

import com.google.testing.compile.JavaFileObjects;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;
import javax.tools.Diagnostic;
import javax.tools.JavaFileObject;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * In Gradle's incremental build javac hides, from every annotation processor, a type another
 * processor writes that a class file of the same build names, as {@link HiddenTypes} says. {@link
 * HkjHttpClientProcessor} then generates what a clean build does from the type's name, where the
 * name is all it reads, and refuses the client with the cause and what to do where it reads more.
 * It neither stops with an internal exception nor reports the type as one no round resolved.
 *
 * <p>In each case an unchanged class the build after a change reads from its class file names the
 * written type: {@code Holder}, or the client's own base.
 */
@DisplayName("HkjHttpClientProcessor - a type another processor writes that a class file names")
class HkjHttpClientProcessorHiddenTypesTest {

  private static final String IMPORTS =
      """
      import org.higherkindedj.hkt.effect.EitherPath;
      import org.higherkindedj.spring.client.HkjHttpClient;
      import org.higherkindedj.spring.client.OnStatus;
      import org.springframework.web.bind.annotation.PathVariable;
      import org.springframework.web.bind.annotation.RequestBody;
      import org.springframework.web.service.annotation.GetExchange;
      import org.springframework.web.service.annotation.HttpExchange;
      """;

  private static final String BECAUSE =
      "A class file this compilation read, such as one Gradle did not recompile, names it, and"
          + " another processor writes it. javac looked the name up as the file was written, found"
          + " nothing, and keeps that answer for every processor until the compilation ends.";

  private static final JavaFileObject USER_ERROR =
      source("UserError", "public record UserError(String code) {}");
  private static final JavaFileObject USER_DTO =
      source("UserDto", "public record UserDto(String id) {}");

  private static final Rebuilding.Written LATER_DTO =
      written("LaterDto", "public record LaterDto(String id) {}");
  private static final Rebuilding.Written LATER_BOX =
      written("LaterBox", "public record LaterBox<T>(T value) {}");

  private static final String ON_STATUS_CHECKED =
      "the error type an @OnStatus class is checked against";

  @TempDir Path dir;

  private static JavaFileObject source(String name, String text) {
    return JavaFileObjects.forSourceString("com.example." + name, "package com.example;\n" + text);
  }

  private static Rebuilding.Written written(String name, String text) {
    return new Rebuilding.Written("com.example." + name, "package com.example;\n" + text);
  }

  /** A client in source, which the build after a change compiles again. */
  private static JavaFileObject client(String rest) {
    return source(
        "UserClient",
        IMPORTS + "@HttpExchange(\"/users\")\n@HkjHttpClient\npublic interface UserClient " + rest);
  }

  private static String fix(String written) {
    return "Build from clean, which compiles every type from source; an incremental build that"
        + " compiles the client again refuses it again. To build incrementally, declare '"
        + written
        + "' in source rather than have a processor write it.";
  }

  private static String unshown(String use, String name, String written) {
    return "ERROR: @HkjHttpClient cannot generate the client for 'com.example.UserClient' in this"
        + " compilation: "
        + use
        + " javac shows annotation processors none of the type parameters, supertypes or members"
        + " of '"
        + name
        + "'. "
        + BECAUSE
        + " "
        + fix(written);
  }

  /** The report of a client whose own source names {@code never}, which no round resolved. */
  private static String stillWaitingFor(String never) {
    return "ERROR: @HkjHttpClient generated nothing for UserClient, as no round of this"
        + " compilation resolved what it names: "
        + never
        + ". Correct each name or make it accessible, or add the dependency or the processor that"
        + " writes it.";
  }

  /** The build after a change to the client, where {@code Holder} names a written type. */
  private Rebuilding.Run afterAChange(
      String holder,
      JavaFileObject client,
      List<JavaFileObject> unchanged,
      Rebuilding.Written... written)
      throws IOException {
    return both(holder, client, unchanged, written).changed();
  }

  /** A clean build, then the build after a change to the client. */
  private Rebuilding.Builds both(
      String holder,
      JavaFileObject client,
      List<JavaFileObject> unchanged,
      Rebuilding.Written... written)
      throws IOException {
    return Rebuilding.both(
        dir.resolve("changed"),
        Stream.concat(
                Stream.of(USER_DTO, USER_ERROR, client, source("Holder", holder)),
                unchanged.stream())
            .toList(),
        List.of(client),
        List.of("com.example.Holder"),
        List.of(written));
  }

  private Rebuilding.Run clean(
      String holder,
      JavaFileObject client,
      List<JavaFileObject> unchanged,
      Rebuilding.Written... written)
      throws IOException {
    return Rebuilding.clean(
        dir.resolve("clean"),
        Stream.concat(
                Stream.of(USER_DTO, USER_ERROR, client, source("Holder", holder)),
                unchanged.stream())
            .toList(),
        List.of(written));
  }

  @Nested
  @DisplayName("the client itself")
  class TheClientItself {

    private static final Rebuilding.Written LATER_CLIENT =
        written(
            "LaterClient",
            IMPORTS
                + """
                @HttpExchange("/users")
                @HkjHttpClient
                public interface LaterClient {
                  @GetExchange("/{id}")
                  EitherPath<UserError, UserDto> getUser(@PathVariable String id);
                }
                """);

    private static final List<JavaFileObject> SOURCES =
        List.of(
            USER_DTO, USER_ERROR, source("Holder", "public record Holder(LaterClient client) {}"));

    @Test
    @DisplayName(
        "a clean build generates it, and the build after a change refuses it with the cause")
    void theBuildAfterAChangeRefuses() throws IOException {
      Rebuilding.Builds builds =
          Rebuilding.both(
              dir, SOURCES, List.of(), List.of("com.example.Holder"), List.of(LATER_CLIENT));

      assertThat(builds.clean().generated())
          .containsOnlyKeys(
              "com/example/LaterClient.java",
              "com/example/LaterClientClient.java",
              "com/example/LaterClientClientConfiguration.java",
              "com/example/LaterClientHttpExchange.java");
      assertThat(builds.changed().reported(Diagnostic.Kind.ERROR))
          .containsExactly(
              "ERROR: @HkjHttpClient cannot generate the client for 'com.example.LaterClient' in"
                  + " this compilation. javac shows annotation processors none of its methods. "
                  + BECAUSE
                  + " "
                  + fix("LaterClient"));
      assertThat(builds.changed().generated()).containsOnlyKeys("com/example/LaterClient.java");
    }
  }

  @Nested
  @DisplayName("a type only an unchanged base names")
  class ATypeOnlyAnUnchangedBaseNames {

    private static final String NO_HOLDER = "public record Holder(String id) {}";

    private static final String MISSING =
        "is not on this compilation's classpath; add the dependency that declares it.";

    private static JavaFileObject base(String rest) {
      return source("BaseApi", IMPORTS + "public interface BaseApi " + rest);
    }

    private static JavaFileObject base(String rest, String annotation) {
      return source("BaseApi", IMPORTS + annotation + "\npublic interface BaseApi " + rest);
    }

    static Stream<Arguments> restated() {
      // An annotation naming a hidden type is refused, whoever carries it, so that row is not here.
      return ATypeTheClientRestates.restated()
          .filter(row -> !row.get()[0].equals(ON_STATUS_CHECKED));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("restated")
    @DisplayName("the build after a change generates what a clean build does, where it is")
    void generatesWhatACleanBuildDoes(
        String where, String holder, String rest, List<Rebuilding.Written> written)
        throws IOException {
      ATypeTheClientRestates.assertSameAsClean(
          both(
              NO_HOLDER,
              client("extends BaseApi {}"),
              List.of(base(rest)),
              written.toArray(Rebuilding.Written[]::new)));
    }

    @Test
    @DisplayName("generates where a later round than the second brings it")
    void aTypeALaterRoundBrings() throws IOException {
      ATypeTheClientRestates.assertSameAsClean(
          both(
              NO_HOLDER,
              client("extends BaseApi {}"),
              List.of(base("{ @GetExchange EitherPath<UserError, LaterDto> first(); }")),
              written("SoonDto", "public record SoonDto() {}"),
              new Rebuilding.Written(
                  2,
                  "com.example.LaterDto",
                  "package com.example; public record LaterDto(String id) {}")));
    }

    @Test
    @DisplayName("generates where it is nested in the type written")
    void aNestedType() throws IOException {
      ATypeTheClientRestates.assertSameAsClean(
          both(
              NO_HOLDER,
              client("extends BaseApi {}"),
              List.of(base("{ @GetExchange EitherPath<UserError, Later.Dto> first(); }")),
              written("Later", "public interface Later { record Dto(String id) {} }")));
    }

    static Stream<Arguments> annotations() {
      return Stream.of(
          arguments(
              "an @OnStatus error class",
              base(
                  """
                  {
                    @GetExchange
                    @OnStatus(value = 404, error = Later.class)
                    EitherPath<Object, UserDto> first();
                  }
                  """),
              "public record Later(String id) {}",
              "@org.higherkindedj.spring.client.OnStatus"),
          arguments(
              "an annotation on a method",
              base("{ @Later @GetExchange EitherPath<UserError, UserDto> first(); }"),
              RETAINED,
              "@com.example.Later"),
          arguments(
              "an annotation that may carry @HttpExchange",
              base("{ @GetExchange EitherPath<UserError, UserDto> first(); }", "@Later"),
              RETAINED,
              "@com.example.Later"));
    }

    private static final String RETAINED =
        "@java.lang.annotation.Retention(java.lang.annotation.RetentionPolicy.RUNTIME)"
            + " public @interface Later {}";

    @ParameterizedTest(name = "{0}")
    @MethodSource("annotations")
    @DisplayName("is refused with the cause, not as missing from the classpath, where it is")
    void refusesAnAnnotationWithTheCause(
        String where, JavaFileObject base, String later, String annotation) throws IOException {
      // No type-level @HttpExchange of its own, which would settle what the base may carry.
      JavaFileObject client =
          source(
              "UserClient",
              IMPORTS + "@HkjHttpClient\npublic interface UserClient extends BaseApi {}");
      Rebuilding.Run run = afterAChange(NO_HOLDER, client, List.of(base), written("Later", later));

      assertThat(run.reported(Diagnostic.Kind.ERROR))
          .containsExactly(
              unshown(
                  "an annotation it restates, " + annotation + ", is or names 'com.example.Later'.",
                  "com.example.Later",
                  "Later"));
      assertThat(run.generated()).containsOnlyKeys("com/example/Later.java");
    }

    static Stream<Arguments> reached() {
      return Stream.of(
          arguments(
              "a member's default",
              "Later inner() default @Later;",
              "@Tagged",
              "public class Impl {}",
              "public @interface Later {}",
              "in the type of inner(), which @com.example.Tagged leaves to its default"),
          arguments(
              "a member's bound",
              "Class<? extends Later> value();",
              "@Tagged(Impl.class)",
              "public class Impl implements Later {}",
              "public interface Later {}",
              "in the bound of value(), which @com.example.Tagged declares"),
          arguments(
              "a member's bound, by a generic type, which is named without its arguments",
              "Class<? extends Later<String>> value();",
              "@Tagged(Impl.class)",
              "public class Impl implements Later<String> {}",
              "public interface Later<T> {}",
              "in the bound of value(), which @com.example.Tagged declares"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("reached")
    @DisplayName("is refused with the cause where an unchanged annotation reaches it through")
    void refusesATypeAnAnnotationReaches(
        String where, String member, String use, String impl, String later, String reached)
        throws IOException {
      JavaFileObject tagged =
          source(
              "Tagged",
              "@java.lang.annotation.Retention(java.lang.annotation.RetentionPolicy.RUNTIME)"
                  + " public @interface Tagged { "
                  + member
                  + " }");
      String method = "{ " + use + " @GetExchange EitherPath<UserError, UserDto> first(); }";
      String expected =
          unshown(
              "an annotation it restates, @com.example.Tagged, needs 'com.example.Later', "
                  + reached
                  + ".",
              "com.example.Later",
              "Later");

      Rebuilding.Run run =
          Rebuilding.afterAChange(
              dir,
              List.of(
                  USER_DTO,
                  USER_ERROR,
                  tagged,
                  source("Impl", impl),
                  base(method),
                  client("extends BaseApi {}")),
              List.of(client("extends BaseApi {}")),
              List.of(),
              List.of(written("Later", later)));
      assertThat(run.reported(Diagnostic.Kind.ERROR)).containsExactly(expected);
    }

    @ParameterizedTest
    @ValueSource(
        strings = {
          "{ @GetExchange EitherPath<UserError, @Tagged UserDto> first(); }",
          "{ @GetExchange(\"/{id}\") EitherPath<UserError, UserDto> first("
              + "@PathVariable(\"id\") @Tagged String id); }"
        })
    @DisplayName("costs only the annotation where one on a type reaches it")
    void leavesOffAnAnnotationOnATypeThatReachesIt(String method) throws IOException {
      JavaFileObject tagged =
          source(
              "Tagged",
              "@java.lang.annotation.Target(java.lang.annotation.ElementType.TYPE_USE)"
                  + " @java.lang.annotation.Retention(java.lang.annotation.RetentionPolicy.RUNTIME)"
                  + " public @interface Tagged { Later inner() default @Later; }");
      // Its own method has the client wait for the round that brings both types.
      JavaFileObject client =
          client(
              "extends BaseApi {"
                  + " @GetExchange(\"/own\") EitherPath<UserError, LaterDto> second(); }");

      Rebuilding.Run run =
          Rebuilding.afterAChange(
              dir,
              List.of(USER_DTO, USER_ERROR, tagged, base(method), client),
              List.of(client),
              List.of(),
              List.of(written("Later", "public @interface Later {}"), LATER_DTO));

      assertThat(run.succeeded()).as("%s", run.diagnostics()).isTrue();
      assertThat(run.generated()).containsKey("com/example/UserClientClient.java");
      assertThat(run.generated().values()).noneMatch(text -> text.contains("Tagged"));
    }

    /** What each case's annotation on a type is, or names; the client waits for one of them. */
    private static final String ON_A_TYPE =
        "@java.lang.annotation.Target(java.lang.annotation.ElementType.TYPE_USE)"
            + " @java.lang.annotation.Retention(java.lang.annotation.RetentionPolicy.RUNTIME)"
            + " public @interface ";

    static Stream<Arguments> hiddenOnAType() {
      String own =
          "extends BaseApi { @GetExchange(\"/own\") EitherPath<UserError, LaterDto> second(); }";
      String plain = "{ @GetExchange EitherPath<UserError, UserDto> first(); }";
      return Stream.of(
          arguments(
              "it is the annotation, on a type of an unchanged base",
              NO_HOLDER,
              "{ @GetExchange EitherPath<UserError, @Later UserDto> first(); }",
              own),
          arguments(
              "a value of the annotation names it, on a type of an unchanged base",
              NO_HOLDER,
              "{ @GetExchange EitherPath<UserError, @Names(LaterDto.class) UserDto> first(); }",
              own),
          arguments(
              "it is the annotation, on another such type of an unchanged base",
              NO_HOLDER,
              "{ @GetExchange EitherPath<UserError, @Later LaterDto> first(); }",
              own),
          arguments(
              "it is the annotation, on a parameter's type in an unchanged base",
              NO_HOLDER,
              "{ @GetExchange(\"/{id}\") EitherPath<UserError, UserDto> first("
                  + "@PathVariable(\"id\") @Later String id); }",
              own),
          arguments(
              "it is the annotation, on a type in the client's own source",
              "public class Holder { @Later String held; }",
              plain,
              "extends BaseApi { @GetExchange(\"/own\")"
                  + " EitherPath<UserError, @Later UserDto> second(); }"),
          arguments(
              "a value of the annotation names it, on a type in the client's own source",
              "public class Holder { LaterDto held; }",
              plain,
              "extends BaseApi { @GetExchange(\"/own\")"
                  + " EitherPath<UserError, @Names(LaterDto.class) UserDto> second(); }"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("hiddenOnAType")
    @DisplayName("costs only the annotation, though the client waits a round, where")
    void leavesOffAnAnnotationOnATypeThatIsOrNamesIt(
        String where, String holder, String method, String rest) throws IOException {
      Rebuilding.Run run =
          afterAChange(
              holder,
              client(rest),
              List.of(source("Names", ON_A_TYPE + "Names { Class<?> value(); }"), base(method)),
              written("Later", ON_A_TYPE + "Later {}"),
              LATER_DTO);

      assertThat(run.succeeded()).as("%s", run.diagnostics()).isTrue();
      assertThat(run.generated())
          .containsKeys(
              "com/example/UserClientClient.java", "com/example/UserClientHttpExchange.java");
      assertThat(run.generated().get("com/example/UserClientHttpExchange.java"))
          .doesNotContain("@Later", "@Names");
    }

    @Test
    @DisplayName(
        "is refused, as one that may yet come, where an error ends the rounds as it is written")
    void aTypeWrittenAsAnErrorEndsTheRounds() throws IOException {
      Rebuilding.Run run = writtenBeside(FAILING);

      assertThat(run.reported(Diagnostic.Kind.ERROR))
          .containsExactlyInAnyOrder(REFUSED + NOT_WAITED_FOR, UNSUPPORTED);
      assertThat(run.generated()).containsOnlyKeys("com/example/LaterDto.java");
    }

    @Test
    @DisplayName("is refused the same way where a warning ends them, as under -Werror")
    void aTypeWrittenAsAWarningEndsTheRounds() throws IOException {
      JavaFileObject warned =
          source(
              "OtherClient",
              IMPORTS
                  + "import org.higherkindedj.hkt.effect.MaybePath;\n"
                  + "@HkjHttpClient public interface OtherClient {"
                  + " @OnStatus(value = 404, error = UserError.class)"
                  + " @GetExchange MaybePath<UserDto> maybe(); }");
      Rebuilding.Run run = writtenBeside(warned, "-Werror");

      // The one error javac prints: its own, that a warning was found, is left out beside it.
      assertThat(run.reported(Diagnostic.Kind.ERROR)).containsExactly(REFUSED + NOT_WAITED_FOR);
      assertThat(run.generated()).containsKey("com/example/LaterDto.java");
    }

    /**
     * The build that writes {@code LaterDto}, which the base names, in the round of {@code other}.
     */
    private Rebuilding.Run writtenBeside(JavaFileObject other, String... options)
        throws IOException {
      JavaFileObject base = base("{ @GetExchange EitherPath<UserError, LaterDto> first(); }");
      // The other client is in source only in the second build: the first has to succeed.
      return Rebuilding.withoutTheWriter(
          dir,
          List.of(options),
          List.of(USER_DTO, USER_ERROR, base),
          List.of(client("extends BaseApi {}"), other),
          List.of(LATER_DTO),
          "LaterDto");
    }

    private static final JavaFileObject FAILING =
        source(
            "OtherClient",
            IMPORTS + "@HkjHttpClient public interface OtherClient { @GetExchange String no(); }");

    private static final String UNSUPPORTED =
        "ERROR: Unsupported @HkjHttpClient return type. Expected EitherPath<E, T>,"
            + " VTaskPath<Either<E, T>>, or MaybePath<T>.";

    private static final String NOT_WAITED_FOR =
        " If another processor writes the type, first correct the other errors, and under -Werror"
            + " the warnings: they kept this client from waiting for it.";

    /** The build after a change that no longer writes {@code LaterDto}, which the base names. */
    private Rebuilding.Run noLongerWritten(List<JavaFileObject> compiled, String... rounds)
        throws IOException {
      JavaFileObject base =
          base(
              """
              {
                @GetExchange
                @OnStatus(value = 404, error = UserError.class)
                @OnStatus(value = 404, error = UserError.class)
                EitherPath<UserError, LaterDto> first();
              }
              """);
      return Rebuilding.withoutTheWriter(
          dir,
          List.of(),
          List.of(USER_DTO, USER_ERROR, base),
          compiled,
          List.of(LATER_DTO),
          rounds);
    }

    private static final String REFUSED =
        "ERROR: 'first', inherited from 'BaseApi': @HkjHttpClient cannot restate the success type:"
            + " com.example.LaterDto "
            + MISSING;

    @Test
    @DisplayName("is refused once as missing where no round brings it, with one of each warning")
    void aTypeNoRoundBrings() throws IOException {
      Rebuilding.Run run = noLongerWritten(List.of(client("extends BaseApi {}")), "One", "Two");

      assertThat(run.reported(Diagnostic.Kind.ERROR)).containsExactly(REFUSED);
      assertThat(run.diagnostics())
          .filteredOn(line -> line.contains("Duplicate @OnStatus"))
          .hasSize(1);
      assertThat(run.generated()).containsOnlyKeys("com/example/One.java", "com/example/Two.java");
    }

    @Test
    @DisplayName("is refused as missing beside another client's error, which ends the rounds")
    void besideAnotherClientsError() throws IOException {
      JavaFileObject waiting =
          source(
              "WaitingClient",
              IMPORTS
                  + "@HkjHttpClient public interface WaitingClient {"
                  + " @GetExchange EitherPath<UserError, One> one(); }");
      Rebuilding.Run run =
          noLongerWritten(List.of(client("extends BaseApi {}"), FAILING, waiting), "One");

      assertThat(run.reported(Diagnostic.Kind.ERROR))
          .containsExactlyInAnyOrder(REFUSED + NOT_WAITED_FOR, UNSUPPORTED);
      // The last round writes nothing for the client whose type came with the error.
      assertThat(run.generated()).containsOnlyKeys("com/example/One.java");
    }

    @Test
    @DisplayName("is refused at once, with all there is to say, where the client has another error")
    void besideTheClientsOwnError() throws IOException {
      Rebuilding.Run run =
          noLongerWritten(List.of(client("extends BaseApi { @GetExchange String no(); }")));

      assertThat(run.reported(Diagnostic.Kind.ERROR))
          .containsExactlyInAnyOrder(REFUSED + NOT_WAITED_FOR, UNSUPPORTED);
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(
        strings = {
          "extends BaseApi { @GetExchange EitherPath<UserError, Never> other(); }",
          "extends BaseApi { @GetExchange EitherPath<Never, UserDto> other(); }",
          "extends BaseApi { @GetExchange Never other(); }",
          "extends BaseApi, Never {}"
        })
    @DisplayName(
        "is refused as missing beside a type the client names that no round brings, where the client")
    void besideATypeTheClientNames(String rest) throws IOException {
      Rebuilding.Run run = noLongerWritten(List.of(client(rest)), "One");

      // The type source names has every other report wait, the warning of a repeated status too.
      assertThat(run.diagnostics())
          .filteredOn(line -> line.contains("@HkjHttpClient") || line.contains("@OnStatus"))
          .containsExactlyInAnyOrder(REFUSED, stillWaitingFor("Never"));
      assertThat(run.generated()).containsOnlyKeys("com/example/One.java");
    }

    static Stream<Arguments> missing() {
      Rebuilding.Written later = written("Later", RETAINED);
      String inherited = "'first', inherited from 'BaseApi': ";
      String absent =
          " is not on this compilation's classpath; add the dependency that declares it";
      return Stream.of(
          arguments(
              "the error type",
              base("{ @GetExchange EitherPath<LaterDto, UserDto> first(); }"),
              LATER_DTO,
              inherited + "@HkjHttpClient error type com.example.LaterDto" + absent + "."),
          arguments(
              "an @OnStatus error class",
              base(
                  "{ @GetExchange @OnStatus(value = 404, error = LaterDto.class)"
                      + " EitherPath<Object, UserDto> first(); }"),
              LATER_DTO,
              inherited + "@OnStatus error type com.example.LaterDto" + absent + "."),
          arguments(
              "an annotation on a method",
              base("{ @Later @GetExchange EitherPath<UserError, UserDto> first(); }"),
              later,
              inherited
                  + "@HkjHttpClient cannot copy @com.example.Later onto UserClientHttpExchange, the"
                  + " interface Spring proxies: it"
                  + absent
                  + ", or redeclare 'first' on UserClient as the client should have it."),
          arguments(
              "an annotation that may carry @HttpExchange",
              base("{ @GetExchange EitherPath<UserError, UserDto> first(); }", "@Later"),
              later,
              "@HkjHttpClient cannot tell whether UserClient inherits a type-level @HttpExchange"
                  + " from BaseApi: BaseApi carries @com.example.Later, which"
                  + absent
                  + ", or declare @HttpExchange on UserClient as the client should have it."));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("missing")
    @DisplayName(
        "is refused as missing beside a type the client names that no round brings, where it is")
    void refusesEachBesideATypeTheClientNames(
        String place, JavaFileObject base, Rebuilding.Written gone, String refusal)
        throws IOException {
      // No type-level @HttpExchange of its own, which would settle what the base may carry.
      JavaFileObject client =
          source(
              "UserClient",
              IMPORTS
                  + "@HkjHttpClient\npublic interface UserClient extends BaseApi {"
                  + " @GetExchange EitherPath<UserError, Never> other(); }");
      Rebuilding.Run run =
          Rebuilding.withoutTheWriter(
              dir, List.of(), List.of(USER_DTO, USER_ERROR, base), List.of(client), List.of(gone));

      assertThat(run.reported(Diagnostic.Kind.ERROR))
          .filteredOn(line -> line.contains("@HkjHttpClient") || line.contains("@OnStatus"))
          .containsExactlyInAnyOrder("ERROR: " + refusal, stillWaitingFor("Never"));
    }

    private static final String NAMES_IT_TOO =
        "extends BaseApi { @GetExchange EitherPath<UserError, LaterDto> other(); }";

    @Test
    @DisplayName("is refused as missing, and reported as unresolved, where the client names it too")
    void theClientNamesItToo() throws IOException {
      Rebuilding.Run run = noLongerWritten(List.of(client(NAMES_IT_TOO)));

      assertThat(run.reported(Diagnostic.Kind.ERROR))
          .filteredOn(line -> line.contains("@HkjHttpClient"))
          .containsExactlyInAnyOrder(REFUSED, stillWaitingFor("LaterDto"));
    }

    @Test
    @DisplayName("is not called missing where the client names it too and an error ends the rounds")
    void theClientNamesItTooBesideAnError() throws IOException {
      Rebuilding.Run run = noLongerWritten(List.of(client(NAMES_IT_TOO), FAILING), "LaterDto");

      assertThat(run.reported(Diagnostic.Kind.ERROR)).containsExactly(UNSUPPORTED);
    }
  }

  @Nested
  @DisplayName("a type the client only restates")
  class ATypeTheClientRestates {

    static Stream<Arguments> restated() {
      String getUser = "@GetExchange(\"/{id}\")\n";
      return Stream.of(
          arguments(
              "the success type",
              "public record Holder(LaterDto dto) {}",
              "{ "
                  + getUser
                  + "EitherPath<UserError, LaterDto> getUser(@PathVariable String id); }",
              List.of(LATER_DTO)),
          arguments(
              "a type argument of the success type",
              "public record Holder(LaterDto dto) {}",
              "{ "
                  + getUser
                  + "EitherPath<UserError, java.util.List<LaterDto>> getUser(@PathVariable String"
                  + " id); }",
              List.of(LATER_DTO)),
          arguments(
              "a success type with type arguments",
              "public record Holder(LaterBox<String> box) {}",
              "{ "
                  + getUser
                  + "EitherPath<UserError, LaterBox<String>> getUser(@PathVariable String id); }",
              List.of(LATER_BOX)),
          arguments(
              "a success type with a raw type argument",
              "public record Holder(LaterBox<String> box) {}",
              "{ "
                  + getUser
                  + "EitherPath<UserError, LaterBox<java.util.List>> getUser(@PathVariable String"
                  + " id); }",
              List.of(LATER_BOX)),
          arguments(
              "the type of a body parameter",
              "public record Holder(LaterDto dto) {}",
              "{ "
                  + getUser
                  + "EitherPath<UserError, UserDto> getUser(@PathVariable String id, @RequestBody"
                  + " LaterDto body); }",
              List.of(LATER_DTO)),
          arguments(
              "the type of a parameter whose binding is named",
              "public record Holder(LaterDto dto) {}",
              "{ "
                  + getUser
                  + "EitherPath<UserError, UserDto> getUser(@PathVariable(\"id\") LaterDto id); }",
              List.of(LATER_DTO)),
          arguments(
              "the element type of a varargs parameter, with type arguments",
              "public record Holder(LaterBox<String> box) {}",
              "{ "
                  + getUser
                  + "EitherPath<UserError, UserDto> getUser(@PathVariable String id, @RequestBody"
                  + " LaterBox<String>... boxes); }",
              List.of(LATER_BOX)),
          arguments(
              "a bound of a method's type parameter",
              "public record Holder(LaterDto dto) {}",
              "{ "
                  + getUser
                  + "<B extends LaterDto> EitherPath<UserError, UserDto> getUser(@PathVariable"
                  + " String id, @RequestBody B body); }",
              List.of(LATER_DTO)),
          arguments(
              "the error type",
              "public record Holder(LaterError error) {}",
              "{ "
                  + getUser
                  + "EitherPath<LaterError, UserDto> getUser(@PathVariable String id); }",
              List.of(written("LaterError", "public record LaterError(String code) {}"))),
          arguments(
              ON_STATUS_CHECKED,
              "public record Holder(LaterError error) {}",
              "{ "
                  + getUser
                  + "@OnStatus(value = 404, error = NotFound.class)\n"
                  + "EitherPath<LaterError, UserDto> getUser(@PathVariable String id); }",
              List.of(
                  written("LaterError", "public interface LaterError {}"),
                  written(
                      "NotFound", "public record NotFound(String id) implements LaterError {}"))));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("restated")
    @DisplayName("the build after a change generates what a clean build does, where it is")
    void generatesWhatACleanBuildDoes(
        String where, String holder, String rest, List<Rebuilding.Written> written)
        throws IOException {
      Rebuilding.Builds builds =
          both(holder, client(rest), List.of(), written.toArray(Rebuilding.Written[]::new));

      assertSameAsClean(builds);
    }

    private static void assertSameAsClean(Rebuilding.Builds builds) {
      Rebuilding.Run changed = builds.changed();
      assertThat(changed.succeeded()).as("%s", changed.diagnostics()).isTrue();
      assertThat(changed.generated())
          .containsKey("com/example/UserClientClient.java")
          .isEqualTo(builds.clean().generated());
    }

    @Test
    @DisplayName("generates where the client still waits a round for another type")
    void aClientStillWaitingARoundLater() throws IOException {
      // The hidden type is brought in the second round, and read in the third.
      assertSameAsClean(
          both(
              "public record Holder(LaterDto dto) {}",
              client(
                  """
                  {
                    @GetExchange("/{id}")
                    EitherPath<UserError, LaterDto> getUser(@PathVariable String id);

                    @GetExchange("/{id}/soon")
                    EitherPath<UserError, SoonDto> getSoon(@PathVariable String id);
                  }
                  """),
              List.of(),
              LATER_DTO,
              new Rebuilding.Written(
                  2, "com.example.SoonDto", "package com.example; public record SoonDto() {}")));
    }

    @Test
    @DisplayName("generates what a clean build does where the client and an unchanged base name it")
    void theClientAndAnUnchangedBaseNameIt() throws IOException {
      String holder = "public record Holder(LaterDto dto) {}";
      JavaFileObject base =
          source(
              "BaseApi",
              IMPORTS
                  + """
                  public interface BaseApi<T> {
                    @GetExchange("/first")
                    EitherPath<UserError, LaterDto> first();

                    @GetExchange("/second")
                    EitherPath<UserError, T> second();
                  }
                  """);
      JavaFileObject client = client("extends BaseApi<LaterDto> {}");
      assertSameAsClean(both(holder, client, List.of(base), LATER_DTO));
    }
  }

  @Nested
  @DisplayName("a type the client reads more of than its name")
  class ATypeTheClientReadsMoreOf {

    @Test
    @DisplayName("refuses a client that inherits the methods of one")
    void aBaseInterface() throws IOException {
      Rebuilding.Run run =
          afterAChange(
              "public record Holder(LaterBase base) {}",
              client("extends LaterBase {}"),
              List.of(),
              written(
                  "LaterBase",
                  IMPORTS
                      + """
                      public interface LaterBase {
                        @GetExchange("/{id}")
                        EitherPath<UserError, UserDto> getUser(@PathVariable String id);
                      }
                      """));

      assertThat(run.reported(Diagnostic.Kind.ERROR))
          .containsExactly(
              unshown(
                  "it inherits the methods of 'com.example.LaterBase'.",
                  "com.example.LaterBase",
                  "LaterBase"));
      assertThat(run.generated()).containsOnlyKeys("com/example/LaterBase.java");
    }

    @Test
    @DisplayName("refuses a client carrying an annotation that is one")
    void anAnnotationType() throws IOException {
      Rebuilding.Run run =
          afterAChange(
              "@LaterMark public record Holder(String id) {}",
              client(
                  """
                  {
                    @LaterMark
                    @GetExchange("/{id}")
                    EitherPath<UserError, UserDto> getUser(@PathVariable String id);
                  }
                  """),
              List.of(),
              written("LaterMark", "public @interface LaterMark {}"));

      assertThat(run.reported(Diagnostic.Kind.ERROR))
          .containsExactly(
              unshown(
                  "an annotation it restates, @com.example.LaterMark, is or names 'com.example.LaterMark'.",
                  "com.example.LaterMark",
                  "LaterMark"));
      assertThat(run.generated()).containsOnlyKeys("com/example/LaterMark.java");
    }

    @Test
    @DisplayName("refuses a client whose @OnStatus names one as its error class")
    void anOnStatusErrorClass() throws IOException {
      Rebuilding.Run run =
          afterAChange(
              "public record Holder(LaterError error) {}",
              client(
                  """
                  {
                    @GetExchange("/{id}")
                    @OnStatus(value = 404, error = LaterError.class)
                    EitherPath<Err, UserDto> getUser(@PathVariable String id);
                  }
                  """),
              List.of(source("Err", "public interface Err {}")),
              written("LaterError", "public record LaterError(String id) implements Err {}"));

      assertThat(run.reported(Diagnostic.Kind.ERROR))
          .containsExactly(
              unshown(
                  "an annotation it restates, @org.higherkindedj.spring.client.OnStatus, is or names"
                      + " 'com.example.LaterError'.",
                  "com.example.LaterError",
                  "LaterError"));
      assertThat(run.generated()).containsOnlyKeys("com/example/LaterError.java");
    }

    @Test
    @DisplayName("refuses a client whose repeated @OnStatus names one as an error class")
    void aRepeatedOnStatusErrorClass() throws IOException {
      Rebuilding.Run run =
          afterAChange(
              "public record Holder(LaterError error) {}",
              client(
                  """
                  {
                    @GetExchange("/{id}")
                    @OnStatus(value = 404, error = Missing.class)
                    @OnStatus(value = 409, error = LaterError.class)
                    EitherPath<Err, UserDto> getUser(@PathVariable String id);
                  }
                  """),
              List.of(
                  source("Err", "public interface Err {}"),
                  source("Missing", "public record Missing(String id) implements Err {}")),
              written("LaterError", "public record LaterError(String id) implements Err {}"));

      assertThat(run.reported(Diagnostic.Kind.ERROR))
          .containsExactly(
              unshown(
                  "an annotation it restates, @org.higherkindedj.spring.client.OnStatuses, is or names"
                      + " 'com.example.LaterError'.",
                  "com.example.LaterError",
                  "LaterError"));
      assertThat(run.generated()).containsOnlyKeys("com/example/LaterError.java");
    }

    @Test
    @DisplayName("refuses a client carrying an annotation that names an array of one as a class")
    void anArrayClassValue() throws IOException {
      Rebuilding.Run run =
          afterAChange(
              "public record Holder(LaterDto dto) {}",
              client(
                  """
                  {
                    @Classes({String.class, LaterDto[].class})
                    @GetExchange("/{id}")
                    EitherPath<UserError, UserDto> getUser(@PathVariable String id);
                  }
                  """),
              List.of(
                  source(
                      "Classes",
                      """
                      @java.lang.annotation.Retention(java.lang.annotation.RetentionPolicy.RUNTIME)
                      public @interface Classes {
                        Class<?>[] value();
                      }
                      """)),
              LATER_DTO);

      assertThat(run.reported(Diagnostic.Kind.ERROR))
          .containsExactly(
              unshown(
                  "an annotation it restates, @com.example.Classes, is or names"
                      + " 'com.example.LaterDto'.",
                  "com.example.LaterDto",
                  "LaterDto"));
      assertThat(run.generated()).containsOnlyKeys("com/example/LaterDto.java");
    }

    @Test
    @DisplayName("refuses a parameter of one whose binding annotation gives no name")
    void anUnnamedBinding() throws IOException {
      Rebuilding.Run run =
          afterAChange(
              "public record Holder(LaterDto dto) {}",
              client(
                  """
                  {
                    @GetExchange("/{id}")
                    EitherPath<UserError, UserDto> getUser(@PathVariable LaterDto id);
                  }
                  """),
              List.of(),
              LATER_DTO);

      assertThat(run.reported(Diagnostic.Kind.ERROR))
          .containsExactly(
              "ERROR: @HkjHttpClient cannot generate the client for 'com.example.UserClient' in"
                  + " this compilation: parameter 'id' of getUser carries"
                  + " @org.springframework.web.bind.annotation.PathVariable with no name, which"
                  + " binds every pair of a Map and one value of any other type. javac shows"
                  + " annotation processors none of the supertypes of 'com.example.LaterDto'. "
                  + BECAUSE
                  + " "
                  + fix("LaterDto")
                  + " Or give the annotation a name, which binds one value.");
      assertThat(run.generated()).containsOnlyKeys("com/example/LaterDto.java");
    }

    @ParameterizedTest(name = "extends {0}")
    @ValueSource(strings = {"Named, Bare", "Bare, Named"})
    @DisplayName("refuses an unnamed binding whichever of a method's declarations carries it")
    void anUnnamedBindingOnOneDeclaration(String clause) throws IOException {
      // The same method from two bases, compiled again with the client: one names the binding and
      // one does not, and the client follows whichever javac lists first.
      JavaFileObject named =
          source(
              "Named",
              IMPORTS
                  + """
                  public interface Named {
                    @GetExchange("/{id}")
                    EitherPath<UserError, UserDto> getUser(@PathVariable("id") LaterDto id);
                  }
                  """);
      JavaFileObject bare =
          source(
              "Bare",
              IMPORTS
                  + """
                  public interface Bare {
                    @GetExchange("/{id}")
                    EitherPath<UserError, UserDto> getUser(@PathVariable LaterDto id);
                  }
                  """);
      JavaFileObject client = client("extends " + clause + " {}");
      Rebuilding.Run run =
          Rebuilding.afterAChange(
              dir,
              List.of(
                  USER_DTO,
                  USER_ERROR,
                  named,
                  bare,
                  client,
                  source("Holder", "public record Holder(LaterDto dto) {}")),
              List.of(named, bare, client),
              List.of("com.example.Holder"),
              List.of(LATER_DTO));

      assertThat(run.reported(Diagnostic.Kind.ERROR))
          .containsExactly(
              "ERROR: @HkjHttpClient cannot generate the client for 'com.example.UserClient' in"
                  + " this compilation: parameter 'id' of getUser carries"
                  + " @org.springframework.web.bind.annotation.PathVariable with no name, which"
                  + " binds every pair of a Map and one value of any other type. javac shows"
                  + " annotation processors none of the supertypes of 'com.example.LaterDto'. "
                  + BECAUSE
                  + " "
                  + fix("LaterDto")
                  + " Or give the annotation a name, which binds one value.");
      assertThat(run.generated()).containsOnlyKeys("com/example/LaterDto.java");
    }
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(strings = {"NeverDto", "com.example.NeverDto"})
  @DisplayName("a type no round writes is still reported as one no round resolved, named as")
  void aTypeNoRoundWrites(String never) throws IOException {
    Rebuilding.Run run =
        clean(
            "public record Holder(String id) {}",
            client(
                "{ @GetExchange(\"/{id}\") EitherPath<UserError, "
                    + never
                    + "> getUser(@PathVariable String id); }"),
            List.of(),
            LATER_DTO);

    assertThat(
            run.reported(Diagnostic.Kind.ERROR).stream()
                .filter(error -> error.startsWith("ERROR: @HkjHttpClient")))
        .containsExactly(stillWaitingFor(never));
    assertThat(run.generated()).containsOnlyKeys("com/example/LaterDto.java");
  }
}
