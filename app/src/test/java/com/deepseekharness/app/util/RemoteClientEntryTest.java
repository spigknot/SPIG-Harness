package com.deepseekharness.app.util;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

/**
 * Entrada da central: instalação limpa abre a central (nunca o Main); só o toque
 * explícito no Local passa pelo portão upstream.
 */
public class RemoteClientEntryTest {

  @Test
  public void createAlwaysShowsCentral() {
    // Instalação limpa, sem boas-vindas, sem abas: central, sem abrir o Main.
    assertEquals(
        RemoteClientEntry.Action.SHOW_CENTRAL,
        RemoteClientEntry.resolve(RemoteClientEntry.Trigger.CREATE));
  }

  @Test
  public void remoteSelectNeverOpensMain() {
    assertEquals(
        RemoteClientEntry.Action.SHOW_CENTRAL,
        RemoteClientEntry.resolve(RemoteClientEntry.Trigger.REMOTE_SELECT));
  }

  @Test
  public void localTapGoesThroughUpstreamGate() {
    // Onboarding, manutenção e start continuam donos do Main; a central só encaminha.
    assertEquals(
        RemoteClientEntry.Action.OPEN_MAIN,
        RemoteClientEntry.resolve(RemoteClientEntry.Trigger.LOCAL_TAP));
  }
}
