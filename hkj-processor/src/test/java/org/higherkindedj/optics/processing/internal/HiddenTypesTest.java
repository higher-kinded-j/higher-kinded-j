// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.optics.processing.internal;

import static org.assertj.core.api.Assertions.assertThatNullPointerException;
import static org.higherkindedj.optics.processing.GeneratorTestHelper.stub;

import javax.lang.model.element.TypeElement;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.util.Types;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * What {@link HiddenTypes} refuses. What it answers about a type javac hides is held, end to end,
 * by {@code ClassFileReprocessingTest}, as only javac's incremental build makes such a type.
 */
@DisplayName("HiddenTypes")
class HiddenTypesTest {

  private static final TypeElement TYPE = stub(TypeElement.class, (method, args) -> null);

  private static final TypeMirror MIRROR = stub(TypeMirror.class, (method, args) -> null);

  private static final Types TYPES = stub(Types.class, (method, args) -> null);

  @Test
  @DisplayName("rejects a null argument wherever it takes one")
  void rejectsNull() {
    assertThatNullPointerException().isThrownBy(() -> HiddenTypes.hidden(null));
    assertThatNullPointerException().isThrownBy(() -> HiddenTypes.why(null));
    assertThatNullPointerException().isThrownBy(() -> HiddenTypes.hiding(null, type -> true));
    assertThatNullPointerException().isThrownBy(() -> HiddenTypes.hiding(MIRROR, null));
    assertThatNullPointerException().isThrownBy(() -> HiddenTypes.hierarchyOf(null, MIRROR));
    assertThatNullPointerException().isThrownBy(() -> HiddenTypes.hierarchyOf(TYPES, null));
    assertThatNullPointerException().isThrownBy(() -> HiddenTypes.hidesMethods(null, MIRROR));
    assertThatNullPointerException().isThrownBy(() -> HiddenTypes.hidesMethods(TYPES, null));
    assertThatNullPointerException().isThrownBy(() -> HiddenTypes.unreadableAsRecord(null, false));
    assertThatNullPointerException().isThrownBy(() -> HiddenTypes.fix(null, TYPE));
    assertThatNullPointerException().isThrownBy(() -> HiddenTypes.fix("it", null));
    assertThatNullPointerException().isThrownBy(() -> HiddenTypes.placeable(null));
    assertThatNullPointerException().isThrownBy(() -> HiddenTypes.outermost(null));
    assertThatNullPointerException().isThrownBy(() -> HiddenTypes.nestedInHidden(null));
  }
}
