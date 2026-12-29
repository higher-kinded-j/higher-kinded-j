// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.optics.processing.external;

import javax.annotation.processing.Messager;
import javax.lang.model.element.AnnotationMirror;
import javax.lang.model.element.AnnotationValue;
import javax.lang.model.element.Element;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.TypeElement;
import javax.tools.Diagnostic;

/**
 * The messager for what a spec's reading says of one optic method it inherits: each message goes to
 * the spec, and says which optic it is about and where that one is declared.
 *
 * <p>The checks report at the method they read, which is where the author of a spec's own method
 * looks. An inherited one is declared in a mix-in's file, or has no file at all where the mix-in is
 * read from a jar, and a mix-in serves several specs, so a message there would not say which spec,
 * or which source type, it cannot serve. What is wrong is one spec's use of the mix-in, so the spec
 * is where it is said. An error's fix may also be a declaration of the spec's own, which has to
 * return what the mix-in's does and may be annotated otherwise, and a warning may be suppressed on
 * the spec, so each message ends with that. Every check gets this from the messager it is handed,
 * and none has to ask whether the method it reads is inherited.
 *
 * @param messager the compiler's messager
 * @param spec the spec interface that inherits the method
 * @param method the optic method it inherits
 * @param declaration the method as the spec would declare it, such as {@code Lens<Order, Long>
 *     id()}
 */
record InheritedOpticMessager(
    Messager messager, TypeElement spec, ExecutableElement method, String declaration)
    implements Messager {

  private static final String TAG = "@ImportOptics: ";

  @Override
  public void printMessage(Diagnostic.Kind kind, CharSequence message) {
    String specName = spec.getSimpleName().toString();
    // The message sent opens with this tag, so one that carries it already does not repeat it.
    String said = message.toString().replaceFirst("^" + TAG, "");
    messager.printMessage(
        kind,
        TAG
            + "'"
            + specName
            + "' inherits the optic method '"
            + method.getSimpleName()
            + "' from '"
            + method.getEnclosingElement().getSimpleName()
            + "'. "
            + said
            + (said.endsWith(".") ? "" : ".")
            + (kind == Diagnostic.Kind.ERROR
                ? " Where another annotation suits it, declare '"
                    + declaration
                    + "' on '"
                    + specName
                    + "' with that one, which replaces the one it inherits."
                : " On '" + specName + "', @SuppressWarnings keeps it quiet for that spec alone."),
        spec);
  }

  @Override
  public void printMessage(Diagnostic.Kind kind, CharSequence message, Element element) {
    printMessage(kind, message);
  }

  @Override
  public void printMessage(
      Diagnostic.Kind kind, CharSequence message, Element element, AnnotationMirror annotation) {
    printMessage(kind, message);
  }

  @Override
  public void printMessage(
      Diagnostic.Kind kind,
      CharSequence message,
      Element element,
      AnnotationMirror annotation,
      AnnotationValue value) {
    printMessage(kind, message);
  }
}
