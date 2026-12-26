// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.thymeleaf;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import org.higherkindedj.hkt.either.Either;
import org.higherkindedj.hkt.maybe.Maybe;
import org.higherkindedj.hkt.nonemptylist.NonEmptyList;
import org.higherkindedj.hkt.trymonad.Try;
import org.higherkindedj.hkt.validated.Validated;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.thymeleaf.context.Context;
import org.thymeleaf.context.ITemplateContext;
import org.thymeleaf.dialect.AbstractProcessorDialect;
import org.thymeleaf.engine.AttributeName;
import org.thymeleaf.exceptions.TemplateProcessingException;
import org.thymeleaf.model.IProcessableElementTag;
import org.thymeleaf.processor.AbstractProcessor;
import org.thymeleaf.processor.IProcessor;
import org.thymeleaf.processor.element.AbstractAttributeTagProcessor;
import org.thymeleaf.processor.element.IElementTagProcessor;
import org.thymeleaf.processor.element.IElementTagStructureHandler;
import org.thymeleaf.processor.element.MatchingAttributeName;
import org.thymeleaf.processor.element.MatchingElementName;
import org.thymeleaf.spring6.SpringTemplateEngine;
import org.thymeleaf.standard.StandardDialect;
import org.thymeleaf.templatemode.TemplateMode;
import org.thymeleaf.templateresolver.StringTemplateResolver;

/**
 * Renders {@code hkj:just}, {@code hkj:nothing}, {@code hkj:right} and {@code hkj:left} through a
 * Spring template engine, beside Thymeleaf's own attributes.
 */
@DisplayName("The hkj: attributes in a template")
class BranchAttributesTest {

  /** A user whose nickname may be missing, for reading a {@code Maybe} inside an {@code Either}. */
  public record User(String name, Maybe<String> nickname) {}

  private static final Maybe<Link> INTRO = Maybe.just(new Link("Intro"));
  private static final Either<String, Link> FOUND = Either.right(new Link("Intro"));
  private static final Either<String, Link> LOST = Either.left("no such page");

  private final SpringTemplateEngine engine = Templates.withDialect();

  private String render(String template, @Nullable Object value) {
    return Templates.render(engine, template, "v", value);
  }

  /** Renders a template of another mode, with {@link #INTRO} as {@code v}. */
  private static String renderIn(TemplateMode mode, String template) {
    StringTemplateResolver resolver = new StringTemplateResolver();
    resolver.setTemplateMode(mode);
    SpringTemplateEngine inMode = new SpringTemplateEngine();
    inMode.setTemplateResolver(resolver);
    inMode.addDialect(new HkjDialect());
    return inMode.process(template, new Context(null, Map.of("v", INTRO)));
  }

  @Nested
  @DisplayName("hkj:just")
  class Just {

    @Test
    @DisplayName("Binds the value for the element's other attributes, its text and its children")
    void binds() {
      String template =
          "<a hkj:just=\"link : ${v}\" th:title=\"${link.title}\">to <b th:text=\"${link.title}\">x</b></a>";

      assertThat(render(template, INTRO)).isEqualTo("<a title=\"Intro\">to <b>Intro</b></a>");
      assertThat(render(template, Maybe.nothing())).isEmpty();
    }

    @Test
    @DisplayName("Without a name, renders the element for a value and binds nothing")
    void withoutAName() {
      String template = "<b hkj:just=\"${v}\">yes</b>";

      assertThat(render(template, INTRO)).isEqualTo("<b>yes</b>");
      assertThat(render(template, Maybe.nothing())).isEmpty();
    }

    @Test
    @DisplayName("Binds no further than its own element")
    void scope() {
      String template =
          "<b hkj:just=\"link : ${v}\" th:text=\"${link.title}\">x</b><i th:text=\"${link == null}\">x</i>";

      assertThat(render(template, INTRO)).isEqualTo("<b>Intro</b><i>true</i>");
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "false", "off", "no", ""})
    @DisplayName("Renders a value that a bare th:if would take for false")
    void rendersAFalsyValue(String value) {
      assertThat(render("<b hkj:just=\"s : ${v}\" th:text=\"|[${s}]|\">x</b>", Maybe.just(value)))
          .isEqualTo("<b>[" + value + "]</b>");
    }

    @Test
    @DisplayName("Reads its expression once")
    void readsOnce() {
      AtomicInteger reads = new AtomicInteger();
      Supplier<Maybe<Link>> counted =
          () -> {
            reads.incrementAndGet();
            return INTRO;
          };
      Context context = new Context();
      context.setVariable("source", new Source(counted));

      engine.process(
          "<a hkj:just=\"l : ${source.link}\" th:title=\"${l.title}\" th:text=\"${l.title}\">x</a>",
          context);

      assertThat(reads).hasValue(1);
    }

    @Test
    @DisplayName("Reads a Validated and a Try through the Maybe that #validated and #try answer")
    void readsTheExpressionObjects() {
      Validated<NonEmptyList<String>, String> invalid =
          Validated.invalid(NonEmptyList.of("needs an @", "needs a domain"));
      Try<Integer> failure = Try.failure(new IllegalStateException("not loaded"));

      String problems =
          "<ul hkj:just=\"problems : ${#validated.error(v)}\">"
              + "<li th:each=\"problem : ${problems}\" th:text=\"${problem}\">x</li></ul>";
      String message = "<p hkj:just=\"message : ${#try.message(v)}\" th:text=\"${message}\">x</p>";

      assertThat(render(problems, invalid))
          .isEqualTo("<ul><li>needs an @</li><li>needs a domain</li></ul>");
      assertThat(render(problems, Validated.valid("ada@example.com"))).isEmpty();
      assertThat(render(message, failure)).isEqualTo("<p>not loaded</p>");
      assertThat(render(message, Try.success(7))).isEmpty();
    }

    @Test
    @DisplayName("Leaves out a failure with no message, which #try.isFailure and a fallback show")
    void failureWithoutAMessage() {
      Try<Integer> timedOut = Try.failure(new TimeoutException());

      assertThat(render("<p hkj:just=\"m : ${#try.message(v)}\" th:text=\"${m}\">x</p>", timedOut))
          .isEmpty();
      assertThat(
              render(
                  "<p th:if=\"${#try.isFailure(v)}\" th:text=\"${#maybe.orElse(#try.message(v), 'failed')}\">x</p>",
                  timedOut))
          .isEqualTo("<p>failed</p>");
    }
  }

  /** An application's own dialect, whose {@code money} attribute writes an amount in pounds. */
  private static final class MoneyDialect extends AbstractProcessorDialect {

    MoneyDialect() {
      super("Money", "money", StandardDialect.PROCESSOR_PRECEDENCE);
    }

    @Override
    public Set<IProcessor> getProcessors(String dialectPrefix) {
      return Set.of(
          new AbstractAttributeTagProcessor(
              TemplateMode.HTML, dialectPrefix, null, false, "money", true, 1000, true) {
            @Override
            protected void doProcess(
                ITemplateContext context,
                IProcessableElementTag tag,
                AttributeName attributeName,
                String attributeValue,
                IElementTagStructureHandler structureHandler) {
              structureHandler.setBody("£" + attributeValue, false);
            }
          });
    }
  }

  /** An application's own dialect, whose processor does nothing to the attributes it matches. */
  private static final class IdleDialect extends AbstractProcessorDialect {

    private final MatchingAttributeName matched;

    IdleDialect(MatchingAttributeName matched) {
      super("Idle", "idle", StandardDialect.PROCESSOR_PRECEDENCE);
      this.matched = matched;
    }

    @Override
    public Set<IProcessor> getProcessors(String dialectPrefix) {
      return Set.of(new IdleProcessor(matched));
    }
  }

  private static final class IdleProcessor extends AbstractProcessor
      implements IElementTagProcessor {

    private final MatchingAttributeName matched;

    IdleProcessor(MatchingAttributeName matched) {
      super(TemplateMode.HTML, 1000);
      this.matched = matched;
    }

    @Override
    public @Nullable MatchingElementName getMatchingElementName() {
      return null;
    }

    @Override
    public MatchingAttributeName getMatchingAttributeName() {
      return matched;
    }

    @Override
    public void process(
        ITemplateContext context,
        IProcessableElementTag tag,
        IElementTagStructureHandler structureHandler) {}
  }

  /** Answers a {@code Maybe} through a method a template reads as a property. */
  public record Source(Supplier<Maybe<Link>> supplier) {
    public Maybe<Link> getLink() {
      return supplier.get();
    }
  }

  @Nested
  @DisplayName("hkj:nothing")
  class Nothing {

    @Test
    @DisplayName("Renders the element only when there is no value")
    void rendersForNothing() {
      String template = "<span hkj:nothing=\"${v}\">start</span>";

      assertThat(render(template, Maybe.nothing())).isEqualTo("<span>start</span>");
      assertThat(render(template, INTRO)).isEmpty();
    }

    @Test
    @DisplayName("Refuses a name, since there is no value to bind")
    void refusesAName() {
      assertThatThrownBy(() -> render("<b hkj:nothing=\"link : ${v}\">x</b>", Maybe.nothing()))
          .isInstanceOf(TemplateProcessingException.class)
          .hasStackTraceContaining(
              "hkj:nothing=\"link : ${v}\" has no value to bind to 'link': write the expression alone")
          .hasStackTraceContaining("line 1, col 4");
    }
  }

  @Nested
  @DisplayName("hkj:right and hkj:left")
  class RightAndLeft {

    private static final String BOTH =
        "<p hkj:right=\"page : ${v}\" th:text=\"${page.title}\">x</p>"
            + "<p hkj:left=\"problem : ${v}\" class=\"error\" th:text=\"${problem}\">x</p>";

    @Test
    @DisplayName("Render one element each way, with the value or the error bound")
    void eitherWay() {
      assertThat(render(BOTH, FOUND)).isEqualTo("<p>Intro</p>");
      assertThat(render(BOTH, LOST)).isEqualTo("<p class=\"error\">no such page</p>");
    }

    @Test
    @DisplayName("Without a name, render the element for their side and bind nothing")
    void withoutAName() {
      String template = "<b hkj:right=\"${v}\">found</b><b hkj:left=\"${v}\">lost</b>";

      assertThat(render(template, FOUND)).isEqualTo("<b>found</b>");
      assertThat(render(template, LOST)).isEqualTo("<b>lost</b>");
    }
  }

  @Nested
  @DisplayName("Beside other attributes on one element")
  class Together {

    /** A fragment to insert, in a block that never renders where it stands. */
    private static final String HIDDEN_FRAGMENT =
        "<th:block th:if=\"${false}\"><i th:fragment=\"intro\">intro</i></th:block>";

    @Test
    @DisplayName("th:if, th:with, th:switch and th:case see the bound value")
    void thymeleafSeesTheValue() {
      assertThat(
              render(
                  "<b hkj:just=\"n : ${v}\" th:if=\"${n > 1}\" th:with=\"m=${n + 1}\" th:text=\"${m}\">x</b>",
                  Maybe.just(2)))
          .isEqualTo("<b>3</b>");
      assertThat(
              render(
                  "<b hkj:just=\"n : ${v}\" th:switch=\"${n}\"><i th:case=\"2\">two</i><i th:case=\"*\">other</i></b>",
                  Maybe.just(2)))
          .isEqualTo("<b><i>two</i></b>");
      assertThat(
              render(
                  "<b th:switch=\"2\"><i hkj:just=\"n : ${v}\" th:case=\"${n}\">two</i><i th:case=\"*\">other</i></b>",
                  Maybe.just(2)))
          .isEqualTo("<b><i>two</i></b>");
    }

    @Test
    @DisplayName("Reads the variable of a th:each, for a list whose rows may hold a value")
    void afterEach() {
      assertThat(
              render(
                  "<b th:each=\"row : ${v}\" hkj:just=\"link : ${row}\" th:text=\"${link.title}\">x</b>",
                  List.of(INTRO, Maybe.nothing(), Maybe.just(new Link("Next")))))
          .isEqualTo("<b>Intro</b><b>Next</b>");
    }

    // Two processors of one precedence run in the order of their identity hash codes, which
    // differs between engines, so one engine that happens to be right proves nothing.
    @RepeatedTest(20)
    @DisplayName("hkj:right and hkj:left bind before hkj:just and hkj:nothing, on every engine")
    void outerBeforeInner() {
      SpringTemplateEngine fresh = Templates.withDialect();
      String right =
          "<b hkj:just=\"nick : ${user.nickname}\" hkj:right=\"user : ${v}\" th:text=\"${nick}\">x</b>"
              + "<i hkj:nothing=\"${user.nickname}\" hkj:right=\"user : ${v}\" th:text=\"${user.name}\">x</i>";
      String left =
          "<b hkj:just=\"nick : ${user.nickname}\" hkj:left=\"user : ${v}\" th:text=\"${nick}\">x</b>"
              + "<i hkj:nothing=\"${user.nickname}\" hkj:left=\"user : ${v}\" th:text=\"${user.name}\">x</i>";
      User ada = new User("Ada", Maybe.just("Countess"));
      User alan = new User("Alan", Maybe.nothing());

      assertThat(Templates.render(fresh, right, "v", Either.right(ada)))
          .isEqualTo("<b>Countess</b>");
      assertThat(Templates.render(fresh, right, "v", Either.right(alan))).isEqualTo("<i>Alan</i>");
      assertThat(Templates.render(fresh, right, "v", Either.left("lost"))).isEmpty();
      assertThat(Templates.render(fresh, left, "v", Either.left(ada))).isEqualTo("<b>Countess</b>");
      assertThat(Templates.render(fresh, left, "v", Either.left(alan))).isEqualTo("<i>Alan</i>");
    }

    @Test
    @DisplayName("th:insert runs first and does not see the bound value, so it goes on a child")
    void insertRunsFirst() {
      String same = "<div hkj:just=\"link : ${v}\" th:insert=\"~{:: __${link.title}__}\"></div>";
      String child =
          "<th:block hkj:just=\"name : ${v}\"><div th:insert=\"~{:: __${name}__}\"></div></th:block>"
              + HIDDEN_FRAGMENT;

      assertThatThrownBy(() -> render(same, INTRO)).isInstanceOf(TemplateProcessingException.class);
      assertThat(render(child, Maybe.just("intro"))).isEqualTo("<div><i>intro</i></div>");
      assertThat(render(child, Maybe.nothing())).isEmpty();
    }

    @Test
    @DisplayName("th:each cannot repeat over the name bound on its element, so it goes on a child")
    void eachRunsFirst() {
      Maybe<List<String>> notes = Maybe.just(List.of("a", "b"));

      assertThat(
              render(
                  "<li hkj:just=\"notes : ${v}\" th:each=\"n : ${notes}\" th:text=\"${n}\">x</li>",
                  notes))
          .isEmpty();
      assertThat(
              render(
                  "<ul hkj:just=\"notes : ${v}\"><li th:each=\"n : ${notes}\" th:text=\"${n}\">x</li></ul>",
                  notes))
          .isEqualTo("<ul><li>a</li><li>b</li></ul>");
    }

    @Test
    @DisplayName("th:replace takes the element's place, attribute included, as it does for th:if")
    void replaceDropsTheAttribute() {
      String same = "<div hkj:just=\"${v}\" th:replace=\"~{:: intro}\"></div>" + HIDDEN_FRAGMENT;
      String child =
          "<th:block hkj:just=\"${v}\"><div th:replace=\"~{:: intro}\"></div></th:block>"
              + HIDDEN_FRAGMENT;

      assertThat(render(same, Maybe.nothing())).isEqualTo("<i>intro</i>");
      assertThat(render(child, Maybe.nothing())).isEmpty();
      assertThat(render(child, INTRO)).isEqualTo("<i>intro</i>");
    }
  }

  @Nested
  @DisplayName("How a template writes them")
  class Syntax {

    @ParameterizedTest
    @ValueSource(
        strings = {
          "link:${v}",
          "link : ${v}",
          "  link\n  : ${v}  ",
          "link : ${v.isJust() ? v : v}",
          "link : ${v.isJust()} ? ${v} : ${v}",
          "link : ${v.isJust()}\n  ? ${v}\n  : ${v}",
          "link : ${__${'v'}__}"
        })
    @DisplayName("The name comes before the first colon, and the rest is any expression")
    void bindings(String binding) {
      assertThat(render("<b hkj:just=\"" + binding + "\" th:text=\"${link.title}\">x</b>", INTRO))
          .isEqualTo("<b>Intro</b>");
    }

    @Test
    @DisplayName("A colon inside an expression with no name is not taken for one")
    void conditionalWithoutAName() {
      assertThat(render("<b hkj:just=\"${v.isJust()} ? ${v} : ${v}\">yes</b>", INTRO))
          .isEqualTo("<b>yes</b>");
    }

    @Test
    @DisplayName("data-hkj-just is the same attribute, for a page that must be valid HTML")
    void dataAttribute() {
      assertThat(render("<b data-hkj-just=\"l : ${v}\" data-th-text=\"${l.title}\">x</b>", INTRO))
          .isEqualTo("<b>Intro</b>");
    }

    @ParameterizedTest
    @EnumSource(names = {"HTML", "XML"})
    @DisplayName("Works in both markup modes, the namespace declaration included")
    void markupModes(TemplateMode mode) {
      assertThat(
              renderIn(
                  mode,
                  "<a xmlns:hkj=\"h\"><b hkj:just=\"l : ${v}\" th:text=\"${l.title}\">x</b></a>"))
          .isEqualTo("<a><b>Intro</b></a>");
    }

    @ParameterizedTest
    @EnumSource(names = {"TEXT", "JAVASCRIPT", "CSS"})
    @DisplayName("Works in the text modes, such as a plain-text email's")
    void textModes(TemplateMode mode) {
      assertThat(
              renderIn(
                  mode,
                  "[# hkj:just=\"l : ${v}\"]to [(${l.title})][/][# hkj:nothing=\"${v}\"]no[/]"))
          .isEqualTo("to Intro");
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", " "})
    @DisplayName("Works with no prefix, and then leaves an element's other attributes alone")
    void noPrefix(@Nullable String none) {
      SpringTemplateEngine bare = Templates.withoutDialect();
      bare.addDialect(none, new HkjDialect());

      assertThat(
              Templates.render(
                  bare,
                  "<b class=\"c\" just=\"l : ${v}\" th:text=\"${l.title}\">x</b>",
                  "v",
                  INTRO))
          .isEqualTo("<b class=\"c\">Intro</b>");
    }

    @Test
    @DisplayName("Follows the prefix an application gives the dialect")
    void anotherPrefix() {
      SpringTemplateEngine renamed = Templates.withoutDialect();
      renamed.addDialect("fp", new HkjDialect());

      assertThat(
              Templates.render(
                  renamed, "<b fp:just=\"l : ${v}\" th:text=\"${l.title}\">x</b>", "v", INTRO))
          .isEqualTo("<b>Intro</b>");
      assertThatThrownBy(() -> Templates.render(renamed, "<b fp:just=\"${v}\">x</b>", "v", 7))
          .hasStackTraceContaining("fp:just=\"${v}\" needs a Maybe, not java.lang.Integer");
      assertThatThrownBy(() -> Templates.render(renamed, "<b fp:some=\"${v}\">x</b>", "v", 7))
          .hasStackTraceContaining("fp:some is not one of fp:right, fp:left, fp:just, fp:nothing");
    }
  }

  @Nested
  @DisplayName("An attribute the dialect does not have")
  class Unknown {

    @ParameterizedTest
    @ValueSource(strings = {"hkj:rigth", "hkj:some", "data-hkj-rigth"})
    @DisplayName("Is refused, naming the ones it has, since it would guard nothing")
    void isRefused(String attribute) {
      assertThatThrownBy(() -> render("<p " + attribute + "=\"u : ${v}\">Hi</p>", LOST))
          .isInstanceOf(TemplateProcessingException.class)
          .hasStackTraceContaining(
              attribute + " is not one of hkj:right, hkj:left, hkj:just, hkj:nothing")
          .hasStackTraceContaining("line 1, col 4");
    }

    @Test
    @DisplayName("Is refused before another attribute can fail on the name it would have bound")
    void isRefusedFirst() {
      assertThatThrownBy(
              () ->
                  render(
                      "<p hkj:rigth=\"u : ${v}\" th:replace=\"~{:: __${u.title}__}\">Hi</p>",
                      FOUND))
          .hasStackTraceContaining("hkj:rigth is not one of");
    }

    @ParameterizedTest
    @EnumSource(names = {"XML", "TEXT", "JAVASCRIPT", "CSS"})
    @DisplayName("Is refused in the other template modes too")
    void otherModes(TemplateMode mode) {
      String template =
          mode.isMarkup() ? "<b hkj:some=\"${v}\">x</b>" : "[# hkj:some=\"${v}\"]x[/]";

      assertThatThrownBy(() -> renderIn(mode, template))
          .hasStackTraceContaining("hkj:some is not one of");
    }

    @Test
    @DisplayName("Leaves alone an attribute that another dialect gives the same prefix")
    void anotherDialectWithThePrefix() {
      SpringTemplateEngine shared = Templates.withDialect();
      shared.addDialect(HkjDialect.PREFIX, new MoneyDialect());

      assertThat(Templates.render(shared, "<b hkj:money=\"5\">x</b>", "v", INTRO))
          .isEqualTo("<b>£5</b>");
      assertThatThrownBy(() -> Templates.render(shared, "<b hkj:monye=\"5\">x</b>", "v", INTRO))
          .hasStackTraceContaining("hkj:monye is not one of");
    }

    @Test
    @DisplayName("Leaves alone an attribute that another dialect matches by the prefix")
    void anotherDialectMatchingThePrefix() {
      SpringTemplateEngine shared = Templates.withDialect();
      shared.addDialect(
          new IdleDialect(
              MatchingAttributeName.forAllAttributesWithPrefix(
                  TemplateMode.HTML, HkjDialect.PREFIX)));

      assertThat(Templates.render(shared, "<b hkj:money=\"5\">x</b>", "v", INTRO))
          .isEqualTo("<b hkj:money=\"5\">x</b>");
    }

    @Test
    @DisplayName("Is refused beside a dialect that matches every attribute, whatever its prefix")
    void anotherDialectMatchingEveryAttribute() {
      SpringTemplateEngine both = Templates.withDialect();
      both.addDialect(new IdleDialect(MatchingAttributeName.forAllAttributes(TemplateMode.HTML)));

      assertThatThrownBy(() -> Templates.render(both, "<b hkj:rigth=\"${v}\">x</b>", "v", FOUND))
          .hasStackTraceContaining("hkj:rigth is not one of");
    }

    @Test
    @DisplayName("Leaves alone another dialect's attribute beside one of its own")
    void anotherDialectBeside() {
      SpringTemplateEngine both = Templates.withDialect();
      both.addDialect("app", new MoneyDialect());

      assertThat(
              Templates.render(
                  both, "<b xmlns:th=\"t\" app:money=\"5\" hkj:just=\"${v}\">x</b>", "v", INTRO))
          .isEqualTo("<b>£5</b>");
    }

    @Test
    @DisplayName("Leaves Thymeleaf's own attributes alone when it is given their prefix")
    void thymeleafsPrefix() {
      SpringTemplateEngine shared = Templates.withoutDialect();
      shared.addDialect("th", new HkjDialect());

      assertThat(
              Templates.render(
                  shared, "<b th:just=\"l : ${v}\" th:text=\"${l.title}\">x</b>", "v", INTRO))
          .isEqualTo("<b>Intro</b>");
    }

    @Test
    @DisplayName("Leaves the attributes of other prefixes, and of none, alone")
    void leavesOthersAlone() {
      assertThat(render("<p hx-get=\"/a\" data-hx-get=\"/b\" x:y=\"1\" class=\"c\">Hi</p>", LOST))
          .isEqualTo("<p hx-get=\"/a\" data-hx-get=\"/b\" x:y=\"1\" class=\"c\">Hi</p>");
    }
  }

  @Nested
  @DisplayName("A value of another type")
  class WrongType {

    @ParameterizedTest
    @CsvSource({
      "just, a Maybe",
      "nothing, a Maybe",
      "right, an Either",
      "left, an Either",
    })
    @DisplayName("Is refused, null included, naming the attribute, the type and the line")
    void isRefused(String attribute, String needed) {
      String template = "<b hkj:" + attribute + "=\"${v}\">x</b>";

      assertThatThrownBy(() -> render(template, null))
          .isInstanceOf(TemplateProcessingException.class)
          .hasStackTraceContaining("hkj:" + attribute + "=\"${v}\" needs " + needed + ", not null")
          .hasStackTraceContaining("line 1, col 4");
      assertThatThrownBy(() -> render(template, Optional.of("Intro")))
          .isInstanceOf(TemplateProcessingException.class)
          .hasStackTraceContaining(
              "hkj:" + attribute + "=\"${v}\" needs " + needed + ", not java.util.Optional");
    }

    @Test
    @DisplayName("Is refused with the attribute as written, which shows a ${...} left out")
    void quotesTheAttribute() {
      assertThatThrownBy(() -> render("<b hkj:just=\"link : v\">x</b>", INTRO))
          .hasStackTraceContaining("hkj:just=\"link : v\" needs a Maybe, not java.lang.String");
    }

    @ParameterizedTest
    @ValueSource(strings = {"hkj:just", "hkj:just=\"\"", "hkj:just=\"a, b : ${v}\""})
    @DisplayName("An attribute with no expression, or two names, does not parse")
    void doesNotParse(String attribute) {
      assertThatThrownBy(() -> render("<b " + attribute + ">x</b>", INTRO))
          .isInstanceOf(TemplateProcessingException.class)
          .hasStackTraceContaining("Could not parse as expression")
          .hasStackTraceContaining("line 1, col 4");
    }
  }
}
