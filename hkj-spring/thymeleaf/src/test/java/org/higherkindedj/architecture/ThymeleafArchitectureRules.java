// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.domain.JavaModifier;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfiguration;

/**
 * The architecture rules for hkj-spring-boot-thymeleaf, which the autoconfigure module's rules
 * cannot see, since they import only that module's classpath.
 */
@DisplayName("Thymeleaf Architecture Rules")
class ThymeleafArchitectureRules {

  /**
   * Holds no field at all, declared or inherited: every template shares one expression object, so a
   * field, even a static one, would be state shared between every request.
   */
  private static final ArchCondition<JavaClass> HOLD_NO_FIELDS =
      new ArchCondition<>("hold no fields, inherited ones included") {
        @Override
        public void check(JavaClass type, ConditionEvents events) {
          type.getAllFields().stream()
              .filter(field -> !field.getModifiers().contains(JavaModifier.SYNTHETIC))
              .forEach(
                  field ->
                      events.add(
                          SimpleConditionEvent.violated(
                              field,
                              field.getFullName()
                                  + " is a field of an expression object, which every template"
                                  + " shares")));
        }
      };

  private static JavaClasses classes;

  @BeforeAll
  static void setup() {
    classes =
        new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
            .importPackages("org.higherkindedj.spring.thymeleaf");
  }

  @Test
  @DisplayName("AutoConfiguration classes should be in an autoconfigure package")
  void autoconfiguration_classes_should_be_in_autoconfigure_package() {
    classes()
        .that()
        .haveSimpleNameEndingWith("AutoConfiguration")
        .or()
        .areAnnotatedWith(AutoConfiguration.class)
        .should()
        .resideInAPackage("..autoconfigure..")
        .check(classes);
  }

  @Test
  @DisplayName(
      "Expression objects should be final and hold no fields, as every template shares one")
  void expression_objects_should_be_final_and_hold_no_fields() {
    classes()
        .that()
        .haveSimpleNameEndingWith("Expressions")
        .should()
        .haveModifier(JavaModifier.FINAL)
        .andShould(HOLD_NO_FIELDS)
        .check(classes);
  }

  @Test
  @DisplayName("Every class should hold only final fields, as every render shares the dialect's")
  void every_class_should_hold_only_final_fields() {
    classes().should().haveOnlyFinalFields().check(classes);
  }

  @Test
  @DisplayName(
      "Only htmx and autoconfigure should use Spring MVC, as WebFlux applications render with the"
          + " rest")
  void only_htmx_and_autoconfigure_should_use_spring_mvc() {
    noClasses()
        .that()
        .resideOutsideOfPackages(
            "org.higherkindedj.spring.thymeleaf.htmx..",
            "org.higherkindedj.spring.thymeleaf.autoconfigure..")
        .should()
        .dependOnClassesThat()
        .resideInAnyPackage(
            "jakarta.servlet..",
            "..web.servlet..",
            "..webmvc..",
            "..web.context.request..",
            "..thymeleaf.htmx..")
        .check(classes);
  }
}
