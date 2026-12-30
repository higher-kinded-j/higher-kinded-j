// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.optics.processing;

import java.util.Locale;
import java.util.Map;
import javax.annotation.processing.Filer;
import javax.annotation.processing.Messager;
import javax.annotation.processing.ProcessingEnvironment;
import javax.lang.model.SourceVersion;
import javax.lang.model.util.Elements;
import javax.lang.model.util.Types;

final class CompanionAwareEnvironment implements ProcessingEnvironment {

  private final ProcessingEnvironment env;
  private final CompanionAwareTypes types;

  CompanionAwareEnvironment(ProcessingEnvironment env, CompanionAwareTypes types) {
    this.env = env;
    this.types = types;
  }

  @Override
  public Map<String, String> getOptions() {
    return env.getOptions();
  }

  @Override
  public Messager getMessager() {
    return env.getMessager();
  }

  @Override
  public Filer getFiler() {
    return env.getFiler();
  }

  @Override
  public Elements getElementUtils() {
    return env.getElementUtils();
  }

  @Override
  public Types getTypeUtils() {
    return types;
  }

  @Override
  public SourceVersion getSourceVersion() {
    return env.getSourceVersion();
  }

  @Override
  public Locale getLocale() {
    return env.getLocale();
  }

  @Override
  public boolean isPreviewEnabled() {
    return env.isPreviewEnabled();
  }
}
