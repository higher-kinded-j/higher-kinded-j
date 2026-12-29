// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.architecture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.higherkindedj.architecture.ArchitectureTestBase.getProductionClasses;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.domain.JavaCodeUnit;
import com.tngtech.archunit.core.domain.JavaField;
import com.tngtech.archunit.core.domain.JavaMember;
import com.tngtech.archunit.core.domain.JavaModifier;
import com.tngtech.archunit.core.domain.JavaType;
import java.lang.module.ModuleDescriptor;
import java.lang.module.ModuleFinder;
import java.lang.module.ModuleReference;
import java.net.URISyntaxException;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import java.util.stream.StreamSupport;
import org.higherkindedj.hkt.vtask.VTask;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Rules for the API a user on the module path can name.
 *
 * <p>A missing export hides API that works on the class path, and an exported signature naming an
 * internal helper leaves a user unable to write its type. Pin the internal packages and read the
 * types named by public signatures, rather than listing every public type in core.
 */
@DisplayName("Module Export Rules")
class ModuleExportRules {

  /** The packages hkj-core keeps to itself. */
  private static final Set<String> INTERNAL =
      Set.of(
          "org.higherkindedj.hkt.io.internal",
          "org.higherkindedj.hkt.util",
          "org.higherkindedj.hkt.vtask.internal");

  private static JavaClasses classes;

  @BeforeAll
  static void setup() {
    classes = getProductionClasses();
  }

  /**
   * Pins what stays internal, so adding an API package without exporting it cannot hide it from a
   * user on the module path. The exported packages need no separate list.
   */
  @Test
  @DisplayName("The module should export every package but its internal helpers")
  void the_module_should_export_every_package_but_its_internal_helpers() {
    ModuleDescriptor module = coreModule();

    assertThat(
            module.packages().stream()
                .filter(name -> !exportedPackages(module).contains(name))
                .collect(Collectors.toSet()))
        .as(
            "export each package that holds API in hkj-core's module-info.java; keep a helper only"
                + " hkj-core uses in one of "
                + INTERNAL)
        .isEqualTo(INTERNAL);
  }

  /**
   * Collects the types a user can reach through exported signatures, inherited members included. An
   * internal helper may be used inside core, but not named in API a module-path user can call.
   */
  @Test
  @DisplayName("What the module exports should name only types it exports")
  void what_the_module_exports_should_name_only_types_it_exports() {
    ModuleDescriptor module = coreModule();
    Set<String> exported = exportedPackages(module);
    List<Named> named =
        StreamSupport.stream(classes.spliterator(), false)
            .filter(javaClass -> exported.contains(javaClass.getPackageName()))
            .filter(ModuleExportRules::isVisibleOutsideItsPackage)
            .flatMap(ModuleExportRules::typesNamedBySignaturesOf)
            .filter(name -> module.packages().contains(name.type().getPackageName()))
            .toList();

    assertThat(named)
        .as("the rule reads type arguments: Par.all takes a List of VTask")
        .anyMatch(
            name ->
                name.where().startsWith("org.higherkindedj.hkt.vtask.Par.all(")
                    && name.type().getName().equals(VTask.class.getName()));
    assertThat(
            named.stream()
                .filter(name -> !exported.contains(name.type().getPackageName()))
                .map(name -> name.where() + " names " + name.type().getName())
                .distinct()
                .sorted())
        .as(
            "a user cannot write a type from a package the module does not export; make the member"
                + " non-public, or move the type to an exported package")
        .isEmpty();
  }

  /**
   * This module's descriptor, read from the {@code module-info} its build compiled, as javac reads
   * it from a module path. The tests run on the class path, where the module is unnamed.
   */
  private static ModuleDescriptor coreModule() {
    return ModuleFinder.of(locationOf(VTask.class))
        .find("org.higherkindedj.core")
        .map(ModuleReference::descriptor)
        .orElseThrow();
  }

  /** The directory or jar a class was loaded from. */
  private static Path locationOf(final Class<?> type) {
    try {
      return Path.of(type.getProtectionDomain().getCodeSource().getLocation().toURI());
    } catch (URISyntaxException e) {
      throw new IllegalStateException(e);
    }
  }

  /** The packages {@code module} exports. */
  private static Set<String> exportedPackages(ModuleDescriptor module) {
    return module.exports().stream()
        .map(ModuleDescriptor.Exports::source)
        .collect(Collectors.toSet());
  }

  /** Whether code in another package may name {@code javaClass}, as a plugin's may. */
  private static boolean isVisibleOutsideItsPackage(JavaClass javaClass) {
    Set<JavaModifier> modifiers = javaClass.getModifiers();
    boolean visible =
        modifiers.contains(JavaModifier.PUBLIC) || modifiers.contains(JavaModifier.PROTECTED);
    return visible
        && javaClass
            .getEnclosingClass()
            .map(ModuleExportRules::isVisibleOutsideItsPackage)
            .orElse(true);
  }

  /** A type a declaration's signature names, and the declaration that names it. */
  private record Named(String where, JavaClass type) {}

  /**
   * The types the signatures of {@code javaClass} and of its members a plugin may use name: the
   * class's supertypes, type parameters' bounds and permitted subclasses, and each public or
   * protected member's type, parameters, type parameters' bounds and thrown exceptions, type
   * arguments included. The members are all the class has, inherited ones too.
   */
  private static Stream<Named> typesNamedBySignaturesOf(JavaClass javaClass) {
    Stream<Named> header =
        Stream.<Stream<? extends JavaType>>of(
                javaClass.getSuperclass().stream(),
                javaClass.getInterfaces().stream(),
                javaClass.getTypeParameters().stream(),
                javaClass.getPermittedSubclasses().stream().flatMap(Set::stream))
            .<JavaType>flatMap(types -> types)
            .flatMap(type -> type.getAllInvolvedRawTypes().stream())
            .map(type -> new Named(javaClass.getName(), type));
    Stream<Named> members =
        javaClass.getAllMembers().stream()
            .filter(
                member ->
                    member.getModifiers().contains(JavaModifier.PUBLIC)
                        || member.getModifiers().contains(JavaModifier.PROTECTED))
            .flatMap(
                member ->
                    typesInSignatureOf(member)
                        .flatMap(type -> type.getAllInvolvedRawTypes().stream())
                        .map(type -> new Named(member.getFullName(), type)));
    return Stream.concat(header, members);
  }

  /** The types a member's signature writes, as declared, generics included. */
  private static Stream<JavaType> typesInSignatureOf(JavaMember member) {
    return switch (member) {
      case JavaField field -> Stream.of(field.getType());
      case JavaCodeUnit codeUnit ->
          Stream.<Stream<? extends JavaType>>of(
                  Stream.of(codeUnit.getReturnType()),
                  codeUnit.getParameterTypes().stream(),
                  codeUnit.getTypeParameters().stream(),
                  codeUnit.getThrowsClause().getTypes().stream())
              .flatMap(types -> types);
      default -> throw new IllegalStateException("a member of no kind the rule reads: " + member);
    };
  }
}
