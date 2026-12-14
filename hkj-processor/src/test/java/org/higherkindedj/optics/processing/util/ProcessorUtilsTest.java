// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.optics.processing.util;

import static com.google.testing.compile.CompilationSubject.assertThat;
import static com.google.testing.compile.Compiler.javac;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.higherkindedj.optics.processing.GeneratorTestHelper.classDirectory;
import static org.higherkindedj.optics.processing.GeneratorTestHelper.classpathWith;
import static org.higherkindedj.optics.processing.GeneratorTestHelper.stub;
import static org.higherkindedj.optics.processing.GeneratorTestHelper.unread;
import static org.junit.jupiter.params.provider.Arguments.arguments;

import com.google.testing.compile.Compilation;
import com.google.testing.compile.JavaFileObjects;
import com.palantir.javapoet.TypeVariableName;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.classfile.ClassFile;
import java.lang.classfile.MethodBuilder;
import java.lang.classfile.attribute.MethodParameterInfo;
import java.lang.classfile.attribute.MethodParametersAttribute;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;
import javax.annotation.processing.AbstractProcessor;
import javax.annotation.processing.Filer;
import javax.annotation.processing.ProcessingEnvironment;
import javax.annotation.processing.RoundEnvironment;
import javax.lang.model.SourceVersion;
import javax.lang.model.element.Element;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Name;
import javax.lang.model.element.PackageElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.TypeParameterElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.type.TypeVariable;
import javax.lang.model.util.ElementFilter;
import javax.lang.model.util.Elements;
import javax.lang.model.util.Types;
import javax.tools.JavaFileObject;
import javax.tools.SimpleJavaFileObject;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.higherkindedj.optics.processing.GeneratorTestHelper.Answer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

@DisplayName("ProcessorUtils - shared processor string helpers")
class ProcessorUtilsTest {

  @Test
  @DisplayName("capitalise upper-cases the first character and leaves the rest alone")
  void capitaliseUpperCasesFirstCharacter() {
    assertThat(ProcessorUtils.capitalise("name")).isEqualTo("Name");
    assertThat(ProcessorUtils.capitalise("alreadyUpper")).isEqualTo("AlreadyUpper");
    assertThat(ProcessorUtils.capitalise("x")).isEqualTo("X");
  }

  @Test
  @DisplayName("capitalise passes null and empty inputs through unchanged")
  void capitalisePassesDegenerateInputsThrough() {
    assertThat(ProcessorUtils.capitalise(null)).isNull();
    assertThat(ProcessorUtils.capitalise("")).isEmpty();
  }

  /**
   * Contract tests for {@link ProcessorUtils#simpleTypeName} and {@link
   * ProcessorUtils#qualifiedTypeName}, driven through a real compilation so the type mirrors are
   * javac's own. The subject declares one probe method per shape; each method's single parameter
   * type is rendered both ways and captured under the method's name.
   */
  @Nested
  @DisplayName("simpleTypeName and qualifiedTypeName")
  class DiagnosticTypeNames {

    /** Renders each probe method's parameter type, keyed by method name. */
    private static final class CapturingProcessor extends AbstractProcessor {
      private final Map<String, String> rendered = new LinkedHashMap<>();
      private final Map<String, String> qualified = new LinkedHashMap<>();
      private final Map<String, TypeKind> kinds = new LinkedHashMap<>();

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
        TypeElement subject = processingEnv.getElementUtils().getTypeElement("com.test.Named");
        if (subject == null) {
          return false;
        }
        for (ExecutableElement method : ElementFilter.methodsIn(subject.getEnclosedElements())) {
          VariableElement parameter = method.getParameters().getFirst();
          rendered.put(
              method.getSimpleName().toString(), ProcessorUtils.simpleTypeName(parameter.asType()));
          qualified.put(
              method.getSimpleName().toString(),
              ProcessorUtils.qualifiedTypeName(parameter.asType()));
          kinds.put(method.getSimpleName().toString(), parameter.asType().getKind());
        }
        for (TypeKind kind :
            List.of(
                TypeKind.BOOLEAN,
                TypeKind.BYTE,
                TypeKind.SHORT,
                TypeKind.INT,
                TypeKind.LONG,
                TypeKind.CHAR,
                TypeKind.FLOAT,
                TypeKind.DOUBLE)) {
          rendered.put(
              "primitive:" + kind,
              ProcessorUtils.simpleTypeName(processingEnv.getTypeUtils().getPrimitiveType(kind)));
        }
        if (!subject.getTypeParameters().isEmpty()) {
          TypeVariable variable = (TypeVariable) subject.getTypeParameters().getFirst().asType();
          rendered.put(
              "intersectionBound", ProcessorUtils.simpleTypeName(variable.getUpperBound()));
          qualified.put(
              "intersectionBound", ProcessorUtils.qualifiedTypeName(variable.getUpperBound()));
        }
        return false;
      }
    }

    @Test
    @DisplayName("renders structurally: annotations out, nesting kept, packages dropped or kept")
    void rendersByElementAndArguments() {
      var subject =
          JavaFileObjects.forSourceString(
              "com.test.Named",
              """
              package com.test;

              import java.lang.annotation.ElementType;
              import java.lang.annotation.Target;
              import java.util.List;
              import java.util.Map;
              import java.util.Set;

              @SuppressWarnings("rawtypes")
              abstract class Named<T extends @Named.Nully CharSequence & Runnable> {
                  @Target(ElementType.TYPE_USE)
                  @interface Nully {}

                  @Target(ElementType.TYPE_USE)
                  @interface Ranged { int from(); }

                  static class Registry<X> {
                      static class Tag {}
                  }

                  class Holder {}

                  abstract void plain(List<String> p);
                  abstract void spacedArguments(Map<String, Integer> p);
                  abstract void annotatedTop(@Nully Set<?> p);
                  abstract void annotatedArgument(List<@Nully String> p);
                  abstract void wildcardExtends(List<? extends Number> p);
                  abstract void wildcardSuper(List<? super Number> p);
                  abstract void typeVariable(T p);
                  abstract void primitive(int p);
                  abstract void annotatedPrimitive(@Nully int p);
                  abstract void annotatedWithArguments(@Ranged(from = 0) int p);
                  abstract void primitiveArray(int[] p);
                  abstract void annotatedArrayComponent(@Nully String[] p);
                  abstract void staticNested(Registry.Tag p);
                  abstract void innerOfGeneric(Named<String>.Holder p);
                  abstract void rawSite(List p);
              }
              """);

      CapturingProcessor processor = new CapturingProcessor();
      javac().withProcessors(processor).compile(subject);

      // The annotated rows pin that a type-use annotation never enters; the rest characterise the
      // rendering the old string form already produced, so a change to any of them is a message
      // change across the module.
      assertThat(processor.rendered)
          .containsEntry("plain", "List<String>")
          .containsEntry("spacedArguments", "Map<String, Integer>")
          .containsEntry("annotatedTop", "Set<?>")
          .containsEntry("annotatedArgument", "List<String>")
          .containsEntry("wildcardExtends", "List<? extends Number>")
          .containsEntry("wildcardSuper", "List<? super Number>")
          .containsEntry("typeVariable", "T")
          .containsEntry("primitive", "int")
          .containsEntry("annotatedPrimitive", "int")
          .containsEntry("annotatedWithArguments", "int")
          .containsEntry("primitiveArray", "int[]")
          .containsEntry("annotatedArrayComponent", "String[]")
          .containsEntry("staticNested", "Named.Registry.Tag")
          .containsEntry("innerOfGeneric", "Named<String>.Holder")
          .containsEntry("rawSite", "List")
          .containsEntry("primitive:BOOLEAN", "boolean")
          .containsEntry("primitive:BYTE", "byte")
          .containsEntry("primitive:SHORT", "short")
          .containsEntry("primitive:INT", "int")
          .containsEntry("primitive:LONG", "long")
          .containsEntry("primitive:CHAR", "char")
          .containsEntry("primitive:FLOAT", "float")
          .containsEntry("primitive:DOUBLE", "double")
          .containsEntry("intersectionBound", "Object&CharSequence&Runnable");
      // The same walk with every package kept, which is what a fix line pastes: the annotated
      // rows lose the annotation here too, and argument lists are spaced as the simple ones are.
      assertThat(processor.qualified)
          .containsEntry("plain", "java.util.List<java.lang.String>")
          .containsEntry("spacedArguments", "java.util.Map<java.lang.String, java.lang.Integer>")
          .containsEntry("annotatedTop", "java.util.Set<?>")
          .containsEntry("annotatedArgument", "java.util.List<java.lang.String>")
          .containsEntry("wildcardExtends", "java.util.List<? extends java.lang.Number>")
          .containsEntry("wildcardSuper", "java.util.List<? super java.lang.Number>")
          .containsEntry("typeVariable", "T")
          .containsEntry("annotatedPrimitive", "int")
          .containsEntry("annotatedArrayComponent", "java.lang.String[]")
          .containsEntry("staticNested", "com.test.Named.Registry.Tag")
          .containsEntry("innerOfGeneric", "com.test.Named<java.lang.String>.Holder")
          .containsEntry("rawSite", "java.util.List")
          .containsEntry(
              "intersectionBound", "java.lang.Object&java.lang.CharSequence&java.lang.Runnable");
    }

    @Test
    @DisplayName("the annotation scan survives quotes, escapes and nesting a pattern cannot")
    void annotationScanSurvivesQuotesAndNesting() {
      assertThat(ProcessorUtils.stripAnnotations("List<String>")).isEqualTo("List<String>");
      assertThat(ProcessorUtils.stripAnnotations("@A X")).isEqualTo("X");
      assertThat(ProcessorUtils.stripAnnotations(".@a.b.A X")).isEqualTo("X");
      assertThat(ProcessorUtils.stripAnnotations("@A() X")).isEqualTo("X");
      assertThat(ProcessorUtils.stripAnnotations("@A(\")\") X")).isEqualTo("X");
      assertThat(ProcessorUtils.stripAnnotations("@A(')') X")).isEqualTo("X");
      assertThat(ProcessorUtils.stripAnnotations("@A(\"\\\"\") X")).isEqualTo("X");
      assertThat(ProcessorUtils.stripAnnotations("@Outer(@Inner(1)) X")).isEqualTo("X");
      assertThat(ProcessorUtils.stripAnnotations("Pair<@A X, @B_1 Y>")).isEqualTo("Pair<X, Y>");
      assertThat(ProcessorUtils.stripAnnotations("@A")).isEmpty();
      assertThat(ProcessorUtils.stripAnnotations("@A(")).isEmpty();
      assertThat(ProcessorUtils.stripAnnotations("@A(1)X")).isEqualTo("X");
      // the dot before an annotation joins a name to what encloses it, unless nothing does
      assertThat(ProcessorUtils.stripAnnotations("com.a.@A Money")).isEqualTo("com.a.Money");
      assertThat(ProcessorUtils.stripAnnotations("Missing.@A Inner")).isEqualTo("Missing.Inner");
      assertThat(ProcessorUtils.stripAnnotations("Outer<X>.@A Inner")).isEqualTo("Outer<X>.Inner");
      assertThat(ProcessorUtils.stripAnnotations("List<.@A Missing>")).isEqualTo("List<Missing>");
      assertThat(ProcessorUtils.stripAnnotations("Pair<X, .@A Y>")).isEqualTo("Pair<X, Y>");
    }

    @Test
    @DisplayName("renders an unresolvable type by the name it was written under")
    void rendersAnUnresolvableType() {
      var subject =
          JavaFileObjects.forSourceString(
              "com.test.Named",
              """
              package com.test;

              import java.lang.annotation.ElementType;
              import java.lang.annotation.Target;

              abstract class Named {
                  @Target(ElementType.TYPE_USE)
                  @interface Ranged { int from(); }

                  @Target(ElementType.TYPE_USE)
                  @interface Labelled { String value(); }

                  abstract void unresolved(Missing p);
                  abstract void unresolvedNested(Missing.Inner p);
                  abstract void unresolvedQualified(com.nowhere.Missing p);
                  abstract void unresolvedArguments(Missing<String, Integer> p);
                  abstract void annotatedUnresolved(@Ranged(from = 0) Missing p);
                  abstract void quotedUnresolved(@Labelled(")") Missing p);
                  abstract void annotatedQualifiedUnresolved(com.nowhere.@Ranged(from = 0) Gone p);
                  abstract void annotatedNestedUnresolved(Missing.@Ranged(from = 0) Inner p);
              }
              """);

      CapturingProcessor processor = new CapturingProcessor();
      // The round still runs on the failed compilation, and the mirrors really are ErrorTypes:
      // the string form keeps the qualifier on a nested name that an element walk would lose, so
      // these render through the fallback arm, annotations and their arguments stripped.
      Compilation compilation = javac().withProcessors(processor).compile(subject);

      assertThat(compilation).failed();
      assertThat(processor.kinds).containsEntry("unresolved", TypeKind.ERROR);
      assertThat(processor.rendered)
          .containsEntry("unresolved", "Missing")
          .containsEntry("unresolvedNested", "Missing.Inner")
          .containsEntry("unresolvedQualified", "Missing")
          .containsEntry("unresolvedArguments", "Missing<String, Integer>")
          .containsEntry("annotatedUnresolved", "Missing")
          .containsEntry("quotedUnresolved", "Missing")
          .containsEntry("annotatedQualifiedUnresolved", "Gone")
          .containsEntry("annotatedNestedUnresolved", "Missing.Inner");
      assertThat(processor.qualified)
          .containsEntry("unresolved", "Missing")
          .containsEntry("unresolvedNested", "Missing.Inner")
          .containsEntry("unresolvedQualified", "com.nowhere.Missing")
          .containsEntry("unresolvedArguments", "Missing<java.lang.String, java.lang.Integer>")
          .containsEntry("annotatedUnresolved", "Missing")
          .containsEntry("quotedUnresolved", "Missing")
          .containsEntry("annotatedQualifiedUnresolved", "com.nowhere.Gone")
          .containsEntry("annotatedNestedUnresolved", "Missing.Inner");
    }
  }

  /**
   * Contract tests for {@link ProcessorUtils#firstUnreachableIn}, {@link ProcessorUtils#firstRawIn}
   * and {@link ProcessorUtils#typesNamedBy}, driven through a real compilation so the type mirrors
   * are javac's own, an unresolved one among them. Each probe method's single parameter type is the
   * type to read. {@code Hidden} is private, so no generated class can name it.
   */
  @Nested
  @DisplayName("firstUnreachableIn, firstRawIn and typesNamedBy")
  class TypeAsWrittenWalks {

    /** Captures each method's answer for each probe method, keyed by its name. */
    private static final class CapturingProcessor extends AbstractProcessor {
      private final Map<String, String> unreachable = new LinkedHashMap<>();
      private final Map<String, String> raw = new LinkedHashMap<>();
      private final Map<String, List<String>> named = new LinkedHashMap<>();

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
        TypeElement subject = processingEnv.getElementUtils().getTypeElement("com.test.Subject");
        if (subject == null || !unreachable.isEmpty()) {
          return false;
        }
        for (ExecutableElement method : ElementFilter.methodsIn(subject.getEnclosedElements())) {
          String name = method.getSimpleName().toString();
          TypeMirror read = method.getParameters().getFirst().asType();
          unreachable.put(
              name,
              nameOf(
                  ProcessorUtils.firstUnreachableIn(
                      processingEnv.getElementUtils(), read, "com.test")));
          raw.put(name, nameOf(ProcessorUtils.firstRawIn(read)));
          named.put(
              name,
              ProcessorUtils.typesNamedBy(read)
                  .map(type -> type.getSimpleName().toString())
                  .toList());
        }
        return false;
      }

      private static String nameOf(TypeElement found) {
        return found == null ? "none" : found.getSimpleName().toString();
      }
    }

    /** Compiles the subject once and hands back the processor holding the answers. */
    private CapturingProcessor probe() {
      var outer =
          JavaFileObjects.forSourceString(
              "com.test.Outer",
              """
              package com.test;
              public class Outer<X> {
                  public class Inner {}
              }
              """);
      var subject =
          JavaFileObjects.forSourceString(
              "com.test.Subject",
              """
              package com.test;
              import java.util.List;
              @SuppressWarnings("rawtypes")
              public abstract class Subject {
                  private static class Hidden {}
                  abstract void argument(List<Hidden> p);
                  abstract void arrayComponent(Hidden[] p);
                  abstract void wildcardBound(List<? extends Hidden> p);
                  abstract void enclosingType(Outer<Hidden>.Inner p);
                  abstract void rawArgument(List<List> p);
                  abstract void rawBound(List<? super List> p);
                  abstract void plain(List<String> p);
                  abstract void unresolved(Missing<Hidden, List> p);
              }
              """);
      var processor = new CapturingProcessor();
      javac().withProcessors(processor).compile(outer, subject);
      return processor;
    }

    @Test
    @DisplayName("firstUnreachableIn finds a type no generated class can name, at any depth")
    void firstUnreachableInFindsAnUnreachableTypeWhereverItIsWritten() {
      assertThat(probe().unreachable)
          .containsEntry("argument", "Hidden")
          .containsEntry("arrayComponent", "Hidden")
          .containsEntry("wildcardBound", "Hidden")
          .containsEntry("enclosingType", "Hidden")
          .containsEntry("plain", "none");
    }

    @Test
    @DisplayName("firstRawIn finds a raw type, at any depth")
    void firstRawInFindsARawTypeWhereverItIsWritten() {
      assertThat(probe().raw)
          .containsEntry("rawArgument", "List")
          .containsEntry("rawBound", "List")
          .containsEntry("plain", "none");
    }

    @Test
    @DisplayName("typesNamedBy names each class written, then each class it is nested in")
    void typesNamedByNamesEachClassWrittenAndEachClassItIsNestedIn() {
      assertThat(probe().named)
          .containsEntry("argument", List.of("List", "Hidden", "Subject"))
          .containsEntry("arrayComponent", List.of("Hidden", "Subject"))
          .containsEntry("plain", List.of("List", "String"));
    }

    @Test
    @DisplayName("neither search reads inside a type javac could not resolve")
    void neitherSearchReadsInsideAnUnresolvedType() {
      CapturingProcessor probe = probe();

      assertThat(probe.unreachable).containsEntry("unresolved", "none");
      assertThat(probe.raw).containsEntry("unresolved", "none");
    }

    @Test
    @DisplayName("typesNamedBy names a type javac could not resolve, and each class written in it")
    void typesNamedByReadsInsideAnUnresolvedType() {
      assertThat(probe().named)
          .containsEntry("unresolved", List.of("Missing", "Hidden", "Subject", "List"));
    }
  }

  /**
   * Contract tests for {@link ProcessorUtils#mentions}, driven through a real compilation so the
   * type mirrors are javac's own. The subject declares one method per shape; each method's single
   * parameter type is the type to search, and {@code T} the parameter to look for.
   */
  @Nested
  @DisplayName("mentions")
  class Mentions {

    /** Captures each probe method's parameter type, keyed by method name. */
    private static final class CapturingProcessor extends AbstractProcessor {
      private final Map<String, Boolean> mentionsT = new LinkedHashMap<>();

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
        TypeElement subject = processingEnv.getElementUtils().getTypeElement("com.test.Subject");
        if (subject == null) {
          return false;
        }
        TypeParameterElement t = subject.getTypeParameters().getFirst();
        for (ExecutableElement method : ElementFilter.methodsIn(subject.getEnclosedElements())) {
          TypeMirror searched = method.getParameters().getFirst().asType();
          mentionsT.put(method.getSimpleName().toString(), ProcessorUtils.mentions(searched, t));
        }
        return false;
      }
    }

    /** Compiles the subject once and hands back the processor holding the answers. */
    private CapturingProcessor probe() {
      var outer =
          JavaFileObjects.forSourceString(
              "com.test.Outer",
              """
              package com.test;
              public class Outer<X> {
                  public class Inner {}
              }
              """);
      var subject =
          JavaFileObjects.forSourceString(
              "com.test.Subject",
              """
              package com.test;
              import java.util.List;
              @SuppressWarnings("rawtypes")
              public interface Subject<T, U> {
                  void variable(T p);
                  void otherVariable(U p);
                  void argument(List<T> p);
                  void nestedArgument(List<List<T>> p);
                  void arrayComponent(T[] p);
                  void extendsWildcard(List<? extends T> p);
                  void superWildcard(List<? super T> p);
                  void unboundedWildcard(List<?> p);
                  void enclosingType(Outer<T>.Inner p);
                  void unrelated(String p);
                  void primitive(int p);
                  void rawDeclared(List p);
              }
              """);
      var processor = new CapturingProcessor();
      javac().withProcessors(processor).compile(outer, subject);
      return processor;
    }

    @Test
    @DisplayName("finds the parameter wherever it is written")
    void findsTheParameterWhereverItIsWritten() {
      assertThat(probe().mentionsT)
          .containsEntry("variable", true)
          .containsEntry("argument", true)
          .containsEntry("nestedArgument", true)
          .containsEntry("arrayComponent", true)
          .containsEntry("extendsWildcard", true)
          .containsEntry("superWildcard", true)
          .containsEntry("enclosingType", true);
    }

    @Test
    @DisplayName("answers false for a type that does not name it")
    void answersFalseForATypeThatDoesNotNameIt() {
      assertThat(probe().mentionsT)
          .containsEntry("otherVariable", false)
          .containsEntry("unboundedWildcard", false)
          .containsEntry("unrelated", false)
          .containsEntry("primitive", false);
    }

    @Test
    @DisplayName("searches every arm of an intersection bound")
    void searchesEveryArmOfAnIntersectionBound() {
      // An intersection reaches mentions through a variable's upper bound. javac's intersection
      // implements DeclaredType, so the wrong arm order would answer false here.
      var subject =
          JavaFileObjects.forSourceString(
              "com.test.Subject",
              """
              package com.test;
              import java.util.List;
              public interface Subject<T, V extends Runnable & List<T>> {}
              """);

      var processor =
          new AbstractProcessor() {
            Boolean bounded;
            Boolean unbounded;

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
              TypeElement type = processingEnv.getElementUtils().getTypeElement("com.test.Subject");
              if (type == null) {
                return false;
              }
              Element t = type.getTypeParameters().getFirst();
              Element u = type.getTypeParameters().getLast();
              TypeMirror intersection =
                  ((javax.lang.model.type.TypeVariable) u.asType()).getUpperBound();
              bounded = ProcessorUtils.mentions(intersection, t);
              unbounded = ProcessorUtils.mentions(intersection, u);
              return false;
            }
          };
      javac().withProcessors(processor).compile(subject);

      assertThat(processor.bounded).isTrue();
      assertThat(processor.unbounded).isFalse();
    }
  }

  @Test
  @DisplayName("singularClearNames gives Lombok's default spelling, then its beanspec one")
  void singularClearNamesGivesBothSpellings() {
    assertThat(ProcessorUtils.singularClearNames("tags")).containsExactly("clearTags");
    assertThat(ProcessorUtils.singularClearNames("x")).containsExactly("clearX");
    assertThat(ProcessorUtils.singularClearNames("eMails"))
        .containsExactly("clearEMails", "cleareMails");
    assertThat(ProcessorUtils.singularClearNames("URLs")).containsExactly("clearURLs");
  }

  /**
   * Contract tests for {@link ProcessorUtils#takesAnyCollection}, driven through a real compilation
   * so the type mirrors are javac's own. Each probe method's single parameter type is the type
   * asked about.
   */
  @Nested
  @DisplayName("takesAnyCollection")
  class TakesAnyCollection {

    /** Captures whether each probe parameter takes any collection, keyed by method name. */
    private static final class CapturingProcessor extends AbstractProcessor {
      private final Map<String, Boolean> takes = new LinkedHashMap<>();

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
        TypeElement subject = processingEnv.getElementUtils().getTypeElement("com.test.Subject");
        if (subject == null) {
          return false;
        }
        for (ExecutableElement method : ElementFilter.methodsIn(subject.getEnclosedElements())) {
          takes.put(
              method.getSimpleName().toString(),
              ProcessorUtils.takesAnyCollection(
                  processingEnv.getTypeUtils(),
                  processingEnv.getElementUtils(),
                  method.getParameters().getFirst().asType()));
        }
        return false;
      }
    }

    /** Compiles the subject once and hands back what each parameter came to. */
    private Map<String, Boolean> probe() {
      var subject =
          JavaFileObjects.forSourceString(
              "com.test.Subject",
              """
              package com.test;
              import java.nio.file.Path;
              import java.util.Collection;
              import java.util.List;
              import java.util.Map;
              import java.util.Optional;
              public interface Subject {
                  void extendsCollection(Collection<? extends String> p);
                  void extendsMap(Map<? extends String, ? extends Integer> p);
                  void unboundedCollection(Collection<?> p);
                  void guavaTable(
                      com.google.common.collect.Table<? extends String, ? extends String, ?> p);
                  void exactList(List<String> p);
                  void superCollection(Collection<? super String> p);
                  void halfWildMap(Map<? extends String, Integer> p);
                  void ownIterable(Path p);
                  void notAContainer(Optional<? extends String> p);
                  void primitive(int p);
              }
              """);
      var processor = new CapturingProcessor();
      javac().withProcessors(processor).compile(subject);
      return processor.takes;
    }

    @Test
    @DisplayName("takes a container every type argument of which any element type fits")
    void takesAContainerEveryArgumentOfWhichAnyElementFits() {
      assertThat(probe())
          .containsEntry("extendsCollection", true)
          .containsEntry("extendsMap", true)
          .containsEntry("unboundedCollection", true)
          .containsEntry("guavaTable", true);
    }

    @Test
    @DisplayName("refuses an exact, lower-bounded or argument-less container, or no container")
    void refusesWhatTakesNoCollectionOfAnyElements() {
      assertThat(probe())
          .containsEntry("exactList", false)
          .containsEntry("superCollection", false)
          .containsEntry("halfWildMap", false)
          .containsEntry("ownIterable", false)
          .containsEntry("notAContainer", false)
          .containsEntry("primitive", false);
    }
  }

  /**
   * Contract tests for {@link ProcessorUtils#namesTypeVariable}, driven through a real compilation
   * so the type mirrors are javac's own. Each probe method's single parameter type is the type to
   * search; the last two are read off the subject's intersection-bounded parameters instead.
   */
  @Nested
  @DisplayName("namesTypeVariable")
  class NamesTypeVariable {

    /** Captures whether each probe type names a type variable, keyed by method name. */
    private static final class CapturingProcessor extends AbstractProcessor {
      private final Map<String, Boolean> names = new LinkedHashMap<>();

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
        TypeElement subject = processingEnv.getElementUtils().getTypeElement("com.test.Subject");
        if (subject == null) {
          return false;
        }
        for (ExecutableElement method : ElementFilter.methodsIn(subject.getEnclosedElements())) {
          TypeMirror searched = method.getParameters().getFirst().asType();
          names.put(method.getSimpleName().toString(), ProcessorUtils.namesTypeVariable(searched));
        }
        for (TypeParameterElement parameter : subject.getTypeParameters().subList(1, 3)) {
          TypeMirror intersection =
              ((javax.lang.model.type.TypeVariable) parameter.asType()).getUpperBound();
          names.put(
              parameter.getSimpleName().toString(), ProcessorUtils.namesTypeVariable(intersection));
        }
        return false;
      }
    }

    /** Compiles the subject once and hands back the processor holding the answers. */
    private CapturingProcessor probe() {
      var outer =
          JavaFileObjects.forSourceString(
              "com.test.Outer",
              """
              package com.test;
              public class Outer<X> {
                  public class Inner {}
              }
              """);
      var subject =
          JavaFileObjects.forSourceString(
              "com.test.Subject",
              """
              package com.test;
              import java.util.List;
              @SuppressWarnings("rawtypes")
              public interface Subject<
                  T, V extends Runnable & List<T>, W extends Runnable & Comparable<String>> {
                  void variable(T p);
                  void argument(List<T> p);
                  void arrayComponent(T[] p);
                  void extendsWildcard(List<? extends T> p);
                  void superWildcard(List<? super T> p);
                  void enclosingType(Outer<T>.Inner p);
                  void unboundedWildcard(List<?> p);
                  void extendsWildcardOfAClass(List<? extends Number> p);
                  void superWildcardOfAClass(List<? super Number> p);
                  void enclosingClass(Outer<String>.Inner p);
                  void classArray(String[] p);
                  void unrelated(String p);
                  void primitive(int p);
                  void rawDeclared(List p);
              }
              """);
      var processor = new CapturingProcessor();
      javac().withProcessors(processor).compile(outer, subject);
      return processor;
    }

    @Test
    @DisplayName("finds a type variable wherever it is written")
    void findsATypeVariableWhereverItIsWritten() {
      assertThat(probe().names)
          .containsEntry("variable", true)
          .containsEntry("argument", true)
          .containsEntry("arrayComponent", true)
          .containsEntry("extendsWildcard", true)
          .containsEntry("superWildcard", true)
          .containsEntry("enclosingType", true)
          .containsEntry("V", true);
    }

    @Test
    @DisplayName("answers false for a type that names none")
    void answersFalseForATypeThatNamesNone() {
      assertThat(probe().names)
          .containsEntry("unboundedWildcard", false)
          .containsEntry("extendsWildcardOfAClass", false)
          .containsEntry("superWildcardOfAClass", false)
          .containsEntry("enclosingClass", false)
          .containsEntry("classArray", false)
          .containsEntry("unrelated", false)
          .containsEntry("primitive", false)
          .containsEntry("rawDeclared", false)
          .containsEntry("W", false);
    }
  }

  /** Contract tests for {@link ProcessorUtils#boundsRefusing}, against javac's own mirrors. */
  @Nested
  @DisplayName("boundsRefusing")
  class BoundsRefusing {

    /**
     * Captures, for each probe method, the bounds of its last type parameter that refuse what the
     * method's parameters bind: each parameter binds the type variable whose name it is,
     * upper-cased.
     */
    private static final class CapturingProcessor extends AbstractProcessor {
      private final Map<String, List<String>> refusing = new LinkedHashMap<>();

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
        TypeElement subject = processingEnv.getElementUtils().getTypeElement("com.test.Subject");
        if (subject == null) {
          return false;
        }
        for (ExecutableElement method : ElementFilter.methodsIn(subject.getEnclosedElements())) {
          Map<Element, TypeMirror> bindings = new LinkedHashMap<>();
          for (VariableElement parameter : method.getParameters()) {
            String named = parameter.getSimpleName().toString().toUpperCase(Locale.ROOT);
            method.getTypeParameters().stream()
                .filter(variable -> variable.getSimpleName().contentEquals(named))
                .forEach(variable -> bindings.put(variable, parameter.asType()));
          }
          TypeVariable checked = (TypeVariable) method.getTypeParameters().getLast().asType();
          refusing.put(
              method.getSimpleName().toString(),
              ProcessorUtils.boundsRefusing(processingEnv.getTypeUtils(), checked, bindings)
                  .stream()
                  .map(ProcessorUtils::simpleTypeName)
                  .toList());
        }
        return false;
      }
    }

    /** Compiles the subject once and hands back the processor holding the answers. */
    private CapturingProcessor probe() {
      var subject =
          JavaFileObjects.forSourceString(
              "com.test.Subject",
              """
              package com.test;
              import java.util.ArrayList;
              import java.util.Collection;
              import java.util.concurrent.atomic.AtomicInteger;
              @SuppressWarnings({"rawtypes", "serial"})
              public interface Subject<U extends Integer, V> {
                  class Tags extends ArrayList {}
                  record Money(long cents) implements Comparable {
                      public int compareTo(Object other) { return 0; }
                  }
                  <T extends Number> void within(Integer t);
                  <T extends Number> void outside(String t);
                  <T extends Comparable<T>> void selfBoundWithin(String t);
                  <T extends Comparable<T>> void selfBoundOutside(Object t);
                  <A, B extends A> void peerBoundWithin(Number a, Integer b);
                  <A, B extends A> void peerBoundOutside(Integer a, Number b);
                  <T extends Number & Comparable<T>> void intersectionWithin(Integer t);
                  <T extends Number & Comparable<T>> void intersectionOutsideOneArm(AtomicInteger t);
                  <T extends Number> void boundedVariableWithin(U t);
                  <T extends Number> void unboundedVariableOutside(V t);
                  <A, B extends A> void peerUnbound(Integer b);
                  <T extends Collection<?>> void rawToReifiable(Tags t);
                  <T extends Collection<? extends Object>> void rawToExtendsObject(Tags t);
                  <T extends Collection<? extends Number>> void rawToBoundedWildcard(Tags t);
                  <A, T extends Collection<? extends A>> void rawToVariableWildcard(Tags t);
                  <T extends Comparable<T>> void rawUnchecked(Money t);
              }
              """);
      var processor = new CapturingProcessor();
      javac().withProcessors(processor).compile(subject);
      return processor;
    }

    @Test
    @DisplayName("admits a binding within every bound, read with every binding in place")
    void admitsABindingWithinEveryBound() {
      assertThat(probe().refusing)
          .containsEntry("within", List.of())
          .containsEntry("selfBoundWithin", List.of())
          .containsEntry("peerBoundWithin", List.of())
          .containsEntry("intersectionWithin", List.of())
          .containsEntry("boundedVariableWithin", List.of())
          // javac converts a raw ArrayList to the reifiable Collection<?> without a warning, and
          // reads a wildcard bounded by Object alone as unbounded.
          .containsEntry("rawToReifiable", List.of())
          .containsEntry("rawToExtendsObject", List.of());
    }

    @Test
    @DisplayName("hands back each bound that refuses, read with every binding in place")
    void handsBackEachBoundThatRefuses() {
      assertThat(probe().refusing)
          .containsEntry("outside", List.of("Number"))
          .containsEntry("selfBoundOutside", List.of("Comparable<Object>"))
          .containsEntry("peerBoundOutside", List.of("Integer"))
          .containsEntry("intersectionOutsideOneArm", List.of("Comparable<AtomicInteger>"))
          .containsEntry("unboundedVariableOutside", List.of("Number"))
          // A raw Comparable reaches Comparable<Money> only through an unchecked conversion, and
          // so does a raw ArrayList reach Collection<? extends Number>, or one bounded by a
          // variable.
          .containsEntry("rawUnchecked", List.of("Comparable<Subject.Money>"))
          .containsEntry("rawToBoundedWildcard", List.of("Collection<? extends Number>"))
          .containsEntry("rawToVariableWildcard", List.of("Collection<? extends A>"))
          // A is bound to nothing here, so B's bound reads as A itself, which Integer is not.
          .containsEntry("peerUnbound", List.of("A"));
    }

    @Test
    @DisplayName("rejects a variable the bindings hold nothing for")
    void rejectsAVariableTheBindingsHoldNothingFor() {
      var processor =
          new AbstractProcessor() {
            Throwable thrown;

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
              TypeElement subject =
                  processingEnv.getElementUtils().getTypeElement("com.test.Subject");
              if (subject == null) {
                return false;
              }
              TypeVariable variable =
                  (TypeVariable) subject.getTypeParameters().getFirst().asType();
              thrown =
                  catchThrowable(
                      () ->
                          ProcessorUtils.boundsRefusing(
                              processingEnv.getTypeUtils(), variable, Map.of()));
              return false;
            }
          };
      javac()
          .withProcessors(processor)
          .compile(
              JavaFileObjects.forSourceString(
                  "com.test.Subject",
                  """
                  package com.test;
                  public interface Subject<T extends Number> {}
                  """));
      assertThat(processor.thrown)
          .isInstanceOf(IllegalArgumentException.class)
          .hasMessage("no binding for type parameter 'T' of 'Subject'");
    }
  }

  /** Contract tests for {@link ProcessorUtils#sumTypeAsNamedBy}, against javac's own mirrors. */
  @Nested
  @DisplayName("sumTypeAsNamedBy")
  class SumTypeAsNamedBy {

    /** Captures the answer for each permitted subtype, keyed by its simple name. */
    private static final class CapturingProcessor extends AbstractProcessor {
      private final Map<String, String> named = new LinkedHashMap<>();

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
        var elements = processingEnv.getElementUtils();
        TypeElement shape = elements.getTypeElement("com.test.Shape");
        if (shape == null) {
          return false;
        }
        for (String subtypeName : List.of("com.test.Circle", "com.test.Tagged", "com.test.Loose")) {
          TypeElement subtype = elements.getTypeElement(subtypeName);
          named.put(
              subtype.getSimpleName().toString(),
              ProcessorUtils.sumTypeAsNamedBy(shape, subtype).toString());
        }
        return false;
      }
    }

    @Test
    @DisplayName("answers with the sum type as the subtype's own clause names it")
    void answersWithTheClausesInstantiation() {
      var sources =
          JavaFileObjects.forSourceString(
              "com.test.Shape",
              """
              package com.test;
              public sealed interface Shape<T> permits Circle, Tagged {}
              """);
      var circle =
          JavaFileObjects.forSourceString(
              "com.test.Circle",
              """
              package com.test;
              // Serializable first, so the scan passes an interface that is not the sum type.
              public record Circle<T>(T tag) implements java.io.Serializable, Shape<T> {}
              """);
      var tagged =
          JavaFileObjects.forSourceString(
              "com.test.Tagged",
              """
              package com.test;
              public record Tagged(String label) implements Shape<String> {}
              """);
      // Not permitted by Shape at all: the clause it would be found in does not name it, which is
      // the shape a subtype whose clause fails to resolve presents.
      var loose =
          JavaFileObjects.forSourceString(
              "com.test.Loose",
              """
              package com.test;
              public record Loose(String v) {}
              """);

      var processor = new CapturingProcessor();
      javac().withProcessors(processor).compile(sources, circle, tagged, loose);

      assertThat(processor.named)
          .containsEntry("Circle", "com.test.Shape<T>")
          .containsEntry("Tagged", "com.test.Shape<java.lang.String>")
          // Nothing to read, so the sum type answers for itself rather than null.
          .containsEntry("Loose", "com.test.Shape<T>");
    }
  }

  /**
   * Contract tests for {@link ProcessorUtils#carriesInstantiation}, against javac's own mirrors.
   *
   * <p>The subject declares one field per shape; each field's type is the type to ask about. The
   * member-of-a-generic-outer case is the one worth having: {@code Holder} carries no arguments of
   * its own, so a reader asking only for those calls it uninstantiated and hands its members back
   * speaking the outer's variables.
   */
  @Nested
  @DisplayName("carriesInstantiation")
  class CarriesInstantiation {

    /** Captures the answer for each probe field, keyed by field name. */
    private static final class CapturingProcessor extends AbstractProcessor {
      private final Map<String, Boolean> carries = new LinkedHashMap<>();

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
        TypeElement subject = processingEnv.getElementUtils().getTypeElement("com.test.Subject");
        if (subject == null) {
          return false;
        }
        for (VariableElement field : ElementFilter.fieldsIn(subject.getEnclosedElements())) {
          carries.put(
              field.getSimpleName().toString(),
              ProcessorUtils.carriesInstantiation((DeclaredType) field.asType()));
        }
        return false;
      }
    }

    @Test
    @DisplayName("reads the whole enclosing chain, not the type's own arguments alone")
    void readsTheEnclosingChain() {
      var outer =
          JavaFileObjects.forSourceString(
              "com.test.Outer",
              """
              package com.test;
              public class Outer<X> {
                public class Holder {}
                public static class Nested {}
              }
              """);
      var plain =
          JavaFileObjects.forSourceString(
              "com.test.Plain",
              """
              package com.test;
              public class Plain {}
              """);
      var subject =
          JavaFileObjects.forSourceString(
              "com.test.Subject",
              """
              package com.test;
              import java.util.List;
              @SuppressWarnings({"rawtypes", "unused"})
              public class Subject {
                List<String> parameterised;
                List raw;
                Plain nonGeneric;
                Outer<List<String>>.Holder memberOfGenericOuter;
                Outer.Nested staticallyNested;
              }
              """);

      var processor = new CapturingProcessor();
      javac().withProcessors(processor).compile(outer, plain, subject);

      assertThat(processor.carries)
          .containsEntry("parameterised", true)
          // Raw and non-generic both have nothing to substitute, and asMemberOf would erase the
          // first rather than leave it alone.
          .containsEntry("raw", false)
          .containsEntry("nonGeneric", false)
          // Holder declares no parameters; the instantiation is entirely its outer's.
          .containsEntry("memberOfGenericOuter", true)
          // A static nested class has no enclosing instance type, so the outer cannot reach it.
          .containsEntry("staticallyNested", false);
    }
  }

  /**
   * Contract tests for {@link ProcessorUtils#typeNameOf} and {@link ProcessorUtils#typeVariableOf},
   * driven through a real compilation so the mirrors carry the annotations javac attached. The
   * subject declares one field per shape; each field's type is the type to name.
   */
  @Nested
  @DisplayName("typeNameOf and typeVariableOf")
  class TypeNames {

    /** Renders each probe field's type, keyed by field name, plus the subject's type parameters. */
    private static final class CapturingProcessor extends AbstractProcessor {
      private final Map<String, String> names = new LinkedHashMap<>();
      private final Map<String, String> variables = new LinkedHashMap<>();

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
        Elements elements = processingEnv.getElementUtils();
        TypeElement subject = elements.getTypeElement("com.test.Subject");
        if (subject == null) {
          return false;
        }
        for (VariableElement field : ElementFilter.fieldsIn(subject.getEnclosedElements())) {
          names.put(
              field.getSimpleName().toString(),
              ProcessorUtils.typeNameOf(processingEnv.getTypeUtils(), elements, field.asType())
                  .toString());
        }
        for (TypeParameterElement parameter : subject.getTypeParameters()) {
          variables.put(
              parameter.getSimpleName().toString(),
              render(processingEnv.getTypeUtils(), elements, parameter));
        }
        return false;
      }

      /** The declaration as the generated file would write it: annotations, name, then bounds. */
      private static String render(Types types, Elements elements, TypeParameterElement parameter) {
        TypeVariableName variable =
            ProcessorUtils.typeVariableOf(types, elements, parameter, "com.test");
        StringBuilder out = new StringBuilder();
        variable.annotations().forEach(annotation -> out.append(annotation).append(" "));
        out.append(variable.name());
        variable.bounds().forEach(bound -> out.append(" extends ").append(bound));
        return out.toString();
      }
    }

    /** Compiles the subject once and hands back the processor holding the rendered names. */
    private CapturingProcessor probe() {
      var outer =
          JavaFileObjects.forSourceString(
              "com.test.Outer",
              """
              package com.test;
              public class Outer<X> {
                  public class Inner {}
                  public class Pair<Y> {}
                  public static class Nested {}
              }
              """);
      var plain =
          JavaFileObjects.forSourceString(
              "com.test.Plain",
              """
              package com.test;
              public class Plain {
                  public class Member {}
                  public class Held<Y> {}
              }
              """);
      var subject =
          JavaFileObjects.forSourceString(
              "com.test.Subject",
              """
              package com.test;
              import java.util.List;
              import java.util.Map;
              import org.jspecify.annotations.Nullable;
              @SuppressWarnings("unused")
              public class Subject<T extends @Nullable Object, U extends @Nullable Number, V> {
                  String plain;
                  @Nullable String annotated;
                  List<@Nullable String> annotatedArgument;
                  @Nullable List<String> annotatedWhole;
                  Map<@Nullable String, List<@Nullable Integer>> annotatedDeeply;
                  String @Nullable [] annotatedArray;
                  @Nullable String[] annotatedComponent;
                  int @Nullable [] annotatedPrimitiveArray;
                  int primitive;
                  List<? extends @Nullable Number> extendsWildcard;
                  List<? super @Nullable String> superWildcard;
                  List<?> unboundedWildcard;
                  @Nullable T annotatedVariable;
                  T plainVariable;
                  Outer<@Nullable String>.Inner memberOfAnnotatedOuter;
                  Outer<@Nullable String>.Pair<Integer> parameterisedMemberOfAnnotatedOuter;
                  Outer.Nested staticallyNested;
                  @Nullable Plain.Member annotatedEnclosing;
                  @Nullable Plain.Held<String> annotatedEnclosingOfGeneric;
                  Plain.Member plainEnclosing;
              }
              """);
      var processor = new CapturingProcessor();
      javac().withProcessors(processor).compile(outer, plain, subject);
      return processor;
    }

    @Test
    @DisplayName("keeps an annotation written on the type itself, and adds none where none was")
    void keepsAnAnnotationWrittenOnTheTypeItself() {
      assertThat(probe().names)
          .containsEntry("plain", "java.lang.String")
          .containsEntry("annotated", "java.lang. @org.jspecify.annotations.Nullable String")
          .containsEntry("primitive", "int")
          .containsEntry("staticallyNested", "com.test.Outer.Nested");
    }

    @Test
    @DisplayName("keeps an annotation on a type argument at any depth")
    void keepsAnAnnotationOnATypeArgument() {
      assertThat(probe().names)
          .containsEntry(
              "annotatedArgument",
              "java.util.List<java.lang. @org.jspecify.annotations.Nullable String>")
          .containsEntry(
              "annotatedWhole",
              "java.util. @org.jspecify.annotations.Nullable List<java.lang.String>")
          .containsEntry(
              "annotatedDeeply",
              "java.util.Map<java.lang. @org.jspecify.annotations.Nullable String,"
                  + " java.util.List<java.lang. @org.jspecify.annotations.Nullable Integer>>");
    }

    @Test
    @DisplayName("keeps the array and its component apart")
    void keepsTheArrayAndItsComponentApart() {
      // `String @Nullable []` is a nullable array of non-null elements; `@Nullable String[]` is a
      // non-null array of nullable ones. Collapsing them would invert one of the two.
      assertThat(probe().names)
          .containsEntry("annotatedArray", "java.lang.String @org.jspecify.annotations.Nullable []")
          .containsEntry(
              "annotatedComponent", "java.lang. @org.jspecify.annotations.Nullable String[]")
          .containsEntry("annotatedPrimitiveArray", "int @org.jspecify.annotations.Nullable []");
    }

    @Test
    @DisplayName("keeps an annotation on either wildcard bound, and leaves an unbounded one alone")
    void keepsAnAnnotationOnAWildcardBound() {
      assertThat(probe().names)
          .containsEntry(
              "extendsWildcard",
              "java.util.List<? extends java.lang. @org.jspecify.annotations.Nullable Number>")
          .containsEntry(
              "superWildcard",
              "java.util.List<? super java.lang. @org.jspecify.annotations.Nullable String>")
          .containsEntry("unboundedWildcard", "java.util.List<?>");
    }

    @Test
    @DisplayName("keeps an annotation on a type variable's use")
    void keepsAnAnnotationOnATypeVariableUse() {
      assertThat(probe().names)
          .containsEntry("annotatedVariable", "@org.jspecify.annotations.Nullable T")
          .containsEntry("plainVariable", "T");
    }

    @Test
    @DisplayName("keeps an annotation on an enclosing type's argument")
    void keepsAnAnnotationOnAnEnclosingTypesArgument() {
      assertThat(probe().names)
          .containsEntry(
              "memberOfAnnotatedOuter",
              "com.test.Outer<java.lang. @org.jspecify.annotations.Nullable String>.Inner")
          .containsEntry(
              "parameterisedMemberOfAnnotatedOuter",
              "com.test.Outer<java.lang. @org.jspecify.annotations.Nullable String>"
                  + ".Pair<java.lang.Integer>");
    }

    @Test
    @DisplayName("keeps an annotation on the enclosing type itself")
    void keepsAnAnnotationOnTheEnclosingTypeItself() {
      // `@Nullable Plain.Member` annotates Plain, not Member: javac hangs it on the enclosing
      // type, and naming the nesting from the element alone carries none of it.
      assertThat(probe().names)
          .containsEntry(
              "annotatedEnclosing", "com.test. @org.jspecify.annotations.Nullable Plain. Member")
          .containsEntry(
              "annotatedEnclosingOfGeneric",
              "com.test. @org.jspecify.annotations.Nullable Plain. Held<java.lang.String>")
          // An unannotated enclosing rebuilds to exactly the name it had.
          .containsEntry("plainEnclosing", "com.test.Plain.Member");
    }

    @Test
    @DisplayName("keeps an annotated Object bound that javapoet would otherwise strip")
    void keepsAnAnnotatedObjectBound() {
      // `<T extends @Nullable Object>` is the declaration that admits a nullable instantiation.
      // Stripping the bound narrows the generated type below the type it wraps.
      assertThat(probe().variables)
          .containsEntry("T", "T extends java.lang. @org.jspecify.annotations.Nullable Object")
          .containsEntry("U", "U extends java.lang. @org.jspecify.annotations.Nullable Number")
          // A bare Object bound is still stripped: it is the implicit one, and writing it back
          // would be noise.
          .containsEntry("V", "V");
    }

    @Test
    @DisplayName("leaves an annotation written on the type parameter itself behind")
    void leavesAnAnnotationOnTheTypeParameterItselfBehind() {
      // One TypeVariableName both declares a parameter and is written wherever that parameter is
      // named, and generators reuse the same one for both. `Box<@Marked T>` is rejected outright
      // - "annotation @Marked not applicable in this type context" - so carrying a declaration
      // annotation would emit source the consuming build cannot compile. The bound, which is
      // where JSpecify states nullability, is copied.
      var subject =
          JavaFileObjects.forSourceString(
              "com.test.Subject",
              """
              package com.test;
              import java.lang.annotation.ElementType;
              import java.lang.annotation.Target;
              import org.jspecify.annotations.Nullable;
              public class Subject<@Subject.Marked T extends @Nullable Object> {
                  @Target(ElementType.TYPE_PARAMETER)
                  public @interface Marked {}
              }
              """);
      var processor = new CapturingProcessor();
      javac().withProcessors(processor).compile(subject);

      assertThat(processor.variables)
          .containsEntry("T", "T extends java.lang. @org.jspecify.annotations.Nullable Object");
    }

    @Test
    @DisplayName("leaves a type javapoet has no name for to javapoet")
    void leavesATypeJavapoetHasNoNameForToJavapoet() {
      // An intersection reaches here through a variable's upper bound. It implements DeclaredType,
      // so dispatching on the interface rather than the kind would ask one for a class element it
      // does not have instead of leaving javapoet to refuse it.
      var subject =
          JavaFileObjects.forSourceString(
              "com.test.Subject",
              """
              package com.test;
              import java.util.List;
              public interface Subject<V extends Runnable & List<String>> {}
              """);

      var processor =
          new AbstractProcessor() {
            Throwable thrown;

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
              TypeElement type = processingEnv.getElementUtils().getTypeElement("com.test.Subject");
              if (type == null) {
                return false;
              }
              TypeMirror intersection =
                  ((javax.lang.model.type.TypeVariable)
                          type.getTypeParameters().getFirst().asType())
                      .getUpperBound();
              thrown =
                  catchThrowable(
                      () ->
                          ProcessorUtils.typeNameOf(
                              processingEnv.getTypeUtils(),
                              processingEnv.getElementUtils(),
                              intersection));
              return false;
            }
          };
      javac().withProcessors(processor).compile(subject);

      assertThat(processor.thrown).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("without a package, keeps what some file could name and leaves off the rest")
    void withoutAPackageKeepsWhatSomeFileCouldName() {
      // A generator that does not know its package names with the form that takes none: a
      // package-private annotation can be written from its own package, where such a file lands,
      // while an unresolved, private or deprecated one could not be written cleanly anywhere.
      var subject =
          JavaFileObjects.forSourceString(
              "com.test.Subject",
              """
              package com.test;
              import java.lang.annotation.ElementType;
              import java.lang.annotation.Target;
              @SuppressWarnings("unused")
              public class Subject {
                  @Target(ElementType.TYPE_USE)
                  private @interface Hidden {}
                  @Missing String unresolved;
                  @Local String local;
                  @Hidden String hidden;
                  @Old String old;
              }
              @Target(ElementType.TYPE_USE)
              @interface Local {}
              @Deprecated
              @Target(ElementType.TYPE_USE)
              @interface Old {}
              """);
      var processor = new CapturingProcessor();
      javac().withProcessors(processor).compile(subject);

      assertThat(processor.names)
          .containsEntry("unresolved", "java.lang.String")
          .containsEntry("local", "java.lang. @com.test.Local String")
          .containsEntry("hidden", "java.lang.String")
          .containsEntry("old", "java.lang.String");
    }

    @Test
    @DisplayName("names a type javac could not resolve the way a resolved one is named")
    void namesAnUnresolvedTypeTheWayAResolvedOneIsNamed() {
      // A processor runs before every type is resolvable, so an ERROR type reaches the walk. It
      // is a declared type that javac could not find, and naming it as one is what lets a
      // generator emit the name the author wrote and let the next round settle it.
      var subject =
          JavaFileObjects.forSourceString(
              "com.test.Subject",
              """
              package com.test;
              @SuppressWarnings("unused")
              public class Subject {
                  Missing unresolved;
              }
              """);

      var processor = new CapturingProcessor();
      javac().withProcessors(processor).compile(subject);

      assertThat(processor.names).containsEntry("unresolved", "Missing");
    }
  }

  /**
   * Contract tests for how each naming form reads a deprecation: a form given the round's {@link
   * Elements} reads a javadoc {@code @deprecated} tag as well as {@code @Deprecated}, and one given
   * none reads {@code @Deprecated} alone. Both leave off what they read as deprecated.
   */
  @Nested
  @DisplayName("how each naming form reads a deprecation")
  class DeprecationReading {

    /** Renders each probe under each form, keyed "form.probe". */
    private static final class CapturingProcessor extends AbstractProcessor {
      private final Map<String, String> names = new LinkedHashMap<>();

      @Override
      public Set<String> getSupportedAnnotationTypes() {
        return Set.of("*");
      }

      @Override
      public SourceVersion getSupportedSourceVersion() {
        return SourceVersion.latestSupported();
      }

      @Override
      @SuppressWarnings("removal") // exercises the deprecated methods until their removal
      public boolean process(Set<? extends TypeElement> annotations, RoundEnvironment round) {
        Elements elements = processingEnv.getElementUtils();
        Types types = processingEnv.getTypeUtils();
        TypeElement subject = elements.getTypeElement("com.test.Subject");
        if (subject == null) {
          return false;
        }
        for (VariableElement field : ElementFilter.fieldsIn(subject.getEnclosedElements())) {
          String name = field.getSimpleName().toString();
          TypeMirror type = field.asType();
          names.put("plain." + name, ProcessorUtils.typeNameOf(type).toString());
          names.put("plainRead." + name, ProcessorUtils.typeNameOf(elements, type).toString());
          names.put(
              "plainTyped." + name, ProcessorUtils.typeNameOf(types, elements, type).toString());
          names.put("packaged." + name, ProcessorUtils.typeNameOf(type, "com.test").toString());
          names.put(
              "packagedRead." + name,
              ProcessorUtils.typeNameOf(elements, type, "com.test").toString());
          names.put(
              "packagedTyped." + name,
              ProcessorUtils.typeNameOf(types, elements, type, "com.test").toString());
          TypeMirror argument = ((DeclaredType) type).getTypeArguments().getFirst();
          names.put(
              "resolved." + name,
              ProcessorUtils.resolvedTypeNameOf(argument, "com.test").toString());
          names.put(
              "resolvedRead." + name,
              ProcessorUtils.resolvedTypeNameOf(elements, argument, "com.test").toString());
          names.put(
              "resolvedTyped." + name,
              ProcessorUtils.resolvedTypeNameOf(types, elements, argument, "com.test").toString());
        }
        TypeParameterElement parameter = subject.getTypeParameters().getFirst();
        names.put("plainVariable.T", bounds(ProcessorUtils.typeVariableOf(parameter)));
        names.put("variable.T", bounds(ProcessorUtils.typeVariableOf(parameter, "com.test")));
        names.put(
            "variableRead.T",
            bounds(ProcessorUtils.typeVariableOf(elements, parameter, "com.test")));
        names.put(
            "variableTyped.T",
            bounds(ProcessorUtils.typeVariableOf(types, elements, parameter, "com.test")));
        DeclaredType owner = (DeclaredType) subject.asType();
        for (ExecutableElement method : ElementFilter.methodsIn(subject.getEnclosedElements())) {
          TypeMirror read =
              ProcessorUtils.memberOf(processingEnv.getTypeUtils(), owner, method).getReturnType();
          String name = method.getSimpleName().toString();
          names.put(
              "member." + name,
              ProcessorUtils.typeNameOf(read, method.getReturnType(), owner, "com.test")
                  .toString());
          names.put(
              "memberRead." + name,
              ProcessorUtils.typeNameOf(elements, read, method.getReturnType(), owner, "com.test")
                  .toString());
          names.put(
              "memberTyped." + name,
              ProcessorUtils.typeNameOf(
                      types, elements, read, method.getReturnType(), owner, "com.test")
                  .toString());
        }
        return false;
      }

      private static String bounds(TypeVariableName variable) {
        return variable.bounds().toString();
      }
    }

    /** The rendered names, from one compilation every test here shares. */
    private static final Map<String, String> NAMES = probe();

    private static Map<String, String> probe() {
      var processor = new CapturingProcessor();
      Compilation compilation =
          javac()
              .withProcessors(processor)
              .compile(
                  typeUse(
                      "com.test.Old",
                      """
                      /**
                       * A mark deprecated by its javadoc alone.
                       *
                       * @deprecated mark nothing
                       */
                      """),
                  typeUse("com.test.Dep", "@Deprecated\n"),
                  typeUse("com.test.Fine", ""),
                  JavaFileObjects.forSourceString(
                      "com.test.Typed",
                      """
                      package com.test;
                      import java.lang.annotation.ElementType;
                      import java.lang.annotation.Target;
                      @Target(ElementType.TYPE_USE)
                      public @interface Typed { Class<? extends CharSequence> value(); }
                      """),
                  JavaFileObjects.forSourceString(
                      "com.test.Subject",
                      """
                      package com.test;
                      import java.util.List;
                      @SuppressWarnings({"deprecation", "unused"})
                      public abstract class Subject<T extends @Old @Fine Object> {
                          List<? extends @Old @Fine String> tagged;
                          List<? extends @Dep @Fine String> marked;
                          List<? extends @Typed(String.class) String> typed;
                          List<?> any;
                          abstract @Old @Fine T value();
                      }
                      """));
      assertThat(compilation).succeeded();
      return processor.names;
    }

    private static JavaFileObject typeUse(String qualifiedName, String header) {
      String simpleName = qualifiedName.substring(qualifiedName.lastIndexOf('.') + 1);
      return JavaFileObjects.forSourceString(
          qualifiedName,
          """
          package com.test;
          import java.lang.annotation.ElementType;
          import java.lang.annotation.Target;
          %s@Target(ElementType.TYPE_USE)
          public @interface %s {}
          """
              .formatted(header, simpleName));
    }

    private static final String FINE = "@com.test.Fine";
    private static final String OLD = "@com.test.Old";

    /** {@code java.lang.String} carrying the given annotations, as javapoet writes it. */
    private static String string(String annotations) {
      return "java.lang. " + annotations + " String";
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"Read", "Typed"})
    @DisplayName("a form given Elements leaves off an annotation a javadoc tag alone deprecates")
    void aFormGivenElementsReadsTheJavadocTag(String reading) {
      assertThat(NAMES.get("plain" + reading + ".tagged"))
          .isEqualTo("java.util.List<? extends " + string(FINE) + ">");
      assertThat(NAMES.get("packaged" + reading + ".tagged"))
          .isEqualTo("java.util.List<? extends " + string(FINE) + ">");
      assertThat(NAMES.get("resolved" + reading + ".tagged")).isEqualTo(string(FINE));
      assertThat(NAMES.get("variable" + reading + ".T"))
          .isEqualTo("[java.lang. " + FINE + " Object]");
      assertThat(NAMES.get("member" + reading + ".value")).isEqualTo(FINE + " T");
    }

    @Test
    @DisplayName("a form given no Elements keeps it, as it reads @Deprecated alone")
    void aFormGivenNoElementsKeepsIt() {
      String both = OLD + " " + FINE;
      assertThat(NAMES.get("plain.tagged"))
          .isEqualTo("java.util.List<? extends " + string(both) + ">");
      assertThat(NAMES.get("packaged.tagged"))
          .isEqualTo("java.util.List<? extends " + string(both) + ">");
      assertThat(NAMES.get("resolved.tagged")).isEqualTo(string(both));
      assertThat(NAMES.get("plainVariable.T")).isEqualTo("[java.lang. " + both + " Object]");
      assertThat(NAMES.get("variable.T")).isEqualTo("[java.lang. " + both + " Object]");
      assertThat(NAMES.get("member.value")).isEqualTo(both + " T");
    }

    @Test
    @DisplayName("every form leaves off an annotation @Deprecated marks")
    void everyFormLeavesOffWhatDeprecatedMarks() {
      for (String form :
          List.of(
              "plain", "plainRead", "plainTyped", "packaged", "packagedRead", "packagedTyped")) {
        assertThat(NAMES.get(form + ".marked"))
            .as(form)
            .isEqualTo("java.util.List<? extends " + string(FINE) + ">");
      }
      for (String form : List.of("resolved", "resolvedRead", "resolvedTyped")) {
        assertThat(NAMES.get(form + ".marked")).as(form).isEqualTo(string(FINE));
      }
    }

    @Test
    @DisplayName("every form keeps a class value its member's bound takes")
    void everyFormKeepsAClassValueItsMemberTakes() {
      // Only the forms given Types read the bound, and a class value written in source meets it.
      String typed = string("@com.test.Typed(java.lang.String.class)");
      for (String form :
          List.of(
              "plain", "plainRead", "plainTyped", "packaged", "packagedRead", "packagedTyped")) {
        assertThat(NAMES.get(form + ".typed"))
            .as(form)
            .isEqualTo("java.util.List<? extends " + typed + ">");
      }
      for (String form : List.of("resolved", "resolvedRead", "resolvedTyped")) {
        assertThat(NAMES.get(form + ".typed")).as(form).isEqualTo(typed);
      }
    }

    @Test
    @DisplayName("a form given Types leaves off a class value whose bound names a missing type")
    @SuppressWarnings("removal") // sets the form with no Types beside the one that replaces it
    void aFormGivenTypesLeavesOffABoundItCannotRead(@TempDir Path tmp) throws IOException {
      // Subject's class file was compiled against a Tagged whose member takes any class. The
      // classpath here has a Tagged bounding it by Gone, which Strong implements, and Gone's class
      // file is missing, so javac cannot tell whether Strong meets the bound. Asked, it would throw
      // where it completes Gone among Strong's supertypes; the walk sees the missing type, leaves
      // the annotation off and asks nothing.
      Compilation library =
          javac()
              .compile(
                  JavaFileObjects.forSourceString(
                      "com.lib.Tagged",
                      """
                      package com.lib;
                      import java.lang.annotation.ElementType;
                      import java.lang.annotation.Target;
                      @Target(ElementType.TYPE_USE)
                      public @interface Tagged { Class<?> value(); }
                      """),
                  JavaFileObjects.forSourceString(
                      "com.lib.Gone", "package com.lib; public interface Gone {}"),
                  JavaFileObjects.forSourceString(
                      "com.lib.Strong", "package com.lib; public class Strong implements Gone {}"),
                  JavaFileObjects.forSourceString(
                      "com.lib.Subject",
                      """
                      package com.lib;
                      public class Subject { public @Tagged(Strong.class) String field; }
                      """));
      assertThat(library).succeeded();
      Compilation version =
          javac()
              .compile(
                  JavaFileObjects.forSourceString(
                      "com.lib.Tagged",
                      """
                      package com.lib;
                      import java.lang.annotation.ElementType;
                      import java.lang.annotation.Target;
                      @Target(ElementType.TYPE_USE)
                      public @interface Tagged { Class<? extends Gone> value(); }
                      """),
                  JavaFileObjects.forSourceString(
                      "com.lib.Gone", "package com.lib; public interface Gone {}"));
      assertThat(version).succeeded();
      Path versionClasses = classDirectory(version, Files.createDirectory(tmp.resolve("version")));
      Path libraryClasses = classDirectory(library, Files.createDirectory(tmp.resolve("library")));
      Files.delete(versionClasses.resolve("com/lib/Gone.class"));
      Files.delete(libraryClasses.resolve("com/lib/Gone.class"));
      Map<String, String> names = new LinkedHashMap<>();
      var reader =
          new AbstractProcessor() {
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
              TypeElement subject =
                  processingEnv.getElementUtils().getTypeElement("com.lib.Subject");
              if (subject != null && names.isEmpty()) {
                TypeMirror type =
                    ElementFilter.fieldsIn(subject.getEnclosedElements()).getFirst().asType();
                names.put(
                    "field",
                    ProcessorUtils.typeNameOf(
                            processingEnv.getTypeUtils(),
                            processingEnv.getElementUtils(),
                            type,
                            "com.lib")
                        .toString());
                names.put(
                    "untyped",
                    ProcessorUtils.typeNameOf(processingEnv.getElementUtils(), type, "com.lib")
                        .toString());
              }
              return false;
            }
          };

      Compilation compilation =
          javac()
              .withClasspath(classpathWith(versionClasses, libraryClasses))
              .withProcessors(reader)
              .compile(
                  JavaFileObjects.forSourceString(
                      "com.use.Use", "package com.use; class Use { com.lib.Subject subject; }"));

      assertThat(compilation).succeeded();
      // The form with no Types reads no bound, and keeps it.
      assertThat(names)
          .containsExactly(
              Map.entry("field", "java.lang.String"),
              Map.entry("untyped", "java.lang. @com.lib.Tagged(com.lib.Strong.class) String"));
    }

    @ParameterizedTest(name = "{0} refuses a null {1}")
    @MethodSource("nullUtilities")
    @DisplayName("each form given Types refuses a null Types or Elements, naming it")
    void eachFormGivenTypesRefusesNullUtilities(String form, String named, ThrowingCallable call) {
      // Refused before anything is named, so no type the walk would have met has to carry an
      // annotation with a class value for the null to show.
      assertThatNullPointerException().isThrownBy(call).withMessage(named);
    }

    static Stream<Arguments> nullUtilities() {
      Types types = unread(Types.class);
      Elements elements = unread(Elements.class);
      TypeMirror type = unread(TypeMirror.class);
      TypeParameterElement parameter = unread(TypeParameterElement.class);
      DeclaredType owner = unread(DeclaredType.class);
      return Stream.of(
          arguments(
              "typeNameOf", "types", call(() -> ProcessorUtils.typeNameOf(null, elements, type))),
          arguments(
              "typeNameOf", "elements", call(() -> ProcessorUtils.typeNameOf(types, null, type))),
          arguments(
              "packaged typeNameOf",
              "types",
              call(() -> ProcessorUtils.typeNameOf(null, elements, type, "p"))),
          arguments(
              "packaged typeNameOf",
              "elements",
              call(() -> ProcessorUtils.typeNameOf(types, null, type, "p"))),
          arguments(
              "member typeNameOf",
              "types",
              call(() -> ProcessorUtils.typeNameOf(null, elements, type, type, owner, "p"))),
          arguments(
              "member typeNameOf",
              "elements",
              call(() -> ProcessorUtils.typeNameOf(types, null, type, type, owner, "p"))),
          arguments(
              "resolvedTypeNameOf",
              "types",
              call(() -> ProcessorUtils.resolvedTypeNameOf(null, elements, type, "p"))),
          arguments(
              "resolvedTypeNameOf",
              "elements",
              call(() -> ProcessorUtils.resolvedTypeNameOf(types, null, type, "p"))),
          arguments(
              "typeVariableOf",
              "types",
              call(() -> ProcessorUtils.typeVariableOf(null, elements, parameter, "p"))),
          arguments(
              "typeVariableOf",
              "elements",
              call(() -> ProcessorUtils.typeVariableOf(types, null, parameter, "p"))));
    }

    /** A call, typed so that a row can hold it. */
    private static ThrowingCallable call(ThrowingCallable call) {
      return call;
    }

    @Test
    @DisplayName("each resolved form names a wildcard standing for anything Object")
    void eachResolvedFormNamesAnUnboundedWildcardObject() {
      for (String form : List.of("resolved", "resolvedRead", "resolvedTyped")) {
        assertThat(NAMES.get(form + ".any")).as(form).isEqualTo("java.lang.Object");
      }
    }
  }

  /**
   * Contract tests for {@link ProcessorUtils#memberSuppression}, the {@code
   * writtenTypesSuppression} form that takes type parameters, and {@link
   * ProcessorUtils#rebuildCalls}: a deprecated bound or called member draws the lint a deprecated
   * written type does.
   */
  @Nested
  @DisplayName("memberSuppression and rebuildCalls")
  class MemberSuppression {

    /** Renders each suppression and the rebuild's calls, keyed by what was asked. */
    private static final class CapturingProcessor extends AbstractProcessor {
      private final Map<String, String> rendered = new LinkedHashMap<>();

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
        Elements elements = processingEnv.getElementUtils();
        TypeElement subject = elements.getTypeElement("com.test.Subject");
        if (subject == null) {
          return false;
        }
        TypeMirror string = elements.getTypeElement("java.lang.String").asType();
        for (TypeElement type : ElementFilter.typesIn(subject.getEnclosedElements())) {
          rendered.put(
              "bounds." + type.getSimpleName(),
              ProcessorUtils.writtenTypesSuppression(elements, string, type.getTypeParameters())
                  .toString());
        }
        for (ExecutableElement method : ElementFilter.methodsIn(subject.getEnclosedElements())) {
          rendered.put(
              "called." + method.getSimpleName(),
              ProcessorUtils.memberSuppression(elements, List.of(), List.of(), Stream.of(method))
                  .toString());
        }
        TypeElement old = elements.getTypeElement("com.test.Subject.Old");
        ExecutableElement gone =
            ElementFilter.methodsIn(subject.getEnclosedElements()).stream()
                .filter(method -> method.getSimpleName().contentEquals("gone"))
                .findFirst()
                .orElseThrow();
        rendered.put(
            "merged",
            ProcessorUtils.memberSuppression(
                    elements, List.of(old.asType()), List.of(), Stream.of(gone))
                .toString());
        TypeElement rebuilt = elements.getTypeElement("com.test.Subject.Rebuilt");
        rendered.put(
            "rebuild",
            ProcessorUtils.rebuildCalls(processingEnv.getTypeUtils(), rebuilt).toList().toString());
        return false;
      }
    }

    /** The rendered results, from one compilation every test here shares. */
    private static final Map<String, String> RENDERED = probe();

    private static Map<String, String> probe() {
      var processor = new CapturingProcessor();
      Compilation compilation =
          javac()
              .withProcessors(processor)
              .compile(
                  JavaFileObjects.forSourceString(
                      "com.test.Subject",
                      """
                      package com.test;

                      public class Subject {
                        @Deprecated
                        public static class Old {}

                        public static class Fresh {}

                        public static class OldBound<T extends Old> {}

                        public static class FreshBound<T extends Fresh> {}

                        @Deprecated
                        public void legacy() {}

                        @Deprecated(forRemoval = true)
                        public void gone() {}

                        @Deprecated(since = "1.0", forRemoval = false)
                        public void kept() {}

                        public void current() {}

                        public record Rebuilt(String name, int count) {}
                      }
                      """));
      assertThat(compilation).succeeded();
      return Map.copyOf(processor.rendered);
    }

    @Test
    @DisplayName("a redeclared type parameter's deprecated bound draws deprecation")
    void aRedeclaredParametersDeprecatedBoundDrawsDeprecation() {
      assertThat(RENDERED.get("bounds.OldBound"))
          .isEqualTo("[@java.lang.SuppressWarnings(\"deprecation\")]");
      assertThat(RENDERED.get("bounds.FreshBound")).isEqualTo("[]");
    }

    @Test
    @DisplayName("a deprecated called member draws deprecation, or removal for removal")
    void aDeprecatedCalledMemberDrawsItsCategory() {
      assertThat(RENDERED.get("called.legacy"))
          .isEqualTo("[@java.lang.SuppressWarnings(\"deprecation\")]");
      assertThat(RENDERED.get("called.gone"))
          .isEqualTo("[@java.lang.SuppressWarnings(\"removal\")]");
      assertThat(RENDERED.get("called.kept"))
          .isEqualTo("[@java.lang.SuppressWarnings(\"deprecation\")]");
      assertThat(RENDERED.get("called.current")).isEqualTo("[]");
    }

    @Test
    @DisplayName("a deprecated written type and a called member merge into one annotation")
    void aDeprecatedWrittenTypeAndCalledMemberMergeIntoOneAnnotation() {
      assertThat(RENDERED.get("merged"))
          .isEqualTo("[@java.lang.SuppressWarnings({\"deprecation\", \"removal\"})]");
    }

    @Test
    @DisplayName("a rebuild calls every accessor and the canonical constructor")
    void aRebuildCallsEveryAccessorAndTheCanonicalConstructor() {
      assertThat(RENDERED.get("rebuild"))
          .isEqualTo("[name(), count(), Rebuilt(java.lang.String,int)]");
    }
  }

  /**
   * Contract tests for {@link ProcessorUtils#typeNameOf(Types, Elements, TypeMirror, TypeMirror,
   * DeclaredType, String)}: a member's type read under an instantiation, named beside the type its
   * declaration wrote. Each method of the subject interface is read under several owners, as a
   * generator restating an inherited or generic member reads it.
   */
  @Nested
  @DisplayName("typeNameOf under an instantiation")
  class TypeNamesUnderAnInstantiation {

    /**
     * Renders each method of {@code source} under each owner, keyed "owner.method", as a file
     * written into {@code targetPackage} names it.
     */
    private static final class CapturingProcessor extends AbstractProcessor {
      private final Map<String, String> names = new LinkedHashMap<>();
      private final String source;
      private final String targetPackage;

      CapturingProcessor(String source, String targetPackage) {
        this.source = source;
        this.targetPackage = targetPackage;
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
      public boolean process(Set<? extends TypeElement> annotations, RoundEnvironment round) {
        TypeElement source = processingEnv.getElementUtils().getTypeElement(this.source);
        if (source == null) {
          return false;
        }
        Types types = processingEnv.getTypeUtils();
        TypeMirror string =
            processingEnv.getElementUtils().getTypeElement("java.lang.String").asType();
        TypeMirror number =
            processingEnv.getElementUtils().getTypeElement("java.lang.Number").asType();
        TypeElement holder = processingEnv.getElementUtils().getTypeElement("com.test.Holder");
        Map<String, DeclaredType> owners =
            Map.of(
                "self",
                (DeclaredType) source.asType(),
                "string",
                types.getDeclaredType(source, string),
                "annotated",
                (DeclaredType) holder.getInterfaces().getFirst(),
                "array",
                types.getDeclaredType(source, types.getArrayType(string)),
                "wildcard",
                types.getDeclaredType(source, types.getWildcardType(number, null)),
                "raw",
                (DeclaredType) types.erasure(source.asType()));
        for (Map.Entry<String, DeclaredType> owner : owners.entrySet()) {
          for (ExecutableElement method : ElementFilter.methodsIn(source.getEnclosedElements())) {
            TypeMirror read =
                ProcessorUtils.memberOf(types, owner.getValue(), method).getReturnType();
            names.put(
                owner.getKey() + "." + method.getSimpleName(),
                ProcessorUtils.typeNameOf(
                        types,
                        processingEnv.getElementUtils(),
                        read,
                        method.getReturnType(),
                        owner.getValue(),
                        targetPackage)
                    .toString());
          }
        }
        return false;
      }
    }

    private static final String NULLABLE = "@org.jspecify.annotations.Nullable";

    /** The rendered names, from one compilation every test here shares. */
    private static final Map<String, String> NAMES = probe();

    /** Compiles the subject and hands back the rendered names. */
    private static Map<String, String> probe() {
      var source =
          JavaFileObjects.forSourceString(
              "com.test.Source",
              """
              package com.test;
              import java.util.List;
              import org.jspecify.annotations.Nullable;
              public interface Source<T> {
                  @Nullable T value();
                  List<@Nullable T> items();
                  @Nullable T[] elements();
                  List<? extends @Nullable T> upper();
                  List<? super @Nullable T> lower();
                  List<?> any();
              }
              """);
      var holder =
          JavaFileObjects.forSourceString(
              "com.test.Holder",
              """
              package com.test;
              import org.jspecify.annotations.Nullable;
              public interface Holder extends Source<@Nullable String> {}
              """);
      var processor = new CapturingProcessor("com.test.Source", "com.test");
      javac().withProcessors(processor).compile(source, holder);
      return processor.names;
    }

    @Test
    @DisplayName("keeps an annotated variable use that the substitution drops, at any depth")
    void keepsAnAnnotatedVariableUseTheSubstitutionDrops() {
      // Under the declaring type itself T is bound to T, and javac's substitution still hands back
      // a bare T: the annotation is the declaration's to supply.
      assertThat(NAMES)
          .containsEntry("self.value", NULLABLE + " T")
          .containsEntry("self.items", "java.util.List<" + NULLABLE + " T>")
          .containsEntry("self.elements", NULLABLE + " T[]")
          .containsEntry("self.upper", "java.util.List<? extends " + NULLABLE + " T>")
          .containsEntry("self.lower", "java.util.List<? super " + NULLABLE + " T>")
          .containsEntry("self.any", "java.util.List<?>");
    }

    @Test
    @DisplayName("writes the annotation onto whatever replaces the variable")
    void writesTheAnnotationOntoTheReplacement() {
      assertThat(NAMES)
          .containsEntry("string.value", "java.lang. " + NULLABLE + " String")
          .containsEntry("string.items", "java.util.List<java.lang. " + NULLABLE + " String>")
          .containsEntry("string.elements", "java.lang. " + NULLABLE + " String[]")
          .containsEntry(
              "string.upper", "java.util.List<? extends java.lang. " + NULLABLE + " String>")
          .containsEntry(
              "string.lower", "java.util.List<? super java.lang. " + NULLABLE + " String>");
    }

    @Test
    @DisplayName("does not write an annotation twice where the replacement already carries it")
    void doesNotWriteAnAnnotationTwice() {
      assertThat(NAMES)
          .containsEntry("annotated.value", "java.lang. " + NULLABLE + " String")
          .containsEntry("annotated.items", "java.util.List<java.lang. " + NULLABLE + " String>");
    }

    @Test
    @DisplayName("annotates a replacement with no declared parts of its own as a whole")
    void annotatesAReplacementWithNoDeclaredPartsAsAWhole() {
      // An array standing where the variable was written has no counterpart in the declaration
      // below that point, so the annotation lands on the array and the walk goes on alone.
      assertThat(NAMES)
          .containsEntry("array.value", "java.lang.String " + NULLABLE + " []")
          .containsEntry("array.items", "java.util.List<java.lang.String " + NULLABLE + " []>");
    }

    @Test
    @DisplayName("walks on alone below a wildcard that replaced a variable")
    void walksOnAloneBelowAWildcardThatReplacedAVariable() {
      // Only an owner written with a wildcard argument puts one where a variable was, and no spec
      // can extend a mix-in that way. javapoet writes no annotation on a wildcard, so none shows;
      // what is pinned is that the bound is named from the wildcard itself.
      assertThat(NAMES)
          .containsEntry("wildcard.value", "? extends java.lang.Number")
          .containsEntry("wildcard.items", "java.util.List<? extends java.lang.Number>");
    }

    @Test
    @DisplayName("names a raw read by what it reads, with nothing of the declaration to pair")
    void namesARawReadByWhatItReads() {
      // A raw owner erases the member, so the declared arguments have nothing to stand beside.
      assertThat(NAMES)
          .containsEntry("raw.items", "java.util.List")
          .containsEntry("raw.any", "java.util.List");
    }

    @Test
    @DisplayName("keeps an annotation only where the file being written can write it cleanly")
    void keepsAnAnnotationOnlyWhereTheFileCanWriteItCleanly() {
      // Reading under the instantiation dropped these already. Put back, one javac cannot resolve,
      // one private, or one package-private to another package would fail the build compiling the
      // generated file, and one deprecated anywhere in its nesting would draw a warning there no
      // one can suppress; one package-private to the file's own package is kept.
      var scope =
          JavaFileObjects.forSourceString(
              "com.test.Scope",
              """
              package com.test;
              import java.lang.annotation.ElementType;
              import java.lang.annotation.Target;
              public final class Scope {
                  @Target(ElementType.TYPE_USE)
                  private @interface Hidden {}
                  public interface Source<T> {
                      @Missing T unresolved();
                      @Local T local();
                      @Enclosing.Nested T nested();
                      @Hidden T hidden();
                      @Old T old();
                      @Ageing.Inner T ageing();
                  }
              }
              @Deprecated
              @Target(ElementType.TYPE_USE)
              @interface Old {}
              @Deprecated
              class Ageing {
                  @Target(ElementType.TYPE_USE)
                  public @interface Inner {}
              }
              @Target(ElementType.TYPE_USE)
              @interface Local {}
              class Enclosing {
                  @Target(ElementType.TYPE_USE)
                  public @interface Nested {}
              }
              """);
      var holder =
          JavaFileObjects.forSourceString(
              "com.test.Holder",
              """
              package com.test;
              public interface Holder extends Scope.Source<String> {}
              """);
      var home = new CapturingProcessor("com.test.Scope.Source", "com.test");
      var elsewhere = new CapturingProcessor("com.test.Scope.Source", "com.other");
      javac().withProcessors(home, elsewhere).compile(scope, holder);

      assertThat(home.names)
          .containsEntry("string.unresolved", "java.lang.String")
          .containsEntry("string.local", "java.lang. @com.test.Local String")
          .containsEntry("string.nested", "java.lang. @com.test.Enclosing.Nested String")
          .containsEntry("string.hidden", "java.lang.String")
          .containsEntry("string.old", "java.lang.String")
          .containsEntry("string.ageing", "java.lang.String");
      assertThat(elsewhere.names)
          .containsEntry("string.local", "java.lang.String")
          .containsEntry("string.nested", "java.lang.String");
    }
  }

  /**
   * Contract tests for {@link ProcessorUtils#keepsParameterNames}. A javac compilation supplies the
   * methods, with the names its source gives them, and the test builds the class file javac is told
   * they were read from, which decides the answer.
   */
  @Nested
  @DisplayName("keepsParameterNames")
  class KeepsParameterNames {

    /** {@code placeholders} has the names javac gives parameters it finds no names for. */
    private static final JavaFileObject SUBJECT =
        JavaFileObjects.forSourceString(
            "com.test.Subject",
            """
            package com.test;
            public interface Subject {
              void none();
              void placeholders(String arg0, int arg1);
              void named(String name);
            }
            """);

    /** The subject's class file, recording no parameter names, as one without -parameters. */
    private static byte[] withoutNames() {
      return subject(method -> {});
    }

    /** The subject's class file, its {@code placeholders} recording the given names. */
    private static byte[] recording(List<Optional<String>> names) {
      return recording(names, 0);
    }

    /**
     * The subject's class file, its {@code placeholders} recording the given names with the given
     * access flags, which javac reads past where they mark a name mandated or synthetic.
     */
    private static byte[] recording(List<Optional<String>> names, int flags) {
      return subject(
          method ->
              method.with(
                  MethodParametersAttribute.of(
                      names.stream()
                          .map(name -> MethodParameterInfo.ofParameter(name, flags))
                          .toList())));
    }

    /**
     * The subject's class file, {@code placeholders} given {@code attributes}. An overload of
     * another parameter count records its name, and answers only for itself.
     */
    private static byte[] subject(Consumer<MethodBuilder> attributes) {
      return ClassFile.of()
          .build(
              ClassDesc.of("com.test.Subject"),
              type ->
                  type.withFlags(
                          ClassFile.ACC_PUBLIC | ClassFile.ACC_INTERFACE | ClassFile.ACC_ABSTRACT)
                      .withMethod(
                          "placeholders",
                          MethodTypeDesc.of(
                              ConstantDescs.CD_void, ConstantDescs.CD_String, ConstantDescs.CD_int),
                          ClassFile.ACC_PUBLIC | ClassFile.ACC_ABSTRACT,
                          attributes)
                      .withMethod(
                          "placeholders",
                          MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String),
                          ClassFile.ACC_PUBLIC | ClassFile.ACC_ABSTRACT,
                          method ->
                              method.with(
                                  MethodParametersAttribute.of(
                                      MethodParameterInfo.ofParameter(Optional.of("arg0"), 0)))));
    }

    /** What keepsParameterNames answers for each subject method, read from source as it was. */
    private static Map<String, Boolean> askedFromSource() {
      return asked(UnaryOperator.identity());
    }

    /**
     * What keepsParameterNames answers for each subject method, with javac reporting each read from
     * a class file holding {@code bytes}.
     */
    private static Map<String, Boolean> askedOf(byte[] bytes) {
      return asked(real -> readFrom(real, bytes));
    }

    private static Map<String, Boolean> asked(UnaryOperator<Elements> view) {
      Map<String, Boolean> answers = new LinkedHashMap<>();
      AbstractProcessor processor =
          new AbstractProcessor() {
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
              Elements real = processingEnv.getElementUtils();
              TypeElement type = real.getTypeElement("com.test.Subject");
              if (type == null || !answers.isEmpty()) {
                return false;
              }
              Elements asked = view.apply(real);
              for (ExecutableElement method : ElementFilter.methodsIn(type.getEnclosedElements())) {
                answers.put(
                    method.getSimpleName().toString(),
                    ProcessorUtils.keepsParameterNames(asked, method));
              }
              return false;
            }
          };
      assertThat(javac().withProcessors(processor).compile(SUBJECT)).succeeded();
      return answers;
    }

    /** {@code real}, but reporting every element read from a class file holding {@code bytes}. */
    private static Elements readFrom(Elements real, byte[] bytes) {
      JavaFileObject classFile =
          new SimpleJavaFileObject(
              URI.create("mem:///com/test/Subject.class"), JavaFileObject.Kind.CLASS) {
            @Override
            public InputStream openInputStream() {
              return new ByteArrayInputStream(bytes);
            }
          };
      return (Elements)
          Proxy.newProxyInstance(
              Elements.class.getClassLoader(),
              new Class<?>[] {Elements.class},
              (_, called, arguments) -> {
                if (called.getName().equals("getFileObjectOf")) {
                  return classFile;
                }
                try {
                  return called.invoke(real, arguments);
                } catch (InvocationTargetException e) {
                  throw e.getCause();
                }
              });
    }

    @Test
    @DisplayName("names javac gives by position are lost where the class file records none")
    void placeholderNamesAreLostWithoutRecordedNames() {
      assertThat(askedOf(withoutNames()))
          .containsEntry("placeholders", false)
          .containsEntry("named", true)
          .containsEntry("none", true);
    }

    @Test
    @DisplayName("a method read from source keeps the names it was given, arg0 included")
    void aMethodReadFromSourceKeepsItsNames() {
      assertThat(askedFromSource()).containsEntry("placeholders", true);
    }

    @Test
    @DisplayName("a class file recording every name keeps them, one leaving a name out does not")
    void aClassFileRecordingTheNamesKeepsThem() {
      assertThat(askedOf(recording(List.of(Optional.of("arg0"), Optional.of("arg1")))))
          .containsEntry("placeholders", true);
      assertThat(askedOf(recording(List.of(Optional.of("arg0"), Optional.empty()))))
          .containsEntry("placeholders", false);
      assertThat(askedOf(recording(List.of()))).containsEntry("placeholders", false);
      assertThat(
              askedOf(
                  recording(
                      List.of(Optional.of("arg0"), Optional.of("arg1")), ClassFile.ACC_MANDATED)))
          .containsEntry("placeholders", false);
      assertThat(
              askedOf(
                  recording(
                      List.of(Optional.of("arg0"), Optional.of("arg1")), ClassFile.ACC_SYNTHETIC)))
          .containsEntry("placeholders", false);
    }

    @Test
    @DisplayName("a class file that declares no such method, or cannot be read, records none")
    void aClassFileThatCannotSayRecordsNone() {
      assertThat(
              askedOf(
                  ClassFile.of()
                      .build(
                          ClassDesc.of("com.test.Subject"),
                          type -> type.withFlags(ClassFile.ACC_PUBLIC | ClassFile.ACC_INTERFACE))))
          .containsEntry("placeholders", false);
      assertThat(askedOf("not a class file".getBytes(StandardCharsets.UTF_8)))
          .containsEntry("placeholders", false);
    }
  }

  @Nested
  @DisplayName("Whether a type read from a class file belongs to the source set")
  class OfThisSourceSet {

    private Name name(String value) {
      return stub(Name.class, (method, args) -> "toString".equals(method) ? value : null);
    }

    /**
     * An environment in which javac read {@code com.example.Address} from {@code classFile}, and
     * the Filer answers for the class output as {@code resource} does.
     */
    private ProcessingEnvironment environment(URI classFile, Answer resource) {
      return environment(classFile, JavaFileObject.Kind.CLASS, resource);
    }

    /** {@link #environment(URI, Answer)}, with javac reading a file of kind. */
    private ProcessingEnvironment environment(URI file, JavaFileObject.Kind kind, Answer resource) {
      // javac's file object for a jar's entry answers an opaque jar: URI, which
      // SimpleJavaFileObject's constructor refuses, so the URI is answered by toUri alone.
      JavaFileObject read =
          new SimpleJavaFileObject(URI.create("file:///placeholder"), kind) {
            @Override
            public URI toUri() {
              return file;
            }
          };
      PackageElement pkg =
          stub(
              PackageElement.class,
              (method, args) -> "getQualifiedName".equals(method) ? name("com.example") : null);
      Elements elements =
          stub(
              Elements.class,
              (method, args) ->
                  switch (method) {
                    case "getFileObjectOf" -> read;
                    case "getPackageOf" -> pkg;
                    case "getBinaryName" -> name("com.example.Address");
                    default -> null;
                  });
      Filer filer = stub(Filer.class, resource);
      return stub(
          ProcessingEnvironment.class,
          (method, args) ->
              switch (method) {
                case "getElementUtils" -> elements;
                case "getFiler" -> filer;
                default -> null;
              });
    }

    private static final URI ELSEWHERE = URI.create("file:///deps/com/example/Address.class");

    /** A type the compiler resolved, as each one asked about here is. */
    private static final TypeElement ADDRESS =
        stub(
            TypeElement.class,
            (method, args) ->
                "asType".equals(method)
                    ? stub(
                        DeclaredType.class,
                        (kind, none) -> "getKind".equals(kind) ? TypeKind.DECLARED : null)
                    : null);

    @ParameterizedTest(name = "the Filer throwing {0}")
    @ValueSource(classes = {IOException.class, IllegalArgumentException.class})
    @DisplayName("a class file the Filer cannot place in the class output is not the source set's")
    void aClassFileTheFilerCannotPlace(Class<? extends Exception> thrown) {
      ProcessingEnvironment env =
          environment(
              ELSEWHERE,
              (method, args) -> {
                throw thrown.getConstructor(String.class).newInstance("no class output");
              });

      assertThat(ProcessorUtils.ofThisSourceSet(env, ADDRESS)).isFalse();
    }

    @Test
    @DisplayName("a type compiled from source is the source set's")
    void aTypeCompiledFromSource() {
      ProcessingEnvironment env =
          environment(
              URI.create("file:///src/com/example/Address.java"),
              JavaFileObject.Kind.SOURCE,
              (method, args) -> {
                throw new AssertionError("a source needs no class output");
              });

      assertThat(ProcessorUtils.ofThisSourceSet(env, ADDRESS)).isTrue();
    }

    @Test
    @DisplayName("the class output's class file is the source set's, however its path is spelled")
    void theClassOutputsClassFileHoweverSpelled(@TempDir Path output) throws IOException {
      Path held = Files.createDirectories(output.resolve("com/example")).resolve("Address.class");
      Files.write(held, new byte[0]);
      // javac read it through another spelling of the same path, as a symbolic link gives.
      URI respelled = URI.create(output.toUri() + "com/../com/example/Address.class");
      ProcessingEnvironment env =
          environment(
              respelled,
              (method, args) ->
                  new SimpleJavaFileObject(held.toUri(), JavaFileObject.Kind.CLASS) {});

      assertThat(ProcessorUtils.ofThisSourceSet(env, ADDRESS)).isTrue();
    }

    @Test
    @DisplayName("a class file the class output does not hold is not the source set's")
    void aClassFileOutsideTheOutput(@TempDir Path output) {
      URI absent = output.resolve("com/example/Address.class").toUri();
      ProcessingEnvironment env =
          environment(
              ELSEWHERE,
              (method, args) -> new SimpleJavaFileObject(absent, JavaFileObject.Kind.CLASS) {});

      assertThat(ProcessorUtils.ofThisSourceSet(env, ADDRESS)).isFalse();
    }

    @ParameterizedTest(name = "class output {0}, read from {1}")
    @CsvSource({
      "mem:///CLASS_OUTPUT/com/example/Address.class, file:///deps/com/example/Address.class",
      "file:///out/com/example/Address.class, jar:file:///deps.jar!/com/example/Address.class"
    })
    @DisplayName("a class file and a class output not both on the file system are told apart")
    void filesNotBothOnTheFileSystem(String output, String read) {
      ProcessingEnvironment env =
          environment(
              URI.create(read),
              (method, args) ->
                  new SimpleJavaFileObject(URI.create(output), JavaFileObject.Kind.CLASS) {});

      assertThat(ProcessorUtils.ofThisSourceSet(env, ADDRESS)).isFalse();
    }
  }

  @Nested
  @DisplayName("Where javac read a type it hides from")
  class HiddenTypeOrigin {

    /**
     * A type javac hides, as one another processor writes and a class file names: an error type.
     */
    private final TypeElement hidden =
        stub(
            TypeElement.class,
            (method, args) ->
                "asType".equals(method)
                    ? stub(
                        DeclaredType.class,
                        (kind, none) -> "getKind".equals(kind) ? TypeKind.ERROR : null)
                    : null);

    /** A record component of it. */
    private final Element member =
        stub(Element.class, (method, args) -> "getEnclosingElement".equals(method) ? hidden : null);

    /** javac's element utilities, which throw on such a type, as javac does. */
    private final Elements elements =
        stub(
            Elements.class,
            (method, args) -> {
              if ("getFileObjectOf".equals(method)) {
                throw new NullPointerException("enclClass() is null");
              }
              return null;
            });

    @Test
    @DisplayName("is neither source nor a class file, and javac is not asked about it or a member")
    void isNeitherSourceNorAClassFile() {
      assertThat(ProcessorUtils.compiledFromSource(elements, hidden)).isFalse();
      assertThat(ProcessorUtils.readFromClassFile(elements, hidden)).isFalse();
      assertThat(ProcessorUtils.compiledFromSource(elements, member)).isFalse();
      assertThat(ProcessorUtils.readFromClassFile(elements, member)).isFalse();
    }
  }
}
