// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.client.processor;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import javax.annotation.processing.ProcessingEnvironment;
import javax.lang.model.element.AnnotationMirror;
import javax.lang.model.element.Element;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.ModuleElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.ArrayType;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.type.WildcardType;
import javax.lang.model.util.Elements;
import javax.tools.Diagnostic;

/**
 * The {@code @HkjHttpClient} clients that wait for a later annotation-processing round, and what
 * each waits for. hkj-processor's {@code WaitingSpecs} keeps the mapping processor's specs the same
 * way; this processor does not depend on that module.
 *
 * <p>A type another processor writes does not exist yet in the round that writes it, and javac
 * hands this processor an error type in its place. Read in that round, a copied annotation would be
 * left off, a client meta-annotation would give a wrong value, and a restated type would be written
 * by a name its generated sources cannot resolve. So a client whose annotations, interfaces or
 * signatures name in source what javac could not resolve waits for the round that brings it, as
 * {@link #awaited} says, and each round looks it up again.
 *
 * <p>A class this processor generates is waited for like any other: another client's arrives the
 * round after that client is generated, and a client generated against its error type would lose
 * what the class's own type says, such as a deprecation to suppress. A class generated from the
 * client itself never arrives while the client waits, nor does one generated from a client that
 * waits for it in turn, so the last round's report says so, and what to do.
 *
 * <p>Nothing is written in the last round. There a client still waiting is reported with what never
 * resolved, unless an error ended the rounds early: javac makes the round after one with an error
 * the last, and then the client is not generated for that error, which javac reports.
 * hkj-processor's mapping specs stay silent in the last round instead; this processor reports, as
 * it takes an element it cannot place as source (see {@link ClassFiles#readFrom}).
 */
final class WaitingClients {

  /** The clients waiting for a later round, in the order they were met. */
  private final Set<Waiting> waiting = new LinkedHashSet<>();

  /**
   * A client waiting for a later round, by its module's name and its own, since an element is a
   * round's own and is looked up again in the next, and two modules compiled together may declare
   * the same name. The unnamed module's name is empty, as is any module's where the compilation has
   * none. hkj-processor's {@code TypeKey} keys its waiting specs by the same two parts.
   */
  private record Waiting(String module, String name) {}

  /**
   * A class a client is generated as, by the module and package it is written into and its simple
   * name: the parts an unresolved name has to agree with before it is taken for one, as
   * hkj-processor's {@code WaitingSpecs.ImplName} has them.
   */
  private record GeneratedName(String module, String packageName, String simpleName) {}

  /**
   * One thing a client waits for: its name in a report, the waiting client it may be a class of,
   * where the report knows one, and whether it is a class value javac handed over with no name.
   */
  private record Awaited(String name, Optional<TypeElement> generatedFrom, boolean classValue) {

    static Awaited of(String name) {
      return new Awaited(name, Optional.empty(), false);
    }
  }

  /** Holds a client back for the next round. */
  void hold(TypeElement client, Elements elements) {
    waiting.add(new Waiting(moduleOf(client, elements), client.getQualifiedName().toString()));
  }

  /**
   * The clients that waited for this round, each looked up again; one that cannot be found is
   * reported. None is left waiting: each that still has to wait is held back again.
   */
  List<TypeElement> resume(ProcessingEnvironment env) {
    List<TypeElement> found =
        waiting.stream().flatMap(client -> lookUp(client, env).stream()).toList();
    waiting.clear();
    return found;
  }

  /** A waiting client, looked up again in this round, or reported where it cannot be. */
  private static Optional<TypeElement> lookUp(Waiting client, ProcessingEnvironment env) {
    Elements elements = env.getElementUtils();
    ModuleElement module = elements.getModuleElement(client.module());
    Optional<TypeElement> found =
        Optional.ofNullable(
            module == null
                ? elements.getTypeElement(client.name())
                : elements.getTypeElement(module, client.name()));
    if (found.isEmpty()) {
      env.getMessager()
          .printMessage(
              Diagnostic.Kind.ERROR,
              "@HkjHttpClient could not find "
                  + client.name()
                  + " again after it waited a round for a type it names, so it generated nothing"
                  + " for it.");
    }
    return found;
  }

  /**
   * What a client waits for another round to bring, by name, or nothing where it is ready:
   *
   * <ul>
   *   <li>what an annotation the client or a base writes in source names, as {@link Copying#decide}
   *       decides, the HKJ client meta-annotations among them;
   *   <li>an annotation through which a base may carry a type-level {@code @HttpExchange} the
   *       search cannot see;
   *   <li>an interface the client extends, at any depth;
   *   <li>a type the client restates, which its generated sources would write by a name they cannot
   *       resolve, or what a type-use annotation on one names, which would be left off.
   * </ul>
   *
   * <p>An annotation's own names wait as {@link Copying#decide} decides, and the rest as {@link
   * Restating#decide} decides: each where source names it, since no later round brings what a class
   * file names.
   *
   * <p>Every declaration of each method counts, as the client may follow any of them. In the last
   * round javac reports a name its source wrote that is still unresolved, and nothing is written.
   */
  static List<String> awaited(
      TypeElement client,
      HttpExchanges.Inherited inherited,
      List<ClientMethod> declarations,
      ProcessingEnvironment env) {
    return search(client, inherited, declarations, env, (unresolved, site) -> Optional.empty())
        .stream()
        .map(Awaited::name)
        .distinct()
        .toList();
  }

  /**
   * Reports, in the last round, each client still waiting, with what it waits for. javac reports a
   * name its source wrote and could not resolve as well; this says why the client has none of its
   * generated types. A name that may be a class generated from the client itself, or from another
   * client still waiting, is one no round could bring, and the report says so. javac gives an
   * unresolved simple name with no package, imported or not, so such a name is read in the package
   * that writes it, and the report says only what it would mean there.
   */
  static void reportStillWaiting(List<TypeElement> clients, ProcessingEnvironment env) {
    Map<TypeElement, List<Awaited>> awaits = new LinkedHashMap<>();
    Map<TypeElement, RuntimeException> failures = new LinkedHashMap<>();
    BiFunction<DeclaredType, Element, Optional<TypeElement>> classOf = classOfAny(clients, env);
    for (TypeElement client : clients) {
      try {
        awaits.put(
            client,
            search(
                client,
                HttpExchanges.inheritedBy(client, copyingFor(client, env)::springCouldRead),
                ClientMethods.inheritedBy(client, env.getElementUtils(), env.getTypeUtils())
                    .stream()
                    .flatMap(List::stream)
                    .toList(),
                env,
                classOf));
      } catch (RuntimeException e) {
        failures.put(client, e);
      }
    }
    for (TypeElement client : clients) {
      try {
        RuntimeException failure = failures.get(client);
        if (failure != null) {
          throw failure;
        }
        List<Awaited> awaited = awaits.get(client);
        if (!awaited.isEmpty()) {
          env.getMessager()
              .printMessage(Diagnostic.Kind.ERROR, reportOf(client, awaited, awaits), client);
        }
      } catch (RuntimeException e) {
        // Never abort the last round with an internal stack trace: report and move on.
        env.getMessager()
            .printMessage(
                Diagnostic.Kind.ERROR,
                "Failed to report a waiting @HkjHttpClient client: " + e,
                client);
      }
    }
  }

  /**
   * The waiting client an unresolved type written at a site is a class of, if any. A name two of
   * {@code clients} are generated as is left unattributed, as either could be meant.
   */
  private static BiFunction<DeclaredType, Element, Optional<TypeElement>> classOfAny(
      List<TypeElement> clients, ProcessingEnvironment env) {
    Elements elements = env.getElementUtils();
    Map<GeneratedName, TypeElement> generatedFrom = new HashMap<>();
    Set<GeneratedName> shared = new HashSet<>();
    try {
      for (TypeElement client : clients) {
        for (String name : HkjHttpClientProcessor.generatedNamesOf(client)) {
          GeneratedName key =
              new GeneratedName(
                  moduleOf(client, elements),
                  elements.getPackageOf(client).getQualifiedName().toString(),
                  name);
          if (generatedFrom.putIfAbsent(key, client) != null) {
            shared.add(key);
          }
        }
      }
    } catch (RuntimeException e) {
      // The report then says only what each client waits for.
      return (unresolved, site) -> Optional.empty();
    }
    shared.forEach(generatedFrom::remove);
    return (unresolved, site) ->
        Optional.ofNullable(generatedFrom.get(generatedName(unresolved, site, elements)));
  }

  /**
   * The report of a client still waiting in the last round: what it waits for, and, for each name
   * that may be a class generated from a waiting client, why no round brought it.
   */
  private static String reportOf(
      TypeElement client, List<Awaited> awaited, Map<TypeElement, List<Awaited>> awaits) {
    String name = client.getSimpleName().toString();
    StringBuilder report =
        new StringBuilder("@HkjHttpClient generated nothing for ")
            .append(name)
            .append(", as no round of this compilation resolved what it names: ")
            .append(
                awaited.stream().map(Awaited::name).distinct().collect(Collectors.joining(", ")))
            .append(
                ". Correct each name or make it accessible, or add the dependency or the processor"
                    + " that writes it.");
    Map<TypeElement, List<String>> byClient = new LinkedHashMap<>();
    for (Awaited one : awaited) {
      one.generatedFrom()
          .ifPresent(
              from -> {
                List<String> names = byClient.computeIfAbsent(from, _ -> new ArrayList<>());
                if (!names.contains(one.name())) {
                  names.add(one.name());
                }
              });
    }
    byClient.forEach(
        (from, names) -> {
          boolean single = names.size() == 1;
          report
              .append(" If ")
              .append(listOf(names, "and"))
              .append(single ? " is the class" : " are the classes")
              .append(" generated from ")
              .append(from.getSimpleName());
          if (from.equals(client)) {
            report
                .append(" itself, no round brings ")
                .append(single ? "it" : "them")
                .append(" while ")
                .append(name)
                .append(" waits: name another type there.");
          } else if (waitsInTurn(from, client, awaits)) {
            report
                .append(", no round brings ")
                .append(single ? "it" : "them")
                .append(": ")
                .append(from.getSimpleName())
                .append(" waits, in turn, for a class generated from ")
                .append(name)
                .append(", so name another type in one of them.");
          } else {
            report
                .append(", ")
                .append(single ? "it comes" : "they come")
                .append(" only once ")
                .append(from.getSimpleName())
                .append(" is generated, and it waits too.");
          }
        });
    if (awaited.stream().anyMatch(Awaited::classValue)) {
      report
          .append(" If a class value names ")
          .append(listOf(HkjHttpClientProcessor.generatedNamesOf(client), "or"))
          .append(", generated from ")
          .append(name)
          .append(" itself, it never resolves: name another class there.");
    }
    return report.toString();
  }

  /** Whether {@code from} waits, at any remove, for a class generated from {@code client}. */
  private static boolean waitsInTurn(
      TypeElement from, TypeElement client, Map<TypeElement, List<Awaited>> awaits) {
    Set<TypeElement> reached = new HashSet<>();
    List<TypeElement> pending = new ArrayList<>(List.of(from));
    while (!pending.isEmpty()) {
      for (Awaited one : awaits.getOrDefault(pending.removeFirst(), List.of())) {
        Optional<TypeElement> next = one.generatedFrom();
        if (next.equals(Optional.of(client))) {
          return true;
        }
        if (next.isPresent() && reached.add(next.get())) {
          pending.add(next.get());
        }
      }
    }
    return false;
  }

  /** Names as a sentence lists them: "A", "A and B", or "A, B and C", with {@code last}. */
  private static String listOf(List<String> names, String last) {
    return names.size() == 1
        ? names.getFirst()
        : String.join(", ", names.subList(0, names.size() - 1))
            + " "
            + last
            + " "
            + names.getLast();
  }

  /** Everything a client waits for, each class of a waiting client marked by {@code classOf}. */
  private static List<Awaited> search(
      TypeElement client,
      HttpExchanges.Inherited inherited,
      List<ClientMethod> declarations,
      ProcessingEnvironment env,
      BiFunction<DeclaredType, Element, Optional<TypeElement>> classOf) {
    Search search = new Search(copyingFor(client, env), classOf);
    Stream<Awaited> unreadable =
        inherited instanceof HttpExchanges.Unreadable found
            ? switch (search.restating().decide(found.missing(), found.writer())) {
              case Restating.Await(DeclaredType missing) ->
                  Stream.of(Awaited.of(missing.toString()));
              case Restating.Restate _, Restating.Refuse _ -> Stream.<Awaited>empty();
            }
            : Stream.empty();
    List<TypeElement> fromSource = sourceHierarchyOf(client, search.copying().classFiles());
    return Stream.of(
            search.annotations(client, inherited, declarations),
            unreadable,
            search.interfaces(fromSource),
            search.restated(client, declarations, fromSource))
        .flatMap(awaited -> awaited)
        .toList();
  }

  /**
   * One client's search for what it waits for.
   *
   * @param copying how the client treats each annotation it restates
   * @param classOf the waiting client an unresolved type written at a site is a class of, if any
   */
  private record Search(
      Copying copying, BiFunction<DeclaredType, Element, Optional<TypeElement>> classOf) {

    /** How the client treats each type javac could not resolve, read as {@code copying} reads. */
    Restating restating() {
      return new Restating(copying.classFiles());
    }

    /** What an annotation the client, a base or a declaration of a method carries waits for. */
    Stream<Awaited> annotations(
        TypeElement client, HttpExchanges.Inherited inherited, List<ClientMethod> declarations) {
      record Written(AnnotationMirror annotation, AnnotationSpecs.Place place, Element writer) {}
      Stream<Written> typeLevel =
          Stream.concat(
              client.getAnnotationMirrors().stream()
                  .map(annotation -> new Written(annotation, AnnotationSpecs.Place.TYPE, client)),
              inherited
                      instanceof
                      HttpExchanges.Found(TypeElement base, List<AnnotationMirror> annotations)
                  ? annotations.stream()
                      .map(annotation -> new Written(annotation, AnnotationSpecs.Place.TYPE, base))
                  : Stream.empty());
      Stream<Written> onMethods =
          declarations.stream()
              .flatMap(
                  method ->
                      Stream.concat(
                          method.element().getAnnotationMirrors().stream()
                              .map(
                                  annotation ->
                                      new Written(
                                          annotation,
                                          AnnotationSpecs.Place.METHOD,
                                          method.element())),
                          method.parameters().stream()
                              .flatMap(
                                  parameter -> parameter.element().getAnnotationMirrors().stream())
                              .map(
                                  annotation ->
                                      new Written(
                                          annotation,
                                          AnnotationSpecs.Place.PARAMETER,
                                          method.element()))));
      return Stream.concat(typeLevel, onMethods)
          .flatMap(
              written ->
                  awaitedBy(
                      copying.decide(written.annotation(), written.place(), written.writer())));
    }

    /**
     * The interfaces javac could not resolve that a clause of {@code fromSource} names, level by
     * level in the order each clause names them.
     */
    Stream<Awaited> interfaces(List<TypeElement> fromSource) {
      return fromSource.stream()
          .flatMap(type -> type.getInterfaces().stream().map(clause -> named(clause, type)))
          .flatMap(Optional::stream);
    }

    /**
     * What the types the client restates wait for: the bounds of its type parameters, every type
     * each declaration of a method declares, and the type arguments of each clause of {@code
     * fromSource}, which the client restates where it binds a base's type variables.
     *
     * <p>A declaration read from a class file is read too, and waits for nothing: {@link Restating}
     * waits only for a type source names, and {@link Copying} only for an annotation source
     * carries, since javac hands over a value it could not resolve as a mark only there.
     */
    Stream<Awaited> restated(
        TypeElement client, List<ClientMethod> declarations, List<TypeElement> fromSource) {
      return Stream.of(
              client.getTypeParameters().stream()
                  .flatMap(parameter -> parameter.getBounds().stream())
                  .flatMap(bound -> unresolvedIn(bound, client)),
              declarations.stream()
                  .flatMap(
                      method ->
                          restatedTypesOf(method.element())
                              .flatMap(type -> unresolvedIn(type, method.element()))),
              fromSource.stream()
                  .flatMap(
                      type ->
                          type.getInterfaces().stream().flatMap(clause -> within(clause, type))))
          .flatMap(awaited -> awaited);
    }

    /**
     * What a type written at {@code site}, and each type it is made of, names that javac could not
     * resolve: the type itself, then what {@link #within} finds.
     */
    private Stream<Awaited> unresolvedIn(TypeMirror type, Element site) {
      return Stream.concat(named(type, site).stream(), within(type, site));
    }

    /**
     * A type written at {@code site} that javac could not resolve and the client waits for, by the
     * name javac gives it, without its type arguments.
     */
    private Optional<Awaited> named(TypeMirror type, Element site) {
      return switch (restating().decide(type, site)) {
        case Restating.Await(DeclaredType missing) ->
            Optional.of(
                new Awaited(missing.asElement().toString(), classOf.apply(missing, site), false));
        // No later round brings one a class file names.
        case Restating.Restate _, Restating.Refuse _ -> Optional.empty();
      };
    }

    /**
     * What a type written at {@code site} names that javac could not resolve, apart from the type
     * itself: what a type-use annotation on it names, as its type or in a value, and each type it
     * is made of. javac keeps the type arguments of a type it could not resolve, so they are read
     * too. A type variable's bounds are read where the variable is declared.
     */
    private Stream<Awaited> within(TypeMirror type, Element site) {
      Stream<Awaited> annotations =
          type.getAnnotationMirrors().stream()
              .flatMap(
                  annotation ->
                      awaitedBy(copying.decide(annotation, AnnotationSpecs.Place.TYPE_USE, site)));
      Stream<TypeMirror> parts =
          switch (type.getKind()) {
            case DECLARED, ERROR ->
                Stream.concat(
                    Stream.of(((DeclaredType) type).getEnclosingType())
                        .filter(enclosing -> enclosing.getKind() == TypeKind.DECLARED),
                    ((DeclaredType) type).getTypeArguments().stream().map(TypeMirror.class::cast));
            case ARRAY -> Stream.of(((ArrayType) type).getComponentType());
            case WILDCARD ->
                Stream.of(
                        ((WildcardType) type).getExtendsBound(),
                        ((WildcardType) type).getSuperBound())
                    .filter(Objects::nonNull);
            default -> Stream.empty();
          };
      return Stream.concat(annotations, parts.flatMap(part -> unresolvedIn(part, site)));
    }
  }

  /** What a decision waits for, if it waits. */
  private static Stream<Awaited> awaitedBy(Copying.Decision decision) {
    return switch (decision) {
      case Copying.Await(String name, boolean classValue) ->
          Stream.of(new Awaited(name, Optional.empty(), classValue));
      case Copying.Copy _, Copying.LeaveOff _, Copying.Refuse _ -> Stream.empty();
    };
  }

  /**
   * The generated class an unresolved type would be, as {@code site} names it. javac leaves an
   * unresolved simple name unqualified, imported or not, so it is read in the site's own package,
   * where a client's classes are generated; a qualified name is read as written. A report reads it
   * only to say why a name never resolved, so a simple name imported from another package costs no
   * more than that sentence.
   */
  private static GeneratedName generatedName(
      DeclaredType unresolved, Element site, Elements elements) {
    String name = ((TypeElement) unresolved.asElement()).getQualifiedName().toString();
    int dot = name.lastIndexOf('.');
    return new GeneratedName(
        moduleOf(site, elements),
        dot < 0
            ? elements.getPackageOf(site).getQualifiedName().toString()
            : name.substring(0, dot),
        name.substring(dot + 1));
  }

  /**
   * The client and each interface in its hierarchy written in source, each once, level by level in
   * the order each clause names them. The walk stops at an interface read from a class file, as
   * hkj-processor's {@code WaitingSpecs} does: javac reports an interface one extends that the
   * classpath lacks while it reads the client, before any processor runs. An interface javac could
   * not resolve has nothing to read beyond it. Stopping bounds the walk and decides nothing: {@link
   * Restating} waits for nothing a class file's clause names.
   */
  private static List<TypeElement> sourceHierarchyOf(TypeElement client, ClassFiles classFiles) {
    List<TypeElement> found = new ArrayList<>();
    Set<TypeElement> visited = new HashSet<>();
    List<TypeElement> pending = new ArrayList<>(List.of(client));
    while (!pending.isEmpty()) {
      TypeElement current = pending.removeFirst();
      if (visited.add(current) && !classFiles.readFrom(current)) {
        found.add(current);
        for (TypeMirror parent : current.getInterfaces()) {
          if (parent.getKind() == TypeKind.DECLARED) {
            pending.add((TypeElement) ((DeclaredType) parent).asElement());
          }
        }
      }
    }
    return found;
  }

  /** The types a method declares that the generated client restates. */
  private static Stream<TypeMirror> restatedTypesOf(ExecutableElement method) {
    return Stream.of(
            Stream.of(method.getReturnType()),
            method.getParameters().stream().map(Element::asType),
            method.getTypeParameters().stream()
                .flatMap(parameter -> parameter.getBounds().stream()))
        .flatMap(types -> types);
  }

  /** How the client treats each annotation it restates, read in the package it is generated in. */
  private static Copying copyingFor(TypeElement client, ProcessingEnvironment env) {
    return new Copying(
        env.getElementUtils().getPackageOf(client).getQualifiedName().toString(),
        env.getElementUtils(),
        env.getTypeUtils());
  }

  /** An element's module's name, or empty for the unnamed module or a compilation with none. */
  private static String moduleOf(Element element, Elements elements) {
    return Optional.ofNullable(elements.getModuleOf(element))
        .map(module -> module.getQualifiedName().toString())
        .orElse("");
  }
}
