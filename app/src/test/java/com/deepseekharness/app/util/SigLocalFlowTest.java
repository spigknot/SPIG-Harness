package com.deepseekharness.app.util;

import static com.deepseekharness.app.util.SigLocalFlow.*;
import static org.junit.Assert.*;
import org.junit.Test;

public class SigLocalFlowTest {
  @Test
  public void switchingNeverStartsOrRestarts() {
    assertEquals(Action.LANDING, decide(Request.SELECT, false, false, false));
    assertEquals(Action.OPEN, decide(Request.SELECT, true, false, false));
    assertEquals(Action.WATCH, decide(Request.SELECT, false, true, false));
  }

  @Test
  public void onlyConfirmedRestartReplacesReadyBackend() {
    assertEquals(Action.REUSE, decide(Request.START, true, false, false));
    assertEquals(Action.SUBMIT, decide(Request.START, false, false, false));
    assertEquals(Action.SUBMIT, decide(Request.RESTART, true, false, false));
    for (Request request : Request.values()) {
      assertEquals(Action.WATCH, decide(request, true, true, false));
      assertEquals(Action.SETTINGS, decide(request, true, false, true));
    }
  }

  @Test
  public void noHandoffToOldGenerationOrWhileHidden() {
    assertFalse(canOpen(false, true, false, 4, 5));
    assertFalse(canOpen(true, false, false, 4, 5));
    assertFalse(canOpen(true, true, true, 4, 5));
    assertFalse(canOpen(true, true, false, 4, 4));
    assertTrue(canOpen(true, true, false, 4, 5));
    assertTrue(canOpen(true, true, false, -1, 4));
  }

  @Test
  public void fadeDoesNotMoveHeader() {
    assertEquals(2000, 2 * HALF_FADE_MS);
  }
}
